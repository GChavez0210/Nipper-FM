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

        // 1b. Android Auto tab icons and Hi-Fi mood/country/playlist/action tiles render valid PNGs.
        for (uri in listOf(
            ArtworkContentProvider.tabIconUri("home"),
            ArtworkContentProvider.tabIconUri("podcasts"),
            ArtworkContentProvider.moodTileUri("downtempo"),
            ArtworkContentProvider.countryTileUri("US"),
            ArtworkContentProvider.playlistTileUri("Commute"),
            ArtworkContentProvider.actionTileUri("surprise"),
        )) {
            assertEquals("image/png", resolver.getType(uri))
            val bmp = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
            assertNotNull("Expected PNG for $uri", bmp)
            assertTrue(bmp!!.width > 0 && bmp.height > 0)
        }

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

    @Test
    fun carArtworkDimensionsAlphaValidationDiskCacheAndConcurrency() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val resolver = context.contentResolver
        val cacheDir = java.io.File(context.cacheDir, "car_art_v2")
        cacheDir.deleteRecursively()

        // 1. Default mascot fallback card is 512x512 opaque PNG cached under cacheDir/car_art_v2.
        val defaultUri = ArtworkContentProvider.defaultLogoUri()
        val defaultBmp = requireNotNull(resolver.openInputStream(defaultUri)?.use { BitmapFactory.decodeStream(it) })
        assertEquals(512, defaultBmp.width)
        assertEquals(512, defaultBmp.height)
        assertEquals(255, android.graphics.Color.alpha(defaultBmp.getPixel(0, 0)))
        assertTrue(java.io.File(cacheDir, "nipper_fm_default_card.png").isFile)

        // 2. All 4 root tab icons are 128x128 transparent monochrome white PNGs.
        for (tab in listOf("home", "library", "podcasts", "explore")) {
            val uri = ArtworkContentProvider.tabIconUri(tab)
            assertEquals("image/png", resolver.getType(uri))
            val bmp = requireNotNull(resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) })
            assertEquals("Tab $tab width", 128, bmp.width)
            assertEquals("Tab $tab height", 128, bmp.height)
            assertEquals("Tab $tab corner must be transparent", 0, android.graphics.Color.alpha(bmp.getPixel(0, 0)))
            var opaquePixels = 0
            for (y in 0 until bmp.height) {
                for (x in 0 until bmp.width) {
                    val px = bmp.getPixel(x, y)
                    val a = android.graphics.Color.alpha(px)
                    if (a > 0) {
                        opaquePixels++
                        assertEquals("Tab $tab must be monochrome white R", 255, android.graphics.Color.red(px))
                        assertEquals("Tab $tab must be monochrome white G", 255, android.graphics.Color.green(px))
                        assertEquals("Tab $tab must be monochrome white B", 255, android.graphics.Color.blue(px))
                    }
                }
            }
            assertTrue("Tab $tab should draw visible strokes", opaquePixels > 100)
            assertTrue(java.io.File(cacheDir, "icon_$tab.png").isFile)
        }

        // 3. Generated tiles are 512x512 opaque PNGs cached on disk and reused on subsequent reads.
        val tileUris = listOf(
            ArtworkContentProvider.moodTileUri("downtempo") to "tile_mood_downtempo.png",
            ArtworkContentProvider.genreTileUri("jazz") to "tile_genre_jazz.png",
            ArtworkContentProvider.countryTileUri("MX") to "tile_country_mx.png",
            ArtworkContentProvider.playlistTileUri("all_favorites") to "tile_playlist_all_favorites.png",
            ArtworkContentProvider.actionTileUri("surprise") to "tile_action_surprise.png",
        )
        for ((uri, fileName) in tileUris) {
            val bmp = requireNotNull(resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) })
            assertEquals(512, bmp.width)
            assertEquals(512, bmp.height)
            assertEquals(255, android.graphics.Color.alpha(bmp.getPixel(0, 0)))
            val cached = java.io.File(cacheDir, fileName)
            assertTrue("Expected cache file $fileName", cached.isFile && cached.length() > 0L)
            val mtime = cached.lastModified()
            val bmp2 = requireNotNull(resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) })
            assertEquals(512, bmp2.width)
            assertEquals("Expected disk cache hit without rewriting $fileName", mtime, cached.lastModified())
        }

        // 4. Reject invalid tile kinds, invalid keys, and unknown paths.
        val auth = ArtworkContentProvider.authority
        for (bad in listOf(
            "content://$auth/tile/unknown/jazz",
            "content://$auth/tile/mood/bad\$key",
            "content://$auth/icon/../secret",
            "content://$auth/unknown",
        )) {
            val uri = Uri.parse(bad)
            assertNull("Expected null MIME type for $bad", resolver.getType(uri))
            try {
                resolver.openInputStream(uri)?.close()
                fail("Expected FileNotFoundException for $bad")
            } catch (_: FileNotFoundException) {
                // expected
            }
        }

        // 5. Concurrent uncached requests all decode cleanly without file truncation or race.
        val concurrentUri = ArtworkContentProvider.genreTileUri("concurrent_test_tile")
        java.io.File(cacheDir, "tile_genre_concurrent_test_tile.png").delete()
        val pool = java.util.concurrent.Executors.newFixedThreadPool(8)
        try {
            val futures = (1..8).map {
                pool.submit<Bitmap?> {
                    resolver.openInputStream(concurrentUri)?.use { BitmapFactory.decodeStream(it) }
                }
            }
            for (f in futures) {
                val bmp = f.get(10, java.util.concurrent.TimeUnit.SECONDS)
                assertNotNull("Concurrent decode should succeed", bmp)
                assertEquals(512, bmp!!.width)
                assertEquals(512, bmp.height)
            }
        } finally {
            pool.shutdownNow()
        }
    }
}
