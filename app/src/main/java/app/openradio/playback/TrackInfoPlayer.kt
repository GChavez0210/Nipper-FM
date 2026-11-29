package app.openradio.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import app.openradio.domain.TrackInfo

/**
 * The player the media session exposes. It forwards everything to ExoPlayer but rewrites the
 * current metadata so the phone, notification, lock screen, and Android Auto show the artist and
 * song as separate fields, plus cover art when one was found.
 *
 * Only the player-level metadata changes. Each media item keeps the station's own metadata, so
 * the station logo and name still identify the station everywhere else.
 */
@OptIn(UnstableApi::class)
class TrackInfoPlayer(player: Player) : ForwardingSimpleBasePlayer(player) {

    /**
     * What the service learned about the current station's track. Keyed on the underlying player's
     * [mediaId], [rawTitle], and [rawArtist] so stale enrichment is ignored the instant the stream
     * moves to a new song or station. A null [track] explicitly clears blank or station-name titles
     * and any previous song's artist or embedded artwork.
     */
    data class Enrichment(
        val mediaId: String?,
        val rawTitle: String,
        val rawArtist: String,
        val track: TrackInfo?,
        val artworkUri: Uri? = null,
        val clearEmbeddedArtwork: Boolean = false,
    )

    var enrichment: Enrichment? = null
        private set

    fun updateEnrichment(value: Enrichment?) {
        if (value == enrichment) return
        enrichment = value
        invalidateState()
    }

    private var loadedPodcastArtwork: Pair<String, Uri>? = null

    fun updatePodcastArtwork(value: Pair<String, Uri>?) {
        if (value == loadedPodcastArtwork) return
        loadedPodcastArtwork = value
        invalidateState()
    }

    override fun getState(): State {
        val state = super.getState()
        val p = player
        if (!p.isCommandAvailable(Player.COMMAND_GET_TIMELINE) || !p.isCommandAvailable(Player.COMMAND_GET_METADATA)) {
            return state
        }
        val base = p.mediaMetadata
        val item = p.currentMediaItem
        if (item?.mediaMetadata?.mediaType == MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE) {
            // Supply an immediate bitmap through the fallback URI while the publisher image loads.
            val uri = loadedPodcastArtwork?.takeIf { it.first == item.mediaId }?.second
                ?: ArtworkContentProvider.defaultLogoUri()
            val metadata = base.buildUpon().setArtworkUri(uri).setArtworkData(null, null).build()
            val tracks = if (p.isCommandAvailable(Player.COMMAND_GET_TRACKS)) p.currentTracks else Tracks.EMPTY
            return state.buildUpon().setPlaylist(p.currentTimeline, tracks, metadata).build()
        }
        val e = enrichment ?: return state
        val rawTitle = base.title?.toString()?.trim().orEmpty()
        val rawArtist = base.artist?.toString()?.trim().orEmpty()
        // A stale enrichment (the stream moved on to the next song or station) is ignored until updated.
        if (p.currentMediaItem?.mediaId != e.mediaId || rawTitle != e.rawTitle || rawArtist != e.rawArtist) {
            return state
        }
        val enriched = enrich(base, item?.mediaMetadata, e)
        val tracks = if (p.isCommandAvailable(Player.COMMAND_GET_TRACKS)) p.currentTracks else Tracks.EMPTY
        return state.buildUpon().setPlaylist(p.currentTimeline, tracks, enriched).build()
    }

    private fun enrich(base: MediaMetadata, stationMetadata: MediaMetadata?, e: Enrichment): MediaMetadata {
        val stationName = stationMetadata?.station ?: base.station
        val track = e.track
        val builder = base.buildUpon()
            .setTitle(track?.title)
            .setDisplayTitle(track?.title ?: stationName ?: base.displayTitle)
            .setArtist(track?.artist)
            .setSubtitle(
                if (track == null) stationMetadata?.subtitle ?: base.subtitle
                else listOfNotNull(track.artist, stationName).joinToString(" · "),
            )
        if (track == null) {
            builder.setArtworkUri(stationMetadata?.artworkUri ?: base.artworkUri)
        }
        if (e.track == null || e.clearEmbeddedArtwork) {
            builder.setArtworkData(null, null)
        }
        // Artwork embedded in the current track (ID3 APIC) wins over a looked-up cover.
        if (e.track != null && e.artworkUri != null && (e.clearEmbeddedArtwork || base.artworkData == null)) {
            builder.setArtworkUri(e.artworkUri)
        }
        return builder.build()
    }
}
