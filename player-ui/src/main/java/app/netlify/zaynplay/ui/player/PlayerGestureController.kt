package app.netlify.zaynplay.ui.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import android.provider.Settings
import android.view.WindowManager
import kotlin.math.roundToInt

/**
 * (Phase 5B native Player) Gesture controller, ported from Nuvio's
 * PlayerPlatformEffects.kt (interface) + PlayerPlatformEffects.android.kt
 * (AndroidPlayerGestureController). Adaptation: Nuvio restores a *saved*
 * brightness from PlayerSettingsStorage on entry; Zayn has no such
 * setting (do NOT invent new Zayn settings), so the controller only
 * restores the brightness the window had when the player opened, on
 * dispose. Volume is AudioManager STREAM_MUSIC — the same source of
 * truth ZaynPlayer.applySystemVolume uses (ZaynPlayer.kt:898), so the
 * gesture volume and the engine volume can never disagree.
 *
 * (v2.6.5 playback) Both swipe levels run 0..2 (CloudStream
 * PlayerGestureHelper parity): brightness writes
 * screenBrightness up to 2.0 (devices that clamp at 1.0 simply
 * stay at full), volume above 1.0 keeps the system stream at max
 * and reports the extra factor through [onVolumeBoostChanged] so
 * the engine can add real gain (LoudnessEnhancer) — this module
 * never touches the player directly. Same gestures, same UI;
 * only the reachable range grew.
 */
interface PlayerGestureController {
    fun currentBrightness(): Float?
    fun setBrightness(level: Float): Float?
    fun currentVolume(): PlayerAudioLevel?
    fun setVolume(level: Float): PlayerAudioLevel?

    /** (v2.6.5 playback) Extra volume factor above 100% (1..2),
     *  wired by the runtime to the engine's volumeBoost action. */
    var onVolumeBoostChanged: ((Float) -> Unit)?

    /** (v2.6.5 playback) Drop any boost back to plain system
     *  volume (player exit); notifies the engine. */
    fun resetVolumeBoost()

    /** Restore the window brightness the player opened with. */
    fun dispose()
}

data class PlayerAudioLevel(
    val fraction: Float,
    val isMuted: Boolean,
)

/** Create the controller from a Context (the host owns its lifetime and
 *  disposes it when the ComposeView detaches). Returns null when no
 *  Activity / AudioManager is available. */
internal fun createPlayerGestureController(context: Context): PlayerGestureController? {
    val activity = context.findActivity() ?: return null
    val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
    return AndroidPlayerGestureController(activity, audioManager)
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

internal class AndroidPlayerGestureController(
    private val activity: Activity,
    private val audioManager: AudioManager,
) : PlayerGestureController {
    private val originalBrightness = activity.window.attributes.screenBrightness
    private var brightnessRestored = false
    // (v2.6.5 playback) Standing boost factor (1 = none). The
    // system stream alone cannot represent >100%, so the swipe
    // level is system fraction up to 1, then this factor.
    private var volumeBoost = 1f
    override var onVolumeBoostChanged: ((Float) -> Unit)? = null

    override fun currentBrightness(): Float {
        val windowValue = activity.window.attributes.screenBrightness
        return if (windowValue in 0f..2f) {
            windowValue.coerceIn(0f, 2f)
        } else {
            readSystemBrightness()
        }
    }

    override fun setBrightness(level: Float): Float {
        if (!level.isFinite()) return currentBrightness()
        // (v2.6.5 playback) Extra brightness to 200% like
        // CloudStream; the window override is restored on exit
        // (MainActivity) / dispose, and only ever applies to
        // this window while the player is foreground.
        val target = level.coerceIn(0f, 2f)
        brightnessRestored = false
        val attributes = activity.window.attributes
        attributes.screenBrightness = target
        activity.window.attributes = attributes
        return target
    }

    override fun currentVolume(): PlayerAudioLevel {
        val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val currentVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC).coerceIn(0, maxVolume)
        // (v2.6.5 playback) Boosted: the swipe level is the boost
        // factor (system at max underneath). Muted underneath
        // still reports muted.
        val fraction = if (volumeBoost > 1f && currentVolume > 0) {
            volumeBoost
        } else {
            currentVolume.toFloat() / maxVolume.toFloat()
        }
        return PlayerAudioLevel(
            fraction = fraction,
            isMuted = currentVolume == 0,
        )
    }

    override fun setVolume(level: Float): PlayerAudioLevel {
        if (!level.isFinite()) return currentVolume()
        val target = level.coerceIn(0f, 2f)
        val maxVolume = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val targetVolume = (target.coerceAtMost(1f) * maxVolume.toFloat())
            .roundToInt()
            .coerceIn(0, maxVolume)
        audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVolume, 0)
        val boost = target.coerceAtLeast(1f)
        if (boost != volumeBoost) {
            volumeBoost = boost
            onVolumeBoostChanged?.invoke(boost)
        }
        // Report the level actually set: the stepped system
        // fraction at/below 100%, the boost factor above it.
        val fraction = if (target > 1f) {
            target
        } else {
            targetVolume.toFloat() / maxVolume.toFloat()
        }
        return PlayerAudioLevel(
            fraction = fraction,
            isMuted = targetVolume == 0,
        )
    }

    override fun resetVolumeBoost() {
        if (volumeBoost == 1f) return
        volumeBoost = 1f
        onVolumeBoostChanged?.invoke(1f)
    }

    override fun dispose() {
        resetVolumeBoost()
        restoreBrightness()
    }

    fun restoreBrightness() {
        if (brightnessRestored) return
        brightnessRestored = true

        val attributes = activity.window.attributes
        attributes.screenBrightness = when {
            originalBrightness < 0f -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            else -> originalBrightness.coerceIn(0f, 2f)
        }
        activity.window.attributes = attributes
    }

    private fun readSystemBrightness(): Float =
        runCatching {
            Settings.System.getInt(
                activity.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS,
            ) / 255f
        }.getOrDefault(0.5f)
}
