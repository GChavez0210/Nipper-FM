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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        assertEquals(item.mediaMetadata.artworkUri, meta.artworkUri)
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
}
