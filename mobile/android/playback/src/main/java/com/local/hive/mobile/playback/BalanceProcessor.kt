package com.local.hive.mobile.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder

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
        val pos = inputBuffer.position()
        val limit = inputBuffer.limit()
        // media3 may hand us an output buffer that IS the input buffer, so we must never bulk-copy
        // (ByteBuffer.put(self) throws) and never read a sample after its slot could have been
        // overwritten. Balance is point-wise — out[i] depends only on in[i] — so we read each sample by
        // ABSOLUTE index straight from the input and write it to the output in order: safe whether the
        // two buffers alias or not. Native byte order matches the PCM the decoder produces.
        val out = replaceOutputBuffer(limit - pos).order(ByteOrder.nativeOrder())
        val src = inputBuffer.duplicate().order(ByteOrder.nativeOrder())
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) {
            var i = pos
            while (i + 4 <= limit) {
                out.putShort((src.getShort(i) * leftGain).toInt().coerceIn(-32768, 32767).toShort())
                out.putShort((src.getShort(i + 2) * rightGain).toInt().coerceIn(-32768, 32767).toShort())
                i += 4
            }
            while (i < limit) { out.put(src.get(i)); i++ } // odd tail (never for aligned stereo): pass through
        } else { // ENCODING_PCM_FLOAT: a stereo frame is two 32-bit floats (8 bytes).
            var i = pos
            while (i + 8 <= limit) {
                out.putFloat(src.getFloat(i) * leftGain)
                out.putFloat(src.getFloat(i + 4) * rightGain)
                i += 8
            }
            while (i < limit) { out.put(src.get(i)); i++ }
        }
        inputBuffer.position(limit) // mark the input fully consumed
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
