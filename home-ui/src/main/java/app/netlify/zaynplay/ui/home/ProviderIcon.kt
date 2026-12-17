package app.netlify.zaynplay.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp

/**
 * (v2.1.67 owner order) ONE provider icon for every page — Home
 * tiles + picker + name under the wordmark, Search, Library,
 * Details, Downloads and Settings → Providers all draw this, so a
 * provider looks the same everywhere its name is shown (icon +
 * name together).
 *
 * Icon source, in order (v2.1.70 owner-approved preview icons):
 *  1. Inner providers (Netflix, Prime Video, Hotstar, Disney+,
 *     Marvel, Star Wars, Pixar, Rogmovies): the exact approved
 *     original icon, hosted in the owner's repo
 *     (TheSMandal/zayn-play-repo icons/provider-*.png), paints
 *     IMMEDIATELY — no search wait, no letter tile.
 *  2. Outer providers: the JSON/repo-manifest iconUrl first.
 *  3. Online search by provider name (see
 *     PosterLoader.searchProviderIconUrl), with a known brand's
 *     official site icon painting immediately while it runs.
 *  4. Coloured letter tile — only when no real icon exists or
 *     every fetch fails. Never a wrong/fake icon.
 * Every step falls through to the next on a fetch failure.
 *
 * Fitting: the whole icon is always visible inside the square —
 * ContentScale.Fit with a small even padding on a dark tile, never
 * Crop (v2.1.66 screenshot: Disney+ was clipped at the tile edge).
 */
private val PROVIDER_BRAND_DOMAINS: List<Pair<String, String>> = listOf(
    "jiohotstar" to "hotstar.com",
    "hotstar" to "hotstar.com",
    "netflix" to "netflix.com",
    "primevideo" to "primevideo.com",
    "amazonprime" to "primevideo.com",
    "disney" to "disneyplus.com",
    "marvel" to "marvel.com",
    "mxplayer" to "mxplayer.in",
    "zee5" to "zee5.com",
    "sonyliv" to "sonyliv.com",
    "jiocinema" to "jiocinema.com",
    "voot" to "voot.com",
    "hulu" to "hulu.com",
    "hbomax" to "max.com",
    "appletv" to "tv.apple.com",
    "crunchyroll" to "crunchyroll.com",
    "youtube" to "youtube.com",
    "peacock" to "peacocktv.com",
    "paramount" to "paramountplus.com",
    "hoichoi" to "hoichoi.tv",
    "chorki" to "chorki.com",
    "addatimes" to "addatimes.com",
    "klikk" to "klikk.tv",
    "bioscope" to "bioscopelive.com",
    "shahid" to "shahid.mbc.net",
    "tubi" to "tubitv.com",
    "plex" to "plex.tv",
    "starwars" to "starwars.com",
    "pixar" to "pixar.com",
)

// (v2.1.70) Owner-approved inner-provider icons (preview pick),
// hosted at stable raw URLs matching the approved asset filenames.
private val APPROVED_INNER_ICONS: Map<String, String> = listOf(
    "netflix", "prime", "hotstar", "disney",
    "marvel", "starwars", "pixar", "rogmovies",
).associateWith {
    "https://raw.githubusercontent.com/TheSMandal/zayn-play-repo/main/icons/provider-$it.png"
}

private fun approvedInnerIconUrl(name: String): String? {
    val norm = name.lowercase().filter { it.isLetterOrDigit() }
        .removeSuffix("mirror")
    return when {
        norm == "netflix" -> APPROVED_INNER_ICONS["netflix"]
        norm in setOf("prime", "primevideo", "amazonprime", "amazonprimevideo") ->
            APPROVED_INNER_ICONS["prime"]
        norm in setOf("hotstar", "jiohotstar", "disneyplushotstar") ->
            APPROVED_INNER_ICONS["hotstar"]
        norm in setOf("disney", "disneyplus") -> APPROVED_INNER_ICONS["disney"]
        norm == "marvel" -> APPROVED_INNER_ICONS["marvel"]
        norm == "starwars" -> APPROVED_INNER_ICONS["starwars"]
        norm == "pixar" -> APPROVED_INNER_ICONS["pixar"]
        norm == "rogmovies" -> APPROVED_INNER_ICONS["rogmovies"]
        else -> null
    }
}

private fun brandIconUrl(name: String, pluginName: String): String? {
    val norm = (name + pluginName).lowercase().filter { it.isLetterOrDigit() }
    val domain = PROVIDER_BRAND_DOMAINS.firstOrNull { norm.contains(it.first) }?.second
        ?: return null
    return "https://www.google.com/s2/favicons?domain=$domain&sz=256"
}

@Composable
fun ProviderIcon(name: String, size: Dp, pluginName: String = "", iconUrl: String = "") {
    val context = LocalContext.current
    val approvedUrl = remember(name) { approvedInnerIconUrl(name) }
    val jsonUrl = remember(iconUrl) {
        iconUrl.takeIf { it.isNotBlank() }?.replace("%size%", "256")
    }
    val brandUrl = remember(name, pluginName) { brandIconUrl(name, pluginName) }
    // Search runs as the fallback for outer providers (and if an
    // approved/JSON fetch ever fails), but the approved inner icon
    // / JSON icon / brand icon paint at once while it runs.
    var searchedUrl by remember(name, pluginName) { mutableStateOf<String?>(null) }
    var failedUrls by remember(name, pluginName, iconUrl) {
        mutableStateOf<Set<String>>(emptySet())
    }
    // (v2.1.80) Search ONLY when no immediate icon exists or every
    // immediate icon failed. Before, EVERY icon instance launched
    // an online search at startup even when the approved/JSON icon
    // was already painting — dozens of DuckDuckGo searches queued
    // on a 2-permit semaphore, competing with the icon/poster
    // fetches themselves and slowing opening for nothing (the
    // searched URL ranked after brand, so it was almost never
    // even shown).
    val immediateUrls = listOfNotNull(approvedUrl, jsonUrl, brandUrl).distinct()
    val needsSearch = immediateUrls.all { it in failedUrls }
    LaunchedEffect(name, pluginName, needsSearch) {
        if (needsSearch && searchedUrl == null) {
            searchedUrl = PosterLoader.searchProviderIconUrl(context, name, pluginName)
        }
    }
    val url = listOfNotNull(approvedUrl, jsonUrl, brandUrl, searchedUrl)
        .distinct()
        .firstOrNull { it !in failedUrls }
    val letter = name.firstOrNull()?.uppercase() ?: "?"
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.28f))
            .background(Color(0xFF17171C)),
    ) {
        if (url == null) {
            ZaynLetterTile(letter, ZaynTiles.forName(name), size = size) {
                Text(
                    text = letter,
                    color = Color.White,
                    fontSize = (size.value * 0.42f).sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
        } else {
            PosterImage(
                url = url,
                contentDescription = name,
                // Fit + even padding: the FULL icon stays visible
                // inside the square, centred, never clipped.
                modifier = Modifier.fillMaxSize().padding(size * 0.06f),
                contentScale = ContentScale.Fit,
                targetMaxPx = 192,
                priority = true,
                onError = { failedUrls = failedUrls + url },
                showPlaceholder = false,
                centerIconContent = true,
            )
        }
    }
}

/** (v2.1.80) The icon URL a provider will paint first (approved
 * inner / JSON / brand), for startup prefetch warming. Null when
 * only online search could find one — search stays on demand. */
fun providerIconPrefetchUrl(name: String, pluginName: String, iconUrl: String): String? =
    approvedInnerIconUrl(name)
        ?: iconUrl.takeIf { it.isNotBlank() }?.replace("%size%", "256")
        ?: brandIconUrl(name, pluginName)
