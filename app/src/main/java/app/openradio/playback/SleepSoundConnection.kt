package app.openradio.playback

import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.annotation.RawRes
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import app.openradio.R
import app.openradio.domain.SleepSound
import app.openradio.domain.SleepSoundCatalog
import app.openradio.ui.localizedSleepSoundTitle
import app.openradio.ui.sleep.SleepSoundArtwork
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SleepSoundState(
    val soundId: String? = null,
    val title: String? = null,
    val isPlaying: Boolean = false,
    val sleepEndsAtMs: Long = 0L,
)

/**
 * Lazy [MediaController] bridge to [SleepSoundService], mirroring [PlaybackConnection].
 * Connects only on first user interaction so idle app launches do not start the service.
 */
@OptIn(UnstableApi::class)
class SleepSoundConnection(private val context: Context) {
    private val _state = MutableStateFlow(SleepSoundState())
    val state: StateFlow<SleepSoundState> = _state.asStateFlow()

    private var controller: MediaController? = null
    private var connecting = false
    private val queued = mutableListOf<(MediaController) -> Unit>()

    fun connect() {
        if (controller != null || connecting) return
        connecting = true
        val token = SessionToken(context, ComponentName(context, SleepSoundService::class.java))
        val future = MediaController.Builder(context, token)
            .setListener(object : MediaController.Listener {
                override fun onExtrasChanged(controller: MediaController, extras: Bundle) = refresh()
                override fun onDisconnected(controller: MediaController) {
                    this@SleepSoundConnection.controller = null
                    _state.value = SleepSoundState()
                }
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
            } else {
                queued.clear()
            }
        }, ContextCompat.getMainExecutor(context))
    }

    private fun withController(block: (MediaController) -> Unit) {
        val c = controller
        if (c != null) {
            block(c)
        } else {
            queued += block
            connect()
        }
    }

    fun play(sound: SleepSound) {
        val resId = SleepSoundCatalog.rawResId(sound.res)
        if (resId == 0) return
        play(
            soundId = sound.id,
            title = localizedSleepSoundTitle(context.resources, sound),
            resId = resId,
            artwork = SleepSoundArtwork.jpegFor(sound.id),
        )
    }

    fun play(
        soundId: String,
        title: String,
        @RawRes resId: Int,
        artwork: ByteArray? = null,
    ) = withController { c ->
        val uri = "android.resource://${context.packageName}/$resId".toUri()
        val item = MediaItem.Builder()
            .setMediaId(soundId)
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(context.getString(R.string.sleep_notification_artist))
                    // Each sound carries its own cover, so media controls never show a station's.
                    .setArtworkData(artwork, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                    .build(),
            )
            .build()
        c.setMediaItem(item)
        c.prepare()
        c.play()
    }

    fun toggle() = withController { c ->
        if (c.currentMediaItem == null) return@withController
        if (c.playWhenReady) {
            c.pause()
        } else {
            c.prepare()
            c.play()
        }
    }

    /** Stops playback and clears any sleep timer without waking an unconnected service. */
    fun stop() {
        val c = controller ?: return
        // Nothing loaded and no timer: skip the round trip (RadioService calls this on every play).
        if (c.mediaItemCount == 0 && c.sessionExtras.getLong(SessionKeys.EXTRA_SLEEP_ENDS_AT, 0L) == 0L) return
        c.sendCustomCommand(
            SessionCommand(SessionKeys.CMD_SLEEP, Bundle.EMPTY),
            Bundle().apply { putInt(SessionKeys.ARG_MINUTES, 0) },
        )
        c.stop()
        c.clearMediaItems()
        _state.value = SleepSoundState()
    }

    fun setSleepTimer(minutes: Int?) = withController { c ->
        c.sendCustomCommand(
            SessionCommand(SessionKeys.CMD_SLEEP, Bundle.EMPTY),
            Bundle().apply { putInt(SessionKeys.ARG_MINUTES, minutes ?: 0) },
        )
    }

    fun addSleepMinutes(extra: Int = 15) = withController { c ->
        c.sendCustomCommand(
            SessionCommand(SessionKeys.CMD_SLEEP_ADD, Bundle.EMPTY),
            Bundle().apply { putInt(SessionKeys.ARG_MINUTES, extra) },
        )
    }

    private fun refresh() {
        val c = controller ?: return
        val item = c.currentMediaItem
        val extras = c.sessionExtras
        val active = item != null && c.playbackState != Player.STATE_IDLE
        _state.value = SleepSoundState(
            soundId = if (active) item.mediaId else null,
            title = if (active) item.mediaMetadata.title?.toString() else null,
            isPlaying = active && c.playWhenReady && (c.playbackState == Player.STATE_READY || c.playbackState == Player.STATE_BUFFERING),
            sleepEndsAtMs = extras.getLong(SessionKeys.EXTRA_SLEEP_ENDS_AT, 0L),
        )
    }
}
