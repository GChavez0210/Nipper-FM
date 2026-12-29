package app.openradio.playback

import android.os.Looper
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import app.openradio.domain.Station
import app.openradio.domain.TrackInfo
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
class TrackInfoPlayerTest {

    private val station = Station(
        id = "st-1",
        name = "Radio Deejay",
        streamUrl = "https://example.org/stream.m3u8",
        faviconUrl = "https://example.org/logo.png",
        country = "Italy",
        countryCode = "IT",
        state = "Milan",
    )

    private class FakePlayer(
        private var item: MediaItem,
        private var metadata: MediaMetadata,
    ) : SimpleBasePlayer(Looper.getMainLooper()) {

        fun updateMetadata(next: MediaMetadata) {
            metadata = next
            invalidateState()
        }

        override fun getState(): State = State.Builder()
            .setAvailableCommands(
                Player.Commands.Builder()
                    .addAll(
                        COMMAND_GET_TIMELINE,
                        COMMAND_GET_CURRENT_MEDIA_ITEM,
                        COMMAND_GET_METADATA,
                        COMMAND_GET_TRACKS,
                    )
                    .build(),
            )
            .setPlaylist(
                listOf(
                    MediaItemData.Builder("uid-0")
                        .setMediaItem(item)
                        .setMediaMetadata(metadata)
                        .build(),
                ),
            )
            .build()
    }

    /** A queue player that records the skips it receives. Advertises skips only with items, like ExoPlayer. */
    private class QueuePlayer(
        private val items: List<MediaItem>,
        private val playbackState: Int,
    ) : SimpleBasePlayer(Looper.getMainLooper()) {
        val seekCommands = mutableListOf<Int>()

        override fun getState(): State {
            val commands = Player.Commands.Builder()
                .addAll(COMMAND_GET_TIMELINE, COMMAND_GET_CURRENT_MEDIA_ITEM, COMMAND_GET_METADATA, COMMAND_GET_TRACKS)
            if (items.isNotEmpty()) {
                commands.addAll(
                    COMMAND_SEEK_TO_NEXT,
                    COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    COMMAND_SEEK_TO_PREVIOUS,
                    COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                )
            }
            return State.Builder()
                .setAvailableCommands(commands.build())
                .setPlaylist(
                    items.mapIndexed { i, item ->
                        MediaItemData.Builder("uid-$i").setMediaItem(item).setMediaMetadata(item.mediaMetadata).build()
                    },
                )
                .setPlaybackState(playbackState)
                .build()
        }

        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
            seekCommands += seekCommand
            return Futures.immediateVoidFuture()
        }
    }

    private class FakeIdleSkip(var idle: Boolean) : TrackInfoPlayer.IdleSkip {
        var starts = 0
        override fun shouldStart() = idle
        override fun start() {
            starts++
        }
    }

    private val stationB = station.copy(id = "st-2", name = "Radio Two")

    @Test
    fun emptyIdlePlayerEnablesNextAndPreviousAndBothStartPlayback() {
        val skip = FakeIdleSkip(idle = true)
        val player = TrackInfoPlayer(QueuePlayer(emptyList(), Player.STATE_IDLE), skip)

        assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
        assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))
        player.seekToNext()
        player.seekToPrevious()
        player.seekToNextMediaItem()
        assertEquals(3, skip.starts)
    }

    @Test
    fun idleQueueStartsInsteadOfMovingToAnotherStation() {
        val fake = QueuePlayer(
            listOf(station.toMediaItem(playable = true), stationB.toMediaItem(playable = true)),
            Player.STATE_IDLE,
        )
        val skip = FakeIdleSkip(idle = true)
        val player = TrackInfoPlayer(fake, skip)

        player.seekToNext()
        assertEquals(1, skip.starts)
        assertTrue(fake.seekCommands.isEmpty())
    }

    @Test
    fun skipWhilePlayingOrPausedStillMovesThroughTheQueue() {
        val fake = QueuePlayer(
            listOf(station.toMediaItem(playable = true), stationB.toMediaItem(playable = true)),
            Player.STATE_READY,
        )
        val skip = FakeIdleSkip(idle = false)
        val player = TrackInfoPlayer(fake, skip)

        player.seekToNext()
        assertEquals(0, skip.starts)
        assertEquals(listOf(Player.COMMAND_SEEK_TO_NEXT), fake.seekCommands)
    }

    @Test
    fun emptyPlayerKeepsSkipDisabledWhenSkipShouldNotStart() {
        val skip = FakeIdleSkip(idle = false)
        val player = TrackInfoPlayer(QueuePlayer(emptyList(), Player.STATE_IDLE), skip)
        assertFalse(player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))

        val plain = TrackInfoPlayer(QueuePlayer(emptyList(), Player.STATE_IDLE))
        assertFalse(plain.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
    }

    @Test
    fun refreshStateUpdatesAvailableSkipCommandsWhenIdleChanges() {
        val skip = FakeIdleSkip(idle = true)
        val player = TrackInfoPlayer(QueuePlayer(emptyList(), Player.STATE_IDLE), skip)
        assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
        assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))

        // Simulate Cast starting while idle without any underlying player event.
        skip.idle = false
        player.refreshState()
        assertFalse(player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
        assertFalse(player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))

        // Simulate Cast disconnecting back to idle local player.
        skip.idle = true
        player.refreshState()
        assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
        assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))
    }

    @Test
    fun enrichmentUsesContentEqualityForEmbeddedArtworkBytes() {
        val item = station.toMediaItem(playable = true)
        val fake = FakePlayer(item, item.mediaMetadata)
        val player = TrackInfoPlayer(fake)
        var metadataEvents = 0
        player.addListener(object : Player.Listener {
            override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                metadataEvents++
            }
        })

        val first = TrackInfoPlayer.Enrichment(
            mediaId = item.mediaId,
            rawTitle = "",
            rawArtist = "",
            track = TrackInfo("Song", "Artist"),
            embeddedArtwork = byteArrayOf(1, 2, 3, 4),
        )
        val second = TrackInfoPlayer.Enrichment(
            mediaId = item.mediaId,
            rawTitle = "",
            rawArtist = "",
            track = TrackInfo("Song", "Artist"),
            embeddedArtwork = byteArrayOf(1, 2, 3, 4),
        )
        assertEquals(first, second)
        assertEquals(first.hashCode(), second.hashCode())

        // Prime SimpleBasePlayer state before updating enrichment, as MediaSession does.
        assertEquals(item.mediaMetadata.displayTitle, player.mediaMetadata.displayTitle)
        player.updateEnrichment(first)
        org.robolectric.Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, metadataEvents)
        // Distinct ByteArray with identical bytes must short-circuit and not invalidate state again.
        player.updateEnrichment(second)
        org.robolectric.Shadows.shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, metadataEvents)
        assertTrue(player.enrichment === first)
    }

    @Test
    fun idleSkipRuleOnlyStartsAnIdleHealthyLocalPlayer() {
        assertTrue(IdleSkipRule.startsPlayback(false, Player.STATE_IDLE, hasError = false))
        // A failed station: next must move past it.
        assertFalse(IdleSkipRule.startsPlayback(false, Player.STATE_IDLE, hasError = true))
        // Paused or playing: next changes station as before.
        assertFalse(IdleSkipRule.startsPlayback(false, Player.STATE_READY, hasError = false))
        assertFalse(IdleSkipRule.startsPlayback(false, Player.STATE_BUFFERING, hasError = false))
        assertFalse(IdleSkipRule.startsPlayback(false, Player.STATE_ENDED, hasError = false))
        // Casting: the Cast device owns its queue.
        assertFalse(IdleSkipRule.startsPlayback(true, Player.STATE_IDLE, hasError = false))
    }

    @Test
    fun songWithArtistPutsTitleUpfrontThenArtistThenStation() {
        val item = station.toMediaItem(playable = true)
        val fake = FakePlayer(item, item.mediaMetadata)
        val player = TrackInfoPlayer(fake)

        val coverUri = "https://cdn.example.com/cover.jpg".toUri()
        player.updateEnrichment(
            TrackInfoPlayer.Enrichment(
                mediaId = item.mediaId,
                rawTitle = "",
                rawArtist = "",
                track = TrackInfo("Sex on fire", "KINGS OF LEON"),
                artworkUri = coverUri,
                clearEmbeddedArtwork = true,
            ),
        )

        val meta = player.mediaMetadata
        assertEquals("Sex on fire", meta.title?.toString())
        assertEquals("Sex on fire", meta.displayTitle?.toString())
        assertEquals("KINGS OF LEON", meta.artist?.toString())
        assertEquals("KINGS OF LEON · Radio Deejay", meta.subtitle?.toString())
        assertEquals("Radio Deejay", meta.albumTitle?.toString())
        assertEquals("Radio Deejay", meta.description?.toString())
        assertEquals(coverUri, meta.artworkUri)
    }

    @Test
    fun titleOnlyProgrammeShowsProgrammeUpfrontAndStationSecond() {
        val item = station.toMediaItem(playable = true)
        val fake = FakePlayer(item, item.mediaMetadata)
        val player = TrackInfoPlayer(fake)

        player.updateEnrichment(
            TrackInfoPlayer.Enrichment(
                mediaId = item.mediaId,
                rawTitle = "",
                rawArtist = "",
                track = TrackInfo("Umberto e Damiano", null),
                artworkUri = null,
                clearEmbeddedArtwork = true,
            ),
        )

        val meta = player.mediaMetadata
        assertEquals("Umberto e Damiano", meta.title?.toString())
        assertEquals("Umberto e Damiano", meta.displayTitle?.toString())
        assertNull(meta.artist)
        assertEquals("Radio Deejay", meta.subtitle?.toString())
        assertEquals("Radio Deejay", meta.albumTitle?.toString())
        assertNull(meta.description)
    }

    @Test
    fun clearedTrackRestoresStationNameAndLocationWithNullTitle() {
        val item = station.toMediaItem(playable = true)
        val baseWithIcy = item.mediaMetadata.buildUpon().setTitle("KINGS OF LEON - Sex on fire").build()
        val fake = FakePlayer(item, baseWithIcy)
        val player = TrackInfoPlayer(fake)

        player.updateEnrichment(
            TrackInfoPlayer.Enrichment(
                mediaId = item.mediaId,
                rawTitle = "KINGS OF LEON - Sex on fire",
                rawArtist = "",
                track = null,
                artworkUri = null,
                clearEmbeddedArtwork = true,
            ),
        )

        val meta = player.mediaMetadata
        assertNull(meta.title)
        assertEquals("Radio Deejay", meta.displayTitle?.toString())
        assertNull(meta.artist)
        assertEquals("Milan, Italy", meta.subtitle?.toString())
        assertNull(meta.albumTitle)
        assertNull(meta.description)
    }

    @Test
    fun baseTitleUpdateWithoutEnrichmentImmediatelyUpdatesDisplayTitleForAndroidAuto() {
        val item = station.toMediaItem(playable = true)
        val fake = FakePlayer(item, item.mediaMetadata)
        val player = TrackInfoPlayer(fake)

        // Simulate ExoPlayer receiving ICY StreamTitle before RadioService calls updateEnrichment.
        // Without the fallback enrichment, displayTitle stayed stuck on "Radio Deejay".
        fake.updateMetadata(
            item.mediaMetadata.buildUpon()
                .setTitle("Fabrizio De André - La città vecchia")
                .build(),
        )

        val meta = player.mediaMetadata
        assertEquals("La città vecchia", meta.title?.toString())
        assertEquals("La città vecchia", meta.displayTitle?.toString())
        assertEquals("Fabrizio De André", meta.artist?.toString())
        assertEquals("Fabrizio De André · Radio Deejay", meta.subtitle?.toString())
        assertEquals("Radio Deejay", meta.albumTitle?.toString())
        assertEquals("Radio Deejay", meta.description?.toString())
    }

    @Test
    fun translatedStationNameIsShownWhileTheStoredNameStillFiltersTitles() {
        val stored = station.toMediaItem(playable = true)
        val item = stored.buildUpon()
            .setMediaMetadata(stored.mediaMetadata.buildUpon().setDisplayTitle("Nombre traducido").build())
            .build()
        fun shownWhenStreamSends(title: String): MediaMetadata =
            TrackInfoPlayer(FakePlayer(item, item.mediaMetadata.buildUpon().setTitle(title).build())).mediaMetadata

        val stationOnly = shownWhenStreamSends(station.name)
        assertNull(stationOnly.title)
        assertEquals("Nombre traducido", stationOnly.displayTitle?.toString())

        val meta = shownWhenStreamSends("Fabrizio De André - La città vecchia")
        assertEquals("La città vecchia", meta.title?.toString())
        assertEquals("Fabrizio De André · Nombre traducido", meta.subtitle?.toString())
        assertEquals("Nombre traducido", meta.albumTitle?.toString())
        assertEquals(station.name, meta.station?.toString())
    }

    @Test
    fun embeddedArtworkIsPreservedWhenNotClearedAndSuppressesLookupUri() {
        val item = station.toMediaItem(playable = true)
        val apic = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        val baseWithApic = item.mediaMetadata.buildUpon()
            .setArtworkData(apic, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
            .build()
        val fake = FakePlayer(item, baseWithApic)
        val player = TrackInfoPlayer(fake)

        val lookupUri = "https://cdn.example.com/lookup.jpg".toUri()
        player.updateEnrichment(
            TrackInfoPlayer.Enrichment(
                mediaId = item.mediaId,
                rawTitle = "",
                rawArtist = "",
                track = TrackInfo("Song", "Artist"),
                artworkUri = lookupUri,
                clearEmbeddedArtwork = false,
            ),
        )

        val meta = player.mediaMetadata
        org.junit.Assert.assertArrayEquals(apic, meta.artworkData)
        assertNull(meta.artworkUri)
    }

    @Test
    fun streamCoverFromEnrichmentShowsEvenThoughThePlayerDroppedIt() {
        // ExoPlayer drops in-stream APIC when the item has an artwork URI: the base has no bytes.
        val item = station.toMediaItem(playable = true)
        val fake = FakePlayer(item, item.mediaMetadata)
        val player = TrackInfoPlayer(fake)
        val apic = byteArrayOf(9, 8, 7, 6)

        player.updateEnrichment(
            TrackInfoPlayer.Enrichment(
                mediaId = item.mediaId,
                rawTitle = "",
                rawArtist = "",
                track = TrackInfo("Song", "Artist"),
                artworkUri = "https://cdn.example.com/lookup.jpg".toUri(),
                clearEmbeddedArtwork = false,
                embeddedArtwork = apic,
            ),
        )

        val meta = player.mediaMetadata
        org.junit.Assert.assertArrayEquals(apic, meta.artworkData)
        assertEquals(MediaMetadata.PICTURE_TYPE_FRONT_COVER, meta.artworkDataType)
        // Embedded cover clears artworkUri so legacy controllers (Android Auto) don't prefer the station logo URI.
        assertNull(meta.artworkUri)
    }

    @Test
    fun streamCoverIsNotAppliedWhenClearedOrWithoutATrack() {
        val item = station.toMediaItem(playable = true)
        val apic = byteArrayOf(1, 1, 1)
        val cleared = TrackInfoPlayer(FakePlayer(item, item.mediaMetadata))
        cleared.updateEnrichment(
            TrackInfoPlayer.Enrichment(
                mediaId = item.mediaId,
                rawTitle = "",
                rawArtist = "",
                track = TrackInfo("Next", "Artist"),
                clearEmbeddedArtwork = true,
                embeddedArtwork = apic,
            ),
        )
        assertNull(cleared.mediaMetadata.artworkData)

        val noTrack = TrackInfoPlayer(FakePlayer(item, item.mediaMetadata))
        noTrack.updateEnrichment(
            TrackInfoPlayer.Enrichment(
                mediaId = item.mediaId,
                rawTitle = "",
                rawArtist = "",
                track = null,
                embeddedArtwork = apic,
            ),
        )
        assertNull(noTrack.mediaMetadata.artworkData)
    }

    @Test
    fun embeddedArtworkIsClearedWhenClearFlagSet() {
        val item = station.toMediaItem(playable = true)
        val apic = byteArrayOf(1, 2, 3, 4)
        val baseWithApic = item.mediaMetadata.buildUpon()
            .setArtworkData(apic, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
            .build()
        val fake = FakePlayer(item, baseWithApic)
        val player = TrackInfoPlayer(fake)

        val nextUri = "https://cdn.example.com/stream.jpg".toUri()
        player.updateEnrichment(
            TrackInfoPlayer.Enrichment(
                mediaId = item.mediaId,
                rawTitle = "",
                rawArtist = "",
                track = TrackInfo("Next", "Artist"),
                artworkUri = nextUri,
                clearEmbeddedArtwork = true,
            ),
        )

        val meta = player.mediaMetadata
        assertNull(meta.artworkData)
        assertEquals(nextUri, meta.artworkUri)
    }

    /** Stateful queue player that models ExoPlayer's STATE_IDLE + playerError behavior on seek/prepare/play. */
    private class ErrorQueuePlayer(
        private val items: List<MediaItem>,
        startIndex: Int = 0,
        private var currentError: androidx.media3.common.PlaybackException? = null,
    ) : SimpleBasePlayer(Looper.getMainLooper()) {
        private var index = startIndex
        private var state = if (currentError != null) STATE_IDLE else STATE_READY
        private var playWhenReadyFlag = true
        var prepareCalls = 0
        var playCalls = 0

        override fun getState(): State {
            val commands = Player.Commands.Builder()
                .addAll(
                    COMMAND_GET_TIMELINE,
                    COMMAND_GET_CURRENT_MEDIA_ITEM,
                    COMMAND_GET_METADATA,
                    COMMAND_GET_TRACKS,
                    COMMAND_PREPARE,
                    COMMAND_PLAY_PAUSE,
                    COMMAND_SEEK_TO_MEDIA_ITEM,
                )
            if (index + 1 < items.size) {
                commands.addAll(COMMAND_SEEK_TO_NEXT, COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
            }
            if (index > 0) {
                commands.addAll(COMMAND_SEEK_TO_PREVIOUS, COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
            }
            return State.Builder()
                .setAvailableCommands(commands.build())
                .setPlaylist(
                    items.mapIndexed { i, item ->
                        MediaItemData.Builder("uid-$i").setMediaItem(item).setMediaMetadata(item.mediaMetadata).build()
                    },
                )
                .setCurrentMediaItemIndex(index)
                .setPlaybackState(state)
                .setPlayWhenReady(playWhenReadyFlag, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                .setPlayerError(currentError)
                .build()
        }

        override fun handlePrepare(): ListenableFuture<*> {
            prepareCalls++
            currentError = null
            state = Player.STATE_BUFFERING
            return Futures.immediateVoidFuture()
        }

        override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
            if (playWhenReady) playCalls++
            playWhenReadyFlag = playWhenReady
            return Futures.immediateVoidFuture()
        }

        override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
            if (mediaItemIndex in items.indices) {
                index = mediaItemIndex
            }
            // Mirrors ExoPlayer: seekTo in STATE_IDLE does NOT clear currentError or call prepare().
            return Futures.immediateVoidFuture()
        }
    }

    private class FakeErrorNav(var canFallback: Boolean = false) : TrackInfoPlayer.ErrorNavigation {
        val directions = mutableListOf<Int>()
        var fallbacks = 0
        var retries = 0

        override fun onQueueNavigation(direction: Int) {
            directions += direction
        }

        override fun canFallbackOnPrevious(): Boolean = canFallback

        override fun fallbackToPrevious(): Boolean {
            if (!canFallback) return false
            fallbacks++
            return true
        }

        override fun onRetryFromError() {
            retries++
        }
    }

    private fun sourceError() = androidx.media3.common.PlaybackException(
        "Source error",
        null,
        androidx.media3.common.PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
    )

    @Test
    fun skippingNextAndPreviousFromErrorClearsErrorAndPreparesNeighbor() {
        val items = listOf(
            station.toMediaItem(playable = true),
            stationB.toMediaItem(playable = true),
            station.copy(id = "st-3", name = "Radio Three").toMediaItem(playable = true),
        )
        val fake = ErrorQueuePlayer(items, startIndex = 1, currentError = sourceError())
        val nav = FakeErrorNav()
        val player = TrackInfoPlayer(fake, errorNavigation = nav)

        player.seekToNext()
        assertEquals(2, player.currentMediaItemIndex)
        assertEquals(1, fake.prepareCalls)
        assertNull(player.playerError)
        assertEquals(listOf(1), nav.directions)

        val fakePrev = ErrorQueuePlayer(items, startIndex = 1, currentError = sourceError())
        val navPrev = FakeErrorNav()
        val playerPrev = TrackInfoPlayer(fakePrev, errorNavigation = navPrev)

        playerPrev.seekToPrevious()
        assertEquals(0, playerPrev.currentMediaItemIndex)
        assertEquals(1, fakePrev.prepareCalls)
        assertNull(playerPrev.playerError)
        assertEquals(listOf(-1), navPrev.directions)
    }

    @Test
    fun previousAtIndexZeroOnFailedStationUsesFallbackToLastWorkingStation() {
        val items = listOf(station.toMediaItem(playable = true), stationB.toMediaItem(playable = true))
        val fake = ErrorQueuePlayer(items, startIndex = 0, currentError = sourceError())
        val nav = FakeErrorNav(canFallback = true)
        val player = TrackInfoPlayer(fake, errorNavigation = nav)

        assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))
        assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM))

        player.seekToPrevious()
        assertEquals(1, nav.fallbacks)
        assertEquals(listOf(-1), nav.directions)
    }

    @Test
    fun carErrorPresentationMasksErrorWithoutLockingControlsAndAllowsPlayRetry() {
        val items = listOf(station.toMediaItem(playable = true), stationB.toMediaItem(playable = true))
        val fake = ErrorQueuePlayer(items, startIndex = 0, currentError = sourceError())
        val nav = FakeErrorNav(canFallback = true)
        val player = TrackInfoPlayer(fake, errorNavigation = nav)

        // Recovering: masks error as STATE_BUFFERING (no STATE_ERROR lockout on Android Auto).
        player.updateCarErrorPresentation(TrackInfoPlayer.CarErrorPresentation.Recovering)
        assertNull(player.playerError)
        assertEquals(Player.STATE_BUFFERING, player.playbackState)

        // FailedNonBlocking: presents paused state with clear label and keeps Play/Next/Prev unlocked.
        player.updateCarErrorPresentation(TrackInfoPlayer.CarErrorPresentation.FailedNonBlocking("Station unavailable"))
        assertNull(player.playerError)
        assertEquals(Player.STATE_READY, player.playbackState)
        assertFalse(player.playWhenReady)
        assertEquals("Station unavailable", player.mediaMetadata.displayTitle?.toString())
        assertEquals(station.name, player.mediaMetadata.subtitle?.toString())
        assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_NEXT))
        assertTrue(player.isCommandAvailable(Player.COMMAND_SEEK_TO_PREVIOUS))

        // Pressing Play retries cleanly even though the underlying player still had playWhenReady=true.
        player.play()
        assertEquals(1, nav.retries)
        assertEquals(1, fake.prepareCalls)
        assertEquals(1, fake.playCalls)
    }
}
