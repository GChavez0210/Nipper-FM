package app.openradio.playback

import android.content.ComponentName
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import androidx.media3.session.SessionToken
import app.openradio.domain.CastErrorDetail
import app.openradio.domain.FailureKind
import app.openradio.domain.OutputCapabilities
import app.openradio.domain.PlaybackErrorClassifier
import app.openradio.domain.PlaybackErrorDetail
import app.openradio.domain.PlaybackStatus
import app.openradio.domain.PlaybackStatusRules
import app.openradio.domain.PodcastEpisodePlayback
import app.openradio.domain.RecoveryPhase
import app.openradio.domain.Station
import app.openradio.domain.StreamFeed
import app.openradio.domain.TimeShiftSnapshot
import app.openradio.domain.TrackInfoParser
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.guava.await

data class SignalInfo(
    val codec: String? = null,
    /** kbps; [bitrateFromDirectory] marks values that come from the station listing, not the stream. */
    val bitrateKbps: Int? = null,
    val bitrateFromDirectory: Boolean = false,
    val bufferedMs: Long? = null,
    val route: String? = null,
)

data class LivePosition(
    val positionMs: Long,
    val windowMs: Long,
    val fromDeviceBuffer: Boolean = false,
) {
    val behindLiveMs: Long get() = (windowMs - positionMs).coerceAtLeast(0)
    val atLiveEdge: Boolean get() = behindLiveMs < 3_000
}

data class PodcastPosition(val positionMs: Long, val durationMs: Long)

data class PlayerUiState(
    val connected: Boolean = false,
    val station: Station? = null,
    val podcastEpisode: PodcastEpisodePlayback? = null,
    val status: PlaybackStatus = PlaybackStatus.None,
    /** "Artist - Title" (or just the title) from in-stream metadata. */
    val trackTitle: String? = null,
    val trackArtist: String? = null,
    val trackSong: String? = null,
    /** Cover art for the current song, when the stream or a lookup supplied one. */
    val trackArtworkUrl: String? = null,
    /** Embedded ID3 APIC cover art bytes for the current song (in-process only; never cast). */
    val trackArtwork: EmbeddedArtwork? = null,
    val isPlaying: Boolean = false,
    /** True when the current stream exposes a native seekable live window (e.g. HLS DVR). */
    val seekableLive: Boolean = false,
    /** On-device PCM time-shift buffer state for non-seekable Icecast/Shoutcast streams. */
    val timeShift: TimeShiftSnapshot = TimeShiftSnapshot(),
    val playbackSpeed: Float = 1f,
    val sleepEndsAtMs: Long = 0L,
    /** Sleep is waiting for the current track to end ([sleepEndsAtMs] is then only the safety cap). */
    val sleepAtEndOfTrack: Boolean = false,
    val volumeTrimDb: Int = 0,
    /** Measured network bytes since the current station started (refreshed every ~30 s). */
    val sessionBytes: Long = 0L,
    val recoveryAttempt: Int = 0,
    val recoveryMax: Int = 0,
    val errorMessage: String? = null,
    val errorDetail: PlaybackErrorDetail? = null,
    val wifiOnlyBlocked: Boolean = false,
    val audioSessionId: Int = 0,
    val signal: SignalInfo = SignalInfo(),
    val castSupported: Boolean = false,
    val isCastingRemote: Boolean = false,
    val castDeviceName: String? = null,
    val castError: CastErrorDetail? = null,
    val outputCapabilities: OutputCapabilities = OutputCapabilities(),
) {
    val isPodcast: Boolean get() = podcastEpisode != null
    val hasActiveMedia: Boolean get() = station != null || podcastEpisode != null
    val canTimeShiftLive: Boolean get() = outputCapabilities.canTimeShiftLive
}

@OptIn(UnstableApi::class)
/** Phone-side MediaController wrapper: one StateFlow that mirrors the service's session. */
class PlaybackConnection(private val context: Context) {
    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private var controller: MediaController? = null
    private var connecting = false
    private val queued = mutableListOf<(MediaController) -> Unit>()
    private var cachedArtwork: EmbeddedArtwork? = null

    fun connect() {
        if (controller != null || connecting) return
        connecting = true
        val token = SessionToken(context, ComponentName(context, RadioService::class.java))
        val future = MediaController.Builder(context, token)
            .setListener(object : MediaController.Listener {
                override fun onExtrasChanged(controller: MediaController, extras: Bundle) = refresh()
            })
            .buildAsync()
        future.addListener({
            val c = runCatching { future.get() }.getOrNull()
            connecting = false
            if (c != null) {
                controller = c
                c.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) = refresh()
                })
                refresh()
                queued.forEach { it(c) }
                queued.clear()
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun withController(block: (MediaController) -> Unit) {
        val c = controller
        if (c != null) block(c) else {
            queued += block
            connect()
        }
    }

    fun play(station: Station) = withController {
        it.setMediaItem(station.toMediaItem(playable = true))
        it.prepare()
        it.play()
    }

    fun playPodcast(episode: PodcastEpisodePlayback, startPositionMs: Long = C.TIME_UNSET) = withController { c ->
        val item = episode.toMediaItem(playable = true)
        if (startPositionMs != C.TIME_UNSET) {
            c.setMediaItem(item, startPositionMs)
        } else {
            c.setMediaItem(item)
        }
        c.prepare()
        c.play()
    }

    /** Loads [station] into the player ready to start without auto-playing (for Last Station shortcut). */
    fun prepareReady(station: Station) = withController {
        if (it.currentMediaItem?.mediaId != MediaIds.station(station.id)) {
            it.playWhenReady = false
            it.setMediaItem(station.toMediaItem(playable = true))
            it.prepare()
        }
    }

    fun updateStationLogo(stationId: String, customLogoUrl: String?) = withController { c ->
        c.sendCustomCommand(
            SessionCommand(SessionKeys.CMD_UPDATE_STATION_LOGO, Bundle.EMPTY),
            Bundle().apply {
                putString(SessionKeys.ARG_STATION_ID, stationId)
                putString(SessionKeys.ARG_CUSTOM_LOGO_URL, customLogoUrl)
            },
        )
    }

    fun retryCurrent() = withController { c ->
        c.prepare()
        c.play()
    }

    fun allowMobileDataOnce() = withController { c ->
        c.sendCustomCommand(
            SessionCommand(SessionKeys.CMD_MOBILE_OVERRIDE, Bundle.EMPTY),
            Bundle.EMPTY,
        )
    }

    fun selectStreamFeed(feed: StreamFeed) = withController { c ->
        c.sendCustomCommand(
            SessionCommand(SessionKeys.CMD_SELECT_FEED, Bundle.EMPTY),
            Bundle().apply {
                putString(SessionKeys.ARG_FEED_URL, feed.streamUrl)
                putString(SessionKeys.ARG_FEED_CODEC, feed.codec)
                putInt(SessionKeys.ARG_FEED_BITRATE, feed.bitrateKbps)
                putBoolean(SessionKeys.ARG_FEED_HLS, feed.isHls)
            },
        )
    }

    fun togglePlayPause() = withController { c ->
        val s = _state.value
        when {
            s.wifiOnlyBlocked -> allowMobileDataOnce()
            s.status == PlaybackStatus.Unavailable || s.status == PlaybackStatus.Reconnecting && !c.playWhenReady -> {
                c.prepare(); c.play()
            }
            c.playbackState == Player.STATE_ENDED -> {
                c.seekTo(0L); c.prepare(); c.play()
            }
            c.playWhenReady -> c.pause()
            else -> { c.prepare(); c.play() }
        }
    }

    /** Pauses active radio/podcast playback without waking an unconnected service. */
    fun pauseIfPlaying() {
        val c = controller ?: return
        if (c.playWhenReady || c.isPlaying) c.pause()
    }

    fun setPlaybackSpeed(speed: Float) = withController { c ->
        c.setPlaybackSpeed(speed.coerceIn(0.5f, 3.0f))
    }

    fun seekToPosition(positionMs: Long) = withController { c ->
        val dur = c.duration
        val clamped = if (dur != C.TIME_UNSET && dur > 0L) positionMs.coerceIn(0L, dur) else positionMs.coerceAtLeast(0L)
        c.seekTo(clamped)
    }

    private fun liveWindowMs(c: MediaController): Long {
        val tl = c.currentTimeline
        if (tl.isEmpty) return 0L
        val w = tl.getWindow(c.currentMediaItemIndex, androidx.media3.common.Timeline.Window())
        return seekableLiveWindowMs(w.durationMs, w.defaultPositionMs)
    }

    fun seekBack(ms: Long = 15_000) = withController { c ->
        val s = _state.value
        if (!s.isPodcast && !s.seekableLive && s.timeShift.active) {
            c.sendCustomCommand(
                SessionCommand(SessionKeys.CMD_TIMESHIFT_SEEK_BACK, Bundle.EMPTY),
                Bundle().apply { putLong(SessionKeys.ARG_DELTA_MS, ms) },
            )
            return@withController
        }
        val win = if (s.isPodcast) 0L else liveWindowMs(c)
        val base = if (win > 0L) c.currentPosition.coerceAtMost(win) else c.currentPosition
        c.seekTo((base - ms).coerceAtLeast(0))
    }

    fun seekForward(ms: Long = 30_000) = withController { c ->
        val s = _state.value
        if (!s.isPodcast && !s.seekableLive && s.timeShift.active) {
            c.sendCustomCommand(
                SessionCommand(SessionKeys.CMD_TIMESHIFT_SEEK_FORWARD, Bundle.EMPTY),
                Bundle().apply { putLong(SessionKeys.ARG_DELTA_MS, ms) },
            )
            return@withController
        }
        val win = (if (s.isPodcast) 0L else liveWindowMs(c)).takeIf { it > 0L } ?: c.duration
        val target = c.currentPosition + ms
        c.seekTo(if (win != C.TIME_UNSET && win > 0L) target.coerceAtMost(win) else target)
    }

    fun seekToFraction(fraction: Float) = withController { c ->
        val s = _state.value
        val f = fraction.coerceIn(0f, 1f)
        if (!s.isPodcast && !s.seekableLive && s.timeShift.active) {
            c.sendCustomCommand(
                SessionCommand(SessionKeys.CMD_TIMESHIFT_SEEK_FRACTION, Bundle.EMPTY),
                Bundle().apply { putFloat(SessionKeys.ARG_FRACTION, f) },
            )
            return@withController
        }
        val win = (if (s.isPodcast) 0L else liveWindowMs(c)).takeIf { it > 0L } ?: c.duration
        if (win != C.TIME_UNSET && win > 0L) c.seekTo((win * f).toLong())
    }

    fun jumpToLive() = withController { c ->
        val s = _state.value
        if (!s.isPodcast && !s.seekableLive && s.timeShift.active) {
            c.sendCustomCommand(
                SessionCommand(SessionKeys.CMD_TIMESHIFT_GO_LIVE, Bundle.EMPTY),
                Bundle.EMPTY,
            )
            return@withController
        }
        c.seekToDefaultPosition()
    }

    fun setSleepTimer(minutes: Int?) = withController { c ->
        c.sendCustomCommand(
            SessionCommand(SessionKeys.CMD_SLEEP, Bundle.EMPTY),
            Bundle().apply { putInt(SessionKeys.ARG_MINUTES, minutes ?: 0) },
        )
    }

    fun addSleepMinutes(extraMinutes: Int = 15) = withController { c ->
        c.sendCustomCommand(
            SessionCommand(SessionKeys.CMD_SLEEP_ADD, Bundle.EMPTY),
            Bundle().apply { putInt(SessionKeys.ARG_MINUTES, extraMinutes) },
        )
    }

    /** Stops playback when the stream's current track ends (needs track metadata). */
    fun sleepAtEndOfTrack() = withController { c ->
        c.sendCustomCommand(SessionCommand(SessionKeys.CMD_SLEEP_END_OF_TRACK, Bundle.EMPTY), Bundle.EMPTY)
    }

    /** Sets and remembers the current station's volume trim in whole dB. */
    fun setVolumeTrim(db: Int) = withController { c ->
        c.sendCustomCommand(
            SessionCommand(SessionKeys.CMD_SET_VOLUME_TRIM, Bundle.EMPTY),
            Bundle().apply { putInt(SessionKeys.ARG_TRIM_DB, db) },
        )
    }

    fun disconnectCast() = withController { c ->
        c.sendCustomCommand(
            SessionCommand(SessionKeys.CMD_DISCONNECT_CAST, Bundle.EMPTY),
            Bundle.EMPTY,
        )
    }

    fun playOnPhone() = withController { c ->
        c.sendCustomCommand(
            SessionCommand(SessionKeys.CMD_PLAY_ON_PHONE, Bundle.EMPTY),
            Bundle.EMPTY,
        )
    }

    fun clearCastError() = withController { c ->
        c.sendCustomCommand(
            SessionCommand(SessionKeys.CMD_CLEAR_CAST_ERROR, Bundle.EMPTY),
            Bundle.EMPTY,
        )
    }

    /**
     * Briefly relaxes audio-focus pausing so an external song-recognition app (Shazam, SoundHound,
     * Google Song Search) can listen while the current live station keeps playing.
     */
    suspend fun prepareForSongIdentification(): Boolean {
        val c = controller ?: return false
        return c.sendCustomCommand(
            SessionCommand(SessionKeys.CMD_PREPARE_SONG_IDENTIFY, Bundle.EMPTY),
            Bundle.EMPTY,
        ).await().resultCode == SessionResult.RESULT_SUCCESS
    }

    /** Restores normal audio-focus handling once the user returns from a song-recognition app. */
    fun finishSongIdentification() = withController { c ->
        c.sendCustomCommand(
            SessionCommand(SessionKeys.CMD_FINISH_SONG_IDENTIFY, Bundle.EMPTY),
            Bundle.EMPTY,
        )
    }

    fun livePosition(): LivePosition? {
        val c = controller ?: return null
        val s = _state.value
        if (s.isPodcast) return null
        if (s.seekableLive) {
            val win = liveWindowMs(c)
            if (win > 0L) return LivePosition(c.currentPosition.coerceIn(0, win), win, fromDeviceBuffer = false)
        }
        if (s.timeShift.active && s.timeShift.windowMs > 0L) {
            return LivePosition(
                positionMs = s.timeShift.positionMs,
                windowMs = s.timeShift.windowMs,
                fromDeviceBuffer = true,
            )
        }
        return null
    }

    fun podcastPosition(): PodcastPosition? {
        val c = controller ?: return null
        val ep = _state.value.podcastEpisode ?: return null
        val dur = c.duration.takeIf { it != C.TIME_UNSET && it > 0L } ?: ep.durationMs
        val pos = c.currentPosition.coerceAtLeast(0L)
        return PodcastPosition(pos, dur.coerceAtLeast(pos))
    }

    private fun refresh() {
        val c = controller ?: return
        val item = c.currentMediaItem
        val podcast = item?.toPodcastEpisode()
        val station = if (podcast == null) item?.toStation() else null
        val extras = c.sessionExtras
        val recovery = runCatching {
            RecoveryPhase.valueOf(extras.getString(SessionKeys.EXTRA_RECOVERY) ?: RecoveryPhase.Idle.name)
        }.getOrDefault(RecoveryPhase.Idle)
        val wifiBlocked = extras.getBoolean(SessionKeys.EXTRA_WIFI_BLOCKED, false)
        val deviceOnline = extras.getBoolean(SessionKeys.EXTRA_DEVICE_ONLINE, true)
        val failureKind = extras.getString(SessionKeys.EXTRA_FAILURE_KIND)?.let {
            runCatching { FailureKind.valueOf(it) }.getOrNull()
        }
        val audioSessionId = extras.getInt(SessionKeys.EXTRA_AUDIO_SESSION_ID, 0)

        val status = if (wifiBlocked && item != null) {
            PlaybackStatus.Unavailable
        } else {
            PlaybackStatusRules.derive(
                hasItem = item != null,
                playWhenReady = c.playWhenReady &&
                    c.playbackState != Player.STATE_ENDED &&
                    (c.playbackState != Player.STATE_IDLE || c.playerError != null),
                isReady = c.playbackState == Player.STATE_READY,
                isBuffering = c.playbackState == Player.STATE_BUFFERING,
                hasError = c.playerError != null,
                recovery = recovery,
            )
        }

        // The session splits artist and song (see TrackInfoPlayer); rejoin them for history and copying.
        val track = if (station != null) {
            TrackInfoParser.parse(c.mediaMetadata.title?.toString(), c.mediaMetadata.artist?.toString(), station.name)
        } else {
            null
        }
        val (rawArtBytes, trackArt) = resolveTrackArtwork(
            mediaMetadata = c.mediaMetadata,
            station = station,
            itemArtworkUri = item?.mediaMetadata?.artworkUri?.toString(),
            hasTrack = track != null,
        )
        val trackArtwork = memoizeEmbeddedArtwork(item?.mediaId, rawArtBytes)

        val win = if (podcast == null) liveWindowMs(c) else 0L
        val seekable = item != null && podcast == null && c.isCurrentMediaItemLive && c.isCurrentMediaItemSeekable &&
            c.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM) &&
            win > 0L

        val timeShift = if (podcast == null && !seekable) {
            TimeShiftSnapshot(
                active = extras.getBoolean(SessionKeys.EXTRA_TIMESHIFT_ACTIVE, false),
                bufferedMs = extras.getLong(SessionKeys.EXTRA_TIMESHIFT_BUFFERED_MS, 0L),
                behindLiveMs = extras.getLong(SessionKeys.EXTRA_TIMESHIFT_BEHIND_MS, 0L),
                capacityMs = extras.getLong(SessionKeys.EXTRA_TIMESHIFT_CAPACITY_MS, 0L),
            )
        } else {
            TimeShiftSnapshot()
        }

        val httpStatusCode = extras.getInt(SessionKeys.EXTRA_HTTP_STATUS_CODE, 0).takeIf { it > 0 }
        val castSupported = extras.getBoolean(SessionKeys.EXTRA_CAST_SUPPORTED, false)
        val isCastingRemote = extras.getBoolean(SessionKeys.EXTRA_CAST_REMOTE, false)
        val castDeviceName = extras.getString(SessionKeys.EXTRA_CAST_DEVICE_NAME)
        val castErrorTitle = extras.getString(SessionKeys.EXTRA_CAST_ERROR_TITLE)
        val castError = if (castErrorTitle != null) {
            CastErrorDetail(
                title = castErrorTitle,
                message = extras.getString(SessionKeys.EXTRA_CAST_ERROR_MESSAGE).orEmpty(),
                canPlayOnPhone = extras.getBoolean(SessionKeys.EXTRA_CAST_ERROR_CAN_PLAY_LOCAL, true),
                canTryAlternateFeed = extras.getBoolean(SessionKeys.EXTRA_CAST_ERROR_CAN_TRY_ALT, false),
            )
        } else {
            null
        }
        val outputCapabilities = OutputCapabilities(
            isCastingRemote = isCastingRemote,
            isPodcast = podcast != null,
            seekableLive = seekable,
            timeShiftActive = timeShift.active,
        )
        val signal = readSignal(c, station, isCastingRemote, castDeviceName)
        val detail = if (status == PlaybackStatus.Unavailable || wifiBlocked) {
            PlaybackErrorClassifier.describe(
                failureKind = failureKind,
                deviceHasNetwork = deviceOnline,
                wifiOnlyBlocked = wifiBlocked,
                bitrateKbps = signal.bitrateKbps ?: station?.bitrate ?: 0,
                isPodcast = podcast != null,
                httpStatusCode = httpStatusCode,
            )
        } else {
            null
        }

        _state.value = PlayerUiState(
            connected = true,
            station = station,
            podcastEpisode = podcast,
            status = status,
            trackTitle = track?.display,
            trackArtist = track?.artist,
            trackSong = track?.title,
            trackArtworkUrl = trackArt,
            trackArtwork = trackArtwork,
            isPlaying = c.isPlaying,
            seekableLive = seekable,
            timeShift = timeShift,
            playbackSpeed = c.playbackParameters.speed,
            sleepEndsAtMs = extras.getLong(SessionKeys.EXTRA_SLEEP_ENDS_AT, 0L),
            sleepAtEndOfTrack = extras.getBoolean(SessionKeys.EXTRA_SLEEP_END_OF_TRACK, false),
            volumeTrimDb = extras.getInt(SessionKeys.EXTRA_VOLUME_TRIM_DB, 0),
            sessionBytes = extras.getLong(SessionKeys.EXTRA_SESSION_BYTES, 0L),
            recoveryAttempt = extras.getInt(SessionKeys.EXTRA_ATTEMPT, 0),
            recoveryMax = extras.getInt(SessionKeys.EXTRA_MAX_ATTEMPTS, 0),
            errorMessage = detail?.message ?: extras.getString(SessionKeys.EXTRA_MESSAGE)
                ?: if (status == PlaybackStatus.Unavailable) {
                    if (podcast != null) "This episode can't be played right now."
                    else "This station can't be played right now."
                } else {
                    null
                },
            errorDetail = detail,
            wifiOnlyBlocked = wifiBlocked,
            audioSessionId = audioSessionId,
            signal = signal,
            castSupported = castSupported,
            isCastingRemote = isCastingRemote,
            castDeviceName = castDeviceName,
            castError = castError,
            outputCapabilities = outputCapabilities,
        )
    }

    /** Re-reads signal details on demand (buffer level changes continuously). */
    fun signalSnapshot(): SignalInfo {
        val c = controller ?: return SignalInfo()
        val s = _state.value
        return readSignal(c, c.currentMediaItem?.toStation(), s.isCastingRemote, s.castDeviceName)
    }

    private fun readSignal(
        c: MediaController,
        station: Station?,
        isCastingRemote: Boolean = false,
        castDeviceName: String? = null,
    ): SignalInfo {
        val format = c.currentTracks.groups
            .firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
            ?.let { g -> (0 until g.length).firstOrNull { g.isTrackSelected(it) }?.let { g.getTrackFormat(it) } }
        val codec = format?.sampleMimeType?.let(::codecLabel) ?: station?.codec?.uppercase()?.takeIf { it != "UNKNOWN" }
        val streamKbps = format?.let { f -> listOf(f.averageBitrate, f.bitrate).firstOrNull { it > 0 } }?.div(1000)
        val dirKbps = station?.bitrate?.takeIf { it > 0 }?.let { if (it > 2000) it / 1000 else it }
        val route = if (isCastingRemote) {
            castDeviceName?.takeIf { it.isNotBlank() } ?: "Google Cast"
        } else {
            describeRoute(context)
        }
        return SignalInfo(
            codec = codec,
            bitrateKbps = streamKbps ?: dirKbps,
            bitrateFromDirectory = streamKbps == null && dirKbps != null,
            bufferedMs = c.takeIf { it.playbackState != Player.STATE_IDLE }?.totalBufferedDuration,
            route = route,
        )
    }

    private fun memoizeEmbeddedArtwork(mediaId: String?, bytes: ByteArray?): EmbeddedArtwork? {
        if (bytes == null || bytes.isEmpty()) {
            cachedArtwork = null
            return null
        }
        val key = "${mediaId.orEmpty()}:${bytes.size}"
        val existing = cachedArtwork
        if (existing != null && existing.key == key && existing.bytes.contentEquals(bytes)) {
            return existing
        }
        val created = EmbeddedArtwork(bytes.copyOf(), key)
        cachedArtwork = created
        return created
    }

    companion object {

        /**
         * Returns the seekable DVR window behind the live edge ([defaultPositionMs]),
         * excluding the HLS live holdback buffer between [defaultPositionMs] and [durationMs].
         */
        fun seekableLiveWindowMs(durationMs: Long, defaultPositionMs: Long): Long {
            if (durationMs == C.TIME_UNSET || durationMs <= 0L) return 0L
            return if (defaultPositionMs in 1..durationMs) defaultPositionMs else 0L
        }

        fun codecLabel(mime: String): String = when {
            mime.contains("mpeg", true) && !mime.contains("mp4", true) -> "MP3"
            mime.contains("mp4a", true) || mime.contains("aac", true) -> "AAC"
            mime.contains("opus", true) -> "Opus"
            mime.contains("vorbis", true) -> "Vorbis"
            mime.contains("flac", true) -> "FLAC"
            else -> mime.substringAfter('/').uppercase()
        }

        /** Best-effort label of where audio is going. Returns null when it cannot be determined. */
        fun describeRoute(context: Context): String? {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
            val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            fun has(vararg types: Int) = outputs.any { it.type in types }
            return when {
                has(AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) -> "Bluetooth"
                has(AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET) -> "USB audio"
                has(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET) -> "Headphones"
                Build.VERSION.SDK_INT >= 31 && has(AudioDeviceInfo.TYPE_BLE_HEADSET) -> "Bluetooth LE"
                has(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) -> "Phone speaker"
                else -> null
            }
        }
    }
}

/**
 * In-process holder for embedded ID3 APIC artwork bytes. Memoized in [PlaybackConnection] so
 * per-poll [PlayerUiState] updates keep the same reference and avoid recomposition/decode churn.
 */
class EmbeddedArtwork(val bytes: ByteArray, val key: String) {
    override fun equals(other: Any?): Boolean =
        this === other || (other is EmbeddedArtwork && key == other.key && bytes.contentEquals(other.bytes))

    override fun hashCode(): Int = 31 * key.hashCode() + bytes.contentHashCode()
}

internal fun resolveTrackArtwork(
    mediaMetadata: androidx.media3.common.MediaMetadata,
    station: Station?,
    itemArtworkUri: String?,
    hasTrack: Boolean,
): Pair<ByteArray?, String?> {
    if (station == null || !hasTrack) return null to null
    val embedded = mediaMetadata.artworkData?.takeIf { it.isNotEmpty() }
    if (embedded != null) return embedded to null
    val url = mediaMetadata.artworkUri?.toString()?.takeIf {
        it != station.effectiveLogoUrl &&
            it != itemArtworkUri &&
            !ArtworkContentProvider.isDefaultLogoUri(it)
    }
    return null to url
}
