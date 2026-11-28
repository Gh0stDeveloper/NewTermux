package com.ghostnex.compose

import android.content.Context
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.ghostnex.features.NewTermuxTheme

/**
 * Shared Jetpack Compose theme for the migrated GhostNex Termux screens.
 *
 * The app is a dark, terminal-first experience, so this is a fixed dark
 * Material 3 scheme whose primary/secondary accent is pulled live from the
 * user's chosen accent color ([NewTermuxTheme.getAccentColor]) — keeping the
 * Compose screens visually consistent with the rest of the (View-based) UI.
 *
 * v2 polish: rounded shapes everywhere (28dp dialogs, 20dp cards, 16dp
 * fields) and explicit layered surface-container colors so grouped settings
 * cards read as raised MIUIX-style panels on the dark background. The accent
 * itself still comes from the user's preference; nothing here changes any
 * preference key or how the accent is applied.
 */
@Composable
fun NewTermuxComposeTheme(
    context: Context,
    content: @Composable () -> Unit,
) {
    val accent = Color(NewTermuxTheme.getAccentColor(context))
    val colorScheme = darkColorScheme(
        primary = accent,
        onPrimary = Color.Black,
        primaryContainer = accent.copy(alpha = 0.24f),
        onPrimaryContainer = Color(0xFFECECEC),
        secondary = accent,
        onSecondary = Color.Black,
        background = Color(0xFF121212),
        onBackground = Color(0xFFECECEC),
        surface = Color(0xFF1E1E1E),
        onSurface = Color(0xFFECECEC),
        surfaceVariant = Color(0xFF2A2A2A),
        onSurfaceVariant = Color(0xFFB6B6B6),
        surfaceContainerLowest = Color(0xFF0D0D0D),
        surfaceContainerLow = Color(0xFF171717),
        surfaceContainer = Color(0xFF232323),
        surfaceContainerHigh = Color(0xFF2B2B2B),
        surfaceContainerHighest = Color(0xFF353535),
        outline = Color(0xFF444444),
        error = Color(0xFFCF6679),
        onError = Color.Black,
    )
    val shapes = Shapes(
        extraSmall = RoundedCornerShape(8.dp),
        small = RoundedCornerShape(12.dp),
        medium = RoundedCornerShape(16.dp),
        large = RoundedCornerShape(20.dp),
        extraLarge = RoundedCornerShape(28.dp),
    )
    MaterialTheme(
        colorScheme = colorScheme,
        shapes = shapes,
        content = content,
    )
}
