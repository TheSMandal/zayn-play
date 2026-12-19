#!/usr/bin/env node
// v2.9.1 safe speed subset checks: executable simulations of
// the changed logic (drain lane accounting, resolver legs +
// single-flight, search token set, feed launch order,
// rankLinks TTFB gate) + static source assertions that the
// wiring is where the audit said. No compile / phone claim —
// those stay BLOCKED in the report.
const fs = require('fs');
const path = require('path');
const root = path.join(__dirname, '..');
const read = (p) => fs.readFileSync(path.join(root, p), 'utf8');
let pass = 0, fail = 0;
const check = (name, ok) => {
  if (ok) pass++; else { fail++; console.log('FAIL', name); }
};
const te = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/TitleEnrichment.kt');
const cnc = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/CncTitleResolver.kt');
const hvm = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeViewModel.kt');
const bvm = read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/BrowseViewModel.kt');
const ze = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const req = read('app/src/main/java/com/lagradost/cloudstream3/network/RequestsHelper.kt');
const poster = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/PosterImage.kt');

// ---------- 1. Drain lane accounting simulation ----------
// Faithful port of the pick loop: pending in queue order,
// priority first (stable), first card whose lane has a slot.
// Cheap lane = global cap 8, non-cheap = cap 4. Old shape:
// one shared cap 4 for everything.
function simulateDrain(cards, laneCaps) {
  // cards: {id, cheap, priority, dur}
  const pending = cards.slice();
  let active = []; // {card, finish}
  let t = 0;
  const launchedAt = {};
  let maxCheap = 0, maxNonCheap = 0;
  while (pending.length || active.length) {
    // launch while possible
    for (;;) {
      const activeCheap = active.filter((a) => a.card.cheap).length;
      const activeNonCheap = active.length - activeCheap;
      const ordered = pending.slice()
        .sort((a, b) => (a.priority ? 0 : 1) - (b.priority ? 0 : 1));
      let pick = null;
      for (const cand of ordered) {
        if (laneCaps.shared != null) {
          if (active.length < laneCaps.shared) { pick = cand; break; }
        } else if (cand.cheap) {
          if (activeCheap < laneCaps.cheap) { pick = cand; break; }
        } else if (activeNonCheap < laneCaps.nonCheap) { pick = cand; break; }
      }
      if (!pick) break;
      pending.splice(pending.indexOf(pick), 1);
      launchedAt[pick.id] = t;
      active.push({ card: pick, finish: t + pick.dur });
      const ac = active.filter((a) => a.card.cheap).length;
      maxCheap = Math.max(maxCheap, ac);
      maxNonCheap = Math.max(maxNonCheap, active.length - ac);
    }
    if (!active.length) break;
    t = Math.min(...active.map((a) => a.finish));
    active = active.filter((a) => a.finish > t);
  }
  return { launchedAt, makespan: t, maxCheap, maxNonCheap };
}
{
  // 40 cheap CNC cards (0.5s probes) behind 8 slow non-cheap
  // full loads (5s) queued first.
  const cards = [];
  for (let i = 0; i < 8; i++) cards.push({ id: 'slow' + i, cheap: false, priority: false, dur: 5 });
  for (let i = 0; i < 40; i++) cards.push({ id: 'cheap' + i, cheap: true, priority: false, dur: 0.5 });
  const oldR = simulateDrain(cards, { shared: 4 });
  const newR = simulateDrain(cards, { cheap: 8, nonCheap: 4 });
  check('drain: cheap concurrency reaches 8', newR.maxCheap === 8);
  check('drain: non-cheap still capped 4', newR.maxNonCheap === 4);
  check('drain: cheap not blocked by full non-cheap lane',
    newR.launchedAt.cheap0 === 0 && oldR.launchedAt.cheap0 >= 5);
  check('drain: all cheap launched far sooner',
    newR.launchedAt.cheap39 < oldR.launchedAt.cheap39);
  check('drain: makespan improves', newR.makespan < oldR.makespan);
  // Priority cheap card jumps queue in both shapes.
  const pcards = cards.concat([{ id: 'vis', cheap: true, priority: true, dur: 0.5 }]);
  const pr = simulateDrain(pcards, { cheap: 8, nonCheap: 4 });
  check('drain: visible cheap launches first', pr.launchedAt.vis === 0);
}
check('drain static: CHEAP_CONCURRENCY 8', te.includes('private const val CHEAP_CONCURRENCY = 8'));
check('drain static: global cheap slot CAS', te.includes('tryAcquireCheapSlot') &&
  te.includes('cheapActive.compareAndSet'));
check('drain static: slot released on any completion',
  te.includes('job.invokeOnCompletion { releaseCheapSlot() }'));
check('drain static: cheap semaphore width unchanged 10',
  te.includes('cheapTitleSemaphore = Semaphore(10)'));
check('drain static: shared semaphore unchanged 4',
  te.includes('private const val CONCURRENCY = 4'));
check('attempt static: cheap branch before feed lane', (() => {
  const cheapAt = te.indexOf('cheap -> cheapTitleSemaphore.withPermit');
  const feedAt = te.indexOf('isForegroundFeedActive() && isPriority ->');
  return cheapAt >= 0 && feedAt > cheapAt;
})());
check('attempt static: details/play/search still park cheap',
  te.includes('val searchPark = isForegroundSearchActive()') &&
  te.includes('!playbackActive && !feedPark'));

// ---------- 2. Resolver legs + single-flight ----------
// Port of legs(): app first, system unless mode 0, smart
// unless mode 9.
function legsFor(mode) {
  const out = ['app'];
  if (mode !== 0) out.push('system');
  if (mode !== 9) out.push('smart');
  return out;
}
check('legs: automatic(9) no duplicate smart',
  JSON.stringify(legsFor(9)) === '["app","system"]');
check('legs: system(0) no duplicate system',
  JSON.stringify(legsFor(0)) === '["app","smart"]');
check('legs: manual DoH keeps 3 distinct legs',
  JSON.stringify(legsFor(2)) === '["app","system","smart"]');
check('resolver static: system/smart clients cached lazy',
  cnc.includes('private val systemClient: OkHttpClient by lazy') &&
  cnc.includes('private val smartClient: OkHttpClient by lazy'));
check('resolver static: no per-call clientFor in legs',
  !cnc.includes('"system" to clientFor(Dns.SYSTEM)') &&
  !cnc.includes('"smart" to clientFor(SmartDns)'));
check('resolver static: app client build synchronized',
  cnc.includes('synchronized(this) {') && cnc.includes('cachedClient?.let'));
check('resolver static: single-flight putIfAbsent per ott|id',
  cnc.includes('flights.putIfAbsent(key, flight)') &&
  cnc.includes('val key = "$ott|$id"'));
check('resolver static: flight own scope + timeout + negative',
  cnc.includes('CoroutineScope(SupervisorJob() + Dispatchers.IO)') &&
  cnc.includes('withTimeoutOrNull(FLIGHT_TIMEOUT_MS)') &&
  cnc.includes('negativeUntil[key] ='));

// Single-flight simulation: concurrent same-key callers share
// one fetch; a caller giving up (timeout/cancel) does not
// kill the flight; failure still records the negative rest.
async function singleFlightSim() {
  const flights = new Map();
  const cache = new Map();
  const negative = new Map();
  let fetches = 0;
  function titleFor(key, fetchImpl) {
    if (cache.has(key)) return Promise.resolve(cache.get(key));
    if ((negative.get(key) || 0) > Date.now()) return Promise.resolve('');
    let flight = flights.get(key);
    if (flight) return flight;
    flight = (async () => {
      fetches++;
      const title = await fetchImpl();
      if (title) { cache.set(key, title); negative.delete(key); }
      else negative.set(key, Date.now() + 20000);
      flights.delete(key);
      return title;
    })();
    flights.set(key, flight);
    return flight;
  }
  const slow = () => new Promise((r) => setTimeout(() => r('Real Title'), 30));
  const rs = await Promise.all([
    titleFor('nf|1', slow), titleFor('nf|1', slow),
    titleFor('nf|1', slow), titleFor('pv|1', slow),
  ]);
  check('flight: same ott|id one fetch, other ott separate',
    fetches === 2 && rs.every((r) => r === 'Real Title'));
  check('flight: success cached', cache.get('nf|1') === 'Real Title');
  // Caller timeout: flight continues, negative recorded.
  const failSlow = () => new Promise((r) => setTimeout(() => r(''), 30));
  const impatient = Promise.race([
    titleFor('hs|9', failSlow),
    new Promise((r) => setTimeout(() => r('gave-up'), 5)),
  ]);
  check('flight: caller may give up', (await impatient) === 'gave-up');
  await new Promise((r) => setTimeout(r, 60));
  check('flight: negative recorded despite caller timeout',
    (negative.get('hs|9') || 0) > Date.now());
  const before = fetches;
  check('flight: negative rests, no re-probe',
    (await titleFor('hs|9', failSlow)) === '' && fetches === before);
}

// ---------- 3. Search foreground token ----------
function searchTokenSim() {
  const tokens = new Set();
  let seq = 0;
  const begin = () => { const t = ++seq; tokens.add(t); return t; };
  const end = (t) => tokens.delete(t);
  const active = () => tokens.size > 0;
  const a = begin();               // bottom search starts
  const b = begin();               // superseding query starts
  end(a);                          // stale run finally clears
  const stillActive = active();    // newer gate must hold
  end(b);                          // newer run ends
  return stillActive && !active();
}
check('search token: owner-safe supersede clear', searchTokenSim());
check('search static: token set begin/end',
  te.includes('fun beginForegroundSearch(): Long') &&
  te.includes('fun endForegroundSearch(token: Long)') &&
  te.includes('foregroundSearchTokens.remove(token)'));
check('search static: begin cancels background + in-flight',
  /beginForegroundSearch[\s\S]{0,300}backgroundJobs\.forEach \{ it\.cancel\(\) \}[\s\S]{0,120}cancelInFlightEnrichment\(\)/.test(te));
check('search static: isForegroundBusy includes search',
  te.includes('playbackActive || isForegroundSearchActive()'));
check('search static: bottom+provider wrapped',
  bvm.includes('withSearchForeground { runSearchInner(query, true) }') &&
  bvm.includes('withSearchForeground { runSearchInner(query, false) }'));
check('search static: global filter wrapped',
  /withSearchForeground \{\s*runGlobalFilterSearchInner/.test(bvm));
check('search static: finally clears own token',
  bvm.includes('TitleEnricher.endForegroundSearch(token)'));
check('search static: search semaphore width unchanged 8',
  bvm.includes('private val searchSemaphore = Semaphore(8)'));

// ---------- 4. Feed launch order ----------
// Port of FeedLaunchOrder.heroScore + launchOrder.
const TRENDING = ['trending', 'popular', 'most watched', 'top 10', 'top10', 'hot now', 'featured'];
const LATEST = ['latest', 'new release', 'recently added', 'recent', 'just added',
  'new movies', 'new series', 'new episodes', 'newly added', 'fresh', 'updated'];
function heroScore(name) {
  const n = ' ' + name.replace(/([a-z])([A-Z])/g, '$1 $2').toLowerCase()
    .replace(/[^a-z0-9]+/g, ' ').replace(/([a-z])([0-9])/g, '$1 $2').trim() + ' ';
  let s = 0;
  if (TRENDING.some((x) => n.includes(' ' + x + ' ') || n.includes(' ' + x))) s += 2;
  if (LATEST.some((x) => n.includes(' ' + x + ' ') || n.includes(' ' + x))) s += 2;
  if (s === 0 && n.includes(' new ')) s += 1;
  return s;
}
function launchOrder(names, from, count) {
  const all = [];
  for (let i = from; i < count; i++) all.push(i);
  const hero = all.filter((i) => heroScore(names[i] || '') > 0)
    .sort((a, b) => heroScore(names[b] || '') - heroScore(names[a] || '') || a - b);
  const lead = [...new Set(hero.concat(all.slice(0, 3)))];
  const leadSet = new Set(lead);
  return lead.concat(all.filter((i) => !leadSet.has(i)));
}
{
  const names = {};
  for (let i = 0; i < 14; i++) names[i] = 'Genre ' + i;
  names[12] = 'Trending Now';
  names[13] = 'Latest Movies';
  const order = launchOrder(names, 0, 14);
  check('feed: hero rails launch before gate fills',
    order.indexOf(12) < 10 && order.indexOf(13) < 10 &&
    order[0] === 12 && order[1] === 13);
  check('feed: first rails in lead group',
    [0, 1, 2].every((i) => order.indexOf(i) < 5));
  check('feed: launch order is a full permutation',
    order.length === 14 && new Set(order).size === 14);
  check('feed: display order (byIndex) unchanged',
    JSON.stringify(order.slice().sort((a, b) => a - b)) ===
    JSON.stringify([...Array(14).keys()]));
  const ownSolver = launchOrder(names, 1, 14);
  check('feed: own-solver fan-out excludes section 0',
    !ownSolver.includes(0) && ownSolver.length === 13);
  const noHero = launchOrder({ 0: 'A', 1: 'B', 2: 'C', 3: 'D' }, 0, 4);
  check('feed: no hero names = index order',
    JSON.stringify(noHero) === '[0,1,2,3]');
}
check('feed static: Home launch order wired',
  hvm.includes('FeedLaunchOrder.launchOrder(') &&
  hvm.includes('FeedLaunchOrder.namesByIndex(listData)'));
check('feed static: Browse launch order wired',
  bvm.includes('FeedLaunchOrder.launchOrder('));
check('feed static: sequential loops untouched index order',
  hvm.includes('for (i in 0 until sectionCount)') &&
  bvm.includes('for (i in 0 until sectionCount)'));
check('feed static: own-solver section 0 alone kept',
  hvm.includes('provider.name in ownSolverNames') &&
  hvm.includes('fanOutFrom = 1'));
check('feed static: hero score single shared definition',
  te.includes('object FeedLaunchOrder') &&
  hvm.includes('FeedLaunchOrder.heroScore(name)') &&
  !hvm.includes('TRENDING_SIGNALS'));
check('feed static: section gate width unchanged 10',
  te.includes('val semaphore = Semaphore(10)'));

// ---------- 5. rankLinks TTFB gate ----------
// Old: duplicate check over ALL links. New: top 5 only.
// Final ranked order must be identical either way; the HEAD
// burst is skipped when duplicates sit only below top 5.
function rankSim(links, speedMode, checkTopOnly) {
  // links: {score, ttfb} ttfb = measured value if probed
  const topIdx = links.map((l, i) => i)
    .sort((a, b) => links[b].score - links[a].score).slice(0, 5);
  const tier = (s) => (s >= 10000 ? 2 : s >= 5000 ? 1 : 0);
  const pool = checkTopOnly ? topIdx.map((i) => links[i]) : links;
  const keys = pool.map((l) => (speedMode ? tier(l.score) : l.score));
  const needs = keys.length !== new Set(keys).size;
  const measured = new Set(needs && topIdx.length > 1 ? topIdx : []);
  const ranked = links.map((l, i) => ({
    i, score: l.score, ttfb: measured.has(i) ? l.ttfb : null,
  })).sort((a, b) => {
    if (speedMode) {
      const d = tier(b.score) - tier(a.score);
      if (d) return d;
      const td = (a.ttfb ?? Infinity) - (b.ttfb ?? Infinity);
      if (td) return td;
      return b.score - a.score;
    }
    if (b.score !== a.score) return b.score - a.score;
    return (a.ttfb ?? Infinity) - (b.ttfb ?? Infinity);
  }).map((r) => r.i);
  return { ranked, burst: measured.size > 0 };
}
{
  // Deterministic pseudo-random sweep, both modes.
  let seed = 1234567;
  const rnd = () => (seed = (seed * 1103515245 + 12345) % 2147483648) / 2147483648;
  let identical = true, burstsSaved = 0, cases = 0;
  for (let c = 0; c < 4000; c++) {
    const n = 1 + Math.floor(rnd() * 20);
    const links = [];
    for (let i = 0; i < n; i++) {
      const tierBase = [0, 5000, 10000][Math.floor(rnd() * 3)];
      links.push({
        score: tierBase + [0, 50, 75, 100][Math.floor(rnd() * 4)],
        ttfb: Math.floor(rnd() * 200),
      });
    }
    for (const speed of [false, true]) {
      cases++;
      const oldR = rankSim(links, speed, false);
      const newR = rankSim(links, speed, true);
      if (JSON.stringify(oldR.ranked) !== JSON.stringify(newR.ranked)) identical = false;
      if (oldR.burst && !newR.burst) burstsSaved++;
      if (newR.burst && !oldR.burst) identical = false;
    }
  }
  check('rankLinks: order identical old vs top5 check (' + cases + ' cases)', identical);
  check('rankLinks: HEAD bursts actually saved', burstsSaved > 0);
  // Duplicates only below top 5: burst skipped, order same.
  const links = [500, 400, 300, 200, 100, 50, 50, 50]
    .map((score) => ({ score, ttfb: 10 }));
  check('rankLinks: below-top5 duplicates skip burst',
    rankSim(links, false, false).burst === true &&
    rankSim(links, false, true).burst === false);
}
check('rankLinks static: duplicate check on topScored only',
  ze.includes('val topScored = scored.sortedByDescending') &&
  ze.includes('topScored.map { it.second.first }') &&
  !ze.includes('scored.map { it.second.first }.let'));

// ---------- 6. Connection pool ----------
check('pool static: base client 16 idle / 5 min',
  req.includes('okhttp3.ConnectionPool(16, 5, java.util.concurrent.TimeUnit.MINUTES)'));
check('pool static: per-host cap unchanged 5',
  req.includes('maxRequestsPerHost = 5'));
check('pool static: poster pool unchanged 24',
  poster.includes('ConnectionPool(24, 5, TimeUnit.MINUTES)'));

singleFlightSim().then(() => {
  console.log('speed checks: ' + pass + ' PASS / ' + fail + ' FAIL');
  process.exit(fail ? 1 : 0);
});
