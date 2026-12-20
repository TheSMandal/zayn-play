#!/usr/bin/env node
// v2.9.0 checks: updater manifest routes, watcher, worker mirror,
// repo original-link/loading fixes, DNS default. Static source
// assertions + pure-logic ports + generator/worker fixtures.
// Compile and phone proof are separate — nothing here claims them.
const fs = require('fs');
const os = require('os');
const path = require('path');
const crypto = require('crypto');
const root = path.join(__dirname, '..');
const read = (p) => fs.readFileSync(path.join(root, p), 'utf8');
let pass = 0, fail = 0;
const check = (name, ok) => { if (ok) pass++; else { fail++; console.log('FAIL', name); } };

const updater = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynUpdater.kt');
const main = read('app/src/main/java/app/netlify/zaynplay/MainActivity.kt');
const engine = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const repoMgr = read('app/src/main/java/com/lagradost/cloudstream3/plugins/RepositoryManager.kt');
const backup = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynBackup.kt');
const provVm = read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersViewModel.kt');
const provScreens = read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersScreens.kt');
const acctStrings = read('account-ui/src/main/java/app/netlify/zaynplay/ui/account/AccountStrings.kt');
const acctVm = read('account-ui/src/main/java/app/netlify/zaynplay/ui/account/AccountViewModel.kt');
const worker = read('cloud/worker.js');
const readme = read('README.md');
const gradle = read('app/build.gradle.kts');
const engineStore = read('app/src/main/java/app/netlify/zaynplay/engine/EngineStore.kt');
const engineApp = read('app/src/main/java/app/netlify/zaynplay/engine/EngineApp.kt');
const settings = read('account-ui/src/main/java/app/netlify/zaynplay/ui/account/SettingsScreens.kt');
const doh = read('app/src/main/java/com/lagradost/cloudstream3/network/DohProviders.kt');

// --- version / README -------------------------------------------------
check('version 2.10.3-test1/3003', gradle.includes('versionCode = 3003') && gradle.includes('versionName = "2.10.3-test1"'));
check('readme badge 2.10.3-test1', readme.includes('badge/version-2.10.3--test1'));
const whatsNew = [...readme.matchAll(/## What's new in v([\d.]+(?:-test\d+)?)/g)].map((m) => m[1]);
check('readme last3 whats-new', JSON.stringify(whatsNew) === '["2.10.3-test1","2.10.2","2.10.1"]');

// --- updater routes ---------------------------------------------------
check('no github REST api in updater', !updater.includes('api.github.com'));
check('manifest primary url', updater.includes(
  'https://github.com/TheSMandal/zayn-play/releases/latest/download/update.json'));
check('worker mirror url', updater.includes(
  'https://zayn-play-api.zaynplayofficial.workers.dev/app/update.json'));
check('atom fallback route', updater.includes('/releases.atom') &&
  updater.includes('/releases/latest'));
{
  const fetchBody = updater.slice(updater.indexOf('private fun fetchUpdateMeta'));
  check('route order manifest<atom<worker',
    fetchBody.indexOf('metaGet(MANIFEST_URL') < fetchBody.indexOf('fetchAtomFallback()') &&
    fetchBody.indexOf('fetchAtomFallback()') < fetchBody.indexOf('metaGet(WORKER_MANIFEST_URL'));
}
check('strict schema validation', updater.includes('parseUpdateManifest') &&
  updater.includes('EXPECTED_PACKAGE') && updater.includes('derivedVersionCode(tuple)') &&
  updater.includes('EXPECTED_ASSET_ABIS'));
check('pinned asset url validation', updater.includes(
  'releases/download/v$version/$expectedName'));
check('abi select supported order', updater.includes(
  'Build.SUPPORTED_ABIS.firstOrNull { it in byAbi }'));
check('same output record + source', updater.includes('.put("source", meta.source)') &&
  updater.includes('.put("apkSha256", meta.sha256)'));
check('download verification untouched', updater.includes('verification_failed:sha256') &&
  updater.includes('missing_apk_hash') && updater.includes('downloadResumable'));
check('transport strips killer, cache null', updater.includes('CloudflareKiller') &&
  updater.includes('.cache(null)') && updater.includes('followRedirects(false)'));
check('explicit UA/Accept/timeouts', updater.includes('"User-Agent"') &&
  updater.includes('"Accept"') && updater.includes('callTimeout(20'));
check('etag per url + 304', updater.includes('If-None-Match') &&
  updater.includes('resp.code == 304'));
check('persisted device-local state', updater.includes('zayn_update_meta') &&
  updater.includes('KEY_LAST_GOOD') && updater.includes('KEY_CHECKED_AT') &&
  updater.includes('KEY_HIGHEST_SEEN_VC') && updater.includes('KEY_RETRY_AT') &&
  updater.includes('KEY_FAIL_COUNT'));
check('anti-rollback', updater.includes('rollback refused'));
check('success cache 5min nonmanual', updater.includes('SUCCESS_CACHE_MS = 5 * 60_000L') &&
  updater.includes('if (!manual && lastGood != null'));
check('manual respects rate-limit retryAt', updater.includes('if (rateLimited) {') &&
  updater.includes('.put("retryAt", retryAt)'));
check('exponential backoff + retry-after', updater.includes('BACKOFF_BASE_MS shl') &&
  updater.includes('retryAfterMs(resp.headers)'));
check('errors never up-to-date', updater.includes('.put("error", e.error)'));

// --- watcher ----------------------------------------------------------
check('watcher error keeps pending', main.includes(
  'if (data.str("error", "").isNotBlank()) return'));
check('watcher only success clears', main.indexOf('data.str("error"') <
  main.indexOf('pendingUpdatePopupVersion = null'));
check('watcher rechecks updNotify', (main.match(/updateNotificationsEnabled\(\)/g) || []).length >= 5);
check('popup timing preserved', main.includes('delay(5 * 60_000L)') &&
  main.includes('60 * 60_000L'));

// --- account UI -------------------------------------------------------
check('account retryAt pass/display', acctVm.includes('data.optLong("retryAt", 0L)') &&
  acctVm.includes('retryAtMs = retryAt') && acctStrings.includes('retryAtMs: Long'));
check('account missing hash mapped', acctStrings.includes('"missing_apk_hash", "missing_zip_hash"') &&
  acctVm.includes('err == "missing_apk_hash"'));

// --- repo original link / metadata / loading --------------------------
check('original url separation', repoMgr.includes('rememberOriginalUrl') &&
  repoMgr.includes('displayUrlFor') && repoMgr.includes('repoOriginalUrls'));
check('reverse-derive raw display', repoMgr.includes('rawFormOfJsDelivr'));
check('add canonicalizes identity', repoMgr.includes('val canonical = canonicalRepoUrl(repository.url)'));
// v2.9.0 F10: blank "" also never downgrades (was null-only).
check('metadata never downgrades', repoMgr.includes('incoming.iconUrl?.takeIf { it.isNotBlank() }') &&
  repoMgr.includes('manifest.iconUrl?.takeIf { it.isNotBlank() }'));
check('display url in repos/repoJson', (engine.match(/displayUrlFor\(repo\.url\)/g) || []).length >= 2);
check('export canonical url + displayUrl', backup.includes('.put("url", canonical)') && backup.includes('"displayUrl"') && backup.includes('displayUrlFor(repo.url)'));
check('import heals existing', engine.includes('backupImport repo heal failed'));
check('heal placeholder + push after fill', engine.includes('healPlaceholderRepos') &&
  engine.includes('onRepoMetadataFilled') && main.includes('healPlaceholderRepos()') &&
  main.includes('onRepoMetadataFilled = {'));
check('degraded ON rows', engine.includes('Degraded ON rows'));
check('manifest never jsdelivr fallback', !repoMgr.includes('alternateFetchUrl') &&
  repoMgr.includes('manifest fetch raw retry'));
check('manifest fetch excludes CF killer', repoMgr.includes(
  'Manifest/plugin-list JSON never goes through'));
check('detail bounded + join + terminal error', provVm.includes('withTimeoutOrNull(75_000)') &&
  provVm.includes('repoLoadJobs') && provVm.includes('repoLoadError') &&
  provVm.includes('Loading ALWAYS ends'));
check('detail error+retry rendered', provScreens.includes('repoLoadError.containsKey(repoId)') &&
  provScreens.includes('vm.ensureRepoLoaded(repoId)'));
check('cached dns waiter timeout', doh.includes('existing.get(10,'));

// --- DNS default ------------------------------------------------------
check('dns default automatic store', engineStore.includes('"dns" to "automatic"'));
check('dns default automatic settings label', settings.includes('default = "automatic"'));
check('dns fallback automatic app', engineApp.includes('storedDns.ifBlank { "automatic" }') &&
  engineApp.includes('var dnsMode: Int = 9'));
check('explicit cloudflare still a choice', settings.includes('"cloudflare"') &&
  engineStore.includes('"automatic", "system", "cloudflare"'));

// --- worker static ----------------------------------------------------
check('worker route public', worker.includes('path === "/app/update.json"'));
check('worker last-good anti-rollback', worker.includes('update_manifest') &&
  worker.includes('excluded.version_code >= update_manifest.version_code'));
check('worker etag/cache headers', worker.includes('"Cache-Control": "public, max-age=300"') &&
  worker.includes('If-None-Match'));
check('worker repo icon/display', worker.includes('displayRepoUrl') &&
  worker.includes('icon_url:'));

// --- brace balance on edited Kotlin files -----------------------------
function braceBalance(src) {
  let depth = 0;
  const stripped = src
    .replace(/"""[\s\S]*?"""/g, '""')
    .replace(/"(?:\\.|[^"\\])*"/g, '""')
    .replace(/'(?:\\.|[^'\\])'/g, "''")
    .replace(/\/\/[^\n]*/g, '');
  for (const ch of stripped) {
    if (ch === '{') depth++;
    else if (ch === '}') depth--;
    if (depth < 0) return -1;
  }
  return depth;
}
for (const [name, src] of [
  ['ZaynUpdater.kt', updater], ['MainActivity.kt', main],
  ['ZaynEngine.kt', engine], ['RepositoryManager.kt', repoMgr],
  ['ProvidersViewModel.kt', provVm], ['ProvidersScreens.kt', provScreens],
  ['AccountStrings.kt', acctStrings], ['AccountViewModel.kt', acctVm],
]) check(`brace balance ${name}`, braceBalance(src) === 0);

// --- generator fixture ------------------------------------------------
const gen = require('./generate-update-manifest.js');
const sha = (c) => crypto.createHash('sha256').update(c).digest('hex');
const entries = gen.ABIS.map((abi) => ({
  abi, name: `ZaynPlay-2.9.0-${abi}.apk`, size: 1000 + abi.length, sha256: sha(abi),
}));
const manifest = gen.buildManifest({
  version: '2.9.0', versionCode: 2900, changelog: 'Notes', entries,
});
check('generator schema', manifest.schemaVersion === 1 &&
  manifest.packageName === 'app.netlify.zaynplay' && manifest.tag === 'v2.9.0' &&
  manifest.assets.length === 5 &&
  manifest.assets[0].url ===
    'https://github.com/TheSMandal/zayn-play/releases/download/v2.9.0/ZaynPlay-2.9.0-arm64-v8a.apk');
check('generator rejects wrong vc', (() => {
  try { gen.buildManifest({ version: '2.9.0', versionCode: 2899, changelog: '', entries }); return false; }
  catch { return true; }
})());
check('generator rejects missing abi', (() => {
  try { gen.buildManifest({ version: '2.9.0', versionCode: 2900, changelog: '', entries: entries.slice(1) }); return false; }
  catch { return true; }
})());
check('generator rejects bad name', (() => {
  const bad = entries.map((e) => ({ ...e }));
  bad[0].name = 'ZaynPlay-2.9.0-arm64.apk';
  try { gen.buildManifest({ version: '2.9.0', versionCode: 2900, changelog: '', entries: bad }); return false; }
  catch { return true; }
})());
// CLI fixture with real files
{
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'zp-manifest-'));
  const files = gen.ABIS.map((abi) => {
    const f = path.join(dir, `ZaynPlay-2.9.0-${abi}.apk`);
    fs.writeFileSync(f, `fake-${abi}`);
    return f;
  });
  const notes = path.join(dir, 'notes.md');
  fs.writeFileSync(notes, 'What is new\n');
  const out = path.join(dir, 'update.json');
  require('child_process').execFileSync(process.execPath, [
    path.join(__dirname, 'generate-update-manifest.js'),
    '--version', '2.9.0', '--version-code', '2900',
    '--changelog-file', notes, '--out', out, ...files,
  ], { stdio: 'pipe' });
  const written = JSON.parse(fs.readFileSync(out, 'utf8'));
  check('generator CLI fixture', written.version === '2.9.0' &&
    written.assets.every((a) => a.size > 0 && /^[0-9a-f]{64}$/.test(a.sha256)));
  fs.rmSync(dir, { recursive: true, force: true });
}

// --- atom fallback port ------------------------------------------------
function parseAtom(body, abi) {
  const vc = /^\s*versionCode:\s*(\d+)\s*$/m.exec(body);
  const perAbi = {};
  for (const m of body.matchAll(/SHA-256\s+(arm64-v8a|armeabi-v7a|x86_64|x86):\s*([0-9a-fA-F]{64})/g)) {
    perAbi[m[1]] = m[2].toLowerCase();
  }
  const uni = /APK SHA-256:\s*([0-9a-fA-F]{64})/.exec(body);
  return {
    versionCode: vc ? Number(vc[1]) : null,
    sha: abi === 'universal' ? (uni && uni[1].toLowerCase()) : (perAbi[abi] || null),
  };
}
const atomBody = `Notes\nversionCode: 2900\nSHA-256 arm64-v8a: ${sha('a')}\nAPK SHA-256: ${sha('u')}`;
check('atom parse vc+abi sha', parseAtom(atomBody, 'arm64-v8a').versionCode === 2900 &&
  parseAtom(atomBody, 'arm64-v8a').sha === sha('a'));
check('atom parse universal sha', parseAtom(atomBody, 'universal').sha === sha('u'));
check('atom missing hash fails closed', parseAtom('Notes\nversionCode: 2900', 'arm64-v8a').sha === null);

// --- backoff port -------------------------------------------------------
function backoffMs(failCount, retryAfter) {
  if (retryAfter != null) return retryAfter;
  return Math.min(60000 << Math.min(failCount - 1, 6), 3600000);
}
check('backoff doubles capped', backoffMs(1) === 60000 && backoffMs(2) === 120000 &&
  backoffMs(20) === 3600000);
check('backoff honours retry-after', backoffMs(3, 5000) === 5000);

// --- display url port ---------------------------------------------------
function displayRepoUrl(u) {
  const m = u.match(/^https:\/\/cdn\.jsdelivr\.net\/gh\/([^/]+)\/([^/@]+)@([^/]+)\/(.+)$/i);
  if (m && !/\.json$/i.test(m[3])) {
    return `https://raw.githubusercontent.com/${m[1]}/${m[2]}/${m[3]}/${m[4]}`;
  }
  return u;
}
check('display reverse-derives raw', displayRepoUrl(
  'https://cdn.jsdelivr.net/gh/TheSMandal/zayn-play-repo@main/zaynplay.json') ===
  'https://raw.githubusercontent.com/TheSMandal/zayn-play-repo/main/zaynplay.json');
check('display keeps raw original', displayRepoUrl(
  'https://raw.githubusercontent.com/TheSMandal/zayn-play-repo/main/zaynplay.json') ===
  'https://raw.githubusercontent.com/TheSMandal/zayn-play-repo/main/zaynplay.json');

// --- worker behavioural (import as ESM copy) ---------------------------
(async () => {
  const tmp = path.join(os.tmpdir(), `zp-worker-${process.pid}.mjs`);
  fs.copyFileSync(path.join(root, 'cloud/worker.js'), tmp);
  try {
    const mod = await import(`file://${tmp}`);
    check('worker validates good manifest',
      mod.validateUpdateManifest(manifest) !== null);
    const badUrl = JSON.parse(JSON.stringify(manifest));
    badUrl.assets[0].url = 'https://example.com/ZaynPlay-2.9.0-arm64-v8a.apk';
    check('worker rejects unpinned url', mod.validateUpdateManifest(badUrl) === null);
    const badVc = { ...manifest, versionCode: 2899 };
    check('worker rejects wrong vc', mod.validateUpdateManifest(badVc) === null);
    check('worker displayRepoUrl', mod.displayRepoUrl(
      'https://cdn.jsdelivr.net/gh/TheSMandal/zayn-play-repo@main/zaynplay.json') ===
      'https://raw.githubusercontent.com/TheSMandal/zayn-play-repo/main/zaynplay.json');
  } catch (e) {
    check(`worker import (${e.message})`, false);
  } finally {
    fs.rmSync(tmp, { force: true });
  }
  console.log(`updater-manifest checks: ${pass} PASS / ${fail} FAIL`);
  process.exit(fail ? 1 : 0);
})();
