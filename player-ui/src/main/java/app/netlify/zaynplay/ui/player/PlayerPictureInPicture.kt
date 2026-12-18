package app.netlify.zaynplay.ui.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.drawable.Icon
import android.os.Build
import android.util.Rational
import androidx.core.content.ContextCompat
import app.netlify.zaynplay.playerui.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * (Phase 5B native Player) System picture-in-picture, ported from
 * Nuvio's PlayerPictureInPictureManager (PlayerPlatformEffects.android.kt).
 * This is Nuvio's SYSTEM PiP (a floating OS window) — different from
 * Zayn's in-page PiP, which stays fallback-only.
 *
 * Nuvio's behaviour, verbatim:
 * - PiP params: aspect ratio clamped to 2.39, auto-enter enabled on
 *   API 31+, play/pause RemoteAction (drawables ic_player_play /
 *   ic_player_pause in this module).
 * - onUserLeaveHint enters PiP on API 26–30 only (API 31+ auto-enters
 *   via setAutoEnterEnabled).
 * - After LEAVING PiP without returning to the app, playback pauses
 *   250 ms later (Nuvio's exit check).
 * Zayn's MainActivity owns onUserLeaveHint / onPictureInPictureModeChanged
 * and delegates to this manager; the ViewModel's isInPip is pushed from
 * the activity callback.
 *
 * Public because MainActivity (in :app) owns the manager; everything
 * else in this module stays internal.
 */
class ZaynPictureInPictureManager(
    private val activity: Activity,
    private val scope: CoroutineScope,
    private val onTogglePlayback: () -> Unit,
    private val onPausePlayback: () -> Unit,
) {
    private var receiver: BroadcastReceiver? = null
    private var isInPip = false
    private var leavingPip = false

    fun register() {
        if (receiver != null) return
        PipRemoteActionReceiver.onTogglePlayback = onTogglePlayback
        val receiver = PipRemoteActionReceiver()
        // (stability audit) Only remember the receiver once it is
        // actually registered: if registerReceiver throws, the old
        // order left a non-null receiver that unregister() then
        // threw IllegalArgumentException on during onDestroy.
        try {
            ContextCompat.registerReceiver(
                activity,
                receiver,
                IntentFilter(PipRemoteActionReceiver.ACTION_TOGGLE_PLAYBACK),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            this.receiver = receiver
        } catch (e: Exception) {
            PipRemoteActionReceiver.onTogglePlayback = null
        }
    }

    fun unregister() {
        try {
            receiver?.let { activity.unregisterReceiver(it) }
        } catch (e: Exception) {
            // Already unregistered (system teardown race) — onDestroy
            // must never crash on PiP bookkeeping.
        }
        receiver = null
        PipRemoteActionReceiver.onTogglePlayback = null
    }

    /** Call from Activity.onUserLeaveHint. */
    fun onUserLeaveHint(isPlaying: Boolean, videoWidth: Int, videoHeight: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        // (v2.5.1) Enter manually on every API level: the old
        // API 31+ early-return assumed setAutoEnterEnabled had
        // been armed, but nothing ever called
        // setPictureInPictureParams before leaving, so PiP never
        // entered on Android 12+. Manual entry from
        // onUserLeaveHint works there too.
        if (isPlaying) enterPictureInPicture(videoWidth, videoHeight, isPlaying)
    }

    /** Call from Activity.onPictureInPictureModeChanged. Returns true when
     *  the app is now in PiP. */
    fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean): Boolean {
        val wasInPip = isInPip
        isInPip = isInPictureInPictureMode
        if (wasInPip && !isInPictureInPictureMode) {
            // Left PiP without returning to the app: pause 250 ms later.
            leavingPip = true
            scope.launch {
                delay(250)
                if (leavingPip) onPausePlayback()
                leavingPip = false
            }
        } else if (isInPictureInPictureMode) {
            leavingPip = false
        }
        return isInPictureInPictureMode
    }

    fun enterPictureInPicture(videoWidth: Int, videoHeight: Int, isPlaying: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val aspectRatio = if (videoWidth > 0 && videoHeight > 0) {
            // Clamp BOTH ends to [1/2.39, 2.39]: the OS rejects a
            // ratio outside that range with IllegalArgumentException
            // from setAspectRatio — the wide end was clamped (Nuvio
            // verbatim) but a portrait/tall video (e.g. 720x1280,
            // ratio 0.56 is fine; 480x1280 = 0.375 is not) crashed
            // onUserLeaveHint.
            val ratio = videoWidth.toFloat() / videoHeight
            when {
                ratio > 2.39f -> Rational(239, 100)
                ratio < 1f / 2.39f -> Rational(100, 239)
                else -> Rational(videoWidth, videoHeight)
            }
        } else {
            Rational(16, 9)
        }
        val paramsBuilder = PictureInPictureParams.Builder()
            .setAspectRatio(aspectRatio)
            .setActions(
                listOf(
                    RemoteAction(
                        Icon.createWithResource(activity, R.drawable.ic_player_pause),
                        "Pause",
                        "",
                        PipRemoteActionReceiver.pendingIntent(activity, PipRemoteActionReceiver.ACTION_TOGGLE_PLAYBACK),
                    ),
                ),
            )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            paramsBuilder.setAutoEnterEnabled(true)
        }
        // (stability audit) PiP entry can throw IllegalStateException
        // when the activity is finishing / PiP is disallowed by the
        // device policy — leaving the app must never crash it.
        try {
            activity.enterPictureInPictureMode(paramsBuilder.build())
        } catch (e: Exception) {
        }
    }

    fun updateActions(isPlaying: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (!isInPip) return
        val iconRes = if (isPlaying) R.drawable.ic_player_pause else R.drawable.ic_player_play
        val title = if (isPlaying) "Pause" else "Play"
        activity.setPictureInPictureParams(
            PictureInPictureParams.Builder()
                .setActions(
                    listOf(
                        RemoteAction(
                            Icon.createWithResource(activity, iconRes),
                            title,
                            "",
                            PipRemoteActionReceiver.pendingIntent(activity, PipRemoteActionReceiver.ACTION_TOGGLE_PLAYBACK),
                        ),
                    ),
                )
                .build(),
        )
    }
}

/** Broadcast receiver for the PiP play/pause RemoteAction. The
 *  PendingIntent targets this class explicitly, so the system
 *  instantiates it to deliver the broadcast; the manager sets
 *  [onTogglePlayback] while it is registered. Public because the
 *  PendingIntent targets it by class. */
class PipRemoteActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action == ACTION_TOGGLE_PLAYBACK) {
            onTogglePlayback?.invoke()
        }
    }

    companion object {
        const val ACTION_TOGGLE_PLAYBACK = "app.netlify.zaynplay.PIP_TOGGLE_PLAYBACK"

        /** Set by ZaynPictureInPictureManager.register(), cleared on unregister. */
        var onTogglePlayback: (() -> Unit)? = null

        fun pendingIntent(context: Context, action: String): android.app.PendingIntent {
            val intent = Intent(context, PipRemoteActionReceiver::class.java).setAction(action)
            return android.app.PendingIntent.getBroadcast(
                context,
                0,
                intent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}
