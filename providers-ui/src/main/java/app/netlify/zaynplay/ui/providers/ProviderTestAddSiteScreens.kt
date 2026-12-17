package app.netlify.zaynplay.ui.providers

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.zaynplay.ui.home.GlassThemes
import app.netlify.zaynplay.ui.home.glassSheetBrush
import app.netlify.zaynplay.ui.home.glassSurface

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
    Column(modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(bottom = 112.dp)) {
        ProvidersHeader(pal, ProvidersStrings.testAll(bn))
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
                ) { vm.runTestAll() }
                if (ta.running) {
                    Spacer(Modifier.height(8.dp))
                    Box(
                        modifier = Modifier.fillMaxWidth().height(52.dp)
                            .glassSurface(RoundedCornerShape(999.dp), elevation = 8.dp)
                            .clickable { vm.cancelTestAll() },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(if (bn) "বাতিল" else "Cancel", color = pal.danger, fontSize = 15.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                    }
                }
                if (ta.total > 0) {
                    Spacer(Modifier.height(10.dp))
                    val pct = if (ta.total > 0) ta.done * 100 / ta.total else 0
                    Box(Modifier.fillMaxWidth().height(4.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(99.dp)).background(Color(0xFF787880).copy(alpha = 0.35f), androidx.compose.foundation.shape.RoundedCornerShape(99.dp))) {
                        Box(Modifier.fillMaxWidth(pct / 100f).height(4.dp).background(pal.gradientSelectedBrush(), androidx.compose.foundation.shape.RoundedCornerShape(99.dp)))
                    }
                    Spacer(Modifier.height(8.dp))
                    // (Liquid Glass v6) Flat result rows: 32dp status
                    // tile (green ✓ / pink ✗), name, muted reason,
                    // inset hairline between rows.
                    val resultRows = testAllJobs(state).mapNotNull { (_, row) ->
                        state.testResults[row.key]?.let { row to it }
                    }
                    for ((ri, pair) in resultRows.withIndex()) {
                        val (row, res) = pair
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (res.passed) {
                                ProviderIconTile("✓", Color(0xFF30D158) to Color(0xFF248A3D))
                            } else {
                                ProviderIconTile("✗", Color(0xFFFF6482) to Color(0xFFFF375F))
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(row.name, color = pal.text, fontSize = 14.5.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (!res.passed) {
                                    Text(
                                        ProvidersStrings.testReasonText(res.error).trim(),
                                        color = pal.muted, fontSize = 12.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (ri < resultRows.lastIndex) {
                            Box(
                                Modifier.fillMaxWidth().padding(start = 44.dp).height(1.dp)
                                    .background(pal.muted.copy(alpha = 0.22f)),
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
    Column(modifier = Modifier.fillMaxSize().verticalScroll(scroll).padding(bottom = 112.dp)) {
        ProvidersHeader(pal, ProvidersStrings.addSite(bn))
        // (Liquid Glass v6) No outer card around glass fields:
        // each input is its own radius-26 glass surface.
        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                // Provider picker.
                Box {
                    OutlinedTextField(
                        value = state.siteProv.ifBlank { ProvidersStrings.chooseProvider(bn) },
                        onValueChange = {},
                        readOnly = true,
                        label = { Text(ProvidersStrings.titleProviders(bn)) },
                        singleLine = true,
                        shape = RoundedCornerShape(26.dp),
                        modifier = Modifier.fillMaxWidth().glassSurface(RoundedCornerShape(26.dp), elevation = 8.dp),
                        // (v2.1.26 Fix 2) Explicit Smoky colours — the M3
                        // defaults were unreadable on the dark card.
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = pal.text,
                            unfocusedTextColor = pal.text,
                            focusedLabelColor = pal.muted,
                            unfocusedLabelColor = pal.muted,
                            focusedBorderColor = GlassThemes.current.accent2,
                            unfocusedBorderColor = Color.Transparent,
                            cursorColor = GlassThemes.current.accent2,
                            disabledTextColor = pal.muted,
                            disabledPlaceholderColor = pal.muted,
                            disabledBorderColor = pal.muted.copy(alpha = 0.55f),
                            disabledLabelColor = pal.muted,
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            disabledContainerColor = Color.Transparent,
                        ),
                    )
                TextButton(
                    onClick = { provMenuOpen = true },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                ) { Text("") }
                Text(
                    "›", color = pal.muted, fontSize = 22.sp,
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 16.dp),
                )
                // (v2.1.29 C6) Smoky menu surface + 15sp ink items.
                DropdownMenu(
                    expanded = provMenuOpen,
                    onDismissRequest = { provMenuOpen = false },
                    containerColor = Color.Transparent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(32.dp))
                        .background(glassSheetBrush(), RoundedCornerShape(32.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.45f), RoundedCornerShape(32.dp)),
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
                placeholder = { Text("MovieBox P…", fontSize = 13.sp) },
                singleLine = true,
                shape = RoundedCornerShape(26.dp),
                modifier = Modifier.fillMaxWidth().glassSurface(RoundedCornerShape(26.dp), elevation = 8.dp),
                // (v2.1.26 Fix 2) Explicit Smoky colours — see above.
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = pal.text,
                    unfocusedTextColor = pal.text,
                    focusedPlaceholderColor = pal.muted,
                    unfocusedPlaceholderColor = pal.muted,
                    focusedLabelColor = pal.muted,
                    unfocusedLabelColor = pal.muted,
                    focusedBorderColor = GlassThemes.current.accent2,
                    unfocusedBorderColor = Color.Transparent,
                    cursorColor = GlassThemes.current.accent2,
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
                placeholder = { Text("https://example.com", fontSize = 13.sp) },
                singleLine = true,
                shape = RoundedCornerShape(26.dp),
                modifier = Modifier.fillMaxWidth().glassSurface(RoundedCornerShape(26.dp), elevation = 8.dp),
                // (v2.1.26 Fix 2) Explicit Smoky colours — see above.
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = pal.text,
                    unfocusedTextColor = pal.text,
                    focusedPlaceholderColor = pal.muted,
                    unfocusedPlaceholderColor = pal.muted,
                    focusedLabelColor = pal.muted,
                    unfocusedLabelColor = pal.muted,
                    focusedBorderColor = GlassThemes.current.accent2,
                    unfocusedBorderColor = Color.Transparent,
                    cursorColor = GlassThemes.current.accent2,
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
                    singleLine = true,
                    shape = RoundedCornerShape(26.dp),
                    modifier = Modifier.fillMaxWidth().glassSurface(RoundedCornerShape(26.dp), elevation = 8.dp),
                    // (v2.1.26 Fix 2) Explicit Smoky colours — see above.
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = pal.text,
                        unfocusedTextColor = pal.text,
                        focusedLabelColor = pal.muted,
                        unfocusedLabelColor = pal.muted,
                        focusedBorderColor = GlassThemes.current.accent2,
                        unfocusedBorderColor = Color.Transparent,
                        cursorColor = GlassThemes.current.accent2,
                            disabledTextColor = pal.muted,
                            disabledPlaceholderColor = pal.muted,
                            disabledBorderColor = pal.muted.copy(alpha = 0.55f),
                            disabledLabelColor = pal.muted,
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            disabledContainerColor = Color.Transparent,
                    ),
                )
                TextButton(
                    onClick = { langMenuOpen = true },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                ) { Text("") }
                Text(
                    "›", color = pal.muted, fontSize = 22.sp,
                    modifier = Modifier.align(Alignment.CenterEnd).padding(end = 16.dp),
                )
                DropdownMenu(
                    expanded = langMenuOpen,
                    onDismissRequest = { langMenuOpen = false },
                    containerColor = Color.Transparent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(32.dp))
                        .background(glassSheetBrush(), RoundedCornerShape(32.dp))
                        .border(1.dp, Color.White.copy(alpha = 0.45f), RoundedCornerShape(32.dp)),
                ) {
                    for (lang in SITE_LANGS) {
                        DropdownMenuItem(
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
                Text(state.siteError!!, color = pal.danger, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
            }
            Spacer(Modifier.height(16.dp))
            ProvidersPrimaryButton(
                pal, ProvidersStrings.addSite(bn),
                enabled = !state.siteBusy,
                modifier = Modifier.fillMaxWidth(),
            ) { vm.submitSite(repoId) }
        }
        Spacer(Modifier.height(24.dp))
    }
}
