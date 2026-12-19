package app.netlify.zaynplay.ui.browse

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.layout.ContentScale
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
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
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
import app.netlify.zaynplay.ui.home.effectivePosterHeaders
import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynGlyphIcon
import app.netlify.zaynplay.ui.home.ZaynIconTile
import app.netlify.zaynplay.ui.home.ProviderIcon
import app.netlify.zaynplay.ui.home.ZaynLetterTile
import app.netlify.zaynplay.ui.home.ZaynTiles
import kotlinx.coroutines.async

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
    val dark = isSystemInDarkTheme()
    val tokens = if (dark) smokyBrowseTokens() else null

    val state by viewModel.uiState.collectAsState()
    val details = state.details ?: return
    // (v2.2.7 owner video: photo/content arrived piece by piece)
    // Bounded reveal gate: a brief full-page skeleton, then the
    // whole page together. Reveal when details settled AND the
    // one locked hero bitmap is loaded AND (series) the first
    // episode thumbs are loaded — capped 700 ms after settle,
    // then reveal anyway. Known/instant data reveals with no
    // artificial delay; cast never gates. Once revealed for a
    // title it never re-gates (fresh data updates in place).
    // (details speed, owner order) Instant paint from known
    // data: a real known title (card / fresh cache / healed
    // store) paints the page on the first frame — title/meta/
    // buttons real, missing sections keep their matched
    // skeletons. A known tapped-card image (backdrop, else
    // poster) also reveals at once and paints immediately
    // while the full details load behind it — click shows the
    // image first, then the rest arrives. Only a blank/
    // "Untitled" title with NO known image keeps the
    // reveal-together gate below, because there is no real
    // text or image to paint yet.
    val knownTitle = details.item.title.trim()
        .takeIf {
            it.isNotBlank() &&
                !it.equals("null", ignoreCase = true) &&
                !it.equals("Untitled", ignoreCase = true)
        }
    val knownBackdrop = details.backgroundPoster
        .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        ?: details.item.backgroundPoster
            .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        ?: ""
    val knownPoster = details.item.poster
        .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        ?: ""
    var revealed by remember(details.item.id) {
        mutableStateOf(
            knownTitle != null || knownBackdrop.isNotBlank() || knownPoster.isNotBlank(),
        )
    }
    var heroReady by remember(details.item.id) { mutableStateOf(false) }
    var thumbsReady by remember(details.item.id) { mutableStateOf(false) }
    // Progress rows landing recompose resume/watch state.
    val progressTick = state.progressTick
    // (v2.1.64 matched loading) ONE shimmer phase for every
    // not-yet-loaded section (title/meta/genre/description/cast/
    // episodes): they pulse together and swap to the real content
    // in the same frame when the single details reply lands,
    // instead of blank gaps and "Loading..." text popping in at
    // different moments. Real data already known (feed title,
    // poster, healed synopsis) still paints instantly — only the
    // missing sections skeleton.
    // (details speed) Alpha as State, read only in graphicsLayer
    // (draw phase) inside DetailsSkeletonBox / hero skeleton:
    // reading the animated Float here recomposed this whole
    // screen every animation frame while gated (VM scans +
    // episode filters included), competing with the reveal
    // frame. Colour is the pulse maximum; the layer alpha
    // scales it to the exact same 0.16..0.38 pulse as before.
    val skeletonAlphaState = rememberDetailsSkeletonAlpha(details.loading || !revealed)
    val skeletonColor = pal.ink2.copy(alpha = 0.38f)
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

    val appContext = LocalContext.current.applicationContext
    // (v2.2.3 owner order, instant-image order) ONE hero image,
    // locked at open from what is already known about the
    // tapped card: the wide backdrop when known, else the card
    // poster — painted immediately (below) while the full
    // details load. A backdrop that only arrives with the
    // details reply never swaps a poster that already painted,
    // and a poster never swaps a known backdrop: one locked
    // image, no image -> different image. The only switch is
    // a load FAILURE of an image that never painted, which
    // falls back to the other known image. When nothing is
    // known at open, the first image the reply/heal supplies
    // is adopted and locked the same way.
    val backdropUrl = details.backgroundPoster
        .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        ?: item.backgroundPoster
            .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        ?: ""
    val posterUrl = item.poster
        .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        ?: ""
    var heroUrl by remember(details.item.id) {
        mutableStateOf<String?>(
            knownBackdrop.ifBlank { knownPoster }.ifBlank { null },
        )
    }
    var heroFallbackTried by remember(details.item.id) { mutableStateOf(false) }
    // Nothing known at open: adopt the first real image that
    // arrives (backdrop preferred when both land together);
    // a settled reply with no image at all releases the gate.
    LaunchedEffect(details.item.id, backdropUrl, posterUrl, details.loading, details.error) {
        if (heroUrl != null) return@LaunchedEffect
        val adopt = backdropUrl.ifBlank { posterUrl }
        if (adopt.isNotBlank()) {
            heroUrl = adopt
        } else if (!details.loading || details.error != null) {
            heroReady = true
        }
    }
    // Load the locked hero on the priority lane (shared flight
    // with the hero PosterImage below); one retry, matching
    // PosterImage, before a never-painted failure may fall
    // back to the other known image. backdropUrl/posterUrl
    // are keys so a hero that failed before the other image
    // arrived (reply backdrop / healed poster) can still fall
    // back to it — a hero that loaded fine simply re-peeks
    // and never swaps.
    LaunchedEffect(details.item.id, heroUrl, backdropUrl, posterUrl) {
        val url = heroUrl ?: return@LaunchedEffect
        val loaded = PosterLoader.load(
            appContext, url, 1200, item.effectivePosterHeaders(), priority = true,
        ) ?: run {
            kotlinx.coroutines.delay(250L)
            PosterLoader.load(
                appContext, url, 1200, item.effectivePosterHeaders(), priority = true,
            )
        }
        if (loaded != null) {
            heroReady = true
            return@LaunchedEffect
        }
        val fallback = listOf(backdropUrl, posterUrl)
            .firstOrNull { it.isNotBlank() && it != url }
        if (fallback != null && !heroFallbackTried && heroUrl == url) {
            heroFallbackTried = true
            heroUrl = fallback
        } else if (fallback == null && details.loading) {
            // The other image may still arrive with the reply;
            // the backdropUrl key re-runs this then. The gate's
            // 700 ms cap still bounds the reveal.
        } else {
            heroReady = true
        }
    }
    // (details speed) Poster pre-warm, tapped title only:
    // when no backdrop is known the card poster IS the locked
    // hero and paints immediately; decode it at hero size in
    // parallel with the details fetch (shared flight with the
    // hero painter) so the 1200px bitmap lands as early as
    // possible. The card-size decode already paints the first
    // frame (see the hero underlay below).
    LaunchedEffect(details.item.id) {
        if (backdropUrl.isNotBlank()) return@LaunchedEffect
        val poster = item.poster
            .takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
            ?: return@LaunchedEffect
        PosterLoader.load(
            appContext, poster, 1200, item.effectivePosterHeaders(), priority = true,
        )
    }
    // (v2.2.7) First episode thumbs load in parallel behind
    // the reveal gate — exact same maxPx/headers EpisodeRowView
    // paints with, so reveal paints them from cache. This is
    // the visible page's own images, not background prefetch
    // (the dead PosterLoader.prefetch effect is removed; cast
    // photos fill in after reveal, never gate it).
    val firstThumbUrls = visibleEpisodes.take(4)
        .map { it.posterUrl.ifBlank { item.poster } }
        .filter { it.isNotBlank() && !it.equals("null", ignoreCase = true) }
        .distinct()
    LaunchedEffect(details.item.id, details.loading, firstThumbUrls) {
        if (revealed || thumbsReady) return@LaunchedEffect
        if (details.loading) return@LaunchedEffect
        if (item.type != "series" || firstThumbUrls.isEmpty()) {
            thumbsReady = true
            return@LaunchedEffect
        }
        kotlinx.coroutines.coroutineScope {
            firstThumbUrls.map { url ->
                async {
                    PosterLoader.load(appContext, url, 384, item.effectivePosterHeaders(), priority = true)
                }
            }.forEach { it.await() }
        }
        thumbsReady = true
    }
    // (v2.2.7) Reveal together; 700 ms cap after settle so a
    // slow hero/thumb can never hold the page hostage. Error
    // settles the same way (loading=false) and reveals with
    // whatever hero is in hand.
    LaunchedEffect(details.item.id, details.loading, heroReady, thumbsReady) {
        if (!details.loading && heroReady && thumbsReady) revealed = true
    }
    LaunchedEffect(details.item.id, details.loading) {
        if (details.loading || revealed) return@LaunchedEffect
        kotlinx.coroutines.delay(700L)
        revealed = true
    }
    // (repo-fix round, owner 22:17) Even with no known title/
    // poster, the full-page skeleton must not hold for the whole
    // load: reveal the real layout (honest section skeletons)
    // after a brief 1.5 s together-wait, then real data fills in
    // place. Bounded load + Retry owns the failure path.
    LaunchedEffect(details.item.id) {
        if (revealed) return@LaunchedEffect
        kotlinx.coroutines.delay(1_500L)
        revealed = true
    }
    // (v2.2.9 owner order: Details FIRST, then server) Only
    // once the page has revealed together may the CNC mirror
    // warm start; download polling likewise waits for reveal
    // instead of doing invisible work behind the skeleton.
    LaunchedEffect(revealed, details.item.id) {
        if (revealed) {
            viewModel.onDetailsRevealed(details.item.id)
            viewModel.startDetailsDownloadPolling()
        }
    }

    // (v2.1.38) Live per-episode/movie download states while visible.
    DisposableEffect(details.item.id) {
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

    if (!revealed) {
        // (v2.2.7) Full-page skeleton in the real layout (340dp
        // hero, Play bar, actions, synopsis / episode rows)
        // with a working back button, while the gate above
        // waits for details + hero + first thumbs together.
        Column(
            modifier = Modifier.fillMaxSize().background(gradBgBrush(pal)),
        ) {
            Box(
                modifier = Modifier.fillMaxWidth().height(340.dp)
                    .drawBehind {
                        drawRect(
                            skeletonColor.copy(
                                alpha = 0.16f + 0.22f * skeletonAlphaState.value,
                            ),
                        )
                    },
            ) {
                Box(
                    modifier = Modifier
                        .statusBarsPadding()
                        .padding(top = 10.dp, start = 14.dp)
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(Color(0x993A3A3A), Color(0x99000000))))
                        .border(1.dp, Color.White.copy(alpha = 0.20f), CircleShape)
                        .clickable { onBack() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(text = "\u2190", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
                }
                Column(
                    modifier = Modifier.align(Alignment.BottomStart)
                        .padding(start = 18.dp, end = 18.dp, bottom = 16.dp),
                ) {
                    DetailsSkeletonBox(
                        skeletonColor, skeletonAlphaState,
                        Modifier.width(220.dp).height(26.dp),
                        RoundedCornerShape(99.dp),
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    DetailsSkeletonBox(
                        skeletonColor, skeletonAlphaState,
                        Modifier.width(150.dp).height(14.dp),
                        RoundedCornerShape(99.dp),
                    )
                }
            }
            Column(modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 4.dp)) {
                DetailsSkeletonBox(
                    skeletonColor, skeletonAlphaState,
                    Modifier.fillMaxWidth().height(54.dp),
                    RoundedCornerShape(16.dp),
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    DetailsSkeletonBox(
                        skeletonColor, skeletonAlphaState,
                        Modifier.weight(1f).height(46.dp),
                        RoundedCornerShape(14.dp),
                    )
                    DetailsSkeletonBox(
                        skeletonColor, skeletonAlphaState,
                        Modifier.weight(1f).height(46.dp),
                        RoundedCornerShape(14.dp),
                    )
                }
                Spacer(modifier = Modifier.height(18.dp))
                repeat(3) {
                    DetailsSkeletonBox(
                        skeletonColor, skeletonAlphaState,
                        Modifier.fillMaxWidth(if (it == 2) 0.55f else 1f).height(14.dp),
                        RoundedCornerShape(99.dp),
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                }
                if (item.type == "series") {
                    Spacer(modifier = Modifier.height(10.dp))
                    repeat(3) {
                        Row {
                            DetailsSkeletonBox(
                                skeletonColor, skeletonAlphaState,
                                Modifier.size(width = 116.dp, height = 66.dp),
                                RoundedCornerShape(11.dp),
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                DetailsSkeletonBox(
                                    skeletonColor, skeletonAlphaState,
                                    Modifier.width(160.dp).height(14.dp),
                                    RoundedCornerShape(99.dp),
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                DetailsSkeletonBox(
                                    skeletonColor, skeletonAlphaState,
                                    Modifier.width(100.dp).height(11.dp),
                                    RoundedCornerShape(99.dp),
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                    }
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(gradBgBrush(pal)),
        contentPadding = PaddingValues(bottom = 112.dp), // (v2.1.30) clear the floating pill nav
    ) {
        item {
            // Hero (Design 1: 340dp, full-bleed): backdrop +
            // scrim + badge/title/meta on the hero + back button.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(340.dp),
            ) {
                // (instant-image order) The one locked hero
                // (see heroUrl above) paints on the first frame:
                // the same image's already-decoded card-size
                // bitmap (512px, in memory from the tapped card)
                // underlays the 1200px hero load, so the click
                // shows the real image at once — no grey
                // placeholder, no different-image swap, only a
                // resolution upgrade of the same image inside
                // the fixed 340dp hero (no layout jump). The
                // skeleton remains only when no image is known
                // at all yet.
                val revealedHero = heroUrl
                if (revealedHero == null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .drawBehind {
                                drawRect(
                                    skeletonColor.copy(
                                        alpha = 0.16f + 0.22f * skeletonAlphaState.value,
                                    ),
                                )
                            },
                    )
                } else {
                    val instantBitmap = remember(revealedHero) {
                        PosterLoader.peek(revealedHero, 512)
                    }
                    if (instantBitmap != null) {
                        Image(
                            bitmap = instantBitmap,
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    }
                    PosterImage(
                        url = revealedHero,
                        // (v2.1.43) Same provider headers as the card
                        // poster (prefetch had them, hero painter didn't).
                        headers = item.effectivePosterHeaders(),
                        contentDescription = item.title.ifBlank { "Poster" },
                        modifier = Modifier.fillMaxSize(),
                        targetMaxPx = 1200,
                        priority = true,
                        noFade = true,
                        // The instant underlay is the real image;
                        // an opaque placeholder over it would hide
                        // it until the 1200px bitmap lands.
                        showPlaceholder = instantBitmap == null,
                        // Final failure of a never-painted hero:
                        // fall back to the other known image
                        // (the load effect above makes the same
                        // switch; whichever fires first wins and
                        // heroFallbackTried stops the other).
                        onError = {
                            if (!heroFallbackTried && heroUrl == revealedHero) {
                                val fallback = listOf(backdropUrl, posterUrl)
                                    .firstOrNull { it.isNotBlank() && it != revealedHero }
                                if (fallback != null) {
                                    heroFallbackTried = true
                                    heroUrl = fallback
                                }
                            }
                        },
                    )
                }
                // (v2.1.40 Design 1 "Cinematic Hero", preview
                // zayn-play-details-page-preview) Full-hero scrim:
                // rgba(0,0,0,.25) -> transparent 35% ->
                // rgba(0,0,0,.55) 72% -> black (light: page bg).
                val fadeTo = if (dark) Color(0xFF262626) else Color(0xFFEDEDED) // (v2.6.8 grey) fade into the grey page gradient
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                0f to Color.Black.copy(alpha = 0.25f),
                                0.35f to Color.Transparent,
                                0.72f to fadeTo.copy(alpha = 0.55f),
                                1f to fadeTo,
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
                        .padding(start = 18.dp, end = 18.dp, bottom = 16.dp),
                ) {
                    if (item.type.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(ZaynTiles.playback.first, ZaynTiles.playback.second),
                                    ),
                                )
                                .clickable { viewModel.openTypeList(item.type) }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            ZaynGlyphIcon(ZaynGlyph.FILM, Color.White, size = 16.dp)
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = item.type.uppercase(),
                                color = Color.White, fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.2.sp,
                            )
                        }
                    }
                    if (item.title.isBlank()) {
                        DetailsSkeletonBox(
                            skeletonColor, skeletonAlphaState,
                            Modifier.padding(top = 10.dp).width(230.dp).height(30.dp),
                            RoundedCornerShape(8.dp),
                        )
                    } else Text(
                        text = item.title,
                        style = gradHeadingStyle(pal, 30.sp, FontWeight.ExtraBold),
                        lineHeight = 34.sp,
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
                                    color = pal.ink2, fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium, lineHeight = 20.sp,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .clickable { viewModel.openYearSearch(displayYear) }
                                        .padding(horizontal = 4.dp, vertical = 6.dp),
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
                                    withStyle(SpanStyle(color = tokens?.star ?: pal.ink, fontWeight = FontWeight.ExtraBold)) {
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
                                    color = pal.ink2, fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium, lineHeight = 20.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            // (v2.1.64) Genre/runtime still loading:
                            // matched skeleton pill in the same meta
                            // line, so the line does not grow/shift
                            // when they land together.
                            if (details.loading && metaGenres.isEmpty()) {
                                Spacer(modifier = Modifier.width(8.dp))
                                DetailsSkeletonBox(
                                    skeletonColor, skeletonAlphaState,
                                    Modifier.width(72.dp).height(14.dp),
                                    RoundedCornerShape(99.dp),
                                )
                            }
                        }
                    } else if (details.loading) {
                        DetailsSkeletonBox(
                            skeletonColor, skeletonAlphaState,
                            Modifier.padding(top = 8.dp).width(190.dp).height(14.dp),
                            RoundedCornerShape(99.dp),
                        )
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
                        .statusBarsPadding()
                        .padding(top = 10.dp, start = 14.dp)
                        .size(52.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(Color(0x993A3A3A), Color(0x99000000))))
                        .border(1.dp, Color.White.copy(alpha = 0.20f), CircleShape)
                        .clickable { onBack() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(text = "\u2190", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
        }
        item {
            // (v2.1.40 Design 1) Body (preview `.d1 .body`):
            // padding 4px top, 18px sides; Play is the first
            // element, directly under the hero.
            Column(modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 4.dp)) {
                // Play (preview `.play`): full width, 54dp, radius
                // 16, white gradient, black 17sp ExtraBold.
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(gradSelectedBrush(pal))
                        .height(54.dp)
                        .combinedClickable(
                            onClick = { viewModel.playDetails() },
                            onLongClick = { lpPlay = true },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ZaynGlyphIcon(ZaynGlyph.PLAY, pal.onGradient, size = 24.dp)
                        Spacer(modifier = Modifier.width(7.dp))
                        Text(
                            text = when {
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
                            color = pal.onGradient,
                            fontSize = 17.sp,
                            fontWeight = FontWeight.ExtraBold,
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
                            .height(4.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(gradTrackBrush(pal)),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(frac.coerceIn(0.02f, 1f))
                                .height(4.dp)
                                .clip(RoundedCornerShape(99.dp))
                                .background(
                                    Brush.linearGradient(
                                        listOf(ZaynTiles.playback.first, ZaynTiles.playback.second),
                                    ),
                                ),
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
                            .clip(RoundedCornerShape(15.dp))
                            .then(
                                if (isPtw) Modifier.background(gradSelectedBrush(pal))
                                else Modifier.background(gradCardBrush(pal)).border(1.dp, pal.line, RoundedCornerShape(15.dp)),
                            )
                            .height(54.dp)
                            .clickable { viewModel.togglePlanToWatch(item) }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ZaynIconTile(
                                if (isPtw) ZaynGlyph.CHECK else ZaynGlyph.LIBRARY,
                                if (isPtw) ZaynTiles.update else ZaynTiles.profiles,
                                size = 28.dp,
                            )
                            Spacer(modifier = Modifier.width(7.dp))
                            Text(
                                text = "Plan to Watch",
                                color = if (isPtw) pal.onGradient else pal.ink,
                                fontSize = 15.sp, fontWeight = FontWeight.Bold,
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
                            .clip(RoundedCornerShape(15.dp))
                            .background(gradCardBrush(pal))
                            .border(1.dp, pal.line, RoundedCornerShape(15.dp))
                            .height(54.dp)
                            .clickable { viewModel.downloadDetails() }
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ZaynIconTile(ZaynGlyph.DOWNLOAD, ZaynTiles.update, size = 28.dp)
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
                                text = dlLabel, color = pal.ink, fontSize = 15.sp,
                                fontWeight = FontWeight.Bold, maxLines = 1,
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
                        .padding(start = 18.dp, end = 18.dp, top = 24.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ZaynIconTile(ZaynGlyph.LIST, ZaynTiles.language)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(text = BrowseStrings.EPISODES, style = gradHeadingStyle(pal, 16.sp, FontWeight.Bold))
                    }
                    if (visibleEpisodes.isNotEmpty()) {
                        val seasonName = when (details.seasonSel) {
                            "all" -> BrowseStrings.ALL_SEASONS
                            "other" -> BrowseStrings.OTHER_EPISODES
                            else -> BrowseStrings.seasonLabel(details.seasonSel.toIntOrNull() ?: 1)
                        }
                        Text(
                            text = "$seasonName · ${visibleEpisodes.size} " +
                                if (visibleEpisodes.size == 1) "Episode" else "Episodes",
                            color = pal.ink2, fontSize = 12.sp,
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
                            .padding(start = 18.dp, end = 18.dp, top = 12.dp)
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(26.dp))
                            .background(gradCardBrush(pal))
                            .border(1.dp, pal.line, RoundedCornerShape(26.dp))
                            .padding(14.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ZaynIconTile(ZaynGlyph.DOWNLOAD, ZaynTiles.update)
                            Spacer(modifier = Modifier.width(11.dp))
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
                                    color = pal.ink, fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(99.dp))
                                        .background(gradChipBrush(pal))
                                        .border(1.dp, pal.line, RoundedCornerShape(99.dp))
                                        .clickable { viewModel.cancelSeasonDownload() }
                                        .padding(horizontal = 16.dp, vertical = 11.dp),
                                )
                            } else if (doneN < visibleEpisodes.size) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(99.dp))
                                        .background(gradSelectedBrush(pal))
                                        .clickable { viewModel.downloadSeason() }
                                        .padding(horizontal = 16.dp, vertical = 11.dp),
                                ) {
                                    ZaynGlyphIcon(ZaynGlyph.DOWNLOAD, pal.onGradient, size = 18.dp)
                                    Spacer(modifier = Modifier.width(5.dp))
                                    Text(
                                        text = if (details.seasonSel == "all") {
                                            BrowseStrings.downloadAll(bnDl)
                                        } else {
                                            BrowseStrings.downloadSeason(bnDl)
                                        },
                                        color = pal.onGradient, fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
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
                                    .background(
                                        Brush.linearGradient(
                                            listOf(ZaynTiles.update.first, ZaynTiles.update.second),
                                        ),
                                    ),
                            )
                        }
                    }
                }
            }
            if (details.episodes.isEmpty() && details.loading) {
                // (v2.1.64) Episode skeleton rows in the real row
                // shape (116x66 thumb + lines), same shimmer as
                // every other section — content and text load
                // visually together, then swap in one frame.
                items(3) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 18.dp, vertical = 8.dp),
                    ) {
                        DetailsSkeletonBox(
                            skeletonColor, skeletonAlphaState,
                            Modifier.width(116.dp).height(66.dp),
                            RoundedCornerShape(11.dp),
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                            DetailsSkeletonBox(skeletonColor, skeletonAlphaState, Modifier.fillMaxWidth(0.7f).height(14.dp), RoundedCornerShape(99.dp))
                            DetailsSkeletonBox(skeletonColor, skeletonAlphaState, Modifier.fillMaxWidth(0.45f).height(11.dp), RoundedCornerShape(99.dp))
                        }
                    }
                }
            } else if (details.episodes.isEmpty() && !details.loading && details.error == null) {
                item {
                    Text(
                        text = BrowseStrings.NO_EPISODES,
                        color = pal.ink2,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 12.dp),
                    )
                }
            } else {
                itemsIndexed(
                    visibleEpisodes,
                    key = { index, ep ->
                        index.toString() + "-" + (ep.season?.toString() ?: "x") + "-" +
                            (ep.episode?.toString() ?: ep.name) + "-" + ep.data
                    },
                ) { epIndex, ep ->
                    Box(modifier = Modifier.padding(horizontal = 10.dp)) {
                        val epDl = state.episodeDownloads[viewModel.episodeDownloadKey(ep)]
                        val watch = viewModel.episodeWatchState(item, ep)
                        EpisodeRowView(
                            pal, ep, item.poster,
                            posterHeaders = item.effectivePosterHeaders(),
                            priority = epIndex < 4,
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
        // (v2.1.40 series preview) Provider / chips / synopsis
        // below the episode list (movies: directly below actions).
        item {
            Column(modifier = Modifier.padding(start = 18.dp, end = 18.dp)) {
                // (v2.1.40 Design 1) Provider below the buttons
                // (preview `.provider`, margin-top 20): 30dp tile
                // radius 9, name 13.5 SemiBold. (v2.1.97) No URL
                // under the provider name for any provider.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .padding(top = 20.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(26.dp))
                        .background(gradCardBrush(pal))
                        .border(1.dp, pal.line, RoundedCornerShape(26.dp))
                        .clickable { viewModel.openProviderList() }
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                ) {
                    // (v2.1.67) Real provider icon + name.
                    // (v2.1.75) Pass the stamped/registry icon —
                    // name-only showed the letter tile here too.
                    val regProv = state.providers.firstOrNull {
                        (item.repoId.isBlank() || it.repoId == item.repoId) &&
                            (it.name == item.providerName || it.name == item.apiName ||
                                (it.pluginName.isNotBlank() && it.pluginName == item.providerName))
                    }
                    ProviderIcon(
                        name = item.providerName, size = 38.dp,
                        pluginName = item.providerPluginName.ifBlank { regProv?.pluginName ?: "" },
                        iconUrl = item.providerIconUrl.ifBlank { regProv?.iconUrl ?: "" },
                    )
                    Spacer(modifier = Modifier.width(9.dp))
                    Text(
                        text = item.providerName, color = pal.ink, fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(
                                top = if (gi == 0) 20.dp else 16.dp, bottom = 8.dp,
                            ),
                        ) {
                            val (glyph, tile) = when (label) {
                                "Quality" -> ZaynGlyph.EYE to ZaynTiles.media
                                "Language" -> ZaynGlyph.GLOBE to ZaynTiles.language
                                else -> ZaynGlyph.GRID to ZaynTiles.profiles
                            }
                            ZaynIconTile(glyph, tile, size = 24.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = label.uppercase(),
                                color = pal.ink2, fontSize = 11.sp,
                                fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp,
                            )
                        }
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
                            DetailsSkeletonBox(
                                skeletonColor, skeletonAlphaState,
                                Modifier.width(72.dp).height(32.dp),
                                RoundedCornerShape(99.dp),
                            )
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
                                    .padding(horizontal = 4.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
                // (v2.1.34) Next airing, only when the provider gave a
                // real episode/date (preformatted in parseDetails).
                if (details.nextAiringText.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 14.dp),
                    ) {
                        ZaynIconTile(ZaynGlyph.CALENDAR, ZaynTiles.media, size = 26.dp)
                        Spacer(modifier = Modifier.width(9.dp))
                        Text(
                            text = details.nextAiringText,
                            color = pal.ink, fontSize = 13.5.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                if (provider?.healthBad == true) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 12.dp),
                    ) {
                        ZaynIconTile(ZaynGlyph.INFO, ZaynTiles.playback, size = 26.dp)
                        Spacer(modifier = Modifier.width(9.dp))
                        Text(text = BrowseStrings.providerProblem(viewModel.isBengali()), color = pal.ink, fontSize = 13.sp)
                    }
                }
                // (v2.1.29 Bug 21) Fetch failure: honest error + retry,
                // never a fake "No description".
                if (details.error != null) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(top = 16.dp),
                    ) {
                        ZaynIconTile(ZaynGlyph.INFO, ZaynTiles.playback)
                        Spacer(modifier = Modifier.width(11.dp))
                        Text(
                            text = details.error,
                            color = pal.ink2, fontSize = 14.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(gradChipBrush(pal))
                                .border(1.dp, pal.line, RoundedCornerShape(999.dp))
                                .clickable { viewModel.retryDetails() }
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            ZaynGlyphIcon(ZaynGlyph.UPDATE, ZaynTiles.update.first, size = 18.dp)
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = BrowseStrings.retry(viewModel.isBengali()),
                                color = pal.ink, fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                // Synopsis (`.ddesc`): margin-top 16, #d6d6e2 (dark) /
                // ink (light), 14px, line-height 1.6 (22.4px).
                // (v2.1.64) Blank synopsis while loading = matched
                // skeleton lines (same shimmer as title/genre/cast),
                // not a "Loading description" line that then jumps
                // to a full paragraph.
                if (details.syn.isBlank() && details.loading) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(9.dp),
                        modifier = Modifier.padding(top = 20.dp),
                    ) {
                        DetailsSkeletonBox(skeletonColor, skeletonAlphaState, Modifier.fillMaxWidth().height(14.dp), RoundedCornerShape(99.dp))
                        DetailsSkeletonBox(skeletonColor, skeletonAlphaState, Modifier.fillMaxWidth().height(14.dp), RoundedCornerShape(99.dp))
                        DetailsSkeletonBox(skeletonColor, skeletonAlphaState, Modifier.fillMaxWidth(0.55f).height(14.dp), RoundedCornerShape(99.dp))
                    }
                }
                val syn = details.syn.ifBlank {
                    when {
                        details.loading -> ""
                        details.error != null -> ""
                        else -> BrowseStrings.NO_DESC
                    }
                }
                val shownSyn = if (!synExpanded && syn.length > 220) syn.take(220) + "…" else syn
                if (shownSyn.isNotBlank()) Text(
                    text = shownSyn,
                    color = if (dark) tokens!!.desc else pal.ink,
                    fontSize = 14.sp, lineHeight = 23.sp,
                    modifier = Modifier.padding(top = 20.dp),
                )
                if (syn.length > 220) {
                    Text(
                        text = if (synExpanded) BrowseStrings.READ_LESS else BrowseStrings.READ_MORE,
                        // (v2.1.25 full-app audit) Smoky amber link in
                        // dark (was the off-token red #FF5347); light
                        // keeps its existing red.
                        color = if (dark) tokens!!.amber else pal.ink,
                        fontSize = 15.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .padding(top = 8.dp)
                            .clickable { synExpanded = !synExpanded }
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                    )
                }
            }
        }
        // Cast (`.dcast`): 19px/800, margin 18/2/10 — directly on the
        // background, no glass card.
        if (details.cast.isNotEmpty()) {
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 24.dp, bottom = 12.dp),
                ) {
                    ZaynIconTile(ZaynGlyph.USERS, ZaynTiles.profiles)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Cast",
                        style = gradHeadingStyle(pal, 16.sp, FontWeight.Bold),
                    )
                }
            }
            item {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    contentPadding = PaddingValues(horizontal = 18.dp),
                ) {
                    itemsIndexed(details.cast, key = { index, member -> "${member.name}|$index" }, contentType = { _, _ -> "cast" }) { _, member ->
                        CastFigure(pal, member) { viewModel.openCastSearch(member.name) }
                    }
                }
            }
        } else if (details.loading) {
            // (v2.1.64) Cast skeleton in the exact cast-row shape
            // (56dp figure + name bar), same shimmer — the row no
            // longer appears from nowhere after everything else.
            item {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    modifier = Modifier.padding(start = 18.dp, end = 18.dp, top = 24.dp),
                ) {
                    repeat(5) {
                        Column(
                            modifier = Modifier.width(72.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            DetailsSkeletonBox(
                                skeletonColor, skeletonAlphaState,
                                Modifier.size(56.dp),
                                RoundedCornerShape(26.dp),
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            DetailsSkeletonBox(
                                skeletonColor, skeletonAlphaState,
                                Modifier.width(48.dp).height(10.dp),
                                RoundedCornerShape(99.dp),
                            )
                        }
                    }
                }
            }
        } else if (details.error == null) {
            item {
                Text(
                    text = BrowseStrings.NO_CAST,
                    color = pal.ink2,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(start = 16.dp, top = 18.dp),
                )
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
                    .clip(RoundedCornerShape(26.dp))
                    .background(gradSheetBrush(pal))
                    .border(1.dp, pal.line, RoundedCornerShape(26.dp))
                    .padding(18.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ZaynIconTile(ZaynGlyph.DOWNLOAD, ZaynTiles.update, size = 40.dp)
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.title,
                            style = gradHeadingStyle(pal, 18.sp, FontWeight.ExtraBold),
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = if (sheet.titleLabel.isNotBlank()) {
                                sheet.titleLabel + " • " +
                                    BrowseStrings.dlChoose(bnDl)
                            } else {
                                BrowseStrings.dlChoose(bnDl)
                            },
                            color = pal.ink2, fontSize = 13.sp,
                            modifier = Modifier.padding(top = 2.dp, bottom = 4.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                when {
                    sheet.loading && sheet.options.isEmpty() -> Text(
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
                                color = pal.onGradient, fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(gradSelectedBrush(pal))
                                    .clickable { viewModel.retryDownloadSheet() }
                                    .padding(horizontal = 20.dp, vertical = 13.dp),
                            )
                            Text(
                                text = if (bnDl) "বন্ধ করুন" else "Close",
                                color = pal.ink, fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(gradChipBrush(pal))
                                    .border(1.dp, pal.line, RoundedCornerShape(99.dp))
                                    .clickable { viewModel.closeMovieDownloadSheet() }
                                    .padding(horizontal = 20.dp, vertical = 13.dp),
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
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 6.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(
                                                if (sel) gradSelectedBrush(pal)
                                                else gradChipBrush(pal),
                                            )
                                            .border(1.dp, pal.line, RoundedCornerShape(16.dp))
                                            .clickable { viewModel.selectMovieDownloadSource(src) }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                    ) {
                                        ZaynIconTile(ZaynGlyph.SERVER, ZaynTiles.forName(src), size = 30.dp)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = src,
                                            color = if (sel) pal.onGradient else pal.ink,
                                            fontSize = 14.5.sp,
                                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (sel) {
                                            ZaynGlyphIcon(ZaynGlyph.CHECK, pal.onGradient, size = 17.dp)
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
                                for (q in qualities) {
                                    val sel = q.quality == sheet.selectedQuality
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(bottom = 6.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(
                                                if (sel) gradSelectedBrush(pal)
                                                else gradChipBrush(pal),
                                            )
                                            .border(1.dp, pal.line, RoundedCornerShape(16.dp))
                                            .clickable { viewModel.selectMovieDownloadQuality(q.quality) }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                    ) {
                                        ZaynIconTile(ZaynGlyph.EYE, ZaynTiles.forName(q.qualityLabel), size = 30.dp)
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = q.qualityLabel,
                                            color = if (sel) pal.onGradient else pal.ink,
                                            fontSize = 14.5.sp,
                                            fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                            maxLines = 1,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (sel) {
                                            ZaynGlyphIcon(ZaynGlyph.CHECK, pal.onGradient, size = 17.dp)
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
                                .clip(RoundedCornerShape(16.dp))
                                .background(gradSelectedBrush(pal))
                                .clickable(enabled = !sheet.starting) {
                                    viewModel.confirmMovieDownload()
                                }
                                .padding(vertical = 16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(horizontal = 10.dp),
                            ) {
                                ZaynGlyphIcon(ZaynGlyph.DOWNLOAD, pal.onGradient, size = 20.dp)
                                Spacer(modifier = Modifier.width(7.dp))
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
                                    color = pal.onGradient, fontSize = 15.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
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
            onPlayExternal = { lpItem = null; viewModel.playItem(rec, forceExternal = true) },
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

/**
 * (v2.1.64 matched loading) One shared shimmer phase for every
 * Details skeleton section. Only runs while [active] (details
 * fetch in flight) so a settled screen never recomposes for it.
 */
@Composable
private fun rememberDetailsSkeletonAlpha(active: Boolean): State<Float> {
    if (!active) return remember { mutableStateOf(0.5f) }
    val transition = rememberInfiniteTransition(label = "detailsSkeleton")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "detailsSkeletonAlpha",
    )
}

/** (v2.1.64) One skeleton block in the shared shimmer colour. */
@Composable
private fun DetailsSkeletonBox(
    color: Color,
    alphaState: State<Float>,
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(8.dp),
) {
    // Pulse in the draw phase only (see skeletonAlphaState):
    // color carries the 0.38 maximum, layer alpha scales it
    // to 0.16..0.38 exactly as the old per-frame colour did.
    Box(
        modifier = modifier
            .graphicsLayer {
                alpha = (0.16f + 0.22f * alphaState.value) / 0.38f
            }
            .clip(shape).background(color),
    )
}
