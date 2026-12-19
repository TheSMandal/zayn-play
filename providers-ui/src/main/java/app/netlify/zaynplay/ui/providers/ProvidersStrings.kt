package app.netlify.zaynplay.ui.providers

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
    fun tr(bn: String, en: String, isBengali: Boolean): String = if (isBengali) bn else en

    // ---- page titles / subtitles (rProviderList HTML:13029-13081) ----
    fun titleProviders(bn: Boolean) = tr("প্রোভাইডার", "Providers", bn)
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
    fun open(bn: Boolean) = tr("খুলুন", "Open", bn)
    // (v2.1.39 preview) Repositories list + detail.
    fun repositories(bn: Boolean) = tr("রিপোজিটরি", "Repositories", bn)
    fun settingsProviders(bn: Boolean) = tr("সেটিংস · প্রোভাইডার", "Settings · Providers", bn)
    fun reposLabel(bn: Boolean) = tr("রিপো", "REPOS", bn)
    fun providersLabel(bn: Boolean) = tr("প্রোভাইডার", "PROVIDERS", bn)
    fun onLabel(bn: Boolean) = tr("চালু", "ON", bn)
    fun addedRepos(bn: Boolean) = tr("যোগ করা রিপো", "ADDED REPOS", bn)
    fun addRepository(bn: Boolean) = tr("+ রিপো যোগ করুন", "+ Add Repository", bn)
    fun providersCount(bn: Boolean, n: Int) =
        if (bn) "${bnNum(n)} প্রোভাইডার" else "$n providers"
    fun onPill(bn: Boolean, n: Int) = if (bn) "${bnNum(n)} চালু" else "$n ON"
    fun searchProviders(bn: Boolean) = tr("প্রোভাইডার খুঁজুন", "Search providers", bn)
    fun showing(bn: Boolean, n: Int) =
        if (bn) "${bnNum(n)}টি প্রোভাইডার দেখাচ্ছে" else "Showing $n providers"
    fun edit(bn: Boolean) = tr("এডিট", "Edit", bn)
    fun save(bn: Boolean) = tr("সেভ", "Save", bn)
    fun cancel(bn: Boolean) = tr("বাতিল", "Cancel", bn)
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
    fun delete(bn: Boolean) = tr("মুছুন", "Delete", bn)
    fun deleteConfirm(bn: Boolean) = tr("আবার চাপুন — মুছে যাবে", "Tap again — it will be deleted", bn)
    fun repoDeleted(bn: Boolean) = tr("রিপো মুছে ফেলা হয়েছে", "Repo deleted", bn)
    fun onCountSuffix(bn: Boolean) = tr("চালু", "On", bn)

    // ---- add repo (HTML:13072-13077, 14440-14466) ----
    fun addRepoPlaceholder(bn: Boolean) = tr("repo.json URL বা শর্টকোড", "Enter a repo link or shortcode…", bn)
    fun add(bn: Boolean) = tr("যোগ করুন", "Add", bn)
    fun repoAddFailed(bn: Boolean) = tr("রিপো যোগ করা যায়নি — আবার চেষ্টা করুন", "Could not add the repo — try again", bn)
    fun addingRepository(bn: Boolean) = tr("রিপো যোগ হচ্ছে…", "Adding repository…", bn)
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
    fun plugAutoUpd(bn: Boolean) = tr("প্লাগিন নিজে থেকে আপডেট", "Plugins update themselves", bn)
    fun plugAutoUpdDesc(bn: Boolean) = tr(
        "রিপো খুললেই প্লাগিন নিজে নিজে হালনাগাদ হয়",
        "Plugins update on their own when a repo is opened",
        bn,
    )
    fun refresh(bn: Boolean) = tr("রিফ্রেশ", "Refresh", bn)
    fun refreshing(bn: Boolean) = tr("রিফ্রেশ হচ্ছে…", "Refreshing…", bn)
    fun update(bn: Boolean) = tr("আপডেট", "Update", bn)
    fun updating(bn: Boolean) = tr("আপডেট হচ্ছে…", "Updating…", bn)
    fun repoRefreshDone(bn: Boolean, updated: Int, removed: Int, failed: Int): String {
        val parts = mutableListOf<String>()
        if (bn) {
            parts.add("রিফ্রেশ শেষ ✓")
            if (updated > 0) parts.add("${bnNum(updated)}টি আপডেট")
            if (removed > 0) parts.add("${bnNum(removed)}টি সরানো প্রোভাইডার বাদ")
            if (failed > 0) parts.add("${bnNum(failed)}টি হয়নি — আবার চেষ্টা করুন")
            if (updated == 0 && removed == 0 && failed == 0) parts.add("সব হালনাগাদ আছে")
        } else {
            parts.add("Refresh done ✓")
            if (updated > 0) parts.add("$updated updated")
            if (removed > 0) parts.add("$removed removed provider(s) cleared")
            if (failed > 0) parts.add("$failed failed — try again")
            if (updated == 0 && removed == 0 && failed == 0) parts.add("everything up to date")
        }
        return parts.joinToString(" · ")
    }
    /** (v2.9.6) Refresh = repo list only: new plugins appear,
     * removed disappear, nothing downloads. */
    fun repoRefreshResult(bn: Boolean, reposOk: Int, added: Int, removed: Int, failed: Int): String {
        val parts = mutableListOf<String>()
        if (bn) {
            parts.add("রিফ্রেশ শেষ ✓")
            if (added > 0) parts.add("${bnNum(added)}টি নতুন প্রোভাইডার")
            if (removed > 0) parts.add("${bnNum(removed)}টি সরানো প্রোভাইডার বাদ")
            if (added == 0 && removed == 0 && failed == 0) parts.add("তালিকায় কোনো বদল নেই")
            if (failed > 0) parts.add("${bnNum(failed)}টি রিপো হয়নি — আবার চেষ্টা করুন")
        } else {
            parts.add("Refresh done ✓")
            if (added > 0) parts.add("$added new provider(s)")
            if (removed > 0) parts.add("$removed removed provider(s) cleared")
            if (added == 0 && removed == 0 && failed == 0) parts.add("provider list unchanged")
            if (failed > 0) parts.add("$failed repo(s) failed — try again")
        }
        return parts.joinToString(" · ")
    }
    /** (v2.9.6) Update = download newer versions of existing
     * ON plugins. Never says "Refresh". */
    fun pluginUpdateResult(bn: Boolean, updated: Int, notUpdated: Int): String {
        return if (bn) {
            when {
                updated > 0 && notUpdated > 0 ->
                    "আপডেট শেষ ✓ · ${bnNum(updated)}টি প্লাগিন আপডেট হয়েছে · ${bnNum(notUpdated)}টি হয়নি"
                updated > 0 -> "আপডেট শেষ ✓ · ${bnNum(updated)}টি প্লাগিন আপডেট হয়েছে"
                notUpdated > 0 -> "আপডেট শেষ · ${bnNum(notUpdated)}টি প্লাগিন আপডেট হয়নি — আবার চেষ্টা করুন"
                else -> "আপডেট শেষ ✓ · সব প্লাগিন হালনাগাদ আছে"
            }
        } else {
            when {
                updated > 0 && notUpdated > 0 ->
                    "Update done ✓ · $updated plugin(s) updated · $notUpdated not updated"
                updated > 0 -> "Update done ✓ · $updated plugin(s) updated"
                notUpdated > 0 -> "Update finished · $notUpdated plugin(s) not updated — try again"
                else -> "Update done ✓ · all plugins up to date"
            }
        }
    }
    fun pluginUpdateDone(bn: Boolean, n: Int) = if (bn) {
        "আপডেট শেষ — ${bnNum(n)}টি রিপো/প্লাগিন্স আপডেট হয়েছে ✓"
    } else {
        "Update done — $n repos/plugins updated ✓"
    }
    fun pluginUpdateNone(bn: Boolean) = tr("সব আপডেট করা আছে ✓", "Everything is up to date ✓", bn)
    fun pluginUpdateFailed(bn: Boolean, n: Int) = if (bn) {
        "$n টি আপডেট করা যায়নি — পরে আবার চেষ্টা হবে"
    } else {
        "$n could not be updated — will retry later"
    }
    fun pluginUpdateDoneFailed(bn: Boolean, done: Int, failed: Int) = if (bn) {
        "$done টি আপডেট হয়েছে, $failed টি করা যায়নি"
    } else {
        "$done updated, $failed could not be updated"
    }

    // ---- Test All (HTML:13077-13122, 13421-13470, 14569-14572) ----
    fun testAll(bn: Boolean) = tr("সব পরীক্ষা করুন", "Test all", bn)
    fun testAllRepos(bn: Boolean) = tr("সব রিপো পরীক্ষা করুন", "Test all repos", bn)
    fun testing(bn: Boolean) = tr("পরীক্ষা চলছে…", "Testing…", bn)
    fun testAllDone(bn: Boolean, pass: Int, total: Int) = if (bn) {
        "পরীক্ষা শেষ — ${bnNum(pass)}/${bnNum(total)} পাস"
    } else {
        "Testing done — $pass/$total passed"
    }
    fun testAllCancelled(bn: Boolean, done: Int, total: Int, pass: Int) = if (bn) {
        "পরীক্ষা বাতিল — ${bnNum(done)}/${bnNum(total)} পরীক্ষা হয়েছে, ${bnNum(pass)} পাস"
    } else {
        "Testing cancelled — $done/$total tested, $pass passed"
    }
    fun test(bn: Boolean) = tr("পরীক্ষা", "Test", bn)
    fun testLoadedPluginOnly(bn: Boolean, name: String) =
        if (bn) "✓ $name — লোড হয়েছে, সব রিপো যোগ করে" else "✓ $name — loaded, adds repos"
    fun testFailed(bn: Boolean, name: String) =
        if (bn) "✗ $name — পরীক্ষা করা যায়নি" else "✗ $name — could not be tested"

    // ---- repo detail (HTML:13237-13334) ----
    fun repoNotFound(bn: Boolean) = tr("রিপোটি পাওয়া যায়নি।", "Repo not found.", bn)
    fun loadingProviders(bn: Boolean) = tr("প্রোভাইডার লোড হচ্ছে…", "Loading providers…", bn)
    fun all(bn: Boolean) = tr("সব", "All", bn)
    // (v2.1.39) Repo-detail bulk options, above the category strip.
    fun allProvidersOn(bn: Boolean) = tr("সব প্রোভাইডার চালু", "All providers ON", bn)
    fun allProvidersOff(bn: Boolean) = tr("সব প্রোভাইডার বন্ধ", "All providers OFF", bn)
    fun turningAllOn(bn: Boolean) = tr("সব চালু হচ্ছে…", "Turning all on…", bn)
    fun turningAllOff(bn: Boolean) = tr("সব বন্ধ হচ্ছে…", "Turning all off…", bn)
    fun allProvidersOnDone(bn: Boolean) =
        tr("এই রিপোর সব প্রোভাইডার চালু হয়েছে ✓", "All providers in this repo are ON ✓", bn)
    fun allProvidersOffDone(bn: Boolean) =
        tr("এই রিপোর সব প্রোভাইডার বন্ধ হয়েছে ✓", "All providers in this repo are OFF ✓", bn)
    fun allProvidersPartial(bn: Boolean, failed: Int) = if (bn) {
        "${bnNum(failed)}টি প্রোভাইডার বদলানো যায়নি — আবার চেষ্টা করুন"
    } else {
        "$failed providers could not be changed — try again"
    }
    fun dragToArrange(bn: Boolean) = tr("টেনে সাজান", "Drag to arrange", bn)
    fun autoOff(bn: Boolean) = tr("অটো-অফ", "Auto-off", bn)
    fun addSite(bn: Boolean) = tr("সাইট যোগ করুন", "Add site", bn)
    fun removeSite(bn: Boolean) = tr("বাদ দিন", "Remove", bn)
    fun siteRemoved(bn: Boolean, name: String) =
        if (bn) "“$name” বাদ দেওয়া হয়েছে" else "“$name” removed"

    // ---- provider test chips (HTML:13278-13300) ----
    fun chipLoad(bn: Boolean) = tr("লোড", "Load", bn)
    fun chipContent(bn: Boolean) = tr("কনটেন্ট", "Content", bn)
    fun chipVideo(bn: Boolean) = tr("ভিডিও", "Video", bn)

    // ---- add site form (HTML:13335-13420) ----
    fun chooseProvider(bn: Boolean) = tr("— প্রোভাইডার বাছুন —", "— Choose a provider —", bn)
    fun siteName(bn: Boolean) = tr("সাইটের নাম", "Site name", bn)
    fun siteUrl(bn: Boolean) = tr("সাইটের URL", "Site URL", bn)
    fun language(bn: Boolean) = tr("ভাষা", "Language", bn)
    fun siteAdded(bn: Boolean) = tr("সাইট যোগ হয়েছে ✓", "Site added ✓", bn)
    fun pickProviderFirst(bn: Boolean) = tr("আগে একটি প্রোভাইডার বাছুন।", "Choose a provider first.", bn)
    fun enterSiteName(bn: Boolean) = tr("সাইটের নাম লিখুন।", "Enter the site name.", bn)
    fun enterValidUrl(bn: Boolean) = tr(
        "ঠিকমতো URL দিন — https:// দিয়ে শুরু হতে হবে।",
        "Enter a valid URL — it must start with https://.",
        bn,
    )

    // ---- extensions summary (HTML:13123-13142) ----
    fun extensions(bn: Boolean) = tr("এক্সটেনশন", "Extensions", bn)
    fun downloaded(bn: Boolean) = tr("ডাউনলোড করা", "Downloaded", bn)
    fun inactive(bn: Boolean) = tr("নিষ্ক্রিয়", "Off", bn)

    // ---- provider toggle toasts (HTML:11208-11224, 14859-14867) ----
    fun providerAutoOff(bn: Boolean, name: String) =
        if (bn) "$name কাজ করছে না — অটো-অফ করা হয়েছে" else "$name is not working — auto-turned off"
    fun providerAutoOn(bn: Boolean, name: String) =
        if (bn) "$name আবার কাজ করছে — অটো-অন হয়েছে ✓" else "$name is working again — auto-turned on ✓"
    fun providerDown(bn: Boolean) = tr("That provider is currently down", "That provider is currently down", bn)

    // ---- generic ----
    fun back(bn: Boolean) = tr("পেছনে", "Back", bn)
    fun settings(bn: Boolean) = tr("সেটিংস", "Settings", bn)
    fun home(bn: Boolean) = tr("হোম", "Home", bn)
    fun loading(bn: Boolean) = tr("লোড হচ্ছে…", "Loading…", bn)
    fun retry(bn: Boolean) = tr("আবার চেষ্টা করুন", "Try again", bn)
    fun loadFailed(bn: Boolean) = tr("লোড করা যায়নি — আবার চেষ্টা করুন", "Could not load — try again", bn)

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
