package app.openradio.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import app.openradio.domain.LiveTimeShiftBuffer
import app.openradio.domain.TimeShiftSnapshot
import java.nio.ByteBuffer

/**
 * Media3 [AudioProcessor] backed by [LiveTimeShiftBuffer] so non-seekable live streams
 * (Icecast, Shoutcast, non-DVR HLS) support short on-device pause, Back 30 seconds rewind,
 * scrubbing, and instant Go live across any audio codec ExoPlayer decodes.
 */
@OptIn(UnstableApi::class)
class LiveTimeShiftAudioProcessor(
    private val buffer: LiveTimeShiftBuffer = LiveTimeShiftBuffer(),
) : BaseAudioProcessor() {

    fun setEnabled(enabled: Boolean) = buffer.setEnabled(enabled)
    fun resetBuffer() = buffer.reset(keepFormat = true)
    fun seekBackMs(deltaMs: Long): TimeShiftSnapshot = buffer.seekBackMs(deltaMs)
    fun seekForwardMs(deltaMs: Long): TimeShiftSnapshot = buffer.seekForwardMs(deltaMs)
    fun seekToFraction(fraction: Float): TimeShiftSnapshot = buffer.seekToFraction(fraction)
    fun goLive(): Boolean = buffer.goLive()
    fun addPausedDriftMs(deltaMs: Long) = buffer.addPausedDriftMs(deltaMs)
    fun snapshot(): TimeShiftSnapshot = buffer.snapshot()

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        val bytesPerSample = when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT -> 2
            C.ENCODING_PCM_FLOAT -> 4
            else -> return AudioProcessor.AudioFormat.NOT_SET
        }
        buffer.configure(inputAudioFormat.sampleRate, inputAudioFormat.channelCount, bytesPerSample)
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        val out = replaceOutputBuffer(remaining)
        buffer.process(inputBuffer, out)
        out.flip()
    }

    override fun onReset() {
        buffer.reset(keepFormat = false)
    }
}
