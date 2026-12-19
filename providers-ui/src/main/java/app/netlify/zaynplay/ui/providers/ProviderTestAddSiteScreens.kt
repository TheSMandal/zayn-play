package app.netlify.zaynplay.ui.providers

import app.netlify.zaynplay.ui.home.ZaynI18n

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynIconTile
import app.netlify.zaynplay.ui.home.ZaynTiles

/**
 * (Phase 4) Test All results page (`testall`, rTestAll HTML:13421-13448)
 * and Add Site page (`addsite`, rAddSite + siteFormHTML HTML:13335-13420).
 *
 * The standalone Test All page renders the SAME `testAll` state the
 * Providers list page shows inline — one run, two views, no second
 * runner (v31RunTestAll is single-flight in the ViewModel).
 */

/** Site languages (LANGS, HTML:12584-12590): option values are the English names. */
private val SITE_LANGS = listOf(
    "English", "Bengali", "Hindi", "Marathi", "Telugu", "Tamil",
    "Gujarati", "Urdu", "Kannada", "Odia", "Malayalam",
)

@Composable
fun TestAllScreen(pal: ProvidersPalette, vm: ProvidersViewModel) {
    val state by vm.uiState.collectAsState()
    val bn = state.isBengali
    val scroll = rememberScrollState()
    Column(modifier = Modifier.fillMaxSize().verticalScroll(scroll)) {
        ProvidersHeader(pal, ProvidersStrings.testAll(bn), ZaynGlyph.CHECK, ZaynTiles.playback)
        val ta = state.testAll
        ProvidersCard(pal) {
            // (v2.1.26 Fix 3 audit) ProvidersCard is a Box — multiple
            // children must be laid out in a Column, never stacked.
            Column {
                ProvidersPrimaryButton(
                    pal,
                    if (ta.running) ProvidersStrings.testing(bn) else ProvidersStrings.testAll(bn),
                    enabled = !ta.running,
                    modifier = Modifier.fillMaxWidth(),
                    tileColors = ZaynTiles.playback,
                ) { vm.runTestAll() }
                if (ta.running) {
                    Spacer(Modifier.height(8.dp))
                    TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { vm.cancelTestAll() }) {
                        Text(ZaynI18n.t("Cancel", "বাতিল"), color = ZaynTiles.playback.second, fontSize = 14.sp)
                    }
                }
                if (ta.total > 0) {
                    Spacer(Modifier.height(10.dp))
                    val pct = if (ta.total > 0) ta.done * 100 / ta.total else 0
                    Box(Modifier.fillMaxWidth().height(6.dp).background(pal.gradientTrackBrush(), androidx.compose.foundation.shape.RoundedCornerShape(99.dp))) {
                        Box(Modifier.fillMaxWidth(pct / 100f).height(6.dp).background(providersTileBrush(ZaynTiles.update), androidx.compose.foundation.shape.RoundedCornerShape(99.dp)))
                    }
                    Spacer(Modifier.height(8.dp))
                    // (v2.1.52) Grouped result rows: provider letter
                    // tile, name/reason, pass/fail Settings tile.
                    val resultJobs = testAllJobs(state)
                        .mapNotNull { (_, row) -> state.testResults[row.key]?.let { row to it } }
                    resultJobs.forEachIndexed { index, (row, res) ->
                        if (index > 0) ProvidersDivider(pal, inset = 44.dp)
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            app.netlify.zaynplay.ui.home.ProviderIcon(
                                name = row.name, size = 32.dp,
                                pluginName = row.pluginName,
                                iconUrl = row.iconUrl ?: "",
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    row.name, color = pal.text, fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold, maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (!res.passed) {
                                    Text(
                                        ProvidersStrings.testReasonText(res.error).trim(),
                                        color = pal.muted, fontSize = 12.sp, maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                            ZaynIconTile(
                                if (res.passed) ZaynGlyph.CHECK else ZaynGlyph.X,
                                if (res.passed) ZaynTiles.update else ZaynTiles.playback,
                                size = 26.dp,
                            )
                        }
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
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun AddSiteScreen(pal: ProvidersPalette, vm: ProvidersViewModel, repoId: String) {
    val state by vm.uiState.collectAsState()
    val bn = state.isBengali
    val scroll = rememberScrollState()
    var provMenuOpen by remember { mutableStateOf(false) }
    var langMenuOpen by remember { mutableStateOf(false) }
    val providers = vm.allProvidersForPicker()
    // Duplicate-name counts, as the JS picker shows them (siteFormHTML, HTML:13335-13420).
    val nameCounts = providers.groupingBy { it.second }.eachCount()
    Column(modifier = Modifier.fillMaxSize().verticalScroll(scroll)) {
        ProvidersHeader(pal, ProvidersStrings.addSite(bn), ZaynGlyph.PLUS, ZaynTiles.providers)
        ProvidersCard(pal) {
            // (v2.1.26 Fix 3 audit) ProvidersCard is a Box — multiple
            // children must be laid out in a Column, never stacked.
            Column {
                // Provider picker.
                Box {
                    OutlinedTextField(
                        value = state.siteProv.ifBlank { ProvidersStrings.chooseProvider(bn) },
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(ProvidersStrings.titleProviders(bn)) },
                        leadingIcon = { ZaynIconTile(ZaynGlyph.GRID, ZaynTiles.providers, size = 28.dp) },
                        singleLine = true,
                        shape = RoundedCornerShape(20.dp),
                        modifier = Modifier.fillMaxWidth(),
                        // (v2.1.26 Fix 2) Explicit Smoky colours — the M3
                        // defaults were unreadable on the dark card.
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = pal.text,
                            unfocusedTextColor = pal.text,
                            focusedLabelColor = pal.muted,
                            unfocusedLabelColor = pal.muted,
                            focusedBorderColor = pal.accent,
                            unfocusedBorderColor = pal.border,
                            cursorColor = pal.accent,
                            disabledTextColor = pal.muted,
                            disabledPlaceholderColor = pal.muted,
                            disabledBorderColor = pal.muted.copy(alpha = 0.55f),
                            disabledLabelColor = pal.muted,
                            focusedContainerColor = pal.card,
                            unfocusedContainerColor = pal.card,
                            disabledContainerColor = pal.card,
                        ),
                    )
                TextButton(
                    onClick = { provMenuOpen = true },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                ) { Text("") }
                // (v2.1.29 C6) Smoky menu surface + 15sp ink items.
                DropdownMenu(
                    expanded = provMenuOpen,
                    onDismissRequest = { provMenuOpen = false },
                    containerColor = Color.Transparent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(pal.gradientCardBrush(), RoundedCornerShape(20.dp))
                        .border(1.dp, pal.border, RoundedCornerShape(20.dp)),
                ) {
                    for ((provRepoId, name) in providers) {
                        val count = nameCounts[name] ?: 1
                        // (v2.1.29 Bug 15) Duplicate names show their
                        // repo, and the pick carries repoId+name.
                        val repoName = state.repos.firstOrNull { it.id == provRepoId }?.name
                        val label = if (count > 1 && !repoName.isNullOrBlank()) {
                            "$name ($repoName)"
                        } else if (count > 1) {
                            "$name ($count)"
                        } else {
                            name
                        }
                        DropdownMenuItem(
                            leadingIcon = {
                                // (v2.1.75) Real provider icon in
                                // the picker, letter only if none.
                                val prow = state.providersByRepo[provRepoId]
                                    ?.firstOrNull { it.name == name }
                                app.netlify.zaynplay.ui.home.ProviderIcon(
                                    name = name, size = 32.dp,
                                    pluginName = prow?.pluginName ?: "",
                                    iconUrl = prow?.iconUrl ?: "",
                                )
                            },
                            text = {
                                Text(
                                    label, color = pal.text, fontSize = 15.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            },
                            onClick = {
                                vm.setSiteField(prov = name, provRepoId = provRepoId)
                                provMenuOpen = false
                            },
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = state.siteName,
                onValueChange = { vm.setSiteField(name = it) },
                label = { Text(ProvidersStrings.siteName(bn)) },
                leadingIcon = { ZaynIconTile(ZaynGlyph.EDIT, ZaynTiles.media, size = 28.dp) },
                placeholder = { Text("MovieBox P…", fontSize = 13.sp) },
                singleLine = true,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
                // (v2.1.26 Fix 2) Explicit Smoky colours — see above.
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = pal.text,
                    unfocusedTextColor = pal.text,
                    focusedPlaceholderColor = pal.muted,
                    unfocusedPlaceholderColor = pal.muted,
                    focusedLabelColor = pal.muted,
                    unfocusedLabelColor = pal.muted,
                    focusedBorderColor = pal.accent,
                    unfocusedBorderColor = pal.border,
                    cursorColor = pal.accent,
                    disabledTextColor = pal.muted,
                    disabledPlaceholderColor = pal.muted,
                    disabledBorderColor = pal.muted.copy(alpha = 0.55f),
                    disabledLabelColor = pal.muted,
                ),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = state.siteUrl,
                onValueChange = { vm.setSiteField(url = it) },
                label = { Text(ProvidersStrings.siteUrl(bn)) },
                leadingIcon = { ZaynIconTile(ZaynGlyph.GLOBE, ZaynTiles.providers, size = 28.dp) },
                placeholder = { Text("https://example.com", fontSize = 13.sp) },
                singleLine = true,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth(),
                // (v2.1.26 Fix 2) Explicit Smoky colours — see above.
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = pal.text,
                    unfocusedTextColor = pal.text,
                    focusedPlaceholderColor = pal.muted,
                    unfocusedPlaceholderColor = pal.muted,
                    focusedLabelColor = pal.muted,
                    unfocusedLabelColor = pal.muted,
                    focusedBorderColor = pal.accent,
                    unfocusedBorderColor = pal.border,
                    cursorColor = pal.accent,
                    disabledTextColor = pal.muted,
                    disabledPlaceholderColor = pal.muted,
                    disabledBorderColor = pal.muted.copy(alpha = 0.55f),
                    disabledLabelColor = pal.muted,
                ),
            )
            Spacer(Modifier.height(12.dp))
            // Language picker.
            Box {
                OutlinedTextField(
                    value = state.siteLang.ifBlank { ProvidersStrings.language(bn) },
                    onValueChange = {},
                    readOnly = true,
                    label = { Text(ProvidersStrings.language(bn)) },
                    leadingIcon = { ZaynIconTile(ZaynGlyph.GLOBE, ZaynTiles.language, size = 28.dp) },
                    singleLine = true,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth(),
                    // (v2.1.26 Fix 2) Explicit Smoky colours — see above.
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = pal.text,
                        unfocusedTextColor = pal.text,
                        focusedLabelColor = pal.muted,
                        unfocusedLabelColor = pal.muted,
                        focusedBorderColor = pal.accent,
                        unfocusedBorderColor = pal.border,
                        cursorColor = pal.accent,
                            disabledTextColor = pal.muted,
                            disabledPlaceholderColor = pal.muted,
                            disabledBorderColor = pal.muted.copy(alpha = 0.55f),
                            disabledLabelColor = pal.muted,
                            focusedContainerColor = pal.card,
                            unfocusedContainerColor = pal.card,
                            disabledContainerColor = pal.card,
                    ),
                )
                TextButton(
                    onClick = { langMenuOpen = true },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                ) { Text("") }
                DropdownMenu(
                    expanded = langMenuOpen,
                    onDismissRequest = { langMenuOpen = false },
                    containerColor = Color.Transparent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(pal.gradientCardBrush(), RoundedCornerShape(20.dp))
                        .border(1.dp, pal.border, RoundedCornerShape(20.dp)),
                ) {
                    for (lang in SITE_LANGS) {
                        DropdownMenuItem(
                            leadingIcon = {
                                ZaynIconTile(ZaynGlyph.GLOBE, ZaynTiles.forName(lang), size = 32.dp)
                            },
                            text = {
                                Text(
                                    lang, color = pal.text, fontSize = 15.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                            },
                            onClick = {
                                vm.setSiteField(lang = lang)
                                langMenuOpen = false
                            },
                        )
                    }
                }
            }
            if (state.siteError != null) {
                Row(
                    modifier = Modifier.padding(top = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ZaynIconTile(ZaynGlyph.INFO, ZaynTiles.playback, size = 28.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(state.siteError!!, color = pal.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                }
            }
            Spacer(Modifier.height(16.dp))
            ProvidersPrimaryButton(
                pal, ProvidersStrings.addSite(bn),
                enabled = !state.siteBusy,
                modifier = Modifier.fillMaxWidth(),
            ) { vm.submitSite(repoId) }
            } // Column (v2.1.26 Fix 3 audit)
        }
        Spacer(Modifier.height(24.dp))
    }
}
