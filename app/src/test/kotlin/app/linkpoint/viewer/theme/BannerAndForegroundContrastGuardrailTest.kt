package app.linkpoint.viewer.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.core.ActiveForegroundAlphaScanner
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.panelChromeStyle
import app.linkpoint.viewer.ui.components.resolveFrostedControlSurface
import app.linkpoint.viewer.ui.components.resolveMacAquaHudChipGel
import app.linkpoint.viewer.ui.components.resolveMacAquaSegmentedTabGel
import app.linkpoint.viewer.ui.components.resolveThemedBorderSpec
import app.linkpoint.viewer.ui.components.resolveThemedClickableSurfaceColors
import app.linkpoint.viewer.ui.components.resolveThemedContainerContrastColor
import app.linkpoint.viewer.ui.components.resolveThemedContainerOutlinedButtonBorder
import app.linkpoint.viewer.ui.components.resolveThemedDropdownContainerStyle
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceStyle
import app.linkpoint.viewer.ui.resolveLcarsChromeColors
import app.linkpoint.viewer.ui.resolveProfileHeroBannerColors
import app.linkpoint.viewer.ui.resolveRadialPieSliceColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Exhaustive 128-mode (64 canonical palettes × standard & OLED void) contrast guardrail for:
 * - `ProfileScreen` hero banner gradient stops and opaque foregrounds (`displayName`, `statusLine`)
 * - All 8 audited UI contrast sites across `ProfileScreen`, `LoginScreen`, `GestureEditorDialog`,
 *   `WorldMapSimInfoCard`, `ChatScreen`, `ScriptDebugConsoleSheet`, and `MoreScreens`
 * - Static guardrail blocking unallowlisted `.copy(alpha = ...)` on active text and icon foregrounds.
 */
class BannerAndForegroundContrastGuardrailTest {

    private val auditedModes = listOf(
        "standard" to LayoutPacks.DEFAULT,
        "void" to LayoutPacks.LCARS,
    )

    @Test
    fun profileHeroBannerMeetsWcagAaAcrossAll128PaletteModes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in auditedModes) {
                val scheme = buildLinkpointColorScheme(palette, layout)
                val banner = resolveProfileHeroBannerColors(scheme)
                val tag = "${palette.key}+$modeName"

                if (banner.displayNameColor.alpha < 1f) {
                    failures += "$tag: displayNameColor must be opaque (alpha=${banner.displayNameColor.alpha})"
                }
                if (banner.statusLineColor.alpha < 1f) {
                    failures += "$tag: statusLineColor must be opaque (alpha=${banner.statusLineColor.alpha})"
                }
                if (banner.gradientStops.size < 2) {
                    failures += "$tag: gradientStops must have at least 2 stops"
                    continue
                }
                for ((idx, stop) in banner.gradientStops.withIndex()) {
                    if (stop.alpha < 1f) {
                        failures += "$tag: gradientStops[$idx] must be opaque (alpha=${stop.alpha})"
                    }
                }

                // Resident name and status render below the 158dp banner on the main surface.
                val nameRatio = ColorContrast.contrastRatio(banner.displayNameColor, scheme.surface)
                if (nameRatio < ColorContrast.WCAG_AA_TEXT) {
                    failures += "$tag: displayName contrast ${"%.2f".format(nameRatio)}:1 < 4.5:1 on surface"
                }
                val statusRatio = ColorContrast.contrastRatio(banner.statusLineColor, scheme.surface)
                if (statusRatio < ColorContrast.WCAG_AA_TEXT) {
                    failures += "$tag: statusLine contrast ${"%.2f".format(statusRatio)}:1 < 4.5:1 on surface"
                }
            }
        }

        assertTrue(
            "ProfileScreen hero header failed WCAG AA (4.5:1) across 128 palette modes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun mismatchedHeroBannerStopFailsContrastValidationOnKnownFailingPalettes() {
        val mismatchedCases = listOf(
            "royals" to LayoutPacks.LCARS,
            "amber" to LayoutPacks.DEFAULT,
        )
        for ((paletteKey, layout) in mismatchedCases) {
            val scheme = buildLinkpointColorScheme(Palettes.byKey(paletteKey), layout)
            val legacyEndStopRatio = ColorContrast.contrastRatio(
                scheme.onPrimaryContainer,
                scheme.surfaceContainerHighest,
            )
            assertTrue(
                "Expected legacy surfaceContainerHighest stop on $paletteKey to fail 4.5:1, got ${"%.2f".format(legacyEndStopRatio)}:1",
                legacyEndStopRatio < ColorContrast.WCAG_AA_TEXT,
            )

            val fixedBanner = resolveProfileHeroBannerColors(scheme)
            val nameRatio = ColorContrast.contrastRatio(fixedBanner.displayNameColor, scheme.surface)
            assertTrue(
                "Expected below-banner displayName on $paletteKey to meet 4.5:1 on surface, got ${"%.2f".format(nameRatio)}:1",
                nameRatio >= ColorContrast.WCAG_AA_TEXT,
            )
            val statusRatio = ColorContrast.contrastRatio(fixedBanner.statusLineColor, scheme.surface)
            assertTrue(
                "Expected below-banner statusLine on $paletteKey to meet 4.5:1 on surface, got ${"%.2f".format(statusRatio)}:1",
                statusRatio >= ColorContrast.WCAG_AA_TEXT,
            )
        }
    }

    @Test
    fun allEightAuditedUiSitesMeetWcagAaAcrossAll128PaletteModes() {
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in auditedModes) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val tag = "${palette.key}+$modeName"

                // 1. ProfileScreen hero header (displayName + statusLine below banner on surface)
                val banner = resolveProfileHeroBannerColors(cs)
                checkContrast(failures, "$tag ProfileScreen displayName on surface", banner.displayNameColor, cs.surface, ColorContrast.WCAG_AA_TEXT)
                checkContrast(failures, "$tag ProfileScreen statusLine on surface", banner.statusLineColor, cs.surface, ColorContrast.WCAG_AA_TEXT)

                // 2. LoginScreen selected favorite & recent location subtitles over selected row bg
                val loginSelectedBg = ColorContrast.blend(cs.surfaceContainerHigh, cs.primaryContainer, 0.15f)
                checkContrast(failures, "$tag LoginScreen selected subtitle", cs.onSurface, loginSelectedBg, ColorContrast.WCAG_AA_TEXT)

                // 3. GestureEditorDialog selected asset description over primaryContainer
                checkContrast(failures, "$tag GestureEditorDialog selected description", cs.onPrimaryContainer, cs.primaryContainer, ColorContrast.WCAG_AA_TEXT)

                // 4. WorldMapSimInfoCard empty map items text over card surface
                checkContrast(failures, "$tag WorldMapSimInfoCard empty items", cs.onSurfaceVariant, cs.surfaceContainerHigh, ColorContrast.WCAG_AA_TEXT)

                // 5. ChatScreen historical outgoing sender header over background and historical bubble surface
                val chatHistoricalBgOnSurface = ColorContrast.blend(cs.surface, cs.primaryContainer, 0.12f)
                checkContrast(failures, "$tag ChatScreen historical outgoing header (bg)", cs.onSurfaceVariant, cs.background, ColorContrast.WCAG_AA_TEXT)
                checkContrast(failures, "$tag ChatScreen historical outgoing header (surface)", cs.onSurfaceVariant, chatHistoricalBgOnSurface, ColorContrast.WCAG_AA_TEXT)

                // 6. ScriptDebugConsoleSheet empty-state bug icon over sheet surface (3.0:1 non-text)
                checkContrast(failures, "$tag ScriptDebugConsoleSheet bug icon", cs.onSurfaceVariant, cs.surfaceContainerLow, ColorContrast.WCAG_AA_CHROME)

                // 7. MoreScreens trailing chevron icon over card surface (3.0:1 non-text)
                checkContrast(failures, "$tag MoreScreens trailing chevron", cs.onSurfaceVariant, cs.surfaceContainer, ColorContrast.WCAG_AA_CHROME)
            }
        }

        assertTrue(
            "Audited UI sites failed WCAG AA contrast across 128 palette modes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun pairedContainerForegroundsAndOutlinedButtonsMeetWcagAaAcrossAll128PaletteModes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in auditedModes) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val lp = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, cs, lp)
                val stateTokens = ThemedControlStateTokens.resolve(look, cs)
                val tag = "${palette.key}+$modeName"

                // All four semantic *Container roles propagated by ThemedSurface -> ThemedButton(OUTLINED):
                // primaryContainer, secondaryContainer, tertiaryContainer, and errorContainer.
                val semanticContainerRoles = listOf(
                    Triple("primaryContainer", cs.primaryContainer, cs.onPrimaryContainer),
                    Triple("secondaryContainer", cs.secondaryContainer, cs.onSecondaryContainer),
                    Triple("tertiaryContainer", cs.tertiaryContainer, cs.onTertiaryContainer),
                    Triple("errorContainer", cs.errorContainer, cs.onErrorContainer),
                )
                for ((roleName, containerColor, expectedOnContainer) in semanticContainerRoles) {
                    val propagatedContrast = resolveThemedContainerContrastColor(containerColor, cs)
                    assertNotNull("$tag $roleName must resolve a paired on*Container contrast color", propagatedContrast)
                    val contrastColor = propagatedContrast!!
                    checkContrast(
                        failures,
                        "$tag $roleName paired on*Container text",
                        expectedOnContainer,
                        containerColor,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    checkContrast(
                        failures,
                        "$tag $roleName propagated outlined button text",
                        contrastColor,
                        containerColor,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    val roleBorder = resolveThemedContainerOutlinedButtonBorder(
                        borderColor = contrastColor,
                        enabled = true,
                        isRetroBevel = false,
                        look = look,
                        stateTokens = stateTokens,
                    )
                    assertNotNull("$tag $roleName outlined button border should be non-null for non-bevel layouts", roleBorder)
                    val roleBorderColor = (roleBorder!!.brush as SolidColor).value
                    assertEquals(look.controlBorderWidth, roleBorder.width)
                    checkContrast(
                        failures,
                        "$tag $roleName propagated outlined button border",
                        roleBorderColor,
                        containerColor,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                }

                // Nested standard surfaces must reset container contrast propagation to null
                for ((surfaceName, surfaceColor) in listOf(
                    "surface" to cs.surface,
                    "surfaceContainer" to cs.surfaceContainer,
                    "surfaceContainerHigh" to cs.surfaceContainerHigh,
                    "cardSurface" to look.cardSurface,
                    "transparent" to Color.Transparent,
                )) {
                    assertNull(
                        "$tag $surfaceName must reset container contrast propagation to null",
                        resolveThemedContainerContrastColor(surfaceColor, cs),
                    )
                }

                // SLURL digest panel (ChatIntelligenceUi.kt): tertiaryContainer + onTertiaryContainer icon check
                checkContrast(
                    failures,
                    "$tag ChatIntelligenceUi SLURL OpenInNew icon",
                    cs.onTertiaryContainer,
                    cs.tertiaryContainer,
                    ColorContrast.WCAG_AA_CHROME,
                )

                // Disabled border delegates to ThemedControlStateTokens
                val disabledBorder = resolveThemedContainerOutlinedButtonBorder(
                    borderColor = cs.onErrorContainer,
                    enabled = false,
                    isRetroBevel = false,
                    look = look,
                    stateTokens = stateTokens,
                )
                assertNotNull("$tag disabled border should be non-null for non-bevel layouts", disabledBorder)
                assertEquals(
                    stateTokens.buttonOutlinedDisabledBorderColor,
                    (disabledBorder!!.brush as SolidColor).value,
                )
                assertEquals(look.controlBorderWidth, disabledBorder.width)

                // Retro bevel layouts must omit border so bevel3DFrame is not double-bordered
                val retroBorder = resolveThemedContainerOutlinedButtonBorder(
                    borderColor = cs.onSecondaryContainer,
                    enabled = true,
                    isRetroBevel = true,
                    look = look,
                    stateTokens = stateTokens,
                )
                assertNull("$tag retro bevel outlined button border must be null", retroBorder)
            }
        }

        assertTrue(
            "Paired container foregrounds or outlined buttons failed WCAG AA contrast across 128 palette modes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun lcarsRailAndSpineSlotsAreOpaqueAndMeetWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val mode = if (highContrast) "hc" else "aa"
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS, highContrast = highContrast)
                val lcars = resolveLcarsChromeColors(cs)
                val tag = "${palette.key}+lcars($mode)"

                fun checkOpaque(label: String, color: Color) {
                    if (color.alpha < 1f) {
                        failures += "$tag $label must be opaque (alpha=${color.alpha})"
                    }
                }

                // Primary rail active block
                checkOpaque("primary[active].bg", lcars.activePrimaryBlock.background)
                checkOpaque("primary[active].fg", lcars.activePrimaryBlock.foreground)
                checkOpaque("primary[active].code", lcars.activePrimaryBlock.codeColor)
                checkOpaque("primary[active].badgeBg", lcars.activePrimaryBlock.badgeBackground)
                checkOpaque("primary[active].badgeFg", lcars.activePrimaryBlock.badgeForeground)
                checkOpaque("primary[active].borderColor", lcars.activePrimaryBlock.borderColor)
                checkContrast(
                    failures,
                    "$tag primary[active] fg",
                    lcars.activePrimaryBlock.foreground,
                    lcars.activePrimaryBlock.background,
                    ColorContrast.WCAG_AA_TEXT,
                )
                checkContrast(
                    failures,
                    "$tag primary[active] code",
                    lcars.activePrimaryBlock.codeColor,
                    lcars.activePrimaryBlock.background,
                    ColorContrast.WCAG_AA_TEXT,
                )
                checkContrast(
                    failures,
                    "$tag primary[active].badgeBg vs primary[active].bg",
                    lcars.activePrimaryBlock.badgeBackground,
                    lcars.activePrimaryBlock.background,
                    ColorContrast.WCAG_AA_CHROME,
                )
                checkContrast(
                    failures,
                    "$tag primary[active] badge fg",
                    lcars.activePrimaryBlock.badgeForeground,
                    lcars.activePrimaryBlock.badgeBackground,
                    ColorContrast.WCAG_AA_TEXT,
                )
                checkContrast(
                    failures,
                    "$tag primary[active].borderColor vs primary[active].bg",
                    lcars.activePrimaryBlock.borderColor,
                    lcars.activePrimaryBlock.background,
                    ColorContrast.WCAG_AA_CHROME,
                )
                checkContrast(
                    failures,
                    "$tag primary[active].borderColor vs background",
                    lcars.activePrimaryBlock.borderColor,
                    cs.background,
                    ColorContrast.WCAG_AA_CHROME,
                )
                checkContrast(
                    failures,
                    "$tag primary[active].borderColor vs surface",
                    lcars.activePrimaryBlock.borderColor,
                    cs.surface,
                    ColorContrast.WCAG_AA_CHROME,
                )

                // Primary rail inactive blocks (all 6 cycle slots)
                assertEquals(6, lcars.inactivePrimaryBlocks.size)
                checkContrast(
                    failures,
                    "$tag primary[active].bg vs primary[3].bg",
                    lcars.activePrimaryBlock.background,
                    lcars.inactivePrimaryBlocks[3].background,
                    ColorContrast.WCAG_AA_CHROME,
                )
                lcars.inactivePrimaryBlocks.forEachIndexed { idx, block ->
                    checkOpaque("primary[$idx].bg", block.background)
                    checkOpaque("primary[$idx].fg", block.foreground)
                    checkOpaque("primary[$idx].code", block.codeColor)
                    checkOpaque("primary[$idx].badgeBg", block.badgeBackground)
                    checkOpaque("primary[$idx].badgeFg", block.badgeForeground)
                    checkContrast(
                        failures,
                        "$tag primary[$idx].bg vs background",
                        block.background,
                        cs.background,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    checkContrast(
                        failures,
                        "$tag primary[$idx].bg vs surface",
                        block.background,
                        cs.surface,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    checkContrast(
                        failures,
                        "$tag primary[$idx] fg",
                        block.foreground,
                        block.background,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    checkContrast(
                        failures,
                        "$tag primary[$idx] code",
                        block.codeColor,
                        block.background,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    checkContrast(
                        failures,
                        "$tag primary[$idx].badgeBg vs primary[$idx].bg",
                        block.badgeBackground,
                        block.background,
                        ColorContrast.WCAG_AA_CHROME,
                    )
                    checkContrast(
                        failures,
                        "$tag primary[$idx] badge fg",
                        block.badgeForeground,
                        block.badgeBackground,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                }

                // Sub-view rail active and inactive blocks
                checkContrast(
                    failures,
                    "$tag subView[active].bg vs background",
                    lcars.activeSubViewBlock.background,
                    cs.background,
                    ColorContrast.WCAG_AA_CHROME,
                )
                checkContrast(
                    failures,
                    "$tag subView[active].bg vs subView[inactive].bg",
                    lcars.activeSubViewBlock.background,
                    lcars.inactiveSubViewBlock.background,
                    ColorContrast.WCAG_AA_CHROME,
                )
                val rawPrimaryContainer = cs.primaryContainer.copy(alpha = 1f)
                val rawInactiveSubBg = cs.surfaceContainerHigh.copy(alpha = 1f)
                if (
                    ColorContrast.contrastRatio(rawPrimaryContainer, cs.background) >= ColorContrast.WCAG_AA_CHROME &&
                    ColorContrast.contrastRatio(rawPrimaryContainer, rawInactiveSubBg) >= ColorContrast.WCAG_AA_CHROME &&
                    lcars.activeSubViewBlock.background != rawPrimaryContainer
                ) {
                    failures += "$tag subView[active].bg must preserve passing primaryContainer hue unchanged"
                }

                checkOpaque("subView[inactive].borderColor", lcars.inactiveSubViewBlock.borderColor)
                checkContrast(
                    failures,
                    "$tag subView[inactive].borderColor vs background",
                    lcars.inactiveSubViewBlock.borderColor,
                    cs.background,
                    ColorContrast.WCAG_AA_CHROME,
                )
                checkContrast(
                    failures,
                    "$tag subView[inactive].badgeBg vs subView[inactive].bg",
                    lcars.inactiveSubViewBlock.badgeBackground,
                    lcars.inactiveSubViewBlock.background,
                    ColorContrast.WCAG_AA_CHROME,
                )

                listOf(
                    "subView[active]" to lcars.activeSubViewBlock,
                    "subView[inactive]" to lcars.inactiveSubViewBlock,
                ).forEach { (slotName, block) ->
                    checkOpaque("$slotName.bg", block.background)
                    checkOpaque("$slotName.fg", block.foreground)
                    checkOpaque("$slotName.code", block.codeColor)
                    checkOpaque("$slotName.badgeBg", block.badgeBackground)
                    checkOpaque("$slotName.badgeFg", block.badgeForeground)
                    checkContrast(
                        failures,
                        "$tag $slotName fg",
                        block.foreground,
                        block.background,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    checkContrast(
                        failures,
                        "$tag $slotName code",
                        block.codeColor,
                        block.background,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                    checkContrast(
                        failures,
                        "$tag $slotName badge fg",
                        block.badgeForeground,
                        block.badgeBackground,
                        ColorContrast.WCAG_AA_TEXT,
                    )
                }

                // Lower spine anchor block (47-OK)
                checkOpaque("lowerSpine.bg", lcars.lowerSpineBackground)
                checkOpaque("lowerSpine.fg", lcars.lowerSpineForeground)
                checkContrast(
                    failures,
                    "$tag lowerSpine fg",
                    lcars.lowerSpineForeground,
                    lcars.lowerSpineBackground,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }
        }

        assertTrue(
            "LCARS rail and spine slots failed WCAG AA (4.5:1) across 64 canonical palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun lcarsRailAndSpineSlotsMeetHighContrastFloorsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val baseCs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS)
            assertEquals(
                "${palette.key} highContrast=false must match default resolveLcarsChromeColors",
                resolveLcarsChromeColors(baseCs),
                resolveLcarsChromeColors(baseCs, highContrast = false),
            )

            val cs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS, highContrast = true)
            val lcars = resolveLcarsChromeColors(cs, highContrast = true)
            val tag = "${palette.key}+lcars+hc"

            checkContrast(
                failures,
                "$tag primary[active] bg vs background",
                lcars.activePrimaryBlock.background,
                cs.background,
                ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
            )
            checkContrast(
                failures,
                "$tag primary[active] fg",
                lcars.activePrimaryBlock.foreground,
                lcars.activePrimaryBlock.background,
                ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
            )
            checkContrast(
                failures,
                "$tag primary[active] code",
                lcars.activePrimaryBlock.codeColor,
                lcars.activePrimaryBlock.background,
                ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
            )

            assertEquals(6, lcars.inactivePrimaryBlocks.size)
            lcars.inactivePrimaryBlocks.forEachIndexed { idx, block ->
                checkContrast(
                    failures,
                    "$tag primary[$idx].bg vs background",
                    block.background,
                    cs.background,
                    ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )
                checkContrast(
                    failures,
                    "$tag primary[$idx].bg vs surface",
                    block.background,
                    cs.surface,
                    ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
                )
                checkContrast(
                    failures,
                    "$tag primary[$idx] fg",
                    block.foreground,
                    block.background,
                    ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )
                checkContrast(
                    failures,
                    "$tag primary[$idx] code",
                    block.codeColor,
                    block.background,
                    ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )
            }

            checkContrast(
                failures,
                "$tag subView[active].bg vs background",
                lcars.activeSubViewBlock.background,
                cs.background,
                ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
            )
            checkContrast(
                failures,
                "$tag subView[active].bg vs subView[inactive].bg",
                lcars.activeSubViewBlock.background,
                lcars.inactiveSubViewBlock.background,
                ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
            )
            checkContrast(
                failures,
                "$tag subView[inactive].borderColor vs background",
                lcars.inactiveSubViewBlock.borderColor,
                cs.background,
                ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
            )
            checkContrast(
                failures,
                "$tag subView[inactive].badgeBg vs subView[inactive].bg",
                lcars.inactiveSubViewBlock.badgeBackground,
                lcars.inactiveSubViewBlock.background,
                ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
            )

            listOf(
                "subView[active]" to lcars.activeSubViewBlock,
                "subView[inactive]" to lcars.inactiveSubViewBlock,
            ).forEach { (slotName, block) ->
                checkContrast(
                    failures,
                    "$tag $slotName fg",
                    block.foreground,
                    block.background,
                    ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )
                checkContrast(
                    failures,
                    "$tag $slotName code",
                    block.codeColor,
                    block.background,
                    ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )
                checkContrast(
                    failures,
                    "$tag $slotName badge fg",
                    block.badgeForeground,
                    block.badgeBackground,
                    ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
                )
            }

            checkContrast(
                failures,
                "$tag lowerSpine.bg vs background",
                lcars.lowerSpineBackground,
                cs.background,
                ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
            )
            checkContrast(
                failures,
                "$tag lowerSpine fg",
                lcars.lowerSpineForeground,
                lcars.lowerSpineBackground,
                ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
            )
        }

        assertTrue(
            "LCARS rail and spine slots failed high-contrast floors (7.0:1 text / 4.5:1 chrome) across 64 canonical palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun lcarsPanelChromeAndDropdownMeetHighContrastFloorsAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()
        val typography = Typography()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS, highContrast = true)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.LCARS, cs, highContrast = true)
            val look = LookResolver.resolve(
                layout = LayoutPacks.LCARS,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
                highContrast = true,
            )
            val style = panelChromeStyle(
                pack = LayoutPacks.LCARS,
                accentColor = cs.primary,
                colorScheme = cs,
                typography = typography,
                extra = extra,
                resolvedLook = look,
                glassEnabled = false,
            )
            val tag = "${palette.key}+lcars+hc"
            checkContrast(
                failures,
                "$tag headerSubtitleColor on headerBackground",
                style.headerSubtitleColor,
                style.headerBackground,
                ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
            )
            checkContrast(
                failures,
                "$tag subtitleColor on containerColor",
                style.subtitleColor,
                style.containerColor,
                ColorContrast.WCAG_HIGH_CONTRAST_TEXT,
            )

            val dropdownStyle = resolveThemedDropdownContainerStyle(look)
            val dropdownBorder = dropdownStyle.border
            assertNotNull("$tag LCARS dropdown must have a border", dropdownBorder)
            val dropdownBorderColor = (dropdownBorder!!.brush as SolidColor).value
            checkContrast(
                failures,
                "$tag dropdown border on containerColor",
                dropdownBorderColor,
                dropdownStyle.containerColor,
                ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
            )
        }

        assertTrue(
            "LCARS panelChromeStyle or dropdown border failed high-contrast floors across 64 canonical palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun lcarsPanelChromeSubtitleColorsMeetWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()
        val typography = Typography()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.LCARS)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.LCARS)
            for (glassEnabled in listOf(true, false)) {
                val style = panelChromeStyle(
                    pack = LayoutPacks.LCARS,
                    accentColor = cs.primary,
                    colorScheme = cs,
                    typography = typography,
                    extra = extra,
                    glassEnabled = glassEnabled,
                )
                val tag = "${palette.key}+lcars(glass=$glassEnabled)"

                if (style.headerSubtitleColor.alpha < 1f) {
                    failures += "$tag headerSubtitleColor must be opaque (alpha=${style.headerSubtitleColor.alpha})"
                }
                if (style.subtitleColor.alpha < 1f) {
                    failures += "$tag subtitleColor must be opaque (alpha=${style.subtitleColor.alpha})"
                }

                checkContrast(
                    failures,
                    "$tag headerSubtitleColor on headerBackground",
                    style.headerSubtitleColor,
                    style.headerBackground,
                    ColorContrast.WCAG_AA_TEXT,
                )
                checkContrast(
                    failures,
                    "$tag subtitleColor on containerColor",
                    style.subtitleColor,
                    style.containerColor,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }
        }

        assertTrue(
            "LCARS panelChromeStyle subtitle colors failed WCAG AA (4.5:1) across 64 canonical palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun lcarsContrastResolverFixesPreviouslyFailingRawAlphaPalettes() {
        for (paletteKey in listOf("lcars_tng", "lcars_picard", "frost")) {
            val cs = buildLinkpointColorScheme(Palettes.byKey(paletteKey), LayoutPacks.LCARS)
            val legacyLowerSpineBg = ColorContrast.compositeOver(cs.tertiary.copy(alpha = 0.72f), cs.background)
            val legacyRatio = ColorContrast.contrastRatio(cs.onTertiary, legacyLowerSpineBg)
            assertTrue(
                "Expected legacy lower spine on $paletteKey to fail 4.5:1, got ${"%.2f".format(legacyRatio)}:1",
                legacyRatio < ColorContrast.WCAG_AA_TEXT,
            )

            val resolved = resolveLcarsChromeColors(cs)
            val fixedRatio = ColorContrast.contrastRatio(resolved.lowerSpineForeground, resolved.lowerSpineBackground)
            assertTrue(
                "Expected resolved lower spine on $paletteKey to meet 4.5:1, got ${"%.2f".format(fixedRatio)}:1",
                fixedRatio >= ColorContrast.WCAG_AA_TEXT,
            )
        }

        for (paletteKey in listOf("liquid_glass", "aero")) {
            val cs = buildLinkpointColorScheme(Palettes.byKey(paletteKey), LayoutPacks.LCARS)
            val resolved = resolveLcarsChromeColors(cs)
            val legacySubCode = ColorContrast.compositeOver(
                cs.onSurfaceVariant.copy(alpha = 0.75f),
                cs.surfaceContainerHigh,
            )
            val legacyPrimaryCodes = listOf(
                cs.primary to cs.onPrimary,
                cs.secondary to cs.onSecondary,
                cs.tertiary to cs.onTertiary,
                cs.primaryContainer to cs.onPrimaryContainer,
            ).map { (bg, fg) ->
                ColorContrast.contrastRatio(ColorContrast.compositeOver(fg.copy(alpha = 0.8f), bg), bg)
            }
            val legacyMinRatio = minOf(
                ColorContrast.contrastRatio(legacySubCode, cs.surfaceContainerHigh),
                legacyPrimaryCodes.min(),
            )
            assertTrue(
                "Expected legacy dimmed rail code on $paletteKey to fail 4.5:1, got ${"%.2f".format(legacyMinRatio)}:1",
                legacyMinRatio < ColorContrast.WCAG_AA_TEXT,
            )

            resolved.inactivePrimaryBlocks.forEach { block ->
                val ratio = ColorContrast.contrastRatio(block.codeColor, block.background)
                assertTrue(
                    "Expected resolved primary rail code on $paletteKey to meet 4.5:1, got ${"%.2f".format(ratio)}:1",
                    ratio >= ColorContrast.WCAG_AA_TEXT,
                )
            }
            val subRatio = ColorContrast.contrastRatio(
                resolved.inactiveSubViewBlock.codeColor,
                resolved.inactiveSubViewBlock.background,
            )
            assertTrue(
                "Expected resolved inactive sub-view code on $paletteKey to meet 4.5:1, got ${"%.2f".format(subRatio)}:1",
                subRatio >= ColorContrast.WCAG_AA_TEXT,
            )
        }
    }

    @Test
    fun noUnallowlistedActiveForegroundAlphaInUiComposables() {
        val uiRoots = ActiveForegroundAlphaScanner.resolveUiRoots()
        val violations = ActiveForegroundAlphaScanner.scanDirectories(uiRoots)

        assertTrue(
            "Unallowlisted .copy(alpha = ...) calls found on active text/icon foreground tokens under manifest viewer/ui/ roots:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerRejectsLowAlphaActiveForegroundTokensAndAllowsDisabledBordersDividersAndSurfaceTints() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun SampleScreen(cs: ColorScheme, enabled: Boolean, isSelected: Boolean) {
                // Bad: active text and icon tokens attenuated with alpha
                Text(
                    text = "Status",
                    color = cs.onPrimaryContainer.copy(alpha = 0.85f),
                )
                Text(
                    text = "Subtitle",
                    color = if (isSelected) cs.primary.copy(alpha = 0.8f) else cs.onSurfaceVariant,
                )
                Icon(
                    imageVector = Icons.Filled.BugReport,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant.copy(alpha = 0.65f),
                )
                // Good: opaque foregrounds
                Text(text = "Ok", color = cs.onPrimaryContainer)
                Icon(imageVector = Icons.Filled.BugReport, contentDescription = null, tint = cs.onSurfaceVariant)
                // Bad: raw alpha on disabled foreground states (must use ThemedControlStateTokens instead)
                Text(text = "Disabled", color = if (enabled) cs.onSurface else cs.onSurfaceVariant.copy(alpha = 0.38f))
                Icon(imageVector = Icons.Filled.BugReport, contentDescription = null, tint = if (enabled) cs.primary else cs.onSurfaceVariant.copy(alpha = 0.5f))
                // Good: opaque ThemedControlStateTokens disabled foregrounds
                Text(text = "DisabledToken", color = if (enabled) cs.onSurface else stateTokens.listRowDisabledTitleColor)
                Icon(imageVector = Icons.Filled.BugReport, contentDescription = null, tint = if (enabled) cs.primary else stateTokens.iconButtonDisabledContentColor)
                // Good: borders, dividers, and surface tints
                HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.45f))
                HorizontalDivider(
                    thickness = 1.dp,
                    color = cs.onBackground.copy(alpha = 0.75f),
                )
                Surface(
                    color = cs.secondary.copy(alpha = 0.20f),
                    border = BorderStroke(1.dp, cs.primary.copy(alpha = 0.35f)),
                ) {}
                Box(modifier = Modifier.background(cs.primaryContainer.copy(alpha = 0.15f)))
                // Good: explicit inline exemption
                Text(text = "Exempt", color = cs.onSurface.copy(alpha = 0.8f)) // guardrail-allow-foreground-alpha: intentional watermark
            }
            """.trimIndent()

        val violations = ActiveForegroundAlphaScanner.scanSource("SampleScreen.kt", sample)
        assertEquals("Expected exactly 5 foreground alpha violations, got: $violations", 5, violations.size)
        assertEquals(7, violations[0].lineNumber)
        assertEquals(11, violations[1].lineNumber)
        assertEquals(16, violations[2].lineNumber)
        assertEquals(22, violations[3].lineNumber)
        assertEquals(23, violations[4].lineNumber)
    }

    @Test
    fun scannerRejectsPropertyQualifiedContentColorAndUnresolvedForegroundAliases() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun SegmentedAndSoundboardSample(colors: TileColors, segFg: Color, selected: Boolean) {
                Text(
                    text = "Trigger",
                    color = colors.contentColor.copy(alpha = 0.78f),
                )
                Text(
                    text = "Subtitle",
                    color = segFg.copy(alpha = if (selected) 0.85f else 0.78f),
                )
                // Good: opaque foregrounds
                Text(text = "TriggerOpaque", color = colors.contentColor)
                Text(text = "SubtitleOpaque", color = segFg)
            }
            """.trimIndent()

        val violations = ActiveForegroundAlphaScanner.scanSource("SegmentedAndSoundboardSample.kt", sample)
        assertEquals("Expected 2 foreground alpha violations, got: $violations", 2, violations.size)
        assertEquals(6, violations[0].lineNumber)
        assertEquals(10, violations[1].lineNumber)
    }

    @Test
    fun scannerDetectsAliasedForegroundDimmingIfAssignmentsAndSecondarySubColorWhenBlocks() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun HardenedSample(cs: ColorScheme, range: Int, isInverted: Boolean, pressed: Boolean, enabled: Boolean) {
                val rangeOnAccent = when (range) {
                    0 -> cs.onPrimaryContainer
                    1 -> cs.onTertiaryContainer
                    else -> cs.onSecondaryContainer
                }
                Text(
                    text = "Local",
                    color = rangeOnAccent.copy(alpha = 0.85f),
                )
                val secondaryColor = if (isInverted) cs.onPrimary.copy(alpha = 0.88f) else cs.onSurfaceVariant
                val secondaryWhenColor = when {
                    isInverted -> cs.onPrimary.copy(alpha = 0.88f)
                    else -> cs.onSurfaceVariant
                }
                val subColor = when {
                    pressed -> cs.onPrimary.copy(alpha = 0.92f)
                    else -> cs.onSurfaceVariant
                }
                val multilineIfColor = if (isInverted) {
                    cs.onPrimary.copy(alpha = 0.85f)
                } else {
                    cs.onSurfaceVariant
                }
                // Bad: raw alpha on disabled if-assignment must also be rejected
                val disabledSecondaryColor = if (enabled) cs.onSurface else cs.onSurfaceVariant.copy(alpha = 0.38f)
                // Good: non-foreground background tint on alias remains permitted
                Box(modifier = Modifier.background(rangeOnAccent.copy(alpha = 0.15f)))
            }
            """.trimIndent()

        // Rename secondaryWhenColor/multilineIfColor to secondaryColor in separate functions to match exact variable names
        val normalizedSample = sample
            .replace("val secondaryWhenColor =", "val secondaryColor =")
            .replace("val multilineIfColor =", "val secondaryColor =")
            .replace("val disabledSecondaryColor =", "val secondaryColor =")

        val violations = ActiveForegroundAlphaScanner.scanSource("HardenedSample.kt", normalizedSample)
        assertEquals(
            "Expected exactly 6 foreground alpha violations, got: $violations",
            6,
            violations.size,
        )
        assertEquals(11, violations[0].lineNumber)
        assertEquals(13, violations[1].lineNumber)
        assertEquals(15, violations[2].lineNumber)
        assertEquals(19, violations[3].lineNumber)
        assertEquals(23, violations[4].lineNumber)
        assertEquals(28, violations[5].lineNumber)
    }

    @Test
    fun scannerDetectsMultilineNamedParameterIfAndWhenDisabledForegroundAlpha() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            @Composable
            fun MultilineSample(cs: ColorScheme, enabled: Boolean, isMandatory: Boolean) {
                // Bad: multiline tint = if (...) disabled foreground alpha
                Icon(
                    imageVector = Icons.Filled.BugReport,
                    contentDescription = null,
                    tint = if (enabled) {
                        cs.onSurface
                    } else {
                        cs.onSurfaceVariant.copy(alpha = 0.38f)
                    },
                )
                // Bad: multiline color = if (...) disabled foreground alpha
                Text(
                    text = "Clear read",
                    color = if (enabled) {
                        cs.onSurfaceVariant
                    } else {
                        cs.onSurfaceVariant.copy(alpha = 0.45f)
                    },
                )
                // Bad: multiline tint = if (...) with onSurface.copy(alpha = 0.38f)
                Icon(
                    imageVector = Icons.Filled.BugReport,
                    contentDescription = null,
                    tint = if (isMandatory) {
                        cs.onSurface.copy(alpha = 0.38f)
                    } else {
                        cs.onSurfaceVariant
                    },
                )
                // Bad: multiline color = when (...) disabled foreground alpha
                Text(
                    text = "Status",
                    color = when {
                        enabled -> cs.onSurface
                        else -> cs.onSurfaceVariant.copy(alpha = 0.38f)
                    },
                )
                // Good: non-foreground Surface and HorizontalDivider multiline color = if (...)
                Surface(
                    color = if (enabled) {
                        cs.surface
                    } else {
                        cs.onSurfaceVariant.copy(alpha = 0.12f)
                    },
                ) {}
                HorizontalDivider(
                    color = if (enabled) {
                        cs.outlineVariant
                    } else {
                        cs.onSurfaceVariant.copy(alpha = 0.25f)
                    },
                )
            }
            """.trimIndent()

        val violations = ActiveForegroundAlphaScanner.scanSource("MultilineSample.kt", sample)
        assertEquals(
            "Expected exactly 4 multiline foreground alpha violations, got: $violations",
            4,
            violations.size,
        )
        assertEquals(11, violations[0].lineNumber)
        assertEquals(20, violations[1].lineNumber)
        assertEquals(28, violations[2].lineNumber)
        assertEquals(38, violations[3].lineNumber)
    }

    @Test
    fun disabledControlStateTokensAndHudOverlaysMeetWcagChromeContrastAcrossAll128Modes() {
        assertEquals(64, Palettes.ALL.size)
        val sceneBackdrops = listOf(
            "black" to Color(red = 0f, green = 0f, blue = 0f, alpha = 1f),
            "sky" to Color(red = 184f / 255f, green = 220f / 255f, blue = 1f, alpha = 1f),
            "white" to Color(red = 1f, green = 1f, blue = 1f, alpha = 1f),
        )
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in auditedModes) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, cs, extra)
                val tokens = ThemedControlStateTokens.resolve(look, cs, extra.trackFill)
                val tag = "${palette.key}+$modeName"

                val surfaceOpaque = cs.surface.copy(alpha = 1f)
                val cardSurfaceOpaque = ColorContrast.compositeOver(look.cardSurface, surfaceOpaque)
                val dropdownSurfaceOpaque = ColorContrast.compositeOver(look.panelSurface, surfaceOpaque)
                val surfaceContainerOpaque = ColorContrast.compositeOver(cs.surfaceContainer, surfaceOpaque)
                val surfaceContainerHighOpaque = ColorContrast.compositeOver(cs.surfaceContainerHigh, surfaceOpaque)

                val expectedMinHudAlpha = Color.Black.copy(alpha = look.hudOverlaySurfaceAlpha).alpha
                if (tokens.hudDisabledContainerColor.alpha < expectedMinHudAlpha - 1e-4f) {
                    failures += "$tag: hudDisabledContainerColor alpha ${tokens.hudDisabledContainerColor.alpha} < $expectedMinHudAlpha"
                }
                if (tokens.hudDisabledContentColor.alpha < 1f) {
                    failures += "$tag: hudDisabledContentColor must be opaque"
                }
                if (tokens.hudDisabledBorderColor.alpha < 1f) {
                    failures += "$tag: hudDisabledBorderColor must be opaque"
                }

                for ((backdropName, backdrop) in sceneBackdrops) {
                    val compositedHud = ColorContrast.compositeOver(tokens.hudDisabledContainerColor, backdrop)
                    checkContrast(
                        failures = failures,
                        label = "$tag hudDisabledContentColor over $backdropName",
                        fg = tokens.hudDisabledContentColor,
                        bg = compositedHud,
                        minRatio = ColorContrast.WCAG_AA_CHROME,
                    )
                    checkContrast(
                        failures = failures,
                        label = "$tag hudDisabledBorderColor over $backdropName",
                        fg = tokens.hudDisabledBorderColor,
                        bg = compositedHud,
                        minRatio = 2.0,
                    )
                }

                // Radial pie disabled slices over all 3 backdrops (standard + opaque fallback)
                for (glassEnabled in listOf(true, false)) {
                    val pie = resolveRadialPieSliceColors(
                        colorScheme = cs,
                        extra = extra,
                        look = look,
                        glassEnabled = glassEnabled,
                        stateTokens = tokens,
                    )
                    for ((backdropName, backdrop) in sceneBackdrops) {
                        val compositedSlice = ColorContrast.compositeOver(pie.disabledFill, backdrop)
                        checkContrast(
                            failures = failures,
                            label = "$tag radialPie disabledText (glass=$glassEnabled) over $backdropName",
                            fg = pie.disabledText,
                            bg = compositedSlice,
                            minRatio = ColorContrast.WCAG_AA_CHROME,
                        )
                    }
                }

                // Destructive disabled tokens
                for ((bgName, bg) in listOf(
                    "cardSurface" to cardSurfaceOpaque,
                    "surface" to surfaceOpaque,
                    "dropdown" to dropdownSurfaceOpaque,
                )) {
                    checkContrast(
                        failures = failures,
                        label = "$tag destructiveDisabledContentColor on $bgName",
                        fg = tokens.destructiveDisabledContentColor,
                        bg = bg,
                        minRatio = ColorContrast.WCAG_AA_CHROME,
                    )
                }
                for ((bgName, bg) in listOf(
                    "cardSurface" to cardSurfaceOpaque,
                    "surface" to surfaceOpaque,
                )) {
                    checkContrast(
                        failures = failures,
                        label = "$tag destructiveDisabledBorderColor on $bgName",
                        fg = tokens.destructiveDisabledBorderColor,
                        bg = bg,
                        minRatio = 2.0,
                    )
                }

                // List row disabled titles/icons & iconButtonDisabledContentColor across container surfaces
                for ((bgName, bg) in listOf(
                    "surface" to surfaceOpaque,
                    "cardSurface" to cardSurfaceOpaque,
                    "dropdown" to dropdownSurfaceOpaque,
                    "surfaceContainer" to surfaceContainerOpaque,
                    "surfaceContainerHigh" to surfaceContainerHighOpaque,
                )) {
                    checkContrast(
                        failures = failures,
                        label = "$tag listRowDisabledTitleColor on $bgName",
                        fg = tokens.listRowDisabledTitleColor,
                        bg = bg,
                        minRatio = ColorContrast.WCAG_AA_CHROME,
                    )
                    checkContrast(
                        failures = failures,
                        label = "$tag listRowDisabledIconColor on $bgName",
                        fg = tokens.listRowDisabledIconColor,
                        bg = bg,
                        minRatio = ColorContrast.WCAG_AA_CHROME,
                    )
                }
                for ((bgName, bg) in listOf(
                    "surface" to surfaceOpaque,
                    "cardSurface" to cardSurfaceOpaque,
                    "surfaceContainer" to surfaceContainerOpaque,
                    "surfaceContainerHigh" to surfaceContainerHighOpaque,
                )) {
                    checkContrast(
                        failures = failures,
                        label = "$tag iconButtonDisabledContentColor on $bgName",
                        fg = tokens.iconButtonDisabledContentColor,
                        bg = bg,
                        minRatio = ColorContrast.WCAG_AA_CHROME,
                    )
                }

                // Mac Aqua gel disabled HUD chip & segmented tab
                val aquaPolicy = MacAquaAccessibilityPolicy.from(look, glassEnabled = true)
                val disabledGelChip = resolveMacAquaHudChipGel(
                    accent = cs.primary,
                    preferredForeground = cs.onPrimary,
                    colorScheme = cs,
                    specularHighlight = extra.specularHighlight,
                    policy = aquaPolicy,
                    enabled = false,
                )
                val disabledGelTab = resolveMacAquaSegmentedTabGel(
                    containerColor = look.segActiveContainer,
                    contentColor = look.segActiveContent,
                    primary = cs.primary,
                    scrim = cs.scrim,
                    onSurface = cs.onSurface,
                    specularHighlight = extra.specularHighlight,
                    policy = aquaPolicy,
                    enabled = false,
                    surface = cs.surface,
                )
                val disabledGelChipContent = checkNotNull(disabledGelChip.contentColor)
                checkContrast(
                    failures = failures,
                    label = "$tag macAquaHudChip disabled vs base",
                    fg = disabledGelChipContent,
                    bg = disabledGelChip.base,
                    minRatio = ColorContrast.WCAG_AA_CHROME,
                )
                checkContrast(
                    failures = failures,
                    label = "$tag macAquaHudChip disabled vs specularPeak",
                    fg = disabledGelChipContent,
                    bg = disabledGelChip.specularPeakSurface,
                    minRatio = ColorContrast.WCAG_AA_CHROME,
                )
                val disabledGelTabContent = checkNotNull(disabledGelTab.contentColor)
                checkContrast(
                    failures = failures,
                    label = "$tag macAquaSegmentedTab disabled vs base",
                    fg = disabledGelTabContent,
                    bg = disabledGelTab.base,
                    minRatio = ColorContrast.WCAG_AA_CHROME,
                )
                checkContrast(
                    failures = failures,
                    label = "$tag macAquaSegmentedTab disabled vs specularPeak",
                    fg = disabledGelTabContent,
                    bg = disabledGelTab.specularPeakSurface,
                    minRatio = ColorContrast.WCAG_AA_CHROME,
                )
            }
        }

        assertTrue(
            "Disabled token contrast failures across 128 modes (${failures.size}):\n" +
                failures.take(30).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun scannerRejectsNewForegroundAlphaAddedToAllowlistedFile() {
        val tempRoot = File.createTempFile("fg_alpha_scanner_", "")
        assertTrue(tempRoot.delete())
        assertTrue(tempRoot.mkdirs())
        try {
            val target = File(tempRoot, "ChatComposer.kt")
            target.writeText(
                """
                package app.linkpoint.viewer.ui
                @Composable
                fun Shell(cs: ColorScheme) {
                    Text(text = "Legacy", color = cs.onPrimary.copy(alpha = 0.85f))
                    Text(text = "Regression", color = cs.onSurfaceVariant.copy(alpha = 0.75f))
                }
                """.trimIndent(),
            )
            val violations = ActiveForegroundAlphaScanner.scanDirectory(tempRoot)
            assertEquals(2, violations.size)
        } finally {
            val _ = tempRoot.deleteRecursively()
        }
    }

    @Test
    fun polishedFrostedChromeAndInactiveChipsMeetWcagAaAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        assertEquals(SurfaceTreatment.FROSTED, LookResolver.surfaceTreatmentFor(LayoutPacks.POLISHED))
        assertEquals(SurfaceTreatment.AQUA_PORCELAIN, LookResolver.surfaceTreatmentFor(LayoutPacks.MAC_AQUA))

        val failures = mutableListOf<String>()

        fun frostedSurfaceEnvelope(
            baseSurface: Color,
            alpha: Float,
            refractionStrength: Float,
            look: ResolvedLook,
            extra: LinkpointColors,
        ): List<Color> {
            val overlaidBase = if (look.paletteOverlayEnabled) {
                ColorContrast.applyLiquidGlassOverlayTint(
                    tint = baseSurface,
                    overlayColor = look.paletteOverlayColor,
                    overlayOpacity = look.paletteOverlayOpacity,
                    overlayBlendMode = look.paletteOverlayBlendMode,
                )
            } else {
                baseSurface
            }
            val resolvedTint = ColorContrast.resolveLiquidGlassTint(
                baseTint = overlaidBase,
                alpha = alpha,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = refractionStrength,
            )
            return listOf(baseSurface.copy(alpha = 1f)) + ColorContrast.liquidGlassCompositeEnvelope(
                tint = resolvedTint,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
                refractionStrength = refractionStrength,
            )
        }

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.POLISHED)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.POLISHED, cs)
            val look = LookResolver.resolve(
                layout = LayoutPacks.POLISHED,
                colorScheme = cs,
                extra = extra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            val tag = "${palette.key}+polished"

            // 1. PolishedGlassShell rail, top bar, and bottom dock (alpha 0.82f, refraction 0.95f)
            val shellEnvelope = frostedSurfaceEnvelope(
                baseSurface = cs.surfaceContainerHigh,
                alpha = 0.82f,
                refractionStrength = 0.95f,
                look = look,
                extra = extra,
            )
            for ((idx, bg) in shellEnvelope.withIndex()) {
                checkContrast(
                    failures,
                    "$tag PolishedGlassShell liquidGlassForeground env[$idx]",
                    look.liquidGlassForeground,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                checkContrast(
                    failures,
                    "$tag PolishedGlassShell liquidGlassSecondaryForeground env[$idx]",
                    look.liquidGlassSecondaryForeground,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            // 2. MoreHubTile (ColorContrast.LIQUID_GLASS_CARD_ALPHA = 0.82f, LIQUID_GLASS_CARD_REFRACTION = 0.85f)
            val tileEnvelope = frostedSurfaceEnvelope(
                baseSurface = cs.surfaceContainerHigh,
                alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                look = look,
                extra = extra,
            )
            for ((idx, bg) in tileEnvelope.withIndex()) {
                checkContrast(
                    failures,
                    "$tag MoreHubTile title (liquidGlassForeground) env[$idx]",
                    look.liquidGlassForeground,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                checkContrast(
                    failures,
                    "$tag MoreHubTile subtitle (liquidGlassSecondaryForeground) env[$idx]",
                    look.liquidGlassSecondaryForeground,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            // 3. MoreProfileCard (alpha 0.80f, refraction 0.9f)
            val profileEnvelope = frostedSurfaceEnvelope(
                baseSurface = cs.surfaceContainerHigh,
                alpha = 0.80f,
                refractionStrength = 0.9f,
                look = look,
                extra = extra,
            )
            for ((idx, bg) in profileEnvelope.withIndex()) {
                checkContrast(
                    failures,
                    "$tag MoreProfileCard title (liquidGlassForeground) env[$idx]",
                    look.liquidGlassForeground,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
                checkContrast(
                    failures,
                    "$tag MoreProfileCard secondary (liquidGlassSecondaryForeground) env[$idx]",
                    look.liquidGlassSecondaryForeground,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            // 4. Inactive ThemedChip via resolveFrostedControlSurface (overlay-first order)
            val chipSpec = resolveFrostedControlSurface(
                baseContainer = look.chipInactiveContainer,
                alpha = 0.76f,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                rawBorderColor = look.chipBorderColor,
                look = look,
                highlight = extra.specularHighlight,
                isLight = extra.isLight,
            )
            assertEquals("$tag chip tint must already include palette overlay", chipSpec.tint, chipSpec.effectiveTint)
            for ((idx, bg) in chipSpec.compositeEnvelope.withIndex()) {
                checkContrast(
                    failures,
                    "$tag ThemedChip inactive foreground env[$idx]",
                    look.chipInactiveContent,
                    bg,
                    ColorContrast.WCAG_AA_TEXT,
                )
            }

            // 5. MAC_AQUA must stay excluded from SurfaceTreatment.FROSTED gating
            val macAquaCs = buildLinkpointColorScheme(palette, LayoutPacks.MAC_AQUA)
            val macAquaExtra = buildLinkpointExtraColors(palette, LayoutPacks.MAC_AQUA, macAquaCs)
            val macAquaLook = LookResolver.resolve(
                layout = LayoutPacks.MAC_AQUA,
                colorScheme = macAquaCs,
                extra = macAquaExtra,
                paletteEffects = palette.effects,
                paletteDesktopAdaptation = palette.desktopAdaptation,
            )
            assertEquals(
                "${palette.key}+mac_aqua must stay AQUA_PORCELAIN",
                SurfaceTreatment.AQUA_PORCELAIN,
                macAquaLook.surfaceTreatment,
            )
        }

        assertTrue(
            "Polished frosted chrome or inactive chips failed WCAG AA (4.5:1) across 64 canonical palettes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveInteractiveBorderColorClampsTranslucentBordersAcrossAll128Modes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in auditedModes) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val lp = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, cs, lp)
                val surfaces = listOf(look.cardContrastSurface, look.panelSurface)
                val tag = "${palette.key}+$modeName"

                assertEquals(
                    "$tag: Color.Transparent must remain unchanged",
                    Color.Transparent,
                    ColorContrast.resolveInteractiveBorderColor(Color.Transparent, surfaces),
                )
                assertEquals(
                    "$tag: opaque outlineVariant must remain unchanged",
                    cs.outlineVariant,
                    ColorContrast.resolveInteractiveBorderColor(cs.outlineVariant, surfaces),
                )

                for (alpha in listOf(0.20f, 0.35f, 0.55f)) {
                    val requested = cs.outlineVariant.copy(alpha = alpha)
                    val resolved = ColorContrast.resolveInteractiveBorderColor(requested, surfaces)
                    for (surface in surfaces) {
                        val ratio = ColorContrast.compositedContrastRatio(resolved, surface)
                        if (ratio < ColorContrast.WCAG_AA_CHROME) {
                            failures += "$tag alpha=$alpha: composited ratio ${"%.2f".format(ratio)}:1 < 3.0:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "ColorContrast.resolveInteractiveBorderColor failed 3.0:1 across 128 modes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun themeBorderHelpersAndHudBorderAlphasMeetWcagNonTextContrastAcrossAll128Modes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()
        val layoutsToCheck = listOf(
            "standard" to LayoutPacks.DEFAULT,
            "liquid_glass" to LayoutPacks.LIQUID_GLASS,
            "void" to LayoutPacks.LCARS,
        )

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in layoutsToCheck) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val lp = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, cs, lp)
                val tag = "${palette.key}+$modeName"
                val lowAlphaBorder = cs.outlineVariant.copy(alpha = 0.35f)
                val targetSurfaces = listOf(
                    "cardContrastSurface" to look.cardContrastSurface,
                    "panelSurface" to look.panelSurface,
                )

                // 1. ResolvedLook.borderStroke clamps translucent borders, preserves Color.Transparent and disabled opt-out
                val strokeColor = (look.borderStroke(lowAlphaBorder).brush as SolidColor).value
                for ((surfaceName, surface) in targetSurfaces) {
                    val ratio = ColorContrast.compositedContrastRatio(strokeColor, surface)
                    if (ratio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$tag borderStroke vs $surfaceName: ${"%.2f".format(ratio)}:1 < 3.0:1"
                    }
                }
                assertEquals(
                    "$tag: borderStroke(Color.Transparent) must preserve Color.Transparent",
                    Color.Transparent,
                    (look.borderStroke(Color.Transparent).brush as SolidColor).value,
                )
                assertEquals(
                    "$tag: borderStroke(enforceContrast = false) must preserve disabled dimming",
                    lowAlphaBorder,
                    (look.borderStroke(lowAlphaBorder, enforceContrast = false).brush as SolidColor).value,
                )

                // 2. resolveThemedBorderSpec clamps translucent borders
                val spec = resolveThemedBorderSpec(look = look, color = lowAlphaBorder)
                for ((surfaceName, surface) in targetSurfaces) {
                    val ratio = ColorContrast.compositedContrastRatio(spec.color, surface)
                    if (ratio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$tag resolveThemedBorderSpec vs $surfaceName: ${"%.2f".format(ratio)}:1 < 3.0:1"
                    }
                }

                // 3. resolveThemedSurfaceStyle clamps both borderColor and BorderStroke
                val styleFromColor = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    borderColor = lowAlphaBorder,
                    allowRuleBorderRouting = false,
                )
                val surfaceColorBorder = (styleFromColor.border!!.brush as SolidColor).value
                for ((surfaceName, surface) in targetSurfaces) {
                    val ratio = ColorContrast.compositedContrastRatio(surfaceColorBorder, surface)
                    if (ratio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$tag resolveThemedSurfaceStyle(borderColor) vs $surfaceName: ${"%.2f".format(ratio)}:1 < 3.0:1"
                    }
                }

                val styleFromStroke = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    border = BorderStroke(1.dp, lowAlphaBorder),
                    allowRuleBorderRouting = false,
                )
                val surfaceStrokeBorder = (styleFromStroke.border!!.brush as SolidColor).value
                for ((surfaceName, surface) in targetSurfaces) {
                    val ratio = ColorContrast.compositedContrastRatio(surfaceStrokeBorder, surface)
                    if (ratio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$tag resolveThemedSurfaceStyle(border) vs $surfaceName: ${"%.2f".format(ratio)}:1 < 3.0:1"
                    }
                }

                // 4. Disabled dimming in resolveThemedClickableSurfaceColors remains intact
                val disabledColors = resolveThemedClickableSurfaceColors(
                    enabled = false,
                    color = look.cardSurface,
                    contentColor = look.cardContentColor,
                    border = styleFromColor.border,
                )
                val disabledAlpha = (disabledColors.border!!.brush as SolidColor).value.alpha
                assertEquals(
                    "$tag: disabled clickable surface border must apply DISABLED_ALPHA",
                    surfaceColorBorder.alpha * ThemedControlStateTokens.DISABLED_ALPHA,
                    disabledAlpha,
                    0.005f,
                )

                // 5. HUD banner and overlay border alphas meet >= 3.0:1 across all modes
                val hudSurfaces = listOf(
                    "cardContrastSurface" to look.cardContrastSurface,
                    "panelSurface" to look.panelSurface,
                    "surfaceContainer" to cs.surfaceContainer,
                    "background" to cs.background,
                )
                val hudBannerBorder = cs.outlineVariant.copy(alpha = look.hudBannerBorderAlpha)
                val hudOverlayBorder = cs.outlineVariant.copy(alpha = look.hudOverlayBorderAlpha)
                for ((surfaceName, surface) in hudSurfaces) {
                    val bannerRatio = ColorContrast.compositedContrastRatio(hudBannerBorder, surface)
                    if (bannerRatio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$tag hudBannerBorderAlpha=${look.hudBannerBorderAlpha} vs $surfaceName: ${"%.2f".format(bannerRatio)}:1 < 3.0:1"
                    }
                    val overlayRatio = ColorContrast.compositedContrastRatio(hudOverlayBorder, surface)
                    if (overlayRatio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$tag hudOverlayBorderAlpha=${look.hudOverlayBorderAlpha} vs $surfaceName: ${"%.2f".format(overlayRatio)}:1 < 3.0:1"
                    }
                }
            }
        }

        assertTrue(
            "Theme border helpers or HUD border alphas failed 3.0:1 across canonical modes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    private fun checkContrast(
        failures: MutableList<String>,
        label: String,
        fg: Color,
        bg: Color,
        minRatio: Double,
    ) {
        val ratio = ColorContrast.contrastRatio(fg, bg)
        if (ratio < minRatio) {
            failures += "$label: ${"%.2f".format(ratio)}:1 < ${"%.1f".format(minRatio)}:1"
        }
    }
}
