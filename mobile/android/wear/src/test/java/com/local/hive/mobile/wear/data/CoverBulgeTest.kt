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
        val t = CoverBulge.table(n)
        assertEquals(-1, t[0])                          // top-left corner: outside the circle
        assertEquals((n / 2) * n + n / 2, t[(n / 2) * n + n / 2]) // centre samples the centre
        assertTrue(t.filter { it >= 0 }.all { it in 0 until n * n })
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
}
