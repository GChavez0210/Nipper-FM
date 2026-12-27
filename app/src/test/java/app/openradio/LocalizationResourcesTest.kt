package app.openradio

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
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
