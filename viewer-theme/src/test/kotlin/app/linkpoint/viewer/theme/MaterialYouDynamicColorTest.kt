package app.linkpoint.viewer.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import app.linkpoint.viewer.layout.LpLayoutModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM verification of first-class Material You dynamic color registration,
 * API 29-30 fallback resolution, and WCAG 2.1 AA contrast & status hue-separation
 * across synthetic extreme light, dark, monochrome, and low-contrast dynamic schemes.
 */
class MaterialYouDynamicColorTest {

    private data class SyntheticDynamicCase(
        val name: String,
        val isLight: Boolean,
        val scheme: ColorScheme,
    )

    private val syntheticCases: List<SyntheticDynamicCase> = listOf(
        SyntheticDynamicCase(
            name = "standard_dark_wallpaper",
            isLight = false,
            scheme = darkColorScheme(
                primary = Color(0xFFD0BCFF),
                onPrimary = Color(0xFF381E72),
                primaryContainer = Color(0xFF4F378B),
                onPrimaryContainer = Color(0xFFEADDFF),
                secondary = Color(0xFFCCC2DC),
                onSecondary = Color(0xFF332D41),
                secondaryContainer = Color(0xFF4A4458),
                onSecondaryContainer = Color(0xFFE8DEF8),
                tertiary = Color(0xFFEFB8C8),
                onTertiary = Color(0xFF492532),
                tertiaryContainer = Color(0xFF633B48),
                onTertiaryContainer = Color(0xFFFFD8E4),
                background = Color(0xFF141218),
                onBackground = Color(0xFFE6E0E9),
                surface = Color(0xFF141218),
                onSurface = Color(0xFFE6E0E9),
                surfaceVariant = Color(0xFF49454F),
                onSurfaceVariant = Color(0xFFCAC4D0),
                error = Color(0xFFF2B8B5),
                onError = Color(0xFF601410),
                errorContainer = Color(0xFF8C1D18),
                onErrorContainer = Color(0xFFF9DEDC),
                outline = Color(0xFF938F99),
                outlineVariant = Color(0xFF49454F),
                inverseSurface = Color(0xFFE4DCEB),
                inverseOnSurface = Color(0xFF2F2A36),
                inversePrimary = Color(0xFF6348A8),
                surfaceDim = Color(0xFF141218),
                surfaceBright = Color(0xFF3B383E),
                surfaceContainerLowest = Color(0xFF0F0D13),
                surfaceContainerLow = Color(0xFF1D1B20),
                surfaceContainer = Color(0xFF211F26),
                surfaceContainerHigh = Color(0xFF2B2930),
                surfaceContainerHighest = Color(0xFF36343B),
            ),
        ),
        SyntheticDynamicCase(
            name = "standard_light_wallpaper",
            isLight = true,
            scheme = lightColorScheme(
                primary = Color(0xFF6750A4),
                onPrimary = Color(0xFFFFFFFF),
                primaryContainer = Color(0xFFEADDFF),
                onPrimaryContainer = Color(0xFF21005D),
                secondary = Color(0xFF625B71),
                onSecondary = Color(0xFFFFFFFF),
                secondaryContainer = Color(0xFFE8DEF8),
                onSecondaryContainer = Color(0xFF1D192B),
                tertiary = Color(0xFF7D5260),
                onTertiary = Color(0xFFFFFFFF),
                tertiaryContainer = Color(0xFFFFD8E4),
                onTertiaryContainer = Color(0xFF31111D),
                background = Color(0xFFFEF7FF),
                onBackground = Color(0xFF1D1B20),
                surface = Color(0xFFFEF7FF),
                onSurface = Color(0xFF1D1B20),
                surfaceVariant = Color(0xFFE7E0EC),
                onSurfaceVariant = Color(0xFF49454F),
                error = Color(0xFFB3261E),
                onError = Color(0xFFFFFFFF),
                errorContainer = Color(0xFFF9DEDC),
                onErrorContainer = Color(0xFF410E0B),
                outline = Color(0xFF79747E),
                outlineVariant = Color(0xFFCAC4D0),
                inverseSurface = Color(0xFF332D3B),
                inverseOnSurface = Color(0xFFF3EAF9),
                inversePrimary = Color(0xFFCBB4FF),
                surfaceDim = Color(0xFFDED8E1),
                surfaceBright = Color(0xFFFEF7FF),
                surfaceContainerLowest = Color(0xFFFFFFFF),
                surfaceContainerLow = Color(0xFFF7F2FA),
                surfaceContainer = Color(0xFFF3EDF7),
                surfaceContainerHigh = Color(0xFFECE6F0),
                surfaceContainerHighest = Color(0xFFE6E0E9),
            ),
        ),
        SyntheticDynamicCase(
            name = "extreme_low_contrast_dark",
            isLight = false,
            scheme = darkColorScheme(
                primary = Color(0xFF28282C),
                onPrimary = Color(0xFF2C2C30),
                primaryContainer = Color(0xFF242428),
                onPrimaryContainer = Color(0xFF2A2A2E),
                secondary = Color(0xFF26262A),
                onSecondary = Color(0xFF29292D),
                secondaryContainer = Color(0xFF222226),
                onSecondaryContainer = Color(0xFF28282C),
                tertiary = Color(0xFF27272B),
                onTertiary = Color(0xFF2B2B2F),
                tertiaryContainer = Color(0xFF232327),
                onTertiaryContainer = Color(0xFF29292D),
                background = Color(0xFF101012),
                onBackground = Color(0xFF222225),
                surface = Color(0xFF151518),
                onSurface = Color(0xFF242428),
                surfaceVariant = Color(0xFF1E1E23),
                onSurfaceVariant = Color(0xFF202024),
                error = Color(0xFF28282C),
                onError = Color(0xFF2C2C30),
                errorContainer = Color(0xFF262020),
                onErrorContainer = Color(0xFF2B2323),
                outline = Color(0xFF222226),
                outlineVariant = Color(0xFF1C1C20),
                inverseSurface = Color(0xFF2C2C32),
                inverseOnSurface = Color(0xFF323238),
                inversePrimary = Color(0xFF303036),
                surfaceDim = Color(0xFF0D0D0F),
                surfaceBright = Color(0xFF2A2A2F),
                surfaceContainerLowest = Color(0xFF0A0A0C),
                surfaceContainerLow = Color(0xFF17171B),
                surfaceContainer = Color(0xFF1B1B20),
                surfaceContainerHigh = Color(0xFF202026),
                surfaceContainerHighest = Color(0xFF26262C),
            ),
        ),
        SyntheticDynamicCase(
            name = "extreme_low_contrast_light",
            isLight = true,
            scheme = lightColorScheme(
                primary = Color(0xFFE4E4E8),
                onPrimary = Color(0xFFE0E0E4),
                primaryContainer = Color(0xFFEAEAEF),
                onPrimaryContainer = Color(0xFFE2E2E6),
                secondary = Color(0xFFE6E6EA),
                onSecondary = Color(0xFFE0E0E4),
                secondaryContainer = Color(0xFFECECF0),
                onSecondaryContainer = Color(0xFFE4E4E8),
                tertiary = Color(0xFFE5E5E9),
                onTertiary = Color(0xFFE0E0E4),
                tertiaryContainer = Color(0xFFEDEDEF),
                onTertiaryContainer = Color(0xFFE3E3E7),
                background = Color(0xFFFFFFFF),
                onBackground = Color(0xFFDFDFE3),
                surface = Color(0xFFFAFAFC),
                onSurface = Color(0xFFDCDCE0),
                surfaceVariant = Color(0xFFE6E6EC),
                onSurfaceVariant = Color(0xFFE1E1E5),
                error = Color(0xFFE4E4E8),
                onError = Color(0xFFE0E0E4),
                errorContainer = Color(0xFFF4E4E4),
                onErrorContainer = Color(0xFFE8D8D8),
                outline = Color(0xFFE2E2E6),
                outlineVariant = Color(0xFFE8E8EC),
                inverseSurface = Color(0xFFE0E0E6),
                inverseOnSurface = Color(0xFFD8D8DE),
                inversePrimary = Color(0xFFDCDCE2),
                surfaceDim = Color(0xFFDCDCE2),
                surfaceBright = Color(0xFFFFFFFF),
                surfaceContainerLowest = Color(0xFFFFFFFF),
                surfaceContainerLow = Color(0xFFF6F6FA),
                surfaceContainer = Color(0xFFF0F0F5),
                surfaceContainerHigh = Color(0xFFEAEAF0),
                surfaceContainerHighest = Color(0xFFE3E3EA),
            ),
        ),
        SyntheticDynamicCase(
            name = "vibrant_red_collision_dark",
            isLight = false,
            scheme = darkColorScheme(
                primary = Color(0xFFFFB4AB),
                onPrimary = Color(0xFF690005),
                primaryContainer = Color(0xFF93000A),
                onPrimaryContainer = Color(0xFFFFDAD6),
                secondary = Color(0xFFE7BDB8),
                onSecondary = Color(0xFF442926),
                secondaryContainer = Color(0xFF5D3F3C),
                onSecondaryContainer = Color(0xFFFFDAD6),
                tertiary = Color(0xFFE0C38C),
                onTertiary = Color(0xFF3F2E04),
                tertiaryContainer = Color(0xFF574419),
                onTertiaryContainer = Color(0xFFFDDFA6),
                background = Color(0xFF1A1110),
                onBackground = Color(0xFFF1DFDD),
                surface = Color(0xFF1A1110),
                onSurface = Color(0xFFF1DFDD),
                surfaceVariant = Color(0xFF534341),
                onSurfaceVariant = Color(0xFFD8C2BF),
                error = Color(0xFFFFB4AB),
                onError = Color(0xFF690005),
                errorContainer = Color(0xFF93000A),
                onErrorContainer = Color(0xFFFFDAD6),
                outline = Color(0xFFA08C8A),
                outlineVariant = Color(0xFF534341),
                inverseSurface = Color(0xFFEFDDD9),
                inverseOnSurface = Color(0xFF382C2A),
                inversePrimary = Color(0xFFAE2A22),
                surfaceDim = Color(0xFF1A1110),
                surfaceBright = Color(0xFF423735),
                surfaceContainerLowest = Color(0xFF140C0B),
                surfaceContainerLow = Color(0xFF231918),
                surfaceContainer = Color(0xFF271D1C),
                surfaceContainerHigh = Color(0xFF322826),
                surfaceContainerHighest = Color(0xFF3D3231),
            ),
        ),
        SyntheticDynamicCase(
            name = "vibrant_red_collision_light",
            isLight = true,
            scheme = lightColorScheme(
                primary = Color(0xFFBA1A1A),
                onPrimary = Color(0xFFFFFFFF),
                primaryContainer = Color(0xFFFFDAD6),
                onPrimaryContainer = Color(0xFF410002),
                secondary = Color(0xFF775652),
                onSecondary = Color(0xFFFFFFFF),
                secondaryContainer = Color(0xFFFFDAD6),
                onSecondaryContainer = Color(0xFF2C1513),
                tertiary = Color(0xFF715B2E),
                onTertiary = Color(0xFFFFFFFF),
                tertiaryContainer = Color(0xFFFDDFA6),
                onTertiaryContainer = Color(0xFF261900),
                background = Color(0xFFFFF8F7),
                onBackground = Color(0xFF231918),
                surface = Color(0xFFFFF8F7),
                onSurface = Color(0xFF231918),
                surfaceVariant = Color(0xFFF5DDDA),
                onSurfaceVariant = Color(0xFF534341),
                error = Color(0xFFBA1A1A),
                onError = Color(0xFFFFFFFF),
                errorContainer = Color(0xFFFFDAD6),
                onErrorContainer = Color(0xFF410002),
                outline = Color(0xFF857371),
                outlineVariant = Color(0xFFD8C2BF),
                inverseSurface = Color(0xFF392D2B),
                inverseOnSurface = Color(0xFFFFEDEA),
                inversePrimary = Color(0xFFFFB4AB),
                surfaceDim = Color(0xFFE8D6D4),
                surfaceBright = Color(0xFFFFF8F7),
                surfaceContainerLowest = Color(0xFFFFFFFF),
                surfaceContainerLow = Color(0xFFFFF0EE),
                surfaceContainer = Color(0xFFFCEAE7),
                surfaceContainerHigh = Color(0xFFF7E4E2),
                surfaceContainerHighest = Color(0xFFF1DFDD),
            ),
        ),
        SyntheticDynamicCase(
            name = "forest_green_dark_wallpaper",
            isLight = false,
            scheme = darkColorScheme(
                primary = Color(0xFF8BD89E),
                onPrimary = Color(0xFF00391B),
                primaryContainer = Color(0xFF00522A),
                onPrimaryContainer = Color(0xFFA7F5B8),
                secondary = Color(0xFFB6CCB8),
                onSecondary = Color(0xFF223526),
                secondaryContainer = Color(0xFF384B3C),
                onSecondaryContainer = Color(0xFFD2E8D3),
                tertiary = Color(0xFFA2CED9),
                onTertiary = Color(0xFF01363F),
                tertiaryContainer = Color(0xFF204D56),
                onTertiaryContainer = Color(0xFFBEEAF6),
                background = Color(0xFF101511),
                onBackground = Color(0xFFE0E4DD),
                surface = Color(0xFF101511),
                onSurface = Color(0xFFE0E4DD),
                surfaceVariant = Color(0xFF414941),
                onSurfaceVariant = Color(0xFFC1C9BF),
                error = Color(0xFFFFB4AB),
                onError = Color(0xFF690005),
                errorContainer = Color(0xFF93000A),
                onErrorContainer = Color(0xFFFFDAD6),
                outline = Color(0xFF8B938A),
                outlineVariant = Color(0xFF414941),
                inverseSurface = Color(0xFFE0E4DD),
                inverseOnSurface = Color(0xFF2D322D),
                inversePrimary = Color(0xFF1E6B3A),
                surfaceDim = Color(0xFF101511),
                surfaceBright = Color(0xFF353A36),
                surfaceContainerLowest = Color(0xFF0B0F0C),
                surfaceContainerLow = Color(0xFF181D19),
                surfaceContainer = Color(0xFF1C211D),
                surfaceContainerHigh = Color(0xFF262B27),
                surfaceContainerHighest = Color(0xFF313631),
            ),
        ),
        SyntheticDynamicCase(
            name = "forest_green_light_wallpaper",
            isLight = true,
            scheme = lightColorScheme(
                primary = Color(0xFF1E6B3A),
                onPrimary = Color(0xFFFFFFFF),
                primaryContainer = Color(0xFFA7F5B8),
                onPrimaryContainer = Color(0xFF00210D),
                secondary = Color(0xFF4F6353),
                onSecondary = Color(0xFFFFFFFF),
                secondaryContainer = Color(0xFFD2E8D3),
                onSecondaryContainer = Color(0xFF0D1F12),
                tertiary = Color(0xFF3A656E),
                onTertiary = Color(0xFFFFFFFF),
                tertiaryContainer = Color(0xFFBEEAF6),
                onTertiaryContainer = Color(0xFF001F25),
                background = Color(0xFFF6FBF3),
                onBackground = Color(0xFF181D19),
                surface = Color(0xFFF6FBF3),
                onSurface = Color(0xFF181D19),
                surfaceVariant = Color(0xFFDDE5DB),
                onSurfaceVariant = Color(0xFF414941),
                error = Color(0xFFBA1A1A),
                onError = Color(0xFFFFFFFF),
                errorContainer = Color(0xFFFFDAD6),
                onErrorContainer = Color(0xFF410002),
                outline = Color(0xFF717971),
                outlineVariant = Color(0xFFC1C9BF),
                inverseSurface = Color(0xFF2D322D),
                inverseOnSurface = Color(0xFFEEF2EA),
                inversePrimary = Color(0xFF8BD89E),
                surfaceDim = Color(0xFFD7DBD4),
                surfaceBright = Color(0xFFF6FBF3),
                surfaceContainerLowest = Color(0xFFFFFFFF),
                surfaceContainerLow = Color(0xFFF0F5ED),
                surfaceContainer = Color(0xFFEBEFE7),
                surfaceContainerHigh = Color(0xFFE5EAE2),
                surfaceContainerHighest = Color(0xFFDFE4DC),
            ),
        ),
        SyntheticDynamicCase(
            name = "ocean_blue_dark_wallpaper",
            isLight = false,
            scheme = darkColorScheme(
                primary = Color(0xFF9FCAFF),
                onPrimary = Color(0xFF003258),
                primaryContainer = Color(0xFF00497D),
                onPrimaryContainer = Color(0xFFD1E4FF),
                secondary = Color(0xFFBBC7DB),
                onSecondary = Color(0xFF253140),
                secondaryContainer = Color(0xFF3B4858),
                onSecondaryContainer = Color(0xFFD7E3F7),
                tertiary = Color(0xFF80D5D4),
                onTertiary = Color(0xFF003737),
                tertiaryContainer = Color(0xFF004F4F),
                onTertiaryContainer = Color(0xFF9CF1F0),
                background = Color(0xFF101418),
                onBackground = Color(0xFFE0E2E8),
                surface = Color(0xFF101418),
                onSurface = Color(0xFFE0E2E8),
                surfaceVariant = Color(0xFF42474E),
                onSurfaceVariant = Color(0xFFC2C7CF),
                error = Color(0xFFFFB4AB),
                onError = Color(0xFF690005),
                errorContainer = Color(0xFF93000A),
                onErrorContainer = Color(0xFFFFDAD6),
                outline = Color(0xFF8C9199),
                outlineVariant = Color(0xFF42474E),
                inverseSurface = Color(0xFFE0E2E8),
                inverseOnSurface = Color(0xFF2D3135),
                inversePrimary = Color(0xFF0061A4),
                surfaceDim = Color(0xFF101418),
                surfaceBright = Color(0xFF36393E),
                surfaceContainerLowest = Color(0xFF0B0E12),
                surfaceContainerLow = Color(0xFF181C20),
                surfaceContainer = Color(0xFF1C2024),
                surfaceContainerHigh = Color(0xFF272A2F),
                surfaceContainerHighest = Color(0xFF31353A),
            ),
        ),
        SyntheticDynamicCase(
            name = "ocean_blue_light_wallpaper",
            isLight = true,
            scheme = lightColorScheme(
                primary = Color(0xFF0061A4),
                onPrimary = Color(0xFFFFFFFF),
                primaryContainer = Color(0xFFD1E4FF),
                onPrimaryContainer = Color(0xFF001D36),
                secondary = Color(0xFF535F70),
                onSecondary = Color(0xFFFFFFFF),
                secondaryContainer = Color(0xFFD7E3F7),
                onSecondaryContainer = Color(0xFF101C2B),
                tertiary = Color(0xFF006A6A),
                onTertiary = Color(0xFFFFFFFF),
                tertiaryContainer = Color(0xFF9CF1F0),
                onTertiaryContainer = Color(0xFF002020),
                background = Color(0xFFF8F9FF),
                onBackground = Color(0xFF191C20),
                surface = Color(0xFFF8F9FF),
                onSurface = Color(0xFF191C20),
                surfaceVariant = Color(0xFFDFE2EB),
                onSurfaceVariant = Color(0xFF42474E),
                error = Color(0xFFBA1A1A),
                onError = Color(0xFFFFFFFF),
                errorContainer = Color(0xFFFFDAD6),
                onErrorContainer = Color(0xFF410002),
                outline = Color(0xFF73777F),
                outlineVariant = Color(0xFFC2C7CF),
                inverseSurface = Color(0xFF2E3135),
                inverseOnSurface = Color(0xFFEFF0F7),
                inversePrimary = Color(0xFF9FCAFF),
                surfaceDim = Color(0xFFD8DAE0),
                surfaceBright = Color(0xFFF8F9FF),
                surfaceContainerLowest = Color(0xFFFFFFFF),
                surfaceContainerLow = Color(0xFFF2F3FA),
                surfaceContainer = Color(0xFFECEEF4),
                surfaceContainerHigh = Color(0xFFE6E8EE),
                surfaceContainerHighest = Color(0xFFE0E2E8),
            ),
        ),
        SyntheticDynamicCase(
            name = "warm_amber_dark_wallpaper",
            isLight = false,
            scheme = darkColorScheme(
                primary = Color(0xFFF4BF6B),
                onPrimary = Color(0xFF452B00),
                primaryContainer = Color(0xFF633F00),
                onPrimaryContainer = Color(0xFFFFDDB0),
                secondary = Color(0xFFDCC3A1),
                onSecondary = Color(0xFF3E2E16),
                secondaryContainer = Color(0xFF56442A),
                onSecondaryContainer = Color(0xFFF9DFBC),
                tertiary = Color(0xFFB5CEA1),
                onTertiary = Color(0xFF223616),
                tertiaryContainer = Color(0xFF384D2A),
                onTertiaryContainer = Color(0xFFD1EABC),
                background = Color(0xFF17130C),
                onBackground = Color(0xFFECE1D4),
                surface = Color(0xFF17130C),
                onSurface = Color(0xFFECE1D4),
                surfaceVariant = Color(0xFF4F4539),
                onSurfaceVariant = Color(0xFFD3C4B4),
                error = Color(0xFFFFB4AB),
                onError = Color(0xFF690005),
                errorContainer = Color(0xFF93000A),
                onErrorContainer = Color(0xFFFFDAD6),
                outline = Color(0xFF9B8F80),
                outlineVariant = Color(0xFF4F4539),
                inverseSurface = Color(0xFFECE1D4),
                inverseOnSurface = Color(0xFF352F27),
                inversePrimary = Color(0xFF825500),
                surfaceDim = Color(0xFF17130C),
                surfaceBright = Color(0xFF3E382F),
                surfaceContainerLowest = Color(0xFF120E07),
                surfaceContainerLow = Color(0xFF201B13),
                surfaceContainer = Color(0xFF241F17),
                surfaceContainerHigh = Color(0xFF2F2921),
                surfaceContainerHighest = Color(0xFF3A342B),
            ),
        ),
        SyntheticDynamicCase(
            name = "warm_amber_light_wallpaper",
            isLight = true,
            scheme = lightColorScheme(
                primary = Color(0xFF825500),
                onPrimary = Color(0xFFFFFFFF),
                primaryContainer = Color(0xFFFFDDB0),
                onPrimaryContainer = Color(0xFF291800),
                secondary = Color(0xFF6F5B40),
                onSecondary = Color(0xFFFFFFFF),
                secondaryContainer = Color(0xFFF9DFBC),
                onSecondaryContainer = Color(0xFF271904),
                tertiary = Color(0xFF4F653F),
                onTertiary = Color(0xFFFFFFFF),
                tertiaryContainer = Color(0xFFD1EABC),
                onTertiaryContainer = Color(0xFF0E2004),
                background = Color(0xFFFFF8F2),
                onBackground = Color(0xFF201B13),
                surface = Color(0xFFFFF8F2),
                onSurface = Color(0xFF201B13),
                surfaceVariant = Color(0xFFF0E0CF),
                onSurfaceVariant = Color(0xFF4F4539),
                error = Color(0xFFBA1A1A),
                onError = Color(0xFFFFFFFF),
                errorContainer = Color(0xFFFFDAD6),
                onErrorContainer = Color(0xFF410002),
                outline = Color(0xFF817567),
                outlineVariant = Color(0xFFD3C4B4),
                inverseSurface = Color(0xFF352F27),
                inverseOnSurface = Color(0xFFFAEFE2),
                inversePrimary = Color(0xFFF4BF6B),
                surfaceDim = Color(0xFFE3D8CC),
                surfaceBright = Color(0xFFFFF8F2),
                surfaceContainerLowest = Color(0xFFFFFFFF),
                surfaceContainerLow = Color(0xFFFDF2E5),
                surfaceContainer = Color(0xFFF7ECDF),
                surfaceContainerHigh = Color(0xFFF1E6DA),
                surfaceContainerHighest = Color(0xFFECE1D4),
            ),
        ),
    )

    @Test
    fun sentinelPaletteRegisteredWithoutMutatingCanonicalCatalog() {
        assertEquals(64, CanonicalPalettes.ALL.size)
        assertEquals(64, Palettes.ALL.size)
        assertEquals(60, Palettes.ALIASES.size)
        assertFalse(
            "material_you must not be added to CanonicalPalettes.ALL",
            Palettes.ALL.any { it.key == Palettes.MATERIAL_YOU_KEY },
        )
        assertFalse(
            "material_you must not be treated as a linkpoint-design canonical palette key",
            Palettes.isCanonical(Palettes.MATERIAL_YOU_KEY),
        )

        assertEquals(Palettes.MATERIAL_YOU_KEY, Palettes.resolveKey("material_you"))
        assertEquals(Palettes.MATERIAL_YOU_KEY, Palettes.resolveKey("material-you"))
        assertEquals(Palettes.MATERIAL_YOU_KEY, Palettes.resolveKey("  MATERIAL_YOU "))
        assertEquals(Palettes.MATERIAL_YOU, Palettes.byKey("material_you"))
        assertEquals(Palettes.MATERIAL_YOU, Palettes.requireByKey("material_you"))
        assertTrue(Palettes.isDynamic("material_you"))
        assertTrue(Palettes.MATERIAL_YOU.isDynamicPalette())
        assertFalse(Palettes.isDynamic("material_design_dark"))
        assertFalse(Palettes.byKey("ink").isDynamicPalette())

        assertEquals(Palettes.MATERIAL_YOU_DARK_FALLBACK_KEY, Palettes.dynamicFallbackFor(darkTheme = true).key)
        assertEquals(Palettes.MATERIAL_YOU_LIGHT_FALLBACK_KEY, Palettes.dynamicFallbackFor(darkTheme = false).key)

        assertEquals(
            Palettes.MATERIAL_YOU_KEY,
            LpLayoutModel.resolvedPaletteKey(Palettes.MATERIAL_YOU_KEY, "ink"),
        )
    }

    @Test
    fun dynamicColorSdkGuardMatchesApi31Boundary() {
        assertFalse(isDynamicColorSupported(sdkInt = 29))
        assertFalse(isDynamicColorSupported(sdkInt = 30))
        assertTrue(isDynamicColorSupported(sdkInt = 31))
        assertTrue(isDynamicColorSupported(sdkInt = 35))
    }

    @Test
    fun featuredCombosIncludesMaterialYouPairedWithM3Expressive() {
        val combo = LayoutPacks.FEATURED_COMBOS.firstOrNull { it.paletteKey == Palettes.MATERIAL_YOU_KEY }
        assertNotNull("Expected a Material You featured combo in LayoutPacks.FEATURED_COMBOS", combo)
        assertEquals(LayoutPacks.M3_EXPRESSIVE.key, combo!!.layoutKey)
        assertEquals("m3_material_you", combo.id)
    }

    @Test
    fun dynamicColorSchemesMeetWcagContrastAndStatusSeparationAcrossAllLayoutPacks() {
        for (testCase in syntheticCases) {
            for (layout in LayoutPacks.ALL) {
                val scheme = buildLinkpointColorScheme(
                    dynamicScheme = testCase.scheme,
                    isLight = testCase.isLight,
                    layout = layout,
                )
                val extra = buildLinkpointExtraColors(
                    dynamicScheme = testCase.scheme,
                    isLight = testCase.isLight,
                    layout = layout,
                    scheme = scheme,
                )
                val label = "${testCase.name} × ${layout.key}"

                // Void background enforcement
                if (layout.useVoidBackground) {
                    assertEquals("$label void background must be pure black", Color(0xFF000000), scheme.background)
                    assertEquals(
                        "$label void surfaceContainerLow must match OledVoidTokens.SURF_LOW",
                        OledVoidTokens.SURF_LOW,
                        scheme.surfaceContainerLow,
                    )
                    assertFalse("$label void layout must set extra.isLight = false", extra.isLight)
                } else {
                    assertEquals("$label extra.isLight must match dynamic polarity", testCase.isLight, extra.isLight)
                }

                val textSurfaces = listOf(
                    scheme.background,
                    scheme.surface,
                    scheme.surfaceContainer,
                    scheme.surfaceContainerHigh,
                    scheme.surfaceContainerHighest,
                    scheme.surfaceBright,
                    scheme.surfaceDim,
                )
                val panelSurfaces = listOf(scheme.background, scheme.surface, scheme.surfaceContainerHigh)
                val borderSurfaces = listOf(
                    scheme.background,
                    scheme.surface,
                    scheme.surfaceContainerHigh,
                    scheme.surfaceContainerHighest,
                    scheme.surfaceBright,
                    scheme.surfaceDim,
                )

                // Text foregrounds >= WCAG AA (4.5:1)
                for (bg in textSurfaces) {
                    assertContrast("$label onSurface", scheme.onSurface, bg, ColorContrast.WCAG_AA_TEXT)
                    assertContrast("$label onSurfaceVariant", scheme.onSurfaceVariant, bg, ColorContrast.WCAG_AA_TEXT)
                    assertContrast("$label primary", scheme.primary, bg, ColorContrast.WCAG_AA_TEXT)
                    assertContrast("$label secondary", scheme.secondary, bg, ColorContrast.WCAG_AA_TEXT)
                    assertContrast("$label tertiary", scheme.tertiary, bg, ColorContrast.WCAG_AA_TEXT)
                    assertContrast("$label error", scheme.error, bg, ColorContrast.WCAG_AA_TEXT)
                    assertContrast("$label ok", extra.ok, bg, ColorContrast.WCAG_AA_TEXT)
                    assertContrast("$label warn", extra.warn, bg, ColorContrast.WCAG_AA_TEXT)
                    assertContrast("$label info", extra.info, bg, ColorContrast.WCAG_AA_TEXT)
                }

                // On-container pairs >= WCAG AA (4.5:1)
                assertContrast("$label onPrimary/primary", scheme.onPrimary, scheme.primary, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$label onPrimaryContainer/primaryContainer", scheme.onPrimaryContainer, scheme.primaryContainer, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$label onSecondary/secondary", scheme.onSecondary, scheme.secondary, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$label onSecondaryContainer/secondaryContainer", scheme.onSecondaryContainer, scheme.secondaryContainer, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$label onTertiary/tertiary", scheme.onTertiary, scheme.tertiary, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$label onTertiaryContainer/tertiaryContainer", scheme.onTertiaryContainer, scheme.tertiaryContainer, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$label onError/error", scheme.onError, scheme.error, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$label onErrorContainer/errorContainer", scheme.onErrorContainer, scheme.errorContainer, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$label inverseOnSurface/inverseSurface", scheme.inverseOnSurface, scheme.inverseSurface, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$label inversePrimary/inverseSurface", scheme.inversePrimary, scheme.inverseSurface, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$label onBadge/badge", extra.onBadge, extra.badge, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$label onOk/ok", extra.onOk, extra.ok, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$label onWarn/warn", extra.onWarn, extra.warn, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$label onInfo/info", extra.onInfo, extra.info, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$label onOverlayScrim/overlayScrim", extra.onOverlayScrim, extra.overlayScrim, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$label mutedTabOnBackground/bg", extra.mutedTabOnBackground, scheme.background, ColorContrast.WCAG_AA_TEXT)
                assertContrast(
                    "$label mutedTabOnBackground/surfaceContainerLow",
                    extra.mutedTabOnBackground,
                    scheme.surfaceContainerLow,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertContrast("$label mutedOnSurface/surface", extra.mutedOnSurface, scheme.surface, ColorContrast.WCAG_AA_TEXT)

                // Chrome & badge contrast >= 3.15 / 3.0
                for (bg in borderSurfaces) {
                    assertContrast("$label outline", scheme.outline, bg, ColorContrast.chromeFloor(false))
                    assertContrast("$label outlineVariant", scheme.outlineVariant, bg, 3.15)
                }
                assertNotEquals(
                    "$label surfaceVariant must stay decoupled from surfaceContainerHigh",
                    scheme.surfaceContainerHigh,
                    scheme.surfaceVariant,
                )
                for (bg in panelSurfaces) {
                    assertContrast("$label badge", extra.badge, bg, ColorContrast.WCAG_AA_CHROME)
                    assertContrast("$label trackOutline", extra.trackOutline, bg, 3.15)
                }
                assertContrast(
                    "$label trackOutline/surfaceContainerHighest",
                    extra.trackOutline,
                    scheme.surfaceContainerHighest,
                    3.15,
                )

                // Status hue/luminance separation
                val errPriHueDist = ColorContrast.hueDistance(
                    ColorContrast.toHsl(scheme.error).h,
                    ColorContrast.toHsl(scheme.primary).h,
                )
                assertTrue(
                    "$label error must stay distinct from primary (hueDist=$errPriHueDist)",
                    errPriHueDist >= ColorContrast.STATUS_ERR_PRIMARY_MIN_HUE_DEG ||
                        ColorContrast.contrastRatio(scheme.error, scheme.primary) >= ColorContrast.STATUS_LUMINANCE_FALLBACK_RATIO,
                )
                assertTrue(
                    "$label status triad (ok/warn/error) must stay distinct",
                    ColorContrast.isStatusTriadDistinct(
                        ok = extra.ok,
                        warn = extra.warn,
                        error = scheme.error,
                    ),
                )

                // Cartographic palette & LookResolver integration
                val mapPalette = extra.mapCartographicPalette()
                assertContrast("$label map overlayInk", mapPalette.overlayInk, mapPalette.overlayScrim, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$label map waterChromeAccent", mapPalette.waterChromeAccent, mapPalette.water, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$label map badgeForeground", mapPalette.badgeForeground, mapPalette.badgeBackground, ColorContrast.WCAG_AA_TEXT)

                val resolvedLook = LookResolver.resolve(
                    layout = layout,
                    colorScheme = scheme,
                    extra = extra,
                )
                assertNotNull(resolvedLook)
            }
        }
    }

    @Test
    fun dynamicExtraColorsWithHighContrastMeetWcagContrastAgainstHighContrastSurfaces() {
        for (testCase in syntheticCases) {
            for (layout in LayoutPacks.ALL) {
                val scheme = buildLinkpointColorScheme(
                    dynamicScheme = testCase.scheme,
                    isLight = testCase.isLight,
                    layout = layout,
                    highContrast = true,
                )
                val extra = buildLinkpointExtraColors(
                    dynamicScheme = testCase.scheme,
                    isLight = testCase.isLight,
                    layout = layout,
                    scheme = scheme,
                    highContrast = true,
                )
                val extraWithDefaultScheme = buildLinkpointExtraColors(
                    dynamicScheme = testCase.scheme,
                    isLight = testCase.isLight,
                    layout = layout,
                    highContrast = true,
                )
                val label = "${testCase.name} × ${layout.key} (highContrast)"

                assertEquals("$label default scheme ok", extra.ok, extraWithDefaultScheme.ok)
                assertEquals("$label default scheme warn", extra.warn, extraWithDefaultScheme.warn)
                assertEquals("$label default scheme info", extra.info, extraWithDefaultScheme.info)
                assertEquals("$label default scheme badge", extra.badge, extraWithDefaultScheme.badge)
                assertEquals("$label default scheme onBadge", extra.onBadge, extraWithDefaultScheme.onBadge)
                assertEquals("$label default scheme trackOutline", extra.trackOutline, extraWithDefaultScheme.trackOutline)
                assertEquals(
                    "$label default scheme mutedTabOnBackground",
                    extra.mutedTabOnBackground,
                    extraWithDefaultScheme.mutedTabOnBackground,
                )
                assertEquals(
                    "$label default scheme mutedOnSurface",
                    extra.mutedOnSurface,
                    extraWithDefaultScheme.mutedOnSurface,
                )

                val textSurfaces = listOf(
                    scheme.background,
                    scheme.surface,
                    scheme.surfaceContainer,
                    scheme.surfaceContainerHigh,
                    scheme.surfaceContainerHighest,
                    scheme.surfaceBright,
                    scheme.surfaceDim,
                )
                val panelSurfaces = listOf(scheme.background, scheme.surface, scheme.surfaceContainerHigh)
                val highContrastOutlineSurfaces = textSurfaces + scheme.surfaceContainerLow

                for (bg in textSurfaces) {
                    assertContrast("$label ok", extra.ok, bg, ColorContrast.WCAG_AA_TEXT)
                    assertContrast("$label warn", extra.warn, bg, ColorContrast.WCAG_AA_TEXT)
                    assertContrast("$label info", extra.info, bg, ColorContrast.WCAG_AA_TEXT)
                }
                for (bg in highContrastOutlineSurfaces) {
                    assertContrast("$label outline", scheme.outline, bg, ColorContrast.WCAG_HIGH_CONTRAST_CHROME)
                }
                assertNotEquals(
                    "$label surfaceVariant must stay decoupled from surfaceContainerHigh",
                    scheme.surfaceContainerHigh,
                    scheme.surfaceVariant,
                )
                assertContrast(
                    "$label inverseOnSurface/inverseSurface",
                    scheme.inverseOnSurface,
                    scheme.inverseSurface,
                    ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )
                assertContrast(
                    "$label inversePrimary/inverseSurface",
                    scheme.inversePrimary,
                    scheme.inverseSurface,
                    ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )

                assertContrast("$label onBadge/badge", extra.onBadge, extra.badge, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$label onOk/ok", extra.onOk, extra.ok, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$label onWarn/warn", extra.onWarn, extra.warn, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$label onInfo/info", extra.onInfo, extra.info, ColorContrast.WCAG_AA_TEXT)
                assertContrast(
                    "$label onOverlayScrim/overlayScrim",
                    extra.onOverlayScrim,
                    extra.overlayScrim,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertContrast(
                    "$label mutedTabOnBackground/bg",
                    extra.mutedTabOnBackground,
                    scheme.background,
                    ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )
                assertContrast(
                    "$label mutedTabOnBackground/surfaceContainerLow",
                    extra.mutedTabOnBackground,
                    scheme.surfaceContainerLow,
                    ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )
                assertContrast(
                    "$label mutedOnSurface/surface",
                    extra.mutedOnSurface,
                    scheme.surface,
                    ColorContrast.WCAG_AA_TEXT,
                )

                for (bg in panelSurfaces) {
                    assertContrast("$label badge", extra.badge, bg, ColorContrast.WCAG_AA_CHROME)
                    assertContrast("$label trackOutline", extra.trackOutline, bg, 3.15)
                }
                assertContrast(
                    "$label trackOutline/surfaceContainerHighest",
                    extra.trackOutline,
                    scheme.surfaceContainerHighest,
                    3.15,
                )

                assertTrue(
                    "$label status triad (ok/warn/error) must stay distinct",
                    ColorContrast.isStatusTriadDistinct(
                        ok = extra.ok,
                        warn = extra.warn,
                        error = scheme.error,
                    ),
                )
            }
        }
    }

    @Test
    fun dynamicOutlinePreservedAndContrastClampedOnNonVoidLayouts() {
        val standardCases = syntheticCases.filter {
            it.name == "standard_dark_wallpaper" || it.name == "standard_light_wallpaper"
        }
        assertEquals(2, standardCases.size)

        for (testCase in standardCases) {
            val scheme = buildLinkpointColorScheme(
                dynamicScheme = testCase.scheme,
                isLight = testCase.isLight,
                layout = LayoutPacks.M3_EXPRESSIVE,
                highContrast = false,
            )
            val label = "${testCase.name} × ${LayoutPacks.M3_EXPRESSIVE.key}"
            assertNotEquals(
                "$label outline must stay distinct from onSurfaceVariant",
                scheme.onSurfaceVariant,
                scheme.outline,
            )
            val hueDelta = ColorContrast.hueDistance(
                ColorContrast.toHsl(scheme.outline).h,
                ColorContrast.toHsl(testCase.scheme.outline).h,
            )
            assertTrue(
                "$label outline must preserve dynamic Monet hue (hueDelta=$hueDelta)",
                hueDelta < 15.0,
            )
            val borderSurfaces = listOf(
                scheme.background,
                scheme.surface,
                scheme.surfaceContainerHigh,
                scheme.surfaceContainerHighest,
                scheme.surfaceBright,
                scheme.surfaceDim,
            )
            for (bg in borderSurfaces) {
                assertContrast("$label outline", scheme.outline, bg, ColorContrast.chromeFloor(false))
            }

            // Translucent input outline is normalized to full opacity
            val translucentScheme = buildLinkpointColorScheme(
                dynamicScheme = testCase.scheme.copy(outline = testCase.scheme.outline.copy(alpha = 0.4f)),
                isLight = testCase.isLight,
                layout = LayoutPacks.M3_EXPRESSIVE,
                highContrast = false,
            )
            assertEquals("$label translucent outline alpha must normalize to 1f", 1f, translucentScheme.outline.alpha, 1e-6f)
            assertEquals("$label translucent outline must match opaque outline", scheme.outline, translucentScheme.outline)

            // High-contrast mode clamps outline to >= 4.5:1 against borderSurfaces + surfaceContainerLow
            val highContrastScheme = buildLinkpointColorScheme(
                dynamicScheme = testCase.scheme,
                isLight = testCase.isLight,
                layout = LayoutPacks.M3_EXPRESSIVE,
                highContrast = true,
            )
            val hcOutlineSurfaces = listOf(
                highContrastScheme.background,
                highContrastScheme.surface,
                highContrastScheme.surfaceContainer,
                highContrastScheme.surfaceContainerHigh,
                highContrastScheme.surfaceContainerHighest,
                highContrastScheme.surfaceBright,
                highContrastScheme.surfaceDim,
                highContrastScheme.surfaceContainerLow,
            )
            for (bg in hcOutlineSurfaces) {
                assertContrast(
                    "$label (highContrast) outline",
                    highContrastScheme.outline,
                    bg,
                    ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )
            }
        }
    }

    @Test
    fun dynamicSurfaceVariantPreservedAndDecoupledFromSurfaceContainerHigh() {
        val standardCases = syntheticCases.filter {
            it.name == "standard_dark_wallpaper" || it.name == "standard_light_wallpaper"
        }
        assertEquals(2, standardCases.size)

        for (testCase in standardCases) {
            val scheme = buildLinkpointColorScheme(
                dynamicScheme = testCase.scheme,
                isLight = testCase.isLight,
                layout = LayoutPacks.M3_EXPRESSIVE,
                highContrast = false,
            )
            val synthesizedBlend = if (testCase.isLight) {
                ColorContrast.blend(scheme.surface, Color.White, 0.45f)
            } else {
                ColorContrast.blend(scheme.background, scheme.surface, 0.45f)
            }
            val label = "${testCase.name} × ${LayoutPacks.M3_EXPRESSIVE.key}"

            assertEquals(
                "$label surfaceVariant must preserve wallpaper-tinted dynamicScheme.surfaceVariant",
                testCase.scheme.surfaceVariant,
                scheme.surfaceVariant,
            )
            assertNotEquals(
                "$label surfaceVariant must not fall back to synthesized blend when distinct",
                synthesizedBlend,
                scheme.surfaceVariant,
            )
            assertNotEquals(
                "$label surfaceVariant must differ from surfaceContainerHigh",
                scheme.surfaceContainerHigh,
                scheme.surfaceVariant,
            )

            // When dynamicScheme.surfaceVariant matches surfaceContainerHigh, fall back to synthesized blend
            val collidingInput = testCase.scheme.copy(surfaceVariant = testCase.scheme.surfaceContainerHigh)
            val decoupledScheme = buildLinkpointColorScheme(
                dynamicScheme = collidingInput,
                isLight = testCase.isLight,
                layout = LayoutPacks.M3_EXPRESSIVE,
                highContrast = false,
            )
            assertNotEquals(
                "$label colliding surfaceVariant must decouple from surfaceContainerHigh",
                decoupledScheme.surfaceContainerHigh,
                decoupledScheme.surfaceVariant,
            )
            assertEquals(
                "$label colliding surfaceVariant must fall back to synthesized blend",
                synthesizedBlend,
                decoupledScheme.surfaceVariant,
            )

            // High-contrast mode clamps mid-tone surfaceVariant and still decouples from surfaceContainerHigh
            val highContrastScheme = buildLinkpointColorScheme(
                dynamicScheme = testCase.scheme,
                isLight = testCase.isLight,
                layout = LayoutPacks.M3_EXPRESSIVE,
                highContrast = true,
            )
            assertNotEquals(
                "$label (highContrast) surfaceVariant must differ from surfaceContainerHigh",
                highContrastScheme.surfaceContainerHigh,
                highContrastScheme.surfaceVariant,
            )
            val hcLuminance = ColorContrast.relativeLuminance(highContrastScheme.surfaceVariant)
            if (testCase.isLight) {
                assertTrue(
                    "$label (highContrast) light surfaceVariant should clamp bright (lum=$hcLuminance)",
                    hcLuminance >= 0.70,
                )
            } else {
                assertTrue(
                    "$label (highContrast) dark surfaceVariant should clamp dark (lum=$hcLuminance)",
                    hcLuminance <= 0.10,
                )
            }
        }
    }

    @Test
    fun dynamicInverseRolesPreservedAndContrastGuardedOnNonVoidLayouts() {
        val standardCases = syntheticCases.filter {
            it.name == "standard_dark_wallpaper" || it.name == "standard_light_wallpaper"
        }
        assertEquals(2, standardCases.size)

        for (testCase in standardCases) {
            val scheme = buildLinkpointColorScheme(
                dynamicScheme = testCase.scheme,
                isLight = testCase.isLight,
                layout = LayoutPacks.M3_EXPRESSIVE,
                highContrast = false,
            )
            val label = "${testCase.name} × ${LayoutPacks.M3_EXPRESSIVE.key}"

            // Exact preservation when dynamic inverse roles already meet WCAG AA
            assertEquals(
                "$label inverseSurface must preserve dynamicScheme.inverseSurface",
                testCase.scheme.inverseSurface,
                scheme.inverseSurface,
            )
            assertEquals(
                "$label inverseOnSurface must preserve dynamicScheme.inverseOnSurface",
                testCase.scheme.inverseOnSurface,
                scheme.inverseOnSurface,
            )
            assertEquals(
                "$label inversePrimary must preserve dynamicScheme.inversePrimary",
                testCase.scheme.inversePrimary,
                scheme.inversePrimary,
            )
            assertNotEquals(
                "$label inverseSurface must not overwrite with onSurface",
                scheme.onSurface,
                scheme.inverseSurface,
            )

            // Translucent input inverse tokens normalize to full opacity and match opaque outputs
            val translucentScheme = buildLinkpointColorScheme(
                dynamicScheme = testCase.scheme.copy(
                    inverseSurface = testCase.scheme.inverseSurface.copy(alpha = 0.45f),
                    inverseOnSurface = testCase.scheme.inverseOnSurface.copy(alpha = 0.35f),
                    inversePrimary = testCase.scheme.inversePrimary.copy(alpha = 0.55f),
                ),
                isLight = testCase.isLight,
                layout = LayoutPacks.M3_EXPRESSIVE,
                highContrast = false,
            )
            assertEquals("$label translucent inverseSurface alpha must normalize to 1f", 1f, translucentScheme.inverseSurface.alpha, 1e-6f)
            assertEquals("$label translucent inverseOnSurface alpha must normalize to 1f", 1f, translucentScheme.inverseOnSurface.alpha, 1e-6f)
            assertEquals("$label translucent inversePrimary alpha must normalize to 1f", 1f, translucentScheme.inversePrimary.alpha, 1e-6f)
            assertEquals("$label translucent inverseSurface must match opaque output", scheme.inverseSurface, translucentScheme.inverseSurface)
            assertEquals("$label translucent inverseOnSurface must match opaque output", scheme.inverseOnSurface, translucentScheme.inverseOnSurface)
            assertEquals("$label translucent inversePrimary must match opaque output", scheme.inversePrimary, translucentScheme.inversePrimary)

            // Mid-tone inverseSurface is clamped with inverted polarity (!effectiveLight) in high-contrast mode
            val midToneInverse = Color(0xFF7B7482)
            val midToneHcScheme = buildLinkpointColorScheme(
                dynamicScheme = testCase.scheme.copy(
                    inverseSurface = midToneInverse,
                    inverseOnSurface = Color(0xFF837C8A),
                    inversePrimary = Color(0xFF857596),
                ),
                isLight = testCase.isLight,
                layout = LayoutPacks.M3_EXPRESSIVE,
                highContrast = true,
            )
            val hcInverseAnchor = if (!testCase.isLight) Color.Black else Color.White
            assertContrast(
                "$label (highContrast) inverseSurface vs inverted anchor",
                hcInverseAnchor,
                midToneHcScheme.inverseSurface,
                ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
            )
            assertContrast(
                "$label (highContrast) inverseOnSurface/inverseSurface",
                midToneHcScheme.inverseOnSurface,
                midToneHcScheme.inverseSurface,
                ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
            )
            assertContrast(
                "$label (highContrast) inversePrimary/inverseSurface",
                midToneHcScheme.inversePrimary,
                midToneHcScheme.inverseSurface,
                ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
            )
            assertEquals("$label (highContrast) inverseSurface alpha must be 1f", 1f, midToneHcScheme.inverseSurface.alpha, 1e-6f)
            assertEquals("$label (highContrast) inverseOnSurface alpha must be 1f", 1f, midToneHcScheme.inverseOnSurface.alpha, 1e-6f)
            assertEquals("$label (highContrast) inversePrimary alpha must be 1f", 1f, midToneHcScheme.inversePrimary.alpha, 1e-6f)
        }

        // Extreme low-contrast schemes clamp inverseOnSurface and inversePrimary to WCAG AA / high-contrast floors
        val lowContrastCases = syntheticCases.filter {
            it.name == "extreme_low_contrast_dark" || it.name == "extreme_low_contrast_light"
        }
        assertEquals(2, lowContrastCases.size)

        for (testCase in lowContrastCases) {
            for (highContrast in listOf(false, true)) {
                val scheme = buildLinkpointColorScheme(
                    dynamicScheme = testCase.scheme,
                    isLight = testCase.isLight,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    highContrast = highContrast,
                )
                val floor = ColorContrast.textFloor(highContrast)
                val label = "${testCase.name} × ${LayoutPacks.M3_EXPRESSIVE.key} (highContrast=$highContrast)"
                assertContrast("$label inverseOnSurface/inverseSurface", scheme.inverseOnSurface, scheme.inverseSurface, floor)
                assertContrast("$label inversePrimary/inverseSurface", scheme.inversePrimary, scheme.inverseSurface, floor)
                assertEquals("$label inverseSurface alpha must be 1f", 1f, scheme.inverseSurface.alpha, 1e-6f)
                assertEquals("$label inverseOnSurface alpha must be 1f", 1f, scheme.inverseOnSurface.alpha, 1e-6f)
                assertEquals("$label inversePrimary alpha must be 1f", 1f, scheme.inversePrimary.alpha, 1e-6f)
            }
        }
    }

    @Test
    fun dynamicVoidLayoutsFallBackToInk2OutlineAndSynthesizedSurfaceVariant() {
        val voidLayouts = LayoutPacks.ALL.filter { it.useVoidBackground }
        assertTrue("Expected at least one void layout pack", voidLayouts.isNotEmpty())

        val standardCases = syntheticCases.filter {
            it.name == "standard_dark_wallpaper" || it.name == "standard_light_wallpaper"
        }
        for (testCase in standardCases) {
            for (layout in voidLayouts) {
                for (highContrast in listOf(false, true)) {
                    val scheme = buildLinkpointColorScheme(
                        dynamicScheme = testCase.scheme,
                        isLight = testCase.isLight,
                        layout = layout,
                        highContrast = highContrast,
                    )
                    val expectedSynthesized = ColorContrast.blend(scheme.background, scheme.surface, 0.45f)
                    val textFloor = ColorContrast.textFloor(highContrast)
                    val expectedInverseOnSurface = ColorContrast.bestOnColor(
                        scheme.onSurface,
                        scheme.background,
                        scheme.surface,
                        textFloor,
                    )
                    val expectedInversePrimary = ColorContrast.ensureMinContrast(
                        scheme.primary,
                        scheme.onSurface,
                        textFloor,
                    )
                    val label = "${testCase.name} × ${layout.key} (highContrast=$highContrast)"
                    assertEquals("$label void outline must fall back to onSurfaceVariant", scheme.onSurfaceVariant, scheme.outline)
                    assertEquals(
                        "$label void surfaceVariant must fall back to synthesized blend",
                        expectedSynthesized,
                        scheme.surfaceVariant,
                    )
                    assertEquals(
                        "$label void inverseSurface must fall back to onSurface",
                        scheme.onSurface,
                        scheme.inverseSurface,
                    )
                    assertEquals(
                        "$label void inverseOnSurface must match deterministic void fallback",
                        expectedInverseOnSurface,
                        scheme.inverseOnSurface,
                    )
                    assertEquals(
                        "$label void inversePrimary must match deterministic void fallback",
                        expectedInversePrimary,
                        scheme.inversePrimary,
                    )
                }
            }
        }
    }

    @Test
    fun materialYouResolvesToDynamicFamilyWithoutAlteringCanonicalPalettes() {
        assertEquals(PaletteFamily.DYNAMIC, Palettes.MATERIAL_YOU.family())
        assertEquals(PaletteFamily.DYNAMIC, Palettes.byKey(Palettes.MATERIAL_YOU_KEY).family())
        assertEquals(64, Palettes.ALL.size)
        assertEquals(64, CanonicalPalettes.FAMILIES.size)
        assertFalse(CanonicalPalettes.FAMILIES.containsKey(Palettes.MATERIAL_YOU_KEY))
    }

    @Test
    fun paletteFromDynamicColorsMapsAll27TokensWithoutStaticPurpleFallback() {
        val nonPurpleCases = listOf(
            false to darkColorScheme(
                primary = Color(0xFF66DBB2),
                onPrimary = Color(0xFF003828),
                primaryContainer = Color(0xFF00513B),
                onPrimaryContainer = Color(0xFF83F8CD),
                secondary = Color(0xFFB3CCC0),
                onSecondary = Color(0xFF1F352C),
                secondaryContainer = Color(0xFF354B42),
                onSecondaryContainer = Color(0xFFCFE9DC),
                tertiary = Color(0xFFA7CCE0),
                onTertiary = Color(0xFF0B3444),
                tertiaryContainer = Color(0xFF264B5C),
                onTertiaryContainer = Color(0xFFC3E8FC),
                background = Color(0xFF0F1512),
                onBackground = Color(0xFFDFE4DF),
                surface = Color(0xFF0F1512),
                onSurface = Color(0xFFDFE4DF),
                surfaceVariant = Color(0xFF404944),
                onSurfaceVariant = Color(0xFFBFC9C2),
                error = Color(0xFFFFB4AB),
                onError = Color(0xFF690005),
                errorContainer = Color(0xFF93000A),
                onErrorContainer = Color(0xFFFFDAD6),
                outline = Color(0xFF89938D),
                outlineVariant = Color(0xFF404944),
                inverseSurface = Color(0xFFDFE4DF),
                inverseOnSurface = Color(0xFF2C322E),
                inversePrimary = Color(0xFF006C50),
                surfaceDim = Color(0xFF0F1512),
                surfaceBright = Color(0xFF343B37),
                surfaceContainerLowest = Color(0xFF0A100D),
                surfaceContainerLow = Color(0xFF171D1A),
                surfaceContainer = Color(0xFF1B211E),
                surfaceContainerHigh = Color(0xFF252B28),
                surfaceContainerHighest = Color(0xFF303633),
            ),
            true to lightColorScheme(
                primary = Color(0xFF006C50),
                onPrimary = Color(0xFFFFFFFF),
                primaryContainer = Color(0xFF83F8CD),
                onPrimaryContainer = Color(0xFF002116),
                secondary = Color(0xFF4C6359),
                onSecondary = Color(0xFFFFFFFF),
                secondaryContainer = Color(0xFFCFE9DC),
                onSecondaryContainer = Color(0xFF092018),
                tertiary = Color(0xFF3F6374),
                onTertiary = Color(0xFFFFFFFF),
                tertiaryContainer = Color(0xFFC3E8FC),
                onTertiaryContainer = Color(0xFF001F2A),
                background = Color(0xFFF5FBF6),
                onBackground = Color(0xFF171D1A),
                surface = Color(0xFFF5FBF6),
                onSurface = Color(0xFF171D1A),
                surfaceVariant = Color(0xFFDBE5DE),
                onSurfaceVariant = Color(0xFF404944),
                error = Color(0xFFBA1A1A),
                onError = Color(0xFFFFFFFF),
                errorContainer = Color(0xFFFFDAD6),
                onErrorContainer = Color(0xFF410002),
                outline = Color(0xFF707973),
                outlineVariant = Color(0xFFBFC9C2),
                inverseSurface = Color(0xFF2C322E),
                inverseOnSurface = Color(0xFFEDF2ED),
                inversePrimary = Color(0xFF66DBB2),
                surfaceDim = Color(0xFFD6DBD7),
                surfaceBright = Color(0xFFF5FBF6),
                surfaceContainerLowest = Color(0xFFFFFFFF),
                surfaceContainerLow = Color(0xFFEFF5F0),
                surfaceContainer = Color(0xFFEAEFEA),
                surfaceContainerHigh = Color(0xFFE4EAE5),
                surfaceContainerHighest = Color(0xFFDFE4DF),
            ),
        )

        for ((isLight, rawDynamic) in nonPurpleCases) {
            val darkTheme = !isLight
            val baseline = Palettes.dynamicFallbackFor(darkTheme = darkTheme)
            val scheme = buildLinkpointColorScheme(
                dynamicScheme = rawDynamic,
                isLight = isLight,
                layout = LayoutPacks.M3_EXPRESSIVE,
            )
            val extra = buildLinkpointExtraColors(
                dynamicScheme = rawDynamic,
                isLight = isLight,
                layout = LayoutPacks.M3_EXPRESSIVE,
                scheme = scheme,
            )
            val dynamicPalette = CustomThemeCodec.paletteFromDynamicColors(
                scheme = scheme,
                extra = extra,
                darkTheme = darkTheme,
            )

            assertEquals(baseline.c.keys, dynamicPalette.c.keys)
            assertEquals(27, dynamicPalette.c.size)

            // 15 editable roles
            assertEquals(scheme.primary, Color(dynamicPalette.c.getValue("pri")))
            assertEquals(scheme.secondary, Color(dynamicPalette.c.getValue("sec")))
            assertEquals(scheme.tertiary, Color(dynamicPalette.c.getValue("sec2")))
            assertEquals(scheme.background, Color(dynamicPalette.c.getValue("bg")))
            assertEquals(scheme.surface, Color(dynamicPalette.c.getValue("surf")))
            assertEquals(scheme.surfaceContainerHigh, Color(dynamicPalette.c.getValue("surf2")))
            assertEquals(scheme.onSurface, Color(dynamicPalette.c.getValue("ink")))
            assertEquals(scheme.onSurfaceVariant, Color(dynamicPalette.c.getValue("ink2")))
            assertEquals(extra.ok, Color(dynamicPalette.c.getValue("ok")))
            assertEquals(extra.warn, Color(dynamicPalette.c.getValue("warn")))
            assertEquals(scheme.error, Color(dynamicPalette.c.getValue("err")))
            assertEquals(scheme.onError, Color(dynamicPalette.c.getValue("onerr")))
            assertEquals(extra.onOk, Color(dynamicPalette.c.getValue("onok")))
            assertEquals(extra.onWarn, Color(dynamicPalette.c.getValue("onwarn")))
            assertEquals(extra.mutedOnSurface, Color(dynamicPalette.c.getValue("muted")))

            // 12 non-editable roles
            assertEquals(scheme.onPrimary, Color(dynamicPalette.c.getValue("onpri")))
            assertEquals(scheme.primaryContainer, Color(dynamicPalette.c.getValue("priC")))
            assertEquals(scheme.onPrimaryContainer, Color(dynamicPalette.c.getValue("onpriC")))
            assertEquals(scheme.onSecondary, Color(dynamicPalette.c.getValue("onsec")))
            assertEquals(extra.badge, Color(dynamicPalette.c.getValue("bdg")))
            assertEquals(extra.onBadge, Color(dynamicPalette.c.getValue("onbdg")))
            assertEquals(extra.info, Color(dynamicPalette.c.getValue("info")))
            assertEquals(scheme.outlineVariant, Color(dynamicPalette.c.getValue("outv")))
            assertEquals(extra.sky1, Color(dynamicPalette.c.getValue("sky1")))
            assertEquals(extra.sky2, Color(dynamicPalette.c.getValue("sky2")))
            assertEquals(extra.ground, Color(dynamicPalette.c.getValue("gnd")))
            assertEquals(extra.ground2, Color(dynamicPalette.c.getValue("gnd2")))

            // All 12 Material 3 ColorScheme overrides are preserved from the dynamic scheme
            val overrides = requireNotNull(dynamicPalette.colorScheme)
            assertEquals(scheme.secondaryContainer, Color(requireNotNull(overrides.secondaryContainer)))
            assertEquals(scheme.onSecondaryContainer, Color(requireNotNull(overrides.onSecondaryContainer)))
            assertEquals(scheme.onTertiary, Color(requireNotNull(overrides.onTertiary)))
            assertEquals(scheme.tertiaryContainer, Color(requireNotNull(overrides.tertiaryContainer)))
            assertEquals(scheme.onTertiaryContainer, Color(requireNotNull(overrides.onTertiaryContainer)))
            assertEquals(scheme.errorContainer, Color(requireNotNull(overrides.errorContainer)))
            assertEquals(scheme.onErrorContainer, Color(requireNotNull(overrides.onErrorContainer)))
            assertEquals(scheme.surfaceVariant, Color(requireNotNull(overrides.surfaceVariant)))
            assertEquals(scheme.outline, Color(requireNotNull(overrides.outline)))
            assertEquals(scheme.inverseSurface, Color(requireNotNull(overrides.inverseSurface)))
            assertEquals(scheme.inverseOnSurface, Color(requireNotNull(overrides.inverseOnSurface)))
            assertEquals(scheme.inversePrimary, Color(requireNotNull(overrides.inversePrimary)))

            // None of the non-purple dynamic backdrop/badge/info roles remain at static purple baseline
            assertNotEquals(baseline.c["priC"], dynamicPalette.c["priC"])
            assertNotEquals(baseline.c["bdg"], dynamicPalette.c["bdg"])
            assertNotEquals(baseline.c["info"], dynamicPalette.c["info"])
            assertNotEquals(baseline.c["sky1"], dynamicPalette.c["sky1"])
            assertNotEquals(baseline.c["sky2"], dynamicPalette.c["sky2"])
            assertNotEquals(baseline.c["gnd"], dynamicPalette.c["gnd"])
            assertNotEquals(baseline.c["gnd2"], dynamicPalette.c["gnd2"])
        }
    }

    @Test
    fun paletteFromDynamicColorsAndContrastAuditMatchLiveSchemeAcrossColorVisionModes() {
        val standardCases = syntheticCases.filter {
            it.name == "standard_dark_wallpaper" || it.name == "standard_light_wallpaper"
        }
        for (testCase in standardCases) {
            for (mode in ColorVisionMode.entries) {
                val liveScheme = buildLinkpointColorScheme(
                    dynamicScheme = testCase.scheme,
                    isLight = testCase.isLight,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    highContrast = false,
                    colorVisionMode = mode,
                )
                val liveExtra = buildLinkpointExtraColors(
                    dynamicScheme = testCase.scheme,
                    isLight = testCase.isLight,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    scheme = liveScheme,
                    highContrast = false,
                    colorVisionMode = mode,
                )
                val studioPalette = CustomThemeCodec.paletteFromDynamicColors(
                    scheme = liveScheme,
                    extra = liveExtra,
                    darkTheme = !testCase.isLight,
                )
                val draft = CustomThemeCodec.themeFromPalette(studioPalette, name = studioPalette.name)
                val label = "${testCase.name} × $mode"

                assertEquals("$label pri", CustomThemeCodec.colorToHex(liveScheme.primary), draft.colors["pri"])
                assertEquals("$label sec", CustomThemeCodec.colorToHex(liveScheme.secondary), draft.colors["sec"])
                assertEquals("$label ok", CustomThemeCodec.colorToHex(liveExtra.ok), draft.colors["ok"])
                assertEquals("$label warn", CustomThemeCodec.colorToHex(liveExtra.warn), draft.colors["warn"])
                assertEquals("$label err", CustomThemeCodec.colorToHex(liveScheme.error), draft.colors["err"])
                assertEquals("$label onok", CustomThemeCodec.colorToHex(liveExtra.onOk), draft.colors["onok"])
                assertEquals("$label onwarn", CustomThemeCodec.colorToHex(liveExtra.onWarn), draft.colors["onwarn"])
                assertEquals("$label onerr", CustomThemeCodec.colorToHex(liveScheme.onError), draft.colors["onerr"])

                val audit = CustomThemeCodec.auditRenderedThemeContrast(
                    draftColors = draft.colors,
                    basePalette = studioPalette,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    highContrast = false,
                    colorVisionMode = mode,
                )
                assertTrue(
                    "$label expected zero rendered contrast warnings on unmodified Material You draft, got ${audit.renderedWarnings}",
                    audit.renderedWarnings.isEmpty(),
                )
                assertTrue(
                    "$label expected zero adjusted edit warnings on unmodified Material You draft, got ${audit.adjustedUserEditWarnings}",
                    audit.adjustedUserEditWarnings.isEmpty(),
                )
            }
        }
    }

    @Test
    fun mergeWithPalettePreservesDynamicNonEditableRolesAndRecomputesContrastSafeOnAccents() {
        val rawEmeraldDark = darkColorScheme(
            primary = Color(0xFF66DBB2),
            onPrimary = Color(0xFF003828),
            primaryContainer = Color(0xFF00513B),
            onPrimaryContainer = Color(0xFF83F8CD),
            secondary = Color(0xFFB3CCC0),
            onSecondary = Color(0xFF1F352C),
            secondaryContainer = Color(0xFF354B42),
            onSecondaryContainer = Color(0xFFCFE9DC),
            tertiary = Color(0xFFA7CCE0),
            onTertiary = Color(0xFF0B3444),
            tertiaryContainer = Color(0xFF264B5C),
            onTertiaryContainer = Color(0xFFC3E8FC),
            background = Color(0xFF0F1512),
            onBackground = Color(0xFFDFE4DF),
            surface = Color(0xFF0F1512),
            onSurface = Color(0xFFDFE4DF),
            surfaceVariant = Color(0xFF404944),
            onSurfaceVariant = Color(0xFFBFC9C2),
            error = Color(0xFFFFB4AB),
            onError = Color(0xFF690005),
            errorContainer = Color(0xFF93000A),
            onErrorContainer = Color(0xFFFFDAD6),
            outline = Color(0xFF89938D),
            outlineVariant = Color(0xFF404944),
            inverseSurface = Color(0xFFDFE4DF),
            inverseOnSurface = Color(0xFF2C322E),
            inversePrimary = Color(0xFF006C50),
            surfaceDim = Color(0xFF0F1512),
            surfaceBright = Color(0xFF343B37),
            surfaceContainerLowest = Color(0xFF0A100D),
            surfaceContainerLow = Color(0xFF171D1A),
            surfaceContainer = Color(0xFF1B211E),
            surfaceContainerHigh = Color(0xFF252B28),
            surfaceContainerHighest = Color(0xFF303633),
        )
        val staticPurpleFallback = Palettes.dynamicFallbackFor(darkTheme = true)
        val dynamicScheme = buildLinkpointColorScheme(
            dynamicScheme = rawEmeraldDark,
            isLight = false,
            layout = LayoutPacks.M3_EXPRESSIVE,
        )
        val dynamicExtra = buildLinkpointExtraColors(
            dynamicScheme = rawEmeraldDark,
            isLight = false,
            layout = LayoutPacks.M3_EXPRESSIVE,
            scheme = dynamicScheme,
        )
        val dynamicBase = CustomThemeCodec.paletteFromDynamicColors(
            scheme = dynamicScheme,
            extra = dynamicExtra,
            darkTheme = true,
        )

        // Fork Material You and change only primary to a deep navy that clashes with dark onPrimary (0xFF003828)
        val draftColors = CustomThemeCodec.fallbackColorsForPalette(dynamicBase).toMutableMap().apply {
            put("pri", "#102040")
        }
        val mergedPriOnly = CustomThemeCodec.mergeWithPalette(
            base = dynamicBase,
            customTheme = CustomTheme(
                version = CustomThemeCodec.SCHEMA_VERSION,
                active = true,
                name = "Emerald Fork",
                colors = draftColors,
            ),
        )

        // Non-editable dynamic roles stay on live emerald tokens instead of reverting to static purple
        for (role in listOf("bdg", "onbdg", "info", "sky1", "sky2", "gnd", "gnd2")) {
            assertEquals("Expected dynamic $role preserved", dynamicBase.c[role], mergedPriOnly.c[role])
            assertNotEquals("Expected $role not to revert to static purple", staticPurpleFallback.c[role], mergedPriOnly.c[role])
        }
        // Unchanged secondary keeps dynamic onsec
        assertEquals(dynamicBase.c["onsec"], mergedPriOnly.c["onsec"])
        // Changed primary recomputes contrast-safe onpri
        assertNotEquals(dynamicBase.c["onpri"], mergedPriOnly.c["onpri"])
        assertContrast(
            "merged onpri/pri",
            Color(mergedPriOnly.c.getValue("onpri")),
            Color(mergedPriOnly.c.getValue("pri")),
            ColorContrast.WCAG_AA_TEXT,
        )

        // Changing secondary to a dark plum that clashes with dark onSecondary (0xFF1F352C) recomputes onsec
        val secEditedColors = draftColors.toMutableMap().apply {
            put("sec", "#241236")
        }
        val mergedBoth = CustomThemeCodec.mergeWithPalette(
            base = dynamicBase,
            customTheme = CustomTheme(
                version = CustomThemeCodec.SCHEMA_VERSION,
                active = true,
                name = "Emerald Fork 2",
                colors = secEditedColors,
            ),
        )
        assertNotEquals(dynamicBase.c["onsec"], mergedBoth.c["onsec"])
        assertContrast(
            "merged onsec/sec",
            Color(mergedBoth.c.getValue("onsec")),
            Color(mergedBoth.c.getValue("sec")),
            ColorContrast.WCAG_AA_TEXT,
        )

        // Rendered runtime schemes across all layout packs (including OLED Void) & high contrast keep WCAG floors
        for (layout in LayoutPacks.ALL) {
            for (highContrast in listOf(false, true)) {
                val renderedScheme = buildLinkpointColorScheme(
                    palette = mergedPriOnly,
                    layout = layout,
                    highContrast = highContrast,
                )
                val renderedExtra = buildLinkpointExtraColors(
                    palette = mergedPriOnly,
                    layout = layout,
                    scheme = renderedScheme,
                    highContrast = highContrast,
                )
                val textFloor = ColorContrast.textFloor(highContrast)
                val label = "emerald_fork × ${layout.key} (hc=$highContrast)"
                assertEquals("$label sky1", dynamicExtra.sky1, renderedExtra.sky1)
                assertEquals("$label sky2", dynamicExtra.sky2, renderedExtra.sky2)
                assertEquals("$label ground", dynamicExtra.ground, renderedExtra.ground)
                assertEquals("$label ground2", dynamicExtra.ground2, renderedExtra.ground2)
                assertContrast("$label onPrimary/primary", renderedScheme.onPrimary, renderedScheme.primary, textFloor)
                assertContrast("$label onSecondary/secondary", renderedScheme.onSecondary, renderedScheme.secondary, textFloor)
                assertContrast("$label onBadge/badge", renderedExtra.onBadge, renderedExtra.badge, textFloor)
                assertContrast("$label onSurface/surface", renderedScheme.onSurface, renderedScheme.surface, textFloor)
            }
        }
    }

    @Test
    fun dynamicFallbackBaseMergesCustomThemeCleanlyForApi29To30() {
        for (darkTheme in listOf(true, false)) {
            val fallbackBase = Palettes.dynamicFallbackFor(darkTheme = darkTheme)
            val customColors = CustomThemeCodec.fallbackColorsForPalette(fallbackBase).toMutableMap().apply {
                put("pri", if (darkTheme) "#1B2E4B" else "#FDE68A")
                put("sec", if (darkTheme) "#2E1A47" else "#E2E8F0")
            }
            val merged = CustomThemeCodec.mergeWithPalette(
                base = fallbackBase,
                customTheme = CustomTheme(
                    version = CustomThemeCodec.SCHEMA_VERSION,
                    active = true,
                    name = "API 29-30 Fork",
                    colors = customColors,
                ),
            )
            assertContrast(
                "fallback merged onpri/pri (dark=$darkTheme)",
                Color(merged.c.getValue("onpri")),
                Color(merged.c.getValue("pri")),
                ColorContrast.WCAG_AA_TEXT,
            )
            assertContrast(
                "fallback merged onsec/sec (dark=$darkTheme)",
                Color(merged.c.getValue("onsec")),
                Color(merged.c.getValue("sec")),
                ColorContrast.WCAG_AA_TEXT,
            )
            val scheme = buildLinkpointColorScheme(palette = merged, layout = LayoutPacks.M3_EXPRESSIVE)
            val extra = buildLinkpointExtraColors(palette = merged, layout = LayoutPacks.M3_EXPRESSIVE, scheme = scheme)
            assertContrast("fallback scheme onPrimary/primary", scheme.onPrimary, scheme.primary, ColorContrast.WCAG_AA_TEXT)
            assertContrast("fallback scheme onSecondary/secondary", scheme.onSecondary, scheme.secondary, ColorContrast.WCAG_AA_TEXT)
            assertContrast("fallback extra onBadge/badge", extra.onBadge, extra.badge, ColorContrast.WCAG_AA_TEXT)
        }
    }

    @Test
    fun nonPurpleDynamicWallpapersHarmonizeOkInfoAndBackdropTokensWithoutPurpleLeaks() {
        val nonPurpleCases = syntheticCases.filter {
            it.name.startsWith("forest_green_") ||
                it.name.startsWith("ocean_blue_") ||
                it.name.startsWith("warm_amber_")
        }
        assertEquals(6, nonPurpleCases.size)

        val staticPurpleTokens = setOf(
            Color(0xFF6750A4),
            Color(0xFFD0BCFF),
            Color(0xFF7D5260),
            Color(0xFFEFB8C8),
            Color(0xFFEADDFF),
            Color(0xFF4F378B),
            Color(0xFF381E72),
        )

        for (testCase in nonPurpleCases) {
            for (highContrast in listOf(false, true)) {
                val scheme = buildLinkpointColorScheme(
                    dynamicScheme = testCase.scheme,
                    isLight = testCase.isLight,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    highContrast = highContrast,
                )
                val extra = buildLinkpointExtraColors(
                    dynamicScheme = testCase.scheme,
                    isLight = testCase.isLight,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    scheme = scheme,
                    highContrast = highContrast,
                )
                val label = "${testCase.name} (highContrast=$highContrast)"

                // ok must stay in the semantic green hue band and never leak static M3 purple
                val okHue = ColorContrast.toHsl(extra.ok).h
                assertTrue(
                    "$label extra.ok hue ($okHue) must stay in semantic green band " +
                        "[${ColorContrast.SEMANTIC_GREEN_HUE_MIN}, ${ColorContrast.SEMANTIC_GREEN_HUE_MAX}]",
                    okHue in ColorContrast.SEMANTIC_GREEN_HUE_MIN..ColorContrast.SEMANTIC_GREEN_HUE_MAX,
                )
                assertFalse("$label extra.ok must not leak static M3 purple", extra.ok in staticPurpleTokens)

                // info must track dynamicScheme.tertiary (lightly blended with primary), not static M3 baseline info
                val expectedRawInfo = ColorContrast.blend(
                    testCase.scheme.tertiary,
                    testCase.scheme.primary,
                    0.18f,
                )
                val infoHueDist = ColorContrast.hueDistance(
                    ColorContrast.toHsl(extra.info).h,
                    ColorContrast.toHsl(expectedRawInfo).h,
                )
                assertTrue(
                    "$label extra.info must track dynamicScheme.tertiary blend (hueDist=$infoHueDist)",
                    infoHueDist <= 12,
                )
                assertFalse("$label extra.info must not leak static M3 baseline", extra.info in staticPurpleTokens)

                // sky1, sky2, ground, ground2 must come directly from dynamicScheme containers/surfaces
                assertEquals("$label sky1 must match dynamicScheme.primaryContainer", testCase.scheme.primaryContainer, extra.sky1)
                assertEquals("$label sky2 must match dynamicScheme.secondaryContainer", testCase.scheme.secondaryContainer, extra.sky2)
                assertEquals("$label ground must match dynamicScheme.surfaceContainerLow", testCase.scheme.surfaceContainerLow, extra.ground)
                assertEquals("$label ground2 must match dynamicScheme.surfaceContainerHighest", testCase.scheme.surfaceContainerHighest, extra.ground2)
                assertFalse("$label sky1 must not leak static M3 purple", extra.sky1 in staticPurpleTokens)
                assertFalse("$label sky2 must not leak static M3 purple", extra.sky2 in staticPurpleTokens)
            }
        }
    }

    @Test
    fun colorVisionModesOverrideDynamicOkAndInfoHarmonization() {
        val nonPurpleCases = syntheticCases.filter {
            it.name == "ocean_blue_dark_wallpaper" || it.name == "warm_amber_light_wallpaper"
        }
        assertEquals(2, nonPurpleCases.size)

        val cvdModes = listOf(
            ColorVisionMode.PROTANOPIA,
            ColorVisionMode.DEUTERANOPIA,
            ColorVisionMode.TRITANOPIA,
        )
        for (testCase in nonPurpleCases) {
            for (mode in cvdModes) {
                val scheme = buildLinkpointColorScheme(
                    dynamicScheme = testCase.scheme,
                    isLight = testCase.isLight,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    colorVisionMode = mode,
                )
                val extra = buildLinkpointExtraColors(
                    dynamicScheme = testCase.scheme,
                    isLight = testCase.isLight,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    scheme = scheme,
                    colorVisionMode = mode,
                )
                val offExtra = buildLinkpointExtraColors(
                    dynamicScheme = testCase.scheme,
                    isLight = testCase.isLight,
                    layout = LayoutPacks.M3_EXPRESSIVE,
                    colorVisionMode = ColorVisionMode.OFF,
                )
                val label = "${testCase.name} × ${mode.name}"
                assertNotEquals("$label CVD ok must override dynamic harmonized ok", offExtra.ok, extra.ok)
                assertNotEquals("$label CVD info must override dynamic tertiary info", offExtra.info, extra.info)
                assertTrue(
                    "$label CVD ok/error must stay distinct under simulated $mode",
                    ColorContrast.isCvdStatusPairDistinct(extra.ok, scheme.error, mode),
                )
                assertTrue(
                    "$label CVD ok/warn must stay distinct under simulated $mode",
                    ColorContrast.isCvdStatusPairDistinct(extra.ok, extra.warn, mode),
                )
            }
        }
    }

    @Test
    fun staticMaterialDesignFallbackPalettesSeparateOkFromPrimaryPurple() {
        for (darkTheme in listOf(false, true)) {
            val fallback = Palettes.dynamicFallbackFor(darkTheme = darkTheme)
            val pri = Color(fallback.c.getValue("pri"))
            val ok = Color(fallback.c.getValue("ok"))
            val okHue = ColorContrast.toHsl(ok).h
            val label = fallback.key

            assertNotEquals("$label static ok must differ from primary purple", pri, ok)
            assertTrue(
                "$label static ok hue ($okHue) must stay in semantic green band " +
                    "[${ColorContrast.SEMANTIC_GREEN_HUE_MIN}, ${ColorContrast.SEMANTIC_GREEN_HUE_MAX}]",
                okHue in ColorContrast.SEMANTIC_GREEN_HUE_MIN..ColorContrast.SEMANTIC_GREEN_HUE_MAX,
            )

            val scheme = buildLinkpointColorScheme(fallback, LayoutPacks.M3_EXPRESSIVE)
            val extra = buildLinkpointExtraColors(fallback, LayoutPacks.M3_EXPRESSIVE, scheme)
            assertContrast("$label extra.ok on bg", extra.ok, scheme.background, ColorContrast.WCAG_AA_TEXT)
            assertContrast("$label extra.onOk on extra.ok", extra.onOk, extra.ok, ColorContrast.WCAG_AA_TEXT)
            assertTrue(
                "$label static status triad must stay distinct",
                ColorContrast.isStatusTriadDistinct(extra.ok, extra.warn, scheme.error),
            )
        }
    }

    @Test
    fun harmonizeSemanticGreenStaysInsideSemanticGreenBandAcrossAllPrimaryHues() {
        for (isLight in listOf(false, true)) {
            val neutralResult = ColorContrast.harmonizeSemanticGreen(
                primary = Color(0xFF808080),
                isLight = isLight,
            )
            val neutralHue = ColorContrast.toHsl(neutralResult).h
            assertTrue(
                "Achromatic primary (isLight=$isLight) hue ($neutralHue) must stay in green band",
                neutralHue in ColorContrast.SEMANTIC_GREEN_HUE_MIN..ColorContrast.SEMANTIC_GREEN_HUE_MAX,
            )

            for (primaryHue in 0 until 360 step 10) {
                val primary = ColorContrast.fromHsl(primaryHue.toDouble(), 0.75, if (isLight) 0.42 else 0.72)
                val harmonized = ColorContrast.harmonizeSemanticGreen(primary = primary, isLight = isLight)
                val h = ColorContrast.toHsl(harmonized).h
                assertTrue(
                    "Harmonized green for primaryHue=$primaryHue (isLight=$isLight) hue=$h out of band",
                    h in ColorContrast.SEMANTIC_GREEN_HUE_MIN..ColorContrast.SEMANTIC_GREEN_HUE_MAX,
                )
            }

            // Blue primary shifts cooler than amber primary
            val towardBlue = ColorContrast.harmonizeSemanticGreen(Color(0xFF0061A4), isLight = isLight)
            val towardAmber = ColorContrast.harmonizeSemanticGreen(Color(0xFF825500), isLight = isLight)
            assertTrue(
                "Blue primary (isLight=$isLight) should harmonize green cooler than amber primary",
                ColorContrast.toHsl(towardBlue).h > ColorContrast.toHsl(towardAmber).h,
            )
        }
    }

    @Test
    fun dynamicColorSchemesBadgeMeetsContrastFloorAcrossExtendedSurfaces() {
        val voidLayout = LayoutPacks.ALL.first { it.useVoidBackground }
        val nonVoidLayout = LayoutPacks.M3_EXPRESSIVE

        for (testCase in syntheticCases) {
            for (layout in listOf(nonVoidLayout, voidLayout)) {
                for (highContrast in listOf(false, true)) {
                    val scheme = buildLinkpointColorScheme(
                        dynamicScheme = testCase.scheme,
                        isLight = testCase.isLight,
                        layout = layout,
                        highContrast = highContrast,
                    )
                    val extra = buildLinkpointExtraColors(
                        dynamicScheme = testCase.scheme,
                        isLight = testCase.isLight,
                        layout = layout,
                        scheme = scheme,
                        highContrast = highContrast,
                    )
                    val textFloor = ColorContrast.textFloor(highContrast)
                    val badgeFloor = if (highContrast) textFloor else ColorContrast.chromeFloor(false)
                    val label = "${testCase.name} × ${layout.key} (highContrast=$highContrast)"

                    val extendedSurfaces = listOf(
                        "background" to scheme.background,
                        "surface" to scheme.surface,
                        "surfaceContainerLow" to scheme.surfaceContainerLow,
                        "surfaceContainer" to scheme.surfaceContainer,
                        "surfaceContainerHigh" to scheme.surfaceContainerHigh,
                        "surfaceContainerHighest" to scheme.surfaceContainerHighest,
                        "surfaceDim" to scheme.surfaceDim,
                        "surfaceBright" to scheme.surfaceBright,
                        "surfaceVariant" to scheme.surfaceVariant,
                    )
                    for ((surfaceName, surfaceColor) in extendedSurfaces) {
                        assertContrast(
                            "$label badge/$surfaceName",
                            extra.badge,
                            surfaceColor,
                            badgeFloor,
                        )
                    }
                    assertContrast("$label onBadge/badge", extra.onBadge, extra.badge, textFloor)
                }
            }
        }
    }

    @Test
    fun mergeWithPalettePreservesUntouchedDynamicColorSchemeOverridesAndSelectivelyInvalidates() {
        val testCase = syntheticCases.first { it.name == "forest_green_dark_wallpaper" }
        val dynamicScheme = buildLinkpointColorScheme(
            dynamicScheme = testCase.scheme,
            isLight = false,
            layout = LayoutPacks.M3_EXPRESSIVE,
        )
        val dynamicExtra = buildLinkpointExtraColors(
            dynamicScheme = testCase.scheme,
            isLight = false,
            layout = LayoutPacks.M3_EXPRESSIVE,
            scheme = dynamicScheme,
        )
        val dynamicBase = CustomThemeCodec.paletteFromDynamicColors(
            scheme = dynamicScheme,
            extra = dynamicExtra,
            darkTheme = true,
        )
        val baseOverrides = requireNotNull(dynamicBase.colorScheme)
        val baseDraft = CustomThemeCodec.fallbackColorsForPalette(dynamicBase)

        fun forkWith(vararg edits: Pair<String, String>): PaletteDef = CustomThemeCodec.mergeWithPalette(
            base = dynamicBase,
            customTheme = CustomTheme(
                version = CustomThemeCodec.SCHEMA_VERSION,
                active = true,
                name = "Dynamic Fork",
                colors = baseDraft.toMutableMap().apply { putAll(edits) },
            ),
        )

        fun assertTonalSurfacesEqual(label: String, expected: PaletteDef, actual: PaletteDef) {
            assertEquals("$label surfaceDim", expected.surfaceDim, actual.surfaceDim)
            assertEquals("$label surfaceContainerLowest", expected.surfaceContainerLowest, actual.surfaceContainerLowest)
            assertEquals("$label surfaceContainerLow", expected.surfaceContainerLow, actual.surfaceContainerLow)
            assertEquals("$label surfaceContainer", expected.surfaceContainer, actual.surfaceContainer)
            assertEquals("$label surfaceContainerHigh", expected.surfaceContainerHigh, actual.surfaceContainerHigh)
            assertEquals("$label surfaceContainerHighest", expected.surfaceContainerHighest, actual.surfaceContainerHighest)
            assertEquals("$label surfaceBright", expected.surfaceBright, actual.surfaceBright)
        }

        // Editing only pri clears inversePrimary while keeping all 11 other dynamic overrides,
        // all 7 dynamic tonal surfaces, and outv; priC and onpriC are recomputed.
        val priFork = forkWith("pri" to "#102040")
        assertEquals(baseOverrides.copy(inversePrimary = null), priFork.colorScheme)
        assertTonalSurfacesEqual("priFork", dynamicBase, priFork)
        assertEquals(dynamicBase.c["outv"], priFork.c["outv"])
        assertNotEquals(dynamicBase.c["priC"], priFork.c["priC"])
        val priScheme = buildLinkpointColorScheme(palette = priFork, layout = LayoutPacks.M3_EXPRESSIVE)
        assertEquals(dynamicScheme.secondaryContainer, priScheme.secondaryContainer)
        assertEquals(dynamicScheme.onSecondaryContainer, priScheme.onSecondaryContainer)
        assertEquals(dynamicScheme.onTertiary, priScheme.onTertiary)
        assertEquals(dynamicScheme.tertiaryContainer, priScheme.tertiaryContainer)
        assertEquals(dynamicScheme.onTertiaryContainer, priScheme.onTertiaryContainer)
        assertEquals(dynamicScheme.errorContainer, priScheme.errorContainer)
        assertEquals(dynamicScheme.onErrorContainer, priScheme.onErrorContainer)
        assertEquals(dynamicScheme.surfaceVariant, priScheme.surfaceVariant)
        assertEquals(dynamicScheme.outline, priScheme.outline)
        assertEquals(dynamicScheme.outlineVariant, priScheme.outlineVariant)
        assertEquals(dynamicScheme.inverseSurface, priScheme.inverseSurface)
        assertEquals(dynamicScheme.inverseOnSurface, priScheme.inverseOnSurface)
        assertEquals(dynamicScheme.surfaceDim, priScheme.surfaceDim)
        assertEquals(dynamicScheme.surfaceContainerLowest, priScheme.surfaceContainerLowest)
        assertEquals(dynamicScheme.surfaceContainerLow, priScheme.surfaceContainerLow)
        assertEquals(dynamicScheme.surfaceContainer, priScheme.surfaceContainer)
        assertEquals(dynamicScheme.surfaceContainerHigh, priScheme.surfaceContainerHigh)
        assertEquals(dynamicScheme.surfaceContainerHighest, priScheme.surfaceContainerHighest)
        assertEquals(dynamicScheme.surfaceBright, priScheme.surfaceBright)
        assertContrast("priFork inversePrimary/inverseSurface", priScheme.inversePrimary, priScheme.inverseSurface, ColorContrast.WCAG_AA_TEXT)

        // Editing only sec preserves all 7 dynamic tonal surfaces plus priC, onpriC, and outv
        val secFork = forkWith("sec" to "#8899AA")
        assertEquals(
            baseOverrides.copy(secondaryContainer = null, onSecondaryContainer = null),
            secFork.colorScheme,
        )
        assertTonalSurfacesEqual("secFork", dynamicBase, secFork)
        assertEquals(dynamicBase.c["priC"], secFork.c["priC"])
        assertEquals(dynamicBase.c["onpriC"], secFork.c["onpriC"])
        assertEquals(dynamicBase.c["outv"], secFork.c["outv"])

        // Selective invalidation per driving token group
        assertEquals(
            baseOverrides.copy(onTertiary = null, tertiaryContainer = null, onTertiaryContainer = null),
            forkWith("sec2" to "#77AACC").colorScheme,
        )
        assertEquals(
            baseOverrides.copy(errorContainer = null, onErrorContainer = null),
            forkWith("err" to "#FF6B6B").colorScheme,
        )

        val surf2Fork = forkWith("surf2" to "#202A24")
        assertEquals(
            baseOverrides.copy(surfaceVariant = null),
            surf2Fork.colorScheme,
        )
        assertNotEquals(dynamicBase.surfaceContainerHigh, surf2Fork.surfaceContainerHigh)
        assertEquals(dynamicBase.c["priC"], surf2Fork.c["priC"])
        assertEquals(dynamicBase.c["onpriC"], surf2Fork.c["onpriC"])
        assertEquals(dynamicBase.c["outv"], surf2Fork.c["outv"])

        val ink2Fork = forkWith("ink2" to "#B8C4BA")
        assertEquals(
            baseOverrides.copy(outline = null),
            ink2Fork.colorScheme,
        )
        assertTonalSurfacesEqual("ink2Fork", dynamicBase, ink2Fork)
        assertEquals(dynamicBase.c["priC"], ink2Fork.c["priC"])
        assertNotEquals(dynamicBase.c["outv"], ink2Fork.c["outv"])

        val bgFork = forkWith("bg" to "#0B110D")
        assertEquals(
            baseOverrides.copy(surfaceVariant = null, inverseSurface = null, inverseOnSurface = null),
            bgFork.colorScheme,
        )
        assertNotEquals(dynamicBase.surfaceDim, bgFork.surfaceDim)
        assertNotEquals(dynamicBase.surfaceContainerLowest, bgFork.surfaceContainerLowest)
        assertEquals(dynamicBase.c["priC"], bgFork.c["priC"])
        assertEquals(dynamicBase.c["outv"], bgFork.c["outv"])

        val surfFork = forkWith("surf" to "#141C16")
        assertEquals(
            baseOverrides.copy(surfaceVariant = null, inverseSurface = null, inverseOnSurface = null),
            surfFork.colorScheme,
        )
        assertNotEquals(dynamicBase.surfaceContainerLow, surfFork.surfaceContainerLow)
        assertNotEquals(dynamicBase.c["priC"], surfFork.c["priC"])
        assertNotEquals(dynamicBase.c["outv"], surfFork.c["outv"])

        val inkFork = forkWith("ink" to "#F2F7F3")
        assertEquals(
            baseOverrides.copy(outline = null, inverseSurface = null, inverseOnSurface = null),
            inkFork.colorScheme,
        )
        assertTonalSurfacesEqual("inkFork", dynamicBase, inkFork)
        assertEquals(dynamicBase.c["priC"], inkFork.c["priC"])

        // Polarity flip (dark -> light) without editing surf2 still invalidates all tonal surfaces and containers
        val polarityFlipped = forkWith("bg" to "#F6FAF7", "surf" to "#FFFFFF", "ink" to "#141C16", "ink2" to "#3D4A40")
        assertTrue("Expected polarity flip to light", polarityFlipped.light)
        assertNull("Polarity flip must clear all colorScheme overrides", polarityFlipped.colorScheme)
        assertNotEquals(dynamicBase.surfaceDim, polarityFlipped.surfaceDim)
        assertNotEquals(dynamicBase.surfaceContainerLowest, polarityFlipped.surfaceContainerLowest)
        assertNotEquals(dynamicBase.surfaceContainerLow, polarityFlipped.surfaceContainerLow)
        assertNotEquals(dynamicBase.surfaceContainer, polarityFlipped.surfaceContainer)
        assertNotEquals(dynamicBase.surfaceContainerHigh, polarityFlipped.surfaceContainerHigh)
        assertNotEquals(dynamicBase.surfaceContainerHighest, polarityFlipped.surfaceContainerHighest)
        assertNotEquals(dynamicBase.surfaceBright, polarityFlipped.surfaceBright)
        assertNotEquals(dynamicBase.c["priC"], polarityFlipped.c["priC"])
        assertNotEquals(dynamicBase.c["outv"], polarityFlipped.c["outv"])
        val flippedScheme = buildLinkpointColorScheme(palette = polarityFlipped, layout = LayoutPacks.M3_EXPRESSIVE)
        assertContrast("flipped onSurface/surface", flippedScheme.onSurface, flippedScheme.surface, ColorContrast.WCAG_AA_TEXT)
        assertContrast("flipped inverseOnSurface/inverseSurface", flippedScheme.inverseOnSurface, flippedScheme.inverseSurface, ColorContrast.WCAG_AA_TEXT)

        // Explicit customTheme.colors overrides for priC, onpriC, and outv are honored even when driving tokens change
        val explicitOverridesFork = forkWith(
            "pri" to "#102040",
            "surf" to "#141C16",
            "ink2" to "#B8C4BA",
            "priC" to "#223344",
            "onpriC" to "#F1F5F9",
            "outv" to "#556677",
        )
        assertEquals(0xFF223344L, explicitOverridesFork.c["priC"])
        assertEquals(0xFFF1F5F9L, explicitOverridesFork.c["onpriC"])
        assertEquals(0xFF556677L, explicitOverridesFork.c["outv"])

        // Missing base tonal surfaces or container tokens fall back to deriveCustomSurfaceTokens
        val sparseBase = PaletteDef(
            key = dynamicBase.key,
            name = dynamicBase.name,
            light = dynamicBase.light,
            note = dynamicBase.note,
            c = dynamicBase.c - setOf("priC", "onpriC", "outv"),
            surfaceDim = null,
            surfaceContainerLowest = dynamicBase.surfaceContainerLowest,
            surfaceContainerLow = dynamicBase.surfaceContainerLow,
            surfaceContainer = dynamicBase.surfaceContainer,
            surfaceContainerHigh = null,
            surfaceContainerHighest = dynamicBase.surfaceContainerHighest,
            surfaceBright = dynamicBase.surfaceBright,
            effects = dynamicBase.effects,
            desktopAdaptation = dynamicBase.desktopAdaptation,
            colorScheme = dynamicBase.colorScheme,
        )
        val sparseFork = CustomThemeCodec.mergeWithPalette(
            base = sparseBase,
            customTheme = CustomTheme(
                version = CustomThemeCodec.SCHEMA_VERSION,
                active = true,
                name = "Sparse Fork",
                colors = baseDraft.toMutableMap().apply { put("sec", "#8899AA") },
            ),
        )
        assertNotNull(sparseFork.surfaceDim)
        assertNotNull(sparseFork.surfaceContainerHigh)
        assertEquals(dynamicBase.surfaceContainerLowest, sparseFork.surfaceContainerLowest)
        assertEquals(dynamicBase.surfaceContainerHighest, sparseFork.surfaceContainerHighest)
        assertNotNull(sparseFork.c["priC"])
        assertNotNull(sparseFork.c["onpriC"])
        assertNotNull(sparseFork.c["outv"])
    }

    @Test
    fun mergeWithPalettePreservesMaterialDesignDarkCanonicalContainersOnAccentEdit() {
        val base = Palettes.requireByKey("material_design_dark")
        assertEquals(0xFF2B2930L, base.surfaceContainerHigh)
        assertEquals(0xFF36343BL, base.surfaceContainerHighest)

        val baseDraft = CustomThemeCodec.fallbackColorsForPalette(base)
        val accentFork = CustomThemeCodec.mergeWithPalette(
            base = base,
            customTheme = CustomTheme(
                version = CustomThemeCodec.SCHEMA_VERSION,
                active = true,
                name = "M3 Dark Accent Fork",
                colors = baseDraft.toMutableMap().apply { put("sec", "#8AB4F8") },
            ),
        )

        assertEquals(base.surfaceDim, accentFork.surfaceDim)
        assertEquals(base.surfaceContainerLowest, accentFork.surfaceContainerLowest)
        assertEquals(base.surfaceContainerLow, accentFork.surfaceContainerLow)
        assertEquals(base.surfaceContainer, accentFork.surfaceContainer)
        assertEquals(0xFF2B2930L, accentFork.surfaceContainerHigh)
        assertEquals(0xFF36343BL, accentFork.surfaceContainerHighest)
        assertEquals(base.surfaceBright, accentFork.surfaceBright)
        assertEquals(base.c["priC"], accentFork.c["priC"])
        assertEquals(base.c["onpriC"], accentFork.c["onpriC"])
        assertEquals(base.c["outv"], accentFork.c["outv"])

        val renderedScheme = buildLinkpointColorScheme(palette = accentFork, layout = LayoutPacks.M3_EXPRESSIVE)
        assertEquals(Color(0xFF2B2930), renderedScheme.surfaceContainerHigh)
        assertEquals(Color(0xFF36343B), renderedScheme.surfaceContainerHighest)

        val surfaceFork = CustomThemeCodec.mergeWithPalette(
            base = base,
            customTheme = CustomTheme(
                version = CustomThemeCodec.SCHEMA_VERSION,
                active = true,
                name = "M3 Dark Surface Fork",
                colors = baseDraft.toMutableMap().apply { put("surf", "#1A1820") },
            ),
        )
        assertNotEquals(0xFF2B2930L, surfaceFork.surfaceContainerHigh)
        assertNotEquals(0xFF36343BL, surfaceFork.surfaceContainerHighest)
    }

    private fun assertContrast(label: String, fg: Color, bg: Color, minRatio: Double) {
        val ratio = ColorContrast.contrastRatio(fg, bg)
        assertTrue(
            "$label contrast ratio ${"%.2f".format(ratio)} < required ${"%.2f".format(minRatio)}",
            ratio + 1e-6 >= minRatio,
        )
    }
}
