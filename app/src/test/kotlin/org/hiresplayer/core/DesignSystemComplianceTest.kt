// SPDX-License-Identifier: MIT
package org.hiresplayer.core

import org.hiresplayer.core.theme.SonoraDesignTokens
import org.hiresplayer.core.theme.StudioColorTokens
import org.hiresplayer.core.theme.StudioTypographySpec
import org.hiresplayer.core.theme.ThemeVariant
import org.hiresplayer.core.theme.WcagContrastChecker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Documented unit tests validating Mornye-inspired Material 3 Expressive design tokens,
 * tonal container readability, WCAG 2.2 AA/AAA contrast guarantees, typography measure,
 * and touch target minimums.
 */
class DesignSystemComplianceTest {

    /**
     * Escenario: Paleta oscura "Mornye Expressive Dark" — texto principal y secundario.
     * Esperado: >= 4.5:1 sobre canvas, superficie y superficie elevada.
     */
    @Test
    fun darkPaletteTextPassesWcagAaAcrossAllSurfaces() {
        assertTextAa(SonoraDesignTokens.DARK)
    }

    /**
     * Escenario: Paleta clara "Mornye Expressive Light" — texto principal y secundario.
     * Esperado: >= 4.5:1 sobre canvas, superficie y superficie elevada.
     */
    @Test
    fun lightPaletteTextPassesWcagAaAcrossAllSurfaces() {
        assertTextAa(SonoraDesignTokens.LIGHT)
    }

    /**
     * Escenario: Paleta de alto contraste para accesibilidad visual.
     * Esperado: >= 7.0:1 (WCAG AAA) en tinta primaria, secundaria, acento y contenedores tonales.
     */
    @Test
    fun highContrastPalettePassesWcagAaa() {
        val hc = SonoraDesignTokens.HIGH_CONTRAST
        for (bg in listOf(hc.bgCanvas, hc.bgSurface, hc.bgElevated)) {
            assertTrue(
                "inkPrimary AAA fail on $bg: ${WcagContrastChecker.contrastRatio(hc.inkPrimary, bg)}",
                WcagContrastChecker.passesAaa(hc.inkPrimary, bg)
            )
            assertTrue(
                "inkMuted AAA fail on $bg: ${WcagContrastChecker.contrastRatio(hc.inkMuted, bg)}",
                WcagContrastChecker.passesAaa(hc.inkMuted, bg)
            )
            assertTrue(
                "accentPrimary AAA fail on $bg: ${WcagContrastChecker.contrastRatio(hc.accentPrimary, bg)}",
                WcagContrastChecker.passesAaa(hc.accentPrimary, bg)
            )
        }
        assertTrue(WcagContrastChecker.passesAaa(hc.onAccent, hc.accentPrimary))
        assertTrue(WcagContrastChecker.passesAaa(hc.onPrimaryContainer, hc.primaryContainer))
        assertTrue(WcagContrastChecker.passesAaa(hc.onSecondaryContainer, hc.secondaryContainer))
    }

    /**
     * Escenario: Contenedores tonales M3 Expressive (`primaryContainer`, `secondaryContainer`)
     * usados en badges de calidad Hi-Res, píldoras de navegación y botones Prev/Next.
     * Esperado: >= 4.5:1 en DARK, LIGHT y HIGH_CONTRAST.
     */
    @Test
    fun tonalContainersPassWcagAaAcrossAllThemes() {
        for (variant in ThemeVariant.values()) {
            val t = SonoraDesignTokens.paletteFor(variant)
            val pRatio = WcagContrastChecker.contrastRatio(t.onPrimaryContainer, t.primaryContainer)
            val sRatio = WcagContrastChecker.contrastRatio(t.onSecondaryContainer, t.secondaryContainer)
            assertTrue("$variant primaryContainer ratio=$pRatio < 4.5", pRatio >= 4.5)
            assertTrue("$variant secondaryContainer ratio=$sRatio < 4.5", sRatio >= 4.5)
        }
    }

    /**
     * Escenario: Acentos semánticos (salvia, teal Hi-Res, auténtico, aviso, peligro) y onAccent.
     * Esperado: >= 4.5:1 en los 3 temas para garantizar legibilidad de badges y veredictos.
     */
    @Test
    fun semanticStatusAndAccentColorsPassWcagAaInAllThemes() {
        for (variant in ThemeVariant.values()) {
            val t = SonoraDesignTokens.paletteFor(variant)
            val bgs = listOf(t.bgCanvas, t.bgSurface, t.bgElevated)
            for (bg in bgs) {
                for ((name, fg) in listOf(
                    "accentPrimary" to t.accentPrimary,
                    "accentHiRes" to t.accentHiRes,
                    "statusAuthentic" to t.statusAuthentic,
                    "statusWarning" to t.statusWarning,
                    "statusDanger" to t.statusDanger
                )) {
                    val ratio = WcagContrastChecker.contrastRatio(fg, bg)
                    assertTrue("$variant $name on $bg ratio=$ratio < 4.5", ratio >= 4.5)
                }
            }
            val onAccentRatio = WcagContrastChecker.contrastRatio(t.onAccent, t.accentPrimary)
            assertTrue("$variant onAccent on accentPrimary ratio=$onAccentRatio < 4.5", onAccentRatio >= 4.5)
        }
    }

    /**
     * Escenario: Bordes de controles interactivos y anillo de foco de teclado/D-pad.
     * Esperado: borderControl >= 3.0:1 y focusRing >= 7.0:1 sobre canvas.
     */
    @Test
    fun controlBordersAndFocusRingsPassWcagUiContrast() {
        for (variant in ThemeVariant.values()) {
            val t = SonoraDesignTokens.paletteFor(variant)
            assertTrue(
                "$variant borderControl on bgCanvas failed UI AA",
                WcagContrastChecker.passesUiComponentAa(t.borderControl, t.bgCanvas)
            )
            assertTrue(
                "$variant borderControl on bgSurface failed UI AA",
                WcagContrastChecker.passesUiComponentAa(t.borderControl, t.bgSurface)
            )
            assertTrue(
                "$variant focusRing on bgCanvas must pass AAA",
                WcagContrastChecker.passesAaa(t.focusRing, t.bgCanvas)
            )
        }
    }

    /**
     * Escenario: Especificación tipográfica, radios expresivos y zonas táctiles mínimas.
     * Esperado: medida <= 75ch, touch target >= 44dp (48dp), focus ring >= 2dp, tracking display -0.02em.
     */
    @Test
    fun typographyAndErgonomicsMeetProtocolStandards() {
        assertTrue(StudioTypographySpec.MAX_MEASURE_CHARS <= 75)
        assertTrue(StudioTypographySpec.MIN_TOUCH_TARGET_DP >= 44)
        assertEquals(48, StudioTypographySpec.MIN_TOUCH_TARGET_DP)
        assertTrue(StudioTypographySpec.FOCUS_RING_DP >= 2)
        assertEquals(-0.02f, StudioTypographySpec.DISPLAY_TRACKING_EM, 0.0001f)
        assertEquals(0.0f, StudioTypographySpec.BODY_TRACKING_EM, 0.0001f)
        assertTrue(StudioTypographySpec.COVER_RADIUS_DP >= 20)
        assertTrue(StudioTypographySpec.NAV_RADIUS_DP >= 24)
    }

    /**
     * Escenario: Resolución de tema activo según preferencias de sistema y modo alto contraste.
     * Esperado: High-Contrast tiene prioridad sobre oscuro/claro.
     */
    @Test
    fun themeResolverPrioritizesHighContrastAndMapsSystemPreference() {
        assertEquals(SonoraDesignTokens.HIGH_CONTRAST, SonoraDesignTokens.resolve(preferDark = true, highContrast = true))
        assertEquals(SonoraDesignTokens.HIGH_CONTRAST, SonoraDesignTokens.resolve(preferDark = false, highContrast = true))
        assertEquals(SonoraDesignTokens.DARK, SonoraDesignTokens.resolve(preferDark = true, highContrast = false))
        assertEquals(SonoraDesignTokens.LIGHT, SonoraDesignTokens.resolve(preferDark = false, highContrast = false))
    }

    /**
     * Escenario: Validación matemática conocida de luminancia relativa sRGB (blanco vs negro = 21:1).
     * Esperado: ratio exacto 21.0 ± 0.01 y parseo ARGB con alpha opaco.
     */
    @Test
    fun wcagLuminanceCalculatorMatchesReferenceBlackWhiteRatio() {
        val black = StudioColorTokens.parseHexArgb("#000000")
        val white = StudioColorTokens.parseHexArgb("#FFFFFF")
        assertEquals(0xFF000000.toInt(), black)
        assertEquals(0xFFFFFFFF.toInt(), white)
        assertEquals(21.0, WcagContrastChecker.contrastRatio(white, black), 0.01)
    }

    private fun assertTextAa(t: StudioColorTokens) {
        for (bg in listOf(t.bgCanvas, t.bgSurface, t.bgElevated)) {
            assertTrue(
                "${t.variant} inkPrimary fail: ${WcagContrastChecker.contrastRatio(t.inkPrimary, bg)}",
                WcagContrastChecker.passesNormalTextAa(t.inkPrimary, bg)
            )
            assertTrue(
                "${t.variant} inkMuted fail: ${WcagContrastChecker.contrastRatio(t.inkMuted, bg)}",
                WcagContrastChecker.passesNormalTextAa(t.inkMuted, bg)
            )
        }
    }
}
