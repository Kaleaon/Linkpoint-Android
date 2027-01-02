package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LcarsChromeTokens
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LcarsPrimitivesComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun buildLcarsElbowPathProducesValidBoundsAndHandlesEdgeCases() {
        val topPath = buildLcarsElbowPath(
            widthPx = 120f,
            heightPx = 64f,
            spineWidthPx = 48f,
            barHeightPx = 16f,
            outerRadiusPx = 26f,
            innerRadiusPx = 16f,
            flipVertical = false,
        )
        val topBounds = topPath.getBounds()
        assertTrue("Top elbow width must be > 0", topBounds.width > 0f)
        assertTrue("Top elbow height must be > 0", topBounds.height > 0f)

        val bottomPath = buildLcarsElbowPath(
            widthPx = 120f,
            heightPx = 64f,
            spineWidthPx = 48f,
            barHeightPx = 16f,
            outerRadiusPx = 26f,
            innerRadiusPx = 16f,
            flipVertical = true,
        )
        val bottomBounds = bottomPath.getBounds()
        assertTrue("Bottom elbow width must be > 0", bottomBounds.width > 0f)
        assertTrue("Bottom elbow height must be > 0", bottomBounds.height > 0f)

        val emptyPath = buildLcarsElbowPath(
            widthPx = 0f,
            heightPx = 0f,
            spineWidthPx = 10f,
            barHeightPx = 10f,
            outerRadiusPx = 10f,
            innerRadiusPx = 10f,
        )
        assertTrue("Zero-size elbow path must be empty", emptyPath.isEmpty)

        val clampedPath = buildLcarsElbowPath(
            widthPx = 20f,
            heightPx = 12f,
            spineWidthPx = 99f,
            barHeightPx = 99f,
            outerRadiusPx = 99f,
            innerRadiusPx = 99f,
        )
        assertTrue("Oversized radii must clamp cleanly", clampedPath.getBounds().width <= 20.1f)
    }

    @Test
    fun allLcarsPrimitivesRenderWithPositiveBounds() {
        val palette = Palettes.ALL.first()
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = lcarsLayout) {
                val look = LocalLinkpointLook.current
                val lcars = look.lcars
                val cs = MaterialTheme.colorScheme
                Column(modifier = Modifier.width(360.dp)) {
                    LcarsElbowHeader(
                        spineWidth = lcars.compactSpineWidth,
                        barHeight = lcars.compactSweepBarHeight,
                        outerRadius = lcars.compactElbowOuterRadius,
                        innerRadius = lcars.compactElbowInnerRadius,
                        gap = lcars.dragHandleGap,
                        elbowLabel = "LCARS 47",
                        modifier = Modifier.testTag("lcars_elbow_header"),
                    ) {
                        Text("MAIN BRIDGE")
                    }
                    LcarsSweepBar(
                        modifier = Modifier.testTag("lcars_sweep_bar"),
                    )
                    LcarsPillCap(
                        color = cs.secondary,
                        width = lcars.sectionCapWidth,
                        height = lcars.sectionCapHeight,
                        modifier = Modifier.testTag("lcars_pill_cap"),
                    )
                    LcarsDualCapsuleHandle(
                        primaryColor = cs.primary,
                        secondaryColor = cs.secondary,
                        modifier = Modifier.testTag("lcars_dual_capsule"),
                    )
                    LcarsCodeBadge(
                        label = "47",
                        modifier = Modifier.testTag("lcars_code_badge"),
                    )
                    Row(modifier = Modifier.fillMaxWidth().height(120.dp)) {
                        LcarsPanelSpine(
                            accentColor = cs.primary,
                            modifier = Modifier.testTag("lcars_panel_spine"),
                        )
                    }
                }
            }
        }

        val headerBounds = composeRule.onNodeWithTag("lcars_elbow_header").getBoundsInRoot()
        val sweepBounds = composeRule.onNodeWithTag("lcars_sweep_bar").getBoundsInRoot()
        val capBounds = composeRule.onNodeWithTag("lcars_pill_cap").getBoundsInRoot()
        val handleBounds = composeRule.onNodeWithTag("lcars_dual_capsule").getBoundsInRoot()
        val badgeBounds = composeRule.onNodeWithTag("lcars_code_badge").getBoundsInRoot()
        val spineBounds = composeRule.onNodeWithTag("lcars_panel_spine").getBoundsInRoot()

        assertTrue("LcarsElbowHeader width must be > 0", headerBounds.width > 0.dp)
        assertTrue("LcarsElbowHeader height must be > 0", headerBounds.height > 0.dp)
        assertTrue("LcarsSweepBar width must be > 0", sweepBounds.width > 0.dp)
        assertTrue("LcarsPillCap width must be > 0", capBounds.width > 0.dp)
        assertTrue("LcarsDualCapsuleHandle width must be > 0", handleBounds.width > 0.dp)
        assertTrue("LcarsCodeBadge width must be > 0", badgeBounds.width > 0.dp)
        assertTrue("LcarsCodeBadge height must be > 0", badgeBounds.height > 0.dp)
        assertTrue("LcarsPanelSpine height must be > 0", spineBounds.height > 0.dp)
    }

    @Test
    fun lcarsElbowHeaderOmitsOverhangWhenSweepBarHidden() {
        assertEquals(0.dp, resolveLcarsElbowOverhang(showSweepBar = false, elbowOverhang = 20.dp))
        assertEquals(20.dp, resolveLcarsElbowOverhang(showSweepBar = true, elbowOverhang = 20.dp))
        assertEquals(0.dp, resolveLcarsElbowOverhang(showSweepBar = true, elbowOverhang = (-4).dp))

        val palette = Palettes.ALL.first()
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = lcarsLayout) {
                val lcars = LocalLinkpointLook.current.lcars
                LcarsElbowHeader(
                    spineWidth = lcars.compactSpineWidth,
                    barHeight = lcars.worldSweepBarHeight,
                    outerRadius = lcars.worldElbowOuterRadius,
                    innerRadius = lcars.worldElbowInnerRadius,
                    gap = lcars.dragHandleGap,
                    elbowOverhang = lcars.elbowOverhang,
                    showSweepBar = false,
                    elbowLabel = "47",
                    modifier = Modifier
                        .width(360.dp)
                        .testTag("lcars_world_header"),
                ) {
                    Text("WORLD VIEW")
                }
            }
        }

        val bounds = composeRule.onNodeWithTag("lcars_world_header").getBoundsInRoot()
        assertTrue("World-mode LcarsElbowHeader width must be > 0", bounds.width > 0.dp)
        assertTrue("World-mode LcarsElbowHeader height must be > 0", bounds.height > 0.dp)
    }

    @Test
    fun panelSpineContainerAllocatesTokenizedLcarsSpineWidthWhenFillHeightFalse() {
        val palette = Palettes.ALL.first()
        val lcarsLayout = LayoutPacks.ALL.first { it.navChrome == NavChrome.LCARS_SPLIT_FRAME }
        var expectedTotalWidth = 0.dp
        var expectedWideSpineWidth = 0.dp
        var expectedSweepBarHeight = 0.dp

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = lcarsLayout) {
                val lcars = LocalLinkpointLook.current.lcars
                val cs = MaterialTheme.colorScheme
                expectedTotalWidth = lcars.panelSpineTotalWidth
                expectedWideSpineWidth = lcars.wideSpineWidth
                expectedSweepBarHeight = lcars.panelSpineSweepBarHeight

                Column(modifier = Modifier.width(360.dp)) {
                    PanelSpineContainer(
                        spine = PanelSpineStyle.LCARS_ELBOW,
                        accentColor = cs.primary,
                        modifier = Modifier.testTag("lcars_panel_spine_container_wrap"),
                        fillHeight = false,
                    ) { contentModifier ->
                        Box(
                            modifier = contentModifier
                                .height(120.dp)
                                .testTag("lcars_panel_spine_content_wrap"),
                        ) {
                            Text("LCARS MODAL")
                        }
                    }

                    Box(modifier = Modifier.width(360.dp).height(120.dp)) {
                        PanelSpineContainer(
                            spine = PanelSpineStyle.LCARS_ELBOW,
                            accentColor = cs.primary,
                            modifier = Modifier.testTag("lcars_panel_spine_container_fill"),
                            fillHeight = true,
                        ) { contentModifier ->
                            Box(
                                modifier = contentModifier.testTag("lcars_panel_spine_content_fill"),
                            ) {
                                Text("LCARS FILL")
                            }
                        }
                    }

                    Box(modifier = Modifier.width(12.dp)) {
                        PanelSpineContainer(
                            spine = PanelSpineStyle.LCARS_ELBOW,
                            accentColor = cs.primary,
                            modifier = Modifier.testTag("lcars_panel_spine_container_narrow"),
                            fillHeight = false,
                        ) { contentModifier ->
                            Box(
                                modifier = contentModifier
                                    .height(48.dp)
                                    .testTag("lcars_panel_spine_content_narrow"),
                            )
                        }
                    }
                }
            }
        }

        val wrapContainerBounds = composeRule.onNodeWithTag("lcars_panel_spine_container_wrap").getBoundsInRoot()
        val wrapContentBounds = composeRule.onNodeWithTag("lcars_panel_spine_content_wrap").getBoundsInRoot()
        val fillContainerBounds = composeRule.onNodeWithTag("lcars_panel_spine_container_fill").getBoundsInRoot()
        val fillContentBounds = composeRule.onNodeWithTag("lcars_panel_spine_content_fill").getBoundsInRoot()
        val narrowContainerBounds = composeRule.onNodeWithTag("lcars_panel_spine_container_narrow").getBoundsInRoot()
        val narrowContentBounds = composeRule.onNodeWithTag("lcars_panel_spine_content_narrow").getBoundsInRoot()

        val wrapAllocatedSpineWidth = wrapContentBounds.left - wrapContainerBounds.left
        val fillAllocatedSpineWidth = fillContentBounds.left - fillContainerBounds.left
        val elbowOverhang = wrapAllocatedSpineWidth - expectedWideSpineWidth

        assertEquals(
            "Expected tokenized LCARS panel spine total width to equal wideSpineWidth + panelSpineSweepBarHeight",
            (expectedWideSpineWidth + expectedSweepBarHeight).value,
            expectedTotalWidth.value,
            0.01f,
        )
        assertEquals(
            "PanelSpineContainer(fillHeight = false) must allocate panelSpineTotalWidth",
            expectedTotalWidth.value,
            wrapAllocatedSpineWidth.value,
            0.5f,
        )
        assertEquals(
            "PanelSpineContainer(fillHeight = false) must match fillHeight = true spine width",
            fillAllocatedSpineWidth.value,
            wrapAllocatedSpineWidth.value,
            0.5f,
        )
        assertTrue(
            "Concave LCARS elbow overhang ($elbowOverhang) must be positive (>= $expectedSweepBarHeight)",
            elbowOverhang.value >= expectedSweepBarHeight.value - 0.5f && elbowOverhang > 0.dp,
        )
        assertTrue(
            "Narrow PanelSpineContainer must clamp cleanly without negative content width",
            narrowContainerBounds.width <= 12.5.dp && narrowContentBounds.width >= 0.dp,
        )
    }

    @Test
    fun resolveLcarsPanelSpineModeSelectsCompactCapForCollapsedHeightsAndThreeBandWhenUnclamped() {
        val base = LayoutPacks.LCARS
        for (profile in DensityProfile.entries) {
            val tokens = LookResolver.lcarsTokensFor(base.copy(densityProfile = profile))
            val minThreeBand = lcarsPanelSpineMinThreeBandHeight(tokens)

            assertTrue(
                "$profile panelSpineInnerRadius must stay strictly below panelSpineSweepBarHeight",
                tokens.panelSpineInnerRadius < tokens.panelSpineSweepBarHeight,
            )
            assertEquals(
                "$profile 0.dp must use COMPACT_CAP",
                LcarsPanelSpineMode.COMPACT_CAP,
                resolveLcarsPanelSpineMode(0.dp, tokens),
            )
            assertEquals(
                "$profile 48.dp collapsed panel must use COMPACT_CAP",
                LcarsPanelSpineMode.COMPACT_CAP,
                resolveLcarsPanelSpineMode(48.dp, tokens),
            )
            assertEquals(
                "$profile height just below threshold ($minThreeBand) must use COMPACT_CAP",
                LcarsPanelSpineMode.COMPACT_CAP,
                resolveLcarsPanelSpineMode(minThreeBand - 0.5.dp, tokens),
            )
            assertEquals(
                "$profile height at exact threshold ($minThreeBand) must use THREE_BAND",
                LcarsPanelSpineMode.THREE_BAND,
                resolveLcarsPanelSpineMode(minThreeBand, tokens),
            )
            assertEquals(
                "$profile 120.dp expanded panel must use THREE_BAND",
                LcarsPanelSpineMode.THREE_BAND,
                resolveLcarsPanelSpineMode(120.dp, tokens),
            )

            // Verify 60.dp matches the exact unclamped bottom-elbow threshold per density.
            val expectedAt60 = if (60.dp >= minThreeBand) {
                LcarsPanelSpineMode.THREE_BAND
            } else {
                LcarsPanelSpineMode.COMPACT_CAP
            }
            assertEquals(
                "$profile 60.dp mode must match threshold ($minThreeBand)",
                expectedAt60,
                resolveLcarsPanelSpineMode(60.dp, tokens),
            )
        }

        val standardTokens = LookResolver.lcarsTokensFor(base.copy(densityProfile = DensityProfile.STANDARD))
        val comfortableTokens = LookResolver.lcarsTokensFor(base.copy(densityProfile = DensityProfile.COMFORTABLE))
        assertEquals(LcarsPanelSpineMode.COMPACT_CAP, resolveLcarsPanelSpineMode(60.dp, standardTokens))
        assertEquals(LcarsPanelSpineMode.COMPACT_CAP, resolveLcarsPanelSpineMode(60.dp, comfortableTokens))
    }

    @Test
    fun lcarsPanelSpineRendersSafelyAcrossHeightsAndNarrowContainersForAllDensities() {
        val palette = Palettes.ALL.first()
        val base = LayoutPacks.LCARS

        composeRule.setContent {
            Column {
                for (profile in DensityProfile.entries) {
                    val layout = base.copy(densityProfile = profile)
                    LinkpointTheme(palette = palette, layout = layout) {
                        val cs = MaterialTheme.colorScheme
                        Column(modifier = Modifier.width(240.dp)) {
                            Box(modifier = Modifier.height(0.dp)) {
                                LcarsPanelSpine(
                                    accentColor = cs.primary,
                                    modifier = Modifier.testTag("spine_${profile.name}_0"),
                                )
                            }
                            Box(modifier = Modifier.height(4.dp)) {
                                LcarsPanelSpine(
                                    accentColor = cs.primary,
                                    modifier = Modifier.testTag("spine_${profile.name}_4"),
                                )
                            }
                            Box(modifier = Modifier.height(48.dp)) {
                                LcarsPanelSpine(
                                    accentColor = cs.primary,
                                    modifier = Modifier.testTag("spine_${profile.name}_48"),
                                )
                            }
                            Box(modifier = Modifier.height(60.dp)) {
                                LcarsPanelSpine(
                                    accentColor = cs.primary,
                                    modifier = Modifier.testTag("spine_${profile.name}_60"),
                                )
                            }
                            Box(modifier = Modifier.height(120.dp)) {
                                LcarsPanelSpine(
                                    accentColor = cs.primary,
                                    modifier = Modifier.testTag("spine_${profile.name}_120"),
                                )
                            }
                            Box(modifier = Modifier.width(12.dp)) {
                                PanelSpineContainer(
                                    spine = PanelSpineStyle.LCARS_ELBOW,
                                    accentColor = cs.primary,
                                    modifier = Modifier.testTag("narrow_${profile.name}"),
                                    fillHeight = false,
                                ) { contentModifier ->
                                    Box(modifier = contentModifier.height(48.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        for (profile in DensityProfile.entries) {
            val expectedWidth = LookResolver.lcarsTokensFor(base.copy(densityProfile = profile)).panelSpineTotalWidth
            val bounds48 = composeRule.onNodeWithTag("spine_${profile.name}_48").getBoundsInRoot()
            val bounds60 = composeRule.onNodeWithTag("spine_${profile.name}_60").getBoundsInRoot()
            val bounds120 = composeRule.onNodeWithTag("spine_${profile.name}_120").getBoundsInRoot()
            val narrowBounds = composeRule.onNodeWithTag("narrow_${profile.name}").getBoundsInRoot()

            assertEquals("$profile 48.dp spine width", expectedWidth.value, bounds48.width.value, 0.5f)
            assertEquals("$profile 48.dp spine height", 48f, bounds48.height.value, 0.5f)
            assertEquals("$profile 60.dp spine width", expectedWidth.value, bounds60.width.value, 0.5f)
            assertEquals("$profile 60.dp spine height", 60f, bounds60.height.value, 0.5f)
            assertEquals("$profile 120.dp spine width", expectedWidth.value, bounds120.width.value, 0.5f)
            assertEquals("$profile 120.dp spine height", 120f, bounds120.height.value, 0.5f)
            assertTrue("$profile narrow container width must clamp to <= 12.dp", narrowBounds.width <= 12.5.dp)
            assertEquals("$profile narrow container height", 48f, narrowBounds.height.value, 0.5f)
        }
    }

    @Test
    fun compactLcarsElbowHeaderRendersLcars47WithoutOverflowOrEllipsis() {
        val palette = Palettes.ALL.first()
        val lcarsLayout = LayoutPacks.LCARS
        var capturedLayout: TextLayoutResult? = null

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = lcarsLayout) {
                val lcars = LocalLinkpointLook.current.lcars
                LcarsElbowHeader(
                    spineWidth = lcars.compactSpineWidth,
                    barHeight = lcars.compactSweepBarHeight,
                    outerRadius = lcars.compactElbowOuterRadius,
                    innerRadius = lcars.compactElbowInnerRadius,
                    gap = lcars.dragHandleGap,
                    elbowOverhang = lcars.compactElbowInnerRadius,
                    minHeight = lcars.compactHeaderMinHeight,
                    elbowLabel = "LCARS-47",
                    onTextLayout = { capturedLayout = it },
                    modifier = Modifier
                        .width(360.dp)
                        .testTag("lcars_compact_elbow_47"),
                ) {
                    Text("CHAT")
                }
            }
        }
        composeRule.waitForIdle()

        val layout = requireNotNull(capturedLayout) { "Expected TextLayoutResult callback on LCARS-47" }
        assertFalse("LCARS-47 must not overflow width in compact LCARS spine", layout.didOverflowWidth)
        assertFalse("LCARS-47 must not have visual overflow or ellipsis in compact LCARS spine", layout.hasVisualOverflow)
    }

    @Test
    fun resolveLcarsElbowSpineWidthPreservesBlankAndClampsLabeledExpansion() {
        assertEquals(
            "Null elbowLabel must preserve baseSpineWidth unchanged",
            56.dp,
            resolveLcarsElbowSpineWidth(
                baseSpineWidth = 56.dp,
                elbowLabel = null,
                measuredLabelWidth = 80.dp,
                maxContainerWidth = 360.dp,
            ),
        )
        assertEquals(
            "Blank elbowLabel must preserve baseSpineWidth unchanged",
            56.dp,
            resolveLcarsElbowSpineWidth(
                baseSpineWidth = 56.dp,
                elbowLabel = "   ",
                measuredLabelWidth = 80.dp,
                maxContainerWidth = 360.dp,
            ),
        )
        assertEquals(
            "Non-blank elbowLabel must expand to measuredLabelWidth + horizontalPadding when wider than base",
            78.dp,
            resolveLcarsElbowSpineWidth(
                baseSpineWidth = 56.dp,
                elbowLabel = "LCARS-47",
                measuredLabelWidth = 66.dp,
                maxContainerWidth = 360.dp,
                horizontalPadding = 12.dp,
            ),
        )
        assertEquals(
            "Oversized elbowLabel must clamp to maxSpineFraction of container width",
            (360.dp * LCARS_ELBOW_MAX_SPINE_WIDTH_FRACTION).value,
            resolveLcarsElbowSpineWidth(
                baseSpineWidth = 56.dp,
                elbowLabel = "LCARS-47-EXTENDED-LABEL",
                measuredLabelWidth = 220.dp,
                maxContainerWidth = 360.dp,
                horizontalPadding = 12.dp,
            ).value,
            0.01f,
        )
        assertEquals(
            "lockSpineWidth = true must preserve baseSpineWidth even when label exceeds it",
            60.dp,
            resolveLcarsElbowSpineWidth(
                baseSpineWidth = 60.dp,
                elbowLabel = "LCARS-47",
                measuredLabelWidth = 110.dp,
                maxContainerWidth = 1024.dp,
                horizontalPadding = 12.dp,
                lockSpineWidth = true,
            ),
        )
    }

    @Test
    fun lcarsElbowHeaderFitsLcars47WithoutVisualOverflowAndPreservesUnlabeledWidth() {
        val palette = Palettes.ALL.first()
        val lcarsLayout = LayoutPacks.LCARS
        var expectedCompactSpineWidth = 0.dp
        var expectedOverhang = 0.dp
        var expectedGap = 0.dp
        var capturedLayout: TextLayoutResult? = null

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = lcarsLayout) {
                val lcars = LocalLinkpointLook.current.lcars
                expectedCompactSpineWidth = lcars.compactSpineWidth
                expectedOverhang = lcars.compactElbowInnerRadius
                expectedGap = lcars.dragHandleGap
                Column(modifier = Modifier.width(360.dp)) {
                    LcarsElbowHeader(
                        spineWidth = lcars.compactSpineWidth,
                        barHeight = lcars.compactSweepBarHeight,
                        outerRadius = lcars.compactElbowOuterRadius,
                        innerRadius = lcars.compactElbowInnerRadius,
                        gap = lcars.dragHandleGap,
                        elbowOverhang = lcars.compactElbowInnerRadius,
                        minHeight = lcars.compactHeaderMinHeight,
                        elbowLabel = "LCARS-47",
                        onTextLayout = { capturedLayout = it },
                        modifier = Modifier.testTag("lcars_labeled_header"),
                    ) {
                        Text(
                            text = "SETTINGS",
                            modifier = Modifier.testTag("lcars_labeled_content"),
                        )
                    }
                    LcarsElbowHeader(
                        spineWidth = lcars.compactSpineWidth,
                        barHeight = lcars.loginSweepBarHeight,
                        outerRadius = lcars.compactElbowOuterRadius,
                        innerRadius = lcars.compactElbowInnerRadius,
                        gap = lcars.dragHandleGap,
                        elbowOverhang = lcars.compactElbowInnerRadius,
                        minHeight = lcars.loginHeaderHeight,
                        elbowLabel = null,
                        modifier = Modifier.testTag("lcars_unlabeled_login_header"),
                    ) {
                        Text(
                            text = "LOGIN",
                            modifier = Modifier.testTag("lcars_unlabeled_login_content"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val layout = requireNotNull(capturedLayout) { "LCARS-47 text layout result must populate" }
        assertTrue(
            "LCARS-47 must render with zero visual overflow (didOverflowWidth=${layout.didOverflowWidth})",
            !layout.hasVisualOverflow,
        )

        val unlabeledHeaderBounds = composeRule.onNodeWithTag("lcars_unlabeled_login_header").getBoundsInRoot()
        val unlabeledContentBounds = composeRule.onNodeWithTag("lcars_unlabeled_login_content").getBoundsInRoot()
        val expectedUnlabeledLeadingWidth = expectedCompactSpineWidth + expectedOverhang + expectedGap
        assertEquals(
            "Unlabeled LoginScreen LcarsElbowHeader must preserve spineWidth unchanged",
            expectedUnlabeledLeadingWidth.value,
            (unlabeledContentBounds.left - unlabeledHeaderBounds.left).value,
            1.0f,
        )
    }

    @Test
    fun resolveLcarsElbowLabelStyleKeepsTrackingConstantAndCapsGlyphScale() {
        val baseStyle = TextStyle(fontSize = 11.sp, lineHeight = 16.sp)
        val baseSpacing = 0.8.sp

        val at1x = resolveLcarsElbowLabelStyle(
            baseStyle = baseStyle,
            baseLetterSpacing = baseSpacing,
            fontScale = 1.0f,
        )
        assertEquals(FontWeight.Bold, at1x.fontWeight)
        assertEquals(11f, at1x.fontSize.value, 0.001f)
        assertEquals(16f, at1x.lineHeight.value, 0.001f)
        assertEquals(0.8f, at1x.letterSpacing.value, 0.001f)

        val at13x = resolveLcarsElbowLabelStyle(
            baseStyle = baseStyle,
            baseLetterSpacing = baseSpacing,
            fontScale = 1.3f,
        )
        assertEquals("1.3x is below 1.35x cap so fontSize stays unshrunk", 11f, at13x.fontSize.value, 0.001f)
        assertEquals("1.3x tracking divides by 1.3f for constant dp", 0.8f / 1.3f, at13x.letterSpacing.value, 0.001f)

        val at2x = resolveLcarsElbowLabelStyle(
            baseStyle = baseStyle,
            baseLetterSpacing = baseSpacing,
            fontScale = 2.0f,
        )
        val expected2xFactor = LCARS_ELBOW_LABEL_MAX_FONT_SCALE / 2.0f
        assertEquals(11f * expected2xFactor, at2x.fontSize.value, 0.001f)
        assertEquals(16f * expected2xFactor, at2x.lineHeight.value, 0.001f)
        assertEquals(0.4f, at2x.letterSpacing.value, 0.001f)

        for (invalidScale in listOf(0.85f, 0f, -1f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY)) {
            val clamped = resolveLcarsElbowLabelStyle(
                baseStyle = baseStyle,
                baseLetterSpacing = baseSpacing,
                fontScale = invalidScale,
            )
            assertEquals("Invalid/sub-1.0 fontScale=$invalidScale must preserve fontSize", 11f, clamped.fontSize.value, 0.001f)
            assertEquals("Invalid/sub-1.0 fontScale=$invalidScale must preserve letterSpacing", 0.8f, clamped.letterSpacing.value, 0.001f)
        }
    }

    @Test
    fun fitLcarsElbowLabelStyleScalesProportionallyAndRespectsMinimumFloor() {
        val styleAt2x = resolveLcarsElbowLabelStyle(
            baseStyle = TextStyle(fontSize = 11.sp, lineHeight = 16.sp),
            baseLetterSpacing = 0.8.sp,
            fontScale = 2.0f,
        )

        val unchanged = fitLcarsElbowLabelStyle(
            style = styleAt2x,
            measuredWidth = 80.dp,
            availableWidth = 100.dp,
            fontScale = 2.0f,
        )
        assertEquals("Fitting label must remain unchanged", styleAt2x, unchanged)

        val scaled = fitLcarsElbowLabelStyle(
            style = styleAt2x,
            measuredWidth = 120.dp,
            availableWidth = 96.dp,
            fontScale = 2.0f,
        )
        val expectedScale = 96f / 120f
        assertEquals(styleAt2x.fontSize.value * expectedScale, scaled.fontSize.value, 0.001f)
        assertEquals(styleAt2x.letterSpacing.value * expectedScale, scaled.letterSpacing.value, 0.001f)

        val floored = fitLcarsElbowLabelStyle(
            style = styleAt2x,
            measuredWidth = 400.dp,
            availableWidth = 80.dp,
            fontScale = 2.0f,
        )
        assertEquals(
            "Extreme label must stop shrinking at legible effective font size floor",
            LCARS_ELBOW_LABEL_MIN_EFFECTIVE_FONT_SIZE_SP / 2.0f,
            floored.fontSize.value,
            0.001f,
        )
    }

    @Test
    fun compactLcarsElbowHeaderAt2xFontScaleRendersLcars47WithoutOverflowOrEllipsis() {
        val palette = Palettes.ALL.first()
        val lcarsLayout = LayoutPacks.LCARS
        var capturedLayout: TextLayoutResult? = null

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = palette, layout = lcarsLayout) {
                    val lcars = LocalLinkpointLook.current.lcars
                    LcarsElbowHeader(
                        spineWidth = lcars.compactSpineWidth,
                        barHeight = lcars.compactSweepBarHeight,
                        outerRadius = lcars.compactElbowOuterRadius,
                        innerRadius = lcars.compactElbowInnerRadius,
                        gap = lcars.dragHandleGap,
                        elbowOverhang = lcars.compactElbowInnerRadius,
                        minHeight = lcars.compactHeaderMinHeight,
                        elbowLabel = "LCARS-47",
                        onTextLayout = { capturedLayout = it },
                        modifier = Modifier
                            .width(360.dp)
                            .testTag("lcars_compact_elbow_47_2x"),
                    ) {
                        Text(
                            text = "SETTINGS",
                            modifier = Modifier.testTag("lcars_compact_content_2x"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val layout = requireNotNull(capturedLayout) { "Expected TextLayoutResult callback on LCARS-47 at 2.0x" }
        assertFalse("LCARS-47 must not overflow width at 2.0x font scale", layout.didOverflowWidth)
        assertFalse("LCARS-47 must not have visual overflow or ellipsis at 2.0x font scale", layout.hasVisualOverflow)
    }

    @Test
    fun buildLcarsElbowPathMirroredHorizontalProducesValidBoundsAndClampsEdgeCases() {
        val topLtr = buildLcarsElbowPath(
            widthPx = 120f,
            heightPx = 64f,
            spineWidthPx = 48f,
            barHeightPx = 16f,
            outerRadiusPx = 26f,
            innerRadiusPx = 16f,
            flipVertical = false,
            mirrorHorizontal = false,
        )
        val topRtl = buildLcarsElbowPath(
            widthPx = 120f,
            heightPx = 64f,
            spineWidthPx = 48f,
            barHeightPx = 16f,
            outerRadiusPx = 26f,
            innerRadiusPx = 16f,
            flipVertical = false,
            mirrorHorizontal = true,
        )
        val topLtrBounds = topLtr.getBounds()
        val topRtlBounds = topRtl.getBounds()
        assertEquals("Mirrored top elbow left must match LTR left", topLtrBounds.left, topRtlBounds.left, 0.5f)
        assertEquals("Mirrored top elbow top must match LTR top", topLtrBounds.top, topRtlBounds.top, 0.5f)
        assertEquals("Mirrored top elbow width must match LTR width", topLtrBounds.width, topRtlBounds.width, 0.5f)
        assertEquals("Mirrored top elbow height must match LTR height", topLtrBounds.height, topRtlBounds.height, 0.5f)

        val bottomLtr = buildLcarsElbowPath(
            widthPx = 120f,
            heightPx = 64f,
            spineWidthPx = 48f,
            barHeightPx = 16f,
            outerRadiusPx = 26f,
            innerRadiusPx = 16f,
            flipVertical = true,
            mirrorHorizontal = false,
        )
        val bottomRtl = buildLcarsElbowPath(
            widthPx = 120f,
            heightPx = 64f,
            spineWidthPx = 48f,
            barHeightPx = 16f,
            outerRadiusPx = 26f,
            innerRadiusPx = 16f,
            flipVertical = true,
            mirrorHorizontal = true,
        )
        val bottomLtrBounds = bottomLtr.getBounds()
        val bottomRtlBounds = bottomRtl.getBounds()
        assertEquals("Mirrored bottom elbow left must match LTR left", bottomLtrBounds.left, bottomRtlBounds.left, 0.5f)
        assertEquals("Mirrored bottom elbow top must match LTR top", bottomLtrBounds.top, bottomRtlBounds.top, 0.5f)
        assertEquals("Mirrored bottom elbow width must match LTR width", bottomLtrBounds.width, bottomRtlBounds.width, 0.5f)
        assertEquals("Mirrored bottom elbow height must match LTR height", bottomLtrBounds.height, bottomRtlBounds.height, 0.5f)

        val emptyRtl = buildLcarsElbowPath(
            widthPx = 0f,
            heightPx = 0f,
            spineWidthPx = 10f,
            barHeightPx = 10f,
            outerRadiusPx = 10f,
            innerRadiusPx = 10f,
            mirrorHorizontal = true,
        )
        assertTrue("Zero-size mirrored elbow path must be empty", emptyRtl.isEmpty)

        val clampedTopRtl = buildLcarsElbowPath(
            widthPx = 20f,
            heightPx = 12f,
            spineWidthPx = 99f,
            barHeightPx = 99f,
            outerRadiusPx = 99f,
            innerRadiusPx = 99f,
            flipVertical = false,
            mirrorHorizontal = true,
        )
        assertTrue("Oversized mirrored top radii must clamp cleanly", clampedTopRtl.getBounds().width <= 20.1f)
        assertTrue("Oversized mirrored top height must clamp cleanly", clampedTopRtl.getBounds().height <= 12.1f)

        val clampedBottomRtl = buildLcarsElbowPath(
            widthPx = 20f,
            heightPx = 12f,
            spineWidthPx = 99f,
            barHeightPx = 99f,
            outerRadiusPx = 99f,
            innerRadiusPx = 99f,
            flipVertical = true,
            mirrorHorizontal = true,
        )
        assertTrue("Oversized mirrored bottom radii must clamp cleanly", clampedBottomRtl.getBounds().width <= 20.1f)
        assertTrue("Oversized mirrored bottom height must clamp cleanly", clampedBottomRtl.getBounds().height <= 12.1f)
    }

    @Test
    fun lcarsElbowHeaderAndPanelSpineMirrorCorrectlyInRtl() {
        val palette = Palettes.ALL.first()
        val lcarsLayout = LayoutPacks.LCARS
        var expectedPanelSpineWidth = 0.dp
        var expectedOverhang = 0.dp
        var expectedGap = 0.dp

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                LinkpointTheme(palette = palette, layout = lcarsLayout) {
                    val lcars = LocalLinkpointLook.current.lcars
                    val cs = MaterialTheme.colorScheme
                    expectedPanelSpineWidth = lcars.panelSpineTotalWidth
                    expectedOverhang = lcars.compactElbowInnerRadius
                    expectedGap = lcars.dragHandleGap
                    Column(modifier = Modifier.width(360.dp)) {
                        LcarsElbowHeader(
                            spineWidth = lcars.compactSpineWidth,
                            barHeight = lcars.compactSweepBarHeight,
                            outerRadius = lcars.compactElbowOuterRadius,
                            innerRadius = lcars.compactElbowInnerRadius,
                            gap = lcars.dragHandleGap,
                            elbowOverhang = lcars.compactElbowInnerRadius,
                            minHeight = lcars.compactHeaderMinHeight,
                            elbowLabel = "LCARS-47",
                            elbowLabelTestTag = "lcars_rtl_header_label",
                            modifier = Modifier.testTag("lcars_rtl_header"),
                        ) {
                            Text(
                                text = "BRIDGE",
                                modifier = Modifier.testTag("lcars_rtl_header_content"),
                            )
                        }
                        PanelSpineContainer(
                            spine = PanelSpineStyle.LCARS_ELBOW,
                            accentColor = cs.primary,
                            modifier = Modifier.testTag("lcars_rtl_compact_spine_container"),
                            fillHeight = false,
                        ) { contentModifier ->
                            Box(
                                modifier = contentModifier
                                    .height(48.dp)
                                    .testTag("lcars_rtl_compact_spine_content"),
                            ) {
                                Text("COMPACT")
                            }
                        }
                        PanelSpineContainer(
                            spine = PanelSpineStyle.LCARS_ELBOW,
                            accentColor = cs.primary,
                            modifier = Modifier.testTag("lcars_rtl_three_band_spine_container"),
                            fillHeight = false,
                        ) { contentModifier ->
                            Box(
                                modifier = contentModifier
                                    .height(120.dp)
                                    .testTag("lcars_rtl_three_band_spine_content"),
                            ) {
                                Text("THREE BAND")
                            }
                        }
                    }
                }
            }
        }

        val headerBounds = composeRule.onNodeWithTag("lcars_rtl_header").getBoundsInRoot()
        val labelBounds = composeRule.onNodeWithTag("lcars_rtl_header_label").getBoundsInRoot()
        val headerContentBounds = composeRule.onNodeWithTag("lcars_rtl_header_content").getBoundsInRoot()

        assertTrue(
            "In RTL, elbow label (${labelBounds.left}..${labelBounds.right}) must sit to the right of header content (${headerContentBounds.right})",
            labelBounds.left >= headerContentBounds.right,
        )
        assertTrue(
            "In RTL, elbow label right edge (${labelBounds.right}) must sit flush inside mirrored right spine (${headerBounds.right})",
            labelBounds.right <= headerBounds.right + 1.dp,
        )
        val expectedMirroredSpineLeft = headerContentBounds.right + expectedGap + expectedOverhang
        assertTrue(
            "In RTL, elbow label left edge (${labelBounds.left}) must sit inside mirrored spine span (>= $expectedMirroredSpineLeft)",
            labelBounds.left >= expectedMirroredSpineLeft - 1.dp,
        )

        val compactContainerBounds = composeRule.onNodeWithTag("lcars_rtl_compact_spine_container").getBoundsInRoot()
        val compactContentBounds = composeRule.onNodeWithTag("lcars_rtl_compact_spine_content").getBoundsInRoot()
        assertEquals(
            "In RTL COMPACT_CAP mode, PanelSpineContainer must place spine on physical right",
            expectedPanelSpineWidth.value,
            (compactContainerBounds.right - compactContentBounds.right).value,
            1.0f,
        )
        assertEquals(
            "In RTL COMPACT_CAP mode, content must anchor to physical left",
            compactContainerBounds.left.value,
            compactContentBounds.left.value,
            1.0f,
        )

        val threeBandContainerBounds = composeRule.onNodeWithTag("lcars_rtl_three_band_spine_container").getBoundsInRoot()
        val threeBandContentBounds = composeRule.onNodeWithTag("lcars_rtl_three_band_spine_content").getBoundsInRoot()
        assertEquals(
            "In RTL THREE_BAND mode, PanelSpineContainer must place spine on physical right",
            expectedPanelSpineWidth.value,
            (threeBandContainerBounds.right - threeBandContentBounds.right).value,
            1.0f,
        )
        assertEquals(
            "In RTL THREE_BAND mode, content must anchor to physical left",
            threeBandContainerBounds.left.value,
            threeBandContentBounds.left.value,
            1.0f,
        )
    }

    @Test
    fun resolveLcarsPanelSpineGeometryAnchorsFlushAndMatchesHeaderSweepHeightAcrossDensitiesAndDirections() {
        val base = LayoutPacks.LCARS
        val density = Density(density = 2f)

        for (profile in DensityProfile.entries) {
            val tokens = LookResolver.lcarsTokensFor(base.copy(densityProfile = profile))
            val widthPx = with(density) { tokens.panelSpineTotalWidth.toPx() }
            val spineWidthPx = with(density) { tokens.wideSpineWidth.toPx() }
            val padYPx = with(density) { tokens.panelSpineVerticalPadding.toPx() }
            val bottomSweepPx = with(density) { tokens.panelSpineSweepBarHeight.toPx() }
            val innerRadiusPx = with(density) { tokens.panelSpineInnerRadius.toPx() }

            val headerHeight = 60.dp
            val headerHeightPx = with(density) { headerHeight.toPx() }
            val minHeaderThreeBand = lcarsPanelSpineMinThreeBandHeight(tokens, topSweepBarHeight = headerHeight)
            val minStandaloneThreeBand = lcarsPanelSpineMinThreeBandHeight(tokens, topSweepBarHeight = null)
            assertTrue(
                "$profile header-matched minThreeBand ($minHeaderThreeBand) must exceed standalone ($minStandaloneThreeBand)",
                minHeaderThreeBand > minStandaloneThreeBand,
            )

            // Tall multi-line / two-row header must push THREE_BAND threshold higher and fall back cleanly.
            val tallHeaderHeight = 112.dp
            val minTallHeaderThreeBand = lcarsPanelSpineMinThreeBandHeight(tokens, topSweepBarHeight = tallHeaderHeight)
            assertTrue(
                "$profile tall header minThreeBand ($minTallHeaderThreeBand) must exceed 60dp header ($minHeaderThreeBand)",
                minTallHeaderThreeBand > minHeaderThreeBand,
            )
            assertEquals(
                "$profile 120.dp panel with 112.dp header must fall back to COMPACT_CAP",
                LcarsPanelSpineMode.COMPACT_CAP,
                resolveLcarsPanelSpineMode(120.dp, tokens, topSweepBarHeight = tallHeaderHeight),
            )
            assertEquals(
                "$profile panel at exact tall-header threshold must enter THREE_BAND",
                LcarsPanelSpineMode.THREE_BAND,
                resolveLcarsPanelSpineMode(minTallHeaderThreeBand, tokens, topSweepBarHeight = tallHeaderHeight),
            )

            for (isRtl in listOf(false, true)) {
                val expectedSpineLeft = if (isRtl) widthPx - spineWidthPx else 0f

                // 1. Standalone fallback preserves vertical padding and panelSpineSweepBarHeight.
                val standaloneHeightPx = with(density) { 180.dp.toPx() }
                val standalone = resolveLcarsPanelSpineGeometry(
                    widthPx = widthPx,
                    heightPx = standaloneHeightPx,
                    density = density,
                    isRtl = isRtl,
                    tokens = tokens,
                    topSweepBarHeight = null,
                )
                assertNotNull("$profile isRtl=$isRtl standalone geometry must be non-null", standalone)
                assertEquals(LcarsPanelSpineMode.THREE_BAND, standalone!!.mode)
                assertFalse(standalone.headerMatchedTop)
                assertEquals(padYPx, standalone.topPadPx, 0.01f)
                assertEquals(padYPx, standalone.bottomPadPx, 0.01f)
                assertEquals(bottomSweepPx, standalone.topSweepBarHeightPx, 0.01f)
                assertEquals(bottomSweepPx, standalone.bottomSweepBarHeightPx, 0.01f)
                assertEquals(expectedSpineLeft, standalone.spineLeftPx, 0.01f)

                val standaloneCompactPx = with(density) { 48.dp.toPx() }
                val standaloneCompact = resolveLcarsPanelSpineGeometry(
                    widthPx = widthPx,
                    heightPx = standaloneCompactPx,
                    density = density,
                    isRtl = isRtl,
                    tokens = tokens,
                    topSweepBarHeight = null,
                )
                assertNotNull(standaloneCompact)
                assertEquals(LcarsPanelSpineMode.COMPACT_CAP, standaloneCompact!!.mode)
                assertEquals(expectedSpineLeft, standaloneCompact.capLeftPx, 0.01f)
                assertEquals(padYPx, standaloneCompact.capTopPx, 0.01f)
                assertEquals(spineWidthPx, standaloneCompact.capWidthPx, 0.01f)
                assertEquals(standaloneCompactPx - padYPx * 2f, standaloneCompact.capHeightPx, 0.01f)

                // 2. Header-matched THREE_BAND at exact threshold and expanded dialog height.
                for (panelHeight in listOf(minHeaderThreeBand, 220.dp)) {
                    val panelHeightPx = with(density) { panelHeight.toPx() }
                    val matched = resolveLcarsPanelSpineGeometry(
                        widthPx = widthPx,
                        heightPx = panelHeightPx,
                        density = density,
                        isRtl = isRtl,
                        tokens = tokens,
                        topSweepBarHeight = headerHeight,
                    )
                    assertNotNull("$profile isRtl=$isRtl h=$panelHeight matched geometry must be non-null", matched)
                    assertEquals(LcarsPanelSpineMode.THREE_BAND, matched!!.mode)
                    assertTrue(matched.headerMatchedTop)
                    assertEquals("Top elbow must anchor flush at y = 0f", 0f, matched.topPadPx, 0.01f)
                    assertEquals("Bottom padding must remain panelSpineVerticalPadding", padYPx, matched.bottomPadPx, 0.01f)
                    assertEquals("Top sweep bar must match header height", headerHeightPx, matched.topSweepBarHeightPx, 0.01f)
                    assertEquals("Bottom sweep bar must remain panelSpineSweepBarHeight", bottomSweepPx, matched.bottomSweepBarHeightPx, 0.01f)
                    assertTrue(
                        "$profile isRtl=$isRtl h=$panelHeight topBandHeight (${matched.topBandHeightPx}) must fit header + innerRadius",
                        matched.topBandHeightPx >= headerHeightPx + innerRadiusPx - 0.05f,
                    )
                    assertTrue(
                        "$profile isRtl=$isRtl h=$panelHeight bottomBandHeight (${matched.bottomBandHeightPx}) must fit bottom sweep + innerRadius",
                        matched.bottomBandHeightPx >= bottomSweepPx + innerRadiusPx - 0.05f,
                    )
                    assertTrue("Middle band must remain positive", matched.middleBandHeightPx > 0f)
                    assertEquals(expectedSpineLeft, matched.spineLeftPx, 0.01f)
                }

                // 3. Header-matched COMPACT_CAP fills full width flush from y = 0f in LTR and RTL.
                for (shortHeight in listOf(headerHeight, minHeaderThreeBand - 1.dp)) {
                    val shortHeightPx = with(density) { shortHeight.toPx() }
                    val compactMatched = resolveLcarsPanelSpineGeometry(
                        widthPx = widthPx,
                        heightPx = shortHeightPx,
                        density = density,
                        isRtl = isRtl,
                        tokens = tokens,
                        topSweepBarHeight = headerHeight,
                    )
                    assertNotNull("$profile isRtl=$isRtl h=$shortHeight compact geometry must be non-null", compactMatched)
                    assertEquals(LcarsPanelSpineMode.COMPACT_CAP, compactMatched!!.mode)
                    assertTrue(compactMatched.headerMatchedTop)
                    assertEquals("Header-matched COMPACT_CAP must start at x = 0f", 0f, compactMatched.capLeftPx, 0.01f)
                    assertEquals("Header-matched COMPACT_CAP must start flush at y = 0f", 0f, compactMatched.capTopPx, 0.01f)
                    assertEquals("Header-matched COMPACT_CAP must fill full spine slot width", widthPx, compactMatched.capWidthPx, 0.01f)
                    assertEquals("Header-matched COMPACT_CAP must span full height", shortHeightPx, compactMatched.capHeightPx, 0.01f)
                }
            }
        }
    }

    @Test
    fun panelSpineContainerReportsPanelChromeHeaderHeightAndAlignsLtrAndRtl() {
        val palette = Palettes.ALL.first()
        val lcarsLayout = LayoutPacks.LCARS
        val directions = listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)
        val reportedExpandedHeaderPx = mutableMapOf<LayoutDirection, Int>()
        val reportedCollapsedHeaderPx = mutableMapOf<LayoutDirection, Int>()
        var expectedSpineWidth = 0.dp

        composeRule.setContent {
            Column(modifier = Modifier.width(340.dp)) {
                for (layoutDirection in directions) {
                    val tagPrefix = if (layoutDirection == LayoutDirection.Rtl) "rtl" else "ltr"
                    CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                        LinkpointTheme(palette = palette, layout = lcarsLayout) {
                            val look = LocalLinkpointLook.current
                            val layout = LocalLinkpointLayout.current
                            val cs = MaterialTheme.colorScheme
                            val panelStyle = panelChromeStyle(
                                pack = layout,
                                accentColor = cs.primary,
                                colorScheme = cs,
                                typography = MaterialTheme.typography,
                                resolvedLook = look,
                            )
                            expectedSpineWidth = look.lcars.panelSpineTotalWidth

                            PanelSpineContainer(
                                spine = panelStyle.spine,
                                accentColor = cs.primary,
                                modifier = Modifier.testTag("${tagPrefix}_expanded_container"),
                            ) { contentModifier ->
                                val parentReporter = LocalPanelSpineHeaderHeightReporter.current
                                CompositionLocalProvider(
                                    LocalPanelSpineHeaderHeightReporter provides { heightPx ->
                                        reportedExpandedHeaderPx[layoutDirection] = heightPx
                                        parentReporter?.invoke(heightPx)
                                    },
                                ) {
                                    Column(modifier = contentModifier.testTag("${tagPrefix}_expanded_content")) {
                                        PanelChromeHeader(
                                            title = "LCARS TELEMETRY",
                                            subtitle = "SECTOR 001",
                                            style = panelStyle,
                                            accentColor = cs.primary,
                                            onClose = {},
                                            modifier = Modifier.testTag("${tagPrefix}_expanded_header"),
                                        )
                                        Box(modifier = Modifier.height(120.dp)) {
                                            Text("Body")
                                        }
                                    }
                                }
                            }

                            PanelSpineContainer(
                                spine = panelStyle.spine,
                                accentColor = cs.primary,
                                modifier = Modifier.testTag("${tagPrefix}_collapsed_container"),
                            ) { contentModifier ->
                                val parentReporter = LocalPanelSpineHeaderHeightReporter.current
                                CompositionLocalProvider(
                                    LocalPanelSpineHeaderHeightReporter provides { heightPx ->
                                        reportedCollapsedHeaderPx[layoutDirection] = heightPx
                                        parentReporter?.invoke(heightPx)
                                    },
                                ) {
                                    Column(modifier = contentModifier.testTag("${tagPrefix}_collapsed_content")) {
                                        PanelChromeHeader(
                                            title = "COLLAPSED",
                                            style = panelStyle,
                                            accentColor = cs.primary,
                                            showDividerAndBelowSubtitle = false,
                                            collapsible = true,
                                            expanded = false,
                                            onToggleExpanded = {},
                                            modifier = Modifier.testTag("${tagPrefix}_collapsed_header"),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()

        for (layoutDirection in directions) {
            val tagPrefix = if (layoutDirection == LayoutDirection.Rtl) "rtl" else "ltr"
            val expandedContainer = composeRule.onNodeWithTag("${tagPrefix}_expanded_container").getBoundsInRoot()
            val expandedContent = composeRule.onNodeWithTag("${tagPrefix}_expanded_content").getBoundsInRoot()
            val expandedHeader = composeRule.onNodeWithTag("${tagPrefix}_expanded_header").getBoundsInRoot()
            val collapsedContainer = composeRule.onNodeWithTag("${tagPrefix}_collapsed_container").getBoundsInRoot()
            val collapsedHeader = composeRule.onNodeWithTag("${tagPrefix}_collapsed_header").getBoundsInRoot()
            val expandedReported = reportedExpandedHeaderPx[layoutDirection] ?: 0
            val collapsedReported = reportedCollapsedHeaderPx[layoutDirection] ?: 0

            assertTrue(
                "$tagPrefix expanded PanelChromeHeader must report positive height in px (got $expandedReported)",
                expandedReported > 0,
            )
            assertTrue(
                "$tagPrefix collapsed PanelChromeHeader must report positive height in px (got $collapsedReported)",
                collapsedReported > 0,
            )
            assertEquals(
                "$tagPrefix expanded header top must align flush with container top",
                expandedContainer.top.value,
                expandedHeader.top.value,
                0.5f,
            )
            assertEquals(
                "$tagPrefix collapsed header top must align flush with container top",
                collapsedContainer.top.value,
                collapsedHeader.top.value,
                0.5f,
            )
            assertEquals(
                "$tagPrefix collapsed container height must match header height",
                collapsedHeader.height.value,
                collapsedContainer.height.value,
                0.5f,
            )

            val allocatedSpineWidth = if (layoutDirection == LayoutDirection.Rtl) {
                expandedContainer.right - expandedContent.right
            } else {
                expandedContent.left - expandedContainer.left
            }
            assertEquals(
                "$tagPrefix PanelSpineContainer must preserve tokenized panelSpineTotalWidth",
                expectedSpineWidth.value,
                allocatedSpineWidth.value,
                0.5f,
            )
        }
    }

    @Test
    fun lcarsElbowHeaderClampsSpineToConstrainedPaneWidthInsteadOfFullWindowWidth() {
        val palette = Palettes.ALL.first()
        val lcarsLayout = LayoutPacks.LCARS
        val constrainedPaneWidth = 240.dp
        val maxAllowedSpineWidth = constrainedPaneWidth * LCARS_ELBOW_MAX_SPINE_WIDTH_FRACTION

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = LocalDensity.current.density, fontScale = 1.5f),
            ) {
                LinkpointTheme(palette = palette, layout = lcarsLayout) {
                    val lcars = LocalLinkpointLook.current.lcars
                    Box(modifier = Modifier.width(constrainedPaneWidth)) {
                        LcarsElbowHeader(
                            spineWidth = lcars.compactSpineWidth,
                            barHeight = lcars.compactSweepBarHeight,
                            outerRadius = lcars.compactElbowOuterRadius,
                            innerRadius = lcars.compactElbowInnerRadius,
                            gap = lcars.dragHandleGap,
                            elbowLabel = "LCARS-47-EXTENDED-LABEL",
                            elbowLabelTestTag = "constrained_elbow_label",
                            modifier = Modifier.testTag("constrained_elbow_header"),
                        ) {
                            Text(
                                text = "MAIN BRIDGE",
                                modifier = Modifier.testTag("constrained_elbow_content"),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val headerBounds = composeRule.onNodeWithTag("constrained_elbow_header", useUnmergedTree = true)
            .getBoundsInRoot()
        val labelBounds = composeRule.onNodeWithTag("constrained_elbow_label", useUnmergedTree = true)
            .getBoundsInRoot()
        assertEquals(
            "Constrained LcarsElbowHeader should fill the constrained pane width",
            constrainedPaneWidth.value,
            headerBounds.width.value,
            1.0f,
        )
        assertTrue(
            "Elbow label spine width (${labelBounds.width}) must stay clamped within 32% of constrained pane ($maxAllowedSpineWidth)",
            labelBounds.width <= maxAllowedSpineWidth + 1.dp,
        )
    }

    @Test
    fun activeLcarsThemedHudChipPreserves48dpTouchTargetInNormalAndHighContrast() {
        val palette = Palettes.ALL.first()
        val lcarsLayout = LayoutPacks.LCARS
        var normalClicks = 0
        var hcClicks = 0

        composeRule.setContent {
            Column {
                LinkpointTheme(palette = palette, layout = lcarsLayout, highContrastOverride = false) {
                    ThemedHudChip(
                        label = "FLY",
                        active = true,
                        onClick = { normalClicks++ },
                        modifier = Modifier.testTag("lcars_active_chip_normal"),
                    )
                }
                LinkpointTheme(palette = palette, layout = lcarsLayout, highContrastOverride = true) {
                    ThemedHudChip(
                        label = "FLY",
                        active = true,
                        onClick = { hcClicks++ },
                        modifier = Modifier.testTag("lcars_active_chip_hc"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val normalNode = composeRule.onNodeWithTag("lcars_active_chip_normal")
        val hcNode = composeRule.onNodeWithTag("lcars_active_chip_hc")
        val normalBounds = normalNode.getBoundsInRoot()
        val hcBounds = hcNode.getBoundsInRoot()

        assertTrue("Normal active LCARS chip width must be >= 48.dp", normalBounds.width >= 48.dp)
        assertTrue("Normal active LCARS chip height must be >= 48.dp", normalBounds.height >= 48.dp)
        assertTrue("High-contrast active LCARS chip width must be >= 48.dp", hcBounds.width >= 48.dp)
        assertTrue("High-contrast active LCARS chip height must be >= 48.dp", hcBounds.height >= 48.dp)

        normalNode.performClick()
        hcNode.performClick()
        composeRule.waitForIdle()
        assertEquals(1, normalClicks)
        assertEquals(1, hcClicks)
    }

    @Test
    fun lcarsChipsUseBoldWeightWhenActiveAndLighterWeightWhenInactive() {
        val palette = Palettes.ALL.first()
        val lcarsLayout = LayoutPacks.LCARS

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = lcarsLayout, highContrastOverride = false) {
                Column {
                    ThemedHudChip(
                        label = "FLY",
                        selected = true,
                        onClick = {},
                        modifier = Modifier.testTag("lcars_hud_chip_active"),
                    )
                    ThemedHudChip(
                        label = "RUN",
                        selected = false,
                        onClick = {},
                        modifier = Modifier.testTag("lcars_hud_chip_inactive"),
                    )
                    ThemedChip(
                        label = "LOCAL",
                        selected = true,
                        onClick = {},
                        modifier = Modifier.testTag("lcars_chip_active"),
                    )
                    ThemedChip(
                        label = "NEARBY",
                        selected = false,
                        onClick = {},
                        modifier = Modifier.testTag("lcars_chip_inactive"),
                    )
                }
            }
        }

        composeRule.waitForIdle()

        fun fontWeightOf(tag: String): FontWeight? {
            val layouts = mutableListOf<TextLayoutResult>()
            val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
            val textAction = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)
            if (textAction != null) {
                val _ = textAction.action?.invoke(layouts)
            } else {
                for (child in node.children) {
                    val childAction = child.config.getOrNull(SemanticsActions.GetTextLayoutResult)
                    if (childAction != null) {
                        val _ = childAction.action?.invoke(layouts)
                        if (layouts.isNotEmpty()) break
                    }
                }
            }
            return layouts.firstOrNull()?.layoutInput?.style?.fontWeight
        }

        assertEquals(
            "Active LCARS ThemedHudChip label must use FontWeight.Bold",
            FontWeight.Bold,
            fontWeightOf("lcars_hud_chip_active"),
        )
        assertEquals(
            "Inactive LCARS ThemedHudChip label must use FontWeight.SemiBold",
            FontWeight.SemiBold,
            fontWeightOf("lcars_hud_chip_inactive"),
        )
        assertEquals(
            "Active LCARS ThemedChip label must use FontWeight.Bold",
            FontWeight.Bold,
            fontWeightOf("lcars_chip_active"),
        )
        assertEquals(
            "Inactive LCARS ThemedChip label must use FontWeight.Medium",
            FontWeight.Medium,
            fontWeightOf("lcars_chip_inactive"),
        )
    }

    @Test
    fun lcarsFloaterElbowRailRendersInLtrAndMirrorsInRtl() {
        val palette = Palettes.ALL.first()
        val lcarsLayout = LayoutPacks.LCARS

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = lcarsLayout) {
                val cs = MaterialTheme.colorScheme
                Column(modifier = Modifier.width(240.dp)) {
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(120.dp)
                                .testTag("floater_rail_row_ltr"),
                        ) {
                            LcarsFloaterElbowRail(
                                color = cs.primary,
                                spineWidth = 10.dp,
                                innerRadius = 12.dp,
                                railWidth = 24.dp,
                                modifier = Modifier.testTag("floater_rail_ltr"),
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(120.dp)
                                    .testTag("floater_rail_body_ltr"),
                            )
                        }
                    }
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(120.dp)
                                .testTag("floater_rail_row_rtl"),
                        ) {
                            LcarsFloaterElbowRail(
                                color = cs.primary,
                                spineWidth = 10.dp,
                                innerRadius = 12.dp,
                                railWidth = 24.dp,
                                modifier = Modifier.testTag("floater_rail_rtl"),
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(120.dp)
                                    .testTag("floater_rail_body_rtl"),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val ltrRailBounds = composeRule.onNodeWithTag("floater_rail_ltr").getBoundsInRoot()
        val ltrBodyBounds = composeRule.onNodeWithTag("floater_rail_body_ltr").getBoundsInRoot()
        val rtlRailBounds = composeRule.onNodeWithTag("floater_rail_rtl").getBoundsInRoot()
        val rtlBodyBounds = composeRule.onNodeWithTag("floater_rail_body_rtl").getBoundsInRoot()

        assertEquals("LTR LcarsFloaterElbowRail width must match railWidth", 24f, ltrRailBounds.width.value, 0.5f)
        assertEquals("LTR LcarsFloaterElbowRail height must fill row height", 120f, ltrRailBounds.height.value, 0.5f)
        assertTrue(
            "LTR LcarsFloaterElbowRail must anchor on leading (left) side of body",
            ltrRailBounds.right <= ltrBodyBounds.left + 0.5.dp,
        )

        assertEquals("RTL LcarsFloaterElbowRail width must match railWidth", 24f, rtlRailBounds.width.value, 0.5f)
        assertEquals("RTL LcarsFloaterElbowRail height must fill row height", 120f, rtlRailBounds.height.value, 0.5f)
        assertTrue(
            "RTL LcarsFloaterElbowRail must mirror to leading (right) side of body",
            rtlRailBounds.left >= rtlBodyBounds.right - 0.5.dp,
        )

        val ltrPath = buildLcarsElbowPath(
            widthPx = 24f,
            heightPx = 120f,
            spineWidthPx = 10f,
            barHeightPx = 0f,
            outerRadiusPx = 0f,
            innerRadiusPx = 12f,
            flipVertical = false,
            mirrorHorizontal = false,
        )
        val rtlPath = buildLcarsElbowPath(
            widthPx = 24f,
            heightPx = 120f,
            spineWidthPx = 10f,
            barHeightPx = 0f,
            outerRadiusPx = 0f,
            innerRadiusPx = 12f,
            flipVertical = false,
            mirrorHorizontal = true,
        )
        assertEquals("Floater rail LTR and RTL path width must match", ltrPath.getBounds().width, rtlPath.getBounds().width, 0.5f)
        assertEquals("Floater rail LTR and RTL path height must match", ltrPath.getBounds().height, rtlPath.getBounds().height, 0.5f)
    }

    @Test
    fun lcarsFloaterElbowRailHandlesZeroSizeAndClampsOversizedInnerRadius() {
        val palette = Palettes.ALL.first()
        val lcarsLayout = LayoutPacks.LCARS

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = lcarsLayout) {
                val cs = MaterialTheme.colorScheme
                Column(modifier = Modifier.width(240.dp)) {
                    Box(modifier = Modifier.height(0.dp)) {
                        LcarsFloaterElbowRail(
                            color = cs.primary,
                            spineWidth = 10.dp,
                            innerRadius = 12.dp,
                            railWidth = 24.dp,
                            modifier = Modifier.testTag("floater_rail_zero_height"),
                        )
                    }
                    Box(modifier = Modifier.height(48.dp)) {
                        LcarsFloaterElbowRail(
                            color = cs.primary,
                            spineWidth = 10.dp,
                            innerRadius = 12.dp,
                            railWidth = 0.dp,
                            modifier = Modifier.testTag("floater_rail_zero_width"),
                        )
                    }
                    Box(modifier = Modifier.height(8.dp)) {
                        LcarsFloaterElbowRail(
                            color = cs.primary,
                            spineWidth = 10.dp,
                            innerRadius = 99.dp,
                            railWidth = 16.dp,
                            modifier = Modifier.testTag("floater_rail_clamped_inner_radius"),
                        )
                    }
                    Box(modifier = Modifier.height(48.dp)) {
                        LcarsFloaterElbowRail(
                            color = cs.primary,
                            spineWidth = 40.dp,
                            innerRadius = 24.dp,
                            railWidth = 16.dp,
                            modifier = Modifier.testTag("floater_rail_clamped_spine"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val zeroHeightBounds = composeRule.onNodeWithTag("floater_rail_zero_height").getBoundsInRoot()
        val zeroWidthBounds = composeRule.onNodeWithTag("floater_rail_zero_width").getBoundsInRoot()
        val clampedRadiusBounds = composeRule.onNodeWithTag("floater_rail_clamped_inner_radius").getBoundsInRoot()
        val clampedSpineBounds = composeRule.onNodeWithTag("floater_rail_clamped_spine").getBoundsInRoot()

        assertEquals("Zero-height LcarsFloaterElbowRail must exit cleanly with 0 height", 0f, zeroHeightBounds.height.value, 0.5f)
        assertEquals("Zero-width LcarsFloaterElbowRail must exit cleanly with 0 width", 0f, zeroWidthBounds.width.value, 0.5f)
        assertEquals("Clamped inner-radius rail width must remain bounded by railWidth", 16f, clampedRadiusBounds.width.value, 0.5f)
        assertEquals("Clamped inner-radius rail height must remain bounded by container height", 8f, clampedRadiusBounds.height.value, 0.5f)
        assertEquals("Oversized spineWidth must remain bounded by railWidth", 16f, clampedSpineBounds.width.value, 0.5f)
        assertEquals("Oversized spineWidth rail height must match container height", 48f, clampedSpineBounds.height.value, 0.5f)

        val clampedPath = buildLcarsElbowPath(
            widthPx = 16f,
            heightPx = 8f,
            spineWidthPx = 10f,
            barHeightPx = 0f,
            outerRadiusPx = 0f,
            innerRadiusPx = 6f,
            flipVertical = false,
            mirrorHorizontal = false,
        )
        assertTrue("Clamped floater elbow path width must stay within 16px", clampedPath.getBounds().width <= 16.1f)
        assertTrue("Clamped floater elbow path height must stay within 8px", clampedPath.getBounds().height <= 8.1f)
    }

    @Test
    fun themedAlertDialogReportsPositiveHeaderHeightAndFlushTopElbowGeometryInLtrAndRtl() {
        val palette = Palettes.ALL.first()
        val lcarsLayout = LayoutPacks.LCARS
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var showTitle by mutableStateOf(true)
        var capturedDensity = Density(1f)
        var capturedTokens: LcarsChromeTokens? = null

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(palette = palette, layout = lcarsLayout) {
                    capturedDensity = LocalDensity.current
                    capturedTokens = LocalLinkpointLook.current.lcars
                    ThemedAlertDialog(
                        onDismissRequest = {},
                        title = if (showTitle) {
                            { Text("SPEND GUARDRAIL", modifier = Modifier.testTag("lcars_alert_title")) }
                        } else {
                            null
                        },
                        text = { Text("Confirm transaction of L$250 to Merchant?") },
                        confirmButton = {
                            ThemedButton(onClick = {}) {
                                Text("Confirm")
                            }
                        },
                        playTransitionSound = false,
                    )
                }
            }
        }

        for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            val tagPrefix = if (direction == LayoutDirection.Rtl) "rtl" else "ltr"
            composeRule.runOnIdle {
                layoutDirection = direction
                showTitle = true
            }
            composeRule.waitForIdle()

            val spineInteraction = composeRule.onNodeWithTag(LCARS_PANEL_SPINE_TAG)
            val spineNode = spineInteraction.fetchSemanticsNode()
            val topSweepBarHeight = spineNode.config.getOrNull(LcarsPanelSpineTopSweepBarHeightKey)
            assertNotNull(
                "$tagPrefix ThemedAlertDialog with title must report positive topSweepBarHeight to LcarsPanelSpine",
                topSweepBarHeight,
            )
            assertTrue(
                "$tagPrefix ThemedAlertDialog topSweepBarHeight must be > 0.dp (got $topSweepBarHeight)",
                topSweepBarHeight!! > 0.dp,
            )

            val spineBounds = spineInteraction.getBoundsInRoot()
            val widthPx = with(capturedDensity) { spineBounds.width.toPx() }
            val heightPx = with(capturedDensity) { spineBounds.height.toPx() }
            val expectedTopSweepBarPx = with(capturedDensity) { topSweepBarHeight.toPx() }
            val tokens = requireNotNull(capturedTokens) { "$tagPrefix LCARS tokens must be captured" }
            val matchedGeometry = resolveLcarsPanelSpineGeometry(
                widthPx = widthPx,
                heightPx = heightPx,
                density = capturedDensity,
                isRtl = direction == LayoutDirection.Rtl,
                tokens = tokens,
                topSweepBarHeight = topSweepBarHeight,
            )
            assertNotNull("$tagPrefix matched LCARS spine geometry must be non-null", matchedGeometry)
            assertTrue("$tagPrefix ThemedAlertDialog spine must enable headerMatchedTop", matchedGeometry!!.headerMatchedTop)
            assertEquals("$tagPrefix ThemedAlertDialog spine topPadPx must be 0f", 0f, matchedGeometry.topPadPx, 0.5f)
            assertEquals(
                "$tagPrefix ThemedAlertDialog topSweepBarHeightPx must match reported header height",
                expectedTopSweepBarPx,
                matchedGeometry.topSweepBarHeightPx,
                1f,
            )

            composeRule.runOnIdle { showTitle = false }
            composeRule.waitForIdle()

            val headerlessNode = composeRule.onNodeWithTag(LCARS_PANEL_SPINE_TAG).fetchSemanticsNode()
            val headerlessTopSweep = headerlessNode.config.getOrNull(LcarsPanelSpineTopSweepBarHeightKey)
            assertNull(
                "$tagPrefix headerless ThemedAlertDialog must leave topSweepBarHeight null (got $headerlessTopSweep)",
                headerlessTopSweep,
            )
            val fallbackGeometry = resolveLcarsPanelSpineGeometry(
                widthPx = widthPx,
                heightPx = heightPx,
                density = capturedDensity,
                isRtl = direction == LayoutDirection.Rtl,
                tokens = tokens,
                topSweepBarHeight = headerlessTopSweep,
            )
            assertNotNull("$tagPrefix fallback LCARS spine geometry must be non-null", fallbackGeometry)
            assertFalse(
                "$tagPrefix headerless ThemedAlertDialog spine must keep headerMatchedTop = false",
                fallbackGeometry!!.headerMatchedTop,
            )
            assertTrue(
                "$tagPrefix headerless ThemedAlertDialog spine must retain fallback topPadPx > 0",
                fallbackGeometry.topPadPx > 0f,
            )
        }
    }

    @Test
    fun lockedLcarsElbowHeaderKeepsSpineWidthAndShrinksLabelAtHighFontScale() {
        val palette = Palettes.ALL.first()
        val lcarsLayout = LayoutPacks.LCARS
        val lockedWidth = 76.dp
        var capturedLayout: TextLayoutResult? = null

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = palette, layout = lcarsLayout) {
                    val lcars = LocalLinkpointLook.current.lcars
                    LcarsElbowHeader(
                        spineWidth = lockedWidth,
                        barHeight = lcars.sweepBarHeight,
                        outerRadius = lcars.elbowOuterRadius,
                        innerRadius = lcars.elbowInnerRadius,
                        gap = lcars.dragHandleGap,
                        elbowOverhang = lcars.elbowOverhang,
                        minHeight = lcars.wideHeaderMinHeight,
                        elbowLabel = "LCARS-47",
                        lockSpineWidth = true,
                        elbowLabelTestTag = "locked_elbow_label_2x",
                        onTextLayout = { capturedLayout = it },
                        modifier = Modifier
                            .width(840.dp)
                            .testTag("locked_elbow_header_2x"),
                    ) {
                        Text(
                            text = "MAIN BRIDGE",
                            modifier = Modifier.testTag("locked_elbow_content_2x"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val headerBounds = composeRule.onNodeWithTag("locked_elbow_header_2x", useUnmergedTree = true).getBoundsInRoot()
        val labelBounds = composeRule.onNodeWithTag("locked_elbow_label_2x", useUnmergedTree = true).getBoundsInRoot()
        val contentBounds = composeRule.onNodeWithTag("locked_elbow_content_2x", useUnmergedTree = true).getBoundsInRoot()
        val lcarsHorizontalPad = LookResolver.lcarsTokensFor(LayoutPacks.LCARS).elbowLabelHorizontalPadding.value
        val effectiveSpineWidthDp = labelBounds.width.value + (lcarsHorizontalPad * 2f)
        assertEquals(
            "Locked LcarsElbowHeader spine width must exactly match caller spineWidth at 2.0x",
            lockedWidth.value,
            effectiveSpineWidthDp,
            0.5f,
        )
        assertTrue(
            "Header content left (${contentBounds.left}) must start past locked spine (${headerBounds.left + lockedWidth})",
            contentBounds.left >= headerBounds.left + lockedWidth - 0.5.dp,
        )
        val layout = requireNotNull(capturedLayout) { "Expected TextLayoutResult on locked LCARS-47 label" }
        assertEquals("Locked elbow label must remain single-line", 1, layout.lineCount)
        assertFalse("Locked elbow label must not overflow vertically", layout.didOverflowHeight)
    }

    @Test
    fun lcarsCodeBadgeShrinksToFitSlimContainerAt2xFontScale() {
        val palette = Palettes.ALL.first()
        val lcarsLayout = LayoutPacks.LCARS
        var layout48: TextLayoutResult? = null
        var layout60: TextLayoutResult? = null

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = palette, layout = lcarsLayout) {
                    val lcars = LocalLinkpointLook.current.lcars
                    val slimTokens = lcars.copy(
                        worldBadgeHorizontalPadding = 4.dp,
                        worldBadgeVerticalPadding = 2.dp,
                    )
                    Column {
                        LcarsCodeBadge(
                            label = "LCARS-47",
                            tokens = slimTokens,
                            maxWidth = 48.dp,
                            onTextLayout = { layout48 = it },
                            modifier = Modifier
                                .width(48.dp)
                                .testTag("slim_badge_48dp"),
                        )
                        LcarsCodeBadge(
                            label = "LCARS-47",
                            tokens = slimTokens,
                            onTextLayout = { layout60 = it },
                            modifier = Modifier
                                .width(60.dp)
                                .testTag("slim_badge_60dp"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val bounds48 = composeRule.onNodeWithTag("slim_badge_48dp").getBoundsInRoot()
        val bounds60 = composeRule.onNodeWithTag("slim_badge_60dp").getBoundsInRoot()
        assertEquals("48dp slim badge must stay within 48dp", 48f, bounds48.width.value, 0.5f)
        assertEquals("60dp slim badge must stay within 60dp", 60f, bounds60.width.value, 0.5f)
        val result48 = requireNotNull(layout48) { "Expected TextLayoutResult on 48dp slim badge" }
        val result60 = requireNotNull(layout60) { "Expected TextLayoutResult on 60dp slim badge" }
        assertEquals("48dp slim badge must stay single-line", 1, result48.lineCount)
        assertEquals("60dp slim badge must stay single-line", 1, result60.lineCount)
        assertFalse("48dp slim badge must not overflow vertically", result48.didOverflowHeight)
        assertFalse("60dp slim badge must not overflow vertically", result60.didOverflowHeight)
    }

    @Test
    fun themedPopupResetsPanelSpineLocalsInsideParentPanelSpineContainer() {
        val palette = Palettes.ALL.first()
        var embeddedInsideParent: Boolean? = null
        var reporterInsideParent: ((Int) -> Unit)? = null
        var embeddedInsidePopup: Boolean? = null
        var reporterInsidePopup: ((Int) -> Unit)? = { _ -> }

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LCARS) {
                PanelSpineContainer(
                    spine = PanelSpineStyle.LCARS_ELBOW,
                    accentColor = MaterialTheme.colorScheme.primary,
                ) { spineModifier ->
                    embeddedInsideParent = LocalEmbeddedInPanelSpine.current
                    reporterInsideParent = LocalPanelSpineHeaderHeightReporter.current
                    Box(modifier = spineModifier.testTag("parent_spine_content")) {
                        ThemedPopup(
                            onDismissRequest = {},
                            autoEmitOpen = false,
                        ) {
                            embeddedInsidePopup = LocalEmbeddedInPanelSpine.current
                            reporterInsidePopup = LocalPanelSpineHeaderHeightReporter.current
                            Box(modifier = Modifier.width(240.dp).testTag("popup_spine_host")) {
                                PanelSpineContainer(
                                    spine = PanelSpineStyle.LCARS_ELBOW,
                                    accentColor = MaterialTheme.colorScheme.primary,
                                ) { nestedModifier ->
                                    Text(
                                        text = "POPUP BODY",
                                        modifier = nestedModifier.testTag("popup_spine_body"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertEquals("Parent PanelSpineContainer must set LocalEmbeddedInPanelSpine = true", true, embeddedInsideParent)
        assertNotNull("Parent PanelSpineContainer must provide header height reporter", reporterInsideParent)
        assertEquals("ThemedPopup must reset LocalEmbeddedInPanelSpine to false", false, embeddedInsidePopup)
        assertNull("ThemedPopup must reset LocalPanelSpineHeaderHeightReporter to null", reporterInsidePopup)
        composeRule.onNode(
            hasTestTag(LCARS_PANEL_SPINE_TAG) and hasAnyAncestor(hasTestTag("popup_spine_host")),
            useUnmergedTree = true,
        ).assertIsDisplayed()
    }

    @Test
    fun desktopWindowGeometryPopoverRendersLcarsPanelSpineWithinBounds() {
        val palette = Palettes.ALL.first()
        val panelId = "lcars_geo"

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LCARS) {
                PanelSpineContainer(
                    spine = PanelSpineStyle.LCARS_ELBOW,
                    accentColor = MaterialTheme.colorScheme.primary,
                ) { spineModifier ->
                    Box(modifier = spineModifier) {
                        DesktopWindowGeometryPopover(
                            panelId = panelId,
                            windowTitle = "Chat",
                            rect = LpRect(xDp = 40, yDp = 40, widthDp = 360, heightDp = 280),
                            viewport = LpViewport(widthDp = 1280, heightDp = 800),
                            onFocus = {},
                            onRectChange = {},
                            onReset = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val popoverTag = "floater_geometry_popover_$panelId"
        val popoverBounds = composeRule.onNodeWithTag(popoverTag)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "LCARS geometry popover width must stay within 240..320dp, was ${popoverBounds.width}",
            popoverBounds.width in 240.dp..320.dp,
        )

        val spineBounds = composeRule.onNode(
            hasTestTag(LCARS_PANEL_SPINE_TAG) and hasAnyAncestor(hasTestTag(popoverTag)),
            useUnmergedTree = true,
        ).assertIsDisplayed().getUnclippedBoundsInRoot()
        assertTrue("LCARS geometry popover spine must have positive width", spineBounds.width > 0.dp)
        assertTrue("LCARS geometry popover spine must have positive height", spineBounds.height > 0.dp)

        val titleInteraction = composeRule.onNodeWithTag("floater_geometry_popover_title_$panelId")
            .assertIsDisplayed()
        val titleNode = titleInteraction.fetchSemanticsNode()
        val titleLayouts = mutableListOf<TextLayoutResult>()
        val gotLayout = titleNode.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(titleLayouts) == true
        assertTrue("Expected TextLayoutResult for geometry popover title", gotLayout && titleLayouts.isNotEmpty())
        assertEquals("LCARS geometry popover title must remain single-line", 1, titleLayouts.first().lineCount)
        assertFalse("LCARS geometry popover title must not be ellipsized", titleLayouts.first().isLineEllipsized(0))
        assertFalse("LCARS geometry popover title must not overflow height", titleLayouts.first().didOverflowHeight)

        val titleBounds = titleInteraction.getUnclippedBoundsInRoot()
        assertTrue(
            "LCARS geometry popover title must fit within popover bounds",
            titleBounds.right <= popoverBounds.right + 1.dp,
        )
        for (padTag in listOf("floater_move_pad_$panelId", "floater_resize_pad_$panelId")) {
            val padBounds = composeRule.onNodeWithTag(padTag).assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue(
                "$padTag must fit horizontally within LCARS geometry popover bounds",
                padBounds.left >= popoverBounds.left - 1.dp && padBounds.right <= popoverBounds.right + 1.dp,
            )
        }
    }
}
