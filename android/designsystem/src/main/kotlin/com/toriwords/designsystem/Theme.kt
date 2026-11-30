package com.toriwords.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** The fixed ToriWords palette (ui.md §7.2), the same as iOS. No dynamic colour. */
@Immutable
data class ToriColors(
    val accent: Color,
    val background: Color,
    val surface: Color,
    val text: Color,
    val textSecondary: Color,
    val border: Color,
    val danger: Color,
    val success: Color,
    val tip: Color,
    val infoFill: Color,
    val successFill: Color,
    val warningFill: Color,
    val neutralFill: Color,
) {
    companion object {
        val Light = ToriColors(
            accent = Color(0xFF12875A), background = Color(0xFFF2F2F7), surface = Color.White, text = Color.Black,
            textSecondary = Color(0xFF6C6C70), border = Color(0xFFC6C6C8), danger = Color(0xFFFF3B30), success = Color(0xFF34C759),
            tip = Color(0xFFFFF4D6), infoFill = Color(0xFFD5EEE2), successFill = Color(0xFFD8F5DF), warningFill = Color(0xFFFFF0D1),
            neutralFill = Color(0xFFE5E5EA),
        )
        val Dark = ToriColors(
            accent = Color(0xFF2FBF7F), background = Color.Black, surface = Color(0xFF1C1C1E), text = Color.White,
            textSecondary = Color(0xFF98989F), border = Color(0xFF38383A), danger = Color(0xFFFF453A), success = Color(0xFF30D158),
            tip = Color(0xFF3A3220), infoFill = Color(0xFF0C3324), successFill = Color(0xFF0F3A1C), warningFill = Color(0xFF3D2E0A),
            neutralFill = Color(0xFF2C2C2E),
        )
    }
}

val LocalToriColors = staticCompositionLocalOf { ToriColors.Light }

/** Shapes (ui.md §7.3): chips 8, list cells and banners 12, cards 16, dialogs and sheets 28. */
private val toriShapes = Shapes(
    small = RoundedCornerShape(8.dp),
    medium = RoundedCornerShape(12.dp),
    large = RoundedCornerShape(16.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun ToriTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val c = if (dark) ToriColors.Dark else ToriColors.Light
    val base = if (dark) darkColorScheme() else lightColorScheme()
    // M3 roles mapped onto the palette tokens; snackbars keep the derived inverse surface.
    val scheme = base.copy(
        primary = c.accent, onPrimary = if (dark) Color.Black else Color.White,
        background = c.background, onBackground = c.text,
        surface = c.surface, onSurface = c.text, onSurfaceVariant = c.textSecondary,
        surfaceContainerLowest = c.surface, surfaceContainerLow = c.surface, surfaceContainer = c.surface,
        surfaceContainerHigh = c.surface, surfaceContainerHighest = c.surface,
        outline = c.border, outlineVariant = c.border, error = c.danger,
        inverseSurface = c.text, inverseOnSurface = c.background,
    )
    CompositionLocalProvider(LocalToriColors provides c) {
        MaterialTheme(colorScheme = scheme, shapes = toriShapes, content = content)
    }
}
