package com.navimusic.ytm

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object Palette {
    val bg = Color(0xFF030303)
    val surface = Color(0xFF1D1D1D)
    val raised = Color(0xFF2A2A2A)
    val text = Color(0xFFFFFFFF)
    val dim = Color(0xFFAAAAAA)
    val faint = Color(0xFF717171)
    val accent = Color(0xFFFF0033)
}

@Composable
fun NaviTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Color.White,
            onPrimary = Color.Black,
            secondary = Palette.accent,
            background = Palette.bg,
            onBackground = Palette.text,
            surface = Palette.bg,
            onSurface = Palette.text,
            surfaceVariant = Palette.surface,
            onSurfaceVariant = Palette.dim,
            surfaceContainer = Palette.surface,
            secondaryContainer = Palette.raised,
            onSecondaryContainer = Palette.text,
        ),
        content = content,
    )
}
