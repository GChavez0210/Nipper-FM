package app.openradio.playback

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.media3.cast.Cast
import androidx.media3.cast.CastPlayer
import androidx.media3.cast.MediaRouteButton
import androidx.media3.cast.RemoteCastPlayer
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.PlayerTransferState
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import app.openradio.domain.CastStreamSupport
import com.google.android.gms.cast.MediaError
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaQueueItem
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.media.RemoteMediaClient

/**
 * Google Cast platform implementation backed by Jetpack Media3 [CastPlayer],
 * [RemoteCastPlayer], and the [MediaRouteButton] composable.
 */
@OptIn(UnstableApi::class)
object CastPlatform {
    fun initializeApp(context: Context) {
        runCatching {
            Cast.getSingletonInstance(context).initialize()
        }
    }

    fun createAdapter(
        context: Context,
        localPlayer: ExoPlayer,
        callbacks: CastHostCallbacks,
    ): CastPlaybackAdapter = PlayCastAdapter(context.applicationContext, localPlayer, callbacks)

    @Composable
    fun CastRouteButton(
        modifier: Modifier = Modifier,
        tint: Color = LocalContentColor.current,
    ) {
        CompositionLocalProvider(LocalContentColor provides tint) {
            MediaRouteButton(modifier = modifier)
        }
    }
}

@OptIn(UnstableApi::class)
private class PlayCastAdapter(
    context: Context,
    private val localPlayer: ExoPlayer,
    private val callbacks: CastHostCallbacks,
) : CastPlaybackAdapter {

    private data class TransferSnapshot(
        val items: List<MediaItem>,
        val startIndex: Int,
        val positionMs: Long,
        val playWhenReady: Boolean,
        val playbackSpeed: Float,
        val isPodcast: Boolean,
        val capturedAtElapsedMs: Long,
    )

    private val cast: Cast = Cast.getSingletonInstance(context)
    private val converter = RadioCastMediaItemConverter(resources = context.resources)
    private val remotePlayer: RemoteCastPlayer
    override val player: CastPlayer

    private var activeSession: CastSession? = null
    private var activeRemoteClient: RemoteMediaClient? = null
    private var lastKnownDeviceName: String? = null
    private var pendingMetadataUpdate: MediaQueueItem? = null
    private var lastMetadataUpdate: MediaQueueItem? = null

    /** Snapshot captured immediately before Local -> Remote transfer to allow recovery on error. */
    private var pendingTransferSnapshot: TransferSnapshot? = null
    /** Non-null while intentionally ending a Cast session after a failed transfer to restore phone audio. */
    private var restoreOnHandbackSnapshot: TransferSnapshot? = null
    /** Last observed remote playback position/state so abrupt route loss can still save podcast progress. */
    private var lastRemoteItem: MediaItem? = null
    private var lastRemotePositionMs: Long = 0L
    private var lastRemoteDurationMs: Long = 0L
    private var lastRemotePlayWhenReady: Boolean = false
    private var lastRemoteSpeed: Float = 1f
    private var remoteHasPlayedCurrentTransfer: Boolean = false
    private var lastReportedErrorKey: String? = null

    override val isCastSupported: Boolean = true

    override val isCastingRemote: Boolean
        get() = remotePlayer.isCastSessionAvailable

    override val castDeviceName: String?
        get() = activeSession?.castDevice?.friendlyName?.takeIf { it.isNotBlank() }
            ?: cast.currentCastSession?.castDevice?.friendlyName?.takeIf { it.isNotBlank() }
            ?: if (isCastingRemote) lastKnownDeviceName else null

    private val remoteClientCallback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            val client = activeRemoteClient ?: return
            val status = client.mediaStatus ?: return
            val playerState = status.playerState

            val pos = client.approximateStreamPosition
            if (pos > 0L) lastRemotePositionMs = pos
            val dur = status.mediaInfo?.streamDuration ?: C.TIME_UNSET
            if (dur != C.TIME_UNSET && dur > 0L) lastRemoteDurationMs = dur
            lastRemotePlayWhenReady = !client.isPaused
            remotePlayer.currentMediaItem?.let { lastRemoteItem = it }

            if (playerState == MediaStatus.PLAYER_STATE_PLAYING) {
                remoteHasPlayedCurrentTransfer = true
                lastReportedErrorKey = null
                callbacks.onCastPlaybackHealthy()
                refreshTrackMetadata()
            } else if (playerState == MediaStatus.PLAYER_STATE_IDLE &&
                status.idleReason == MediaStatus.IDLE_REASON_ERROR
            ) {
                val item = remotePlayer.currentMediaItem ?: lastRemoteItem
                    ?: pendingTransferSnapshot?.let { it.items.getOrNull(it.startIndex) }
                handleRemoteLoadError(
                    item = item,
                    detailedErrorCode = null,
                    reason = "IDLE_REASON_ERROR",
                )
            }
        }

        override fun onMediaError(mediaError: MediaError) {
            val item = remotePlayer.currentMediaItem ?: lastRemoteItem
                ?: pendingTransferSnapshot?.let { it.items.getOrNull(it.startIndex) }
            handleRemoteLoadError(
                item = item,
                detailedErrorCode = mediaError.detailedErrorCode,
                reason = mediaError.reason ?: mediaError.type,
            )
        }
    }

    private val sessionManagerListener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarting(session: CastSession) = Unit

        override fun onSessionStarted(session: CastSession, sessionId: String) {
            attachSession(session)
        }

        override fun onSessionStartFailed(session: CastSession, error: Int) {
            val name = session.castDevice?.friendlyName ?: lastKnownDeviceName
            callbacks.onCastMediaError(
                deviceName = name,
                mediaItem = localPlayer.currentMediaItem,
                detailedErrorCode = error,
                reason = "SESSION_START_FAILED",
                restoredToPhone = false,
            )
        }

        override fun onSessionEnding(session: CastSession) = Unit

        override fun onSessionEnded(session: CastSession, error: Int) {
            detachSession()
        }

        override fun onSessionResuming(session: CastSession, sessionId: String) = Unit

        override fun onSessionResumed(session: CastSession, wasSuspended: Boolean) {
            attachSession(session)
        }

        override fun onSessionResumeFailed(session: CastSession, error: Int) {
            detachSession()
        }

        override fun onSessionSuspended(session: CastSession, reason: Int) {
            detachSession()
        }
    }

    private val transferCallback = CastPlayer.TransferCallback { sourcePlayer, targetPlayer ->
        val goingRemote = targetPlayer === remotePlayer
        if (goingRemote) {
            transferLocalToRemote(sourcePlayer, targetPlayer)
        } else {
            transferRemoteToLocal(sourcePlayer, targetPlayer)
        }
    }

    init {
        cast.initialize()
        remotePlayer = RemoteCastPlayer.Builder(context)
            .setMediaItemConverter(converter)
            .setSeekBackIncrementMs(15_000L)
            .setSeekForwardIncrementMs(30_000L)
            .build()
        player = CastPlayer.Builder(context)
            .setLocalPlayer(localPlayer)
            .setRemotePlayer(remotePlayer)
            .setTransferCallback(transferCallback)
            .build()
        cast.addSessionManagerListener(sessionManagerListener)
        cast.currentCastSession?.let { attachSession(it) }
    }

    private fun attachSession(session: CastSession) {
        if (activeSession === session && activeRemoteClient === session.remoteMediaClient) {
            callbacks.onCastSessionChanged(true, castDeviceName)
            return
        }
        activeRemoteClient?.unregisterCallback(remoteClientCallback)
        pendingMetadataUpdate = null
        lastMetadataUpdate = null
        activeSession = session
        lastKnownDeviceName = session.castDevice?.friendlyName?.takeIf { it.isNotBlank() }
        activeRemoteClient = session.remoteMediaClient?.also {
            it.registerCallback(remoteClientCallback)
        }
        callbacks.onCastSessionChanged(true, castDeviceName)
    }

    private fun detachSession() {
        activeRemoteClient?.unregisterCallback(remoteClientCallback)
        activeRemoteClient = null
        pendingMetadataUpdate = null
        lastMetadataUpdate = null
        activeSession = null
        callbacks.onCastSessionChanged(false, null)
    }

    private fun transferLocalToRemote(sourcePlayer: Player, targetPlayer: Player) {
        remoteHasPlayedCurrentTransfer = false
        lastReportedErrorKey = null
        val baseState = PlayerTransferState.fromPlayer(sourcePlayer)
        val playable = filterPlayable(baseState.mediaItems, baseState.currentMediaItemIndex)
        if (playable.items.isEmpty()) {
            pendingTransferSnapshot = null
            return
        }

        val currentItem = playable.items[playable.currentIndex]
        val isPodcast = MediaIds.isPodcast(currentItem.mediaId)
        val rawPos = when {
            !isPodcast -> C.TIME_UNSET
            sourcePlayer.playbackState == Player.STATE_ENDED ||
                baseState.currentPosition == C.TIME_END_OF_SOURCE -> 0L
            else -> baseState.currentPosition.coerceAtLeast(0L)
        }
        val playWhenReady = baseState.playWhenReady
        val speed = sourcePlayer.playbackParameters.speed

        // Keep full local queue snapshot for restoring phone playback if Cast rejects the stream.
        pendingTransferSnapshot = TransferSnapshot(
            items = playable.items,
            startIndex = playable.currentIndex,
            positionMs = rawPos,
            playWhenReady = playWhenReady,
            playbackSpeed = speed,
            isPodcast = isPodcast,
            capturedAtElapsedMs = SystemClock.elapsedRealtime(),
        )
        lastRemoteItem = currentItem
        lastRemotePositionMs = if (isPodcast) rawPos.coerceAtLeast(0L) else 0L
        lastRemoteDurationMs = currentItem.toPodcastEpisode()?.durationMs ?: 0L
        lastRemotePlayWhenReady = playWhenReady
        lastRemoteSpeed = speed

        // Slice large queues so Cast LOAD stays well below the 64 KB Cast namespace message limit.
        val (slicedItems, castIndex) = CastStreamSupport.sliceQueueForCast(
            items = playable.items,
            currentIndex = playable.currentIndex,
        )
        // Attach the currently playing radio song/artist/cover art to the active item so the Cast
        // receiver renders Song Title upfront -> Artist -> Station right away.
        val castItems = if (isPodcast) slicedItems else slicedItems.mapIndexed { index, item ->
            if (index == castIndex) item.withCastTrack(callbacks.currentCastTrackMetadata(item.mediaId)) else item
        }

        val castSpeed = if (isPodcast) {
            speed.coerceIn(RemoteCastPlayer.MIN_SPEED_SUPPORTED, RemoteCastPlayer.MAX_SPEED_SUPPORTED)
        } else {
            1.0f
        }

        val transferState = baseState.buildUpon()
            .setMediaItems(castItems)
            .setCurrentMediaItemIndex(castIndex)
            .setCurrentPosition(if (isPodcast) rawPos else C.TIME_UNSET)
            .setPlayWhenReady(playWhenReady)
            .setPlaybackParameters(PlaybackParameters(castSpeed))
            .build()
        transferState.setToPlayer(targetPlayer)
    }

    private fun transferRemoteToLocal(sourcePlayer: Player, targetPlayer: Player) {
        val forcedRestore = restoreOnHandbackSnapshot
        restoreOnHandbackSnapshot = null
        if (forcedRestore != null) {
            val pos = if (forcedRestore.isPodcast) forcedRestore.positionMs.coerceAtLeast(0L) else C.TIME_UNSET
            targetPlayer.setMediaItems(forcedRestore.items, forcedRestore.startIndex, pos)
            targetPlayer.playbackParameters = PlaybackParameters(forcedRestore.playbackSpeed)
            targetPlayer.playWhenReady = forcedRestore.playWhenReady
            targetPlayer.prepare()
            pendingTransferSnapshot = null
            return
        }

        val baseState = PlayerTransferState.fromPlayer(sourcePlayer)
        val playable = filterPlayable(baseState.mediaItems, baseState.currentMediaItemIndex)
        val activeItem = playable.items.getOrNull(playable.currentIndex) ?: lastRemoteItem
        if (activeItem == null) {
            pendingTransferSnapshot = null
            return
        }

        val podcast = activeItem.toPodcastEpisode()
        val isPodcast = podcast != null
        val playWhenReady = if (playable.items.isNotEmpty()) baseState.playWhenReady else lastRemotePlayWhenReady
        val speed = if (playable.items.isNotEmpty()) baseState.playbackParameters.speed else lastRemoteSpeed

        val resolvedPositionMs = if (isPodcast) {
            val fromPlayer = sourcePlayer.currentPosition.takeIf { it > 0L }
                ?: baseState.currentPosition.takeIf { it > 0L }
                ?: lastRemotePositionMs
            fromPlayer.coerceAtLeast(0L)
        } else {
            // Live radio always resumes at the live edge on handback, never at Cast's elapsed clock.
            C.TIME_UNSET
        }

        if (podcast != null) {
            val durationMs = sourcePlayer.duration.takeIf { it != C.TIME_UNSET && it > 0L }
                ?: lastRemoteDurationMs.takeIf { it > 0L }
                ?: podcast.durationMs
            callbacks.onPodcastHandbackFromCast(podcast, resolvedPositionMs, durationMs)
        }

        val itemsToSet = playable.items.ifEmpty { listOf(activeItem) }
        val indexToSet = if (playable.items.isNotEmpty()) playable.currentIndex else 0

        val transferState = baseState.buildUpon()
            .setMediaItems(itemsToSet)
            .setCurrentMediaItemIndex(indexToSet)
            .setCurrentPosition(resolvedPositionMs)
            .setPlayWhenReady(playWhenReady)
            .setPlaybackParameters(PlaybackParameters(if (isPodcast) speed else 1.0f))
            .build()
        transferState.setToPlayer(targetPlayer)
        pendingTransferSnapshot = null
    }

    private fun handleRemoteLoadError(
        item: MediaItem?,
        detailedErrorCode: Int?,
        reason: String?,
    ) {
        val errorKey = "${item?.mediaId}:$detailedErrorCode:$reason"
        if (errorKey == lastReportedErrorKey) return
        lastReportedErrorKey = errorKey

        val snapshot = pendingTransferSnapshot
        val device = castDeviceName ?: lastKnownDeviceName
        if (snapshot != null &&
            !remoteHasPlayedCurrentTransfer &&
            (SystemClock.elapsedRealtime() - snapshot.capturedAtElapsedMs) <= FAILED_TRANSFER_WINDOW_MS
        ) {
            restoreOnHandbackSnapshot = snapshot
            callbacks.onCastMediaError(
                deviceName = device,
                mediaItem = item ?: snapshot.items.getOrNull(snapshot.startIndex),
                detailedErrorCode = detailedErrorCode,
                reason = reason,
                restoredToPhone = true,
            )
            endCastSession(stopCasting = true)
        } else {
            callbacks.onCastMediaError(
                deviceName = device,
                mediaItem = item,
                detailedErrorCode = detailedErrorCode,
                reason = reason,
                restoredToPhone = false,
            )
        }
    }

    private fun MediaItem.withCastTrack(track: CastTrackMetadata?): MediaItem {
        if (track == null) return this
        val metadata = mediaMetadata.buildUpon().setTitle(track.title).setArtist(track.artist)
        track.artworkUrl?.takeIf(CastStreamSupport::isPublicHttpUrl)?.let {
            metadata.setArtworkUri(it.toUri())
        }
        return buildUpon().setTag(track).setMediaMetadata(metadata.build()).build()
    }

    override fun refreshTrackMetadata() {
        val client = activeRemoteClient ?: return
        val status = client.mediaStatus ?: return
        if (status.playerState != MediaStatus.PLAYER_STATE_PLAYING || pendingMetadataUpdate != null) return
        val queueItem = status.getQueueItemById(status.currentItemId) ?: return
        val mediaInfo = queueItem.media ?: return
        val item = remotePlayer.currentMediaItem ?: return
        if (item.toStation() == null) return
        val receiverItem = converter.toMediaItem(queueItem)
        if (receiverItem.mediaId != item.mediaId ||
            receiverItem.localConfiguration?.uri != item.localConfiguration?.uri
        ) return

        val track = callbacks.currentCastTrackMetadata(item.mediaId)
        if (track == null && !callbacks.hasCastTrackPacket(item.mediaId)) return
        val metadata = converter.toMediaQueueItem(item.withCastTrack(track)).media?.metadata ?: return
        if (metadata == mediaInfo.metadata) return
        val updatedMedia = MediaInfo.Builder(mediaInfo.contentId)
            .setContentType(mediaInfo.contentType)
            .setStreamType(mediaInfo.streamType)
            .setCustomData(mediaInfo.customData)
            .setMediaTracks(mediaInfo.mediaTracks)
            .setMetadata(metadata)
            .apply {
                mediaInfo.contentUrl?.let { setContentUrl(it) }
                if (mediaInfo.streamDuration >= 0L) setStreamDuration(mediaInfo.streamDuration)
            }
            .build()
        val updated = MediaQueueItem.Builder(updatedMedia)
            .setItemId(queueItem.itemId)
            .setAutoplay(queueItem.autoplay)
            .setStartTime(queueItem.startTime)
            .setPlaybackDuration(queueItem.playbackDuration)
            .setPreloadTime(queueItem.preloadTime)
            .apply {
                queueItem.activeTrackIds?.let { setActiveTrackIds(it) }
                queueItem.customData?.let { setCustomData(it) }
            }
            .build()
        if (updated == lastMetadataUpdate) return

        pendingMetadataUpdate = updated
        client.queueUpdateItems(arrayOf(updated), null).setResultCallback { result ->
            if (pendingMetadataUpdate !== updated) return@setResultCallback
            pendingMetadataUpdate = null
            if (result.status.isSuccess) {
                lastMetadataUpdate = updated
                refreshTrackMetadata()
            }
        }
    }

    override fun endCastSession(stopCasting: Boolean) {
        runCatching { cast.endCurrentSession(stopCasting) }
    }

    override fun release() {
        activeRemoteClient?.unregisterCallback(remoteClientCallback)
        activeRemoteClient = null
        pendingMetadataUpdate = null
        lastMetadataUpdate = null
        activeSession = null
        cast.removeSessionManagerListener(sessionManagerListener)
    }

    private data class FilteredPlayable(val items: List<MediaItem>, val currentIndex: Int)

    private fun filterPlayable(items: List<MediaItem>, currentIndex: Int): FilteredPlayable {
        if (items.isEmpty()) return FilteredPlayable(emptyList(), 0)
        val filtered = ArrayList<MediaItem>(items.size)
        var newIndex = currentIndex
        for (i in items.indices) {
            val item = items[i]
            val playable = item.localConfiguration != null && item.localConfiguration?.uri != Uri.EMPTY
            if (playable) {
                filtered += item
            } else if (i < currentIndex) {
                newIndex--
            }
        }
        val clamped = if (filtered.isEmpty()) 0 else newIndex.coerceIn(0, filtered.lastIndex)
        return FilteredPlayable(filtered, clamped)
    }

    companion object {
        private const val FAILED_TRANSFER_WINDOW_MS = 15_000L
    }
}
