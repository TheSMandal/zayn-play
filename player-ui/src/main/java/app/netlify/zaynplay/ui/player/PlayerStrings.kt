package app.netlify.zaynplay.ui.player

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
    const val RESIZE_FIT = "Fit"
    const val RESIZE_FILL = "Fill"
    const val RESIZE_ZOOM = "Zoom"
    const val RESIZE_STRETCH = "Stretch"
    const val SEEK_BACK_10 = "Seek backward 10 seconds"
    const val SEEK_FORWARD_10 = "Seek forward 10 seconds"
    const val BRIGHTNESS = "Brightness"
    const val VOLUME = "Volume"
    const val MUTED = "Muted"
    const val LOCK_CONTROLS = "Lock player controls"
    const val UNLOCK_CONTROLS = "Unlock player controls"
    const val TAP_TO_UNLOCK = "Tap to unlock"
    const val CLOSE_PLAYER = "Close player"
    const val SUBS = "Subs"
    const val AUDIO = "Audio"
    const val AUTO = "Auto"
    const val SOURCES = "Sources"
    const val EPISODES = "Episodes"
    const val CHAPTERS = "Chapters"
    const val SPEED = "Playback speed"
    const val SUBTITLES = "Subtitles"
    const val PLAYBACK_ERROR = "Playback error"
    const val GO_BACK = "Go back"
    const val RETRY = "Retry"
    const val YOURE_WATCHING = "You're watching"
    const val PANEL_SOURCES = "Sources"
    const val PANEL_EPISODES = "Episodes"
    const val PANEL_STREAMS = "Streams"
    const val PLAYING = "Playing"
    const val NONE = "None"
    const val BUILT_IN = "Built-in"
    const val FETCH_SUBTITLES = "Tap to fetch subtitles"
    const val LANGUAGES = "Languages"
    const val STYLE = "Style"
    const val SUBTITLE_DELAY = "Subtitle Delay"
    const val RESET = "Reset"
    const val AUTO_SYNC = "Auto Sync"
    const val CAPTURE = "Capture"
    const val RELOAD = "Reload"
    const val LOADING_LINES = "Loading subtitle lines..."
    const val NO_SUBTITLE_LINES_FOUND = "No subtitle lines found"
    const val SELECT_ADDON_SUBTITLE_FIRST = "Select an addon subtitle first"
    const val NO_EPISODES_AVAILABLE = "No episodes available"
    const val SHOW_ELAPSED_TIME = "Show elapsed time"
    const val SHOW_REMAINING_TIME = "Show remaining time"
    const val MORE_ACTIONS = "More controls"
    const val FEWER_ACTIONS = "Fewer controls"
    const val DOWNLOADED = "Downloaded"
    const val TBA = "TBA"
    const val PAUSE = "Pause"
    const val PLAY = "Play"
    const val SEEK_POSITION = "Playback position"
    const val SKIP = "Skip"
    const val SKIP_INTRO = "Skip Intro"
    const val SKIP_OUTRO = "Skip Outro"
    const val SKIP_RECAP = "Skip Recap"
    const val SKIP_MOVIE_CREDITS = "Skip Credits"
    const val SKIP_TO_POST_CREDITS = "Skip to Post-Credits"
    const val NEXT_EPISODE = "Next Episode"
    const val NEXT_EPISODE_FINDING_SOURCE = "Finding source…"
    const val NEXT_EPISODE_THUMBNAIL = "Next episode thumbnail"
    const val NEXT_EPISODE_UNAIRED = "Unaired"
    const val LOADING_STARTING = "Starting stream…"
    const val LOADING_BUFFERING = "Buffering…"
    const val LOADING_SUBTITLES = "Fetching subtitles…"
    const val SUBMIT_INTRO = "Submit Intro"
    const val OPEN_EXTERNAL_PLAYER = "Open in external player"
    const val VIDEO_SETTINGS = "Video settings"
    const val SWITCH_ENGINE = "Switch player engine"
    const val STREAM_INFO = "Stream info"
    const val CLOSE = "Close"
    const val BACK = "Back"
    const val SWITCH = "Switch"
    const val CANCEL = "Cancel"
    const val ENGINE_SWITCH_MESSAGE = "The video will reload from where you are."
    const val SECTION_SOURCE = "SOURCE"
    const val SECTION_VIDEO = "VIDEO"
    const val SECTION_AUDIO = "AUDIO"
    const val SECTION_SUBTITLE = "SUBTITLE"
    const val INFO_PLAYER_ENGINE = "Player Engine"
    const val INFO_SERVER = "Server"
    const val INFO_CODEC = "Codec"
    const val INFO_RESOLUTION = "Resolution"
    const val INFO_FRAME_RATE = "Frame Rate"
    const val INFO_BITRATE = "Bitrate"
    const val INFO_CHANNELS = "Channels"
    const val INFO_SAMPLE_RATE = "Sample Rate"
    const val INFO_LANGUAGE = "Language"
    const val INFO_NAME = "Name"
    const val INFO_SOURCE = "Source"
    const val SUBTITLE_SOURCE_ADDON = "Addon"
    const val SUBTITLE_SOURCE_EMBEDDED = "Embedded"
    const val LANGUAGE_UNKNOWN = "Unknown"
    const val FORCED = "Forced"
    const val ADDONS = "Addons"
    const val SEASON = "Season %1\$d"
    const val SPECIALS = "Specials"
    const val RESET_APPEARANCE = "Reset appearance"
    const val UNKNOWN = "Unknown"
    // Zayn-only wording (no Nuvio source): empty state of the Sources panel
    // while no last-play-params feed exists.
    const val NO_SOURCES = "No sources"
    const val NO_SOURCES_DESCRIPTION = "Sources are not available for this stream yet."
    const val NO_CHAPTERS = "No chapters"
    const val NO_STREAM_INFO = "No stream info available"
    const val INFO_QUALITY = "Quality"
    const val INFO_AUDIO = "Audio"
    const val OFF = "Off"
    const val SUBTITLE_STYLE = "Subtitle style"
    const val SEARCH_SUBTITLES = "Search subtitles"
    const val SUBTITLE_DELAY_DECREASE = "Decrease subtitle delay"
    const val SUBTITLE_DELAY_INCREASE = "Increase subtitle delay"
    const val SUBTITLE_DELAY_NONE = "No delay"
    const val SUBTITLE_APPEARANCE = "Appearance"
    const val FONT_SMALL = "Small"
    const val FONT_MEDIUM = "Medium"
    const val FONT_LARGE = "Large"
    const val BOLD = "Bold"
    const val ON = "On"
    const val DISMISS = "Dismiss"
    const val NEXT_EPISODE_SEARCHING = "Finding the next episode…"
    const val NEXT_EPISODE_UP_NEXT = "Up next"
    const val PLAY_NEXT_EPISODE = "Play next episode"

    fun episodeTitleFormat(season: Int, episode: Int, title: String): String =
        "S$season E$episode • $title"

    fun episodeCodeFull(season: Int, episode: Int): String = "S$season E$episode"
    fun episodeCodeEpisodeOnly(episode: Int): String = "E$episode"
    fun panelChapters(count: Int): String = "Chapters ($count)"
    fun chapterNumber(number: Int): String = "Chapter $number"
    fun chapterRemaining(time: String): String = "$time left"
    fun trackNumber(index: Int): String = "Track ${index + 1}"
    fun brightnessLevel(percent: String): String = "Brightness $percent"
    fun volumeLevel(percent: String): String = "Volume $percent"
    fun seekFeedbackForward(seconds: Long): String = "+${seconds}s"
    fun seekFeedbackBackward(seconds: Long): String = "-${seconds}s"
    fun nextEpisodePlayingViaCountdown(source: String, seconds: Int): String =
        "Playing via $source in ${seconds}s…"

    fun engineSwitchTitle(engineLabel: String): String = "Switch to $engineLabel?"

    /**
     * (v2.1.29 seek-error) The real reason under the "Playback error"
     * title, from the engine's error class — never the title repeated.
     * Bengali when the app language is Bengali; the player is otherwise
     * English (the other 9 languages have no player tables yet).
     */
    fun playbackErrorReason(errorClass: String?, bengali: Boolean): String =
        if (bengali) {
            when (errorClass) {
                "NETWORK", "NETWORK_TIMEOUT", "STALLED", "PLAYBACK_INTERRUPTED" ->
                    "নেটওয়ার্ক সমস্যার কারণে ভিডিওটি চলতে পারল না। সংযোগ দেখে আবার চেষ্টা করো।"
                "MANIFEST_AUTH", "LINK_EXPIRED" ->
                    "এই সার্ভারের লিংকটির মেয়াদ শেষ হয়ে গেছে। আবার চেষ্টা করলে নতুন লিংক আসবে।"
                "RATE_LIMITED" ->
                    "সার্ভারটি এখন অনেক বেশি অনুরোধ পাচ্ছে। একটু পরে আবার চেষ্টা করো।"
                "SOURCE_NOT_FOUND", "MANIFEST_HTTP" ->
                    "এই সার্ভার থেকে ভিডিওটি পাওয়া যাচ্ছে না। আবার চেষ্টা করলে অন্য সার্ভার আসবে।"
                "DECODE_ERROR", "UNSUPPORTED_FORMAT" ->
                    "এই ভিডিওর ফরম্যাটটি এই ফোনে চলছে না। আবার চেষ্টা করলে অন্য সার্ভার আসবে।"
                "DRM_ERROR" -> "এই ভিডিওটি DRM-সুরক্ষিত, তাই চালানো যাচ্ছে না।"
                "MANIFEST_MALFORMED" ->
                    "এই সার্ভারের স্ট্রিমটি ঠিকমতো পড়া যাচ্ছে না। আবার চেষ্টা করলে অন্য সার্ভার আসবে।"
                else -> "ভিডিওটি চালানো গেল না। আবার চেষ্টা করে দেখো।"
            }
        } else {
            when (errorClass) {
                "NETWORK", "NETWORK_TIMEOUT", "STALLED", "PLAYBACK_INTERRUPTED" ->
                    "The video could not load because of a network problem. Check your connection and retry."
                "MANIFEST_AUTH", "LINK_EXPIRED" ->
                    "This server link has expired. Retry to get a fresh link."
                "RATE_LIMITED" ->
                    "This server is receiving too many requests right now. Please wait a little and retry."
                "SOURCE_NOT_FOUND", "MANIFEST_HTTP" ->
                    "This server could not provide the video. Retry to try another server."
                "DECODE_ERROR", "UNSUPPORTED_FORMAT" ->
                    "This video format cannot play on this phone. Retry to try another server."
                "DRM_ERROR" -> "This video is DRM-protected and cannot be played."
                "MANIFEST_MALFORMED" ->
                    "This server's stream could not be read. Retry to try another server."
                else -> "The video could not be played. Please retry."
            }
        }
}

/** Subtitle delay label, e.g. "+0.5s" / "-1.5s" (Nuvio SubtitleStylePanel). */
internal fun formatSubtitleDelay(delayMs: Int): String {
    val seconds = delayMs / 1000.0
    return if (delayMs > 0) "+${"%.1f".format(seconds)}s" else "${"%.1f".format(seconds)}s"
}
