package app.netlify.zaynplay.engine

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID

/**
 * (v2.1.36) Sub-profiles: unlimited profiles inside ONE account.
 * (v2.1.99) Restored after the v2.1.86 removal (owner order:
 * Profiles were never meant to be removed). WARP stays removed.
 *
 * Design (no-regression swap model): the ACTIVE profile's data lives
 * in the existing stores exactly as before this feature — library /
 * progress Room maps, provider ON/OFF rows, and the profile-scoped
 * settings subset. Every other profile is a stored "bundle" of the
 * same shape. Switching captures the live stores into the outgoing
 * profile's bundle, then applies the incoming bundle to the live
 * stores. All existing logic (provider decision merge, library,
 * Continue Watching, Home) therefore runs unchanged for whichever
 * profile is active.
 *
 * The profiles document lives in the DataStore prefs under
 * `zayn/profiles` (NOT a setting: it must stay out of the settings
 * schema / reset / settings UI, and its PIN hashes + photos must
 * never ride a shareable file backup — export strips them there;
 * the account-private cloud snapshot carries them so a reinstall +
 * login restores every profile).
 *
 * Document shape:
 * {
 *   version: 1, activeId, defaultId, askOnOpen, metaUpdatedAt,
 *   userManaged: Boolean,   // false until the user touches profiles
 *   profiles: [ { id, name, avatar, photo, pinHash, pinSalt,
 *                 createdAt, updatedAt,
 *                 bundle: { settings, library, progress,
 *                           provOn, provOnAt } } ],
 *   tombstones: [ { id, deletedAt } ]
 * }
 *
 * Migration: no document -> the existing live data becomes the first
 * (and default) profile automatically; nothing is moved or lost.
 *
 * PINs are stored only as SHA-256(salt + PIN) with a per-profile
 * random salt — never plain, never logged.
 */
class ZaynProfiles(context: Context, private val store: EngineStore) {

    companion object {
        private const val KEY = "zayn/profiles"
        private const val KEY_CORRUPT_BACKUP = "zayn/profilesCorruptBackup"
        private val LOCK = Any()

        /** Settings that belong to a profile (swapped on switch).
         * Everything else (language, player prefs, cloud identity,
         * downloads config...) stays account/device level. Theme is
         * per profile; the splash uses the last active profile's. */
        val PROFILE_SETTING_KEYS = listOf(
            "profileName", "profilePhoto", "profilePhotoSource", "profileBg",
            "providerOrder", "providerOrderAt", "savedProvider",
            "searchHistory", "media", "hiddenRepos", "hiddenReposAt",
        )

        const val MAX_NAME = 40
        const val MAX_PHOTO_CHARS = 200_000
    }

    private val prefs = ZaynPrefsStore.get(context)

    // ---- document load/save ----

    private fun loadDoc(): JSONObject? {
        val raw = prefs.getWrapper(KEY) ?: return null
        val doc = try {
            JSONObject(raw).optJSONObject("v")
        } catch (e: Exception) {
            null
        }
        if (doc == null) {
            // (v2.9.0 F6) Corrupt document: quarantine the raw
            // bytes before docLocked() creates a fresh profile
            // over them — the old shape silently overwrote the
            // only copy of every profile bundle.
            try {
                if (prefs.getWrapper(KEY_CORRUPT_BACKUP) == null) {
                    prefs.setWrapper(KEY_CORRUPT_BACKUP, raw)
                }
            } catch (e: Exception) {
            }
            EngineLogger.log("profiles", "corrupt profiles document quarantined")
        }
        return doc
    }

    private fun saveDoc(doc: JSONObject): Boolean =
        prefs.setWrapper(KEY, JSONObject().put("v", doc).toString())

    /** Load, creating the first profile from live data when absent. */
    fun doc(): JSONObject = synchronized(LOCK) { docLocked() }

    private fun docLocked(): JSONObject {
        loadDoc()?.let { existing ->
            if (profilesOf(existing).length() > 0) return existing
        }
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        val name = store.getSettingString("profileName", "Zayn").ifBlank { "Zayn" }
        val profile = JSONObject()
            .put("id", id)
            .put("name", name)
            .put("avatar", "")
            .put("photo", store.getSettingString("profilePhoto", ""))
            .put("pinHash", "")
            .put("pinSalt", "")
            .put("createdAt", now)
            .put("updatedAt", now)
            .put("bundle", captureBundle())
        val doc = JSONObject()
            .put("version", 1)
            .put("activeId", id)
            .put("defaultId", id)
            .put("askOnOpen", false)
            .put("metaUpdatedAt", now)
            .put("userManaged", false)
            .put("profiles", JSONArray().put(profile))
            .put("tombstones", JSONArray())
        saveDoc(doc)
        EngineLogger.log("profiles", "first profile created from existing data")
        return doc
    }

    fun activeProfileId(): String = synchronized(LOCK) {
        docLocked().str("activeId", "")
    }

    /** (v2.7.7 admin) Edit a NON-active profile's bundle in place
     * (owner remote control; PIN never blocks the owner). The edit
     * receives the bundle {settings, library, progress, provOn,
     * provOnAt}; returning false / unknown id = no change. The
     * active profile is refused here — its live stores are the
     * truth and the normal command path handles it. */
    fun adminEditProfile(profileId: String, edit: (JSONObject) -> Unit): Boolean =
        synchronized(LOCK) {
            val doc = docLocked()
            if (profileId.isBlank() || profileId == doc.str("activeId", "")) {
                return@synchronized false
            }
            val profile = find(doc, profileId) ?: return@synchronized false
            val bundle = profile.optJSONObject("bundle") ?: JSONObject()
                .also { profile.put("bundle", it) }
            edit(bundle)
            // An admin edit must not re-seed a removed provider
            // into a bundle either.
            scrubBundleTombstones(bundle)
            profile.put("updatedAt", System.currentTimeMillis())
            // (v2.9.0 F6) Report the real save outcome: callers
            // acked admin commands as applied even when the
            // bundle write never landed.
            saveDoc(doc)
        }

    private fun profilesOf(doc: JSONObject): JSONArray =
        doc.optJSONArray("profiles") ?: JSONArray().also { doc.put("profiles", it) }

    private fun find(doc: JSONObject, id: String): JSONObject? {
        val arr = profilesOf(doc)
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            if (p.str("id", "") == id) return p
        }
        return null
    }

    private fun activeOf(doc: JSONObject): JSONObject? =
        find(doc, doc.str("activeId", "")) ?: profilesOf(doc).optJSONObject(0)

    private fun touchMeta(doc: JSONObject) {
        doc.put("metaUpdatedAt", System.currentTimeMillis())
        doc.put("userManaged", true)
    }

    // ---- bundle capture / apply (the swap) ----

    private fun captureBundle(): JSONObject {
        val snap = store.settingsSnapshot()
        val settings = JSONObject()
        for (k in PROFILE_SETTING_KEYS) {
            if (snap.has(k)) settings.put(k, snap.opt(k))
        }
        val provOn = store.readJsonMap("zayn/provOn")
        val provOnAt = store.providerDecisionMap()
        // A removed (tombstoned) provider must not ride the
        // bundle back in: capturing a stale live ON row here is
        // what let a profile switch / sync push resurrect it.
        // Decisions newer than the tombstone (re-add + toggle)
        // are kept by the scrub.
        store.scrubTombstonedProviderSettings(settings, provOnAt)
        store.scrubTombstonedProviderMaps(provOn, provOnAt)
        return JSONObject()
            .put("settings", settings)
            .put("library", store.readJsonMap(EngineStore.KEY_LIBRARY))
            .put("progress", store.readJsonMap(EngineStore.KEY_PROGRESS))
            .put("provOn", provOn)
            .put("provOnAt", provOnAt)
    }

    /** Scrub tombstoned provider state out of one bundle in
     * place (provOn/provOnAt + settings providerOrder/
     * savedProvider). Returns entries removed. */
    private fun scrubBundleTombstones(bundle: JSONObject): Int {
        val provOn = bundle.optJSONObject("provOn")
        val provOnAt = bundle.optJSONObject("provOnAt")
        var removed = store.scrubTombstonedProviderSettings(
            bundle.optJSONObject("settings"), provOnAt,
        )
        removed += store.scrubTombstonedProviderMaps(provOn, provOnAt)
        return removed
    }

    /** Scrub every profile bundle in [doc]; returns
     * (entries removed, active bundle changed). */
    private fun scrubDocTombstones(doc: JSONObject): Pair<Int, Boolean> {
        val activeId = doc.str("activeId", "")
        var removed = 0
        var activeChanged = false
        val arr = profilesOf(doc)
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val bundle = p.optJSONObject("bundle") ?: continue
            val n = scrubBundleTombstones(bundle)
            if (n > 0) {
                // No updatedAt bump: scrubbing is hygiene, not a
                // profile edit — bumping here (export copy!) made
                // a stale bundle look freshly edited on every
                // snapshot and outrank real edits elsewhere.
                // Explicit purge helpers bump, scrub does not.
                removed += n
                if (p.str("id", "") == activeId) activeChanged = true
            }
        }
        return removed to activeChanged
    }

    /** Refresh the active profile's bundle + meta from the live
     * stores. Bumps updatedAt only when something really changed, so
     * sync merge timestamps stay honest. */
    private fun captureActiveLocked(doc: JSONObject) {
        val active = activeOf(doc) ?: return
        val bundle = captureBundle()
        val name = store.getSettingString("profileName", active.str("name", "Zayn"))
            .ifBlank { active.str("name", "Zayn") }
        val photo = store.getSettingString("profilePhoto", "")
        // Canonical compare: key-order churn must not bump
        // updatedAt on every export/pull (it made unchanged
        // snapshots look changed and fed the push-back loop).
        val changed = store.canonicalJson(bundle) !=
            store.canonicalJson(active.optJSONObject("bundle")) ||
            name != active.str("name", "") || photo != active.str("photo", "")
        active.put("bundle", bundle)
        active.put("name", name)
        active.put("photo", photo)
        if (changed) active.put("updatedAt", System.currentTimeMillis())
    }

    /** Apply a profile bundle to the live stores. Returns provider
     * keys whose ON/OFF changed (caller makes plugins match). */
    private fun applyBundleLocked(profile: JSONObject): List<String> {
        val bundle = profile.optJSONObject("bundle") ?: JSONObject()
        // Removed providers stay removed across a switch: scrub
        // the bundle (provOn/provOnAt/order/saved) before any of
        // it reaches the live stores. applyProfileProviderState
        // also forces existing tombstoned rows OFF, so even a
        // bundle that slips through cannot turn one back ON.
        scrubBundleTombstones(bundle)
        val settings = bundle.optJSONObject("settings") ?: JSONObject()
        for (k in PROFILE_SETTING_KEYS) {
            if (!settings.has(k)) {
                // (profile isolation fix) A bundle missing a key
                // (new/imported profile) must not inherit the
                // outgoing profile's value.
                when (k) {
                    "providerOrder", "searchHistory", "media", "hiddenRepos" ->
                        store.setSetting(k, JSONArray())
                    "providerOrderAt", "hiddenReposAt" -> store.setSetting(k, 0L)
                    "profileName", "profilePhoto" -> Unit // set below
                    else -> store.setSetting(k, "")
                }
                continue
            }
            // Profile meta wins for name/photo (edit screen writes
            // there first); bundle settings carry the rest.
            if (k == "profileName") continue
            if (k == "profilePhoto") continue
            store.setSetting(k, settings.opt(k))
        }
        // The bundle's own hiddenRepos change stamp stands:
        // applying the bundle is not a new hiddenRepos change
        // (setSetting stamped import/switch time above).
        store.setSetting(
            "hiddenReposAt",
            (settings.opt("hiddenReposAt") as? Number)?.toLong() ?: 0L,
        )
        store.setSetting("profileName", profile.str("name", "Zayn").ifBlank { "Zayn" })
        store.setSetting("profilePhoto", profile.str("photo", ""))
        store.writeJsonMap(
            EngineStore.KEY_LIBRARY,
            bundle.optJSONObject("library") ?: JSONObject(),
        )
        store.writeJsonMap(
            EngineStore.KEY_PROGRESS,
            bundle.optJSONObject("progress") ?: JSONObject(),
        )
        val changed = store.applyProfileProviderState(
            bundle.optJSONObject("provOn") ?: JSONObject(),
            bundle.optJSONObject("provOnAt") ?: JSONObject(),
        ).toMutableList()
        // (v2.1.44 profile isolation) Self-repair a polluted
        // bundle: providers of repos hidden in THIS profile must
        // be OFF here even if the bundle carried them ON (sync
        // merge / older leak) — otherwise search fan-out and
        // tabs included another profile's repo. No decision
        // stamp: this is repair, not a user toggle.
        val hiddenArr = settings.optJSONArray("hiddenRepos")
        if (hiddenArr != null) {
            for (i in 0 until hiddenArr.length()) {
                val rid = hiddenArr.str(i)
                if (rid.isBlank()) continue
                for (k in store.turnOffRepoProviders(rid, stampDecision = false)) {
                    if (k !in changed) changed += k
                }
            }
        }
        return changed
    }

    // ---- PIN ----

    private fun hashPin(salt: String, pin: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$salt:$pin".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun newSalt(): String {
        val bytes = ByteArray(16)
        SecureRandom().nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun pinOk(profile: JSONObject, pin: String): Boolean {
        val hash = profile.str("pinHash", "")
        if (hash.isBlank()) return true
        return hashPin(profile.str("pinSalt", ""), pin) == hash
    }

    // (v2.11.4 A1) PIN attempt limit, persisted per profile in
    // the profiles document: 5 fails -> 30 s lock, doubling per
    // further fail, capped at 30 min. Success clears the
    // counter; forgot-PIN (clearPinAfterOtp) clears it too, so
    // the owner is never locked out permanently.
    // Returns 0 = OK, -1 = wrong PIN, >0 = locked, wait seconds.
    private fun checkPin(doc: JSONObject, profile: JSONObject, pin: String): Long {
        if (profile.str("pinHash", "").isBlank()) return 0L
        val now = System.currentTimeMillis()
        val lockedUntil = profile.optLong("pinLockedUntil", 0L)
        if (lockedUntil > now) {
            return (lockedUntil - now + 999L) / 1000L
        }
        // No PIN entered is not a guess — never counts.
        if (pin.isBlank()) return -1L
        if (pinOk(profile, pin)) {
            if (profile.optInt("pinFails", 0) != 0 || lockedUntil != 0L) {
                profile.put("pinFails", 0)
                profile.put("pinLockedUntil", 0L)
                saveDoc(doc)
            }
            return 0L
        }
        val fails = profile.optInt("pinFails", 0) + 1
        profile.put("pinFails", fails)
        if (fails >= 5) {
            val shift = minOf(fails - 5, 6) // 30s..1920s, capped below
            val delaySec = minOf(30L shl shift, 1800L)
            profile.put("pinLockedUntil", now + delaySec * 1000L)
            saveDoc(doc)
            return delaySec
        }
        saveDoc(doc)
        return -1L
    }

    private fun pinLockedErr(waitSec: Long): JSONObject =
        err("pin_locked", "Too many wrong PINs — try again in ${waitSec} seconds")
            .put("waitSec", waitSec)

    private fun clearPinAttempts(profile: JSONObject) {
        profile.put("pinFails", 0)
        profile.put("pinLockedUntil", 0L)
    }

    fun hasPin(id: String): Boolean = synchronized(LOCK) {
        find(docLocked(), id)?.str("pinHash", "")?.isNotBlank() == true
    }

    private fun validPin(pin: String): Boolean =
        pin.length in 4..8 && pin.all { it.isDigit() }

    // ---- public state for the UI (never carries hashes/bundles) ----

    fun publicState(): JSONObject = synchronized(LOCK) {
        val doc = docLocked()
        val activeId = doc.str("activeId", "")
        val defaultId = doc.str("defaultId", "")
        val out = JSONArray()
        val arr = profilesOf(doc)
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val isActive = p.str("id", "") == activeId
            out.put(
                JSONObject()
                    .put("id", p.str("id", ""))
                    // The active profile's live name/photo are truth.
                    .put(
                        "name",
                        if (isActive) {
                            store.getSettingString("profileName", p.str("name", ""))
                                .ifBlank { p.str("name", "") }
                        } else {
                            p.str("name", "")
                        },
                    )
                    .put("avatar", p.str("avatar", ""))
                    .put(
                        "photo",
                        if (isActive) store.getSettingString("profilePhoto", p.str("photo", ""))
                        else p.str("photo", ""),
                    )
                    .put("hasPin", p.str("pinHash", "").isNotBlank())
                    .put("isDefault", p.str("id", "") == defaultId)
                    .put("isActive", isActive)
                    .put("createdAt", p.optLong("createdAt", 0L)),
            )
        }
        JSONObject()
            .put("activeId", activeId)
            .put("defaultId", defaultId)
            .put("askOnOpen", doc.optBoolean("askOnOpen", false))
            .put("profiles", out)
    }

    private fun ok(extra: JSONObject = JSONObject()): JSONObject =
        extra.put("ok", true).put("state", publicStateLocked())

    private fun publicStateLocked(): JSONObject {
        // publicState() synchronizes on LOCK (reentrant for the same
        // thread in Kotlin/Java monitors), so this is safe.
        return publicState()
    }

    private fun err(code: String, message: String): JSONObject =
        JSONObject().put("ok", false).put("code", code).put("message", message)

    // ---- operations (bridge arms) ----

    private fun hiddenInAnyProfile(doc: JSONObject): List<String> {
        val out = LinkedHashSet<String>()
        val arr = profilesOf(doc)
        for (i in 0 until arr.length()) {
            val hidden = arr.optJSONObject(i)?.optJSONObject("bundle")
                ?.optJSONObject("settings")?.optJSONArray("hiddenRepos") ?: continue
            for (j in 0 until hidden.length()) hidden.str(j).takeIf { it.isNotBlank() }?.let { out += it }
        }
        // Active profile's live hidden list too (bundle may lag).
        out += store.getSettingStringList("hiddenRepos", emptyList())
        return out.toList()
    }

    fun count(): Int = synchronized(LOCK) { profilesOf(docLocked()).length() }

    fun create(name: String, avatar: String, photo: String, pin: String): JSONObject =
        synchronized(LOCK) {
            val cleanName = name.trim().take(MAX_NAME)
            if (cleanName.isBlank()) return err("invalid_name", "Name cannot be blank")
            if (photo.length > MAX_PHOTO_CHARS) return err("photo_too_large", "Photo is too large")
            if (pin.isNotBlank() && !validPin(pin)) {
                return err("invalid_pin", "PIN must be 4 to 8 digits")
            }
            val doc = docLocked()
            captureActiveLocked(doc)
            val now = System.currentTimeMillis()
            val id = UUID.randomUUID().toString()
            // A new profile starts clean: no library/CW, no providers
            // ON (the user turns on what this profile watches), the
            // account's current Preferred Media as its starting point.
            val settings = JSONObject()
                .put("profileName", cleanName)
                .put("profilePhoto", photo)
                .put("profilePhotoSource", if (photo.isNotBlank()) "manual" else "")
                .put("profileBg", store.getSettingString("profileBg", ""))
                .put("providerOrder", JSONArray())
                .put("providerOrderAt", 0L)
                .put("savedProvider", "")
                .put("searchHistory", JSONArray())
                .put("media", store.settingsSnapshot().optJSONArray("media") ?: JSONArray())
                // (v2.2.0) A repo added in another profile must not
                // appear in a profile created later either.
                .put("hiddenRepos", JSONArray(hiddenInAnyProfile(doc)))
                // (v2.9.7) Stamp it: an unstamped hidden list
                // loses the hiddenReposAt merge to any older
                // stamped list and the repos reappear here.
                .put("hiddenReposAt", now)
            val profile = JSONObject()
                .put("id", id)
                .put("name", cleanName)
                .put("avatar", avatar)
                .put("photo", photo)
                .put("pinHash", "")
                .put("pinSalt", "")
                .put("createdAt", now)
                .put("updatedAt", now)
                .put(
                    "bundle",
                    JSONObject()
                        .put("settings", settings)
                        .put("library", JSONObject())
                        .put("progress", JSONObject())
                        .put("provOn", JSONObject())
                        .put("provOnAt", JSONObject()),
                )
            if (pin.isNotBlank()) {
                val salt = newSalt()
                profile.put("pinSalt", salt)
                profile.put("pinHash", hashPin(salt, pin))
            }
            profilesOf(doc).put(profile)
            touchMeta(doc)
            if (!saveDoc(doc)) return err("write_failed", "Could not save the profile")
            EngineLogger.log("profiles", "profile created")
            ok(JSONObject().put("id", id))
        }

    /** Edit name/avatar/photo. photo == null keeps, "" clears.
     * Editing a PIN-locked profile always needs its PIN — active
     * or not (owner 2026-12-16). */
    fun update(
        id: String,
        name: String,
        avatar: String,
        photo: String?,
        pin: String,
    ): JSONObject = synchronized(LOCK) {
        val doc = docLocked()
        val profile = find(doc, id) ?: return err("not_found", "Profile not found")
        val isActive = doc.str("activeId", "") == id
        val pinCheck = checkPin(doc, profile, pin)
        if (pinCheck > 0) return pinLockedErr(pinCheck)
        if (pinCheck < 0) {
            return err("pin_required", "Enter this profile's PIN")
        }
        val cleanName = name.trim().take(MAX_NAME)
        if (cleanName.isBlank()) return err("invalid_name", "Name cannot be blank")
        if (photo != null && photo.length > MAX_PHOTO_CHARS) {
            return err("photo_too_large", "Photo is too large")
        }
        if (isActive) captureActiveLocked(doc)
        profile.put("name", cleanName)
        profile.put("avatar", avatar)
        if (photo != null) profile.put("photo", photo)
        profile.put("updatedAt", System.currentTimeMillis())
        touchMeta(doc)
        // (v2.9.0 F6) Save first; live settings only after the
        // document write lands.
        if (!saveDoc(doc)) return err("write_failed", "Could not save the profile")
        if (isActive) {
            store.setSetting("profileName", cleanName)
            if (photo != null) {
                store.setSetting("profilePhoto", photo)
                store.setSetting("profilePhotoSource", if (photo.isNotBlank()) "manual" else "")
            }
        }
        ok()
    }

    /** Set/change/remove PIN. Changing or removing needs the current
     * PIN; setting a first PIN on a non-active profile is allowed
     * from Settings (the account holder is already inside). */
    fun setPin(id: String, currentPin: String, newPin: String): JSONObject =
        synchronized(LOCK) {
            val doc = docLocked()
            val profile = find(doc, id) ?: return err("not_found", "Profile not found")
            if (profile.str("pinHash", "").isNotBlank()) {
                val pinCheck = checkPin(doc, profile, currentPin)
                if (pinCheck > 0) return pinLockedErr(pinCheck)
                if (pinCheck < 0) return err("wrong_pin", "Wrong PIN")
            }
            if (newPin.isNotBlank() && !validPin(newPin)) {
                return err("invalid_pin", "PIN must be 4 to 8 digits")
            }
            clearPinAttempts(profile)
            if (newPin.isBlank()) {
                profile.put("pinHash", "")
                profile.put("pinSalt", "")
            } else {
                val salt = newSalt()
                profile.put("pinSalt", salt)
                profile.put("pinHash", hashPin(salt, newPin))
            }
            profile.put("updatedAt", System.currentTimeMillis())
            touchMeta(doc)
            if (!saveDoc(doc)) return err("write_failed", "Could not save the PIN")
            ok()
        }

    /** Clear a forgotten PIN. Only called by the UI after the account
     * email OTP has been verified (account-holder recovery). */
    fun clearPinAfterOtp(id: String): JSONObject = synchronized(LOCK) {
        val doc = docLocked()
        val profile = find(doc, id) ?: return err("not_found", "Profile not found")
        profile.put("pinHash", "")
        profile.put("pinSalt", "")
        clearPinAttempts(profile)
        profile.put("updatedAt", System.currentTimeMillis())
        touchMeta(doc)
        if (!saveDoc(doc)) return err("write_failed", "Could not clear the PIN")
        ok()
    }

    fun verifyPin(id: String, pin: String): Boolean = synchronized(LOCK) {
        val doc = docLocked()
        val profile = find(doc, id) ?: return false
        checkPin(doc, profile, pin) == 0L
    }

    /** Switch the active profile. Returns changed provider keys in
     * the reply so the engine can load/unload plugins to match. */
    fun switchTo(id: String, pin: String): JSONObject = synchronized(LOCK) {
        val doc = docLocked()
        val target = find(doc, id) ?: return err("not_found", "Profile not found")
        if (doc.str("activeId", "") == id) return ok()
        val pinCheck = checkPin(doc, target, pin)
        if (pinCheck > 0) return pinLockedErr(pinCheck)
        if (pinCheck < 0) return err("wrong_pin", "Wrong PIN")
        captureActiveLocked(doc)
        doc.put("activeId", id)
        touchMeta(doc)
        // (v2.9.0 F6) Persist BEFORE applying the bundle: the
        // old order swapped the live stores first, so a failed
        // save left live data on the new profile while the
        // document still named the old one active.
        if (!saveDoc(doc)) return err("write_failed", "Could not switch profile")
        val changed = applyBundleLocked(target)
        // (v2.9.0 F19) Cached responses belong to the previous
        // profile's provider set/cookies: evict on switch.
        try {
            com.lagradost.cloudstream3.network.clearSharedHttpCache()
        } catch (e: Exception) {
        }
        EngineLogger.log("profiles", "profile switched")
        ok(JSONObject().put("changedProviders", JSONArray(changed)))
    }

    /**
     * Delete a profile (tombstoned so sync does not resurrect it).
     * Rules: the last profile cannot be deleted; a locked profile
     * needs its PIN; deleting the active profile moves to the
     * default (or first unlocked) profile — if every remaining
     * profile is PIN-locked, switch manually first. Deleting the
     * default moves default to the active/first remaining profile.
     */
    fun delete(id: String, pin: String): JSONObject = synchronized(LOCK) {
        val doc = docLocked()
        val arr = profilesOf(doc)
        if (arr.length() <= 1) {
            return err("last_profile", "The last profile cannot be deleted")
        }
        val profile = find(doc, id) ?: return err("not_found", "Profile not found")
        val isActive = doc.str("activeId", "") == id
        val pinCheck = checkPin(doc, profile, pin)
        if (pinCheck > 0) return pinLockedErr(pinCheck)
        if (pinCheck < 0) {
            return err("pin_required", "Enter this profile's PIN")
        }
        var changed = emptyList<String>()
        if (isActive) {
            // Pick an unlocked replacement before deleting anything.
            var replacement: JSONObject? = null
            val defaultId = doc.str("defaultId", "")
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                if (p.str("id", "") == id) continue
                if (p.str("pinHash", "").isNotBlank()) continue
                if (p.str("id", "") == defaultId) {
                    replacement = p
                    break
                }
                if (replacement == null) replacement = p
            }
            if (replacement == null) {
                return err(
                    "switch_first",
                    "Switch to another profile first — the others are PIN-locked",
                )
            }
            changed = applyBundleLocked(replacement)
            doc.put("activeId", replacement.str("id", ""))
        } else {
            captureActiveLocked(doc)
        }
        val kept = JSONArray()
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            if (p.str("id", "") != id) kept.put(p)
        }
        doc.put("profiles", kept)
        if (doc.str("defaultId", "") == id) {
            val fallback = find(doc, doc.str("activeId", ""))
                ?: kept.optJSONObject(0)
            doc.put("defaultId", fallback?.str("id", "") ?: "")
        }
        val tombstones = doc.optJSONArray("tombstones") ?: JSONArray()
        tombstones.put(
            JSONObject().put("id", id).put("deletedAt", System.currentTimeMillis()),
        )
        // Keep the tombstone list bounded (newest 50).
        val trimmed = JSONArray()
        val from = maxOf(0, tombstones.length() - 50)
        for (i in from until tombstones.length()) {
            tombstones.optJSONObject(i)?.let { trimmed.put(it) }
        }
        doc.put("tombstones", trimmed)
        touchMeta(doc)
        if (!saveDoc(doc)) return err("write_failed", "Could not delete the profile")
        EngineLogger.log("profiles", "profile deleted")
        ok(JSONObject().put("changedProviders", JSONArray(changed)))
    }

    /** Making a PIN-locked profile the default needs its PIN too. */
    fun setDefault(id: String, pin: String = ""): JSONObject = synchronized(LOCK) {
        val doc = docLocked()
        val profile = find(doc, id) ?: return err("not_found", "Profile not found")
        val pinCheck = checkPin(doc, profile, pin)
        if (pinCheck > 0) return pinLockedErr(pinCheck)
        if (pinCheck < 0) {
            return err("pin_required", "Enter this profile's PIN")
        }
        captureActiveLocked(doc)
        doc.put("defaultId", id)
        touchMeta(doc)
        if (!saveDoc(doc)) return err("write_failed", "Could not save")
        ok()
    }

    fun setAskOnOpen(ask: Boolean): JSONObject = synchronized(LOCK) {
        val doc = docLocked()
        captureActiveLocked(doc)
        doc.put("askOnOpen", ask)
        touchMeta(doc)
        if (!saveDoc(doc)) return err("write_failed", "Could not save")
        ok()
    }

    /**
     * Boot decision helper: what should happen on app open?
     * "home" (auto-open default, already active or switched),
     * "who" (ask Who's watching), "pin" (default is PIN-locked —
     * PIN screen for the default profile). Switching to an unlocked
     * default happens here; changed provider keys ride the reply.
     */
    fun bootEntry(): JSONObject = synchronized(LOCK) {
        val doc = docLocked()
        val arr = profilesOf(doc)
        if (arr.length() <= 1) return JSONObject().put("entry", "home")
        if (doc.optBoolean("askOnOpen", false)) {
            return JSONObject().put("entry", "who")
        }
        val defaultId = doc.str("defaultId", "")
        val target = find(doc, defaultId) ?: activeOf(doc)
            ?: return JSONObject().put("entry", "home")
        if (doc.str("activeId", "") == target.str("id", "")) {
            // Already on the default: if it is PIN-locked, a fresh
            // app open still asks the PIN (that is the lock's point).
            return if (target.str("pinHash", "").isNotBlank()) {
                JSONObject().put("entry", "pin").put("id", target.str("id", ""))
            } else {
                JSONObject().put("entry", "home")
            }
        }
        if (target.str("pinHash", "").isNotBlank()) {
            return JSONObject().put("entry", "pin").put("id", target.str("id", ""))
        }
        captureActiveLocked(doc)
        doc.put("activeId", target.str("id", ""))
        if (!saveDoc(doc)) {
            return JSONObject().put("entry", "home")
        }
        val changed = applyBundleLocked(target)
        JSONObject()
            .put("entry", "home")
            // (v2.2.0) Explicit switched flag: UI must clear every
            // profile-scoped cache even when ON sets are identical.
            .put("switched", true)
            .put("changedProviders", JSONArray(changed))
    }

    /**
     * (v2.1.38 profile provider delete) True when deleting [repoId]
     * must stay inside the active profile: some OTHER profile has
     * not deleted (hidden) this repo, so a real uninstall would
     * delete the providers from that profile too (owner on-phone
     * 2026-12-16). A real uninstall is allowed only with a single
     * profile, or once every other profile has hidden the repo.
     */
    fun repoDeleteIsPerProfile(repoId: String): Boolean = synchronized(LOCK) {
        val doc = docLocked()
        val arr = profilesOf(doc)
        if (arr.length() <= 1) return false
        captureActiveLocked(doc)
        val activeId = doc.str("activeId", "")
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            if (p.str("id", "") == activeId) continue
            val hidden = p.optJSONObject("bundle")
                ?.optJSONObject("settings")
                ?.optJSONArray("hiddenRepos")
            var isHidden = false
            if (hidden != null) {
                for (j in 0 until hidden.length()) {
                    if (hidden.str(j) == repoId) isHidden = true
                }
            }
            if (!isHidden) return true
        }
        false
    }

    /**
     * (v2.1.38 profile provider leak) A repo added in the active
     * profile must not appear in the other profiles (owner
     * on-phone 2026-12-16): repos/plugins are shared installed
     * state, so visibility is per profile via hiddenRepos. Hide
     * [repoId] in every OTHER profile's bundle; the active profile
     * keeps it. Adding the same repo from another profile unhides
     * it there (repoAdd existing path).
     */
    fun hideRepoInOtherProfiles(repoId: String) = synchronized(LOCK) {
        val doc = docLocked()
        val arr = profilesOf(doc)
        if (arr.length() <= 1) return@synchronized
        captureActiveLocked(doc)
        val activeId = doc.str("activeId", "")
        var changed = false
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            if (p.str("id", "") == activeId) continue
            val bundle = p.optJSONObject("bundle") ?: JSONObject().also { p.put("bundle", it) }
            val settings = bundle.optJSONObject("settings") ?: JSONObject().also { bundle.put("settings", it) }
            val hidden = settings.optJSONArray("hiddenRepos") ?: JSONArray()
            var present = false
            for (j in 0 until hidden.length()) if (hidden.str(j) == repoId) present = true
            if (!present) {
                hidden.put(repoId)
                settings.put("hiddenRepos", hidden)
                // (v2.9.7) Stamp the hide: hiddenRepos merges
                // across devices by hiddenReposAt, and this
                // bundle write carried no stamp, so an older
                // stamped list from another device un-hid the
                // repo here (deleted repo back in this profile).
                settings.put("hiddenReposAt", System.currentTimeMillis())
                p.put("updatedAt", System.currentTimeMillis())
                changed = true
            }
            // (v2.1.44 profile isolation) Also force this repo's
            // providers OFF inside the other profile's bundle, so
            // the bundle itself is clean — visibility hiding alone
            // left ON rows that search/tabs could still read.
            val provOn = bundle.optJSONObject("provOn")
            if (provOn != null) {
                val keys = provOn.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (k.startsWith("$repoId|") && provOn.optBoolean(k, false)) {
                        provOn.put(k, false)
                        changed = true
                    }
                }
            }
        }
        if (changed) {
            touchMeta(doc)
            saveDoc(doc)
        }
    }

    /** (v2.9.0 F14) Re-key every profile bundle when a repo
     * identity folds: provOn/provOnAt keys, hiddenRepos,
     * providerOrder and savedProvider in NON-active bundles
     * kept the dropped id, so switching profile resurrected a
     * dead repo identity (providers OFF / repo visible again). */
    fun rekeyRepoId(oldRepoId: String, newRepoId: String) {
        if (oldRepoId == newRepoId) return
        synchronized(LOCK) {
            val doc = loadDoc() ?: return
            var changed = false
            val arr = profilesOf(doc)
            for (i in 0 until arr.length()) {
                val bundle = arr.optJSONObject(i)
                    ?.optJSONObject("bundle") ?: continue
                for (section in listOf("provOn", "provOnAt")) {
                    val map = bundle.optJSONObject(section) ?: continue
                    val out = JSONObject()
                    val keys = map.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val nk = if (k.startsWith("$oldRepoId|")) {
                            changed = true
                            "$newRepoId|" + k.substringAfter("|")
                        } else k
                        if (section == "provOnAt") {
                            val at = map.optLong(k, 0L)
                            if (at >= out.optLong(nk, 0L)) out.put(nk, at)
                        } else if (!out.has(nk)) {
                            out.put(nk, map.opt(k))
                        } else {
                            // (F14) Collision: latest decision
                            // wins, never first/OR (an older ON
                            // must not resurrect a newer OFF).
                            val atMap = bundle.optJSONObject("provOnAt")
                            val existingKey = if (nk == k) {
                                "$oldRepoId|" + k.substringAfter("|")
                            } else k
                            val thisAt = atMap?.optLong(k, 0L) ?: 0L
                            val otherAt =
                                atMap?.optLong(existingKey, 0L) ?: 0L
                            if (thisAt > otherAt) out.put(nk, map.opt(k))
                        }
                    }
                    bundle.put(section, out)
                }
                val settings = bundle.optJSONObject("settings") ?: continue
                for (listKey in listOf("hiddenRepos", "providerOrder")) {
                    val list = settings.optJSONArray(listKey) ?: continue
                    val next = JSONArray()
                    val seen = mutableSetOf<String>()
                    for (j in 0 until list.length()) {
                        var v = list.str(j)
                        if (v == oldRepoId) {
                            v = newRepoId
                            changed = true
                        } else if (v.startsWith("$oldRepoId|")) {
                            v = "$newRepoId|" + v.substringAfter("|")
                            changed = true
                        }
                        if (v.isNotBlank() && seen.add(v)) next.put(v)
                    }
                    settings.put(listKey, next)
                }
                val saved = settings.str("savedProvider", "")
                if (saved.startsWith("$oldRepoId|")) {
                    settings.put(
                        "savedProvider",
                        "$newRepoId|" + saved.substringAfter("|"),
                    )
                    changed = true
                }
            }
            if (changed) saveDoc(doc)
        }
    }

    // ---- purge helpers (bundle half) ----
    // Live rows/order/saved + admin config are EngineStore's
    // half (purgeProviderKeys / purgeRepoProviderState); a full
    // purge calls both. hiddenRepos is deliberately left alone:
    // it is per-profile visibility, and dropping it would let a
    // later re-add in one profile leak into the others.

    /** Remove provider [keys] from EVERY profile bundle
     * (provOn/provOnAt, providerOrder, savedProvider),
     * including the active profile's stored bundle — capture
     * from live stores would re-add them, so pair with
     * EngineStore.purgeProviderKeys. Changed profiles get a
     * fresh updatedAt so the purge wins the sync merge.
     * Returns entries removed. */
    fun purgeProviderKeysFromBundles(keys: Collection<String>): Int =
        synchronized(LOCK) {
            val doomed = keys.filter { it.contains("|") }.toSet()
            if (doomed.isEmpty()) return@synchronized 0
            val doc = loadDoc() ?: return@synchronized 0
            var removed = 0
            val arr = profilesOf(doc)
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                val bundle = p.optJSONObject("bundle") ?: continue
                var n = 0
                for (section in listOf("provOn", "provOnAt")) {
                    val map = bundle.optJSONObject(section) ?: continue
                    for (k in doomed) {
                        if (map.has(k)) {
                            map.remove(k)
                            n++
                        }
                    }
                }
                val settings = bundle.optJSONObject("settings")
                if (settings != null) {
                    val order = settings.optJSONArray("providerOrder")
                    if (order != null) {
                        val kept = JSONArray()
                        for (j in 0 until order.length()) {
                            val k = order.str(j)
                            if (k.isNotBlank() && k !in doomed) kept.put(k)
                        }
                        n += order.length() - kept.length()
                        settings.put("providerOrder", kept)
                    }
                    if (settings.str("savedProvider", "") in doomed) {
                        settings.put("savedProvider", "")
                        n++
                    }
                }
                if (n > 0) {
                    removed += n
                    p.put("updatedAt", System.currentTimeMillis())
                }
            }
            if (removed > 0) saveDoc(doc)
            removed
        }

    /** Remove every provider of [repoId] from EVERY profile
     * bundle (same sections as purgeProviderKeysFromBundles).
     * Global-delete helper only — per-profile repo delete is
     * hiddenRepos. Pair with EngineStore.purgeRepoProviderState.
     * Returns entries removed. */
    fun purgeRepoFromBundles(repoId: String): Int = synchronized(LOCK) {
        if (repoId.isBlank()) return@synchronized 0
        val doc = loadDoc() ?: return@synchronized 0
        val prefix = "$repoId|"
        var removed = 0
        val arr = profilesOf(doc)
        for (i in 0 until arr.length()) {
            val p = arr.optJSONObject(i) ?: continue
            val bundle = p.optJSONObject("bundle") ?: continue
            var n = 0
            for (section in listOf("provOn", "provOnAt")) {
                val map = bundle.optJSONObject(section) ?: continue
                for (k in map.keys().asSequence().toList()) {
                    if (k.startsWith(prefix)) {
                        map.remove(k)
                        n++
                    }
                }
            }
            val settings = bundle.optJSONObject("settings")
            if (settings != null) {
                val order = settings.optJSONArray("providerOrder")
                if (order != null) {
                    val kept = JSONArray()
                    for (j in 0 until order.length()) {
                        val k = order.str(j)
                        if (k.isNotBlank() && !k.startsWith(prefix)) kept.put(k)
                    }
                    n += order.length() - kept.length()
                    settings.put("providerOrder", kept)
                }
                if (settings.str("savedProvider", "").startsWith(prefix)) {
                    settings.put("savedProvider", "")
                    n++
                }
            }
            if (n > 0) {
                removed += n
                p.put("updatedAt", System.currentTimeMillis())
            }
        }
        if (removed > 0) saveDoc(doc)
        removed
    }

    /** Scrub every bundle against the current provider
     * tombstones and persist. Call after merging imported
     * tombstones so stored bundles cannot resurrect a removed
     * provider on the next switch/export. Decisions newer
     * than a tombstone are kept. Returns entries removed.
     * (Export already scrubs its copy; this cleans the
     * stored document itself.) */
    fun scrubTombstonedFromBundles(): Int = synchronized(LOCK) {
        val doc = loadDoc() ?: return@synchronized 0
        val (removed, _) = scrubDocTombstones(doc)
        if (removed > 0) saveDoc(doc)
        removed
    }

    // ---- sync export / import ----

    /**
     * The profiles document for a snapshot. [includeSecrets] true =
     * account-private cloud snapshot (PIN hashes + photos ride, so
     * reinstall+login restores locks and pictures); false =
     * shareable file backup (hashes and photos stripped).
     */
    fun exportDoc(includeSecrets: Boolean): JSONObject = synchronized(LOCK) {
        val doc = docLocked()
        captureActiveLocked(doc)
        if (!saveDoc(doc)) {
            EngineLogger.log("profiles", "export capture save failed")
        }
        val copy = JSONObject(doc.toString())
        // Export scrub: no bundle in the snapshot may carry a
        // tombstoned provider ON / in its order / as saved —
        // a stale non-active bundle riding the snapshot is what
        // resurrected removed providers on other devices.
        scrubDocTombstones(copy)
        if (!includeSecrets) {
            val arr = profilesOf(copy)
            for (i in 0 until arr.length()) {
                val p = arr.optJSONObject(i) ?: continue
                p.put("pinHash", "")
                p.put("pinSalt", "")
                p.put("photo", "")
                p.optJSONObject("bundle")?.optJSONObject("settings")
                    ?.put("profilePhoto", "")
            }
        }
        copy
    }

    /**
     * Merge an imported profiles document (cloud pull / file
     * restore). Per profile, the newer updatedAt wins; tombstones
     * delete older copies; default/askOnOpen follow the newer
     * metaUpdatedAt. The local active profile stays active (its live
     * data was already merged by the top-level import); if the local
     * document was never user-managed (fresh install) and the import
     * carries profiles, the import replaces it wholesale and the
     * snapshot's active profile becomes active — that is the reinstall+login
     * restore. Returns changed provider keys when the active bundle
     * was (re)applied.
     */
    /** (v2.8.0 sync desired-state) Merge one incoming bundle's
     * provider decisions into the local bundle BY DECISION TIME
     * (provOnAt), and its hiddenRepos by hiddenReposAt. The
     * wholesale newer-updatedAt bundle adoption below must not
     * lose a synced provider change that landed in the account
     * snapshot while this device had newer local library /
     * progress in the same profile (captureActiveLocked bumps
     * the local updatedAt at pull time), nor revert a newer
     * local manual toggle. Returns true when the local bundle
     * changed. */
    private fun mergeBundleDecisions(local: JSONObject, incoming: JSONObject): Boolean {
        val localBundle = local.optJSONObject("bundle") ?: JSONObject()
            .also { local.put("bundle", it) }
        val incBundle = incoming.optJSONObject("bundle") ?: return false
        var changed = false
        val localOn = localBundle.optJSONObject("provOn") ?: JSONObject()
            .also { localBundle.put("provOn", it) }
        val localAt = localBundle.optJSONObject("provOnAt") ?: JSONObject()
            .also { localBundle.put("provOnAt", it) }
        val incOn = incBundle.optJSONObject("provOn")
        val incAt = incBundle.optJSONObject("provOnAt")
        if (incOn != null) {
            val keys = incOn.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (!k.contains("|")) continue
                val incomingAt = incAt?.optLong(k, 0L) ?: 0L
                val localDecisionAt = localAt.optLong(k, 0L)
                // Tombstone gate: a removed provider's stale ON
                // (decision at/before the removal) never merges
                // in, whatever the bundle timestamps say. A
                // decision newer than the tombstone is a re-add
                // + toggle and merges normally.
                if (store.isProviderTombstoned(k, incomingAt)) continue
                if (!localOn.has(k) || incomingAt > localDecisionAt) {
                    if (!localOn.has(k) ||
                        localOn.optBoolean(k, false) != incOn.optBoolean(k, false) ||
                        localDecisionAt != incomingAt
                    ) changed = true
                    localOn.put(k, incOn.optBoolean(k, false))
                    localAt.put(k, incomingAt)
                }
            }
        }
        // Remove tombstoned entries already sitting in the
        // local bundle (gate alone left them to be applied /
        // re-exported). Local decisions newer than the
        // tombstone survive via the scrub's decision check;
        // order/saved are scrubbed with the merged times.
        if (scrubBundleTombstones(localBundle) > 0) changed = true
        val incSettings = incBundle.optJSONObject("settings")
        val localSettings = localBundle.optJSONObject("settings") ?: JSONObject()
            .also { localBundle.put("settings", it) }
        val incHiddenAt = (incSettings?.opt("hiddenReposAt") as? Number)?.toLong() ?: 0L
        val localHiddenAt = (localSettings.opt("hiddenReposAt") as? Number)?.toLong() ?: 0L
        if (incSettings != null && incHiddenAt > 0L && incHiddenAt > localHiddenAt &&
            incSettings.has("hiddenRepos")
        ) {
            localSettings.put("hiddenRepos", JSONArray(incSettings.optJSONArray("hiddenRepos")?.toString() ?: "[]"))
            localSettings.put("hiddenReposAt", incHiddenAt)
            changed = true
        }
        return changed
    }

    /** (v2.9.0 F6) Merge library/progress rows of two bundles
     * by updatedAt (newest row wins, tombstones included) so
     * adopting the newer profile document cannot drop a newer
     * local row the other device had not seen yet. */
    private fun mergeBundleRows(local: JSONObject, incoming: JSONObject) {
        val localBundle = local.optJSONObject("bundle") ?: return
        val incBundle = incoming.optJSONObject("bundle") ?: return
        for (section in listOf("library", "progress")) {
            val incRows = incBundle.optJSONObject(section) ?: continue
            val localRows = localBundle.optJSONObject(section)
                ?: JSONObject().also { localBundle.put(section, it) }
            val keys = incRows.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val incRow = incRows.optJSONObject(k) ?: continue
                val localRow = localRows.optJSONObject(k)
                if (localRow == null ||
                    incRow.optLong("updatedAt", 0L) >=
                    localRow.optLong("updatedAt", 0L)
                ) {
                    localRows.put(k, JSONObject(incRow.toString()))
                }
            }
        }
    }

    fun mergeImported(incoming: JSONObject?): List<String> = synchronized(LOCK) {
        if (incoming == null) return emptyList()
        val incomingProfiles = incoming.optJSONArray("profiles") ?: return emptyList()
        if (incomingProfiles.length() == 0) return emptyList()
        val doc = docLocked()

        if (!doc.optBoolean("userManaged", false) &&
            profilesOf(doc).length() <= 1
        ) {
            // Fresh device: take the account's profiles as-is.
            // (v2.1.39 sync audit) Land on the profile that was
            // ACTIVE when the snapshot was taken, not the default:
            // a repo added in a non-default profile is hidden in
            // the default (hiddenRepos) with its providers OFF
            // there, so adopting the default after clear+login
            // showed no providers and forced a manual re-add —
            // restore must come back exactly as left. The default
            // still governs later cold boots (bootEntry).
            val adopted = JSONObject(incoming.toString())
            val target = find(adopted, adopted.str("activeId", ""))
                ?: find(adopted, adopted.str("defaultId", ""))
                ?: profilesOf(adopted).optJSONObject(0)
                ?: return emptyList()
            adopted.put("activeId", target.str("id", ""))
            adopted.put("userManaged", true)
            // Wholesale adopt must not import a removed provider
            // ON in any bundle (tombstones merged before this
            // in the import path; applyBundleLocked re-checks).
            scrubDocTombstones(adopted)
            if (!saveDoc(adopted)) {
                EngineLogger.log("profiles", "adopted profiles save failed")
                return emptyList()
            }
            val changed = applyBundleLocked(target)
            EngineLogger.log("profiles", "profiles adopted from account snapshot")
            return changed
        }

        captureActiveLocked(doc)
        // (v2.9.0 F6) LinkedHashMap: HashMap iteration scrambled
        // the user's profile order on every sync merge.
        val localById = LinkedHashMap<String, JSONObject>()
        val localArr = profilesOf(doc)
        for (i in 0 until localArr.length()) {
            val p = localArr.optJSONObject(i) ?: continue
            localById[p.str("id", "")] = p
        }
        // Tombstones: union, newest deletedAt per id.
        val tombById = HashMap<String, Long>()
        fun readTombstones(src: JSONObject) {
            val t = src.optJSONArray("tombstones") ?: return
            for (i in 0 until t.length()) {
                val row = t.optJSONObject(i) ?: continue
                val id = row.str("id", "")
                val at = row.optLong("deletedAt", 0L)
                if (id.isNotBlank() && at > (tombById[id] ?: 0L)) tombById[id] = at
            }
        }
        readTombstones(doc)
        readTombstones(incoming)

        val activeId = doc.str("activeId", "")
        var activeBundleToApply: JSONObject? = null
        var activeDecisionsChanged = false
        for (i in 0 until incomingProfiles.length()) {
            val inc = incomingProfiles.optJSONObject(i) ?: continue
            val id = inc.str("id", "")
            if (id.isBlank()) continue
            val deletedAt = tombById[id] ?: 0L
            if (deletedAt > inc.optLong("updatedAt", 0L)) continue
            val local = localById[id]
            // (v2.8.0) Provider decisions + hiddenRepos merge by
            // their own stamps first, whatever the wholesale
            // bundle comparison below decides.
            if (local != null && mergeBundleDecisions(local, inc) && id == activeId) {
                activeDecisionsChanged = true
            }
            if (local != null &&
                inc.optLong("updatedAt", 0L) <= local.optLong("updatedAt", 0L)
            ) {
                // (v2.9.0 F6) Older document, possibly newer rows:
                // merge rows by their own timestamps either way.
                mergeBundleRows(local, inc)
            }
            when {
                local == null -> {
                    // New profile adopted wholesale: scrub its
                    // bundle like every other merge path.
                    val adopted = JSONObject(inc.toString())
                    adopted.optJSONObject("bundle")?.let {
                        scrubBundleTombstones(it)
                    }
                    localById[id] = adopted
                }
                inc.optLong("updatedAt", 0L) > local.optLong("updatedAt", 0L) -> {
                    if (id == activeId) {
                        // (profile isolation fix) The top-level
                        // snapshot merge is profile-blind, so it is
                        // skipped when a profiles document rides the
                        // snapshot; a newer copy of the ACTIVE
                        // profile is applied from its own bundle
                        // below instead. A stripped file backup must
                        // not wipe a local lock/photo.
                        val adopted = JSONObject(inc.toString())
                        if (adopted.str("pinHash", "").isBlank() &&
                            local.str("pinHash", "").isNotBlank()
                        ) {
                            adopted.put("pinHash", local.str("pinHash", ""))
                            adopted.put("pinSalt", local.str("pinSalt", ""))
                        }
                        if (adopted.str("photo", "").isBlank() &&
                            local.str("photo", "").isNotBlank()
                        ) {
                            adopted.put("photo", local.str("photo", ""))
                        }
                        mergeBundleDecisions(adopted, local)
                        mergeBundleRows(adopted, local)
                        localById[id] = adopted
                        activeBundleToApply = adopted
                    } else {
                        val adopted = JSONObject(inc.toString())
                        // A shareable file backup strips PIN hashes
                        // and photos: restoring one must not wipe a
                        // lock or picture this device already has.
                        if (adopted.str("pinHash", "").isBlank() &&
                            local.str("pinHash", "").isNotBlank()
                        ) {
                            adopted.put("pinHash", local.str("pinHash", ""))
                            adopted.put("pinSalt", local.str("pinSalt", ""))
                        }
                        if (adopted.str("photo", "").isBlank() &&
                            local.str("photo", "").isNotBlank()
                        ) {
                            adopted.put("photo", local.str("photo", ""))
                        }
                        mergeBundleDecisions(adopted, local)
                        mergeBundleRows(adopted, local)
                        localById[id] = adopted
                    }
                }
            }
        }
        // Apply tombstones to local copies (never the active one —
        // deleting the profile in use from another device waits
        // until it is no longer active here). Order is stable:
        // existing local order first, then incoming-only profiles
        // in incoming order — HashMap iteration used to reshuffle
        // profiles (and the snapshot hash) on every pull.
        val kept = JSONArray()
        val keptIds = HashSet<String>()
        fun keepProfile(id: String) {
            if (!keptIds.add(id)) return
            val p = localById[id] ?: return
            val deletedAt = tombById[id] ?: 0L
            if (deletedAt > p.optLong("updatedAt", 0L) && id != activeId) return
            kept.put(p)
        }
        for (i in 0 until localArr.length()) {
            localArr.optJSONObject(i)?.str("id", "")?.let { keepProfile(it) }
        }
        for (i in 0 until incomingProfiles.length()) {
            incomingProfiles.optJSONObject(i)?.str("id", "")
                ?.let { keepProfile(it) }
        }
        if (kept.length() == 0) return emptyList()
        doc.put("profiles", kept)
        val tombArr = JSONArray()
        for ((id, at) in tombById.entries.sortedBy { it.key }) {
            tombArr.put(JSONObject().put("id", id).put("deletedAt", at))
        }
        doc.put("tombstones", tombArr)
        if (incoming.optLong("metaUpdatedAt", 0L) > doc.optLong("metaUpdatedAt", 0L)) {
            val incDefault = incoming.str("defaultId", "")
            if (find(doc, incDefault) != null) doc.put("defaultId", incDefault)
            doc.put("askOnOpen", incoming.optBoolean("askOnOpen", false))
            doc.put("metaUpdatedAt", incoming.optLong("metaUpdatedAt", 0L))
        }
        if (find(doc, doc.str("defaultId", "")) == null) {
            doc.put("defaultId", activeId)
        }
        // Final scrub of every kept bundle (local-only profiles
        // never went through mergeBundleDecisions): stored
        // bundles must not keep a removed provider for the next
        // switch/export. If the active bundle was scrubbed, it
        // is applied below so the live rows go OFF too instead
        // of captureActiveLocked re-capturing the stale ON.
        val (_, activeScrubbed) = scrubDocTombstones(doc)
        // Apply a newer active-profile bundle to the live stores;
        // otherwise re-capture active so its bundle matches live.
        var changed = emptyList<String>()
        val toApply = activeBundleToApply
            ?: if (activeDecisionsChanged || activeScrubbed) {
                find(doc, activeId)
            } else {
                null
            }
        if (toApply != null && find(doc, activeId) === toApply) {
            changed = applyBundleLocked(toApply)
        }
        captureActiveLocked(doc)
        if (!saveDoc(doc)) {
            EngineLogger.log("profiles", "merged profiles save failed")
        }
        EngineLogger.log("profiles", "profiles merged from snapshot")
        changed
    }
}
