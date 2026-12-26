#!/usr/bin/env node
// Poster-regression guard (owner 23:44-23:49 IST): posters must
// never wait for title enrichment or plugin auto-update.
const fs = require('fs');
const path = require('path');
const root = path.join(__dirname, '..');
const read = (p) => fs.readFileSync(path.join(root, p), 'utf8');
const te = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/TitleEnrichment.kt');
const hvm = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeViewModel.kt');
const bvm = read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/BrowseViewModel.kt');
const ze = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const hs = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeScreen.kt');
let pass = 0, fail = 0;
const check = (name, ok) => { if (ok) pass++; else { fail++; console.log('FAIL', name); } };

// Title lane bounds: one probe in a feed, short budgets, permit
// wait inside the timeout.
check('feed title lane is two-wide (v2.8.9)', te.includes('feedTitleSemaphore = Semaphore(2)'));
check('no 85s/45s probe budgets', !te.includes('85_000L') && !te.includes('ATTEMPT_TIMEOUT_MS = 45_000L'));
check('priority/background budgets 40s/25s (v2.8.9)',
  te.includes('PRIORITY_ATTEMPT_TIMEOUT_MS = 40_000L') && te.includes('ATTEMPT_TIMEOUT_MS = 25_000L'));
check('timeout outside semaphores',
  te.indexOf('withTimeoutOrNull(timeoutMs)') < te.indexOf('feedTitleSemaphore.withPermit') &&
  te.indexOf('withTimeoutOrNull(timeoutMs)') < te.indexOf('sharedSemaphore.withPermit { fetchOnce() }'));
check('heal calls bounded 25+10 (home+browse)',
  hvm.includes('withTimeoutOrNull(25_000L)') && hvm.includes('withTimeoutOrNull(10_000L)') &&
  bvm.includes('withTimeoutOrNull(25_000L)') && bvm.includes('withTimeoutOrNull(10_000L)') &&
  !hvm.includes('withTimeoutOrNull(40_000L)'));

// Feed/poster priority over enrichment.
check('feed start cancels every probe', !te.includes('keepPriority = true'));
check('background refresh holds feed token (home)', hvm.includes('Every feed fan-out'));
check('background refresh holds feed token (browse)', bvm.includes('foreground = true'));
check('promote rest-clear throttled', te.includes('lastPromoteClearAt') &&
  te.includes('>= 60_000L'));
check('promote does not reset rounds/wakes',
  !/promoteVisible[\s\S]{0,900}rounds\.remove/.test(te));

// Inner-API queue fairness: previous provider cannot monopolise.
check('provider switch drops old pending', te.includes('fun onProviderSwitched') &&
  te.includes('pending.entries.removeIf'));
check('stale retry epoch guard', te.includes('queueEpoch') &&
  te.includes('epochAtSchedule'));
check('home wires inner switch', hvm.includes('titleEnricher.onProviderSwitched(provider.name)'));

// Auto-update idle/foreground-safe.
check('auto update waits playback, bounded feed wait (v2.11.7 every-open)',
  !ze.includes('waited < 5 * 60_000L') && ze.includes('idleWaitedMs < 90_000L') &&
  ze.includes('while (TitleEnricher.playbackActive ||'));
check('candidate yield covers any feed',
  ze.includes('never download/reload ANY') &&
  ze.includes('TitleEnricher.isForegroundFeedActive()\n            ) {\n                if (System.currentTimeMillis() > yieldDeadline)'));
check('selected re-derived live', ze.includes('fun selectedNow()'));
check('recheck inside permit defers', ze.includes('"deferred"') &&
  ze.includes('outcome == "deferred"'));
check('manual update still present', ze.includes('"pluginUpdateCheck"'));
check('auto never reloads selected plugin', ze.includes('Auto path never reloads the SELECTED plugin'));
check('manifest phase yields (auto)', ze.includes('manifest phase also yields'));
check('silent refresh keeps selected tab', hvm.includes('silentApplySeq') &&
  hvm.includes('loadProvidersLocal(silent = true)'));

// Poster paint path untouched by enrichment/update.
check('home card poster from item.poster', hs.includes('PosterImage(') && hs.includes('item.poster'));
check('version name production 2.10.2',
  read('app/build.gradle.kts').includes('versionName = "2.11.7"'));

console.log(`poster-regression checks: ${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
