// SPDX-License-Identifier: MIT
package org.hiresplayer.core.theme

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Theme variants implementing the `mornye-m3-expressive-audio` design system. */
enum class ThemeVariant(val displayName: String) {
    DARK("Mornye Expressive Dark"),
    LIGHT("Mornye Expressive Light"),
    HIGH_CONTRAST("Alto Contraste AAA")
}

/**
 * Semantic Material 3 Expressive color tokens inspired by Mornye (`github.com/mornyeapp`),
 * verified for WCAG 2.2 AA (>=4.5:1 text & containers, >=3.0:1 UI/focus) and AAA override.
 * Pure Kotlin (0 `android.*` imports) so contrast math is verified directly by JVM unit tests.
 */
data class StudioColorTokens(
    val variant: ThemeVariant,
    val bgCanvasHex: String,
    val bgSurfaceHex: String,
    val bgElevatedHex: String,
    val inkPrimaryHex: String,
    val inkMutedHex: String,
    val accentPrimaryHex: String,
    val onAccentHex: String,
    val primaryContainerHex: String,
    val onPrimaryContainerHex: String,
    val secondaryContainerHex: String,
    val onSecondaryContainerHex: String,
    val accentHiResHex: String,
    val statusAuthenticHex: String,
    val statusWarningHex: String,
    val statusDangerHex: String,
    val borderSubtleHex: String,
    val borderControlHex: String,
    val focusRingHex: String
) {
    val bgCanvas: Int get() = parseHexArgb(bgCanvasHex)
    val bgSurface: Int get() = parseHexArgb(bgSurfaceHex)
    val bgElevated: Int get() = parseHexArgb(bgElevatedHex)
    val inkPrimary: Int get() = parseHexArgb(inkPrimaryHex)
    val inkMuted: Int get() = parseHexArgb(inkMutedHex)
    val accentPrimary: Int get() = parseHexArgb(accentPrimaryHex)
    val onAccent: Int get() = parseHexArgb(onAccentHex)
    val primaryContainer: Int get() = parseHexArgb(primaryContainerHex)
    val onPrimaryContainer: Int get() = parseHexArgb(onPrimaryContainerHex)
    val secondaryContainer: Int get() = parseHexArgb(secondaryContainerHex)
    val onSecondaryContainer: Int get() = parseHexArgb(onSecondaryContainerHex)
    val accentHiRes: Int get() = parseHexArgb(accentHiResHex)
    val statusAuthentic: Int get() = parseHexArgb(statusAuthenticHex)
    val statusWarning: Int get() = parseHexArgb(statusWarningHex)
    val statusDanger: Int get() = parseHexArgb(statusDangerHex)
    val borderSubtle: Int get() = parseHexArgb(borderSubtleHex)
    val borderControl: Int get() = parseHexArgb(borderControlHex)
    val focusRing: Int get() = parseHexArgb(focusRingHex)

    companion object {
        fun parseHexArgb(hex: String): Int {
            val clean = hex.trim().removePrefix("#")
            require(clean.length == 6 || clean.length == 8) { "Invalid hex color: $hex" }
            val full = if (clean.length == 6) "FF$clean" else clean
            return full.toLong(16).toInt()
        }
    }
}

/** Typographic, expressive corner radii, and tactile ergonomics constants. */
object StudioTypographySpec {
    const val DISPLAY_TRACKING_EM: Float = -0.02f
    const val BODY_TRACKING_EM: Float = 0.0f
    const val MAX_MEASURE_CHARS: Int = 72
    const val MIN_TOUCH_TARGET_DP: Int = 48
    const val FOCUS_RING_DP: Int = 2
    const val HAIRLINE_DP: Int = 1
    const val CONTROL_RADIUS_DP: Int = 12
    const val COVER_RADIUS_DP: Int = 24
    const val CARD_RADIUS_DP: Int = 20
    const val NAV_RADIUS_DP: Int = 28
    const val DISPLAY_SIZE_SP: Float = 24f
    const val SECTION_TITLE_SP: Float = 16f
    const val BODY_SIZE_SP: Float = 14f
    const val TELEMETRY_SIZE_SP: Float = 11f
}

/** Central registry for the `mornye-m3-expressive-audio` tonal token palettes. */
object SonoraDesignTokens {

    val DARK = StudioColorTokens(
        variant = ThemeVariant.DARK,
        bgCanvasHex = "#11140F",
        bgSurfaceHex = "#191D16",
        bgElevatedHex = "#282B24",
        inkPrimaryHex = "#E1E4D9",
        inkMutedHex = "#C3C8BB",
        accentPrimaryHex = "#A9D291",
        onAccentHex = "#173807",
        primaryContainerHex = "#2D4F1C",
        onPrimaryContainerHex = "#C5EFAB",
        secondaryContainerHex = "#3E4A35",
        onSecondaryContainerHex = "#D8E7CB",
        accentHiResHex = "#A0CFD0",
        statusAuthenticHex = "#7DDA89",
        statusWarningHex = "#F2C96B",
        statusDangerHex = "#FF8A80",
        borderSubtleHex = "#43483E",
        borderControlHex = "#8D9286",
        focusRingHex = "#C5EFAB"
    )

    val LIGHT = StudioColorTokens(
        variant = ThemeVariant.LIGHT,
        bgCanvasHex = "#F8FAF0",
        bgSurfaceHex = "#F2F5EA",
        bgElevatedHex = "#E7E9DF",
        inkPrimaryHex = "#191D16",
        inkMutedHex = "#43483E",
        accentPrimaryHex = "#3A5D28",
        onAccentHex = "#FFFFFF",
        primaryContainerHex = "#C5EFAB",
        onPrimaryContainerHex = "#234114",
        secondaryContainerHex = "#D8E7CB",
        onSecondaryContainerHex = "#2E3A26",
        accentHiResHex = "#1E4E4F",
        statusAuthenticHex = "#1E6B36",
        statusWarningHex = "#7D4E00",
        statusDangerHex = "#B3261E",
        borderSubtleHex = "#C3C8BB",
        borderControlHex = "#74796D",
        focusRingHex = "#191D16"
    )

    val HIGH_CONTRAST = StudioColorTokens(
        variant = ThemeVariant.HIGH_CONTRAST,
        bgCanvasHex = "#000000",
        bgSurfaceHex = "#0D0D0D",
        bgElevatedHex = "#1A1A1A",
        inkPrimaryHex = "#FFFFFF",
        inkMutedHex = "#E5E5E5",
        accentPrimaryHex = "#C5EFAB",
        onAccentHex = "#000000",
        primaryContainerHex = "#1E3B10",
        onPrimaryContainerHex = "#FFFFFF",
        secondaryContainerHex = "#242424",
        onSecondaryContainerHex = "#FFFFFF",
        accentHiResHex = "#BBEBEC",
        statusAuthenticHex = "#7DFF9B",
        statusWarningHex = "#FFE600",
        statusDangerHex = "#FF7A7A",
        borderSubtleHex = "#666666",
        borderControlHex = "#FFFFFF",
        focusRingHex = "#FFE600"
    )

    fun paletteFor(variant: ThemeVariant): StudioColorTokens = when (variant) {
        ThemeVariant.DARK -> DARK
        ThemeVariant.LIGHT -> LIGHT
        ThemeVariant.HIGH_CONTRAST -> HIGH_CONTRAST
    }

    /** Cycles cleanly between Dark and Light modes (High-Contrast overrides when enabled). */
    fun resolve(preferDark: Boolean, highContrast: Boolean): StudioColorTokens = when {
        highContrast -> HIGH_CONTRAST
        preferDark -> DARK
        else -> LIGHT
    }
}

/** Exact WCAG 2.2 relative luminance and contrast ratio calculator (sRGB transfer curve). */
object WcagContrastChecker {

    const val MIN_NORMAL_TEXT_AA: Double = 4.5
    const val MIN_UI_COMPONENT_AA: Double = 3.0
    const val MIN_AAA: Double = 7.0

    fun relativeLuminance(argb: Int): Double {
        val r = linearize(((argb ushr 16) and 0xFF) / 255.0)
        val g = linearize(((argb ushr 8) and 0xFF) / 255.0)
        val b = linearize((argb and 0xFF) / 255.0)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    fun contrastRatio(argbA: Int, argbB: Int): Double {
        val l1 = relativeLuminance(argbA)
        val l2 = relativeLuminance(argbB)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    fun passesNormalTextAa(fgArgb: Int, bgArgb: Int): Boolean =
        contrastRatio(fgArgb, bgArgb) >= MIN_NORMAL_TEXT_AA

    fun passesUiComponentAa(fgArgb: Int, bgArgb: Int): Boolean =
        contrastRatio(fgArgb, bgArgb) >= MIN_UI_COMPONENT_AA

    fun passesAaa(fgArgb: Int, bgArgb: Int): Boolean =
        contrastRatio(fgArgb, bgArgb) >= MIN_AAA

    private fun linearize(channel: Double): Double =
        if (channel <= 0.04045) channel / 12.92 else ((channel + 0.055) / 1.055).pow(2.4)
}
