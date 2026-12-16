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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.zaynplay.ui.home.PosterImage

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
    Box(
        modifier = Modifier.size(42.dp).clip(CircleShape)
            .background(pal.gradientChipBrush(), CircleShape)
            .border(1.dp, pal.border, CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = pal.text, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
private fun RepoAppBar(
    pal: ProvidersPalette, title: String, subtitle: String,
    onAdd: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth().statusBarsPadding()
            .padding(start = 18.dp, end = 18.dp, top = 10.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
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
private fun Pill(pal: ProvidersPalette, text: String, inverted: Boolean) {
    Text(
        text,
        color = if (inverted) pal.onAccent else pal.text,
        fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(999.dp))
            .background(
                if (inverted) pal.gradientSelectedBrush() else pal.gradientChipBrush(),
                RoundedCornerShape(999.dp),
            )
            .border(1.dp, if (inverted) Color.Transparent else pal.border, RoundedCornerShape(999.dp))
            .padding(horizontal = 9.dp, vertical = 4.dp),
    )
}

@Composable
private fun RepoTextField(
    pal: ProvidersPalette, value: String, placeholder: String,
    modifier: Modifier = Modifier, onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value, onValueChange = onChange,
        placeholder = { Text(placeholder, fontSize = 13.sp) },
        singleLine = true, shape = RoundedCornerShape(999.dp),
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
        ) { showAdd = !showAdd }
        // 3-stat summary.
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val stats = listOf(
                state.repos.size to ProvidersStrings.reposLabel(bn),
                allRows.size to ProvidersStrings.providersLabel(bn),
                totalOn to ProvidersStrings.onLabel(bn),
            )
            for ((n, label) in stats) {
                Column(
                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
                        .background(pal.gradientCardBrush(), RoundedCornerShape(18.dp))
                        .border(1.dp, pal.border, RoundedCornerShape(18.dp))
                        .padding(vertical = 13.dp, horizontal = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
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
                if (state.updateChecking) ProvidersStrings.updating(bn)
                else ProvidersStrings.update(bn),
                enabled = !state.updateChecking && state.repos.isNotEmpty(),
                modifier = Modifier.weight(1f),
            ) { vm.runPluginUpdateCheck() }
            ProvidersSecondaryButton(
                pal,
                if (state.testAll.running) ProvidersStrings.testing(bn)
                else ProvidersStrings.testAllRepos(bn),
                enabled = !state.testAll.running && allRows.isNotEmpty(),
                modifier = Modifier.weight(1f),
            ) {
                vm.navigateTo(ProvidersDestination.TestAll)
                vm.runTestAll()
            }
        }
        if (state.catalogLoading && state.repos.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = pal.accent)
            }
        }
        if (state.catalogError != null && state.repos.isEmpty()) {
            ProvidersCard(pal) {
                Column {
                    Text(ProvidersStrings.loadFailed(bn), color = pal.danger, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    ProvidersPrimaryButton(pal, ProvidersStrings.retry(bn)) { vm.loadCatalog() }
                }
            }
        }
        Text(
            ProvidersStrings.addedRepos(bn), color = pal.muted,
            fontSize = 13.sp, fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
        )
        if (!state.catalogLoading && state.repos.isEmpty() && state.catalogError == null) {
            ProvidersCard(pal) {
                Text(ProvidersStrings.noRepos(bn), color = pal.muted, fontSize = 14.sp)
            }
        }
        for (repo in state.repos) {
            val rows = state.providersByRepo[repo.id] ?: emptyList()
            val onTotal = rows.count { it.on && !it.autoOff }
            val armed = state.confirmDeleteRepoId == repo.id
            val editing = state.editRepoId == repo.id
            ProvidersCard(pal, onClick = if (editing) null else ({ vm.openRepo(repo.id) })) {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val icon = iconUrl96(repo.iconUrl)
                        if (icon != null) {
                            PosterImage(
                                url = icon, contentDescription = repo.name,
                                modifier = Modifier.size(54.dp)
                                    .background(pal.gradientChipBrush(), RoundedCornerShape(16.dp)),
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
                            Text(
                                repo.url, color = pal.muted, fontSize = 12.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(9.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Pill(pal, ProvidersStrings.providersCount(bn, rows.size), false)
                                Pill(pal, ProvidersStrings.onPill(bn, onTotal), true)
                            }
                        }
                        // Per-repo Edit / Delete (owner ask).
                        Text(
                            "✎", color = pal.text, fontSize = 17.sp,
                            modifier = Modifier.clip(CircleShape)
                                .clickable { vm.startEditRepo(repo) }
                                .padding(8.dp),
                        )
                        Text(
                            if (armed) "✓" else "🗑", color = pal.text, fontSize = 15.sp,
                            modifier = Modifier.clip(CircleShape)
                                .clickable { vm.deleteRepo(repo.id) }
                                .padding(8.dp),
                        )
                        Text("›", color = pal.muted, fontSize = 22.sp)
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
                        ) { vm.setEditRepoInput(it) }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ProvidersPrimaryButton(
                                pal, ProvidersStrings.save(bn),
                                enabled = !state.editRepoBusy && state.editRepoInput.isNotBlank(),
                                modifier = Modifier.weight(1f),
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
        // Add new repo: "+" above and this dashed button both open it.
        if (showAdd) {
            ProvidersCard(pal) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RepoTextField(
                        pal, state.addRepoInput,
                        ProvidersStrings.addRepoPlaceholder(bn),
                        Modifier.weight(1f),
                    ) { vm.setAddRepoInput(it) }
                    Spacer(Modifier.width(8.dp))
                    ProvidersPrimaryButton(
                        pal, ProvidersStrings.add(bn),
                        enabled = !state.addRepoBusy && state.addRepoInput.isNotBlank(),
                    ) { vm.addRepo() }
                }
            }
        }
        Box(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(20.dp))
                .border(1.5.dp, pal.border, RoundedCornerShape(20.dp))
                .clickable { showAdd = true }
                .padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                ProvidersStrings.addRepository(bn), color = pal.text,
                fontSize = 15.sp, fontWeight = FontWeight.ExtraBold,
            )
        }
    }
}

/** Test All job list, sorted exactly like runTestAll: providerOrder then name. */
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
        if (ia != ib) ia - ib else a.second.name.compareTo(b.second.name)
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
                repo?.url ?: "",
            )
        }
        if (repo == null) {
            item(key = "notfound") {
                ProvidersCard(pal) {
                    Text(ProvidersStrings.repoNotFound(bn), color = pal.muted, fontSize = 14.sp)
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
                    ) { vm.setAllProviders(repoId, true) }
                    ProvidersSecondaryButton(
                        pal,
                        if (bulkOn == false) ProvidersStrings.turningAllOff(bn)
                        else ProvidersStrings.allProvidersOff(bn),
                        enabled = !bulkBusy && detailRows.any { it.on },
                        modifier = Modifier.weight(1f),
                    ) { vm.setAllProviders(repoId, false) }
                }
            }
            // Search providers (name only).
            item(key = "search") {
                RepoTextField(
                    pal, state.repoSearch, ProvidersStrings.searchProviders(bn),
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 4.dp),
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
                                    if (on) pal.gradientSelectedBrush()
                                    else pal.gradientChipBrush(),
                                    RoundedCornerShape(999.dp),
                                )
                                .border(
                                    1.dp,
                                    if (on) Color.Transparent else pal.border,
                                    RoundedCornerShape(999.dp),
                                )
                                .clickable { vm.setRepoTypeFilter(type) }
                                .padding(horizontal = 15.dp, vertical = 9.dp),
                        ) {
                            Text(
                                label, fontSize = 13.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = if (on) pal.onAccent else pal.text, maxLines = 1,
                            )
                            Text(
                                " ${if (bn) ProvidersStrings.bnNum(n) else n}",
                                fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                color = (if (on) pal.onAccent else pal.muted)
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
            itemsIndexed(shown, key = { _, row -> row.key }, contentType = { _, _ -> "provider" }) { _, row ->
                val isOn = row.on && !row.autoOff
                val toggling = row.key in state.togglingKeys ||
                    repoId in state.bulkToggleByRepo
                ProvidersCard(pal) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val icon = iconUrl96(row.iconUrl)
                        Box(Modifier.alpha(if (isOn) 1f else 0.35f)) {
                            if (icon != null) {
                                PosterImage(
                                    url = icon, contentDescription = row.name,
                                    modifier = Modifier.size(44.dp)
                                        .background(
                                            pal.gradientChipBrush(),
                                            RoundedCornerShape(14.dp),
                                        ),
                                )
                            } else {
                                ProviderLogoTile(row.name)
                            }
                        }
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(
                                row.name,
                                style = pal.gradientHeadingStyle(15.5.sp, FontWeight.ExtraBold),
                                color = if (isOn) Color.Unspecified else pal.muted,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            val meta = (row.types.map { ProvidersStrings.categoryLabel(it) } +
                                listOfNotNull(row.lang?.takeIf { it.isNotBlank() }))
                                .joinToString(" · ")
                            if (meta.isNotBlank()) {
                                Text(
                                    meta, color = pal.muted, fontSize = 12.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Text(
                            if (isOn) "ON" else "OFF", color = pal.muted,
                            fontSize = 10.5.sp, fontWeight = FontWeight.ExtraBold,
                            textAlign = TextAlign.End,
                            modifier = Modifier.width(30.dp).padding(end = 4.dp),
                        )
                        ProvidersGradientToggle(pal, isOn, enabled = !toggling) {
                            vm.toggleProvider(repoId, row.name, it)
                        }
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
    return "$load  $content  $video$reason"
}
