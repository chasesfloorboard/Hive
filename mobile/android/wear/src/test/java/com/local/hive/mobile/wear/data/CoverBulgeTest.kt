package com.local.hive.mobile.wear.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class CoverBulgeTest {
    private fun near(a: Double, b: Double) = assertEquals(b, a, 1e-6)

    @Test
    fun theCentreStaysTheRimTakesTheSquaresEdgesAndCorners() {
        squareCheck(0.0, 0.0, 0.0, 0.0)
        squareCheck(1.0, 0.0, 1.0, 0.0)   // right edge of the circle: middle of the square's right edge
        squareCheck(0.0, -1.0, 0.0, -1.0)
        val d = 1 / sqrt(2.0)
        squareCheck(d, d, 1.0, 1.0)       // the rim's diagonal: the square's corner
        squareCheck(-d, d, -1.0, 1.0)
    }

    @Test
    fun theMiddleKeepsItsShapeAndTheEdgesBulge() {
        // Near the centre almost 1:1; further out the square is pulled in faster (the bulge).
        val (x1, _) = CoverBulge.squareFromDisc(0.05, 0.0)
        assertEquals(0.05, x1, 1e-3)
        val (x2, _) = CoverBulge.squareFromDisc(0.7, 0.7)
        assertTrue(x2 > 0.7)
    }

    @Test
    fun everyPixelInsideTheCircleSamplesTheCoverAndOutsideIsBlank() {
        val n = 40
        val c = CoverBulge.coords(n)
        assertTrue(c[0].isNaN())                                  // top-left corner: outside the circle
        val mid = 2 * ((n / 2) * n + n / 2)
        assertEquals(0.5, c[mid].toDouble(), 0.03)                // the centre samples the cover's centre
        assertTrue((0 until n * n).filter { !c[2 * it].isNaN() }.all { c[2 * it] in 0f..1f && c[2 * it + 1] in 0f..1f })
    }

    @Test
    fun pixelsBetweenTwoColoursBlendSmoothly() {
        // A 2x1 strip, black then white: halfway between them is mid-grey, not one or the other.
        val px = intArrayOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0xFF000000.toInt(), 0xFFFFFFFF.toInt())
        val mid = CoverBulge.bilinear(px, 2, 0.5f, 0f)
        assertEquals(128, (mid shr 16) and 0xFF)
    }

    @Test
    fun theCircleRimFadesSmoothlyAcrossItsEdgeInsteadOfStepping() {
        val n = 480
        // Well inside the disc: fully covered; well outside: nothing (black).
        assertEquals(1f, CoverBulge.rimCoverage(0.5f, n), 0f)
        assertEquals(0f, CoverBulge.rimCoverage(1.1f, n), 0f)
        // Right on the rim (r = 1): about half covered — the smooth midpoint, not a hard 0 or 1.
        assertEquals(0.5f, CoverBulge.rimCoverage(1.0f, n), 0.01f)
        // Half a pixel inside vs outside differ smoothly and monotonically (a sub-pixel fade, not a step).
        val justIn = CoverBulge.rimCoverage(1f - 1f / n, n)
        val justOut = CoverBulge.rimCoverage(1f + 1f / n, n)
        assertTrue(justIn in 0.5f..1f && justOut in 0f..0.5f && justIn > justOut)
    }

    private fun squareCheck(u: Double, v: Double, x: Double, y: Double) {
        val (sx, sy) = CoverBulge.squareFromDisc(u, v)
        near(sx, x); near(sy, y)
    }

    @Test
    fun theMiddleSwellsLikeAFisheyeAndTheRimStillFits() {
        // Near the centre the cover is magnified: a point samples closer to the middle than it sits.
        val (x, _) = CoverBulge.sample(0.1, 0.0)
        assertTrue(x < 0.08)
        // The rim still takes the square's edge and corners, so nothing is cropped.
        val (ex, _) = CoverBulge.sample(1.0, 0.0)
        assertEquals(1.0, ex, 1e-6)
        val d = 1 / sqrt(2.0)
        val (cx, cy) = CoverBulge.sample(d, d)
        assertEquals(1.0, cx, 1e-6); assertEquals(1.0, cy, 1e-6)
    }

    @Test
    fun theCornerTableSamplesTheCentreAndStaysOnTheCoverPastTheRim() {
        val n = 40
        val g = CoverBulge.corners(n)
        val mid = 2 * ((n / 2) * (n + 1) + n / 2)
        assertEquals(0.5, g[mid].toDouble(), 1e-6)
        // Every corner, including those outside the circle (taken at the rim), lands on the cover.
        assertTrue(g.all { it in 0f..1f })
    }
}
