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
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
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
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
class PipBoyViewportOverlayFramingComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun viewportOverlayPolicyEnablesPipBoyBracketsAndPreservesFlatBorder() {
        val sampleBorder = BorderStroke(1.dp, Color.White)
        val palettes = listOf(
            Palettes.byKey("pipboy_green"),
            Palettes.ALL.first { it.light },
        )

        for (palette in palettes) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY, highContrast = highContrast)
                val lp = buildLinkpointExtraColors(palette, LayoutPacks.PIP_BOY, scheme = cs, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.PIP_BOY, cs, lp, highContrast = highContrast)
                val translucentOverlay = cs.surfaceContainerLow.copy(alpha = 0.86f)

                assertTrue(
                    shouldUsePipBoyViewportOverlayBrackets(
                        look = look,
                        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        allowTacticalFrame = true,
                        containerColor = translucentOverlay,
                    ),
                )
                assertFalse(
                    shouldUsePipBoyViewportOverlayBrackets(
                        look = look,
                        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        allowTacticalFrame = false,
                        containerColor = translucentOverlay,
                    ),
                )
                assertFalse(
                    shouldUsePipBoyViewportOverlayBrackets(
                        look = look,
                        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        allowTacticalFrame = true,
                        containerColor = Color.Transparent,
                    ),
                )
                for (nonOverlayRole in listOf(
                    ThemedSurfaceRole.CARD,
                    ThemedSurfaceRole.TILE,
                    ThemedSurfaceRole.BADGE,
                    ThemedSurfaceRole.PANEL,
                )) {
                    assertFalse(
                        shouldUsePipBoyViewportOverlayBrackets(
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
                assertNotNull(
                    "Pip-Boy VIEWPORT_OVERLAY must retain flat viewportOverlayBorder under CRT brackets",
                    defaultPolicy.surfaceBorder,
                )
                assertEquals(look.viewportOverlayBorder, defaultPolicy.surfaceBorder)

                val (_, optOutPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    containerColor = translucentOverlay,
                    allowTacticalFrame = false,
                )
                assertEquals(defaultPolicy, optOutPolicy)

                val (_, callerBorderPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    containerColor = translucentOverlay,
                    border = sampleBorder,
                )
                assertNotNull(callerBorderPolicy.surfaceBorder)
            }
        }

        val testPalette = Palettes.byKey("pipboy_green")
        for (pack in LayoutPacks.ALL.filter { it != LayoutPacks.PIP_BOY }) {
            val cs = buildLinkpointColorScheme(testPalette, pack)
            val lp = buildLinkpointExtraColors(testPalette, pack)
            val look = LookResolver.resolve(pack, cs, lp)

            assertFalse(
                "shouldUsePipBoyViewportOverlayBrackets must be false for ${pack.key}",
                shouldUsePipBoyViewportOverlayBrackets(
                    look = look,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    allowTacticalFrame = true,
                ),
            )
        }
    }

    @Test
    fun chromeSurfaceFrameAndRememberChromeSurfaceFrameEnablePipBoyBracketsByDefault() {
        val palette = Palettes.byKey("pipboy_green")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.PIP_BOY)
        val baseModifier = Modifier

        assertNotEquals(
            "Modifier.chromeSurfaceFrame must attach Pip-Boy CRT brackets by default",
            baseModifier,
            baseModifier.chromeSurfaceFrame(
                pack = LayoutPacks.PIP_BOY,
                colorScheme = cs,
                containerColor = cs.surfaceContainerLow,
            ),
        )
        assertSame(
            "Modifier.chromeSurfaceFrame must honor explicit includePipBoyBrackets = false",
            baseModifier,
            baseModifier.chromeSurfaceFrame(
                pack = LayoutPacks.PIP_BOY,
                colorScheme = cs,
                containerColor = cs.surfaceContainerLow,
                includePipBoyBrackets = false,
            ),
        )

        var rememberedDefault: Modifier? = null
        var rememberedOptOut: Modifier? = null
        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.PIP_BOY,
            ) {
                val themeCs = MaterialTheme.colorScheme
                rememberedDefault = baseModifier.rememberChromeSurfaceFrame(
                    pack = LayoutPacks.PIP_BOY,
                    colorScheme = themeCs,
                    containerColor = themeCs.surfaceContainerLow,
                )
                rememberedOptOut = baseModifier.rememberChromeSurfaceFrame(
                    pack = LayoutPacks.PIP_BOY,
                    colorScheme = themeCs,
                    containerColor = themeCs.surfaceContainerLow,
                    includePipBoyBrackets = false,
                )
            }
        }
        composeRule.waitForIdle()

        assertNotEquals(
            "Modifier.rememberChromeSurfaceFrame must attach Pip-Boy CRT brackets by default",
            baseModifier,
            rememberedDefault,
        )
        assertSame(
            "Modifier.rememberChromeSurfaceFrame must honor explicit includePipBoyBrackets = false",
            baseModifier,
            rememberedOptOut,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun themedViewportOverlaySurfaceClickableCardAndSnackbarRenderPipBoyBracketsAndHonorOptOut() {
        val palette = Palettes.byKey("pipboy_green")
        var hostView: View? = null
        var density: Density? = null
        var expectedBracketColor: Color? = null
        var expectedSnackbarBracketColor: Color? = null
        var overlayContainerColor: Color? = null
        var clickCount = 0

        val distinctFlatBorderColor = Color(0xFF335544)
        val distinctFlatBorder = BorderStroke(1.dp, distinctFlatBorderColor)
        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.PIP_BOY,
            ) {
                hostView = LocalView.current
                density = LocalDensity.current
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                val container = cs.surfaceContainerLow
                overlayContainerColor = container
                expectedBracketColor = resolvePipBoyTacticalAccentColor(
                    accentColor = cs.primary,
                    surfaceBackground = container,
                    highContrast = false,
                )
                val snackbarStyle = resolveLinkpointSnackbarStyle(look, cs, LayoutPacks.PIP_BOY)
                expectedSnackbarBracketColor = resolvePipBoyTacticalAccentColor(
                    accentColor = cs.primary,
                    surfaceBackground = snackbarStyle.containerColor,
                    highContrast = false,
                )
                val snackbarHostState = remember { SnackbarHostState() }
                LaunchedEffect(snackbarHostState) {
                    snackbarHostState.showSnackbar(message = "Saved region telemetry")
                }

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
                            .testTag("pipboy_viewport_overlay_default"),
                    ) {
                        Text("Status Alert")
                    }
                    ThemedViewportOverlay(
                        containerColor = container,
                        border = distinctFlatBorder,
                        tonalElevation = 0.dp,
                        allowTacticalFrame = false,
                        modifier = Modifier
                            .size(width = 200.dp, height = 56.dp)
                            .testTag("pipboy_viewport_overlay_opt_out"),
                    ) {
                        Text("Plain Border")
                    }
                    ThemedSurface(
                        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        containerColor = container,
                        tonalElevation = 0.dp,
                        modifier = Modifier
                            .size(width = 200.dp, height = 48.dp)
                            .testTag("pipboy_surface_viewport_overlay"),
                    ) {
                        Text("Telemetry Banner")
                    }
                    ThemedClickableSurface(
                        onClick = { clickCount++ },
                        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        color = container,
                        tonalElevation = 0.dp,
                        modifier = Modifier
                            .size(width = 200.dp, height = 48.dp)
                            .testTag("pipboy_clickable_viewport_overlay"),
                    ) {
                        Text("Action Overlay")
                    }
                    ThemedViewportOverlay(
                        containerColor = container,
                        tonalElevation = 0.dp,
                        modifier = Modifier
                            .size(width = 48.dp, height = 24.dp)
                            .testTag("pipboy_compact_pill_overlay"),
                    ) {
                        Text("FPS")
                    }
                    LinkpointSnackbarHost(hostState = snackbarHostState)
                }
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(hostView)
        val currentDensity = requireNotNull(density)
        val expectedBracket = requireNotNull(expectedBracketColor)
        val expectedSnackbarBracket = requireNotNull(expectedSnackbarBracketColor)
        val expectedContainer = requireNotNull(overlayContainerColor)

        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        composeRule.onNodeWithTag("pipboy_clickable_viewport_overlay")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals("Clickable VIEWPORT_OVERLAY must invoke onClick", 1, clickCount)

        val swPx = with(currentDensity) { 1.5.dp.toPx() }.coerceAtLeast(1f)
        val halfPx = swPx / 2f
        val armPx = with(currentDensity) { 8.dp.toPx() }

        for (tag in listOf(
            "pipboy_viewport_overlay_default",
            "pipboy_surface_viewport_overlay",
            "pipboy_clickable_viewport_overlay",
        )) {
            val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            val clampedArmPx = armPx.coerceAtMost(minOf(bounds.width, bounds.height) * 0.35f)
            val bracketX = (bounds.left + clampedArmPx * 0.5f).roundToInt()
            val topEdgeY = (bounds.top + halfPx).toInt()
            val centerX = ((bounds.left + bounds.right) * 0.5f).roundToInt()

            val sampledBracket = Color(bitmap.getPixel(bracketX, topEdgeY))
            val sampledTopCenter = Color(bitmap.getPixel(centerX, bounds.top.toInt()))

            assertEquals(
                "$tag must draw contrast-clamped Pip-Boy top-left corner bracket",
                expectedBracket.toArgb(),
                sampledBracket.toArgb(),
            )
            assertNotEquals(
                "$tag must retain flat viewportOverlayBorder along top center edge",
                expectedContainer.toArgb(),
                sampledTopCenter.toArgb(),
            )
            assertTrue(
                "$tag Pip-Boy bracket must meet WCAG AA contrast (>= 3.0:1)",
                ColorContrast.contrastRatio(sampledBracket, expectedContainer) >= ColorContrast.WCAG_AA_CHROME,
            )
        }

        val optOutBounds = composeRule.onNodeWithTag("pipboy_viewport_overlay_opt_out").fetchSemanticsNode().boundsInRoot
        val optOutBracketX = (optOutBounds.left + armPx * 0.5f).roundToInt()
        val optOutTopY = (optOutBounds.top + halfPx).toInt()
        val optOutCenterX = ((optOutBounds.left + optOutBounds.right) * 0.5f).roundToInt()
        assertNotEquals(
            "allowTacticalFrame=false must suppress Pip-Boy corner brackets",
            expectedBracket.toArgb(),
            Color(bitmap.getPixel(optOutBracketX, optOutTopY)).toArgb(),
        )
        assertNotEquals(
            "allowTacticalFrame=false must retain flat outer Surface border along top edge",
            expectedContainer.toArgb(),
            Color(bitmap.getPixel(optOutCenterX, optOutBounds.top.toInt())).toArgb(),
        )

        val compactBounds = composeRule.onNodeWithTag("pipboy_compact_pill_overlay").fetchSemanticsNode().boundsInRoot
        val compactArmPx = armPx.coerceAtMost(minOf(compactBounds.width, compactBounds.height) * 0.35f)
        val compactBracketX = (compactBounds.left + compactArmPx * 0.5f).roundToInt()
        val compactTopEdgeY = (compactBounds.top + halfPx).toInt()
        assertEquals(
            "Compact pill must draw clamped Pip-Boy corner bracket",
            expectedBracket.toArgb(),
            Color(bitmap.getPixel(compactBracketX, compactTopEdgeY)).toArgb(),
        )

        val snackbarBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface").fetchSemanticsNode().boundsInRoot
        val snackbarSwPx = with(currentDensity) { 2.dp.toPx() }.coerceAtLeast(1f)
        val snackbarHalfPx = snackbarSwPx / 2f
        val snackbarArmPx = with(currentDensity) { 10.dp.toPx() }
            .coerceAtMost(minOf(snackbarBounds.width, snackbarBounds.height) * 0.35f)
        val snackbarBracketX = (snackbarBounds.left + snackbarArmPx * 0.5f).roundToInt()
        val snackbarTopEdgeY = (snackbarBounds.top + snackbarHalfPx).toInt()
        assertEquals(
            "UndoSnackbar must draw Pip-Boy corner brackets by default in LayoutPacks.PIP_BOY",
            expectedSnackbarBracket.toArgb(),
            Color(bitmap.getPixel(snackbarBracketX, snackbarTopEdgeY)).toArgb(),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun highContrastPipBoyViewportOverlayUsesHighContrastAccentAndStroke() {
        val palette = Palettes.byKey("pipboy_green")
        var hostView: View? = null
        var density: Density? = null
        var expectedBracketColor: Color? = null
        var overlayContainerColor: Color? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.PIP_BOY,
                highContrastOverride = true,
            ) {
                hostView = LocalView.current
                density = LocalDensity.current
                val cs = MaterialTheme.colorScheme
                val container = cs.surfaceContainerLow
                overlayContainerColor = container
                expectedBracketColor = resolvePipBoyTacticalAccentColor(
                    accentColor = cs.primary,
                    surfaceBackground = container,
                    highContrast = true,
                )

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(cs.background)
                        .padding(16.dp),
                ) {
                    ThemedViewportOverlay(
                        containerColor = container,
                        tonalElevation = 0.dp,
                        modifier = Modifier
                            .size(width = 200.dp, height = 56.dp)
                            .testTag("pipboy_hc_viewport_overlay"),
                    ) {
                        Text("High Contrast Alert")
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

        val bounds = composeRule.onNodeWithTag("pipboy_hc_viewport_overlay").fetchSemanticsNode().boundsInRoot
        val swPx = with(currentDensity) { 2.dp.toPx() }.coerceAtLeast(1f)
        val halfPx = swPx / 2f
        val armPx = with(currentDensity) { 8.dp.toPx() }
            .coerceAtMost(minOf(bounds.width, bounds.height) * 0.35f)
        val bracketX = (bounds.left + armPx * 0.5f).roundToInt()
        val topEdgeY = (bounds.top + halfPx).toInt()
        val sampledBracket = Color(bitmap.getPixel(bracketX, topEdgeY))

        assertEquals(
            "High-contrast Pip-Boy viewport overlay must draw contrast-clamped 2dp corner bracket",
            expectedBracket.toArgb(),
            sampledBracket.toArgb(),
        )
        assertTrue(
            "High-contrast Pip-Boy bracket must meet high-contrast chrome floor (>= 4.5:1)",
            ColorContrast.contrastRatio(sampledBracket, expectedContainer) >= ColorContrast.chromeFloor(highContrast = true),
        )
    }
}
