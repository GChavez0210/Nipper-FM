package app.openradio

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import app.openradio.domain.Station
import app.openradio.ui.localizedStationName

/**
 * Keeps a dynamic "Play <station>" launcher/Assistant shortcut pointing at the most recently
 * played station. It reuses [MainActivity.ACTION_PLAY_LAST_STATION], which always plays the
 * newest recent, so the shortcut stays correct even if an update is missed.
 */
object ShortcutPublisher {
    internal const val ID = "play_recent_dynamic"

    internal fun shortLabel(context: Context, station: Station): String =
        localizedStationName(context.resources, station).take(SHORT_LABEL_MAX).ifBlank { context.getString(R.string.shortcut_station_fallback) }

    internal fun longLabel(context: Context, station: Station): String =
        context.getString(R.string.shortcut_play_station, localizedStationName(context.resources, station)).take(LONG_LABEL_MAX)

    fun pinStation(context: Context, station: Station): Boolean = runCatching {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(MainActivity.ACTION_PLAY_STATION)
            .setData(Uri.Builder().scheme("nipperfm").authority("station").appendPath(station.id).build())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val shortcut = ShortcutInfoCompat.Builder(context, "station:${station.id}")
            .setShortLabel(shortLabel(context, station))
            .setLongLabel(longLabel(context, station))
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(intent)
            .build()
        ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
    }.getOrDefault(false)

    fun reportPlayed(context: Context, station: Station) {
        runCatching { ShortcutManagerCompat.pushDynamicShortcut(context, recentShortcut(context, station)) }
    }

    /**
     * Rewrites the recent-station shortcut in the current language. Unlike [reportPlayed] this
     * neither creates the shortcut nor counts as a use of it in the launcher's ranking.
     */
    fun refreshRecent(context: Context, station: Station) {
        runCatching { ShortcutManagerCompat.updateShortcuts(context, listOf(recentShortcut(context, station))) }
    }

    private fun recentShortcut(context: Context, station: Station): ShortcutInfoCompat {
        val intent = Intent(context, MainActivity::class.java)
            .setAction(MainActivity.ACTION_PLAY_LAST_STATION)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return ShortcutInfoCompat.Builder(context, ID)
            .setShortLabel(shortLabel(context, station))
            .setLongLabel(longLabel(context, station))
            .setIcon(IconCompat.createWithResource(context, R.mipmap.ic_launcher))
            .setIntent(intent)
            .build()
    }

    private const val SHORT_LABEL_MAX = 25
    private const val LONG_LABEL_MAX = 40
}
