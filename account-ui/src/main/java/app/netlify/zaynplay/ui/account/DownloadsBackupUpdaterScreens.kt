package app.netlify.zaynplay.ui.account

import android.content.pm.PackageManager
import android.os.Build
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.netlify.zaynplay.ui.home.PosterImage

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

/** (v2.1.23) Provider tile colours — same rule as BrowseComponents'
 * providerTileColor (twin copy: :account-ui cannot depend on :browse-ui).
 * The four preview providers keep their exact preview colours; any other
 * provider gets a deterministic colour from the same palette. */
private val DOWNLOAD_PROVIDER_TILE_COLORS = listOf(
    Color(0xFFE8261C), // red — Castle TV
    Color(0xFF2563EB), // blue — CNC Verse
    Color(0xFFF97316), // orange — HDhub4u
    Color(0xFF16A34A), // green — VegaMovies
    Color(0xFF9333EA), // purple
    Color(0xFFDB2777), // pink
    Color(0xFF0891B2), // teal
    Color(0xFFD97706), // amber
)

private fun downloadProviderTileColor(name: String): Color {
    when (name.trim().lowercase()) {
        "castle tv" -> return Color(0xFFE8261C)
        "cnc verse" -> return Color(0xFF2563EB)
        "hdhub4u" -> return Color(0xFFF97316)
        "vegamovies" -> return Color(0xFF16A34A)
    }
    return DOWNLOAD_PROVIDER_TILE_COLORS[(name.hashCode() and 0x7fffffff) % DOWNLOAD_PROVIDER_TILE_COLORS.size]
}

/** (v2.1.23) Provider row under a download row's poster: 24dp rounded
 * tile with the provider's first letter in white bold + the provider
 * name in muted 13sp. Sits below the poster+text row, left-aligned
 * with the poster; the existing row layout above it is untouched. */
@Composable
private fun DownloadProviderRow(name: String, muted: Color) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(downloadProviderTileColor(name)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = name.first().uppercaseChar().toString(),
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.ExtraBold,
            )
        }
        Spacer(modifier = Modifier.width(6.dp))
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
    val tokens = if (dark) smokyDarkTokens() else null
    val spal = if (dark) smokyAccountPalette(tokens!!) else pal
    val state = vm.uiState.value
    val dl = state.downloads
    // Live progress: 2 s poll while visible (audit U-19 — no event
    // channel was verified, so none is invented).
    DisposableEffect(Unit) {
        vm.startDownloadsPolling()
        onDispose { vm.stopDownloadsPolling() }
    }
    Box(modifier = Modifier.fillMaxSize()) {
        if (dark) SmokyMeshBackground(tokens!!)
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
                    .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
            ) {
                Text(
                    "Downloads",
                    color = spal.text, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(start = 2.dp, top = 6.dp),
                )
                Text(
                    "Watch offline, anytime",
                    color = spal.muted, fontSize = 13.sp,
                    modifier = Modifier.padding(start = 2.dp, top = 2.dp, bottom = 14.dp),
                )
                AccountCard(spal) {
                    Column {
                        Text("Storage", color = spal.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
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
                                .background(if (dark) Color.White.copy(alpha = 0.12f) else spal.border),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .fillMaxWidth(usedFrac)
                                    .clip(RoundedCornerShape(99.dp))
                                    .background(
                                        Brush.horizontalGradient(
                                            listOf(
                                                if (dark) tokens!!.redOrange1 else Color(0xFFFF2D20),
                                                if (dark) tokens!!.redOrange2 else Color(0xFFFF7A18),
                                            ),
                                        ),
                                    ),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text("Used: ${AccountStrings.formatBytes(dl.usedBytes)}", color = spal.muted, fontSize = 12.5.sp)
                            Text("Free: ${AccountStrings.formatBytes(dl.freeBytes)}", color = spal.muted, fontSize = 12.5.sp)
                            Text("Total: ${AccountStrings.formatBytes(dl.totalBytes)}", color = spal.muted, fontSize = 12.5.sp)
                        }
                        if (dl.path.isNotBlank()) {
                            Text(dl.path, color = spal.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
                        }
                        Text(
                            "Downloads are stored in the app's own folder, not shared Downloads (audit §8.1).",
                            color = spal.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                }
                if (dl.orphans.isNotEmpty()) {
                    AccountCard(spal) {
                        Column {
                            Text("${dl.orphans.size} orphan file(s) — files with no download row.", color = spal.text, fontSize = 15.sp)
                            Spacer(Modifier.height(8.dp))
                            AccountSecondaryButton(spal, "Delete orphan files") { vm.deleteOrphans() }
                        }
                    }
                }
                if (dl.items.isEmpty() && !dl.loading) {
                    AccountCard(spal) {
                        Text("No downloads yet.", color = spal.muted, fontSize = 15.sp)
                    }
                }
                dl.items.forEach { row ->
                    Box(
                        modifier = Modifier.fillMaxWidth()
                            .padding(vertical = 5.dp)
                            .background(spal.card, RoundedCornerShape(16.dp))
                            .border(1.dp, spal.border, RoundedCornerShape(16.dp))
                            .padding(12.dp),
                    ) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                PosterImage(
                                    url = row.poster,
                                    contentDescription = row.title.ifBlank { "Poster" },
                                    modifier = Modifier.size(width = 56.dp, height = 84.dp)
                                        .clip(RoundedCornerShape(10.dp)),
                                )
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(row.title.ifBlank { "Untitled" }, color = spal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                                    Text(
                                        "${AccountStrings.downloadStateText(row.status, row.fileMissing)} • ${row.progressPct}% • " +
                                            "${AccountStrings.formatBytes(row.downloadedBytes)} / ${if (row.totalBytes > 0) AccountStrings.formatBytes(row.totalBytes) else "—"} • ${row.providerName}",
                                        color = spal.muted, fontSize = 12.5.sp, modifier = Modifier.padding(top = 2.dp),
                                    )
                                    if (row.status == "failed" && row.error.isNotBlank()) {
                                        Text("Error: ${row.error}", color = spal.danger, fontSize = 13.sp)
                                    }
                                }
                                if (row.status == "done" && !row.fileMissing) {
                                    val green = if (dark) tokens!!.green else spal.green
                                    Text(
                                        "✓ Downloaded",
                                        color = green, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                                        modifier = Modifier
                                            .border(1.dp, green, RoundedCornerShape(99.dp))
                                            .padding(horizontal = 8.dp, vertical = 3.dp),
                                    )
                                }
                            }
                            if (row.providerName.isNotBlank()) {
                                DownloadProviderRow(row.providerName, spal.muted)
                            }
                            Row {
                                when {
                                    row.fileMissing -> {
                                        TextButton(onClick = { vm.redownload(row) }) { Text("Re-download", color = spal.accentText) }
                                    }
                                    row.status == "done" -> {
                                        TextButton(onClick = { vm.openDownload(row.id) }) { Text("Open", color = spal.accentText) }
                                    }
                                    row.status == "downloading" -> {
                                        TextButton(onClick = { vm.downloadControl(row.id, "pause") }) { Text("Pause", color = spal.accentText) }
                                        TextButton(onClick = { vm.downloadControl(row.id, "cancel") }) { Text("Cancel", color = spal.danger) }
                                    }
                                    row.status == "queued" -> {
                                        TextButton(onClick = { vm.downloadControl(row.id, "cancel") }) { Text("Cancel", color = spal.danger) }
                                    }
                                    row.status == "paused" -> {
                                        TextButton(onClick = { vm.downloadControl(row.id, "resume") }) { Text("Resume", color = spal.accentText) }
                                        TextButton(onClick = { vm.downloadControl(row.id, "cancel") }) { Text("Cancel", color = spal.danger) }
                                    }
                                    row.status == "failed" -> {
                                        TextButton(onClick = { vm.downloadControl(row.id, "retry") }) { Text("Retry", color = spal.accentText) }
                                        TextButton(onClick = { vm.downloadControl(row.id, "cancel") }) { Text("Cancel", color = spal.danger) }
                                    }
                                }
                                TextButton(onClick = { vm.downloadControl(row.id, "delete") }) { Text("Delete", color = spal.danger) }
                            }
                        }
                    }
                }
                ErrorText(spal, dl.error)
            }
            SmokyDock(
                active = "downloads",
                onHome = { vm.goHome() },
                onSearch = { vm.onNavigate(AccountNav.Go("search")) },
                onLibrary = { vm.onNavigate(AccountNav.Go("library")) },
                onDownloads = {},
                onSettings = { vm.navigateTo(AccountDestination.SettingsHub) },
                muted = spal.muted,
                glassCard = spal.card,
                line = spal.border,
                gradient1 = if (dark) tokens!!.redOrange1 else Color(0xFFFF2D20),
                gradient2 = if (dark) tokens!!.redOrange2 else Color(0xFFFF7A18),
            )
        }
    }
}

@Composable
fun BackupScreen(pal: AccountPalette, vm: AccountViewModel, onBack: () -> Unit) {
    val backup = vm.uiState.value.backup
    // (v2.1.25 full-app audit) Smoky palette + mesh + dock, like every
    // other Settings page (same derivation as DownloadsScreen): before,
    // this screen used the raw host palette — pure-black bg/card and the
    // GREEN #22B05A primary button in dark mode. Fonts unchanged
    // (15sp body / 14sp / 13sp muted match the Settings scale).
    val dark = isSmokyDark()
    val tokens = if (dark) smokyDarkTokens() else null
    val spal = if (dark) smokyAccountPalette(tokens!!) else pal
    SettingsScaffold(spal, vm, "Backup", onBack, smoky = true) {
        AccountCard(spal) {
            Column {
                Text(
                    "Back up your settings, library, progress and downloads list to a file in Downloads. " +
                        "Your sign-in token is never exported (audit §6.1) — sign in again after a restore on a fresh install.",
                    color = spal.text, fontSize = 15.sp,
                )
                Spacer(Modifier.height(16.dp))
                AccountPrimaryButton(spal, if (backup.busy) "Backing up…" else "Back up now", enabled = !backup.busy) {
                    vm.manualBackup()
                }
                if (!backup.lastFile.isNullOrBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text("Saved: ${backup.lastFile}", color = spal.text, fontSize = 14.sp)
                    if (!backup.lastPath.isNullOrBlank()) Text(backup.lastPath!!, color = spal.muted, fontSize = 13.sp)
                    Text("${AccountStrings.formatBytes(backup.lastBytes)}", color = spal.muted, fontSize = 13.sp)
                }
                ErrorText(spal, backup.error)
                Spacer(Modifier.height(12.dp))
                Text(
                    "Automatic backup: ${vm.settingString("backupFreq", "weekly")} → ${vm.settingString("backupFolder", "/Zayn Play/Backup")}. " +
                        "Change it in Settings → Backup & Restore. The latest 4 backup files are kept.",
                    color = spal.muted, fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
fun RestoreScreen(pal: AccountPalette, vm: AccountViewModel, onBack: () -> Unit) {
    val backup = vm.uiState.value.backup
    // (v2.1.25 full-app audit) Smoky palette + mesh + dock — see
    // BackupScreen: raw `pal` was pure-black bg/card + GREEN primary
    // button in dark mode. Fonts unchanged (15sp body / 14sp match
    // the Settings scale).
    val dark = isSmokyDark()
    val tokens = if (dark) smokyDarkTokens() else null
    val spal = if (dark) smokyAccountPalette(tokens!!) else pal
    SettingsScaffold(spal, vm, "Restore", onBack, smoky = true) {
        AccountCard(spal) {
            Column {
                Text(
                    "Restore merges a backup file into this device (newest updatedAt wins; " +
                        "unknown keys are skipped and counted). Nothing on the device is lost. " +
                        "Note: a file restore overwrites a manual profile photo (audit U-17, preserved as-is).",
                    color = spal.text, fontSize = 15.sp,
                )
                Spacer(Modifier.height(16.dp))
                AccountPrimaryButton(spal, if (backup.busy) "Restoring…" else "Choose backup file", enabled = !backup.busy) {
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
    val update = vm.uiState.value.update
    // (v2.1.25 full-app audit) Smoky palette + mesh + dock — see
    // BackupScreen: raw `pal` was pure-black bg/card + GREEN primary
    // button in dark mode. Fonts unchanged (16sp Bold title / 18sp
    // Bold accent headline / 13sp muted / 12sp note match the scale).
    val dark = isSmokyDark()
    val tokens = if (dark) smokyDarkTokens() else null
    val spal = if (dark) smokyAccountPalette(tokens!!) else pal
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
        } ?: if (update.installedVersionCode > 0) {
            "Zayn Play (versionCode ${update.installedVersionCode})"
        } else {
            "Zayn Play"
        }
    }
    // (v2.1.27 Fix 5) The direct Update screen: Settings → Update
    // lands here (see FIX5-REPORT.md for the one-line hub change in
    // SettingsScreens.kt) with the "Check for updates" option on it.
    SettingsScaffold(spal, vm, "Update", onBack, smoky = true) {
        AccountCard(spal) {
            Column {
                Text(installedVersionLine, color = spal.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Installed versionCode: ${update.installedVersionCode}",
                    color = spal.muted, fontSize = 13.sp,
                )
                Spacer(Modifier.height(12.dp))
                if (record != null && record.updateAvailable) {
                    Text(
                        "নতুন আপডেট এসেছে — v${record.version}",
                        color = spal.accentText, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("Asset: ${record.assetName}", color = spal.muted, fontSize = 13.sp)
                    if (record.size > 0) Text("Size: ${AccountStrings.formatBytes(record.size)}", color = spal.muted, fontSize = 13.sp)
                    // (v2.1.27 Fix 5) What's new — the FULL real release
                    // notes, machine-metadata lines stripped
                    // (cleanUpdateChangelog), never the old 500-char
                    // raw cut that showed versionCode:/SHA-256 lines.
                    val notes = cleanUpdateChangelog(record.changelog)
                    if (notes.isNotBlank()) {
                        Spacer(Modifier.height(12.dp))
                        Text(
                            if (record.version.isNotBlank()) "What's new in v${record.version}" else "What's new",
                            color = spal.text, fontSize = 14.sp, fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(notes, color = spal.text, fontSize = 13.sp)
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
                            update.installing -> "ইনস্টল হচ্ছে…"
                            update.downloading -> "Downloading…"
                            update.downloaded -> "এখন ইনস্টল করুন (Install now)"
                            else -> "আপডেট বসান"
                        },
                        enabled = !update.downloading && !update.installing,
                    ) {
                        if (update.downloaded) vm.installUpdate() else vm.downloadUpdate()
                    }
                    // (v2.1.28) Visible progress while downloading: a
                    // moving bar + plain text here, and the real
                    // percentage/MB in the system notification
                    // (ZaynUpdater.notifyDownloadProgress). Before,
                    // only the button label changed, so the owner
                    // could not tell it was downloading.
                    if (update.downloading) {
                        Spacer(Modifier.height(12.dp))
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                            color = spal.accentText,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "ডাউনলোড হচ্ছে — উপরের নোটিফিকেশনে % দেখা যাবে। অ্যাপ বন্ধ করবেন না।",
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
                        OutlinedButton(
                            onClick = {},
                            enabled = false,
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) { Text("আবার বসান (Reinstall)", fontSize = 15.sp) }
                    } else {
                        AccountSecondaryButton(spal, "আবার বসান (Reinstall)") { vm.installUpdate() }
                    }
                    // (v2.1.27 Fix 5) The "check your update" option
                    // stays on the screen even when an update is
                    // already found — a re-check must not cancel a
                    // download/install in flight (updateJob is
                    // shared), so it is disabled while busy, same
                    // pattern as Reinstall above.
                    Spacer(Modifier.height(10.dp))
                    if (update.downloading || update.installing || update.checking) {
                        OutlinedButton(
                            onClick = {},
                            enabled = false,
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(12.dp),
                        ) { Text(if (update.checking) "আপডেট দেখা হচ্ছে…" else "Check for updates", fontSize = 15.sp) }
                    } else {
                        AccountSecondaryButton(spal, "Check for updates") { vm.checkUpdate(manual = true) }
                    }
                } else {
                    // (v2.1.25 Fix 5-ext) The check auto-runs on open,
                    // so while it runs the status says so instead of
                    // "Tap below to check for updates." The button
                    // stays as a manual re-check.
                    StatusText(spal, update.statusText ?: if (update.checking) "আপডেট দেখা হচ্ছে…" else "Tap below to check for updates.")
                    Spacer(Modifier.height(8.dp))
                    AccountPrimaryButton(spal, if (update.checking) "আপডেট দেখা হচ্ছে…" else "Check for updates", enabled = !update.checking) {
                        vm.checkUpdate(manual = true)
                    }
                    if (update.downloaded) {
                        Spacer(Modifier.height(10.dp))
                        AccountSecondaryButton(spal, "Install downloaded update") { vm.installUpdate() }
                    }
                }
                ErrorText(spal, update.error)
                // (v2.1.28) No trailing statusText here: the no-update
                // branch above already shows it (this block duplicated
                // it), and the update branch shows the
                // downloaded/installing status next to the buttons.
                Spacer(Modifier.height(12.dp))
                Text(
                    "Updates are verified before installing (size, SHA-256, package, versionCode and the app's own signing certificate — ZaynUpdater.verifyApk). " +
                        "The installer never fires on bad bytes.",
                    color = spal.muted, fontSize = 12.sp,
                )
            }
        }
    }
}
