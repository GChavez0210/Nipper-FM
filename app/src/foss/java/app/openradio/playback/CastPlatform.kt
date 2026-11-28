package app.openradio.playback

import android.content.Context
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer

/**
 * FOSS / F-Droid flavor stub with zero Google Play services dependencies.
 * Wraps the local [ExoPlayer] directly and hides Cast UI affordances.
 */
object CastPlatform {
    val isCastAvailable: Boolean = false

    fun initializeApp(context: Context) = Unit

    fun createAdapter(
        context: Context,
        localPlayer: ExoPlayer,
        callbacks: CastHostCallbacks,
    ): CastPlaybackAdapter = object : CastPlaybackAdapter {
        override val player: Player = localPlayer
        override val isCastSupported: Boolean = false
        override val isCastingRemote: Boolean = false
        override val castDeviceName: String? = null
        override fun endCastSession(stopCasting: Boolean) = Unit
        override fun release() = Unit
    }

    @Composable
    fun CastRouteButton(
        modifier: Modifier = Modifier,
        tint: Color = LocalContentColor.current,
    ) = Unit
}
