package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LcarsPrimitivesComposeRobolectricTest {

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
                    modifier = Modifier
                        .width(360.dp)
                        .testTag("lcars_compact_elbow_47"),
                ) {
                    Text("CHAT")
                }
            }
        }

        val node = composeRule.onNodeWithText("LCARS-47").fetchSemanticsNode()
        val results = mutableListOf<TextLayoutResult>()
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertTrue("Expected GetTextLayoutResult semantics action on LCARS-47", action != null)
        assertTrue("Expected TextLayoutResult to populate", action!!.invoke(results))
        assertTrue("Expected at least one TextLayoutResult", results.isNotEmpty())
        val layout = results.first()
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
    }

    @Test
    fun lcarsElbowHeaderFitsLcars47WithoutVisualOverflowAndPreservesUnlabeledWidth() {
        val palette = Palettes.ALL.first()
        val lcarsLayout = LayoutPacks.LCARS
        var expectedCompactSpineWidth = 0.dp
        var expectedOverhang = 0.dp
        var expectedGap = 0.dp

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

        val labelNode = composeRule.onNodeWithText("LCARS-47").fetchSemanticsNode()
        val getTextLayoutAction = labelNode.config
            .getOrNull(SemanticsActions.GetTextLayoutResult)
            ?.action
        assertTrue("LCARS-47 node must expose GetTextLayoutResult", getTextLayoutAction != null)
        val results = mutableListOf<TextLayoutResult>()
        val populated = getTextLayoutAction!!.invoke(results)
        assertTrue("LCARS-47 text layout result must populate", populated && results.isNotEmpty())
        assertTrue(
            "LCARS-47 must render with zero visual overflow (didOverflowWidth=${results.first().didOverflowWidth})",
            !results.first().hasVisualOverflow,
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
}
