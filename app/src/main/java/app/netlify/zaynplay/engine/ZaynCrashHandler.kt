package app.netlify.zaynplay.engine

import android.content.Context
import android.os.Build
import android.os.Process
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * (v1.0.28 item 8) Minimal FATAL-ONLY crash handler. Until now a real
 * fatal crash left NO in-app report at all (no SDK, no uncaught
 * handler; CloudStreamApp is not even registered in the manifest).
 *
 * Bounds, all deliberate:
 * - ONE file: `cacheDir/crashes/latest-crash.txt`, max 64 KB, OVERWRITE
 *   (never append), latest 1 only. No other file is ever written here.
 * - Stack-hash dedup: an identical fatal (same exception class + top 5
 *   frames) is not rewritten — the existing report already says it.
 * - Never silently discards a fatal: a report is replaced only by a
 *   NEWER, DIFFERENT fatal, or by an explicit user Clear-Cache /
 *   Clear-Data (which wipes cacheDir as a whole).
 * - Never uploads anything: no upload mechanism exists and none is
 *   created here. The file is on-device only.
 * - Never hides/suppresses real crash signals: the handler chains to
 *   the previous default handler, so the OS still handles the crash
 *   exactly as before (process death, system tombstone/logcat).
 * - Non-fatal provider/player errors NEVER enter this file — they stay
 *   in the in-memory EngineLogger ring + logcat, as today.
 * - Sensitive data is redacted with the shared ZaynLogRedactor before
 *   anything is written.
 *
 * Installed from MainActivity.onCreate (earliest entry point) and
 * again from MainActivity.onCreate (idempotent guard) so a cold start
 * that skips the splash still gets it.
 *
 * (v2.11.4 F21) Previous-process exit classification: the fatal
 * handler above is blind to ANR / native crash / LMK / OEM kill —
 * absence of a crash report proved nothing. Now install() also
 * (a) reads the previous process's boot marker, (b) on API 30+
 * asks ActivityManager.getHistoricalProcessExitReasons for that
 * pid and writes a bounded classification note into the same
 * crashes/ storage (previous-exit.txt, surfaced by
 * readLatestReport + one EngineLogger line; no UI change), and
 * (c) writes this process's marker and heartbeats its
 * last-alive time once a minute from a daemon thread.
 * Honest limits: below API 30, or when the OS kept no record,
 * the note says the reason is unknown (background kill,
 * force-stop, ANR and native crash stay indistinguishable);
 * a native crash yields a reason, never a stack, here; an ANR
 * trace is captured bounded when the OS offers one. A normal
 * background/LMK kill is classified as exactly that — the note
 * is diagnosis, not an accusation of crashing. First launch
 * after upgrade/cache-clear has no marker and writes no note.
 */
object ZaynCrashHandler {

    const val MAX_BYTES = 64 * 1024
    private const val CRASH_FILE = "latest-crash.txt"
    private const val MARKER_FILE = "boot-marker.txt"
    private const val EXIT_FILE = "previous-exit.txt"
    private const val MAX_EXIT_BYTES = 16 * 1024
    private const val HEARTBEAT_MS = 60_000L

    private val installed = AtomicBoolean(false)

    fun install(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        // Prune stale files from our own directory only; the single
        // latest-crash.txt is the only report this handler ever keeps.
        try {
            val dir = File(appContext.cacheDir, "crashes")
            dir.listFiles()?.forEach { f ->
                if (f.name != CRASH_FILE &&
                    f.name != MARKER_FILE &&
                    f.name != EXIT_FILE
                ) {
                    try {
                        f.delete()
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (_: Exception) {
        }
        // (v2.11.4 F21) Classify the previous process BEFORE
        // overwriting its marker with this process's.
        try {
            capturePreviousExit(appContext)
        } catch (_: Throwable) {
            // Diagnosis must never break boot.
        }
        try {
            writeBootMarker(appContext, System.currentTimeMillis())
            startHeartbeat(appContext)
        } catch (_: Throwable) {
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                writeReport(appContext, thread, throwable)
            } catch (_: Throwable) {
                // A failing report (even an Error while already
                // crashing) must never mask the crash itself.
            } finally {
                // (v2.11.2 F21) Chain in finally so the previous
                // handler always runs: the OS still handles the
                // crash normally (process death, tombstone).
                try {
                    previous?.uncaughtException(thread, throwable)
                } catch (_: Throwable) {
                }
            }
        }
    }

    /** (whole-app audit W8-W12) Read the latest crash report for the
     * in-app surface (Settings → Log / About): the file the handler
     * writes was never read by anything in this build, so the 1-second
     * exit had no in-app evidence path. Returns the report text,
     * bounded to the first [maxBytes] bytes (the header lines —
     * stackHash, app version, time, exception — plus the top of the
     * trace are the useful part; the file itself is capped at 64 KB),
     * or null when there is no report. The dispatch case is
     * `crashReport` in ZaynEngine.call (see the coordinator's patch
     * note): `{ok:true, text}` here, `{ok:false, code:
     * "no_crash_report"}` when this returns null. */
    fun readLatestReport(context: Context, maxBytes: Int = 8 * 1024): String? {
        return try {
            val dir = File(context.applicationContext.cacheDir, "crashes")
            val crash = readBoundedText(File(dir, CRASH_FILE), maxBytes)
            // (v2.11.4 F21) The previous-exit classification
            // rides in the same report surface (bounded 4 KB),
            // including when there is no fatal report at all —
            // that absence is exactly what it explains.
            val exit = readBoundedText(
                File(dir, EXIT_FILE),
                minOf(4 * 1024, maxBytes.coerceAtLeast(0)),
            )
            when {
                crash != null && exit != null ->
                    crash + "\n--- previous process exit ---\n" + exit
                crash != null -> crash
                else -> exit
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readBoundedText(file: File, maxBytes: Int): String? {
        if (!file.exists()) return null
        // (v2.11.2 F21) Bounded read: never readBytes() the
        // whole file before truncating.
        val bytes = file.inputStream().use { input ->
            val buf = ByteArray(maxBytes.coerceAtLeast(0))
            var read = 0
            while (read < buf.size) {
                val n = input.read(buf, read, buf.size - read)
                if (n < 0) break
                read += n
            }
            buf.copyOf(read)
        }
        return String(bytes, Charsets.UTF_8)
    }

    // ---- (v2.11.4 F21) boot marker / heartbeat / exit note ----

    private fun writeBootMarker(context: Context, startedAtMs: Long) {
        val dir = File(context.cacheDir, "crashes")
        if (!dir.exists()) dir.mkdirs()
        File(dir, MARKER_FILE).writeText(
            "pid=${Process.myPid()}\n" +
                "startedAt=$startedAtMs\n" +
                "lastAliveAt=${System.currentTimeMillis()}\n",
        )
    }

    private fun startHeartbeat(context: Context) {
        val startedAtMs = System.currentTimeMillis()
        Thread({
            while (true) {
                try {
                    Thread.sleep(HEARTBEAT_MS)
                    writeBootMarker(context, startedAtMs)
                } catch (_: InterruptedException) {
                    break
                } catch (_: Throwable) {
                    // A failed heartbeat write only widens the
                    // last-alive window; keep beating.
                }
            }
        }, "zayn-boot-heartbeat").apply {
            isDaemon = true
            start()
        }
    }

    private fun capturePreviousExit(context: Context) {
        val dir = File(context.cacheDir, "crashes")
        val marker = File(dir, MARKER_FILE)
        if (!marker.exists()) return
        val fields = try {
            readBoundedText(marker, 1024)
                ?.lines()
                ?.mapNotNull { line ->
                    val i = line.indexOf('=')
                    if (i <= 0) null
                    else line.substring(0, i) to line.substring(i + 1)
                }?.toMap()
        } catch (_: Exception) {
            null
        } ?: return
        val prevPid = fields["pid"]?.toIntOrNull() ?: return
        if (prevPid == Process.myPid()) return
        val startedAt = fields["startedAt"]?.toLongOrNull() ?: 0L
        val lastAliveAt = fields["lastAliveAt"]?.toLongOrNull() ?: 0L
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        val note = buildString {
            appendLine("previousExitPid=$prevPid")
            appendLine(
                "previousProcess startedAt=" +
                    (if (startedAt > 0) stamp.format(Date(startedAt)) else "?") +
                    " lastAliveAt=" +
                    (if (lastAliveAt > 0) stamp.format(Date(lastAliveAt)) else "?"),
            )
            if (Build.VERSION.SDK_INT >= 30) {
                append(describeExitInfo(context, prevPid, startedAt))
            } else {
                appendLine(
                    "classification=unknown (API < 30: no " +
                        "ApplicationExitInfo; background kill, " +
                        "force-stop, ANR and native crash are " +
                        "indistinguishable here)",
                )
            }
        }
        val bytes = ZaynLogRedactor.redactText(note)
            .toByteArray(Charsets.UTF_8)
        if (!dir.exists()) dir.mkdirs()
        File(dir, EXIT_FILE).writeBytes(
            if (bytes.size > MAX_EXIT_BYTES) {
                bytes.copyOf(MAX_EXIT_BYTES)
            } else {
                bytes
            },
        )
        EngineLogger.log(
            "exit",
            "previous process pid=$prevPid " +
                note.lineSequence()
                    .firstOrNull { it.startsWith("classification=") }
                    ?.take(160),
        )
    }

    @androidx.annotation.RequiresApi(30)
    private fun describeExitInfo(
        context: Context,
        prevPid: Int,
        startedAtMs: Long,
    ): String {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE)
            as? android.app.ActivityManager
            ?: return "classification=unknown (no ActivityManager)\n"
        val info = try {
            am.getHistoricalProcessExitReasons(
                context.packageName, prevPid, 1,
            ).firstOrNull()
                // Pid records rotate out; fall back to the
                // newest record at/after the marker start.
                ?: am.getHistoricalProcessExitReasons(
                    context.packageName, 0, 5,
                ).firstOrNull { it.timestamp >= startedAtMs }
        } catch (_: Exception) {
            null
        } ?: return "classification=unknown (OS kept no " +
            "exit record for the previous process)\n"
        val reasonName = when (info.reason) {
            0 -> "UNKNOWN"
            1 -> "EXIT_SELF"
            2 -> "SIGNALED"
            3 -> "LOW_MEMORY"
            4 -> "CRASH"
            5 -> "CRASH_NATIVE"
            6 -> "ANR"
            7 -> "INITIALIZATION_FAILURE"
            8 -> "PERMISSION_CHANGE"
            9 -> "EXCESSIVE_RESOURCE_USAGE"
            10 -> "USER_REQUESTED"
            11 -> "USER_STOPPED"
            12 -> "DEPENDENCY_DIED"
            13 -> "OTHER"
            else -> "REASON_${info.reason}"
        }
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
        return buildString {
            appendLine(
                "classification=$reasonName reason=${info.reason} " +
                    "status=${info.status} " +
                    "importance=${info.importance}",
            )
            appendLine(
                "exitAt=${stamp.format(Date(info.timestamp))} " +
                    "pssKb=${info.pss} rssKb=${info.rss} " +
                    "process=${info.processName}",
            )
            info.description?.takeIf { it.isNotBlank() }?.let {
                appendLine("description=${it.take(500)}")
            }
            when (info.reason) {
                5 -> appendLine(
                    "note=native crash: reason only, no stack " +
                        "is available to the app",
                )
                6 -> {
                    // ANR trace when the OS offers one, bounded.
                    val trace = try {
                        info.traceInputStream?.use { input ->
                            val buf = ByteArray(8 * 1024)
                            var read = 0
                            while (read < buf.size) {
                                val n = input.read(
                                    buf, read, buf.size - read,
                                )
                                if (n < 0) break
                                read += n
                            }
                            String(buf, 0, read, Charsets.UTF_8)
                        }
                    } catch (_: Exception) {
                        null
                    }
                    if (!trace.isNullOrBlank()) {
                        appendLine("--- ANR trace (first 8 KB) ---")
                        append(trace)
                    } else {
                        appendLine(
                            "note=ANR: OS offered no trace",
                        )
                    }
                }
                3, 10, 11, 1 -> appendLine(
                    "note=ordinary process end (not a crash)",
                )
            }
        }
    }

    private fun stackHash(throwable: Throwable): String {
        val frames = throwable.stackTrace.take(5)
            .joinToString("\n") { "${it.className}.${it.methodName}:${it.lineNumber}" }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("${throwable.javaClass.name}\n$frames".toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    private fun writeReport(context: Context, thread: Thread, throwable: Throwable) {
        val dir = File(context.cacheDir, "crashes")
        if (!dir.exists()) dir.mkdirs()
        val file = File(dir, "latest-crash.txt")
        val hash = stackHash(throwable)
        val existing = try {
            // Only the stackHash header line is needed.
            if (file.exists()) {
                file.bufferedReader().use { it.readLine() }
            } else null
        } catch (_: Throwable) {
            null
        }
        // Identical fatal already recorded — do not rewrite it.
        if (existing != null && existing.trim() == "stackHash=$hash") return
        @Suppress("DEPRECATION")
        val versionCode = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionCode.toLong()
        } catch (_: Exception) {
            -1L
        }
        val versionName = try {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
        } catch (_: Exception) {
            "?"
        }
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val trace = ZaynLogRedactor.redactText(android.util.Log.getStackTraceString(throwable))
        val report = buildString {
            appendLine("stackHash=$hash")
            appendLine("app=Zayn Play versionName=$versionName versionCode=$versionCode")
            appendLine("time=$stamp thread=${thread.name}")
            appendLine("exception=${throwable.javaClass.name}: ${ZaynLogRedactor.redactText(throwable.message)}")
            appendLine("---")
            append(trace)
        }
        val bytes = report.toByteArray(Charsets.UTF_8)
        file.writeBytes(if (bytes.size > MAX_BYTES) bytes.copyOf(MAX_BYTES) else bytes)
    }
}
