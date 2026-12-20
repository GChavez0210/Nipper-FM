package app.openradio.domain

import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase3DomainTest {

    private fun saved(name: String, country: String?, playedAt: Long?, tags: List<String> = emptyList()) =
        SavedStation(
            Station(id = name, name = name, streamUrl = "http://x/$name", country = country, tags = tags),
            isFavorite = true,
            pinnedOrder = null,
            lastPlayedAt = playedAt,
        )

    private val favs = listOf(
        saved("kexp", "United States", 300, listOf("indie")),
        saved("Radio Paradise", "United States", null, listOf("eclectic")),
        saved("FIP", "France", 500, listOf("jazz")),
        saved("Custom", null, 100),
    )

    // ---- Favorites search & sorting --------------------------------------------------------

    @Test fun recentlyAddedKeepsIncomingOrder() {
        assertEquals(favs, FavoritesQuery.apply(favs, "", FavoriteSort.RecentlyAdded))
    }

    @Test fun sortsByNameCaseInsensitively() {
        assertEquals(
            listOf("Custom", "FIP", "kexp", "Radio Paradise"),
            FavoritesQuery.apply(favs, "", FavoriteSort.Name).map { it.station.name },
        )
    }

    @Test fun sortsByCountryThenNameWithMissingCountryLast() {
        assertEquals(
            listOf("FIP", "kexp", "Radio Paradise", "Custom"),
            FavoritesQuery.apply(favs, "", FavoriteSort.Country).map { it.station.name },
        )
    }

    @Test fun sortsByRecentlyPlayedWithNeverPlayedLast() {
        assertEquals(
            listOf("FIP", "kexp", "Custom", "Radio Paradise"),
            FavoritesQuery.apply(favs, "", FavoriteSort.RecentlyPlayed).map { it.station.name },
        )
    }

    @Test fun searchMatchesNameCountryAndTags() {
        assertEquals(listOf("Radio Paradise"), FavoritesQuery.apply(favs, " paradise ", FavoriteSort.Name).map { it.station.name })
        assertEquals(listOf("FIP"), FavoritesQuery.apply(favs, "france", FavoriteSort.Name).map { it.station.name })
        assertEquals(listOf("FIP"), FavoritesQuery.apply(favs, "JAZZ", FavoriteSort.Name).map { it.station.name })
        assertTrue(FavoritesQuery.apply(favs, "nothing-like-this", FavoriteSort.Name).isEmpty())
    }

    // ---- Custom order & reordering ---------------------------------------------------------

    private fun placed(name: String, order: Int?) = saved(name, null, null).copy(favoriteOrder = order)

    @Test fun customOrderPutsUnplacedFirstInIncomingOrderThenPlacedBySlot() {
        // Incoming order is newest-favorited first, as Room returns it.
        val incoming = listOf(placed("new2", null), placed("c", 2), placed("new1", null), placed("a", 0), placed("b", 1))
        assertEquals(
            listOf("new2", "new1", "a", "b", "c"),
            FavoritesQuery.apply(incoming, "", FavoriteSort.Custom).map { it.station.name },
        )
    }

    @Test fun customOrderWithNothingPlacedMatchesRecentlyAdded() {
        assertEquals(
            FavoritesQuery.apply(favs, "", FavoriteSort.RecentlyAdded),
            FavoritesQuery.apply(favs, "", FavoriteSort.Custom),
        )
    }

    @Test fun customOrderStillFiltersBySearch() {
        val incoming = listOf(placed("Jazz FM", 1), placed("Rock FM", 0), placed("Jazz Two", 2))
        assertEquals(
            listOf("Jazz FM", "Jazz Two"),
            FavoritesQuery.apply(incoming, "jazz", FavoriteSort.Custom).map { it.station.name },
        )
    }

    @Test fun sortNamesAreStableForStoredPreferences() {
        // Persisted by name in DataStore; renaming an entry would silently reset users' choice.
        assertEquals(
            listOf("RecentlyAdded", "Name", "Country", "RecentlyPlayed", "Custom"),
            FavoriteSort.entries.map { it.name },
        )
        assertEquals(listOf("Explore", "Favorites", "Podcasts"), StartTab.entries.map { it.name })
        assertEquals(listOf(0, 1, 2), StartTab.entries.map { it.tabIndex })
        assertEquals(listOf("List", "Grid"), FavoritesLayout.entries.map { it.name })
    }

    @Test fun favoritesPrefsDefaultsKeepTodaysBehavior() {
        val d = FavoritesPrefs()
        assertEquals(FavoriteSort.RecentlyAdded, d.sort)
        assertEquals(StartTab.Explore, d.startTab)
        assertTrue(d.showRecents)
        assertEquals(FavoritesLayout.List, d.layout)
    }

    @Test fun reorderMoveShiftsItemsBetween() {
        val l = listOf("a", "b", "c", "d")
        assertEquals(listOf("b", "c", "a", "d"), FavoriteReorder.move(l, 0, 2))
        assertEquals(listOf("d", "a", "b", "c"), FavoriteReorder.move(l, 3, 0))
        assertEquals(listOf("a", "b", "d", "c"), FavoriteReorder.move(l, 2, 99))
        assertTrue(FavoriteReorder.move(l, 1, 1) === l)
        assertTrue(FavoriteReorder.move(l, -1, 2) === l)
        assertTrue(FavoriteReorder.move(emptyList<String>(), 0, 0).isEmpty())
    }

    @Test fun mergeOfFullListIsTheNewOrder() {
        assertEquals(listOf("c", "a", "b"), FavoriteReorder.merge(listOf("a", "b", "c"), listOf("c", "a", "b")))
    }

    @Test fun mergeOfCollectionKeepsOtherStationsInPlace() {
        // A collection holds a, c, e; the user reorders it to e, a, c.
        val all = listOf("a", "b", "c", "d", "e")
        assertEquals(listOf("e", "b", "a", "d", "c"), FavoriteReorder.merge(all, listOf("e", "a", "c")))
    }

    @Test fun mergeIgnoresUnknownAndDuplicateIds() {
        val all = listOf("a", "b", "c")
        assertEquals(listOf("c", "b", "a"), FavoriteReorder.merge(all, listOf("gone", "c", "c", "a")))
        assertEquals(all, FavoriteReorder.merge(all, listOf("gone")))
        assertEquals(all, FavoriteReorder.merge(all, emptyList()))
    }

    // ---- Volume trim -----------------------------------------------------------------------

    @Test fun volumeTrimSplitsCutsAndBoosts() {
        assertEquals(1f, VolumeTrim.attenuationFactor(0), 0.0001f)
        assertEquals(1f, VolumeTrim.attenuationFactor(4), 0.0001f)
        assertEquals(0.501f, VolumeTrim.attenuationFactor(-6), 0.001f)
        assertEquals(0, VolumeTrim.boostMillibels(-6))
        assertEquals(400, VolumeTrim.boostMillibels(4))
        assertEquals(VolumeTrim.MAX_DB * 100, VolumeTrim.boostMillibels(40))
        assertEquals(VolumeTrim.MIN_DB, VolumeTrim.clamp(-99))
        assertEquals("+3 dB", VolumeTrim.label(3))
        assertEquals("-3 dB", VolumeTrim.label(-3))
    }

    // ---- Sleep cycle -----------------------------------------------------------------------

    @Test fun sleepCycleStepsUpAndWrapsToOff() {
        assertEquals(15, SleepCycle.next(0))
        assertEquals(30, SleepCycle.next(15 * 60_000L - 500)) // just started at 15
        assertEquals(30, SleepCycle.next(14 * 60_000L))
        assertEquals(30, SleepCycle.next(15 * 60_000L))
        assertEquals(60, SleepCycle.next(29 * 60_000L + 40_000))
        assertEquals(60, SleepCycle.next(20 * 60_000L)) // after +15 from the phone
        assertEquals(0, SleepCycle.next(60 * 60_000L))
        assertEquals(0, SleepCycle.next(90 * 60_000L))
    }

    // ---- Sleep at end of track -------------------------------------------------------------

    @Test fun endOfTrackStopsOnTitleChangeOnly() = runTest {
        var expirations = 0
        val timer = SleepTimer(this, { testScheduler.currentTime }, { expirations++ }, {})
        timer.stopAfterTrack("Artist - Song A")
        assertTrue(timer.endOfTrack)
        timer.onTrackTitle("artist - song a ")
        timer.onTrackTitle("")
        timer.onTrackTitle(null)
        assertEquals(0, expirations)
        timer.onTrackTitle("Artist - Song B")
        assertEquals(1, expirations)
        assertFalse(timer.endOfTrack)
        assertNull(timer.endsAtMs)
        advanceTimeBy(SleepTimer.END_OF_TRACK_CAP_MINUTES * 60_000L + 1_000)
        assertEquals(1, expirations)
    }

    @Test fun endOfTrackFallsBackToCap() = runTest {
        var expirations = 0
        val timer = SleepTimer(this, { testScheduler.currentTime }, { expirations++ }, {})
        timer.stopAfterTrack("Long DJ set", maxWaitMinutes = 1)
        runCurrent()
        advanceTimeBy(61_000)
        assertEquals(1, expirations)
        assertFalse(timer.endOfTrack)
    }

    @Test fun endOfTrackRearmsOnStationChange() = runTest {
        var expirations = 0
        val timer = SleepTimer(this, { testScheduler.currentTime }, { expirations++ }, {})
        timer.stopAfterTrack("Song A")
        timer.onStationChanged()
        timer.onTrackTitle("Other station song")
        assertEquals(0, expirations)
        timer.onTrackTitle("Next song")
        assertEquals(1, expirations)
    }

    @Test fun regularTimerClearsEndOfTrack() = runTest {
        val timer = SleepTimer(this, { testScheduler.currentTime }, {}, {})
        timer.stopAfterTrack("Song A")
        timer.start(15)
        assertFalse(timer.endOfTrack)
        timer.cancel()
    }

    // ---- Error log -------------------------------------------------------------------------

    @Test fun errorLogLineRoundTripsAndFlattensControlChars() {
        val entry = ErrorLogEntry(1_700_000_000_000, "Playback error", "KEXP\t90.3", "abc", "line1\nline2", "http://x")
        val parsed = ErrorLogEntry.parse(entry.toLine())!!
        assertEquals("KEXP 90.3", parsed.stationName)
        assertEquals("line1 line2", parsed.detail)
        assertEquals("http://x", parsed.url)
        assertNull(ErrorLogEntry.parse("garbage"))
    }

    @Test fun errorLogKeepsNewestAndExportsNewestFirst() {
        assertEquals(listOf("3", "4"), ErrorLogFormat.trim(listOf("1", "2", "3", "4"), max = 2))
        val text = ErrorLogFormat.export(
            listOf(
                ErrorLogEntry(1_000, "Old", null, null, null),
                ErrorLogEntry(2_000, "New", "FIP", "id", "detail"),
            ),
            appVersion = "0.1.0",
            device = "Test",
        )
        assertTrue(text.indexOf("New") < text.indexOf("Old"))
        assertTrue(text.contains("1970-01-01 00:00:02Z"))
    }
}
