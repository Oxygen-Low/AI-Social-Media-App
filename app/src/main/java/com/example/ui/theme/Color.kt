package com.example.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

enum class AppThemeOption(
    val displayName: String,
    val tagline: String,
    val isDark: Boolean
) {
    MIDNIGHT("Midnight", "Deep slate & sky blue", isDark = true),
    OBSIDIAN("Obsidian", "True black & ice blue", isDark = true),
    AMETHYST("Amethyst", "Deep plum & lavender", isDark = true),
    EVERGREEN("Evergreen", "Forest green & mint", isDark = true),
    CLEAN_DAYLIGHT("Clean Daylight", "Cool sky blue & cobalt", isDark = false),
    WARM_CREAM("Warm Cream", "Toasted parchment & clay", isDark = false),
    SAGE_MIST("Sage Mist", "Botanical sage & pine", isDark = false),
    SOFT_DUSK("Soft Dusk", "Twilight lavender & iris", isDark = false)
}

@Immutable
data class AiSocialMediaExtendedColors(
    val cardBorder: Color,
    val subtleSurface: Color,
    val likeActive: Color,
    val repostActive: Color,
    val aiBadgeBg: Color,
    val aiBadgeText: Color,
    val shimmerBase: Color,
    val shimmerHighlight: Color,
    val swatchPrimary: Color,
    val swatchCanvas: Color
)

data class AiSocialMediaThemePalette(
    val colorScheme: ColorScheme,
    val extended: AiSocialMediaExtendedColors
)

val MidnightPalette = AiSocialMediaThemePalette(
    colorScheme = darkColorScheme(
        primary = Color(0xFF60A5FA),
        onPrimary = Color(0xFF061B36),
        primaryContainer = Color(0xFF1C3B66),
        onPrimaryContainer = Color(0xFFDBEAFE),
        secondary = Color(0xFF94A3B8),
        onSecondary = Color(0xFF0F172A),
        secondaryContainer = Color(0xFF233046),
        onSecondaryContainer = Color(0xFFE2E8F0),
        tertiary = Color(0xFF38BDF8),
        onTertiary = Color(0xFF082F49),
        background = Color(0xFF0E131D),
        onBackground = Color(0xFFF1F5F9),
        surface = Color(0xFF172030),
        onSurface = Color(0xFFF1F5F9),
        surfaceVariant = Color(0xFF212D42),
        onSurfaceVariant = Color(0xFF9FB0C7),
        surfaceContainerLowest = Color(0xFF0B1018),
        surfaceContainerLow = Color(0xFF131B29),
        surfaceContainer = Color(0xFF172030),
        surfaceContainerHigh = Color(0xFF1E293D),
        surfaceContainerHighest = Color(0xFF26334A),
        outline = Color(0xFF33435E),
        outlineVariant = Color(0xFF243248),
        error = Color(0xFFF87171),
        onError = Color(0xFF450A0A),
        errorContainer = Color(0xFF521B24),
        onErrorContainer = Color(0xFFFECACA)
    ),
    extended = AiSocialMediaExtendedColors(
        cardBorder = Color(0xFF2B3A54),
        subtleSurface = Color(0xFF1C273A),
        likeActive = Color(0xFFFB7185),
        repostActive = Color(0xFF34D399),
        aiBadgeBg = Color(0xFF1B3357),
        aiBadgeText = Color(0xFF93C5FD),
        shimmerBase = Color(0xFF1D283B),
        shimmerHighlight = Color(0xFF2A3952),
        swatchPrimary = Color(0xFF60A5FA),
        swatchCanvas = Color(0xFF0E131D)
    )
)

val ObsidianPalette = AiSocialMediaThemePalette(
    colorScheme = darkColorScheme(
        primary = Color(0xFF97DEFF),
        onPrimary = Color(0xFF003448),
        primaryContainer = Color(0xFF123C50),
        onPrimaryContainer = Color(0xFFD3F2FF),
        secondary = Color(0xFFB8C7CF),
        onSecondary = Color(0xFF19252B),
        secondaryContainer = Color(0xFF29343A),
        onSecondaryContainer = Color(0xFFE2EDF2),
        tertiary = Color(0xFFA5E9ED),
        onTertiary = Color(0xFF003438),
        background = Color(0xFF000000),
        onBackground = Color(0xFFF5F8FA),
        surface = Color(0xFF101214),
        onSurface = Color(0xFFF5F8FA),
        surfaceVariant = Color(0xFF202428),
        onSurfaceVariant = Color(0xFFBAC5CC),
        surfaceContainerLowest = Color(0xFF000000),
        surfaceContainerLow = Color(0xFF090A0B),
        surfaceContainer = Color(0xFF101214),
        surfaceContainerHigh = Color(0xFF1A1D20),
        surfaceContainerHighest = Color(0xFF25292D),
        outline = Color(0xFF485158),
        outlineVariant = Color(0xFF292F34),
        error = Color(0xFFF87171),
        onError = Color(0xFF450A0A),
        errorContainer = Color(0xFF521B24),
        onErrorContainer = Color(0xFFFECACA)
    ),
    extended = AiSocialMediaExtendedColors(
        cardBorder = Color(0xFF343B40),
        subtleSurface = Color(0xFF171A1D),
        likeActive = Color(0xFFFF8396),
        repostActive = Color(0xFF55E3AE),
        aiBadgeBg = Color(0xFF103141),
        aiBadgeText = Color(0xFFAEE6FF),
        shimmerBase = Color(0xFF191D20),
        shimmerHighlight = Color(0xFF32383D),
        swatchPrimary = Color(0xFF97DEFF),
        swatchCanvas = Color(0xFF000000)
    )
)

val AmethystPalette = AiSocialMediaThemePalette(
    colorScheme = darkColorScheme(
        primary = Color(0xFFD1ACFF),
        onPrimary = Color(0xFF371060),
        primaryContainer = Color(0xFF51316E),
        onPrimaryContainer = Color(0xFFF3E4FF),
        secondary = Color(0xFFD3BFD9),
        onSecondary = Color(0xFF38273D),
        secondaryContainer = Color(0xFF4A354F),
        onSecondaryContainer = Color(0xFFF7E2FA),
        tertiary = Color(0xFFF6ACD4),
        onTertiary = Color(0xFF4B1936),
        background = Color(0xFF170F20),
        onBackground = Color(0xFFF8EEFF),
        surface = Color(0xFF23192F),
        onSurface = Color(0xFFF8EEFF),
        surfaceVariant = Color(0xFF362842),
        onSurfaceVariant = Color(0xFFCDBDD8),
        surfaceContainerLowest = Color(0xFF100B17),
        surfaceContainerLow = Color(0xFF1E1528),
        surfaceContainer = Color(0xFF23192F),
        surfaceContainerHigh = Color(0xFF30233C),
        surfaceContainerHighest = Color(0xFF3D2E4B),
        outline = Color(0xFF61506F),
        outlineVariant = Color(0xFF3A2B47),
        error = Color(0xFFF87171),
        onError = Color(0xFF450A0A),
        errorContainer = Color(0xFF521B24),
        onErrorContainer = Color(0xFFFECACA)
    ),
    extended = AiSocialMediaExtendedColors(
        cardBorder = Color(0xFF493758),
        subtleSurface = Color(0xFF2B2036),
        likeActive = Color(0xFFFF829F),
        repostActive = Color(0xFF65DEBE),
        aiBadgeBg = Color(0xFF44265E),
        aiBadgeText = Color(0xFFE1C1FF),
        shimmerBase = Color(0xFF2C2037),
        shimmerHighlight = Color(0xFF4B395C),
        swatchPrimary = Color(0xFFD1ACFF),
        swatchCanvas = Color(0xFF170F20)
    )
)

val EvergreenPalette = AiSocialMediaThemePalette(
    colorScheme = darkColorScheme(
        primary = Color(0xFF74E5B5),
        onPrimary = Color(0xFF003826),
        primaryContainer = Color(0xFF10503B),
        onPrimaryContainer = Color(0xFFB6FFDA),
        secondary = Color(0xFFB0CEC0),
        onSecondary = Color(0xFF17352A),
        secondaryContainer = Color(0xFF28493B),
        onSecondaryContainer = Color(0xFFD1F1E2),
        tertiary = Color(0xFFEAD18C),
        onTertiary = Color(0xFF3D2F05),
        background = Color(0xFF091711),
        onBackground = Color(0xFFEAF9EF),
        surface = Color(0xFF11251C),
        onSurface = Color(0xFFEAF9EF),
        surfaceVariant = Color(0xFF223B30),
        onSurfaceVariant = Color(0xFFB2CDBF),
        surfaceContainerLowest = Color(0xFF06100B),
        surfaceContainerLow = Color(0xFF0D1E16),
        surfaceContainer = Color(0xFF11251C),
        surfaceContainerHigh = Color(0xFF193126),
        surfaceContainerHighest = Color(0xFF243F33),
        outline = Color(0xFF426555),
        outlineVariant = Color(0xFF234135),
        error = Color(0xFFF87171),
        onError = Color(0xFF450A0A),
        errorContainer = Color(0xFF521B24),
        onErrorContainer = Color(0xFFFECACA)
    ),
    extended = AiSocialMediaExtendedColors(
        cardBorder = Color(0xFF305141),
        subtleSurface = Color(0xFF162C22),
        likeActive = Color(0xFFFF868B),
        repostActive = Color(0xFF96EBA7),
        aiBadgeBg = Color(0xFF154632),
        aiBadgeText = Color(0xFF99F5CE),
        shimmerBase = Color(0xFF182F25),
        shimmerHighlight = Color(0xFF305443),
        swatchPrimary = Color(0xFF74E5B5),
        swatchCanvas = Color(0xFF091711)
    )
)

val CleanDaylightPalette = AiSocialMediaThemePalette(
    colorScheme = lightColorScheme(
        primary = Color(0xFF2563EB),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFDBEAFE),
        onPrimaryContainer = Color(0xFF1E3A8A),
        secondary = Color(0xFF475569),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFD6E2F3),
        onSecondaryContainer = Color(0xFF1E293B),
        tertiary = Color(0xFF0284C7),
        onTertiary = Color(0xFFFFFFFF),
        background = Color(0xFFDEE8F6),
        onBackground = Color(0xFF131926),
        surface = Color(0xFFF2F6FD),
        onSurface = Color(0xFF131926),
        surfaceVariant = Color(0xFFD2E0F2),
        onSurfaceVariant = Color(0xFF48566D),
        surfaceContainerLowest = Color(0xFFF8FBFF),
        surfaceContainerLow = Color(0xFFE9F0FB),
        surfaceContainer = Color(0xFFE2EBF8),
        surfaceContainerHigh = Color(0xFFDAE5F5),
        surfaceContainerHighest = Color(0xFFD1DEF1),
        outline = Color(0xFFB7C9E2),
        outlineVariant = Color(0xFFCAD8EC),
        error = Color(0xFFDC2626),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFEE2E2),
        onErrorContainer = Color(0xFF7F1D1D)
    ),
    extended = AiSocialMediaExtendedColors(
        cardBorder = Color(0xFFBDCEE6),
        subtleSurface = Color(0xFFD7E4F5),
        likeActive = Color(0xFFE11D48),
        repostActive = Color(0xFF059669),
        aiBadgeBg = Color(0xFFD7E7FF),
        aiBadgeText = Color(0xFF1D4ED8),
        shimmerBase = Color(0xFFCFDDF0),
        shimmerHighlight = Color(0xFFEAF2FC),
        swatchPrimary = Color(0xFF2563EB),
        swatchCanvas = Color(0xFFDEE8F6)
    )
)

val WarmCreamPalette = AiSocialMediaThemePalette(
    colorScheme = lightColorScheme(
        primary = Color(0xFFC94E2B),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFF9DDD2),
        onPrimaryContainer = Color(0xFF6B2410),
        secondary = Color(0xFF755745),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFEADBC5),
        onSecondaryContainer = Color(0xFF3E2C22),
        tertiary = Color(0xFFD97706),
        onTertiary = Color(0xFFFFFFFF),
        background = Color(0xFFEEE0C9),
        onBackground = Color(0xFF2B211B),
        surface = Color(0xFFFAF2E4),
        onSurface = Color(0xFF2B211B),
        surfaceVariant = Color(0xFFE4D1B4),
        onSurfaceVariant = Color(0xFF685547),
        surfaceContainerLowest = Color(0xFFFDF8EE),
        surfaceContainerLow = Color(0xFFF5E9D6),
        surfaceContainer = Color(0xFFEFE1CB),
        surfaceContainerHigh = Color(0xFFE9D8BF),
        surfaceContainerHighest = Color(0xFFE2CEB2),
        outline = Color(0xFFD1BA9B),
        outlineVariant = Color(0xFFDFCCB0),
        error = Color(0xFFB91C1C),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFEE2E2),
        onErrorContainer = Color(0xFF7F1D1D)
    ),
    extended = AiSocialMediaExtendedColors(
        cardBorder = Color(0xFFD4BEA0),
        subtleSurface = Color(0xFFE8D8BE),
        likeActive = Color(0xFFD94646),
        repostActive = Color(0xFF2D8A68),
        aiBadgeBg = Color(0xFFF6DDCF),
        aiBadgeText = Color(0xFF9F391B),
        shimmerBase = Color(0xFFE5D5BC),
        shimmerHighlight = Color(0xFFF7EFE1),
        swatchPrimary = Color(0xFFC94E2B),
        swatchCanvas = Color(0xFFEEE0C9)
    )
)

val SageMistPalette = AiSocialMediaThemePalette(
    colorScheme = lightColorScheme(
        primary = Color(0xFF227051),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFC8EBD9),
        onPrimaryContainer = Color(0xFF0E3D2B),
        secondary = Color(0xFF446355),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFCDE2D5),
        onSecondaryContainer = Color(0xFF1D3329),
        tertiary = Color(0xFF0D9488),
        onTertiary = Color(0xFFFFFFFF),
        background = Color(0xFFD2E5D9),
        onBackground = Color(0xFF13241D),
        surface = Color(0xFFEDF6F0),
        onSurface = Color(0xFF13241D),
        surfaceVariant = Color(0xFFC2DACB),
        onSurfaceVariant = Color(0xFF435D51),
        surfaceContainerLowest = Color(0xFFF4FAF6),
        surfaceContainerLow = Color(0xFFE2EFE7),
        surfaceContainer = Color(0xFFD8E9DF),
        surfaceContainerHigh = Color(0xFFCEE2D6),
        surfaceContainerHighest = Color(0xFFC4DACD),
        outline = Color(0xFFA7C6B4),
        outlineVariant = Color(0xFFBCD5C6),
        error = Color(0xFFDC2626),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFEE2E2),
        onErrorContainer = Color(0xFF7F1D1D)
    ),
    extended = AiSocialMediaExtendedColors(
        cardBorder = Color(0xFFAECCBA),
        subtleSurface = Color(0xFFC7DFD0),
        likeActive = Color(0xFFE11D48),
        repostActive = Color(0xFF15803D),
        aiBadgeBg = Color(0xFFCBEAD9),
        aiBadgeText = Color(0xFF18583E),
        shimmerBase = Color(0xFFC3DCCD),
        shimmerHighlight = Color(0xFFE5F2EA),
        swatchPrimary = Color(0xFF227051),
        swatchCanvas = Color(0xFFD2E5D9)
    )
)

val SoftDuskPalette = AiSocialMediaThemePalette(
    colorScheme = lightColorScheme(
        primary = Color(0xFF534CE2),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFDAD7FF),
        onPrimaryContainer = Color(0xFF241E8A),
        secondary = Color(0xFF545173),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFD3CFE9),
        onSecondaryContainer = Color(0xFF26243E),
        tertiary = Color(0xFF9333EA),
        onTertiary = Color(0xFFFFFFFF),
        background = Color(0xFFD5D1EE),
        onBackground = Color(0xFF1C1B30),
        surface = Color(0xFFEEEBF9),
        onSurface = Color(0xFF1C1B30),
        surfaceVariant = Color(0xFFC5C0E5),
        onSurfaceVariant = Color(0xFF4F4C6D),
        surfaceContainerLowest = Color(0xFFF5F3FC),
        surfaceContainerLow = Color(0xFFE5E2F5),
        surfaceContainer = Color(0xFFDDD9F1),
        surfaceContainerHigh = Color(0xFFD4CFEC),
        surfaceContainerHighest = Color(0xFFCBC6E7),
        outline = Color(0xFFAFA8D6),
        outlineVariant = Color(0xFFC3BEE3),
        error = Color(0xFFDC2626),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFEE2E2),
        onErrorContainer = Color(0xFF7F1D1D)
    ),
    extended = AiSocialMediaExtendedColors(
        cardBorder = Color(0xFFB3ADD9),
        subtleSurface = Color(0xFFCAC5E7),
        likeActive = Color(0xFFDB2777),
        repostActive = Color(0xFF0D9488),
        aiBadgeBg = Color(0xFFD7D4FA),
        aiBadgeText = Color(0xFF3E37BD),
        shimmerBase = Color(0xFFC6C1E4),
        shimmerHighlight = Color(0xFFE7E4F6),
        swatchPrimary = Color(0xFF534CE2),
        swatchCanvas = Color(0xFFD5D1EE)
    )
)

fun paletteFor(option: AppThemeOption): AiSocialMediaThemePalette = when (option) {
    AppThemeOption.MIDNIGHT -> MidnightPalette
    AppThemeOption.OBSIDIAN -> ObsidianPalette
    AppThemeOption.AMETHYST -> AmethystPalette
    AppThemeOption.EVERGREEN -> EvergreenPalette
    AppThemeOption.CLEAN_DAYLIGHT -> CleanDaylightPalette
    AppThemeOption.WARM_CREAM -> WarmCreamPalette
    AppThemeOption.SAGE_MIST -> SageMistPalette
    AppThemeOption.SOFT_DUSK -> SoftDuskPalette
}
