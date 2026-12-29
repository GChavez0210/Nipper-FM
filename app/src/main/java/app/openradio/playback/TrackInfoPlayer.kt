package app.openradio.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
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
    private val errorNavigation: ErrorNavigation? = null,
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
     * Coordinates queue navigation and error recovery with the service so skipping away from a
     * broken station immediately clears the error, prepares the neighbor (or returns to the last
     * working station when at index 0), and keeps Android Auto controls unlocked.
     */
    interface ErrorNavigation {
        /** Notifies the service of a user-initiated next (+1), previous (-1), or direct jump (0). */
        fun onQueueNavigation(direction: Int)
        /** True when a previously playing station can be restored if there is no earlier queue item. */
        fun canFallbackOnPrevious(): Boolean
        /** Restores the previously playing station; returns true if handled. */
        fun fallbackToPrevious(): Boolean
        /** Called when the user taps Play while in a car non-blocking failed state. */
        fun onRetryFromError()
    }

    /**
     * How player errors are presented while Android Auto is active so the head unit never locks
     * the driver behind a blocking `STATE_ERROR` wall with hidden Next/Previous controls.
     */
    sealed interface CarErrorPresentation {
        /** Expose underlying player error as-is (default phone behavior). */
        data object None : CarErrorPresentation
        /** Mask the transient error as buffering while auto-skip or reconnect runs. */
        data object Recovering : CarErrorPresentation
        /** Present a paused state with a clear label so Play (Retry), Next, and Previous stay active. */
        data class FailedNonBlocking(val label: String) : CarErrorPresentation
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
         * here.
         */
        val embeddedArtwork: ByteArray? = null,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Enrichment) return false
            return mediaId == other.mediaId &&
                rawTitle == other.rawTitle &&
                rawArtist == other.rawArtist &&
                track == other.track &&
                artworkUri == other.artworkUri &&
                clearEmbeddedArtwork == other.clearEmbeddedArtwork &&
                embeddedArtwork.contentEquals(other.embeddedArtwork)
        }

        override fun hashCode(): Int {
            var result = mediaId?.hashCode() ?: 0
            result = 31 * result + rawTitle.hashCode()
            result = 31 * result + rawArtist.hashCode()
            result = 31 * result + (track?.hashCode() ?: 0)
            result = 31 * result + (artworkUri?.hashCode() ?: 0)
            result = 31 * result + clearEmbeddedArtwork.hashCode()
            result = 31 * result + (embeddedArtwork?.contentHashCode() ?: 0)
            return result
        }
    }

    var enrichment: Enrichment? = null
        private set

    fun updateEnrichment(value: Enrichment?) {
        if (value == enrichment) return
        enrichment = value
        invalidateState()
    }

    var carErrorPresentation: CarErrorPresentation = CarErrorPresentation.None
        private set

    fun updateCarErrorPresentation(value: CarErrorPresentation) {
        if (value == carErrorPresentation) return
        carErrorPresentation = value
        invalidateState()
    }

    /** Recomputes available commands and metadata (e.g. when Cast connects or disconnects while idle). */
    fun refreshState() {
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
        val p = player
        val hasPlayerError = state.playerError != null
        val presentation = carErrorPresentation
        val extraCommands = when {
            idleSkip?.shouldStart() == true -> SKIP_COMMANDS
            (hasPlayerError || presentation !is CarErrorPresentation.None) &&
                errorNavigation?.canFallbackOnPrevious() == true -> PREVIOUS_SKIP_COMMANDS
            else -> null
        }
        val needsErrorTransform = hasPlayerError && presentation !is CarErrorPresentation.None
        if (!needsErrorTransform && extraCommands == null) return state

        val builder = state.buildUpon()
        if (extraCommands != null) {
            builder.setAvailableCommands(state.availableCommands.buildUpon().addAll(*extraCommands).build())
        }
        if (hasPlayerError) {
            when (presentation) {
                CarErrorPresentation.None -> Unit
                CarErrorPresentation.Recovering -> {
                    builder.setPlayerError(null)
                    builder.setPlaybackState(Player.STATE_BUFFERING)
                }
                is CarErrorPresentation.FailedNonBlocking -> {
                    val item = if (p.isCommandAvailable(Player.COMMAND_GET_CURRENT_MEDIA_ITEM)) {
                        p.currentMediaItem
                    } else {
                        null
                    }
                    val stationName = item?.mediaMetadata?.station ?: item?.mediaMetadata?.displayTitle
                    val baseMeta = if (p.isCommandAvailable(Player.COMMAND_GET_METADATA)) {
                        p.mediaMetadata
                    } else {
                        MediaMetadata.EMPTY
                    }
                    val errorMeta = baseMeta.buildUpon()
                        .setTitle(presentation.label)
                        .setDisplayTitle(presentation.label)
                        // Stored name: controllers drop an artist that only repeats the station.
                        .setArtist(stationName)
                        .setSubtitle(item?.mediaMetadata?.displayTitle ?: stationName)
                        .setAlbumTitle(null)
                        .setDescription(null)
                        .setArtworkData(null, null)
                        .setArtworkUri(item?.mediaMetadata?.artworkUri ?: baseMeta.artworkUri)
                        .build()
                    builder.setPlayerError(null)
                    builder.setPlaybackState(Player.STATE_READY)
                    builder.setPlayWhenReady(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                    if (p.isCommandAvailable(Player.COMMAND_GET_TIMELINE)) {
                        val tracks = if (p.isCommandAvailable(Player.COMMAND_GET_TRACKS)) p.currentTracks else Tracks.EMPTY
                        // Apply setPlaylist last: buildUpon() on a PlaylistTimeline resets currentMetadata.
                        builder.setPlaylist(p.currentTimeline, tracks, errorMeta)
                    }
                }
            }
        }
        return builder.build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady && player.playbackState == Player.STATE_IDLE && player.playerError != null) {
            errorNavigation?.onRetryFromError()
            if (player.isCommandAvailable(Player.COMMAND_PREPARE)) {
                player.prepare()
            }
            player.play()
            return Futures.immediateVoidFuture()
        }
        return super.handleSetPlayWhenReady(playWhenReady)
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val skip = idleSkip
        if (skip != null && seekCommand in SKIP_COMMANDS && skip.shouldStart()) {
            skip.start()
            return Futures.immediateVoidFuture()
        }
        val nav = errorNavigation
        val isNext = seekCommand == Player.COMMAND_SEEK_TO_NEXT ||
            seekCommand == Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM
        val isPrev = seekCommand == Player.COMMAND_SEEK_TO_PREVIOUS ||
            seekCommand == Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
        val isQueueJump = seekCommand == Player.COMMAND_SEEK_TO_MEDIA_ITEM
        val wasError = player.playerError != null
        val wasIdle = player.playbackState == Player.STATE_IDLE
        val wasCarErrorPresentation = carErrorPresentation !is CarErrorPresentation.None
        if (isNext || isPrev || isQueueJump) {
            nav?.onQueueNavigation(
                when {
                    isNext -> 1
                    isPrev -> -1
                    else -> 0
                },
            )
        }
        val canPrepare = player.isCommandAvailable(Player.COMMAND_PREPARE)
        if (wasError && isNext && player.hasNextMediaItem()) {
            player.seekToNextMediaItem()
            if (canPrepare) player.prepare()
            return Futures.immediateVoidFuture()
        }
        if (wasError && isPrev) {
            if (player.hasPreviousMediaItem()) {
                // Skip straight to the previous station instead of seeking to 0 ms on a dead stream.
                player.seekToPreviousMediaItem()
                if (canPrepare) player.prepare()
                return Futures.immediateVoidFuture()
            }
            if (nav?.fallbackToPrevious() == true) {
                return Futures.immediateVoidFuture()
            }
        } else if (!wasError && isPrev && !player.hasPreviousMediaItem() &&
            wasCarErrorPresentation &&
            nav?.fallbackToPrevious() == true
        ) {
            return Futures.immediateVoidFuture()
        }
        val prevIndex = if (player.isCommandAvailable(Player.COMMAND_GET_TIMELINE)) {
            player.currentMediaItemIndex
        } else {
            C.INDEX_UNSET
        }
        val future = super.handleSeek(mediaItemIndex, positionMs, seekCommand)
        if ((wasError || (wasIdle && player.playWhenReady)) && (isNext || isPrev || isQueueJump)) {
            val newIndex = if (player.isCommandAvailable(Player.COMMAND_GET_TIMELINE)) {
                player.currentMediaItemIndex
            } else {
                C.INDEX_UNSET
            }
            if (newIndex != prevIndex && canPrepare) {
                player.prepare()
            }
        }
        return future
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
        // An item's displayTitle is its station name in the app language; station is the stored name.
        val stationName = stationMetadata?.displayTitle ?: stationMetadata?.station ?: base.station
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
        val hasEmbedded = embedded != null ||
            (e.track != null && !e.clearEmbeddedArtwork && base.artworkData != null)
        if (hasEmbedded) {
            // Clear the inherited station artworkUri so legacy controllers (Android Auto, Bluetooth)
            // display the embedded APIC cover bitmap instead of preferring the station logo URI.
            builder.setArtworkUri(null)
        } else if (e.track != null && e.artworkUri != null) {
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
        val PREVIOUS_SKIP_COMMANDS = intArrayOf(
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        )
    }
}

/** When a skip should start playback rather than move through the queue (see [TrackInfoPlayer.IdleSkip]). */
object IdleSkipRule {
    /**
     * Only a player that was never started, or was stopped, and is not reporting an error.
     * Note that ExoPlayer's `stop()` transitions to `Player.STATE_IDLE` without clearing
     * `playWhenReady`, so we intentionally do not require `!playWhenReady` here. A failed station
     * keeps the normal skip so the driver can move past it; a paused player (`STATE_READY`) keeps
     * it too, so skipping while paused still just changes the station.
     */
    fun startsPlayback(isCastingRemote: Boolean, playbackState: Int, hasError: Boolean): Boolean =
        !isCastingRemote && playbackState == Player.STATE_IDLE && !hasError
}
