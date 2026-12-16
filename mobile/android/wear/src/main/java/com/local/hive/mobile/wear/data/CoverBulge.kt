package com.local.hive.mobile.wear.data

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Fits a square cover to the round watch face: instead of cropping the corners off, the whole square is
 * mapped onto the circle, so the middle keeps its shape and the edges bulge out to bend with the rim (the
 * corners end up on the rim's diagonals). Done once per cover, on its pixels, so it also shows in ambient.
 * The mapping is the "elliptical grid" disc-to-square mapping (C. Fong, 2015): smooth, no seams, and almost
 * no change at the centre.
 */
object CoverBulge {
    /** Where the point (u, v) of the unit disc samples the square [-1, 1]². */
    fun squareFromDisc(u: Double, v: Double): Pair<Double, Double> {
        val u2 = u * u
        val v2 = v * v
        val k = 2.0 * sqrt(2.0)
        val x = 0.5 * sqrt(max(0.0, 2 + u2 - v2 + k * u)) - 0.5 * sqrt(max(0.0, 2 + u2 - v2 - k * u))
        val y = 0.5 * sqrt(max(0.0, 2 - u2 + v2 + k * v)) - 0.5 * sqrt(max(0.0, 2 - u2 + v2 - k * v))
        return x.coerceIn(-1.0, 1.0) to y.coerceIn(-1.0, 1.0)
    }

    /** For each output pixel of an [n]×[n] image, the source pixel it takes (-1: outside the circle). */
    fun table(n: Int): IntArray = IntArray(n * n) { i ->
        val u = 2.0 * (i % n + 0.5) / n - 1.0
        val v = 2.0 * (i / n + 0.5) / n - 1.0
        if (u * u + v * v > 1.0) -1
        else {
            val (x, y) = squareFromDisc(u, v)
            val sx = ((x + 1.0) / 2.0 * n).toInt().coerceIn(0, n - 1)
            val sy = ((y + 1.0) / 2.0 * n).toInt().coerceIn(0, n - 1)
            sy * n + sx
        }
    }

    private const val MAX_SIDE = 480 // the watch panel; the phone sends covers at most this size
    @Volatile private var cached: Pair<Int, IntArray>? = null

    /** The cover, centre-cropped to a square and bulged to the round face. Outside the circle is black. */
    fun warp(src: Bitmap): Bitmap = runCatching {
        val crop = min(src.width, src.height)
        val side = min(crop, MAX_SIDE)
        if (side < 8) return src
        val square = Bitmap.createBitmap(src, (src.width - crop) / 2, (src.height - crop) / 2, crop, crop)
            .let { if (crop == side) it else Bitmap.createScaledBitmap(it, side, side, true) }
        val map = cached?.takeIf { it.first == side }?.second ?: table(side).also { cached = side to it }
        val pixels = IntArray(side * side).also { square.getPixels(it, 0, side, 0, 0, side, side) }
        val black = 0xFF000000.toInt()
        val out = IntArray(side * side) { i -> map[i].let { j -> if (j < 0) black else pixels[j] } }
        Bitmap.createBitmap(out, side, side, Bitmap.Config.ARGB_8888)
    }.getOrDefault(src)
}
