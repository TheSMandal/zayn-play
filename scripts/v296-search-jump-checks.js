#!/usr/bin/env node
const fs=require('fs'),path=require('path'),root=path.join(__dirname,'..');
const read=p=>fs.readFileSync(path.join(root,p),'utf8');
const main=read('app/src/main/java/app/netlify/zaynplay/MainActivity.kt');
const bvm=read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/BrowseViewModel.kt');
const avm=read('account-ui/src/main/java/app/netlify/zaynplay/ui/account/AccountViewModel.kt');
let ok=0,fail=0;const check=(n,c)=>{c?ok++:(fail++,console.log('FAIL',n));};
// Proven chain: 60s quiet pull -> changed snapshot import ->
// onProvidersRestored -> (old) onProfileSwitched -> stack=[Search].
check('quiet pull every 60s exists',main.includes('if (tick % 4 == 0)')&&main.includes('accountViewModel?.pullSync()'));
check('pull import fires onProvidersRestored',avm.includes('onProvidersRestored?.invoke()'));
const restored=main.slice(main.indexOf('avm.onProvidersRestored'),main.indexOf('avm.onSyncStateChanged'));
check('restore does not profile-switch Browse',!restored.includes('browseViewModel?.onProfileSwitched()'));
check('restore does not profile-switch Home',!restored.includes('homeViewModel?.onProfileSwitched()'));
check('restore does not profile-switch Providers',!restored.includes('providersViewModel?.onProfileSwitched()'));
check('restore refreshes Browse in place',restored.includes('browseViewModel?.onAccountStateRestored()'));
check('restore refreshes Home in place',restored.includes('homeViewModel?.onReturnedToHome()'));
check('restore refreshes Providers in place',restored.includes('providersViewModel?.refreshFromStore()'));
const fn=bvm.slice(bvm.indexOf('fun onAccountStateRestored()'),bvm.indexOf('// ---- search'));
check('account restore preserves backStack',!fn.includes('backStack ='));
check('account restore never navigates Search',!fn.includes('BrowseDestination.Search)'));
check('account restore reloads providers/library/history',
  fn.includes('loadProvidersLocal()')&&fn.includes('loadLibrary()')&&fn.includes('refreshSearchHistory()'));
check('account restore reruns active search only',
  fn.includes('runGlobalFilterSearch(search.query, search.filter)')&&fn.includes('runSearch(query, providerScope = true)'));
// Real profile switch still isolates (hidden Browse resets).
const sw=bvm.slice(bvm.indexOf('fun onProfileSwitched()'),bvm.indexOf('fun onAccountStateRestored()'));
check('real profile switch still resets Browse',sw.includes('backStack = listOf(BrowseDestination.Search)'));
const prof=main.slice(main.indexOf('avm.onProfileSwitched'),main.indexOf('avm.pullCloudStateOnStart'));
check('real profile switch still wired',prof.includes('browseViewModel?.onProfileSwitched()'));
check('version 2.10.2/3002',read('app/build.gradle.kts').includes('versionCode = 3104')&&read('app/build.gradle.kts').includes('versionName = "2.11.4"'));
const pvm=read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersViewModel.kt');
const pscr=read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersScreens.kt');
const pstr=read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersStrings.kt');
const eng=read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const upd=pvm.slice(pvm.indexOf('fun runPluginUpdateCheck()'),pvm.indexOf('// ---- custom sites'));
const ref=pvm.slice(pvm.indexOf('fun runRepoRefresh()'),pvm.indexOf('fun runPluginUpdateCheck()'));
check('refresh only repoRefresh, no plugin download',ref.includes('callData("repoRefresh"')&&!ref.includes('pluginUpdateCheck'));
check('update only pluginUpdateCheck, no refresh sweep',upd.includes('callData("pluginUpdateCheck"')&&!upd.includes('callData("repoRefresh"'));
check('update result never Refresh toast',upd.includes('pluginUpdateResult')&&!upd.includes('repoRefreshDone'));
check('refresh result added/removed',ref.includes('repoRefreshResult')&&eng.includes('"added"')&&eng.includes('addedCount'));
check('separate status state',pvm.includes('val refreshStatus')&&pvm.includes('val updateStatus'));
check('separate status lines UI',pscr.includes('state.refreshStatus')&&pscr.includes('state.updateStatus'));
check('honest shared busy disable (v2.11.4 H4)',pscr.includes('!state.refreshChecking && !state.updateChecking')||pscr.includes('!state.updateChecking && !state.refreshChecking'));
check('distinct button colours',pscr.includes('tileColors = ZaynTiles.providers')&&pscr.includes('tileColors = ZaynTiles.update'));
console.log(`v296 search-jump checks: ${ok} PASS / ${fail} FAIL`);
process.exit(fail?1:0);
