package app.netlify.zaynplay.ui.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.zaynplay.ui.home.HomeItem
import app.netlify.zaynplay.ui.home.PosterImage

/**
 * (Phase 2 native Browse) Details — movie + series in ONE screen (audit §4).
 * Mode is decided by item.type + the hasRealEpisodes rule.
 *
 * Rules carried over: instant paint from the feed item + details enrich,
 * loading label only when title/synopsis is still blank, fingerprint-skip
 * (VM-side), warmLinks fire-and-forget, trailer via `links` as a synthetic
 * title, season picker hidden when ≤ 1 season, genre chips display-only,
 * Plan-to-Watch `.added` iff status == 'plantowatch', type correction
 * persisted via the healed store, first-episode pre-seed on series Play,
 * per-episode resume keys.
 *
 * (v2.1.21) Frosted Glass restyle (DetailsFrosted.kt — same tokens as the
 * v2.1.20 Frosted Glass Settings #12): mesh background fixed behind the
 * list, content in a floating glass card below the hero, type as a glass
 * pill, Trailer / Plan-to-Watch as glass buttons, Cast in a glass card,
 * episode rows with a glass line border. The shared components
 * (GenreChip / EpisodeRowView / CastFigure / SeasonPicker /
 * BrowseContentCard / LongPressMenu) are NOT changed — they render
 * re-coloured through the frosted BrowsePalette. Same elements in the
 * same order, same labels, same callbacks, no behaviour change.
 */
@Composable
fun DetailsScreen(
    pal: BrowsePalette,
    sizes: BrowseSizes,
    isTv: Boolean,
    viewModel: BrowseViewModel,
    onBack: () -> Unit,
) {
    // (v2.1.21) Frosted Glass: the incoming palette (BrowseUiHost's
    // standard dark/light palette) is replaced internally by the
    // frosted palette, exactly as SettingsScreens does for Settings.
    // `pal` stays in the signature so the caller is untouched.
    val tokens = detailsFrostedTokens()
    val fpal = frostedBrowsePalette(tokens)

    val state by viewModel.uiState.collectAsState()
    val details = state.details ?: return
    val item = details.item
    val provider = viewModel.selectedProvider()
    val resumeSec = viewModel.resumeSecFor(item, "")
    val isPtw = viewModel.isPlanToWatch(item)
    var synExpanded by remember(details.item.id) { mutableStateOf(false) }
    var lpItem by remember { mutableStateOf<HomeItem?>(null) }

    val showEpisodes = item.type == "series" &&
        (hasRealEpisodes(details.episodes, item.title) || details.episodes.isEmpty())
    val visibleEpisodes = viewModel.episodesForSeason(details)

    Box(modifier = Modifier.fillMaxSize()) {
        FrostedDetailsMeshBackground(tokens)
        LazyColumn(
            modifier = Modifier.fillMaxSize().background(fpal.bg),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(bottom = 32.dp),
        ) {
            item {
                // Backdrop (poster as hero image; gradient behind shows through the panel on error).
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp)
                        .background(Brush.verticalGradient(listOf(fpal.panel2, fpal.bg))),
                ) {
                    PosterImage(
                        url = item.poster,
                        contentDescription = item.title.ifBlank { "Poster" },
                        modifier = Modifier.fillMaxSize(),
                    )
                    BrowseHeader(pal = BrowsePalette(fpal.bg, fpal.panel, fpal.panel2, fpal.line, Color.White, Color.White, fpal.cardBorder), title = "", onBack = onBack)
                }
            }
            item {
                // Content floats as a glass card below the hero, mesh visible around it.
                Box(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                    DetailsGlassCard(tokens) {
                        Column {
                            if (item.type.isNotBlank()) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(tokens.glassSurface)
                                        .border(1.dp, tokens.line, RoundedCornerShape(999.dp))
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text(text = item.type.uppercase(), color = tokens.accent(), fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                            }
                            Text(
                                text = item.title.ifBlank { if (details.loading) BrowseStrings.LOADING else "Untitled" },
                                color = fpal.ink,
                                fontSize = 24.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            val meta = buildList {
                                if (item.year.isNotBlank()) add(item.year)
                                if (item.rating != null) add("★ %.1f".format(item.rating))
                            }.joinToString("  •  ")
                            if (meta.isNotBlank()) {
                                Text(text = meta, color = fpal.ink2, fontSize = 14.sp)
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(text = item.providerName, color = fpal.ink2, fontSize = 13.sp)
                                if (item.mainUrl.isNotBlank()) {
                                    Text(text = "  •  ${item.mainUrl}", color = fpal.ink2, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            if (provider?.healthBad == true) {
                                Text(text = BrowseStrings.PROVIDER_PROBLEM, color = BrowseAccent, fontSize = 13.sp)
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            // Play / Resume.
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(Brush.horizontalGradient(listOf(BrowseAccent, BrowseAccent2)))
                                    .clickable { viewModel.playDetails() }
                                    .padding(vertical = 13.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = if (resumeSec > 0) "Resume • ${formatMmss(resumeSec)}" else "▶  Play",
                                    color = Color.White,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (details.trailer != null) {
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(fpal.panel2)
                                            .border(1.dp, fpal.line, RoundedCornerShape(12.dp))
                                            .clickable { viewModel.playTrailer() }
                                            .padding(vertical = 10.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(text = "▶ Trailer", color = fpal.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (isPtw) Brush.horizontalGradient(listOf(BrowseAccent, BrowseAccent2)) else Brush.linearGradient(listOf(fpal.panel2, fpal.panel2)))
                                        .border(1.dp, fpal.line, RoundedCornerShape(12.dp))
                                        .clickable { viewModel.togglePlanToWatch(item) }
                                        .padding(vertical = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = if (isPtw) "✓ Plan to Watch" else "+ Plan to Watch",
                                        color = if (isPtw) Color.White else fpal.ink,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(14.dp))
                            // Synopsis (220-char Read more/less).
                            val syn = details.syn.ifBlank { if (details.loading) BrowseStrings.LOADING_DESC else BrowseStrings.NO_DESC }
                            val shownSyn = if (!synExpanded && syn.length > 220) syn.take(220) + "…" else syn
                            Text(text = shownSyn, color = fpal.ink, fontSize = 14.sp, lineHeight = 20.sp)
                            if (syn.length > 220) {
                                TextButton(onClick = { synExpanded = !synExpanded }) {
                                    Text(
                                        text = if (synExpanded) BrowseStrings.READ_LESS else BrowseStrings.READ_MORE,
                                        color = tokens.accent(),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                            // Genre chips — display-only, never tappable; row hides when no tags.
                            if (details.genres.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(10.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    for (g in details.genres) GenreChip(fpal, g)
                                }
                            }
                        }
                    }
                }
            }
            // Cast.
            if (details.cast.isNotEmpty()) {
                item {
                    Box(modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp)) {
                        DetailsGlassCard(tokens) {
                            Column {
                                Text(
                                    text = "Cast",
                                    color = fpal.ink,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(bottom = 8.dp),
                                )
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    items(details.cast, key = { it.name }) { member -> CastFigure(fpal, member) }
                                }
                            }
                        }
                    }
                }
            } else if (!details.loading) {
                item {
                    Text(
                        text = BrowseStrings.NO_CAST,
                        color = fpal.ink2,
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
                        Text(text = BrowseStrings.EPISODES, color = fpal.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        SeasonPicker(fpal, details, viewModel)
                    }
                }
                if (details.episodes.isEmpty() && !details.loading) {
                    item {
                        Text(
                            text = BrowseStrings.NO_EPISODES,
                            color = fpal.ink2,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(horizontal = 16.dp),
                        )
                    }
                } else {
                    items(visibleEpisodes, key = { (it.season?.toString() ?: "x") + "-" + (it.episode?.toString() ?: it.name) + "-" + it.data }) { ep ->
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 16.dp, vertical = 4.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .border(1.dp, fpal.line, RoundedCornerShape(10.dp)),
                        ) {
                            EpisodeRowView(fpal, ep, item.poster) { viewModel.playEpisode(ep) }
                        }
                    }
                }
            }
            // More Like This — only when recommendations are non-empty.
            if (details.recommendations.isNotEmpty()) {
                item {
                    Text(
                        text = BrowseStrings.MORE_LIKE_THIS,
                        color = fpal.ink,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 16.dp, top = 18.dp, bottom = 8.dp),
                    )
                }
                item {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(11.dp),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
                    ) {
                        items(details.recommendations, key = { it.id }) { rec ->
                            BrowseContentCard(
                                pal = fpal, sizes = sizes, item = rec,
                                showTitle = state.bottomTitles, isTv = isTv,
                                onClick = { viewModel.navigateTo(BrowseDestination.Details(rec)) },
                                onLongClick = { lpItem = rec },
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
            pal = fpal,
            title = rec.title,
            isCw = false,
            inLibrary = inLibrary,
            onDismiss = { lpItem = null },
            onDetails = { lpItem = null; viewModel.navigateTo(BrowseDestination.Details(rec)) },
            onPlay = { lpItem = null; viewModel.playItem(rec) },
            onPlayFromBeginning = null,
            onMarkWatched = {
                lpItem = null
                val entry = state.library.entries.firstOrNull {
                    it.url == rec.url && it.providerName == rec.providerName
                }
                if (entry != null) viewModel.markWatched(entry)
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
