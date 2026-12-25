package app.openradio.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.openradio.domain.BufferProfile
import app.openradio.domain.CarPrefs
import app.openradio.domain.WheelStart
import app.openradio.domain.EqPreset
import app.openradio.domain.FavoriteSort
import app.openradio.domain.FavoritesLayout
import app.openradio.domain.FavoritesPrefs
import app.openradio.domain.StartTab
import app.openradio.domain.PlaybackPrefs
import app.openradio.domain.SupportPromptPolicy
import app.openradio.ui.theme.Accent
import app.openradio.ui.theme.AppearancePrefs
import app.openradio.ui.theme.DarkStyle
import app.openradio.ui.theme.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore("appearance")

class PreferencesRepository internal constructor(
    private val store: DataStore<Preferences>,
) {
    constructor(context: Context) : this(context.applicationContext.dataStore)

    private val supportFirstOpenedKey = longPreferencesKey("support_first_opened")
    private val supportOpensKey = intPreferencesKey("support_opens")
    private val supportLastPromptKey = longPreferencesKey("support_last_prompt")
    private val supportDisabledKey = booleanPreferencesKey("support_disabled")

    /** Claims an eligible reminder in the same transaction as recording this open. */
    internal suspend fun recordSupportOpen(now: Long, allowPrompt: Boolean): Boolean {
        var show = false
        store.edit { prefs ->
            val firstOpened = prefs[supportFirstOpenedKey]
            val opens = ((prefs[supportOpensKey] ?: 0) + 1).coerceAtMost(SupportPromptPolicy.MIN_OPENS)
            prefs[supportFirstOpenedKey] = firstOpened ?: now
            prefs[supportOpensKey] = opens
            show = allowPrompt && SupportPromptPolicy.shouldShow(
                now, firstOpened, opens, prefs[supportLastPromptKey], prefs[supportDisabledKey] == true,
            )
            if (show) prefs[supportLastPromptKey] = now
        }
        return show
    }

    internal suspend fun finishSupportPrompt(now: Long, disabled: Boolean) {
        store.edit { prefs ->
            prefs[supportLastPromptKey] = maxOf(now, prefs[supportLastPromptKey] ?: now)
            if (disabled) prefs[supportDisabledKey] = true
        }
    }

    private val themeKey = stringPreferencesKey("theme_mode")
    private val darkKey = stringPreferencesKey("dark_style")
    private val accentKey = stringPreferencesKey("accent")
    private val resumeHeadsetKey = booleanPreferencesKey("resume_headset")
    val resumeHeadset: Flow<Boolean> = store.data.map { it[resumeHeadsetKey] ?: false }

    suspend fun setResumeHeadset(enabled: Boolean) = store.edit { it[resumeHeadsetKey] = enabled }

    private val wifiOnlyKey = booleanPreferencesKey("wifi_only")
    private val bufferProfileKey = stringPreferencesKey("buffer_profile")
    private val eqPresetKey = stringPreferencesKey("eq_preset")
    private val spatialAudioKey = booleanPreferencesKey("spatial_audio")
    private val loudnessNormKey = booleanPreferencesKey("loudness_norm")
    private val trackArtworkKey = booleanPreferencesKey("track_artwork")
    private val carTilesKey = booleanPreferencesKey("car_tiles")
    private val wheelStartKey = stringPreferencesKey("wheel_start")
    private val carAutoSkipBrokenKey = booleanPreferencesKey("car_auto_skip_broken")

    val carPrefs: Flow<CarPrefs> = store.data.map { p ->
        CarPrefs(
            tiles = p[carTilesKey] ?: true,
            wheelStart = WheelStart.fromKey(p[wheelStartKey]),
            autoSkipBroken = p[carAutoSkipBrokenKey] ?: true,
        )
    }

    suspend fun setCarTiles(enabled: Boolean) = store.edit { it[carTilesKey] = enabled }
    suspend fun setWheelStart(start: WheelStart) = store.edit { it[wheelStartKey] = start.key }
    suspend fun setCarAutoSkipBroken(enabled: Boolean) = store.edit { it[carAutoSkipBrokenKey] = enabled }

    private val favoriteSortKey = stringPreferencesKey("favorite_sort")
    private val startTabKey = stringPreferencesKey("start_tab")
    private val showRecentsKey = booleanPreferencesKey("favorites_show_recents")
    private val favoritesLayoutKey = stringPreferencesKey("favorites_layout")

    val favoritesPrefs: Flow<FavoritesPrefs> = store.data.map { p ->
        FavoritesPrefs(
            sort = p[favoriteSortKey].toEnum(FavoriteSort.RecentlyAdded),
            startTab = p[startTabKey].toEnum(StartTab.Explore),
            showRecents = p[showRecentsKey] ?: true,
            layout = p[favoritesLayoutKey].toEnum(FavoritesLayout.List),
        )
    }

    suspend fun setFavoriteSort(sort: FavoriteSort) = store.edit { it[favoriteSortKey] = sort.name }
    suspend fun setStartTab(tab: StartTab) = store.edit { it[startTabKey] = tab.name }
    suspend fun setShowRecents(show: Boolean) = store.edit { it[showRecentsKey] = show }
    suspend fun setFavoritesLayout(layout: FavoritesLayout) = store.edit { it[favoritesLayoutKey] = layout.name }

    val appearance: Flow<AppearancePrefs> = store.data.map { p ->
        AppearancePrefs(
            themeMode = p[themeKey].toEnum(ThemeMode.System),
            darkStyle = p[darkKey].toEnum(DarkStyle.Obsidian),
            accent = p[accentKey].toEnum(Accent.Amber),
        )
    }

    val playbackPrefs: Flow<PlaybackPrefs> = store.data.map { p ->
        PlaybackPrefs(
            wifiOnly = p[wifiOnlyKey] ?: false,
            bufferProfile = p[bufferProfileKey].toEnum(BufferProfile.Standard),
            eqPreset = p[eqPresetKey].toEnum(EqPreset.Flat),
            spatialAudio = p[spatialAudioKey] ?: false,
            loudnessNorm = p[loudnessNormKey] ?: false,
            trackArtwork = p[trackArtworkKey] ?: true,
        )
    }

    private fun stationEqKey(id: String) = stringPreferencesKey("station_eq:$id")

    fun stationEq(id: String): Flow<EqPreset?> = store.data.map { prefs ->
        EqPreset.entries.firstOrNull { it.name == prefs[stationEqKey(id)] }
    }

    suspend fun setStationEq(id: String, preset: EqPreset?) = store.edit { prefs ->
        val key = stationEqKey(id)
        if (preset == null) prefs.remove(key) else prefs[key] = preset.name
    }

    suspend fun setThemeMode(mode: ThemeMode) = store.edit { it[themeKey] = mode.name }
    suspend fun setDarkStyle(style: DarkStyle) = store.edit { it[darkKey] = style.name }
    suspend fun setAccent(accent: Accent) = store.edit { it[accentKey] = accent.name }

    suspend fun setWifiOnly(enabled: Boolean) = store.edit { it[wifiOnlyKey] = enabled }
    suspend fun setBufferProfile(profile: BufferProfile) = store.edit { it[bufferProfileKey] = profile.name }
    suspend fun setEqPreset(preset: EqPreset) = store.edit { it[eqPresetKey] = preset.name }
    suspend fun setSpatialAudio(enabled: Boolean) = store.edit { it[spatialAudioKey] = enabled }
    suspend fun setLoudnessNorm(enabled: Boolean) = store.edit { it[loudnessNormKey] = enabled }
    suspend fun setTrackArtwork(enabled: Boolean) = store.edit { it[trackArtworkKey] = enabled }

    private inline fun <reified T : Enum<T>> String?.toEnum(default: T): T =
        enumValues<T>().firstOrNull { it.name == this } ?: default
}
