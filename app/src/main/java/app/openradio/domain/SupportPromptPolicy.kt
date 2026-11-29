package app.openradio.domain

import java.util.concurrent.TimeUnit

internal object SupportPromptPolicy {
    const val MIN_OPENS = 5
    val firstDelayMillis = TimeUnit.DAYS.toMillis(7)
    val intervalMillis = TimeUnit.DAYS.toMillis(30)

    fun shouldShow(
        now: Long,
        firstOpenedAt: Long?,
        opens: Int,
        lastPromptAt: Long?,
        disabled: Boolean,
    ): Boolean {
        if (disabled || firstOpenedAt == null || opens < MIN_OPENS) return false
        if (now - firstOpenedAt < firstDelayMillis) return false
        return lastPromptAt == null || now - lastPromptAt >= intervalMillis
    }
}
