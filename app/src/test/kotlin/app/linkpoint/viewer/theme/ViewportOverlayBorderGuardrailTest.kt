package app.linkpoint.viewer.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.dp
import app.linkpoint.core.ViewportOverlayRoleScanner
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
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
 * 1. Verifies that all nine migrated floating 3D overlays resolve non-null contrast-clamped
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
    fun metroFlatBorderSuppressionForCardAndTileRemainsIntact() {
        val pack = LayoutPacks.METRO
        val palette = Palettes.ALL.first()
        val cs = buildLinkpointColorScheme(palette, pack, highContrast = false)
        val extra = buildLinkpointExtraColors(palette, pack)
        val look = LookResolver.resolve(pack, cs, extra, highContrast = false)

        val cardStyle = resolveThemedSurfaceStyle(
            look = look,
            colorScheme = cs,
            role = ThemedSurfaceRole.CARD,
            borderColor = cs.primary,
        )
        assertNull("Metro CARD role must continue suppressing flat borders", cardStyle.border)

        val tileStyle = resolveThemedSurfaceStyle(
            look = look,
            colorScheme = cs,
            role = ThemedSurfaceRole.TILE,
            borderColor = cs.primary,
        )
        assertNull("Metro TILE role must continue suppressing flat borders", tileStyle.border)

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
        val uiRoot = ViewportOverlayRoleScanner.resolveAppUiRoot()
        val violations = ViewportOverlayRoleScanner.scanDirectory(uiRoot)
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
}
