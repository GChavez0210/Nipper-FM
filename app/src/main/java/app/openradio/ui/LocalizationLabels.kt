package app.openradio.ui

import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import app.openradio.R
import app.openradio.domain.BufferProfile
import app.openradio.domain.CastErrorDetail
import app.openradio.domain.CastErrorReason
import app.openradio.domain.Country
import app.openradio.domain.CustomStreamBuilder
import app.openradio.domain.DataUsageEstimator
import app.openradio.domain.EqPreset
import app.openradio.domain.FavoriteSort
import app.openradio.domain.FavoritesLayout
import app.openradio.domain.FeedLoadException
import app.openradio.domain.MoodCollection
import app.openradio.domain.OnAirEntry
import app.openradio.domain.PlaybackErrorDetail
import app.openradio.domain.PlaybackErrorReason
import app.openradio.domain.PlaybackStatus
import app.openradio.domain.PodcastTag
import app.openradio.domain.SleepSound
import app.openradio.domain.StartTab
import app.openradio.domain.Station
import app.openradio.domain.StreamFeed
import app.openradio.ui.theme.Accent
import app.openradio.ui.theme.AppearancePrefs
import app.openradio.ui.theme.DarkStyle
import app.openradio.ui.theme.ThemeMode
import java.text.Collator
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private val combiningMarks = Regex("\\p{Mn}+")

/** Lets messages take a [Station] as an argument and show its name in the current language. */
private fun displayArgs(resources: Resources, args: List<Any>): Array<Any> =
    args.map { if (it is Station) localizedStationName(resources, it) else it }.toTypedArray()

sealed interface UiMessage {
    data class Literal(val text: String) : UiMessage

    data class StringRes(
        @param:androidx.annotation.StringRes val resId: Int,
        val args: List<Any> = emptyList(),
    ) : UiMessage

    data class PluralRes(
        @param:PluralsRes val resId: Int,
        val quantity: Int,
        val args: List<Any> = emptyList(),
    ) : UiMessage

    data class SwitchedFeed(val feed: StreamFeed) : UiMessage

    data class PodcastCategoryLoadError(val tag: PodcastTag) : UiMessage

    fun resolve(resources: Resources): String = when (this) {
        is Literal -> text
        is StringRes -> if (args.isEmpty()) {
            resources.getString(resId)
        } else {
            resources.getString(resId, *displayArgs(resources, args))
        }
        is PluralRes -> if (args.isEmpty()) {
            resources.getQuantityString(resId, quantity)
        } else {
            resources.getQuantityString(resId, quantity, *displayArgs(resources, args))
        }
        is SwitchedFeed -> resources.getString(
            R.string.msg_switched_feed,
            localizedFeedQualityBadge(resources, feed),
        )
        is PodcastCategoryLoadError -> resources.getString(
            R.string.podcasts_error_load_shows_for_tag,
            localizedPodcastCategoryLabel(resources, tag),
        )
    }
}

@StringRes
fun MoodCollection.labelRes(): Int = when (this) {
    MoodCollection.Chill -> R.string.mood_chill
    MoodCollection.Focus -> R.string.mood_focus
    MoodCollection.LateNight -> R.string.mood_late_night
    MoodCollection.Jazz -> R.string.mood_jazz
    MoodCollection.Classical -> R.string.mood_classical
    MoodCollection.Rock -> R.string.mood_rock
    MoodCollection.Electronic -> R.string.mood_electronic
    MoodCollection.News -> R.string.mood_news
}

@StringRes
fun FavoriteSort.labelRes(): Int = when (this) {
    FavoriteSort.RecentlyAdded -> R.string.sort_recently_added
    FavoriteSort.Name -> R.string.sort_name
    FavoriteSort.Country -> R.string.sort_country
    FavoriteSort.RecentlyPlayed -> R.string.sort_recently_played
    FavoriteSort.Custom -> R.string.sort_custom
}

@StringRes
fun genreLabelRes(tag: String): Int? = when (tag.lowercase(Locale.ROOT)) {
    "electronic" -> R.string.genre_electronic
    "classical" -> R.string.genre_classical
    "latin" -> R.string.genre_latin
    "alternative" -> R.string.genre_alternative
    "ambient" -> R.string.genre_ambient
    "oldies" -> R.string.genre_oldies
    "news" -> R.string.genre_news
    "talk" -> R.string.genre_talk
    "sports" -> R.string.genre_sports
    else -> null
}

fun genreDisplayLabel(resources: Resources, tag: String, fallback: String): String =
    genreLabelRes(tag)?.let(resources::getString) ?: fallback

@Composable
fun localizedGenreLabel(tag: String, fallback: String): String =
    genreLabelRes(tag)?.let { stringResource(it) } ?: fallback

/**
 * Returns a localized display name for [country] while keeping [Country.code] untouched for API queries.
 */
fun countryDisplayName(country: Country, locale: Locale = Locale.getDefault()): String {
    val code = country.code.trim().uppercase(Locale.ROOT)
    if (code.length != 2 || code.any { it !in 'A'..'Z' }) return country.name
    val display = runCatching {
        Locale.Builder().setRegion(code).build().getDisplayCountry(locale)
    }.getOrNull().orEmpty()
    return if (display.isNotBlank() && !display.equals(code, ignoreCase = true)) display else country.name
}

fun sortedCountriesForDisplay(
    countries: List<Country>,
    locale: Locale = Locale.getDefault(),
): List<Pair<String, Country>> {
    val collator = Collator.getInstance(locale)
    return countries
        .map { countryDisplayName(it, locale) to it }
        .sortedWith { (a, _), (b, _) -> collator.compare(a, b) }
}

fun normalizePickerQuery(text: String): String =
    Normalizer.normalize(text.trim(), Normalizer.Form.NFD)
        .replace(combiningMarks, "")
        .lowercase(Locale.ROOT)

fun <T> filterPickerOptions(
    options: List<Pair<String, T>>,
    query: String,
    extraSearchText: (T) -> String? = { null },
): List<Pair<String, T>> {
    val normalizedQuery = normalizePickerQuery(query)
    if (normalizedQuery.isEmpty()) return options
    return options.filter { (label, value) ->
        normalizePickerQuery(label).contains(normalizedQuery) ||
            extraSearchText(value)?.let { normalizePickerQuery(it).contains(normalizedQuery) } == true
    }
}

fun localizedHourlyDataUsage(resources: Resources, bitrateKbps: Int): String? {
    val mb = DataUsageEstimator.estimateMbPerHour(bitrateKbps) ?: return null
    return resources.getString(R.string.data_usage_hourly_mb, mb)
}

fun localizedFeedLabel(resources: Resources, feed: StreamFeed): String {
    val base = when {
        feed.isPrimary -> resources.getString(R.string.stream_feed_primary)
        feed.alternateIndex != null -> resources.getString(R.string.stream_feed_alt, feed.alternateIndex)
        else -> return feed.label
    }
    return if (feed.isFlac) {
        resources.getString(R.string.stream_feed_hires_flac_format, base)
    } else {
        base
    }
}

fun localizedFeedQualityBadge(resources: Resources, feed: StreamFeed): String {
    val codec = when {
        feed.isFlac -> "FLAC"
        !feed.codec.isNullOrBlank() && !feed.codec.equals("UNKNOWN", ignoreCase = true) ->
            feed.codec.uppercase(Locale.ROOT)
        feed.isHls -> "HLS"
        else -> resources.getString(R.string.stream_feed_generic_codec)
    }
    val br = if (feed.bitrateKbps > 0) " • ${feed.bitrateKbps} kbps" else ""
    val usage = localizedHourlyDataUsage(resources, feed.bitrateKbps)?.let { " ($it)" }.orEmpty()
    return "$codec$br$usage"
}

fun formatHistoryTimestamp(
    resources: Resources,
    timestampMs: Long,
    locale: Locale = Locale.getDefault(),
    timeZone: TimeZone = TimeZone.getDefault(),
): String {
    val formatter = SimpleDateFormat(
        resources.getString(R.string.now_playing_history_date_pattern),
        locale,
    ).apply { this.timeZone = timeZone }
    return formatter.format(Date(timestampMs))
}

data class LocalizedPlaybackError(
    val title: String,
    val message: String,
    val actionLabel: String,
)

fun localizedPlaybackError(resources: Resources, detail: PlaybackErrorDetail): LocalizedPlaybackError =
    when (detail.reason) {
        PlaybackErrorReason.WifiOnlyBlocked -> {
            val usage = detail.estimatedHourlyMb?.let { resources.getString(R.string.data_usage_hourly_mb, it) }
                ?: detail.estimatedHourlyUsage
            LocalizedPlaybackError(
                title = resources.getString(R.string.playback_error_wifi_only_title),
                message = if (usage != null) {
                    resources.getString(R.string.playback_error_wifi_only_body_with_usage, usage)
                } else {
                    resources.getString(R.string.playback_error_wifi_only_body)
                },
                actionLabel = resources.getString(R.string.playback_error_wifi_only_action),
            )
        }
        PlaybackErrorReason.LostConnectivity -> LocalizedPlaybackError(
            title = resources.getString(R.string.playback_error_offline_title),
            message = resources.getString(R.string.playback_error_offline_body),
            actionLabel = resources.getString(R.string.playback_error_offline_action),
        )
        PlaybackErrorReason.PodcastNotFound -> LocalizedPlaybackError(
            title = resources.getString(R.string.playback_error_podcast_not_found_title),
            message = resources.getString(
                R.string.playback_error_podcast_not_found_body,
                detail.httpStatusCode ?: 404,
            ),
            actionLabel = resources.getString(R.string.action_retry),
        )
        PlaybackErrorReason.PodcastHttpError -> LocalizedPlaybackError(
            title = resources.getString(R.string.playback_error_podcast_http_title),
            message = resources.getString(
                R.string.playback_error_podcast_http_body,
                detail.httpStatusCode ?: 500,
            ),
            actionLabel = resources.getString(R.string.action_retry),
        )
        PlaybackErrorReason.PodcastUnreachable -> LocalizedPlaybackError(
            title = resources.getString(R.string.playback_error_podcast_unreachable_title),
            message = resources.getString(R.string.playback_error_podcast_unreachable_body),
            actionLabel = resources.getString(R.string.action_retry),
        )
        PlaybackErrorReason.PodcastUnsupported -> LocalizedPlaybackError(
            title = resources.getString(R.string.playback_error_podcast_unsupported_title),
            message = resources.getString(R.string.playback_error_podcast_unsupported_body),
            actionLabel = resources.getString(R.string.action_retry),
        )
        PlaybackErrorReason.PodcastStopped -> LocalizedPlaybackError(
            title = resources.getString(R.string.playback_error_podcast_stopped_title),
            message = resources.getString(R.string.playback_error_podcast_stopped_body),
            actionLabel = resources.getString(R.string.action_retry),
        )
        PlaybackErrorReason.StationUnavailable -> LocalizedPlaybackError(
            title = resources.getString(R.string.playback_error_station_unavailable_title),
            message = resources.getString(R.string.playback_error_station_unavailable_body),
            actionLabel = resources.getString(R.string.playback_error_retry_stream),
        )
        PlaybackErrorReason.StationUnsupported -> LocalizedPlaybackError(
            title = resources.getString(R.string.playback_error_station_unsupported_title),
            message = resources.getString(R.string.playback_error_station_unsupported_body),
            actionLabel = resources.getString(R.string.playback_error_try_alternate_feed),
        )
        PlaybackErrorReason.StationInterrupted -> LocalizedPlaybackError(
            title = resources.getString(R.string.playback_error_station_interrupted_title),
            message = resources.getString(R.string.playback_error_station_interrupted_body),
            actionLabel = resources.getString(R.string.action_retry),
        )
        null -> LocalizedPlaybackError(detail.title, detail.message, detail.actionLabel)
    }

fun localizedCastError(resources: Resources, error: CastErrorDetail): Pair<String, String> {
    val reason = error.reason ?: return error.title to error.message
    val target = error.targetName ?: resources.getString(R.string.cast_device_fallback)
    val base = when (reason) {
        CastErrorReason.SessionStartFailed ->
            resources.getString(R.string.cast_error_connect_title, target) to
                resources.getString(R.string.cast_error_connect_body, target)
        CastErrorReason.HlsBlocked ->
            resources.getString(R.string.cast_error_hls_title) to
                resources.getString(R.string.cast_error_hls_body, target)
        CastErrorReason.PlainHttpBlocked ->
            resources.getString(R.string.cast_error_http_title) to
                resources.getString(R.string.cast_error_http_body, target)
        CastErrorReason.FormatNotSupported -> {
            val codec = error.codecNote
            resources.getString(R.string.cast_error_format_title) to if (codec != null) {
                resources.getString(R.string.cast_error_format_body_with_codec, target, codec)
            } else {
                resources.getString(R.string.cast_error_format_body, target)
            }
        }
        CastErrorReason.Unreachable ->
            resources.getString(R.string.cast_error_unreachable_title) to resources.getString(
                if (error.isPodcast) R.string.cast_error_unreachable_body_episode
                else R.string.cast_error_unreachable_body_station,
                target,
            )
        CastErrorReason.Generic ->
            resources.getString(R.string.cast_error_generic_title, target) to resources.getString(
                if (error.isPodcast) R.string.cast_error_generic_body_episode
                else R.string.cast_error_generic_body_station,
                target,
            )
    }
    return if (error.restoredToPhone) {
        base.first to "${base.second} ${resources.getString(R.string.cast_error_resumed_on_phone)}"
    } else {
        base
    }
}

@StringRes
fun podcastCategoryLabelRes(tag: String): Int? = when (tag.trim().lowercase(Locale.ROOT)) {
    "apple:1489", "news" -> R.string.podcast_category_news
    "apple:1318", "technology" -> R.string.podcast_category_technology
    "apple:1303", "comedy" -> R.string.podcast_category_comedy
    "apple:1488", "true-crime" -> R.string.podcast_category_true_crime
    "apple:1324", "society-culture" -> R.string.podcast_category_society_culture
    "apple:1321", "business" -> R.string.podcast_category_business
    "apple:1533", "science" -> R.string.podcast_category_science
    "apple:1487", "history" -> R.string.podcast_category_history
    "apple:1512", "health-fitness" -> R.string.podcast_category_health_fitness
    "apple:1545", "sports" -> R.string.podcast_category_sports
    "apple:1301", "arts" -> R.string.podcast_category_arts
    "apple:1304", "education" -> R.string.podcast_category_education
    "apple:1310", "music" -> R.string.podcast_category_music
    "apple:1309", "tv-film" -> R.string.podcast_category_tv_film
    "apple:1483", "fiction" -> R.string.podcast_category_fiction
    else -> null
}

/** Localizes known podcast category tags while leaving [PodcastTag.tag] untouched for API calls. */
fun localizedPodcastCategoryLabel(resources: Resources, tag: PodcastTag): String =
    podcastCategoryLabelRes(tag.tag)?.let(resources::getString) ?: tag.title

fun formatPodcastDate(
    resources: Resources,
    timestampMs: Long,
    locale: Locale = Locale.getDefault(),
    timeZone: TimeZone = TimeZone.getDefault(),
): String {
    val formatter = SimpleDateFormat(
        resources.getString(R.string.podcasts_episode_date_pattern),
        locale,
    ).apply { this.timeZone = timeZone }
    return formatter.format(Date(timestampMs))
}

fun localizedEpisodeDuration(resources: Resources, ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val secs = totalSec % 60L
    return when {
        hours > 0L -> resources.getString(R.string.podcasts_duration_hours_minutes, hours, mins)
        mins > 0L -> resources.getString(R.string.podcasts_duration_minutes, mins)
        else -> resources.getString(R.string.podcasts_duration_seconds, secs)
    }
}

/** Maps podcast RSS/OPML load exceptions to localized resource messages without leaking raw text. */
fun podcastFeedErrorMessage(error: Throwable): UiMessage = when (error) {
    is FeedLoadException.InvalidUrl -> UiMessage.StringRes(R.string.podcasts_error_invalid_rss_url)
    is FeedLoadException.HttpError -> UiMessage.StringRes(R.string.podcasts_error_feed_http, listOf(error.code))
    is FeedLoadException.NetworkError -> UiMessage.StringRes(R.string.podcasts_error_feed_network)
    is FeedLoadException.MalformedFeed -> UiMessage.StringRes(R.string.podcasts_error_feed_malformed)
    else -> UiMessage.StringRes(R.string.podcasts_error_read_rss)
}

@StringRes
fun sleepSoundTitleRes(id: String): Int? = when (id) {
    "rain" -> R.string.sleep_sound_rain
    "rain-roof" -> R.string.sleep_sound_rain_roof
    "thunderstorm" -> R.string.sleep_sound_thunderstorm
    "ocean" -> R.string.sleep_sound_ocean
    "campfire" -> R.string.sleep_sound_campfire
    "night" -> R.string.sleep_sound_night
    "fan" -> R.string.sleep_sound_fan
    "forest" -> R.string.sleep_sound_forest
    "river" -> R.string.sleep_sound_river
    "white-noise" -> R.string.sleep_sound_white_noise
    "pink-noise" -> R.string.sleep_sound_pink_noise
    "brown-noise" -> R.string.sleep_sound_brown_noise
    else -> null
}

/** Localizes bundled sleep sound titles while keeping [SleepSound.id] and asset metadata intact. */
fun localizedSleepSoundTitle(resources: Resources, sound: SleepSound): String =
    sleepSoundTitleRes(sound.id)?.let(resources::getString) ?: sound.title

@StringRes
fun ThemeMode.labelRes(): Int = when (this) {
    ThemeMode.System -> R.string.theme_mode_system
    ThemeMode.Dark -> R.string.theme_mode_dark
    ThemeMode.Light -> R.string.theme_mode_light
}

@StringRes
fun DarkStyle.labelRes(): Int = when (this) {
    DarkStyle.Obsidian -> R.string.dark_style_obsidian
    DarkStyle.TrueBlack -> R.string.dark_style_true_black
}

@StringRes
fun DarkStyle.subtitleRes(): Int = when (this) {
    DarkStyle.Obsidian -> R.string.dark_style_obsidian_sub
    DarkStyle.TrueBlack -> R.string.dark_style_true_black_sub
}

@StringRes
fun Accent.labelRes(): Int = when (this) {
    Accent.Cyan -> R.string.accent_cyan
    Accent.Amber -> R.string.accent_amber
    Accent.Violet -> R.string.accent_violet
    Accent.Emerald -> R.string.accent_emerald
    Accent.Crimson -> R.string.accent_crimson
    Accent.Coral -> R.string.accent_coral
    Accent.OffWhite -> R.string.accent_graphite
    Accent.Blue -> R.string.accent_blue
}

@StringRes
fun BufferProfile.labelRes(): Int = when (this) {
    BufferProfile.Standard -> R.string.buffer_profile_standard
    BufferProfile.Cellular -> R.string.buffer_profile_cellular
    BufferProfile.LowLatency -> R.string.buffer_profile_low_latency
}

@StringRes
fun BufferProfile.subtitleRes(): Int = when (this) {
    BufferProfile.Standard -> R.string.buffer_profile_standard_sub
    BufferProfile.Cellular -> R.string.buffer_profile_cellular_sub
    BufferProfile.LowLatency -> R.string.buffer_profile_low_latency_sub
}

@StringRes
fun EqPreset.labelRes(): Int = when (this) {
    EqPreset.Flat -> R.string.eq_preset_flat
    EqPreset.WarmBroadcast -> R.string.eq_preset_warm_broadcast
    EqPreset.VoiceClarity -> R.string.eq_preset_voice_clarity
    EqPreset.BassBoost -> R.string.eq_preset_bass_boost
    EqPreset.JazzAcoustic -> R.string.eq_preset_jazz_acoustic
    EqPreset.LateNight -> R.string.eq_preset_late_night
}

@StringRes
fun StartTab.labelRes(): Int = when (this) {
    StartTab.Explore -> R.string.nav_explore
    StartTab.Favorites -> R.string.nav_favorites
    StartTab.Podcasts -> R.string.nav_podcasts
}

@StringRes
fun FavoritesLayout.labelRes(): Int = when (this) {
    FavoritesLayout.List -> R.string.favorites_layout_list
    FavoritesLayout.Grid -> R.string.favorites_layout_grid
}

fun localizedAppearanceSummary(resources: Resources, prefs: AppearancePrefs): String =
    "${resources.getString(prefs.themeMode.labelRes())} • " +
        "${resources.getString(prefs.darkStyle.labelRes())} • " +
        resources.getString(prefs.accent.labelRes())

/** Formats a routine's wall-clock time honoring both the device 12/24-hour setting and app locale. */
fun formatRoutineTime(
    hour: Int,
    minute: Int,
    is24Hour: Boolean,
    locale: Locale = Locale.getDefault(),
): String {
    val pattern = if (is24Hour) "HH:mm" else "h:mm a"
    return LocalTime.of(hour, minute).format(DateTimeFormatter.ofPattern(pattern, locale))
}

/**
 * Resolves the display label for an Android Auto mood or genre folder while keeping the underlying
 * [tag] / [app.openradio.playback.MediaIds.genre] unchanged. Matches [app.openradio.domain.GenreCatalog]
 * precedence (moods first, then genres).
 */
fun carGenreDisplayLabel(resources: Resources, tag: String, fallback: String): String {
    val mood = MoodCollection.entries.firstOrNull { it.tag.equals(tag, ignoreCase = true) }
    if (mood != null) return resources.getString(mood.labelRes())
    return genreDisplayLabel(resources, tag, fallback)
}

fun formatCarPodcastDate(
    resources: Resources,
    timestampMs: Long,
    locale: Locale = Locale.getDefault(),
    timeZone: TimeZone = TimeZone.getDefault(),
): String {
    val formatter = SimpleDateFormat(
        resources.getString(R.string.car_podcast_date_pattern),
        locale,
    ).apply { this.timeZone = timeZone }
    return formatter.format(Date(timestampMs))
}

fun formatCarDuration(resources: Resources, ms: Long): String {
    val totalMin = (ms / 60_000L).coerceAtLeast(1L)
    val h = totalMin / 60L
    val m = totalMin % 60L
    return if (h > 0L) {
        resources.getString(R.string.car_duration_hours_minutes, h, m)
    } else {
        resources.getString(R.string.car_duration_minutes, m)
    }
}

fun formatCarStationCount(resources: Resources, count: Int): String =
    resources.getQuantityString(R.plurals.car_station_count, count, count)

const val CUSTOM_STREAM_COUNTRY = "Custom Stream"
const val UNTITLED_EPISODE_TITLE = "Untitled episode"

/**
 * Localizes the stored `"Custom Stream"` sentinel country at display time while keeping stored
 * values, backups, and sorting compatible across language changes.
 */
fun localizedStationCountry(resources: Resources, country: String?): String? = when {
    country.isNullOrBlank() -> null
    country == CUSTOM_STREAM_COUNTRY -> resources.getString(R.string.custom_stream_label)
    else -> country
}

/**
 * Localizes the stored name of an unnamed custom stream preview at display time. Station records,
 * media item identity and track parsing keep using the stored name.
 */
fun localizedStationName(resources: Resources, station: Station): String =
    localizedStationName(resources, station.name, station.id)

fun localizedStationName(resources: Resources, name: String, stationId: String): String =
    if (CustomStreamBuilder.isUnnamedPreview(stationId) && name == CustomStreamBuilder.PREVIEW_NAME) {
        resources.getString(R.string.custom_stream_preview_name)
    } else {
        name
    }

fun localizedStationName(resources: Resources, entry: OnAirEntry): String =
    localizedStationName(resources, entry.stationName, entry.stationId)

@Composable
fun stationDisplayName(station: Station): String = localizedStationName(LocalResources.current, station)

/** Formats a station's state/country display line with `"Custom Stream"` localized at display time. */
fun localizedStationLocation(resources: Resources, station: Station): String {
    val state = station.state?.takeIf { it.isNotBlank() }
    val country = localizedStationCountry(resources, station.country)
    return listOfNotNull(state, country).joinToString(", ")
}

/**
 * Localizes the stored `"Untitled episode"` fallback title at display time without altering
 * cached RSS rows or saved playback progress.
 */
fun localizedEpisodeTitle(resources: Resources, title: String): String =
    if (title == UNTITLED_EPISODE_TITLE) resources.getString(R.string.podcasts_untitled_episode) else title

fun formatWidgetSubtitle(
    resources: Resources,
    station: Station?,
    status: PlaybackStatus,
    trackTitle: String?,
): String = when {
    !trackTitle.isNullOrBlank() -> trackTitle
    status == PlaybackStatus.Live -> resources.getString(
        R.string.widget_live_format,
        station?.let { localizedStationLocation(resources, it) }
            ?.ifEmpty { resources.getString(R.string.widget_on_air) }
            ?: resources.getString(R.string.widget_on_air),
    )
    status == PlaybackStatus.Buffering -> resources.getString(R.string.playback_status_buffering)
    status == PlaybackStatus.Reconnecting -> resources.getString(R.string.playback_status_reconnecting)
    status == PlaybackStatus.Unavailable -> resources.getString(R.string.widget_stream_unavailable)
    station != null -> localizedStationLocation(resources, station)
        .ifEmpty { resources.getString(R.string.widget_ready_to_play) }
    else -> resources.getString(R.string.widget_subtitle_default)
}
