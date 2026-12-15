package com.local.hive.mobile.playback

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The stereo-balance gain curve for the Now Playing cover swipe, and its 16-bit sample transform. */
class BalanceProcessorTest {
    private fun left(b: Float) = BalanceProcessor.gains(b).first
    private fun right(b: Float) = BalanceProcessor.gains(b).second

    /** Runs one stereo-16-bit chunk through a configured processor and returns the output L/R samples. */
    private fun run16(balance: Float, frames: List<Pair<Short, Short>>): List<Pair<Short, Short>> {
        BalanceProcessor.balance = balance
        val p = BalanceProcessor()
        p.configure(AudioProcessor.AudioFormat(44_100, 2, C.ENCODING_PCM_16BIT))
        p.flush()
        val input = ByteBuffer.allocate(frames.size * 4).order(ByteOrder.nativeOrder())
        frames.forEach { (l, r) -> input.putShort(l); input.putShort(r) }
        input.flip()
        p.queueInput(input)
        val out = p.output.order(ByteOrder.nativeOrder())
        val result = ArrayList<Pair<Short, Short>>()
        while (out.remaining() >= 4) result += out.short to out.short
        BalanceProcessor.balance = 0f
        return result
    }

    @Test fun centredPassesSamplesThroughUnchanged() {
        val frames = listOf<Pair<Short, Short>>(1000.toShort() to (-2000).toShort(), 30000.toShort() to 15000.toShort())
        assertEquals(frames, run16(0f, frames))
    }

    @Test fun hardRightZeroesTheLeftChannelAndKeepsTheRight() {
        val out = run16(1f, listOf(12345.toShort() to (-9000).toShort()))
        assertEquals(0.toShort(), out[0].first)
        assertEquals((-9000).toShort(), out[0].second)
    }

    @Test fun halfLeftHalvesTheRightChannelOnly() {
        val out = run16(-0.5f, listOf(8000.toShort() to 8000.toShort()))
        assertEquals(8000.toShort(), out[0].first)
        assertEquals(4000.toShort(), out[0].second)
    }

    @Test fun centredLeavesBothChannelsFull() {
        assertEquals(1f, left(0f), 0f)
        assertEquals(1f, right(0f), 0f)
    }

    @Test fun hardRightSilencesTheLeftChannel() {
        assertEquals(0f, left(1f), 0f)
        assertEquals(1f, right(1f), 0f)
    }

    @Test fun hardLeftSilencesTheRightChannel() {
        assertEquals(1f, left(-1f), 0f)
        assertEquals(0f, right(-1f), 0f)
    }

    @Test fun partwayAttenuatesOnlyTheFarChannel() {
        // Half right: left halves, right untouched (centre stays at full level).
        assertEquals(0.5f, left(0.5f), 1e-6f)
        assertEquals(1f, right(0.5f), 0f)
        // Half left: the mirror image.
        assertEquals(1f, left(-0.5f), 0f)
        assertEquals(0.5f, right(-0.5f), 1e-6f)
    }

    @Test fun beyondTheEndsIsClamped() {
        assertEquals(left(1f), left(4f), 0f)
        assertEquals(right(-1f), right(-9f), 0f)
    }
}
