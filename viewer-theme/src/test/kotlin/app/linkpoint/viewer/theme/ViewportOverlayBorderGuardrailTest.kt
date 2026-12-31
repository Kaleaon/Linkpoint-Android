package app.linkpoint.viewer.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.core.ViewportOverlayRoleScanner
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveFrostedSurfaceTreatment
import app.linkpoint.viewer.ui.components.resolveThemedSurfaceStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guardrail tests for [app.linkpoint.viewer.ui.components.ThemedViewportOverlay] and
 * [ThemedSurfaceRole.VIEWPORT_OVERLAY]:
 *
 * 1. Verifies that all migrated floating 3D overlays (HUD pills, banners, modal drawers,
 *    tablet dialogs, map sheets, and camera trackpad) resolve non-null contrast-clamped
 *    1dp borders in Metro standard mode and 2dp borders meeting the high-contrast chrome floor
 *    in Metro high-contrast mode across canonical palettes.
 * 2. Verifies that Metro flat border suppression for non-floating `CARD` and `TILE` surfaces
 *    remains untouched.
 * 3. Runs [ViewportOverlayRoleScanner] across monitored viewport overlay files to ensure zero
 *    unallowlisted raw `ThemedSurface(...)` calls omit `ThemedSurfaceRole.VIEWPORT_OVERLAY`, and
 *    verifies that the scanner rejects simulated raw non-overlay calls.
 */
class ViewportOverlayBorderGuardrailTest {

    private data class OverlayStyleCase(
        val name: String,
        val containerColor: Color,
        val borderColor: Color?,
        val checkActiveContrast: Boolean = true,
    )

    private fun buildNineOverlayCases(
        cs: ColorScheme,
        look: ResolvedLook,
    ): List<OverlayStyleCase> {
        val stateTokens = ThemedControlStateTokens.resolve(look, cs, highContrast = look.highContrast)
        val bannerSurface = cs.hudOverlaySurface(look)
        val bannerBorder = cs.hudOverlayBorderColor(
            look = look,
            minAlpha = look.hudBannerBorderAlpha,
            surfaceBackground = bannerSurface,
        )
        val adjustSurface = cs.surfaceContainer.copy(alpha = look.hudBannerSurfaceAlpha)
        val adjustBorder = cs.hudOverlayBorderColor(
            look = look,
            minAlpha = look.hudBannerBorderAlpha,
            surfaceBackground = adjustSurface,
        )
        val recessedColors = cs.hudRecessedOverlayColors(look)
        val captionSurface = cs.hudOverlaySurface(look)
        val captionBorder = cs.hudOverlayBorderColor(
            look = look,
            baseColor = cs.primary,
            surfaceBackground = captionSurface,
        )

        return listOf(
            // 1. LookCompareOverlay bypass pill (default, active, disabled)
            OverlayStyleCase(
                name = "LookCompareOverlay.bypassPill(default)",
                containerColor = cs.surfaceContainerHigh,
                borderColor = cs.outlineVariant,
            ),
            OverlayStyleCase(
                name = "LookCompareOverlay.bypassPill(active)",
                containerColor = cs.primaryContainer,
                borderColor = cs.primary,
            ),
            OverlayStyleCase(
                name = "LookCompareOverlay.bypassPill(disabled)",
                containerColor = stateTokens.hudDisabledContainerColor,
                borderColor = stateTokens.hudDisabledBorderColor,
                checkActiveContrast = false,
            ),
            // 2. LookCompareOverlay split-wipe drag handle
            OverlayStyleCase(
                name = "LookCompareOverlay.splitWipeDragHandle",
                containerColor = cs.hudOverlaySurface(look, cs.surfaceContainerLowest),
                borderColor = cs.primary,
            ),
            // 3. BuildMarqueeOverlay build_selection_mode_pill (inherits look.viewportOverlayBorder)
            OverlayStyleCase(
                name = "BuildMarqueeOverlay.build_selection_mode_pill",
                containerColor = bannerSurface,
                borderColor = null,
            ),
            // 4. TerrainSculptStudio terrain_sculpt_feedback_pill (inherits look.viewportOverlayBorder)
            OverlayStyleCase(
                name = "TerrainSculptStudio.terrain_sculpt_feedback_pill",
                containerColor = bannerSurface,
                borderColor = null,
            ),
            // 5. WorldStatusBanners ShowFriendsOnlyHudBanner
            OverlayStyleCase(
                name = "WorldStatusBanners.ShowFriendsOnlyHudBanner",
                containerColor = bannerSurface,
                borderColor = bannerBorder,
            ),
            // 6. WorldStatusBanners WorldFrozenBanner
            OverlayStyleCase(
                name = "WorldStatusBanners.WorldFrozenBanner",
                containerColor = bannerSurface,
                borderColor = bannerBorder,
            ),
            // 7. WorldStatusBanners WorldQuickTouchBanner
            OverlayStyleCase(
                name = "WorldStatusBanners.WorldQuickTouchBanner",
                containerColor = bannerSurface,
                borderColor = bannerBorder,
            ),
            // 8. WorldModeBanners HudAdjustModeBanner
            OverlayStyleCase(
                name = "WorldModeBanners.HudAdjustModeBanner",
                containerColor = adjustSurface,
                borderColor = adjustBorder,
            ),
            // 9. VoiceActionCoordinator VoiceLiveCaptionOverlay (normal + recessed)
            OverlayStyleCase(
                name = "VoiceActionCoordinator.VoiceLiveCaptionOverlay(normal)",
                containerColor = captionSurface,
                borderColor = captionBorder,
            ),
            OverlayStyleCase(
                name = "VoiceActionCoordinator.VoiceLiveCaptionOverlay(recessed)",
                containerColor = recessedColors.surface,
                borderColor = recessedColors.border,
            ),
            // 10. WorldMapCanvasAndTiles floating HUD overlays (standard outline + semantic error)
            OverlayStyleCase(
                name = "WorldMapCanvasAndTiles.hudOverlay(outline)",
                containerColor = bannerSurface,
                borderColor = cs.outlineVariant,
            ),
            OverlayStyleCase(
                name = "WorldMapCanvasAndTiles.map_search_error",
                containerColor = bannerSurface,
                borderColor = cs.error,
            ),
            // 11. MaterialEditorDialog bounded tablet modal
            OverlayStyleCase(
                name = "MaterialEditorDialog.boundedTabletModal",
                containerColor = cs.background,
                borderColor = null,
            ),
            // 12. PlacesDrawerModalOverlay slide-over drawer
            OverlayStyleCase(
                name = "PlacesDrawerModalOverlay.drawer",
                containerColor = look.panelSurface,
                borderColor = null,
            ),
            // 13. NotificationCenterUi slide-over drawer
            OverlayStyleCase(
                name = "NotificationCenterUi.drawer",
                containerColor = look.panelSurface,
                borderColor = null,
            ),
            // 14. WardrobeHygieneDrawer modal drawer
            OverlayStyleCase(
                name = "WardrobeHygieneDrawer.drawer",
                containerColor = look.panelSurface,
                borderColor = null,
            ),
            // 15. MapInspectorUi floating World Map inspector sheet
            OverlayStyleCase(
                name = "MapInspectorUi.sheet",
                containerColor = cs.surfaceContainerLow,
                borderColor = null,
            ),
            // 16. WorldTouchCockpitTrackpad camera orbit trackpad
            OverlayStyleCase(
                name = "WorldTouchCockpitTrackpad.cameraTrackpad",
                containerColor = cs.surfaceContainerLow,
                borderColor = null,
            ),
        )
    }

    @Test
    fun metroStandardResolvesOneDpContrastClampedBorderForAllNineOverlays() {
        val pack = LayoutPacks.METRO
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra, highContrast = false)

            for (case in buildNineOverlayCases(cs, look)) {
                val style = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    containerColor = case.containerColor,
                    borderColor = case.borderColor,
                )
                val border = style.border
                if (border == null) {
                    failures += "${palette.key}/${case.name}: expected non-null 1dp border in Metro standard mode"
                    continue
                }
                if (border.width != 1.dp) {
                    failures += "${palette.key}/${case.name}: expected 1.dp border width in Metro standard mode, got ${border.width}"
                }
                val solidColor = (border.brush as? SolidColor)?.value
                if (solidColor == null) {
                    failures += "${palette.key}/${case.name}: expected SolidColor border brush"
                    continue
                }
                if (case.checkActiveContrast) {
                    val contrastBg = if (case.borderColor == null) {
                        look.viewportOverlaySurface.copy(alpha = 1f)
                    } else if (style.containerColor.alpha < 1f) {
                        ColorContrast.compositeOver(style.containerColor, cs.background)
                    } else {
                        style.containerColor
                    }
                    val ratio = ColorContrast.contrastRatio(solidColor, contrastBg)
                    if (ratio < ColorContrast.WCAG_AA_CHROME) {
                        failures += "${palette.key}/${case.name}: border contrast ${"%.2f".format(ratio)}:1 < ${ColorContrast.WCAG_AA_CHROME}:1"
                    }
                }
            }
        }

        assertTrue(
            "Metro standard viewport overlay border guardrail failed:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun metroHighContrastResolvesTwoDpBorderMeetingHighContrastChromeFloorForAllNineOverlays() {
        val pack = LayoutPacks.METRO
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, pack, highContrast = true)
            val extra = buildLinkpointExtraColors(palette, pack, scheme = cs, highContrast = true)
            val look = LookResolver.resolve(pack, cs, extra, highContrast = true)

            for (case in buildNineOverlayCases(cs, look)) {
                val style = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    containerColor = case.containerColor,
                    borderColor = case.borderColor,
                )
                val border = style.border
                if (border == null) {
                    failures += "${palette.key}/${case.name}: expected non-null 2dp border in Metro high-contrast mode"
                    continue
                }
                if (border.width != 2.dp) {
                    failures += "${palette.key}/${case.name}: expected 2.dp border width in Metro high-contrast mode, got ${border.width}"
                }
                val solidColor = (border.brush as? SolidColor)?.value
                if (solidColor == null) {
                    failures += "${palette.key}/${case.name}: expected SolidColor border brush"
                    continue
                }
                val contrastBg = if (case.borderColor == null) {
                    look.viewportOverlaySurface.copy(alpha = 1f)
                } else if (style.containerColor.alpha < 1f) {
                    ColorContrast.compositeOver(style.containerColor, cs.background)
                } else {
                    style.containerColor
                }
                val ratio = ColorContrast.contrastRatio(solidColor, contrastBg)
                if (ratio < ColorContrast.WCAG_HIGH_CONTRAST_CHROME) {
                    failures += "${palette.key}/${case.name}: HC border contrast ${"%.2f".format(ratio)}:1 < ${ColorContrast.WCAG_HIGH_CONTRAST_CHROME}:1"
                }
            }
        }

        assertTrue(
            "Metro high-contrast viewport overlay border guardrail failed:\n${failures.joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun migratedModalOverlaysPreserveEdgeToEdgeBorderlessAndOpaquePanelFillsInMetro() {
        val pack = LayoutPacks.METRO
        for (highContrast in listOf(false, true)) {
            val expectedWidth = if (highContrast) 2.dp else 1.dp
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, scheme = cs, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)

                // MaterialEditorDialog: bounded tablet modal gets Metro overlay border; full-screen phone stays borderless.
                val boundedMaterialEditor = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    containerColor = cs.background,
                    useDefaultBorder = true,
                    allowBorderlessInBrutalist = false,
                    allowSurfaceTreatment = false,
                )
                assertEquals(
                    "${palette.key} hc=$highContrast MaterialEditorDialog bounded modal must preserve cs.background",
                    cs.background,
                    boundedMaterialEditor.containerColor,
                )
                assertEquals(
                    "${palette.key} hc=$highContrast MaterialEditorDialog bounded modal must get $expectedWidth border",
                    expectedWidth,
                    boundedMaterialEditor.border?.width,
                )

                val fullScreenMaterialEditor = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    containerColor = cs.background,
                    useDefaultBorder = false,
                    allowBorderlessInBrutalist = true,
                    allowSurfaceTreatment = false,
                )
                assertNull(
                    "${palette.key} hc=$highContrast MaterialEditorDialog full-screen phone mode must stay borderless",
                    fullScreenMaterialEditor.border,
                )

                // PlacesDrawerModalOverlay: docked slide-over drawer gets Metro overlay border; full-width stays borderless.
                val dockedPlacesDrawer = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    containerColor = look.panelSurface,
                    useDefaultBorder = true,
                )
                assertEquals(
                    "${palette.key} hc=$highContrast PlacesDrawerModalOverlay must preserve opaque look.panelSurface",
                    look.panelSurface,
                    dockedPlacesDrawer.containerColor,
                )
                assertEquals(
                    "${palette.key} hc=$highContrast PlacesDrawerModalOverlay docked mode must get $expectedWidth border",
                    expectedWidth,
                    dockedPlacesDrawer.border?.width,
                )

                val fullWidthPlacesDrawer = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    containerColor = look.panelSurface,
                    useDefaultBorder = false,
                )
                assertNull(
                    "${palette.key} hc=$highContrast PlacesDrawerModalOverlay full-width mode must stay borderless",
                    fullWidthPlacesDrawer.border,
                )
            }
        }
    }

    @Test
    fun nonMetroLayoutPacksKeepIdenticalBorderForViewportOverlayAndPanel() {
        val palette = Palettes.ALL.first()
        for (pack in LayoutPacks.ALL.filter { it.look.card != CardStyle.FLAT }) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, scheme = cs, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)

                val panelStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    role = ThemedSurfaceRole.PANEL,
                    containerColor = look.panelSurface,
                )
                val overlayStyle = resolveThemedSurfaceStyle(
                    look = look,
                    colorScheme = cs,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    containerColor = look.panelSurface,
                )
                assertEquals(
                    "${pack.key} hc=$highContrast VIEWPORT_OVERLAY must match PANEL border on non-Metro packs",
                    panelStyle.border,
                    overlayStyle.border,
                )
            }
        }
    }

    @Test
    fun metroFlatBorderSuppressionForCardAndTileRemainsIntact() {
        val pack = LayoutPacks.METRO
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
        val extra = buildLinkpointExtraColors(palette, pack)
        val look = LookResolver.resolve(pack, cs, extra, highContrast = false)

        val restingCardStyle = resolveThemedSurfaceStyle(
            look = look,
            colorScheme = cs,
            role = ThemedSurfaceRole.CARD,
        )
        assertNull("Metro resting CARD role must remain borderless", restingCardStyle.border)

        val restingTileStyle = resolveThemedSurfaceStyle(
            look = look,
            colorScheme = cs,
            role = ThemedSurfaceRole.TILE,
        )
        assertNull("Metro resting TILE role must remain borderless", restingTileStyle.border)

        val explicitCardStyle = resolveThemedSurfaceStyle(
            look = look,
            colorScheme = cs,
            role = ThemedSurfaceRole.CARD,
            borderColor = cs.primary,
        )
        assertNotNull("Metro CARD role must preserve explicit caller border", explicitCardStyle.border)

        val explicitTileStyle = resolveThemedSurfaceStyle(
            look = look,
            colorScheme = cs,
            role = ThemedSurfaceRole.TILE,
            borderColor = cs.primary,
        )
        assertNotNull("Metro TILE role must preserve explicit caller border", explicitTileStyle.border)

        val overlayStyle = resolveThemedSurfaceStyle(
            look = look,
            colorScheme = cs,
            role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
            borderColor = cs.primary,
        )
        assertNotNull("Metro VIEWPORT_OVERLAY role must preserve border", overlayStyle.border)
    }

    @Test
    fun monitoredViewportOverlayFilesHaveNoUnallowlistedNonOverlayThemedSurfaceCalls() {
        val uiRoots = ViewportOverlayRoleScanner.resolveUiRoots()
        val violations = ViewportOverlayRoleScanner.scanDirectories(uiRoots)
        assertTrue(
            "Found unallowlisted raw ThemedSurface(...) calls omitting ThemedSurfaceRole.VIEWPORT_OVERLAY:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerRejectsSimulatedRawThemedSurfaceWithoutViewportOverlayRoleAndAllowsCompliantForms() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            import app.linkpoint.viewer.ui.components.ThemedSurface
            import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
            import app.linkpoint.viewer.ui.components.ThemedViewportOverlay

            @Composable
            fun SampleViewportOverlay() {
                // Compliant: dedicated wrapper
                ThemedViewportOverlay(shape = look.badgeShape) {
                    Text("Wrapper")
                }
                // Compliant: explicit VIEWPORT_OVERLAY role
                ThemedSurface(
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    shape = look.badgeShape,
                ) {
                    Text("ExplicitRole")
                }
                // Compliant: explicit borderless opt-out (scrim / passthrough)
                ThemedSurface(
                    useDefaultBorder = false,
                    containerColor = Color.Transparent,
                ) {
                    Text("Scrim")
                }
                // Violation 1: default CARD role omitted
                ThemedSurface(
                    shape = look.badgeShape,
                    borderColor = cs.primary,
                ) {
                    Text("MissingRole")
                }
                // Violation 2: PANEL role bypass
                ThemedSurface(
                    role = ThemedSurfaceRole.PANEL,
                    borderColor = cs.outlineVariant,
                ) {
                    Text("PanelRole")
                }
                // Violation 3: BADGE role bypass
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                ) {
                    Text("BadgeRole")
                }
            }
            """.trimIndent()

        val violations = ViewportOverlayRoleScanner.scanSource("SimulatedOverlay.kt", sample)
        assertEquals("Expected exactly 3 non-overlay violations, got: $violations", 3, violations.size)
        assertEquals(27, violations[0].lineNumber)
        assertEquals(34, violations[1].lineNumber)
        assertEquals(41, violations[2].lineNumber)
    }

    @Test
    fun monitoredViewportOverlayFilesHaveNoOuterColorCapturesInsideOverlayLambdas() {
        val uiRoots = ViewportOverlayRoleScanner.resolveUiRoots()
        val violations = ViewportOverlayRoleScanner.scanDirectoriesForOuterColorCaptures(uiRoots)
        assertTrue(
            "Found outer color-token captures inside frosted viewport overlay lambdas:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun scannerRejectsSimulatedOuterColorCapturesInsideViewportOverlayAndAllowsCalibratedInnerReads() {
        val sample =
            """
            package app.linkpoint.viewer.ui
            import androidx.compose.material3.LocalContentColor
            import androidx.compose.material3.MaterialTheme
            import androidx.compose.material3.Text
            import app.linkpoint.viewer.ui.components.ThemedSurface
            import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
            import app.linkpoint.viewer.ui.components.ThemedViewportOverlay

            @Composable
            fun SampleCalibratedOverlays() {
                val cs = MaterialTheme.colorScheme
                val bannerColors = cs.opaqueContainerColors(ContainerTone.TERTIARY)
                val fgColor = cs.onPrimaryContainer

                val badHelper: @Composable () -> Unit = {
                    Text("Bad helper", color = cs.error)
                }

                // Compliant: reads inner MaterialTheme.colorScheme and inherits LocalContentColor
                ThemedViewportOverlay(containerColor = cs.surfaceContainerHigh, contentColor = fgColor) {
                    val innerCs = MaterialTheme.colorScheme
                    Text("OK inner", color = innerCs.primary)
                    Text("OK inherited")
                }

                // Compliant: shadows cs with inner MaterialTheme.colorScheme
                ThemedSurface(role = ThemedSurfaceRole.VIEWPORT_OVERLAY, containerColor = cs.surfaceContainer) {
                    val cs = MaterialTheme.colorScheme
                    Text("OK shadowed", color = cs.onSurfaceVariant)
                }

                // Violation 1 & 2: outer cs.primary and fgColor inside ThemedViewportOverlay
                ThemedViewportOverlay(containerColor = cs.primaryContainer, contentColor = fgColor) {
                    Text("Bad primary", color = cs.primary)
                    Text("Bad fg", color = fgColor)
                }

                // Violation 3 & 4: outer bannerColors.content and helper lambda capturing outer cs.error
                ThemedSurface(
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    containerColor = bannerColors.container,
                    contentColor = bannerColors.content,
                ) {
                    Text("Bad banner", color = bannerColors.content)
                    badHelper()
                }
            }
            """.trimIndent()

        val violations = ViewportOverlayRoleScanner.scanSourceForOuterColorCaptures("SimulatedCalibratedOverlay.kt", sample)
        val tokens = violations.map { it.token }
        assertEquals("Expected exactly 4 outer color capture violations, got: $violations", 4, violations.size)
        assertTrue("Expected cs.error violation, got $violations", "cs.error" in tokens)
        assertTrue("Expected cs.primary violation, got $violations", "cs.primary" in tokens)
        assertTrue("Expected fgColor violation, got $violations", "fgColor" in tokens)
        assertTrue("Expected bannerColors.content violation, got $violations", "bannerColors.content" in tokens)
    }

    private data class FrostedOverlayContrastCase(
        val name: String,
        val containerColor: Color,
        val rawContentColor: Color,
        val borderColor: Color?,
        val checkTokens: List<String>,
    )

    private fun buildTwelveFrostedOverlayCases(
        cs: ColorScheme,
        look: ResolvedLook,
    ): List<FrostedOverlayContrastCase> {
        val hudSurface = cs.hudOverlaySurface(look)
        val recessed = cs.hudRecessedOverlayColors(look)
        val adjustSurface = cs.surfaceContainer.copy(alpha = look.hudBannerSurfaceAlpha)
        val tertiaryBanner = cs.opaqueContainerColors(ContainerTone.TERTIARY)
        val secondaryBanner = cs.opaqueContainerColors(ContainerTone.SECONDARY)

        return listOf(
            // 1. VoiceActionCoordinator.VoiceLiveCaptionOverlayContent (normal + recessed)
            FrostedOverlayContrastCase(
                name = "VoiceCaptionsOverlay(normal)",
                containerColor = hudSurface,
                rawContentColor = look.liquidGlassForeground,
                borderColor = cs.hudOverlayBorderColor(look = look, baseColor = cs.primary, surfaceBackground = hudSurface),
                checkTokens = listOf("primary", "error", "onSurface", "onSurfaceVariant"),
            ),
            FrostedOverlayContrastCase(
                name = "VoiceCaptionsOverlay(recessed)",
                containerColor = recessed.surface,
                rawContentColor = recessed.content,
                borderColor = recessed.border,
                checkTokens = listOf("contentColor", "primary", "error", "onSurface", "onSurfaceVariant"),
            ),
            // 2. LookCompareOverlay.PressAndHoldCompareChip (active + inactive)
            FrostedOverlayContrastCase(
                name = "LookCompareOverlay.bypassPill(active)",
                containerColor = cs.primaryContainer,
                rawContentColor = cs.onPrimaryContainer,
                borderColor = cs.primary,
                checkTokens = listOf("contentColor"),
            ),
            FrostedOverlayContrastCase(
                name = "LookCompareOverlay.bypassPill(inactive)",
                containerColor = cs.surfaceContainerHigh,
                rawContentColor = cs.onSurface,
                borderColor = cs.outlineVariant,
                checkTokens = listOf("contentColor"),
            ),
            // 3. LookCompareOverlay.splitWipeDragHandle orb
            FrostedOverlayContrastCase(
                name = "LookCompareOverlay.splitHandleOrb",
                containerColor = cs.hudOverlaySurface(look, cs.surfaceContainerLowest),
                rawContentColor = cs.primary,
                borderColor = cs.primary,
                checkTokens = listOf("contentColor", "primary"),
            ),
            // 4. LookCompareOverlay.SplitBadgePill
            FrostedOverlayContrastCase(
                name = "LookCompareOverlay.SplitBadgePill",
                containerColor = hudSurface,
                rawContentColor = cs.onSurface,
                borderColor = cs.hudOverlayBorderColor(look),
                checkTokens = listOf("contentColor", "onSurface"),
            ),
            // 5. BuildMarqueeOverlay.build_selection_mode_pill
            FrostedOverlayContrastCase(
                name = "BuildMarqueeOverlay.pill",
                containerColor = hudSurface,
                rawContentColor = cs.onSurface,
                borderColor = null,
                checkTokens = listOf("contentColor", "primary"),
            ),
            // 6. TerrainSculptStudio.terrain_sculpt_top_pill
            FrostedOverlayContrastCase(
                name = "TerrainSculptStudio.topPill",
                containerColor = hudSurface,
                rawContentColor = look.liquidGlassForeground,
                borderColor = null,
                checkTokens = listOf("primary", "error", "onSurface", "onSurfaceVariant"),
            ),
            // 7. TerrainSculptStudio.terrain_sculpt_feedback_pill
            FrostedOverlayContrastCase(
                name = "TerrainSculptStudio.feedbackPill",
                containerColor = hudSurface,
                rawContentColor = look.liquidGlassForeground,
                borderColor = null,
                checkTokens = listOf("contentColor", "onSurface"),
            ),
            // 8. WorldModeBanners.HudAdjustModeBanner
            FrostedOverlayContrastCase(
                name = "WorldModeBanners.HudAdjustModeBanner",
                containerColor = adjustSurface,
                rawContentColor = cs.onSurface,
                borderColor = cs.hudOverlayBorderColor(look = look, minAlpha = look.hudBannerBorderAlpha, surfaceBackground = adjustSurface),
                checkTokens = listOf("contentColor", "primary", "onSurfaceVariant"),
            ),
            // 9. WorldModeBanners.RenderFallbackModeBanner
            FrostedOverlayContrastCase(
                name = "WorldModeBanners.RenderFallbackModeBanner",
                containerColor = tertiaryBanner.container,
                rawContentColor = tertiaryBanner.content,
                borderColor = cs.hudOverlayBorderColor(look = look, baseColor = cs.tertiary, surfaceBackground = tertiaryBanner.container),
                checkTokens = listOf("contentColor"),
            ),
            // 10. WorldStatusBanners.ShowFriendsOnlyHudBanner
            FrostedOverlayContrastCase(
                name = "WorldStatusBanners.ShowFriendsOnlyHudBanner",
                containerColor = hudSurface,
                rawContentColor = cs.onSurface,
                borderColor = cs.hudOverlayBorderColor(look = look, minAlpha = look.hudBannerBorderAlpha, surfaceBackground = hudSurface),
                checkTokens = listOf("contentColor"),
            ),
            // 11. WorldStatusBanners.WorldFrozenBanner
            FrostedOverlayContrastCase(
                name = "WorldStatusBanners.WorldFrozenBanner",
                containerColor = hudSurface,
                rawContentColor = cs.onSurface,
                borderColor = cs.hudOverlayBorderColor(look = look, minAlpha = look.hudBannerBorderAlpha, surfaceBackground = hudSurface),
                checkTokens = listOf("contentColor", "secondary"),
            ),
            // 12. WorldStatusBanners.WorldCaptureStatusBanner
            FrostedOverlayContrastCase(
                name = "WorldStatusBanners.WorldCaptureStatusBanner",
                containerColor = secondaryBanner.container,
                rawContentColor = secondaryBanner.content,
                borderColor = null,
                checkTokens = listOf("contentColor"),
            ),
            // 13. WorldMapCanvasAndTiles floating HUD overlays (standard outline + semantic error)
            FrostedOverlayContrastCase(
                name = "WorldMapCanvasAndTiles.hudOverlay(outline)",
                containerColor = hudSurface,
                rawContentColor = cs.onSurface,
                borderColor = cs.outlineVariant,
                checkTokens = listOf("contentColor", "primary", "onSurface", "onSurfaceVariant"),
            ),
            FrostedOverlayContrastCase(
                name = "WorldMapCanvasAndTiles.map_search_error",
                containerColor = hudSurface,
                rawContentColor = cs.onSurface,
                borderColor = cs.error,
                checkTokens = listOf("error"),
            ),
        )
    }

    private fun runFrostedOverlayContrastSweep(highContrast: Boolean) {
        val textFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_TEXT else ColorContrast.WCAG_AA_TEXT
        val uiFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else ColorContrast.WCAG_AA_CHROME
        val frostedPacks = LayoutPacks.ALL.filter { LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.FROSTED }
        assertTrue("Expected at least LayoutPacks.LIQUID_GLASS in frosted layout packs", LayoutPacks.LIQUID_GLASS in frostedPacks)

        val failures = mutableListOf<String>()
        for (pack in frostedPacks) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, scheme = cs, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)

                for (case in buildTwelveFrostedOverlayCases(cs, look)) {
                    val spec = resolveFrostedSurfaceTreatment(
                        resolvedContainer = case.containerColor,
                        isLight = extra.isLight,
                        colorScheme = cs,
                        frostedRimBorderColor = case.borderColor ?: cs.outlineVariant,
                        rawContentColor = case.rawContentColor,
                        overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                        overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                        overlayBlendMode = look.paletteOverlayBlendMode,
                        minTextContrast = look.textFloor,
                        minChromeContrast = look.chromeFloor,
                    )

                    val rimRatio = spec.compositeEnvelope.minOf { bg -> ColorContrast.contrastRatio(spec.rimBorderColor, bg) }
                    if (rimRatio < uiFloor) {
                        failures += "${pack.key}/${palette.key}/${case.name} rimBorderColor ${"%.2f".format(rimRatio)}:1 < $uiFloor:1"
                    }

                    for (tokenName in case.checkTokens) {
                        val fg = when (tokenName) {
                            "contentColor" -> spec.contentColor
                            "onSurface" -> spec.onSurface
                            "onSurfaceVariant" -> spec.onSurfaceVariant
                            "primary" -> spec.primary
                            "secondary" -> spec.secondary
                            "error" -> spec.error
                            else -> error("Unknown token $tokenName")
                        }
                        val minRatio = spec.compositeEnvelope.minOf { bg -> ColorContrast.contrastRatio(fg, bg) }
                        if (minRatio < textFloor) {
                            failures += "${pack.key}/${palette.key}/${case.name} $tokenName ${"%.2f".format(minRatio)}:1 < $textFloor:1"
                        }
                    }
                }
            }
        }

        val modeLabel = if (highContrast) "High Contrast (7.0:1 text / 4.5:1 UI)" else "WCAG 2.2 AA (4.5:1 text / 3.0:1 UI)"
        assertTrue(
            "Frosted viewport overlay 64-palette sweep failed for $modeLabel:\n${failures.take(30).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun frostedViewportOverlaysMeetWcagAaAcrossAll64Palettes() {
        runFrostedOverlayContrastSweep(highContrast = false)
    }

    @Test
    fun frostedViewportOverlaysMeetHighContrastFloorsAcrossAll64Palettes() {
        runFrostedOverlayContrastSweep(highContrast = true)
    }
}
