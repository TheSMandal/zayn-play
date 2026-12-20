#!/usr/bin/env node
// v2.10.1 identity-split root fix checks.
// Proven causes covered:
//  (1) app provOn rid = hash(canonical jsDelivr url), export
//      repos[].url = original raw, worker hashed raw ->
//      phantom injected plugin rows beside real API rows
//      (15 plugins counted 30 ON; only 6 plugin names match
//      an API name exactly, CNC Verse is 7 inners).
//  (2) All ON flipped phantom/existing keys only; non-active
//      profile All ON flipped only existing bundle keys.
//  (3) reflected retired by time, app acked before snapshot
//      push -> admin view reverted.
//  (4) command-time stamps lost sync merges; export carried
//      deleted-repo provider rows; scoped fallback hashed raw.
const fs = require('fs'), path = require('path');
const { pathToFileURL } = require('url');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
let ok = 0, fail = 0;
const check = (n, c) => { c ? ok++ : (fail++, console.log('FAIL', n)); };

const eng = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const backup = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynBackup.kt');
const store = read('app/src/main/java/app/netlify/zaynplay/engine/EngineStore.kt');
const avm = read('account-ui/src/main/java/app/netlify/zaynplay/ui/account/AccountViewModel.kt');
const main = read('app/src/main/java/app/netlify/zaynplay/MainActivity.kt');
const worker = read('cloud/worker.js');
const readme = read('README.md');

check('version 2.10.3-test2/3003',
  read('app/build.gradle.kts').includes('versionCode = 3003') &&
  read('app/build.gradle.kts').includes('versionName = "2.10.3-test2"'));
check('readme badge 2.10.3-test2', readme.includes('badge/version-2.10.3--test1'));
check('worker version marker', worker.includes('version: "2.10.2"'));
check('changelog generic, no admin/ban mention',
  !/admin|ban/i.test(readme.slice(
    readme.indexOf("## What's new in v2.10.3-test2"),
    readme.indexOf("## What's new in v2.10.1"))));

// ---- app static ----
check('export canonical url + id + displayUrl',
  backup.includes('.put("url", canonical)') &&
  backup.includes('"displayUrl"'));
check('export apiNames repo-tombstone scrub',
  backup.includes('repoTombRids'));
check('store scrub repo tombstone rids',
  store.includes('fun repoTombstoneRids()') &&
  store.includes('tombstoneAtForKey'));
check('ack after push, withheld on push failure',
  eng.includes('ack withheld') &&
  eng.indexOf('pushSnapshot()') < eng.indexOf('cloud.controlAck(applied'));
check('immediate push writes dirty first',
  avm.includes('pushCloudBackupNowImmediate') &&
  avm.includes('cloudSyncDirtyAt'));
const pollBlock = main.slice(main.indexOf('pollAdminControl'));
check('main wires immediate push in control poll',
  pollBlock.includes('pushCloudBackupNowImmediate'));
check('non-active All seeds bundle keys',
  eng.includes('bundleSeedKeys(bundle, scopeRid)'));
check('apply-time stamps + tombstone skip',
  eng.includes('controlNamesAfterTombstones') &&
  eng.includes('val applyAtMs = System.currentTimeMillis()'));
check('scoped canonical rid, never raw hash',
  eng.includes('canonicalRidForUrl(scopeUrl)') &&
  !eng.includes('?: repoId(scopeUrl)') &&
  !eng.includes('?: repoId(url)'));
check('api expansion helper',
  eng.includes('expansionNamesFor(rid, name)'));

// ---- worker functional ----
(async () => {
  const w = await import(pathToFileURL(path.join(root, 'cloud/worker.js')).href);
  const RAW = 'https://raw.githubusercontent.com/TheSMandal/zayn-play-repo/main/repo.json';
  const CANON = 'https://cdn.jsdelivr.net/gh/TheSMandal/zayn-play-repo@main/repo.json';
  check('canonical raw->jsDelivr', w.canonicalRepoUrl(RAW) === CANON);
  check('canonical idempotent', w.canonicalRepoUrl(CANON) === CANON);
  check('canonical strips query/trailing/port, keeps path case',
    w.canonicalRepoUrl('HTTPS://RAW.githubusercontent.com:443/Owner/Repo/main/Repo.json/?x=1#y') ===
    'https://cdn.jsdelivr.net/gh/Owner/Repo@main/Repo.json');
  const ridRaw = await w.canonicalRepoIdForUrl(RAW);
  const ridCanon = await w.canonicalRepoIdForUrl(CANON);
  const ridGithub = await w.canonicalRepoIdForUrl('github.com/TheSMandal/zayn-play-repo');
  check('one rid for raw/jsDelivr/github spellings',
    ridRaw === ridCanon && ridCanon === ridGithub);
  const rid = ridRaw;
  const byUrl = { [RAW]: rid, [CANON]: rid };

  const INNERS = ['Netflix', 'Prime Video', 'Hotstar', 'Disney',
    'Marvel', 'Star Wars', 'Pixar'];
  const mockFetch = url => Promise.resolve({
    ok: true, headers: { get: () => null },
    text: () => Promise.resolve(JSON.stringify(
      url.endsWith('repo.json')
        ? { name: 'ZAYNPLAY PREMIUM', pluginLists: ['https://example.com/plugins.json'] }
        : [{ name: 'CNC Verse', internalName: 'CNCVerse' },
           { name: 'Castle TV', internalName: 'CastleTvProvider' }])),
  });
  const baseSnap = () => ({
    repos: [{ name: 'ZAYNPLAY PREMIUM', url: RAW, addedAt: 1000 }],
    provOn: {}, provOnAt: {}, settings: {},
    providerApiNames: { [`${rid}|CNCVerse`]: INNERS },
    profiles: { activeId: 'A', profiles: [
      { id: 'A', bundle: { provOn: {}, provOnAt: {}, settings: {} } },
      { id: 'B', bundle: { provOn: {}, provOnAt: {}, settings: {} } },
    ] },
  });

  // Seeded holder: no phantom injection beside API rows.
  let snap = baseSnap();
  for (const n of INNERS) snap.provOn[`${rid}|${n}`] = true;
  snap.provOn[`${rid}|Castle TV`] = true;
  await w.injectManifestProviders(snap, [RAW], byUrl, mockFetch);
  check('seeded root gets no phantom plugin rows',
    !(`${rid}|CNC Verse` in snap.provOn) &&
    Object.keys(snap.provOn).length === 8);
  check('plugin rows recorded for collapse',
    snap.__pluginRows[rid].length === 2);

  // Injection only into target holder.
  snap = baseSnap();
  const targets = {
    byNorm: new Map([[CANON.toLowerCase(), new Set(['B'])]]),
    byRid: new Map(),
  };
  await w.injectManifestProviders(snap, [RAW], byUrl, mockFetch, null, targets);
  check('injection only target profile B',
    Object.keys(snap.profiles.profiles[1].bundle.provOn).length === 2 &&
    Object.keys(snap.profiles.profiles[0].bundle.provOn).length === 0 &&
    Object.keys(snap.provOn).length === 0);

  // set_provider plugin name expands to 7 inners, target only.
  snap = baseSnap();
  await w.injectManifestProviders(snap, [RAW], byUrl, mockFetch);
  w.applyDesiredControl(snap, [{
    type: 'set_provider', name: 'CNC Verse', repo_id: rid,
    on: true, version: 1, at: 10, profile_id: 'B',
  }], 0, 0, byUrl);
  const bOn = snap.profiles.profiles[1].bundle.provOn;
  check('set_provider expands CNC to 7 inners in target',
    INNERS.every(n => bOn[`${rid}|${n}`] === true));
  check('set_provider leaves other profile untouched',
    !INNERS.some(n => snap.profiles.profiles[0].bundle.provOn[`${rid}|${n}`] === true));

  // Applied but snapshot content stale: overlay stays (no
  // time-based retirement even with a far-future snapshotSec).
  snap = baseSnap();
  await w.injectManifestProviders(snap, [RAW], byUrl, mockFetch);
  snap.provOn[`${rid}|Castle TV`] = false;
  snap.provOnAt[`${rid}|Castle TV`] = 5000;
  w.applyDesiredControl(snap, [{
    type: 'set_provider', name: 'Castle TV', repo_id: rid,
    on: true, version: 3, at: 10,
  }], 3, 999999999, byUrl);
  check('applied+stale content keeps overlay',
    snap.provOn[`${rid}|Castle TV`] === true);

  // Applied + newer manual decision: manual wins, no overlay.
  snap = baseSnap();
  await w.injectManifestProviders(snap, [RAW], byUrl, mockFetch);
  snap.provOn[`${rid}|Castle TV`] = false;
  snap.provOnAt[`${rid}|Castle TV`] = 20000;
  w.applyDesiredControl(snap, [{
    type: 'set_provider', name: 'Castle TV', repo_id: rid,
    on: true, version: 3, at: 10,
  }], 3, 999999999, byUrl);
  check('newer manual decision supersedes overlay',
    snap.provOn[`${rid}|Castle TV`] === false);

  // All ON seeds unseeded plugin/API rows in target holder.
  snap = baseSnap();
  await w.injectManifestProviders(snap, [RAW], byUrl, mockFetch, null, targets);
  w.applyDesiredControl(snap, [{
    type: 'set_all_providers', on: true, repo_url: RAW,
    version: 1, at: 10, profile_id: 'B',
  }], 0, 0, byUrl);
  const bAll = snap.profiles.profiles[1].bundle.provOn;
  check('All ON seeds + flips every inner in target',
    INNERS.every(n => bAll[`${rid}|${n}`] === true) &&
    bAll[`${rid}|Castle TV`] === true);

  console.log(`v2101 identity checks: ${ok} PASS / ${fail} FAIL`);
  process.exit(fail ? 1 : 0);
})().catch(e => { console.log('FAIL worker import', e.message); process.exit(1); });
