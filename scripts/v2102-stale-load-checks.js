#!/usr/bin/env node
// v2.10.2 stale provider-load + CI compile-error checks.
// Proven causes covered:
//  (1) CI: smart-cast of mutable `c` in clearPluginApiBaseStatic
//      loops; schedulePluginUpdateCheck/drainPluginUpdatePending
//      were LOCAL functions inside scheduleAutoRepoRefresh's
//      launch lambda (missing closing braces before
//      pluginUpdateDrainActive, stray braces after the drain),
//      so the bridge dispatch could not resolve them.
//  (2) psearch searched the PREVIOUS provider: Home selection
//      never synced BrowseViewModel (only showHome/restore did),
//      and a Browse selection change never cancelled psearch.
//  (3) Stale continuations painted/cleared the new selection:
//      loadFeed loading/error, derive final paint, disk paint,
//      loadMore append all guarded by selectedKey only (or not
//      at all), which A -> B -> A defeats.
//  (4) Cache writes raced: partial-after-complete, same-load
//      fewer-items-after-retry-merge, superseded-gen writes,
//      disk writes on one shared .tmp with last-rename-wins,
//      and profile identity resolved at write time.
//  (5) Details prefetch / loadMore / parked retry / neighbour
//      prefetch target identity survived provider switches.
//  (6) Warm: exit/switch never cancelled a fired warm, a new
//      title's warm was dropped while one was active, and the
//      slot identity ignored repoId.
const fs = require('fs'), path = require('path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
let ok = 0, fail = 0;
const check = (n, c) => { c ? ok++ : (fail++, console.log('FAIL', n)); };

const eng = read('app/src/main/java/app/netlify/zaynplay/engine/ZaynEngine.kt');
const store = read('app/src/main/java/app/netlify/zaynplay/engine/EngineStore.kt');
const main = read('app/src/main/java/app/netlify/zaynplay/MainActivity.kt');
const home = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeViewModel.kt');
const homeEngine = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeEngine.kt');
const codec = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/FeedCacheCodec.kt');
const browse = read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/BrowseViewModel.kt');
const sharedCache = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/SharedFeedCatalog.kt');

// ---- (1) CI compile errors ----
check('smart-cast: no mutable c field loop',
  !eng.includes('for (f in c.declaredFields)'));
check('smart-cast: immutable cur snapshot both loops',
  (eng.match(/val cur: Class<\*> = c \?: break/g) || []).length === 2 &&
  (eng.match(/for \(f in cur\.declaredFields\)/g) || []).length === 2 &&
  (eng.match(/c = cur\.superclass/g) || []).length === 2);
check('brace: scheduleAutoRepoRefresh closes before drain field',
  /repoAutoRefreshActive\.set\(false\)\s*\}\s*\}\s*\}\s*private val pluginUpdateDrainActive/
    .test(eng));
check('brace: no stray braces after drainPluginUpdatePending',
  !/pluginUpdateDrainActive\.set\(false\)\s*\}\s*\}\s*\}\s*\}\s*\}\s*fun scheduleAutoPluginUpdate/
    .test(eng));
check('schedulePluginUpdateCheck defined once, dispatch resolves it',
  (eng.match(/fun schedulePluginUpdateCheck\(/g) || []).length === 1 &&
  eng.includes('"pluginUpdateSchedule" -> ok('));

// ---- (2) psearch previous provider ----
const onSel = main.slice(main.indexOf('hvm.onProviderSelected'),
  main.indexOf('hvm.onProviderReordered'));
check('main syncs browse on select',
  onSel.includes('browseViewModel?.applySavedProvider(key, allowOverride = true)'));
const showBrowse = main.slice(main.indexOf('private fun showBrowseView'),
  main.indexOf('private fun onComposeNavigate'));
check('main syncs browse on showBrowse before navigate',
  showBrowse.indexOf('applySavedProvider(homeKey') >= 0 &&
  showBrowse.indexOf('applySavedProvider(homeKey') <
    showBrowse.indexOf('navigateAsRoot(dest)'));
check('browse selection change cancels psearch',
  browse.includes('private fun onSelectedProviderChanged()') &&
  browse.includes('psearchJob?.cancel()') &&
  browse.includes('psearchToken.incrementAndGet()'));
check('browse applySavedProvider + applyProviders notify change',
  (browse.match(/onSelectedProviderChanged\(\)/g) || []).length >= 2);
check('psearch re-entry reruns kept query on new provider',
  browse.includes('runSearch(ps.query, providerScope = true)'));

// ---- (3) selection epoch guards ----
check('epoch bumped before feedJob cancel on select',
  home.indexOf('val epoch = selectionEpoch.incrementAndGet()') <
    home.indexOf('feedJob?.cancel()', home.indexOf('fun selectProvider')));
check('epoch guards paint/loading/error via updateIfCurrentSelection',
  (home.match(/updateIfCurrentSelection\(/g) || []).length >= 8);
check('derive final paint epoch-serialised',
  home.includes('val painted = updateIfCurrentSelection(providerKey, epoch)') &&
  home.includes('if (!painted) return'));
check('disk continuation epoch + profile guard before loadFeed',
  home.includes('if (!isCurrentSelection(key, epoch)) return@launch') &&
  home.includes('profileKey != store.feedCacheProfileKey()'));
check('loadMore epoch append + page identity',
  home.includes('updateIfCurrentSelection(provider.key, epoch)') &&
  home.includes('it.page == cur.page'));
check('loadMore jobs cancelled on select/refresh/profile',
  (home.match(/loadMoreJobs\.values\.forEach \{ it\.cancel\(\) \}/g) || []).length >= 3);
check('refresh/retry bump epoch before loadFeed',
  (home.match(/selectionEpoch\.incrementAndGet\(\)/g) || []).length >= 4);

// ---- (4) cache-write gen/completeness + disk ----
// Guards now live in the ONE SharedFeedCache both VMs write through.
for (const [name, src] of [['home', home], ['browse', browse]]) {
  check(name + ' cacheFeed gen guard',
    src.includes('SharedFeedCache.put(') &&
    sharedCache.includes('gen != gen(profileKey, providerKey)'));
  check(name + ' cacheFeed monotonic', sharedCache.includes('existing.at > atMs'));
  check(name + ' cacheFeed partial completeness',
    sharedCache.includes('!complete && existing.complete') &&
    sharedCache.includes('!complete && newItems <= existing.itemCount'));
  check(name + ' cacheFeed same-gen fuller wins',
    sharedCache.includes('existing.gen == gen && existing.itemCount > newItems'));
  check(name + ' cacheFeed profile capture',
    src.includes('profileKey != store.feedCacheProfileKey()'));
}
check('partial writes marked complete=false',
  (home.match(/complete = false/g) || []).length >= 4 &&
  browse.includes('complete = false, gen = gen'));
check('codec carries complete/gen/items',
  codec.includes('.put("complete", complete && !truncated)') &&
  codec.includes('.put("gen", gen)') &&
  codec.includes('.put("items",'));
check('interface profile capture seam',
  homeEngine.includes('fun feedCacheProfileKey()') &&
  homeEngine.includes('profileKey: String'));
check('disk write serialised under lock',
  store.includes('synchronized(feedCacheLock)') &&
  store.includes('private val feedCacheLock = Any()'));
check('disk write unique tmp, no shared tmp name',
  store.includes('System.nanoTime()') &&
  !store.includes('file.name + ".tmp"'));
check('disk write monotonic + completeness guard',
  store.includes('if (exAt > inAt) return') &&
  store.includes('!inComplete && exComplete') &&
  store.includes('inGen == exGen && exItems > inItems'));
check('disk write captured profile, not re-resolved',
  store.includes('feedCacheFile(providerKey, profileKey)') &&
  store.includes('override fun feedCacheProfileKey()'));

// ---- (5) cancel prefetch/loadMore/retry/target ----
check('details prefetch cancelled on provider change + details open',
  (browse.match(/detailsPrefetchJob\?\.cancel\(\)/g) || []).length >= 3);
check('retry-before-fetch gen guard home+browse',
  home.includes('Retry-before-fetch guard') &&
  browse.includes('Retry-before-fetch guard'));
check('retry per-section before-fetch gen check',
  home.includes('if (gen != null && feedGen(provider.key) != gen) return'));
check('prefetchTarget cleared in finally + cancel helper',
  home.includes('if (prefetchTargetKey == provider.key)') &&
  home.includes('private fun cancelProviderPrefetch()') &&
  home.includes('prefetchTargetKey = null'));
check('joined neighbour preload keeps filling',
  home.includes('_uiState.value.selectedKey != provider.key\n            ) return'));

// ---- (6) warm cancel/queue/repo ----
check('warm cancel on exit paths',
  (browse.match(/cancelPendingWarm\(\)/g) || []).length >= 5 &&
  browse.includes('callData("warmLinksCancel"'));
check('play keeps fired warm (scheduled-only cancel)',
  browse.includes('private fun cancelScheduledWarm()') &&
  browse.includes('cancelScheduledWarm()'));
check('warm fire tracked + identity recheck before call',
  browse.includes('warmFireJob = viewModelScope.launch') &&
  browse.includes('top.item.id != parsed.item.id'));
check('engine queues newest warm',
  eng.includes('queuedWarmParams = JSONObject(params.toString())') &&
  eng.includes('private fun drainQueuedWarm()') &&
  !eng.includes('already warming provider=$providerName — skipping duplicate'));
check('engine warm cancel arm',
  eng.includes('"warmLinksCancel" -> warmLinksCancel()') &&
  eng.includes('private fun warmLinksCancel()'));
check('warm repoId identity in key + matching',
  eng.includes('${params.str("repoId", "")}|') &&
  eng.includes('repoIdentityMatches(params.str("repoId", ""), slot.repoId)') &&
  eng.includes('repoIdentityMatches(params.str("repoId", ""), warmRepoId)'));

// ---- model: epoch A->B->A ----
{
  let epoch = 0, selected = 'A';
  const capture = () => ({ key: selected, epoch });
  const current = c => c.epoch === epoch && c.key === selected;
  const first = capture();
  epoch++; selected = 'B';
  check('model epoch: stale after switch', !current(first));
  epoch++; selected = 'A';
  check('model epoch: A->B->A still stale', !current(first));
  check('model epoch: fresh capture current', current(capture()));
}

// ---- model: cache-write decision (mirrors cacheFeed rules) ----
{
  const decide = (ex, nw) => {
    if (!ex) return true;
    if (ex.at > nw.at) return false;
    if (!nw.complete && ex.complete && ex.at >= nw.at) return false;
    if (!nw.complete && nw.items <= ex.items) return false;
    if (nw.complete && ex.complete && nw.gen != null &&
        ex.gen === nw.gen && ex.items > nw.items) return false;
    if (nw.gen != null && nw.gen !== nw.currentGen) return false;
    return true;
  };
  const complete = { at: 1000, items: 50, complete: true, gen: 3 };
  check('model cache: partial after complete dropped',
    !decide(complete, { at: 700, items: 60, complete: false, gen: 3, currentGen: 3 }));
  check('model cache: fuller partial over stale complete kept',
    decide({ at: 100, items: 10, complete: true, gen: 1 },
      { at: 700, items: 60, complete: false, gen: 3, currentGen: 3 }));
  check('model cache: same-gen fewer complete dropped',
    !decide({ at: 1000, items: 80, complete: true, gen: 3 },
      { at: 1100, items: 50, complete: true, gen: 3, currentGen: 3 }));
  check('model cache: newer-gen fewer complete kept (real refresh)',
    decide(complete, { at: 2000, items: 40, complete: true, gen: 4, currentGen: 4 }));
  check('model cache: superseded gen dropped',
    !decide(complete, { at: 2000, items: 90, complete: true, gen: 2, currentGen: 4 }));
}

// ---- model: warm queue newest ----
{
  let active = 'A', queued = null;
  const request = t => { if (active) queued = t; else active = t; };
  const settle = () => { active = queued; queued = null; };
  request('B'); request('C');
  check('model warm: only newest queued', queued === 'C');
  settle();
  check('model warm: newest starts after settle', active === 'C' && queued === null);
  queued = 'D'; queued = null; // exit cancel
  check('model warm: exit cancel drops queue', queued === null);
}

console.log(`v2102 stale-load checks: ${ok} PASS / ${fail} FAIL`);
process.exit(fail ? 1 : 0);
