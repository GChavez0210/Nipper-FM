package app.openradio

import android.app.Application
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
import java.util.concurrent.TimeUnit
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

    override fun onCreate() {
        super.onCreate()
        CastPlatform.initializeApp(this)
        container = AppContainer(this)
        runCatching { PodcastDirectoryRefreshWorker.scheduleDaily(this) }
    }
}
