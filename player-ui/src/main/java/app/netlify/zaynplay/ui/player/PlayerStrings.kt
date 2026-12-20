package app.netlify.zaynplay.ui.player

import app.netlify.zaynplay.ui.home.ZaynI18n

/**
 * (Phase 5B native Player) Player UI strings, copied VERBATIM from
 * NuvioMobile's composeResources strings.xml (GPL-3.0, see the attribution
 * note in PlayerModels.kt). :player-ui has no Android res/values of its own
 * for these — the player is English-only like Nuvio's player UI — so the
 * literals live here, one constant per Nuvio string key. Format args use
 * String.format with the same %1$s / %1$d placeholders Nuvio used.
 *
 * Nuvio source: composeApp/src/commonMain/composeResources/values/strings.xml
 */
internal object PlayerStrings {
    val RESIZE_FIT: String get() = ZaynI18n.t("Fit")
    val RESIZE_FILL: String get() = ZaynI18n.t("Fill")
    val RESIZE_ZOOM: String get() = ZaynI18n.t("Zoom")
    val RESIZE_STRETCH: String get() = ZaynI18n.t("Stretch")
    val SEEK_BACK_10: String get() = ZaynI18n.t("Seek backward 10 seconds")
    val SEEK_FORWARD_10: String get() = ZaynI18n.t("Seek forward 10 seconds")
    val BRIGHTNESS: String get() = ZaynI18n.t("Brightness")
    val VOLUME: String get() = ZaynI18n.t("Volume")
    val MUTED: String get() = ZaynI18n.t("Muted")
    val LOCK_CONTROLS: String get() = ZaynI18n.t("Lock player controls")
    val UNLOCK_CONTROLS: String get() = ZaynI18n.t("Unlock player controls")
    val TAP_TO_UNLOCK: String get() = ZaynI18n.t("Tap to unlock")
    val CLOSE_PLAYER: String get() = ZaynI18n.t("Close player")
    val SUBS: String get() = ZaynI18n.t("Subs")
    val AUDIO: String get() = ZaynI18n.t("Audio")
    val AUTO: String get() = ZaynI18n.t("Auto")
    val SOURCES: String get() = ZaynI18n.t("Sources")
    val EPISODES: String get() = ZaynI18n.t("Episodes")
    val CHAPTERS: String get() = ZaynI18n.t("Chapters")
    val SPEED: String get() = ZaynI18n.t("Playback speed")
    val SUBTITLES: String get() = ZaynI18n.t("Subtitles")
    val PLAYBACK_ERROR: String get() = ZaynI18n.t("Playback error")
    val GO_BACK: String get() = ZaynI18n.t("Go back")
    val RETRY: String get() = ZaynI18n.t("Retry")
    val YOURE_WATCHING: String get() = ZaynI18n.t("You're watching")
    val PANEL_SOURCES: String get() = ZaynI18n.t("Sources")
    val PANEL_EPISODES: String get() = ZaynI18n.t("Episodes")
    val PANEL_STREAMS: String get() = ZaynI18n.t("Streams")
    val PLAYING: String get() = ZaynI18n.t("Playing")
    val NONE: String get() = ZaynI18n.t("None")
    val BUILT_IN: String get() = ZaynI18n.t("Built-in")
    val FETCH_SUBTITLES: String get() = ZaynI18n.t("Tap to fetch subtitles")
    val LANGUAGES: String get() = ZaynI18n.t("Languages")
    val STYLE: String get() = ZaynI18n.t("Style")
    val SUBTITLE_DELAY: String get() = ZaynI18n.t("Subtitle Delay")
    val RESET: String get() = ZaynI18n.t("Reset")
    val AUTO_SYNC: String get() = ZaynI18n.t("Auto Sync")
    val CAPTURE: String get() = ZaynI18n.t("Capture")
    val RELOAD: String get() = ZaynI18n.t("Reload")
    val LOADING_LINES: String get() = ZaynI18n.t("Loading subtitle lines...")
    val NO_SUBTITLE_LINES_FOUND: String get() = ZaynI18n.t("No subtitle lines found")
    val SELECT_ADDON_SUBTITLE_FIRST: String get() = ZaynI18n.t("Select an addon subtitle first")
    val NO_EPISODES_AVAILABLE: String get() = ZaynI18n.t("No episodes available")
    val SHOW_ELAPSED_TIME: String get() = ZaynI18n.t("Show elapsed time")
    val SHOW_REMAINING_TIME: String get() = ZaynI18n.t("Show remaining time")
    val MORE_ACTIONS: String get() = ZaynI18n.t("More controls")
    val FEWER_ACTIONS: String get() = ZaynI18n.t("Fewer controls")
    val DOWNLOADED: String get() = ZaynI18n.t("Downloaded")
    val TBA: String get() = ZaynI18n.t("TBA")
    val PAUSE: String get() = ZaynI18n.t("Pause")
    val PLAY: String get() = ZaynI18n.t("Play")
    val SEEK_POSITION: String get() = ZaynI18n.t("Playback position")
    val SKIP: String get() = ZaynI18n.t("Skip")
    val SKIP_INTRO: String get() = ZaynI18n.t("Skip Intro")
    val SKIP_OUTRO: String get() = ZaynI18n.t("Skip Outro")
    val SKIP_RECAP: String get() = ZaynI18n.t("Skip Recap")
    val SKIP_MOVIE_CREDITS: String get() = ZaynI18n.t("Skip Credits")
    val SKIP_TO_POST_CREDITS: String get() = ZaynI18n.t("Skip to Post-Credits")
    val NEXT_EPISODE: String get() = ZaynI18n.t("Next Episode")
    val PREVIOUS_EPISODE: String get() = ZaynI18n.t("Previous Episode", "আগের এপিসোড")
    val NEXT_EPISODE_FINDING_SOURCE: String get() = ZaynI18n.t("Finding source…")
    val NEXT_EPISODE_THUMBNAIL: String get() = ZaynI18n.t("Next episode thumbnail")
    val NEXT_EPISODE_UNAIRED: String get() = ZaynI18n.t("Unaired")
    val LOADING_STARTING: String get() = ZaynI18n.t("Starting stream…")
    val LOADING_BUFFERING: String get() = ZaynI18n.t("Buffering…")
    val LOADING_SUBTITLES: String get() = ZaynI18n.t("Fetching subtitles…")
    val SUBMIT_INTRO: String get() = ZaynI18n.t("Submit Intro")
    val OPEN_EXTERNAL_PLAYER: String get() = ZaynI18n.t("Open in external player")
    val VIDEO_SETTINGS: String get() = ZaynI18n.t("Video settings")
    val SWITCH_ENGINE: String get() = ZaynI18n.t("Switch player engine")
    val STREAM_INFO: String get() = ZaynI18n.t("Stream info")
    val CLOSE: String get() = ZaynI18n.t("Close")
    val BACK: String get() = ZaynI18n.t("Back")
    val SWITCH: String get() = ZaynI18n.t("Switch")
    val CANCEL: String get() = ZaynI18n.t("Cancel")
    val ENGINE_SWITCH_MESSAGE: String get() = ZaynI18n.t("The video will reload from where you are.")
    val SECTION_SOURCE: String get() = ZaynI18n.t("SOURCE")
    val SECTION_VIDEO: String get() = ZaynI18n.t("VIDEO")
    val SECTION_AUDIO: String get() = ZaynI18n.t("AUDIO")
    val SECTION_SUBTITLE: String get() = ZaynI18n.t("SUBTITLE")
    val INFO_PLAYER_ENGINE: String get() = ZaynI18n.t("Player Engine")
    val INFO_SERVER: String get() = ZaynI18n.t("Server")
    val INFO_CODEC: String get() = ZaynI18n.t("Codec")
    val INFO_RESOLUTION: String get() = ZaynI18n.t("Resolution")
    val INFO_FRAME_RATE: String get() = ZaynI18n.t("Frame Rate")
    val INFO_BITRATE: String get() = ZaynI18n.t("Bitrate")
    val INFO_CHANNELS: String get() = ZaynI18n.t("Channels")
    val INFO_SAMPLE_RATE: String get() = ZaynI18n.t("Sample Rate")
    val INFO_LANGUAGE: String get() = ZaynI18n.t("Language")
    val INFO_NAME: String get() = ZaynI18n.t("Name")
    val INFO_SOURCE: String get() = ZaynI18n.t("Source")
    val SUBTITLE_SOURCE_ADDON: String get() = ZaynI18n.t("Addon")
    val SUBTITLE_SOURCE_EMBEDDED: String get() = ZaynI18n.t("Embedded")
    val LANGUAGE_UNKNOWN: String get() = ZaynI18n.t("Unknown")
    val FORCED: String get() = ZaynI18n.t("Forced")
    val ADDONS: String get() = ZaynI18n.t("Addons")
    val SEASON: String get() = ZaynI18n.t("Season %1\$d")
    val SPECIALS: String get() = ZaynI18n.t("Specials")
    val RESET_APPEARANCE: String get() = ZaynI18n.t("Reset appearance")
    val UNKNOWN: String get() = ZaynI18n.t("Unknown")
    // Zayn-only wording (no Nuvio source): empty state of the Sources panel
    // while no last-play-params feed exists.
    val NO_SOURCES: String get() = ZaynI18n.t("No sources")
    val NO_SOURCES_DESCRIPTION: String get() = ZaynI18n.t("Sources are not available for this stream yet.")
    val NO_CHAPTERS: String get() = ZaynI18n.t("No chapters")
    val NO_STREAM_INFO: String get() = ZaynI18n.t("No stream info available")
    val INFO_QUALITY: String get() = ZaynI18n.t("Quality")
    val INFO_AUDIO: String get() = ZaynI18n.t("Audio")
    val OFF: String get() = ZaynI18n.t("Off")
    val SUBTITLE_STYLE: String get() = ZaynI18n.t("Subtitle style")
    val SEARCH_SUBTITLES: String get() = ZaynI18n.t("Search subtitles")
    val SUBTITLE_DELAY_DECREASE: String get() = ZaynI18n.t("Decrease subtitle delay")
    val SUBTITLE_DELAY_INCREASE: String get() = ZaynI18n.t("Increase subtitle delay")
    val SUBTITLE_DELAY_NONE: String get() = ZaynI18n.t("No delay")
    val SUBTITLE_APPEARANCE: String get() = ZaynI18n.t("Appearance")
    val FONT_SMALL: String get() = ZaynI18n.t("Small")
    val FONT_MEDIUM: String get() = ZaynI18n.t("Medium")
    val FONT_LARGE: String get() = ZaynI18n.t("Large")
    val BOLD: String get() = ZaynI18n.t("Bold")
    val ON: String get() = ZaynI18n.t("On")
    val DISMISS: String get() = ZaynI18n.t("Dismiss")
    val NEXT_EPISODE_SEARCHING: String get() = ZaynI18n.t("Finding the next episode…")
    val NEXT_EPISODE_UP_NEXT: String get() = ZaynI18n.t("Up next")
    val PLAY_NEXT_EPISODE: String get() = ZaynI18n.t("Play next episode")

    fun episodeTitleFormat(season: Int, episode: Int, title: String): String =
        "S$season E$episode • $title"

    fun episodeCodeFull(season: Int, episode: Int): String = "S$season E$episode"
    fun episodeCodeEpisodeOnly(episode: Int): String = "E$episode"
    fun panelChapters(count: Int): String = ZaynI18n.t("Chapters (\$count)", null, "count" to count)
    fun chapterNumber(number: Int): String = ZaynI18n.t("Chapter \$number", null, "number" to number)
    fun chapterRemaining(time: String): String = ZaynI18n.t("\$time left", null, "time" to time)
    fun trackNumber(index: Int): String = ZaynI18n.t("Track \$arg0", null, "arg0" to (index + 1))
    fun brightnessLevel(percent: String): String = ZaynI18n.t("Brightness \$percent", null, "percent" to percent)
    fun volumeLevel(percent: String): String = ZaynI18n.t("Volume \$percent", null, "percent" to percent)
    fun seekFeedbackForward(seconds: Long): String = "+${seconds}s"
    fun seekFeedbackBackward(seconds: Long): String = "-${seconds}s"
    fun nextEpisodePlayingViaCountdown(source: String, seconds: Int): String =
        ZaynI18n.t("Playing via \$source in \$secondss…", null, "source" to source, "seconds" to seconds)

    fun engineSwitchTitle(engineLabel: String): String = ZaynI18n.t("Switch to \$engineLabel?", null, "engineLabel" to engineLabel)

    /**
     * (v2.1.29 seek-error) The real reason under the "Playback error"
     * title, from the engine's error class — never the title repeated.
     * Bengali when the app language is Bengali; the player is otherwise
     * English (the other 9 languages have no player tables yet).
     */
    fun playbackErrorReason(errorClass: String?, bengali: Boolean): String =
        when (errorClass) {
            "NETWORK", "NETWORK_TIMEOUT", "STALLED", "PLAYBACK_INTERRUPTED" -> ZaynI18n.t(
                "The video could not load because of a network problem. Check your connection and retry.",
                "নেটওয়ার্ক সমস্যার কারণে ভিডিওটি চলতে পারল না। সংযোগ দেখে আবার চেষ্টা করো।",
            )
            "MANIFEST_AUTH", "LINK_EXPIRED" -> ZaynI18n.t(
                "This server link has expired. Retry to get a fresh link.",
                "এই সার্ভারের লিংকটির মেয়াদ শেষ হয়ে গেছে। আবার চেষ্টা করলে নতুন লিংক আসবে।",
            )
            "RATE_LIMITED" -> ZaynI18n.t(
                "This server is receiving too many requests right now. Please wait a little and retry.",
                "সার্ভারটি এখন অনেক বেশি অনুরোধ পাচ্ছে। একটু পরে আবার চেষ্টা করো।",
            )
            "SOURCE_NOT_FOUND", "MANIFEST_HTTP" -> ZaynI18n.t(
                "This server could not provide the video. Retry to try another server.",
                "এই সার্ভার থেকে ভিডিওটি পাওয়া যাচ্ছে না। আবার চেষ্টা করলে অন্য সার্ভার আসবে।",
            )
            "DECODE_ERROR", "UNSUPPORTED_FORMAT" -> ZaynI18n.t(
                "This video format cannot play on this phone. Retry to try another server.",
                "এই ভিডিওর ফরম্যাটটি এই ফোনে চলছে না। আবার চেষ্টা করলে অন্য সার্ভার আসবে।",
            )
            "DRM_ERROR" -> ZaynI18n.t(
                "This video is DRM-protected and cannot be played.",
                "এই ভিডিওটি DRM-সুরক্ষিত, তাই চালানো যাচ্ছে না।",
            )
            "MANIFEST_MALFORMED" -> ZaynI18n.t(
                "This server's stream could not be read. Retry to try another server.",
                "এই সার্ভারের স্ট্রিমটি ঠিকমতো পড়া যাচ্ছে না। আবার চেষ্টা করলে অন্য সার্ভার আসবে।",
            )
            else -> ZaynI18n.t(
                "The video could not be played. Please retry.",
                "ভিডিওটি চালানো গেল না। আবার চেষ্টা করে দেখো।",
            )
        }

}

/** Subtitle delay label, e.g. "+0.5s" / "-1.5s" (Nuvio SubtitleStylePanel). */
internal fun formatSubtitleDelay(delayMs: Int): String {
    val seconds = delayMs / 1000.0
    return if (delayMs > 0) "+${"%.1f".format(seconds)}s" else "${"%.1f".format(seconds)}s"
}
