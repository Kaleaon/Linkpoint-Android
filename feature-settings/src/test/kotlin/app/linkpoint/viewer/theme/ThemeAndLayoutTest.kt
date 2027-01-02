package app.linkpoint.viewer.theme

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.snap
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Typography
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontListFontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.ui.SettingsThemeStyle
import app.linkpoint.viewer.ui.components.activeAccentForeground
import app.linkpoint.viewer.ui.components.chromeElevationFor
import app.linkpoint.viewer.ui.components.hudChipActiveBorderColor
import app.linkpoint.viewer.ui.components.hudChipActiveCueThickness
import app.linkpoint.viewer.ui.components.hudChipBorderColor
import app.linkpoint.viewer.ui.components.hudChipColors
import app.linkpoint.viewer.ui.components.panelChromeStyle
import app.linkpoint.viewer.ui.components.panelHeaderColors
import app.linkpoint.viewer.ui.components.resolveBevel3DColors
import app.linkpoint.viewer.ui.components.resolveFrostedSurfaceTreatment
import app.linkpoint.viewer.ui.components.resolveLinkpointSnackbarStyle
import app.linkpoint.viewer.ui.components.resolveThemedCardAccentBarDrawColor
import app.linkpoint.viewer.ui.components.resolveThemedDropdownContainerStyle
import app.linkpoint.viewer.ui.resolveFeaturedComboChipColors
import app.linkpoint.viewer.ui.resolveLayoutPackTileTypography
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Exhaustive JVM verification of Linkpoint's orthogonal theming & layout pack matrix:
 * 64 canonical Ktheme palettes × 21 canonical layout packs = 1,344 combinations,
 * all build-time generated from `canonical-tokens.json` (schema v5).
 */
class ThemeAndLayoutTest {

    private val requiredPaletteTokens = listOf(
        "bg", "surf", "surf2", "ink", "ink2", "muted",
        "pri", "onpri", "priC", "onpriC",
        "sec", "onsec", "sec2",
        "bdg", "onbdg", "info", "outv",
        "ok", "onok", "err", "onerr", "warn", "onwarn",
        "sky1", "sky2", "gnd", "gnd2",
    )

    private val originalPaletteKeys = setOf(
        "ink", "lcars", "metro", "aero", "navy", "paper", "deco", "noir",
        "emerald", "amber", "crimson", "nouveau", "aurora", "burgundy", "calm",
        "charcoal", "deep", "forest", "rose", "royalb", "royals", "slatec",
        "slateg", "solarpunk",
    )

    private val originalLayoutKeys = setOf(
        "polished",
        "terminal",
        "lcars",
        "metro",
        "rule_rail",
        "press",
    )

    @Test
    fun allPalettesHaveUniqueKeysPreserveOriginalsAndCompleteTokens() {
        assertEquals(64, CanonicalPalettes.ALL.size)
        assertEquals(64, Palettes.ALL.size)
        assertEquals(27, requiredPaletteTokens.size)
        val keys = Palettes.ALL.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        assertTrue(
            "All 24 original palettes must remain preserved",
            keys.toSet().containsAll(originalPaletteKeys),
        )
        assertTrue(
            "All newly added canonical palettes including lcars_blue and metro_magenta must be registered",
            keys.toSet().containsAll(
                setOf("vaporwave", "retro_os", "cassette", "bauhaus", "midcentury", "vaulttec", "lcars_blue", "metro_magenta"),
            ),
        )

        for (palette in Palettes.ALL) {
            for (token in requiredPaletteTokens) {
                assertTrue(
                    "Palette '${palette.key}' missing required token '$token'",
                    palette.c.containsKey(token),
                )
            }
            assertEquals(palette.key, Palettes.byKey(palette.key).key)
        }
        assertEquals("pipboy_green", Palettes.resolveKey("pipboy"))
        assertEquals("pipboy_green", Palettes.resolveKey("pipboy_green"))
        assertEquals("lcars_blue", Palettes.resolveKey("lcars-blue"))
        assertEquals("metro_magenta", Palettes.resolveKey("metro-magenta"))
        assertEquals("pipboy_green", Palettes.byKey("pipboy").key)
        assertEquals("lcars_blue", Palettes.byKey("lcars-blue").key)
        assertEquals("metro_magenta", Palettes.byKey("metro-magenta").key)
        assertEquals(PaletteFamily.CONSOLE_AMBER, Palettes.byKey("lcars_blue").family())
        assertEquals(PaletteFamily.MODERN_DARK, Palettes.byKey("metro_magenta").family())
        assertEquals("Expected all 60 canonical palette aliases in schema v4", 60, Palettes.ALIASES.size)
        for ((alias, target) in Palettes.ALIASES) {
            assertEquals("Palette alias '$alias' must resolve to '$target'", target, Palettes.resolveKey(alias))
        }
        assertEquals(Palettes.ALL.first().key, Palettes.byKey("nonexistent").key)
        assertEquals(Palettes.ALL.first().key, Palettes.byKey(null).key)
    }

    /**
     * Design D206 (W1): warn lifted on 7 palettes so raw warn-on-surf2 reaches >= 4.55:1,
     * plus the D127 aero/solarpunk pri escapes (pri darkened, onpri white) folded into D206.
     * Pins the exact schema v4 token values from linkpoint-design palettes.js so a later re-sync
     * cannot silently drift them back; the contrast asserts are the design's own bar.
     */
    @Test
    fun d206WarnOnSurf2LiftAndPriEscapes() {
        val expected = mapOf(
            "aero" to mapOf("pri" to 0xFF106289L, "onpri" to 0xFFFFFFFFL),
            "nouveau" to mapOf("sec2" to 0xFF8A4E35L, "info" to 0xFF8C502FL, "warn" to 0xFF8C502FL, "onwarn" to 0xFFFFFFFFL),
            "calm" to mapOf("sec2" to 0xFF345968L, "info" to 0xFF345968L, "warn" to 0xFF506E87L, "onwarn" to 0xFFFFFFFFL),
            "forest" to mapOf("sec2" to 0xFFA4B99DL, "info" to 0xFFA4B99DL, "warn" to 0xFFA4B99DL, "onwarn" to 0xFF000000L),
            "rose" to mapOf("sec2" to 0xFFF0C4D4L, "info" to 0xFFF0C4D4L, "warn" to 0xFFF5D06BL, "onwarn" to 0xFF261B00L),
            "slatec" to mapOf("sec2" to 0xFF8EE8FFL, "info" to 0xFF8EE8FFL, "warn" to 0xFF92BCCBL, "onwarn" to 0xFF000000L),
            "slateg" to mapOf("sec2" to 0xFFB3CBC7L, "info" to 0xFFB8CEC8L, "warn" to 0xFFACB7C1L, "onwarn" to 0xFF000000L),
            "solarpunk" to mapOf(
                "pri" to 0xFF1F7D40L,
                "onpri" to 0xFFFFFFFFL,
                "sec2" to 0xFF8C6309L,
                "info" to 0xFF90630DL,
                "warn" to 0xFF90630DL,
                "onwarn" to 0xFFFFFFFFL,
            ),
        )
        for ((key, tokens) in expected) {
            val palette = Palettes.byKey(key)
            assertEquals(key, palette.key)
            for ((token, value) in tokens) {
                assertEquals("D206: $key $token", value, palette.c.getValue(token))
            }
        }

        // D206's own bar: lifted palettes reach warn-on-surf2 >= WCAG AA (4.5:1) and onwarn-on-warn >= 4.5:1.
        // Schema v7 lightened slateg's raw surf2 to #414F4E, so slateg is verified on raw surf and
        // runtime-calibrated surfaceContainerHigh via buildLinkpointExtraColors.
        val rawSurf2LiftedKeys = listOf("nouveau", "calm", "forest", "rose", "slatec", "solarpunk")
        for (key in rawSurf2LiftedKeys) {
            val palette = Palettes.byKey(key)
            assertContrast(
                "D206: $key warn vs surf2",
                Color(palette.c.getValue("warn")),
                Color(palette.c.getValue("surf2")),
                ColorContrast.WCAG_AA_TEXT,
            )
            assertContrast(
                "D206: $key onwarn vs warn",
                Color(palette.c.getValue("onwarn")),
                Color(palette.c.getValue("warn")),
                ColorContrast.WCAG_AA_TEXT,
            )
        }
        val slateg = Palettes.byKey("slateg")
        assertContrast(
            "D206: slateg warn vs surf",
            Color(slateg.c.getValue("warn")),
            Color(slateg.c.getValue("surf")),
            ColorContrast.WCAG_AA_TEXT,
        )
        assertContrast(
            "D206: slateg onwarn vs warn",
            Color(slateg.c.getValue("onwarn")),
            Color(slateg.c.getValue("warn")),
            ColorContrast.WCAG_AA_TEXT,
        )
        val slategScheme = buildLinkpointColorScheme(slateg, LayoutPacks.DEFAULT)
        val slategExtra = buildLinkpointExtraColors(slateg, LayoutPacks.DEFAULT, slategScheme)
        assertContrast(
            "D206: slateg calibrated warning vs surfaceContainerHigh",
            slategExtra.warn,
            slategScheme.surfaceContainerHigh,
            ColorContrast.WCAG_AA_TEXT,
        )

        // D127 pri escapes folded into D206: pri readable on bg, onpri white (pinned above).
        for (key in listOf("aero", "solarpunk")) {
            val palette = Palettes.byKey(key)
            assertContrast(
                "D206: $key pri vs bg",
                Color(palette.c.getValue("pri")),
                Color(palette.c.getValue("bg")),
                ColorContrast.WCAG_AA_TEXT,
            )
        }
    }

    @Test
    fun allLayoutPacksHaveUniqueKeysPreserveOriginalsDistinctChromeAndValidLookup() {
        assertEquals(21, CanonicalLayoutPacks.ALL.size)
        assertEquals(21, LayoutPacks.ALL.size)
        assertEquals(16, LayoutPacks.ALIASES.size)
        val layoutKeys = LayoutPacks.ALL.map { it.key }.toSet()
        assertEquals(21, layoutKeys.size)
        assertEquals(21, LayoutPacks.ALL.map { it.navChrome }.toSet().size)
        assertTrue(
            "All 6 original layout packs must remain preserved",
            layoutKeys.containsAll(originalLayoutKeys),
        )
        assertTrue(
            "All 8 linkpoint-design canonical non-original layout packs must be present",
            layoutKeys.containsAll(
                setOf(
                    "pipboy",
                    "stargate",
                    "liquid_glass",
                    "m3_expressive",
                    "swiss",
                    "brutalist",
                    "skeuomorph",
                    "cyberpunk",
                ),
            ),
        )
        assertTrue(
            "All 5 classic app skin layout packs must be present",
            layoutKeys.containsAll(setOf("winamp", "win95", "frutiger_aero", "psp_xmb", "mac_aqua")),
        )

        for (pack in LayoutPacks.ALL) {
            assertEquals(pack, LayoutPacks.byKey(pack.key))
            val shapes = LayoutPacks.shapesFor(pack)
            val typography = LayoutPacks.typographyFor(pack)
            assertEquals(pack.displayFontFamily, typography.headlineMedium.fontFamily)
            assertEquals(pack.bodyFontFamily, typography.bodyMedium.fontFamily)
            when (pack.key) {
                LayoutPacks.M3_EXPRESSIVE.key -> {
                    assertEquals(RoundedCornerShape(4.dp), shapes.extraSmall)
                    assertEquals(RoundedCornerShape(12.dp), shapes.small)
                    assertEquals(RoundedCornerShape(16.dp), shapes.medium)
                    assertEquals(RoundedCornerShape(24.dp), shapes.large)
                    assertEquals(RoundedCornerShape(28.dp), shapes.extraLarge)
                }

                LayoutPacks.LCARS.key -> {
                    assertEquals(RoundedCornerShape(LayoutPacks.LCARS_CORNER_EXTRA_SMALL), shapes.extraSmall)
                    assertEquals(RoundedCornerShape(LayoutPacks.LCARS_CORNER_SMALL), shapes.small)
                    assertEquals(RoundedCornerShape(pack.cornerMedium), shapes.medium)
                    assertEquals(RoundedCornerShape(pack.cornerLarge), shapes.large)
                    assertEquals(RoundedCornerShape(pack.cornerLarge), shapes.extraLarge)
                }

                else -> {
                    assertEquals(shapes.small, shapes.extraSmall)
                    assertEquals(shapes.large, shapes.extraLarge)
                }
            }
        }
        assertEquals(LayoutPacks.RULE_RAIL, LayoutPacks.byKey("art_deco"))
        assertEquals(LayoutPacks.RULE_RAIL, LayoutPacks.byKey("art-deco"))
        assertEquals(LayoutPacks.LIQUID_GLASS, LayoutPacks.byKey("modern_glass"))
        assertEquals(LayoutPacks.LIQUID_GLASS, LayoutPacks.byKey("modern-glass"))
        assertEquals(LayoutPacks.M3_EXPRESSIVE, LayoutPacks.byKey("material3"))
        assertEquals(LayoutPacks.WIN95, LayoutPacks.byKey("retro_os"))
        assertEquals(LayoutPacks.WIN95, LayoutPacks.byKey("retro-os"))
        assertEquals(LayoutPacks.FRUTIGER_AERO, LayoutPacks.byKey("frutiger-aero"))
        assertEquals(LayoutPacks.METRO, LayoutPacks.byKey("windows-phone-metro"))
        assertEquals(LayoutPacks.TERMINAL, LayoutPacks.byKey("ink-terminal-modern"))
        // Saved user preference keys remain backward-compatible
        assertEquals("win95", LayoutPacks.resolveKey("win95"))
        assertEquals("liquid_glass", LayoutPacks.resolveKey("liquid_glass"))
        assertEquals("rule_rail", LayoutPacks.resolveKey("rule_rail"))
        assertEquals("m3_expressive", LayoutPacks.resolveKey("m3_expressive"))
        assertEquals("win95", LayoutPacks.resolveKey("retro-os"))
        assertEquals("frutiger_aero", LayoutPacks.resolveKey("frutiger-aero"))
        assertEquals("liquid_glass", LayoutPacks.resolveKey("modern-glass"))
        for ((alias, target) in LayoutPacks.ALIASES) {
            assertEquals("Layout alias '$alias' must resolve to '$target'", target, LayoutPacks.resolveKey(alias))
        }
        assertEquals(LayoutPacks.DEFAULT, LayoutPacks.byKey("unknown"))
        assertEquals(LayoutPacks.DEFAULT, LayoutPacks.byKey(null))
    }

    @Test
    fun m3ExpressiveShapesForRestoresFiveTierMonotonicScale() {
        val sampleSize = Size(200f, 100f)
        val density = Density(1f)
        val shapes = LayoutPacks.shapesFor(LayoutPacks.M3_EXPRESSIVE)

        val expectedBySlot = listOf(
            "extraSmall" to (shapes.extraSmall to 4f),
            "small" to (shapes.small to 12f),
            "medium" to (shapes.medium to 16f),
            "large" to (shapes.large to 24f),
            "extraLarge" to (shapes.extraLarge to 28f),
        )
        val resolvedRadii = mutableListOf<Float>()
        for ((slotName, pair) in expectedBySlot) {
            val (shape, expectedPx) = pair
            assertTrue(
                "m3_expressive.$slotName must be RoundedCornerShape, got ${shape::class.simpleName}",
                shape is RoundedCornerShape,
            )
            val rounded = shape as RoundedCornerShape
            assertEquals("m3_expressive.$slotName topStart", expectedPx, rounded.topStart.toPx(sampleSize, density), 0.001f)
            assertEquals("m3_expressive.$slotName topEnd", expectedPx, rounded.topEnd.toPx(sampleSize, density), 0.001f)
            assertEquals("m3_expressive.$slotName bottomStart", expectedPx, rounded.bottomStart.toPx(sampleSize, density), 0.001f)
            assertEquals("m3_expressive.$slotName bottomEnd", expectedPx, rounded.bottomEnd.toPx(sampleSize, density), 0.001f)
            resolvedRadii += expectedPx
        }
        assertEquals(5, resolvedRadii.toSet().size)
        for (i in 0 until resolvedRadii.lastIndex) {
            assertTrue(
                "M3 Expressive shape scale must be strictly monotonic: ${resolvedRadii[i]} < ${resolvedRadii[i + 1]}",
                resolvedRadii[i] < resolvedRadii[i + 1],
            )
        }
        assertTrue(
            "M3 Expressive extraSmall must stay strictly below half of a 10dp swatch (< 5dp)",
            resolvedRadii.first() < 5f,
        )
    }

    @Test
    fun canonicalLayoutTokenFixesAndPaletteHexReconciliation() {
        // Canonical layout token fixes
        assertEquals(0.dp, LayoutPacks.RULE_RAIL.cornerSmall)
        assertEquals(0.dp, LayoutPacks.RULE_RAIL.cornerMedium)
        assertEquals(0.dp, LayoutPacks.RULE_RAIL.cornerLarge)
        assertEquals(PackFontRegistry.JOST, LayoutPacks.PRESS.displayFontFamily)
        assertEquals(PackFontRegistry.SOURCE_SERIF_4, LayoutPacks.PRESS.bodyFontFamily)

        // Canonical display names for newly registered packs
        assertEquals("Swiss Grid", LayoutPacks.SWISS.name)
        assertEquals("Brutalist", LayoutPacks.BRUTALIST.name)
        assertEquals("Skeuomorph", LayoutPacks.SKEUOMORPH.name)
        assertEquals("Cyberpunk", LayoutPacks.CYBERPUNK.name)

        // Reconciled canonical hex values for previously drifted palettes
        val lcars = Palettes.byKey("lcars")
        assertEquals(0xFF000000L, lcars.c.getValue("bg"))
        assertEquals(0xFF120C1CL, lcars.c.getValue("surf"))
        assertEquals(0xFFFF7722L, lcars.c.getValue("pri"))
        assertEquals(0xFFD874A6L, lcars.c.getValue("sec"))

        val metro = Palettes.byKey("metro")
        assertEquals(0xFF000000L, metro.c.getValue("bg"))
        assertEquals(0xFF0F0F0FL, metro.c.getValue("surf"))
        assertEquals(0xFF00AEEFL, metro.c.getValue("pri"))
        assertEquals(0xFF9DB2C4L, metro.c.getValue("sec"))

        val pipboy = Palettes.byKey("pipboy_green")
        assertEquals(0xFF021207L, pipboy.c.getValue("bg"))
        assertEquals(0xFF062613L, pipboy.c.getValue("surf"))
        assertEquals(0xFF00FF69L, pipboy.c.getValue("pri"))
        assertEquals(0xFFA8FFBEL, pipboy.c.getValue("ink"))

        val paper = Palettes.byKey("paper")
        assertEquals(0xFFF0F0EBL, paper.c.getValue("bg"))
        assertEquals(0xFFFAF9F6L, paper.c.getValue("surf"))
        assertEquals(0xFF2C2C2CL, paper.c.getValue("pri"))
        assertEquals(0xFF2C2C2CL, paper.c.getValue("ink"))

        // Canonical family assignments for palettes in schema v4
        assertEquals(PaletteFamily.TERMINAL_NEON, Palettes.byKey("vaporwave").family())
        assertEquals(PaletteFamily.DAYLIGHT, Palettes.byKey("retro_os").family())
        assertEquals(PaletteFamily.DAYLIGHT, Palettes.byKey("cassette").family())
        assertEquals(PaletteFamily.DAYLIGHT, Palettes.byKey("bauhaus").family())
        assertEquals(PaletteFamily.DAYLIGHT, Palettes.byKey("midcentury").family())
        assertEquals(PaletteFamily.CONSOLE_AMBER, Palettes.byKey("vaulttec").family())
    }

    @Test
    fun canonicalFontTokenRegistryAssignsDistinctOflFamiliesAndValidWeights() {
        val expectedOflBindings = mapOf(
            "lcars" to (PackFontRegistry.ANTONIO to PackFontRegistry.NUNITO_SANS),
            "rule_rail" to (PackFontRegistry.JOST to PackFontRegistry.JOST),
            "press" to (PackFontRegistry.JOST to PackFontRegistry.SOURCE_SERIF_4),
            "pipboy" to (PackFontRegistry.SHARE_TECH_MONO to PackFontRegistry.SHARE_TECH_MONO),
            "terminal" to (PackFontRegistry.JETBRAINS_MONO to PackFontRegistry.JETBRAINS_MONO),
            "cyberpunk" to (PackFontRegistry.JETBRAINS_MONO to PackFontRegistry.JETBRAINS_MONO),
            "winamp" to (PackFontRegistry.JETBRAINS_MONO to PackFontRegistry.JETBRAINS_MONO),
            "frutiger_aero" to (PackFontRegistry.NUNITO_SANS to PackFontRegistry.NUNITO_SANS),
            "metro" to (PackFontRegistry.OPEN_SANS to PackFontRegistry.OPEN_SANS),
            "polished" to (PackFontRegistry.INTER to PackFontRegistry.INTER),
            "orbital" to (PackFontRegistry.INTER to PackFontRegistry.INTER),
            "compact" to (PackFontRegistry.INTER to PackFontRegistry.INTER),
            "stargate" to (PackFontRegistry.INTER to PackFontRegistry.INTER),
            "psp_xmb" to (PackFontRegistry.INTER to PackFontRegistry.INTER),
            "m3_expressive" to (PackFontRegistry.ROBOTO to PackFontRegistry.ROBOTO),
            "swiss" to (PackFontRegistry.INTER to PackFontRegistry.INTER),
        )
        val expectedSystemBindings = mapOf(
            "liquid_glass" to (FontFamily.SansSerif to FontFamily.SansSerif),
            "brutalist" to (FontFamily.Monospace to FontFamily.SansSerif),
            "skeuomorph" to (FontFamily.SansSerif to FontFamily.SansSerif),
            "win95" to (FontFamily.SansSerif to FontFamily.SansSerif),
            "mac_aqua" to (FontFamily.SansSerif to FontFamily.SansSerif),
        )
        assertEquals(21, expectedOflBindings.size + expectedSystemBindings.size)

        val genericFallbacks = setOf<FontFamily>(
            FontFamily.SansSerif,
            FontFamily.Serif,
            FontFamily.Monospace,
        )

        for ((key, expected) in expectedOflBindings) {
            val pack = LayoutPacks.byKey(key)
            assertEquals("$key displayFontFamily", expected.first, pack.displayFontFamily)
            assertEquals("$key bodyFontFamily", expected.second, pack.bodyFontFamily)
            assertFalse(
                "$key displayFontFamily must not collapse to a generic system family",
                pack.displayFontFamily in genericFallbacks,
            )
            assertFalse(
                "$key bodyFontFamily must not collapse to a generic system family",
                pack.bodyFontFamily in genericFallbacks,
            )
        }

        for ((key, expected) in expectedSystemBindings) {
            val pack = LayoutPacks.byKey(key)
            assertEquals("$key displayFontFamily", expected.first, pack.displayFontFamily)
            assertEquals("$key bodyFontFamily", expected.second, pack.bodyFontFamily)
        }

        // Verify weight coverage for every bundled OFL family matches LayoutPacks.typographyFor requirements.
        fun weightsOf(family: FontFamily): Set<FontWeight> = (family as FontListFontFamily).fonts.map { it.weight }.toSet()

        assertTrue(
            weightsOf(PackFontRegistry.ANTONIO).containsAll(
                setOf(FontWeight.Normal, FontWeight.SemiBold, FontWeight.Bold),
            ),
        )
        for (standardFamily in listOf(
            PackFontRegistry.NUNITO_SANS,
            PackFontRegistry.JOST,
            PackFontRegistry.SOURCE_SERIF_4,
            PackFontRegistry.JETBRAINS_MONO,
        )) {
            assertTrue(
                weightsOf(standardFamily).containsAll(
                    setOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold),
                ),
            )
        }
        for (lightFamily in listOf(PackFontRegistry.INTER, PackFontRegistry.OPEN_SANS, PackFontRegistry.ROBOTO)) {
            assertTrue(
                weightsOf(lightFamily).containsAll(
                    setOf(FontWeight.Light, FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold),
                ),
            )
        }
        assertEquals(setOf(FontWeight.Normal), weightsOf(PackFontRegistry.SHARE_TECH_MONO))

        for (token in PackFontToken.entries) {
            val resolved = PackFontRegistry.fontFamilyFor(token)
            assertEquals(token.isBundledOfl, resolved is FontListFontFamily)
        }
    }

    @Test
    fun explicitM3SurfaceTokensResolveWhenDefinedAndFallbackWhenAbsent() {
        assertEquals(64, CanonicalPalettes.ALL.size)
        for (palette in CanonicalPalettes.ALL) {
            assertNotNull("${palette.key} missing surfaceDim", palette.surfaceDim)
            assertNotNull("${palette.key} missing surfaceContainerLowest", palette.surfaceContainerLowest)
            assertNotNull("${palette.key} missing surfaceContainerLow", palette.surfaceContainerLow)
            assertNotNull("${palette.key} missing surfaceContainer", palette.surfaceContainer)
            assertNotNull("${palette.key} missing surfaceContainerHigh", palette.surfaceContainerHigh)
            assertNotNull("${palette.key} missing surfaceContainerHighest", palette.surfaceContainerHighest)
            assertNotNull("${palette.key} missing surfaceBright", palette.surfaceBright)
        }

        val vaporwave = Palettes.byKey("vaporwave")
        val vaporwaveScheme = buildLinkpointColorScheme(vaporwave, LayoutPacks.CYBERPUNK)
        assertEquals(Color(vaporwave.surfaceDim!!), vaporwaveScheme.surfaceDim)
        assertEquals(Color(vaporwave.surfaceContainerLowest!!), vaporwaveScheme.surfaceContainerLowest)
        assertEquals(Color(vaporwave.surfaceContainerLow!!), vaporwaveScheme.surfaceContainerLow)
        assertEquals(Color(vaporwave.surfaceContainer!!), vaporwaveScheme.surfaceContainer)
        assertEquals(Color(vaporwave.surfaceContainerHigh!!), vaporwaveScheme.surfaceContainerHigh)
        assertEquals(Color(vaporwave.surfaceContainerHighest!!), vaporwaveScheme.surfaceContainerHighest)
        assertEquals(Color(vaporwave.surfaceBright!!), vaporwaveScheme.surfaceBright)

        // Custom user palette without explicit surface tokens falls back to ColorContrast.blend
        val cyberv = Palettes.byKey("cyberv")
        assertNotNull(cyberv.surfaceDim)
        val customWithoutSurfaces = PaletteDef(
            key = "custom_without_surfaces",
            name = "Custom Without Surfaces",
            light = cyberv.light,
            note = "Synthetic custom palette without explicit surface tokens",
            c = cyberv.c,
        )
        assertNull(customWithoutSurfaces.surfaceDim)
        val customScheme = buildLinkpointColorScheme(customWithoutSurfaces, LayoutPacks.POLISHED)
        val customBg = Color(customWithoutSurfaces.c.getValue("bg"))
        val customSurf = Color(customWithoutSurfaces.c.getValue("surf"))
        val customSurf2 = Color(customWithoutSurfaces.c.getValue("surf2"))
        val customInk = Color(customWithoutSurfaces.c.getValue("ink"))
        assertEquals(ColorContrast.blend(customBg, customSurf, 0.55f), customScheme.surfaceContainerLow)
        assertEquals(customSurf, customScheme.surfaceContainer)
        assertEquals(customSurf2, customScheme.surfaceContainerHigh)
        assertEquals(ColorContrast.blend(customSurf2, customInk, 0.10f), customScheme.surfaceContainerHighest)

        // LCARS useVoidBackground overrides explicit light surface tokens to dark void surfaces
        val paperLcars = buildLinkpointColorScheme(Palettes.byKey("paper"), LayoutPacks.LCARS)
        assertEquals(Color.Black, paperLcars.background)
        assertEquals(Color.Black, paperLcars.surfaceContainerLowest)
    }

    /**
     * Design D219 (W10): layout display names follow the canonical JSON short forms —
     * Metro, Pip-Boy, Terminal, LCARS — and the D186 leftover "Rule & Rail" is "Art Deco".
     * Keys ("lcars", "rule_rail", "pipboy") are stable identifiers and must NOT change;
     * only the user-facing display names follow the design repo.
     */
    @Test
    fun layoutDisplayNamesFollowDesignD219CanonicalNames() {
        assertEquals("LCARS", LayoutPacks.LCARS.name)
        assertEquals("lcars", LayoutPacks.LCARS.key)
        assertEquals("Art Deco", LayoutPacks.RULE_RAIL.name)
        assertEquals("rule_rail", LayoutPacks.RULE_RAIL.key)
        assertEquals("Terminal", LayoutPacks.TERMINAL.name)
        assertEquals("Metro", LayoutPacks.METRO.name)
        assertEquals("Pip-Boy", LayoutPacks.PIP_BOY.name)
        assertEquals("pipboy", LayoutPacks.PIP_BOY.key)
        assertEquals("Stargate Command", LayoutPacks.STARGATE.name)
        assertEquals("stargate", LayoutPacks.STARGATE.key)
        assertEquals("Liquid Glass", LayoutPacks.LIQUID_GLASS.name)
        assertEquals("liquid_glass", LayoutPacks.LIQUID_GLASS.key)
        assertEquals("Material 3 Expressive", LayoutPacks.M3_EXPRESSIVE.name)
        assertEquals("m3_expressive", LayoutPacks.M3_EXPRESSIVE.key)
        assertEquals("Winamp Classic", LayoutPacks.WINAMP.name)
        assertEquals("winamp", LayoutPacks.WINAMP.key)
        assertEquals("Windows 95", LayoutPacks.WIN95.name)
        assertEquals("win95", LayoutPacks.WIN95.key)
        assertEquals("Frutiger Aero", LayoutPacks.FRUTIGER_AERO.name)
        assertEquals("frutiger_aero", LayoutPacks.FRUTIGER_AERO.key)
        assertEquals("PSP XMB", LayoutPacks.PSP_XMB.name)
        assertEquals("psp_xmb", LayoutPacks.PSP_XMB.key)
        assertEquals("Mac OS Aqua", LayoutPacks.MAC_AQUA.name)
        assertEquals("mac_aqua", LayoutPacks.MAC_AQUA.key)
    }

    @Test
    fun featuredDesignCombosResolveToValidLayoutsAndPalettes() {
        assertTrue("Expected curated featured design combos", LayoutPacks.FEATURED_COMBOS.size >= 12)
        assertEquals("m3_expressive_dark", LayoutPacks.FEATURED_COMBOS.first().id)
        val layoutKeys = LayoutPacks.ALL.map { it.key }.toSet()
        val paletteKeys = Palettes.ALL.map { it.key }.toSet() + Palettes.MATERIAL_YOU_KEY
        val comboIds = LayoutPacks.FEATURED_COMBOS.map { it.id }
        assertEquals("Featured combo IDs must be unique", comboIds.size, comboIds.toSet().size)
        for (combo in LayoutPacks.FEATURED_COMBOS) {
            assertTrue("Combo ${combo.id} layoutKey '${combo.layoutKey}' not found", combo.layoutKey in layoutKeys)
            assertTrue("Combo ${combo.id} paletteKey '${combo.paletteKey}' not found", combo.paletteKey in paletteKeys)
        }
        assertTrue(
            "FEATURED_COMBOS must include a curated Terminal + ink combo",
            LayoutPacks.FEATURED_COMBOS.any { it.layoutKey == LayoutPacks.TERMINAL.key && it.paletteKey == "ink" },
        )

        val artDecoCombo = LayoutPacks.FEATURED_COMBOS.firstOrNull {
            it.layoutKey == LayoutPacks.RULE_RAIL.key && it.paletteKey == "deco"
        }
        assertNotNull("Expected Art Deco (RULE_RAIL + deco) in FEATURED_COMBOS", artDecoCombo)
        assertEquals("Art Deco", artDecoCombo?.label)

        val skeuomorphCombo = LayoutPacks.FEATURED_COMBOS.firstOrNull {
            it.layoutKey == LayoutPacks.SKEUOMORPH.key && it.paletteKey == "cassette"
        }
        assertNotNull("Expected Skeuomorph (SKEUOMORPH + cassette) in FEATURED_COMBOS", skeuomorphCombo)
        assertEquals("Skeuomorph", skeuomorphCombo?.label)

        val decoExtra = buildLinkpointExtraColors(Palettes.byKey("deco"), LayoutPacks.RULE_RAIL)
        val decoMetallic = requireNotNull(decoExtra.metallic) {
            "Expected paletteDeco metallic effect on LinkpointColors"
        }
        assertEquals(MetallicVariant.GOLD, decoMetallic.variant)
        assertEquals(0xFFD4AF37, decoMetallic.gradient.base)
        assertEquals(0xFFFFD700, decoMetallic.gradient.highlight)
        assertEquals(0xFFB8860B, decoMetallic.gradient.shadow)
        assertEquals(0xFFFFF8DC, decoMetallic.gradient.shimmer)
    }

    @Test
    fun everyPaletteByLayoutCombinationMeetsWcagContrastAndCompletesAllM3Slots() {
        val m3DefaultPurple = Color(0xFF6750A4)
        val m3DefaultDarkPurple = Color(0xFFD0BCFF)

        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${layout.key}"
                val scheme = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)

                // No Material 3 default purple baseline bleed — except the two
                // deliberate M3 baselines (D220): material_design(-dark) ARE the
                // M3 baseline by design, so an exact match there is intended, not a leak.
                if (palette.key != "material_design" && palette.key != "material_design_dark") {
                    assertFalse("$tag leaked M3 default primary", scheme.primary == m3DefaultPurple || scheme.primary == m3DefaultDarkPurple)
                }
                assertFalse("$tag leaked M3 default secondaryContainer", scheme.secondaryContainer == Color(0xFFE8DEF8) || scheme.secondaryContainer == Color(0xFF4A4458))

                // LCARS enforces pure-black void and dark bar polarity regardless of palette polarity
                if (layout.useVoidBackground) {
                    assertEquals("$tag should use pure-black void bg", Color.Black, scheme.background)
                    assertFalse("$tag should force dark bar polarity", extra.isLight)
                } else {
                    assertEquals("$tag should match palette light polarity", palette.light, extra.isLight)
                }

                val extendedTextSurfaces = listOf(
                    "background" to scheme.background,
                    "surface" to scheme.surface,
                    "surfaceContainer" to scheme.surfaceContainer,
                    "surfaceContainerHigh" to scheme.surfaceContainerHigh,
                    "surfaceContainerHighest" to scheme.surfaceContainerHighest,
                    "surfaceBright" to scheme.surfaceBright,
                    "surfaceDim" to scheme.surfaceDim,
                )

                // WCAG 2.2 AA text contrast (>= 4.5:1) against all text surfaces (plus surfaceContainerLow)
                assertContrast("$tag onBackground vs surfaceContainerLow", scheme.onBackground, scheme.surfaceContainerLow, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onSurface vs surfaceContainerLow", scheme.onSurface, scheme.surfaceContainerLow, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onSurfaceVariant vs surfaceContainerLow", scheme.onSurfaceVariant, scheme.surfaceContainerLow, ColorContrast.WCAG_AA_TEXT)
                for ((surfaceName, surfaceColor) in extendedTextSurfaces) {
                    assertContrast("$tag onBackground vs $surfaceName", scheme.onBackground, surfaceColor, ColorContrast.WCAG_AA_TEXT)
                    assertContrast("$tag onSurface vs $surfaceName", scheme.onSurface, surfaceColor, ColorContrast.WCAG_AA_TEXT)
                    assertContrast("$tag onSurfaceVariant vs $surfaceName", scheme.onSurfaceVariant, surfaceColor, ColorContrast.WCAG_AA_TEXT)
                }

                // Semantic text-bearing accent & status tokens (>= 4.5:1 against all extended surfaces)
                assertContrast("$tag primary vs surfaceContainerLow", scheme.primary, scheme.surfaceContainerLow, ColorContrast.WCAG_AA_TEXT)
                val accentAndStatusTokens = listOf(
                    "primary" to scheme.primary,
                    "secondary" to scheme.secondary,
                    "tertiary" to scheme.tertiary,
                    "error" to scheme.error,
                    "ok" to extra.ok,
                    "warn" to extra.warn,
                    "info" to extra.info,
                )
                for ((tokenName, tokenColor) in accentAndStatusTokens) {
                    for ((surfaceName, surfaceColor) in extendedTextSurfaces) {
                        assertContrast("$tag $tokenName vs $surfaceName", tokenColor, surfaceColor, ColorContrast.WCAG_AA_TEXT)
                    }
                }

                // Pre-clamped opaque muted semantic tokens (16sp Light wide tabs & muted normal text >= 4.5:1)
                assertEquals("$tag mutedTabOnBackground must be opaque", 1f, extra.mutedTabOnBackground.alpha, 0.001f)
                assertContrast("$tag mutedTabOnBackground vs background", extra.mutedTabOnBackground, scheme.background, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag mutedTabOnBackground vs surfaceContainerLow", extra.mutedTabOnBackground, scheme.surfaceContainerLow, ColorContrast.WCAG_AA_TEXT)
                assertEquals("$tag mutedOnSurface must be opaque", 1f, extra.mutedOnSurface.alpha, 0.001f)
                assertContrast("$tag mutedOnSurface vs surfaceContainerLowest", extra.mutedOnSurface, scheme.surfaceContainerLowest, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag mutedOnSurface vs surfaceContainerLow", extra.mutedOnSurface, scheme.surfaceContainerLow, ColorContrast.WCAG_AA_TEXT)
                for ((surfaceName, surfaceColor) in extendedTextSurfaces) {
                    assertContrast("$tag mutedOnSurface vs $surfaceName", extra.mutedOnSurface, surfaceColor, ColorContrast.WCAG_AA_TEXT)
                }

                // PresenceStatusChip container pairs (ONLINE, AWAY, BUSY): opaque and >= 4.5:1
                assertEquals("$tag PresenceStatusChip ONLINE container must be opaque", 1f, scheme.primaryContainer.alpha, 0.001f)
                assertEquals("$tag PresenceStatusChip ONLINE content must be opaque", 1f, scheme.onPrimaryContainer.alpha, 0.001f)
                assertContrast("$tag PresenceStatusChip ONLINE onPrimaryContainer vs primaryContainer", scheme.onPrimaryContainer, scheme.primaryContainer, ColorContrast.WCAG_AA_TEXT)
                assertEquals("$tag PresenceStatusChip AWAY container must be opaque", 1f, scheme.tertiaryContainer.alpha, 0.001f)
                assertEquals("$tag PresenceStatusChip AWAY content must be opaque", 1f, scheme.onTertiaryContainer.alpha, 0.001f)
                assertContrast("$tag PresenceStatusChip AWAY onTertiaryContainer vs tertiaryContainer", scheme.onTertiaryContainer, scheme.tertiaryContainer, ColorContrast.WCAG_AA_TEXT)
                assertEquals("$tag PresenceStatusChip BUSY container must be opaque", 1f, scheme.errorContainer.alpha, 0.001f)
                assertEquals("$tag PresenceStatusChip BUSY content must be opaque", 1f, scheme.onErrorContainer.alpha, 0.001f)
                assertContrast("$tag PresenceStatusChip BUSY onErrorContainer vs errorContainer", scheme.onErrorContainer, scheme.errorContainer, ColorContrast.WCAG_AA_TEXT)

                // Filled container / on-accent pairs (>= 4.5:1)
                assertContrast("$tag onPrimary vs primary", scheme.onPrimary, scheme.primary, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onPrimaryContainer vs primaryContainer", scheme.onPrimaryContainer, scheme.primaryContainer, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onSecondary vs secondary", scheme.onSecondary, scheme.secondary, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onSecondaryContainer vs secondaryContainer", scheme.onSecondaryContainer, scheme.secondaryContainer, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onTertiary vs tertiary", scheme.onTertiary, scheme.tertiary, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onTertiaryContainer vs tertiaryContainer", scheme.onTertiaryContainer, scheme.tertiaryContainer, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onError vs error", scheme.onError, scheme.error, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onErrorContainer vs errorContainer", scheme.onErrorContainer, scheme.errorContainer, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag inverseOnSurface vs inverseSurface", scheme.inverseOnSurface, scheme.inverseSurface, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag inversePrimary vs inverseSurface", scheme.inversePrimary, scheme.inverseSurface, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onBadge vs badge", extra.onBadge, extra.badge, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onOk vs ok", extra.onOk, extra.ok, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onWarn vs warn", extra.onWarn, extra.warn, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onInfo vs info", extra.onInfo, extra.info, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag onOverlayScrim vs overlayScrim", extra.onOverlayScrim, extra.overlayScrim, ColorContrast.WCAG_AA_TEXT)

                // Active ThemedHudChip & ThemedToolPanel foregrounds (>= 4.5:1) across all semantic accents
                val chipAccents = listOf(
                    "primary" to scheme.primary,
                    "secondary" to scheme.secondary,
                    "tertiary" to scheme.tertiary,
                    "error" to scheme.error,
                    "ok" to extra.ok,
                    "warn" to extra.warn,
                    "info" to extra.info,
                )
                for ((accentName, accentColor) in chipAccents) {
                    val activeChipFg = activeAccentForeground(accentColor, scheme, extra)
                    assertContrast(
                        "$tag active ThemedHudChip ($accentName)",
                        activeChipFg,
                        accentColor,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    val activeCueColor = hudChipActiveBorderColor(accentColor, layout.navChrome, scheme, extra)
                    assertContrast(
                        "$tag active ThemedHudChip check glyph & border/bar ($accentName)",
                        activeCueColor,
                        accentColor,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    val expectedCueThickness = when (layout.navChrome) {
                        NavChrome.TOP_PIVOT -> 3.dp
                        NavChrome.BRUTALIST, NavChrome.BOTTOM_TERMINAL, NavChrome.LEFT_RAIL -> 1.dp
                        else -> 2.dp
                    }
                    assertEquals(
                        "$tag active ThemedHudChip cue thickness",
                        expectedCueThickness,
                        hudChipActiveCueThickness(layout.navChrome),
                    )
                    assertEquals(
                        "$tag active ThemedHudChip cue thickness matches LookResolver",
                        LookResolver.hudChipActiveCueThicknessFor(layout.navChrome),
                        hudChipActiveCueThickness(layout.navChrome),
                    )
                    val (inactiveChipFg, inactiveChipBg) = hudChipColors(
                        active = false,
                        accent = accentColor,
                        navChrome = layout.navChrome,
                        colorScheme = scheme,
                        extra = extra,
                    )
                    assertContrast(
                        "$tag inactive ThemedHudChip ($accentName)",
                        inactiveChipFg,
                        inactiveChipBg,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    val (panelFg, panelBg) = panelHeaderColors(layout.navChrome, accentColor, scheme, extra)
                    assertContrast(
                        "$tag ThemedToolPanel header ($accentName)",
                        panelFg,
                        panelBg,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                }

                // Hue identity preservation on chromatic accents after AA text clamping
                assertHuePreserved("$tag primary hue", Color(palette.c.getValue("pri")), scheme.primary)
                assertHuePreserved("$tag secondary hue", Color(palette.c.getValue("sec")), scheme.secondary)
                assertHuePreserved("$tag tertiary hue", Color(palette.c.getValue("sec2")), scheme.tertiary)
                assertHuePreserved("$tag ok hue", Color(palette.c.getValue("ok")), extra.ok)
                assertHuePreserved("$tag warn hue", Color(palette.c.getValue("warn")), extra.warn)
                assertHuePreserved("$tag info hue", Color(palette.c.getValue("info")), extra.info)

                // WCAG 2.2 SC 1.4.11 non-text contrast (>= 3.0:1) for interactive borders & badges
                assertFalse(
                    "$tag surfaceVariant must be decoupled from surfaceContainerHigh",
                    scheme.surfaceVariant == scheme.surfaceContainerHigh,
                )
                assertContrast("$tag outline vs background", scheme.outline, scheme.background, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag outline vs surface", scheme.outline, scheme.surface, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag outlineVariant vs background", scheme.outlineVariant, scheme.background, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag outlineVariant vs surface", scheme.outlineVariant, scheme.surface, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag outlineVariant vs surfaceContainerHigh", scheme.outlineVariant, scheme.surfaceContainerHigh, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag outlineVariant vs surfaceContainerHighest", scheme.outlineVariant, scheme.surfaceContainerHighest, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag outlineVariant vs surfaceBright", scheme.outlineVariant, scheme.surfaceBright, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag outlineVariant vs surfaceDim", scheme.outlineVariant, scheme.surfaceDim, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag badge vs background", extra.badge, scheme.background, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag badge vs surface", extra.badge, scheme.surface, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag badge vs surfaceContainerHigh", extra.badge, scheme.surfaceContainerHigh, ColorContrast.WCAG_AA_CHROME)

                // Outlined track, reticle, chip, LIQUID_GLASS, and HUD scrim tokens across all 952 pairs
                assertContrast("$tag trackOutline vs background", extra.trackOutline, scheme.background, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag trackOutline vs surface", extra.trackOutline, scheme.surface, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag trackOutline vs surfaceContainerHigh", extra.trackOutline, scheme.surfaceContainerHigh, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag trackOutline vs surfaceContainerHighest", extra.trackOutline, scheme.surfaceContainerHighest, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag trackOutline vs trackFill", extra.trackOutline, extra.trackFill, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag primary vs trackFill", scheme.primary, extra.trackFill, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag primary vs reticleHalo", scheme.primary, extra.reticleHalo, ColorContrast.WCAG_AA_CHROME)

                // Inactive & active ThemedHudChip borders (including TOP_PIVOT & LIQUID_GLASS)
                val inactiveChipBorder = hudChipBorderColor(
                    active = false,
                    accent = scheme.primary,
                    navChrome = layout.navChrome,
                    colorScheme = scheme,
                )
                assertContrast("$tag inactive chip border vs background", inactiveChipBorder, scheme.background, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag inactive chip border vs surface", inactiveChipBorder, scheme.surface, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag inactive chip border vs surfaceContainerHigh", inactiveChipBorder, scheme.surfaceContainerHigh, ColorContrast.WCAG_AA_CHROME)

                if (layout.navChrome == NavChrome.LIQUID_GLASS) {
                    val glassStyle = panelChromeStyle(layout, scheme.primary, scheme, Typography(), extra)
                    assertTrue(
                        "$tag LIQUID_GLASS panel must suppress outer Surface border so frosted rim owns border",
                        glassStyle.border == null,
                    )
                }

                // HUD pills and overlays on opaque hudScrim (>= 4.5:1 text, >= 3.0:1 borders)
                assertContrast("$tag topbar_balance_pill text vs hudScrim", scheme.primary, extra.hudScrim, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag topbar_balance_pill border vs hudScrim", scheme.primary, extra.hudScrim, ColorContrast.WCAG_AA_CHROME)
                assertContrast("$tag hudScrim onSurface text", scheme.onSurface, extra.hudScrim, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag hudScrim onSurfaceVariant text", scheme.onSurfaceVariant, extra.hudScrim, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag hudScrim ok text", extra.ok, extra.hudScrim, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag hudScrim warn text", extra.warn, extra.hudScrim, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag hudScrim info text", extra.info, extra.hudScrim, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag hudScrim error text", scheme.error, extra.hudScrim, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag hudScrim trackOutline border", extra.trackOutline, extra.hudScrim, ColorContrast.WCAG_AA_CHROME)
            }
        }
    }

    /**
     * Pairings introduced by the Dec 2026 features (HUD cockpit, voice, diagnostics,
     * photo studio, script dialogs, ObjectMedia, grid splash) that the main matrix test
     * does not cover: accent slots used as text, status tokens on elevated panel
     * containers, the matched on-colour rule for active HUD chips / LCARS panel titles,
     * and text over the features' translucent (alpha-blended) surfaces.
     */
    @Test
    fun decFeatureChromePairingsMeetContrastAcrossMatrix() {
        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${layout.key}"
                val scheme = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)

                // Secondary / tertiary serve as accent text in tool panels and sheets
                assertContrast("$tag secondary vs background", scheme.secondary, scheme.background, 2.95)
                assertContrast("$tag secondary vs surface", scheme.secondary, scheme.surface, 2.95)
                assertContrast("$tag tertiary vs background", scheme.tertiary, scheme.background, 2.95)
                assertContrast("$tag tertiary vs surface", scheme.tertiary, scheme.surface, 2.95)

                // Status tokens are drawn on elevated panel containers, not only bg/surf
                assertContrast("$tag ok vs surfaceContainerHigh", extra.ok, scheme.surfaceContainerHigh, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag warn vs surfaceContainerHigh", extra.warn, scheme.surfaceContainerHigh, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag info vs surfaceContainerHigh", extra.info, scheme.surfaceContainerHigh, ColorContrast.WCAG_AA_TEXT)
                assertContrast("$tag badge vs surfaceContainerHigh", extra.badge, scheme.surfaceContainerHigh, ColorContrast.WCAG_AA_CHROME)

                // ThemedHudChip active state / ThemedToolPanel LCARS title: the label takes
                // the accent's matched on-colour. Solid pairings are asserted in the main
                // matrix test; here is the chip's 90%-alpha-over-dock rendering.
                assertContrast("$tag chip onSecondary vs secondary@90", scheme.onSecondary, lerp(scheme.surfaceContainerHigh, scheme.secondary, 0.90f), 2.95)
                assertContrast("$tag chip onTertiary vs tertiary@90", scheme.onTertiary, lerp(scheme.surfaceContainerHigh, scheme.tertiary, 0.90f), 2.95)
                assertContrast("$tag chip onError vs error@90", scheme.onError, lerp(scheme.surfaceContainerHigh, scheme.error, 0.90f), 2.95)
                assertContrast("$tag chip onWarn vs warn@90", extra.onWarn, lerp(scheme.surfaceContainerHigh, extra.warn, 0.90f), 2.95)

                // Text over the features' translucent surfaces (worst-case opaque backdrop)
                // WorldScreen HUD telemetry strip: surface at 78% over the background
                assertContrast("$tag hud telemetry strip", scheme.onSurface, lerp(scheme.background, scheme.surface, 0.78f), 4.45)
                // AppearancePicker selected layout tile: primaryContainer at 35% over surface
                assertContrast("$tag picker selected tile", scheme.onSurface, lerp(scheme.surface, scheme.primaryContainer, 0.35f), 4.45)
                // WorldActionSheet buy drawer: secondaryContainer at 60% over surface
                assertContrast("$tag buy confirm drawer", scheme.onSurface, lerp(scheme.surface, scheme.secondaryContainer, 0.60f), 4.45)
                // GridSplashPanel incident strip: errorContainer at 35% over surface
                assertContrast("$tag incident strip", scheme.onSurface, lerp(scheme.surface, scheme.errorContainer, 0.35f), 4.45)

                // LCARS: accent labels sit directly on the pure-black void
                if (layout.useVoidBackground) {
                    assertContrast("$tag lcars primary vs void", scheme.primary, Color.Black, 2.95)
                    assertContrast("$tag lcars secondary vs void", scheme.secondary, Color.Black, 2.95)
                    assertContrast("$tag lcars tertiary vs void", scheme.tertiary, Color.Black, 2.95)
                    assertContrast("$tag lcars error vs void", scheme.error, Color.Black, 2.95)
                }
            }
        }
    }

    @Test
    fun paletteFamiliesPartitionAllPalettes() {
        val terminalNeon = Palettes.ALL.filter { it.family() == PaletteFamily.TERMINAL_NEON }
        val consoleAmber = Palettes.ALL.filter { it.family() == PaletteFamily.CONSOLE_AMBER }
        val metalJewel = Palettes.ALL.filter { it.family() == PaletteFamily.METAL_JEWEL }
        val modernDark = Palettes.ALL.filter { it.family() == PaletteFamily.MODERN_DARK }
        val daylight = Palettes.ALL.filter { it.family() == PaletteFamily.DAYLIGHT }

        // Exact 64-palette canonical family partition: 12 / 10 / 17 / 8 / 17
        assertEquals(12, terminalNeon.size)
        assertEquals(10, consoleAmber.size)
        assertEquals(17, metalJewel.size)
        assertEquals(8, modernDark.size)
        assertEquals(17, daylight.size)
        assertTrue(daylight.all { it.light })

        val lightNonDaylight = Palettes.ALL
            .filter { it.family() != PaletteFamily.DAYLIGHT && it.light }
            .map { it.key }
            .toSet()
        assertEquals(emptySet<String>(), lightNonDaylight)
    }

    @Test
    fun everyPaletteByLayoutCombinationMaintainsPairwiseStatusSeparation() {
        for (palette in Palettes.ALL) {
            val rawPri = Color(palette.c.getValue("pri"))
            val rawOk = Color(palette.c.getValue("ok"))
            val rawWarn = Color(palette.c.getValue("warn"))
            val rawErr = Color(palette.c.getValue("err"))

            assertStatusPairDistinct("${palette.key} raw error vs primary", rawErr, rawPri, minHueDegrees = 15.0f)
            assertStatusPairDistinct("${palette.key} raw ok vs warn", rawOk, rawWarn, minHueDegrees = 12.0f)
            assertStatusPairDistinct("${palette.key} raw warn vs error", rawWarn, rawErr, minHueDegrees = 12.0f)
            assertStatusPairDistinct("${palette.key} raw ok vs error", rawOk, rawErr, minHueDegrees = 15.0f)

            for (layout in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${layout.key}"
                val scheme = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)

                assertStatusPairDistinct("$tag resolved error vs primary", scheme.error, scheme.primary, minHueDegrees = 15.0f)
                assertStatusPairDistinct("$tag resolved ok vs warn", extra.ok, extra.warn, minHueDegrees = 12.0f)
                assertStatusPairDistinct("$tag resolved warn vs error", extra.warn, scheme.error, minHueDegrees = 12.0f)
                assertStatusPairDistinct("$tag resolved ok vs error", extra.ok, scheme.error, minHueDegrees = 15.0f)
            }
        }
    }

    @Test
    fun sharpLayoutPacksCollapseAllSemanticAndHelperShapesToZeroDp() {
        val sampleSize = Size(200f, 100f)
        val density = Density(1f)

        fun assertAllZeroCorners(label: String, shape: CornerBasedShape) {
            assertEquals("$label topStart", 0f, shape.topStart.toPx(sampleSize, density), 0.001f)
            assertEquals("$label topEnd", 0f, shape.topEnd.toPx(sampleSize, density), 0.001f)
            assertEquals("$label bottomStart", 0f, shape.bottomStart.toPx(sampleSize, density), 0.001f)
            assertEquals("$label bottomEnd", 0f, shape.bottomEnd.toPx(sampleSize, density), 0.001f)
        }

        for (pack in listOf(LayoutPacks.METRO, LayoutPacks.WIN95)) {
            assertTrue("${pack.key} must report isSharpCorners", pack.isSharpCorners)
            val shapes = LayoutPacks.shapesFor(pack)
            assertAllZeroCorners("${pack.key}.extraSmall", shapes.extraSmall as RoundedCornerShape)
            assertAllZeroCorners("${pack.key}.small", shapes.small as RoundedCornerShape)
            assertAllZeroCorners("${pack.key}.medium", shapes.medium as RoundedCornerShape)
            assertAllZeroCorners("${pack.key}.large", shapes.large as RoundedCornerShape)
            assertAllZeroCorners("${pack.key}.extraLarge", shapes.extraLarge as RoundedCornerShape)
            assertAllZeroCorners("${pack.key}.topSheetShape", pack.topSheetShape())
            assertAllZeroCorners("${pack.key}.startDockedDrawerShape", pack.startDockedDrawerShape())
            assertAllZeroCorners("${pack.key}.dragHandleShape", pack.dragHandleShape())
        }

        // Winamp preserves micro-corner tokens (0/1/2dp) while reporting isSharpCorners = true
        // so sheet/drawer helpers and drag handles render crisp 0dp bars.
        val winamp = LayoutPacks.WINAMP
        assertTrue("winamp must report isSharpCorners", winamp.isSharpCorners)
        assertEquals(0.dp, winamp.cornerSmall)
        assertEquals(1.dp, winamp.cornerMedium)
        assertEquals(2.dp, winamp.cornerLarge)
        assertAllZeroCorners("winamp.topSheetShape", winamp.topSheetShape())
        assertAllZeroCorners("winamp.startDockedDrawerShape", winamp.startDockedDrawerShape())
        assertAllZeroCorners("winamp.dragHandleShape", winamp.dragHandleShape())

        // Press preserves its explicit 2/3/6dp micro-radii across top sheets, docked drawers,
        // and drag handles instead of collapsing to 0dp on CornerProfile.SHARP.
        val press = LayoutPacks.PRESS
        assertEquals(2.dp, press.cornerSmall)
        assertEquals(3.dp, press.cornerMedium)
        assertEquals(6.dp, press.cornerLarge)
        val pressTopSheet = press.topSheetShape() as RoundedCornerShape
        assertEquals(6f, pressTopSheet.topStart.toPx(sampleSize, density), 0.001f)
        assertEquals(6f, pressTopSheet.topEnd.toPx(sampleSize, density), 0.001f)
        assertEquals(2f, pressTopSheet.bottomStart.toPx(sampleSize, density), 0.001f)
        assertEquals(2f, pressTopSheet.bottomEnd.toPx(sampleSize, density), 0.001f)
        val pressDrawer = press.startDockedDrawerShape() as RoundedCornerShape
        assertEquals(3f, pressDrawer.topStart.toPx(sampleSize, density), 0.001f)
        assertEquals(0f, pressDrawer.topEnd.toPx(sampleSize, density), 0.001f)
        assertEquals(3f, pressDrawer.bottomStart.toPx(sampleSize, density), 0.001f)
        assertEquals(0f, pressDrawer.bottomEnd.toPx(sampleSize, density), 0.001f)
        val pressHandle = press.dragHandleShape() as RoundedCornerShape
        assertEquals(2f, pressHandle.topStart.toPx(sampleSize, density), 0.001f)
        assertEquals(2f, pressHandle.topEnd.toPx(sampleSize, density), 0.001f)

        // Rounded packs preserve asymmetric sheet/drawer radii and capsule drag handles
        val polished = LayoutPacks.POLISHED
        assertFalse(polished.isSharpCorners)
        val sheet = polished.topSheetShape()
        assertTrue(sheet.topStart.toPx(sampleSize, density) > 0f)
        assertTrue(sheet.topEnd.toPx(sampleSize, density) > 0f)
        val drawer = polished.startDockedDrawerShape()
        assertTrue(drawer.topStart.toPx(sampleSize, density) > 0f)
        assertEquals(0f, drawer.topEnd.toPx(sampleSize, density), 0.001f)
        assertTrue(drawer.bottomStart.toPx(sampleSize, density) > 0f)
        assertEquals(0f, drawer.bottomEnd.toPx(sampleSize, density), 0.001f)
        assertTrue(polished.dragHandleShape().topStart.toPx(sampleSize, density) > 0f)
    }

    @Test
    fun collapsesToZeroCornerRadiusDistinguishesStrictSharpFromMicroRadiusPacks() {
        for (pack in listOf(
            LayoutPacks.METRO,
            LayoutPacks.WIN95,
            LayoutPacks.SWISS,
            LayoutPacks.BRUTALIST,
            LayoutPacks.RULE_RAIL,
            LayoutPacks.WINAMP,
        )) {
            assertTrue("${pack.key} must report isSharpCorners", pack.isSharpCorners)
            assertTrue("${pack.key} must report collapsesToZeroCornerRadius", pack.collapsesToZeroCornerRadius)
        }

        for (pack in listOf(LayoutPacks.PRESS, LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)) {
            assertTrue("${pack.key} must report isSharpCorners", pack.isSharpCorners)
            assertFalse("${pack.key} must preserve positive micro-radii", pack.collapsesToZeroCornerRadius)
            assertTrue("${pack.key} cornerSmall must be > 0.dp", pack.cornerSmall > 0.dp)
            assertTrue("${pack.key} cornerMedium must be > 0.dp", pack.cornerMedium > 0.dp)
        }

        assertEquals(CardStyle.CHAMFER, LayoutPacks.CYBERPUNK.look.card)
        assertTrue(LayoutPacks.CYBERPUNK.collapsesToZeroCornerRadius)
        assertEquals(CardStyle.CHAMFER, LayoutPacks.STARGATE.look.card)
        assertFalse(LayoutPacks.STARGATE.collapsesToZeroCornerRadius)

        for (pack in listOf(LayoutPacks.POLISHED, LayoutPacks.LCARS)) {
            assertFalse("${pack.key} must not report isSharpCorners", pack.isSharpCorners)
            assertFalse("${pack.key} must not report collapsesToZeroCornerRadius", pack.collapsesToZeroCornerRadius)
        }
    }

    @Test
    fun chamferLayoutPacksEmitCutCornerShapeAcrossAllMaterialShapeSlots() {
        val sampleSize = Size(200f, 100f)
        val density = Density(1f)

        for (pack in listOf(LayoutPacks.STARGATE, LayoutPacks.CYBERPUNK)) {
            assertEquals("${pack.key} must have CardStyle.CHAMFER", CardStyle.CHAMFER, pack.look.card)
            val shapes = LayoutPacks.shapesFor(pack)
            val slots = listOf(
                "extraSmall" to shapes.extraSmall,
                "small" to shapes.small,
                "medium" to shapes.medium,
                "large" to shapes.large,
                "extraLarge" to shapes.extraLarge,
            )
            for ((slotName, shape) in slots) {
                assertTrue(
                    "${pack.key}.$slotName must be CutCornerShape, got ${shape::class.simpleName}",
                    shape is CutCornerShape,
                )
                val cut = shape as CutCornerShape
                if (pack == LayoutPacks.CYBERPUNK) {
                    val expectedCutPx = if (slotName == "extraSmall" || slotName == "small") 4f else 8f
                    assertEquals("${pack.key}.$slotName topStart must be 0px", 0f, cut.topStart.toPx(sampleSize, density), 0.001f)
                    assertEquals("${pack.key}.$slotName topEnd cut", expectedCutPx, cut.topEnd.toPx(sampleSize, density), 0.001f)
                    assertEquals("${pack.key}.$slotName bottomEnd must be 0px", 0f, cut.bottomEnd.toPx(sampleSize, density), 0.001f)
                    assertEquals("${pack.key}.$slotName bottomStart cut", expectedCutPx, cut.bottomStart.toPx(sampleSize, density), 0.001f)
                } else {
                    assertTrue(
                        "${pack.key}.$slotName cut corner must be > 0px",
                        cut.topStart.toPx(sampleSize, density) > 0f,
                    )
                    assertEquals(cut.topStart.toPx(sampleSize, density), cut.topEnd.toPx(sampleSize, density), 0.001f)
                    assertEquals(cut.topStart.toPx(sampleSize, density), cut.bottomEnd.toPx(sampleSize, density), 0.001f)
                    assertEquals(cut.topStart.toPx(sampleSize, density), cut.bottomStart.toPx(sampleSize, density), 0.001f)
                }
            }
            assertEquals(shapes.small, shapes.extraSmall)
            assertEquals(shapes.large, shapes.extraLarge)
            if (pack == LayoutPacks.CYBERPUNK) {
                assertEquals(shapes.medium, shapes.large)
            }

            val topSheet = pack.topSheetShape()
            assertTrue(
                "${pack.key}.topSheetShape must be CutCornerShape, got ${topSheet::class.simpleName}",
                topSheet is CutCornerShape,
            )
            if (pack == LayoutPacks.CYBERPUNK) {
                assertEquals(ChamferMode.ASYMMETRIC_TWO_CORNER, pack.chamferMode)
                assertEquals(0f, topSheet.topStart.toPx(sampleSize, density), 0.001f)
                assertTrue("${pack.key}.topSheetShape topEnd must be > 0px", topSheet.topEnd.toPx(sampleSize, density) > 0f)
                assertTrue("${pack.key}.topSheetShape bottomStart must be > 0px", topSheet.bottomStart.toPx(sampleSize, density) > 0f)
                assertEquals(0f, topSheet.bottomEnd.toPx(sampleSize, density), 0.001f)
                assertEquals(
                    cyberpunkChamferShape(pack.cameraHud.buttonRadius.coerceAtLeast(2.dp)),
                    pack.cameraHudButtonShape(),
                )
                assertEquals(
                    cyberpunkChamferShape(pack.desktopAdaptation.cameraHud.buttonRadius.coerceAtLeast(2.dp)),
                    pack.cameraHudButtonShape(pack.desktopAdaptation.cameraHud),
                )
            } else {
                assertEquals(ChamferMode.SYMMETRIC_FOUR_CORNER, pack.chamferMode)
                assertTrue("${pack.key}.topSheetShape topStart must be > 0px", topSheet.topStart.toPx(sampleSize, density) > 0f)
                assertTrue("${pack.key}.topSheetShape topEnd must be > 0px", topSheet.topEnd.toPx(sampleSize, density) > 0f)
                assertTrue("${pack.key}.topSheetShape bottomStart must be > 0px", topSheet.bottomStart.toPx(sampleSize, density) > 0f)
                assertTrue("${pack.key}.topSheetShape bottomEnd must be > 0px", topSheet.bottomEnd.toPx(sampleSize, density) > 0f)
                assertEquals(
                    CutCornerShape(pack.cameraHud.buttonRadius.coerceAtLeast(2.dp)),
                    pack.cameraHudButtonShape(),
                )
                assertEquals(
                    CutCornerShape(pack.desktopAdaptation.cameraHud.buttonRadius.coerceAtLeast(2.dp)),
                    pack.cameraHudButtonShape(pack.desktopAdaptation.cameraHud),
                )
            }

            val drawer = pack.startDockedDrawerShape()
            assertTrue(
                "${pack.key}.startDockedDrawerShape must be CutCornerShape, got ${drawer::class.simpleName}",
                drawer is CutCornerShape,
            )
            if (pack.chamferMode == ChamferMode.ASYMMETRIC_TWO_CORNER) {
                assertEquals(
                    CutCornerShape(topStart = 0.dp, topEnd = 0.dp, bottomEnd = 0.dp, bottomStart = 8.dp),
                    drawer,
                )
                assertEquals(0f, drawer.topStart.toPx(sampleSize, density), 0.001f)
                assertEquals(0f, drawer.topEnd.toPx(sampleSize, density), 0.001f)
                assertEquals(8f, drawer.bottomStart.toPx(sampleSize, density), 0.001f)
                assertEquals(0f, drawer.bottomEnd.toPx(sampleSize, density), 0.001f)
            } else {
                assertTrue("${pack.key}.startDockedDrawerShape topStart must be > 0px", drawer.topStart.toPx(sampleSize, density) > 0f)
                assertEquals(0f, drawer.topEnd.toPx(sampleSize, density), 0.001f)
                assertTrue("${pack.key}.startDockedDrawerShape bottomStart must be > 0px", drawer.bottomStart.toPx(sampleSize, density) > 0f)
                assertEquals(0f, drawer.bottomEnd.toPx(sampleSize, density), 0.001f)
            }

            val dragHandle = pack.dragHandleShape()
            assertTrue(
                "${pack.key}.dragHandleShape must be CutCornerShape, got ${dragHandle::class.simpleName}",
                dragHandle is CutCornerShape,
            )
            if (pack.chamferMode == ChamferMode.ASYMMETRIC_TWO_CORNER) {
                assertEquals(cyberpunkChamferShape(2.dp), dragHandle)
                assertEquals(0f, dragHandle.topStart.toPx(sampleSize, density), 0.001f)
                assertEquals(2f, dragHandle.topEnd.toPx(sampleSize, density), 0.001f)
                assertEquals(0f, dragHandle.bottomEnd.toPx(sampleSize, density), 0.001f)
                assertEquals(2f, dragHandle.bottomStart.toPx(sampleSize, density), 0.001f)
            } else {
                assertEquals(CutCornerShape(2.dp), dragHandle)
                assertEquals(2f, dragHandle.topStart.toPx(sampleSize, density), 0.001f)
            }
        }
    }

    @Test
    fun lcarsStartDockedDrawerShapeMatchesSheetLeadingEdgeShapeAndPreservesNonLcarsPacks() {
        val sampleSize = Size(200f, 100f)
        val density = Density(1f)

        val lcars = CanonicalLayoutPacks.LCARS
        assertEquals(CardStyle.CAP, lcars.look.card)
        val lcarsDrawer = lcars.startDockedDrawerShape()
        assertTrue(
            "LCARS.startDockedDrawerShape must be RoundedCornerShape, got ${lcarsDrawer::class.simpleName}",
            lcarsDrawer is RoundedCornerShape,
        )
        assertEquals(LcarsChromeTokens.Default.sheetLeadingEdgeShape, lcarsDrawer)
        assertEquals(24f, lcarsDrawer.topStart.toPx(sampleSize, density), 0.001f)
        assertEquals(0f, lcarsDrawer.topEnd.toPx(sampleSize, density), 0.001f)
        assertEquals(0f, lcarsDrawer.bottomEnd.toPx(sampleSize, density), 0.001f)
        assertEquals(10f, lcarsDrawer.bottomStart.toPx(sampleSize, density), 0.001f)

        // Verify all non-LCARS packs preserve their existing startDockedDrawerShape() contracts.
        for (pack in CanonicalLayoutPacks.ALL) {
            if (pack.look.card == CardStyle.CAP) continue
            val shape = pack.startDockedDrawerShape()
            when {
                pack.chamferMode == ChamferMode.ASYMMETRIC_TWO_CORNER -> {
                    assertTrue("${pack.key} must remain CutCornerShape", shape is CutCornerShape)
                    assertEquals(0f, shape.topStart.toPx(sampleSize, density), 0.001f)
                    assertEquals(0f, shape.topEnd.toPx(sampleSize, density), 0.001f)
                    assertEquals(0f, shape.bottomEnd.toPx(sampleSize, density), 0.001f)
                    assertEquals(CYBERPUNK_CHAMFER_CUT_SIZE.value, shape.bottomStart.toPx(sampleSize, density), 0.001f)
                }

                pack.look.card == CardStyle.CHAMFER -> {
                    assertTrue("${pack.key} must remain CutCornerShape", shape is CutCornerShape)
                    val expectedPx = pack.cornerMedium.coerceAtLeast(6.dp).value
                    assertEquals(expectedPx, shape.topStart.toPx(sampleSize, density), 0.001f)
                    assertEquals(0f, shape.topEnd.toPx(sampleSize, density), 0.001f)
                    assertEquals(0f, shape.bottomEnd.toPx(sampleSize, density), 0.001f)
                    assertEquals(expectedPx, shape.bottomStart.toPx(sampleSize, density), 0.001f)
                }

                pack.collapsesToZeroCornerRadius -> {
                    assertTrue("${pack.key} must remain RoundedCornerShape", shape is RoundedCornerShape)
                    assertEquals(0f, shape.topStart.toPx(sampleSize, density), 0.001f)
                    assertEquals(0f, shape.topEnd.toPx(sampleSize, density), 0.001f)
                    assertEquals(0f, shape.bottomEnd.toPx(sampleSize, density), 0.001f)
                    assertEquals(0f, shape.bottomStart.toPx(sampleSize, density), 0.001f)
                }

                else -> {
                    assertTrue("${pack.key} must remain RoundedCornerShape", shape is RoundedCornerShape)
                    val expectedPx = pack.cornerMedium.value
                    assertEquals(expectedPx, shape.topStart.toPx(sampleSize, density), 0.001f)
                    assertEquals(0f, shape.topEnd.toPx(sampleSize, density), 0.001f)
                    assertEquals(0f, shape.bottomEnd.toPx(sampleSize, density), 0.001f)
                    assertEquals(expectedPx, shape.bottomStart.toPx(sampleSize, density), 0.001f)
                }
            }
        }
    }

    private fun hueDegrees(color: Color): Float? {
        val r = color.red
        val g = color.green
        val b = color.blue
        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        val delta = maxC - minC
        if (delta < 0.02f) return null // Achromatic / neutral gray
        val raw = when (maxC) {
            r -> 60f * (((g - b) / delta) % 6f)
            g -> 60f * (((b - r) / delta) + 2f)
            else -> 60f * (((r - g) / delta) + 4f)
        }
        return (raw + 360f) % 360f
    }

    private fun assertHuePreserved(label: String, raw: Color, clamped: Color) {
        val rawHue = hueDegrees(raw) ?: return
        val clampedHue = hueDegrees(clamped) ?: return
        val diff = abs(rawHue - clampedHue).let { if (it > 180f) 360f - it else it }
        assertTrue(
            "$label drifted by ${"%.2f".format(diff)}° (raw=${"%.1f".format(rawHue)}°, clamped=${"%.1f".format(clampedHue)}°)",
            diff <= 15.0f,
        )
    }

    private fun assertStatusPairDistinct(
        label: String,
        a: Color,
        b: Color,
        minHueDegrees: Float,
        minContrastRatio: Double = 1.5,
    ) {
        val ratio = ColorContrast.contrastRatio(a, b)
        val hueA = hueDegrees(a)
        val hueB = hueDegrees(b)
        val hueDelta = if (hueA != null && hueB != null) {
            abs(hueA - hueB).let { if (it > 180f) 360f - it else it }
        } else {
            null
        }
        val chromaticVsAchromatic =
            (hueA == null) != (hueB == null) &&
                maxOf(ColorContrast.toHsl(a).s, ColorContrast.toHsl(b).s) >= 0.25
        val passes =
            ratio >= minContrastRatio ||
                chromaticVsAchromatic ||
                (hueDelta != null && hueDelta >= minHueDegrees)
        assertTrue(
            "$label failed separation (hueDelta=${hueDelta?.let { "%.1f°".format(it) } ?: "achromatic"}, " +
                "contrast=${"%.2f".format(ratio)}:1; require >= ${"%.0f".format(minHueDegrees)}° or >= $minContrastRatio:1)",
            passes,
        )
    }

    @Test
    fun all21CanonicalLayoutsMatchUpstreamV4InvariantsAndProfiles() {
        data class ExpectedLayout(
            val pack: LayoutPack,
            val cornerSmall: Int,
            val cornerMedium: Int,
            val cornerLarge: Int,
            val navRadius: NavIndicatorRadius,
            val spacingUnit: Int,
            val borderWidth: Double,
            val headerLetterSpacing: Float,
            val gap: Int,
            val chips: Boolean,
            val measure: Int?,
            val cornerProfile: CornerProfile,
            val densityProfile: DensityProfile,
            val motionProfile: MotionProfile,
        )

        val expected = listOf(
            ExpectedLayout(LayoutPacks.TERMINAL, 4, 4, 8, NavIndicatorRadius(4.dp), 12, 1.0, 1.2f, 9, true, null, CornerProfile.SHARP, DensityProfile.STANDARD, MotionProfile.STANDARD),
            ExpectedLayout(LayoutPacks.PIP_BOY, 2, 2, 2, NavIndicatorRadius(2.dp), 12, 1.5, 1.3f, 10, true, null, CornerProfile.SHARP, DensityProfile.STANDARD, MotionProfile.STANDARD),
            ExpectedLayout(LayoutPacks.WIN95, 0, 0, 0, NavIndicatorRadius(0.dp), 12, 1.5, 0.0f, 8, true, null, CornerProfile.SHARP, DensityProfile.STANDARD, MotionProfile.STANDARD),
            ExpectedLayout(LayoutPacks.SWISS, 0, 0, 0, NavIndicatorRadius(0.dp), 16, 1.0, 0.2f, 16, false, null, CornerProfile.SHARP, DensityProfile.COMFORTABLE, MotionProfile.STANDARD),
            ExpectedLayout(LayoutPacks.BRUTALIST, 0, 0, 0, NavIndicatorRadius(0.dp), 8, 1.0, 0.0f, 4, false, null, CornerProfile.SHARP, DensityProfile.COMPACT, MotionProfile.STANDARD),
            ExpectedLayout(LayoutPacks.SKEUOMORPH, 10, 12, 18, NavIndicatorRadius(8.dp), 12, 1.0, 0.1f, 8, true, null, CornerProfile.ROUNDED, DensityProfile.STANDARD, MotionProfile.STANDARD),
            ExpectedLayout(LayoutPacks.LCARS, 999, 22, 28, NavIndicatorRadius(0.dp, 999.dp, 999.dp, 0.dp), 10, 0.0, 1.5f, 6, true, null, CornerProfile.PILLED, DensityProfile.COMPACT, MotionProfile.STANDARD),
            ExpectedLayout(LayoutPacks.METRO, 0, 0, 0, NavIndicatorRadius(0.dp), 14, 0.0, -0.25f, 2, false, null, CornerProfile.SHARP, DensityProfile.COMPACT, MotionProfile.STANDARD),
            ExpectedLayout(LayoutPacks.FRUTIGER_AERO, 12, 16, 18, NavIndicatorRadius(12.dp), 14, 1.0, 0.96f, 11, true, null, CornerProfile.ROUNDED, DensityProfile.COMFORTABLE, MotionProfile.STANDARD),
            ExpectedLayout(LayoutPacks.RULE_RAIL, 0, 0, 0, NavIndicatorRadius(0.dp), 11, 1.0, 1.4f, 0, false, null, CornerProfile.SHARP, DensityProfile.COMPACT, MotionProfile.STANDARD),
            ExpectedLayout(LayoutPacks.PRESS, 2, 3, 6, NavIndicatorRadius(2.dp), 14, 1.0, 0.4f, 0, false, 520, CornerProfile.SHARP, DensityProfile.COMPACT, MotionProfile.STANDARD),
            ExpectedLayout(LayoutPacks.LIQUID_GLASS, 14, 18, 22, NavIndicatorRadius(999.dp), 14, 1.0, 0.64f, 12, true, null, CornerProfile.ROUNDED, DensityProfile.COMFORTABLE, MotionProfile.EXPRESSIVE),
            ExpectedLayout(LayoutPacks.M3_EXPRESSIVE, 12, 16, 24, NavIndicatorRadius(999.dp), 14, 0.0, 0.0f, 10, true, null, CornerProfile.ROUNDED, DensityProfile.COMFORTABLE, MotionProfile.EXPRESSIVE),
            ExpectedLayout(LayoutPacks.CYBERPUNK, 0, 0, 0, NavIndicatorRadius(0.dp), 10, 1.0, 1.2f, 4, true, null, CornerProfile.SHARP, DensityProfile.COMPACT, MotionProfile.EXPRESSIVE),
            ExpectedLayout(LayoutPacks.POLISHED, 10, 16, 22, NavIndicatorRadius(12.dp), 14, 1.0, 0.2f, 12, true, null, CornerProfile.ROUNDED, DensityProfile.COMFORTABLE, MotionProfile.STANDARD),
            ExpectedLayout(LayoutPacks.ORBITAL, 14, 20, 26, NavIndicatorRadius(999.dp), 12, 1.0, 0.8f, 10, true, null, CornerProfile.PILLED, DensityProfile.STANDARD, MotionProfile.EXPRESSIVE),
            ExpectedLayout(LayoutPacks.COMPACT, 6, 10, 14, NavIndicatorRadius(6.dp), 10, 1.0, 0.2f, 8, true, null, CornerProfile.ROUNDED, DensityProfile.COMPACT, MotionProfile.STANDARD),
            ExpectedLayout(LayoutPacks.STARGATE, 4, 6, 10, NavIndicatorRadius(4.dp), 10, 1.0, 1.2f, 8, true, null, CornerProfile.SHARP, DensityProfile.COMPACT, MotionProfile.EXPRESSIVE),
            ExpectedLayout(LayoutPacks.WINAMP, 0, 1, 2, NavIndicatorRadius(0.dp), 8, 1.5, 0.9f, 8, true, null, CornerProfile.SHARP, DensityProfile.COMPACT, MotionProfile.STANDARD),
            ExpectedLayout(LayoutPacks.PSP_XMB, 8, 12, 16, NavIndicatorRadius(8.dp), 12, 1.0, 0.4f, 10, false, null, CornerProfile.ROUNDED, DensityProfile.STANDARD, MotionProfile.EXPRESSIVE),
            ExpectedLayout(LayoutPacks.MAC_AQUA, 8, 12, 16, NavIndicatorRadius(10.dp), 12, 1.0, 0.1f, 10, true, null, CornerProfile.ROUNDED, DensityProfile.STANDARD, MotionProfile.STANDARD),
        )

        assertEquals(21, expected.size)
        assertEquals(21, CanonicalLayoutPacks.ALL.size)
        assertTrue(MotionProfile.entries.contains(MotionProfile.REDUCED))

        val density = Density(1f)
        val box = Size(100f, 40f)
        for (spec in expected) {
            val pack = spec.pack
            assertEquals("${pack.key} cornerSmall", spec.cornerSmall.dp, pack.cornerSmall)
            assertEquals("${pack.key} cornerMedium", spec.cornerMedium.dp, pack.cornerMedium)
            assertEquals("${pack.key} cornerLarge", spec.cornerLarge.dp, pack.cornerLarge)
            assertEquals("${pack.key} navIndicatorRadius", spec.navRadius, pack.navIndicatorRadius)
            assertEquals("${pack.key} spacingUnit", spec.spacingUnit.dp, pack.spacingUnit)
            assertEquals("${pack.key} borderWidth", spec.borderWidth.dp, pack.borderWidth)
            assertEquals("${pack.key} headerLetterSpacing", spec.headerLetterSpacing, pack.headerLetterSpacing, 0.001f)
            assertEquals("${pack.key} look.gap", spec.gap.dp, pack.look.gap)
            assertEquals("${pack.key} look.chips", spec.chips, pack.look.chips)
            assertEquals("${pack.key} look.measure", spec.measure?.dp, pack.look.measure)
            assertEquals("${pack.key} cornerProfile", spec.cornerProfile, pack.cornerProfile)
            assertEquals("${pack.key} densityProfile", spec.densityProfile, pack.densityProfile)
            assertEquals("${pack.key} motionProfile", spec.motionProfile, pack.motionProfile)

            val scheme = buildLinkpointColorScheme(Palettes.ALL.first(), pack)
            val extra = buildLinkpointExtraColors(Palettes.ALL.first(), pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            assertEquals("${pack.key} resolved spacingUnit", pack.spacingUnit, resolved.spacingUnit)
            assertEquals("${pack.key} resolved chipsEnabled", pack.look.chips, resolved.chipsEnabled)
            assertEquals("${pack.key} resolved recessedSurface", scheme.surfaceDim, resolved.recessedSurface)
            assertEquals("${pack.key} resolved highlightedSurface", scheme.surfaceBright, resolved.highlightedSurface)
            assertEquals("${pack.key} resolved cornerProfile", pack.cornerProfile, resolved.cornerProfile)
            assertEquals("${pack.key} resolved densityProfile", pack.densityProfile, resolved.densityProfile)
            assertEquals("${pack.key} resolved motionProfile", pack.motionProfile, resolved.motionProfile)
        }

        // Chamfer packs (Cyberpunk asymmetric two-corner, Stargate symmetric four-corner) resolve CutCornerShape
        // while keeping navIndicatorRadius tokens unchanged
        for (chamferPack in listOf(LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE)) {
            val chamferNav = LookResolver.navIndicatorShapeFor(chamferPack)
            assertTrue(
                "${chamferPack.key} navIndicatorShapeFor must be CutCornerShape, got ${chamferNav::class.simpleName}",
                chamferNav is CutCornerShape,
            )
            val cut = chamferNav as CutCornerShape
            val expectedFlatOrCut = if (chamferPack == LayoutPacks.CYBERPUNK) 0f else 4f
            assertEquals("${chamferPack.key} topStart cut", expectedFlatOrCut, cut.topStart.toPx(box, density), 0.01f)
            assertEquals("${chamferPack.key} topEnd cut", 4f, cut.topEnd.toPx(box, density), 0.01f)
            assertEquals("${chamferPack.key} bottomEnd cut", expectedFlatOrCut, cut.bottomEnd.toPx(box, density), 0.01f)
            assertEquals("${chamferPack.key} bottomStart cut", 4f, cut.bottomStart.toPx(box, density), 0.01f)
        }

        // Non-chamfer 0dp packs continue to collapse to RectangleShape
        for (sharpPack in listOf(LayoutPacks.BRUTALIST, LayoutPacks.SWISS, LayoutPacks.WIN95)) {
            assertEquals(
                "${sharpPack.key} navIndicatorShapeFor must remain RectangleShape",
                RectangleShape,
                LookResolver.navIndicatorShapeFor(sharpPack),
            )
        }

        // LCARS resolves asymmetric four-corner {0, 999, 999, 0} pill nav indicators directly from tokens
        val lcarsNav = LookResolver.navIndicatorShapeFor(LayoutPacks.LCARS) as RoundedCornerShape
        assertEquals(0f, lcarsNav.topStart.toPx(box, density), 0.01f)
        assertEquals(999f, lcarsNav.topEnd.toPx(box, density), 0.01f)
        assertEquals(999f, lcarsNav.bottomEnd.toPx(box, density), 0.01f)
        assertEquals(0f, lcarsNav.bottomStart.toPx(box, density), 0.01f)

        val m3Nav = LookResolver.navIndicatorShapeFor(LayoutPacks.M3_EXPRESSIVE) as RoundedCornerShape
        assertEquals(999f, m3Nav.topStart.toPx(box, density), 0.01f)
        assertEquals(999f, m3Nav.topEnd.toPx(box, density), 0.01f)
        assertEquals(999f, m3Nav.bottomEnd.toPx(box, density), 0.01f)
        assertEquals(999f, m3Nav.bottomStart.toPx(box, density), 0.01f)

        // retro_os (win95) enables filter chips
        assertTrue("retro_os (win95) must enable look.chips", LayoutPacks.byKey("retro_os").look.chips)
    }

    @Test
    fun all64CanonicalPalettesExposeValidEffectsMetadata() {
        assertEquals(64, CanonicalPalettes.ALL.size)
        var metallicCount = 0
        var blurCount = 0
        var gradientCount = 0
        var overlayCount = 0
        var shimmerCount = 0
        for (palette in CanonicalPalettes.ALL) {
            val effects = palette.effects
            assertNotNull("Canonical palette '${palette.key}' missing effects", effects)
            val shadows = effects!!.shadows
            assertTrue("${palette.key} shadows.elevation >= 0", shadows.elevation >= 0f)
            assertTrue("${palette.key} shadows.blur >= 0", shadows.blur >= 0f)
            val metallic = effects.metallic
            if (metallic != null) {
                metallicCount++
                assertTrue("${palette.key} metallic intensity in [0, 1]", metallic.intensity in 0f..1f)
            }
            val blur = effects.blur
            if (blur != null) {
                blurCount++
                assertTrue("${palette.key} blur radius >= 0", blur.radius >= 0f)
            }
            val gradients = effects.gradients
            if (gradients != null) {
                gradientCount++
                assertTrue("${palette.key} gradients stops non-empty", gradients.stops.isNotEmpty())
            }
            val overlays = effects.overlays
            if (overlays != null) {
                overlayCount++
                assertTrue("${palette.key} overlay opacity in [0, 1]", overlays.opacity in 0f..1f)
                assertTrue("${palette.key} overlay blendMode non-blank", overlays.blendMode.isNotBlank())
            }
            val shimmer = effects.shimmer
            if (shimmer != null) {
                shimmerCount++
                assertTrue("${palette.key} shimmer intensity in [0, 1]", shimmer.intensity in 0f..1f)
            }
        }
        assertTrue("Expected metallic effects across canonical palettes", metallicCount >= 33)
        assertTrue("Expected blur effects across canonical palettes", blurCount >= 8)
        assertTrue("Expected gradient effects across canonical palettes", gradientCount >= 2)
        assertTrue("Expected overlay effects across canonical palettes", overlayCount >= 6)
        assertTrue("Expected shimmer effects across canonical palettes", shimmerCount >= 8)
    }

    @Test
    fun all64PalettesPassStatusHueSeparationRules() {
        assertEquals(64, Palettes.ALL.size)
        // Verify HSL helper sanity against known primaries
        assertEquals(0, ColorContrast.toHsl(Color.Red).h)
        assertEquals(120, ColorContrast.toHsl(Color.Green).h)
        assertEquals(240, ColorContrast.toHsl(Color.Blue).h)
        assertEquals(20, ColorContrast.hueDistance(350, 10))
        assertEquals(180, ColorContrast.hueDistance(0, 180))

        for (palette in Palettes.ALL) {
            val pri = Color(palette.c.getValue("pri"))
            val ok = Color(palette.c.getValue("ok"))
            val warn = Color(palette.c.getValue("warn"))
            val err = Color(palette.c.getValue("err"))

            assertTrue(
                "Palette '${palette.key}' failed status-hue.error-distinct-from-primary " +
                    "(hueDelta=${ColorContrast.hueDistance(ColorContrast.toHsl(err).h, ColorContrast.toHsl(pri).h)}deg, " +
                    "contrast=${"%.2f".format(ColorContrast.contrastRatio(err, pri))}:1)",
                ColorContrast.isStatusDistinctFromPrimary(error = err, primary = pri),
            )
            assertTrue(
                "Palette '${palette.key}' failed status-hue.semantic-triad-distinct " +
                    "(ok/err=${ColorContrast.hueDistance(ColorContrast.toHsl(ok).h, ColorContrast.toHsl(err).h)}deg, " +
                    "warn/err=${ColorContrast.hueDistance(ColorContrast.toHsl(warn).h, ColorContrast.toHsl(err).h)}deg, " +
                    "ok/warn=${ColorContrast.hueDistance(ColorContrast.toHsl(ok).h, ColorContrast.toHsl(warn).h)}deg)",
                ColorContrast.isStatusTriadDistinct(ok = ok, warn = warn, error = err),
            )
        }
    }

    @Test
    fun all21LayoutPacksResolveMonotonicDensityTokensWith48DpTouchFloor() {
        assertEquals(21, LayoutPacks.ALL.size)

        val compact = LookResolver.densityTokensFor(DensityProfile.COMPACT)
        val standard = LookResolver.densityTokensFor(DensityProfile.STANDARD)
        val comfortable = LookResolver.densityTokensFor(DensityProfile.COMFORTABLE)

        assertTrue(compact.controlHorizontalPadding < standard.controlHorizontalPadding)
        assertTrue(standard.controlHorizontalPadding < comfortable.controlHorizontalPadding)
        assertTrue(compact.controlVerticalPadding < standard.controlVerticalPadding)
        assertTrue(standard.controlVerticalPadding < comfortable.controlVerticalPadding)
        assertTrue(compact.menuItemHorizontalPadding < standard.menuItemHorizontalPadding)
        assertTrue(standard.menuItemHorizontalPadding < comfortable.menuItemHorizontalPadding)
        assertEquals(5.dp, compact.hudChipHorizontalPadding)
        assertEquals(6.dp, standard.hudChipHorizontalPadding)
        assertEquals(7.dp, comfortable.hudChipHorizontalPadding)
        assertEquals(3.dp, compact.hudChipIconGap)
        assertEquals(4.dp, standard.hudChipIconGap)
        assertEquals(5.dp, comfortable.hudChipIconGap)
        assertTrue(compact.hudChipHorizontalPadding < compact.menuItemHorizontalPadding)
        assertTrue(standard.hudChipHorizontalPadding < standard.menuItemHorizontalPadding)
        assertTrue(comfortable.hudChipHorizontalPadding < comfortable.menuItemHorizontalPadding)
        assertTrue(compact.menuItemVerticalPadding < standard.menuItemVerticalPadding)
        assertTrue(standard.menuItemVerticalPadding < comfortable.menuItemVerticalPadding)
        assertTrue(compact.rowVerticalPadding < standard.rowVerticalPadding)
        assertTrue(standard.rowVerticalPadding < comfortable.rowVerticalPadding)
        assertTrue(compact.microSpacing < standard.microSpacing)
        assertTrue(standard.microSpacing < comfortable.microSpacing)
        assertTrue(compact.compactSpacing < standard.compactSpacing)
        assertTrue(standard.compactSpacing < comfortable.compactSpacing)
        assertTrue(compact.microSpacing < compact.compactSpacing)
        assertTrue(compact.compactSpacing < compact.listSpacing)
        assertTrue(standard.microSpacing < standard.compactSpacing)
        assertTrue(standard.compactSpacing < standard.listSpacing)
        assertTrue(comfortable.microSpacing < comfortable.compactSpacing)
        assertTrue(comfortable.compactSpacing < comfortable.listSpacing)
        assertTrue(compact.listSpacing < standard.listSpacing)
        assertTrue(standard.listSpacing < comfortable.listSpacing)
        assertTrue(compact.screenPadding < standard.screenPadding)
        assertTrue(standard.screenPadding < comfortable.screenPadding)
        assertTrue(compact.cardPadding < standard.cardPadding)
        assertTrue(standard.cardPadding < comfortable.cardPadding)
        assertTrue(compact.sectionSpacing < standard.sectionSpacing)
        assertTrue(standard.sectionSpacing < comfortable.sectionSpacing)

        val palette = Palettes.ALL.first()
        val byProfile = mutableMapOf<DensityProfile, Int>()
        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val resolved = LookResolver.resolve(pack, scheme, extra)
            val tokens = resolved.densityTokens

            assertEquals("${pack.key} densityProfile", pack.densityProfile, tokens.densityProfile)
            assertEquals(
                "${pack.key} densityTokens match resolver",
                LookResolver.densityTokensFor(pack),
                tokens,
            )
            if (pack.navChrome != NavChrome.SWISS_GRID &&
                pack.navChrome != NavChrome.FRUTIGER_AERO &&
                pack.navChrome != NavChrome.BOTTOM_TERMINAL &&
                !(pack.densityProfile == DensityProfile.COMPACT && pack.look.gap > 0.dp)
            ) {
                assertEquals(
                    "${pack.key} densityTokens match profile defaults",
                    LookResolver.densityTokensFor(pack.densityProfile),
                    tokens,
                )
            }
            assertTrue(
                "${pack.key} must preserve >= 48.dp minimum touch target",
                tokens.minTouchTarget >= 48.dp,
            )
            byProfile[pack.densityProfile] = (byProfile[pack.densityProfile] ?: 0) + 1
        }

        assertEquals(6.dp, compact.listSpacing)
        assertEquals(4.dp, LookResolver.listSpacingFor(LayoutPacks.BRUTALIST))
        assertEquals(4.dp, LookResolver.densityTokensFor(LayoutPacks.BRUTALIST).listSpacing)
        assertEquals(9.dp, LookResolver.listSpacingFor(LayoutPacks.TERMINAL))
        assertEquals(9.dp, LookResolver.densityTokensFor(LayoutPacks.TERMINAL).listSpacing)
        assertEquals(10.dp, LookResolver.listSpacingFor(LayoutPacks.PIP_BOY))
        assertEquals(10.dp, LookResolver.densityTokensFor(LayoutPacks.PIP_BOY).listSpacing)

        assertEquals(9, byProfile[DensityProfile.COMPACT])
        assertEquals(7, byProfile[DensityProfile.STANDARD])
        assertEquals(5, byProfile[DensityProfile.COMFORTABLE])
    }

    @Test
    fun compactDensityOverrideAppliesCompactTokensAcrossAllLayoutPacksWhilePreserving48DpFloor() {
        val palette = Palettes.ALL.first()
        val compactDefault = LookResolver.densityTokensFor(DensityProfile.COMPACT)

        for (pack in LayoutPacks.ALL) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val normal = LookResolver.resolve(pack, scheme, extra, compactDensityEnabled = false).densityTokens
            val overridden = LookResolver.resolve(pack, scheme, extra, compactDensityEnabled = true).densityTokens

            assertEquals("${pack.key} overridden densityProfile", DensityProfile.COMPACT, overridden.densityProfile)
            assertEquals(
                "${pack.key} overridden tokens match densityTokensFor",
                LookResolver.densityTokensFor(pack, compactDensityEnabled = true),
                overridden,
            )
            assertEquals("${pack.key} keeps 48dp touch target floor", 48.dp, overridden.minTouchTarget)
            assertEquals("${pack.key} compact screenPadding", compactDefault.screenPadding, overridden.screenPadding)
            assertEquals("${pack.key} compact cardPadding", compactDefault.cardPadding, overridden.cardPadding)
            assertEquals("${pack.key} compact sectionSpacing", compactDefault.sectionSpacing, overridden.sectionSpacing)

            if (pack.densityProfile != DensityProfile.COMPACT) {
                assertTrue(
                    "${pack.key} compact override must tighten screenPadding (${overridden.screenPadding} < ${normal.screenPadding})",
                    overridden.screenPadding < normal.screenPadding,
                )
                assertTrue(
                    "${pack.key} compact override must tighten listSpacing (${overridden.listSpacing} < ${normal.listSpacing})",
                    overridden.listSpacing < normal.listSpacing,
                )
            }
        }

        // Brutalist keeps its 4dp compact listSpacing under compact override
        assertEquals(4.dp, LookResolver.densityTokensFor(LayoutPacks.BRUTALIST, compactDensityEnabled = true).listSpacing)
    }

    @Test
    fun all21LayoutPacksDifferentiateStandardAndExpressiveMotionProfiles() {
        assertEquals(21, LayoutPacks.ALL.size)

        val standardTokens = MotionResolver.resolve(MotionProfile.STANDARD)
        assertEquals(MotionProfile.STANDARD, standardTokens.requestedProfile)
        assertEquals(MotionProfile.STANDARD, standardTokens.effectiveProfile)
        assertFalse(standardTokens.isExpressiveActive)
        assertFalse(standardTokens.isMotionCollapsed)
        assertFalse(standardTokens.isSpringSettle)
        assertEquals(280, standardTokens.settleDurationMs)
        assertEquals(120, standardTokens.pressDurationMs)
        assertTrue("Standard press duration must be in 80..150 ms", standardTokens.pressDurationMs in 80..150)
        assertEquals(200, standardTokens.reflowDurationMs)
        assertEquals(180, standardTokens.toggleSlideDurationMs)
        assertEquals(MotionResolver.STANDARD_SETTLE_EASING, standardTokens.settleEasing)
        assertTrue(standardTokens.settleSpec<Float>() is TweenSpec<Float>)

        val expressiveKeys = mutableSetOf<String>()
        val standardKeys = mutableSetOf<String>()
        for (pack in LayoutPacks.ALL) {
            val resolved = MotionResolver.resolve(pack)
            assertFalse("${pack.key} should not collapse under normal conditions", resolved.isMotionCollapsed)
            if (pack.motionProfile == MotionProfile.EXPRESSIVE) {
                expressiveKeys += pack.key
                assertTrue("${pack.key} must activate expressive motion", resolved.isExpressiveActive)
                assertEquals(MotionProfile.EXPRESSIVE, resolved.effectiveProfile)
                assertTrue("${pack.key} must use spring-backed settle", resolved.isSpringSettle)
                assertTrue("${pack.key} settleSpec must be SpringSpec", resolved.settleSpec<Float>() is SpringSpec<Float>)
                assertNotEquals(
                    "${pack.key} expressive tokens must differ from standard",
                    standardTokens.settleDurationMs,
                    resolved.settleDurationMs,
                )
            } else {
                standardKeys += pack.key
                assertFalse("${pack.key} must use standard motion", resolved.isExpressiveActive)
                assertEquals(MotionProfile.STANDARD, resolved.effectiveProfile)
                assertFalse("${pack.key} must not use spring settle", resolved.isSpringSettle)
                assertEquals(standardTokens, resolved)
            }
        }

        assertEquals(6, expressiveKeys.size)
        assertEquals(15, standardKeys.size)
        assertEquals(
            setOf("liquid_glass", "m3_expressive", "cyberpunk", "orbital", "stargate", "psp_xmb"),
            expressiveKeys,
        )
    }

    @Test
    fun m3ExpressiveMatchesCanonicalTrackingBorderMotionFontTonalOutlineAndDefaultPack() {
        val m3 = LayoutPacks.M3_EXPRESSIVE
        assertEquals(m3, LayoutPacks.DEFAULT)
        assertEquals(0.dp, m3.borderWidth)
        assertEquals(0.0f, m3.headerLetterSpacing, 0.0001f)
        assertEquals(MotionProfile.EXPRESSIVE, m3.motionProfile)
        assertEquals(PackFontRegistry.ROBOTO, m3.displayFontFamily)
        assertEquals(PackFontRegistry.ROBOTO, m3.bodyFontFamily)

        val typo = LayoutPacks.typographyFor(m3)
        assertEquals(0.sp, typo.headlineLarge.letterSpacing)
        assertEquals(0.sp, typo.headlineMedium.letterSpacing)
        assertEquals(0.sp, typo.headlineSmall.letterSpacing)
        assertEquals(0.sp, typo.titleLarge.letterSpacing)
        assertEquals(0.sp, typo.titleMedium.letterSpacing)
        assertEquals(0.sp, typo.titleSmall.letterSpacing)
        assertEquals(PackFontRegistry.ROBOTO, typo.headlineMedium.fontFamily)
        assertEquals(PackFontRegistry.ROBOTO, typo.bodyMedium.fontFamily)

        val motion = MotionResolver.resolve(m3)
        assertTrue(motion.isExpressiveActive)
        assertTrue(motion.isSpringSettle)
        assertFalse(motion.isMotionCollapsed)

        val palette = Palettes.byKey("material_design_dark")
        val scheme = buildLinkpointColorScheme(palette, m3)
        val extra = buildLinkpointExtraColors(palette, m3)
        val look = LookResolver.resolve(m3, scheme, extra)
        assertNull("M3_EXPRESSIVE tonal cards must be borderless", look.cardBorder)
        assertNull("M3_EXPRESSIVE tonal panels must be borderless when borderWidth is 0.dp", look.panelBorder)
        assertEquals(0.dp, look.cardAccentBarWidth)
        assertEquals(2.dp, look.cardAccentOutlineWidth)
        assertNotEquals(Color.Transparent, look.cardAccentOutlineColor)
    }

    @Test
    fun softCardPacksResolveThreeDpStartAccentBarWithTransparentDefaultAndContrastCalibration() {
        val softPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
            LayoutPacks.MAC_AQUA,
        )
        val palettes = listOf(
            Palettes.byKey("ink"),
            Palettes.byKey("paper"),
            Palettes.byKey("aero"),
        )
        val epsilon = 0.01

        for (pack in softPacks) {
            assertEquals("${pack.key} must use CardStyle.SOFT", CardStyle.SOFT, pack.look.card)
            for (palette in palettes) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, scheme, extra)
                val tag = "${pack.key}x${palette.key}"

                assertEquals("$tag cardAccentBarWidth must be 3.dp", 3.dp, look.cardAccentBarWidth)
                assertEquals("$tag cardAccentBarColor must stay Transparent", Color.Transparent, look.cardAccentBarColor)
                assertEquals("$tag cardAccentOutlineWidth must stay 0.dp", 0.dp, look.cardAccentOutlineWidth)
                assertEquals("$tag cardTopRuleWidth must stay 0.dp", 0.dp, look.cardTopRuleWidth)
                assertEquals("$tag cardBottomRuleWidth must stay 0.dp", 0.dp, look.cardBottomRuleWidth)

                assertEquals(
                    "$tag unaccented soft card must resolve Transparent draw color",
                    Color.Transparent,
                    resolveThemedCardAccentBarDrawColor(
                        accentColor = look.cardAccentBarColor,
                        look = look,
                        containerColor = look.cardSurface,
                        colorScheme = scheme,
                    ),
                )

                val lowContrastSeed = look.cardContrastSurface
                val calibratedStandard = resolveThemedCardAccentBarDrawColor(
                    accentColor = lowContrastSeed,
                    look = look,
                    containerColor = look.cardSurface,
                    colorScheme = scheme,
                )
                assertNotEquals("$tag standard accent draw color must not be Transparent", Color.Transparent, calibratedStandard)
                val standardBg = if (look.cardSurface.alpha < 1f) {
                    ColorContrast.compositeOver(look.cardSurface, scheme.surface)
                } else {
                    look.cardSurface.copy(alpha = 1f)
                }
                val standardRatio = ColorContrast.contrastRatio(calibratedStandard, standardBg)
                assertTrue(
                    "$tag standard soft card accent bar contrast ($standardRatio) must meet chromeFloor (${look.chromeFloor})",
                    standardRatio >= look.chromeFloor - epsilon,
                )

                val frostedSpec = resolveFrostedSurfaceTreatment(
                    resolvedContainer = look.cardSurface,
                    isLight = extra.isLight,
                    colorScheme = scheme,
                    minTextContrast = look.textFloor,
                    minChromeContrast = look.chromeFloor,
                )
                val calibratedFrosted = resolveThemedCardAccentBarDrawColor(
                    accentColor = lowContrastSeed,
                    look = look,
                    containerColor = look.cardSurface,
                    colorScheme = scheme,
                    frostedCardSpec = frostedSpec,
                )
                assertNotEquals("$tag frosted accent draw color must not be Transparent", Color.Transparent, calibratedFrosted)
                for (bg in frostedSpec.compositeEnvelope) {
                    val frostedRatio = ColorContrast.contrastRatio(calibratedFrosted, bg)
                    assertTrue(
                        "$tag frosted soft card accent bar contrast ($frostedRatio) must meet chromeFloor (${look.chromeFloor})",
                        frostedRatio >= look.chromeFloor - epsilon,
                    )
                }
            }
        }
    }

    @Test
    fun reducedMotionAndPowerSuspensionCollapseMotionToZeroAcrossAll21Packs() {
        for (pack in LayoutPacks.ALL) {
            val reduced = MotionResolver.resolve(pack.motionProfile, reducedMotion = true)
            val powerSuspended = MotionResolver.resolve(pack.motionProfile, powerOrThermalSuspended = true)

            for (collapsed in listOf(reduced, powerSuspended)) {
                assertTrue("${pack.key} must be collapsed", collapsed.isMotionCollapsed)
                assertFalse("${pack.key} expressive must be disabled when collapsed", collapsed.isExpressiveActive)
                assertFalse("${pack.key} spring settle must be disabled when collapsed", collapsed.isSpringSettle)
                assertEquals("${pack.key} settleDurationMs == 0", 0, collapsed.settleDurationMs)
                assertEquals("${pack.key} pressDurationMs == 0", 0, collapsed.pressDurationMs)
                assertEquals("${pack.key} reflowDurationMs == 0", 0, collapsed.reflowDurationMs)
                assertEquals("${pack.key} toggleSlideDurationMs == 0", 0, collapsed.toggleSlideDurationMs)
                assertEquals("${pack.key} settleSpec == snap()", snap<Float>(), collapsed.settleSpec<Float>())
                assertEquals("${pack.key} pressSpec == snap()", snap<Float>(), collapsed.pressSpec<Float>())
                assertEquals("${pack.key} reflowSpec == snap()", snap<Float>(), collapsed.reflowSpec<Float>())
                assertEquals("${pack.key} toggleSlideSpec == snap()", snap<Float>(), collapsed.toggleSlideSpec<Float>())
                assertEquals(EnterTransition.None, collapsed.expandEnterTransition())
                assertEquals(ExitTransition.None, collapsed.shrinkExitTransition())
                assertEquals(EnterTransition.None, collapsed.bannerEnterTransition())
                assertEquals(ExitTransition.None, collapsed.bannerExitTransition())
            }
        }
    }

    @Test
    fun uiEffectsPolicyTracksExpressiveMotionActiveAndDowngradedStates() {
        val activeExpressive = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            hardwareTier = DeviceHardwareTier.STANDARD,
            motionProfile = MotionProfile.EXPRESSIVE,
        )
        assertTrue(activeExpressive.expressiveMotionEnabled)
        assertFalse(activeExpressive.expressiveMotionDowngraded)

        val constrained = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            hardwareTier = DeviceHardwareTier.CONSTRAINED,
            motionProfile = MotionProfile.EXPRESSIVE,
        )
        assertFalse(constrained.expressiveMotionEnabled)
        assertTrue(constrained.expressiveMotionDowngraded)

        val powerSuspended = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            hardwareTier = DeviceHardwareTier.STANDARD,
            appBatterySaver = true,
            motionProfile = MotionProfile.EXPRESSIVE,
        )
        assertFalse(powerSuspended.expressiveMotionEnabled)
        assertTrue(powerSuspended.expressiveMotionDowngraded)

        val reducedMotion = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            hardwareTier = DeviceHardwareTier.STANDARD,
            reducedMotion = true,
            motionProfile = MotionProfile.EXPRESSIVE,
        )
        assertFalse(reducedMotion.expressiveMotionEnabled)
        assertTrue(reducedMotion.expressiveMotionDowngraded)

        val standardPack = UiEffectsPolicy.resolve(
            crtPreference = true,
            glassPreference = true,
            hardwareTier = DeviceHardwareTier.CONSTRAINED,
            motionProfile = MotionProfile.STANDARD,
        )
        assertFalse(standardPack.expressiveMotionEnabled)
        assertFalse(standardPack.expressiveMotionDowngraded)

        // Constrained hardware downgrades EXPRESSIVE layout packs to STANDARD non-collapsed motion
        val downgradedTokens = MotionResolver.resolve(
            layout = LayoutPacks.CYBERPUNK,
            uiEffectsState = constrained,
            reducedMotion = false,
        )
        assertFalse(downgradedTokens.isMotionCollapsed)
        assertFalse(downgradedTokens.isExpressiveActive)
        assertEquals(MotionProfile.STANDARD, downgradedTokens.effectiveProfile)
        assertEquals(MotionResolver.STANDARD_SETTLE_DURATION_MS, downgradedTokens.settleDurationMs)
    }

    @Test
    fun contrastSafeContainerAndSubtleTintHelpersMeetWcagAaAcrossAllCombos() {
        assertEquals("Expected 64 canonical palettes", 64, Palettes.ALL.size)
        assertEquals("Expected 21 layout packs", 21, LayoutPacks.ALL.size)

        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${layout.key}"
                val scheme = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout, scheme)

                for (tone in ContainerTone.entries) {
                    val opaquePair = scheme.opaqueContainerColors(tone)
                    assertEquals("$tag opaqueContainerColors($tone).container must be opaque", 1f, opaquePair.container.alpha, 0.001f)
                    assertEquals("$tag opaqueContainerColors($tone).content must be opaque", 1f, opaquePair.content.alpha, 0.001f)
                    assertContrast(
                        "$tag opaqueContainerColors($tone)",
                        opaquePair.content,
                        opaquePair.container,
                        ColorContrast.WCAG_AA_TEXT,
                    )

                    val defaultTint = scheme.subtleContainerTint(tone)
                    val clampedHighTint = scheme.subtleContainerTint(tone, alpha = 0.65f)
                    for ((variantName, tint) in listOf("default" to defaultTint, "clampedHigh" to clampedHighTint)) {
                        assertTrue(
                            "$tag subtleContainerTint($tone, $variantName) alpha ${tint.alpha} exceeded $MAX_SUBTLE_CONTAINER_TINT_ALPHA",
                            tint.alpha <= MAX_SUBTLE_CONTAINER_TINT_ALPHA + 0.0001f,
                        )
                        val overSurface = ColorContrast.compositeOver(tint, scheme.surface)
                        val overSurfaceHigh = ColorContrast.compositeOver(tint, scheme.surfaceContainerHigh)
                        val overSurfaceHighest = ColorContrast.compositeOver(tint, scheme.surfaceContainerHighest)
                        val toneAccent = when (tone) {
                            ContainerTone.PRIMARY -> scheme.primary
                            ContainerTone.SECONDARY -> scheme.secondary
                            ContainerTone.TERTIARY -> scheme.tertiary
                            ContainerTone.ERROR -> scheme.error
                        }
                        val backdrops = listOf(
                            "surface" to overSurface,
                            "surfaceContainerHigh" to overSurfaceHigh,
                            "surfaceContainerHighest" to overSurfaceHighest,
                        )
                        for ((bgName, compositedBg) in backdrops) {
                            assertContrast(
                                "$tag onSurface on subtleContainerTint($tone, $variantName) over $bgName",
                                scheme.onSurface,
                                compositedBg,
                                ColorContrast.WCAG_AA_TEXT,
                            )
                            assertContrast(
                                "$tag onSurfaceVariant on subtleContainerTint($tone, $variantName) over $bgName",
                                scheme.onSurfaceVariant,
                                compositedBg,
                                ColorContrast.WCAG_AA_TEXT,
                            )
                            assertContrast(
                                "$tag primary on subtleContainerTint($tone, $variantName) over $bgName",
                                scheme.primary,
                                compositedBg,
                                ColorContrast.WCAG_AA_TEXT,
                            )
                            assertContrast(
                                "$tag $tone accent on subtleContainerTint($tone, $variantName) over $bgName",
                                toneAccent,
                                compositedBg,
                                ColorContrast.WCAG_AA_TEXT,
                            )
                            assertContrast(
                                "$tag mutedOnSurface on subtleContainerTint($tone, $variantName) over $bgName",
                                extra.mutedOnSurface,
                                compositedBg,
                                ColorContrast.WCAG_AA_TEXT,
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun searchHighlightColorsMeetWcagAaAcrossAllPalettesAndChatSurfaces() {
        assertEquals("Expected 64 canonical palettes", 64, Palettes.ALL.size)
        assertEquals("Expected 21 layout packs", 21, LayoutPacks.ALL.size)

        val previouslyFailingSubtleTintPalettes = mapOf(
            "stargate_sg1" to listOf(ContainerTone.TERTIARY),
            "cobalt" to listOf(ContainerTone.SECONDARY, ContainerTone.TERTIARY),
            "lcars_tng" to listOf(ContainerTone.TERTIARY),
            "gold" to listOf(ContainerTone.SECONDARY),
            "liquid_glass_dark" to listOf(ContainerTone.SECONDARY),
        )
        val previouslyFailingSearchPalettes = setOf(
            "stargate_atlantis",
            "stargate_sg1",
            "material_design_dark",
            "emerald",
        )
        val seenSubtlePalettes = mutableSetOf<String>()
        val seenSearchPalettes = mutableSetOf<String>()

        for (palette in Palettes.ALL) {
            for (layout in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${layout.key}"
                val scheme = buildLinkpointColorScheme(palette, layout)
                val highlight = scheme.searchHighlightColors()

                assertEquals("$tag activeBackground must be opaque", 1f, highlight.activeBackground.alpha, 0.001f)
                assertEquals("$tag activeForeground must be opaque", 1f, highlight.activeForeground.alpha, 0.001f)
                assertContrast(
                    "$tag searchHighlight active pair",
                    highlight.activeForeground,
                    highlight.activeBackground,
                    ColorContrast.WCAG_AA_TEXT,
                )
                assertTrue(
                    "$tag inactive highlight must stay visible (alpha=${highlight.inactiveBackground.alpha})",
                    highlight.inactiveBackground.alpha >= MIN_VISIBLE_SEARCH_HIGHLIGHT_ALPHA,
                )
                assertTrue(
                    "$tag inactive and active search highlight backgrounds must remain visually distinct",
                    highlight.inactiveBackground != highlight.activeBackground,
                )

                val chatSurfaces = listOf(
                    "surface" to scheme.surface,
                    "surfaceContainerLow" to scheme.surfaceContainerLow,
                    "surfaceContainer" to scheme.surfaceContainer,
                    "surfaceContainerHigh" to scheme.surfaceContainerHigh,
                )
                for ((surfaceName, bg) in chatSurfaces) {
                    val compositedInactiveBg = ColorContrast.compositeOver(highlight.inactiveBackground, bg)
                    if (highlight.inactiveForeground == Color.Unspecified) {
                        assertContrast(
                            "$tag onSurface on inactive search highlight over $surfaceName",
                            scheme.onSurface,
                            compositedInactiveBg,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                        assertContrast(
                            "$tag onSurfaceVariant on inactive search highlight over $surfaceName",
                            scheme.onSurfaceVariant,
                            compositedInactiveBg,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                    } else {
                        assertEquals(
                            "$tag fallback inactiveBackground must be opaque",
                            1f,
                            highlight.inactiveBackground.alpha,
                            0.001f,
                        )
                        assertContrast(
                            "$tag fallback inactiveForeground on inactiveBackground over $surfaceName",
                            highlight.inactiveForeground,
                            compositedInactiveBg,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                    }
                }

                if (palette.key in previouslyFailingSearchPalettes) {
                    seenSearchPalettes.add(palette.key)
                }
                previouslyFailingSubtleTintPalettes[palette.key]?.let { tones ->
                    seenSubtlePalettes.add(palette.key)
                    for (tone in tones) {
                        val tint = scheme.subtleContainerTint(tone)
                        val accent = when (tone) {
                            ContainerTone.PRIMARY -> scheme.primary
                            ContainerTone.SECONDARY -> scheme.secondary
                            ContainerTone.TERTIARY -> scheme.tertiary
                            ContainerTone.ERROR -> scheme.error
                        }
                        assertContrast(
                            "$tag regression subtleContainerTint($tone) on surfaceContainerHigh",
                            accent,
                            ColorContrast.compositeOver(tint, scheme.surfaceContainerHigh),
                            ColorContrast.WCAG_AA_TEXT,
                        )
                    }
                }
            }
        }

        assertEquals(previouslyFailingSubtleTintPalettes.keys, seenSubtlePalettes)
        assertEquals(previouslyFailingSearchPalettes, seenSearchPalettes)
    }

    @Test
    fun searchHighlightColorsRespectHighContrastAcrossAll64PalettesInStandardAndOledVoidModes() {
        assertEquals("Expected 64 canonical palettes", 64, Palettes.ALL.size)
        val modes = listOf(
            "standard" to LayoutPacks.M3_EXPRESSIVE,
            "oledVoid" to LayoutPacks.LCARS,
        )

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in modes) {
                for (highContrast in listOf(false, true)) {
                    val tag = "${palette.key}×$modeName(hc=$highContrast)"
                    val expectedFloor = ColorContrast.textFloor(highContrast)
                    val scheme = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                    if (!highContrast) {
                        assertEquals(
                            "$tag default searchHighlightColors() must match highContrast=false",
                            scheme.searchHighlightColors(),
                            scheme.searchHighlightColors(highContrast = false),
                        )
                    }

                    val highlight = scheme.searchHighlightColors(highContrast = highContrast)
                    assertEquals("$tag activeBackground must be opaque", 1f, highlight.activeBackground.alpha, 0.001f)
                    assertEquals("$tag activeForeground must be opaque", 1f, highlight.activeForeground.alpha, 0.001f)
                    assertContrast(
                        "$tag searchHighlight active pair",
                        highlight.activeForeground,
                        highlight.activeBackground,
                        expectedFloor,
                    )

                    val chatSurfaces = listOf(
                        "surface" to scheme.surface,
                        "surfaceContainerLow" to scheme.surfaceContainerLow,
                        "surfaceContainer" to scheme.surfaceContainer,
                        "surfaceContainerHigh" to scheme.surfaceContainerHigh,
                    )
                    for ((surfaceName, bg) in chatSurfaces) {
                        val compositedInactiveBg = ColorContrast.compositeOver(highlight.inactiveBackground, bg)
                        if (highlight.inactiveForeground == Color.Unspecified) {
                            assertContrast(
                                "$tag onSurface on inactive highlight over $surfaceName",
                                scheme.onSurface,
                                compositedInactiveBg,
                                expectedFloor,
                            )
                            assertContrast(
                                "$tag onSurfaceVariant on inactive highlight over $surfaceName",
                                scheme.onSurfaceVariant,
                                compositedInactiveBg,
                                expectedFloor,
                            )
                        } else {
                            assertEquals(
                                "$tag fallback inactiveBackground must be opaque",
                                1f,
                                highlight.inactiveBackground.alpha,
                                0.001f,
                            )
                            assertContrast(
                                "$tag fallback inactiveForeground on inactiveBackground over $surfaceName",
                                highlight.inactiveForeground,
                                compositedInactiveBg,
                                expectedFloor,
                            )
                        }
                    }

                    // Also exercise the opaque fallback path explicitly.
                    val forcedFallback = scheme.searchHighlightColors(
                        targetInactiveAlpha = 0f,
                        highContrast = highContrast,
                    )
                    assertEquals("$tag forced fallback must be opaque", 1f, forcedFallback.inactiveBackground.alpha, 0.001f)
                    assertContrast(
                        "$tag forced fallback inactive pair",
                        forcedFallback.inactiveForeground,
                        forcedFallback.inactiveBackground,
                        expectedFloor,
                    )
                }
            }
        }
    }

    @Test
    fun monoFontFamilyAndLayoutPackTileTypographyMatchEachCanonicalPack() {
        val palette = Palettes.byKey("ink")
        val jetBrainsMonoKeys = setOf("terminal", "cyberpunk", "winamp")

        assertEquals(PackFontRegistry.SHARE_TECH_MONO, LayoutPacks.PIP_BOY.monoFontFamily)
        assertEquals(PackFontRegistry.JETBRAINS_MONO, LayoutPacks.TERMINAL.monoFontFamily)
        assertEquals(PackFontRegistry.JETBRAINS_MONO, LayoutPacks.CYBERPUNK.monoFontFamily)
        assertEquals(PackFontRegistry.JETBRAINS_MONO, LayoutPacks.WINAMP.monoFontFamily)

        val activeTypography = LayoutPacks.typographyFor(LayoutPacks.POLISHED, largeTypeEnabled = false)
        for (pack in LayoutPacks.ALL) {
            val expectedMono = when (pack.key) {
                "pipboy" -> PackFontRegistry.SHARE_TECH_MONO
                in jetBrainsMonoKeys -> PackFontRegistry.JETBRAINS_MONO
                else -> PackFontRegistry.MONOSPACE
            }
            assertEquals("${pack.key} monoFontFamily", expectedMono, pack.monoFontFamily)
            val resolved = LookResolver.resolve(
                pack,
                buildLinkpointColorScheme(palette, pack),
                buildLinkpointExtraColors(palette, pack),
            )
            assertEquals("${pack.key} ResolvedLook.monoFontFamily", expectedMono, resolved.monoFontFamily)

            val tile = resolveLayoutPackTileTypography(
                pack = pack,
                baseTitleStyle = activeTypography.labelLarge,
                baseSubtitleStyle = activeTypography.labelSmall,
            )
            assertEquals(SettingsThemeStyle.formatTitle(pack.name, pack, preserveProperNoun = true), tile.formattedTitle)
            assertEquals(pack.displayFontFamily, tile.titleStyle.fontFamily)
            assertEquals(pack.headerLetterSpacing.sp, tile.titleStyle.letterSpacing)
            assertEquals(pack.bodyFontFamily, tile.subtitleStyle.fontFamily)
        }

        // Spot-check flagship packs against an active Polished layout (uppercaseHeaders = false)
        val lcarsTile = resolveLayoutPackTileTypography(
            pack = LayoutPacks.LCARS,
            baseTitleStyle = activeTypography.labelLarge,
            baseSubtitleStyle = activeTypography.labelSmall,
        )
        assertEquals("LCARS", lcarsTile.formattedTitle)
        assertEquals(PackFontRegistry.ANTONIO, lcarsTile.titleStyle.fontFamily)
        assertEquals(PackFontRegistry.NUNITO_SANS, lcarsTile.subtitleStyle.fontFamily)

        val pressTile = resolveLayoutPackTileTypography(
            pack = LayoutPacks.PRESS,
            baseTitleStyle = activeTypography.labelLarge,
            baseSubtitleStyle = activeTypography.labelSmall,
        )
        assertEquals("Press", pressTile.formattedTitle)
        assertEquals(PackFontRegistry.JOST, pressTile.titleStyle.fontFamily)
        assertEquals(PackFontRegistry.SOURCE_SERIF_4, pressTile.subtitleStyle.fontFamily)

        val pipBoyTile = resolveLayoutPackTileTypography(
            pack = LayoutPacks.PIP_BOY,
            baseTitleStyle = activeTypography.labelLarge,
            baseSubtitleStyle = activeTypography.labelSmall,
        )
        assertEquals("PIP-BOY", pipBoyTile.formattedTitle)
        assertEquals(PackFontRegistry.SHARE_TECH_MONO, pipBoyTile.titleStyle.fontFamily)
        assertEquals(PackFontRegistry.SHARE_TECH_MONO, pipBoyTile.subtitleStyle.fontFamily)
    }

    @Test
    fun pipBoyLayoutResolvesFlatZeroShadowAcrossChromeDropdownsAndSnackbars() {
        assertEquals(ShadowPolicy.ELEVATED, CanonicalLayoutPacks.PIP_BOY.shadowPolicy)
        assertEquals(ShadowPolicy.ELEVATED, LayoutPacks.PIP_BOY.shadowPolicy)

        val palette = Palettes.byKey("pipboy_green")
        val scheme = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY)
        val look = LookResolver.resolve(LayoutPacks.PIP_BOY, scheme, extra)

        assertTrue("PIP_BOY must resolve elevatedChrome = true under schema v7 ShadowPolicy.ELEVATED", look.elevatedChrome)
        assertEquals("PIP_BOY CRT inline cards must remain flat (cardElevation = 0.dp)", 0.dp, look.cardElevation)

        val chromeElevation = chromeElevationFor(
            shadowPolicy = LayoutPacks.PIP_BOY.shadowPolicy,
            elevatedShadow = 8.dp,
            bevelShadow = 2.dp,
        )
        assertEquals(6.dp, chromeElevation.tonal)
        assertEquals(8.dp, chromeElevation.shadow)

        val dropdownStyle = resolveThemedDropdownContainerStyle(look)
        assertEquals(look.overlayShadowElevation, dropdownStyle.shadowElevation)

        val snackbarStyle = resolveLinkpointSnackbarStyle(look, scheme)
        assertEquals(6.dp, snackbarStyle.elevation)
    }

    @Test
    fun allFivePipBoyPalettesMeetRawOutlineVariantContrastAndKeepGreenErrorVivid() {
        val pipBoyPaletteKeys = listOf(
            "pipboy_green",
            "pipboy_amber",
            "pipboy_blue",
            "pipboy_white",
            "pipboy_manual",
        )
        for (key in pipBoyPaletteKeys) {
            val palette = Palettes.byKey(key)
            assertEquals("Expected exact Pip-Boy palette '$key'", key, palette.key)
            assertContrast(
                "$key raw outlineVariant/surface",
                Color(palette.c.getValue("outv")),
                Color(palette.c.getValue("surf")),
                ColorContrast.WCAG_AA_CHROME,
            )
        }

        val pipBoyGreen = Palettes.byKey("pipboy_green")
        val scheme = buildLinkpointColorScheme(pipBoyGreen, LayoutPacks.PIP_BOY)
        assertNotEquals(
            "pipboy_green error must not wash out to pastel #FFCAC3",
            Color(0xFFFFCAC3),
            scheme.error,
        )
        assertContrast("pipboy_green error vs surface", scheme.error, scheme.surface, ColorContrast.WCAG_AA_TEXT)
        assertContrast(
            "pipboy_green error vs surfaceBright",
            scheme.error,
            scheme.surfaceBright,
            ColorContrast.WCAG_AA_TEXT,
        )
    }

    @Test
    fun featuredCombosIncludeAllFivePipBoyPalettes() {
        val expectedPipBoyPalettes = setOf(
            "pipboy_green",
            "pipboy_amber",
            "pipboy_blue",
            "pipboy_white",
            "pipboy_manual",
        )
        val featuredPipBoyPalettes = LayoutPacks.FEATURED_COMBOS
            .filter { it.layoutKey == LayoutPacks.PIP_BOY.key }
            .map { it.paletteKey }
            .toSet()
        assertEquals(expectedPipBoyPalettes, featuredPipBoyPalettes)
    }

    @Test
    fun pipBoyTokensResolveFlatCrtChromeRawBorderContrastAndAllFiveFeaturedCombos() {
        assertEquals(ShadowPolicy.ELEVATED, CanonicalLayoutPacks.PIP_BOY.shadowPolicy)
        assertEquals(ShadowPolicy.ELEVATED, LayoutPacks.PIP_BOY.shadowPolicy)

        val pipBoyPaletteKeys = listOf(
            "pipboy_green",
            "pipboy_amber",
            "pipboy_blue",
            "pipboy_white",
            "pipboy_manual",
        )
        for (key in pipBoyPaletteKeys) {
            val palette = Palettes.byKey(key)
            assertEquals("Expected canonical Pip-Boy palette for $key", key, palette.key)

            // Raw token-level outlineVariant/surface contrast must reach >= 3.0:1 before runtime clamping
            val rawOutv = Color(palette.c.getValue("outv"))
            val rawSurf = Color(palette.c.getValue("surf"))
            assertContrast("$key raw outv vs raw surf", rawOutv, rawSurf, ColorContrast.WCAG_AA_CHROME)

            // PIP_BOY keeps flat inline CRT cards (0.dp) while following schema v7 ShadowPolicy.ELEVATED for overlays
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY)
            val look = LookResolver.resolve(LayoutPacks.PIP_BOY, scheme, extra)
            assertTrue("$key × pipboy elevatedChrome must be true", look.elevatedChrome)
            assertEquals("$key × pipboy cardElevation must be 0.dp", 0.dp, look.cardElevation)

            val chromeElevation = chromeElevationFor(
                shadowPolicy = look.shadowPolicy,
                elevatedShadow = 8.dp,
                bevelShadow = 2.dp,
            )
            assertEquals("$key × pipboy tonal elevation must be 6.dp", 6.dp, chromeElevation.tonal)
            assertEquals("$key × pipboy shadow elevation must be 8.dp", 8.dp, chromeElevation.shadow)

            val dropdownStyle = resolveThemedDropdownContainerStyle(look)
            assertEquals("$key × pipboy dropdown shadowElevation must match overlayShadowElevation", look.overlayShadowElevation, dropdownStyle.shadowElevation)

            val snackbarStyle = resolveLinkpointSnackbarStyle(look, scheme)
            assertEquals("$key × pipboy snackbar elevation must be 6.dp under ShadowPolicy.ELEVATED", 6.dp, snackbarStyle.elevation)

            val floaterExpanded = look.resolveFloaterChrome(isActive = true, isShaded = false)
            val floaterShaded = look.resolveFloaterChrome(isActive = true, isShaded = true)
            assertEquals("$key × pipboy floater must use TERMINAL_BAR headerStyle", DesktopHeaderStyle.TERMINAL_BAR, floaterExpanded.headerStyle)
            assertTrue("$key × pipboy floater must use monospace title", floaterExpanded.useMonospaceTitle)
            assertEquals("$key × pipboy expanded floater shape must be RoundedCornerShape(2.dp)", RoundedCornerShape(2.dp), floaterExpanded.shape)
            assertEquals(
                "$key × pipboy expanded floater titleBarFocusShape must match 2dp rounded top corners",
                RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp, bottomEnd = 0.dp, bottomStart = 0.dp),
                floaterExpanded.titleBarFocusShape,
            )
            assertEquals("$key × pipboy shaded floater headerStyle must be TERMINAL_BAR", DesktopHeaderStyle.TERMINAL_BAR, floaterShaded.headerStyle)
            assertTrue("$key × pipboy shaded floater must use monospace title", floaterShaded.useMonospaceTitle)
            assertEquals("$key × pipboy shaded floater shape must be RoundedCornerShape(2.dp)", RoundedCornerShape(2.dp), floaterShaded.shape)
            assertEquals("$key × pipboy shaded floater titleBarFocusShape must match shape", RoundedCornerShape(2.dp), floaterShaded.titleBarFocusShape)
            assertEquals("$key × pipboy floater shadow must match canonical PIP_BOY shadow", LayoutPacks.PIP_BOY.desktopAdaptation.windowChrome.shadow, floaterExpanded.shadow)
            assertTrue("$key × pipboy floater elevation must be > 0.dp under ShadowPolicy.ELEVATED", floaterExpanded.elevation > 0.dp)
        }

        // pipboy_green error token must stay legible without washing out to #FFCAC3
        val greenScheme = buildLinkpointColorScheme(Palettes.byKey("pipboy_green"), LayoutPacks.PIP_BOY)
        assertNotEquals(Color(0xFFFFCAC3), greenScheme.error)
        assertTrue(
            "pipboy_green error should preserve red saturation rather than washing out to pale pink",
            ColorContrast.toHsl(greenScheme.error).l < 0.85,
        )

        // All 5 Pip-Boy palettes must be exposed as one-tap featured combos paired with PIP_BOY.key
        val pipBoyFeaturedPalettes = LayoutPacks.FEATURED_COMBOS
            .filter { it.layoutKey == LayoutPacks.PIP_BOY.key }
            .map { it.paletteKey }
            .toSet()
        assertEquals(pipBoyPaletteKeys.toSet(), pipBoyFeaturedPalettes)
    }

    @Test
    fun pressEditorialMastheadUsesSerifNegativeTrackingAnd15xBodyLeading() {
        val press = LayoutPacks.PRESS
        val defaultTypo = LayoutPacks.typographyFor(press, largeTypeEnabled = false)
        val largeTypo = LayoutPacks.typographyFor(press, largeTypeEnabled = true)

        // Display and UI control tokens remain Jost sans-serif per canonical layout spec.
        assertEquals(PackFontRegistry.JOST, defaultTypo.displayLarge.fontFamily)
        assertEquals(PackFontRegistry.JOST, defaultTypo.headlineMedium.fontFamily)
        assertEquals(PackFontRegistry.JOST, defaultTypo.labelLarge.fontFamily)

        // Default Press body styles use Source Serif 4 with 1.5x line height.
        assertEquals(PackFontRegistry.SOURCE_SERIF_4, defaultTypo.bodyLarge.fontFamily)
        assertEquals(16.sp, defaultTypo.bodyLarge.fontSize)
        assertEquals(24.sp, defaultTypo.bodyLarge.lineHeight)
        assertEquals(14.sp, defaultTypo.bodyMedium.fontSize)
        assertEquals(21.sp, defaultTypo.bodyMedium.lineHeight)
        assertEquals(12.sp, defaultTypo.bodySmall.fontSize)
        assertEquals(18.sp, defaultTypo.bodySmall.lineHeight)

        // Shared editorial masthead title & subtitle resolvers apply Source Serif 4, SemiBold,
        // negative tracking (-0.25.sp), 28sp/32sp title scale with 1.12x line height, and
        // 12sp/15sp neutral-tracked (0.sp) subtitles with >= 1.5x leading.
        val expectedScales = listOf(
            Triple(defaultTypo, 28.sp, 12.sp),
            Triple(largeTypo, 32.sp, 15.sp),
        )
        for ((typo, expectedTitleSize, expectedSubtitleSize) in expectedScales) {
            val masthead = LayoutPacks.editorialMastheadTitleStyle(press, typo)
            assertEquals(PackFontRegistry.SOURCE_SERIF_4, masthead.fontFamily)
            assertEquals(FontWeight.SemiBold, masthead.fontWeight)
            assertEquals((-0.25f).sp, masthead.letterSpacing)
            assertTrue("Editorial masthead tracking must be negative", masthead.letterSpacing.value < 0f)
            assertEquals(expectedTitleSize, masthead.fontSize)
            assertEquals(
                expectedTitleSize.value * 1.12f,
                masthead.lineHeight.value,
                0.01f,
            )

            val subtitle = LayoutPacks.editorialMastheadSubtitleStyle(press, typo)
            assertEquals(PackFontRegistry.SOURCE_SERIF_4, subtitle.fontFamily)
            assertEquals(expectedSubtitleSize, subtitle.fontSize)
            assertEquals(0.sp, subtitle.letterSpacing)
            assertTrue(
                "Editorial subtitle lineHeight must be >= 1.5x fontSize",
                subtitle.lineHeight.value / subtitle.fontSize.value >= 1.5f,
            )
        }

        // Large-type Press scales masthead above default, preserves body hierarchy, and keeps >= 1.5x serif leading.
        val defaultMasthead = LayoutPacks.editorialMastheadTitleStyle(press, defaultTypo)
        val largeMasthead = LayoutPacks.editorialMastheadTitleStyle(press, largeTypo)
        assertEquals(28.sp, defaultMasthead.fontSize)
        assertEquals(32.sp, largeMasthead.fontSize)
        assertTrue(
            "Large-type Press masthead must exceed default masthead",
            largeMasthead.fontSize.value > defaultMasthead.fontSize.value,
        )
        assertEquals(20.sp, largeTypo.bodyLarge.fontSize)
        assertEquals(32.sp, largeTypo.bodyLarge.lineHeight)
        assertEquals(18.sp, largeTypo.bodyMedium.fontSize)
        assertEquals(29.sp, largeTypo.bodyMedium.lineHeight)
        assertEquals(16.sp, largeTypo.bodySmall.fontSize)
        assertEquals(26.sp, largeTypo.bodySmall.lineHeight)
        assertTrue(
            "Large-type Press bodyLarge must exceed bodyMedium",
            largeTypo.bodyLarge.fontSize.value > largeTypo.bodyMedium.fontSize.value,
        )
        assertTrue(
            "Large-type Press bodyMedium must exceed bodySmall",
            largeTypo.bodyMedium.fontSize.value > largeTypo.bodySmall.fontSize.value,
        )
        assertEquals(15.sp, largeTypo.labelMedium.fontSize)
        assertEquals(24.sp, largeTypo.labelMedium.lineHeight)
        assertTrue(
            "Large-type Press labelMedium lineHeight must be >= 1.5x fontSize",
            largeTypo.labelMedium.lineHeight.value / largeTypo.labelMedium.fontSize.value >= 1.5f,
        )
    }

    @Test
    fun terminalEnforcesMinMetadataDpFloorWhilePreservingOtherPacksAndLargeType() {
        val baseline = Typography()
        val terminalDefault = LayoutPacks.typographyFor(LayoutPacks.TERMINAL, largeTypeEnabled = false)
        val terminalStyles = listOf(
            "displayLarge" to terminalDefault.displayLarge,
            "displayMedium" to terminalDefault.displayMedium,
            "displaySmall" to terminalDefault.displaySmall,
            "headlineLarge" to terminalDefault.headlineLarge,
            "headlineMedium" to terminalDefault.headlineMedium,
            "headlineSmall" to terminalDefault.headlineSmall,
            "titleLarge" to terminalDefault.titleLarge,
            "titleMedium" to terminalDefault.titleMedium,
            "titleSmall" to terminalDefault.titleSmall,
            "bodyLarge" to terminalDefault.bodyLarge,
            "bodyMedium" to terminalDefault.bodyMedium,
            "bodySmall" to terminalDefault.bodySmall,
            "labelLarge" to terminalDefault.labelLarge,
            "labelMedium" to terminalDefault.labelMedium,
            "labelSmall" to terminalDefault.labelSmall,
        )

        for ((name, style) in terminalStyles) {
            assertTrue(
                "Terminal $name fontSize must be >= 12.sp, was ${style.fontSize}",
                style.fontSize.value >= 12f,
            )
        }
        assertEquals(12.sp, terminalDefault.labelSmall.fontSize)
        val expectedRatio = 14f / baseline.labelSmall.fontSize.value
        val actualRatio = terminalDefault.labelSmall.lineHeight.value / terminalDefault.labelSmall.fontSize.value
        assertEquals(expectedRatio, actualRatio, 0.0001f)
        assertTrue(
            "Clamped labelSmall lineHeight must scale proportionally above Terminal's tight 14.sp pre-clamp lineHeight",
            terminalDefault.labelSmall.lineHeight.value > 14f,
        )
        // Styles already >= 12.sp keep their exact font sizes and Terminal's tight line heights.
        assertEquals(baseline.labelMedium.fontSize, terminalDefault.labelMedium.fontSize)
        assertEquals(15.sp, terminalDefault.labelMedium.lineHeight)
        assertEquals(baseline.bodySmall.fontSize, terminalDefault.bodySmall.fontSize)
        assertEquals(15.sp, terminalDefault.bodySmall.lineHeight)

        // Large Type on Terminal keeps its 14.sp floor and 22.sp lineHeight without lowering or altering styles.
        val terminalLarge = LayoutPacks.typographyFor(LayoutPacks.TERMINAL, largeTypeEnabled = true)
        assertEquals(14.sp, terminalLarge.labelSmall.fontSize)
        assertEquals(22.sp, terminalLarge.labelSmall.lineHeight)
        assertEquals(15.sp, terminalLarge.labelMedium.fontSize)
        assertEquals(22.sp, terminalLarge.labelMedium.lineHeight)

        // All 20 packs with minMetadataDp = 0 keep exact Material 3 defaults (11.sp / 16.sp labelSmall),
        // while Press editorial keeps its 1.5x (18.sp) bodySmall leading.
        val zeroFloorPacks = LayoutPacks.ALL.filter { LpLayoutModel.geometryFor(it.key).minMetadataDp == 0 }
        assertEquals(20, zeroFloorPacks.size)
        for (pack in zeroFloorPacks) {
            val typo = LayoutPacks.typographyFor(pack, largeTypeEnabled = false)
            assertEquals("${pack.key} labelSmall fontSize", baseline.labelSmall.fontSize, typo.labelSmall.fontSize)
            assertEquals("${pack.key} labelSmall lineHeight", baseline.labelSmall.lineHeight, typo.labelSmall.lineHeight)
            assertEquals("${pack.key} bodySmall fontSize", baseline.bodySmall.fontSize, typo.bodySmall.fontSize)
            val expectedBodySmallLineHeight = if (pack.navChrome == NavChrome.BOTTOM_EDITORIAL) {
                18.sp
            } else {
                baseline.bodySmall.lineHeight
            }
            assertEquals("${pack.key} bodySmall lineHeight", expectedBodySmallLineHeight, typo.bodySmall.lineHeight)
        }
    }

    @Test
    fun clampMetadataHelpersRespectFloorAndProportionalLineHeight() {
        assertEquals(11.sp, clampMetadataFontSize(11.sp, 0))
        assertEquals(12.sp, clampMetadataFontSize(11.sp, 12))
        assertEquals(12.sp, clampMetadataFontSize(12.sp, 12))
        assertEquals(13.sp, clampMetadataFontSize(13.sp, 12))
        assertEquals(TextUnit.Unspecified, clampMetadataFontSize(TextUnit.Unspecified, 12))

        assertEquals(15.sp, clampMetadataLineHeight(11.sp, 15.sp, 0))
        assertEquals(18.sp, clampMetadataLineHeight(13.sp, 18.sp, 12))
        assertEquals(TextUnit.Unspecified, clampMetadataLineHeight(11.sp, TextUnit.Unspecified, 12))
        val scaledLineHeight = clampMetadataLineHeight(11.sp, 15.sp, 12)
        assertEquals(15f * (12f / 11f), scaledLineHeight.value, 0.0001f)
    }

    @Test
    fun artDecoWarmSurfaceRampAndWcagAaContrastGuardrail() {
        val deco = Palettes.byKey("deco")
        assertEquals("deco", deco.key)
        assertEquals(0xFF0D0A06L, deco.c.getValue("bg"))
        assertEquals(0xFF1A140CL, deco.c.getValue("surf"))
        assertEquals(0xFF2B2114L, deco.c.getValue("surf2"))
        assertEquals(0xFFD4AF37L, deco.effects?.metallic?.gradient?.base)

        val surfaceRamp = listOf(
            "surfaceDim" to deco.surfaceDim,
            "surfaceContainerLowest" to deco.surfaceContainerLowest,
            "surfaceContainerLow" to deco.surfaceContainerLow,
            "surfaceContainer" to deco.surfaceContainer,
            "surfaceContainerHigh" to deco.surfaceContainerHigh,
            "surfaceContainerHighest" to deco.surfaceContainerHighest,
            "surfaceBright" to deco.surfaceBright,
        )

        var previousLum = -1.0
        for ((tokenName, argb) in surfaceRamp) {
            assertNotNull("Art Deco $tokenName must be defined", argb)
            val color = Color(argb!!)
            assertTrue(
                "Art Deco $tokenName (0x${argb.toString(16).uppercase()}) must be warm (R > G > B)",
                color.red > color.green && color.green > color.blue,
            )
            val lum = ColorContrast.relativeLuminance(color)
            assertTrue(
                "Art Deco $tokenName luminance ($lum) must strictly exceed previous stop ($previousLum)",
                lum > previousLum,
            )
            previousLum = lum
        }

        val scheme = buildLinkpointColorScheme(deco, LayoutPacks.DEFAULT)
        val resolvedSurfaces = listOf(
            "surfaceDim" to scheme.surfaceDim,
            "surfaceContainerLowest" to scheme.surfaceContainerLowest,
            "surfaceContainerLow" to scheme.surfaceContainerLow,
            "surfaceContainer" to scheme.surfaceContainer,
            "surfaceContainerHigh" to scheme.surfaceContainerHigh,
            "surfaceContainerHighest" to scheme.surfaceContainerHighest,
            "surfaceBright" to scheme.surfaceBright,
        )
        for ((tokenName, color) in resolvedSurfaces) {
            assertTrue(
                "Resolved Art Deco ColorScheme.$tokenName must preserve warm hue (R > G > B)",
                color.red > color.green && color.green > color.blue,
            )
        }

        val keyForegroundSurfacePairs = listOf(
            "ink" to "bg",
            "ink" to "surf",
            "ink" to "surf2",
            "ink2" to "bg",
            "ink2" to "surf",
            "ink2" to "surf2",
            "muted" to "bg",
            "muted" to "surf",
            "muted" to "surf2",
            "pri" to "bg",
            "pri" to "surf",
            "pri" to "surf2",
            "onpri" to "pri",
            "onpriC" to "priC",
            "onsec" to "sec",
            "onok" to "ok",
            "onerr" to "err",
            "onwarn" to "warn",
            "ok" to "surf",
            "err" to "surf",
            "warn" to "surf",
            "info" to "surf",
        )
        for ((fgKey, bgKey) in keyForegroundSurfacePairs) {
            assertContrast(
                "Art Deco $fgKey on $bgKey",
                Color(deco.c.getValue(fgKey)),
                Color(deco.c.getValue(bgKey)),
                ColorContrast.WCAG_AA_TEXT,
            )
        }

        val muted = Color(deco.c.getValue("muted"))
        for ((tokenName, argb) in surfaceRamp) {
            assertContrast(
                "Art Deco muted on $tokenName",
                muted,
                Color(argb!!),
                ColorContrast.WCAG_AA_TEXT,
            )
        }
    }

    @Test
    fun allLayoutsAndPalettesExposeCompleteDesktopAdaptationTokensAndOverrides() {
        val def = CanonicalLayoutPacks.DEFAULT_DESKTOP_ADAPTATION
        assertEquals(26.dp, def.windowChrome.titleBarHeight)
        assertEquals(DesktopHeaderStyle.STANDARD, def.windowChrome.headerStyle)
        assertEquals(DesktopCornerStyle.ROUNDED, def.windowChrome.cornerStyle)
        assertEquals(10.dp, def.windowChrome.panelRadius)
        assertEquals(8.dp, def.windowChrome.controlRadius)
        assertEquals(1.dp, def.windowChrome.borderWidth)
        assertTrue(def.windowChrome.shadow.enabled)
        assertEquals(28.dp, def.menuBar.height)
        assertEquals(11.sp, def.menuBar.fontSize)
        assertEquals(0.06f, def.menuBar.letterSpacingEm, 0.0001f)
        assertEquals(DesktopTextTransform.UPPERCASE, def.menuBar.textTransform)
        assertEquals(10.dp, def.menuBar.dropdownRadius)
        assertTrue(def.menuBar.dropdownShadow.enabled)
        assertEquals(40.dp, def.taskbar.height)
        assertEquals(8.dp, def.taskbar.buttonRadius)
        assertEquals(DesktopDockAlignment.LEFT, def.taskbar.dockAlignment)
        assertEquals(8.dp, def.taskbar.quickChatBorderRadius)
        assertEquals(10.dp, def.cameraHud.panelRadius)
        assertEquals(8.dp, def.cameraHud.buttonRadius)
        assertTrue(def.cameraHud.shadow.enabled)
        assertEquals(30.dp, def.sweep.elbowWidth)
        assertEquals(10.dp, def.sweep.titleCapRadius)
        assertEquals(DesktopAccentBand.PRIMARY, def.sweep.accentBand)
        assertFalse(def.sweep.showElbowBar)

        for (pack in LayoutPacks.ALL) {
            when (pack.key) {
                LayoutPacks.STARGATE.key -> {
                    assertEquals(
                        "STARGATE layout must set windowChrome.cornerStyle to SHARP",
                        DesktopCornerStyle.SHARP,
                        pack.desktopAdaptation.windowChrome.cornerStyle,
                    )
                    assertEquals(
                        "STARGATE layout must set windowChrome.headerStyle to STARGATE_TACTICAL",
                        DesktopHeaderStyle.STARGATE_TACTICAL,
                        pack.desktopAdaptation.windowChrome.headerStyle,
                    )
                    assertEquals(26.dp, pack.desktopAdaptation.windowChrome.titleBarHeight)
                    assertEquals(6.dp, pack.desktopAdaptation.windowChrome.panelRadius)
                    assertEquals(4.dp, pack.desktopAdaptation.windowChrome.controlRadius)
                    assertEquals(6.dp, pack.desktopAdaptation.menuBar.dropdownRadius)
                    assertEquals(4.dp, pack.desktopAdaptation.taskbar.buttonRadius)
                    assertEquals(4.dp, pack.desktopAdaptation.taskbar.quickChatBorderRadius)
                    assertEquals(6.dp, pack.desktopAdaptation.cameraHud.panelRadius)
                    assertEquals(4.dp, pack.desktopAdaptation.cameraHud.buttonRadius)
                    assertEquals(4.dp, pack.desktopAdaptation.sweep.titleCapRadius)
                    assertFalse(pack.desktopAdaptation.sweep.showElbowBar)
                }

                LayoutPacks.LCARS.key -> {
                    assertEquals(
                        "LCARS layout must set windowChrome.headerStyle to LCARS_ELBOW",
                        DesktopHeaderStyle.LCARS_ELBOW,
                        pack.desktopAdaptation.windowChrome.headerStyle,
                    )
                    assertEquals(28.dp, pack.desktopAdaptation.windowChrome.titleBarHeight)
                    assertEquals(DesktopCornerStyle.PILL, pack.desktopAdaptation.windowChrome.cornerStyle)
                    assertEquals(22.dp, pack.desktopAdaptation.windowChrome.panelRadius)
                    assertEquals(999.dp, pack.desktopAdaptation.windowChrome.controlRadius)
                }

                LayoutPacks.METRO.key -> {
                    val expectedMetro = requireNotNull(Palettes.byKey("metro").desktopAdaptation)
                    assertEquals(
                        "METRO layout must match canonical Metro desktopAdaptation with 0dp borderWidth",
                        expectedMetro.copy(
                            windowChrome = expectedMetro.windowChrome.copy(borderWidth = 0.dp),
                        ),
                        pack.desktopAdaptation,
                    )
                    assertEquals(
                        "METRO layout must set windowChrome.headerStyle to FLAT",
                        DesktopHeaderStyle.FLAT,
                        pack.desktopAdaptation.windowChrome.headerStyle,
                    )
                    assertEquals(26.dp, pack.desktopAdaptation.windowChrome.titleBarHeight)
                    assertEquals(DesktopCornerStyle.SHARP, pack.desktopAdaptation.windowChrome.cornerStyle)
                    assertEquals(0.dp, pack.desktopAdaptation.windowChrome.panelRadius)
                    assertEquals(0.dp, pack.desktopAdaptation.windowChrome.controlRadius)
                    assertEquals(0.dp, pack.desktopAdaptation.windowChrome.borderWidth)
                    assertFalse("METRO windowChrome shadow must be disabled", pack.desktopAdaptation.windowChrome.shadow.enabled)
                    assertEquals(DesktopTextTransform.LOWERCASE, pack.desktopAdaptation.menuBar.textTransform)
                    assertEquals(0.02f, pack.desktopAdaptation.menuBar.letterSpacingEm, 0.0001f)
                    assertEquals(0.dp, pack.desktopAdaptation.menuBar.dropdownRadius)
                    assertFalse("METRO menuBar dropdownShadow must be disabled", pack.desktopAdaptation.menuBar.dropdownShadow.enabled)
                    assertEquals(0.dp, pack.desktopAdaptation.taskbar.buttonRadius)
                    assertEquals(0.dp, pack.desktopAdaptation.taskbar.quickChatBorderRadius)
                    assertEquals(0.dp, pack.desktopAdaptation.cameraHud.panelRadius)
                    assertEquals(0.dp, pack.desktopAdaptation.cameraHud.buttonRadius)
                    assertFalse("METRO cameraHud shadow must be disabled", pack.desktopAdaptation.cameraHud.shadow.enabled)
                    assertFalse("METRO sweep must disable elbow bar", pack.desktopAdaptation.sweep.showElbowBar)
                }

                LayoutPacks.FRUTIGER_AERO.key -> {
                    assertEquals(
                        "FRUTIGER_AERO layout must set windowChrome.headerStyle to GLASS",
                        DesktopHeaderStyle.GLASS,
                        pack.desktopAdaptation.windowChrome.headerStyle,
                    )
                    assertEquals(26.dp, pack.desktopAdaptation.windowChrome.titleBarHeight)
                    assertEquals(DesktopCornerStyle.ROUNDED, pack.desktopAdaptation.windowChrome.cornerStyle)
                    assertEquals(16.dp, pack.desktopAdaptation.windowChrome.panelRadius)
                    assertEquals(12.dp, pack.desktopAdaptation.windowChrome.controlRadius)
                    assertEquals(12.dp, pack.desktopAdaptation.taskbar.buttonRadius)
                    assertEquals(12.dp, pack.desktopAdaptation.taskbar.quickChatBorderRadius)
                    assertEquals(16.dp, pack.desktopAdaptation.cameraHud.panelRadius)
                    assertEquals(10.dp, pack.desktopAdaptation.cameraHud.buttonRadius)
                    assertEquals(Color(0x38000000), pack.desktopAdaptation.windowChrome.shadow.color)
                    assertEquals(Color(0x40000000), pack.desktopAdaptation.menuBar.dropdownShadow.color)
                    assertEquals(Color(0x33000000), pack.desktopAdaptation.cameraHud.shadow.color)
                    for (shadow in listOf(
                        pack.desktopAdaptation.windowChrome.shadow,
                        pack.desktopAdaptation.menuBar.dropdownShadow,
                        pack.desktopAdaptation.cameraHud.shadow,
                    )) {
                        assertEquals("FRUTIGER_AERO desktop shadow red channel must be neutral black", 0f, shadow.color.red, 0f)
                        assertEquals("FRUTIGER_AERO desktop shadow green channel must be neutral black", 0f, shadow.color.green, 0f)
                        assertEquals("FRUTIGER_AERO desktop shadow blue channel must be neutral black", 0f, shadow.color.blue, 0f)
                    }
                    assertFalse("FRUTIGER_AERO layout must disable LCARS sweep elbow bar", pack.desktopAdaptation.sweep.showElbowBar)

                    val aeroAuroraDa = requireNotNull(Palettes.byKey("aero_aurora").desktopAdaptation)
                    assertEquals(DesktopHeaderStyle.GLASS, aeroAuroraDa.windowChrome.headerStyle)
                    assertEquals(26.dp, aeroAuroraDa.windowChrome.titleBarHeight)
                    assertEquals(16.dp, aeroAuroraDa.windowChrome.panelRadius)
                    assertEquals(12.dp, aeroAuroraDa.windowChrome.controlRadius)
                    assertEquals(DesktopTextTransform.NONE, aeroAuroraDa.menuBar.textTransform)
                    assertEquals(12.dp, aeroAuroraDa.menuBar.dropdownRadius)
                    assertEquals(12.dp, aeroAuroraDa.taskbar.buttonRadius)
                    assertEquals(12.dp, aeroAuroraDa.taskbar.quickChatBorderRadius)
                    assertEquals(16.dp, aeroAuroraDa.cameraHud.panelRadius)
                    assertEquals(10.dp, aeroAuroraDa.cameraHud.buttonRadius)
                    for (shadow in listOf(
                        aeroAuroraDa.windowChrome.shadow,
                        aeroAuroraDa.menuBar.dropdownShadow,
                        aeroAuroraDa.cameraHud.shadow,
                    )) {
                        assertEquals("aero_aurora desktop shadow red channel must be neutral black", 0f, shadow.color.red, 0f)
                        assertEquals("aero_aurora desktop shadow green channel must be neutral black", 0f, shadow.color.green, 0f)
                        assertEquals("aero_aurora desktop shadow blue channel must be neutral black", 0f, shadow.color.blue, 0f)
                    }
                    assertNotNull("aero palette must retain desktopAdaptation", Palettes.byKey("aero").desktopAdaptation)
                }

                LayoutPacks.RULE_RAIL.key -> {
                    val expectedArtDeco = requireNotNull(Palettes.byKey("deco").desktopAdaptation)
                    assertEquals(
                        "RULE_RAIL layout must match canonical Art Deco desktopAdaptation",
                        expectedArtDeco,
                        pack.desktopAdaptation,
                    )
                    assertEquals(
                        "RULE_RAIL layout must set windowChrome.headerStyle to GEOMETRIC_STEPPED",
                        DesktopHeaderStyle.GEOMETRIC_STEPPED,
                        pack.desktopAdaptation.windowChrome.headerStyle,
                    )
                    assertEquals(DesktopCornerStyle.SHARP, pack.desktopAdaptation.windowChrome.cornerStyle)
                    assertEquals(0.dp, pack.desktopAdaptation.windowChrome.panelRadius)
                    assertEquals(0.dp, pack.desktopAdaptation.windowChrome.controlRadius)
                    assertEquals(0.18f, pack.desktopAdaptation.menuBar.letterSpacingEm, 0.0001f)
                    assertEquals(0.dp, pack.desktopAdaptation.menuBar.dropdownRadius)
                    assertEquals(0.dp, pack.desktopAdaptation.taskbar.buttonRadius)
                    assertEquals(0.dp, pack.desktopAdaptation.taskbar.quickChatBorderRadius)
                    assertEquals(0.dp, pack.desktopAdaptation.cameraHud.panelRadius)
                    assertEquals(0.dp, pack.desktopAdaptation.cameraHud.buttonRadius)
                    assertFalse(pack.desktopAdaptation.sweep.showElbowBar)
                }

                LayoutPacks.SWISS.key -> {
                    val swissDa = pack.desktopAdaptation
                    assertEquals(
                        "SWISS layout must set windowChrome.headerStyle to RULE",
                        DesktopHeaderStyle.RULE,
                        swissDa.windowChrome.headerStyle,
                    )
                    assertEquals(26.dp, swissDa.windowChrome.titleBarHeight)
                    assertEquals(DesktopCornerStyle.SHARP, swissDa.windowChrome.cornerStyle)
                    assertEquals(0.dp, swissDa.windowChrome.panelRadius)
                    assertEquals(0.dp, swissDa.windowChrome.controlRadius)
                    assertEquals(1.dp, swissDa.windowChrome.borderWidth)
                    assertEquals(DesktopTextTransform.NONE, swissDa.menuBar.textTransform)
                    assertEquals(0.02f, swissDa.menuBar.letterSpacingEm, 0.0001f)
                    assertEquals(0.dp, swissDa.menuBar.dropdownRadius)
                    assertEquals(0.dp, swissDa.taskbar.buttonRadius)
                    assertEquals(0.dp, swissDa.taskbar.quickChatBorderRadius)
                    assertEquals(0.dp, swissDa.cameraHud.panelRadius)
                    assertEquals(0.dp, swissDa.cameraHud.buttonRadius)
                    assertEquals(0.dp, swissDa.sweep.titleCapRadius)
                    assertTrue("SWISS layout must enable windowChrome shadow (ShadowPolicy.ELEVATED)", swissDa.windowChrome.shadow.enabled)
                    assertTrue("SWISS layout must enable menuBar dropdownShadow (ShadowPolicy.ELEVATED)", swissDa.menuBar.dropdownShadow.enabled)
                    assertTrue("SWISS layout must enable cameraHud shadow (ShadowPolicy.ELEVATED)", swissDa.cameraHud.shadow.enabled)
                    assertFalse("SWISS layout must disable LCARS sweep elbow bar", swissDa.sweep.showElbowBar)
                }

                LayoutPacks.PRESS.key -> {
                    val pressDa = pack.desktopAdaptation
                    assertEquals(
                        "PRESS layout must set windowChrome.headerStyle to EDITORIAL",
                        DesktopHeaderStyle.EDITORIAL,
                        pressDa.windowChrome.headerStyle,
                    )
                    assertEquals(26.dp, pressDa.windowChrome.titleBarHeight)
                    assertEquals(DesktopCornerStyle.QUIET, pressDa.windowChrome.cornerStyle)
                    assertEquals(3.dp, pressDa.windowChrome.panelRadius)
                    assertEquals(2.dp, pressDa.windowChrome.controlRadius)
                    assertEquals(1.dp, pressDa.windowChrome.borderWidth)
                    assertEquals(DesktopTextTransform.NONE, pressDa.menuBar.textTransform)
                    assertEquals(0.08f, pressDa.menuBar.letterSpacingEm, 0.0001f)
                    assertEquals(3.dp, pressDa.menuBar.dropdownRadius)
                    assertEquals(2.dp, pressDa.taskbar.buttonRadius)
                    assertEquals(2.dp, pressDa.taskbar.quickChatBorderRadius)
                    assertEquals(3.dp, pressDa.cameraHud.panelRadius)
                    assertEquals(2.dp, pressDa.cameraHud.buttonRadius)
                    assertFalse("PRESS layout must disable LCARS sweep elbow bar", pressDa.sweep.showElbowBar)
                }

                LayoutPacks.LIQUID_GLASS.key -> {
                    val lgDa = pack.desktopAdaptation
                    assertEquals(
                        "LIQUID_GLASS layout must set windowChrome.headerStyle to GLASS",
                        DesktopHeaderStyle.GLASS,
                        lgDa.windowChrome.headerStyle,
                    )
                    assertEquals(26.dp, lgDa.windowChrome.titleBarHeight)
                    assertEquals(DesktopCornerStyle.ROUNDED, lgDa.windowChrome.cornerStyle)
                    assertEquals(18.dp, lgDa.windowChrome.panelRadius)
                    assertEquals(14.dp, lgDa.windowChrome.controlRadius)
                    assertEquals(28.dp, lgDa.menuBar.height)
                    assertEquals(14.dp, lgDa.taskbar.buttonRadius)
                    assertEquals(14.dp, lgDa.taskbar.quickChatBorderRadius)
                    assertEquals(18.dp, lgDa.cameraHud.panelRadius)
                    assertEquals(14.dp, lgDa.cameraHud.buttonRadius)
                    assertFalse("LIQUID_GLASS layout must disable LCARS sweep elbow bar", lgDa.sweep.showElbowBar)
                }

                LayoutPacks.M3_EXPRESSIVE.key -> {
                    val m3Da = pack.desktopAdaptation
                    assertEquals(DesktopHeaderStyle.STANDARD, m3Da.windowChrome.headerStyle)
                    assertEquals(DesktopCornerStyle.ROUNDED, m3Da.windowChrome.cornerStyle)
                    assertEquals(24.dp, m3Da.windowChrome.panelRadius)
                    assertEquals(12.dp, m3Da.windowChrome.controlRadius)
                    assertEquals(0.dp, m3Da.windowChrome.borderWidth)
                    assertEquals(DesktopTextTransform.NONE, m3Da.menuBar.textTransform)
                    assertEquals(0.0f, m3Da.menuBar.letterSpacingEm, 0.0001f)
                    assertEquals(16.dp, m3Da.menuBar.dropdownRadius)
                    assertEquals(16.dp, m3Da.taskbar.buttonRadius)
                    assertEquals(16.dp, m3Da.taskbar.quickChatBorderRadius)
                    assertEquals(20.dp, m3Da.cameraHud.panelRadius)
                    assertEquals(12.dp, m3Da.cameraHud.buttonRadius)
                    assertFalse("M3_EXPRESSIVE layout must disable LCARS sweep elbow bar", m3Da.sweep.showElbowBar)
                }

                LayoutPacks.BRUTALIST.key -> {
                    val brutalistDa = pack.desktopAdaptation
                    assertEquals(DesktopHeaderStyle.FLAT, brutalistDa.windowChrome.headerStyle)
                    assertEquals(26.dp, brutalistDa.windowChrome.titleBarHeight)
                    assertEquals(DesktopCornerStyle.SHARP, brutalistDa.windowChrome.cornerStyle)
                    assertEquals(0.dp, brutalistDa.windowChrome.panelRadius)
                    assertEquals(0.dp, brutalistDa.windowChrome.controlRadius)
                    assertEquals(1.dp, brutalistDa.windowChrome.borderWidth)
                    assertFalse("BRUTALIST layout must disable windowChrome shadow", brutalistDa.windowChrome.shadow.enabled)
                    assertEquals(28.dp, brutalistDa.menuBar.height)
                    assertEquals(DesktopTextTransform.UPPERCASE, brutalistDa.menuBar.textTransform)
                    assertEquals(0.0f, brutalistDa.menuBar.letterSpacingEm, 0.0001f)
                    assertEquals(0.dp, brutalistDa.menuBar.dropdownRadius)
                    assertFalse("BRUTALIST layout must disable menuBar dropdownShadow", brutalistDa.menuBar.dropdownShadow.enabled)
                    assertEquals(40.dp, brutalistDa.taskbar.height)
                    assertEquals(0.dp, brutalistDa.taskbar.buttonRadius)
                    assertEquals(0.dp, brutalistDa.taskbar.quickChatBorderRadius)
                    assertEquals(0.dp, brutalistDa.cameraHud.panelRadius)
                    assertEquals(0.dp, brutalistDa.cameraHud.buttonRadius)
                    assertFalse("BRUTALIST layout must disable cameraHud shadow", brutalistDa.cameraHud.shadow.enabled)
                    assertEquals(0.dp, brutalistDa.sweep.titleCapRadius)
                    assertFalse("BRUTALIST layout must disable LCARS sweep elbow bar", brutalistDa.sweep.showElbowBar)
                }

                LayoutPacks.POLISHED.key -> {
                    val polishedDa = pack.desktopAdaptation
                    assertEquals(DesktopHeaderStyle.GLASS, polishedDa.windowChrome.headerStyle)
                    assertEquals(28.dp, polishedDa.windowChrome.titleBarHeight)
                    assertEquals(DesktopCornerStyle.ROUNDED, polishedDa.windowChrome.cornerStyle)
                    assertEquals(16.dp, polishedDa.windowChrome.panelRadius)
                    assertEquals(10.dp, polishedDa.windowChrome.controlRadius)
                    assertEquals(1.dp, polishedDa.windowChrome.borderWidth)
                    assertTrue("POLISHED layout must enable windowChrome shadow", polishedDa.windowChrome.shadow.enabled)
                    assertEquals(32.dp, polishedDa.menuBar.height)
                    assertEquals(11.sp, polishedDa.menuBar.fontSize)
                    assertEquals(DesktopTextTransform.NONE, polishedDa.menuBar.textTransform)
                    assertEquals(0.02f, polishedDa.menuBar.letterSpacingEm, 0.0001f)
                    assertEquals(16.dp, polishedDa.menuBar.dropdownRadius)
                    assertTrue("POLISHED layout must enable menuBar dropdownShadow", polishedDa.menuBar.dropdownShadow.enabled)
                    assertEquals(40.dp, polishedDa.taskbar.height)
                    assertEquals(12.dp, polishedDa.taskbar.buttonRadius)
                    assertEquals(DesktopDockAlignment.LEFT, polishedDa.taskbar.dockAlignment)
                    assertEquals(12.dp, polishedDa.taskbar.quickChatBorderRadius)
                    assertEquals(16.dp, polishedDa.cameraHud.panelRadius)
                    assertEquals(10.dp, polishedDa.cameraHud.buttonRadius)
                    assertTrue("POLISHED layout must enable cameraHud shadow", polishedDa.cameraHud.shadow.enabled)
                    assertFalse("POLISHED layout must disable LCARS sweep elbow bar", polishedDa.sweep.showElbowBar)
                }

                LayoutPacks.ORBITAL.key -> {
                    val orbitalDa = pack.desktopAdaptation
                    assertEquals(DesktopHeaderStyle.GLASS, orbitalDa.windowChrome.headerStyle)
                    assertEquals(28.dp, orbitalDa.windowChrome.titleBarHeight)
                    assertEquals(DesktopCornerStyle.PILL, orbitalDa.windowChrome.cornerStyle)
                    assertEquals(26.dp, orbitalDa.windowChrome.panelRadius)
                    assertEquals(999.dp, orbitalDa.windowChrome.controlRadius)
                    assertEquals(1.dp, orbitalDa.windowChrome.borderWidth)
                    assertTrue("ORBITAL layout must enable windowChrome shadow", orbitalDa.windowChrome.shadow.enabled)
                    assertEquals(32.dp, orbitalDa.menuBar.height)
                    assertEquals(11.sp, orbitalDa.menuBar.fontSize)
                    assertEquals(DesktopTextTransform.UPPERCASE, orbitalDa.menuBar.textTransform)
                    assertEquals(0.06f, orbitalDa.menuBar.letterSpacingEm, 0.0001f)
                    assertEquals(20.dp, orbitalDa.menuBar.dropdownRadius)
                    assertTrue("ORBITAL layout must enable menuBar dropdownShadow", orbitalDa.menuBar.dropdownShadow.enabled)
                    assertEquals(40.dp, orbitalDa.taskbar.height)
                    assertEquals(999.dp, orbitalDa.taskbar.buttonRadius)
                    assertEquals(DesktopDockAlignment.LEFT, orbitalDa.taskbar.dockAlignment)
                    assertEquals(999.dp, orbitalDa.taskbar.quickChatBorderRadius)
                    assertEquals(20.dp, orbitalDa.cameraHud.panelRadius)
                    assertEquals(999.dp, orbitalDa.cameraHud.buttonRadius)
                    assertTrue("ORBITAL layout must enable cameraHud shadow", orbitalDa.cameraHud.shadow.enabled)
                    assertFalse("ORBITAL layout must disable LCARS sweep elbow bar", orbitalDa.sweep.showElbowBar)
                }

                LayoutPacks.CYBERPUNK.key -> {
                    val cpDa = pack.desktopAdaptation
                    assertEquals(DesktopHeaderStyle.GEOMETRIC_STEPPED, cpDa.windowChrome.headerStyle)
                    assertEquals(26.dp, cpDa.windowChrome.titleBarHeight)
                    assertEquals(DesktopCornerStyle.SHARP, cpDa.windowChrome.cornerStyle)
                    assertEquals(0.dp, cpDa.windowChrome.panelRadius)
                    assertEquals(0.dp, cpDa.windowChrome.controlRadius)
                    assertEquals(1.dp, cpDa.windowChrome.borderWidth)
                    assertEquals(28.dp, cpDa.menuBar.height)
                    assertEquals(DesktopTextTransform.UPPERCASE, cpDa.menuBar.textTransform)
                    assertEquals(0.08f, cpDa.menuBar.letterSpacingEm, 0.0001f)
                    assertEquals(0.dp, cpDa.menuBar.dropdownRadius)
                    assertEquals(40.dp, cpDa.taskbar.height)
                    assertEquals(0.dp, cpDa.taskbar.buttonRadius)
                    assertEquals(0.dp, cpDa.taskbar.quickChatBorderRadius)
                    assertEquals(0.dp, cpDa.cameraHud.panelRadius)
                    assertEquals(0.dp, cpDa.cameraHud.buttonRadius)
                    assertFalse("CYBERPUNK layout must disable LCARS sweep elbow bar", cpDa.sweep.showElbowBar)
                }

                LayoutPacks.WINAMP.key -> {
                    val winampDa = pack.desktopAdaptation
                    assertEquals(DesktopHeaderStyle.STANDARD, winampDa.windowChrome.headerStyle)
                    assertEquals(28.dp, winampDa.windowChrome.titleBarHeight)
                    assertEquals(DesktopCornerStyle.SHARP, winampDa.windowChrome.cornerStyle)
                    assertEquals(2.dp, winampDa.windowChrome.panelRadius)
                    assertEquals(2.dp, winampDa.windowChrome.controlRadius)
                    assertEquals(1.5.dp, winampDa.windowChrome.borderWidth)
                    assertEquals(DesktopShadowSpec.NONE, winampDa.windowChrome.shadow)
                    assertEquals(28.dp, winampDa.menuBar.height)
                    assertEquals(11.sp, winampDa.menuBar.fontSize)
                    assertEquals(DesktopTextTransform.UPPERCASE, winampDa.menuBar.textTransform)
                    assertEquals(0.06f, winampDa.menuBar.letterSpacingEm, 0.0001f)
                    assertEquals(0.dp, winampDa.menuBar.dropdownRadius)
                    assertEquals(DesktopShadowSpec.NONE, winampDa.menuBar.dropdownShadow)
                    assertEquals(40.dp, winampDa.taskbar.height)
                    assertEquals(0.dp, winampDa.taskbar.buttonRadius)
                    assertEquals(DesktopDockAlignment.LEFT, winampDa.taskbar.dockAlignment)
                    assertEquals(0.dp, winampDa.taskbar.quickChatBorderRadius)
                    assertEquals(0.dp, winampDa.cameraHud.panelRadius)
                    assertEquals(0.dp, winampDa.cameraHud.buttonRadius)
                    assertEquals(DesktopShadowSpec.NONE, winampDa.cameraHud.shadow)
                    assertEquals(30.dp, winampDa.sweep.elbowWidth)
                    assertEquals(0.dp, winampDa.sweep.titleCapRadius)
                    assertEquals(DesktopAccentBand.PRIMARY, winampDa.sweep.accentBand)
                    assertFalse("WINAMP layout must disable LCARS sweep elbow bar", winampDa.sweep.showElbowBar)
                }

                LayoutPacks.COMPACT.key -> {
                    val compactDa = pack.desktopAdaptation
                    assertEquals(DesktopHeaderStyle.STANDARD, compactDa.windowChrome.headerStyle)
                    assertEquals(24.dp, compactDa.windowChrome.titleBarHeight)
                    assertEquals(DesktopCornerStyle.ROUNDED, compactDa.windowChrome.cornerStyle)
                    assertEquals(4.dp, compactDa.windowChrome.panelRadius)
                    assertEquals(6.dp, compactDa.windowChrome.controlRadius)
                    assertEquals(1.dp, compactDa.windowChrome.borderWidth)
                    assertTrue("COMPACT layout must enable windowChrome shadow", compactDa.windowChrome.shadow.enabled)
                    assertEquals(26.dp, compactDa.menuBar.height)
                    assertEquals(DesktopTextTransform.NONE, compactDa.menuBar.textTransform)
                    assertEquals(0.02f, compactDa.menuBar.letterSpacingEm, 0.0001f)
                    assertEquals(10.dp, compactDa.menuBar.dropdownRadius)
                    assertEquals(6.dp, compactDa.taskbar.buttonRadius)
                    assertEquals(6.dp, compactDa.taskbar.quickChatBorderRadius)
                    assertEquals(10.dp, compactDa.cameraHud.panelRadius)
                    assertEquals(6.dp, compactDa.cameraHud.buttonRadius)
                    assertFalse("COMPACT layout must disable LCARS sweep elbow bar", compactDa.sweep.showElbowBar)
                }

                LayoutPacks.PSP_XMB.key -> {
                    val pspDa = pack.desktopAdaptation
                    assertEquals(DesktopHeaderStyle.STANDARD, pspDa.windowChrome.headerStyle)
                    assertEquals(26.dp, pspDa.windowChrome.titleBarHeight)
                    assertEquals(DesktopCornerStyle.ROUNDED, pspDa.windowChrome.cornerStyle)
                    assertEquals(12.dp, pspDa.windowChrome.panelRadius)
                    assertEquals(999.dp, pspDa.windowChrome.controlRadius)
                    assertEquals(0.dp, pspDa.windowChrome.borderWidth)
                    assertTrue("PSP_XMB layout must enable windowChrome shadow", pspDa.windowChrome.shadow.enabled)
                    assertEquals(DesktopTextTransform.NONE, pspDa.menuBar.textTransform)
                    assertEquals(0.04f, pspDa.menuBar.letterSpacingEm, 0.0001f)
                    assertEquals(12.dp, pspDa.menuBar.dropdownRadius)
                    assertEquals(8.dp, pspDa.taskbar.buttonRadius)
                    assertEquals(8.dp, pspDa.taskbar.quickChatBorderRadius)
                    assertEquals(12.dp, pspDa.cameraHud.panelRadius)
                    assertEquals(8.dp, pspDa.cameraHud.buttonRadius)
                    assertFalse("PSP_XMB layout must disable LCARS sweep elbow bar", pspDa.sweep.showElbowBar)
                }

                LayoutPacks.MAC_AQUA.key -> {
                    val aquaDa = pack.desktopAdaptation
                    assertEquals(DesktopHeaderStyle.STANDARD, aquaDa.windowChrome.headerStyle)
                    assertEquals(28.dp, aquaDa.windowChrome.titleBarHeight)
                    assertEquals(DesktopCornerStyle.ROUNDED, aquaDa.windowChrome.cornerStyle)
                    assertEquals(12.dp, aquaDa.windowChrome.panelRadius)
                    assertEquals(8.dp, aquaDa.windowChrome.controlRadius)
                    assertEquals(1.dp, aquaDa.windowChrome.borderWidth)
                    assertTrue("MAC_AQUA layout must enable windowChrome shadow", aquaDa.windowChrome.shadow.enabled)
                    assertEquals(DesktopTextTransform.NONE, aquaDa.menuBar.textTransform)
                    assertEquals(0.01f, aquaDa.menuBar.letterSpacingEm, 0.0001f)
                    assertEquals(12.dp, aquaDa.menuBar.dropdownRadius)
                    assertEquals(10.dp, aquaDa.taskbar.buttonRadius)
                    assertEquals(10.dp, aquaDa.taskbar.quickChatBorderRadius)
                    assertEquals(12.dp, aquaDa.cameraHud.panelRadius)
                    assertEquals(8.dp, aquaDa.cameraHud.buttonRadius)
                    assertFalse("MAC_AQUA layout must disable LCARS sweep elbow bar", aquaDa.sweep.showElbowBar)
                }

                LayoutPacks.TERMINAL.key -> {
                    val termDa = pack.desktopAdaptation
                    assertEquals(DesktopHeaderStyle.TERMINAL_BAR, termDa.windowChrome.headerStyle)
                    assertEquals(26.dp, termDa.windowChrome.titleBarHeight)
                    assertEquals(DesktopCornerStyle.SHARP, termDa.windowChrome.cornerStyle)
                    assertEquals(4.dp, termDa.windowChrome.panelRadius)
                    assertEquals(4.dp, termDa.windowChrome.controlRadius)
                    assertEquals(1.dp, termDa.windowChrome.borderWidth)
                    assertTrue("TERMINAL layout must enable windowChrome shadow (ShadowPolicy.ELEVATED)", termDa.windowChrome.shadow.enabled)
                    assertEquals(DesktopTextTransform.UPPERCASE, termDa.menuBar.textTransform)
                    assertEquals(0.1f, termDa.menuBar.letterSpacingEm, 0.0001f)
                    assertEquals(4.dp, termDa.menuBar.dropdownRadius)
                    assertTrue("TERMINAL layout must enable menuBar dropdownShadow (ShadowPolicy.ELEVATED)", termDa.menuBar.dropdownShadow.enabled)
                    assertEquals(4.dp, termDa.taskbar.buttonRadius)
                    assertEquals(4.dp, termDa.taskbar.quickChatBorderRadius)
                    assertEquals(4.dp, termDa.cameraHud.panelRadius)
                    assertEquals(4.dp, termDa.cameraHud.buttonRadius)
                    assertTrue("TERMINAL layout must enable cameraHud shadow (ShadowPolicy.ELEVATED)", termDa.cameraHud.shadow.enabled)
                    assertFalse("TERMINAL layout must disable LCARS sweep elbow bar", termDa.sweep.showElbowBar)
                }

                LayoutPacks.PIP_BOY.key -> {
                    val pipDa = pack.desktopAdaptation
                    assertEquals(DesktopHeaderStyle.TERMINAL_BAR, pipDa.windowChrome.headerStyle)
                    assertEquals(26.dp, pipDa.windowChrome.titleBarHeight)
                    assertEquals(DesktopCornerStyle.SHARP, pipDa.windowChrome.cornerStyle)
                    assertEquals(2.dp, pipDa.windowChrome.panelRadius)
                    assertEquals(2.dp, pipDa.windowChrome.controlRadius)
                    assertEquals(1.5.dp, pipDa.windowChrome.borderWidth)
                    assertTrue("PIP_BOY layout must enable windowChrome shadow (ShadowPolicy.ELEVATED)", pipDa.windowChrome.shadow.enabled)
                    assertEquals(DesktopTextTransform.UPPERCASE, pipDa.menuBar.textTransform)
                    assertEquals(0.1f, pipDa.menuBar.letterSpacingEm, 0.0001f)
                    assertEquals(2.dp, pipDa.menuBar.dropdownRadius)
                    assertTrue("PIP_BOY layout must enable menuBar dropdown shadow (ShadowPolicy.ELEVATED)", pipDa.menuBar.dropdownShadow.enabled)
                    assertEquals(2.dp, pipDa.taskbar.buttonRadius)
                    assertEquals(2.dp, pipDa.taskbar.quickChatBorderRadius)
                    assertEquals(2.dp, pipDa.cameraHud.panelRadius)
                    assertEquals(2.dp, pipDa.cameraHud.buttonRadius)
                    assertTrue("PIP_BOY layout must enable cameraHud shadow (ShadowPolicy.ELEVATED)", pipDa.cameraHud.shadow.enabled)
                    assertFalse("PIP_BOY layout must disable LCARS sweep elbow bar", pipDa.sweep.showElbowBar)
                }

                LayoutPacks.SKEUOMORPH.key -> {
                    val skeuoDa = pack.desktopAdaptation
                    assertEquals(DesktopHeaderStyle.STANDARD, skeuoDa.windowChrome.headerStyle)
                    assertEquals(28.dp, skeuoDa.windowChrome.titleBarHeight)
                    assertEquals(DesktopCornerStyle.ROUNDED, skeuoDa.windowChrome.cornerStyle)
                    assertEquals(12.dp, skeuoDa.windowChrome.panelRadius)
                    assertEquals(10.dp, skeuoDa.windowChrome.controlRadius)
                    assertEquals(1.dp, skeuoDa.windowChrome.borderWidth)
                    assertTrue("SKEUOMORPH layout must enable windowChrome shadow", skeuoDa.windowChrome.shadow.enabled)
                    assertEquals(DesktopTextTransform.NONE, skeuoDa.menuBar.textTransform)
                    assertEquals(0.01f, skeuoDa.menuBar.letterSpacingEm, 0.0001f)
                    assertEquals(12.dp, skeuoDa.menuBar.dropdownRadius)
                    assertEquals(8.dp, skeuoDa.taskbar.buttonRadius)
                    assertEquals(8.dp, skeuoDa.taskbar.quickChatBorderRadius)
                    assertEquals(10.dp, skeuoDa.cameraHud.panelRadius)
                    assertEquals(8.dp, skeuoDa.cameraHud.buttonRadius)
                    assertFalse("SKEUOMORPH layout must disable LCARS sweep elbow bar", skeuoDa.sweep.showElbowBar)
                }

                LayoutPacks.WIN95.key -> {
                    val win95Da = pack.desktopAdaptation
                    assertEquals(DesktopHeaderStyle.STANDARD, win95Da.windowChrome.headerStyle)
                    assertEquals(32.dp, win95Da.windowChrome.titleBarHeight)
                    assertEquals(DesktopCornerStyle.SHARP, win95Da.windowChrome.cornerStyle)
                    assertEquals(0.dp, win95Da.windowChrome.panelRadius)
                    assertEquals(0.dp, win95Da.windowChrome.controlRadius)
                    assertEquals(1.5.dp, win95Da.windowChrome.borderWidth)
                    assertEquals(DesktopShadowSpec.NONE, win95Da.windowChrome.shadow)
                    assertEquals(DesktopTextTransform.NONE, win95Da.menuBar.textTransform)
                    assertEquals(0.dp, win95Da.menuBar.dropdownRadius)
                    assertEquals(0.dp, win95Da.taskbar.buttonRadius)
                    assertEquals(0.dp, win95Da.taskbar.quickChatBorderRadius)
                    assertEquals(0.dp, win95Da.cameraHud.panelRadius)
                    assertEquals(0.dp, win95Da.cameraHud.buttonRadius)
                    assertFalse("WIN95 layout must disable LCARS sweep elbow bar", win95Da.sweep.showElbowBar)
                    for (variantKey in listOf("win95_classic", "retro_os")) {
                        val variantPalette = Palettes.byKey(variantKey)
                        val variantShadow = requireNotNull(variantPalette.desktopAdaptation).windowChrome.shadow
                        assertEquals("$variantKey windowChrome shadow offsetX must be 2.dp", 2.dp, variantShadow.offsetX)
                        assertEquals("$variantKey windowChrome shadow offsetY must be 2.dp", 2.dp, variantShadow.offsetY)
                        assertEquals("$variantKey windowChrome shadow blurRadius must be 0.dp", 0.dp, variantShadow.blurRadius)
                        val variantEffectShadow = requireNotNull(variantPalette.effects?.shadows)
                        assertEquals("$variantKey effects.shadows.blur must be 0f", 0f, variantEffectShadow.blur, 0f)
                        assertEquals("$variantKey effects.shadows.elevation must be 2f", 2f, variantEffectShadow.elevation, 0f)
                    }
                }

                else -> {
                    error("Unexpected unverified layout pack '${pack.key}' in LayoutPacks.ALL")
                }
            }
            assertNotEquals(
                "Pack '${pack.key}' must define a pack-owned DesktopAdaptation distinct from DEFAULT",
                def,
                pack.desktopAdaptation,
            )
        }
        assertEquals("LayoutPacks.RETRO_OS must alias LayoutPacks.WIN95", LayoutPacks.WIN95, LayoutPacks.RETRO_OS)

        val distinctPaletteConfigs = mutableSetOf<DesktopAdaptation>()
        for (palette in Palettes.ALL) {
            val paletteDa = palette.desktopAdaptation
            assertNotNull("Palette '${palette.key}' must carry desktopAdaptation", paletteDa)
            assertTrue("Palette '${palette.key}' menuBar.fontSize must be positive", paletteDa!!.menuBar.fontSize.value >= 1f)
            distinctPaletteConfigs += paletteDa
        }
        assertTrue(
            "Expected at least 18 distinct desktopAdaptation configurations across 64 palettes (found ${distinctPaletteConfigs.size})",
            distinctPaletteConfigs.size >= 18,
        )

        // Verify ResolvedLook applies palette desktopAdaptation overrides on top of custom default packs
        val overridePalette = Palettes.ALL.first { it.desktopAdaptation != def }
        val customDefaultPack = LayoutPacks.COMPACT.copy(desktopAdaptation = def)
        val scheme = buildLinkpointColorScheme(overridePalette, customDefaultPack)
        val extra = buildLinkpointExtraColors(overridePalette, customDefaultPack, scheme)
        val resolvedWithOverride = LookResolver.resolve(
            layout = customDefaultPack,
            colorScheme = scheme,
            extra = extra,
            paletteEffects = overridePalette.effects,
            paletteDesktopAdaptation = overridePalette.desktopAdaptation,
        )
        assertEquals(overridePalette.desktopAdaptation, resolvedWithOverride.desktopAdaptation)
        assertNotEquals(customDefaultPack.desktopAdaptation, resolvedWithOverride.desktopAdaptation)

        val resolvedFallback = LookResolver.resolve(
            layout = customDefaultPack,
            colorScheme = scheme,
            extra = extra,
            paletteEffects = overridePalette.effects,
            paletteDesktopAdaptation = null,
        )
        assertEquals(customDefaultPack.desktopAdaptation, resolvedFallback.desktopAdaptation)

        // Verify LayoutPacks.byKey("metro") returns updated METRO and LookResolver preserves it across all palettes
        assertEquals(LayoutPacks.METRO, LayoutPacks.byKey("metro"))
        val expectedMetroDa = CanonicalLayoutPacks.METRO.desktopAdaptation
        assertEquals(expectedMetroDa, LayoutPacks.byKey("metro").desktopAdaptation)
        for (palette in Palettes.ALL) {
            val metroScheme = buildLinkpointColorScheme(palette, LayoutPacks.METRO)
            val metroExtra = buildLinkpointExtraColors(palette, LayoutPacks.METRO, metroScheme)
            val resolvedMetro = LookResolver.resolve(
                layout = LayoutPacks.METRO,
                colorScheme = metroScheme,
                extra = metroExtra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            assertEquals(
                "METRO paired with '${palette.key}' must preserve canonical Metro desktopAdaptation",
                expectedMetroDa,
                resolvedMetro.desktopAdaptation,
            )
        }
    }

    @Test
    fun winampDesktopAdaptationAndBevelFloaterChromeRemainOrthogonalAcrossAll64Palettes() {
        assertEquals("Expected 64 canonical palettes", 64, Palettes.ALL.size)
        assertEquals(LayoutPacks.WINAMP, LayoutPacks.byKey("winamp"))
        val expectedWinampDa = CanonicalLayoutPacks.WINAMP.desktopAdaptation
        assertEquals(expectedWinampDa, LayoutPacks.WINAMP.desktopAdaptation)

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val scheme = buildLinkpointColorScheme(palette, LayoutPacks.WINAMP, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.WINAMP, scheme, highContrast = highContrast)
                val resolved = LookResolver.resolve(
                    layout = LayoutPacks.WINAMP,
                    colorScheme = scheme,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                    highContrast = highContrast,
                )
                val tag = "winamp × ${palette.key} (highContrast=$highContrast)"
                assertEquals("$tag desktopAdaptation must match canonical Winamp tokens", expectedWinampDa, resolved.desktopAdaptation)
                assertEquals("$tag headerStyle", DesktopHeaderStyle.STANDARD, resolved.desktopAdaptation.windowChrome.headerStyle)
                assertEquals("$tag titleBarHeight", 28.dp, resolved.desktopAdaptation.windowChrome.titleBarHeight)
                assertEquals("$tag panelRadius", 2.dp, resolved.desktopAdaptation.windowChrome.panelRadius)
                assertEquals("$tag controlRadius", 2.dp, resolved.desktopAdaptation.windowChrome.controlRadius)
                assertEquals("$tag borderWidth", 1.5.dp, resolved.desktopAdaptation.windowChrome.borderWidth)
                assertEquals("$tag shadow", DesktopShadowSpec.NONE, resolved.desktopAdaptation.windowChrome.shadow)
                assertEquals("$tag menuBar textTransform", DesktopTextTransform.UPPERCASE, resolved.desktopAdaptation.menuBar.textTransform)
                assertEquals("$tag taskbar dockAlignment", DesktopDockAlignment.LEFT, resolved.desktopAdaptation.taskbar.dockAlignment)

                for (isActive in listOf(true, false)) {
                    for (isShaded in listOf(false, true)) {
                        val chrome = resolved.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                        val stateTag = "$tag active=$isActive shaded=$isShaded"
                        assertTrue("$stateTag isWinampClassicChrome", chrome.isWinampClassicChrome)
                        assertTrue("$stateTag isBevelFrame", chrome.isBevelFrame)
                        assertEquals("$stateTag elevation", 0.dp, chrome.elevation)
                        assertEquals("$stateTag headerStyle", DesktopHeaderStyle.STANDARD, chrome.headerStyle)
                        assertEquals("$stateTag titleBarHeight", 28.dp, chrome.titleBarHeight)
                        assertEquals("$stateTag panelRadius", 2.dp, chrome.panelRadius)
                        assertEquals("$stateTag borderWidth", if (highContrast) 2.dp else 1.5.dp, chrome.borderWidth)
                        assertEquals("$stateTag shadow", DesktopShadowSpec.NONE, chrome.shadow)
                        assertEquals("$stateTag actionButtonStyle", FloaterActionButtonStyle.OUTLINED, chrome.actionButtonStyle)
                        assertEquals("$stateTag actionButtonSize", 24.dp, chrome.actionButtonSize)
                        assertEquals("$stateTag actionButtonBorderWidth", if (highContrast) 2.dp else 1.dp, chrome.actionButtonBorderWidth)
                        assertFalse("$stateTag actionButtonUseBevel", chrome.actionButtonUseBevel)
                        assertTrue("$stateTag actionButtonAlpha >= 0.92f", chrome.actionButtonAlpha >= 0.92f)
                        val opaqueTitleBg = ColorContrast.compositeOver(chrome.titleBarBackground, chrome.windowSurface)
                        val compositedBtnFg = ColorContrast.compositeOver(
                            chrome.actionButtonForeground.copy(alpha = chrome.actionButtonAlpha),
                            opaqueTitleBg,
                        )
                        assertContrast(
                            "$stateTag actionButtonForeground vs opaqueTitleBg",
                            compositedBtnFg,
                            opaqueTitleBg,
                            ColorContrast.textFloor(highContrast),
                        )
                    }
                }
            }
        }

        // Verify upper clamp on active bevel shadow offsets even when a bevel-frame pack inherits
        // a foreign palette's oversized shadow offsets (e.g., 12dp..16dp).
        val largeShadowPalette = Palettes.ALL.first {
            val shadow = it.desktopAdaptation?.windowChrome?.shadow
            shadow != null && shadow.enabled && shadow.offsetY >= 12.dp
        }
        val win95Scheme = buildLinkpointColorScheme(largeShadowPalette, LayoutPacks.WIN95)
        val win95Chrome = LookResolver.resolveFloaterChrome(
            layout = LayoutPacks.WIN95,
            colorScheme = win95Scheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = requireNotNull(largeShadowPalette.desktopAdaptation),
        )
        assertTrue("WIN95 active bevel offsetX must be clamped to 3.dp..4.dp", win95Chrome.shadow.offsetX in 3.dp..4.dp)
        assertTrue("WIN95 active bevel offsetY must be clamped to 3.dp..4.dp", win95Chrome.shadow.offsetY in 3.dp..4.dp)
        assertEquals("WIN95 active bevel blurRadius must be 0.dp", 0.dp, win95Chrome.shadow.blurRadius)
    }

    @Test
    fun materialDesignPalettesExposeFiveDistinctM3SurfaceContainerTiersWithWcagContrast() {
        val light = Palettes.byKey("material_design")
        val lightTiers = listOf(
            light.surfaceContainerLowest,
            light.surfaceContainerLow,
            light.surfaceContainer,
            light.surfaceContainerHigh,
            light.surfaceContainerHighest,
        )
        assertEquals(
            listOf(0xFFFFFFFFL, 0xFFF7F2FAL, 0xFFF3EDF7L, 0xFFECE6F0L, 0xFFE6E0E9L),
            lightTiers,
        )
        assertEquals("material_design must have 5 distinct surfaceContainer tiers", 5, lightTiers.toSet().size)

        val dark = Palettes.byKey("material_design_dark")
        val darkTiers = listOf(
            dark.surfaceContainerLowest,
            dark.surfaceContainerLow,
            dark.surfaceContainer,
            dark.surfaceContainerHigh,
            dark.surfaceContainerHighest,
        )
        assertEquals(
            listOf(0xFF0F0D13L, 0xFF1D1B20L, 0xFF211F26L, 0xFF2B2930L, 0xFF36343BL),
            darkTiers,
        )
        assertEquals("material_design_dark must have 5 distinct surfaceContainer tiers", 5, darkTiers.toSet().size)

        for (palette in listOf(light, dark)) {
            val scheme = buildLinkpointColorScheme(palette, LayoutPacks.M3_EXPRESSIVE)
            val schemeTiers = listOf(
                "surfaceContainerLowest" to scheme.surfaceContainerLowest,
                "surfaceContainerLow" to scheme.surfaceContainerLow,
                "surfaceContainer" to scheme.surfaceContainer,
                "surfaceContainerHigh" to scheme.surfaceContainerHigh,
                "surfaceContainerHighest" to scheme.surfaceContainerHighest,
            )
            assertEquals(
                "${palette.key} ColorScheme must preserve 5 distinct surfaceContainer tiers",
                5,
                schemeTiers.map { it.second }.toSet().size,
            )
            for ((tierName, tierColor) in schemeTiers) {
                assertContrast(
                    "${palette.key} onSurface vs $tierName",
                    scheme.onSurface,
                    tierColor,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }
        }
    }

    @Test
    fun featuredComboChipColorsMeetWcagAaAcrossAllPalettesAndLayouts() {
        assertEquals("Expected 64 canonical palettes", 64, Palettes.ALL.size)
        assertEquals("Expected 21 layout packs", 21, LayoutPacks.ALL.size)

        val regressionPaletteKeys = setOf("amber", "bauhaus", "royals", "lcars_tng")
        val seenRegressionPalettes = mutableSetOf<String>()

        for (palette in Palettes.ALL) {
            if (palette.key in regressionPaletteKeys) {
                val _ = seenRegressionPalettes.add(palette.key)
            }
            for (layout in LayoutPacks.ALL) {
                val tag = "${palette.key} × ${layout.key}"
                val scheme = buildLinkpointColorScheme(palette, layout)

                val selectedColors = resolveFeaturedComboChipColors(scheme, selected = true)
                assertEquals(
                    "$tag selected chip containerColor must use subtleContainerTint(PRIMARY)",
                    scheme.subtleContainerTint(ContainerTone.PRIMARY),
                    selectedColors.containerColor,
                )
                assertEquals(
                    "$tag selected chip contentColor must use onSurface",
                    scheme.onSurface,
                    selectedColors.contentColor,
                )
                assertEquals(
                    "$tag selected chip labelColor must use primary",
                    scheme.primary,
                    selectedColors.labelColor,
                )
                assertEquals(
                    "$tag selected chip borderColor must use primary",
                    scheme.primary,
                    selectedColors.borderColor,
                )

                val unselectedColors = resolveFeaturedComboChipColors(scheme, selected = false)
                assertEquals(
                    "$tag unselected chip containerColor must use surfaceContainerLow",
                    scheme.surfaceContainerLow,
                    unselectedColors.containerColor,
                )
                assertEquals(
                    "$tag unselected chip contentColor must use onSurface",
                    scheme.onSurface,
                    unselectedColors.contentColor,
                )
                assertEquals(
                    "$tag unselected chip labelColor must use onSurface",
                    scheme.onSurface,
                    unselectedColors.labelColor,
                )
                assertEquals(
                    "$tag unselected chip borderColor must use outlineVariant",
                    scheme.outlineVariant,
                    unselectedColors.borderColor,
                )

                for ((stateName, chipColors) in listOf("selected" to selectedColors, "unselected" to unselectedColors)) {
                    val backdrops = listOf(
                        "surface" to ColorContrast.compositeOver(chipColors.containerColor, scheme.surface),
                        "surfaceContainerHigh" to ColorContrast.compositeOver(
                            chipColors.containerColor,
                            scheme.surfaceContainerHigh,
                        ),
                    )
                    for ((bgName, compositedBg) in backdrops) {
                        assertContrast(
                            "$tag $stateName featured combo chip label over $bgName",
                            chipColors.labelColor,
                            compositedBg,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                        assertContrast(
                            "$tag $stateName featured combo chip contentColor over $bgName",
                            chipColors.contentColor,
                            compositedBg,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                    }
                }
            }
        }

        assertEquals(
            "Expected regression palettes to be covered",
            regressionPaletteKeys,
            seenRegressionPalettes,
        )
    }

    @Test
    fun all24DesktopAdaptationFieldsAffectResolvedDesktopChromeOutput() {
        val palette = Palettes.byKey("ink")
        val layout = LayoutPacks.POLISHED
        val scheme = buildLinkpointColorScheme(palette, layout)
        val base = DesktopAdaptation.DEFAULT

        val baseFloater = LookResolver.resolveFloaterChrome(
            layout = layout,
            colorScheme = scheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = base,
        )

        // 1. windowChrome.titleBarHeight
        val mutatedTitleHeight = LookResolver.resolveFloaterChrome(
            layout = layout,
            colorScheme = scheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = base.copy(windowChrome = base.windowChrome.copy(titleBarHeight = 34.dp)),
        )
        assertNotEquals(baseFloater.titleBarHeight, mutatedTitleHeight.titleBarHeight)
        assertEquals(34.dp, mutatedTitleHeight.titleBarHeight)

        // 2. windowChrome.headerStyle (all 8 variants)
        for (style in DesktopHeaderStyle.entries) {
            val resolved = LookResolver.resolveFloaterChrome(
                layout = layout,
                colorScheme = scheme,
                isActive = true,
                isShaded = false,
                desktopAdaptation = base.copy(windowChrome = base.windowChrome.copy(headerStyle = style)),
            )
            assertEquals(style, resolved.headerStyle)
            if (style != base.windowChrome.headerStyle) {
                assertNotEquals("headerStyle=$style must change resolved floater chrome", baseFloater, resolved)
            }
        }

        // 3. windowChrome.cornerStyle (all 4 variants)
        val baseShadedFloater = LookResolver.resolveFloaterChrome(
            layout = layout,
            colorScheme = scheme,
            isActive = true,
            isShaded = true,
            desktopAdaptation = base,
        )
        for (corner in DesktopCornerStyle.entries) {
            val resolved = LookResolver.resolveFloaterChrome(
                layout = layout,
                colorScheme = scheme,
                isActive = true,
                isShaded = false,
                desktopAdaptation = base.copy(windowChrome = base.windowChrome.copy(cornerStyle = corner)),
            )
            assertEquals(corner, resolved.cornerStyle)
            if (corner == DesktopCornerStyle.SHARP) {
                assertEquals(
                    "cornerStyle=SHARP on non-chamfer packs must keep RoundedCornerShape(panelRadius)",
                    RoundedCornerShape(base.windowChrome.panelRadius),
                    resolved.shape,
                )
                val resolvedShaded = LookResolver.resolveFloaterChrome(
                    layout = layout,
                    colorScheme = scheme,
                    isActive = true,
                    isShaded = true,
                    desktopAdaptation = base.copy(windowChrome = base.windowChrome.copy(cornerStyle = corner)),
                )
                assertNotEquals(
                    "cornerStyle=SHARP must change shaded resolved shape",
                    baseShadedFloater.shape,
                    resolvedShaded.shape,
                )
            } else if (corner != base.windowChrome.cornerStyle) {
                assertNotEquals("cornerStyle=$corner must change resolved shape", baseFloater.shape, resolved.shape)
            }
        }

        // 4. windowChrome.panelRadius
        val mutatedPanelRadius = LookResolver.resolveFloaterChrome(
            layout = layout,
            colorScheme = scheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = base.copy(windowChrome = base.windowChrome.copy(panelRadius = 18.dp)),
        )
        assertNotEquals(baseFloater.shape, mutatedPanelRadius.shape)
        assertEquals(18.dp, mutatedPanelRadius.panelRadius)

        // 5. windowChrome.controlRadius
        val mutatedControlRadius = LookResolver.resolveFloaterChrome(
            layout = layout,
            colorScheme = scheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = base.copy(windowChrome = base.windowChrome.copy(controlRadius = 2.dp)),
        )
        assertNotEquals(baseFloater.actionButtonShape, mutatedControlRadius.actionButtonShape)
        assertEquals(2.dp, mutatedControlRadius.controlRadius)

        // 6. windowChrome.borderWidth
        val mutatedBorderWidth = LookResolver.resolveFloaterChrome(
            layout = layout,
            colorScheme = scheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = base.copy(windowChrome = base.windowChrome.copy(borderWidth = 3.dp)),
        )
        assertNotEquals(baseFloater.borderWidth, mutatedBorderWidth.borderWidth)
        assertEquals(3.dp, mutatedBorderWidth.borderWidth)
        assertEquals(3.dp, mutatedBorderWidth.border?.width)

        // 7. windowChrome.shadow
        val mutatedShadow = LookResolver.resolveFloaterChrome(
            layout = layout,
            colorScheme = scheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = base.copy(windowChrome = base.windowChrome.copy(shadow = DesktopShadowSpec.NONE)),
        )
        assertNotEquals(baseFloater.shadow, mutatedShadow.shadow)
        assertNotEquals(baseFloater.elevation, mutatedShadow.elevation)
        assertEquals(0.dp, mutatedShadow.elevation)

        // menuBar (6 fields: 8..13)
        val baseMenu = LookResolver.resolveDesktopMenuBarChrome(base)
        // 8. menuBar.height
        val mutatedMenuHeight = LookResolver.resolveDesktopMenuBarChrome(
            base.copy(menuBar = base.menuBar.copy(height = 56.dp)),
        )
        assertNotEquals(baseMenu.height, mutatedMenuHeight.height)
        assertEquals(56.dp, mutatedMenuHeight.height)
        assertEquals(
            "menuBar height must clamp to >= 48.dp minimum touch target",
            48.dp,
            LookResolver.resolveDesktopMenuBarChrome(base.copy(menuBar = base.menuBar.copy(height = 16.dp))).height,
        )

        // 9. menuBar.fontSize
        val mutatedMenuFontSize = LookResolver.resolveDesktopMenuBarChrome(
            base.copy(menuBar = base.menuBar.copy(fontSize = 14.sp)),
        )
        assertNotEquals(baseMenu.fontSize, mutatedMenuFontSize.fontSize)
        assertEquals(14.sp, mutatedMenuFontSize.fontSize)

        // 10. menuBar.letterSpacingEm
        val mutatedMenuLetterSpacing = LookResolver.resolveDesktopMenuBarChrome(
            base.copy(menuBar = base.menuBar.copy(letterSpacingEm = 0.18f)),
        )
        assertNotEquals(baseMenu.letterSpacingEm, mutatedMenuLetterSpacing.letterSpacingEm)
        assertEquals(0.18f, mutatedMenuLetterSpacing.letterSpacingEm, 0.0001f)

        // 11. menuBar.textTransform
        val mutatedMenuTransform = LookResolver.resolveDesktopMenuBarChrome(
            base.copy(menuBar = base.menuBar.copy(textTransform = DesktopTextTransform.LOWERCASE)),
        )
        assertNotEquals(baseMenu.textTransform, mutatedMenuTransform.textTransform)
        assertEquals("FILE", LookResolver.applyDesktopTextTransform("File", DesktopTextTransform.UPPERCASE))
        assertEquals("file", LookResolver.applyDesktopTextTransform("File", DesktopTextTransform.LOWERCASE))
        assertEquals("File", LookResolver.applyDesktopTextTransform("File", DesktopTextTransform.NONE))

        // 12. menuBar.dropdownRadius
        val mutatedDropdownRadius = LookResolver.resolveDesktopMenuBarChrome(
            base.copy(menuBar = base.menuBar.copy(dropdownRadius = 0.dp)),
        )
        assertNotEquals(baseMenu.dropdownShape, mutatedDropdownRadius.dropdownShape)
        assertEquals(RectangleShape, mutatedDropdownRadius.dropdownShape)

        // 13. menuBar.dropdownShadow
        val mutatedDropdownShadow = LookResolver.resolveDesktopMenuBarChrome(
            base.copy(menuBar = base.menuBar.copy(dropdownShadow = DesktopShadowSpec.NONE)),
        )
        assertNotEquals(baseMenu.dropdownShadow, mutatedDropdownShadow.dropdownShadow)
        assertNotEquals(baseMenu.dropdownShadowElevation, mutatedDropdownShadow.dropdownShadowElevation)
        assertEquals(0.dp, mutatedDropdownShadow.dropdownShadowElevation)

        // taskbar (4 fields: 14..17)
        val baseTaskbar = LookResolver.resolveDesktopTaskbarChrome(base)
        // 14. taskbar.height
        val mutatedTaskbarHeight = LookResolver.resolveDesktopTaskbarChrome(
            base.copy(taskbar = base.taskbar.copy(height = 56.dp)),
        )
        assertNotEquals(baseTaskbar.height, mutatedTaskbarHeight.height)
        assertEquals(56.dp, mutatedTaskbarHeight.height)
        assertEquals(
            "taskbar height must clamp to >= 48.dp minimum touch target",
            48.dp,
            LookResolver.resolveDesktopTaskbarChrome(base.copy(taskbar = base.taskbar.copy(height = 18.dp))).height,
        )

        // 15. taskbar.buttonRadius
        val mutatedTaskbarButtonRadius = LookResolver.resolveDesktopTaskbarChrome(
            base.copy(taskbar = base.taskbar.copy(buttonRadius = 0.dp)),
        )
        assertNotEquals(baseTaskbar.buttonShape, mutatedTaskbarButtonRadius.buttonShape)
        assertEquals(RectangleShape, mutatedTaskbarButtonRadius.buttonShape)

        // 16. taskbar.dockAlignment
        val mutatedDockAlignment = LookResolver.resolveDesktopTaskbarChrome(
            base.copy(taskbar = base.taskbar.copy(dockAlignment = DesktopDockAlignment.CENTER)),
        )
        assertNotEquals(baseTaskbar.dockAlignment, mutatedDockAlignment.dockAlignment)
        assertEquals(DesktopDockAlignment.CENTER, mutatedDockAlignment.dockAlignment)

        // 17. taskbar.quickChatBorderRadius
        val mutatedQuickChatRadius = LookResolver.resolveDesktopTaskbarChrome(
            base.copy(taskbar = base.taskbar.copy(quickChatBorderRadius = 16.dp)),
        )
        assertNotEquals(baseTaskbar.quickChatShape, mutatedQuickChatRadius.quickChatShape)
        assertEquals(RoundedCornerShape(16.dp), mutatedQuickChatRadius.quickChatShape)

        // cameraHud (3 fields: 18..20)
        val baseHud = LookResolver.resolveDesktopCameraHudChrome(base)
        // 18. cameraHud.panelRadius
        val mutatedHudPanelRadius = LookResolver.resolveDesktopCameraHudChrome(
            base.copy(cameraHud = base.cameraHud.copy(panelRadius = 18.dp)),
        )
        assertNotEquals(baseHud.panelShape, mutatedHudPanelRadius.panelShape)
        assertEquals(RoundedCornerShape(18.dp), mutatedHudPanelRadius.panelShape)

        // 19. cameraHud.buttonRadius
        val mutatedHudButtonRadius = LookResolver.resolveDesktopCameraHudChrome(
            base.copy(cameraHud = base.cameraHud.copy(buttonRadius = 0.dp)),
        )
        assertNotEquals(baseHud.buttonShape, mutatedHudButtonRadius.buttonShape)
        assertEquals(RectangleShape, mutatedHudButtonRadius.buttonShape)

        // 20. cameraHud.shadow
        val mutatedHudShadow = LookResolver.resolveDesktopCameraHudChrome(
            base.copy(cameraHud = base.cameraHud.copy(shadow = DesktopShadowSpec.NONE)),
        )
        assertNotEquals(baseHud.shadow, mutatedHudShadow.shadow)
        assertNotEquals(baseHud.shadowElevation, mutatedHudShadow.shadowElevation)
        assertEquals(0.dp, mutatedHudShadow.shadowElevation)

        // sweep (4 fields: 21..24)
        // 21. sweep.elbowWidth
        val mutatedElbowWidth = LookResolver.resolveFloaterChrome(
            layout = layout,
            colorScheme = scheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = base.copy(sweep = base.sweep.copy(elbowWidth = 42.dp)),
        )
        assertNotEquals(baseFloater.elbowWidth, mutatedElbowWidth.elbowWidth)
        assertEquals(42.dp, mutatedElbowWidth.elbowBadge.elbowWidth)

        // 22. sweep.titleCapRadius
        val mutatedTitleCapRadius = LookResolver.resolveFloaterChrome(
            layout = layout,
            colorScheme = scheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = base.copy(sweep = base.sweep.copy(titleCapRadius = 20.dp)),
        )
        assertNotEquals(baseFloater.titleCapRadius, mutatedTitleCapRadius.titleCapRadius)
        assertNotEquals(baseFloater.elbowBadge.shape, mutatedTitleCapRadius.elbowBadge.shape)

        // 23. sweep.accentBand
        val mutatedAccentBand = LookResolver.resolveFloaterChrome(
            layout = layout,
            colorScheme = scheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = base.copy(sweep = base.sweep.copy(accentBand = DesktopAccentBand.SECONDARY)),
        )
        assertNotEquals(baseFloater.accentBand, mutatedAccentBand.accentBand)
        assertNotEquals(baseFloater.elbowBadge.background, mutatedAccentBand.elbowBadge.background)

        // 24. sweep.showElbowBar (tested on LCARS split-frame where elbow bar chrome is active)
        val lcarsLayout = LayoutPacks.LCARS
        val lcarsScheme = buildLinkpointColorScheme(palette, lcarsLayout)
        val lcarsBase = lcarsLayout.desktopAdaptation
        val lcarsBaseFloater = LookResolver.resolveFloaterChrome(
            layout = lcarsLayout,
            colorScheme = lcarsScheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = lcarsBase,
        )
        val mutatedShowElbowBar = LookResolver.resolveFloaterChrome(
            layout = lcarsLayout,
            colorScheme = lcarsScheme,
            isActive = true,
            isShaded = false,
            desktopAdaptation = lcarsBase.copy(sweep = lcarsBase.sweep.copy(showElbowBar = false)),
        )
        assertTrue(lcarsBaseFloater.showElbowBar)
        assertTrue(lcarsBaseFloater.elbowBadge.visible)
        assertFalse(mutatedShowElbowBar.showElbowBar)
        assertFalse(mutatedShowElbowBar.elbowBadge.visible)
        assertNotEquals(lcarsBaseFloater.showElbowBar, mutatedShowElbowBar.showElbowBar)
        assertNotEquals(lcarsBaseFloater.elbowBadge.visible, mutatedShowElbowBar.elbowBadge.visible)
        assertFalse(baseFloater.showElbowBar)
        assertFalse(baseFloater.elbowBadge.visible)
    }

    @Test
    fun all64CanonicalPalettesMaintainWcagAaContrastAndMinTargetsAcrossDesktopChrome() {
        val sampleLayouts = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.WIN95,
            LayoutPacks.LCARS,
            LayoutPacks.TERMINAL,
            LayoutPacks.PRESS,
        )
        for (palette in Palettes.ALL) {
            val adaptation = requireNotNull(palette.desktopAdaptation) {
                "Palette '${palette.key}' must provide desktopAdaptation"
            }
            val menuChrome = LookResolver.resolveDesktopMenuBarChrome(adaptation)
            val taskbarChrome = LookResolver.resolveDesktopTaskbarChrome(adaptation)
            assertTrue("${palette.key} menuBar height >= 48dp", menuChrome.height >= 48.dp)
            assertTrue("${palette.key} taskbar height >= 48dp", taskbarChrome.height >= 48.dp)

            for (layout in sampleLayouts) {
                val scheme = buildLinkpointColorScheme(palette, layout)
                for (isActive in listOf(true, false)) {
                    val chrome = LookResolver.resolveFloaterChrome(
                        layout = layout,
                        colorScheme = scheme,
                        isActive = isActive,
                        isShaded = false,
                        desktopAdaptation = adaptation,
                    )
                    val tag = "${palette.key}/${layout.key} active=$isActive"
                    assertTrue("$tag titleBarHeight >= 24dp", chrome.titleBarHeight >= 24.dp)
                    assertTrue("$tag actionButtonSize >= 24dp", chrome.actionButtonSize >= 24.dp)
                    assertContrast(
                        "$tag titleBar text",
                        chrome.titleBarForeground,
                        chrome.titleBarBackground,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    assertContrast(
                        "$tag headerAccentRuleColor",
                        chrome.headerAccentRuleColor,
                        chrome.titleBarBackground,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    if (chrome.elbowBadge.visible) {
                        assertContrast(
                            "$tag elbowBadge text",
                            chrome.elbowBadge.foreground,
                            chrome.elbowBadge.background,
                            ColorContrast.WCAG_AA_TEXT,
                        )
                    }
                    if (layout.shadowPolicy == ShadowPolicy.BEVEL) {
                        assertNull("$tag BEVEL must omit flat border", chrome.border)
                        assertEquals("$tag BEVEL must use RectangleShape", RectangleShape, chrome.shape)
                    }
                }
            }
        }
    }

    @Test
    fun isSharpBevelResolvedLook_matchesSharpBevelPacksAndSuppressesDropdownShadowElevation() {
        val win95Palette = Palettes.byKey("win95_classic")
        val win95Adaptation = requireNotNull(win95Palette.desktopAdaptation)

        fun resolveLook(pack: LayoutPack): ResolvedLook {
            val cs = buildLinkpointColorScheme(win95Palette, pack)
            val extra = buildLinkpointExtraColors(win95Palette, pack, cs)
            return LookResolver.resolve(pack, cs, extra, win95Palette.effects, win95Adaptation)
        }

        assertTrue("WIN95 ResolvedLook must be sharp bevel", LookResolver.isSharpBevel(resolveLook(LayoutPacks.WIN95)))
        assertTrue("WINAMP ResolvedLook must be sharp bevel", LookResolver.isSharpBevel(resolveLook(LayoutPacks.WINAMP)))
        assertFalse("SKEUOMORPH ResolvedLook must not be sharp bevel", LookResolver.isSharpBevel(resolveLook(LayoutPacks.SKEUOMORPH)))
        assertFalse("POLISHED ResolvedLook must not be sharp bevel", LookResolver.isSharpBevel(resolveLook(LayoutPacks.POLISHED)))
        assertFalse("BRUTALIST ResolvedLook must not be sharp bevel", LookResolver.isSharpBevel(resolveLook(LayoutPacks.BRUTALIST)))
        assertFalse("FRUTIGER_AERO ResolvedLook must not be sharp bevel", LookResolver.isSharpBevel(resolveLook(LayoutPacks.FRUTIGER_AERO)))

        val roundedAdaptation = LayoutPacks.POLISHED.desktopAdaptation
        val sharpChrome = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = roundedAdaptation,
            isSharpBevel = true,
        )
        assertEquals(
            "Sharp bevel desktop dropdown must use RectangleShape",
            RectangleShape,
            sharpChrome.dropdownShape,
        )
        assertEquals(
            "Sharp bevel desktop dropdown must suppress blurred shadow elevation to 0.dp",
            0.dp,
            sharpChrome.dropdownShadowElevation,
        )

        val win95Chrome = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = win95Adaptation,
            isSharpBevel = true,
        )
        assertEquals(
            "Win95 sharp bevel desktop dropdown must use RectangleShape",
            RectangleShape,
            win95Chrome.dropdownShape,
        )
        assertEquals(
            "Win95 sharp bevel desktop dropdown must suppress shadow elevation to 0.dp",
            0.dp,
            win95Chrome.dropdownShadowElevation,
        )

        val roundedChrome = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = roundedAdaptation,
            isSharpBevel = false,
        )
        assertTrue(
            "Non-sharp-bevel desktop dropdown must retain RoundedCornerShape when dropdownRadius > 0",
            roundedChrome.dropdownShape is RoundedCornerShape,
        )
        assertTrue(
            "Non-sharp-bevel desktop dropdown must retain non-zero shadow elevation when dropdownShadow is enabled",
            roundedChrome.dropdownShadowElevation > 0.dp,
        )

        val flatOverlayChrome = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = roundedAdaptation,
            isSharpBevel = false,
            flatOverlayChrome = true,
        )
        assertEquals(
            "Flat overlay desktop dropdown must suppress dropdownShadow to DesktopShadowSpec.NONE",
            DesktopShadowSpec.NONE,
            flatOverlayChrome.dropdownShadow,
        )
        assertEquals(
            "Flat overlay desktop dropdown must suppress shadow elevation to 0.dp",
            0.dp,
            flatOverlayChrome.dropdownShadowElevation,
        )

        val swissMenuChrome = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = LayoutPacks.SWISS.desktopAdaptation,
            isSharpBevel = false,
            flatOverlayChrome = resolveLook(LayoutPacks.SWISS).flatOverlayChrome,
        )
        assertEquals(
            "Swiss Grid desktop dropdown must resolve DesktopShadowSpec.NONE",
            DesktopShadowSpec.NONE,
            swissMenuChrome.dropdownShadow,
        )
        assertEquals(
            "Swiss Grid desktop dropdown must resolve 0.dp shadow elevation",
            0.dp,
            swissMenuChrome.dropdownShadowElevation,
        )
    }

    @Test
    fun cyberpunkDesktopAdaptationTokensAndRegistryRegistration() {
        val adaptation = LayoutPacks.CYBERPUNK.desktopAdaptation
        assertNotEquals(
            "CYBERPUNK must override DEFAULT_DESKTOP_ADAPTATION",
            DesktopAdaptation.DEFAULT,
            adaptation,
        )
        assertEquals(DesktopCornerStyle.SHARP, adaptation.windowChrome.cornerStyle)
        assertEquals(DesktopHeaderStyle.GEOMETRIC_STEPPED, adaptation.windowChrome.headerStyle)
        assertEquals(26.dp, adaptation.windowChrome.titleBarHeight)
        assertEquals(0.dp, adaptation.windowChrome.panelRadius)
        assertEquals(0.dp, adaptation.windowChrome.controlRadius)
        assertEquals(28.dp, adaptation.menuBar.height)
        assertEquals(DesktopTextTransform.UPPERCASE, adaptation.menuBar.textTransform)
        assertEquals(0.dp, adaptation.menuBar.dropdownRadius)
        assertEquals(40.dp, adaptation.taskbar.height)
        assertEquals(0.dp, adaptation.taskbar.buttonRadius)
        assertEquals(0.dp, adaptation.taskbar.quickChatBorderRadius)
        assertEquals(0.dp, adaptation.cameraHud.panelRadius)
        assertEquals(0.dp, adaptation.cameraHud.buttonRadius)

        val registered = LayoutPacks.ALL.first { it.key == LayoutPacks.CYBERPUNK.key }
        assertEquals(
            "LayoutPacks.ALL must register overridden CYBERPUNK pack",
            LayoutPacks.CYBERPUNK,
            registered,
        )
        assertEquals(
            "LayoutPacks.byKey must return overridden CYBERPUNK pack",
            LayoutPacks.CYBERPUNK,
            LayoutPacks.byKey("cyberpunk"),
        )

        val vaporwave = Palettes.byKey("vaporwave")
        val cs = buildLinkpointColorScheme(vaporwave, LayoutPacks.CYBERPUNK)
        val extra = buildLinkpointExtraColors(vaporwave, LayoutPacks.CYBERPUNK, cs)
        val resolved = LookResolver.resolve(
            LayoutPacks.CYBERPUNK,
            cs,
            extra,
            vaporwave.effects,
            vaporwave.desktopAdaptation,
        )
        assertEquals(
            "LookResolver.resolve must apply CYBERPUNK_DESKTOP_ADAPTATION over palette default",
            adaptation,
            resolved.desktopAdaptation,
        )
    }

    @Test
    fun resolveDesktopCornerShapeAndChromeResolversSupportChamferWithSharpPrecedence() {
        // Sharp precedence: forceSharp and non-positive radii always collapse to RectangleShape
        assertEquals(
            RectangleShape,
            LookResolver.resolveDesktopCornerShape(radius = 6.dp, forceSharp = true, isChamfer = true),
        )
        assertEquals(
            RectangleShape,
            LookResolver.resolveDesktopCornerShape(
                radius = 6.dp,
                forceSharp = true,
                chamferMode = ChamferMode.ASYMMETRIC_TWO_CORNER,
            ),
        )
        assertEquals(
            RectangleShape,
            LookResolver.resolveDesktopCornerShape(radius = 0.dp, forceSharp = false, isChamfer = true),
        )
        assertEquals(
            RectangleShape,
            LookResolver.resolveDesktopCornerShape(
                radius = 0.dp,
                forceSharp = false,
                chamferMode = ChamferMode.ASYMMETRIC_TWO_CORNER,
            ),
        )
        assertEquals(
            RectangleShape,
            LookResolver.resolveDesktopCornerShape(radius = (-2).dp, forceSharp = false, isChamfer = true),
        )
        // Legacy isChamfer = true without explicit chamferMode falls back to symmetric CutCornerShape
        assertEquals(
            CutCornerShape(6.dp),
            LookResolver.resolveDesktopCornerShape(radius = 6.dp, forceSharp = false, isChamfer = true),
        )
        // Typed ChamferMode resolves asymmetric vs symmetric vs rounded shapes
        assertEquals(
            cyberpunkChamferShape(6.dp),
            LookResolver.resolveDesktopCornerShape(
                radius = 6.dp,
                forceSharp = false,
                chamferMode = ChamferMode.ASYMMETRIC_TWO_CORNER,
            ),
        )
        assertEquals(
            CutCornerShape(6.dp),
            LookResolver.resolveDesktopCornerShape(
                radius = 6.dp,
                forceSharp = false,
                chamferMode = ChamferMode.SYMMETRIC_FOUR_CORNER,
            ),
        )
        // Default / non-chamfer resolves RoundedCornerShape
        assertEquals(
            RoundedCornerShape(6.dp),
            LookResolver.resolveDesktopCornerShape(radius = 6.dp, forceSharp = false, isChamfer = false),
        )

        // Both CardStyle.CHAMFER packs dispatch on chamferMode across menu bar, taskbar, and camera HUD
        for (pack in listOf(LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE)) {
            assertEquals(CardStyle.CHAMFER, pack.look.card)
            val menu = LookResolver.resolveDesktopMenuBarChrome(
                pack.desktopAdaptation,
                isSharpBevel = false,
                isChamfer = true,
                chamferMode = pack.chamferMode,
            )
            val taskbar = LookResolver.resolveDesktopTaskbarChrome(
                pack.desktopAdaptation,
                isSharpBevel = false,
                isChamfer = true,
                chamferMode = pack.chamferMode,
            )
            val hud = LookResolver.resolveDesktopCameraHudChrome(
                pack.desktopAdaptation,
                isSharpBevel = false,
                isChamfer = true,
                chamferMode = pack.chamferMode,
            )
            val expectedShape = { radius: androidx.compose.ui.unit.Dp ->
                when {
                    radius <= 0.dp -> RectangleShape
                    pack == LayoutPacks.CYBERPUNK -> cyberpunkChamferShape(radius)
                    else -> CutCornerShape(radius)
                }
            }

            assertEquals("${pack.key} menu controlShape", expectedShape(pack.desktopAdaptation.windowChrome.controlRadius), menu.controlShape)
            assertEquals("${pack.key} menu dropdownShape", expectedShape(pack.desktopAdaptation.menuBar.dropdownRadius), menu.dropdownShape)
            assertEquals("${pack.key} taskbar buttonShape", expectedShape(pack.desktopAdaptation.taskbar.buttonRadius), taskbar.buttonShape)
            assertEquals("${pack.key} taskbar quickChatShape", expectedShape(pack.desktopAdaptation.taskbar.quickChatBorderRadius), taskbar.quickChatShape)
            assertEquals("${pack.key} hud panelShape", expectedShape(pack.desktopAdaptation.cameraHud.panelRadius), hud.panelShape)
            assertEquals("${pack.key} hud buttonShape", expectedShape(pack.desktopAdaptation.cameraHud.buttonRadius), hud.buttonShape)
        }

        // Sharp bevel packs retain RectangleShape even if isChamfer were ever true
        val win95Menu = LookResolver.resolveDesktopMenuBarChrome(
            LayoutPacks.WIN95.desktopAdaptation,
            isSharpBevel = true,
            isChamfer = true,
        )
        val win95Taskbar = LookResolver.resolveDesktopTaskbarChrome(
            LayoutPacks.WIN95.desktopAdaptation,
            isSharpBevel = true,
            isChamfer = true,
        )
        val win95Hud = LookResolver.resolveDesktopCameraHudChrome(
            LayoutPacks.WIN95.desktopAdaptation,
            isSharpBevel = true,
            isChamfer = true,
        )
        assertEquals(RectangleShape, win95Menu.controlShape)
        assertEquals(RectangleShape, win95Menu.dropdownShape)
        assertEquals(RectangleShape, win95Taskbar.buttonShape)
        assertEquals(RectangleShape, win95Taskbar.quickChatShape)
        assertEquals(RectangleShape, win95Hud.panelShape)
        assertEquals(RectangleShape, win95Hud.buttonShape)

        // Non-chamfer rounded/pill packs retain RoundedCornerShape
        for (pack in listOf(LayoutPacks.POLISHED, LayoutPacks.M3_EXPRESSIVE, LayoutPacks.LCARS, LayoutPacks.LIQUID_GLASS)) {
            val menu = LookResolver.resolveDesktopMenuBarChrome(pack.desktopAdaptation, isSharpBevel = false, isChamfer = false)
            val taskbar = LookResolver.resolveDesktopTaskbarChrome(pack.desktopAdaptation, isSharpBevel = false, isChamfer = false)
            val hud = LookResolver.resolveDesktopCameraHudChrome(pack.desktopAdaptation, isSharpBevel = false, isChamfer = false)

            assertTrue("${pack.key} menu dropdownShape must be RoundedCornerShape", menu.dropdownShape is RoundedCornerShape)
            assertTrue("${pack.key} taskbar buttonShape must be RoundedCornerShape", taskbar.buttonShape is RoundedCornerShape)
            assertTrue("${pack.key} hud panelShape must be RoundedCornerShape", hud.panelShape is RoundedCornerShape)
            assertTrue("${pack.key} hud buttonShape must be RoundedCornerShape", hud.buttonShape is RoundedCornerShape)
        }
    }

    @Test
    fun resolveDesktopCornerShapeAndDesktopChromeResolvers_supportChamferWithSharpPrecedence() {
        // Direct precedence checks on resolveDesktopCornerShape
        assertEquals(
            "isChamfer = true with positive radius must return CutCornerShape",
            CutCornerShape(6.dp),
            LookResolver.resolveDesktopCornerShape(6.dp, forceSharp = false, isChamfer = true),
        )
        assertEquals(
            "forceSharp = true must take precedence over isChamfer = true",
            RectangleShape,
            LookResolver.resolveDesktopCornerShape(6.dp, forceSharp = true, isChamfer = true),
        )
        assertEquals(
            "radius <= 0.dp must collapse to RectangleShape even when isChamfer = true",
            RectangleShape,
            LookResolver.resolveDesktopCornerShape(0.dp, forceSharp = false, isChamfer = true),
        )
        assertEquals(
            "Default isChamfer = false must preserve RoundedCornerShape",
            RoundedCornerShape(6.dp),
            LookResolver.resolveDesktopCornerShape(6.dp),
        )

        // LayoutPacks.STARGATE: CardStyle.CHAMFER with STARGATE_DESKTOP_ADAPTATION (6.dp panels/dropdowns, 4.dp controls/buttons)
        val stargate = LayoutPacks.STARGATE
        assertEquals(CardStyle.CHAMFER, stargate.look.card)
        val stargateMenu = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = stargate.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(stargate),
            isChamfer = stargate.look.card == CardStyle.CHAMFER,
        )
        assertEquals(CutCornerShape(4.dp), stargateMenu.controlShape)
        assertEquals(CutCornerShape(6.dp), stargateMenu.dropdownShape)

        val stargateTaskbar = LookResolver.resolveDesktopTaskbarChrome(
            desktopAdaptation = stargate.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(stargate),
            isChamfer = stargate.look.card == CardStyle.CHAMFER,
        )
        assertEquals(CutCornerShape(4.dp), stargateTaskbar.buttonShape)
        assertEquals(CutCornerShape(4.dp), stargateTaskbar.quickChatShape)

        val stargateHud = LookResolver.resolveDesktopCameraHudChrome(
            desktopAdaptation = stargate.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(stargate),
            isChamfer = stargate.look.card == CardStyle.CHAMFER,
        )
        assertEquals(CutCornerShape(6.dp), stargateHud.panelShape)
        assertEquals(CutCornerShape(4.dp), stargateHud.buttonShape)

        // CanonicalLayoutPacks.CYBERPUNK: CardStyle.CHAMFER with canonical schema v7 CYBERPUNK desktopAdaptation (0.dp sharp radii)
        val cyberpunk = CanonicalLayoutPacks.CYBERPUNK
        assertEquals(CardStyle.CHAMFER, cyberpunk.look.card)
        assertEquals(ChamferMode.ASYMMETRIC_TWO_CORNER, cyberpunk.chamferMode)
        val cyberpunkMenu = LookResolver.resolveDesktopMenuBarChrome(
            desktopAdaptation = cyberpunk.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(cyberpunk),
            isChamfer = cyberpunk.look.card == CardStyle.CHAMFER,
            chamferMode = cyberpunk.chamferMode,
        )
        assertEquals(RectangleShape, cyberpunkMenu.controlShape)
        assertEquals(RectangleShape, cyberpunkMenu.dropdownShape)

        val cyberpunkTaskbar = LookResolver.resolveDesktopTaskbarChrome(
            desktopAdaptation = cyberpunk.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(cyberpunk),
            isChamfer = cyberpunk.look.card == CardStyle.CHAMFER,
            chamferMode = cyberpunk.chamferMode,
        )
        assertEquals(RectangleShape, cyberpunkTaskbar.buttonShape)
        assertEquals(RectangleShape, cyberpunkTaskbar.quickChatShape)

        val cyberpunkHud = LookResolver.resolveDesktopCameraHudChrome(
            desktopAdaptation = cyberpunk.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(cyberpunk),
            isChamfer = cyberpunk.look.card == CardStyle.CHAMFER,
            chamferMode = cyberpunk.chamferMode,
        )
        assertEquals(RectangleShape, cyberpunkHud.panelShape)
        assertEquals(RectangleShape, cyberpunkHud.buttonShape)

        // Sharp bevel packs (WIN95, WINAMP) stay RectangleShape
        listOf(LayoutPacks.WIN95, LayoutPacks.WINAMP).forEach { sharpPack ->
            val isSharp = LookResolver.isSharpBevel(sharpPack)
            assertTrue("${sharpPack.key} must be sharp bevel", isSharp)
            val menu = LookResolver.resolveDesktopMenuBarChrome(
                desktopAdaptation = sharpPack.desktopAdaptation,
                isSharpBevel = isSharp,
                isChamfer = sharpPack.look.card == CardStyle.CHAMFER,
            )
            val taskbar = LookResolver.resolveDesktopTaskbarChrome(
                desktopAdaptation = sharpPack.desktopAdaptation,
                isSharpBevel = isSharp,
                isChamfer = sharpPack.look.card == CardStyle.CHAMFER,
            )
            val hud = LookResolver.resolveDesktopCameraHudChrome(
                desktopAdaptation = sharpPack.desktopAdaptation,
                isSharpBevel = isSharp,
                isChamfer = sharpPack.look.card == CardStyle.CHAMFER,
            )
            assertEquals("${sharpPack.key} controlShape", RectangleShape, menu.controlShape)
            assertEquals("${sharpPack.key} dropdownShape", RectangleShape, menu.dropdownShape)
            assertEquals("${sharpPack.key} buttonShape", RectangleShape, taskbar.buttonShape)
            assertEquals("${sharpPack.key} quickChatShape", RectangleShape, taskbar.quickChatShape)
            assertEquals("${sharpPack.key} hud panelShape", RectangleShape, hud.panelShape)
            assertEquals("${sharpPack.key} hud buttonShape", RectangleShape, hud.buttonShape)
            assertEquals("${sharpPack.key} hud shadowElevation", 0.dp, hud.shadowElevation)
        }

        // Rounded packs (POLISHED, MAC_AQUA, LCARS, SKEUOMORPH) stay RoundedCornerShape
        listOf(LayoutPacks.POLISHED, LayoutPacks.MAC_AQUA, LayoutPacks.LCARS, LayoutPacks.SKEUOMORPH).forEach { roundedPack ->
            val isSharp = LookResolver.isSharpBevel(roundedPack)
            assertFalse("${roundedPack.key} must not be sharp bevel", isSharp)
            val menu = LookResolver.resolveDesktopMenuBarChrome(
                desktopAdaptation = roundedPack.desktopAdaptation,
                isSharpBevel = isSharp,
                isChamfer = roundedPack.look.card == CardStyle.CHAMFER,
            )
            val taskbar = LookResolver.resolveDesktopTaskbarChrome(
                desktopAdaptation = roundedPack.desktopAdaptation,
                isSharpBevel = isSharp,
                isChamfer = roundedPack.look.card == CardStyle.CHAMFER,
            )
            val hud = LookResolver.resolveDesktopCameraHudChrome(
                desktopAdaptation = roundedPack.desktopAdaptation,
                isSharpBevel = isSharp,
                isChamfer = roundedPack.look.card == CardStyle.CHAMFER,
            )
            assertTrue("${roundedPack.key} controlShape", menu.controlShape is RoundedCornerShape)
            assertTrue("${roundedPack.key} dropdownShape", menu.dropdownShape is RoundedCornerShape)
            assertTrue("${roundedPack.key} buttonShape", taskbar.buttonShape is RoundedCornerShape)
            assertTrue("${roundedPack.key} quickChatShape", taskbar.quickChatShape is RoundedCornerShape)
            assertTrue("${roundedPack.key} hud panelShape", hud.panelShape is RoundedCornerShape)
            assertTrue("${roundedPack.key} hud buttonShape", hud.buttonShape is RoundedCornerShape)
        }

        // Explicit Skeuomorph Camera HUD token verification (10.dp panel, 8.dp button, positive shadow)
        val skeuoHud = LookResolver.resolveDesktopCameraHudChrome(
            desktopAdaptation = LayoutPacks.SKEUOMORPH.desktopAdaptation,
            isSharpBevel = LookResolver.isSharpBevel(LayoutPacks.SKEUOMORPH),
            isChamfer = LayoutPacks.SKEUOMORPH.look.card == CardStyle.CHAMFER,
        )
        assertEquals(RoundedCornerShape(10.dp), skeuoHud.panelShape)
        assertEquals(RoundedCornerShape(8.dp), skeuoHud.buttonShape)
        assertTrue("SKEUOMORPH hud shadowElevation must be positive", skeuoHud.shadowElevation > 0.dp)
    }

    @Test
    fun m3ExpressiveDesktopAdaptation_preventsPaletteChromeHijackingAndUsesBorderlessTonalChrome() {
        val m3 = LayoutPacks.M3_EXPRESSIVE
        assertEquals(
            "LayoutPacks.ALL must expose the adapted M3_EXPRESSIVE pack",
            m3,
            LayoutPacks.byKey(LayoutPacks.M3_EXPRESSIVE.key),
        )
        assertNotEquals(
            "M3_EXPRESSIVE must define a dedicated DesktopAdaptation instead of DEFAULT",
            DesktopAdaptation.DEFAULT,
            m3.desktopAdaptation,
        )
        assertEquals(24.dp, m3.desktopAdaptation.windowChrome.panelRadius)
        assertEquals(12.dp, m3.desktopAdaptation.windowChrome.controlRadius)
        assertEquals(0.dp, m3.desktopAdaptation.windowChrome.borderWidth)
        assertEquals(DesktopTextTransform.NONE, m3.desktopAdaptation.menuBar.textTransform)
        assertEquals(0.0f, m3.desktopAdaptation.menuBar.letterSpacingEm, 0.0001f)
        assertEquals(16.dp, m3.desktopAdaptation.menuBar.dropdownRadius)
        assertEquals(16.dp, m3.desktopAdaptation.taskbar.buttonRadius)
        assertEquals(16.dp, m3.desktopAdaptation.taskbar.quickChatBorderRadius)
        assertEquals(20.dp, m3.desktopAdaptation.cameraHud.panelRadius)
        assertEquals(12.dp, m3.desktopAdaptation.cameraHud.buttonRadius)
        assertFalse(m3.desktopAdaptation.sweep.showElbowBar)

        val lcarsPalette = Palettes.byKey("lcars_tng")
        val lcarsCs = buildLinkpointColorScheme(lcarsPalette, m3)
        val lcarsExtra = buildLinkpointExtraColors(lcarsPalette, m3, lcarsCs)
        val lcarsLook = LookResolver.resolve(
            layout = m3,
            colorScheme = lcarsCs,
            extra = lcarsExtra,
            paletteEffects = lcarsPalette.effects,
            paletteDesktopAdaptation = lcarsPalette.desktopAdaptation,
        )
        assertEquals(m3.desktopAdaptation, lcarsLook.desktopAdaptation)
        for (isActive in listOf(true, false)) {
            for (isShaded in listOf(true, false)) {
                val chrome = lcarsLook.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                assertFalse("M3_EXPRESSIVE + lcars_tng must not switch to LCARS sweep desk", chrome.isSweepDesk)
                assertFalse("M3_EXPRESSIVE + lcars_tng must not show elbow bar", chrome.showElbowBar)
                assertEquals(lcarsCs.surfaceContainerHigh, chrome.windowSurface)
                assertNull("M3_EXPRESSIVE + lcars_tng floater must be borderless", chrome.border)
                assertEquals(0.dp, chrome.borderWidth)
                assertEquals(0.dp, chrome.actionButtonBorderWidth)
            }
        }

        // Every palette paired with M3_EXPRESSIVE keeps M3_EXPRESSIVE's DesktopAdaptation
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, m3)
            val extra = buildLinkpointExtraColors(palette, m3, cs)
            val look = LookResolver.resolve(
                layout = m3,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            val structuralAdaptation = look.desktopAdaptation.copy(
                windowChrome = look.desktopAdaptation.windowChrome.copy(shadow = m3.desktopAdaptation.windowChrome.shadow),
                menuBar = look.desktopAdaptation.menuBar.copy(dropdownShadow = m3.desktopAdaptation.menuBar.dropdownShadow),
                cameraHud = look.desktopAdaptation.cameraHud.copy(shadow = m3.desktopAdaptation.cameraHud.shadow),
            )
            assertEquals(
                "Palette ${palette.key} must not hijack M3_EXPRESSIVE desktopAdaptation",
                m3.desktopAdaptation,
                structuralAdaptation,
            )
            val chrome = look.resolveFloaterChrome(isActive = true, isShaded = false)
            assertFalse("Palette ${palette.key} must not enable sweep desk on M3_EXPRESSIVE", chrome.isSweepDesk)
            assertEquals(cs.surfaceContainerHigh, chrome.windowSurface)
            assertNull("Palette ${palette.key} must keep M3_EXPRESSIVE floater borderless", chrome.border)
            assertEquals(0.dp, chrome.actionButtonBorderWidth)
        }
    }

    @Test
    fun orbitalDesktopAdaptation_preventsPaletteChromeHijackingAndPreservesFrostedCapsuleChrome() {
        val orbital = LayoutPacks.ORBITAL
        assertEquals(
            "LayoutPacks.ALL must expose the adapted ORBITAL pack",
            orbital,
            LayoutPacks.byKey(LayoutPacks.ORBITAL.key),
        )
        assertNotEquals(
            "ORBITAL must define a dedicated DesktopAdaptation instead of DEFAULT",
            DesktopAdaptation.DEFAULT,
            orbital.desktopAdaptation,
        )
        assertEquals(28.dp, orbital.desktopAdaptation.windowChrome.titleBarHeight)
        assertEquals(DesktopHeaderStyle.GLASS, orbital.desktopAdaptation.windowChrome.headerStyle)
        assertEquals(DesktopCornerStyle.PILL, orbital.desktopAdaptation.windowChrome.cornerStyle)
        assertEquals(26.dp, orbital.desktopAdaptation.windowChrome.panelRadius)
        assertEquals(999.dp, orbital.desktopAdaptation.windowChrome.controlRadius)
        assertEquals(1.dp, orbital.desktopAdaptation.windowChrome.borderWidth)
        assertTrue(orbital.desktopAdaptation.windowChrome.shadow.enabled)
        assertEquals(32.dp, orbital.desktopAdaptation.menuBar.height)
        assertEquals(11.sp, orbital.desktopAdaptation.menuBar.fontSize)
        assertEquals(0.06f, orbital.desktopAdaptation.menuBar.letterSpacingEm, 0.0001f)
        assertEquals(DesktopTextTransform.UPPERCASE, orbital.desktopAdaptation.menuBar.textTransform)
        assertEquals(20.dp, orbital.desktopAdaptation.menuBar.dropdownRadius)
        assertTrue(orbital.desktopAdaptation.menuBar.dropdownShadow.enabled)
        assertEquals(40.dp, orbital.desktopAdaptation.taskbar.height)
        assertEquals(999.dp, orbital.desktopAdaptation.taskbar.buttonRadius)
        assertEquals(DesktopDockAlignment.LEFT, orbital.desktopAdaptation.taskbar.dockAlignment)
        assertEquals(999.dp, orbital.desktopAdaptation.taskbar.quickChatBorderRadius)
        assertEquals(20.dp, orbital.desktopAdaptation.cameraHud.panelRadius)
        assertEquals(999.dp, orbital.desktopAdaptation.cameraHud.buttonRadius)
        assertTrue(orbital.desktopAdaptation.cameraHud.shadow.enabled)
        assertFalse(orbital.desktopAdaptation.sweep.showElbowBar)

        // Every canonical palette paired with ORBITAL keeps ORBITAL's frosted capsule DesktopAdaptation
        assertEquals(64, Palettes.ALL.size)
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, orbital)
            val extra = buildLinkpointExtraColors(palette, orbital, cs)
            val look = LookResolver.resolve(
                layout = orbital,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            assertEquals(
                "Palette ${palette.key} must not hijack ORBITAL desktopAdaptation",
                orbital.desktopAdaptation,
                look.desktopAdaptation,
            )

            val menuChrome = LookResolver.resolveDesktopMenuBarChrome(look.desktopAdaptation)
            assertEquals(
                "Palette ${palette.key} menu controlShape must stay pill (999.dp)",
                RoundedCornerShape(999.dp),
                menuChrome.controlShape,
            )
            assertEquals(
                "Palette ${palette.key} menu dropdownShape must stay 20.dp capsule",
                RoundedCornerShape(20.dp),
                menuChrome.dropdownShape,
            )
            assertTrue(
                "Palette ${palette.key} menu dropdownShadowElevation must be positive",
                menuChrome.dropdownShadowElevation > 0.dp,
            )

            val taskbarChrome = LookResolver.resolveDesktopTaskbarChrome(look.desktopAdaptation)
            assertEquals(
                "Palette ${palette.key} taskbar buttonShape must stay pill (999.dp)",
                RoundedCornerShape(999.dp),
                taskbarChrome.buttonShape,
            )
            assertEquals(
                "Palette ${palette.key} taskbar quickChatShape must stay pill (999.dp)",
                RoundedCornerShape(999.dp),
                taskbarChrome.quickChatShape,
            )

            val hudChrome = LookResolver.resolveDesktopCameraHudChrome(
                desktopAdaptation = look.desktopAdaptation,
                isSharpBevel = LookResolver.isSharpBevel(orbital),
                flatOverlayChrome = look.flatOverlayChrome,
                isChamfer = look.look.card == CardStyle.CHAMFER,
            )
            assertEquals(
                "Palette ${palette.key} cameraHud panelShape must stay 20.dp capsule",
                RoundedCornerShape(20.dp),
                hudChrome.panelShape,
            )
            assertEquals(
                "Palette ${palette.key} cameraHud buttonShape must stay pill (999.dp)",
                RoundedCornerShape(999.dp),
                hudChrome.buttonShape,
            )
            assertTrue(
                "Palette ${palette.key} cameraHud shadowElevation must be positive",
                hudChrome.shadowElevation > 0.dp,
            )

            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val chrome = look.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                    val label = "ORBITAL + ${palette.key} (active=$isActive, shaded=$isShaded)"
                    assertTrue("$label must preserve glass chrome", chrome.isGlassChrome)
                    assertFalse("$label must not enable sweep desk", chrome.isSweepDesk)
                    assertFalse("$label must not enable geometric stepped chrome", chrome.isGeometricStepped)
                    assertFalse("$label must not show elbow bar", chrome.showElbowBar)
                    val expectedRadius = if (isShaded) 14.dp else 26.dp
                    assertEquals(
                        "$label must preserve capsule corner radius $expectedRadius",
                        RoundedCornerShape(expectedRadius),
                        chrome.shape,
                    )
                }
            }
        }
    }

    @Test
    fun polishedDesktopAdaptation_preventsPaletteChromeHijackingAndPreservesSoftGlassChrome() {
        val polished = LayoutPacks.POLISHED
        assertEquals(
            "LayoutPacks.ALL must expose the adapted POLISHED pack",
            polished,
            LayoutPacks.byKey(LayoutPacks.POLISHED.key),
        )
        assertNotEquals(
            "POLISHED must define a dedicated DesktopAdaptation instead of DEFAULT",
            DesktopAdaptation.DEFAULT,
            polished.desktopAdaptation,
        )
        assertFalse(
            "POLISHED must stay distinct from full-capsule ORBITAL and LIQUID_GLASS floaters",
            LookResolver.usesFrostedCapsuleFloaterCorners(polished),
        )
        assertEquals(28.dp, polished.desktopAdaptation.windowChrome.titleBarHeight)
        assertEquals(DesktopHeaderStyle.GLASS, polished.desktopAdaptation.windowChrome.headerStyle)
        assertEquals(DesktopCornerStyle.ROUNDED, polished.desktopAdaptation.windowChrome.cornerStyle)
        assertEquals(16.dp, polished.desktopAdaptation.windowChrome.panelRadius)
        assertEquals(10.dp, polished.desktopAdaptation.windowChrome.controlRadius)
        assertEquals(1.dp, polished.desktopAdaptation.windowChrome.borderWidth)
        assertTrue(polished.desktopAdaptation.windowChrome.shadow.enabled)
        assertEquals(0.dp, polished.desktopAdaptation.windowChrome.shadow.offsetX)
        assertEquals(12.dp, polished.desktopAdaptation.windowChrome.shadow.offsetY)
        assertEquals(28.dp, polished.desktopAdaptation.windowChrome.shadow.blurRadius)
        assertEquals(Color(0x2E000000), polished.desktopAdaptation.windowChrome.shadow.color)
        assertEquals(32.dp, polished.desktopAdaptation.menuBar.height)
        assertEquals(11.sp, polished.desktopAdaptation.menuBar.fontSize)
        assertEquals(0.02f, polished.desktopAdaptation.menuBar.letterSpacingEm, 0.0001f)
        assertEquals(DesktopTextTransform.NONE, polished.desktopAdaptation.menuBar.textTransform)
        assertEquals(16.dp, polished.desktopAdaptation.menuBar.dropdownRadius)
        assertTrue(polished.desktopAdaptation.menuBar.dropdownShadow.enabled)
        assertEquals(0.dp, polished.desktopAdaptation.menuBar.dropdownShadow.offsetX)
        assertEquals(10.dp, polished.desktopAdaptation.menuBar.dropdownShadow.offsetY)
        assertEquals(24.dp, polished.desktopAdaptation.menuBar.dropdownShadow.blurRadius)
        assertEquals(Color(0x2E000000), polished.desktopAdaptation.menuBar.dropdownShadow.color)
        assertEquals(40.dp, polished.desktopAdaptation.taskbar.height)
        assertEquals(12.dp, polished.desktopAdaptation.taskbar.buttonRadius)
        assertEquals(DesktopDockAlignment.LEFT, polished.desktopAdaptation.taskbar.dockAlignment)
        assertEquals(12.dp, polished.desktopAdaptation.taskbar.quickChatBorderRadius)
        assertEquals(16.dp, polished.desktopAdaptation.cameraHud.panelRadius)
        assertEquals(10.dp, polished.desktopAdaptation.cameraHud.buttonRadius)
        assertTrue(polished.desktopAdaptation.cameraHud.shadow.enabled)
        assertEquals(0.dp, polished.desktopAdaptation.cameraHud.shadow.offsetX)
        assertEquals(8.dp, polished.desktopAdaptation.cameraHud.shadow.offsetY)
        assertEquals(20.dp, polished.desktopAdaptation.cameraHud.shadow.blurRadius)
        assertEquals(Color(0x26000000), polished.desktopAdaptation.cameraHud.shadow.color)
        assertFalse(polished.desktopAdaptation.sweep.showElbowBar)

        // Every canonical palette paired with POLISHED keeps POLISHED's soft-glass DesktopAdaptation
        assertEquals(64, Palettes.ALL.size)
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, polished)
            val extra = buildLinkpointExtraColors(palette, polished, cs)
            val look = LookResolver.resolve(
                layout = polished,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            assertEquals(
                "Palette ${palette.key} must not hijack POLISHED desktopAdaptation",
                polished.desktopAdaptation,
                look.desktopAdaptation,
            )

            val menuChrome = LookResolver.resolveDesktopMenuBarChrome(look.desktopAdaptation)
            assertEquals(
                "Palette ${palette.key} menu textTransform must stay NONE",
                DesktopTextTransform.NONE,
                menuChrome.textTransform,
            )
            assertEquals(
                "Palette ${palette.key} menu controlShape must stay 10.dp rounded",
                RoundedCornerShape(10.dp),
                menuChrome.controlShape,
            )
            assertEquals(
                "Palette ${palette.key} menu dropdownShape must stay 16.dp rounded",
                RoundedCornerShape(16.dp),
                menuChrome.dropdownShape,
            )
            assertTrue(
                "Palette ${palette.key} menu dropdownShadow must stay enabled with positive blurRadius",
                menuChrome.dropdownShadow.enabled && menuChrome.dropdownShadow.blurRadius > 0.dp,
            )
            assertTrue(
                "Palette ${palette.key} menu dropdownShadowElevation must be positive",
                menuChrome.dropdownShadowElevation > 0.dp,
            )

            val taskbarChrome = LookResolver.resolveDesktopTaskbarChrome(look.desktopAdaptation)
            assertEquals(
                "Palette ${palette.key} taskbar buttonShape must stay 12.dp rounded",
                RoundedCornerShape(12.dp),
                taskbarChrome.buttonShape,
            )
            assertEquals(
                "Palette ${palette.key} taskbar quickChatShape must stay 12.dp rounded",
                RoundedCornerShape(12.dp),
                taskbarChrome.quickChatShape,
            )

            val hudChrome = LookResolver.resolveDesktopCameraHudChrome(
                desktopAdaptation = look.desktopAdaptation,
                isSharpBevel = LookResolver.isSharpBevel(polished),
                flatOverlayChrome = look.flatOverlayChrome,
                isChamfer = look.look.card == CardStyle.CHAMFER,
            )
            assertEquals(
                "Palette ${palette.key} cameraHud panelShape must stay 16.dp rounded",
                RoundedCornerShape(16.dp),
                hudChrome.panelShape,
            )
            assertEquals(
                "Palette ${palette.key} cameraHud buttonShape must stay 10.dp rounded",
                RoundedCornerShape(10.dp),
                hudChrome.buttonShape,
            )
            assertTrue(
                "Palette ${palette.key} cameraHud shadowElevation must be positive",
                hudChrome.shadowElevation > 0.dp,
            )

            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(true, false)) {
                    val chrome = look.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                    val label = "POLISHED + ${palette.key} (active=$isActive, shaded=$isShaded)"
                    assertTrue("$label must preserve glass chrome", chrome.isGlassChrome)
                    assertFalse("$label must not enable sweep desk", chrome.isSweepDesk)
                    assertFalse("$label must not enable geometric stepped chrome", chrome.isGeometricStepped)
                    assertFalse("$label must not show elbow bar", chrome.showElbowBar)
                    val expectedRadius = if (isShaded) 12.8.dp else 16.dp
                    assertEquals(
                        "$label must preserve soft-glass corner radius $expectedRadius",
                        RoundedCornerShape(expectedRadius),
                        chrome.shape,
                    )
                    assertContrast(
                        "$label titleBarForeground on opaque titlebar",
                        chrome.titleBarForeground,
                        chrome.titleBarBackground.copy(alpha = 1f),
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    val compositedBg = ColorContrast.compositeOver(chrome.titleBarBackground, chrome.windowSurface)
                    assertContrast(
                        "$label titleBarForeground on composited titlebar",
                        chrome.titleBarForeground,
                        compositedBg,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                }
            }
        }
    }

    @Test
    fun all21LayoutPacksPreservePackOwnedDesktopAdaptationHeaderAndShadowPolicyAcrossAll64Palettes() {
        assertEquals("Expected 21 canonical layout packs", 21, LayoutPacks.ALL.size)
        assertEquals("Expected 64 canonical palettes", 64, Palettes.ALL.size)
        assertEquals("RETRO_OS must alias WIN95", LayoutPacks.WIN95, LayoutPacks.RETRO_OS)

        val packsToCheck = LayoutPacks.ALL + LayoutPacks.RETRO_OS
        for (pack in packsToCheck) {
            assertNotEquals(
                "Pack '${pack.key}' must not use DesktopAdaptation.DEFAULT",
                DesktopAdaptation.DEFAULT,
                pack.desktopAdaptation,
            )
            val terminalBarPackKeys = setOf(LayoutPacks.TERMINAL.key, LayoutPacks.PIP_BOY.key)
            if (pack.key in terminalBarPackKeys) {
                assertEquals(
                    "${pack.key} must use TERMINAL_BAR headerStyle",
                    DesktopHeaderStyle.TERMINAL_BAR,
                    pack.desktopAdaptation.windowChrome.headerStyle,
                )
            } else {
                assertNotEquals(
                    "Non-TERMINAL/PIP_BOY pack '${pack.key}' must not set TERMINAL_BAR headerStyle",
                    DesktopHeaderStyle.TERMINAL_BAR,
                    pack.desktopAdaptation.windowChrome.headerStyle,
                )
            }
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, cs)
                val resolved = LookResolver.resolve(
                    layout = pack,
                    colorScheme = cs,
                    extra = extra,
                    paletteEffects = palette.effects,
                    paletteDesktopAdaptation = palette.desktopAdaptation,
                )
                val tag = "${pack.key} × ${palette.key}"
                val structuralAdaptation = resolved.desktopAdaptation.copy(
                    windowChrome = resolved.desktopAdaptation.windowChrome.copy(
                        shadow = pack.desktopAdaptation.windowChrome.shadow,
                    ),
                    menuBar = resolved.desktopAdaptation.menuBar.copy(
                        dropdownShadow = pack.desktopAdaptation.menuBar.dropdownShadow,
                    ),
                    cameraHud = resolved.desktopAdaptation.cameraHud.copy(
                        shadow = pack.desktopAdaptation.cameraHud.shadow,
                    ),
                )
                assertEquals(
                    "$tag must resolve invariant pack-owned DesktopAdaptation",
                    pack.desktopAdaptation,
                    structuralAdaptation,
                )
                assertEquals(
                    "$tag windowChrome shadow enabled must follow pack policy",
                    pack.desktopAdaptation.windowChrome.shadow.enabled,
                    resolved.desktopAdaptation.windowChrome.shadow.enabled,
                )
                assertEquals(
                    "$tag menuBar dropdownShadow enabled must follow pack policy",
                    pack.desktopAdaptation.menuBar.dropdownShadow.enabled,
                    resolved.desktopAdaptation.menuBar.dropdownShadow.enabled,
                )
                assertEquals(
                    "$tag cameraHud shadow enabled must follow pack policy",
                    pack.desktopAdaptation.cameraHud.shadow.enabled,
                    resolved.desktopAdaptation.cameraHud.shadow.enabled,
                )

                val activeChrome = resolved.resolveFloaterChrome(isActive = true, isShaded = false)
                val inactiveChrome = resolved.resolveFloaterChrome(isActive = false, isShaded = false)

                when (pack.key) {
                    LayoutPacks.TERMINAL.key -> {
                        val activeShadedChrome = resolved.resolveFloaterChrome(isActive = true, isShaded = true)
                        val inactiveShadedChrome = resolved.resolveFloaterChrome(isActive = false, isShaded = true)
                        assertEquals("$tag active cornerStyle must be SHARP", DesktopCornerStyle.SHARP, activeChrome.cornerStyle)
                        assertEquals("$tag inactive cornerStyle must be SHARP", DesktopCornerStyle.SHARP, inactiveChrome.cornerStyle)
                        assertEquals("$tag active open shape must be RoundedCornerShape(4.dp)", RoundedCornerShape(4.dp), activeChrome.shape)
                        assertEquals("$tag inactive open shape must be RoundedCornerShape(4.dp)", RoundedCornerShape(4.dp), inactiveChrome.shape)
                        assertEquals("$tag active shaded shape must be RoundedCornerShape(4.dp)", RoundedCornerShape(4.dp), activeShadedChrome.shape)
                        assertEquals("$tag inactive shaded shape must be RoundedCornerShape(4.dp)", RoundedCornerShape(4.dp), inactiveShadedChrome.shape)
                    }

                    LayoutPacks.PIP_BOY.key -> {
                        val activeShadedChrome = resolved.resolveFloaterChrome(isActive = true, isShaded = true)
                        val inactiveShadedChrome = resolved.resolveFloaterChrome(isActive = false, isShaded = true)
                        val expectedTopFocusShape = RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp, bottomEnd = 0.dp, bottomStart = 0.dp)
                        assertEquals("$tag active headerStyle must be TERMINAL_BAR", DesktopHeaderStyle.TERMINAL_BAR, activeChrome.headerStyle)
                        assertEquals("$tag inactive headerStyle must be TERMINAL_BAR", DesktopHeaderStyle.TERMINAL_BAR, inactiveChrome.headerStyle)
                        assertTrue("$tag active must use monospace title", activeChrome.useMonospaceTitle)
                        assertTrue("$tag inactive must use monospace title", inactiveChrome.useMonospaceTitle)
                        assertEquals("$tag active cornerStyle must be SHARP", DesktopCornerStyle.SHARP, activeChrome.cornerStyle)
                        assertEquals("$tag inactive cornerStyle must be SHARP", DesktopCornerStyle.SHARP, inactiveChrome.cornerStyle)
                        assertEquals("$tag active open shape must be RoundedCornerShape(2.dp)", RoundedCornerShape(2.dp), activeChrome.shape)
                        assertEquals("$tag inactive open shape must be RoundedCornerShape(2.dp)", RoundedCornerShape(2.dp), inactiveChrome.shape)
                        assertEquals("$tag active open focus shape must be 2dp rounded top", expectedTopFocusShape, activeChrome.titleBarFocusShape)
                        assertEquals("$tag inactive open focus shape must be 2dp rounded top", expectedTopFocusShape, inactiveChrome.titleBarFocusShape)
                        assertEquals("$tag active shaded shape must be RoundedCornerShape(2.dp)", RoundedCornerShape(2.dp), activeShadedChrome.shape)
                        assertEquals("$tag inactive shaded shape must be RoundedCornerShape(2.dp)", RoundedCornerShape(2.dp), inactiveShadedChrome.shape)
                        assertEquals("$tag active shaded focus shape must match shape", RoundedCornerShape(2.dp), activeShadedChrome.titleBarFocusShape)
                        assertEquals("$tag inactive shaded focus shape must match shape", RoundedCornerShape(2.dp), inactiveShadedChrome.titleBarFocusShape)
                    }

                    else -> {
                        assertNotEquals("$tag active headerStyle must not bleed TERMINAL_BAR", DesktopHeaderStyle.TERMINAL_BAR, activeChrome.headerStyle)
                        assertNotEquals("$tag inactive headerStyle must not bleed TERMINAL_BAR", DesktopHeaderStyle.TERMINAL_BAR, inactiveChrome.headerStyle)
                    }
                }
                if (pack.key != LayoutPacks.RULE_RAIL.key) {
                    assertFalse("$tag active must not bleed Art Deco stepped frame", activeChrome.isGeometricStepped)
                    assertFalse("$tag inactive must not bleed Art Deco stepped frame", inactiveChrome.isGeometricStepped)
                }
                if (pack.key == LayoutPacks.PIP_BOY.key) {
                    val expectedPipShadow = LayoutPacks.PIP_BOY.desktopAdaptation.windowChrome.shadow
                    assertEquals("$tag active shadow must match canonical PIP_BOY shadow", expectedPipShadow, activeChrome.shadow)
                    assertTrue("$tag active elevation must be > 0.dp for ShadowPolicy.ELEVATED", activeChrome.elevation > 0.dp)
                    assertTrue("$tag inactive elevation must be > 0.dp for ShadowPolicy.ELEVATED", inactiveChrome.elevation > 0.dp)
                }
                if (pack.key == LayoutPacks.WIN95.key) {
                    assertEquals("$tag active titlebar fill must stay primary", cs.primary, activeChrome.titleBarBackground)
                    assertEquals("$tag inactive titlebar fill must stay secondary", cs.secondary, inactiveChrome.titleBarBackground)
                    assertEquals("$tag shape must stay RectangleShape", RectangleShape, activeChrome.shape)
                }
            }
        }

        // Guard direct resolveFloaterChrome() calls for PIP_BOY under schema v7 ShadowPolicy.ELEVATED
        val elevatedPalette = Palettes.byKey("pipboy_green")
        val pipCs = buildLinkpointColorScheme(elevatedPalette, LayoutPacks.PIP_BOY)
        val pipDirectChrome = LookResolver.resolveFloaterChrome(
            layout = LayoutPacks.PIP_BOY,
            colorScheme = pipCs,
            isActive = true,
            isShaded = false,
            desktopAdaptation = requireNotNull(elevatedPalette.desktopAdaptation),
        )
        assertTrue("PIP_BOY direct resolveFloaterChrome must keep shadow enabled under ShadowPolicy.ELEVATED", pipDirectChrome.shadow.enabled)
        assertTrue("PIP_BOY direct resolveFloaterChrome must keep positive elevation", pipDirectChrome.elevation > 0.dp)

        for (foreignKey in listOf("bauhaus", "paper", "aero", "metro")) {
            val foreignPalette = Palettes.byKey(foreignKey)
            val win95Cs = buildLinkpointColorScheme(foreignPalette, LayoutPacks.WIN95)
            val foreignDa = requireNotNull(foreignPalette.desktopAdaptation)
            val activeWin95 = LookResolver.resolveFloaterChrome(
                layout = LayoutPacks.WIN95,
                colorScheme = win95Cs,
                isActive = true,
                isShaded = false,
                desktopAdaptation = foreignDa,
            )
            val inactiveWin95 = LookResolver.resolveFloaterChrome(
                layout = LayoutPacks.WIN95,
                colorScheme = win95Cs,
                isActive = false,
                isShaded = false,
                desktopAdaptation = foreignDa,
            )
            assertEquals("WIN95 direct resolveFloaterChrome ($foreignKey) active fill must stay primary", win95Cs.primary, activeWin95.titleBarBackground)
            assertEquals("WIN95 direct resolveFloaterChrome ($foreignKey) inactive fill must stay secondary", win95Cs.secondary, inactiveWin95.titleBarBackground)
        }
    }

    @Test
    fun winampClassicPaletteMatchesCanonicalLedGreenPrimaryAndOkTokens() {
        val winampPalette = Palettes.byKey("winamp_classic")
        assertEquals("winamp_classic pri must be canonical #00F160", 0xFF00F160L, winampPalette.c["pri"])
        assertEquals("winamp_classic ok must be canonical #00F160", 0xFF00F160L, winampPalette.c["ok"])

        val winampCs = buildLinkpointColorScheme(winampPalette, LayoutPacks.WINAMP)
        val winampExtra = buildLinkpointExtraColors(winampPalette, LayoutPacks.WINAMP, winampCs)
        assertEquals("winamp_classic colorScheme.primary must be #00F160", Color(0xFF00F160), winampCs.primary)
        assertEquals("winamp_classic extra.ok must be #00F160", Color(0xFF00F160), winampExtra.ok)
    }

    @Test
    fun darkSharpBevelSnackbarsUseSurfaceContainerHighAndPreserveBevelPolarityAndContrast() {
        val winampPalette = Palettes.byKey("winamp_classic")
        val winampCs = buildLinkpointColorScheme(winampPalette, LayoutPacks.WINAMP)
        val winampExtra = buildLinkpointExtraColors(winampPalette, LayoutPacks.WINAMP)

        for (highContrast in listOf(false, true)) {
            val mode = if (highContrast) "high-contrast" else "normal"
            val look = LookResolver.resolve(
                layout = LayoutPacks.WINAMP,
                colorScheme = winampCs,
                extra = winampExtra,
                highContrast = highContrast,
            )
            val style = resolveLinkpointSnackbarStyle(look = look, colorScheme = winampCs, pack = LayoutPacks.WINAMP)
            assertEquals("winamp_classic ($mode) containerColor must be #222835", Color(0xFF222835), style.containerColor)
            assertEquals("winamp_classic ($mode) containerColor must match surfaceContainerHigh", winampCs.surfaceContainerHigh, style.containerColor)

            val bevel = resolveBevel3DColors(
                isLight = winampPalette.light,
                specularHighlight = ColorContrast.specularHighlightFor(winampCs),
                surfaceBright = winampCs.surfaceBright,
                scrim = winampCs.scrim,
            )
            val containerLum = ColorContrast.relativeLuminance(style.containerColor)
            assertTrue(
                "winamp_classic ($mode) composited outerLight must be brighter than containerColor",
                ColorContrast.relativeLuminance(bevel.outerLight.compositeOver(style.containerColor)) > containerLum,
            )
            assertTrue(
                "winamp_classic ($mode) composited outerDark must be darker than containerColor",
                ColorContrast.relativeLuminance(bevel.outerDark.compositeOver(style.containerColor)) < containerLum,
            )

            val minFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_TEXT else ColorContrast.WCAG_AA_TEXT
            assertContrast("winamp_classic ($mode) snackbar content", style.contentColor, style.containerColor, minFloor)
            assertContrast("winamp_classic ($mode) snackbar action", style.actionContentColor, style.containerColor, minFloor)
        }

        // Dark palettes paired with WIN95 also receive the dark sharp-bevel surfaceContainerHigh fix
        val darkWin95Cs = buildLinkpointColorScheme(winampPalette, LayoutPacks.WIN95)
        val darkWin95Extra = buildLinkpointExtraColors(winampPalette, LayoutPacks.WIN95)
        val darkWin95Look = LookResolver.resolve(LayoutPacks.WIN95, darkWin95Cs, darkWin95Extra)
        val darkWin95Style = resolveLinkpointSnackbarStyle(darkWin95Look, darkWin95Cs, LayoutPacks.WIN95)
        assertEquals("Dark WIN95 snackbar must use surfaceContainerHigh", darkWin95Cs.surfaceContainerHigh, darkWin95Style.containerColor)

        // Light sharp-bevel (WIN95 + retro_os) and non-bevel packs (M3_EXPRESSIVE, METRO) keep inverseSurface
        val preservedInverseCases = listOf(
            Palettes.byKey("retro_os") to LayoutPacks.WIN95,
            winampPalette to LayoutPacks.M3_EXPRESSIVE,
            winampPalette to LayoutPacks.METRO,
        )
        for ((palette, pack) in preservedInverseCases) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)
            val style = resolveLinkpointSnackbarStyle(look, cs, pack)
            assertEquals(
                "${palette.key} x ${pack.key} snackbar must keep inverseSurface",
                cs.inverseSurface,
                style.containerColor,
            )
        }
    }

    @Test
    fun canonicalM3ColorSchemeOverridesMatchLinkpointDesignWhenNotForceVoidOrHighContrast() {
        val m3Layout = LayoutPacks.M3_EXPRESSIVE
        assertFalse("M3_EXPRESSIVE must not force OLED void background", m3Layout.useVoidBackground)

        val lightPalette = Palettes.byKey("material_design")
        assertNotNull("material_design must carry canonical colorScheme overrides", lightPalette.colorScheme)
        val lightScheme = buildLinkpointColorScheme(lightPalette, m3Layout, highContrast = false)
        assertEquals(Color(0xFFCAC7D2), lightScheme.secondaryContainer)
        assertEquals(Color(0xFF21005D), lightScheme.onSecondaryContainer)
        assertEquals(Color(0xFFDBC8CE), lightScheme.tertiaryContainer)
        assertEquals(Color(0xFF21005D), lightScheme.onTertiaryContainer)
        assertEquals(Color(0xFFFFDAD6), lightScheme.errorContainer)
        assertEquals(Color(0xFF410002), lightScheme.onErrorContainer)
        assertEquals(Color(0xFFE7E0EC), lightScheme.surfaceVariant)
        assertEquals(Color(0xFF877A93), lightScheme.outline)

        val darkPalette = Palettes.byKey("material_design_dark")
        assertNotNull("material_design_dark must carry canonical colorScheme overrides", darkPalette.colorScheme)
        val darkScheme = buildLinkpointColorScheme(darkPalette, m3Layout, highContrast = false)
        assertEquals(Color(0xFF4C3B68), darkScheme.secondaryContainer)
        assertEquals(Color(0xFFFFFFFF), darkScheme.onSecondaryContainer)
        assertEquals(Color(0xFFB8305B), darkScheme.tertiaryContainer)
        assertEquals(Color(0xFFFFFFFF), darkScheme.onTertiaryContainer)
        assertEquals(Color(0xFF93000A), darkScheme.errorContainer)
        assertEquals(Color(0xFFFFDAD6), darkScheme.onErrorContainer)
        assertEquals(Color(0xFF49454F), darkScheme.surfaceVariant)
        assertEquals(Color(0xFFA7A3AE), darkScheme.outline)
    }

    @Test
    fun nullColorSchemeOverridesAndForceVoidRetainFallbackSynthesisAndContrast() {
        val m3Layout = LayoutPacks.M3_EXPRESSIVE
        val voidLayout = LayoutPacks.LCARS
        assertTrue("LCARS must enable useVoidBackground", voidLayout.useVoidBackground)

        for (key in listOf("material_design", "material_design_dark")) {
            val canonical = Palettes.byKey(key)
            val withoutOverrides = PaletteDef(
                key = "${canonical.key}_no_cs",
                name = canonical.name,
                light = canonical.light,
                note = canonical.note,
                c = canonical.c,
                surfaceDim = canonical.surfaceDim,
                surfaceContainerLowest = canonical.surfaceContainerLowest,
                surfaceContainerLow = canonical.surfaceContainerLow,
                surfaceContainer = canonical.surfaceContainer,
                surfaceContainerHigh = canonical.surfaceContainerHigh,
                surfaceContainerHighest = canonical.surfaceContainerHighest,
                surfaceBright = canonical.surfaceBright,
                effects = canonical.effects,
                desktopAdaptation = canonical.desktopAdaptation,
                colorScheme = null,
            )

            val canonicalScheme = buildLinkpointColorScheme(canonical, m3Layout, highContrast = false)
            val fallbackScheme = buildLinkpointColorScheme(withoutOverrides, m3Layout, highContrast = false)
            assertNotEquals(
                "$key without colorScheme overrides must use blend synthesis for secondaryContainer",
                canonicalScheme.secondaryContainer,
                fallbackScheme.secondaryContainer,
            )
            assertNotEquals(
                "$key without colorScheme overrides must use blend synthesis for surfaceVariant",
                canonicalScheme.surfaceVariant,
                fallbackScheme.surfaceVariant,
            )
            assertEquals(
                "$key without colorScheme overrides must map outline to onSurfaceVariant",
                fallbackScheme.onSurfaceVariant,
                fallbackScheme.outline,
            )
            assertContrast("$key fallback onSecondaryContainer", fallbackScheme.onSecondaryContainer, fallbackScheme.secondaryContainer, ColorContrast.WCAG_AA_TEXT)
            assertContrast("$key fallback onTertiaryContainer", fallbackScheme.onTertiaryContainer, fallbackScheme.tertiaryContainer, ColorContrast.WCAG_AA_TEXT)
            assertContrast("$key fallback onErrorContainer", fallbackScheme.onErrorContainer, fallbackScheme.errorContainer, ColorContrast.WCAG_AA_TEXT)
            assertContrast("$key fallback outline vs surface", fallbackScheme.outline, fallbackScheme.surface, ColorContrast.WCAG_AA_CHROME)

            // Under forceVoid=true, canonical colorScheme overrides must be ignored in favor of void-safe synthesis.
            val voidCanonicalScheme = buildLinkpointColorScheme(canonical, voidLayout, highContrast = false)
            val voidFallbackScheme = buildLinkpointColorScheme(withoutOverrides, voidLayout, highContrast = false)
            assertEquals(
                "$key under forceVoid must match fallback secondaryContainer",
                voidFallbackScheme.secondaryContainer,
                voidCanonicalScheme.secondaryContainer,
            )
            assertEquals(
                "$key under forceVoid must match fallback tertiaryContainer",
                voidFallbackScheme.tertiaryContainer,
                voidCanonicalScheme.tertiaryContainer,
            )
            assertEquals(
                "$key under forceVoid must match fallback errorContainer",
                voidFallbackScheme.errorContainer,
                voidCanonicalScheme.errorContainer,
            )
            assertEquals(
                "$key under forceVoid must match fallback surfaceVariant",
                voidFallbackScheme.surfaceVariant,
                voidCanonicalScheme.surfaceVariant,
            )
            assertEquals(
                "$key under forceVoid must match fallback outline",
                voidFallbackScheme.outline,
                voidCanonicalScheme.outline,
            )
            assertContrast("$key void onSecondaryContainer", voidCanonicalScheme.onSecondaryContainer, voidCanonicalScheme.secondaryContainer, ColorContrast.WCAG_AA_TEXT)
            assertContrast("$key void onTertiaryContainer", voidCanonicalScheme.onTertiaryContainer, voidCanonicalScheme.tertiaryContainer, ColorContrast.WCAG_AA_TEXT)
            assertContrast("$key void onErrorContainer", voidCanonicalScheme.onErrorContainer, voidCanonicalScheme.errorContainer, ColorContrast.WCAG_AA_TEXT)
            assertContrast("$key void outline vs background", voidCanonicalScheme.outline, voidCanonicalScheme.background, ColorContrast.WCAG_AA_CHROME)
        }
    }

    @Test
    fun stargateTacticalFloaterChromeResolvesContrastVerifiedTokensAndIsolatesOtherPacks() {
        assertEquals(64, Palettes.ALL.size)
        val stargateLayout = LayoutPacks.STARGATE

        for (palette in Palettes.ALL) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, stargateLayout, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, stargateLayout, cs)
                val textFloor = ColorContrast.textFloor(highContrast)
                val chromeFloor = ColorContrast.chromeFloor(highContrast)

                for (isShaded in listOf(false, true)) {
                    val activeChrome = LookResolver.resolveFloaterChrome(
                        layout = stargateLayout,
                        colorScheme = cs,
                        isActive = true,
                        isShaded = isShaded,
                        isLight = extra.isLight,
                        highContrast = highContrast,
                    )
                    val inactiveChrome = LookResolver.resolveFloaterChrome(
                        layout = stargateLayout,
                        colorScheme = cs,
                        isActive = false,
                        isShaded = isShaded,
                        isLight = extra.isLight,
                        highContrast = highContrast,
                    )
                    val tag = "${palette.key}/hc=$highContrast/shaded=$isShaded"

                    assertEquals("$tag active headerStyle", DesktopHeaderStyle.STARGATE_TACTICAL, activeChrome.headerStyle)
                    assertEquals("$tag inactive headerStyle", DesktopHeaderStyle.STARGATE_TACTICAL, inactiveChrome.headerStyle)
                    assertTrue("$tag active isStargateTacticalFrame", activeChrome.isStargateTacticalFrame)
                    assertTrue("$tag inactive isStargateTacticalFrame", inactiveChrome.isStargateTacticalFrame)
                    assertNotEquals(
                        "$tag active and inactive titleBarBackground must be distinct",
                        activeChrome.titleBarBackground,
                        inactiveChrome.titleBarBackground,
                    )

                    for ((stateName, chrome) in listOf("active" to activeChrome, "inactive" to inactiveChrome)) {
                        val opaqueTitleBg = ColorContrast.compositeOver(chrome.titleBarBackground, chrome.windowSurface)
                        assertNotEquals("$tag $stateName stargateChevronLockColor", Color.Unspecified, chrome.stargateChevronLockColor)
                        assertNotEquals("$tag $stateName stargateTacticalDividerColor", Color.Unspecified, chrome.stargateTacticalDividerColor)
                        assertContrast(
                            "$tag $stateName titleBarForeground",
                            chrome.titleBarForeground,
                            opaqueTitleBg,
                            textFloor,
                        )
                        assertContrast(
                            "$tag $stateName stargateChevronLockColor",
                            chrome.stargateChevronLockColor,
                            opaqueTitleBg,
                            chromeFloor,
                        )
                        assertContrast(
                            "$tag $stateName stargateTacticalDividerColor vs windowSurface",
                            chrome.stargateTacticalDividerColor,
                            chrome.windowSurface.copy(alpha = 1f),
                            chromeFloor,
                        )
                        assertContrast(
                            "$tag $stateName stargateTacticalDividerColor vs titleBarBackground",
                            chrome.stargateTacticalDividerColor,
                            opaqueTitleBg,
                            chromeFloor,
                        )
                    }
                }
            }
        }

        val nativePalette = Palettes.byKey("stargate_atlantis")
        for (pack in LayoutPacks.ALL) {
            if (pack.key == LayoutPacks.STARGATE.key) continue
            val cs = buildLinkpointColorScheme(nativePalette, pack)
            val extra = buildLinkpointExtraColors(nativePalette, pack, cs)
            val look = LookResolver.resolve(pack, cs, extra)
            for (isActive in listOf(true, false)) {
                val chrome = look.resolveFloaterChrome(isActive = isActive, isShaded = false)
                assertNotEquals(
                    "${pack.key} active=$isActive must not bleed STARGATE_TACTICAL",
                    DesktopHeaderStyle.STARGATE_TACTICAL,
                    chrome.headerStyle,
                )
                assertEquals(
                    "${pack.key} active=$isActive must leave stargateChevronLockColor unspecified",
                    Color.Unspecified,
                    chrome.stargateChevronLockColor,
                )
                assertEquals(
                    "${pack.key} active=$isActive must leave stargateTacticalDividerColor unspecified",
                    Color.Unspecified,
                    chrome.stargateTacticalDividerColor,
                )
            }
        }
    }

    private fun assertContrast(label: String, fg: Color, bg: Color, minRatio: Double) {
        val ratio = ColorContrast.contrastRatio(fg, bg)
        assertTrue(
            "$label contrast was ${"%.2f".format(ratio)} (< $minRatio)",
            ratio >= minRatio,
        )
    }
}
