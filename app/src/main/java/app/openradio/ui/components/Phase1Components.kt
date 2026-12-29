package app.openradio.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.openradio.R
import app.openradio.data.StationLogoStorage
import app.openradio.domain.CustomStreamBuilder
import app.openradio.domain.Station
import app.openradio.ui.AppViewModel
import app.openradio.ui.localizedStationLocation
import app.openradio.ui.stationDisplayName
import app.openradio.ui.theme.neuRaised

/**
 * Tactile "Last Station" shortcut banner that prepares the last played station in the player
 * and opens Now Playing with playback ready to start on tap.
 */
@Composable
fun LastStationShortcutCard(
    station: Station,
    onOpenReady: () -> Unit,
    onPlayNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .neuRaised(shape = shape, elevation = 5.dp, accentGlow = accent)
            .clickable(onClick = onOpenReady)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StationArt(station, 48.dp, cornerRadius = 11.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.History, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(5.dp))
                Text(
                    stringResource(R.string.resume_listening),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                stationDisplayName(station),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val loc = localizedStationLocation(LocalResources.current, station)
            if (loc.isNotEmpty()) {
                Text(
                    loc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        PlayPauseButton(
            isPlaying = false,
            size = 40.dp,
            onClick = onPlayNow,
            highContrast = true,
        )
    }
}

/**
 * Dialog for adding a custom HLS/M3U8, Icecast, or Shoutcast stream URL, with multi-collection
 * selection, an optional custom logo URL, and a live playback preview before saving.
 */
@Composable
fun CustomStreamDialog(
    vm: AppViewModel,
    initialGroup: String? = null,
    onDismiss: () -> Unit,
) {
    val groups by vm.favoriteGroups.collectAsState()
    val ui by vm.playback.state.collectAsState()
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var logoUrl by remember { mutableStateOf("") }
    var selectedGroups by remember { mutableStateOf(listOfNotNull(initialGroup).toSet()) }
    var previewed by remember { mutableStateOf(false) }

    val urlValid = CustomStreamBuilder.isValidUrl(url)
    val logoValid = logoUrl.isBlank() || StationLogoStorage.isRemoteUrl(logoUrl)
    val formatHint = stringResource(
        when {
            url.isBlank() -> R.string.custom_stream_hint_default
            !urlValid -> R.string.custom_stream_hint_invalid
            CustomStreamBuilder.isHlsUrl(url) -> R.string.custom_stream_hint_hls
            else -> R.string.custom_stream_hint_direct
        },
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.explore_add_custom_stream)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.custom_stream_station_name)) },
                    placeholder = { Text(stringResource(R.string.custom_stream_station_name_placeholder)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text(stringResource(R.string.custom_stream_url)) },
                    placeholder = { Text(stringResource(R.string.custom_stream_url_placeholder)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    formatHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (url.isNotBlank() && !urlValid) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                OutlinedTextField(
                    value = logoUrl,
                    onValueChange = { logoUrl = it },
                    label = { Text(stringResource(R.string.custom_stream_logo_url)) },
                    placeholder = { Text("https://.../logo.png") },
                    singleLine = true,
                    isError = !logoValid,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(
                    stringResource(R.string.custom_stream_collections_optional),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(top = 4.dp),
                )
                Row(
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    groups.forEach { g ->
                        val checked = selectedGroups.any { it.equals(g, ignoreCase = true) }
                        FilterChip(
                            selected = checked,
                            onClick = {
                                selectedGroups = if (checked) {
                                    selectedGroups.filterNot { it.equals(g, ignoreCase = true) }.toSet()
                                } else {
                                    selectedGroups + g
                                }
                            },
                            label = { Text(g) },
                        )
                    }
                }

                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = {
                            if (vm.previewCustomStream(name, url)) {
                                previewed = true
                            }
                        },
                        enabled = urlValid,
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.custom_stream_preview))
                    }
                    if (previewed && ui.station?.isCustom == true) {
                        StatusChip(ui.status, ui.recoveryAttempt, ui.recoveryMax)
                    }
                }
            }
        },
        confirmButton = {
            FilledTonalButton(
                onClick = {
                    vm.saveCustomStream(
                        name = name,
                        url = url,
                        groupNames = selectedGroups,
                        customLogoUrl = logoUrl.trim().takeIf { it.isNotEmpty() },
                    ) {
                        onDismiss()
                    }
                },
                enabled = name.isNotBlank() && urlValid && logoValid,
            ) {
                Text(stringResource(R.string.custom_stream_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/**
 * Multi-select dialog to place a favorite station in one or more Collections (e.g. Commute +
 * Late Night) or create a new Collection inline. Android Auto car presets stay independent.
 */
@Composable
fun GroupAssignDialog(
    station: Station,
    groups: List<String>,
    currentGroups: List<String>,
    onSaveGroups: (Set<String>) -> Unit,
    onCreateGroup: (String) -> Unit,
    onEditLogo: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    var selected by remember(station.id, currentGroups) { mutableStateOf(currentGroups.toSet()) }
    var extraGroups by remember(station.id) { mutableStateOf<List<String>>(emptyList()) }
    var newGroup by remember { mutableStateOf("") }
    val allGroups = remember(groups, extraGroups) {
        (groups + extraGroups).distinctBy { it.lowercase() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.group_assign_title, stationDisplayName(station))) },
        text = {
            Column(
                Modifier
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    stringResource(R.string.group_assign_description),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                allGroups.forEach { group ->
                    val checked = selected.any { it.equals(group, ignoreCase = true) }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                selected = if (checked) {
                                    selected.filterNot { it.equals(group, ignoreCase = true) }.toSet()
                                } else {
                                    selected + group
                                }
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(
                            checked = checked,
                            onCheckedChange = { isChecked ->
                                selected = if (!isChecked) {
                                    selected.filterNot { it.equals(group, ignoreCase = true) }.toSet()
                                } else {
                                    selected + group
                                }
                            },
                        )
                        Icon(
                            Icons.Outlined.Folder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(group, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newGroup,
                        onValueChange = { newGroup = it },
                        placeholder = { Text(stringResource(R.string.favorites_new_collection)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    FilledTonalButton(
                        onClick = {
                            val clean = newGroup.trim()
                            if (clean.isNotEmpty()) {
                                onCreateGroup(clean)
                                extraGroups = (extraGroups + clean).distinctBy { it.lowercase() }
                                selected = selected + clean
                                newGroup = ""
                            }
                        },
                        enabled = newGroup.isNotBlank(),
                    ) {
                        Icon(
                            Icons.Filled.Add,
                            contentDescription = stringResource(R.string.group_assign_create_desc),
                        )
                    }
                }
                if (onEditLogo != null) {
                    Spacer(Modifier.height(4.dp))
                    OutlinedButton(
                        onClick = {
                            onDismiss()
                            onEditLogo()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            stringResource(
                                if (station.customLogoUrl != null) {
                                    R.string.group_assign_change_logo
                                } else {
                                    R.string.favorites_set_custom_logo
                                },
                            ),
                        )
                    }
                }
            }
        },
        confirmButton = {
            FilledTonalButton(
                onClick = {
                    onSaveGroups(selected)
                    onDismiss()
                },
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}

/**
 * Dialog to set a custom station logo from a device image or an HTTP(S) URL, included in backups.
 */
@Composable
fun StationLogoDialog(
    station: Station,
    onSaveUrl: (String) -> Unit,
    onPickImageUri: (Uri) -> Unit,
    onRemoveCustomLogo: () -> Unit,
    onDismiss: () -> Unit,
) {
    var urlText by remember(station.id, station.customLogoUrl) {
        mutableStateOf(station.customLogoUrl?.takeIf { StationLogoStorage.isRemoteUrl(it) }.orEmpty())
    }
    val urlValid = StationLogoStorage.isRemoteUrl(urlText)
    val previewStation = remember(station, urlText, urlValid) {
        if (urlValid) station.copy(customLogoUrl = urlText.trim()) else station
    }
    val imagePicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) {
            onPickImageUri(uri)
            onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.station_logo_title, stationDisplayName(station))) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StationArt(previewStation, 96.dp)
                Text(
                    stringResource(
                        if (station.faviconUrl.isNullOrBlank()) {
                            R.string.station_logo_missing_hint
                        } else {
                            R.string.station_logo_override_hint
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FilledTonalButton(
                    onClick = {
                        imagePicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.station_logo_choose_device))
                }
                OutlinedTextField(
                    value = urlText,
                    onValueChange = { urlText = it },
                    label = { Text(stringResource(R.string.station_logo_paste_url)) },
                    placeholder = { Text("https://example.com/logo.png") },
                    singleLine = true,
                    isError = urlText.isNotBlank() && !urlValid,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (urlText.isNotBlank() && !urlValid) {
                    Text(
                        stringResource(R.string.station_logo_invalid_url),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (station.customLogoUrl != null) {
                    TextButton(
                        onClick = {
                            onRemoveCustomLogo()
                            onDismiss()
                        },
                    ) {
                        Icon(Icons.Filled.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.station_logo_remove))
                    }
                }
            }
        },
        confirmButton = {
            FilledTonalButton(
                onClick = {
                    onSaveUrl(urlText.trim())
                    onDismiss()
                },
                enabled = urlValid,
            ) {
                Text(stringResource(R.string.station_logo_save_url))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) }
        },
    )
}
