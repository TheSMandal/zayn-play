package app.netlify.zaynplay.ui.providers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.zaynplay.ui.home.PosterImage
import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynIconTile
import app.netlify.zaynplay.ui.home.ZaynTiles

/**
 * (v2.1.39) Repo section exactly as the approved preview
 * (zayn-play-repo-section-preview) + owner additions: NSFW
 * category, per-repo Edit/Delete, "+" add-new-repo button.
 * List: title/subtitle + "+", 3-stat summary, Update / Test all
 * repos (owner ask, v2.1.40), ADDED REPOS cards
 * (icon, name, URL, providers/ON pills, edit, delete, chevron),
 * dashed Add Repository. Detail: repo name/URL, All providers
 * ON/OFF, search, category strip with counts (zero-count hidden,
 * NSFW last), Showing N + X/Y ON, provider rows
 * icon/name/category·language/ON-OFF/switch.
 */

@Composable
private fun CircleChipButton(pal: ProvidersPalette, label: String, onClick: () -> Unit) {
    // (v2.1.52) Add action = Settings providers tile + bold plus.
    Box(
        modifier = Modifier.size(52.dp).clip(RoundedCornerShape(15.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        ZaynIconTile(ZaynGlyph.PLUS, ZaynTiles.providers, size = 52.dp)
    }
}

@Composable
private fun RepoAppBar(
    pal: ProvidersPalette, title: String, subtitle: String,
    onAdd: (() -> Unit)? = null,
    // (v2.1.52) Leading Settings tile: glyph for the repo list,
    // the repo's own letter tile on its detail page.
    glyph: ZaynGlyph? = ZaynGlyph.SERVER,
    letterName: String? = null,
    // (v2.1.75) Repo's real icon; letter tile only when absent.
    iconUrl: String? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth().statusBarsPadding()
            .padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (letterName != null) {
            if (!iconUrl.isNullOrBlank()) {
                app.netlify.zaynplay.ui.home.ProviderIcon(
                    name = letterName, size = 44.dp, iconUrl = iconUrl,
                )
            } else {
                ProviderLogoTile(letterName, sizeDp = 44)
            }
            Spacer(Modifier.width(12.dp))
        } else if (glyph != null) {
            ZaynIconTile(glyph, ZaynTiles.providers, size = 44.dp)
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title, style = pal.gradientHeadingStyle(23.sp, FontWeight.ExtraBold),
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                subtitle, color = pal.muted, fontSize = 12.5.sp,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (onAdd != null) CircleChipButton(pal, "+") { onAdd() }
    }
}

@Composable
private fun Pill(
    pal: ProvidersPalette, text: String, inverted: Boolean,
    tileColors: Pair<Color, Color>? = null,
) {
    // (v2.1.52) Badges wear their exact Settings tile gradient.
    Text(
        text,
        color = if (tileColors != null || inverted) Color.White else pal.text,
        fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(999.dp))
            .background(
                when {
                    tileColors != null -> providersTileBrush(tileColors)
                    inverted -> providersTileBrush(ZaynTiles.update)
                    else -> pal.gradientChipBrush()
                },
                RoundedCornerShape(999.dp),
            )
            .border(
                1.dp,
                if (tileColors != null || inverted) Color.White.copy(alpha = 0.38f) else pal.border,
                RoundedCornerShape(999.dp),
            )
            .padding(horizontal = 9.dp, vertical = 4.dp),
    )
}

@Composable
private fun RepoTextField(
    pal: ProvidersPalette, value: String, placeholder: String,
    modifier: Modifier = Modifier,
    glyph: ZaynGlyph? = null,
    tileColors: Pair<Color, Color> = ZaynTiles.providers,
    repoInput: Boolean = false,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value, onValueChange = onChange,
        placeholder = { Text(placeholder, fontSize = 13.sp) },
        leadingIcon = if (glyph != null) {
            { ZaynIconTile(glyph, tileColors, size = 28.dp) }
        } else null,
        singleLine = true, shape = RoundedCornerShape(999.dp),
        // Repo links/shortcodes are case-sensitive. The default
        // sentence capitalisation turned zaynplay into Zaynplay,
        // which cutt.ly answers 404; autocorrect can alter it too.
        keyboardOptions = if (repoInput) KeyboardOptions(
            capitalization = KeyboardCapitalization.None,
            autoCorrect = false,
            keyboardType = KeyboardType.Uri,
        ) else KeyboardOptions.Default,
        modifier = modifier,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = pal.text, unfocusedTextColor = pal.text,
            focusedPlaceholderColor = pal.muted, unfocusedPlaceholderColor = pal.muted,
            focusedBorderColor = pal.accent, unfocusedBorderColor = pal.border,
            cursorColor = pal.accent,
            focusedContainerColor = pal.card, unfocusedContainerColor = pal.card,
        ),
    )
}

@Composable
fun ProvidersListScreen(pal: ProvidersPalette, vm: ProvidersViewModel) {
    val state = vm.uiState.collectAsState().value
    val bn = state.isBengali
    var showAdd by remember { mutableStateOf(false) }
    val allRows = state.providersByRepo.values.flatten()
    val totalOn = allRows.count { it.on && !it.autoOff }
    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(bottom = 132.dp),
    ) {
        RepoAppBar(
            pal, ProvidersStrings.repositories(bn),
            ProvidersStrings.settingsProviders(bn),
            onAdd = { showAdd = !showAdd },
        )
        // 3-stat summary.
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val stats = listOf(
                Triple(state.repos.size, ProvidersStrings.reposLabel(bn), ZaynGlyph.SERVER to ZaynTiles.providers),
                Triple(allRows.size, ProvidersStrings.providersLabel(bn), ZaynGlyph.GRID to ZaynTiles.backup),
                Triple(totalOn, ProvidersStrings.onLabel(bn), ZaynGlyph.CHECK to ZaynTiles.update),
            )
            for ((n, label, tile) in stats) {
                Column(
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(26.dp))
                        .background(pal.gradientCardBrush(), RoundedCornerShape(26.dp))
                        .border(1.dp, pal.border, RoundedCornerShape(26.dp))
                        .padding(vertical = 13.dp, horizontal = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    ZaynIconTile(tile.first, tile.second)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (bn) ProvidersStrings.bnNum(n) else n.toString(),
                        style = pal.gradientHeadingStyle(21.sp, FontWeight.ExtraBold),
                    )
                    Text(label, color = pal.muted, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        // (v2.1.40) Manual Update + Test all repos (owner ask).
        // Update forces a fresh manifest fetch for every repo and
        // downloads newer ON plugins even when auto-update is on;
        // Test all repos opens the Test All page and starts the
        // real sequential provider test immediately.
        Row(
            modifier = Modifier.fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ProvidersPrimaryButton(
                pal,
                if (state.refreshChecking) ProvidersStrings.refreshing(bn)
                else ProvidersStrings.refresh(bn),
                enabled = !state.refreshChecking && !state.updateChecking && state.repos.isNotEmpty(),
                modifier = Modifier.weight(1f),
                tileColors = ZaynTiles.providers,
            ) { vm.runRepoRefresh() }
            ProvidersPrimaryButton(
                pal,
                if (state.updateChecking) ProvidersStrings.updating(bn)
                else ProvidersStrings.update(bn),
                enabled = !state.updateChecking && !state.refreshChecking && state.repos.isNotEmpty(),
                modifier = Modifier.weight(1f),
                tileColors = ZaynTiles.update,
            ) { vm.runPluginUpdateCheck() }
            ProvidersPrimaryButton(
                pal,
                if (state.testAll.running) ProvidersStrings.testing(bn)
                else ProvidersStrings.testAllRepos(bn),
                enabled = !state.testAll.running && allRows.isNotEmpty(),
                modifier = Modifier.weight(1f),
                tileColors = ZaynTiles.playback,
            ) {
                vm.navigateTo(ProvidersDestination.TestAll)
                vm.runTestAll()
            }
        }
        // (v2.9.6) Separate Refresh / Update progress+result.
        state.refreshStatus?.let { msg ->
            Text(msg, color = pal.muted, fontSize = 12.5.sp,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp))
        }
        state.updateStatus?.let { msg ->
            Text(msg, color = pal.muted, fontSize = 12.5.sp,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp))
        }
        if (state.catalogLoading && state.repos.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = ZaynTiles.providers.second)
            }
        }
        if (state.catalogError != null && state.repos.isEmpty()) {
            ProvidersCard(pal) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ZaynIconTile(ZaynGlyph.INFO, ZaynTiles.playback)
                        Spacer(Modifier.width(12.dp))
                        Text(ProvidersStrings.loadFailed(bn), color = pal.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    }
                    Spacer(Modifier.height(10.dp))
                    ProvidersPrimaryButton(
                        pal, ProvidersStrings.retry(bn), tileColors = ZaynTiles.update,
                    ) { vm.loadCatalog() }
                }
            }
        }
        Text(
            ProvidersStrings.addedRepos(bn), color = pal.muted,
            fontSize = 13.sp, fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
        )
        state.addRepoPendingInput?.let {
            ProvidersCard(pal) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        color = ZaynTiles.providers.second,
                        modifier = Modifier.size(28.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            ProvidersStrings.addingRepository(bn),
                            color = pal.text,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold,
                        )
                    }
                }
            }
        }
        if (!state.catalogLoading && state.repos.isEmpty() &&
            state.catalogError == null && state.addRepoPendingInput == null
        ) {
            ProvidersCard(pal) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ZaynIconTile(ZaynGlyph.SERVER, ZaynTiles.providers)
                    Spacer(Modifier.width(12.dp))
                    Text(ProvidersStrings.noRepos(bn), color = pal.muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
                }
            }
        }
        // (v2.1.52) Repos = ONE grouped radius-26 list (Settings
        // hub), flat rows + hairlines inset past the 54dp tile.
        if (state.repos.isNotEmpty()) {
        ProvidersGroupedList(pal) {
        state.repos.forEachIndexed { repoIndex, repo ->
            if (repoIndex > 0) ProvidersDivider(pal, inset = 82.dp)
            val rows = state.providersByRepo[repo.id] ?: emptyList()
            val onTotal = rows.count { it.on && !it.autoOff }
            val armed = state.confirmDeleteRepoId == repo.id
            val editing = state.editRepoId == repo.id
            Column(
                modifier = Modifier.fillMaxWidth()
                    .then(if (editing) Modifier else Modifier.clickable { vm.openRepo(repo.id) })
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val icon = iconUrl96(repo.iconUrl)
                        if (icon != null) {
                            PosterImage(
                                url = icon, contentDescription = repo.name,
                                // (phase3 fresh-account) Repo photo is a
                                // 54dp icon, not a poster: priority icon
                                // lane + icon-size decode, so it never
                                // queues behind a fresh Home rail of
                                // posters showing the dark placeholder.
                                targetMaxPx = 192,
                                priority = true,
                                modifier = Modifier.size(54.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(pal.gradientChipBrush(), RoundedCornerShape(14.dp))
                                    .border(1.dp, Color.White.copy(alpha = 0.38f), RoundedCornerShape(14.dp)),
                            )
                        } else {
                            ProviderLogoTile(repo.name, sizeDp = 54)
                        }
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(
                                repo.name,
                                style = pal.gradientHeadingStyle(16.5.sp, FontWeight.ExtraBold),
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(7.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Pill(pal, ProvidersStrings.providersCount(bn, rows.size), false, ZaynTiles.providers)
                                Pill(pal, ProvidersStrings.onPill(bn, onTotal), true, ZaynTiles.update)
                            }
                        }
                        // Per-repo Edit / Delete (owner ask) as
                        // Settings tiles: edit slate, delete pink,
                        // armed-confirm green check.
                        Box(
                            modifier = Modifier.clip(RoundedCornerShape(10.dp))
                                .clickable { vm.startEditRepo(repo) },
                        ) { ZaynIconTile(ZaynGlyph.EDIT, ZaynTiles.general, size = 38.dp) }
                        Spacer(Modifier.width(6.dp))
                        Box(
                            modifier = Modifier.clip(RoundedCornerShape(10.dp))
                                .clickable { vm.deleteRepo(repo.id) },
                        ) {
                            ZaynIconTile(
                                if (armed) ZaynGlyph.CHECK else ZaynGlyph.TRASH,
                                if (armed) ZaynTiles.update else ZaynTiles.playback,
                                size = 38.dp,
                            )
                        }
                        Spacer(Modifier.width(2.dp))
                        Text("›", color = pal.muted, fontSize = 28.sp, fontWeight = FontWeight.ExtraBold)
                    }
                    if (armed) {
                        Text(
                            ProvidersStrings.deleteConfirm(bn), color = pal.muted,
                            fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    if (editing) {
                        Spacer(Modifier.height(10.dp))
                        RepoTextField(
                            pal, state.editRepoInput,
                            ProvidersStrings.addRepoPlaceholder(bn),
                            Modifier.fillMaxWidth(),
                            glyph = ZaynGlyph.SERVER,
                            repoInput = true,
                        ) { vm.setEditRepoInput(it) }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ProvidersPrimaryButton(
                                pal, ProvidersStrings.save(bn),
                                enabled = !state.editRepoBusy && state.editRepoInput.isNotBlank(),
                                modifier = Modifier.weight(1f),
                                tileColors = ZaynTiles.update,
                            ) { vm.saveEditRepo() }
                            ProvidersSecondaryButton(
                                pal, ProvidersStrings.cancel(bn),
                                modifier = Modifier.weight(1f),
                            ) { vm.cancelEditRepo() }
                        }
                    }
                }
            }
        }
        }
        }
        // Add new repo: "+" above and this dashed button both open it.
        if (showAdd) {
            ProvidersCard(pal) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RepoTextField(
                        pal, state.addRepoInput,
                        ProvidersStrings.addRepoPlaceholder(bn),
                        Modifier.weight(1f),
                        glyph = ZaynGlyph.SERVER,
                        repoInput = true,
                    ) { vm.setAddRepoInput(it) }
                    Spacer(Modifier.width(8.dp))
                    ProvidersPrimaryButton(
                        pal,
                        if (state.addRepoBusy) ProvidersStrings.addingRepository(bn)
                        else ProvidersStrings.add(bn),
                        enabled = !state.addRepoBusy && state.addRepoInput.isNotBlank(),
                    ) { vm.addRepo() }
                }
            }
        }
        Box(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(26.dp))
                .border(1.5.dp, pal.border, RoundedCornerShape(26.dp))
                .clickable { showAdd = true }
                .padding(18.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ZaynIconTile(ZaynGlyph.PLUS, ZaynTiles.providers, size = 40.dp)
                Spacer(Modifier.width(12.dp))
                Text(
                    ProvidersStrings.addRepository(bn), color = pal.text,
                    fontSize = 16.sp, fontWeight = FontWeight.ExtraBold,
                )
            }
        }
    }
}

/** Test All job list, sorted exactly like runTestAll: providerOrder then manifest order. */
fun testAllJobs(state: ProvidersUiState): List<Pair<String, ProviderRow>> {
    val jobs = mutableListOf<Pair<String, ProviderRow>>()
    val seen = mutableSetOf<String>()
    for ((repoId, rows) in state.providersByRepo) {
        for (row in rows) {
            if (seen.add(row.key)) jobs.add(repoId to row)
        }
    }
    val order = state.providerOrder
    return jobs.sortedWith { a, b ->
        val ia = order.indexOf(a.second.key).let { if (it == -1) 1_000_000_000 else it }
        val ib = order.indexOf(b.second.key).let { if (it == -1) 1_000_000_000 else it }
        ia - ib
    }
}

/** Preview category order; NSFW last (owner ask). Other real
 * types follow in MEDIA_RAW order before NSFW. */
private val CATEGORY_ORDER = listOf(
    "Movie", "TvSeries", "Anime", "AsianDrama", "Live", "Cartoon",
)

@Composable
fun RepoDetailScreen(pal: ProvidersPalette, vm: ProvidersViewModel, repoId: String) {
    val state = vm.uiState.collectAsState().value
    val bn = state.isBengali
    val repo = state.repos.firstOrNull { it.id == repoId }
    val detailRows = state.providersByRepo[repoId] ?: emptyList()
    val detailOrder = state.providerOrder
    val detailFilter = state.repoTypeFilter
    val detailSearch = state.repoSearch
    val (catCounts, shown) = remember(
        detailRows, detailOrder, detailFilter, detailSearch, repoId,
    ) {
        val orderedNames = vm.orderedNames(repoId)
        val counts = mutableMapOf<String, Int>()
        for (row in detailRows) for (t in row.types) counts[t] = (counts[t] ?: 0) + 1
        val byName = HashMap<String, ProviderRow>()
        for (row in detailRows) if (row.name !in byName) byName[row.name] = row
        val q = detailSearch.trim().lowercase()
        val shownRows = orderedNames.mapNotNull { byName[it] }
            .filter { row -> detailFilter == "all" || detailFilter in row.types }
            .filter { row -> q.isEmpty() || row.name.lowercase().contains(q) }
        counts to shownRows
    }
    val onTotal = detailRows.count { it.on && !it.autoOff }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 132.dp),
    ) {
        item(key = "header") {
            RepoAppBar(
                pal, repo?.name ?: ProvidersStrings.repositories(bn),
                ProvidersStrings.providersCount(bn, detailRows.size) +
                    " · " + ProvidersStrings.onPill(bn, onTotal),
                letterName = repo?.name,
                iconUrl = repo?.iconUrl,
            )
        }
        if (repo == null) {
            item(key = "notfound") {
                ProvidersCard(pal) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ZaynIconTile(ZaynGlyph.INFO, ZaynTiles.about)
                        Spacer(Modifier.width(12.dp))
                        Text(ProvidersStrings.repoNotFound(bn), color = pal.muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
                    }
                }
            }
        } else if (detailRows.isEmpty() && repoId !in state.loadingRepoIds &&
            (repoId in state.repoDead || state.repoLoadError.containsKey(repoId))
        ) {
            // (v2.9.0) Terminal load failure: honest error + Retry,
            // never an endless "Loading providers" spinner and
            // never a fake empty repo.
            item(key = "load-error") {
                ProvidersCard(pal) {
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ZaynIconTile(ZaynGlyph.INFO, ZaynTiles.playback)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                ProvidersStrings.loadFailed(bn),
                                color = pal.text, fontSize = 14.sp,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Spacer(Modifier.height(10.dp))
                        ProvidersPrimaryButton(
                            pal, ProvidersStrings.retry(bn),
                            tileColors = ZaynTiles.update,
                        ) { vm.ensureRepoLoaded(repoId) }
                    }
                }
            }
        } else if (repoId in state.loadingRepoIds && detailRows.isEmpty()) {
            item(key = "loading") {
                Column {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = pal.accent)
                    }
                    Text(
                        ProvidersStrings.loadingProviders(bn), color = pal.muted,
                        fontSize = 13.sp, modifier = Modifier.padding(horizontal = 18.dp),
                    )
                }
            }
        } else {
            // (v2.9.4) Visible Refresh inside the repo too.
            item(key = "refresh") {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ProvidersPrimaryButton(
                        pal,
                        if (state.refreshChecking) ProvidersStrings.refreshing(bn)
                        else ProvidersStrings.refresh(bn),
                        enabled = !state.refreshChecking && !state.updateChecking,
                        modifier = Modifier.weight(1f),
                        tileColors = ZaynTiles.providers,
                    ) { vm.runRepoRefresh() }
                    ProvidersPrimaryButton(
                        pal,
                        if (state.updateChecking) ProvidersStrings.updating(bn)
                        else ProvidersStrings.update(bn),
                        enabled = !state.updateChecking && !state.refreshChecking,
                        modifier = Modifier.weight(1f),
                        tileColors = ZaynTiles.update,
                    ) { vm.runPluginUpdateCheck() }
                }
            }
            item(key = "refresh-update-status") {
                Column {
                    state.refreshStatus?.let { msg ->
                        Text(msg, color = pal.muted, fontSize = 12.5.sp,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp))
                    }
                    state.updateStatus?.let { msg ->
                        Text(msg, color = pal.muted, fontSize = 12.5.sp,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 2.dp))
                    }
                }
            }
            // All providers ON / OFF — whole repo, any filter.
            item(key = "all-toggle") {
                val bulkOn = state.bulkToggleByRepo[repoId]
                val bulkBusy = bulkOn != null
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ProvidersPrimaryButton(
                        pal,
                        if (bulkOn == true) ProvidersStrings.turningAllOn(bn)
                        else ProvidersStrings.allProvidersOn(bn),
                        enabled = !bulkBusy && detailRows.any { !(it.on && !it.autoOff) },
                        modifier = Modifier.weight(1f),
                        tileColors = ZaynTiles.update,
                    ) { vm.setAllProviders(repoId, true) }
                    ProvidersPrimaryButton(
                        pal,
                        if (bulkOn == false) ProvidersStrings.turningAllOff(bn)
                        else ProvidersStrings.allProvidersOff(bn),
                        enabled = !bulkBusy && detailRows.any { it.on },
                        modifier = Modifier.weight(1f),
                        tileColors = ZaynTiles.about,
                    ) { vm.setAllProviders(repoId, false) }
                }
            }
            // Search providers (name only).
            item(key = "search") {
                RepoTextField(
                    pal, state.repoSearch, ProvidersStrings.searchProviders(bn),
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp),
                    glyph = ZaynGlyph.SEARCH, tileColors = ZaynTiles.language,
                ) { vm.setRepoSearch(it) }
            }
            // Category strip with counts; zero-count hidden, NSFW last.
            item(key = "categories") {
                val present = (CATEGORY_ORDER +
                    MEDIA_RAW.filter { it !in CATEGORY_ORDER && it != "NSFW" } +
                    listOf("NSFW"))
                    .filter { (catCounts[it] ?: 0) > 0 }
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (type in listOf("all") + present) {
                        val n = if (type == "all") detailRows.size else (catCounts[type] ?: 0)
                        val on = state.repoTypeFilter == type
                        val label = if (type == "all") ProvidersStrings.all(bn)
                        else ProvidersStrings.categoryLabel(type)
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (on) providersTileBrush(
                                        if (type == "all") ZaynTiles.providers
                                        else ZaynTiles.forName(type),
                                    ) else pal.gradientChipBrush(),
                                    RoundedCornerShape(999.dp),
                                )
                                .border(
                                    1.dp,
                                    if (on) Color.White.copy(alpha = 0.38f) else pal.border,
                                    RoundedCornerShape(999.dp),
                                )
                                .clickable { vm.setRepoTypeFilter(type) }
                                .padding(horizontal = 17.dp, vertical = 11.dp),
                        ) {
                            Text(
                                label, fontSize = 14.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (on) Color.White else pal.text, maxLines = 1,
                            )
                            Text(
                                " ${if (bn) ProvidersStrings.bnNum(n) else n}",
                                fontSize = 12.sp, fontWeight = FontWeight.Bold,
                                color = (if (on) Color.White else pal.muted)
                                    .copy(alpha = 0.65f),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
            item(key = "count-line") {
                Row(
                    modifier = Modifier.fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        ProvidersStrings.showing(bn, shown.size), color = pal.muted,
                        fontSize = 12.5.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "${if (bn) ProvidersStrings.bnNum(onTotal) else onTotal} / " +
                            "${if (bn) ProvidersStrings.bnNum(detailRows.size) else detailRows.size} " +
                            ProvidersStrings.onLabel(bn),
                        color = pal.muted, fontSize = 12.5.sp, fontWeight = FontWeight.Bold,
                    )
                }
            }
            if (shown.isEmpty()) {
                item(key = "empty") {
                    Text(
                        ProvidersStrings.noProvidersInCategory(bn), color = pal.muted,
                        fontSize = 14.5.sp, fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 44.dp),
                    )
                }
            }
            itemsIndexed(shown, key = { _, row -> row.key }, contentType = { _, _ -> "provider" }) { index, row ->
                val isOn = row.on && !row.autoOff
                val toggling = row.key in state.togglingKeys ||
                    repoId in state.bulkToggleByRepo
                // (v2.1.52) One grouped radius-26 list, rendered as
                // LazyColumn segments (top radius on the first row,
                // bottom radius on the last, hairlines between) so
                // long provider lists stay lazy.
                val segShape = RoundedCornerShape(
                    topStart = if (index == 0) 26.dp else 0.dp,
                    topEnd = if (index == 0) 26.dp else 0.dp,
                    bottomStart = if (index == shown.lastIndex) 26.dp else 0.dp,
                    bottomEnd = if (index == shown.lastIndex) 26.dp else 0.dp,
                )
                Column(
                    modifier = Modifier.fillMaxWidth()
                        .padding(
                            start = 16.dp, end = 16.dp,
                            top = if (index == 0) 6.dp else 0.dp,
                            bottom = if (index == shown.lastIndex) 6.dp else 0.dp,
                        )
                        .clip(segShape)
                        .background(pal.gradientCardBrush(), segShape)
                        .drawBehind {
                            val line = pal.border
                            drawLine(line, Offset(0.5f, 0f), Offset(0.5f, size.height), 1f)
                            drawLine(line, Offset(size.width - 0.5f, 0f), Offset(size.width - 0.5f, size.height), 1f)
                            if (index == 0) drawLine(line, Offset(0f, 0.5f), Offset(size.width, 0.5f), 1f)
                            if (index == shown.lastIndex) {
                                drawLine(line, Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f), 1f)
                            }
                        }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // (v2.1.70) Approved inner icon first, else
                        // JSON iconUrl, else online search.
                        Box(Modifier.alpha(if (isOn) 1f else 0.35f)) {
                            app.netlify.zaynplay.ui.home.ProviderIcon(
                                name = row.name, size = 44.dp,
                                pluginName = row.pluginName,
                                iconUrl = row.iconUrl ?: "",
                            )
                        }
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(
                                row.name,
                                style = pal.gradientHeadingStyle(15.5.sp, FontWeight.ExtraBold),
                                color = if (isOn) Color.Unspecified else pal.muted,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            // (v2.11.7, approved preview
                            // zayn-play-providers-preview-2)
                            // Detail line: flag + language ·
                            // vNN · NN KB, description below.
                            // Real manifest fields only; a
                            // provider with no description
                            // (e.g. ZDKSerials, HDhub4u)
                            // simply has no description line.
                            val detail = row.detailLine()
                            if (detail.isNotBlank()) {
                                Text(
                                    detail, color = pal.muted, fontSize = 12.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                            row.description?.trim()?.takeIf { it.isNotBlank() }?.let { desc ->
                                Text(
                                    desc, color = pal.muted, fontSize = 12.sp,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Text(
                            if (isOn) "ON" else "OFF",
                            color = if (isOn) ZaynTiles.update.second else pal.muted,
                            fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold,
                            textAlign = TextAlign.End,
                            modifier = Modifier.width(30.dp).padding(end = 4.dp),
                        )
                        ProvidersGradientToggle(pal, isOn, enabled = !toggling) {
                            vm.toggleProvider(repoId, row.name, it)
                        }
                    }
                    if (index != shown.lastIndex) {
                        Spacer(Modifier.height(10.dp))
                        Box(
                            Modifier.fillMaxWidth().padding(start = 56.dp)
                                .height(1.dp).background(pal.border),
                        )
                    }
                }
            }
        }
    }
}

/** Test result chips line: Load/Content/Video ✓/✗ + reason. */
fun testChipsText(res: ProviderTestResult, bn: Boolean): String {
    val load = if (res.load) "✓ ${ProvidersStrings.chipLoad(bn)}" else "✗ ${ProvidersStrings.chipLoad(bn)}"
    val content = if (res.content) "✓ ${ProvidersStrings.chipContent(bn)}" else "✗ ${ProvidersStrings.chipContent(bn)}"
    val video = if (res.video) "✓ ${ProvidersStrings.chipVideo(bn)}" else "✗ ${ProvidersStrings.chipVideo(bn)}"
    val reason = if (res.passed) "" else ProvidersStrings.testReasonText(res.error ?: res.detail)
    // (v2.8.9) Verdict + stage + detail, same chip line style.
    val verdict = res.verdict.takeIf { it.isNotBlank() }
        ?.let { "  $it" } ?: ""
    val stage = res.stage.takeIf { it.isNotBlank() && it != "done" }
        ?.let { " ($it)" } ?: ""
    val detail = res.detail?.takeIf { it.isNotBlank() && !res.passed }
        ?.let { " — $it" } ?: ""
    return "$load  $content  $video$verdict$stage$reason$detail"
}
