package com.hosungna.pinrange

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Sunlight-readable Masters Emerald & Gold HUD palette (always dark, high contrast):
 * deep emerald #0D3326 background, #134A38 cards, brushed gold #D8B86A accents,
 * chalk-white #F8F7F2 readouts, red flag #E23B33.
 */
data class Palette(
    val bg: Color,
    val card: Color,
    val cardDeep: Color,
    val gold: Color,
    val goldHi: Color,
    val onGold: Color,
    val chalk: Color,
    val muted: Color,
    val border: Color,
    val flagRed: Color,
    val greenLight: Color,
    val danger: Color
)

val PinPalette = Palette(
    bg = Color(0xFF0D3326),
    card = Color(0xFF134A38),
    cardDeep = Color(0xFF0A2A1F),
    gold = Color(0xFFD8B86A),
    goldHi = Color(0xFFEBD7A2),
    onGold = Color(0xFF1A1408),
    chalk = Color(0xFFF8F7F2),
    muted = Color(0xFFA9C2B6),
    border = Color(0xFF1F5C48),
    flagRed = Color(0xFFE23B33),
    greenLight = Color(0xFF57C08F),
    danger = Color(0xFFE0524A)
)

val LocalPalette = staticCompositionLocalOf { PinPalette }

@Composable
fun PinRangeTheme(content: @Composable () -> Unit) {
    val p = PinPalette
    val scheme = darkColorScheme(
        primary = p.gold, onPrimary = p.onGold, secondary = p.gold, onSecondary = p.onGold,
        background = p.bg, onBackground = p.chalk, surface = p.card, onSurface = p.chalk,
        surfaceVariant = p.card, onSurfaceVariant = p.muted, outline = p.border, error = p.danger
    )
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
