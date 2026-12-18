package app.openradio.data

import app.openradio.data.remote.TrackArtworkClient
import app.openradio.domain.TrackInfo
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrackArtworkClientTest {
    private val server = MockWebServer().apply { start() }
    private val client = TrackArtworkClient(OkHttpClient(), server.url("/search").toString())

    @After fun tearDown() = server.shutdown()

    @Test fun returnsMatchingArtworkAndCaches() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"resultCount":2,"results":[
                {"artistName":"Someone Else","trackName":"Volare","artworkUrl100":"https://a/x/100x100bb.jpg"},
                {"artistName":"Domenico Modugno","trackName":"Volare","artworkUrl100":"https://a/y/100x100bb.jpg","collectionName":"z"}]}""",
            ),
        )
        val track = TrackInfo("Volare", "Domenico Modugno")
        assertEquals("https://a/y/600x600bb.jpg", client.artworkFor(track))
        assertEquals("https://a/y/600x600bb.jpg", client.artworkFor(track))
        assertEquals(1, server.requestCount)
        val path = server.takeRequest().requestUrl!!
        assertEquals("Domenico Modugno Volare", path.queryParameter("term"))
    }

    @Test fun skipsTitlesWithoutArtist() = runBlocking {
        assertNull(client.artworkFor(TrackInfo("Morning Show")))
        assertEquals(0, server.requestCount)
    }

    @Test fun errorsAreNotCached() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(MockResponse().setBody("""{"results":[]}"""))
        val track = TrackInfo("Song", "Artist")
        assertNull(client.artworkFor(track))
        assertNull(client.artworkFor(track))
        assertEquals(2, server.requestCount)
    }

    @Test fun lookupReturnsNoMatchForEmptyAndNonMatchingResults() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"results":[]}"""))
        val emptyResult = client.lookup(TrackInfo("Unknown", "Nobody"))
        assertEquals(app.openradio.data.remote.ArtworkLookup.NoMatch("empty_results"), emptyResult)

        server.enqueue(
            MockResponse().setBody(
                """{"results":[{"artistName":"Other","trackName":"Song","artworkUrl100":"https://a/x/100x100bb.jpg"}]}""",
            ),
        )
        val noMatchResult = client.lookup(TrackInfo("Different", "Artist"))
        assertEquals(app.openradio.data.remote.ArtworkLookup.NoMatch("no_exact_match"), noMatchResult)

        // Cached: second call makes no request.
        assertEquals(emptyResult, client.lookup(TrackInfo("Unknown", "Nobody")))
        assertEquals(2, server.requestCount)
    }

    @Test fun lookupReturnsFailedOnHttp503AndDoesNotCache() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(503))
        server.enqueue(
            MockResponse().setBody(
                """{"results":[{"artistName":"Artist","trackName":"Retry Song","artworkUrl100":"https://a/z/100x100bb.jpg"}]}""",
            ),
        )
        val track = TrackInfo("Retry Song", "Artist")
        val first = client.lookup(track)
        org.junit.Assert.assertTrue(first is app.openradio.data.remote.ArtworkLookup.Failed)
        assertEquals(
            app.openradio.data.remote.ArtworkLookup.Found("https://a/z/600x600bb.jpg"),
            client.lookup(track),
        )
        assertEquals(2, server.requestCount)
    }

    @Test fun countryParamSentAndSingleRequestOnMatch() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"results":[{"artistName":"Natalia Lafourcade","trackName":"Hasta la Raíz","artworkUrl100":"https://a/mx/100x100bb.jpg"}]}""",
            ),
        )
        val track = TrackInfo("Hasta la Raíz", "Natalia Lafourcade")
        val result = client.lookup(track, country = "mx")
        assertEquals(app.openradio.data.remote.ArtworkLookup.Found("https://a/mx/600x600bb.jpg"), result)
        assertEquals(1, server.requestCount)
        assertEquals("MX", server.takeRequest().requestUrl!!.queryParameter("country"))

        // Cached for MX; no extra request.
        assertEquals(result, client.lookup(track, country = "MX"))
        assertEquals(1, server.requestCount)
    }

    @Test fun fallsBackOnceToUsOnNoMatchAndCachesFinalResult() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"results":[]}"""))
        server.enqueue(
            MockResponse().setBody(
                """{"results":[{"artistName":"Artist","trackName":"US Only","artworkUrl100":"https://a/us/100x100bb.jpg"}]}""",
            ),
        )
        val track = TrackInfo("US Only", "Artist")
        val result = client.lookup(track, country = "MX")
        assertEquals(app.openradio.data.remote.ArtworkLookup.Found("https://a/us/600x600bb.jpg"), result)
        assertEquals(2, server.requestCount)
        assertEquals("MX", server.takeRequest().requestUrl!!.queryParameter("country"))
        assertEquals("US", server.takeRequest().requestUrl!!.queryParameter("country"))

        // Cached after fallback.
        assertEquals(result, client.lookup(track, country = "MX"))
        assertEquals(2, server.requestCount)
    }

    @Test fun cachesMissAfterFallback() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"results":[]}"""))
        server.enqueue(MockResponse().setBody("""{"results":[]}"""))
        val track = TrackInfo("Nowhere", "Nobody")
        val result = client.lookup(track, country = "ES")
        assertEquals(app.openradio.data.remote.ArtworkLookup.NoMatch("empty_results"), result)
        assertEquals(2, server.requestCount)
        assertEquals(result, client.lookup(track, country = "ES"))
        assertEquals(2, server.requestCount)
    }

    @Test fun invalidOrNullCountryOmitsParamAndSkipsFallback() = runBlocking {
        for (bad in listOf(null, "", "mex", "M1")) {
            server.enqueue(MockResponse().setBody("""{"results":[]}"""))
            val track = TrackInfo("Song_${bad ?: "null"}", "Artist")
            client.lookup(track, country = bad)
            val req = server.takeRequest()
            assertNull("Expected no country param for '$bad'", req.requestUrl!!.queryParameter("country"))
        }
        assertEquals(4, server.requestCount)
    }

    @Test fun storefrontsAreCachedSeparately() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"results":[{"artistName":"Artist","trackName":"Song","artworkUrl100":"https://a/mx/100x100bb.jpg"}]}""",
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """{"results":[{"artistName":"Artist","trackName":"Song","artworkUrl100":"https://a/us/100x100bb.jpg"}]}""",
            ),
        )
        val track = TrackInfo("Song", "Artist")
        assertEquals("https://a/mx/600x600bb.jpg", client.artworkFor(track, "MX"))
        assertEquals("https://a/us/600x600bb.jpg", client.artworkFor(track, "US"))
        assertEquals(2, server.requestCount)
        // Both entries now cached independently.
        assertEquals("https://a/mx/600x600bb.jpg", client.artworkFor(track, "MX"))
        assertEquals("https://a/us/600x600bb.jpg", client.artworkFor(track, "US"))
        assertEquals(2, server.requestCount)
    }

    @Test fun failedUsFallbackIsReturnedAndNotCached() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"results":[]}"""))
        server.enqueue(MockResponse().setResponseCode(503))
        val track = TrackInfo("Flaky", "Artist")
        val first = client.lookup(track, country = "MX")
        assertEquals(app.openradio.data.remote.ArtworkLookup.Failed("HTTP 503"), first)
        assertEquals(2, server.requestCount)

        // Not cached: the next lookup runs the MX search and the US fallback again.
        server.enqueue(MockResponse().setBody("""{"results":[]}"""))
        server.enqueue(MockResponse().setBody("""{"results":[]}"""))
        assertEquals(
            app.openradio.data.remote.ArtworkLookup.NoMatch("empty_results"),
            client.lookup(track, country = "MX"),
        )
        assertEquals(4, server.requestCount)
    }

    @Test fun usCountryDoesNotFallbackAgain() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"results":[]}"""))
        val track = TrackInfo("Missing", "Artist")
        client.lookup(track, country = "US")
        assertEquals(1, server.requestCount)
        assertEquals("US", server.takeRequest().requestUrl!!.queryParameter("country"))
    }
}
