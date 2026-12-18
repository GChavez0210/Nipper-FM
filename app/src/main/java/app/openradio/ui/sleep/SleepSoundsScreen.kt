package app.openradio.ui.sleep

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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Grain
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Roofing
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Thunderstorm
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.openradio.domain.SLEEP_TIMER_STEPS
import app.openradio.domain.SleepSound
import app.openradio.domain.SleepSoundCatalog
import app.openradio.ui.AppViewModel
import app.openradio.ui.theme.neuInset
import app.openradio.ui.theme.neuRaised
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun SleepSoundsScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onOpenCredits: () -> Unit,
) {
    val context = LocalContext.current
    val catalogResult = remember(context) { SleepSoundCatalog.load(context.applicationContext) }
    val state by vm.sleepSounds.state.collectAsState()
    var showTimerChooser by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("Back") }
            Spacer(Modifier.width(4.dp))
            Text(
                "Sleep sounds",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
        }

        // Sleep timer & stop bar
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.sleepEndsAtMs > 0L) {
                val endLabel = remember(state.sleepEndsAtMs) {
                    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(state.sleepEndsAtMs))
                }
                Text(
                    "Sleep timer · Ends $endLabel",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.sleepSounds.addSleepMinutes(15) }) {
                        Text("+15 min")
                    }
                    OutlinedButton(onClick = { vm.sleepSounds.setSleepTimer(null) }) {
                        Text("Turn off")
                    }
                }
            } else {
                AssistChip(
                    onClick = { showTimerChooser = true },
                    label = { Text("Set sleep timer") },
                    leadingIcon = {
                        Icon(Icons.Filled.Bedtime, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                )
            }

            if (state.soundId != null) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledTonalButton(onClick = { vm.toggleSleepSound() }) {
                        Icon(
                            if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(if (state.isPlaying) "Pause" else "Resume")
                    }
                    OutlinedButton(onClick = { vm.sleepSounds.stop() }) {
                        Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Stop")
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        val sounds = catalogResult.getOrNull()
        if (sounds == null) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    "Couldn't load the bundled sleep sounds.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 104.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(sounds, key = { it.id }) { sound ->
                    val isSelected = state.soundId == sound.id
                    val isPlaying = isSelected && state.isPlaying
                    SleepSoundTile(
                        sound = sound,
                        isSelected = isSelected,
                        isPlaying = isPlaying,
                        onClick = {
                            if (isSelected) {
                                vm.toggleSleepSound()
                            } else {
                                vm.playSleepSound(sound)
                            }
                        },
                    )
                }
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp, bottom = 20.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        TextButton(onClick = onOpenCredits) {
                            Text("Sleep sound credits")
                        }
                    }
                }
            }
        }
    }

    if (showTimerChooser) {
        SleepTimerChooserDialog(
            onSelectMinutes = { minutes ->
                vm.sleepSounds.setSleepTimer(minutes)
                showTimerChooser = false
            },
            onDismiss = { showTimerChooser = false },
        )
    }
}

@Composable
private fun SleepSoundTile(
    sound: SleepSound,
    isSelected: Boolean,
    isPlaying: Boolean,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(18.dp)
    val fg = if (isSelected) accent else MaterialTheme.colorScheme.onSurface
    val stateLabel = when {
        isPlaying -> "playing, tap to pause"
        isSelected -> "paused, tap to resume"
        else -> "tap to play"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (isSelected) {
                    Modifier.neuInset(shape = shape, depth = 4.dp, accentBorder = accent)
                } else {
                    Modifier.neuRaised(shape = shape, elevation = 3.dp)
                },
            )
            .semantics(mergeDescendants = true) {
                selected = isSelected
                contentDescription = "${sound.title}, $stateLabel"
            }
            .selectable(selected = isSelected, role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(contentAlignment = Alignment.TopEnd, modifier = Modifier.fillMaxWidth()) {
            Icon(
                imageVector = iconForSound(sound.id),
                contentDescription = null,
                tint = fg,
                modifier = Modifier
                    .size(30.dp)
                    .align(Alignment.Center),
            )
            if (isSelected) {
                Icon(
                    imageVector = if (isPlaying) Icons.Filled.GraphicEq else Icons.Filled.Pause,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Text(
            text = sound.title,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            color = fg,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SleepTimerChooserDialog(
    onSelectMinutes: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sleep timer") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Audio fades out over the final 10 seconds before stopping.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(4.dp))
                SLEEP_TIMER_STEPS.forEach { minutes ->
                    OutlinedButton(
                        onClick = { onSelectMinutes(minutes) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text("$minutes min")
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
    )
}

private fun iconForSound(id: String): ImageVector = when (id) {
    "rain" -> Icons.Filled.WaterDrop
    "rain-roof" -> Icons.Filled.Roofing
    "thunderstorm" -> Icons.Filled.Thunderstorm
    "ocean" -> Icons.Filled.Waves
    "campfire" -> Icons.Filled.LocalFireDepartment
    "night" -> Icons.Filled.NightsStay
    "fan" -> Icons.Filled.Air
    "white-noise", "pink-noise", "brown-noise" -> Icons.Filled.GraphicEq
    else -> Icons.Filled.Grain
}
