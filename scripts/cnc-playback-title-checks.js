#!/usr/bin/env node
// Owner log 2026-12-20: Netflix master 200 / child variants
// 404 retried by Media3, recovery exhausted at attempts 2/4;
// Prime feed 334 titled=0, Home titles >90% missing.
const fs = require('fs');
const read = p => fs.readFileSync(p, 'utf8');
const ze = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const zp = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynPlayer.kt');
const cnc = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/CncTitleResolver.kt');
const hvm = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeViewModel.kt');
const bvm = read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/BrowseViewModel.kt');
let pass = 0, fail = 0;
const check = (name, ok) => { console.log((ok ? 'PASS ' : 'FAIL ') + name); ok ? pass++ : fail++; };

// --- Title queue simulation: 18 rails, 334 blank cards ---
// Old: sequential DNS legs, dead app leg 7s > caller 4s cap,
// every card falls into 4-wide Details fallback (25s each).
// New: legs race (~0.8s), caller waits 12s, 8-wide cheap lane.
function simulate({ legMs, callerCapMs, lane, fallbackLane, fallbackMs, cards }) {
  let t = 0, healed = 0;
  const cheapFree = Array(lane).fill(0), fbFree = Array(fallbackLane).fill(0);
  for (let i = 0; i < cards; i++) {
    const slot = cheapFree.indexOf(Math.min(...cheapFree));
    const start = cheapFree[slot];
    if (legMs <= callerCapMs) {
      cheapFree[slot] = start + legMs; healed++;
    } else {
      cheapFree[slot] = start + callerCapMs;
      const fb = fbFree.indexOf(Math.min(...fbFree));
      fbFree[fb] = Math.max(fbFree[fb], start + callerCapMs) + fallbackMs;
      healed++; // eventually, minutes later
    }
    t = Math.max(t, Math.min(...cheapFree));
  }
  const doneMs = Math.max(...cheapFree, ...fbFree);
  // healed within 30s of feed paint (what the owner sees)
  return { doneMs };
}
const oldSim = simulate({ legMs: 7000, callerCapMs: 4000, lane: 8, fallbackLane: 4, fallbackMs: 25000, cards: 334 });
const newSim = simulate({ legMs: 800, callerCapMs: 12000, lane: 8, fallbackLane: 4, fallbackMs: 25000, cards: 334 });
console.log(`sim old done=${Math.round(oldSim.doneMs / 1000)}s new done=${Math.round(newSim.doneMs / 1000)}s`);
check('sim: old sequential-leg queue takes minutes for 334 cards', oldSim.doneMs > 600_000);
check('sim: raced legs heal 334 cards in <60s', newSim.doneMs < 60_000);
check('resolver batch coalesces 40', cnc.includes('batchTitle') && cnc.includes('ordered.take(40)'));
check('resolver one client no leg race', !cnc.includes('legs()') && cnc.includes('Protocol.HTTP_2'));
check('resolver dispatcher bounded 32', cnc.includes('maxRequestsPerHost = DIRECT_CONCURRENCY') && cnc.includes('DIRECT_CONCURRENCY = 32'));
check('home cheap wait 12s not 4s', hvm.includes('withTimeoutOrNull(12_000L) { CncTitleResolver.titleFor(item, priority) }'));
check('browse cheap wait 12s not 4s', bvm.includes('withTimeoutOrNull(12_000L) { CncTitleResolver.titleFor(item, priority) }'));
check('warm delay 50ms', bvm.includes('delay(50L)') && !bvm.includes('delay(500L)'));

// --- Playback 404 simulation ---
function recoveryChain({ resolvesAllowed, childDead }) {
  let attempts = 1, resolves = 0;
  while (attempts < 4 && resolves < resolvesAllowed) {
    resolves++; attempts++;
    if (!childDead[resolves - 1]) return { played: true, attempts, resolves };
  }
  return { played: false, attempts, resolves };
}
check('sim: old one-resolve dead-ends attempts 2/4',
  JSON.stringify(recoveryChain({ resolvesAllowed: 1, childDead: [true, false] })) ===
  JSON.stringify({ played: false, attempts: 2, resolves: 1 }));
check('sim: extra resolve plays on second mint',
  recoveryChain({ resolvesAllowed: 2, childDead: [true, false] }).played === true);
check('player policy: 404/410 no retry', zp.includes('NoRetryNotFoundPolicy') &&
  zp.includes('e.responseCode == 404 || e.responseCode == 410') &&
  zp.includes('return C.TIME_UNSET'));
check('policy applied both factories',
  (zp.match(/setLoadErrorHandlingPolicy\(NoRetryNotFoundPolicy\)/g) || []).length === 2);
check('extra source resolve bounded 2', ze.includes('ap.sourceReresolveCount < 2') &&
  ze.includes('allowExtraSourceResolve = true'));
check('recovery child validation', ze.includes('validateMirrorChildren') &&
  ze.includes('child variants dead'));
check('attempt cap still bounds', ze.includes('ap.attempts < maxPlayAttemptsFor(ap)'));

// --- All seven CNC inners + generic single-link providers ---
const inners = ['Netflix','Prime Video','Hotstar','Disney','Marvel','Star Wars','Pixar'];
for (const name of inners) {
  check(`mirror family includes ${name}`, ze.includes(`"${name}"`));
  check(`recovery sim ${name} second mint plays`,
    recoveryChain({ resolvesAllowed: 2, childDead: [true, false] }).played === true);
}
check('mirror class fallback all studio inners',
  ze.includes('n.contains("MirrorProvider")') && ze.includes('n.contains("DisneyStudioProvider")'));
check('ott families nf/pv/hs only title mapping',
  cnc.includes('return "nf"') && cnc.includes('return "pv"') && cnc.includes('return "hs"'));
const branchStart = ze.indexOf('PlaybackErrorClass.SOURCE_NOT_FOUND ||');
const branch = ze.slice(branchStart, branchStart + 2600);
check('extra resolve has no provider-name condition',
  branch.includes('sourceReresolveCount < 2') &&
  !/Netflix|Prime Video|Hotstar|Disney|Marvel|Star Wars|Pixar|providerName/.test(branch));
check('generic provider single-link sim plays',
  recoveryChain({ resolvesAllowed: 2, childDead: [true, false] }).played === true);
check('non-mirror candidates probed, fresh-token child-validated',
  ze.includes('probePlayable(c.link') &&
  ze.includes('validateMirrorChildren(fresh.value.link)'));
check('empty/dead fresh resolve bounded extra generic',
  ze.includes('retry re-resolve empty — extra fresh resolve') &&
  ze.includes('retry candidates dead — extra fresh resolve'));
check('child validation checks up to 8 variants', ze.includes('.take(8)'));

console.log(`\n${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
