package app.openradio

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import app.openradio.domain.BackupCodec
import app.openradio.domain.BackupPayload
import app.openradio.domain.BufferProfile
import app.openradio.domain.CastErrorDetail
import app.openradio.domain.CastErrorReason
import app.openradio.domain.CastFailureClassifier
import app.openradio.domain.Country
import app.openradio.domain.EqPreset
import app.openradio.domain.FailureKind
import app.openradio.domain.FavoriteSort
import app.openradio.domain.FavoritesLayout
import app.openradio.domain.FeedLoadException
import app.openradio.domain.MoodCollection
import app.openradio.domain.PlaybackErrorClassifier
import app.openradio.domain.PlaybackErrorDetail
import app.openradio.domain.PlaybackErrorKind
import app.openradio.domain.PlaybackErrorReason
import app.openradio.domain.PodcastTag
import app.openradio.domain.SleepSound
import app.openradio.domain.SleepSoundCatalog
import app.openradio.domain.StartTab
import app.openradio.domain.StreamFeed
import app.openradio.playback.SessionKeys
import app.openradio.playback.putCastError
import app.openradio.playback.readCastError
import app.openradio.ui.UiMessage
import app.openradio.ui.countryDisplayName
import app.openradio.ui.filterPickerOptions
import app.openradio.ui.formatHistoryTimestamp
import app.openradio.ui.formatPodcastDate
import app.openradio.ui.formatRoutineTime
import app.openradio.ui.genreDisplayLabel
import app.openradio.ui.labelRes
import app.openradio.ui.localizedAppearanceSummary
import app.openradio.ui.localizedCastError
import app.openradio.ui.localizedEpisodeDuration
import app.openradio.ui.localizedFeedLabel
import app.openradio.ui.localizedFeedQualityBadge
import app.openradio.ui.localizedHourlyDataUsage
import app.openradio.ui.localizedPlaybackError
import app.openradio.ui.localizedPodcastCategoryLabel
import app.openradio.ui.localizedSleepSoundTitle
import app.openradio.ui.podcastFeedErrorMessage
import app.openradio.ui.sleepSoundTitleRes
import app.openradio.ui.sortedCountriesForDisplay
import app.openradio.ui.subtitleRes
import app.openradio.ui.theme.Accent
import app.openradio.ui.theme.AppearancePrefs
import app.openradio.ui.theme.DarkStyle
import app.openradio.ui.theme.ThemeMode
import java.io.File
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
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

    @Test
    fun batch3NowPlayingControlsErrorsAndMessagesResolveInEnglishAndUsSpanish() {
        val en = contextFor(Locale.US).resources
        val esUs = contextFor(Locale.forLanguageTag("es-US")).resources

        assertEquals("Close Now Playing", en.getString(R.string.now_playing_close_desc))
        assertEquals("Cerrar la pantalla de reproducción", esUs.getString(R.string.now_playing_close_desc))
        assertEquals("Live rewind timeline", en.getString(R.string.now_playing_live_rewind_timeline))
        assertEquals("Barra de retroceso en vivo", esUs.getString(R.string.now_playing_live_rewind_timeline))
        assertEquals("Buffered 0:31", en.getString(R.string.now_playing_buffered_window, "0:31"))
        assertEquals("En búfer 0:31", esUs.getString(R.string.now_playing_buffered_window, "0:31"))
        assertEquals("1 minute", en.getQuantityString(R.plurals.sleep_timer_minutes_desc, 1, 1))
        assertEquals("1 minuto", esUs.getQuantityString(R.plurals.sleep_timer_minutes_desc, 1, 1))
        assertEquals("30 minutes", en.getQuantityString(R.plurals.sleep_timer_minutes_desc, 30, 30))
        assertEquals("30 minutos", esUs.getQuantityString(R.plurals.sleep_timer_minutes_desc, 30, 30))

        // Batch 3 AppViewModel snackbar messages
        assertEquals(
            "Switched feed: 320 kbps AAC",
            UiMessage.StringRes(R.string.msg_switched_feed, listOf("320 kbps AAC")).resolve(en),
        )
        assertEquals(
            "Fuente cambiada: 320 kbps AAC",
            UiMessage.StringRes(R.string.msg_switched_feed, listOf("320 kbps AAC")).resolve(esUs),
        )
        assertEquals(
            "Bookmarked “Kind of Blue”",
            UiMessage.StringRes(R.string.msg_track_bookmarked, listOf("Kind of Blue")).resolve(en),
        )
        assertEquals(
            "Canción “Kind of Blue” guardada",
            UiMessage.StringRes(R.string.msg_track_bookmarked, listOf("Kind of Blue")).resolve(esUs),
        )
        assertEquals(
            "No recently played station yet.",
            UiMessage.StringRes(R.string.msg_no_recent_station).resolve(en),
        )
        assertEquals(
            "Aún no hay una emisora reproducida recientemente.",
            UiMessage.StringRes(R.string.msg_no_recent_station).resolve(esUs),
        )

        // Localized playback error mapping
        val wifiErr = PlaybackErrorClassifier.describe(
            failureKind = null,
            deviceHasNetwork = true,
            wifiOnlyBlocked = true,
            bitrateKbps = 128,
        )
        val enWifi = localizedPlaybackError(en, wifiErr)
        val esWifi = localizedPlaybackError(esUs, wifiErr)
        assertEquals("Wi-Fi-only playback active", enWifi.title)
        assertEquals("Reproducción solo por Wi-Fi activa", esWifi.title)
        assertTrue(esWifi.message.contains("MB"))
        assertEquals("Usar datos móviles una vez", esWifi.actionLabel)

        val offlineErr = PlaybackErrorClassifier.describe(
            failureKind = FailureKind.Network,
            deviceHasNetwork = false,
        )
        assertEquals("Sin conexión a internet", localizedPlaybackError(esUs, offlineErr).title)

        val stationErr = PlaybackErrorClassifier.describe(
            failureKind = FailureKind.StaleUrl,
            deviceHasNetwork = true,
        )
        assertEquals("Transmisión de la emisora no disponible", localizedPlaybackError(esUs, stationErr).title)
        assertEquals("Reintentar transmisión", localizedPlaybackError(esUs, stationErr).actionLabel)

        // Localized Cast error mapping
        val castErr = CastFailureClassifier.describe(
            deviceName = "Living Room TV",
            streamUrl = "http://example.com/live.mp3",
            isHls = false,
            codec = "MP3",
            isPodcast = false,
            detailedErrorCode = 102,
            reason = null,
            restoredToPhone = true,
        )
        val (esCastTitle, esCastBody) = localizedCastError(esUs, castErr)
        assertEquals("Cast bloqueó esta transmisión HTTP sin cifrar", esCastTitle)
        assertTrue(esCastBody.contains("Living Room TV"))
        assertTrue(esCastBody.contains("La reproducción se reanudó en este teléfono."))
    }

    @Test
    fun castErrorBundleRoundTripPreservesLocalizationAndFallsBackSafely() {
        val esUs = contextFor(Locale.forLanguageTag("es-US")).resources
        val original = CastFailureClassifier.describe(
            deviceName = "Kitchen Speaker",
            streamUrl = "https://example.com/live.flac",
            isHls = false,
            codec = "FLAC",
            isPodcast = false,
            detailedErrorCode = 204,
            reason = "NOT_SUPPORTED",
            restoredToPhone = true,
        )

        val bundle = Bundle().apply { putCastError(original) }
        val restored = bundle.readCastError()
        assertEquals(original, restored)

        val (esTitle, esBody) = localizedCastError(esUs, restored!!)
        assertEquals("Formato de transmisión no compatible con Cast", esTitle)
        assertTrue(esBody.contains("Kitchen Speaker"))
        assertTrue(esBody.contains("(FLAC)"))
        assertTrue(esBody.contains("La reproducción se reanudó en este teléfono."))

        // Unknown reason string in Bundle must fall back safely without crashing.
        val unknownReasonBundle = Bundle().apply {
            putString(SessionKeys.EXTRA_CAST_ERROR_TITLE, "Fallback title")
            putString(SessionKeys.EXTRA_CAST_ERROR_MESSAGE, "Fallback body")
            putString(SessionKeys.EXTRA_CAST_ERROR_REASON, "FUTURE_UNKNOWN_REASON")
        }
        val unknownRestored = unknownReasonBundle.readCastError()!!
        assertEquals(null, unknownRestored.reason)
        assertEquals("Fallback title" to "Fallback body", localizedCastError(esUs, unknownRestored))
    }

    @Test
    fun allPlaybackErrorReasonsMatchEnglishDomainAndLocalizeToUsSpanish() {
        val en = contextFor(Locale.US).resources
        val esUs = contextFor(Locale.forLanguageTag("es-US")).resources

        val cases = listOf(
            PlaybackErrorClassifier.describe(null, deviceHasNetwork = true, wifiOnlyBlocked = true, bitrateKbps = 128),
            PlaybackErrorClassifier.describe(null, deviceHasNetwork = true, wifiOnlyBlocked = true, bitrateKbps = 0),
            PlaybackErrorClassifier.describe(FailureKind.Network, deviceHasNetwork = false),
            PlaybackErrorClassifier.describe(FailureKind.Network, deviceHasNetwork = true, isPodcast = true, httpStatusCode = 404),
            PlaybackErrorClassifier.describe(FailureKind.Network, deviceHasNetwork = true, isPodcast = true, httpStatusCode = 410),
            PlaybackErrorClassifier.describe(FailureKind.Network, deviceHasNetwork = true, isPodcast = true, httpStatusCode = 500),
            PlaybackErrorClassifier.describe(FailureKind.Network, deviceHasNetwork = true, isPodcast = true),
            PlaybackErrorClassifier.describe(FailureKind.Other, deviceHasNetwork = true, isPodcast = true),
            PlaybackErrorClassifier.describe(FailureKind.BehindLive, deviceHasNetwork = true, isPodcast = true),
            PlaybackErrorClassifier.describe(FailureKind.StaleUrl, deviceHasNetwork = true, isPodcast = false),
            PlaybackErrorClassifier.describe(FailureKind.Other, deviceHasNetwork = true, isPodcast = false),
            PlaybackErrorClassifier.describe(null, deviceHasNetwork = true, isPodcast = false),
        )

        val coveredReasons = cases.mapNotNull { it.reason }.toSet()
        assertEquals(PlaybackErrorReason.entries.toSet(), coveredReasons)

        for (detail in cases) {
            val enLoc = localizedPlaybackError(en, detail)
            assertEquals(detail.title, enLoc.title.replace('’', '\''))
            assertEquals(detail.message, enLoc.message.replace('’', '\''))
            assertEquals(detail.actionLabel, enLoc.actionLabel.replace('’', '\''))

            val esLoc = localizedPlaybackError(esUs, detail)
            assertTrue(esLoc.title.isNotBlank())
            assertTrue(esLoc.message.isNotBlank())
            assertTrue(esLoc.actionLabel.isNotBlank())
            assertNotEquals(detail.title, esLoc.title)
            assertNotEquals(detail.message, esLoc.message)
            assertNotEquals(detail.actionLabel, esLoc.actionLabel)

            if (detail.reason == PlaybackErrorReason.WifiOnlyBlocked && detail.estimatedHourlyMb != null) {
                assertTrue("Expected Spanish MB/h unit in ${esLoc.message}", esLoc.message.contains("MB/h"))
                assertTrue("Unexpected English MB/hr unit in ${esLoc.message}", !esLoc.message.contains("MB/hr"))
            }
            detail.httpStatusCode?.let { code ->
                assertTrue("Expected HTTP $code in ${esLoc.message}", esLoc.message.contains(code.toString()))
            }
        }

        val nullReason = PlaybackErrorDetail(
            kind = PlaybackErrorKind.StationUnavailable,
            title = "Custom title",
            message = "Custom message",
            actionLabel = "Custom action",
            reason = null,
        )
        val fallback = localizedPlaybackError(esUs, nullReason)
        assertEquals("Custom title", fallback.title)
        assertEquals("Custom message", fallback.message)
        assertEquals("Custom action", fallback.actionLabel)
    }

    @Test
    fun allCastErrorReasonsMatchEnglishDomainLocalizeToUsSpanishAndRoundTrip() {
        val en = contextFor(Locale.US).resources
        val esUs = contextFor(Locale.forLanguageTag("es-US")).resources

        val cases = listOf(
            CastFailureClassifier.describe("Living Room TV", "https://ex/a.mp3", false, "MP3", false, 0, "SESSION_START_FAILED", false),
            CastFailureClassifier.describe(null, "https://ex/a.mp3", false, "MP3", false, 0, "SESSION_START_FAILED", true),
            CastFailureClassifier.describe("Studio Speaker", "https://ex/live.m3u8", true, "AAC", false, 304, null, false),
            CastFailureClassifier.describe("Studio Speaker", "http://ex/live.mp3", false, "MP3", false, 102, null, true),
            CastFailureClassifier.describe("Studio Speaker", "https://ex/live.flac", false, "FLAC", false, 204, "NOT_SUPPORTED", false),
            CastFailureClassifier.describe("Studio Speaker", "https://ex/live.ogg", false, null, false, 103, "NOT_SUPPORTED", true),
            CastFailureClassifier.describe("Studio Speaker", "https://ex/live.mp3", false, "MP3", false, 102, null, false),
            CastFailureClassifier.describe("Studio Speaker", "https://ex/ep.mp3", false, "MP3", true, 102, null, true),
            CastFailureClassifier.describe("Studio Speaker", "https://ex/live.mp3", false, "MP3", false, 999, "OTHER", false),
            CastFailureClassifier.describe("Studio Speaker", "https://ex/ep.mp3", false, "MP3", true, 999, "OTHER", true),
        )

        val coveredReasons = cases.mapNotNull { it.reason }.toSet()
        assertEquals(CastErrorReason.entries.toSet(), coveredReasons)

        for (detail in cases) {
            val roundTripped = Bundle().apply { putCastError(detail) }.readCastError()
            assertEquals(detail, roundTripped)

            val (enTitle, enBody) = localizedCastError(en, roundTripped!!)
            assertEquals(detail.title, enTitle.replace('’', '\''))
            assertEquals(detail.message, enBody.replace('’', '\''))

            val (esTitle, esBody) = localizedCastError(esUs, roundTripped)
            assertTrue(esTitle.isNotBlank())
            assertTrue(esBody.isNotBlank())
            assertNotEquals(detail.title, esTitle)
            assertNotEquals(detail.message, esBody)

            detail.codecNote?.let { codec ->
                assertTrue("Expected codec ($codec) in $esBody", esBody.contains("($codec)"))
            }
            if (detail.restoredToPhone) {
                assertTrue(esBody.contains("La reproducción se reanudó en este teléfono."))
            } else {
                assertTrue(!esBody.contains("La reproducción se reanudó en este teléfono."))
            }
            if (detail.reason == CastErrorReason.Unreachable || detail.reason == CastErrorReason.Generic) {
                val expectedWord = if (detail.isPodcast) "episodio" else "emisora"
                assertTrue("Expected '$expectedWord' in $esBody", esBody.contains(expectedWord))
            }
        }
    }

    @Test
    fun streamFeedLabelsQualityBadgesAndHistoryTimestampLocalizeCorrectly() {
        val enLocale = Locale.US
        val esUsLocale = Locale.forLanguageTag("es-US")
        val en = contextFor(enLocale).resources
        val esUs = contextFor(esUsLocale).resources

        val primaryFlac = StreamFeed(
            stationId = "s1",
            label = "Primary • Hi-Res FLAC",
            streamUrl = "https://ex/flac",
            codec = "FLAC",
            bitrateKbps = 1000,
            isHls = false,
            isPrimary = true,
            alternateIndex = null,
        )
        assertEquals("Primary • Hi-Res FLAC", localizedFeedLabel(en, primaryFlac))
        assertEquals("Principal • FLAC de alta resolución", localizedFeedLabel(esUs, primaryFlac))
        assertEquals("FLAC • 1000 kbps (~439 MB/hr)", localizedFeedQualityBadge(en, primaryFlac))
        assertEquals("FLAC • 1000 kbps (~439 MB/h)", localizedFeedQualityBadge(esUs, primaryFlac))

        val altUnknown = StreamFeed(
            stationId = "s2",
            label = "Alt #1",
            streamUrl = "https://ex/stream",
            codec = null,
            bitrateKbps = 128,
            isHls = false,
            isPrimary = false,
            alternateIndex = 1,
        )
        assertEquals("Alt #1", localizedFeedLabel(en, altUnknown))
        assertEquals("Alt. #1", localizedFeedLabel(esUs, altUnknown))
        assertEquals("STREAM • 128 kbps (~56 MB/hr)", localizedFeedQualityBadge(en, altUnknown))
        assertEquals("TRANSMISIÓN • 128 kbps (~56 MB/h)", localizedFeedQualityBadge(esUs, altUnknown))
        assertEquals(
            "Switched feed: STREAM • 128 kbps (~56 MB/hr)",
            UiMessage.SwitchedFeed(altUnknown).resolve(en),
        )
        assertEquals(
            "Fuente cambiada: TRANSMISIÓN • 128 kbps (~56 MB/h)",
            UiMessage.SwitchedFeed(altUnknown).resolve(esUs),
        )

        // History chip copy & locale-appropriate history date order
        assertEquals("Saved tracks", en.getString(R.string.now_playing_saved_tracks))
        assertEquals("Guardadas", esUs.getString(R.string.now_playing_saved_tracks))

        val utc = TimeZone.getTimeZone("UTC")
        val dec28 = Calendar.getInstance(utc).apply {
            set(2026, Calendar.DECEMBER, 28, 17, 45, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        assertEquals("Dec 28, 17:45", formatHistoryTimestamp(en, dec28, enLocale, utc))
        val esDate = formatHistoryTimestamp(esUs, dec28, esUsLocale, utc)
        assertTrue("Expected day-before-month in Spanish date, got: $esDate", esDate.startsWith("28 "))
        assertTrue("Expected 17:45 in Spanish date, got: $esDate", esDate.endsWith(", 17:45"))
    }

    @Test
    fun batch4PodcastLabelsPluralsDatesAndCategoryMapping() {
        val enLocale = Locale.US
        val esUsLocale = Locale.forLanguageTag("es-US")
        val en = contextFor(enLocale).resources
        val esUs = contextFor(esUsLocale).resources

        // Mode labels
        assertEquals("Following", en.getString(R.string.podcasts_mode_following))
        assertEquals("Siguiendo", esUs.getString(R.string.podcasts_mode_following))
        assertEquals("Discover", en.getString(R.string.podcasts_mode_discover))
        assertEquals("Descubrir", esUs.getString(R.string.podcasts_mode_discover))

        // Category display labels stay separate from stored Apple genre tag keys
        val scienceTag = PodcastTag("apple:1533", "Science", 9)
        assertEquals("Science", localizedPodcastCategoryLabel(en, scienceTag))
        assertEquals("Ciencia", localizedPodcastCategoryLabel(esUs, scienceTag))
        assertEquals("apple:1533", scienceTag.tag)

        val customTag = PodcastTag("custom:indie-radio", "Indie Radio", 1)
        assertEquals("Indie Radio", localizedPodcastCategoryLabel(esUs, customTag))

        // Plurals for episode counts, show counts, and OPML imports
        assertEquals("1 episode", en.getQuantityString(R.plurals.podcasts_episode_count, 1, 1))
        assertEquals("2 episodes", en.getQuantityString(R.plurals.podcasts_episode_count, 2, 2))
        assertEquals("1 episodio", esUs.getQuantityString(R.plurals.podcasts_episode_count, 1, 1))
        assertEquals("2 episodios", esUs.getQuantityString(R.plurals.podcasts_episode_count, 2, 2))

        assertEquals("1 show", en.getQuantityString(R.plurals.podcasts_show_count, 1, 1))
        assertEquals("3 shows", en.getQuantityString(R.plurals.podcasts_show_count, 3, 3))
        assertEquals("1 programa", esUs.getQuantityString(R.plurals.podcasts_show_count, 1, 1))
        assertEquals("3 programas", esUs.getQuantityString(R.plurals.podcasts_show_count, 3, 3))

        assertEquals("Imported 1 podcast", UiMessage.PluralRes(R.plurals.podcasts_opml_imported, 1, listOf(1)).resolve(en))
        assertEquals("Imported 4 podcasts", UiMessage.PluralRes(R.plurals.podcasts_opml_imported, 4, listOf(4)).resolve(en))
        assertEquals("Se importó 1 pódcast", UiMessage.PluralRes(R.plurals.podcasts_opml_imported, 1, listOf(1)).resolve(esUs))
        assertEquals("Se importaron 4 pódcasts", UiMessage.PluralRes(R.plurals.podcasts_opml_imported, 4, listOf(4)).resolve(esUs))

        assertEquals("1 podcast is already followed", UiMessage.PluralRes(R.plurals.podcasts_opml_all_already_followed, 1, listOf(1)).resolve(en))
        assertEquals("All 2 podcasts are already followed", UiMessage.PluralRes(R.plurals.podcasts_opml_all_already_followed, 2, listOf(2)).resolve(en))
        assertEquals("Ya sigues 1 pódcast", UiMessage.PluralRes(R.plurals.podcasts_opml_all_already_followed, 1, listOf(1)).resolve(esUs))
        assertEquals("Ya sigues los 2 pódcasts", UiMessage.PluralRes(R.plurals.podcasts_opml_all_already_followed, 2, listOf(2)).resolve(esUs))

        // Podcast episode date formatting: English unchanged ("MMM d, yyyy"), Spanish day-before-month
        val utc = TimeZone.getTimeZone("UTC")
        val dec28 = Calendar.getInstance(utc).apply {
            set(2026, Calendar.DECEMBER, 28, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        assertEquals("Dec 28, 2026", formatPodcastDate(en, dec28, enLocale, utc))
        val esPodDate = formatPodcastDate(esUs, dec28, esUsLocale, utc)
        assertTrue("Expected day-before-month in Spanish podcast date, got: $esPodDate", esPodDate.startsWith("28 "))
        assertTrue("Expected year 2026 in Spanish podcast date, got: $esPodDate", esPodDate.endsWith("2026"))

        // Duration & TalkBack episode action labels
        assertEquals("1h 05m", localizedEpisodeDuration(en, 3_900_000L))
        assertEquals("1 h 05 min", localizedEpisodeDuration(esUs, 3_900_000L))
        assertEquals("12 min", localizedEpisodeDuration(en, 720_000L))
        assertEquals("12 min", localizedEpisodeDuration(esUs, 720_000L))
        assertEquals("45s", localizedEpisodeDuration(en, 45_000L))
        assertEquals("45 s", localizedEpisodeDuration(esUs, 45_000L))

        // One minute must read as well as several, so the Spanish label avoids a verb that changes
        val oneMinute = localizedEpisodeDuration(esUs, 60_000L)
        assertEquals("Tiempo restante: 1 min", esUs.getString(R.string.podcasts_time_left, oneMinute))
        assertEquals("1 min left", en.getString(R.string.podcasts_time_left, localizedEpisodeDuration(en, 60_000L)))

        assertEquals("Play Episode One", en.getString(R.string.podcasts_play_episode_desc, "Episode One"))
        assertEquals("Reproducir Episode One", esUs.getString(R.string.podcasts_play_episode_desc, "Episode One"))
        assertEquals("Resume Episode One", en.getString(R.string.podcasts_resume_episode_desc, "Episode One"))
        assertEquals("Reanudar Episode One", esUs.getString(R.string.podcasts_resume_episode_desc, "Episode One"))
    }

    @Test
    fun batch4PodcastFeedErrorMappingNeverLeaksRawExceptionText() {
        val en = contextFor(Locale.US).resources
        val esUs = contextFor(Locale.forLanguageTag("es-US")).resources

        val rawCases = listOf(
            FeedLoadException.InvalidUrl("ftp://raw-secret-url.local/bad"),
            FeedLoadException.HttpError(404, "Raw Nginx 404 Not Found"),
            FeedLoadException.NetworkError("java.net.UnknownHostException: raw.internal.host"),
            FeedLoadException.MalformedFeed("XmlPullParserException: raw parser detail"),
            RuntimeException("raw unexpected exception payload"),
        )

        for (error in rawCases) {
            val msg = podcastFeedErrorMessage(error)
            val enText = msg.resolve(en)
            val esText = msg.resolve(esUs)
            assertTrue(enText.isNotBlank())
            assertTrue(esText.isNotBlank())
            assertNotEquals(enText, esText)
            assertTrue("Raw exception leaked in EN: $enText", !enText.contains("raw", ignoreCase = true))
            assertTrue("Raw exception leaked in ES: $esText", !esText.contains("raw", ignoreCase = true))
        }

        val http404 = podcastFeedErrorMessage(FeedLoadException.HttpError(404, "Not Found"))
        assertEquals("Feed server returned HTTP 404.", http404.resolve(en))
        assertEquals("El servidor de la fuente devolvió HTTP 404.", http404.resolve(esUs))

        val catErr = UiMessage.PodcastCategoryLoadError(PodcastTag("apple:1533", "Science"))
        assertEquals("Couldn’t load shows for Science.", catErr.resolve(en))
        assertEquals("No se pudieron cargar los programas de Ciencia.", catErr.resolve(esUs))
    }

    @Test
    fun batch5SleepSoundsTimerAndCreditsLocalizationAndUnchangedIds() {
        val en = contextFor(Locale.US).resources
        val esUs = contextFor(Locale.forLanguageTag("es-US")).resources

        val manifestFile = File("src/main/assets/${SleepSoundCatalog.ASSET_NAME}")
        val sounds = SleepSoundCatalog.parse(manifestFile.readText())
        assertEquals(12, sounds.size)

        val expectedIds = listOf(
            "rain",
            "rain-roof",
            "thunderstorm",
            "ocean",
            "campfire",
            "night",
            "fan",
            "forest",
            "river",
            "white-noise",
            "pink-noise",
            "brown-noise",
        )
        assertEquals(expectedIds, sounds.map { it.id })

        val expectedSpanish = mapOf(
            "rain" to "Lluvia",
            "rain-roof" to "Lluvia en el techo",
            "thunderstorm" to "Tormenta eléctrica",
            "ocean" to "Olas del mar",
            "campfire" to "Fogata",
            "night" to "Ambiente nocturno",
            "fan" to "Aire acondicionado",
            "forest" to "Ambiente de bosque",
            "river" to "Agua de río suave",
            "white-noise" to "Ruido blanco",
            "pink-noise" to "Ruido rosa",
            "brown-noise" to "Ruido marrón",
        )

        for (sound in sounds) {
            assertTrue("Missing title mapping for ${sound.id}", sleepSoundTitleRes(sound.id) != null)
            // English display title matches bundled manifest exactly; asset IDs and raw res stay untouched.
            assertEquals(sound.title, localizedSleepSoundTitle(en, sound))
            assertEquals(expectedSpanish.getValue(sound.id), localizedSleepSoundTitle(esUs, sound))
            assertNotEquals(sound.title, localizedSleepSoundTitle(esUs, sound))
            assertEquals("CC0 1.0", sound.license)
            assertTrue(sound.creator.isNotBlank())
        }

        // Unknown ID falls back safely to its manifest title.
        val unknown = SleepSound(
            id = "custom-wind",
            title = "Mountain Wind",
            res = "sleep_rain",
            durationMs = 10_000L,
            license = "CC0 1.0",
            creator = "Test",
        )
        assertEquals("Mountain Wind", localizedSleepSoundTitle(esUs, unknown))

        // Sleep screen controls, countdown, TalkBack, and timer plurals (1 min and plural).
        assertEquals("Timer", en.getString(R.string.sleep_timer_pill_idle))
        assertEquals("Temporizador", esUs.getString(R.string.sleep_timer_pill_idle))
        assertEquals("Sleep timer, 1:00 remaining", en.getString(R.string.sleep_timer_pill_active_desc, "1:00"))
        assertEquals("Temporizador de apagado, tiempo restante: 1:00", esUs.getString(R.string.sleep_timer_pill_active_desc, "1:00"))
        assertEquals("Temporizador de apagado, tiempo restante: 1:00", esUs.getString(R.string.now_playing_sleep_timer_left_desc, "1:00"))
        assertEquals("Fading in 14:59", en.getString(R.string.sleep_sounds_fading_in, "14:59"))
        assertEquals("Se apaga en 14:59", esUs.getString(R.string.sleep_sounds_fading_in, "14:59"))
        assertEquals("Playing softly", en.getString(R.string.sleep_sounds_playing_softly))
        assertEquals("Reproduciendo a bajo volumen", esUs.getString(R.string.sleep_sounds_playing_softly))
        assertEquals("ACTIVE", en.getString(R.string.sleep_sounds_badge_active))
        assertEquals("ACTIVO", esUs.getString(R.string.sleep_sounds_badge_active))
        assertEquals("PAUSED", en.getString(R.string.sleep_sounds_badge_paused))
        assertEquals("EN PAUSA", esUs.getString(R.string.sleep_sounds_badge_paused))
        assertEquals("Rain, playing, tap to pause", en.getString(R.string.sleep_sound_tile_playing_desc, "Rain"))
        assertEquals("Lluvia, reproduciendo, toca para pausar", esUs.getString(R.string.sleep_sound_tile_playing_desc, "Lluvia"))
        assertEquals("Rain, paused, tap to resume", en.getString(R.string.sleep_sound_tile_paused_desc, "Rain"))
        assertEquals("Lluvia, en pausa, toca para reanudar", esUs.getString(R.string.sleep_sound_tile_paused_desc, "Lluvia"))
        assertEquals("Rain, tap to play", en.getString(R.string.sleep_sound_tile_idle_desc, "Rain"))
        assertEquals("Lluvia, toca para reproducir", esUs.getString(R.string.sleep_sound_tile_idle_desc, "Lluvia"))
        assertEquals("Nipper FM Sleep", en.getString(R.string.sleep_notification_artist))
        assertEquals("Nipper FM Sueño", esUs.getString(R.string.sleep_notification_artist))
        assertEquals("1 minute", en.getQuantityString(R.plurals.sleep_timer_minutes_desc, 1, 1))
        assertEquals("1 minuto", esUs.getQuantityString(R.plurals.sleep_timer_minutes_desc, 1, 1))
        assertEquals("15 minutes", en.getQuantityString(R.plurals.sleep_timer_minutes_desc, 15, 15))
        assertEquals("15 minutos", esUs.getQuantityString(R.plurals.sleep_timer_minutes_desc, 15, 15))

        // Sleep credits labels keep licenses, creator names, and URLs intact.
        assertEquals("Sleep sound credits", en.getString(R.string.sleep_credits_title))
        assertEquals("Créditos de sonidos", esUs.getString(R.string.sleep_credits_title))
        assertTrue(esUs.getString(R.string.sleep_credits_intro).contains("CC0 1.0 (Public Domain Dedication)"))
        assertTrue(esUs.getString(R.string.sleep_credits_intro).contains("ffmpeg anoisesrc"))
        assertEquals("Creator: kvgarlic", en.getString(R.string.sleep_credits_creator, "kvgarlic"))
        assertEquals("Creador: kvgarlic", esUs.getString(R.string.sleep_credits_creator, "kvgarlic"))
        assertEquals("Licence: CC0 1.0", en.getString(R.string.sleep_credits_license, "CC0 1.0"))
        assertEquals("Licencia: CC0 1.0", esUs.getString(R.string.sleep_credits_license, "CC0 1.0"))
        assertEquals("Source: https://freesound.org/s/849800/", en.getString(R.string.sleep_credits_source, "https://freesound.org/s/849800/"))
        assertEquals("Fuente: https://freesound.org/s/849800/", esUs.getString(R.string.sleep_credits_source, "https://freesound.org/s/849800/"))
    }

    @Test
    fun batch6SettingsAudioRoutinesAboutAndBackupLocalization() {
        val enLocale = Locale.US
        val esUsLocale = Locale.forLanguageTag("es-US")
        val en = contextFor(enLocale).resources
        val esUs = contextFor(esUsLocale).resources

        // Theme, dark style, accent, buffer, EQ, start tab, and layout enums match English and localize cleanly.
        for (mode in ThemeMode.entries) {
            assertEquals(mode.label, en.getString(mode.labelRes()))
            assertNotEquals(mode.label, esUs.getString(mode.labelRes()))
        }
        for (style in DarkStyle.entries) {
            assertEquals(style.label, en.getString(style.labelRes()))
            assertEquals(style.subtitle, en.getString(style.subtitleRes()))
            assertNotEquals(style.label, esUs.getString(style.labelRes()))
            assertNotEquals(style.subtitle, esUs.getString(style.subtitleRes()))
        }
        for (accent in Accent.entries) {
            assertEquals(accent.label, en.getString(accent.labelRes()))
            assertTrue(esUs.getString(accent.labelRes()).isNotBlank())
        }
        assertEquals("OffWhite", Accent.OffWhite.name)
        assertEquals("Grafito", esUs.getString(Accent.OffWhite.labelRes()))

        for (profile in BufferProfile.entries) {
            assertEquals(profile.label, en.getString(profile.labelRes()))
            assertEquals(profile.subtitle, en.getString(profile.subtitleRes()))
            assertNotEquals(profile.label, esUs.getString(profile.labelRes()))
        }
        for (preset in EqPreset.entries) {
            assertEquals(preset.label, en.getString(preset.labelRes()))
            assertNotEquals(preset.label, esUs.getString(preset.labelRes()))
        }
        assertEquals("FM cálida", esUs.getString(R.string.eq_preset_warm_broadcast))
        assertEquals("Desliza para cambiar", esUs.getString(R.string.eq_swipe_hint))
        // Playback resumes on reconnection, not on disconnection.
        assertEquals(
            "Reanuda la reproducción si el dispositivo de audio se vuelve a conectar poco después de desconectarse.",
            esUs.getString(R.string.settings_resume_headset_sub),
        )
        for (tab in StartTab.entries) {
            assertEquals(tab.label, en.getString(tab.labelRes()))
            assertNotEquals(tab.label, esUs.getString(tab.labelRes()))
        }
        for (layout in FavoritesLayout.entries) {
            assertEquals(layout.label, en.getString(layout.labelRes()))
            assertNotEquals(layout.label, esUs.getString(layout.labelRes()))
        }

        // Backup codec keeps stable enum keys while Restore preview localizes appearance summary.
        val payload = BackupPayload(
            themeMode = ThemeMode.System.name,
            darkStyle = DarkStyle.Obsidian.name,
            accent = Accent.OffWhite.name,
        )
        val roundTripped = BackupCodec.decode(BackupCodec.encode(payload))
        assertEquals(AppearancePrefs(ThemeMode.System, DarkStyle.Obsidian, Accent.OffWhite), roundTripped.toAppearancePrefs())
        assertEquals("System • Soft Dark • Graphite", localizedAppearanceSummary(en, roundTripped.toAppearancePrefs()))
        assertEquals("Sistema • Oscuro suave • Grafito", localizedAppearanceSummary(esUs, roundTripped.toAppearancePrefs()))

        // 12/24-hour routine time formatting across locales.
        assertEquals("07:05", formatRoutineTime(7, 5, is24Hour = true, locale = enLocale))
        assertEquals("07:05", formatRoutineTime(7, 5, is24Hour = true, locale = esUsLocale))
        assertEquals("19:30", formatRoutineTime(19, 30, is24Hour = true, locale = esUsLocale))
        assertEquals("7:05 AM", formatRoutineTime(7, 5, is24Hour = false, locale = enLocale))
        assertEquals("7:30 PM", formatRoutineTime(19, 30, is24Hour = false, locale = enLocale))
        val esMorning = formatRoutineTime(7, 5, is24Hour = false, locale = esUsLocale)
        assertTrue("Expected 7:05 in Spanish 12h time, got: $esMorning", esMorning.startsWith("7:05"))
        assertTrue("Expected AM marker in Spanish 12h time, got: $esMorning", esMorning.contains("a", ignoreCase = true))

        // Diagnostics plurals, hourly usage unit, invalid-input hint, About, and ViewModel messages.
        assertEquals("1 entry.", en.getQuantityString(R.plurals.settings_diagnostics_entries, 1, 1))
        assertEquals("3 entries.", en.getQuantityString(R.plurals.settings_diagnostics_entries, 3, 3))
        assertEquals("1 registro.", esUs.getQuantityString(R.plurals.settings_diagnostics_entries, 1, 1))
        assertEquals("3 registros.", esUs.getQuantityString(R.plurals.settings_diagnostics_entries, 3, 3))

        assertEquals(
            "~56 MB/hr at 128 kbps on mobile data.",
            en.getString(R.string.settings_usage_rate_note, localizedHourlyDataUsage(en, 128)),
        )
        assertEquals(
            "~56 MB/h a 128 kbps con datos móviles.",
            esUs.getString(R.string.settings_usage_rate_note, localizedHourlyDataUsage(esUs, 128)),
        )

        assertEquals("Select at least one day to save.", en.getString(R.string.routines_days_required_hint))
        assertEquals("Selecciona al menos un día para guardar.", esUs.getString(R.string.routines_days_required_hint))
        assertEquals("About", en.getString(R.string.about_title))
        assertEquals("Acerca de", esUs.getString(R.string.about_title))
        assertEquals("Sleep sound credits", en.getString(R.string.about_sleep_credits))
        assertEquals("Créditos de los sonidos para dormir", esUs.getString(R.string.about_sleep_credits))

        assertEquals("Data usage counters reset.", UiMessage.StringRes(R.string.msg_data_usage_reset).resolve(en))
        assertEquals("Se restablecieron los contadores de uso de datos.", UiMessage.StringRes(R.string.msg_data_usage_reset).resolve(esUs))
        assertEquals("Playback error log cleared.", UiMessage.StringRes(R.string.msg_error_log_cleared).resolve(en))
        assertEquals("Se borró el registro de errores de reproducción.", UiMessage.StringRes(R.string.msg_error_log_cleared).resolve(esUs))
        assertEquals("Backup restored (replaced setup).", UiMessage.StringRes(R.string.msg_backup_restored_replaced).resolve(en))
        assertEquals("Copia de seguridad restaurada (se reemplazó la configuración).", UiMessage.StringRes(R.string.msg_backup_restored_replaced).resolve(esUs))
        assertEquals("Backup merged with your current setup.", UiMessage.StringRes(R.string.msg_backup_merged).resolve(en))
        assertEquals("Copia de seguridad combinada con tu configuración actual.", UiMessage.StringRes(R.string.msg_backup_merged).resolve(esUs))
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

            val defaultPlurals = parsePlurals(defaultFile)
            val localizedPlurals = parsePlurals(localizedFile)
            assertEquals(
                "Plurals keys in ${localizedFile.path} must match ${defaultFile.path}",
                defaultPlurals.keys,
                localizedPlurals.keys,
            )
            for ((key, defaultItems) in defaultPlurals) {
                val localizedItems = localizedPlurals.getValue(key)
                assertTrue("Spanish plural $key must define 'one'", localizedItems.containsKey("one"))
                assertTrue("Spanish plural $key must define 'other'", localizedItems.containsKey("other"))
                val defaultOther = defaultItems.getValue("other")
                for ((qty, text) in localizedItems) {
                    assertTrue("Empty plural item $key[$qty]", text.isNotBlank())
                    assertEquals(
                        "Plural placeholders must match for $key[$qty]",
                        extractPlaceholders(defaultOther),
                        extractPlaceholders(text),
                    )
                }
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

        private fun parsePlurals(file: File): Map<String, Map<String, String>> {
            val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
            val nodes = doc.getElementsByTagName("plurals")
            val result = linkedMapOf<String, Map<String, String>>()
            for (i in 0 until nodes.length) {
                val el = nodes.item(i) as Element
                val name = el.getAttribute("name")
                val items = linkedMapOf<String, String>()
                val children = el.getElementsByTagName("item")
                for (j in 0 until children.length) {
                    val item = children.item(j) as Element
                    items[item.getAttribute("quantity")] = item.textContent
                }
                result[name] = items
            }
            return result
        }

        private fun extractPlaceholders(text: String): List<String> =
            FORMAT_SPECIFIER.findAll(text).map { it.value }.sorted().toList()
    }
}
