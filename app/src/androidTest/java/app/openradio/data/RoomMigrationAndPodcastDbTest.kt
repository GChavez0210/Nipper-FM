package app.openradio.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import app.openradio.data.local.AppDatabase
import app.openradio.data.remote.GPodderClient
import app.openradio.data.remote.PodcastIndexSearchClient
import app.openradio.data.remote.RssFeedClient
import app.openradio.data.remote.StationDirectory
import app.openradio.domain.BackupCodec
import app.openradio.domain.CarPlaylists
import app.openradio.domain.Country
import app.openradio.domain.FeedLoadException
import app.openradio.domain.PodcastEpisodePlayback
import app.openradio.domain.PodcastSummary
import app.openradio.domain.Station
import app.openradio.ui.theme.AppearancePrefs
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first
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

class RoomMigrationAndPodcastDbTest {

    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext

    private val dummyDirectory = object : StationDirectory {
        override suspend fun search(query: String?, countryCode: String?, tag: String?, offset: Int, limit: Int) = emptyList<Station>()
        override suspend fun byUuid(uuid: String): Station? = null
        override suspend fun countries(): List<Country> = emptyList()
        override suspend fun tags(): List<String> = emptyList()
        override suspend fun registerClick(uuid: String) = Unit
    }

    @Test
    fun migration5To6PreservesExistingStationDataAndEnablesMultiCollectionsAndCustomLogoBackup() = runBlocking {
        val dbName = "mig5to6_${UUID.randomUUID()}.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        // Create authentic v5 database seeded with existing station data, preset, trim, on-air history, and health.
        val raw = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            raw.execSQL(
                """
                CREATE TABLE stations (
                    id TEXT NOT NULL PRIMARY KEY,
                    name TEXT NOT NULL,
                    streamUrl TEXT NOT NULL,
                    faviconUrl TEXT,
                    country TEXT,
                    countryCode TEXT,
                    state TEXT,
                    tags TEXT NOT NULL,
                    codec TEXT,
                    bitrate INTEGER NOT NULL,
                    isHls INTEGER NOT NULL,
                    isFavorite INTEGER NOT NULL,
                    favoritedAt INTEGER,
                    pinnedOrder INTEGER,
                    lastPlayedAt INTEGER,
                    groupName TEXT,
                    isCustom INTEGER NOT NULL DEFAULT 0,
                    latitude REAL,
                    longitude REAL,
                    failedLastAttempt INTEGER NOT NULL DEFAULT 0,
                    volumeTrimDb INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            raw.execSQL("CREATE TABLE favorite_groups (name TEXT NOT NULL PRIMARY KEY, createdAt INTEGER NOT NULL)")
            raw.execSQL(
                """
                CREATE TABLE on_air_history (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    stationId TEXT NOT NULL,
                    stationName TEXT NOT NULL,
                    trackTitle TEXT NOT NULL,
                    timestampMs INTEGER NOT NULL,
                    isBookmarked INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            raw.execSQL(
                """
                CREATE TABLE stream_health (
                    stationId TEXT NOT NULL,
                    url TEXT NOT NULL,
                    lastSuccessAt INTEGER,
                    lastFailureAt INTEGER,
                    failureCount INTEGER NOT NULL,
                    PRIMARY KEY(stationId, url)
                )
                """.trimIndent(),
            )
            raw.execSQL("INSERT INTO favorite_groups (name, createdAt) VALUES ('Commute', 100)")
            raw.execSQL(
                """
                INSERT INTO stations (
                    id, name, streamUrl, faviconUrl, country, countryCode, state, tags,
                    codec, bitrate, isHls, isFavorite, favoritedAt, pinnedOrder, lastPlayedAt,
                    groupName, isCustom, latitude, longitude, failedLastAttempt, volumeTrimDb
                ) VALUES (
                    'st-1', 'KEXP 90.3', 'https://kexp.example/live', NULL, 'United States', 'US',
                    'Seattle', 'indie,rock', 'MP3', 128, 0, 1, 1000, 0, 2000,
                    'Commute', 0, 47.62, -122.35, 0, -3
                )
                """.trimIndent(),
            )
            raw.execSQL(
                "INSERT INTO on_air_history (stationId, stationName, trackTitle, timestampMs, isBookmarked) VALUES ('st-1', 'KEXP 90.3', 'Artist - Track', 3000, 1)",
            )
            raw.execSQL(
                "INSERT INTO stream_health (stationId, url, lastSuccessAt, lastFailureAt, failureCount) VALUES ('st-1', 'https://kexp.example/live', 2500, NULL, 0)",
            )
            raw.version = 5
        } finally {
            raw.close()
        }

        val logoDir = File(context.cacheDir, "logo_mig_${UUID.randomUUID()}").apply { mkdirs() }
        val db = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(
                AppDatabase.MIGRATION_1_2,
                AppDatabase.MIGRATION_2_3,
                AppDatabase.MIGRATION_3_4,
                AppDatabase.MIGRATION_4_5,
                AppDatabase.MIGRATION_5_6,
                AppDatabase.MIGRATION_6_7,
            )
            .build()
        try {
            val logoStorage = StationLogoStorage(logoDir)
            val repo = StationRepository(db, dummyDirectory, logoStorage)

            // 1. Existing station data, preset, trim, on-air history, and migrated collection all survived!
            val favs = repo.favoritesNow()
            assertEquals(1, favs.size)
            val saved = favs.single()
            assertEquals("st-1", saved.station.id)
            assertEquals(0, saved.pinnedOrder)
            assertEquals(listOf("Commute"), saved.collections)
            assertEquals(-3, repo.volumeTrim("st-1"))
            assertEquals(1, repo.onAirHistory.first().size)
            assertEquals(1, repo.streamHealth("st-1").size)
            // 6 -> 7: existing favorites start without a custom slot, and the column accepts one.
            assertNull(saved.favoriteOrder)
            repo.saveFavoriteOrder(listOf("st-1"))
            assertEquals(0, repo.favoritesNow().single().favoriteOrder)

            // 2. Multi-collection membership: add Late Night and Weekend to the SAME station.
            repo.setStationGroups(saved.station, listOf("Commute", "Late Night", "Weekend"))
            val multi = repo.favoritesNow().single()
            assertEquals(listOf("Commute", "Late Night", "Weekend"), multi.collections)
            assertTrue(multi.inCollection("Commute"))
            assertTrue(multi.inCollection("Late Night"))
            assertTrue(multi.inCollection("Weekend"))
            assertEquals(listOf("st-1"), CarPlaylists.collection(listOf(multi), "Late Night").map { it.id })

            // Deleting one collection keeps the station in its remaining collections.
            repo.deleteGroup("Commute")
            val afterDelete = repo.favoritesNow().single()
            assertEquals(listOf("Late Night", "Weekend"), afterDelete.collections)

            // 3. Custom station logo (embedded local file + remote URL) included in backup & restored cleanly.
            val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)
            val dataUri = "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(fakePng)
            val localLogoUri = logoStorage.restoreFromBackup("st-1", null, dataUri)!!
            repo.setCustomLogo(afterDelete.station, localLogoUri)

            val st2 = Station("st-2", "No Favicon FM", "https://nofav.example/stream")
            repo.setFavorite(st2, true, listOf("Morning", "Late Night"))
            repo.setCustomLogo(st2, "https://cdn.example/custom-st2.png")

            val payload = repo.buildBackupPayload(AppearancePrefs())
            val encoded = BackupCodec.encode(payload)
            val decoded = BackupCodec.decode(encoded)
            val summary = BackupCodec.summarize(decoded)
            assertEquals(2, summary.customLogoCount)
            assertEquals(2, summary.favoriteCount)

            // Wipe and restore via replace = true into a clean logo directory to prove embedded logo survives.
            val restoreLogoDir = File(context.cacheDir, "logo_restore_${UUID.randomUUID()}").apply { mkdirs() }
            try {
                val restoreRepo = StationRepository(db, dummyDirectory, StationLogoStorage(restoreLogoDir))
                restoreRepo.restoreBackup(decoded, replace = true)
                val restored = restoreRepo.favoritesNow().associateBy { it.station.id }
                assertEquals(setOf("Late Night", "Weekend"), restored["st-1"]!!.collections.toSet())
                assertTrue(restored["st-1"]!!.station.customLogoUrl!!.startsWith("file:"))
                assertEquals(setOf("Morning", "Late Night"), restored["st-2"]!!.collections.toSet())
                assertEquals("https://cdn.example/custom-st2.png", restored["st-2"]!!.station.effectiveLogoUrl)
            } finally {
                restoreLogoDir.deleteRecursively()
            }
        } finally {
            db.close()
            dbFile.delete()
            logoDir.deleteRecursively()
        }
    }

    @Test
    fun fullMigration1To6ChainPreservesDataAndCreatesPodcastTables() = runBlocking {
        val dbName = "mig1to6_${UUID.randomUUID()}.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        val raw = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            raw.execSQL(
                """
                CREATE TABLE stations (
                    id TEXT NOT NULL PRIMARY KEY,
                    name TEXT NOT NULL,
                    streamUrl TEXT NOT NULL,
                    faviconUrl TEXT,
                    country TEXT,
                    countryCode TEXT,
                    state TEXT,
                    tags TEXT NOT NULL,
                    codec TEXT,
                    bitrate INTEGER NOT NULL,
                    isHls INTEGER NOT NULL,
                    isFavorite INTEGER NOT NULL,
                    favoritedAt INTEGER,
                    pinnedOrder INTEGER,
                    lastPlayedAt INTEGER
                )
                """.trimIndent(),
            )
            raw.execSQL(
                """
                INSERT INTO stations VALUES (
                    'v1-st', 'Legacy Station', 'https://legacy.example/s', NULL, 'UK', 'GB',
                    'London', 'jazz', 'MP3', 128, 0, 1, 500, 0, 900
                )
                """.trimIndent(),
            )
            raw.version = 1
        } finally {
            raw.close()
        }

        val db = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(
                AppDatabase.MIGRATION_1_2,
                AppDatabase.MIGRATION_2_3,
                AppDatabase.MIGRATION_3_4,
                AppDatabase.MIGRATION_4_5,
                AppDatabase.MIGRATION_5_6,
                AppDatabase.MIGRATION_6_7,
            )
            .build()
        try {
            val station = db.stations().get("v1-st")
            assertNotNull(station)
            assertEquals("Legacy Station", station!!.name)
            assertEquals(0, station.pinnedOrder)
            // Podcast tables exist and accept writes cleanly.
            assertTrue(db.podcasts().observeFollowedShows().first().isEmpty())
        } finally {
            db.close()
            dbFile.delete()
        }
    }

    @Test
    fun podcastRepositoryHandlesCacheOutagesRedirectsDuplicateFollowsMalformedFeedsAndProgress() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val cacheDir = File(context.cacheDir, "pod_repo_${UUID.randomUUID()}").apply { mkdirs() }
        val server = MockWebServer()
        server.start()
        val base = server.url("/").toString().trimEnd('/')

        var outage = false
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                if (outage && (path.startsWith("/api/") || path.startsWith("/toplist/") || path.startsWith("/search"))) {
                    return MockResponse().setResponseCode(503)
                }
                return when {
                    path.startsWith("/api/2/tags/") -> MockResponse().setBody(
                        """[{"title":"Empty Cat","tag":"empty-cat","usage":999},{"title":"Science","tag":"science","usage":400}]""",
                    )
                    path.startsWith("/api/2/tag/empty-cat/") -> MockResponse().setBody("[]")
                    path.startsWith("/api/2/tag/science/") -> MockResponse().setBody(
                        """[{"url":"$base/old-feed.xml","title":"Science Show","author":"Dr. A","subscribers":900}]""",
                    )
                    path == "/toplist/50.json" -> MockResponse().setBody(
                        """[{"url":"$base/canonical.xml","title":"Science Show","author":"Dr. A","subscribers":900}]""",
                    )
                    path.startsWith("/search") -> {
                        val term = request.requestUrl?.queryParameter("term").orEmpty()
                        if (term == "science") {
                            MockResponse().setBody(
                                """{"resultCount":1,"results":[{"collectionName":"Science Show","artistName":"Dr. A","feedUrl":"$base/canonical.xml"}]}""",
                            )
                        } else {
                            MockResponse().setBody("""{"resultCount":0,"results":[]}""")
                        }
                    }
                    path == "/old-feed.xml" -> MockResponse()
                        .setResponseCode(301)
                        .setHeader("Location", "$base/itunes-moved.xml")
                    path == "/itunes-moved.xml" -> MockResponse().setBody(
                        """
                        <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd">
                          <channel>
                            <title>Science Show Old</title>
                            <itunes:new-feed-url>$base/canonical.xml</itunes:new-feed-url>
                            <item>
                              <guid>ep-1</guid>
                              <title>Episode 1</title>
                              <enclosure url="$base/ep1.mp3" type="audio/mpeg" />
                            </item>
                          </channel>
                        </rss>
                        """.trimIndent(),
                    )
                    path == "/canonical.xml" -> MockResponse().setBody(
                        """
                        <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd">
                          <channel>
                            <title>Science Show Canonical</title>
                            <itunes:author>Dr. A</itunes:author>
                            <item>
                              <guid>ep-1</guid>
                              <title>Episode 1</title>
                              <itunes:duration>30:00</itunes:duration>
                              <enclosure url="$base/ep1.mp3" type="audio/mpeg" />
                            </item>
                          </channel>
                        </rss>
                        """.trimIndent(),
                    )
                    path == "/malformed.xml" -> MockResponse().setBody("<html>not a feed</html>")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        try {
            var now = 10_000L
            val http = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
            val cache = PodcastDirectoryCache(cacheDir, clock = { now }, staleAfterMs = 1_000L)
            val repo = PodcastRepository(
                db = db,
                gpodder = GPodderClient(http, baseUrl = base),
                searchClient = PodcastIndexSearchClient(http, baseUrl = base),
                rssClient = RssFeedClient(http),
                cache = cache,
                clock = { now },
            )

            // 1. Initial load populates Browse tags, Browse tag shows, and Top 50 cache.
            val tags1 = repo.loadTags()
            assertEquals("Science", tags1.data?.single()?.title)
            assertFalse(tags1.fromCache)

            val top1 = repo.loadTop50()
            assertEquals("Science Show", top1.data?.single()?.title)

            val sci1 = repo.loadTagShows("science")
            assertEquals(1, sci1.data?.size)

            // 2. Make cache stale AND trigger directory outage -> last successful cached results survive!
            now += 5_000L
            outage = true
            val topOutage = repo.loadTop50()
            assertTrue(topOutage.fromCache)
            assertTrue(topOutage.refreshFailed)
            assertEquals("Science Show", topOutage.data?.single()?.title)

            // Uncached tag during outage returns null data + error (retry path).
            val uncachedOutage = repo.loadTagShows("history")
            assertEquals(null, uncachedOutage.data)
            assertTrue(uncachedOutage.refreshFailed)

            // 3. Follow via redirected old URL, save episode progress, then follow canonical URL -> NO DUPLICATE!
            outage = false
            val epBeforeRedirect = PodcastEpisodePlayback(
                feedUrl = "$base/old-feed.xml",
                episodeId = "ep-1",
                title = "Episode 1",
                showTitle = "Science Show",
                audioUrl = "$base/ep1.mp3",
                durationMs = 1_800_000L,
            )
            repo.saveProgress(epBeforeRedirect, positionMs = 45_000L, durationMs = 1_800_000L)

            val followedFeed = repo.followByRssUrl("$base/old-feed.xml")
            assertEquals("$base/canonical.xml", followedFeed.canonicalFeedUrl)

            // Follow again via summary pointing to canonical URL -> still exactly 1 show!
            repo.followSummary(PodcastSummary("$base/canonical.xml", "Science Show"))
            val shows = repo.followedShows.first()
            assertEquals(1, shows.size)
            assertEquals("$base/canonical.xml", shows.single().feedUrl)

            // Progress migrated to canonical feed URL and survives directory outages!
            outage = true
            val progress = repo.getProgress("$base/canonical.xml", "ep-1", "$base/ep1.mp3")
            assertNotNull(progress)
            assertEquals(45_000L, progress!!.positionMs)
            assertEquals(1, repo.followedShows.first().size)

            // 4. Malformed feed raises FeedLoadException.MalformedFeed without corrupting Room.
            var caughtMalformed = false
            try {
                repo.followByRssUrl("$base/malformed.xml")
            } catch (_: FeedLoadException.MalformedFeed) {
                caughtMalformed = true
            }
            assertTrue(caughtMalformed)
            assertEquals(1, repo.followedShows.first().size)

            // 5. PodcastsController: debounced search with distinct Empty vs Error states + Browse/Top 50 outage resilience.
            outage = false
            val ctrlScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)
            try {
                val controller = app.openradio.ui.podcasts.PodcastsController(
                    scope = ctrlScope,
                    repo = repo,
                    playback = app.openradio.playback.PlaybackConnection(context),
                    onMessage = {},
                    searchDebounceMs = 80L,
                )
                // Rapid typing debounces into a single search for "science" -> Results
                controller.onSearchQueryChange("s")
                controller.onSearchQueryChange("sci")
                controller.onSearchQueryChange("science")
                kotlinx.coroutines.withTimeout(5_000) {
                    while (controller.search.value !is app.openradio.ui.podcasts.PodcastSearchUi.Results) {
                        kotlinx.coroutines.delay(25)
                    }
                }
                val res = controller.search.value as app.openradio.ui.podcasts.PodcastSearchUi.Results
                assertEquals("Science Show", res.items.single().title)

                // Query with zero matches -> distinct Empty state (NOT Error)
                controller.onSearchQueryChange("zzzznomatch")
                kotlinx.coroutines.withTimeout(5_000) {
                    while (controller.search.value !is app.openradio.ui.podcasts.PodcastSearchUi.Empty) {
                        kotlinx.coroutines.delay(25)
                    }
                }

                // Directory outage during search -> distinct Error state (NOT Empty)
                outage = true
                controller.onSearchQueryChange("science2")
                kotlinx.coroutines.withTimeout(5_000) {
                    while (controller.search.value !is app.openradio.ui.podcasts.PodcastSearchUi.Error) {
                        kotlinx.coroutines.delay(25)
                    }
                }
            } finally {
                ctrlScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
            }
        } finally {
            server.shutdown()
            db.close()
            cacheDir.deleteRecursively()
        }
    }

    @Test
    fun migration6To7PreservesRealV6DataAndAddsFavoriteOrderColumn() = runBlocking {
        val dbName = "mig6to7_${UUID.randomUUID()}.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        val raw = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        try {
            raw.execSQL(
                """
                CREATE TABLE stations (
                    id TEXT NOT NULL PRIMARY KEY,
                    name TEXT NOT NULL,
                    streamUrl TEXT NOT NULL,
                    faviconUrl TEXT,
                    country TEXT,
                    countryCode TEXT,
                    state TEXT,
                    tags TEXT NOT NULL,
                    codec TEXT,
                    bitrate INTEGER NOT NULL,
                    isHls INTEGER NOT NULL,
                    isFavorite INTEGER NOT NULL,
                    favoritedAt INTEGER,
                    pinnedOrder INTEGER,
                    lastPlayedAt INTEGER,
                    groupName TEXT,
                    isCustom INTEGER NOT NULL DEFAULT 0,
                    latitude REAL,
                    longitude REAL,
                    failedLastAttempt INTEGER NOT NULL DEFAULT 0,
                    volumeTrimDb INTEGER NOT NULL DEFAULT 0,
                    customLogoUrl TEXT
                )
                """.trimIndent(),
            )
            raw.execSQL("CREATE TABLE favorite_groups (name TEXT NOT NULL PRIMARY KEY, createdAt INTEGER NOT NULL)")
            raw.execSQL(
                """
                CREATE TABLE station_groups (
                    stationId TEXT NOT NULL,
                    groupName TEXT NOT NULL,
                    addedAt INTEGER NOT NULL,
                    PRIMARY KEY(stationId, groupName)
                )
                """.trimIndent(),
            )
            raw.execSQL("CREATE INDEX index_station_groups_groupName ON station_groups(groupName)")
            raw.execSQL(
                """
                CREATE TABLE on_air_history (
                    id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    stationId TEXT NOT NULL,
                    stationName TEXT NOT NULL,
                    trackTitle TEXT NOT NULL,
                    timestampMs INTEGER NOT NULL,
                    isBookmarked INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent(),
            )
            raw.execSQL(
                """
                CREATE TABLE stream_health (
                    stationId TEXT NOT NULL,
                    url TEXT NOT NULL,
                    lastSuccessAt INTEGER,
                    lastFailureAt INTEGER,
                    failureCount INTEGER NOT NULL,
                    PRIMARY KEY(stationId, url)
                )
                """.trimIndent(),
            )
            raw.execSQL(
                """
                CREATE TABLE podcast_shows (
                    feedUrl TEXT NOT NULL PRIMARY KEY,
                    title TEXT NOT NULL,
                    author TEXT,
                    description TEXT,
                    artworkUrl TEXT,
                    websiteUrl TEXT,
                    followedAt INTEGER NOT NULL,
                    lastRefreshedAt INTEGER
                )
                """.trimIndent(),
            )
            raw.execSQL(
                """
                CREATE TABLE podcast_feed_aliases (
                    aliasKey TEXT NOT NULL PRIMARY KEY,
                    canonicalFeedUrl TEXT NOT NULL
                )
                """.trimIndent(),
            )
            raw.execSQL("CREATE INDEX index_podcast_feed_aliases_canonicalFeedUrl ON podcast_feed_aliases(canonicalFeedUrl)")
            raw.execSQL(
                """
                CREATE TABLE podcast_episode_progress (
                    feedUrl TEXT NOT NULL,
                    episodeId TEXT NOT NULL,
                    title TEXT NOT NULL,
                    showTitle TEXT NOT NULL,
                    audioUrl TEXT NOT NULL,
                    artworkUrl TEXT,
                    positionMs INTEGER NOT NULL,
                    durationMs INTEGER NOT NULL,
                    completed INTEGER NOT NULL,
                    lastPlayedAt INTEGER NOT NULL,
                    PRIMARY KEY(feedUrl, episodeId)
                )
                """.trimIndent(),
            )
            raw.execSQL("CREATE INDEX index_podcast_episode_progress_lastPlayedAt ON podcast_episode_progress(lastPlayedAt)")

            raw.execSQL("INSERT INTO favorite_groups VALUES ('Commute', 100), ('Chill', 101)")
            raw.execSQL(
                """
                INSERT INTO stations VALUES (
                    'st-a', 'Alpha FM', 'https://a.example/live', NULL, 'US', 'US', 'NY', 'jazz',
                    'AAC', 128, 0, 1, 1000, 0, 2000, 'Commute', 0, NULL, NULL, 0, -2, 'https://a.example/logo.png'
                )
                """.trimIndent(),
            )
            raw.execSQL(
                """
                INSERT INTO stations VALUES (
                    'st-b', 'Beta FM', 'https://b.example/live', NULL, 'UK', 'GB', 'London', 'rock',
                    'MP3', 192, 0, 1, 1500, NULL, NULL, 'Chill', 1, NULL, NULL, 0, 0, NULL
                )
                """.trimIndent(),
            )
            raw.execSQL("INSERT INTO station_groups VALUES ('st-a', 'Commute', 100), ('st-a', 'Chill', 101), ('st-b', 'Chill', 102)")
            raw.execSQL("INSERT INTO podcast_shows VALUES ('https://pod.example/rss', 'My Pod', 'Host', NULL, NULL, NULL, 500, 600)")
            raw.execSQL("INSERT INTO podcast_episode_progress VALUES ('https://pod.example/rss', 'ep-1', 'Ep 1', 'My Pod', 'https://pod.example/1.mp3', NULL, 42000, 120000, 0, 700)")
            raw.version = 6
        } finally {
            raw.close()
        }

        val db = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .addMigrations(AppDatabase.MIGRATION_6_7)
            .build()
        try {
            val repo = StationRepository(db, dummyDirectory)
            val favs = repo.favoritesNow()
            assertEquals(2, favs.size)
            val a = favs.single { it.station.id == "st-a" }
            val b = favs.single { it.station.id == "st-b" }
            assertEquals("https://a.example/logo.png", a.station.customLogoUrl)
            assertEquals(listOf("Commute", "Chill"), a.collections)
            assertEquals(0, a.pinnedOrder)
            assertNull(a.favoriteOrder)
            assertNull(b.favoriteOrder)
            assertEquals(-2, repo.volumeTrim("st-a"))
            assertEquals(1, db.podcasts().observeFollowedShows().first().size)
            assertEquals(42_000L, db.podcasts().getProgress("https://pod.example/rss", "ep-1")?.positionMs)

            // Saving custom order works on the migrated v6->v7 database.
            repo.saveFavoriteOrder(listOf("st-a", "st-b"))
            assertEquals(0, repo.favoritesNow().single { it.station.id == "st-a" }.favoriteOrder)
            assertEquals(1, repo.favoritesNow().single { it.station.id == "st-b" }.favoriteOrder)
        } finally {
            db.close()
            dbFile.delete()
        }
    }
}
