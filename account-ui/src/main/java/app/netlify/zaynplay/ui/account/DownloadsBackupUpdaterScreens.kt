package app.netlify.zaynplay.ui.account

import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
@Composable
fun DownloadsScreen(pal: AccountPalette, vm: AccountViewModel, onBack: () -> Unit) {
    val state = vm.uiState.value
    val dl = state.downloads
    // Live progress: 2 s poll while visible (audit U-19 — no event
    // channel was verified, so none is invented).
    DisposableEffect(Unit) {
        vm.startDownloadsPolling()
        onDispose { vm.stopDownloadsPolling() }
    }
    Column(modifier = Modifier.fillMaxSize().background(pal.bg)) {
        AccountHeader(pal, "Downloads", onBack, onHome = { vm.goHome() })
        Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).accountContentWidth(vm.formFactor)) {
            AccountCard(pal) {
                Column {
                    Text("Storage", color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "Free: ${AccountStrings.formatBytes(dl.freeBytes)}  •  Used: ${AccountStrings.formatBytes(dl.usedBytes)}  •  Total: ${AccountStrings.formatBytes(dl.totalBytes)}",
                        color = pal.muted, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp),
                    )
                    if (dl.path.isNotBlank()) {
                        Text(dl.path, color = pal.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
                    }
                    Text(
                        "Downloads are stored in the app's own folder, not shared Downloads (audit §8.1).",
                        color = pal.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp),
                    )
                }
            }
            if (dl.orphans.isNotEmpty()) {
                AccountCard(pal) {
                    Column {
                        Text("${dl.orphans.size} orphan file(s) — files with no download row.", color = pal.text, fontSize = 15.sp)
                        Spacer(Modifier.height(8.dp))
                        AccountSecondaryButton(pal, "Delete orphan files") { vm.deleteOrphans() }
                    }
                }
            }
            if (dl.items.isEmpty() && !dl.loading) {
                AccountCard(pal) {
                    Text("No downloads yet.", color = pal.muted, fontSize = 15.sp)
                }
            }
            dl.items.forEach { row ->
                AccountCard(pal) {
                    Column {
                        Text(row.title.ifBlank { "Untitled" }, color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                        Text(
                            "${AccountStrings.downloadStateText(row.status, row.fileMissing)} • ${row.progressPct}% • " +
                                "${AccountStrings.formatBytes(row.downloadedBytes)} / ${if (row.totalBytes > 0) AccountStrings.formatBytes(row.totalBytes) else "—"} • ${row.providerName}",
                            color = pal.muted, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp),
                        )
                        if (row.status == "failed" && row.error.isNotBlank()) {
                            Text("Error: ${row.error}", color = pal.danger, fontSize = 13.sp)
                        }
                        Spacer(Modifier.height(10.dp))
                        Row {
                            when {
                                row.fileMissing -> {
                                    TextButton(onClick = { vm.redownload(row) }) { Text("Re-download", color = pal.accentText) }
                                }
                                row.status == "done" -> {
                                    TextButton(onClick = { vm.openDownload(row.id) }) { Text("Open", color = pal.accentText) }
                                }
                                row.status == "downloading" -> {
                                    TextButton(onClick = { vm.downloadControl(row.id, "pause") }) { Text("Pause", color = pal.accentText) }
                                    TextButton(onClick = { vm.downloadControl(row.id, "cancel") }) { Text("Cancel", color = pal.danger) }
                                }
                                row.status == "queued" -> {
                                    TextButton(onClick = { vm.downloadControl(row.id, "cancel") }) { Text("Cancel", color = pal.danger) }
                                }
                                row.status == "paused" -> {
                                    TextButton(onClick = { vm.downloadControl(row.id, "resume") }) { Text("Resume", color = pal.accentText) }
                                    TextButton(onClick = { vm.downloadControl(row.id, "cancel") }) { Text("Cancel", color = pal.danger) }
                                }
                                row.status == "failed" -> {
                                    TextButton(onClick = { vm.downloadControl(row.id, "retry") }) { Text("Retry", color = pal.accentText) }
                                    TextButton(onClick = { vm.downloadControl(row.id, "cancel") }) { Text("Cancel", color = pal.danger) }
                                }
                            }
                            TextButton(onClick = { vm.downloadControl(row.id, "delete") }) { Text("Delete", color = pal.danger) }
                        }
                    }
                }
            }
            ErrorText(pal, dl.error)
        }
        AccountDock(
            pal, "downloads",
            onHome = { vm.goHome() },
            onSettings = { vm.navigateTo(AccountDestination.SettingsHub) },
            onDownloads = {},
            onLogin = { if (state.signedIn) vm.navigateTo(AccountDestination.Profile) else vm.navigateTo(AccountDestination.Login) },
            signedIn = state.signedIn,
        )
    }
}

@Composable
fun BackupScreen(pal: AccountPalette, vm: AccountViewModel, onBack: () -> Unit) {
    val backup = vm.uiState.value.backup
    SettingsScaffold(pal, vm, "Backup", onBack) {
        AccountCard(pal) {
            Column {
                Text(
                    "Back up your settings, library, progress and downloads list to a file in Downloads. " +
                        "Your sign-in token is never exported (audit §6.1) — sign in again after a restore on a fresh install.",
                    color = pal.text, fontSize = 15.sp,
                )
                Spacer(Modifier.height(16.dp))
                AccountPrimaryButton(pal, if (backup.busy) "Backing up…" else "Back up now", enabled = !backup.busy) {
                    vm.manualBackup()
                }
                if (!backup.lastFile.isNullOrBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text("Saved: ${backup.lastFile}", color = pal.text, fontSize = 14.sp)
                    if (!backup.lastPath.isNullOrBlank()) Text(backup.lastPath!!, color = pal.muted, fontSize = 13.sp)
                    Text("${AccountStrings.formatBytes(backup.lastBytes)}", color = pal.muted, fontSize = 13.sp)
                }
                ErrorText(pal, backup.error)
                Spacer(Modifier.height(12.dp))
                Text(
                    "Automatic backup: ${vm.settingString("backupFreq", "weekly")} → ${vm.settingString("backupFolder", "/Zayn Play/Backup")}. " +
                        "Change it in Settings → Update & Backup. The latest 4 backup files are kept.",
                    color = pal.muted, fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
fun RestoreScreen(pal: AccountPalette, vm: AccountViewModel, onBack: () -> Unit) {
    val backup = vm.uiState.value.backup
    SettingsScaffold(pal, vm, "Restore", onBack) {
        AccountCard(pal) {
            Column {
                Text(
                    "Restore merges a backup file into this device (newest updatedAt wins; " +
                        "unknown keys are skipped and counted). Nothing on the device is lost. " +
                        "Note: a file restore overwrites a manual profile photo (audit U-17, preserved as-is).",
                    color = pal.text, fontSize = 15.sp,
                )
                Spacer(Modifier.height(16.dp))
                AccountPrimaryButton(pal, if (backup.busy) "Restoring…" else "Choose backup file", enabled = !backup.busy) {
                    vm.onNavigate(AccountNav.PickRestoreFile)
                }
                if (!backup.restoreResult.isNullOrBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(backup.restoreResult!!, color = pal.green, fontSize = 14.sp)
                }
                ErrorText(pal, backup.error)
            }
        }
    }
}

@Composable
fun UpdaterScreen(pal: AccountPalette, vm: AccountViewModel, onBack: () -> Unit) {
    val update = vm.uiState.value.update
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
    SettingsScaffold(pal, vm, "Updater", onBack) {
        AccountCard(pal) {
            Column {
                Text(installedVersionLine, color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Installed versionCode: ${update.installedVersionCode}",
                    color = pal.muted, fontSize = 13.sp,
                )
                Spacer(Modifier.height(12.dp))
                if (record != null && record.updateAvailable) {
                    Text(
                        "নতুন আপডেট এসেছে — v${record.version}",
                        color = pal.accentText, fontSize = 18.sp, fontWeight = FontWeight.Bold,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text("Asset: ${record.assetName}", color = pal.muted, fontSize = 13.sp)
                    if (record.size > 0) Text("Size: ${AccountStrings.formatBytes(record.size)}", color = pal.muted, fontSize = 13.sp)
                    if (record.changelog.isNotBlank()) {
                        Spacer(Modifier.height(8.dp))
                        Text(record.changelog.take(500), color = pal.text, fontSize = 13.sp)
                    }
                    Spacer(Modifier.height(16.dp))
                    AccountPrimaryButton(pal, if (update.downloading) "Downloading…" else "আপডেট বসান", enabled = !update.downloading && !update.installing) {
                        vm.downloadUpdate()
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
                        AccountSecondaryButton(pal, "আবার বসান (Reinstall)") { vm.installUpdate() }
                    }
                } else {
                    StatusText(pal, update.statusText ?: "Tap below to check for updates.")
                    Spacer(Modifier.height(8.dp))
                    AccountPrimaryButton(pal, if (update.checking) "আপডেট দেখা হচ্ছে…" else "Check for updates", enabled = !update.checking) {
                        vm.checkUpdate(manual = true)
                    }
                    if (update.downloaded) {
                        Spacer(Modifier.height(10.dp))
                        AccountSecondaryButton(pal, "Install downloaded update") { vm.installUpdate() }
                    }
                }
                ErrorText(pal, update.error)
                if (!update.statusText.isNullOrBlank() && (record == null || !record.updateAvailable)) {
                    StatusText(pal, update.statusText)
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    "Updates are verified before installing (size, SHA-256, package, versionCode and the app's own signing certificate — ZaynUpdater.verifyApk). " +
                        "The installer never fires on bad bytes.",
                    color = pal.muted, fontSize = 12.sp,
                )
            }
        }
    }
}
