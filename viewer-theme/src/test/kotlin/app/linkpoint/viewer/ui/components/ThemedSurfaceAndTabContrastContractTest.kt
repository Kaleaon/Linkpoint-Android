package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.IconButtonColors
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.TonalSurfaceTier
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor
import app.linkpoint.viewer.theme.resolveTonalSurfaceTier
import app.linkpoint.viewer.theme.subtleContainerTint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM 64-palette contract tests for [resolveThemedSurfaceStyle] and [resolveThemedTabColors]
 * verifying [ResolvedLook.textFloor] / [ResolvedLook.chromeFloor] enforcement in both standard and
 * high-contrast modes plus single-pass Frutiger Aero gloss ownership.
 */
class ThemedSurfaceAndTabContrastContractTest {

    @Test
    fun resolveThemedSurfaceStyleHonorsLookTextFloorAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val packs = listOf(LayoutPacks.DEFAULT, LayoutPacks.FRUTIGER_AERO, LayoutPacks.LIQUID_GLASS, LayoutPacks.METRO)
        val nonCardRoles = listOf(
            ThemedSurfaceRole.VIEWPORT_OVERLAY,
            ThemedSurfaceRole.PANEL,
            ThemedSurfaceRole.TILE,
            ThemedSurfaceRole.BADGE,
        )
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (pack in packs) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val expectedFloor = look.textFloor
                    val tag = "${palette.key}×${pack.key}(hc=$highContrast)"

                    for (role in nonCardRoles) {
                        val style = resolveThemedSurfaceStyle(look = look, colorScheme = cs, role = role)
                        val contrastBg = when {
                            style.containerColor == Color.Transparent -> cs.surface
                            style.containerColor.alpha < 1f -> style.containerColor.compositeOver(cs.surface)
                            else -> style.containerColor
                        }
                        val ratio = ColorContrast.contrastRatio(style.contentColor, contrastBg)
                        if (ratio < expectedFloor - epsilon) {
                            failures += "$tag role=$role ratio=${"%.2f".format(ratio)}:1 < $expectedFloor:1"
                        }
                    }

                    for ((label, customContainer) in listOf(
                        "primaryContainer" to cs.primaryContainer,
                        "surfaceContainerHigh" to cs.surfaceContainerHigh,
                    )) {
                        val style = resolveThemedSurfaceStyle(
                            look = look,
                            colorScheme = cs,
                            role = ThemedSurfaceRole.CARD,
                            containerColor = customContainer,
                            allowNeutralCardFillNormalization = false,
                        )
                        val contrastBg = if (style.containerColor.alpha < 1f) {
                            style.containerColor.compositeOver(cs.surface)
                        } else {
                            style.containerColor
                        }
                        val ratio = ColorContrast.contrastRatio(style.contentColor, contrastBg)
                        if (ratio < expectedFloor - epsilon) {
                            failures += "$tag customCard($label) ratio=${"%.2f".format(ratio)}:1 < $expectedFloor:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "resolveThemedSurfaceStyle look.textFloor failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveThemedTabColorsHonorsLookFloorsAndSinglePassAeroGlossAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aeroPack)
            val extra = buildLinkpointExtraColors(palette, aeroPack, cs)
            val highlight = ColorContrast.specularHighlightFor(cs, extra)

            // Standard Aero mode (4.5:1 text, 3.0:1 chrome)
            val stdLook = LookResolver.resolve(aeroPack, cs, extra, highContrast = false)
            val stdRow = resolveThemedTabRowStyle(look = stdLook, colorScheme = cs)
            val glossedRow = ColorContrast.aeroGlossCompositedSurface(stdRow.containerColor, highlight)
            val glossedSelected = ColorContrast.aeroGlossCompositedSurface(cs.primaryContainer, highlight)

            val nested = resolveThemedTabColors(
                look = stdLook,
                colorScheme = cs,
                selectedContentColor = stdRow.contentColor,
                unselectedContentColor = cs.onSurfaceVariant,
                tabRowContainerColor = stdRow.containerColor,
                selectedContainerColor = cs.primaryContainer,
                inAeroGlossHost = true,
                specularHighlight = highlight,
                selected = true,
                enabled = true,
            )
            assertFalse("${palette.key} nested selected tab must not apply second gloss", nested.applyAeroTabGloss)
            assertNotNull("${palette.key} nested selected tab must supply active tint", nested.selectedAeroTintColor)
            assertNotNull("${palette.key} nested selected tab must supply active rim", nested.selectedAeroRimColor)

            val nestedSelRatio = ColorContrast.contrastRatio(nested.selectedContentColor, cs.primaryContainer)
            val nestedUnselBase = ColorContrast.contrastRatio(nested.unselectedContentColor, stdRow.containerColor)
            val nestedUnselGloss = ColorContrast.contrastRatio(nested.unselectedContentColor, glossedRow)
            if (nestedSelRatio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                failures += "${palette.key} std nested selected ${"%.2f".format(nestedSelRatio)}:1 < 4.5:1"
            }
            if (nestedUnselBase < ColorContrast.WCAG_AA_TEXT - epsilon || nestedUnselGloss < ColorContrast.WCAG_AA_TEXT - epsilon) {
                failures += "${palette.key} std custom unselected (${"%.2f".format(nestedUnselBase)}:1 / ${"%.2f".format(nestedUnselGloss)}:1) < 4.5:1"
            }

            val standalone = resolveThemedTabColors(
                look = stdLook,
                colorScheme = cs,
                selectedContentColor = stdRow.contentColor,
                unselectedContentColor = cs.onSurfaceVariant,
                tabRowContainerColor = Color.Transparent,
                selectedContainerColor = cs.primaryContainer,
                inAeroGlossHost = false,
                specularHighlight = highlight,
                selected = true,
                enabled = true,
            )
            assertTrue("${palette.key} standalone selected tab must apply Aero gloss", standalone.applyAeroTabGloss)
            assertNull("${palette.key} standalone selected tab must not apply non-gloss tint", standalone.selectedAeroTintColor)
            val standaloneSelGloss = ColorContrast.contrastRatio(standalone.selectedContentColor, glossedSelected)
            if (standaloneSelGloss < ColorContrast.WCAG_AA_TEXT - epsilon) {
                failures += "${palette.key} std standalone selected gloss ${"%.2f".format(standaloneSelGloss)}:1 < 4.5:1"
            }

            // High-contrast mode (7.0:1 text, gloss downgraded to STANDARD)
            val hcCs = buildLinkpointColorScheme(palette, aeroPack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, aeroPack, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(aeroPack, hcCs, hcExtra, highContrast = true)
            val hcRow = resolveThemedTabRowStyle(look = hcLook, colorScheme = hcCs)
            val hcTab = resolveThemedTabColors(
                look = hcLook,
                colorScheme = hcCs,
                selectedContentColor = hcCs.onSurface,
                unselectedContentColor = hcCs.onSurfaceVariant,
                tabRowContainerColor = hcRow.containerColor,
                selectedContainerColor = hcCs.primaryContainer,
                inAeroGlossHost = false,
                specularHighlight = ColorContrast.specularHighlightFor(hcCs, hcExtra),
                selected = true,
                enabled = true,
            )
            assertFalse("${palette.key} hc tab must not apply gloss", hcTab.applyAeroTabGloss)
            assertNull("${palette.key} hc tab must not apply Aero tint", hcTab.selectedAeroTintColor)
            val hcSelRatio = ColorContrast.contrastRatio(hcTab.selectedContentColor, hcRow.containerColor)
            val hcUnselRatio = ColorContrast.contrastRatio(hcTab.unselectedContentColor, hcRow.containerColor)
            if (hcSelRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon) {
                failures += "${palette.key} hc selected ${"%.2f".format(hcSelRatio)}:1 < 7.0:1"
            }
            if (hcUnselRatio < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon) {
                failures += "${palette.key} hc custom unselected ${"%.2f".format(hcUnselRatio)}:1 < 7.0:1"
            }
        }

        assertTrue(
            "resolveThemedTabColors failures (${failures.size}):\n" + failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveThemedSurfaceTonalCardSteppingAndContrastAcrossAll64Palettes() {
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            for (palette in Palettes.ALL) {
                for (pack in LayoutPacks.ALL) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val tag = "${palette.key}/${pack.key}/hc=$highContrast"

                    val baseFill = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = null,
                        parentTonalTier = TonalSurfaceTier.BASE,
                    )
                    val highFill = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = null,
                        parentTonalTier = TonalSurfaceTier.HIGH,
                    )
                    val stdFill = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = null,
                        parentTonalTier = TonalSurfaceTier.STANDARD,
                    )

                    assertEquals("$tag BASE must keep look.cardSurface", look.cardSurface, baseFill)

                    if (pack.look.card == CardStyle.TONAL && !highContrast) {
                        assertEquals("$tag HIGH parent must step to surfaceContainer", cs.surfaceContainer, highFill)
                        assertEquals("$tag STANDARD parent must step to surfaceContainerLow", cs.surfaceContainerLow, stdFill)
                        assertEquals(
                            "$tag panelSurface must classify as HIGH",
                            TonalSurfaceTier.HIGH,
                            resolveTonalSurfaceTier(look.panelSurface, cs),
                        )
                        assertEquals(
                            "$tag HIGH-parent child tier must be STANDARD",
                            TonalSurfaceTier.STANDARD,
                            resolveThemedSurfaceChildTonalTier(look, cs, ThemedSurfaceRole.CARD, null, highFill, TonalSurfaceTier.HIGH),
                        )
                        assertEquals(
                            "$tag STANDARD-parent child tier must be LOW",
                            TonalSurfaceTier.LOW,
                            resolveThemedSurfaceChildTonalTier(look, cs, ThemedSurfaceRole.CARD, null, stdFill, TonalSurfaceTier.STANDARD),
                        )

                        val (highStyle, highPolicy) = resolveThemedSurfacePolicy(
                            look = look,
                            colorScheme = cs,
                            glassEnabled = false,
                            role = ThemedSurfaceRole.CARD,
                            parentTonalTier = TonalSurfaceTier.HIGH,
                        )
                        val highCardPolicy = resolveThemedCardSurfacePolicy(
                            look = look,
                            colorScheme = cs,
                            glassEnabled = false,
                            parentTonalTier = TonalSurfaceTier.HIGH,
                        )
                        val (nestedStyle, _) = resolveThemedSurfacePolicy(
                            look = look,
                            colorScheme = cs,
                            glassEnabled = false,
                            role = ThemedSurfaceRole.CARD,
                            parentTonalTier = TonalSurfaceTier.STANDARD,
                        )
                        assertEquals("$tag policy surfaceColor must be surfaceContainer", cs.surfaceContainer, highCardPolicy.surfaceColor)
                        assertNull("$tag tonal stepped card must stay borderless", highPolicy.surfaceBorder)
                        assertNull("$tag tonal stepped card policy must stay borderless", highCardPolicy.surfaceBorder)
                        assertEquals("$tag tonal stepped card tonalElevation must be 0.dp", 0.dp, highCardPolicy.tonalElevation)

                        if (cs.surfaceContainer != cs.surfaceContainerHigh) {
                            assertNotEquals("$tag stepped card must differ from surfaceContainerHigh host", cs.surfaceContainerHigh, highFill)
                        }
                        if (cs.surfaceContainer != cs.surfaceContainerHighest) {
                            assertNotEquals("$tag stepped card must differ from chipInactiveContainer", look.chipInactiveContainer, highFill)
                            assertNotEquals("$tag stepped card must differ from inputContainer", look.inputContainer, highFill)
                        }

                        val steppedRatio = ColorContrast.contrastRatio(highStyle.contentColor, highStyle.containerColor)
                        if (steppedRatio < look.textFloor - epsilon) {
                            failures += "$tag stepped surfaceContainer ratio=${"%.2f".format(steppedRatio)} < ${look.textFloor}"
                        }
                        val nestedRatio = ColorContrast.contrastRatio(nestedStyle.contentColor, nestedStyle.containerColor)
                        if (nestedRatio < look.textFloor - epsilon) {
                            failures += "$tag nested surfaceContainerLow ratio=${"%.2f".format(nestedRatio)} < ${look.textFloor}"
                        }
                    } else {
                        assertEquals("$tag non-tonal/HC HIGH parent must keep look.cardSurface", look.cardSurface, highFill)
                        assertEquals("$tag non-tonal/HC STANDARD parent must keep look.cardSurface", look.cardSurface, stdFill)
                    }
                }
            }
        }

        assertTrue(
            "Tonal stepping contrast failures (${failures.size}):\n" + failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveThemedSurfaceTonalTileSteppingAndSameTierFillNormalizationAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            for (palette in Palettes.ALL) {
                for (pack in LayoutPacks.ALL) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val tag = "${palette.key}/${pack.key}/hc=$highContrast"

                    val tileBase = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.TILE,
                        containerColor = null,
                        parentTonalTier = TonalSurfaceTier.BASE,
                    )
                    val tileLow = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.TILE,
                        containerColor = null,
                        parentTonalTier = TonalSurfaceTier.LOW,
                    )
                    val tileHigh = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.TILE,
                        containerColor = null,
                        parentTonalTier = TonalSurfaceTier.HIGH,
                    )
                    val tileHighest = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.TILE,
                        containerColor = null,
                        parentTonalTier = TonalSurfaceTier.HIGHEST,
                    )
                    val tileStandard = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.TILE,
                        containerColor = null,
                        parentTonalTier = TonalSurfaceTier.STANDARD,
                    )

                    assertEquals("$tag TILE BASE must keep look.tileSurface", look.tileSurface, tileBase)
                    assertEquals("$tag TILE LOW must keep look.tileSurface", look.tileSurface, tileLow)
                    assertEquals("$tag TILE HIGH must keep look.tileSurface", look.tileSurface, tileHigh)
                    assertEquals("$tag TILE HIGHEST must keep look.tileSurface", look.tileSurface, tileHighest)

                    val explicitHighCard = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = cs.surfaceContainerHigh,
                        parentTonalTier = TonalSurfaceTier.HIGH,
                    )
                    val explicitHighTile = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.TILE,
                        containerColor = cs.surfaceContainerHigh,
                        parentTonalTier = TonalSurfaceTier.HIGH,
                    )
                    val explicitStdTile = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.TILE,
                        containerColor = cs.surfaceContainer,
                        parentTonalTier = TonalSurfaceTier.STANDARD,
                    )

                    if (pack.look.card == CardStyle.TONAL && !highContrast) {
                        val highIsSemantic = isSemanticContainerRoleColor(cs.surfaceContainerHigh, cs)
                        val stdIsSemantic = isSemanticContainerRoleColor(cs.surfaceContainer, cs)

                        assertEquals("$tag TILE STANDARD must step to surfaceContainerLow", cs.surfaceContainerLow, tileStandard)
                        if (highIsSemantic) {
                            assertEquals("$tag semantic-aliased surfaceContainerHigh CARD must stay unchanged", cs.surfaceContainerHigh, explicitHighCard)
                            assertEquals("$tag semantic-aliased surfaceContainerHigh TILE must stay unchanged", cs.surfaceContainerHigh, explicitHighTile)
                        } else {
                            assertEquals("$tag explicit surfaceContainerHigh CARD in HIGH must normalize to surfaceContainer", cs.surfaceContainer, explicitHighCard)
                            assertEquals("$tag explicit surfaceContainerHigh TILE in HIGH must normalize to surfaceContainer", cs.surfaceContainer, explicitHighTile)
                            assertEquals(
                                "$tag normalized HIGH-parent CARD child tier must be STANDARD",
                                TonalSurfaceTier.STANDARD,
                                resolveThemedSurfaceChildTonalTier(
                                    look = look,
                                    colorScheme = cs,
                                    role = ThemedSurfaceRole.CARD,
                                    containerColor = cs.surfaceContainerHigh,
                                    resolvedContainerColor = explicitHighCard,
                                    parentTonalTier = TonalSurfaceTier.HIGH,
                                ),
                            )
                        }
                        if (stdIsSemantic) {
                            assertEquals("$tag semantic-aliased surfaceContainer TILE must stay unchanged", cs.surfaceContainer, explicitStdTile)
                        } else {
                            assertEquals("$tag explicit surfaceContainer TILE in STANDARD must normalize to surfaceContainerLow", cs.surfaceContainerLow, explicitStdTile)
                            assertEquals(
                                "$tag normalized STANDARD-parent TILE child tier must be LOW",
                                TonalSurfaceTier.LOW,
                                resolveThemedSurfaceChildTonalTier(
                                    look = look,
                                    colorScheme = cs,
                                    role = ThemedSurfaceRole.TILE,
                                    containerColor = cs.surfaceContainer,
                                    resolvedContainerColor = explicitStdTile,
                                    parentTonalTier = TonalSurfaceTier.STANDARD,
                                ),
                            )
                        }
                        assertEquals(
                            "$tag stepped STANDARD-parent TILE child tier must be LOW",
                            TonalSurfaceTier.LOW,
                            resolveThemedSurfaceChildTonalTier(
                                look = look,
                                colorScheme = cs,
                                role = ThemedSurfaceRole.TILE,
                                containerColor = null,
                                resolvedContainerColor = tileStandard,
                                parentTonalTier = TonalSurfaceTier.STANDARD,
                            ),
                        )

                        // Opt-out via allowNeutralCardFillNormalization = false must keep caller color unchanged.
                        assertEquals(
                            "$tag opt-out CARD in HIGH must preserve surfaceContainerHigh",
                            cs.surfaceContainerHigh,
                            resolveThemedSurfaceContainerColor(
                                look = look,
                                colorScheme = cs,
                                role = ThemedSurfaceRole.CARD,
                                containerColor = cs.surfaceContainerHigh,
                                allowNeutralCardFillNormalization = false,
                                parentTonalTier = TonalSurfaceTier.HIGH,
                            ),
                        )
                        assertEquals(
                            "$tag opt-out TILE in STANDARD must preserve surfaceContainer",
                            cs.surfaceContainer,
                            resolveThemedSurfaceContainerColor(
                                look = look,
                                colorScheme = cs,
                                role = ThemedSurfaceRole.TILE,
                                containerColor = cs.surfaceContainer,
                                allowNeutralCardFillNormalization = false,
                                parentTonalTier = TonalSurfaceTier.STANDARD,
                            ),
                        )

                        // Translucent neutral fills must not be normalized.
                        val translucentHigh = cs.surfaceContainerHigh.copy(alpha = 0.85f)
                        assertEquals(
                            "$tag translucent neutral CARD fill must stay unchanged",
                            translucentHigh,
                            resolveThemedSurfaceContainerColor(
                                look = look,
                                colorScheme = cs,
                                role = ThemedSurfaceRole.CARD,
                                containerColor = translucentHigh,
                                parentTonalTier = TonalSurfaceTier.HIGH,
                            ),
                        )

                        // Semantic container fills must never be normalized.
                        for (semantic in listOf(cs.primaryContainer, cs.secondaryContainer, cs.tertiaryContainer, cs.errorContainer)) {
                            assertEquals(
                                "$tag semantic CARD fill must stay unchanged",
                                semantic,
                                resolveThemedSurfaceContainerColor(
                                    look = look,
                                    colorScheme = cs,
                                    role = ThemedSurfaceRole.CARD,
                                    containerColor = semantic,
                                    parentTonalTier = TonalSurfaceTier.HIGH,
                                ),
                            )
                            assertEquals(
                                "$tag semantic TILE fill must stay unchanged",
                                semantic,
                                resolveThemedSurfaceContainerColor(
                                    look = look,
                                    colorScheme = cs,
                                    role = ThemedSurfaceRole.TILE,
                                    containerColor = semantic,
                                    parentTonalTier = TonalSurfaceTier.STANDARD,
                                ),
                            )
                        }

                        // Content contrast on stepped TILE and normalized CARD/TILE must meet look.textFloor.
                        val (steppedTileStyle, _) = resolveThemedSurfacePolicy(
                            look = look,
                            colorScheme = cs,
                            glassEnabled = false,
                            role = ThemedSurfaceRole.TILE,
                            parentTonalTier = TonalSurfaceTier.STANDARD,
                        )
                        val (normalizedCardStyle, _) = resolveThemedSurfacePolicy(
                            look = look,
                            colorScheme = cs,
                            glassEnabled = false,
                            role = ThemedSurfaceRole.CARD,
                            containerColor = cs.surfaceContainerHigh,
                            parentTonalTier = TonalSurfaceTier.HIGH,
                        )
                        val (normalizedTileStyle, _) = resolveThemedSurfacePolicy(
                            look = look,
                            colorScheme = cs,
                            glassEnabled = false,
                            role = ThemedSurfaceRole.TILE,
                            containerColor = cs.surfaceContainer,
                            parentTonalTier = TonalSurfaceTier.STANDARD,
                        )
                        val tileRatio = ColorContrast.contrastRatio(steppedTileStyle.contentColor, steppedTileStyle.containerColor)
                        if (tileRatio < look.textFloor - epsilon) {
                            failures += "$tag stepped TILE ratio=${"%.2f".format(tileRatio)} < ${look.textFloor}"
                        }
                        val normCardRatio = ColorContrast.contrastRatio(normalizedCardStyle.contentColor, normalizedCardStyle.containerColor)
                        if (normCardRatio < look.textFloor - epsilon) {
                            failures += "$tag normalized CARD ratio=${"%.2f".format(normCardRatio)} < ${look.textFloor}"
                        }
                        val normTileRatio = ColorContrast.contrastRatio(normalizedTileStyle.contentColor, normalizedTileStyle.containerColor)
                        if (normTileRatio < look.textFloor - epsilon) {
                            failures += "$tag normalized TILE ratio=${"%.2f".format(normTileRatio)} < ${look.textFloor}"
                        }
                    } else {
                        assertEquals("$tag non-tonal/HC TILE STANDARD must keep look.tileSurface", look.tileSurface, tileStandard)
                        if (pack.look.card != CardStyle.RULE && pack.look.card != CardStyle.QUIET) {
                            assertEquals("$tag non-tonal/HC explicit CARD in HIGH must keep surfaceContainerHigh", cs.surfaceContainerHigh, explicitHighCard)
                            assertEquals("$tag non-tonal/HC explicit TILE in STANDARD must keep surfaceContainer", cs.surfaceContainer, explicitStdTile)
                        }
                    }
                }
            }
        }

        assertTrue(
            "Tonal tile stepping / fill normalization contrast failures (${failures.size}):\n" + failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveThemedSurfaceTonalBadgeSteppingAndSameTierFillNormalizationAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            for (palette in Palettes.ALL) {
                for (pack in LayoutPacks.ALL) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val tag = "${palette.key}/${pack.key}/hc=$highContrast"

                    val badgeBase = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = null,
                        parentTonalTier = TonalSurfaceTier.BASE,
                    )
                    val badgeLow = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = null,
                        parentTonalTier = TonalSurfaceTier.LOW,
                    )
                    val badgeStandard = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = null,
                        parentTonalTier = TonalSurfaceTier.STANDARD,
                    )
                    val badgeHigh = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = null,
                        parentTonalTier = TonalSurfaceTier.HIGH,
                    )
                    val badgeHighest = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = null,
                        parentTonalTier = TonalSurfaceTier.HIGHEST,
                    )

                    assertEquals("$tag BADGE BASE must keep look.sectionSurface", look.sectionSurface, badgeBase)
                    assertEquals("$tag BADGE STANDARD must keep look.sectionSurface", look.sectionSurface, badgeStandard)
                    assertEquals("$tag BADGE HIGH must keep look.sectionSurface", look.sectionSurface, badgeHigh)
                    assertEquals("$tag BADGE HIGHEST must keep look.sectionSurface", look.sectionSurface, badgeHighest)

                    val explicitHighBadge = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = cs.surfaceContainerHigh,
                        parentTonalTier = TonalSurfaceTier.HIGH,
                    )
                    val explicitStdBadge = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = cs.surfaceContainer,
                        parentTonalTier = TonalSurfaceTier.STANDARD,
                    )
                    val explicitLowBadge = resolveThemedSurfaceContainerColor(
                        look = look,
                        colorScheme = cs,
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = cs.surfaceContainerLow,
                        parentTonalTier = TonalSurfaceTier.LOW,
                    )

                    if (pack.look.card == CardStyle.TONAL && !highContrast) {
                        val highIsSemantic = isSemanticContainerRoleColor(cs.surfaceContainerHigh, cs)
                        val stdIsSemantic = isSemanticContainerRoleColor(cs.surfaceContainer, cs)
                        val lowIsSemantic = isSemanticContainerRoleColor(cs.surfaceContainerLow, cs)

                        assertEquals("$tag BADGE LOW must step to surfaceContainer", cs.surfaceContainer, badgeLow)

                        // Every parent tier must resolve to a distinct child tonal tier for default BADGE.
                        for ((parentTier, resolvedFill, expectedChildTier) in listOf(
                            Triple(TonalSurfaceTier.BASE, badgeBase, TonalSurfaceTier.LOW),
                            Triple(TonalSurfaceTier.LOW, badgeLow, TonalSurfaceTier.STANDARD),
                            Triple(TonalSurfaceTier.STANDARD, badgeStandard, TonalSurfaceTier.LOW),
                            Triple(TonalSurfaceTier.HIGH, badgeHigh, TonalSurfaceTier.LOW),
                            Triple(TonalSurfaceTier.HIGHEST, badgeHighest, TonalSurfaceTier.LOW),
                        )) {
                            val childTier = resolveThemedSurfaceChildTonalTier(
                                look = look,
                                colorScheme = cs,
                                role = ThemedSurfaceRole.BADGE,
                                containerColor = null,
                                resolvedContainerColor = resolvedFill,
                                parentTonalTier = parentTier,
                            )
                            assertEquals("$tag stepped $parentTier-parent BADGE child tier", expectedChildTier, childTier)
                            assertNotEquals("$tag stepped $parentTier-parent BADGE must differ from parent tier", parentTier, childTier)
                        }

                        if (highIsSemantic) {
                            assertEquals("$tag semantic-aliased surfaceContainerHigh BADGE must stay unchanged", cs.surfaceContainerHigh, explicitHighBadge)
                        } else {
                            assertEquals("$tag explicit surfaceContainerHigh BADGE in HIGH must normalize to sectionSurface", look.sectionSurface, explicitHighBadge)
                            assertEquals(
                                "$tag normalized HIGH-parent BADGE child tier must be LOW",
                                TonalSurfaceTier.LOW,
                                resolveThemedSurfaceChildTonalTier(
                                    look = look,
                                    colorScheme = cs,
                                    role = ThemedSurfaceRole.BADGE,
                                    containerColor = cs.surfaceContainerHigh,
                                    resolvedContainerColor = explicitHighBadge,
                                    parentTonalTier = TonalSurfaceTier.HIGH,
                                ),
                            )
                        }
                        if (stdIsSemantic) {
                            assertEquals("$tag semantic-aliased surfaceContainer BADGE must stay unchanged", cs.surfaceContainer, explicitStdBadge)
                        } else {
                            assertEquals("$tag explicit surfaceContainer BADGE in STANDARD must normalize to sectionSurface", look.sectionSurface, explicitStdBadge)
                            assertEquals(
                                "$tag normalized STANDARD-parent BADGE child tier must be LOW",
                                TonalSurfaceTier.LOW,
                                resolveThemedSurfaceChildTonalTier(
                                    look = look,
                                    colorScheme = cs,
                                    role = ThemedSurfaceRole.BADGE,
                                    containerColor = cs.surfaceContainer,
                                    resolvedContainerColor = explicitStdBadge,
                                    parentTonalTier = TonalSurfaceTier.STANDARD,
                                ),
                            )
                        }
                        if (lowIsSemantic) {
                            assertEquals("$tag semantic-aliased surfaceContainerLow BADGE must stay unchanged", cs.surfaceContainerLow, explicitLowBadge)
                        } else {
                            assertEquals("$tag explicit surfaceContainerLow BADGE in LOW must normalize to surfaceContainer", cs.surfaceContainer, explicitLowBadge)
                            assertEquals(
                                "$tag normalized LOW-parent BADGE child tier must be STANDARD",
                                TonalSurfaceTier.STANDARD,
                                resolveThemedSurfaceChildTonalTier(
                                    look = look,
                                    colorScheme = cs,
                                    role = ThemedSurfaceRole.BADGE,
                                    containerColor = cs.surfaceContainerLow,
                                    resolvedContainerColor = explicitLowBadge,
                                    parentTonalTier = TonalSurfaceTier.LOW,
                                ),
                            )
                        }

                        // Opt-out via allowNeutralCardFillNormalization = false must keep caller color unchanged.
                        assertEquals(
                            "$tag opt-out BADGE in HIGH must preserve surfaceContainerHigh",
                            cs.surfaceContainerHigh,
                            resolveThemedSurfaceContainerColor(
                                look = look,
                                colorScheme = cs,
                                role = ThemedSurfaceRole.BADGE,
                                containerColor = cs.surfaceContainerHigh,
                                allowNeutralCardFillNormalization = false,
                                parentTonalTier = TonalSurfaceTier.HIGH,
                            ),
                        )
                        assertEquals(
                            "$tag opt-out BADGE in LOW must preserve surfaceContainerLow",
                            cs.surfaceContainerLow,
                            resolveThemedSurfaceContainerColor(
                                look = look,
                                colorScheme = cs,
                                role = ThemedSurfaceRole.BADGE,
                                containerColor = cs.surfaceContainerLow,
                                allowNeutralCardFillNormalization = false,
                                parentTonalTier = TonalSurfaceTier.LOW,
                            ),
                        )

                        // Translucent neutral fills must not be normalized.
                        val translucentHigh = cs.surfaceContainerHigh.copy(alpha = 0.85f)
                        assertEquals(
                            "$tag translucent neutral BADGE fill must stay unchanged",
                            translucentHigh,
                            resolveThemedSurfaceContainerColor(
                                look = look,
                                colorScheme = cs,
                                role = ThemedSurfaceRole.BADGE,
                                containerColor = translucentHigh,
                                parentTonalTier = TonalSurfaceTier.HIGH,
                            ),
                        )

                        // Semantic container fills must never be normalized.
                        for (semantic in listOf(cs.primaryContainer, cs.secondaryContainer, cs.tertiaryContainer, cs.errorContainer)) {
                            assertEquals(
                                "$tag semantic BADGE fill must stay unchanged",
                                semantic,
                                resolveThemedSurfaceContainerColor(
                                    look = look,
                                    colorScheme = cs,
                                    role = ThemedSurfaceRole.BADGE,
                                    containerColor = semantic,
                                    parentTonalTier = TonalSurfaceTier.HIGH,
                                ),
                            )
                        }

                        // Content contrast on stepped and normalized BADGE surfaces must meet look.textFloor.
                        val (steppedLowBadgeStyle, _) = resolveThemedSurfacePolicy(
                            look = look,
                            colorScheme = cs,
                            glassEnabled = false,
                            role = ThemedSurfaceRole.BADGE,
                            parentTonalTier = TonalSurfaceTier.LOW,
                        )
                        val (normalizedHighBadgeStyle, _) = resolveThemedSurfacePolicy(
                            look = look,
                            colorScheme = cs,
                            glassEnabled = false,
                            role = ThemedSurfaceRole.BADGE,
                            containerColor = cs.surfaceContainerHigh,
                            parentTonalTier = TonalSurfaceTier.HIGH,
                        )
                        val (normalizedLowBadgeStyle, _) = resolveThemedSurfacePolicy(
                            look = look,
                            colorScheme = cs,
                            glassEnabled = false,
                            role = ThemedSurfaceRole.BADGE,
                            containerColor = cs.surfaceContainerLow,
                            parentTonalTier = TonalSurfaceTier.LOW,
                        )
                        val lowBadgeRatio = ColorContrast.contrastRatio(steppedLowBadgeStyle.contentColor, steppedLowBadgeStyle.containerColor)
                        if (lowBadgeRatio < look.textFloor - epsilon) {
                            failures += "$tag stepped LOW BADGE ratio=${"%.2f".format(lowBadgeRatio)} < ${look.textFloor}"
                        }
                        val normHighRatio = ColorContrast.contrastRatio(normalizedHighBadgeStyle.contentColor, normalizedHighBadgeStyle.containerColor)
                        if (normHighRatio < look.textFloor - epsilon) {
                            failures += "$tag normalized HIGH BADGE ratio=${"%.2f".format(normHighRatio)} < ${look.textFloor}"
                        }
                        val normLowRatio = ColorContrast.contrastRatio(normalizedLowBadgeStyle.contentColor, normalizedLowBadgeStyle.containerColor)
                        if (normLowRatio < look.textFloor - epsilon) {
                            failures += "$tag normalized LOW BADGE ratio=${"%.2f".format(normLowRatio)} < ${look.textFloor}"
                        }
                    } else {
                        assertEquals("$tag non-tonal/HC BADGE LOW must keep look.sectionSurface", look.sectionSurface, badgeLow)
                        assertEquals("$tag non-tonal/HC explicit BADGE in HIGH must keep surfaceContainerHigh", cs.surfaceContainerHigh, explicitHighBadge)
                        assertEquals("$tag non-tonal/HC explicit BADGE in STANDARD must keep surfaceContainer", cs.surfaceContainer, explicitStdBadge)
                        assertEquals("$tag non-tonal/HC explicit BADGE in LOW must keep surfaceContainerLow", cs.surfaceContainerLow, explicitLowBadge)
                    }
                }
            }
        }

        assertTrue(
            "Tonal badge stepping / fill normalization contrast failures (${failures.size}):\n" + failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveThemedSurfaceBrutalistBorderFloorAndOptOutAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val allRoles = ThemedSurfaceRole.entries
        val nonBrutalistPacks = listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.METRO,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.FRUTIGER_AERO,
        )
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val expectedWidth = if (highContrast) 2.dp else 1.dp
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, cs, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.BRUTALIST, cs, extra, highContrast = highContrast)
                val tag = "${palette.key}/brutalist/hc=$highContrast"
                assertEquals("$tag must resolve BRUTALIST chromeProfile", ChromeProfile.BRUTALIST, look.chromeProfile)

                for (role in allRoles) {
                    val expectedDefaultBorder = when (role) {
                        ThemedSurfaceRole.PANEL -> look.panelBorder
                        ThemedSurfaceRole.VIEWPORT_OVERLAY -> look.viewportOverlayBorder
                        ThemedSurfaceRole.CARD, ThemedSurfaceRole.TILE, ThemedSurfaceRole.BADGE -> look.cardBorder
                    }
                    // 1. Brutalist enforces default 1dp (2dp in HC) border even when useDefaultBorder = false.
                    val enforcedStyle = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = cs,
                        role = role,
                        useDefaultBorder = false,
                        allowBorderlessInBrutalist = false,
                    )
                    val (enforcedPolicyStyle, enforcedPolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = false,
                        role = role,
                        useDefaultBorder = false,
                        allowBorderlessInBrutalist = false,
                    )
                    val directBackdrop = resolveThemedSurfaceBackdropPolicy(
                        surfaceTreatment = look.surfaceTreatment,
                        colorScheme = cs,
                        glassEnabled = false,
                        resolvedContainerColor = enforcedStyle.containerColor,
                        defaultBorder = expectedDefaultBorder,
                        useDefaultBorder = false,
                        highContrast = highContrast,
                        minTextContrast = look.textFloor,
                        minChromeContrast = look.chromeFloor,
                        chromeProfile = look.chromeProfile,
                        allowBorderlessInBrutalist = false,
                    )

                    if (enforcedStyle.border == null) {
                        failures += "$tag role=$role resolveThemedSurfaceStyle returned null border"
                    } else {
                        if (enforcedStyle.border != expectedDefaultBorder) {
                            failures += "$tag role=$role style border ${enforcedStyle.border} != expected $expectedDefaultBorder"
                        }
                        if (enforcedStyle.border.width != expectedWidth) {
                            failures += "$tag role=$role style border width ${enforcedStyle.border.width} != $expectedWidth"
                        }
                        val borderColor = (enforcedStyle.border.brush as? SolidColor)?.value
                        if (borderColor == null) {
                            failures += "$tag role=$role style border brush is not SolidColor"
                        } else {
                            val contrastBg = if (enforcedStyle.containerColor.alpha < 1f) {
                                enforcedStyle.containerColor.compositeOver(cs.surface)
                            } else {
                                enforcedStyle.containerColor
                            }
                            val ratio = ColorContrast.contrastRatio(borderColor, contrastBg)
                            if (ratio < look.chromeFloor - epsilon) {
                                failures += "$tag role=$role border contrast ${"%.2f".format(ratio)}:1 < ${look.chromeFloor}:1"
                            }
                        }
                    }
                    if (enforcedPolicyStyle.border != enforcedStyle.border) {
                        failures += "$tag role=$role policy style border mismatch"
                    }
                    if (enforcedPolicy.surfaceBorder != enforcedStyle.border) {
                        failures += "$tag role=$role backdrop policy surfaceBorder mismatch"
                    }
                    if (directBackdrop.surfaceBorder != enforcedStyle.border) {
                        failures += "$tag role=$role direct backdrop policy surfaceBorder mismatch"
                    }

                    // 2. Explicit full-bleed opt-out allows borderless in Brutalist mode.
                    val optOutStyle = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = cs,
                        role = role,
                        useDefaultBorder = false,
                        allowBorderlessInBrutalist = true,
                    )
                    val (optOutPolicyStyle, optOutPolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = false,
                        role = role,
                        useDefaultBorder = false,
                        allowBorderlessInBrutalist = true,
                    )
                    val directOptOutBackdrop = resolveThemedSurfaceBackdropPolicy(
                        surfaceTreatment = look.surfaceTreatment,
                        colorScheme = cs,
                        glassEnabled = false,
                        resolvedContainerColor = optOutStyle.containerColor,
                        defaultBorder = expectedDefaultBorder,
                        useDefaultBorder = false,
                        highContrast = highContrast,
                        minTextContrast = look.textFloor,
                        minChromeContrast = look.chromeFloor,
                        chromeProfile = look.chromeProfile,
                        allowBorderlessInBrutalist = true,
                    )
                    if (optOutStyle.border != null) {
                        failures += "$tag role=$role opt-out style border expected null but was ${optOutStyle.border}"
                    }
                    if (optOutPolicyStyle.border != null || optOutPolicy.surfaceBorder != null) {
                        failures += "$tag role=$role opt-out policy border expected null"
                    }
                    if (directOptOutBackdrop.surfaceBorder != null) {
                        failures += "$tag role=$role opt-out direct backdrop border expected null"
                    }
                }

                // 3. Caller-supplied border and borderColor are preserved with contrast clamping.
                val customStroke = BorderStroke(2.dp, cs.primary)
                val (customBorderStyle, customBorderPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.CARD,
                    border = customStroke,
                    useDefaultBorder = false,
                )
                if (customBorderStyle.border == null || customBorderStyle.border.width != 2.dp) {
                    failures += "$tag custom border width not preserved: ${customBorderStyle.border}"
                }
                if (customBorderPolicy.surfaceBorder != customBorderStyle.border) {
                    failures += "$tag custom border policy mismatch"
                }

                val (customColorStyle, customColorPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    role = ThemedSurfaceRole.CARD,
                    borderColor = cs.error,
                    useDefaultBorder = false,
                )
                if (customColorStyle.border == null || customColorPolicy.surfaceBorder != customColorStyle.border) {
                    failures += "$tag custom borderColor not preserved across style and policy"
                }

                // 4. Non-Brutalist packs keep existing useDefaultBorder = false borderless behavior.
                for (pack in nonBrutalistPacks) {
                    val packCs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val packExtra = buildLinkpointExtraColors(palette, pack, packCs, highContrast = highContrast)
                    val packLook = LookResolver.resolve(pack, packCs, packExtra, highContrast = highContrast)
                    val packTag = "${palette.key}/${pack.key}/hc=$highContrast"
                    for (role in allRoles) {
                        val nonBrutalistStyle = resolveThemedSurfaceStyle(
                            look = packLook,
                            colorScheme = packCs,
                            role = role,
                            useDefaultBorder = false,
                        )
                        val (nonBrutalistPolicyStyle, nonBrutalistPolicy) = resolveThemedSurfacePolicy(
                            look = packLook,
                            colorScheme = packCs,
                            glassEnabled = false,
                            role = role,
                            useDefaultBorder = false,
                        )
                        if (nonBrutalistStyle.border != null) {
                            failures += "$packTag role=$role non-Brutalist style border expected null"
                        }
                        if (nonBrutalistPolicyStyle.border != null || nonBrutalistPolicy.surfaceBorder != null) {
                            failures += "$packTag role=$role non-Brutalist policy border expected null"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Brutalist 1dp border floor contract failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun surfaceVariantTokensMeetStandardAndHighContrastFloorsAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val expectedTextFloor = ColorContrast.textFloor(highContrast)
            val expectedChromeFloor = ColorContrast.chromeFloor(highContrast)
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, LayoutPacks.DEFAULT, cs, highContrast = highContrast)
                val surfaceVariant = cs.surfaceVariant
                val tag = "${palette.key}(hc=$highContrast)"

                if (surfaceVariant == cs.surfaceContainerHigh) {
                    failures += "$tag surfaceVariant must stay decoupled from surfaceContainerHigh"
                }

                val textTokens = listOf(
                    "onSurface" to cs.onSurface,
                    "onSurfaceVariant" to cs.onSurfaceVariant,
                    "error" to cs.error,
                    "warn" to extra.warn,
                    "mutedOnSurface" to extra.mutedOnSurface,
                )
                for ((tokenName, fg) in textTokens) {
                    val ratio = ColorContrast.contrastRatio(fg, surfaceVariant)
                    if (ratio < expectedTextFloor - epsilon) {
                        failures += "$tag $tokenName on surfaceVariant ${"%.2f".format(ratio)}:1 < $expectedTextFloor:1"
                    }
                }

                val chromeTokens = listOf(
                    "outlineVariant" to cs.outlineVariant,
                    "outline" to cs.outline,
                )
                for ((tokenName, fg) in chromeTokens) {
                    val ratio = ColorContrast.contrastRatio(fg, surfaceVariant)
                    if (ratio < expectedChromeFloor - epsilon) {
                        failures += "$tag $tokenName on surfaceVariant ${"%.2f".format(ratio)}:1 < $expectedChromeFloor:1"
                    }
                }
            }
        }

        // Explicit metro_cyan acceptance check in both Standard and High-Contrast modes.
        val metroCyan = Palettes.byKey("metro_cyan")
        val stdCs = buildLinkpointColorScheme(metroCyan, LayoutPacks.DEFAULT, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(metroCyan, LayoutPacks.DEFAULT, stdCs, highContrast = false)
        assertTrue(
            "metro_cyan Standard mutedOnSurface on surfaceVariant must meet 4.5:1",
            ColorContrast.contrastRatio(stdExtra.mutedOnSurface, stdCs.surfaceVariant) >= ColorContrast.WCAG_AA_TEXT - epsilon,
        )
        assertTrue(
            "metro_cyan Standard error on surfaceVariant must meet 4.5:1",
            ColorContrast.contrastRatio(stdCs.error, stdCs.surfaceVariant) >= ColorContrast.WCAG_AA_TEXT - epsilon,
        )

        val hcCs = buildLinkpointColorScheme(metroCyan, LayoutPacks.DEFAULT, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(metroCyan, LayoutPacks.DEFAULT, hcCs, highContrast = true)
        assertTrue(
            "metro_cyan HC error on surfaceVariant must meet 7.0:1",
            ColorContrast.contrastRatio(hcCs.error, hcCs.surfaceVariant) >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon,
        )
        assertTrue(
            "metro_cyan HC warn on surfaceVariant must meet 7.0:1",
            ColorContrast.contrastRatio(hcExtra.warn, hcCs.surfaceVariant) >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon,
        )
        assertTrue(
            "metro_cyan HC mutedOnSurface on surfaceVariant must meet 7.0:1",
            ColorContrast.contrastRatio(hcExtra.mutedOnSurface, hcCs.surfaceVariant) >= ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon,
        )
        assertTrue(
            "metro_cyan HC outlineVariant on surfaceVariant must meet 4.5:1",
            ColorContrast.contrastRatio(hcCs.outlineVariant, hcCs.surfaceVariant) >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME - epsilon,
        )

        assertTrue(
            "surfaceVariant contrast failures (${failures.size}):\n" + failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun metroFlatSurfacesPreserveExplicitBordersAndExemptHighContrastAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val metroPack = LayoutPacks.METRO
        assertEquals(CardStyle.FLAT, metroPack.look.card)
        val flatRoles = listOf(ThemedSurfaceRole.CARD, ThemedSurfaceRole.TILE)
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, metroPack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, metroPack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(metroPack, cs, extra, highContrast = highContrast)
                val tag = "${palette.key}/metro/hc=$highContrast"
                val solidBorder = BorderStroke(1.dp, cs.primary.copy(alpha = 0.45f))
                val errorBorderColor = cs.error

                // 1. shouldSuppressFlatSurfaceBorder is active in standard Metro and exempted in high contrast.
                if (highContrast) {
                    assertFalse(
                        "$tag shouldSuppressFlatSurfaceBorder must return false in high-contrast mode (null border)",
                        shouldSuppressFlatSurfaceBorder(look, useDefaultBorder = true, border = null),
                    )
                    assertFalse(
                        "$tag shouldSuppressFlatSurfaceBorder must return false in high-contrast mode (solid border)",
                        shouldSuppressFlatSurfaceBorder(look, useDefaultBorder = true, border = solidBorder),
                    )
                } else {
                    assertTrue(
                        "$tag shouldSuppressFlatSurfaceBorder must return true in standard Metro (null border)",
                        shouldSuppressFlatSurfaceBorder(look, useDefaultBorder = true, border = null),
                    )
                    assertTrue(
                        "$tag shouldSuppressFlatSurfaceBorder must return true in standard Metro (solid border)",
                        shouldSuppressFlatSurfaceBorder(look, useDefaultBorder = true, border = solidBorder),
                    )
                }

                // 2. ThemedSurface / ThemedClickableSurface (CARD & TILE) keep resting surfaces borderless
                //    in standard Metro, emit 2.dp contrast-clamped borders in high-contrast Metro,
                //    and preserve contrast-clamped explicit borders in both modes.
                for (role in flatRoles) {
                    assertFalse(
                        "$tag shouldSuppressSurfaceRoleBorder($role) must return false for CardStyle.FLAT",
                        shouldSuppressSurfaceRoleBorder(
                            look = look,
                            role = role,
                            useDefaultBorder = true,
                            border = solidBorder,
                        ),
                    )

                    val restingStyle = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = cs,
                        role = role,
                    )
                    val (restingPolicyStyle, restingPolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = false,
                        role = role,
                    )
                    if (highContrast) {
                        val restingCheckedBorders = listOf(
                            "restingStyle" to (restingStyle.border to restingStyle.containerColor),
                            "restingPolicyStyle" to (restingPolicyStyle.border to restingPolicyStyle.containerColor),
                            "restingPolicy" to (restingPolicy.surfaceBorder to restingPolicyStyle.containerColor),
                        )
                        for ((label, pair) in restingCheckedBorders) {
                            val (resolvedBorder, container) = pair
                            if (resolvedBorder == null) {
                                failures += "$tag role=$role $label must emit high-contrast border"
                                continue
                            }
                            if (resolvedBorder.width < 2.dp) {
                                failures += "$tag role=$role $label width ${resolvedBorder.width} < 2.dp"
                            }
                            val resolvedColor = (resolvedBorder.brush as? SolidColor)?.value
                            if (resolvedColor == null) {
                                failures += "$tag role=$role $label brush is not SolidColor"
                                continue
                            }
                            val contrastBg = if (container.alpha < 1f) {
                                container.compositeOver(cs.surface)
                            } else {
                                container
                            }
                            val ratio = ColorContrast.compositedContrastRatio(resolvedColor, contrastBg)
                            if (ratio < look.chromeFloor - epsilon) {
                                failures += "$tag role=$role $label contrast ${"%.2f".format(ratio)}:1 < ${look.chromeFloor}:1"
                            }
                        }
                    } else if (restingStyle.border != null || restingPolicyStyle.border != null || restingPolicy.surfaceBorder != null) {
                        failures += "$tag role=$role resting surface must stay borderless in standard Metro"
                    }

                    val explicitStrokeStyle = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = cs,
                        role = role,
                        border = solidBorder,
                    )
                    val (explicitStrokePolicyStyle, explicitStrokePolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = false,
                        role = role,
                        border = solidBorder,
                    )
                    val explicitColorStyle = resolveThemedSurfaceStyle(
                        look = look,
                        colorScheme = cs,
                        role = role,
                        borderColor = errorBorderColor,
                    )
                    val (explicitColorPolicyStyle, explicitColorPolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = false,
                        role = role,
                        borderColor = errorBorderColor,
                    )

                    val checkedBorders = listOf(
                        "style(border)" to (explicitStrokeStyle.border to explicitStrokeStyle.containerColor),
                        "policyStyle(border)" to (explicitStrokePolicyStyle.border to explicitStrokePolicyStyle.containerColor),
                        "policy(border)" to (explicitStrokePolicy.surfaceBorder to explicitStrokePolicyStyle.containerColor),
                        "style(borderColor)" to (explicitColorStyle.border to explicitColorStyle.containerColor),
                        "policyStyle(borderColor)" to (explicitColorPolicyStyle.border to explicitColorPolicyStyle.containerColor),
                        "policy(borderColor)" to (explicitColorPolicy.surfaceBorder to explicitColorPolicyStyle.containerColor),
                    )
                    for ((label, pair) in checkedBorders) {
                        val (resolvedBorder, container) = pair
                        if (resolvedBorder == null) {
                            failures += "$tag role=$role $label returned null border"
                            continue
                        }
                        val resolvedColor = (resolvedBorder.brush as? SolidColor)?.value
                        if (resolvedColor == null) {
                            failures += "$tag role=$role $label brush is not SolidColor"
                            continue
                        }
                        val contrastBg = if (container.alpha < 1f) {
                            container.compositeOver(cs.surface)
                        } else {
                            container
                        }
                        val ratio = ColorContrast.compositedContrastRatio(resolvedColor, contrastBg)
                        if (ratio < look.chromeFloor - epsilon) {
                            failures += "$tag role=$role $label contrast ${"%.2f".format(ratio)}:1 < ${look.chromeFloor}:1"
                        }
                    }
                }

                // 3. ThemedCard in standard Metro still routes solid borders to the 4dp start accent bar;
                //    in high-contrast Metro, explicit borders are preserved on ThemedCard.
                val cardPolicy = resolveThemedCardSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    border = solidBorder,
                )
                val accentColor = resolveThemedCardAccentBarColor(
                    look = look,
                    accentBarColor = null,
                    border = solidBorder,
                )
                if (highContrast) {
                    if (cardPolicy.surfaceBorder == null) {
                        failures += "$tag Metro HC ThemedCard must preserve explicit border"
                    }
                    if (accentColor != look.cardAccentBarColor) {
                        failures += "$tag Metro HC ThemedCard must keep default accentBarColor"
                    }
                } else {
                    if (cardPolicy.surfaceBorder != null) {
                        failures += "$tag Metro standard ThemedCard must suppress 4-sided solid border"
                    }
                    if (accentColor != (solidBorder.brush as SolidColor).value) {
                        failures += "$tag Metro standard ThemedCard must route solid border color to accent bar"
                    }
                }
            }
        }

        assertTrue(
            "Metro flat surface border contract failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun brutalistSharedSurfaceBackdropAndBorderPrimitivesEnforceOpacityAcrossAll64Palettes() {
        val brutalistPack = LayoutPacks.BRUTALIST
        val standardPack = LayoutPacks.DEFAULT
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            for (palette in Palettes.ALL) {
                val bCs = buildLinkpointColorScheme(palette, brutalistPack, highContrast = highContrast)
                val bExtra = buildLinkpointExtraColors(palette, brutalistPack, bCs, highContrast = highContrast)
                val bLook = LookResolver.resolve(brutalistPack, bCs, bExtra, highContrast = highContrast)
                val tag = "${palette.key}/brutalist/hc=$highContrast"

                val subOpaqueFill = bCs.primary.copy(alpha = 0.16f)
                val subOpaqueBorder = bCs.primary.copy(alpha = 0.24f)

                for (role in ThemedSurfaceRole.entries) {
                    val resolvedFill = resolveThemedSurfaceContainerColor(
                        look = bLook,
                        colorScheme = bCs,
                        role = role,
                        containerColor = subOpaqueFill,
                    )
                    if (resolvedFill.alpha < 0.9999f) {
                        failures += "$tag role=$role resolveThemedSurfaceContainerColor kept sub-opaque alpha=${resolvedFill.alpha}"
                    }

                    val transparentFill = resolveThemedSurfaceContainerColor(
                        look = bLook,
                        colorScheme = bCs,
                        role = role,
                        containerColor = Color.Transparent,
                    )
                    if (transparentFill != Color.Transparent) {
                        failures += "$tag role=$role resolveThemedSurfaceContainerColor altered Color.Transparent to $transparentFill"
                    }
                }

                val brutalistBackdrop = resolveThemedSurfaceBackdropPolicy(
                    surfaceTreatment = bLook.surfaceTreatment,
                    colorScheme = bCs,
                    glassEnabled = true,
                    resolvedContainerColor = subOpaqueFill,
                    defaultBorder = bLook.cardBorder,
                    highContrast = highContrast,
                    chromeProfile = ChromeProfile.BRUTALIST,
                )
                if (brutalistBackdrop.surfaceColor.alpha < 0.9999f) {
                    failures += "$tag resolveThemedSurfaceBackdropPolicy kept sub-opaque surfaceColor alpha=${brutalistBackdrop.surfaceColor.alpha}"
                }

                val transparentBackdrop = resolveThemedSurfaceBackdropPolicy(
                    surfaceTreatment = bLook.surfaceTreatment,
                    colorScheme = bCs,
                    glassEnabled = true,
                    resolvedContainerColor = Color.Transparent,
                    defaultBorder = bLook.cardBorder,
                    highContrast = highContrast,
                    chromeProfile = ChromeProfile.BRUTALIST,
                )
                if (transparentBackdrop.surfaceColor != Color.Transparent) {
                    failures += "$tag resolveThemedSurfaceBackdropPolicy altered Color.Transparent to ${transparentBackdrop.surfaceColor}"
                }

                val stroke = bLook.borderStroke(color = subOpaqueBorder)
                val resolvedBorderColor = (stroke.brush as SolidColor).value
                if (resolvedBorderColor.alpha < 0.9999f) {
                    failures += "$tag borderStroke kept sub-opaque alpha=${resolvedBorderColor.alpha}"
                }
                val cardRatio = ColorContrast.contrastRatio(resolvedBorderColor, bLook.cardContrastSurface.copy(alpha = 1f))
                val panelRatio = ColorContrast.contrastRatio(resolvedBorderColor, bLook.panelSurface.copy(alpha = 1f))
                if (cardRatio < bLook.chromeFloor - epsilon || panelRatio < bLook.chromeFloor - epsilon) {
                    failures += "$tag borderStroke contrast below ${bLook.chromeFloor}:1 (card=$cardRatio, panel=$panelRatio)"
                }

                val transparentStroke = bLook.borderStroke(color = Color.Transparent)
                if ((transparentStroke.brush as SolidColor).value != Color.Transparent) {
                    failures += "$tag borderStroke altered Color.Transparent"
                }
            }
        }

        // Non-Brutalist standard pack preserves sub-opaque containerColor and backdropColor unchanged
        val samplePalette = Palettes.ALL.first()
        val stdCs = buildLinkpointColorScheme(samplePalette, standardPack, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(samplePalette, standardPack, stdCs, highContrast = false)
        val stdLook = LookResolver.resolve(standardPack, stdCs, stdExtra, highContrast = false)
        val stdTint = stdCs.primary.copy(alpha = 0.16f)
        assertEquals(
            "Non-Brutalist resolveThemedSurfaceContainerColor must preserve translucent fill",
            stdTint,
            resolveThemedSurfaceContainerColor(
                look = stdLook,
                colorScheme = stdCs,
                role = ThemedSurfaceRole.BADGE,
                containerColor = stdTint,
            ),
        )
        val stdBackdrop = resolveThemedSurfaceBackdropPolicy(
            surfaceTreatment = stdLook.surfaceTreatment,
            colorScheme = stdCs,
            glassEnabled = false,
            resolvedContainerColor = stdTint,
            defaultBorder = stdLook.cardBorder,
            chromeProfile = ChromeProfile.STANDARD,
        )
        assertEquals(
            "Non-Brutalist resolveThemedSurfaceBackdropPolicy must preserve translucent fill",
            stdTint,
            stdBackdrop.surfaceColor,
        )

        assertTrue(
            "Brutalist shared primitive opacity failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun nestedAeroGlossPoliciesPreserveContrastAndBordersAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val aeroPack = LayoutPacks.FRUTIGER_AERO
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, aeroPack, highContrast = false)
            val extra = buildLinkpointExtraColors(palette, aeroPack, cs, highContrast = false)
            val look = LookResolver.resolve(aeroPack, cs, extra, highContrast = false)
            assertEquals(SurfaceTreatment.GLOSS, look.surfaceTreatment)
            val tag = palette.key

            val (surfaceStyle, surfacePolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = true,
                role = ThemedSurfaceRole.CARD,
                inAeroGlossHost = true,
            )
            if (surfacePolicy.useShaderBackdrop) {
                failures += "$tag nested surface must suppress shader backdrop"
            }
            if (surfacePolicy.tonalElevation != 0.dp || surfacePolicy.shadowElevation != 0.dp) {
                failures += "$tag nested surface must zero elevation"
            }
            if (surfacePolicy.surfaceBorder?.width != 1.dp) {
                failures += "$tag nested neutral surface must keep 1dp hairline border"
            }
            val isLightBackdrop = ColorContrast.relativeLuminance(surfaceStyle.containerColor.copy(alpha = 1f)) >= 0.35
            val expectedInset = resolveFrostedInsetContainerColor(colorScheme = cs, isLight = isLightBackdrop)
            if (surfacePolicy.surfaceColor != expectedInset) {
                failures += "$tag nested neutral surface must use tonal inset fill"
            }

            // Explicit semantic container color is preserved without a second gloss pass
            val semanticBorder = BorderStroke(1.dp, cs.primary)
            val (semanticStyle, semanticPolicy) = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = true,
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                containerColor = cs.primaryContainer,
                border = semanticBorder,
                inAeroGlossHost = true,
            )
            if (semanticPolicy.useShaderBackdrop) {
                failures += "$tag nested semantic surface must suppress shader backdrop"
            }
            if (semanticPolicy.surfaceColor != cs.primaryContainer) {
                failures += "$tag nested semantic surface must preserve explicit container color"
            }
            if (semanticPolicy.surfaceBorder != semanticStyle.border || semanticPolicy.surfaceBorder?.width != 1.dp) {
                failures += "$tag nested semantic surface must preserve caller border"
            }

            // Nested card policy suppresses second gloss pass and elevation
            val cardPolicy = resolveThemedCardSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = true,
                inAeroGlossHost = true,
            )
            if (cardPolicy.useShaderBackdrop) {
                failures += "$tag nested card must suppress shader backdrop"
            }
            if (cardPolicy.tonalElevation != 0.dp || cardPolicy.shadowElevation != 0.dp) {
                failures += "$tag nested card must zero elevation"
            }
            if (cardPolicy.surfaceBorder?.width != 1.dp) {
                failures += "$tag nested card must retain 1dp hairline border"
            }

            // Nested tab row uses inset fill and honors textFloor (4.5:1) & chromeFloor (3.0:1)
            val tabRowStyle = resolveThemedTabRowStyle(
                look = look,
                colorScheme = cs,
                inAeroGlossHost = true,
            )
            val hostBase = cs.surfaceContainerHigh.copy(alpha = 1f)
            val hostGlossed = ColorContrast.aeroGlossCompositedSurface(
                base = hostBase,
                highlight = look.specularHighlight,
            )
            val tabInset = resolveFrostedInsetContainerColor(colorScheme = cs, isLight = look.isLight)
            if (tabRowStyle.containerColor != tabInset) {
                failures += "$tag nested tab row must use tonal inset container"
            }
            val envelope = listOf(
                hostBase,
                hostGlossed,
                ColorContrast.compositeOver(tabInset, hostBase),
                ColorContrast.compositeOver(tabInset, hostGlossed),
            )
            for (bg in envelope) {
                val contentRatio = ColorContrast.contrastRatio(tabRowStyle.contentColor, bg)
                if (contentRatio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                    failures += "$tag nested tab row contentColor ${"%.2f".format(contentRatio)}:1 < 4.5:1"
                }
                val unselectedRatio = ColorContrast.contrastRatio(tabRowStyle.unselectedContentColor, bg)
                if (unselectedRatio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                    failures += "$tag nested tab row unselectedContentColor ${"%.2f".format(unselectedRatio)}:1 < 4.5:1"
                }
                val dividerRatio = ColorContrast.contrastRatio(tabRowStyle.dividerColor, bg)
                if (dividerRatio < ColorContrast.WCAG_AA_CHROME - epsilon) {
                    failures += "$tag nested tab row dividerColor ${"%.2f".format(dividerRatio)}:1 < 3.0:1"
                }
            }

            // High-contrast mode clears 7.0:1 text and 4.5:1 chrome
            val hcCs = buildLinkpointColorScheme(palette, aeroPack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, aeroPack, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(aeroPack, hcCs, hcExtra, highContrast = true)
            val hcTabRow = resolveThemedTabRowStyle(
                look = hcLook,
                colorScheme = hcCs,
                inAeroGlossHost = true,
            )
            val hcBg = hcTabRow.containerColor.copy(alpha = 1f)
            if (ColorContrast.contrastRatio(hcTabRow.contentColor, hcBg) < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon) {
                failures += "$tag high-contrast nested tab row contentColor < 7.0:1"
            }
            if (ColorContrast.contrastRatio(hcTabRow.unselectedContentColor, hcBg) < ColorContrast.WCAG_HIGH_CONTRAST_TEXT - epsilon) {
                failures += "$tag high-contrast nested tab row unselectedContentColor < 7.0:1"
            }
            if (ColorContrast.contrastRatio(hcTabRow.dividerColor, hcBg) < ColorContrast.WCAG_HIGH_CONTRAST_CHROME - epsilon) {
                failures += "$tag high-contrast nested tab row dividerColor < 4.5:1"
            }
        }

        assertTrue(
            "Nested Aero gloss policy & tab contrast failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun pressQuietTileNormalizesNeutralFillsPreservesSemanticTintsAndFallsBackInHighContrastAcrossAll64Palettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val press = LayoutPacks.PRESS
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val stdCs = buildLinkpointColorScheme(palette, press, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(palette, press, stdCs, highContrast = false)
            val stdLook = LookResolver.resolve(press, stdCs, stdExtra, highContrast = false)
            val stdTag = "${palette.key}/press/std"

            assertEquals("$stdTag look.tileSurface must be transparent", Color.Transparent, stdLook.tileSurface)
            assertEquals(
                "$stdTag default TILE container must be transparent",
                Color.Transparent,
                resolveThemedSurfaceContainerColor(
                    look = stdLook,
                    colorScheme = stdCs,
                    role = ThemedSurfaceRole.TILE,
                    containerColor = null,
                ),
            )

            val neutralFills = listOf(
                "surface" to stdCs.surface,
                "surfaceContainerLowest" to stdCs.surfaceContainerLowest,
                "surfaceContainerLow" to stdCs.surfaceContainerLow,
                "surfaceContainer" to stdCs.surfaceContainer,
                "surfaceContainerHigh" to stdCs.surfaceContainerHigh,
                "surfaceContainerHighest" to stdCs.surfaceContainerHighest,
                "surfaceVariant" to stdCs.surfaceVariant,
                "background" to stdCs.background,
            )
            for ((fillName, fillColor) in neutralFills) {
                val normalized = resolveThemedSurfaceContainerColor(
                    look = stdLook,
                    colorScheme = stdCs,
                    role = ThemedSurfaceRole.TILE,
                    containerColor = fillColor,
                    allowNeutralCardFillNormalization = true,
                )
                if (!isSemanticContainerRoleColor(fillColor.copy(alpha = 1f), stdCs) && normalized != Color.Transparent) {
                    failures += "$stdTag neutral TILE $fillName did not normalize to transparent (got $normalized)"
                }
                val optOut = resolveThemedSurfaceContainerColor(
                    look = stdLook,
                    colorScheme = stdCs,
                    role = ThemedSurfaceRole.TILE,
                    containerColor = fillColor,
                    allowNeutralCardFillNormalization = false,
                )
                if (optOut != fillColor) {
                    failures += "$stdTag opt-out TILE $fillName changed from $fillColor to $optOut"
                }
            }

            // Semantic container fills and translucent tints (e.g. RenderEngineStatusCard) must be preserved.
            val preservedFills = listOf(
                "primaryContainer" to stdCs.primaryContainer,
                "secondaryContainer" to stdCs.secondaryContainer,
                "tertiaryContainer" to stdCs.tertiaryContainer,
                "errorContainer" to stdCs.errorContainer,
                "translucentSurfaceVariant" to stdCs.surfaceVariant.copy(alpha = 0.55f),
            )
            for ((fillName, fillColor) in preservedFills) {
                val resolved = resolveThemedSurfaceContainerColor(
                    look = stdLook,
                    colorScheme = stdCs,
                    role = ThemedSurfaceRole.TILE,
                    containerColor = fillColor,
                    allowNeutralCardFillNormalization = true,
                )
                if (resolved != fillColor) {
                    failures += "$stdTag preserved TILE $fillName changed from $fillColor to $resolved"
                }
            }

            val stdTileStyle = resolveThemedSurfaceStyle(
                look = stdLook,
                colorScheme = stdCs,
                role = ThemedSurfaceRole.TILE,
            )
            val stdTileRatio = ColorContrast.contrastRatio(stdTileStyle.contentColor, stdCs.surface)
            if (stdTileRatio < stdLook.textFloor - epsilon) {
                failures += "$stdTag TILE text contrast ${"%.2f".format(stdTileRatio)} < ${stdLook.textFloor}"
            }

            // High Contrast Press must keep opaque surface fallback and skip transparent normalization.
            val hcCs = buildLinkpointColorScheme(palette, press, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, press, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(press, hcCs, hcExtra, highContrast = true)
            val hcTag = "${palette.key}/press/hc"
            val expectedHcTile = hcCs.surface.copy(alpha = 1f)

            assertEquals("$hcTag look.tileSurface must be opaque surface", expectedHcTile, hcLook.tileSurface)
            assertEquals(
                "$hcTag default TILE container must be opaque surface",
                expectedHcTile,
                resolveThemedSurfaceContainerColor(
                    look = hcLook,
                    colorScheme = hcCs,
                    role = ThemedSurfaceRole.TILE,
                    containerColor = null,
                ),
            )
            val hcExplicitNeutral = resolveThemedSurfaceContainerColor(
                look = hcLook,
                colorScheme = hcCs,
                role = ThemedSurfaceRole.TILE,
                containerColor = hcCs.surfaceContainerLow,
                allowNeutralCardFillNormalization = true,
            )
            if (hcExplicitNeutral != hcCs.surfaceContainerLow) {
                failures += "$hcTag HC explicit neutral TILE changed from ${hcCs.surfaceContainerLow} to $hcExplicitNeutral"
            }

            val hcTileStyle = resolveThemedSurfaceStyle(
                look = hcLook,
                colorScheme = hcCs,
                role = ThemedSurfaceRole.TILE,
            )
            val hcTileRatio = ColorContrast.contrastRatio(hcTileStyle.contentColor, hcTileStyle.containerColor)
            if (hcTileRatio < hcLook.textFloor - epsilon) {
                failures += "$hcTag TILE text contrast ${"%.2f".format(hcTileRatio)} < ${hcLook.textFloor}"
            }
        }

        assertTrue(
            "Press QUIET TILE contract failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveThemedTabRowStyleScalesSegmentedTextIndicatorHeightInHighContrast() {
        val textSegPacks = LayoutPacks.ALL.filter { it.look.seg == SegStyle.TEXT }
        assertTrue(
            "Expected RULE_RAIL among SegStyle.TEXT packs",
            LayoutPacks.RULE_RAIL in textSegPacks,
        )
        val palette = Palettes.ALL.first()

        for (pack in textSegPacks) {
            val stdCs = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val stdExtra = buildLinkpointExtraColors(palette, pack, stdCs, highContrast = false)
            val stdLook = LookResolver.resolve(pack, stdCs, stdExtra, highContrast = false)
            val stdStyle = resolveThemedTabRowStyle(look = stdLook, colorScheme = stdCs)
            assertEquals("${pack.key} standard indicatorHeight must be 2.dp", 2.dp, stdStyle.indicatorHeight)
            assertTrue(
                "${pack.key} standard indicatorHeight (${stdStyle.indicatorHeight}) must exceed dividerThickness (${stdStyle.dividerThickness})",
                requireNotNull(stdStyle.indicatorHeight) > stdStyle.dividerThickness,
            )

            val hcCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val hcExtra = buildLinkpointExtraColors(palette, pack, hcCs, highContrast = true)
            val hcLook = LookResolver.resolve(pack, hcCs, hcExtra, highContrast = true)
            val hcStyle = resolveThemedTabRowStyle(look = hcLook, colorScheme = hcCs)
            assertEquals("${pack.key} High Contrast indicatorHeight must be 3.dp", 3.dp, hcStyle.indicatorHeight)
            assertTrue(
                "${pack.key} High Contrast indicatorHeight (${hcStyle.indicatorHeight}) must exceed dividerThickness (${hcStyle.dividerThickness})",
                requireNotNull(hcStyle.indicatorHeight) > hcStyle.dividerThickness,
            )
        }

        // SegStyle.PIVOT keeps 2.dp in both standard and High Contrast modes.
        val pivotPack = LayoutPacks.METRO
        for (highContrast in listOf(false, true)) {
            val cs = buildLinkpointColorScheme(palette, pivotPack, highContrast = highContrast)
            val extra = buildLinkpointExtraColors(palette, pivotPack, cs, highContrast = highContrast)
            val look = LookResolver.resolve(pivotPack, cs, extra, highContrast = highContrast)
            val style = resolveThemedTabRowStyle(look = look, colorScheme = cs)
            assertEquals("METRO (hc=$highContrast) indicatorHeight must be 2.dp", 2.dp, style.indicatorHeight)
        }

        // Non-text, non-pivot packs keep null so Material 3 default indicator height is used.
        val defaultPack = LayoutPacks.DEFAULT
        for (highContrast in listOf(false, true)) {
            val cs = buildLinkpointColorScheme(palette, defaultPack, highContrast = highContrast)
            val extra = buildLinkpointExtraColors(palette, defaultPack, cs, highContrast = highContrast)
            val look = LookResolver.resolve(defaultPack, cs, extra, highContrast = highContrast)
            val style = resolveThemedTabRowStyle(look = look, colorScheme = cs)
            assertNull("DEFAULT (hc=$highContrast) indicatorHeight must be null", style.indicatorHeight)
        }
    }

    @Test
    fun terminalWireframePacksEnforceDefaultBordersAndOpaqueSurfacesAcrossAll64Palettes() {
        val terminalPacks = LayoutPacks.ALL.filter { LookResolver.chromeProfileFor(it) == ChromeProfile.TERMINAL_CRT }
        assertTrue("Expected at least one TERMINAL_CRT layout pack", terminalPacks.isNotEmpty())
        assertTrue("Expected LayoutPacks.TERMINAL in TERMINAL_CRT packs", terminalPacks.any { it.key == LayoutPacks.TERMINAL.key })

        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            for (palette in Palettes.ALL) {
                for (pack in terminalPacks) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val tag = "${palette.key}/${pack.key}/hc=$highContrast"
                    assertEquals("$tag must resolve TERMINAL_CRT", ChromeProfile.TERMINAL_CRT, look.chromeProfile)
                    assertTrue("$tag must enable usesWireframeChromePolicy", look.usesWireframeChromePolicy)

                    val subOpaqueFill = cs.primary.copy(alpha = 0.16f)

                    for (role in ThemedSurfaceRole.entries) {
                        val expectedDefaultBorder = when (role) {
                            ThemedSurfaceRole.PANEL -> look.panelBorder
                            ThemedSurfaceRole.VIEWPORT_OVERLAY -> look.viewportOverlayBorder
                            ThemedSurfaceRole.CARD, ThemedSurfaceRole.TILE, ThemedSurfaceRole.BADGE -> look.cardBorder
                        }

                        // 1. Default border enforced when allowBorderlessInBrutalist = false
                        val enforcedStyle = resolveThemedSurfaceStyle(
                            look = look,
                            colorScheme = cs,
                            role = role,
                            useDefaultBorder = false,
                            allowBorderlessInBrutalist = false,
                        )
                        if (enforcedStyle.border != expectedDefaultBorder) {
                            failures += "$tag role=$role enforcedStyle border ${enforcedStyle.border} != $expectedDefaultBorder"
                        }

                        val enforcedBackdrop = resolveThemedSurfaceBackdropPolicy(
                            surfaceTreatment = look.surfaceTreatment,
                            colorScheme = cs,
                            glassEnabled = false,
                            resolvedContainerColor = subOpaqueFill,
                            defaultBorder = expectedDefaultBorder,
                            useDefaultBorder = false,
                            highContrast = highContrast,
                            minTextContrast = look.textFloor,
                            minChromeContrast = look.chromeFloor,
                            chromeProfile = look.chromeProfile,
                            allowBorderlessInBrutalist = false,
                        )
                        if (enforcedBackdrop.surfaceBorder != expectedDefaultBorder) {
                            failures += "$tag role=$role enforcedBackdrop border ${enforcedBackdrop.surfaceBorder} != $expectedDefaultBorder"
                        }
                        if (enforcedBackdrop.surfaceColor.alpha < 0.9999f) {
                            failures += "$tag role=$role enforcedBackdrop kept sub-opaque alpha=${enforcedBackdrop.surfaceColor.alpha}"
                        }

                        // 2. Explicit opt-out stays borderless in Terminal mode
                        val optOutStyle = resolveThemedSurfaceStyle(
                            look = look,
                            colorScheme = cs,
                            role = role,
                            useDefaultBorder = false,
                            allowBorderlessInBrutalist = true,
                        )
                        if (optOutStyle.border != null) {
                            failures += "$tag role=$role optOutStyle expected null border but got ${optOutStyle.border}"
                        }
                        val optOutBackdrop = resolveThemedSurfaceBackdropPolicy(
                            surfaceTreatment = look.surfaceTreatment,
                            colorScheme = cs,
                            glassEnabled = false,
                            resolvedContainerColor = enforcedStyle.containerColor,
                            defaultBorder = expectedDefaultBorder,
                            useDefaultBorder = false,
                            highContrast = highContrast,
                            minTextContrast = look.textFloor,
                            minChromeContrast = look.chromeFloor,
                            chromeProfile = look.chromeProfile,
                            allowBorderlessInBrutalist = true,
                        )
                        if (optOutBackdrop.surfaceBorder != null) {
                            failures += "$tag role=$role optOutBackdrop expected null border"
                        }

                        // 3. Translucent caller containerColor composites to alpha == 1f; Transparent stays Transparent
                        val resolvedFill = resolveThemedSurfaceContainerColor(
                            look = look,
                            colorScheme = cs,
                            role = role,
                            containerColor = subOpaqueFill,
                        )
                        if (resolvedFill.alpha < 0.9999f) {
                            failures += "$tag role=$role resolveThemedSurfaceContainerColor kept sub-opaque alpha=${resolvedFill.alpha}"
                        }
                        val transparentFill = resolveThemedSurfaceContainerColor(
                            look = look,
                            colorScheme = cs,
                            role = role,
                            containerColor = Color.Transparent,
                        )
                        if (transparentFill != Color.Transparent) {
                            failures += "$tag role=$role resolveThemedSurfaceContainerColor altered Color.Transparent"
                        }
                    }

                    // 4. Nested Aero gloss inset border fallback matches Brutalist wireframe policy
                    val brutalistInset = resolveThemedSurfaceBackdropPolicy(
                        surfaceTreatment = SurfaceTreatment.GLOSS,
                        colorScheme = cs,
                        glassEnabled = true,
                        resolvedContainerColor = cs.surfaceContainer,
                        defaultBorder = look.cardBorder,
                        useDefaultBorder = true,
                        inAeroGlossHost = true,
                        highContrast = highContrast,
                        chromeProfile = ChromeProfile.BRUTALIST,
                    )
                    val terminalInset = resolveThemedSurfaceBackdropPolicy(
                        surfaceTreatment = SurfaceTreatment.GLOSS,
                        colorScheme = cs,
                        glassEnabled = true,
                        resolvedContainerColor = cs.surfaceContainer,
                        defaultBorder = look.cardBorder,
                        useDefaultBorder = true,
                        inAeroGlossHost = true,
                        highContrast = highContrast,
                        chromeProfile = ChromeProfile.TERMINAL_CRT,
                    )
                    if (terminalInset.surfaceBorder != brutalistInset.surfaceBorder) {
                        failures += "$tag nested inset border mismatch: terminal=${terminalInset.surfaceBorder} vs brutalist=${brutalistInset.surfaceBorder}"
                    }
                }
            }
        }

        assertTrue(
            "Terminal wireframe surface/backdrop failures (${failures.size}):\n${failures.take(30).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun resolveThemedIconButtonContainerStyleReturnsSolidDisabledActiveBorderForWireframeProfiles() {
        val wireframePacks = LayoutPacks.ALL.filter { LookResolver.chromeProfileFor(it).usesWireframeChromePolicy }
        assertTrue(wireframePacks.any { LookResolver.chromeProfileFor(it) == ChromeProfile.BRUTALIST })
        assertTrue(wireframePacks.any { LookResolver.chromeProfileFor(it) == ChromeProfile.TERMINAL_CRT })

        val standardNonTonalPack = LayoutPacks.ALL.first {
            LookResolver.chromeProfileFor(it) == ChromeProfile.STANDARD && it.look.card != CardStyle.TONAL
        }
        val transparentColors = IconButtonColors(
            containerColor = Color.Transparent,
            contentColor = Color.White,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = Color.Gray,
        )

        for (palette in Palettes.ALL) {
            for (pack in wireframePacks) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)

                    val style = resolveThemedIconButtonContainerStyle(
                        look = look,
                        enabled = false,
                        activeContainer = true,
                        baseColors = transparentColors,
                        defaultColors = transparentColors,
                        hasCustomColors = false,
                        secondaryContainer = cs.secondaryContainer,
                        onSecondaryContainer = cs.onSecondaryContainer,
                        primary = cs.primary,
                        stateTokens = null,
                    )
                    assertEquals(
                        "${palette.key}/${pack.key}/hc=$highContrast disabled active icon button must use solid primary border",
                        cs.primary,
                        style.borderColor,
                    )
                    assertEquals(1f, requireNotNull(style.borderColor).alpha, 0.0001f)
                }
            }
        }

        // Standard non-tonal pack keeps translucent 0.38f disabled border in standard contrast, solid in high contrast.
        val samplePalette = Palettes.ALL.first()
        val stdCs = buildLinkpointColorScheme(samplePalette, standardNonTonalPack, highContrast = false)
        val stdExtra = buildLinkpointExtraColors(samplePalette, standardNonTonalPack, stdCs, highContrast = false)
        val stdLook = LookResolver.resolve(standardNonTonalPack, stdCs, stdExtra, highContrast = false)
        val stdStyle = resolveThemedIconButtonContainerStyle(
            look = stdLook,
            enabled = false,
            activeContainer = true,
            baseColors = transparentColors,
            defaultColors = transparentColors,
            hasCustomColors = false,
            secondaryContainer = stdCs.secondaryContainer,
            onSecondaryContainer = stdCs.onSecondaryContainer,
            primary = stdCs.primary,
            stateTokens = null,
        )
        assertEquals(stdCs.primary.copy(alpha = 0.38f), stdStyle.borderColor)

        val hcCs = buildLinkpointColorScheme(samplePalette, standardNonTonalPack, highContrast = true)
        val hcExtra = buildLinkpointExtraColors(samplePalette, standardNonTonalPack, hcCs, highContrast = true)
        val hcLook = LookResolver.resolve(standardNonTonalPack, hcCs, hcExtra, highContrast = true)
        val hcStyle = resolveThemedIconButtonContainerStyle(
            look = hcLook,
            enabled = false,
            activeContainer = true,
            baseColors = transparentColors,
            defaultColors = transparentColors,
            hasCustomColors = false,
            secondaryContainer = hcCs.secondaryContainer,
            onSecondaryContainer = hcCs.onSecondaryContainer,
            primary = hcCs.primary,
            stateTokens = null,
        )
        assertEquals(hcCs.primary, hcStyle.borderColor)
    }

    @Test
    fun sharpBevelSurfacesAndCardsPreserveContrastCompliantSemanticBordersWhileSuppressingNeutralOutlinesAcrossAllPalettes() {
        assertTrue("Expected at least 64 canonical palettes", Palettes.ALL.size >= 64)
        val sharpPacks = listOf(
            LayoutPacks.ALL.first { it.navChrome == NavChrome.WINAMP_CLASSIC },
            LayoutPacks.ALL.first { it.navChrome == NavChrome.WIN95_CLASSIC },
        )
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (pack in sharpPacks) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    val tag = "${palette.key}×${pack.key}(hc=$highContrast)"
                    val dangerBg = cs.subtleContainerTint(
                        tone = ContainerTone.ERROR,
                        highContrast = highContrast,
                        brutalist = look.usesWireframeChromePolicy,
                    )
                    val dangerContrastBg = if (dangerBg.alpha < 1f) {
                        dangerBg.compositeOver(cs.surface)
                    } else {
                        dangerBg
                    }
                    val rawErrorStroke = BorderStroke(1.dp, cs.error)
                    val neutralOutlineStroke = BorderStroke(1.dp, cs.outline)
                    val neutralOutlineVariantStroke = BorderStroke(1.dp, cs.outlineVariant)

                    if (
                        !shouldSuppressSharpBevelSurfaceBorder(
                            look = look,
                            border = null,
                            containerColor = look.cardSurface,
                            borderColor = null,
                            colorScheme = cs,
                        )
                    ) {
                        failures += "$tag resting neutral sharp bevel surface must suppress border"
                    }
                    if (
                        !shouldSuppressSharpBevelSurfaceBorder(
                            look = look,
                            border = neutralOutlineStroke,
                            containerColor = look.cardSurface,
                            colorScheme = cs,
                        ) || !shouldSuppressSharpBevelSurfaceBorder(
                            look = look,
                            border = null,
                            containerColor = look.cardSurface,
                            borderColor = cs.outlineVariant,
                            colorScheme = cs,
                        )
                    ) {
                        failures += "$tag neutral outline/outlineVariant border must remain suppressed"
                    }
                    if (
                        shouldSuppressSharpBevelSurfaceBorder(
                            look = look,
                            border = null,
                            containerColor = dangerBg,
                            borderColor = cs.error,
                            colorScheme = cs,
                        ) || shouldSuppressSharpBevelSurfaceBorder(
                            look = look,
                            border = rawErrorStroke,
                            containerColor = look.cardSurface,
                            colorScheme = cs,
                        )
                    ) {
                        failures += "$tag semantic error borderColor/BorderStroke must not be suppressed"
                    }

                    // Resting neutral surfaces and neutral outline strokes stay borderless.
                    val (_, restingSurfacePolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.CARD,
                    )
                    if (restingSurfacePolicy.surfaceBorder != null) {
                        failures += "$tag resting sharp bevel surface must have surfaceBorder == null"
                    }
                    val (_, outlineSurfacePolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.CARD,
                        borderColor = cs.outline,
                    )
                    if (outlineSurfacePolicy.surfaceBorder != null) {
                        failures += "$tag cs.outline sharp bevel surface must have surfaceBorder == null"
                    }
                    val restingCardPolicy = resolveThemedCardSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = true,
                    )
                    if (restingCardPolicy.surfaceBorder != null) {
                        failures += "$tag resting sharp bevel card must have surfaceBorder == null"
                    }
                    val outlineVariantCardPolicy = resolveThemedCardSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = true,
                        border = neutralOutlineVariantStroke,
                    )
                    if (outlineVariantCardPolicy.surfaceBorder != null) {
                        failures += "$tag cs.outlineVariant sharp bevel card must have surfaceBorder == null"
                    }

                    // Explicit semantic error borders (both borderColor and BorderStroke) must be preserved
                    // and calibrated to meet look.chromeFloor against the resolved container color.
                    val (_, dangerSurfacePolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.CARD,
                        containerColor = dangerBg,
                        borderColor = cs.error,
                    )
                    val dangerSurfaceBorder = dangerSurfacePolicy.surfaceBorder
                    val dangerSurfaceBorderColor = (dangerSurfaceBorder?.brush as? SolidColor)?.value
                    if (dangerSurfaceBorderColor == null) {
                        failures += "$tag danger sharp bevel surface must preserve non-null SolidColor surfaceBorder"
                    } else {
                        val ratio = ColorContrast.compositedContrastRatio(dangerSurfaceBorderColor, dangerContrastBg)
                        if (ratio < look.chromeFloor - epsilon) {
                            failures += "$tag danger surface border contrast ${"%.2f".format(ratio)} < ${look.chromeFloor}"
                        }
                    }

                    val (_, strokeSurfacePolicy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = true,
                        role = ThemedSurfaceRole.CARD,
                        border = rawErrorStroke,
                    )
                    val strokeSurfaceColor = (strokeSurfacePolicy.surfaceBorder?.brush as? SolidColor)?.value
                    if (strokeSurfaceColor == null) {
                        failures += "$tag semantic BorderStroke sharp bevel surface must preserve surfaceBorder"
                    } else {
                        val ratio = ColorContrast.compositedContrastRatio(strokeSurfaceColor, look.cardSurface)
                        if (ratio < look.chromeFloor - epsilon) {
                            failures += "$tag semantic BorderStroke surface contrast ${"%.2f".format(ratio)} < ${look.chromeFloor}"
                        }
                    }

                    val cardColorPolicy = resolveThemedCardSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = true,
                        containerColor = dangerBg,
                        borderColor = cs.error,
                    )
                    val cardColorBorder = (cardColorPolicy.surfaceBorder?.brush as? SolidColor)?.value
                    if (cardColorBorder == null) {
                        failures += "$tag danger sharp bevel card borderColor must preserve surfaceBorder"
                    } else {
                        val ratio = ColorContrast.compositedContrastRatio(cardColorBorder, dangerContrastBg)
                        if (ratio < look.chromeFloor - epsilon) {
                            failures += "$tag danger card borderColor contrast ${"%.2f".format(ratio)} < ${look.chromeFloor}"
                        }
                    }

                    val cardStrokePolicy = resolveThemedCardSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = true,
                        border = rawErrorStroke,
                    )
                    val cardStrokeColor = (cardStrokePolicy.surfaceBorder?.brush as? SolidColor)?.value
                    if (cardStrokeColor == null) {
                        failures += "$tag semantic BorderStroke sharp bevel card must preserve surfaceBorder"
                    } else {
                        val ratio = ColorContrast.compositedContrastRatio(cardStrokeColor, look.cardSurface)
                        if (ratio < look.chromeFloor - epsilon) {
                            failures += "$tag semantic BorderStroke card contrast ${"%.2f".format(ratio)} < ${look.chromeFloor}"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Sharp bevel semantic border contract failures (${failures.size}):\n" +
                failures.take(40).joinToString("\n"),
            failures.isEmpty(),
        )
    }
}
