package com.local.hive.mobile.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverThemeMakerTest {
    private fun assertReadable(t: HiveColors) {
        assertTrue("text contrast too low: ${HiveColors.contrast(t.text, t.bg)}", HiveColors.contrast(t.text, t.bg) >= 4.5f)
        assertTrue("textDim contrast too low: ${HiveColors.contrast(t.textDim, t.bg)}", HiveColors.contrast(t.textDim, t.bg) >= 3f)
        assertTrue("accent contrast too low: ${HiveColors.contrast(t.accent, t.bg)}", HiveColors.contrast(t.accent, t.bg) >= 3f)
    }

    @Test fun emptySwatchesFallBackToDefault() {
        assertEquals(HiveColors.Default, CoverThemeMaker.fromSwatches(emptyList()))
    }

    @Test fun darkColouredCoverProducesDeepColouredThemeWithContrastingAccent() {
        val theme = CoverThemeMaker.fromSwatches(
            listOf(
                CoverSwatch(Color(0xFF102850), 650), // deep navy
                CoverSwatch(Color(0xFFFF7A28), 250), // sunset orange
                CoverSwatch(Color(0xFF0A1424), 100), // near-black shadow
            ),
        )
        assertReadable(theme)
        assertTrue("expected dark background, got lum=${theme.bg.luminance()}", theme.bg.luminance() <= 0.14f)
        val (bgH, bgS, _) = toHsl(theme.bg)
        val (acH, acS, _) = toHsl(theme.accent)
        assertTrue("bg should keep navy blue hue (~218), got $bgH", bgH in 190f..245f)
        assertTrue("bg should stay visibly coloured, got sat=$bgS", bgS >= 0.25f)
        assertTrue("accent should pick up the contrasting warm orange hue (~23), got $acH", acH in 0f..55f || acH >= 340f)
        assertTrue("accent should be vibrant, got sat=$acS", acS >= 0.45f)
    }

    @Test fun brightPastelCoverProducesLightThemeWithDeepAccent() {
        val theme = CoverThemeMaker.fromSwatches(
            listOf(
                CoverSwatch(Color(0xFFF4B6C2), 700), // pastel pink
                CoverSwatch(Color(0xFFC2185B), 200), // raspberry
                CoverSwatch(Color(0xFFFFEDF1), 100), // light highlight
            ),
        )
        assertReadable(theme)
        assertTrue("expected light background, got lum=${theme.bg.luminance()}", theme.bg.luminance() >= 0.52f)
        assertTrue("text on light theme should be dark", theme.text.luminance() < 0.15f)
        assertTrue("accent on light theme should be deep", theme.accent.luminance() < 0.35f)
    }

    @Test fun brightYellowCoverStaysLightAndReadable() {
        val theme = CoverThemeMaker.fromSwatches(
            listOf(
                CoverSwatch(Color(0xFFF8D038), 750), // sunflower yellow
                CoverSwatch(Color(0xFF6B3E00), 250), // warm brown
            ),
        )
        assertReadable(theme)
        assertTrue("expected light background, got lum=${theme.bg.luminance()}", theme.bg.luminance() >= 0.52f)
        assertTrue("text should be dark ink", theme.text.luminance() < 0.15f)
    }

    @Test fun monochromeBlackCoverIgnoresTinyNeonLogo() {
        val theme = CoverThemeMaker.fromSwatches(
            listOf(
                CoverSwatch(Color(0xFF101012), 820), // black cover
                CoverSwatch(Color(0xFF3A3A40), 150), // dark grey
                CoverSwatch(Color(0xFF00FF44), 30),  // 3% tiny neon green sticker
            ),
        )
        assertReadable(theme)
        assertTrue("expected dark background", theme.bg.luminance() <= 0.14f)
        val (_, bgS, _) = toHsl(theme.bg)
        val (_, acS, _) = toHsl(theme.accent)
        assertTrue("monochrome bg should remain neutral, got sat=$bgS", bgS <= 0.10f)
        assertTrue("monochrome accent should remain neutral, got sat=$acS", acS <= 0.12f)
    }

    @Test fun monochromeWhiteCoverProducesCleanLightTheme() {
        val theme = CoverThemeMaker.fromSwatches(
            listOf(
                CoverSwatch(Color(0xFFF4F4F6), 800),
                CoverSwatch(Color(0xFF202024), 200),
            ),
        )
        assertReadable(theme)
        assertTrue("expected light background, got lum=${theme.bg.luminance()}", theme.bg.luminance() >= 0.52f)
        val (_, bgS, _) = toHsl(theme.bg)
        assertTrue("white cover bg should remain neutral, got sat=$bgS", bgS <= 0.10f)
        assertTrue("accent should be dark charcoal", theme.accent.luminance() < 0.25f)
    }
}
