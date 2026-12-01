package com.local.hive.mobile.ui

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.core.graphics.ColorUtils
import androidx.palette.graphics.Palette
import coil3.BitmapImage
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.size.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Colours taken from album art: two glows for the aura, an accent for highlights, and a full cover-art theme. */
@Immutable
data class AuraColors(
    val primary: Color,
    val secondary: Color,
    val accent: Color,
    val theme: com.local.hive.mobile.ui.theme.HiveColors = com.local.hive.mobile.ui.theme.HiveColors.Default,
)

/**
 * Picks an album's colours with Palette. Glows favour deep, saturated
 * swatches so they read as light behind dark glass; the accent is lifted
 * until it stands out against Hive's background. Also derives a full
 * [com.local.hive.mobile.ui.theme.HiveColors] theme for the Cover art theme mode.
 */
object ArtColors {
    private val cache = object : LinkedHashMap<String, AuraColors>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, AuraColors>) = size > 200
    }

    suspend fun extract(context: Context, model: Any?): AuraColors? {
        if (model == null) return null
        val key = when (model) {
            is java.io.File -> model.absolutePath
            is ByteArray -> "bytes:${model.size}:${model.hashCode()}"
            else -> model.toString()
        }
        synchronized(cache) { cache[key]?.let { return it } }
        val colors = withContext(Dispatchers.IO) {
            val result = SingletonImageLoader.get(context).execute(
                // Reads a sharp cover already in memory, but never puts this 96-pixel copy there in its
                // place: the player would draw it stretched (blurry) until the full size decoded again.
                ImageRequest.Builder(context).data(model).size(Size(96, 96)).allowHardware(false)
                    .memoryCachePolicy(coil3.request.CachePolicy.READ_ONLY).build(),
            )
            val bitmap = (result.image as? BitmapImage)?.bitmap ?: return@withContext null
            fromBitmap(bitmap)
        }
        if (colors != null) synchronized(cache) { cache[key] = colors }
        return colors
    }

    /** Extracts AuraColors (and a complete cover-art theme) directly from a Bitmap. */
    fun fromBitmap(bitmap: android.graphics.Bitmap): AuraColors? {
        val palette = Palette.from(bitmap).maximumColorCount(16).generate()
        val swatches = listOfNotNull(
            palette.vibrantSwatch, palette.darkVibrantSwatch, palette.mutedSwatch,
            palette.darkMutedSwatch, palette.lightVibrantSwatch, palette.lightMutedSwatch, palette.dominantSwatch,
        )
        if (swatches.isEmpty()) return null
        val primary = swatches.first().rgb
        val secondary = (listOfNotNull(palette.darkVibrantSwatch, palette.mutedSwatch, palette.darkMutedSwatch, palette.lightMutedSwatch, palette.dominantSwatch)
            .firstOrNull { it.rgb != primary } ?: swatches.last()).rgb
        val coverSwatches = palette.swatches.map {
            com.local.hive.mobile.ui.theme.CoverSwatch(Color(it.rgb), it.population)
        }
        return AuraColors(
            primary = Color(glow(primary)),
            secondary = Color(glow(secondary)),
            accent = Color(readableAccent(palette.lightVibrantSwatch?.rgb ?: palette.vibrantSwatch?.rgb ?: primary)),
            theme = com.local.hive.mobile.ui.theme.CoverThemeMaker.fromSwatches(coverSwatches),
        )
    }

    /** 5 corner & average light colours for the backdrop. */
    fun cornerGlows(bitmap: android.graphics.Bitmap): List<Color> {
        val q = android.graphics.Bitmap.createScaledBitmap(bitmap, 2, 2, true)
        val all = android.graphics.Bitmap.createScaledBitmap(bitmap, 1, 1, true)
        return listOf(q.getPixel(0, 0), q.getPixel(1, 0), q.getPixel(0, 1), q.getPixel(1, 1), all.getPixel(0, 0)).map { Color(it) }
    }

    private fun glow(rgb: Int): Int {
        val hsl = FloatArray(3)
        ColorUtils.colorToHSL(rgb, hsl)
        if (hsl[1] < 0.08f) {
            hsl[1] = 0f
            hsl[2] = hsl[2].coerceIn(0.28f, 0.6f)
            return ColorUtils.HSLToColor(hsl)
        }
        hsl[1] = (hsl[1] * 1.1f).coerceIn(0.25f, 0.9f)
        hsl[2] = hsl[2].coerceIn(0.28f, 0.5f)
        return ColorUtils.HSLToColor(hsl)
    }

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
}

/** Hive's accent, replaced by the art's while something plays. */
fun accentFor(aura: AuraColors?, themeAccent: Color): Color = aura?.accent ?: themeAccent
