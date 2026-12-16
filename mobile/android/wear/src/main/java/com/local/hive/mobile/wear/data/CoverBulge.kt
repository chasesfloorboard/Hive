package com.local.hive.mobile.wear.data

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Fits a square cover to the round watch face as a fisheye: the middle swells (magnified about 1.5 times)
 * and the whole square, corners included, bends to fill the circle -- nothing cropped off. Done once per cover, on its pixels, so it also shows in ambient.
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

    /**
     * How much the middle swells (the fisheye): a point at distance r from the centre samples the cover at
     * r·(1 − S + S·r), so the centre is magnified 1/(1 − S) times, easing to none at the rim -- the rim still
     * maps to the square's edges, so the whole cover still fits the circle.
     */
    const val SWELL = 0.35

    /** Where the point (u, v) of the round face samples the square cover: the fisheye swell, then disc-to-square. */
    fun sample(u: Double, v: Double): Pair<Double, Double> {
        val r = sqrt(u * u + v * v)
        if (r == 0.0) return 0.0 to 0.0
        val k = 1 - SWELL + SWELL * r
        return squareFromDisc(u * k, v * k)
    }

    /**
     * For each output pixel of an [n]x[n] image, where it samples the cover, as fractions of its width and
     * height (0..1, two floats per pixel); NaN outside the circle.
     */
    fun coords(n: Int): FloatArray {
        val out = FloatArray(n * n * 2)
        for (i in 0 until n * n) {
            val u = 2.0 * (i % n + 0.5) / n - 1.0
            val v = 2.0 * (i / n + 0.5) / n - 1.0
            if (u * u + v * v > 1.0) { out[2 * i] = Float.NaN; out[2 * i + 1] = Float.NaN; continue }
            val (x, y) = sample(u, v)
            out[2 * i] = ((x + 1.0) / 2.0).toFloat()
            out[2 * i + 1] = ((y + 1.0) / 2.0).toFloat()
        }
        return out
    }

    /** The output size: the watch panel's, so the swell is drawn at full resolution, not stretched after. */
    private const val OUT_SIDE = 480
    /** A bigger cover is shrunk to this first (the phone sends 360 px). */
    private const val MAX_SOURCE = 720
    @Volatile private var cached: FloatArray? = null

    /**
     * The cover, centre-cropped to a square and bulged to the round face, each pixel blended from the four
     * nearest of the cover (bilinear: smooth edges, no jaggies). Outside the circle is black.
     */
    fun warp(src: Bitmap): Bitmap = runCatching {
        val crop = min(src.width, src.height)
        if (crop < 8) return src
        val side = min(crop, MAX_SOURCE)
        val square = Bitmap.createBitmap(src, (src.width - crop) / 2, (src.height - crop) / 2, crop, crop)
            .let { if (crop == side) it else Bitmap.createScaledBitmap(it, side, side, true) }
        val px = IntArray(side * side).also { square.getPixels(it, 0, side, 0, 0, side, side) }
        val n = OUT_SIDE
        val map = cached ?: coords(n).also { cached = it }
        val black = 0xFF000000.toInt()
        val last = (side - 1).toFloat()
        val out = IntArray(n * n) { i ->
            val fx = map[2 * i]
            if (fx.isNaN()) black else bilinear(px, side, fx * last, map[2 * i + 1] * last)
        }
        Bitmap.createBitmap(out, n, n, Bitmap.Config.ARGB_8888)
    }.getOrDefault(src)

    /** The colour at (x, y) between pixels, blended from the four around it. */
    internal fun bilinear(px: IntArray, side: Int, x: Float, y: Float): Int {
        val x0 = x.toInt().coerceIn(0, side - 1); val y0 = y.toInt().coerceIn(0, side - 1)
        val x1 = min(x0 + 1, side - 1); val y1 = min(y0 + 1, side - 1)
        val ax = x - x0; val ay = y - y0
        val a = px[y0 * side + x0]; val b = px[y0 * side + x1]; val c = px[y1 * side + x0]; val d = px[y1 * side + x1]
        fun ch(shift: Int): Int {
            fun g(p: Int) = (p ushr shift) and 0xFF
            val top = g(a) + (g(b) - g(a)) * ax
            val bottom = g(c) + (g(d) - g(c)) * ax
            return (top + (bottom - top) * ay + 0.5f).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}
