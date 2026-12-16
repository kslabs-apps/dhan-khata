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

private val Green = Color(0xFF1B6B4F)
private val LightGreen = Color(0xFF8BD6B4)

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

/** Material 3 with the phone's own colours on Android 12 and later, green before that. */
@Composable
fun KsTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val context = LocalContext.current
    val scheme = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkColorScheme(primary = LightGreen)
        else -> lightColorScheme(primary = Green)
    }
    MaterialTheme(colorScheme = scheme, typography = KsTypography, content = content)
}
