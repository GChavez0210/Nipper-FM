package app.openradio.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import app.openradio.domain.PodcastEpisodePlayback

/**
 * Flavor-agnostic bridge between [RadioService] and the Google Cast integration.
 *
 * The `play` flavor backs this with Jetpack Media3 [androidx.media3.cast.CastPlayer] and
 * [androidx.media3.cast.RemoteCastPlayer]. The `foss` flavor wraps the local [ExoPlayer] directly
 * with zero Google Play services dependencies so F-Droid builds remain completely free of
 * proprietary binaries.
 */
interface CastPlaybackAdapter {
    /** Unified player exposed to the MediaLibrarySession (CastPlayer on `play`, ExoPlayer on `foss`). */
    val player: Player

    /** True when this build flavor includes Google Cast support. */
    val isCastSupported: Boolean

    /** True while active playback is routed to a remote Cast receiver. */
    val isCastingRemote: Boolean

    /** Friendly name of the currently connected Cast receiver, or null when local. */
    val castDeviceName: String?

    /** Ends any active Cast session and returns playback to the local device. */
    fun endCastSession(stopCasting: Boolean = true)

    /** Releases any listeners/resources owned by the adapter (does not release the wrapped players). */
    fun release()
}

/** Callbacks from [CastPlaybackAdapter] into [RadioService]. */
interface CastHostCallbacks {
    /** Invoked when Cast session availability or connected device name changes. */
    fun onCastSessionChanged(isRemote: Boolean, deviceName: String?)

    /** Invoked on remote -> local handback so podcast progress is persisted immediately. */
    fun onPodcastHandbackFromCast(episode: PodcastEpisodePlayback, positionMs: Long, durationMs: Long)

    /**
     * Invoked when the Cast receiver reports a load/playback error or fails to start a session.
     * When [restoredToPhone] is true, the adapter has already initiated handback to phone playback.
     */
    fun onCastMediaError(
        deviceName: String?,
        mediaItem: MediaItem?,
        detailedErrorCode: Int?,
        reason: String?,
        restoredToPhone: Boolean,
    )

    /** Invoked when remote playback actually starts so any prior Cast error can be cleared. */
    fun onCastPlaybackHealthy()
}
