package app.netlify.zaynplay.engine

import android.content.Context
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
 */
object ZaynCrashHandler {

    const val MAX_BYTES = 64 * 1024

    private val installed = AtomicBoolean(false)

    fun install(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        // Prune stale files from our own directory only; the single
        // latest-crash.txt is the only report this handler ever keeps.
        try {
            val dir = File(appContext.cacheDir, "crashes")
            dir.listFiles()?.forEach { f ->
                if (f.name != "latest-crash.txt") {
                    try {
                        f.delete()
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (_: Exception) {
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
            val file = File(context.applicationContext.cacheDir, "crashes/latest-crash.txt")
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
            String(bytes, Charsets.UTF_8)
        } catch (_: Exception) {
            null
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
