#!/usr/bin/env node
// v2.9.7 delete-stays-deleted checks.
// Proven causes covered:
//  (1) sync tombstone vs snapshot savedAt inverted — the
//      deletion push saves AFTER its tombstone, so the other
//      session kept the repo and resurrected it on push.
//  (2) per-profile delete was hide-only with unstamped
//      hiddenReposAt bundle writes, losing the merge.
//  (3) pending add/edit/card jobs + non-atomic manifest fill
//      resurrected a just-deleted repo.
//  (4) manual repoRemove never forgot the admin desired-state
//      config, so the admin view kept/re-added the repo.
//  (5) worker overlay ack-lag re-showed a deleted repo and a
//      fresh-device replay of an old add_repo cleared the
//      tombstone.
const fs = require('fs'), path = require('path');
const { pathToFileURL } = require('url');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
let ok = 0, fail = 0;
const check = (n, c) => { c ? ok++ : (fail++, console.log('FAIL', n)); };

const eng = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const backup = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynBackup.kt');
const profiles = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynProfiles.kt');
const pvm = read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersViewModel.kt');
const avm = read('account-ui/src/main/java/app/netlify/zaynplay/ui/account/AccountViewModel.kt');
const main = read('app/src/main/java/app/netlify/zaynplay/MainActivity.kt');
const worker = read('cloud/worker.js');

// ---- version ----
check('version 2.10.3-test2/3003',
  read('app/build.gradle.kts').includes('versionCode = 3003') &&
  read('app/build.gradle.kts').includes('versionName = "2.10.3-test2"'));
const readme = read('README.md');
check('readme badge 2.10.3-test2', readme.includes('badge/version-2.10.3--test1'));
check('readme changelog generic, no admin/ban mention',
  !/admin|ban/i.test(readme.slice(
    readme.indexOf("## What's new in v2.10.3-test2"),
    readme.indexOf("## What's new in v2.10.1"))));

// ---- (1) addedAt side map + tombstone comparison ----
check('addedAt side map exists', eng.includes('"zayn/repoAddedAt"'));
check('explicit repoAdd stamps addedAt',
  (eng.match(/stampRepoAddedAt\(/g) || []).length >= 3);
const importSection = eng.slice(
  eng.indexOf('val incomingTombstones'),
  eng.indexOf('// Legacy 0.1.7 format'));
check('repo import never compares tombstone to savedAt',
  !importSection.includes('tombAt >= snapshotSavedAt') &&
  !importSection.includes('tombAt < snapshotSavedAt'));
// Ported sync fix: repoWins is addedAt/decision ordered, plus
// the narrow legacy-presence case (addedAt=0 AND savedAt=0 AND
// tombstone carried by the same snapshot AND no newer local
// tombstone). savedAt alone still never wins (check above).
check('import tombstone vs addedAt only',
  eng.includes('effectiveAddedAt > tombAt') &&
  eng.includes('if (tombAt > 0L && !repoWins)') &&
  eng.includes('val legacyPresenceWins = addedAt <= 0L') &&
  eng.includes('localTombAt <= incomingTombAt') &&
  !eng.includes('(snapshotSavedAt > tombAt)'));
check('legacy row loses to tombstone (no addedAt stamp on import)',
  eng.includes('if (incomingAddedAt > 0L)') &&
  eng.includes('stampRepoAddedAt(url, incomingAddedAt)'));
check('synced-deletion arm drops savedAt condition',
  eng.includes('repoAddedAt(repo.url) > tombAt') &&
  eng.includes('hasDecisionNewerThan(rid, tombAt)'));
check('export filters tombstoned repos',
  backup.includes('if (tombAt > 0L && addedAt <= tombAt) continue'));
check('export carries addedAt in repos[]',
  backup.includes('row.put("addedAt", addedAt)'));

// ---- (2) hiddenReposAt stamps on every bundle hide write ----
check('hideRepoInOtherProfiles stamps hiddenReposAt',
  profiles.includes('settings.put("hiddenReposAt", System.currentTimeMillis())'));
check('profile create stamps hiddenReposAt',
  profiles.includes('.put("hiddenReposAt", now)'));
check('admin per-profile delete stamps hiddenReposAt',
  eng.includes('settings.put("hiddenReposAt", applyAtMs)'));
check('per-profile repoRemove stamps hiddenReposAt',
  eng.includes('store.setSetting("hiddenReposAt", System.currentTimeMillis())'));

// ---- (3) jobs + atomic manifest fill ----
check('delete cancels add/edit/card jobs',
  pvm.includes('addRepoJob?.cancel()') &&
  pvm.includes('editRepoJob?.cancel()') &&
  pvm.includes('repoCardsJob?.cancel()'));
check('refreshRepoCards seq guard + empty allowed',
  pvm.includes('repoCardsSeq') && !pvm.includes('if (repos.isNotEmpty())'));
check('add/edit seq guard after delete',
  pvm.includes('repoOpSeq') &&
  (pvm.match(/opSeq != repoOpSeq\.get\(\)/g) || []).length >= 2);
check('manifest fill check+add atomic under repoAddMutex',
  eng.includes('val stillInstalled = repoAddMutex.withLock'));
check('repoRemove runs under repoAddMutex',
  eng.includes('return repoAddMutex.withLock { repoRemoveLocked(repoId) }'));
check('import repo union under repoAddMutex',
  eng.includes('repoAddMutex.lock()') && eng.includes('repoAddMutex.unlock()'));

// ---- (4) forget admin config on real delete ----
const removeLocked = eng.slice(
  eng.indexOf('private suspend fun repoRemoveLocked'),
  eng.indexOf('// (repo fix §4) One-off identity migration'));
check('manual real delete forgets admin repo',
  removeLocked.includes('store.forgetAdminRepo(email, canonicalId)'));
check('per-profile hide does not forget admin repo',
  removeLocked.indexOf('perProfile') <
  removeLocked.indexOf('store.forgetAdminRepo'));
check('admin delete captures canonical id before removal',
  eng.includes('val ridBefore = canonicalRidForUrl(url)') &&
  eng.includes('store.forgetAdminRepo(email, ridBefore)'));

// ---- (5) admin add replay + unhide guards (app) ----
check('admin add_repo carries command time',
  eng.includes('repoAdd(url, explicitAtMs = cmdAtMs)'));
check('replayed add older than tombstone skipped',
  eng.includes('explicitAtMs in 1..tombAt') &&
  eng.includes('"deleted_after_command"'));
check('set_provider/all ON unhide newer-than-hide only',
  eng.includes('unhideRepoIfNewer(rid, cmdAtMs, applyAtMs)') &&
  eng.includes('unhideInBundleIfNewer('));

// ---- offline dirty queue ----
check('dirty retry on app open', avm.includes('retryDirtySync()'));
check('dirty retry on resume', main.includes('accountViewModel?.retryDirtySync()'));
check('dirty push after 304 pull',
  (avm.match(/dirtyAt > 0L && !fromPush/g) || []).length >= 3);

// ---- worker static ----
check('worker tombstone map identity-normalized',
  worker.includes('function repoTombstoneMap') &&
  worker.includes('repoIdentityNorm(key)'));
check('worker detail hidden filter + hidden_repos field',
  worker.includes('detailHiddenRepos') &&
  worker.includes('hidden_repos:'));

// ---- worker functional ----
(async () => {
  const w = await import(pathToFileURL(path.join(root, 'cloud/worker.js')).href);
  const URL1 = 'https://example.com/zaynplay-repo/repo.json';
  const RID = 'repo-0123456789abcdef';
  const byUrl = { [URL1]: RID };
  const clone = o => JSON.parse(JSON.stringify(o));

  // Ack-lag: pending add older than the app-deletion tombstone
  // must not overlay the repo back.
  let snap = { repos: [], repoTombstones: { [URL1]: 2000 }, provOn: {}, settings: {} };
  w.applyDesiredControl(snap,
    [{ type: 'add_repo', url: URL1, version: 5, at: 1 }], 0, 0, byUrl);
  check('worker: tombstone blocks older add overlay', snap.repos.length === 0);

  // Explicit newer admin add proceeds and clears the tombstone.
  snap = { repos: [], repoTombstones: { [URL1]: 2000 }, provOn: {}, settings: {} };
  w.applyDesiredControl(snap,
    [{ type: 'add_repo', url: URL1, version: 6, at: 3 }], 0, 0, byUrl);
  check('worker: newer admin add overlays repo', snap.repos.length === 1);
  check('worker: newer admin add clears tombstone',
    !snap.repoTombstones[URL1]);

  // Later delete cancels an earlier add overlay.
  snap = { repos: [], provOn: {}, settings: {} };
  w.applyDesiredControl(snap, [
    { type: 'add_repo', url: URL1, version: 1, at: 10 },
    { type: 'delete_repo', url: URL1, version: 2, at: 11 },
  ], 0, 0, byUrl);
  check('worker: later delete cancels add overlay', snap.repos.length === 0);

  // Stale snapshot row tombstoned (legacy, no addedAt): hidden
  // from the admin view with its provider rows.
  snap = {
    repos: [{ name: 'R', url: URL1 }],
    repoTombstones: { [URL1]: 5000 },
    provOn: { [`${RID}|CastleTv`]: true }, settings: {},
  };
  w.applyDesiredControl(clone(snap), [], 0, 0, byUrl);
  const filtered = w.applyDesiredControl(snap, [], 0, 0, byUrl);
  check('worker: tombstoned snapshot repo not shown',
    filtered.repos.length === 0 &&
    !(`${RID}|CastleTv` in filtered.provOn));

  // Re-added after deletion (addedAt > tombstone): shown.
  snap = {
    repos: [{ name: 'R', url: URL1, addedAt: 6000 }],
    repoTombstones: { [URL1]: 5000 },
    provOn: { [`${RID}|CastleTv`]: true }, settings: {},
  };
  w.applyDesiredControl(snap, [], 0, 0, byUrl);
  check('worker: re-added repo (addedAt>tomb) shown', snap.repos.length === 1);

  const twoProfiles = () => ({
    repos: [{ name: 'R', url: URL1, addedAt: 1000 }],
    provOn: { [`${RID}|CastleTv`]: true },
    settings: { hiddenRepos: [], providerConfigRepos: [RID],
      providerConfigKeys: [`${RID}|CastleTv`] },
    profiles: {
      activeId: 'A',
      profiles: [
        { id: 'A', bundle: { provOn: { [`${RID}|CastleTv`]: true },
          settings: { hiddenRepos: [] } } },
        { id: 'B', bundle: { provOn: { [`${RID}|CastleTv`]: true },
          settings: { hiddenRepos: [] } } },
      ],
    },
  });

  // Per-profile admin delete: B hides, A + repo card intact.
  snap = twoProfiles();
  w.applyDesiredControl(snap,
    [{ type: 'delete_repo', url: URL1, version: 1, at: 20, profile_id: 'B' }],
    0, 0, byUrl);
  const bBundle = snap.profiles.profiles[1].bundle;
  const aBundle = snap.profiles.profiles[0].bundle;
  check('worker: per-profile delete keeps repo for other profile',
    snap.repos.length === 1 &&
    aBundle.provOn[`${RID}|CastleTv`] === true &&
    !aBundle.settings.hiddenRepos.includes(RID));
  check('worker: per-profile delete hides + stamps in target',
    bBundle.settings.hiddenRepos.includes(RID) &&
    bBundle.settings.hiddenReposAt === 20000 &&
    bBundle.provOn[`${RID}|CastleTv`] === false);

  // Delete in the last visible profile: global removal +
  // tombstone + desired-state config dropped.
  snap = twoProfiles();
  snap.profiles.profiles[1].bundle.settings.hiddenRepos = [RID];
  w.applyDesiredControl(snap,
    [{ type: 'delete_repo', url: URL1, version: 1, at: 20, profile_id: 'A' }],
    0, 0, byUrl);
  check('worker: delete everywhere removes repo + config',
    snap.repos.length === 0 &&
    snap.settings.providerConfigRepos.length === 0 &&
    snap.settings.providerConfigKeys.length === 0 &&
    Object.values(snap.repoTombstones || {}).includes(20000));

  // set_provider ON older than the hide must not unhide; newer does.
  snap = twoProfiles();
  snap.settings.hiddenRepos = [RID];
  snap.settings.hiddenReposAt = 30000;
  snap.profiles.profiles[0].bundle.settings.hiddenRepos = [RID];
  snap.profiles.profiles[0].bundle.settings.hiddenReposAt = 30000;
  w.applyDesiredControl(snap,
    [{ type: 'set_provider', name: 'CastleTv', repo_id: RID, on: true,
       version: 1, at: 20 }], 0, 0, byUrl);
  check('worker: older ON does not unhide deleted repo',
    snap.settings.hiddenRepos.includes(RID));
  w.applyDesiredControl(snap,
    [{ type: 'set_provider', name: 'CastleTv', repo_id: RID, on: true,
       version: 2, at: 40 }], 0, 0, byUrl);
  check('worker: newer ON unhides repo',
    !snap.settings.hiddenRepos.includes(RID));

  // Manifest injection skips tombstoned repos; allow-listed
  // explicit re-add injects.
  const mockFetch = url => Promise.resolve({
    ok: true,
    headers: { get: () => null },
    text: () => Promise.resolve(JSON.stringify(
      url === URL1
        ? { name: 'R', pluginLists: ['https://example.com/list.json'] }
        : [{ name: 'CastleTv' }])),
  });
  snap = { repos: [], repoTombstones: { [URL1]: 5000 }, provOn: {}, settings: {} };
  await w.injectManifestProviders(snap, [URL1], byUrl, mockFetch);
  check('worker: manifest injection skips tombstoned repo',
    Object.keys(snap.provOn).length === 0);
  snap = { repos: [], repoTombstones: { [URL1]: 5000 }, provOn: {}, settings: {} };
  await w.injectManifestProviders(snap, [URL1], byUrl, mockFetch,
    new Set([URL1.toLowerCase()]));
  check('worker: manifest injection allows explicit re-add',
    snap.provOn[`${RID}|CastleTv`] === false);

  console.log(`v297 delete-tombstone checks: ${ok} PASS / ${fail} FAIL`);
  process.exit(fail ? 1 : 0);
})().catch(e => { console.log('FAIL worker import', e.message); process.exit(1); });
