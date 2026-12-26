package com.local.hive.mobile.wear.data

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Fits a square cover to the round watch face as a fisheye: the middle swells (magnified about 1.3 times)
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
    const val SWELL = 0.25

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
    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    /**
     * Where each pixel corner of an [n]x[n] face samples the cover (fractions 0..1, two floats per corner,
     * (n+1)^2 corners). Corners outside the circle take the rim's point straight out from the centre, so a
     * pixel the rim crosses still interpolates sensibly.
     */
    fun corners(n: Int): FloatArray {
        val g1 = n + 1
        val out = FloatArray(g1 * g1 * 2)
        for (gy in 0..n) for (gx in 0..n) {
            var u = 2.0 * gx / n - 1.0; var v = 2.0 * gy / n - 1.0
            val r = sqrt(u * u + v * v)
            if (r > 1.0) { u /= r; v /= r }
            val (x, y) = sample(u, v)
            val i = 2 * (gy * g1 + gx)
            out[i] = ((x + 1.0) / 2.0).toFloat(); out[i + 1] = ((y + 1.0) / 2.0).toFloat()
        }
        return out
    }

    /** Samples per screen pixel, per side (3: nine points averaged). */
    private const val SS = 3
    /** The soft width (output px) the circle's edge fades to black over, for a smooth rim instead of a stair-step. */
    private const val AA_PX = 1.1f

    /**
     * How much the pixel whose centre sits [dist] (0..~1.41) from the disc centre is covered by the cover:
     * 1 well inside, ~0.5 right on the rim (r = 1), 0 well outside, easing smoothly across AA_PX output px of
     * an [n]-wide face. A straight-from-the-centre distance like this makes the circle's edge a clean
     * sub-pixel curve; the old rim counted in-disc samples (nine steps) and stair-stepped.
     */
    internal fun rimCoverage(dist: Float, n: Int): Float = ((1f - dist) * (n / 2f) / AA_PX + 0.5f).coerceIn(0f, 1f)
    /** A bigger cover is shrunk to this first (the phone sends the full cover at 640 px, the quick one at 360). */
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
        // Supersampled: each screen pixel averages SS x SS points across the patch of cover it covers. Towards
        // the rim the fisheye squeezes a lot of cover into few pixels, and one sample per pixel there made the
        // edges and fine detail break up and look jagged. Where each point samples comes from a table at the
        // pixel corners ((n+1)^2, ~1.8 MB), interpolated inside each pixel.
        val grid = cached ?: corners(n).also { cached = it }
        val last = (side - 1).toFloat()
        val out = IntArray(n * n)
        val g1 = n + 1
        val total = SS * SS
        for (y in 0 until n) for (x in 0 until n) {
            // The circle's edge is a smooth, sub-pixel rim (see rimCoverage): the pixel is faded by how far
            // its centre sits inside the unit disc. The old rim counted how many of the SS×SS samples fell
            // inside the disc — only nine coverage steps, so the edge stair-stepped (the "jagged circle /
            // pixels shifting up and down").
            val ucx = 2f * (x + 0.5f) / n - 1f; val vcy = 2f * (y + 0.5f) / n - 1f
            val coverage = rimCoverage(sqrt(ucx * ucx + vcy * vcy), n)
            if (coverage <= 0f) { out[y * n + x] = 0xFF shl 24; continue } // fully outside: black
            val i00 = 2 * (y * g1 + x); val i10 = i00 + 2; val i01 = i00 + 2 * g1; val i11 = i01 + 2
            var r = 0; var g = 0; var b = 0
            // Colour is always sampled (the corner table clamps out-of-disc corners to the rim), so a rim
            // pixel takes the edge colour and the coverage above fades it — no black leaking into the sample.
            for (sy in 0 until SS) for (sx in 0 until SS) {
                val ax = (sx + 0.5f) / SS; val ay = (sy + 0.5f) / SS
                val fx = lerp(lerp(grid[i00], grid[i10], ax), lerp(grid[i01], grid[i11], ax), ay)
                val fy = lerp(lerp(grid[i00 + 1], grid[i10 + 1], ax), lerp(grid[i01 + 1], grid[i11 + 1], ax), ay)
                val c = bilinear(px, side, fx * last, fy * last)
                r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF
            }
            val rr = (r.toFloat() / total * coverage + 0.5f).toInt()
            val gg = (g.toFloat() / total * coverage + 0.5f).toInt()
            val bb = (b.toFloat() / total * coverage + 0.5f).toInt()
            out[y * n + x] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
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
