package app.openradio.playback

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadata as PlatformMediaMetadata
import android.media.session.MediaSessionManager
import android.os.Bundle
import android.os.PowerManager
import androidx.core.content.getSystemService
import androidx.core.graphics.createBitmap
import androidx.lifecycle.viewModelScope
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaBrowser
import androidx.media3.session.MediaConstants
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import app.openradio.RadioApp
import app.openradio.data.CarBrowseCache
import app.openradio.data.StationRepository
import app.openradio.data.local.AppDatabase
import app.openradio.data.remote.NowPlayingClient
import app.openradio.data.remote.StationDirectory
import app.openradio.data.remote.TrackArtworkClient
import app.openradio.domain.BackupPayload
import app.openradio.domain.BackupStationRecord
import app.openradio.domain.Country
import app.openradio.domain.FavoriteSort
import app.openradio.domain.PodcastEpisodePlayback
import app.openradio.domain.Station
import app.openradio.domain.WheelStart
import app.openradio.ui.AppViewModel
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.time.DayOfWeek
import org.junit.Assume.assumeTrue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import app.openradio.R as AppR

@OptIn(UnstableApi::class)
class RadioSessionTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as RadioApp
    private val token = SessionToken(app, ComponentName(app, RadioService::class.java))

    @Test
    fun browseRootExposesHomeLibraryPodcastsAndExploreWithTabIcons() = withBrowser { browser ->
        val rootResult = browser.getLibraryRoot(null).await()
        assertEquals(MediaIds.ROOT, rootResult.value?.mediaId)
        assertTrue(rootResult.params?.extras?.getBoolean(CarMediaExtras.CONTENT_STYLE_SUPPORTED) == true)
        assertTrue(rootResult.params?.extras?.getBoolean(CarMediaExtras.SEARCH_SUPPORTED) == true)
        val children = browser.getChildren(MediaIds.ROOT, 0, 20, null).await().value.orEmpty()
        assertEquals(listOf(MediaIds.PRESETS, MediaIds.PLAYLISTS, MediaIds.PODCASTS, MediaIds.BROWSE), children.map { it.mediaId })
        assertTrue(children.all { it.mediaMetadata.artworkUri?.toString()?.contains(".artwork/icon/") == true })
        assertFalse(browser.playWhenReady)
    }

    @Test
    fun podcastBrowseMetadataUsesMedia3ProgressContract() {
        val episode = PodcastEpisodePlayback("https://example.org/feed", "ep", "Episode", "Show", null,
            "https://example.org/episode.mp3", null, 100_000L)
        val extras = requireNotNull(episode.toMediaItem(playable = false, progressFraction = 0.25f).mediaMetadata.extras)
        assertEquals(androidx.media3.session.MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED,
            extras.getInt(androidx.media3.session.MediaConstants.EXTRAS_KEY_COMPLETION_STATUS))
        assertEquals(0.25, extras.getDouble(androidx.media3.session.MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE), 0.0)
    }

    @Test
    fun restoringBackupUpdatesTheLogoOfThePlayingStation() = withBrowser { browser ->
        withServer { server ->
            val station = station(server)
            val audio = wav(seconds = 20)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = audioResponse(audio)
            }
            val prefs = app.container.preferences.appearance.first()
            val vm = AppViewModel(app.container, prefs)
            try {
                browser.setMediaItem(station.toMediaItem(playable = true))
                browser.prepare()
                browser.play()
                awaitPlaying(browser)
                withTimeout(5_000) {
                    vm.playback.state.first { it.station?.id == station.id }
                }

                val logo = "http://127.0.0.1:${server.port}/restored-logo.png"
                vm.applyBackup(
                    BackupPayload(
                        themeMode = prefs.themeMode.name,
                        darkStyle = prefs.darkStyle.name,
                        accent = prefs.accent.name,
                        stations = listOf(
                            BackupStationRecord(station.id, station.name, station.streamUrl, customLogoUrl = logo),
                        ),
                    ),
                    replace = false,
                )

                withTimeout(5_000) {
                    vm.playback.state.first { it.station?.customLogoUrl == logo }
                }
                assertEquals(logo, browser.currentMediaItem?.mediaMetadata?.artworkUri?.toString())
                assertTrue(browser.playWhenReady)
            } finally {
                vm.viewModelScope.cancel()
            }
        }
    }

    /**
     * Radio started by an external controller (widget, tile, Android Auto) with no AppViewModel
     * alive must stop an active sleep sound, not leave it paused with a stale notification.
     */
    @Test
    fun externallyStartedRadioStopsActiveSleepSound() = withBrowser { browser ->
        withServer { server ->
            val station = station(server)
            val audio = wav(seconds = 20)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = audioResponse(audio)
            }
            val sleep = app.container.sleepSounds
            try {
                sleep.play("rain", "Rain", AppR.raw.sleep_rain)
                withTimeout(10_000) { sleep.state.first { it.soundId == "rain" && it.isPlaying } }

                browser.setMediaItem(station.toMediaItem(playable = true))
                browser.prepare()
                browser.play()
                awaitPlaying(browser)

                withTimeout(10_000) { sleep.state.first { it.soundId == null && !it.isPlaying } }
                assertTrue(browser.isPlaying)
            } finally {
                sleep.stop()
            }
        }
    }

    @Test
    fun recentRootExposesStationAndPlayResumesIt() = withBrowser { browser ->
        withServer { server ->
            val station = station(server)
            val audio = wav()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = audioResponse(audio)
            }
            app.container.stations.recordPlayed(station)
            val root = browser.getLibraryRoot(LibraryParams.Builder().setRecent(true).build()).await().value
            assertEquals(MediaIds.RECENT_ROOT, root?.mediaId)
            val recent = browser.getChildren(MediaIds.RECENT_ROOT, 0, 1, null).await().value.orEmpty()
            assertEquals(listOf(MediaIds.station(station.id)), recent.map { it.mediaId })
            assertFalse(browser.playWhenReady)
            browser.play()
            awaitPlaying(browser)
            assertEquals(MediaIds.station(station.id), browser.currentMediaItem?.mediaId)
        }
    }

    @Test
    fun icyTitleSplitsIntoArtistSongAndStreamCover() = withBrowser { browser ->
        withServer { server ->
            val station = station(server)
            val cover = "http://127.0.0.1:${server.port}/cover.jpg"
            val stream = icyStream(wav(), "StreamTitle='Test Artist - Test Song';StreamUrl='$cover';")
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) =
                    MockResponse().setHeader("Content-Type", "audio/wav").setHeader("icy-metaint", ICY_METAINT)
                        .setBody(Buffer().write(stream))
            }
            browser.setMediaItem(station.toMediaItem(playable = true))
            browser.prepare()
            browser.play()
            awaitPlaying(browser)
            withTimeout(15_000) {
                while (browser.mediaMetadata.artworkUri?.toString() != cover) delay(25)
            }
            assertEquals("Test Song", browser.mediaMetadata.title?.toString())
            assertEquals("Test Artist", browser.mediaMetadata.artist?.toString())
            // The queued station keeps its own identity and Nipper fallback logo.
            assertEquals("Test station", browser.currentMediaItem?.mediaMetadata?.station?.toString())
            assertEquals(ArtworkContentProvider.defaultLogoUri(), browser.currentMediaItem?.mediaMetadata?.artworkUri)
        }
    }

    @Test
    fun icySongChangeClearsOldArtistCoverAndHandlesBlankAndStationName() = withBrowser { browser ->
        withServer { server ->
            val logo = "http://127.0.0.1:${server.port}/logo.png"
            val cover1 = "http://127.0.0.1:${server.port}/cover1.jpg"
            val station = station(server).copy(faviconUrl = logo)
            // Each 16_000-byte ICY block is 1 second of 8 kHz 16-bit mono WAV.
            val stream = icyStreamBlocks(
                wav(seconds = 10),
                mapOf(
                    0 to "StreamTitle='Fabrizio De André – La città vecchia';StreamUrl='$cover1';",
                    1 to "StreamTitle='Fabrizio De André – La città vecchia';StreamUrl='$cover1';",
                    2 to "StreamTitle='Morning Show';",
                    4 to "StreamTitle='';",
                    6 to "StreamTitle='Test station';",
                ),
            )
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) =
                    MockResponse().setHeader("Content-Type", "audio/wav").setHeader("icy-metaint", ICY_METAINT)
                        .setBody(Buffer().write(stream))
            }
            browser.setMediaItem(station.toMediaItem(playable = true))
            browser.prepare()
            browser.play()
            awaitPlaying(browser)

            withTimeout(15_000) {
                while (browser.mediaMetadata.title?.toString() != "La città vecchia") delay(20)
            }
            assertEquals("Fabrizio De André", browser.mediaMetadata.artist?.toString())
            assertEquals(cover1, browser.mediaMetadata.artworkUri?.toString())

            // Song changes to a title-only show: old artist and cover must vanish immediately.
            withTimeout(15_000) {
                while (browser.mediaMetadata.title?.toString() != "Morning Show") delay(20)
            }
            assertNull(browser.mediaMetadata.artist)
            assertEquals(logo, browser.mediaMetadata.artworkUri?.toString())

            // Blank StreamTitle clears title and artist rather than leaving an empty string.
            withTimeout(15_000) {
                while (browser.mediaMetadata.title != null) delay(20)
            }
            assertNull(browser.mediaMetadata.artist)
            assertEquals(logo, browser.mediaMetadata.artworkUri?.toString())

            // Station logo was never overwritten by cover art in MediaItem or Room.
            assertEquals(logo, browser.currentMediaItem?.mediaMetadata?.artworkUri?.toString())
            assertEquals(logo, app.container.stations.localStation(station.id)?.faviconUrl)

            // Recently On Air recorded the two distinct tracks without duplicates.
            delay(200)
            val entries = app.container.stations.onAirHistory.first().filter { it.stationId == station.id }
            assertEquals(
                listOf("Morning Show", "Fabrizio De André - La città vecchia"),
                entries.map { it.trackTitle },
            )
        }
    }

    @Test
    fun hlsId3Tit2AndTpe1SplitAndClearStaleArtistOnTitleOnlyTrack() = withBrowser { browser ->
        withServer { server ->
            val logo = "http://127.0.0.1:${server.port}/logo.png"
            val playlist = buildString {
                appendLine("#EXTM3U")
                appendLine("#EXT-X-VERSION:3")
                appendLine("#EXT-X-TARGETDURATION:1")
                appendLine("#EXT-X-MEDIA-SEQUENCE:0")
                repeat(8) { index ->
                    appendLine("#EXTINF:1.0,")
                    appendLine("segment-$index.aac")
                }
                appendLine("#EXT-X-ENDLIST")
            }
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    if (path == "/id3.m3u8") {
                        return MockResponse().setHeader("Content-Type", "application/vnd.apple.mpegurl").setBody(playlist)
                    }
                    val idx = Regex("segment-(\\d+)\\.aac").find(path)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    val tag = when {
                        idx < 2 -> id3Tag(pts90k = idx * 90_000L, title = "Volare", artist = "Domenico Modugno")
                        else -> id3Tag(pts90k = idx * 90_000L, title = "News Bulletin", artist = null)
                    }
                    val seg = Buffer().write(tag)
                    repeat(43) { seg.write(ADTS_SILENT_FRAME) }
                    return MockResponse().setHeader("Content-Type", "audio/aac").setBody(seg)
                }
            }
            val station = station(server).copy(
                streamUrl = "http://127.0.0.1:${server.port}/id3.m3u8",
                faviconUrl = logo,
                isHls = true,
            )
            browser.setMediaItem(station.toMediaItem(playable = true))
            browser.prepare()
            browser.play()
            awaitPlaying(browser)

            withTimeout(15_000) {
                while (browser.mediaMetadata.title?.toString() != "Volare") delay(25)
            }
            assertEquals("Domenico Modugno", browser.mediaMetadata.artist?.toString())

            // Next segment has TIT2 only (no TPE1): old artist must NOT stick around.
            withTimeout(15_000) {
                while (browser.mediaMetadata.title?.toString() != "News Bulletin") delay(25)
            }
            assertNull(browser.mediaMetadata.artist)
        }
    }

    @Test
    fun platformMediaMetadataShowsSongTitleUpfrontThenArtistThenStationForAndroidAuto() = withBrowser { browser ->
        withServer { server ->
            val station = station(server)
            val stream = icyStreamBlocks(
                wav(seconds = 10),
                mapOf(
                    0 to "StreamTitle='Fabrizio De André - La città vecchia';",
                    1 to "StreamTitle='Fabrizio De André - La città vecchia';",
                    2 to "StreamTitle='Morning Show';",
                    4 to "StreamTitle='';",
                ),
            )
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) =
                    MockResponse()
                        .setHeader("Content-Type", "audio/wav")
                        .setHeader("icy-metaint", ICY_METAINT)
                        .setBody(Buffer().write(stream))
            }
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            val manager = checkNotNull(app.getSystemService<MediaSessionManager>())
            fun platformMetadata(): PlatformMediaMetadata? {
                automation.adoptShellPermissionIdentity("android.permission.MEDIA_CONTENT_CONTROL")
                return try {
                    manager.getActiveSessions(null)
                        .firstOrNull { it.packageName == app.packageName }
                        ?.metadata
                } finally {
                    automation.dropShellPermissionIdentity()
                }
            }

            browser.setMediaItem(station.toMediaItem(playable = true))
            browser.prepare()
            browser.play()
            awaitPlaying(browser)

            // Song with artist: Song Title upfront, then Artist, then Station.
            withTimeout(15_000) {
                while (platformMetadata()?.getString(PlatformMediaMetadata.METADATA_KEY_DISPLAY_TITLE) != "La città vecchia") {
                    delay(25)
                }
            }
            val songMeta = checkNotNull(platformMetadata())
            assertEquals("La città vecchia", songMeta.getString(PlatformMediaMetadata.METADATA_KEY_TITLE))
            assertEquals("La città vecchia", songMeta.getString(PlatformMediaMetadata.METADATA_KEY_DISPLAY_TITLE))
            assertEquals("Fabrizio De André", songMeta.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))
            assertEquals(
                "Fabrizio De André · Test station",
                songMeta.getString(PlatformMediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE),
            )
            assertEquals("Test station", songMeta.getString(PlatformMediaMetadata.METADATA_KEY_ALBUM))
            assertEquals("Test station", songMeta.getString(PlatformMediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION))

            // Title-only programme: Programme upfront, Station second, no stale artist.
            withTimeout(15_000) {
                while (platformMetadata()?.getString(PlatformMediaMetadata.METADATA_KEY_DISPLAY_TITLE) != "Morning Show") {
                    delay(25)
                }
            }
            val showMeta = checkNotNull(platformMetadata())
            assertEquals("Morning Show", showMeta.getString(PlatformMediaMetadata.METADATA_KEY_TITLE))
            assertNull(showMeta.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))
            assertEquals("Test station", showMeta.getString(PlatformMediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE))
            assertEquals("Test station", showMeta.getString(PlatformMediaMetadata.METADATA_KEY_ALBUM))

            // Blank ICY clear: reverts cleanly to station name with null title/artist.
            withTimeout(15_000) {
                while (platformMetadata()?.getString(PlatformMediaMetadata.METADATA_KEY_DISPLAY_TITLE) != "Test station") {
                    delay(25)
                }
            }
            val clearedMeta = checkNotNull(platformMetadata())
            assertNull(clearedMeta.getString(PlatformMediaMetadata.METADATA_KEY_TITLE))
            assertNull(clearedMeta.getString(PlatformMediaMetadata.METADATA_KEY_ARTIST))
        }
    }

    @Test
    fun hlsId3TxxxAndPrivFramesUpdateTrackClearOnAdAndLogTimedMetadata() = withBrowser { browser ->
        withServer { server ->
            val logo = "http://127.0.0.1:${server.port}/logo.png"
            val cover = "http://127.0.0.1:${server.port}/deejay-cover.jpg"
            val playlist = buildString {
                appendLine("#EXTM3U")
                appendLine("#EXT-X-VERSION:3")
                appendLine("#EXT-X-TARGETDURATION:1")
                appendLine("#EXT-X-MEDIA-SEQUENCE:0")
                repeat(8) { index ->
                    appendLine("#EXTINF:1.0,")
                    appendLine("seg-$index.aac")
                }
                appendLine("#EXT-X-ENDLIST")
            }
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    if (path == "/txxx.m3u8") {
                        return MockResponse()
                            .setHeader("Content-Type", "application/vnd.apple.mpegurl")
                            .setBody(playlist)
                    }
                    val idx = Regex("seg-(\\d+)\\.aac").find(path)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    val tag = when {
                        idx < 2 -> id3TagWithCustomFrames(
                            pts90k = idx * 90_000L,
                            txxx = listOf(
                                "cue_type" to "track",
                                "cue_title" to "Sex on fire",
                                "track_artist_name" to "KINGS OF LEON",
                                "track_artwork_url" to cover,
                            ),
                        )
                        idx < 4 -> id3TagWithCustomFrames(
                            pts90k = idx * 90_000L,
                            txxx = listOf(
                                "cue_type" to "ad",
                                "cue_title" to "Commercial Break",
                            ),
                        )
                        else -> id3TagWithCustomFrames(
                            pts90k = idx * 90_000L,
                            priv = listOf(
                                "com.example.meta" to """{"type":"speech","program_name":"Deejay Chiama Italia"}""".toByteArray(),
                            ),
                        )
                    }
                    val seg = Buffer().write(tag)
                    repeat(43) { seg.write(ADTS_SILENT_FRAME) }
                    return MockResponse().setHeader("Content-Type", "audio/aac").setBody(seg)
                }
            }
            val station = station(server).copy(
                streamUrl = "http://127.0.0.1:${server.port}/txxx.m3u8",
                faviconUrl = logo,
                isHls = true,
            )
            browser.setMediaItem(station.toMediaItem(playable = true))
            browser.prepare()
            browser.play()
            awaitPlaying(browser)

            // TXXX track frame sets song, artist, and cover URL.
            withTimeout(15_000) {
                while (browser.mediaMetadata.title?.toString() != "Sex on fire") delay(25)
            }
            assertEquals("KINGS OF LEON", browser.mediaMetadata.artist?.toString())
            assertEquals(cover, browser.mediaMetadata.artworkUri?.toString())

            // TXXX ad cue clears the stale song and cover art.
            withTimeout(15_000) {
                while (browser.mediaMetadata.title != null) delay(25)
            }
            assertNull(browser.mediaMetadata.artist)
            assertEquals(logo, browser.mediaMetadata.artworkUri?.toString())

            // PRIV speech JSON sets the programme name with no artist.
            withTimeout(15_000) {
                while (browser.mediaMetadata.title?.toString() != "Deejay Chiama Italia") delay(25)
            }
            assertNull(browser.mediaMetadata.artist)

            // Timed metadata diagnostic entries were logged (without Apple PTS spam).
            delay(200)
            val logged = app.container.errorLog.entries()
                .filter { it.stationId == station.id && it.event == "Timed metadata" }
            assertTrue("Expected timed metadata entries, got $logged", logged.isNotEmpty())
            assertTrue(logged.any { it.detail.orEmpty().contains("TXXX[cue_title]=Sex on fire") })
            assertTrue(logged.none { it.detail.orEmpty().contains("transportStreamTimestamp") })
        }
    }

    @Test
    fun hlsExtInfAttributesUpdateTrackAndEmptySegmentClearsStaleSong() = withBrowser { browser ->
        withServer { server ->
            val logo = "http://127.0.0.1:${server.port}/logo.png"
            val playlistCalls = java.util.concurrent.atomic.AtomicInteger(0)
            val switchToTalk = AtomicBoolean(false)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    if (path == "/extinf.m3u8") {
                        val seq = playlistCalls.getAndIncrement()
                        val talk = switchToTalk.get()
                        val body = buildString {
                            appendLine("#EXTM3U")
                            appendLine("#EXT-X-VERSION:3")
                            appendLine("#EXT-X-TARGETDURATION:1")
                            appendLine("#EXT-X-MEDIA-SEQUENCE:$seq")
                            repeat(4) { offset ->
                                val id = seq + offset
                                if (talk) {
                                    appendLine("#EXTINF:1.0,")
                                } else {
                                    appendLine("""#EXTINF:1.0,title="So What",artist="Miles Davis"""")
                                }
                                appendLine("live-$id.aac")
                            }
                        }
                        return MockResponse()
                            .setHeader("Content-Type", "application/vnd.apple.mpegurl")
                            .setBody(body)
                    }
                    val idx = Regex("live-(\\d+)\\.aac").find(path)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    val tag = id3Tag(pts90k = idx * 90_000L, title = null, artist = null)
                    val seg = Buffer().write(tag)
                    repeat(43) { seg.write(ADTS_SILENT_FRAME) }
                    return MockResponse().setHeader("Content-Type", "audio/aac").setBody(seg)
                }
            }
            val station = station(server).copy(
                streamUrl = "http://127.0.0.1:${server.port}/extinf.m3u8",
                faviconUrl = logo,
                isHls = true,
            )
            browser.setMediaItem(station.toMediaItem(playable = true))
            browser.prepare()
            browser.play()
            awaitPlaying(browser)

            withTimeout(15_000) {
                while (browser.mediaMetadata.title?.toString() != "So What") delay(25)
            }
            assertEquals("Miles Davis", browser.mediaMetadata.artist?.toString())

            // Switch live playlist segments to empty #EXTINF (talk segment): stale song clears.
            switchToTalk.set(true)
            withTimeout(15_000) {
                while (browser.mediaMetadata.title != null) delay(25)
            }
            assertNull(browser.mediaMetadata.artist)
            assertEquals("Test station", browser.mediaMetadata.displayTitle?.toString())
        }
    }

    @Test
    fun externalNowPlayingPollerReadsRadioDeejayAndIcecastStatusJson() = withBrowser { browser ->
        withServer { server ->
            val originalClient = app.container.nowPlayingClient
            val logo = "http://127.0.0.1:${server.port}/logo.png"
            val cover = "http://127.0.0.1:${server.port}/deejay.jpg"
            val deejayTalk = AtomicBoolean(false)
            val wavBytes = wav(seconds = 12)
            val hlsPlaylist = buildString {
                appendLine("#EXTM3U")
                appendLine("#EXT-X-VERSION:3")
                appendLine("#EXT-X-TARGETDURATION:1")
                appendLine("#EXT-X-MEDIA-SEQUENCE:0")
                repeat(10) { i ->
                    appendLine("#EXTINF:1.0,")
                    appendLine("dj-$i.aac")
                }
                appendLine("#EXT-X-ENDLIST")
            }
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    return when {
                        path.startsWith("/deejay-api") -> {
                            val time = if (deejayTalk.get()) "2026-11-29 18:47:00" else "2026-11-29 18:40:10"
                            MockResponse().setBody(
                                """
                                {
                                  "success": true,
                                  "time": "$time",
                                  "result": {
                                    "programName": "Umberto e Damiano",
                                    "datePlay": "2026-11-29 18:39:44",
                                    "artist": "KINGS OF LEON",
                                    "title": "Sex on fire",
                                    "coverUrl": "$cover"
                                  }
                                }
                                """.trimIndent(),
                            )
                        }
                        path == "/deejay.m3u8" -> MockResponse()
                            .setHeader("Content-Type", "application/vnd.apple.mpegurl")
                            .setBody(hlsPlaylist)
                        path.startsWith("/dj-") -> {
                            val idx = Regex("dj-(\\d+)\\.aac").find(path)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                            val tag = id3Tag(pts90k = idx * 90_000L, title = null, artist = null)
                            val seg = Buffer().write(tag)
                            repeat(43) { seg.write(ADTS_SILENT_FRAME) }
                            MockResponse().setHeader("Content-Type", "audio/aac").setBody(seg)
                        }
                        path == "/status-json.xsl" -> MockResponse().setBody(
                            """
                            {
                              "icestats": {
                                "source": {
                                  "listenurl": "http://127.0.0.1:${server.port}/icecast.wav",
                                  "title": "Radiohead - Reckoner"
                                }
                              }
                            }
                            """.trimIndent(),
                        )
                        else -> audioResponse(wavBytes)
                    }
                }
            }

            try {
                app.container.nowPlayingClient = NowPlayingClient(
                    http = app.container.httpClient,
                    radioDeejayUrl = "http://127.0.0.1:${server.port}/deejay-api",
                    initialDelayOverrideMs = 50L,
                    pollIntervalOverrideMs = 200L,
                )

                // 1. Radio Deejay: fresh song -> stale talk segment falls back to programme name.
                val deejay = Station(
                    id = "custom:deejay-${UUID.randomUUID()}",
                    name = "Radio Deejay",
                    streamUrl = "http://127.0.0.1:${server.port}/deejay.m3u8",
                    faviconUrl = logo,
                    country = "Italy",
                    countryCode = "IT",
                    isHls = true,
                    isCustom = true,
                )
                browser.setMediaItem(deejay.toMediaItem(playable = true))
                browser.prepare()
                browser.play()
                awaitPlaying(browser)

                withTimeout(15_000) {
                    while (browser.mediaMetadata.title?.toString() != "Sex on fire") delay(25)
                }
                assertEquals("KINGS OF LEON", browser.mediaMetadata.artist?.toString())
                assertEquals(cover, browser.mediaMetadata.artworkUri?.toString())

                deejayTalk.set(true)
                withTimeout(15_000) {
                    while (browser.mediaMetadata.title?.toString() != "Umberto e Damiano") delay(25)
                }
                assertNull(browser.mediaMetadata.artist)
                assertEquals(logo, browser.mediaMetadata.artworkUri?.toString())

                // 2. Non-ICY stream falls back to Icecast /status-json.xsl.
                val icecast = station(server).copy(
                    name = "Icecast Test",
                    streamUrl = "http://127.0.0.1:${server.port}/icecast.wav",
                    faviconUrl = logo,
                )
                browser.setMediaItem(icecast.toMediaItem(playable = true))
                browser.prepare()
                browser.play()
                awaitPlaying(browser)

                withTimeout(15_000) {
                    while (browser.mediaMetadata.title?.toString() != "Reckoner") delay(25)
                }
                assertEquals("Radiohead", browser.mediaMetadata.artist?.toString())
            } finally {
                app.container.nowPlayingClient = originalClient
            }
        }
    }

    @Test
    fun songIdentifyAllowsPlaybackCaptureAndPreservesPlaybackDuringFocusGraceWindow() = withBrowser { browser ->
        withServer { server ->
            val audio = wav(seconds = 20)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = audioResponse(audio)
            }
            val station = station(server)
            browser.setMediaItem(station.toMediaItem(playable = true))
            browser.prepare()
            browser.play()
            awaitPlaying(browser)

            // Playback explicitly allows internal capture for Pop-Up Shazam / AudioPlaybackCapture.
            assertEquals(
                androidx.media3.common.C.ALLOW_CAPTURE_BY_ALL,
                browser.audioAttributes.allowedCapturePolicy,
            )

            val prepare = browser.sendCustomCommand(
                SessionCommand(SessionKeys.CMD_PREPARE_SONG_IDENTIFY, Bundle.EMPTY),
                Bundle.EMPTY,
            ).await()
            assertEquals(SessionResult.RESULT_SUCCESS, prepare.resultCode)

            // Simulate a song recognizer requesting transient audio focus while listening.
            val audioManager = checkNotNull(app.getSystemService<android.media.AudioManager>())
            val focusRequest = android.media.AudioFocusRequest.Builder(
                android.media.AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE,
            )
                .setAudioAttributes(
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .build()
            try {
                audioManager.requestAudioFocus(focusRequest)
                delay(400)
                // Nipper FM must keep playing during the identify grace window so the recognizer hears audio.
                assertTrue("Expected radio to stay playing during song-identify grace window", browser.isPlaying)
            } finally {
                audioManager.abandonAudioFocusRequest(focusRequest)
                val finish = browser.sendCustomCommand(
                    SessionCommand(SessionKeys.CMD_FINISH_SONG_IDENTIFY, Bundle.EMPTY),
                    Bundle.EMPTY,
                ).await()
                assertEquals(SessionResult.RESULT_SUCCESS, finish.resultCode)
            }
        }
    }

    @Test
    fun artworkLookupToggleOffPriorityFallbackAndStationSwitch() = withBrowser { browser ->
        withServer { server ->
            val originalClient = app.container.artworkClient
            val originalPref = app.container.preferences.playbackPrefs.first().trackArtwork
            val lookupCount = java.util.concurrent.atomic.AtomicInteger(0)
            val failLookup = AtomicBoolean(false)
            val logo = "http://127.0.0.1:${server.port}/logo.png"
            val streamCover = "http://127.0.0.1:${server.port}/stream-cover.jpg"
            val itunesCover100 = "http://127.0.0.1:${server.port}/art/100x100bb.jpg"
            val itunesCover600 = "http://127.0.0.1:${server.port}/art/600x600bb.jpg"

            val stream1 = icyStreamBlocks(
                wav(seconds = 8),
                mapOf(
                    0 to "StreamTitle='Artist A - Song A';StreamUrl='$streamCover';",
                    2 to "StreamTitle='Artist B - Song B';",
                    5 to "StreamTitle='Artist C - Song C';",
                ),
            )
            val stream2 = wav(seconds = 4)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    return when {
                        path.startsWith("/itunes") -> {
                            lookupCount.incrementAndGet()
                            if (failLookup.get()) {
                                MockResponse().setResponseCode(503)
                            } else {
                                val term = request.requestUrl?.queryParameter("term").orEmpty()
                                val body = when {
                                    term.contains("Song B") ->
                                        """{"results":[{"artistName":"Artist B","trackName":"Song B","artworkUrl100":"$itunesCover100"}]}"""
                                    term.contains("Song C") ->
                                        """{"results":[{"artistName":"Artist C","trackName":"Song C","artworkUrl100":"$itunesCover100"}]}"""
                                    else -> """{"results":[]}"""
                                }
                                MockResponse().setBody(body)
                            }
                        }
                        path == "/stream1.wav" -> MockResponse()
                            .setHeader("Content-Type", "audio/wav")
                            .setHeader("icy-metaint", ICY_METAINT)
                            .setBody(Buffer().write(stream1))
                        else -> audioResponse(stream2)
                    }
                }
            }

            try {
                app.container.artworkClient = TrackArtworkClient(
                    app.container.httpClient,
                    "http://127.0.0.1:${server.port}/itunes",
                )
                app.container.preferences.setTrackArtwork(true)
                delay(150)

                val st1 = station(server).copy(
                    streamUrl = "http://127.0.0.1:${server.port}/stream1.wav",
                    faviconUrl = logo,
                )
                val st2 = station(server).copy(
                    name = "Second station",
                    streamUrl = "http://127.0.0.1:${server.port}/stream2.wav",
                    faviconUrl = logo,
                )

                browser.setMediaItem(st1.toMediaItem(playable = true))
                browser.prepare()
                browser.play()
                awaitPlaying(browser)

                // 1. StreamUrl cover takes priority over iTunes lookup (0 requests).
                withTimeout(15_000) {
                    while (browser.mediaMetadata.title?.toString() != "Song A") delay(20)
                }
                assertEquals(streamCover, browser.mediaMetadata.artworkUri?.toString())
                assertEquals(0, lookupCount.get())

                // 2. Song B has no StreamUrl: iTunes lookup fills cover.
                withTimeout(15_000) {
                    while (browser.mediaMetadata.artworkUri?.toString() != itunesCover600) delay(20)
                }
                assertEquals("Song B", browser.mediaMetadata.title?.toString())
                assertEquals("Artist B", browser.mediaMetadata.artist?.toString())
                assertEquals(1, lookupCount.get())

                // 3. Turning off "Look up album artwork" removes looked-up cover immediately and stops further requests.
                app.container.preferences.setTrackArtwork(false)
                withTimeout(10_000) {
                    while (browser.mediaMetadata.artworkUri?.toString() != logo) delay(20)
                }
                assertEquals("Song B", browser.mediaMetadata.title?.toString())

                // Song C arrives while artwork lookup is off: 0 additional requests.
                withTimeout(15_000) {
                    while (browser.mediaMetadata.title?.toString() != "Song C") delay(20)
                }
                delay(200)
                assertEquals(1, lookupCount.get())
                assertEquals(logo, browser.mediaMetadata.artworkUri?.toString())

                // 4. Re-enabling lookup while server returns 503 keeps station logo without crashing.
                failLookup.set(true)
                app.container.preferences.setTrackArtwork(true)
                withTimeout(10_000) {
                    while (lookupCount.get() < 2) delay(20)
                }
                delay(150)
                assertEquals(logo, browser.mediaMetadata.artworkUri?.toString())

                // 5. Switching stations clears song info immediately.
                browser.setMediaItem(st2.toMediaItem(playable = true))
                browser.prepare()
                browser.play()
                awaitPlaying(browser)
                withTimeout(10_000) {
                    while (browser.currentMediaItem?.mediaId != MediaIds.station(st2.id)) delay(20)
                }
                assertNull(browser.mediaMetadata.title)
                assertNull(browser.mediaMetadata.artist)
                assertEquals(logo, browser.mediaMetadata.artworkUri?.toString())
            } finally {
                app.container.artworkClient = originalClient
                app.container.preferences.setTrackArtwork(originalPref)
            }
        }
    }

    @Test
    fun stopAfterTrackHandlesNormalizedTitleAndAvoidsDuplicateHistory() = withBrowser { browser ->
        withServer { server ->
            val logo = "http://127.0.0.1:${server.port}/logo.png"
            val cover = "http://127.0.0.1:${server.port}/cover.jpg"
            // Block 0 & block 2 repeat the same song using an en-dash; block 6 moves to a new song.
            val icyBody = icyStreamBlocks(
                wav(seconds = 8),
                mapOf(
                    0 to "StreamTitle='Lucio Battisti – Il mio canto libero';StreamUrl='$cover';",
                    2 to "StreamTitle='Lucio Battisti – Il mio canto libero';StreamUrl='$cover';",
                    6 to "StreamTitle='Mina – Se telefonando';",
                ),
            )
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = MockResponse()
                    .setHeader("Content-Type", "audio/wav")
                    .setHeader("icy-metaint", ICY_METAINT)
                    .setBody(Buffer().write(icyBody))
            }
            val station = station(server).copy(faviconUrl = logo)
            browser.setMediaItem(station.toMediaItem(playable = true))
            browser.prepare()
            browser.play()
            awaitPlaying(browser)

            withTimeout(15_000) {
                while (browser.mediaMetadata.title?.toString() != "Il mio canto libero") delay(20)
            }
            assertEquals("Lucio Battisti", browser.mediaMetadata.artist?.toString())

            // Arm "stop after this track". Repeated en-dash metadata at block 2 must NOT pause early.
            val res = browser.sendCustomCommand(
                SessionCommand(SessionKeys.CMD_SLEEP_END_OF_TRACK, Bundle.EMPTY),
                Bundle.EMPTY,
            ).await()
            assertEquals(SessionResult.RESULT_SUCCESS, res.resultCode)
            assertTrue(browser.sessionExtras.getBoolean(SessionKeys.EXTRA_SLEEP_END_OF_TRACK))

            // Wait past block 2 (~1s into 8s audio): must still be playing until block 6 (~3s).
            delay(1_400)
            assertTrue("Expected playback to continue through repeated metadata", browser.playWhenReady)

            // When block 6 ("Se telefonando") arrives, playback must pause automatically.
            withTimeout(15_000) {
                while (browser.playWhenReady) delay(25)
            }
            assertFalse(browser.sessionExtras.getBoolean(SessionKeys.EXTRA_SLEEP_END_OF_TRACK))

            // History must contain "Lucio Battisti - Il mio canto libero" only once (no duplicate).
            val history = app.container.stations.onAirHistory.first()
                .filter { it.stationId == station.id }
            assertEquals(1, history.count { it.trackTitle == "Lucio Battisti - Il mio canto libero" })
            assertTrue(history.any { it.trackTitle == "Mina - Se telefonando" })

            // Recents must keep the station's own logo, never the song cover.
            val recentStation = app.container.stations.recentsNow().firstOrNull { it.id == station.id }
            assertEquals(logo, recentStation?.faviconUrl)
        }
    }

    @Test
    fun retryAfterHttpFailureKeepsStationAndPlays() = withBrowser { browser ->
        withServer { server ->
            val station = station(server)
            val failed = AtomicBoolean(false)
            val audio = wav()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (failed.get()) audioResponse(audio) else MockResponse().setResponseCode(404)
            }
            browser.setMediaItem(station.toMediaItem(playable = true))
            browser.prepare()
            browser.play()
            withTimeout(15_000) {
                while (browser.playerError == null) delay(25)
            }
            failed.set(true)
            browser.prepare()
            browser.play()
            awaitPlaying(browser)
            assertEquals(MediaIds.station(station.id), browser.currentMediaItem?.mediaId)
        }
    }

    @Test
    fun skippingNextAndPreviousPastBrokenStationPreparesAndPlaysNeighbor() = withBrowser { browser ->
        withServer { server ->
            val audio = wav(seconds = 30)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/bad" -> MockResponse().setResponseCode(404)
                    else -> audioResponse(audio)
                }
            }
            val goodPrev = station(server).copy(
                id = "st-good-prev",
                name = "Good Prev",
                streamUrl = "http://127.0.0.1:${server.port}/prev",
            )
            val broken = station(server).copy(
                id = "st-broken",
                name = "Broken Mid",
                streamUrl = "http://127.0.0.1:${server.port}/bad",
            )
            val goodNext = station(server).copy(
                id = "st-good-next",
                name = "Good Next",
                streamUrl = "http://127.0.0.1:${server.port}/next",
            )
            val queue = listOf(
                goodPrev.toMediaItem(playable = true),
                broken.toMediaItem(playable = true),
                goodNext.toMediaItem(playable = true),
            )

            // Connect a legacy platform MediaController (same transport path as Android Auto head units).
            var legacyBrowser: android.media.browse.MediaBrowser? = null
            try {
                // The service builds the queue from saved stations, not from the list a controller sends.
                listOf(goodPrev, broken, goodNext).forEach {
                    app.container.stations.setFavorite(it, true)
                    app.container.stations.pin(it.id)
                }

                val connected = kotlinx.coroutines.CompletableDeferred<android.media.session.MediaController>()
                val callback = object : android.media.browse.MediaBrowser.ConnectionCallback() {
                    override fun onConnected() {
                        val b = legacyBrowser ?: return
                        connected.complete(android.media.session.MediaController(app, b.sessionToken))
                    }
                }
                legacyBrowser = android.media.browse.MediaBrowser(
                    app,
                    ComponentName(app, RadioService::class.java),
                    callback,
                    null,
                ).also { it.connect() }
                val legacy = withTimeout(10_000) { connected.await() }

                // 1. Land on the broken middle station and wait for its HTTP 404 error.
                browser.setMediaItems(queue, /* startIndex = */ 1, androidx.media3.common.C.TIME_UNSET)
                browser.prepare()
                browser.play()
                withTimeout(15_000) { while (browser.playerError == null) delay(25) }
                assertEquals(MediaIds.station(broken.id), browser.currentMediaItem?.mediaId)
                assertTrue("Expected a station after the broken one", browser.hasNextMediaItem())
                assertTrue("Expected a station before the broken one", browser.hasPreviousMediaItem())

                // 2. Skipping Next via the legacy controller must clear the error, prepare, and play Good Next.
                legacy.transportControls.skipToNext()
                awaitPlaying(browser)
                assertEquals(MediaIds.station(goodNext.id), browser.currentMediaItem?.mediaId)
                assertNull(browser.playerError)

                // 3. Return to the broken middle station, let it fail again, then skip Previous -> plays Good Prev.
                browser.seekToPreviousMediaItem()
                withTimeout(15_000) {
                    while (browser.currentMediaItem?.mediaId != MediaIds.station(broken.id) || browser.playerError == null) {
                        delay(25)
                    }
                }
                legacy.transportControls.skipToPrevious()
                awaitPlaying(browser)
                assertEquals(MediaIds.station(goodPrev.id), browser.currentMediaItem?.mediaId)
                assertNull(browser.playerError)
            } finally {
                legacyBrowser?.disconnect()
                listOf(goodPrev, broken, goodNext).forEach { app.container.stations.setFavorite(it, false) }
            }
        }
    }

    @Test
    fun seekableHlsSupportsPauseRewindAndGoLive() = withBrowser { browser ->
        withServer { server ->
            val playlist = buildString {
                appendLine("#EXTM3U")
                appendLine("#EXT-X-VERSION:3")
                appendLine("#EXT-X-TARGETDURATION:4")
                appendLine("#EXT-X-MEDIA-SEQUENCE:100")
                repeat(18) { index ->
                    appendLine("#EXTINF:4.0,")
                    appendLine("segment-$index.aac")
                }
            }
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) =
                    if (request.path == "/live.m3u8") {
                        MockResponse().setHeader("Content-Type", "application/vnd.apple.mpegurl").setBody(playlist)
                    } else {
                        val segment = Buffer().apply { repeat(172) { write(ADTS_SILENT_FRAME) } }
                        MockResponse().setHeader("Content-Type", "audio/aac").setBody(segment)
                    }
            }
            val station = station(server).copy(streamUrl = "http://127.0.0.1:${server.port}/live.m3u8", isHls = true)
            browser.setMediaItem(station.toMediaItem(playable = true))
            browser.prepare()
            browser.play()
            awaitPlaying(browser)
            browser.pause()
            withTimeout(3_000) { while (browser.isPlaying) delay(25) }
            val livePosition = browser.currentPosition
            org.junit.Assert.assertTrue(livePosition >= 30_000)
            val rewind = browser.sendCustomCommand(SessionCommand(SessionKeys.CMD_TIMESHIFT_SEEK_BACK, Bundle.EMPTY), Bundle.EMPTY).await()
            assertEquals(SessionResult.RESULT_SUCCESS, rewind.resultCode)
            withTimeout(3_000) { while (browser.currentPosition > livePosition - 29_000) delay(25) }
            browser.play()
            awaitPlaying(browser)
            val goLive = browser.sendCustomCommand(SessionCommand(SessionKeys.CMD_TIMESHIFT_GO_LIVE, Bundle.EMPTY), Bundle.EMPTY).await()
            assertEquals(SessionResult.RESULT_SUCCESS, goLive.resultCode)
            withTimeout(3_000) { while (browser.currentPosition < livePosition - 1_000) delay(25) }
        }
    }

    @Test
    fun scheduledStationStartsWithScreenOff() = withBrowser { browser ->
        val alarms = checkNotNull(app.getSystemService<AlarmManager>())
        val routines = ListeningRoutines(app)
        assumeTrue(routines.canSchedule())
        val power = checkNotNull(app.getSystemService<PowerManager>())
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val original = routines.list()
        val originallyInteractive = power.isInteractive
        withServer { server ->
            val station = station(server)
            val audio = wav()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = audioResponse(audio)
            }
            val routine = ListeningRoutine(UUID.randomUUID().toString(), station, 7, 0, DayOfWeek.entries.toSet(), false)
            val epoch = System.currentTimeMillis() + 5_000
            val operation = PendingIntent.getBroadcast(
                app,
                421,
                Intent(app, ListeningAlarmReceiver::class.java)
                    .setAction(ListeningRoutines.ACTION_ALARM)
                    .putExtra(ListeningRoutines.EXTRA_ROUTINE, routine.id)
                    .putExtra(ListeningRoutines.EXTRA_TIME, epoch),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            try {
                routines.save(listOf(routine))
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, epoch, operation)
                automation.executeShellCommand("input keyevent KEYCODE_SLEEP").close()
                withTimeout(3_000) { while (power.isInteractive) delay(50) }
                awaitPlaying(browser)
                assertFalse(power.isInteractive)
                assertEquals(MediaIds.station(station.id), browser.currentMediaItem?.mediaId)
            } finally {
                alarms.cancel(operation)
                routines.save(original)
                if (originallyInteractive) automation.executeShellCommand("input keyevent KEYCODE_WAKEUP").close()
            }
        }
    }

    @Test
    fun carBrowseTilesToggleAndLivePlaylistUpdates() {
        val changed = CopyOnWriteArrayList<Pair<String, Int>>()
        val listener = object : MediaBrowser.Listener {
            override fun onChildrenChanged(
                browser: MediaBrowser,
                parentId: String,
                itemCount: Int,
                params: LibraryParams?,
            ) {
                changed += parentId to itemCount
            }
        }
        withBrowser(listener) { browser ->
            withServer { server ->
                val audio = wav(seconds = 4)
                server.dispatcher = object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest) = audioResponse(audio)
                }
                val originalCarPrefs = app.container.preferences.carPrefs.first()
                val s1 = station(server).copy(name = "Alpha Jazz", countryCode = "IT")
                val s2 = station(server).copy(name = "Beta Rock", countryCode = "US")
                val s3 = station(server).copy(name = "Gamma Jazz", countryCode = "IT")
                val emptyGroup = "Empty-${UUID.randomUUID().toString().take(6)}"
                val jazzGroup = "Jazz-${UUID.randomUUID().toString().take(6)}"
                val rockGroup = "Rock-${UUID.randomUUID().toString().take(6)}"
                try {
                    app.container.preferences.setCarTiles(true)
                    app.container.stations.createGroup(emptyGroup)
                    app.container.stations.setFavorite(s1, true, jazzGroup)
                    app.container.stations.setFavorite(s2, true, rockGroup)
                    app.container.stations.setFavorite(s3, true, jazzGroup)
                    app.container.stations.pin(s1.id)
                    app.container.stations.pin(s2.id)

                    // Explore tab surfaces Surprise Me, mood tiles, countries, and All Genres/All Countries.
                    val browseChildren = browser.getChildren(MediaIds.BROWSE, 0, 40, null).await().value.orEmpty()
                    val browseIds = browseChildren.map { it.mediaId }
                    assertTrue(MediaIds.SURPRISE_ME in browseIds)
                    assertTrue(MediaIds.COUNTRIES in browseIds)
                    assertTrue(MediaIds.GENRES in browseIds)
                    assertTrue(browser.getChildren(MediaIds.COUNTRIES, 0, 20, null).await().value.orEmpty().isNotEmpty())
                    assertTrue(browser.getChildren(MediaIds.GENRES, 0, 20, null).await().value.orEmpty().isNotEmpty())

                    // Subscribe to folders to verify live notifications without reconnecting.
                    browser.subscribe(MediaIds.ROOT, null).await()
                    browser.subscribe(MediaIds.PRESETS, null).await()
                    browser.subscribe(MediaIds.PLAYLISTS, null).await()
                    browser.subscribe(MediaIds.ALL_FAVORITES, null).await()
                    browser.subscribe(MediaIds.playlist(jazzGroup), null).await()
                    browser.subscribe(MediaIds.playlist(rockGroup), null).await()

                    // Tiles ON: Presets, All favorites, and each Collection request grid style (2).
                    val rootOn = browser.getChildren(MediaIds.ROOT, 0, 20, null).await().value.orEmpty()
                    val presetsFolderOn = rootOn.first { it.mediaId == MediaIds.PRESETS }
                    assertEquals(2, presetsFolderOn.mediaMetadata.extras?.getInt(CONTENT_STYLE_PLAYABLE_HINT))

                    val playlistsOn = browser.getChildren(MediaIds.PLAYLISTS, 0, 50, null).await().value.orEmpty()
                    val playlistIds = playlistsOn.map { it.mediaId }
                    assertTrue(MediaIds.ALL_FAVORITES in playlistIds)
                    assertTrue(MediaIds.playlist(jazzGroup) in playlistIds)
                    assertTrue(MediaIds.playlist(rockGroup) in playlistIds)
                    assertFalse(MediaIds.playlist(emptyGroup) in playlistIds)
                    assertEquals(2, playlistsOn.first { it.mediaId == MediaIds.ALL_FAVORITES }.mediaMetadata.extras?.getInt(CONTENT_STYLE_PLAYABLE_HINT))
                    assertEquals(2, playlistsOn.first { it.mediaId == MediaIds.playlist(jazzGroup) }.mediaMetadata.extras?.getInt(CONTENT_STYLE_PLAYABLE_HINT))

                    // Toggle Tiles OFF: live notification fires without reconnecting and style switches to rows.
                    changed.clear()
                    app.container.preferences.setCarTiles(false)
                    withTimeout(5_000) {
                        while (changed.none { it.first == MediaIds.ROOT } || changed.none { it.first == MediaIds.PLAYLISTS }) delay(25)
                    }
                    val rootOff = browser.getChildren(MediaIds.ROOT, 0, 20, null).await().value.orEmpty()
                    assertEquals(0, rootOff.first { it.mediaId == MediaIds.PRESETS }.mediaMetadata.extras?.getInt(CONTENT_STYLE_PLAYABLE_HINT, 0) ?: 0)
                    val playlistsOff = browser.getChildren(MediaIds.PLAYLISTS, 0, 50, null).await().value.orEmpty()
                    assertEquals(0, playlistsOff.first { it.mediaId == MediaIds.ALL_FAVORITES }.mediaMetadata.extras?.getInt(CONTENT_STYLE_PLAYABLE_HINT, 0) ?: 0)
                    assertEquals(0, playlistsOff.first { it.mediaId == MediaIds.playlist(jazzGroup) }.mediaMetadata.extras?.getInt(CONTENT_STYLE_PLAYABLE_HINT, 0) ?: 0)

                    // Picking s1 inside Jazz queues Jazz ([s3, s1]) and next/prev stay within it.
                    val jazzItems = browser.getChildren(MediaIds.playlist(jazzGroup), 0, 20, null).await().value.orEmpty()
                    assertEquals(2, jazzItems.size)
                    browser.setMediaItem(jazzItems.first { MediaIds.stationId(it.mediaId) == s1.id })
                    browser.prepare()
                    browser.play()
                    awaitPlaying(browser)
                    assertEquals(2, browser.mediaItemCount)
                    assertEquals(setOf(MediaIds.station(s1.id), MediaIds.station(s3.id)), (0 until browser.mediaItemCount).map { browser.getMediaItemAt(it).mediaId }.toSet())
                    assertEquals(MediaIds.station(s1.id), browser.currentMediaItem?.mediaId)
                    if (browser.hasNextMediaItem()) {
                        browser.seekToNextMediaItem()
                        withTimeout(5_000) { while (browser.currentMediaItem?.mediaId != MediaIds.station(s3.id)) delay(20) }
                        browser.seekToPreviousMediaItem()
                        withTimeout(5_000) { while (browser.currentMediaItem?.mediaId != MediaIds.station(s1.id)) delay(20) }
                    } else {
                        browser.seekToPreviousMediaItem()
                        withTimeout(5_000) { while (browser.currentMediaItem?.mediaId != MediaIds.station(s3.id)) delay(20) }
                        browser.seekToNextMediaItem()
                        withTimeout(5_000) { while (browser.currentMediaItem?.mediaId != MediaIds.station(s1.id)) delay(20) }
                    }

                    // Picking the SAME station s1 from Presets queues Presets ([s1, s2]).
                    val presetItems = browser.getChildren(MediaIds.PRESETS, 0, 20, null).await().value.orEmpty()
                    browser.setMediaItem(presetItems.first { MediaIds.stationId(it.mediaId) == s1.id })
                    browser.prepare()
                    browser.play()
                    withTimeout(5_000) {
                        while ((0 until browser.mediaItemCount).map { browser.getMediaItemAt(it).mediaId } != listOf(MediaIds.station(s1.id), MediaIds.station(s2.id))) {
                            delay(25)
                        }
                    }
                    awaitPlaying(browser)
                    assertEquals(listOf(MediaIds.station(s1.id), MediaIds.station(s2.id)), (0 until browser.mediaItemCount).map { browser.getMediaItemAt(it).mediaId })
                    browser.seekToNextMediaItem()
                    withTimeout(5_000) { while (browser.currentMediaItem?.mediaId != MediaIds.station(s2.id)) delay(20) }

                    // Regrouping s2 out of Rock empties Rock: car gets notified and Rock disappears.
                    changed.clear()
                    app.container.stations.setStationGroup(s2.id, jazzGroup)
                    withTimeout(5_000) {
                        while (changed.none { it.first == MediaIds.PLAYLISTS } || changed.none { it.first == MediaIds.playlist(rockGroup) && it.second == 0 }) {
                            delay(25)
                        }
                    }
                    val playlistsAfterRegroup = browser.getChildren(MediaIds.PLAYLISTS, 0, 50, null).await().value.orEmpty().map { it.mediaId }
                    assertFalse(MediaIds.playlist(rockGroup) in playlistsAfterRegroup)
                    assertEquals(3, browser.getChildren(MediaIds.playlist(jazzGroup), 0, 20, null).await().value.orEmpty().size)

                    // Removing favorite s3 notifies car and updates playlist.
                    changed.clear()
                    app.container.stations.setFavorite(s3, false)
                    withTimeout(5_000) {
                        while (changed.none { it.first == MediaIds.playlist(jazzGroup) && it.second == 2 }) delay(25)
                    }
                } finally {
                    app.container.stations.setFavorite(s1, false)
                    app.container.stations.setFavorite(s2, false)
                    app.container.stations.setFavorite(s3, false)
                    app.container.stations.deleteGroup(emptyGroup)
                    app.container.stations.deleteGroup(jazzGroup)
                    app.container.stations.deleteGroup(rockGroup)
                    app.container.preferences.setCarTiles(originalCarPrefs.tiles)
                }
            }
        }
    }

    @Test
    fun steeringWheelPlayOptionsVoicePlayNipperFmFavoriteHeartAndVoiceSearch() = withBrowser { browser ->
        withServer { server ->
            val audio = wav(seconds = 15)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = audioResponse(audio)
            }
            val originalCarPrefs = app.container.preferences.carPrefs.first()
            val sRecent = station(server).copy(name = "Recent One")
            val sPreset1 = station(server).copy(name = "Preset One")
            val sPreset2 = station(server).copy(name = "Preset Two")
            val sJazz1 = station(server).copy(name = "Smooth Jazz Alpha", tags = listOf("jazz"))
            val sJazz2 = station(server).copy(name = "Smooth Jazz Beta", tags = listOf("jazz"))
            val jazzGroup = "WheelJazz-${UUID.randomUUID().toString().take(6)}"
            val emptyGroup = "WheelEmpty-${UUID.randomUUID().toString().take(6)}"
            val playNipper = MediaItem.Builder()
                .setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery("Play Nipper FM").build())
                .build()
            suspend fun resetPlayer() {
                browser.pause()
                browser.clearMediaItems()
                withTimeout(5_000) {
                    while (browser.isPlaying || browser.currentMediaItem != null) delay(20)
                }
            }
            try {
                app.container.stations.setFavorite(sPreset1, true)
                app.container.stations.setFavorite(sPreset2, true)
                app.container.stations.setFavorite(sJazz1, true, jazzGroup)
                app.container.stations.setFavorite(sJazz2, true, jazzGroup)
                app.container.stations.pin(sPreset1.id)
                app.container.stations.pin(sPreset2.id)
                app.container.stations.recordPlayed(sRecent)

                // 1. LastStation via onPlaybackResumption (bare play from stopped session) -> starts sRecent.
                app.container.preferences.setWheelStart(WheelStart.LastStation)
                resetPlayer()
                browser.play()
                awaitPlaying(browser)
                assertEquals(MediaIds.station(sRecent.id), browser.currentMediaItem?.mediaId)

                // 2. Presets via onPlaybackResumption -> queues Presets starting at sPreset1.
                app.container.preferences.setWheelStart(WheelStart.Presets)
                resetPlayer()
                browser.play()
                awaitPlaying(browser)
                assertEquals(listOf(MediaIds.station(sPreset1.id), MediaIds.station(sPreset2.id)), (0 until browser.mediaItemCount).map { browser.getMediaItemAt(it).mediaId })
                assertEquals(MediaIds.station(sPreset1.id), browser.currentMediaItem?.mediaId)

                // 3. Collection("WheelJazz-...") via voice "Play Nipper FM" -> queues that collection, resuming at last-played if in it.
                app.container.stations.recordPlayed(sJazz2)
                app.container.preferences.setWheelStart(WheelStart.Collection(jazzGroup))
                resetPlayer()
                browser.setMediaItem(playNipper)
                browser.prepare()
                browser.play()
                awaitPlaying(browser)
                assertEquals(setOf(MediaIds.station(sJazz1.id), MediaIds.station(sJazz2.id)), (0 until browser.mediaItemCount).map { browser.getMediaItemAt(it).mediaId }.toSet())
                assertEquals(MediaIds.station(sJazz2.id), browser.currentMediaItem?.mediaId)

                // 4. AllFavorites via onPlaybackResumption -> queues all favorites, resuming at sJazz2 since it was last played.
                app.container.preferences.setWheelStart(WheelStart.AllFavorites)
                resetPlayer()
                browser.play()
                awaitPlaying(browser)
                assertTrue(browser.mediaItemCount >= 4)
                assertEquals(MediaIds.station(sJazz2.id), browser.currentMediaItem?.mediaId)

                // 5. Emptied Collection via voice "Play Nipper FM" -> falls back cleanly (to LastStation = sJazz2) without failing.
                app.container.preferences.setWheelStart(WheelStart.Collection(emptyGroup))
                resetPlayer()
                browser.setMediaItem(playNipper)
                browser.prepare()
                browser.play()
                awaitPlaying(browser)
                assertEquals(MediaIds.station(sJazz2.id), browser.currentMediaItem?.mediaId)

                // 6. Car favorite heart toggles favorite state & updates mediaButtonPreferences.
                val favBefore = app.container.stations.favoriteIds.first().contains(sJazz2.id)
                assertTrue(favBefore)
                val toggleRes = browser.sendCustomCommand(
                    SessionCommand(SessionKeys.CMD_TOGGLE_FAVORITE, Bundle.EMPTY),
                    Bundle.EMPTY,
                ).await()
                assertEquals(SessionResult.RESULT_SUCCESS, toggleRes.resultCode)
                withTimeout(5_000) {
                    while (app.container.stations.favoriteIds.first().contains(sJazz2.id)) delay(25)
                }
                assertTrue(browser.mediaButtonPreferences.any { it.icon == CommandButton.ICON_HEART_UNFILLED })

                // 7. Car voice search finds matching station.
                browser.search("Smooth Jazz Alpha", null).await()
                val results = browser.getSearchResult("Smooth Jazz Alpha", 0, 10, null).await().value.orEmpty()
                assertTrue(results.any { MediaIds.stationId(it.mediaId) == sJazz1.id })
            } finally {
                app.container.stations.setFavorite(sPreset1, false)
                app.container.stations.setFavorite(sPreset2, false)
                app.container.stations.setFavorite(sJazz1, false)
                app.container.stations.setFavorite(sJazz2, false)
                app.container.stations.deleteGroup(jazzGroup)
                app.container.preferences.setWheelStart(originalCarPrefs.wheelStart)
            }
        }
    }

    @Test
    fun icecastAndShoutcastLiveRewindBack30sGoLiveAndCustomLogoUpdate() = withBrowser { browser ->
        withServer { server ->
            val audio = wav(seconds = 20)
            val icecastStream = icyStream(audio, "StreamTitle='Icecast Live Show';")
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/icecast" -> MockResponse()
                        .setHeader("Content-Type", "audio/wav")
                        .setHeader("icy-metaint", ICY_METAINT)
                        .setHeader("icy-name", "Icecast Test")
                        .setBody(Buffer().write(icecastStream))
                    else -> MockResponse()
                        .setHeader("Content-Type", "audio/wav")
                        .setHeader("icy-name", "Shoutcast Test")
                        .setBody(Buffer().write(audio))
                }
            }

            // 1. Icecast stream: verify on-device buffer activates, Back 30s rewinds, Go live snaps back.
            val iceStation = station(server).copy(
                name = "Icecast Test",
                streamUrl = "http://127.0.0.1:${server.port}/icecast",
            )
            browser.setMediaItem(iceStation.toMediaItem(playable = true))
            browser.prepare()
            browser.play()
            awaitPlaying(browser)

            withTimeout(10_000) {
                while (!browser.sessionExtras.getBoolean(SessionKeys.EXTRA_TIMESHIFT_ACTIVE, false) ||
                    browser.sessionExtras.getLong(SessionKeys.EXTRA_TIMESHIFT_BUFFERED_MS, 0L) < 2_000L
                ) {
                    delay(100)
                }
            }
            val backRes = browser.sendCustomCommand(
                SessionCommand(SessionKeys.CMD_TIMESHIFT_SEEK_BACK, Bundle.EMPTY),
                Bundle().apply { putLong(SessionKeys.ARG_DELTA_MS, 30_000L) },
            ).await()
            assertEquals(SessionResult.RESULT_SUCCESS, backRes.resultCode)
            withTimeout(5_000) {
                while (browser.sessionExtras.getLong(SessionKeys.EXTRA_TIMESHIFT_BEHIND_MS, 0L) < 1_000L) {
                    delay(50)
                }
            }
            val goLiveRes = browser.sendCustomCommand(
                SessionCommand(SessionKeys.CMD_TIMESHIFT_GO_LIVE, Bundle.EMPTY),
                Bundle.EMPTY,
            ).await()
            assertEquals(SessionResult.RESULT_SUCCESS, goLiveRes.resultCode)
            withTimeout(5_000) {
                while (browser.sessionExtras.getLong(SessionKeys.EXTRA_TIMESHIFT_BEHIND_MS, 999L) != 0L) {
                    delay(50)
                }
            }

            // 2. Custom station logo updates in-place without stopping live playback.
            val customLogo = "http://127.0.0.1:${server.port}/custom-logo.png"
            val logoRes = browser.sendCustomCommand(
                SessionCommand(SessionKeys.CMD_UPDATE_STATION_LOGO, Bundle.EMPTY),
                Bundle().apply {
                    putString(SessionKeys.ARG_STATION_ID, iceStation.id)
                    putString(SessionKeys.ARG_CUSTOM_LOGO_URL, customLogo)
                },
            ).await()
            assertEquals(SessionResult.RESULT_SUCCESS, logoRes.resultCode)
            withTimeout(5_000) {
                while (browser.currentMediaItem?.mediaMetadata?.artworkUri?.toString() != customLogo) {
                    delay(50)
                }
            }
            assertTrue(browser.playWhenReady)

            // 3. Shoutcast progressive stream: verify on-device buffer activates & live pause + resume tracks drift.
            val shoutStation = station(server).copy(
                name = "Shoutcast Test",
                streamUrl = "http://127.0.0.1:${server.port}/shoutcast",
            )
            browser.setMediaItem(shoutStation.toMediaItem(playable = true))
            browser.prepare()
            browser.play()
            awaitPlaying(browser)
            withTimeout(10_000) {
                while (!browser.sessionExtras.getBoolean(SessionKeys.EXTRA_TIMESHIFT_ACTIVE, false) ||
                    browser.sessionExtras.getLong(SessionKeys.EXTRA_TIMESHIFT_BUFFERED_MS, 0L) < 2_000L
                ) {
                    delay(100)
                }
            }
            browser.pause()
            delay(1_200)
            browser.play()
            awaitPlaying(browser)
            withTimeout(5_000) {
                while (browser.sessionExtras.getLong(SessionKeys.EXTRA_TIMESHIFT_BEHIND_MS, 0L) < 1_000L) {
                    delay(50)
                }
            }
            browser.sendCustomCommand(
                SessionCommand(SessionKeys.CMD_TIMESHIFT_GO_LIVE, Bundle.EMPTY),
                Bundle.EMPTY,
            ).await()
        }
    }

    @Test
    fun multiCollectionStationAppearsInEveryAndroidAutoPlaylist() = withBrowser { browser ->
        withServer { server ->
            val st = station(server).copy(name = "Dual Collection Radio")
            val g1 = "Morning-${UUID.randomUUID().toString().take(6)}"
            val g2 = "Evening-${UUID.randomUUID().toString().take(6)}"
            try {
                app.container.stations.setStationGroups(st, listOf(g1, g2))
                val pl1 = browser.getChildren(MediaIds.playlist(g1), 0, 20, null).await().value.orEmpty()
                val pl2 = browser.getChildren(MediaIds.playlist(g2), 0, 20, null).await().value.orEmpty()
                assertTrue(pl1.any { MediaIds.stationId(it.mediaId) == st.id })
                assertTrue(pl2.any { MediaIds.stationId(it.mediaId) == st.id })
            } finally {
                app.container.stations.setFavorite(st, false)
                app.container.stations.deleteGroup(g1)
                app.container.stations.deleteGroup(g2)
            }
        }
    }

    @Test
    fun podcastArtworkReplacesRadioArtworkInPlatformSession() = withBrowser { browser ->
        withServer { server ->
            fun cover(color: Int): ByteArray {
                val bitmap = createBitmap(24, 24)
                return try {
                    bitmap.eraseColor(color)
                    ByteArrayOutputStream().use { output ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
                        output.toByteArray()
                    }
                } finally {
                    bitmap.recycle()
                }
            }

            val audio = wav(seconds = 20)
            val radioArt = cover(Color.RED)
            val podcastArt = cover(Color.BLUE)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                    "/station.png" -> MockResponse().setBody(Buffer().write(radioArt))
                    "/episode.png" -> MockResponse()
                        .setBodyDelay(2, java.util.concurrent.TimeUnit.SECONDS)
                        .setBody(Buffer().write(podcastArt))
                    else -> audioResponse(audio)
                }
            }
            val baseUrl = "http://127.0.0.1:${server.port}"
            val station = station(server).copy(faviconUrl = "$baseUrl/station.png")
            val episode = PodcastEpisodePlayback(
                feedUrl = "$baseUrl/podcast.xml",
                episodeId = UUID.randomUUID().toString(),
                title = "Podcast artwork transition",
                showTitle = "Nipper Test Cast",
                audioUrl = "$baseUrl/episode.wav",
                artworkUrl = "$baseUrl/episode.png",
            )
            val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
            val manager = checkNotNull(app.getSystemService<MediaSessionManager>())
            fun artworkColor(): Int? {
                automation.adoptShellPermissionIdentity("android.permission.MEDIA_CONTENT_CONTROL")
                return try {
                    val metadata = manager.getActiveSessions(null)
                        .firstOrNull { it.packageName == app.packageName }
                        ?.metadata
                    val bitmap = metadata?.getBitmap(PlatformMediaMetadata.METADATA_KEY_ART)
                        ?: metadata?.getBitmap(PlatformMediaMetadata.METADATA_KEY_ALBUM_ART)
                    bitmap?.getPixel(bitmap.width / 2, bitmap.height / 2)
                } finally {
                    automation.dropShellPermissionIdentity()
                }
            }

            browser.setMediaItem(station.toMediaItem(playable = true))
            browser.prepare()
            browser.play()
            withTimeout(5_000) { while (artworkColor() != Color.RED) delay(25) }

            browser.setMediaItem(episode.toMediaItem(playable = true))
            browser.prepare()
            browser.play()
            withTimeout(1_500) {
                while (browser.mediaMetadata.artworkUri != ArtworkContentProvider.defaultLogoUri()) delay(25)
            }
            withTimeout(5_000) { while (artworkColor() != Color.BLUE) delay(25) }
            withTimeout(2_000) {
                while (browser.mediaMetadata.artworkUri?.toString() != episode.artworkUrl) delay(25)
            }
            assertEquals(episode.artworkUrl, browser.mediaMetadata.artworkUri?.toString())
        }
    }

    @Test
    fun podcastPlaybackStreamsSeeksPersistsAndResumesAfterRestartThenRadioRegressesCleanly() = withBrowser { browser ->
        withServer { server ->
            val audio = wav(seconds = 30)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = audioResponse(audio)
            }
            val feedUrl = "http://127.0.0.1:${server.port}/podcast.xml"
            val episode = PodcastEpisodePlayback(
                feedUrl = feedUrl,
                episodeId = "ep-resume-${UUID.randomUUID().toString().take(6)}",
                title = "Episode One: Deep Dive",
                showTitle = "Nipper Test Cast",
                author = "Host",
                audioUrl = "http://127.0.0.1:${server.port}/ep1.wav",
                artworkUrl = "http://127.0.0.1:${server.port}/art.png",
                durationMs = 30_000L,
            )

            // 1. Start podcast episode, verify lock-screen/notification metadata & seek controls, and omit radio heart.
            browser.setMediaItem(episode.toMediaItem(playable = true))
            browser.prepare()
            browser.play()
            awaitPlaying(browser)

            assertEquals(
                androidx.media3.common.MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE,
                browser.currentMediaItem?.mediaMetadata?.mediaType,
            )
            assertEquals("Episode One: Deep Dive", browser.currentMediaItem?.mediaMetadata?.title?.toString())
            assertEquals("Nipper Test Cast", browser.currentMediaItem?.mediaMetadata?.albumTitle?.toString())
            assertTrue(browser.isCommandAvailable(androidx.media3.common.Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))
            assertTrue(browser.mediaButtonPreferences.none {
                it.icon == CommandButton.ICON_HEART_FILLED || it.icon == CommandButton.ICON_HEART_UNFILLED
            })

            // Exercise the actual speed command advertised to car controllers.
            for (expected in listOf(1.25f, 1.5f, 2.0f, 0.75f, 1.0f)) {
                val result = browser.sendCustomCommand(
                    SessionCommand(SessionKeys.CMD_CYCLE_PODCAST_SPEED, Bundle.EMPTY), Bundle.EMPTY,
                ).await()
                assertEquals(SessionResult.RESULT_SUCCESS, result.resultCode)
                withTimeout(3_000) {
                    while (kotlin.math.abs(browser.playbackParameters.speed - expected) > 0.01f) delay(25)
                }
            }

            // 2. Seek to 12 seconds, change speed to 1.5x, pause so progress saves to Room.
            browser.setPlaybackSpeed(1.5f)
            browser.seekTo(12_000L)
            withTimeout(5_000) {
                while (browser.currentPosition < 11_000L) delay(50)
            }
            browser.pause()
            withTimeout(5_000) {
                while ((app.container.podcasts.getProgress(feedUrl, episode.episodeId)?.positionMs ?: 0L) < 11_000L) {
                    delay(50)
                }
            }

            // 3. Simulate app restart by clearing media items and re-playing with default C.TIME_UNSET.
            browser.clearMediaItems()
            withTimeout(5_000) { while (browser.currentMediaItem != null) delay(25) }

            browser.setMediaItem(episode.toMediaItem(playable = true))
            browser.prepare()
            browser.play()
            awaitPlaying(browser)
            assertTrue(
                "Expected podcast to resume near 12s after restart, got ${browser.currentPosition}ms",
                browser.currentPosition >= 10_000L,
            )

            // 4. Regression: switch back to live radio -> playback speed resets to 1.0x and radio plays cleanly.
            val radioStation = station(server).copy(name = "Regression Radio")
            browser.setMediaItem(radioStation.toMediaItem(playable = true))
            browser.prepare()
            browser.play()
            awaitPlaying(browser)
            assertEquals(1.0f, browser.playbackParameters.speed, 0.01f)
            assertEquals(MediaIds.station(radioStation.id), browser.currentMediaItem?.mediaId)
        }
    }

    @Test
    fun podcastGetItemEpisodeAndBareIdPlaybackAndShowQueueNavigation() = withBrowser { browser ->
        withServer { server ->
            val audio = wav(seconds = 30)
            val base = "http://127.0.0.1:${server.port}"
            val rss = """
                <?xml version="1.0" encoding="UTF-8"?>
                <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd">
                  <channel>
                    <title>Nipper Car Cast</title>
                    <itunes:author>Nipper Host</itunes:author>
                    <item>
                      <guid>ep-1</guid>
                      <title>Episode One</title>
                      <enclosure url="$base/ep1.wav" type="audio/wav" length="${audio.size}" />
                      <itunes:duration>30</itunes:duration>
                    </item>
                    <item>
                      <guid>ep-2</guid>
                      <title>Episode Two</title>
                      <enclosure url="$base/ep2.wav" type="audio/wav" length="${audio.size}" />
                      <itunes:duration>30</itunes:duration>
                    </item>
                    <item>
                      <guid>ep-3</guid>
                      <title>Episode Three</title>
                      <enclosure url="$base/ep3.wav" type="audio/wav" length="${audio.size}" />
                      <itunes:duration>30</itunes:duration>
                    </item>
                  </channel>
                </rss>
            """.trimIndent()
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = when (request.path) {
                    "/feed.xml" -> MockResponse().setHeader("Content-Type", "application/rss+xml").setBody(rss)
                    else -> audioResponse(audio)
                }
            }
            val feedUrl = "$base/feed.xml"
            val feed = app.container.podcasts.followByRssUrl(feedUrl)
            try {
                val ep2 = feed.episodes[1]
                app.container.podcasts.saveProgress(
                    episode = PodcastEpisodePlayback(
                        feedUrl = feed.canonicalFeedUrl,
                        episodeId = ep2.episodeId,
                        title = ep2.title,
                        showTitle = feed.show.title,
                        author = feed.show.author,
                        audioUrl = ep2.audioUrl,
                        artworkUrl = null,
                        durationMs = 30_000L,
                    ),
                    positionMs = 12_000L,
                    durationMs = 30_000L,
                    completed = false,
                )

                val showId = MediaIds.podcastShow(feed.canonicalFeedUrl)
                val showItem = browser.getItem(showId).await()
                assertEquals(SessionResult.RESULT_SUCCESS, showItem.resultCode)
                assertEquals(showId, showItem.value?.mediaId)

                val ep2Id = MediaIds.podcastEpisode(feed.canonicalFeedUrl, ep2.episodeId)
                val epItemResult = browser.getItem(ep2Id).await()
                assertEquals(SessionResult.RESULT_SUCCESS, epItemResult.resultCode)
                assertEquals(ep2Id, epItemResult.value?.mediaId)
                val epExtras = requireNotNull(epItemResult.value?.mediaMetadata?.extras)
                assertEquals(
                    MediaConstants.EXTRAS_VALUE_COMPLETION_STATUS_PARTIALLY_PLAYED,
                    epExtras.getInt(MediaConstants.EXTRAS_KEY_COMPLETION_STATUS),
                )
                assertEquals(0.4, epExtras.getDouble(MediaConstants.EXTRAS_KEY_COMPLETION_PERCENTAGE), 0.05)

                // Playing a bare podcast mediaId (without custom extras) resolves, resumes progress,
                // and queues the show's cached episodes for Next/Previous navigation.
                browser.setMediaItem(MediaItem.Builder().setMediaId(ep2Id).build())
                browser.prepare()
                browser.play()
                awaitPlaying(browser)
                assertEquals(ep2Id, browser.currentMediaItem?.mediaId)
                assertTrue("Expected resume near 12s, got ${browser.currentPosition}ms", browser.currentPosition >= 10_000L)
                assertEquals(3, browser.mediaItemCount)
                assertTrue(browser.hasNextMediaItem())
                assertTrue(browser.hasPreviousMediaItem())
                browser.seekToNextMediaItem()
                val ep3Id = MediaIds.podcastEpisode(feed.canonicalFeedUrl, feed.episodes[2].episodeId)
                withTimeout(5_000) { while (browser.currentMediaItem?.mediaId != ep3Id) delay(25) }
                browser.seekToPreviousMediaItem()
                withTimeout(5_000) { while (browser.currentMediaItem?.mediaId != ep2Id) delay(25) }
            } finally {
                app.container.podcasts.unfollow(feedUrl)
            }
        }
    }

    @Test
    fun voiceFavoritePrecedenceBeatsPodcastAndSurpriseAliases() = withBrowser { browser ->
        withServer { server ->
            val audio = wav(seconds = 30)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = audioResponse(audio)
            }
            val base = "http://127.0.0.1:${server.port}"
            val podRadio = station(server).copy(name = "Podcast Radio")
            val podFm = station(server).copy(name = "Podcast FM")
            val randomRadio = station(server).copy(name = "Random Radio")
            val otherStation = station(server).copy(name = "KEXP 90.3 FM")
            val episode = PodcastEpisodePlayback(
                feedUrl = "$base/voice-pod.xml",
                episodeId = "vp-${UUID.randomUUID().toString().take(6)}",
                title = "Voice Resume Episode",
                showTitle = "Voice Show",
                audioUrl = "$base/vp.wav",
                durationMs = 30_000L,
            )
            fun voiceItem(q: String) = MediaItem.Builder()
                .setRequestMetadata(MediaItem.RequestMetadata.Builder().setSearchQuery(q).build())
                .build()
            val originalStations = app.container.stations
            val originalCarCache = app.container.carCache
            val emptyDirectory = object : StationDirectory {
                override suspend fun search(query: String?, countryCode: String?, tag: String?, offset: Int, limit: Int) = emptyList<Station>()
                override suspend fun byUuid(uuid: String): Station? = null
                override suspend fun countries(): List<Country> = emptyList()
                override suspend fun tags(): List<String> = emptyList()
                override suspend fun registerClick(uuid: String) = Unit
            }
            val isolatedDb = Room.inMemoryDatabaseBuilder(app, AppDatabase::class.java)
                .allowMainThreadQueries()
                .build()
            val isolatedCacheDir = File(app.cacheDir, "surprise_test_${UUID.randomUUID()}").apply { mkdirs() }
            try {
                app.container.stations = StationRepository(isolatedDb, emptyDirectory, app.container.logoStorage)
                app.container.carCache = CarBrowseCache(isolatedCacheDir)
                app.container.stations.setFavorite(podRadio, true)
                app.container.stations.setFavorite(podFm, true)
                app.container.stations.setFavorite(randomRadio, true)
                app.container.stations.setFavorite(otherStation, true)
                app.container.podcasts.saveProgress(episode, positionMs = 11_000L, durationMs = 30_000L, completed = false)

                // Favorite named "Podcast Radio" must beat direct podcast resume alias.
                browser.setMediaItem(voiceItem("Play Podcast Radio"))
                browser.prepare()
                browser.play()
                awaitPlaying(browser)
                assertEquals(MediaIds.station(podRadio.id), browser.currentMediaItem?.mediaId)

                // Favorite named "Podcast FM" resolves cleanly.
                browser.setMediaItem(voiceItem("Play Podcast FM"))
                browser.prepare()
                browser.play()
                awaitPlaying(browser)
                assertEquals(MediaIds.station(podFm.id), browser.currentMediaItem?.mediaId)

                // Favorite named "Random Radio" must beat Surprise Me alias.
                browser.setMediaItem(voiceItem("Play Random Radio"))
                browser.prepare()
                browser.play()
                awaitPlaying(browser)
                assertEquals(MediaIds.station(randomRadio.id), browser.currentMediaItem?.mediaId)

                // Explicit "Play my podcasts" resumes the in-progress podcast at saved progress.
                browser.setMediaItem(voiceItem("Play my podcasts"))
                browser.prepare()
                browser.play()
                awaitPlaying(browser)
                assertEquals(MediaIds.podcastEpisode(episode.feedUrl, episode.episodeId), browser.currentMediaItem?.mediaId)
                assertTrue("Expected podcast resume near 11s, got ${browser.currentPosition}ms", browser.currentPosition >= 9_000L)

                // Surprise Me via browse item and via custom command both play a local test station and switch.
                browser.setMediaItem(MediaItem.Builder().setMediaId(MediaIds.SURPRISE_ME).build())
                browser.prepare()
                browser.play()
                awaitPlaying(browser)
                val firstSurprise = requireNotNull(MediaIds.stationId(browser.currentMediaItem!!.mediaId))
                val cmdResult = browser.sendCustomCommand(
                    SessionCommand(SessionKeys.CMD_SURPRISE_ME, Bundle.EMPTY),
                    Bundle.EMPTY,
                ).await()
                assertEquals(SessionResult.RESULT_SUCCESS, cmdResult.resultCode)
                withTimeout(5_000) {
                    while (MediaIds.stationId(browser.currentMediaItem?.mediaId.orEmpty()) == firstSurprise) delay(25)
                }
            } finally {
                browser.stop()
                browser.clearMediaItems()
                app.container.stations = originalStations
                app.container.carCache = originalCarCache
                // Allow any in-flight onIsPlayingChanged recordPlayed coroutine on isolatedDb to finish.
                delay(300)
                isolatedDb.close()
                isolatedCacheDir.deleteRecursively()
            }
        }
    }

    @Test
    fun coldSteeringWheelPlayResumesMoreRecentPodcastOverOlderRadio() = withBrowser { browser ->
        withServer { server ->
            val audio = wav(seconds = 30)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = audioResponse(audio)
            }
            val originalCarPrefs = app.container.preferences.carPrefs.first()
            val radioStation = station(server).copy(name = "Older Radio")
            val base = "http://127.0.0.1:${server.port}"
            val episode = PodcastEpisodePlayback(
                feedUrl = "$base/cold-resume.xml",
                episodeId = "cr-${UUID.randomUUID().toString().take(6)}",
                title = "Newer Podcast Episode",
                showTitle = "Resume Show",
                audioUrl = "$base/cr.wav",
                durationMs = 30_000L,
            )
            try {
                app.container.preferences.setWheelStart(WheelStart.LastStation)
                app.container.stations.recordPlayed(radioStation)
                delay(50)
                app.container.podcasts.saveProgress(episode, positionMs = 12_000L, durationMs = 30_000L, completed = false)

                val epId = MediaIds.podcastEpisode(episode.feedUrl, episode.episodeId)
                val recent = browser.getChildren(MediaIds.RECENT_ROOT, 0, 1, null).await().value.orEmpty()
                assertEquals(listOf(epId), recent.map { it.mediaId })

                browser.pause()
                browser.clearMediaItems()
                withTimeout(5_000) { while (browser.currentMediaItem != null) delay(20) }

                browser.play()
                awaitPlaying(browser)
                assertEquals(epId, browser.currentMediaItem?.mediaId)
                assertTrue("Expected cold resume near 12s, got ${browser.currentPosition}ms", browser.currentPosition >= 10_000L)
            } finally {
                app.container.preferences.setWheelStart(originalCarPrefs.wheelStart)
            }
        }
    }

    @Test
    fun exploreGroupOrderGridStyleAndColdPodcastErrorIo() = withBrowser { browser ->
        withServer { server ->
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = MockResponse().setResponseCode(500)
            }
            val rootChildren = browser.getChildren(MediaIds.ROOT, 0, 10, null).await().value.orEmpty()
            val explore = rootChildren.first { it.mediaId == MediaIds.BROWSE }
            assertEquals(
                MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
                explore.mediaMetadata.extras?.getInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE),
            )
            val exploreChildren = browser.getChildren(MediaIds.BROWSE, 0, 60, null).await().value.orEmpty()
            val groupOrder = exploreChildren
                .mapNotNull { it.mediaMetadata.extras?.getString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE) }
                .distinct()
            assertEquals(listOf("Quick Play", "Browse by Mood", "Countries", "More"), groupOrder)

            val surprise = exploreChildren.first { it.mediaId == MediaIds.SURPRISE_ME }
            assertEquals(
                MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
                surprise.mediaMetadata.extras?.getInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_SINGLE_ITEM),
            )
            // Colored gradient mood & country tiles must not carry CATEGORY_GRID_ITEM (which is for tintable glyphs).
            assertTrue(
                exploreChildren.none {
                    it.mediaMetadata.extras?.getInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE) ==
                        MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_CATEGORY_GRID_ITEM ||
                        it.mediaMetadata.extras?.getInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_SINGLE_ITEM) ==
                        MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_CATEGORY_GRID_ITEM
                },
            )

            // Cold RSS fetch failure returns ERROR_IO instead of falsely reporting an empty show.
            val failingShow = MediaIds.podcastShow("http://127.0.0.1:${server.port}/broken-feed.xml")
            val result = browser.getChildren(failingShow, 0, 20, null).await()
            assertEquals(SessionError.ERROR_IO, result.resultCode)
        }
    }

    @Test
    fun carSearchGroupsStationsAndPodcastsWithConsistentPagingAndLiveChildCounts() = withServerBlocking { server ->
        val audio = wav(seconds = 30)
        val uniqueToken = "Zqx${UUID.randomUUID().toString().take(6)}"
        val feedUrl = "http://127.0.0.1:${server.port}/search-show-$uniqueToken.xml"
        val rssXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <rss version="2.0"><channel>
              <title>$uniqueToken Podcast Show</title>
              <description>Search test show</description>
              <item>
                <guid isPermaLink="false">se-1</guid>
                <title>$uniqueToken Episode One</title>
                <enclosure url="http://127.0.0.1:${server.port}/se1.wav" type="audio/wav" length="${audio.size}" />
              </item>
            </channel></rss>
        """.trimIndent()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = when (request.path) {
                "/search-show-$uniqueToken.xml" -> MockResponse()
                    .setResponseCode(200)
                    .setHeader("Content-Type", "application/rss+xml")
                    .setBody(rssXml)
                else -> audioResponse(audio)
            }
        }
        val fav1 = station(server).copy(name = "$uniqueToken Alpha FM")
        val fav2 = station(server).copy(name = "$uniqueToken Beta FM")
        val searchCounts = java.util.concurrent.CopyOnWriteArrayList<Pair<String, Int>>()
        val childUpdates = java.util.concurrent.CopyOnWriteArrayList<Pair<String, Int>>()
        val listener = object : MediaBrowser.Listener {
            override fun onSearchResultChanged(
                browser: MediaBrowser,
                query: String,
                itemCount: Int,
                params: androidx.media3.session.MediaLibraryService.LibraryParams?,
            ) {
                searchCounts += query to itemCount
            }

            override fun onChildrenChanged(
                browser: MediaBrowser,
                parentId: String,
                itemCount: Int,
                params: androidx.media3.session.MediaLibraryService.LibraryParams?,
            ) {
                childUpdates += parentId to itemCount
            }
        }
        withBrowserSuspend(listener) { browser ->
            try {
                // Subscribe to Home, Library, and Podcasts so notifyChildrenChanged fires.
                assertEquals(SessionResult.RESULT_SUCCESS, browser.subscribe(MediaIds.PRESETS, null).await().resultCode)
                assertEquals(SessionResult.RESULT_SUCCESS, browser.subscribe(MediaIds.PLAYLISTS, null).await().resultCode)
                assertEquals(SessionResult.RESULT_SUCCESS, browser.subscribe(MediaIds.PODCASTS, null).await().resultCode)

                app.container.stations.setFavorite(fav1, true)
                app.container.stations.setFavorite(fav2, true)
                app.container.podcasts.followByRssUrl(feedUrl)

                // Wait for live update notifications with non-zero counts (even with 0 car presets,
                // Home falls back to favorites so itemCount must be > 0).
                withTimeout(5_000) {
                    while (
                        childUpdates.none { it.first == MediaIds.PRESETS && it.second >= 2 } ||
                        childUpdates.none { it.first == MediaIds.PLAYLISTS && it.second >= 1 } ||
                        childUpdates.none { it.first == MediaIds.PODCASTS && it.second >= 1 }
                    ) {
                        delay(25)
                    }
                }

                // Search returns both grouped Stations and Podcasts; count matches total across pages.
                val searchRes = browser.search(uniqueToken, null).await()
                assertEquals(SessionResult.RESULT_SUCCESS, searchRes.resultCode)
                withTimeout(5_000) { while (searchCounts.none { it.first == uniqueToken }) delay(25) }
                val reportedCount = searchCounts.last { it.first == uniqueToken }.second
                assertTrue("Expected >= 3 results (2 stations + 1 podcast), got $reportedCount", reportedCount >= 3)

                val page0 = browser.getSearchResult(uniqueToken, 0, 2, null).await().value.orEmpty()
                val page1 = browser.getSearchResult(uniqueToken, 1, 2, null).await().value.orEmpty()
                val all = page0 + page1
                assertEquals(reportedCount, all.size)
                assertTrue(
                    "Expected Stations group",
                    all.any {
                        it.mediaId == MediaIds.station(fav1.id) &&
                            it.mediaMetadata.extras?.getString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE) == "Stations"
                    },
                )
                assertTrue(
                    "Expected Podcasts group",
                    all.any {
                        it.mediaId == MediaIds.podcastShow(feedUrl) &&
                            it.mediaMetadata.extras?.getString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE) == "Podcasts"
                    },
                )
            } finally {
                app.container.stations.setFavorite(fav1, false)
                app.container.stations.setFavorite(fav2, false)
                app.container.podcasts.unfollow(feedUrl)
            }
        }
    }

    @Test
    fun legacySessionAdvertisesSkipActionsWhileIdleAndLoadedAndStartsOnSkip() = withBrowser { browser ->
        withServer { server ->
            val audio = wav(seconds = 30)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = audioResponse(audio)
            }
            val s1 = station(server).copy(name = "Idle Skip One")
            val s2 = station(server).copy(name = "Idle Skip Two")
            val originalWheel = app.container.preferences.carPrefs.first().wheelStart
            var legacyBrowser: android.media.browse.MediaBrowser? = null
            try {
                app.container.stations.setFavorite(s1, true)
                app.container.stations.setFavorite(s2, true)
                app.container.preferences.setWheelStart(WheelStart.AllFavorites)
                browser.stop()
                browser.clearMediaItems()

                // Connect via the platform legacy MediaBrowser (same IPC path as Android Auto / Bluetooth).
                val connected = kotlinx.coroutines.CompletableDeferred<android.media.session.MediaController>()
                val callback = object : android.media.browse.MediaBrowser.ConnectionCallback() {
                    override fun onConnected() {
                        val b = legacyBrowser ?: return
                        connected.complete(android.media.session.MediaController(app, b.sessionToken))
                    }
                }
                legacyBrowser = android.media.browse.MediaBrowser(
                    app,
                    ComponentName(app, RadioService::class.java),
                    callback,
                    null,
                ).also { it.connect() }
                val legacy = withTimeout(10_000) { connected.await() }

                // 1. While idle with an empty queue, platform PlaybackState must advertise BOTH skip actions.
                withTimeout(5_000) {
                    while (true) {
                        val actions = legacy.playbackState?.actions ?: 0L
                        val hasNext = (actions and android.media.session.PlaybackState.ACTION_SKIP_TO_NEXT) != 0L
                        val hasPrev = (actions and android.media.session.PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L
                        if (hasNext && hasPrev) break
                        delay(25)
                    }
                }

                // 2. Pressing Next via legacy transport controls starts playback from idle (re-entrancy safe).
                legacy.transportControls.skipToNext()
                legacy.transportControls.skipToNext()
                awaitPlaying(browser)
                assertTrue(browser.currentMediaItem?.mediaId in setOf(MediaIds.station(s1.id), MediaIds.station(s2.id)))

                // 3. While playing a station, BOTH skip actions remain advertised (not masked by custom slots).
                withTimeout(5_000) {
                    while (true) {
                        val actions = legacy.playbackState?.actions ?: 0L
                        val hasNext = (actions and android.media.session.PlaybackState.ACTION_SKIP_TO_NEXT) != 0L
                        val hasPrev = (actions and android.media.session.PlaybackState.ACTION_SKIP_TO_PREVIOUS) != 0L
                        if (hasNext && hasPrev) break
                        delay(25)
                    }
                }

                // 4. Stopping returns to idle; Previous also starts playback from idle.
                browser.stop()
                browser.clearMediaItems()
                withTimeout(5_000) { while (browser.playbackState != androidx.media3.common.Player.STATE_IDLE) delay(25) }
                legacy.transportControls.skipToPrevious()
                awaitPlaying(browser)
            } finally {
                legacyBrowser?.disconnect()
                app.container.stations.setFavorite(s1, false)
                app.container.stations.setFavorite(s2, false)
                app.container.preferences.setWheelStart(originalWheel)
            }
        }
    }

    @Test
    fun carBrowseListsFollowFavoritesSortAndNotifyOnChange() {
        val changed = CopyOnWriteArrayList<String>()
        val listener = object : MediaBrowser.Listener {
            override fun onChildrenChanged(
                browser: MediaBrowser,
                parentId: String,
                itemCount: Int,
                params: LibraryParams?,
            ) {
                changed += parentId
            }
        }
        withBrowser(listener) { browser ->
            withServer { server ->
                val col = "SortCol_${UUID.randomUUID().toString().take(6)}"
                val sZ = station(server).copy(name = "Zulu FM")
                val sA = station(server).copy(name = "Alpha FM")
                val sM = station(server).copy(name = "Mike FM")
                val originalSort = app.container.preferences.favoritesPrefs.first().sort
                try {
                    app.container.stations.setFavorite(sZ, true, listOf(col))
                    delay(10)
                    app.container.stations.setFavorite(sA, true, listOf(col))
                    delay(10)
                    app.container.stations.setFavorite(sM, true, listOf(col))

                    // Subscribe to ALL_FAVORITES so onChildrenChanged notifications are delivered.
                    browser.subscribe(MediaIds.ALL_FAVORITES, null).await()

                    app.container.preferences.setFavoriteSort(FavoriteSort.Name)
                    withTimeout(5_000) {
                        while (MediaIds.ALL_FAVORITES !in changed) delay(25)
                    }
                    val byNameIds = browser.getChildren(MediaIds.playlist(col), 0, 20, null).await().value.orEmpty()
                        .mapNotNull { MediaIds.stationId(it.mediaId) }
                    assertEquals(listOf(sA.id, sM.id, sZ.id), byNameIds)

                    // Save custom order and switch sort to Custom.
                    changed.clear()
                    app.container.stations.saveFavoriteOrder(listOf(sM.id, sZ.id, sA.id))
                    app.container.preferences.setFavoriteSort(FavoriteSort.Custom)
                    withTimeout(5_000) {
                        while (MediaIds.ALL_FAVORITES !in changed) delay(25)
                    }
                    val byCustomIds = browser.getChildren(MediaIds.playlist(col), 0, 20, null).await().value.orEmpty()
                        .mapNotNull { MediaIds.stationId(it.mediaId) }
                    assertEquals(listOf(sM.id, sZ.id, sA.id), byCustomIds)
                } finally {
                    app.container.preferences.setFavoriteSort(originalSort)
                    app.container.stations.setFavorite(sZ, false)
                    app.container.stations.setFavorite(sA, false)
                    app.container.stations.setFavorite(sM, false)
                    app.container.stations.deleteGroup(col)
                }
            }
        }
    }

    @Test
    fun embeddedApicHandlesOversizedNonFrontNonTit2TalkClearAndLegacyMetadata() = withBrowser { browser ->
        withServer { server ->
            fun solidPng(color: Int): ByteArray {
                val bmp = createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
                return ByteArrayOutputStream().use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                    bmp.recycle()
                    out.toByteArray()
                }
            }
            fun apicPayload(pictureType: Int, data: ByteArray): ByteArray = ByteArrayOutputStream().apply {
                write(0x00)
                write("image/png".toByteArray(Charsets.US_ASCII))
                write(0)
                write(pictureType)
                write(0)
                write(data)
            }.toByteArray()
            fun id3WithApics(pts90k: Long, title: String?, artist: String?, apics: List<Pair<Int, ByteArray>>): ByteArray {
                val frames = ByteArrayOutputStream()
                val pts = ByteArrayOutputStream().apply {
                    write("com.apple.streaming.transportStreamTimestamp".toByteArray(Charsets.US_ASCII))
                    write(0)
                    write(ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(pts90k).array())
                }.toByteArray()
                writeId3Frame(frames, "PRIV", pts)
                if (title != null) writeId3Frame(frames, "TIT2", byteArrayOf(0x03) + title.toByteArray(Charsets.UTF_8))
                if (artist != null) writeId3Frame(frames, "TPE1", byteArrayOf(0x03) + artist.toByteArray(Charsets.UTF_8))
                apics.forEach { (type, data) -> writeId3Frame(frames, "APIC", apicPayload(type, data)) }
                val body = frames.toByteArray()
                return ByteArrayOutputStream().apply {
                    write("ID3".toByteArray(Charsets.US_ASCII))
                    write(byteArrayOf(0x04, 0x00, 0x00))
                    write(synchsafe(body.size))
                    write(body)
                }.toByteArray()
            }

            val backPng = solidPng(Color.GREEN)
            val frontPng = solidPng(Color.RED)
            val oversized = ByteArray(600 * 1024) { 0x42 }
            val stage = java.util.concurrent.atomic.AtomicInteger(0)
            val playlistCalls = java.util.concurrent.atomic.AtomicInteger(0)
            val logo = "http://127.0.0.1:${server.port}/logo.png"

            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val path = request.path.orEmpty()
                    if (path == "/apic-cases.m3u8") {
                        val seq = playlistCalls.getAndIncrement()
                        val body = buildString {
                            appendLine("#EXTM3U")
                            appendLine("#EXT-X-VERSION:3")
                            appendLine("#EXT-X-TARGETDURATION:1")
                            appendLine("#EXT-X-MEDIA-SEQUENCE:$seq")
                            repeat(4) { offset ->
                                appendLine("#EXTINF:1.0,")
                                appendLine("seg-${seq + offset}.aac")
                            }
                        }
                        return MockResponse().setHeader("Content-Type", "application/vnd.apple.mpegurl").setBody(body)
                    }
                    val idx = Regex("seg-(\\d+)\\.aac").find(path)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    val tag = when (stage.get()) {
                        0 -> id3WithApics(idx * 90_000L, "Oversized Song", "Artist", listOf(3 to oversized))
                        1 -> id3WithApics(idx * 90_000L, "Back Cover Song", "Artist", listOf(4 to backPng))
                        2 -> id3WithApics(idx * 90_000L, null, null, listOf(4 to backPng, 3 to frontPng))
                        else -> id3WithApics(idx * 90_000L, "", null, emptyList())
                    }
                    val seg = Buffer().write(tag)
                    repeat(43) { seg.write(ADTS_SILENT_FRAME) }
                    return MockResponse().setHeader("Content-Type", "audio/aac").setBody(seg)
                }
            }

            val originalPref = app.container.preferences.playbackPrefs.first().trackArtwork
            var legacyBrowser: android.media.browse.MediaBrowser? = null
            try {
                app.container.preferences.setTrackArtwork(false)
                val connected = kotlinx.coroutines.CompletableDeferred<android.media.session.MediaController>()
                legacyBrowser = android.media.browse.MediaBrowser(
                    app,
                    ComponentName(app, RadioService::class.java),
                    object : android.media.browse.MediaBrowser.ConnectionCallback() {
                        override fun onConnected() {
                            val b = legacyBrowser ?: return
                            connected.complete(android.media.session.MediaController(app, b.sessionToken))
                        }
                    },
                    null,
                ).also { it.connect() }
                val legacy = withTimeout(10_000) { connected.await() }

                val st = station(server).copy(
                    streamUrl = "http://127.0.0.1:${server.port}/apic-cases.m3u8",
                    faviconUrl = logo,
                    isHls = true,
                )
                browser.setMediaItem(st.toMediaItem(playable = true))
                browser.prepare()
                browser.play()
                awaitPlaying(browser)

                // Stage 0: >512 KB APIC is skipped.
                withTimeout(15_000) {
                    while (browser.mediaMetadata.title?.toString() != "Oversized Song") delay(25)
                }
                assertNull(browser.mediaMetadata.artworkData)

                // Stage 1: Non-front-cover (type 4) is accepted when no front cover is present.
                stage.set(1)
                withTimeout(15_000) {
                    while (browser.mediaMetadata.title?.toString() != "Back Cover Song" ||
                        !browser.mediaMetadata.artworkData.contentEquals(backPng)
                    ) delay(25)
                }

                // Stage 2: Non-TIT2 packet with both back + front covers updates to front cover,
                // AND legacy MediaMetadata (Android Auto) gets the bitmap without a stale station URI.
                stage.set(2)
                withTimeout(15_000) {
                    while (!browser.mediaMetadata.artworkData.contentEquals(frontPng)) delay(25)
                }
                assertNull(browser.mediaMetadata.artworkUri)
                withTimeout(5_000) {
                    while (legacy.metadata?.getBitmap(PlatformMediaMetadata.METADATA_KEY_ALBUM_ART) == null ||
                        legacy.metadata?.getString(PlatformMediaMetadata.METADATA_KEY_ALBUM_ART_URI) != null
                    ) delay(25)
                }

                // Stage 3: Talk segment (blank TIT2) clears song and APIC cover.
                stage.set(3)
                withTimeout(15_000) {
                    while (browser.mediaMetadata.title != null || browser.mediaMetadata.artworkData != null) delay(25)
                }
            } finally {
                legacyBrowser?.disconnect()
                app.container.preferences.setTrackArtwork(originalPref)
            }
        }
    }

    @Test
    fun unpreparedPreloadedPodcastPreservesSavedProgressWhenReplacedByRadio() = withBrowser { browser ->
        withServer { server ->
            val audio = wav(seconds = 30)
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = audioResponse(audio)
            }
            val base = "http://127.0.0.1:${server.port}"
            val epId = "preload-ep-${UUID.randomUUID().toString().take(6)}"
            val episode = PodcastEpisodePlayback(
                feedUrl = "$base/preload-pod.xml",
                episodeId = epId,
                title = "Preload Resume Episode",
                showTitle = "Preload Show",
                audioUrl = "$base/preload-ep.wav",
                durationMs = 30_000L,
            )
            val radio = station(server).copy(name = "Replacement Radio")

            app.container.podcasts.saveProgress(episode, positionMs = 12_000L, durationMs = 30_000L, completed = false)

            // Queue the podcast without prepare() or play() — identical to preloadCarQueue().
            browser.stop()
            browser.clearMediaItems()
            browser.setMediaItems(listOf(episode.toMediaItem(playable = true)), 0, 12_000L)
            delay(300)
            assertFalse(browser.isPlaying)
            assertEquals(androidx.media3.common.Player.STATE_IDLE, browser.playbackState)
            assertEquals(0, server.requestCount)

            // Switch to a radio station instead of playing the preloaded podcast.
            browser.setMediaItem(radio.toMediaItem(playable = true))
            browser.prepare()
            browser.play()
            awaitPlaying(browser)
            delay(300)

            // The podcast's saved 12s progress must remain intact, not be overwritten with 0.
            val progress = app.container.podcasts.recentProgress.first()
                .firstOrNull { it.feedUrl == episode.feedUrl && it.episodeId == epId }
            assertNotNull("Expected saved podcast progress to exist", progress)
            assertEquals(12_000L, progress!!.positionMs)
        }
    }

    private fun withServerBlocking(test: suspend (MockWebServer) -> Unit) = runBlocking {
        withServer(test)
    }

    private suspend fun withBrowserSuspend(
        listener: MediaBrowser.Listener = object : MediaBrowser.Listener {},
        test: suspend (MediaBrowser) -> Unit,
    ) = withContext(Dispatchers.Main) {
        val browser = MediaBrowser.Builder(app, token).setListener(listener).buildAsync().await()
        try {
            browser.pause()
            browser.clearMediaItems()
            test(browser)
        } finally {
            browser.pause()
            browser.clearMediaItems()
            browser.release()
        }
    }

    private suspend fun withServer(test: suspend (MockWebServer) -> Unit) {
        val server = withContext(Dispatchers.IO) { MockWebServer().apply { start(java.net.InetAddress.getByName("127.0.0.1"), 0) } }
        try {
            test(server)
        } finally {
            withContext(Dispatchers.IO) { server.close() }
        }
    }

    private fun withBrowser(
        listener: MediaBrowser.Listener = object : MediaBrowser.Listener {},
        test: suspend (MediaBrowser) -> Unit,
    ) = runBlocking {
        withContext(Dispatchers.Main) {
            val browser = MediaBrowser.Builder(app, token).setListener(listener).buildAsync().await()
            try {
                browser.pause()
                browser.clearMediaItems()
                test(browser)
            } finally {
                browser.pause()
                browser.clearMediaItems()
                browser.release()
            }
        }
    }

    private suspend fun awaitPlaying(browser: MediaBrowser) = withTimeout(20_000) {
        while (!browser.isPlaying) delay(25)
    }

    private fun station(server: MockWebServer) = Station(
        id = "custom:instrumented-${UUID.randomUUID()}",
        name = "Test station",
        streamUrl = "http://127.0.0.1:${server.port}/stream.wav",
        isCustom = true,
    )

    private fun audioResponse(audio: ByteArray) =
        MockResponse().setHeader("Content-Type", "audio/wav").setBody(Buffer().write(audio))

    /** Interleaves one ICY metadata block after the first [ICY_METAINT] bytes, then empty blocks. */
    private fun icyStream(audio: ByteArray, metadata: String): ByteArray =
        icyStreamBlocks(audio, mapOf(0 to metadata))

    /** Interleaves ICY metadata blocks at 0-based [ICY_METAINT] boundaries. */
    private fun icyStreamBlocks(audio: ByteArray, metadataByBlock: Map<Int, String>): ByteArray {
        val interval = ICY_METAINT.toInt()
        val out = java.io.ByteArrayOutputStream()
        var offset = 0
        var blockIndex = 0
        while (offset < audio.size) {
            val n = minOf(interval, audio.size - offset)
            out.write(audio, offset, n)
            offset += n
            if (n < interval) break
            val metadata = metadataByBlock[blockIndex++]
            if (metadata != null) {
                val meta = metadata.toByteArray(Charsets.UTF_8)
                val blocks = (meta.size + 15) / 16
                out.write(blocks)
                out.write(meta.copyOf(blocks * 16))
            } else {
                out.write(0)
            }
        }
        return out.toByteArray()
    }

    /** Builds an ID3v2.4 tag with HLS transport timestamp plus optional TIT2 and TPE1 frames. */
    private fun id3Tag(pts90k: Long, title: String?, artist: String?): ByteArray {
        val frames = java.io.ByteArrayOutputStream()
        val privPayload = java.io.ByteArrayOutputStream().apply {
            write("com.apple.streaming.transportStreamTimestamp".toByteArray(Charsets.US_ASCII))
            write(0)
            write(ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(pts90k).array())
        }.toByteArray()
        writeId3Frame(frames, "PRIV", privPayload)
        if (title != null) {
            writeId3Frame(frames, "TIT2", byteArrayOf(0x03) + title.toByteArray(Charsets.UTF_8))
        }
        if (artist != null) {
            writeId3Frame(frames, "TPE1", byteArrayOf(0x03) + artist.toByteArray(Charsets.UTF_8))
        }
        val body = frames.toByteArray()
        return java.io.ByteArrayOutputStream().apply {
            write("ID3".toByteArray(Charsets.US_ASCII))
            write(byteArrayOf(0x04, 0x00, 0x00))
            write(synchsafe(body.size))
            write(body)
        }.toByteArray()
    }

    /** Builds an ID3v2.4 tag with HLS transport timestamp plus custom TXXX and PRIV frames. */
    private fun id3TagWithCustomFrames(
        pts90k: Long,
        txxx: List<Pair<String, String>> = emptyList(),
        priv: List<Pair<String, ByteArray>> = emptyList(),
    ): ByteArray {
        val frames = java.io.ByteArrayOutputStream()
        val ptsPayload = java.io.ByteArrayOutputStream().apply {
            write("com.apple.streaming.transportStreamTimestamp".toByteArray(Charsets.US_ASCII))
            write(0)
            write(ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(pts90k).array())
        }.toByteArray()
        writeId3Frame(frames, "PRIV", ptsPayload)
        for ((desc, value) in txxx) {
            val payload = java.io.ByteArrayOutputStream().apply {
                write(0x03) // UTF-8
                write(desc.toByteArray(Charsets.UTF_8))
                write(0)
                write(value.toByteArray(Charsets.UTF_8))
            }.toByteArray()
            writeId3Frame(frames, "TXXX", payload)
        }
        for ((owner, data) in priv) {
            val payload = java.io.ByteArrayOutputStream().apply {
                write(owner.toByteArray(Charsets.ISO_8859_1))
                write(0)
                write(data)
            }.toByteArray()
            writeId3Frame(frames, "PRIV", payload)
        }
        val body = frames.toByteArray()
        return java.io.ByteArrayOutputStream().apply {
            write("ID3".toByteArray(Charsets.US_ASCII))
            write(byteArrayOf(0x04, 0x00, 0x00))
            write(synchsafe(body.size))
            write(body)
        }.toByteArray()
    }

    private fun writeId3Frame(out: java.io.ByteArrayOutputStream, id: String, payload: ByteArray) {
        out.write(id.toByteArray(Charsets.US_ASCII))
        out.write(synchsafe(payload.size))
        out.write(byteArrayOf(0x00, 0x00))
        out.write(payload)
    }

    private fun synchsafe(value: Int): ByteArray = byteArrayOf(
        ((value shr 21) and 0x7F).toByte(),
        ((value shr 14) and 0x7F).toByte(),
        ((value shr 7) and 0x7F).toByte(),
        (value and 0x7F).toByte(),
    )

    private companion object {
        const val ICY_METAINT = "16000"
        const val CONTENT_STYLE_PLAYABLE_HINT = "android.media.browse.CONTENT_STYLE_PLAYABLE_HINT"
        // One ADTS AAC-LC silent frame at 44.1 kHz (~23.22 ms).
        val ADTS_SILENT_FRAME = byteArrayOf(
            0xff.toByte(), 0xf1.toByte(), 0x50, 0x40, 0x01, 0x7f, 0xfc.toByte(), 0x01, 0x18, 0x20, 0x07,
        )
    }

    private fun wav(seconds: Int = 30): ByteArray {
        val bytes = 8_000 * 2 * seconds
        return ByteBuffer.allocate(44 + bytes).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36 + bytes).put("WAVEfmt ".toByteArray())
            .putInt(16).putShort(1).putShort(1).putInt(8_000).putInt(16_000)
            .putShort(2).putShort(16).put("data".toByteArray()).putInt(bytes).array()
    }
}
