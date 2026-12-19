package app.netlify.zaynplay.ui.browse

import app.netlify.zaynplay.ui.home.ZaynI18n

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
    val SEARCH_TITLE: String get() = ZaynI18n.t("Search")
    fun searchHint(bn: Boolean) = ZaynI18n.t("Movies, series, genres…", "সিনেমা, সিরিজ, ধরন…")
    fun psearchHint(bn: Boolean) = ZaynI18n.t("Search in this provider…", "এই প্রোভাইডারে খুঁজুন…")
    fun searchNote(bn: Boolean) = ZaynI18n.t("All providers are searched together…", "সার্চে সব প্রোভাইডার একসাথে খোঁজা হয়…")
    fun crossToProvider(name: String, bn: Boolean) = ZaynI18n.t("Search only in \$name → Provider Search", "শুধু \$name-এর ভেতরে খুঁজুন → Provider Search", "name" to (name))
    fun crossToGlobal(bn: Boolean) = ZaynI18n.t("Want to search all providers → Global Search", "সব প্রোভাইডারে খুঁজতে চাই → Global Search")
    fun popularSearches(bn: Boolean) = ZaynI18n.t("Popular Searches", "জনপ্রিয় সার্চ")
    fun noResult(bn: Boolean) = ZaynI18n.t("Nothing found — try a different name.", "কিছু পাওয়া যায়নি — অন্য নামে খুঁজে দেখুন।")
    fun psearchNone(bn: Boolean) = ZaynI18n.t("Nothing found in this provider — try Global Search.", "এই প্রোভাইডারে কিছু পাওয়া যায়নি — Global Search-এ খুঁজে দেখুন।")
    fun searchTimeout(bn: Boolean) = ZaynI18n.t("Search timed out — showing local results.", "সার্চের সময় শেষ হয়েছে — স্থানীয় ফলাফল দেখানো হচ্ছে।")
    fun partialPrefix(bn: Boolean) = ZaynI18n.t("Partial results — ", "আংশিক ফলাফল — ")
    fun notAttempted(n: Int, names: String, bn: Boolean) = ZaynI18n.t("\$n providers were not searched: \$names", "\$arg0টি প্রোভাইডার খোঁজা হয়নি: \$names", "n" to (n), "names" to (names), "arg0" to (n))

    val LOADING: String get() = ZaynI18n.t("Loading…")
    val LOADING_DESC: String get() = ZaynI18n.t("Loading description…")
    val NO_DESC: String get() = ZaynI18n.t("No description from this provider.")
    val NO_EPISODES: String get() = ZaynI18n.t("No episode list from this provider.")
    val NO_CAST: String get() = ZaynI18n.t("No cast info from this provider.")
    val READ_MORE: String get() = ZaynI18n.t("Read more")
    val READ_LESS: String get() = ZaynI18n.t("Read less")
    val ALL_SEASONS: String get() = ZaynI18n.t("All seasons")
    val OTHER_EPISODES: String get() = ZaynI18n.t("Other episodes")
    val EPISODES: String get() = ZaynI18n.t("Episodes")
    val TRAILER_FAILED: String get() = ZaynI18n.t("Trailer couldn't be loaded")
    val DOWNLOAD_STARTED: String get() = ZaynI18n.t("Download started")
    val DOWNLOAD_FAILED: String get() = ZaynI18n.t("Could not start download")
    fun downloadSeason(bn: Boolean) = ZaynI18n.t("Download Season", "সিজন ডাউনলোড")
    fun downloadAll(bn: Boolean) = ZaynI18n.t("Download All", "সব ডাউনলোড")
    fun downloadMovie(bn: Boolean) = ZaynI18n.t("Download", "ডাউনলোড")
    fun dlWaiting(bn: Boolean) = ZaynI18n.t("Waiting…", "অপেক্ষা করছে…")
    fun dlDownloading(pct: Int, bn: Boolean) = ZaynI18n.t("Downloading \$pct%", "ডাউনলোড হচ্ছে \$pct%", "pct" to (pct))
    fun dlDone(bn: Boolean) = ZaynI18n.t("Downloaded ✓", "ডাউনলোড হয়েছে ✓")
    fun dlFailed(bn: Boolean) = ZaynI18n.t("Failed — tap to retry", "ব্যর্থ — আবার চেষ্টা করতে ট্যাপ করুন")
    fun dlPaused(bn: Boolean) = ZaynI18n.t("Paused — tap to resume", "থেমে আছে — চালু করতে ট্যাপ করুন")
    fun dlTapPause(bn: Boolean) = ZaynI18n.t("tap to pause", "থামাতে ট্যাপ করুন")
    fun dlTapCancel(bn: Boolean) = ZaynI18n.t("tap to cancel", "বাতিল করতে ট্যাপ করুন")
    fun dlAlready(bn: Boolean) = ZaynI18n.t("Already downloaded ✓", "ইতিমধ্যে ডাউনলোড হয়েছে ✓")
    fun dlChoose(bn: Boolean) = ZaynI18n.t("Choose server & quality", "সার্ভার ও কোয়ালিটি বাছুন")
    fun dlServer(bn: Boolean) = ZaynI18n.t("Server", "সার্ভার")
    fun dlQuality(bn: Boolean) = ZaynI18n.t("Quality", "কোয়ালিটি")
    fun dlStart(bn: Boolean) = ZaynI18n.t("Start Download", "ডাউনলোড শুরু করুন")
    fun dlLoadingLinks(bn: Boolean) = ZaynI18n.t("Finding servers…", "সার্ভার খোঁজা হচ্ছে…")
    fun dlNoLinks(bn: Boolean) = ZaynI18n.t("No downloadable links found", "ডাউনলোডের লিংক পাওয়া যায়নি")
    fun seasonAdding(added: Int, total: Int, cur: String, bn: Boolean) =
        ZaynI18n.t("Adding \$added/\$total • \$cur", "যোগ হচ্ছে \$added/\$total • \$cur", "added" to (added), "total" to (total), "cur" to (cur))
    fun seasonQueued(n: Int, failed: Int, bn: Boolean) = if (failed > 0)
        ZaynI18n.t("\$n episode(s) queued, \$failed failed", "\${n}টি ডাউনলোডে যোগ হয়েছে, \${failed}টি ব্যর্থ", "n" to n, "failed" to failed)
    else
        ZaynI18n.t("\$n episode(s) queued for download", "\${n}টি ডাউনলোডে যোগ হয়েছে", "n" to n)
    fun libraryAdded(bn: Boolean) = ZaynI18n.t("Added to Plan to Watch ✓", "Plan to Watch-এ যোগ হয়েছে ✓")
    fun libraryRemoved(bn: Boolean) = ZaynI18n.t("Removed from Library", "Library থেকে সরানো হয়েছে")
    fun libraryAddFailed(bn: Boolean) = ZaynI18n.t("Could not add to Library", "Library-তে যোগ করা যায়নি")
    fun providerProblem(bn: Boolean) = ZaynI18n.t("⚠ This provider has a problem", "⚠ এই প্রোভাইডারে সমস্যা আছে")

    val LOAD_MORE: String get() = ZaynI18n.t("Load More")
    fun listNone(bn: Boolean) = ZaynI18n.t("Nothing found in this category.", "এই ক্যাটাগরিতে কিছু পাওয়া যায়নি।")
    val CONTINUE_WATCHING: String get() = ZaynI18n.t("Continue Watching")
    val SERIES: String get() = ZaynI18n.t("Series")
    val MOVIES: String get() = ZaynI18n.t("Movies")
    val FEATURED: String get() = ZaynI18n.t("Featured")

    fun libraryTitle(bn: Boolean) = ZaynI18n.t("Library", "লাইব্রেরি")
    // (v2.1.29) No MAL/AniList sync exists in the app — the old
    // subtitle promised one. Honest text only.
    fun libraryNote(bn: Boolean) = ZaynI18n.t("Bookmarked movies/series — sorted by status.", "বুকমার্ক করা সিনেমা/সিরিজ — স্ট্যাটাস অনুযায়ী সাজানো।")
    fun libEmpty(bn: Boolean) = ZaynI18n.t("Nothing with this status yet.", "এই স্ট্যাটাসে কিছু নেই।")
    /** Filter chip labels, keyed by the LIB_FILTERS keys ("watching" / "plantowatch" / "completed"). */
    fun libFilterLabel(key: String, bn: Boolean) = when (key) {
        "watching" -> ZaynI18n.t("Watching", "দেখছি")
        "plantowatch" -> ZaynI18n.t("Plan to Watch", "দেখবো")
        "completed" -> ZaynI18n.t("Completed", "দেখা শেষ")
        else -> key
    }
    /** Library progress line ("Watched • E<n>"): the Bengali wording is NOT in BN_FULL — standard Bengali for "watched". */
    fun watchedLabel(bn: Boolean) = ZaynI18n.t("Watched", "দেখা হয়েছে")
    fun markedWatched(bn: Boolean) = ZaynI18n.t("Marked as watched ✓", "দেখা হয়েছে বলে চিহ্নিত ✓")
    fun loading(bn: Boolean) = ZaynI18n.t("Loading…", "লোড হচ্ছে…")
    fun retry(bn: Boolean) = ZaynI18n.t("Try again", "আবার চেষ্টা করুন")
    fun noProviderSelected(bn: Boolean) = ZaynI18n.t("No provider selected — turn a provider on first.", "কোনো প্রোভাইডার বাছা হয়নি — আগে একটি প্রোভাইডার চালু করুন।")
    fun detailsLoadFailed(bn: Boolean) = ZaynI18n.t("Could not load details — try again.", "বিস্তারিত লোড করা যায়নি — আবার চেষ্টা করুন।")
    fun recentSearches(bn: Boolean) = ZaynI18n.t("Recent searches", "সাম্প্রতিক সার্চ")
    fun clear(bn: Boolean) = ZaynI18n.t("Clear", "মুছে ফেলুন")
    val WATCH_HISTORY: String get() = ZaynI18n.t("Watch History")
    val HIST_EMPTY: String get() = ZaynI18n.t("Nothing watched yet.", "এখনো কিছু দেখা হয়নি।")

    val HOME: String get() = ZaynI18n.t("Home")
    val LIBRARY_TAB: String get() = ZaynI18n.t("Library")


    // (v2.1.37) Search-tab Filter (all providers).
    fun filterLabel(bn: Boolean) = ZaynI18n.t("Filter", "ফিল্টার")
    fun filterAllProviders(bn: Boolean) = ZaynI18n.t("Search all content in all providers", "সব প্রোভাইডারের সব কনটেন্টে খুঁজুন")
    fun clearAll(bn: Boolean) = ZaynI18n.t("Clear all", "সব মুছুন")
    fun showResults(bn: Boolean) = ZaynI18n.t("Show results", "ফলাফল দেখুন")
    fun scanningProviders(done: Int, total: Int, bn: Boolean) =
        ZaynI18n.t("Searching all providers… \$done/\$total done", "সব প্রোভাইডারে খোঁজা হচ্ছে… \$done/\$total শেষ", "done" to (done), "total" to (total))
    fun filterDone(n: Int, bn: Boolean) =
        ZaynI18n.t("Search complete — \$n results", "খোঁজা শেষ — \$arg0টি ফলাফল", "n" to (n), "arg0" to (n))
    fun filterNone(bn: Boolean) =
        ZaynI18n.t("No match in any provider — try changing the filter.", "কোনো প্রোভাইডারেই মিল পাওয়া যায়নি — ফিল্টার বদলে দেখুন।")

    fun seasonLabel(n: Int) = ZaynI18n.t("Season \$n", "সিজন \$n", "n" to n)
    fun endOfList(n: Int) = ZaynI18n.t("End of list — \$n items", "তালিকার শেষ — \$arg0টি আইটেম", "n" to n, "arg0" to n)
    fun stoppedAtLimit(n: Int) = ZaynI18n.t("Stopped at the limit — \$n items shown", "সীমায় থেমেছে — \$arg0টি আইটেম দেখানো হয়েছে", "n" to n, "arg0" to n)
    fun failuresText(failures: List<Pair<String, String>>): String =
        failures.joinToString(", ") { (p, r) -> "$p ($r)" }
}
