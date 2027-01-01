package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.theme.CanonicalLayoutPacks
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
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
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun liveLocalHighContrastEnabledUpdatesStargateChromeWrappersDividersSnackbarAndSegmentedBar() {
        val palette = Palettes.byKey("royals")
        var highContrastToggle by mutableStateOf(false)
        var hostView: View? = null
        var density: Density? = null
        var expectedHcFrameColor: Color? = null
        var expectedHcDividerColor: Color? = null
        var expectedHcSnackbarBorder: Color? = null
        var expectedHcSegmentedBorder: Color? = null
        var lookDensityListSpacingDp = 0.dp
        var lookDensityControlVertPadDp = 0.dp

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.STARGATE,
            ) {
                CompositionLocalProvider(LocalHighContrastEnabled provides highContrastToggle) {
                    hostView = LocalView.current
                    density = LocalDensity.current
                    val cs = MaterialTheme.colorScheme
                    val look = LocalLinkpointLook.current
                    lookDensityListSpacingDp = look.densityTokens.listSpacing
                    lookDensityControlVertPadDp = look.densityTokens.controlVerticalPadding
                    val container = cs.surfaceContainerLow.copy(alpha = 1f)
                    val snackbarHostState = remember { SnackbarHostState() }
                    LaunchedEffect(Unit) {
                        snackbarHostState.showSnackbar("Stargate HC check")
                    }
                    expectedHcFrameColor = resolveStargateTacticalFrameColors(
                        accentColor = cs.primary,
                        containerColor = container,
                        colorScheme = cs,
                        highContrast = true,
                    ).topBorderColor
                    expectedHcDividerColor = stargateTacticalColors(
                        colorScheme = cs,
                        accentColor = cs.primary,
                        surfaceBackground = container,
                        highContrast = true,
                    ).divider
                    expectedHcSnackbarBorder = resolveStargateTacticalFrameColors(
                        accentColor = cs.primary,
                        containerColor = cs.inverseSurface,
                        colorScheme = cs,
                        highContrast = true,
                    ).topBorderColor
                    expectedHcSegmentedBorder = resolveStargateTacticalFrameColors(
                        accentColor = cs.primary,
                        containerColor = look.segInactiveContainer.copy(alpha = 1f),
                        colorScheme = cs,
                        highContrast = true,
                    ).topBorderColor

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(container)
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 180.dp, height = 44.dp)
                                .background(container)
                                .rememberChromeSurfaceFrame(
                                    pack = LayoutPacks.STARGATE,
                                    colorScheme = cs,
                                    containerColor = container,
                                    strokeWidth = 1.dp,
                                    showChevronNotches = false,
                                )
                                .testTag("stargate_hc_remember_frame"),
                        )
                        Box(
                            modifier = Modifier
                                .size(width = 180.dp, height = 44.dp)
                                .background(container)
                                .rememberThemedChromeSurfaceDecoration(
                                    pack = LayoutPacks.STARGATE,
                                    accentColor = cs.primary,
                                    colorScheme = cs,
                                    containerColorOverride = container,
                                    showChevronNotches = false,
                                )
                                .testTag("stargate_hc_remember_decoration"),
                        )
                        StargateTacticalRuleDivider(
                            surfaceBackground = container,
                            testTag = "stargate_hc_rule_divider",
                        )
                        StargateTacticalFooterRule(
                            surfaceBackground = container,
                            modifier = Modifier.testTag("stargate_hc_footer_rule"),
                        )
                        ThemedSegmentedSubViewBar(
                            entries = listOf(
                                SubViewEntry(id = "alpha", label = "Alpha"),
                                SubViewEntry(id = "beta", label = "Beta"),
                            ),
                            selectedId = "alpha",
                            onSelect = {},
                            modifier = Modifier.testTag("stargate_hc_segmented_bar"),
                        )
                        LinkpointSnackbarHost(
                            hostState = snackbarHostState,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Toggle LocalHighContrastEnabled on without rebuilding LinkpointTheme / LocalLinkpointLook
        composeRule.runOnIdle { highContrastToggle = true }
        composeRule.waitForIdle()

        val view = requireNotNull(hostView)
        val currentDensity = requireNotNull(density)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        // Verify divider and footer rule heights remain 4.dp and 8.dp
        val ruleDividerBounds = composeRule.onNodeWithTag("stargate_hc_rule_divider", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(4f, ruleDividerBounds.height.value, 0.5f)
        val footerRuleBounds = composeRule.onNodeWithTag("stargate_hc_footer_rule", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertEquals(8f, footerRuleBounds.height.value, 0.5f)

        val expectedFrameArgb = requireNotNull(expectedHcFrameColor).toArgb()
        val expectedDividerArgb = requireNotNull(expectedHcDividerColor).toArgb()
        val expectedSnackbarArgb = requireNotNull(expectedHcSnackbarBorder).toArgb()
        val expectedSegmentedArgb = requireNotNull(expectedHcSegmentedBorder).toArgb()

        val minHcStrokePx = with(currentDensity) { 2.dp.toPx() }.roundToInt().coerceAtLeast(2)

        fun countVerticalStrokePixels(x: Int, yStart: Int, yEnd: Int, expectedArgb: Int): Int = (yStart..yEnd).count { y -> bitmap.getPixel(x, y) == expectedArgb }

        // 1. rememberChromeSurfaceFrame & rememberThemedChromeSurfaceDecoration render >= 2.dp HC top bracket
        for ((tag, chamferDp) in listOf(
            "stargate_hc_remember_frame" to LayoutPacks.STARGATE.cornerSmall.coerceAtLeast(4.dp),
            "stargate_hc_remember_decoration" to 8.dp,
        )) {
            val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            val chamferPx = with(currentDensity) { chamferDp.toPx() }
            val armPx = (chamferPx * 1.4f).coerceAtMost(minOf(bounds.width, bounds.height) * 0.35f)
            val sampleX = (bounds.left + 1f + chamferPx + armPx * 0.5f).roundToInt()
            val topY = bounds.top.roundToInt()
            val strokeThickness = countVerticalStrokePixels(sampleX, topY, topY + minHcStrokePx + 2, expectedFrameArgb)
            assertTrue(
                "$tag must render >= ${minHcStrokePx}px HC stroke in live LocalHighContrastEnabled mode, got $strokeThickness",
                strokeThickness >= minHcStrokePx,
            )
        }

        // 2. StargateTacticalRuleDivider & StargateTacticalFooterRule render >= 2.dp HC divider stroke
        val ruleBoundsPx = composeRule.onNodeWithTag("stargate_hc_rule_divider", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val ruleMidX = ((ruleBoundsPx.left + ruleBoundsPx.right) * 0.5f).roundToInt()
        val ruleThickness = countVerticalStrokePixels(
            x = ruleMidX,
            yStart = ruleBoundsPx.top.roundToInt(),
            yEnd = (ruleBoundsPx.bottom - 1f).roundToInt().coerceAtLeast(ruleBoundsPx.top.roundToInt()),
            expectedArgb = expectedDividerArgb,
        )
        assertTrue(
            "StargateTacticalRuleDivider must render >= ${minHcStrokePx}px HC stroke, got $ruleThickness",
            ruleThickness >= minHcStrokePx,
        )

        val footerBoundsPx = composeRule.onNodeWithTag("stargate_hc_footer_rule", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val footerArmX = (footerBoundsPx.left + with(currentDensity) { 24.dp.toPx() }).roundToInt()
        val footerThickness = countVerticalStrokePixels(
            x = footerArmX,
            yStart = footerBoundsPx.top.roundToInt(),
            yEnd = (footerBoundsPx.bottom - 1f).roundToInt().coerceAtLeast(footerBoundsPx.top.roundToInt()),
            expectedArgb = expectedDividerArgb,
        )
        assertTrue(
            "StargateTacticalFooterRule must render >= ${minHcStrokePx}px HC stroke, got $footerThickness",
            footerThickness >= minHcStrokePx,
        )

        // 3. ThemedSegmentedSubViewBar renders >= 2.dp HC Stargate frame
        val segBounds = composeRule.onNodeWithTag("stargate_hc_segmented_bar").fetchSemanticsNode().boundsInRoot
        val segOuterPadX = with(currentDensity) { lookDensityListSpacingDp.toPx() }
        val segOuterPadY = with(currentDensity) { (lookDensityControlVertPadDp / 2).toPx() }
        val segChamferPx = with(currentDensity) { LayoutPacks.STARGATE.cornerSmall.coerceAtLeast(4.dp).toPx() }
        val segInnerHeight = (segBounds.height - segOuterPadY * 2f).coerceAtLeast(1f)
        val segInnerWidth = (segBounds.width - segOuterPadX * 2f).coerceAtLeast(1f)
        val segArmPx = (segChamferPx * 1.4f).coerceAtMost(minOf(segInnerWidth, segInnerHeight) * 0.35f)
        val segSampleX = (segBounds.left + segOuterPadX + 1f + segChamferPx + segArmPx * 0.5f).roundToInt()
        val segTopY = (segBounds.top + segOuterPadY).roundToInt()
        val segThickness = countVerticalStrokePixels(segSampleX, segTopY, segTopY + minHcStrokePx + 2, expectedSegmentedArgb)
        assertTrue(
            "ThemedSegmentedSubViewBar must render >= ${minHcStrokePx}px HC stroke, got $segThickness",
            segThickness >= minHcStrokePx,
        )

        // 4. LinkpointSnackbarHost renders >= 2.dp HC Stargate frame
        val snackbarBounds = composeRule.onNodeWithTag("linkpoint_snackbar_surface").fetchSemanticsNode().boundsInRoot
        val snackChamferPx = with(currentDensity) { 8.dp.toPx() }
        val snackArmPx = (snackChamferPx * 1.4f).coerceAtMost(minOf(snackbarBounds.width, snackbarBounds.height) * 0.35f)
        val snackSampleX = (snackbarBounds.left + 1f + snackChamferPx + snackArmPx * 0.5f).roundToInt()
        val snackTopY = snackbarBounds.top.roundToInt()
        val snackThickness = countVerticalStrokePixels(snackSampleX, snackTopY, snackTopY + minHcStrokePx + 2, expectedSnackbarArgb)
        assertTrue(
            "LinkpointSnackbarHost must render >= ${minHcStrokePx}px HC stroke, got $snackThickness",
            snackThickness >= minHcStrokePx,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun stargateSideChevronNotchesRenderPreCompositedOpaqueColorInStandardAndFullOpacityInHighContrast() {
        val palette = Palettes.byKey("royals")
        var hostView: View? = null
        var density: Density? = null
        var stdFrameColors: StargateTacticalFrameColors? = null
        var hcFrameColors: StargateTacticalFrameColors? = null
        var bgColor: Color? = null

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.STARGATE) {
                hostView = LocalView.current
                density = LocalDensity.current
                val cs = MaterialTheme.colorScheme
                val bg = cs.surfaceContainerLow.copy(alpha = 1f)
                bgColor = bg
                stdFrameColors = resolveStargateTacticalFrameColors(
                    accentColor = cs.primary,
                    containerColor = bg,
                    colorScheme = cs,
                    highContrast = false,
                )
                hcFrameColors = resolveStargateTacticalFrameColors(
                    accentColor = cs.primary,
                    containerColor = bg,
                    colorScheme = cs,
                    highContrast = true,
                )
                Column(
                    modifier = Modifier.fillMaxSize().background(bg).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = 180.dp, height = 64.dp)
                            .background(bg)
                            .stargateTacticalFrameForSurface(
                                accentColor = cs.primary,
                                containerColor = bg,
                                colorScheme = cs,
                                showChevronNotches = true,
                                highContrast = false,
                            )
                            .testTag("stargate_notches_std"),
                    )
                    Box(
                        modifier = Modifier
                            .size(width = 180.dp, height = 64.dp)
                            .background(bg)
                            .stargateTacticalFrameForSurface(
                                accentColor = cs.primary,
                                containerColor = bg,
                                colorScheme = cs,
                                showChevronNotches = true,
                                highContrast = true,
                            )
                            .testTag("stargate_notches_hc"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(hostView)
        val currentDensity = requireNotNull(density)
        val bg = requireNotNull(bgColor)
        val stdColors = requireNotNull(stdFrameColors)
        val hcColors = requireNotNull(hcFrameColors)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        val telemetry = CanonicalLayoutPacks.STARGATE_TELEMETRY
        val notchW = with(currentDensity) { telemetry.notchWidth.toPx() }
        val notchGap = with(currentDensity) { telemetry.notchGap.toPx() }
        val notchH = with(currentDensity) { telemetry.notchHeight.toPx() }

        // Standard mode: side notch uses pre-composited opaque sideChevronColor (>= 3.0:1)
        val stdBounds = composeRule.onNodeWithTag("stargate_notches_std").fetchSemanticsNode().boundsInRoot
        val stdSwPx = with(currentDensity) { 1.5.dp.toPx() }.coerceAtLeast(1f)
        val stdMidX = ((stdBounds.left + stdBounds.right) * 0.5f).roundToInt()
        val stdLeftNotchX = (stdMidX - (notchW + notchGap)).roundToInt()
        val stdNotchY = (stdBounds.top + stdSwPx + notchH * 0.5f).roundToInt()
        val sampledStdCenter = Color(bitmap.getPixel(stdMidX, stdNotchY))
        val sampledStdSide = Color(bitmap.getPixel(stdLeftNotchX, stdNotchY))
        assertEquals(stdColors.chevronColor.toArgb(), sampledStdCenter.toArgb())
        assertEquals(stdColors.sideChevronColor.toArgb(), sampledStdSide.toArgb())
        assertTrue(
            "Standard side chevron notch must meet >= 3.0:1 contrast",
            ColorContrast.contrastRatio(sampledStdSide, bg) >= ColorContrast.WCAG_AA_CHROME,
        )

        // High Contrast mode: side notch renders at full chevronColor opacity (>= 4.5:1)
        val hcBounds = composeRule.onNodeWithTag("stargate_notches_hc").fetchSemanticsNode().boundsInRoot
        val hcSwPx = with(currentDensity) { 2.dp.toPx() }.coerceAtLeast(1f)
        val hcMidX = ((hcBounds.left + hcBounds.right) * 0.5f).roundToInt()
        val hcLeftNotchX = (hcMidX - (notchW + notchGap)).roundToInt()
        val hcNotchY = (hcBounds.top + hcSwPx + notchH * 0.5f).roundToInt()
        val sampledHcCenter = Color(bitmap.getPixel(hcMidX, hcNotchY))
        val sampledHcSide = Color(bitmap.getPixel(hcLeftNotchX, hcNotchY))
        assertEquals(hcColors.chevronColor.toArgb(), sampledHcCenter.toArgb())
        assertEquals(hcColors.chevronColor.toArgb(), sampledHcSide.toArgb())
        assertTrue(
            "High Contrast side chevron notch must meet >= 4.5:1 contrast",
            ColorContrast.contrastRatio(sampledHcSide, bg) >= ColorContrast.WCAG_HIGH_CONTRAST_CHROME,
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
