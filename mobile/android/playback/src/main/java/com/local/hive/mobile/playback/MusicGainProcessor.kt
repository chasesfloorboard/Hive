package com.local.hive.mobile.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A final, whole-signal music gain in [0, 1], applied just before output.
 *
 * Its one job is to make the SYSTEM "Media" volume slider control Hive's music even when a call has
 * forced the music onto the call's voice stream. Normally (no call) the music plays under
 * [C.USAGE_MEDIA], so the Media slider already scales it at the stream and this stays a pass-through
 * ([gain] = 1). During a call Hive re-tags the music onto [C.USAGE_VOICE_COMMUNICATION] so it isn't
 * muted (see [CallThroughController]); that stream is driven by the system's "Call" slider, which would
 * otherwise be the only knob — moving the music and the caller together. So while a call is on,
 * [CallThroughController] mirrors the Media slider's level into [gain] here, giving the music its own
 * level again: the Media slider is the Hive volume, the Call slider is the caller, even though both
 * sounds share the one stream. (The Call slider still scales the whole stream, so it nudges the music
 * too — the user has accepted that; the point is an independent Media/Hive control.)
 *
 * It is point-wise (out[i] depends only on in[i]) and channel-agnostic — a scalar on every sample — so
 * it is safe whether or not media3 aliases the input and output buffers, and needs no channel layout.
 * Only 16-bit and float PCM are touched; any other encoding passes straight through.
 *
 * Like [BalanceProcessor], the value lives on the companion so the single playback process shares it
 * across the main player and the crossfade companion at once.
 */
class MusicGainProcessor : BaseAudioProcessor() {

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT || inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT)
            inputAudioFormat else AudioProcessor.AudioFormat.NOT_SET

    override fun queueInput(inputBuffer: ByteBuffer) {
        val g = gain.coerceIn(0f, 1f)
        val pos = inputBuffer.position()
        val limit = inputBuffer.limit()
        // Read each sample by ABSOLUTE index from the input and write it in order to the output, so this
        // is correct whether media3 hands us a separate output buffer or the input buffer itself (a bulk
        // copy of an aliased buffer would corrupt it). Native byte order matches the decoder's PCM.
        val out = replaceOutputBuffer(limit - pos).order(ByteOrder.nativeOrder())
        val src = inputBuffer.duplicate().order(ByteOrder.nativeOrder())
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) {
            var i = pos
            while (i + 2 <= limit) {
                out.putShort((src.getShort(i) * g).toInt().coerceIn(-32768, 32767).toShort())
                i += 2
            }
            while (i < limit) { out.put(src.get(i)); i++ } // odd trailing byte: pass through
        } else { // ENCODING_PCM_FLOAT: 32-bit float samples.
            var i = pos
            while (i + 4 <= limit) {
                out.putFloat(src.getFloat(i) * g)
                i += 4
            }
            while (i < limit) { out.put(src.get(i)); i++ }
        }
        inputBuffer.position(limit) // mark the input fully consumed
        out.flip()
    }

    companion object {
        /**
         * The music level in [0, 1], shared across the one playback process. 1 = pass-through (the
         * no-call default, where the Media stream slider already scales the music). Set below 1 only
         * while a call has moved the music onto the voice stream, to mirror the Media slider there.
         */
        @Volatile
        var gain: Float = 1f

        /** The system Media-stream level as a [0, 1] gain. A non-positive max (no media stream) is pass-through. */
        fun levelFrom(streamVolume: Int, maxVolume: Int): Float =
            if (maxVolume <= 0) 1f else (streamVolume.toFloat() / maxVolume).coerceIn(0f, 1f)
    }
}
