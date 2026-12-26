package app.netlify.zaynplay.ui.providers

import org.json.JSONArray
import org.json.JSONObject
import app.netlify.zaynplay.ui.home.str

/**
 * (Phase 4 native Providers) Models + navigation types.
 *
 * Mirrors the Phase-3 Account shape (AccountModels.kt): one ViewModel, a
 * hand-rolled back stack (max 50, one step per Back press, clean pop),
 * no navigation-compose, no Room, no new store.
 *
 * Coordinator decisions (binding, recorded here and in the Phase-4
 * audit/report — not re-opened):
 *  D1 Providers family IS Phase-4 scope: Providers list (`g-provider`),
 *      Repo detail (`repo`), Test All (`testall`), Add Site (`addsite`).
 *      The Phase-3 detour row (native Settings → WebView Providers)
 *      is native-to-native (Phase 6: flags removed, always native).
 *  D2 (Phase 6) superseded — player controls are native (Phase 5B).
 *      D3 (Phase 6) superseded — setup wizard removed (Phase 5A).
 *      D4 (Phase 6) superseded — `composeProviders` flag removed.
 *  D5 WebView-local state (audit §2.7) has NO duplicate native store.
 *      The single source of truth is the existing native store/bridge;
 *      JS-only transient state is initialised from bridge reads at
 *      screen entry. State with no bridge read has no native twin:
 *      per-provider test results (`ST.ptest`), `inst.ext.testAll` /
 *      `inst.ext.repoTest` and the two-tap delete arm are in-memory in
 *      the ViewModel for this session only; `providerOrder` IS durable
 *      (the `providerOrder` settings key) and is read/written through
 *      `settingsGet` / `settingsSet`.
 *
 * Every seam cites a real existing bridge arm (audit §2.6). No seam
 * here invents an API: repos, repoProviders, repoAdd, repoRemove,
 * providerSetOn, providerHasRow, providerTest, providerHealthCheck,
 * providerHealth, pluginUpdateCheck, customSitesGet, customSitesSet,
 * settingsGet, settingsSet — all through HomeEngine.call(method,
 * params, requestId). The `play` arm is never called. No repo URL, no
 * settings snapshot and no full repos/repoProviders payload is ever
 * logged.
 */

/** Navigation out of Compose Providers into the existing native screens. */
sealed class ProvidersNav {
    /** Detour routes only: "home" | "settings". Player is never launched from Providers. */
    data class Go(val route: String) : ProvidersNav()
}

/** A Providers destination. Encodable to JSON for process-death restore. */
sealed class ProvidersDestination {
    object List : ProvidersDestination()
    data class RepoDetail(val repoId: String) : ProvidersDestination()
    object TestAll : ProvidersDestination()
    data class AddSite(val repoId: String) : ProvidersDestination()

    fun encode(): JSONObject = when (this) {
        is List -> JSONObject().put("t", "list")
        is RepoDetail -> JSONObject().put("t", "repo").put("repoId", repoId)
        is TestAll -> JSONObject().put("t", "testall")
        is AddSite -> JSONObject().put("t", "addsite").put("repoId", repoId)
    }

    companion object {
        fun decode(o: JSONObject): ProvidersDestination? = when (o.str("t", "")) {
            "list" -> List
            "repo" -> RepoDetail(o.str("repoId", ""))
            "testall" -> TestAll
            "addsite" -> AddSite(o.str("repoId", ""))
            else -> null
        }

        fun encodeStack(stack: kotlin.collections.List<ProvidersDestination>): String {
            val arr = JSONArray()
            stack.forEach { arr.put(it.encode()) }
            return arr.toString()
        }

        fun decodeStack(s: String): kotlin.collections.List<ProvidersDestination> {
            return try {
                val arr = JSONArray(s)
                val out = mutableListOf<ProvidersDestination>()
                for (i in 0 until arr.length()) {
                    decode(arr.optJSONObject(i) ?: continue)?.let { out.add(it) }
                }
                out
            } catch (e: Exception) {
                emptyList()
            }
        }
    }
}

/** One installed repo, parsed from the `repos` arm (ZaynEngine.kt:1025-1050). */
data class RepoItem(
    val id: String,
    val catalogueId: String?,
    val name: String,
    val url: String,
    val iconUrl: String?,
    val description: String?,
    val providerCount: Int,
    val providersOn: Int,
)

/** One provider row, parsed from the `repoProviders` arm (ZaynEngine.kt:1119-1235). */
data class ProviderRow(
    val repoId: String,
    val name: String,
    val internalName: String,
    val pluginName: String,
    val lang: String?,
    val version: String?,
    val status: Int,
    val on: Boolean,
    val autoOff: Boolean,
    val health: String?,
    val healthDetail: JSONObject?,
    val hasSettings: Boolean,
    val mainUrl: String?,
    val types: List<String>,
    val iconUrl: String?,
    val description: String?,
    val authors: List<String>,
    val fileSize: Long?,
    val notLoaded: Boolean,
    val noApi: Boolean,
    /** (v2.1.26 Fix 7 UI) Last engine load state for this row: "idle" | "downloading" | "failed". */
    val loadState: String = "idle",
    /** (v2.1.26 Fix 7 UI) Typed load-failure code when loadState == "failed", else null. */
    val loadError: String? = null,
) {
    /** Bridge key for this row: `repoId|providerName` (provKey). */
    val key: String get() = "$repoId|$name"

    /** Meta line, same parts as provRowMeta (HTML:3095-3103): lang • vX • size. */
    fun metaLine(): String {
        val parts = mutableListOf<String>()
        if (!lang.isNullOrBlank()) parts.add(lang)
        if (!version.isNullOrBlank()) parts.add("v$version")
        fileSize?.let { parts.add(formatSize(it)) }
        return parts.joinToString(" • ")
    }

    /**
     * (v2.11.7, approved preview zayn-play-providers-preview-2)
     * Detail line exactly as preview: flag + language name ·
     * vNN · NN KB, from real manifest fields only. A missing
     * field is omitted, never invented; KB is
     * round(fileSize / 1000) as in the preview/screenshot.
     */
    fun detailLine(): String {
        val parts = mutableListOf<String>()
        languageLabel(lang)?.let { parts.add(it) }
        version?.trim()?.takeIf { it.isNotBlank() && it != "0" }
            ?.let { parts.add(if (it.startsWith("v")) it else "v$it") }
        fileSize?.takeIf { it > 0 }?.let {
            parts.add("${kotlin.math.round(it / 1000.0).toLong()} KB")
        }
        return parts.joinToString(" · ")
    }
}

fun formatSize(bytes: Long?): String {
    if (bytes == null) return ""
    return when {
        bytes >= 1_048_576 -> "%.1f MB".format(bytes / 1_048_576.0)
        bytes >= 1024 -> "%d KB".format(bytes / 1024)
        else -> "$bytes B"
    }
}

/** One custom site, parsed from the `customSitesGet` arm (shape: `{repoId|providerName: [{name, url, lang}]}`). */
data class CustomSite(
    val repoId: String,
    val providerName: String,
    val name: String,
    val url: String,
    val lang: String,
)

/** One provider-test result, from the `providerTest` arm (ZaynEngine.kt:1475+). */
data class ProviderTestResult(
    val repoId: String,
    val providerName: String,
    val load: Boolean,
    val content: Boolean,
    val video: Boolean,
    val error: String?,
    val detail: String?,
    val down: Boolean,
    // (v2.8.9) Honest verdict + stage from the engine.
    val verdict: String = "",
    val stage: String = "",
) {
    /** Pass = video == true OR error == 'plugin_only' (v31RunTestAll / per-provider Test). */
    val passed: Boolean get() = video || error == "plugin_only"
    val key: String get() = "$repoId|$providerName"
}

/** Test All run state (in-memory only — audit §2.7; same as `inst.ext.testAll`). */
data class TestAllState(
    val running: Boolean = false,
    val done: Int = 0,
    val total: Int = 0,
    val pass: Int = 0,
    /** (v2.1.29 Bug 25) True when the run was cancelled part-way —
     * the summary must say so, never "done pass/total". */
    val cancelled: Boolean = false,
)

/** Media types for the repo-detail category strip (MEDIA_RAW, HTML:10617).
 *  Includes NSFW (owner ask 2026-12-16): providers whose type is NSFW
 *  filter under the NSFW chip. */
val MEDIA_RAW = listOf(
    "Movie", "AnimeMovie", "TvSeries", "Cartoon", "Anime", "OVA", "Torrent",
    "Documentary", "AsianDrama", "Live", "NSFW", "Others", "Music", "AudioBook",
    "CustomMedia", "Audio", "Podcast", "Video",
)

/** Canonical category name for a raw provider type string. Repo
 *  manifests spell types inconsistently ("nsfw", "Nsfw", "TV Series",
 *  "tvseries", …); without this the NSFW chip counted/filtered 0 even
 *  when NSFW providers were in the repo. Unknown types pass through
 *  trimmed, so nothing is hidden. */
fun canonicalMediaType(raw: String): String {
    val key = raw.trim().lowercase().replace(" ", "").replace("_", "").replace("-", "")
    return MEDIA_RAW.firstOrNull { it.lowercase() == key }
        ?: when (key) {
            "tv", "series", "tvshow", "tvshows" -> "TvSeries"
            "movies", "film", "films" -> "Movie"
            "livetv", "livestream" -> "Live"
            "adult", "18+", "xxx" -> "NSFW"
            else -> raw.trim()
        }
}


/**
 * Flag + language name for a manifest language code
 * (preview zayn-play-providers-preview-2). Unknown codes
 * show the code itself, never a guessed flag/name.
 */
fun languageLabel(code: String?): String? {
    val raw = code?.trim()?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
    val base = raw.substringBefore('-').substringBefore('_')
    val region = raw.substringAfter('-', "").substringAfter('_', "")
    val known = when (base) {
        "ta" -> "🇮🇳 Tamil"
        "hi" -> "🇮🇳 Hindi"
        "bn" -> "🇧🇩 Bengali"
        "en" -> "🇬🇧 English"
        "te" -> "🇮🇳 Telugu"
        "ml" -> "🇮🇳 Malayalam"
        "kn" -> "🇮🇳 Kannada"
        "mr" -> "🇮🇳 Marathi"
        "gu" -> "🇮🇳 Gujarati"
        "pa" -> "🇮🇳 Punjabi"
        "or", "od" -> "🇮🇳 Odia"
        "ur" -> "🇵🇰 Urdu"
        "es" -> if (region == "mx") "🇲🇽 Spanish (Mexico)" else "🇪🇸 Spanish"
        "uni" -> "🌐 Universal"
        else -> null
    }
    return known ?: raw.uppercase()
}
