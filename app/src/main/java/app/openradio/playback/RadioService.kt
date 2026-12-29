package app.openradio.playback

import android.app.ActivityOptions
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.os.Handler
import android.os.Looper
import androidx.car.app.connection.CarConnection
import androidx.lifecycle.Observer
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import androidx.core.graphics.drawable.IconCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Metadata
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.media3.extractor.metadata.emsg.EventMessage
import androidx.media3.extractor.metadata.vorbis.VorbisComment
import androidx.media3.extractor.metadata.icy.IcyInfo
import androidx.media3.extractor.metadata.id3.ApicFrame
import androidx.media3.extractor.metadata.id3.PrivFrame
import androidx.media3.extractor.metadata.id3.TextInformationFrame
import androidx.core.net.toUri
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import app.openradio.MainActivity
import app.openradio.R
import app.openradio.RadioApp
import app.openradio.data.remote.ArtworkLookup
import app.openradio.data.remote.NowPlayingClient
import app.openradio.data.remote.RadioBrowserClient
import app.openradio.data.remote.TrackArtworkClient
import app.openradio.domain.TrackInfoParser
import app.openradio.domain.AlternateFeedSelector
import app.openradio.domain.BadSourceContext
import app.openradio.domain.BadSourceSkipPolicy
import app.openradio.domain.BadSourceSkipTarget
import app.openradio.domain.BufferProfile
import app.openradio.domain.CarPlaylists
import app.openradio.domain.CarPrefs
import app.openradio.domain.CarQueue
import app.openradio.domain.CastStreamSupport
import app.openradio.domain.ErrorLogEntry
import app.openradio.domain.EqPreset
import app.openradio.domain.ExtInfOutcome
import app.openradio.domain.ExternalNowPlayingEndpoint
import app.openradio.domain.FailureKind
import app.openradio.domain.FavoritesQuery
import app.openradio.domain.PresetOrdering
import app.openradio.domain.SavedStation
import app.openradio.domain.HlsMetadataParser
import app.openradio.domain.isHttpImageUrl
import app.openradio.domain.NowPlayingResult
import app.openradio.domain.PlaybackErrorClassifier
import app.openradio.domain.PlaybackPrefs
import app.openradio.domain.PlaybackStatus
import app.openradio.domain.PlaybackStatusRules
import app.openradio.domain.PodcastEpisodePlayback
import app.openradio.domain.RawId3Frame
import app.openradio.domain.RecoveryPhase
import app.openradio.domain.ReconnectController
import app.openradio.domain.SleepTimer
import app.openradio.domain.Station
import app.openradio.domain.StreamFeed
import app.openradio.domain.StreamUrlPreference
import app.openradio.domain.TimedMetadataSummary
import app.openradio.LocaleChangeDetector
import app.openradio.ShortcutPublisher
import app.openradio.tile.LastStationTileService
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.delay
import app.openradio.domain.CarSearchCache
import app.openradio.domain.CountryNames
import app.openradio.domain.EpisodeProgress
import app.openradio.domain.FeedUrlNormalizer
import app.openradio.domain.GenreCatalog
import app.openradio.domain.PodcastShow
import app.openradio.domain.PodcastSummary
import app.openradio.domain.SurprisePicker
import app.openradio.domain.VoiceAction
import app.openradio.domain.VoiceMatch
import app.openradio.domain.VoiceRequestParser
import app.openradio.domain.VolumeTrim
import app.openradio.domain.WheelStart
import app.openradio.ui.carGenreDisplayLabel
import app.openradio.ui.formatCarDuration
import app.openradio.ui.formatCarPodcastDate
import app.openradio.ui.formatCarStationCount
import java.util.Locale
import app.openradio.widget.RadioWidgetProvider
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import kotlinx.coroutines.guava.await
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Owns the single ExoPlayer and the MediaLibrarySession used by the phone UI, the system media
 * controls, home-screen widget, and Android Auto. Reconnects, alternate-feed failover, Wi-Fi-only
 * gating, audio processing (EQ/Spatial/Loudness), the sleep timer, and recents bookkeeping live
 * here so they keep working with the screen locked and no UI present.
 */
@OptIn(UnstableApi::class)
class RadioService : MediaLibraryService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val container get() = (application as RadioApp).container
    private val repo get() = container.stations
    private val podcastsRepo get() = container.podcasts
    private val prefsRepo get() = container.preferences

    private val timeShiftProcessor = LiveTimeShiftAudioProcessor()
    private lateinit var player: ExoPlayer
    private lateinit var castAdapter: CastPlaybackAdapter
    private var castDeviceName: String? = null
    private var isCastingRemote: Boolean = false
    private var castError: app.openradio.domain.CastErrorDetail? = null

    private val activePlayer: Player
        get() = if (::castAdapter.isInitialized) castAdapter.player else player

    private val castCallbacks = object : CastHostCallbacks {
        override fun onCastSessionChanged(isRemote: Boolean, deviceName: String?) {
            if (isCastingRemote != isRemote) {
                cancelExternalNowPlayingPoller()
                hasInBandTrackMetadata = false
                hadExtInfTrackMetadata = false
                lastExtInfSignature = null
            }
            isCastingRemote = isRemote
            if (isRemote && ::castAdapter.isInitialized) {
                val item = activePlayer.currentMediaItem
                val station = item?.toStation()
                if (item != null && station != null && activePlayer.isPlaying) {
                    maybeStartExternalNowPlayingPoller(item, station)
                }
            }
            castDeviceName = deviceName
            if (isRemote) {
                cancelHeadsetResume()
                restoreAudioFocusHandling()
                timeShiftProcessor.resetBuffer()
                castError = null
            }
            if (::sessionPlayer.isInitialized) sessionPlayer.refreshState()
            updateTimeShiftMode()
            publishExtras()
            updateWidget()
            logEvent(
                "Cast session",
                if (isRemote) "Connected to ${deviceName ?: "Cast device"}" else "Returned to phone audio",
            )
        }

        override fun onPodcastHandbackFromCast(
            episode: PodcastEpisodePlayback,
            positionMs: Long,
            durationMs: Long,
        ) {
            podcastProgressObserved = true
            lastPodcastPositionMs = positionMs
            lastPodcastDurationMs = durationMs
            persistCurrentPodcastProgress(episode, positionMs, durationMs, completed = null)
        }

        override fun onCastMediaError(
            deviceName: String?,
            mediaItem: MediaItem?,
            detailedErrorCode: Int?,
            reason: String?,
            restoredToPhone: Boolean,
        ) {
            val station = mediaItem?.toStation()
            val isPodcast = MediaIds.isPodcast(mediaItem?.mediaId)
            val streamUrl = mediaItem?.localConfiguration?.uri?.toString()
            val detail = app.openradio.domain.CastFailureClassifier.describe(
                deviceName = deviceName,
                streamUrl = streamUrl,
                isHls = station?.isHls == true,
                codec = station?.codec,
                isPodcast = isPodcast,
                detailedErrorCode = detailedErrorCode,
                reason = reason,
                restoredToPhone = restoredToPhone,
            )
            castError = detail
            logEvent(
                "Cast error",
                "device=${deviceName ?: "unknown"} code=$detailedErrorCode reason=$reason restored=$restoredToPhone · ${detail.title}",
                station = station,
                url = streamUrl,
            )
            publishExtras()
            updateWidget()
        }

        override fun onCastPlaybackHealthy() {
            if (castError != null) {
                castError = null
                publishExtras()
            }
        }

        override fun hasCastTrackPacket(mediaId: String): Boolean = latestTrackPacket?.mediaId == mediaId

        override fun currentCastTrackMetadata(mediaId: String): CastTrackMetadata? {
            if (MediaIds.isPodcast(mediaId)) return null
            if (activePlayer.currentMediaItem?.mediaId != mediaId) return null
            val track = currentTrack() ?: return null
            val artUrl = sessionPlayer.enrichment
                ?.takeIf { it.mediaId == mediaId && it.track == track }
                ?.artworkUri
                ?.toString()
                ?.takeIf(CastStreamSupport::isPublicHttpUrl)
                ?: latestTrackPacket
                    ?.takeIf { it.mediaId == mediaId }
                    ?.streamArtUrl
                    ?.takeIf(CastStreamSupport::isPublicHttpUrl)
            return CastTrackMetadata(
                title = track.title,
                artist = track.artist,
                artworkUrl = artUrl,
            )
        }
    }

    /** What the session exposes: active player with artist, song, and cover art split out of stream metadata. */
    private lateinit var sessionPlayer: TrackInfoPlayer
    private lateinit var localeChanges: LocaleChangeDetector
    private var session: MediaLibrarySession? = null
    private val artworkClient get() = container.artworkClient
    private val nowPlayingClient get() = container.nowPlayingClient
    private var artworkJob: Job? = null
    private var enrichedStreamArtwork: android.net.Uri? = null
    private val loggedArtworkMissKeys = object : LinkedHashMap<String, Unit>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Unit>?) = size > 256
    }
    private var podcastArtworkJob: Job? = null
    private var externalNowPlayingJob: Job? = null
    private var songIdentifyFocusJob: Job? = null
    private var songIdentifyFocusRelaxed = false
    private val radioAudioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
        .setAllowedCapturePolicy(C.ALLOW_CAPTURE_BY_ALL)
        .build()
    private var hasInBandTrackMetadata = false
    private var hadExtInfTrackMetadata = false
    private var lastExtInfSignature: String? = null
    private val loggedMetadataSignatures = HashSet<String>()
    private var loggedMetadataCount = 0
    private lateinit var bitmapLoader: FallbackArtworkBitmapLoader
    private var currentPodcast: PodcastEpisodePlayback? = null
    private var podcastProgressJob: Job? = null
    private var podcastProgressObserved = false
    private var lastPodcastPositionMs: Long = 0L
    private var lastPodcastDurationMs: Long = 0L
    private var lastPodcastFailureKind: FailureKind? = null
    private var lastPodcastHttpStatus: Int? = null

    /**
     * Most recent ICY, ID3, HLS `#EXTINF`, or out-of-band track packet seen for the current
     * station. Keeping the exact packet prevents ExoPlayer's cumulative ID3 metadata merging from
     * leaking an older track's artist or embedded cover onto a newer title-only track.
     */
    private data class TrackPacket(
        val mediaId: String?,
        val title: String?,
        val artist: String?,
        val streamArtUrl: String?,
        val hasEmbeddedArt: Boolean,
        val preParsed: Boolean = false,
        /**
         * The APIC cover bytes themselves. ExoPlayer drops in-stream artwork from
         * `Player.mediaMetadata` whenever the media item has an artwork URI (every station does),
         * so the service carries the cover to the session through [TrackInfoPlayer.Enrichment].
         */
        val embeddedArt: ByteArray? = null,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is TrackPacket) return false
            return mediaId == other.mediaId &&
                title == other.title &&
                artist == other.artist &&
                streamArtUrl == other.streamArtUrl &&
                hasEmbeddedArt == other.hasEmbeddedArt &&
                preParsed == other.preParsed &&
                embeddedArt.contentEquals(other.embeddedArt)
        }

        override fun hashCode(): Int {
            var result = mediaId?.hashCode() ?: 0
            result = 31 * result + (title?.hashCode() ?: 0)
            result = 31 * result + (artist?.hashCode() ?: 0)
            result = 31 * result + (streamArtUrl?.hashCode() ?: 0)
            result = 31 * result + hasEmbeddedArt.hashCode()
            result = 31 * result + preParsed.hashCode()
            result = 31 * result + (embeddedArt?.contentHashCode() ?: 0)
            return result
        }
    }

    private var latestTrackPacket: TrackPacket? = null
    private var trackPacketUpdated = false
    private var carQueuePreloaded = false
    private var preloadCarQueueJob: Job? = null
    private var idleSkipJob: Job? = null
    private lateinit var reconnect: ReconnectController
    private lateinit var sleepTimer: SleepTimer
    private val audioFx = AudioFxController()

    private var currentStationId: String? = null
    private var recordedStationId: String? = null
    private var pausedAtElapsed = 0L
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private var playbackPrefs: PlaybackPrefs = PlaybackPrefs()
    private var carPrefs: CarPrefs = CarPrefs()
    private var stationEq: EqPreset? = null
    private var stationSettingsJob: Job? = null

    private fun applyAudioPrefs() {
        audioFx.applyPrefs(playbackPrefs.copy(eqPreset = stationEq ?: playbackPrefs.eqPreset))
    }

    private val headsetDeviceTypes = buildSet {
        add(AudioDeviceInfo.TYPE_WIRED_HEADSET)
        add(AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
        add(AudioDeviceInfo.TYPE_USB_HEADSET)
        add(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
        if (Build.VERSION.SDK_INT >= 31) add(AudioDeviceInfo.TYPE_BLE_HEADSET)
        if (Build.VERSION.SDK_INT >= 28) add(AudioDeviceInfo.TYPE_HEARING_AID)
    }
    private var headsetResumeEnabled = false
    private var resumeAfterDisconnect = false
    private var headsetResumeJob: Job? = null
    private val carConnection by lazy { CarConnection(this).type }
    private val carObserver = Observer<Int> {
        if (it != CarConnection.CONNECTION_TYPE_NOT_CONNECTED) cancelHeadsetResume()
        syncCarErrorPresentation()
    }

    private fun isCarSessionActive(): Boolean {
        val carType = carConnection.value
        val connectedToCar = carType != null && carType != CarConnection.CONNECTION_TYPE_NOT_CONNECTED
        return connectedToCar || session?.connectedControllers.orEmpty().any(::isCarController)
    }

    private val audioDeviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
            if (!resumeAfterDisconnect) return
            val device = addedDevices.firstOrNull { it.isSink && it.type in headsetDeviceTypes } ?: return
            headsetResumeJob?.cancel()
            headsetResumeJob = scope.launch {
                // Give projection detection time to settle after a Bluetooth or USB handoff.
                delay(3_000)
                val devices = getSystemService<AudioManager>()?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                if (!resumeAfterDisconnect || !headsetResumeEnabled ||
                    carConnection.value != CarConnection.CONNECTION_TYPE_NOT_CONNECTED ||
                    session?.connectedControllers.orEmpty().any(::isCarController) ||
                    SystemClock.elapsedRealtime() - pausedAtElapsed > 10 * 60_000L ||
                    devices?.none { it.id == device.id } != false ||
                    player.currentMediaItem == null || player.playWhenReady || shouldBlockForWifiOnly()
                ) return@launch
                resumeAfterDisconnect = false
                player.prepare()
                player.play()
            }
        }
    }

    private fun cancelHeadsetResume() {
        resumeAfterDisconnect = false
        headsetResumeJob?.cancel()
    }

    private var mobileDataOverrideOnce = false
    private var wifiOnlyBlocked = false

    private val alternateFeedsCache = HashMap<String, List<StreamFeed>>()
    private val triedUrlsForCurrent = HashSet<String>()
    private val carSearchCache = CarSearchCache<MediaItem>()
    private var lastCarSearchStations: List<Station> = emptyList()
    private var lastWorkingStation: Station? = null
    private var lastWorkingQueue: Pair<List<MediaItem>, Int>? = null
    private var lastSkipDirection = 1
    private var badSourceSkipJob: Job? = null
    private val badSourceFailedIds = LinkedHashSet<String>()
    private var badSourceAutoSkips = 0
    private var badSourceFailoverTriedForId: String? = null
    private var pendingAutoSkipTargetId: String? = null
    private var carBadSourceFailedMessage: String? = null
    private var topPodcastsRefreshJob: Job? = null

    private var favoriteIds: Set<String> = emptySet()

    /** User's country for the car's Countries folder; looked up once per service lifetime. */
    private var detectedCountry: String? = null
    private var countryLookedUp = false
    /** Player volume = per-station trim (cuts only) × sleep fade-out. */
    private var trimDb = 0
    private var fadeVolume = 1f
    private var wakeVolume = 1f
    private var wakeStationId: String? = null
    private var wakeRamp: Job? = null

    private fun clearWakeRamp() {
        wakeStationId = null
        wakeRamp?.cancel()
        wakeRamp = null
        wakeVolume = 1f
        applyVolume()
    }

    /** Network bytes not yet written to the monthly totals, and bytes for the current station. */
    private val pendingBytes = AtomicLong()
    private val sessionBytes = AtomicLong()
    private val byteCounter = object : TransferListener {
        override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
        override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
        override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit
        override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
            if (!isNetwork || bytesTransferred <= 0) return
            pendingBytes.addAndGet(bytesTransferred.toLong())
            sessionBytes.addAndGet(bytesTransferred.toLong())
        }
    }

    private val sleepTimerIntent by lazy {
        PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_SLEEP_TIMER),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    override fun onCreate() {
        super.onCreate()
        localeChanges = LocaleChangeDetector(resources.configuration)

        val http = DefaultHttpDataSource.Factory()
            .setUserAgent(RadioBrowserClient.USER_AGENT)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(15_000)
        val dataSourceFactory = DefaultDataSource.Factory(this, http).setTransferListener(byteCounter)
        // Allocate max buffer pool large enough for Cellular Saver (75 s) while starting at Standard
        val loadControl = DefaultLoadControl.Builder()
            .setBackBuffer(30_000, /* retainBackBufferFromKeyframe = */ false)
            .setBufferDurationsMs(
                BufferProfile.Cellular.minBufferMs,
                BufferProfile.Cellular.maxBufferMs,
                BufferProfile.Standard.playbackStartMs,
                BufferProfile.Standard.rebufferMs,
            )
            .build()

        val renderersFactory = object : DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(context)
                .setEnableFloatOutput(enableFloatOutput)
                .setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                .setAudioProcessors(arrayOf(timeShiftProcessor))
                .build()
        }

        player = ExoPlayer.Builder(this, renderersFactory)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setLoadControl(loadControl)
            .setSeekBackIncrementMs(PODCAST_SEEK_BACK_MS)
            .setSeekForwardIncrementMs(PODCAST_SEEK_FORWARD_MS)
            .setAudioAttributes(
                radioAudioAttributes,
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        reconnect = ReconnectController(
            scope = scope,
            fetchFreshUrl = { mediaId -> resolveNextRetryUrl(mediaId) },
            performRetry = ::retryPlayback,
            onStateChanged = ::onRecoveryStateChanged,
        )
        sleepTimer = SleepTimer(
            scope = scope,
            clock = System::currentTimeMillis,
            onExpired = {
                cancelHeadsetResume()
                fadeVolume = 1f
                applyVolume()
                activePlayer.pause()
            },
            onChanged = {
                publishExtras()
                updateMediaButtons()
            },
            onFadeVolume = { vol ->
                fadeVolume = vol.coerceIn(0.05f, 1f)
                applyVolume()
            },
        )

        castAdapter = CastPlatform.createAdapter(this, player, castCallbacks)
        castAdapter.player.addListener(PlayerEvents())
        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                audioFx.bindSession(audioSessionId)
                publishExtras()
            }
        })
        sessionPlayer = TrackInfoPlayer(
            castAdapter.player,
            idleSkip = object : TrackInfoPlayer.IdleSkip {
                override fun shouldStart() = isIdleForSkip()
                override fun start() = startFromIdleSkip()
            },
            errorNavigation = object : TrackInfoPlayer.ErrorNavigation {
                override fun onQueueNavigation(direction: Int) {
                    cancelBadSourceSkip()
                    lastSkipDirection = if (direction < 0) -1 else 1
                }

                override fun canFallbackOnPrevious(): Boolean {
                    val working = lastWorkingStation ?: return false
                    return MediaIds.station(working.id) != activePlayer.currentMediaItem?.mediaId
                }

                override fun fallbackToPrevious(): Boolean =
                    returnToLastWorkingStation(autoSkip = false)

                override fun onRetryFromError() {
                    cancelBadSourceSkip()
                    reconnect.onUserResumed()
                    publishExtras()
                }
            },
        )

        val activityIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        bitmapLoader = FallbackArtworkBitmapLoader(
            this,
            androidx.media3.session.CacheBitmapLoader(
                androidx.media3.datasource.DataSourceBitmapLoader.Builder(this)
                    .setDataSourceFactory(dataSourceFactory)
                    .build(),
            ),
        )
        session = MediaLibrarySession.Builder(this, sessionPlayer, LibraryCallback())
            .setId("radio")
            .setSessionActivity(activityIntent)
            .setBitmapLoader(bitmapLoader)
            .build()
        setMediaNotificationProvider(
            object : DefaultMediaNotificationProvider(this) {
                override fun addNotificationActions(
                    mediaSession: MediaSession,
                    mediaButtons: ImmutableList<CommandButton>,
                    builder: NotificationCompat.Builder,
                    actionFactory: MediaNotification.ActionFactory,
                ): IntArray {
                    val actions = object : MediaNotification.ActionFactory by actionFactory {
                        override fun createNotificationDismissalIntent(mediaSession: MediaSession): PendingIntent =
                            actionFactory.createNotificationDismissalIntent(mediaSession)

                        override fun createCustomActionFromCustomCommandButton(
                            mediaSession: MediaSession,
                            customCommandButton: CommandButton,
                        ): NotificationCompat.Action {
                            if (customCommandButton.sessionCommand?.customAction != SessionKeys.CMD_OPEN_SLEEP_TIMER) {
                                return actionFactory.createCustomActionFromCustomCommandButton(mediaSession, customCommandButton)
                            }
                            return NotificationCompat.Action(
                                IconCompat.createWithResource(this@RadioService, sleepTimerIcon()),
                                sleepTimerLabel(),
                                sleepTimerIntent,
                            )
                        }
                    }
                    return super.addNotificationActions(mediaSession, mediaButtons, builder, actions)
                }

                override fun getNotificationContentTitle(metadata: MediaMetadata): CharSequence? =
                    if (metadata.mediaType == MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE) {
                        metadata.title?.takeIf { it.isNotBlank() } ?: metadata.displayTitle
                    } else {
                        metadata.title?.takeIf { it.isNotBlank() } ?: metadata.displayTitle ?: metadata.station
                    }

                override fun getNotificationContentText(metadata: MediaMetadata): CharSequence? {
                    if (metadata.mediaType == MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE) {
                        return metadata.albumTitle?.takeIf { it.isNotBlank() }
                            ?: metadata.subtitle?.takeIf { it.isNotBlank() }
                            ?: metadata.artist?.takeIf { it.isNotBlank() }
                    }
                    val title = metadata.title?.toString()?.trim()?.takeIf { it.isNotEmpty() }
                    val station = metadata.station?.toString()?.trim()
                    return if (title != null && !title.equals(station, ignoreCase = true)) {
                        listOfNotNull(metadata.artist?.takeIf { it.isNotBlank() }, metadata.albumTitle ?: metadata.station ?: metadata.subtitle).joinToString(" · ")
                    } else {
                        metadata.subtitle ?: metadata.artist?.takeIf { it.isNotBlank() }
                    }
                }
            }.also {
                it.setSmallIcon(R.drawable.ic_stat_radio)
            },
        )

        // Observe audio processing & network playback preferences.
        scope.launch {
            prefsRepo.playbackPrefs.collect { prefs ->
                val artworkToggled = prefs.trackArtwork != playbackPrefs.trackArtwork
                playbackPrefs = prefs
                if (artworkToggled) {
                    sessionPlayer.updateEnrichment(null)
                    enrichTrack()
                }
                applyAudioPrefs()
                if (enforceWifiOnly()) return@collect
                if (!prefs.wifiOnly && wifiOnlyBlocked) {
                    wifiOnlyBlocked = false
                    publishExtras()
                }
            }
        }

        scope.launch {
            prefsRepo.carPrefs.collect { prefs ->
                val layoutChanged = prefs.tiles != carPrefs.tiles
                val wheelStartChanged = prefs.wheelStart != carPrefs.wheelStart
                carPrefs = prefs
                if (layoutChanged) notifyCarPlaylistsChanged(root = true)
                if (wheelStartChanged) refreshPreloadedCarQueue()
            }
        }

        // The Favorites sort also orders the car's favorites, Collections and presets fallback.
        scope.launch {
            prefsRepo.favoritesPrefs.map { it.sort }.distinctUntilChanged().drop(1).collect {
                notifyCarHomeChanged()
                notifyCarPlaylistsChanged(root = false)
                refreshPreloadedCarQueue()
            }
        }

        // Keep the car's Presets / Playlists / Recents / Podcasts lists and the home-screen widget in sync.
        scope.launch {
            repo.favorites.drop(1).collect {
                carSearchCache.invalidateAll()
                notifyCarHomeChanged()
                notifyCarPlaylistsChanged(root = false)
                refreshPreloadedCarQueue()
                updateWidget()
            }
        }
        scope.launch {
            repo.recents.drop(1).collect {
                session?.notifyChildrenChanged(MediaIds.RECENTS, repo.recentsNow().size, null)
                notifyCarHomeChanged()
                notifyCarLibraryChanged()
                updateWidget()
            }
        }
        scope.launch {
            podcastsRepo.followedShows.drop(1).collect {
                carSearchCache.invalidateAll()
                notifyCarPodcastsChanged()
            }
        }
        scope.launch {
            podcastsRepo.recentProgress.drop(1).collect {
                notifyCarPodcastsChanged()
                notifyCarHomeChanged()
            }
        }
        // Heart state for the notification / lock-screen / car favorite button.
        scope.launch {
            repo.favoriteIds.collect {
                favoriteIds = it
                updateMediaButtons()
            }
        }
        registerNetworkCallback()
        carConnection.observeForever(carObserver)
        getSystemService<AudioManager>()?.registerAudioDeviceCallback(audioDeviceCallback, Handler(Looper.getMainLooper()))
        scope.launch {
            prefsRepo.resumeHeadset.collect { enabled ->
                headsetResumeEnabled = enabled
                if (!enabled) cancelHeadsetResume()
            }
        }
        updateMediaButtons()

        // Persist measured data usage and refresh the session counter every 30 s.
        scope.launch {
            while (true) {
                delay(USAGE_FLUSH_MS)
                flushUsage()
                if (activePlayer.isPlaying) publishExtras()
            }
        }

        // Keep on-device time-shift buffer metrics fresh while a non-seekable live stream plays.
        scope.launch {
            var lastCarCanRewind = false
            var lastCarBehindLive = false
            while (true) {
                delay(1_000L)
                if (activePlayer.isPlaying && !isCastingRemote && currentPodcast == null && timeShiftProcessor.snapshot().active) {
                    publishExtras()
                }
                val (canRewind, behindLive) = carTimeShiftButtons()
                if (canRewind != lastCarCanRewind || behindLive != lastCarBehindLive) {
                    lastCarCanRewind = canRewind
                    lastCarBehindLive = behindLive
                    updateMediaButtons()
                }
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    /** Swiping the app away keeps audio running; only an idle service shuts down. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!activePlayer.playWhenReady || activePlayer.mediaItemCount == 0) stopSelf()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (!localeChanges.hasChanged(newConfig)) return
        updateMediaButtons()
        syncCarErrorPresentation()
        updateWidget()
        scope.launch {
            notifyCarPlaylistsChanged(root = true)
            notifyCarPodcastsChanged()
            session?.notifyChildrenChanged(MediaIds.BROWSE, buildCarExploreChildren().size, null)
        }
    }

    private fun currentLocale(): Locale =
        resources.configuration.locales[0] ?: Locale.getDefault()

    override fun onDestroy() {
        // The service scope is about to be cancelled; persist usage & podcast progress on their own.
        val io = CoroutineScope(Dispatchers.IO)
        flushUsage(io)
        if (podcastProgressObserved) {
            currentPodcast?.let { ep ->
                val pos = activePlayer.currentPosition.coerceAtLeast(lastPodcastPositionMs)
                val dur = activePlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: lastPodcastDurationMs
                persistCurrentPodcastProgress(ep, pos, dur, completed = null, target = io)
            }
        }
        networkCallback?.let { getSystemService<ConnectivityManager>()?.unregisterNetworkCallback(it) }
        getSystemService<AudioManager>()?.unregisterAudioDeviceCallback(audioDeviceCallback)
        carConnection.removeObserver(carObserver)
        audioFx.release()
        castAdapter.release()
        scope.cancel()
        session?.release()
        session = null
        player.release()
        super.onDestroy()
    }

    // ---- network & failover helpers ---------------------------------------------------------

    private fun isDeviceOnline(): Boolean {
        val cm = getSystemService<ConnectivityManager>() ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun isOnUnmeteredWifi(): Boolean {
        val cm = getSystemService<ConnectivityManager>() ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) ||
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    /** Checks if Wi-Fi-only mode should pause playback on a metered cellular network. */
    private fun shouldBlockForWifiOnly(): Boolean =
        playbackPrefs.wifiOnly && !mobileDataOverrideOnce && isDeviceOnline() && !isOnUnmeteredWifi()

    private fun enforceWifiOnly(): Boolean {
        if (!player.playWhenReady || !shouldBlockForWifiOnly()) return false
        wifiOnlyBlocked = true
        player.pause()
        publishExtras()
        updateWidget()
        return true
    }

    /**
     * Resolves a fresh URL or next verified alternate feed when a retry cycle requests a URL refresh.
     */
    private suspend fun resolveNextRetryUrl(mediaId: String): String? {
        val stationId = MediaIds.stationId(mediaId) ?: return null
        val currentUrl = player.currentMediaItem?.localConfiguration?.uri?.toString()
        if (currentUrl != null) triedUrlsForCurrent += currentUrl

        val station = player.currentMediaItem?.toStation() ?: repo.localStation(stationId)
        if (station != null) {
            val ranked = alternateFeedsCache.getOrPut(station.id) {
                runCatching { repo.alternateFeedsFor(station) }.getOrDefault(emptyList())
            }
            // Feeds that worked before go first; ones that just failed go last.
            val health = runCatching { repo.streamHealth(station.id) }.getOrDefault(emptyList())
            val feeds = StreamUrlPreference.orderFeeds(ranked, health, System.currentTimeMillis())
            val failover = AlternateFeedSelector.nextFailoverFeed(currentUrl, feeds, triedUrlsForCurrent)
            if (failover != null) {
                triedUrlsForCurrent += failover.streamUrl
                logEvent("Failover", "Switching to alternate feed: ${failover.label} (${failover.qualityBadge})", station, failover.streamUrl)
                return failover.streamUrl
            }
        }
        val fresh = repo.fetchFreshUrl(stationId)
        logEvent(
            "Retry",
            if (fresh != null && fresh != currentUrl) "Using refreshed directory URL" else "Retrying the same URL",
            station,
            fresh ?: currentUrl,
        )
        return fresh
    }

    private fun cancelBadSourceSkip(clearPresentation: Boolean = true) {
        badSourceSkipJob?.cancel()
        badSourceSkipJob = null
        badSourceFailedIds.clear()
        badSourceAutoSkips = 0
        badSourceFailoverTriedForId = null
        pendingAutoSkipTargetId = null
        carBadSourceFailedMessage = null
        if (clearPresentation && ::sessionPlayer.isInitialized) {
            sessionPlayer.updateCarErrorPresentation(TrackInfoPlayer.CarErrorPresentation.None)
        }
    }

    private fun syncCarErrorPresentation() {
        if (!::sessionPlayer.isInitialized) return
        if (!isCarSessionActive() || isCastingRemote || currentPodcast != null) {
            sessionPlayer.updateCarErrorPresentation(TrackInfoPlayer.CarErrorPresentation.None)
            return
        }
        val next = when {
            badSourceSkipJob?.isActive == true -> TrackInfoPlayer.CarErrorPresentation.Recovering
            carBadSourceFailedMessage != null -> TrackInfoPlayer.CarErrorPresentation.FailedNonBlocking(
                if (isDeviceOnline()) getString(R.string.car_error_station_unavailable)
                else getString(R.string.car_error_no_internet),
            )
            reconnect.state.phase == RecoveryPhase.Reconnecting -> TrackInfoPlayer.CarErrorPresentation.Recovering
            reconnect.state.phase == RecoveryPhase.Failed -> TrackInfoPlayer.CarErrorPresentation.FailedNonBlocking(
                if (isDeviceOnline()) getString(R.string.car_error_station_unavailable)
                else getString(R.string.car_error_no_internet),
            )
            else -> TrackInfoPlayer.CarErrorPresentation.None
        }
        sessionPlayer.updateCarErrorPresentation(next)
    }

    private fun sendCarNotice(message: String) {
        if (!isCarSessionActive()) return
        session?.sendError(SessionError(SessionError.ERROR_IO, message))
    }

    private fun returnToLastWorkingStation(autoSkip: Boolean): Boolean {
        val working = lastWorkingStation ?: return false
        val workingId = MediaIds.station(working.id)
        if (activePlayer.currentMediaItem?.mediaId == workingId) return false
        val savedQueue = lastWorkingQueue
        val (items, index) = if (savedQueue != null && savedQueue.first.any { it.mediaId == workingId }) {
            val idx = savedQueue.first.indexOfFirst { it.mediaId == workingId }.coerceAtLeast(0)
            savedQueue.first to idx
        } else {
            listOf(working.toMediaItem(playable = true, resources = resources)) to 0
        }
        if (autoSkip) {
            pendingAutoSkipTargetId = workingId
        } else {
            cancelBadSourceSkip()
            lastSkipDirection = -1
        }
        reconnect.onStationChanged(workingId)
        activePlayer.setMediaItems(items, index, C.TIME_UNSET)
        activePlayer.prepare()
        activePlayer.play()
        return true
    }

    private fun handleCarBadSource(
        failedMediaId: String,
        failedStation: Station?,
        failedUrl: String?,
        kind: FailureKind,
    ) {
        carBadSourceFailedMessage = null
        badSourceSkipJob?.cancel()
        badSourceSkipJob = scope.launch(Dispatchers.Main) {
            if (failedStation != null) {
                scope.launch { repo.markFailedAttempt(failedStation, failed = true) }
            }
            // Try one fast alternate-feed or fresh-URL failover before skipping past the station.
            if (badSourceFailoverTriedForId != failedMediaId) {
                badSourceFailoverTriedForId = failedMediaId
                val fresh = runCatching {
                    withTimeoutOrNull(BAD_SOURCE_FAILOVER_TIMEOUT_MS) { resolveNextRetryUrl(failedMediaId) }
                }.getOrNull()
                if (activePlayer.currentMediaItem?.mediaId != failedMediaId || !activePlayer.playWhenReady) {
                    return@launch
                }
                if (!fresh.isNullOrBlank() && fresh != failedUrl) {
                    retryPlayback(failedMediaId, fresh)
                    return@launch
                }
            }
            if (activePlayer.currentMediaItem?.mediaId != failedMediaId || !activePlayer.playWhenReady) {
                return@launch
            }
            badSourceFailedIds += failedMediaId
            val count = activePlayer.mediaItemCount
            val queueIds = List(count) { activePlayer.getMediaItemAt(it).mediaId }
            val currentIndex = activePlayer.currentMediaItemIndex
            val target = BadSourceSkipPolicy.nextTarget(
                queueIds = queueIds,
                currentIndex = currentIndex,
                preferredDirection = lastSkipDirection,
                failedIds = badSourceFailedIds,
                skipsSoFar = badSourceAutoSkips,
                lastWorkingMediaId = lastWorkingStation?.let { MediaIds.station(it.id) },
            )
            val failedName = failedStation?.name ?: getString(R.string.shortcut_station_fallback)
            when (target) {
                is BadSourceSkipTarget.QueueIndex -> {
                    badSourceAutoSkips++
                    lastSkipDirection = target.nextDirection
                    val nextItem = activePlayer.getMediaItemAt(target.index)
                    val nextName = nextItem.mediaMetadata.station?.toString()
                        ?: nextItem.mediaMetadata.displayTitle?.toString()
                        ?: nextItem.mediaId
                    pendingAutoSkipTargetId = nextItem.mediaId
                    logEvent(
                        "Auto-skip",
                        "Skipped $failedName (${kind.name}); moving to $nextName",
                        failedStation,
                    )
                    sendCarNotice(
                        getString(
                            R.string.car_notice_skipped_unavailable,
                            failedStation?.displayName(resources) ?: failedName,
                        ),
                    )
                    activePlayer.seekToDefaultPosition(target.index)
                    activePlayer.prepare()
                    activePlayer.play()
                }
                BadSourceSkipTarget.ReturnToLastWorking -> {
                    val workingName = lastWorkingStation?.name ?: getString(R.string.car_previous_station_fallback)
                    logEvent(
                        "Auto-skip",
                        "Skipped $failedName (${kind.name}); returning to $workingName",
                        failedStation,
                    )
                    sendCarNotice(getString(R.string.car_notice_back_to_working, workingName))
                    if (!returnToLastWorkingStation(autoSkip = true)) {
                        markCarBadSourceGiveUp(failedStation, failedName, kind)
                    }
                }
                BadSourceSkipTarget.GiveUp -> {
                    markCarBadSourceGiveUp(failedStation, failedName, kind)
                }
            }
        }
        syncCarErrorPresentation()
    }

    private fun markCarBadSourceGiveUp(failedStation: Station?, failedName: String, kind: FailureKind) {
        val online = isDeviceOnline()
        val msg = if (online) {
            getString(R.string.car_notice_could_not_play_pick_another, failedName)
        } else {
            getString(R.string.car_notice_no_internet_retry)
        }
        carBadSourceFailedMessage = msg
        badSourceSkipJob = null
        logEvent("Auto-skip exhausted", "kind=${kind.name} online=$online · $msg", failedStation)
        syncCarErrorPresentation()
        sendCarNotice(msg)
        publishExtras()
        updateWidget()
    }

    private fun onRecoveryStateChanged(recovery: app.openradio.domain.RecoveryState) {
        if (recovery.phase == RecoveryPhase.Failed) {
            val station = activePlayer.currentMediaItem?.toStation()
            val kind = reconnect.lastKind ?: FailureKind.Other
            val online = isDeviceOnline()
            if (station != null && PlaybackErrorClassifier.shouldFlagStationFailed(kind, online)) {
                scope.launch { repo.markFailedAttempt(station, failed = true) }
            }
            logEvent(
                "Recovery failed",
                "kind=${kind.name} online=$online attempts=${recovery.attempt}/${recovery.maxAttempts}" +
                    (recovery.message?.let { " · $it" } ?: ""),
                station,
            )
            if (isCarSessionActive()) {
                val stationName = station?.displayName(resources) ?: getString(R.string.car_this_station_fallback)
                val notice = if (online) {
                    getString(R.string.car_notice_could_not_play_next_prev, stationName)
                } else {
                    getString(R.string.car_notice_no_internet_retry)
                }
                sendCarNotice(notice)
            }
        }
        syncCarErrorPresentation()
        publishExtras()
        updateWidget()
    }

    // ---- playback events --------------------------------------------------------------------

    private inner class PlayerEvents : Player.Listener {

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val id = mediaItem?.mediaId
            // retryPlayback() or logo update replaces the item in place; that is not a station change.
            if (id == currentStationId) return
            val isAutoSkipTransition = id != null && id == pendingAutoSkipTargetId
            pendingAutoSkipTargetId = null
            if (!isAutoSkipTransition) {
                cancelBadSourceSkip()
            }
            if (podcastProgressObserved) {
                currentPodcast?.let { outgoing ->
                    persistCurrentPodcastProgress(
                        episode = outgoing,
                        positionMs = lastPodcastPositionMs,
                        durationMs = lastPodcastDurationMs,
                        completed = null,
                    )
                }
            }
            podcastProgressJob?.cancel()
            podcastProgressJob = null
            podcastProgressObserved = false
            lastPodcastPositionMs = 0L
            lastPodcastDurationMs = 0L
            lastPodcastFailureKind = null
            lastPodcastHttpStatus = null
            currentStationId = id
            latestTrackPacket = null
            trackPacketUpdated = false
            artworkJob?.cancel()
            podcastArtworkJob?.cancel()
            cancelExternalNowPlayingPoller()
            restoreAudioFocusHandling()
            hasInBandTrackMetadata = false
            hadExtInfTrackMetadata = false
            lastExtInfSignature = null
            loggedMetadataSignatures.clear()
            loggedMetadataCount = 0
            sessionPlayer.updateEnrichment(null)
            sessionPlayer.updatePodcastArtwork(null)
            timeShiftProcessor.resetBuffer()
            if (id != wakeStationId) clearWakeRamp()
            cancelHeadsetResume()
            mobileDataOverrideOnce = false
            recordedStationId = null
            pausedAtElapsed = 0L
            triedUrlsForCurrent.clear()
            mediaItem?.localConfiguration?.uri?.toString()?.let { triedUrlsForCurrent += it }
            reconnect.onStationChanged(id)
            sleepTimer.onStationChanged()
            sessionBytes.set(0)
            stationSettingsJob?.cancel()
            stationEq = null
            applyAudioPrefs()
            setTrim(0, persist = null)

            val podcast = mediaItem?.toPodcastEpisode()
            currentPodcast = podcast
            if (podcast != null) {
                val art = mediaItem.mediaMetadata.artworkUri
                if (art != null && !ArtworkContentProvider.isDefaultLogoUri(art.toString())) {
                    podcastArtworkJob = scope.launch {
                        Futures.nonCancellationPropagating(bitmapLoader.loadBitmap(art)).await()
                        if (activePlayer.currentMediaItem?.mediaId == mediaItem.mediaId) {
                            sessionPlayer.updatePodcastArtwork(mediaItem.mediaId to art)
                        }
                    }
                }
                lastPodcastDurationMs = podcast.durationMs
                updateTimeShiftMode()
                updateMediaButtons()
                updateWidget()
                return
            }

            if (activePlayer.playbackParameters.speed != 1f) {
                activePlayer.setPlaybackSpeed(1f)
            }
            val stationId = id?.let(MediaIds::stationId)
            stationSettingsJob = stationId?.let {
                scope.launch {
                    setTrim(repo.volumeTrim(it), persist = null)
                    prefsRepo.stationEq(it).collect { preset ->
                        stationEq = preset
                        applyAudioPrefs()
                    }
                }
            }
            updateTimeShiftMode()
            updateMediaButtons()
            updateWidget()
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            updateTimeShiftMode()
            readHlsExtInfMetadata()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState != Player.STATE_IDLE) {
                carQueuePreloaded = false
            }
            if (playbackState == Player.STATE_READY) {
                updateTimeShiftMode()
                currentPodcast?.let {
                    podcastProgressObserved = true
                    lastPodcastPositionMs = activePlayer.currentPosition.coerceAtLeast(0L)
                    val dur = activePlayer.duration
                    if (dur != C.TIME_UNSET && dur > 0L) lastPodcastDurationMs = dur
                }
            } else if (playbackState == Player.STATE_ENDED) {
                currentPodcast?.let { ep ->
                    podcastProgressObserved = true
                    val dur = activePlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: lastPodcastDurationMs.coerceAtLeast(ep.durationMs)
                    lastPodcastPositionMs = dur
                    lastPodcastDurationMs = dur
                    persistCurrentPodcastProgress(ep, dur, dur, completed = true)
                    podcastProgressJob?.cancel()
                    podcastProgressJob = null
                }
            }
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            val ep = currentPodcast ?: return
            if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_SEEK_ADJUSTMENT) {
                podcastProgressObserved = true
                lastPodcastPositionMs = newPosition.positionMs.coerceAtLeast(0L)
                val dur = activePlayer.duration
                if (dur != C.TIME_UNSET && dur > 0L) lastPodcastDurationMs = dur
                persistCurrentPodcastProgress(ep, lastPodcastPositionMs, lastPodcastDurationMs, completed = false)
            }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            // Radio or a podcast started from any surface (app, widget, tile, Android Auto, media
            // button): stop a sleep sound outright rather than leave it paused by focus loss.
            if (isPlaying) container.sleepSounds.stop()
            val podcast = currentPodcast
            if (podcast != null) {
                if (!isPlaying) {
                    podcastProgressJob?.cancel()
                    podcastProgressJob = null
                    if (podcastProgressObserved) {
                        lastPodcastPositionMs = activePlayer.currentPosition.coerceAtLeast(0L)
                        val dur = activePlayer.duration
                        if (dur != C.TIME_UNSET && dur > 0L) lastPodcastDurationMs = dur
                        persistCurrentPodcastProgress(podcast, lastPodcastPositionMs, lastPodcastDurationMs, completed = null)
                    }
                    flushUsage()
                    updateWidget()
                    return
                }
                if (enforceWifiOnly()) return
                podcastProgressObserved = true
                wifiOnlyBlocked = false
                lastPodcastFailureKind = null
                lastPodcastHttpStatus = null
                if (player.audioSessionId > 0) {
                    audioFx.bindSession(player.audioSessionId)
                }
                podcastProgressJob?.cancel()
                podcastProgressJob = scope.launch {
                    while (true) {
                        val pos = activePlayer.currentPosition.coerceAtLeast(0L)
                        val dur = activePlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: lastPodcastDurationMs
                        lastPodcastPositionMs = pos
                        lastPodcastDurationMs = dur
                        persistCurrentPodcastProgress(podcast, pos, dur, completed = null)
                        delay(PODCAST_PROGRESS_SAVE_MS)
                    }
                }
                updateWidget()
                return
            }
            if (!isPlaying) {
                cancelExternalNowPlayingPoller()
                flushUsage()
                updateWidget()
                return
            }
            if (enforceWifiOnly()) return
            wifiOnlyBlocked = false
            if (wakeStationId != null && wakeStationId == activePlayer.currentMediaItem?.mediaId && wakeRamp == null) {
                wakeRamp = scope.launch {
                    for (step in 1..40) {
                        delay(750)
                        wakeVolume = 0.05f + 0.95f * step / 40
                        applyVolume()
                    }
                    clearWakeRamp()
                }
            }
            reconnect.onPlaybackStarted()
            cancelBadSourceSkip()
            if (player.audioSessionId > 0) {
                audioFx.bindSession(player.audioSessionId)
            }
            updateTimeShiftMode()
            val item = activePlayer.currentMediaItem ?: return
            val station = item.toStation() ?: return
            lastWorkingStation = station
            val count = activePlayer.mediaItemCount
            if (count > 0) {
                lastWorkingQueue = List(count) { activePlayer.getMediaItemAt(it) } to activePlayer.currentMediaItemIndex
            }
            readHlsExtInfMetadata()
            maybeStartExternalNowPlayingPoller(item, station)
            updateWidget()
            if (recordedStationId == item.mediaId) return
            recordedStationId = item.mediaId
            ShortcutPublisher.reportPlayed(this@RadioService, station)
            // Recents are written and any failedLastAttempt flag is cleared once audio actually starts.
            scope.launch {
                repo.recordPlayed(station)
                repo.recordUrlSuccess(station.id, station.streamUrl)
                repo.registerClick(station.id)
                // Warm alternate feeds in the background for seamless failover if needed later.
                if (station.id !in alternateFeedsCache) {
                    alternateFeedsCache[station.id] = runCatching { repo.alternateFeedsFor(station) }.getOrDefault(emptyList())
                }
            }
        }

        override fun onEvents(player: Player, events: Player.Events) {
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) && player.isPlaying) {
                val item = player.currentMediaItem
                val station = item?.toStation()
                if (item != null && station != null) maybeStartExternalNowPlayingPoller(item, station)
            }
            if (events.contains(Player.EVENT_MEDIA_METADATA_CHANGED) || trackPacketUpdated) {
                trackPacketUpdated = false
                onTrackMetadataUpdated()
            }
        }

        override fun onMetadata(metadata: Metadata) {
            val item = activePlayer.currentMediaItem ?: return
            val mediaId = item.mediaId
            if (MediaIds.isPodcast(mediaId)) return
            val station = item.toStation()
            logTimedMetadata(metadata)

            var icy: IcyInfo? = null
            var id3Title: String? = null
            var id3Artist: String? = null
            var hasId3TitleFrame = false
            var hasId3TrackFrame = false
            var hasApic = false
            var apicBytes: ByteArray? = null
            val customId3Frames = ArrayList<RawId3Frame>()
            for (i in 0 until metadata.length()) {
                when (val entry = metadata.get(i)) {
                    is IcyInfo -> icy = entry
                    is TextInformationFrame -> when (entry.id) {
                        "TIT2", "TT2" -> {
                            hasId3TitleFrame = true
                            hasId3TrackFrame = true
                            id3Title = entry.values.firstOrNull()
                        }
                        "TPE1", "TP1" -> {
                            hasId3TrackFrame = true
                            id3Artist = entry.values.firstOrNull()
                        }
                        "TXXX" -> customId3Frames += RawId3Frame.Txxx(entry.description, entry.values)
                    }
                    is PrivFrame -> customId3Frames += RawId3Frame.Priv(entry.owner, entry.privateData)
                    is ApicFrame -> {
                        hasApic = true
                        // Prefer the front cover; skip covers too large to send to controllers.
                        val usable = entry.pictureData.size in 1..MAX_EMBEDDED_ART_BYTES
                        if (usable && (apicBytes == null || entry.pictureType == MediaMetadata.PICTURE_TYPE_FRONT_COVER)) {
                            apicBytes = entry.pictureData
                        }
                    }
                }
            }
            if (icy != null) {
                hasInBandTrackMetadata = true
                cancelExternalNowPlayingPoller()
                val url = icy.url?.trim()?.takeIf(::isHttpImageUrl)
                latestTrackPacket = TrackPacket(
                    mediaId = mediaId,
                    title = icy.title,
                    artist = null,
                    streamArtUrl = url,
                    hasEmbeddedArt = false,
                )
                trackPacketUpdated = true
                return
            }
            val parsedCustom = HlsMetadataParser.parseId3Frames(customId3Frames, station?.name)
            if (parsedCustom != null) {
                hasInBandTrackMetadata = true
                cancelExternalNowPlayingPoller()
                val resolvedTrack = parsedCustom.track
                val effectiveArtist = if (resolvedTrack == null || parsedCustom.isProgramme) {
                    resolvedTrack?.artist
                } else {
                    resolvedTrack.artist ?: id3Artist?.trim()?.takeIf { it.isNotEmpty() }
                }
                latestTrackPacket = TrackPacket(
                    mediaId = mediaId,
                    title = resolvedTrack?.title,
                    artist = effectiveArtist,
                    streamArtUrl = parsedCustom.artworkUrl,
                    hasEmbeddedArt = resolvedTrack != null && apicBytes != null && parsedCustom.artworkUrl == null,
                    preParsed = true,
                    embeddedArt = apicBytes.takeIf { resolvedTrack != null && parsedCustom.artworkUrl == null },
                )
                trackPacketUpdated = true
                return
            }
            if (hasId3TrackFrame || hasApic) {
                val prev = latestTrackPacket?.takeIf { it.mediaId == mediaId }
                if (hasId3TitleFrame) {
                    hasInBandTrackMetadata = true
                    cancelExternalNowPlayingPoller()
                } else if (!hasInBandTrackMetadata || prev?.title.isNullOrBlank()) {
                    return
                }
                val effectiveTitle = if (hasId3TitleFrame) id3Title else prev?.title
                // A new TIT2 starts a new track, so an absent TPE1/APIC clears any previous artist/cover.
                val effectiveArtist = if (hasId3TitleFrame) id3Artist else (id3Artist ?: prev?.artist)
                val effectiveArt = if (hasId3TitleFrame) apicBytes else (apicBytes ?: prev?.embeddedArt)
                latestTrackPacket = TrackPacket(
                    mediaId = mediaId,
                    title = effectiveTitle,
                    artist = effectiveArtist,
                    streamArtUrl = prev?.streamArtUrl?.takeUnless { hasId3TitleFrame || apicBytes != null },
                    hasEmbeddedArt = effectiveArt != null,
                    preParsed = !hasId3TitleFrame && prev?.preParsed == true,
                    embeddedArt = effectiveArt,
                )
                trackPacketUpdated = true
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            cancelHeadsetResume()
            val podcast = currentPodcast
            if (!playWhenReady) {
                restoreAudioFocusHandling()
                if (wakeStationId != null) clearWakeRamp()
                resumeAfterDisconnect = headsetResumeEnabled &&
                    reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY &&
                    carConnection.value == CarConnection.CONNECTION_TYPE_NOT_CONNECTED
                pausedAtElapsed = SystemClock.elapsedRealtime()
                if (podcast != null) {
                    podcastProgressJob?.cancel()
                    podcastProgressJob = null
                    if (podcastProgressObserved) {
                        lastPodcastPositionMs = player.currentPosition.coerceAtLeast(0L)
                        val dur = player.duration
                        if (dur != C.TIME_UNSET && dur > 0L) lastPodcastDurationMs = dur
                        persistCurrentPodcastProgress(podcast, lastPodcastPositionMs, lastPodcastDurationMs, completed = null)
                    }
                } else {
                    reconnect.onUserPaused()
                    cancelBadSourceSkip()
                }
                updateWidget()
                return
            }
            if (enforceWifiOnly()) return
            carQueuePreloaded = false
            wifiOnlyBlocked = false
            if (podcast != null) {
                lastPodcastFailureKind = null
                lastPodcastHttpStatus = null
                publishExtras()
                if (player.playerError != null) player.prepare()
                updateWidget()
                return
            }
            cancelBadSourceSkip()
            reconnect.onUserResumed()
            publishExtras()
            val pauseDuration = if (pausedAtElapsed != 0L) SystemClock.elapsedRealtime() - pausedAtElapsed else 0L
            pausedAtElapsed = 0L
            when {
                player.playerError != null -> player.prepare()
                pauseDuration > 0L && timeShiftProcessor.snapshot().active && pauseDuration <= MAX_PAUSE_TIMESHIFT_MS -> {
                    if (pauseDuration >= 1_000L) {
                        timeShiftProcessor.addPausedDriftMs(pauseDuration)
                        publishExtras()
                    }
                }
                pauseDuration > STALE_PAUSE_MS -> {
                    timeShiftProcessor.resetBuffer()
                    jumpToLive()
                    publishExtras()
                }
            }
            updateWidget()
        }

        override fun onPlayerError(error: PlaybackException) {
            val item = player.currentMediaItem ?: return
            if (!player.playWhenReady) return // user paused: nothing to recover
            val online = isDeviceOnline()
            val kind = if (!online) FailureKind.Network else classifyPlaybackError(error.errorCode)
            if (MediaIds.isPodcast(item.mediaId)) {
                val httpCode = findHttpStatusCode(error)
                lastPodcastFailureKind = kind
                lastPodcastHttpStatus = httpCode
                logEvent(
                    "Podcast error",
                    "${error.errorCodeName} kind=${kind.name} http=${httpCode ?: 0} online=$online" +
                        (error.message?.let { " · $it" } ?: ""),
                    station = null,
                    url = item.localConfiguration?.uri?.toString(),
                )
                publishExtras()
                updateWidget()
                return
            }
            logEvent(
                "Playback error",
                "${error.errorCodeName} kind=${kind.name} online=$online" + (error.message?.let { " · $it" } ?: ""),
                item.toStation(),
            )
            val failedUrl = item.localConfiguration?.uri?.toString()
            val failedStation = MediaIds.stationId(item.mediaId)
            // Offline errors say nothing about the URL itself.
            if (online && failedUrl != null && failedStation != null) {
                scope.launch { repo.recordUrlFailure(failedStation, failedUrl) }
            }
            val badSourceCtx = BadSourceContext(
                isCarSession = isCarSessionActive(),
                autoSkipEnabled = carPrefs.autoSkipBroken,
                isPodcast = false,
                isCastingRemote = isCastingRemote,
                isDeviceOnline = online,
                hasStartedPlaying = recordedStationId == item.mediaId,
                failureKind = kind,
            )
            if (BadSourceSkipPolicy.shouldAutoSkip(badSourceCtx)) {
                handleCarBadSource(item.mediaId, item.toStation(), failedUrl, kind)
                publishExtras()
                updateWidget()
                return
            }
            reconnect.onPlaybackError(
                stationId = item.mediaId,
                kind = kind,
                currentUrl = failedUrl,
            )
            syncCarErrorPresentation()
            publishExtras()
            updateWidget()
        }
    }

    private fun isCurrentItemNativelySeekableLive(): Boolean {
        val item = player.currentMediaItem ?: return false
        if (MediaIds.isPodcast(item.mediaId)) return false
        val tl = player.currentTimeline
        if (tl.isEmpty) return false
        val w = tl.getWindow(player.currentMediaItemIndex, Timeline.Window())
        val win = PlaybackConnection.seekableLiveWindowMs(w.durationMs, w.defaultPositionMs)
        return player.isCurrentMediaItemLive && player.isCurrentMediaItemSeekable && win > 0L
    }

    private fun updateTimeShiftMode() {
        val item = player.currentMediaItem
        val enable = item != null && !MediaIds.isPodcast(item.mediaId) && !isCurrentItemNativelySeekableLive()
        timeShiftProcessor.setEnabled(enable)
        publishExtras()
    }

    private fun persistCurrentPodcastProgress(
        episode: PodcastEpisodePlayback? = currentPodcast,
        positionMs: Long = player.currentPosition,
        durationMs: Long = player.duration,
        completed: Boolean? = null,
        target: CoroutineScope = scope,
    ) {
        val ep = episode ?: return
        val safePos = positionMs.coerceAtLeast(0L)
        val resolvedDur = when {
            durationMs != C.TIME_UNSET && durationMs > 0L -> durationMs
            ep.durationMs > 0L -> ep.durationMs
            else -> 0L
        }
        val isDone = completed ?: (resolvedDur > 0L && safePos >= (resolvedDur - 5_000L).coerceAtLeast(1L))
        val repo = podcastsRepo
        target.launch {
            runCatching {
                repo.saveProgress(
                    episode = ep,
                    positionMs = if (isDone && resolvedDur > 0L) resolvedDur else safePos,
                    durationMs = resolvedDur,
                    completed = isDone,
                )
            }
        }
    }

    private fun cancelExternalNowPlayingPoller() {
        externalNowPlayingJob?.cancel()
        externalNowPlayingJob = null
    }

    /**
     * Temporarily disables ExoPlayer's automatic pause-on-focus-loss while a user-invoked song
     * recognizer (Shazam, SoundHound, Google Song Search) listens to the active live radio stream.
     * Passing the identical [radioAudioAttributes] avoids recreating the underlying AudioTrack.
     */
    private fun beginSongIdentifyFocusWindow() {
        if (!::player.isInitialized || isCastingRemote || currentPodcast != null || !player.playWhenReady) {
            return
        }
        songIdentifyFocusJob?.cancel()
        if (!songIdentifyFocusRelaxed) {
            songIdentifyFocusRelaxed = true
            player.setAudioAttributes(radioAudioAttributes, /* handleAudioFocus = */ false)
        }
        songIdentifyFocusJob = scope.launch {
            delay(SONG_IDENTIFY_FOCUS_GRACE_MS)
            restoreAudioFocusHandling()
        }
    }

    private fun restoreAudioFocusHandling() {
        songIdentifyFocusJob?.cancel()
        songIdentifyFocusJob = null
        if (songIdentifyFocusRelaxed && ::player.isInitialized) {
            songIdentifyFocusRelaxed = false
            player.setAudioAttributes(radioAudioAttributes, /* handleAudioFocus = */ true)
        }
    }

    private fun logTimedMetadata(metadata: Metadata) {
        if (loggedMetadataCount >= MAX_METADATA_LOGS_PER_STATION) return
        val parts = ArrayList<String>(metadata.length())
        for (i in 0 until metadata.length()) {
            when (val entry = metadata.get(i)) {
                is IcyInfo -> parts += "ICY(title=${entry.title.orEmpty()}, url=${entry.url.orEmpty()})"
                is TextInformationFrame -> {
                    val desc = entry.description?.takeIf { it.isNotBlank() }?.let { "[$it]" }.orEmpty()
                    parts += "${entry.id}$desc=${entry.values.joinToString("/")}"
                }
                is PrivFrame -> TimedMetadataSummary.formatPriv(entry.owner, entry.privateData)?.let(parts::add)
                is EventMessage -> {
                    val payload = entry.messageData.toString(Charsets.UTF_8)
                        .replace(Regex("[\\u0000-\\u001F]+"), " ")
                        .trim()
                    parts += "EMSG(${entry.schemeIdUri})=$payload"
                }
                is VorbisComment -> parts += "VORBIS(${entry.key})=${entry.value}"
                is ApicFrame -> parts += "APIC(${entry.mimeType}, ${entry.pictureData.size}B)"
                else -> parts += entry.javaClass.simpleName
            }
        }
        val summary = TimedMetadataSummary.format(parts) ?: return
        if (!loggedMetadataSignatures.add(summary)) return
        loggedMetadataCount++
        logEvent("Timed metadata", summary)
    }

    private fun readHlsExtInfMetadata() {
        if (isCastingRemote || hasInBandTrackMetadata) return
        val item = activePlayer.currentMediaItem ?: return
        if (MediaIds.isPodcast(item.mediaId)) return
        val station = item.toStation() ?: return
        val manifest = player.currentManifest as? HlsManifest ?: return
        val segments = manifest.mediaPlaylist.segments
        if (segments.isEmpty()) return
        val posUs = player.currentPosition.coerceAtLeast(0L) * 1_000L
        val activeSegment = segments.lastOrNull { it.relativeStartTimeUs <= posUs } ?: segments.last()
        val rawTitle = activeSegment.title
        if (rawTitle == lastExtInfSignature) return
        lastExtInfSignature = rawTitle
        when (val outcome = HlsMetadataParser.parseExtInf(rawTitle, station.name)) {
            is ExtInfOutcome.Resolved -> {
                hadExtInfTrackMetadata = true
                cancelExternalNowPlayingPoller()
                val summary = TimedMetadataSummary.format(listOf("EXTINF=$rawTitle"))
                if (summary != null && loggedMetadataCount < MAX_METADATA_LOGS_PER_STATION && loggedMetadataSignatures.add(summary)) {
                    loggedMetadataCount++
                    logEvent("Timed metadata", summary, station = station)
                }
                applyResolvedNowPlaying(item.mediaId, outcome.result)
            }
            ExtInfOutcome.Empty -> {
                if (hadExtInfTrackMetadata) {
                    applyResolvedNowPlaying(item.mediaId, NowPlayingResult(track = null, source = "HLS #EXTINF"))
                }
            }
            ExtInfOutcome.Ignored -> Unit
        }
    }

    private fun maybeStartExternalNowPlayingPoller(item: MediaItem, station: Station) {
        if (hasInBandTrackMetadata || hadExtInfTrackMetadata) return
        if (externalNowPlayingJob?.isActive == true) return
        val endpoint = nowPlayingClient.resolveEndpoint(station) ?: return
        val mediaId = item.mediaId
        val initialDelay = nowPlayingClient.initialDelayOverrideMs ?: when (endpoint) {
            is ExternalNowPlayingEndpoint.IcecastStatus -> EXTERNAL_ICECAST_GRACE_MS
            else -> EXTERNAL_STATION_GRACE_MS
        }
        val pollInterval = nowPlayingClient.pollIntervalOverrideMs ?: EXTERNAL_NOW_PLAYING_POLL_MS
        externalNowPlayingJob = scope.launch {
            if (initialDelay > 0L) delay(initialDelay)
            var loggedSource = false
            while (true) {
                if (activePlayer.currentMediaItem?.mediaId != mediaId ||
                    !activePlayer.isPlaying ||
                    hasInBandTrackMetadata ||
                    hadExtInfTrackMetadata
                ) {
                    return@launch
                }
                if (isDeviceOnline()) {
                    when (val outcome = nowPlayingClient.fetch(endpoint, station.name)) {
                        is NowPlayingClient.FetchOutcome.Available -> {
                            if (activePlayer.currentMediaItem?.mediaId != mediaId ||
                                hasInBandTrackMetadata ||
                                hadExtInfTrackMetadata
                            ) {
                                return@launch
                            }
                            if (!loggedSource) {
                                loggedSource = true
                                logEvent(
                                    "External now-playing",
                                    "source=${outcome.result.source}",
                                    station = station,
                                )
                            }
                            applyResolvedNowPlaying(mediaId, outcome.result)
                        }
                        NowPlayingClient.FetchOutcome.Unsupported -> return@launch
                        NowPlayingClient.FetchOutcome.TransientError -> Unit
                    }
                }
                delay(pollInterval)
            }
        }
    }

    private fun applyResolvedNowPlaying(mediaId: String, result: NowPlayingResult) {
        val nextPacket = TrackPacket(
            mediaId = mediaId,
            title = result.track?.title,
            artist = result.track?.artist,
            streamArtUrl = result.artworkUrl,
            hasEmbeddedArt = false,
            preParsed = true,
        )
        if (latestTrackPacket == nextPacket) return
        latestTrackPacket = nextPacket
        onTrackMetadataUpdated()
    }

    private fun currentTrack(): app.openradio.domain.TrackInfo? {
        val item = activePlayer.currentMediaItem ?: return null
        val station = item.toStation() ?: return null
        val packet = latestTrackPacket?.takeIf { it.mediaId == item.mediaId }
        if (packet != null && packet.preParsed) {
            return packet.title?.let { app.openradio.domain.TrackInfo(it, packet.artist) }
        }
        val titleField = if (packet != null) packet.title else activePlayer.mediaMetadata.title?.toString()
        val artistField = if (packet != null) packet.artist else activePlayer.mediaMetadata.artist?.toString()
        return TrackInfoParser.parse(titleField, artistField, station.name)
    }

    private fun onTrackMetadataUpdated() {
        val item = activePlayer.currentMediaItem ?: return
        val station = item.toStation() ?: return
        val track = currentTrack()
        if (track != null) {
            scope.launch { repo.recordOnAir(station, track.display) }
            sleepTimer.onTrackTitle(track.display)
        }
        enrichTrack()
        if (isCastingRemote) castAdapter.refreshTrackMetadata()
        updateWidget()
    }

    /**
     * Splits the current stream title into artist and song for the session, and adds cover art:
     * a `StreamUrl` image sent by the station, else (when enabled) an iTunes Search API match.
     */
    private fun enrichTrack() {
        val item = activePlayer.currentMediaItem
        val mediaId = item?.mediaId
        val station = item?.toStation()
        val meta = activePlayer.mediaMetadata
        val rawTitle = meta.title?.toString()?.trim().orEmpty()
        val rawArtist = meta.artist?.toString()?.trim().orEmpty()
        if (station == null) {
            artworkJob?.cancel()
            sessionPlayer.updateEnrichment(null)
            return
        }
        val packet = latestTrackPacket?.takeIf { it.mediaId == mediaId }
        val track = currentTrack()
        val clearEmbedded = packet != null && !packet.hasEmbeddedArt
        if (track == null) {
            artworkJob?.cancel()
            // Explicitly clear blank / station-name titles and any stale artist or APIC cover.
            val hasStaleMetadata = meta.title != null || meta.artist != null || meta.artworkData != null
            sessionPlayer.updateEnrichment(
                if (hasStaleMetadata) {
                    TrackInfoPlayer.Enrichment(
                        mediaId = mediaId,
                        rawTitle = rawTitle,
                        rawArtist = rawArtist,
                        track = null,
                        artworkUri = null,
                        clearEmbeddedArtwork = true,
                    )
                } else {
                    null
                },
            )
            return
        }
        val streamArt = packet?.streamArtUrl?.toUri()
        val embeddedArt = packet?.embeddedArt?.takeIf { packet.hasEmbeddedArt }
        val current = sessionPlayer.enrichment
        if (current != null &&
            current.mediaId == mediaId &&
            current.rawTitle == rawTitle &&
            current.rawArtist == rawArtist &&
            current.track == track &&
            current.clearEmbeddedArtwork == clearEmbedded &&
            current.embeddedArtwork.contentEquals(embeddedArt) &&
            enrichedStreamArtwork == streamArt
        ) return
        enrichedStreamArtwork = streamArt
        artworkJob?.cancel()
        sessionPlayer.updateEnrichment(
            TrackInfoPlayer.Enrichment(
                mediaId = mediaId,
                rawTitle = rawTitle,
                rawArtist = rawArtist,
                track = track,
                artworkUri = streamArt,
                clearEmbeddedArtwork = clearEmbedded,
                embeddedArtwork = embeddedArt,
            ),
        )
        val hasCurrentEmbeddedArt = (meta.artworkData != null || embeddedArt != null) && !clearEmbedded
        if (streamArt != null || !playbackPrefs.trackArtwork || !track.isSong || hasCurrentEmbeddedArt) return
        artworkJob = scope.launch {
            // Confirm persisted preference on cold start before making any network request.
            if (!prefsRepo.playbackPrefs.first().trackArtwork) return@launch
            val country = java.util.Locale.getDefault().country
            when (val result = artworkClient.lookup(track, country)) {
                is ArtworkLookup.Found -> {
                    val nowMeta = activePlayer.mediaMetadata
                    if (!playbackPrefs.trackArtwork ||
                        activePlayer.currentMediaItem?.mediaId != mediaId ||
                        nowMeta.title?.toString()?.trim().orEmpty() != rawTitle ||
                        nowMeta.artist?.toString()?.trim().orEmpty() != rawArtist ||
                        currentTrack() != track
                    ) return@launch
                    sessionPlayer.updateEnrichment(
                        TrackInfoPlayer.Enrichment(
                            mediaId = mediaId,
                            rawTitle = rawTitle,
                            rawArtist = rawArtist,
                            track = track,
                            artworkUri = result.url.toUri(),
                            clearEmbeddedArtwork = clearEmbedded,
                        ),
                    )
                    if (isCastingRemote) castAdapter.refreshTrackMetadata()
                }
                is ArtworkLookup.NoMatch, is ArtworkLookup.Failed -> {
                    if (playbackPrefs.trackArtwork) {
                        recordArtworkMiss(station, track, result)
                    }
                }
            }
        }
    }

    private fun recordArtworkMiss(station: Station, track: app.openradio.domain.TrackInfo, result: ArtworkLookup) {
        val (kind, detail) = formatArtworkMissDetail(track, result) ?: return
        val key = "${station.id}|${track.display.lowercase()}|$kind"
        if (loggedArtworkMissKeys.containsKey(key)) return
        loggedArtworkMissKeys[key] = Unit
        logEvent("artwork_miss", detail, station = station)
    }

    private var lastNotifiedCollections: Set<String> = emptySet()

    private suspend fun notifyCarHomeChanged() {
        val s = session ?: return
        s.notifyChildrenChanged(MediaIds.PRESETS, buildCarHomeChildren().size, null)
    }

    private suspend fun notifyCarLibraryChanged() {
        val s = session ?: return
        s.notifyChildrenChanged(MediaIds.PLAYLISTS, buildCarLibraryChildren(carPrefs.tiles).size, null)
    }

    private suspend fun notifyCarPodcastsChanged() {
        val s = session ?: return
        val inProgressCount = podcastsRepo.recentProgress.first()
            .count { !it.completed && it.positionMs > 0L }
            .coerceAtMost(5)
        val followedCount = podcastsRepo.followedShows.first().size
        val followedKeys = podcastsRepo.followedKeys.first()
        val cachedTopCount = podcastsRepo.cachedTop50()?.data
            ?.count { !podcastsRepo.isFollowedKey(it.feedUrl, followedKeys) }
            ?.coerceAtMost(12) ?: 0
        s.notifyChildrenChanged(MediaIds.PODCASTS, inProgressCount + followedCount + cachedTopCount, null)
    }

    private suspend fun notifyCarPlaylistsChanged(root: Boolean) {
        val s = session ?: return
        val favorites = favoritesNow()
        if (root) {
            s.notifyChildrenChanged(MediaIds.ROOT, 4, null)
            notifyCarHomeChanged()
        }
        val names = CarPlaylists.collectionNames(favorites)
        val recentsCount = repo.recentsNow().size
        val libraryCount = (if (favorites.isEmpty()) 0 else names.size + 1) + recentsCount
        s.notifyChildrenChanged(MediaIds.PLAYLISTS, libraryCount, null)
        s.notifyChildrenChanged(MediaIds.ALL_FAVORITES, favorites.size, null)
        (names + lastNotifiedCollections).distinct().forEach { name ->
            s.notifyChildrenChanged(MediaIds.playlist(name), CarPlaylists.collection(favorites, name).size, null)
        }
        lastNotifiedCollections = names.toSet()
    }

    /** After a long pause the buffered audio is stale; rejoin the live edge. */
    private fun jumpToLive() {
        if (activePlayer.isCurrentMediaItemSeekable) {
            activePlayer.seekToDefaultPosition()
        } else {
            activePlayer.stop()
            activePlayer.prepare()
        }
    }

    private fun retryPlayback(stationId: String, newUrl: String?) {
        val item = activePlayer.currentMediaItem ?: return
        if (item.mediaId != stationId || MediaIds.stationId(item.mediaId) == null) return
        if (!activePlayer.playWhenReady) return
        if (newUrl != null) {
            val builder = item.buildUpon().setUri(newUrl)
            if (newUrl.contains(".m3u8", ignoreCase = true)) {
                builder.setMimeType(MimeTypes.APPLICATION_M3U8)
            }
            activePlayer.replaceMediaItem(activePlayer.currentMediaItemIndex, builder.build())
            MediaIds.stationId(item.mediaId)?.let { scope.launch { repo.rememberStreamUrl(it, newUrl) } }
        }
        activePlayer.seekToDefaultPosition()
        activePlayer.prepare()
    }

    private fun publishExtras() {
        val s = session ?: return
        val recovery = reconnect.state
        val failedMsg = carBadSourceFailedMessage
        val effectivePhase = if (failedMsg != null) RecoveryPhase.Failed else recovery.phase
        val effectiveMessage = failedMsg ?: recovery.message
        val online = isDeviceOnline()
        val ts = timeShiftProcessor.snapshot()
        val extras = Bundle().apply {
            putString(SessionKeys.EXTRA_RECOVERY, effectivePhase.name)
            putInt(SessionKeys.EXTRA_ATTEMPT, recovery.attempt)
            putInt(SessionKeys.EXTRA_MAX_ATTEMPTS, recovery.maxAttempts)
            putString(SessionKeys.EXTRA_MESSAGE, effectiveMessage)
            putLong(SessionKeys.EXTRA_SLEEP_ENDS_AT, sleepTimer.endsAtMs ?: 0L)
            val failureKind = if (currentPodcast != null) lastPodcastFailureKind else reconnect.lastKind
            failureKind?.let { putString(SessionKeys.EXTRA_FAILURE_KIND, it.name) }
            if (currentPodcast != null && lastPodcastHttpStatus != null) {
                putInt(SessionKeys.EXTRA_HTTP_STATUS_CODE, lastPodcastHttpStatus!!)
            }
            putBoolean(SessionKeys.EXTRA_DEVICE_ONLINE, online)
            putBoolean(SessionKeys.EXTRA_WIFI_BLOCKED, wifiOnlyBlocked)
            putInt(SessionKeys.EXTRA_AUDIO_SESSION_ID, player.audioSessionId)
            putBoolean(SessionKeys.EXTRA_SLEEP_END_OF_TRACK, sleepTimer.endOfTrack)
            putInt(SessionKeys.EXTRA_VOLUME_TRIM_DB, trimDb)
            putLong(SessionKeys.EXTRA_SESSION_BYTES, sessionBytes.get())
            putBoolean(SessionKeys.EXTRA_TIMESHIFT_ACTIVE, ts.active)
            putLong(SessionKeys.EXTRA_TIMESHIFT_BUFFERED_MS, ts.bufferedMs)
            putLong(SessionKeys.EXTRA_TIMESHIFT_BEHIND_MS, ts.behindLiveMs)
            putLong(SessionKeys.EXTRA_TIMESHIFT_CAPACITY_MS, ts.capacityMs)
            putBoolean(SessionKeys.EXTRA_CAST_SUPPORTED, castAdapter.isCastSupported)
            putBoolean(SessionKeys.EXTRA_CAST_REMOTE, isCastingRemote)
            putString(SessionKeys.EXTRA_CAST_DEVICE_NAME, castDeviceName)
            castError?.let { putCastError(it) }
        }
        s.setSessionExtras(extras)
    }

    private fun findHttpStatusCode(error: Throwable?): Int? {
        var cur: Throwable? = error
        repeat(8) {
            if (cur == null) return null
            if (cur is HttpDataSource.InvalidResponseCodeException) return cur.responseCode
            cur = cur.cause
        }
        return null
    }

    // ---- volume trim, media buttons & error log ---------------------------------------------

    /** Adds bytes streamed since the last flush to this month's mobile or Wi-Fi total. */
    private fun flushUsage(target: CoroutineScope = scope) {
        val bytes = pendingBytes.getAndSet(0)
        if (bytes <= 0) return
        val wifi = isOnUnmeteredWifi()
        val usage = container.usage
        target.launch {
            runCatching { usage.add(mobileBytes = if (wifi) 0 else bytes, wifiBytes = if (wifi) bytes else 0) }
        }
    }

    private fun applyVolume() {
        player.volume = (VolumeTrim.attenuationFactor(trimDb) * fadeVolume * wakeVolume).coerceIn(0f, 1f)
    }

    /** Applies [db] to the live player; when [persist] is set, also stores it for that station. */
    private fun setTrim(db: Int, persist: Station?) {
        trimDb = VolumeTrim.clamp(db)
        audioFx.setBoostMillibels(VolumeTrim.boostMillibels(trimDb))
        applyVolume()
        publishExtras()
        if (persist != null) {
            val savedTrim = trimDb
            scope.launch { repo.setVolumeTrim(persist, savedTrim) }
        }
    }

    /**
     * Media buttons for phone notifications/lock screen and tailored car-safe custom actions for
     * Android Auto controllers (Favorite Heart, -30s Rewind, Go Live, Surprise Me, Podcast Speed).
     */
    private fun isCarController(
        controller: MediaSession.ControllerInfo,
        mediaSession: MediaSession? = session,
    ): Boolean =
        mediaSession?.let { it.isAutoCompanionController(controller) || it.isAutomotiveController(controller) } == true

    private fun buildPhoneMediaButtons(): List<CommandButton> {
        val buttons = mutableListOf<CommandButton>()
        val isPodcast = MediaIds.isPodcast(activePlayer.currentMediaItem?.mediaId)
        val station = if (isPodcast) null else activePlayer.currentMediaItem?.toStation()
        if (station != null) {
            val fav = station.id in favoriteIds
            buttons += CommandButton.Builder(if (fav) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
                .setDisplayName(
                    getString(if (fav) R.string.favorites_remove_from_favorites else R.string.media_action_add_favorite),
                )
                .setSessionCommand(SessionCommand(SessionKeys.CMD_TOGGLE_FAVORITE, Bundle.EMPTY))
                // Keep overflow slots so Media3's platform MediaSessionCompat never masks out
                // ACTION_SKIP_TO_PREVIOUS / ACTION_SKIP_TO_NEXT for Android Auto or Bluetooth.
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .build()
        }
        buttons += CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setCustomIconResId(sleepTimerIcon())
            .setDisplayName(sleepTimerLabel())
            .setSessionCommand(SessionCommand(SessionKeys.CMD_OPEN_SLEEP_TIMER, Bundle.EMPTY))
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build()
        return buttons
    }

    private fun carTimeShiftButtons(): Pair<Boolean, Boolean> {
        if (isCastingRemote || currentPodcast != null) return false to false
        if (isCurrentItemNativelySeekableLive()) {
            val window = player.currentTimeline.getWindow(player.currentMediaItemIndex, Timeline.Window())
            val behind = window.defaultPositionMs.takeIf { it != C.TIME_UNSET }
                ?.minus(player.currentPosition) ?: 0L
            return (player.currentPosition >= 30_000L) to (behind >= 2_000L)
        }
        val buffer = timeShiftProcessor.snapshot()
        return (buffer.active && buffer.bufferedMs - buffer.behindLiveMs >= 30_000L) to
            (buffer.active && buffer.behindLiveMs >= 2_000L)
    }

    private fun buildCarMediaButtons(): List<CommandButton> {
        val buttons = mutableListOf<CommandButton>()
        val isPodcast = MediaIds.isPodcast(activePlayer.currentMediaItem?.mediaId)
        val station = if (isPodcast) null else activePlayer.currentMediaItem?.toStation()
        if (isPodcast) {
            val spd = activePlayer.playbackParameters.speed
            val speedLabel = if (spd == spd.toInt().toFloat()) "${spd.toInt()}x" else "${spd}x"
            buttons += CommandButton.Builder(CommandButton.ICON_PLAYBACK_SPEED)
                .setDisplayName(getString(R.string.car_action_speed, speedLabel))
                .setSessionCommand(SessionCommand(SessionKeys.CMD_CYCLE_PODCAST_SPEED, Bundle.EMPTY))
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .build()
            return buttons
        }
        if (station != null) {
            val fav = station.id in favoriteIds
            buttons += CommandButton.Builder(if (fav) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED)
                .setDisplayName(
                    getString(if (fav) R.string.favorites_remove_from_favorites else R.string.media_action_add_favorite),
                )
                .setSessionCommand(SessionCommand(SessionKeys.CMD_TOGGLE_FAVORITE, Bundle.EMPTY))
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .build()

            val (canRewind30s, behindLive) = carTimeShiftButtons()
            if (canRewind30s) {
                buttons += CommandButton.Builder(CommandButton.ICON_SKIP_BACK_30)
                    .setDisplayName(getString(R.string.car_action_rewind_30s))
                    .setSessionCommand(
                        SessionCommand(
                            SessionKeys.CMD_TIMESHIFT_SEEK_BACK,
                            Bundle().apply { putLong(SessionKeys.ARG_DELTA_MS, 30_000L) },
                        ),
                    )
                    .setSlots(CommandButton.SLOT_OVERFLOW)
                    .build()
            }
            if (behindLive) {
                buttons += CommandButton.Builder(CommandButton.ICON_RADIO)
                    .setDisplayName(getString(R.string.car_action_go_live))
                    .setSessionCommand(SessionCommand(SessionKeys.CMD_TIMESHIFT_GO_LIVE, Bundle.EMPTY))
                    .setSlots(CommandButton.SLOT_OVERFLOW)
                    .build()
            }
            buttons += CommandButton.Builder(CommandButton.ICON_SHUFFLE_ON)
                .setDisplayName(getString(R.string.car_action_surprise_me))
                .setSessionCommand(SessionCommand(SessionKeys.CMD_SURPRISE_ME, Bundle.EMPTY))
                .setSlots(CommandButton.SLOT_OVERFLOW)
                .build()
        }
        return buttons
    }

    private fun updateMediaButtons() {
        val s = session ?: return
        val phoneButtons = buildPhoneMediaButtons()
        val controllers = s.connectedControllers
        if (controllers.none { isCarController(it, s) }) {
            s.setMediaButtonPreferences(phoneButtons)
            return
        }
        val carButtons = buildCarMediaButtons()
        controllers.forEach { controller ->
            s.setMediaButtonPreferences(
                controller,
                if (isCarController(controller, s)) carButtons else phoneButtons,
            )
        }
    }

    private fun updateMediaButtonsFor(controller: MediaSession.ControllerInfo) {
        val s = session ?: return
        if (isCarController(controller, s)) {
            s.setMediaButtonPreferences(controller, buildCarMediaButtons())
        }
    }

    private fun sleepTimerIcon() =
        if (sleepTimer.endsAtMs != null) R.drawable.ic_sleep_on else R.drawable.ic_sleep_off

    private fun sleepTimerLabel() = when {
        sleepTimer.endOfTrack -> getString(R.string.media_action_sleep_after_track)
        sleepTimer.endsAtMs != null -> getString(R.string.media_action_sleep_timer_on)
        else -> getString(R.string.media_action_sleep_timer_off)
    }

    private fun logEvent(
        event: String,
        detail: String?,
        station: Station? = activePlayer.currentMediaItem?.toStation(),
        url: String? = activePlayer.currentMediaItem?.localConfiguration?.uri?.toString(),
    ) {
        val entry = ErrorLogEntry(System.currentTimeMillis(), event, station?.name, station?.id, detail, url)
        scope.launch { runCatching { container.errorLog.record(entry) } }
    }

    private fun updateWidget() {
        val item = activePlayer.currentMediaItem
        val station = item?.toStation()
        val status = PlaybackStatusRules.derive(
            hasItem = item != null,
            playWhenReady = activePlayer.playWhenReady &&
                activePlayer.playbackState != Player.STATE_ENDED &&
                (activePlayer.playbackState != Player.STATE_IDLE || activePlayer.playerError != null),
            isReady = activePlayer.playbackState == Player.STATE_READY,
            isBuffering = activePlayer.playbackState == Player.STATE_BUFFERING,
            hasError = activePlayer.playerError != null || wifiOnlyBlocked,
            recovery = reconnect.state.phase,
        )
        val track = currentTrack()?.display
        RadioWidgetProvider.updateAllWidgets(this, station, status, track)
        LastStationTileService.requestUpdate(this)
    }

    private fun registerNetworkCallback() {
        val cm = getSystemService<ConnectivityManager>() ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch {
                    publishExtras()
                    currentStationId?.let { reconnect.onNetworkAvailable(it) }
                }
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                scope.launch { enforceWifiOnly() }
            }

            override fun onLost(network: Network) {
                scope.launch { publishExtras() }
            }
        }
        networkCallback = callback
        cm.registerDefaultNetworkCallback(callback)
    }

    // ---- media library / Android Auto -------------------------------------------------------

    private fun canOpenSleepTimer(session: MediaSession, controller: MediaSession.ControllerInfo) =
        session.isMediaNotificationController(controller) ||
            (controller.isTrusted && controller.packageName == "com.android.systemui")

    private fun openSleepTimer(): Int {
        // MediaSession callbacks may run while Android disallows background activity launches.
        // A notification tap can launch the activity directly in that case.
        val notifications = getSystemService<NotificationManager>()
        if (notifications?.areNotificationsEnabled() == true) {
            notifications.createNotificationChannel(
                NotificationChannel(
                    SLEEP_SETUP_CHANNEL,
                    getString(R.string.notification_channel_sleep_timer_setup),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
            notifications.notify(
                SLEEP_SETUP_NOTIFICATION_ID,
                NotificationCompat.Builder(this, SLEEP_SETUP_CHANNEL)
                    .setSmallIcon(sleepTimerIcon())
                    .setContentTitle(getString(R.string.notification_open_sleep_timer_setup))
                    .setContentIntent(sleepTimerIntent)
                    .setAutoCancel(true)
                    .setTimeoutAfter(30_000L)
                    .build(),
            )
        }
        return try {
            val options = if (Build.VERSION.SDK_INT >= 34) ActivityOptions.makeBasic()
                .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                .toBundle() else null
            sleepTimerIntent.send(this, 0, null, null, null, null, options)
            SessionResult.RESULT_SUCCESS
        } catch (_: PendingIntent.CanceledException) {
            SessionError.ERROR_INVALID_STATE
        }
    }

    private inner class LibraryCallback : MediaLibrarySession.Callback {

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS.buildUpon()
                .add(SessionCommand(SessionKeys.CMD_SLEEP, Bundle.EMPTY))
                .add(SessionCommand(SessionKeys.CMD_SLEEP_ADD, Bundle.EMPTY))
                .add(SessionCommand(SessionKeys.CMD_MOBILE_OVERRIDE, Bundle.EMPTY))
                .add(SessionCommand(SessionKeys.CMD_SELECT_FEED, Bundle.EMPTY))
                .add(SessionCommand(SessionKeys.CMD_TOGGLE_FAVORITE, Bundle.EMPTY))
                .add(SessionCommand(SessionKeys.CMD_SLEEP_END_OF_TRACK, Bundle.EMPTY))
                .add(SessionCommand(SessionKeys.CMD_SET_VOLUME_TRIM, Bundle.EMPTY))
                .add(SessionCommand(SessionKeys.CMD_UPDATE_STATION_LOGO, Bundle.EMPTY))
                .add(SessionCommand(SessionKeys.CMD_TIMESHIFT_SEEK_BACK, Bundle.EMPTY))
                .add(SessionCommand(SessionKeys.CMD_TIMESHIFT_SEEK_FORWARD, Bundle.EMPTY))
                .add(SessionCommand(SessionKeys.CMD_TIMESHIFT_SEEK_FRACTION, Bundle.EMPTY))
                .add(SessionCommand(SessionKeys.CMD_TIMESHIFT_GO_LIVE, Bundle.EMPTY))
                .add(SessionCommand(SessionKeys.CMD_SURPRISE_ME, Bundle.EMPTY))
                .add(SessionCommand(SessionKeys.CMD_CYCLE_PODCAST_SPEED, Bundle.EMPTY))
                .add(SessionCommand(SessionKeys.CMD_DISCONNECT_CAST, Bundle.EMPTY))
                .add(SessionCommand(SessionKeys.CMD_PLAY_ON_PHONE, Bundle.EMPTY))
                .add(SessionCommand(SessionKeys.CMD_CLEAR_CAST_ERROR, Bundle.EMPTY))
                .build()
            val available = commands.buildUpon().apply {
                if (controller.uid == applicationInfo.uid) {
                    add(SessionCommand(SessionKeys.CMD_PLAY_ROUTINE, Bundle.EMPTY))
                    add(SessionCommand(SessionKeys.CMD_PREPARE_SONG_IDENTIFY, Bundle.EMPTY))
                    add(SessionCommand(SessionKeys.CMD_FINISH_SONG_IDENTIFY, Bundle.EMPTY))
                }
                if (canOpenSleepTimer(session, controller)) {
                    add(SessionCommand(SessionKeys.CMD_OPEN_SLEEP_TIMER, Bundle.EMPTY))
                }
            }.build()
            // Connecting (including from the car) never starts audio.
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(available)
                .setMediaButtonPreferences(
                    if (isCarController(controller, session)) buildCarMediaButtons() else buildPhoneMediaButtons(),
                )
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                SessionKeys.CMD_PLAY_ROUTINE -> {
                    if (controller.uid != applicationInfo.uid) {
                        return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
                    }
                    return scope.future {
                        val id = args.getString(ListeningRoutines.EXTRA_ROUTINE).orEmpty()
                        val routine = ListeningRoutines(this@RadioService).list().firstOrNull { it.id == id }
                            ?: return@future SessionResult(SessionError.ERROR_BAD_VALUE)
                        val station = preferKnownGoodUrl(repo.localStation(routine.station.id) ?: routine.station)
                        if (activePlayer.playWhenReady || carConnection.value != CarConnection.CONNECTION_TYPE_NOT_CONNECTED ||
                            this@RadioService.session?.connectedControllers.orEmpty().any(::isCarController)
                        ) return@future SessionResult(SessionError.ERROR_INVALID_STATE)
                        clearWakeRamp()
                        if (routine.wakeUp) {
                            wakeStationId = MediaIds.station(station.id)
                            wakeVolume = 0.05f
                            applyVolume()
                        }
                        activePlayer.setMediaItem(station.toMediaItem(playable = true, resources = resources))
                        activePlayer.prepare()
                        activePlayer.play()
                        SessionResult(SessionResult.RESULT_SUCCESS)
                    }
                }
                SessionKeys.CMD_SLEEP -> {
                    val minutes = args.getInt(SessionKeys.ARG_MINUTES, 0)
                    if (minutes > 0) sleepTimer.start(minutes) else sleepTimer.cancel()
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                SessionKeys.CMD_SLEEP_ADD -> {
                    val extra = args.getInt(SessionKeys.ARG_MINUTES, 15).coerceAtLeast(1)
                    sleepTimer.addMinutes(extra)
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                SessionKeys.CMD_TOGGLE_FAVORITE -> {
                    val station = activePlayer.currentMediaItem?.toStation()
                        ?: return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
                    // Flip the heart immediately; the favorites flow confirms it shortly after.
                    favoriteIds = if (station.id in favoriteIds) favoriteIds - station.id else favoriteIds + station.id
                    updateMediaButtons()
                    scope.launch { repo.toggleFavorite(station) }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                SessionKeys.CMD_OPEN_SLEEP_TIMER -> {
                    val result = if (canOpenSleepTimer(session, controller)) openSleepTimer()
                    else SessionError.ERROR_PERMISSION_DENIED
                    return Futures.immediateFuture(SessionResult(result))
                }
                SessionKeys.CMD_SLEEP_END_OF_TRACK -> {
                    val title = currentTrack()?.display
                        ?: return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
                    sleepTimer.stopAfterTrack(title)
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                SessionKeys.CMD_SET_VOLUME_TRIM -> {
                    val station = activePlayer.currentMediaItem?.toStation()
                        ?: return Futures.immediateFuture(SessionResult(SessionError.ERROR_BAD_VALUE))
                    setTrim(args.getInt(SessionKeys.ARG_TRIM_DB, 0), persist = station)
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                SessionKeys.CMD_MOBILE_OVERRIDE -> {
                    mobileDataOverrideOnce = true
                    wifiOnlyBlocked = false
                    publishExtras()
                    if (activePlayer.currentMediaItem != null) {
                        activePlayer.prepare()
                        activePlayer.play()
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                SessionKeys.CMD_DISCONNECT_CAST -> {
                    castAdapter.endCastSession(stopCasting = true)
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                SessionKeys.CMD_PLAY_ON_PHONE -> {
                    castError = null
                    castAdapter.endCastSession(stopCasting = true)
                    publishExtras()
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                SessionKeys.CMD_CLEAR_CAST_ERROR -> {
                    castError = null
                    publishExtras()
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                SessionKeys.CMD_PREPARE_SONG_IDENTIFY -> {
                    if (controller.uid != applicationInfo.uid) {
                        return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
                    }
                    beginSongIdentifyFocusWindow()
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                SessionKeys.CMD_FINISH_SONG_IDENTIFY -> {
                    if (controller.uid != applicationInfo.uid) {
                        return Futures.immediateFuture(SessionResult(SessionError.ERROR_PERMISSION_DENIED))
                    }
                    restoreAudioFocusHandling()
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                SessionKeys.CMD_SELECT_FEED -> {
                    val url = args.getString(SessionKeys.ARG_FEED_URL)
                    val item = activePlayer.currentMediaItem
                    val station = item?.toStation()
                    if (!url.isNullOrBlank() && item != null && station != null) {
                        castError = null
                        val updatedStation = station.copy(
                            streamUrl = url,
                            codec = args.getString(SessionKeys.ARG_FEED_CODEC) ?: station.codec,
                            bitrate = args.getInt(SessionKeys.ARG_FEED_BITRATE, station.bitrate),
                            isHls = args.getBoolean(SessionKeys.ARG_FEED_HLS, station.isHls),
                        )
                        activePlayer.replaceMediaItem(
                            activePlayer.currentMediaItemIndex,
                            updatedStation.toMediaItem(playable = true, resources = resources),
                        )
                        scope.launch { repo.rememberStreamUrl(station.id, url) }
                        activePlayer.prepare()
                        activePlayer.play()
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                SessionKeys.CMD_UPDATE_STATION_LOGO -> {
                    val stationId = args.getString(SessionKeys.ARG_STATION_ID)
                    val customLogo = args.getString(SessionKeys.ARG_CUSTOM_LOGO_URL)?.takeIf { it.isNotBlank() }
                    val item = activePlayer.currentMediaItem
                    val station = item?.toStation()
                    if (station != null && station.id == stationId) {
                        val updated = station.copy(customLogoUrl = customLogo).toMediaItem(playable = true, resources = resources)
                        activePlayer.replaceMediaItem(activePlayer.currentMediaItemIndex, updated)
                        updateWidget()
                    }
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                SessionKeys.CMD_TIMESHIFT_SEEK_BACK -> {
                    val deltaMs = when {
                        args.containsKey(SessionKeys.ARG_DELTA_MS) -> args.getLong(SessionKeys.ARG_DELTA_MS, 30_000L)
                        customCommand.customExtras.containsKey(SessionKeys.ARG_DELTA_MS) ->
                            customCommand.customExtras.getLong(SessionKeys.ARG_DELTA_MS, 30_000L)
                        else -> 30_000L
                    }.coerceAtLeast(1_000L)
                    if (!isCastingRemote && isCurrentItemNativelySeekableLive()) {
                        player.seekTo((player.currentPosition - deltaMs).coerceAtLeast(0L))
                    } else {
                        timeShiftProcessor.seekBackMs(deltaMs)
                    }
                    publishExtras()
                    updateMediaButtons()
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                SessionKeys.CMD_TIMESHIFT_SEEK_FORWARD -> {
                    val deltaMs = when {
                        args.containsKey(SessionKeys.ARG_DELTA_MS) -> args.getLong(SessionKeys.ARG_DELTA_MS, 15_000L)
                        customCommand.customExtras.containsKey(SessionKeys.ARG_DELTA_MS) ->
                            customCommand.customExtras.getLong(SessionKeys.ARG_DELTA_MS, 15_000L)
                        else -> 15_000L
                    }.coerceAtLeast(1_000L)
                    if (!isCastingRemote && isCurrentItemNativelySeekableLive()) {
                        val window = player.currentTimeline.getWindow(player.currentMediaItemIndex, Timeline.Window())
                        val maxPos = window.defaultPositionMs.takeIf { it != C.TIME_UNSET }
                            ?: player.duration.takeIf { it != C.TIME_UNSET }
                            ?: (player.currentPosition + deltaMs)
                        player.seekTo((player.currentPosition + deltaMs).coerceAtMost(maxPos))
                    } else {
                        timeShiftProcessor.seekForwardMs(deltaMs)
                    }
                    publishExtras()
                    updateMediaButtons()
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                SessionKeys.CMD_TIMESHIFT_SEEK_FRACTION -> {
                    val fraction = args.getFloat(SessionKeys.ARG_FRACTION, 1f)
                    timeShiftProcessor.seekToFraction(fraction)
                    publishExtras()
                    updateMediaButtons()
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                SessionKeys.CMD_TIMESHIFT_GO_LIVE -> {
                    val nativeLive = !isCastingRemote && isCurrentItemNativelySeekableLive()
                    if (nativeLive) player.seekToDefaultPosition()
                    val hadPauseDrift = !nativeLive && timeShiftProcessor.goLive()
                    if (hadPauseDrift) {
                        timeShiftProcessor.resetBuffer()
                        jumpToLive()
                        if (activePlayer.playWhenReady) activePlayer.play()
                    }
                    publishExtras()
                    updateMediaButtons()
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
                SessionKeys.CMD_SURPRISE_ME -> {
                    return scope.future {
                        val picked = pickSurpriseResolution()
                            ?: return@future SessionResult(SessionError.ERROR_IO)
                        val station = preferKnownGoodUrl(picked.station)
                        reconnect.onStationChanged(MediaIds.station(station.id))
                        val queue = picked.queue?.takeIf { it.isNotEmpty() } ?: listOf(station)
                        val index = queue.indexOfFirst { it.id == station.id }.coerceAtLeast(0)
                        val items = queue.mapIndexed { i, s ->
                            (if (i == index) station else s).toMediaItem(playable = true, resources = resources)
                        }
                        activePlayer.setMediaItems(items, index, C.TIME_UNSET)
                        activePlayer.prepare()
                        activePlayer.play()
                        SessionResult(SessionResult.RESULT_SUCCESS)
                    }
                }
                SessionKeys.CMD_CYCLE_PODCAST_SPEED -> {
                    if (currentPodcast == null) {
                        return Futures.immediateFuture(SessionResult(SessionError.ERROR_INVALID_STATE))
                    }
                    val cur = activePlayer.playbackParameters.speed
                    val nextIndex = (CAR_PODCAST_SPEEDS.indexOfFirst { kotlin.math.abs(it - cur) < 0.05f } + 1) % CAR_PODCAST_SPEEDS.size
                    activePlayer.setPlaybackSpeed(CAR_PODCAST_SPEEDS[nextIndex])
                    updateMediaButtons()
                    return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
                }
            }
            return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val rootId = if (params?.isRecent == true) MediaIds.RECENT_ROOT else MediaIds.ROOT
            // Advertise content-style groups/grids and native car search support.
            val extras = Bundle().apply {
                putBoolean(CarMediaExtras.CONTENT_STYLE_SUPPORTED, true)
                putBoolean(CarMediaExtras.SEARCH_SUPPORTED, true)
                putInt(CarMediaExtras.CONTENT_STYLE_PLAYABLE_HINT, CarMediaExtras.CONTENT_STYLE_LIST_ITEM)
                putInt(CarMediaExtras.CONTENT_STYLE_BROWSABLE_HINT, CarMediaExtras.CONTENT_STYLE_LIST_ITEM)
            }
            val rootParams = LibraryParams.Builder().setExtras(extras).build()
            return Futures.immediateFuture(LibraryResult.ofItem(folder(rootId, getString(R.string.app_name)), rootParams))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            val country = MediaIds.countryCode(parentId)
            val tag = MediaIds.genreTag(parentId)
            val playlist = MediaIds.playlistName(parentId)
            val podcastShowFeed = MediaIds.podcastShowFeedUrl(parentId)
            val tiles = prefsRepo.carPrefs.first().tiles
            val items: List<MediaItem> = when {
                // Android Auto shows at most four root tabs: Home, Library, Podcasts, Explore.
                parentId == MediaIds.ROOT -> listOf(
                    folder(
                        id = MediaIds.PRESETS,
                        title = getString(R.string.car_tab_home),
                        playableTiles = tiles,
                        artworkUri = ArtworkContentProvider.tabIconUri("home"),
                    ),
                    folder(
                        id = MediaIds.PLAYLISTS,
                        title = getString(R.string.car_tab_library),
                        browsableTiles = tiles,
                        artworkUri = ArtworkContentProvider.tabIconUri("library"),
                    ),
                    folder(
                        id = MediaIds.PODCASTS,
                        title = getString(R.string.nav_podcasts),
                        browsableTiles = true,
                        artworkUri = ArtworkContentProvider.tabIconUri("podcasts"),
                        mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_PODCASTS,
                    ),
                    folder(
                        id = MediaIds.BROWSE,
                        title = getString(R.string.nav_explore),
                        browsableTiles = true,
                        artworkUri = ArtworkContentProvider.tabIconUri("explore"),
                    ),
                )
                parentId == MediaIds.PRESETS -> buildCarHomeChildren()
                parentId == MediaIds.PLAYLISTS -> buildCarLibraryChildren(tiles)
                parentId == MediaIds.PODCASTS -> buildCarPodcastsChildren()
                podcastShowFeed != null -> {
                    try {
                        buildCarPodcastShowEpisodes(podcastShowFeed)
                    } catch (_: TimeoutCancellationException) {
                        return@future LibraryResult.ofError(SessionError.ERROR_IO)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        return@future LibraryResult.ofError(SessionError.ERROR_IO)
                    }
                }
                parentId == MediaIds.ALL_FAVORITES || playlist != null ->
                    playlistStations(parentId).orEmpty().map { it.toMediaItem(playable = false, sourceFolder = parentId, resources = resources) }
                parentId == MediaIds.BROWSE -> buildCarExploreChildren()
                parentId == MediaIds.RECENTS -> repo.recentsNow().map { it.toMediaItem(playable = false, resources = resources) }
                parentId == MediaIds.RECENT_ROOT -> buildRecentRootItems()
                parentId == MediaIds.COUNTRIES -> carCountryCodes().map { code ->
                    folder(
                        id = MediaIds.country(code),
                        title = CountryNames.displayName(code, currentLocale()),
                        artworkUri = ArtworkContentProvider.countryTileUri(code),
                    )
                }
                parentId == MediaIds.GENRES -> (GenreCatalog.MOODS + GenreCatalog.GENRES)
                    .distinctBy { it.tag }
                    .map { g ->
                        folder(
                            id = MediaIds.genre(g.tag),
                            title = carGenreDisplayLabel(resources, g.tag, g.label),
                            artworkUri = ArtworkContentProvider.genreTileUri(g.tag),
                        )
                    }
                country != null || tag != null -> {
                    val stations = try {
                        categoryStations(tag, country)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Nothing cached yet and the directory is unreachable.
                        return@future LibraryResult.ofError(SessionError.ERROR_IO)
                    }
                    stations.map { it.toMediaItem(playable = false, resources = resources) }
                }
                else -> return@future LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            }
            LibraryResult.ofItemList(paged(items, page, pageSize), params)
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> = scope.future {
            if (MediaIds.isSurpriseMe(mediaId)) {
                return@future LibraryResult.ofItem(surpriseMeItem(), null)
            }
            folderItem(mediaId, prefsRepo.carPrefs.first().tiles)?.let {
                return@future LibraryResult.ofItem(it, null)
            }
            if (MediaIds.isPodcast(mediaId)) {
                resolvePodcastEpisodeForBrowse(mediaId)?.let {
                    return@future LibraryResult.ofItem(it, null)
                }
                return@future LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            }
            MediaIds.podcastShowFeedUrl(mediaId)?.let { feedUrl ->
                val targetKey = FeedUrlNormalizer.schemeAgnosticKey(feedUrl)
                val shows = podcastsRepo.followedShows.first()
                val show = shows.firstOrNull {
                    it.feedUrl == feedUrl || FeedUrlNormalizer.schemeAgnosticKey(it.feedUrl) == targetKey
                }
                val item = when {
                    show != null -> podcastShowFolder(show.feedUrl, show.title, show.author, show.artworkUrl)
                    else -> podcastsRepo.cachedFeed(feedUrl)?.show?.let { cached ->
                        podcastShowFolder(cached.feedUrl, cached.title, cached.author, cached.artworkUrl)
                    } ?: podcastsRepo.cachedTop50()?.data?.firstOrNull {
                        it.feedUrl == feedUrl || FeedUrlNormalizer.schemeAgnosticKey(it.feedUrl) == targetKey
                    }?.let {
                        podcastShowFolder(it.feedUrl, it.title, it.author, it.artworkUrl)
                    }
                }
                if (item != null) return@future LibraryResult.ofItem(item, null)
            }
            val id = MediaIds.stationId(mediaId)
            val station = id?.let { repo.localStation(it) ?: container.carCache.findStation(it) ?: repo.resolveForPlayback(it) }
            if (station == null) LibraryResult.ofError(SessionError.ERROR_BAD_VALUE)
            else LibraryResult.ofItem(station.toMediaItem(playable = false, sourceFolder = MediaIds.sourceFolder(mediaId), resources = resources), null)
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> = scope.future {
            val items = carSearchItems(query)
            carSearchCache.put(query, items)
            session.notifySearchResultChanged(browser, query, items.size, params)
            LibraryResult.ofVoid()
        }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> = scope.future {
            val items = carSearchCache.get(query) ?: carSearchItems(query).also { carSearchCache.put(query, it) }
            LibraryResult.ofItemList(paged(items, page, pageSize), params)
        }

        /** Phone, notification and car all land here; the service resolves the playable URL. */
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            preloadCarQueueJob?.cancel()
            carQueuePreloaded = false
            cancelBadSourceSkip()
            lastSkipDirection = 1
            val requested = mediaItems.getOrNull(startIndex.coerceAtLeast(0))
                ?: throw IllegalArgumentException("No media item")
            if (MediaIds.isPodcast(requested.mediaId)) {
                reconnect.onStationChanged(requested.mediaId)
                val ep = requested.toPodcastEpisode()
                    ?: resolvePodcastEpisode(requested.mediaId)
                    ?: throw IllegalArgumentException("Invalid podcast media item: ${requested.mediaId}")
                val saved = runCatching {
                    podcastsRepo.getProgress(ep.feedUrl, ep.episodeId, ep.audioUrl)
                }.getOrNull()
                val resumePositionMs = when {
                    startPositionMs != C.TIME_UNSET -> startPositionMs.coerceAtLeast(0L)
                    saved != null && !saved.completed && saved.positionMs > 0L -> saved.positionMs
                    else -> 0L
                }
                val (queue, idx) = podcastShowQueue(ep, playable = true)
                return@future MediaSession.MediaItemsWithStartPosition(queue, idx, resumePositionMs)
            }
            if (MediaIds.isSurpriseMe(requested.mediaId)) {
                val picked = pickSurpriseResolution()
                    ?: throw IllegalArgumentException("No stations available for Surprise Me")
                val station = preferKnownGoodUrl(picked.station)
                reconnect.onStationChanged(MediaIds.station(station.id))
                val queue = picked.queue?.takeIf { it.isNotEmpty() } ?: listOf(station)
                val index = queue.indexOfFirst { it.id == station.id }.coerceAtLeast(0)
                val items = queue.mapIndexed { i, s ->
                    (if (i == index) station else s).toMediaItem(playable = true, resources = resources)
                }
                return@future MediaSession.MediaItemsWithStartPosition(items, index, C.TIME_UNSET)
            }
            // Voice "play my podcasts" / "resume podcast" resumes the latest in-progress episode,
            // unless the user has a saved favorite strongly matching the spoken query (e.g. "Podcast Radio").
            val spokenQuery = requested.requestMetadata.searchQuery
            if (!spokenQuery.isNullOrBlank() && VoiceRequestParser.parse(spokenQuery).action == VoiceAction.ResumePodcast) {
                val favorites = favoritesNow().map { it.station }
                val strongFavorite = VoiceMatch.bestScored(spokenQuery, favorites)
                    ?.takeIf { it.score >= VoiceMatch.STRONG_SCORE }
                if (strongFavorite == null) {
                    val ep = latestResumablePodcast()
                    if (ep != null) {
                        reconnect.onStationChanged(MediaIds.podcastEpisode(ep.feedUrl, ep.episodeId))
                        val saved = runCatching {
                            podcastsRepo.getProgress(ep.feedUrl, ep.episodeId, ep.audioUrl)
                        }.getOrNull()
                        val pos = if (saved != null && !saved.completed && saved.positionMs > 0L) saved.positionMs else 0L
                        val (queue, idx) = podcastShowQueue(ep, playable = true)
                        return@future MediaSession.MediaItemsWithStartPosition(queue, idx, pos)
                    }
                }
            }
            // Cancel recovery for the previous station before anything else can retry it.
            MediaIds.stationId(requested.mediaId)?.let { reconnect.onStationChanged(MediaIds.station(it)) }

            val resolved = resolveRequest(requested)
                ?: throw IllegalArgumentException("Station not found: ${requested.mediaId}")
            val station = preferKnownGoodUrl(resolved.station)
            reconnect.onStationChanged(MediaIds.station(station.id))

            // Queue the list the station came from so next/previous work on the lock screen,
            // the notification and in the car: a voice genre/country request, presets, recents,
            // favorites, a car Countries/Genres folder, or recent car search results.
            val presets = carPresetsNow()
            val recents = repo.recentsNow()
            val favorites = favoritesNow().map { it.station }
            val voiceQueue = resolved.queue?.takeIf { q -> q.any { it.id == station.id } }
            // A tap inside a car playlist queues that playlist.
            val browsedPlaylist = MediaIds.sourceFolder(requested.mediaId)
                ?.let { playlistStations(it) }
                ?.takeIf { q -> q.any { it.id == station.id } }
            val list = when {
                voiceQueue != null -> voiceQueue
                browsedPlaylist != null -> browsedPlaylist
                presets.any { it.id == station.id } -> presets
                recents.any { it.id == station.id } -> recents
                favorites.any { it.id == station.id } -> favorites
                else -> container.carCache.listContaining(station.id)
                    ?: lastCarSearchStations.takeIf { q -> q.any { it.id == station.id } }
                    ?: listOf(station)
            }
            val index = list.indexOfFirst { it.id == station.id }.coerceAtLeast(0)
            val items = list.mapIndexed { i, s ->
                // The chosen station keeps the URL we just resolved; others use the cached URL.
                (if (i == index) station else s).toMediaItem(playable = true, resources = resources)
            }
            MediaSession.MediaItemsWithStartPosition(items, index, C.TIME_UNSET)
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = scope.future {
            mediaItems.mapNotNull { item ->
                if (MediaIds.isPodcast(item.mediaId)) {
                    (item.toPodcastEpisode() ?: resolvePodcastEpisode(item.mediaId))?.toMediaItem(playable = true, resources = resources)
                } else {
                    resolveRequest(item)?.station?.toMediaItem(playable = true, resources = resources)
                }
            }.toMutableList()
        }

        /** Lets a host resume the last station or more-recent in-progress podcast; the host decides whether to play. */
        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = scope.future {
            preloadCarQueueJob?.cancel()
            carQueuePreloaded = false
            resumptionItems(isForPlayback) ?: throw UnsupportedOperationException("Nothing to resume")
        }

        override fun onPostConnect(session: MediaSession, controller: MediaSession.ControllerInfo) {
            publishExtras()
            updateMediaButtonsFor(controller)
            if (isCarController(controller, session)) {
                preloadCarQueue()
                syncCarErrorPresentation()
            }
        }
    }

    /**
     * What a bare Play resumes: an in-progress podcast when it is newer, otherwise the steering-wheel
     * queue (Settings → Android Auto). Null when there is nothing to resume yet.
     */
    private suspend fun resumptionItems(playable: Boolean): MediaSession.MediaItemsWithStartPosition? {
        recentResumablePodcastIfNewer()?.let { (ep, posMs) ->
            val (queue, idx) = podcastShowQueue(ep, playable = playable)
            return MediaSession.MediaItemsWithStartPosition(queue, idx, posMs)
        }
        val queue = wheelQueue() ?: return null
        val items = queue.stations.map { it.toMediaItem(playable = playable, resources = resources) }
        return MediaSession.MediaItemsWithStartPosition(items, queue.startIndex, C.TIME_UNSET)
    }

    /**
     * When the car connects to an empty player, queue what Play would start without preparing it.
     * The car then shows that station instead of a blank screen and enables next/previous, and no
     * audio or network starts until the driver presses a button.
     */
    private fun preloadCarQueue() {
        if (isCastingRemote || !isIdleForSkip() || activePlayer.mediaItemCount > 0) return
        if (preloadCarQueueJob?.isActive == true) return
        preloadCarQueueJob = scope.launch {
            val resume = runCatching { resumptionItems(playable = true) }.getOrNull() ?: return@launch
            // Something may have started while the queue was being built.
            if (isCastingRemote || !isIdleForSkip() || activePlayer.mediaItemCount > 0) return@launch
            // Clear any leftover playWhenReady=true from a prior stop() before queuing items.
            if (activePlayer.playWhenReady) activePlayer.pause()
            carQueuePreloaded = true
            activePlayer.setMediaItems(resume.mediaItems, resume.startIndex, resume.startPositionMs)
            logEvent("Android Auto", "Queued what Play resumes; nothing plays until a button is pressed")
        }
    }

    /** Keeps an unplayed preloaded car queue fresh if the user edits favorites, sort, or start mode. */
    private fun refreshPreloadedCarQueue() {
        if (!carQueuePreloaded || !isIdleForSkip()) return
        preloadCarQueueJob?.cancel()
        preloadCarQueueJob = scope.launch {
            val resume = runCatching { resumptionItems(playable = true) }.getOrNull()
            if (!carQueuePreloaded || !isIdleForSkip()) return@launch
            if (resume == null) {
                activePlayer.clearMediaItems()
                carQueuePreloaded = false
            } else {
                activePlayer.setMediaItems(resume.mediaItems, resume.startIndex, resume.startPositionMs)
            }
        }
    }

    /** No audio is wanted yet, so a skip should start playback (see [TrackInfoPlayer.IdleSkip]). */
    private fun isIdleForSkip(): Boolean =
        IdleSkipRule.startsPlayback(
            isCastingRemote = isCastingRemote,
            playbackState = activePlayer.playbackState,
            hasError = activePlayer.playerError != null,
        )

    /**
     * Next or previous pressed while idle (steering wheels without a Play button): start what is
     * queued, as Play would, or the resume queue when nothing is.
     */
    private fun startFromIdleSkip() {
        if (idleSkipJob?.isActive == true) return
        // Runs after the session finishes dispatching the skip, never inside the player call.
        idleSkipJob = scope.launch(Dispatchers.Main) {
            if (!isIdleForSkip()) return@launch
            preloadCarQueueJob?.cancel()
            if (activePlayer.mediaItemCount == 0) {
                val resume = runCatching { resumptionItems(playable = true) }.getOrNull() ?: return@launch
                if (!isIdleForSkip()) return@launch
                if (activePlayer.mediaItemCount == 0) {
                    activePlayer.setMediaItems(resume.mediaItems, resume.startIndex, resume.startPositionMs)
                }
            }
            if (shouldBlockForWifiOnly()) {
                wifiOnlyBlocked = true
                publishExtras()
                updateWidget()
                return@launch
            }
            carQueuePreloaded = false
            logEvent("Skip while idle", "Next or previous started playback")
            activePlayer.prepare()
            activePlayer.play()
        }
    }

    /** A resolved request; [queue] is set when the request named a list (genre, country, presets). */
    private data class Resolution(val station: Station, val queue: List<Station>? = null)

    /**
     * Turns a controller's request into a station: by stable id (cached URL first, so it works
     * during a directory outage) or by spoken search query.
     */
    private suspend fun resolveRequest(item: MediaItem): Resolution? {
        MediaIds.stationId(item.mediaId)?.let { id ->
            // A full record with a URI comes from a fresh directory result: prefer and remember it.
            if (item.localConfiguration != null) {
                item.toStation()?.let { fresh ->
                    repo.rememberStreamUrl(fresh.id, fresh.streamUrl)
                    return Resolution(fresh)
                }
            }
            // Otherwise use a cached record, which keeps working during a directory outage.
            val station = repo.localStation(id) ?: container.carCache.findStation(id) ?: repo.resolveForPlayback(id)
            return station?.let { Resolution(it) }
        }
        val query = item.requestMetadata.searchQuery ?: return null
        return resolveVoice(query)
    }

    /**
     * Spoken requests, in order: a bare "play" resumes presets or recents; a favorite named like
     * the whole request; a genre, mood or country ("some jazz", "radio from Mexico"); otherwise a
     * station search, matched fuzzily.
     */
    private suspend fun resolveVoice(query: String): Resolution? {
        if (VoiceMatch.cleanQuery(query).isEmpty()) {
            return wheelQueue()?.let { Resolution(it.current, it.stations) }
        }
        // "Made in Germany Radio" or "Jazz" saved as favorites should not turn into a category.
        val favorites = favoritesNow().map { it.station }
        VoiceMatch.bestScored(query, favorites)
            ?.takeIf { it.score >= VoiceMatch.STRONG_SCORE }
            ?.let { return Resolution(it.station, favorites) }

        val intent = VoiceRequestParser.parse(query)
        if (intent.action == VoiceAction.SurpriseMe) {
            return pickSurpriseResolution()
        }
        if (intent.isCategory) {
            val list = voiceCategory(intent.tag, intent.countryCode)
            list.firstOrNull()?.let { return Resolution(it, list) }
        }
        val stationQuery = intent.stationQuery ?: query
        val results = searchStations(stationQuery, intent.countryCode)
        val pick = VoiceMatch.best(stationQuery, results) ?: results.firstOrNull() ?: return null
        return Resolution(pick)
    }

    /**
     * Favorites in the order chosen on the Favorites screen (Name, Custom order, ...). Every car
     * list and queue uses this, so the car matches the phone and next/previous follow it.
     */
    private suspend fun favoritesNow(): List<SavedStation> =
        FavoritesQuery.apply(repo.favoritesNow(), "", prefsRepo.favoritesPrefs.first().sort)

    /** Car presets; with nothing pinned this falls back to the favorites in the chosen order. */
    private suspend fun carPresetsNow(): List<Station> = PresetOrdering.carPresets(favoritesNow())

    /** Stations in a car playlist folder (All favorites or a Collection), or null for other folders. */
    private suspend fun playlistStations(folderId: String): List<Station>? {
        val name = MediaIds.playlistName(folderId)
        return when {
            folderId == MediaIds.ALL_FAVORITES -> favoritesNow().map { it.station }
            name != null -> CarPlaylists.collection(favoritesNow(), name)
            else -> null
        }
    }

    /** The queue a bare Play starts, per the steering-wheel setting in Settings → Android Auto. */
    private suspend fun wheelQueue(): CarQueue? = CarPlaylists.wheelQueue(
        start = prefsRepo.carPrefs.first().wheelStart,
        recents = repo.recentsNow(),
        presets = carPresetsNow(),
        favorites = favoritesNow(),
    )

    /** Search results for the car's search screen: category lists or matching stations. */
    private suspend fun voiceCandidates(query: String): List<Station> {
        val intent = VoiceRequestParser.parse(query)
        return if (intent.isCategory) {
            voiceCategory(intent.tag, intent.countryCode)
        } else {
            searchStations(intent.stationQuery ?: query, intent.countryCode)
        }
    }

    /** Favorites in the category first (the user's taste), then the directory's popular stations. */
    private suspend fun voiceCategory(tag: String?, countryCode: String?): List<Station> {
        val normTag = tag?.let(VoiceMatch::normalize)
        val saved = favoritesNow().map { it.station }.filter { s ->
            (normTag == null || s.tags.any { VoiceMatch.normalize(it) == normTag }) &&
                (countryCode == null || s.countryCode.equals(countryCode, ignoreCase = true))
        }
        val remote = runCatching { categoryStations(tag, countryCode) }.getOrDefault(emptyList())
        return (saved + remote).distinctBy { it.id }
    }

    /** Cached directory list for a genre tag and/or country (see [app.openradio.data.CarBrowseCache]). */
    private suspend fun categoryStations(tag: String?, countryCode: String?): List<Station> =
        container.carCache.stations("cat:${tag.orEmpty()}:${countryCode.orEmpty()}") {
            repo.directoryCategory(tag, countryCode, CAR_LIST_SIZE)
        }

    /** The user's country, countries of their favorites, then the directory's most-played. */
    private suspend fun carCountryCodes(): List<String> {
        if (!countryLookedUp) {
            countryLookedUp = true
            detectedCountry = runCatching { container.countryLocator.detectCountryCode() }.getOrNull()
        }
        val fromFavorites = favoritesNow()
            .mapNotNull { it.station.countryCode?.uppercase()?.takeIf { c -> c.length == 2 } }
            .groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.take(3).map { it.key }
        val popular = runCatching {
            container.carCache.codes("popular_countries") { repo.popularCountryCodes() }
        }.getOrDefault(emptyList())
        return (listOfNotNull(detectedCountry) + fromFavorites + popular)
            .map { it.uppercase() }
            .distinct()
            .take(MAX_CAR_COUNTRIES)
    }

    /** Swaps in a URL that worked before when the station's usual URL failed recently. */
    private suspend fun preferKnownGoodUrl(station: Station): Station {
        val health = runCatching { repo.streamHealth(station.id) }.getOrDefault(emptyList())
        val url = StreamUrlPreference.choose(station.streamUrl, health, System.currentTimeMillis())
        if (url == station.streamUrl) return station
        logEvent("Known-good URL", "Starting with a URL that worked before; the usual one failed recently", station, url)
        return station.copy(streamUrl = url, isHls = url.contains(".m3u8", ignoreCase = true))
    }

    /**
     * Favorites first (best matches first, misspellings tolerated), then the directory. When the
     * directory finds nothing for a misheard name, its longest word is searched and ranked fuzzily.
     */
    private suspend fun searchStations(rawQuery: String, countryCode: String? = null): List<Station> {
        val q = VoiceMatch.cleanQuery(rawQuery).ifEmpty { rawQuery }
        val favorites = favoritesNow().map { it.station }
        val saved = favorites
            .map { it to VoiceMatch.score(q, it.name) }
            .filter { it.second >= VoiceMatch.MIN_SCORE }
            .sortedByDescending { it.second }
            .map { it.first }
        val strongSaved = saved.firstOrNull()?.takeIf { VoiceMatch.score(q, it.name) >= VoiceMatch.STRONG_SCORE }
        val remote = if (strongSaved != null) {
            emptyList()
        } else {
            repo.searchDirectory(q, countryCode, limit = 15).ifEmpty {
                val keyword = q.split(' ').filter { it.length >= 4 }.maxByOrNull { it.length }?.takeIf { it != q }
                keyword?.let { repo.searchDirectory(it, countryCode, limit = 30) }.orEmpty()
                    .filter { VoiceMatch.score(q, it.name) >= VoiceMatch.MIN_SCORE }
                    .sortedByDescending { VoiceMatch.score(q, it.name) }
            }
        }
        return (saved + remote).distinctBy { it.id }
    }

    // ---- Android Auto sectioned browse builders ---------------------------------------------

    private suspend fun buildCarHomeChildren(): List<MediaItem> {
        val items = mutableListOf<MediaItem>()
        val presets = carPresetsNow()
        val favorites = favoritesNow().map { it.station }
        val topStations = presets.ifEmpty { favorites.take(6) }
        val topGroup = getString(if (presets.isNotEmpty()) R.string.car_group_presets else R.string.nav_favorites)
        topStations.forEach { st ->
            items += st.toMediaItem(playable = false, groupTitle = topGroup, resources = resources)
        }

        val shownIds = topStations.mapTo(HashSet()) { it.id }
        val jumpBackIn = getString(R.string.car_group_jump_back_in)
        val recents = repo.recentsNow().filterNot { it.id in shownIds }.take(4)
        recents.forEach { st ->
            items += st.toMediaItem(playable = false, groupTitle = jumpBackIn, resources = resources)
        }

        val inProgress = podcastsRepo.recentProgress.first()
            .filter { !it.completed && it.positionMs > 0L }
            .take(2)
        inProgress.forEach { prog ->
            items += progressToBrowseItem(prog, groupTitle = jumpBackIn)
        }
        return items
    }

    private suspend fun buildCarLibraryChildren(tiles: Boolean): List<MediaItem> {
        val items = mutableListOf<MediaItem>()
        val favorites = favoritesNow()
        if (favorites.isNotEmpty()) {
            val collectionsGroup = getString(R.string.car_group_collections)
            items += folder(
                id = MediaIds.ALL_FAVORITES,
                title = getString(R.string.car_folder_all_favorites),
                playableTiles = tiles,
                subtitle = stationCountSubtitle(favorites.size),
                artworkUri = ArtworkContentProvider.playlistTileUri("all_favorites"),
                groupTitle = collectionsGroup,
            )
            CarPlaylists.collectionNames(favorites).forEach { name ->
                val count = CarPlaylists.collection(favorites, name).size
                items += folder(
                    id = MediaIds.playlist(name),
                    title = name,
                    playableTiles = tiles,
                    subtitle = stationCountSubtitle(count),
                    artworkUri = ArtworkContentProvider.playlistTileUri(name),
                    groupTitle = collectionsGroup,
                )
            }
        }
        val recentlyPlayedGroup = getString(R.string.favorites_recently_played)
        val recents = repo.recentsNow()
        recents.forEach { st ->
            items += st.toMediaItem(playable = false, groupTitle = recentlyPlayedGroup, resources = resources)
        }
        return items
    }

    private suspend fun buildCarPodcastsChildren(): List<MediaItem> {
        val items = mutableListOf<MediaItem>()
        val continueListeningGroup = getString(R.string.podcasts_continue_listening)
        val inProgress = podcastsRepo.recentProgress.first()
            .filter { !it.completed && it.positionMs > 0L }
            .take(5)
        inProgress.forEach { prog ->
            items += progressToBrowseItem(prog, groupTitle = continueListeningGroup)
        }

        val followingGroup = getString(R.string.podcasts_mode_following)
        val followed = podcastsRepo.followedShows.first()
        followed.forEach { show ->
            items += podcastShowFolder(
                feedUrl = show.feedUrl,
                title = show.title,
                author = show.author,
                artworkUrl = show.artworkUrl,
                groupTitle = followingGroup,
            )
        }

        val followedKeys = podcastsRepo.followedKeys.first()
        val cachedTop = podcastsRepo.cachedTop50()?.data
        val topShows = when {
            cachedTop != null -> cachedTop
            items.isNotEmpty() -> {
                refreshTopPodcastsInBackground()
                emptyList()
            }
            else -> {
                val loaded = withTimeoutOrNull(PODCAST_TOP_SHOWS_BROWSE_TIMEOUT_MS) {
                    runCatching { podcastsRepo.loadTop50(forceRefresh = false).data }.getOrNull()
                }
                if (loaded == null) refreshTopPodcastsInBackground()
                loaded.orEmpty()
            }
        }
        val topShowsGroup = getString(R.string.car_group_top_shows)
        topShows
            .filterNot { podcastsRepo.isFollowedKey(it.feedUrl, followedKeys) }
            .take(12)
            .forEach { summary ->
                items += podcastShowFolder(
                    feedUrl = summary.feedUrl,
                    title = summary.title,
                    author = summary.author,
                    artworkUrl = summary.artworkUrl,
                    groupTitle = topShowsGroup,
                )
            }
        return items
    }

    private fun refreshTopPodcastsInBackground() {
        if (topPodcastsRefreshJob?.isActive == true) return
        topPodcastsRefreshJob = scope.launch {
            val result = runCatching { podcastsRepo.loadTop50(forceRefresh = false) }.getOrNull()
            if (!result?.data.isNullOrEmpty()) {
                notifyCarPodcastsChanged()
            }
        }
    }

    private suspend fun buildCarPodcastShowEpisodes(feedUrl: String): List<MediaItem> {
        val feed = podcastsRepo.cachedFeed(feedUrl)
            ?: withTimeout(PODCAST_FEED_BROWSE_TIMEOUT_MS) { podcastsRepo.fetchFeed(feedUrl) }
        val progressMap = podcastsRepo.observeProgressForFeed(feed.canonicalFeedUrl).first()
        val locale = currentLocale()
        return feed.episodes.take(CAR_LIST_SIZE).map { ep ->
            val prog = progressMap[ep.episodeId]
            val playback = PodcastEpisodePlayback(
                feedUrl = feed.canonicalFeedUrl,
                episodeId = ep.episodeId,
                title = ep.title,
                showTitle = feed.show.title,
                author = feed.show.author,
                audioUrl = ep.audioUrl,
                artworkUrl = ep.artworkUrl ?: feed.show.artworkUrl,
                durationMs = ep.durationMs,
            )
            val subtitle = buildList {
                if (ep.publishedAtMs > 0L) add(formatCarPodcastDate(resources, ep.publishedAtMs, locale))
                when {
                    prog?.completed == true -> add(getString(R.string.podcasts_episode_played))
                    prog != null && prog.positionMs > 0L -> {
                        val rem = (prog.effectiveDurationMs - prog.positionMs).coerceAtLeast(0L)
                        add(
                            if (rem > 0L) getString(R.string.podcasts_time_left, formatCarDuration(resources, rem))
                            else formatCarDuration(resources, ep.durationMs),
                        )
                    }
                    ep.durationMs > 0L -> add(formatCarDuration(resources, ep.durationMs))
                }
            }.joinToString(" · ").ifEmpty { feed.show.title }
            playback.toMediaItem(
                resources = resources,
                playable = false,
                subtitleOverride = subtitle,
                progressFraction = prog?.progressFraction,
                completed = prog?.completed == true,
            )
        }
    }

    private suspend fun buildRecentRootItems(): List<MediaItem> {
        recentResumablePodcastIfNewer()?.let { (ep, _) ->
            val prog = runCatching { podcastsRepo.getProgress(ep.feedUrl, ep.episodeId, ep.audioUrl) }.getOrNull()
            return listOf(
                ep.toMediaItem(
                    resources = resources,
                    playable = false,
                    progressFraction = prog?.progressFraction,
                    completed = prog?.completed == true,
                ),
            )
        }
        return wheelQueue()?.current?.let { listOf(it.toMediaItem(playable = false, resources = resources)) }
            ?: repo.recentsNow().take(1).map { it.toMediaItem(playable = false, resources = resources) }
    }

    private suspend fun recentResumablePodcastIfNewer(): Pair<PodcastEpisodePlayback, Long>? {
        val start = prefsRepo.carPrefs.first().wheelStart
        val latestInProgress = podcastsRepo.recentProgress.first()
            .firstOrNull { !it.completed && it.positionMs > 0L }
            ?: return null
        val hasRadioQueue = wheelQueue() != null
        if (start != WheelStart.LastStation && hasRadioQueue) return null
        val latestRadioAt = repo.latestRecentPlayedAt() ?: 0L
        if (hasRadioQueue && latestInProgress.lastPlayedAt <= latestRadioAt) return null
        val ep = PodcastEpisodePlayback(
            feedUrl = latestInProgress.feedUrl,
            episodeId = latestInProgress.episodeId,
            title = latestInProgress.title,
            showTitle = latestInProgress.showTitle,
            author = null,
            audioUrl = latestInProgress.audioUrl,
            artworkUrl = latestInProgress.artworkUrl,
            durationMs = latestInProgress.effectiveDurationMs,
        )
        return ep to latestInProgress.positionMs.coerceAtLeast(0L)
    }

    private suspend fun resolvePodcastEpisode(mediaId: String): PodcastEpisodePlayback? {
        val (feedUrl, episodeId) = MediaIds.podcastEpisodeKey(mediaId) ?: return null
        val feed = podcastsRepo.cachedFeed(feedUrl)
        val epFromFeed = feed?.episodes?.firstOrNull { it.episodeId == episodeId }
        if (feed != null && epFromFeed != null) {
            return PodcastEpisodePlayback(
                feedUrl = feed.canonicalFeedUrl,
                episodeId = epFromFeed.episodeId,
                title = epFromFeed.title,
                showTitle = feed.show.title,
                author = feed.show.author,
                audioUrl = epFromFeed.audioUrl,
                artworkUrl = epFromFeed.artworkUrl ?: feed.show.artworkUrl,
                durationMs = epFromFeed.durationMs,
            )
        }
        val targetKey = FeedUrlNormalizer.schemeAgnosticKey(feedUrl)
        val prog = podcastsRepo.getProgress(feedUrl, episodeId, audioUrl = null)
            ?: podcastsRepo.recentProgress.first().firstOrNull {
                it.episodeId == episodeId && FeedUrlNormalizer.schemeAgnosticKey(it.feedUrl) == targetKey
            }
        return prog?.let {
            PodcastEpisodePlayback(
                feedUrl = it.feedUrl,
                episodeId = it.episodeId,
                title = it.title,
                showTitle = it.showTitle,
                author = null,
                audioUrl = it.audioUrl,
                artworkUrl = it.artworkUrl,
                durationMs = it.effectiveDurationMs,
            )
        }
    }

    private suspend fun resolvePodcastEpisodeForBrowse(mediaId: String): MediaItem? {
        val ep = resolvePodcastEpisode(mediaId) ?: return null
        val prog = runCatching { podcastsRepo.getProgress(ep.feedUrl, ep.episodeId, ep.audioUrl) }.getOrNull()
        return ep.toMediaItem(
            resources = resources,
            playable = false,
            progressFraction = prog?.progressFraction,
            completed = prog?.completed == true,
        )
    }

    private suspend fun podcastShowQueue(ep: PodcastEpisodePlayback, playable: Boolean): Pair<List<MediaItem>, Int> {
        val feed = podcastsRepo.cachedFeed(ep.feedUrl)
        if (feed != null) {
            val episodes = feed.episodes.take(CAR_LIST_SIZE)
            val idx = episodes.indexOfFirst { it.episodeId == ep.episodeId }
            if (idx >= 0) {
                val items = episodes.mapIndexed { i, item ->
                    if (i == idx) {
                        ep.toMediaItem(playable = playable, resources = resources)
                    } else {
                        PodcastEpisodePlayback(
                            feedUrl = feed.canonicalFeedUrl,
                            episodeId = item.episodeId,
                            title = item.title,
                            showTitle = feed.show.title,
                            author = feed.show.author,
                            audioUrl = item.audioUrl,
                            artworkUrl = item.artworkUrl ?: feed.show.artworkUrl,
                            durationMs = item.durationMs,
                        ).toMediaItem(playable = playable, resources = resources)
                    }
                }
                return items to idx
            }
        }
        return listOf(ep.toMediaItem(playable = playable, resources = resources)) to 0
    }

    private suspend fun buildCarExploreChildren(): List<MediaItem> {
        val items = mutableListOf<MediaItem>()
        items += surpriseMeItem(groupTitle = getString(R.string.favorites_quick_play))

        val moodGroup = getString(R.string.car_group_browse_by_mood)
        GenreCatalog.MOODS.forEach { mood ->
            items += folder(
                id = MediaIds.genre(mood.tag),
                title = carGenreDisplayLabel(resources, mood.tag, mood.label),
                artworkUri = ArtworkContentProvider.moodTileUri(mood.tag),
                groupTitle = moodGroup,
            )
        }

        val locale = currentLocale()
        val countriesGroup = getString(R.string.car_group_countries)
        carCountryCodes().take(8).forEach { code ->
            items += folder(
                id = MediaIds.country(code),
                title = CountryNames.displayName(code, locale),
                artworkUri = ArtworkContentProvider.countryTileUri(code),
                groupTitle = countriesGroup,
            )
        }

        val moreGroup = getString(R.string.car_group_more)
        items += folder(
            id = MediaIds.GENRES,
            title = getString(R.string.car_folder_all_genres),
            browsableTiles = true,
            artworkUri = ArtworkContentProvider.genreTileUri("genres"),
            groupTitle = moreGroup,
        )
        items += folder(
            id = MediaIds.COUNTRIES,
            title = getString(R.string.car_folder_all_countries),
            browsableTiles = true,
            artworkUri = ArtworkContentProvider.countryTileUri("ALL"),
            groupTitle = moreGroup,
        )
        return items
    }

    private suspend fun carSearchItems(query: String): List<MediaItem> {
        val items = mutableListOf<MediaItem>()
        val stations = voiceCandidates(query)
        if (stations.isNotEmpty()) lastCarSearchStations = stations
        val stationsGroup = getString(R.string.car_group_stations)
        stations.forEach { st ->
            items += st.toMediaItem(playable = false, groupTitle = stationsGroup, resources = resources)
        }
        val clean = query.trim()
        if (clean.length >= 2) {
            val podcastsGroup = getString(R.string.nav_podcasts)
            val matchingShows = podcastsRepo.followedShows.first().filter { show ->
                show.title.contains(clean, ignoreCase = true) ||
                    show.author?.contains(clean, ignoreCase = true) == true
            }.take(5)
            matchingShows.forEach { show ->
                items += podcastShowFolder(
                    feedUrl = show.feedUrl,
                    title = show.title,
                    author = show.author,
                    artworkUrl = show.artworkUrl,
                    groupTitle = podcastsGroup,
                )
            }
        }
        return items
    }

    private suspend fun pickSurpriseResolution(): Resolution? {
        val favorites = favoritesNow().map { it.station }
        val recents = repo.recentsNow()
        val recentIds = recents.take(6).map { it.id }
        val currentId = activePlayer.currentMediaItem?.mediaId?.let(MediaIds::stationId)
        val cachedTrending = runCatching {
            categoryStations(tag = null, countryCode = carCountryCodes().firstOrNull())
        }.getOrDefault(emptyList())
        val pool = (cachedTrending + favorites + recents).distinctBy { it.id }
        val picked = SurprisePicker.pick(pool, recentIds, currentId) ?: return null
        return Resolution(picked, pool)
    }

    private suspend fun latestResumablePodcast(): PodcastEpisodePlayback? {
        val prog = podcastsRepo.recentProgress.first()
            .firstOrNull { !it.completed && it.positionMs > 0L }
            ?: podcastsRepo.recentProgress.first().firstOrNull()
            ?: return null
        return PodcastEpisodePlayback(
            feedUrl = prog.feedUrl,
            episodeId = prog.episodeId,
            title = prog.title,
            showTitle = prog.showTitle,
            author = null,
            audioUrl = prog.audioUrl,
            artworkUrl = prog.artworkUrl,
            durationMs = prog.effectiveDurationMs,
        )
    }

    private fun progressToBrowseItem(prog: EpisodeProgress, groupTitle: String): MediaItem {
        val rem = (prog.effectiveDurationMs - prog.positionMs).coerceAtLeast(0L)
        val sub = if (rem > 0L) {
            "${prog.showTitle} · ${getString(R.string.podcasts_time_left, formatCarDuration(resources, rem))}"
        } else {
            prog.showTitle
        }
        val ep = PodcastEpisodePlayback(
            feedUrl = prog.feedUrl,
            episodeId = prog.episodeId,
            title = prog.title,
            showTitle = prog.showTitle,
            author = null,
            audioUrl = prog.audioUrl,
            artworkUrl = prog.artworkUrl,
            durationMs = prog.effectiveDurationMs,
        )
        return ep.toMediaItem(
            resources = resources,
            playable = false,
            groupTitle = groupTitle,
            subtitleOverride = sub,
            progressFraction = prog.progressFraction,
            completed = prog.completed,
        )
    }

    private fun surpriseMeItem(groupTitle: String? = null): MediaItem {
        val title = getString(R.string.explore_chip_surprise_me)
        return MediaItem.Builder()
            .setMediaId(MediaIds.SURPRISE_ME)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setDisplayTitle(title)
                    .setSubtitle(getString(R.string.car_surprise_me_subtitle))
                    .setArtworkUri(ArtworkContentProvider.actionTileUri("surprise"))
                    .setIsPlayable(true)
                    .setIsBrowsable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                    .setExtras(
                        Bundle().apply {
                            putInt(
                                CarMediaExtras.CONTENT_STYLE_SINGLE_ITEM_HINT,
                                CarMediaExtras.CONTENT_STYLE_LIST_ITEM,
                            )
                            if (!groupTitle.isNullOrBlank()) {
                                putString(CarMediaExtras.CONTENT_STYLE_GROUP_TITLE_HINT, groupTitle)
                            }
                        },
                    )
                    .build(),
            )
            .build()
    }

    private fun podcastShowFolder(
        feedUrl: String,
        title: String,
        author: String?,
        artworkUrl: String?,
        groupTitle: String? = null,
    ): MediaItem =
        MediaItem.Builder()
            .setMediaId(MediaIds.podcastShow(feedUrl))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setDisplayTitle(title)
                    .setSubtitle(author?.takeIf { it.isNotBlank() })
                    .setArtworkUri(ArtworkContentProvider.toExternalArtworkUri(artworkUrl))
                    .setIsBrowsable(true)
                    .setIsPlayable(false)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST)
                    .setExtras(
                        Bundle().apply {
                            putInt(CarMediaExtras.CONTENT_STYLE_PLAYABLE_HINT, CarMediaExtras.CONTENT_STYLE_LIST_ITEM)
                            if (!groupTitle.isNullOrBlank()) {
                                putString(CarMediaExtras.CONTENT_STYLE_GROUP_TITLE_HINT, groupTitle)
                            }
                        },
                    )
                    .build(),
            )
            .build()

    private fun stationCountSubtitle(count: Int): String =
        formatCarStationCount(resources, count)

    /** Returns the browsable folder item for [mediaId], so [MediaLibrarySession.Callback.onSubscribe] accepts it. */
    private fun folderItem(mediaId: String, tiles: Boolean): MediaItem? {
        val playlist = MediaIds.playlistName(mediaId)
        val country = MediaIds.countryCode(mediaId)
        val tag = MediaIds.genreTag(mediaId)
        return when {
            mediaId == MediaIds.ROOT -> folder(MediaIds.ROOT, getString(R.string.app_name))
            mediaId == MediaIds.RECENT_ROOT -> folder(MediaIds.RECENT_ROOT, getString(R.string.app_name))
            mediaId == MediaIds.PRESETS -> folder(
                MediaIds.PRESETS,
                getString(R.string.car_tab_home),
                playableTiles = tiles,
                artworkUri = ArtworkContentProvider.tabIconUri("home"),
            )
            mediaId == MediaIds.PLAYLISTS -> folder(
                MediaIds.PLAYLISTS,
                getString(R.string.car_tab_library),
                browsableTiles = tiles,
                artworkUri = ArtworkContentProvider.tabIconUri("library"),
            )
            mediaId == MediaIds.PODCASTS -> folder(
                MediaIds.PODCASTS,
                getString(R.string.nav_podcasts),
                browsableTiles = true,
                artworkUri = ArtworkContentProvider.tabIconUri("podcasts"),
                mediaType = MediaMetadata.MEDIA_TYPE_FOLDER_PODCASTS,
            )
            mediaId == MediaIds.ALL_FAVORITES -> folder(
                MediaIds.ALL_FAVORITES,
                getString(R.string.car_folder_all_favorites),
                playableTiles = tiles,
                artworkUri = ArtworkContentProvider.playlistTileUri("all_favorites"),
            )
            mediaId == MediaIds.RECENTS -> folder(MediaIds.RECENTS, getString(R.string.car_folder_recents))
            mediaId == MediaIds.BROWSE -> folder(
                MediaIds.BROWSE,
                getString(R.string.nav_explore),
                browsableTiles = true,
                artworkUri = ArtworkContentProvider.tabIconUri("explore"),
            )
            mediaId == MediaIds.COUNTRIES -> folder(
                MediaIds.COUNTRIES,
                getString(R.string.car_folder_all_countries),
                browsableTiles = true,
                artworkUri = ArtworkContentProvider.countryTileUri("ALL"),
            )
            mediaId == MediaIds.GENRES -> folder(
                MediaIds.GENRES,
                getString(R.string.car_folder_all_genres),
                browsableTiles = true,
                artworkUri = ArtworkContentProvider.genreTileUri("genres"),
            )
            playlist != null -> folder(mediaId, playlist, playableTiles = tiles, artworkUri = ArtworkContentProvider.playlistTileUri(playlist))
            country != null -> folder(mediaId, CountryNames.displayName(country, currentLocale()), artworkUri = ArtworkContentProvider.countryTileUri(country))
            tag != null -> folder(
                mediaId,
                carGenreDisplayLabel(resources, tag, GenreCatalog.labelFor(tag) ?: tag),
                artworkUri = ArtworkContentProvider.genreTileUri(tag),
            )
            else -> null
        }
    }

    /**
     * A browsable folder. [playableTiles] shows its stations as artwork tiles and
     * [browsableTiles] its subfolders; otherwise the root's row style applies.
     */
    private fun folder(
        id: String,
        title: String,
        playableTiles: Boolean = false,
        browsableTiles: Boolean = false,
        subtitle: String? = null,
        artworkUri: android.net.Uri? = null,
        groupTitle: String? = null,
        mediaType: Int = MediaMetadata.MEDIA_TYPE_FOLDER_RADIO_STATIONS,
    ) = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setArtworkUri(artworkUri)
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(mediaType)
                .apply {
                    val extras = Bundle().apply {
                        if (playableTiles) putInt(CarMediaExtras.CONTENT_STYLE_PLAYABLE_HINT, CarMediaExtras.CONTENT_STYLE_GRID_ITEM)
                        if (browsableTiles) putInt(CarMediaExtras.CONTENT_STYLE_BROWSABLE_HINT, CarMediaExtras.CONTENT_STYLE_GRID_ITEM)
                        if (!groupTitle.isNullOrBlank()) {
                            putString(CarMediaExtras.CONTENT_STYLE_GROUP_TITLE_HINT, groupTitle)
                        }
                    }
                    if (!extras.isEmpty) setExtras(extras)
                }
                .build(),
        )
        .build()

    private fun paged(items: List<MediaItem>, page: Int, pageSize: Int): ImmutableList<MediaItem> {
        val size = if (pageSize <= 0) items.size else pageSize
        val safePage = page.coerceAtLeast(0)
        return ImmutableList.copyOf(items.drop(safePage * size).take(size))
    }

    companion object {
        internal const val SLEEP_SETUP_NOTIFICATION_ID = 8703
        internal const val SLEEP_SETUP_CHANNEL = "sleep_timer_setup"
        private const val STALE_PAUSE_MS = 30_000L
        private const val MAX_PAUSE_TIMESHIFT_MS = 75_000L
        private const val PODCAST_SEEK_BACK_MS = 15_000L
        private const val PODCAST_SEEK_FORWARD_MS = 30_000L
        private const val PODCAST_PROGRESS_SAVE_MS = 5_000L
        private const val PODCAST_TOP_SHOWS_BROWSE_TIMEOUT_MS = 4_000L
        private const val PODCAST_FEED_BROWSE_TIMEOUT_MS = 8_000L
        private const val USAGE_FLUSH_MS = 30_000L
        private const val EXTERNAL_STATION_GRACE_MS = 1_500L
        private const val EXTERNAL_ICECAST_GRACE_MS = 4_000L
        private const val EXTERNAL_NOW_PLAYING_POLL_MS = 20_000L
        private const val SONG_IDENTIFY_FOCUS_GRACE_MS = 15_000L
        private const val MAX_METADATA_LOGS_PER_STATION = 6

        /** Embedded covers above this are skipped (the iTunes lookup runs instead): they travel over session IPC. */
        private const val MAX_EMBEDDED_ART_BYTES = 512 * 1024
        private const val CAR_LIST_SIZE = 40
        private const val MAX_CAR_COUNTRIES = 12
        private const val BAD_SOURCE_FAILOVER_TIMEOUT_MS = 2_500L
        private val CAR_PODCAST_SPEEDS = floatArrayOf(1.0f, 1.25f, 1.5f, 2.0f, 0.75f)
    }
}

internal fun formatArtworkMissDetail(
    track: app.openradio.domain.TrackInfo,
    result: ArtworkLookup,
): Pair<String, String>? = when (result) {
    is ArtworkLookup.Found -> null
    is ArtworkLookup.NoMatch -> "no_match" to
        "itunes_no_match artist=${track.artist.orEmpty().trim().take(60)} title=${track.title.trim().take(60)}"
    is ArtworkLookup.Failed -> "error" to
        "itunes_error ${result.reason.trim().take(80)} artist=${track.artist.orEmpty().trim().take(40)} title=${track.title.trim().take(40)}"
}
