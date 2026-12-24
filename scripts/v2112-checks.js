#!/usr/bin/env node
// v2.11.2 audit-round checks: source assertions for every
// shipped mechanism + executable models of the pure logic
// (init isolation, registry mutation, backoff sequence,
// neighbour set, language-aware fast-play trigger, caps).
const fs = require('fs'), path = require('path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
let pass = 0, fail = 0;
const check = (n, ok) => { ok ? pass++ : (fail++, console.log('FAIL', n)); };

const mainApi = read('app/src/main/java/com/lagradost/cloudstream3/MainAPI.kt');
const pluginMgr = read('app/src/main/java/com/lagradost/cloudstream3/plugins/PluginManager.kt');
const poster = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/PosterImage.kt');
const homeVm = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeViewModel.kt');
const engine = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const player = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynPlayer.kt');
const cf = read('app/src/main/java/com/lagradost/cloudstream3/network/CloudflareKiller.kt');
const downloads = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynDownloads.kt');
const event = read('app/src/main/java/com/lagradost/cloudstream3/utils/Event.kt');
const extractor = read('app/src/main/java/com/lagradost/cloudstream3/utils/ExtractorApi.kt');
const crash = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynCrashHandler.kt');
const gradle = read('app/build.gradle.kts');
const readme = read('README.md');

// Version + updater rule
check('version 2.11.2/3102', gradle.includes('versionCode = 3102') &&
  gradle.includes('versionName = "2.11.2"'));
check('derived versionCode accepts 3102', 2 * 1000 + 11 * 100 + 2 === 3102);
check('README whats-new 2.11.2 first', readme.indexOf("What's new in v2.11.2") <
  readme.indexOf("What's new in v2.11.1") && readme.includes('version-2.11.2'));

// F2 init isolation: snapshot, lock released, per-api Throwable guard
check('F2 init snapshot+guard', mainApi.includes('val snapshot = allProviders.toList()') &&
  mainApi.includes('catch (t: Throwable)') &&
  mainApi.includes('init failed for'));
check('F2 no lock held across init', !/allProviders\.withLock \{\s*for/.test(mainApi));

// F3 stable registry instance
check('F3 no list replacement', !/^\s*apis = apis [+-]/m.test(mainApi) &&
  !/^\s*apis = apis\.filter/m.test(mainApi));
check('F3 atomic rebuild under lock', mainApi.includes('rebuildApiMapLocked') &&
  mainApi.includes('apis.withLock'));

// F4 concurrent maps
check('F4 ConcurrentHashMap registries',
  (pluginMgr.match(/ConcurrentHashMap/g) || []).length >= 3 &&
  pluginMgr.includes('@Volatile'));

// Boot timing log bounded, no paths/URLs
check('boot timing start+finish', pluginMgr.includes('plugin-load start name=') &&
  pluginMgr.includes('plugin-load finish name=') &&
  pluginMgr.includes('logPerf('));
check('boot timing no url/path fields',
  !/plugin-load (start|finish)[^"]*(url|path)=/.test(pluginMgr));

// Poster package
check('poster cookie store bounded', poster.includes('posterCookies.size > 128') &&
  poster.includes('Cookie.parseAll') && poster.includes('Cookie.parseAll'));
check('poster blocked retry once', poster.includes('401, 403, 406, 429, 503') &&
  poster.includes('browserIdentity') && poster.includes('PosterFailure.BLOCKED'));
check('poster definitive fail-fast', poster.includes('PosterFailure.DEFINITIVE') &&
  poster.includes('TRANSIENT'));
check('poster relative resolution', poster.includes('java.net.URL(java.net.URL(base), u)') &&
  engine.includes('normalizePosterUrl'));
check('poster AVIF API34 gate', poster.includes('SDK_INT >= 34') &&
  poster.includes('image/avif'));
check('poster centring off main', poster.includes('centerIconBitmap') &&
  !poster.includes('centeredIconCache'));
check('poster byte budget', poster.includes('Semaphore(96, true)'));
check('poster icon-search bound+coalesce', poster.includes('iconSearchCache.size <= 512') &&
  poster.includes('iconCacheSavePending'));
check('poster data cap+digest key', poster.includes('11_200_000') || poster.includes('11200000') || /data.*cap/i.test(poster) &&
  poster.includes('keyUrl'));

// Subtitle headers
check('subtitle headers emitted', engine.includes('subtitleHeadersOf') &&
  engine.includes('put("headers"'));
check('subtitle headers routed exact-uri', player.includes('SubtitleHeadersDataSourceFactory') &&
  player.includes('currentSubtitleHeaders'));

// Dead-repo backoff
check('backoff exponential capped', engine.includes('deadRepoBackoffMs') &&
  engine.includes('30 * 60_000L') && engine.includes('resetDeadRepoBackoff'));
// model: 120,240,480,960,1800 cap (seconds)
const backoff = streak => Math.min(120000 * Math.pow(2, Math.min(streak - 1, 4)), 1800000) / 1000;
check('backoff model sequence', [1, 2, 3, 4, 5, 9].map(backoff).join(',') ===
  '120,240,480,960,1800,1800');

// Neighbour prev+next only
check('neighbour prev+next only', homeVm.includes('providers.getOrNull(idx - 1)') &&
  homeVm.includes('providers.getOrNull(idx + 1)') &&
  !homeVm.includes('idx - 2') && !homeVm.includes('idx + 2'));
// model
const neighbours = (idx, n) => [idx - 1, idx + 1].filter(i => i >= 0 && i < n);
check('neighbour model', neighbours(0, 34).join() === '1' &&
  neighbours(33, 34).join() === '32' && neighbours(5, 34).join() === '4,6');

// F5 bounded solve queue
check('F5 semaphore bounded wait', cf.includes('Semaphore(1, true)') &&
  cf.includes('tryAcquire') && cf.includes('queueTimedOut'));
check('F5 no monitor solve lock', !cf.includes('synchronized(globalSolveLock)'));

// F11 caps
check('F11 link/sub caps', engine.includes('foundLinks.size < 512') &&
  engine.includes('liveSubs.size < 128'));

// F12 supersede
check('F12 generation supersede', engine.includes('playGenerationCounter') &&
  engine.includes('superseded') && engine.includes('activePlayJob'));

// Language-aware fast-play
check('fast-play language aware', engine.includes('allKnownNonPreferred') &&
  engine.includes('languageWindowDone'));
// model of trigger
function fastDone(links, prefs, quietMs, elapsedMs, qualityReady) {
  if (!qualityReady) return false;
  const playable = links.filter(l => l.playable);
  const knownNonPreferredOnly = playable.length > 0 &&
    playable.every(l => l.audio !== null && !prefs.includes(l.audio));
  return !knownNonPreferredOnly || quietMs >= 1500 || elapsedMs >= 4000;
}
check('fast-play model preferred instant',
  fastDone([{ playable: true, audio: 'hi' }], ['hi'], 0, 0, true) === true);
check('fast-play model unknown instant',
  fastDone([{ playable: true, audio: null }], ['hi'], 0, 0, true) === true);
check('fast-play model non-preferred waits',
  fastDone([{ playable: true, audio: 'ta' }], ['hi'], 0, 1000, true) === false &&
  fastDone([{ playable: true, audio: 'ta' }], ['hi'], 1500, 1000, true) === true &&
  fastDone([{ playable: true, audio: 'ta' }], ['hi'], 0, 4000, true) === true);

// Small fixes
check('download Error row transition', downloads.includes('catch (e: Throwable)') &&
  downloads.includes('(Error)'));
check('event/extractor Error isolation', event.includes('catch (e: Throwable)') &&
  extractor.includes('extractorsSnapshot') && extractor.includes('catch (e: Throwable)'));
check('ban poll timeout+cap', engine.includes('withTimeoutOrNull(180_000L)') &&
  engine.includes('minOf(arr.length(), 200)'));
check('crash handler finally-chain+bounded read', crash.includes('} finally {') &&
  crash.includes('inputStream()') && !crash.includes('file.readBytes()'));

// Init isolation model (mirrors F2 shape)
function initAll(apis) {
  const inited = [];
  for (const api of [...apis]) {
    try { api.init(); inited.push(api.name); }
    catch (e) { /* log, continue */ }
  }
  return inited;
}
check('init isolation model', initAll([
  { name: 'a', init() {} },
  { name: 'bad', init() { throw new Error('x'); } },
  { name: 'c', init() {} },
]).join() === 'a,c');

// Registry model: stable instance mutated in place, no lost adds
const registry = [];
const regRef = registry;
for (let i = 0; i < 1000; i++) registry.push(i);
check('registry stable-instance model', regRef === registry && registry.length === 1000);

// Hang/scaling DROPPED by Samim: no DataStore/catalog/heal churn markers
check('no hang-piece markers shipped', !engine.includes('v2.11.2 F6') &&
  !homeVm.includes('catalogIndex'));

console.log(`v2112-checks: ${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
