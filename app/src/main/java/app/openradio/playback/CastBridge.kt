package app.openradio.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import app.openradio.domain.PodcastEpisodePlayback

/** Live track snapshot attached to a radio [MediaItem] when transferring playback to Google Cast. */
data class CastTrackMetadata(
    val title: String,
    val artist: String? = null,
    val artworkUrl: String? = null,
)

/**
 * Bridge between [RadioService] and the Google Cast integration, backed by Jetpack Media3
 * [androidx.media3.cast.CastPlayer] and [androidx.media3.cast.RemoteCastPlayer] in [CastPlatform].
 */
interface CastPlaybackAdapter {
    /** Unified player exposed to the MediaLibrarySession (a CastPlayer wrapping the local ExoPlayer). */
    val player: Player

    /** True when Google Cast is available to this build. */
    val isCastSupported: Boolean

    /** True while active playback is routed to a remote Cast receiver. */
    val isCastingRemote: Boolean

    /** Friendly name of the currently connected Cast receiver, or null when local. */
    val castDeviceName: String?

    /** Reconciles the current receiver queue item's metadata with the sender's track. */
    fun refreshTrackMetadata() = Unit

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

    /** Returns the currently playing track metadata for [mediaId], if any, for Cast receiver display. */
    fun currentCastTrackMetadata(mediaId: String): CastTrackMetadata? = null

    /** True when the sender received a packet that may explicitly clear the current track. */
    fun hasCastTrackPacket(mediaId: String): Boolean = false
}
