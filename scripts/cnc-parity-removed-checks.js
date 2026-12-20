// CNC CloudStream-parity + removed-file checks.
// Samim: same CNC in CloudStream plays fine, Zayn failed
// with child HTTP 200 body "File Has been Removed." — so
// removed is NOT unavoidable; Zayn's pipeline differed.
// Models: body classification, exact probe cache + cap,
// removed fast-fail / transform memo, base-change gate.
// Wiring: CS-exact first-play headers (hd=on rescue-only),
// real base re-probe (prefs + plugin static + system-DNS
// demotion), warm-slot bypass on recovery, mirror
// fast-play off, bulk-title playback gate/cancel, stale
// child-cookie clear. Gate pins 2.10.2.
const fs = require('fs');
const read = (f) => fs.readFileSync(f, 'utf8');
let pass = 0, fail = 0;
function check(name, ok) {
  if (ok) { pass++; } else { fail++; console.log('FAIL ' + name); }
}

const eng = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const player = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynPlayer.kt');
const headers = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynHeaderManager.kt');
const rescue = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynMirrorRescue.kt');
const cnc = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/CncTitleResolver.kt');
const enricher = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/TitleEnrichment.kt');
const smartDns = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/SmartDns.kt');
const gradle = read('app/build.gradle.kts');

check('version 2.10.3-test1/3003',
  gradle.includes('versionCode = 3003') &&
  gradle.includes('versionName = "2.10.3-test1"'));

// ---- body classification model (mirrors classifyBody) ----
function classify(body, tooLarge = false) {
  if (tooLarge) return 'too_large';
  const head = body.replace(/^[\uFEFF \t\r\n]+/, '');
  if (head.startsWith('#EXTM3U')) return 'playlist';
  if (!head.trim()) return 'empty';
  const lower = head.toLowerCase();
  if (head.length <= 512 &&
      /\bfile\b[^.\n]{0,40}\b(removed|deleted)\b/.test(lower)) {
    return 'removed_file';
  }
  if (lower.startsWith('<!doctype html') ||
      lower.startsWith('<html') || head.startsWith('<')) return 'html';
  if (head.startsWith('{') || head.startsWith('[')) return 'json';
  return 'text';
}
check('classify playlist', classify('#EXTM3U\n#EXTINF:10,\nseg.ts') === 'playlist');
check('classify proven Hotstar body',
  classify('File Has been Removed.') === 'removed_file');
check('classify deleted variant',
  classify('This file has been deleted') === 'removed_file');
check('classify html', classify('<html><body>blocked</body>') === 'html');
check('classify json', classify('{"error":"x"}') === 'json');
check('classify empty', classify('  \n') === 'empty');
check('classify long page mentioning removal is not removed_file',
  classify('<html>' + 'file removed '.repeat(100)) === 'html');
check('classify playlist mentioning removed stays playlist',
  classify('#EXTM3U\n# file removed note\n#EXTINF:1,\na.ts') === 'playlist');
check('kotlin classifyBody wired everywhere',
  (eng.match(/classifyBody\(/g) || []).length >= 5 &&
  rescue.includes('enum class BodyClass') &&
  eng.includes('body=${probe.bodyClass}') &&
  eng.includes('body=$masterClass'));

// ---- exact probe cache + cap model ----
function makeProber(network) {
  const cache = new Map();
  let budget = 48;
  return {
    probe(url, hdrs, label) {
      const key = url + '|' + JSON.stringify(hdrs);
      if (cache.has(key)) return { ...cache.get(key), cached: true };
      if (budget-- <= 0) return { valid: false, bodyClass: 'probe_cap' };
      const r = network(url, hdrs, label);
      const definitive = r.valid || r.bodyClass === 'removed_file' ||
        r.status === 404 || r.status === 410 ||
        (r.status === 200 && r.bodyClass !== 'too_large');
      if (definitive) cache.set(key, r);
      return r;
    },
    budgetLeft: () => budget,
  };
}
{
  let calls = 0;
  const p = makeProber(() => {
    calls++;
    return { valid: false, status: 200, bodyClass: 'removed_file' };
  });
  const u = 'https://s88.nm-cdn23.top/v/720.m3u8?in=tok';
  const h = { referer: 'https://net52.cc/', Cookie: 'hd=on' };
  p.probe(u, h, 'validate-child');
  p.probe(u, h, 'original+hd');       // ladder repeat
  p.probe(u, h, 'original+hd:variant'); // cross-check repeat
  check('exact probe cached across validate/ladder/cross-check',
    calls === 1);
  p.probe(u, { referer: 'https://net52.cc/' }, 'original');
  check('different headers = different exact probe', calls === 2);
}
{
  let calls = 0;
  const p = makeProber(() => {
    calls++;
    return { valid: false, status: 503, bodyClass: 'html' };
  });
  p.probe('https://h/v.m3u8', {}, 'a');
  p.probe('https://h/v.m3u8', {}, 'a');
  check('transient 503 never cached', calls === 2);
}
{
  // Cap covers cross-checks: 48 network probes total.
  let calls = 0;
  const p = makeProber((url) => {
    calls++;
    return { valid: true, status: 200, bodyClass: 'playlist' };
  });
  for (let i = 0; i < 60; i++) p.probe('https://h/' + i + '.m3u8', {}, 'x');
  check('probe cap covers ladder+cross-check network probes',
    calls === 48 && p.budgetLeft() <= 0);
}
check('kotlin probe cache + budget wiring',
  eng.includes('mirrorProbeCache') &&
  eng.includes('AtomicInteger(48)') &&
  eng.includes('body=probe_cap') &&
  eng.includes('cached=true'));

// ---- removed fast-fail / transform memo model ----
{
  // Ladder over 4 variants x transforms; removed on 3
  // distinct hosts for one path aborts; a removed
  // transform is never re-probed on later variants.
  const removedHosts = new Set();
  const removedTransforms = new Set();
  let probes = 0, aborted = false;
  const transforms = ['original', 'original+hd', 'strip', 'known',
    'swap', 'relay1', 'relay4'];
  outer:
  for (let v = 0; v < 4; v++) {
    for (const t of transforms) {
      if (removedTransforms.has(t)) continue;
      probes++;
      // Every host answers removed for this file.
      removedTransforms.add(t);
      removedHosts.add('host-' + t);
      if (removedHosts.size >= 3) { aborted = true; break outer; }
    }
  }
  check('removed fast-fail after 3 distinct hosts, not 4x18 probes',
    aborted && probes === 3);
}
check('kotlin removed fast-fail + transform memo wiring',
  eng.includes('mirror-rescue removed-file fast fail') &&
  eng.includes('removedTransforms') &&
  eng.includes('notFoundTransforms') &&
  eng.includes('removedVariants >= 2'));

// ---- base-change gate model ----
function baseDecision(oldHost, newHost, childAlive) {
  const verified = oldHost != null && newHost != null &&
    newHost !== oldHost;
  return {
    secondLadder: verified,
    plays: childAlive, // child validation decides
  };
}
check('base verified change earns second ladder',
  baseDecision('a.top', 'b.top', false).secondLadder === true);
check('base null old: no ladder replay (was vacuous pass)',
  baseDecision(null, 'b.top', false).secondLadder === false);
check('base null new: no ladder replay',
  baseDecision('a.top', null, false).secondLadder === false);
check('base same host: no ladder, alive child still plays',
  baseDecision('a.top', 'a.top', true).secondLadder === false &&
  baseDecision('a.top', 'a.top', true).plays === true);
check('kotlin verified-change gate wiring',
  eng.includes('verifiedChange') &&
  eng.includes('no second ladder, child validation decides'));

// ---- CloudStream parity wiring ----
check('first-play headers provider-only (no invented hd=on)',
  headers.includes('CloudStream parity: provider headers ONLY') &&
  rescue.includes('Transform("original", addHdCookie = false)') &&
  rescue.includes('Transform("original+hd")') &&
  eng.includes('transform.addHdCookie'));
check('player Cronet + system DNS parity kept',
  player.includes('play engine=Cronet (CloudStream parity)') &&
  player.includes('dns(okhttp3.Dns.SYSTEM)'));
check('mirror fast-play background mint disabled',
  eng.includes('val effectiveFastPlay = fastPlay && !mirror'));
check('mirror-parity diagnostic line',
  eng.includes('mirror-parity provider=') &&
  eng.includes('fromWarmSlot=${resolved.fromWarmSlot}') &&
  eng.includes('cookieNames=$cookieNames'));
check('real base re-probe: prefs + static + dns demote',
  eng.includes('clearPluginApiBaseStatic(ap.api, oldBase)') &&
  eng.includes('staticCleared=$staticCleared') &&
  eng.includes('SmartDns.demoteHostToSystem') &&
  smartDns.includes('fun demoteHostToSystem'));
check('static clear exact-value only',
  eng.includes('field.get(target) == oldBase'));
check('warm bypass on recovery',
  eng.includes('bypassWarmSlot = true') &&
  eng.includes('bypassWarmSlot=$bypassWarmSlot') &&
  eng.includes('never consume the warm'));
check('stale child cookies cleared, fresh preserved',
  headers.includes('fun clearCookiesForHosts') &&
  headers.includes('capturedBeforeMs') &&
  eng.includes('stale child cookies cleared'));

// ---- bulk title playback gate ----
check('bulk gate: playback start cancels bulk only',
  cnc.includes('fun onPlaybackStarted()') &&
  cnc.includes('flight.bulkOnly.get()') &&
  enricher.includes('CncTitleResolver.onPlaybackStarted()'));
check('bulk bounded lanes, no unbounded IO fan-out',
  cnc.includes('minOf(12, list.size)') &&
  cnc.includes('directBackgroundSemaphore = Semaphore(12)'));
check('bulk passes gate-checked, no force-retry into playback',
  cnc.includes('playbackGateSeq.get() != gateSeq') &&
  cnc.includes('No force-retry pass into a running playback'));
check('neighbour bulk yields to foreground content load',
  cnc.includes('!priority && (TitleEnricher.isForegroundBusy()'));
check('single priority titleFor ungated (instant titles)',
  cnc.includes('bulk: Boolean = false') &&
  cnc.includes('existing.bulkOnly.set(false)'));
check('bulk direct calls cancelled on playback',
  cnc.includes('bulkDirectCalls') &&
  cnc.includes('call.cancel()'));

console.log(`cnc parity/removed checks: ${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
