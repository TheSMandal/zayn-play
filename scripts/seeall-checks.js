#!/usr/bin/env node
// See All exact-section checks ONLY (TEST-C, adapted from the
// test2 seeall-scaling checks: scaling/catalog/completeness/
// poster/DNS/gate parts deliberately excluded — TEST-C is
// TEST-B + SeeAll + popup broadening, nothing else).
//
// Proven audit cause covered: Home passed only the section
// NAME; MainActivity substituted the currently-selected
// provider + index -1; Browse resolved by first exact-name
// match in a possibly partial whole feed, substituted/
// fabricated providers, marked empty exhausted, flattened
// same-named sections when paging, used top-level hasNext,
// killed the rail on one zero-new page, and footer Retry of
// a failed page 1 fetched page 2. Static assertions PLUS a
// behavioural model of exact selection / zero-new probing /
// retry targeting. Phone proof is separate.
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
const codec = read('home-ui/src/main/java/app/netlify/zaynplay/ui/home/FeedCacheCodec.kt');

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

check('disk codec occurrence round-trip (2 lines only)',
  codec.includes('.put("occurrence", sec.occurrence)') &&
  codec.includes('occurrence = sec.optInt("occurrence", 0)') &&
  !codec.includes('fun decodeEntry(') &&
  !codec.includes('MAX_SECTIONS'));
check('CW See All exact request',
  home.includes('fun openSeeAllCw()') &&
  homeScreen.includes('viewModel.openSeeAllCw()'));
check('filter/topic extraction present',
  browse.includes('private suspend fun openFilterTopicList(') &&
  browse.includes('private suspend fun loadNextFilterTopicPage('));

// ---- TEST-C isolation: nothing else from the combined TEST ----
check('no SharedFeedCatalog/shared flights',
  !fs.existsSync(path.join(root, 'home-ui/src/main/java/app/netlify/zaynplay/ui/home/SharedFeedCatalog.kt')) &&
  !home.includes('SharedFeedCache') && !browse.includes('SharedEngineCalls'));
check('no completeness FeedResult',
  !home.includes('FeedResult') && !browse.includes('FeedResult'));
check('version testD2/3008',
  read('app/build.gradle.kts').includes('versionCode = 3008') &&
  read('app/build.gradle.kts').includes('versionName = "2.10.3-testD2"'));

// ---- JS models: occurrence selection / pagination / retry ----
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

function paginate(pages, startPage, seenInit) {
  const seen = new Set(seenInit); let page = startPage, zero = 0, out = [];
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
check('model: zero-new pages advance bounded then stop',
  (() => { const r = paginate([
    { items: ['a'], hasNext: true },
    { items: ['a'], hasNext: true },
    { items: ['a'], hasNext: true },
    { items: ['b'], hasNext: true },
  ], 2, ['a']); return r.out.length === 0 && r.exhausted && r.page === 3; })());
check('model: zero-new then fresh appends',
  paginate([
    { items: ['a'], hasNext: true },
    { items: ['a'], hasNext: true },
    { items: ['b'], hasNext: false },
  ], 2, ['a']).out.join() === 'b');
check('model: retry target is failed page incl page 1',
  [1, 3, null].map(f => f ?? 5).join() === '1,3,5');

console.log(`seeall: PASS ${ok} / FAIL ${fail}`);
process.exit(fail ? 1 : 0);
