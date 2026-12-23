package com.vibeplayer.ui.theme

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/**
 * The app's colours come from the system (Material You): on the phone's DerpFest ROM that is the ROM's
 * accent and wallpaper palette, so the app follows its theme and any later change to it. Always dark
 * (a video player). Phones before Android 12 have no such palette and get [FallbackColors].
 */
@Composable
fun VibeTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val scheme = remember(context) { if (Build.VERSION.SDK_INT >= 31) dynamicDarkColorScheme(context) else FallbackColors }
    MaterialTheme(colorScheme = scheme, content = content)
}

/** Android's own default blue palette. The Linux app uses the same numbers (linux/vibeplayer/theme.py, compared by its tests). */
internal val FallbackColors = darkColorScheme(
    background = Color(0xFF121318),
    error = Color(0xFFF2B8B5),
    errorContainer = Color(0xFF8C1D18),
    inverseOnSurface = Color(0xFF1A1B20),
    inversePrimary = Color(0xFF475D92),
    inverseSurface = Color(0xFFFAF8FF),
    onBackground = Color(0xFFE2E2E9),
    onError = Color(0xFF601410),
    onErrorContainer = Color(0xFFF9DEDC),
    onPrimary = Color(0xFF152E60),
    onPrimaryContainer = Color(0xFFD9E2FF),
    onSecondary = Color(0xFF2A3042),
    onSecondaryContainer = Color(0xFFDCE2F9),
    onSurface = Color(0xFFE2E2E9),
    onSurfaceVariant = Color(0xFFC5C6D0),
    onTertiary = Color(0xFF412742),
    onTertiaryContainer = Color(0xFFFDD7FA),
    outline = Color(0xFF8F9099),
    outlineVariant = Color(0xFF44464F),
    primary = Color(0xFFB0C6FF),
    primaryContainer = Color(0xFF2F4578),
    scrim = Color(0xFF000000),
    secondary = Color(0xFFC0C6DC),
    secondaryContainer = Color(0xFF404659),
    surface = Color(0xFF121318),
    surfaceBright = Color(0xFF38393F),
    surfaceContainer = Color(0xFF1E1F25),
    surfaceContainerHigh = Color(0xFF282A2F),
    surfaceContainerHighest = Color(0xFF33343A),
    surfaceContainerLow = Color(0xFF1A1B20),
    surfaceContainerLowest = Color(0xFF0C0E13),
    surfaceDim = Color(0xFF121318),
    surfaceTint = Color(0xFFB0C6FF),
    surfaceVariant = Color(0xFF44464F),
    tertiary = Color(0xFFE0BBDD),
    tertiaryContainer = Color(0xFF593D59),
)
