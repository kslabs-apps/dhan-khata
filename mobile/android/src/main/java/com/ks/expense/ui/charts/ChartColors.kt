package com.ks.expense.ui.charts

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/**
 * Emerald-Slate semantic palette and 12 colorblind-safe category hues tuned for
 * both Light and Dark themes with accessible graphical contrast (WCAG AA >= 3:1
 * for chart marks and >= 4.5:1 for text accents against card surfaces).
 */
@Immutable
data class ChartPalette(
    val isDark: Boolean,
    val surface: Color,
    val onSurface: Color,
    val onSurfaceMuted: Color,
    val border: Color,
    val gridLine: Color,
    val track: Color,
    val income: Color,
    val spend: Color,
    val warning: Color,
    val net: Color,
    val otherSlice: Color,
    val categories: List<Color>,
    val heatEmpty: Color,
    val heatLow: Color,
    val heatMid: Color,
    val heatHigh: Color,
    val heatPeak: Color,
) {
    fun category(colorIndex: Int): Color =
        if (colorIndex < 0) otherSlice else categories[Math.floorMod(colorIndex, categories.size)]

    /** 5-step spend intensity color for the daily heatmap calendar. */
    fun heatmapColor(intensity: Float): Color = when {
        intensity <= 0f -> heatEmpty
        intensity <= 0.25f -> heatLow
        intensity <= 0.50f -> heatMid
        intensity <= 0.75f -> heatHigh
        else -> heatPeak
    }

    /** Continuous gauge color transitioning Income (Emerald) -> Warning (Amber) -> Spend (Coral). */
    fun paceColor(fraction: Float): Color {
        val f = fraction.coerceIn(0f, 1f)
        return if (f <= 0.6f) {
            lerp(income, warning, f / 0.6f)
        } else {
            lerp(warning, spend, (f - 0.6f) / 0.4f)
        }
    }
}

object ChartColors {
    /** Reference Light card surface (#F7FAF8) and Dark card surface (#121B17). */
    val LightSurface = Color(0xFFF7FAF8)
    val DarkSurface = Color(0xFF121B17)

    /**
     * 12 distinct, colorblind-friendly category hues for Light mode.
     * Every hue achieves strong separation (>= 3:1 graphics contrast on LightSurface).
     */
    val CategoryLight: List<Color> = listOf(
        Color(0xFF0E7454), // 0  Emerald
        Color(0xFF1D629C), // 1  Steel Blue
        Color(0xFFB45309), // 2  Amber Ochre
        Color(0xFFBE3E4A), // 3  Crimson Coral
        Color(0xFF6B4EA0), // 4  Plum Indigo
        Color(0xFF0E7490), // 5  Deep Teal
        Color(0xFF4D7C0F), // 6  Olive Moss
        Color(0xFF9D3D74), // 7  Berry Rose
        Color(0xFF3F51B5), // 8  Royal Slate
        Color(0xFFA84A1E), // 9  Terracotta
        Color(0xFF2E6F65), // 10 Pine Jade
        Color(0xFF5D5B6B), // 11 Graphite Violet
    )

    /**
     * 12 matching category hues lifted for Dark Emerald-Slate surfaces (#121B17).
     * Every hue keeps strong luminance contrast (>= 4.5:1 on DarkSurface).
     */
    val CategoryDark: List<Color> = listOf(
        Color(0xFF4DD1A3), // 0  Emerald Mint
        Color(0xFF6AB2F2), // 1  Sky Steel
        Color(0xFFF4B942), // 2  Warm Amber
        Color(0xFFF2828A), // 3  Soft Coral
        Color(0xFFB79CF2), // 4  Lavender Indigo
        Color(0xFF4CC9DF), // 5  Bright Teal
        Color(0xFFA6D854), // 6  Fresh Moss
        Color(0xFFE589B8), // 7  Dusty Rose
        Color(0xFF8FA4F5), // 8  Periwinkle
        Color(0xFFF09A6A), // 9  Apricot Rust
        Color(0xFF6ED2C0), // 10 Sea Jade
        Color(0xFFB6B4C8), // 11 Cool Silver
    )

    val LightPalette = ChartPalette(
        isDark = false,
        surface = LightSurface,
        onSurface = Color(0xFF14211C),
        onSurfaceMuted = Color(0xFF4B6057),
        border = Color(0xFFD4E0D9),
        gridLine = Color(0xFFDFE8E2),
        track = Color(0xFFE2EBE6),
        income = Color(0xFF0F7652),
        spend = Color(0xFFC44336),
        warning = Color(0xFF9A6700),
        net = Color(0xFF3D52A0),
        otherSlice = Color(0xFF5C6C7B),
        categories = CategoryLight,
        heatEmpty = Color(0xFFEAF0EC),
        heatLow = Color(0xFFC6E7D7),
        heatMid = Color(0xFF7EC8A7),
        heatHigh = Color(0xFF2F946C),
        heatPeak = Color(0xFF115E42),
    )

    val DarkPalette = ChartPalette(
        isDark = true,
        surface = DarkSurface,
        onSurface = Color(0xFFE7F0EC),
        onSurfaceMuted = Color(0xFF9CB2A8),
        border = Color(0xFF283932),
        gridLine = Color(0xFF22312B),
        track = Color(0xFF23332C),
        income = Color(0xFF4FD1A5),
        spend = Color(0xFFF08074),
        warning = Color(0xFFF2C14E),
        net = Color(0xFF8FA4F0),
        otherSlice = Color(0xFF94A3B8),
        categories = CategoryDark,
        heatEmpty = Color(0xFF1B2822),
        heatLow = Color(0xFF1B4535),
        heatMid = Color(0xFF246A50),
        heatHigh = Color(0xFF399E76),
        heatPeak = Color(0xFF6ADBA9),
    )

    fun palette(dark: Boolean): ChartPalette = if (dark) DarkPalette else LightPalette

    fun categoryColor(colorIndex: Int, dark: Boolean): Color = palette(dark).category(colorIndex)
}

@Composable
fun rememberChartPalette(dark: Boolean = isSystemInDarkTheme()): ChartPalette =
    remember(dark) { ChartColors.palette(dark) }
