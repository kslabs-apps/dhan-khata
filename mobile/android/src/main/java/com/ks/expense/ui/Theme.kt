package com.ks.expense.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle

/** Emerald Ledger Light & Dark semantic tokens aligned with [com.ks.expense.ui.charts.ChartColors]. */
private val EmeraldLightScheme = lightColorScheme(
    primary = Color(0xFF0F7652),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFC8EFE0),
    onPrimaryContainer = Color(0xFF053826),
    secondary = Color(0xFF3D52A0),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDFE5FA),
    onSecondaryContainer = Color(0xFF17255C),
    tertiary = Color(0xFF9A6700),
    onTertiary = Color(0xFFFFFFFF),
    error = Color(0xFFC44336),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFDE4E1),
    onErrorContainer = Color(0xFF5F140E),
    background = Color(0xFFF3F7F5),
    onBackground = Color(0xFF14211C),
    surface = Color(0xFFF7FAF8),
    onSurface = Color(0xFF14211C),
    surfaceVariant = Color(0xFFE3ECE7),
    onSurfaceVariant = Color(0xFF4B6057),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7FAF8),
    surfaceContainer = Color(0xFFEFF4F1),
    surfaceContainerHigh = Color(0xFFE7EEEA),
    surfaceContainerHighest = Color(0xFFDFE8E2),
    outline = Color(0xFF6B8076),
    outlineVariant = Color(0xFFD4E0D9),
)

private val EmeraldDarkScheme = darkColorScheme(
    primary = Color(0xFF4FD1A5),
    onPrimary = Color(0xFF063827),
    primaryContainer = Color(0xFF11543C),
    onPrimaryContainer = Color(0xFFC8F7E6),
    secondary = Color(0xFF8FA4F0),
    onSecondary = Color(0xFF132258),
    secondaryContainer = Color(0xFF283A79),
    onSecondaryContainer = Color(0xFFDCE3FF),
    tertiary = Color(0xFFF2C14E),
    onTertiary = Color(0xFF422C00),
    error = Color(0xFFF08074),
    onError = Color(0xFF571610),
    errorContainer = Color(0xFF7D2720),
    onErrorContainer = Color(0xFFFFDBD6),
    background = Color(0xFF0D1411),
    onBackground = Color(0xFFE7F0EC),
    surface = Color(0xFF121B17),
    onSurface = Color(0xFFE7F0EC),
    surfaceVariant = Color(0xFF22312B),
    onSurfaceVariant = Color(0xFF9CB2A8),
    surfaceContainerLowest = Color(0xFF0A100D),
    surfaceContainerLow = Color(0xFF121B17),
    surfaceContainer = Color(0xFF16211C),
    surfaceContainerHigh = Color(0xFF1D2A24),
    surfaceContainerHighest = Color(0xFF25342D),
    outline = Color(0xFF6E847A),
    outlineVariant = Color(0xFF283932),
)

/** Budget colours: amber from 80 %, the theme's error colour over 100 %. Text always says it too. */
object BudgetColors {
    val nearLight = Color(0xFF9A6700)
    val nearDark = Color(0xFFF2C14E)
}

/**
 * DESIGN.md: Hindi needs a line height of 1.3 or more; Material's large styles have less.
 * bodySmall stays at its 1.33: it is the label on a text field's border, which has room for just that.
 */
private fun TextStyle.roomy() = copy(lineHeight = fontSize * 1.5f)

private val KsTypography = Typography().run {
    copy(
        displaySmall = displaySmall.roomy(), headlineMedium = headlineMedium.roomy(), headlineSmall = headlineSmall.roomy(),
        titleLarge = titleLarge.roomy(), titleMedium = titleMedium.roomy(), titleSmall = titleSmall.roomy(),
        bodyLarge = bodyLarge.roomy(), bodyMedium = bodyMedium.roomy(),
        labelLarge = labelLarge.roomy(), labelMedium = labelMedium.roomy(), labelSmall = labelSmall.roomy(),
    )
}

/** Emerald Ledger Material 3 palette tuned for Light & Dark WCAG AA contrast. */
@Composable
fun KsTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val scheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> EmeraldDarkScheme
        else -> EmeraldLightScheme
    }
    MaterialTheme(colorScheme = scheme, typography = KsTypography, content = content)
}
