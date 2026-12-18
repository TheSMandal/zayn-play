package com.lagradost.cloudstream3.utils.videoskip

import com.fasterxml.jackson.annotation.JsonProperty
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.app
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** (v2.5.4, step 2) CloudStream TheIntroDBSkip.kt.
 *  https://theintrodb.org/docs */
class TheIntroDBSkip : SkipAPI() {
    override val name = "TheIntroDB"
    override val supportedTypes = setOf(
        TvType.TvSeries, TvType.Cartoon, TvType.Anime, TvType.Movie,
        TvType.AsianDrama
    )

    val mainUrl = "https://api.theintrodb.org"

    override suspend fun stamps(
        ids: SkipIds,
        type: TvType,
        season: Int?,
        episode: Int?,
        episodeDurationMs: Long
    ): List<SkipStamp>? {
        val idSuffix =
            ids.tmdbId?.takeIf { it.isNotBlank() }?.let { tmdbId -> "tmdb_id=$tmdbId" }
                ?: ids.imdbId?.takeIf { it.isNotBlank() }?.let { imdbId -> "imdb_id=$imdbId" }
                ?: return null
        val isMovie = type == TvType.Movie || type == TvType.AnimeMovie
        val url = if (isMovie) {
            "$mainUrl/v4/media?$idSuffix"
        } else {
            val s = season ?: return null
            val ep = episode ?: return null
            "$mainUrl/v4/media?$idSuffix&season=$s&episode=$ep"
        }
        val root = app.get(url).parsed<Root>()
        return arrayOf(
            root.intro to SkipType.Intro,
            root.credits to SkipType.Credits,
            root.recap to SkipType.Recap,
            root.preview to SkipType.Preview
        ).flatMap { (list, stampType) ->
            list.map { stamp ->
                SkipStamp(
                    stampType,
                    stamp.startMs ?: 0L,
                    stamp.endMs ?: episodeDurationMs
                )
            }
        }
    }

    @Serializable
    data class Root(
        @JsonProperty("type") @SerialName("type") val type: String,
        @JsonProperty("intro") @SerialName("intro") val intro: List<Stamp> = emptyList(),
        @JsonProperty("recap") @SerialName("recap") val recap: List<Stamp> = emptyList(),
        @JsonProperty("credits") @SerialName("credits") val credits: List<Stamp> = emptyList(),
        @JsonProperty("preview") @SerialName("preview") val preview: List<Stamp> = emptyList(),
    )

    @Serializable
    data class Stamp(
        @JsonProperty("start_ms") @SerialName("start_ms") val startMs: Long?,
        @JsonProperty("end_ms") @SerialName("end_ms") val endMs: Long?,
    )
}
