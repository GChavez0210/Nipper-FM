package app.openradio.ui.nowplaying

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import androidx.compose.animation.Crossfade
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Forward30
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Replay
import androidx.compose.material.icons.filled.Replay30
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.openradio.domain.CastErrorDetail
import app.openradio.domain.DataUsageMath
import app.openradio.domain.OnAirEntry
import app.openradio.domain.PlaybackErrorDetail
import app.openradio.domain.PlaybackErrorKind
import app.openradio.domain.PlaybackStatus
import app.openradio.domain.PodcastEpisodePlayback
import app.openradio.domain.PodcastShow
import app.openradio.domain.SleepTimer
import app.openradio.domain.StreamFeed
import app.openradio.domain.VolumeTrim
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import kotlin.math.roundToInt
import app.openradio.playback.LivePosition
import app.openradio.playback.PlayerUiState
import app.openradio.playback.PodcastPosition
import app.openradio.playback.SignalInfo
import app.openradio.playback.CastPlatform
import app.openradio.playback.SongRecognizer
import app.openradio.playback.SongRecognizerApp
import app.openradio.ui.AppViewModel
import app.openradio.ui.components.FavoriteButton
import app.openradio.ui.components.LiveAudioVisualizerPanel
import app.openradio.ui.components.NeuDropdownSelector
import app.openradio.ui.components.NeuMenuOption
import androidx.compose.runtime.saveable.rememberSaveable
import app.openradio.ui.components.PlayPauseButton
import app.openradio.ui.components.StationLogoDialog
import app.openradio.ui.components.TrackCover
import app.openradio.ui.components.StatusChip
import app.openradio.ui.podcasts.PodcastArtworkBox
import app.openradio.ui.settings.SupporterBadge
import app.openradio.ui.theme.neuInset
import app.openradio.ui.theme.neuRaised
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val SLEEP_STEPS = app.openradio.domain.SLEEP_TIMER_STEPS
private val PODCAST_SPEEDS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

private enum class NowPlayingMenu { Signal, OnAir, Source, Trim, Equalizer, Logo, Shortcut }

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun NowPlayingScreen(
    vm: AppViewModel,
    onClose: (() -> Unit)?,
    onOpenSleepSounds: (() -> Unit)? = null,
) {
    val ui by vm.playback.state.collectAsState()
    val favoriteIds by vm.favoriteIds.collectAsState()
    val onAirHistory by vm.onAirHistory.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val station = ui.station
    val podcast = ui.podcastEpisode
    var showSleep by rememberSaveable { mutableStateOf(false) }
    var showSignal by remember { mutableStateOf(false) }
    var showOnAir by remember { mutableStateOf(false) }
    var showFeeds by remember { mutableStateOf(false) }
    var showTrim by remember { mutableStateOf(false) }
    var showLogo by remember(station?.id) { mutableStateOf(false) }
    var showEq by remember(station?.id) { mutableStateOf(false) }
    var showRecognizers by remember { mutableStateOf(false) }
    var recognizers by remember(context) { mutableStateOf(SongRecognizer.installed(context)) }
    var isAudibleOutput by remember(context, ui.isCastingRemote) {
        mutableStateOf(SongRecognizer.isAudibleOutputRoute(context, ui.isCastingRemote))
    }
    val canIdentifySong = recognizers.isNotEmpty() && isAudibleOutput
    val alternateFeeds by vm.alternateFeeds.collectAsState()

    val castingRemoteState by rememberUpdatedState(ui.isCastingRemote)
    DisposableEffect(lifecycleOwner, context) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val audioCallback = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
                isAudibleOutput = SongRecognizer.isAudibleOutputRoute(context, castingRemoteState)
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                isAudibleOutput = SongRecognizer.isAudibleOutputRoute(context, castingRemoteState)
            }
        }
        am?.registerAudioDeviceCallback(audioCallback, Handler(Looper.getMainLooper()))
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                recognizers = SongRecognizer.installed(context)
                isAudibleOutput = SongRecognizer.isAudibleOutputRoute(context, castingRemoteState)
                vm.playback.finishSongIdentification()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            am?.unregisterAudioDeviceCallback(audioCallback)
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    LaunchedEffect(canIdentifySong) {
        if (!canIdentifySong) showRecognizers = false
    }

    val recognizerScope = rememberCoroutineScope()
    var launchingRecognizer by remember { mutableStateOf(false) }
    fun launchRecognizer(app: SongRecognizerApp) {
        if (launchingRecognizer) return
        launchingRecognizer = true
        recognizerScope.launch {
            var launched = false
            try {
                val target = vm.playback.state.value
                val prepared = !target.isPlaying || target.isCastingRemote ||
                    vm.playback.prepareForSongIdentification()
                val current = vm.playback.state.value
                if (prepared && current.station?.id == target.station?.id &&
                    lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                    SongRecognizer.isAudibleOutputRoute(context, current.isCastingRemote)
                ) {
                    launched = SongRecognizer.launch(context, app)
                }
                if (!launched) vm.showMessage("Could not open ${app.label}")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                vm.showMessage("Could not open ${app.label}")
            } finally {
                if (!launched) vm.playback.finishSongIdentification()
                launchingRecognizer = false
            }
        }
    }

    if (podcast != null) {
        PodcastNowPlayingContent(
            vm = vm,
            episode = podcast,
            ui = ui,
            onClose = onClose,
            onOpenSleep = { showSleep = true },
        )
        if (showSleep) {
            ModalBottomSheet(onDismissRequest = { showSleep = false }) {
                SleepTimerSetup(
                    vm,
                    onDone = { showSleep = false },
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    onOpenSleepSounds = onOpenSleepSounds?.let { open -> { showSleep = false; open() } },
                )
            }
        }
        return
    }

    if (station == null) {
        // Nothing selected (e.g. the session ended): go back rather than show an empty screen.
        LaunchedEffect(Unit) { onClose?.invoke() }
        return
    }

    val accent = MaterialTheme.colorScheme.primary
    var livePos by remember(station.id) { mutableStateOf<LivePosition?>(null) }
    LaunchedEffect(ui.canTimeShiftLive, ui.timeShift, ui.seekableLive, station.id) {
        if (!ui.canTimeShiftLive) {
            livePos = null
            return@LaunchedEffect
        }
        while (true) {
            livePos = vm.playback.livePosition()
            delay(500)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (onClose != null) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(44.dp)
                        .neuRaised(shape = RoundedCornerShape(14.dp), elevation = 1.dp),
                ) {
                    Icon(Icons.Filled.KeyboardArrowDown, "Close Now Playing")
                }
            } else {
                Spacer(Modifier.size(44.dp))
            }
            CastPlatform.CastRouteButton(
                modifier = Modifier
                    .size(44.dp)
                    .neuRaised(shape = RoundedCornerShape(14.dp), elevation = 1.dp),
            )
        }

        if (ui.isCastingRemote) {
            Spacer(Modifier.height(10.dp))
            CastRemoteBanner(
                deviceName = ui.castDeviceName,
                onDisconnect = vm.playback::disconnectCast,
            )
        }
        val castErr = ui.castError
        if (castErr != null) {
            Spacer(Modifier.height(10.dp))
            CastErrorCard(
                error = castErr,
                onPlayOnPhone = vm.playback::playOnPhone,
                onTryAlternateFeed = {
                    vm.loadAlternateFeeds(station)
                    showFeeds = true
                },
                onDismiss = vm.playback::clearCastError,
            )
        }

        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SupporterBadge.NowPlayingBadge()
            TrackCover(
                station = station,
                artworkUrl = ui.trackArtworkUrl.takeIf { ui.trackTitle != null },
                artworkBytes = ui.trackArtwork?.bytes.takeIf { ui.trackTitle != null },
                modifier = Modifier.widthIn(max = 300.dp).fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))
            val track = ui.trackTitle
            Text(
                if (track == null) station.name else ui.trackSong ?: track,
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
            )
            if (track != null) {
                ui.trackArtist?.let { artist ->
                    Spacer(Modifier.height(4.dp))
                    Text(
                        artist,
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center,
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    station.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            } else if (station.location.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    station.location,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            Spacer(Modifier.height(14.dp))
            StatusChip(
                ui.status,
                ui.recoveryAttempt,
                ui.recoveryMax,
                behindLive = livePos?.atLiveEdge == false,
            )
            if (track != null || canIdentifySong) {
                Spacer(Modifier.height(10.dp))
                val currentBookmark = track?.let { t ->
                    onAirHistory.firstOrNull {
                        it.stationId == station.id && it.trackTitle.equals(t, ignoreCase = true) && it.isBookmarked
                    }
                }
                val isCurrentBookmarked = currentBookmark != null
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (track != null) {
                        Row(
                            modifier = Modifier
                                .neuRaised(shape = RoundedCornerShape(50), elevation = 3.dp)
                                .clickable {
                                    copyToClipboard(context, "$track — ${station.name}")
                                    vm.showMessage("Copied track info")
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp), tint = accent)
                            Spacer(Modifier.width(5.dp))
                            Text("Copy", style = MaterialTheme.typography.labelMedium, color = accent)
                        }
                        Row(
                            modifier = Modifier
                                .then(
                                    if (isCurrentBookmarked) {
                                        Modifier.neuInset(shape = RoundedCornerShape(50), depth = 2.5.dp, accentBorder = accent)
                                    } else {
                                        Modifier.neuRaised(shape = RoundedCornerShape(50), elevation = 3.dp)
                                    },
                                )
                                .clickable {
                                    if (currentBookmark != null) vm.toggleOnAirBookmark(currentBookmark.id)
                                    else vm.bookmarkCurrentTrack()
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            BookmarkIcon(isCurrentBookmarked, Modifier.size(14.dp))
                            Spacer(Modifier.width(5.dp))
                            Text(
                                if (isCurrentBookmarked) "Saved" else "Save track",
                                style = MaterialTheme.typography.labelMedium,
                                color = accent,
                            )
                        }
                    }
                    if (canIdentifySong) {
                        val singleRecognizer = recognizers.singleOrNull()
                        val chipLabel = when {
                            track != null -> "Identify"
                            singleRecognizer != null -> "Identify with ${singleRecognizer.label}"
                            else -> "Identify song"
                        }
                        val chipDescription = singleRecognizer?.let { "Identify song with ${it.label}" } ?: "Identify song"
                        Row(
                            modifier = Modifier
                                .semantics { contentDescription = chipDescription }
                                .neuRaised(shape = RoundedCornerShape(50), elevation = 3.dp)
                                .clickable {
                                    if (singleRecognizer != null) launchRecognizer(singleRecognizer)
                                    else showRecognizers = true
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Filled.MusicNote, contentDescription = null, modifier = Modifier.size(14.dp), tint = accent)
                            Spacer(Modifier.width(5.dp))
                            Text(chipLabel, style = MaterialTheme.typography.labelMedium, color = accent)
                        }
                    }
                }
            }
            val detail = ui.errorDetail
            if (detail != null) {
                Spacer(Modifier.height(14.dp))
                PlaybackErrorCard(
                    detail = detail,
                    onAction = {
                        when (detail.kind) {
                            PlaybackErrorKind.WifiOnlyBlocked -> vm.playback.allowMobileDataOnce()
                            PlaybackErrorKind.UnsupportedStream -> {
                                vm.loadAlternateFeeds(station)
                                showFeeds = true
                            }
                            else -> vm.playback.retryCurrent()
                        }
                    },
                    onOtherFeeds = if (detail.kind == PlaybackErrorKind.StationUnavailable) {
                        { vm.loadAlternateFeeds(station); showFeeds = true }
                    } else {
                        null
                    },
                )
            } else if (ui.status == PlaybackStatus.Unavailable && ui.errorMessage != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    ui.errorMessage!!,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
        }

        if (ui.outputCapabilities.canUseSpectrum) {
            LiveAudioVisualizerPanel(ui.audioSessionId, ui.isPlaying)
        }

        val canRewind30s = ui.canTimeShiftLive && (livePos?.positionMs ?: 0L) >= 30_000L
        val canReturnLive = ui.canTimeShiftLive && livePos != null && !livePos!!.atLiveEdge

        Spacer(Modifier.height(22.dp))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FavoriteButton(station.id in favoriteIds, station.name) { vm.toggleFavorite(station) }
            PlaybackSkipButton(
                icon = Icons.Filled.Replay30,
                label = "-30s",
                contentDescription = if (ui.isCastingRemote) {
                    "Live rewind is not available while casting"
                } else if (canRewind30s) {
                    "Rewind 30 seconds"
                } else {
                    "Rewind 30 seconds available once 30 seconds are buffered"
                },
                enabled = canRewind30s,
                highlighted = false,
                onClick = { vm.playback.seekBack(30_000L) },
            )
            PlayPauseButton(
                isPlaying = ui.status == PlaybackStatus.Live || ui.status == PlaybackStatus.Buffering || ui.status == PlaybackStatus.Reconnecting,
                size = 88.dp,
                onClick = vm.playback::togglePlayPause,
            )
            PlaybackSkipButton(
                icon = Icons.Filled.SkipNext,
                label = "Live",
                contentDescription = if (canReturnLive) "Return to live feed" else "Already at live feed",
                enabled = canReturnLive,
                highlighted = canReturnLive,
                onClick = vm.playback::jumpToLive,
            )
            SleepButton(ui.sleepEndsAtMs, ui.sleepAtEndOfTrack) { showSleep = true }
        }
        if (ui.canTimeShiftLive) {
            Spacer(Modifier.height(16.dp))
            LiveSeekControls(
                pos = livePos,
                showBuildingBuffer = ui.timeShift.active && ui.isPlaying,
                onSeek = vm.playback::seekToFraction,
            )
            Spacer(Modifier.height(16.dp))
        } else {
            Spacer(Modifier.height(22.dp))
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NeuDropdownSelector(
                label = "More",
                active = false,
                leadingIcon = Icons.Filled.MoreHoriz,
                options = listOf(
                    NeuMenuOption("Signal details", NowPlayingMenu.Signal, "Codec, bitrate, buffer, output", Icons.Filled.GraphicEq),
                    NeuMenuOption(
                        if (onAirHistory.isNotEmpty()) "Recently on air (${onAirHistory.size})" else "Recently on air",
                        NowPlayingMenu.OnAir,
                        "Track history & bookmarks",
                        Icons.Filled.History,
                    ),
                    NeuMenuOption(
                        "Station logo",
                        NowPlayingMenu.Logo,
                        if (station.customLogoUrl != null) "Custom logo set" else "Set custom image or URL",
                        Icons.Filled.Image,
                    ),
                    NeuMenuOption(
                        "Station equalizer",
                        NowPlayingMenu.Equalizer,
                        if (ui.outputCapabilities.canUseEqualizer) "Apply a preset when tuning" else "Phone audio only",
                        Icons.Filled.GraphicEq,
                    ),
                    NeuMenuOption("Add to home screen", NowPlayingMenu.Shortcut, "Create a station shortcut", Icons.Filled.Tune),
                    NeuMenuOption("Stream source", NowPlayingMenu.Source, "Alternate feeds, codec & bitrate", Icons.Filled.Tune),
                    NeuMenuOption(
                        "Volume trim",
                        NowPlayingMenu.Trim,
                        if (!ui.outputCapabilities.canUseVolumeTrim) "Phone audio only"
                        else if (ui.volumeTrimDb == 0) "Balance this station's loudness"
                        else "This station: ${VolumeTrim.label(ui.volumeTrimDb)}",
                        Icons.AutoMirrored.Filled.VolumeUp,
                    ),
                ),
                onSelect = { choice ->
                    when (choice) {
                        NowPlayingMenu.Signal -> showSignal = true
                        NowPlayingMenu.OnAir -> showOnAir = true
                        NowPlayingMenu.Logo -> showLogo = true
                        NowPlayingMenu.Source -> {
                            vm.loadAlternateFeeds(station)
                            showFeeds = true
                        }
                        NowPlayingMenu.Trim -> {
                            if (!ui.outputCapabilities.canUseVolumeTrim) {
                                vm.showMessage("Volume trim is only available on phone audio")
                            } else {
                                showTrim = true
                            }
                        }
                        NowPlayingMenu.Equalizer -> {
                            if (!ui.outputCapabilities.canUseEqualizer) {
                                vm.showMessage("Equalizer is only available on phone audio")
                            } else {
                                showEq = true
                            }
                        }
                        NowPlayingMenu.Shortcut -> {
                            if (!app.openradio.ShortcutPublisher.pinStation(context, station)) {
                                android.widget.Toast.makeText(context, "This launcher could not pin the shortcut", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                },
            )
            if (ui.sleepEndsAtMs > 0 && !ui.sleepAtEndOfTrack) {
                Row(
                    modifier = Modifier
                        .height(38.dp)
                        .neuRaised(shape = RoundedCornerShape(16.dp), elevation = 3.5.dp)
                        .clickable { vm.playback.addSleepMinutes(15) }
                        .padding(horizontal = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("+15 min", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = accent)
                }
            }
        }
        Spacer(Modifier.height(32.dp))
    }

    if (showSleep) {
        ModalBottomSheet(onDismissRequest = { showSleep = false }) {
            SleepTimerSetup(
                vm,
                onDone = { showSleep = false },
                modifier = Modifier.verticalScroll(rememberScrollState()),
                onOpenSleepSounds = onOpenSleepSounds?.let { open -> { showSleep = false; open() } },
            )
        }
    }
    if (showEq) {
        val stationEq = remember(station.id) { vm.stationEq(station.id) }
        val preset by stationEq.collectAsState(initial = null)
        val globalPrefs by vm.playbackPrefs.collectAsState()
        ModalBottomSheet(onDismissRequest = { showEq = false }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp)) {
                Text("Equalizer for ${station.name}", style = MaterialTheme.typography.titleLarge)
                app.openradio.ui.settings.EqualizerPresetPicker(
                    preset ?: globalPrefs.eqPreset,
                    onSelect = { vm.setStationEq(station.id, it) },
                )
                TextButton(onClick = { vm.setStationEq(station.id, null) }, enabled = preset != null) {
                    Text(if (preset == null) "Using global preset" else "Use global preset")
                }
            }
        }
    }
    if (showTrim) {
        ModalBottomSheet(onDismissRequest = { showTrim = false }) {
            VolumeTrimSheet(
                stationName = station.name,
                trimDb = ui.volumeTrimDb,
                onChange = vm.playback::setVolumeTrim,
            )
        }
    }
    if (showFeeds) {
        ModalBottomSheet(onDismissRequest = { showFeeds = false }) {
            StreamSourceSheet(
                feeds = alternateFeeds,
                currentUrl = station.streamUrl,
                onPick = { feed -> vm.selectStreamFeed(feed); showFeeds = false },
            )
        }
    }
    if (showSignal) {
        ModalBottomSheet(onDismissRequest = { showSignal = false }) {
            SignalSheet(vm)
        }
    }
    if (showOnAir) {
        ModalBottomSheet(onDismissRequest = { showOnAir = false }) {
            RecentlyOnAirSheet(
                entries = onAirHistory,
                onToggleBookmark = vm::toggleOnAirBookmark,
                onCopy = { entry ->
                    copyToClipboard(context, entry.copyText)
                    vm.showMessage("Copied: ${entry.copyText}")
                },
            )
        }
    }
    if (showLogo) {
        StationLogoDialog(
            station = station,
            onSaveUrl = { url -> vm.setStationCustomLogoUrl(station, url) },
            onPickImageUri = { uri -> vm.setStationCustomLogoFromUri(context, station, uri) },
            onRemoveCustomLogo = { vm.clearStationCustomLogo(station) },
            onDismiss = { showLogo = false },
        )
    }
    if (showRecognizers) {
        ModalBottomSheet(onDismissRequest = { showRecognizers = false }) {
            SongRecognizerSheet(
                recognizers = recognizers,
                isCastingRemote = ui.isCastingRemote,
                onPick = { app ->
                    showRecognizers = false
                    launchRecognizer(app)
                },
            )
        }
    }
}

@Composable
private fun SongRecognizerSheet(
    recognizers: List<SongRecognizerApp>,
    isCastingRemote: Boolean,
    onPick: (SongRecognizerApp) -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 8.dp)
            .padding(bottom = 28.dp),
    ) {
        Text("Identify song", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(6.dp))
        Text(
            if (isCastingRemote) {
                "Audio is playing on your Cast device. Hold your phone near the speaker while the app listens."
            } else {
                "Nipper FM keeps playing briefly so the chosen app can listen."
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(14.dp))
        recognizers.forEachIndexed { index, app ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onPick(app) }
                    .padding(horizontal = 12.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Filled.MusicNote,
                    contentDescription = null,
                    tint = accent,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.width(12.dp))
                Text(app.label, style = MaterialTheme.typography.titleMedium)
            }
            if (index < recognizers.lastIndex) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
private fun PodcastNowPlayingContent(
    vm: AppViewModel,
    episode: PodcastEpisodePlayback,
    ui: PlayerUiState,
    onClose: (() -> Unit)?,
    onOpenSleep: () -> Unit,
) {
    val followedKeys by vm.podcasts.followedKeys.collectAsState()
    val isFollowed = app.openradio.domain.FeedUrlNormalizer.schemeAgnosticKey(episode.feedUrl) in followedKeys
    var pos by remember(episode.episodeId) { mutableStateOf<PodcastPosition?>(null) }

    LaunchedEffect(episode.episodeId) {
        while (true) {
            pos = vm.playback.podcastPosition()
            delay(500)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(top = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            if (onClose != null) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(44.dp)
                        .neuRaised(shape = RoundedCornerShape(14.dp), elevation = 1.dp),
                ) {
                    Icon(Icons.Filled.KeyboardArrowDown, "Close Now Playing")
                }
            } else {
                Spacer(Modifier.size(44.dp))
            }
            CastPlatform.CastRouteButton(
                modifier = Modifier
                    .size(44.dp)
                    .neuRaised(shape = RoundedCornerShape(14.dp), elevation = 1.dp),
            )
        }

        if (ui.isCastingRemote) {
            Spacer(Modifier.height(10.dp))
            CastRemoteBanner(
                deviceName = ui.castDeviceName,
                onDisconnect = vm.playback::disconnectCast,
            )
        }
        val castErr = ui.castError
        if (castErr != null) {
            Spacer(Modifier.height(10.dp))
            CastErrorCard(
                error = castErr,
                onPlayOnPhone = vm.playback::playOnPhone,
                onTryAlternateFeed = null,
                onDismiss = vm.playback::clearCastError,
            )
        }

        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            SupporterBadge.NowPlayingBadge()
            PodcastArtworkBox(
                artworkUrl = episode.artworkUrl,
                modifier = Modifier.widthIn(max = 280.dp).fillMaxWidth(),
            )
            Spacer(Modifier.height(18.dp))
            Text(
                episode.title,
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                listOfNotNull(episode.showTitle, episode.author?.takeIf { it != episode.showTitle }).joinToString(" · "),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (ui.status == PlaybackStatus.Buffering) {
                Spacer(Modifier.height(10.dp))
                StatusChip(ui.status, ui.recoveryAttempt, ui.recoveryMax)
            }
            val detail = ui.errorDetail
            if (detail != null) {
                Spacer(Modifier.height(14.dp))
                PlaybackErrorCard(
                    detail = detail,
                    onAction = {
                        if (detail.kind == PlaybackErrorKind.WifiOnlyBlocked) {
                            vm.playback.allowMobileDataOnce()
                        } else {
                            vm.playback.retryCurrent()
                        }
                    },
                    onOtherFeeds = null,
                )
            } else if (ui.status == PlaybackStatus.Unavailable && ui.errorMessage != null) {
                Spacer(Modifier.height(10.dp))
                Text(
                    ui.errorMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
        }

        val currentPos = pos?.positionMs ?: 0L
        val duration = pos?.durationMs?.takeIf { it > 0 } ?: episode.durationMs
        val seekable = duration > 0
        Spacer(Modifier.height(22.dp))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FavoriteButton(
                isFavorite = isFollowed,
                name = episode.showTitle,
                description = if (isFollowed) "Unfollow ${episode.showTitle}" else "Follow ${episode.showTitle}",
            ) {
                vm.podcasts.toggleFollowShow(
                    PodcastShow(
                        feedUrl = episode.feedUrl,
                        title = episode.showTitle,
                        author = episode.author,
                        artworkUrl = episode.artworkUrl,
                    ),
                )
            }
            PlaybackSkipButton(
                icon = Icons.Filled.Replay,
                label = "-15s",
                contentDescription = "Back 15 seconds",
                enabled = seekable && currentPos > 0L,
                highlighted = false,
                onClick = { vm.playback.seekBack(15_000L) },
            )
            PlayPauseButton(
                isPlaying = ui.status == PlaybackStatus.Live || ui.status == PlaybackStatus.Buffering,
                size = 88.dp,
                onClick = vm.playback::togglePlayPause,
            )
            PlaybackSkipButton(
                icon = Icons.Filled.Forward30,
                label = "+30s",
                contentDescription = "Forward 30 seconds",
                enabled = seekable && currentPos < duration,
                highlighted = false,
                onClick = { vm.playback.seekForward(30_000L) },
            )
            SleepButton(ui.sleepEndsAtMs, ui.sleepAtEndOfTrack, onClick = onOpenSleep)
        }
        Spacer(Modifier.height(16.dp))
        key(episode.feedUrl, episode.episodeId) {
            PlaybackTimeline(
                description = "Podcast playback timeline",
                progress = if (seekable) currentPos.toFloat() / duration else 0f,
                endLabel = if (seekable) formatPodcastTime(duration) else "--:--",
                enabled = seekable,
                onSeek = { vm.playback.seekToPosition((it * duration).toLong()) },
            ) { preview ->
                formatPodcastTime(preview?.let { (it * duration).toLong() } ?: currentPos)
            }
        }
        Spacer(Modifier.height(16.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            NeuDropdownSelector(
                label = formatSpeed(ui.playbackSpeed),
                active = abs(ui.playbackSpeed - 1.0f) > 0.01f,
                leadingIcon = Icons.Filled.Speed,
                options = PODCAST_SPEEDS.map { spd -> NeuMenuOption(formatSpeed(spd), spd) },
                onSelect = vm.playback::setPlaybackSpeed,
            )
        }
        Spacer(Modifier.height(32.dp))
    }
}

private fun formatSpeed(speed: Float): String =
    if (speed == speed.toInt().toFloat()) "${speed.toInt()}x" else "${speed}x"

private fun formatPodcastTime(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    val h = total / 3600L
    val m = (total % 3600L) / 60L
    val s = total % 60L
    return if (h > 0L) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

@Composable
private fun BookmarkIcon(bookmarked: Boolean, modifier: Modifier = Modifier) {
    Crossfade(
        targetState = bookmarked,
        modifier = modifier.semantics {
            contentDescription = if (bookmarked) "Remove saved track" else "Save track"
        },
        label = "Track bookmark",
    ) { selected ->
        Icon(
            if (selected) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
            contentDescription = null,
            modifier = modifier,
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun copyToClipboard(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText("Track info", text))
}

@Composable
private fun RecentlyOnAirSheet(
    entries: List<OnAirEntry>,
    onToggleBookmark: (Long) -> Unit,
    onCopy: (OnAirEntry) -> Unit,
) {
    var bookmarkedOnly by remember { mutableStateOf(false) }
    val filtered = remember(entries, bookmarkedOnly) {
        if (bookmarkedOnly) entries.filter { it.isBookmarked } else entries
    }
    val formatter = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 8.dp)
            .padding(bottom = 28.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Recently On Air", style = MaterialTheme.typography.titleLarge)
            FilterChip(
                selected = bookmarkedOnly,
                onClick = { bookmarkedOnly = !bookmarkedOnly },
                label = { Text("Saved tracks") },
                leadingIcon = {
                    Icon(
                        if (bookmarkedOnly) Icons.Filled.Bookmark else Icons.Outlined.BookmarkBorder,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
            )
        }
        Spacer(Modifier.height(12.dp))

        if (filtered.isEmpty()) {
            Text(
                if (bookmarkedOnly) "No saved tracks yet."
                else "No tracks yet.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 24.dp),
            )
        } else {
            LazyColumn(Modifier.height(340.dp)) {
                items(filtered, key = { it.id }) { entry ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                entry.trackTitle,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                "${entry.stationName} • ${formatter.format(Date(entry.timestampMs))}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { onCopy(entry) }) {
                            Icon(
                                Icons.Filled.ContentCopy,
                                contentDescription = "Copy track info for ${entry.trackTitle}",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        val haptics = LocalHapticFeedback.current
                        IconButton(onClick = {
                            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                            onToggleBookmark(entry.id)
                        }) {
                            BookmarkIcon(entry.isBookmarked)
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

@Composable
private fun SleepButton(endsAtMs: Long, atEndOfTrack: Boolean, onClick: () -> Unit) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(endsAtMs) {
        while (endsAtMs > 0) { now = System.currentTimeMillis(); delay(1_000) }
    }
    val remaining = (endsAtMs - now).coerceAtLeast(0)
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(14.dp)
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        IconButton(
            onClick = onClick,
            modifier = Modifier
                .size(42.dp)
                .then(
                    if (endsAtMs > 0) {
                        Modifier.neuInset(shape = shape, depth = 3.dp, accentBorder = accent)
                    } else {
                        Modifier.neuRaised(shape = shape, elevation = 3.dp)
                    },
                ),
        ) {
            Icon(
                Icons.Outlined.Bedtime,
                contentDescription = when {
                    atEndOfTrack -> "Sleep after this track"
                    endsAtMs > 0 -> "Sleep timer, ${formatMinutes(remaining)} left"
                    else -> "Set sleep timer"
                },
                tint = if (endsAtMs > 0) accent else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (endsAtMs > 0) {
            Spacer(Modifier.height(4.dp))
            Text(
                if (atEndOfTrack) "Track" else formatMinutes(remaining),
                style = MaterialTheme.typography.labelMedium,
                color = accent,
            )
        }
    }
}

private fun formatMinutes(ms: Long): String {
    val total = (ms / 1000).toInt()
    return "%d:%02d".format(total / 60, total % 60)
}

@Composable
internal fun SleepTimerScreen(
    vm: AppViewModel,
    onBack: () -> Unit,
    onOpenSleepSounds: () -> Unit = {},
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        TextButton(onClick = onBack, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text("Back")
        }
        SleepTimerSetup(vm, onDone = onBack, onOpenSleepSounds = onOpenSleepSounds)
    }
}

@Composable
private fun SleepTimerSetup(
    vm: AppViewModel,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenSleepSounds: (() -> Unit)? = null,
) {
    val ui by vm.playback.state.collectAsState()
    val active = ui.sleepEndsAtMs > 0
    val atEndOfTrack = ui.sleepAtEndOfTrack
    val canStopAfterTrack = ui.trackTitle != null
    val initial = remember(ui.sleepEndsAtMs, atEndOfTrack) {
        if (!active || atEndOfTrack) 1 else {
            val remainingMin = (ui.sleepEndsAtMs - System.currentTimeMillis()) / 60_000
            SLEEP_STEPS.indices.minBy { abs(SLEEP_STEPS[it] - remainingMin) }
        }
    }
    var index by rememberSaveable(initial) { mutableIntStateOf(initial) }
    val minutes = SLEEP_STEPS[index]

    Column(
        modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Sleep timer", style = MaterialTheme.typography.titleLarge)
        Text(
            if (atEndOfTrack) "Stopping after this track" else if (active) "Timer is on" else "Audio fades out before playback stops.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (active) {
            OutlinedButton(
                onClick = { vm.playback.setSleepTimer(null); onDone() },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Turn off sleep timer") }
        }
        Text("$minutes min", style = MaterialTheme.typography.titleMedium)
        Slider(
            value = index.toFloat(),
            onValueChange = { index = it.roundToInt() },
            valueRange = 0f..SLEEP_STEPS.lastIndex.toFloat(),
            steps = SLEEP_STEPS.size - 2,
            modifier = Modifier.fillMaxWidth().semantics { stateDescription = "$minutes minutes" },
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (active && !atEndOfTrack) {
                OutlinedButton(onClick = { vm.playback.addSleepMinutes(15); onDone() }) { Text("+15 min") }
            }
            FilledTonalButton(onClick = { vm.playback.setSleepTimer(minutes); onDone() }) {
                Text(if (active) "Restart timer" else "Start timer")
            }
        }
        OutlinedButton(
            onClick = { vm.playback.sleepAtEndOfTrack(); onDone() },
            enabled = canStopAfterTrack && !atEndOfTrack,
        ) { Text("Stop after this track") }
        Text(
            when {
                atEndOfTrack -> "Stops when the title changes, or after ${SleepTimer.END_OF_TRACK_CAP_MINUTES} min at most."
                canStopAfterTrack -> "Uses the station's track titles."
                else -> "This station isn't sending track titles."
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (onOpenSleepSounds != null) {
            TextButton(onClick = onOpenSleepSounds) {
                Text("Play a sleep sound")
            }
        }
    }
}

@Composable
private fun VolumeTrimSheet(stationName: String, trimDb: Int, onChange: (Int) -> Unit) {
    var value by remember(trimDb) { mutableIntStateOf(trimDb) }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .padding(bottom = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Volume trim", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(4.dp))
        Text(
            "Remembered for $stationName. Cuts lower the player volume; boosts add gain.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Text(
            VolumeTrim.label(value),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Slider(
            value = value.toFloat(),
            onValueChange = { value = it.roundToInt() },
            onValueChangeFinished = { onChange(value) },
            valueRange = VolumeTrim.MIN_DB.toFloat()..VolumeTrim.MAX_DB.toFloat(),
            steps = VolumeTrim.MAX_DB - VolumeTrim.MIN_DB - 1,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(VolumeTrim.label(VolumeTrim.MIN_DB), style = MaterialTheme.typography.labelSmall)
            Text(VolumeTrim.label(VolumeTrim.MAX_DB), style = MaterialTheme.typography.labelSmall)
        }
        Spacer(Modifier.height(12.dp))
        TextButton(onClick = { value = 0; onChange(0) }, enabled = value != 0) { Text("Reset to 0 dB") }
    }
}

@Composable
private fun PlaybackErrorCard(
    detail: PlaybackErrorDetail,
    onAction: () -> Unit,
    onOtherFeeds: (() -> Unit)?,
) {
    val err = MaterialTheme.colorScheme.error
    Column(
        Modifier
            .fillMaxWidth()
            .neuInset(shape = RoundedCornerShape(20.dp), depth = 3.dp, accentBorder = err)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (detail.kind == PlaybackErrorKind.WifiOnlyBlocked || detail.kind == PlaybackErrorKind.LostConnectivity) {
                    Icons.Filled.WifiOff
                } else {
                    Icons.Filled.ErrorOutline
                },
                contentDescription = null,
                tint = err,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(detail.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = err)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            detail.message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(onClick = onAction) { Text(detail.actionLabel) }
            if (onOtherFeeds != null) OutlinedButton(onClick = onOtherFeeds) { Text("Other feeds") }
        }
    }
}

@Composable
private fun StreamSourceSheet(feeds: List<StreamFeed>, currentUrl: String, onPick: (StreamFeed) -> Unit) {
    val accent = MaterialTheme.colorScheme.primary
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 8.dp)
            .padding(bottom = 24.dp),
    ) {
        Text("Stream source", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(12.dp))
        if (feeds.isEmpty()) {
            Row(Modifier.padding(vertical = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Looking for alternate feeds…", style = MaterialTheme.typography.bodyMedium)
            }
        } else {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(feeds, key = { it.streamUrl }) { feed ->
                    val active = feed.streamUrl.equals(currentUrl, ignoreCase = true)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !active) { onPick(feed) }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                feed.label,
                                style = MaterialTheme.typography.titleMedium,
                                color = if (active) accent else MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                feed.qualityBadge,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (active) Text("Selected", style = MaterialTheme.typography.labelMedium, color = accent)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
            if (feeds.size == 1) {
                Spacer(Modifier.height(10.dp))
                Text(
                    "No alternate feeds found for this station.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PlaybackSkipButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    contentDescription: String,
    enabled: Boolean,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val shape = RoundedCornerShape(15.dp)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.alpha(if (enabled) 1f else 0.38f),
    ) {
        IconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier
                .size(48.dp)
                .then(
                    if (highlighted && enabled) {
                        Modifier.neuRaised(shape = shape, elevation = 3.5.dp, accentGlow = accent)
                    } else {
                        Modifier.neuRaised(shape = shape, elevation = 3.dp)
                    },
                ),
        ) {
            Icon(
                icon,
                contentDescription = contentDescription,
                tint = if (highlighted && enabled) accent else MaterialTheme.colorScheme.onSurface,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (highlighted && enabled) FontWeight.SemiBold else FontWeight.Medium,
            color = if (highlighted && enabled) accent else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Thin, radio-integrated live buffer scrub bar shown beneath the Play/Pause transport controls. */
@Composable
internal fun LiveSeekControls(
    pos: LivePosition?,
    showBuildingBuffer: Boolean,
    onSeek: (Float) -> Unit,
) {
    val accent = MaterialTheme.colorScheme.primary
    val p = pos
    if (p == null) {
        if (showBuildingBuffer) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .neuInset(shape = RoundedCornerShape(50), depth = 2.dp),
                )
                Spacer(Modifier.height(6.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        "Live",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = accent,
                    )
                    Text(
                        "Building buffer…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        return
    }

    val window = p.windowMs.coerceAtLeast(1L)
    PlaybackTimeline(
        description = "Live rewind timeline",
        progress = p.positionMs.toFloat() / window,
        endLabel = if (p.fromDeviceBuffer) "Buffered ${formatMinutes(p.windowMs)}" else "Live window ${formatMinutes(p.windowMs)}",
        onSeek = onSeek,
    ) { preview ->
        val behindMs = preview?.let { ((1f - it) * window).toLong() } ?: p.behindLiveMs
        val atLiveEdge = if (preview == null) p.atLiveEdge else behindMs < 2_000L
        if (atLiveEdge) "Live" else "-${formatMinutes(behindMs)}"
    }
}

@Composable
private fun PlaybackTimeline(
    description: String,
    progress: Float,
    endLabel: String,
    enabled: Boolean = true,
    onSeek: (Float) -> Unit,
    positionLabel: (Float?) -> String,
) {
    val accent = MaterialTheme.colorScheme.primary
    val seek by rememberUpdatedState(onSeek)
    var dragging by remember { mutableStateOf<Float?>(null) }
    val fraction = (dragging ?: progress).coerceIn(0f, 1f)
    val shownPosition = positionLabel(dragging)

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(24.dp)
                .semantics {
                    contentDescription = description
                    stateDescription = "$shownPosition, $endLabel"
                    if (enabled) {
                        progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                        setProgress {
                            seek(it.coerceIn(0f, 1f))
                            true
                        }
                    }
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    detectTapGestures { offset ->
                        val fractionAtTap = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                        seek(fractionAtTap)
                    }
                }
                // Buffer growth must not restart an in-progress gesture.
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    try {
                        detectHorizontalDragGestures(
                            onDragStart = { offset ->
                                dragging = (offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            },
                            onHorizontalDrag = { change, _ ->
                                change.consume()
                                dragging = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
                            },
                            onDragEnd = {
                                dragging?.let(seek)
                                dragging = null
                            },
                            onDragCancel = { dragging = null },
                        )
                    } finally {
                        dragging = null
                    }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .neuInset(shape = RoundedCornerShape(50), depth = 2.dp)
                    .clip(RoundedCornerShape(50)),
            ) {
                if (fraction > 0f) {
                    Box(
                        Modifier
                            .fillMaxHeight()
                            .fillMaxWidth(fraction)
                            .background(accent, RoundedCornerShape(50)),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                shownPosition,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = if (shownPosition == "Live") accent else MaterialTheme.colorScheme.onSurface,
            )
            Text(
                endLabel,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SignalSheet(vm: AppViewModel) {
    var info by remember { mutableStateOf(SignalInfo()) }
    LaunchedEffect(Unit) { while (true) { info = vm.playback.signalSnapshot(); delay(1_000) } }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp).padding(bottom = 24.dp)) {
        Text("Signal details", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(12.dp))
        SignalRow("Codec", info.codec)
        SignalRow(
            "Bitrate",
            info.bitrateKbps?.let { "$it kbps" + if (info.bitrateFromDirectory) " (from directory)" else "" },
        )
        SignalRow("Buffer", info.bufferedMs?.let { "%.1f s".format(it / 1000.0) })
        SignalRow("Output", info.route)
        val ui by vm.playback.state.collectAsState()
        SignalRow("Data this session", ui.sessionBytes.takeIf { it > 0 }?.let(DataUsageMath::format) ?: "—")
    }
}

@Composable
private fun SignalRow(label: String, value: String?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value ?: "Unavailable", style = MaterialTheme.typography.bodyLarge)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun CastRemoteBanner(
    deviceName: String?,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val accent = MaterialTheme.colorScheme.primary
    Row(
        modifier = modifier
            .fillMaxWidth()
            .neuInset(shape = RoundedCornerShape(14.dp), depth = 2.dp, accentBorder = accent)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.weight(1f, fill = false),
        ) {
            Icon(
                Icons.Filled.CastConnected,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    "Casting to ${deviceName?.takeIf { it.isNotBlank() } ?: "Cast device"}",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "Receiver handles playback directly",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(8.dp))
        TextButton(
            onClick = onDisconnect,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        ) {
            Text("Disconnect", style = MaterialTheme.typography.labelMedium, color = accent)
        }
    }
}

@Composable
private fun CastErrorCard(
    error: CastErrorDetail,
    onPlayOnPhone: () -> Unit,
    onTryAlternateFeed: (() -> Unit)?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val errColor = MaterialTheme.colorScheme.error
    Column(
        modifier = modifier
            .fillMaxWidth()
            .neuRaised(shape = RoundedCornerShape(14.dp), elevation = 3.dp)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Filled.WarningAmber,
                contentDescription = null,
                tint = errColor,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                error.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = errColor,
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            error.message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (error.canPlayOnPhone) {
                OutlinedButton(
                    onClick = onPlayOnPhone,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text("Play on phone", style = MaterialTheme.typography.labelSmall)
                }
            }
            if (error.canTryAlternateFeed && onTryAlternateFeed != null) {
                OutlinedButton(
                    onClick = onTryAlternateFeed,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text("Alternate feed", style = MaterialTheme.typography.labelSmall)
                }
            }
            TextButton(
                onClick = onDismiss,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text("Dismiss", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
