package app.openradio.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.util.UnstableApi
import app.openradio.domain.TrackInfo
import app.openradio.domain.TrackInfoParser
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * The player the media session exposes. It forwards everything to ExoPlayer / CastPlayer but
 * rewrites the current metadata so the phone, notification, lock screen, and Android Auto all
 * present the same hierarchy as Now Playing:
 *
 * - Primary / upfront (`title`, `displayTitle`): song title (or programme name, else station name)
 * - Secondary (`artist`, `subtitle`): artist (with station on 2-line car screens as `"Artist · Station"`,
 *   or station name alone when there is no artist)
 * - Tertiary (`albumTitle`, `description`): station name (shown on 3-line car clusters, AAOS, and
 *   Bluetooth AVRCP when an artist is present)
 *
 * Only the player-level metadata changes. Each media item keeps the station's own metadata, so
 * the station logo and name still identify the station everywhere else.
 */
@OptIn(UnstableApi::class)
class TrackInfoPlayer(
    player: Player,
    private val idleSkip: IdleSkip? = null,
) : ForwardingSimpleBasePlayer(player) {

    /**
     * Lets next and previous start playback while nothing is playing, for steering wheels and
     * Bluetooth remotes that have skip buttons but no Play button. While [shouldStart] is true the
     * skip commands stay enabled, even with an empty queue, and a skip calls [start] instead of
     * moving through the queue.
     */
    interface IdleSkip {
        fun shouldStart(): Boolean
        fun start()
    }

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
        /**
         * APIC cover bytes from the stream's timed ID3. ExoPlayer never exposes these in
         * `mediaMetadata` for station items (their artwork URI takes priority), so they are applied
         * here. Compared by reference: the service reuses the same array for the same track.
         */
        val embeddedArtwork: ByteArray? = null,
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
        val state = trackState()
        if (idleSkip?.shouldStart() != true) return state
        val commands = state.availableCommands.buildUpon().addAll(*SKIP_COMMANDS).build()
        return state.buildUpon().setAvailableCommands(commands).build()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val skip = idleSkip
        if (skip != null && seekCommand in SKIP_COMMANDS && skip.shouldStart()) {
            skip.start()
            return Futures.immediateVoidFuture()
        }
        return super.handleSeek(mediaItemIndex, positionMs, seekCommand)
    }

    private fun trackState(): State {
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
        val rawTitle = base.title?.toString()?.trim().orEmpty()
        val rawArtist = base.artist?.toString()?.trim().orEmpty()
        val e = enrichment
        val effective = when {
            e != null && item?.mediaId == e.mediaId && rawTitle == e.rawTitle && rawArtist == e.rawArtist -> e
            // Never leak a stale station-name displayTitle to Android Auto if ExoPlayer already
            // populated base.title/artist before RadioService pushed its Enrichment.
            rawTitle.isNotEmpty() || rawArtist.isNotEmpty() -> {
                val stationName = item?.mediaMetadata?.station?.toString() ?: base.station?.toString()
                val parsed = TrackInfoParser.parse(rawTitle, rawArtist, stationName)
                Enrichment(
                    mediaId = item?.mediaId,
                    rawTitle = rawTitle,
                    rawArtist = rawArtist,
                    track = parsed,
                    artworkUri = null,
                    clearEmbeddedArtwork = parsed == null,
                )
            }
            else -> return state
        }
        val enriched = enrich(base, item?.mediaMetadata, effective)
        val tracks = if (p.isCommandAvailable(Player.COMMAND_GET_TRACKS)) p.currentTracks else Tracks.EMPTY
        return state.buildUpon().setPlaylist(p.currentTimeline, tracks, enriched).build()
    }

    private fun enrich(base: MediaMetadata, stationMetadata: MediaMetadata?, e: Enrichment): MediaMetadata {
        val stationName = stationMetadata?.station ?: base.station
        val track = e.track
        val hasArtist = !track?.artist.isNullOrBlank()
        val builder = base.buildUpon()
            .setTitle(track?.title)
            .setDisplayTitle(track?.title ?: stationName ?: base.displayTitle)
            .setArtist(track?.artist)
            .setSubtitle(
                if (track == null) stationMetadata?.subtitle ?: base.subtitle
                else listOfNotNull(track.artist, stationName).joinToString(" · "),
            )
            // Populate albumTitle (Bluetooth AVRCP / legacy) and description (AAOS / car clusters)
            // with the station name so 3-line displays show Song Title -> Artist -> Station.
            .setAlbumTitle(if (track != null) stationName else null)
            .setDescription(if (hasArtist) stationName else null)
        if (track == null) {
            builder.setArtworkUri(stationMetadata?.artworkUri ?: base.artworkUri)
        }
        if (e.track == null || e.clearEmbeddedArtwork) {
            builder.setArtworkData(null, null)
        }
        val embedded = e.embeddedArtwork?.takeIf { e.track != null && !e.clearEmbeddedArtwork && it.isNotEmpty() }
        if (embedded != null) {
            builder.setArtworkData(embedded, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
        }
        // Artwork embedded in the current track (ID3 APIC) wins over a looked-up cover.
        if (e.track != null && e.artworkUri != null &&
            (e.clearEmbeddedArtwork || (base.artworkData == null && embedded == null))
        ) {
            builder.setArtworkUri(e.artworkUri)
        }
        return builder.build()
    }

    private companion object {
        val SKIP_COMMANDS = intArrayOf(
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        )
    }
}

/** When a skip should start playback rather than move through the queue (see [TrackInfoPlayer.IdleSkip]). */
object IdleSkipRule {
    /**
     * Only a player that was never started, or was stopped, and is not reporting an error. A
     * failed station keeps the normal skip so the driver can move past it; a paused player keeps
     * it too, so skipping while paused still just changes the station.
     */
    fun startsPlayback(isCastingRemote: Boolean, playbackState: Int, hasError: Boolean, playWhenReady: Boolean): Boolean =
        !isCastingRemote && playbackState == Player.STATE_IDLE && !hasError && !playWhenReady
}
