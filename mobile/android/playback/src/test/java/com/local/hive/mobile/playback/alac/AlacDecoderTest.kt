package com.local.hive.mobile.playback.alac

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sample-exact decode tests for [AlacDecoder].
 *
 * The fixtures under `resources/alac/` were produced with ffmpeg:
 *   - `*.frames`   concatenated raw ALAC packets from an .m4a's mdat
 *   - `*.cookie`   the 24-byte ALACSpecificConfig (magic cookie)
 *   - `*.ref.pcm`  ffmpeg's own decode of the same file to signed 16-bit
 *                  little-endian interleaved PCM
 * A correct decoder must reproduce `*.ref.pcm` byte-for-byte. The audio is a
 * synthetic tone + noise (no copyright, no personal data); the final packet is
 * a partial frame, so the partial-frame path is exercised too.
 */
class AlacDecoderTest {

    private fun res(name: String): ByteArray =
        javaClass.getResourceAsStream("/alac/$name")!!.readBytes()

    private fun decodeAll(prefix: String, frameSizes: IntArray): ByteArray {
        val cookie = res("$prefix.cookie")
        val frames = res("$prefix.frames")
        val dec = AlacDecoder(cookie)
        val out = ByteArray(dec.maxOutputBytes())
        val sink = java.io.ByteArrayOutputStream()
        var off = 0
        for (size in frameSizes) {
            val n = dec.decode(frames, off, size, out)
            sink.write(out, 0, n * dec.numChannels * dec.bytesPerSample)
            off += size
        }
        return sink.toByteArray()
    }

    @Test
    fun stereo16MatchesFfmpegReferenceByteForByte() {
        val cookie = res("stereo16.cookie")
        val dec = AlacDecoder(cookie)
        assertEquals(16, dec.bitDepth)
        assertEquals(2, dec.numChannels)
        assertEquals(4096, dec.frameLength)
        assertEquals(44100, dec.sampleRate)

        val got = decodeAll("stereo16", intArrayOf(11417, 11411, 4221))
        val expected = res("stereo16.ref.pcm")
        assertSampleExact(expected, got)
    }

    @Test
    fun mono16MatchesFfmpegReferenceByteForByte() {
        val cookie = res("mono16.cookie")
        val dec = AlacDecoder(cookie)
        assertEquals(16, dec.bitDepth)
        assertEquals(1, dec.numChannels)

        val got = decodeAll("mono16", intArrayOf(6158, 6147, 2282))
        val expected = res("mono16.ref.pcm")
        assertSampleExact(expected, got)
    }

    private fun assertSampleExact(expected: ByteArray, got: ByteArray) {
        assertEquals("decoded PCM length", expected.size, got.size)
        // Report the first mismatch as a sample index/value, which is far easier
        // to debug than a raw byte offset if the port ever regresses.
        var firstBad = -1
        for (i in expected.indices) {
            if (expected[i] != got[i]) { firstBad = i; break }
        }
        if (firstBad >= 0) {
            val s = firstBad / 2
            val e = ((expected[firstBad * 0 + (s * 2)].toInt() and 0xff) or (expected[s * 2 + 1].toInt() shl 8))
            val g = ((got[s * 2].toInt() and 0xff) or (got[s * 2 + 1].toInt() shl 8))
            assertTrue("first mismatch at sample $s (byte $firstBad): expected 16-bit $e, got $g", false)
        }
    }
}
