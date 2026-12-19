package app.openradio.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private fun Long.c() = Color(this)

@Immutable
data class NeumorphicStyle(
    val isDark: Boolean,
    val isFlatHighContrast: Boolean,
    val lightShadow: Color,
    val darkShadow: Color,
    val raisedTopLeft: Color,
    val raisedBottomRight: Color,
    val insetTopLeft: Color,
    val insetBottomRight: Color,
    val bevelLight: Color,
    val bevelDark: Color,
)

val LocalNeumorphicStyle = staticCompositionLocalOf {
    NeumorphicStyle(
        isDark = true,
        isFlatHighContrast = false,
        lightShadow = Color(0xFF282D3B),
        darkShadow = Color(0xFF07080B),
        raisedTopLeft = Color(0xFF202533),
        raisedBottomRight = Color(0xFF161922),
        insetTopLeft = Color(0xFF0C0E13),
        insetBottomRight = Color(0xFF171B24),
        bevelLight = Color(0xFF343B4E),
        bevelDark = Color(0xFF12151D),
    )
}

fun buildNeumorphicStyle(dark: Boolean, style: DarkStyle): NeumorphicStyle = when {
    !dark -> NeumorphicStyle(
        isDark = false,
        isFlatHighContrast = false,
        lightShadow = Color(0xFFFFFFFF),
        darkShadow = Color(0xFFC9D4E4),
        raisedTopLeft = Color(0xFFFFFFFF),
        raisedBottomRight = Color(0xFFF3F6FB),
        insetTopLeft = Color(0xFFE7EDF6),
        insetBottomRight = Color(0xFFF7FAFE),
        bevelLight = Color(0xFFFFFFFF),
        bevelDark = Color(0xFFD2DCEB),
    )
    style == DarkStyle.TrueBlack -> NeumorphicStyle(
        isDark = true,
        isFlatHighContrast = true,
        lightShadow = Color.Transparent,
        darkShadow = Color.Transparent,
        raisedTopLeft = Color(0xFF0E1014),
        raisedBottomRight = Color(0xFF0E1014),
        insetTopLeft = Color(0xFF060709),
        insetBottomRight = Color(0xFF060709),
        bevelLight = Color(0xFF3A3F4B),
        bevelDark = Color(0xFF3A3F4B),
    )
    else -> NeumorphicStyle(
        isDark = true,
        isFlatHighContrast = false,
        lightShadow = Color(0xFF282D3B),
        darkShadow = Color(0xFF07080B),
        raisedTopLeft = Color(0xFF202533),
        raisedBottomRight = Color(0xFF161922),
        insetTopLeft = Color(0xFF0C0E13),
        insetBottomRight = Color(0xFF171B24),
        bevelLight = Color(0xFF343B4E),
        bevelDark = Color(0xFF12151D),
    )
}

fun buildColorScheme(accent: Accent, dark: Boolean, style: DarkStyle): ColorScheme {
    val s = when {
        !dark -> Surfaces.PaperWhite
        style == DarkStyle.TrueBlack -> Surfaces.TrueBlack
        else -> Surfaces.Obsidian
    }
    val primary = if (dark) accent.dark else accent.light
    val onPrimary = ColorMath.onColor(primary)
    val container = ColorMath.blend(primary, s.surface, if (dark) 0.20 else 0.14)
    val secondarySurface = if (dark) 0xFF9EA6BA else 0xFF4F586C
    val errorColor = if (dark) 0xFFFF8A80 else 0xFFB3261E
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = primary.c(), onPrimary = onPrimary.c(),
        primaryContainer = container.c(), onPrimaryContainer = s.onSurface.c(),
        secondary = secondarySurface.c(), onSecondary = ColorMath.onColor(secondarySurface).c(),
        secondaryContainer = s.containerHigh.c(), onSecondaryContainer = s.onSurface.c(),
        tertiary = primary.c(), onTertiary = onPrimary.c(),
        background = s.background.c(), onBackground = s.onSurface.c(),
        surface = s.surface.c(), onSurface = s.onSurface.c(),
        surfaceVariant = s.container.c(), onSurfaceVariant = s.onSurfaceVariant.c(),
        surfaceContainerLowest = s.background.c(), surfaceContainerLow = s.surface.c(),
        surfaceContainer = s.container.c(), surfaceContainerHigh = s.containerHigh.c(),
        surfaceContainerHighest = s.containerHigh.c(),
        outline = s.outline.c(), outlineVariant = s.outlineVariant.c(),
        error = errorColor.c(), onError = ColorMath.onColor(errorColor).c(),
    )
}

/**
 * Hi-Fi tactile elevated surface with a subtle vertical tonal gradient and crisp 1px top-edge
 * specular hairline (or flat crisp outline in High-Contrast OLED mode).
 */
@Composable
fun Modifier.neuRaised(
    shape: CornerBasedShape = RoundedCornerShape(20.dp),
    elevation: Dp = 5.dp,
    accentGlow: Color? = null,
    borderWidth: Dp = 1.dp,
): Modifier {
    val style = LocalNeumorphicStyle.current
    if (style.isFlatHighContrast) {
        return clip(shape)
            .background(style.raisedTopLeft, shape)
            .border(borderWidth, accentGlow ?: style.bevelLight, shape)
    }
    val fillBrush = if (elevation >= 4.dp) {
        Brush.verticalGradient(listOf(style.raisedTopLeft, style.raisedBottomRight))
    } else {
        Brush.verticalGradient(listOf(style.raisedBottomRight, style.raisedBottomRight))
    }
    val edgeBrush = when {
        accentGlow != null -> Brush.verticalGradient(
            listOf(accentGlow.copy(alpha = 0.55f), accentGlow.copy(alpha = 0.18f)),
        )
        style.isDark -> Brush.verticalGradient(
            listOf(Color.White.copy(alpha = 0.11f), Color.White.copy(alpha = 0.02f)),
        )
        else -> Brush.verticalGradient(
            listOf(Color.White.copy(alpha = 0.90f), style.bevelDark.copy(alpha = 0.55f)),
        )
    }
    return clip(shape)
        .background(fillBrush, shape)
        .border(borderWidth, edgeBrush, shape)
}

/** Low-emphasis recessed surface for search inputs, active tracks, and grouped controls. */
@Composable
fun Modifier.neuInset(
    shape: CornerBasedShape = RoundedCornerShape(22.dp),
    depth: Dp = 4.dp,
    accentBorder: Color? = null,
): Modifier {
    val style = LocalNeumorphicStyle.current
    val color = if (depth >= 4.dp) style.insetTopLeft else style.insetBottomRight
    val surface = clip(shape).background(color, shape)
    return when {
        style.isFlatHighContrast -> surface.border(1.dp, accentBorder ?: style.bevelLight, shape)
        accentBorder != null -> surface.border(1.dp, accentBorder.copy(alpha = 0.52f), shape)
        style.isDark -> surface.border(
            1.dp,
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.04f), Color.White.copy(alpha = 0.08f))),
            shape,
        )
        else -> surface.border(1.dp, style.bevelDark.copy(alpha = 0.55f), shape)
    }
}

/**
 * Translucent dark-glass / frosted light capsule for floating bottom dock, mini player, and pills.
 */
@Composable
fun Modifier.glassSurface(
    shape: CornerBasedShape = RoundedCornerShape(28.dp),
    tint: Color? = null,
    borderTint: Color? = null,
): Modifier {
    val style = LocalNeumorphicStyle.current
    if (style.isFlatHighContrast) {
        return clip(shape)
            .background(if (tint != null) Color(0xFF0B0D11) else Color(0xFF0E1014), shape)
            .then(if (tint != null) Modifier.background(tint.copy(alpha = 0.16f), shape) else Modifier)
            .border(1.dp, borderTint ?: style.bevelLight, shape)
    }
    val baseBg = if (style.isDark) Color(0xEE181B24) else Color(0xF5FFFFFF)
    val borderBrush = when {
        borderTint != null -> Brush.verticalGradient(
            listOf(borderTint.copy(alpha = 0.55f), borderTint.copy(alpha = 0.15f)),
        )
        style.isDark -> Brush.verticalGradient(
            listOf(Color.White.copy(alpha = 0.14f), Color.White.copy(alpha = 0.04f)),
        )
        else -> Brush.verticalGradient(
            listOf(Color.White, style.bevelDark.copy(alpha = 0.65f)),
        )
    }
    return clip(shape)
        .background(baseBg, shape)
        .then(
            if (tint != null) {
                Modifier.background(
                    Brush.horizontalGradient(
                        listOf(
                            tint.copy(alpha = if (style.isDark) 0.24f else 0.14f),
                            tint.copy(alpha = if (style.isDark) 0.10f else 0.05f),
                        ),
                    ),
                    shape,
                )
            } else {
                Modifier
            },
        )
        .border(1.dp, borderBrush, shape)
}

/** Tabular-numeral helper for timers, bitrates, and playback timestamps. */
fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

private val base = Typography()
private val AppTypography = base.copy(
    displaySmall = TextStyle(
        fontSize = 36.sp,
        lineHeight = 42.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.8).sp,
    ),
    headlineMedium = base.headlineMedium.copy(
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.5).sp,
    ),
    headlineSmall = base.headlineSmall.copy(
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.3).sp,
    ),
    titleLarge = base.titleLarge.copy(
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.3).sp,
    ),
    titleMedium = base.titleMedium.copy(
        fontWeight = FontWeight.SemiBold,
        letterSpacing = (-0.1).sp,
    ),
    titleSmall = base.titleSmall.copy(
        fontWeight = FontWeight.SemiBold,
    ),
    labelLarge = base.labelLarge.copy(
        fontWeight = FontWeight.Medium,
        letterSpacing = 0.sp,
    ),
)

@Composable
fun NipperFmTheme(prefs: AppearancePrefs, content: @Composable () -> Unit) {
    val dark = when (prefs.themeMode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Dark -> true
        ThemeMode.Light -> false
    }
    val neuStyle = buildNeumorphicStyle(dark, prefs.darkStyle)
    CompositionLocalProvider(LocalNeumorphicStyle provides neuStyle) {
        MaterialTheme(
            colorScheme = buildColorScheme(prefs.accent, dark, prefs.darkStyle),
            typography = AppTypography,
            content = content,
        )
    }
}
