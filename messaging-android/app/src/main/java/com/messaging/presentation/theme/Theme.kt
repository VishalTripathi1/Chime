package com.messaging.presentation.theme

import android.content.res.Configuration
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFA6D7C5),
    onPrimary = Color(0xFF10382C),
    primaryContainer = Color(0xFF27483F),
    onPrimaryContainer = Color(0xFFD7EEE5),
    secondary = Color(0xFFA6D7C5),
    onSecondary = Color(0xFF10382C),
    secondaryContainer = Color(0xFF2C4037),
    onSecondaryContainer = Color(0xFFDBEDE3),
    tertiary = TertiaryColor,
    onTertiary = androidx.compose.ui.graphics.Color.White,
    error = ErrorColor,
    onError = androidx.compose.ui.graphics.Color.White,
    background = BackgroundDark,
    onBackground = TextPrimaryDark,
    surface = SurfaceDark,
    onSurface = TextPrimaryDark,
    surfaceVariant = SurfaceVariantDark,
    onSurfaceVariant = TextSecondaryDark,
    outline = OutlineDark
)

private val LightColorScheme = lightColorScheme(
    primary = PrimaryColor,
    onPrimary = androidx.compose.ui.graphics.Color.White,
    primaryContainer = Color(0xFFD7E8E0),
    onPrimaryContainer = Color(0xFF0C3028),
    secondaryContainer = Color(0xFFE2EAE4),
    onSecondaryContainer = Color(0xFF284638),
    secondary = SecondaryColor,
    onSecondary = androidx.compose.ui.graphics.Color.White,
    tertiary = TertiaryColor,
    onTertiary = androidx.compose.ui.graphics.Color.White,
    error = ErrorColor,
    onError = androidx.compose.ui.graphics.Color.White,
    background = BackgroundLight,
    onBackground = TextPrimaryLight,
    surface = SurfaceLight,
    onSurface = TextPrimaryLight,
    surfaceVariant = SurfaceVariantLight,
    onSurfaceVariant = TextSecondaryLight,
    outline = OutlineLight
)

@Composable
fun MessagingTheme(
    darkTheme: Boolean = (LocalConfiguration.current.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES,
    content: @Composable () -> Unit
) {
    val colorScheme = when {
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }

    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
