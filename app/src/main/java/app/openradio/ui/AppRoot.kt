package app.openradio.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Podcasts
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import app.openradio.R
import app.openradio.domain.PlaybackStatus
import app.openradio.playback.CastPlatform
import app.openradio.ui.components.TrackCover
import app.openradio.ui.explore.ExploreScreen
import app.openradio.ui.favorites.FavoritesScreen
import app.openradio.ui.nowplaying.NowPlayingScreen
import app.openradio.ui.nowplaying.SleepTimerScreen
import app.openradio.ui.podcasts.PodcastArtwork
import app.openradio.ui.podcasts.PodcastsScreen
import app.openradio.ui.settings.AboutScreen
import app.openradio.ui.settings.SettingsScreen
import app.openradio.ui.sleep.SleepCreditsScreen
import app.openradio.ui.sleep.SleepSoundsScreen
import app.openradio.ui.theme.glassSurface
import app.openradio.ui.theme.rememberArtworkAmbientColor
import app.openradio.ui.theme.tabular
import kotlinx.coroutines.delay

private object Routes {
    const val HOME = "home"
    const val NOW_PLAYING = "now_playing"
    const val SETTINGS = "settings"
    const val ABOUT = "about"
    const val SLEEP_TIMER = "sleep_timer"
    const val SLEEP_SOUNDS = "sleep_sounds"
    const val SLEEP_CREDITS = "sleep_credits"
}

@Composable
fun AppRoot(vm: AppViewModel) {
    val nav = rememberNavController()
    var homeTab by rememberSaveable { mutableIntStateOf(vm.favoritesPrefs.value.startTab.tabIndex) }
    val snackbar = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val message by vm.message.collectAsState()
    LaunchedEffect(message) {
        val m = message ?: return@LaunchedEffect
        try {
            snackbar.showSnackbar(m.resolve(resources))
        } finally {
            vm.messageShown()
        }
    }
    val backStackEntry by nav.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route

    val pendingLastStation by vm.pendingOpenLastStation.collectAsState()
    LaunchedEffect(pendingLastStation) {
        if (pendingLastStation) {
            vm.consumeOpenLastStationShortcut {
                nav.navigate(Routes.NOW_PLAYING) {
                    launchSingleTop = true
                }
            }
        }
    }
    val openSleepTimer by vm.pendingOpenSleepTimer.collectAsState()
    LaunchedEffect(openSleepTimer) {
        if (openSleepTimer) {
            nav.navigate(Routes.SLEEP_TIMER) { launchSingleTop = true }
            vm.sleepTimerOpened()
        }
    }
    val openSleepSounds by vm.pendingOpenSleepSounds.collectAsState()
    LaunchedEffect(openSleepSounds) {
        if (openSleepSounds) {
            homeTab = 3
            nav.popBackStack(Routes.HOME, inclusive = false)
            vm.sleepSoundsOpened()
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().systemBarsPadding()) {
            NavHost(
                navController = nav,
                startDestination = Routes.HOME,
                modifier = Modifier.fillMaxSize(),
                enterTransition = { fadeIn(tween(180)) },
                exitTransition = { fadeOut(tween(150)) },
            ) {
                composable(Routes.HOME) {
                    HomeScreen(
                        vm = vm,
                        tab = homeTab,
                        snackbar = snackbar,
                        onSelectTab = { homeTab = it },
                        onOpenNowPlaying = { nav.navigate(Routes.NOW_PLAYING) { launchSingleTop = true } },
                        onOpenSettings = { nav.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                        onOpenSleepSounds = { homeTab = 3 },
                    )
                }
                composable(
                    Routes.NOW_PLAYING,
                    enterTransition = { slideInVertically(tween(260)) { it } },
                    exitTransition = { fadeOut(tween(150)) },
                    popExitTransition = { slideOutVertically(tween(220)) { it } },
                ) {
                    NowPlayingScreen(
                        vm = vm,
                        onClose = { nav.popBackStack() },
                        onOpenSleepSounds = {
                            homeTab = 3
                            nav.popBackStack(Routes.HOME, inclusive = false)
                        },
                    )
                }
                composable(Routes.SETTINGS) {
                    SettingsScreen(
                        vm = vm,
                        onBack = { nav.popBackStack() },
                        onOpenAbout = { nav.navigate(Routes.ABOUT) { launchSingleTop = true } },
                    )
                }
                composable(Routes.ABOUT) {
                    AboutScreen(
                        onBack = { nav.popBackStack() },
                        onOpenSleepCredits = { nav.navigate(Routes.SLEEP_CREDITS) { launchSingleTop = true } },
                    )
                }
                composable(Routes.SLEEP_TIMER) {
                    SleepTimerScreen(
                        vm = vm,
                        onBack = { nav.popBackStack() },
                        onOpenSleepSounds = {
                            homeTab = 3
                            nav.popBackStack(Routes.HOME, inclusive = false)
                        },
                    )
                }
                composable(Routes.SLEEP_SOUNDS) {
                    SleepSoundsScreen(
                        vm = vm,
                        onBack = { nav.popBackStack() },
                        onOpenSettings = { nav.navigate(Routes.SETTINGS) { launchSingleTop = true } },
                    )
                }
                composable(Routes.SLEEP_CREDITS) {
                    SleepCreditsScreen(onBack = { nav.popBackStack() })
                }
            }
            if (currentRoute != null && currentRoute != Routes.HOME) {
                SnackbarHost(
                    hostState = snackbar,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
    }
}

@Composable
private fun HomeScreen(
    vm: AppViewModel,
    tab: Int,
    snackbar: SnackbarHostState,
    onSelectTab: (Int) -> Unit,
    onOpenNowPlaying: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenSleepSounds: () -> Unit,
) {
    val ui by vm.playback.state.collectAsState()

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val twoPane = maxWidth >= 600.dp
        val openPlayer = if (twoPane) ({}) else onOpenNowPlaying
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    if (!twoPane && ui.hasActiveMedia && tab != 3) {
                        MiniPlayer(vm, onOpenNowPlaying)
                        Spacer(Modifier.height(8.dp))
                    }
                    FloatingDockBar(
                        selectedTab = tab,
                        onSelectTab = onSelectTab,
                    )
                }
            },
        ) { padding ->
            Row(Modifier.fillMaxSize().padding(padding)) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    when (tab) {
                        0 -> ExploreScreen(
                            vm = vm,
                            currentStationId = ui.station?.id,
                            isPlaying = ui.isPlaying,
                            onOpenSettings = onOpenSettings,
                            onOpenNowPlaying = openPlayer,
                            onOpenSleepSounds = onOpenSleepSounds,
                        )
                        1 -> FavoritesScreen(
                            vm = vm,
                            currentStationId = ui.station?.id,
                            isPlaying = ui.isPlaying,
                            onOpenSettings = onOpenSettings,
                            onOpenNowPlaying = openPlayer,
                        )
                        2 -> PodcastsScreen(
                            vm = vm,
                            onOpenSettings = onOpenSettings,
                            onOpenNowPlaying = openPlayer,
                        )
                        else -> SleepSoundsScreen(
                            vm = vm,
                            onBack = null,
                            onOpenSettings = onOpenSettings,
                        )
                    }
                }
                if (twoPane) {
                    VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    Box(Modifier.weight(0.9f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        if (!ui.hasActiveMedia) {
                            Text(
                                stringResource(R.string.home_two_pane_empty),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            NowPlayingScreen(vm, onClose = null, onOpenSleepSounds = onOpenSleepSounds)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingDockBar(
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(shape = RoundedCornerShape(28.dp))
            .padding(horizontal = 8.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DockTabItem(
            selected = selectedTab == 0,
            label = stringResource(R.string.nav_explore),
            icon = if (selectedTab == 0) Icons.Filled.Explore else Icons.Outlined.Explore,
            onClick = { onSelectTab(0) },
            modifier = Modifier.weight(1f),
        )
        DockTabItem(
            selected = selectedTab == 1,
            label = stringResource(R.string.nav_favorites),
            icon = if (selectedTab == 1) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
            onClick = { onSelectTab(1) },
            modifier = Modifier.weight(1f),
        )
        DockTabItem(
            selected = selectedTab == 2,
            label = stringResource(R.string.nav_podcasts),
            icon = if (selectedTab == 2) Icons.Filled.Podcasts else Icons.Outlined.Podcasts,
            onClick = { onSelectTab(2) },
            modifier = Modifier.weight(1f),
        )
        DockTabItem(
            selected = selectedTab == 3,
            label = stringResource(R.string.nav_sleep),
            icon = if (selectedTab == 3) Icons.Filled.Bedtime else Icons.Outlined.Bedtime,
            onClick = { onSelectTab(3) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun DockTabItem(
    selected: Boolean,
    label: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    val pillShape = RoundedCornerShape(22.dp)
    val fg by animateColorAsState(
        targetValue = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(180),
        label = "dock-fg",
    )
    val bg by animateColorAsState(
        targetValue = if (selected) accent.copy(alpha = 0.14f) else Color.Transparent,
        animationSpec = tween(180),
        label = "dock-bg",
    )
    Column(
        modifier = modifier
            .clip(pillShape)
            .background(bg)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick)
            .padding(vertical = 7.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(21.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MiniPlayer(vm: AppViewModel, onClick: () -> Unit) {
    val ui by vm.playback.state.collectAsState()
    val station = ui.station
    val podcast = ui.podcastEpisode
    if (station == null && podcast == null) return

    val haptics = LocalHapticFeedback.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(ui.sleepEndsAtMs) {
        while (ui.sleepEndsAtMs > 0) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val sleepText = if (ui.sleepAtEndOfTrack) {
        stringResource(R.string.mini_player_sleep_track)
    } else if (ui.sleepEndsAtMs > 0) {
        val total = ((ui.sleepEndsAtMs - now).coerceAtLeast(0) / 1000).toInt()
        "%d:%02d".format(total / 60, total % 60)
    } else {
        null
    }
    val statusText = if (ui.wifiOnlyBlocked) {
        stringResource(R.string.playback_status_wifi_only)
    } else when (ui.status) {
        PlaybackStatus.Live -> stringResource(
            if (podcast != null) R.string.playback_status_playing else R.string.playback_status_live,
        )
        PlaybackStatus.Buffering -> stringResource(R.string.playback_status_buffering)
        PlaybackStatus.Reconnecting -> stringResource(R.string.playback_status_reconnecting)
        PlaybackStatus.Paused -> stringResource(R.string.playback_status_paused)
        PlaybackStatus.Unavailable -> stringResource(R.string.playback_status_unavailable)
        PlaybackStatus.None -> ""
    }

    val accent = MaterialTheme.colorScheme.primary
    val artworkUrl = podcast?.artworkUrl ?: ui.trackArtworkUrl?.takeIf { ui.trackTitle != null } ?: station?.effectiveLogoUrl
    val artworkBytes = if (podcast == null && ui.trackTitle != null) ui.trackArtwork?.bytes else null
    val rawAmbient = rememberArtworkAmbientColor(artworkUrl, artworkBytes, fallback = accent)
    val ambientTint by animateColorAsState(rawAmbient, tween(450), label = "mini-ambient")

    val isPlaying = ui.status == PlaybackStatus.Live ||
        ui.status == PlaybackStatus.Buffering ||
        ui.status == PlaybackStatus.Reconnecting

    val shape = RoundedCornerShape(20.dp)
    val latestOnClick by rememberUpdatedState(onClick)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .glassSurface(shape = shape, tint = ambientTint)
            .clickable(
                onClickLabel = stringResource(R.string.mini_player_open_now_playing),
                onClick = onClick,
            )
            .pointerInput(Unit) {
                var dragY = 0f
                detectVerticalDragGestures(
                    onDragStart = { dragY = 0f },
                    onVerticalDrag = { _, dragAmount -> dragY += dragAmount },
                    onDragEnd = {
                        if (dragY < -36.dp.toPx()) latestOnClick()
                    },
                )
            },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 6.dp, top = 8.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (podcast != null) {
                PodcastArtwork(podcast.artworkUrl, 44.dp)
            } else if (station != null) {
                TrackCover(
                    station = station,
                    artworkUrl = ui.trackArtworkUrl.takeIf { ui.trackTitle != null },
                    modifier = Modifier.size(44.dp),
                    artworkBytes = ui.trackArtwork?.bytes.takeIf { ui.trackTitle != null },
                    cornerRadius = 10.dp,
                )
            }
            Spacer(Modifier.width(12.dp))
            val resources = LocalResources.current
            Column(Modifier.weight(1f)) {
                val primaryTitle = podcast?.let { localizedEpisodeTitle(resources, it.title) } ?: station?.let { localizedStationName(resources, it) }.orEmpty()
                Text(
                    primaryTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = if (podcast != null) {
                    listOfNotNull(podcast.showTitle, statusText.takeIf { it.isNotEmpty() }).joinToString(" · ")
                } else if (ui.trackTitle != null && ui.status == PlaybackStatus.Live) {
                    ui.trackTitle.orEmpty()
                } else {
                    listOfNotNull(
                        station?.state ?: localizedStationCountry(resources, station?.country),
                        statusText.takeIf { it.isNotEmpty() },
                    ).joinToString(" · ")
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        sub,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (sleepText != null) {
                        Spacer(Modifier.width(6.dp))
                        Icon(
                            Icons.Outlined.Bedtime,
                            contentDescription = null,
                            tint = accent,
                            modifier = Modifier.size(12.dp),
                        )
                        Spacer(Modifier.width(2.dp))
                        Text(
                            sleepText,
                            style = MaterialTheme.typography.labelSmall.tabular(),
                            color = accent,
                            maxLines = 1,
                        )
                    }
                }
            }
            CastPlatform.CastRouteButton(
                modifier = Modifier.size(38.dp),
                tint = MaterialTheme.colorScheme.onSurface,
            )
            IconButton(
                onClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    vm.playback.togglePlayPause()
                },
                modifier = Modifier.size(40.dp),
            ) {
                Icon(
                    if (isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = stringResource(
                        if (isPlaying) R.string.action_pause else R.string.action_play,
                    ),
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(26.dp),
                )
            }
        }
        // Thin 2dp live/status hairline along the bottom edge of the mini player.
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .height(2.dp)
                .background(
                    if (isPlaying) {
                        Brush.horizontalGradient(listOf(accent, ambientTint.copy(alpha = 0.7f), accent.copy(alpha = 0.25f)))
                    } else {
                        Brush.horizontalGradient(
                            listOf(
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.15f),
                            ),
                        )
                    },
                ),
        )
    }
}
