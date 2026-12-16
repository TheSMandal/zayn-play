package app.netlify.zaynplay.engine

import android.content.Context
import android.content.SharedPreferences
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
class ZaynSecureStore(context: Context) {

    companion object {
        private const val PREFS_NAME = "zayn_accounts_enc"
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
        // (stability audit) EncryptedSharedPreferences.getString
        // THROWS on a corrupt entry / invalidated keystore key
        // (AEADBadTagException wrapped in SecurityException) instead
        // of returning null. This runs during EngineStore init
        // (ZaynMigration) on the main thread, so one corrupt entry
        // crashed every launch. A decrypt failure reads as "no
        // entry" — signed out, never a brick, never plaintext.
        val raw = try {
            prefs?.getString(provider, null)
        } catch (e: Exception) {
            EngineLogger.log("store", "secure: entry unreadable for $provider: ${e.javaClass.simpleName}")
            null
        } ?: return null
        return try {
            JSONObject(raw)
        } catch (e: Exception) {
            null
        }
    }

    /** @return true when the entry reached the encrypted store's disk.
     * (whole-app audit W8-W2) The cloud token write is SYNCHRONOUS
     * (commit) — captureToken's read-back then proves durability, not
     * just the in-memory map: with the old async apply(), a process
     * death before the flush landed signed the user out despite the
     * verified sign-in. Other providers keep apply() (their writes are
     * not durability-gated); a failed commit is logged so it is
     * visible instead of silent. */
    fun putAccount(provider: String, entry: JSONObject): Boolean {
        // (stability audit) Encryption can throw on a broken keystore
        // exactly like decryption can; report the write as failed
        // (captureToken then fails the sign-in honestly) instead of
        // crashing the caller.
        return try {
            val editor = prefs?.edit()?.putString(provider, entry.toString()) ?: return false
            if (provider == "cloud") {
                val ok = editor.commit()
                if (!ok) EngineLogger.log("store", "secure: commit failed for $provider")
                ok
            } else {
                editor.apply()
                true
            }
        } catch (e: Exception) {
            EngineLogger.log("store", "secure: write failed for $provider: ${e.javaClass.simpleName}")
            false
        }
    }

    fun removeAccount(provider: String) {
        try {
            prefs?.edit()?.remove(provider)?.apply()
        } catch (e: Exception) {
            EngineLogger.log("store", "secure: remove failed for $provider: ${e.javaClass.simpleName}")
        }
    }

    /** All stored accounts (provider -> {token, name}), for status(). */
    fun accountsMap(): JSONObject {
        val out = JSONObject()
        val p = prefs ?: return out
        // (stability audit) p.all decrypts every entry and throws on
        // the first corrupt one (see accountEntry).
        val all = try {
            p.all
        } catch (e: Exception) {
            EngineLogger.log("store", "secure: accounts unreadable: ${e.javaClass.simpleName}")
            return out
        }
        for ((key, value) in all) {
            if (value is String) {
                try {
                    out.put(key, JSONObject(value))
                } catch (e: Exception) {
                }
            }
        }
        return out
    }

    fun count(): Int = try {
        prefs?.all?.keys?.size ?: 0
    } catch (e: Exception) {
        0
    }

    // (v2.1.1) PIN lock REMOVED: the PIN hash + salt entry is gone
    // from the code. A hash stored by V1.0.29 stays inert in the
    // encrypted prefs — nothing reads it — so an upgraded phone is
    // never locked out by it.
}
