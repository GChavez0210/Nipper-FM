package app.openradio.playback

import androidx.core.net.toUri
import androidx.media3.common.MediaMetadata
import app.openradio.domain.Station
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlaybackConnectionArtworkTest {

    private val station = Station(
        id = "st-1",
        name = "Test FM",
        streamUrl = "https://example.org/stream.mp3",
        faviconUrl = "https://example.org/logo.png",
    )

    @Test
    fun prefersEmbeddedBytesOverUrlWhenTrackPresent() {
        val bytes = byteArrayOf(1, 2, 3)
        val meta = MediaMetadata.Builder()
            .setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
            .setArtworkUri("https://cdn.example.org/cover.jpg".toUri())
            .build()

        val (outBytes, outUrl) = resolveTrackArtwork(meta, station, null, hasTrack = true)
        assertArrayEquals(bytes, outBytes)
        assertNull(outUrl)
    }

    @Test
    fun ignoresEmptyByteArrayAndFallsBackToUrl() {
        val meta = MediaMetadata.Builder()
            .setArtworkData(ByteArray(0), MediaMetadata.PICTURE_TYPE_FRONT_COVER)
            .setArtworkUri("https://cdn.example.org/cover.jpg".toUri())
            .build()

        val (outBytes, outUrl) = resolveTrackArtwork(meta, station, null, hasTrack = true)
        assertNull(outBytes)
        assertEquals("https://cdn.example.org/cover.jpg", outUrl)
    }

    @Test
    fun filtersStationLogoAndItemArtworkUri() {
        val logoMeta = MediaMetadata.Builder()
            .setArtworkUri(station.effectiveLogoUrl!!.toUri())
            .build()
        assertEquals(null to null, resolveTrackArtwork(logoMeta, station, null, hasTrack = true))

        val itemUri = "https://cdn.example.org/item-logo.png"
        val itemMeta = MediaMetadata.Builder().setArtworkUri(itemUri.toUri()).build()
        assertEquals(null to null, resolveTrackArtwork(itemMeta, station, itemUri, hasTrack = true))
    }

    @Test
    fun returnsNullWhenNoTrackOrNoStation() {
        val meta = MediaMetadata.Builder()
            .setArtworkData(byteArrayOf(9, 8), MediaMetadata.PICTURE_TYPE_FRONT_COVER)
            .setArtworkUri("https://cdn.example.org/cover.jpg".toUri())
            .build()
        assertEquals(null to null, resolveTrackArtwork(meta, station, null, hasTrack = false))
        assertEquals(null to null, resolveTrackArtwork(meta, null, null, hasTrack = true))
    }

    @Test
    fun embeddedArtworkEqualityUsesKeyAndContent() {
        val a = EmbeddedArtwork(byteArrayOf(1, 2, 3), "id:3")
        val b = EmbeddedArtwork(byteArrayOf(1, 2, 3), "id:3")
        val c = EmbeddedArtwork(byteArrayOf(1, 2, 4), "id:3")
        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertNotEquals(a, c)
    }
}
