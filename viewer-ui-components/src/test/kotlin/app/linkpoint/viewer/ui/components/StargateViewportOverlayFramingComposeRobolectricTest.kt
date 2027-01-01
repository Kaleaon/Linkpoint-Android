package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
class StargateViewportOverlayFramingComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun viewportOverlayPolicySuppressesFlatBorderUnderStargateAndPreservesNonStargatePacks() {
        val sampleBorder = BorderStroke(1.dp, Color.White)
        val palettes = listOf(
            Palettes.byKey("stargate_atlantis"),
            Palettes.ALL.first { it.light },
        )

        for (palette in palettes) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE, highContrast = highContrast)
                val lp = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE, scheme = cs, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.STARGATE, cs, lp, highContrast = highContrast)
                val translucentOverlay = cs.surfaceContainerLow.copy(alpha = 0.86f)

                assertTrue(
                    shouldUseStargateViewportOverlayTacticalFrame(
                        look = look,
                        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        allowTacticalFrame = true,
                        containerColor = translucentOverlay,
                    ),
                )
                assertFalse(
                    shouldUseStargateViewportOverlayTacticalFrame(
                        look = look,
                        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        allowTacticalFrame = false,
                        containerColor = translucentOverlay,
                    ),
                )
                for (nonOverlayRole in listOf(
                    ThemedSurfaceRole.CARD,
                    ThemedSurfaceRole.TILE,
                    ThemedSurfaceRole.BADGE,
                    ThemedSurfaceRole.PANEL,
                )) {
                    assertFalse(
                        shouldUseStargateViewportOverlayTacticalFrame(
                            look = look,
                            role = nonOverlayRole,
                            allowTacticalFrame = true,
                            containerColor = translucentOverlay,
                        ),
                    )
                }

                val (_, defaultPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    containerColor = translucentOverlay,
                )
                assertNull(defaultPolicy.surfaceBorder)

                val (_, callerBorderPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    containerColor = translucentOverlay,
                    border = sampleBorder,
                )
                assertNull(callerBorderPolicy.surfaceBorder)

                val (_, optOutPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    containerColor = translucentOverlay,
                    allowTacticalFrame = false,
                )
                assertEquals(look.viewportOverlayBorder, optOutPolicy.surfaceBorder)

                val frameColors = resolveStargateTacticalFrameColors(
                    accentColor = cs.primary,
                    containerColor = translucentOverlay,
                    colorScheme = cs,
                    highContrast = highContrast,
                )
                val expectedFloor = ColorContrast.chromeFloor(highContrast)
                val opaqueBg = translucentOverlay.copy(alpha = 1f)
                val compositedBg = ColorContrast.compositeOver(translucentOverlay, cs.surface)
                assertTrue(ColorContrast.contrastRatio(frameColors.bottomBorderColor, opaqueBg) >= expectedFloor)
                assertTrue(ColorContrast.contrastRatio(frameColors.bottomBorderColor, compositedBg) >= expectedFloor)
            }
        }

        val testPalette = Palettes.byKey("stargate_atlantis")
        for (pack in LayoutPacks.ALL.filter { it != LayoutPacks.STARGATE }) {
            val cs = buildLinkpointColorScheme(testPalette, pack)
            val lp = buildLinkpointExtraColors(testPalette, pack)
            val look = LookResolver.resolve(pack, cs, lp)

            assertFalse(
                shouldUseStargateViewportOverlayTacticalFrame(
                    look = look,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    allowTacticalFrame = true,
                ),
            )
            val withFrame = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = true,
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                allowTacticalFrame = true,
            )
            val withoutFrame = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = true,
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                allowTacticalFrame = false,
            )
            assertEquals(withoutFrame, withFrame)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun themedViewportOverlayAndClickableSurfaceRenderStargateBracketsAndHonorOptOut() {
        val palette = Palettes.byKey("stargate_atlantis")
        var hostView: View? = null
        var density: Density? = null
        var expectedBracketColor: Color? = null
        var overlayContainerColor: Color? = null
        var clickCount = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.STARGATE,
            ) {
                hostView = LocalView.current
                density = LocalDensity.current
                val cs = MaterialTheme.colorScheme
                val container = cs.surfaceContainerLow
                overlayContainerColor = container
                expectedBracketColor = resolveStargateTacticalFrameColors(
                    accentColor = cs.primary,
                    containerColor = container,
                    colorScheme = cs,
                    highContrast = false,
                ).topBorderColor

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(cs.background)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    ThemedViewportOverlay(
                        containerColor = container,
                        tonalElevation = 0.dp,
                        modifier = Modifier
                            .size(width = 200.dp, height = 56.dp)
                            .testTag("stargate_viewport_overlay_default"),
                    ) {
                        Text("Status Alert")
                    }
                    ThemedViewportOverlay(
                        containerColor = container,
                        tonalElevation = 0.dp,
                        allowTacticalFrame = false,
                        modifier = Modifier
                            .size(width = 200.dp, height = 56.dp)
                            .testTag("stargate_viewport_overlay_opt_out"),
                    ) {
                        Text("Plain Border")
                    }
                    ThemedClickableSurface(
                        onClick = { clickCount++ },
                        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        color = container,
                        tonalElevation = 0.dp,
                        modifier = Modifier
                            .size(width = 200.dp, height = 48.dp)
                            .testTag("stargate_clickable_viewport_overlay"),
                    ) {
                        Text("Action Overlay")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(hostView)
        val currentDensity = requireNotNull(density)
        val expectedBracket = requireNotNull(expectedBracketColor)
        val expectedContainer = requireNotNull(overlayContainerColor)

        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        composeRule.onNodeWithTag("stargate_clickable_viewport_overlay")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals("Clickable VIEWPORT_OVERLAY must invoke onClick", 1, clickCount)

        val swPx = with(currentDensity) { 1.5.dp.toPx() }.coerceAtLeast(1f)
        val halfPx = swPx / 2f
        val chamferPx = with(currentDensity) { LayoutPacks.STARGATE.cornerLarge.toPx() }

        for (tag in listOf("stargate_viewport_overlay_default", "stargate_clickable_viewport_overlay")) {
            val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            val armPx = (chamferPx * 1.4f).coerceAtMost(minOf(bounds.width, bounds.height) * 0.35f)
            val bracketX = (bounds.left + halfPx + chamferPx + armPx * 0.5f).roundToInt()
            val topEdgeY = (bounds.top + halfPx).toInt()
            val centerX = ((bounds.left + bounds.right) * 0.5f).roundToInt()

            val sampledBracket = Color(bitmap.getPixel(bracketX, topEdgeY))
            val sampledTopCenter = Color(bitmap.getPixel(centerX, topEdgeY))

            assertEquals(
                "$tag must draw contrast-clamped Stargate top bracket",
                expectedBracket.toArgb(),
                sampledBracket.toArgb(),
            )
            assertEquals(
                "$tag must suppress flat outer border and omit chevron notches by default",
                expectedContainer.toArgb(),
                sampledTopCenter.toArgb(),
            )
            assertTrue(
                "$tag tactical bracket must meet WCAG AA contrast (>= 3.0:1)",
                ColorContrast.contrastRatio(sampledBracket, expectedContainer) >= ColorContrast.WCAG_AA_CHROME,
            )
        }

        val optOutBounds = composeRule.onNodeWithTag("stargate_viewport_overlay_opt_out").fetchSemanticsNode().boundsInRoot
        val optOutCenterX = ((optOutBounds.left + optOutBounds.right) * 0.5f).roundToInt()
        val optOutTopY = optOutBounds.top.toInt()
        val sampledOptOutTopCenter = Color(bitmap.getPixel(optOutCenterX, optOutTopY))
        assertNotEquals(
            "allowTacticalFrame=false must restore flat outer Surface border along top edge",
            expectedContainer.toArgb(),
            sampledOptOutTopCenter.toArgb(),
        )
    }

    @Test
    fun desktopWindowGeometryPopoverPolicyUsesStargateTacticalFrameAndPreservesTonalAndFrostedBorderless() {
        val palettes = listOf(
            Palettes.byKey("stargate_atlantis"),
            Palettes.ALL.first { it.light },
        )

        for (palette in palettes) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE, highContrast = highContrast)
                val lp = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE, scheme = cs, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.STARGATE, cs, lp, highContrast = highContrast)

                assertTrue(
                    shouldUseStargateViewportOverlayTacticalFrame(
                        look = look,
                        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        allowTacticalFrame = true,
                        containerColor = look.panelSurface,
                    ),
                )
                val (_, policy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    shape = look.panelShape,
                    containerColor = look.panelSurface,
                    border = resolveFloaterGeometryPopoverBorder(look, glassEnabled = true),
                    useDefaultBorder = false,
                )
                assertNull(
                    "Stargate DesktopWindowGeometryPopover must suppress flat outer Surface border",
                    policy.surfaceBorder,
                )
            }
        }

        val materialPalette = Palettes.byKey("material_design")
        val tonalCs = buildLinkpointColorScheme(materialPalette, LayoutPacks.M3_EXPRESSIVE)
        val tonalLp = buildLinkpointExtraColors(materialPalette, LayoutPacks.M3_EXPRESSIVE, scheme = tonalCs)
        val tonalLook = LookResolver.resolve(LayoutPacks.M3_EXPRESSIVE, tonalCs, tonalLp)
        val (_, tonalPolicy) = resolveThemedSurfacePolicy(
            look = tonalLook,
            colorScheme = tonalCs,
            glassEnabled = false,
            role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
            shape = tonalLook.panelShape,
            containerColor = tonalLook.panelSurface,
            border = resolveFloaterGeometryPopoverBorder(tonalLook, glassEnabled = false),
            useDefaultBorder = false,
        )
        assertNull(
            "M3_EXPRESSIVE DesktopWindowGeometryPopover must remain borderless with useDefaultBorder = false",
            tonalPolicy.surfaceBorder,
        )

        val frostedCs = buildLinkpointColorScheme(materialPalette, LayoutPacks.LIQUID_GLASS)
        val frostedLp = buildLinkpointExtraColors(materialPalette, LayoutPacks.LIQUID_GLASS, scheme = frostedCs)
        val frostedLook = LookResolver.resolve(LayoutPacks.LIQUID_GLASS, frostedCs, frostedLp)
        val (_, frostedPolicy) = resolveThemedSurfacePolicy(
            look = frostedLook,
            colorScheme = frostedCs,
            glassEnabled = true,
            role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
            shape = frostedLook.panelShape,
            containerColor = frostedLook.panelSurface,
            border = resolveFloaterGeometryPopoverBorder(frostedLook, glassEnabled = true),
            useDefaultBorder = false,
        )
        assertNull(
            "FROSTED DesktopWindowGeometryPopover must remain borderless when glassEnabled = true",
            frostedPolicy.surfaceBorder,
        )

        val polishedCs = buildLinkpointColorScheme(materialPalette, LayoutPacks.POLISHED)
        val polishedLp = buildLinkpointExtraColors(materialPalette, LayoutPacks.POLISHED, scheme = polishedCs)
        val polishedLook = LookResolver.resolve(LayoutPacks.POLISHED, polishedCs, polishedLp)
        val (_, polishedPolicy) = resolveThemedSurfacePolicy(
            look = polishedLook,
            colorScheme = polishedCs,
            glassEnabled = false,
            role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
            shape = polishedLook.panelShape,
            containerColor = polishedLook.panelSurface,
            border = resolveFloaterGeometryPopoverBorder(polishedLook, glassEnabled = false),
            useDefaultBorder = false,
        )
        assertNotNull(
            "POLISHED DesktopWindowGeometryPopover must preserve its explicit border",
            polishedPolicy.surfaceBorder,
        )
    }
}
