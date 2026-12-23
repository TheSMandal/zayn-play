package app.netlify.zaynplay.ui.player

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import kotlin.math.roundToInt

/**
 * (Phase 5B native Player) Player models, ported from NuvioMobile
 * (https://github.com/NuvioMedia/NuvioMobile, 1.1.0-beta.4, GPL-3.0).
 * Zayn Play is GPL-3.0 (same licence as its CloudStream base), so this
 * verbatim port is licence-compatible. Nuvio's files carry no per-file
 * copyright headers; the attribution lives here and in PlayerTheme.kt.
 *
 * Nuvio sources (all under composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/):
 * PlayerModels.kt, SubtitleAudioModels.kt, PlayerChapters.kt,
 * skip/SkipModels.kt, skip/InternalSkipAction.kt, PlayerSourcesPanel.kt
 * (PlayerCurrentStream), PlayerScreenSupport.kt (PlayerSideGesture /
 * PlayerSeekDirection / PlayerGestureMode / PlayerAccumulatedSeekState),
 * skip/PlayerNextEpisodeRules.kt (OUTRO_SEGMENT_TYPES, via InternalSkipAction).
 *
 * Adaptations (see the port report for the full list):
 * - PlayerLaunch / PlayerLaunchStore / PlaybackKey / iOS-only enums
 *   (IosVideoOutputPreset, IosToneMappingMode, …) NOT ported: Zayn has no
 *   launch-id navigation and no iOS target.
 * - SubtitleAppearance (ASS styling) NOT ported: no ASS renderer in Zayn.
 * - AddonSubtitle keeps Nuvio's shape; Zayn's addon subtitles come from
 *   the `links` bridge `subtitles` array (lang/url/source=provider).
 * - Zayn-only additions: PlayerBadge (quality chip), ZaynPlayerLink
 *   (Sources-panel row parsed from the `links` bridge reply),
 *   PlayerEpisode (Episodes-panel row; fed only when the page supplies an
 *   episode list — see PlayerViewModel), PlayerMediaInfo (trimmed to what
 *   Zayn's stateSnapshot reports).
 */

enum class PlayerResizeMode {
    Fit,
    Fill,
    Zoom,
    Stretch,
}

data class PlayerPlaybackSnapshot(
    val isLoading: Boolean = true,
    /** The engine is still opening the source and has not read its tracks yet. */
    val isOpening: Boolean = isLoading,
    val isPlaying: Boolean = false,
    val playWhenReady: Boolean = false,
    val isEnded: Boolean = false,
    val durationMs: Long = 0L,
    val positionMs: Long = 0L,
    val bufferedPositionMs: Long = 0L,
    val playbackSpeed: Float = 1f,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    /** Rotation-corrected display size (engine displayVideoW/H,
     *  from onVideoSizeChanged's unappliedRotationDegrees).
     *  0 until the engine reports a real video size; the raw
     *  videoWidth/videoHeight above stay the coded size (the
     *  quality chip derives from the coded height). Portrait
     *  decisions must use these, never the raw pair. */
    val displayVideoWidth: Int = 0,
    val displayVideoHeight: Int = 0,
    /** Engine play generation (bumped by every engine play()):
     *  lets the runtime tell a new mount's first real video size
     *  from the previous video's stale snapshots during resolve. */
    val playGeneration: Int = -1,
)

data class PlayerNowPlayingInfo(
    val title: String,
    val subtitle: String? = null,
    val artworkUrl: String? = null,
)

data class AudioTrack(
    val index: Int,
    val id: String,
    val label: String,
    val language: String? = null,
    val isSelected: Boolean = false,
    /** Real secondary detail for the row subtitle (codec / manifest
     *  label) — null hides the subtitle line. */
    val detail: String? = null,
)

data class SubtitleTrack(
    val index: Int,
    val id: String,
    val label: String,
    val language: String? = null,
    val isSelected: Boolean = false,
    val isForced: Boolean = false,
    val formatBadge: SubtitleFormatBadge? = null,
)

/** One real video rendition for the Quality panel (v2.1.29): label is
 *  the real resolution ("1080p"), detail the real dimensions/bitrate. */
data class VideoTrack(
    val index: Int,
    val id: String,
    val label: String,
    val detail: String? = null,
    val height: Int = 0,
    val isSelected: Boolean = false,
)

enum class SubtitleFormatBadge(val label: String) {
    ASS("ASS"),
    PGS("PGS"),
    VOBSUB("VobSub"),
    DVB("DVB"),
}

internal fun subtitleFormatBadgeForCodec(codec: String?): SubtitleFormatBadge? =
    when (codec?.trim()?.lowercase()) {
        "ass", "ssa" -> SubtitleFormatBadge.ASS
        "hdmv_pgs_subtitle", "pgssub" -> SubtitleFormatBadge.PGS
        "dvd_subtitle", "dvdsub" -> SubtitleFormatBadge.VOBSUB
        "dvb_subtitle", "dvbsub" -> SubtitleFormatBadge.DVB
        else -> null
    }

data class AddonSubtitle(
    val id: String,
    val url: String,
    val language: String,
    val display: String,
    val addonName: String? = null,
    val isSelected: Boolean = false,
    val label: String? = null,
    val title: String? = null,
    // (v2.11.2) Provider subtitle headers, carried to the player
    // so a Referer/Cookie-protected subtitle can load.
    val headers: Map<String, String> = emptyMap(),
)

const val SUBTITLE_DELAY_MIN_MS = -60_000
const val SUBTITLE_DELAY_MAX_MS = 60_000
const val SUBTITLE_DELAY_STEP_MS = 100
const val AUDIO_DELAY_MIN_MS = -60_000
const val AUDIO_DELAY_MAX_MS = 60_000
const val AUDIO_DELAY_STEP_MS = 25

internal const val SUBTITLE_OUTLINE_WIDTH_DEFAULT = 2
internal val subtitleOutlineWidthRange: IntRange = 1..5

/** Android font-size range for the subtitle style panel (Nuvio: 12..60sp). */
internal val subtitleFontSizeRangeSp: IntRange = 12..60

data class SubtitleStyleState(
    val textColor: Color = Color.White,
    val backgroundColor: Color = Color.Transparent,
    val outlineColor: Color = Color.Black,
    val outlineEnabled: Boolean = true,
    val outlineWidth: Int = SUBTITLE_OUTLINE_WIDTH_DEFAULT,
    val bold: Boolean = false,
    val fontSizeSp: Int = 18,
    val bottomOffset: Int = 20,
    val stripSdh: Boolean = false,
    val useForcedSubtitles: Boolean = true,
    val showOnlyPreferredLanguages: Boolean = false,
    // (v2.1.29) Settings subtitle appearance, seeded by
    // loadPlayerSettings: subPosV ("top"|"middle"|"bottom"),
    // subPosH ("left"|"center"|"right"), subStyle
    // ("outline"|"shadow"|"raised"|"depressed"|"none"). The style
    // panel has no controls for these three, so resetAppearance
    // keeps them (Settings stays the source of truth for them).
    val verticalPosition: String = "bottom",
    val horizontalPosition: String = "center",
    val edgeStyle: String = "outline",
) {
    companion object {
        val DEFAULT = SubtitleStyleState()
    }

    /** Nuvio's resetAppearance(): back to the default colours/size/outline. */
    fun resetAppearance(): SubtitleStyleState = DEFAULT.copy(
        stripSdh = stripSdh,
        useForcedSubtitles = useForcedSubtitles,
        showOnlyPreferredLanguages = showOnlyPreferredLanguages,
        verticalPosition = verticalPosition,
        horizontalPosition = horizontalPosition,
        edgeStyle = edgeStyle,
    )
}

val SubtitleColorSwatches = listOf(
    Color.White,
    Color(0xFFFFD700),
    Color(0xFF00E5FF),
    Color(0xFFFF5C5C),
    Color(0xFF00FF88),
    Color(0xFF9B59B6),
    Color(0xFFF97316),
    Color(0xFF22C55E),
    Color(0xFF3B82F6),
    Color.Black,
)

val SubtitleBackgroundColorSwatches = listOf(
    Color.Transparent,
    Color.Black.copy(alpha = 0.55f),
    Color(0xFF111827).copy(alpha = 0.72f),
    Color(0xFF7F1D1D).copy(alpha = 0.68f),
    Color(0xFF064E3B).copy(alpha = 0.68f),
    Color(0xFF1E3A8A).copy(alpha = 0.68f),
)

fun Color.toStorageHexString(): String {
    fun component(value: Float): String =
        (value * 255f).roundToInt().coerceIn(0, 255).toString(16).padStart(2, '0').uppercase()

    return buildString {
        append('#')
        append(component(alpha))
        append(component(red))
        append(component(green))
        append(component(blue))
    }
}

fun subtitleColorFromStorage(value: String?): Color? {
    val normalized = value
        ?.trim()
        ?.removePrefix("#")
        ?.takeIf { it.length == 6 || it.length == 8 }
        ?: return null

    val argb = if (normalized.length == 6) {
        "FF$normalized"
    } else {
        normalized
    }

    val parsed = argb.toLongOrNull(16) ?: return null
    return Color(
        red = ((parsed shr 16) and 0xFF).toFloat() / 255f,
        green = ((parsed shr 8) and 0xFF).toFloat() / 255f,
        blue = (parsed and 0xFF).toFloat() / 255f,
        alpha = ((parsed shr 24) and 0xFF).toFloat() / 255f,
    )
}

/** A chapter of the playing file, as its container lists it. */
@Immutable
data class PlayerChapter(
    val startMs: Long,
    val title: String?,
)

internal object PlayerChapters {

    /** Going back within this much of a chapter's start goes to the chapter before, as in mpv. */
    const val PREVIOUS_RESTART_THRESHOLD_MS = 3_000L

    /**
     * Sorted, one per start time, and only when there are at least two: a lone chapter (often a
     * single "Chapter 1" at 0) has nothing to skip to.
     */
    fun normalize(chapters: List<PlayerChapter>): List<PlayerChapter> {
        val sorted = chapters
            .filter { it.startMs >= 0L }
            .sortedBy { it.startMs }
            .distinctBy { it.startMs }
        return if (sorted.size < 2) emptyList() else sorted
    }

    /** Index of the chapter playing at [positionMs], or -1 before the first one starts. */
    fun indexAt(chapters: List<PlayerChapter>, positionMs: Long): Int =
        chapters.indexOfLast { it.startMs <= positionMs }

    fun nextStartMs(chapters: List<PlayerChapter>, positionMs: Long): Long? =
        chapters.firstOrNull { it.startMs > positionMs }?.startMs

    /** The current chapter's start, or the one before when [positionMs] is right after that start. */
    fun previousStartMs(chapters: List<PlayerChapter>, positionMs: Long): Long? {
        val index = indexAt(chapters, positionMs)
        if (index < 0) return null
        val current = chapters[index].startMs
        if (positionMs - current > PREVIOUS_RESTART_THRESHOLD_MS || index == 0) return current
        return chapters[index - 1].startMs
    }
}

// --- Skip intro / next episode (Nuvio skip/SkipModels.kt, verbatim) ---

data class SkipInterval(
    val startTime: Double,
    val endTime: Double,
    val type: String,
    val provider: String,
)

data class NextEpisodeInfo(
    val videoId: String,
    val season: Int,
    val episode: Int,
    val title: String,
    val thumbnail: String?,
    val overview: String?,
    val released: String?,
    val hasAired: Boolean,
    val isWatched: Boolean,
    val unairedMessage: String?,
)

internal data class InternalSkipAction(
    val targetMs: Long,
    val skipsToPostCredits: Boolean,
)

/** Nuvio skip/PlayerNextEpisodeRules.kt: segment types that can have a post-credits tail. */
internal val OutroSegmentTypes = setOf("outro", "ed", "mixed-ed", "credits", "movie-credits")

/** Nuvio watching/WatchingPolicies.kt: durations under 121 s are placeholder files. */
internal fun isShortPlaceholderDuration(durationMs: Long): Boolean =
    durationMs in 1 until 121_000L

internal fun SkipInterval.internalSkipAction(
    intervals: List<SkipInterval>,
    durationMs: Long = 0L,
): InternalSkipAction? {
    if (isShortPlaceholderDuration(durationMs)) return null
    val normalizedType = type.trim().lowercase()
    if (normalizedType == "post-credits") return null
    val isMovieCredits = normalizedType == "movie-credits"
    // Episode providers may use Double.MAX_VALUE as an open-ended segment sentinel.
    if (isMovieCredits && !hasValidSeekTimes()) return null
    // Repository intervals (including post-credits) remain intact for external players.
    val canHavePostCredits = isMovieCredits || normalizedType in OutroSegmentTypes
    val scene = if (canHavePostCredits) {
        intervals.filter {
            it.type.trim().lowercase() == "post-credits" && it.hasValidSeekTimes() &&
                it.startTime >= endTime &&
                (durationMs <= 0L || it.startTime < durationMs / 1000.0)
        }.minByOrNull { it.startTime }
    } else null
    val hasPostCreditsTail = canHavePostCredits && hasValidSeekTimes() && durationMs > 0L &&
        durationMs - (endTime * 1000.0).toLong() > POST_CREDITS_GAP_MS
    return InternalSkipAction(
        targetMs = ((scene?.startTime ?: endTime) * 1000.0).toLong(),
        skipsToPostCredits = scene != null || hasPostCreditsTail,
    )
}

private const val POST_CREDITS_GAP_MS = 5_000L

private fun SkipInterval.hasValidSeekTimes(): Boolean =
    startTime.isFinite() && endTime.isFinite() && startTime >= 0 && endTime > startTime &&
        endTime * 1000.0 < Long.MAX_VALUE.toDouble()

// --- Gesture state (Nuvio PlayerScreenSupport.kt, verbatim) ---

internal enum class PlayerSideGesture {
    Brightness,
    Volume,
}

internal enum class PlayerSeekDirection {
    Backward,
    Forward,
}

internal enum class PlayerGestureMode {
    HorizontalSeek,
    Brightness,
    Volume,

    /** Portrait-only centre vertical swipe: up = next episode,
     *  down = previous episode (PlayerSurfaceGestures). */
    CentreEpisodeSwipe,
}

internal data class PlayerAccumulatedSeekState(
    val direction: PlayerSeekDirection,
    val baselinePositionMs: Long,
    val amountMs: Long,
)

// --- Zayn-only models ---

/** One badge chip above the timeline (Nuvio shows codec/HDR/audio badges from
 *  its badge-rule engine; Zayn has no such engine, so the only badge fed
 *  today is the quality label from the engine stateSnapshot, e.g. "1080p"). */
data class PlayerBadge(val label: String)

/**
 * One row of the Sources panel, parsed from the Zayn `links` bridge reply
 * (ZaynEngine.links: index/source/name/url/quality/qualityLabel/type).
 * The panel is fed only when the host supplies the current play params
 * (see PlayerViewModel); until then the list is empty and the panel shows
 * its empty state — the Sources action never appears with no data.
 */
data class ZaynPlayerLink(
    val index: Int,
    val source: String,
    val name: String,
    val url: String,
    val qualityLabel: String,
    val type: String,
    // (v2.2.7) Numeric quality for explicit-pick identity
    // (linkUrl + linkSource + linkQuality), not index alone.
    val quality: Int = 0,
)

/** One row of the Episodes panel. Fed only when the page supplies an
 *  episode list (see PlayerViewModel); until then the list is empty and
 *  the Episodes action never appears. */
data class PlayerEpisode(
    val id: String,
    val season: Int?,
    val episode: Int?,
    val title: String,
    val thumbnail: String?,
    val overview: String?,
    val released: String?,
    // (v2.1.29) Anime dub status ("subbed" | "dubbed" | null) from
    // the details reply, carried so Next-episode stays within the
    // same dub instead of jumping to the other dub's list.
    val dub: String? = null,
)

/** The stream currently playing, for the Sources panel's "Playing" marker
 *  (Nuvio PlayerSourcesPanel.kt PlayerCurrentStream, verbatim). */
data class PlayerCurrentStream(
    val url: String? = null,
    val name: String? = null,
    val description: String? = null,
    val addonId: String? = null,
    val infoHash: String? = null,
    val fileIdx: Int? = null,
    val filename: String? = null,
)

/**
 * Media info for the Stream Info overlay (Nuvio PlayerMediaInfo.kt,
 * trimmed). Zayn's engine reports only videoW/videoH (stateSnapshot) and
 * the quality label, so codec / frame-rate / bitrate / audio fields stay
 * null and their rows are hidden — the overlay shows exactly what the
 * engine knows, never invented values.
 */
data class PlayerMediaInfo(
    val videoCodec: String? = null,
    val videoWidth: Int? = null,
    val videoHeight: Int? = null,
    val videoFrameRate: Float? = null,
    val videoBitrate: Int? = null,
    val audioCodec: String? = null,
    val audioChannels: Int? = null,
    val audioSampleRate: Int? = null,
)
