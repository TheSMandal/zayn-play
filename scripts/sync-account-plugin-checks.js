// SYNC / ACCOUNT / PLUGIN-UPDATE CHECKS — Zayn Play
// Node, no deps. Exit 0 iff 0 FAIL.
// Usage: node scripts/sync-account-plugin-checks.js [tree]
// Static invariants for the logout/login repo-loss, settings-sync
// gaps, excessive unchanged sync writes, and plugin auto-update
// scheduling fixes. Each check names the defect it guards.
const fs = require('fs');
const path = require('path');

const TREE = process.argv[2] || path.join(__dirname, '..');
let passes = 0, failures = 0;
const failed = [];
function check(name, ok, detail) {
  if (ok) { passes++; console.log('PASS ' + name); }
  else { failures++; failed.push(name); console.log('FAIL ' + name + (detail ? ' — ' + detail : '')); }
}
function read(rel) { return fs.readFileSync(path.join(TREE, rel), 'utf8'); }
function has(src, needle) { return src.includes(needle); }
function count(src, needle) { return src.split(needle).length - 1; }

const store = read('app/src/main/java/app/netlify/zaynplay/engine/EngineStore.kt');
const engine = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const cloud = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynCloud.kt');
const backup = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynBackup.kt');
const prefs = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynPrefsStore.kt');
const profiles = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynProfiles.kt');
const account = read('account-ui/src/main/java/app/netlify/zaynplay/ui/account/AccountViewModel.kt');
const providers = read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersViewModel.kt');
const browse = read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/BrowseViewModel.kt');
const main = read('app/src/main/java/app/netlify/zaynplay/MainActivity.kt');
const homeEngine = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeEngine.kt');

// ---- logout/login repo loss: owner marker ----
check('missing owner marker never wipes by itself',
  has(engine, 'A MISSING owner marker never wipes by itself') &&
  has(engine, 'val provenDifferent = markerKnown'));
check('proven different account still wipes (strict isolation)',
  has(engine, 'if (!provenDifferent)') &&
  has(engine, 'store.wipeAccountData()'));
check('stored cloudEmail disagreement still proves different account',
  has(engine, 'storedEmail.isBlank() || loginEmail.isBlank()'));
check('unknown@local marker treated as missing, not different',
  has(engine, 'ownerEmail != "unknown@local"'));
check('central sign-out marks owner before token removal',
  cloud.indexOf('store.setDataOwner("", email)') >= 0 &&
  cloud.indexOf('store.setDataOwner("", email)') <
    cloud.indexOf('store.removeAccount(PROVIDER)'));
check('setDataOwner never merges old id onto new email',
  has(store, 'val different = (id.isNotBlank()') &&
  has(store, 'val mergedId = if (different) id else id.ifBlank { curId }'));
check('setDataOwner blank-email mark keeps known id',
  has(store, 'newEmail.ifBlank { curEmail }'));

// ---- tombstone vs legacy addedAt=0 ----
// v2.10.1 staging already had the stronger prefs-map store
// (PREFS_JSON_MAP_KEYS + legacy Room max-merge + stamp
// normalisation); the port keeps it instead of the older
// PREFS_MAP_KEYS/prefsMap shape.
check('repo/provider tombstone maps persist via prefs (not dropped Room map)',
  has(store, 'private val PREFS_JSON_MAP_KEYS = setOf(') &&
  has(store, 'KEY_REMOVED_PROVIDERS, KEY_REPO_TOMBSTONES, KEY_REPO_ADDED_AT') &&
  has(store, 'in PREFS_JSON_MAP_KEYS -> prefsJsonMap(key)') &&
  has(store, 'in PREFS_JSON_MAP_KEYS -> writePrefsJsonMap(key, map)'));
check('repo addedAt exported per repo',
  has(backup, '.put(\n                        "addedAt",') ||
  has(backup, '"addedAt",'));
check('repoAdd records addedAt (new and re-add)',
  count(engine, 'store.recordRepoAddedAt(') >= 3);
check('tombstone ordered against addedAt/savedAt/decision, legacy presence wins',
  has(engine, 'val legacyPresenceWins = addedAt <= 0L') &&
  has(engine, '(addedAt > tombAt)') &&
  has(engine, 'localTombAt <= incomingTombAt'));
check('newer local tombstone still blocks legacy snapshot repo',
  has(engine, 'val localTombstonesBefore = repoTombstones()'));
check('synced deletion respects newer local addedAt',
  has(engine, 'if (repoAddedAt(repo.url) > tombAt ||') &&
  has(engine, 'hasDecisionNewerThan(rid, tombAt)'));
check('snapshot savedAt alone never resurrects a deleted repo',
  !has(engine, '(snapshotSavedAt > tombAt)') &&
  has(engine, 'val legacyPresenceWins = addedAt <= 0L'));

// ---- settings sync gaps ----
check('every Settings change marks dirty synchronously in same edit',
  has(store, 'entries[SETTINGS_PREFIX + "cloudSyncDirtyAt"]') &&
  has(store, 'key !in NON_DIRTY_SETTING_KEYS && !syncDirtySuppressedNow()'));
check('identity/bookkeeping/session keys never dirty',
  has(store, '"cloudSyncDirtyAt",') && has(store, '"savedProvider",'));
check('reset writes only changed values and marks dirty',
  has(store, 'if (isSettingValueCurrent(key, def)) continue') &&
  has(store, 'if (changed == 0) return 0'));
check('resetSettings schedules coalesced push',
  /settingsReset[\s\S]{0,600}scheduleCloudBackup\(\)/.test(account));
check('ProvidersViewModel.setSetting schedules sync',
  has(providers, 'var onSettingsChanged') &&
  has(providers, 'onSettingsChanged?.invoke()') &&
  has(main, 'pvm.onSettingsChanged = { accountViewModel?.scheduleCloudBackup() }'));
check('search history schedules sync',
  has(browse, 'if (list != previous) onSettingsChanged?.invoke()') &&
  has(main, 'bvm.onSettingsChanged = { accountViewModel?.scheduleCloudBackup() }'));
check('dirty watcher pushes writes from screens without callbacks',
  has(main, 'engineStore.cloudSyncDirtyAt() > 0L') &&
  // markDirty=false: watcher must not re-stamp the flag it is
  // only turning into a push (it would stay newer than every
  // export that carried it).
  has(main, 'accountViewModel?.scheduleCloudBackup(markDirty = false)'));
check('scheduleCloudBackup marks dirty synchronously before debounce',
  account.indexOf('store.markCloudSyncDirty()') >= 0 &&
  account.indexOf('store.markCloudSyncDirty()') <
    account.indexOf('cloudPushJob = viewModelScope.launch'));
check('HomeSettings exposes synchronous dirty mark',
  has(homeEngine, 'fun markCloudSyncDirty(): Boolean = false') &&
  has(store, 'override fun markCloudSyncDirty(): Boolean'));
check('coalesced push has max wait and failure backoff',
  has(account, 'firstAt + 30_000L') &&
  has(account, 'cloudPushLastFailedAt + 60_000L'));

// ---- excessive unchanged sync writes ----
check('setSetting unchanged value is a no-op',
  has(store, 'if (isSettingValueCurrent(key, value)) return null'));
check('prefs identical wrapper/batch/remove are no-ops',
  has(prefs, 'if (cache[fullKey] == wrapper) return true') &&
  has(prefs, 'val changed = entries.filter') &&
  has(prefs, 'if (!cache.containsKey(fullKey)) return true'));
check('providerOrderAt restamps only on real reorder',
  has(engine, 'if (changed && key == "providerOrder")'));
check('import suppresses dirty marking (no restore push-back loop)',
  has(engine, 'store.suppressSyncDirtySuspend') &&
  has(store, 'suspend fun <T> suppressSyncDirtySuspend'));
check('snapshot hash excludes savedAt and downloads',
  has(account, 'copy.remove("savedAt")') &&
  has(account, 'copy.remove("downloads")'));
// Content hash is separate from the raw ETag hash in staging:
// lastSyncHash stays the Worker ETag identity, the content
// hash (savedAt/downloads excluded) drives suppression.
check('unchanged push suppressed (no POST)',
  has(account, 'if (hash.isNotBlank() && hash == lastSyncContentHash)'));
check('content hash never mints an ETag',
  !has(account, 'lastSyncEtag = "\\"" + hash + "\\""') &&
  !has(account, 'lastSyncEtag = "\\"" + contentHash + "\\""'));
check('restore push-back only when merged state differs',
  has(account, 'if (mergedHash.isBlank() || mergedHash != lastSyncContentHash)'));
check('pull recognises unchanged content hash',
  has(account, 'val contentHash = snapshotHash(snapshot)') &&
  has(account, 'contentHash == lastSyncContentHash'));
check('dirty cleared only if stamp unchanged during push',
  has(account, 'private suspend fun clearDirtyIfUnchanged'));
check('applySyncedProviderConfig equal stamp reapplies only on diff',
  has(store, 'lockedAt == localLockedAt && lockDiffers') &&
  has(store, 'configAt == localConfigAt && configDiffers') &&
  !has(store, 'lockedAt >= localLockedAt') &&
  !has(store, 'configAt >= localConfigAt'));
check('recordAdminProvider/Repo do not bump configAt when unchanged',
  has(store, 'if (next == current) return') &&
  has(store, 'if (repoId in current) return'));
check('mirror never invents a fresh configAt',
  has(store, 'val configAt = entry.optLong("configAt", 0L)') &&
  !has(store, 'entry.optLong("configAt", System.currentTimeMillis())'));
check('mutateAdminLock unchanged entry does not rewrite',
  has(store, 'if (canonicalJson(entry) == before'));
check('merge row/provider maps skip identical entries',
  has(engine, 'store.canonicalJson(oldEntry) == store.canonicalJson(newEntry)') &&
  has(engine, 'if (count > 0) store.writeJsonMap(key, merged)'));
check('profiles merge order stable, canonical change detection',
  has(profiles, 'store.canonicalJson(bundle)') &&
  has(profiles, 'tombById.entries.sortedBy { it.key }'));

// ---- plugin auto update ----
check('login completion schedules plugin auto-update force-fresh',
  /restoreOrUpload\(\)[\s\S]{0,900}schedulePluginUpdateCheck\(force = true\)/.test(account));
check('app-open schedules plugin auto-update',
  count(account, 'schedulePluginUpdateCheck(force = false)') >= 3);
check('plugin schedule arm exists and persists pending',
  has(engine, '"pluginUpdateSchedule"') &&
  has(engine, 'store.setPluginUpdatePending(manual, force)'));
check('busy check preserves manual/force pending',
  has(engine, 'Busy must not lose the request') &&
  has(store, 'fun setPluginUpdatePending(manual: Boolean, force: Boolean)'));
check('offline dead repos keep force pending and retry',
  has(engine, 'dead > 0 -> {') &&
  has(engine, 'store.setPluginUpdatePending(sweepManual, sweepForce)') &&
  // Capped exponential backoff, not the old indefinite 120 s loop.
  has(engine, 'drainPluginUpdatePending(pluginUpdateDeadRetryDelayMs())') &&
  !has(engine, 'drainPluginUpdatePending(120_000L)'));
check('completed check clears pending only when flags covered',
  has(engine, 'store.clearPluginUpdatePending()') &&
  has(engine, 'pending.optBoolean("manual", false)'));
// Staging sweep always force-fetches manifests (repo, true);
// forceFresh additionally bypasses the auto throttle and is
// persisted as pending until a sweep completes.
check('force-fresh bypasses manifest cache, auto respects plugAutoUpd',
  has(engine, 'RepositoryManager.getRepoPluginsResult(repo, true)') &&
  has(engine, 'forceFresh: Boolean') &&
  has(engine, 'if (!manual && !store.getSettingBoolean("plugAutoUpd", true))'));
check('pending manual/force OR-merge, never downgraded',
  has(store, 'val mergedManual = manual ||') &&
  has(store, 'val mergedForce = force || manual ||'));

console.log(`\n${passes} pass, ${failures} fail`);
if (failures > 0) {
  console.log('FAILED: ' + failed.join('; '));
  process.exit(1);
}
