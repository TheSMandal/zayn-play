package com.lagradost.cloudstream3.utils.videoskip

import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.mvvm.safeAsync
import java.util.concurrent.ConcurrentHashMap

/**
 * (v2.5.4, step 2) CloudStream's video-skip engine
 * (utils/videoskip/SkipAPI.kt upstream), adapted only where Zayn
 * has no equivalent: upstream SkipType carries an Android string
 * resource and VideoSkipStamp a uiText — Zayn's player UI is its
 * own (the existing Skip Intro button), so the type is a plain
 * enum and no UI text is carried. Upstream stamps() takes a
 * LoadResponse + ResultEpisode; Zayn's play bridge carries the
 * provider url + season/episode, and the engine caches the
 * LoadResponse's sync ids at Details time, so stamps() takes
 * those ids directly. The API order, supported types, cache and
 * skip-to-next-episode rule are upstream's. AnimeSkip is not
 * included: it needs a user AnimeSkip account API key, which
 * Zayn has no account section for (honest limit, not faked).
 */
enum class SkipType {
    Opening,
    Ending,
    Recap,
    MixedOpening,
    MixedEnding,
    Credits,
    Intro,
    Preview,
}

data class SkipStamp(
    val type: SkipType,
    val startMs: Long,
    val endMs: Long,
    val label: String? = null,
)

data class VideoSkipStamp(
    val timestamp: SkipStamp,
    val skipToNextEpisode: Boolean,
    val source: String,
)

/** The sync ids a provider's LoadResponse carried (MAL / IMDb /
 *  TMDB), cached by the engine when Details loads. */
data class SkipIds(
    val malId: String? = null,
    val imdbId: String? = null,
    val tmdbId: String? = null,
) {
    val isEmpty: Boolean
        get() = malId.isNullOrBlank() && imdbId.isNullOrBlank() && tmdbId.isNullOrBlank()
}

abstract class SkipAPI {
    open val name: String = "NONE"
    abstract val supportedTypes: Set<TvType>

    @Throws
    open suspend fun stamps(
        ids: SkipIds,
        type: TvType,
        season: Int?,
        episode: Int?,
        episodeDurationMs: Long,
    ): List<SkipStamp>? {
        throw NotImplementedError()
    }

    companion object {
        private val skipApis: List<SkipAPI> = listOf(AniSkip(), TheIntroDBSkip(), IntroDbSkip())
        private val cachedStamps = ConcurrentHashMap<String, List<VideoSkipStamp>>()

        suspend fun videoStamps(
            cacheKey: String,
            ids: SkipIds,
            type: TvType,
            season: Int?,
            episode: Int?,
            episodeDurationMs: Long,
            hasNextEpisode: Boolean,
        ): List<VideoSkipStamp> {
            cachedStamps[cacheKey]?.let { return it }
            for (api in skipApis) {
                if (!api.supportedTypes.contains(type)) continue
                val stamps = safeAsync { api.stamps(ids, type, season, episode, episodeDurationMs) }
                if (stamps.isNullOrEmpty()) continue
                return stamps.map { stamp ->
                    VideoSkipStamp(
                        timestamp = stamp,
                        skipToNextEpisode = hasNextEpisode && episodeDurationMs - stamp.endMs < 20_000L,
                        source = api.name
                    )
                }.also { cachedStamps[cacheKey] = it }
            }
            return emptyList()
        }
    }
}
