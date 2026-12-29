package app.openradio.ui.explore

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.ElectricBolt
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.Piano
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.openradio.R
import app.openradio.domain.Country
import app.openradio.domain.GenreCatalog
import app.openradio.domain.MoodCollection
import app.openradio.ui.AppViewModel
import app.openradio.ui.countryDisplayName
import app.openradio.ui.filterPickerOptions
import app.openradio.ui.genreDisplayLabel
import app.openradio.ui.labelRes
import app.openradio.ui.localizedGenreLabel
import app.openradio.ui.sortedCountriesForDisplay
import app.openradio.ui.components.CompactNeuSearchField
import app.openradio.ui.components.CustomStreamDialog
import app.openradio.ui.components.LastStationShortcutCard
import app.openradio.ui.components.MessagePanel
import app.openradio.ui.components.NipperTopBar
import app.openradio.ui.components.SectionHeader
import app.openradio.ui.components.StationRow
import app.openradio.ui.theme.LocalNeumorphicStyle
import app.openradio.ui.theme.tabular

/** Shared with Android Auto's Genres folder and voice requests. */
private val genres = GenreCatalog.GENRES.map { it.label to it.tag }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExploreScreen(
    vm: AppViewModel,
    currentStationId: String?,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    isPlaying: Boolean = true,
    onOpenNowPlaying: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onOpenSleepSounds: () -> Unit = {},
) {
    val resources = LocalResources.current
    val currentLocale = LocalLocale.current.platformLocale
    val focusManager = LocalFocusManager.current
    val voicePrompt = stringResource(R.string.explore_voice_prompt)
    val voiceUnavailable = stringResource(R.string.explore_voice_unavailable)
    val state by vm.explore.state.collectAsState()
    val favoriteIds by vm.favoriteIds.collectAsState()
    val failedIds by vm.failedIds.collectAsState()
    val filters by vm.filters.collectAsState()
    val popularCountryCodes by vm.popularCountryCodes.collectAsState()
    val lastStation by vm.lastStation.collectAsState()

    val genreOptions = remember(filters.tags, currentLocale) {
        val tagRanks = filters.tags.withIndex().associate { (rank, tag) -> tag.lowercase() to rank }
        genres
            .sortedBy { (_, tag) -> tagRanks[tag] ?: Int.MAX_VALUE }
            .map { (fallback, tag) -> genreDisplayLabel(resources, tag, fallback) to tag }
    }
    val countriesByCode = remember(filters.countries) {
        filters.countries.associateBy { it.code.uppercase() }
    }

    LaunchedEffect(Unit) {
        vm.loadFilters()
        vm.loadPopularCountries()
    }

    var sheet by remember { mutableStateOf<FilterSheet?>(null) }
    var showCustomStream by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    val voiceLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (spoken.isNotEmpty()) {
                vm.explore.setQuery(spoken)
            }
        }
    }

    LaunchedEffect(listState) {
        snapshotFlow {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= listState.layoutInfo.totalItemsCount - 5
        }.collect { nearEnd -> if (nearEnd) vm.explore.loadMore() }
    }

    val activeMood = MoodCollection.entries.firstOrNull {
        it.tag.equals(state.tag, ignoreCase = true)
    }

    Column(modifier.fillMaxSize()) {
        // Unified editorial top header with Nipper dog mark, Add stream, and Settings
        NipperTopBar(
            title = stringResource(R.string.nav_explore),
            showLogo = true,
            actions = {
                IconButton(onClick = { showCustomStream = true }) {
                    Icon(
                        Icons.Filled.Add,
                        contentDescription = stringResource(R.string.explore_add_custom_stream),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        Icons.Filled.Settings,
                        contentDescription = stringResource(R.string.action_settings),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
        )

        // Recessed search pill with voice search
        CompactNeuSearchField(
            value = state.query,
            onValueChange = vm.explore::setQuery,
            placeholder = stringResource(R.string.explore_search_placeholder),
            onSearch = { focusManager.clearFocus() },
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            trailingContent = {
                IconButton(
                    onClick = {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(
                                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                            )
                            putExtra(
                                RecognizerIntent.EXTRA_PROMPT,
                                voicePrompt,
                            )
                        }
                        runCatching { voiceLauncher.launch(intent) }
                            .onFailure { vm.showMessage(voiceUnavailable) }
                    },
                    modifier = Modifier.size(34.dp),
                ) {
                    Icon(
                        Icons.Filled.Mic,
                        contentDescription = stringResource(R.string.explore_voice_search_desc),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp),
                    )
                }
            },
        )

        // Clean utility control bar (Trending, Country picker, Genre picker, Surprise Me)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item(key = "chip-trending") {
                ExplorePillChip(
                    label = stringResource(R.string.explore_chip_trending),
                    selected = state.tag == null && state.query.isBlank(),
                    onClick = {
                        if (state.query.isNotEmpty()) vm.explore.setQuery("")
                        vm.explore.setTag(null)
                    },
                )
            }
            item(key = "chip-country") {
                val c = state.country
                val label = if (c != null) {
                    val flag = countryFlag(c.code)
                    if (flag != null) "$flag ${c.code.uppercase()}" else countryDisplayName(c, currentLocale)
                } else {
                    stringResource(R.string.explore_chip_all_countries)
                }
                ExplorePillChip(
                    label = label,
                    selected = c != null,
                    hasDropdown = true,
                    onClick = {
                        vm.loadFilters()
                        vm.loadPopularCountries()
                        sheet = FilterSheet.Country
                    },
                )
            }
            item(key = "chip-genre") {
                val activeGenreLabel = state.tag?.let { t ->
                    activeMood?.let { stringResource(it.labelRes()) }
                        ?: genres.firstOrNull { it.second.equals(t, ignoreCase = true) }?.let { (fallback, tag) ->
                            localizedGenreLabel(tag, fallback)
                        }
                        ?: t
                }
                ExplorePillChip(
                    label = activeGenreLabel ?: stringResource(R.string.explore_chip_all_genres),
                    selected = activeGenreLabel != null,
                    hasDropdown = true,
                    onClick = {
                        vm.loadFilters()
                        sheet = FilterSheet.Genre
                    },
                )
            }
            item(key = "chip-surprise") {
                ExplorePillChip(
                    label = stringResource(R.string.explore_chip_surprise_me),
                    selected = false,
                    leadingIcon = Icons.Filled.Shuffle,
                    onClick = vm::surpriseMe,
                )
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.loading && state.items.isEmpty() -> CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                    strokeWidth = 2.5.dp,
                )
                state.error != null -> MessagePanel(
                    stringResource(R.string.explore_directory_unavailable),
                    stringResource(R.string.explore_directory_unavailable_body),
                    modifier = Modifier.align(Alignment.Center),
                    actionLabel = stringResource(R.string.action_retry),
                    onAction = vm.explore::retry,
                )
                state.isEmpty -> MessagePanel(
                    stringResource(R.string.explore_no_stations),
                    stringResource(R.string.explore_no_stations_body),
                    modifier = Modifier.align(Alignment.Center),
                )
                else -> LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(bottom = 16.dp),
                ) {
                    if (currentStationId == null && lastStation != null && state.query.isBlank()) {
                        item(key = "last-station-shortcut") {
                            val last = lastStation!!
                            LastStationShortcutCard(
                                station = last,
                                onOpenReady = {
                                    vm.openLastStationReady(last, onOpened = onOpenNowPlaying)
                                },
                                onPlayNow = { vm.play(last) },
                            )
                        }
                    }

                    if (state.query.isBlank()) {
                        item(key = "mood-carousel-header") {
                            SectionHeader(stringResource(R.string.explore_moods_and_genres))
                        }
                        item(key = "mood-carousel") {
                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                items(MoodCollection.entries, key = { it.name }) { mood ->
                                    val selected = state.tag.equals(mood.tag, ignoreCase = true)
                                    MoodDiscoveryCard(
                                        mood = mood,
                                        selected = selected,
                                        onClick = { vm.explore.setTag(if (selected) null else mood.tag) },
                                    )
                                }
                            }
                        }
                    }

                    item(key = "results-header") {
                        val headerTitle = when {
                            activeMood != null && state.query.isBlank() -> stringResource(activeMood.labelRes())
                            state.tag != null && state.query.isBlank() ->
                                genres.firstOrNull { it.second == state.tag }?.let { (fallback, tag) ->
                                    localizedGenreLabel(tag, fallback)
                                } ?: state.tag.orEmpty()
                            state.isTrending && state.country != null -> stringResource(
                                R.string.explore_trending_in,
                                countryDisplayName(state.country!!, currentLocale),
                            )
                            state.isTrending -> stringResource(R.string.explore_trending_near_you)
                            else -> stringResource(R.string.explore_results)
                        }
                        SectionHeader(headerTitle)
                    }

                    items(state.items, key = { it.id }) { station ->
                        StationRow(
                            station = station,
                            isFavorite = station.id in favoriteIds,
                            isCurrent = station.id == currentStationId,
                            isPlaying = isPlaying,
                            failedLastAttempt = station.id in failedIds,
                            onClick = { vm.play(station) },
                            onToggleFavorite = { vm.toggleFavorite(station) },
                        )
                    }

                    if (state.loadingMore) {
                        item(key = "loading-more") {
                            Box(
                                Modifier.fillMaxWidth().padding(16.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp)
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCustomStream) {
        CustomStreamDialog(
            vm = vm,
            onDismiss = { showCustomStream = false },
        )
    }

    when (sheet) {
        FilterSheet.Country -> {
            val popular = remember(popularCountryCodes, countriesByCode) {
                popularCountryCodes.mapNotNull { countriesByCode[it] }
            }
            val countryOptions = remember(filters.countries, currentLocale) {
                sortedCountriesForDisplay(filters.countries, currentLocale)
            }
            ModalBottomSheet(onDismissRequest = { sheet = null }) {
                SearchablePickerSheet(
                    title = stringResource(R.string.explore_picker_country),
                    filterPlaceholder = stringResource(R.string.explore_picker_filter_country),
                    options = countryOptions,
                    quickPicks = popular.map { it.flaggedName(currentLocale) to it },
                    loading = filters.loading,
                    error = filters.error,
                    onRetry = vm::loadFilters,
                    onPick = { vm.explore.setCountry(it); sheet = null },
                    onClear = { vm.explore.setCountry(null); sheet = null },
                    clearLabel = stringResource(R.string.explore_chip_all_countries),
                    sublabel = { c: Country -> "${c.stationCount}" },
                    flag = { countryFlag(it.code) },
                    extraSearchText = { it.name },
                )
            }
        }
        FilterSheet.Genre -> {
            ModalBottomSheet(onDismissRequest = { sheet = null }) {
                SearchablePickerSheet(
                    title = stringResource(R.string.explore_picker_genres),
                    filterPlaceholder = stringResource(R.string.explore_picker_filter_genres),
                    options = genreOptions,
                    quickPicks = emptyList(),
                    loading = false,
                    error = false,
                    onRetry = {},
                    onPick = { vm.explore.setTag(it); sheet = null },
                    onClear = { vm.explore.setTag(null); sheet = null },
                    clearLabel = stringResource(R.string.explore_chip_all_genres),
                    sublabel = { null },
                )
            }
        }
        null -> Unit
    }
}

private enum class FilterSheet { Country, Genre }

@Composable
private fun ExplorePillChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    leadingIcon: ImageVector? = null,
    hasDropdown: Boolean = false,
) {
    val accent = MaterialTheme.colorScheme.primary
    val isDark = LocalNeumorphicStyle.current.isDark
    val shape = RoundedCornerShape(50)
    val bg = when {
        selected -> accent
        isDark -> MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f)
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val fg = when {
        selected -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSurface
    }
    val borderColor = if (selected) {
        Color.Transparent
    } else if (isDark) {
        Color.White.copy(alpha = 0.08f)
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }

    Row(
        modifier = Modifier
            .height(34.dp)
            .clip(shape)
            .background(bg)
            .border(1.dp, borderColor, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leadingIcon != null) {
            Icon(
                leadingIcon,
                contentDescription = null,
                tint = if (selected) fg else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (hasDropdown) {
            Spacer(Modifier.width(2.dp))
            Icon(
                Icons.Filled.ArrowDropDown,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun MoodDiscoveryCard(
    mood: MoodCollection,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val isDark = LocalNeumorphicStyle.current.isDark
    val accent = MaterialTheme.colorScheme.primary
    val (c1, c2, icon) = moodVisual(mood, isDark)
    val shape = RoundedCornerShape(16.dp)
    val borderBrush = if (selected) {
        Brush.verticalGradient(listOf(accent, accent.copy(alpha = 0.5f)))
    } else if (isDark) {
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.14f), Color.White.copy(alpha = 0.03f)))
    } else {
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.7f), Color.Black.copy(alpha = 0.08f)))
    }

    Box(
        modifier = Modifier
            .width(142.dp)
            .height(82.dp)
            .clip(shape)
            .background(Brush.linearGradient(listOf(c1, c2)))
            .border(if (selected) 1.5.dp else 1.dp, borderBrush, shape)
            .clickable(onClick = onClick)
            .padding(12.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (isDark) Color.White.copy(alpha = 0.24f) else Color(0xFF141923).copy(alpha = 0.22f),
            modifier = Modifier
                .size(34.dp)
                .align(Alignment.TopEnd),
        )
        Text(
            text = stringResource(mood.labelRes()),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = if (isDark) Color(0xFFF5F7FB) else Color(0xFF121722),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart),
        )
    }
}

private fun moodVisual(mood: MoodCollection, dark: Boolean): Triple<Color, Color, ImageVector> =
    if (dark) {
        when (mood) {
            MoodCollection.LateNight -> Triple(Color(0xFF28204B), Color(0xFF17162E), Icons.Filled.NightsStay)
            MoodCollection.Focus -> Triple(Color(0xFF1A3A47), Color(0xFF13222E), Icons.Filled.Waves)
            MoodCollection.Chill -> Triple(Color(0xFF22304A), Color(0xFF141B2B), Icons.Filled.AutoAwesome)
            MoodCollection.Jazz -> Triple(Color(0xFF472B1F), Color(0xFF241715), Icons.Filled.MusicNote)
            MoodCollection.Classical -> Triple(Color(0xFF392B45), Color(0xFF1D1726), Icons.Filled.Piano)
            MoodCollection.Rock -> Triple(Color(0xFF4A2030), Color(0xFF22131B), Icons.Filled.Headphones)
            MoodCollection.Electronic -> Triple(Color(0xFF1A3842), Color(0xFF191D38), Icons.Filled.ElectricBolt)
            MoodCollection.News -> Triple(Color(0xFF28313D), Color(0xFF171B22), Icons.Filled.Newspaper)
        }
    } else {
        when (mood) {
            MoodCollection.LateNight -> Triple(Color(0xFFDCD6F7), Color(0xFFECE9FA), Icons.Filled.NightsStay)
            MoodCollection.Focus -> Triple(Color(0xFFCCE8EE), Color(0xFFE5F3F6), Icons.Filled.Waves)
            MoodCollection.Chill -> Triple(Color(0xFFD2E2F7), Color(0xFFE8F0FA), Icons.Filled.AutoAwesome)
            MoodCollection.Jazz -> Triple(Color(0xFFF6DEC9), Color(0xFFFAF0E6), Icons.Filled.MusicNote)
            MoodCollection.Classical -> Triple(Color(0xFFE9DBF2), Color(0xFFF5EEF9), Icons.Filled.Piano)
            MoodCollection.Rock -> Triple(Color(0xFFF5D4DE), Color(0xFFFAEAEE), Icons.Filled.Headphones)
            MoodCollection.Electronic -> Triple(Color(0xFFCCF0EB), Color(0xFFE7F6F4), Icons.Filled.ElectricBolt)
            MoodCollection.News -> Triple(Color(0xFFDAE2EC), Color(0xFFEDF1F7), Icons.Filled.Newspaper)
        }
    }

private fun Country.flaggedName(locale: java.util.Locale): String {
    val label = countryDisplayName(this, locale)
    return countryFlag(code)?.let { "$it $label" } ?: label
}

private fun countryFlag(code: String): String? {
    val letters = code.uppercase()
    if (letters.length != 2 || letters.any { it !in 'A'..'Z' }) return null
    return buildString {
        letters.forEach { appendCodePoint(0x1F1E6 + (it - 'A')) }
    }
}

@Composable
private fun <T> SearchablePickerSheet(
    title: String,
    filterPlaceholder: String,
    options: List<Pair<String, T>>,
    quickPicks: List<Pair<String, T>>,
    loading: Boolean,
    error: Boolean,
    onRetry: () -> Unit,
    onPick: (T) -> Unit,
    onClear: () -> Unit,
    clearLabel: String,
    sublabel: (T) -> String?,
    flag: (T) -> String? = { null },
    extraSearchText: (T) -> String? = { null },
) {
    var filter by remember { mutableStateOf("") }
    val focusManager = LocalFocusManager.current
    val filteredOptions = remember(options, filter) {
        filterPickerOptions(options, filter, extraSearchText)
    }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = onClear) { Text(clearLabel) }
        }
        Spacer(Modifier.height(8.dp))
        CompactNeuSearchField(
            value = filter,
            onValueChange = { filter = it },
            placeholder = filterPlaceholder,
            onSearch = { focusManager.clearFocus() },
            modifier = Modifier.fillMaxWidth(),
        )
        if (quickPicks.isNotEmpty() && filter.isBlank()) {
            Spacer(Modifier.height(10.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(quickPicks, key = { idx, item -> "quick-$idx-${item.first}" }) { _, (label, value) ->
                    ExplorePillChip(
                        label = label,
                        selected = false,
                        onClick = { onPick(value) },
                    )
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        when {
            loading -> Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(strokeWidth = 2.5.dp)
            }
            error -> MessagePanel(
                stringResource(R.string.explore_picker_error),
                "",
                actionLabel = stringResource(R.string.action_retry),
                onAction = onRetry,
            )
            filteredOptions.isEmpty() -> Text(
                text = stringResource(R.string.explore_picker_no_matches, filter.trim()),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 20.dp),
            )
            else -> LazyColumn(Modifier.heightIn(max = 420.dp)) {
                itemsIndexed(
                    filteredOptions,
                    key = { idx, item -> "$idx-${item.first}" },
                ) { _, (label, value) ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { onPick(value) }
                            .padding(horizontal = 8.dp, vertical = 13.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        flag(value)?.let { emoji ->
                            Text(emoji, Modifier.clearAndSetSemantics {})
                        }
                        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                        sublabel(value)?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.labelMedium.tabular(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                }
            }
        }
    }
}
