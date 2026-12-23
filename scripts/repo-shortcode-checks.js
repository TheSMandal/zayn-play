#!/usr/bin/env node
// Repository shortcode regression checks. Static pattern checks for
// the proven case-sensitive redirector path; live/phone proof is
// recorded separately in docs/repo-shortcode-fix.md.
const fs = require('fs');
const path = require('path');
const root = path.join(__dirname, '..');
const read = (p) => fs.readFileSync(path.join(root, p), 'utf8');
let pass = 0, fail = 0;
function check(name, ok) {
  console.log(`${ok ? 'PASS' : 'FAIL'} ${name}`);
  ok ? pass++ : fail++;
}
const repo = read('app/src/main/java/com/lagradost/cloudstream3/plugins/RepositoryManager.kt');
const screens = read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersScreens.kt');
const vm = read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersViewModel.kt');
const strings = read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersStrings.kt');
const worker = read('cloud/worker.js');

check('repo-field-no-capitalisation',
  screens.includes('capitalization = KeyboardCapitalization.None'));
check('repo-field-no-autocorrect', screens.includes('autoCorrect = false'));
check('repo-field-uri-keyboard', screens.includes('keyboardType = KeyboardType.Uri'));
check('add-field-is-repo-input', (screens.match(/repoInput = true/g) || []).length >= 2);
check('exact-shortcode-first', repo.includes('listOf(code, prefix + firstLower'));
check('lowercase-case-rescue', repo.includes('prefix + body.lowercase()'));
check('case-rescue-only-after-not-found',
  repo.includes('primary.status == 404') && repo.includes('continue'));
check('status-blind-leg-removed', repo.includes('status = response.code'));
check('plain-fallback-client', repo.includes('dns(okhttp3.Dns.SYSTEM)') &&
  repo.includes('interceptors().clear()'));
check('redirector-paste-resolves', repo.includes('(cutt\\\\.ly|py\\\\.md)'));
check('https-manifest-validation', repo.includes('"repo_url_not_https"'));
check('pending-card-state', vm.includes('addRepoPendingInput = input') &&
  screens.includes('state.addRepoPendingInput?.let'));
check('pending-paints-before-network',
  vm.indexOf('addRepoPendingInput = input') < vm.indexOf('addRepoJob = viewModelScope.launch'));
check('accurate-repo-errors', strings.includes('"shortcode_unreachable"') &&
  strings.includes('"providers_locked"') && vm.includes('ProvidersStrings.repoAddError'));
check('worker-case-rescue', worker.includes('body.toLowerCase()') &&
  worker.includes('status === 404'));
check('hosts-full-collect',
  read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersUiHost.kt')
    .includes('collectAsState()'));
const engine = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
check('shortcode-budget-inside-cap',
  repo.includes('timeoutSeconds = if (index == 0) 6 else 4') &&
  repo.includes('timeoutSeconds = 5'));
check('timeout-error-all-shortcode-forms',
  engine.includes('compactInput.contains("cutt.ly/"'));
check('placeholder-name-not-branch',
  engine.includes('substringBefore("@")') && engine.includes('branchNames'));
check('catalog-stale-apply-rejected', vm.includes('if (seq < catalogSeq.get()) return'));
check('dead-repo-keeps-last-good-rows', vm.includes('providersByRepo[id]?.let { byRepo[id] = it }'));
check('sync-busy-guards',
  vm.includes('deletingRepos.add(repoId)') &&
  vm.indexOf('togglingKeys = it.togglingKeys + key') <
    vm.indexOf('val job = viewModelScope.launch',
      vm.indexOf('togglingKeys = it.togglingKeys + key')));
check('worker-mirror-forms',
  worker.includes('redirector') && worker.includes('cs\\.repo') && worker.includes('known.includes(host)'));
const apiRepo = read('app/src/main/java/app/netlify/zaynplay/engine/APIRepository.kt');
const titleEnrich = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/TitleEnrichment.kt');
const homeVm = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeViewModel.kt');
const browseVm = read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/BrowseViewModel.kt');
const detailsScreen = read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/DetailsScreen.kt');
check('provider-load-bounded-35s', apiRepo.includes('LOAD_CAP_MS = 35_000L'));
check('provider-section-bounded-30s', apiRepo.includes('MAIN_PAGE_CAP_MS = 30_000L'));
check('details-ui-bounded-40s', browseVm.includes('160_000L else 40_000L'));
check('details-reveal-cap-1500ms', detailsScreen.includes('delay(1_500L)'));
check('title-heal-concurrency-4', titleEnrich.includes('CONCURRENCY = 4'));
check('title-heal-scan-skips-known', titleEnrich.includes('alreadyKnown'));
check('preload-approved-prev-next-only', homeVm.includes('providers.getOrNull(idx - 1)') && homeVm.includes('providers.getOrNull(idx + 1)') && !homeVm.includes('(1..3).flatMap'));
check('preload-negative-cache', homeVm.includes('prefetchNegativeUntil'));
check('preload-whole-feed-bounded', homeVm.includes('sectionCount <= 1') && homeVm.includes('"homeFeed"'));
const cfKiller = read('app/src/main/java/com/lagradost/cloudstream3/network/CloudflareKiller.kt');
check('movielinkbd-own-solver-passthrough', cfKiller.includes('contains(".movielinkbd.")'));
check('title-visible-first', homeVm.includes('it.items.take(6)'));
check('retry-does-not-park-titles', !homeVm.includes('Enrichment parks during the retry'));
check('preload-incremental-cache', homeVm.includes('Cache each arrived section'));
check('preload-park-not-abort', homeVm.includes('Park, don\'t abort'));
console.log(`\n${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
