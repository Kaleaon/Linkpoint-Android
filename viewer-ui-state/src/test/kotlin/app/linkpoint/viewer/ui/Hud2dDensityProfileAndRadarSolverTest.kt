package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LookResolver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Pure-JVM unit tests verifying that [WorldHudSlotLayout.computeDefaultClusterBounds] and
 * [collectSoundRadarHudObstacles] match live Compose density tokens across [DensityProfile.COMPACT],
 * [DensityProfile.STANDARD], and [DensityProfile.COMFORTABLE], and exclude hidden `ACTION_CLUSTER`
 * obstacles on compact-height viewports outside one-handed mode.
 */
class Hud2dDensityProfileAndRadarSolverTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun computeDefaultClusterBoundsMatchesLiveDensityTokensAcrossAllProfiles() {
        val viewportW = 800f
        val viewportH = 480f
        val extraPadH = 4f
        val extraPadTop = 2f
        val bottomClearance = 64f
        val clusterW = 120f
        val clusterH = 56f

        for (profile in DensityProfile.entries) {
            val tokens = LookResolver.densityTokensFor(profile)

            val topEssentials = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.TOP_ESSENTIALS,
                viewportWidthDp = viewportW,
                viewportHeightDp = viewportH,
                clusterWidthDp = 240f,
                clusterHeightDp = 48f,
                extraHudPadHDp = extraPadH,
                extraHudPadTopDp = extraPadTop,
                densityProfile = profile,
            )
            assertEquals(
                "TOP_ESSENTIALS start inset mismatch for $profile",
                tokens.textButtonHorizontalPadding.value + extraPadH,
                topEssentials.left,
                0.01f,
            )
            assertEquals(
                "TOP_ESSENTIALS top inset mismatch for $profile",
                tokens.menuItemVerticalPadding.value + extraPadTop,
                topEssentials.top,
                0.01f,
            )

            // Default thumbstickPlacement = LEFT: MOVEMENT_PAD at BottomStart, ACTION_CLUSTER at BottomEnd.
            val movementPad = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.MOVEMENT_PAD,
                viewportWidthDp = viewportW,
                viewportHeightDp = viewportH,
                clusterWidthDp = clusterW,
                clusterHeightDp = clusterH,
                thumbstickPlacement = ThumbstickPlacement.LEFT,
                hudBottomClearanceDp = bottomClearance,
                extraHudPadHDp = extraPadH,
                densityProfile = profile,
            )
            val expectedEdgePad = tokens.screenPadding.value + extraPadH
            assertEquals(
                "MOVEMENT_PAD start inset mismatch for $profile",
                expectedEdgePad,
                movementPad.left,
                0.01f,
            )
            assertEquals(
                "MOVEMENT_PAD bottom clearance mismatch for $profile",
                viewportH - bottomClearance,
                movementPad.bottom,
                0.01f,
            )

            val actionCluster = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.ACTION_CLUSTER,
                viewportWidthDp = viewportW,
                viewportHeightDp = viewportH,
                clusterWidthDp = clusterW,
                clusterHeightDp = clusterH,
                thumbstickPlacement = ThumbstickPlacement.LEFT,
                hudBottomClearanceDp = bottomClearance,
                extraHudPadHDp = extraPadH,
                densityProfile = profile,
            )
            assertEquals(
                "ACTION_CLUSTER end inset mismatch for $profile",
                viewportW - expectedEdgePad,
                actionCluster.right,
                0.01f,
            )
            assertEquals(
                "ACTION_CLUSTER bottom clearance mismatch for $profile",
                viewportH - bottomClearance,
                actionCluster.bottom,
                0.01f,
            )

            // Short viewport where bottom cluster hits topPad = densityTokens.cardPadding.
            val constrainedH = bottomClearance + tokens.cardPadding.value + 40f
            val clampedAction = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.ACTION_CLUSTER,
                viewportWidthDp = viewportW,
                viewportHeightDp = constrainedH,
                clusterWidthDp = clusterW,
                clusterHeightDp = 96f,
                thumbstickPlacement = ThumbstickPlacement.LEFT,
                hudBottomClearanceDp = bottomClearance,
                extraHudPadHDp = extraPadH,
                densityProfile = profile,
            )
            assertEquals(
                "ACTION_CLUSTER top clamp must match cardPadding for $profile",
                tokens.cardPadding.value,
                clampedAction.top,
                0.01f,
            )

            // RIGHT thumbstick swaps horizontal edges: MOVEMENT_PAD at BottomEnd, ACTION_CLUSTER at BottomStart.
            val swappedMovement = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.MOVEMENT_PAD,
                viewportWidthDp = viewportW,
                viewportHeightDp = viewportH,
                clusterWidthDp = clusterW,
                clusterHeightDp = clusterH,
                thumbstickPlacement = ThumbstickPlacement.RIGHT,
                hudBottomClearanceDp = bottomClearance,
                extraHudPadHDp = extraPadH,
                densityProfile = profile,
            )
            assertEquals(
                "Swapped MOVEMENT_PAD end inset mismatch for $profile",
                viewportW - expectedEdgePad,
                swappedMovement.right,
                0.01f,
            )
        }
    }

    @Test
    fun collectSoundRadarHudObstaclesThreadsDensityProfileToBottomClusters() {
        val viewportW = 800f
        val viewportH = 480f
        val bottomClearance = 64f
        val padSize = 110f to 110f
        val actionSize = 84f to 96f

        for (profile in DensityProfile.entries) {
            val tokens = LookResolver.densityTokensFor(profile)
            val obstacles = collectSoundRadarHudObstacles(
                viewportWidthDp = viewportW,
                viewportHeightDp = viewportH,
                thumbstickPlacement = ThumbstickPlacement.LEFT,
                movementPadVisible = true,
                movementPadSizeDp = padSize,
                actionClusterVisible = true,
                actionClusterSizeDp = actionSize,
                hudBottomClearanceDp = bottomClearance,
                densityProfile = profile,
            )
            val expectedPad = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.MOVEMENT_PAD,
                viewportWidthDp = viewportW,
                viewportHeightDp = viewportH,
                clusterWidthDp = padSize.first,
                clusterHeightDp = padSize.second,
                hudBottomClearanceDp = bottomClearance,
                densityProfile = profile,
            )
            val expectedAction = WorldHudSlotLayout.computeDefaultClusterBounds(
                clusterId = Hud2dClusterId.ACTION_CLUSTER,
                viewportWidthDp = viewportW,
                viewportHeightDp = viewportH,
                clusterWidthDp = actionSize.first,
                clusterHeightDp = actionSize.second,
                hudBottomClearanceDp = bottomClearance,
                densityProfile = profile,
            )
            assertTrue(
                "Expected MOVEMENT_PAD obstacle with ${tokens.screenPadding} edge padding for $profile: $obstacles",
                obstacles.contains(expectedPad),
            )
            assertTrue(
                "Expected ACTION_CLUSTER obstacle with ${tokens.screenPadding} edge padding for $profile: $obstacles",
                obstacles.contains(expectedAction),
            )
        }
    }

    @Test
    fun collectSoundRadarHudObstaclesOmitsHiddenActionClusterOutsideOneHandedMode() {
        val viewportW = 640f
        val viewportH = 160f
        val bottomClearance = 64f
        val actionSize = 84f to 56f

        val compactObstacles = collectSoundRadarHudObstacles(
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            movementPadVisible = true,
            movementPadSizeDp = 96f to 88f,
            actionClusterVisible = false,
            actionClusterSizeDp = actionSize,
            hudBottomClearanceDp = bottomClearance,
            densityProfile = DensityProfile.COMPACT,
        )
        val expectedAction = WorldHudSlotLayout.computeDefaultClusterBounds(
            clusterId = Hud2dClusterId.ACTION_CLUSTER,
            viewportWidthDp = viewportW,
            viewportHeightDp = viewportH,
            clusterWidthDp = actionSize.first,
            clusterHeightDp = actionSize.second,
            hudBottomClearanceDp = bottomClearance,
            densityProfile = DensityProfile.COMPACT,
        )
        assertFalse(
            "Hidden ACTION_CLUSTER must be omitted from Sound Radar obstacles on compact-height viewports",
            compactObstacles.contains(expectedAction),
        )

        // One-handed mode still includes ACTION_CLUSTER when actionClusterVisible = true.
        val oneHandedActionRect = HudRect(left = 260f, top = 80f, right = 344f, bottom = 136f)
        val oneHandedGeometry = WorldHudOneHandedLayoutGeometry(
            effectiveMode = OneHandedHudMode.RIGHT_THUMB,
            movementPadBounds = HudRect(left = 240f, top = 140f, right = 344f, bottom = 228f),
            actionClusterBounds = oneHandedActionRect,
            utilityRailBounds = HudRect(left = 8f, top = 8f, right = 56f, bottom = 120f),
            bannerBounds = null,
            chatBarBounds = null,
            outerStackWidthDp = 120f,
            thumbDockTopY = 80f,
        )
        val oneHandedObstacles = collectSoundRadarHudObstacles(
            viewportWidthDp = 360f,
            viewportHeightDp = 300f,
            effectiveOneHandedMode = OneHandedHudMode.RIGHT_THUMB,
            movementPadVisible = true,
            actionClusterVisible = true,
            oneHandedGeometry = oneHandedGeometry,
        )
        assertTrue(
            "One-handed mode must still include ACTION_CLUSTER obstacle bounds",
            oneHandedObstacles.contains(oneHandedActionRect),
        )
    }
}
