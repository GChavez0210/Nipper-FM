package app.openradio.playback

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.test.core.app.ApplicationProvider
import app.openradio.domain.CastStreamSupport
import app.openradio.domain.CustomStreamBuilder
import app.openradio.domain.PodcastEpisodePlayback
import app.openradio.domain.Station
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaMetadata as CastMetadata
import com.google.android.gms.cast.MediaQueueItem
import java.util.Locale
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
    fun liveStationGetsVisibleReceiverTitleAndLocation() {
        val media = RadioCastMediaItemConverter().toMediaQueueItem(station.toMediaItem(playable = true)).media!!
        val meta = media.metadata!!

        assertEquals(com.google.android.gms.cast.MediaMetadata.MEDIA_TYPE_MUSIC_TRACK, meta.mediaType)
        assertEquals("Nipper Jazz", meta.getString(com.google.android.gms.cast.MediaMetadata.KEY_TITLE))
        assertEquals("Dublin, Ireland", meta.getString(com.google.android.gms.cast.MediaMetadata.KEY_ARTIST))
        assertEquals("Dublin, Ireland", meta.getString(com.google.android.gms.cast.MediaMetadata.KEY_SUBTITLE))
    }

    @Test
    fun liveTrackUsesSongTitleUpfrontThenArtistThenStationAndPublicCover() {
        val baseItem = station.toMediaItem(playable = true)
        val itemWithTrack = baseItem.buildUpon()
            .setMediaMetadata(
                baseItem.mediaMetadata.buildUpon()
                    .setTitle("So What")
                    .setArtist("Miles Davis")
                    .setArtworkUri(android.net.Uri.parse("https://cdn.example.com/kind-of-blue.jpg"))
                    .build(),
            )
            .build()

        val converter = RadioCastMediaItemConverter()
        val queueItem = converter.toMediaQueueItem(itemWithTrack)
        val meta = queueItem.media!!.metadata!!

        assertEquals(com.google.android.gms.cast.MediaMetadata.MEDIA_TYPE_MUSIC_TRACK, meta.mediaType)
        assertEquals("So What", meta.getString(com.google.android.gms.cast.MediaMetadata.KEY_TITLE))
        assertEquals("Miles Davis", meta.getString(com.google.android.gms.cast.MediaMetadata.KEY_ARTIST))
        assertEquals("Miles Davis", meta.getString(com.google.android.gms.cast.MediaMetadata.KEY_ALBUM_ARTIST))
        assertEquals("Nipper Jazz", meta.getString(com.google.android.gms.cast.MediaMetadata.KEY_ALBUM_TITLE))
        assertEquals("Miles Davis · Nipper Jazz", meta.getString(com.google.android.gms.cast.MediaMetadata.KEY_SUBTITLE))
        assertEquals(listOf("https://cdn.example.com/kind-of-blue.jpg"), artworkUrls(queueItem))

        // Round-trip (both cached and fresh-converter) must keep the clean station identity
        // without leaking the transient song title or cover into toStation().
        val restoredCached = converter.toMediaItem(queueItem)
        assertEquals(station, restoredCached.toStation())
        assertEquals(baseItem.mediaMetadata.artworkUri, restoredCached.mediaMetadata.artworkUri)

        val restoredFresh = RadioCastMediaItemConverter().toMediaItem(queueItem)
        assertEquals(station, restoredFresh.toStation())
        assertEquals("Nipper Jazz", restoredFresh.mediaMetadata.displayTitle?.toString())
        assertEquals(null, restoredFresh.mediaMetadata.title)
        assertEquals(null, restoredFresh.mediaMetadata.artist)
    }

    @Test
    fun titleOnlyProgrammeOnCastShowsProgrammeUpfrontAndStationSecond() {
        val baseItem = station.toMediaItem(playable = true)
        val itemWithShow = baseItem.buildUpon()
            .setMediaMetadata(
                baseItem.mediaMetadata.buildUpon()
                    .setTitle("Late Night Jazz - Live")
                    .build(),
            )
            .setTag(CastTrackMetadata("Late Night Jazz - Live"))
            .build()

        val meta = RadioCastMediaItemConverter().toMediaQueueItem(itemWithShow).media!!.metadata!!

        assertEquals("Late Night Jazz - Live", meta.getString(com.google.android.gms.cast.MediaMetadata.KEY_TITLE))
        assertEquals("Nipper Jazz", meta.getString(com.google.android.gms.cast.MediaMetadata.KEY_ARTIST))
        assertEquals("Nipper Jazz", meta.getString(com.google.android.gms.cast.MediaMetadata.KEY_SUBTITLE))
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

    // ---- Translated labels ---------------------------------------------------------------

    private fun spanishResources(): Resources {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val config = Configuration(context.resources.configuration).apply {
            setLocale(Locale.forLanguageTag("es-US"))
        }
        return context.createConfigurationContext(config).resources
    }

    @Test
    fun translatedEpisodeTitleIsShownButNeverReadBackAsTheStoredTitle() {
        val resources = spanishResources()
        val untitled = episode.copy(title = "Untitled episode")

        for (playable in listOf(true, false)) {
            val item = untitled.toMediaItem(playable = playable, resources = resources)
            assertEquals("Episodio sin título", item.mediaMetadata.title.toString())
            assertEquals("Episodio sin título", item.mediaMetadata.displayTitle.toString())
            assertEquals(untitled, item.toPodcastEpisode())
        }

        val queueItem = RadioCastMediaItemConverter(resources = resources)
            .toMediaQueueItem(untitled.toMediaItem(resources = resources))
        assertEquals("Episodio sin título", queueItem.media!!.metadata!!.getString(CastMetadata.KEY_TITLE))
        // A fresh converter has no cache, so this also covers the title carried in the Cast payload.
        assertEquals(untitled, RadioCastMediaItemConverter().toMediaItem(queueItem).toPodcastEpisode())
    }

    @Test
    fun translatedCustomStreamLabelIsShownButNeverReadBackAsTheStoredCountry() {
        val resources = spanishResources()
        val custom = CustomStreamBuilder.build("Studio Feed", "https://example.com/live.mp3")!!

        val item = custom.toMediaItem(playable = true, resources = resources)
        assertTrue(item.mediaMetadata.subtitle.toString().startsWith("Transmisión personalizada"))
        assertEquals("Custom Stream", item.toStation()!!.country)

        val queueItem = RadioCastMediaItemConverter(resources = resources).toMediaQueueItem(item)
        assertEquals("Transmisión personalizada", queueItem.media!!.metadata!!.getString(CastMetadata.KEY_SUBTITLE))
        assertEquals("Custom Stream", RadioCastMediaItemConverter().toMediaItem(queueItem).toStation()!!.country)
    }

    @Test
    fun translatedPreviewNameIsShownButNeverReadBackAsTheStoredName() {
        val resources = spanishResources()
        val preview = CustomStreamBuilder.buildPreview("  ", "https://example.com/live.mp3")!!
        val shown = "Vista previa de transmisión personalizada"
        assertEquals("Custom Stream Preview", preview.name)

        val browsable = preview.toMediaItem(playable = false, resources = resources)
        assertEquals(shown, browsable.mediaMetadata.title.toString())
        assertEquals(preview, browsable.toStation())

        val item = preview.toMediaItem(playable = true, resources = resources)
        assertEquals(shown, item.mediaMetadata.displayTitle.toString())
        // A set title would be parsed as a song that differs from the stored name.
        assertEquals(null, item.mediaMetadata.title)
        assertEquals(preview, item.toStation())

        val queueItem = RadioCastMediaItemConverter(resources = resources).toMediaQueueItem(item)
        assertEquals(shown, queueItem.media!!.metadata!!.getString(CastMetadata.KEY_TITLE))
        val restored = RadioCastMediaItemConverter().toMediaItem(queueItem)
        assertEquals(null, restored.mediaMetadata.title)
        assertEquals(preview, restored.toStation())

        // The stream announcing the stored name is still not a song.
        val named = item.buildUpon()
            .setMediaMetadata(item.mediaMetadata.buildUpon().setTitle("Custom Stream Preview").build())
            .build()
        val namedQueueItem = RadioCastMediaItemConverter(resources = resources).toMediaQueueItem(named)
        assertEquals(shown, namedQueueItem.media!!.metadata!!.getString(CastMetadata.KEY_TITLE))
    }

    @Test
    fun nameTypedForAPreviewIsNeverTranslated() {
        val resources = spanishResources()
        // The second name is the same as the default for an unnamed preview.
        listOf("Mi radio", "Custom Stream Preview").forEach { typed ->
            val preview = CustomStreamBuilder.buildPreview(typed, "https://example.com/live.mp3")!!
            val item = preview.toMediaItem(playable = true, resources = resources)

            assertEquals(typed, item.mediaMetadata.displayTitle.toString())
            assertEquals(preview, item.toStation())
            val queueItem = RadioCastMediaItemConverter(resources = resources).toMediaQueueItem(item)
            assertEquals(typed, queueItem.media!!.metadata!!.getString(CastMetadata.KEY_TITLE))
            assertEquals(preview, RadioCastMediaItemConverter().toMediaItem(queueItem).toStation())
        }
    }
}
