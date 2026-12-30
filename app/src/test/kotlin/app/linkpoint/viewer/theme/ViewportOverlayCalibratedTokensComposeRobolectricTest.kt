package app.linkpoint.viewer.theme

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ui.BuildMarqueeOverlay
import app.linkpoint.viewer.ui.HudAdjustModeBanner
import app.linkpoint.viewer.ui.RenderFallbackModeBanner
import app.linkpoint.viewer.ui.ShowFriendsOnlyHudBanner
import app.linkpoint.viewer.ui.WorldCaptureStatusBanner
import app.linkpoint.viewer.ui.WorldFrozenBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedViewportOverlay
import app.linkpoint.viewer.ui.components.resolveFrostedSurfaceTreatment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Robolectric Compose propagation tests verifying that [ThemedViewportOverlay] and
 * `ThemedSurface(role = ThemedSurfaceRole.VIEWPORT_OVERLAY)` propagate calibrated
 * [LocalContentColor] and [MaterialTheme.colorScheme] tokens to child `Text` and `Icon`
 * composables in Liquid Glass mode on flagship `liquid_glass` and `liquid_glass_dark` palettes.
 */
@RunWith(RobolectricTestRunner::class)
class ViewportOverlayCalibratedTokensComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun paletteByKey(key: String): PaletteDef = Palettes.ALL.first { it.key == key }

    @Test
    fun liquidGlassDarkPropagatesCalibratedPrimaryErrorAndActiveContentColor() {
        val palette = paletteByKey("liquid_glass_dark")
        var outerPrimary: Color? = null
        var outerError: Color? = null
        var outerOnPrimaryContainer: Color? = null
        var innerPrimary: Color? = null
        var innerError: Color? = null
        var innerActiveContentColor: Color? = null
        var expectedStandardSpecPrimary: Color? = null
        var expectedActiveContentColor: Color? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.LIQUID_GLASS,
                glassEffectsEnabled = true,
                highContrastOverride = false,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    val cs = MaterialTheme.colorScheme
                    val look = LocalLinkpointLook.current
                    val lp = LocalLinkpoint.current
                    outerPrimary = cs.primary
                    outerError = cs.error
                    outerOnPrimaryContainer = cs.onPrimaryContainer

                    val hudSurface = cs.hudOverlaySurface(look)
                    val hudSpec = resolveFrostedSurfaceTreatment(
                        resolvedContainer = hudSurface,
                        isLight = lp.isLight,
                        colorScheme = cs,
                        rawContentColor = look.liquidGlassForeground,
                        overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                        overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                        overlayBlendMode = look.paletteOverlayBlendMode,
                        minTextContrast = look.textFloor,
                        minChromeContrast = look.chromeFloor,
                    )
                    expectedStandardSpecPrimary = hudSpec.primary

                    val activeSpec = resolveFrostedSurfaceTreatment(
                        resolvedContainer = cs.primaryContainer,
                        isLight = lp.isLight,
                        colorScheme = cs,
                        rawContentColor = cs.onPrimaryContainer,
                        overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                        overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                        overlayBlendMode = look.paletteOverlayBlendMode,
                        minTextContrast = look.textFloor,
                        minChromeContrast = look.chromeFloor,
                    )
                    expectedActiveContentColor = activeSpec.contentColor

                    Column {
                        ThemedViewportOverlay(containerColor = hudSurface) {
                            innerPrimary = MaterialTheme.colorScheme.primary
                            innerError = MaterialTheme.colorScheme.error
                            Icon(
                                imageVector = LinkpointIcons.Action.VisibilityOn,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "Calibrated HUD",
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        ThemedViewportOverlay(
                            containerColor = cs.primaryContainer,
                            contentColor = cs.onPrimaryContainer,
                            borderColor = cs.primary,
                        ) {
                            innerActiveContentColor = LocalContentColor.current
                            Icon(
                                imageVector = LinkpointIcons.Action.VisibilityOn,
                                contentDescription = null,
                            )
                            Text(text = "Bypass")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals("Inner primary must match calibrated FrostedSurfaceTreatmentSpec.primary", expectedStandardSpecPrimary, innerPrimary)
        assertNotEquals("Calibrated inner primary must differ from failing outer cs.primary on liquid_glass_dark", outerPrimary, innerPrimary)
        assertNotEquals("Calibrated inner error must differ from failing outer cs.error on liquid_glass_dark", outerError, innerError)
        assertEquals("Active Bypass LocalContentColor must match calibrated spec.contentColor", expectedActiveContentColor, innerActiveContentColor)
        assertNotEquals(
            "Calibrated active Bypass LocalContentColor must differ from failing outer cs.onPrimaryContainer on liquid_glass_dark",
            outerOnPrimaryContainer,
            innerActiveContentColor,
        )
    }

    @Test
    fun liquidGlassLightPropagatesCalibratedTokensInStandardAndHighContrastModes() {
        val palette = paletteByKey("liquid_glass")
        var highContrast by mutableStateOf(false)
        var outerPrimary: Color? = null
        var innerPrimary: Color? = null
        var innerContentColor: Color? = null
        var envelope: List<Color> = emptyList()

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.LIQUID_GLASS,
                glassEffectsEnabled = true,
                highContrastOverride = highContrast,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    val cs = MaterialTheme.colorScheme
                    val look = LocalLinkpointLook.current
                    val lp = LocalLinkpoint.current
                    val hudSurface = cs.hudOverlaySurface(look)
                    outerPrimary = cs.primary
                    envelope = if (look.surfaceTreatment == SurfaceTreatment.FROSTED) {
                        resolveFrostedSurfaceTreatment(
                            resolvedContainer = hudSurface,
                            isLight = lp.isLight,
                            colorScheme = cs,
                            rawContentColor = cs.onSurface,
                            overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified,
                            overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f,
                            overlayBlendMode = look.paletteOverlayBlendMode,
                            minTextContrast = look.textFloor,
                            minChromeContrast = look.chromeFloor,
                        ).compositeEnvelope
                    } else {
                        listOf(hudSurface.copy(alpha = 1f))
                    }

                    ThemedSurface(
                        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        containerColor = hudSurface,
                        contentColor = cs.onSurface,
                    ) {
                        innerPrimary = MaterialTheme.colorScheme.primary
                        innerContentColor = LocalContentColor.current
                        Text(text = "Overlay label")
                    }
                }
            }
        }

        for (hcMode in listOf(false, true)) {
            highContrast = hcMode
            composeRule.waitForIdle()

            val minFloor = if (hcMode) ColorContrast.WCAG_HIGH_CONTRAST_TEXT else ColorContrast.WCAG_AA_TEXT
            if (!hcMode) {
                assertNotEquals("Calibrated primary should differ from failing outer cs.primary on liquid_glass (hc=$hcMode)", outerPrimary, innerPrimary)
            }
            val primaryMinRatio = envelope.minOf { bg -> ColorContrast.contrastRatio(innerPrimary!!, bg) }
            val contentMinRatio = envelope.minOf { bg -> ColorContrast.contrastRatio(innerContentColor!!, bg) }
            assertTrue(
                "Calibrated inner primary ratio ${"%.2f".format(primaryMinRatio)}:1 < $minFloor:1 (hc=$hcMode)",
                primaryMinRatio >= minFloor,
            )
            assertTrue(
                "Calibrated LocalContentColor ratio ${"%.2f".format(contentMinRatio)}:1 < $minFloor:1 (hc=$hcMode)",
                contentMinRatio >= minFloor,
            )
        }
    }

    @Test
    fun refactoredViewportOverlaysRenderCleanlyUnderLiquidGlassDark() {
        val palette = paletteByKey("liquid_glass_dark")
        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.LIQUID_GLASS,
                glassEffectsEnabled = true,
                highContrastOverride = true,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    Box {
                        BuildMarqueeOverlay(
                            marqueeRect = null,
                            boxSelectEnabled = true,
                            copySelectionEnabled = false,
                            selectedCount = 2,
                        )
                        Column {
                            HudAdjustModeBanner(
                                activeHudLabel = "Minimap",
                                hudScalePercent = 110,
                                onReset = {},
                                onDone = {},
                            )
                            RenderFallbackModeBanner(
                                fallbackMessage = "Using OpenGL ES fallback",
                                onOpenSettings = {},
                                onDismiss = {},
                            )
                            ShowFriendsOnlyHudBanner(onShowAll = {})
                            WorldFrozenBanner(onResume = {})
                            WorldCaptureStatusBanner(
                                status = "Saved snapshot",
                                captureInProgress = false,
                                onDismiss = {},
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("build_selection_mode_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("world_hud_adjust_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("render_fallback_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("world_friends_only_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("world_frozen_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("world_capture_status").assertIsDisplayed()
    }
}
