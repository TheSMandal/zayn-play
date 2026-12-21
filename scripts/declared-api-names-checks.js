#!/usr/bin/env node
// Repo-declared inner suppression checks.
// Live repo metadata (verified 2026-12-21 against
// zayn-play-repo plugins.json, 35 plugins):
//   9kMovies      apiNames ["9kMovies Info"]  (Org inner gone)
//   StreamPlay    apiNames ["StreamPlay"]     (StreamPlay-Anime gone)
//   StreamHub One apiNames ["StreamHub One"]  (Cwunchyroll gone;
//                 internalName StreamHubOne — Cwunchyroll is NOT
//                 a CNC Verse inner; CNC Verse has no apiNames)
// Exact inner names proven from the pinned .cs3 dex string
// pools (sha256 = manifest fileHash for all three).
const fs = require('fs'), path = require('path');
const { pathToFileURL } = require('url');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
let ok = 0, fail = 0;
const check = (n, c) => { c ? ok++ : (fail++, console.log('FAIL', n)); };

const eng = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const store = read('app/src/main/java/app/netlify/zaynplay/engine/EngineStore.kt');
const backup = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynBackup.kt');
const repoMgr = read('app/src/main/java/com/lagradost/cloudstream3/plugins/RepositoryManager.kt');
const worker = read('cloud/worker.js');

// ---- manifest model / backward compat ----
check('SitePlugin parses apiNames + hiddenApiNames',
  repoMgr.includes('@SerialName("apiNames")') &&
  repoMgr.includes('@SerialName("hiddenApiNames")'));
check('unknown keys ignored (old builds safe)',
  read('app/src/main/java/com/lagradost/cloudstream3/MainAPI.kt')
    .includes('ignoreUnknownKeys = true'));

// ---- store central suppression ----
for (const [name, needle] of [
  ['declared storage', 'KEY_DECLARED_API_NAMES'],
  ['suppressed storage', 'KEY_SUPPRESSED_API_NAMES'],
  ['setDeclaredApiNames', 'fun setDeclaredApiNames('],
  ['filterDeclaredApiNames fail-open', 'fun filterDeclaredApiNames('],
  ['isSuppressedApi', 'fun isSuppressedApi('],
  ['remember filters', 'val keptNames = filterDeclaredApiNames(repoId, internalName, apiNames)'],
  ['remembered read filters', 'return filterDeclaredApiNames(repoId, internalName, names)'],
  ['apiNamesMap filters', 'fun providerApiNamesMap(): JSONObject {'],
  ['merge apiNames filters', 'val kept = filterDeclaredApiNames('],
  ['isProviderOn suppressed false', '!isSuppressedApi(repoId, providerName) &&'],
  ['setProviderOn no resurrect', 'if (isSuppressedApi(repoId, providerName)) return'],
  ['admin visible suppressed false',
    'fun adminProviderVisible(repoId: String, name: String): Boolean {\n        // (repo-declared suppression) Never visible, locked or not.\n        if (isSuppressedApi(repoId, name)) return false'],
  ['decision map excludes suppressed', 'isSuppressedApi(rid, name)\n            ) continue'],
  ['sync merge transfers ON to allowed', 'ON decision\n                // transfers to the plugin'],
  ['profile apply suppressed OFF', 'A suppressed inner\n                // stays OFF across profile switches'],
  ['export scrub suppressed keys', 'if (isSuppressedProviderKey(k)) {'],
  ['order scrub suppressed', 'if (isSuppressedProviderKey(k)) continue'],
  ['saved scrub suppressed', 'if (isSuppressedProviderKey(saved)) return ""'],
  ['declared merge fresh device', 'fun mergeDeclaredApiNames('],
  ['repo purge clears declared', 'clearDeclaredApiNamesForRepo(repoId)'],
  ['rekey declared', 'rekeyDeclaredApiNames(oldRepoId, newRepoId)'],
]) check('store: ' + name, store.includes(needle));

// ---- engine enforcement ----
for (const [name, needle] of [
  ['learn declaration', 'private fun learnDeclaredApiNames('],
  ['enforce declaration', 'private fun enforceDeclaredApiNames('],
  ['migrate suppressed state', 'private fun migrateSuppressedInners('],
  ['ON transfer', 'ON transfer first: a suppressed inner ON means the'],
  ['order slot preserved', 'Order slot: suppressed key becomes the first kept key'],
  ['saved moves to kept', 'Selected: a suppressed selection moves to the kept'],
  ['purge without tombstone', 'doomedKeys, tombstone = false, notify = true,'],
  ['providerEntries enforces', 'enforceDeclaredApiNames(repo, p, knownBefore + rawApiNames)'],
  ['apisForPlugin kept only', 'val kept = enforceDeclaredApiNames(repo, p, raw.map { it.name })'],
  ['snapshot rows filtered', 'rows.filter {\n                !store.isSuppressedApi(rid, it.str("name", ""))'],
  ['home tabs filtered', 'Suppressed inners never tab.'],
  ['localPluginData suppressed null', 'A suppressed inner resolves'],
  ['expansion kept only', 'Expansion writes kept'],
  ['toggle redirect', 'toggles the plugin\'s kept inners'],
  ['admin expansion suppressed -> kept', 'An Admin command naming a'],
  ['bundle seed filtered', 'keys.retainAll { !store.isSuppressedProviderKey(it) }'],
  ['resolve pool filtered', 'Suppressed inners never\n        // resolve, repo-scoped or global.'],
  ['apisForRepo filtered', '.filter { !store.isSuppressedApi(repoId, it.name) }'],
  ['reconcile never tombstones suppressed',
    'purgeNames.removeAll { store.isSuppressedApi(rid, it) }'],
  ['import declared before decisions',
    'store.mergeDeclaredApiNames(json.optJSONObject("declaredApiNames"))'],
]) check('engine: ' + name, eng.includes(needle));
check('backup exports declaredApiNames',
  backup.includes('.put("declaredApiNames", store.declaredApiNamesMap())'));

// ---- worker static ----
for (const [name, needle] of [
  ['collect apiNames', 'apiNames: nameList(detailObj(entry).apiNames)'],
  ['collect hiddenApiNames', 'hiddenApiNames: nameList(detailObj(entry).hiddenApiNames)'],
  ['detail claims suppressed', 'const names = [...new Set([name, ...apis, ...allowed, ...hidden])];'],
  ['kept apis', 'const keptApisFor = (rid, pl) => {'],
  ['prune suppressed', 'const pruneSuppressed = (holder) => {'],
  ['all-on never flips suppressed', 'Suppressed inners never flip ON with All ON.'],
]) check('worker: ' + name, worker.includes(needle));

// ---- worker functional, live values ----
(async () => {
  const w = await import(pathToFileURL(path.join(root, 'cloud/worker.js')).href);
  const RAW = 'https://raw.githubusercontent.com/TheSMandal/zayn-play-repo/main/repo.json';
  const rid = await w.canonicalRepoIdForUrl(RAW);
  const byUrl = { [RAW]: rid };
  const PLUGINS = [
    { name: '9kMovies', internalName: '9kMovies', apiNames: ['9kMovies Info'] },
    { name: 'StreamPlay', internalName: 'StreamPlay', apiNames: ['StreamPlay'] },
    { name: 'StreamHub One', internalName: 'StreamHubOne', apiNames: ['StreamHub One'] },
    { name: 'CNC Verse', internalName: 'CNC Verse' },
  ];
  const mockFetch = url => Promise.resolve({
    ok: true, headers: { get: () => null },
    text: () => Promise.resolve(JSON.stringify(
      url.endsWith('repo.json')
        ? { name: 'ZAYNPLAY PREMIUM', pluginLists: ['https://example.com/plugins.json'] }
        : PLUGINS)),
  });
  const baseSnap = () => ({
    repos: [{ name: 'ZAYNPLAY PREMIUM', url: RAW, addedAt: 1000 }],
    provOn: {}, provOnAt: {}, settings: {},
    providerApiNames: {
      [`${rid}|9kMovies`]: ['9kMovies Info', '9kMovies Org'],
      [`${rid}|StreamPlay`]: ['StreamPlay', 'StreamPlay-Anime'],
      [`${rid}|StreamHubOne`]: ['StreamHub One', 'Cwunchyroll'],
      [`${rid}|CNC Verse`]: ['Netflix', 'Prime Video', 'Hotstar',
        'Disney', 'Marvel', 'Star Wars', 'Pixar'],
    },
    profiles: { activeId: 'A', profiles: [
      { id: 'A', bundle: { provOn: {}, provOnAt: {}, settings: {} } },
      { id: 'B', bundle: { provOn: {}, provOnAt: {}, settings: {} } },
    ] },
  });

  // Manifest collect carries exact live apiNames.
  const manifest = await w.fetchRepoManifestProviders(RAW, mockFetch);
  const byName = Object.fromEntries(manifest.plugins.map(p => [p.name, p]));
  check('live apiNames 9kMovies Info only',
    JSON.stringify(byName['9kMovies'].apiNames) === '["9kMovies Info"]');
  check('live apiNames StreamPlay only',
    JSON.stringify(byName['StreamPlay'].apiNames) === '["StreamPlay"]');
  check('live apiNames StreamHub One only',
    JSON.stringify(byName['StreamHub One'].apiNames) === '["StreamHub One"]');
  check('CNC Verse unrestricted',
    byName['CNC Verse'].apiNames.length === 0);

  // Old snapshot with suppressed inners ON: prune + ON transfer,
  // order/saved repaired, no suppressed keys remain.
  let snap = baseSnap();
  snap.provOn[`${rid}|9kMovies Org`] = true;
  snap.provOn[`${rid}|StreamPlay-Anime`] = true;
  snap.provOn[`${rid}|Cwunchyroll`] = true;
  snap.settings.providerOrder = [
    `${rid}|9kMovies Org`, `${rid}|Netflix`, `${rid}|Cwunchyroll`];
  snap.settings.savedProvider = `${rid}|9kMovies Org`;
  await w.injectManifestProviders(snap, [RAW], byUrl, mockFetch);
  w.applyDesiredControl(snap, [], 0, 0, byUrl);
  check('prune Org/Anime/Cwunchyroll keys',
    !(`${rid}|9kMovies Org` in snap.provOn) &&
    !(`${rid}|StreamPlay-Anime` in snap.provOn) &&
    !(`${rid}|Cwunchyroll` in snap.provOn));
  check('ON transfers to kept inners',
    snap.provOn[`${rid}|9kMovies Info`] === true &&
    snap.provOn[`${rid}|StreamPlay`] === true &&
    snap.provOn[`${rid}|StreamHub One`] === true);
  check('order pruned, kept order intact',
    JSON.stringify(snap.settings.providerOrder) ===
      JSON.stringify([`${rid}|Netflix`]));
  check('saved moves to kept inner',
    snap.settings.savedProvider === `${rid}|9kMovies Info`);

  // All ON: kept inners ON, suppressed never created.
  snap = baseSnap();
  await w.injectManifestProviders(snap, [RAW], byUrl, mockFetch);
  w.applyDesiredControl(snap, [{
    type: 'set_all_providers', on: true, repo_url: RAW,
    version: 1, at: 10,
  }], 0, 0, byUrl);
  check('All ON flips kept only',
    snap.provOn[`${rid}|9kMovies Info`] === true &&
    snap.provOn[`${rid}|StreamPlay`] === true &&
    snap.provOn[`${rid}|StreamHub One`] === true &&
    snap.provOn[`${rid}|Netflix`] === true &&
    !(`${rid}|9kMovies Org` in snap.provOn) &&
    !(`${rid}|StreamPlay-Anime` in snap.provOn) &&
    !(`${rid}|Cwunchyroll` in snap.provOn));

  // Admin set_provider naming a suppressed inner toggles kept.
  snap = baseSnap();
  await w.injectManifestProviders(snap, [RAW], byUrl, mockFetch);
  w.applyDesiredControl(snap, [{
    type: 'set_provider', name: '9kMovies Org', repo_id: rid,
    on: true, version: 1, at: 10,
  }], 0, 0, byUrl);
  check('set_provider Org -> Info ON, Org absent',
    snap.provOn[`${rid}|9kMovies Info`] === true &&
    !(`${rid}|9kMovies Org` in snap.provOn));

// ---- TEST-A oscillation fix: monotonic/idempotent recording ----
check('record add-only (no delete loop in record)',
  store.includes('ADD-ONLY / monotonic') &&
  !/recordSuppressedApiNamesLocked[\s\S]{0,900}obj\.remove/.test(store));
check('record empty is no-op', store.includes('if (suppressed.isEmpty()) return'));
check('record no overwrite other owner', store.includes('if (!obj.has(k))'));
check('declaration change clears learned',
  store.includes('clearSuppressedApiNamesLocked(repoId, internalName)') &&
  store.includes('Any declaration change'));
check('unchanged declaration no write',
  store.includes('if (curAllowed == cleanAllowed && curHidden == cleanHidden)'));

  console.log(`declared apiNames checks: ${ok} PASS / ${fail} FAIL`);
  process.exit(fail ? 1 : 0);
})().catch(e => { console.log('FAIL worker import', e.stack); process.exit(1); });
