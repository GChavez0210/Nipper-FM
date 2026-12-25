package app.openradio.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.openradio.domain.FavoriteSort
import app.openradio.domain.FavoritesLayout
import app.openradio.domain.FavoritesPrefs
import app.openradio.domain.StartTab
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FavoritesPreferencesTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test fun freshStoreKeepsTodaysBehavior() = runBlocking {
        withRepository(temporaryFolder.newFile("fav.preferences_pb")) {
            assertEquals(FavoritesPrefs(), favoritesPrefs.first())
        }
    }

    @Test fun choicesSurviveReopeningTheStore() = runBlocking {
        val file = temporaryFolder.newFile("fav.preferences_pb")
        withRepository(file) {
            setFavoriteSort(FavoriteSort.Name)
            setStartTab(StartTab.Favorites)
            setShowRecents(false)
            setFavoritesLayout(FavoritesLayout.Grid)
        }
        withRepository(file) {
            assertEquals(
                FavoritesPrefs(
                    sort = FavoriteSort.Name,
                    startTab = StartTab.Favorites,
                    showRecents = false,
                    layout = FavoritesLayout.Grid,
                ),
                favoritesPrefs.first(),
            )
        }
    }

    @Test fun unknownStoredValuesFallBackToDefaults() = runBlocking {
        val file = temporaryFolder.newFile("fav.preferences_pb")
        val job = Job()
        val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file }
        try {
            store.edit {
                it[stringPreferencesKey("favorite_sort")] = "SomeFutureSort"
                it[stringPreferencesKey("start_tab")] = "Nowhere"
                it[stringPreferencesKey("favorites_layout")] = "Carousel"
            }
            assertEquals(FavoritesPrefs(), PreferencesRepository(store).favoritesPrefs.first())
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun carAutoSkipBrokenDefaultsTrueAndPersists() = runBlocking {
        val file = temporaryFolder.newFile("car.preferences_pb")
        withRepository(file) {
            assertEquals(true, carPrefs.first().autoSkipBroken)
            setCarAutoSkipBroken(false)
        }
        withRepository(file) {
            assertEquals(false, carPrefs.first().autoSkipBroken)
        }
    }

    private suspend fun withRepository(file: File, block: suspend PreferencesRepository.() -> Unit) {
        val job = Job()
        val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file }
        try {
            PreferencesRepository(store).block()
        } finally {
            job.cancelAndJoin()
        }
    }
}
