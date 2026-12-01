package app.netlify.zaynplay.ui.player

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import org.json.JSONObject

/**
 * (Phase 5B native Player) The ViewModel that owns the Zayn player
 * runtime and the PiP manager. MainActivity creates it (via
 * ViewModelProvider, mirroring ProvidersViewModel), implements
 * PlayerEngine with zaynEngine.call, and forwards engine events +
 * stage-rect visibility + PiP callbacks to it. The ViewModel never
 * touches ZaynPlayer / ZaynEngine / the WebView directly — every engine
 * call goes through the PlayerEngine seam.
 *
 * Public because MainActivity (in :app) creates and drives it; the
 * runtime itself stays internal to this module.
 */
class PlayerViewModel(
    engine: PlayerEngine,
) : ViewModel() {
    internal val runtime = ZaynPlayerRuntime(engine, viewModelScope)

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

    /** Metadata read from the WebView page DOM (#p-title / #p-vsub /
     *  #stage-img) when the stage becomes visible. The stage rect
     *  itself carries no title/metadata. */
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
        )
    }

    /** MainActivity's onPictureInPictureModeChanged pushes here. */
    fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean) {
        runtime.isInPip = isInPictureInPictureMode
    }

    fun togglePlayback() {
        runtime.togglePlayback()
    }

    fun pausePlayback() {
        runtime.pausePlayback()
    }

    val isPlaying: Boolean get() = runtime.snapshot.isPlaying
    val videoWidth: Int get() = runtime.snapshot.videoWidth
    val videoHeight: Int get() = runtime.snapshot.videoHeight

    /** Back handling: dismiss the topmost panel/modal first; false
     *  means "no panel open — fall through to the page's goBack()". */
    fun popBack(): Boolean = runtime.popBack()

    override fun onCleared() {
        super.onCleared()
        runtime.gestureController?.dispose()
    }
}
