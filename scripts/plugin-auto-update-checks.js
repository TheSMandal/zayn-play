#!/usr/bin/env node
// Checks for the plugin auto-update + CNC title-lane TEST round.
// Static source assertions PLUS a behavioural model of the two
// decision tables (sweep eligibility / update decision and
// sub-provider reconcile). The model mirrors the Kotlin rules;
// phone proof is separate and still required.
const fs = require('fs');
const path = require('path');
const root = path.join(__dirname, '..');
const read = (p) => fs.readFileSync(path.join(root, p), 'utf8');
const ze = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const store = read('app/src/main/java/app/netlify/zaynplay/engine/EngineStore.kt');
const rm = read('app/src/main/java/com/lagradost/cloudstream3/plugins/RepositoryManager.kt');
const ma = read('app/src/main/java/app/netlify/zaynplay/MainActivity.kt');
const pvm = read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersViewModel.kt');
const te = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/TitleEnrichment.kt');
let pass = 0, fail = 0;
const check = (name, ok) => { if (ok) pass++; else { fail++; console.log('FAIL', name); } };

// ---- static: auto trigger exists and is silent ----
check('scheduler exists', ze.includes('fun scheduleAutoPluginUpdate'));
check('open trigger force', ma.includes('scheduleAutoPluginUpdate("open", force = true)'));
check('resume trigger force', ma.includes('scheduleAutoPluginUpdate("resume", force = true)'));
check('setting ON triggers', ze.includes('key == "plugAutoUpd" && value == true'));
check('6h throttle + 30m retry', ze.includes('PLUGIN_AUTO_THROTTLE_MS = 6 * 60 * 60_000L') && ze.includes('PLUGIN_AUTO_RETRY_MS = 30 * 60_000L'));
check('persisted auto state', store.includes('KEY_PLUGIN_AUTO') && store.includes('fun pluginAutoState'));
check('signed-in + banned gate', ze.includes('!cloudSignedIn() || cloudBannedRecord() != null'));
check('offline precheck retry', ze.includes('Offline precheck'));
check('manual joins in-flight (no busy error)', ze.includes('JOINS it') && !ze.includes('err("busy", "An update check is already running")'));
check('hidden repo filter', ze.includes('if (id in hidden) continue'));
check('admin visible filter', ze.includes('store.adminProviderVisible(id, it)'));
check('generation recheck', ze.includes('pluginAccountGeneration() != generation'));
check('hash equal up-to-date', ze.includes('if (fileHash != null && currentHash == fileHash) continue'));
check('missing stored/file repair', ze.includes('stored == null || !file.exists()'));
check('wifiOnly deferral', ze.includes('wifiBlocked') && ze.includes('deferredList.put(p.name)'));
check('selected first then ON order', ze.includes('compareByDescending<PluginUpdateCandidate> { it.selected }'));
check('bulk gate permit', ze.includes('providerLoadGate.withPermit'));
check('playback yield', ze.includes('TitleEnricher.playbackActive'));
check('prev rollback', ze.includes('file.name + ".prev"') && ze.includes('rollbackPlugin(repo, p, stored, file, prevFile, hadOld)'));
check('zero-API rollback', ze.includes('expectApis && newApis.isEmpty()'));
check('failed-hash stamp', ze.includes('failedHashes.put(stampKey, it)'));
check('manual retries stamped hash', ze.includes('if (!manual && fileHash != null'));
check('manifest force bypasses HTTP cache', rm.includes('FORCE_NETWORK') && rm.includes('forceNetwork = forceRefresh'));
check('sub-provider reconcile', ze.includes('fun reconcileSubProviders'));
check('new inner explicit OFF', ze.includes('store.setProviderOn(id, name, false)'));
check('removed inner tombstone', ze.includes('store.tombstoneProviderKeys(removed.map'));
check('normalised rename migrate', ze.includes('normaliseName(it) == normaliseName(old)'));
check('snapshot refresh + silent notify', ze.includes('"pluginsUpdated"') && ma.includes('onPluginsUpdatedSilently'));
check('manual honest failed text', pvm.includes('pluginUpdateResult'));
check('refresh strings honest counts', read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersStrings.kt').includes('repoRefreshDone'));
check('no toast in auto path', !ze.includes('toast('));
check('title promoteVisible', te.includes('fun promoteVisible'));
check('version name', read('app/build.gradle.kts').includes('versionName = "2.11.7"'));

// ---- behavioural model: sweep eligibility ----
function eligible({ autoUpd, signedIn, banned, online, now, lastSuccess, nextRetry, forced }) {
  if (!autoUpd || !signedIn || banned) return 'skip';
  if (!forced && now < nextRetry) return 'skip';
  if (!forced && now - lastSuccess < 6 * 3600e3) return 'skip';
  if (!online) return 'retry30';
  return 'run';
}
const H = 3600e3;
check('model: fresh install runs', eligible({ autoUpd: true, signedIn: true, banned: false, online: true, now: 100 * H, lastSuccess: 0, nextRetry: 0 }) === 'run');
check('model: throttle blocks', eligible({ autoUpd: true, signedIn: true, banned: false, online: true, now: 100 * H, lastSuccess: 99 * H, nextRetry: 0 }) === 'skip');
check('model: setting ON force runs', eligible({ autoUpd: true, signedIn: true, banned: false, online: true, now: 100 * H, lastSuccess: 99 * H, nextRetry: 0, forced: true }) === 'run');
check('model: auto OFF never runs', eligible({ autoUpd: false, signedIn: true, banned: false, online: true, now: 100 * H, lastSuccess: 0, nextRetry: 0, forced: true }) === 'skip');
check('model: banned never runs', eligible({ autoUpd: true, signedIn: true, banned: true, online: true, now: 100 * H, lastSuccess: 0, nextRetry: 0 }) === 'skip');
check('model: offline retries 30m', eligible({ autoUpd: true, signedIn: true, banned: false, online: false, now: 100 * H, lastSuccess: 0, nextRetry: 0 }) === 'retry30');
check('model: retry window blocks', eligible({ autoUpd: true, signedIn: true, banned: false, online: true, now: 100 * H, lastSuccess: 0, nextRetry: 101 * H }) === 'skip');

// ---- behavioural model: per-plugin update decision ----
function decide({ on, stored, fileExists, version, storedVersion, hash, currentHash, manual, stampedHash, wifiBlocked }) {
  if (!on) return 'skip-off';
  if (hash && currentHash === hash) return 'up-to-date';
  const needs = !stored || !fileExists || version > storedVersion || (hash && currentHash !== hash);
  if (!needs) return 'up-to-date';
  if (!manual && hash && stampedHash === hash) return 'skip-stamped';
  if (wifiBlocked) return 'deferred-wifi';
  return 'download';
}
check('model: OFF never downloads', decide({ on: false, stored: false, fileExists: false, version: 9, storedVersion: 0 }) === 'skip-off');
check('model: hash equal beats version', decide({ on: true, stored: true, fileExists: true, version: 9, storedVersion: 1, hash: 'a', currentHash: 'a' }) === 'up-to-date');
check('model: same version new bytes updates', decide({ on: true, stored: true, fileExists: true, version: 2, storedVersion: 2, hash: 'b', currentHash: 'a' }) === 'download');
check('model: missing file repairs', decide({ on: true, stored: true, fileExists: false, version: 2, storedVersion: 2, hash: 'a', currentHash: null }) === 'download');
check('model: missing stored repairs', decide({ on: true, stored: false, fileExists: false, version: 2, storedVersion: 0 }) === 'download');
check('model: stamped hash auto skips', decide({ on: true, stored: true, fileExists: true, version: 3, storedVersion: 2, hash: 'b', currentHash: 'a', manual: false, stampedHash: 'b' }) === 'skip-stamped');
check('model: stamped hash manual retries', decide({ on: true, stored: true, fileExists: true, version: 3, storedVersion: 2, hash: 'b', currentHash: 'a', manual: true, stampedHash: 'b' }) === 'download');
check('model: wifiOnly defers download', decide({ on: true, stored: true, fileExists: true, version: 3, storedVersion: 2, hash: 'b', currentHash: 'a', wifiBlocked: true }) === 'deferred-wifi');

// ---- behavioural model: sub-provider reconcile ----
const norm = (s) => s.toLowerCase().replace(/[\s+\-.]/g, '');
function reconcile(oldNames, newNames, rows) {
  const removed = oldNames.filter((n) => !newNames.includes(n));
  const added = newNames.filter((n) => !oldNames.includes(n));
  const out = { ...rows };
  const tomb = [];
  for (const old of [...removed]) {
    const m = added.filter((n) => norm(n) === norm(old));
    if (m.length === 1) {
      if (out[old]) { out[m[0]] = out[old]; delete out[old]; }
      removed.splice(removed.indexOf(old), 1);
      added.splice(added.indexOf(m[0]), 1);
    }
  }
  for (const n of removed) { delete out[n]; tomb.push(n); }
  for (const n of added) if (!(n in out)) out[n] = false;
  return { rows: out, tomb };
}
const cnc = ['Netflix', 'Prime Video', 'Hotstar', 'Disney', 'Marvel', 'Star Wars', 'Pixar'];
const r1 = reconcile(cnc, cnc, { Netflix: true, Disney: false });
check('model: CNC same set preserves ON/OFF', r1.rows.Netflix === true && r1.rows.Disney === false && r1.tomb.length === 0);
const r2 = reconcile(cnc, [...cnc, 'Hulu'], { Netflix: true });
check('model: new inner OFF', r2.rows.Hulu === false && r2.rows.Netflix === true);
const r3 = reconcile(cnc, cnc.filter((n) => n !== 'Pixar'), { Pixar: true, Netflix: true });
check('model: removed inner purged+tombstoned', !('Pixar' in r3.rows) && r3.tomb.includes('Pixar'));
const r4 = reconcile(['4KHDHub'], ['4K HDHUB'], { '4KHDHub': true });
check('model: normalised rename migrates ON', r4.rows['4K HDHUB'] === true && r4.tomb.length === 0);
const r5 = reconcile(['Disney'], ['Disney Plus'], { Disney: true });
check('model: true rename = removed+new OFF', !('Disney' in r5.rows) && r5.rows['Disney Plus'] === false && r5.tomb.includes('Disney'));

// ---- behavioural model: title queue eligibility ----
function pickNext(pending, priority, feedActive, foregroundBusy, probing) {
  const eligibleQ = (k) => !foregroundBusy && !(feedActive && !priority.includes(k)) && !probing.includes(k);
  return pending.find((k) => priority.includes(k) && eligibleQ(k)) || pending.find(eligibleQ) || null;
}
check('model: parked non-priority does not block visible', pickNext(['old1', 'old2', 'visible'], ['visible'], true, false, []) === 'visible');
check('model: details/play parks all', pickNext(['visible'], ['visible'], false, true, []) === null);
check('model: other queue probing skipped', pickNext(['a', 'b'], [], false, false, ['a']) === 'b');
check('model: feed over, queue order resumes', pickNext(['old1', 'visible'], ['visible'], false, false, []) === 'visible');

console.log(`plugin-auto-update checks: ${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
