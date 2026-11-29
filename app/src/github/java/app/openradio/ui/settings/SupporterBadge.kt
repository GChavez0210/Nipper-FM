package app.openradio.ui.settings

import android.content.Context
import androidx.compose.runtime.Composable

/**
 * GitHub builds have no Google Play "Nipper Fan" badge; listeners support the project through
 * the Buy Me a Coffee prompt and About link instead. The Play Store version lives in `src/play`.
 */
internal object SupporterBadge {
    fun refresh(context: Context) = Unit

    @Composable
    fun AboutSection() = Unit

    @Composable
    fun NowPlayingBadge() = Unit
}
