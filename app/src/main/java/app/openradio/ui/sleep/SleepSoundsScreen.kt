package app.openradio.ui.sleep

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.BlurOn
import androidx.compose.material.icons.filled.Forest
import androidx.compose.material.icons.filled.Grain
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Roofing
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Thunderstorm
import androidx.compose.material.icons.filled.Water
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.openradio.R
import app.openradio.domain.SleepSound
import app.openradio.domain.SleepSoundCatalog
import app.openradio.ui.AppViewModel
import app.openradio.ui.localizedSleepSoundTitle
import app.openradio.ui.components.AnimatedEqualizerBars
import app.openradio.ui.components.NipperSubTopBar
import app.openradio.ui.components.NipperTopBar
import app.openradio.ui.nowplaying.UnifiedSleepTimerSheetContent
import app.openradio.ui.theme.LocalNeumorphicStyle
import app.openradio.ui.theme.glassSurface
import app.openradio.ui.theme.tabular
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SleepSoundsScreen(
    vm: AppViewModel,
    onBack: (() -> Unit)?,
    onOpenSettings: () -> Unit = {},
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val catalogResult = remember(context) { SleepSoundCatalog.load(context.applicationContext) }
    val state by vm.sleepSounds.state.collectAsState()
    var showTimerSheet by remember { mutableStateOf(false) }

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.sleepEndsAtMs) {
        while (state.sleepEndsAtMs > 0L) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val remainingSec = ((state.sleepEndsAtMs - now).coerceAtLeast(0L) / 1000L).toInt()
    val timerPillLabel = if (state.sleepEndsAtMs > 0L) {
        "%d:%02d".format(remainingSec / 60, remainingSec % 60)
    } else {
        stringResource(R.string.sleep_timer_pill_idle)
    }

    val sounds = catalogResult.getOrNull()
    val activeSound = remember(sounds, state.soundId) {
        sounds?.firstOrNull { it.id == state.soundId }
    }

    Column(Modifier.fillMaxSize()) {
        val headerActions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {
            val accent = MaterialTheme.colorScheme.primary
            val timerActive = state.sleepEndsAtMs > 0L
            val timerPillDesc = if (timerActive) {
                stringResource(R.string.sleep_timer_pill_active_desc, timerPillLabel)
            } else {
                stringResource(R.string.now_playing_set_sleep_timer_desc)
            }
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(
                        if (timerActive) accent.copy(alpha = 0.16f)
                        else MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f),
                    )
                    .border(
                        1.dp,
                        if (timerActive) accent.copy(alpha = 0.45f)
                        else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        RoundedCornerShape(50),
                    )
                    .semantics(mergeDescendants = true) {
                        contentDescription = timerPillDesc
                    }
                    .clickable(role = Role.Button) { showTimerSheet = true }
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    if (timerActive) Icons.Filled.Bedtime else Icons.Outlined.Bedtime,
                    contentDescription = null,
                    tint = if (timerActive) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = timerPillLabel,
                    style = MaterialTheme.typography.labelMedium.tabular(),
                    fontWeight = if (timerActive) FontWeight.Bold else FontWeight.Medium,
                    color = if (timerActive) accent else MaterialTheme.colorScheme.onSurface,
                )
            }
            if (onBack == null) {
                IconButton(onClick = onOpenSettings) {
                    Icon(
                        Icons.Filled.Settings,
                        contentDescription = stringResource(R.string.action_settings),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (onBack != null) {
            NipperSubTopBar(title = stringResource(R.string.nav_sleep), onBack = onBack, actions = headerActions)
        } else {
            NipperTopBar(title = stringResource(R.string.nav_sleep), actions = headerActions)
        }

        if (sounds == null) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.sleep_sounds_load_error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 148.dp),
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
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
            }
        }

        // Docked floating active soundscape bar (matches our approved Sleep mockup)
        if (activeSound != null) {
            val accent = MaterialTheme.colorScheme.primary
            val (tileColor, _) = sleepMoodColors(activeSound.id, LocalNeumorphicStyle.current.isDark)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .glassSurface(shape = RoundedCornerShape(18.dp), tint = tileColor)
                    .padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = iconForSound(activeSound.id),
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        localizedSleepSoundTitle(resources, activeSound),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val sub = when {
                        state.sleepEndsAtMs > 0L -> stringResource(
                            R.string.sleep_sounds_fading_in,
                            "%d:%02d".format(remainingSec / 60, remainingSec % 60),
                        )
                        state.isPlaying -> stringResource(R.string.sleep_sounds_playing_softly)
                        else -> stringResource(R.string.playback_status_paused)
                    }
                    Text(
                        sub,
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                IconButton(onClick = { vm.toggleSleepSound() }, modifier = Modifier.size(40.dp)) {
                    Icon(
                        if (state.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = stringResource(
                            if (state.isPlaying) R.string.sleep_sounds_pause_desc else R.string.sleep_sounds_resume_desc,
                        ),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
                IconButton(onClick = { vm.sleepSounds.stop() }, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Filled.Stop,
                        contentDescription = stringResource(R.string.sleep_sounds_stop_desc),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (showTimerSheet) {
        ModalBottomSheet(onDismissRequest = { showTimerSheet = false }) {
            UnifiedSleepTimerSheetContent(
                endsAtMs = state.sleepEndsAtMs,
                atEndOfTrack = false,
                canStopAfterTrack = false,
                onStartMinutes = { minutes ->
                    vm.sleepSounds.setSleepTimer(minutes)
                    showTimerSheet = false
                },
                onExtend15 = {
                    vm.sleepSounds.addSleepMinutes(15)
                    showTimerSheet = false
                },
                onTurnOff = {
                    vm.sleepSounds.setSleepTimer(null)
                    showTimerSheet = false
                },
                modifier = Modifier.verticalScroll(rememberScrollState()),
            )
        }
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
    val neu = LocalNeumorphicStyle.current
    val isDark = neu.isDark
    val resources = LocalResources.current
    val displayTitle = localizedSleepSoundTitle(resources, sound)
    val (c1, c2) = sleepMoodColors(sound.id, isDark)
    val iconTint = sleepIconTint(sound.id, isDark)
    val shape = RoundedCornerShape(20.dp)
    val tileDesc = stringResource(
        when {
            isPlaying -> R.string.sleep_sound_tile_playing_desc
            isSelected -> R.string.sleep_sound_tile_paused_desc
            else -> R.string.sleep_sound_tile_idle_desc
        },
        displayTitle,
    )
    val borderBrush = when {
        isSelected -> Brush.verticalGradient(listOf(accent.copy(alpha = 0.90f), accent.copy(alpha = 0.55f)))
        neu.isFlatHighContrast -> Brush.verticalGradient(listOf(neu.bevelLight, neu.bevelLight))
        isDark -> Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.14f), Color.White.copy(alpha = 0.03f)))
        else -> Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.85f), Color.Black.copy(alpha = 0.08f)))
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1.06f)
            .then(
                if (isSelected && !neu.isFlatHighContrast) {
                    Modifier.shadow(
                        elevation = 14.dp,
                        shape = shape,
                        ambientColor = accent,
                        spotColor = accent,
                    )
                } else {
                    Modifier
                },
            )
            .clip(shape)
            .background(Brush.verticalGradient(listOf(c1, c2)))
            .border(
                width = if (isSelected) (if (neu.isFlatHighContrast) 2.dp else 1.5.dp) else 1.dp,
                brush = borderBrush,
                shape = shape,
            )
            .semantics(mergeDescendants = true) {
                selected = isSelected
                contentDescription = tileDesc
            }
            .selectable(selected = isSelected, role = Role.Button, onClick = onClick)
            .padding(14.dp),
    ) {
        if (isSelected) {
            Row(
                modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (isPlaying) {
                    AnimatedEqualizerBars(color = accent, modifier = Modifier.size(14.dp))
                } else {
                    Icon(
                        Icons.Filled.Pause,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(14.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color.Black.copy(alpha = if (isDark) 0.35f else 0.12f))
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        stringResource(
                            if (isPlaying) R.string.sleep_sounds_badge_active else R.string.sleep_sounds_badge_paused,
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp, letterSpacing = 0.6.sp),
                        fontWeight = FontWeight.Bold,
                        color = if (isDark) Color(0xFFF4F6FA) else Color(0xFF121722),
                    )
                }
            }
        }

        Column(
            modifier = Modifier.align(Alignment.Center),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = iconForSound(sound.id),
                contentDescription = null,
                tint = if (isSelected) iconTint else iconTint.copy(alpha = 0.88f),
                modifier = Modifier.size(34.dp),
            )
            Text(
                text = displayTitle,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                color = if (isDark) Color(0xFFF4F6FA) else Color(0xFF121722),
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

internal fun sleepMoodColors(id: String, dark: Boolean): Pair<Color, Color> =
    if (dark) {
        when (id) {
            "rain" -> Color(0xFF28365A) to Color(0xFF182038)
            "rain-roof" -> Color(0xFF26334A) to Color(0xFF161D2B)
            "thunderstorm" -> Color(0xFF26264E) to Color(0xFF16162E)
            "ocean" -> Color(0xFF183A44) to Color(0xFF10222A)
            "river" -> Color(0xFF1B3A4B) to Color(0xFF10222E)
            "forest" -> Color(0xFF1D3B2C) to Color(0xFF11221A)
            "campfire" -> Color(0xFF472A1E) to Color(0xFF241612)
            "night" -> Color(0xFF2E224A) to Color(0xFF18142B)
            "fan" -> Color(0xFF23303B) to Color(0xFF151C24)
            "white-noise" -> Color(0xFF2C313D) to Color(0xFF1A1D26)
            "pink-noise" -> Color(0xFF432838) to Color(0xFF231620)
            "brown-noise" -> Color(0xFF3E2D20) to Color(0xFF211813)
            else -> Color(0xFF232836) to Color(0xFF161922)
        }
    } else {
        when (id) {
            "rain" -> Color(0xFFD6E2F8) to Color(0xFFEAF0FC)
            "rain-roof" -> Color(0xFFD8E3EE) to Color(0xFFEDF2F8)
            "thunderstorm" -> Color(0xFFDADAF6) to Color(0xFFECECFB)
            "ocean" -> Color(0xFFCDE9EE) to Color(0xFFE7F5F8)
            "river" -> Color(0xFFCDE5F2) to Color(0xFFE8F4FA)
            "forest" -> Color(0xFFD2EAD9) to Color(0xFFEAF5EE)
            "campfire" -> Color(0xFFF6DEC9) to Color(0xFFFAF0E6)
            "night" -> Color(0xFFE2D8F6) to Color(0xFFF2EDFB)
            "fan" -> Color(0xFFD8E6EE) to Color(0xFFECF3F8)
            "white-noise" -> Color(0xFFE2E7F0) to Color(0xFFF2F4F8)
            "pink-noise" -> Color(0xFFF6DCE8) to Color(0xFFFCF0F5)
            "brown-noise" -> Color(0xFFEDE0D3) to Color(0xFFF7F1EA)
            else -> Color(0xFFE4EAF3) to Color(0xFFF2F5FA)
        }
    }

internal fun sleepIconTint(id: String, dark: Boolean): Color =
    if (dark) {
        when (id) {
            "rain", "rain-roof" -> Color(0xFF8FB8FF)
            "thunderstorm" -> Color(0xFFA496FF)
            "ocean" -> Color(0xFF6CD6DF)
            "river" -> Color(0xFF7CC8F2)
            "forest" -> Color(0xFF7AD9A3)
            "campfire" -> Color(0xFFFFA566)
            "night" -> Color(0xFFC19EFF)
            "fan" -> Color(0xFF9AC5DC)
            "white-noise" -> Color(0xFFD8DFEE)
            "pink-noise" -> Color(0xFFFF9DC2)
            "brown-noise" -> Color(0xFFD4A77D)
            else -> Color(0xFFB8C2D8)
        }
    } else {
        when (id) {
            "rain", "rain-roof" -> Color(0xFF24529E)
            "thunderstorm" -> Color(0xFF4E3CA8)
            "ocean" -> Color(0xFF0E6C7A)
            "river" -> Color(0xFF18628A)
            "forest" -> Color(0xFF1F6E43)
            "campfire" -> Color(0xFFA84C14)
            "night" -> Color(0xFF5A34A8)
            "fan" -> Color(0xFF2B6480)
            "white-noise" -> Color(0xFF434C5E)
            "pink-noise" -> Color(0xFF9E2B61)
            "brown-noise" -> Color(0xFF7A4B24)
            else -> Color(0xFF434C5E)
        }
    }

internal fun iconForSound(id: String): ImageVector = when (id) {
    "rain" -> Icons.Filled.WaterDrop
    "rain-roof" -> Icons.Filled.Roofing
    "thunderstorm" -> Icons.Filled.Thunderstorm
    "ocean" -> Icons.Filled.Waves
    "river" -> Icons.Filled.Water
    "forest" -> Icons.Filled.Forest
    "campfire" -> Icons.Filled.LocalFireDepartment
    "night" -> Icons.Filled.NightsStay
    "fan" -> Icons.Filled.Air
    "white-noise" -> Icons.Filled.BlurOn
    "pink-noise" -> Icons.Filled.Grain
    "brown-noise" -> Icons.Filled.GraphicEq
    else -> Icons.Filled.Grain
}
