#!/usr/bin/env node
// Instant-loading regression checks (phase3-fix). Static pattern
// checks for the proven delay paths fixed in this round; they do
// not replace on-phone testing.
const fs = require('fs');
const path = require('path');
const root = path.join(__dirname, '..');
const read = (p) => fs.readFileSync(path.join(root, p), 'utf8');
let pass = 0, fail = 0;
function check(name, ok) {
  console.log(`${ok ? 'PASS' : 'FAIL'} ${name}`);
  ok ? pass++ : fail++;
}
const engine = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const browse = read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/BrowseViewModel.kt');
const doh = read('app/src/main/java/com/lagradost/cloudstream3/network/DohProviders.kt');
const poster = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/PosterImage.kt');
const downloads = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynDownloads.kt');
const providers = read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersViewModel.kt');

// Foreground provider load never queues behind bulk loads.
check('provider-foreground-gate', engine.includes('providerForegroundGate = Semaphore(1)'));
check('provider-bulk-gate-3', engine.includes('providerLoadGate = Semaphore(3)'));
check('manual-toggle-foreground', providers.includes('.put("foreground", true)'));
// DNS: per-host single-flight, no striped lock across lookup.
check('dns-no-stripes', !doh.includes('Array(64)') && !poster.includes('Array(64)'));
check('dns-single-flight', doh.includes('inFlight.putIfAbsent') && poster.includes('inFlight.putIfAbsent'));
// Download sheet: known data sent, options stream, confirm reuses stash.
check('sheet-sends-data', browse.includes('params.put("data", details.data)'));
check('sheet-streams-options', browse.includes('"linksPartial"') && engine.includes('"linksPartial" -> linksPartial(params)'));
check('download-reuses-stash', engine.includes('downloadStart reusing sheet stash'));
check('episode-optimistic-queued', browse.includes('optimisticId') && browse.includes('status = "queued"'));
// HLS manifest hash cached per segment, not O(n^2).
check('hls-hash-cached', downloads.includes('var headTailSha: String') &&
  !downloads.includes('if (complete) headTailSha(t.file)'));
// Hosts keep full collectAsState (never re-narrow).
for (const f of [
  'browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/BrowseUiHost.kt',
  'providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersUiHost.kt',
  'account-ui/src/main/java/app/netlify/zaynplay/ui/account/AccountUiHost.kt',
]) {
  const s = read(f);
  check(`host-full-collect:${path.basename(f)}`, s.includes('collectAsState()') && !s.includes('derivedStateOf'));
}
check('providers-blank-root-restores-list',
  read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersUiHost.kt')
    .includes('navigateAsRoot(ProvidersDestination.List)'));
check('home-skeleton-while-providers-loading',
  read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeScreen.kt')
    .includes('state.feedLoading || state.providersLoading'));
check('providers-profile-reset-keeps-root',
  read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersViewModel.kt')
    .includes('wasInProviders) listOf(ProvidersDestination.List)'));
console.log(`\n${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
