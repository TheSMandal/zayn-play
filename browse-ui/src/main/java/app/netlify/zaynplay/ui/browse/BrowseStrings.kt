package app.netlify.zaynplay.ui.browse

/**
 * (Phase 2 native Browse) String literals for the Browse screens, copied
 * from the HTML (audit §3/§4/§5/§7). Q2 decision: literals as-is, matching
 * today and the Phase-1 Home precedent — no tr() tables ported.
 */
object BrowseStrings {
    const val SEARCH_TITLE = "Search"
    const val SEARCH_HINT = "Movies, series, genres…"
    const val PSEARCH_HINT = "Search in this provider…"
    const val SEARCH_NOTE = "সার্চে সব প্রোভাইডার একসাথে খোঁজা হয়…"
    const val BROWSE_ALL = "Browse All"
    const val POPULAR_SEARCHES = "Popular Searches"
    const val NO_RESULT = "কিছু পাওয়া যায়নি — অন্য নামে খুঁজে দেখুন।"
    const val PSEARCH_NONE = "এই প্রোভাইডারে কিছু পাওয়া যায়নি — Global Search-এ খুঁজে দেখুন।"
    const val SEARCH_TIMEOUT = "সার্চের সময় শেষ হয়েছে — স্থানীয় ফলাফল দেখানো হচ্ছে।"
    const val PARTIAL_PREFIX = "আংশিক ফলাফল — "

    const val LOADING = "Loading…"
    const val LOADING_DESC = "Loading description…"
    const val NO_DESC = "No description from this provider."
    const val NO_EPISODES = "No episode list from this provider."
    const val NO_CAST = "No cast info from this provider."
    const val READ_MORE = "Read more"
    const val READ_LESS = "Read less"
    const val ALL_SEASONS = "All seasons"
    const val OTHER_EPISODES = "Other episodes"
    const val MORE_LIKE_THIS = "More Like This"
    const val EPISODES = "Episodes"
    const val TRAILER_FAILED = "Trailer couldn't be loaded"
    const val DOWNLOAD_STARTED = "Download started"
    const val DOWNLOAD_FAILED = "Could not start download"
    const val LIBRARY_ADDED = "Plan to Watch-এ যোগ হয়েছে ✓"
    const val LIBRARY_REMOVED = "Library থেকে সরানো হয়েছে"
    const val LIBRARY_ADD_FAILED = "Library-তে যোগ করা যায়নি"
    const val PROVIDER_PROBLEM = "⚠ এই প্রোভাইডারে সমস্যা আছে"

    const val LOAD_MORE = "Load More"
    const val LIST_NONE = "এই ক্যাটাগরিতে কিছু পাওয়া যায়নি।"
    const val CONTINUE_WATCHING = "Continue Watching"
    const val SERIES = "Series"
    const val MOVIES = "Movies"
    const val FEATURED = "Featured"

    const val LIBRARY_TITLE = "Library"
    const val LIBRARY_NOTE = "বুকমার্ক করা সিনেমা/সিরিজ — স্ট্যাটাস অনুযায়ী সাজানো। MAL / AniList সিঙ্ক থাকলে এখানেই আপডেট হয়।"
    const val LIB_EMPTY = "এই স্ট্যাটাসে কিছু নেই।"
    const val WATCH_HISTORY = "Watch History"
    const val HIST_EMPTY = "এখনো কিছু দেখা হয়নি।"

    const val HOME = "Home"
    const val LIBRARY_TAB = "Library"

    fun searchInProvider(name: String) = "Search in $name…"

    fun seasonLabel(n: Int) = "Season $n"
    fun endOfList(n: Int) = "End of list — $n items"
    fun stoppedAtLimit(n: Int) = "Stopped at the limit — $n items shown"
    fun notAttempted(n: Int, names: String) = "${n}টি প্রোভাইডার খোঁজা হয়নি: $names"
    fun failuresText(failures: List<Pair<String, String>>): String =
        failures.joinToString(", ") { (p, r) -> "$p ($r)" }
}
