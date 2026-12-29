package app.openradio

import android.app.Application
import android.content.res.Configuration
import androidx.room.Room
import app.openradio.data.CarBrowseCache
import app.openradio.data.CountryLocator
import app.openradio.data.PlaybackErrorLog
import app.openradio.data.PodcastDirectoryCache
import app.openradio.data.PodcastDirectoryRefreshWorker
import app.openradio.data.PodcastRepository
import app.openradio.data.PreferencesRepository
import app.openradio.data.StationLogoStorage
import app.openradio.data.StationRepository
import app.openradio.data.UsageRepository
import app.openradio.data.local.AppDatabase
import app.openradio.data.remote.ApplePodcastsClient
import app.openradio.data.remote.GPodderClient
import app.openradio.data.remote.NowPlayingClient
import app.openradio.data.remote.PodcastIndexSearchClient
import app.openradio.data.remote.RadioBrowserClient
import app.openradio.data.remote.RssFeedClient
import app.openradio.data.remote.TrackArtworkClient
import app.openradio.playback.CastPlatform
import app.openradio.playback.PlaybackConnection
import app.openradio.playback.SleepSoundConnection
import app.openradio.playback.syncExistingNotificationChannels
import app.openradio.tile.LastStationTileService
import app.openradio.widget.RadioWidgetProvider
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** Hand-rolled constructor injection: one container, created with the process. */
class AppContainer(app: Application) {
    val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()
    val directory = RadioBrowserClient(httpClient)
    var artworkClient = TrackArtworkClient(httpClient)
    var nowPlayingClient = NowPlayingClient(httpClient)
    val logoStorage = StationLogoStorage(app.filesDir)
    val database = Room.databaseBuilder(app, AppDatabase::class.java, "radio.db")
        .addMigrations(
            AppDatabase.MIGRATION_1_2,
            AppDatabase.MIGRATION_2_3,
            AppDatabase.MIGRATION_3_4,
            AppDatabase.MIGRATION_4_5,
            AppDatabase.MIGRATION_5_6,
            AppDatabase.MIGRATION_6_7,
        )
        .fallbackToDestructiveMigration(true)
        .build()
    var stations = StationRepository(database, directory, logoStorage)
    val podcastCache = PodcastDirectoryCache(app.filesDir)
    val applePodcasts = ApplePodcastsClient(httpClient)
    val gpodder = GPodderClient(httpClient)
    val podcastSearch = PodcastIndexSearchClient(httpClient)
    val rssClient = RssFeedClient(httpClient)
    var podcasts = PodcastRepository(
        db = database,
        gpodder = gpodder,
        searchClient = podcastSearch,
        rssClient = rssClient,
        cache = podcastCache,
        applePodcasts = applePodcasts,
    )
    val preferences = PreferencesRepository(app)
    val playback = PlaybackConnection(app)
    val sleepSounds = SleepSoundConnection(app)
    val countryLocator = CountryLocator(app)
    val errorLog = PlaybackErrorLog(app)
    val usage = UsageRepository(app)
    var carCache = CarBrowseCache(app.cacheDir)
}

class RadioApp : Application() {
    lateinit var container: AppContainer
        private set

    private lateinit var localeChanges: LocaleChangeDetector
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        CastPlatform.initializeApp(this)
        container = AppContainer(this)
        localeChanges = LocaleChangeDetector(resources.configuration)
        // The language can change while the app is not running, so catch up on every start.
        syncExistingNotificationChannels(this)
        RadioWidgetProvider.updateAllWidgets(this)
        refreshRecentShortcut()
        runCatching { PodcastDirectoryRefreshWorker.scheduleDaily(this) }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Content providers start before onCreate, so a change can arrive before setup is done.
        if (!::localeChanges.isInitialized || !localeChanges.hasChanged(newConfig)) return
        syncExistingNotificationChannels(this)
        RadioWidgetProvider.updateAllWidgets(this)
        LastStationTileService.requestUpdate(this)
        refreshRecentShortcut()
    }

    private fun refreshRecentShortcut() {
        appScope.launch {
            val recent = runCatching { container.stations.recentsNow().firstOrNull() }.getOrNull() ?: return@launch
            ShortcutPublisher.refreshRecent(this@RadioApp, recent)
        }
    }
}
