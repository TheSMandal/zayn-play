package com.lagradost.cloudstream3.metaproviders

import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.ProviderType
import com.lagradost.cloudstream3.TvType

/**
 * (audit W10-3) Minimal host-compatibility stub for upstream's
 * TraktProvider, following the in-tree TmdbProvider stub pattern
 * exactly. StreamPlay's StreamPlayTrakt extends it, so without this
 * class it cannot be instantiated (B-structural in the 0.2.10
 * sweep: 1 plugin, 2 refs; no direct instantiation in the
 * StreamPlay dex, presumably host reflection/by-name).
 *
 * HONEST LIMIT — this is NOT upstream's Trakt client (live
 * api.trakt.tv calls, TRAKT_CLIENT_ID, Jackson/serialization
 * models). It is a MainAPI with upstream's public flags, so plugins
 * can construct it and the load succeeds; metadata calls fall
 * through to MainAPI's defaults (search/load return null), i.e.
 * Trakt-backed metadata is absent for those providers in this
 * build. MainAPI has no abstract members, so no overrides are
 * needed for the stub to compile.
 */
open class TraktProvider : MainAPI() {
    override var name = "Trakt"
    override val hasMainPage = true
    override val providerType = ProviderType.MetaProvider
    override val supportedTypes = setOf(
        TvType.Movie,
        TvType.TvSeries,
        TvType.Anime,
    )
}
