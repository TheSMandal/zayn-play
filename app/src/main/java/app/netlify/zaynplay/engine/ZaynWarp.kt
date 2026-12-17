package app.netlify.zaynplay.engine

import android.content.Context
import android.net.VpnService
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import com.wireguard.config.InetEndpoint
import com.wireguard.config.InetNetwork
import com.wireguard.config.Interface
import com.wireguard.config.Peer
import com.wireguard.crypto.Key
import com.wireguard.crypto.KeyPair
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.TlsVersion
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.InetAddress
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * (v2.1.81) Real Cloudflare WARP: anonymous device registration
 * against api.cloudflareclient.com (same contract wgcf uses), then a
 * WireGuard tunnel via the official wireguard-android GoBackend
 * (VpnService). Keys/config live in private prefs, never synced,
 * never logged. Toggle OFF tears the tunnel down.
 */
object ZaynWarp {
    const val VPN_REQUEST_CODE = 7711
    private const val PREFS = "zayn_warp"
    @Volatile private var backend: GoBackend? = null
    @Volatile var lastError: String? = null
        private set

    private val tunnel = object : Tunnel {
        override fun getName(): String = "zayn-warp"
        override fun onStateChange(newState: Tunnel.State) {
            EngineLogger.log("warp", "tunnel state $newState")
        }
    }

    fun needsPermission(context: Context): Boolean =
        try { VpnService.prepare(context) != null } catch (t: Throwable) { true }

    fun permissionIntent(context: Context) = VpnService.prepare(context)

    fun isUp(context: Context): Boolean = try {
        backend?.getState(tunnel) == Tunnel.State.UP
    } catch (t: Throwable) { false }

    /** Blocking: register if needed, then bring tunnel UP. Call off-main. */
    @Synchronized
    fun start(context: Context): Boolean {
        lastError = null
        return try {
            val cfg = loadOrRegister(context.applicationContext)
            val be = backend ?: GoBackend(context.applicationContext).also { backend = it }
            be.setState(tunnel, Tunnel.State.UP, cfg)
            val up = be.getState(tunnel) == Tunnel.State.UP
            if (!up) lastError = "WARP tunnel did not come up"
            up
        } catch (t: Throwable) {
            lastError = t.message ?: t.javaClass.simpleName
            EngineLogger.log("warp", "start failed: ${t.javaClass.simpleName}")
            false
        }
    }

    @Synchronized
    fun stop(context: Context) {
        try { backend?.setState(tunnel, Tunnel.State.DOWN, null) } catch (t: Throwable) { }
    }

    private fun loadOrRegister(context: Context): Config {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val priv = prefs.getString("priv", null)
        val peerPub = prefs.getString("peer", null)
        val endpoint = prefs.getString("endpoint", null)
        val v4 = prefs.getString("v4", null)
        val v6 = prefs.getString("v6", null)
        if (priv != null && peerPub != null && endpoint != null && v4 != null) {
            return buildConfig(priv, peerPub, endpoint, v4, v6)
        }
        val keyPair = KeyPair()
        val tos = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())
        val body = JSONObject()
            .put("fcm_token", "")
            .put("install_id", UUID.randomUUID().toString())
            .put("key", keyPair.publicKey.toBase64())
            .put("locale", "en_US")
            .put("model", android.os.Build.MODEL ?: "Android")
            .put("tos", tos)
            .put("type", "Android")
            .put("serial_number", UUID.randomUUID().toString())
            .put("os_version", android.os.Build.VERSION.RELEASE ?: "")
            .put("key_type", "curve25519")
            .put("tunnel_type", "wireguard")
            .toString()
        // Cloudflare client API requires TLS 1.2 (rejects 1.3).
        val client = OkHttpClient.Builder()
            .connectionSpecs(listOf(
                ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
                    .tlsVersions(TlsVersion.TLS_1_2).build(),
            ))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
        val req = Request.Builder()
            .url("https://api.cloudflareclient.com/v0a5641/reg")
            .header("CF-Client-Version", "a-6.38.9-5641")
            .header("User-Agent", "1.1.1.1/6.38.9-5641 (Android)")
            .post(body.toRequestBody("application/json; charset=UTF-8".toMediaType()))
            .build()
        val json = client.newCall(req).execute().use { resp ->
            val text = resp.body?.string() ?: ""
            if (!resp.isSuccessful) throw IllegalStateException("WARP registration HTTP ${resp.code}")
            JSONObject(text)
        }
        val config = json.getJSONObject("config")
        val peer = config.getJSONArray("peers").getJSONObject(0)
        val newPeerPub = peer.getString("public_key")
        val ep = peer.getJSONObject("endpoint")
        val newEndpoint = ep.optString("host").ifBlank { "engage.cloudflareclient.com:2408" }
        val addresses = config.getJSONObject("interface").getJSONObject("addresses")
        val newV4 = addresses.optString("v4").ifBlank { "172.16.0.2" }
        val newV6 = addresses.optString("v6").ifBlank { null }
        val newPriv = keyPair.privateKey.toBase64()
        prefs.edit()
            .putString("priv", newPriv)
            .putString("peer", newPeerPub)
            .putString("endpoint", newEndpoint)
            .putString("v4", newV4)
            .putString("v6", newV6)
            .apply()
        return buildConfig(newPriv, newPeerPub, newEndpoint, newV4, newV6)
    }

    private fun buildConfig(
        priv: String, peerPub: String, endpoint: String, v4: String, v6: String?,
    ): Config {
        val iface = Interface.Builder()
            .setKeyPair(KeyPair(Key.fromBase64(priv)))
            .addAddress(InetNetwork.parse(if (v4.contains("/")) v4 else "$v4/32"))
            .addDnsServer(InetAddress.getByName("1.1.1.1"))
            .addDnsServer(InetAddress.getByName("1.0.0.1"))
            .setMtu(1280)
        if (!v6.isNullOrBlank()) {
            try {
                iface.addAddress(InetNetwork.parse(if (v6.contains("/")) v6 else "$v6/128"))
            } catch (t: Throwable) { }
        }
        val peer = Peer.Builder()
            .setPublicKey(Key.fromBase64(peerPub))
            .addAllowedIp(InetNetwork.parse("0.0.0.0/0"))
            .addAllowedIp(InetNetwork.parse("::/0"))
            .setEndpoint(InetEndpoint.parse(endpoint))
            .setPersistentKeepalive(25)
            .build()
        return Config.Builder().setInterface(iface.build()).addPeer(peer).build()
    }
}
