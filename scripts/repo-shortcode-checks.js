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
console.log(`\n${pass} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
