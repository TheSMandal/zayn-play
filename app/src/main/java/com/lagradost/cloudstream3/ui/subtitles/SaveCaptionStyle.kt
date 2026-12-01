package com.lagradost.cloudstream3.ui.subtitles

/**
 * (audit W10-3) Minimal host-compatibility stub for upstream's
 * SaveCaptionStyle (ui/subtitles/SubtitlesFragment.kt), following
 * the in-tree TmdbProvider/CS3IPlayer stub pattern. Only the scalar
 * style fields are carried, with upstream's names and types:
 * - upstream's `font: SubtitleFont?` is dropped — the enum
 *   references R.font.* entries this build does not ship;
 * - the media3 CaptionStyleCompat edge-type annotation is dropped
 *   with it (edgeType stays a plain Int);
 * - the Jackson/kotlinx-serialization annotations are dropped: no
 *   code in this build serialises a caption style.
 *
 * No plugin references this class (it is absent from the 0.2.10
 * sweep's missing table); it exists only so the vendored IPlayer
 * compiles with its upstream updateSubtitleStyle(style:
 * SaveCaptionStyle) signature. No code in this build constructs it
 * or applies it to a subtitle view.
 */
data class SaveCaptionStyle(
    val foregroundColor: Int,
    val backgroundColor: Int,
    val windowColor: Int,
    val edgeType: Int,
    val edgeColor: Int,
    val typefaceFilePath: String?,
    val elevation: Int, // in dp
    val fixedTextSize: Float?, // in sp
    val edgeSize: Float? = null,
    val removeCaptions: Boolean = false,
    val removeBloat: Boolean = true,
    /** Apply caps lock to the text */
    val upperCase: Boolean = false,
    /** Apply bold to the text */
    val bold: Boolean = false,
    /** Apply italic to the text */
    val italic: Boolean = false,
    /** in px, background radius, aka how round the background (backgroundColor) on each row is */
    val backgroundRadius: Float? = null,
    /** The SSA_ALIGNMENT */
    val alignment: Int? = null,
)
