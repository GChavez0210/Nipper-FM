package app.openradio.data

import android.content.Context
import android.content.res.Configuration
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.openradio.data.local.AppDatabase
import app.openradio.data.remote.StationDirectory
import app.openradio.domain.Country
import app.openradio.domain.CustomStreamBuilder
import app.openradio.domain.Station
import app.openradio.playback.toMediaItem
import app.openradio.playback.toStation
import app.openradio.ui.localizedStationName
import java.util.Locale
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A preview played in Spanish must reach recents with the name that was stored, not the one shown. */
@RunWith(RobolectricTestRunner::class)
class CustomStreamPreviewRecentsTest {

    private val directory = object : StationDirectory {
        override suspend fun search(query: String?, countryCode: String?, tag: String?, offset: Int, limit: Int) =
            emptyList<Station>()
        override suspend fun byUuid(uuid: String): Station? = null
        override suspend fun countries(): List<Country> = emptyList()
        override suspend fun tags(): List<String> = emptyList()
        override suspend fun registerClick(uuid: String) = Unit
    }

    private lateinit var context: Context
    private lateinit var db: AppDatabase
    private lateinit var repo: StationRepository

    @Before fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repo = StationRepository(db, directory)
    }

    @After fun tearDown() = db.close()

    private val spanish by lazy {
        val config = Configuration(context.resources.configuration).apply {
            setLocale(Locale.forLanguageTag("es-US"))
        }
        context.createConfigurationContext(config).resources
    }

    private suspend fun playInSpanish(typedName: String): Station {
        val preview = CustomStreamBuilder.buildPreview(typedName, "https://example.com/live.mp3")!!
        // RadioService records whatever station the playing media item carries.
        repo.recordPlayed(preview.toMediaItem(playable = true, resources = spanish).toStation()!!)
        return repo.recentsNow().single()
    }

    @Test fun blankNameIsSavedAsTheEnglishDefault() = runBlocking {
        val saved = playInSpanish(" ")
        assertEquals("Custom Stream Preview", saved.name)
        assertEquals("Vista previa de transmisión personalizada", localizedStationName(spanish, saved))
    }

    @Test fun typedNameIsSavedAsTyped() = runBlocking {
        assertEquals("Mi radio", playInSpanish("Mi radio").name)
    }

    @Test fun typedNameEqualToTheDefaultStaysUntranslatedAfterBeingSaved() = runBlocking {
        val saved = playInSpanish("Custom Stream Preview")
        assertEquals("Custom Stream Preview", localizedStationName(spanish, saved))
    }
}
