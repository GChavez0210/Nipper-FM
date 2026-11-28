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
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.openradio.data.StationLogoStorage
import app.openradio.domain.CustomStreamBuilder
import app.openradio.domain.Station
import app.openradio.ui.AppViewModel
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
    val shape = RoundedCornerShape(22.dp)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .neuRaised(shape = shape, elevation = 5.dp, accentGlow = accent)
            .clickable(onClick = onOpenReady)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StationArt(station, 48.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.History, contentDescription = null, tint = accent, modifier = Modifier.size(15.dp))
                Spacer(Modifier.width(5.dp))
                Text(
                    "Last station • Ready to start",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                station.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (station.location.isNotEmpty()) {
                Text(
                    station.location,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        IconButton(
            onClick = onPlayNow,
            modifier = Modifier
                .size(42.dp)
                .neuRaised(shape = RoundedCornerShape(14.dp), elevation = 4.dp),
        ) {
            Icon(Icons.Filled.PlayArrow, contentDescription = "Play ${station.name}", tint = accent)
        }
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
    val formatHint = when {
        url.isBlank() -> "Supports HLS (.m3u8), Icecast, and Shoutcast http(s):// streams"
        !urlValid -> "Enter a valid http:// or https:// stream URL"
        CustomStreamBuilder.isHlsUrl(url) -> "Detected format: HLS / M3U8 stream"
        else -> "Detected format: Icecast / Shoutcast direct stream"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add custom stream") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Station name") },
                    placeholder = { Text("e.g. SomaFM Groove Salad") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("Stream URL") },
                    placeholder = { Text("https://.../stream.mp3 or .m3u8") },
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
                    label = { Text("Logo image URL (optional)") },
                    placeholder = { Text("https://.../logo.png") },
                    singleLine = true,
                    isError = !logoValid,
                    modifier = Modifier.fillMaxWidth(),
                )

                Text(
                    "Collections (optional — choose any)",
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
                        Text("Preview stream")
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
                Text("Save to Favorites")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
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
        title = { Text("Collections for ${station.name}") },
        text = {
            Column(
                Modifier
                    .heightIn(max = 380.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "A station can belong to multiple collections. Android Auto presets stay independently ordered.",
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
                        placeholder = { Text("New collection") },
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
                        Icon(Icons.Filled.Add, contentDescription = "Create collection")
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
                        Text(if (station.customLogoUrl != null) "Change station logo" else "Set custom station logo")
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
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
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
        title = { Text("Logo for ${station.name}") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StationArt(previewStation, 96.dp)
                Text(
                    if (station.faviconUrl.isNullOrBlank()) {
                        "Radio Browser has no logo for this station. Pick an image from your device or enter an image URL. Custom logos are included in backups."
                    } else {
                        "Override this station's logo with a device image or an image URL. Custom logos are included in backups."
                    },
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
                    Text("Choose image from device")
                }
                OutlinedTextField(
                    value = urlText,
                    onValueChange = { urlText = it },
                    label = { Text("Or paste image URL") },
                    placeholder = { Text("https://example.com/logo.png") },
                    singleLine = true,
                    isError = urlText.isNotBlank() && !urlValid,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (urlText.isNotBlank() && !urlValid) {
                    Text(
                        "Enter a valid http:// or https:// image URL.",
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
                        Text("Remove custom logo")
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
                Text("Save URL")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}
