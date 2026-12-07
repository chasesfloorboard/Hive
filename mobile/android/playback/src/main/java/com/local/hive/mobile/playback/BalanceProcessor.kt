package com.local.hive.mobile.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer

/**
 * Stereo balance (pan) applied just before output. A sideways drag on the Now Playing cover sets
 * [balance] in [-1, 1]: -1 is hard left, +1 hard right, 0 centred. It attenuates the channel you pan
 * away from (the classic balance control) so the near side stays at full level and the centre is
 * unchanged. Only stereo PCM (16-bit or float) is affected; any other layout passes straight through.
 *
 * The value lives on the companion so the one playback process shares it across the main player and a
 * crossfade companion alike — the session command just writes [balance] and every sink reads it.
 */
class BalanceProcessor : BaseAudioProcessor() {

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (inputAudioFormat.channelCount == 2 &&
            (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT || inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT)
        ) inputAudioFormat else AudioProcessor.AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        val (leftGain, rightGain) = gains(balance)
        val out = replaceOutputBuffer(inputBuffer.remaining())
        when {
            // Centred (or close enough that neither side is touched): a straight copy, no per-sample work.
            leftGain == 1f && rightGain == 1f -> out.put(inputBuffer)
            inputAudioFormat.encoding == C.ENCODING_PCM_16BIT -> {
                // A frame is two 16-bit samples (4 bytes); only ever take whole frames so a short/odd
                // input can never underflow and surface as a playback error that skips the song.
                while (inputBuffer.remaining() >= 4) {
                    out.putShort((inputBuffer.short * leftGain).toInt().coerceIn(-32768, 32767).toShort())
                    out.putShort((inputBuffer.short * rightGain).toInt().coerceIn(-32768, 32767).toShort())
                }
                while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
            }
            else -> { // ENCODING_PCM_FLOAT: a frame is two 32-bit floats (8 bytes).
                while (inputBuffer.remaining() >= 8) {
                    out.putFloat(inputBuffer.float * leftGain)
                    out.putFloat(inputBuffer.float * rightGain)
                }
                while (inputBuffer.hasRemaining()) out.put(inputBuffer.get())
            }
        }
        out.flip()
    }

    companion object {
        /** -1 (hard left) .. 0 (centre) .. 1 (hard right); shared across the one playback process. */
        @Volatile
        var balance: Float = 0f

        /** Left/right gains for a balance in [-1, 1]: the channel you pan away from is attenuated, the near one stays at 1. */
        fun gains(balance: Float): Pair<Float, Float> {
            val b = balance.coerceIn(-1f, 1f)
            val left = if (b > 0f) 1f - b else 1f
            val right = if (b < 0f) 1f + b else 1f
            return left to right
        }
    }
}
