package com.local.hive.mobile.data

import org.jaudiotagger.audio.AudioFileIO
import org.jaudiotagger.tag.FieldKey
import org.jaudiotagger.tag.Tag
import org.jaudiotagger.tag.TagField
import org.jaudiotagger.tag.aiff.AiffTag
import org.jaudiotagger.tag.asf.AsfTag
import org.jaudiotagger.tag.flac.FlacTag
import org.jaudiotagger.tag.id3.AbstractID3v2Frame
import org.jaudiotagger.tag.id3.AbstractID3v2Tag
import org.jaudiotagger.tag.id3.ID3v22Tag
import org.jaudiotagger.tag.id3.ID3v23Tag
import org.jaudiotagger.tag.id3.framebody.FrameBodyPOPM
import org.jaudiotagger.tag.id3.framebody.FrameBodyTXXX
import org.jaudiotagger.tag.mp4.Mp4FieldKey
import org.jaudiotagger.tag.mp4.Mp4Tag
import org.jaudiotagger.tag.mp4.field.Mp4TagReverseDnsField
import org.jaudiotagger.tag.vorbiscomment.VorbisCommentTag
import org.jaudiotagger.tag.vorbiscomment.VorbisCommentTagField
import org.jaudiotagger.tag.wav.WavTag
import java.io.File

/**
 * Love kept in the song file itself, as Hive on the PC (and MusicBee) keeps it:
 * a "LOVE RATING" tag of "L" (an ID3 TXXX frame, a Vorbis comment, or an MP4
 * freeform atom). A Love in the file outlives the app: a fresh install reads it
 * back. The same names are read as the PC's tag_helper.py reads them.
 *
 * Also strips embedded star ratings (POPM / popularimeter frames, FMPS_Rating,
 * RATING, RATE) that came along in downloaded files or unliked library tracks.
 */
object LoveTag {
    const val NAME = "LOVE RATING"
    private const val LOVED = "L"
    private const val MP4_ISSUER = "com.apple.iTunes"
    private val ALIASES = setOf("LOVE RATING", "LOVE", "LOVERATING", "MUSICBEE/LOVE RATING", "MUSICBEE/LOVERATING", "MUSICBEE LOVE RATING")
    private val RATING_ALIASES = setOf("FMPS_RATING", "FMPS/RATING", "RATING", "RATE", "RATING WMP", "RATING MM", "RATING WINAMP")

    private fun isAlias(name: String?) = name?.trim()?.uppercase() in ALIASES
    private fun isRatingAlias(name: String?) = name?.trim()?.uppercase() in RATING_ALIASES
    private fun isLoved(value: String?) = value?.trim()?.uppercase() == LOVED

    /** Whether [file]'s tags say it is Loved; null when the file can't be read. */
    fun readFile(file: File): Boolean? = runCatching { read(AudioFileIO.read(file).tag) }.getOrNull()

    /**
     * Takes any Love or star rating (POPM, FMPS_Rating, RATING) out of [file] — for a song fresh from
     * someone else's library, whose Loves and star ratings aren't the user's. True when any Love or
     * rating was found and removed; false when there was none (or it couldn't be read).
     */
    fun clearFile(file: File): Boolean = runCatching {
        if (file.extension.equals("mp3", ignoreCase = true)) TagWriter.repairId3FrameIds(file)
        val audio = AudioFileIO.read(file)
        val tag = audio.tag ?: return false
        val hadLove = read(tag)
        if (hadLove) set(tag, false)
        val clearedRating = clearRating(tag)
        if (!hadLove && !clearedRating) return false
        AudioFileIO.write(audio)
        true
    }.getOrDefault(false)

    /**
     * Takes any star rating (POPM, FMPS_Rating, RATING) out of [file] while leaving its Love tag intact.
     * True when a rating tag was found and removed.
     */
    fun clearRatingFile(file: File): Boolean = runCatching {
        if (file.extension.equals("mp3", ignoreCase = true)) TagWriter.repairId3FrameIds(file)
        val audio = AudioFileIO.read(file)
        val tag = audio.tag ?: return false
        if (!clearRating(tag)) return false
        AudioFileIO.write(audio)
        true
    }.getOrDefault(false)

    fun read(tag: Tag?): Boolean = when (tag) {
        null -> false
        is WavTag -> tag.getID3Tag()?.let(::read) ?: false
        is AiffTag -> tag.getID3Tag()?.let(::read) ?: false
        is AbstractID3v2Tag -> txxx(tag).any { (desc, text) -> isAlias(desc) && isLoved(text) }
        is FlacTag -> vorbis(tag.vorbisCommentTag)
        is VorbisCommentTag -> vorbis(tag)
        is Mp4Tag -> tag.fields.asSequence().filterIsInstance<Mp4TagReverseDnsField>().any { isAlias(it.descriptor) && isLoved(it.content) }
        else -> false
    }

    /** Whether [tag] carries a non-zero star rating (POPM, FMPS_Rating, RATING, RATE, etc.). */
    fun hasRating(tag: Tag?): Boolean = when (tag) {
        null -> false
        is WavTag -> tag.getID3Tag()?.let(::hasRating) ?: false
        is AiffTag -> tag.getID3Tag()?.let(::hasRating) ?: false
        is AbstractID3v2Tag -> {
            val popmRated = listOf("POPM", "POP").any { id ->
                val fields = runCatching { tag.getFields(id).orEmpty() }.getOrDefault(emptyList())
                fields.any { f ->
                    val body = (f as? AbstractID3v2Frame)?.body as? FrameBodyPOPM
                    body == null || body.rating > 0L
                }
            }
            val txxxRated = txxx(tag).any { (desc, text) -> isRatingAlias(desc) && isNonZeroRatingText(text) }
            popmRated || txxxRated
        }
        is FlacTag -> hasVorbisRating(tag.vorbisCommentTag)
        is VorbisCommentTag -> hasVorbisRating(tag)
        is Mp4Tag -> {
            val freeform = tag.fields.asSequence().filterIsInstance<Mp4TagReverseDnsField>().any { isRatingAlias(it.descriptor) && isNonZeroRatingText(it.content) }
            val atom = runCatching { tag.hasField(Mp4FieldKey.RATING) && isNonZeroRatingText(tag.getFirst(Mp4FieldKey.RATING)) }.getOrDefault(false) ||
                runCatching { tag.hasField(Mp4FieldKey.SCORE) && isNonZeroRatingText(tag.getFirst(Mp4FieldKey.SCORE)) }.getOrDefault(false)
            freeform || atom
        }
        is AsfTag -> runCatching { tag.hasField(FieldKey.RATING) && isNonZeroRatingText(tag.getFirst(FieldKey.RATING)) }.getOrDefault(false)
        else -> false
    }

    /**
     * Removes any embedded star rating (POPM / popularimeter frames, FMPS_Rating, RATING, RATE) from [tag].
     * Returns true if any rating field was removed.
     */
    fun clearRating(tag: Tag?): Boolean {
        if (tag == null || !hasRating(tag)) return false
        when (tag) {
            is WavTag -> return clearRating(tag.getID3Tag())
            is AiffTag -> return clearRating(tag.getID3Tag())
            is AbstractID3v2Tag -> {
                var changed = false
                for (popId in listOf("POPM", "POP")) {
                    val popFrames = runCatching { tag.getFields(popId).orEmpty().toList() }.getOrDefault(emptyList())
                    if (popFrames.isNotEmpty()) {
                        tag.deleteField(popId)
                        changed = true
                    }
                }
                val id = if (tag is ID3v22Tag) "TXX" else "TXXX"
                val frames = runCatching { tag.getFields(id).orEmpty().toList() }.getOrDefault(emptyList())
                val keep = frames.filter { f -> !isRatingAlias(((f as? AbstractID3v2Frame)?.body as? FrameBodyTXXX)?.description) }
                if (keep.size != frames.size) {
                    tag.deleteField(id)
                    keep.forEach { tag.addField(it) }
                    changed = true
                }
                return changed
            }
            is FlacTag -> return clearVorbisRating(tag.vorbisCommentTag)
            is VorbisCommentTag -> return clearVorbisRating(tag)
            is Mp4Tag -> {
                var changed = false
                val ids = tag.fields.asSequence().filterIsInstance<Mp4TagReverseDnsField>().filter { isRatingAlias(it.descriptor) }.map { it.id }.toSet()
                if (ids.isNotEmpty()) {
                    ids.forEach { tag.deleteField(it) }
                    changed = true
                }
                if (runCatching { tag.hasField(Mp4FieldKey.RATING) }.getOrDefault(false)) {
                    runCatching { tag.deleteField(Mp4FieldKey.RATING) }
                    changed = true
                }
                if (runCatching { tag.hasField(Mp4FieldKey.SCORE) }.getOrDefault(false)) {
                    runCatching { tag.deleteField(Mp4FieldKey.SCORE) }
                    changed = true
                }
                return changed
            }
            is AsfTag -> {
                runCatching { tag.deleteField(FieldKey.RATING) }
                return true
            }
            else -> return false
        }
    }

    /** Makes [tag] say Loved or not: Hive's own tag is set (or taken off) and any other spelling of it goes. */
    fun set(tag: Tag, loved: Boolean) {
        when (tag) {
            is WavTag -> set(tag.getID3Tag() ?: ID3v23Tag().also { tag.setID3Tag(it) }, loved)
            is AiffTag -> set(tag.getID3Tag() ?: ID3v23Tag().also { tag.setID3Tag(it) }, loved)
            is AbstractID3v2Tag -> {
                val id = if (tag is ID3v22Tag) "TXX" else "TXXX"
                val frames = runCatching { tag.getFields(id).orEmpty().toList() }.getOrDefault(emptyList())
                val keep = frames.filter { f -> !isAlias(((f as? AbstractID3v2Frame)?.body as? FrameBodyTXXX)?.description) }
                if (keep.size != frames.size) {
                    tag.deleteField(id)
                    keep.forEach { tag.addField(it) }
                }
                if (loved) tag.addField(tag.createFrame(id).apply { body = FrameBodyTXXX(0.toByte(), NAME, LOVED) })
            }
            is FlacTag -> setVorbis(tag.vorbisCommentTag, loved)
            is VorbisCommentTag -> setVorbis(tag, loved)
            is Mp4Tag -> {
                tag.fields.asSequence().filterIsInstance<Mp4TagReverseDnsField>().filter { isAlias(it.descriptor) }.map { it.id }.toSet().forEach { tag.deleteField(it) }
                if (loved) tag.addField(Mp4TagReverseDnsField("----:$MP4_ISSUER:$NAME", MP4_ISSUER, NAME, LOVED))
            }
            else -> throw java.io.IOException("Hive can't keep Love in this kind of file")
        }
    }

    private fun isNonZeroRatingText(value: String?): Boolean {
        val s = value?.trim().orEmpty()
        if (s.isEmpty()) return false
        val num = s.toDoubleOrNull()
        return num == null || num > 0.0
    }

    private fun txxx(tag: AbstractID3v2Tag): List<Pair<String?, String?>> =
        listOf("TXXX", "TXX").flatMap { id -> runCatching { tag.getFields(id).orEmpty() }.getOrDefault(emptyList()) }.mapNotNull { f ->
            ((f as? AbstractID3v2Frame)?.body as? FrameBodyTXXX)?.let { it.description to it.firstTextValue }
        }

    private fun vorbis(tag: VorbisCommentTag?): Boolean =
        tag != null && tag.fields.asSequence().any { f: TagField -> isAlias(f.id) && isLoved((f as? VorbisCommentTagField)?.content) }

    private fun hasVorbisRating(tag: VorbisCommentTag?): Boolean =
        tag != null && tag.fields.asSequence().any { f: TagField -> isRatingAlias(f.id) && isNonZeroRatingText((f as? VorbisCommentTagField)?.content) }

    private fun clearVorbisRating(tag: VorbisCommentTag?): Boolean {
        tag ?: return false
        val ids = tag.fields.asSequence().map { it.id }.filter(::isRatingAlias).toSet()
        if (ids.isEmpty()) return false
        ids.forEach { tag.deleteField(it) }
        return true
    }

    private fun setVorbis(tag: VorbisCommentTag?, loved: Boolean) {
        tag ?: throw java.io.IOException("This file has no Vorbis comment")
        tag.fields.asSequence().map { it.id }.filter(::isAlias).toSet().forEach { tag.deleteField(it) }
        if (loved) tag.addField(VorbisCommentTagField(NAME, LOVED))
    }
}

