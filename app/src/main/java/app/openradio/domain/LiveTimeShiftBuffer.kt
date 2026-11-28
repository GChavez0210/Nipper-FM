package app.openradio.domain

import java.nio.ByteBuffer
import kotlin.math.min

data class TimeShiftSnapshot(
    val active: Boolean = false,
    /** Total buffered duration currently retained in memory (ms). */
    val bufferedMs: Long = 0L,
    /** How far behind the live edge playback currently is (ms), including buffer rewind + pause drift. */
    val behindLiveMs: Long = 0L,
    /** Maximum buffer capacity in ms. */
    val capacityMs: Long = 0L,
) {
    val windowMs: Long get() = maxOf(bufferedMs, behindLiveMs)
    val positionMs: Long get() = (windowMs - behindLiveMs).coerceAtLeast(0L)
    val atLiveEdge: Boolean get() = behindLiveMs < 3_000L
}

/**
 * Thread-safe, ephemeral in-memory PCM ring buffer that enables live pause, Back 30s rewind,
 * scrubbing, and Go live on non-seekable live streams (Icecast, Shoutcast, non-DVR HLS).
 *
 * Audio stays strictly in RAM and is cleared on station changes or reset; nothing is ever written
 * to downloadable files.
 */
class LiveTimeShiftBuffer(
    private val maxDurationSeconds: Int = DEFAULT_MAX_SECONDS,
    private val maxCapacityBytes: Int = DEFAULT_MAX_BYTES,
) {
    private var bytesPerFrame: Int = 0
    private var bytesPerSecond: Int = 0
    private var ring: ByteArray = ByteArray(0)
    private var capacity: Int = 0
    private var writePos: Long = 0L
    private var readPos: Long = 0L
    private var enabled: Boolean = false

    /** Additional live drift accumulated while ExoPlayer was paused on a non-seekable live stream. */
    private var pausedDriftMs: Long = 0L

    @Synchronized
    fun setEnabled(enable: Boolean) {
        if (enabled == enable) return
        enabled = enable
        if (!enable) clearPositions()
    }

    @Synchronized
    fun configure(sampleRateHz: Int, channelCount: Int, bytesPerSample: Int) {
        if (sampleRateHz <= 0 || channelCount <= 0 || bytesPerSample <= 0) {
            bytesPerFrame = 0
            bytesPerSecond = 0
            ring = ByteArray(0)
            capacity = 0
            clearPositions()
            return
        }
        val newFrameSize = channelCount * bytesPerSample
        val newBytesPerSec = sampleRateHz * newFrameSize
        if (newFrameSize == bytesPerFrame && newBytesPerSec == bytesPerSecond && capacity > 0) {
            return
        }
        bytesPerFrame = newFrameSize
        bytesPerSecond = newBytesPerSec
        val targetBytes = min(newBytesPerSec.toLong() * maxDurationSeconds, maxCapacityBytes.toLong()).toInt()
        val aligned = (targetBytes / newFrameSize) * newFrameSize
        capacity = aligned.coerceAtLeast(newFrameSize)
        ring = ByteArray(capacity)
        clearPositions()
    }

    @Synchronized
    fun reset(keepFormat: Boolean = true) {
        clearPositions()
        if (!keepFormat) {
            bytesPerFrame = 0
            bytesPerSecond = 0
            ring = ByteArray(0)
            capacity = 0
        }
    }

    private fun clearPositions() {
        writePos = 0L
        readPos = 0L
        pausedDriftMs = 0L
    }

    /**
     * Records live audio bytes from [input] and writes the corresponding playback bytes
     * (live edge when caught up, or delayed from the ring buffer when rewound) into [output].
     *
     * Returns the number of bytes written into [output].
     */
    @Synchronized
    fun process(input: ByteBuffer, output: ByteBuffer): Int {
        val count = input.remaining()
        if (count <= 0) return 0
        if (!enabled || capacity <= 0 || bytesPerFrame <= 0) {
            output.put(input)
            return count
        }

        // Rewound mode: emit delayed audio BEFORE overwriting the oldest ring slot with new live audio.
        if (readPos < writePos) {
            val earliestBefore = (writePos - capacity).coerceAtLeast(0L)
            if (readPos < earliestBefore) {
                readPos = alignToFrame(earliestBefore)
            }
            val fromRing = (writePos - readPos).toInt().coerceAtMost(count)
            emitFromRing(readPos, fromRing, output)
            readPos += fromRing
            writeIntoRing(input, count)
            val tail = count - fromRing
            if (tail > 0) {
                emitFromRing(readPos, tail, output)
                readPos += tail
            }
            return count
        }

        // Live edge: record incoming audio into the ring and pass it straight through.
        val startPos = writePos
        writeIntoRing(input, count)
        emitFromRing(startPos, count, output)
        readPos = writePos
        return count
    }

    private fun writeIntoRing(input: ByteBuffer, count: Int) {
        var remaining = count
        while (remaining > 0) {
            val offset = (writePos % capacity).toInt()
            val chunk = min(remaining, capacity - offset)
            input.get(ring, offset, chunk)
            writePos += chunk
            remaining -= chunk
        }
    }

    private fun emitFromRing(startPos: Long, count: Int, output: ByteBuffer) {
        var pos = startPos
        var left = count
        while (left > 0) {
            val offset = (pos % capacity).toInt()
            val chunk = min(left, capacity - offset)
            output.put(ring, offset, chunk)
            pos += chunk
            left -= chunk
        }
    }

    @Synchronized
    fun seekBackMs(deltaMs: Long): TimeShiftSnapshot {
        if (!enabled || bytesPerSecond <= 0 || capacity <= 0) return snapshot()
        val deltaBytes = alignToFrame((deltaMs.coerceAtLeast(0L) * bytesPerSecond) / 1_000L)
        val earliest = alignToFrame((writePos - capacity).coerceAtLeast(0L))
        readPos = (readPos - deltaBytes).coerceAtLeast(earliest)
        return snapshot()
    }

    @Synchronized
    fun seekForwardMs(deltaMs: Long): TimeShiftSnapshot {
        if (!enabled || bytesPerSecond <= 0 || capacity <= 0) return snapshot()
        val deltaBytes = alignToFrame((deltaMs.coerceAtLeast(0L) * bytesPerSecond) / 1_000L)
        readPos = (readPos + deltaBytes).coerceAtMost(writePos)
        return snapshot()
    }

    @Synchronized
    fun seekToFraction(fraction: Float): TimeShiftSnapshot {
        if (!enabled || bytesPerSecond <= 0 || capacity <= 0) return snapshot()
        val f = fraction.coerceIn(0f, 1f)
        val earliest = alignToFrame((writePos - capacity).coerceAtLeast(0L))
        val span = (writePos - earliest).coerceAtLeast(0L)
        val target = earliest + alignToFrame((span * f.toDouble()).toLong())
        readPos = target.coerceIn(earliest, writePos)
        return snapshot()
    }

    /** Jumps the in-memory read cursor to the live edge. Returns true if pause-drift reconnect is also needed. */
    @Synchronized
    fun goLive(): Boolean {
        readPos = writePos
        val hadPauseDrift = pausedDriftMs >= 1_500L
        pausedDriftMs = 0L
        return hadPauseDrift
    }

    /** Records additional time spent paused while ExoPlayer buffered the live stream. */
    @Synchronized
    fun addPausedDriftMs(deltaMs: Long) {
        if (!enabled || deltaMs <= 0L) return
        pausedDriftMs = (pausedDriftMs + deltaMs).coerceAtMost(MAX_PAUSE_DRIFT_MS)
    }

    @Synchronized
    fun snapshot(): TimeShiftSnapshot {
        if (!enabled || bytesPerSecond <= 0 || capacity <= 0) return TimeShiftSnapshot()
        val retainedBytes = min(writePos, capacity.toLong())
        val bufferedMs = (retainedBytes * 1_000L) / bytesPerSecond
        val behindBufferMs = ((writePos - readPos).coerceAtLeast(0L) * 1_000L) / bytesPerSecond
        val capacityMs = (capacity.toLong() * 1_000L) / bytesPerSecond
        return TimeShiftSnapshot(
            active = bufferedMs >= 1_000L || pausedDriftMs >= 1_000L,
            bufferedMs = bufferedMs,
            behindLiveMs = behindBufferMs + pausedDriftMs,
            capacityMs = capacityMs,
        )
    }

    private fun alignToFrame(bytePos: Long): Long =
        if (bytesPerFrame <= 0) bytePos else (bytePos / bytesPerFrame) * bytesPerFrame

    companion object {
        const val DEFAULT_MAX_SECONDS = 120
        /** Cap RAM at 24 MB (~125 s of 48 kHz 16-bit stereo PCM, up to 4 × 30s rewinds). */
        const val DEFAULT_MAX_BYTES = 24 * 1024 * 1024
        private const val MAX_PAUSE_DRIFT_MS = 75_000L
    }
}
