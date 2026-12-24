#!/usr/bin/env node
// v2.11.4 limits round (audit 06-crash-stability §2: F8/F9/F13/
// F17/F18/F20/F21/F23/F24/F25). Executable logic models of the
// shipped mechanisms + source assertions pinning them in place.
// Models prove the algorithms, never on-phone behaviour.
const fs = require('fs'), path = require('path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
let pass = 0, fail = 0;
const check = (n, ok) => { ok ? pass++ : (fail++, console.log('FAIL', n)); };
const num = (src, re) => { const m = src.match(re); return m ? Number(m[1].replace(/_/g, '')) : NaN; };

const pm = read('app/src/main/java/com/lagradost/cloudstream3/plugins/PluginManager.kt');
const rm = read('app/src/main/java/com/lagradost/cloudstream3/plugins/RepositoryManager.kt');
const zd = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynDownloads.kt');
const sd = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/SmartDns.kt');
const pr = read('player-ui/src/main/java/app/netlify/zaynplay/ui/player/PlayerRuntime.kt');
const zc = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynCrashHandler.kt');
const js = read('app/src/main/java/com/lagradost/cloudstream3/utils/JsInterpreter.kt');
const ar = read('app/src/main/java/app/netlify/zaynplay/engine/APIRepository.kt');
const dg = read('app/src/main/java/com/lagradost/cloudstream3/network/DdosGuardKiller.kt');
const nr = read('app/src/main/java/com/lagradost/nicehttp/NiceResponse.kt');
const oh = read('app/src/main/java/com/lagradost/nicehttp/OkioHelper.kt');
const wv = read('app/src/main/java/com/lagradost/cloudstream3/network/WebViewResolver.kt');
const ma = read('app/src/main/java/app/netlify/zaynplay/MainActivity.kt');

// ---------- F8 local plugin load semaphore(4), same order ----------
check('F8 local gate Semaphore(4)', pm.includes('val localLoadGate = Semaphore(4)'));
check('F8 local amap still alphabetical', pm.includes('sortedPlugins?.sortedBy { it.name }?.amap'));
check('F8 online gate untouched', pm.includes('val loadGate = Semaphore(4)'));
{
  // model: 20 plugins, admission 4, completion order may vary
  // but start order is the sorted order and concurrency <= 4
  let active = 0, maxActive = 0; const started = [];
  const queue = Array.from({ length: 20 }, (_, i) => 'p' + String(i).padStart(2, '0'));
  const running = [];
  const pump = () => {
    while (active < 4 && queue.length) {
      const name = queue.shift(); started.push(name); active++;
      maxActive = Math.max(maxActive, active);
      running.push(name);
    }
  };
  pump();
  while (running.length) { running.shift(); active--; pump(); }
  check('F8 model max concurrency 4', maxActive === 4);
  check('F8 model start order = sorted order',
    started.every((n, i) => n === 'p' + String(i).padStart(2, '0')));
}

// ---------- F9 download/dex/manifest caps ----------
const MAX_PLUGIN = pm.includes('MAX_PLUGIN_BYTES: Long = 64L * 1024 * 1024') ? 64 * 1024 * 1024 : NaN;
check('F9 hard cap 64MB parsed', MAX_PLUGIN === 67108864);
check('F9 manifest cap 1MB', pm.includes('MAX_MANIFEST_BYTES: Long = 1024L * 1024'));
check('F9 manifest bounded read', pm.includes('readBounded(stream, MAX_MANIFEST_BYTES)') && !pm.includes('reader.readText()'));
check('F9 dex budget across entries', pm.includes('var dexBudget = MAX_PLUGIN_BYTES') && pm.includes('readBounded(it, dexBudget)') && !pm.includes('it.readBytes()'));
check('F9 local oversize skipped', pm.includes('file.length() > MAX_PLUGIN_BYTES'));
check('F9 stream abort present', rm.includes('PluginTooLargeException') && rm.includes('baseBytes + written > limitBytes'));
check('F9 hash arbitration kept', rm.includes('if (expectedFileHash != null)') && rm.includes('hash_mismatch'));
check('F9 resume kept', rm.includes('bytes=$downloadedBytes-') && rm.includes('Content-Range mismatch'));
{
  // model: limit selection mirrors RepositoryManager
  const limit = (hash, expected) => hash ? MAX_PLUGIN : Math.min(expected ?? MAX_PLUGIN, MAX_PLUGIN);
  check('F9 model hash present -> hard cap only (stale size ok)', limit('abc', 1000) === MAX_PLUGIN);
  check('F9 model no hash -> expected size aborts', limit(null, 1000) === 1000);
  check('F9 model no hash/size -> hard cap', limit(null, null) === MAX_PLUGIN);
  check('F9 model expected > cap clamped', limit(null, MAX_PLUGIN * 2) === MAX_PLUGIN);
  // model: stream abort fires on the chunk crossing the limit,
  // resume base counted
  const stream = (base, chunks, lim) => { let w = 0; for (const c of chunks) { w += c; if (base + w > lim) return 'abort'; } return 'ok'; };
  check('F9 model resume base counted', stream(900, [50, 60], 1000) === 'abort');
  check('F9 model exact limit ok', stream(0, [500, 500], 1000) === 'ok');
  // model: dex budget across entries (zip-bomb second entry)
  const dex = sizes => { let budget = MAX_PLUGIN; for (const s of sizes) { if (s > budget) return 'reject'; budget -= s; } return 'ok'; };
  check('F9 model multidex under cap ok', dex([10e6, 20e6, 30e6]) === 'ok');
  check('F9 model zip-bomb total rejected', dex([40e6, 40e6]) === 'reject');
}

// ---------- F13 HLS debounce + bounded producer + segment cap ----------
const MAX_SEG = num(zd, /MAX_HLS_SEGMENTS = ([\d_]+)/);
check('F13 segment cap 20000', MAX_SEG === 20000);
check('F13 cap enforced', zd.includes('totalSegments > MAX_HLS_SEGMENTS'));
check('F13 debounce helper', zd.includes('writeManifestDebouncedLocked') && zd.includes('MANIFEST_DEBOUNCE_MS = 2_000L') && zd.includes('MANIFEST_BATCH_SEGMENTS = 32'));
check('F13 forced flush finally', /finally \{[^}]*writeManifest\(\)/s.test(zd));
check('F13 no per-segment coroutine', !zd.includes('missing.map { task ->') && zd.includes('minOf(6, missing.size)'));
check('F13 resume identity untouched', zd.includes('ResumeLogic.reuseDecision') && zd.includes('structureFp'));
{
  // model: debounce writes for 1000 segments completing 10ms apart
  let dirty = 0, last = 0, writes = 0;
  for (let i = 1; i <= 1000; i++) {
    dirty++; const now = i * 10;
    if (dirty >= 32 || now - last >= 2000) { writes++; dirty = 0; last = now; }
  }
  writes++; // forced final flush
  check('F13 model manifest writes << segments', writes <= 40 && writes < 1000 / 10);
  // model: 6 workers pull 10000 items, concurrency never > 6,
  // every item exactly once
  let idx = 0; const seen = new Set(); let active = 0, maxActive = 0;
  const workers = Array.from({ length: 6 }, () => ({ busy: false }));
  let done = 0;
  while (done < 10000) {
    for (const w of workers) {
      if (!w.busy && idx < 10000) { w.busy = true; seen.add(idx++); active++; maxActive = Math.max(maxActive, active); }
      else if (w.busy) { w.busy = false; active--; done++; }
    }
  }
  check('F13 model producer bound 6, all once', maxActive <= 6 && seen.size === 10000);
}

// ---------- F18 SmartDns learned-map eviction ~512 ----------
const CAP = num(sd, /LEARNED_MAP_CAP = ([\d_]+)/);
check('F18 cap 512', CAP === 512);
for (const m of ['trimIncumbents()', 'trimUntilMap(demotedUntil)', 'trimUntilMap(pinnedPoisonedUntil)',
                 'trimUntilMap(familyPrefUntil)', 'trimTimestampMap(lastRotateAt)',
                 'trimTimestampMap(lastFamilyAt)', 'trimWinStreak(host)'])
  check('F18 trim wired: ' + m, sd.includes(m));
check('F18 incumbents old 768 bound gone', !sd.includes('incumbents.size > 768'));
check('F18 answer/negative caps kept', sd.includes('answerCache.size > 512') && sd.includes('negativeUntil.size > 512'));
check('F18 scores bound kept (3 grains)', sd.includes('scores.size > 1536'));
check('F18 manual exactness comment', sd.includes('Manual DNS modes never enter SmartDns'));
{
  // model: until-map trim drops expired first, then soonest expiry,
  // keeps the freshest entries (best-known learning survives)
  const trimUntil = (map, now) => {
    if (map.size <= CAP) return map;
    for (const [k, v] of map) if (v <= now) map.delete(k);
    if (map.size > CAP) {
      const sorted = [...map.entries()].sort((a, b) => a[1] - b[1]);
      sorted.slice(0, map.size - (CAP - 64)).forEach(([k]) => map.delete(k));
    }
    return map;
  };
  const m = new Map();
  for (let i = 0; i < 600; i++) m.set('h' + i, 1000 + i);       // live, expiry ascending
  for (let i = 0; i < 100; i++) m.set('dead' + i, 500);          // expired at now=1000
  trimUntil(m, 1000);
  check('F18 model expired dropped first', ![...m.keys()].some(k => k.startsWith('dead')));
  check('F18 model size bounded', m.size <= CAP);
  check('F18 model freshest kept', m.has('h599') && m.has('h598'));
}

// ---------- F20 portrait swipe coalesce ----------
check('F20 latest-offset holder', pr.includes('swipeOffsetLatest') && pr.includes('swipeSendActive'));
check('F20 animate supersedes pending', pr.includes('swipeOffsetLatest.set(null)'));
{
  // model: sender loop drains latest only; burst of moves while a
  // send is in flight collapses to one extra send with the last
  // value; final 0f reset is never dropped
  const sent = [];
  let latest = null, active = false;
  const send = v => { latest = v; if (active) return; active = true;
    while (latest !== null) { const n = latest; latest = null; sent.push(n);
      if (n === 10) { send(20); send(30); send(40); } } // moves during flight
    active = false; if (latest !== null) { const r = latest; latest = null; send(r); } };
  send(10); send(0);
  check('F20 model burst coalesced to latest', JSON.stringify(sent) === '[10,40,0]');
}

// ---------- F21 heartbeat / exit-reason ----------
check('F21 boot marker + heartbeat', zc.includes('boot-marker.txt') && zc.includes('zayn-boot-heartbeat'));
check('F21 exit info API30', zc.includes('getHistoricalProcessExitReasons') && zc.includes('SDK_INT >= 30'));
check('F21 note in report storage', zc.includes('previous-exit.txt') && zc.includes('previous process exit'));
check('F21 honest unknown below API30', zc.includes('API < 30'));
check('F21 native honest limit', zc.includes('native crash: reason only, no stack'));
check('F21 crash chain kept', zc.includes('previous?.uncaughtException(thread, throwable)'));
{
  // model: reason classification table mirrors describeExitInfo
  const name = r => ({0:'UNKNOWN',1:'EXIT_SELF',2:'SIGNALED',3:'LOW_MEMORY',4:'CRASH',
    5:'CRASH_NATIVE',6:'ANR',10:'USER_REQUESTED',11:'USER_STOPPED'})[r] ?? 'REASON_' + r;
  check('F21 model LMK classified ordinary', name(3) === 'LOW_MEMORY');
  check('F21 model ANR/native distinct', name(6) === 'ANR' && name(5) === 'CRASH_NATIVE');
  check('F21 model unknown future reason safe', name(99) === 'REASON_99');
}

// ---------- F23 JsInterpreter allocation caps ----------
const ALLOC = num(js, /JS_MAX_SINGLE_ALLOC: Int = ([\d_]+)/);
check('F23 cap 16M', ALLOC === 16000000);
check('F23 repeat/pad/array wired', js.includes('JS_MAX_SINGLE_ALLOC / obj.length') &&
  js.includes('coerceIn(0, JS_MAX_SINGLE_ALLOC)'));
{
  const repeat = (s, n) => (!s || n <= 0) ? '' : s.repeat(Math.min(n, Math.floor(ALLOC / s.length)));
  check('F23 model repeat bomb capped', repeat('x', 2e9).length === ALLOC);
  check('F23 model repeat normal exact', repeat('ab', 3) === 'ababab');
  const padStart = (s, len, pad) => { len = Math.max(0, Math.min(len, ALLOC));
    if (s.length >= len || !pad) return s;
    const need = len - s.length, reps = Math.ceil(need / pad.length);
    return pad.repeat(reps).slice(0, need) + s; };
  check('F23 model pad bomb capped', padStart('x', 2e9, 'yz').length === ALLOC);
  check('F23 model pad normal exact', padStart('5', 3, '0') === '005');
  check('F23 model long pad cannot multiply', padStart('x', 100, 'p'.repeat(1000000)).length === 100);
  const arr = n => Math.max(0, Math.min(Math.trunc(n) || 0, ALLOC));
  check('F23 model Array(n) capped', arr(2e9) === ALLOC && arr(-5) === 0 && arr(3) === 3);
}

// ---------- F24 APIRepository timeout cap ----------
check('F24 search cap 150s', ar.includes('SEARCH_CAP_MS = 150_000L'));
check('F24 search/quickSearch capped', ar.includes('getTimeoutCapped(api.searchTimeoutMs, searchCapFor(api))') &&
  ar.includes('getTimeoutCapped(api.quickSearchTimeoutMs, searchCapFor(api))'));
check('F24 own-solver 150s kept', ar.includes('OWN_SOLVER_CAP_MS = 150_000L') && ar.includes('loadCapFor') && ar.includes('mainPageCapFor'));
check('F24 loadLinks deliberately uncapped', ar.includes('withTimeout(getTimeout(api.loadLinksTimeoutMs))'));
{
  const getTimeout = d => Math.max(5000, Math.min(d ?? 120000, 480000));
  const capped = (d, cap) => Math.min(getTimeout(d), cap);
  check('F24 model default search unchanged', capped(null, 150000) === 120000);
  check('F24 model declared 480s search -> 150s', capped(480000, 150000) === 150000);
  check('F24 model declared 30s search kept', capped(30000, 150000) === 30000);
}

// ---------- F25 minors ----------
check('F25 DdosGuard per-host lock', dg.includes('hostLockStripes') && dg.includes('Re-check inside the lock'));
check('F25 DdosGuard path single-flight', dg.includes('bypassPathLock'));
const LARGE = num(nr, /MAX_TEXT_LARGE_SIZE: Long = ([\d_]+)/);
check('F25 textLarge cap 32MB', LARGE === 32000000);
check('F25 textLarge bounded read', nr.includes('readLimited(b, MAX_TEXT_LARGE_SIZE)') && !nr.includes('body?.string()'));
check('F25 documentLarge inherits cap', nr.includes('Jsoup.parse(textLarge)'));
check('F25 Okio fallback bounded', oh.includes('readBoundedString') && !oh.includes('return source.readString(charset)'));
check('F25 UA cache volatile + destroy', wv.includes('@Volatile') && wv.includes('probe?.destroy()'));
check('F25 UA no main deadlock shape', wv.includes('Looper.myLooper()') && wv.includes('Never hold the lock across the Main hop'));
check('F25 WebView destroy success path', /fixedRequest != null\) \{\s*\/\/ \(v2\.11\.4 F25\)[\s\S]*?destroyWebView\(\)/.test(wv));
{
  // model: single-flight — 10 concurrent 403s, one cookie fetch
  let fetches = 0; const cache = {};
  const bypass = host => cache[host] ?? (fetches++, cache[host] = { c: '1' });
  for (let i = 0; i < 10; i++) bypass('example.com');
  bypass('other.com');
  check('F25 model one fetch per host', fetches === 2);
}

// ---------- F17 timing log only ----------
check('F17 timing log present', ma.includes('engineStore-construct ms='));
check('F17 construction still on Main in onCreate', ma.includes('engineStore = EngineStore(this)'));
const db = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynDatabase.kt');
check('F17 allowMainThreadQueries untouched', db.includes('allowMainThreadQueries()'));

console.log(`v2114-limits: ${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
