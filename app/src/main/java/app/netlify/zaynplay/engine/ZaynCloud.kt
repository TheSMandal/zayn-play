package app.netlify.zaynplay.engine

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import com.lagradost.cloudstream3.network.addAdGuardDns
import com.lagradost.cloudstream3.network.addCanadianShieldDns
import com.lagradost.cloudstream3.network.addCloudFlareDns
import com.lagradost.cloudstream3.network.addDNSWatchDns
import com.lagradost.cloudstream3.network.addDnsSbDns
import com.lagradost.cloudstream3.network.addGoogleDns
import com.lagradost.cloudstream3.network.addQuad9Dns
import org.json.JSONObject
import app.netlify.zaynplay.ui.home.SmartDns

/**
 * (v2.1.7) Zayn Play cloud — OTP auth + sync against the Cloudflare
 * Worker (TRACE-2.1.7). The Worker is the only HTTP peer: BASE_URL is
 * fixed and the path is whitelisted (auth paths, /sync, /me), so the
 * bridge can never become a generic fetch proxy.
 *
 * The session token NEVER leaves native code: http() captures it from
 * a successful /auth/otp/verify reply, stores it in the encrypted
 * store (EngineStore.putAccount, provider "cloud"), verifies the
 * write by reading it back (the v2.1.4 Drive lesson — a sign-in must
 * never report success on an unverified store write), and strips it
 * from the body JS sees. JS only ever sees the user object.
 * Fail-closed: if the encrypted store is unavailable, verify reports
 * cloud_store_failed instead of writing the token to plaintext.
 */
class ZaynCloud(
    private val store: EngineStore,
) {
    companion object {
        const val BASE_URL = "https://zayn-play-api.zaynplayofficial.workers.dev"
        private const val PROVIDER = "cloud"
    }

    // (v2.1.43 WiFi OTP) The cloud client used plain system DNS with
    // retryOnConnectionFailure(false), bypassing the app's Secure DNS
    // that provider traffic uses. On WiFi whose ISP/router DNS fails
    // or returns an unusable route for workers.dev (mobile data was
    // fine), the OTP request died on the first address with no retry.
    // Use the same Secure DNS (DoH with system fallback) as the
    // provider stack, honouring the user's DNS setting, and let
    // OkHttp retry the next address on connection failure. The
    // client is rebuilt only when the DNS mode changes.
    @Volatile
    private var cachedClient: Pair<Int, OkHttpClient>? = null

    // (WiFi/mobile audit) Cloud pool sockets are bound to
    // the old network; evict on change so OTP/sync after a
    // WiFi<->mobile switch does not replay a dead socket.
    private val networkEvictListener: () -> Unit = {
        try { cachedClient?.second?.connectionPool?.evictAll() }
        catch (e: Exception) { }
        try {
            dohFallbackClientInstance?.connectionPool?.evictAll()
        } catch (e: Exception) { }
    }

    private fun client(): OkHttpClient {
        EngineApp.appContext?.let { SmartDns.init(it) }
        SmartDns.addNetworkChangeListener(networkEvictListener)
        val mode = EngineApp.dnsMode
        cachedClient?.let { if (it.first == mode) return it.second }
        val built = OkHttpClient.Builder()
            // (v2.11.1) Automatic-mode connection-failure
            // feedback, same as the engine client; manual
            // modes (incl. system fallback below) untouched.
            .addInterceptor(
                SmartDns.feedbackInterceptor {
                    EngineApp.dnsMode == 9
                },
            )
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .apply {
                when (mode) {
                    // (DNS audit) Automatic was unwired here:
                    // mode 9 fell to system-only. Smart DNS
                    // per-host, same as provider traffic.
                    9 -> {
                        EngineApp.appContext?.let { SmartDns.init(it) }
                        dns(SmartDns)
                    }
                    1 -> addGoogleDns()
                    2 -> addCloudFlareDns()
                    4 -> addAdGuardDns()
                    5 -> addDNSWatchDns()
                    6 -> addQuad9Dns()
                    7 -> addDnsSbDns()
                    8 -> addCanadianShieldDns()
                    // 0 = system DNS (user's explicit choice): when
                    // system DNS is the broken leg on this WiFi, OTP
                    // would still fail, so even "system" falls back
                    // through Cloudflare DoH for the cloud host only
                    // if the plain attempt cannot connect (retry in
                    // http()).
                    // (v2.5.7) System DNS exactly as CloudStream:
                    // no override, IPv6 + IPv4 dual-stack.
                    else -> Unit
                }
            }
            .build()
        cachedClient = mode to built
        return built
    }

    /** Cloudflare-DoH client used only as a second attempt when the
     * primary (system-DNS) attempt cannot connect at all. */
    @Volatile
    private var dohFallbackClientInstance: OkHttpClient? = null

    private val dohFallbackClient: OkHttpClient
        get() = dohFallbackClientInstance ?: synchronized(this) {
            dohFallbackClientInstance ?: OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
                .addCloudFlareDns()
                .build().also { dohFallbackClientInstance = it }
        }

    private fun ok(data: JSONObject): JSONObject =
        JSONObject().put("ok", true).put("data", data)

    private fun err(code: String, message: String): JSONObject =
        JSONObject().put("ok", false).put("code", code).put("message", message)

    /** The cloud session, from the encrypted store: {signedIn, email}. */
    fun status(): JSONObject {
        val entry = store.accountEntry(PROVIDER)
        val token = entry?.str("token", "") ?: ""
        return if (token.isBlank()) {
            JSONObject().put("signedIn", false).put("email", "")
        } else {
            JSONObject().put("signedIn", true).put("email", entry?.str("email", "") ?: "")
        }
    }

    /**
     * (v2.7.1 ban popup) One GET /me/status poll. The endpoint is
     * signature-only server-side, so it answers even after a ban
     * revoked every session — that is how the app learns it is
     * banned instead of just seeing 401s. Returns one of:
     *   {outcome:"banned", name, email}        — show the popup, keep token
     *   {outcome:"active", name, email}        — not banned, session alive
     *   {outcome:"revoked", name, email}       — not banned, session dead
     *                                            for real (expired/sign-out;
     *                                            ban/unban restores, v2.7.2)
     *   {outcome:"unauthorized", email}        — token forged/expired (401)
     *   {outcome:"unreachable", email}         — transport/other failure;
     *                                            caller keeps its state
     *   {outcome:"signed_out"}                 — no token stored
     * Blocking HTTP: callers run this on IO.
     */
    fun accountStatus(): JSONObject {
        val entry = store.accountEntry(PROVIDER)
        val token = entry?.str("token", "") ?: ""
        if (token.isBlank()) return JSONObject().put("outcome", "signed_out")
        val email = entry?.str("email", "") ?: ""
        // (v2.8.4) Report the installed app version on the status
        // poll so the owner admin panel can show which version
        // each account is running. Name/code only — no device
        // data. The server stores it only when it changes.
        val (verName, verCode) = appVersion()
        val statusPath = if (verName.isNotBlank()) {
            "/me/status?v=" + java.net.URLEncoder.encode(verName, "UTF-8") +
                "&c=" + verCode
        } else {
            "/me/status"
        }
        val reply = http(
            JSONObject().put("path", statusPath).put("method", "GET").put("auth", true),
        )
        if (!reply.optBoolean("ok", false)) {
            // cloud_unreachable / cloud_signed_out races: never a
            // confirmed answer — the caller keeps its current state.
            return JSONObject().put("outcome", "unreachable").put("email", email)
        }
        val data = reply.optJSONObject("data")
        val status = data?.optInt("status", -1) ?: -1
        if (status == 401) {
            return JSONObject().put("outcome", "unauthorized").put("email", email)
        }
        val json = data?.optJSONObject("json")
        if (status != 200 || json == null || !json.has("banned")) {
            // Includes a 404 from a not-yet-deployed server: not a
            // confirmed answer, keep state.
            return JSONObject().put("outcome", "unreachable").put("email", email)
        }
        val banned = json.optInt("banned", 0) == 1
        val active = json.optInt("session_active", 0) == 1
        return JSONObject()
            .put("outcome", if (banned) "banned" else if (active) "active" else "revoked")
            .put("name", json.str("name", ""))
            .put("email", email)
    }

    /**
     * (audit P2 #43 / W1-3) Validate the stored token against the
     * server at boot. (v2.7.1) This now reads GET /me/status
     * instead of GET /me: a banned account's sessions are revoked,
     * so /me answered 401 and boot validation signed the banned
     * user out (token cleared) before the ban popup could ever
     * learn why. /me/status distinguishes banned (keep the token,
     * the popup owns the screen) from revoked/expired (sign out).
     * Returns true = stay signed in, false = confirmed signed-out.
     * A transport failure keeps the session — a transient network
     * error must never sign the user out.
     * Callers: boot validation only (ZaynEngine.validateCloudSession
     * via MainActivity.decideBootLogin).
     */
    suspend fun validateSession(): Boolean {
        val token = store.accountEntry(PROVIDER)?.str("token", "") ?: ""
        if (token.isBlank()) return false
        // (v2.1.29 E-35) Blocking HTTP never on the caller's thread.
        val status = withContext(Dispatchers.IO) { accountStatus() }
        return when (status.str("outcome", "unreachable")) {
            "banned" -> {
                // Persist immediately so the popup is instant on
                // every later open, even offline; MainActivity's
                // poll shows it this launch.
                store.setAccountBanned(status.str("name", ""), status.str("email", ""))
                EngineLogger.log("cloud", "validateSession: account banned — keeping token for the ban popup")
                true
            }
            "revoked", "unauthorized" -> {
                EngineLogger.log("cloud", "validateSession: session revoked/expired — signing out proactively")
                store.clearAccountBanned()
                signOut()
                false
            }
            // "active", "unreachable", anything unconfirmed: keep.
            else -> true
        }
    }

    /** Clear the local cloud session (native token + nothing else).
     * (v2.7.1) Refused while the account is known-banned: the token
     * is the only credential /me/status can answer for, and the
     * reactive 401 paths (sync/profile sessionExpired) would
     * otherwise clear it under the ban popup and strand the user
     * with no way to learn they were unbanned. The unban path
     * clears the banned record first, then signs out for real. */
    fun signOut(): JSONObject {
        if (store.accountBannedRecord() != null) {
            EngineLogger.log("cloud", "signOut refused: account banned, token kept for ban popup")
            return JSONObject().put("signedOut", false).put("banned", true)
        }
        // Tag local data with its owner BEFORE the token goes, in
        // the one central sign-out path — every caller (manual,
        // session-expired, boot validation, ban watcher) leaves a
        // marker, so a same-account return preserves repos/data
        // and only a proven different account wipes.
        val email = store.accountEntry(PROVIDER)?.str("email", "") ?: ""
        if (email.isNotBlank()) store.setDataOwner("", email)
        store.removeAccount(PROVIDER)
        return JSONObject().put("signedOut", true)
    }

    /**
     * One authenticated-or-not call to the Worker.
     * params: {path, method, body (raw string, may be ""), auth (bool)}.
     * Returns ok({status, json?, text}) for ANY HTTP answer — even 4xx,
     * so JS can map the status honestly. Only a transport failure is
     * an err() (cloud_unreachable).
     */
    fun http(params: JSONObject): JSONObject {
        val path = params.str("path", "")
        val method = params.str("method", "GET").uppercase()
        val body = params.str("body", "")
        val auth = params.optBoolean("auth", false)
        if (!isAllowedPath(path)) return err("cloud_bad_path", "Not a Zayn Play cloud path")
        if (method != "GET" && method != "POST" && method != "PATCH") {
            return err("cloud_bad_method", "Not a Zayn Play cloud method")
        }
        val token = if (auth) store.accountEntry(PROVIDER)?.str("token", "") ?: "" else ""
        if (auth && token.isBlank()) return err("cloud_signed_out", "Not signed in to Zayn Play")
        return try {
            val reqBuilder = Request.Builder().url(BASE_URL + path)
            if (auth) reqBuilder.addHeader("Authorization", "Bearer $token")
            // (v2.8.0) Conditional sync pull: the caller may pass
            // the last snapshot ETag so an unchanged account
            // snapshot answers 304 with no body — the 15 s sync
            // watcher stays cheap on data and battery.
            val etag = params.str("etag", "")
            if (method == "GET" && path == "/sync" && etag.isNotBlank()) {
                reqBuilder.addHeader("If-None-Match", etag)
            }
            // (v2.9.0 F1) Push precondition: the ETag of the
            // snapshot this device pulled before pushing. The
            // server answers 412 when another device pushed in
            // between, instead of silently overwriting it.
            val ifMatch = params.str("ifMatch", "")
            if (method == "POST" && path == "/sync" && ifMatch.isNotBlank()) {
                reqBuilder.addHeader("If-Match", ifMatch)
            }
            if (method == "POST" && path == "/sync" &&
                params.optBoolean("ifNoneMatchStar", false)
            ) {
                reqBuilder.addHeader("If-None-Match", "*")
            }
            if (method == "GET") {
                reqBuilder.get()
            } else {
                val mediaType = "application/json".toMediaType()
                val reqBody = body.toRequestBody(mediaType)
                if (method == "POST") reqBuilder.post(reqBody) else reqBuilder.patch(reqBody)
            }
            executeWithDnsFallback(reqBuilder.build()).use { resp ->
                val status = resp.code
                // (v2.1.29 E-35) Bounded body (2 MB).
                var truncated = false
                val raw = resp.body?.let { b ->
                    val src = b.source()
                    val buf = okio.Buffer()
                    var total = 0L
                    while (true) {
                        val n = src.read(buf, 64 * 1024)
                        if (n == -1L) break
                        total += n
                        if (total > 2L * 1024 * 1024) {
                            // (v2.9.0 F17) Never hand a silently
                            // truncated snapshot to the importer:
                            // flag it so the caller fails honestly.
                            truncated = true
                            break
                        }
                    }
                    buf.readUtf8()
                } ?: ""
                val out = JSONObject().put("status", status).put("text", raw)
                if (truncated) out.put("truncated", true)
                resp.header("ETag")?.let { out.put("etag", it) }
                val parsed = try {
                    JSONObject(raw)
                } catch (e: Exception) {
                    null
                }
                if (parsed != null) out.put("json", parsed)
                if (status == 200 && path == "/auth/otp/verify" && parsed != null) {
                    val capture = captureToken(parsed)
                    if (capture != null) return capture
                }
                ok(out)
            }
        } catch (e: Exception) {
            EngineLogger.log("cloud", "http $method $path failed: ${e.message}")
            err("cloud_unreachable", "Could not reach the Zayn Play server — check your connection")
        }
    }

    /**
     * Execute on the primary client; on a transport failure (DNS /
     * connect — the WiFi-OTP failure shape) retry ONCE on the
     * Cloudflare-DoH client, unless the primary already uses DoH.
     * An HTTP answer (even 4xx/5xx) is never retried, and a POST
     * that may have reached the server is only retried when the
     * failure happened before/at connect (UnknownHost / connect
     * timeout / connection refused), so an OTP is never sent twice
     * by a mid-request drop.
     */
    private fun executeWithDnsFallback(request: Request): okhttp3.Response {
        // (v2.9.5) Title batch must never occupy a lane for
        // 30 s: hard 8 s call bound on /cnc/titles only.
        val base = client()
        val effective = if (request.url.encodedPath == "/cnc/titles") {
            base.newBuilder().callTimeout(8, TimeUnit.SECONDS).build()
        } else base
        try {
            return effective.newCall(request).execute()
        } catch (e: java.io.IOException) {
            val preConnect = e is java.net.UnknownHostException ||
                e is java.net.ConnectException ||
                (e is java.net.SocketTimeoutException &&
                    (e.message?.contains("connect", ignoreCase = true) == true))
            if (!preConnect || EngineApp.dnsMode != 0) throw e
            EngineLogger.log("cloud", "primary DNS/connect failed (${e.javaClass.simpleName}), retrying via Secure DNS")
            return dohFallbackClient.newCall(request).execute()
        }
    }

    /**
     * Store the verify token (and strip it from the JS-visible body).
     * Returns an err() reply when the encrypted store cannot hold the
     * token — the sign-in must fail loudly, never silently. Returns
     * null when there is no token to capture (not a verify success).
     */
    private fun captureToken(parsed: JSONObject): JSONObject? {
        val token = parsed.str("token", "")
        if (token.isBlank()) return null
        val user = parsed.optJSONObject("user")
        val entry = JSONObject()
            .put("token", token)
            .put("email", user?.str("email", "") ?: "")
            .put("userId", user?.str("id", "") ?: "")
        store.putAccount(PROVIDER, entry)
        // (v2.7.1) A fresh sign-in proves this account is not banned
        // (OTP is refused with 403 account_banned otherwise), so any
        // persisted banned record is stale — drop it before it can
        // lock the new session behind the popup.
        store.clearAccountBanned()
        val back = store.accountEntry(PROVIDER)
        if (back?.str("token", "") != token) {
            store.removeAccount(PROVIDER)
            // (v2.1.29 E-35) The OTP is already consumed server-side:
            // say so honestly instead of "try again" with a dead code.
            return err("cloud_store_failed", "Sign-in code was accepted but could not be saved on this phone — request a NEW code and try again")
        }
        parsed.remove("token")
        val out = JSONObject().put("status", 200).put("text", parsed.toString()).put("json", parsed)
        return ok(out)
    }

    /**
     * (v2.7.4 admin remote control) Native-only control channel:
     * GET /me/control?since=N and POST /me/control/ack. These do
     * NOT go through http()/isAllowedPath, so the JS bridge
     * (cloudHttp) can never fetch or ack admin commands — only
     * ZaynEngine.pollAdminControl calls them. [expectedEmail] is
     * checked against the stored session before anything is
     * sent: after an account switch the new account's token must
     * never fetch with the old account's `since`, and must never
     * ack (skip) its own commands with the old account's version.
     * Blocking HTTP: callers run this on IO.
     * @return the server JSON ({ok,version,commands}) on HTTP 200,
     * else null (offline / 401 / not-yet-deployed 404 — the caller
     * keeps its state and retries on the next poll).
     */
    fun controlCommands(since: Long, expectedEmail: String): JSONObject? =
        controlRequest("GET", "/me/control?since=$since", null, expectedEmail)

    /** @return true when the server accepted the ack (HTTP 200). */
    fun controlAck(version: Long, note: String, expectedEmail: String): Boolean {
        val body = JSONObject().put("version", version)
        if (note.isNotBlank()) body.put("note", note.take(500))
        return controlRequest("POST", "/me/control/ack", body.toString(), expectedEmail) != null
    }

    private fun controlRequest(
        method: String,
        path: String,
        body: String?,
        expectedEmail: String,
    ): JSONObject? {
        val entry = store.accountEntry(PROVIDER)
        val token = entry?.str("token", "") ?: ""
        val email = entry?.str("email", "") ?: ""
        if (token.isBlank() || email.isBlank()) return null
        if (!email.equals(expectedEmail, ignoreCase = true)) {
            EngineLogger.log("cloud", "control $method skipped: account changed")
            return null
        }
        return try {
            val reqBuilder = Request.Builder().url(BASE_URL + path)
                .addHeader("Authorization", "Bearer $token")
            if (method == "GET") {
                reqBuilder.get()
            } else {
                reqBuilder.post((body ?: "{}").toRequestBody("application/json".toMediaType()))
            }
            executeWithDnsFallback(reqBuilder.build()).use { resp ->
                val raw = resp.body?.string() ?: ""
                if (resp.code != 200) {
                    EngineLogger.log("cloud", "control $method $path -> HTTP ${resp.code}")
                    return null
                }
                try {
                    JSONObject(raw)
                } catch (e: Exception) {
                    EngineLogger.log("cloud", "control $method $path -> unparseable body")
                    null
                }
            }
        } catch (e: Exception) {
            EngineLogger.log("cloud", "control $method $path failed: ${e.javaClass.simpleName}")
            null
        }
    }

    /** Installed versionName/versionCode, read once from the
     * package manager (same source Settings → About shows).
     * ("", 0) when unavailable — the poll then sends no version. */
    @Volatile
    private var cachedVersion: Pair<String, Long>? = null

    private fun appVersion(): Pair<String, Long> {
        cachedVersion?.let { return it }
        val ctx = EngineApp.context ?: return "" to 0L
        val v = try {
            val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            val code = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            (info.versionName ?: "") to code
        } catch (e: Exception) {
            "" to 0L
        }
        if (v.first.isNotBlank()) cachedVersion = v
        return v
    }

    /** Batch CNC titles via Worker (auth inside http()). Blocking: IO only. */
    fun cncTitles(itemsJson: String): String {
        val reply = http(JSONObject().put("path", "/cnc/titles")
            .put("method", "POST").put("body", itemsJson).put("auth", true))
        if (!reply.optBoolean("ok", false)) {
            EngineLogger.log("cloud", "cncTitles failed ok=false")
            return ""
        }
        val data = reply.optJSONObject("data") ?: return ""
        val status = data.optInt("status", -1)
        if (status != 200) {
            EngineLogger.log("cloud", "cncTitles http=$status")
            return ""
        }
        return data.optJSONObject("json")?.optJSONObject("titles")?.toString() ?: ""
    }

    private fun isAllowedPath(path: String): Boolean {
        if (!path.startsWith("/")) return false
        if (path.contains("..")) return false
        return path == "/sync" || path == "/cnc/titles" || path == "/me" || path == "/me/status" ||
            path.startsWith("/me/status?") || path == "/providers" || path.startsWith("/auth/")
    }
}
