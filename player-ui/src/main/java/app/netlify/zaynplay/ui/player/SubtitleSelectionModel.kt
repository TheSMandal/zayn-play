package app.netlify.zaynplay.ui.player

/**
 * (Phase 5B native Player) Subtitle selection model, ported from Nuvio's
 * SubtitleSelectionModel.kt: a subtitle is either an embedded track from
 * the stream, or an addon (provider) subtitle that must be loaded.
 * Zayn's addon subtitles come from Addic7ed via the subtitlesSearch /
 * subtitlesLoad bridge (ZaynEngine.kt:988-989).
 */
internal sealed interface SubtitleSelection {
    data class Embedded(val index: Int) : SubtitleSelection
    data class Addon(val id: String) : SubtitleSelection
}

internal fun subtitleSelectionFrom(
    selectedSubtitleIndex: Int,
    selectedAddonSubtitleId: String?,
    useCustomSubtitles: Boolean,
): SubtitleSelection? {
    return when {
        useCustomSubtitles && selectedAddonSubtitleId != null -> SubtitleSelection.Addon(selectedAddonSubtitleId)
        selectedSubtitleIndex >= 0 -> SubtitleSelection.Embedded(selectedSubtitleIndex)
        else -> null
    }
}
