package app.netlify.zaynplay.engine

import android.content.Context
import android.graphics.Matrix
import android.media.AudioManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.TextureView
import android.view.View
import androidx.media3.common.C
import kotlin.math.roundToInt
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer.DecoderInitializationException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.DrmSession.DrmSessionException
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.HttpMediaDrmCallback
import androidx.media3.exoplayer.drm.LocalMediaDrmCallback
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.lagradost.cloudstream3.USER_AGENT
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import dev.jdtech.mpv.MPVLib
import org.json.JSONArray
import org.json.JSONObject

/**
 * Phase C player (engine-design.md §5.5, §4.3 E13–E15).
 *
 * One headless ExoPlayer (Media3 1.4.1) owned by MainActivity. It renders
 * into a plain [TextureView] — there is no media3-ui PlayerView and no
 * native controller: every control is native Compose (Phase 5B/6) and
 * drives [control].
 * TextureView (not SurfaceView) is deliberate — see MainActivity: the
 * video must composite BELOW the Compose player controls so they stay
 * tappable, which only a TextureView does.
 * The video surface is positioned fullscreen by MainActivity when the
 * native player enters (Phase 6).
 *
 * All ExoPlayer calls run on the main thread (posted via [mainHandler]);
 * state snapshots come from volatile cached fields updated by the
 * listener + 1 s ticker, so the bridge can read them from any thread.
 * Nothing here invents numbers: duration/position come from ExoPlayer,
 * quality/audio labels come from the picked link.
 */
class ZaynPlayer(
    private val context: Context,
    private val onEvent: (type: String, data: JSONObject) -> Unit,
    // (v1.0.29) Screen-on callback: MainActivity sets/clears
    // FLAG_KEEP_SCREEN_ON on the activity window while a video is
    // playing. Default no-op so the player stays usable standalone.
    private val onPlayingChanged: (Boolean) -> Unit = {},
) {
    /** (v2.1.72 SonyLIV) DRM material carried from a provider's
     *  DrmExtractorLink, mirroring upstream CloudStream's
     *  DrmMetadata: ClearKey kid/key/kty for a local callback, or a
     *  Widevine/PlayReady licenseUrl. Never logged. */
    data class DrmInfo(
        val kid: String?,
        val key: String?,
        val uuid: java.util.UUID,
        val kty: String?,
        val licenseUrl: String?,
        val keyRequestParameters: Map<String, String> = emptyMap(),
    )

    data class PlayLink(
        val url: String,
        val source: String,
        val qualityLabel: String,
        val audio: String?,
        val referer: String,
        val headers: Map<String, String>,
        val type: ExtractorLinkType,
        val isLocalFile: Boolean = false,
        val drm: DrmInfo? = null,
        // (v2.1.87 playback audit) The provider's own video
        // interceptor (MainAPI.getVideoInterceptor), which was
        // never called anywhere: providers that sign/rewrite
        // segment requests through it could never play here.
        val videoInterceptor: okhttp3.Interceptor? = null,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    // (v1.0.14 CAUSE-1) player is read off the main thread by
    // hasActiveMedia() (bridge IO thread) — it must be volatile.
    @Volatile private var player: ExoPlayer? = null
    private var textureView: TextureView? = null
    /** (repo-fix-2 stale frame) True while the current play has not yet
     *  rendered a frame. A TextureView keeps the previous title's last
     *  frame after stop(), so the surface must stay hidden until THIS
     *  stream's first frame. Armed at stop + at play start, cleared in
     *  onRenderedFirstFrame. MainActivity consults it before showing
     *  the surface, so the hole never opens onto the old frame.
     *  Main-thread only: written in the posted play/stop blocks and
     *  the player listener, read from MainActivity's main-thread
     *  stage code. */
    var awaitingFirstFrame = false
        private set
    private var cache: SimpleCache? = null
    // (v1.0.28 E-F2) SimpleCache built once off-main: warmCache()
    // (called from playActive, on the bridge IO thread) builds it on
    // a daemon background thread; ensurePlayer only ATTACHES the
    // warmed instance. pendingCacheSizeBytes is the size it was built
    // with — a bufDisk change discards it instead of attaching a
    // wrong-sized cache. builtCacheSizeBytes is the size the live
    // player was built with (play() rebuild trigger, item 1).
    @Volatile private var pendingCache: SimpleCache? = null
    @Volatile private var pendingCacheSizeBytes: Long? = null
    // (v2.1.29 E-52) Guards every pendingCache transition
    // (warmCache on the bridge IO thread, the executor completion,
    // ensurePlayer/releaseNow on the main thread) so a size-mismatch
    // replacement or a release can never race an attach. cacheReleased
    // is set only by the terminal release() (activity destroy): a
    // warm-up that finishes after it releases its cache instead of
    // storing it, and warmCache becomes a no-op.
    private val cacheLock = Any()
    @Volatile private var cacheReleased = false
    // Bumped by releaseNow (under cacheLock): a warm-up that was
    // building across a release/clear-cache discards its cache on
    // completion instead of storing one whose directory may have
    // just been deleted under it.
    private var cacheGeneration = 0
    private val cacheBuilding = AtomicBoolean(false)
    private val cacheExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "zayn-exo-cache").apply { isDaemon = true }
    }
    private var builtCacheSizeBytes: Long? = null

    // (v1.0.14 CAUSE-1) Main-thread-cached playback state: Media3
    // throws IllegalStateException ("Player is accessed on the wrong
    // thread") when playbackState is read off the main thread, and the
    // V1.0.13 P6-C hasActiveMedia() guard read it from the bridge IO
    // thread on every seek/resume (~13× in Samim's 04:10 log). The
    // listener below (main thread) is the only writer; every off-main
    // reader uses this cache, never the player. Reset to IDLE when a
    // new player is created / the player is released.
    @Volatile private var lastPlaybackState: Int = Player.STATE_IDLE
    @Volatile private var lastPlaying = false
    @Volatile private var lastBuffering = false
    @Volatile private var lastPosMs = 0L
    @Volatile private var lastDurMs = 0L
    @Volatile private var lastBufferedMs = 0L
    @Volatile private var lastRate = 1f
    @Volatile private var lastQuality = ""
    @Volatile private var lastSource = ""
    @Volatile private var lastAudio: String? = null
    @Volatile private var lastVolume = 1f
    // (v2.1.29 seek-error) Captured in onPlayerError before the engine
    // recovery hook runs: was the user actually playing (vs paused)?
    // Same-source recovery must resume only if they were.
    @Volatile private var lastPlayWhenReady = false
    @Volatile private var lastErrorClass: PlaybackErrorClass? = null
    // (v2.1.41 seek-error regression) User seek still waiting for
    // playback to resume at its target. The old recovery budget only
    // replenished after 30 s of progress past the LAST incident, so
    // a seek early in a title (or backwards, or within 30 s) after
    // start-up retries were spent went straight to the error
    // overlay. A user seek is a new incident at a new position: the
    // engine consumes this once on the first error after the seek
    // and grants a fresh bounded recovery budget at the TARGET
    // (lastPosMs can still hold the pre-seek position, e.g. 0:12).
    @Volatile private var seekAwaitingPlaybackMs: Long = -1L
    @Volatile private var seekAwaitingSinceMs: Long = 0L
    @Volatile private var muted = false
    @Volatile private var preMuteVolume = 1f
    // (v1.0.22 C ITEM 7) Live video size (from onVideoSizeChanged) + the
    // aspect mode the page picked (default Fill, matching the page's
    // curRatioIdx default). The TextureView transform is owned here, not
    // by Media3's default: Fit preserves aspect (contain), Fill stretches
    // to the view (aspect ignored, no crop), Zoom crops to cover, 16:9/4:3
    // stretch the frame to the view (which the page already sized to that
    // aspect), so the ratio change really changes the frame.
    // (v1.0.25 D) Fill is a stretch; Zoom owns the cover scale Fill used
    // to compute. lastVideoW/H are reset on every play() so no transform
    // ever computes against the previous video's size.
    @Volatile private var lastVideoW = 0
    @Volatile private var lastVideoH = 0
    @Volatile private var aspectMode = "fill"
    // (v2.1.53 pinch zoom) Owner report: pinch zoom did nothing —
    // proven: no transform gesture existed anywhere in the player,
    // so a two-finger pinch fell into the single-finger drag. The
    // pinch factor multiplies the aspect frame scale; 1 = the plain
    // aspect mode. Reset by the resize button (setAspectRatio) and
    // by every new play (lastVideoW/H reset site).
    @Volatile private var userZoom = 1f

    private var currentLink: PlayLink? = null
    // (stability audit) Play generation, main-thread only: bumped by
    // every play() post and by stopPlayback() (release/rebuild is
    // already covered by the player-identity check in
    // prepareAndPlay). The bounded
    // surface-wait (waitForSurfaceThenPrepare) and a posted
    // recoverCurrent() carry the generation they were armed under and
    // abandon when it moved — before, exiting during the 1.5 s surface
    // wait still ended in prepare()+play() on the stopped player
    // (audio resurrecting after the user left), and a recovery posted
    // just before a server switch could re-prepare/seek the NEW media.
    @Volatile private var playGeneration = 0
    private var currentSubtitleText: String? = null
    private var currentSubtitleLang: String? = null
    private var currentSubtitleUrl: String? = null
    // (v1.0.22 B) Last KNOWN audio/subtitle inventory, cached from onTracksChanged (main thread) so the bridge thread can read it without touching the player. Null = no tracks reported for the current item yet.
    @Volatile private var lastTracksJson: JSONObject? = null
    private var tickerRunning = false

    // (v2.1.38 playback-error audit) Stall watchdog: Media3 has no
    // stall error code (STALLED was reserved, never returned), so a
    // server that accepts the connection then never delivers segments
    // left the user on an endless spinner with no recovery at all.
    // The watchdog samples every 2 s while a link is loaded; if the
    // player is BUFFERING with playWhenReady and neither position nor
    // buffered position has advanced for the threshold (30 s before
    // the first frame, 20 s after), it routes a synthetic timeout
    // through the SAME engine recovery hook as a real error:
    // same-source recovery first, then next server / fresh links.
    private var stallWatchdogRunning = false
    private var stallLastProgressAtMs = 0L
    private var stallLastPosMs = -1L
    private var stallLastBufferedMs = -1L
    // (v2.1.84 codec audit) READY-state frozen-position tracking:
    // a decoder that claims a format (HEVC Main10 / AV1 / E-AC-3
    // JOC on marginal hardware, passthrough sink that never
    // advances the audio clock) can leave the player STATE_READY
    // + playWhenReady with the position never moving — "plays
    // but doesn't advance" — which the BUFFERING-only watchdog
    // never saw. Buffered-ahead data with a frozen position for
    // 12 s is that shape; pause/suppression/ended reset it.
    private var readyFrozenSinceMs = 0L
    private var readyFrozenPosMs = -1L
    private val stallWatchdog = object : Runnable {
        override fun run() {
            if (!stallWatchdogRunning) return
            checkStall()
            if (stallWatchdogRunning) mainHandler.postDelayed(this, 2_000)
        }
    }

    private fun armStallWatchdog() {
        stallLastProgressAtMs = android.os.SystemClock.elapsedRealtime()
        stallLastPosMs = -1L
        stallLastBufferedMs = -1L
        readyFrozenSinceMs = 0L
        readyFrozenPosMs = -1L
        if (stallWatchdogRunning) return
        stallWatchdogRunning = true
        mainHandler.postDelayed(stallWatchdog, 2_000)
    }

    private fun disarmStallWatchdog() {
        stallWatchdogRunning = false
        mainHandler.removeCallbacks(stallWatchdog)
    }

    private fun checkStall() {
        // (v2.1.87) libmpv has its own stall check on this watchdog.
        if (mpvActive) {
            checkMpvStall()
            return
        }
        val p = player ?: return
        if (currentLink == null || p.playerError != null) return
        // (v2.1.84) READY + playWhenReady + frozen position: the
        // decoder/clock shape above. Only when data is buffered
        // ahead (or the first frame never arrived) and playback
        // is not suppressed (audio focus) or at the end.
        if (p.playbackState == Player.STATE_READY && p.playWhenReady &&
            p.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
        ) {
            val pos = p.currentPosition.coerceAtLeast(0)
            val buffered = p.bufferedPosition.coerceAtLeast(0)
            val dur = p.duration
            if (dur > 0 && pos >= dur - 1_000) {
                readyFrozenSinceMs = 0L
                readyFrozenPosMs = pos
                return
            }
            if (readyFrozenSinceMs == 0L || pos > readyFrozenPosMs + 500 ||
                pos < readyFrozenPosMs - 500
            ) {
                readyFrozenSinceMs = android.os.SystemClock.elapsedRealtime()
                readyFrozenPosMs = pos
                return
            }
            val frozenMs = android.os.SystemClock.elapsedRealtime() - readyFrozenSinceMs
            if (frozenMs >= 8_000L && (buffered > pos + 2_000 || awaitingFirstFrame)) {
                readyFrozenSinceMs = android.os.SystemClock.elapsedRealtime()
                readyFrozenPosMs = pos
                fireStallWatchdog(p, pos, buffered, frozenMs)
            }
            return
        }
        readyFrozenSinceMs = 0L
        readyFrozenPosMs = -1L
        if (p.playbackState != Player.STATE_BUFFERING || !p.playWhenReady) {
            // Playing, paused, ended or idle: not a stall. Keep the
            // progress clock fresh so a later buffering spell is
            // measured from when it actually starts.
            stallLastProgressAtMs = android.os.SystemClock.elapsedRealtime()
            stallLastPosMs = p.currentPosition.coerceAtLeast(0)
            stallLastBufferedMs = p.bufferedPosition.coerceAtLeast(0)
            return
        }
        val pos = p.currentPosition.coerceAtLeast(0)
        val buffered = p.bufferedPosition.coerceAtLeast(0)
        if (pos > stallLastPosMs + 500 || buffered > stallLastBufferedMs + 500) {
            stallLastPosMs = maxOf(stallLastPosMs, pos)
            stallLastBufferedMs = maxOf(stallLastBufferedMs, buffered)
            stallLastProgressAtMs = android.os.SystemClock.elapsedRealtime()
            return
        }
        val thresholdMs = if (awaitingFirstFrame) 12_000L else 12_000L
        val stalledMs = android.os.SystemClock.elapsedRealtime() - stallLastProgressAtMs
        if (stalledMs < thresholdMs) return
        fireStallWatchdog(p, pos, buffered, stalledMs)
    }

    // (v2.1.84) Shared stall fire for the BUFFERING watchdog and
    // the READY frozen-position watchdog: same synthetic timeout
    // through the engine recovery hook (STALLED routes to the
    // next ranked link, never the same link again).
    private fun fireStallWatchdog(p: ExoPlayer, pos: Long, buffered: Long, stalledMs: Long) {
        // Give the recovery a full new window before any re-fire.
        stallLastProgressAtMs = android.os.SystemClock.elapsedRealtime()
        stallLastPosMs = pos
        stallLastBufferedMs = buffered
        lastPlayWhenReady = true
        lastErrorClass = PlaybackErrorClass.STALLED
        EngineLogger.log(
            "player",
            "stall watchdog fired stalledMs=$stalledMs posMs=$pos bufferedMs=$buffered uri=${redactUrlForLog(currentLink?.url)} errorClass=STALLED",
        )
        // (v2.1.87 owner order) A stall/frozen position is exactly
        // where libmpv plays what ExoPlayer cannot advance: switch
        // the same link to mpv before spending a mirror.
        if (trySwitchToMpv(PlaybackErrorClass.STALLED, pos, true)) {
            EngineLogger.log("player", "stall — switched to libmpv fallback")
            return
        }
        val synthetic = PlaybackException(
            "Playback stalled: no progress for ${stalledMs / 1000}s",
            SocketTimeoutException("stall watchdog"),
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        )
        val retrying = try {
            onPlaybackError?.invoke(synthetic) ?: false
        } catch (e: Exception) {
            false
        }
        if (retrying) {
            EngineLogger.log("player", "stall — recovery started")
            lastPlaying = false
            lastBuffering = true
            pushState()
            return
        }
        // Recovery exhausted: stop the zombie buffering behind the
        // error overlay and surface the real reason with Retry.
        try { p.pause() } catch (e: Exception) {}
        disarmStallWatchdog()
        lastPlaying = false
        onEvent(
            "playerError",
            JSONObject()
                .put("code", "playback_error")
                .put("message", "Video could not be played")
                .put("errorClass", "STALLED")
                .put("retryable", true),
        )
        pushState()
    }

    // (v1.0.12 §3) Surface-lifecycle state machine (prompt §3): the 9 states
    // with one log line per transition (transitionTo). Texture identity
    // (identityHashCode) + player.surfaceSize are tracked; the Surface
    // object itself is Media3-internal and unobservable from app code
    // (audit §A Q2), so it is never tracked. Registration
    // (setVideoTextureView) precedes texture availability: SURFACE_ATTACHED
    // may transition to SURFACE_AVAILABLE when the texture appears.
    enum class SurfaceLifecycle {
        WAITING_FOR_SURFACE, SURFACE_AVAILABLE, PLAYER_INITIALIZED,
        SURFACE_ATTACHED, PREPARED, PLAYING, SURFACE_DESTROYED,
        RECOVERING, RELEASED
    }
    private var surfaceState = SurfaceLifecycle.WAITING_FOR_SURFACE
    // (v1.0.12 §8) Diagnostics session id (set by ZaynEngine per play) +
    // activity state (set by MainActivity onResume/onPause).
    var diagSessionId: Int = 0
    var activityState: String = "unknown"
    private var surfaceDetachedForSwitch = false
    private var surfaceAvailableEmitted = false
    private var diagVisibleLogged = false
    private var surfaceRecoveriesThisPlay = 0
    // (v1.0.12 §10) Volume/seek coalescing for control(): only the latest
    // pending value is applied, by at most one posted runnable.
    private var pendingVolume: Float? = null
    private var pendingSeekSec: Double? = null
    // (v2.1.54) User seek made while resolving/recovering: kept
    // apart from the coalescing pendingSeekSec, which play()
    // clears — this one survives until prepareAndPlay consumes it.
    @Volatile private var queuedSeekSec: Double? = null
    @Volatile private var queuedSeekAtMs: Long = 0L
    fun queueSeekSec(sec: Double) {
        queuedSeekSec = sec
        queuedSeekAtMs = System.currentTimeMillis()
    }

    /** (v2.1.64 seek-restart) Apply a queued user seek once the
     *  timeline is actually seekable. Issuing seekTo() on a
     *  non-seekable window (live/event HLS, progressive file whose
     *  seek map is not built yet) does not seek at all in Media3 —
     *  it lands on the window's default position, i.e. 0, so the
     *  video restarted from the beginning. Queue instead, bounded
     *  to 30 s so a never-seekable live stream cannot jump later
     *  out of nowhere. Main thread only (listener/control posts). */
    private fun applyQueuedSeekIfSeekable() {
        val sec = queuedSeekSec ?: return
        val p = player ?: return
        if (currentLink == null) return
        if (System.currentTimeMillis() - queuedSeekAtMs > 30_000) {
            queuedSeekSec = null
            EngineLogger.log("player", "queued seek dropped — timeline never became seekable")
            return
        }
        if (!p.isCurrentMediaItemSeekable) return
        if (lastPlaybackState == Player.STATE_IDLE || lastPlaybackState == Player.STATE_ENDED) return
        queuedSeekSec = null
        val target = (sec * 1000).toLong().coerceAtLeast(0)
        val dur = p.duration
        val clamped = if (dur > 0) target.coerceAtMost(dur) else target
        seekAwaitingPlaybackMs = clamped
        seekAwaitingSinceMs = System.currentTimeMillis()
        lastPosMs = clamped
        EngineLogger.log("player", "queued seek applied targetMs=$clamped")
        p.seekTo(clamped)
    }
    private var controlCoalescePosted = false
    private var lastPushStateMs: Long = 0L

    private fun transitionTo(next: SurfaceLifecycle, reason: String) {
        val prev = surfaceState
        if (prev == next) return
        // (v1.0.14 G9) Enforce the only legal transitions that matter:
        // never leave RELEASED except via a new play (ensurePlayer ->
        // PLAYER_INITIALIZED); never enter SURFACE_ATTACHED with no
        // player (release-then-reattach race used to do exactly that).
        // Illegal transitions are logged and ignored, never applied.
        if (prev == SurfaceLifecycle.RELEASED && next != SurfaceLifecycle.PLAYER_INITIALIZED) {
            EngineLogger.log("player", "surface illegal transition $prev -> $next ($reason) — ignored")
            return
        }
        if (next == SurfaceLifecycle.SURFACE_ATTACHED && player == null) {
            EngineLogger.log("player", "surface illegal transition $prev -> $next ($reason) — ignored (no player)")
            return
        }
        surfaceState = next
        EngineLogger.log(
            "player",
            "surface $prev -> $next $reason " +
                "texId=${System.identityHashCode(textureView?.surfaceTexture)} " +
                "surfaceSize=${surfaceSizeText()}",
        )
    }

    // (v1.0.12 §8) Twelve-event first-frame diagnostics. Every event carries
    // timestamp + session id + engine + texture id + surface size + video
    // size + player state + activity state. An event that cannot be truly
    // verified is logged UNVERIFIED, never as verified (prompt §8) — in
    // particular L10/L12 (displayed video) can only be proven by an
    // on-device sighting.
    private fun diag(code: String, name: String, note: String = "") {
        val p = player
        val vf = if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) p?.videoFormat else null
        // (v1.0.14 CAUSE-1) State from the main-thread cache, never from
        // p.isPlaying/p.playbackState — diag must stay callable from any
        // thread without tripping Media3's wrong-thread check.
        val state = when {
            p == null -> "no-player"
            lastPlaying -> "playing"
            else -> "state=$lastPlaybackState"
        }
        EngineLogger.log(
            "player",
            "diag $code $name session=$diagSessionId engine=${if (mpvActive) "mpv" else "exo"} " +
                "ts=${System.currentTimeMillis()} " +
                "texId=${System.identityHashCode(textureView?.surfaceTexture)} " +
                "surfaceSize=${surfaceSizeText()} " +
                "videoSize=${vf?.width ?: 0}x${vf?.height ?: 0} " +
                "state=$state activity=$activityState" +
                if (note.isNotEmpty()) " $note" else "",
        )
    }

    // (v1.0.13 P2-B) Redact signed-token query values before logging a URL:
    // `in=<redacted>` — never log a live token (INVESTIGATION-4 §3.5).
    // (v1.0.28 item 9) Delegates to the ONE shared redactor
    // (ZaynLogRedactor) — see ZaynEngine for the note.
    private fun redactUrlForLog(url: String?): String = ZaynLogRedactor.redactUrl(url)

    /** (v1.0.13 P2-B) Cause chain of a playback error, token-redacted, at most 5 deep. */
    private fun causeChainForLog(error: Throwable): String {
        val parts = mutableListOf<String>()
        var c = error.cause
        var depth = 0
        while (c != null && depth < 5) {
            parts += "${c.javaClass.simpleName}: ${redactUrlForLog(c.message)}"
            c = c.cause
            depth++
        }
        return if (parts.isEmpty()) "none" else parts.joinToString(" <- ")
    }

    /** (v1.0.13 P2-B) Age in ms of a ::(<epoch-seconds>):: token segment in
     * a URL, or null when the URL carries no such token. Never logs the token. */
    private fun tokenAgeMs(url: String?): Long? {
        if (url.isNullOrBlank()) return null
        val epochSec = Regex("[?&]in=[^&]*::(\\d{9,11})::").find(url)
            ?.groupValues?.get(1)?.toLongOrNull()
            ?: Regex("::(\\d{9,11})::").find(url)
                ?.groupValues?.get(1)?.toLongOrNull()
            ?: return null
        return System.currentTimeMillis() - epochSec * 1000L
    }

    /** (v1.0.13 P2-B) "tokenAgeMs=<ms>" when the URL carries an epoch token, else "". */
    private fun tokenAgeSuffix(url: String?): String {
        val age = tokenAgeMs(url) ?: return ""
        return " tokenAgeMs=$age"
    }

    /**
     * (v1.0.13 P4-B, extended P6-A) Playback failure classes — the full
     * Part E §13 set (13 types; P4-B's five kept first, in the same order,
     * so the P4-B log lines and routing are untouched). The class is logged
     * as `errorClass=<TYPE>` in onPlayerError and in the engine retry log,
     * and routes recovery in ZaynEngine.onPlaybackError.
     * MANIFEST_MALFORMED: the parser rejected the manifest (Media3
     * PARSING_MANIFEST_MALFORMED, or an unsupported manifest feature).
     * MANIFEST_AUTH: the manifest/child fetch was refused with HTTP
     * 401/403 (token/Referer rejected). MANIFEST_HTTP: any other
     * non-200 manifest/child fetch (status from
     * HttpDataSource.InvalidResponseCodeException when available).
     * NETWORK: timeout-excluded transport failure (DNS/connect). OTHER:
     * the UNKNOWN fallback — no signal matched (see classifyPlaybackError).
     * NETWORK_TIMEOUT: the server took too long (IO_NETWORK_CONNECTION_
     * TIMEOUT code, or a SocketTimeoutException in the cause chain).
     * DECODE_ERROR: the decoder failed (DECODING_FAILED /
     * DECODER_INIT_FAILED / DECODER_QUERY_FAILED, or a
     * DecoderInitializationException cause). DRM_ERROR: DRM failure
     * (DRM_CONTENT_ERROR / DRM_LICENSE_EXPIRED, or a DrmSessionException
     * cause). SOURCE_NOT_FOUND: the URL is gone (HTTP 404, or
     * IO_FILE_NOT_FOUND). LINK_EXPIRED: the signed link expired (HTTP
     * 410, or AUTHENTICATION_EXPIRED). UNSUPPORTED_FORMAT: the container
     * or codec is unsupported (PARSING_CONTAINER_MALFORMED /
     * UNSUPPORTED, DECODING_FORMAT_UNSUPPORTED /
     * DECODING_FORMAT_EXCEEDS_CAPABILITIES). PLAYBACK_INTERRUPTED: the
     * load position fell behind the live window (BEHIND_LIVE_WINDOW).
     * STALLED: reserved — Media3 1.4.1 has NO error code for a stall
     * (no ERROR_CODE_TIMEOUT exists), so a stall surfaces upstream as
     * NETWORK_TIMEOUT; STALLED is never returned by classifyPlaybackError
     * and exists so the §13 set is named in full for a future
     * stall detector (e.g. ticker-based no-progress) to return.
     */
    enum class PlaybackErrorClass {
        MANIFEST_MALFORMED, MANIFEST_HTTP, MANIFEST_AUTH, NETWORK, OTHER, NETWORK_TIMEOUT, DECODE_ERROR, DRM_ERROR, SOURCE_NOT_FOUND, LINK_EXPIRED, UNSUPPORTED_FORMAT, PLAYBACK_INTERRUPTED, STALLED
    }

    /** (v1.0.13 P4-B, extended P6-A) Classify one PlaybackException. Code-based
     * first; the HTTP status is read from the cause chain only when Media3
     * raised it (never parsed out of a message string). Precedence is
     * deliberate: a manifest parse failure is named even when its cause
     * chain also carries a transport type, and a timeout is named before
     * the generic network class. */
    fun classifyPlaybackError(error: PlaybackException): PlaybackErrorClass {
        if (error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED) {
            return PlaybackErrorClass.MANIFEST_MALFORMED
        }
        if (error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED) {
            return PlaybackErrorClass.MANIFEST_MALFORMED
        }
        var httpStatus: Int? = null
        var networkCause = false
        var timeoutCause = false
        var decodeCause = false
        var drmCause = false
        var cause: Throwable? = error.cause
        var depth = 0
        while (cause != null && depth < 10) {
            when (cause) {
                is HttpDataSource.InvalidResponseCodeException ->
                    if (httpStatus == null) httpStatus = cause.responseCode
                is UnknownHostException, is ConnectException, is NoRouteToHostException ->
                    networkCause = true
                is SocketTimeoutException -> timeoutCause = true
                is DecoderInitializationException -> decodeCause = true
                is DrmSessionException -> drmCause = true
            }
            cause = cause.cause
            depth++
        }
        if (httpStatus == 401 || httpStatus == 403) return PlaybackErrorClass.MANIFEST_AUTH
        if (httpStatus == 404) return PlaybackErrorClass.SOURCE_NOT_FOUND
        if (httpStatus == 410) return PlaybackErrorClass.LINK_EXPIRED
        if (httpStatus != null ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
        ) return PlaybackErrorClass.MANIFEST_HTTP
        if (error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT || timeoutCause) {
            return PlaybackErrorClass.NETWORK_TIMEOUT
        }
        if (error.errorCode == PlaybackException.ERROR_CODE_DRM_CONTENT_ERROR ||
            error.errorCode == PlaybackException.ERROR_CODE_DRM_LICENSE_EXPIRED || drmCause
        ) return PlaybackErrorClass.DRM_ERROR
        if (error.errorCode == PlaybackException.ERROR_CODE_AUTHENTICATION_EXPIRED) {
            return PlaybackErrorClass.LINK_EXPIRED
        }
        if (error.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND) {
            return PlaybackErrorClass.SOURCE_NOT_FOUND
        }
        if (error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
            error.errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED || decodeCause
        ) return PlaybackErrorClass.DECODE_ERROR
        if (error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
            error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
            error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED ||
            error.errorCode == PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES
        ) return PlaybackErrorClass.UNSUPPORTED_FORMAT
        if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            return PlaybackErrorClass.PLAYBACK_INTERRUPTED
        }
        if (networkCause ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            // (v2.1.41) Seek fetch failures on progressive/HLS sources
            // commonly surface as IO_UNSPECIFIED (generic IOException
            // cause) or READ_POSITION_OUT_OF_RANGE; both fell through
            // to OTHER and the generic "could not be played" overlay.
            // They are transport failures: same-source recovery first,
            // then next server, with the network reason shown.
            error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
            error.errorCode == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
        ) return PlaybackErrorClass.NETWORK
        // (v1.0.13 P6-A) No signal matched — OTHER is the UNKNOWN fallback.
        // Log what WAS available once, so the next failure is
        // self-diagnosing instead of a bare class name.
        EngineLogger.log(
            "player",
            "classifyPlaybackError OTHER (unknown): errorCodeName=${error.errorCodeName} errorCode=${error.errorCode} message=${redactUrlForLog(error.message)} cause=${causeChainForLog(error)}",
        )
        return PlaybackErrorClass.OTHER
    }

    // (v1.0.12 §3/§4) Only a settled landscape size counts as
    // SURFACE_AVAILABLE: ignore 0x0 / 3x3 and the mid-rotation overshoot
    // (portrait-aspect transient, e.g. 2398x5308 while rotating to
    // landscape — the player is fullscreen landscape, so the settled
    // surface is landscape, w>=h).
    private fun isSettledSurfaceSize(w: Int, h: Int): Boolean = w > 3 && h > 3 && w >= h

    /**
     * (v1.0.5 B2) Auto-retry hook, set by ZaynEngine. Invoked on the main
     * thread when ExoPlayer errors. Return true when a retry to the next
     * ranked link was started (the engine plays it asynchronously) — the
     * playerError event is then withheld until retries are exhausted, so
     * a bad pick becomes a brief retry instead of a dead player + toast.
     * Return false (or leave unset) for the old behaviour: log + event.
     */
    var onPlaybackError: ((PlaybackException) -> Boolean)? = null

    // (v1.0.4) Buffering level (Settings > Playback > Buffering). The
    // LoadControl is build-time, so a level change rebuilds the player
    // on the next play() — never mid-play.
    private var pendingBufferLevel: String = "normal"
    private var builtBufferLevel: String? = null

    /**
     * (v1.0.4) Load-control presets per Buffering level, least to most:
     * (minBufferMs, maxBufferMs, bufferForPlaybackMs,
     * bufferForPlaybackAfterRebufferMs). Very low starts almost at once;
     * Very high pre-buffers for the smoothest playback.
     *
     * (v2.1.78 smoothness audit vs CloudStream) The old "normal"
     * preset (15 s min / 30 s max) kept far less cushion ahead of the
     * playhead than CloudStream, which uses Media3's stock durations
     * (DEFAULT_MIN_BUFFER_MS = 50 s, DEFAULT_MAX_BUFFER_MS = 50 s,
     * CS3IPlayer.buildExoPlayer) — on a variable mobile connection
     * the smaller cushion is exactly what turns a brief throughput
     * dip into a rebuffer, and it also starves adaptive track
     * selection of the headroom it needs to step quality down/up
     * smoothly instead of stalling. Normal now matches CloudStream's
     * 50 s minimum (60 s max) while KEEPING our faster start /
     * rebuffer thresholds (1.5 s / 3 s vs stock 2.5 s / 5 s), so
     * play still starts as fast as before and only the cushion
     * grows. The other levels scale around it.
     */
    private fun loadControlFor(level: String): DefaultLoadControl {
        val (min, max, play, rebuf) = when (level) {
            "verylow" -> intArrayOf(5_000, 10_000, 500, 1_000)
            "low" -> intArrayOf(15_000, 30_000, 1_000, 2_000)
            "high" -> intArrayOf(60_000, 120_000, 2_500, 5_000)
            "veryhigh" -> intArrayOf(90_000, 180_000, 5_000, 8_000)
            else -> intArrayOf(50_000, 60_000, 1_500, 3_000) // normal
        }
        return DefaultLoadControl.Builder()
            .setBufferDurationsMs(min, max, play, rebuf)
            // (v2.1.78 smoothness audit) Duration targets win over
            // the byte target: with the default (size-first) rule a
            // high-bitrate rendition can hit the byte ceiling and
            // stop loading well before the duration cushion above is
            // reached, silently shrinking the buffer on exactly the
            // streams that need it most.
            .setPrioritizeTimeOverSizeThresholds(true)
            // (v2.1.64 seek-restart) Retain 30 s behind the playhead
            // (CloudStream parity): a backward seek inside the watched
            // range then lands from buffer instead of re-fetching the
            // segment — the re-fetch is the one that fails on
            // token/rate-limited hosts and drops into recovery.
            .setBackBuffer(30_000, true)
            .build()
    }

    private val ticker = object : Runnable {
        override fun run() {
            // (v2.1.87) Same 1 s state push, from libmpv when it
            // is the active engine.
            if (mpvActive) {
                pollMpv()
                pushState()
            }
            val p = if (mpvActive) null else player
            if (p != null) {
                lastPosMs = p.currentPosition.coerceAtLeast(0)
                lastDurMs = p.duration.takeIf { it > 0 } ?: lastDurMs
                lastBufferedMs = p.bufferedPosition.coerceAtLeast(0)
                lastPlaying = p.isPlaying
                pushState()
            }
            if (tickerRunning) mainHandler.postDelayed(this, 1000)
        }
    }

    // (v1.0.10, web-research lead 3) Log the SELECTED video decoder's
    // name + whether it is hardware or software, so the next log proves
    // or refutes the decoder as the cause. Heuristic: OMX.google.* /
    // c2.android.* / *.sw.* are software decoders; anything else (OMX.qcom,
    // c2.qcom, ...) is hardware. The 10-bit HEVC silent-failure cause is
    // already REFUTED for our links (avc1.640028 H.264 in the V1.0.9 log),
    // but the decoder identity itself was never logged.
    // NOTE: onVideoDecoderInitialized is an AnalyticsListener callback, NOT
    // a Player.Listener one — an override inside the Player.Listener failed
    // CI 46044585085 ("overrides nothing"). It lives on the analytics
    // listener, registered next to the Player.Listener in ensurePlayer.
    private val analyticsListener = object : AnalyticsListener {
        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializationDurationMs: Long,
        ) {
            val lower = decoderName.lowercase()
            val software = lower.startsWith("omx.google.") ||
                lower.startsWith("c2.android.") || ".sw." in lower
            val mime = player?.videoFormat?.sampleMimeType ?: "?"
            EngineLogger.log(
                "player",
                "video decoder $decoderName mime=$mime software=$software",
            )
            // (v1.0.12 §8 L7) Decoder Initialized.
            diag("L7", "Decoder Initialized")
        }

        // (v2.1.84 codec audit) Audio decoder identity too: the
        // next "plays but doesn't advance" log must show whether
        // AC-3/E-AC-3/DTS went to hardware, passthrough or the
        // FFmpeg extension (FfmpegAudioRenderer).
        override fun onAudioDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializationDurationMs: Long,
        ) {
            val mime = player?.audioFormat?.sampleMimeType ?: "?"
            EngineLogger.log(
                "player",
                "audio decoder $decoderName mime=$mime",
            )
        }
    }

    private val listener = object : Player.Listener {
        // (v1.0.18 P17-02) Subtitle cues: Media3 1.4.1 delivers cues to
        // Player.Listener.onCues (CueGroup) — there is no addTextOutput /
        // setTextOutput on ExoPlayer (0 occurrences in the shipped dex).
        // Cues flow to the HTML subtitle overlay, styled from Settings.
        override fun onCues(cueGroup: CueGroup) {
            // (v2.1.87) libmpv owns playback: late ExoPlayer
            // callbacks must not clobber mpv state/events.
            if (mpvActive) return
            val text = cueGroup.cues.mapNotNull { it.text?.toString() }
                .filter { it.isNotBlank() }
                .joinToString("\n")
            onEvent("subtitleCues", JSONObject().put("text", text))
        }

        // (v1.0.22 B) Track inventory: ExoPlayer reports the manifest's real audio/text tracks here. Cached (never invented) for the bridge's playerTracks reply.
        override fun onTracksChanged(tracks: Tracks) {
            // (v2.1.87) libmpv owns playback: late ExoPlayer
            // callbacks must not clobber mpv state/events.
            if (mpvActive) return
            lastTracksJson = tracksSnapshotFrom(tracks)
            // (v2.1.38 original values) Report the ACTUAL selected
            // tracks, not the link's claimed audio/quality: a
            // multi-audio manifest or adaptive rendition can differ
            // from what the extractor name promised. Selected audio
            // language (label fallback) + selected video height
            // become the snapshot's audio/qualityLabel at once.
            for (g in 0 until tracks.groups.size) {
                val group = tracks.groups[g]
                for (t in 0 until group.length) {
                    if (!group.isTrackSelected(t)) continue
                    val f = group.getTrackFormat(t)
                    when (group.type) {
                        C.TRACK_TYPE_AUDIO -> {
                            val lang = f.language?.takeIf {
                                it.isNotBlank() && !it.equals("und", true)
                            } ?: f.label?.takeIf { it.isNotBlank() }
                            if (lang != null) lastAudio = lang
                        }
                        C.TRACK_TYPE_VIDEO -> if (f.height > 0) {
                            lastQuality = "${f.height}p"
                            if (f.width > 0) lastVideoW = f.width
                            lastVideoH = f.height
                        }
                    }
                }
            }
            pushState()
            // (v2.1.12) Late-inventory re-sync: push an event so the JS
            // Audio pill follows the real track whenever the inventory
            // lands, not only at play start / the +600 ms one-shot.
            // One inventory log line (count + lang/label/codec/selected
            // per audio track) so the next diagnosis is provable.
            try {
                val snap = lastTracksJson
                val audioArr = snap?.optJSONArray("audio")
                val desc = StringBuilder("tracks changed audio=${audioArr?.length() ?: 0}")
                if (audioArr != null) {
                    for (i in 0 until audioArr.length()) {
                        val e = audioArr.optJSONObject(i) ?: continue
                        desc.append(" [lang=${e.optString("lang")} label=${e.optString("label")} codec=${e.optString("codec")} sel=${e.optBoolean("selected")}]")
                    }
                }
                EngineLogger.log("player", desc.toString())
            } catch (e: Exception) {}
            onEvent("playerTracksChanged", JSONObject())
        }

        override fun onPlaybackStateChanged(state: Int) {
            // (v2.1.87) libmpv owns playback: late ExoPlayer
            // callbacks must not clobber mpv state/events.
            if (mpvActive) return
            lastPlaybackState = state
            val p = player ?: return
            lastDurMs = p.duration.takeIf { it > 0 } ?: lastDurMs
            lastBufferedMs = p.bufferedPosition.coerceAtLeast(0)
            // (v2.1.64 seek-restart) IDLE is the error/stopped state:
            // its currentPosition is meaningless (0 once the timeline
            // is gone) and overwriting lastPosMs with it erased the
            // position memory every recovery/retry/UI baseline reads
            // — the next recovery then resumed at 0, i.e. the video
            // restarted from the beginning after a seek error. Keep
            // the last real position through IDLE.
            if (state != Player.STATE_IDLE) {
                lastPosMs = p.currentPosition.coerceAtLeast(0)
            }
            if (state == Player.STATE_READY) applyQueuedSeekIfSeekable()
            lastBuffering = state == Player.STATE_BUFFERING
            if (state == Player.STATE_ENDED) {
                lastPlaying = false
                onEvent("playerEnded", JSONObject().put("source", lastSource))
            }
            pushState()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            // (v2.1.87) libmpv owns playback: late ExoPlayer
            // callbacks must not clobber mpv state/events.
            if (mpvActive) return
            lastPlaying = isPlaying
            // (v2.1.42 seek recheck) Do NOT clear the seek marker
            // the instant isPlaying flips true: ExoPlayer can resume
            // briefly from buffered data at the seek target and then
            // fail on the next segment fetch — clearing here lost
            // the fresh recovery budget and the exact target, which
            // is the returning seek error. The marker is one-shot
            // and already expires after 90 s in
            // consumeSeekAwaitingPlaybackMs().
            // (v2.1.50 click/seek error) Playback actually resumed:
            // any seek still queued from an IDLE/ENDED spell is stale
            // now (recovery and prepareAndPlay consume it before
            // playing) — clear it so a later error recovery cannot
            // jump to that old target.
            if (isPlaying) pendingSeekSec = null
            // (v1.0.29) Single funnel for real playback state: keep the
            // screen on while playing (incl. buffering), release on
            // pause/end/error so the phone's timeout setting applies.
            onPlayingChanged(isPlaying)
            if (isPlaying) startTicker() else stopTicker()
            // (v1.0.12 §8 L12) UNVERIFIED-by-code: isPlaying proves the
            // pipeline runs, NOT that a frame is displayed — only an
            // on-device sighting proves Playback Visible.
            if (isPlaying && !diagVisibleLogged) {
                diagVisibleLogged = true
                diag("L12", "Playback Visible", "UNVERIFIED-by-code — display proven only by on-device sighting")
            }
            pushState()
        }

        // (v1.0.9) CORRECTS the v1.0.7 comment, which was wrong about the
        // mechanism: in the sink path onRenderedFirstFrame fires from the
        // VideoSink.Listener.onFirstFrameRendered callback, gated only on
        // displaySurface != null — it means the sink processed a frame,
        // NOT that a frame reached the display. Media3's PlaceholderSurface
        // is NOT used on this device (shouldUsePlaceholderSurface is false:
        // SDK>=23, no tunneling, no secure-codec case), and with a VideoSink
        // the codec renders into the sink's input surface anyway. So it
        // proves decoding, NOT display. The V1.0.6 black screen had a
        // video track selected (854x480) and frames rendered, yet the
        // visible TextureView stayed black.
        override fun onVideoSizeChanged(videoSize: VideoSize) {
            // (v2.1.87) libmpv owns playback: late ExoPlayer
            // callbacks must not clobber mpv state/events.
            if (mpvActive) return
            // (v1.0.7) Log the actual video track alongside the size, so
            // the next log shows whether the track is a real video track
            // and whether it is DRM-protected.
            val vf = player?.videoFormat
            EngineLogger.log(
                "player",
                "video size ${videoSize.width}x${videoSize.height} " +
                    "videoFormat=${vf?.sampleMimeType ?: "none"} ${vf?.codecs ?: ""} " +
                    "${vf?.width ?: 0}x${vf?.height ?: 0} " +
                    "drmInitData=${vf?.drmInitData != null} " +
                    "texId=${System.identityHashCode(textureView?.surfaceTexture)}",
            )
            // (v1.0.12 §8 L6) Video Format Received.
            diag("L6", "Video Format Received")
            // (v1.0.22 C ITEM 7) Remember the size for the aspect transform
            // (Fit needs the video's own aspect) and re-apply it: a new
            // video size is when Media3 re-asserts its own transform.
            lastVideoW = videoSize.width
            lastVideoH = videoSize.height
            applyAspectTransform()
            // Original resolution reaches Stream Info immediately,
            // not at the next 1 s ticker push.
            pushState()
        }

        // (v1.0.9) Media3 reports the output-surface size here whenever the
        // size changes — this is the MSG_SET_VIDEO_OUTPUT_RESOLUTION path:
        // a POSITIVE size proves the sink was told its output size.
        override fun onSurfaceSizeChanged(width: Int, height: Int) {
            EngineLogger.log("player", "surface size ${width}x${height}")
            // (v1.0.12 §3/§8) Transient sizes are expected rotation churn,
            // not a fault — only the settled landscape size counts.
            if (!isSettledSurfaceSize(width, height)) {
                EngineLogger.log("player", "surface size ${width}x${height} transient — ignored for SURFACE_AVAILABLE")
                return
            }
            if (!surfaceAvailableEmitted) {
                surfaceAvailableEmitted = true
                if (surfaceState != SurfaceLifecycle.PREPARED &&
                    surfaceState != SurfaceLifecycle.PLAYING &&
                    surfaceState != SurfaceLifecycle.RELEASED
                ) {
                    transitionTo(SurfaceLifecycle.SURFACE_AVAILABLE, "settled size ${width}x${height}")
                }
                diag("L2", "Surface Available")
            }
            // (v1.0.12 §8 L11) Surface Updated — each settled size change.
            diag("L11", "Surface Updated")
            // (v1.0.22 C ITEM 7) The view was resized (stage rect) — the
            // aspect transform was computed against the old size.
            applyAspectTransform()
        }

        override fun onRenderedFirstFrame() {
            // (v2.1.87) libmpv owns playback: late ExoPlayer
            // callbacks must not clobber mpv state/events.
            if (mpvActive) return
            // (v1.0.10 L2/L3) texId at first-frame time + tell MainActivity
            // to re-report the stage rect NOW, so the page-hole state is
            // captured AT the first frame, not only at stage-open.
            EngineLogger.log(
                "player",
                "first frame rendered texId=${System.identityHashCode(textureView?.surfaceTexture)}",
            )
            // (v1.0.12 §8 L8) First Frame Decoded — the sink processed a
            // frame; that proves decoding, NOT display (see the comment
            // above onRenderedFirstFrame).
            diag("L8", "First Frame Decoded", "decoded-not-displayed")
            // (repo-fix-2 stale frame) This IS the new stream's first
            // frame: the hole may open now — clear the gate and show the
            // surface before emitting, so MainActivity's forward + stage
            // re-report see the surface already visible.
            awaitingFirstFrame = false
            textureView?.visibility = View.VISIBLE
            onEvent("playerFirstFrame", JSONObject())
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            // (v2.1.64 seek-restart) A seek queued while the timeline
            // was not seekable lands as soon as it becomes seekable.
            applyQueuedSeekIfSeekable()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            // (v2.1.64 seek-restart) Log every jump old -> new with
            // its reason, so a seek landing at 0 is provable from
            // the next log instead of guessed.
            EngineLogger.log(
                "player",
                "position discontinuity reason=$reason oldMs=${oldPosition.positionMs} newMs=${newPosition.positionMs}",
            )
            // A seek (or server-switch jump) legitimately re-buffers:
            // measure any stall from the jump, not from before it.
            stallLastProgressAtMs = android.os.SystemClock.elapsedRealtime()
            stallLastPosMs = -1L
            stallLastBufferedMs = -1L
        }

        override fun onPlayerError(error: PlaybackException) {
            // (v2.1.87) libmpv owns playback: late ExoPlayer
            // callbacks must not clobber mpv state/events.
            if (mpvActive) return
            lastPlayWhenReady = player?.playWhenReady ?: lastPlaying
            lastErrorClass = classifyPlaybackError(error)
            // (v1.0.13 P2-B) Log the failure in full: message + cause chain +
            // failing URI, token-redacted — the V1.0.12 log recorded only the
            // errorCodeName (INVESTIGATION-4 §3.5).
            // (v1.0.13 P4-B) errorClass is appended LAST so the P2 log
            // shape stays an exact substring (gate AJ asserts it).
            EngineLogger.log(
                "player",
                "player error ${error.errorCodeName} message=${redactUrlForLog(error.message)} cause=${causeChainForLog(error)} uri=${redactUrlForLog(currentLink?.url)} errorClass=${classifyPlaybackError(error)}",
            )
            // (v2.1.87 owner order) Decode/unsupported/malformed (and
            // an unclassified pre-first-frame failure) switch the
            // SAME link to libmpv first — those are container/codec
            // failures another mirror of the same encode will not
            // fix, and libmpv is proven to play them. Network/auth/
            // 404 failures skip mpv: the next mirror is the fix.
            val errorClassNow = lastErrorClass
            val mpvEligible = errorClassNow ==
                PlaybackErrorClass.DECODE_ERROR ||
                errorClassNow == PlaybackErrorClass.UNSUPPORTED_FORMAT ||
                errorClassNow == PlaybackErrorClass.MANIFEST_MALFORMED ||
                (errorClassNow == PlaybackErrorClass.OTHER &&
                    awaitingFirstFrame)
            if (mpvEligible && errorClassNow != null &&
                trySwitchToMpv(
                    errorClassNow,
                    lastPosMs,
                    lastPlayWhenReady,
                )
            ) {
                EngineLogger.log(
                    "player",
                    "error ${error.errorCodeName} — switched to libmpv fallback",
                )
                return
            }
            // (v1.0.5 B2) Offer the engine the retry first: a started retry
            // suppresses the playerError toast/event until retries run out.
            val retrying = try {
                onPlaybackError?.invoke(error) ?: false
            } catch (e: Exception) {
                false
            }
            if (retrying) {
                EngineLogger.log("player", "error ${error.errorCodeName} — retrying next link")
                lastPlaying = false
                // (v2.1.71 MovieBox black player) Between links the
                // player is IDLE: buffering=false + playing=false
                // painted a paused play triangle at 00:00 with no
                // spinner while recovery was actually running.
                lastBuffering = true
                pushState()
                return
            }
            EngineLogger.log("player", "error ${error.errorCodeName}")
            lastPlaying = false
            onEvent(
                "playerError",
                JSONObject()
                    .put("code", "playback_error")
                    .put("message", "Video could not be played")
                    .put("errorClass", lastErrorClass?.name ?: "OTHER")
                    .put("retryable", true),
            )
            pushState()
        }
    }

    /** (v1.0.28 E-F2) Build the SimpleCache once, off the main thread.
     * No-op when a cache is live or already warming / warmed. The
     * warmed instance is attached by ensurePlayer on the next play;
     * until then the play uses the direct-upstream fallback.
     */
    fun warmCache(cacheSizeBytes: Long) {
        if (cacheReleased || cache != null) return
        // (v2.1.29 E-52) A warmed cache built for a different
        // bufDisk size is released and replaced — before, the
        // size-mismatched pendingCache stayed forever, warmCache
        // no-opped on it, and the disk cache never attached again.
        synchronized(cacheLock) {
            val pending = pendingCache
            if (pending != null) {
                if (pendingCacheSizeBytes == cacheSizeBytes) return
                pendingCache = null
                pendingCacheSizeBytes = null
                try {
                    pending.release()
                } catch (e: Exception) {
                }
            }
        }
        if (!cacheBuilding.compareAndSet(false, true)) return
        val size = cacheSizeBytes
        val generation = synchronized(cacheLock) { cacheGeneration }
        try {
            cacheExecutor.execute {
                try {
                    val c = SimpleCache(
                        File(context.cacheDir, "exoplayer"),
                        LeastRecentlyUsedCacheEvictor(size),
                        androidx.media3.database.StandaloneDatabaseProvider(context),
                    )
                    // (v2.1.29 E-52) Released (or superseded by a
                    // newer warm) while building: do not store —
                    // a stored cache after releaseNow would leak
                    // its file locks past clear-cache/activity end.
                    var stored = false
                    synchronized(cacheLock) {
                        if (!cacheReleased && pendingCache == null &&
                            generation == cacheGeneration
                        ) {
                            pendingCache = c
                            pendingCacheSizeBytes = size
                            stored = true
                        }
                    }
                    if (!stored) {
                        try {
                            c.release()
                        } catch (e: Exception) {
                        }
                    }
                } catch (e: Exception) {
                    EngineLogger.log("player", "cache warm-up failed, direct source")
                } finally {
                    cacheBuilding.set(false)
                }
            }
        } catch (e: Exception) {
            // (v2.1.29 E-52) Executor already shut down (terminal
            // release raced this warm): never throw into play.
            cacheBuilding.set(false)
            EngineLogger.log("player", "cache warm-up skipped, direct source")
        }
    }

    /**
     * (v2.1.78 smoothness audit) Adopt a warmed SimpleCache if one is
     * ready for [cacheSizeBytes]. Before, adoption happened ONLY
     * inside ensurePlayer's build branch: when the first play raced
     * the off-main warm build (the normal case — warmCache is called
     * immediately before play), the player was built cache-less,
     * ensurePlayer early-returned on every later play, and the
     * warmed cache sat in pendingCache unattached for the whole
     * session. The disk cache therefore effectively never attached.
     * mediaSourceFactoryFor now calls this on every play/rebuild, so
     * the cache attaches as soon as the warm build lands.
     */
    private fun adoptWarmedCache(cacheSizeBytes: Long) {
        if (cache != null || cacheReleased) return
        val warmed = synchronized(cacheLock) {
            val pending = pendingCache?.takeIf { pendingCacheSizeBytes == cacheSizeBytes }
            if (pending != null) {
                pendingCache = null
                pendingCacheSizeBytes = null
            }
            pending
        }
        if (warmed != null) {
            cache = warmed
            EngineLogger.log("player", "disk cache attached sizeBytes=$cacheSizeBytes")
        }
    }

    /**
     * (v2.1.78 smoothness audit) Player HTTP client: a clone of
     * app.baseClient (shared pool/dispatcher/DNS/DoH — connection
     * reuse is preserved) with playback-length timeouts. The shared
     * client carries OkHttp's stock 10 s read timeout, tuned for API
     * calls; on a slow segment host a >10 s gap between bytes killed
     * the load and dropped playback into error recovery where
     * CloudStream (Cronet, 15 s timeouts) simply waits the dip out.
     * 30 s read / 15 s connect keeps a slow-but-alive stream playing
     * instead of restarting it; the stall watchdog still bounds a
     * truly dead stream.
     */
    private fun playerHttpClient(link: PlayLink? = null) =
        app.baseClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            // (v2.1.87) Session cookies set by the CDN are kept and
            // replayed (provider Cookie header always wins), and
            // the provider's video interceptor finally runs.
            .addInterceptor(ZaynHeaderManager.cookieInterceptor)
            .apply { link?.videoInterceptor?.let { addInterceptor(it) } }
            .build()

    /**
     * (v2.1.78 smoothness audit) Cache key with auth-only query
     * parameters stripped. Signed segment URLs (token/t/exp/hash…)
     * change on every resolve, so the default full-URI key made
     * every cached segment a guaranteed miss on replay/seek-back.
     * The path still identifies the object; only the credential
     * parameters that do not change the bytes are removed.
     */
    // (v2.1.87 playback audit) Cache key is the FULL URL. The old
    // key stripped signed query parameters so segments would hit
    // across token changes — but two different objects behind the
    // same path (different token = different file/quality/account
    // on several CDNs) then collided and the cache served the
    // WRONG bytes. A cache miss is cheap; wrong bytes are a
    // frozen/garbled video. Progressive direct files bypass the
    // disk cache entirely (see mediaSourceFactoryFor).
    private val segmentCacheKeyFactory = CacheKeyFactory { dataSpec ->
        dataSpec.uri.toString()
    }

    private fun ensurePlayer(cacheSizeBytes: Long) {
        if (player != null) return
        val httpFactory = OkHttpDataSource.Factory(playerHttpClient())
            .setUserAgent(USER_AGENT)
        val upstream = DefaultDataSource.Factory(context, httpFactory)
        // (v1.0.28 E-F2) Attach the warmed cache built off-main by
        // warmCache(); never construct SimpleCache on the main thread.
        // Not ready yet (first play) or built for a different size:
        // play direct this time (the pre-existing direct-upstream
        // fallback) and warm it off-main for the next play.
        adoptWarmedCache(cacheSizeBytes)
        val cacheFactory: DefaultDataSource.Factory = if (cache != null) {
            val cacheSource = CacheDataSource.Factory()
                .setCache(cache!!)
                .setCacheKeyFactory(segmentCacheKeyFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                .setUpstreamDataSourceFactory(upstream)
            DefaultDataSource.Factory(context, cacheSource)
        } else {
            warmCache(cacheSizeBytes)
            EngineLogger.log("player", "cache unavailable, direct source")
            upstream
        }
        // (v1.0.29 item 7) FFmpeg AUDIO extension (E-AC-3 etc.): a phone
        // with no hardware E-AC-3 decoder failed with
        // ERROR_CODE_DECODER_INIT_FAILED / NO_UNSUPPORTED_TYPE on
        // audio/eac3 6ch 48kHz (log-2026-11-28-2309-eac3.txt line 92),
        // and the DECODE_ERROR next-link retry cannot help (same audio
        // on every link). EXTENSION_RENDERER_MODE_ON lets Media3's
        // DefaultRenderersFactory load FfmpegAudioRenderer by
        // reflection (androidx.media3.decoder.ffmpeg, from the
        // lib-decoder-ffmpeg AAR built from source in CI — see
        // scripts/build-ffmpeg-extension.sh) as a SOFTWARE fallback.
        // Hardware-first order is UNCHANGED: with mode ON the factory
        // appends the extension renderer AFTER MediaCodecAudioRenderer
        // (DefaultRenderersFactory 1.4.1 buildAudioRenderers), so AAC
        // etc. still decode in hardware. AUDIO ONLY: no video
        // decoders, no second player engine, no player-behaviour change; the
        // DECODE_ERROR recovery path below is untouched.
        val exo = ExoPlayer.Builder(context)
            .setRenderersFactory(
                DefaultRenderersFactory(context)
                    // (v2.1.78 smoothness audit) CloudStream parity
                    // (CS3IPlayer: setEnableDecoderFallback(true)):
                    // when the first-choice decoder fails to
                    // initialise or cannot handle the stream, Media3
                    // falls back to the next decoder instead of
                    // erroring the whole play into link recovery.
                    // Default is false, so a decoder hiccup here was
                    // a restart where CloudStream just continues.
                    .setEnableDecoderFallback(true)
                    .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON),
            )
            .setMediaSourceFactory(DefaultMediaSourceFactory(cacheFactory))
            .setLoadControl(loadControlFor(pendingBufferLevel))
            // (v2.1.64 seek-restart) +-0.3 s seek tolerance
            // (CloudStream parity): land on the nearest sync sample
            // instead of forcing an exact-frame seek, which on
            // sparse-keyframe provider encodes re-buffers long enough
            // to trip recovery.
            .setSeekParameters(SeekParameters(300_000L, 300_000L))
            .build()
        exo.addListener(listener)
        exo.addAnalyticsListener(analyticsListener)
        // (v1.0.18 P17-02) Subtitle cues have somewhere to go: the bare
        // ExoPlayer + TextureView had NO text output at all, so subtitle
        // cues were parsed and dropped — subtitles never displayed on the
        // default engine, and no CaptionStyle could ever apply (there is
        // no SubtitleView to style). Cues flow via Player.Listener.onCues
        // (see the `listener` object below) to the HTML subtitle overlay,
        // which renders them styled from the Settings values
        // (subColor/subStyle/subPosV/subPosH/subSize). The video path is
        // untouched — this only adds cue delivery. NOTE: Media3 1.4.1 has
        // NO addTextOutput/setTextOutput on ExoPlayer (verified: 0
        // occurrences in the shipped dex; CI runs 46103232379 +
        // 46103904561 failed on both names) — onCues is the API.
        lastPlaybackState = Player.STATE_IDLE
        player = exo
        transitionTo(SurfaceLifecycle.PLAYER_INITIALIZED, "ExoPlayer created")
        // (v1.0.12 §8 L1) Player Created.
        diag("L1", "Player Created")
        // (v1.0.9) Register Media3's view-managed surface API: its
        // componentListener reports the REAL view size to the sink
        // (MSG_SET_VIDEO_OUTPUT_RESOLUTION), which the raw-Surface path
        // could never do (it only ever reported -1x-1).
        textureView?.let {
            exo.setVideoTextureView(it)
            transitionTo(SurfaceLifecycle.SURFACE_ATTACHED, "setVideoTextureView")
            // (v1.0.12 §8 L4) Surface Attached.
            diag("L4", "Surface Attached")
        }
        // (v1.0.10 L2) Texture identity at attach time: the stale-Surface
        // suspect (INVESTIGATION-1 §6B) dies iff this id matches the id at
        // first frame and in postSurfaceCheck.
        EngineLogger.log("player", "texture id=${System.identityHashCode(textureView?.surfaceTexture)}")
        builtBufferLevel = pendingBufferLevel
        builtCacheSizeBytes = cacheSizeBytes
        EngineLogger.log("player", "ExoPlayer created")
    }

    /** (v1.0.9) Store the TextureView and, if a player already exists,
     *  hand it to Media3 via setVideoTextureView at once; otherwise
     *  ensurePlayer applies it at creation. The V1.0.8 raw-Surface path
     *  (setVideoSurfaceFromTexture / clearVideoSurface) is RETIRED: a raw
     *  Surface can only ever report size (-1,-1) to the sink, so the sink
     *  never learned its output size (V1.0.8 black screen), and
     *  setVideoSurface removes Media3's componentListener. The V1.0.8
     *  comment that setVideoTextureView "is NOT used anywhere" was the bug:
     *  it is the ONLY API that delivers the surface SIZE. setSurface is
     *  retired. On release only, the view is detached via
     *  setVideoTextureView(null) in releaseNow. */
    fun setTextureView(view: TextureView?) {
        textureView = view
        // (v2.1.87) While libmpv owns the surface, a new view gets
        // an mpv surface, not ExoPlayer's.
        if (mpvActive) {
            try { MPVLib.detachSurface() } catch (e: Exception) {}
            try { mpvSurface?.release() } catch (e: Exception) {}
            mpvSurface = null
            val st = view?.surfaceTexture
            if (view != null && st != null) {
                val surface = android.view.Surface(st)
                mpvSurface = surface
                try { MPVLib.attachSurface(surface) } catch (e: Exception) {}
            }
            return
        }
        if (view != null) player?.setVideoTextureView(view)
        if (view != null && player != null) {
            transitionTo(SurfaceLifecycle.SURFACE_ATTACHED, "setTextureView")
            diag("L4", "Surface Attached")
        }
    }

    // (v1.0.22 C ITEM 7) Aspect ratio on the live ExoPlayer frame.
    fun setAspectRatio(mode: String): Boolean {
        val m = mode.lowercase()
        if (m != "fit" && m != "fill" && m != "zoom" && m != "stretch" && m != "169" && m != "43") {
            EngineLogger.log("player", "setAspectRatio rejected unknown mode=$mode")
            return false
        }
        aspectMode = m
        // (v2.1.53 pinch zoom) The resize button is the reset: a
        // fresh aspect mode starts un-zoomed.
        userZoom = 1f
        EngineLogger.log("player", "aspect mode=$m video=${lastVideoW}x${lastVideoH}")
        applyAspectTransform()
        return true
    }

    /** (v2.1.53 pinch zoom) Absolute pinch factor from the UI
     *  (1 = aspect mode as-is, up to 3x). Returns the clamped
     *  factor actually applied. */
    fun setUserZoom(scale: Float): Float {
        userZoom = scale.coerceIn(1f, 3f)
        applyAspectTransform()
        return userZoom
    }

    // (v1.0.22 C ITEM 7) Own the TextureView transform for the current
    // aspect mode. This posts the write: the posted runnable runs after
    // the in-flight listener dispatch and reads the CURRENT view/video
    // sizes, so ours is the transform that stays.
    // (v1.0.26) TRUE TextureView model (Android codelab
    // android-camera2-preview): the identity transform ALREADY stretches
    // the content to fill the view in both dimensions, and setTransform
    // scales that already-stretched content — displayed frame is
    // (vw*sx, vh*sy), NOT (cw*sx, ch*sy). V1.0.25 assumed the false
    // model and wrote (vw/cw, vh/ch) for Fill, doubling the default
    // stretch: 294 px/side cropped on 16:9, 791 px/side on 4:3, proven
    // on Samim's phone (2026-11-28). So every matrix below is the
    // wanted frame DIVIDED BY the view (the codelab's 1/scale *
    // finalScale pattern): Fill / 16:9 / 4:3 = identity (the default
    // stretch already fills the view, which the page sized to the
    // wanted aspect); Fit k=min(vw/cw, vh/ch), Zoom k=max(vw/cw,
    // vh/ch), both with sx=cw*k/vw, sy=ch*k/vh. This reproduces
    // CloudStream's native frames exactly (AspectRatioFrameLayout +
    // default stretch, no matrix of its own).
    // (v1.0.25 D) Unknown video size writes the defined identity transform
    // (logged) — never a stale one.
    private fun applyAspectTransform() {
        mainHandler.post {
            val tv = textureView ?: return@post
            val vw = tv.width.toFloat()
            val vh = tv.height.toFloat()
            val cw = lastVideoW.toFloat()
            val ch = lastVideoH.toFloat()
            if (vw <= 0f || vh <= 0f) return@post
            // (v1.0.25 D) Unknown video size: never leave a stale transform
            // standing — write the defined identity transform (video
            // stretched to the view) and log it. onVideoSizeChanged
            // re-applies the real transform as soon as the size lands.
            if (cw <= 0f || ch <= 0f) {
                tv.setTransform(Matrix())
                EngineLogger.log("player", "aspect mode=$aspectMode unknown-size fallback identity view=${vw.toInt()}x${vh.toInt()}")
                return@post
            }
            val matrix = Matrix()
            // (v1.0.26) Fill is the IDENTITY — the default stretch already fills
            // the view with 0 crop; Zoom owns the uniform cover scale,
            // divided back by the default stretch (sx=cw*k/vw).
            var sx = 1f
            var sy = 1f
            when (aspectMode) {
                "fill", "169", "43" -> {
                    // (v1.0.26) Identity: the view is already the wanted
                    // aspect (page sized it) and the default stretch
                    // fills it — writing (vw/cw, vh/ch) here doubled
                    // the stretch and cropped the sides.
                    sx = 1f
                    sy = 1f
                    matrix.setScale(sx, sy, vw / 2f, vh / 2f)
                }
                "stretch" -> {
                    // (v2.1.43 preview Design 3) Preview Stretch:
                    // scale(1.08, 1.3) over the identity frame.
                    sx = 1.08f
                    sy = 1.3f
                    matrix.setScale(sx, sy, vw / 2f, vh / 2f)
                }
                "zoom" -> {
                    // (v1.0.26) Cover, divided by the default stretch:
                    // frame = (cw*k, ch*k), k = max(vw/cw, vh/ch).
                    val k = maxOf(vw / cw, vh / ch)
                    sx = cw * k / vw
                    sy = ch * k / vh
                    matrix.setScale(sx, sy, vw / 2f, vh / 2f)
                }
                else -> {
                    // (v1.0.26) Fit, divided by the default stretch:
                    // frame = (cw*k, ch*k), k = min(vw/cw, vh/ch).
                    val k = minOf(vw / cw, vh / ch)
                    sx = cw * k / vw
                    sy = ch * k / vh
                    matrix.setScale(sx, sy, vw / 2f, vh / 2f)
                }
            }
            // (v2.1.53 pinch zoom) The pinch factor scales the
            // aspect frame about the centre, whatever the mode.
            if (userZoom != 1f) {
                matrix.postScale(userZoom, userZoom, vw / 2f, vh / 2f)
                sx *= userZoom
                sy *= userZoom
            }
            val frameW = vw * sx
            val frameH = vh * sy
            val cropX = maxOf(0f, frameW - vw)
            val cropY = maxOf(0f, frameH - vh)
            EngineLogger.log("player", "aspect transform mode=$aspectMode video=${lastVideoW}x${lastVideoH} view=${vw.toInt()}x${vh.toInt()} sx=$sx sy=$sy frame=${frameW.toInt()}x${frameH.toInt()} crop=${cropX.toInt()}x${cropY.toInt()}")
            tv.setTransform(matrix)
        }
    }

    // (v1.0.22 C ITEM 8) The in-player volume IS the system volume:
    // AudioManager STREAM_MUSIC is the source of truth. ExoPlayer's own
    // volume stays at full gain (1.0) — it used to be the only volume,
    // so a system volume of 0 left the slider moving with no sound.
    // Returns the fraction actually set (steps are integers).
    private fun applySystemVolume(frac: Float): Float {
        val am = try {
            context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        } catch (e: Exception) {
            null
        } ?: return frac.coerceIn(0f, 1f)
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val step = (frac.coerceIn(0f, 1f) * max).roundToInt().coerceIn(0, max)
        try {
            am.setStreamVolume(AudioManager.STREAM_MUSIC, step, 0)
        } catch (e: Exception) {
            EngineLogger.log("player", "setStreamVolume failed ${e.javaClass.simpleName}: ${e.message}")
        }
        return step.toFloat() / max
    }

    // (v1.0.22 C ITEM 8) The system volume moved outside the player
    // (hardware buttons / system UI, via MainActivity's observer): keep
    // the snapshot truthful so playerState reports the real volume.
    // The player gain itself stays 1.0 — the system governs loudness.
    fun onSystemVolumeChanged(frac: Float) {
        lastVolume = frac.coerceIn(0f, 1f)
        muted = lastVolume <= 0f
    }

    /** (v1.0.9) The size ExoPlayerImpl tracks for the output surface —
     *  the proof line: positive (e.g. 2392x1080) means the sink was told
     *  its output size; -1x-1 means it never was. */
    fun surfaceSizeText(): String {
        val sz = player?.surfaceSize
        return "${sz?.width ?: -1}x${sz?.height ?: -1}"
    }

    /** (v1.0.12 §8) Current video-track size for the diagnostics lines. */
    fun videoSizeText(): String {
        val vf = player?.videoFormat
        return "${vf?.width ?: 0}x${vf?.height ?: 0}"
    }

    /**
     * (v1.0.13 P4-A) DataSource wrapper that re-attaches the PLAYING
     * manifest's signed query token (INVESTIGATION-4 §3.7 L2) to child
     * playlist / segment requests that lost it: ExoPlayer resolves
     * relative child URIs against the master URL, and RFC 3986 drops
     * the `?in=…` query on relative resolution — the same loss the P3
     * validator repairs for its own fetches (ZaynEngine.reattachToken).
     * The rule is identical (ZaynHeaderManager.reattachToken): a
     * request URI that already carries a query is never touched, and
     * a manifest URL with no query changes nothing. Scope is
     * STRUCTURAL: one wrapper instance is built per play() call for
     * that play's manifest URL, on the per-link DataSource.Factory —
     * one manifest's token can never reach another provider's or
     * another manifest's requests. The top-level manifest request
     * itself already carries the query, so it passes through
     * unchanged. Re-attachments are reported via [onReattached]
     * (token-redacted, at most once per child URI per play — the
     * caller dedups).
     */
    private class TokenReattachingDataSource(
        private val upstream: DataSource,
        private val manifestUrl: String,
        private val onReattached: (String) -> Unit,
    ) : DataSource {
        override fun addTransferListener(transferListener: TransferListener) {
            upstream.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val uriString = dataSpec.uri.toString()
            val rewritten = ZaynHeaderManager.reattachToken(manifestUrl, uriString)
            if (rewritten != uriString) {
                onReattached(rewritten)
                return upstream.open(dataSpec.withUri(Uri.parse(rewritten)))
            }
            return upstream.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            upstream.read(buffer, offset, length)

        override fun getUri(): Uri? = upstream.uri

        override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

        override fun close() = upstream.close()
    }

    /** (v1.0.13 P4-A) Factory for [TokenReattachingDataSource]: one
     * instance per play, bound to that play's manifest URL. */
    private class TokenReattachingDataSourceFactory(
        private val upstream: DataSource.Factory,
        private val manifestUrl: String,
        private val onReattached: (String) -> Unit,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            TokenReattachingDataSource(upstream.createDataSource(), manifestUrl, onReattached)
    }

    /**
     * (v2.1.50 click/seek error) The per-link data-source factory:
     * this link's Referer + extractor headers (Cookie included) on
     * every manifest/child/segment request, plus child-URI token
     * re-attach for signed manifests. play() always built this —
     * but the subtitle rebuilds (setSubtitleUrl/Text/Off) used
     * p.setMediaItem(item), which goes through the PLAYER-level
     * factory from ensurePlayer: no headers, no token re-attach.
     * On a Referer/token-protected host, tapping a subtitle (or
     * Off) therefore re-fetched the stream unauthenticated and
     * the player errored on that click. Every rebuild of the
     * current link's media source must use this factory.
     * Header keys (NAMES only, never values) are logged.
     */
    private fun mediaSourceFactoryFor(link: PlayLink): DataSource.Factory {
        if (link.isLocalFile) return DefaultDataSource.Factory(context)
        val headers = ZaynHeaderManager.headersForPlayLink(link)
        EngineLogger.log("player", "play headers source=${link.source} keys=${headers.keys.sorted().joinToString(",")}")
        // (v2.1.87 playback audit) The provider's User-Agent wins.
        // Before, the factory UA and a provider UA in the default
        // properties fought, and which one the CDN saw depended on
        // Media3's header order — hosts that bind the link to the
        // extractor's UA 403'd. One UA is sent: the provider's if
        // it supplied one, else the app default.
        val providerUa = headers.entries
            .firstOrNull { it.key.equals("user-agent", ignoreCase = true) }?.value
        val restHeaders = headers.filterKeys {
            !it.equals("user-agent", ignoreCase = true)
        }
        val httpFactory = OkHttpDataSource.Factory(playerHttpClient(link))
            .setUserAgent(providerUa ?: USER_AGENT)
            .setDefaultRequestProperties(restHeaders)
        val reattachedLogged = HashSet<String>()
        val playFactory: DataSource.Factory =
            if (ZaynHeaderManager.isSignedUrl(link.url)) {
                EngineLogger.log("player", "play child token re-attach enabled source=${link.source} url=${redactUrlForLog(link.url)}")
                TokenReattachingDataSourceFactory(httpFactory, link.url) { rewritten ->
                    val redacted = redactUrlForLog(rewritten)
                    if (reattachedLogged.add(redacted)) {
                        EngineLogger.log("player", "child token re-attached uri=$redacted manifest=${redactUrlForLog(link.url)}")
                    }
                }
            } else {
                httpFactory
            }
        // (v2.1.78 smoothness audit) Route the REAL play path through
        // the disk cache. Before, only the player-level factory in
        // ensurePlayer was cache-wrapped — but play() and every
        // rebuild always build their source from THIS per-link
        // factory, so no segment was ever cached or served from
        // cache: seek-back, replay and recovery re-fetched every
        // byte from the network where CloudStream (which wraps its
        // online source in CacheDataSource, CS3IPlayer) serves them
        // from disk. Adopt a warmed cache first (see
        // adoptWarmedCache); FLAG_IGNORE_CACHE_ON_ERROR means a
        // cache fault can never break playback, it just falls
        // through to the network.
        builtCacheSizeBytes?.let { adoptWarmedCache(it) }
        // (v2.1.87 playback audit) No disk cache on progressive
        // direct files: a multi-GB MKV/MP4 through SimpleCache
        // thrashes the cache, serves stale ranges after a mirror
        // switch, and CloudStream's default cache size is 0 for
        // exactly this path. Manifest segments (HLS/DASH) keep it.
        val cachedFactory: DataSource.Factory =
            if (cache != null && link.type != ExtractorLinkType.VIDEO) {
            CacheDataSource.Factory()
                .setCache(cache!!)
                .setCacheKeyFactory(segmentCacheKeyFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                .setUpstreamDataSourceFactory(playFactory)
        } else {
            playFactory
        }
        return DefaultDataSource.Factory(context, cachedFactory)
    }

    /** (v2.1.72 SonyLIV) The media source for one link, DRM-aware.
     *  Proven cause: SonyLIV's only play link is a ClearKey-encrypted
     *  DASH mpd (DrmExtractorLink); this player built every source
     *  without a DrmSessionManager and the engine rejected DRM
     *  outright, so the title could never play here while upstream
     *  CloudStream plays it via LocalMediaDrmCallback +
     *  DefaultDrmSessionManager (CS3IPlayer). Same construction here,
     *  on the per-link data-source factory so headers/token still
     *  apply; non-DRM links keep the exact previous factory. */
    @OptIn(UnstableApi::class)
    private fun mediaSourceFor(link: PlayLink, item: MediaItem, dataFactory: DataSource.Factory) =
        DefaultMediaSourceFactory(dataFactory).apply {
            val drm = link.drm ?: return@apply
            val callback = if (!drm.key.isNullOrBlank() && !drm.kid.isNullOrBlank()) {
                // ClearKey: upstream's exact JSON interpolation —
                // providers pack several kid/key pairs into these
                // two strings, so they must NOT be JSON-escaped.
                LocalMediaDrmCallback(
                    "{\"keys\":[{\"kty\":\"${drm.kty}\",\"k\":\"${drm.key}\",\"kid\":\"${drm.kid}\"}],\"type\":\"temporary\"}"
                        .toByteArray()
                )
            } else {
                // Widevine/PlayReady: license requests ride the
                // link's own data-source factory (headers included).
                HttpMediaDrmCallback(drm.licenseUrl, dataFactory)
            }
            val manager = DefaultDrmSessionManager.Builder()
                .setPlayClearSamplesWithoutKeys(true)
                .setMultiSession(drm.key.isNullOrBlank())
                .setKeyRequestParameters(HashMap(drm.keyRequestParameters))
                .setUuidAndExoMediaDrmProvider(drm.uuid, FrameworkMediaDrm.DEFAULT_PROVIDER)
                .build(callback)
            val scheme = if (drm.key.isNullOrBlank()) "license" else "clearkey"
            EngineLogger.log("player", "drm session manager attached source=${link.source} scheme=$scheme")
            setDrmSessionManagerProvider { manager }
        }.createMediaSource(item)

    /** (v2.1.50) Rebuild the current item (subtitle attach/remove)
     *  through the per-link factory above, keeping position — never
     *  p.setMediaItem, which drops the link's headers/token. The
     *  re-fetch at [posMs] is a user-action seek: arm the seek
     *  marker so a failure there gets the fresh bounded recovery
     *  budget at that position instead of the spent start-up one. */
    private fun rebuildAndResume(
        p: ExoPlayer,
        link: PlayLink,
        item: MediaItem,
        posMs: Long,
        playWhenReady: Boolean,
    ) {
        p.setMediaSource(
            mediaSourceFor(link, item, mediaSourceFactoryFor(link)),
        )
        seekAwaitingPlaybackMs = posMs.coerceAtLeast(0)
        seekAwaitingSinceMs = System.currentTimeMillis()
        p.seekTo(posMs)
        p.prepare()
        if (playWhenReady) p.play() else p.pause()
    }

    /**
     * Play a picked link. Runs on the main thread; the bridge returns
     * at once and progress arrives via playerState events.
     * subtitleText = downloaded subtitle file text (E18); subtitleUrl =
     * a provider subtitle URL streamed directly (loadLinks callback).
     */
    /** Last subtitle style received (subColor/subStyle/subPosV/
        subPosH/subSize, from Settings). The HTML subtitle overlay
        reads the same settings and styles the cues; this field keeps
        the player call honest about what it was given. */
    @Volatile
    var currentSubtitleStyle: org.json.JSONObject? = null
        private set

    fun play(
        link: PlayLink,
        startAtMs: Long,
        subtitleText: String?,
        subtitleLang: String?,
        subtitleUrl: String?,
        cacheSizeBytes: Long,
        bufferLevel: String = "normal",
        preferredAudioLang: String? = null,
        subtitleStyle: org.json.JSONObject? = null,
    ) {
        // (v1.0.13 P2-B T1) Log every player.play() entry (token-redacted):
        // a second play path, if one exists, becomes visible here.
        EngineLogger.log("player", "player.play() entry url=${redactUrlForLog(link.url)} source=${link.source}")
        // (v1.0.28 E-F6) Subtitle temp file is written here, on the
        // calling (bridge IO) thread — never inside the posted block
        // on the main thread. Fixed names, max 2 files, no accumulation.
        val prewrittenSubtitleFile = if (subtitleText != null) writeSubtitleFile(subtitleText) else null
        mainHandler.post {
            // (v2.1.87) A new play always starts on ExoPlayer: stop
            // any libmpv session and give each link its one mpv
            // attempt afresh.
            val wasMpv = mpvActive
            if (wasMpv) stopMpv(reattachExo = false)
            mpvTriedUrls.clear()
            // (stability audit) This play supersedes any surface-wait /
            // recovery armed by the previous one (see playGeneration).
            val generation = ++playGeneration
            // (repo-fix-2 stale frame) Arm the gate + hide the surface for
            // the new play: the TextureView still holds the previous
            // title's last frame, and it must stay hidden until THIS
            // stream's first frame (cleared in onRenderedFirstFrame).
            // (test build 3 — black screen/audio-only) INVISIBLE only
            // preserves an EXISTING SurfaceTexture; it cannot create
            // one. After a stage-close the view is GONE with no texture,
            // so INVISIBLE here deadlocks: no texture -> no first frame
            // -> the overlay never lifts. VISIBLE when there is no
            // texture yet (a fresh texture is black, not a stale frame);
            // INVISIBLE only when a texture already exists.
            awaitingFirstFrame = true
            if (textureView?.surfaceTexture == null) {
                textureView?.visibility = View.VISIBLE
            } else {
                textureView?.visibility = View.INVISIBLE
            }
            // (v1.0.4) A changed Buffering level rebuilds the player here
            // (LoadControl is build-time); the new play starts fresh
            // anyway, so nothing in progress is disturbed.
            pendingBufferLevel = bufferLevel
            // (v1.0.28 item 1) A changed bufDisk rebuilds the cache
            // too (same shape as the buffer-level check): releaseNow()
            // drops the player + its SimpleCache, and ensurePlayer
            // rebuilds with the new size. The RAM streaming buffers
            // (loadControlFor) are untouched — disk cache and RAM
            // buffer are different things.
            if (player != null && ((builtBufferLevel != null && builtBufferLevel != bufferLevel) ||
                (builtCacheSizeBytes != null && builtCacheSizeBytes != cacheSizeBytes))) {
                releaseNow()
            }
            // (v1.0.12 §8/§9) Fresh per-play diagnostics + recovery budget.
            diagVisibleLogged = false
            surfaceAvailableEmitted = false
            surfaceRecoveriesThisPlay = 0
            // (v1.0.25 D) A new play / server switch must not compute any
            // aspect transform against the previous video's size: clear it
            // now. onVideoSizeChanged restores the real size when it lands;
            // until then applyAspectTransform writes the defined identity
            // transform, never the stale one.
            lastVideoW = 0
            lastVideoH = 0
            // (v2.1.53 pinch zoom) A new play starts un-zoomed.
            userZoom = 1f
            applyAspectTransform()
            ensurePlayer(cacheSizeBytes)
            // (v2.1.87) After an mpv session ExoPlayer's texture was
            // detached; re-attach it for this play.
            if (wasMpv) {
                textureView?.let { tv ->
                    try { player?.setVideoTextureView(tv) } catch (e: Exception) {}
                }
            }
            // (v1.0.9) NO raw-Surface attach here: setVideoSurface calls
            // removeSurfaceCallbacks(), which would remove Media3's
            // componentListener and break the size notifications. The view
            // is attached via setVideoTextureView in ensurePlayer.
            val p = player ?: return@post
            currentLink = link
            lastErrorClass = null
            // (v2.1.64 seek-restart) Duration/position belong to the
            // PREVIOUS title until this one's timeline lands: a stale
            // shorter duration poisoned the engine's near-end guard
            // (seek target past stale duration-30s -> resume at 0)
            // and the UI slider range. Start honest: position = the
            // resume point, duration unknown until reported.
            lastDurMs = 0L
            lastBufferedMs = 0L
            lastPosMs = startAtMs.coerceAtLeast(0)
            // A seek queued during the previous play's recovery must
            // never land on this (possibly different-server) media.
            pendingSeekSec = null
            seekAwaitingPlaybackMs = -1L
            currentSubtitleText = subtitleText
            currentSubtitleLang = subtitleLang
            currentSubtitleUrl = subtitleUrl
            lastTracksJson = null
            currentSubtitleStyle = subtitleStyle
            // A new title must not keep the previous title's subtitle
            // line on screen while its cues load.
            onEvent("subtitleCues", org.json.JSONObject().put("text", ""))
            if (subtitleStyle != null) {
                EngineLogger.log("player", "player.play() subtitleStyle=${subtitleStyle.toString()}")
            }
            lastQuality = link.qualityLabel
            lastSource = link.source
            lastAudio = link.audio
            val dataFactory = mediaSourceFactoryFor(link)
            val mime = mimeOf(link)
            val item = buildMediaItem(link, mime, subtitleText, subtitleLang, subtitleUrl, prewrittenSubtitleFile)
            // Per-link factory: rebuild the source factory so the link's
            // headers/referer apply (the player-level factory has none).
            p.setMediaSource(
                mediaSourceFor(link, item, dataFactory),
            )
            // (v1.0.22 B) A new play starts from a clean slate: a track override or subtitle-Off from the previous title must not leak into this one (overrides are per-player, not per-item).
            // (v1.0.4) NO-SWITCH rule: pin ExoPlayer's audio-track selector to the picked link's language, so a multi-audio manifest cannot silently switch to another language (e.g. Tamil) mid-play while the player shows the picked language.
            // (v1.0.22 ITEM 6) Pin adaptive track selection to the picked link's own resolution: an HLS/DASH manifest must not drift above the resolution the user chose. Height comes from the link's qualityLabel ("1080p" -> 1080, "4K" -> 2160, "2K" -> 1440); unknown ("") leaves the selector untouched.
            // (v1.0.28 E-F4) ONE assignment: clear-overrides + preferred audio + resolution cap in a single buildUpon() chain (was three assignments = three reselection passes). Same final parameter set.
            val capH = resolutionHeightFor(link.qualityLabel)
            val tspBuilder = p.trackSelectionParameters.buildUpon()
                .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                // (v2.1.78 smoothness audit) A quality pin from the
                // PREVIOUS title also leaked: video overrides were
                // never cleared here, and when the new link's height
                // was unknown the previous title's maxVideoSize cap
                // stayed in force — adaptive selection then ran
                // against a stale ceiling/pin instead of freely
                // adapting to the connection like CloudStream.
                .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
            // (v2.1.87 playback audit) Always assign, even null: the
            // reused player kept the PREVIOUS title's preferred
            // audio/text language when this play had none, so a
            // multi-audio manifest could pick the old language.
            tspBuilder.setPreferredAudioLanguage(preferredAudioLang)
            tspBuilder.setPreferredTextLanguage(subtitleLang)
            if (capH > 0) tspBuilder.setMaxVideoSize(Int.MAX_VALUE, capH)
            else tspBuilder.setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE)
            p.trackSelectionParameters = tspBuilder.build()
            // (repo-fix-2 stale frame) NO View.VISIBLE here: the surface
            // stays INVISIBLE (armed above) until this stream's first
            // frame clears the gate in onRenderedFirstFrame — showing it
            // now would expose the previous title's last frame. The old
            // belt-and-braces VISIBLE (v1.0.9, "create the SurfaceTexture
            // promptly") is unnecessary: INVISIBLE keeps the view attached,
            // so the SurfaceTexture already exists.
            // (v1.0.12 §3) Prepare gate: wait (bounded — poll every 100 ms,
            // up to 1500 ms) for a valid, non-degenerate SurfaceTexture,
            // then prepare REGARDLESS and log whether the gate passed.
            // Media3 tolerates prepare-without-surface (session 1 proved
            // frames reach the texture later) — never block playback forever on the
            // gate. The post-prepare logs moved into prepareAndPlay().
            waitForSurfaceThenPrepare(p, link, startAtMs, 0, generation)
        }
    }

    // (v1.0.12 §3) Bounded prepare gate (see play()). Runs on the main
    // thread; the wait is postDelayed polling, never a block.
    private fun waitForSurfaceThenPrepare(p: ExoPlayer, link: PlayLink, startAtMs: Long, waitedMs: Long, generation: Int) {
        // (stability audit) Stopped / superseded while waiting: never
        // prepare (prepareAndPlay re-checks, this stops the polling).
        if (generation != playGeneration) {
            EngineLogger.log("player", "prepare gate abandoned — play stopped/superseded during wait")
            return
        }
        val tv = textureView
        val st = tv?.surfaceTexture
        val ready = st != null && (tv?.width ?: 0) > 3 && (tv?.height ?: 0) > 3
        if (ready) {
            if (!surfaceAvailableEmitted) {
                surfaceAvailableEmitted = true
                if (surfaceState != SurfaceLifecycle.PREPARED &&
                    surfaceState != SurfaceLifecycle.PLAYING &&
                    surfaceState != SurfaceLifecycle.RELEASED
                ) {
                    transitionTo(SurfaceLifecycle.SURFACE_AVAILABLE, "prepare gate passed")
                }
                diag("L2", "Surface Available")
            }
            EngineLogger.log("player", "prepare gate passed waited=${waitedMs}ms texId=${System.identityHashCode(st)} view=${tv?.width ?: 0}x${tv?.height ?: 0}")
            diag("L3", "Surface Valid", "gate passed waited=${waitedMs}ms")
            prepareAndPlay(p, link, startAtMs)
        } else if (waitedMs < 1500) {
            mainHandler.postDelayed({ waitForSurfaceThenPrepare(p, link, startAtMs, waitedMs + 100, generation) }, 100)
        } else {
            EngineLogger.log("player", "prepare gate timeout after 1500ms — preparing without surface (Media3 tolerates; frames reach the texture later)")
            diag("L3", "Surface Valid", "UNVERIFIED — gate timed out, surfaceTexture=${st != null} view=${tv?.width ?: 0}x${tv?.height ?: 0}")
            prepareAndPlay(p, link, startAtMs)
        }
    }

    private fun prepareAndPlay(p: ExoPlayer, link: PlayLink, startAtMs: Long) {
        // The player may have been released/rebuilt while the gate waited
        // (exit, or a new play) — never prepare a dead instance.
        if (player !== p) {
            EngineLogger.log("player", "prepare gate abandoned — player was released/rebuilt during wait")
            return
        }
        p.prepare()
        // (v1.0.22 ITEM 5) Re-apply the saved speed on every fresh
        // prepare: a new media source / rebuilt player starts at 1x,
        // so a server/audio/resolution re-play silently dropped the
        // user's chosen rate while the Speed label still showed it.
        // lastRate is 1f by default, so this is a no-op at normal speed.
        p.setPlaybackSpeed(lastRate)
        transitionTo(SurfaceLifecycle.PREPARED, "prepare()")
        diag("L5", "Player Prepared")
        // (v2.1.50 click/seek error) A seek the user made while this
        // play was still loading (surface wait / IDLE) was queued in
        // pendingSeekSec and never consumed here: it did nothing at
        // the time, then a later error recovery consumed the STALE
        // target and jumped there. The queued user seek wins over
        // the resume position, exactly once.
        val queuedSeekMs = (queuedSeekSec ?: pendingSeekSec)
            ?.let { (it * 1000).toLong().coerceAtLeast(0) }
        queuedSeekSec = null
        pendingSeekSec = null
        val effectiveStartMs = queuedSeekMs ?: startAtMs
        if (effectiveStartMs > 0) {
            // (v2.1.64 seek-restart) Arm the seek marker for the
            // start/resume position too: an error while buffering
            // there must recover at this position, not at whatever
            // positionMs() happens to hold.
            seekAwaitingPlaybackMs = effectiveStartMs
            seekAwaitingSinceMs = System.currentTimeMillis()
            lastPosMs = effectiveStartMs
            p.seekTo(effectiveStartMs)
        }
        p.play()
        armStallWatchdog()
        transitionTo(SurfaceLifecycle.PLAYING, "play()")
        lastPlaying = true
        pushState()
        // (v1.0.5 B3) Name the picked link in the play log line (URL +
        // type + quality) so the next failure names the link — V1.0.4's
        // PARSING_CONTAINER_UNSUPPORTED named no link at all.
        EngineLogger.log("player", "play ${link.source} ${link.qualityLabel} type=${link.type} url=${redactUrlForLog(link.url)}")
        // (v1.0.13 P2-B T1) Log PlayLink.url (token-redacted) at prepare, plus
        // the token age at ExoPlayer fetch time (never the token itself).
        EngineLogger.log("player", "prepare url=${redactUrlForLog(link.url)} source=${link.source}${tokenAgeSuffix(link.url)}")
        // (v1.0.6 M2) Log the selected video track at play time: a null
        // videoFormat here (or 0 track groups) means ExoPlayer has no
        // video track for this link yet — read with the listener lines.
        val vf = p.videoFormat
        EngineLogger.log("player", "play videoFormat=${vf?.sampleMimeType ?: "none"} ${vf?.width ?: 0}x${vf?.height ?: 0} trackGroups=${p.currentTracks.groups.size}")
        // (v1.0.7) Log the surface state at play time — this line was
        // missing from the V1.0.6 log, so whether a SurfaceTexture was
        // even available at play time was unknowable.
        val tv = textureView
        val tvVis = when (tv?.visibility) {
            View.VISIBLE -> "VISIBLE"
            View.GONE -> "GONE"
            View.INVISIBLE -> "INVISIBLE"
            else -> "null"
        }
        EngineLogger.log(
            "player",
            "play surfaceTexture=${tv?.surfaceTexture != null} " +
                "surfaceSize=${p.surfaceSize.width}x${p.surfaceSize.height} " +
                "textureView=${tv?.width ?: 0}x${tv?.height ?: 0} visibility=$tvVis",
        )
    }

    private fun buildMediaItem(
        link: PlayLink,
        mime: String?,
        subtitleText: String?,
        subtitleLang: String?,
        subtitleUrl: String?,
        // (v1.0.28 E-F6) Subtitle file already written off-main by the
        // caller (play / setSubtitleText); null = write here (legacy path).
        prewrittenSubFile: File? = null,
    ): MediaItem {
        // (v1.0.13 P2-B T1) Log PlayLink.url (token-redacted) at buildMediaItem.
        EngineLogger.log("player", "buildMediaItem url=${redactUrlForLog(link.url)} source=${link.source}")
        val builder = MediaItem.Builder().setUri(Uri.parse(link.url))
        if (mime != null) builder.setMimeType(mime)
        // (v2.1.87 playback audit) Live offset: without a live
        // configuration a live HLS/DASH stream starts at the very
        // edge of the window and rebuffers/behind-live-window
        // errors on any dip. 10 s target offset (ignored for VOD).
        if (link.type == ExtractorLinkType.M3U8 ||
            link.type == ExtractorLinkType.DASH
        ) {
            builder.setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder()
                    .setTargetOffsetMs(10_000)
                    .setMinOffsetMs(5_000)
                    .setMaxOffsetMs(30_000)
                    .build(),
            )
        }
        // (v2.1.72 SonyLIV) Name the DRM scheme on the item itself;
        // the session manager comes from mediaSourceFor.
        link.drm?.let { drm ->
            builder.setDrmConfiguration(
                MediaItem.DrmConfiguration.Builder(drm.uuid).apply {
                    if (!drm.licenseUrl.isNullOrBlank()) setLicenseUri(drm.licenseUrl)
                    setMultiSession(drm.key.isNullOrBlank())
                }.build(),
            )
        }
        if (subtitleText != null) {
            val subFile = prewrittenSubFile ?: writeSubtitleFile(subtitleText)
            if (subFile != null) {
                val subMime = if (subtitleText.trimStart().startsWith("WEBVTT")) {
                    MimeTypes.TEXT_VTT
                } else {
                    MimeTypes.APPLICATION_SUBRIP
                }
                builder.setSubtitleConfigurations(
                    listOf(
                        MediaItem.SubtitleConfiguration.Builder(Uri.fromFile(subFile))
                            .setMimeType(subMime)
                            .setLanguage(subtitleLang ?: "und")
                            .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                            .build(),
                    ),
                )
            }
        } else if (subtitleUrl != null) {
            val subMime = if (subtitleUrl.endsWith(".vtt", ignoreCase = true)) {
                MimeTypes.TEXT_VTT
            } else {
                MimeTypes.APPLICATION_SUBRIP
            }
            builder.setSubtitleConfigurations(
                listOf(
                    MediaItem.SubtitleConfiguration.Builder(Uri.parse(subtitleUrl))
                        .setMimeType(subMime)
                        .setLanguage(subtitleLang ?: "und")
                        .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                        .build(),
                ),
            )
        }
        return builder.build()
    }

    private fun writeSubtitleFile(text: String): File? {
        return try {
            val isVtt = text.trimStart().startsWith("WEBVTT")
            val f = File(context.cacheDir, if (isVtt) "zp-sub.vtt" else "zp-sub.srt")
            f.writeText(text)
            f
        } catch (e: Exception) {
            EngineLogger.log("player", "subtitle write failed")
            null
        }
    }

    /** (v1.0.22 B) Audio/subtitle inventories + in-play track selection. */
    // (v2.1.12) Short codec name for the Audio pill fallback chain:
    // a nameless audio track still has a codec, and "AAC" says more
    // than "—". sampleMimeType values look like "audio/mp4a-latm".
    // eac3 is checked before ac3 (it contains "ac3").
    private fun codecShortName(mime: String?): String? {
        if (mime.isNullOrBlank()) return null
        val m = mime.lowercase()
        return when {
            m.contains("eac3") -> "E-AC-3"
            m.contains("ac3") -> "AC-3"
            m.contains("mp4a") -> "AAC"
            m.contains("vorbis") -> "Vorbis"
            m.contains("opus") -> "Opus"
            m.contains("mpeg") -> "MP3"
            m.contains("dts") -> "DTS"
            m.contains("truehd") -> "TrueHD"
            m.contains("flac") -> "FLAC"
            m.contains("alac") -> "ALAC"
            m.contains("raw") -> "PCM"
            m.contains("ac4") -> "AC-4"
            else -> null
        }
    }

    private fun tracksSnapshotFrom(tracks: Tracks): JSONObject {
        val audio = JSONArray()
        val subs = JSONArray()
        val video = JSONArray()
        for (g in 0 until tracks.groups.size) {
            val group = tracks.groups[g]
            val isAudio = group.type == C.TRACK_TYPE_AUDIO
            val isText = group.type == C.TRACK_TYPE_TEXT
            val isVideo = group.type == C.TRACK_TYPE_VIDEO
            if (!isAudio && !isText && !isVideo) continue
            for (t in 0 until group.length) {
                val f = group.getTrackFormat(t)
                if (isVideo) {
                    // (v2.1.29 quality) Real video renditions for the
                    // player's resolution option (owner report
                    // 2026-12-16: no resolution option visible).
                    video.put(
                        JSONObject()
                            .put("id", "v:$g:$t")
                            .put("width", f.width)
                            .put("height", f.height)
                            .put("bitrate", f.bitrate)
                            .put("mime", f.sampleMimeType ?: JSONObject.NULL)
                            .put("supported", group.isTrackSupported(t))
                            .put("selected", group.isTrackSelected(t)),
                    )
                    continue
                }
                val entry = JSONObject()
                    .put("id", (if (isAudio) "a" else "s") + ":$g:$t")
                    .put("lang", f.language ?: JSONObject.NULL)
                    .put("label", f.label ?: JSONObject.NULL)
                    .put("mime", f.sampleMimeType ?: JSONObject.NULL)
                    .put("supported", group.isTrackSupported(t))
                    .put("selected", group.isTrackSelected(t))
                if (isAudio) {
                    codecShortName(f.sampleMimeType)?.let { entry.put("codec", it) }
                    audio.put(entry)
                } else subs.put(entry)
            }
        }
        return JSONObject().put("ready", true).put("audio", audio)
            .put("subtitles", subs).put("video", video)
    }

    fun tracksSnapshot(): JSONObject =
        lastTracksJson ?: JSONObject().put("ready", false).put("audio", JSONArray()).put("subtitles", JSONArray())

    /** Tri-state inventory check: true = a matching track is known; false = the known inventory contradicts the pick; null = no inventory yet (accept; the JS confirm loop arbitrates). */
    private fun trackKnown(trackId: String?, lang: String?, audio: Boolean): Boolean? {
        val snap = lastTracksJson ?: return null
        val arr = snap.optJSONArray(if (audio) "audio" else "subtitles") ?: return null
        for (i in 0 until arr.length()) {
            val e = arr.optJSONObject(i) ?: continue
            if (!trackId.isNullOrBlank() && e.optString("id") == trackId) return true
            if (trackId.isNullOrBlank() && !lang.isNullOrBlank() && e.optString("lang") == lang) return true
        }
        return false
    }

    fun setAudioTrack(trackId: String?, lang: String?): Boolean {
        if (trackKnown(trackId, lang, true) == false) {
            EngineLogger.log("player", "exo: audio track not in inventory trackId=$trackId lang=$lang")
            return false
        }
        val wantId = trackId?.takeIf { it.isNotBlank() }
        val wantLang = lang?.takeIf { it.isNotBlank() }
        mainHandler.post {
            // (v2.1.87) libmpv audio pick by language (alang); the
            // ExoPlayer track ids do not exist inside mpv.
            if (mpvActive) {
                val langNow = wantLang
                if (!langNow.isNullOrBlank()) {
                    try {
                        val aid = mpvTrackIdFor("audio", langNow)
                        if (aid != null) {
                            MPVLib.setPropertyInt("aid", aid)
                        } else {
                            MPVLib.setPropertyString("alang", langNow)
                        }
                        lastAudio = langNow
                        EngineLogger.log("player", "mpv: audio language set lang=$langNow aid=$aid")
                    } catch (e: Exception) {}
                } else {
                    EngineLogger.log("player", "mpv: audio track id pick has no mpv mapping trackId=$wantId")
                }
                return@post
            }
            val p = player ?: return@post
            val tracks = p.currentTracks
            var foundGroup: Tracks.Group? = null
            var foundG = -1
            var foundT = -1
            for (g in 0 until tracks.groups.size) {
                val group = tracks.groups[g]
                if (group.type != C.TRACK_TYPE_AUDIO) continue
                for (t in 0 until group.length) {
                    val f = group.getTrackFormat(t)
                    if ((wantId != null && "a:$g:$t" == wantId) || (wantId == null && wantLang != null && f.language == wantLang)) {
                        foundGroup = group; foundG = g; foundT = t; break
                    }
                }
                if (foundGroup != null) break
            }
            if (foundGroup == null) {
                EngineLogger.log("player", "exo: audio track not found at apply time trackId=$trackId lang=$lang")
                return@post
            }
            // (v2.1.84 codec audit) Never force an override onto a
            // track no renderer supports: it bypasses selector
            // eligibility and freezes/errors playback. The picker
            // snapshot now carries supported=false for such rows.
            if (!foundGroup.isTrackSupported(foundT)) {
                EngineLogger.log("player", "exo: audio track unsupported, override refused id=a:$foundG:$foundT mime=${foundGroup.getTrackFormat(foundT).sampleMimeType}")
                return@post
            }
            val fmt = foundGroup.getTrackFormat(foundT)
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(foundGroup.mediaTrackGroup, foundT))
                .setPreferredAudioLanguage(fmt.language)
                .build()
            lastAudio = fmt.language
            EngineLogger.log("player", "exo: audio track set id=a:$foundG:$foundT lang=${fmt.language}")
        }
        return true
    }

    /**
     * (v2.1.29 quality) Resolution pick from the player's Quality
     * panel, applied to the CURRENT stream: a real rendition id
     * ("v:g:t") pins that video track via override (+ max-size at its
     * height so the link cap cannot filter it out); blank id = Auto
     * (override cleared, adaptive selection back under the picked
     * link's own resolution cap).
     */
    fun setVideoTrack(trackId: String?): Boolean {
        val wantId = trackId?.takeIf { it.isNotBlank() }
        mainHandler.post {
            // (v2.1.87) A direct file in libmpv has its own single
            // rendition; there is no adaptive ladder to pin.
            if (mpvActive) {
                EngineLogger.log("player", "mpv: quality is the file's own rendition trackId=$wantId")
                return@post
            }
            val p = player ?: return@post
            if (wantId == null) {
                val capH = currentLink?.let { resolutionHeightFor(it.qualityLabel) } ?: 0
                val builder = p.trackSelectionParameters.buildUpon()
                    .clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                if (capH > 0) builder.setMaxVideoSize(Int.MAX_VALUE, capH)
                else builder.setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE)
                p.trackSelectionParameters = builder.build()
                EngineLogger.log("player", "exo: video quality Auto (cap=${capH}p)")
                return@post
            }
            val tracks = p.currentTracks
            var foundGroup: Tracks.Group? = null
            var foundG = -1
            var foundT = -1
            for (g in 0 until tracks.groups.size) {
                val group = tracks.groups[g]
                if (group.type != C.TRACK_TYPE_VIDEO) continue
                for (t in 0 until group.length) {
                    if ("v:$g:$t" == wantId) {
                        foundGroup = group; foundG = g; foundT = t; break
                    }
                }
                if (foundGroup != null) break
            }
            if (foundGroup == null) {
                EngineLogger.log("player", "exo: video track not found at apply time trackId=$trackId")
                return@post
            }
            if (!foundGroup.isTrackSupported(foundT)) {
                EngineLogger.log("player", "exo: video track unsupported, override refused id=v:$foundG:$foundT mime=${foundGroup.getTrackFormat(foundT).sampleMimeType}")
                return@post
            }
            val fmt = foundGroup.getTrackFormat(foundT)
            val builder = p.trackSelectionParameters.buildUpon()
                .setOverrideForType(TrackSelectionOverride(foundGroup.mediaTrackGroup, foundT))
            if (fmt.height > 0) builder.setMaxVideoSize(Int.MAX_VALUE, fmt.height)
            p.trackSelectionParameters = builder.build()
            if (fmt.height > 0) lastQuality = "${fmt.height}p"
            EngineLogger.log(
                "player",
                "exo: video track set id=v:$foundG:$foundT ${fmt.width}x${fmt.height} bitrate=${fmt.bitrate}",
            )
        }
        return true
    }

    fun setSubtitleTrack(trackId: String?, lang: String?): Boolean {
        if (trackKnown(trackId, lang, false) == false) {
            EngineLogger.log("player", "exo: subtitle track not in inventory trackId=$trackId lang=$lang")
            return false
        }
        val wantId = trackId?.takeIf { it.isNotBlank() }
        val wantLang = lang?.takeIf { it.isNotBlank() }
        mainHandler.post {
            if (mpvActive) {
                val langNow = wantLang
                if (!langNow.isNullOrBlank()) {
                    try {
                        val sid = mpvTrackIdFor("sub", langNow)
                        if (sid != null) {
                            MPVLib.setPropertyInt("sid", sid)
                        } else {
                            MPVLib.setPropertyString("slang", langNow)
                        }
                        currentSubtitleLang = langNow
                        EngineLogger.log("player", "mpv: subtitle language set lang=$langNow sid=$sid")
                    } catch (e: Exception) {}
                } else {
                    EngineLogger.log("player", "mpv: subtitle track id pick has no mpv mapping trackId=$wantId")
                }
                return@post
            }
            val p = player ?: return@post
            val tracks = p.currentTracks
            var foundGroup: Tracks.Group? = null
            var foundG = -1
            var foundT = -1
            for (g in 0 until tracks.groups.size) {
                val group = tracks.groups[g]
                if (group.type != C.TRACK_TYPE_TEXT) continue
                for (t in 0 until group.length) {
                    val f = group.getTrackFormat(t)
                    if ((wantId != null && "s:$g:$t" == wantId) || (wantId == null && wantLang != null && f.language == wantLang)) {
                        foundGroup = group; foundG = g; foundT = t; break
                    }
                }
                if (foundGroup != null) break
            }
            if (foundGroup == null) {
                EngineLogger.log("player", "exo: subtitle track not found at apply time trackId=$trackId lang=$lang")
                return@post
            }
            val fmt = foundGroup.getTrackFormat(foundT)
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                .setOverrideForType(TrackSelectionOverride(foundGroup.mediaTrackGroup, foundT))
                .setPreferredTextLanguage(fmt.language)
                .build()
            currentSubtitleLang = fmt.language
            EngineLogger.log("player", "exo: subtitle track set id=s:$foundG:$foundT lang=${fmt.language}")
        }
        return true
    }

    /** (v1.0.22 B) Attach a provider subtitle URL to the current item, keeping position (mirror of setSubtitleText). */
    fun setSubtitleUrl(url: String?, lang: String?) {
        mainHandler.post {
            // (v2.1.87) libmpv subtitle attach, same position.
            if (mpvActive) {
                currentSubtitleText = null
                currentSubtitleUrl = url
                currentSubtitleLang = lang
                try {
                    MPVLib.command(arrayOf("sub-remove"))
                    if (!url.isNullOrBlank()) {
                        MPVLib.command(arrayOf("sub-add", url, "select"))
                    }
                } catch (e: Exception) {
                    EngineLogger.log("player", "mpv setSubtitleUrl failed ${e.javaClass.simpleName}")
                }
                return@post
            }
            val p = player ?: return@post
            val link = currentLink ?: return@post
            // (v1.0.28 E-F3) Dedupe: same URL + language already active.
            if (url == currentSubtitleUrl && lang == currentSubtitleLang && currentSubtitleText == null) return@post
            currentSubtitleText = null
            currentSubtitleUrl = url
            currentSubtitleLang = lang
            val pos = p.currentPosition
            // (v2.1.50) playWhenReady, not isPlaying: a buffering
            // stream (isPlaying=false) must resume after the rebuild,
            // not stay paused behind the click.
            val wasPlaying = p.playWhenReady
            val item = buildMediaItem(link, mimeOf(link), null, lang, url)
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build()
            rebuildAndResume(p, link, item, pos, wasPlaying)
        }
    }

    /** (v1.0.22 B) Off: clear any attached external subtitle AND disable the manifest's embedded text tracks, so nothing can re-appear. */
    fun setSubtitleOff() {
        mainHandler.post {
            if (mpvActive) {
                currentSubtitleText = null
                currentSubtitleUrl = null
                currentSubtitleLang = null
                onEvent("subtitleCues", JSONObject().put("text", ""))
                try {
                    MPVLib.setPropertyString("sid", "no")
                } catch (e: Exception) {}
                return@post
            }
            val p = player ?: return@post
            // (v1.0.28 E-F3) Already off (no external subtitle and the
            // text track already disabled): nothing to do — the old
            // code still re-assigned the track parameters every tap.
            if (currentSubtitleText == null && currentSubtitleUrl == null &&
                p.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
            ) return@post
            val hadExternal = currentSubtitleText != null || currentSubtitleUrl != null
            currentSubtitleText = null
            currentSubtitleUrl = null
            currentSubtitleLang = null
            onEvent("subtitleCues", JSONObject().put("text", ""))
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
            if (hadExternal) {
                val link = currentLink ?: return@post
                val pos = p.currentPosition
                val wasPlaying = p.playWhenReady
                rebuildAndResume(p, link, buildMediaItem(link, mimeOf(link), null, null, null), pos, wasPlaying)
            }
        }
    }

    /** Attach downloaded subtitle text to the current item, keeping position. */
    fun setSubtitleText(text: String?, lang: String?) {
        // (v1.0.28 E-F6) Write the temp file on the calling (bridge IO)
        // thread, not the main thread.
        val prewritten = if (text != null) writeSubtitleFile(text) else null
        mainHandler.post {
            if (mpvActive) {
                currentSubtitleText = text
                currentSubtitleUrl = null
                currentSubtitleLang = lang
                try {
                    MPVLib.command(arrayOf("sub-remove"))
                    if (prewritten != null) {
                        MPVLib.command(
                            arrayOf(
                                "sub-add",
                                prewritten.absolutePath,
                                "select",
                            ),
                        )
                    }
                } catch (e: Exception) {
                    EngineLogger.log("player", "mpv setSubtitleText failed ${e.javaClass.simpleName}")
                }
                return@post
            }
            val p = player ?: return@post
            val link = currentLink ?: return@post
            // (v1.0.28 E-F3) Dedupe: re-selecting the already-active
            // subtitle must not re-fetch the manifest + re-buffer.
            if (text == currentSubtitleText && lang == currentSubtitleLang && currentSubtitleUrl == null) return@post
            currentSubtitleText = text
            currentSubtitleUrl = null
            currentSubtitleLang = lang
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).build()
            val pos = p.currentPosition
            val wasPlaying = p.playWhenReady
            val item = buildMediaItem(link, mimeOf(link), text, lang, null, prewritten)
            rebuildAndResume(p, link, item, pos, wasPlaying)
        }
    }

    /** (v1.0.22 ITEM 6) Height in pixels for a qualityLabel, 0 when unknown. */
    private fun resolutionHeightFor(label: String): Int = when (label) {
        "4K" -> 2160
        "2K" -> 1440
        else -> label.removeSuffix("p").toIntOrNull() ?: 0
    }

    // (v2.1.87 playback audit) VIDEO links carried a null mime, so
    // Media3 sniffed the container from bytes/headers alone and
    // mislabelled direct files failed where CloudStream (which
    // names VIDEO_MP4) played. Name the container from the URL
    // extension, VIDEO_MP4 as the direct-file default.
    private fun mimeOf(link: PlayLink): String? = when (link.type) {
        ExtractorLinkType.M3U8 -> MimeTypes.APPLICATION_M3U8
        ExtractorLinkType.DASH -> MimeTypes.APPLICATION_MPD
        ExtractorLinkType.VIDEO -> {
            val path = link.url.substringBefore('?').substringBefore('#')
                .lowercase()
            when {
                path.endsWith(".mkv") -> MimeTypes.VIDEO_MATROSKA
                path.endsWith(".webm") -> MimeTypes.VIDEO_WEBM
                path.endsWith(".avi") -> MimeTypes.VIDEO_AVI
                path.endsWith(".mov") -> MimeTypes.VIDEO_QUICKTIME
                path.endsWith(".ts") -> MimeTypes.VIDEO_MP2T
                path.endsWith(".flv") -> MimeTypes.VIDEO_FLV
                else -> MimeTypes.VIDEO_MP4
            }
        }
        else -> null
    }

    // ----------------------------------------------------------------
    // (v2.1.87 owner order) libmpv FALLBACK engine.
    //
    // ExoPlayer stays primary (DRM, HLS, DASH, adaptive quality).
    // When ExoPlayer cannot decode or cannot advance a NON-DRM link
    // (decoder error, unsupported container/codec, stall watchdog,
    // READY-frozen position, malformed container), the SAME link at
    // the SAME position with the SAME headers/referer/UA/subtitle
    // switches to libmpv, rendering into the same TextureView.
    // State is mapped into the existing last* fields + pushState()
    // shape, so the player UI is unchanged. If libmpv also fails,
    // the failure routes into the existing engine recovery (next
    // mirror), exactly like an ExoPlayer error. Native load failure
    // is honest: the switch declines and normal recovery runs.
    // One mpv attempt per link URL per play() — never a loop.
    // ----------------------------------------------------------------
    @Volatile private var mpvActive = false
    private var mpvCreated = false
    private var mpvSurface: android.view.Surface? = null
    @Volatile private var mpvPlayWhenReady = false
    @Volatile private var mpvLoaded = false
    @Volatile private var mpvFirstFrame = false
    private var mpvStartedAtMs = 0L
    private var mpvLastProgressAtMs = 0L
    private var mpvLastPosMs = -1L
    private var mpvLastBufferedMs = -1L
    private var mpvStartPosMs = 0L
    private var mpvPendingSubtitle = false
    private val mpvTriedUrls = mutableSetOf<String>()

    private val mpvObserver = object : MPVLib.EventObserver {
        override fun eventProperty(property: String, value: Long) {}
        override fun eventProperty(property: String, value: Double) {}
        override fun eventProperty(property: String, value: Boolean) {}
        override fun eventProperty(property: String, value: String) {}
        override fun eventProperty(property: String) {}
        override fun event(eventId: Int) {
            // mpv events arrive on mpv's thread: hop to main for
            // every state change.
            mainHandler.post {
                if (!mpvActive) return@post
                when (eventId) {
                    MPVLib.MPV_EVENT_FILE_LOADED -> onMpvFileLoaded()
                    MPVLib.MPV_EVENT_PLAYBACK_RESTART -> {
                        if (mpvLoaded) emitMpvFirstFrame()
                    }
                    MPVLib.MPV_EVENT_VIDEO_RECONFIG -> {
                        val w = try {
                            MPVLib.getPropertyInt("width") ?: 0
                        } catch (e: Exception) { 0 }
                        val h = try {
                            MPVLib.getPropertyInt("height") ?: 0
                        } catch (e: Exception) { 0 }
                        if (w > 0 && h > 0) {
                            lastVideoW = w
                            lastVideoH = h
                            applyAspectTransform()
                            pushState()
                        }
                    }
                    MPVLib.MPV_EVENT_END_FILE -> {
                        val eof = try {
                            MPVLib.getPropertyBoolean("eof-reached") ?: false
                        } catch (e: Exception) { false }
                        val nearEnd = lastDurMs > 0 &&
                            lastPosMs >= lastDurMs - 2_000
                        if (eof || nearEnd) {
                            lastPlaying = false
                            lastBuffering = false
                            onPlayingChanged(false)
                            onEvent(
                                "playerEnded",
                                JSONObject().put("source", lastSource),
                            )
                            pushState()
                        } else {
                            failMpvToRecovery("end-file before end of stream")
                        }
                    }
                    MPVLib.MPV_EVENT_SHUTDOWN -> {
                        failMpvToRecovery("mpv shutdown")
                    }
                }
            }
        }
    }

    private fun onMpvFileLoaded() {
        if (!mpvActive) return
        mpvLoaded = true
        mpvLastProgressAtMs = android.os.SystemClock.elapsedRealtime()
        val durSec = try {
            MPVLib.getPropertyDouble("duration")
        } catch (e: Exception) { null }
        if (durSec != null && durSec > 0) {
            lastDurMs = (durSec * 1000).toLong()
        }
        try {
            MPVLib.setPropertyDouble("speed", lastRate.toDouble())
            MPVLib.setPropertyBoolean("pause", !mpvPlayWhenReady)
            if (mpvStartPosMs > 0) {
                MPVLib.command(
                    arrayOf(
                        "seek",
                        (mpvStartPosMs / 1000.0).toString(),
                        "absolute",
                    ),
                )
            }
        } catch (e: Exception) {
            EngineLogger.log("player", "mpv file-loaded setup failed ${e.javaClass.simpleName}")
        }
        if (mpvPendingSubtitle) {
            mpvPendingSubtitle = false
            attachMpvSubtitle()
        }
        lastBuffering = mpvPlayWhenReady
        EngineLogger.log(
            "player",
            "mpv file loaded durMs=$lastDurMs startPosMs=$mpvStartPosMs",
        )
        pushState()
    }

    private fun attachMpvSubtitle() {
        try {
            val url = currentSubtitleUrl
            val text = currentSubtitleText
            when {
                !url.isNullOrBlank() ->
                    MPVLib.command(arrayOf("sub-add", url, "select"))
                !text.isNullOrBlank() -> {
                    val f = writeSubtitleFile(text)
                    if (f != null) {
                        MPVLib.command(
                            arrayOf("sub-add", f.absolutePath, "select"),
                        )
                    }
                }
            }
        } catch (e: Exception) {
            EngineLogger.log("player", "mpv subtitle attach failed ${e.javaClass.simpleName}")
        }
    }

    private fun emitMpvFirstFrame() {
        if (!mpvActive || mpvFirstFrame) return
        mpvFirstFrame = true
        awaitingFirstFrame = false
        textureView?.visibility = View.VISIBLE
        EngineLogger.log("player", "mpv first frame (playback-restart)")
        onEvent("playerFirstFrame", JSONObject())
    }

    /** Create + initialise libmpv once. False (honest) when the
     *  native libraries cannot load on this device. */
    private fun ensureMpv(): Boolean {
        if (mpvCreated) return true
        return try {
            MPVLib.create(context.applicationContext)
            // Options that must exist before init. keepaspect=no:
            // the TextureView transform owns aspect (same model as
            // ExoPlayer), mpv fills the surface.
            val options = listOf(
                "config" to "no",
                "terminal" to "no",
                "osc" to "no",
                "input-default-bindings" to "no",
                "load-scripts" to "no",
                "ytdl" to "no",
                "vo" to "gpu",
                "gpu-context" to "android",
                "gpu-api" to "opengl",
                "opengl-es" to "yes",
                "hwdec" to "mediacodec-copy",
                "ao" to "audiotrack",
                "keepaspect" to "no",
                "cache" to "yes",
                "demuxer-max-bytes" to "64MiB",
                "demuxer-readahead-secs" to "30",
                "network-timeout" to "30",
                "hr-seek" to "yes",
                "force-seekable" to "yes",
                "sub-auto" to "no",
                "tls-verify" to "yes",
            )
            for ((k, v) in options) {
                val rc = MPVLib.setOptionString(k, v)
                if (rc < 0) {
                    EngineLogger.log("player", "mpv option $k=$v rejected rc=$rc")
                }
            }
            MPVLib.init()
            MPVLib.addObserver(mpvObserver)
            mpvCreated = true
            EngineLogger.log("player", "mpv engine created (libmpv fallback)")
            true
        } catch (t: Throwable) {
            EngineLogger.log(
                "player",
                "mpv native load failed ${t.javaClass.simpleName}: ${t.message}",
            )
            mpvCreated = false
            false
        }
    }

    /**
     * Switch the current link to libmpv. Main thread only.
     * Returns false when ineligible/unavailable — the caller then
     * runs the normal engine recovery, unchanged.
     */
    private fun trySwitchToMpv(
        reason: PlaybackErrorClass,
        posMs: Long,
        playWhenReady: Boolean,
    ): Boolean {
        val link = currentLink ?: return false
        if (mpvActive || link.drm != null) return false
        if (link.url in mpvTriedUrls) return false
        if (link.isLocalFile && !link.url.startsWith("file://")) return false
        val tv = textureView ?: return false
        val st = tv.surfaceTexture ?: return false
        if (!ensureMpv()) return false
        mpvTriedUrls.add(link.url)
        return try {
            // ExoPlayer releases the surface first; it stays alive
            // for the next play()/recovery (texture re-attached
            // there), it just stops owning this frame.
            try { player?.pause() } catch (e: Exception) {}
            try { player?.setVideoTextureView(null) } catch (e: Exception) {}
            val surface = android.view.Surface(st)
            mpvSurface = surface
            MPVLib.attachSurface(surface)
            // Same headers/referer/UA as the ExoPlayer path; the
            // provider UA wins here too. A provider video
            // interceptor cannot run inside mpv's own HTTP stack —
            // headers still apply, and that limit is logged.
            val headers = ZaynHeaderManager.headersForPlayLink(link)
            val providerUa = headers.entries.firstOrNull {
                it.key.equals("user-agent", ignoreCase = true)
            }?.value
            val referer = link.referer.ifBlank {
                headers.entries.firstOrNull {
                    it.key.equals("referer", ignoreCase = true)
                }?.value ?: ""
            }
            val uaRc = MPVLib.setOptionString(
                "user-agent", providerUa ?: USER_AGENT,
            )
            val refRc = if (referer.isNotBlank()) {
                MPVLib.setOptionString("referrer", referer)
            } else {
                0
            }
            EngineLogger.log(
                "player",
                "mpv options user-agent rc=$uaRc referrer rc=$refRc headerFields=${headers.size}",
            )
            val headerFields = headers.entries
                .filter {
                    !it.key.equals("user-agent", ignoreCase = true) &&
                        !it.key.equals("referer", ignoreCase = true)
                }
                .map { "${it.key}: ${it.value}" }
            if (headerFields.isNotEmpty()) {
                // mpv list-option escaping: %<len>%<entry> per item,
                // so commas inside values (Cookie) survive.
                MPVLib.setOptionString(
                    "http-header-fields",
                    headerFields.joinToString(",") { "%${it.length}%$it" },
                )
            }
            if (link.videoInterceptor != null) {
                EngineLogger.log(
                    "player",
                    "mpv switch: provider video interceptor cannot run in mpv HTTP; headers applied",
                )
            }
            currentSubtitleLang?.takeIf { it.isNotBlank() }?.let {
                try { MPVLib.setPropertyString("slang", it) } catch (e: Exception) {}
            }
            mpvActive = true
            mpvLoaded = false
            mpvFirstFrame = false
            mpvPlayWhenReady = playWhenReady
            mpvStartPosMs = posMs.coerceAtLeast(0)
            mpvStartedAtMs = android.os.SystemClock.elapsedRealtime()
            mpvLastProgressAtMs = mpvStartedAtMs
            mpvLastPosMs = -1L
            mpvLastBufferedMs = -1L
            mpvPendingSubtitle =
                currentSubtitleUrl != null || currentSubtitleText != null
            awaitingFirstFrame = true
            tv.visibility = View.INVISIBLE
            lastPlaying = false
            lastBuffering = true
            lastPosMs = mpvStartPosMs
            val mpvUrl = if (link.url.startsWith("file://")) {
                Uri.parse(link.url).path ?: link.url
            } else {
                link.url
            }
            MPVLib.command(arrayOf("loadfile", mpvUrl, "replace"))
            EngineLogger.log(
                "player",
                "engine switch exo->mpv reason=$reason posMs=$mpvStartPosMs " +
                    "source=${link.source} url=${redactUrlForLog(link.url)}",
            )
            armStallWatchdog()
            startTicker()
            pushState()
            true
        } catch (t: Throwable) {
            EngineLogger.log(
                "player",
                "mpv switch failed ${t.javaClass.simpleName}: ${t.message}",
            )
            stopMpv(reattachExo = true)
            false
        }
    }

    /** Stop libmpv playback and release its surface. The engine
     *  itself stays created for the next switch (destroyed only
     *  in releaseNow). Main thread only. */
    private fun stopMpv(reattachExo: Boolean) {
        if (!mpvActive && mpvSurface == null) return
        val wasActive = mpvActive
        mpvActive = false
        mpvLoaded = false
        mpvFirstFrame = false
        mpvPlayWhenReady = false
        if (mpvCreated) {
            try { MPVLib.command(arrayOf("stop")) } catch (e: Exception) {}
            try { MPVLib.detachSurface() } catch (e: Exception) {}
        }
        try { mpvSurface?.release() } catch (e: Exception) {}
        mpvSurface = null
        if (wasActive) {
            EngineLogger.log("player", "mpv stopped")
        }
        if (reattachExo) {
            textureView?.let { tv ->
                try { player?.setVideoTextureView(tv) } catch (e: Exception) {}
            }
        }
    }

    /** libmpv failed too: hand the failure to the existing engine
     *  recovery (next mirror / fresh resolve), or surface the
     *  honest error when recovery is exhausted. Main thread. */
    private fun failMpvToRecovery(reason: String) {
        if (!mpvActive) return
        val posMs = lastPosMs
        EngineLogger.log(
            "player",
            "mpv failed ($reason) posMs=$posMs uri=${redactUrlForLog(currentLink?.url)} — engine recovery",
        )
        lastPlayWhenReady = mpvPlayWhenReady
        lastErrorClass = PlaybackErrorClass.DECODE_ERROR
        stopMpv(reattachExo = true)
        val synthetic = PlaybackException(
            "libmpv fallback failed: $reason",
            RuntimeException("libmpv: $reason"),
            PlaybackException.ERROR_CODE_DECODING_FAILED,
        )
        val retrying = try {
            onPlaybackError?.invoke(synthetic) ?: false
        } catch (e: Exception) {
            false
        }
        if (retrying) {
            lastPlaying = false
            lastBuffering = true
            pushState()
            return
        }
        disarmStallWatchdog()
        stopTicker()
        lastPlaying = false
        lastBuffering = false
        onPlayingChanged(false)
        onEvent(
            "playerError",
            JSONObject()
                .put("code", "playback_error")
                .put("message", "Video could not be played")
                .put("errorClass", "DECODE_ERROR")
                .put("retryable", true),
        )
        pushState()
    }

    /** Poll libmpv into the shared last* state (ticker + watchdog).
     *  Main thread only. */
    private fun pollMpv() {
        if (!mpvActive) return
        try {
            MPVLib.getPropertyDouble("time-pos")?.let {
                if (it >= 0) lastPosMs = (it * 1000).toLong()
            }
            MPVLib.getPropertyDouble("duration")?.let {
                if (it > 0) lastDurMs = (it * 1000).toLong()
            }
            MPVLib.getPropertyDouble("demuxer-cache-time")?.let {
                if (it >= 0) lastBufferedMs = (it * 1000).toLong()
            }
            val paused = MPVLib.getPropertyBoolean("pause") ?: !mpvPlayWhenReady
            val pausedForCache =
                MPVLib.getPropertyBoolean("paused-for-cache") ?: false
            val playing = mpvLoaded && mpvPlayWhenReady &&
                !paused && !pausedForCache
            if (playing != lastPlaying) {
                lastPlaying = playing
                onPlayingChanged(playing)
            }
            lastBuffering = mpvPlayWhenReady && (!mpvLoaded || pausedForCache)
            // First-frame fallback when PLAYBACK_RESTART is missed:
            // position genuinely advancing past the start point.
            if (mpvLoaded && !mpvFirstFrame &&
                lastPosMs > mpvStartPosMs + 500
            ) {
                emitMpvFirstFrame()
            }
        } catch (e: Exception) {
            EngineLogger.log("player", "mpv poll failed ${e.javaClass.simpleName}")
        }
    }

    /** (v2.1.87) mpv track id for a language, from the real
     *  track-list property (JSON in current libmpv). Null when
     *  the property is not JSON or no track matches — the caller
     *  then sets alang/slang, which applies to the next file. */
    private fun mpvTrackIdFor(type: String, lang: String): Int? {
        return try {
            val raw = MPVLib.getPropertyString("track-list") ?: return null
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i) ?: continue
                if (t.optString("type") == type &&
                    t.optString("lang").equals(lang, ignoreCase = true)
                ) {
                    return t.optInt("id", -1).takeIf { it >= 0 }
                }
            }
            null
        } catch (e: Exception) {
            null
        }
    }

    /** libmpv stall check, driven by the same 2 s watchdog.
     *  Main thread only. */
    private fun checkMpvStall() {
        if (!mpvActive) return
        if (!mpvPlayWhenReady) {
            mpvLastProgressAtMs = android.os.SystemClock.elapsedRealtime()
            return
        }
        pollMpv()
        val now = android.os.SystemClock.elapsedRealtime()
        if (lastPosMs > mpvLastPosMs + 500 ||
            lastBufferedMs > mpvLastBufferedMs + 500
        ) {
            mpvLastPosMs = maxOf(mpvLastPosMs, lastPosMs)
            mpvLastBufferedMs = maxOf(mpvLastBufferedMs, lastBufferedMs)
            mpvLastProgressAtMs = now
            return
        }
        val thresholdMs = if (!mpvLoaded) 15_000L else 12_000L
        if (now - mpvLastProgressAtMs >= thresholdMs) {
            failMpvToRecovery(
                if (!mpvLoaded) "load timeout ${thresholdMs / 1000}s"
                else "position frozen ${thresholdMs / 1000}s",
            )
        }
    }

    /** Player controls from the bridge. value is seconds / rate / 0..1 volume. */
    fun control(action: String, value: Double?): JSONObject {
        // (v1.0.13 P6-C) Dead-session guard (INVESTIGATION-4 §7.3): seek /
        // resume on a player with no loaded media is a silent no-op that
        // returns a stale cached snapshot — refuse it with an error
        // snapshot instead of the silent ok.
        if ((action == "seek" || action == "resume") && !hasActiveMedia() &&
            currentLink == null
        ) {
            EngineLogger.log("player", "control $action rejected — no active media (playback_error)")
            return errorStateSnapshot()
        }
        // (v1.0.12 §10) Volume/seek coalescing (last-write-wins): keep only
        // the latest pending value and post at most one runnable — rapid
        // pointermove/input events collapse instead of queueing a runnable
        // each. No native delay: the JS 250 ms seek debounce / 100 ms
        // volume throttle is the single debounce point.
        if (action == "volume" || action == "seek") {
            if (action == "volume") pendingVolume = (value ?: 1.0).toFloat().coerceIn(0f, 1f)
            else pendingSeekSec = value ?: 0.0
            if (!controlCoalescePosted) {
                controlCoalescePosted = true
                mainHandler.post(controlCoalesceRunnable)
            }
            return stateSnapshot()
        }
        mainHandler.post {
            val p = player
            // (v1.0.13 P6-C) The media can die between control() and this
            // posted run — re-check before issuing seek/resume.
            if ((action == "seek" || action == "resume") && !hasActiveMedia() &&
                currentLink == null
            ) {
                EngineLogger.log("player", "control $action rejected — no active media (playback_error)")
                return@post
            }
            try {
            // (v2.1.87) Controls drive whichever engine is active.
            // Volume/mute stay system-volume (mpv gain stays 100).
            if (mpvActive) {
                when (action) {
                    "pause" -> {
                        mpvPlayWhenReady = false
                        MPVLib.setPropertyBoolean("pause", true)
                        lastPlaying = false
                        onPlayingChanged(false)
                    }
                    "resume" -> {
                        mpvPlayWhenReady = true
                        MPVLib.setPropertyBoolean("pause", false)
                        armStallWatchdog()
                    }
                    "toggle" -> {
                        val wantPlay = !mpvPlayWhenReady
                        mpvPlayWhenReady = wantPlay
                        MPVLib.setPropertyBoolean("pause", !wantPlay)
                        if (!wantPlay) {
                            lastPlaying = false
                            onPlayingChanged(false)
                        } else {
                            armStallWatchdog()
                        }
                    }
                    "seek" -> {
                        val target = ((value ?: 0.0) * 1000).toLong()
                            .coerceAtLeast(0)
                        val clamped = if (lastDurMs > 0) {
                            target.coerceAtMost(lastDurMs)
                        } else {
                            target
                        }
                        seekAwaitingPlaybackMs = clamped
                        seekAwaitingSinceMs = System.currentTimeMillis()
                        lastPosMs = clamped
                        mpvLastPosMs = -1L
                        mpvLastProgressAtMs =
                            android.os.SystemClock.elapsedRealtime()
                        MPVLib.command(
                            arrayOf(
                                "seek",
                                (clamped / 1000.0).toString(),
                                "absolute",
                            ),
                        )
                    }
                    "rate" -> {
                        val r = (value ?: 1.0).toFloat().coerceIn(0.25f, 4f)
                        MPVLib.setPropertyDouble("speed", r.toDouble())
                        lastRate = r
                    }
                    "volume" -> {
                        val v = (value ?: 1.0).toFloat().coerceIn(0f, 1f)
                        lastVolume = applySystemVolume(v)
                        muted = lastVolume <= 0f
                    }
                    "mute" -> {
                        val wantMute = when (value) {
                            null -> !muted
                            else -> value >= 1.0
                        }
                        if (wantMute) {
                            if (!muted) preMuteVolume = lastVolume
                            muted = true
                            lastVolume = applySystemVolume(0f)
                        } else {
                            muted = false
                            lastVolume = applySystemVolume(preMuteVolume)
                        }
                    }
                }
                pollMpv()
                pushState()
                return@post
            }
            when (action) {
                "pause" -> p?.pause()
                "resume" -> p?.play()
                "toggle" -> if (p?.isPlaying == true) p.pause() else p?.play()
                "seek" -> {
                    val target = ((value ?: 0.0) * 1000).toLong()
                    val dur = p?.duration ?: 0L
                    val clamped = target.coerceIn(0, if (dur > 0) dur else target)
                    seekAwaitingPlaybackMs = clamped
                    seekAwaitingSinceMs = System.currentTimeMillis()
                    // (v2.1.64 seek-restart) Never seekTo() a
                    // non-seekable window: Media3 lands it on the
                    // default position (0). Queue for seekable.
                    if (p != null && !p.isCurrentMediaItemSeekable &&
                        lastPlaybackState != Player.STATE_ENDED
                    ) {
                        queueSeekSec(clamped / 1000.0)
                        EngineLogger.log("player", "control seek queued — timeline not seekable targetMs=$clamped")
                    } else {
                        lastPosMs = clamped
                        p?.seekTo(clamped)
                    }
                }
                "rate" -> {
                    val r = (value ?: 1.0).toFloat().coerceIn(0.25f, 4f)
                    p?.setPlaybackSpeed(r)
                    lastRate = r
                }
                "volume" -> {
                    val v = (value ?: 1.0).toFloat().coerceIn(0f, 1f)
                    lastVolume = applySystemVolume(v)
                    muted = lastVolume <= 0f
                    p?.volume = 1f
                }
                "mute" -> {
                    // value >= 1 mutes, value 0 unmutes; null toggles (old behaviour).
                    val wantMute = when (value) {
                        null -> !muted
                        else -> value >= 1.0
                    }
                    if (wantMute) {
                        if (!muted) preMuteVolume = lastVolume
                        muted = true
                        lastVolume = applySystemVolume(0f)
                        p?.volume = 1f
                    } else {
                        muted = false
                        lastVolume = applySystemVolume(preMuteVolume)
                        p?.volume = 1f
                    }
                }
            }
            if (p != null) {
                lastPosMs = p.currentPosition.coerceAtLeast(0)
                lastDurMs = p.duration.takeIf { it > 0 } ?: lastDurMs
                lastPlaying = p.isPlaying
            }
            pushState()
            } catch (e: Exception) {
                // (v1.0.14 SEEK-TRACE §4a.3) Same parity as the coalesced
                // runnable: a control failure must not crash the main
                // thread, and is not a dead session.
                EngineLogger.log("player", "control $action failed ${e.javaClass.simpleName}: ${e.message}")
            }
        }
        // The posted block runs on main almost immediately; return the
        // last cached snapshot (the next playerState event carries the
        // fresh numbers). Never block the bridge thread on the main thread.
        return stateSnapshot()
    }

    fun stateSnapshot(): JSONObject = JSONObject()
        .put("playing", lastPlaying)
        .put(
            "playWhenReady",
            if (mpvActive) mpvPlayWhenReady
            else player?.playWhenReady ?: lastPlayWhenReady,
        )
        .put("engine", if (mpvActive) "mpv" else "exo")
        .put("buffering", lastBuffering)
        .put("posSec", (lastPosMs / 1000).toInt())
        .put("durSec", (lastDurMs / 1000).toInt())
        .put("bufferedSec", (lastBufferedMs / 1000).toInt())
        .put("rate", lastRate.toDouble())
        .put("volume", lastVolume.toDouble())
        .put("videoW", lastVideoW)
        .put("videoH", lastVideoH)
        .put("muted", muted)
        .put("qualityLabel", lastQuality)
        .put("source", lastSource)
        .put("audio", lastAudio ?: JSONObject.NULL)

    /** (v1.0.13 P6-C) The state snapshot with a playback_error marker, so a
     * refused control is distinguishable from a stale ok snapshot. */
    private fun errorStateSnapshot(): JSONObject = stateSnapshot()
        .put("error", "playback_error")
        .put("errorClass", lastErrorClass?.name ?: "OTHER")

    private fun pushState() {
        lastPushStateMs = System.currentTimeMillis()
        onEvent("playerState", stateSnapshot())
    }

    // (v1.0.12 §10) Applies the latest coalesced volume/seek (see
    // control()). Volume-only controls skip pushState() when the last one
    // was <500 ms ago — the 1 s ticker delivers the fresh state anyway.
    private val controlCoalesceRunnable = object : Runnable {
        override fun run() {
            // (v1.0.14 SEEK-TRACE §4a.3) A throwing seekTo here used to be
            // an uncaught main-thread exception (app crash, not a toast) —
            // parity with MP, whose runnable is try-caught. A failed seek
            // on a live session is a control failure, NOT a dead session:
            // never set playbackFailed / latch here.
            try {
            controlCoalescePosted = false
            // (v2.1.87) Coalesced seek/volume on libmpv.
            if (mpvActive) {
                pendingVolume?.let { v ->
                    pendingVolume = null
                    lastVolume = applySystemVolume(v)
                    muted = lastVolume <= 0f
                }
                pendingSeekSec?.let { sec ->
                    pendingSeekSec = null
                    val target = (sec * 1000).toLong().coerceAtLeast(0)
                    val clamped = if (lastDurMs > 0) {
                        target.coerceAtMost(lastDurMs)
                    } else {
                        target
                    }
                    seekAwaitingPlaybackMs = clamped
                    seekAwaitingSinceMs = System.currentTimeMillis()
                    lastPosMs = clamped
                    mpvLastPosMs = -1L
                    mpvLastProgressAtMs =
                        android.os.SystemClock.elapsedRealtime()
                    MPVLib.command(
                        arrayOf(
                            "seek",
                            (clamped / 1000.0).toString(),
                            "absolute",
                        ),
                    )
                }
                pollMpv()
                pushState()
                return
            }
            val p = player
            var volumeOnly = false
            pendingVolume?.let { v ->
                pendingVolume = null
                volumeOnly = pendingSeekSec == null
                lastVolume = applySystemVolume(v)
                muted = lastVolume <= 0f
                p?.volume = 1f
            }
            pendingSeekSec?.let { sec ->
                volumeOnly = false
                // (v1.0.13 P6-C) Drop a coalesced seek when the media died
                // after control() queued it. (v2.1.29 seek-error) While
                // a source is still loaded (same-source recovery
                // pending), KEEP the seek queued: recoverCurrent
                // applies it instead of the error position, and no
                // error overlay is manufactured for seeking.
                if (lastPlaybackState == Player.STATE_ENDED && currentLink != null) {
                    // (v2.1.54) Seek at ENDED applies at once (a
                    // queued seek never restarted playback).
                    pendingSeekSec = null
                    val target = (sec * 1000).toLong().coerceAtLeast(0)
                    seekAwaitingPlaybackMs = target
                    seekAwaitingSinceMs = System.currentTimeMillis()
                    lastPosMs = target
                    p?.seekTo(target)
                } else if (!hasActiveMedia() && currentLink != null) {
                    queuedSeekSec = sec
                    seekAwaitingPlaybackMs = (sec * 1000).toLong().coerceAtLeast(0)
                    seekAwaitingSinceMs = System.currentTimeMillis()
                    EngineLogger.log("player", "control seek queued during recovery")
                } else if (!hasActiveMedia()) {
                    pendingSeekSec = null
                    seekAwaitingPlaybackMs = -1L
                    EngineLogger.log("player", "control seek rejected — no active media (playback_error)")
                } else if (p != null && !p.isCurrentMediaItemSeekable) {
                    // (v2.1.64 seek-restart) Same guard as control():
                    // seekTo() on a non-seekable window lands at 0.
                    pendingSeekSec = null
                    val target = (sec * 1000).toLong().coerceAtLeast(0)
                    seekAwaitingPlaybackMs = target
                    seekAwaitingSinceMs = System.currentTimeMillis()
                    queueSeekSec(sec)
                    EngineLogger.log("player", "control seek queued — timeline not seekable targetMs=$target")
                } else {
                    pendingSeekSec = null
                    seekAwaitingPlaybackMs = -1L
                    val target = (sec * 1000).toLong()
                    val dur = p?.duration ?: 0L
                    val clamped = target.coerceIn(0, if (dur > 0) dur else target)
                    seekAwaitingPlaybackMs = clamped
                    seekAwaitingSinceMs = System.currentTimeMillis()
                    lastPosMs = clamped
                    p?.seekTo(clamped)
                }
            }
            if (p != null) {
                // (v2.1.64 seek-restart) Same IDLE guard as the
                // listener: never erase position memory from IDLE.
                if (lastPlaybackState != Player.STATE_IDLE) {
                    lastPosMs = p.currentPosition.coerceAtLeast(0)
                }
                lastDurMs = p.duration.takeIf { it > 0 } ?: lastDurMs
                lastPlaying = p.isPlaying
            }
            if (volumeOnly && System.currentTimeMillis() - lastPushStateMs < 500) return
            pushState()
            } catch (e: Exception) {
                EngineLogger.log("player", "control coalesced seek failed ${e.javaClass.simpleName}: ${e.message}")
            }
        }
    }

    private fun startTicker() {
        if (tickerRunning) return
        tickerRunning = true
        mainHandler.post(ticker)
    }

    private fun stopTicker() {
        tickerRunning = false
        mainHandler.removeCallbacks(ticker)
    }

    /** Current link (for resume / next-episode), or null. */
    fun currentLink(): PlayLink? = currentLink

    /** (v2.1.29 seek-error) playWhenReady captured at the last error. */
    fun playWhenReadyAtError(): Boolean = lastPlayWhenReady

    /** (v2.1.29 seek-error) Class of the last error, for the UI reason. */
    fun lastErrorClassName(): String? = lastErrorClass?.name

    /** (v2.1.41) Consume the pending user-seek target on the first
     *  error after that seek (null when none / stale >90 s). One-shot:
     *  recovery retries at the target do not re-grant the budget. */
    fun consumeSeekAwaitingPlaybackMs(): Long? {
        val target = seekAwaitingPlaybackMs
        if (target < 0) return null
        seekAwaitingPlaybackMs = -1L
        if (System.currentTimeMillis() - seekAwaitingSinceMs > 90_000) return null
        return target
    }

    /**
     * (v2.1.29 seek-error) Same-source recovery after a transient
     * mid-playback failure (e.g. a segment fetch failing right after
     * a seek into an unbuffered position): ExoPlayer is IDLE after
     * onPlayerError, so re-prepare the SAME media source and seek
     * back to where the user was. This keeps the chosen server and
     * resolution; the engine only moves to the next server when
     * bounded same-source retries are exhausted. Returns false when
     * there is nothing loaded to recover.
     */
    fun recoverCurrent(positionMs: Long, playWhenReady: Boolean): Boolean {
        if (player == null || currentLink == null) return false
        // (stability audit) Bind to this play: a stop / new play that
        // lands before the post runs must not get this recovery's
        // prepare+seek applied to its media.
        val generation = playGeneration
        mainHandler.post {
            val p = player ?: return@post
            if (currentLink == null || generation != playGeneration) return@post
            // A seek the user made while recovery was pending wins
            // over the error position.
            val queuedSeekMs = pendingSeekSec?.let { (it * 1000).toLong() }
            pendingSeekSec = null
            val targetMs = queuedSeekMs ?: positionMs
            // (v2.1.87) Same-source recovery is an ExoPlayer path:
            // hand the surface back first.
            if (mpvActive) stopMpv(reattachExo = true)
            try {
                EngineLogger.log(
                    "player",
                    "same-source recovery prepare posMs=$targetMs playWhenReady=$playWhenReady",
                )
                p.prepare()
                if (targetMs > 0) {
                    // (v2.1.64 seek-restart) Re-arm the seek marker:
                    // it is one-shot and was consumed by the error
                    // that brought us here, so a SECOND failure at
                    // this same position fell back to positionMs()
                    // (0/stale after IDLE) and the retry restarted
                    // from the beginning.
                    seekAwaitingPlaybackMs = targetMs
                    seekAwaitingSinceMs = System.currentTimeMillis()
                    p.seekTo(targetMs)
                }
                if (playWhenReady) p.play() else p.pause()
                if (playWhenReady) armStallWatchdog()
                lastPosMs = targetMs.coerceAtLeast(0)
                lastPlaying = playWhenReady
                pushState()
            } catch (e: Exception) {
                EngineLogger.log(
                    "player",
                    "same-source recovery failed ${e.javaClass.simpleName}: ${e.message}",
                )
            }
        }
        return true
    }

    fun pauseForBackground() {
        mainHandler.post {
            if (mpvActive) {
                mpvPlayWhenReady = false
                try {
                    MPVLib.setPropertyBoolean("pause", true)
                } catch (e: Exception) {}
                lastPlaying = false
                onPlayingChanged(false)
                pushState()
            } else {
                player?.pause()
            }
        }
    }

    // (v1.0.23) Switch-time detach/re-attach REMOVED with the second
    // player: with one player the surface is never detached for a
    // switch. Bounded recovery (recoverSurface below) does its own
    // detach+re-attach inline.

    /** (v1.0.12 §7) Stop the previous session outright (not just pause):
     *  stop + clear the media items so no stale ticker/pushState can
     *  interleave with the next session. */
    fun stopPlayback() {
        mainHandler.post {
            // (stability audit) Invalidate any armed surface-wait /
            // recovery, and do not leave the 1 s ticker or a stale
            // lastPlaying=true behind if the listener never fires.
            playGeneration++
            stopTicker()
            disarmStallWatchdog()
            // (v2.1.87) libmpv stops with the session too.
            stopMpv(reattachExo = false)
            lastPlaying = false
            try {
                player?.stop()
                player?.clearMediaItems()
            } catch (e: Exception) { }
            // (v2.1.29 seek-error) Nothing is loaded any more: a
            // pending same-source recovery or queued seek must not
            // resurrect playback after the user left the player.
            currentLink = null
            pendingSeekSec = null
            queuedSeekSec = null
            seekAwaitingPlaybackMs = -1L
            lastBuffering = false
            lastPosMs = 0L
            // (v2.1.54) Push the stopped state: a stale isPlaying
            // snapshot leaked into the next play's drag baselines.
            pushState()
            // (repo-fix-2 stale frame) The TextureView still holds this
            // title's last frame after stop(): hide it at once and arm
            // the gate, so no later stage-open can re-expose it before
            // the NEXT play's first frame. The stage-close (GONE) still
            // follows from the page; INVISIBLE only covers the gap.
            awaitingFirstFrame = true
            textureView?.visibility = View.INVISIBLE
        }
    }

    /** (v1.0.12 §9) Bounded surface recovery: one detach+re-attach per
     *  play. Triggered by MainActivity.postSurfaceCheck when the texture
     *  is still null after stage-open. A second call in the same play is
     *  a no-op (never infinite). */
    fun recoverSurface() {
        mainHandler.post {
            // (v2.1.87) libmpv surface recovery: re-attach a fresh
            // Surface from the (now visible) TextureView.
            if (mpvActive) {
                val tvMpv = textureView
                if (tvMpv != null) {
                    tvMpv.visibility = View.VISIBLE
                    val stMpv = tvMpv.surfaceTexture
                    if (stMpv != null) {
                        try { MPVLib.detachSurface() } catch (e: Exception) {}
                        try { mpvSurface?.release() } catch (e: Exception) {}
                        val surface = android.view.Surface(stMpv)
                        mpvSurface = surface
                        try {
                            MPVLib.attachSurface(surface)
                            EngineLogger.log("player", "mpv surface re-attached")
                        } catch (e: Exception) {
                            EngineLogger.log("player", "mpv surface re-attach failed")
                        }
                    }
                }
                return@post
            }
            if (surfaceRecoveriesThisPlay >= 1) {
                EngineLogger.log("player", "player: recovery surface re-attach skipped — already used this play")
                return@post
            }
            // (v1.0.14 G6) Null checks BEFORE the budget/transition: the
            // old order consumed the one-per-play budget and stranded the
            // machine in RECOVERING when there was no TextureView/player.
            val tv = textureView ?: run {
                EngineLogger.log("player", "player: recovery skipped — no TextureView")
                return@post
            }
            if (player == null) {
                EngineLogger.log("player", "player: recovery skipped — no player")
                return@post
            }
            surfaceRecoveriesThisPlay++
            transitionTo(SurfaceLifecycle.RECOVERING, "surface recovery attempt 1/1")
            // (test build 3 — black screen/audio-only) Re-attaching
            // while INVISIBLE with a null texture can never succeed —
            // only the view becoming VISIBLE creates a SurfaceTexture.
            // Show it first (a fresh texture is black, not a stale frame).
            tv.visibility = View.VISIBLE
            try { player?.setVideoTextureView(null) } catch (e: Exception) { }
            try { player?.setVideoTextureView(tv) } catch (e: Exception) { }
            surfaceDetachedForSwitch = false
            // Verify the re-attach worked instead of logging success blind.
            if (tv.surfaceTexture != null) {
                transitionTo(SurfaceLifecycle.SURFACE_ATTACHED, "surface recovery re-attach")
                diag("L4", "Surface Attached", "recovery re-attach")
                EngineLogger.log("player", "player: recovery surface re-attached (1/1 this play)")
            } else {
                transitionTo(SurfaceLifecycle.SURFACE_DESTROYED, "recovery re-attach failed — no SurfaceTexture")
                EngineLogger.log("player", "player: recovery re-attach FAILED (no SurfaceTexture)")
            }
        }
    }

    fun isPlaying(): Boolean = lastPlaying

    /** (v1.0.12 §7) True while media is loaded and not ended/idle — the
     *  dedup signal for a same-title/same-link replay. */
    fun hasActiveMedia(): Boolean {
        // (v1.0.14 CAUSE-1) NEVER read p.playbackState here: this runs on
        // the bridge IO thread and Media3 throws wrong-thread. The cached
        // lastPlaybackState (main-thread listener) is the signal. A stale
        // IDLE in the first instants after play() fails safe (seek refused
        // with an ok snapshot / dedup missed and the title replays).
        // (v2.1.87) libmpv session is active media too.
        if (mpvActive) return currentLink != null
        if (player == null) return false
        return lastPlaybackState != Player.STATE_IDLE && lastPlaybackState != Player.STATE_ENDED
    }

    /** Cached position/duration for off-main readers (G8 retry resume):
     * never read p.currentPosition/p.duration off the main thread. */
    fun positionMs(): Long = lastPosMs
    fun durationMs(): Long = lastDurMs

    /** Release the player + its disk cache on the main thread, then call back. */
    fun clearCache(onDone: () -> Unit) {
        mainHandler.post {
            releaseNow()
            onDone()
        }
    }

    fun release() {
        // (v2.1.29 E-52) Terminal release (activity destroy only —
        // clearCache/bufDisk rebuilds use releaseNow and must keep
        // the executor for the next warm): mark released first so
        // an in-flight warm-up discards its cache, then release on
        // the main thread and shut the executor down.
        cacheReleased = true
        mainHandler.post {
            playGeneration++
            releaseNow()
            // (stability audit) Terminal only (clearCache must keep
            // the view for the next play's re-attach): drop the
            // TextureView + link so a retained ZaynPlayer can never
            // pin the destroyed activity's view hierarchy.
            textureView = null
            currentLink = null
            pendingSeekSec = null
            seekAwaitingPlaybackMs = -1L
            cacheExecutor.shutdown()
        }
    }

    private fun releaseNow() {
        stopTicker()
        disarmStallWatchdog()
        // (v2.1.87) libmpv is destroyed with the player; the next
        // switch re-creates it. Native destroy is guarded — a
        // failure here must never block release.
        stopMpv(reattachExo = false)
        if (mpvCreated) {
            try { MPVLib.removeObserver(mpvObserver) } catch (e: Exception) {}
            try { MPVLib.destroy() } catch (e: Throwable) {}
            mpvCreated = false
        }
        try {
            // (v1.0.9) Detach the view-managed surface on release only.
            player?.setVideoTextureView(null)
        } catch (e: Exception) {
        }
        surfaceDetachedForSwitch = false
        if (surfaceState != SurfaceLifecycle.RELEASED) {
            transitionTo(SurfaceLifecycle.SURFACE_DESTROYED, "release")
        }
        try {
            // (stability audit) Unregister before release so no late
            // listener/analytics callback can fire into a dead session.
            player?.removeListener(listener)
            player?.removeAnalyticsListener(analyticsListener)
        } catch (e: Exception) {
        }
        try {
            player?.release()
        } catch (e: Exception) {
        }
        player = null
        lastPlaying = false
        lastPlaybackState = Player.STATE_IDLE
        transitionTo(SurfaceLifecycle.RELEASED, "release")
        try {
            cache?.release()
        } catch (e: Exception) {
        }
        cache = null
        // (v2.1.29 E-52) The warmed-but-unattached cache is released
        // here too — before, it leaked past clear-cache (which then
        // deleted the exoplayer dir under the still-open cache) and
        // past activity destroy. The next play re-warms off-main.
        synchronized(cacheLock) {
            cacheGeneration++
            val pending = pendingCache
            pendingCache = null
            pendingCacheSizeBytes = null
            try {
                pending?.release()
            } catch (e: Exception) {
            }
        }
        // (v1.0.29) Last-chance clear: after player.release() the
        // listener may not fire, so release the screen-on flag here.
        onPlayingChanged(false)
    }
}
