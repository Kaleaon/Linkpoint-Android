package app.linkpoint.viewer.ui

import app.linkpoint.viewer.audio.SoundRadarMode
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudClusterVisibilitySettings
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.HudToolbarActionIds
import app.linkpoint.viewer.data.HudToolbarDisplayMode
import app.linkpoint.viewer.data.HudToolbarDockEdge
import app.linkpoint.viewer.data.HudToolbarLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.ThumbstickPlacement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.min

/**
 * Pure JVM unit tests for [computeHudOverlayPreviewBlocks] and [isPreviewClusterVisible],
 * verifying that Settings preview block geometry mirrors live 2D HUD orientation profiles,
 * custom grid positions, cluster visibility, handedness mirroring, one-handed stacking rules,
 * and safe-area clamping.
 */
class HudOverlayLayoutPreviewGeometryTest {

    private val canvasWidthPx = 600f
    private val canvasHeightPx = 208f
    private val density = 2f

    @Test
    fun nullVisibilityRendersAllViewportEligibleClustersInsideSafeArea() {
        val phoneBlocks = computeHudOverlayPreviewBlocks(
            settings = HudOverlayLayoutSettings.DEFAULT,
            visibility = null,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
        )

        val expectedPhoneIds = Hud2dClusterId.entries.filterNot { it == Hud2dClusterId.DESKTOP_CAMERA_HUD }.toSet()
        assertEquals(expectedPhoneIds.size, phoneBlocks.size)
        assertEquals(expectedPhoneIds, phoneBlocks.map { it.clusterId }.toSet())
        assertTrue(phoneBlocks.first { it.clusterId == Hud2dClusterId.MOVEMENT_PAD }.isCircular)
        assertFalse(phoneBlocks.first { it.clusterId == Hud2dClusterId.ACTION_CLUSTER }.isCircular)

        val desktopBlocks = computeHudOverlayPreviewBlocks(
            settings = HudOverlayLayoutSettings.DEFAULT,
            visibility = null,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.LANDSCAPE,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
        )
        assertEquals(Hud2dClusterId.entries.size, desktopBlocks.size)
        assertEquals(Hud2dClusterId.entries.toSet(), desktopBlocks.map { it.clusterId }.toSet())
    }

    @Test
    fun rightThumbstickPlacementMirrorsMovementPadAndActionCluster() {
        val leftBlocks = computeHudOverlayPreviewBlocks(
            settings = HudOverlayLayoutSettings.DEFAULT,
            visibility = null,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
        ).associateBy { it.clusterId }

        val rightBlocks = computeHudOverlayPreviewBlocks(
            settings = HudOverlayLayoutSettings.DEFAULT,
            visibility = null,
            thumbstickPlacement = ThumbstickPlacement.RIGHT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
        ).associateBy { it.clusterId }

        val leftMove = leftBlocks.getValue(Hud2dClusterId.MOVEMENT_PAD)
        val leftAction = leftBlocks.getValue(Hud2dClusterId.ACTION_CLUSTER)
        val rightMove = rightBlocks.getValue(Hud2dClusterId.MOVEMENT_PAD)
        val rightAction = rightBlocks.getValue(Hud2dClusterId.ACTION_CLUSTER)

        assertTrue("LEFT placement puts Movement Pad left of Action Cluster", leftMove.left < leftAction.left)
        assertTrue("RIGHT placement mirrors Movement Pad right of Action Cluster", rightMove.left > rightAction.left)
        assertTrue("RIGHT placement moves Movement Pad right of LEFT placement", rightMove.left > leftMove.left)
        assertTrue("RIGHT placement moves Action Cluster left of LEFT placement", rightAction.left < leftAction.left)
    }

    @Test
    fun visibilitySkipsHiddenClusters() {
        val defaultVisibilityBlocks = computeHudOverlayPreviewBlocks(
            settings = HudOverlayLayoutSettings.DEFAULT,
            visibility = HudClusterVisibilitySettings.DEFAULT,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
        )

        val defaultIds = defaultVisibilityBlocks.map { it.clusterId }.toSet()
        assertEquals(
            setOf(
                Hud2dClusterId.TOP_ESSENTIALS,
                Hud2dClusterId.MOVEMENT_PAD,
                Hud2dClusterId.ACTION_CLUSTER,
                Hud2dClusterId.CHAT_BAR,
                Hud2dClusterId.MACRO_STRIP,
                Hud2dClusterId.HOP_ITINERARY,
            ),
            defaultIds,
        )

        val desktopDefaultBlocks = computeHudOverlayPreviewBlocks(
            settings = HudOverlayLayoutSettings.DEFAULT,
            visibility = HudClusterVisibilitySettings.DEFAULT,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.LANDSCAPE,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
        )
        assertTrue(
            "Desktop viewport must include DESKTOP_CAMERA_HUD when showDesktopCameraHud is enabled",
            desktopDefaultBlocks.any { it.clusterId == Hud2dClusterId.DESKTOP_CAMERA_HUD },
        )

        val customVisibility = HudClusterVisibilitySettings.DEFAULT.copy(
            showTopEssentialsBar = false,
            showBottomChatBar = false,
            showMiniMap = true,
            performanceMonitorEnabled = true,
            showDesktopCameraHud = false,
            showMacroStrip = false,
            showHopItinerary = false,
            showVoiceCaptions = true,
        )
        val customBlocks = computeHudOverlayPreviewBlocks(
            settings = HudOverlayLayoutSettings.DEFAULT,
            visibility = customVisibility,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
        )
        assertEquals(
            setOf(
                Hud2dClusterId.MOVEMENT_PAD,
                Hud2dClusterId.ACTION_CLUSTER,
                Hud2dClusterId.MINIMAP,
                Hud2dClusterId.PERF_LAG,
                Hud2dClusterId.VOICE_CAPTIONS,
            ),
            customBlocks.map { it.clusterId }.toSet(),
        )
    }

    @Test
    fun customPortraitAndLandscapePositionsAreScopedByPreviewOrientation() {
        val settings = HudOverlayLayoutSettings.DEFAULT
            .withClusterPosition(
                Hud2dClusterId.MINIMAP,
                Hud2dClusterPosition(0f, 1f),
                Hud2dLayoutOrientation.PORTRAIT,
            )
            .withClusterPosition(
                Hud2dClusterId.MINIMAP,
                Hud2dClusterPosition(0.5f, 0f),
                Hud2dLayoutOrientation.LANDSCAPE,
            )

        val portraitMinimap = computeHudOverlayPreviewBlocks(
            settings = settings,
            visibility = null,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
        ).first { it.clusterId == Hud2dClusterId.MINIMAP }

        val landscapeMinimap = computeHudOverlayPreviewBlocks(
            settings = settings,
            visibility = null,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.LANDSCAPE,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
        ).first { it.clusterId == Hud2dClusterId.MINIMAP }

        val portraitSafe = computeHudOverlayPreviewSafeArea(
            settings = settings,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
        )
        val landscapeSafe = computeHudOverlayPreviewSafeArea(
            settings = settings,
            orientation = Hud2dLayoutOrientation.LANDSCAPE,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
        )

        assertTrue(
            "Portrait custom position (0, 1) must sit near bottom-left of portrait safe area (${portraitMinimap.left}, ${portraitMinimap.top})",
            portraitMinimap.left <= portraitSafe.left + portraitSafe.width * 0.2f &&
                portraitMinimap.bottom >= portraitSafe.top + portraitSafe.height * 0.8f,
        )
        assertTrue(
            "Landscape custom position (0.5, 0) must sit near top-center of landscape safe area (${landscapeMinimap.left}, ${landscapeMinimap.top})",
            landscapeMinimap.left > landscapeSafe.left + landscapeSafe.width * 0.2f &&
                landscapeMinimap.top <= landscapeSafe.top + landscapeSafe.height * 0.2f,
        )
    }

    @Test
    fun oneHandedStackingOverridesCustomPortraitPositionsWhileLandscapeKeepsCustomPositions() {
        val defaultPortraitBlocks = computeHudOverlayPreviewBlocks(
            settings = HudOverlayLayoutSettings.DEFAULT,
            visibility = null,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
        ).associateBy { it.clusterId }

        val oneHandedRight = HudOverlayLayoutSettings.DEFAULT.withOneHandedMode(OneHandedHudMode.RIGHT_THUMB)

        val portraitBlocks = computeHudOverlayPreviewBlocks(
            settings = oneHandedRight,
            visibility = null,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
        ).associateBy { it.clusterId }

        val portraitSafe = computeHudOverlayPreviewSafeArea(
            settings = oneHandedRight,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
        )
        val portraitMove = portraitBlocks.getValue(Hud2dClusterId.MOVEMENT_PAD)
        val portraitAction = portraitBlocks.getValue(Hud2dClusterId.ACTION_CLUSTER)
        val portraitTopEssentials = portraitBlocks.getValue(Hud2dClusterId.TOP_ESSENTIALS)
        assertTrue(
            "One-handed RIGHT_THUMB in portrait stacks Action Cluster above Movement Pad on right edge",
            portraitMove.right >= portraitSafe.left + portraitSafe.width * 0.8f &&
                portraitAction.right >= portraitSafe.left + portraitSafe.width * 0.8f &&
                portraitAction.bottom <= portraitMove.top,
        )
        assertTrue(
            "One-handed RIGHT_THUMB in portrait relocates TOP_ESSENTIALS inward of thumb stack as vertical utility rail",
            portraitTopEssentials.height > portraitTopEssentials.width &&
                portraitTopEssentials.right <= minOf(portraitMove.left, portraitAction.left) &&
                portraitTopEssentials.bottom > portraitSafe.top + portraitSafe.height * 0.5f,
        )

        val portraitAndLandscapeWithCustom = oneHandedRight
            .withClusterPosition(
                Hud2dClusterId.MOVEMENT_PAD,
                Hud2dClusterPosition(0f, 0f),
                Hud2dLayoutOrientation.PORTRAIT,
            )
            .withClusterPosition(
                Hud2dClusterId.MINIMAP,
                Hud2dClusterPosition(0f, 1f),
                Hud2dLayoutOrientation.PORTRAIT,
            )
            .withClusterPosition(
                Hud2dClusterId.TOP_ESSENTIALS,
                Hud2dClusterPosition(0f, 0f),
                Hud2dLayoutOrientation.PORTRAIT,
            )
            .withClusterPosition(
                Hud2dClusterId.MINIMAP,
                Hud2dClusterPosition(0.5f, 0f),
                Hud2dLayoutOrientation.LANDSCAPE,
            )
            .withClusterPosition(
                Hud2dClusterId.MOVEMENT_PAD,
                Hud2dClusterPosition(0f, 0f),
                Hud2dLayoutOrientation.LANDSCAPE,
            )

        val customPortraitBlocks = computeHudOverlayPreviewBlocks(
            settings = portraitAndLandscapeWithCustom,
            visibility = null,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
        ).associateBy { it.clusterId }
        val customPortraitMove = customPortraitBlocks.getValue(Hud2dClusterId.MOVEMENT_PAD)
        val customPortraitAction = customPortraitBlocks.getValue(Hud2dClusterId.ACTION_CLUSTER)
        val customPortraitMinimap = customPortraitBlocks.getValue(Hud2dClusterId.MINIMAP)
        val customPortraitTop = customPortraitBlocks.getValue(Hud2dClusterId.TOP_ESSENTIALS)
        assertEquals(
            "Portrait one-handed mode must override saved custom MOVEMENT_PAD position",
            portraitMove,
            customPortraitMove,
        )
        assertEquals(
            "Portrait one-handed mode must keep stacked ACTION_CLUSTER position",
            portraitAction,
            customPortraitAction,
        )
        assertEquals(
            "Portrait one-handed mode must relocate TOP_ESSENTIALS to utility rail even with custom position",
            portraitTopEssentials,
            customPortraitTop,
        )
        assertEquals(
            "Non-stacked clusters must fall back to default positions while portrait one-handed mode is active",
            defaultPortraitBlocks.getValue(Hud2dClusterId.MINIMAP),
            customPortraitMinimap,
        )

        val leftThumbPortraitBlocks = computeHudOverlayPreviewBlocks(
            settings = portraitAndLandscapeWithCustom.withOneHandedMode(OneHandedHudMode.LEFT_THUMB),
            visibility = null,
            thumbstickPlacement = ThumbstickPlacement.RIGHT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
        ).associateBy { it.clusterId }
        val leftMove = leftThumbPortraitBlocks.getValue(Hud2dClusterId.MOVEMENT_PAD)
        val leftAction = leftThumbPortraitBlocks.getValue(Hud2dClusterId.ACTION_CLUSTER)
        val leftTop = leftThumbPortraitBlocks.getValue(Hud2dClusterId.TOP_ESSENTIALS)
        assertTrue(
            "One-handed LEFT_THUMB stacks Action Cluster above Movement Pad on left edge",
            leftMove.left <= portraitSafe.left + portraitSafe.width * 0.2f &&
                leftAction.left <= portraitSafe.left + portraitSafe.width * 0.2f &&
                leftAction.bottom <= leftMove.top,
        )
        assertTrue(
            "One-handed LEFT_THUMB relocates TOP_ESSENTIALS inward (right) of the left thumb stack",
            leftTop.height > leftTop.width &&
                leftTop.left >= maxOf(leftMove.right, leftAction.right) &&
                leftTop.bottom > portraitSafe.top + portraitSafe.height * 0.5f,
        )

        val restoredPortraitBlocks = computeHudOverlayPreviewBlocks(
            settings = portraitAndLandscapeWithCustom.withOneHandedMode(OneHandedHudMode.OFF),
            visibility = null,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
        ).associateBy { it.clusterId }
        val restoredMove = restoredPortraitBlocks.getValue(Hud2dClusterId.MOVEMENT_PAD)
        val restoredMinimap = restoredPortraitBlocks.getValue(Hud2dClusterId.MINIMAP)
        assertTrue(
            "Turning one-handed mode off must restore saved portrait custom MOVEMENT_PAD position ($restoredMove vs oneHanded=$portraitMove, default=${defaultPortraitBlocks.getValue(Hud2dClusterId.MOVEMENT_PAD)})",
            restoredMove != portraitMove &&
                restoredMove != defaultPortraitBlocks.getValue(Hud2dClusterId.MOVEMENT_PAD),
        )
        assertTrue(
            "Turning one-handed mode off must restore saved portrait custom MINIMAP position",
            restoredMinimap.left <= portraitSafe.left + portraitSafe.width * 0.2f &&
                restoredMinimap.bottom >= portraitSafe.top + portraitSafe.height * 0.8f,
        )

        val landscapeSafe = computeHudOverlayPreviewSafeArea(
            settings = portraitAndLandscapeWithCustom,
            orientation = Hud2dLayoutOrientation.LANDSCAPE,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
        )
        val landscapeBlocks = computeHudOverlayPreviewBlocks(
            settings = portraitAndLandscapeWithCustom,
            visibility = null,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.LANDSCAPE,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
        ).associateBy { it.clusterId }
        val landscapeMove = landscapeBlocks.getValue(Hud2dClusterId.MOVEMENT_PAD)
        val landscapeAction = landscapeBlocks.getValue(Hud2dClusterId.ACTION_CLUSTER)
        val landscapeMinimap = landscapeBlocks.getValue(Hud2dClusterId.MINIMAP)
        assertTrue(
            "Landscape must ignore one-handed portrait stacking and keep saved landscape MOVEMENT_PAD custom position ($landscapeMove)",
            landscapeMove.left <= landscapeSafe.left + landscapeSafe.width * 0.25f &&
                landscapeMove.top <= landscapeSafe.top + landscapeSafe.height * 0.45f &&
                landscapeMove.left < landscapeAction.left,
        )
        assertTrue(
            "Landscape must keep saved landscape MINIMAP custom position while one-handed mode is active",
            landscapeMinimap.left >= landscapeSafe.left + landscapeSafe.width * 0.25f &&
                landscapeMinimap.top <= landscapeSafe.top + landscapeSafe.height * 0.2f,
        )
    }

    @Test
    fun oneHandedPortraitBlocksStayClampedInsideSafeAreaAtMaxScaleAndMaxPadding() {
        for (mode in listOf(OneHandedHudMode.LEFT_THUMB, OneHandedHudMode.RIGHT_THUMB)) {
            val extremeSettings = HudOverlayLayoutSettings(
                globalScale = HudOverlayLayoutSettings.MAX_GLOBAL_SCALE,
                horizontalPadding = HudOverlayLayoutSettings.MAX_PADDING,
                topPadding = HudOverlayLayoutSettings.MAX_PADDING,
                bottomPadding = HudOverlayLayoutSettings.MAX_PADDING,
                topEssentialsScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
                movementPadScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
                actionClusterScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
                chatBarScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
                minimapScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
                perfOverlayScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
                desktopCameraHudScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
                macroStripScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
                voiceCaptionsScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
                hopItineraryScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
                oneHandedMode = mode,
                clusterPositions = mapOf(
                    Hud2dClusterId.TOP_ESSENTIALS to Hud2dClusterPosition(0f, 0f),
                    Hud2dClusterId.MOVEMENT_PAD to Hud2dClusterPosition(0f, 0f),
                ),
            ).normalized()

            val safeArea = computeHudOverlayPreviewSafeArea(
                settings = extremeSettings,
                orientation = Hud2dLayoutOrientation.PORTRAIT,
                canvasWidthPx = canvasWidthPx,
                canvasHeightPx = canvasHeightPx,
            )

            val blocks = computeHudOverlayPreviewBlocks(
                settings = extremeSettings,
                visibility = null,
                thumbstickPlacement = ThumbstickPlacement.LEFT,
                orientation = Hud2dLayoutOrientation.PORTRAIT,
                canvasWidthPx = canvasWidthPx,
                canvasHeightPx = canvasHeightPx,
                density = density,
            )

            assertEquals(Hud2dClusterId.entries.size - 1, blocks.size)
            for (block in blocks) {
                assertTrue("$mode ${block.clusterId} left ${block.left} must be >= ${safeArea.left}", block.left >= safeArea.left - 1e-3f)
                assertTrue("$mode ${block.clusterId} top ${block.top} must be >= ${safeArea.top}", block.top >= safeArea.top - 1e-3f)
                assertTrue("$mode ${block.clusterId} right ${block.right} must be <= ${safeArea.right}", block.right <= safeArea.right + 1e-3f)
                assertTrue("$mode ${block.clusterId} bottom ${block.bottom} must be <= ${safeArea.bottom}", block.bottom <= safeArea.bottom + 1e-3f)
            }
        }
    }

    @Test
    fun blocksStayClampedInsideSafeAreaAtMaxScaleAndMaxPadding() {
        val extremeSettings = HudOverlayLayoutSettings(
            globalScale = HudOverlayLayoutSettings.MAX_GLOBAL_SCALE,
            horizontalPadding = HudOverlayLayoutSettings.MAX_PADDING,
            topPadding = HudOverlayLayoutSettings.MAX_PADDING,
            bottomPadding = HudOverlayLayoutSettings.MAX_PADDING,
            topEssentialsScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
            movementPadScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
            actionClusterScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
            chatBarScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
            minimapScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
            perfOverlayScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
            desktopCameraHudScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
            macroStripScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
            voiceCaptionsScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
            hopItineraryScale = HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
            clusterPositions = mapOf(
                Hud2dClusterId.TOP_ESSENTIALS to Hud2dClusterPosition(0f, 0f),
                Hud2dClusterId.PERF_LAG to Hud2dClusterPosition(1f, 0f),
                Hud2dClusterId.MINIMAP to Hud2dClusterPosition(1f, 1f),
                Hud2dClusterId.CHAT_BAR to Hud2dClusterPosition(0.5f, 1f),
                Hud2dClusterId.MOVEMENT_PAD to Hud2dClusterPosition(0f, 1f),
                Hud2dClusterId.ACTION_CLUSTER to Hud2dClusterPosition(1f, 0.5f),
                Hud2dClusterId.DESKTOP_CAMERA_HUD to Hud2dClusterPosition(0f, 0.5f),
                Hud2dClusterId.MACRO_STRIP to Hud2dClusterPosition(0.5f, 0f),
                Hud2dClusterId.VOICE_CAPTIONS to Hud2dClusterPosition(0.5f, 0.5f),
                Hud2dClusterId.HOP_ITINERARY to Hud2dClusterPosition(1f, 0.25f),
            ),
        ).normalized()

        val safeArea = computeHudOverlayPreviewSafeArea(
            settings = extremeSettings,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
        )

        val blocks = computeHudOverlayPreviewBlocks(
            settings = extremeSettings,
            visibility = null,
            thumbstickPlacement = ThumbstickPlacement.RIGHT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
        )

        assertEquals(Hud2dClusterId.entries.size - 1, blocks.size)
        for (block in blocks) {
            assertTrue("${block.clusterId} left ${block.left} must be >= ${safeArea.left}", block.left >= safeArea.left - 1e-3f)
            assertTrue("${block.clusterId} top ${block.top} must be >= ${safeArea.top}", block.top >= safeArea.top - 1e-3f)
            assertTrue("${block.clusterId} right ${block.right} must be <= ${safeArea.right}", block.right <= safeArea.right + 1e-3f)
            assertTrue("${block.clusterId} bottom ${block.bottom} must be <= ${safeArea.bottom}", block.bottom <= safeArea.bottom + 1e-3f)
        }
    }

    @Test
    fun safeAreaMatchesLiveCompute2dSafeAreaProjectionAcrossOrientationsAndMaxPadding() {
        val maxPaddingSettings = HudOverlayLayoutSettings(
            horizontalPadding = HudOverlayLayoutSettings.MAX_PADDING,
            topPadding = HudOverlayLayoutSettings.MAX_PADDING,
            bottomPadding = HudOverlayLayoutSettings.MAX_PADDING,
        ).normalized()

        // Portrait phone (360x780dp) with swapped landscape input verifies orientation swapping too.
        val portraitSafeArea = computeHudOverlayPreviewSafeArea(
            settings = maxPaddingSettings,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            viewportWidthDp = 780f,
            viewportHeightDp = 360f,
        )
        val livePortraitDp = WorldHudSlotLayout.compute2dSafeArea(
            viewportWidthDp = 360f,
            viewportHeightDp = 780f,
            layoutSettings = maxPaddingSettings,
        )
        val portraitScale = minOf(canvasWidthPx / 360f, canvasHeightPx / 780f)
        val portraitFrameLeft = (canvasWidthPx - 360f * portraitScale) * 0.5f
        val portraitFrameTop = (canvasHeightPx - 780f * portraitScale) * 0.5f
        assertEquals(360f, portraitSafeArea.viewportWidthDp, 1e-3f)
        assertEquals(780f, portraitSafeArea.viewportHeightDp, 1e-3f)
        assertEquals(portraitScale, portraitSafeArea.scale, 1e-4f)
        assertEquals(portraitFrameLeft + livePortraitDp.left * portraitScale, portraitSafeArea.left, 1e-3f)
        assertEquals(portraitFrameTop + livePortraitDp.top * portraitScale, portraitSafeArea.top, 1e-3f)
        assertEquals(portraitFrameLeft + livePortraitDp.right * portraitScale, portraitSafeArea.right, 1e-3f)
        assertEquals(portraitFrameTop + livePortraitDp.bottom * portraitScale, portraitSafeArea.bottom, 1e-3f)
        // Live inset is 32dp / 360dp = 8.89% of the projected frame width, not 30%.
        assertTrue(
            "Projected left inset (${portraitSafeArea.left - portraitSafeArea.frameLeft}) must match 32dp/360dp of frame width",
            (portraitSafeArea.left - portraitSafeArea.frameLeft) < portraitSafeArea.frameWidth * 0.12f,
        )

        val landscapeSafeArea = computeHudOverlayPreviewSafeArea(
            settings = maxPaddingSettings,
            orientation = Hud2dLayoutOrientation.LANDSCAPE,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            viewportWidthDp = 360f,
            viewportHeightDp = 780f,
        )
        val liveLandscapeDp = WorldHudSlotLayout.compute2dSafeArea(
            viewportWidthDp = 780f,
            viewportHeightDp = 360f,
            layoutSettings = maxPaddingSettings,
        )
        val landscapeScale = minOf(canvasWidthPx / 780f, canvasHeightPx / 360f)
        val landscapeFrameLeft = (canvasWidthPx - 780f * landscapeScale) * 0.5f
        val landscapeFrameTop = (canvasHeightPx - 360f * landscapeScale) * 0.5f
        assertEquals(780f, landscapeSafeArea.viewportWidthDp, 1e-3f)
        assertEquals(360f, landscapeSafeArea.viewportHeightDp, 1e-3f)
        assertEquals(landscapeScale, landscapeSafeArea.scale, 1e-4f)
        assertEquals(landscapeFrameLeft + liveLandscapeDp.left * landscapeScale, landscapeSafeArea.left, 1e-3f)
        assertEquals(landscapeFrameTop + liveLandscapeDp.top * landscapeScale, landscapeSafeArea.top, 1e-3f)
        assertEquals(landscapeFrameLeft + liveLandscapeDp.right * landscapeScale, landscapeSafeArea.right, 1e-3f)
        assertEquals(landscapeFrameTop + liveLandscapeDp.bottom * landscapeScale, landscapeSafeArea.bottom, 1e-3f)
    }

    @Test
    fun collidingCustomClustersAreDeflectedBySolve2dClusterLayout() {
        val collidingSettings = HudOverlayLayoutSettings.DEFAULT
            .withClusterPosition(Hud2dClusterId.TOP_ESSENTIALS, Hud2dClusterPosition(0f, 0f), Hud2dLayoutOrientation.PORTRAIT)
            .withClusterPosition(Hud2dClusterId.MINIMAP, Hud2dClusterPosition(0f, 0f), Hud2dLayoutOrientation.PORTRAIT)

        val visibility = HudClusterVisibilitySettings.DEFAULT.copy(
            showTopEssentialsBar = true,
            showMiniMap = true,
            showMovementPad = false,
            showActionCluster = false,
            showBottomChatBar = false,
            showMacroStrip = false,
            showHopItinerary = false,
        )

        val blocks = computeHudOverlayPreviewBlocks(
            settings = collidingSettings,
            visibility = visibility,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
        ).associateBy { it.clusterId }

        val topBar = blocks.getValue(Hud2dClusterId.TOP_ESSENTIALS)
        val minimap = blocks.getValue(Hud2dClusterId.MINIMAP)
        val overlapW = max(0f, min(topBar.right, minimap.right) - max(topBar.left, minimap.left))
        val overlapH = max(0f, min(topBar.bottom, minimap.bottom) - max(topBar.top, minimap.top))
        assertEquals("Colliding custom clusters must have zero overlap area", 0f, overlapW * overlapH, 1e-3f)
    }

    @Test
    fun desktopCameraHudIsGatedByIsDesktopHudViewport() {
        val enabledVisibility = HudClusterVisibilitySettings.DEFAULT.copy(showDesktopCameraHud = true)
        val disabledVisibility = HudClusterVisibilitySettings.DEFAULT.copy(showDesktopCameraHud = false)

        // Phone portrait (360x780dp) and phone landscape (780x360dp) must hide DESKTOP_CAMERA_HUD.
        assertFalse(isPreviewClusterVisible(Hud2dClusterId.DESKTOP_CAMERA_HUD, enabledVisibility, isDesktopViewport = false))
        assertTrue(isPreviewClusterVisible(Hud2dClusterId.DESKTOP_CAMERA_HUD, enabledVisibility, isDesktopViewport = true))
        assertFalse(isPreviewClusterVisible(Hud2dClusterId.DESKTOP_CAMERA_HUD, disabledVisibility, isDesktopViewport = true))

        val phoneLandscapeBlocks = computeHudOverlayPreviewBlocks(
            settings = HudOverlayLayoutSettings.DEFAULT,
            visibility = enabledVisibility,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.LANDSCAPE,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
            viewportWidthDp = 360f,
            viewportHeightDp = 780f,
        )
        assertFalse(
            "Phone landscape (780x360dp) must not render DESKTOP_CAMERA_HUD",
            phoneLandscapeBlocks.any { it.clusterId == Hud2dClusterId.DESKTOP_CAMERA_HUD },
        )

        val desktopLandscapeBlocks = computeHudOverlayPreviewBlocks(
            settings = HudOverlayLayoutSettings.DEFAULT,
            visibility = enabledVisibility,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.LANDSCAPE,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
        )
        assertTrue(
            "Desktop landscape (1024x768dp) must render DESKTOP_CAMERA_HUD when enabled",
            desktopLandscapeBlocks.any { it.clusterId == Hud2dClusterId.DESKTOP_CAMERA_HUD },
        )

        val desktopDisabledBlocks = computeHudOverlayPreviewBlocks(
            settings = HudOverlayLayoutSettings.DEFAULT,
            visibility = disabledVisibility,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.LANDSCAPE,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
        )
        assertFalse(
            "Desktop landscape must hide DESKTOP_CAMERA_HUD when showDesktopCameraHud is false",
            desktopDisabledBlocks.any { it.clusterId == Hud2dClusterId.DESKTOP_CAMERA_HUD },
        )
    }

    @Test
    fun nonClusterOverlayIndicatorsReflectSoundRadarAndInlineCamGfx() {
        val radarOnVisibility = HudClusterVisibilitySettings.DEFAULT.copy(
            soundRadarMode = SoundRadarMode.ALWAYS_ON,
            showInlineCamGfxOverlay = true,
        )
        val indicators = computeHudOverlayPreviewIndicators(
            settings = HudOverlayLayoutSettings.DEFAULT,
            visibility = radarOnVisibility,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
        )
        val kinds = indicators.map { it.kind }.toSet()
        assertEquals(
            setOf(
                HudOverlayPreviewIndicatorKind.SOUND_RADAR,
                HudOverlayPreviewIndicatorKind.INLINE_CAM_GFX,
            ),
            kinds,
        )
        val radar = indicators.first { it.kind == HudOverlayPreviewIndicatorKind.SOUND_RADAR }
        assertTrue("Sound Radar indicator must be circular", radar.isCircular)
        assertEquals(radar.width, radar.height, 1e-3f)

        val safeArea = computeHudOverlayPreviewSafeArea(
            settings = HudOverlayLayoutSettings.DEFAULT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
        )
        for (indicator in indicators) {
            assertTrue(indicator.left >= safeArea.left - 1e-3f)
            assertTrue(indicator.top >= safeArea.top - 1e-3f)
            assertTrue(indicator.right <= safeArea.right + 1e-3f)
            assertTrue(indicator.bottom <= safeArea.bottom + 1e-3f)
        }

        // Disabling both Sound Radar and Inline CAM/GFX returns an empty indicator list
        // without affecting previewBlocks.
        val bothOffVisibility = radarOnVisibility.copy(
            soundRadarMode = SoundRadarMode.OFF,
            showInlineCamGfxOverlay = false,
        )
        val radarOffIndicators = computeHudOverlayPreviewIndicators(
            settings = HudOverlayLayoutSettings.DEFAULT,
            visibility = bothOffVisibility,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
        )
        assertTrue("Disabling both Sound Radar and Inline CAM/GFX must emit no indicators", radarOffIndicators.isEmpty())
        val blocksWithIndicatorsOff = computeHudOverlayPreviewBlocks(
            settings = HudOverlayLayoutSettings.DEFAULT,
            visibility = bothOffVisibility,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
        )
        assertTrue("Disabling non-cluster indicators must not clear cluster preview blocks", blocksWithIndicatorsOff.isNotEmpty())

        // Portrait one-handed mode suppresses Inline CAM/GFX while keeping Sound Radar.
        val oneHandedIndicators = computeHudOverlayPreviewIndicators(
            settings = HudOverlayLayoutSettings.DEFAULT.withOneHandedMode(OneHandedHudMode.RIGHT_THUMB),
            visibility = radarOnVisibility,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
        )
        assertEquals(
            setOf(HudOverlayPreviewIndicatorKind.SOUND_RADAR),
            oneHandedIndicators.map { it.kind }.toSet(),
        )
    }

    @Test
    fun nonFiniteOrZeroCanvasDimensionsReturnEmptyListsSafely() {
        val invalidSizes = listOf(0f to 200f, 600f to 0f, -10f to 200f, Float.NaN to 200f, 600f to Float.POSITIVE_INFINITY)
        for ((w, h) in invalidSizes) {
            assertTrue(
                computeHudOverlayPreviewBlocks(
                    settings = HudOverlayLayoutSettings.DEFAULT,
                    visibility = HudClusterVisibilitySettings.DEFAULT,
                    thumbstickPlacement = ThumbstickPlacement.LEFT,
                    orientation = Hud2dLayoutOrientation.PORTRAIT,
                    canvasWidthPx = w,
                    canvasHeightPx = h,
                    density = density,
                ).isEmpty(),
            )
            assertTrue(
                computeHudOverlayPreviewIndicators(
                    settings = HudOverlayLayoutSettings.DEFAULT,
                    visibility = HudClusterVisibilitySettings.DEFAULT,
                    orientation = Hud2dLayoutOrientation.PORTRAIT,
                    canvasWidthPx = w,
                    canvasHeightPx = h,
                    density = density,
                ).isEmpty(),
            )
        }
    }

    @Test
    fun activeSideToolbarRailsRenderInsidePreviewSafeAreaAndInsetStandardClusters() {
        val toolbarLayout = HudToolbarLayoutSettings.DEFAULT
            .withButtons(
                HudToolbarDockEdge.LEFT,
                listOf(HudToolbarActionIds.SHORTCUT_INVENTORY, HudToolbarActionIds.SHORTCUT_WORLD_MAP),
            )
            .withButtons(
                HudToolbarDockEdge.RIGHT,
                listOf(HudToolbarActionIds.SHORTCUT_FRIENDS, HudToolbarActionIds.SHORTCUT_MINI_MAP),
            )
            .withDisplayMode(HudToolbarDockEdge.LEFT, HudToolbarDisplayMode.ICONS_AND_LABELS)
            .withDisplayMode(HudToolbarDockEdge.RIGHT, HudToolbarDisplayMode.ICONS_ONLY)

        val baseline = computeHudOverlayPreviewBlocks(
            settings = HudOverlayLayoutSettings.DEFAULT,
            visibility = null,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
            toolbarLayout = HudToolbarLayoutSettings.DEFAULT,
        )
        assertEquals(
            "Default empty side docks must emit zero side toolbar rails",
            0,
            baseline.count { it.toolbarDockEdge != null },
        )

        // Single-edge layouts emit exactly one rail on the active edge.
        val leftOnlyLayout = HudToolbarLayoutSettings.DEFAULT.withButtons(
            HudToolbarDockEdge.LEFT,
            listOf(HudToolbarActionIds.SHORTCUT_INVENTORY),
        )
        val leftOnlyRails = computeHudOverlayPreviewBlocks(
            settings = HudOverlayLayoutSettings.DEFAULT,
            visibility = null,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
            toolbarLayout = leftOnlyLayout,
        ).filter { it.toolbarDockEdge != null }
        assertEquals(listOf(HudToolbarDockEdge.LEFT), leftOnlyRails.map { it.toolbarDockEdge })

        val rightOnlyLayout = HudToolbarLayoutSettings.DEFAULT.withButtons(
            HudToolbarDockEdge.RIGHT,
            listOf(HudToolbarActionIds.SHORTCUT_FRIENDS),
        )
        val rightOnlyRails = computeHudOverlayPreviewBlocks(
            settings = HudOverlayLayoutSettings.DEFAULT,
            visibility = null,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
            toolbarLayout = rightOnlyLayout,
        ).filter { it.toolbarDockEdge != null }
        assertEquals(listOf(HudToolbarDockEdge.RIGHT), rightOnlyRails.map { it.toolbarDockEdge })

        val withRails = computeHudOverlayPreviewBlocks(
            settings = HudOverlayLayoutSettings.DEFAULT,
            visibility = null,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
            toolbarLayout = toolbarLayout,
        )
        val dualEdgeRails = withRails.filter { it.toolbarDockEdge != null }
        assertEquals(
            setOf(HudToolbarDockEdge.LEFT, HudToolbarDockEdge.RIGHT),
            dualEdgeRails.map { it.toolbarDockEdge }.toSet(),
        )
        assertEquals(2, dualEdgeRails.size)
        val leftRail = requireNotNull(withRails.firstOrNull { it.toolbarDockEdge == HudToolbarDockEdge.LEFT })
        val rightRail = requireNotNull(withRails.firstOrNull { it.toolbarDockEdge == HudToolbarDockEdge.RIGHT })
        val baseSafeArea = computeHudOverlayPreviewSafeArea(
            settings = HudOverlayLayoutSettings.DEFAULT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
        )
        assertTrue("Active LEFT toolbar rail must have null clusterId", leftRail.clusterId == null)
        assertTrue("Active RIGHT toolbar rail must have null clusterId", rightRail.clusterId == null)
        assertTrue("LEFT rail must sit near leading edge of viewport frame", leftRail.left <= baseSafeArea.frameLeft + baseSafeArea.frameWidth * 0.2f)
        assertTrue("RIGHT rail must sit near trailing edge of viewport frame", rightRail.right >= baseSafeArea.frameLeft + baseSafeArea.frameWidth * 0.8f)

        val movementWithRails = withRails.first { it.clusterId == Hud2dClusterId.MOVEMENT_PAD }
        val movementBaseline = baseline.first { it.clusterId == Hud2dClusterId.MOVEMENT_PAD }
        assertTrue(
            "Standard clusters must inset inward from active LEFT toolbar rail",
            movementWithRails.left >= movementBaseline.left && movementWithRails.left >= leftRail.right - 1e-3f,
        )

        val safeArea = computeHudOverlayPreviewSafeArea(
            settings = HudOverlayLayoutSettings.DEFAULT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
        )
        val scaleSamples = listOf(
            HudOverlayLayoutSettings.MIN_CLUSTER_SCALE,
            1.0f,
            HudOverlayLayoutSettings.MAX_CLUSTER_SCALE,
        )
        var prevLeftWidth = 0f
        var prevRightWidth = 0f
        for (scale in scaleSamples) {
            val scaledBlocks = computeHudOverlayPreviewBlocks(
                settings = HudOverlayLayoutSettings.DEFAULT.copy(sideToolbarScale = scale),
                visibility = null,
                thumbstickPlacement = ThumbstickPlacement.LEFT,
                orientation = Hud2dLayoutOrientation.PORTRAIT,
                canvasWidthPx = canvasWidthPx,
                canvasHeightPx = canvasHeightPx,
                density = density,
                toolbarLayout = toolbarLayout,
            )
            val scaledRails = scaledBlocks.filter { it.toolbarDockEdge != null }
            assertEquals("Dual-edge layout at scale $scale must emit exactly 2 rails", 2, scaledRails.size)
            for (rail in scaledRails) {
                assertTrue(rail.left >= safeArea.left - 1e-3f)
                assertTrue(rail.top >= safeArea.top - 1e-3f)
                assertTrue(rail.right <= safeArea.right + 1e-3f)
                assertTrue(rail.bottom <= safeArea.bottom + 1e-3f)
            }
            val scaledLeft = scaledRails.first { it.toolbarDockEdge == HudToolbarDockEdge.LEFT }
            val scaledRight = scaledRails.first { it.toolbarDockEdge == HudToolbarDockEdge.RIGHT }
            assertTrue(
                "Increasing sideToolbarScale must widen or maintain LEFT rail preview",
                scaledLeft.width >= prevLeftWidth - 1e-3f,
            )
            assertTrue(
                "Increasing sideToolbarScale must widen or maintain RIGHT rail preview",
                scaledRight.width >= prevRightWidth - 1e-3f,
            )
            prevLeftWidth = scaledLeft.width
            prevRightWidth = scaledRight.width
        }

        // Portrait one-handed mode suppresses side toolbar rails and Inline CAM/GFX while keeping Sound Radar.
        val oneHandedSettings = HudOverlayLayoutSettings.DEFAULT.withOneHandedMode(OneHandedHudMode.RIGHT_THUMB)
        val oneHandedBlocks = computeHudOverlayPreviewBlocks(
            settings = oneHandedSettings,
            visibility = null,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
            toolbarLayout = toolbarLayout,
        )
        assertEquals(0, oneHandedBlocks.count { it.toolbarDockEdge != null })
        val oneHandedIndicators = computeHudOverlayPreviewIndicators(
            settings = oneHandedSettings,
            visibility = HudClusterVisibilitySettings.DEFAULT.copy(
                soundRadarMode = SoundRadarMode.ALWAYS_ON,
                showInlineCamGfxOverlay = true,
            ),
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
        )
        assertEquals(
            setOf(HudOverlayPreviewIndicatorKind.SOUND_RADAR),
            oneHandedIndicators.map { it.kind }.toSet(),
        )
    }

    @Test
    fun previewBlocksSolveDirectlyWithSideToolbarClearancesWithoutLinearHorizontalSquashing() {
        val singleLeftLayout = HudToolbarLayoutSettings.DEFAULT
            .withButtons(HudToolbarDockEdge.LEFT, listOf(HudToolbarActionIds.SHORTCUT_INVENTORY, HudToolbarActionIds.SHORTCUT_WORLD_MAP))
            .withDisplayMode(HudToolbarDockEdge.LEFT, HudToolbarDisplayMode.ICONS_AND_LABELS)
        val dualRailLayout = singleLeftLayout
            .withButtons(HudToolbarDockEdge.RIGHT, listOf(HudToolbarActionIds.SHORTCUT_FRIENDS, HudToolbarActionIds.SHORTCUT_MINI_MAP))
            .withDisplayMode(HudToolbarDockEdge.RIGHT, HudToolbarDisplayMode.ICONS_AND_LABELS)

        val customSettings = HudOverlayLayoutSettings.DEFAULT.withClusterPosition(
            Hud2dClusterId.MINIMAP,
            Hud2dClusterPosition(0f, 0.5f),
            Hud2dLayoutOrientation.PORTRAIT,
        )

        for (scale in listOf(1.0f, 1.40f)) {
            for (layout in listOf(singleLeftLayout, dualRailLayout)) {
                val scaledSettings = customSettings.copy(sideToolbarScale = scale)
                val blocks = computeHudOverlayPreviewBlocks(
                    settings = scaledSettings,
                    visibility = null,
                    thumbstickPlacement = ThumbstickPlacement.LEFT,
                    orientation = Hud2dLayoutOrientation.PORTRAIT,
                    canvasWidthPx = canvasWidthPx,
                    canvasHeightPx = canvasHeightPx,
                    density = density,
                    toolbarLayout = layout,
                    viewportWidthDp = 412f,
                    viewportHeightDp = 915f,
                )
                val leftRail = requireNotNull(blocks.firstOrNull { it.toolbarDockEdge == HudToolbarDockEdge.LEFT })
                val rightRail = blocks.firstOrNull { it.toolbarDockEdge == HudToolbarDockEdge.RIGHT }
                val minimap = blocks.first { it.clusterId == Hud2dClusterId.MINIMAP }
                val topEssentials = blocks.first { it.clusterId == Hud2dClusterId.TOP_ESSENTIALS }

                // Verify direct rail clearance without overlaps.
                assertTrue(
                    "MINIMAP must sit to the right of LEFT rail at scale=$scale",
                    minimap.left >= leftRail.right - 1e-3f,
                )
                assertTrue(
                    "TOP_ESSENTIALS must sit to the right of LEFT rail at scale=$scale",
                    topEssentials.left >= leftRail.right - 1e-3f,
                )
                if (rightRail != null) {
                    for (block in blocks.filter { it.clusterId != null }) {
                        assertTrue(
                            "${block.clusterId} must clear RIGHT rail at scale=$scale",
                            block.right <= rightRail.left + 1e-3f,
                        )
                    }
                }

                // Verify MINIMAP width matches its uniformly projected live footprint (coerced to solver safe area),
                // not compressed by a non-uniform canvas stretch.
                val previewSafe = computeHudOverlayPreviewSafeArea(
                    settings = scaledSettings,
                    orientation = Hud2dLayoutOrientation.PORTRAIT,
                    canvasWidthPx = canvasWidthPx,
                    canvasHeightPx = canvasHeightPx,
                    viewportWidthDp = 412f,
                    viewportHeightDp = 915f,
                    toolbarLayout = layout,
                )
                val expectedFootprint = estimateHud2dClusterFootprintDp(
                    clusterId = Hud2dClusterId.MINIMAP,
                    viewportWidthDp = 412f,
                    viewportHeightDp = 915f,
                    layoutSettings = scaledSettings,
                    sideToolbarStartClearanceDp = previewSafe.safeAreaDp.left,
                    sideToolbarEndClearanceDp = 412f - previewSafe.safeAreaDp.right,
                )
                val expectedMinimapWidthPx = expectedFootprint.widthDp.coerceIn(0f, previewSafe.safeAreaDp.width) * previewSafe.scale
                assertEquals(
                    "MINIMAP preview width must match uniformly projected live footprint (scale=$scale)",
                    expectedMinimapWidthPx,
                    minimap.width,
                    0.5f,
                )
            }
        }
    }

    @Test
    fun portraitCustomMinimapAtTopEndDeflectsOutOfProtectedTopEndBounds() {
        val vpW = 360f
        val vpH = 800f
        val customSettings = HudOverlayLayoutSettings.DEFAULT.withClusterPosition(
            Hud2dClusterId.MINIMAP,
            Hud2dClusterPosition(1f, 0f),
            Hud2dLayoutOrientation.PORTRAIT,
        )
        val visibility = HudClusterVisibilitySettings.DEFAULT.copy(showMiniMap = true)
        val safeArea = computeHudOverlayPreviewSafeArea(
            settings = customSettings,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            viewportWidthDp = vpW,
            viewportHeightDp = vpH,
        )
        val blocks = computeHudOverlayPreviewBlocks(
            settings = customSettings,
            visibility = visibility,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
            viewportWidthDp = vpW,
            viewportHeightDp = vpH,
        )
        val minimap = blocks.first { it.clusterId == Hud2dClusterId.MINIMAP }
        val overlapW = max(0f, min(minimap.right, safeArea.protectedTopEndRight) - max(minimap.left, safeArea.protectedTopEndLeft))
        val overlapH = max(0f, min(minimap.bottom, safeArea.protectedTopEndBottom) - max(minimap.top, safeArea.protectedTopEndTop))
        assertEquals(
            "Custom MINIMAP at (1.0, 0.0) on 360x800dp portrait must deflect out of protectedTopEndBounds",
            0f,
            overlapW * overlapH,
            1e-3f,
        )
    }

    @Test
    fun landscapeDefaultPositionsReproduceLiveMinimapDeflectionAroundProtectedTopEnd() {
        val vpW = 844f
        val vpH = 390f
        val visibility = HudClusterVisibilitySettings.DEFAULT.copy(showMiniMap = true)
        val safeArea = computeHudOverlayPreviewSafeArea(
            settings = HudOverlayLayoutSettings.DEFAULT,
            orientation = Hud2dLayoutOrientation.LANDSCAPE,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            viewportWidthDp = vpW,
            viewportHeightDp = vpH,
        )
        val blocks = computeHudOverlayPreviewBlocks(
            settings = HudOverlayLayoutSettings.DEFAULT,
            visibility = visibility,
            thumbstickPlacement = ThumbstickPlacement.LEFT,
            orientation = Hud2dLayoutOrientation.LANDSCAPE,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            density = density,
            viewportWidthDp = vpW,
            viewportHeightDp = vpH,
        )
        val minimap = blocks.first { it.clusterId == Hud2dClusterId.MINIMAP }
        val overlapW = max(0f, min(minimap.right, safeArea.protectedTopEndRight) - max(minimap.left, safeArea.protectedTopEndLeft))
        val overlapH = max(0f, min(minimap.bottom, safeArea.protectedTopEndBottom) - max(minimap.top, safeArea.protectedTopEndTop))
        assertEquals(
            "Default MINIMAP on 844x390dp landscape must clear protectedTopEndBounds",
            0f,
            overlapW * overlapH,
            1e-3f,
        )
        // Without deflection, MINIMAP at x=1.0 would sit flush against safeArea.right.
        // Deflection shifts MINIMAP left of protectedTopEndBounds (or below it).
        val deflectedHorizontally = minimap.right <= safeArea.protectedTopEndLeft + 1e-3f
        val deflectedVertically = minimap.top >= safeArea.protectedTopEndBottom - 1e-3f
        assertTrue(
            "Default MINIMAP on 844x390dp landscape must deflect away from protectedTopEndBounds ($minimap vs protected=[${safeArea.protectedTopEndLeft},${safeArea.protectedTopEndTop},${safeArea.protectedTopEndRight},${safeArea.protectedTopEndBottom}])",
            deflectedHorizontally || deflectedVertically,
        )
    }

    @Test
    fun rtlSafeAreaAndProtectedTopEndMirrorIdenticallyToLiveSolver() {
        val vpW = 412f
        val vpH = 915f
        val startRailLayout = HudToolbarLayoutSettings.DEFAULT
            .withButtons(
                HudToolbarDockEdge.LEFT,
                listOf(HudToolbarActionIds.SHORTCUT_INVENTORY, HudToolbarActionIds.SHORTCUT_WORLD_MAP),
            )
            .withDisplayMode(HudToolbarDockEdge.LEFT, HudToolbarDisplayMode.ICONS_AND_LABELS)

        val ltrSafe = computeHudOverlayPreviewSafeArea(
            settings = HudOverlayLayoutSettings.DEFAULT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            viewportWidthDp = vpW,
            viewportHeightDp = vpH,
            toolbarLayout = startRailLayout,
            isRtl = false,
        )
        val rtlSafe = computeHudOverlayPreviewSafeArea(
            settings = HudOverlayLayoutSettings.DEFAULT,
            orientation = Hud2dLayoutOrientation.PORTRAIT,
            canvasWidthPx = canvasWidthPx,
            canvasHeightPx = canvasHeightPx,
            viewportWidthDp = vpW,
            viewportHeightDp = vpH,
            toolbarLayout = startRailLayout,
            isRtl = true,
        )

        // Start rail reserves physical left in LTR and physical right in RTL.
        val ltrLeftInset = ltrSafe.safeAreaDp.left
        val ltrRightInset = vpW - ltrSafe.safeAreaDp.right
        val rtlLeftInset = rtlSafe.safeAreaDp.left
        val rtlRightInset = vpW - rtlSafe.safeAreaDp.right
        assertEquals("RTL physical right inset must mirror LTR physical left inset", ltrLeftInset, rtlRightInset, 1e-3f)
        assertEquals("RTL physical left inset must mirror LTR physical right inset", ltrRightInset, rtlLeftInset, 1e-3f)
        assertTrue("Start rail reserve must exceed default 8dp edge margin", rtlRightInset > rtlLeftInset + 20f)

        // Protected top-end bounds sit on physical right in LTR and physical left in RTL.
        val ltrProtected = requireNotNull(ltrSafe.protectedTopEndBoundsDp)
        val rtlProtected = requireNotNull(rtlSafe.protectedTopEndBoundsDp)
        assertTrue("LTR protectedTopEndBounds must sit on physical right half", ltrProtected.left > vpW * 0.5f)
        assertTrue("RTL protectedTopEndBounds must sit on physical left half", rtlProtected.right < vpW * 0.5f)
        assertEquals(vpW - ltrProtected.right, rtlProtected.left, 1e-3f)
    }

    @Test
    fun uniformProjectionPreservesViewportAndClusterAspectRatios() {
        val cases = listOf(
            Triple(Hud2dLayoutOrientation.PORTRAIT, 360f, 800f),
            Triple(Hud2dLayoutOrientation.LANDSCAPE, 844f, 390f),
            Triple(Hud2dLayoutOrientation.LANDSCAPE, 1024f, 768f),
        )
        for ((orientation, vpW, vpH) in cases) {
            val safe = computeHudOverlayPreviewSafeArea(
                settings = HudOverlayLayoutSettings.DEFAULT,
                orientation = orientation,
                canvasWidthPx = canvasWidthPx,
                canvasHeightPx = canvasHeightPx,
                viewportWidthDp = vpW,
                viewportHeightDp = vpH,
            )
            assertEquals(
                "Viewport frame aspect ratio must match ${vpW}x$vpH",
                vpW / vpH,
                safe.frameWidth / safe.frameHeight,
                1e-3f,
            )
            val blocks = computeHudOverlayPreviewBlocks(
                settings = HudOverlayLayoutSettings.DEFAULT,
                visibility = null,
                thumbstickPlacement = ThumbstickPlacement.LEFT,
                orientation = orientation,
                canvasWidthPx = canvasWidthPx,
                canvasHeightPx = canvasHeightPx,
                density = density,
                viewportWidthDp = vpW,
                viewportHeightDp = vpH,
            )
            val movePad = blocks.first { it.clusterId == Hud2dClusterId.MOVEMENT_PAD }
            assertEquals(
                "Circular movement pad must keep 1:1 aspect ratio under uniform projection (${vpW}x$vpH)",
                movePad.width,
                movePad.height,
                0.5f,
            )
        }
    }
}
