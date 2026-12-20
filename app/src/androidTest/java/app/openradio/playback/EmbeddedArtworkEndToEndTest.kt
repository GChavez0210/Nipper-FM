package app.openradio.playback

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.openradio.RadioApp
import app.openradio.data.remote.TrackArtworkClient
import app.openradio.domain.Station
import app.openradio.ui.components.TrackCover
import app.openradio.ui.components.decodeEmbeddedArtwork
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Embedded ID3 APIC cover art, end to end: an HLS station sends a cover inside its timed ID3 tags;
 * ExoPlayer parses it, RadioService and the session pass it on, PlaybackConnection exposes it to
 * the UI, and TrackCover (with the same arguments as the mini player) draws it on screen. The next
 * song has no cover, so the screen must fall back to the iTunes match.
 */
class EmbeddedArtworkEndToEndTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as RadioApp

    @Test
    fun embeddedCoverReachesTheScreenAndTheNextSongFallsBackToITunes() = runBlocking {
        val server = withContext(Dispatchers.IO) {
            MockWebServer().apply { start(java.net.InetAddress.getByName("127.0.0.1"), 0) }
        }
        val base = "http://127.0.0.1:${server.port}"
        val embeddedPng = solidPng(Color.RED, 64)
        val itunesPng = solidPng(Color.BLUE, 64)
        val lookups = AtomicInteger(0)
        val lookupTerms = java.util.concurrent.CopyOnWriteArrayList<String>()
        val playlist = buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-VERSION:3")
            appendLine("#EXT-X-TARGETDURATION:1")
            appendLine("#EXT-X-MEDIA-SEQUENCE:0")
            repeat(SEGMENTS) { index ->
                appendLine("#EXTINF:1.0,")
                appendLine("segment-$index.aac")
            }
            appendLine("#EXT-X-ENDLIST")
        }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path == "/apic.m3u8" ->
                        MockResponse().setHeader("Content-Type", "application/vnd.apple.mpegurl").setBody(playlist)
                    path.startsWith("/itunes") -> {
                        lookups.incrementAndGet()
                        lookupTerms += request.requestUrl?.queryParameter("term").orEmpty()
                        // Matches either song, so a lookup made while the embedded cover shows would win the race.
                        val term = request.requestUrl?.queryParameter("term").orEmpty()
                        val (artist, song) = if (term.contains("Song B")) "Artist B" to "Song B" else "Artist A" to "Song A"
                        MockResponse().setBody(
                            """{"results":[{"artistName":"$artist","trackName":"$song","artworkUrl100":"$base/art/100x100bb.png"}]}""",
                        )
                    }
                    path.startsWith("/art/") ->
                        MockResponse().setHeader("Content-Type", "image/png").setBody(Buffer().write(itunesPng))
                    else -> {
                        val idx = Regex("segment-(\\d+)\\.aac").find(path)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                        val tag = if (idx < SONG_A_SEGMENTS) {
                            id3Tag(idx * 90_000L, "Song A", "Artist A", apicPng = embeddedPng)
                        } else {
                            id3Tag(idx * 90_000L, "Song B", "Artist B", apicPng = null)
                        }
                        val seg = Buffer().write(tag)
                        repeat(43) { seg.write(ADTS_SILENT_FRAME) }
                        MockResponse().setHeader("Content-Type", "audio/aac").setBody(seg)
                    }
                }
            }
        }

        val originalClient = app.container.artworkClient
        val originalPref = app.container.preferences.playbackPrefs.first().trackArtwork
        val playback = app.container.playback
        val coverOnScreen = AtomicReference<Offset?>(null)
        val station = Station(
            id = "custom:apic-${UUID.randomUUID()}",
            name = "APIC station",
            streamUrl = "$base/apic.m3u8",
            isHls = true,
            isCustom = true,
        )
        var activity: ComponentActivity? = null
        var recorder: kotlinx.coroutines.Job? = null
        var sessionWatcher: androidx.media3.session.MediaController? = null
        var history: List<String> = emptyList()
        try {
            app.container.artworkClient = TrackArtworkClient(app.container.httpClient, "$base/itunes")
            app.container.preferences.setTrackArtwork(true)
            delay(150)

            // The screen: TrackCover fed exactly as the mini player feeds it (AppRoot).
            activity = showCover(playback, station, coverOnScreen)

            // Record every distinct UI state and session metadata change for failure messages.
            val uiHistory = java.util.concurrent.CopyOnWriteArrayList<String>()
            recorder = launch(Dispatchers.Main) {
                playback.state.collect { s ->
                    val line = "ui song=${s.trackSong} bytes=${s.trackArtwork?.bytes?.size} url=${s.trackArtworkUrl}"
                    if (uiHistory.lastOrNull() != line) uiHistory += line
                }
            }
            sessionWatcher = withContext(Dispatchers.Main) { watchSession(uiHistory) }
            history = uiHistory

            withContext(Dispatchers.Main) {
                playback.connect()
                playback.play(station)
            }

            // 1. Song A: the embedded cover reaches the UI state, untouched, with no URL and no lookup.
            val songA = try {
                withTimeout(20_000) {
                    playback.state.first { it.trackSong == "Song A" && it.trackArtwork != null }
                }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                val s = playback.state.value
                val session = withContext(Dispatchers.Main) { sessionArtworkSummary() }
                throw AssertionError(
                    "Song A cover never reached the UI. ui: status=${s.status} song=${s.trackSong} " +
                        "artist=${s.trackArtist} bytes=${s.trackArtwork?.bytes?.size} url=${s.trackArtworkUrl}; $session\n" +
                        "lookups=${lookupTerms}\nhistory:\n" + history.joinToString("\n") +
                        "\ntimed metadata log:\n" + app.container.errorLog.entries()
                            .filter { it.stationId == station.id }
                            .joinToString("\n") { "${it.event}: ${it.detail}" },
                    e,
                )
            }
            assertEquals("Artist A", songA.trackArtist)
            assertArrayEquals(embeddedPng, songA.trackArtwork!!.bytes)
            assertNull("Embedded art must win over any URL", songA.trackArtworkUrl)
            assertEquals("No iTunes lookup while the stream sends its own cover", 0, lookups.get())
            val decoded = decodeEmbeddedArtwork(songA.trackArtwork!!.bytes)
            assertNotNull("The cover the UI receives must decode", decoded)
            assertEquals(64, decoded!!.width)

            // 2. ...and is drawn on screen.
            awaitCoverColor(coverOnScreen, "embedded red cover") { isRed(it) }
            assertEquals(0, lookups.get())

            // 3. Song B has no APIC: the old cover clears and the iTunes match takes over.
            val songB = withTimeout(30_000) {
                playback.state.first { it.trackSong == "Song B" && it.trackArtworkUrl != null }
            }
            assertNull("Song A's cover must not stick to Song B", songB.trackArtwork)
            assertEquals("$base/art/600x600bb.png", songB.trackArtworkUrl)
            assertEquals(listOf(true), lookupTerms.map { it.contains("Song B") })
            awaitCoverColor(coverOnScreen, "iTunes blue cover") { isBlue(it) }
        } finally {
            recorder?.cancel()
            withContext(Dispatchers.Main) { sessionWatcher?.release() }
            withContext(Dispatchers.Main) { playback.pauseIfPlaying() }
            app.container.artworkClient = originalClient
            app.container.preferences.setTrackArtwork(originalPref)
            activity?.let { a -> instrumentation.runOnMainSync { a.finish() } }
            withContext(Dispatchers.IO) { server.close() }
        }
    }

    /** Logs each session metadata change into [into], to tell a player/session gap from a UI gap. */
    private suspend fun watchSession(into: MutableList<String>): androidx.media3.session.MediaController {
        val token = androidx.media3.session.SessionToken(
            app,
            android.content.ComponentName(app, RadioService::class.java),
        )
        val controller = androidx.media3.session.MediaController.Builder(app, token).buildAsync().await()
        controller.addListener(object : androidx.media3.common.Player.Listener {
            override fun onMediaMetadataChanged(m: androidx.media3.common.MediaMetadata) {
                into += "session title=${m.title} artworkData=${m.artworkData?.size} artworkUri=${m.artworkUri}"
            }
        })
        return controller
    }

    /** What a separate session controller sees, to tell a player/session gap from a UI gap. */
    private suspend fun sessionArtworkSummary(): String {
        val token = androidx.media3.session.SessionToken(
            app,
            android.content.ComponentName(app, RadioService::class.java),
        )
        val c = androidx.media3.session.MediaController.Builder(app, token).buildAsync()
        return try {
            val controller = c.await()
            val m = controller.mediaMetadata
            "session: playing=${controller.isPlaying} title=${m.title} artist=${m.artist} " +
                "artworkData=${m.artworkData?.size} artworkUri=${m.artworkUri}"
        } catch (t: Throwable) {
            "session: unavailable ($t)"
        } finally {
            androidx.media3.session.MediaController.releaseFuture(c)
        }
    }

    private fun showCover(
        playback: PlaybackConnection,
        station: Station,
        coverOnScreen: AtomicReference<Offset?>,
    ): ComponentActivity {
        val automation = instrumentation.uiAutomation
        automation.executeShellCommand("input keyevent KEYCODE_WAKEUP").close()
        automation.executeShellCommand("wm dismiss-keyguard").close()
        automation.executeShellCommand("cmd statusbar collapse").close()
        val activity = instrumentation.startActivitySync(
            Intent(instrumentation.targetContext, ComponentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as ComponentActivity
        instrumentation.runOnMainSync {
            if (Build.VERSION.SDK_INT >= 27) {
                activity.setShowWhenLocked(true)
                activity.setTurnScreenOn(true)
            }
            activity.setContent {
                val ui by playback.state.collectAsState()
                Box(Modifier.safeDrawingPadding()) {
                    TrackCover(
                        station = station,
                        artworkUrl = ui.trackArtworkUrl.takeIf { ui.trackTitle != null },
                        artworkBytes = ui.trackArtwork?.bytes.takeIf { ui.trackTitle != null },
                        modifier = Modifier
                            .size(COVER_DP.dp)
                            .onGloballyPositioned { c ->
                                val p = c.positionOnScreen()
                                coverOnScreen.set(Offset(p.x + c.size.width / 2f, p.y + c.size.height / 2f))
                            },
                    )
                }
            }
        }
        return activity
    }

    /** Polls real screenshots until the pixel at the cover's center matches. */
    private suspend fun awaitCoverColor(
        center: AtomicReference<Offset?>,
        label: String,
        matches: (Int) -> Boolean,
    ) {
        var last = 0
        try {
            withTimeout(15_000) {
                while (true) {
                    val c = center.get()
                    val shot = withContext(Dispatchers.IO) { instrumentation.uiAutomation.takeScreenshot() }
                    if (c != null && shot != null) {
                        last = shot.getPixel(c.x.toInt(), c.y.toInt())
                        shot.recycle()
                        if (matches(last)) return@withTimeout
                    }
                    delay(100)
                }
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("Expected $label on screen; center pixel was #${Integer.toHexString(last)}", e)
        }
        assertTrue(matches(last))
    }

    private fun isRed(c: Int) = Color.red(c) > 200 && Color.green(c) < 60 && Color.blue(c) < 60
    private fun isBlue(c: Int) = Color.blue(c) > 200 && Color.red(c) < 60 && Color.green(c) < 60

    private fun solidPng(color: Int, px: Int): ByteArray {
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        return ByteArrayOutputStream().use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
    }

    /** ID3v2.4 tag for packed-audio HLS: transport timestamp, TIT2, TPE1 and an optional APIC cover. */
    private fun id3Tag(pts90k: Long, title: String, artist: String, apicPng: ByteArray?): ByteArray {
        val frames = ByteArrayOutputStream()
        val pts = ByteArrayOutputStream().apply {
            write("com.apple.streaming.transportStreamTimestamp".toByteArray(Charsets.US_ASCII))
            write(0)
            write(ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(pts90k).array())
        }.toByteArray()
        writeFrame(frames, "PRIV", pts)
        writeFrame(frames, "TIT2", byteArrayOf(0x03) + title.toByteArray(Charsets.UTF_8))
        writeFrame(frames, "TPE1", byteArrayOf(0x03) + artist.toByteArray(Charsets.UTF_8))
        if (apicPng != null) {
            val apic = ByteArrayOutputStream().apply {
                write(0x00) // ISO-8859-1 description
                write("image/png".toByteArray(Charsets.US_ASCII))
                write(0)
                write(0x03) // front cover
                write(0) // empty description
                write(apicPng)
            }.toByteArray()
            writeFrame(frames, "APIC", apic)
        }
        val body = frames.toByteArray()
        return ByteArrayOutputStream().apply {
            write("ID3".toByteArray(Charsets.US_ASCII))
            write(byteArrayOf(0x04, 0x00, 0x00))
            write(synchsafe(body.size))
            write(body)
        }.toByteArray()
    }

    private fun writeFrame(out: ByteArrayOutputStream, id: String, payload: ByteArray) {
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
        const val SEGMENTS = 20
        const val SONG_A_SEGMENTS = 8
        const val COVER_DP = 160

        // One ADTS AAC-LC silent frame at 44.1 kHz (~23.22 ms); 43 frames ≈ 1 s per segment.
        val ADTS_SILENT_FRAME = byteArrayOf(
            0xff.toByte(), 0xf1.toByte(), 0x50, 0x40, 0x01, 0x7f, 0xfc.toByte(), 0x01, 0x18, 0x20, 0x07,
        )
    }
}
