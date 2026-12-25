package com.local.hive.mobile.playback.alac

import android.os.Handler
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.CryptoConfig
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.decoder.DecoderException
import androidx.media3.decoder.SimpleDecoder
import androidx.media3.decoder.SimpleDecoderOutputBuffer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DecoderAudioRenderer

/** Thrown when the ALAC [SimpleDecoder] cannot decode a buffer. */
@OptIn(UnstableApi::class)
class AlacDecoderException(message: String, cause: Throwable? = null) : DecoderException(message, cause)

/**
 * media3 [SimpleDecoder] that decodes Apple Lossless packets to PCM using the
 * pure-Kotlin [AlacDecoder]. One instance per track; the output PCM encoding
 * follows the track's bit depth (16/24/32-bit little-endian).
 */
@OptIn(UnstableApi::class)
class AlacMediaDecoder(
    numInputBuffers: Int,
    numOutputBuffers: Int,
    initialInputBufferSize: Int,
    magicCookie: ByteArray,
) : SimpleDecoder<DecoderInputBuffer, SimpleDecoderOutputBuffer, AlacDecoderException>(
    arrayOfNulls(numInputBuffers),
    arrayOfNulls(numOutputBuffers),
) {
    private val alac = AlacDecoder(magicCookie)
    private val scratch = ByteArray(alac.maxOutputBytes())

    val channelCount: Int get() = alac.numChannels
    val sampleRate: Int get() = alac.sampleRate
    val pcmEncoding: @C.PcmEncoding Int get() = when (alac.bitDepth) {
        16 -> C.ENCODING_PCM_16BIT
        20, 24 -> C.ENCODING_PCM_24BIT
        else -> C.ENCODING_PCM_32BIT
    }

    init {
        setInitialInputBufferSize(initialInputBufferSize)
    }

    override fun getName(): String = "hiveAlacDecoder"

    override fun createInputBuffer(): DecoderInputBuffer =
        DecoderInputBuffer(DecoderInputBuffer.BUFFER_REPLACEMENT_MODE_NORMAL)

    override fun createOutputBuffer(): SimpleDecoderOutputBuffer =
        SimpleDecoderOutputBuffer { releaseOutputBuffer(it) }

    override fun createUnexpectedDecodeException(error: Throwable): AlacDecoderException =
        AlacDecoderException("Unexpected ALAC decode error", error)

    /** Test hook: runs one decode synchronously (the protected [decode] is otherwise unreachable off-thread). */
    @androidx.annotation.VisibleForTesting
    internal fun decodeForTest(input: DecoderInputBuffer, output: SimpleDecoderOutputBuffer): AlacDecoderException? =
        decode(input, output, false)

    override fun decode(
        inputBuffer: DecoderInputBuffer,
        outputBuffer: SimpleDecoderOutputBuffer,
        reset: Boolean,
    ): AlacDecoderException? {
        // Each ALAC packet is self-contained (no inter-packet state survives), so a
        // flush/seek needs no special handling here.
        val inputData = inputBuffer.data ?: return AlacDecoderException("null input buffer")
        val len = inputData.remaining()
        val packet = ByteArray(len)
        inputData.get(packet)
        return try {
            val samples = alac.decode(packet, 0, len, scratch)
            val outBytes = samples * alac.numChannels * alac.bytesPerSample
            val out = outputBuffer.init(inputBuffer.timeUs, outBytes)
            out.put(scratch, 0, outBytes)
            out.position(0)
            out.limit(outBytes)
            null
        } catch (e: AlacException) {
            AlacDecoderException("ALAC decode failed", e)
        }
    }
}

/**
 * Audio renderer that plays Apple Lossless via [AlacMediaDecoder]. Added ahead of
 * the platform [androidx.media3.exoplayer.audio.MediaCodecAudioRenderer] so ALAC
 * decodes in-app on devices whose MediaCodec has no ALAC decoder (most of them);
 * it claims only `audio/alac`, so every other format falls through to MediaCodec.
 */
@OptIn(UnstableApi::class)
class AlacRenderer(
    eventHandler: Handler?,
    eventListener: AudioRendererEventListener?,
    audioSink: AudioSink,
) : DecoderAudioRenderer<AlacMediaDecoder>(eventHandler, eventListener, audioSink) {

    override fun getName(): String = "HiveAlacRenderer"

    override fun supportsFormatInternal(format: Format): @C.FormatSupport Int {
        if (!MimeTypes.AUDIO_ALAC.equals(format.sampleMimeType, ignoreCase = true)) {
            return C.FORMAT_UNSUPPORTED_TYPE
        }
        // We decode to 16-bit PCM at minimum; if the sink can't take raw 16-bit PCM
        // at this channel count/rate there's no point claiming the format.
        val pcm = Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setPcmEncoding(C.ENCODING_PCM_16BIT)
            .setChannelCount(if (format.channelCount != Format.NO_VALUE) format.channelCount else 2)
            .setSampleRate(if (format.sampleRate != Format.NO_VALUE) format.sampleRate else 44100)
            .build()
        if (!sinkSupportsFormat(pcm)) return C.FORMAT_UNSUPPORTED_SUBTYPE
        if (format.cryptoType != C.CRYPTO_TYPE_NONE) return C.FORMAT_UNSUPPORTED_DRM
        return C.FORMAT_HANDLED
    }

    override fun createDecoder(format: Format, cryptoConfig: CryptoConfig?): AlacMediaDecoder {
        val cookie = format.initializationData.firstOrNull()
            ?: throw AlacDecoderException("ALAC format has no magic cookie")
        val initialInputSize = if (format.maxInputSize != Format.NO_VALUE) {
            format.maxInputSize
        } else {
            // Compressed packets are smaller than the decoded frame; this is a safe start,
            // and DecoderInputBuffer grows on demand anyway.
            64 * 1024
        }
        return AlacMediaDecoder(NUM_BUFFERS, NUM_BUFFERS, initialInputSize, cookie)
    }

    override fun getOutputFormat(decoder: AlacMediaDecoder): Format =
        Format.Builder()
            .setSampleMimeType(MimeTypes.AUDIO_RAW)
            .setChannelCount(decoder.channelCount)
            .setSampleRate(decoder.sampleRate)
            .setPcmEncoding(decoder.pcmEncoding)
            .build()

    private companion object {
        const val NUM_BUFFERS = 4
    }
}
