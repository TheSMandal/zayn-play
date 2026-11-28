package app.netlify.zaynplay.engine

import android.content.Context
import android.content.SharedPreferences
import java.security.MessageDigest
import java.security.SecureRandom
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import org.json.JSONObject

/**
 * (v1.0.18 P16-02) Encrypted storage for account tokens
 * (AES-256-GCM via the AndroidX security-crypto MasterKey).
 *
 * The old code wrote tokens into the same plaintext
 * SharedPreferences XML as everything else
 * (ZaynAccounts.storeToken -> zayn/accounts map). That exposure was
 * latent — no login can complete today (keys are gated) — but the
 * moment any login ships, a plaintext token is readable by any
 * root/adb-backup reader. Tokens now live here, never in
 * `rebuild_preference`, never in settingsSnapshot, never in backups
 * (backupExport already excludes them), and never in logs.
 *
 * Fail-closed: if the encrypted store cannot be created (keystore
 * problem on some devices), `available` is false and every method is
 * a no-op — logins then report logged-out instead of silently writing
 * a token to plaintext. There is NO plaintext fallback.
 */
/** Exactly 4 ASCII digits — enforced natively as well as in the UI. */
internal fun isValidPin(pin: String): Boolean =
    pin.length == 4 && pin.all { it in '0'..'9' }

class ZaynSecureStore(context: Context) {

    companion object {
        private const val PREFS_NAME = "zayn_accounts_enc"
        // (v1.0.29 item 5) Single encrypted-prefs entry for the PIN
        // lock: {"h": hex SHA-256(PIN + salt), "s": hex salt}.
        // The raw PIN is NEVER stored. Kept out of accountsMap /
        // count so it can never surface as an "account".
        private const val PIN_KEY = "__pin__"
    }

    private var prefs: SharedPreferences? = null

    /** False when the encrypted store could not be created. */
    val available: Boolean
        get() = prefs != null

    init {
        try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            prefs = EncryptedSharedPreferences.create(
                context,
                PREFS_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        } catch (e: Exception) {
            EngineLogger.log("store", "secure: encrypted store unavailable: ${e.message}")
            prefs = null
        }
    }

    fun accountEntry(provider: String): JSONObject? {
        val raw = prefs?.getString(provider, null) ?: return null
        return try {
            JSONObject(raw)
        } catch (e: Exception) {
            null
        }
    }

    fun putAccount(provider: String, entry: JSONObject) {
        prefs?.edit()?.putString(provider, entry.toString())?.apply()
    }

    fun removeAccount(provider: String) {
        prefs?.edit()?.remove(provider)?.apply()
    }

    /** All stored accounts (provider -> {token, name}), for status(). */
    fun accountsMap(): JSONObject {
        val out = JSONObject()
        val p = prefs ?: return out
        for ((key, value) in p.all) {
            if (key == PIN_KEY) continue
            if (value is String) {
                try {
                    out.put(key, JSONObject(value))
                } catch (e: Exception) {
                }
            }
        }
        return out
    }

    fun count(): Int = (prefs?.all?.keys ?: emptySet()).count { it != PIN_KEY }

    // ---- (v1.0.29 item 5) 4-digit PIN lock ----
    // Only SHA-256(PIN + salt) plus a random per-install salt are
    // stored, in this same encrypted store (AES-256-GCM, no
    // plaintext fallback — see the class KDoc). The raw PIN is
    // never stored, never logged, and never leaves this file except
    // as the hash input. The hash itself is never logged either.

    fun pinHas(): Boolean {
        val raw = prefs?.getString(PIN_KEY, null) ?: return false
        return try {
            JSONObject(raw).optString("h", "").isNotEmpty()
        } catch (e: Exception) {
            false
        }
    }

    fun pinSet(pin: String): Boolean {
        if (!isValidPin(pin)) return false
        val p = prefs ?: return false
        val saltBytes = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val saltHex = saltBytes.joinToString("") { "%02x".format(it) }
        val hashHex = sha256Hex(pin + saltHex)
        val entry = JSONObject().put("h", hashHex).put("s", saltHex).toString()
        p.edit().putString(PIN_KEY, entry).apply()
        return true
    }

    fun pinVerify(pin: String): Boolean {
        if (!isValidPin(pin)) return false
        val raw = prefs?.getString(PIN_KEY, null) ?: return false
        val obj = try {
            JSONObject(raw)
        } catch (e: Exception) {
            return false
        }
        val saltHex = obj.optString("s", "")
        val storedHex = obj.optString("h", "")
        if (saltHex.isEmpty() || storedHex.isEmpty()) return false
        val candidate = sha256Hex(pin + saltHex)
        return MessageDigest.isEqual(
            candidate.toByteArray(Charsets.UTF_8),
            storedHex.toByteArray(Charsets.UTF_8),
        )
    }

    fun pinClear() {
        prefs?.edit()?.remove(PIN_KEY)?.apply()
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
