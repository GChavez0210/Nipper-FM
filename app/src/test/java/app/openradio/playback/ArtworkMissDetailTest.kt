package app.openradio.playback

import app.openradio.data.remote.ArtworkLookup
import app.openradio.domain.ErrorLogEntry
import app.openradio.domain.TrackInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ArtworkMissDetailTest {

    private val track = TrackInfo("Hasta la Raíz", "Natalia Lafourcade")

    @Test
    fun foundProducesNoDetail() {
        assertNull(formatArtworkMissDetail(track, ArtworkLookup.Found("https://a/600x600bb.jpg")))
    }

    @Test
    fun noMatchDetail() {
        assertEquals(
            "no_match" to "itunes_no_match artist=Natalia Lafourcade title=Hasta la Raíz",
            formatArtworkMissDetail(track, ArtworkLookup.NoMatch("empty_results")),
        )
    }

    @Test
    fun failedDetailIncludesReason() {
        assertEquals(
            "error" to "itunes_error HTTP 503 artist=Natalia Lafourcade title=Hasta la Raíz",
            formatArtworkMissDetail(track, ArtworkLookup.Failed(" HTTP 503 ")),
        )
    }

    @Test
    fun longFieldsAreTruncated() {
        val long = TrackInfo("T".repeat(200), "A".repeat(200))
        val (_, noMatch) = formatArtworkMissDetail(long, ArtworkLookup.NoMatch("x"))!!
        assertEquals("itunes_no_match artist=${"A".repeat(60)} title=${"T".repeat(60)}", noMatch)
        val (_, failed) = formatArtworkMissDetail(long, ArtworkLookup.Failed("R".repeat(200)))!!
        assertEquals("itunes_error ${"R".repeat(80)} artist=${"A".repeat(40)} title=${"T".repeat(40)}", failed)
    }

    @Test
    fun artworkMissRoundTripsThroughErrorLogLine() {
        val (_, detail) = formatArtworkMissDetail(track, ArtworkLookup.Failed("timeout\tline\nbreak"))!!
        val entry = ErrorLogEntry(1_700_000_000_000L, "artwork_miss", "Test FM", "st-1", detail)
        val parsed = ErrorLogEntry.parse(entry.toLine())!!
        assertEquals("artwork_miss", parsed.event)
        assertEquals("st-1", parsed.stationId)
        assertEquals(
            "itunes_error timeout line break artist=Natalia Lafourcade title=Hasta la Raíz",
            parsed.detail,
        )
    }
}
