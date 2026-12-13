package fr.obole.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// Couleurs d'Obole v1 : fond sombre, or pour l'accent, vert pour « complet ».
val Gold = Color(0xFFD4AF37)
val GoldText = Color(0xFF1A1400)
val Complete = Color(0xFF57AB5A)
private val Background = Color(0xFF121212)
private val Surface = Color(0xFF1E1E1E)
private val Surface2 = Color(0xFF2A2A2A)
private val Muted = Color(0xFFA0A0A0)

private val Colors = darkColorScheme(
    primary = Gold,
    onPrimary = GoldText,
    secondary = Gold,
    onSecondary = GoldText,
    background = Background,
    surface = Surface,
    surfaceContainer = Surface,
    surfaceVariant = Surface2,
    onSurfaceVariant = Muted,
    secondaryContainer = Surface2,
    onSecondaryContainer = Gold,
)

/** Thème unique, sombre et or (une collection de pièces se regarde mieux sur fond sombre). */
@Composable
fun OboleTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Colors, content = content)
}
