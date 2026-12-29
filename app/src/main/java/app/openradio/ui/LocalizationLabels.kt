package app.openradio.ui

import android.content.res.Resources
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.openradio.R
import app.openradio.domain.Country
import app.openradio.domain.FavoriteSort
import app.openradio.domain.MoodCollection
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

private val combiningMarks = Regex("\\p{Mn}+")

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

    fun resolve(resources: Resources): String = when (this) {
        is Literal -> text
        is StringRes -> if (args.isEmpty()) {
            resources.getString(resId)
        } else {
            resources.getString(resId, *args.toTypedArray())
        }
        is PluralRes -> if (args.isEmpty()) {
            resources.getQuantityString(resId, quantity)
        } else {
            resources.getQuantityString(resId, quantity, *args.toTypedArray())
        }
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
