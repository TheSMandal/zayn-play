package com.lagradost.cloudstream3.ui.player

/**
 * (audit W10-3) Vendored from upstream CloudStream
 * (app/src/main/java/com/lagradost/cloudstream3/ui/player/SubtitleOffsetItemAdapter.kt),
 * verbatim: the cue type IPlayer returns from getSubtitleCues().
 * No plugin references it directly (it is absent from the 0.2.10
 * sweep's missing table); it exists only so the vendored IPlayer
 * compiles with its upstream shape.
 */
data class SubtitleCue(val startTimeMs: Long, val durationMs: Long, val text: List<String>) {
    val endTimeMs = startTimeMs + durationMs
}
