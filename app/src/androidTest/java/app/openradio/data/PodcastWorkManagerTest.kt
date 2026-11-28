package app.openradio.data

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import app.openradio.RadioApp
import app.openradio.data.local.AppDatabase
import app.openradio.data.remote.GPodderClient
import app.openradio.data.remote.PodcastIndexSearchClient
import app.openradio.data.remote.RssFeedClient
import java.io.File
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class PodcastWorkManagerTest {

    @Test
    fun schedulesDailyNetworkConstrainedRefreshAndPreservesCacheOnOutage() = runBlocking {
        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = context.applicationContext as RadioApp
        val originalRepo = app.container.podcasts

        val config = Configuration.Builder()
            .setMinimumLoggingLevel(Log.DEBUG)
            .setExecutor(SynchronousExecutor())
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)

        val wm = WorkManager.getInstance(context)
        PodcastDirectoryRefreshWorker.scheduleDaily(context)
        val infos = wm.getWorkInfosForUniqueWork(PodcastDirectoryRefreshWorker.UNIQUE_WORK_NAME).get()
        assertEquals(1, infos.size)
        assertEquals(WorkInfo.State.ENQUEUED, infos.single().state)
        assertEquals(NetworkType.CONNECTED, infos.single().constraints.requiredNetworkType)

        // Now execute the worker against a MockWebServer: first healthy, then outage.
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        val cacheDir = File(context.cacheDir, "wm_cache_${UUID.randomUUID()}").apply { mkdirs() }
        val server = MockWebServer()
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        var outage = false
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (outage) return MockResponse().setResponseCode(503)
                return when {
                    request.path.orEmpty().startsWith("/api/2/tags/") ->
                        MockResponse().setBody("""[{"title":"News","tag":"news","usage":500}]""")
                    request.path == "/toplist/50.json" ->
                        MockResponse().setBody("""[{"url":"$base/rss.xml","title":"Daily News","subscribers":800}]""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        try {
            val http = OkHttpClient.Builder()
                .connectTimeout(5, TimeUnit.SECONDS)
                .readTimeout(5, TimeUnit.SECONDS)
                .build()
            val cache = PodcastDirectoryCache(cacheDir)
            app.container.podcasts = PodcastRepository(
                db = db,
                gpodder = GPodderClient(http, baseUrl = base),
                searchClient = PodcastIndexSearchClient(http, baseUrl = base),
                rssClient = RssFeedClient(http),
                cache = cache,
            )

            val worker1 = TestListenableWorkerBuilder<PodcastDirectoryRefreshWorker>(app).build()
            assertEquals(ListenableWorker.Result.success(), worker1.doWork())
            assertEquals("News", cache.readTags()?.data?.single()?.title)
            assertEquals("Daily News", cache.readTop50()?.data?.single()?.title)

            // Simulate outage: worker returns retry, and cached Browse/Top 50 remain intact!
            outage = true
            val worker2 = TestListenableWorkerBuilder<PodcastDirectoryRefreshWorker>(app).build()
            assertEquals(ListenableWorker.Result.retry(), worker2.doWork())
            assertNotNull(cache.readTags())
            assertEquals("Daily News", cache.readTop50()?.data?.single()?.title)
        } finally {
            app.container.podcasts = originalRepo
            server.shutdown()
            db.close()
            cacheDir.deleteRecursively()
        }
    }
}
