package app.netlify.zaynplay.ui.browse

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.draw.shadow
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
import app.netlify.zaynplay.ui.home.GlassWallpaper
import app.netlify.zaynplay.ui.home.accentSurface
import app.netlify.zaynplay.ui.home.glassRimBrush
import app.netlify.zaynplay.ui.home.glassSheetBrush
import app.netlify.zaynplay.ui.home.glassSurface
import app.netlify.zaynplay.ui.home.inkSurface
import app.netlify.zaynplay.ui.home.GlassIcon
import app.netlify.zaynplay.ui.home.GlassIconKind
import app.netlify.zaynplay.ui.home.tileSurface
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
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun DetailsScreen(
    pal: BrowsePalette,
    sizes: BrowseSizes,
    isTv: Boolean,
    viewModel: BrowseViewModel,
    onBack: () -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val details = state.details ?: return
    val item = details.item
    val provider = viewModel.selectedProvider()
    val isPtw = viewModel.isPlanToWatch(item)
    var synExpanded by remember(details.item.id) { mutableStateOf(false) }
    var lpItem by remember { mutableStateOf<HomeItem?>(null) }
    // (v2.1.44) Details long-press menus: Play button, season
    // pill, episode row — external player + list options.
    var lpPlay by remember(details.item.id) { mutableStateOf(false) }
    var lpEpisode by remember(details.item.id) { mutableStateOf<EpisodeRow?>(null) }
    var lpSeason by remember(details.item.id) { mutableStateOf<String?>(null) }

    val showEpisodes = item.type == "series" &&
        (hasRealEpisodes(details.episodes, item.title) || details.episodes.isEmpty())
    val visibleEpisodes = viewModel.episodesForSeason(details)
    // (v2.1.29 Bug 12) Label = the episode Play actually plays
    // (resume episode, else visible-season first) + its resume time.
    val playTarget = viewModel.playTargetEpisode(details)?.first
    val playEpKey = playTarget?.progressKey() ?: ""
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
        // (v2.1.42 perf) Parallel prefetch with headers — the old
        // loop awaited each poster before starting the next, so
        // eight round-trips stacked serially (and headerless
        // hotlink posters failed outright).
        PosterLoader.prefetch(
            appContext,
            details.recommendations.take(8)
                .map { it.poster to it.posterHeaders }
                .filter { it.first.isNotBlank() },
        )
    }

    // (v2.1.40 series preview) Episodes open on the first real
    // season (Season 1 pill selected), never a mixed All list.
    LaunchedEffect(details.item.id, details.episodes.size) {
        if (item.type == "series" && details.seasonSel == "all" &&
            details.episodes.isNotEmpty()
        ) {
            val first = details.episodes.mapNotNull { it.season }.minOrNull()
            viewModel.setDetailsSeason(first?.toString() ?: "other")
        }
    }

    // (v2.1.38) Live per-episode/movie download states while visible.
    DisposableEffect(details.item.id) {
        viewModel.startDetailsDownloadPolling()
        onDispose { viewModel.stopDetailsDownloadPolling() }
    }

    // (v2.1.40 Design 1) Meta values computed once for the hero
    // overlay (badge/title/meta sit ON the hero, anchored to its
    // bottom, so late values grow upward inside the fixed-height
    // hero and Play below it never moves).
    val runtimeText = formatRuntimeMin(details.durationMin)
    val statusText = when {
        details.comingSoon -> "Coming Soon"
        details.showStatus.isNotBlank() &&
            !details.showStatus.equals("null", ignoreCase = true) -> details.showStatus
        else -> ""
    }
    val contentRatingText = details.contentRating
        .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) } ?: ""
    val metaGenres = details.genres.filter { detailsTagGroup(it) == 1 }.take(2)
    // (v2.1.40 series preview `.meta`) "2022 · 2 Seasons · Comedy,
    // Mystery" — real season count from the episode list only.
    // (v2.1.43 season fix) Year follows the SELECTED season: its
    // episodes' real air year (earliest dated episode), never the
    // series' first-season year while a later season is open. No
    // dated episodes in that season -> the series year stands.
    val displayYear = details.seasonSel.toIntOrNull()?.let { sel ->
        details.episodes.filter { it.season == sel }
            .mapNotNull { it.airYear() }.minOrNull()?.toString()
    } ?: item.year
    val seasonCount = details.episodes.mapNotNull { it.season }.distinct().size
    val seasonsText = if (item.type == "series" && seasonCount > 0) {
        if (seasonCount == 1) "1 Season" else "$seasonCount Seasons"
    } else ""

    Box(modifier = Modifier.fillMaxSize()) {
    GlassWallpaper()
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 112.dp), // clear the floating 68dp tab bar (bottom 22)
    ) {
        item {
            // Hero (Design 1: 340dp, full-bleed): backdrop +
            // scrim + badge/title/meta on the hero + back button.
            // (TEST Liquid Glass v6) Inset backdrop card,
            // radius28, specular rim + shadow over the wallpaper.
            Box(
                modifier = Modifier
                    .statusBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, top = 10.dp)
                    .fillMaxWidth()
                    .height(330.dp)
                    .shadow(20.dp, RoundedCornerShape(28.dp), clip = false)
                    .clip(RoundedCornerShape(28.dp))
                    .border(1.dp, glassRimBrush(forceDark = true), RoundedCornerShape(28.dp)),
            ) {
                PosterImage(
                    // (v2.1.34) Real wide backdrop when the provider
                    // gives one; otherwise the poster, as before.
                    url = details.backgroundPoster
                        .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
                        ?: item.poster,
                    // (v2.1.43) Same provider headers as the card
                    // poster (prefetch had them, hero painter didn't).
                    headers = item.posterHeaders,
                    contentDescription = item.title.ifBlank { "Poster" },
                    modifier = Modifier.fillMaxSize(),
                    targetMaxPx = 1200,
                )
                // (v2.1.40 Design 1 "Cinematic Hero", preview
                // zayn-play-details-page-preview) Full-hero scrim:
                // rgba(0,0,0,.25) -> transparent 35% ->
                // rgba(0,0,0,.55) 72% -> black (light: page bg).
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.22f),
                                0.35f to Color.Transparent,
                                0.72f to Color.Black.copy(alpha = 0.55f),
                                1f to Color.Black.copy(alpha = 0.78f),
                            ),
                        ),
                )
                // Hero text (preview `.hero-txt`): left/right 18,
                // bottom 16 — badge, title, meta ON the backdrop.
                // Anchored to the hero bottom inside the fixed
                // 340dp hero: a 2-line title or late meta grows
                // upward, so Play below never jumps.
                Column(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 18.dp, bottom = 18.dp),
                ) {
                    if (item.type.isNotBlank()) {
                        Box(
                            modifier = Modifier
                                .accentSurface(RoundedCornerShape(999.dp), elevation = 8.dp)
                                .clickable { viewModel.openTypeList(item.type) }
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                        ) {
                            Text(
                                text = item.type.uppercase(),
                                color = pal.onGradient, fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.2.sp,
                            )
                        }
                    }
                    Text(
                        text = item.title.ifBlank { if (details.loading) BrowseStrings.LOADING else "Untitled" },
                        color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold,
                        lineHeight = 32.sp,
                        letterSpacing = (-0.5).sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 10.dp),
                    )
                    // Meta (preview `.meta`): year · star rating ·
                    // genres, plus the real runtime / content
                    // rating / status when present. Absent parts
                    // hide — never "null" or a fake value.
                    if (displayYear.isNotBlank() || seasonsText.isNotBlank() || item.rating != null || runtimeText != null ||
                        contentRatingText.isNotBlank() || statusText.isNotBlank() ||
                        metaGenres.isNotEmpty()
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(top = 8.dp),
                        ) {
                            var needSep = false
                            if (displayYear.isNotBlank()) {
                                Text(
                                    text = displayYear,
                                    color = Color.White.copy(alpha = 0.82f), fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium, lineHeight = 18.sp,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { viewModel.openYearSearch(displayYear) }
                                        .padding(vertical = 2.dp),
                                )
                                needSep = true
                            }
                            val rest = buildAnnotatedString {
                                if (seasonsText.isNotBlank()) {
                                    if (needSep) append("  ·  ")
                                    append(seasonsText)
                                    needSep = true
                                }
                                if (item.rating != null) {
                                    if (needSep) append("  ·  ")
                                    withStyle(SpanStyle(color = BrowseGold, fontWeight = FontWeight.ExtraBold)) {
                                        append("★")
                                    }
                                    append(" %.1f".format(item.rating))
                                    needSep = true
                                }
                                if (runtimeText != null) {
                                    if (needSep) append("  ·  ")
                                    append(runtimeText)
                                    needSep = true
                                }
                                if (contentRatingText.isNotBlank()) {
                                    if (needSep) append("  ·  ")
                                    append(contentRatingText)
                                    needSep = true
                                }
                                if (statusText.isNotBlank()) {
                                    if (needSep) append("  ·  ")
                                    append(statusText)
                                    needSep = true
                                }
                                if (metaGenres.isNotEmpty()) {
                                    if (needSep) append("  ·  ")
                                    append(metaGenres.joinToString(", "))
                                }
                            }
                            if (rest.isNotEmpty()) {
                                Text(
                                    text = rest,
                                    color = Color.White.copy(alpha = 0.82f), fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium, lineHeight = 18.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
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
                        .padding(top = 14.dp, start = 14.dp)
                        .size(40.dp)
                        .glassSurface(CircleShape, elevation = 12.dp, forceDark = true)
                        .clickable { onBack() },
                    contentAlignment = Alignment.Center,
                ) {
                    GlassIcon(GlassIconKind.CHEVRON_LEFT, Color.White, size = 20.dp)
                }
            }
        }
        item {
            // (v2.1.40 Design 1) Body (preview `.d1 .body`):
            // padding 4px top, 18px sides; Play is the first
            // element, directly under the hero.
            Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp)) {
                // Play (preview `.play`): full width, 54dp, radius
                // 16, white gradient, black 17sp ExtraBold.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .inkSurface(RoundedCornerShape(999.dp), elevation = 14.dp)
                        .combinedClickable(
                            onClick = { viewModel.playDetails() },
                            onLongClick = { lpPlay = true },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        GlassIcon(GlassIconKind.PLAY, pal.onInk, size = 18.dp, filled = true)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                        text = when {
                            // (v2.1.40 series preview) "Continue S1 E3"
                            // when resuming an episode, "Play S1 E1"
                            // when fresh; movies keep Resume • mm:ss.
                            item.type == "series" && playTarget != null -> {
                                val se = listOfNotNull(
                                    playTarget.season?.let { "S$it" },
                                    playTarget.episode?.let { "E$it" },
                                ).joinToString(" ")
                                when {
                                    resumeSec > 0 && se.isNotBlank() -> "Continue $se"
                                    se.isNotBlank() -> "Play $se"
                                    resumeSec > 0 -> "Continue"
                                    else -> "Play"
                                }
                            }
                            resumeSec > 0 -> "Resume • ${formatMmss(resumeSec)}"
                            else -> "Play"
                        },
                        color = pal.onInk,
                        fontSize = 16.5.sp,
                        fontWeight = FontWeight.Bold,
                        )
                    }
                }
                // (v2.1.40 series preview) Resume progress under
                // Play: 4dp bar + centred "S1 E3 · 40% watched",
                // real fraction only; hidden when fresh/unknown.
                val playWatch = playTarget?.let { viewModel.episodeWatchState(item, it) }
                if (item.type == "series" && resumeSec > 0 && playWatch?.first != null) {
                    val frac = playWatch.first!!
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp)
                            .height(5.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(pal.ink.copy(alpha = 0.12f)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(frac.coerceIn(0.02f, 1f))
                                .height(5.dp)
                                .clip(RoundedCornerShape(99.dp))
                                .background(Brush.linearGradient(listOf(pal.gradient1, pal.gradient2))),
                        )
                    }
                    val seTxt = listOfNotNull(
                        playTarget?.season?.let { "S$it" },
                        playTarget?.episode?.let { "E$it" },
                    ).joinToString(" ")
                    Text(
                        text = (if (seTxt.isNotBlank()) "$seTxt · " else "") +
                            "${(frac * 100).toInt()}% watched",
                        color = pal.ink2, fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    )
                }
                // Actions (preview `.row2`): gap 10, margin-top 10,
                // 50dp, radius 15.
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(top = if (item.type == "series") 12.dp else 10.dp),
                ) {
                    // Plan to Watch (`.dact.o`): v2.1.23 — white like
                    // Download, by the user's explicit order (this
                    // OVERRIDES the preview's red `.dact.o`): glass
                    // bg, 1px line border, ink text. When added it
                    // becomes the gradient (existing behaviour).
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .then(
                                if (isPtw) Modifier.inkSurface(RoundedCornerShape(999.dp), elevation = 12.dp)
                                else Modifier.glassSurface(RoundedCornerShape(999.dp), elevation = 12.dp),
                            )
                            .clickable { viewModel.togglePlanToWatch(item) }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            GlassIcon(
                                if (isPtw) GlassIconKind.CHECK else GlassIconKind.PLUS,
                                if (isPtw) pal.onInk else pal.ink,
                                size = 16.dp,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Plan to Watch",
                                color = if (isPtw) pal.onInk else pal.ink,
                                fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    // Download (`.dact.s`): glass card, 1px
                    // rgba(255,255,255,.14) border, ink text — wired
                    // to the existing download machinery.
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(52.dp)
                            .glassSurface(RoundedCornerShape(999.dp), elevation = 12.dp)
                            .clickable { viewModel.downloadDetails() }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            GlassIcon(GlassIconKind.DOWNLOAD, pal.ink, size = 18.dp)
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
                                text = dlLabel, color = pal.ink, fontSize = 14.5.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        // Episodes (series only; honest empty state when a real series has no list).
        if (showEpisodes) {
            item {
                // (v2.1.40 series preview `.ep-head`) Episodes 16
                // Bold + right count "Season 1 · 8 Episodes" 12.
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 26.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(text = BrowseStrings.EPISODES, color = pal.ink, fontSize = 19.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp)
                    if (visibleEpisodes.isNotEmpty()) {
                        val seasonName = when (details.seasonSel) {
                            "all" -> BrowseStrings.ALL_SEASONS
                            "other" -> BrowseStrings.OTHER_EPISODES
                            else -> BrowseStrings.seasonLabel(details.seasonSel.toIntOrNull() ?: 1)
                        }
                        Text(
                            text = "$seasonName · ${visibleEpisodes.size} " +
                                if (visibleEpisodes.size == 1) "Episode" else "Episodes",
                            color = pal.ink2, fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                SeasonPills(pal, details, viewModel, onSeasonLongClick = { lpSeason = it })
                // (v2.1.38) Season download card: overall progress,
                // which episode is downloading now, waiting/done/
                // failed counts, and one-tap whole-season download.
                if (visibleEpisodes.isNotEmpty() &&
                    (state.seasonDownload?.active == true ||
                        visibleEpisodes.any {
                            state.episodeDownloads[viewModel.episodeDownloadKey(it)] != null
                        })
                ) {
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
                            .padding(start = 16.dp, end = 16.dp, top = 12.dp)
                            .fillMaxWidth()
                            .glassSurface(RoundedCornerShape(26.dp), elevation = 14.dp)
                            .padding(16.dp),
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
                                        .heightIn(min = 36.dp)
                                        .glassSurface(RoundedCornerShape(999.dp), elevation = 8.dp)
                                        .clickable { viewModel.cancelSeasonDownload() }
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                )
                            } else if (doneN < visibleEpisodes.size) {
                                Text(
                                    text = "⬇ " + if (details.seasonSel == "all") {
                                        BrowseStrings.downloadAll(bnDl)
                                    } else {
                                        BrowseStrings.downloadSeason(bnDl)
                                    },
                                    color = pal.onInk, fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .heightIn(min = 36.dp)
                                        .inkSurface(RoundedCornerShape(999.dp), elevation = 10.dp)
                                        .clickable { viewModel.downloadSeason() }
                                        .padding(horizontal = 14.dp, vertical = 8.dp),
                                )
                            }
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp)
                                .height(6.dp)
                                .clip(RoundedCornerShape(99.dp))
                                .background(pal.ink.copy(alpha = 0.12f)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(overall.coerceAtLeast(0.01f))
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(Brush.linearGradient(listOf(pal.gradient1, pal.gradient2))),
                            )
                        }
                    }
                }
            }
            if (details.episodes.isEmpty() && !details.loading && details.error == null) {
                item {
                    Box(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                        GlassEmptyState(pal, BrowseStrings.NO_EPISODES)
                    }
                }
            } else if (visibleEpisodes.isNotEmpty()) {
                // (TEST Liquid Glass v6) Episodes in one grouped
                // glass container: radius26, padding6; rows
                // radius20 (EpisodeRowView).
                item {
                    Column(
                        modifier = Modifier
                            .padding(start = 16.dp, end = 16.dp, top = 12.dp)
                            .fillMaxWidth()
                            .glassSurface(RoundedCornerShape(26.dp), elevation = 14.dp)
                            .padding(6.dp),
                    ) {
                        visibleEpisodes.forEachIndexed { index, ep ->
                            val epDl = state.episodeDownloads[viewModel.episodeDownloadKey(ep)]
                            val watch = viewModel.episodeWatchState(item, ep)
                            EpisodeRowView(
                                pal, ep, item.poster,
                                posterHeaders = item.posterHeaders,
                                onClick = { viewModel.playEpisode(ep) },
                                onLongClick = { lpEpisode = ep },
                                downloadState = epDl,
                                bn = viewModel.isBengali(),
                                selected = playTarget != null &&
                                    ep.season == playTarget.season &&
                                    ep.episode == playTarget.episode &&
                                    ep.data == playTarget.data,
                                watchFraction = watch.first,
                                watched = watch.second,
                                showDivider = index != visibleEpisodes.lastIndex,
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
        }
        // (v2.1.40 series preview) Provider / chips / synopsis
        // below the episode list (movies: directly below actions).
        item {
            Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp)) {
                // (v2.1.40 Design 1) Provider below the buttons
                // (preview `.provider`, margin-top 20): 30dp tile
                // radius 9, name 13.5 SemiBold, URL small below.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .padding(top = 22.dp)
                        .fillMaxWidth()
                        .glassSurface(RoundedCornerShape(26.dp), elevation = 14.dp)
                        .clickable { viewModel.openProviderList() }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .tileSurface(RoundedCornerShape(10.dp), item.providerName, elevation = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = item.providerName.firstOrNull()?.toString()?.uppercase() ?: "?",
                            color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold,
                        )
                    }
                    Spacer(modifier = Modifier.width(11.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.providerName, color = pal.ink, fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (item.mainUrl.isNotBlank()) {
                            Text(
                                text = item.mainUrl, color = pal.ink2, fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    GlassIcon(
                        GlassIconKind.CHEVRON_RIGHT,
                        pal.ink2.copy(alpha = 0.55f), size = 16.dp,
                    )
                }
                // (v2.1.40 Design 1) Tag chips grouped exactly as
                // the preview: Quality / Genre / Language, each
                // with its 11sp letterspaced label. Every real tag
                // is kept (unclassified tags land in Genre) and
                // stays tappable. Below Play, so late multi-row
                // tags can never push Play down.
                if (details.genres.isNotEmpty()) {
                    val qualityTags = details.genres.filter { detailsTagGroup(it) == 0 }
                    val genreTags = details.genres.filter { detailsTagGroup(it) == 1 }
                    val languageTags = details.genres.filter { detailsTagGroup(it) == 2 }
                    val groups = listOf(
                        Triple("Quality", qualityTags, true),
                        Triple("Genre", genreTags, false),
                        Triple("Language", languageTags, false),
                    ).filter { it.second.isNotEmpty() }
                    groups.forEachIndexed { gi, (label, tags, isQuality) ->
                        Text(
                            text = label.uppercase(),
                            color = pal.ink2, fontSize = 11.sp,
                            fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp,
                            modifier = Modifier.padding(
                                top = if (gi == 0) 20.dp else 16.dp, bottom = 8.dp,
                            ),
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (g in tags) {
                                GenreChip(pal, g, quality = isQuality) { viewModel.openGenreSearch(g) }
                            }
                        }
                    }
                } else if (details.loading) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 20.dp),
                    ) {
                        repeat(3) {
                            Box(modifier = Modifier.width(72.dp).height(34.dp).glassSurface(RoundedCornerShape(999.dp), elevation = 6.dp))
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
                        modifier = Modifier
                            .padding(top = 16.dp)
                            .fillMaxWidth()
                            .glassSurface(RoundedCornerShape(26.dp), elevation = 14.dp)
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                    ) {
                        Text(
                            text = details.error,
                            color = pal.ink2, fontSize = 13.5.sp, lineHeight = 19.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Box(
                            modifier = Modifier
                                .height(44.dp)
                                .inkSurface(RoundedCornerShape(999.dp), elevation = 10.dp)
                                .clickable { viewModel.retryDetails() }
                                .padding(horizontal = 18.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = BrowseStrings.retry(viewModel.isBengali()),
                                color = pal.onInk, fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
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
                    color = pal.ink2,
                    fontSize = 14.5.sp, lineHeight = 23.5.sp,
                    modifier = Modifier
                        .padding(top = 20.dp)
                        .fillMaxWidth()
                        .glassSurface(RoundedCornerShape(26.dp), elevation = 14.dp)
                        .padding(horizontal = 18.dp, vertical = 16.dp),
                )
                if (syn.length > 220) {
                    Text(
                        text = if (synExpanded) BrowseStrings.READ_LESS else BrowseStrings.READ_MORE,
                        // (v2.1.25 full-app audit) Smoky amber link in
                        // dark (was the off-token red #FF5347); light
                        // keeps its existing red.
                        color = pal.gradient1,
                        fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .padding(start = 4.dp, top = 10.dp)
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
                    color = pal.ink, fontSize = 19.sp, fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.4).sp,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 26.dp, bottom = 12.dp),
                )
            }
            item {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                ) {
                    itemsIndexed(details.cast, key = { index, member -> "${member.name}|$index" }, contentType = { _, _ -> "cast" }) { _, member ->
                        CastFigure(pal, member) { viewModel.openCastSearch(member.name) }
                    }
                }
            }
        } else if (!details.loading && details.error == null) {
            item {
                Box(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp)) {
                    GlassEmptyState(pal, BrowseStrings.NO_CAST)
                }
            }
        }
        // More Like This — only when recommendations are non-empty.
        if (details.recommendations.isNotEmpty()) {
            item {
                Text(
                    text = BrowseStrings.MORE_LIKE_THIS,
                    color = pal.ink, fontSize = 19.sp, fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.4).sp,
                    modifier = Modifier.padding(start = 16.dp, top = 26.dp, bottom = 12.dp),
                )
            }
            item {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                ) {
                    items(details.recommendations, key = { it.id }, contentType = { "poster" }) { rec ->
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
                    .shadow(24.dp, RoundedCornerShape(38.dp), clip = false)
                    .clip(RoundedCornerShape(38.dp))
                    .background(glassSheetBrush(), RoundedCornerShape(38.dp))
                    .border(1.dp, glassRimBrush(), RoundedCornerShape(38.dp))
                    .padding(horizontal = 20.dp, vertical = 14.dp),
            ) {
                GlassGrabber(modifier = Modifier.align(Alignment.CenterHorizontally))
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = item.title,
                    color = pal.ink, fontSize = 20.sp, fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.4).sp, lineHeight = 24.sp,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = BrowseStrings.dlChoose(bnDl),
                    color = pal.ink2, fontSize = 13.5.sp,
                    modifier = Modifier.padding(top = 4.dp, bottom = 14.dp),
                )
                when {
                    sheet.loading -> Text(
                        text = BrowseStrings.dlLoadingLinks(bnDl),
                        color = pal.ink2, fontSize = 14.sp,
                        modifier = Modifier.padding(vertical = 18.dp),
                    )
                    sheet.options.isEmpty() -> {
                        Text(
                            text = sheet.error ?: BrowseStrings.dlNoLinks(bnDl),
                            color = pal.ink2, fontSize = 14.sp, lineHeight = 19.sp,
                            modifier = Modifier.padding(vertical = 12.dp),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp)
                                    .inkSurface(RoundedCornerShape(999.dp), elevation = 10.dp)
                                    .clickable { viewModel.openMovieDownloadSheet() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = BrowseStrings.retry(bnDl),
                                    color = pal.onInk, fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(52.dp)
                                    .glassSurface(RoundedCornerShape(999.dp), elevation = 10.dp)
                                    .clickable { viewModel.closeMovieDownloadSheet() },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = if (bnDl) "বন্ধ করুন" else "Close",
                                    color = pal.ink, fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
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
                                // (TEST Liquid Glass v6 fidelity)
                                // Grouped glass list, not nested
                                // cards: one radius26 container,
                                // 52dp rows, inset hairlines,
                                // selected = ink row + check.
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .glassSurface(RoundedCornerShape(26.dp), elevation = 8.dp)
                                        .padding(6.dp),
                                ) {
                                    sources.forEachIndexed { idx, src ->
                                        val sel = src == sheet.selectedSource
                                        if (idx > 0) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(start = 14.dp, end = 6.dp)
                                                    .height(1.dp)
                                                    .background(pal.ink.copy(alpha = 0.10f)),
                                            )
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 52.dp)
                                                .then(
                                                    if (sel) Modifier.inkSurface(RoundedCornerShape(20.dp), elevation = 8.dp)
                                                    else Modifier.clip(RoundedCornerShape(20.dp)),
                                                )
                                                .clickable { viewModel.selectMovieDownloadSource(src) }
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                        ) {
                                            Text(
                                                text = src,
                                                color = if (sel) pal.onInk else pal.ink,
                                                fontSize = 13.5.sp,
                                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                            if (sel) {
                                                GlassIcon(GlassIconKind.CHECK, pal.onInk, size = 16.dp)
                                            }
                                        }
                                    }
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
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .glassSurface(RoundedCornerShape(26.dp), elevation = 8.dp)
                                        .padding(6.dp),
                                ) {
                                    qualities.forEachIndexed { idx, q ->
                                        val sel = q.quality == sheet.selectedQuality
                                        if (idx > 0) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(start = 14.dp, end = 6.dp)
                                                    .height(1.dp)
                                                    .background(pal.ink.copy(alpha = 0.10f)),
                                            )
                                        }
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .heightIn(min = 52.dp)
                                                .then(
                                                    if (sel) Modifier.inkSurface(RoundedCornerShape(20.dp), elevation = 8.dp)
                                                    else Modifier.clip(RoundedCornerShape(20.dp)),
                                                )
                                                .clickable { viewModel.selectMovieDownloadQuality(q.quality) }
                                                .padding(horizontal = 14.dp, vertical = 10.dp),
                                        ) {
                                            Text(
                                                text = q.qualityLabel,
                                                color = if (sel) pal.onInk else pal.ink,
                                                fontSize = 13.5.sp,
                                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                                maxLines = 1,
                                                modifier = Modifier.weight(1f),
                                            )
                                            if (sel) {
                                                GlassIcon(GlassIconKind.CHECK, pal.onInk, size = 16.dp)
                                            }
                                        }
                                    }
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
                                .height(52.dp)
                                .inkSurface(RoundedCornerShape(999.dp), elevation = 12.dp)
                                .clickable(enabled = !sheet.starting) {
                                    viewModel.confirmMovieDownload()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 10.dp),
                            ) {
                                if (!sheet.starting) {
                                    GlassIcon(GlassIconKind.DOWNLOAD, pal.onInk, size = 17.dp)
                                    Spacer(modifier = Modifier.width(7.dp))
                                }
                                Text(
                                text = if (sheet.starting) {
                                    BrowseStrings.dlLoadingLinks(bnDl)
                                } else {
                                    BrowseStrings.dlStart(bnDl) +
                                        " • ${sheet.selectedSource}" +
                                        (qualities.firstOrNull {
                                            it.quality == sheet.selectedQuality
                                        }?.let { " • ${it.qualityLabel}" } ?: "")
                                },
                                color = pal.onInk, fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }


    // (v2.1.44) Play-button long-press: external player + the
    // same options as long-pressing content in a list.
    if (lpPlay) {
        val inLibrary = state.library.entries.any {
            it.url == item.url && it.providerName == item.providerName
        }
        val seLabel = playTarget?.let { ep ->
            listOfNotNull(ep.season?.let { "S$it" }, ep.episode?.let { "E$it" })
                .joinToString(" ")
        }?.ifBlank { null }
        LongPressMenu(
            pal = pal,
            item = item,
            cw = null,
            inLibrary = inLibrary,
            subtitle = seLabel,
            playLabel = when {
                resumeSec > 0 && seLabel != null -> "Continue $seLabel"
                seLabel != null -> "Play $seLabel"
                resumeSec > 0 -> "Resume"
                else -> "Play"
            },
            onDismiss = { lpPlay = false },
            onDetails = { lpPlay = false },
            onPlay = { lpPlay = false; viewModel.playDetails() },
            onPlayExternal = {
                lpPlay = false
                viewModel.playDetails(forceExternal = true)
            },
            onPlayFromBeginning = if (resumeSec > 0) {
                { lpPlay = false; viewModel.playDetails(fromBeginning = true) }
            } else null,
            onDownload = { lpPlay = false; viewModel.downloadDetails() },
            downloadLabel = if (item.type == "series" && details.episodes.isNotEmpty()) {
                if (details.seasonSel == "all") "Download all episodes"
                else "Download season"
            } else "Download",
            onMarkWatched = { lpPlay = false; viewModel.markWatchedItem(item) },
            onLibraryToggle = {
                lpPlay = false
                val entry = state.library.entries.firstOrNull {
                    it.url == item.url && it.providerName == item.providerName
                }
                if (entry != null) viewModel.toggleLibraryMembership(entry)
                else viewModel.addToLibraryAsPlanToWatch(item)
            },
            onRemove = null,
        )
    }

    // (v2.1.44) Episode long-press: that exact episode.
    lpEpisode?.let { ep ->
        val inLibrary = state.library.entries.any {
            it.url == item.url && it.providerName == item.providerName
        }
        val epResume = viewModel.resumeSecFor(item, ep.progressKey())
        val seLabel = listOfNotNull(
            ep.season?.let { "S$it" }, ep.episode?.let { "E$it" },
        ).joinToString(" ").ifBlank { episodeLabel(ep) }
        LongPressMenu(
            pal = pal,
            item = item,
            cw = null,
            inLibrary = inLibrary,
            subtitle = seLabel +
                (ep.name.trim().takeIf {
                    it.isNotBlank() && !it.equals("null", ignoreCase = true)
                }?.let { " — $it" } ?: ""),
            playLabel = if (epResume > 0) "Continue $seLabel" else "Play $seLabel",
            onDismiss = { lpEpisode = null },
            onDetails = { lpEpisode = null },
            onPlay = { lpEpisode = null; viewModel.playEpisode(ep) },
            onPlayExternal = {
                lpEpisode = null
                viewModel.playEpisode(ep, forceExternal = true)
            },
            onPlayFromBeginning = if (epResume > 0) {
                { lpEpisode = null; viewModel.playEpisode(ep, fromBeginning = true) }
            } else null,
            onDownload = { lpEpisode = null; viewModel.downloadEpisode(ep) },
            downloadLabel = "Download episode",
            onMarkWatched = { lpEpisode = null; viewModel.markEpisodeWatched(ep) },
            markWatchedLabel = "Mark episode as watched",
            onLibraryToggle = {
                lpEpisode = null
                val entry = state.library.entries.firstOrNull {
                    it.url == item.url && it.providerName == item.providerName
                }
                if (entry != null) viewModel.toggleLibraryMembership(entry)
                else viewModel.addToLibraryAsPlanToWatch(item)
            },
            onRemove = null,
        )
    }

    // (v2.1.44) Season long-press: that season's first episode
    // for play/external, whole season for download/watched.
    lpSeason?.let { opt ->
        val seasonEpisodes = viewModel.episodesForSeasonOpt(details, opt)
        val firstEp = seasonEpisodes.firstOrNull()
        val inLibrary = state.library.entries.any {
            it.url == item.url && it.providerName == item.providerName
        }
        val seasonLabel = when (opt) {
            "all" -> BrowseStrings.ALL_SEASONS
            "other" -> BrowseStrings.OTHER_EPISODES
            else -> details.seasonNames[opt.toIntOrNull() ?: -1]
                ?.takeIf { it.isNotBlank() }
                ?: BrowseStrings.seasonLabel(opt.toIntOrNull() ?: 1)
        }
        LongPressMenu(
            pal = pal,
            item = item,
            cw = null,
            inLibrary = inLibrary,
            subtitle = "$seasonLabel · ${seasonEpisodes.size} " +
                if (seasonEpisodes.size == 1) "Episode" else "Episodes",
            playLabel = "Play $seasonLabel",
            onDismiss = { lpSeason = null },
            onDetails = { lpSeason = null },
            onPlay = {
                lpSeason = null
                if (firstEp != null) viewModel.playEpisode(firstEp)
            },
            onPlayExternal = if (firstEp != null) {
                {
                    lpSeason = null
                    viewModel.playEpisode(firstEp, forceExternal = true)
                }
            } else null,
            onPlayFromBeginning = null,
            onDownload = { lpSeason = null; viewModel.downloadSeasonOpt(opt) },
            downloadLabel = "Download $seasonLabel",
            onMarkWatched = { lpSeason = null; viewModel.markSeasonWatched(opt) },
            markWatchedLabel = "Mark season as watched",
            onLibraryToggle = {
                lpSeason = null
                val entry = state.library.entries.firstOrNull {
                    it.url == item.url && it.providerName == item.providerName
                }
                if (entry != null) viewModel.toggleLibraryMembership(entry)
                else viewModel.addToLibraryAsPlanToWatch(item)
            },
            onRemove = null,
        )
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


/**
 * (v2.1.40 Design 1) Classify a provider tag for the preview's
 * Quality / Genre / Language chip groups: 0 = Quality,
 * 1 = Genre (default — nothing is dropped), 2 = Language.
 */
internal fun detailsTagGroup(tag: String): Int {
    val t = tag.trim().lowercase()
    if (t.isEmpty()) return 1
    val languages = listOf(
        "english", "hindi", "tamil", "telugu", "bengali", "bangla",
        "urdu", "malayalam", "kannada", "marathi", "punjabi",
        "gujarati", "odia", "oriya", "assamese", "nepali", "sinhala",
        "korean", "japanese", "chinese", "mandarin", "cantonese",
        "spanish", "french", "german", "italian", "portuguese",
        "russian", "arabic", "turkish", "indonesian", "malay",
        "thai", "vietnamese", "filipino", "tagalog", "persian",
        "farsi", "dual audio", "multi audio", "dubbed", "subbed",
    )
    if (languages.any { t == it || t.startsWith("$it ") || t.endsWith(" $it") }) return 2
    if (Regex("""\d{3,4}p""").containsMatchIn(t)) return 0
    val quality = listOf(
        "4k", "8k", "10bit", "8bit", "hdr", "dv", "dolby", "sdr",
        "av1", "hevc", "h264", "h265", "x264", "x265", "bluray",
        "blu-ray", "web-dl", "webdl", "webrip", "web rip", "hdrip",
        "hdts", "hdtc", "camrip", "remux", "imax", "3d", "atmos",
        "dts", "aac", "mp3", "flac", "uhd", "fhd", "hd", "sd",
        "predvd", "dvdrip", "brrip", "bdrip",
    )
    // Word-level match only: "Adventure" must not match "dv",
    // and a genre containing "hd" letters is not a quality tag.
    if (t.contains("web-dl") || t.contains("web rip") || t.contains("blu-ray")) return 0
    val words = t.split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
    if (quality.any { it in words || t == it }) return 0
    return 1
}
