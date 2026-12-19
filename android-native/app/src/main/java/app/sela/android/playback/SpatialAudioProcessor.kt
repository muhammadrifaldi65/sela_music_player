package app.sela.android.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Stereo spatial mode: mid/side widening plus a short low-passed cross-feed.
 * This is a stereo effect, not an object-based Dolby Atmos decoder; multichannel input is left
 * untouched so an actual E-AC-3/JOC mix keeps its own spatial rendering.
 */
@UnstableApi
class SpatialAudioProcessor : BaseAudioProcessor() {
    @Volatile
    var enabled: Boolean = false

    private var delayLeft = FloatArray(0)
    private var delayRight = FloatArray(0)
    private var delayIndex = 0
    private var lowpassLeft = 0f
    private var lowpassRight = 0f
    private var limiterGain = 1f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT || inputAudioFormat.channelCount != 2) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        val samples = (inputAudioFormat.sampleRate * DELAY_MS / 1000f).roundToInt().coerceAtLeast(1)
        if (delayLeft.size != samples) {
            delayLeft = FloatArray(samples)
            delayRight = FloatArray(samples)
        }
        onFlush()
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val frames = inputBuffer.remaining() / BYTES_PER_FRAME
        if (frames == 0) return
        val output = replaceOutputBuffer(frames * BYTES_PER_FRAME)
        if (!enabled || delayLeft.isEmpty()) {
            output.put(inputBuffer)
            output.flip()
            return
        }
        inputBuffer.order(ByteOrder.nativeOrder())
        output.order(ByteOrder.nativeOrder())
        var d = delayIndex
        var lpL = lowpassLeft
        var lpR = lowpassRight
        val delaySize = delayLeft.size
        repeat(frames) {
            val left = inputBuffer.short / 32768f
            val right = inputBuffer.short / 32768f
            val mid = (left + right) * 0.5f
            val side = (left - right) * 0.5f * WIDTH_GAIN
            var outL = mid + side
            var outR = mid - side
            lpL += LOWPASS * (delayRight[d] - lpL)
            lpR += LOWPASS * (delayLeft[d] - lpR)
            outL = (outL + lpL * CROSSFEED) * OUTPUT_GAIN
            outR = (outR + lpR * CROSSFEED) * OUTPUT_GAIN
            delayLeft[d] = left
            delayRight[d] = right
            d = (d + 1) % delaySize
            val peak = maxOf(abs(outL), abs(outR))
            val targetGain = if (peak > 0.98f) 0.98f / peak else 1f
            limiterGain = if (targetGain < limiterGain) targetGain
            else limiterGain + 0.0008f * (targetGain - limiterGain)
            output.putShort((outL * limiterGain).coerceIn(-1f, 1f).times(32767f).roundToInt().toShort())
            output.putShort((outR * limiterGain).coerceIn(-1f, 1f).times(32767f).roundToInt().toShort())
        }
        delayIndex = d
        lowpassLeft = lpL
        lowpassRight = lpR
        output.flip()
    }

    override fun onFlush() {
        delayLeft.fill(0f)
        delayRight.fill(0f)
        delayIndex = 0
        lowpassLeft = 0f
        lowpassRight = 0f
        limiterGain = 1f
    }

    override fun onReset() {
        delayLeft = FloatArray(0)
        delayRight = FloatArray(0)
        onFlush()
    }

    private companion object {
        const val BYTES_PER_FRAME = 4
        const val DELAY_MS = 15
        const val WIDTH_GAIN = 2.5f
        const val OUTPUT_GAIN = 0.82f
        const val CROSSFEED = 0.2f
        const val LOWPASS = 0.3f
    }
}