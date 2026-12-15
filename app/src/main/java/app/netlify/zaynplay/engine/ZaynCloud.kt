package app.netlify.zaynplay.engine

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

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

    private val http = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()

    private fun ok(data: JSONObject): JSONObject =
        JSONObject().put("ok", true).put("data", data)

    private fun err(code: String, message: String): JSONObject =
        JSONObject().put("ok", false).put("code", code).put("message", message)

    /** The cloud session, from the encrypted store: {signedIn, email}. */
    fun status(): JSONObject {
        val entry = store.accountEntry(PROVIDER)
        val token = entry?.optString("token", "") ?: ""
        return if (token.isBlank()) {
            JSONObject().put("signedIn", false).put("email", "")
        } else {
            JSONObject().put("signedIn", true).put("email", entry?.optString("email", "") ?: "")
        }
    }

    /**
     * (audit P2 #43 / W1-3) Validate the stored token against the
     * server (one cheap authed GET /me). The stored entry carries
     * no expiry field, so the server check IS the expiry check.
     * Returns true = session usable, false = confirmed signed-out.
     * ONLY a confirmed 401 signs out (and clears the token):
     * a transport failure or any other status keeps the session —
     * a transient network error must never sign the user out, and
     * a 401 here is a confirmed auth failure, not a guess.
     * Callers: boot validation only (ZaynEngine.validateCloudSession
     * via MainActivity.decideBootLogin); the reactive 401 path in
     * JS (zpCloudSessionExpired) is unchanged.
     */
    suspend fun validateSession(): Boolean {
        val token = store.accountEntry(PROVIDER)?.optString("token", "") ?: ""
        if (token.isBlank()) return false
        // (v2.1.29 E-35) Blocking HTTP never on the caller's thread.
        val reply = withContext(Dispatchers.IO) {
            http(JSONObject().put("path", "/me").put("method", "GET").put("auth", true))
        }
        if (reply.optBoolean("ok", false)) {
            val status = reply.optJSONObject("data")?.optInt("status", -1) ?: -1
            if (status == 200) return true
            if (status == 401) {
                EngineLogger.log("cloud", "validateSession: 401 on /me — token expired/revoked, signing out proactively")
                signOut()
                return false
            }
            // Any other HTTP status: not a confirmed auth failure —
            // keep the session; the next authed call decides.
            return true
        }
        // Transport failure (cloud_unreachable) or store failure:
        // never sign out on a failure to reach the server.
        return true
    }

    /** Clear the local cloud session (native token + nothing else). */
    fun signOut(): JSONObject {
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
        val path = params.optString("path", "")
        val method = params.optString("method", "GET").uppercase()
        val body = params.optString("body", "")
        val auth = params.optBoolean("auth", false)
        if (!isAllowedPath(path)) return err("cloud_bad_path", "Not a Zayn Play cloud path")
        if (method != "GET" && method != "POST" && method != "PATCH") {
            return err("cloud_bad_method", "Not a Zayn Play cloud method")
        }
        val token = if (auth) store.accountEntry(PROVIDER)?.optString("token", "") ?: "" else ""
        if (auth && token.isBlank()) return err("cloud_signed_out", "Not signed in to Zayn Play")
        return try {
            val reqBuilder = Request.Builder().url(BASE_URL + path)
            if (auth) reqBuilder.addHeader("Authorization", "Bearer $token")
            if (method == "GET") {
                reqBuilder.get()
            } else {
                val mediaType = "application/json".toMediaType()
                val reqBody = body.toRequestBody(mediaType)
                if (method == "POST") reqBuilder.post(reqBody) else reqBuilder.patch(reqBody)
            }
            http.newCall(reqBuilder.build()).execute().use { resp ->
                val status = resp.code
                // (v2.1.29 E-35) Bounded body (2 MB).
                val raw = resp.body?.let { b ->
                    val src = b.source()
                    val buf = okio.Buffer()
                    var total = 0L
                    while (true) {
                        val n = src.read(buf, 64 * 1024)
                        if (n == -1L) break
                        total += n
                        if (total > 2L * 1024 * 1024) break
                    }
                    buf.readUtf8()
                } ?: ""
                val out = JSONObject().put("status", status).put("text", raw)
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
     * Store the verify token (and strip it from the JS-visible body).
     * Returns an err() reply when the encrypted store cannot hold the
     * token — the sign-in must fail loudly, never silently. Returns
     * null when there is no token to capture (not a verify success).
     */
    private fun captureToken(parsed: JSONObject): JSONObject? {
        val token = parsed.optString("token", "")
        if (token.isBlank()) return null
        val user = parsed.optJSONObject("user")
        val entry = JSONObject()
            .put("token", token)
            .put("email", user?.optString("email", "") ?: "")
            .put("userId", user?.optString("id", "") ?: "")
        store.putAccount(PROVIDER, entry)
        val back = store.accountEntry(PROVIDER)
        if (back?.optString("token", "") != token) {
            store.removeAccount(PROVIDER)
            // (v2.1.29 E-35) The OTP is already consumed server-side:
            // say so honestly instead of "try again" with a dead code.
            return err("cloud_store_failed", "Sign-in code was accepted but could not be saved on this phone — request a NEW code and try again")
        }
        parsed.remove("token")
        val out = JSONObject().put("status", 200).put("text", parsed.toString()).put("json", parsed)
        return ok(out)
    }

    private fun isAllowedPath(path: String): Boolean {
        if (!path.startsWith("/")) return false
        if (path.contains("..")) return false
        return path == "/sync" || path == "/me" || path == "/providers" || path.startsWith("/auth/")
    }
}
