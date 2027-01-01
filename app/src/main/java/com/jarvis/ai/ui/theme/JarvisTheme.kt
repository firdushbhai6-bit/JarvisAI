package com.jarvis.ai.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val JarvisBg = Color(0xFF06040F)
val JarvisSurface = Color(0xFF0D0A1E)
val JarvisCard = Color(0xFF16102B)
val JarvisCyan = Color(0xFF00E5FF)
val JarvisCyanDim = Color(0xFF007A99)
val JarvisAmber = Color(0xFFFFB300)
val JarvisCrimson = Color(0xFFFF3D57)
val JarvisGreen = Color(0xFF00E676)
val JarvisText = Color(0xFFE6F4FA)
val JarvisMuted = Color(0xFF7FA3B8)

// MAYA identity palette (warm rose/violet) — Stage 1 minimum accent theming;
// full dashboard theming lands in the visual stage.
val MayaRose = Color(0xFFFF6EC7)
val MayaRoseDim = Color(0xFFB03A8C)
val MayaViolet = Color(0xFFBA68FF)
val MayaBg = Color(0xFF0C0414)
val MayaSurface = Color(0xFF1A0A24)
val MayaCard = Color(0xFF27112F)

private val DarkHudColorScheme = darkColorScheme(
    primary = JarvisCyan,
    onPrimary = JarvisBg,
    secondary = JarvisAmber,
    onSecondary = JarvisBg,
    background = JarvisBg,
    onBackground = JarvisText,
    surface = JarvisSurface,
    onSurface = JarvisText,
    surfaceVariant = JarvisCard,
    onSurfaceVariant = JarvisMuted,
    error = JarvisCrimson,
    onError = Color.White
)

private val MayaDarkColorScheme = darkColorScheme(
    primary = MayaRose,
    onPrimary = MayaBg,
    secondary = MayaViolet,
    onSecondary = Color.White,
    background = MayaBg,
    onBackground = JarvisText,
    surface = MayaSurface,
    onSurface = JarvisText,
    surfaceVariant = MayaCard,
    onSurfaceVariant = JarvisMuted,
    error = JarvisCrimson,
    onError = Color.White
)

@Composable
fun JarvisTheme(
    mayaActive: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (mayaActive) MayaDarkColorScheme else DarkHudColorScheme,
        content = content
    )
}
