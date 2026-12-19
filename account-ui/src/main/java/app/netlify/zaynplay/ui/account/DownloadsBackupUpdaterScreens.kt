package app.netlify.zaynplay.ui.account

import app.netlify.zaynplay.accountui.R

import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.zaynplay.ui.home.BlankTitleSkeleton
import app.netlify.zaynplay.ui.home.PosterImage
import app.netlify.zaynplay.ui.home.ZaynGlyph
import app.netlify.zaynplay.ui.home.ZaynIconTile
import app.netlify.zaynplay.ui.home.ProviderIcon
import app.netlify.zaynplay.ui.home.ZaynLetterTile
import app.netlify.zaynplay.ui.home.ZaynTiles

/**
 * (Phase 3) Downloads, Backup, Restore, Updater screens.
 *
 * Downloads source: #scr-downloads + buildDownloads (HTML:10812-10896,
 * 12001-12081), ZaynDownloads.kt. Offline play via downloadOpen ->
 * player (audit §8.4). Backup source: ZaynBackup.kt + backupSave arm
 * (audit §6). Restore source: backupRestore arm -> backupImport
 * (audit §7). Updater source: ZaynUpdater.kt + appUpdate* arms
 * (audit §9); the 5-check verifyApk stays entirely native.
 */

/** (v2.1.52) Provider row under a download: the shared colourful
 * letter tile (stable ZaynTiles colour per provider name, same on
 * every page) + provider name in muted 13sp. */
@Composable
private fun DownloadProviderRow(
    name: String,
    muted: Color,
    iconUrl: String = "",
    pluginName: String = "",
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // (v2.1.67) Real provider icon + name. (v2.1.75) The
        // engine-stamped JSON icon now reaches this row.
        ProviderIcon(name = name, size = 24.dp, pluginName = pluginName, iconUrl = iconUrl)
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = name,
            color = muted,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
fun DownloadsScreen(pal: AccountPalette, vm: AccountViewModel, onBack: () -> Unit) {
    // (v2.1.22) Smoky Noir — preview phone 6 'Downloads'. Exact
    // preview structure: page title 22px/800 + subtitle 'Watch
    // offline, anytime' 13px muted (`.pg-h` / `.pg-sub`, NO
    // AccountHeader — the preview has no back bar; system Back still
    // pops to Home), rows as `.dlrow` glass cards (radius 16px,
    // padding 12px, gap 12px) with a 56x84 poster thumb (radius 10px),
    // title 15px bold, status 12.5px muted, and the '✓ Downloaded'
    // badge (11px/700 #4ade80, 1px #4ade80 border, 99px radius, 3/8px
    // padding) on done rows. The storage / orphan / empty cards and
    // the row action buttons (Open / Pause / Resume / Cancel / Retry /
    // Delete / Re-download) are functional additions the preview mock
    // does not show — kept working, listed in REPORT.md. Dark mode
    // renders the preview's exact tokens + ember mesh; light mode
    // keeps the standard light palette.
    val dark = isSmokyDark()
    val tokens = remember(dark) { if (dark) smokyDarkTokens() else null }
    val spal = remember(dark, pal) { if (dark) smokyAccountPalette(tokens!!) else pal }
    val state = vm.uiState.value
    val bn = state.isBengali
    val dl = state.downloads
    var armedAction by remember { mutableStateOf<String?>(null) }
    var deleteCompletedArmed by remember { mutableStateOf(false) }
    // Live progress: 2 s poll while visible (audit U-19 — no event
    // channel was verified, so none is invented).
    DisposableEffect(Unit) {
        vm.startDownloadsPolling()
        onDispose { vm.stopDownloadsPolling() }
    }
    Box(modifier = Modifier.fillMaxSize().background(spal.gradientBgBrush())) {
        Column(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())
                    .accountContentWidth(vm.formFactor)
                    // (v2.1.23 Fix 6, refined: Home-aligned)
                    // Edge-to-edge: this column starts at y=0, so the
                    // 'Downloads' title needs statusBarsPadding().
                    // Column top is 4dp (was 6dp) + the title's own
                    // 6dp = the title starts at statusBar + 10dp,
                    // exactly Home's AppBar top. The mesh background
                    // stays full-bleed behind the bar.
                    .statusBarsPadding()
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 112.dp), // (v2.1.30) clear floating pill nav
            ) {
                Text(
                    if (bn) "ডাউনলোড" else "Downloads",
                    style = spal.gradientHeadingStyle(22.sp, FontWeight.ExtraBold),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 2.dp, top = 6.dp),
                )
                Text(
                    if (bn) "অফলাইনে দেখুন, যেকোনো সময়" else "Watch offline, anytime",
                    color = spal.muted, fontSize = 13.sp,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 2.dp, top = 2.dp, bottom = 14.dp),
                )
                // (S11) SmokySettingsCard everywhere; sideMargin 0 because
                // this column already pads 16dp (no double inset).
                SmokySettingsCard(spal, modifier = Modifier.padding(vertical = 5.dp), sideMargin = 0.dp) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ZaynIconTile(ZaynGlyph.DOWNLOAD, ZaynTiles.update)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                if (bn) "স্টোরেজ" else "Storage",
                                color = spal.text, fontSize = 16.sp, fontWeight = FontWeight.Medium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        // (v2.1.23 Fix 10) Downloads #4 'Storage Gauge' from the approved
                        // gallery (cloud/downloads-designs-5.html, phone #4): big usage
                        // bar (12dp, radius 99, track White .12, fill red-orange
                        // gradient #FF2D20→#FF7A18, width = used/total) + Used / Free /
                        // Total row (12.5sp muted, space-between) under it. Values stay
                        // live from the device; unknown (-1) shows "—" and an empty bar.
                        // Light mode: the gallery is dark-only, so the track uses the
                        // app's light line colour (spal.border) instead of White .12,
                        // which would be invisible on the white card; the fill gradient
                        // is the same literals in both modes (dark tokens are equal).
                        val usedFrac = if (dl.totalBytes > 0) {
                            (dl.usedBytes.toFloat() / dl.totalBytes.toFloat()).coerceIn(0f, 1f)
                        } else 0f
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp)
                                .height(12.dp)
                                .clip(RoundedCornerShape(99.dp))
                                .background(spal.gradientTrackBrush(), RoundedCornerShape(99.dp)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(usedFrac)
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(
                                        Brush.linearGradient(
                                            listOf(ZaynTiles.update.first, ZaynTiles.update.second),
                                        ),
                                        RoundedCornerShape(99.dp),
                                    ),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text((if (bn) "ব্যবহৃত: " else "Used: ") + AccountStrings.formatBytes(dl.usedBytes), color = spal.muted, fontSize = 12.5.sp, maxLines = 1)
                            Text((if (bn) "খালি: " else "Free: ") + AccountStrings.formatBytes(dl.freeBytes), color = spal.muted, fontSize = 12.5.sp, maxLines = 1)
                            Text((if (bn) "মোট: " else "Total: ") + AccountStrings.formatBytes(dl.totalBytes), color = spal.muted, fontSize = 12.5.sp, maxLines = 1)
                        }
                        if (dl.path.isNotBlank()) {
                            Text(
                                dl.path, color = spal.muted, fontSize = 12.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                        Text(
                            if (bn) {
                                "ডাউনলোড ফোনের Download/Zayn Play ফোল্ডারে থাকে।"
                            } else {
                                "Downloads are saved in your phone's Download/Zayn Play folder."
                            },
                            color = spal.muted, fontSize = 12.sp, lineHeight = 16.sp,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
                if (dl.orphans.isNotEmpty()) {
                    SmokySettingsCard(spal, modifier = Modifier.padding(vertical = 5.dp), sideMargin = 0.dp) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ZaynIconTile(ZaynGlyph.TRASH, ZaynTiles.general)
                                Spacer(Modifier.width(12.dp))
                                Text(
                                    if (bn) {
                                        "${dl.orphans.size}টি অনাথ ফাইল — কোনো ডাউনলোডের সঙ্গে নেই।"
                                    } else {
                                        "${dl.orphans.size} orphan file(s) — files with no download row."
                                    },
                                    color = spal.text, fontSize = 13.sp,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            AccountSecondaryButton(spal, if (bn) "অনাথ ফাইল মুছুন" else "Delete orphan files") { vm.deleteOrphans() }
                        }
                    }
                }
                val doneCount = remember(dl.items) { dl.items.count { it.status == "done" } }
                if (doneCount >= 1) {
                    Spacer(Modifier.height(6.dp))
                    AccountDangerButton(
                        spal,
                        when {
                            deleteCompletedArmed && bn -> "আবার ট্যাপ করুন — সম্পন্ন ডাউনলোড মুছে যাবে"
                            deleteCompletedArmed -> "Tap again — completed downloads will be deleted"
                            bn -> "সম্পন্ন ডাউনলোড মুছুন ($doneCount)"
                            else -> "Delete completed ($doneCount)"
                        },
                    ) {
                        if (deleteCompletedArmed) {
                            deleteCompletedArmed = false
                            vm.deleteCompletedDownloads()
                        } else {
                            deleteCompletedArmed = true
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
                if (dl.items.isEmpty() && !dl.loading) {
                    SmokySettingsCard(spal, modifier = Modifier.padding(vertical = 5.dp), sideMargin = 0.dp) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ZaynIconTile(ZaynGlyph.DOWNLOAD, ZaynTiles.update)
                            Spacer(Modifier.width(12.dp))
                            Text(
                                if (bn) "এখনো কোনো ডাউনলোড নেই।" else "No downloads yet.",
                                color = spal.muted, fontSize = 13.sp,
                            )
                        }
                    }
                }
                // (v2.1.38) Overall summary: what is downloading now,
                // how many wait in queue, done/failed counts — then
                // rows sorted downloading → waiting (queue order) →
                // paused → failed → done, so the queue reads clearly.
                // (v2.6.5 perf) Sort + counts remembered on the items
                // list: the 2 s progress poll recomposed this screen
                // and re-sorted/re-counted every time. LazyColumn
                // conversion skipped — the screen is one grouped card
                // in a scrolling column; converting risks visual drift.
                val sortedItems = remember(dl.items) { dl.items.sortedWith(
                    compareBy(
                        { row ->
                            when (row.status) {
                                "downloading" -> 0
                                "queued" -> 1
                                "paused" -> 2
                                "failed" -> 3
                                "done" -> 4
                                else -> 5
                            }
                        },
                        { it.queueSeq },
                    ),
                ) }
                val queuedIds = remember(sortedItems) {
                    sortedItems.filter { it.status == "queued" }.map { it.id }
                }
                if (dl.items.isNotEmpty()) {
                    val dlNow = remember(dl.items) { dl.items.filter { it.status == "downloading" } }
                    val waitN = remember(dl.items) { dl.items.count { it.status == "queued" } }
                    val doneN = remember(dl.items) { dl.items.count { it.status == "done" } }
                    val failN = remember(dl.items) { dl.items.count { it.status == "failed" } }
                    SmokySettingsCard(spal, modifier = Modifier.padding(vertical = 5.dp), sideMargin = 0.dp) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Text(
                                when {
                                    dlNow.isNotEmpty() -> (if (bn) "ডাউনলোড হচ্ছে: " else "Downloading: ") +
                                        dlNow.joinToString(", ") { "${it.title} ${it.progressPct.coerceIn(0, 100)}%" }
                                    waitN > 0 -> if (bn) "অপেক্ষায় আছে: ${waitN}টি" else "Waiting: $waitN"
                                    else -> if (bn) "কোনো ডাউনলোড চলছে না" else "No active downloads"
                                },
                                color = spal.text, fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2, overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                if (bn) {
                                    "চলছে ${dlNow.size} • অপেক্ষা $waitN • হয়েছে $doneN" +
                                        if (failN > 0) " • ব্যর্থ $failN" else ""
                                } else {
                                    "Downloading ${dlNow.size} • Waiting $waitN • Done $doneN" +
                                        if (failN > 0) " • Failed $failN" else ""
                                },
                                color = spal.muted, fontSize = 12.5.sp,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }
                // (v2.1.52) Downloads in ONE grouped radius-26
                // list: flat rows, hairlines inset past the poster.
                if (sortedItems.isNotEmpty()) {
                  SmokySettingsCard(spal, modifier = Modifier.padding(vertical = 5.dp), sideMargin = 0.dp) {
                    Column {
                      sortedItems.forEachIndexed { rowIndex, row ->
                        if (rowIndex > 0) AccountDivider(spal, inset = 84.dp)
                        Box(
                            modifier = Modifier.fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                        ) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                PosterImage(
                                    url = row.poster,
                                    contentDescription = row.title.ifBlank { "Poster" },
                                    modifier = Modifier.size(width = 56.dp, height = 84.dp)
                                        .clip(RoundedCornerShape(10.dp)),
                                    fallbackTitle = row.title,
                                    // (v2.6.5 perf) 56x84dp thumb needs no
                                    // 512px card decode.
                                    targetMaxPx = 256,
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    if (row.title.isBlank()) {
                                        // (v2.1.96) Blank title =
                                        // skeleton bar, never
                                        // "Untitled"/"শিরোনাম নেই".
                                        BlankTitleSkeleton(
                                            spal.muted.copy(alpha = 0.35f),
                                            Modifier.fillMaxWidth(0.65f).height(18.dp),
                                        )
                                    } else Text(
                                        row.title,
                                        color = spal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        // (v2.1.43 download fix) Never "-1%":
                                        // % is real (segments / bytes), the
                                        // total MB shows with "~" while it
                                        // is a measured HLS estimate, and an
                                        // unknown total shows downloaded MB
                                        // only instead of "/ -".
                                        buildString {
                                            append(AccountStrings.downloadStateText(row.status, row.fileMissing, bn))
                                            if (row.status == "downloading" || row.status == "queued" ||
                                                row.status == "paused" || row.status == "done"
                                            ) {
                                                append(" • ${row.progressPct.coerceIn(0, 100)}%")
                                            }
                                            append(" • ${AccountStrings.formatBytes(row.downloadedBytes)}")
                                            if (row.totalBytes > 0) {
                                                append(" / ")
                                                if (row.totalEstimated) append("~")
                                                append(AccountStrings.formatBytes(row.totalBytes))
                                            }
                                        },
                                        color = spal.muted, fontSize = 12.5.sp,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 2.dp),
                                    )
                                    // (v2.1.38) Exactly what this row is:
                                    // S/E + episode name, server, quality,
                                    // and queue position while waiting.
                                    val epLine = buildList {
                                        val se = listOfNotNull(
                                            row.season?.let { "S$it" },
                                            row.episode?.let { "E$it" },
                                        ).joinToString(" ")
                                        if (se.isNotBlank()) add(se)
                                        if (row.episodeName.isNotBlank() &&
                                            !row.episodeName.equals("null", ignoreCase = true)
                                        ) add(row.episodeName)
                                        if (row.source.isNotBlank()) add(row.source)
                                        if (row.quality > 0) add("${row.quality}p")
                                        if (row.status == "queued") {
                                            val pos = queuedIds.indexOf(row.id) + 1
                                            if (pos > 0) {
                                                add(
                                                    if (bn) "লাইনে #$pos" else "Queue #$pos",
                                                )
                                            }
                                        }
                                    }.joinToString(" • ")
                                    if (epLine.isNotBlank()) {
                                        Text(
                                            epLine, color = spal.muted, fontSize = 12.sp,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(top = 1.dp),
                                        )
                                    }
                                    if (row.status == "failed" && row.error.isNotBlank()) {
                                        Text(
                                            (if (bn) "সমস্যা: " else "Error: ") + row.error,
                                            color = spal.danger, fontSize = 13.sp,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (row.status == "done" && !row.fileMissing) {
                                    val green = ZaynTiles.update.second
                                    Text(
                                        if (bn) "✓ ডাউনলোড হয়েছে" else "✓ Downloaded",
                                        color = green, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(99.dp))
                                            .background(spal.gradientChipBrush(), RoundedCornerShape(99.dp))
                                            .border(1.dp, green.copy(alpha = 0.55f), RoundedCornerShape(99.dp))
                                            .padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                            if (row.providerName.isNotBlank()) {
                                DownloadProviderRow(row.providerName, spal.muted, row.providerIconUrl, row.providerPluginName)
                            }
                            // (v2.1.38) Per-row gradient progress bar.
                            if (row.status == "downloading" || row.status == "queued" ||
                                row.status == "paused"
                            ) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 8.dp)
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(99.dp))
                                        .background(spal.gradientTrackBrush(), RoundedCornerShape(99.dp)),
                                ) {
                                    if (row.status == "downloading" && row.totalBytes <= 0L &&
                                        row.downloadedBytes > 0L
                                    ) {
                                        // (v2.1.43) Server will not say the
                                        // total: a moving bar, never a
                                        // stuck fake fraction.
                                        LinearProgressIndicator(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .fillMaxHeight()
                                                .clip(RoundedCornerShape(99.dp)),
                                            color = ZaynTiles.update.second,
                                            trackColor = Color.Transparent,
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxHeight()
                                                .fillMaxWidth(
                                                    (row.progressPct.coerceIn(0, 100) / 100f)
                                                        .coerceAtLeast(0.02f),
                                                )
                                                .clip(RoundedCornerShape(99.dp))
                                                .background(
                                                    Brush.linearGradient(
                                                        listOf(ZaynTiles.update.first, ZaynTiles.update.second),
                                                    ),
                                                    RoundedCornerShape(99.dp),
                                                ),
                                        )
                                    }
                                }
                            }
                            Row {
                                fun armKey(action: String) = row.id + ":" + action
                                when {
                                    row.fileMissing -> {
                                        TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { vm.redownload(row) }) {
                                            Text(if (bn) "আবার ডাউনলোড" else "Re-download", color = spal.accentText, fontSize = 15.sp)
                                        }
                                    }
                                    row.status == "done" -> {
                                        TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { vm.openDownload(row.id) }) {
                                            Text(if (bn) "খুলুন" else "Open", color = spal.accentText, fontSize = 15.sp)
                                        }
                                    }
                                    row.status == "downloading" -> {
                                        TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { vm.downloadControl(row.id, "pause") }) {
                                            Text(if (bn) "থামান" else "Pause", color = spal.accentText, fontSize = 15.sp)
                                        }
                                        TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                            if (armedAction == armKey("cancel")) {
                                                armedAction = null
                                                vm.downloadControl(row.id, "cancel")
                                            } else {
                                                armedAction = armKey("cancel")
                                            }
                                        }) {
                                            Text(
                                                if (armedAction == armKey("cancel")) {
                                                    if (bn) "আবার ট্যাপ — বাতিল হবে" else "Tap again to cancel"
                                                } else {
                                                    if (bn) "বাতিল" else "Cancel"
                                                },
                                                color = spal.danger, fontSize = 15.sp,
                                            )
                                        }
                                    }
                                    row.status == "queued" || row.status == "paused" || row.status == "failed" -> {
                                        if (row.status == "paused") {
                                            TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { vm.downloadControl(row.id, "resume") }) {
                                                Text(if (bn) "চালু করুন" else "Resume", color = spal.accentText, fontSize = 15.sp)
                                            }
                                        }
                                        if (row.status == "failed") {
                                            TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = { vm.downloadControl(row.id, "retry") }) {
                                                Text(if (bn) "আবার চেষ্টা" else "Retry", color = spal.accentText, fontSize = 15.sp)
                                            }
                                        }
                                        TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                            if (armedAction == armKey("cancel")) {
                                                armedAction = null
                                                vm.downloadControl(row.id, "cancel")
                                            } else {
                                                armedAction = armKey("cancel")
                                            }
                                        }) {
                                            Text(
                                                if (armedAction == armKey("cancel")) {
                                                    if (bn) "আবার ট্যাপ — বাতিল হবে" else "Tap again to cancel"
                                                } else {
                                                    if (bn) "বাতিল" else "Cancel"
                                                },
                                                color = spal.danger, fontSize = 15.sp,
                                            )
                                        }
                                    }
                                }
                                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                                    if (armedAction == armKey("delete")) {
                                        armedAction = null
                                        vm.downloadControl(row.id, "delete")
                                    } else {
                                        armedAction = armKey("delete")
                                    }
                                }) {
                                    Text(
                                        if (armedAction == armKey("delete")) {
                                            if (bn) "আবার ট্যাপ — মুছে যাবে" else "Tap again to delete"
                                        } else {
                                            if (bn) "মুছুন" else "Delete"
                                        },
                                        color = spal.danger, fontSize = 15.sp,
                                    )
                                }
                            }
                        }
                        }
                      }
                    }
                  }
                }
                ErrorText(spal, dl.error)
            }
        }
        Box(modifier = Modifier.align(Alignment.BottomCenter)) {
            SmokyDock(
                active = "downloads",
                onHome = { vm.goHome() },
                onSearch = { vm.onNavigate(AccountNav.Go("search")) },
                onLibrary = { vm.onNavigate(AccountNav.Go("library")) },
                onDownloads = {},
                onSettings = { vm.navigateAsRoot(AccountDestination.SettingsHub) },
                muted = spal.muted,
                glassCard = spal.card,
                line = spal.border,
                gradient1 = if (dark) tokens!!.redOrange1 else Color(0xFF333333),
                gradient2 = if (dark) tokens!!.redOrange2 else Color(0xFF1A1A1A),
                bn = bn,
            )
        }
    }
}

@Composable
fun BackupScreen(pal: AccountPalette, vm: AccountViewModel, onBack: () -> Unit) {
    val bn = vm.uiState.value.isBengali
    val backup = vm.uiState.value.backup
    // (v2.1.25 full-app audit) Smoky palette + mesh + dock, like every
    // other Settings page (same derivation as DownloadsScreen): before,
    // this screen used the raw host palette — pure-black bg/card and the
    // GREEN #22B05A primary button in dark mode. Fonts unchanged
    // (15sp body / 14sp / 13sp muted match the Settings scale).
    val dark = isSmokyDark()
    val tokens = remember(dark) { if (dark) smokyDarkTokens() else null }
    val spal = remember(dark, pal) { if (dark) smokyAccountPalette(tokens!!) else pal }
    SettingsScaffold(spal, vm, if (bn) "ব্যাকআপ" else "Backup", onBack, smoky = true, subtitle = if (bn) "আপনার অ্যাকাউন্ট সিঙ্ক" else "Your account sync", currentTab = "g-upd") {
        SmokySettingsCard(spal, modifier = Modifier.padding(vertical = 6.dp)) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    ZaynIconTile(ZaynGlyph.BACKUP, ZaynTiles.backup)
                    Spacer(Modifier.width(12.dp))
                    Text(
                    if (bn) {
                        "আপনার সেটিংস, লাইব্রেরি, অগ্রগতি ও ডাউনলোডের তালিকা ডাউনলোডে একটি ফাইলে ব্যাকআপ করুন। " +
                            "সাইন-ইন টোকেন কখনো রপ্তানি হয় না — নতুন ইনস্টলে রিস্টোরের পর আবার সাইন ইন করুন।"
                    } else {
                        "Back up your settings, library, progress and downloads list to a file in Downloads. " +
                            "Your sign-in token is never exported — sign in again after a restore on a fresh install."
                    },
                    color = spal.text, fontSize = 15.sp,
                    modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(16.dp))
                AccountPrimaryButton(
                    spal,
                    when {
                        backup.busy && bn -> "ব্যাকআপ হচ্ছে…"
                        backup.busy -> "Backing up…"
                        bn -> "এখন ব্যাকআপ করুন"
                        else -> "Back up now"
                    },
                    enabled = !backup.busy,
                ) {
                    vm.manualBackup()
                }
                if (!backup.lastFile.isNullOrBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text((if (bn) "রাখা হয়েছে: " else "Saved: ") + backup.lastFile, color = spal.text, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 0.dp))
                    if (!backup.lastPath.isNullOrBlank()) Text(backup.lastPath!!, color = spal.muted, fontSize = 13.sp)
                    Text("${AccountStrings.formatBytes(backup.lastBytes)}", color = spal.muted, fontSize = 13.sp)
                }
                ErrorText(spal, backup.error)
                Spacer(Modifier.height(12.dp))
                Text(
                    (if (bn) "স্বয়ংক্রিয় ব্যাকআপ: " else "Automatic backup: ") +
                        "${vm.settingString("backupFreq", "weekly")} → ${vm.settingString("backupFolder", "/Zayn Play/Backup")}. " +
                        if (bn) {
                            "সেটিংস → ব্যাকআপ ও রিস্টোরে বদলান। সর্বশেষ ৪টি ব্যাকআপ ফাইল রাখা হয়।"
                        } else {
                            "Change it in Settings → Backup & Restore. The latest 4 backup files are kept."
                        },
                    color = spal.muted, fontSize = 13.sp,
                    modifier = Modifier.padding(horizontal = 0.dp),
                )
            }
        }
    }
}

@Composable
fun RestoreScreen(pal: AccountPalette, vm: AccountViewModel, onBack: () -> Unit) {
    val bn = vm.uiState.value.isBengali
    val backup = vm.uiState.value.backup
    // (v2.1.25 full-app audit) Smoky palette + mesh + dock — see
    // BackupScreen: raw `pal` was pure-black bg/card + GREEN primary
    // button in dark mode. Fonts unchanged (15sp body / 14sp match
    // the Settings scale).
    val dark = isSmokyDark()
    val tokens = remember(dark) { if (dark) smokyDarkTokens() else null }
    val spal = remember(dark, pal) { if (dark) smokyAccountPalette(tokens!!) else pal }
    SettingsScaffold(spal, vm, if (bn) "রিস্টোর" else "Restore", onBack, smoky = true, subtitle = if (bn) "আপনার অ্যাকাউন্ট সিঙ্ক" else "Your account sync", currentTab = "g-upd") {
        SmokySettingsCard(spal, modifier = Modifier.padding(vertical = 6.dp)) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(verticalAlignment = Alignment.Top) {
                    ZaynIconTile(ZaynGlyph.BACKUP, ZaynTiles.backup)
                    Spacer(Modifier.width(12.dp))
                    Text(
                    if (bn) {
                        "রিস্টোর ব্যাকআপ ফাইল এই ডিভাইসে মিশিয়ে দেয়। ডিভাইসের কিছু হারাবে না।"
                    } else {
                        "Restore merges a backup file into this device. Nothing on the device is lost."
                    },
                    color = spal.text, fontSize = 15.sp,
                    modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(16.dp))
                AccountPrimaryButton(
                    spal,
                    when {
                        backup.busy && bn -> "রিস্টোর হচ্ছে…"
                        backup.busy -> "Restoring…"
                        bn -> "ব্যাকআপ ফাইল বেছে নিন"
                        else -> "Choose backup file"
                    },
                    enabled = !backup.busy,
                ) {
                    vm.onNavigate(AccountNav.PickRestoreFile)
                }
                if (!backup.restoreResult.isNullOrBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(backup.restoreResult!!, color = spal.green, fontSize = 14.sp)
                }
                ErrorText(spal, backup.error)
            }
        }
    }
}

/** (v2.1.27 Fix 5) Twin of ZaynUpdater.cleanChangelog: the release
 * body minus the machine-metadata lines (`versionCode:`,
 * `APK SHA-256:`, `SHA-256 <abi>:`) so the user only ever sees the
 * real release notes. A twin is forced by the module boundary —
 * :account-ui cannot depend on :app, where ZaynUpdater lives — keep
 * the two in sync. */
private fun cleanUpdateChangelog(body: String): String {
    if (body.isBlank()) return ""
    val meta = Regex(
        """^(versionCode|APK SHA-256|SHA-256\s+(arm64-v8a|armeabi-v7a|x86_64|x86))\s*:.*$""",
        RegexOption.IGNORE_CASE,
    )
    val kept = body.lines().filter { !meta.matches(it.trim()) }
    return kept.joinToString("\n").trim().replace(Regex("\n{3,}"), "\n\n")
}

@Composable
fun UpdaterScreen(pal: AccountPalette, vm: AccountViewModel, onBack: () -> Unit) {
    val bn = vm.uiState.value.isBengali
    val update = vm.uiState.value.update
    // (v2.1.25 full-app audit) Smoky palette + mesh + dock — see
    // BackupScreen: raw `pal` was pure-black bg/card + GREEN primary
    // button in dark mode. Fonts unchanged (16sp Bold title / 18sp
    // Bold accent headline / 13sp muted / 12sp note match the scale).
    val dark = isSmokyDark()
    val tokens = remember(dark) { if (dark) smokyDarkTokens() else null }
    val spal = remember(dark, pal) { if (dark) smokyAccountPalette(tokens!!) else pal }
    val record = update.record
    // (audit W9-U-D) Installed version, read live from PackageManager —
    // never a hardcoded literal (the old "v2.1.18 (versionCode 2118)"
    // line went stale on the next bump). Falls back to the engine's
    // installedVersionCode, then to a bare name when both are unknown.
    val context = LocalContext.current
    val installedVersionLine = remember(update.installedVersionCode) {
        try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                info.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                info.versionCode.toLong()
            }
            "Zayn Play v${info.versionName ?: "?"} (versionCode $code)"
        } catch (e: Exception) {
            null
        } ?: (if (update.installedVersionCode > 0) {
            "Zayn Play (versionCode ${update.installedVersionCode})"
        } else {
            "Zayn Play"
        })
    }
    // (v2.1.27 Fix 5) The direct Update screen: Settings → Update
    // lands here (see FIX5-REPORT.md for the one-line hub change in
    // SettingsScreens.kt) with the "Check for updates" option on it.
    SettingsScaffold(spal, vm, if (bn) "আপডেট" else "Update", onBack, smoky = true, subtitle = if (bn) "আপডেট দেখুন" else "Check for updates", currentTab = "updater") {
        SmokySettingsCard(spal, modifier = Modifier.padding(vertical = 6.dp)) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                // (v2.1.36 owner: update popup/screen must match the
                // app UI and look stylish) Same header as the update
                // popup: centred transparent logo, centred title
                // and installed-version line.
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // (v2.1.62 owner pick) Bigger design-28 logo mark
                    // (larger Z, dark tile kept, not transparent).
                    AccountGradientLogo(spal, 120.dp)
                    Spacer(Modifier.height(14.dp))
                    Text(
                        if (record != null && record.updateAvailable) {
                            if (bn) "নতুন আপডেট এসেছে" else "New update available"
                        } else {
                            "Zayn Play"
                        },
                        style = spal.gradientHeadingStyle(20.sp, FontWeight.Bold),
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        installedVersionLine, color = spal.muted, fontSize = 14.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                    if (update.installedVersionCode > 0) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            (if (bn) "ইনস্টল করা versionCode: " else "Installed versionCode: ") +
                                update.installedVersionCode,
                            color = spal.muted, fontSize = 12.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                        )
                    }
                    if (record != null && record.updateAvailable) {
                        Spacer(Modifier.height(12.dp))
                        // Version pill, same as the popup (accent fill,
                        // onAccent bold; + real size when known).
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(spal.gradientSelectedBrush(), RoundedCornerShape(999.dp))
                                .padding(horizontal = 16.dp, vertical = 7.dp),
                        ) {
                            Text(
                                if (record.size > 0) {
                                    "v${record.version}  \u2022  " + AccountStrings.formatBytes(record.size)
                                } else {
                                    "v${record.version}"
                                },
                                color = spal.onAccent, fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                if (record != null && record.updateAvailable) {
                    Text((if (bn) "ফাইল: " else "Asset: ") + record.assetName, color = spal.muted, fontSize = 13.sp)
                    // (v2.1.27 Fix 5) What's new — the FULL real release
                    // notes, machine-metadata lines stripped
                    // (cleanUpdateChangelog), never the old 500-char
                    // raw cut that showed versionCode:/SHA-256 lines.
                    val notes = cleanUpdateChangelog(record.changelog)
                    if (notes.isNotBlank()) {
                        Spacer(Modifier.height(12.dp))
                        // (v2.1.36) What's new inside an inner surface
                        // card, matching the update popup.
                        // Flat inside the grouped card — no nested card.
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                ZaynIconTile(ZaynGlyph.UPDATE, ZaynTiles.update, size = 24.dp)
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    if (record.version.isNotBlank()) (if (bn) "v${record.version}-এ নতুন কী" else "What's new in v${record.version}") else (if (bn) "নতুন কী" else "What's new"),
                                    color = spal.text, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                                )
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(notes, color = spal.muted, fontSize = 13.sp, lineHeight = 18.sp)
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    // (v2.1.28) Direct install: the download runs with
                    // autoInstall=false, and the old screen never
                    // offered the install step afterwards — the
                    // primary button stayed "আপডেট বসান" (re-download)
                    // and the only "Install downloaded update" button
                    // lived in the no-update branch below, unreachable
                    // while an update record exists. That is the
                    // owner's "the direct install option isn't coming".
                    // Once downloaded+verified, the primary button IS
                    // the install button.
                    AccountPrimaryButton(
                        spal,
                        when {
                            update.installing -> if (bn) "Downloads খুলছে…" else "Opening Downloads…"
                            update.downloading -> if (bn) "ডাউনলোড হচ্ছে…" else "Downloading…"
                            // (Downloads flow) Downloaded+verified APK
                            // is in Download/Zayn Play; this opens
                            // Downloads, the user taps the APK there.
                            update.downloaded -> "Open Downloads"
                            else -> if (bn) "আপডেট ডাউনলোড করুন" else "Download update"
                        },
                        enabled = !update.downloading && !update.installing,
                    ) {
                        if (update.downloaded) vm.openDownloads() else vm.downloadUpdate()
                    }
                    // (v2.1.28) Visible progress while downloading: a
                    // moving bar + plain text here, and the real
                    // percentage/MB in the system notification
                    // (ZaynUpdater.notifyDownloadProgress). Before,
                    // only the button label changed, so the owner
                    // could not tell it was downloading.
                    if (update.downloading) {
                        Spacer(Modifier.height(12.dp))
                        // (v2.1.33) Real determinate progress: bar + % +
                        // MB downloaded / total, polled from the engine.
                        if (update.downloadPct >= 0) {
                            LinearProgressIndicator(
                                progress = { update.downloadPct / 100f },
                                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                                color = ZaynTiles.update.second,
                                trackColor = spal.muted.copy(alpha = 0.35f),
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                                color = ZaynTiles.update.second,
                                trackColor = spal.muted.copy(alpha = 0.35f),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            when {
                                update.downloadPct >= 0 && update.downloadTotalBytes > 0 ->
                                    "${update.downloadPct}% • ${AccountStrings.formatBytes(update.downloadedBytes)} / ${AccountStrings.formatBytes(update.downloadTotalBytes)}" +
                                        if (bn) " — অ্যাপ বন্ধ করবেন না।" else " — do not close the app."
                                update.downloadedBytes > 0 ->
                                    AccountStrings.formatBytes(update.downloadedBytes) +
                                        if (bn) " ডাউনলোড হয়েছে — অ্যাপ বন্ধ করবেন না।" else " downloaded — do not close the app."
                                else -> if (bn) "ডাউনলোড শুরু হচ্ছে…" else "Starting download…"
                            },
                            color = spal.muted, fontSize = 13.sp,
                        )
                    }
                    // (v2.1.28) The downloaded/installing status line
                    // was suppressed exactly when an update record
                    // exists (the trailing block below required
                    // record==null), so "downloaded — install now?"
                    // never showed. Show it in this branch too.
                    if ((update.downloaded || update.installing) && !update.statusText.isNullOrBlank()) {
                        Spacer(Modifier.height(8.dp))
                        StatusText(spal, update.statusText)
                    }
                    Spacer(Modifier.height(10.dp))
                    // (audit W9-U-E) Reinstall is disabled while a
                    // download or install runs: installUpdate() starts
                    // with updateJob?.cancel(), so a mid-download tap
                    // cancelled the download job and restarted it from
                    // scratch. AccountSecondaryButton takes no `enabled`
                    // param (its file is owned by another worker), so
                    // the disabled state is rendered here with a
                    // disabled OutlinedButton in the same shape; the
                    // label inherits the dimmed disabled content
                    // colour (no explicit colour, so it greys out).
                    if (update.downloading || update.installing) {
                        AccountSecondaryButton(
                            spal, if (bn) "আবার ডাউনলোড করুন" else "Download again", enabled = false,
                        ) { }
                    } else {
                        AccountSecondaryButton(spal, if (bn) "আবার ডাউনলোড করুন" else "Download again") { vm.downloadUpdate() }
                    }
                    // (v2.1.27 Fix 5) The "check your update" option
                    // stays on the screen even when an update is
                    // already found — a re-check must not cancel a
                    // download/install in flight (updateJob is
                    // shared), so it is disabled while busy, same
                    // pattern as Reinstall above.
                    Spacer(Modifier.height(10.dp))
                    if (update.downloading || update.installing || update.checking) {
                        AccountSecondaryButton(
                            spal,
                            if (update.checking) {
                                if (bn) "আপডেট দেখা হচ্ছে…" else "Checking for updates…"
                            } else {
                                if (bn) "আপডেট দেখুন" else "Check for updates"
                            },
                            enabled = false,
                        ) { }
                    } else {
                        AccountSecondaryButton(spal, if (bn) "আপডেট দেখুন" else "Check for updates") { vm.checkUpdate(manual = true) }
                    }
                } else {
                    // (v2.1.25 Fix 5-ext) The check auto-runs on open,
                    // so while it runs the status says so instead of
                    // "Tap below to check for updates." The button
                    // stays as a manual re-check.
                    StatusText(
                        spal,
                        update.statusText ?: (if (update.checking) {
                            if (bn) "আপডেট দেখা হচ্ছে…" else "Checking for updates…"
                        } else {
                            if (bn) "আপডেট দেখতে নিচে ট্যাপ করুন।" else "Tap below to check for updates."
                        }),
                    )
                    Spacer(Modifier.height(8.dp))
                    AccountPrimaryButton(
                        spal,
                        when {
                            update.checking -> if (bn) "আপডেট দেখা হচ্ছে…" else "Checking for updates…"
                            update.downloading -> if (bn) "ডাউনলোড হচ্ছে…" else "Downloading…"
                            else -> if (bn) "আপডেট দেখুন" else "Check for updates"
                        },
                        enabled = !update.checking && !update.downloading,
                    ) {
                        vm.checkUpdate(manual = true)
                    }
                    if (update.downloaded) {
                        Spacer(Modifier.height(10.dp))
                        AccountPrimaryButton(spal, "Open Downloads", enabled = !update.installing) { vm.openDownloads() }
                    } else if (record != null && record.url.isNotBlank() && !update.downloading) {
                        // (Downloads flow) Already up to date: still
                        // allow downloading the latest APK again
                        // (reinstall, and to see the download flow).
                        Spacer(Modifier.height(10.dp))
                        AccountSecondaryButton(
                            spal,
                            if (bn) "সর্বশেষ APK আবার ডাউনলোড করুন" else "Download latest APK again",
                        ) { vm.downloadUpdate() }
                    }
                    if (update.downloading) {
                        Spacer(Modifier.height(12.dp))
                        if (update.downloadPct >= 0) {
                            LinearProgressIndicator(
                                progress = { update.downloadPct / 100f },
                                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                                color = ZaynTiles.update.second,
                                trackColor = spal.muted.copy(alpha = 0.35f),
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                                color = ZaynTiles.update.second,
                                trackColor = spal.muted.copy(alpha = 0.35f),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            when {
                                update.downloadPct >= 0 && update.downloadTotalBytes > 0 ->
                                    "${update.downloadPct}% \u2022 ${AccountStrings.formatBytes(update.downloadedBytes)} / ${AccountStrings.formatBytes(update.downloadTotalBytes)}" +
                                        if (bn) " — অ্যাপ বন্ধ করবেন না।" else " — do not close the app."
                                update.downloadedBytes > 0 ->
                                    AccountStrings.formatBytes(update.downloadedBytes) +
                                        if (bn) " ডাউনলোড হয়েছে — অ্যাপ বন্ধ করবেন না।" else " downloaded — do not close the app."
                                else -> if (bn) "ডাউনলোড শুরু হচ্ছে…" else "Starting download…"
                            },
                            color = spal.muted, fontSize = 13.sp,
                        )
                    }
                }
                ErrorText(spal, update.error)
                // (v2.1.28) No trailing statusText here: the no-update
                // branch above already shows it (this block duplicated
                // it), and the update branch shows the
                // downloaded/installing status next to the buttons.
                Spacer(Modifier.height(12.dp))
                Text(
                    if (bn) {
                        "ডাউনলোডের পর আপডেট যাচাই করে Download/Zayn Play ফোল্ডারে সেভ হয়। সেখানে APK-তে ট্যাপ করলেই ইনস্টল হবে।"
                    } else {
                        "The update is verified after download and saved in Download/Zayn Play. Tap the APK there to install."
                    },
                    color = spal.muted, fontSize = 12.sp, lineHeight = 16.sp,
                    modifier = Modifier.padding(horizontal = 0.dp),
                )
            }
        }
    }
}
