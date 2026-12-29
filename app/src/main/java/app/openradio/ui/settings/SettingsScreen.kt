package app.openradio.ui.settings

import android.os.Build
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.openradio.R
import app.openradio.domain.BackupPayload
import app.openradio.domain.BackupPreviewSummary
import app.openradio.domain.BufferProfile
import app.openradio.domain.CarPlaylists
import app.openradio.domain.DataUsageEstimator
import app.openradio.domain.DataUsageMath
import app.openradio.domain.FavoriteSort
import app.openradio.domain.FavoritesLayout
import app.openradio.domain.StartTab
import app.openradio.domain.MonthlyUsage
import app.openradio.domain.Station
import app.openradio.domain.WheelStart
import app.openradio.ui.AppViewModel
import app.openradio.ui.labelRes
import app.openradio.ui.localizedAppearanceSummary
import app.openradio.ui.localizedHourlyDataUsage
import app.openradio.ui.subtitleRes
import app.openradio.ui.components.NeuDropdownSelector
import app.openradio.ui.components.NeuMenuOption
import app.openradio.ui.components.NipperSubTopBar
import app.openradio.ui.components.PlayPauseButton
import app.openradio.ui.components.StationArt
import app.openradio.ui.components.WaveformArt
import app.openradio.ui.theme.Accent
import app.openradio.ui.theme.ColorMath
import app.openradio.ui.theme.DarkStyle
import app.openradio.ui.theme.ThemeMode
import app.openradio.ui.theme.neuInset
import app.openradio.ui.theme.neuRaised
import app.openradio.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class SettingsSection(@param:StringRes val topBarTitleRes: Int) {
    Appearance(R.string.settings_section_appearance),
    Playback(R.string.settings_section_playback),
    Favorites(R.string.settings_section_favorites_topbar),
    AndroidAuto(R.string.settings_section_android_auto),
    Routines(R.string.settings_section_routines),
    BackupDiagnostics(R.string.settings_section_backup_topbar),
}

@Composable
fun SettingsScreen(vm: AppViewModel, onBack: () -> Unit, onOpenAbout: () -> Unit) {
    val prefs by vm.appearance.collectAsState()
    val playbackPrefs by vm.playbackPrefs.collectAsState()
    val carPrefs by vm.carPrefs.collectAsState()
    val favoritesPrefs by vm.favoritesPrefs.collectAsState()
    var activeSection by rememberSaveable { mutableStateOf<SettingsSection?>(null) }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pendingRestore by remember { mutableStateOf<Pair<BackupPayload, BackupPreviewSummary>?>(null) }
    var errorLogCount by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(activeSection) { errorLogCount = vm.errorLogCount() }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val json = vm.buildBackupJson()
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(json.toByteArray(Charsets.UTF_8))
                        } ?: error("Cannot open output stream")
                    }.isSuccess
                }
                vm.showMessage(if (ok) R.string.msg_backup_exported else R.string.msg_backup_export_failed)
            }
        }
    }

    val errorLogLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val version = runCatching {
                    context.packageManager.getPackageInfo(context.packageName, 0).versionName
                }.getOrNull() ?: "?"
                val device = "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}"
                val text = vm.buildErrorLogText(version, device)
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(text.toByteArray(Charsets.UTF_8))
                        } ?: error("Cannot open output stream")
                    }.isSuccess
                }
                vm.showMessage(if (ok) R.string.msg_error_log_exported else R.string.msg_error_log_export_failed)
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val raw = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    }.getOrNull()
                }
                val parsed = raw?.let(vm::parseBackup)
                if (parsed != null) {
                    pendingRestore = parsed
                } else {
                    vm.showMessage(R.string.msg_backup_invalid)
                }
            }
        }
    }

    if (activeSection != null) {
        BackHandler { activeSection = null }
    }

    Column(Modifier.fillMaxSize()) {
        NipperSubTopBar(
            title = stringResource(activeSection?.topBarTitleRes ?: R.string.action_settings),
            onBack = {
                if (activeSection != null) activeSection = null else onBack()
            },
        )

        key(activeSection) {
            Column(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                when (activeSection) {
                    null -> {
                        val wheelLabel = when (val w = carPrefs.wheelStart) {
                            WheelStart.LastStation -> stringResource(R.string.settings_auto_last_station)
                            WheelStart.Presets -> stringResource(R.string.settings_auto_presets)
                            WheelStart.AllFavorites -> stringResource(R.string.settings_auto_all_favorites)
                            is WheelStart.Collection -> w.name
                        }
                        val themeLabel = stringResource(prefs.themeMode.labelRes())
                        val darkStyleLabel = stringResource(prefs.darkStyle.labelRes())
                        val accentLabel = stringResource(prefs.accent.labelRes())
                        val appearanceSubtitle = if (prefs.themeMode == ThemeMode.Light) {
                            "$themeLabel · $accentLabel"
                        } else {
                            "$themeLabel · $darkStyleLabel · $accentLabel"
                        }
                        Spacer(Modifier.height(6.dp))
                        SettingsHubRow(
                            icon = Icons.Filled.Palette,
                            title = stringResource(R.string.settings_section_appearance),
                            subtitle = appearanceSubtitle,
                            onClick = { activeSection = SettingsSection.Appearance },
                        )
                        SettingsHubRow(
                            icon = Icons.Filled.GraphicEq,
                            title = stringResource(R.string.settings_section_playback),
                            subtitle = stringResource(
                                R.string.settings_hub_playback_subtitle,
                                stringResource(playbackPrefs.bufferProfile.labelRes()),
                                stringResource(playbackPrefs.eqPreset.labelRes()),
                            ),
                            onClick = { activeSection = SettingsSection.Playback },
                        )
                        SettingsHubRow(
                            icon = Icons.Filled.Favorite,
                            title = stringResource(R.string.settings_section_favorites),
                            subtitle = stringResource(
                                R.string.settings_hub_favorites_subtitle,
                                stringResource(favoritesPrefs.startTab.labelRes()),
                                stringResource(favoritesPrefs.sort.labelRes()),
                            ),
                            onClick = { activeSection = SettingsSection.Favorites },
                        )
                        SettingsHubRow(
                            icon = Icons.Filled.DirectionsCar,
                            title = stringResource(R.string.settings_section_android_auto),
                            subtitle = stringResource(
                                R.string.settings_hub_auto_subtitle,
                                stringResource(
                                    if (carPrefs.tiles) R.string.settings_hub_auto_tiles else R.string.settings_hub_auto_list,
                                ),
                                wheelLabel,
                            ),
                            onClick = { activeSection = SettingsSection.AndroidAuto },
                        )
                        SettingsHubRow(
                            icon = Icons.Filled.Alarm,
                            title = stringResource(R.string.settings_section_routines),
                            subtitle = stringResource(R.string.settings_hub_routines_subtitle),
                            onClick = { activeSection = SettingsSection.Routines },
                        )
                        SettingsHubRow(
                            icon = Icons.Filled.Backup,
                            title = stringResource(R.string.settings_section_backup),
                            subtitle = stringResource(R.string.settings_hub_backup_subtitle),
                            onClick = { activeSection = SettingsSection.BackupDiagnostics },
                        )
                        SettingsHubRow(
                            icon = Icons.Filled.Info,
                            title = stringResource(R.string.settings_about_title),
                            subtitle = stringResource(R.string.settings_about_subtitle),
                            onClick = onOpenAbout,
                            showDivider = false,
                        )
                        Spacer(Modifier.height(24.dp))
                    }

                    SettingsSection.Appearance -> AppearanceSettingsPage(vm)
                    SettingsSection.Playback -> PlaybackAudioSettings(vm)
                    SettingsSection.Favorites -> FavoritesSettings(vm)
                    SettingsSection.AndroidAuto -> AndroidAutoSettings(vm)
                    SettingsSection.Routines -> {
                        Spacer(Modifier.height(8.dp))
                        ListeningRoutinesSettings(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .neuRaised(shape = RoundedCornerShape(22.dp), elevation = 5.dp)
                                .padding(18.dp),
                        )
                        Spacer(Modifier.height(28.dp))
                    }
                    SettingsSection.BackupDiagnostics -> BackupDiagnosticsPage(
                        errorLogCount = errorLogCount,
                        onExportBackup = { exportLauncher.launch("nipperfm-backup.json") },
                        onImportBackup = { importLauncher.launch(arrayOf("application/json", "*/*")) },
                        onExportErrorLog = { errorLogLauncher.launch("nipperfm-playback-errors.txt") },
                        onClearErrorLog = {
                            vm.clearErrorLog()
                            errorLogCount = 0
                        },
                    )
                }
            }
        }
    }

    pendingRestore?.let { (payload, summary) ->
        val resources = LocalResources.current
        RestorePreviewDialog(
            summary = summary,
            appearanceSummary = localizedAppearanceSummary(resources, payload.toAppearancePrefs()),
            onMerge = {
                vm.applyBackup(payload, replace = false)
                pendingRestore = null
            },
            onReplace = {
                vm.applyBackup(payload, replace = true)
                pendingRestore = null
            },
            onDismiss = { pendingRestore = null },
        )
    }
}

@Composable
private fun SettingsHubRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    showDivider: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 15.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(21.dp),
            )
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(2.dp))
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            Icons.Filled.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (showDivider) {
        HorizontalDivider(
            modifier = Modifier.padding(start = 74.dp, end = 20.dp),
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
        )
    }
}

@Composable
private fun AppearanceSettingsPage(vm: AppViewModel) {
    val prefs by vm.appearance.collectAsState()
    val accent = MaterialTheme.colorScheme.primary

    Section(stringResource(R.string.settings_appearance_preview))
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .neuRaised(
                shape = RoundedCornerShape(22.dp),
                elevation = 6.dp,
                accentGlow = accent,
            )
            .padding(16.dp),
    ) {
        val demo = Station("preview", "KEXP 90.3 FM", "", country = "United States", state = "Seattle")
        Row(verticalAlignment = Alignment.CenterVertically) {
            StationArt(demo, 52.dp, cornerRadius = 12.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(demo.name, style = MaterialTheme.typography.titleMedium)
                Text("Seattle · Indie · 128k", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            PlayPauseButton(isPlaying = false, size = 44.dp, highContrast = true, onClick = {})
        }
        Spacer(Modifier.height(12.dp))
        WaveformArt(Modifier.fillMaxWidth())
    }

    Section(stringResource(R.string.settings_appearance_theme))
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .neuInset(shape = RoundedCornerShape(20.dp), depth = 4.dp)
            .padding(5.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        ThemeMode.entries.forEach { mode ->
            val selected = prefs.themeMode == mode
            val shape = RoundedCornerShape(15.dp)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .then(
                        if (selected) {
                            Modifier.neuRaised(shape = shape, elevation = 4.dp, accentGlow = accent)
                        } else {
                            Modifier
                        },
                    )
                    .selectable(
                        selected = selected,
                        role = Role.RadioButton,
                        onClick = { vm.setThemeMode(mode) },
                    )
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(mode.labelRes()),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    Section(stringResource(R.string.settings_appearance_dark_surface))
    Column(
        Modifier
            .selectableGroup()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        DarkStyle.entries.forEach { style ->
            val selected = prefs.darkStyle == style
            val shape = RoundedCornerShape(18.dp)
            Row(
                Modifier
                    .fillMaxWidth()
                    .then(
                        if (selected) {
                            Modifier.neuInset(shape = shape, depth = 4.dp, accentBorder = accent)
                        } else {
                            Modifier.neuRaised(shape = shape, elevation = 5.dp)
                        },
                    )
                    .selectable(
                        selected = selected,
                        role = Role.RadioButton,
                        onClick = { vm.setDarkStyle(style) },
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = selected, onClick = null)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(
                        stringResource(style.labelRes()),
                        style = MaterialTheme.typography.titleMedium,
                        color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        stringResource(style.subtitleRes()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    Section(stringResource(R.string.settings_appearance_accent_color))
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .neuRaised(shape = RoundedCornerShape(22.dp), elevation = 5.dp)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val entries = Accent.entries
        val firstRow = entries.take(4)
        val secondRow = entries.drop(4)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            firstRow.forEach { item -> Swatch(item, item == prefs.accent) { vm.setAccent(item) } }
        }
        if (secondRow.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                secondRow.forEach { item -> Swatch(item, item == prefs.accent) { vm.setAccent(item) } }
            }
        }
    }
    Spacer(Modifier.height(28.dp))
}

@Composable
private fun BackupDiagnosticsPage(
    errorLogCount: Int?,
    onExportBackup: () -> Unit,
    onImportBackup: () -> Unit,
    onExportErrorLog: () -> Unit,
    onClearErrorLog: () -> Unit,
) {
    Section(stringResource(R.string.settings_backup_restore))
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .neuRaised(shape = RoundedCornerShape(22.dp), elevation = 5.dp)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.settings_backup_restore_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FilledTonalButton(
                onClick = onExportBackup,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Filled.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.settings_backup_export))
            }
            OutlinedButton(
                onClick = onImportBackup,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Filled.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.settings_backup_restore_action))
            }
        }
    }

    Section(stringResource(R.string.settings_diagnostics))
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .neuRaised(shape = RoundedCornerShape(22.dp), elevation = 5.dp)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val entriesSuffix = errorLogCount?.let { count ->
            " " + pluralStringResource(R.plurals.settings_diagnostics_entries, count, count)
        }.orEmpty()
        Text(
            stringResource(R.string.settings_diagnostics_note) + entriesSuffix,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FilledTonalButton(
                onClick = onExportErrorLog,
                enabled = errorLogCount != 0,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Filled.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.settings_diagnostics_export_log))
            }
            OutlinedButton(
                onClick = onClearErrorLog,
                enabled = errorLogCount != 0,
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.settings_diagnostics_clear))
            }
        }
    }
    Spacer(Modifier.height(28.dp))
}

@Composable
private fun PlaybackAudioSettings(vm: AppViewModel) {
    val prefs by vm.playbackPrefs.collectAsState()
    val resumePreference = remember(vm) { vm.resumeHeadset }
    val resumeHeadset by resumePreference.collectAsState(initial = false)

    val resources = LocalResources.current
    Section(stringResource(R.string.settings_sound_and_eq))
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .neuRaised(shape = RoundedCornerShape(22.dp), elevation = 5.dp)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        EqualizerPresetPicker(prefs.eqPreset, vm::setEqPreset)
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        PlaybackSwitch(stringResource(R.string.settings_spatial_audio), prefs.spatialAudio, vm::setSpatialAudio)
        PlaybackSwitch(stringResource(R.string.settings_loudness_norm), prefs.loudnessNorm, vm::setLoudnessNorm)
    }

    Section(stringResource(R.string.settings_streaming_behavior))
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .neuRaised(shape = RoundedCornerShape(22.dp), elevation = 5.dp)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PlaybackSwitch(stringResource(R.string.playback_status_wifi_only), prefs.wifiOnly, vm::setWifiOnly)
        PlaybackSwitch(stringResource(R.string.settings_resume_headset), resumeHeadset, vm::setResumeHeadset)
        Text(
            stringResource(R.string.settings_resume_headset_sub),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        PlaybackSwitch(stringResource(R.string.settings_track_artwork), prefs.trackArtwork, vm::setTrackArtwork)
        Text(
            stringResource(R.string.settings_track_artwork_sub),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        Text(stringResource(R.string.settings_buffer_profile), style = MaterialTheme.typography.titleMedium)
        NeuDropdownSelector(
            label = "${stringResource(prefs.bufferProfile.labelRes())} · ${stringResource(prefs.bufferProfile.subtitleRes())}",
            active = true,
            options = BufferProfile.entries.map {
                NeuMenuOption(resources.getString(it.labelRes()), it, resources.getString(it.subtitleRes()))
            },
            modifier = Modifier.fillMaxWidth(),
            fillAnchor = true,
            onSelect = vm::setBufferProfile,
        )
    }

    Section(stringResource(R.string.settings_data_usage))
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .neuRaised(shape = RoundedCornerShape(22.dp), elevation = 5.dp)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        DataUsageSummary(vm)
    }
    Spacer(Modifier.height(28.dp))
}

@Composable
private fun FavoritesSettings(vm: AppViewModel) {
    val prefs by vm.favoritesPrefs.collectAsState()
    val resources = LocalResources.current

    Spacer(Modifier.height(10.dp))
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .neuRaised(shape = RoundedCornerShape(22.dp), elevation = 5.dp)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.settings_open_app_on), style = MaterialTheme.typography.titleMedium)
        NeuDropdownSelector(
            label = stringResource(prefs.startTab.labelRes()),
            active = true,
            options = StartTab.entries.map { NeuMenuOption(resources.getString(it.labelRes()), it) },
            modifier = Modifier.fillMaxWidth(),
            fillAnchor = true,
            onSelect = vm::setStartTab,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        Text(stringResource(R.string.settings_sort_favorites_by), style = MaterialTheme.typography.titleMedium)
        NeuDropdownSelector(
            label = stringResource(prefs.sort.labelRes()),
            active = true,
            options = FavoriteSort.entries.map { NeuMenuOption(resources.getString(it.labelRes()), it) },
            modifier = Modifier.fillMaxWidth(),
            fillAnchor = true,
            onSelect = vm::setFavoriteSort,
        )
        Text(
            stringResource(R.string.settings_sort_favorites_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        Text(stringResource(R.string.settings_favorites_layout), style = MaterialTheme.typography.titleMedium)
        NeuDropdownSelector(
            label = stringResource(prefs.layout.labelRes()),
            active = true,
            options = FavoritesLayout.entries.map { NeuMenuOption(resources.getString(it.labelRes()), it) },
            modifier = Modifier.fillMaxWidth(),
            fillAnchor = true,
            onSelect = vm::setFavoritesLayout,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        PlaybackSwitch(stringResource(R.string.settings_show_recents), prefs.showRecents, vm::setShowRecents)
        Text(
            stringResource(R.string.settings_show_recents_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Spacer(Modifier.height(28.dp))
}

@Composable
private fun AndroidAutoSettings(vm: AppViewModel) {
    val prefs by vm.carPrefs.collectAsState()
    val favorites by vm.favorites.collectAsState()
    val resources = LocalResources.current
    val collections = remember(favorites) { CarPlaylists.collectionNames(favorites) }
    val lastStationLabel = stringResource(R.string.settings_auto_last_station)
    val options = buildList<NeuMenuOption<WheelStart>> {
        add(NeuMenuOption(lastStationLabel, WheelStart.LastStation, resources.getString(R.string.settings_auto_last_station_sub)))
        add(NeuMenuOption(resources.getString(R.string.settings_auto_presets), WheelStart.Presets, resources.getString(R.string.settings_auto_presets_sub)))
        add(NeuMenuOption(resources.getString(R.string.settings_auto_all_favorites), WheelStart.AllFavorites, null))
        val collectionSub = resources.getString(R.string.settings_auto_collection)
        collections.forEach { add(NeuMenuOption(it, WheelStart.Collection(it), collectionSub)) }
        val selected = prefs.wheelStart
        if (selected is WheelStart.Collection && collections.none { it.equals(selected.name, ignoreCase = true) }) {
            add(NeuMenuOption(selected.name, selected, resources.getString(R.string.settings_auto_empty_collection)))
        }
    }
    val selectedLabel = options.firstOrNull { opt ->
        val a = opt.value
        val b = prefs.wheelStart
        a == b || (a is WheelStart.Collection && b is WheelStart.Collection && a.name.equals(b.name, ignoreCase = true))
    }?.label ?: lastStationLabel

    Spacer(Modifier.height(10.dp))
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .neuRaised(shape = RoundedCornerShape(22.dp), elevation = 5.dp)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PlaybackSwitch(stringResource(R.string.settings_auto_show_tiles), prefs.tiles, vm::setCarTiles)
        Text(
            stringResource(R.string.settings_auto_show_tiles_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        PlaybackSwitch(stringResource(R.string.settings_auto_skip_unavailable), prefs.autoSkipBroken, vm::setCarAutoSkipBroken)
        Text(
            stringResource(R.string.settings_auto_skip_unavailable_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        Text(stringResource(R.string.settings_auto_wheel_start), style = MaterialTheme.typography.titleMedium)
        NeuDropdownSelector(
            label = selectedLabel,
            active = true,
            options = options,
            modifier = Modifier.fillMaxWidth(),
            fillAnchor = true,
            onSelect = vm::setWheelStart,
        )
        Text(
            stringResource(R.string.settings_auto_wheel_start_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Spacer(Modifier.height(28.dp))
}

/** Measured streaming data for this month and last month, split into mobile and Wi-Fi. */
@Composable
private fun DataUsageSummary(vm: AppViewModel) {
    val months by vm.dataUsage.collectAsState()
    val resources = LocalResources.current
    val thisKey = remember { DataUsageMath.monthKey(System.currentTimeMillis()) }
    val current = months.firstOrNull { it.month == thisKey } ?: MonthlyUsage(thisKey, 0, 0)
    val last = months.firstOrNull { it.month == DataUsageMath.previousMonth(thisKey) }
    val hourlyEstimate = localizedHourlyDataUsage(resources, 128) ?: DataUsageEstimator.formatHourly(128).orEmpty()
    UsageLine(stringResource(R.string.settings_usage_this_month), current)
    Text(
        stringResource(R.string.settings_usage_rate_note, hourlyEstimate),
        style = MaterialTheme.typography.bodySmall.tabular(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (last != null) UsageLine(stringResource(R.string.settings_usage_last_month), last)
    if (months.isNotEmpty()) {
        TextButton(onClick = vm::resetDataUsage, contentPadding = PaddingValues(0.dp)) {
            Text(stringResource(R.string.settings_usage_reset_counters))
        }
    }
}

@Composable
private fun UsageLine(label: String, usage: MonthlyUsage) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(
            stringResource(
                R.string.settings_usage_mobile_wifi,
                DataUsageMath.format(usage.mobileBytes),
                DataUsageMath.format(usage.wifiBytes),
            ),
            style = MaterialTheme.typography.bodyMedium.tabular(),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PlaybackSwitch(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun RestorePreviewDialog(
    summary: BackupPreviewSummary,
    appearanceSummary: String,
    onMerge: () -> Unit,
    onReplace: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_restore_preview_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.settings_restore_preview_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                PreviewRow(stringResource(R.string.nav_favorites), "${summary.favoriteCount}")
                PreviewRow(stringResource(R.string.settings_restore_row_collections), "${summary.groupCount}")
                PreviewRow(stringResource(R.string.settings_restore_row_car_presets), "${summary.presetCount}")
                PreviewRow(stringResource(R.string.settings_restore_row_custom_streams), "${summary.customStreamCount}")
                if (summary.customLogoCount > 0) {
                    PreviewRow(stringResource(R.string.settings_restore_row_custom_logos), "${summary.customLogoCount}")
                }
                PreviewRow(stringResource(R.string.settings_section_appearance), appearanceSummary)
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onReplace) { Text(stringResource(R.string.settings_restore_replace)) }
                FilledTonalButton(onClick = onMerge) { Text(stringResource(R.string.settings_restore_merge)) }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

@Composable
private fun PreviewRow(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium.tabular(),
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}

@Composable
private fun Section(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 20.dp, top = 18.dp, bottom = 8.dp),
    )
}

@Composable
private fun Swatch(accent: Accent, selected: Boolean, onClick: () -> Unit) {
    val isDark = MaterialTheme.colorScheme.background.luminanceIsDark()
    val isLightGraphite = !isDark && accent == Accent.OffWhite
    val swatchArgb = if (isDark || isLightGraphite) accent.dark else accent.light
    val fill = Color(swatchArgb)
    val checkColor = if (isLightGraphite) Color(accent.light) else Color(ColorMath.onColor(swatchArgb))
    val accentLabel = stringResource(accent.labelRes())
    val accentDesc = if (selected) stringResource(R.string.settings_accent_selected_desc, accentLabel) else accentLabel
    Column(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp)
            .semantics { contentDescription = accentDesc },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(44.dp)
                .then(
                    if (selected) {
                        Modifier
                            .border(2.5.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                            .padding(4.dp)
                    } else {
                        Modifier
                    },
                )
                .clip(CircleShape)
                .background(fill)
                .border(
                    width = if (isLightGraphite) 2.dp else 1.dp,
                    color = if (isLightGraphite) Color(accent.light) else MaterialTheme.colorScheme.outline.copy(alpha = 0.35f),
                    shape = CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (selected) {
                Icon(
                    Icons.Filled.Check,
                    contentDescription = null,
                    tint = checkColor,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            accentLabel,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun Color.luminanceIsDark(): Boolean = (red * 0.2126f + green * 0.7152f + blue * 0.0722f) < 0.4f
