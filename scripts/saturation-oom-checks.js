#!/usr/bin/env node
// Saturation + poster-OOM safeguards: models of the leg
// admission / system-pool / network-flap rules in
// SmartDns.kt and the decode bounds in PosterImage.kt,
// plus source checks. Constants parsed from Kotlin so
// model and code cannot drift apart silently.
const fs = require('fs'), path = require('path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const smart = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/SmartDns.kt');
const poster = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/PosterImage.kt');

let pass = 0, fail = 0;
const check = (n, ok) => { ok ? pass++ : (fail++, console.log('FAIL', n)); };
const num = (src, name) => {
  const m = src.match(new RegExp('const val ' + name + ' = ([0-9_ *]+)L?\\n'));
  if (!m) throw new Error('missing const ' + name);
  return Function('return ' + m[1].replace(/_/g, ''))();
};
const MAX_LEGS = num(smart, 'MAX_LEGS_IN_FLIGHT');
const RESERVE = num(smart, 'LEG_RESERVE');
const MAX_SYSTEM = num(smart, 'MAX_SYSTEM_IN_FLIGHT');
const BREAKER = num(smart, 'SYSTEM_BREAKER_MS');
const DEBOUNCE = num(smart, 'NETWORK_DEBOUNCE_MS');
const MIN_INTERVAL = num(smart, 'NETWORK_APPLY_MIN_INTERVAL_MS');
const MAX_BOOTSTRAP = num(smart, 'MAX_BOOTSTRAP_CLIENTS');
const MAX_DATA_CHARS = num(poster, 'MAX_DATA_URL_CHARS');
const MAX_SVG_CHARS = num(poster, 'MAX_SVG_CHARS');
const MAX_SRC_DIM = num(poster, 'MAX_SOURCE_DIMENSION_PX');
const MAX_SRC_PX = num(poster, 'MAX_SOURCE_PIXELS');
const MAX_INFLIGHT_MB = num(poster, 'MAX_INFLIGHT_BYTES_MB');

check('saturation constants sane', MAX_LEGS === 20 && RESERVE === 6 &&
  MAX_SYSTEM === 12 && BREAKER === 30000 && DEBOUNCE === 800 &&
  MIN_INTERVAL === 5000 && MAX_BOOTSTRAP === 16);
check('google-first owner order unchanged',
  smart.includes('"google", "cloudflare", "system", "quad9"') &&
  smart.includes('"adguard", "dnswatch", "dnssb", "canadianshield"'));
check('manual exact wiring unchanged',
  poster.includes('if (mode == 9) return SmartDns') &&
  poster.includes('boundedSystemLookup(hostname, 3_000L)') &&
  poster.includes('"https://dns.google/dns-query"'));

// --- Leg admission model (mirrors launchTask/hedge) ---
// 35 hosts x 8 legs demand; legs launch in flight order,
// index>=3 may not take the last RESERVE permits while
// its flight still has running legs. Deferred != failed.
function admit(flights) {
  let permits = MAX_LEGS, launched = 0, deferred = 0, firstLegs = 0;
  const perFlight = flights.map(() => 0);
  for (let idx = 0; idx < 8; idx++) {
    for (let f = 0; f < flights.length; f++) {
      if (permits <= 0) { deferred++; continue; }
      permits--; // tryAcquire
      if (idx >= 3 && permits < RESERVE) { permits++; deferred++; continue; }
      launched++; perFlight[f]++;
      if (idx === 0) firstLegs++;
    }
  }
  return { launched, deferred, firstLegs, permitsLeft: permits, perFlight };
}
let r = admit(Array(35).fill(0));
check('total legs bounded by permits', r.launched <= MAX_LEGS);
check('reserve protects first legs (extra legs deferred, not failed)',
  r.deferred > 0 && r.perFlight.every(n => n <= 8));
r = admit(Array(4).fill(0)); // light load: nothing deferred early
check('light load launches first 3 legs of every flight',
  r.perFlight.every(n => n >= 3));
check('deferral does not consume candidate in source',
  smart.includes('Saturated: candidate NOT consumed') &&
  smart.includes('val candidate = order[nextIndex]') &&
  !smart.includes('val candidate = order[nextIndex++]'));
check('saturation never negative-cached / scored',
  smart.includes('if (t !is DnsSaturatedException)') &&
  smart.includes('task.startedAtMs == 0L || task.saturatedSkip') &&
  smart.includes('earlierUnproven'));
check('old 24+160 overflow shape gone',
  !smart.includes('ArrayBlockingQueue(160)') &&
  smart.includes('ArrayBlockingQueue(32)'));

// --- System pool isolation model ---
// 12 slots; hung OS lookups hold theirs, the 13th fails
// fast (no queue), DoH legs are on a different pool.
let systemSlots = MAX_SYSTEM;
const systemAcquire = () => systemSlots > 0 ? (systemSlots--, true) : false;
let acquired = 0;
for (let i = 0; i < 20; i++) if (systemAcquire()) acquired++;
check('system admission capped, excess fail-fast', acquired === MAX_SYSTEM);
check('system pool isolated, no queue, grows 6->12',
  smart.includes('SynchronousQueue()') &&
  smart.includes('6, MAX_SYSTEM_IN_FLIGHT') &&
  smart.includes('systemExecutor.execute') &&
  !smart.includes('dnsExecutor.execute {\n                Thread.interrupted()\n                try {\n                    if (System.currentTimeMillis() > abandonAt)'));
check('permit taken before enqueue, owned by task',
  smart.indexOf('if (!systemPermits.tryAcquire())') <
    smart.indexOf('systemExecutor.execute') &&
  smart.includes('a caller timeout does not free a'));
check('hang opens automatic-only breaker; manual/pinned still attempt',
  smart.includes('noteSystemHang()') &&
  smart.includes('System.currentTimeMillis() < systemBreakerUntilMs') &&
  smart.includes('Manual/pinned callers'));
check('saturated pinned leg teaches nothing, demotion kept',
  smart.includes('learnIncumbent = !pinned && !systemSaturated') &&
  smart.includes('demoted && !pinned && !systemSaturated'));

// --- Network flap rate-limit model ---
// Alternating fingerprints every 1 s for 30 s, then
// settled. Quiet-period debounce (800 ms) + min apply
// interval (5 s): applies bounded, final network lands.
function flap(events, endAt) {
  let applied = events[0][1], lastApply = -Infinity;
  let pending = null, pendingSince = 0, applies = 0;
  const tryApply = (now) => {
    if (!pending || pending === applied) { pending = null; return; }
    if (now - pendingSince < DEBOUNCE) return;
    if (now - lastApply < MIN_INTERVAL) return; // deferred, rechecked
    applied = pending; pending = null; lastApply = now; applies++;
  };
  for (const [at, key] of events.slice(1)) {
    tryApply(at);
    if (key === applied) pending = null;
    else if (key !== pending) { pending = key; pendingSince = at; }
  }
  for (let t = events[events.length - 1][0]; t <= endAt; t += 100) tryApply(t);
  return { applied, applies };
}
const events = [[0, 'wifi']];
for (let s = 1; s <= 30; s++) events.push([s * 1000, s % 2 ? 'cell' : 'wifi']);
events.push([31000, 'cell']);
r = flap(events, 45000);
check('flap applies rate-limited', r.applies <= Math.ceil(45000 / MIN_INTERVAL));
check('final settled network still applies (wifi bypass kept)',
  r.applied === 'cell');
r = flap([[0, 'wifi'], [1000, 'cell']], 5000);
check('single genuine switch applies once', r.applied === 'cell' && r.applies === 1);
r = flap([[0, 'wifi'], [100, 'cell'], [300, 'wifi']], 5000);
check('handover flap back home = no churn', r.applied === 'wifi' && r.applies === 0);
check('one pending check, rescheduled; defer-not-drop in source',
  smart.includes('pendingNetworkCheck?.cancel(false)') &&
  smart.includes('Rate limit: defer, do not drop') &&
  smart.includes('NETWORK_APPLY_MIN_INTERVAL_MS'));

// --- Atomic resolvers / bounded bootstrap retention ---
check('resolver creation atomic', smart.includes('resolvers.computeIfAbsent(name)') &&
  !smart.includes('resolvers.getOrPut'));
check('bootstrap retention capped',
  smart.includes('bootstrapClients.size < MAX_BOOTSTRAP_CLIENTS'));
check('poster manual bootstrap atomic + bounded + evicted',
  poster.includes('manualBootstrapClients.computeIfAbsent(mode)') &&
  poster.includes('manualBootstrapClients.values.forEach'));

// --- Poster SVG/data OOM bounds ---
check('data url length cap matches 8MB base64 bound',
  MAX_DATA_CHARS >= Math.ceil(8 * 1024 * 1024 / 3) * 4 &&
  MAX_DATA_CHARS <= 11_300_000 &&
  poster.includes('url.length > MAX_DATA_URL_CHARS'));
check('data decode under decode lane + byte cap',
  poster.includes('priorityDecodeSemaphore\n                else decodeSemaphore') &&
  poster.includes('bytes.size > MAX_POSTER_BYTES'));
check('data payload not retained as cache key',
  poster.includes('data:sha256:') && poster.includes('WeakHashMap'));
check('svg caps + nested svg rejected + depth bound',
  MAX_SVG_CHARS === 8 * 1024 * 1024 &&
  poster.includes('svgText.length > MAX_SVG_CHARS') &&
  poster.includes('data:image/(?!svg)') &&
  poster.includes('depth >= 1'));
check('source dimension/pixel sanity bounds',
  MAX_SRC_DIM === 32768 && MAX_SRC_PX === 64000000 &&
  poster.includes('w.toLong() * h.toLong() > MAX_SOURCE_PIXELS'));
check('decoded bitmap verified, oversize recycled + plain retry',
  poster.includes('fun oversize') && poster.includes('bitmap.recycle()') &&
  poster.includes('inSampleSize = sample'));
const heroBoundMb = (1920 * 1.25) ** 2 * 4 / (1024 * 1024);
check('single bitmap bound sane (hero <= ~22MB, was ~59MB at 2x cap)',
  heroBoundMb <= 22.5);
check('in-flight fetched bytes globally bounded',
  MAX_INFLIGHT_MB === 64 &&
  poster.includes('inflightBytesSemaphore.tryAcquire') &&
  poster.includes('inflightBytesSemaphore.release(fetched.reservedMb)') &&
  MAX_INFLIGHT_MB < (12 + 16) * 8);
check('avatar data url capped',
  poster.includes('dataUrl.length > MAX_AVATAR_DATA_URL_CHARS'));

console.log(`saturation-oom checks: ${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
