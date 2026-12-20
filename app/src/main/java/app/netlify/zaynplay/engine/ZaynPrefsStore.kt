package app.netlify.zaynplay.engine

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.util.concurrent.ConcurrentHashMap

/**
 * (v1.0.18 P16-01) Jetpack DataStore Preferences — the P16 settings
 * store. This is the REAL DataStore: the vendored
 * `com.lagradost.cloudstream3.utils.DataStore` it replaces is a
 * SharedPreferences wrapper that only shares the name.
 *
 * Value format: identical to the old store — one string per setting,
 * `{"v": <value>}` (the Phase A wrapper format) — so the migration is
 * a plain copy and `storedOrDefault` in EngineStore parses it the same
 * way. Keys are the same `zayn/settings/<key>` strings.
 *
 * Synchronous API by design: the bridge and the play path read
 * settings synchronously (getSettingString/Boolean/StringList). Reads
 * come from an in-memory cache loaded once at init; writes update the
 * cache first, then the DataStore file via runBlocking edit on the
 * calling thread. DataStore does its file I/O on Dispatchers.IO, so a
 * runBlocking edit from the main thread cannot deadlock on it — the
 * same pattern the DataStore docs use for one-shot reads.
 *
 * Singleton per application: MainActivity.formFactor() reads the
 * `layout` setting before EngineStore exists, so both must share one
 * cache — two instances could disagree after a write.
 */
private val Context.zaynSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "zayn_settings",
    // (v2.1.29 E-14) A corrupt settings file recovers to empty (defaults)
    // instead of throwing on every read/edit forever.
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

class ZaynPrefsStore private constructor(private val context: Context) {

    companion object {
        @Volatile
        private var INSTANCE: ZaynPrefsStore? = null

        fun get(context: Context): ZaynPrefsStore {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: ZaynPrefsStore(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    private val dataStore: DataStore<Preferences> = context.zaynSettingsDataStore

    /** In-memory mirror of every stored wrapper string, keyed by the
        full `zayn/settings/<key>` string. */
    private val cache = ConcurrentHashMap<String, String>()

    // (v2.1.29 E-14) One write lock: cache order and DataStore edit
    // order can never invert, and a rollback never clobbers a newer write.
    private val writeLock = Any()

    init {
        try {
            runBlocking {
                val prefs = dataStore.data.first()
                for (entry in prefs.asMap().entries) {
                    val k = entry.key.name
                    val v = entry.value
                    if (v is String) cache[k] = v
                }
            }
        } catch (e: Exception) {
            EngineLogger.log("store", "prefs: initial load failed: ${e.message}")
        }
    }

    fun getWrapper(fullKey: String): String? = cache[fullKey]

    /** @return true when the value reached the DataStore file.
     * (whole-app audit W8-W1) The old shape wrote the cache first and
     * swallowed a disk failure inside try/catch while returning
     * normally — callers (EngineStore.setSetting) then reported
     * success for a write that reverts on next launch. A failed disk
     * write now ALSO rolls the cache back to its previous value, so
     * the in-memory state never claims "saved" for a value the disk
     * does not hold, and returns false so the caller can surface it. */
    fun setWrapper(fullKey: String, wrapper: String): Boolean = synchronized(writeLock) {
        // No-op suppression: rewriting the identical wrapper still
        // rewrote the whole DataStore file (sync pulls / mirrors
        // re-wrote unchanged state on every pass).
        if (cache[fullKey] == wrapper) return true
        val previous = cache[fullKey]
        cache[fullKey] = wrapper
        return try {
            runBlocking {
                dataStore.edit { prefs ->
                    prefs[stringPreferencesKey(fullKey)] = wrapper
                }
            }
            true
        } catch (e: Exception) {
            if (previous == null) cache.remove(fullKey) else cache[fullKey] = previous
            EngineLogger.log("store", "prefs: write failed for $fullKey: ${e.message}")
            false
        }
    }

    /** (v2.1.29 E-56) Batch write in ONE DataStore edit (settings reset).
     * Returns how many entries landed (all or none). */
    fun setWrappersBatch(entries: Map<String, String>): Int = synchronized(writeLock) {
        if (entries.isEmpty()) return 0
        // Only changed entries reach disk; an all-unchanged batch
        // is a successful no-op (returns the full count).
        val changed = entries.filter { (k, v) -> cache[k] != v }
        if (changed.isEmpty()) return entries.size
        val previous = changed.keys.associateWith { cache[it] }
        for ((k, v) in changed) cache[k] = v
        try {
            runBlocking {
                dataStore.edit { prefs ->
                    for ((k, v) in changed) prefs[stringPreferencesKey(k)] = v
                }
            }
            entries.size
        } catch (e: Exception) {
            for ((k, prev) in previous) {
                if (prev == null) cache.remove(k) else cache[k] = prev
            }
            EngineLogger.log("store", "prefs: batch write failed: ${e.message}")
            0
        }
    }

    /** @return true when the removal reached the DataStore file. Same
     * cache-rollback rule as setWrapper (W8-W1). */
    fun removeWrapper(fullKey: String): Boolean = synchronized(writeLock) {
        if (!cache.containsKey(fullKey)) return true
        val previous = cache[fullKey]
        cache.remove(fullKey)
        return try {
            runBlocking {
                dataStore.edit { prefs ->
                    prefs.remove(stringPreferencesKey(fullKey))
                }
            }
            true
        } catch (e: Exception) {
            if (previous != null) cache[fullKey] = previous
            EngineLogger.log("store", "prefs: remove failed for $fullKey: ${e.message}")
            false
        }
    }

    /** All stored wrappers (for migration verification + snapshots). */
    fun snapshot(): Map<String, String> = HashMap(cache)

    fun contains(fullKey: String): Boolean = cache.containsKey(fullKey)
}
