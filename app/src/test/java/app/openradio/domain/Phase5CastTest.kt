package app.openradio.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase5CastTest {

    // ---- OutputCapabilities ----------------------------------------------------------------

    @Test
    fun localOutputEnablesPhoneOnlyFeatures() {
        val caps = OutputCapabilities(
            isCastingRemote = false,
            isPodcast = false,
            seekableLive = true,
            timeShiftActive = false,
        )
        assertTrue(caps.canUseEqualizer)
        assertTrue(caps.canUseSpectrum)
        assertTrue(caps.canUseVolumeTrim)
        assertTrue(caps.canTimeShiftLive)
        assertTrue(caps.supportsSleepFadeOut)
    }

    @Test
    fun remoteCastGatesPhoneOnlyFeatures() {
        val caps = OutputCapabilities(
            isCastingRemote = true,
            isPodcast = false,
            seekableLive = true,
            timeShiftActive = true,
        )
        assertFalse(caps.canUseEqualizer)
        assertFalse(caps.canUseSpectrum)
        assertFalse(caps.canUseVolumeTrim)
        assertFalse(caps.canTimeShiftLive)
        assertFalse(caps.supportsSleepFadeOut)
    }

    @Test
    fun podcastDisablesLiveTimeShiftRegardlessOfOutput() {
        val localPodcast = OutputCapabilities(
            isCastingRemote = false,
            isPodcast = true,
            seekableLive = true,
            timeShiftActive = true,
        )
        assertFalse(localPodcast.canTimeShiftLive)
        assertTrue(localPodcast.canUseEqualizer)
    }

    @Test
    fun liveTimeShiftRequiresSeekableOrBuffer() {
        val neither = OutputCapabilities(
            isCastingRemote = false,
            isPodcast = false,
            seekableLive = false,
            timeShiftActive = false,
        )
        assertFalse(neither.canTimeShiftLive)

        val withBuffer = neither.copy(timeShiftActive = true)
        assertTrue(withBuffer.canTimeShiftLive)
    }

    // ---- CastStreamSupport -----------------------------------------------------------------

    @Test
    fun detectsPublicHttpUrls() {
        assertTrue(CastStreamSupport.isPublicHttpUrl("http://stream.example.com/live"))
        assertTrue(CastStreamSupport.isPublicHttpUrl("https://stream.example.com/live.m3u8"))
        assertFalse(CastStreamSupport.isPublicHttpUrl("content://app.openradio/art/1"))
        assertFalse(CastStreamSupport.isPublicHttpUrl("file:///data/local/art.png"))
        assertFalse(CastStreamSupport.isPublicHttpUrl(""))
        assertFalse(CastStreamSupport.isPublicHttpUrl(null))
    }

    @Test
    fun detectsPlainHttp() {
        assertTrue(CastStreamSupport.isPlainHttp("http://stream.example.com/live"))
        assertFalse(CastStreamSupport.isPlainHttp("https://stream.example.com/live"))
        assertFalse(CastStreamSupport.isPlainHttp(null))
    }

    @Test
    fun detectsHlsStreams() {
        assertTrue(CastStreamSupport.isHlsStream("https://stream.example.com/live.m3u8"))
        assertTrue(CastStreamSupport.isHlsStream("https://stream.example.com/playlist.m3u8?token=xyz"))
        assertTrue(CastStreamSupport.isHlsStream("https://stream.example.com/live", isHlsFlag = true))
        assertTrue(CastStreamSupport.isHlsStream("https://stream.example.com/live", mimeType = "application/x-mpegURL"))
        assertTrue(CastStreamSupport.isHlsStream("https://stream.example.com/live", mimeType = "application/vnd.apple.mpegurl"))
        assertFalse(CastStreamSupport.isHlsStream("https://stream.example.com/stream.mp3"))
    }

    @Test
    fun infersCorrectMimeTypes() {
        assertEquals(
            CastStreamSupport.MIME_HLS,
            CastStreamSupport.inferMimeType("https://example.com/stream.m3u8"),
        )
        assertEquals(
            CastStreamSupport.MIME_MP3,
            CastStreamSupport.inferMimeType("https://example.com/stream.mp3"),
        )
        assertEquals(
            CastStreamSupport.MIME_AAC,
            CastStreamSupport.inferMimeType("https://example.com/stream.aac"),
        )
        assertEquals(
            CastStreamSupport.MIME_MP4_AUDIO,
            CastStreamSupport.inferMimeType("https://example.com/stream.m4a"),
        )
        assertEquals(
            CastStreamSupport.MIME_FLAC,
            CastStreamSupport.inferMimeType("https://example.com/stream.flac"),
        )
        assertEquals(
            CastStreamSupport.MIME_OGG,
            CastStreamSupport.inferMimeType("https://example.com/stream.opus"),
        )
        // Directory codec override
        assertEquals(
            CastStreamSupport.MIME_AAC,
            CastStreamSupport.inferMimeType("https://example.com/live", codec = "AAC+"),
        )
        // Explicit mime override
        assertEquals(
            "audio/custom",
            CastStreamSupport.inferMimeType("https://example.com/stream.mp3", explicitMime = "audio/custom"),
        )
    }

    @Test
    fun slicesQueueForCastPayloadBounds() {
        val emptyResult = CastStreamSupport.sliceQueueForCast(emptyList<String>(), 0)
        assertTrue(emptyResult.first.isEmpty())
        assertEquals(0, emptyResult.second)

        val small = listOf("a", "b", "c")
        val smallResult = CastStreamSupport.sliceQueueForCast(small, 1)
        assertEquals(small, smallResult.first)
        assertEquals(1, smallResult.second)

        val large = (0..24).map { "item-$it" }
        val (sliced, newIndex) = CastStreamSupport.sliceQueueForCast(large, 12, maxItems = 10)
        assertEquals(10, sliced.size)
        assertEquals("item-12", sliced[newIndex])
        assertTrue(sliced.contains("item-12"))
    }

    // ---- CastFailureClassifier -------------------------------------------------------------

    @Test
    fun classifiesPlainHttpFailures() {
        val detail = CastFailureClassifier.describe(
            deviceName = "Living Room TV",
            streamUrl = "http://stream.example.com/stream.mp3",
            isHls = false,
            codec = "MP3",
            isPodcast = false,
            detailedErrorCode = 102,
            reason = "MEDIA_ERROR",
            restoredToPhone = false,
        )
        assertNotNull(detail)
        assertEquals("Cast blocked this plain HTTP stream", detail.title)
        assertTrue(detail.message.contains("Living Room TV"))
        assertTrue(detail.message.contains("http://"))
        assertTrue(detail.canPlayOnPhone)
        assertTrue(detail.canTryAlternateFeed)
    }

    @Test
    fun classifiesHlsCorsFailures() {
        val detail = CastFailureClassifier.describe(
            deviceName = "Bedroom Speaker",
            streamUrl = "https://stream.example.com/live.m3u8",
            isHls = true,
            codec = "AAC",
            isPodcast = false,
            detailedErrorCode = 301,
            reason = "HLS_MANIFEST_LOAD",
            restoredToPhone = true,
        )
        assertNotNull(detail)
        assertEquals("Cast couldn't load this HLS stream", detail.title)
        assertTrue(detail.message.contains("Bedroom Speaker"))
        assertTrue(detail.message.contains("HLS") || detail.message.contains("CORS"))
        assertFalse(detail.canPlayOnPhone) // already restored to phone
        assertTrue(detail.canTryAlternateFeed)
    }

    @Test
    fun classifiesPodcastError() {
        val detail = CastFailureClassifier.describe(
            deviceName = "Office Speaker",
            streamUrl = "https://podcasts.example.com/ep1.mp3",
            isHls = false,
            codec = "MP3",
            isPodcast = true,
            detailedErrorCode = 102,
            reason = "MEDIA_ERROR",
            restoredToPhone = true,
        )
        assertNotNull(detail)
        assertEquals("Cast device couldn't reach stream", detail.title)
        assertTrue(detail.message.contains("episode"))
        assertTrue(detail.message.contains("Office Speaker"))
        assertFalse(detail.canPlayOnPhone)
        assertFalse(detail.canTryAlternateFeed)
    }
}
