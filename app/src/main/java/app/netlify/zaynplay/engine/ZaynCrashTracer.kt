package app.netlify.zaynplay.engine

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicBoolean

/**
 * (DIAGNOSTIC diag/crash-tracer — NOT a fix, remove before any
 * release) Captures the one thing ApplicationExitInfo cannot give:
 * WHICH exception, on which thread, at which line. The Hero Poster
 * login build exits silently ~1 s after the login appears, every
 * time, with no dialog; the crash-reporter build proved (via
 * ApplicationExitInfo) that the exit IS a Java/Kotlin uncaught
 * exception (REASON_CRASH, 2026-12-01 14:04:43 IST, pid 32414, and
 * again 14:07:38 IST, pid 6750) — but that record carries no stack
 * trace. This tracer writes the full trace to the shared Downloads
 * folder at crash time, so the user can send the file.
 *
 * Bounds, all deliberate:
 * - ONE file: `Downloads/zayn-crash-trace.txt`, max 128 KB,
 *   OVERWRITE (never append), latest crash only. NO dedup — every
 *   crash overwrites with the latest trace.
 * - Write is SYNCHRONOUS on the crashing thread, BEFORE chaining to
 *   the previous handler, and the whole write is wrapped in
 *   try/catch: a tracer failure must never mask the original crash.
 * - MediaStore write, same mechanism as the V2.1.12 backup to
 *   Downloads (and as MainActivity.writeCrashReportToDownloads):
 *   delete any older file first so the exact name is kept;
 *   pre-Android-10 fallback writes to the app Downloads dir.
 * - Sensitive data is redacted with the shared ZaynLogRedactor
 *   before anything is written.
 * - Never suppresses real crash signals: it chains to the previous
 *   handler, so the OS still handles the crash exactly as before.
 *
 * Install order matters: install() MUST be called IMMEDIATELY AFTER
 * ZaynCrashHandler.install() at each call site (SplashActivity and
 * MainActivity), so the tracer WRAPS the handler — tracer writes the
 * Downloads file, then calls `previous` (the handler's lambda),
 * which writes cacheDir/crashes/latest-crash.txt and chains to the
 * OS default.
 */
object ZaynCrashTracer {

    const val MAX_BYTES = 128 * 1024

    const val FILE_NAME = "zayn-crash-trace.txt"

    private val installed = AtomicBoolean(false)

    fun install(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        EngineLogger.log("diag", "DIAGNOSTIC crash-tracer: installed")
        // Capture the handler installed just before us (the
        // ZaynCrashHandler lambda) so we chain to it, never past it.
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                writeTrace(appContext, thread, throwable)
            } catch (_: Exception) {
                // A failing trace must never mask the crash itself.
            }
            // Chain to the previous handler (the crash handler, which
            // writes cacheDir/crashes/latest-crash.txt and chains to
            // the OS default) so the crash is still handled normally.
            try {
                previous?.uncaughtException(thread, throwable)
            } catch (_: Exception) {
            }
        }
    }

    private fun writeTrace(context: Context, thread: Thread, throwable: Throwable) {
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
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss z", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("Asia/Kolkata")
        val stamp = fmt.format(Date())
        val trace = ZaynLogRedactor.redactText(Log.getStackTraceString(throwable))
        val report = buildString {
            appendLine("Zayn Play — crash trace")
            appendLine("app=Zayn Play versionName=$versionName versionCode=$versionCode")
            appendLine("time=$stamp thread=${thread.name}")
            appendLine("exception=${throwable.javaClass.name}: ${ZaynLogRedactor.redactText(throwable.message)}")
            appendLine("---")
            append(trace)
        }
        var bytes = report.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_BYTES) {
            val note = "\n[truncated to ${MAX_BYTES / 1024} KB]"
            val cut = MAX_BYTES - note.toByteArray(Charsets.UTF_8).size
            bytes = bytes.copyOf(cut) + note.toByteArray(Charsets.UTF_8)
        }
        writeToDownloads(context, bytes)
    }

    private fun writeToDownloads(context: Context, bytes: ByteArray) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // Delete any older trace first, so the file keeps its
                // exact name (MediaStore would otherwise rename the
                // new one).
                val resolver = context.contentResolver
                resolver.query(
                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                    arrayOf(MediaStore.MediaColumns._ID),
                    MediaStore.MediaColumns.DISPLAY_NAME + "=?",
                    arrayOf(FILE_NAME),
                    null,
                )?.use { c ->
                    val idCol = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                    while (c.moveToNext()) {
                        try {
                            resolver.delete(
                                ContentUris.withAppendedId(
                                    MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                                    c.getLong(idCol),
                                ),
                                null,
                                null,
                            )
                        } catch (_: Exception) {
                        }
                    }
                }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, FILE_NAME)
                    put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/")
                }
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
                try {
                    resolver.openOutputStream(uri)?.use { it.write(bytes) }
                        ?: resolver.delete(uri, null, null)
                } catch (_: Exception) {
                    try { resolver.delete(uri, null, null) } catch (_: Exception) {}
                }
            } else {
                val dir = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
                if (dir != null) {
                    if (!dir.exists()) dir.mkdirs()
                    File(dir, FILE_NAME).writeBytes(bytes)
                }
            }
        } catch (_: Exception) {
            // Diagnostic only: a file failure must never break the
            // crash path.
        }
    }
}
