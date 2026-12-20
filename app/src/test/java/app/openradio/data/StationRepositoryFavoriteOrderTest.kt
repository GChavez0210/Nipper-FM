package app.openradio.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.openradio.data.local.AppDatabase
import app.openradio.data.remote.StationDirectory
import app.openradio.domain.BackupCodec
import app.openradio.domain.CarPlaylists
import app.openradio.domain.Country
import app.openradio.domain.FavoriteSort
import app.openradio.domain.FavoritesQuery
import app.openradio.domain.Station
import app.openradio.ui.theme.AppearancePrefs
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The custom favorites order as stored by Room and read back by the car and the Favorites screen. */
@RunWith(RobolectricTestRunner::class)
class StationRepositoryFavoriteOrderTest {

    private val directory = object : StationDirectory {
        override suspend fun search(query: String?, countryCode: String?, tag: String?, offset: Int, limit: Int) =
            emptyList<Station>()
        override suspend fun byUuid(uuid: String): Station? = null
        override suspend fun countries(): List<Country> = emptyList()
        override suspend fun tags(): List<String> = emptyList()
        override suspend fun registerClick(uuid: String) = Unit
    }

    private lateinit var db: AppDatabase
    private lateinit var repo: StationRepository
    private var now = 1_000L

    @Before fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
        repo = StationRepository(db, directory, clock = { now++ })
    }

    @After fun tearDown() = db.close()

    private fun st(id: String) = Station(id, "Station $id", "https://$id.example/stream")

    private suspend fun favorite(vararg ids: String, groups: List<String> = emptyList()) =
        ids.forEach { repo.setFavorite(st(it), true, groups) }

    private suspend fun customIds() =
        FavoritesQuery.apply(repo.favoritesNow(), "", FavoriteSort.Custom).map { it.station.id }

    @Test fun savedOrderIsWhatCustomSortReturns() = runBlocking {
        favorite("a", "b", "c")
        // Newest first before anything is placed.
        assertEquals(listOf("c", "b", "a"), customIds())

        repo.saveFavoriteOrder(listOf("b", "a", "c"))
        assertEquals(listOf("b", "a", "c"), customIds())
        assertEquals(listOf(0, 1, 2), repo.favoritesNow().sortedBy { it.favoriteOrder }.map { it.favoriteOrder })
    }

    @Test fun newFavoriteAppearsFirstUntilPlaced() = runBlocking {
        favorite("a", "b")
        repo.saveFavoriteOrder(listOf("a", "b"))
        favorite("new")
        assertEquals(listOf("new", "a", "b"), customIds())
    }

    @Test fun reorderingACollectionKeepsOtherFavoritesInPlace() = runBlocking {
        favorite("a")
        favorite("b", groups = listOf("Car"))
        favorite("c")
        favorite("d", groups = listOf("Car"))
        repo.saveFavoriteOrder(listOf("a", "b", "c", "d"))

        repo.saveFavoriteOrder(listOf("d", "b"))
        assertEquals(listOf("a", "d", "c", "b"), customIds())

        val ordered = FavoritesQuery.apply(repo.favoritesNow(), "", FavoriteSort.Custom)
        assertEquals(listOf("d", "b"), CarPlaylists.collection(ordered, "Car").map { it.id })
    }

    @Test fun unfavoritingClearsTheSlotAndRefavoritingStartsUnplaced() = runBlocking {
        favorite("a", "b")
        repo.saveFavoriteOrder(listOf("a", "b"))
        repo.setFavorite(st("a"), false)
        repo.recordPlayed(st("a")) // keeps the row alive as a recent
        favorite("a")
        assertNull(repo.favoritesNow().single { it.station.id == "a" }.favoriteOrder)
        assertEquals(listOf("a", "b"), customIds())
    }

    @Test fun playingAFavoriteKeepsItsSlot() = runBlocking {
        favorite("a", "b")
        repo.saveFavoriteOrder(listOf("b", "a"))
        repo.recordPlayed(st("a"))
        assertEquals(listOf("b", "a"), customIds())
    }

    @Test fun replaceRestoreBringsBackTheOrderAndMergeKeepsTheDevicesOrder() = runBlocking {
        favorite("a", "b", "c")
        repo.saveFavoriteOrder(listOf("c", "a", "b"))
        val backup = BackupCodec.decode(BackupCodec.encode(repo.buildBackupPayload(AppearancePrefs())))

        repo.restoreBackup(backup, replace = true)
        assertEquals(listOf("c", "a", "b"), customIds())

        repo.saveFavoriteOrder(listOf("a", "b", "c"))
        repo.restoreBackup(backup, replace = false)
        assertEquals(listOf("a", "b", "c"), customIds())

        // Merge with a newly imported station leaves the newcomer unplaced (null favoriteOrder).
        repo.setFavorite(st("c"), false)
        repo.restoreBackup(backup, replace = false)
        assertNull(repo.favoritesNow().single { it.station.id == "c" }.favoriteOrder)
        assertEquals(listOf("c", "a", "b"), customIds())
    }

    @Test fun concurrentSaveFavoriteOrderCallsKeepValidSequentialSlots() = runBlocking {
        favorite("a", "b", "c", "d", "e")
        val jobs = (0 until 10).map { i ->
            async {
                val order = if (i % 2 == 0) listOf("e", "d", "c", "b", "a") else listOf("a", "c", "e", "b", "d")
                repo.saveFavoriteOrder(order)
            }
        }
        jobs.forEach { it.await() }
        val slots = repo.favoritesNow().mapNotNull { it.favoriteOrder }.sorted()
        assertEquals(listOf(0, 1, 2, 3, 4), slots)
    }
}
