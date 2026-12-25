package com.local.hive.mobile.playback.alac

import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.decoder.SimpleDecoderOutputBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Exercises the media3 glue in [AlacMediaDecoder] — input/output buffer handling,
 * output sizing and the byte copy — on the JVM (media3's SimpleDecoder buffers are
 * pure Java, so no device is needed). Reuses the sample-exact stereo fixture, so a
 * pass means the whole decode path from a media3 DecoderInputBuffer to a PCM
 * output buffer is correct, not just the raw [AlacDecoder].
 */
class AlacMediaDecoderTest {

    private fun res(name: String): ByteArray =
        javaClass.getResourceAsStream("/alac/$name")!!.readBytes()

    @Test
    fun decodesPacketsThroughMedia3BuffersMatchingReference() {
        val cookie = res("stereo16.cookie")
        val frames = res("stereo16.frames")
        val ref = res("stereo16.ref.pcm")
        val sizes = intArrayOf(11417, 11411, 4221)

        val decoder = AlacMediaDecoder(4, 4, 64 * 1024, cookie)
        val sink = java.io.ByteArrayOutputStream()
        var off = 0
        for (size in sizes) {
            val input = DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)
            input.ensureSpaceForWrite(size)
            input.data!!.put(frames, off, size)
            input.data!!.flip()
            input.timeUs = off.toLong()
            val output = SimpleDecoderOutputBuffer { /* release no-op for the test */ }
            val err = decoder.decodeForTest(input, output)
            assertNull("decode error", err)
            val data = output.data!!
            val bytes = ByteArray(data.remaining())
            data.get(bytes)
            sink.write(bytes)
            off += size
        }
        decoder.release()

        val got = sink.toByteArray()
        assertEquals("decoded PCM length via media3 buffers", ref.size, got.size)
        var bad = -1
        for (i in ref.indices) if (ref[i] != got[i]) { bad = i; break }
        assertEquals("first mismatching byte index (-1 = none)", -1, bad)
        assertEquals(C_PCM_16BIT, decoder.pcmEncoding)
        assertEquals(2, decoder.channelCount)
        assertEquals(44100, decoder.sampleRate)
    }

    private companion object {
        // androidx.media3.common.C.ENCODING_PCM_16BIT is 2.
        const val C_PCM_16BIT = 2
    }
}
