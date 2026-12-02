package com.aragao.vab.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.aragao.vab.R

@Immutable
data class VabColors(
    val isDark: Boolean,
    val canvasBg: Color,
    val cardSurface: Color,
    val mutedSurface: Color,
    val warmSand: Color,
    val terminalBg: Color,
    val terminalBorder: Color,
    val terminalText: Color,
    val ruleBorder: Color,
    val inkPrimary: Color,
    val inkMuted: Color,
    val deepCyan: Color,
    val deepCyanSoft: Color,
    val deepCyanText: Color,
    val clayOrange: Color,
    val clayOrangeSoft: Color,
    val clayOrangeBorder: Color,
    val clayOrangeText: Color,
    val alertCrimson: Color,
    val alertCrimsonSoft: Color,
    val iconTint: Color?,
    val prio1Tint: Color?,
    val prio2Tint: Color?,
    val prio3Tint: Color?
)

val DarkPetrolColors = VabColors(
    isDark = true,
    canvasBg = Color(0xFF0A0B0E),
    cardSurface = Color(0xFF131419),
    mutedSurface = Color(0xFF1B1D24),
    warmSand = Color(0xFF242731),
    terminalBg = Color(0xFF0E1014),
    terminalBorder = Color(0xFF282C38),
    terminalText = Color(0xFFF4F5F8),
    ruleBorder = Color(0xFF242731),
    inkPrimary = Color(0xFFF4F5F8),
    inkMuted = Color(0xFF8E93A2),
    deepCyan = Color(0xFF272A35),
    deepCyanSoft = Color(0xFF1D202A),
    deepCyanText = Color(0xFFCBD0DC),
    clayOrange = Color(0xFFF08A4B),
    clayOrangeSoft = Color(0xFF271B14),
    clayOrangeBorder = Color(0xFF3E2E24),
    clayOrangeText = Color(0xFFFDBA74),
    alertCrimson = Color(0xFFF43F5E),
    alertCrimsonSoft = Color(0xFF2A141A),
    iconTint = Color(0xFFF4F5F8),
    prio1Tint = Color(0xFFFB7185),
    prio2Tint = Color(0xFFFBBF24),
    prio3Tint = Color(0xFF94A3B8)
)

val LightMistColors = VabColors(
    isDark = false,
    canvasBg = Color(0xFFF1EFE6),
    cardSurface = Color(0xFFF9F7F0),
    mutedSurface = Color(0xFFE2E6DC),
    warmSand = Color(0xFFDDD6C2),
    terminalBg = Color(0xFF14262B),
    terminalBorder = Color(0xFF2B7A88),
    terminalText = Color(0xFFF1EFE6),
    ruleBorder = Color(0xFFCDD0C2),
    inkPrimary = Color(0xFF1A2E33),
    inkMuted = Color(0xFF546668),
    deepCyan = Color(0xFF2B7A88),
    deepCyanSoft = Color(0xFFDFECEA),
    deepCyanText = Color(0xFF1A4E57),
    clayOrange = Color(0xFFC87A53),
    clayOrangeSoft = Color(0xFFF3E3D3),
    clayOrangeBorder = Color(0xFFDFC2A8),
    clayOrangeText = Color(0xFF7D492D),
    alertCrimson = Color(0xFFB84A39),
    alertCrimsonSoft = Color(0xFFF5DDD6),
    iconTint = null,
    prio1Tint = Color(0xFFB83B2E),
    prio2Tint = Color(0xFFB4631E),
    prio3Tint = Color(0xFF475C60)
)

private val LocalVabColors = staticCompositionLocalOf { LightMistColors }

object VabPalette {
    val DeepCyan = Color(0xFF174550)
    val ClayOrange = Color(0xFFE07A4B)
    val MistPaper = Color(0xFFF1EFE6)
    val CreamCard = Color(0xFFF9F7F0)
    val SageStage = Color(0xFFE2E6DC)
    val WarmSand = Color(0xFFDDD6C2)
    val RuleBorder = Color(0xFFCDD0C2)
    val PetrolNight = Color(0xFF0A0D10)
    val InkMuted = Color(0xFF96A0AA)
    val AlertCrimson = Color(0xFFB84A39)

    val CanvasBg = Color(0xFF0A0D10)
    val CardSurface = Color(0xFF12161B)
    val MutedSurface = Color(0xFF1A2026)
    val CardBorder = Color(0xFF252D36)
    val InkPrimary = Color(0xFFF2F0EA)
    val InkSecondary = Color(0xFF96A0AA)
    val Terracotta = DeepCyan
    val TerracottaSoft = Color(0xFF10282F)
    val JiraBlue = ClayOrange
    val JiraBlueSoft = Color(0xFF291811)
    val P1Red = Color(0xFFE06553)
    val P1RedSoft = Color(0xFF331816)
}

object VabFonts {
    val Syne = FontFamily(
        Font(R.font.syne_semibold, FontWeight.SemiBold),
        Font(R.font.syne_bold, FontWeight.Bold),
        Font(R.font.syne_extrabold, FontWeight.ExtraBold)
    )

    val InstrumentSerif = FontFamily(
        Font(R.font.instrument_serif_regular, FontWeight.Normal)
    )

    val IbmPlexMono = FontFamily(
        Font(R.font.ibm_plex_mono_regular, FontWeight.Normal),
        Font(R.font.ibm_plex_mono_semibold, FontWeight.SemiBold),
        Font(R.font.ibm_plex_mono_bold, FontWeight.Bold)
    )
}

val VabTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = VabFonts.Syne,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 22.sp,
        letterSpacing = (-0.5).sp
    ),
    titleLarge = TextStyle(
        fontFamily = VabFonts.Syne,
        fontWeight = FontWeight.Bold,
        fontSize = 19.sp,
        letterSpacing = (-0.3).sp
    ),
    titleMedium = TextStyle(
        fontFamily = VabFonts.Syne,
        fontWeight = FontWeight.Bold,
        fontSize = 16.sp,
        letterSpacing = (-0.2).sp
    ),
    titleSmall = TextStyle(
        fontFamily = VabFonts.Syne,
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = VabFonts.Syne,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = VabFonts.IbmPlexMono,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 19.sp
    ),
    bodySmall = TextStyle(
        fontFamily = VabFonts.IbmPlexMono,
        fontWeight = FontWeight.Normal,
        fontSize = 11.5.sp,
        lineHeight = 16.sp
    ),
    labelLarge = TextStyle(
        fontFamily = VabFonts.IbmPlexMono,
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp
    ),
    labelMedium = TextStyle(
        fontFamily = VabFonts.IbmPlexMono,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.5.sp
    ),
    labelSmall = TextStyle(
        fontFamily = VabFonts.IbmPlexMono,
        fontWeight = FontWeight.SemiBold,
        fontSize = 10.5.sp
    )
)

private val VabBrandDarkColorScheme = darkColorScheme(
    primary = Color(0xFFF08A4B),
    onPrimary = Color(0xFF0A0B0E),
    primaryContainer = Color(0xFF271B14),
    onPrimaryContainer = Color(0xFFFDBA74),
    secondary = Color(0xFF2C303D),
    onSecondary = Color(0xFFF4F5F8),
    secondaryContainer = Color(0xFF1D202A),
    onSecondaryContainer = Color(0xFFCBD0DC),
    background = Color(0xFF0A0B0E),
    onBackground = Color(0xFFF4F5F8),
    surface = Color(0xFF131419),
    onSurface = Color(0xFFF4F5F8),
    surfaceVariant = Color(0xFF1B1D24),
    onSurfaceVariant = Color(0xFF8E93A2),
    outline = Color(0xFF242731),
    outlineVariant = Color(0xFF242731),
    error = Color(0xFFF43F5E),
    onError = Color.White,
    errorContainer = Color(0xFF2A141A),
    onErrorContainer = Color(0xFFFECDD3)
)

private val VabBrandLightColorScheme = lightColorScheme(
    primary = Color(0xFF2B7A88),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDFECEA),
    onPrimaryContainer = Color(0xFF1A4E57),
    secondary = Color(0xFFC87A53),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFF3E3D3),
    onSecondaryContainer = Color(0xFF7D492D),
    background = Color(0xFFF1EFE6),
    onBackground = Color(0xFF1A2E33),
    surface = Color(0xFFF9F7F0),
    onSurface = Color(0xFF1A2E33),
    surfaceVariant = Color(0xFFE2E6DC),
    onSurfaceVariant = Color(0xFF546668),
    outline = Color(0xFFCDD0C2),
    outlineVariant = Color(0xFFCDD0C2),
    error = Color(0xFFB84A39),
    onError = Color.White,
    errorContainer = Color(0xFFF5DDD6),
    onErrorContainer = Color(0xFF5E1D12)
)

object VabTheme {
    val colors: VabColors
        @Composable get() = LocalVabColors.current
}

@Composable
fun VabTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    val colors = if (darkTheme) DarkPetrolColors else LightMistColors
    val scheme = if (darkTheme) VabBrandDarkColorScheme else VabBrandLightColorScheme
    CompositionLocalProvider(LocalVabColors provides colors) {
        MaterialTheme(
            colorScheme = scheme,
            typography = VabTypography,
            content = content
        )
    }
}
