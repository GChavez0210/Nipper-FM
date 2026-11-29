package app.openradio.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import app.openradio.domain.CastStreamSupport
import app.openradio.domain.PodcastEpisodePlayback
import app.openradio.domain.Station
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaQueueItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RadioCastMediaItemConverterTest {

    private val station = Station(
        id = "uuid-1",
        name = "Nipper Jazz",
        streamUrl = "https://stream.example.com/jazz.aac",
        faviconUrl = "https://cdn.example.com/jazz.png",
        country = "Ireland",
        countryCode = "IE",
        state = "Dublin",
        tags = listOf("jazz", "smooth"),
        codec = "AAC",
        bitrate = 128,
        latitude = 53.35,
        longitude = -6.26,
        customLogoUrl = "file:///data/user/0/app.nipperfm/files/station_logos/jazz.png",
    )

    private val episode = PodcastEpisodePlayback(
        feedUrl = "https://feeds.example.com/show.xml",
        episodeId = "ep-42",
        title = "Episode 42",
        showTitle = "The Show",
        author = "Host",
        audioUrl = "https://media.example.com/ep42.mp3",
        artworkUrl = "https://cdn.example.com/show.jpg",
        durationMs = 3_600_000L,
    )

    private fun artworkUrls(queueItem: MediaQueueItem): List<String> =
        queueItem.media?.metadata?.images.orEmpty().map { it.url.toString() }

    // ---- Artwork stripping ---------------------------------------------------------------

    @Test
    fun stationArtworkSkipsFileCustomLogoAndContentUriButKeepsPublicFavicon() {
        val item = station.toMediaItem(playable = true)
        // Sanity: the local item exposes a content:// artwork URI for phone-side clients.
        assertTrue(item.mediaMetadata.artworkUri.toString().startsWith("content://"))

        val urls = artworkUrls(RadioCastMediaItemConverter().toMediaQueueItem(item))

        assertEquals(listOf("https://cdn.example.com/jazz.png"), urls)
    }

    @Test
    fun stationWithOnlyLocalArtworkSendsNoCastImage() {
        val item = station.copy(faviconUrl = null).toMediaItem(playable = true)

        val urls = artworkUrls(RadioCastMediaItemConverter().toMediaQueueItem(item))

        assertTrue("Expected no artwork, got $urls", urls.isEmpty())
    }

    @Test
    fun contentAndFileArtworkOnGenericItemsAreStripped() {
        listOf("content://app.nipperfm.artwork/default", "file:///sdcard/art.png").forEach { local ->
            val item = MediaItem.Builder()
                .setMediaId("generic")
                .setUri("https://stream.example.com/x.mp3")
                .setMediaMetadata(MediaMetadata.Builder().setArtworkUri(android.net.Uri.parse(local)).build())
                .build()

            val urls = artworkUrls(RadioCastMediaItemConverter().toMediaQueueItem(item))

            assertTrue("$local leaked into Cast images: $urls", urls.isEmpty())
        }
    }

    @Test
    fun publicHttpsArtworkIsRetainedForPodcasts() {
        val urls = artworkUrls(RadioCastMediaItemConverter().toMediaQueueItem(episode.toMediaItem()))

        assertEquals(listOf("https://cdn.example.com/show.jpg"), urls)
    }

    // ---- MIME + stream type --------------------------------------------------------------

    @Test
    fun infersMimeTypesAndStreamTypes() {
        val converter = RadioCastMediaItemConverter()

        val aac = converter.toMediaQueueItem(station.toMediaItem(playable = true)).media!!
        assertEquals(CastStreamSupport.MIME_AAC, aac.contentType)
        assertEquals(MediaInfo.STREAM_TYPE_LIVE, aac.streamType)

        val hls = converter.toMediaQueueItem(
            station.copy(id = "uuid-2", streamUrl = "https://stream.example.com/live.m3u8", isHls = true, codec = null)
                .toMediaItem(playable = true),
        ).media!!
        assertEquals(CastStreamSupport.MIME_HLS, hls.contentType)

        val unknown = converter.toMediaQueueItem(
            station.copy(id = "uuid-3", streamUrl = "https://stream.example.com/live", codec = null)
                .toMediaItem(playable = true),
        ).media!!
        assertEquals(CastStreamSupport.MIME_MP3, unknown.contentType)

        val podcast = converter.toMediaQueueItem(episode.toMediaItem()).media!!
        assertEquals(CastStreamSupport.MIME_MP3, podcast.contentType)
        assertEquals(MediaInfo.STREAM_TYPE_BUFFERED, podcast.streamType)
        assertEquals(episode.durationMs, podcast.streamDuration)
    }

    @Test
    fun liveStationGetsVisibleReceiverTitle() {
        val media = RadioCastMediaItemConverter().toMediaQueueItem(station.toMediaItem(playable = true)).media!!

        assertEquals(
            "Nipper Jazz",
            media.metadata?.getString(com.google.android.gms.cast.MediaMetadata.KEY_TITLE),
        )
    }

    // ---- nipperMeta round-trip via Cast customData ---------------------------------------

    @Test
    fun nipperMetaIsWrittenToCustomData() {
        val media = RadioCastMediaItemConverter().toMediaQueueItem(station.toMediaItem(playable = true)).media!!

        val meta = media.customData?.optJSONObject("nipperMeta")
        assertNotNull(meta)
        assertEquals(MediaMetadata.MEDIA_TYPE_RADIO_STATION, meta!!.getInt("mediaType"))
        assertEquals("Nipper Jazz", meta.getString("station"))
        assertTrue(meta.getJSONObject("extras").has("x_codec"))
    }

    @Test
    fun stationRoundTripsThroughCustomDataWithoutLocalCache() {
        val queueItem = RadioCastMediaItemConverter().toMediaQueueItem(station.toMediaItem(playable = true))

        // A fresh converter has no in-memory cache, so it must rebuild everything from customData,
        // exactly as after process death or when another sender started the session.
        val restored = RadioCastMediaItemConverter().toMediaItem(queueItem)

        assertEquals(MediaIds.station(station.id), restored.mediaId)
        assertEquals(MediaMetadata.MEDIA_TYPE_RADIO_STATION, restored.mediaMetadata.mediaType)
        assertEquals(station, restored.toStation())
    }

    @Test
    fun podcastRoundTripsThroughCustomDataWithoutLocalCache() {
        val queueItem = RadioCastMediaItemConverter().toMediaQueueItem(episode.toMediaItem())

        val restored = RadioCastMediaItemConverter().toMediaItem(queueItem)

        assertTrue(MediaIds.isPodcast(restored.mediaId))
        assertEquals(episode, restored.toPodcastEpisode())
    }

    @Test
    fun cachedRoundTripReturnsOriginalLocalItem() {
        val converter = RadioCastMediaItemConverter()
        val original = station.toMediaItem(playable = true)

        val restored = converter.toMediaItem(converter.toMediaQueueItem(original))

        assertEquals(original.mediaMetadata.artworkUri, restored.mediaMetadata.artworkUri)
        assertEquals(station, restored.toStation())
        assertFalse(restored.mediaMetadata.extras == null)
    }
}
