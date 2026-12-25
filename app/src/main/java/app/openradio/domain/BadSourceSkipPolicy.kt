package app.openradio.domain

/** Inputs for deciding whether a playback error should trigger automatic bad-source skipping. */
data class BadSourceContext(
    val isCarSession: Boolean,
    val autoSkipEnabled: Boolean,
    val isPodcast: Boolean,
    val isCastingRemote: Boolean,
    val isDeviceOnline: Boolean,
    /** True once the current station actually produced audio; live drops reconnect instead of skipping. */
    val hasStartedPlaying: Boolean,
    val failureKind: FailureKind,
)

/** Next move when a newly tuned station has a bad source in Android Auto. */
sealed interface BadSourceSkipTarget {
    /** Jump to [index] in the active queue and continue scanning in [nextDirection] (+1 or -1) if it also fails. */
    data class QueueIndex(val index: Int, val nextDirection: Int) : BadSourceSkipTarget

    /** Return to the last station that actually played before this browse/skip chain. */
    data object ReturnToLastWorking : BadSourceSkipTarget

    /** No unfailed station remains in the queue and there is no working fallback station. */
    data object GiveUp : BadSourceSkipTarget
}

/**
 * Pure policy for handling broken station sources while browsing or skipping on Android Auto.
 *
 * Only applies when tuning into a new radio station while online (never when the device is offline
 * or when an already-playing station drops out in a tunnel). Scans in the user's travel direction
 * first, tries the opposite direction if an edge is reached, caps consecutive skips so an entire
 * broken list cannot loop forever, and falls back to the last working station when available.
 */
object BadSourceSkipPolicy {
    const val MAX_AUTO_SKIPS = 5

    fun shouldAutoSkip(ctx: BadSourceContext): Boolean =
        ctx.isCarSession &&
            ctx.autoSkipEnabled &&
            !ctx.isPodcast &&
            !ctx.isCastingRemote &&
            ctx.isDeviceOnline &&
            !ctx.hasStartedPlaying &&
            ctx.failureKind != FailureKind.BehindLive

    fun nextTarget(
        queueIds: List<String>,
        currentIndex: Int,
        preferredDirection: Int,
        failedIds: Set<String>,
        skipsSoFar: Int,
        lastWorkingMediaId: String?,
        maxAutoSkips: Int = MAX_AUTO_SKIPS,
    ): BadSourceSkipTarget {
        val canReturnToLastWorking = lastWorkingMediaId != null && lastWorkingMediaId !in failedIds
        if (skipsSoFar >= maxAutoSkips) {
            return if (canReturnToLastWorking) BadSourceSkipTarget.ReturnToLastWorking else BadSourceSkipTarget.GiveUp
        }
        val dir = if (preferredDirection < 0) -1 else 1
        if (queueIds.isNotEmpty() && currentIndex in queueIds.indices) {
            findInDirection(queueIds, currentIndex, dir, failedIds)?.let {
                return BadSourceSkipTarget.QueueIndex(it, dir)
            }
            findInDirection(queueIds, currentIndex, -dir, failedIds)?.let {
                return BadSourceSkipTarget.QueueIndex(it, -dir)
            }
        }
        return if (canReturnToLastWorking) BadSourceSkipTarget.ReturnToLastWorking else BadSourceSkipTarget.GiveUp
    }

    private fun findInDirection(
        queueIds: List<String>,
        fromIndex: Int,
        direction: Int,
        failedIds: Set<String>,
    ): Int? {
        var i = fromIndex + direction
        while (i in queueIds.indices) {
            if (queueIds[i] !in failedIds) return i
            i += direction
        }
        return null
    }
}
