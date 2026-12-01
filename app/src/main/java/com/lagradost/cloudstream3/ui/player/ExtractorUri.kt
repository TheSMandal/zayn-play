package com.lagradost.cloudstream3.ui.player

import android.net.Uri
import com.lagradost.cloudstream3.TvType

/**
 * (audit W10-3) Vendored from upstream CloudStream
 * (app/src/main/java/com/lagradost/cloudstream3/ui/player/LinkGenerator.kt),
 * verbatim data class only: the URI type IPlayer.loadPlayer takes.
 * Upstream's LinkGenerator/BasicLink around it are NOT vendored —
 * they drag CloudStreamPackage/amap/loadExtractor helpers this
 * build does not need. No plugin references this class directly (it
 * is absent from the 0.2.10 sweep's missing table); it exists only
 * so the vendored IPlayer compiles with its upstream shape.
 */
data class ExtractorUri(
    val uri: Uri,
    val name: String,

    val basePath: String? = null,
    val relativePath: String? = null,
    val displayName: String? = null,

    val id: Int? = null,
    val parentId: Int? = null,
    val episode: Int? = null,
    val season: Int? = null,
    val headerName: String? = null,
    val tvType: TvType? = null,
)
