package app.openradio.ui

import android.content.Context
import android.net.Uri
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.openradio.AppContainer
import app.openradio.R
import app.openradio.data.StationLogoStorage
import app.openradio.data.remote.StationDirectory
import app.openradio.domain.BackupCodec
import app.openradio.domain.BackupPayload
import app.openradio.domain.BackupPreviewSummary
import app.openradio.domain.BufferProfile
import app.openradio.domain.CarPrefs
import app.openradio.domain.WheelStart
import app.openradio.domain.Country
import app.openradio.domain.CustomStreamBuilder
import app.openradio.domain.EqPreset
import app.openradio.domain.ErrorLogFormat
import app.openradio.domain.MonthlyUsage
import app.openradio.domain.FavoriteGroupDefaults
import app.openradio.domain.FavoriteSort
import app.openradio.domain.FavoritesLayout
import app.openradio.domain.FavoritesPrefs
import app.openradio.domain.StartTab
import app.openradio.domain.OnAirEntry
import app.openradio.domain.PlaybackPrefs
import app.openradio.domain.PresetOrdering
import app.openradio.domain.SavedStation
import app.openradio.domain.SleepSound
import app.openradio.domain.Station
import app.openradio.domain.StreamFeed
import app.openradio.domain.SurprisePicker
import app.openradio.ui.explore.ExploreController
import app.openradio.ui.podcasts.PodcastsController
import app.openradio.ui.theme.Accent
import app.openradio.ui.theme.AppearancePrefs
import app.openradio.ui.theme.DarkStyle
import app.openradio.ui.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

data class FilterOptions(
    val countries: List<Country> = emptyList(),
    val tags: List<String> = emptyList(),
    val loading: Boolean = false,
    val error: Boolean = false,
)

class AppViewModel(
    private val container: AppContainer,
    initialPrefs: AppearancePrefs,
    initialFavoritesPrefs: FavoritesPrefs = FavoritesPrefs(),
) : ViewModel() {
    private val repo = container.stations
    private val directory: StationDirectory = container.directory
    val playback = container.playback
    val sleepSounds = container.sleepSounds

    val explore = ExploreController(viewModelScope, directory)
    val podcasts = PodcastsController(viewModelScope, container.podcasts, playback, ::showMessage)

    val appearance: StateFlow<AppearancePrefs> =
        container.preferences.appearance.stateIn(viewModelScope, SharingStarted.Eagerly, initialPrefs)

    val playbackPrefs: StateFlow<PlaybackPrefs> =
        container.preferences.playbackPrefs.stateIn(viewModelScope, SharingStarted.Eagerly, PlaybackPrefs())

    val favoritesPrefs: StateFlow<FavoritesPrefs> =
        container.preferences.favoritesPrefs.stateIn(viewModelScope, SharingStarted.Eagerly, initialFavoritesPrefs)

    val favorites: StateFlow<List<SavedStation>> =
        repo.favorites.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val recents: StateFlow<List<SavedStation>> =
        repo.recents.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val favoriteIds: StateFlow<Set<String>> =
        repo.favoriteIds.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())
    val failedIds: StateFlow<Set<String>> =
        repo.failedIds.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())
    val favoriteGroups: StateFlow<List<String>> =
        repo.favoriteGroups.stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            FavoriteGroupDefaults.STARTER_GROUPS,
        )
    val onAirHistory: StateFlow<List<OnAirEntry>> =
        repo.onAirHistory.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Most recently played station for the Last Station shortcut. */
    val lastStation: StateFlow<Station?> =
        recents.map { it.firstOrNull()?.station }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _selectedGroup = MutableStateFlow<String?>(null)
    val selectedGroup: StateFlow<String?> = _selectedGroup.asStateFlow()

    private val _alternateFeeds = MutableStateFlow<List<StreamFeed>>(emptyList())
    val alternateFeeds: StateFlow<List<StreamFeed>> = _alternateFeeds.asStateFlow()

    private val _filters = MutableStateFlow(FilterOptions())
    val filters = _filters.asStateFlow()

    private val _messages = MutableStateFlow<UiMessage?>(null)
    val message: StateFlow<UiMessage?> = _messages.asStateFlow()
    fun messageShown() { _messages.value = null }
    fun showMessage(msg: UiMessage) { _messages.value = msg }
    fun showMessage(msg: String) { _messages.value = UiMessage.Literal(msg) }
    fun showMessage(@StringRes resId: Int, vararg args: Any) {
        _messages.value = UiMessage.StringRes(resId, args.toList())
    }
    private fun showPluralMessage(@PluralsRes resId: Int, quantity: Int, vararg args: Any) {
        _messages.value = UiMessage.PluralRes(resId, quantity, args.toList())
    }

    init {
        playback.connect()
        explore.reload()
        // RadioService stops any sleep sound when radio or podcast playback starts, from any surface.
    }

    private var countryDetectionStarted = false

    /**
     * Detects the user's current country once per launch and pre-selects it in Explore.
     * Call after the location permission prompt resolves; falls back to the mobile network country.
     */
    fun detectCountryOnce() {
        if (countryDetectionStarted) return
        countryDetectionStarted = true
        viewModelScope.launch {
            val code = runCatching { container.countryLocator.detectCountryCode() }.getOrNull() ?: return@launch
            val known = _filters.value.countries.firstOrNull { it.code.equals(code, ignoreCase = true) }
            val name = Locale.Builder().setRegion(code).build().getDisplayCountry(Locale.getDefault())
                .ifBlank { code }
            explore.applyDetectedCountry(known ?: Country(name, code, 0))
        }
    }

    private val _popularCountryCodes = MutableStateFlow<List<String>>(emptyList())
    val popularCountryCodes = _popularCountryCodes.asStateFlow()
    private var loadingPopularCountries = false

    fun loadPopularCountries() {
        if (loadingPopularCountries || _popularCountryCodes.value.isNotEmpty()) return
        loadingPopularCountries = true
        viewModelScope.launch {
            try {
                _popularCountryCodes.value = directory.popularCountryCodes()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                // The full country picker still works if the popularity request fails.
            } finally {
                loadingPopularCountries = false
            }
        }
    }

    fun loadFilters() {
        if (_filters.value.loading || (_filters.value.countries.isNotEmpty() && _filters.value.tags.isNotEmpty())) return
        _filters.value = _filters.value.copy(loading = true, error = false)
        viewModelScope.launch {
            runCatching { directory.countries() to directory.tags() }
                .onSuccess { (c, t) -> _filters.value = FilterOptions(c, t) }
                .onFailure { _filters.value = FilterOptions(loading = false, error = true) }
        }
    }

    fun loadAlternateFeeds(station: Station) {
        // Clear any feeds left over from a previously viewed station so the sheet never shows stale mirrors.
        _alternateFeeds.value = emptyList()
        viewModelScope.launch {
            _alternateFeeds.value = repo.alternateFeedsFor(station)
        }
    }

    fun selectStreamFeed(feed: StreamFeed) {
        playback.selectStreamFeed(feed)
        _messages.value = UiMessage.SwitchedFeed(feed)
    }

    private val _pendingOpenSleepTimer = MutableStateFlow(false)
    val pendingOpenSleepTimer = _pendingOpenSleepTimer.asStateFlow()

    fun requestOpenSleepTimer() {
        _pendingOpenSleepTimer.value = true
    }

    fun sleepTimerOpened() {
        _pendingOpenSleepTimer.value = false
    }

    private val _pendingOpenSleepSounds = MutableStateFlow(false)
    val pendingOpenSleepSounds = _pendingOpenSleepSounds.asStateFlow()

    fun requestOpenSleepSounds() {
        _pendingOpenSleepSounds.value = true
    }

    fun sleepSoundsOpened() {
        _pendingOpenSleepSounds.value = false
    }

    private val _pendingOpenLastStation = MutableStateFlow(false)
    val pendingOpenLastStation: StateFlow<Boolean> = _pendingOpenLastStation.asStateFlow()

    fun requestOpenLastStationShortcut() {
        _pendingOpenLastStation.value = true
    }

    fun consumeOpenLastStationShortcut(onNavigateToNowPlaying: () -> Unit) {
        if (!_pendingOpenLastStation.value) return
        _pendingOpenLastStation.value = false
        viewModelScope.launch {
            val target = lastStation.value ?: repo.recentsNow().firstOrNull()
            if (target != null) {
                playback.prepareReady(target)
                onNavigateToNowPlaying()
            } else {
                showMessage(R.string.msg_no_recent_station)
            }
        }
    }

    fun play(station: Station) {
        sleepSounds.stop()
        playback.play(station)
    }

    fun playSleepSound(sound: SleepSound) {
        playback.pauseIfPlaying()
        sleepSounds.play(sound)
    }

    fun toggleSleepSound() {
        if (!sleepSounds.state.value.isPlaying) playback.pauseIfPlaying()
        sleepSounds.toggle()
    }

    fun playStationShortcut(stationId: String) {
        viewModelScope.launch {
            val station = repo.resolveForPlayback(stationId)
            if (station != null) play(station) else showMessage(R.string.msg_station_unavailable)
        }
    }

    fun disconnectCast() = playback.disconnectCast()
    fun playOnPhone() = playback.playOnPhone()
    fun clearCastError() = playback.clearCastError()

    val resumeHeadset get() = container.preferences.resumeHeadset

    fun setResumeHeadset(enabled: Boolean) {
        viewModelScope.launch { container.preferences.setResumeHeadset(enabled) }
    }

    fun stationEq(stationId: String) = container.preferences.stationEq(stationId)

    fun setStationEq(stationId: String, preset: EqPreset?) {
        viewModelScope.launch { container.preferences.setStationEq(stationId, preset) }
    }

    /** Starts the most recent station (or first preset) right away, e.g. from Assistant. */
    fun playLastStationNow() {
        viewModelScope.launch {
            val target = repo.recentsNow().firstOrNull() ?: repo.carPresetsNow().firstOrNull()
            if (target != null) play(target) else showMessage(R.string.msg_no_recent_station)
        }
    }

    /** Opens [station] (or [lastStation]) in the player prepared and ready to start on tap. */
    fun openLastStationReady(station: Station? = lastStation.value, onOpened: () -> Unit = {}) {
        val target = station ?: return
        playback.prepareReady(target)
        onOpened()
    }

    /** Tunes to a surprise station within the current filters, favoring unplayed stations. */
    fun surpriseMe() {
        val exp = explore.state.value
        val candidates = (exp.items + favorites.value.map { it.station }).distinctBy { it.id }
        val recentIds = recents.value.map { it.station.id }
        val currentId = playback.state.value.station?.id
        val chosen = SurprisePicker.pick(candidates, recentIds, currentId)
        if (chosen != null) {
            play(chosen)
            showMessage(R.string.msg_surprise_me, chosen.name)
        } else {
            showMessage(R.string.msg_surprise_me_empty)
        }
    }

    fun toggleFavorite(station: Station) {
        viewModelScope.launch { repo.toggleFavorite(station) }
    }

    fun selectGroup(groupName: String?) {
        _selectedGroup.value = groupName
    }

    fun createGroup(name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            repo.createGroup(clean)
            _selectedGroup.value = clean
            showMessage(R.string.msg_collection_created, clean)
        }
    }

    fun deleteGroup(name: String) {
        viewModelScope.launch {
            repo.deleteGroup(name)
            if (_selectedGroup.value == name) _selectedGroup.value = null
            showMessage(R.string.msg_collection_removed, name)
        }
    }

    fun assignStationGroup(station: Station, groupName: String?) {
        viewModelScope.launch {
            repo.setFavorite(station, favorite = true, groupName = groupName)
            if (groupName == null) {
                repo.setStationGroup(station.id, null)
                showMessage(R.string.msg_station_moved_all_favorites, station.name)
            } else {
                showMessage(R.string.msg_station_added_to_collection, station.name, groupName)
            }
        }
    }

    fun setStationGroups(station: Station, groups: Collection<String>) {
        viewModelScope.launch {
            repo.setStationGroups(station, groups)
            val clean = groups.map { it.trim() }.filter { it.isNotEmpty() }.distinctBy { it.lowercase() }
            when (clean.size) {
                0 -> showMessage(R.string.msg_station_removed_from_collections, station.name)
                1 -> showMessage(R.string.msg_station_saved_in_collection, station.name, clean.first())
                else -> showPluralMessage(
                    R.plurals.msg_station_saved_in_collections,
                    clean.size,
                    station.name,
                    clean.size,
                )
            }
        }
    }

    fun setStationCustomLogoUrl(station: Station, rawUrl: String) {
        val clean = rawUrl.trim()
        if (!StationLogoStorage.isRemoteUrl(clean)) {
            showMessage(R.string.station_logo_invalid_url)
            return
        }
        viewModelScope.launch {
            val updated = repo.setCustomLogo(station, clean)
            playback.updateStationLogo(updated.id, updated.customLogoUrl)
            showMessage(R.string.msg_station_logo_updated, station.name)
        }
    }

    fun setStationCustomLogoFromUri(context: Context, station: Station, uri: Uri) {
        viewModelScope.launch {
            val localUri = container.logoStorage.importFromUri(context, station.id, uri)
            if (localUri == null) {
                showMessage(R.string.msg_station_logo_read_error)
                return@launch
            }
            val updated = repo.setCustomLogo(station, localUri)
            playback.updateStationLogo(updated.id, updated.customLogoUrl)
            showMessage(R.string.msg_station_logo_updated, station.name)
        }
    }

    fun clearStationCustomLogo(station: Station) {
        viewModelScope.launch {
            val updated = repo.setCustomLogo(station, null)
            playback.updateStationLogo(updated.id, null)
            showMessage(R.string.msg_station_logo_removed, station.name)
        }
    }

    fun previewCustomStream(name: String, url: String): Boolean {
        val preview = CustomStreamBuilder.build(name.ifBlank { "Custom Stream Preview" }, url)
        if (preview == null) {
            showMessage(R.string.msg_custom_stream_invalid_url)
            return false
        }
        play(preview)
        return true
    }

    fun saveCustomStream(
        name: String,
        url: String,
        groupNames: Collection<String>,
        customLogoUrl: String? = null,
        onSaved: (Station) -> Unit = {},
    ) {
        viewModelScope.launch {
            val cleanLogo = customLogoUrl?.trim()?.takeIf { it.isNotEmpty() }
            val saved = repo.saveCustomStream(name, url, groupNames, cleanLogo)
            if (saved == null) {
                showMessage(R.string.msg_custom_stream_name_and_url_required)
            } else {
                showMessage(R.string.msg_custom_stream_saved, saved.name)
                onSaved(saved)
            }
        }
    }

    fun saveCustomStream(name: String, url: String, groupName: String?, onSaved: (Station) -> Unit = {}) =
        saveCustomStream(name, url, listOfNotNull(groupName), customLogoUrl = null, onSaved = onSaved)

    fun toggleOnAirBookmark(id: Long) {
        viewModelScope.launch { repo.toggleOnAirBookmark(id) }
    }

    fun bookmarkCurrentTrack() {
        val ui = playback.state.value
        val station = ui.station ?: return
        val title = ui.trackTitle ?: return
        viewModelScope.launch {
            if (repo.bookmarkTrack(station, title)) {
                showMessage(R.string.msg_track_bookmarked, title)
            }
        }
    }

    /** Measured streaming data per month, newest first. */
    val dataUsage: StateFlow<List<MonthlyUsage>> =
        container.usage.months.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun resetDataUsage() {
        viewModelScope.launch {
            container.usage.reset()
            showMessage(R.string.msg_data_usage_reset)
        }
    }

    /** Readable playback-error log for export; [appVersion] and [device] go in the header. */
    suspend fun buildErrorLogText(appVersion: String, device: String): String =
        ErrorLogFormat.export(container.errorLog.entries(), appVersion, device)

    suspend fun errorLogCount(): Int = container.errorLog.entries().size

    fun clearErrorLog() {
        viewModelScope.launch {
            container.errorLog.clear()
            showMessage(R.string.msg_error_log_cleared)
        }
    }

    suspend fun buildBackupJson(): String {
        val payload = repo.buildBackupPayload(appearance.value)
        return BackupCodec.encode(payload)
    }

    fun parseBackup(rawJson: String): Pair<BackupPayload, BackupPreviewSummary>? =
        runCatching {
            val payload = BackupCodec.decode(rawJson)
            payload to BackupCodec.summarize(payload)
        }.getOrNull()

    fun applyBackup(payload: BackupPayload, replace: Boolean) {
        viewModelScope.launch {
            repo.restoreBackup(payload, replace)
            val playing = playback.state.value.station
            if (playing != null && (replace || payload.stations.any { it.id == playing.id })) {
                val restoredLogo = repo.localStation(playing.id)?.customLogoUrl
                if (restoredLogo != playing.customLogoUrl) {
                    playback.updateStationLogo(playing.id, restoredLogo)
                }
            }
            val prefs = payload.toAppearancePrefs()
            container.preferences.setThemeMode(prefs.themeMode)
            container.preferences.setDarkStyle(prefs.darkStyle)
            container.preferences.setAccent(prefs.accent)
            showMessage(if (replace) R.string.msg_backup_restored_replaced else R.string.msg_backup_merged)
        }
    }

    fun togglePin(station: Station, pinned: Boolean) {
        viewModelScope.launch {
            if (pinned) repo.unpin(station.id)
            else if (!repo.pin(station.id)) showMessage(R.string.msg_car_presets_full, PresetOrdering.MAX_PINS)
        }
    }

    fun movePin(from: Int, to: Int) {
        viewModelScope.launch { repo.movePin(from, to) }
    }

    fun setFavoriteSort(sort: FavoriteSort) { viewModelScope.launch { container.preferences.setFavoriteSort(sort) } }
    fun setStartTab(tab: StartTab) { viewModelScope.launch { container.preferences.setStartTab(tab) } }
    fun setShowRecents(show: Boolean) { viewModelScope.launch { container.preferences.setShowRecents(show) } }
    fun setFavoritesLayout(layout: FavoritesLayout) {
        viewModelScope.launch { container.preferences.setFavoritesLayout(layout) }
    }

    /** Saves a dragged custom order and switches the sort to it, so the result is what the user sees. */
    fun saveFavoriteOrder(orderedIds: List<String>) {
        viewModelScope.launch {
            repo.saveFavoriteOrder(orderedIds)
            container.preferences.setFavoriteSort(FavoriteSort.Custom)
        }
    }

    fun setThemeMode(m: ThemeMode) { viewModelScope.launch { container.preferences.setThemeMode(m) } }
    fun setDarkStyle(s: DarkStyle) { viewModelScope.launch { container.preferences.setDarkStyle(s) } }
    fun setAccent(a: Accent) { viewModelScope.launch { container.preferences.setAccent(a) } }

    fun setWifiOnly(enabled: Boolean) { viewModelScope.launch { container.preferences.setWifiOnly(enabled) } }
    fun setBufferProfile(profile: BufferProfile) { viewModelScope.launch { container.preferences.setBufferProfile(profile) } }
    fun setEqPreset(preset: EqPreset) { viewModelScope.launch { container.preferences.setEqPreset(preset) } }
    fun setSpatialAudio(enabled: Boolean) { viewModelScope.launch { container.preferences.setSpatialAudio(enabled) } }
    fun setLoudnessNorm(enabled: Boolean) { viewModelScope.launch { container.preferences.setLoudnessNorm(enabled) } }
    fun setTrackArtwork(enabled: Boolean) { viewModelScope.launch { container.preferences.setTrackArtwork(enabled) } }

    val carPrefs: StateFlow<CarPrefs> =
        container.preferences.carPrefs.stateIn(viewModelScope, SharingStarted.Eagerly, CarPrefs())
    fun setCarTiles(enabled: Boolean) { viewModelScope.launch { container.preferences.setCarTiles(enabled) } }
    fun setWheelStart(start: WheelStart) { viewModelScope.launch { container.preferences.setWheelStart(start) } }
    fun setCarAutoSkipBroken(enabled: Boolean) { viewModelScope.launch { container.preferences.setCarAutoSkipBroken(enabled) } }
}
