package app.openradio.domain

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTimeShiftBufferTest {

    // 1000 Hz, 1 channel, 2 bytes/sample => 2000 bytes/second (easy exact math for tests).
    private fun newBuffer(maxSeconds: Int = 60): LiveTimeShiftBuffer =
        LiveTimeShiftBuffer(maxDurationSeconds = maxSeconds, maxCapacityBytes = maxSeconds * 2_000).apply {
            configure(sampleRateHz = 1_000, channelCount = 1, bytesPerSample = 2)
            setEnabled(true)
        }

    private fun feedSeconds(buf: LiveTimeShiftBuffer, seconds: Int, startMarker: Int = 0): ByteArray {
        val out = ByteArray(seconds * 2_000)
        for (s in 0 until seconds) {
            val marker = (startMarker + s).toByte()
            val chunk = ByteArray(2_000) { marker }
            val input = ByteBuffer.wrap(chunk)
            val output = ByteBuffer.allocate(2_000)
            buf.process(input, output)
            output.flip()
            output.get(out, s * 2_000, 2_000)
        }
        return out
    }

    @Test fun livePassthroughAndBack30SecondsReplaysEarlierAudioThenGoLiveSnapsBack() {
        val buf = newBuffer(maxSeconds = 60)
        // Stream 40 seconds tagged with marker byte 0..39.
        val liveOut = feedSeconds(buf, 40, startMarker = 0)
        assertEquals(0.toByte(), liveOut[0])
        assertEquals(39.toByte(), liveOut[39 * 2_000])

        val snapLive = buf.snapshot()
        assertTrue(snapLive.active)
        assertEquals(40_000L, snapLive.bufferedMs)
        assertEquals(0L, snapLive.behindLiveMs)
        assertTrue(snapLive.atLiveEdge)

        // Back 30 seconds: read cursor jumps to 10s (marker 10).
        val snapBack = buf.seekBackMs(30_000L)
        assertEquals(30_000L, snapBack.behindLiveMs)
        assertEquals(10_000L, snapBack.positionMs)
        assertFalse(snapBack.atLiveEdge)

        // Feed 2 more live seconds (markers 40, 41); output must replay markers 10 and 11!
        val replayed = feedSeconds(buf, 2, startMarker = 40)
        assertEquals(10.toByte(), replayed[0])
        assertEquals(11.toByte(), replayed[2_000])

        // Go live snaps immediately back to live edge without reporting pause drift.
        assertFalse(buf.goLive())
        val afterGoLive = buf.snapshot()
        assertEquals(0L, afterGoLive.behindLiveMs)
        assertTrue(afterGoLive.atLiveEdge)

        // Next live second (marker 42) outputs immediately.
        val resumedLive = feedSeconds(buf, 1, startMarker = 42)
        assertEquals(42.toByte(), resumedLive[0])
    }

    @Test fun ringWraparoundCapsCapacityAndClampsSeekBack() {
        val buf = newBuffer(maxSeconds = 20)
        // Stream 35 seconds into a 20-second ring (oldest retained is marker 15, newest is 34).
        feedSeconds(buf, 35, startMarker = 0)
        val snap = buf.snapshot()
        assertEquals(20_000L, snap.bufferedMs)
        assertEquals(20_000L, snap.capacityMs)

        // Asking to seek back 30 seconds clamps to available 20 seconds (marker 15).
        val back = buf.seekBackMs(30_000L)
        assertEquals(20_000L, back.behindLiveMs)
        assertEquals(0L, back.positionMs)

        val replayed = feedSeconds(buf, 1, startMarker = 35)
        assertEquals(15.toByte(), replayed[0])

        // Seek forward 10 seconds moves from 20s behind to 10s behind (marker 26 now that 35 was appended).
        buf.seekForwardMs(10_000L)
        val fwd = feedSeconds(buf, 1, startMarker = 36)
        assertEquals(26.toByte(), fwd[0])
    }

    @Test fun seekToFractionAndPauseDriftGoLiveWorkAccurately() {
        val buf = newBuffer(maxSeconds = 60)
        feedSeconds(buf, 40, startMarker = 0)

        val half = buf.seekToFraction(0.5f)
        assertEquals(20_000L, half.behindLiveMs)
        assertEquals(20_000L, half.positionMs)

        // Simulate user pausing for 15 seconds while stream was paused.
        buf.addPausedDriftMs(15_000L)
        val drifted = buf.snapshot()
        assertEquals(35_000L, drifted.behindLiveMs)
        assertEquals(40_000L, drifted.windowMs)

        // goLive() reports true because pause drift requires rejoining the live HTTP edge.
        assertTrue(buf.goLive())
        assertEquals(0L, buf.snapshot().behindLiveMs)
    }

    @Test fun disabledBufferPassesAudioThroughUntouchedAndResetClearsState() {
        val buf = newBuffer(maxSeconds = 30)
        buf.setEnabled(false)
        val raw = ByteArray(2_000) { (it % 127).toByte() }
        val out = ByteBuffer.allocate(2_000)
        buf.process(ByteBuffer.wrap(raw), out)
        out.flip()
        val copy = ByteArray(2_000).also { out.get(it) }
        assertArrayEquals(raw, copy)
        assertFalse(buf.snapshot().active)
        assertEquals(0L, buf.snapshot().bufferedMs)

        buf.setEnabled(true)
        feedSeconds(buf, 5, startMarker = 1)
        assertEquals(5_000L, buf.snapshot().bufferedMs)
        assertTrue(buf.snapshot().active)
        buf.reset(keepFormat = true)
        assertEquals(0L, buf.snapshot().bufferedMs)
        assertFalse(buf.snapshot().active)
    }

    @Test fun repeated30SecondRewindsStepBackUntilLessThan30SecondsRemain() {
        val buf = newBuffer(maxSeconds = 120)
        // Before 30s are buffered, positionMs < 30_000L.
        feedSeconds(buf, 20, startMarker = 0)
        assertTrue(buf.snapshot().positionMs < 30_000L)

        // Feed another 70s (90s total buffered) -> allows 3 consecutive 30s rewinds.
        feedSeconds(buf, 70, startMarker = 20)
        assertEquals(90_000L, buf.snapshot().positionMs)

        val r1 = buf.seekBackMs(30_000L)
        assertEquals(60_000L, r1.positionMs)
        assertEquals(30_000L, r1.behindLiveMs)

        val r2 = buf.seekBackMs(30_000L)
        assertEquals(30_000L, r2.positionMs)
        assertEquals(60_000L, r2.behindLiveMs)

        val r3 = buf.seekBackMs(30_000L)
        assertEquals(0L, r3.positionMs)
        assertEquals(90_000L, r3.behindLiveMs)
        assertTrue(r3.positionMs < 30_000L)

        // Go live returns cleanly to the live edge.
        buf.goLive()
        assertTrue(buf.snapshot().atLiveEdge)
    }
}
