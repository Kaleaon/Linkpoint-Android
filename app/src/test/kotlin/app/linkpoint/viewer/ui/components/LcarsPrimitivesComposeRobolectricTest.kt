package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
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
}
