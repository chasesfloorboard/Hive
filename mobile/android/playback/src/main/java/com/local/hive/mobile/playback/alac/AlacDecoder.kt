/*
 * ALAC (Apple Lossless) software decoder.
 *
 * This is a Kotlin port of Apple's open-source ALAC reference decoder
 * (https://github.com/macosforge/alac), used under the Apache License 2.0.
 * The bitstream parsing (ALACDecoder.cpp), adaptive-Golomb decode (ag_dec.c),
 * dynamic predictor (dp_dec.c) and matrix/un-mix routines (matrix_dec.c) are
 * reproduced here in Kotlin; the algorithms and constants are Apple's.
 *
 * Original work:
 *   Copyright (c) 2011 Apple Inc. All rights reserved.
 *
 *   Licensed under the Apache License, Version 2.0 (the "License");
 *   you may not use this file except in compliance with the License.
 *   You may obtain a copy of the License at
 *
 *       http://www.apache.org/licenses/LICENSE-2.0
 *
 *   Unless required by applicable law or agreed to in writing, software
 *   distributed under the License is distributed on an "AS IS" BASIS,
 *   WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 *   See the License for the specific language governing permissions and
 *   limitations under the License.
 *
 * Why this exists: Android's platform MediaCodec has no ALAC audio decoder on
 * most devices (verified: the Pixel line ships no audio/alac decoder), so media3
 * cannot play Apple Lossless files out of the box. This pure-Kotlin decoder lets
 * Hive decode ALAC itself and feed PCM to the audio sink.
 */
package com.local.hive.mobile.playback.alac

/** Thrown when an ALAC magic cookie or packet is malformed. */
class AlacException(message: String) : Exception(message)

/**
 * Decodes Apple Lossless packets to interleaved little-endian PCM.
 *
 * Construct once per track from the `alac` magic cookie (the ALACSpecificConfig,
 * optionally wrapped in `frma`/`alac` atoms, exactly as media3 hands it over as
 * `Format.initializationData`). Then call [decode] once per encoded packet.
 *
 * Not thread-safe: the internal buffers are reused across calls, so confine one
 * instance to a single decode thread.
 */
class AlacDecoder(magicCookie: ByteArray) {

    // ---- ALACSpecificConfig (the 24-byte magic cookie) --------------------
    val frameLength: Int
    val bitDepth: Int
    private val pb: Int
    private val mb: Int
    private val kb: Int
    val numChannels: Int
    private val maxRun: Int
    val sampleRate: Int

    /** Bytes per sample in the little-endian PCM output (2 for 16-bit, 3 for 20/24-bit, 4 for 32-bit). */
    val bytesPerSample: Int

    // ---- working buffers (reused across packets) --------------------------
    private val mixU: IntArray
    private val mixV: IntArray
    private val predictor: IntArray
    private val shiftBuffer: IntArray
    private val coefsU = ShortArray(32)
    private val coefsV = ShortArray(32)

    init {
        var p = 0
        val c = magicCookie
        // Skip a leading 'frma' atom (size + 'frma' + ...) if present, then an 'alac' atom header.
        if (c.size >= 12 && c[4] == 'f'.code.toByte() && c[5] == 'r'.code.toByte() &&
            c[6] == 'm'.code.toByte() && c[7] == 'a'.code.toByte()
        ) p += 12
        if (c.size >= p + 12 && c[p + 4] == 'a'.code.toByte() && c[p + 5] == 'l'.code.toByte() &&
            c[p + 6] == 'a'.code.toByte() && c[p + 7] == 'c'.code.toByte()
        ) p += 12
        if (c.size < p + 24) throw AlacException("magic cookie too short (${c.size} bytes)")

        frameLength = be32(c, p + 0)
        val compatibleVersion = c[p + 4].toInt() and 0xff
        bitDepth = c[p + 5].toInt() and 0xff
        pb = c[p + 6].toInt() and 0xff
        mb = c[p + 7].toInt() and 0xff
        kb = c[p + 8].toInt() and 0xff
        numChannels = c[p + 9].toInt() and 0xff
        maxRun = be16(c, p + 10)
        // maxFrameBytes (p+12) and avgBitRate (p+16) are not needed for decode.
        sampleRate = be32(c, p + 20)

        if (compatibleVersion > 0) throw AlacException("unsupported ALAC version $compatibleVersion")
        if (frameLength <= 0 || numChannels <= 0) throw AlacException("bad ALAC config")
        if (bitDepth != 16 && bitDepth != 20 && bitDepth != 24 && bitDepth != 32) {
            throw AlacException("unsupported ALAC bit depth $bitDepth")
        }

        bytesPerSample = when (bitDepth) {
            16 -> 2
            20, 24 -> 3
            else -> 4
        }
        mixU = IntArray(frameLength)
        mixV = IntArray(frameLength)
        predictor = IntArray(frameLength)
        shiftBuffer = IntArray(frameLength * 2)
    }

    /** Largest PCM output one packet can produce, in bytes. */
    fun maxOutputBytes(): Int = frameLength * numChannels * bytesPerSample

    /**
     * Decodes one ALAC packet into [out] as interleaved little-endian PCM and
     * returns the number of sample frames produced (samples per channel).
     * [out] must be at least [maxOutputBytes] bytes.
     */
    fun decode(packet: ByteArray, offset: Int, length: Int, out: ByteArray): Int {
        if (length <= 0) throw AlacException("empty packet")
        val bits = BitStream(packet, offset, length)
        var channelIndex = 0
        var outSamples = frameLength

        loop@ while (true) {
            if (!bits.hasMore()) throw AlacException("ran off end of packet")
            when (val tag = bits.readSmall(3)) {
                ID_SCE, ID_LFE -> {
                    bits.readSmall(4) // elementInstanceTag
                    if (bits.read(12) != 0) throw AlacException("bad SCE header")
                    val headerByte = bits.read(4)
                    val partialFrame = headerByte ushr 3
                    var bytesShifted = (headerByte ushr 1) and 0x3
                    if (bytesShifted == 3) throw AlacException("bad shift")
                    val escapeFlag = headerByte and 0x1
                    var chanBits = bitDepth - (bytesShifted * 8)
                    var numSamples = frameLength
                    if (partialFrame != 0) numSamples = (bits.read(16) shl 16) or bits.read(16)

                    var shiftSave = 0
                    if (escapeFlag == 0) {
                        bits.read(8) // mixBits (mono: unused)
                        bits.read(8) // mixRes
                        var hb = bits.read(8)
                        val modeU = hb ushr 4
                        val denShiftU = hb and 0xf
                        hb = bits.read(8)
                        val pbFactorU = hb ushr 5
                        val numU = hb and 0x1f
                        for (i in 0 until numU) coefsU[i] = bits.read(16).toShort()
                        if (bytesShifted != 0) {
                            shiftSave = bits.position()
                            bits.advance(bytesShifted * 8 * numSamples)
                        }
                        dynDecompress(mb, (pb * pbFactorU) / 4, kb, numSamples, chanBits, bits)
                        if (modeU == 0) {
                            unpcBlock(predictor, mixU, numSamples, coefsU, numU, chanBits, denShiftU)
                        } else {
                            unpcBlock(predictor, predictor, numSamples, null, 31, chanBits, 0)
                            unpcBlock(predictor, mixU, numSamples, coefsU, numU, chanBits, denShiftU)
                        }
                    } else {
                        val shift = 32 - chanBits
                        if (chanBits <= 16) {
                            for (i in 0 until numSamples) {
                                var v = bits.read(chanBits)
                                v = (v shl shift) shr shift
                                mixU[i] = v
                            }
                        } else {
                            val extra = chanBits - 16
                            for (i in 0 until numSamples) {
                                var v = bits.read(16)
                                v = (v shl 16) shr shift
                                mixU[i] = v or bits.read(extra)
                            }
                        }
                        bytesShifted = 0
                    }

                    if (bytesShifted != 0) readShift(bits, shiftSave, numSamples, 1, bytesShifted)
                    writeMono(out, channelIndex, numSamples, bytesShifted)
                    channelIndex += 1
                    outSamples = numSamples
                }

                ID_CPE -> {
                    if (channelIndex + 2 > numChannels) break@loop
                    bits.readSmall(4) // elementInstanceTag
                    if (bits.read(12) != 0) throw AlacException("bad CPE header")
                    val headerByte = bits.read(4)
                    val partialFrame = headerByte ushr 3
                    var bytesShifted = (headerByte ushr 1) and 0x3
                    if (bytesShifted == 3) throw AlacException("bad shift")
                    val escapeFlag = headerByte and 0x1
                    var chanBits = bitDepth - (bytesShifted * 8) + 1
                    var numSamples = frameLength
                    if (partialFrame != 0) numSamples = (bits.read(16) shl 16) or bits.read(16)

                    var mixBits = 0
                    var mixRes = 0
                    var shiftSave = 0
                    if (escapeFlag == 0) {
                        mixBits = bits.read(8)
                        mixRes = bits.read(8).toByte().toInt() // signed
                        var hb = bits.read(8)
                        val modeU = hb ushr 4
                        val denShiftU = hb and 0xf
                        hb = bits.read(8)
                        val pbFactorU = hb ushr 5
                        val numU = hb and 0x1f
                        for (i in 0 until numU) coefsU[i] = bits.read(16).toShort()
                        hb = bits.read(8)
                        val modeV = hb ushr 4
                        val denShiftV = hb and 0xf
                        hb = bits.read(8)
                        val pbFactorV = hb ushr 5
                        val numV = hb and 0x1f
                        for (i in 0 until numV) coefsV[i] = bits.read(16).toShort()
                        if (bytesShifted != 0) {
                            shiftSave = bits.position()
                            bits.advance(bytesShifted * 8 * 2 * numSamples)
                        }
                        // left ("U") channel
                        dynDecompress(mb, (pb * pbFactorU) / 4, kb, numSamples, chanBits, bits)
                        if (modeU == 0) {
                            unpcBlock(predictor, mixU, numSamples, coefsU, numU, chanBits, denShiftU)
                        } else {
                            unpcBlock(predictor, predictor, numSamples, null, 31, chanBits, 0)
                            unpcBlock(predictor, mixU, numSamples, coefsU, numU, chanBits, denShiftU)
                        }
                        // right ("V") channel
                        dynDecompress(mb, (pb * pbFactorV) / 4, kb, numSamples, chanBits, bits)
                        if (modeV == 0) {
                            unpcBlock(predictor, mixV, numSamples, coefsV, numV, chanBits, denShiftV)
                        } else {
                            unpcBlock(predictor, predictor, numSamples, null, 31, chanBits, 0)
                            unpcBlock(predictor, mixV, numSamples, coefsV, numV, chanBits, denShiftV)
                        }
                    } else {
                        chanBits = bitDepth
                        val shift = 32 - chanBits
                        if (chanBits <= 16) {
                            for (i in 0 until numSamples) {
                                var v = bits.read(chanBits); v = (v shl shift) shr shift; mixU[i] = v
                                v = bits.read(chanBits); v = (v shl shift) shr shift; mixV[i] = v
                            }
                        } else {
                            val extra = chanBits - 16
                            for (i in 0 until numSamples) {
                                var v = bits.read(16); v = (v shl 16) shr shift; mixU[i] = v or bits.read(extra)
                                v = bits.read(16); v = (v shl 16) shr shift; mixV[i] = v or bits.read(extra)
                            }
                        }
                        mixBits = 0; mixRes = 0; bytesShifted = 0
                    }

                    if (bytesShifted != 0) readShift(bits, shiftSave, numSamples, 2, bytesShifted)
                    writeStereo(out, channelIndex, numSamples, mixBits, mixRes, bytesShifted)
                    channelIndex += 2
                    outSamples = numSamples
                }

                ID_DSE -> skipDataStreamElement(bits)
                ID_FIL -> skipFillElement(bits)
                ID_END -> { bits.byteAlign(); break@loop }
                ID_CCE, ID_PCE -> throw AlacException("unsupported ALAC element $tag")
                else -> throw AlacException("bad element tag $tag")
            }
            if (channelIndex >= numChannels) break@loop
        }

        // Any channels the bitstream didn't fill are already zero (fresh out buffer region
        // is the caller's responsibility; we only write what we decoded). Zero the tail here
        // so partially-decoded frames don't leak stale data from a previous packet.
        if (channelIndex < numChannels) {
            for (ch in channelIndex until numChannels) {
                var bi = ch * bytesPerSample
                val stride = numChannels * bytesPerSample
                for (i in 0 until outSamples) {
                    for (b in 0 until bytesPerSample) out[bi + b] = 0
                    bi += stride
                }
            }
        }
        return outSamples
    }

    // ---- output conversion -------------------------------------------------

    private fun writeMono(out: ByteArray, channelIndex: Int, n: Int, bytesShifted: Int) {
        val stride = numChannels * bytesPerSample
        var bi = channelIndex * bytesPerSample
        val shift = bytesShifted * 8
        for (i in 0 until n) {
            var v = mixU[i]
            if (shift != 0) v = (v shl shift) or shiftBuffer[i]
            putLe(out, bi, v)
            bi += stride
        }
    }

    private fun writeStereo(out: ByteArray, channelIndex: Int, n: Int, mixBits: Int, mixRes: Int, bytesShifted: Int) {
        val stride = numChannels * bytesPerSample
        var bi = channelIndex * bytesPerSample
        val shift = bytesShifted * 8
        if (mixRes != 0) {
            var k = 0
            for (i in 0 until n) {
                val u = mixU[i]; val vv = mixV[i]
                var l = u + vv - ((mixRes * vv) shr mixBits)
                var r = l - vv
                if (shift != 0) { l = (l shl shift) or shiftBuffer[k]; r = (r shl shift) or shiftBuffer[k + 1]; k += 2 }
                putLe(out, bi, l)
                putLe(out, bi + bytesPerSample, r)
                bi += stride
            }
        } else {
            var k = 0
            for (i in 0 until n) {
                var l = mixU[i]; var r = mixV[i]
                if (shift != 0) { l = (l shl shift) or shiftBuffer[k]; r = (r shl shift) or shiftBuffer[k + 1]; k += 2 }
                putLe(out, bi, l)
                putLe(out, bi + bytesPerSample, r)
                bi += stride
            }
        }
    }

    private fun putLe(out: ByteArray, at: Int, value: Int) {
        when (bytesPerSample) {
            2 -> { out[at] = value.toByte(); out[at + 1] = (value shr 8).toByte() }
            3 -> {
                // 20-bit values are stored left-justified in 24 bits by the predictor output path;
                // 24-bit values are right-aligned. We keep the predictor's natural alignment.
                out[at] = value.toByte(); out[at + 1] = (value shr 8).toByte(); out[at + 2] = (value shr 16).toByte()
            }
            else -> {
                out[at] = value.toByte(); out[at + 1] = (value shr 8).toByte()
                out[at + 2] = (value shr 16).toByte(); out[at + 3] = (value shr 24).toByte()
            }
        }
    }

    private fun readShift(bits: BitStream, savePos: Int, n: Int, channels: Int, bytesShifted: Int) {
        val shift = bytesShifted * 8
        val s = BitStream(bits.buf, 0, bits.endByte)
        s.seek(savePos)
        val total = n * channels
        for (i in 0 until total) shiftBuffer[i] = s.read(shift)
    }

    // ---- adaptive Golomb decode (ag_dec.c) --------------------------------

    private fun dynDecompress(mBase: Int, pbLocal: Int, kbLocal: Int, numSamples: Int, maxSize: Int, bits: BitStream) {
        val wbLocal = (1 shl kbLocal) - 1
        val out = predictor
        var mbAcc = mBase.toLong() and 0xFFFFFFFFL
        var zmode = 0
        var c = 0
        var idx = 0
        while (c < numSamples) {
            if (!bits.hasMore()) throw AlacException("ag: ran off end")
            var m = (mbAcc ushr QBSHIFT).toInt()
            var k = lg3a(m)
            k = if (k < kbLocal) k else kbLocal
            m = (1 shl k) - 1
            val n = dynGet32(bits, m, k, maxSize)
            // least significant bit is the sign bit
            val ndecode = n + zmode
            var multiplier = -(ndecode and 1)
            multiplier = multiplier or 1
            val del = ((ndecode + 1) ushr 1) * multiplier
            out[idx++] = del
            c++
            // mean update (uint32 arithmetic)
            mbAcc = (pbLocal.toLong() * ((n + zmode).toLong() and 0xFFFFFFFFL) + mbAcc -
                ((pbLocal.toLong() * mbAcc) ushr QBSHIFT)) and 0xFFFFFFFFL
            if (n > N_MAX_MEAN_CLAMP) mbAcc = N_MEAN_CLAMP_VAL
            zmode = 0
            if (((mbAcc shl MMULSHIFT) < QB) && (c < numSamples)) {
                zmode = 1
                val mbInt = mbAcc.toInt()
                k = lead(mbInt) - BITOFF + ((mbInt + MOFF) shr MDENSHIFT)
                val mz = ((1 shl k) - 1) and wbLocal
                val run = dynGet(bits, mz, k)
                if (c + run > numSamples) throw AlacException("ag: run overflow")
                var j = 0
                while (j < run) { out[idx++] = 0; c++; j++ }
                if (run >= 65535) zmode = 0
                mbAcc = 0
            }
        }
    }

    private fun dynGet(bits: BitStream, m: Int, k: Int): Int {
        var tempbits = bits.position()
        var streamlong = read32(bits.buf, tempbits ushr 3)
        streamlong = streamlong shl (tempbits and 7)
        var pre = lead(streamlong.inv())
        val result: Int
        if (pre >= MAX_PREFIX_16) {
            pre = MAX_PREFIX_16
            tempbits += pre
            streamlong = streamlong shl pre
            result = streamlong ushr (32 - MAX_DATATYPE_BITS_16)
            tempbits += MAX_DATATYPE_BITS_16
        } else {
            tempbits += pre
            tempbits += 1
            streamlong = streamlong shl (pre + 1)
            val v = if (k == 0) 0 else streamlong ushr (32 - k)
            tempbits += k
            var r = pre * m + v - 1
            if (v < 2) { r -= (v - 1); tempbits -= 1 }
            result = r
        }
        bits.seek(tempbits)
        return result
    }

    private fun dynGet32(bits: BitStream, m: Int, k: Int, maxbits: Int): Int {
        var tempbits = bits.position()
        var streamlong = read32(bits.buf, tempbits ushr 3)
        streamlong = streamlong shl (tempbits and 7)
        var result = lead(streamlong.inv())
        if (result >= MAX_PREFIX_32) {
            result = getStreamBits(bits.buf, tempbits + MAX_PREFIX_32, maxbits)
            tempbits += MAX_PREFIX_32 + maxbits
        } else {
            val prefix = result
            tempbits += prefix
            tempbits += 1
            if (k != 1) {
                streamlong = streamlong shl (prefix + 1)
                val v = if (k == 0) 0 else streamlong ushr (32 - k)
                tempbits += k
                tempbits -= 1
                result = prefix * m
                if (v >= 2) { result += (v - 1); tempbits += 1 }
            } else {
                result = prefix
            }
        }
        bits.seek(tempbits)
        return result
    }

    // ---- dynamic predictor (dp_dec.c) -------------------------------------

    private fun unpcBlock(pc1: IntArray, out: IntArray, num: Int, coefs: ShortArray?, numactive: Int, chanbits: Int, denshift: Int) {
        val chanshift = 32 - chanbits
        val denhalf = 1 shl (denshift - 1)
        out[0] = pc1[0]
        if (numactive == 0) {
            if (num > 1 && pc1 !== out) System.arraycopy(pc1, 1, out, 1, num - 1)
            return
        }
        if (numactive == 31) {
            var prev = out[0]
            for (j in 1 until num) {
                val del = pc1[j] + prev
                prev = (del shl chanshift) shr chanshift
                out[j] = prev
            }
            return
        }
        for (j in 1..numactive) {
            val del = pc1[j] + out[j - 1]
            out[j] = (del shl chanshift) shr chanshift
        }
        val lim = numactive + 1
        // general case (the numactive==4 / ==8 branches in Apple's code are pure
        // optimizations with identical results; the general loop below matches them).
        for (j in lim until num) {
            var sum1 = 0
            val poutBase = j - 1
            val top = out[j - lim]
            for (kk in 0 until numactive) sum1 += coefs!![kk] * (out[poutBase - kk] - top)
            val del = pc1[j]
            var del0 = del
            val sg = signOfInt(del)
            val delFull = del + top + ((sum1 + denhalf) shr denshift)
            out[j] = (delFull shl chanshift) shr chanshift
            if (sg > 0) {
                var kk = numactive - 1
                while (kk >= 0) {
                    val dd = top - out[poutBase - kk]
                    val sgn = signOfInt(dd)
                    coefs!![kk] = (coefs[kk] - sgn).toShort()
                    del0 -= (numactive - kk) * ((sgn * dd) shr denshift)
                    if (del0 <= 0) break
                    kk--
                }
            } else if (sg < 0) {
                var kk = numactive - 1
                while (kk >= 0) {
                    val dd = top - out[poutBase - kk]
                    val sgn = signOfInt(dd)
                    coefs!![kk] = (coefs[kk] + sgn).toShort()
                    del0 -= (numactive - kk) * (((-sgn) * dd) shr denshift)
                    if (del0 >= 0) break
                    kk--
                }
            }
        }
    }

    // ---- small helpers -----------------------------------------------------

    /** Count of leading zero bits of a 32-bit value (Apple's `lead`). */
    private fun lead(m: Int): Int = Integer.numberOfLeadingZeros(m)

    private fun lg3a(x: Int): Int = 31 - lead(x + 3)

    private fun signOfInt(i: Int): Int {
        val negishift = (-i) ushr 31
        return negishift or (i shr 31)
    }

    /** Big-endian 32-bit read from a byte buffer, as an Int holding the uint32 bit pattern. */
    private fun read32(b: ByteArray, byteOffset: Int): Int =
        ((b[byteOffset].toInt() and 0xff) shl 24) or
            ((b[byteOffset + 1].toInt() and 0xff) shl 16) or
            ((b[byteOffset + 2].toInt() and 0xff) shl 8) or
            (b[byteOffset + 3].toInt() and 0xff)

    private fun getStreamBits(inBuf: ByteArray, bitoffset: Int, numbits: Int): Int {
        val byteoffset = bitoffset / 8
        val load1 = read32(inBuf, byteoffset)
        var result: Int
        if ((numbits + (bitoffset and 0x7)) > 32) {
            result = load1 shl (bitoffset and 0x7)
            var load2 = inBuf[byteoffset + 4].toInt() and 0xff
            val load2shift = 8 - (numbits + (bitoffset and 0x7) - 32)
            load2 = load2 ushr load2shift
            result = result ushr (32 - numbits)
            result = result or load2
        } else {
            result = load1 ushr (32 - numbits - (bitoffset and 7))
        }
        if (numbits != 32) result = result and (((-1) shl numbits).inv())
        return result
    }

    private fun be16(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xff) shl 8) or (b[off + 1].toInt() and 0xff)

    private fun be32(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xff) shl 24) or ((b[off + 1].toInt() and 0xff) shl 16) or
            ((b[off + 2].toInt() and 0xff) shl 8) or (b[off + 3].toInt() and 0xff)

    // ---- element skip helpers (ALACDecoder.cpp) ---------------------------

    private fun skipFillElement(bits: BitStream) {
        var count = bits.readSmall(4)
        if (count == 15) count += bits.readSmall(8) - 1
        bits.advance(count * 8)
    }

    private fun skipDataStreamElement(bits: BitStream) {
        bits.readSmall(4) // element_instance_tag
        val align = bits.readOne()
        var count = bits.readSmall(8)
        if (count == 255) count += bits.readSmall(8)
        if (align != 0) bits.byteAlign()
        bits.advance(count * 8)
    }

    companion object {
        // aglib.h
        private const val QBSHIFT = 9
        private const val QB = 1 shl QBSHIFT // 512
        private const val MMULSHIFT = 2
        private const val MDENSHIFT = QBSHIFT - MMULSHIFT - 1 // 6
        private const val MOFF = 1 shl (MDENSHIFT - 2) // 16
        private const val BITOFF = 24
        private const val MAX_PREFIX_16 = 9
        private const val MAX_PREFIX_32 = 9
        private const val MAX_DATATYPE_BITS_16 = 16
        private const val N_MAX_MEAN_CLAMP = 0xffff
        private const val N_MEAN_CLAMP_VAL = 0xffffL

        // ALACBitUtilities.h element tags
        private const val ID_SCE = 0
        private const val ID_CPE = 1
        private const val ID_CCE = 2
        private const val ID_LFE = 3
        private const val ID_DSE = 4
        private const val ID_PCE = 5
        private const val ID_FIL = 6
        private const val ID_END = 7
    }

    /**
     * MSB-first bit reader over a padded copy of one packet. Positions are
     * absolute bit offsets from the start of the packet, matching the absolute
     * `bitPos` the adaptive-Golomb routines manipulate directly.
     */
    internal class BitStream(src: ByteArray, offset: Int, length: Int) {
        val endByte = length
        // Pad with 8 zero bytes so 32-bit reads near the end never go out of bounds.
        val buf: ByteArray = ByteArray(length + 8).also { System.arraycopy(src, offset, it, 0, length) }
        private var pos = 0 // absolute bit position
        private val endBits = length * 8

        fun position(): Int = pos
        fun seek(bitPos: Int) { pos = bitPos }
        fun advance(n: Int) { pos += n }
        fun hasMore(): Boolean = (pos ushr 3) < endByte

        /** Read [n] bits (1..16) MSB-first. */
        fun read(n: Int): Int {
            val bytePos = pos ushr 3
            val bitOff = pos and 7
            var v = ((buf[bytePos].toInt() and 0xff) shl 16) or
                ((buf[bytePos + 1].toInt() and 0xff) shl 8) or
                (buf[bytePos + 2].toInt() and 0xff)
            v = (v shl bitOff) and 0xFFFFFF
            v = v ushr (24 - n)
            pos += n
            return v
        }

        fun readSmall(n: Int): Int = read(n)
        fun readOne(): Int = read(1)

        fun byteAlign() { if ((pos and 7) != 0) pos = (pos + 7) and 7.inv() }
    }
}
