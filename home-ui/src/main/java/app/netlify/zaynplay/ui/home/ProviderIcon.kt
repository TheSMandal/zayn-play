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
 * Icon source, in order — the icon is NEVER taken from inside the
 * provider (no repo-manifest iconUrl, no provider mainUrl favicon):
 *  1. Online search by provider name (DuckDuckGo first, Google
 *     last — its HTML page returns no results to this client;
 *     see PosterLoader.searchProviderIconUrl): the provider's
 *     official site is found from the search and that site's
 *     real original icon is fetched. Automatic at runtime for
 *     any provider added later; result cached on disk.
 *  2. Known brand (Hotstar, Netflix, Prime Video, Disney+, Marvel,
 *     MX Player, …): the brand's own official site icon, fetched
 *     online. It paints IMMEDIATELY while the search runs (a
 *     known brand must never sit on a letter tile waiting for a
 *     search that may be rate-limited) and stays if search finds
 *     nothing trustworthy.
 *  3. Coloured letter tile — only when no real icon exists or
 *     every fetch fails. Never a wrong/fake icon.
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

private fun brandIconUrl(name: String, pluginName: String): String? {
    val norm = (name + pluginName).lowercase().filter { it.isLetterOrDigit() }
    val domain = PROVIDER_BRAND_DOMAINS.firstOrNull { norm.contains(it.first) }?.second
        ?: return null
    return "https://www.google.com/s2/favicons?domain=$domain&sz=256"
}

@Composable
fun ProviderIcon(name: String, size: Dp, pluginName: String = "") {
    val context = LocalContext.current
    val brandUrl = remember(name, pluginName) { brandIconUrl(name, pluginName) }
    // Search still runs for every provider (owner order), but a
    // known brand's real icon paints at once while it runs.
    var searchedUrl by remember(name, pluginName) { mutableStateOf<String?>(null) }
    var searchedFailed by remember(name, pluginName) { mutableStateOf(false) }
    var brandFailed by remember(name, pluginName) { mutableStateOf(false) }
    LaunchedEffect(name, pluginName) {
        searchedUrl = PosterLoader.searchProviderIconUrl(context, name, pluginName)
    }
    // A known brand's official icon is the surest match there
    // is (search can land on a brand subdomain whose favicon
    // is the parent company's), so it stays once painted; the
    // searched icon is the fallback if the brand fetch fails.
    val url = when {
        brandUrl != null && !brandFailed -> brandUrl
        searchedUrl != null && !searchedFailed -> searchedUrl
        else -> null
    }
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
                targetMaxPx = 256,
                onError = {
                    if (url == searchedUrl) searchedFailed = true else brandFailed = true
                },
                showPlaceholder = false,
                centerIconContent = true,
            )
        }
    }
}
