package com.local.hive.mobile.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The whole-signal music gain that binds the system Media slider to Hive's music while a call has it on
 * the voice stream: the [0,1] level mapping, and the 16-bit / float PCM transform.
 */
class MusicGainProcessorTest {

    /** Runs one stereo-16-bit chunk through a configured processor at [gain] and returns the output samples. */
    private fun run16(gain: Float, samples: List<Short>): List<Short> {
        MusicGainProcessor.gain = gain
        val p = MusicGainProcessor()
        p.configure(AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT))
        p.flush()
        val input = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.nativeOrder())
        samples.forEach { input.putShort(it) }
        input.flip()
        p.queueInput(input)
        val out = p.output.order(ByteOrder.nativeOrder())
        val result = ArrayList<Short>()
        while (out.remaining() >= 2) result += out.short
        MusicGainProcessor.gain = 1f
        return result
    }

    private fun runFloat(gain: Float, samples: List<Float>): List<Float> {
        MusicGainProcessor.gain = gain
        val p = MusicGainProcessor()
        p.configure(AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_FLOAT))
        p.flush()
        val input = ByteBuffer.allocate(samples.size * 4).order(ByteOrder.nativeOrder())
        samples.forEach { input.putFloat(it) }
        input.flip()
        p.queueInput(input)
        val out = p.output.order(ByteOrder.nativeOrder())
        val result = ArrayList<Float>()
        while (out.remaining() >= 4) result += out.float
        MusicGainProcessor.gain = 1f
        return result
    }

    @Test fun fullGainPassesSamplesThroughUnchanged() {
        val s = listOf<Short>(1000, -2000, 30000, -30000)
        assertEquals(s, run16(1f, s))
    }

    @Test fun halfGainHalvesEverySample() {
        assertEquals(listOf<Short>(500, -1000, 4000), run16(0.5f, listOf(1000, -2000, 8000)))
    }

    @Test fun zeroGainSilencesEverySample() {
        assertEquals(listOf<Short>(0, 0, 0), run16(0f, listOf(1000, -2000, 32767)))
    }

    @Test fun floatSamplesAreScaled() {
        val out = runFloat(0.25f, listOf(1.0f, -0.4f, 0.8f))
        assertEquals(0.25f, out[0], 1e-6f)
        assertEquals(-0.1f, out[1], 1e-6f)
        assertEquals(0.2f, out[2], 1e-6f)
    }

    @Test fun gainIsClampedToUnitRangeSoItNeverAmplifies() {
        // Even a stray >1 value only ever passes through, never boosts past the sample.
        assertEquals(listOf<Short>(10000), run16(5f, listOf(10000)))
    }

    @Test fun levelMapsStreamVolumeOntoZeroToOne() {
        assertEquals(0.5f, MusicGainProcessor.levelFrom(5, 10), 0f)
        assertEquals(0f, MusicGainProcessor.levelFrom(0, 10), 0f)
        assertEquals(1f, MusicGainProcessor.levelFrom(10, 10), 0f)
    }

    @Test fun noMediaStreamIsPassThrough() {
        assertEquals(1f, MusicGainProcessor.levelFrom(0, 0), 0f)
        assertEquals(1f, MusicGainProcessor.levelFrom(3, -1), 0f)
    }
}
