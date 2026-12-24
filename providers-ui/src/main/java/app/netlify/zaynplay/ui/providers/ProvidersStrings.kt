package app.netlify.zaynplay.ui.providers

import app.netlify.zaynplay.ui.home.ZaynI18n

/**
 * (Phase 4) String literals copied from zaynplay-app.html.
 * The v31 pages write Bengali FIRST and translate to English when the
 * app language is not Bengali (v31tr, HTML:13920-13927); the English
 * forms below are the ones the HTML itself uses (explicit ternaries
 * such as `v31Lang() === 'bn' ? 'মুছুন' : 'Delete'`, or the i18n maps).
 * No new wording invented on error paths.
 *
 * `testReasonText` (HTML:5781-5806) is string-for-string, including the
 * leading " — " separators.
 */
object ProvidersStrings {
    fun tr(bn: String, en: String, isBengali: Boolean): String = ZaynI18n.t(en, bn)

    // ---- page titles / subtitles (rProviderList HTML:13029-13081) ----
    fun titleProviders(bn: Boolean) = ZaynI18n.t("Providers", "প্রোভাইডার")
    fun subtitleProviders(bn: Boolean) = tr(
        "প্রোভাইডার ও এক্সটেনশন — প্রথমে রিপো; প্রোভাইডার দেখতে রিপোতে চাপ দিন।",
        "Providers & extensions — repos first; tap a repo to see its providers.",
        bn,
    )
    fun noRepos(bn: Boolean) = tr(
        "কোনো রিপো যোগ করা নেই — উপরে URL বা শর্টকোড দিয়ে যোগ করুন।",
        "No repos added yet — add one above with a URL or shortcode.",
        bn,
    )
    /** (v2.1.27 Fix 6) Repo detail with a category filter that matches
     *  nothing: the repo has providers, just none in this category —
     *  so noRepos ("no repos added") would be a wrong message. */
    fun noProvidersInCategory(bn: Boolean) = tr(
        "এই বিভাগে কোনো প্রোভাইডার নেই।",
        "No providers in this category.",
        bn,
    )
    fun open(bn: Boolean) = ZaynI18n.t("Open", "খুলুন")
    // (v2.1.39 preview) Repositories list + detail.
    fun repositories(bn: Boolean) = ZaynI18n.t("Repositories", "রিপোজিটরি")
    fun settingsProviders(bn: Boolean) = ZaynI18n.t("Settings · Providers", "সেটিংস · প্রোভাইডার")
    fun reposLabel(bn: Boolean) = ZaynI18n.t("REPOS", "রিপো")
    fun providersLabel(bn: Boolean) = ZaynI18n.t("PROVIDERS", "প্রোভাইডার")
    fun onLabel(bn: Boolean) = ZaynI18n.t("ON", "চালু")
    fun addedRepos(bn: Boolean) = ZaynI18n.t("ADDED REPOS", "যোগ করা রিপো")
    fun addRepository(bn: Boolean) = ZaynI18n.t("+ Add Repository", "+ রিপো যোগ করুন")
    fun providersCount(bn: Boolean, n: Int) =
        ZaynI18n.t("\$n providers", "\$arg0 প্রোভাইডার", "n" to (n), "arg0" to (bnNum(n)))
    fun onPill(bn: Boolean, n: Int) = ZaynI18n.t("\$n ON", "\$arg0 চালু", "n" to (n), "arg0" to (bnNum(n)))
    fun searchProviders(bn: Boolean) = ZaynI18n.t("Search providers", "প্রোভাইডার খুঁজুন")
    fun showing(bn: Boolean, n: Int) =
        ZaynI18n.t("Showing \$n providers", "\$arg0টি প্রোভাইডার দেখাচ্ছে", "n" to (n), "arg0" to (bnNum(n)))
    fun edit(bn: Boolean) = ZaynI18n.t("Edit", "এডিট")
    fun save(bn: Boolean) = ZaynI18n.t("Save", "সেভ")
    fun cancel(bn: Boolean) = ZaynI18n.t("Cancel", "বাতিল")
    /** Pretty category label for the strip / row meta. */
    fun categoryLabel(type: String): String = when (type) {
        "TvSeries" -> "TV Series"
        "AsianDrama" -> "Asian Drama"
        "Live" -> "Live TV"
        "Cartoon" -> "Kids"
        "AnimeMovie" -> "Anime Movie"
        "AudioBook" -> "Audio Book"
        "CustomMedia" -> "Custom"
        else -> type
    }
    fun delete(bn: Boolean) = ZaynI18n.t("Delete", "মুছুন")
    fun deleteConfirm(bn: Boolean) = ZaynI18n.t("Tap again — it will be deleted", "আবার চাপুন — মুছে যাবে")
    fun repoDeleted(bn: Boolean) = ZaynI18n.t("Repo deleted", "রিপো মুছে ফেলা হয়েছে")
    fun onCountSuffix(bn: Boolean) = ZaynI18n.t("On", "চালু")

    // ---- add repo (HTML:13072-13077, 14440-14466) ----
    fun addRepoPlaceholder(bn: Boolean) = ZaynI18n.t("Enter a repo link or shortcode…", "repo.json URL বা শর্টকোড")
    fun add(bn: Boolean) = ZaynI18n.t("Add", "যোগ করুন")
    fun repoAddFailed(bn: Boolean) = ZaynI18n.t("Could not add the repo — try again", "রিপো যোগ করা যায়নি — আবার চেষ্টা করুন")
    fun addingRepository(bn: Boolean) = ZaynI18n.t("Adding repository…", "রিপো যোগ হচ্ছে…")
    fun repoAddError(bn: Boolean, code: String?): String = when (code) {
        "repo_not_found" -> tr(
            "এই শর্টকোড বা রিপো পাওয়া যায়নি — বানান দেখে আবার চেষ্টা করুন",
            "That shortcode or repository was not found — check it and try again",
            bn,
        )
        "shortcode_unreachable" -> tr(
            "শর্টকোড সার্ভিস উত্তর দিচ্ছে না — ইন্টারনেট দেখে আবার চেষ্টা করুন",
            "The shortcode service did not answer — check your connection and try again",
            bn,
        )
        "providers_locked" -> tr(
            "এই অ্যাকাউন্টে প্রোভাইডার বন্ধ রাখা আছে",
            "Providers are locked for this account",
            bn,
        )
        "repo_url_not_raw" -> tr(
            "এটা GitHub ওয়েব পেজের লিংক — Raw লিংক বা শর্টকোড দিন",
            "That is a GitHub web-page link — use its Raw link or a shortcode",
            bn,
        )
        "repo_url_malformed" -> tr(
            "Raw লিংকটি অসম্পূর্ণ — branch-সহ পুরো লিংক দিন",
            "That Raw link is incomplete — use the full link including its branch",
            bn,
        )
        "repo_url_not_https" -> tr(
            "রিপোর লিংকটি HTTPS নয় — নিরাপদ Raw লিংক দিন",
            "That repository link is not HTTPS — use the secure Raw link",
            bn,
        )
        else -> repoAddFailed(bn)
    }

    // ---- plugin auto-update + update check (HTML:13072, 14501-14522, 11452-11469) ----
    fun plugAutoUpd(bn: Boolean) = ZaynI18n.t("Plugins update themselves", "প্লাগিন নিজে থেকে আপডেট")
    fun plugAutoUpdDesc(bn: Boolean) = tr(
        "রিপো খুললেই প্লাগিন নিজে নিজে হালনাগাদ হয়",
        "Plugins update on their own when a repo is opened",
        bn,
    )
    fun refresh(bn: Boolean) = ZaynI18n.t("Refresh", "রিফ্রেশ")
    fun refreshing(bn: Boolean) = ZaynI18n.t("Refreshing…", "রিফ্রেশ হচ্ছে…")
    fun update(bn: Boolean) = ZaynI18n.t("Update", "আপডেট")
    fun updating(bn: Boolean) = ZaynI18n.t("Updating…", "আপডেট হচ্ছে…")
    fun repoRefreshDone(bn: Boolean, updated: Int, removed: Int, failed: Int): String {
        val parts = mutableListOf(ZaynI18n.t("Refresh done ✓", "রিফ্রেশ শেষ ✓"))
        if (updated > 0) parts.add(ZaynI18n.t("\$updated updated", "\$updatedটি আপডেট", "updated" to updated))
        if (removed > 0) parts.add(ZaynI18n.t("\$removed removed provider(s) cleared", "\$removedটি সরানো প্রোভাইডার বাদ", "removed" to removed))
        if (failed > 0) parts.add(ZaynI18n.t("\$failed failed — try again", "\$failedটি হয়নি — আবার চেষ্টা করুন", "failed" to failed))
        if (updated == 0 && removed == 0 && failed == 0) parts.add(ZaynI18n.t("everything up to date", "সব হালনাগাদ আছে"))
        return parts.joinToString(" · ")
    }
    /** (v2.9.6) Refresh = repo list only: new plugins appear,
     * removed disappear, nothing downloads. */
    fun repoRefreshResult(bn: Boolean, reposOk: Int, added: Int, removed: Int, failed: Int): String {
        val parts = mutableListOf(ZaynI18n.t("Refresh done ✓", "রিফ্রেশ শেষ ✓"))
        if (added > 0) parts.add(ZaynI18n.t("\$added new provider(s)", "\$addedটি নতুন প্রোভাইডার", "added" to added))
        if (removed > 0) parts.add(ZaynI18n.t("\$removed removed provider(s) cleared", "\$removedটি সরানো প্রোভাইডার বাদ", "removed" to removed))
        if (added == 0 && removed == 0 && failed == 0) parts.add(ZaynI18n.t("provider list unchanged", "তালিকায় কোনো বদল নেই"))
        if (failed > 0) parts.add(ZaynI18n.t("\$failed repo(s) failed — try again", "\$failedটি রিপো হয়নি — আবার চেষ্টা করুন", "failed" to failed))
        return parts.joinToString(" · ")
    }
    /** (v2.9.6) Update = download newer versions of existing
     * ON plugins. Never says "Refresh". */
    fun pluginUpdateResult(bn: Boolean, updated: Int, notUpdated: Int, removed: Int = 0): String {
        // (v2.11.4 H4) The update sweep also reconciles removed
        // providers; that must never be silent in its result.
        val base = pluginUpdateResultBase(bn, updated, notUpdated)
        return if (removed > 0) {
            base + " · " + ZaynI18n.t(
                "\$removed removed provider(s) cleared",
                "\$removedটি সরানো প্রোভাইডার বাদ",
                "removed" to removed,
            )
        } else base
    }
    private fun pluginUpdateResultBase(bn: Boolean, updated: Int, notUpdated: Int): String = when {
        updated > 0 && notUpdated > 0 -> ZaynI18n.t(
            "Update done ✓ · \$updated plugin(s) updated · \$notUpdated not updated",
            "আপডেট শেষ ✓ · \$updatedটি প্লাগিন আপডেট হয়েছে · \$notUpdatedটি হয়নি",
            "updated" to updated, "notUpdated" to notUpdated,
        )
        updated > 0 -> ZaynI18n.t(
            "Update done ✓ · \$updated plugin(s) updated",
            "আপডেট শেষ ✓ · \$updatedটি প্লাগিন আপডেট হয়েছে",
            "updated" to updated,
        )
        notUpdated > 0 -> ZaynI18n.t(
            "Update finished · \$notUpdated plugin(s) not updated — try again",
            "আপডেট শেষ · \$notUpdatedটি প্লাগিন আপডেট হয়নি — আবার চেষ্টা করুন",
            "notUpdated" to notUpdated,
        )
        else -> ZaynI18n.t("Update done ✓ · all plugins up to date", "আপডেট শেষ ✓ · সব প্লাগিন হালনাগাদ আছে")
    }
    fun pluginUpdateDone(bn: Boolean, n: Int) = ZaynI18n.t("Update done — \$n repos/plugins updated ✓", "আপডেট শেষ — \$arg0টি রিপো/প্লাগিন্স আপডেট হয়েছে ✓", "n" to (n), "arg0" to (bnNum(n)))
    fun pluginUpdateNone(bn: Boolean) = ZaynI18n.t("Everything is up to date ✓", "সব আপডেট করা আছে ✓")
    fun pluginUpdateFailed(bn: Boolean, n: Int) = ZaynI18n.t("\$n could not be updated — will retry later", "\$n টি আপডেট করা যায়নি — পরে আবার চেষ্টা হবে", "n" to (n))
    fun pluginUpdateDoneFailed(bn: Boolean, done: Int, failed: Int) = ZaynI18n.t("\$done updated, \$failed could not be updated", "\$done টি আপডেট হয়েছে, \$failed টি করা যায়নি", "done" to (done), "failed" to (failed))

    // ---- Test All (HTML:13077-13122, 13421-13470, 14569-14572) ----
    fun testAll(bn: Boolean) = ZaynI18n.t("Test all", "সব পরীক্ষা করুন")
    fun testAllRepos(bn: Boolean) = ZaynI18n.t("Test all repos", "সব রিপো পরীক্ষা করুন")
    fun testing(bn: Boolean) = ZaynI18n.t("Testing…", "পরীক্ষা চলছে…")
    fun testAllDone(bn: Boolean, pass: Int, total: Int) = ZaynI18n.t("Testing done — \$pass/\$total passed", "পরীক্ষা শেষ — \$arg0/\$arg1 পাস", "pass" to (pass), "total" to (total), "arg0" to (bnNum(pass)), "arg1" to (bnNum(total)))
    fun testAllCancelled(bn: Boolean, done: Int, total: Int, pass: Int) = ZaynI18n.t("Testing cancelled — \$done/\$total tested, \$pass passed", "পরীক্ষা বাতিল — \$arg0/\$arg1 পরীক্ষা হয়েছে, \$arg2 পাস", "done" to (done), "total" to (total), "pass" to (pass), "arg0" to (bnNum(done)), "arg1" to (bnNum(total)), "arg2" to (bnNum(pass)))
    fun test(bn: Boolean) = ZaynI18n.t("Test", "পরীক্ষা")
    fun testLoadedPluginOnly(bn: Boolean, name: String) =
        ZaynI18n.t("✓ \$name — loaded, adds repos", "✓ \$name — লোড হয়েছে, সব রিপো যোগ করে", "name" to (name))
    fun testFailed(bn: Boolean, name: String) =
        ZaynI18n.t("✗ \$name — could not be tested", "✗ \$name — পরীক্ষা করা যায়নি", "name" to (name))

    // ---- repo detail (HTML:13237-13334) ----
    fun repoNotFound(bn: Boolean) = ZaynI18n.t("Repo not found.", "রিপোটি পাওয়া যায়নি।")
    fun loadingProviders(bn: Boolean) = ZaynI18n.t("Loading providers…", "প্রোভাইডার লোড হচ্ছে…")
    fun all(bn: Boolean) = ZaynI18n.t("All", "সব")
    // (v2.1.39) Repo-detail bulk options, above the category strip.
    fun allProvidersOn(bn: Boolean) = ZaynI18n.t("All providers ON", "সব প্রোভাইডার চালু")
    fun allProvidersOff(bn: Boolean) = ZaynI18n.t("All providers OFF", "সব প্রোভাইডার বন্ধ")
    fun turningAllOn(bn: Boolean) = ZaynI18n.t("Turning all on…", "সব চালু হচ্ছে…")
    fun turningAllOff(bn: Boolean) = ZaynI18n.t("Turning all off…", "সব বন্ধ হচ্ছে…")
    fun allProvidersOnDone(bn: Boolean) =
        ZaynI18n.t("All providers in this repo are ON ✓", "এই রিপোর সব প্রোভাইডার চালু হয়েছে ✓")
    fun allProvidersOffDone(bn: Boolean) =
        ZaynI18n.t("All providers in this repo are OFF ✓", "এই রিপোর সব প্রোভাইডার বন্ধ হয়েছে ✓")
    fun allProvidersPartial(bn: Boolean, failed: Int) = ZaynI18n.t("\$failed providers could not be changed — try again", "\$arg0টি প্রোভাইডার বদলানো যায়নি — আবার চেষ্টা করুন", "failed" to (failed), "arg0" to (bnNum(failed)))
    fun dragToArrange(bn: Boolean) = ZaynI18n.t("Drag to arrange", "টেনে সাজান")
    fun autoOff(bn: Boolean) = ZaynI18n.t("Auto-off", "অটো-অফ")
    fun addSite(bn: Boolean) = ZaynI18n.t("Add site", "সাইট যোগ করুন")
    fun removeSite(bn: Boolean) = ZaynI18n.t("Remove", "বাদ দিন")
    fun siteRemoved(bn: Boolean, name: String) =
        ZaynI18n.t("“\$name” removed", "“\$name” বাদ দেওয়া হয়েছে", "name" to (name))

    // ---- provider test chips (HTML:13278-13300) ----
    fun chipLoad(bn: Boolean) = ZaynI18n.t("Load", "লোড")
    fun chipContent(bn: Boolean) = ZaynI18n.t("Content", "কনটেন্ট")
    fun chipVideo(bn: Boolean) = ZaynI18n.t("Video", "ভিডিও")

    // ---- add site form (HTML:13335-13420) ----
    fun chooseProvider(bn: Boolean) = ZaynI18n.t("— Choose a provider —", "— প্রোভাইডার বাছুন —")
    fun siteName(bn: Boolean) = ZaynI18n.t("Site name", "সাইটের নাম")
    fun siteUrl(bn: Boolean) = ZaynI18n.t("Site URL", "সাইটের URL")
    fun language(bn: Boolean) = ZaynI18n.t("Language", "ভাষা")
    fun siteAdded(bn: Boolean) = ZaynI18n.t("Site added ✓", "সাইট যোগ হয়েছে ✓")
    fun pickProviderFirst(bn: Boolean) = ZaynI18n.t("Choose a provider first.", "আগে একটি প্রোভাইডার বাছুন।")
    fun enterSiteName(bn: Boolean) = ZaynI18n.t("Enter the site name.", "সাইটের নাম লিখুন।")
    fun enterValidUrl(bn: Boolean) = tr(
        "ঠিকমতো URL দিন — https:// দিয়ে শুরু হতে হবে।",
        "Enter a valid URL — it must start with https://.",
        bn,
    )

    // ---- extensions summary (HTML:13123-13142) ----
    fun extensions(bn: Boolean) = ZaynI18n.t("Extensions", "এক্সটেনশন")
    fun downloaded(bn: Boolean) = ZaynI18n.t("Downloaded", "ডাউনলোড করা")
    fun inactive(bn: Boolean) = ZaynI18n.t("Off", "নিষ্ক্রিয়")

    // ---- provider toggle toasts (HTML:11208-11224, 14859-14867) ----
    fun providerAutoOff(bn: Boolean, name: String) =
        ZaynI18n.t("\$name is not working — auto-turned off", "\$name কাজ করছে না — অটো-অফ করা হয়েছে", "name" to (name))
    fun providerAutoOn(bn: Boolean, name: String) =
        ZaynI18n.t("\$name is working again — auto-turned on ✓", "\$name আবার কাজ করছে — অটো-অন হয়েছে ✓", "name" to (name))
    fun providerDown(bn: Boolean) = ZaynI18n.t("That provider is currently down", "That provider is currently down")

    // ---- generic ----
    fun back(bn: Boolean) = ZaynI18n.t("Back", "পেছনে")
    fun settings(bn: Boolean) = ZaynI18n.t("Settings", "সেটিংস")
    fun home(bn: Boolean) = ZaynI18n.t("Home", "হোম")
    fun loading(bn: Boolean) = ZaynI18n.t("Loading…", "লোড হচ্ছে…")
    fun retry(bn: Boolean) = ZaynI18n.t("Try again", "আবার চেষ্টা করুন")
    fun loadFailed(bn: Boolean) = ZaynI18n.t("Could not load — try again", "লোড করা যায়নি — আবার চেষ্টা করুন")

    /** Bengali digits (bnNum in JS). */
    fun bnNum(n: Int): String {
        val digits = "০১২৩৪৫৬৭৮৯"
        return n.toString().map { c -> if (c in '0'..'9') digits[c - '0'] else c }.joinToString("")
    }

    /** testReasonText (HTML:5781-5806) — string-for-string, leading " — " kept. */
    fun testReasonText(code: String?): String = when (code) {
        "offline" -> " — no internet"
        "download_failed" -> " — download failed"
        "download_empty" -> " — empty file received"
        "download_incomplete" -> " — download incomplete"
        "hash_mismatch" -> " — file check failed"
        "download_io" -> " — file could not be saved"
        "dex_writable" -> " — phone would not load the file"
        "load_class_missing" -> " — file is broken"
        "load_failed" -> " — load failed"
        "plugin_only" -> " — adds repos, no video"
        "load_no_api" -> " — loaded, no provider registered"
        "load_no_manifest" -> " — file is missing its manifest"
        "bad_zip" -> " — file is damaged"
        "file_missing" -> " — file not found"
        "bad_manifest" -> " — file info is wrong"
        "timeout" -> " — timed out"
        "network_error" -> " — network problem"
        "no_content" -> " — no content found"
        "no_links" -> " — no video links found"
        "provider_not_found" -> " — provider not found"
        "provider_down" -> " — provider is down"
        "repo_not_found" -> " — repo not found"
        "engine_not_ready" -> " — engine not ready"
        else -> if (code.isNullOrBlank()) "" else " — $code"
    }
}
