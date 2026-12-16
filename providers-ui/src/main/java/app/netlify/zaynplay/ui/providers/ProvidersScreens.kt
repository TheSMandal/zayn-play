package app.netlify.zaynplay.ui.providers

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.zaynplay.ui.home.PosterImage

/**
 * (Phase 4) Providers list (`g-provider`, rProviderList HTML:13029-13081)
 * and Repo detail (`repo`, rRepo HTML:13237-13334).
 *
 * Glass card radii/blur are KEPT per the owner's rule (18dp radius —
 * see ProvidersComponents.kt); the repo Big Cards, honest "N API • M On"
 * sub-lines, two-tap delete, Test All inline card and Extensions
 * summary are all here.
 *
 * Reorder deviation (recorded, not hidden): the WebView drag handle is
 * pointer-drag (HTML:13175-13232). Compose uses ↑/↓ move buttons on
 * each row instead — same persisted `providerOrder`, same merge rule
 * (ViewModel.moveProvider ports zpProvDragEnd exactly), and it works
 * with a D-pad on TV, where pointer-drag has no verified behaviour
 * (audit U-4).
 */

@Composable
fun ProvidersListScreen(pal: ProvidersPalette, vm: ProvidersViewModel) {
    val state = vm.uiState.collectAsState().value
    val bn = state.isBengali
    val scroll = rememberScrollState()
    Column(modifier = Modifier.fillMaxSize().verticalScroll(scroll)) {
        ProvidersHeader(pal, ProvidersStrings.titleProviders(bn))
        Text(
            ProvidersStrings.subtitleProviders(bn),
            color = pal.muted, fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
        )
        Spacer(Modifier.height(6.dp))
        if (state.catalogLoading && state.repos.isEmpty()) {
            Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = pal.accent)
            }
        }
        if (state.catalogError != null && state.repos.isEmpty()) {
            ProvidersCard(pal) {
                // (v2.1.26 Fix 3 audit) ProvidersCard is a Box — multiple
                // children must be laid out in a Column, never stacked.
                Column {
                    Text(ProvidersStrings.loadFailed(bn), color = pal.danger, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = { vm.loadCatalog() }, colors = ButtonDefaults.buttonColors(containerColor = pal.accent, contentColor = pal.onAccent, disabledContainerColor = pal.border, disabledContentColor = pal.muted), shape = RoundedCornerShape(999.dp)) {
                        Text(ProvidersStrings.retry(bn), color = pal.onAccent)
                    }
                }
            }
        }
        if (!state.catalogLoading && state.repos.isEmpty() && state.catalogError == null) {
            ProvidersCard(pal) {
                Text(ProvidersStrings.noRepos(bn), color = pal.muted, fontSize = 14.sp)
            }
        }
        // Repo Big Cards (one per repo).
        for (repo in state.repos) {
            val rows = state.providersByRepo[repo.id] ?: emptyList()
            val apiTotal = rows.size
            val onApiTotal = rows.count { it.on && !it.autoOff }
            val sub = (if (bn) ProvidersStrings.bnNum(apiTotal) else apiTotal.toString()) +
                " API • " + (if (bn) ProvidersStrings.bnNum(onApiTotal) else onApiTotal.toString()) +
                " " + ProvidersStrings.onCountSuffix(bn)
            val armed = state.confirmDeleteRepoId == repo.id
            // (v2.1.29 Bug 37) Whole card body opens the repo.
            ProvidersCard(pal, onClick = { vm.openRepo(repo.id) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val icon = iconUrl96(repo.iconUrl)
                    if (icon != null) {
                        PosterImage(url = icon, contentDescription = repo.name, modifier = Modifier
                            .width(44.dp).height(44.dp).background(pal.border, RoundedCornerShape(10.dp)))
                    } else {
                        ProviderLogoTile(repo.name)
                    }
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(repo.name, color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(sub, color = pal.muted, fontSize = 13.sp)
                    }
                    TextButton(onClick = { vm.openRepo(repo.id) }) {
                        Text(ProvidersStrings.open(bn), color = pal.accentText, fontSize = 14.sp)
                    }
                    TextButton(onClick = { vm.deleteRepo(repo.id) }) {
                        Text(
                            if (armed) ProvidersStrings.deleteConfirm(bn) else ProvidersStrings.delete(bn),
                            color = pal.danger, fontSize = 14.sp,
                        )
                    }
                }
            }
        }
        // Plugin auto-update toggle (plugAutoUpd).
        ProvidersCard(pal) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(ProvidersStrings.plugAutoUpd(bn), color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Text(ProvidersStrings.plugAutoUpdDesc(bn), color = pal.muted, fontSize = 13.sp)
                }
                Switch(
                    checked = state.plugAutoUpd,
                    onCheckedChange = { vm.setSetting("plugAutoUpd", it) },
                    // (v2.1.25 Fix 3 ext) ON state is the Smoky active red
                    // (gradient start — a gradient brush cannot be a Switch
                    // track); unchecked colours stay the M3 defaults.
                    colors = SwitchDefaults.colors(
                        checkedTrackColor = pal.gradient1,
                        checkedThumbColor = pal.onAccent,
                        checkedBorderColor = Color.Transparent,
                        uncheckedTrackColor = pal.card,
                        uncheckedThumbColor = pal.muted,
                        uncheckedBorderColor = pal.muted,
                        disabledCheckedTrackColor = pal.muted,
                        disabledCheckedThumbColor = pal.card,
                        disabledUncheckedTrackColor = pal.card,
                        disabledUncheckedThumbColor = pal.muted,
                        disabledUncheckedBorderColor = pal.muted,
                    ),
                )
            }
        }
        // Add repo row.
        ProvidersCard(pal) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = state.addRepoInput,
                    onValueChange = { vm.setAddRepoInput(it) },
                    placeholder = { Text(ProvidersStrings.addRepoPlaceholder(bn), fontSize = 13.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.weight(1f),
                    // (v2.1.26 Fix 2) Explicit Smoky colours — the M3
                    // defaults left the "zaynplay" placeholder nearly
                    // invisible on the dark card.
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = pal.text,
                        unfocusedTextColor = pal.text,
                        focusedPlaceholderColor = pal.muted,
                        unfocusedPlaceholderColor = pal.muted,
                        focusedBorderColor = pal.accent,
                        unfocusedBorderColor = pal.border,
                        cursorColor = pal.accent,
                        disabledTextColor = pal.muted,
                        disabledPlaceholderColor = pal.muted,
                        disabledBorderColor = pal.muted.copy(alpha = 0.55f),
                        disabledLabelColor = pal.muted,
                    ),
                )
                Spacer(Modifier.width(8.dp))
                Button(
                    onClick = { vm.addRepo() },
                    enabled = !state.addRepoBusy && state.addRepoInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = pal.accent, contentColor = pal.onAccent, disabledContainerColor = pal.border, disabledContentColor = pal.muted),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(ProvidersStrings.add(bn), color = if (!state.addRepoBusy && state.addRepoInput.isNotBlank()) pal.onAccent else pal.muted)
                }
            }
        }
        // Update button.
        ProvidersCard(pal) {
            Button(
                onClick = { vm.runPluginUpdateCheck() },
                enabled = !state.updateChecking,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = pal.card, contentColor = pal.text, disabledContainerColor = pal.border, disabledContentColor = pal.muted),
                shape = RoundedCornerShape(999.dp),
            ) {
                Text(if (state.updateChecking) ProvidersStrings.updating(bn) else "⟳ ${ProvidersStrings.update(bn)}", color = if (state.updateChecking) pal.muted else pal.text)
            }
        }
        // Test All card (inline results — HTML:13077, testAllInlineHtml).
        ProvidersCard(pal) {
            // (v2.1.26 Fix 3 audit) ProvidersCard is a Box — multiple
            // children must be laid out in a Column, never stacked.
            Column {
                Button(
                    onClick = {
                        vm.navigateTo(ProvidersDestination.TestAll)
                        vm.runTestAll()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = pal.accent, contentColor = pal.onAccent, disabledContainerColor = pal.border, disabledContentColor = pal.muted),
                    shape = RoundedCornerShape(999.dp),
                ) {
                    Text(ProvidersStrings.testAll(bn), color = pal.onAccent)
                }
                val ta = state.testAll
                if (ta.total > 0) {
                    Spacer(Modifier.height(10.dp))
                    val pct = if (ta.total > 0) ta.done * 100 / ta.total else 0
                    Box(Modifier.fillMaxWidth().height(6.dp).background(pal.muted.copy(alpha = 0.35f), RoundedCornerShape(99.dp))) {
                        Box(Modifier.fillMaxWidth(pct / 100f).height(6.dp).background(pal.accent, RoundedCornerShape(99.dp)))
                    }
                    Spacer(Modifier.height(8.dp))
                    for ((_, row) in testAllJobs(state)) {
                        val res = state.testResults[row.key] ?: continue
                        Text(
                            "${row.name} — " + if (res.passed) "✓" else "✗${ProvidersStrings.testReasonText(res.error)}",
                            color = pal.muted, fontSize = 12.sp,
                        )
                    }
                    val sum = when {
                        ta.running -> ProvidersStrings.testing(bn) + " ${ta.done}/${ta.total}"
                        ta.cancelled -> ProvidersStrings.testAllCancelled(bn, ta.done, ta.total, ta.pass)
                        else -> ProvidersStrings.testAllDone(bn, ta.pass, ta.total)
                    }
                    Text(sum, color = pal.text, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
        // Extensions summary card (last — extSummaryHTML212, HTML:13123-13142).
        val allRows = state.providersByRepo.values.flatten()
        if (allRows.isNotEmpty()) {
            val tot = allRows.size
            // (v2.1.29 Bug 37) Downloaded excludes noApi rows.
            val dl = allRows.count { !it.notLoaded && !it.noApi }
            val off = allRows.count { !it.notLoaded && !it.noApi && !it.on }
            val pct = if (tot > 0) dl * 100 / tot else 0
            ProvidersCard(pal) {
                // (v2.1.26 Fix 3) ProvidersCard is a Box: the four
                // children below used to stack at top-left, so the
                // progress bar drew OVER the "Extensions" title. They
                // are now laid out in a Column, in order.
                Column {
                    Text(ProvidersStrings.extensions(bn), color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(12.dp))
                    Box(Modifier.fillMaxWidth().height(8.dp).background(pal.muted.copy(alpha = 0.35f), RoundedCornerShape(4.dp))) {
                        Box(Modifier.fillMaxWidth(pct / 100f).height(8.dp).background(pal.accent, RoundedCornerShape(4.dp)))
                    }
                    Text(
                        "${ProvidersStrings.downloaded(bn)}: ${(if (bn) ProvidersStrings.bnNum(dl) else dl.toString())} • " +
                            "${ProvidersStrings.inactive(bn)}: ${(if (bn) ProvidersStrings.bnNum(off) else off.toString())}",
                        color = pal.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp),
                    )
                }
            }
        }
        Spacer(Modifier.height(24.dp))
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

@Composable
fun RepoDetailScreen(pal: ProvidersPalette, vm: ProvidersViewModel, repoId: String) {
    val state = vm.uiState.collectAsState().value
    val bn = state.isBengali
    val repo = state.repos.firstOrNull { it.id == repoId }
    // (v2.1.29 P3) LazyColumn with keys: a big repo used to compose
    // hundreds of switch rows in a scrolling Column. Card look and
    // spacing unchanged (ProvidersCard carries 6dp vertical padding,
    // so cards sit 12dp apart exactly as before).
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item(key = "header") {
            ProvidersHeader(pal, repo?.name ?: ProvidersStrings.titleProviders(bn))
        }
        if (repo == null) {
            item(key = "notfound") {
                ProvidersCard(pal) { Text(ProvidersStrings.repoNotFound(bn), color = pal.muted, fontSize = 14.sp) }
            }
        } else {
            val rows = state.providersByRepo[repoId] ?: emptyList()
            val loading = repoId in state.loadingRepoIds
            if (loading && rows.isEmpty()) {
                item(key = "loading") {
                    Column {
                        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = pal.accent)
                        }
                        Text(ProvidersStrings.loadingProviders(bn), color = pal.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 16.dp))
                    }
                }
            } else {
                // Category strip (all + MEDIA_RAW types with counts, HTML:13252-13262).
                val names = vm.orderedNames(repoId)
                val catCounts = mutableMapOf<String, Int>()
                for (row in rows) for (t in row.types) catCounts[t] = (catCounts[t] ?: 0) + 1
                // Provider rows, in orderedNames order, filtered by the strip.
                val shown = names.mapNotNull { name -> rows.firstOrNull { it.name == name } }
                    .filter { row -> state.repoTypeFilter == "all" || state.repoTypeFilter in row.types }
                item(key = "categories") {
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        for (type in listOf("all") + MEDIA_RAW) {
                            val n = if (type == "all") names.size else (catCounts[type] ?: 0)
                            val on = state.repoTypeFilter == type
                            val label = if (type == "all") ProvidersStrings.all(bn) else type
                            // Active chip is the Smoky red-orange gradient
                            // pill (Home ProviderTabs pattern). (v2.1.29 C5)
                            // 13.5sp SemiBold, inactive muted, one line.
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(
                                        if (on) Brush.horizontalGradient(listOf(pal.gradient1, pal.gradient2))
                                        else Brush.linearGradient(listOf(pal.card, pal.card)),
                                    )
                                    .border(1.dp, if (on) Color.Transparent else pal.border, RoundedCornerShape(999.dp))
                                    .clickable { vm.setRepoTypeFilter(type) }
                                    .padding(horizontal = 15.dp, vertical = 9.dp),
                            ) {
                                Text(
                                    "$label ($n)",
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (on) pal.onAccent else pal.muted,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                    }
                }
                if (shown.isEmpty() && rows.isNotEmpty()) {
                    item(key = "empty-category") {
                        ProvidersCard(pal) { Text(ProvidersStrings.noProvidersInCategory(bn), color = pal.muted, fontSize = 14.sp) }
                    }
                }
                itemsIndexed(shown, key = { _, row -> row.key }) { index, row ->
                    val res = state.testResults[row.key]
                    val toggling = row.key in state.togglingKeys
                    val testing = row.key in state.testingKeys
                    ProvidersCard(pal) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            // Drag handle is up/down move buttons (see file
                            // header). (v2.1.29 Bug 14) Move by NAME to
                            // the neighbouring visible provider.
                            Column {
                                TextButton(
                                    onClick = { vm.moveProvider(repoId, row.name, shown[index - 1].name) },
                                    enabled = index > 0,
                                ) {
                                    Text("↑", color = if (index > 0) pal.text else pal.muted.copy(alpha = 0.55f), fontSize = 14.sp)
                                }
                                TextButton(
                                    onClick = { vm.moveProvider(repoId, row.name, shown[index + 1].name) },
                                    enabled = index < shown.size - 1,
                                ) {
                                    Text("↓", color = if (index < shown.size - 1) pal.text else pal.muted.copy(alpha = 0.55f), fontSize = 14.sp)
                                }
                            }
                            val icon = iconUrl96(row.iconUrl)
                            if (icon != null) {
                                PosterImage(url = icon, contentDescription = row.name, modifier = Modifier
                                    .width(44.dp).height(44.dp).background(pal.border, RoundedCornerShape(10.dp)))
                            } else {
                                ProviderLogoTile(row.name)
                            }
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(row.name, color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                                    if (row.autoOff) {
                                        Text(
                                            ProvidersStrings.autoOff(bn),
                                            color = pal.onAccent, fontSize = 11.sp,
                                            modifier = Modifier.padding(start = 6.dp).background(pal.danger, RoundedCornerShape(8.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                                val meta = row.metaLine()
                                if (meta.isNotBlank()) Text(meta, color = pal.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (!row.description.isNullOrBlank()) {
                                    Text(row.description, color = pal.muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                if (res != null) {
                                    Text(
                                        testChipsText(res, bn),
                                        color = if (res.passed) pal.success else pal.danger, fontSize = 12.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                }
                                if (row.loadState == "failed") {
                                    val reason = if (row.loadError == "load_failed" || row.loadError == null) "" else ProvidersStrings.testReasonText(row.loadError)
                                    Text(
                                        "✗ ${ProvidersStrings.loadFailed(bn)}$reason",
                                        color = pal.muted, fontSize = 12.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 4.dp),
                                    )
                                }
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                TextButton(onClick = { vm.testProvider(repoId, row.name) }, enabled = !testing) {
                                    Text(ProvidersStrings.test(bn), color = if (testing) pal.muted else pal.accentText, fontSize = 13.sp)
                                }
                                Switch(
                                    checked = row.on && !row.autoOff,
                                    enabled = !toggling,
                                    onCheckedChange = { vm.toggleProvider(repoId, row.name, it) },
                                    colors = SwitchDefaults.colors(
                                        checkedTrackColor = pal.gradient1,
                                        checkedThumbColor = pal.onAccent,
                                        checkedBorderColor = Color.Transparent,
                                        uncheckedTrackColor = pal.card,
                                        uncheckedThumbColor = pal.muted,
                                        uncheckedBorderColor = pal.muted,
                                        disabledCheckedTrackColor = pal.muted,
                                        disabledCheckedThumbColor = pal.card,
                                        disabledUncheckedTrackColor = pal.card,
                                        disabledUncheckedThumbColor = pal.muted,
                                        disabledUncheckedBorderColor = pal.muted,
                                    ),
                                )
                            }
                        }
                    }
                }
                // Custom sites for this repo.
                val sites = state.customSites.filter { it.repoId == repoId }
                if (sites.isNotEmpty()) {
                    item(key = "sites") {
                        ProvidersCard(pal) {
                            Column {
                                for (site in sites) {
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                                        ProviderLogoTile(site.name)
                                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                            Text(site.name, color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(site.url, color = pal.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(site.providerName, color = pal.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        TextButton(onClick = { vm.deleteSite(site) }) {
                                            Text(ProvidersStrings.removeSite(bn), color = pal.danger, fontSize = 13.sp)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                // Bottom buttons: Add site + Delete repo.
                item(key = "actions") {
                    ProvidersCard(pal) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { vm.navigateTo(ProvidersDestination.AddSite(repoId)) },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = pal.accent, contentColor = pal.onAccent, disabledContainerColor = pal.border, disabledContentColor = pal.muted),
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Text(ProvidersStrings.addSite(bn), color = pal.onAccent)
                            }
                            val armed = state.confirmDeleteRepoId == repoId
                            Button(
                                onClick = { vm.deleteRepo(repoId) },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = pal.danger, contentColor = pal.onAccent, disabledContainerColor = pal.border, disabledContentColor = pal.muted),
                                shape = RoundedCornerShape(999.dp),
                            ) {
                                Text(if (armed) ProvidersStrings.deleteConfirm(bn) else ProvidersStrings.delete(bn), color = pal.onAccent)
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Test result chips line: Load/Content/Video ✓/✗ + reason (HTML:13278-13300 chips). */
fun testChipsText(res: ProviderTestResult, bn: Boolean): String {
    val load = if (res.load) "✓ ${ProvidersStrings.chipLoad(bn)}" else "✗ ${ProvidersStrings.chipLoad(bn)}"
    val content = if (res.content) "✓ ${ProvidersStrings.chipContent(bn)}" else "✗ ${ProvidersStrings.chipContent(bn)}"
    val video = if (res.video) "✓ ${ProvidersStrings.chipVideo(bn)}" else "✗ ${ProvidersStrings.chipVideo(bn)}"
    val reason = if (res.passed) "" else ProvidersStrings.testReasonText(res.error ?: res.detail)
    return "$load  $content  $video$reason"
}
