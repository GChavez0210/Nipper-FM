package app.openradio

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import app.openradio.domain.Country
import app.openradio.domain.FavoriteSort
import app.openradio.domain.MoodCollection
import app.openradio.ui.UiMessage
import app.openradio.ui.countryDisplayName
import app.openradio.ui.filterPickerOptions
import app.openradio.ui.genreDisplayLabel
import app.openradio.ui.labelRes
import app.openradio.ui.sortedCountriesForDisplay
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.w3c.dom.Element

@RunWith(RobolectricTestRunner::class)
class LocalizationResourcesTest {

    private fun contextFor(locale: Locale): Context {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val config = Configuration(base.resources.configuration).apply { setLocale(locale) }
        return base.createConfigurationContext(config)
    }

    @Test
    fun navigationTabsResolveInEnglishAndUsSpanish() {
        val en = contextFor(Locale.US)
        assertEquals("Explore", en.getString(R.string.nav_explore))
        assertEquals("Favorites", en.getString(R.string.nav_favorites))
        assertEquals("Podcasts", en.getString(R.string.nav_podcasts))
        assertEquals("Sleep", en.getString(R.string.nav_sleep))

        val esUs = contextFor(Locale.forLanguageTag("es-US"))
        assertEquals("Explorar", esUs.getString(R.string.nav_explore))
        assertEquals("Favoritos", esUs.getString(R.string.nav_favorites))
        assertEquals("Pódcasts", esUs.getString(R.string.nav_podcasts))
        assertEquals("Sueño", esUs.getString(R.string.nav_sleep))
    }

    @Test
    fun miniPlayerStatesAndAccessibilityActionsResolveInEnglishAndUsSpanish() {
        val en = contextFor(Locale.US)
        assertEquals("Wi-Fi only", en.getString(R.string.playback_status_wifi_only))
        assertEquals("Playing", en.getString(R.string.playback_status_playing))
        assertEquals("Live", en.getString(R.string.playback_status_live))
        assertEquals("Buffering…", en.getString(R.string.playback_status_buffering))
        assertEquals("Reconnecting…", en.getString(R.string.playback_status_reconnecting))
        assertEquals("Paused", en.getString(R.string.playback_status_paused))
        assertEquals("Unavailable", en.getString(R.string.playback_status_unavailable))
        assertEquals("Track", en.getString(R.string.mini_player_sleep_track))
        assertEquals("Open Now Playing", en.getString(R.string.mini_player_open_now_playing))
        assertEquals("Play", en.getString(R.string.action_play))
        assertEquals("Pause", en.getString(R.string.action_pause))
        assertEquals(
            "Choose a station or podcast to start listening",
            en.getString(R.string.home_two_pane_empty),
        )

        val esUs = contextFor(Locale.forLanguageTag("es-US"))
        assertEquals("Solo Wi-Fi", esUs.getString(R.string.playback_status_wifi_only))
        assertEquals("Reproduciendo", esUs.getString(R.string.playback_status_playing))
        assertEquals("En vivo", esUs.getString(R.string.playback_status_live))
        assertEquals("Cargando…", esUs.getString(R.string.playback_status_buffering))
        assertEquals("Reconectando…", esUs.getString(R.string.playback_status_reconnecting))
        assertEquals("En pausa", esUs.getString(R.string.playback_status_paused))
        assertEquals("No disponible", esUs.getString(R.string.playback_status_unavailable))
        assertEquals("Pista", esUs.getString(R.string.mini_player_sleep_track))
        assertEquals("Abrir Reproduciendo ahora", esUs.getString(R.string.mini_player_open_now_playing))
        assertEquals("Reproducir", esUs.getString(R.string.action_play))
        assertEquals("Pausar", esUs.getString(R.string.action_pause))
        assertEquals(
            "Elige una emisora o un pódcast para empezar a escuchar",
            esUs.getString(R.string.home_two_pane_empty),
        )
    }

    @Test
    fun unsupportedLocaleFallsBackToDefaultEnglish() {
        val fr = contextFor(Locale.FRANCE)
        assertEquals("Explore", fr.getString(R.string.nav_explore))
        assertEquals("Favorites", fr.getString(R.string.nav_favorites))
        assertEquals("Podcasts", fr.getString(R.string.nav_podcasts))
        assertEquals("Sleep", fr.getString(R.string.nav_sleep))
        assertEquals("Live", fr.getString(R.string.playback_status_live))
        assertEquals("Play", fr.getString(R.string.action_play))
        assertEquals("Pause", fr.getString(R.string.action_pause))
    }

    @Test
    fun brandNamesRemainIntactAcrossLocales() {
        for (locale in listOf(Locale.US, Locale.forLanguageTag("es-US"), Locale.FRANCE)) {
            val ctx = contextFor(locale)
            assertEquals("Nipper FM", ctx.getString(R.string.app_name))
            assertEquals("Nipper FM", ctx.getString(R.string.tile_label))
        }
    }

    @Test
    fun mainStringResourcesMatchKeysAndPlaceholders() {
        assertStringResourceParity(
            defaultFile = File("src/main/res/values/strings.xml"),
            localizedFile = File("src/main/res/values-es-rUS/strings.xml"),
        )
    }

    @Test
    fun exploreAndMoodCountryLabelsStaySeparateFromStoredCodesAndTags() {
        val enLocale = Locale.US
        val esUsLocale = Locale.forLanguageTag("es-US")
        val en = contextFor(enLocale)
        val esUs = contextFor(esUsLocale)

        assertEquals("Chill & Ambient", en.getString(MoodCollection.Chill.labelRes()))
        assertEquals("Relax y ambiente", esUs.getString(MoodCollection.Chill.labelRes()))
        assertEquals("ambient", MoodCollection.Chill.tag)

        assertEquals("News & Talk", en.getString(MoodCollection.News.labelRes()))
        assertEquals("Noticias y charla", esUs.getString(MoodCollection.News.labelRes()))
        assertEquals("news", MoodCollection.News.tag)

        assertEquals("Sports", genreDisplayLabel(en.resources, "sports", "Sports"))
        assertEquals("Deportes", genreDisplayLabel(esUs.resources, "sports", "Sports"))

        val france = Country("France", "FR", 10)
        assertEquals("France", countryDisplayName(france, enLocale))
        assertEquals("Francia", countryDisplayName(france, esUsLocale))
        assertEquals("FR", france.code)

        assertEquals("Trending in France", en.getString(R.string.explore_trending_in, countryDisplayName(france, enLocale)))
        assertEquals("Tendencias en Francia", esUs.getString(R.string.explore_trending_in, countryDisplayName(france, esUsLocale)))
        assertEquals("Directory unavailable", en.getString(R.string.explore_directory_unavailable))
        assertEquals("Directorio no disponible", esUs.getString(R.string.explore_directory_unavailable))
        assertEquals("No stations found", en.getString(R.string.explore_no_stations))
        assertEquals("No se encontraron emisoras", esUs.getString(R.string.explore_no_stations))
    }

    @Test
    fun favoritesCustomStreamAndReorderAccessibilityResolveInEnglishAndUsSpanish() {
        val en = contextFor(Locale.US)
        val esUs = contextFor(Locale.forLanguageTag("es-US"))

        assertEquals("Custom order", en.getString(FavoriteSort.Custom.labelRes()))
        assertEquals("Personalizado", esUs.getString(FavoriteSort.Custom.labelRes()))
        assertEquals("Más recientes", esUs.getString(FavoriteSort.RecentlyAdded.labelRes()))
        assertEquals("Últimos escuchados", esUs.getString(FavoriteSort.RecentlyPlayed.labelRes()))
        assertEquals("Custom", FavoriteSort.Custom.name)

        assertEquals("EN DIFERIDO", esUs.getString(R.string.status_chip_replaying))
        assertEquals("Filter country…", en.getString(R.string.explore_picker_filter_country))
        assertEquals("Filter browse genres…", en.getString(R.string.explore_picker_filter_genres))
        assertEquals("Filtrar países…", esUs.getString(R.string.explore_picker_filter_country))
        assertEquals("Filtrar géneros…", esUs.getString(R.string.explore_picker_filter_genres))
        assertEquals(
            "Agrégala a una o más colecciones",
            esUs.getString(R.string.favorites_manage_collections_hint),
        )

        assertEquals("All (3)", en.getString(R.string.favorites_collection_all, 3))
        assertEquals("Todas (3)", esUs.getString(R.string.favorites_collection_all, 3))
        assertEquals("2 of 6 slots used", en.resources.getQuantityString(R.plurals.favorites_car_preset_slots, 6, 2, 6))
        assertEquals("2 de 6 espacios usados", esUs.resources.getQuantityString(R.plurals.favorites_car_preset_slots, 6, 2, 6))
        assertEquals("1 of 1 slot used", en.resources.getQuantityString(R.plurals.favorites_car_preset_slots, 1, 1, 1))
        assertEquals("1 de 1 espacio usado", esUs.resources.getQuantityString(R.plurals.favorites_car_preset_slots, 1, 1, 1))

        assertEquals(
            "Enter a valid http:// or https:// stream URL",
            en.getString(R.string.custom_stream_hint_invalid),
        )
        assertEquals(
            "Ingresa una URL de transmisión http:// o https:// válida",
            esUs.getString(R.string.custom_stream_hint_invalid),
        )

        assertEquals("Move up", en.getString(R.string.reorder_move_up))
        assertEquals("Move to top", en.getString(R.string.reorder_move_to_top))
        assertEquals("Move down", en.getString(R.string.reorder_move_down))
        assertEquals("Move to bottom", en.getString(R.string.reorder_move_to_bottom))

        assertEquals("Subir", esUs.getString(R.string.reorder_move_up))
        assertEquals("Mover al principio", esUs.getString(R.string.reorder_move_to_top))
        assertEquals("Bajar", esUs.getString(R.string.reorder_move_down))
        assertEquals("Mover al final", esUs.getString(R.string.reorder_move_to_bottom))
        assertEquals("Guardar orden", esUs.getString(R.string.reorder_save_order))
    }

    @Test
    fun countryListSortsByLocalizedDisplayNameAndPreservesCodes() {
        val directorySorted = listOf(
            Country("Brazil", "BR", 100),
            Country("Germany", "DE", 200),
            Country("Spain", "ES", 150),
            Country("The United States Of America", "US", 500),
        )

        val esUs = Locale.forLanguageTag("es-US")
        val spanishOrder = sortedCountriesForDisplay(directorySorted, esUs)
        assertEquals(
            listOf("DE", "BR", "ES", "US"),
            spanishOrder.map { it.second.code },
        )
        assertEquals("Alemania", spanishOrder.first().first)

        val englishOrder = sortedCountriesForDisplay(directorySorted, Locale.US)
        assertEquals(
            listOf("BR", "DE", "ES", "US"),
            englishOrder.map { it.second.code },
        )
        assertEquals("United States", englishOrder.last().first)
    }

    @Test
    fun pickerFilterMatchesWithoutAccentsAndMatchesDirectoryCountryName() {
        val esUs = Locale.forLanguageTag("es-US")
        val countries = sortedCountriesForDisplay(
            listOf(
                Country("Germany", "DE", 200),
                Country("Japan", "JP", 120),
                Country("Mexico", "MX", 180),
                Country("Spain", "ES", 150),
            ),
            esUs,
        )

        val mexicoMatches = filterPickerOptions(countries, "mexico") { it.name }
        assertEquals(listOf("MX"), mexicoMatches.map { it.second.code })

        val spainMatches = filterPickerOptions(countries, "espana") { it.name }
        assertEquals(listOf("ES"), spainMatches.map { it.second.code })

        val japanMatches = filterPickerOptions(countries, "japon") { it.name }
        assertEquals(listOf("JP"), japanMatches.map { it.second.code })

        val directoryNameMatches = filterPickerOptions(countries, "germany") { it.name }
        assertEquals(listOf("DE"), directoryNameMatches.map { it.second.code })
    }

    @Test
    fun batch2ViewModelMessagesResolveInEnglishAndUsSpanishIncludingPlurals() {
        val en = contextFor(Locale.US).resources
        val esUs = contextFor(Locale.forLanguageTag("es-US")).resources

        assertEquals(
            "Surprise Me: KEXP",
            UiMessage.StringRes(R.string.msg_surprise_me, listOf("KEXP")).resolve(en),
        )
        assertEquals(
            "Sorpréndeme: KEXP",
            UiMessage.StringRes(R.string.msg_surprise_me, listOf("KEXP")).resolve(esUs),
        )
        assertEquals(
            "No stations loaded to pick from yet.",
            UiMessage.StringRes(R.string.msg_surprise_me_empty).resolve(en),
        )
        assertEquals(
            "Aún no hay emisoras cargadas para elegir.",
            UiMessage.StringRes(R.string.msg_surprise_me_empty).resolve(esUs),
        )
        assertEquals(
            "Created collection “Commute”",
            UiMessage.StringRes(R.string.msg_collection_created, listOf("Commute")).resolve(en),
        )
        assertEquals(
            "Colección “Commute” creada",
            UiMessage.StringRes(R.string.msg_collection_created, listOf("Commute")).resolve(esUs),
        )
        assertEquals(
            "Saved KEXP in 1 collection",
            UiMessage.PluralRes(R.plurals.msg_station_saved_in_collections, 1, listOf("KEXP", 1)).resolve(en),
        )
        assertEquals(
            "Se guardó KEXP en 1 colección",
            UiMessage.PluralRes(R.plurals.msg_station_saved_in_collections, 1, listOf("KEXP", 1)).resolve(esUs),
        )
        assertEquals(
            "Saved KEXP in 3 collections",
            UiMessage.PluralRes(R.plurals.msg_station_saved_in_collections, 3, listOf("KEXP", 3)).resolve(en),
        )
        assertEquals(
            "Se guardó KEXP en 3 colecciones",
            UiMessage.PluralRes(R.plurals.msg_station_saved_in_collections, 3, listOf("KEXP", 3)).resolve(esUs),
        )
        assertEquals(
            "Updated logo for KEXP",
            UiMessage.StringRes(R.string.msg_station_logo_updated, listOf("KEXP")).resolve(en),
        )
        assertEquals(
            "Se actualizó el logotipo de KEXP",
            UiMessage.StringRes(R.string.msg_station_logo_updated, listOf("KEXP")).resolve(esUs),
        )
        assertEquals(
            "Car presets are full (6). Unpin one first.",
            UiMessage.StringRes(R.string.msg_car_presets_full, listOf(6)).resolve(en),
        )
        assertEquals(
            "Los accesos directos del auto están llenos (6). Desfija uno primero.",
            UiMessage.StringRes(R.string.msg_car_presets_full, listOf(6)).resolve(esUs),
        )
        assertEquals(
            "Legacy screen message",
            UiMessage.Literal("Legacy screen message").resolve(esUs),
        )
    }

    companion object {
        private val FORMAT_SPECIFIER = Regex("%(?:(\\d+)\\$)?[-#+ 0,(]*\\d*(?:\\.\\d+)?[a-zA-Z]")

        internal fun assertStringResourceParity(defaultFile: File, localizedFile: File) {
            assertTrue("Missing default resource file: ${defaultFile.path}", defaultFile.exists())
            assertTrue("Missing localized resource file: ${localizedFile.path}", localizedFile.exists())

            val defaultStrings = parseStrings(defaultFile)
            val localizedStrings = parseStrings(localizedFile)

            val expectedTranslatableKeys = defaultStrings.filterValues { it.translatable }.keys
            assertEquals(
                "Translatable keys in ${localizedFile.path} must match ${defaultFile.path}",
                expectedTranslatableKeys,
                localizedStrings.keys,
            )

            for (key in expectedTranslatableKeys) {
                val defaultValue = defaultStrings.getValue(key).value
                val localizedValue = localizedStrings.getValue(key).value
                assertTrue("Empty translation for $key", localizedValue.isNotBlank())
                assertEquals(
                    "Format placeholders must match for $key",
                    extractPlaceholders(defaultValue),
                    extractPlaceholders(localizedValue),
                )
            }
        }

        private data class StringEntry(val value: String, val translatable: Boolean)

        private fun parseStrings(file: File): Map<String, StringEntry> {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val nodes = doc.getElementsByTagName("string")
            val result = linkedMapOf<String, StringEntry>()
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as Element
                val name = el.getAttribute("name")
                val translatable = el.getAttribute("translatable") != "false"
                result[name] = StringEntry(el.textContent, translatable)
            }
            return result
        }

        private fun extractPlaceholders(text: String): List<String> =
            FORMAT_SPECIFIER.findAll(text).map { it.value }.sorted().toList()
    }
}
