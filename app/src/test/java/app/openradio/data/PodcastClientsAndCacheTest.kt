package app.openradio.data

import app.openradio.data.remote.ApplePodcastsClient
import app.openradio.data.remote.GPodderClient
import app.openradio.data.remote.OpmlParser
import app.openradio.data.remote.PodcastIndexSearchClient
import app.openradio.data.remote.RssFeedClient
import com.prof18.rssparser.model.ItunesChannelData
import com.prof18.rssparser.model.ItunesItemData
import com.prof18.rssparser.model.ItunesOwner
import com.prof18.rssparser.model.RawEnclosure
import com.prof18.rssparser.model.RssChannel
import com.prof18.rssparser.model.RssItem
import app.openradio.domain.FeedLoadException
import app.openradio.domain.PodcastShow
import app.openradio.domain.PodcastSummary
import app.openradio.domain.PodcastTag
import app.openradio.domain.PodcastFeed
import app.openradio.domain.PodcastEpisode
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PodcastClientsAndCacheTest {

    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .build()

    @Test fun concurrentTagRefreshesRetainEveryCachedKey() {
        val dir = Files.createTempDirectory("podcast-cache-concurrent").toFile()
        val pool = Executors.newFixedThreadPool(6)
        try {
            val cache = PodcastDirectoryCache(dir)
            val tags = (1..6).map { "tag-$it" }
            repeat(10) { round ->
                val start = CountDownLatch(1)
                val writes = tags.map { tag ->
                    pool.submit {
                        start.await()
                        cache.rememberCachedTagKey("$round-$tag")
                    }
                }
                start.countDown()
                writes.forEach { it.get(5, TimeUnit.SECONDS) }
                assertEquals(tags.map { "$round-$it" }.toSet(), cache.readCachedTagKeys().toSet())
            }
        } finally {
            pool.shutdownNow()
            dir.deleteRecursively()
        }
    }

    @Test fun gpodderParsesAndCleansTagsTop50AndTagShows() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/2/tags/30.json" -> MockResponse().setBody(
                    """
                    [
                      {"title":"history,","tag":"history","usage":120},
                      {"title":"Technology=","tag":"technology","usage":980},
                      {"title":"   ","tag":"  ","usage":50}
                    ]
                    """.trimIndent(),
                )
                "/toplist/50.json" -> MockResponse().setBody(
                    """
                    [
                      {"url":"https://a.example/rss","title":"Show One","author":"Host A","description":"Desc A","subscribers":500,"logo_url":null,"scaled_logo_url":"https://a.example/scaled.png"},
                      {"url":"https://b.example/rss","title":"Show Two","subscribers":300,"logo_url":"https://b.example/logo.png"}
                    ]
                    """.trimIndent(),
                )
                "/api/2/tag/technology/30.json" -> MockResponse().setBody(
                    """
                    [
                      {"url":"https://t.example/rss","title":"Tech Pod","subscribers":200,"logo_url":"https://t.example/logo.png"}
                    ]
                    """.trimIndent(),
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val client = GPodderClient(http, baseUrl = base)

            val tags = client.popularTags(30)
            assertEquals(listOf("technology", "history"), tags.map { it.tag })
            assertEquals(listOf("Technology", "History"), tags.map { it.title })

            val top50 = client.top50()
            assertEquals(2, top50.size)
            assertEquals(1, top50[0].rank)
            assertEquals("https://a.example/scaled.png", top50[0].artworkUrl)
            assertEquals(2, top50[1].rank)

            val tech = client.showsByTag("technology", 30)
            assertEquals("Tech Pod", tech.single().title)
        } finally {
            server.shutdown()
        }
    }

    @Test fun podcastIndexKeylessSearchParsesResultsEmptyAndError() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val term = request.requestUrl?.queryParameter("term").orEmpty()
                return when (term) {
                    "science" -> MockResponse().setBody(
                        """
                        {
                          "resultCount": 1,
                          "results": [
                            {
                              "collectionName": "Science Hour",
                              "artistName": "Dr. Smith",
                              "feedUrl": "https://sci.example/rss",
                              "artworkUrl600": "https://sci.example/600.jpg",
                              "primaryGenreName": "Science"
                            }
                          ]
                        }
                        """.trimIndent(),
                    )
                    "nothinghere" -> MockResponse().setBody("""{"resultCount":0,"results":[]}""")
                    else -> MockResponse().setResponseCode(503)
                }
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val client = PodcastIndexSearchClient(http, baseUrl = base)

            val found = client.search("science")
            assertEquals(1, found.size)
            assertEquals("Science Hour", found.single().title)
            assertEquals("https://sci.example/rss", found.single().feedUrl)

            val empty = client.search("nothinghere")
            assertTrue(empty.isEmpty())

            var failed = false
            try {
                client.search("outage")
            } catch (_: Exception) {
                failed = true
            }
            assertTrue(failed)
        } finally {
            server.shutdown()
        }
    }

    @Test fun rssFeedClientFollowsHttpRedirectAndItunesNewFeedUrl() = runBlocking {
        val server = MockWebServer()
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/legacy.xml" -> MockResponse()
                    .setResponseCode(301)
                    .setHeader("Location", "$base/moved.xml")
                "/moved.xml" -> MockResponse().setBody(
                    """
                    <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd">
                      <channel>
                        <title>Old Show</title>
                        <itunes:new-feed-url>$base/canonical.xml</itunes:new-feed-url>
                        <item>
                          <guid>old-ep</guid>
                          <title>Old Ep</title>
                          <enclosure url="$base/old.mp3" type="audio/mpeg" />
                        </item>
                      </channel>
                    </rss>
                    """.trimIndent(),
                )
                "/canonical.xml" -> MockResponse().setBody(
                    """
                    <rss version="2.0">
                      <channel>
                        <title>Canonical Show</title>
                        <item>
                          <guid>ep-1</guid>
                          <title>Canonical Ep 1</title>
                          <enclosure url="$base/ep1.mp3" type="audio/mpeg" />
                        </item>
                      </channel>
                    </rss>
                    """.trimIndent(),
                )
                "/broken.xml" -> MockResponse().setBody("not xml at all")
                else -> MockResponse().setResponseCode(404)
            }
        }
        try {
            val client = RssFeedClient(http)
            val feed = client.fetch("$base/legacy.xml")
            assertEquals("$base/canonical.xml", feed.canonicalFeedUrl)
            assertEquals("Canonical Show", feed.show.title)
            assertEquals("Canonical Ep 1", feed.episodes.single().title)

            var malformed = false
            try {
                client.fetch("$base/broken.xml")
            } catch (_: FeedLoadException.MalformedFeed) {
                malformed = true
            }
            assertTrue(malformed)
        } finally {
            server.shutdown()
        }
    }

    @Test fun directoryCachePersistsSourcesTracksStalenessAndIndependentTagCaches() {
        val tmpDir = Files.createTempDirectory("podcache-test").toFile()
        try {
            var now = 1_000_000L
            val cache = PodcastDirectoryCache(tmpDir, clock = { now }, staleAfterMs = 10_000L)

            assertNull(cache.readTags())
            assertNull(cache.readTop50())

            val tagsSnap = cache.writeTags(listOf(PodcastTag("science", "Science", 500)))
            assertFalse(cache.isStale(tagsSnap.updatedAtMs))

            val topSnap = cache.writeTop50(listOf(PodcastSummary("https://a.example/rss", "Top Show", rank = 1)))
            cache.writeTagShows("science", listOf(PodcastSummary("https://s.example/rss", "Sci Show")))
            cache.rememberCachedTagKey("science")

            assertEquals("Science", cache.readTags()?.data?.single()?.title)
            assertEquals("Top Show", cache.readTop50()?.data?.single()?.title)
            assertEquals("Sci Show", cache.readTagShows("science")?.data?.single()?.title)
            assertEquals(listOf("science"), cache.readCachedTagKeys())

            // Advance clock past TTL -> stale, yet cached data stays intact.
            now += 15_000L
            assertTrue(cache.isStale(topSnap.updatedAtMs))
            assertNotNull(cache.readTop50())

            // Feed cache round-trip
            val feed = PodcastFeed(
                requestedUrl = "https://f.example/rss",
                canonicalFeedUrl = "https://f.example/rss",
                show = PodcastShow("https://f.example/rss", "Feed Show"),
                episodes = listOf(PodcastEpisode("https://f.example/rss", "e1", "Ep 1", audioUrl = "https://f.example/1.mp3")),
            )
            cache.writeFeed(feed)
            assertEquals("Ep 1", cache.readFeed("https://f.example/rss")?.data?.episodes?.single()?.title)
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test fun stationLogoStorageEncodesAndRestoresLocalAndRemoteLogos() {
        val tmpDir = Files.createTempDirectory("logo-test").toFile()
        try {
            val storage = StationLogoStorage(tmpDir)

            // Remote URL stays a URL in backups.
            val (remoteUrl, remoteData) = storage.encodeForBackup("https://cdn.example/logo.png")
            assertEquals("https://cdn.example/logo.png", remoteUrl)
            assertNull(remoteData)
            assertEquals("https://cdn.example/logo.png", storage.restoreFromBackup("s1", remoteUrl, remoteData))

            // Embedded PNG data URI restores into app-private file:// storage and re-encodes identically.
            val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)
            val dataUri = "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(fakePng)
            val restoredUri = storage.restoreFromBackup("s-local", null, dataUri)
            assertNotNull(restoredUri)
            assertTrue(restoredUri!!.startsWith("file:"))

            val (encUrl, encData) = storage.encodeForBackup(restoredUri)
            assertNull(encUrl)
            assertEquals(dataUri, encData)

            // Deleting managed logo removes the file on disk.
            val file = File(java.net.URI(restoredUri))
            assertTrue(file.isFile)
            storage.deleteIfManaged(restoredUri)
            assertFalse(file.exists())
        } finally {
            tmpDir.deleteRecursively()
        }
    }

    @Test fun podcastTabsPlaceTop50BeforeBrowseAndTagHasShowsDetectsEmptyCategories() = runBlocking {
        assertEquals(
            listOf(
                app.openradio.ui.podcasts.PodcastTab.Top50,
                app.openradio.ui.podcasts.PodcastTab.Browse,
                app.openradio.ui.podcasts.PodcastTab.Search,
                app.openradio.ui.podcasts.PodcastTab.Following,
            ),
            app.openradio.ui.podcasts.PodcastTab.entries,
        )

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/2/tag/technology/1.json" -> MockResponse().setBody(
                    """[{"url":"https://t.example/rss","title":"Tech Pod","subscribers":200}]""",
                )
                "/api/2/tag/tech-news/1.json" -> MockResponse().setBody("[]")
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val client = GPodderClient(http, baseUrl = server.url("/").toString().trimEnd('/'))
            assertTrue(client.tagHasShows("technology"))
            assertFalse(client.tagHasShows("tech-news"))
        } finally {
            server.shutdown()
        }
    }

    @Test fun gpodderExcludesRussianAndNormalizesCategoriesToEnglish() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path) {
                "/api/2/tags/30.json" -> MockResponse().setBody(
                    """
                    [
                      {"title":"Russian","tag":"russian","usage":500},
                      {"title":"éducation","tag":"education","usage":400},
                      {"title":"シェアMUSIC","tag":"music","usage":350},
                      {"title":"科技新聞、Technology","tag":"technology","usage":700},
                      {"title":"Literatur;","tag":"literatur","usage":11},
                      {"title":"literature","tag":"literature","usage":275},
                      {"title":"politica","tag":"politica","usage":80},
                      {"title":"Reportagen","tag":"reportagen","usage":70},
                      {"title":"Business/Business News","tag":"businessbusiness-news","usage":200},
                      {"title":"\"tech","tag":"tech","usage":110},
                      {"title":"ARts","tag":"arts","usage":260},
                      {"title":"tv.","tag":"tv","usage":40}
                    ]
                    """.trimIndent(),
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val client = GPodderClient(http, baseUrl = server.url("/").toString().trimEnd('/'))
            val tags = client.popularTags(30)
            assertFalse("Russian category should be excluded", tags.any { it.tag.equals("russian", ignoreCase = true) })
            val titles = tags.map { it.title }
            assertEquals(
                listOf("Technology", "Education", "Music", "Literature", "Arts", "Business News", "Tech", "Politics", "Reports", "TV"),
                titles,
            )
            // Higher-usage "literature" wins deduplication over "literatur".
            assertEquals("literature", tags.first { it.title == "Literature" }.tag)
        } finally {
            server.shutdown()
        }
    }

    @Test fun replacementCandidateRankingMatchesAudioFeedAndSkipsDeadAndVideoFeeds() {
        val ranked = PodcastRepository.rankReplacementCandidates(
            deadKey = app.openradio.domain.FeedUrlNormalizer.schemeAgnosticKey("http://leo.am/podcasts/floss"),
            targetTitle = "FLOSS Weekly (Audio)",
            targetAuthor = "Leo Laporte (distro@twit.tv)",
            candidates = listOf(
                PodcastSummary("https://feeds.twit.tv/floss_video_hd.xml", "FLOSS Weekly (Video)", author = "TWiT"),
                PodcastSummary("http://leo.am/podcasts/floss", "FLOSS Weekly (Audio)", author = "TWiT"),
                PodcastSummary("https://feeds.libsyn.com/499093/rss", "FLOSS Weekly", author = "Hackaday"),
                PodcastSummary("https://feeds.twit.tv/floss.xml", "FLOSS Weekly (Audio)", author = "TWiT"),
                PodcastSummary("https://unrelated.example/rss", "Completely Other Show", author = "Other"),
            ),
        )
        assertEquals(
            listOf("https://feeds.twit.tv/floss.xml", "https://feeds.libsyn.com/499093/rss"),
            ranked.map { it.feedUrl },
        )
    }

    @Test fun applePodcastsClientBatchesLookupsForTop50GenresAndSearch() = runBlocking {
        val server = MockWebServer()
        var lookupCalls = 0
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path == "/api/v2/us/podcasts/top/50/podcasts.json" -> MockResponse().setBody(
                    """
                    {
                      "feed": {
                        "results": [
                          {"id":"101","name":"Daily News","artistName":"News Co","artworkUrl100":"https://img.example/100.jpg"},
                          {"id":"202","name":"Tech Show","artistName":"Tech Co","artworkUrl100":"https://img.example/200.jpg"}
                        ]
                      }
                    }
                    """.trimIndent(),
                )
                request.path == "/us/rss/toppodcasts/limit=30/genre=1318/json" -> MockResponse().setBody(
                    """
                    {
                      "feed": {
                        "entry": [
                          {"id": {"attributes": {"im:id": "202"}}},
                          {"id": {"attributes": {"im:id": "101"}}}
                        ]
                      }
                    }
                    """.trimIndent(),
                )
                request.path?.startsWith("/lookup?id=") == true -> {
                    lookupCalls++
                    MockResponse().setBody(
                        """
                        {
                          "resultCount": 2,
                          "results": [
                            {
                              "collectionId": 202,
                              "collectionName": "Tech Show",
                              "artistName": "Tech Co",
                              "feedUrl": "https://tech.example/feed.xml",
                              "artworkUrl600": "https://img.example/202-600.jpg",
                              "primaryGenreName": "Technology"
                            },
                            {
                              "collectionId": 101,
                              "collectionName": "Daily News",
                              "artistName": "News Co",
                              "feedUrl": "https://news.example/feed.xml",
                              "artworkUrl600": "https://img.example/101-600.jpg",
                              "primaryGenreName": "News"
                            }
                          ]
                        }
                        """.trimIndent(),
                    )
                }
                request.path?.startsWith("/search?") == true -> MockResponse().setBody(
                    """
                    {
                      "resultCount": 1,
                      "results": [
                        {
                          "collectionId": 303,
                          "collectionName": "Linux Talk",
                          "artistName": "Open Host",
                          "feedUrl": "https://linux.example/rss",
                          "artworkUrl600": "https://img.example/303-600.jpg",
                          "primaryGenreName": "Technology"
                        }
                      ]
                    }
                    """.trimIndent(),
                )
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        try {
            val base = server.url("/").toString().trimEnd('/')
            val client = ApplePodcastsClient(http, chartsBaseUrl = base, itunesBaseUrl = base)

            assertTrue(client.genres().isNotEmpty())
            assertEquals("1318", ApplePodcastsClient.extractGenreId("apple:1318"))
            assertNull(ApplePodcastsClient.extractGenreId("technology"))

            val top = client.top50()
            assertEquals(listOf("Daily News", "Tech Show"), top.map { it.title })
            assertEquals(listOf(1, 2), top.map { it.rank })
            assertEquals("https://img.example/101-600.jpg", top[0].artworkUrl)
            assertEquals(1, lookupCalls)

            val tech = client.showsByGenre("1318")
            assertEquals(listOf("Tech Show", "Daily News"), tech.map { it.title })
            assertEquals(2, lookupCalls)

            val searched = client.search("linux")
            assertEquals("Linux Talk", searched.single().title)
            assertEquals("https://linux.example/rss", searched.single().feedUrl)
        } finally {
            server.shutdown()
        }
    }

    @Test fun rssFeedClientDetectsXmlPrologCharsetAndMapsRssParserChannel() {
        val isoBytes = """<?xml version="1.0" encoding="ISO-8859-1"?><rss><channel><title>Café</title></channel></rss>"""
            .toByteArray(Charsets.ISO_8859_1)
        assertEquals(Charsets.ISO_8859_1, RssFeedClient.detectCharset(isoBytes, null))
        assertEquals(Charsets.UTF_8, RssFeedClient.detectCharset("<rss/>".toByteArray(Charsets.UTF_8), null))

        val channel = RssChannel(
            title = "Science Pod",
            link = "https://sci.example",
            description = "<p>Weekly science</p>",
            image = null,
            lastBuildDate = null,
            updatePeriod = null,
            items = listOf(
                RssItem(
                    guid = "ep-42",
                    title = "Quantum Soup",
                    author = null,
                    link = null,
                    pubDate = "Tue, 10 Nov 2026 12:00:00 GMT",
                    description = "<b>Episode</b> notes",
                    content = null,
                    image = null,
                    audio = null,
                    video = null,
                    sourceName = null,
                    sourceUrl = null,
                    categories = emptyList(),
                    itunesItemData = ItunesItemData(
                        author = null,
                        duration = "01:02:03",
                        episode = "42",
                        episodeType = null,
                        explicit = null,
                        image = "https://sci.example/ep42.jpg",
                        keywords = emptyList(),
                        subtitle = null,
                        summary = "Quantum summary",
                        season = null,
                    ),
                    commentsUrl = null,
                    youtubeItemData = null,
                    rawEnclosure = RawEnclosure(
                        url = "https://cdn.sci.example/ep42.mp3",
                        length = 123456L,
                        type = "audio/mpeg",
                    ),
                ),
            ),
            itunesChannelData = ItunesChannelData(
                author = null,
                categories = listOf("Science"),
                duration = null,
                explicit = null,
                image = "https://sci.example/cover.jpg",
                keywords = emptyList(),
                newsFeedUrl = "https://sci.example/new-feed.xml",
                owner = ItunesOwner(name = "Dr. Ada", email = "ada@sci.example"),
                subtitle = null,
                summary = "Deep dives into science.",
                type = null,
            ),
            youtubeChannelData = null,
        )

        val feed = RssFeedClient.mapRssChannel(
            channel = channel,
            requestedUrl = "https://sci.example/feed.xml",
            canonicalFeedUrl = "https://sci.example/feed.xml",
            nowMs = 1_000L,
        )
        assertEquals("Science Pod", feed.show.title)
        assertEquals("Dr. Ada", feed.show.author)
        assertEquals("https://sci.example/cover.jpg", feed.show.artworkUrl)
        assertEquals("https://sci.example/new-feed.xml", feed.newFeedUrl)
        val ep = feed.episodes.single()
        assertEquals("ep-42", ep.episodeId)
        assertEquals("https://cdn.sci.example/ep42.mp3", ep.audioUrl)
        assertEquals(3_723_000L, ep.durationMs)
        assertEquals("https://sci.example/ep42.jpg", ep.artworkUrl)
    }

    @Test fun opmlParserExtractsNestedOutlinesDeduplicatesAndRejectsHtml() {
        val opml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <opml version="2.0">
              <head><title>My Podcasts</title></head>
              <body>
                <outline text="Tech">
                  <outline type="rss" text="FLOSS Weekly" xmlUrl="https://feeds.twit.tv/floss.xml" htmlUrl="https://twit.tv/shows/floss-weekly" />
                  <outline type="rss" title="FLOSS Dup" xmlUrl="http://feeds.twit.tv/floss.xml/" />
                </outline>
                <outline type="rss" text="The Daily" xmlUrl="https://feeds.simplecast.com/54nAGcIl" />
                <outline type="rss" text="Invalid" xmlUrl="ftp://invalid.example/rss" />
              </body>
            </opml>
        """.trimIndent()

        val entries = OpmlParser.parse(opml)
        assertEquals(2, entries.size)
        assertEquals("FLOSS Weekly", entries[0].title)
        assertEquals("https://feeds.twit.tv/floss.xml", entries[0].feedUrl)
        assertEquals("https://twit.tv/shows/floss-weekly", entries[0].websiteUrl)
        assertEquals("The Daily", entries[1].title)

        var rejected = false
        try {
            OpmlParser.parse("<!DOCTYPE html><html><body>Not OPML</body></html>")
        } catch (_: FeedLoadException.MalformedFeed) {
            rejected = true
        }
        assertTrue(rejected)
    }

    @Test fun directoryCacheCachesSearchQueriesWithTtl() {
        val tmpDir = Files.createTempDirectory("podsearch-cache").toFile()
        try {
            var now = 5_000_000L
            val cache = PodcastDirectoryCache(tmpDir, clock = { now }, searchTtlMs = 60_000L)

            assertNull(cache.readSearch("science"))
            val snap = cache.writeSearch("  Science  ", listOf(PodcastSummary("https://sci.example/rss", "Sci")))
            assertTrue(cache.isSearchFresh(snap.updatedAtMs))
            assertEquals("Sci", cache.readSearch("science")?.data?.single()?.title)

            now += 61_000L
            assertFalse(cache.isSearchFresh(snap.updatedAtMs))
            assertNotNull(cache.readSearch("science"))
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
