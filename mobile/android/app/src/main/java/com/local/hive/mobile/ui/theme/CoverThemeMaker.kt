package com.local.hive.mobile.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.min

/** A quantized colour cluster from an album cover and how many pixels fell into it. */
data class CoverSwatch(val color: Color, val population: Int)

/**
 * Builds a complete, readable [HiveColors] theme (background, panels, borders, text, accent,
 * ambient glows) directly from an album cover's colours.
 *
 * - Bright, pastel, or white covers produce crisp light themes (dark ink, deep contrasting accent).
 * - Rich, moody, or dark covers produce deep coloured dark themes (white ink, bright contrasting accent).
 * - Monochrome (black-and-white / greyscale) covers stay cleanly monochrome instead of letting a
 *   small logo or sticker tint the whole player.
 * - Text and accent legibility are always enforced via [HiveColors.readable].
 */
object CoverThemeMaker {
    private data class Scored(
        val color: Color,
        val h: Float,
        val s: Float,
        val l: Float,
        val lum: Float,
        val share: Float,
    )

    fun fromSwatches(swatches: List<CoverSwatch>): HiveColors {
        val valid = swatches.filter { it.population > 0 }
        if (valid.isEmpty()) return HiveColors.Default
        val total = valid.sumOf { it.population }.toFloat()
        val items = valid.map { sw ->
            val (h, s, l) = toHsl(sw.color)
            Scored(sw.color, h, s, l, sw.color.luminance(), sw.population / total)
        }
        val dominant = items.maxBy { it.share }
        val weightedLum = items.sumOf { (it.lum * it.share).toDouble() }.toFloat()
        val lightShare = items.filter { it.lum >= 0.48f }.sumOf { it.share.toDouble() }.toFloat()
        val coloredShare = items.filter { it.s >= 0.14f && it.l in 0.08f..0.92f }.sumOf { it.share.toDouble() }.toFloat()
        val isMonochrome = coloredShare < 0.12f
        val isLight = weightedLum >= 0.44f || (dominant.lum >= 0.50f && lightShare >= 0.45f)

        val bgSource = pickBackgroundSource(items, dominant, isMonochrome, isLight)
        val bg = tuneBackground(bgSource, isMonochrome, isLight)
        val accentSource = pickAccentSource(items, bgSource, isMonochrome, isLight)
        val accent = tuneAccent(accentSource, bg, isMonochrome, isLight)
        val secondary = pickSecondarySource(items, bgSource, accentSource, isMonochrome)
        return buildColors(bg, accent, secondary, isLight)
    }

    private fun pickBackgroundSource(
        items: List<Scored>,
        dominant: Scored,
        isMonochrome: Boolean,
        isLight: Boolean,
    ): Scored {
        if (isMonochrome) return dominant
        val dominantUsable = dominant.s >= 0.14f && if (isLight) dominant.l >= 0.25f else dominant.l <= 0.85f
        if (dominantUsable) return dominant
        val colored = items.filter { it.s >= 0.14f && it.l in 0.08f..0.92f && it.share >= 0.08f }
        return colored.maxByOrNull { it.share * (0.65f + it.s) } ?: dominant
    }

    private fun tuneBackground(source: Scored, isMonochrome: Boolean, isLight: Boolean): Color {
        if (isLight) {
            val s = if (isMonochrome || source.s < 0.10f) source.s.coerceAtMost(0.06f) else source.s.coerceIn(0.28f, 0.78f)
            var l = if (isMonochrome || source.s < 0.10f) source.l.coerceIn(0.91f, 0.96f) else source.l.coerceIn(0.76f, 0.91f)
            var c = hsl(source.h, s, l, 1f)
            // Keep light backgrounds cleanly above 0.52 luminance so dark ink & status-bar icons always pop.
            if (c.luminance() < 0.52f) {
                var lo = l
                var hi = 0.96f
                repeat(12) {
                    val mid = (lo + hi) / 2f
                    if (hsl(source.h, s, mid, 1f).luminance() < 0.52f) lo = mid else hi = mid
                }
                l = hi
                c = hsl(source.h, s, l, 1f)
            }
            return c
        }
        val s = if (isMonochrome || source.s < 0.10f) source.s.coerceAtMost(0.05f) else source.s.coerceIn(0.26f, 0.72f)
        var l = if (isMonochrome || source.s < 0.10f) source.l.coerceIn(0.07f, 0.12f) else source.l.coerceIn(0.11f, 0.24f)
        var c = hsl(source.h, s, l, 1f)
        // Keep dark backgrounds rich and deep (<= 0.13 luminance) so white ink always reads crisply.
        if (c.luminance() > 0.13f) {
            var lo = 0.06f
            var hi = l
            repeat(12) {
                val mid = (lo + hi) / 2f
                if (hsl(source.h, s, mid, 1f).luminance() > 0.13f) hi = mid else lo = mid
            }
            l = lo
            c = hsl(source.h, s, l, 1f)
        }
        return c
    }

    private fun pickAccentSource(
        items: List<Scored>,
        bgSource: Scored,
        isMonochrome: Boolean,
        isLight: Boolean,
    ): Scored {
        if (isMonochrome) return bgSource
        val pool = items.filter { it.share >= 0.025f && it.s >= 0.14f && it.l in 0.08f..0.92f }
            .ifEmpty { items.filter { it.s >= 0.14f } }
            .ifEmpty { items }
        return pool.maxByOrNull { item ->
            val hDiff = hueDistance(item.h, bgSource.h)
            val distinctHueBonus = if (hDiff >= 28f) 1.35f + min(hDiff, 140f) / 200f else 0.8f
            val toneBonus = if (isLight) (1f - item.l).coerceIn(0.2f, 0.9f) else item.l.coerceIn(0.2f, 0.9f)
            val presence = item.share.coerceIn(0.03f, 0.45f)
            (0.45f + item.s * 1.4f) * distinctHueBonus * (0.65f + toneBonus * 0.55f) * (0.5f + presence)
        } ?: bgSource
    }

    private fun tuneAccent(source: Scored, bg: Color, isMonochrome: Boolean, isLight: Boolean): Color {
        if (isLight) {
            val s = if (isMonochrome || source.s < 0.10f) source.s.coerceAtMost(0.08f) else source.s.coerceIn(0.50f, 0.90f)
            var l = if (isMonochrome || source.s < 0.10f) 0.22f else source.l.coerceIn(0.24f, 0.40f)
            var c = hsl(source.h, s, l, 1f)
            while (HiveColors.contrast(c, bg) < 4.2f && l > 0.08f) {
                l = (l - 0.04f).coerceAtLeast(0.08f)
                c = hsl(source.h, s, l, 1f)
            }
            return c
        }
        val s = if (isMonochrome || source.s < 0.10f) source.s.coerceAtMost(0.08f) else source.s.coerceIn(0.48f, 0.92f)
        var l = if (isMonochrome || source.s < 0.10f) 0.84f else source.l.coerceIn(0.66f, 0.82f)
        var c = hsl(source.h, s, l, 1f)
        while (HiveColors.contrast(c, bg) < 4.5f && l < 0.94f) {
            l = (l + 0.04f).coerceAtMost(0.94f)
            c = hsl(source.h, s, l, 1f)
        }
        return c
    }

    private fun pickSecondarySource(
        items: List<Scored>,
        bgSource: Scored,
        accentSource: Scored,
        isMonochrome: Boolean,
    ): Color {
        if (isMonochrome) return bgSource.color
        val distinct = items
            .filter { it.share >= 0.04f && it.s >= 0.14f && hueDistance(it.h, accentSource.h) >= 24f }
            .maxByOrNull { it.share * (0.5f + it.s) }
        return distinct?.color ?: accentSource.color
    }

    private fun buildColors(bg: Color, accent: Color, secondary: Color, light: Boolean): HiveColors {
        val ink = if (light) Color(0xFF111114) else Color.White
        val raw = HiveColors(
            bg = bg,
            panel = mix(Color.White, bg, if (light) 0.45f else 0.07f).copy(alpha = 0.72f),
            panelStrong = mix(Color.White, bg, if (light) 0.62f else 0.05f).copy(alpha = 0.9f),
            border = ink.copy(alpha = if (light) 0.14f else 0.12f),
            text = mix(bg, ink, 0.08f),
            textDim = mix(bg, ink, 0.3f),
            textDimmer = mix(bg, ink, 0.48f),
            accent = accent,
            accentSoft = accent.copy(alpha = 0.32f),
            accentGlow = accent.copy(alpha = if (light) 0.16f else 0.24f),
            ambientA = accent.copy(alpha = if (light) 0.12f else 0.24f),
            ambientB = mix(secondary, bg, 0.48f).copy(alpha = if (light) 0.14f else 0.22f),
            radius = 14.dp,
            blur = 24.dp,
            logo = accent,
        )
        return HiveColors.readable(raw)
    }

    private fun hueDistance(a: Float, b: Float): Float {
        val d = abs(((a - b) % 360f + 360f) % 360f)
        return min(d, 360f - d)
    }
}
