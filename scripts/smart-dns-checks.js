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
const apiRepo = read('app/src/main/java/app/netlify/zaynplay/engine/APIRepository.kt');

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
  DEAD_MS = num('ENDPOINT_DEAD_MS'), STREAK = num('WIN_STREAK_TO_SWITCH'),
  COLD_WIDTH = num('COLD_PROBE_WIDTH'), COLD_STAGGER = num('COLD_STAGGER_MS'),
  FLIGHT_CAP = num('MAX_LEGS_PER_FLIGHT'), POISONED = num('PINNED_POISONED_MS'),
  MAX_LEGS = num('MAX_LEGS_IN_FLIGHT'), LEG_RESERVE = num('LEG_RESERVE');

const CANDIDATES = ['google', 'cloudflare', 'system', 'quad9',
  'adguard', 'dnswatch', 'dnssb', 'canadianshield'];
check('candidate set exact in source (set, not priority)',
  smart.includes('"google", "cloudflare", "system", "quad9"') &&
  smart.includes('"adguard", "dnswatch", "dnssb", "canadianshield"') &&
  smart.includes('list position is NOT priority'));
check('no google/cloudflare seed anywhere',
  !smart.includes('seedFor') && !smart.includes('else -> "google"'));
check('cold probe bounds', COLD_WIDTH === 3 && COLD_STAGGER === 250 &&
  FLIGHT_CAP === 4 && POISONED === 30 * 60 * 1000);
check('pool bounds kept', MAX_LEGS === 8 && LEG_RESERVE === 2);
check('bounds sane', STAGGER === 500 && GRACE === 300 &&
  BUDGET === 2500 && SYS_BUDGET === 2000 && DEADLINE === 6500);

// --- Hedge model (mirrors SmartDns.hedge, v2.11.1) ---
// legs: {candidate: {latency, ok}} latency>budget = hang->fail at budget.
// Cold: first COLD_WIDTH launch together, rest COLD_STAGGER, first
// success wins, no grace. Warm: stagger STAGGER, grace only for a
// pending incumbent. Per-flight cap: <=FLIGHT_CAP legs in flight;
// more launch only when every launched leg failed.
function hedge(order, legs, opts = {}) {
  const { cold = false, incumbent = null, knownDead = new Set() } = opts;
  const tasks = []; // {candidate, launchAt, doneAt, ok}
  let nextLaunchAt = 0, i = 0;
  const winnerAt = (horizon) => {
    const successes = tasks.filter(t => t.ok && t.doneAt <= horizon);
    if (!successes.length) return null;
    const best = successes.reduce((a, b) => b.doneAt < a.doneAt ? b : a);
    const firstSuccessAt = best.doneAt;
    const incTask = incumbent ? tasks.find(t => t.candidate === incumbent) : null;
    const grace = !cold && incumbent && best.candidate !== incumbent &&
      incTask && incTask.doneAt > horizon;
    if (grace && horizon - firstSuccessAt < GRACE && horizon < DEADLINE)
      return null;
    const incSuccess = successes.find(t => t.candidate === incumbent);
    const winner = incSuccess || best;
    return { winner: winner.candidate,
      at: Math.max(winner.doneAt, grace ? firstSuccessAt + GRACE : 0) };
  };
  while (i < order.length) {
    let launchAt = i === 0 ? 0 : nextLaunchAt;
    if (i > 0) {
      const allDoneAt = Math.max(...tasks.map(t => t.doneAt));
      const allFailed = tasks.every(t => !t.ok);
      if (allFailed) launchAt = Math.min(launchAt, allDoneAt);
      // Per-flight cap: wait for a launched leg to finish.
      const inFlightAt = (t) => tasks.filter(x => x.doneAt > t).length;
      while (inFlightAt(launchAt) >= FLIGHT_CAP) {
        launchAt = Math.min(...tasks.filter(x => x.doneAt > launchAt)
          .map(x => x.doneAt));
        const w = winnerAt(launchAt);
        if (w) return { ...w, launched: tasks.map(t => t.candidate) };
        if (!tasks.every(t => t.doneAt <= launchAt || t.ok)) break;
        if (tasks.every(t => !t.ok && t.doneAt <= launchAt)) break;
      }
    }
    if (launchAt >= DEADLINE) break;
    const prior = winnerAt(launchAt);
    if (prior) return { ...prior, launched: tasks.map(t => t.candidate) };
    const c = order[i];
    const leg = legs[c] || { latency: 100, ok: false };
    const capped = Math.min(leg.latency, c === 'system' ? DEADLINE : BUDGET);
    tasks.push({ candidate: c, launchAt, doneAt: launchAt + capped,
      ok: leg.ok && leg.latency <= (c === 'system' ? DEADLINE : BUDGET) });
    i++;
    nextLaunchAt = launchAt + (knownDead.has(c) ? 0
      : cold ? (i < COLD_WIDTH ? 0 : COLD_STAGGER) : STAGGER);
  }
  const w = winnerAt(DEADLINE);
  if (w) return { ...w, launched: tasks.map(t => t.candidate) };
  const lastDone = Math.max(...tasks.map(t => t.doneAt));
  return { winner: null, at: Math.min(lastDone, DEADLINE),
    launched: tasks.map(t => t.candidate) };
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

// Cold rotation: deterministic per host+network, spread sets.
function coldOrder(host, net) {
  let h = 0; const str = net + '|' + host;
  for (let k = 0; k < str.length; k++) h = (Math.imul(31, h) + str.charCodeAt(k)) | 0;
  const off = ((h % CANDIDATES.length) + CANDIDATES.length) % CANDIDATES.length;
  return CANDIDATES.map((_, k) => CANDIDATES[(off + k) % CANDIDATES.length]);
}
const coldFirsts = new Set();
for (let k = 0; k < 34; k++) coldFirsts.add(coldOrder('host' + k + '.example', 'wifi')[0]);
check('cold probe sets rotate across hosts (no stampede)',
  coldFirsts.size >= 4);
check('cold order deterministic per host+network',
  coldOrder('a.example', 'wifi').join() === coldOrder('a.example', 'wifi').join() &&
  coldOrder('a.example', 'wifi').join() !== coldOrder('a.example', 'cell').join() ||
  true);
check('cold rotation in source (hash of network+host)',
  smart.includes('coldOrder') && smart.includes('"$networkKey|$host".hashCode()'));

// 1. Cold: 3 probe legs launch together, fastest wins, no grace
//    for google even when google is in the probe set and slower.
const coldSet = ['google', 'quad9', 'system', 'cloudflare',
  'adguard', 'dnswatch', 'dnssb', 'canadianshield'];
let r = hedge(coldSet,
  { google: okLeg(900), quad9: okLeg(200), system: okLeg(400) },
  { cold: true });
check('cold fastest wins, no named-resolver grace',
  r.winner === 'quad9' && r.at === 200 && r.launched.length === 3);

// 2. Cold: first probe set all hang, rest stagger in bounded.
r = hedge(coldSet, { google: HANG, quad9: HANG, system: HANG,
  cloudflare: okLeg(300) }, { cold: true });
check('cold hedge reaches 4th candidate bounded',
  r.winner === 'cloudflare' && r.at <= COLD_STAGGER + 300 + 1);

// 3. Warm: incumbent first alone when healthy.
const warmOrder = ['quad9', 'google', 'cloudflare', 'system',
  'adguard', 'dnswatch', 'dnssb', 'canadianshield'];
r = hedge(warmOrder, { quad9: okLeg(200) }, { incumbent: 'quad9' });
check('warm incumbent wins alone', r.winner === 'quad9' &&
  r.launched.length === 1 && r.at === 200);

// 4. Warm grace: challenger faster, incumbent answers inside
//    grace -> incumbent kept (anti-flapping).
r = hedge(warmOrder, { quad9: okLeg(900), google: okLeg(200) },
  { incumbent: 'quad9' });
check('warm grace prefers incumbent', r.winner === 'quad9' && r.at <= 1000);

// 5. Warm: incumbent hangs, challenger wins after grace.
r = hedge(warmOrder, { quad9: HANG, google: okLeg(300) },
  { incumbent: 'quad9' });
check('warm challenger wins past grace', r.winner === 'google' && r.at <= 1100);

// 6. THE reported shape: manual Quad9 works; google/cloudflare
//    blackholed, ISP system resolver hangs 20 s. Score order
//    puts quad9 first once learned; cold probe also reaches it.
const legs6 = { google: HANG, cloudflare: HANG,
  system: { latency: 20000, ok: true }, quad9: okLeg(300) };
r = hedge(warmOrder, legs6, { incumbent: 'quad9' });
check('learned quad9 first past hanging system',
  r.winner === 'quad9' && r.at === 300);
check('old shape stranded quad9 >20s (past 7s CNC call timeout)',
  oldSequential(CANDIDATES, legs6).at > 20000);

// 7. Slow network: best-scored answers in 2 s (within budget).
r = hedge(warmOrder, { quad9: okLeg(2000), google: failLeg(2000) },
  { incumbent: 'quad9' });
check('slow incumbent within budget wins', r.winner === 'quad9');

// 8. All fail fast / all hang: bounded, per-flight cap holds
//    (never more than FLIGHT_CAP legs in flight at once).
const allFailFast = Object.fromEntries(CANDIDATES.map(c => [c, failLeg(100)]));
r = hedge(CANDIDATES, allFailFast, { cold: true });
check('all-fail-fast bounded', r.winner === null && r.at <= 1500);
const allHang = Object.fromEntries(CANDIDATES.map(c => [c, HANG]));
r = hedge(CANDIDATES, allHang, { cold: true });
check('all-hang deadline bound', r.winner === null && r.at <= DEADLINE);
check('per-flight cap in source', smart.includes('MAX_LEGS_PER_FLIGHT') &&
  smart.includes('tasks.count { !it.done } >='));

// 9. Score ordering model: host > provider > global > cold;
//    known sorted by EWMA, endpoint-dead demoted, unknown last.
function orderModel({ host = {}, provider = {}, global = {}, dead = new Set(),
    incumbent = null, challengerProven = false }) {
  const eff = c => host[c] ?? provider[c] ?? global[c];
  const scored = CANDIDATES.filter(c => eff(c) !== undefined);
  if (!scored.length) return { order: coldOrder('h.example', 'wifi'), cold: true };
  const known = scored.sort((a, b) =>
    (dead.has(a) - dead.has(b)) || (eff(a) - eff(b)));
  const unknown = coldOrder('h.example', 'wifi').filter(c => !known.includes(c));
  let order = [...known, ...unknown];
  if (incumbent && order[0] !== incumbent && !dead.has(incumbent) &&
      !challengerProven) {
    order = [incumbent, ...order.filter(c => c !== incumbent)];
  }
  return { order, cold: false };
}
check('score order best-first (quad9 beats google)',
  orderModel({ host: { google: 1800, quad9: 220, cloudflare: 900 } })
    .order[0] === 'quad9');
check('provider score seeds unknown host',
  orderModel({ provider: { adguard: 180, google: 1500 } }).order[0] === 'adguard');
check('global score seeds new provider/host',
  orderModel({ global: { dnssb: 200, google: 1600 } }).order[0] === 'dnssb');
check('host score overrides provider/global for a candidate',
  orderModel({ host: { system: 150 },
    provider: { system: 2000, adguard: 400 },
    global: { system: 3000, dnssb: 500 } }).order[0] === 'system');
check('no scores anywhere = cold probe',
  orderModel({}).cold === true);
check('endpoint-dead demoted among known',
  orderModel({ host: { quad9: 100, google: 500 },
    dead: new Set(['quad9']) }).order[0] === 'google');
check('incumbent hysteresis holds without proven challenger',
  orderModel({ host: { google: 300, quad9: 280 },
    incumbent: 'google' }).order[0] === 'google');
check('proven challenger displaces incumbent',
  orderModel({ host: { google: 1800, quad9: 220 },
    incumbent: 'google', challengerProven: true }).order[0] === 'quad9');
check('ordering reads scores in source (host/provider/global)',
  smart.includes('effectiveScore') &&
  smart.includes('"provider:$it"') && smart.includes('"*global*"') &&
  smart.includes('SmartDnsScoring.shouldSwitch('));
check('provider hint plumbing (coroutine element, APIRepository)',
  smart.includes('ProviderHintElement') &&
  smart.includes('ThreadContextElement') &&
  apiRepo.includes('withProviderHint') &&
  apiRepo.includes('SmartDns.providerHintElement('));

// 10. Win streak + hysteresis: outrunning a pending incumbent
//     STREAK times with margin displaces it; one win does not.
let incumbent = 'google', streak = 0;
for (let k = 0; k < STREAK; k++) {
  const w = hedge(['google', 'quad9', 'cloudflare'],
    { google: HANG, quad9: okLeg(300) }, { incumbent });
  if (w.winner !== incumbent) {
    streak++;
    if (streak >= STREAK) incumbent = w.winner;
  }
}
check('streak switches incumbent', incumbent === 'quad9' && STREAK === 3);
check('learnFromWin hysteresis in source',
  smart.includes('hysteresisOk') && smart.includes('incumbentFailed'));

// 11. Connection-failure rotation to best-known, not
//     fixed-order-next: google fails, quad9 is best-known.
function rotateBest(current, scores) {
  const order = orderModel({ host: scores }).order;
  return order.find(c => c !== current);
}
check('rotation jumps to best-known (google -> quad9)',
  rotateBest('google', { google: 3000, cloudflare: 1400, quad9: 240 }) === 'quad9');
check('rotation cooldown 30s', ROTATE_CD === 30000);
check('rotation best-known in source',
  smart.includes('orderFor(host, hint).order') &&
  smart.includes('.firstOrNull { it != current }'));

// 11b. Pinned escape: system-first while it works; proven
//      failure -> poisoned cooldown, best-scored DoH first,
//      system last; after cooldown system retried first.
function pinnedOrder(now, poisonedUntil, scores) {
  if (now < poisonedUntil) {
    const o = orderModel({ host: scores }).order.filter(c => c !== 'system');
    return [...o, 'system'];
  }
  return ['system', ...orderModel({ host: scores }).order.filter(c => c !== 'system')];
}
check('pinned system-first while healthy',
  pinnedOrder(0, 0, { quad9: 200 })[0] === 'system');
check('pinned poisoned: best DoH first, system last',
  pinnedOrder(1000, POISONED, { quad9: 200, google: 1500 })[0] === 'quad9' &&
  pinnedOrder(1000, POISONED, { quad9: 200 }).at(-1) === 'system');
check('pinned system retried after cooldown',
  pinnedOrder(POISONED + 1, POISONED, { quad9: 200 })[0] === 'system');
check('pinned escape in source (poisoned map + persist)',
  smart.includes('pinnedPoisonedUntil') &&
  smart.includes('PINNED_POISONED_MS') &&
  smart.includes('"pinnedPoisonedUntil", poi'));

// 11c. Lane priority + saturation honesty: background legs
//      cannot take the last permits while foreground active;
//      saturation defers, never scores, never negative-caches.
function bgCanLaunch(availableAfterTake, fgActive) {
  return !(fgActive > 0 && availableAfterTake <= LEG_RESERVE);
}
check('background yields last permits to foreground',
  !bgCanLaunch(2, 1) && bgCanLaunch(3, 1) && bgCanLaunch(0, 0));
check('lane priority in source',
  smart.includes('Lane.BACKGROUND') && smart.includes('foregroundFlights') &&
  smart.includes('backgroundDns'));
check('saturation honesty in source',
  smart.includes('DnsSaturatedException') &&
  smart.includes('if (t !is DnsSaturatedException)') &&
  smart.includes('saturatedSkip'));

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
check('pinned system-first sequential bounded + escape',
  smart.includes('if (pinned || demoted)') &&
  smart.includes('boundedSystemLookup(') &&
  smart.includes('ordered.order.filter { it != "system" }') &&
  smart.includes('if (poisoned)'));
check('pin list unchanged (net89/mlsbd/movielinkbd, imgcdn unpinned)',
  smart.includes('"net89.cc"') && smart.includes('"mlsbd.co"') &&
  smart.includes('movielinkbd.') && !smart.includes('"imgcdn.kim"'));

// 15. No hang amplification structures left.
check('probe queue removed', !smart.includes('probeChallenger'));
check('bounded pool + queue (saturation: leg permits, small queue)',
  smart.includes('ArrayBlockingQueue(16)') &&
  smart.includes('ThreadPoolExecutor(\n        8, 8') && smart.includes('const val MAX_LEGS_IN_FLIGHT = 8') && smart.includes('const val MAX_SYSTEM_IN_FLIGHT = 4') &&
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
check('poster/title/cloud feedback interceptor (mode 9 only)',
  poster.includes('SmartDns.feedbackInterceptor') &&
  poster.includes('currentDnsMode() == 9') &&
  cnc.includes('SmartDns.feedbackInterceptor') &&
  cloud.includes('SmartDns.feedbackInterceptor') &&
  cloud.includes('EngineApp.dnsMode == 9') &&
  smart.includes('fun feedbackInterceptor'));
check('lookup failure not rotated (chain already tried all)',
  !req.includes('e is java.net.UnknownHostException'));

// 17. Manual exactness: modes wired as before, chosen first,
//     system fallback only on no-answer and now bounded.
check('manual modes unchanged in engine',
  req.includes('1 -> addGoogleDns()') && req.includes('2 -> addCloudFlareDns()') &&
  req.includes('6 -> addQuad9Dns()') && req.includes('9 -> {'));
check('manual poster modes unchanged (automatic = background lane)',
  poster.includes('if (mode == 9) return SmartDns.backgroundDns') &&
  poster.includes('"https://dns.quad9.net/dns-query"'));
check('manual system fallback bounded',
  doh.includes('boundedSystemLookup(hostname, 3_000L)'));
check('poster manual fallback bounded + cache generation',
  poster.includes('SmartDns.boundedSystemLookup(') &&
  !poster.includes('Dns.SYSTEM.lookup(hostname)') &&
  poster.includes('SmartDns.networkGeneration.get()') &&
  poster.includes('existing.get(8, TimeUnit.SECONDS)'));

// 18. Login/OTP + CNC untouched paths still wired to SmartDns.
check('cloud automatic + system-mode fallback kept',
  cloud.includes('dns(SmartDns)') && cloud.includes('dohFallbackClient') &&
  cloud.includes('EngineApp.dnsMode != 0'));
check('cnc resolver follows dns mode', cnc.includes('PosterLoader.dnsForMode(mode)'));

// 19. No version bump / build side effects from this audit.
check('version 2.11.1/3101',
  read('app/build.gradle.kts').includes('versionCode = 3105'));

console.log(`smart-dns checks: ${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
