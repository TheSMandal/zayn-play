package app.netlify.zaynplay.ui.home

import androidx.compose.foundation.Image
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
import androidx.compose.ui.res.painterResource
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
 * Icon source, in order (v2.2.3 owner order: local first):
 *  1. Known providers: the exact approved original icon bundled
 *     in the app (256px WebP, ~125 KB total) — paints on the
 *     first frame with NO internet/search wait. This bundles
 *     only icon artwork, never a provider: a provider still
 *     appears only when the owner adds its repo.
 *  2. Unknown providers: the JSON/repo-manifest iconUrl.
 *  3. Online search by provider name (see
 *     PosterLoader.searchProviderIconUrl), with a known brand's
 *     official site icon painting immediately while it runs.
 *  4. Coloured letter tile — only when no real icon exists or
 *     every fetch fails. Never a wrong/fake icon.
 * Every network step falls through to the next on failure.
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

// (v2.2.3) Owner-approved provider icons bundled locally
// (drawable-nodpi/provider_*.webp, 256px). Exact normalised-name
// match only, so a different provider can never get a wrong icon.
private fun localProviderIconRes(name: String, pluginName: String): Int? {
    fun norm(v: String) = v.lowercase().filter { it.isLetterOrDigit() }
        .removeSuffix("mirror").removeSuffix("provider")
    val n = norm(name)
    val p = norm(pluginName)
    // (Step1 H8) Exact identity: the provider's OWN name decides.
    // pluginName counts only for a collapsed row (name ==
    // pluginName, where it adds nothing) or a blank name — an
    // unlisted inner of a known plugin must never inherit the
    // parent plugin's icon (wrong icon, owner rule). Intended
    // shares stay explicit in the key lists (MovieBox IN).
    val own = n.ifBlank { p }
    fun hit(vararg keys: String) = own in keys
    return when {
        hit("netflix") -> app.netlify.zaynplay.homeui.R.drawable.provider_netflix
        hit("prime", "primevideo", "amazonprime", "amazonprimevideo") -> app.netlify.zaynplay.homeui.R.drawable.provider_prime
        hit("hotstar", "jiohotstar", "disneyplushotstar") -> app.netlify.zaynplay.homeui.R.drawable.provider_hotstar
        hit("disney", "disneyplus") -> app.netlify.zaynplay.homeui.R.drawable.provider_disney
        hit("marvel") -> app.netlify.zaynplay.homeui.R.drawable.provider_marvel
        hit("starwars") -> app.netlify.zaynplay.homeui.R.drawable.provider_starwars
        hit("pixar") -> app.netlify.zaynplay.homeui.R.drawable.provider_pixar
        hit("rogmovies") -> app.netlify.zaynplay.homeui.R.drawable.provider_rogmovies
        hit("castle", "castletv") -> app.netlify.zaynplay.homeui.R.drawable.provider_castle
        hit("moviebox", "movieboxin", "movieboxproviderin") -> app.netlify.zaynplay.homeui.R.drawable.provider_moviebox
        hit("4khdhub", "fourkhdhub") -> app.netlify.zaynplay.homeui.R.drawable.provider_4khdhub
        hit("hdhub4u") -> app.netlify.zaynplay.homeui.R.drawable.provider_hdhub4u
        hit("mlsbd") -> app.netlify.zaynplay.homeui.R.drawable.provider_mlsbd
        hit("allmovieland") -> app.netlify.zaynplay.homeui.R.drawable.provider_allmovieland
        hit("movies4u") -> app.netlify.zaynplay.homeui.R.drawable.provider_movies4u
        hit("movielinkbd") -> app.netlify.zaynplay.homeui.R.drawable.provider_movielinkbd
        hit("dudefilms") -> app.netlify.zaynplay.homeui.R.drawable.provider_dudefilms
        hit("vegamovies") -> app.netlify.zaynplay.homeui.R.drawable.provider_vegamovies
        hit("cncverse") -> app.netlify.zaynplay.homeui.R.drawable.provider_cncverse
        else -> null
    }
}

private fun brandIconUrl(name: String, pluginName: String): String? {
    // (Step1 H8) Exact normalised own-name match only: the old
    // substring match over name+pluginName gave a brand favicon
    // to any provider merely CONTAINING the brand word (or
    // crossing the name/plugin boundary). pluginName counts
    // only for a collapsed/blank-name row, as above.
    fun norm(v: String) = v.lowercase().filter { it.isLetterOrDigit() }
        .removeSuffix("mirror").removeSuffix("provider")
    val own = norm(name).ifBlank { norm(pluginName) }
    val domain = PROVIDER_BRAND_DOMAINS.firstOrNull { own == it.first }?.second
        ?: return null
    return "https://www.google.com/s2/favicons?domain=$domain&sz=256"
}

@Composable
fun ProviderIcon(name: String, size: Dp, pluginName: String = "", iconUrl: String = "") {
    val context = LocalContext.current
    val localIconRes = remember(name, pluginName) { localProviderIconRes(name, pluginName) }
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
    val immediateUrls = listOfNotNull(jsonUrl, brandUrl).distinct()
    val needsSearch = localIconRes == null && immediateUrls.all { it in failedUrls }
    LaunchedEffect(name, pluginName, needsSearch) {
        if (needsSearch && searchedUrl == null) {
            searchedUrl = PosterLoader.searchProviderIconUrl(context, name, pluginName)
        }
    }
    val url = listOfNotNull(jsonUrl, brandUrl, searchedUrl)
        .distinct()
        .firstOrNull { it !in failedUrls }
    val letter = name.firstOrNull()?.uppercase() ?: "?"
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.28f))
            .background(Color(0xFF333333)),
    ) {
        if (localIconRes != null) {
            Image(
                painter = painterResource(localIconRes),
                contentDescription = name,
                modifier = Modifier.fillMaxSize().padding(size * 0.06f),
                contentScale = ContentScale.Fit,
            )
        } else if (url == null) {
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

/** (v2.1.80) The icon URL a provider will paint first (JSON /
 * brand), for startup prefetch warming. Null for a bundled local
 * icon (nothing to warm) or when only online search could find
 * one — search stays on demand. */
fun providerIconPrefetchUrl(name: String, pluginName: String, iconUrl: String): String? =
    if (localProviderIconRes(name, pluginName) != null) null
    else iconUrl.takeIf { it.isNotBlank() }?.replace("%size%", "256")
        ?: brandIconUrl(name, pluginName)
