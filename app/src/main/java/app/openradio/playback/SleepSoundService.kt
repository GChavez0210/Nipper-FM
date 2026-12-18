package app.openradio.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.content.getSystemService
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import app.openradio.MainActivity
import app.openradio.R
import app.openradio.domain.SleepTimer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Dedicated offline playback service for bundled CC0 sleep sound loops.
 * Kept separate from [RadioService] so local looping stays isolated from live-stream retry,
 * time-shift, podcast, Cast, and Android Auto browsing logic.
 */
@OptIn(UnstableApi::class)
class SleepSoundService : MediaSessionService() {
    private lateinit var player: ExoPlayer
    private var session: MediaSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var sleepTimer: SleepTimer
    private lateinit var volumeMixer: SleepVolumeMixer
    private var fadeInJob: Job? = null
    private var lastStartedMediaId: String? = null
    private var wasPlaying = false

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()

        player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        player.repeatMode = Player.REPEAT_MODE_ONE

        volumeMixer = SleepVolumeMixer { vol -> player.volume = vol }

        sleepTimer = SleepTimer(
            scope = scope,
            clock = System::currentTimeMillis,
            onExpired = { stopPlaybackAndSelf() },
            onChanged = { endsAt -> pushSessionExtras(endsAt) },
            onFadeVolume = { volumeMixer.setTimerFade(it) },
        )

        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (mediaItem != null && fadesInOnMediaItemTransition(player.playWhenReady, reason)) {
                    lastStartedMediaId = mediaItem.mediaId
                    startFadeIn()
                } else if (mediaItem == null) {
                    lastStartedMediaId = null
                    cancelFadeIn(resetToFull = true)
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                val mediaId = player.currentMediaItem?.mediaId
                if (playWhenReady && mediaId != null) {
                    if (!wasPlaying || mediaId != lastStartedMediaId) {
                        lastStartedMediaId = mediaId
                        startFadeIn()
                    }
                    wasPlaying = true
                } else {
                    wasPlaying = false
                    cancelFadeIn(resetToFull = true)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED) {
                    wasPlaying = false
                    cancelFadeIn(resetToFull = true)
                }
            }
        })

        val activityIntent = PendingIntent.getActivity(
            this,
            NOTIFICATION_ID,
            Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_SLEEP_SOUNDS),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        session = MediaSession.Builder(this, player)
            .setId(SESSION_ID)
            .setSessionActivity(activityIntent)
            .setCallback(SessionCallback())
            .build()

        val notificationProvider = DefaultMediaNotificationProvider.Builder(this)
            .setChannelId(CHANNEL_ID)
            .setChannelName(R.string.sleep_sounds_channel_name)
            .setNotificationId(NOTIFICATION_ID)
            .build()
        notificationProvider.setSmallIcon(R.drawable.ic_sleep_on)
        setMediaNotificationProvider(notificationProvider)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!player.playWhenReady ||
            player.playbackState == Player.STATE_IDLE ||
            player.playbackState == Player.STATE_ENDED
        ) {
            stopPlaybackAndSelf()
        }
    }

    override fun onDestroy() {
        fadeInJob?.cancel()
        sleepTimer.cancel()
        session?.release()
        session = null
        player.release()
        scope.cancel()
        super.onDestroy()
    }

    private fun startFadeIn() {
        fadeInJob?.cancel()
        volumeMixer.setFadeIn(0f)
        fadeInJob = scope.launch {
            val steps = (FADE_IN_DURATION_MS / FADE_IN_TICK_MS).toInt().coerceAtLeast(1)
            for (step in 1..steps) {
                delay(FADE_IN_TICK_MS)
                volumeMixer.setFadeIn(step.toFloat() / steps.toFloat())
            }
            volumeMixer.setFadeIn(1f)
        }
    }

    private fun cancelFadeIn(resetToFull: Boolean) {
        fadeInJob?.cancel()
        fadeInJob = null
        if (resetToFull) volumeMixer.setFadeIn(1f)
    }

    private fun stopPlaybackAndSelf() {
        cancelFadeIn(resetToFull = true)
        sleepTimer.cancel()
        player.stop()
        player.clearMediaItems()
        lastStartedMediaId = null
        wasPlaying = false
        pushSessionExtras(null)
        stopSelf()
    }

    private fun pushSessionExtras(endsAtMs: Long? = sleepTimer.endsAtMs) {
        val extras = Bundle().apply {
            putLong(SessionKeys.EXTRA_SLEEP_ENDS_AT, endsAtMs ?: 0L)
        }
        session?.setSessionExtras(extras)
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService<NotificationManager>() ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.sleep_sounds_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        )
        nm.createNotificationChannel(channel)
    }

    private inner class SessionCallback : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(SessionCommand(SessionKeys.CMD_SLEEP, Bundle.EMPTY))
                .add(SessionCommand(SessionKeys.CMD_SLEEP_ADD, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(commands)
                .build()
        }

        override fun onPostConnect(session: MediaSession, controller: MediaSession.ControllerInfo) {
            pushSessionExtras()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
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
            }
            return super.onCustomCommand(session, controller, customCommand, args)
        }
    }

    companion object {
        const val SESSION_ID = "sleep_sounds"
        const val CHANNEL_ID = "sleep_sounds"
        const val NOTIFICATION_ID = 8705
        internal const val FADE_IN_DURATION_MS = 2_000L
        internal const val FADE_IN_TICK_MS = 50L
    }
}

/**
 * Whether a media item transition should restart the 2-second fade-in. Only a new sound (playlist
 * replaced) or an explicit seek counts; `REPEAT_MODE_ONE` reports every loop wrap as a
 * [Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT] transition, which must not dip the volume.
 */
internal fun fadesInOnMediaItemTransition(playWhenReady: Boolean, reason: Int): Boolean =
    playWhenReady && (
        reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED ||
            reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK
        )

/**
 * Keeps the 2-second fade-in factor and the [SleepTimer] fade-out factor independent so updating
 * or cancelling the timer does not reset an active fade-in.
 */
internal class SleepVolumeMixer(private val onVolume: (Float) -> Unit) {
    var fadeInVolume: Float = 1f
        private set
    var timerFadeVolume: Float = 1f
        private set

    fun setFadeIn(volume: Float) {
        fadeInVolume = volume.coerceIn(0f, 1f)
        emit()
    }

    fun setTimerFade(volume: Float) {
        timerFadeVolume = volume.coerceIn(0f, 1f)
        emit()
    }

    private fun emit() {
        onVolume((fadeInVolume * timerFadeVolume).coerceIn(0f, 1f))
    }
}
