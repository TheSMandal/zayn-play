package app.netlify.zaynplay.ui.player

import org.json.JSONObject

/**
 * (Phase 5B native Player) The seam between the Compose player and Zayn's
 * UNCHANGED engine. MainActivity implements this with ZaynEngine.call —
 * the exact bridge entry point the WebView page uses (ZaynEngine.kt:829,
 * `override suspend fun call(method, params, requestId)`), so every native
 * control goes through the same dead-session latch, logging and error
 * shapes as the fallback. The module never touches ZaynPlayer or
 * ZaynEngine directly.
 *
 * Verified bridge methods (ZaynEngine.kt dispatch, lines 972-989):
 * - playerControl {action, value?} — toggle/pause/resume/seek/rate/volume/
 *   mute/stop/setSubtitle/setAudio/setSubtitleTrack/setSubtitleUrl/
 *   setSubtitleOff/nextEp/prevEp (playerControl, :5278)
 * - playerTracks — {ready, audio:[{id,lang,label,selected,codec?}],
 *   subtitles:[{id,lang,label,selected}]} (playerTracks, :639 / :978)
 * - playerAspect {ratio} — fit/fill/zoom/16:9/4:3 (playerAspect, :5355)
 * - playerState — the stateSnapshot (playerState, :980)
 * - links {…play params…} — ranked links + provider subtitles (links, :972)
 * - externalPlay {app} — VLC / MX Player / JustPlayer (externalPlay, :981)
 * - subtitlesSearch {title, lang, year?} / subtitlesLoad {id} — Addic7ed
 *   (subtitlesSearch/subtitlesLoad, :988-989)
 *
 * Public because MainActivity (in :app) implements it; everything else
 * in this module stays internal.
 */
interface PlayerEngine {
    /**
     * One bridge call. [method] is the bridge name above; [params] its
     * JSON params. Returns the bridge reply object (an `ok(...)` or
     * `err(...)` object, exactly as the page sees it).
     */
    suspend fun call(method: String, params: JSONObject): JSONObject
}
