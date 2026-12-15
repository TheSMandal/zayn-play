package app.netlify.zaynplay.engine

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * (v2.1.29 E-19) Foreground service for active downloads. Without it
 * the process is cached as soon as the user leaves the app and the
 * system can kill it mid-download, leaving rows stuck "downloading".
 *
 * Type dataSync (manifest). Started when the first download becomes
 * active, stopped when none are. All starts are try/catch guarded by
 * the caller AND here — a background-start restriction must never
 * crash the download itself.
 */
class ZaynDownloadService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notif = intent?.let { notifFrom(it) } ?: fallbackNotification()
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(
                    ZaynDownloads.FGS_NOTIFICATION_ID, notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else if (Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    ZaynDownloads.FGS_NOTIFICATION_ID, notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
                )
            } else {
                startForeground(ZaynDownloads.FGS_NOTIFICATION_ID, notif)
            }
        } catch (t: Throwable) {
            EngineLogger.log("download", "fgs startForeground failed: ${t.javaClass.simpleName}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun notifFrom(intent: Intent): Notification {
        val title = intent.getStringExtra(EXTRA_TITLE) ?: "Zayn Play"
        val text = intent.getStringExtra(EXTRA_TEXT) ?: "Downloading…"
        val pct = intent.getIntExtra(EXTRA_PCT, -1)
        return ZaynDownloads.buildFgsNotification(this, title, text, pct)
    }

    private fun fallbackNotification(): Notification =
        ZaynDownloads.buildFgsNotification(this, "Zayn Play", "Downloading…", -1)

    companion object {
        const val EXTRA_TITLE = "title"
        const val EXTRA_TEXT = "text"
        const val EXTRA_PCT = "pct"

        fun start(context: Context, title: String, text: String, pct: Int) {
            try {
                val intent = Intent(context, ZaynDownloadService::class.java)
                    .putExtra(EXTRA_TITLE, title)
                    .putExtra(EXTRA_TEXT, text)
                    .putExtra(EXTRA_PCT, pct)
                if (Build.VERSION.SDK_INT >= 26) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (t: Throwable) {
                EngineLogger.log("download", "fgs start failed: ${t.javaClass.simpleName}")
            }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, ZaynDownloadService::class.java))
            } catch (t: Throwable) {
                EngineLogger.log("download", "fgs stop failed: ${t.javaClass.simpleName}")
            }
        }
    }
}
