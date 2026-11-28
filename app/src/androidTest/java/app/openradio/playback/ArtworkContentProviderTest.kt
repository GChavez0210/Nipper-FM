package app.openradio.playback

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSourceBitmapLoader
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.test.platform.app.InstrumentationRegistry
import app.openradio.data.StationLogoStorage
import app.openradio.domain.PodcastEpisodePlayback
import app.openradio.domain.Station
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.util.Base64
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

@OptIn(UnstableApi::class)
class ArtworkContentProviderTest {

    @Test
    fun defaultLogoAndLocalCustomLogoServeViaContentProviderAndFallbackOnHttpError() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = context.contentResolver

        // 1. Default Nipper FM logo URI serves a valid PNG via ContentResolver.
        val defaultUri = ArtworkContentProvider.defaultLogoUri()
        assertEquals("image/png", resolver.getType(defaultUri))
        val defaultBitmap = resolver.openInputStream(defaultUri)?.use { BitmapFactory.decodeStream(it) }
        assertNotNull("Expected bundled nipper_fm_logo PNG", defaultBitmap)
        assertTrue(defaultBitmap!!.width > 0 && defaultBitmap.height > 0)

        // 2. Station without favicon & podcast without artwork use the Nipper logo content:// URI,
        //    while round-tripping back to null domain URLs.
        val bareStation = Station("st-bare", "Bare FM", "https://bare.example/stream")
        val stationItem = bareStation.toMediaItem(playable = false)
        assertEquals(defaultUri, stationItem.mediaMetadata.artworkUri)
        assertNull(stationItem.toStation()?.faviconUrl)
        assertNull(stationItem.toStation()?.customLogoUrl)

        val bareEpisode = PodcastEpisodePlayback(
            feedUrl = "https://pod.example/rss.xml",
            episodeId = "ep-1",
            title = "Pilot",
            showTitle = "Test Show",
            author = "Host",
            audioUrl = "https://pod.example/ep1.mp3",
            artworkUrl = null,
            durationMs = 60_000L,
        )
        val epItem = bareEpisode.toMediaItem(playable = true)
        assertEquals(defaultUri, epItem.mediaMetadata.artworkUri)
        assertNull(epItem.toPodcastEpisode()?.artworkUrl)

        // 3. Picked local custom station logo is exposed as content://<pkg>.artwork/logo/<name>
        //    so Android Auto, notifications, and the lock screen can load it across processes.
        val storage = StationLogoStorage(context.filesDir)
        val tinyBmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val pngBytes = ByteArrayOutputStream().use { out ->
            tinyBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
        tinyBmp.recycle()
        val dataUri = "data:image/png;base64," + Base64.getEncoder().encodeToString(pngBytes)
        val localFileUri = storage.restoreFromBackup("st-local-art", null, dataUri)!!
        try {
            val localStation = bareStation.copy(id = "st-local-art", customLogoUrl = localFileUri)
            val externalUri = localStation.toMediaItem(playable = false).mediaMetadata.artworkUri!!
            assertTrue("Expected content:// logo URI, got $externalUri", externalUri.toString().contains(".artwork/logo/"))
            assertEquals("image/png", resolver.getType(externalUri))
            val decodedLocal = resolver.openInputStream(externalUri)?.use { BitmapFactory.decodeStream(it) }
            assertNotNull(decodedLocal)
            assertEquals(16, decodedLocal!!.width)
            assertEquals(16, decodedLocal.height)

            // Reject path traversal & write mode.
            try {
                resolver.openInputStream(Uri.parse("content://${ArtworkContentProvider.authority}/logo/..%2Fsecret"))
                fail("Expected traversal URI to fail")
            } catch (_: FileNotFoundException) {
                // expected
            }
            try {
                resolver.openOutputStream(defaultUri)
                fail("Expected write mode to be rejected")
            } catch (_: SecurityException) {
                // expected
            }
        } finally {
            storage.deleteIfManaged(localFileUri)
        }

        // 4. FallbackArtworkBitmapLoader returns the Nipper logo when metadata has no artwork
        //    AND when a remote artwork URL returns HTTP 404.
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(404))
        server.start()
        try {
            val loader = FallbackArtworkBitmapLoader(
                context,
                DataSourceBitmapLoader.Builder(context)
                    .setDataSourceFactory(DefaultDataSource.Factory(context, DefaultHttpDataSource.Factory()))
                    .build(),
            )
            val emptyResult = loader.loadBitmapFromMetadata(MediaMetadata.Builder().build()).get()
            assertEquals(defaultBitmap.width, emptyResult.width)
            assertEquals(defaultBitmap.height, emptyResult.height)

            val failedRemote = loader.loadBitmap(Uri.parse(server.url("/missing.png").toString())).get()
            assertEquals(defaultBitmap.width, failedRemote.width)
            assertEquals(defaultBitmap.height, failedRemote.height)
        } finally {
            server.shutdown()
        }
    }
}
