package app.openradio.playback

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.annotation.OptIn
import androidx.core.content.getSystemService
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import app.openradio.R

/**
 * Re-applies localized display names to any app-owned notification channels that already exist,
 * preserving channel IDs and user-configured importance/mute settings across locale changes.
 */
@OptIn(UnstableApi::class)
internal fun syncExistingNotificationChannels(context: Context) {
    val nm = context.getSystemService<NotificationManager>() ?: return
    val channels = listOf(
        DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID to
            context.getString(androidx.media3.session.R.string.default_notification_channel_name),
        SleepSoundService.CHANNEL_ID to
            context.getString(R.string.sleep_sounds_channel_name),
        RadioService.SLEEP_SETUP_CHANNEL to
            context.getString(R.string.notification_channel_sleep_timer_setup),
        ListeningRoutineService.CHANNEL to
            context.getString(R.string.notification_channel_listening_routines),
    )
    for ((id, name) in channels) {
        val existing = nm.getNotificationChannel(id) ?: continue
        nm.createNotificationChannel(NotificationChannel(id, name, existing.importance))
    }
}
