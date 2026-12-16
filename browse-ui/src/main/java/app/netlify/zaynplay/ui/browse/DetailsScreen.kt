package app.netlify.zaynplay.ui.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import app.netlify.zaynplay.ui.home.HomeItem
import app.netlify.zaynplay.ui.home.PosterImage
import app.netlify.zaynplay.ui.home.PosterLoader
import kotlinx.coroutines.delay

/**
 * (Phase 2 native Browse) Details — movie + series in ONE screen (audit §4).
 * Mode is decided by item.type + the hasRealEpisodes rule.
 *
 * Rules carried over: instant paint from the feed item + details enrich,
 * loading label only when title/synopsis is still blank, fingerprint-skip
 * (VM-side), warmLinks fire-and-forget, season picker hidden when ≤ 1
 * season, genre chips display-only, Plan-to-Watch `.added` iff status ==
 * 'plantowatch', type correction persisted via the healed store,
 * first-episode pre-seed on series Play, per-episode resume keys.
 *
 * (v2.1.22) SMOKY NOIR per preview phone 3 (LOTR screenshot layout).
 * Exact preview structure, verbatim measurements:
 *  - Hero `.dhero` 300px, full-bleed; back `.dback` 38px circle,
 *    rgba(0,0,0,.45), white 20px, 1px rgba(255,255,255,.2) border;
 *    watermark `.wm3` uppercase title, white 35%, 12px, 3px spacing,
 *    bottom 56px (dark mode only); fade bottom 110px to
 *    rgba(10,10,15,.94). The hero shows the REAL poster — the preview's
 *    ember-gradient art is a mock, not data (see REPORT.md).
 *  - Type badge `.dbadge`: gradient #ff2d20 -> #ff3b30, white, 12px/800,
 *    1px letter-spacing, padding 6/12, radius 8, margin-top 16.
 *  - Title `.dtitle` 27px/900, line-height 1.15; meta `.dmeta` gap 14,
 *    margin-top 10, muted 14px, star #fbbf24/800.
 *  - Provider `.dsrc` gap 9, margin-top 14, muted 13.5px, 26px initial
 *    tile #0ea5e9 white 14px/800.
 *  - (v2.1.40) Genre/tag chips BELOW Play + actions (gap 8): late,
 *    multi-row tags must never push Play down after loading.
 *    Alt titles / next-airing / provider-health also sit below
 *    the buttons for the same reason; badge/title/meta/provider
 *    slots above Play are fixed-height from the first frame.
 *  - Play `.dplay` margin-top 16, full width, padding 15, radius 16,
 *    gradient #ff2d20 -> #ff7a18, white 16px/800, label 'Play • S1 E1'
 *    for series (first episode), 'Play' for movies, 'Resume • mm:ss'
 *    when resuming.
 *  - Actions `.dacts` gap 12, margin-top 12: Plan to Watch `.dact.o`
 *    transparent + 1.5px #ff2d20 border + #ff5347 text; Download
 *    `.dact.s` glass card + 1px rgba(255,255,255,.14) border + ink
 *    text, wired to the EXISTING download machinery
 *    (BrowseViewModel.downloadDetails -> engine `downloadStart`).
 *  - NO Trailer button (preview and screenshot have none).
 *  - Synopsis `.ddesc` margin-top 16, #d6d6e2, 14px, line-height 1.6;
 *    'Read more' `.dmore` #ff5347, 700, 14px, margin-top 8.
 *  - Cast heading `.dcast` 19px/800, margin 18/2/10; cast figures
 *    directly on the background (no glass card).
 *  - The 5-item dock with Home active lives in BrowseUiHost (preview).
 *  - NO glass content card: content sits directly on the mesh.
 * Light mode keeps the standard light palette (the preview is
 * dark-only; no light Smoky tokens are invented).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DetailsScreen(
    pal: BrowsePalette,
    sizes: BrowseSizes,
    isTv: Boolean,
    viewModel: BrowseViewModel,
    onBack: () -> Unit,
) {
    val dark = isSystemInDarkTheme()
    val tokens = if (dark) smokyBrowseTokens() else null

    val state by viewModel.uiState.collectAsState()
    val details = state.details ?: return
    val item = details.item
    val provider = viewModel.selectedProvider()
    val isPtw = viewModel.isPlanToWatch(item)
    var synExpanded by remember(details.item.id) { mutableStateOf(false) }
    var lpItem by remember { mutableStateOf<HomeItem?>(null) }

    val showEpisodes = item.type == "series" &&
        (hasRealEpisodes(details.episodes, item.title) || details.episodes.isEmpty())
    val visibleEpisodes = viewModel.episodesForSeason(details)
    // (v2.1.29 Bug 12) Label = the episode Play actually plays
    // (resume episode, else visible-season first) + its resume time.
    val playTarget = viewModel.playTargetEpisode(details)?.first
    val playEpKey = if (playTarget?.episode != null) "E${playTarget.episode}" else ""
    val resumeSec = viewModel.resumeSecFor(item, playEpKey)

    // (v2.1.34 speed) "More Like This" sits below the fold, so its
    // LazyRow is not composed (and its posters not fetched) until the
    // user scrolls there. Warm the first few card posters into the
    // shared memory/disk cache shortly after details paint —
    // sequential and delayed so the hero/episode thumbs win the
    // network first. Cache-only: no UI state, nothing fake.
    val appContext = LocalContext.current.applicationContext
    val recPosterKey = details.recommendations.take(8).joinToString("|") { it.poster }
    LaunchedEffect(details.item.id, recPosterKey) {
        if (recPosterKey.isBlank()) return@LaunchedEffect
        delay(400)
        for (rec in details.recommendations.take(8)) {
            if (rec.poster.isNotBlank()) PosterLoader.load(appContext, rec.poster)
        }
    }

    // (v2.1.38) Live per-episode/movie download states while visible.
    DisposableEffect(details.item.id) {
        viewModel.startDetailsDownloadPolling()
        onDispose { viewModel.stopDetailsDownloadPolling() }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(gradBgBrush(pal)),
        contentPadding = PaddingValues(bottom = 112.dp), // (v2.1.30) clear the floating pill nav
    ) {
        item {
            // Hero (300px, full-bleed): real poster + bottom fade +
            // back button + watermark title over the hero bottom.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(300.dp),
            ) {
                PosterImage(
                    // (v2.1.34) Real wide backdrop when the provider
                    // gives one; otherwise the poster, as before.
                    url = details.backgroundPoster
                        .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                        ?: item.poster,
                    contentDescription = item.title.ifBlank { "Poster" },
                    modifier = Modifier.fillMaxSize(),
                    targetMaxPx = 1200,
                )
                // Fade: bottom 110px -> rgba(10,10,15,.94) (dark) or
                // the light bg at .94 (light).
                val fadeTo = if (dark) Color(0xFF060607) else Color(0xFFECECF0)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(110.dp)
                        .align(Alignment.BottomCenter)
                        .background(
                            Brush.verticalGradient(
                                listOf(fadeTo.copy(alpha = 0f), fadeTo.copy(alpha = 0.94f)),
                            ),
                        ),
                )
                // Watermark: uppercase title, white 35%, 12px, 3px
                // letter-spacing, bottom 56px, centred (dark only —
                // white 35% is unreadable over the light fade).
                if (dark && item.title.isNotBlank()) {
                    Text(
                        text = item.title.uppercase(),
                        color = Color.White.copy(alpha = 0.35f),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 3.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 56.dp, start = 16.dp, end = 16.dp),
                    )
                }
                // Back button (`.dback`): 38px circle, rgba(0,0,0,.45),
                // white 20px, 1px rgba(255,255,255,.2) border, top 10
                // left 14 — measured BELOW the status bar (v2.1.23):
                // the hero starts at y=0 under the edge-to-edge status
                // bar, so a bare top put the circle inside the
                // status-bar area. `statusBarsPadding()` adds the bar
                // height first. (v2.1.23 Fix 6 refinement: Home-aligned)
                // top is 10dp, NOT the preview's 14px — the button now
                // starts at statusBar + 10dp, exactly Home's AppBar
                // top; left stays 14dp. (The 8px backdrop blur is NOT
                // reproducible in Compose — listed in REPORT.md.)
                Box(
                    modifier = Modifier
                        .statusBarsPadding()
                        .padding(top = 10.dp, start = 14.dp)
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(Color(0x993A3A41), Color(0x99000000))))
                        .border(1.dp, Color.White.copy(alpha = 0.20f), CircleShape)
                        .clickable { onBack() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(text = "‹", color = Color.White, fontSize = 20.sp)
                }
            }
        }
        item {
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                // Type badge (`.dbadge`): red gradient, white, 12px/800,
                // 1px letter-spacing, 6/12px padding, radius 8px,
                // margin-top 16px.
                // (v2.1.38) Reserved slots: badge/title/meta/genre
                // heights fixed from first frame so Play never jumps.
                if (item.type.isBlank()) Spacer(modifier = Modifier.height(42.dp))
                if (item.type.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .padding(top = 14.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(
gradSelectedBrush(pal),
                            )
                            // (v2.1.34) Type badge tap: this provider's
                            // Movies / Series list.
                            .clickable { viewModel.openTypeList(item.type) }
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(
                            text = item.type.uppercase(),
                            color = pal.onGradient, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.sp,
                        )
                    }
                }
                // Title (`.dtitle`): 27px/900, line-height 1.15.
                Text(
                    text = item.title.ifBlank { if (details.loading) BrowseStrings.LOADING else "Untitled" },
                    style = gradHeadingStyle(pal, 27.sp, FontWeight.Black),
                    lineHeight = 31.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 10.dp)
                        .then(if (item.title.isBlank()) Modifier.heightIn(min = 62.dp) else Modifier),
                )
                // Meta (`.dmeta`): gap 14, margin-top 10, muted 14px;
                // star #fbbf24/800. (v2.1.34) Real values only, in
                // order: year • ★rating • runtime • content rating •
                // Coming Soon / show status. Absent parts hide, so
                // the line never shows "null" or a fake runtime.
                val runtimeText = formatRuntimeMin(details.durationMin)
                val statusText = when {
                    details.comingSoon -> "Coming Soon"
                    details.showStatus.isNotBlank() &&
                        !details.showStatus.equals("null", ignoreCase = true) -> details.showStatus
                    else -> ""
                }
                val contentRatingText = details.contentRating
                    .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) } ?: ""
                if (details.loading && item.year.isBlank() && item.rating == null && runtimeText == null) {
                    Box(modifier = Modifier.padding(top = 10.dp).width(220.dp).height(24.dp).clip(RoundedCornerShape(6.dp)).background(gradChipBrush(pal)))
                }
                if (item.year.isNotBlank() || item.rating != null || runtimeText != null ||
                    contentRatingText.isNotBlank() || statusText.isNotBlank()
                ) {
                    // (v2.1.34) Year is tappable (matching content
                    // from this provider); rating / runtime /
                    // content rating / status stay display-only —
                    // searching them would be meaningless.
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 10.dp).heightIn(min = 24.dp),
                    ) {
                        var needSep = false
                        if (item.year.isNotBlank()) {
                            Text(
                                text = item.year,
                                color = pal.ink2, fontSize = 14.sp, lineHeight = 20.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { viewModel.openYearSearch(item.year) }
                                    .padding(vertical = 2.dp),
                            )
                            needSep = true
                        }
                        val rest = buildAnnotatedString {
                            if (item.rating != null) {
                                if (needSep) append("  •  ")
                                withStyle(SpanStyle(color = tokens?.star ?: pal.ink, fontWeight = FontWeight.ExtraBold)) {
                                    append("★")
                                }
                                append(" %.1f".format(item.rating))
                                needSep = true
                            }
                            if (runtimeText != null) {
                                if (needSep) append("  •  ")
                                append(runtimeText)
                                needSep = true
                            }
                            if (contentRatingText.isNotBlank()) {
                                if (needSep) append("  •  ")
                                append(contentRatingText)
                                needSep = true
                            }
                            if (statusText.isNotBlank()) {
                                if (needSep) append("  •  ")
                                append(statusText)
                            }
                        }
                        if (rest.isNotEmpty()) {
                            Text(
                                text = rest,
                                color = pal.ink2, fontSize = 14.sp, lineHeight = 20.sp,
                            )
                        }
                    }
                } else if (!details.loading) {
                    // (v2.1.40) Meta slot stays reserved so Play never
                    // jumps up when no year/rating/runtime ever arrives.
                    Spacer(modifier = Modifier.height(34.dp))
                }
                // Provider (`.dsrc`): gap 9, margin-top 14, muted 13.5px;
                // 26px initial tile #0ea5e9, white 14px/800.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .padding(top = 12.dp)
                        .heightIn(min = 30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        // (v2.1.34) Provider row tap: this provider's
                        // featured content list.
                        .clickable { viewModel.openProviderList() }
                        .padding(vertical = 2.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(26.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(gradTileBrush(pal)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = item.providerName.firstOrNull()?.toString()?.uppercase() ?: "?",
                            color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold,
                        )
                    }
                    Spacer(modifier = Modifier.width(9.dp))
                    Text(
                        text = item.providerName, color = pal.ink2, fontSize = 13.5.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (item.mainUrl.isNotBlank()) {
                        Text(text = "  •  ${item.mainUrl}", color = pal.ink2, fontSize = 13.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                // Play (`.dplay`): margin-top 16, full width, padding 15,
                // radius 16, gradient #ff2d20 -> #ff7a18, white 16px/800.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(gradSelectedBrush(pal))
                        .height(54.dp)
                        .clickable { viewModel.playDetails() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = when {
                            resumeSec > 0 -> "Resume • ${formatMmss(resumeSec)}"
                            item.type == "series" && playTarget != null -> {
                                val se = listOfNotNull(
                                    playTarget.season?.let { "S$it" },
                                    playTarget.episode?.let { "E$it" },
                                ).joinToString(" ")
                                if (se.isNotBlank()) "▶ Play • $se" else "▶ Play"
                            }
                            else -> "▶ Play"
                        },
                        color = pal.onGradient,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
                // Actions (`.dacts`): gap 12, margin-top 12.
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.padding(top = 12.dp),
                ) {
                    // Plan to Watch (`.dact.o`): v2.1.23 — white like
                    // Download, by the user's explicit order (this
                    // OVERRIDES the preview's red `.dact.o`): glass
                    // bg, 1px line border, ink text. When added it
                    // becomes the gradient (existing behaviour).
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .then(
                                if (isPtw) Modifier.background(gradSelectedBrush(pal))
                                else Modifier.background(gradCardBrush(pal)).border(1.dp, pal.line, RoundedCornerShape(16.dp)),
                            )
                            .height(50.dp)
                            .clickable { viewModel.togglePlanToWatch(item) }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (isPtw) "✓ Plan to Watch" else "+ Plan to Watch",
                            color = if (isPtw) pal.onGradient else pal.ink,
                            fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        )
                    }
                    // Download (`.dact.s`): glass card, 1px
                    // rgba(255,255,255,.14) border, ink text — wired
                    // to the existing download machinery.
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(gradCardBrush(pal))
                            .border(1.dp, pal.line, RoundedCornerShape(16.dp))
                            .height(50.dp)
                            .clickable { viewModel.downloadDetails() }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SmokyBrowseIcon(SmokyBrowseIconKind.DOWNLOADS, pal.ink, size = 16.dp)
                            Spacer(modifier = Modifier.width(6.dp))
                            // (v2.1.38) Series = whole visible season;
                            // movie = server/quality sheet + live state.
                            val bnDl = viewModel.isBengali()
                            val movieDl = state.episodeDownloads["movie"]
                            val dlLabel = when {
                                item.type == "series" && details.episodes.isNotEmpty() ->
                                    if (details.seasonSel == "all") {
                                        BrowseStrings.downloadAll(bnDl)
                                    } else {
                                        BrowseStrings.downloadSeason(bnDl)
                                    }
                                movieDl?.status == "downloading" ->
                                    BrowseStrings.dlDownloading(movieDl.pct, bnDl)
                                movieDl?.status == "queued" -> BrowseStrings.dlWaiting(bnDl)
                                movieDl?.status == "done" -> BrowseStrings.dlDone(bnDl)
                                movieDl?.status == "failed" -> BrowseStrings.retry(bnDl)
                                else -> BrowseStrings.downloadMovie(bnDl)
                            }
                            Text(
                                text = dlLabel, color = pal.ink, fontSize = 14.sp,
                                fontWeight = FontWeight.Bold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
                // (v2.1.40) Genre/tag chips BELOW Play + actions: tags arrive
                // late and can wrap to several rows (Bad Day: 14 tags = 3
                // rows), which used to push Play down after loading.
                // Below the buttons their growth moves nothing above.
                Box(modifier = Modifier.padding(top = 16.dp)) {
                    if (details.genres.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (g in details.genres) GenreChip(pal, g) { viewModel.openGenreSearch(g) }
                        }
                    } else if (details.loading) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            repeat(3) {
                                Box(modifier = Modifier.width(72.dp).height(32.dp).clip(RoundedCornerShape(99.dp)).background(gradChipBrush(pal)).border(1.dp, pal.line, RoundedCornerShape(99.dp)))
                            }
                        }
                    }
                }
                // (v2.1.34) Alternate titles (eng/jap/synonyms), small
                // under the title — only real ones, never the main
                // title repeated (parseDetails already dedupes).
                val altTitles = details.synonyms.filter {
                    it.isNotBlank() && !it.equals("null", ignoreCase = true) &&
                        !it.equals(item.title, ignoreCase = true)
                }
                if (altTitles.isNotEmpty()) {
                    // (v2.1.34) Each alternate title is tappable:
                    // matching content from this provider.
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                        modifier = Modifier.padding(top = 14.dp),
                    ) {
                        altTitles.forEachIndexed { index, alt ->
                            Text(
                                text = if (index == 0) alt else "•  $alt",
                                color = pal.ink2, fontSize = 13.sp, lineHeight = 18.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { viewModel.openAltTitleSearch(alt) }
                                    .padding(vertical = 2.dp),
                            )
                        }
                    }
                }
                // (v2.1.34) Next airing, only when the provider gave a
                // real episode/date (preformatted in parseDetails).
                if (details.nextAiringText.isNotBlank()) {
                    Text(
                        text = details.nextAiringText,
                        color = pal.ink, fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 14.dp),
                    )
                }
                if (provider?.healthBad == true) {
                    Text(text = BrowseStrings.providerProblem(viewModel.isBengali()), color = pal.ink, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
                }
                // (v2.1.29 Bug 21) Fetch failure: honest error + retry,
                // never a fake "No description".
                if (details.error != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 16.dp),
                    ) {
                        Text(
                            text = details.error,
                            color = pal.ink2, fontSize = 14.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = BrowseStrings.retry(viewModel.isBengali()),
                            color = pal.ink, fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { viewModel.retryDetails() }
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
                // Synopsis (`.ddesc`): margin-top 16, #d6d6e2 (dark) /
                // ink (light), 14px, line-height 1.6 (22.4px).
                val syn = details.syn.ifBlank {
                    when {
                        details.loading -> BrowseStrings.LOADING_DESC
                        details.error != null -> ""
                        else -> BrowseStrings.NO_DESC
                    }
                }
                val shownSyn = if (!synExpanded && syn.length > 220) syn.take(220) + "…" else syn
                if (shownSyn.isNotBlank()) Text(
                    text = shownSyn,
                    color = if (dark) tokens!!.desc else pal.ink,
                    fontSize = 14.sp, lineHeight = 22.4.sp,
                    modifier = Modifier.padding(top = 16.dp),
                )
                if (syn.length > 220) {
                    Text(
                        text = if (synExpanded) BrowseStrings.READ_LESS else BrowseStrings.READ_MORE,
                        // (v2.1.25 full-app audit) Smoky amber link in
                        // dark (was the off-token red #FF5347); light
                        // keeps its existing red.
                        color = if (dark) tokens!!.amber else pal.ink,
                        fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .clickable { synExpanded = !synExpanded },
                    )
                }
            }
        }
        // Cast (`.dcast`): 19px/800, margin 18/2/10 — directly on the
        // background, no glass card.
        if (details.cast.isNotEmpty()) {
            item {
                Text(
                    text = "Cast",
                    style = gradHeadingStyle(pal, 19.sp, FontWeight.ExtraBold),
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 10.dp),
                )
            }
            item {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                ) {
                    itemsIndexed(details.cast, key = { index, member -> "${member.name}|$index" }) { _, member ->
                        CastFigure(pal, member) { viewModel.openCastSearch(member.name) }
                    }
                }
            }
        } else if (!details.loading && details.error == null) {
            item {
                Text(
                    text = BrowseStrings.NO_CAST,
                    color = pal.ink2,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(start = 16.dp, top = 18.dp),
                )
            }
        }
        // Episodes (series only; honest empty state when a real series has no list).
        if (showEpisodes) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(text = BrowseStrings.EPISODES, style = gradHeadingStyle(pal, 17.sp, FontWeight.Bold))
                    SeasonPicker(pal, details, viewModel)
                }
                // (v2.1.38) Season download card: overall progress,
                // which episode is downloading now, waiting/done/
                // failed counts, and one-tap whole-season download.
                if (visibleEpisodes.isNotEmpty()) {
                    val bnDl = viewModel.isBengali()
                    val states = visibleEpisodes.map {
                        state.episodeDownloads[viewModel.episodeDownloadKey(it)]
                    }
                    val doneN = states.count { it?.status == "done" }
                    val dlN = states.count { it?.status == "downloading" }
                    val waitN = states.count { it?.status == "queued" }
                    val failN = states.count { it?.status == "failed" }
                    val currentIdx = states.indexOfFirst { it?.status == "downloading" }
                    val seasonUi = state.seasonDownload
                    val overall = if (visibleEpisodes.isEmpty()) 0f else {
                        (states.sumOf {
                            when (it?.status) {
                                "done" -> 100
                                "downloading", "paused" -> it.pct.coerceIn(0, 100)
                                else -> 0
                            }
                        }.toFloat() / (visibleEpisodes.size * 100f)).coerceIn(0f, 1f)
                    }
                    Column(
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(gradCardBrush(pal))
                            .border(1.dp, pal.line, RoundedCornerShape(16.dp))
                            .padding(12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = when {
                                        seasonUi?.active == true -> BrowseStrings.seasonAdding(
                                            seasonUi.added + seasonUi.skipped + seasonUi.failed,
                                            seasonUi.total, seasonUi.currentLabel, bnDl,
                                        )
                                        doneN == visibleEpisodes.size && doneN > 0 ->
                                            if (bnDl) "সব এপিসোড ডাউনলোড হয়েছে ✓"
                                            else "All episodes downloaded ✓"
                                        currentIdx >= 0 -> {
                                            val ep = visibleEpisodes[currentIdx]
                                            val se = listOfNotNull(
                                                ep.season?.let { "S$it" },
                                                ep.episode?.let { "E$it" },
                                            ).joinToString(" ")
                                            BrowseStrings.dlDownloading(
                                                states[currentIdx]?.pct ?: 0, bnDl,
                                            ) + if (se.isNotBlank()) " • $se" else ""
                                        }
                                        else -> if (bnDl) {
                                            "এক ট্যাপে পুরো সিজন ডাউনলোড করুন"
                                        } else {
                                            "Download the whole season in one tap"
                                        }
                                    },
                                    color = pal.ink, fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = if (bnDl) {
                                        "হয়েছে $doneN/${visibleEpisodes.size} • চলছে $dlN • অপেক্ষা $waitN" +
                                            if (failN > 0) " • ব্যর্থ $failN" else ""
                                    } else {
                                        "Done $doneN/${visibleEpisodes.size} • Downloading $dlN • Waiting $waitN" +
                                            if (failN > 0) " • Failed $failN" else ""
                                    },
                                    color = pal.ink2, fontSize = 12.sp,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                            if (seasonUi?.active == true) {
                                Text(
                                    text = if (bnDl) "থামান" else "Stop",
                                    color = pal.ink, fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(99.dp))
                                        .background(gradChipBrush(pal))
                                        .border(1.dp, pal.line, RoundedCornerShape(99.dp))
                                        .clickable { viewModel.cancelSeasonDownload() }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            } else if (doneN < visibleEpisodes.size) {
                                Text(
                                    text = "⬇ " + if (details.seasonSel == "all") {
                                        BrowseStrings.downloadAll(bnDl)
                                    } else {
                                        BrowseStrings.downloadSeason(bnDl)
                                    },
                                    color = pal.onGradient, fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(99.dp))
                                        .background(gradSelectedBrush(pal))
                                        .clickable { viewModel.downloadSeason() }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp)
                                .height(6.dp)
                                .clip(RoundedCornerShape(99.dp))
                                .background(gradTrackBrush(pal)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(overall.coerceAtLeast(0.01f))
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(gradSelectedBrush(pal)),
                            )
                        }
                    }
                }
            }
            if (details.episodes.isEmpty() && !details.loading && details.error == null) {
                item {
                    Text(
                        text = BrowseStrings.NO_EPISODES,
                        color = pal.ink2,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
            } else {
                itemsIndexed(
                    visibleEpisodes,
                    key = { index, ep ->
                        index.toString() + "-" + (ep.season?.toString() ?: "x") + "-" +
                            (ep.episode?.toString() ?: ep.name) + "-" + ep.data
                    },
                ) { _, ep ->
                    Box(
                        modifier = Modifier
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, pal.line, RoundedCornerShape(10.dp)),
                    ) {
                        val epDl = state.episodeDownloads[viewModel.episodeDownloadKey(ep)]
                        EpisodeRowView(
                            pal, ep, item.poster,
                            onClick = { viewModel.playEpisode(ep) },
                            downloadState = epDl,
                            bn = viewModel.isBengali(),
                            onDownloadClick = {
                                when (epDl?.status) {
                                    "downloading" -> viewModel.controlEpisodeDownload(ep, "pause")
                                    "queued" -> viewModel.controlEpisodeDownload(ep, "cancel")
                                    "paused" -> viewModel.controlEpisodeDownload(ep, "resume")
                                    "failed" -> viewModel.downloadEpisode(ep)
                                    "done" -> viewModel.goDownloads()
                                    else -> viewModel.downloadEpisode(ep)
                                }
                            },
                        )
                    }
                }
            }
        }
        // More Like This — only when recommendations are non-empty.
        if (details.recommendations.isNotEmpty()) {
            item {
                Text(
                    text = BrowseStrings.MORE_LIKE_THIS,
                    style = gradHeadingStyle(pal, 17.sp, FontWeight.Bold),
                    modifier = Modifier.padding(start = 16.dp, top = 18.dp, bottom = 8.dp),
                )
            }
            item {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(11.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                ) {
                    items(details.recommendations, key = { it.id }) { rec ->
                        BrowseContentCard(
                            pal = pal, sizes = sizes, item = rec,
                            showTitle = state.bottomTitles, isTv = isTv,
                            onClick = { viewModel.navigateTo(BrowseDestination.Details(rec)) },
                            onLongClick = { lpItem = rec },
                            // (v2.1.27 Fix 6) "What posters show" + "Title max length".
                            showYear = state.posterShowYear,
                            showRating = state.posterShowRating,
                            titleMaxChars = state.titleMaxChars,
                        )
                    }
                }
            }
        }
    }


    // (v2.1.38) Movie download sheet: server list beside that
    // server's qualities (same clear layout as the player), then
    // one Start button. B&W gradient, centred.
    state.movieDownloadSheet?.let { sheet ->
        val bnDl = viewModel.isBengali()
        Dialog(onDismissRequest = { viewModel.closeMovieDownloadSheet() }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(24.dp))
                    .background(gradSheetBrush(pal))
                    .border(1.dp, pal.line, RoundedCornerShape(24.dp))
                    .padding(18.dp),
            ) {
                Text(
                    text = item.title,
                    style = gradHeadingStyle(pal, 18.sp, FontWeight.ExtraBold),
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = BrowseStrings.dlChoose(bnDl),
                    color = pal.ink2, fontSize = 13.sp,
                    modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
                )
                when {
                    sheet.loading -> Text(
                        text = BrowseStrings.dlLoadingLinks(bnDl),
                        color = pal.ink, fontSize = 14.sp,
                        modifier = Modifier.padding(vertical = 18.dp),
                    )
                    sheet.options.isEmpty() -> {
                        Text(
                            text = sheet.error ?: BrowseStrings.dlNoLinks(bnDl),
                            color = pal.ink, fontSize = 14.sp,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = BrowseStrings.retry(bnDl),
                                color = pal.onGradient, fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(gradSelectedBrush(pal))
                                    .clickable { viewModel.openMovieDownloadSheet() }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                            Text(
                                text = if (bnDl) "বন্ধ করুন" else "Close",
                                color = pal.ink, fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(gradChipBrush(pal))
                                    .border(1.dp, pal.line, RoundedCornerShape(99.dp))
                                    .clickable { viewModel.closeMovieDownloadSheet() }
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                        }
                    }
                    else -> {
                        val sources = sheet.options.map { it.source }.distinct()
                        val qualities = sheet.options
                            .filter { it.source == sheet.selectedSource }
                            .distinctBy { it.quality }
                            .sortedByDescending { it.quality }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1.2f)
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                Text(
                                    text = BrowseStrings.dlServer(bnDl),
                                    color = pal.ink2, fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(bottom = 6.dp),
                                )
                                for (src in sources) {
                                    val sel = src == sheet.selectedSource
                                    Text(
                                        text = src,
                                        color = if (sel) pal.onGradient else pal.ink,
                                        fontSize = 13.5.sp,
                                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 6.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(
                                                if (sel) gradSelectedBrush(pal)
                                                else gradChipBrush(pal),
                                            )
                                            .border(1.dp, pal.line, RoundedCornerShape(12.dp))
                                            .clickable { viewModel.selectMovieDownloadSource(src) }
                                            .padding(horizontal = 10.dp, vertical = 9.dp),
                                    )
                                }
                            }
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .verticalScroll(rememberScrollState()),
                            ) {
                                Text(
                                    text = BrowseStrings.dlQuality(bnDl),
                                    color = pal.ink2, fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(bottom = 6.dp),
                                )
                                for (q in qualities) {
                                    val sel = q.quality == sheet.selectedQuality
                                    Text(
                                        text = q.qualityLabel,
                                        color = if (sel) pal.onGradient else pal.ink,
                                        fontSize = 13.5.sp,
                                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                        maxLines = 1,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 6.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(
                                                if (sel) gradSelectedBrush(pal)
                                                else gradChipBrush(pal),
                                            )
                                            .border(1.dp, pal.line, RoundedCornerShape(12.dp))
                                            .clickable { viewModel.selectMovieDownloadQuality(q.quality) }
                                            .padding(horizontal = 10.dp, vertical = 9.dp),
                                    )
                                }
                            }
                        }
                        if (sheet.error != null) {
                            Text(
                                text = sheet.error, color = pal.ink,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 14.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(gradSelectedBrush(pal))
                                .clickable(enabled = !sheet.starting) {
                                    viewModel.confirmMovieDownload()
                                }
                                .padding(vertical = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (sheet.starting) {
                                    BrowseStrings.dlLoadingLinks(bnDl)
                                } else {
                                    "⬇ " + BrowseStrings.dlStart(bnDl) +
                                        " • ${sheet.selectedSource}" +
                                        (qualities.firstOrNull {
                                            it.quality == sheet.selectedQuality
                                        }?.let { " • ${it.qualityLabel}" } ?: "")
                                },
                                color = pal.onGradient, fontSize = 14.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 10.dp),
                            )
                        }
                    }
                }
            }
        }
    }

    lpItem?.let { rec ->
        val inLibrary = state.library.entries.any { it.url == rec.url && it.providerName == rec.providerName }
        LongPressMenu(
            pal = pal,
            item = rec,
            cw = null,
            inLibrary = inLibrary,
            onDismiss = { lpItem = null },
            onDetails = { lpItem = null; viewModel.navigateTo(BrowseDestination.Details(rec)) },
            onPlay = { lpItem = null; viewModel.playItem(rec) },
            onPlayFromBeginning = null,
            onMarkWatched = {
                lpItem = null
                viewModel.markWatchedItem(rec)
            },
            onLibraryToggle = {
                lpItem = null
                val entry = state.library.entries.firstOrNull {
                    it.url == rec.url && it.providerName == rec.providerName
                }
                if (entry != null) viewModel.toggleLibraryMembership(entry)
                else viewModel.addToLibraryAsPlanToWatch(rec)
            },
            onRemove = null,
        )
    }
}
