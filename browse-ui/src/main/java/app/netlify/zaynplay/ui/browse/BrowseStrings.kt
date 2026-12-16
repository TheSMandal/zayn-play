package app.netlify.zaynplay.ui.browse

/**
 * (Phase 2 native Browse) String literals for the Browse screens, copied
 * from the HTML (audit §3/§4/§5/§7). Q2 decision: literals as-is, matching
 * today and the Phase-1 Home precedent — no tr() tables ported.
 * (v2.1.23 Fix 19) Search + Library strings below follow the selected
 * language instead: bn=false -> English, bn=true -> Bengali. Every pair
 * is sourced from the v2.1.18 app's BN_FULL table (English <-> Bengali,
 * 668 keys) except searchNote's English wording (from BN_FULL's 'all
 * providers are searched together' fragment key) and watchedLabel's
 * Bengali ('দেখা হয়েছে' — standard Bengali for 'watched'). The other
 * 9 languages fall back to English: the old app never translated these
 * strings for them (BN_FULL is Bengali-only), so there is no source to
 * port. Details and every other screen keep the old literals.
 */
object BrowseStrings {
    const val SEARCH_TITLE = "Search"
    fun searchHint(bn: Boolean) = if (bn) "সিনেমা, সিরিজ, ধরন…" else "Movies, series, genres…"
    fun psearchHint(bn: Boolean) = if (bn) "এই প্রোভাইডারে খুঁজুন…" else "Search in this provider…"
    fun searchNote(bn: Boolean) = if (bn) "সার্চে সব প্রোভাইডার একসাথে খোঁজা হয়…" else "All providers are searched together…"
    fun crossToProvider(name: String, bn: Boolean) = if (bn) "শুধু $name-এর ভেতরে খুঁজুন → Provider Search" else "Search only in $name → Provider Search"
    fun crossToGlobal(bn: Boolean) = if (bn) "সব প্রোভাইডারে খুঁজতে চাই → Global Search" else "Want to search all providers → Global Search"
    fun browseAll(bn: Boolean) = if (bn) "সবগুলো দেখুন" else "Browse All"
    fun popularSearches(bn: Boolean) = if (bn) "জনপ্রিয় সার্চ" else "Popular Searches"
    fun noResult(bn: Boolean) = if (bn) "কিছু পাওয়া যায়নি — অন্য নামে খুঁজে দেখুন।" else "Nothing found — try a different name."
    fun psearchNone(bn: Boolean) = if (bn) "এই প্রোভাইডারে কিছু পাওয়া যায়নি — Global Search-এ খুঁজে দেখুন।" else "Nothing found in this provider — try Global Search."
    fun searchTimeout(bn: Boolean) = if (bn) "সার্চের সময় শেষ হয়েছে — স্থানীয় ফলাফল দেখানো হচ্ছে।" else "Search timed out — showing local results."
    fun partialPrefix(bn: Boolean) = if (bn) "আংশিক ফলাফল — " else "Partial results — "
    fun notAttempted(n: Int, names: String, bn: Boolean) = if (bn) "${n}টি প্রোভাইডার খোঁজা হয়নি: $names" else "$n providers were not searched: $names"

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
    fun downloadSeason(bn: Boolean) = if (bn) "সিজন ডাউনলোড" else "Download Season"
    fun downloadAll(bn: Boolean) = if (bn) "সব ডাউনলোড" else "Download All"
    fun downloadMovie(bn: Boolean) = if (bn) "ডাউনলোড" else "Download"
    fun dlWaiting(bn: Boolean) = if (bn) "অপেক্ষা করছে…" else "Waiting…"
    fun dlDownloading(pct: Int, bn: Boolean) = if (bn) "ডাউনলোড হচ্ছে $pct%" else "Downloading $pct%"
    fun dlDone(bn: Boolean) = if (bn) "ডাউনলোড হয়েছে ✓" else "Downloaded ✓"
    fun dlFailed(bn: Boolean) = if (bn) "ব্যর্থ — আবার চেষ্টা করতে ট্যাপ করুন" else "Failed — tap to retry"
    fun dlPaused(bn: Boolean) = if (bn) "থেমে আছে — চালু করতে ট্যাপ করুন" else "Paused — tap to resume"
    fun dlTapPause(bn: Boolean) = if (bn) "থামাতে ট্যাপ করুন" else "tap to pause"
    fun dlTapCancel(bn: Boolean) = if (bn) "বাতিল করতে ট্যাপ করুন" else "tap to cancel"
    fun dlAlready(bn: Boolean) = if (bn) "ইতিমধ্যে ডাউনলোড হয়েছে ✓" else "Already downloaded ✓"
    fun dlChoose(bn: Boolean) = if (bn) "সার্ভার ও কোয়ালিটি বাছুন" else "Choose server & quality"
    fun dlServer(bn: Boolean) = if (bn) "সার্ভার" else "Server"
    fun dlQuality(bn: Boolean) = if (bn) "কোয়ালিটি" else "Quality"
    fun dlStart(bn: Boolean) = if (bn) "ডাউনলোড শুরু করুন" else "Start Download"
    fun dlLoadingLinks(bn: Boolean) = if (bn) "সার্ভার খোঁজা হচ্ছে…" else "Finding servers…"
    fun dlNoLinks(bn: Boolean) = if (bn) "ডাউনলোডের লিংক পাওয়া যায়নি" else "No downloadable links found"
    fun seasonAdding(added: Int, total: Int, cur: String, bn: Boolean) =
        if (bn) "যোগ হচ্ছে $added/$total • $cur" else "Adding $added/$total • $cur"
    fun seasonQueued(n: Int, failed: Int, bn: Boolean) = when {
        bn && failed > 0 -> "${n}টি ডাউনলোডে যোগ হয়েছে, ${failed}টি ব্যর্থ"
        bn -> "${n}টি ডাউনলোডে যোগ হয়েছে"
        failed > 0 -> "$n episode(s) queued, $failed failed"
        else -> "$n episode(s) queued for download"
    }
    fun libraryAdded(bn: Boolean) = if (bn) "Plan to Watch-এ যোগ হয়েছে ✓" else "Added to Plan to Watch ✓"
    fun libraryRemoved(bn: Boolean) = if (bn) "Library থেকে সরানো হয়েছে" else "Removed from Library"
    fun libraryAddFailed(bn: Boolean) = if (bn) "Library-তে যোগ করা যায়নি" else "Could not add to Library"
    fun providerProblem(bn: Boolean) = if (bn) "⚠ এই প্রোভাইডারে সমস্যা আছে" else "⚠ This provider has a problem"

    const val LOAD_MORE = "Load More"
    fun listNone(bn: Boolean) = if (bn) "এই ক্যাটাগরিতে কিছু পাওয়া যায়নি।" else "Nothing found in this category."
    const val CONTINUE_WATCHING = "Continue Watching"
    const val SERIES = "Series"
    const val MOVIES = "Movies"
    const val FEATURED = "Featured"

    fun libraryTitle(bn: Boolean) = if (bn) "লাইব্রেরি" else "Library"
    // (v2.1.29) No MAL/AniList sync exists in the app — the old
    // subtitle promised one. Honest text only.
    fun libraryNote(bn: Boolean) = if (bn) "বুকমার্ক করা সিনেমা/সিরিজ — স্ট্যাটাস অনুযায়ী সাজানো।" else "Bookmarked movies/series — sorted by status."
    fun libEmpty(bn: Boolean) = if (bn) "এই স্ট্যাটাসে কিছু নেই।" else "Nothing with this status yet."
    /** Filter chip labels, keyed by the LIB_FILTERS keys ("watching" / "plantowatch" / "completed"). */
    fun libFilterLabel(key: String, bn: Boolean) = when (key) {
        "watching" -> if (bn) "দেখছি" else "Watching"
        "plantowatch" -> if (bn) "দেখবো" else "Plan to Watch"
        "completed" -> if (bn) "দেখা শেষ" else "Completed"
        else -> key
    }
    /** Library progress line ("Watched • E<n>"): the Bengali wording is NOT in BN_FULL — standard Bengali for "watched". */
    fun watchedLabel(bn: Boolean) = if (bn) "দেখা হয়েছে" else "Watched"
    fun markedWatched(bn: Boolean) = if (bn) "দেখা হয়েছে বলে চিহ্নিত ✓" else "Marked as watched ✓"
    fun loading(bn: Boolean) = if (bn) "লোড হচ্ছে…" else "Loading…"
    fun retry(bn: Boolean) = if (bn) "আবার চেষ্টা করুন" else "Try again"
    fun noProviderSelected(bn: Boolean) = if (bn) "কোনো প্রোভাইডার বাছা হয়নি — আগে একটি প্রোভাইডার চালু করুন।" else "No provider selected — turn a provider on first."
    fun detailsLoadFailed(bn: Boolean) = if (bn) "বিস্তারিত লোড করা যায়নি — আবার চেষ্টা করুন।" else "Could not load details — try again."
    fun recentSearches(bn: Boolean) = if (bn) "সাম্প্রতিক সার্চ" else "Recent searches"
    fun clear(bn: Boolean) = if (bn) "মুছে ফেলুন" else "Clear"
    const val WATCH_HISTORY = "Watch History"
    const val HIST_EMPTY = "এখনো কিছু দেখা হয়নি।"

    const val HOME = "Home"
    const val LIBRARY_TAB = "Library"


    // (v2.1.37) Search-tab Filter (all providers).
    fun filterLabel(bn: Boolean) = if (bn) "ফিল্টার" else "Filter"
    fun filterAllProviders(bn: Boolean) = if (bn) "সব প্রোভাইডারের সব কনটেন্টে খুঁজুন" else "Search all content in all providers"
    fun clearAll(bn: Boolean) = if (bn) "সব মুছুন" else "Clear all"
    fun showResults(bn: Boolean) = if (bn) "ফলাফল দেখুন" else "Show results"
    fun scanningProviders(done: Int, total: Int, bn: Boolean) =
        if (bn) "সব প্রোভাইডারে খোঁজা হচ্ছে… $done/$total শেষ" else "Searching all providers… $done/$total done"
    fun filterDone(n: Int, bn: Boolean) =
        if (bn) "খোঁজা শেষ — ${n}টি ফলাফল" else "Search complete — $n results"
    fun filterNone(bn: Boolean) =
        if (bn) "কোনো প্রোভাইডারেই মিল পাওয়া যায়নি — ফিল্টার বদলে দেখুন।"
        else "No match in any provider — try changing the filter."

    fun seasonLabel(n: Int) = "Season $n"
    fun endOfList(n: Int) = "End of list — $n items"
    fun stoppedAtLimit(n: Int) = "Stopped at the limit — $n items shown"
    fun failuresText(failures: List<Pair<String, String>>): String =
        failures.joinToString(", ") { (p, r) -> "$p ($r)" }
}
