package com.local.hive.mobile.wear.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import java.io.File

/**
 * The cover-derived accent, computed with the EXACT algorithm Hive's phone app uses for its own accent —
 * a faithful port of `ArtColors.fromBitmap` / `readableAccent` in app/.../ui/Aura.kt. Keep the two in
 * step: Palette at maximumColorCount(16), take the light-vibrant swatch (else vibrant, else the top
 * swatch), and run it through the same HSL clamp. Shared by the watch's Now Playing app and the media
 * Tile, both reading the SAME persisted art file, so phone, watch app and Tile all land on one colour.
 *
 * The phone samples a 96×96 cover (Coil), so we scale to 96×96 before Palette to feed it the same input
 * size; the readableAccent clamp then makes any residual sampling/JPEG difference imperceptible.
 */
object HiveAccent {
    /** Hive's honey-amber accent (the Wear theme's `primary` and the phone's default theme accent). */
    const val AMBER: Int = 0xFFE6A52C.toInt()
    private const val BLACK: Int = 0xFF000000.toInt()
    private const val WHITE: Int = 0xFFFFFFFF.toInt()

    /** Accent for the current song's art file, or [AMBER] if there's no art or no usable swatch. */
    fun fromArtFile(file: File?): Int {
        if (file == null || !file.exists() || file.length() <= 0L) return AMBER
        val bmp = runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull() ?: return AMBER
        return fromBitmap(bmp)
    }

    fun fromBitmap(bmp: Bitmap): Int {
        val small = runCatching { Bitmap.createScaledBitmap(bmp, 96, 96, true) }.getOrNull() ?: bmp
        val palette = runCatching { Palette.from(small).maximumColorCount(16).generate() }.getOrNull() ?: return AMBER
        val swatches = listOfNotNull(
            palette.vibrantSwatch, palette.darkVibrantSwatch, palette.mutedSwatch,
            palette.darkMutedSwatch, palette.lightVibrantSwatch, palette.lightMutedSwatch, palette.dominantSwatch,
        )
        if (swatches.isEmpty()) return AMBER
        val primary = swatches.first().rgb
        val base = palette.lightVibrantSwatch?.rgb ?: palette.vibrantSwatch?.rgb ?: primary
        return readableAccent(base) or BLACK
    }

    /** The phone's exact accent normalisation (Aura.readableAccent): clamp saturation/lightness for legibility. */
    private fun readableAccent(rgb: Int): Int {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(rgb, hsl)
        if (hsl[1] < 0.08f) {
            hsl[1] = 0f
            hsl[2] = 0.85f
            return ColorUtils.HSLToColor(hsl)
        }
        hsl[1] = hsl[1].coerceIn(0.35f, 0.85f)
        hsl[2] = hsl[2].coerceIn(0.68f, 0.8f)
        return ColorUtils.HSLToColor(hsl)
    }

    /** A black glyph on a light accent, white on a dark one, so a play button stays legible on it. */
    fun onAccent(color: Int): Int {
        val r = (color shr 16 and 0xFF) / 255.0
        val g = (color shr 8 and 0xFF) / 255.0
        val b = (color and 0xFF) / 255.0
        return if (0.299 * r + 0.587 * g + 0.114 * b > 0.5) BLACK else WHITE
    }
}
