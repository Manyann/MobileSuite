package com.oscillopro.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Scheme = darkColorScheme(
    primary = Color(0xFF39FF88),
    onPrimary = Color(0xFF00210E),
    secondary = Color(0xFF3BD8FF),
    tertiary = Color(0xFFFFD83B),
    background = Color(0xFF0A0F0C),
    surface = Color(0xFF0F1512),
    surfaceVariant = Color(0xFF18221C),
    onSurfaceVariant = Color(0xFF9DB5A6),
    outlineVariant = Color(0xFF26352C),
)

@Composable
fun OscilloTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, content = content)
}
