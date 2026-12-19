package app.netlify.zaynplay.ui.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import org.json.JSONObject

/**
 * (Phase 5B native Player) The ViewModel that owns the Zayn player
 * runtime and the PiP manager. MainActivity creates it (via
 * ViewModelProvider, mirroring ProvidersViewModel), implements
 * PlayerEngine with zaynEngine.call, and forwards engine events +
 * stage visibility + PiP callbacks to it. The ViewModel never
 * touches ZaynPlayer / ZaynEngine directly — every engine
 * call goes through the PlayerEngine seam.
 *
 * Public because MainActivity (in :app) creates and drives it; the
 * runtime itself stays internal to this module.
 */
class PlayerViewModel(
    engine: PlayerEngine,
) : ViewModel() {
    internal val runtime = ZaynPlayerRuntime(engine, viewModelScope)

    /** (v2.1.54) Rebind to the current activity's engine on every
     *  onCreate, like every other ViewModel: this VM survives
     *  recreate() but the old activity's engine/player is released,
     *  which silently killed drag/options while video played. */
    fun updateEngine(engine: PlayerEngine) {
        runtime.updateEngine(engine)
    }

    fun clearServerSwitching() {
        runtime.serverSwitching = false
    }

    /** MainActivity's playerEventCallback forwards engine events here:
     *  playerState / playerTracksChanged / subtitleCues / playerFirstFrame
     *  / playerEnded (see MainActivity wiring in the port report). */
    fun onEngineEvent(type: String, data: JSONObject) {
        runtime.onEngineEvent(type, data)
    }

    /** Stage rect flipped visible: a new play mounts — show controls,
     *  reset the loading overlay, refresh the track inventory. */
    fun onStageVisible() {
        runtime.onStageVisible()
    }

    fun onStageHidden() {
        runtime.onStageHidden()
    }

    /** Metadata for the current play, set by MainActivity from the
     *  played item when the player enters. */
    fun setMetadata(
        title: String,
        streamTitle: String,
        providerName: String,
        releaseInfo: String?,
        seasonNumber: Int?,
        episodeNumber: Int?,
        episodeTitle: String?,
        artworkUrl: String?,
        isSeries: Boolean,
        playUrl: String = "",
    ) {
        runtime.setMetadata(
            title = title,
            streamTitle = streamTitle,
            providerName = providerName,
            releaseInfo = releaseInfo,
            seasonNumber = seasonNumber,
            episodeNumber = episodeNumber,
            episodeTitle = episodeTitle,
            artworkUrl = artworkUrl,
            isSeries = isSeries,
            playUrl = playUrl,
        )
    }

    /** (v2.1.29) Episode feed from MainActivity: the details
     *  episode rows mapped to PlayerEpisode there (:player-ui has
     *  no :browse-ui dependency, so EpisodeRow cannot cross), plus
     *  the index now playing (-1 / empty list for a movie or
     *  download — clears any previous series' panel + Next). */
    fun setEpisodes(episodes: List<PlayerEpisode>, currentIndex: Int) {
        runtime.setEpisodes(episodes, currentIndex)
    }

    /** (Phase 6) Server feed from MainActivity's native player
     *  starter: the server list for the current play (auto mode) or
     *  on demand (manual mode / Sources tap). */
    fun setSources(links: List<ZaynPlayerLink>) {
        runtime.sourceLinks = links
        runtime.sourcesAvailable = links.isNotEmpty()
        runtime.sourcesLoading = false
    }

    fun setSourcesLoading(loading: Boolean, error: String? = null) {
        runtime.sourcesLoading = loading
        runtime.sourcesError = error
    }

    fun setSourcesAvailable(available: Boolean) {
        runtime.sourcesAvailable = available
    }

    fun showSourcesPanel() {
        runtime.requestSourcesPanel()
    }

    /** (Phase 6) MainActivity wires these: server tap → re-play from
     *  that server; Sources tap with an empty list → lazy fetch. */
    var onServerSelected: ((ZaynPlayerLink) -> Unit)?
        get() = runtime.onServerSelected
        set(value) { runtime.onServerSelected = value }
    var onSourcesRequested: (() -> Unit)?
        get() = runtime.onSourcesRequested
        set(value) { runtime.onSourcesRequested = value }

    /** (v2.1.29) MainActivity wires these: episode tap / Next →
     *  save progress + re-play that episode; open-in-external →
     *  externalPlay with the real last play params + toast. */
    var onEpisodeSelected: ((PlayerEpisode) -> Unit)?
        get() = runtime.onEpisodeSelected
        set(value) { runtime.onEpisodeSelected = value }
    var onOpenExternalPlayer: (() -> Unit)?
        get() = runtime.onOpenExternalPlayer
        set(value) { runtime.onOpenExternalPlayer = value }
    var onRetryPlayback: (() -> Unit)?
        get() = runtime.onRetryPlayback
        set(value) { runtime.onRetryPlayback = value }

    val hasSources: Boolean get() = runtime.sourceLinks.isNotEmpty()
    val isInPip: Boolean get() = runtime.isInPip

    /** MainActivity's onPictureInPictureModeChanged pushes here. */
    fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean) {
        runtime.isInPip = isInPictureInPictureMode
    }

    /** (v2.1.29 seek-error) A manual Retry whose fresh play failed:
     *  put the error overlay back with its reason. */
    fun showPlaybackError(errorClass: String?) {
        runtime.showPlaybackError(errorClass)
    }

    fun togglePlayback() {
        runtime.togglePlayback()
    }

    fun pausePlayback() {
        runtime.pausePlayback()
    }

    /** (v2.6.5 playback) Player exit: drop any volume boost
     *  back to plain system volume (engine stop does the same;
     *  this keeps the gesture level truthful for the next play). */
    fun resetVolumeBoost() {
        runtime.gestureController?.resetVolumeBoost()
    }

    val isPlaying: Boolean get() = runtime.snapshot.isPlaying
    val videoWidth: Int get() = runtime.snapshot.videoWidth
    val videoHeight: Int get() = runtime.snapshot.videoHeight

    /** Back handling: dismiss the topmost panel/modal first; false
     *  means "no panel open — MainActivity exits the player". */
    fun popBack(): Boolean = runtime.popBack()

    override fun onCleared() {
        super.onCleared()
        runtime.gestureController?.dispose()
    }
}
