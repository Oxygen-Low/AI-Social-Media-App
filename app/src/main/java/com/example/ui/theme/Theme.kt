package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp

val LocalAiSocialMediaColors = staticCompositionLocalOf { MidnightPalette.extended }

private val AiSocialMediaShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun AiSocialMediaTheme(
    themeOption: AppThemeOption = AppThemeOption.MIDNIGHT,
    content: @Composable () -> Unit
) {
    val palette = paletteFor(themeOption)
    CompositionLocalProvider(LocalAiSocialMediaColors provides palette.extended) {
        MaterialTheme(
            colorScheme = palette.colorScheme,
            typography = AiSocialMediaTypography,
            shapes = AiSocialMediaShapes,
            content = content
        )
    }
}
