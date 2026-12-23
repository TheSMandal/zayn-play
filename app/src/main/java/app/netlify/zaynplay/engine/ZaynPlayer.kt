package app.netlify.zaynplay.engine

import android.content.Context
import app.netlify.zaynplay.ui.home.SmartDns
import android.graphics.Matrix
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.animation.ValueAnimator
import android.view.TextureView
import android.view.View
import android.view.animation.AccelerateInterpolator
import android.view.animation.OvershootInterpolator
import androidx.media3.common.C
import kotlin.math.log10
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
import androidx.media3.datasource.cronet.CronetDataSource
import androidx.media3.exoplayer.DefaultLivePlaybackSpeedControl
import org.chromium.net.CronetEngine
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.mediacodec.MediaCodecRenderer.DecoderInitializationException
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.drm.DefaultDrmSessionManager
import androidx.media3.exoplayer.drm.DrmSession.DrmSessionException
import androidx.media3.exoplayer.drm.FrameworkMediaDrm
import androidx.media3.exoplayer.drm.HttpMediaDrmCallback
import androidx.media3.exoplayer.drm.LocalMediaDrmCallback
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import androidx.media3.extractor.ts.AdtsExtractor
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.extractor.amr.AmrExtractor
import androidx.media3.extractor.mp3.Mp3Extractor
import androidx.media3.extractor.mp4.FragmentedMp4Extractor
import androidx.media3.extractor.ts.TsExtractor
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
import org.json.JSONArray
import org.json.JSONObject

/**
 * Phase C player (engine-design.md §5.5, §4.3 E13–E15).
 *
 * One headless ExoPlayer (Media3 1.9.3) owned by MainActivity. It renders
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
/**
 * Owner log 2026-12-20 (Netflix CNC): master 200, every child
 * variant 404 — Media3's default policy retried the dead 480p
 * child three more times over ~5 s before surfacing the error
 * recovery could act on. A 404/410 is a verdict, not a
 * transient: never retry it inside the player; surface at
 * once so engine recovery (next link / fresh resolve) runs.
 * Every other error keeps the default bounded policy.
 */
@UnstableApi
object NoRetryNotFoundPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val e = loadErrorInfo.exception
        if (e is HttpDataSource.InvalidResponseCodeException &&
            (e.responseCode == 404 || e.responseCode == 410)
        ) return C.TIME_UNSET
        return super.getRetryDelayMsFor(loadErrorInfo)
    }
}

class ZaynPlayer(
    context: Context,
    private val onEvent: (type: String, data: JSONObject) -> Unit,
    // (v1.0.29) Screen-on callback: MainActivity sets/clears
    // FLAG_KEEP_SCREEN_ON on the activity window while a video is
    // playing. Default no-op so the player stays usable standalone.
    private val onPlayingChanged: (Boolean) -> Unit = {},
) {
    // (ultimate opt) Application context only: holding the Activity
    // pinned the whole view hierarchy across recreates. All uses
    // (cacheDir, services, resolver, NEW_TASK intents) are app-safe.
    private val context: Context = context.applicationContext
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
        // (v2.2.9 Hotstar malformed-manifest recovery) Variant
        // replays of the SAME link: bypass the disk cache
        // entirely and/or stop child-token re-attach, when the
        // validated variant proved that shape works.
        val bypassDiskCache: Boolean = false,
        val disableTokenReattach: Boolean = false,
        // (v2.10.0 CNC child rescue) Validated-replay transport:
        // the probe that proved this link/transform ran OkHttp
        // (storedCookies, no cache), while the failed play ran
        // the Cronet singleton — replaying through Cronet again
        // replays the asymmetry (Star Wars malformed child).
        // forceOkHttp plays probe-identical and shuts the
        // Cronet engine down so the next normal play recreates
        // it wiped, CloudStream lifecycle parity.
        val forceOkHttp: Boolean = false,
        // (v2.10.0) Winning rescue transform: manifest bodies
        // (master + children) are rewritten through it scoped
        // to this play, preserving ABR; rewriteExcludeUris are
        // original variant/rendition URIs the ladder proved
        // dead under the transform, dropped from the master.
        val manifestRewrite: ZaynMirrorRescue.Transform? = null,
        val rewriteExcludeUris: Set<String> = emptySet(),
        // (v2.3.7 buffering audit) The user's resolution
        // setting as a height cap (0 = Auto/unset). Adaptive
        // selection is capped at min(link, setting) like
        // CloudStream — before, a 720p setting never stopped
        // ABR climbing to 1080p inside the manifest.
        val maxHeightCap: Int = 0,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    // (v2.4.8) Shared Cronet engine + its single-thread executor
    // (CloudStream keeps one engine for the player).
    @Volatile private var cronetEngineInstance: CronetEngine? = null
    // (Smart Bypass TEST-E) Cronet DNS/pool state belongs to
    // network it was created on; recreate on next play after
    // a settled network change, never mid-play.
    @Volatile private var cronetNetworkGeneration = -1L
    private val cronetExecutor = Executors.newSingleThreadExecutor()
    // (v2.10.0 CloudStream parity) CS3IPlayer shuts its Cronet
    // singleton down 60 s after the last player release (and
    // wipes the storage dir on recreate, disk cache size 0).
    // Ours never shut down: a poisoned engine (cookies/QUIC/
    // connection state from a failed mirror) lived for the
    // whole process. cronetReleaseId is the CS monotonic guard:
    // a new play cancels the pending shutdown by bumping it.
    @Volatile private var cronetReleaseId = 0
    // (v1.0.14 CAUSE-1) player is read off the main thread by
    // hasActiveMedia() (bridge IO thread) — it must be volatile.
    @Volatile private var player: ExoPlayer? = null
    private var textureView: TextureView? = null
    // (TEST-D2 portrait swipe) Follow-finger episode swipe: the
    // whole TextureView slides via translationY (independent of
    // the aspect transform matrix, which keeps owning Fit/Fill).
    // Drag offsets arrive on the bridge thread and are coalesced
    // into one main-thread write of the LATEST offset, so a fast
    // finger never queues stale positions; commit/cancel run a
    // ValueAnimator on the main thread. Any new play, stage hide
    // or orientation flip back to landscape resets it to 0, so a
    // leftover offset can never shift a later video.
    @Volatile private var swipeOffsetPx = 0f
    @Volatile private var swipeOffsetPostPending = false
    private var swipeAnimator: ValueAnimator? = null
    // (TEST-D2 portrait fix) Recompute the aspect transform on
    // EVERY view size change, portrait included. The transform
    // matrix carries the view size it was computed against
    // (scale + centre pivot); a rotation resize that does not
    // recompute it leaves the old landscape matrix on the new
    // portrait view and shoves the picture off the right edge
    // (proven on Samim's TEST-D screenshot: Fit for a 9:16 video
    // computed on the 2048x924 landscape view is sx=0.254 about
    // pivot x=1024; kept on the 924-wide portrait view the frame
    // starts at x=764, exactly the visible right sliver).
    private val textureLayoutListener =
        View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            val w = right - left
            val h = bottom - top
            if (w > 3 && h > 3 && (w != oldRight - oldLeft || h != oldBottom - oldTop)) {
                if (w >= h && swipeAnimator == null && swipeOffsetPx != 0f) {
                    resetSwipeOffset()
                }
                applyAspectTransform()
            }
        }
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
    // (v2.3.1 buffering audit) Rebuffer diagnosis: count of
    // STATE_BUFFERING entries this play + last logged selected
    // video format, so one phone log proves whether buffering is
    // repeated rebuffering, a too-high rendition, or recovery
    // cycles. Reset per play in play().
    private var bufferingEntriesThisPlay = 0
    private var lastLoggedVideoFormat = ""
    @Volatile private var lastPosMs = 0L
    @Volatile private var lastDurMs = 0L
    @Volatile private var lastBufferedMs = 0L
    @Volatile private var lastRate = 1f
    @Volatile private var lastQuality = ""
    @Volatile private var lastSource = ""
    @Volatile private var lastAudio: String? = null
    @Volatile private var lastVolume = 1f
    // (v2.6.5 playback) Volume boost above 100% (CloudStream
    // PlayerGestureHelper parity, cap 2.0): the system stream
    // stays at its max and a LoudnessEnhancer on the player's
    // audio session adds the extra gain. 1f = no boost. Reset
    // on stop/release; kept across pause (no sound while
    // paused, and resuming must not silently lose the level
    // the swipe set).
    @Volatile private var volumeBoost = 1f
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var enhancerSessionId = 0
    // (v2.6.5 playback) Live-stream state, cached from the
    // timeline on the main thread (off-main readers use this,
    // never p.isCurrentMediaItemLive). Live plays must not
    // save resume progress and must start at the live edge,
    // not at a stale saved position inside/behind the window.
    @Volatile private var lastIsLive = false
    // A resume seek was applied before the timeline was known;
    // if the timeline proves live, correct to the live edge
    // once (a queued USER seek is never corrected).
    private var pendingLiveResumeCorrection = false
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
    // (v2.5.9 unbounded-recovery audit) The marker above is only
    // POSITION memory (where recovery should resume). Budget
    // replenishment is a separate, stricter signal: it is armed
    // ONLY by an explicit user seek during playback (first frame
    // already rendered). Before, prepareAndPlay/recoverCurrent
    // re-armed the marker on every engine-driven retry prepare,
    // the engine error hook consumed it as a fresh user seek and
    // replenished attempts/deadline/triedUrls every cycle, and
    // retryNextLink wrapped to the head — mirrors cycled forever
    // behind the opening screen and the error never surfaced.
    // Engine-driven prepares must never set this flag.
    @Volatile private var seekBudgetArmed = false
    // (v2.5.9) Engine recovery (probe / re-resolve / next link) is
    // running for this session: the first-frame deadline defers
    // to it (bounded by the engine recovery deadline + the hard
    // cap in checkStall) instead of firing duplicate stall
    // errors into a recovery that already owns the outcome.
    @Volatile private var recoveryInFlight = false
    fun setRecoveryInFlight(inFlight: Boolean) {
        recoveryInFlight = inFlight
    }
    // (v2.5.9) Explicit pause (player UI pause/toggle, external
    // player handoff, background tap-to-resume pause): the ONLY
    // pause shape that holds the first-frame deadline. Engine
    // pauses and playback suppression do not set it.
    @Volatile private var userPaused = false
    // (v2.5.9) A playerError event has already surfaced to the
    // UI for this attempt: the first-frame deadline must not
    // fire synthetic errors over the error overlay. Cleared by
    // every fresh prepare / recovery re-prepare.
    @Volatile private var errorSurfaced = false

    /** (v2.5.9) Explicit user seek (player UI seek action):
     *  remember the target, and arm budget replenishment only
     *  when playback had already started (first frame rendered).
     *  A seek during the opening load still wins the position,
     *  but the session budget is already fresh there and it must
     *  not grant another one. */
    private fun armUserSeekMarker(targetMs: Long) {
        seekAwaitingPlaybackMs = targetMs
        seekAwaitingSinceMs = System.currentTimeMillis()
        seekBudgetArmed = !awaitingFirstFrame
    }

    /** (v2.5.9) Engine-driven prepare (initial resume, retry
     *  link, subtitle rebuild): position memory only, never a
     *  budget grant. */
    private fun armResumeMarker(targetMs: Long) {
        seekAwaitingPlaybackMs = targetMs
        seekAwaitingSinceMs = System.currentTimeMillis()
        seekBudgetArmed = false
    }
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
    // Rotation-corrected DISPLAY size (90/270 unapplied rotation
    // swaps width/height), set only in onVideoSizeChanged — the
    // same correction the playerVideoSize event already reports.
    // lastVideoW/H stay the coded size (aspect transform + the
    // quality chip's height derive from them, unchanged); the
    // snapshot carries both pairs so the player UI can make
    // portrait decisions on the display size. Reset with
    // lastVideoW/H on every play().
    @Volatile private var lastDisplayVideoW = 0
    @Volatile private var lastDisplayVideoH = 0
    @Volatile private var aspectMode = "fill"
    // (v2.3.9 owner: portrait video plays in PORTRAIT MODE, only
    // such videos) Supersedes the v2.3.5 horizontal-fill: Samim
    // clarified a portrait (taller-than-wide) video must rotate
    // the player to portrait, not stretch across the landscape
    // screen. The engine only reports the real display size
    // (playerVideoSize from onVideoSizeChanged); MainActivity
    // owns requestedOrientation. Aspect modes stay exact in both
    // orientations — no auto-fill any more (Fit in portrait is
    // the natural full-width picture; Fill would distort it).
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
    // (v2.11.2) Provider headers for the attached subtitle URL,
    // routed only to that exact URI (see mediaSourceFactoryFor).
    @Volatile
    private var currentSubtitleHeaders: Map<String, String> = emptyMap()
    // (v1.0.22 B) Last KNOWN audio/subtitle inventory, cached from onTracksChanged (main thread) so the bridge thread can read it without touching the player. Null = no tracks reported for the current item yet.
    @Volatile private var lastTracksJson: JSONObject? = null
    private var tickerRunning = false

    // (v2.1.38 playback-error audit) Stall watchdog: Media3 has no
    // stall error code (STALLED was reserved, never returned), so a
    // server that accepts the connection then never delivers segments
    // left the user on an endless spinner with no recovery at all.
    // The watchdog samples every 2 s while a link is loaded; if the
    // player is BUFFERING with playWhenReady and neither position nor
    // buffered position has advanced for the threshold (20 s), it
    // routes a synthetic timeout through the SAME engine recovery
    // hook as a real error, with the stall intent set (v2.5.8):
    // straight to the next server / fresh links, never a
    // same-source re-prepare of the stalled link.
    private var stallWatchdogRunning = false
    // (v2.4.3) First-frame deadline anchor. Proven hole: audio
    // playing with no video frame (owner Prime log) advances the
    // position, so the READY frozen check below resets every
    // sample and the BUFFERING branch is unreachable in READY —
    // awaitingFirstFrame had no deadline and recovery never
    // fired. Armed with the watchdog at prepare; cleared on the
    // first rendered frame.
    private var firstFrameArmedAtMs = 0L
    // (v2.6.1) First-frame deadline progress exemption: buffered
    // position sampled by the watchdog; while it advances
    // materially the 20 s deadline defers in 10 s steps to a
    // 60 s hard cap (a slow-but-downloading first frame is not
    // a dead link). Reset wherever the deadline re-arms.
    private var firstFrameDeadlineMs = 20_000L
    private var firstFrameLastBufferedMs = -1L
    // (v2.6.2 4K) Cumulative-advance baseline: buffered position
    // when the current deadline window started (arm / last
    // deferral). The v2.6.1 exemption required >=1 s advance
    // between the last two 2 s samples AT the deadline instant,
    // so a slow-but-steady download (400 ms/sample) never
    // qualified and the deadline killed a loading first frame.
    private var firstFrameBufferedBaselineMs = -1L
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
    // (v2.1.88) One same-source re-prepare per seek target when a
    // seek lands frozen (extractor/decoder wedged at the target):
    // re-preparing the SAME link at the target unwedges most
    // cues/edit-list stalls without spending a mirror; a second
    // freeze at the same target goes to engine recovery.
    private var seekRecoveryTriedForMs = -1L
    // (v2.4.7 buffering audit) Audio-advancing-but-no-frame
    // clock: READY + position moving + awaitingFirstFrame.
    // Owner log 2026-12-18 (4K HDHUB MKV): audio played, no
    // video frame ever rendered, UNHEALTHY was log-only and
    // the only recovery was the 20 s deadline followed by a
    // same-source re-prepare + another 20 s — 40 s+ of
    // audio-only before the next link. Six seconds of
    // advancing audio with zero frames is that shape proven;
    // fire straight to the next ranked link.
    private var noFrameReadySinceMs = 0L
    private var noFrameReadyStartPosMs = -1L
    // (v2.6.2) Buffered position when the audio-no-video clock
    // (re)started: cumulative advance since then defers the
    // verdict (see checkStall).
    private var noFrameBufferedStartMs = -1L
    // (v2.6.1) Previous READY sample position: the audio-no-
    // video clock starts only once the position is actually
    // advancing, not on the first READY sample.
    private var noFramePrevPosMs = -1L
    private val stallWatchdog = object : Runnable {
        override fun run() {
            if (!stallWatchdogRunning) return
            checkStall()
            if (stallWatchdogRunning) mainHandler.postDelayed(this, 2_000)
        }
    }

    private fun armStallWatchdog() {
        if (awaitingFirstFrame) {
            firstFrameArmedAtMs = android.os.SystemClock.elapsedRealtime()
            firstFrameDeadlineMs = 20_000L
            firstFrameLastBufferedMs = -1L
            firstFrameBufferedBaselineMs = -1L
        }
        stallLastProgressAtMs = android.os.SystemClock.elapsedRealtime()
        stallLastPosMs = -1L
        stallLastBufferedMs = -1L
        readyFrozenSinceMs = 0L
        readyFrozenPosMs = -1L
        noFrameReadySinceMs = 0L
        noFrameReadyStartPosMs = -1L
        noFrameBufferedStartMs = -1L
        noFramePrevPosMs = -1L
        if (stallWatchdogRunning) return
        stallWatchdogRunning = true
        mainHandler.postDelayed(stallWatchdog, 2_000)
    }

    private fun disarmStallWatchdog() {
        stallWatchdogRunning = false
        mainHandler.removeCallbacks(stallWatchdog)
    }

    private fun checkStall() {
        val p = player ?: return
        if (currentLink == null) return
        // (v2.4.3) First-frame deadline: 20 s from prepare with
        // no rendered frame fires the same stall recovery
        // whatever the state — BUFFERING (manifest never landed,
        // owner Netflix log) or READY with audio advancing and
        // no video (owner Prime log, previously unreachable).
        // (v2.5.9 watchdog-blind-states audit) It used to require
        // BUFFERING/READY + playWhenReady + no suppression, and
        // checkStall returned forever once playerError was set:
        // IDLE (error suppressed while a retry was dropped),
        // suppressed, or playWhenReady=false shapes had NO
        // deadline and the opening overlay stayed forever. The
        // deadline now fires in every state except explicit
        // user pause (userPaused), ENDED, or an error already
        // surfaced to the UI. While an engine recovery is in
        // flight it owns the outcome (bounded by the engine
        // recovery deadline), so the deadline defers — with a
        // 170 s hard cap so even a hung recovery routes to the
        // engine deadline branch and fails honestly.
        if (awaitingFirstFrame && firstFrameArmedAtMs > 0L &&
            !userPaused && !errorSurfaced &&
            p.playbackState != Player.STATE_ENDED
        ) {
            val waitedMs =
                android.os.SystemClock.elapsedRealtime() - firstFrameArmedAtMs
            // (v2.6.1) Progress exemption: buffered position
            // advancing means the first frame is downloading,
            // not dead — defer the deadline in 10 s steps to a
            // 60 s hard cap, logging bufferedMs. No advance, or
            // the hard cap reached, and the deadline fires.
            // (v2.6.2 4K) CUMULATIVE advance since the window
            // baseline (arm / last deferral), not >=1 s between
            // the last two samples at the deadline instant: a
            // steady 400 ms/sample download is progress too.
            // Each deferral re-baselines, so the next deferral
            // needs fresh cumulative advance — one early burst
            // cannot defer a then-stalled link to the cap.
            val bufferedNowMs = p.bufferedPosition.coerceAtLeast(0)
            if (firstFrameBufferedBaselineMs < 0L) {
                firstFrameBufferedBaselineMs = bufferedNowMs
            }
            val bufferedAdvanceMs =
                bufferedNowMs - firstFrameBufferedBaselineMs
            val bufferedAdvancing = bufferedAdvanceMs >= 1_000L
            if (bufferedNowMs > firstFrameLastBufferedMs) {
                firstFrameLastBufferedMs = bufferedNowMs
            }
            if (waitedMs >= firstFrameDeadlineMs && bufferedAdvancing &&
                firstFrameDeadlineMs < 60_000L && !recoveryInFlight
            ) {
                firstFrameBufferedBaselineMs = bufferedNowMs
                firstFrameDeadlineMs =
                    minOf(60_000L, firstFrameDeadlineMs + 10_000L)
                EngineLogger.log(
                    "player",
                    "first-frame deadline deferred (buffered advancing) " +
                        "waitedMs=$waitedMs bufferedMs=$bufferedNowMs " +
                        "bufferedAdvanceMs=$bufferedAdvanceMs " +
                        "newDeadlineMs=$firstFrameDeadlineMs",
                )
            }
            if (waitedMs >= firstFrameDeadlineMs) {
                if (recoveryInFlight && waitedMs < 170_000L) return
                EngineLogger.log(
                    "player",
                    "first-frame deadline fired waitedMs=$waitedMs " +
                        "state=${p.playbackState} playWhenReady=${p.playWhenReady} " +
                        "suppression=${p.playbackSuppressionReason} " +
                        "playerError=${p.playerError != null} " +
                        "posMs=${p.currentPosition.coerceAtLeast(0)} " +
                        "bufferedMs=$bufferedNowMs",
                )
                firstFrameArmedAtMs = android.os.SystemClock.elapsedRealtime()
                firstFrameDeadlineMs = 20_000L
                firstFrameLastBufferedMs = -1L
                firstFrameBufferedBaselineMs = -1L
                // (v2.4.7) Audio already advanced well past the
                // start/seek target with no frame: re-preparing
                // the same link only repeats it — next link.
                val posNow = p.currentPosition.coerceAtLeast(0)
                val audioAdvanced = p.playbackState == Player.STATE_READY &&
                    posNow > maxOf(seekAwaitingPlaybackMs, 0L) + 3_000L
                fireStallWatchdog(
                    p,
                    posNow,
                    p.bufferedPosition.coerceAtLeast(0),
                    waitedMs,
                    skipSameSource = audioAdvanced,
                )
                return
            }
        }
        if (p.playerError != null) return
        // (v2.1.84) READY + playWhenReady + frozen position: the
        // decoder/clock shape above. Only when data is buffered
        // ahead (or the first frame never arrived) and playback
        // is not suppressed (audio focus) or at the end.
        if (p.playbackState == Player.STATE_READY && p.playWhenReady &&
            p.playbackSuppressionReason == Player.PLAYBACK_SUPPRESSION_REASON_NONE
        ) {
            val pos = p.currentPosition.coerceAtLeast(0)
            val buffered = p.bufferedPosition.coerceAtLeast(0)
            // (v2.4.7 buffering audit) Fast audio-no-video
            // recovery (see noFrameReadySinceMs): counted from
            // READY with the position actually advancing, so a
            // slow-but-legit first frame still in BUFFERING
            // (MKV cues fetch) is never burned by this path.
            if (awaitingFirstFrame) {
                if (noFrameReadySinceMs == 0L) {
                    // (v2.6.1) Start the clock only when the
                    // position is actually advancing between
                    // samples — a READY-but-frozen start (decoder
                    // still warming) must not count toward the
                    // audio-no-video verdict.
                    if (noFramePrevPosMs >= 0L && pos > noFramePrevPosMs + 500L) {
                        noFrameReadySinceMs = android.os.SystemClock.elapsedRealtime()
                        noFrameReadyStartPosMs = noFramePrevPosMs
                        noFrameBufferedStartMs = buffered
                    }
                    noFramePrevPosMs = pos
                } else {
                    val noFrameMs =
                        android.os.SystemClock.elapsedRealtime() - noFrameReadySinceMs
                    // (v2.6.2 4K) Not while buffered is advancing:
                    // audio advancing + buffered cumulatively
                    // advancing is a slow MKV first frame still
                    // downloading, not proven audio-only. Defer
                    // and restart the clock (fresh cumulative
                    // advance needed for the next deferral); the
                    // first-frame deadline (60 s cap) remains the
                    // ultimate bound.
                    val noFrameBufferedAdvanceMs =
                        if (noFrameBufferedStartMs >= 0L) {
                            buffered - noFrameBufferedStartMs
                        } else {
                            0L
                        }
                    if (noFrameMs >= 6_000L &&
                        pos > noFrameReadyStartPosMs + 3_000L &&
                        noFrameBufferedAdvanceMs >= 1_000L
                    ) {
                        EngineLogger.log(
                            "player",
                            "audio-no-video deferred (buffered advancing) " +
                                "noFrameMs=$noFrameMs posMs=$pos " +
                                "bufferedMs=$buffered " +
                                "bufferedAdvanceMs=$noFrameBufferedAdvanceMs",
                        )
                        noFrameReadySinceMs =
                            android.os.SystemClock.elapsedRealtime()
                        noFrameReadyStartPosMs = pos
                        noFrameBufferedStartMs = buffered
                    } else if (noFrameMs >= 6_000L && pos > noFrameReadyStartPosMs + 3_000L) {
                        EngineLogger.log(
                            "player",
                            "audio-no-video recovery fired noFrameMs=$noFrameMs " +
                                "posMs=$pos bufferedMs=$buffered",
                        )
                        noFrameReadySinceMs = android.os.SystemClock.elapsedRealtime()
                        noFrameReadyStartPosMs = pos
                        noFrameBufferedStartMs = buffered
                        fireStallWatchdog(p, pos, buffered, noFrameMs, skipSameSource = true)
                        return
                    }
                }
            } else {
                noFrameReadySinceMs = 0L
                noFrameReadyStartPosMs = -1L
                noFrameBufferedStartMs = -1L
                noFramePrevPosMs = -1L
            }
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
        // (v2.4.7) Not READY: the audio-no-video clock only
        // counts continuous READY-advancing time.
        noFrameReadySinceMs = 0L
        noFrameReadyStartPosMs = -1L
        noFrameBufferedStartMs = -1L
        noFramePrevPosMs = -1L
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
        // (v2.5.8 audit) Post-first-frame BUFFERING threshold
        // 12 s -> 20 s: Cronet's read timeout is 15 s and Media3
        // retries the segment load after it, so a 12 s watchdog
        // fired (and discarded the buffer via recovery) before a
        // slow-but-alive segment load could complete or retry.
        // 20 s matches the pre-first-frame threshold and sits
        // above the 15 s read timeout. READY-frozen (8 s) and
        // audio-no-video (6 s) above are unchanged.
        val thresholdMs = 20_000L
        val stalledMs = android.os.SystemClock.elapsedRealtime() - stallLastProgressAtMs
        if (stalledMs < thresholdMs) return
        fireStallWatchdog(p, pos, buffered, stalledMs)
    }

    // (v2.1.84) Shared stall fire for the BUFFERING watchdog and
    // the READY frozen-position watchdog: same synthetic timeout
    // through the engine recovery hook (STALLED routes to the
    // next ranked link, never the same link again).
    private fun fireStallWatchdog(
        p: ExoPlayer,
        pos: Long,
        buffered: Long,
        stalledMs: Long,
        skipSameSource: Boolean = false,
    ) {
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
        val seekTarget = seekAwaitingPlaybackMs
        if (!skipSameSource && seekTarget >= 0 &&
            seekTarget != seekRecoveryTriedForMs && currentLink != null
        ) {
            seekRecoveryTriedForMs = seekTarget
            EngineLogger.log(
                "player",
                "stall after seek — same-source re-prepare at targetMs=$seekTarget",
            )
            if (recoverCurrent(seekTarget, true)) {
                lastPlaying = false
                lastBuffering = true
                pushState()
                return
            }
        }
        val synthetic = PlaybackException(
            "Playback stalled: no progress for ${stalledMs / 1000}s",
            SocketTimeoutException("stall watchdog"),
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        )
        val retrying = try {
            // (v2.5.8 audit) Pass the stall intent explicitly:
            // the synthetic timeout classifies NETWORK_TIMEOUT
            // in the engine, which used to grant up to 2
            // buffer-discarding same-source re-prepares mid-play
            // and negated skipSameSource (audio-no-video /
            // first-frame deadline). Stall recovery goes
            // straight to the next ranked link (same-source
            // limit 0 in the engine), as the design comments
            // above always stated. The one in-player seek
            // re-prepare above is separate and stays.
            onPlaybackError?.invoke(synthetic, true) ?: false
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
        errorSurfaced = true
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
        armUserSeekMarker(clamped)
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
            "diag $code $name session=$diagSessionId engine=exo " +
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
     * STALLED: the watchdog's class — classifyPlaybackError never
     * returns it (the synthetic stall timeout classifies
     * NETWORK_TIMEOUT), so fireStallWatchdog passes the stall
     * intent to the engine hook explicitly (v2.5.8) and the
     * engine routes it straight to the next ranked link.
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
     * (v2.5.8 audit) Second parameter is the stall intent: true only
     * from fireStallWatchdog (BUFFERING stall / READY frozen /
     * audio-no-video / first-frame deadline), meaning same-source
     * recovery is skipped and routing goes straight to the next
     * ranked link. Genuine player errors pass false and keep their
     * existing transient same-source behaviour.
     */
    var onPlaybackError: ((PlaybackException, Boolean) -> Boolean)? = null

    // (v1.0.4) Buffering level (Settings > Playback > Buffering). The
    // LoadControl is build-time, so a level change rebuilds the player
    // on the next play() — never mid-play.
    private var pendingBufferLevel: String = "normal"
    private var builtBufferLevel: String? = null

    // (v2.5.5, step 3) Software decoding mode (Settings > Playback >
    // Software decoding; CloudStream modes). The renderers factory
    // is build-time, so a mode change rebuilds the player on the
    // next play() — never mid-play (same shape as bufferLevel).
    private var pendingSoftwareDecoding: String = "auto"
    private var builtSoftwareDecoding: String? = null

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
     * 50 s minimum (60 s max).
     *
     * (v2.3.1 buffering audit) The start/resume thresholds had
     * drifted to 750 ms / 1.5 s — a third of CloudStream's stock
     * 2.5 s / 5 s, and half of what this comment used to claim.
     * On a bursty mirror CDN that resumes playback on a sliver of
     * buffer, so one throughput dip became repeated visible
     * rebuffering (owner report: plays, but buffers far too much
     * on 200 Mbps WiFi). Normal now uses the stock thresholds
     * exactly; the opening screen already masks the slightly
     * later first frame, and a rebuffer now waits once and
     * rebuilds cushion instead of stalling again seconds later.
     * Low scales halfway; Very low stays the user's explicit
     * instant-start choice.
     */
    private fun loadControlFor(level: String): DefaultLoadControl {
        val (min, max, play, rebuf) = when (level) {
            "verylow" -> intArrayOf(5_000, 10_000, 500, 1_000)
            "low" -> intArrayOf(15_000, 30_000, 1_500, 3_000)
            "high" -> intArrayOf(60_000, 120_000, 2_500, 5_000)
            "veryhigh" -> intArrayOf(90_000, 180_000, 5_000, 8_000)
            else -> intArrayOf(50_000, 60_000, 2_500, 5_000) // normal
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
            val p = player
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

        // (v2.4.3) Manifest load visibility. Owner Netflix log
        // 2026-12-18: prepare -> buffering entry -> silence, no
        // tracks/decoder/error, so DNS vs connect vs TTFB vs
        // status vs Media3's silent manifest retries could not
        // be told apart. Manifest loads (master + variants) are
        // logged start/complete/error with elapsed; segment
        // loads stay unlogged except errors.
        override fun onLoadStarted(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
        ) {
            if (mediaLoadData.dataType != C.DATA_TYPE_MANIFEST) return
            EngineLogger.log(
                "player",
                "manifest load started uri=${redactUrlForLog(loadEventInfo.uri.toString())}",
            )
        }

        override fun onLoadCompleted(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
        ) {
            if (mediaLoadData.dataType != C.DATA_TYPE_MANIFEST) return
            EngineLogger.log(
                "player",
                "manifest load completed ms=${loadEventInfo.loadDurationMs} " +
                    "bytes=${loadEventInfo.bytesLoaded} " +
                    "uri=${redactUrlForLog(loadEventInfo.uri.toString())}",
            )
        }

        override fun onLoadError(
            eventTime: AnalyticsListener.EventTime,
            loadEventInfo: LoadEventInfo,
            mediaLoadData: MediaLoadData,
            error: java.io.IOException,
            wasCanceled: Boolean,
        ) {
            EngineLogger.log(
                "player",
                "load error dataType=${mediaLoadData.dataType} " +
                    "ms=${loadEventInfo.loadDurationMs} canceled=$wasCanceled " +
                    "error=${error.javaClass.simpleName}: ${redactUrlForLog(error.message)} " +
                    "uri=${redactUrlForLog(loadEventInfo.uri.toString())}",
            )
        }
    }

    private val listener = object : Player.Listener {
        // (v1.0.18 P17-02) Subtitle cues: Media3 delivers cues to
        // Player.Listener.onCues (CueGroup) — there is no addTextOutput /
        // setTextOutput on ExoPlayer (0 occurrences in the shipped dex).
        // Cues flow to the HTML subtitle overlay, styled from Settings.
        override fun onCues(cueGroup: CueGroup) {
            val text = cueGroup.cues.mapNotNull { it.text?.toString() }
                .filter { it.isNotBlank() }
                .joinToString("\n")
            onEvent("subtitleCues", JSONObject().put("text", text))
        }

        // (v1.0.22 B) Track inventory: ExoPlayer reports the manifest's real audio/text tracks here. Cached (never invented) for the bridge's playerTracks reply.
        override fun onTracksChanged(tracks: Tracks) {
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
                            // (v2.3.1 buffering audit) Log the
                            // SELECTED rendition (height + bitrate)
                            // whenever it changes: whether ABR is
                            // climbing past what the mirror can
                            // sustain is unprovable from a log
                            // without this line.
                            val fmtKey = "${f.width}x${f.height}@${f.bitrate}"
                            if (fmtKey != lastLoggedVideoFormat) {
                                lastLoggedVideoFormat = fmtKey
                                EngineLogger.log(
                                    "player",
                                    "selected video ${f.width}x${f.height} bitrate=${f.bitrate} codec=${f.codecs ?: "?"}",
                                )
                            }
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
            lastPlaybackState = state
            val p = player ?: return
            lastIsLive = p.isCurrentMediaItemLive
            if (state == Player.STATE_READY) correctLiveResumeIfNeeded(p)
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
            // (v2.3.1 buffering audit) One line per buffering
            // entry: count this play, position, buffered-ahead and
            // selected rendition — distinguishes repeated
            // rebuffering from recovery cycles in one phone log.
            if (state == Player.STATE_BUFFERING && !lastBuffering) {
                bufferingEntriesThisPlay++
                val vf = p.videoFormat
                EngineLogger.log(
                    "player",
                    "buffering entry #$bufferingEntriesThisPlay posMs=${p.currentPosition.coerceAtLeast(0)} " +
                        "bufferedAheadMs=${(p.bufferedPosition - p.currentPosition).coerceAtLeast(0)} " +
                        "awaitingFirstFrame=$awaitingFirstFrame " +
                        "video=${vf?.width ?: 0}x${vf?.height ?: 0} bitrate=${vf?.bitrate ?: 0}",
                )
            }
            lastBuffering = state == Player.STATE_BUFFERING
            if (state == Player.STATE_ENDED) {
                lastPlaying = false
                onEvent("playerEnded", JSONObject().put("source", lastSource))
            }
            pushState()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            lastPlaying = isPlaying
            // (v2.1.42 seek recheck) Do NOT clear a budget-armed
            // user-seek marker the instant isPlaying flips true:
            // ExoPlayer can resume briefly from buffered data at
            // the seek target and then fail on the next segment
            // fetch — clearing here lost the fresh recovery budget
            // and the exact target, which is the returning seek
            // error. (v2.5.9) That marker is now armed only by an
            // explicit user seek during playback, is one-shot,
            // and expires after 90 s in
            // consumeSeekAwaitingPlaybackMs(), so keeping it
            // cannot loop. The engine-driven resume marker is
            // cleared on the first rendered frame instead.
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

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            lastPlayWhenReady = playWhenReady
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
            // (v2.3.9 owner) Portrait video -> portrait mode, only
            // such videos: report the DISPLAY size (a 90/270
            // rotation swaps width/height) so MainActivity can
            // rotate the player. Landscape/square report too, so
            // an episode switch back to a landscape video rotates
            // back. MainActivity guards phone-only + no-op when
            // the orientation already matches.
            val rotated = videoSize.unappliedRotationDegrees % 180 != 0
            lastDisplayVideoW = if (rotated) videoSize.height else videoSize.width
            lastDisplayVideoH = if (rotated) videoSize.width else videoSize.height
            onEvent(
                "playerVideoSize",
                JSONObject()
                    .put("videoW", lastDisplayVideoW)
                    .put("videoH", lastDisplayVideoH),
            )
            // Original resolution reaches Stream Info immediately,
            // not at the next 1 s ticker push.
            pushState()
        }

        // (v1.0.9) Media3 reports the output-surface size here whenever the
        // size changes — this is the MSG_SET_VIDEO_OUTPUT_RESOLUTION path:
        // a POSITIVE size proves the sink was told its output size.
        override fun onSurfaceSizeChanged(width: Int, height: Int) {
            EngineLogger.log("player", "surface size ${width}x${height}")
            // (TEST-D2 portrait fix) The aspect transform is
            // recomputed for EVERY real size, portrait included,
            // BEFORE the settled-landscape bookkeeping below.
            // isSettledSurfaceSize (w >= h) is only about the
            // SURFACE_AVAILABLE diagnostic; returning early for a
            // portrait size used to skip the transform recompute,
            // so the Fit matrix computed against the pre-rotation
            // landscape view (sx=0.254, pivot at the landscape
            // centre) stayed on the portrait view and pushed the
            // video to a right-edge sliver. Fill (identity) hid
            // this until TEST-D forced portrait Fit.
            if (width > 3 && height > 3) applyAspectTransform()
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
            // aspect transform recompute now happens at the top of
            // this callback for every real size (TEST-D2 above).
        }

        override fun onRenderedFirstFrame() {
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
            firstFrameArmedAtMs = 0L
            firstFrameDeadlineMs = 20_000L
            firstFrameLastBufferedMs = -1L
            firstFrameBufferedBaselineMs = -1L
            // (v2.5.9) First frame rendered: the engine-driven
            // resume marker has done its job — clear it so a
            // later failure can never consume it as a user seek.
            // A budget-armed explicit user-seek marker is kept
            // (one-shot, 90 s expiry; v2.1.42 brief-resume-then-
            // segment-fail shape above).
            if (!seekBudgetArmed) seekAwaitingPlaybackMs = -1L
            // (v2.6.5 playback) Playback is rendering: a resume
            // correction that never proved live is done waiting.
            pendingLiveResumeCorrection = false
            textureView?.visibility = View.VISIBLE
            onEvent("playerFirstFrame", JSONObject())
        }

        override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
            val p = player
            if (p != null) {
                lastIsLive = p.isCurrentMediaItemLive
                correctLiveResumeIfNeeded(p)
            }
            // (v2.1.64 seek-restart) A seek queued while the timeline
            // was not seekable lands as soon as it becomes seekable.
            applyQueuedSeekIfSeekable()
        }

        override fun onAudioSessionIdChanged(audioSessionId: Int) {
            // (v2.6.5 playback) The audio session only exists once
            // the audio track is created; a boost set before that
            // (or after a player rebuild) attaches here.
            if (volumeBoost > 1f) applyVolumeBoost(volumeBoost)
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
            // (v1.0.5 B2) Offer the engine the retry first: a started retry
            // suppresses the playerError toast/event until retries run out.
            val retrying = try {
                onPlaybackError?.invoke(error, false) ?: false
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
            errorSurfaced = true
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
                    // (v2.1.90) One-time trim: an old 500 MB/1 GB
                    // disk buffer must shrink to the new cap now,
                    // not whenever eviction eventually runs.
                    try {
                        if (c.cacheSpace > size) {
                            for (key in c.keys.toList()) {
                                if (c.cacheSpace <= size) break
                                c.removeResource(key)
                            }
                            EngineLogger.log("player", "disk cache trimmed to cap bytes=$size")
                        }
                    } catch (e: Exception) {
                    }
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
    // (v2.3.8 regression revert) v2.3.6 gave playback a dedicated
    // connection pool as a buffering hypothesis; the owner then
    // reported Netflix/Prime/Disney/MovieBox no longer playing.
    // That build's three player changes were unproven, so all
    // three are reverted to the last known-playing v2.3.5 shape
    // (shared pool here, disk cache below, H.264 preference
    // below). Do not re-add without a phone log proving the
    // mechanism first.
    private fun playerHttpClient(link: PlayLink? = null) =
        app.baseClient.newBuilder()
            .apply { interceptors().removeAll { it is com.lagradost.cloudstream3.network.CloudflareKiller } }
            // (v2.3.0 CNC root fix) NEVER share the plugin/feed
            // OkHttp http_cache with playback. NiceHttp rewrites
            // plugin responses to FORCE_CACHE, so any warm/plugin
            // fetch that returned an error page poisoned the exact
            // cache the player then read — the manifest error page
            // replayed without touching the network. CloudStream
            // plays through Cronet with its OWN cache; the player
            // here gets no HTTP cache at all (segments still use
            // the Media3 disk cache below).
            .cache(null)
            .apply {
                // (v2.3.0) Mirror/signed links resolve with the
                // SYSTEM resolver, exactly like CloudStream's
                // Cronet player. Zayn's default Secure DNS
                // (Cloudflare DoH, inherited via baseClient) can
                // return a different/geo-shifted edge for the
                // mirror CDN — the edge that answers a block page
                // instead of a playlist (owner log: UnknownHost
                // tv.imgcdn.kim, then manifest malformed) — while
                // CloudStream on the same phone plays. Secure DNS
                // still applies to feed/plugin traffic.
                if (link != null &&
                    ZaynHeaderManager.needsParityNetwork(link.source, link.url)
                ) {
                    // (v2.5.7) System resolver exactly as
                    // CloudStream: IPv6 + IPv4 dual-stack.
                    dns(okhttp3.Dns.SYSTEM)
                }
            }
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

    /**
     * (v2.1.88 extractor/seek, no size increase) Explicit extractor
     * flags instead of DefaultMediaSourceFactory's implicit stock
     * set, with the updated Matroska extractor (recursive SeekHead
     * following: cues at the back of the file, reachable only via a
     * secondary SeekHead, still build a seek map instead of the
     * stock unseekable verdict; the extractor itself is now
     * CloudStream's original, Media3 1.9.3). Matroska seek-for-cues
     * stays ON (cues at the back of the
     * file are fetched so seeking works), TS allows non-IDR
     * keyframes + access-unit detection
     * (seek lands instead of freezing on sparse-IDR encodes), and
     * MP3/ADTS/AMR get constant-bitrate seeking so a seek in those
     * containers is a real seek, not a restart/no-op.
     */
    private fun extractorsFactory() = UpdatedDefaultExtractorsFactory()
        .setMatroskaExtractorFlags(0)
        // (v2.5.8 audit) CloudStream parity (CS3IPlayer):
        // FLAG_MERGE_FRAGMENTED_SIDX builds the SIDX seek map
        // for fragmented MP4 instead of the stock unseekable /
        // approximate behaviour at flags 0.
        .setFragmentedMp4ExtractorFlags(
            FragmentedMp4Extractor.FLAG_MERGE_FRAGMENTED_SIDX,
        )
        .setTsExtractorFlags(
            DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES or
                DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS,
        )
        .setMp3ExtractorFlags(
            Mp3Extractor.FLAG_ENABLE_CONSTANT_BITRATE_SEEKING,
        )
        .setAdtsExtractorFlags(
            AdtsExtractor.FLAG_ENABLE_CONSTANT_BITRATE_SEEKING,
        )
        .setAmrExtractorFlags(
            AmrExtractor.FLAG_ENABLE_CONSTANT_BITRATE_SEEKING,
        )

    /**
     * (v2.1.88 decoder, no size increase) AC-3/E-AC-3/DTS/TrueHD/
     * FLAC/ALAC never go to a hardware/passthrough decoder: on
     * marginal hardware those claim the format then never advance
     * the audio clock — video "plays" but position freezes and
     * seek does nothing. Returning no MediaCodec for those mimes
     * makes MediaCodecAudioRenderer report unsupported, so the
     * nextlib FFmpeg audio renderer (software) decodes them.
     * Every other mime keeps the stock list. The one exception
     * is the honest "hw" (hardware only) software-decoding mode,
     * which does not apply this selector at all — there the
     * hardware decoder must be allowed to claim these formats,
     * exactly as in CloudStream (see renderersFactoryFor).
     */
    private val codecSelector = MediaCodecSelector { mimeType, secure, tunneling ->
        // (v2.6.1 SonyLIV parity) A secure (DRM) decoder request
        // always gets the stock decoder list: returning no
        // MediaCodec for AC-3/E-AC-3/etc. forced those tracks to
        // the clear FFmpeg renderer, which cannot decrypt — a
        // DRM title with E-AC-3 audio could never start. Clear
        // (non-secure) requests keep the FFmpeg forcing below.
        if (secure) {
            MediaCodecUtil.getDecoderInfos(mimeType, true, tunneling)
        } else when (mimeType) {
            MimeTypes.AUDIO_AC3, MimeTypes.AUDIO_E_AC3,
            MimeTypes.AUDIO_DTS, MimeTypes.AUDIO_DTS_HD,
            MimeTypes.AUDIO_TRUEHD, MimeTypes.AUDIO_FLAC,
            MimeTypes.AUDIO_ALAC,
            -> emptyList()
            else -> MediaCodecUtil.getDecoderInfos(mimeType, secure, tunneling)
        }
    }

    // (v2.4.8 CloudStream engine) CloudStream plays video through
    // Cronet by default (CS3IPlayer.createVideoSource): HTTP/2,
    // QUIC, Brotli, Chrome TLS fingerprint, system DNS with its
    // own happy-eyeballs, scoped cookies. (v2.5.8 audit) No
    // Cronet disk HTTP cache: upstream's diskCacheSize default
    // is 0 and it wipes the cache dir on engine creation, while
    // Zayn ran a persistent 32 MB cache the manifest
    // cache-bypass never covered — a cached error/manifest
    // could be replayed across plays. Segment SimpleCache is
    // unchanged.
    // Zayn played everything through OkHttp — the proven
    // divergence behind Netflix buffering here while the same
    // link plays smooth in CloudStream on the same phone.
    // The player UI, events, TextureView, recovery, quality cap,
    // H.264 preference and cache policy above this factory are
    // unchanged; only the inner network engine is CloudStream's.
    // Provider video interceptors still force OkHttp, exactly
    // like CloudStream. Engine creation failure falls back to
    // OkHttp, so playback can never break on Cronet alone.
    private fun cronetEngine(): CronetEngine? {
        cronetReleaseId++
        if (cronetEngineInstance != null &&
            cronetNetworkGeneration !=
            SmartDns.networkGeneration.get()
        ) {
            shutdownCronetNow("network-change")
        }
        cronetEngineInstance?.let { return it }
        return try {
            val dir = File(context.cacheDir, "CronetEngine")
            // (v2.5.8 audit) Upstream parity: wipe the Cronet
            // storage dir on engine creation and keep the HTTP
            // disk cache disabled (size 0 = upstream default).
            dir.deleteRecursively()
            if (!dir.exists()) dir.mkdirs()
            CronetEngine.Builder(context)
                .enableBrotli(true)
                .enableHttp2(true)
                .enableQuic(true)
                .setStoragePath(dir.absolutePath)
                .enableHttpCache(
                    CronetEngine.Builder.HTTP_CACHE_DISK,
                    0L,
                )
                .build().also {
                    cronetEngineInstance = it
                    cronetNetworkGeneration =
                        SmartDns.networkGeneration.get()
                    EngineLogger.log("player", "CronetEngine created (CloudStream engine)")
                }
        } catch (t: Throwable) {
            EngineLogger.log("player", "CronetEngine failed, OkHttp fallback: ${t.javaClass.simpleName}")
            null
        }
    }

    /** (v2.10.0 CloudStream parity) Delayed Cronet shutdown,
     * CS3IPlayer.releaseCronetEngine shape: 60 s after stop/
     * release, only if no new play claimed the engine since.
     * The next cronetEngine() recreates it with the storage
     * dir wiped and HTTP disk cache size 0 (CS default). */
    private fun scheduleCronetShutdown() {
        if (cronetEngineInstance == null) return
        val id = ++cronetReleaseId
        val posted = mainHandler.postDelayed({
            if (id == cronetReleaseId && currentLink == null) {
                shutdownCronetNow("delayed-release")
            }
        }, 60_000L)
        if (!posted) shutdownCronetNow("delayed-release-unposted")
    }

    /** Immediate Cronet shutdown + wipe. Used by the delayed
     * release and by a forceOkHttp rescue replay: the failed
     * Cronet session must not serve the next normal play. */
    private fun shutdownCronetNow(reason: String) {
        val engine = cronetEngineInstance ?: return
        cronetEngineInstance = null
        cronetReleaseId++
        try {
            engine.shutdown()
        } catch (t: Throwable) {
            EngineLogger.log("player", "CronetEngine shutdown failed ${t.javaClass.simpleName}")
        }
        try {
            File(context.cacheDir, "CronetEngine").deleteRecursively()
        } catch (e: Exception) {
        }
        EngineLogger.log("player", "CronetEngine shutdown reason=$reason")
    }

    /**
     * (v2.5.5, step 3) Renderers factory per Software decoding
     * mode, CloudStream CS3IPlayer mapping:
     *  - "auto" / "hwsw": nextlib video+audio, EXTENSION_RENDERER_
     *    MODE_ON (hardware preferred, software fallback);
     *  - "swhw": nextlib video+audio, MODE_PREFER (software first);
     *  - "hw": stock factory, MODE_OFF — honest hardware only, no
     *    software fallback at all (and no codecSelector, so the
     *    hardware decoder may claim AC-3/E-AC-3/etc. itself);
     *  - "swaudio": audio-only nextlib, MODE_PREFER (software
     *    audio preferred, hardware video);
     *  - "hwaudio": audio-only nextlib, MODE_ON (hardware audio
     *    preferred, software audio fallback, hardware video).
     * Unknown values fall back to "auto". Every mode keeps
     * setEnableDecoderFallback(true) (CloudStream parity) and,
     * except "hw", the existing codecSelector; the H.264
     * rendition preference in play() is untouched in all modes
     * (dropping it broke playback in v2.3.6). Logged once per
     * player build so a phone log proves the chosen mode.
     */
    private fun renderersFactoryFor(mode: String): DefaultRenderersFactory {
        val triple: Triple<DefaultRenderersFactory, String, Int> =
            when (mode) {
                "swhw" -> Triple(
                    FixedNextRenderersFactory(context), "nextlib",
                    DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER,
                )
                "hw" -> Triple(
                    DefaultRenderersFactory(context), "stock",
                    DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF,
                )
                "swaudio" -> Triple(
                    FixedNextRenderersFactoryWithoutVideo(context), "nextlib-audio",
                    DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER,
                )
                "hwaudio" -> Triple(
                    FixedNextRenderersFactoryWithoutVideo(context), "nextlib-audio",
                    DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON,
                )
                else -> Triple(
                    FixedNextRenderersFactory(context), "nextlib",
                    DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON,
                )
            }
        val (factory, name, extension) = triple
        val extensionName = when (extension) {
            DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER -> "PREFER"
            DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF -> "OFF"
            else -> "ON"
        }
        EngineLogger.log(
            "player",
            "renderers=$name mode=$mode extension=$extensionName",
        )
        factory
            // (v2.1.78 smoothness audit) CloudStream parity
            // (CS3IPlayer: setEnableDecoderFallback(true)): when
            // the first-choice decoder fails to initialise or
            // cannot handle the stream, Media3 falls back to the
            // next decoder instead of erroring the whole play
            // into link recovery.
            .setEnableDecoderFallback(true)
            .setExtensionRendererMode(extension)
        if (mode != "hw") factory.setMediaCodecSelector(codecSelector)
        return factory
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
        // (v2.5.5, step 3) Software decoding (CloudStream parity):
        // the renderers factory follows the Software decoding
        // setting, mapped exactly as CS3IPlayer maps its modes —
        // see renderersFactoryFor. Default "auto" keeps the
        // previous behaviour: hardware first, FFmpeg (nextlib)
        // software fallback for video and audio, so a phone with
        // no hardware E-AC-3 decoder still plays (v1.0.29 item 7)
        // and AC-3/E-AC-3/DTS/TrueHD/FLAC/ALAC still go to the
        // software audio renderer via codecSelector above. The
        // DECODE_ERROR recovery path below is untouched.
        val exo = ExoPlayer.Builder(context)
            .setRenderersFactory(renderersFactoryFor(pendingSoftwareDecoding))
            .setMediaSourceFactory(DefaultMediaSourceFactory(cacheFactory, extractorsFactory()).setLoadErrorHandlingPolicy(NoRetryNotFoundPolicy))
            .setLoadControl(loadControlFor(pendingBufferLevel))
            // (v2.4.8 CloudStream engine) CS3IPlayer live speed
            // control: live streams drift back to the live edge
            // gently instead of rebuffering.
            .setLivePlaybackSpeedControl(
                DefaultLivePlaybackSpeedControl.Builder()
                    .setFallbackMaxPlaybackSpeed(1.03f)
                    .setFallbackMinPlaybackSpeed(0.97f)
                    .build(),
            )
            // (v2.1.64 seek-restart) +-0.3 s seek tolerance
            // (CloudStream parity): land on the nearest sync sample
            // instead of forcing an exact-frame seek, which on
            // sparse-keyframe provider encodes re-buffers long enough
            // to trip recovery.
            .setSeekParameters(SeekParameters(300_000L, 300_000L))
            .build()
        exo.setHandleAudioBecomingNoisy(true)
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
        // untouched — this only adds cue delivery. NOTE: there is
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
        // (v2.6.5 playback) Re-attach a standing boost to the new
        // player (no-op at 1f; session may attach later via
        // onAudioSessionIdChanged).
        if (volumeBoost > 1f) applyVolumeBoost(volumeBoost)
        builtBufferLevel = pendingBufferLevel
        builtSoftwareDecoding = pendingSoftwareDecoding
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
        textureView?.removeOnLayoutChangeListener(textureLayoutListener)
        textureView = view
        if (view != null) {
            view.addOnLayoutChangeListener(textureLayoutListener)
            view.translationY = 0f
            swipeOffsetPx = 0f
            player?.setVideoTextureView(view)
        }
        if (view != null && player != null) {
            transitionTo(SurfaceLifecycle.SURFACE_ATTACHED, "setTextureView")
            diag("L4", "Surface Attached")
        }
    }

    // (v1.0.22 C ITEM 7) Aspect ratio on the live ExoPlayer frame.
    fun setAspectRatio(mode: String, explicit: Boolean = false): Boolean {
        val m = mode.lowercase()
        if (m != "fit" && m != "fill" && m != "zoom" && m != "stretch" && m != "169" && m != "43") {
            EngineLogger.log("player", "setAspectRatio rejected unknown mode=$mode")
            return false
        }
        aspectMode = m
        // (v2.3.9) `explicit` (resize-button tap vs saved-mode
        // restore) no longer changes anything here: portrait
        // videos rotate to portrait mode instead of auto-filling,
        // so every mode is exact either way. The parameter stays
        // for the bridge contract.
        // (v2.1.53 pinch zoom) The resize button is the reset: a
        // fresh aspect mode starts un-zoomed.
        userZoom = 1f
        EngineLogger.log("player", "aspect mode=$m explicit=$explicit video=${lastVideoW}x${lastVideoH}")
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

    /** (TEST-D2 portrait swipe) Drag-follow offset: the video
     *  tracks the finger 1:1 (the runtime applies boundary
     *  resistance before sending). Coalesced to the latest value
     *  on the main thread; grabbing the video mid spring-back
     *  cancels the animator and follows the finger at once. */
    fun setSwipeOffsetPx(offsetPx: Float) {
        swipeOffsetPx = offsetPx
        if (swipeOffsetPostPending) return
        swipeOffsetPostPending = true
        mainHandler.post {
            swipeOffsetPostPending = false
            swipeAnimator?.cancel()
            swipeAnimator = null
            textureView?.translationY = swipeOffsetPx
        }
    }

    /** (TEST-D2 portrait swipe) Animated slide: commit exits the
     *  video fully up/down (accelerating), cancel springs back
     *  to centre with a slight overshoot. Runs from wherever the
     *  finger left the video, so release has no jump. */
    fun animateSwipeOffsetPx(targetPx: Float, durationMs: Long, springBack: Boolean) {
        mainHandler.post {
            val tv = textureView ?: return@post
            swipeAnimator?.cancel()
            swipeAnimator = null
            val start = tv.translationY
            if (start == targetPx) {
                swipeOffsetPx = targetPx
                return@post
            }
            swipeAnimator = ValueAnimator.ofFloat(start, targetPx).apply {
                duration = durationMs.coerceIn(0L, 600L)
                interpolator = if (springBack) {
                    OvershootInterpolator(0.55f)
                } else {
                    AccelerateInterpolator(1.15f)
                }
                addUpdateListener { anim ->
                    val value = anim.animatedValue as Float
                    swipeOffsetPx = value
                    textureView?.translationY = value
                }
                start()
            }
        }
    }

    /** (TEST-D2 portrait swipe) Centre the video immediately:
     *  new play, stage hide and landscape flip all reset, so no
     *  swipe offset can leak into another video or orientation. */
    fun resetSwipeOffset() {
        swipeOffsetPx = 0f
        mainHandler.post {
            swipeAnimator?.cancel()
            swipeAnimator = null
            textureView?.translationY = 0f
        }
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
            // (v2.3.9 owner) Portrait videos play in portrait
            // mode (MainActivity rotates on playerVideoSize), so
            // the saved mode is always exact — the v2.3.5
            // Fit->Fill horizontal stretch is gone.
            val effectiveMode = aspectMode
            // (v1.0.26) Fill is the IDENTITY — the default stretch already fills
            // the view with 0 crop; Zoom owns the uniform cover scale,
            // divided back by the default stretch (sx=cw*k/vw).
            var sx = 1f
            var sy = 1f
            when (effectiveMode) {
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
            EngineLogger.log("player", "aspect transform mode=$aspectMode effective=$effectiveMode video=${lastVideoW}x${lastVideoH} view=${vw.toInt()}x${vh.toInt()} sx=$sx sy=$sy frame=${frameW.toInt()}x${frameH.toInt()} crop=${cropX.toInt()}x${cropY.toInt()}")
            tv.setTransform(matrix)
        }
    }

    /** (v2.6.5 playback) A resume position was seeked before the
     *  timeline was known and the stream proved LIVE: the saved
     *  position is stale inside/behind the live window, so go to
     *  the live edge (the MediaItem live configuration's target
     *  offset) instead. One-shot per play; VOD is untouched. */
    private fun correctLiveResumeIfNeeded(p: ExoPlayer) {
        if (!pendingLiveResumeCorrection) return
        if (!p.isCurrentMediaItemLive) {
            // Timeline known and not live at READY: VOD resume stands.
            if (lastPlaybackState == Player.STATE_READY) {
                pendingLiveResumeCorrection = false
            }
            return
        }
        pendingLiveResumeCorrection = false
        seekAwaitingPlaybackMs = -1L
        seekBudgetArmed = false
        EngineLogger.log("player", "live stream: stale resume position dropped, seeking live edge")
        p.seekToDefaultPosition()
    }

    /** (v2.6.5 playback) Extra gain above 100% via LoudnessEnhancer
     *  on the player's audio session (CloudStream parity, cap 2.0 =
     *  +6.0 dB). Main thread only. A device that refuses the effect
     *  logs and plays at plain max volume — never a crash. */
    private fun applyVolumeBoost(factor: Float) {
        volumeBoost = factor.coerceIn(1f, 2f)
        val enhancer = loudnessEnhancer
        if (volumeBoost <= 1.001f) {
            try {
                enhancer?.setTargetGain(0)
                enhancer?.enabled = false
            } catch (e: Exception) { }
            return
        }
        val sessionId = player?.audioSessionId ?: 0
        if (sessionId <= 0) return // onAudioSessionIdChanged re-applies
        try {
            val fx = if (enhancer != null && enhancerSessionId == sessionId) {
                enhancer
            } else {
                try { enhancer?.release() } catch (e: Exception) { }
                LoudnessEnhancer(sessionId).also {
                    loudnessEnhancer = it
                    enhancerSessionId = sessionId
                }
            }
            // Gain factor -> millibels: 2.0x = 602 mB.
            fx.setTargetGain((2000.0 * log10(volumeBoost.toDouble())).roundToInt())
            fx.enabled = true
        } catch (e: Exception) {
            EngineLogger.log("player", "volume boost unavailable ${e.javaClass.simpleName}: ${e.message}")
            try { loudnessEnhancer?.release() } catch (e2: Exception) { }
            loudnessEnhancer = null
            enhancerSessionId = 0
        }
    }

    private fun releaseVolumeBoost() {
        volumeBoost = 1f
        try {
            loudnessEnhancer?.setTargetGain(0)
            loudnessEnhancer?.enabled = false
            loudnessEnhancer?.release()
        } catch (e: Exception) { }
        loudnessEnhancer = null
        enhancerSessionId = 0
    }

    /** (v2.6.5 playback) One volume level 0..2: <=1 is the system
     *  stream (boost off), >1 is system max + enhancer gain.
     *  Returns the level actually in force. Main thread only. */
    private fun applyVolumeLevel(level: Float): Float {
        val target = level.coerceIn(0f, 2f)
        val system = applySystemVolume(target.coerceAtMost(1f))
        applyVolumeBoost(target.coerceAtLeast(1f))
        lastVolume = if (target > 1f) target else system
        muted = lastVolume <= 0f
        player?.volume = 1f
        return lastVolume
    }

    /** (v2.6.5 playback) External subtitle format from the URL
     *  extension, ignoring query/fragment (signed provider URLs
     *  used to mislabel every non-.vtt file as SubRip, so ASS/TTML
     *  subtitles silently never rendered). Unknown = SubRip, the
     *  previous default for extension-less provider URLs. */
    private fun subtitleMimeForUrl(url: String): String {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            path.endsWith(".vtt") -> MimeTypes.TEXT_VTT
            path.endsWith(".ass") || path.endsWith(".ssa") -> MimeTypes.TEXT_SSA
            path.endsWith(".ttml") || path.endsWith(".dfxp") -> MimeTypes.APPLICATION_TTML
            else -> MimeTypes.APPLICATION_SUBRIP
        }
    }

    /** (v2.6.5 playback) External subtitle format sniffed from the
     *  file text itself (downloaded subtitles carry no URL). */
    private fun subtitleMimeForText(text: String): String {
        val head = text.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
        return when {
            head.startsWith("WEBVTT") -> MimeTypes.TEXT_VTT
            head.startsWith("[Script Info]", ignoreCase = true) ||
                head.startsWith("[Events]", ignoreCase = true) ||
                head.contains("\nDialogue:", ignoreCase = true) ||
                head.contains("\r\nDialogue:", ignoreCase = true) ->
                MimeTypes.TEXT_SSA
            head.startsWith("<?xml", ignoreCase = true) &&
                head.take(2048).contains("<tt", ignoreCase = true) ->
                MimeTypes.APPLICATION_TTML
            head.startsWith("<tt", ignoreCase = true) -> MimeTypes.APPLICATION_TTML
            else -> MimeTypes.APPLICATION_SUBRIP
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
        // (v2.6.5 playback) While boosted the displayed level is
        // the boost factor (system is at max); a hardware change
        // to 0 still mutes. Below max with no boost, the system
        // fraction is the level, as before.
        muted = frac <= 0f
        lastVolume = if (volumeBoost > 1f && frac > 0f) volumeBoost
            else frac.coerceIn(0f, 1f)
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

    /** (v2.2.9 Hotstar log) Signed manifests must never ride
     * the disk cache: a cacheable 200 HTML error page stored
     * under the signed URL was replayed on every identical
     * Retry, so the player kept parsing the same non-playlist
     * body without touching the network. Manifest requests
     * (.m3u8/.mpd) go straight upstream; segments keep the
     * cache. */
    private class ManifestBypassDataSource(
        private val upstream: DataSource.Factory,
        private val cached: DataSource.Factory,
    ) : DataSource {
        private var delegate: DataSource? = null
        private val listeners = mutableListOf<TransferListener>()
        override fun addTransferListener(transferListener: TransferListener) {
            listeners.add(transferListener)
            delegate?.addTransferListener(transferListener)
        }
        override fun open(dataSpec: DataSpec): Long {
            val path = dataSpec.uri.path?.lowercase() ?: ""
            val isManifest = path.endsWith(".m3u8") || path.endsWith(".mpd")
            val chosen = (if (isManifest) upstream else cached).createDataSource()
            listeners.forEach { chosen.addTransferListener(it) }
            delegate = chosen
            return chosen.open(dataSpec)
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            delegate?.read(buffer, offset, length) ?: -1
        override fun getUri(): Uri? = delegate?.uri
        override fun getResponseHeaders(): Map<String, List<String>> =
            delegate?.responseHeaders ?: emptyMap()
        override fun close() {
            delegate?.close()
            delegate = null
        }
    }

    private class ManifestBypassDataSourceFactory(
        private val upstream: DataSource.Factory,
        private val cached: DataSource.Factory,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            ManifestBypassDataSource(upstream, cached)
    }

    /** (v2.10.0 CNC child rescue) Manifest-rewriting
     * DataSource, scoped to ONE rescued play. Playlist bodies
     * (.m3u8) are fetched upstream (OkHttp, probe-identical
     * headers), rewritten through the validated winning
     * transform (variant/rendition/segment URIs, dead variants
     * excluded), and served from memory; segments and every
     * non-playlist request pass through untouched, so ABR,
     * quality selection and segment caching behave as normal.
     * A body that is not a playlist is served byte-identical —
     * the parser still judges it, nothing is masked. */
    private class ManifestRewritingDataSource(
        private val upstream: DataSource,
        private val masterUrl: String,
        private val transform: ZaynMirrorRescue.Transform,
        private val excludeUris: Set<String>,
    ) : DataSource {
        private var body: ByteArray? = null
        private var bodyPos = 0
        private var openedUri: Uri? = null
        private var passthrough = false

        override fun addTransferListener(transferListener: TransferListener) {
            upstream.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            openedUri = dataSpec.uri
            val path = dataSpec.uri.path?.lowercase() ?: ""
            if (!path.endsWith(".m3u8")) {
                passthrough = true
                return upstream.open(dataSpec)
            }
            passthrough = false
            upstream.open(
                DataSpec.Builder()
                    .setUri(dataSpec.uri)
                    .setHttpMethod(dataSpec.httpMethod)
                    .setHttpBody(dataSpec.httpBody)
                    .setHttpRequestHeaders(dataSpec.httpRequestHeaders)
                    .setFlags(dataSpec.flags)
                    .setKey(dataSpec.key)
                    .build(),
            )
            val cap = 2 * 1024 * 1024
            val buf = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(16 * 1024)
            var total = 0
            while (total <= cap) {
                val r = upstream.read(chunk, 0, chunk.size)
                if (r == -1) break
                buf.write(chunk, 0, r)
                total += r
            }
            upstream.close()
            val raw = buf.toByteArray()
            val text = raw.decodeToString()
            val head = text.trimStart('\uFEFF', ' ', '\t', '\r', '\n')
            body = if (total <= cap && head.startsWith("#EXTM3U")) {
                ZaynMirrorRescue.rewritePlaylist(
                    text,
                    dataSpec.uri.toString(),
                    masterUrl,
                    transform,
                    excludeUris,
                    isMasterBody = dataSpec.uri.toString() == masterUrl,
                ).toByteArray(Charsets.UTF_8)
            } else {
                raw
            }
            bodyPos = dataSpec.position.toInt().coerceIn(0, body!!.size)
            val remaining = (body!!.size - bodyPos).toLong()
            return if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
                minOf(remaining, dataSpec.length)
            } else {
                remaining
            }
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (passthrough) return upstream.read(buffer, offset, length)
            val b = body ?: return -1
            if (bodyPos >= b.size) return -1
            val n = minOf(length, b.size - bodyPos)
            System.arraycopy(b, bodyPos, buffer, offset, n)
            bodyPos += n
            return n
        }

        override fun getUri(): Uri? = if (passthrough) upstream.uri else openedUri

        override fun getResponseHeaders(): Map<String, List<String>> =
            upstream.responseHeaders

        override fun close() {
            body = null
            if (passthrough) upstream.close()
            passthrough = false
        }
    }

    private class ManifestRewritingDataSourceFactory(
        private val upstream: DataSource.Factory,
        private val masterUrl: String,
        private val transform: ZaynMirrorRescue.Transform,
        private val excludeUris: Set<String>,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            ManifestRewritingDataSource(
                upstream.createDataSource(), masterUrl, transform, excludeUris,
            )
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
        // (v2.3.1 buffering audit) NO Cache-Control is added here.
        // v2.2.9 put "no-store" (v2.3.0: "no-cache, no-store") into
        // these default request properties intending the signed
        // MANIFEST only — but default properties ride EVERY
        // request, so every segment fetch told the CDN to bypass
        // its edge cache and revalidate at origin. HLS loads one
        // segment at a time per track, so that per-segment origin
        // latency caps throughput no matter how fast the line is
        // (owner report: plays, but buffers far too much on
        // 200 Mbps). The header also bought nothing locally: the
        // player client has no HTTP cache (.cache(null), v2.3.0)
        // and manifests bypass the disk cache below, so a stored
        // error page already cannot replay. A provider-supplied
        // Cache-Control in the link headers is still passed
        // through untouched. CloudStream sends no such header on
        // segments; neither do we now.
        // (v2.10.0 CloudStream parity, mirror only) CS3IPlayer
        // .createVideoSource sends refererMap + link.headers
        // WHOLE as default request properties — the provider
        // User-Agent stays in the map as well as setUserAgent.
        // Mirror links now send exactly that; other providers
        // keep the v2.1.87 single-UA shape.
        val mirrorShape = ZaynHeaderManager.isMirrorSource(link.source) ||
            ZaynMirrorRescue.isMirrorShapeUrl(link.url)
        val restHeaders = if (mirrorShape) {
            headers
        } else {
            headers.filterKeys {
                !it.equals("user-agent", ignoreCase = true)
            }
        }
        // (v2.4.8 CloudStream engine) Video source exactly like
        // CS3IPlayer.createVideoSource: Cronet by default
        // (15s connect/read, reset timeout on redirects, scoped
        // cookie handling), OkHttp only when the provider
        // supplies a video interceptor or Cronet is unavailable.
        // (v2.10.0) forceOkHttp: validated rescue/malformed
        // replay on the probe-identical transport. The failed
        // Cronet engine is shut down + wiped so it cannot serve
        // the next normal play (CS lifecycle parity).
        if (link.forceOkHttp) shutdownCronetNow("force-okhttp-replay")
        val cronet = if (link.videoInterceptor == null && !link.forceOkHttp) {
            cronetEngine()
        } else {
            null
        }
        val httpFactory: HttpDataSource.Factory = if (cronet != null) {
            EngineLogger.log("player", "play engine=Cronet (CloudStream parity) source=${link.source}")
            CronetDataSource.Factory(cronet, cronetExecutor)
                .setUserAgent(providerUa ?: USER_AGENT)
                .setConnectionTimeoutMs(15_000)
                .setReadTimeoutMs(15_000)
                .setResetTimeoutOnRedirects(true)
                .setHandleSetCookieRequests(true)
                .setDefaultRequestProperties(restHeaders)
        } else {
            EngineLogger.log("player", "play engine=OkHttp source=${link.source} interceptor=${link.videoInterceptor != null} forceOkHttp=${link.forceOkHttp}")
            OkHttpDataSource.Factory(playerHttpClient(link))
                .setUserAgent(providerUa ?: USER_AGENT)
                .setDefaultRequestProperties(restHeaders)
        }
        // (v2.3.0) Fresh cookie state for this play's host: a
        // WAF/session cookie captured by an earlier failed attempt
        // must not be replayed into this one (see
        // ZaynHeaderManager.clearCookiesForHost).
        if (ZaynHeaderManager.needsParityNetwork(link.source, link.url)) {
            ZaynHeaderManager.clearCookiesForHost(
                try { java.net.URI(link.url).host } catch (e: Exception) { null },
            )
        }
        val reattachedLogged = HashSet<String>()
        // (v2.3.0) Mirror links: NO child-token re-attach.
        // CloudStream resolves HLS children untouched and plays
        // these links, so the token is not required on children;
        // appending the master's ?in=... to every child changed
        // every child URL vs CloudStream and can trip per-path
        // token validation. Non-mirror signed links keep the
        // re-attach their CDNs were proven to need.
        val mirrorLink = ZaynHeaderManager.isMirrorSource(link.source)
        // (v2.6.1 SonyLIV parity bundle) A DRM link plays exactly
        // like upstream CloudStream: no child-token re-attach
        // (children resolve untouched), no disk cache (below),
        // and no pre-play probe (engine probeVerdict). Scoped to
        // link.drm != null only — clear links are unchanged.
        val drmLink = link.drm != null
        if (drmLink) {
            EngineLogger.log("player", "play DRM parity: child token re-attach OFF, disk cache bypass source=${link.source}")
        }
        if (mirrorLink && ZaynHeaderManager.isSignedUrl(link.url)) {
            EngineLogger.log("player", "play child token re-attach OFF (mirror parity) source=${link.source}")
        }
        val basePlayFactory: DataSource.Factory =
            if (!mirrorLink && !drmLink && !link.disableTokenReattach && ZaynHeaderManager.isSignedUrl(link.url)) {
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
        // (v2.10.0) Rescued play: rewrite manifest bodies
        // through the validated transform (see
        // ManifestRewritingDataSource). Scoped to this link.
        val playFactory: DataSource.Factory = if (link.manifestRewrite != null) {
            EngineLogger.log(
                "player",
                "play manifest rewrite transform=${link.manifestRewrite.label} excluded=${link.rewriteExcludeUris.size} source=${link.source}",
            )
            ManifestRewritingDataSourceFactory(
                basePlayFactory, link.url,
                link.manifestRewrite, link.rewriteExcludeUris,
            )
        } else {
            basePlayFactory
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
        // (v2.3.8 regression revert) v2.3.6 bypassed this disk
        // cache for mirror/signed links as a buffering
        // hypothesis; the owner then reported those providers
        // no longer playing. Reverted to the v2.3.5 shape:
        // manifest segments keep the disk cache (manifests
        // themselves still bypass via ManifestBypass below).
        val cachedFactory: DataSource.Factory =
            if (cache != null && link.type != ExtractorLinkType.VIDEO &&
                !link.bypassDiskCache && !drmLink
            ) {
            val cacheFactory = CacheDataSource.Factory()
                .setCache(cache!!)
                .setCacheKeyFactory(segmentCacheKeyFactory)
                .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                .setUpstreamDataSourceFactory(playFactory)
            // (v2.2.9, widened v2.3.1) Manifests ALWAYS bypass
            // the disk cache (see ManifestBypassDataSource),
            // segments keep it. Was signed-links only; a manifest
            // is tiny, must be fresh (live playlists reload), and
            // a cached error page must never replay for any link —
            // this is what makes the Cache-Control request header
            // above unnecessary for every provider, not just
            // signed ones.
            ManifestBypassDataSourceFactory(playFactory, cacheFactory)
        } else {
            playFactory
        }
        val baseFactory = DefaultDataSource.Factory(context, cachedFactory)
        // (v2.11.2) Provider subtitle headers: requests for the
        // exact attached subtitle URI go through an OkHttp factory
        // carrying the provider's subtitle headers (its UA wins);
        // every other request (manifest/segments/license) keeps
        // the link factory untouched. No headers = no wrapper,
        // byte-identical to before.
        val subUrl = currentSubtitleUrl
        val subHeaders = currentSubtitleHeaders
        if (subUrl.isNullOrBlank() || subHeaders.isEmpty()) return baseFactory
        val subUa = subHeaders.entries
            .firstOrNull { it.key.equals("user-agent", ignoreCase = true) }?.value
        val subFactory = OkHttpDataSource.Factory(playerHttpClient())
            .setUserAgent(subUa ?: USER_AGENT)
            .setDefaultRequestProperties(
                subHeaders.filterKeys {
                    !it.equals("user-agent", ignoreCase = true)
                },
            )
        EngineLogger.log(
            "player",
            "subtitle headers routed keys=${subHeaders.keys.sorted().joinToString(",")}",
        )
        return SubtitleHeadersDataSourceFactory(baseFactory, subFactory, subUrl)
    }

    /** (v2.11.2) Routes only the exact subtitle URI to the
     * subtitle-headers factory; everything else delegates. */
    private class SubtitleHeadersDataSource(
        private val base: DataSource.Factory,
        private val subtitle: DataSource.Factory,
        private val subtitleUrl: String,
    ) : DataSource {
        private var delegate: DataSource? = null
        private val listeners = mutableListOf<TransferListener>()
        override fun addTransferListener(transferListener: TransferListener) {
            listeners.add(transferListener)
            delegate?.addTransferListener(transferListener)
        }
        override fun open(dataSpec: DataSpec): Long {
            val chosen = (if (dataSpec.uri.toString() == subtitleUrl) {
                subtitle
            } else {
                base
            }).createDataSource()
            listeners.forEach { chosen.addTransferListener(it) }
            delegate = chosen
            return chosen.open(dataSpec)
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            delegate?.read(buffer, offset, length) ?: -1
        override fun getUri(): Uri? = delegate?.uri
        override fun getResponseHeaders(): Map<String, List<String>> =
            delegate?.responseHeaders ?: emptyMap()
        override fun close() {
            delegate?.close()
            delegate = null
        }
    }

    private class SubtitleHeadersDataSourceFactory(
        private val base: DataSource.Factory,
        private val subtitle: DataSource.Factory,
        private val subtitleUrl: String,
    ) : DataSource.Factory {
        override fun createDataSource(): DataSource =
            SubtitleHeadersDataSource(base, subtitle, subtitleUrl)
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
        DefaultMediaSourceFactory(dataFactory, extractorsFactory()).setLoadErrorHandlingPolicy(NoRetryNotFoundPolicy).apply {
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
     *  re-fetch at [posMs] keeps the position marker so a
     *  failure there recovers at that position. (v2.5.9) It is
     *  not a user seek, so it grants no recovery budget. */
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
        // (v2.5.9) Subtitle rebuild is a user action but not a
        // seek: position memory only, no budget grant.
        armResumeMarker(posMs.coerceAtLeast(0))
        errorSurfaced = false
        p.seekTo(posMs)
        p.prepare()
        if (playWhenReady) p.play() else p.pause()
        // (v2.5.9) Fresh watchdog/deadline window for the
        // re-prepare (it previously inherited the old armed-at
        // instant, so the first-frame deadline could fire
        // immediately or, with playerError set, never).
        armStallWatchdog()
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
        softwareDecoding: String = "auto",
        subtitleHeaders: Map<String, String> = emptyMap(),
    ) {
        // (v1.0.13 P2-B T1) Log every player.play() entry (token-redacted):
        // a second play path, if one exists, becomes visible here.
        EngineLogger.log("player", "player.play() entry url=${redactUrlForLog(link.url)} source=${link.source}")
        // (v1.0.28 E-F6) Subtitle temp file is written here, on the
        // calling (bridge IO) thread — never inside the posted block
        // on the main thread. Fixed names, max 2 files, no accumulation.
        val prewrittenSubtitleFile = if (subtitleText != null) writeSubtitleFile(subtitleText) else null
        mainHandler.post {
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
            pendingSoftwareDecoding = softwareDecoding
            // (v1.0.28 item 1) A changed bufDisk rebuilds the cache
            // too (same shape as the buffer-level check): releaseNow()
            // drops the player + its SimpleCache, and ensurePlayer
            // rebuilds with the new size. The RAM streaming buffers
            // (loadControlFor) are untouched — disk cache and RAM
            // buffer are different things.
            if (player != null && ((builtBufferLevel != null && builtBufferLevel != bufferLevel) ||
                (builtSoftwareDecoding != null && builtSoftwareDecoding != softwareDecoding) ||
                (builtCacheSizeBytes != null && builtCacheSizeBytes != cacheSizeBytes))) {
                releaseNow()
            }
            // (v1.0.12 §8/§9) Fresh per-play diagnostics + recovery budget.
            diagVisibleLogged = false
            // (v2.4.7 buffering audit) Same-source seek recovery
            // budget is per play; it used to leak across titles,
            // so a later title resuming at the same position
            // silently skipped its same-source attempt.
            seekRecoveryTriedForMs = -1L
            bufferingEntriesThisPlay = 0
            lastLoggedVideoFormat = ""
            surfaceAvailableEmitted = false
            surfaceRecoveriesThisPlay = 0
            // (v1.0.25 D) A new play / server switch must not compute any
            // aspect transform against the previous video's size: clear it
            // now. onVideoSizeChanged restores the real size when it lands;
            // until then applyAspectTransform writes the defined identity
            // transform, never the stale one.
            lastVideoW = 0
            lastVideoH = 0
            lastDisplayVideoW = 0
            lastDisplayVideoH = 0
            // (v2.1.53 pinch zoom) A new play starts un-zoomed.
            userZoom = 1f
            // (TEST-D2 portrait swipe) A new play starts centred:
            // the committed swipe's exit offset ends here, while
            // the surface is still gated hidden for the new frame.
            resetSwipeOffset()
            applyAspectTransform()
            ensurePlayer(cacheSizeBytes)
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
            seekBudgetArmed = false
            userPaused = false
            errorSurfaced = false
            recoveryInFlight = false
            // (v2.6.5 playback) Live state belongs to the previous
            // title until this one's timeline lands.
            lastIsLive = false
            pendingLiveResumeCorrection = false
            currentSubtitleText = subtitleText
            currentSubtitleLang = subtitleLang
            currentSubtitleUrl = subtitleUrl
            currentSubtitleHeaders = if (subtitleUrl != null) subtitleHeaders else emptyMap()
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
            val capH = effectiveCapH(link)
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
            // (v2.1.88) No tunneling / no audio offload: both hand
            // the clock to hardware paths that can freeze position
            // while claiming to play. Prefer an H.264 rendition
            // when a manifest offers both H.264 and HEVC — the
            // HEVC hardware path is the frozen one on marginal
            // decoders; an explicit quality pin still wins.
            // Tunneling is never enabled here; it stays off.
            tspBuilder.setAudioOffloadPreferences(
                TrackSelectionParameters.AudioOffloadPreferences.Builder()
                    .setAudioOffloadMode(
                        TrackSelectionParameters.AudioOffloadPreferences
                            .AUDIO_OFFLOAD_MODE_DISABLED,
                    )
                    .build(),
            )
            // (v2.3.8 regression revert) v2.3.6 dropped this
            // H.264 preference for mirror links (Netflix/Prime/
            // Disney/Hotstar) so adaptive selection could pick
            // lower-bitrate HEVC; the owner then reported those
            // providers no longer playing — the frozen HEVC
            // hardware path this preference was added for in
            // v2.1.88. Restored for EVERY link, exactly as
            // v2.3.5; an explicit quality pin still wins. Never
            // drop it again without phone-log proof.
            tspBuilder.setPreferredVideoMimeType(MimeTypes.VIDEO_H264)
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
        // (v2.6.5 playback) A saved resume position (not a queued
        // user seek) on a stream that proves live is corrected to
        // the live edge once the timeline lands; with no resume
        // position the live configuration already starts there.
        pendingLiveResumeCorrection = queuedSeekMs == null && startAtMs > 0
        // (v2.5.9) Every prepare here is engine-driven (initial
        // resume, retry link, queued seek applied before the
        // first frame): position memory only. It must never arm
        // budget replenishment — that re-arm on every retry was
        // the unbounded recovery loop.
        errorSurfaced = false
        userPaused = false
        if (effectiveStartMs > 0) {
            // (v2.1.64 seek-restart) Arm the position marker for
            // the start/resume position too: an error while
            // buffering there must recover at this position, not
            // at whatever positionMs() happens to hold.
            armResumeMarker(effectiveStartMs)
            lastPosMs = effectiveStartMs
            p.seekTo(effectiveStartMs)
        } else {
            seekAwaitingPlaybackMs = -1L
            seekBudgetArmed = false
        }
        // (v2.6.5 playback) Timeline already known live (cached
        // manifest / server switch): correct now, no need to
        // wait for the next timeline update.
        if (pendingLiveResumeCorrection && p.isCurrentMediaItemLive) {
            lastIsLive = true
            correctLiveResumeIfNeeded(p)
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
                // (v2.6.5 playback) Sniff the real format
                // (VTT/ASS/TTML/SRT), not just WEBVTT-vs-SRT.
                val subMime = subtitleMimeForText(subtitleText)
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
            // (v2.6.5 playback) Extension map ignoring
            // query/fragment: .ass/.ssa/.ttml/.dfxp/.vtt/.srt.
            val subMime = subtitleMimeForUrl(subtitleUrl)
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
            // (v2.6.5 playback) The temp file extension follows
            // the sniffed format, matching the declared MIME.
            val ext = when (subtitleMimeForText(text)) {
                MimeTypes.TEXT_VTT -> "vtt"
                MimeTypes.TEXT_SSA -> "ass"
                MimeTypes.APPLICATION_TTML -> "ttml"
                else -> "srt"
            }
            val f = File(context.cacheDir, "zp-sub.$ext")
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
            val p = player ?: return@post
            if (wantId == null) {
                val capH = currentLink?.let { effectiveCapH(it) } ?: 0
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
    fun setSubtitleUrl(
        url: String?,
        lang: String?,
        headers: Map<String, String> = emptyMap(),
    ) {
        mainHandler.post {
            val p = player ?: return@post
            val link = currentLink ?: return@post
            // (v1.0.28 E-F3) Dedupe: same URL + language already active.
            if (url == currentSubtitleUrl && lang == currentSubtitleLang &&
                currentSubtitleText == null && headers == currentSubtitleHeaders
            ) return@post
            currentSubtitleText = null
            currentSubtitleUrl = url
            currentSubtitleLang = lang
            currentSubtitleHeaders = headers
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
            currentSubtitleHeaders = emptyMap()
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
            val p = player ?: return@post
            val link = currentLink ?: return@post
            // (v1.0.28 E-F3) Dedupe: re-selecting the already-active
            // subtitle must not re-fetch the manifest + re-buffer.
            if (text == currentSubtitleText && lang == currentSubtitleLang && currentSubtitleUrl == null) return@post
            currentSubtitleText = text
            currentSubtitleUrl = null
            currentSubtitleLang = lang
            currentSubtitleHeaders = emptyMap()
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

    /** (v2.3.7) Effective ABR height cap: the lower of the
     *  link's own quality and the user's resolution setting;
     *  0 only when both are unknown/Auto. An explicit
     *  rendition pick in the Quality panel still wins (it
     *  re-sets max size to that rendition's height). */
    private fun effectiveCapH(link: PlayLink): Int {
        val linkCap = resolutionHeightFor(link.qualityLabel)
        val settingCap = link.maxHeightCap
        return when {
            linkCap > 0 && settingCap > 0 -> minOf(linkCap, settingCap)
            else -> maxOf(linkCap, settingCap)
        }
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
                path.endsWith(".mov") -> "video/quicktime"
                path.endsWith(".ts") -> MimeTypes.VIDEO_MP2T
                path.endsWith(".flv") -> MimeTypes.VIDEO_FLV
                else -> MimeTypes.VIDEO_MP4
            }
        }
        else -> null
    }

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
            if (action == "volume") pendingVolume = (value ?: 1.0).toFloat().coerceIn(0f, 2f)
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
            when (action) {
                "pause" -> {
                    userPaused = true
                    p?.pause()
                }
                "resume" -> {
                    userPaused = false
                    // Fresh first-frame window from the resume,
                    // not from the prepare the user paused over.
                    if (awaitingFirstFrame) {
                        firstFrameArmedAtMs =
                            android.os.SystemClock.elapsedRealtime()
                        firstFrameDeadlineMs = 20_000L
                        firstFrameLastBufferedMs = -1L
                        firstFrameBufferedBaselineMs = -1L
                    }
                    p?.play()
                }
                "toggle" -> if (p?.isPlaying == true) {
                    userPaused = true
                    p.pause()
                } else {
                    userPaused = false
                    if (awaitingFirstFrame) {
                        firstFrameArmedAtMs =
                            android.os.SystemClock.elapsedRealtime()
                        firstFrameDeadlineMs = 20_000L
                        firstFrameLastBufferedMs = -1L
                        firstFrameBufferedBaselineMs = -1L
                    }
                    p?.play()
                }
                "seek" -> {
                    val target = ((value ?: 0.0) * 1000).toLong()
                    val dur = p?.duration ?: 0L
                    val clamped = target.coerceIn(0, if (dur > 0) dur else target)
                    armUserSeekMarker(clamped)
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
                    // (v2.6.5 playback) Level 0..2: >1 is system
                    // max + LoudnessEnhancer boost (swipe parity).
                    applyVolumeLevel((value ?: 1.0).toFloat())
                }
                "volumeBoost" -> {
                    // (v2.6.5 playback) Gesture boost only: the
                    // gesture controller already set the system
                    // stream; this must not touch it again (a
                    // boost-off send would undo a same-swipe
                    // system-volume reduction).
                    val boost = (value ?: 1.0).toFloat().coerceIn(1f, 2f)
                    applyVolumeBoost(boost)
                    if (boost > 1f) {
                        lastVolume = boost
                        muted = false
                    } else if (lastVolume > 1f) {
                        // Back to plain system level.
                        val am = try {
                            context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                        } catch (e: Exception) { null }
                        val max = am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                            ?.coerceAtLeast(1) ?: 1
                        val cur = am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: max
                        lastVolume = cur.toFloat() / max
                        muted = lastVolume <= 0f
                    }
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
                        applySystemVolume(0f)
                        lastVolume = 0f
                        p?.volume = 1f
                    } else {
                        // (v2.6.5 playback) Unmute restores the
                        // pre-mute level including any boost.
                        applyVolumeLevel(preMuteVolume)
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
        .put("playWhenReady", lastPlayWhenReady)
        .put("engine", "exo")
        .put("buffering", lastBuffering)
        .put("posSec", (lastPosMs / 1000).toInt())
        .put("durSec", (lastDurMs / 1000).toInt())
        .put("bufferedSec", (lastBufferedMs / 1000).toInt())
        .put("rate", lastRate.toDouble())
        .put("volume", lastVolume.toDouble())
        .put("live", lastIsLive)
        .put("videoW", lastVideoW)
        .put("videoH", lastVideoH)
        .put("displayVideoW", lastDisplayVideoW)
        .put("displayVideoH", lastDisplayVideoH)
        .put("playGeneration", playGeneration)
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
            val p = player
            var volumeOnly = false
            pendingVolume?.let { v ->
                pendingVolume = null
                volumeOnly = pendingSeekSec == null
                applyVolumeLevel(v)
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
                    armUserSeekMarker(target)
                    lastPosMs = target
                    p?.seekTo(target)
                } else if (!hasActiveMedia() && currentLink != null) {
                    queuedSeekSec = sec
                    armUserSeekMarker((sec * 1000).toLong().coerceAtLeast(0))
                    EngineLogger.log("player", "control seek queued during recovery")
                } else if (!hasActiveMedia()) {
                    pendingSeekSec = null
                    seekAwaitingPlaybackMs = -1L
                    seekBudgetArmed = false
                    EngineLogger.log("player", "control seek rejected — no active media (playback_error)")
                } else if (p != null && !p.isCurrentMediaItemSeekable) {
                    // (v2.1.64 seek-restart) Same guard as control():
                    // seekTo() on a non-seekable window lands at 0.
                    pendingSeekSec = null
                    val target = (sec * 1000).toLong().coerceAtLeast(0)
                    armUserSeekMarker(target)
                    queueSeekSec(sec)
                    EngineLogger.log("player", "control seek queued — timeline not seekable targetMs=$target")
                } else {
                    pendingSeekSec = null
                    val target = (sec * 1000).toLong()
                    val dur = p?.duration ?: 0L
                    val clamped = target.coerceIn(0, if (dur > 0) dur else target)
                    armUserSeekMarker(clamped)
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

    /** (v2.1.41, v2.5.9) Consume the pending EXPLICIT user-seek
     *  target on the first error after that seek — the only
     *  signal that replenishes the recovery budget. Null when
     *  the marker is engine-driven position memory (initial
     *  resume / retry prepare / recovery re-prepare / subtitle
     *  rebuild), when none is pending, or when stale >90 s.
     *  One-shot either way: recovery retries at the target do
     *  not re-grant the budget. Resume position for engine-
     *  driven failures comes from positionMs()/lastPosMs, which
     *  every prepare/recovery sets to the target. */
    fun consumeSeekAwaitingPlaybackMs(): Long? {
        val target = seekAwaitingPlaybackMs
        val armed = seekBudgetArmed
        seekAwaitingPlaybackMs = -1L
        seekBudgetArmed = false
        if (target < 0 || !armed) return null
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
            // (v2.6.5 playback) Live recovery goes to the live
            // edge, not the pre-error position (the window has
            // moved on; seeking it rebuffers/behind-window
            // errors). A queued user seek still wins.
            val liveRecovery = lastIsLive && queuedSeekMs == null
            try {
                EngineLogger.log(
                    "player",
                    "same-source recovery prepare posMs=$targetMs playWhenReady=$playWhenReady live=$liveRecovery",
                )
                errorSurfaced = false
                p.prepare()
                if (liveRecovery) {
                    seekAwaitingPlaybackMs = -1L
                    p.seekToDefaultPosition()
                } else if (targetMs > 0) {
                    // (v2.1.64 seek-restart) Re-arm the POSITION
                    // marker: a SECOND failure at this same
                    // position must recover here, not at
                    // positionMs() (0/stale after IDLE) — the
                    // retry restarted from the beginning.
                    // (v2.5.9) This re-arm must NOT grant budget:
                    // seekBudgetArmed is left exactly as the
                    // explicit user seek (if any) set it, and the
                    // error hook already consumed it one-shot on
                    // the failure that brought us here. Re-arming
                    // the budget here was the unbounded loop.
                    seekAwaitingPlaybackMs = targetMs
                    seekAwaitingSinceMs = System.currentTimeMillis()
                    p.seekTo(targetMs)
                }
                if (playWhenReady) p.play() else p.pause()
                if (playWhenReady) armStallWatchdog()
                lastPosMs = if (liveRecovery) 0L else targetMs.coerceAtLeast(0)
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
            // Background pause is tap-to-resume (MainActivity
            // never auto-resumes): hold the first-frame deadline
            // like an explicit pause so recovery does not burn
            // attempts/deadline while the app is away. The
            // resume tap re-arms a fresh deadline window.
            userPaused = true
            player?.pause()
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
            lastPlaying = false
            try {
                player?.stop()
                player?.clearMediaItems()
            } catch (e: Exception) { }
            // (v2.1.29 seek-error) Nothing is loaded any more: a
            // pending same-source recovery or queued seek must not
            // resurrect playback after the user left the player.
            currentLink = null
            // (v2.10.0 CS parity) Cronet shutdown 60 s after
            // stop unless a new play claims the engine first.
            scheduleCronetShutdown()
            pendingSeekSec = null
            queuedSeekSec = null
            seekAwaitingPlaybackMs = -1L
            seekBudgetArmed = false
            userPaused = false
            errorSurfaced = false
            recoveryInFlight = false
            // (v2.6.5 playback) Exit ends the boost and the live
            // session; the next play starts at plain system
            // volume / its own timeline.
            applyVolumeBoost(1f)
            if (lastVolume > 1f) lastVolume = 1f
            lastIsLive = false
            pendingLiveResumeCorrection = false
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
            seekBudgetArmed = false
            recoveryInFlight = false
            cacheExecutor.shutdown()
        }
    }

    private fun releaseNow() {
        stopTicker()
        disarmStallWatchdog()
        // (v2.6.5 playback) The enhancer is bound to the dying
        // player's audio session; a rebuilt player re-attaches
        // via onAudioSessionIdChanged if a boost is set again.
        releaseVolumeBoost()
        lastIsLive = false
        pendingLiveResumeCorrection = false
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
