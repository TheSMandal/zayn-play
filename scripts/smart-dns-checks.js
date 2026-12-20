#!/usr/bin/env node
// Smart DNS Automatic audit: discrete-event model of the
// hedged fallback in SmartDns.kt + source checks. Constants
// are parsed from the Kotlin file so model and code cannot
// drift apart silently.
const fs = require('fs'), path = require('path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const smart = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/SmartDns.kt');
const poster = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/PosterImage.kt');
const req = read('app/src/main/java/com/lagradost/cloudstream3/network/RequestsHelper.kt');
const doh = read('app/src/main/java/com/lagradost/cloudstream3/network/DohProviders.kt');
const cloud = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynCloud.kt');
const cnc = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/CncTitleResolver.kt');

let pass = 0, fail = 0;
const check = (n, ok) => { ok ? pass++ : (fail++, console.log('FAIL', n)); };
const num = (name) => {
  const m = smart.match(new RegExp('const val ' + name + ' = ([0-9_ *]+)L?\\n'));
  if (!m) throw new Error('missing const ' + name);
  return Function('return ' + m[1].replace(/_/g, ''))();
};
const STAGGER = num('STAGGER_MS'), GRACE = num('GRACE_MS'),
  BUDGET = num('CANDIDATE_BUDGET_MS'), SYS_BUDGET = num('SYSTEM_BUDGET_MS'),
  DEADLINE = num('DEADLINE_MS'), ANSWER_TTL = num('ANSWER_TTL_MS'),
  NEG_TTL = num('NEGATIVE_TTL_MS'), ROTATE_CD = num('ROTATE_COOLDOWN_MS'),
  DEMOTE_TTL = num('DEMOTE_TTL_MS'), INC_TTL = num('INCUMBENT_TTL_MS'),
  DEAD_MS = num('ENDPOINT_DEAD_MS'), STREAK = num('WIN_STREAK_TO_SWITCH');

const CANDIDATES = ['google', 'cloudflare', 'system', 'quad9',
  'adguard', 'dnswatch', 'dnssb', 'canadianshield'];
check('owner order exact in source',
  smart.includes('"google", "cloudflare", "system", "quad9"') &&
  smart.includes('"adguard", "dnswatch", "dnssb", "canadianshield"'));
check('bounds sane', STAGGER === 500 && GRACE === 300 &&
  BUDGET === 2500 && SYS_BUDGET === 2000 && DEADLINE === 6500);

// --- Hedge model (mirrors SmartDns.hedge) ---
// legs: {candidate: {latency, ok}} latency>budget = hang->fail at budget.
function hedge(order, legs, knownDead = new Set()) {
  const tasks = []; // {candidate, launchAt, doneAt, ok}
  let nextLaunchAt = 0, firstSuccessAt = null;
  for (let i = 0; i < order.length; i++) {
    const c = order[i];
    let launchAt = i === 0 ? 0 : nextLaunchAt;
    if (i > 0) {
      const allDoneAt = Math.max(...tasks.map(t => t.doneAt));
      launchAt = Math.min(launchAt, allDoneAt); // all failed -> go now
    }
    if (launchAt >= DEADLINE) break;
    // Would a winner already have been declared before this launch?
    const prior = winnerAt(tasks, launchAt);
    if (prior) return { ...prior, launched: tasks.map(t => t.candidate) };
    const leg = legs[c] || { latency: 100, ok: false };
    const capped = Math.min(leg.latency, c === 'system' ? DEADLINE : BUDGET);
    tasks.push({
      candidate: c, launchAt,
      doneAt: launchAt + capped,
      ok: leg.ok && leg.latency <= (c === 'system' ? DEADLINE : BUDGET),
    });
    nextLaunchAt = launchAt + (knownDead.has(c) ? 0 : STAGGER);
  }
  const w = winnerAt(tasks, DEADLINE);
  if (w) return { ...w, launched: tasks.map(t => t.candidate) };
  const lastDone = Math.max(...tasks.map(t => t.doneAt));
  return { winner: null, at: Math.min(lastDone, DEADLINE),
    launched: tasks.map(t => t.candidate) };
}
function winnerAt(tasks, horizon) {
  const successes = tasks.filter(t => t.ok && t.doneAt <= horizon);
  if (!successes.length) return null;
  const firstSuccessAt = Math.min(...successes.map(t => t.doneAt));
  const best = successes[0]; // earliest in order
  const earlier = tasks.slice(0, tasks.indexOf(best));
  const earlierPendingUntil = earlier.length
    ? Math.max(...earlier.map(t => t.doneAt)) : 0;
  // Winner declared when earlier all done, or grace expires,
  // whichever first -- but only if that moment is <= horizon
  // (or horizon is the deadline / no more launches coming).
  const declareAt = Math.min(
    Math.max(best.doneAt, earlierPendingUntil),
    firstSuccessAt + GRACE);
  if (declareAt > horizon && horizon < DEADLINE) return null;
  // An earlier candidate succeeding inside the grace wins instead.
  const graceSuccess = tasks.filter(t => t.ok &&
    t.doneAt <= firstSuccessAt + GRACE && t.doneAt <= horizon);
  const winner = graceSuccess.length ? graceSuccess[0] : best;
  return { winner: winner.candidate, at: Math.max(declareAt, winner.doneAt) };
}
// Old sequential shape: 1.5 s DoH caps, system uncapped.
function oldSequential(order, legs) {
  let t = 0;
  for (const c of order) {
    const leg = legs[c] || { latency: 100, ok: false };
    t += c === 'system' ? leg.latency : Math.min(leg.latency, 1500);
    if (leg.ok && (c === 'system' || leg.latency <= 1500))
      return { winner: c, at: t };
  }
  return { winner: null, at: t };
}
const HANG = { latency: 99999, ok: false };
const okLeg = latency => ({ latency, ok: true });
const failLeg = latency => ({ latency, ok: false });

// 1. Google healthy: only Google launched, Google wins.
let r = hedge(CANDIDATES, { google: okLeg(200) });
check('google healthy wins alone', r.winner === 'google' && r.at === 200 &&
  r.launched.length === 1);

// 2. Google slow-but-working, Cloudflare fast: grace keeps Google.
r = hedge(CANDIDATES, { google: okLeg(900), cloudflare: okLeg(200) });
check('grace preserves google priority', r.winner === 'google' && r.at <= 1000);

// 3. Google blackholed, Cloudflare works: bounded, no 1.5s+ wait.
r = hedge(CANDIDATES, { google: HANG, cloudflare: okLeg(300) });
check('cloudflare hedged in', r.winner === 'cloudflare' && r.at === 1100);

// 4. THE reported shape: manual Quad9 works; Google/CF
//    blackholed, ISP system resolver hangs 20 s.
const legs4 = { google: HANG, cloudflare: HANG,
  system: { latency: 20000, ok: true }, quad9: okLeg(300) };
r = hedge(CANDIDATES, legs4);
const old4 = oldSequential(CANDIDATES, legs4);
check('quad9 reached past hanging system', r.winner === 'quad9' && r.at <= 2100);
check('old shape stranded quad9 >20s (past 7s CNC call timeout)',
  old4.at > 20000);

// 5. Slow network: Google answers in 2 s (manual 3 s budget
//    accepts; old Automatic 1.5 s cap rejected it).
r = hedge(CANDIDATES, { google: okLeg(2000), cloudflare: failLeg(2000) });
check('slow google within budget wins', r.winner === 'google');
check('old 1.5s cap rejected slow google',
  oldSequential(CANDIDATES, { google: okLeg(2000) }).winner !== 'google');

// 6. All fail fast (NXDOMAIN/filtering): accelerated, ~8x100ms.
const allFailFast = Object.fromEntries(CANDIDATES.map(c => [c, failLeg(100)]));
r = hedge(CANDIDATES, allFailFast);
check('all-fail-fast bounded', r.winner === null && r.at <= 900);

// 7. All hang: hard deadline bound.
const allHang = Object.fromEntries(CANDIDATES.map(c => [c, HANG]));
r = hedge(CANDIDATES, allHang);
check('all-hang deadline bound', r.winner === null && r.at <= DEADLINE &&
  r.launched.length === 8);

// 8. Known-dead Google endpoint: Cloudflare launches at once,
//    Google still tried first in order.
r = hedge(CANDIDATES, { google: HANG, cloudflare: okLeg(300) },
  new Set(['google']));
check('known-dead removes stagger only',
  r.winner === 'cloudflare' && r.at <= 600 && r.launched[0] === 'google');

// 9. Learned incumbent first on retry/provider switch.
const order9 = ['quad9', ...CANDIDATES.filter(c => c !== 'quad9')];
r = hedge(order9, { quad9: okLeg(250) });
check('learned incumbent first', r.winner === 'quad9' && r.launched.length === 1);

// 10. Win streak: Cloudflare outrunning pending Google
//     STREAK times displaces incumbent; one win does not.
let incumbent = 'google', streak = 0;
for (let i = 0; i < STREAK; i++) {
  const w = hedge([incumbent, ...CANDIDATES.filter(c => c !== incumbent)],
    { google: HANG, cloudflare: okLeg(300) });
  if (w.winner !== incumbent) {
    streak++;
    if (streak >= STREAK) incumbent = w.winner;
  }
}
check('streak switches incumbent', incumbent === 'cloudflare' && STREAK === 3);

// 11. Connection-failure rotation (answer resolves but IPs
//     unusable): google -> cloudflare -> system -> quad9,
//     cooldown blocks spin, success sticks.
function rotate(current) {
  return CANDIDATES[(CANDIDATES.indexOf(current) + 1) % CANDIDATES.length];
}
let cur = 'google'; const seq = [cur];
for (let i = 0; i < 3; i++) { cur = rotate(cur); seq.push(cur); }
check('rotation walks owner order',
  seq.join('>') === 'google>cloudflare>system>quad9');
check('rotation cooldown 30s', ROTATE_CD === 30000);
check('demoted system rotates to quad9 (not back to google)',
  rotate('system') === 'quad9');

// 12. Single-flight + caches: 35 providers, one host = one
//     walk; second wave inside ANSWER_TTL = zero walks;
//     total failure rests NEG_TTL, then retries fresh.
let walks = 0;
const flight = new Map(), answerAt = new Map(), negativeAt = new Map();
function lookupModel(host, now, succeed) {
  if (answerAt.has(host) && now - answerAt.get(host) < ANSWER_TTL) return 'cache';
  if (negativeAt.has(host) && now - negativeAt.get(host) < NEG_TTL) return 'negative';
  if (flight.has(host)) return 'shared';
  flight.set(host, true); walks++;
  flight.delete(host);
  if (succeed) answerAt.set(host, now); else negativeAt.set(host, now);
  return 'walk';
}
for (let i = 0; i < 35; i++) lookupModel('provider.example', 0, true);
check('35 providers one host one walk', walks === 1);
for (let i = 0; i < 35; i++) lookupModel('provider.example', ANSWER_TTL - 1, true);
check('answer cache serves retry wave', walks === 1);
lookupModel('dead.example', 0, false);
const walksAfterFail = walks;
for (let i = 0; i < 35; i++) lookupModel('dead.example', NEG_TTL - 1, false);
check('negative cache bounds retry storm', walks === walksAfterFail);
lookupModel('dead.example', NEG_TTL + 1, true);
check('failure not poisoned past negative TTL', walks === walksAfterFail + 1);
check('answer TTL 60s / negative 4s', ANSWER_TTL === 60000 && NEG_TTL === 4000);

// 13. No forever-poisoning: incumbent TTL, demotion TTL,
//     endpoint-dead TTL, score decay present in source.
check('incumbent TTL 24h', INC_TTL === 24 * 3600 * 1000 &&
  smart.includes('INCUMBENT_TTL_MS'));
check('demotion TTL 10min', DEMOTE_TTL === 600000);
check('endpoint-dead TTL 60s', DEAD_MS === 60000);
check('score idle decay', smart.includes('DECAY_IDLE_MS') &&
  smart.includes('prev.failures / 2'));
check('old poisoned incumbents reset once',
  smart.includes('priorityVersion", 0) >= 2104'));

// 14. Pinned/demoted: system alone first, bounded; only its
//     failure hedges the rest in owner order.
check('pinned system-first sequential bounded',
  smart.includes('if (pinned || demoted)') &&
  smart.includes('boundedSystemLookup(') &&
  smart.includes('CANDIDATES.filter { it != "system" }'));
check('pin list unchanged (net89/mlsbd/movielinkbd, imgcdn unpinned)',
  smart.includes('"net89.cc"') && smart.includes('"mlsbd.co"') &&
  smart.includes('movielinkbd.') && !smart.includes('"imgcdn.kim"'));

// 15. No hang amplification structures left.
check('probe queue removed', !smart.includes('probeChallenger'));
check('bounded pool + queue (saturation: leg permits, small queue)',
  smart.includes('ArrayBlockingQueue(32)') &&
  smart.includes('ThreadPoolExecutor(\n        24, 24') &&
  smart.includes('legPermits = Semaphore(MAX_LEGS_IN_FLIGHT)') &&
  !smart.includes('ArrayBlockingQueue(160)'));
check('system permit cap (isolated pool, pre-enqueue admission)',
  smart.includes('systemPermits = Semaphore(MAX_SYSTEM_IN_FLIGHT)') &&
  smart.includes('SynchronousQueue()'));
check('single-flight map', smart.includes('inFlight.putIfAbsent'));
check('no clear-all learned state',
  !smart.includes('incumbents.clear()') || smart.indexOf('incumbents.clear()') <
    smart.indexOf('private fun persist') &&
  !smart.includes('scores.clear()\n    }') &&
  smart.includes('sortedBy { it.value.updatedAtMs }'));
check('persist coalesced', smart.includes('persistPending'));

// 16. Feedback wiring: provider client + posters, Automatic
//     only, connect/SSL only, cancellations excluded.
check('provider feedback interceptor',
  req.includes('smartDnsFeedback') &&
  req.includes('SmartDns.noteConnectionFailure(') && req.includes('chain.request().url.host') &&
  req.includes('EngineApp.dnsMode == 9') &&
  req.includes('!chain.call().isCanceled()'));
check('poster feedback wiring',
  poster.includes('SmartDns.noteConnectionFailure(') && poster.includes('request.url.host') &&
  poster.includes('dnsMode == 9 && !flight.cancelled'));
check('lookup failure not rotated (chain already tried all)',
  !req.includes('e is java.net.UnknownHostException'));

// 17. Manual exactness: modes wired as before, chosen first,
//     system fallback only on no-answer and now bounded.
check('manual modes unchanged in engine',
  req.includes('1 -> addGoogleDns()') && req.includes('2 -> addCloudFlareDns()') &&
  req.includes('6 -> addQuad9Dns()') && req.includes('9 -> {'));
check('manual poster modes unchanged',
  poster.includes('if (mode == 9) return SmartDns') &&
  poster.includes('"https://dns.quad9.net/dns-query"'));
check('manual system fallback bounded',
  doh.includes('boundedSystemLookup(hostname, 3_000L)') &&
  poster.includes('boundedSystemLookup(hostname, 3_000L)'));
check('poster waiter bounded', poster.includes('existing.get(10, TimeUnit.SECONDS)'));

// 18. Login/OTP + CNC untouched paths still wired to SmartDns.
check('cloud automatic + system-mode fallback kept',
  cloud.includes('dns(SmartDns)') && cloud.includes('dohFallbackClient') &&
  cloud.includes('EngineApp.dnsMode != 0'));
check('cnc resolver follows dns mode', cnc.includes('PosterLoader.dnsForMode(mode)'));

// 19. No version bump / build side effects from this audit.
check('version 2.10.3-test2/3003',
  read('app/build.gradle.kts').includes('versionCode = 3003'));

console.log(`smart-dns checks: ${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
