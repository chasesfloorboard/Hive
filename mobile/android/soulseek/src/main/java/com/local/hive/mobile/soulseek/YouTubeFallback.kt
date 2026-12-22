package com.local.hive.mobile.soulseek

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import com.local.hive.mobile.stream.WantedSong
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.TagOptionSingleton
import org.jaudiotagger.tag.images.AndroidArtwork
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer

/**
 * A song nobody on Soulseek has: from YouTube instead, as Hive on the PC does
 * it. YouTube's AAC comes as fragmented MP4, which tags can't safely be written
 * into, so its audio is repacked (not re-encoded) into a plain M4A, then
 * tagged with what the streaming service said: title, artist, album, year and
 * the cover.
 */
object YouTubeFallback {
    init { TagOptionSingleton.getInstance().isAndroid = true }

    /** Saves [track] into [dir] as a tagged .m4a and returns it. Blocking. */
    fun fetch(context: Context, artist: String, album: String, track: SoulseekRequest.Track, dir: File, progress: (Long, Long) -> Unit = { _, _ -> }): File {
        val app = context.applicationContext as SoulseekHost
        val who = track.artist.ifBlank { artist }
        val from = track.album.ifBlank { album }
        val key = "dl:${AlbumPicker.norm(who)}|${AlbumPicker.norm(track.title)}"
        val stem = key.hashCode().toUInt().toString(16)
        dir.mkdirs()
        val raw = File(dir, "yt-$stem.dash")
        val out = File(dir, "yt-$stem.m4a")
        try {
            app.youTubeMusic.saveAudio(WantedSong(key, track.title, who, from, track.durationMs), raw, progress)
            remux(raw, out)
            val cover = track.artworkUrl.takeIf { it.startsWith("https://") }?.let { runCatching { image(it) }.getOrNull() }
            tag(out, track.title, who, from, track.year, cover, track.trackNumber)
        } catch (e: Exception) {
            out.delete()
            throw e
        } finally {
            raw.delete()
        }
        return out
    }

    /** The audio of [input] (any container Android reads) into a plain, unfragmented MP4 at [output]: the same samples, not re-encoded. */
    fun remux(input: File, output: File) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(input.path)
            val index = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true }
                ?: throw IOException("No audio in the download")
            extractor.selectTrack(index)
            val format = extractor.getTrackFormat(index)
            val m = MediaMuxer(output.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).also { muxer = it }
            val track = m.addTrack(format)
            m.start()
            val buffer = ByteBuffer.allocate(maxOf(format.takeIf { it.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE) }?.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) ?: 0, 256 * 1024))
            val info = MediaCodec.BufferInfo()
            var samples = 0
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                val flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                info.set(0, size, extractor.sampleTime, flags)
                m.writeSampleData(track, buffer, info)
                samples++
                extractor.advance()
            }
            if (samples == 0) throw IOException("The download had no audio in it")
            m.stop()
        } finally {
            runCatching { muxer?.release() }
            extractor.release()
        }
    }

    private fun tag(file: File, title: String, artist: String, album: String, year: String, cover: ByteArray?, trackNumber: Int = 0) {
        val audio = AudioFileIO.read(file)
        val tag = audio.tagOrCreateAndSetDefault
        fun set(key: FieldKey, value: String) { if (value.isNotBlank()) tag.setField(key, value.trim()) }
        set(FieldKey.TITLE, title); set(FieldKey.ARTIST, artist); set(FieldKey.ALBUM, album); set(FieldKey.YEAR, year)
        if (trackNumber > 0) tag.setField(FieldKey.TRACK, trackNumber.toString())
        if (cover != null) tag.setField(AndroidArtwork().apply {
            binaryData = cover
            mimeType = if (cover.size > 3 && cover[0] == 0x89.toByte()) "image/png" else "image/jpeg"
            pictureType = 3
        })
        audio.commit()
        val back = AudioFileIO.read(file)
        if (back.tag?.getFirst(FieldKey.TITLE).orEmpty() != title.trim()) throw IOException("The tags didn't stick in the download")
    }

    /**
     * Ensures a downloaded Soulseek file has clean basic tags (filling in any missing title, artist,
     * album, year, or track number from the request) and embeds [cover] as the front cover if the
     * file came without embedded artwork.
     */
    fun cleanAndTagDownload(
        file: File,
        title: String,
        artist: String,
        album: String,
        year: String,
        trackNumber: Int,
        cover: ByteArray?,
        albumArtist: String = "",
        authoritative: Boolean = false,
        onError: (Throwable) -> Unit = {},
    ): Boolean = runCatching {
        // Old iTunes "XXX " frame IDs make jaudiotagger drop every frame after them on commit, so the
        // chosen album's tags silently fail to write and the uploader's stay. The tag editor repairs these
        // before writing (TagWriter.repairId3FrameIds); the download tagger must do the same or its whole
        // authoritative pass is a no-op on such files.
        if (file.extension.equals("mp3", ignoreCase = true)) com.local.hive.mobile.data.TagWriter.repairId3FrameIds(file)
        val audio = AudioFileIO.read(file)
        val tag = audio.tagOrCreateAndSetDefault
        var changed = false
        // A download is fresh from someone else's library: their Love and star rating aren't the user's, so
        // they go in this same write (one commit, not a second fragile pass over the file).
        if (com.local.hive.mobile.data.LoveTag.read(tag)) { com.local.hive.mobile.data.LoveTag.set(tag, false); changed = true }
        if (com.local.hive.mobile.data.LoveTag.clearRating(tag)) changed = true
        // What this download should be tagged with: the user's chosen release wins over a stranger's tags
        // when authoritative (see DownloadTagging); the song's own title/artist stay as the file has them.
        val keys = listOf(FieldKey.TITLE, FieldKey.ARTIST, FieldKey.ALBUM, FieldKey.ALBUM_ARTIST, FieldKey.YEAR, FieldKey.TRACK)
        val current = keys.associateWith { runCatching { tag.getFirst(it).orEmpty() }.getOrDefault("") }
        val plan = DownloadTagging.plan(current, DownloadTagging.Pick(title, artist, album, albumArtist, year, trackNumber), authoritative)
        for ((key, value) in plan) runCatching { tag.setField(key, value); changed = true }
        if (cover != null && cover.isNotEmpty()) {
            val hasCover = file.inputStream().use { com.local.hive.mobile.data.EmbeddedPictures.readTyped(it) }.isNotEmpty() || tag.artworkList.isNotEmpty()
            if (DownloadTagging.shouldWriteCover(hasCover, haveNewCover = true, authoritative = authoritative)) {
                // A cover that won't embed (an odd container, an outsized image) must not sink the tag write
                // with it: the album/artist/track tags still matter. Apply it on its own and keep the tags if
                // it throws, so the authoritative release still lands even when its art can't.
                runCatching {
                    if (hasCover) runCatching { tag.deleteArtworkField() }
                    val mime = if (cover.size > 3 && cover[0] == 0x89.toByte() && cover[1] == 0x50.toByte()) "image/png" else "image/jpeg"
                    when (tag) {
                        is org.jaudiotagger.tag.flac.FlacTag -> {
                            val size = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { android.graphics.BitmapFactory.decodeByteArray(cover, 0, cover.size, it) }
                            tag.addField(org.jaudiotagger.audio.flac.metadatablock.MetadataBlockDataPicture(cover, 3, mime, "", size.outWidth.coerceAtLeast(0), size.outHeight.coerceAtLeast(0), 24, 0))
                        }
                        is org.jaudiotagger.tag.vorbiscomment.VorbisCommentTag -> {
                            val size = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { android.graphics.BitmapFactory.decodeByteArray(cover, 0, cover.size, it) }
                            val pic = org.jaudiotagger.audio.flac.metadatablock.MetadataBlockDataPicture(cover, 3, mime, "", size.outWidth.coerceAtLeast(0), size.outHeight.coerceAtLeast(0), 24, 0)
                            tag.addField(tag.createField(org.jaudiotagger.tag.vorbiscomment.VorbisCommentFieldKey.METADATA_BLOCK_PICTURE, String(org.jaudiotagger.tag.vorbiscomment.util.Base64Coder.encode(pic.rawContent))))
                        }
                        else -> tag.setField(AndroidArtwork().apply {
                            binaryData = cover
                            mimeType = mime
                            pictureType = 3
                        })
                    }
                    changed = true
                }.onFailure(onError)
            }
        }
        if (changed) audio.commit()
        changed
    }.onFailure(onError).getOrDefault(false)

    internal fun image(url: String): ByteArray = com.local.hive.mobile.data.backgroundHttp().newCall(Request.Builder().url(url).build()).execute().use { res ->
        if (!res.isSuccessful) throw IOException("Cover: ${res.code}")
        res.body.bytes().also { if (it.size > 20 * 1024 * 1024) throw IOException("Cover too large") }
    }
}
