package com.mkread.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * MKread v2.0 Material 3 Design System (Warm Xuan Paper Light & Pine Ink Night Dark).
 * Every color role is explicitly assigned to prevent Material baseline purple fallback.
 */
val MkLightColorScheme = lightColorScheme(
    primary = Color(0xFF215846),
    onPrimary = Color(0xFFFAFAF6),
    primaryContainer = Color(0xFFD6EAE1),
    onPrimaryContainer = Color(0xFF0F3528),
    secondary = Color(0xFF8C4F24),
    onSecondary = Color(0xFFFFFBF7),
    secondaryContainer = Color(0xFFF6E3D2),
    onSecondaryContainer = Color(0xFF4C260C),
    tertiary = Color(0xFF4B6359),
    onTertiary = Color(0xFFF8FAF9),
    tertiaryContainer = Color(0xFFDCE5E0),
    onTertiaryContainer = Color(0xFF21332C),
    background = Color(0xFFF7F4EC),
    onBackground = Color(0xFF1C211E),
    surface = Color(0xFFF7F4EC),
    onSurface = Color(0xFF1C211E),
    surfaceVariant = Color(0xFFECE7DB),
    onSurfaceVariant = Color(0xFF59615C),
    surfaceDim = Color(0xFFEAE5D8),
    surfaceContainerLowest = Color(0xFFFFFEFA),
    surfaceContainerLow = Color(0xFFF3EFE5),
    surfaceContainer = Color(0xFFECE7DB),
    surfaceContainerHigh = Color(0xFFE4DFD1),
    surfaceContainerHighest = Color(0xFFDBD5C5),
    outline = Color(0xFF848C86),
    outlineVariant = Color(0xFFDED8CA),
    error = Color(0xFFB83B33),
    onError = Color(0xFFFFF9F8),
    errorContainer = Color(0xFFFBE4E1),
    onErrorContainer = Color(0xFF661914),
    scrim = Color(0xFF121614),
)

val MkDarkColorScheme = darkColorScheme(
    primary = Color(0xFF8ED3B8),
    onPrimary = Color(0xFF0A291F),
    primaryContainer = Color(0xFF1B4336),
    onPrimaryContainer = Color(0xFFC6EFE0),
    secondary = Color(0xFFDFA476),
    onSecondary = Color(0xFF3E1D07),
    secondaryContainer = Color(0xFF4E2B14),
    onSecondaryContainer = Color(0xFFFADBC2),
    tertiary = Color(0xFFA4B8AF),
    onTertiary = Color(0xFF1B2B24),
    tertiaryContainer = Color(0xFF2B3B34),
    onTertiaryContainer = Color(0xFFD5E5DE),
    background = Color(0xFF101412),
    onBackground = Color(0xFFE8EBE7),
    surface = Color(0xFF101412),
    onSurface = Color(0xFFE8EBE7),
    surfaceVariant = Color(0xFF1C221F),
    onSurfaceVariant = Color(0xFFA5AFA9),
    surfaceDim = Color(0xFF0B0E0C),
    surfaceContainerLowest = Color(0xFF161B18),
    surfaceContainerLow = Color(0xFF1C221F),
    surfaceContainer = Color(0xFF242B27),
    surfaceContainerHigh = Color(0xFF28302C),
    surfaceContainerHighest = Color(0xFF2E3732),
    outline = Color(0xFF6B756F),
    outlineVariant = Color(0xFF28302C),
    error = Color(0xFFF08A82),
    onError = Color(0xFF4F110D),
    errorContainer = Color(0xFF591D19),
    onErrorContainer = Color(0xFFFFDAD6),
    scrim = Color(0xFF000000),
)

@Immutable
data class MkExtendedColors(
    val onSurfaceMuted: Color,
    val success: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val ttsSentenceHighlight: Color,
    val brandEmblemBg: Color,
    val brandEmblemPage: Color,
    val brandEmblemRibbon: Color,
)

val MkLightExtendedColors = MkExtendedColors(
    onSurfaceMuted = Color(0xFF838B85),
    success = Color(0xFF236D4B),
    successContainer = Color(0xFFD9EFE3),
    onSuccessContainer = Color(0xFF0F3528),
    warning = Color(0xFF9F6214),
    warningContainer = Color(0xFFF8E9CE),
    onWarningContainer = Color(0xFF4F3006),
    ttsSentenceHighlight = Color(0xFFE2F0E8),
    brandEmblemBg = Color(0xFF215846),
    brandEmblemPage = Color(0xFFFAF7EE),
    brandEmblemRibbon = Color(0xFFB56A39),
)

val MkDarkExtendedColors = MkExtendedColors(
    onSurfaceMuted = Color(0xFF727C76),
    success = Color(0xFF7AD0A4),
    successContainer = Color(0xFF163B29),
    onSuccessContainer = Color(0xFFC6EFE0),
    warning = Color(0xFFE6B86A),
    warningContainer = Color(0xFF442E0B),
    onWarningContainer = Color(0xFFFCE2B4),
    ttsSentenceHighlight = Color(0xFF1C362C),
    brandEmblemBg = Color(0xFF1E4C3D),
    brandEmblemPage = Color(0xFFEAECE6),
    brandEmblemRibbon = Color(0xFFDFA476),
)

val LocalMkExtendedColors = staticCompositionLocalOf { MkLightExtendedColors }

object MkSpacing {
    val Xxs = 4.dp
    val Xs = 8.dp
    val Sm = 12.dp
    val Md = 16.dp
    val Lg = 20.dp
    val Xl = 24.dp
    val Xxl = 32.dp
}

object MkRadius {
    val Xs = 6.dp
    val Sm = 10.dp
    val Md = 14.dp
    val Lg = 18.dp
    val Xl = 24.dp
    val Full = 999.dp
}

val MkShapes = Shapes(
    extraSmall = RoundedCornerShape(MkRadius.Xs),
    small = RoundedCornerShape(MkRadius.Sm),
    medium = RoundedCornerShape(MkRadius.Md),
    large = RoundedCornerShape(MkRadius.Lg),
    extraLarge = RoundedCornerShape(MkRadius.Xl),
)

val MkTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.2).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.1).sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 23.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 23.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 21.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 18.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 15.sp,
    ),
)

object MkTheme {
    val extended: MkExtendedColors
        @Composable
        @ReadOnlyComposable
        get() = LocalMkExtendedColors.current

    val tabularNumbers = TextStyle(fontFeatureSettings = "tnum")
    val literaryTitle = TextStyle(fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold)
}

@Composable
fun MkreadTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) MkDarkColorScheme else MkLightColorScheme
    val extendedColors = if (darkTheme) MkDarkExtendedColors else MkLightExtendedColors
    CompositionLocalProvider(LocalMkExtendedColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = MkTypography,
            shapes = MkShapes,
            content = content,
        )
    }
}
