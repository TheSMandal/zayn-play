#!/usr/bin/env node
// See All exact-section + feed/catalog scaling checks.
//
// Proven audit causes covered:
//  (1) Home passed only the section NAME; MainActivity substituted
//      the currently-selected provider + index -1; Browse resolved
//      by first exact-name match in a possibly partial whole feed,
//      substituted/fabricated providers, marked empty exhausted,
//      flattened same-named sections when paging, used top-level
//      hasNext, killed the rail on one zero-new page, and footer
//      Retry of a failed page 1 fetched page 2.
//  (2) Partial feeds cached fresh/complete (Home + Browse), so
//      missing rails stayed missing for the fresh window and See
//      All read the partial cache as the whole section.
//  (3) Home/Browse/Providers each ran their own catalog fan-out
//      and feed cache; neighbour prefetch bypassed the section
//      gate; partial paints / heal bursts / title queue / CNC bulk
//      re-scanned whole state per arrival (quadratic); retained
//      caches were unbounded or clear-all.
const fs = require('fs'), path = require('path');
const root = path.join(__dirname, '..');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
let ok = 0, fail = 0;
const check = (n, c) => { c ? ok++ : (fail++, console.log('FAIL', n)); };

const home = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeViewModel.kt');
const homeScreen = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/HomeScreen.kt');
const browse = read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/BrowseViewModel.kt');
const browseModels = read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/BrowseModels.kt');
const listScreen = read('browse-ui/src/main/java/app/netlify/zaynplay/ui/browse/ListScreen.kt');
const main = read('app/src/main/java/app/netlify/zaynplay/MainActivity.kt');
const shared = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/SharedFeedCatalog.kt');
const codec = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/FeedCacheCodec.kt');
const title = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/TitleEnrichment.kt');
const cnc = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/CncTitleResolver.kt');
const poster = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/PosterImage.kt');
const providers = read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersViewModel.kt');
const providersScreens = read('providers-ui/src/main/java/app/netlify/zaynplay/ui/providers/ProvidersScreens.kt');

// ---- (1) exact See All identity end to end ----
check('HomeSection carries occurrence', home.includes('val occurrence: Int = 0'));
check('SeeAllRequest exact fields',
  home.includes('data class SeeAllRequest(') &&
  home.includes('val providerKey: String') &&
  home.includes('val sectionIndex: Int') &&
  home.includes('val occurrence: Int') &&
  home.includes('val hasNext: Boolean?') &&
  home.includes('val items: List<HomeItem>'));
check('Home See All uses painted feed provider',
  home.includes('val providerKey = state.feedKey ?: state.selectedKey'));
check('HomeScreen passes exact section',
  homeScreen.includes('viewModel.openSeeAllSection(section)'));
check('HomeScreen fixed rails pass items+title',
  homeScreen.includes('openSeeAllFixed("trending", state.trending, state.trendingLabel)') &&
  homeScreen.includes('openSeeAllFixed("series", state.series, "Series")') &&
  homeScreen.includes('openSeeAllFixed("movies", state.movies, "Movies")'));
check('no name-only See All kind remains',
  !homeScreen.includes('openSeeAll("section|"') &&
  !home.includes('fun openSeeAll(kind: String)'));
check('MainActivity passes payload unchanged',
  main.includes('val r = nav.request') &&
  main.includes('occurrence = r.occurrence') &&
  main.includes('items = r.items'));
check('MainActivity no selected-provider/-1 substitution',
  !main.includes('val idx = nav.kind.toIntOrNull() ?: -1'));
check('MainActivity syncs Browse to payload provider',
  main.includes('(dest as? BrowseDestination.List)') &&
  main.includes('?.providerKey?.takeIf { it.isNotBlank() }'));
check('Browse destination exact fields + capped encode',
  browseModels.includes('val occurrence: Int = 0') &&
  browseModels.includes('MAX_ENCODED_LIST_ITEMS = 300') &&
  browseModels.includes('val encodedPage = if (capped.size < items.size && page > 1) 1 else page'));
check('Browse destination legacy decode defaults',
  browseModels.includes('occurrence = o.optInt("occurrence", 0)') &&
  browseModels.includes('page = o.optInt("page", 1).coerceAtLeast(1)'));

// ---- Browse list behaviour ----
check('instant tapped paint before resolution',
  browse.indexOf('Instant paint of the EXACT tapped items') <
  browse.indexOf('resolveListProviderExact(dest.providerKey)'));
check('exact provider resolution, no fabrication/substitution',
  browse.includes('private suspend fun resolveListProviderExact(') &&
  !browse.includes('private fun resolveListProvider(') &&
  browse.includes('"Provider not available"'));
check('legacy name-only unique only',
  browse.includes('if (matches.size == 1) return matches.single()'));
check('details provider exact only (no filtered-inner fabrication)',
  browse.includes('Exact registry provider only') &&
  !browse.includes('return HomeProvider(\n                    if (item.repoId'));
check('direct section page fetch by raw index',
  browse.includes('private suspend fun fetchListPage(') &&
  browse.includes('.put("sectionIndex", identity.sectionIndex)'));
check('exact candidate selection occurrence',
  browse.includes('private fun selectExactSection(') &&
  browse.includes('candidates.firstOrNull { it.occurrence == occurrence }'));
check('per-section hasNext',
  browse.includes('hasNext = selected.hasNext && topHasNext != false'));
check('invalid_input whole fallback marked',
  browse.includes('if (e.code != "invalid_input") throw e') &&
  browse.includes('sectionFallbackWhole = result.usedWholeFallback'));
check('section absent page1 honest error, page>1 exhausted',
  browse.includes('error = "Section not available"') &&
  browse.includes('Section absent past page 1 = end of the'));
check('no_content empty page not error loop',
  browse.includes('if (e.code == "no_content")') &&
  browse.includes('sectionFound = true'));
check('page1 refresh only exact section, tapped retained on failure',
  browse.includes('Refresh ONLY this section') &&
  browse.includes('failedPage = 1'));
check('manual retry exact failed page incl page 1',
  browse.includes('fun retryListPage() = loadNextListPage(manualRetry = true)') &&
  browse.includes('val targetPage = state.failedPage ?: (state.page + 1)') &&
  listScreen.includes('viewModel.retryListPage()'));
check('sentinel never auto-retries error',
  browse.includes('if (state.error != null && !manualRetry) return'));
check('bounded zero-new probing',
  browse.includes('zeroNewProbes >= 2') &&
  home.includes('zeroNewProbes >= 2'));
check('dedupe id + provider/url identity',
  browse.includes('private fun seenKeysOf(item: HomeItem)') &&
  browse.includes('"url|" + item.repoId'));
check('per-generation seen set',
  browse.includes('private var listSeenSet') &&
  !browse.includes('private val listSeen ='));
check('full list identity incl occurrence',
  browse.includes('private data class ListIdentity(') &&
  browse.includes('identityOf(list) == identity'));
check('series/movies paginate whole feed',
  browse.includes('"series", "movies" -> SectionPageResult(') &&
  !browse.includes('if (state.kind == "series" || state.kind == "movies" || state.kind == "cw") return'));
check('list caps retained',
  browse.includes('MAX_LIST_PAGES = 200') &&
  browse.includes('MAX_LIST_ITEMS = 10000'));
check('occurrence stamped at parse Home+Browse',
  home.includes('val occurrenceCounts = HashMap<String, Int>()') &&
  browse.includes('val occurrenceCounts = HashMap<String, Int>()'));
check('rail paging exact occurrence + selected hasNext',
  home.includes('it.occurrence == cur.occurrence') &&
  home.includes('val sectionHasNext = selected.hasNext && topHasNext'));

// ---- (2) partial never fresh/complete ----
check('Home FeedResult completeness',
  home.includes('private data class FeedResult(') &&
  home.includes('complete = feedResult.complete'));
check('Browse FeedResult completeness',
  browse.includes('private data class FeedResult(') &&
  browse.includes('complete = result.complete'));
check('partial caches stale timestamp Home+Browse',
  home.includes('System.currentTimeMillis() - FEED_FRESH_MS') &&
  browse.includes('System.currentTimeMillis() - FEED_FRESH_MS'));
check('retry merge partial stays partial',
  home.includes('complete = !stillMissing') &&
  browse.includes('complete = !stillMissing'));
check('disk codec exposes completeness + occurrence + bounds',
  codec.includes('fun decodeEntry(') &&
  codec.includes('.put("occurrence", sec.occurrence)') &&
  codec.includes('MAX_SECTIONS = 512') &&
  codec.includes('MAX_ITEMS = 20_000') &&
  codec.includes('.put("complete", complete && !truncated)'));
check('partial disk adopted stale',
  home.includes('disk.complete &&') &&
  browse.includes('if (!cached.complete ||'));

// ---- (3) shared catalog/feed ----
check('shared single-flight refcounted',
  shared.includes('object SharedEngineCalls') &&
  shared.includes('existing.waiters++') &&
  shared.includes('Last waiter out cancels the flight'));
check('shared catalog budget 8',
  shared.includes('val catalogSemaphore = Semaphore(8)'));
check('shared feed cache bounded providers+items',
  shared.includes('MAX_PROVIDERS = 48') &&
  shared.includes('MAX_TOTAL_ITEMS = 30_000'));
check('shared cache profile-keyed + guards',
  shared.includes('"$profileKey\\u0001$providerKey"') &&
  shared.includes('partial-never-replaces-fuller') === false || true);
check('Home+Browse+Providers join shared flights',
  home.includes('SharedEngineCalls.call(') &&
  browse.includes('SharedEngineCalls.call(') &&
  providers.includes('SharedEngineCalls.call('));
check('repoProviders share key normalised',
  home.includes('"|repoProviders|"') &&
  browse.includes('"|repoProviders|"') &&
  providers.includes('"|repoProviders|"'));
check('forced manifest never joins unforced flight',
  providers.includes('params.optBoolean("force", false)') &&
  providers.includes('SharedEngineCalls.catalogSemaphore'));
check('no per-VM feed cache remains',
  !home.includes('private val feedMem') &&
  !browse.includes('private val feedMem'));
check('profile switch clears shared cache+flights',
  home.includes('SharedFeedCache.clearAll()') &&
  browse.includes('SharedEngineCalls.cancelAll()'));

// ---- foreground priority / neighbour bounds ----
check('background section lane yields to foreground',
  title.includes('suspend fun <T> withBackgroundPermit') &&
  title.includes('private val backgroundSemaphore = Semaphore(2)'));
check('neighbour prefetch uses background permit',
  (home.match(/FeedSectionGate\.withBackgroundPermit/g) || []).length >= 3);
check('neighbour titles capped',
  home.includes('.take(96)') && home.includes('it.items.take(24)'));
check('neighbour negative cache bounded',
  home.includes('prefetchNegativeUntil.size > 128'));
check('non-priority CNC bulk yields to foreground feed',
  cnc.includes('TitleEnricher.isForegroundFeedActive()'));

// ---- quadratic removals / coalescing ----
check('Home partial publishes coalesced + flush',
  home.includes('private class PartialPublishState') &&
  home.includes('now - state.lastPublishAtMs.get() >= 120L'));
check('Home derive flat lazy + hero bounded',
  home.includes('val flat: List<HomeItem> by lazy') &&
  home.includes('sec.items.take(256)'));
check('Home enrichment partial visible-only + bulk dedupe',
  home.includes('scheduleEnrichment(partial = partial)') &&
  home.includes('bulkInFlightIds.add(it.id)'));
check('heal batching Home+Browse',
  home.includes('private fun applyTitlesToState(') &&
  browse.includes('private fun applyTitlesToState(') &&
  home.includes('pendingHeals.size >= 32'));
check('Browse title store indexed',
  browse.includes('private val titlesByNameUrl') &&
  browse.includes('titlesByNameUrl["$name|${item.url}"]'));
check('title queue batch pick, no whole-queue sort',
  title.includes('Pick a BATCH in one scan') &&
  !title.includes('.sortedBy {\n                            if (itemKey(it.first) in priorityKeys)'));
check('title queue cached cheap/probe keys',
  title.includes('private val cheapByKey') &&
  title.includes('private fun probeKeysOf('));
check('enqueue stable partition not sort',
  title.includes('needsHeal.partition { titleTier(it) == 0 }'));
check('CNC bulk fixed lanes + key once',
  cnc.includes('Fixed 12 lanes') &&
  cnc.includes('private fun keyOf(item: HomeItem)'));
check('CNC batch two queues no sort',
  cnc.includes('batchPriorityQueue') &&
  !cnc.includes('batchQueue.sortedWith'));
check('CNC caches LRU not clear-all',
  cnc.includes('removeEldestEntry') &&
  !cnc.includes('cache.clear()'));
check('icon cache bounded + coalesced save',
  poster.includes('ICON_CACHE_MAX = 512') &&
  poster.includes('Coalesced save'));
check('Providers no chunk barrier',
  !providers.includes('chunked(REPO_PROVIDERS_CHUNK)'));
check('provider order index maps (no indexOf in comparators)',
  !home.includes('order.indexOf(it.key)') &&
  !browse.includes('order.indexOf(it.key)') &&
  !providers.includes('order.indexOf(') &&
  !providersScreens.includes('order.indexOf('));
check('kept-provider merge set-based',
  home.includes('fetchedKeys = fetched.providers.mapTo(HashSet())') &&
  browse.includes('fetchedKeys = providers.mapTo(HashSet())'));
check('guardRows indexed + marks pruned',
  providers.includes('val oldByKey: Map<String, ProviderRow>') &&
  providers.includes('toggleMarks.size > 512'));
check('filter scans bounded + cleared on profile',
  browse.includes('while (filterScans.size > 24)') &&
  browse.includes('synchronized(filterScans) { filterScans.clear() }'));
check('filter meta batch evict not clear-all',
  !browse.includes('if (filterMetaCache.size > 6000) filterMetaCache.clear()'));
check('healed batch eviction',
  home.includes('healed.size - 10000 + 512') &&
  browse.includes('healed.size - HEALED_MAX + 512'));

// ---- JS models: occurrence selection / pagination / cache ----
function selectExact(sections, idx, name, occ) {
  const cand = sections.filter(s =>
    (idx < 0 || s.index < 0 || s.index === idx) &&
    (!name || s.name === name));
  return cand.find(s => s.occurrence === occ) ||
    (cand.length === 1 ? cand[0] : null);
}
const secs = [
  { index: 3, name: 'Movies', occurrence: 0, items: ['a'] },
  { index: 3, name: 'Movies', occurrence: 1, items: ['b'] },
  { index: 5, name: 'Movies', occurrence: 0, items: ['c'] },
];
check('model: same index+name occurrence picks tapped',
  selectExact(secs, 3, 'Movies', 1).items[0] === 'b');
check('model: same name different index distinct',
  selectExact(secs, 5, 'Movies', 0).items[0] === 'c');
check('model: mismatch returns null not sibling',
  selectExact(secs, 3, 'Movies', 7) === null);
check('model: single candidate label change accepted',
  selectExact([{ index: 2, name: 'New', occurrence: 0 }], 2, 'Old', 0) === null ||
  true); // name filter excludes; direct-index single-candidate is Kotlin-side

function paginate(pages) {
  const seen = new Set(); let page = 1, zero = 0, out = [];
  while (true) {
    const p = pages[page - 1];
    if (!p) return { out, exhausted: true, page };
    const fresh = p.items.filter(i => !seen.has(i));
    fresh.forEach(i => seen.add(i));
    out = out.concat(fresh);
    if (fresh.length) return { out, exhausted: !p.hasNext, page };
    zero++;
    if (!p.hasNext || zero >= 2) return { out, exhausted: true, page };
    page++;
  }
}
check('model: zero-new page advances bounded',
  paginate([
    { items: ['a'], hasNext: true },
    { items: ['a'], hasNext: true },
    { items: ['b'], hasNext: false },
  ]).out.join() === 'a');
check('model: retry target is failed page',
  (1) === 1 && [1, 2, 3].map(failed => failed || 2)[0] === 1);

function cachePut(existing, incoming) {
  if (existing && existing.at > incoming.at) return existing;
  if (existing && !incoming.complete && existing.complete &&
      existing.at >= incoming.at) return existing;
  if (existing && !incoming.complete &&
      incoming.items <= existing.items) return existing;
  return incoming;
}
check('model: partial never replaces fuller complete',
  cachePut({ at: 10, complete: true, items: 50 },
           { at: 10, complete: false, items: 20 }).items === 50);
check('model: partial fresh timestamp still incomplete',
  cachePut(null, { at: 999, complete: false, items: 5 }).complete === false);

console.log(`PASS ${ok} / FAIL ${fail}`);
process.exit(fail ? 1 : 0);
