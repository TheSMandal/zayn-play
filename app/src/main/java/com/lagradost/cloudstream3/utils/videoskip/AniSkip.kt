package com.lagradost.cloudstream3.utils.videoskip

import com.fasterxml.jackson.annotation.JsonProperty
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// (v2.5.4, step 2) CloudStream AniSkip.kt, ids/season/episode
// passed directly (see VideoSkipStamp.kt). GPLv3, via
// https://github.com/saikou-app/saikou as upstream notes.
class AniSkip : SkipAPI() {
    override val name: String = "AniSkip"
    override val supportedTypes: Set<TvType> = setOf(TvType.Anime, TvType.OVA)

    override suspend fun stamps(
        ids: SkipIds,
        type: TvType,
        season: Int?,
        episode: Int?,
        episodeDurationMs: Long
    ): List<SkipStamp>? {
        val malId = ids.malId?.toIntOrNull() ?: return null
        val ep = episode ?: return null
        val url =
            "https://api.aniskip.com/v2/skip-times/$malId/$ep?types[]=ed&types[]=mixed-ed&types[]=mixed-op&types[]=op&types[]=recap&episodeLength=${episodeDurationMs / 1000L}"
        val response = app.get(url).parsed<AniSkipResponse>()
        return response.results?.mapNotNull { stamp ->
            val skipType = when (stamp.skipType) {
                "op" -> SkipType.Opening
                "ed" -> SkipType.Ending
                "recap" -> SkipType.Recap
                "mixed-ed" -> SkipType.MixedEnding
                "mixed-op" -> SkipType.MixedOpening
                else -> null
            } ?: return@mapNotNull null
            SkipStamp(
                type = skipType,
                startMs = (stamp.interval.startTime * 1000.0).toLong(),
                endMs = (stamp.interval.endTime * 1000.0).toLong(),
            )
        }
    }

    @Serializable
    data class AniSkipResponse(
        @JsonProperty("found") @SerialName("found") val found: Boolean,
        @JsonProperty("results") @SerialName("results") val results: List<Stamp>?,
        @JsonProperty("message") @SerialName("message") val message: String?,
        @JsonProperty("statusCode") @SerialName("statusCode") val statusCode: Int,
    )

    @Serializable
    data class Stamp(
        @JsonProperty("interval") @SerialName("interval") val interval: AniSkipInterval,
        @JsonProperty("skipType") @SerialName("skipType") val skipType: String,
        @JsonProperty("skipId") @SerialName("skipId") val skipId: String,
        @JsonProperty("episodeLength") @SerialName("episodeLength") val episodeLength: Double,
    )

    @Serializable
    data class AniSkipInterval(
        @JsonProperty("startTime") @SerialName("startTime") val startTime: Double,
        @JsonProperty("endTime") @SerialName("endTime") val endTime: Double,
    )
}
