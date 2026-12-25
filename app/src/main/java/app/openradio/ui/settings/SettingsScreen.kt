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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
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

private enum class SettingsSection(val title: String) {
    Appearance("Appearance"),
    Playback("Playback & Audio"),
    Favorites("Favorites & Start Screen"),
    AndroidAuto("Android Auto"),
    Routines("Scheduled Listening"),
    BackupDiagnostics("Backup & Diagnostics"),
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
                vm.showMessage(if (ok) "Backup exported." else "Failed to export backup.")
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
                vm.showMessage(if (ok) "Error log exported." else "Failed to export error log.")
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
                    vm.showMessage("Invalid backup file.")
                }
            }
        }
    }

    if (activeSection != null) {
        BackHandler { activeSection = null }
    }

    Column(Modifier.fillMaxSize()) {
        NipperSubTopBar(
            title = activeSection?.title ?: "Settings",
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
                            WheelStart.LastStation -> "Last station"
                            WheelStart.Presets -> "Presets"
                            WheelStart.AllFavorites -> "All favorites"
                            is WheelStart.Collection -> w.name
                        }
                        val appearanceSubtitle = if (prefs.themeMode == ThemeMode.Light) {
                            "${prefs.themeMode.label} · ${prefs.accent.label}"
                        } else {
                            "${prefs.themeMode.label} · ${prefs.darkStyle.label} · ${prefs.accent.label}"
                        }
                        Spacer(Modifier.height(6.dp))
                        SettingsHubRow(
                            icon = Icons.Filled.Palette,
                            title = "Appearance",
                            subtitle = appearanceSubtitle,
                            onClick = { activeSection = SettingsSection.Appearance },
                        )
                        SettingsHubRow(
                            icon = Icons.Filled.GraphicEq,
                            title = "Playback & Audio",
                            subtitle = "${playbackPrefs.bufferProfile.label} · EQ: ${playbackPrefs.eqPreset.label}",
                            onClick = { activeSection = SettingsSection.Playback },
                        )
                        SettingsHubRow(
                            icon = Icons.Filled.Favorite,
                            title = "Favorites & Start Screen",
                            subtitle = "Opens on ${favoritesPrefs.startTab.label} · Sort: ${favoritesPrefs.sort.label}",
                            onClick = { activeSection = SettingsSection.Favorites },
                        )
                        SettingsHubRow(
                            icon = Icons.Filled.DirectionsCar,
                            title = "Android Auto",
                            subtitle = "${if (carPrefs.tiles) "Grid tiles" else "List rows"} · Play starts $wheelLabel",
                            onClick = { activeSection = SettingsSection.AndroidAuto },
                        )
                        SettingsHubRow(
                            icon = Icons.Filled.Alarm,
                            title = "Scheduled Listening",
                            subtitle = "Wake-up alarms & recurring station routines",
                            onClick = { activeSection = SettingsSection.Routines },
                        )
                        SettingsHubRow(
                            icon = Icons.Filled.Backup,
                            title = "Backup & Diagnostics",
                            subtitle = "JSON backup & error logs",
                            onClick = { activeSection = SettingsSection.BackupDiagnostics },
                        )
                        SettingsHubRow(
                            icon = Icons.Filled.Info,
                            title = "About Nipper FM",
                            subtitle = "Version, credits & open source",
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
        RestorePreviewDialog(
            summary = summary,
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

    Section("Preview")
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

    Section("Theme")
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
                    mode.label,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    Section("Dark surface")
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
                        style.label,
                        style = MaterialTheme.typography.titleMedium,
                        color = if (selected) accent else MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        style.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    Section("Accent color")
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
    Section("Backup & Restore")
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .neuRaised(shape = RoundedCornerShape(22.dp), elevation = 5.dp)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "Save or restore favorites, collections, car presets, custom streams, and appearance.",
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
                Text("Export")
            }
            OutlinedButton(
                onClick = onImportBackup,
                modifier = Modifier.weight(1f),
            ) {
                Icon(Icons.Filled.FileDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Restore")
            }
        }
    }

    Section("Diagnostics")
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .neuRaised(shape = RoundedCornerShape(22.dp), elevation = 5.dp)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "Playback errors, retries and feed failovers are kept on this device only. " +
                "Export the log to share it when reporting a problem." +
                (errorLogCount?.let { " $it entries." } ?: ""),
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
                Text("Export log")
            }
            OutlinedButton(
                onClick = onClearErrorLog,
                enabled = errorLogCount != 0,
                modifier = Modifier.weight(1f),
            ) {
                Text("Clear")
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

    Section("Sound & Equalizer")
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
        PlaybackSwitch("Spatial audio", prefs.spatialAudio, vm::setSpatialAudio)
        PlaybackSwitch("Loudness normalization", prefs.loudnessNorm, vm::setLoudnessNorm)
    }

    Section("Streaming & Behavior")
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .neuRaised(shape = RoundedCornerShape(22.dp), elevation = 5.dp)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PlaybackSwitch("Wi-Fi only", prefs.wifiOnly, vm::setWifiOnly)
        PlaybackSwitch("Resume when headphones reconnect", resumeHeadset, vm::setResumeHeadset)
        Text(
            "Resumes after an audio device disconnects.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        PlaybackSwitch("Look up album artwork", prefs.trackArtwork, vm::setTrackArtwork)
        Text(
            "When a station names the song, Nipper FM searches the iTunes catalog for its cover. Only the artist and title are sent.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        Text("Buffer profile", style = MaterialTheme.typography.titleMedium)
        NeuDropdownSelector(
            label = "${prefs.bufferProfile.label} · ${prefs.bufferProfile.subtitle}",
            active = true,
            options = BufferProfile.entries.map { NeuMenuOption(it.label, it, it.subtitle) },
            modifier = Modifier.fillMaxWidth(),
            fillAnchor = true,
            onSelect = vm::setBufferProfile,
        )
    }

    Section("Data Usage")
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

    Spacer(Modifier.height(10.dp))
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .neuRaised(shape = RoundedCornerShape(22.dp), elevation = 5.dp)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Open the app on", style = MaterialTheme.typography.titleMedium)
        NeuDropdownSelector(
            label = prefs.startTab.label,
            active = true,
            options = StartTab.entries.map { NeuMenuOption(it.label, it) },
            modifier = Modifier.fillMaxWidth(),
            fillAnchor = true,
            onSelect = vm::setStartTab,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        Text("Sort favorites by", style = MaterialTheme.typography.titleMedium)
        NeuDropdownSelector(
            label = prefs.sort.label,
            active = true,
            options = FavoriteSort.entries.map { NeuMenuOption(it.label, it) },
            modifier = Modifier.fillMaxWidth(),
            fillAnchor = true,
            onSelect = vm::setFavoriteSort,
        )
        Text(
            "Saved across restarts. Android Auto lists favorites and Collections in this order, and next " +
                "and previous follow it. For your own order, use the reorder button on the Favorites screen.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        Text("Layout", style = MaterialTheme.typography.titleMedium)
        NeuDropdownSelector(
            label = prefs.layout.label,
            active = true,
            options = FavoritesLayout.entries.map { NeuMenuOption(it.label, it) },
            modifier = Modifier.fillMaxWidth(),
            fillAnchor = true,
            onSelect = vm::setFavoritesLayout,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        PlaybackSwitch("Show Recently Played", prefs.showRecents, vm::setShowRecents)
        Text(
            "The Recently Played list and recent stations in Quick Play on the Favorites screen.",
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
    val collections = remember(favorites) { CarPlaylists.collectionNames(favorites) }
    val options = buildList<NeuMenuOption<WheelStart>> {
        add(NeuMenuOption("Last station", WheelStart.LastStation, "Resume what you played last"))
        add(NeuMenuOption("Presets", WheelStart.Presets, "Your Android Auto presets"))
        add(NeuMenuOption("All favorites", WheelStart.AllFavorites, null))
        collections.forEach { add(NeuMenuOption(it, WheelStart.Collection(it), "Collection")) }
        val selected = prefs.wheelStart
        if (selected is WheelStart.Collection && collections.none { it.equals(selected.name, ignoreCase = true) }) {
            add(NeuMenuOption(selected.name, selected, "Empty collection"))
        }
    }
    val selectedLabel = options.firstOrNull { opt ->
        val a = opt.value
        val b = prefs.wheelStart
        a == b || (a is WheelStart.Collection && b is WheelStart.Collection && a.name.equals(b.name, ignoreCase = true))
    }?.label ?: "Last station"

    Spacer(Modifier.height(10.dp))
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .neuRaised(shape = RoundedCornerShape(22.dp), elevation = 5.dp)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        PlaybackSwitch("Show presets as tiles", prefs.tiles, vm::setCarTiles)
        Text(
            "Presets and playlists appear as a grid of station logos instead of rows.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        PlaybackSwitch("Skip unavailable stations", prefs.autoSkipBroken, vm::setCarAutoSkipBroken)
        Text(
            "If a station fails to load in Android Auto, skip to the next one in the list or return " +
                "to what was playing before.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
        Text("Steering wheel Play starts", style = MaterialTheme.typography.titleMedium)
        NeuDropdownSelector(
            label = selectedLabel,
            active = true,
            options = options,
            modifier = Modifier.fillMaxWidth(),
            fillAnchor = true,
            onSelect = vm::setWheelStart,
        )
        Text(
            "Also applies to Bluetooth play buttons and \"Play Nipper FM\". Next and previous move " +
                "through the chosen playlist, and start it when nothing is playing, for steering " +
                "wheels without a Play button. Collections appear under Library in the car.",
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
    val thisKey = remember { DataUsageMath.monthKey(System.currentTimeMillis()) }
    val current = months.firstOrNull { it.month == thisKey } ?: MonthlyUsage(thisKey, 0, 0)
    val last = months.firstOrNull { it.month == DataUsageMath.previousMonth(thisKey) }
    UsageLine("This month", current)
    Text(
        "${DataUsageEstimator.formatHourly(128)} at 128 kbps on mobile data.",
        style = MaterialTheme.typography.bodySmall.tabular(),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (last != null) UsageLine("Last month", last)
    if (months.isNotEmpty()) {
        TextButton(onClick = vm::resetDataUsage, contentPadding = PaddingValues(0.dp)) { Text("Reset counters") }
    }
}

@Composable
private fun UsageLine(label: String, usage: MonthlyUsage) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(
            "Mobile ${DataUsageMath.format(usage.mobileBytes)} · Wi-Fi ${DataUsageMath.format(usage.wifiBytes)}",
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
    onMerge: () -> Unit,
    onReplace: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Restore backup preview") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Choose how to restore these items.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                PreviewRow("Favorites", "${summary.favoriteCount}")
                PreviewRow("Collections", "${summary.groupCount}")
                PreviewRow("Car Presets", "${summary.presetCount}")
                PreviewRow("Custom Streams", "${summary.customStreamCount}")
                if (summary.customLogoCount > 0) {
                    PreviewRow("Custom Logos", "${summary.customLogoCount}")
                }
                PreviewRow("Appearance", summary.appearanceSummary)
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onReplace) { Text("Replace") }
                FilledTonalButton(onClick = onMerge) { Text("Merge") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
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
        Text(value, style = MaterialTheme.typography.bodyMedium.tabular(), fontWeight = FontWeight.SemiBold)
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
    Column(
        Modifier
            .clip(RoundedCornerShape(16.dp))
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp)
            .semantics { contentDescription = accent.label + if (selected) ", selected" else "" },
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
            accent.label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun Color.luminanceIsDark(): Boolean = (red * 0.2126f + green * 0.7152f + blue * 0.0722f) < 0.4f
