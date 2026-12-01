package com.lagradost.cloudstream3.utils.videoskip

/**
 * (audit W10-3) Minimal host-compatibility stub for upstream's
 * VideoSkipStamp (utils/videoskip/SkipAPI.kt), following the
 * in-tree TmdbProvider/CS3IPlayer stub pattern. Upstream's version
 * carries a SkipStamp (type/startMs/endMs/label) plus a uiText that
 * resolves Android string resources (R.string.skip_type_format)
 * this build does not ship; neither is vendored. The timestamp field
 * is String? here (upstream: SkipStamp) and no code in this build
 * constructs or reads it.
 *
 * No plugin references this class (it is absent from the 0.2.10
 * sweep's missing table); it exists only so the vendored IPlayer's
 * TimestampInvokedEvent/TimestampSkippedEvent compile with their
 * upstream shape.
 */
data class VideoSkipStamp(
    val timestamp: String?,
    val skipToNextEpisode: Boolean,
    val source: String,
)
