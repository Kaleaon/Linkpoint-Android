package app.linkpoint.viewer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.Hud2dLayoutOrientation
import app.linkpoint.viewer.data.HudClusterVisibilitySettings
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.data.SettingsCategory
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Offline Robolectric Compose & persistence tests for the interactive 2D HUD drag-to-snap
 * grid editor, covering >= 48dp touch targets, TalkBack nudge actions, entry/reset controls,
 * and SharedPreferences + backup key registry roundtrips.
 */
@RunWith(RobolectricTestRunner::class)
class Hud2dLayoutEditorComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun prefsPersists2dClusterPositionsAcrossReloadAndIsRegisteredForBackup() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs = Prefs(context)

        val saved = HudOverlayLayoutSettings.DEFAULT
            .withClusterPosition(Hud2dClusterId.MINIMAP, Hud2dClusterPosition(0f, 0.5f))
            .withClusterPosition(Hud2dClusterId.CHAT_BAR, Hud2dClusterPosition(0.5f, 0f))
        prefs.hudOverlayLayoutSettings = saved

        // Fresh Prefs instance simulates cold restart reload from SharedPreferences.
        val reloaded = Prefs(context).hudOverlayLayoutSettings
        assertEquals(2, reloaded.clusterPositions.size)
        assertEquals(0f, reloaded.clusterPositions[Hud2dClusterId.MINIMAP]!!.x, 1e-3f)
        assertEquals(0.5f, reloaded.clusterPositions[Hud2dClusterId.MINIMAP]!!.y, 1e-3f)
        assertEquals(0.5f, reloaded.clusterPositions[Hud2dClusterId.CHAT_BAR]!!.x, 1e-3f)
        assertEquals(0f, reloaded.clusterPositions[Hud2dClusterId.CHAT_BAR]!!.y, 1e-3f)

        // Verify key is registered in PrefsKeyRegistry for SettingsBackupCodec & Auto Backup.
        val resolved = PrefsKeyRegistry.resolve(Prefs.KEY_HUD_2D_CLUSTER_POSITIONS)
        assertEquals(SettingsCategory.CONTROLS_AUDIO, resolved?.category)

        // Reset clears the persisted key cleanly.
        prefs.hudOverlayLayoutSettings = HudOverlayLayoutSettings.DEFAULT
        assertTrue(Prefs(context).hudOverlayLayoutSettings.clusterPositions.isEmpty())
    }

    @Test
    fun hudOverlayLayoutControlsExposes48dpEdit2dButtonAndResetAction() {
        var editClicked = false
        var resetClicked = false
        val settingsWithCustomCluster = HudOverlayLayoutSettings.DEFAULT.withClusterPosition(
            Hud2dClusterId.MOVEMENT_PAD,
            Hud2dClusterPosition(1f, 0.5f),
        )

        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    HudOverlayLayoutControls(
                        settings = settingsWithCustomCluster,
                        onGlobalScaleChange = {},
                        onHorizontalPaddingChange = {},
                        onTopPaddingChange = {},
                        onBottomPaddingChange = {},
                        onSelectPreset = {},
                        onReset = { resetClicked = true },
                        onEdit2dLayout = { editClicked = true },
                        tagPrefix = "test_hud_layout",
                        visibility = HudClusterVisibilitySettings.DEFAULT.copy(showTopEssentialsBar = false),
                        thumbstickPlacement = ThumbstickPlacement.RIGHT,
                        previewOrientation = Hud2dLayoutOrientation.LANDSCAPE,
                        onTopEssentialsBarVisibleChange = {},
                        onMovementPadVisibleChange = {},
                        onActionClusterVisibleChange = {},
                        onBottomChatBarVisibleChange = {},
                        onMiniMapVisibleChange = {},
                        onPerformanceOverlaysVisibleChange = {},
                        onShowAllClusters = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("test_hud_layout_preview")
            .performScrollTo()
            .assertIsDisplayed()
            .assertContentDescriptionEquals(
                context.getString(
                    R.string.hud_layout_preview_cd,
                    context.getString(R.string.hud_layout_orientation_landscape),
                    5,
                    settingsWithCustomCluster.globalScalePercent,
                    settingsWithCustomCluster.horizontalPaddingPercent,
                    settingsWithCustomCluster.topPaddingPercent,
                    settingsWithCustomCluster.bottomPaddingPercent,
                    10,
                ),
            )

        composeRule.onNodeWithTag("test_hud_layout_edit_2d_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue("Edit 2D HUD Layout button must invoke callback", editClicked)

        composeRule.onNodeWithTag("test_hud_layout_reset_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertTextEquals(context.getString(R.string.hud_layout_reset_button))
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue("Reset button must be enabled when custom 2D positions exist", resetClicked)

        val _ = composeRule.onNodeWithTag("test_hud_layout_show_all_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertTextEquals(context.getString(R.string.hud_visibility_show_all_button))
    }

    @Test
    fun hud2dLayoutEditBannerButtonsMeet48dpTouchTargetsAndFireCallbacks() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var resetTapped = false
        var doneTapped = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Hud2dLayoutEditBanner(
                    hasCustomPositions = true,
                    orientation = Hud2dLayoutOrientation.LANDSCAPE,
                    onResetLayout = { resetTapped = true },
                    onDone = { doneTapped = true },
                )
            }
        }

        composeRule.onNodeWithTag("world_hud_2d_edit_reset")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertTextEquals(
                context.getString(
                    R.string.hud_layout_edit_2d_reset_button,
                    context.getString(R.string.hud_layout_orientation_landscape),
                ),
            )
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(resetTapped)

        composeRule.onNodeWithTag("world_hud_2d_edit_done")
            .assertIsDisplayed()
            .assertIsEnabled()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(doneTapped)
    }

    @Test
    fun allSixClustersRender48dpDragHandlesAndTalkBackNudgeActionsInEditMode() {
        var committedCluster by mutableStateOf<Hud2dClusterId?>(null)
        var committedPosition by mutableStateOf<Hud2dClusterPosition?>(null)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 400.dp, height = 800.dp)) {
                    for (clusterId in Hud2dClusterId.entries) {
                        Hud2dClusterSlotBox(
                            clusterId = clusterId,
                            editMode = true,
                            viewportWidthDp = 400.dp,
                            viewportHeightDp = 800.dp,
                            layoutSettings = HudOverlayLayoutSettings.DEFAULT,
                            thumbstickPlacement = ThumbstickPlacement.LEFT,
                            protectedTopEndBounds = null,
                            defaultAlignment = Alignment.TopStart,
                            modifier = Modifier,
                            onCommitPosition = { id, pos ->
                                committedCluster = id
                                committedPosition = pos
                            },
                            onResetClusterPosition = {},
                            onDragGuideChange = {},
                        ) {
                            Text(clusterId.key)
                        }
                    }
                }
            }
        }

        for (clusterId in Hud2dClusterId.entries) {
            val handleNode = composeRule.onNodeWithTag("world_hud_2d_drag_handle_${clusterId.key}")
            handleNode
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }

        // Trigger TalkBack custom nudge action on TOP_ESSENTIALS (starts at 0,0 -> nudge right to 1,0).
        val topHandle = composeRule.onNodeWithTag("world_hud_2d_drag_handle_${Hud2dClusterId.TOP_ESSENTIALS.key}")
        val customActions = topHandle.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val nudgeRight = customActions.firstOrNull { it.label.contains("right", ignoreCase = true) }
        assertNotNull("Drag handle must expose TalkBack nudge-right action", nudgeRight)
        composeRule.runOnIdle {
            assertTrue(nudgeRight!!.action())
        }
        assertEquals(Hud2dClusterId.TOP_ESSENTIALS, committedCluster)
        assertEquals(1 to 0, committedPosition!!.cellIndices())
    }

    @Test
    fun resolveHud2dEditorCornerRadiusClampsSharpAndExpressivePacks() {
        val sharpPack = LayoutPacks.METRO
        assertEquals(0.dp, resolveHud2dEditorCornerRadius(sharpPack.cornerSmall, 6.dp))
        assertEquals(0.dp, resolveHud2dEditorCornerRadius(sharpPack.cornerSmall, 4.dp))
        assertEquals(0.dp, resolveHud2dEditorCornerRadius(sharpPack.cornerSmall, 3.dp))
        assertEquals(0.dp, resolveHud2dEditorCornerRadius(sharpPack.cornerMedium, 12.dp))
        assertEquals(0.dp, resolveHud2dEditorCornerRadius(sharpPack.cornerMedium, 10.dp))

        val pillPack = LayoutPacks.LCARS
        assertEquals(6.dp, resolveHud2dEditorCornerRadius(pillPack.cornerSmall, 6.dp))
        assertEquals(4.dp, resolveHud2dEditorCornerRadius(pillPack.cornerSmall, 4.dp))
        assertEquals(3.dp, resolveHud2dEditorCornerRadius(pillPack.cornerSmall, 3.dp))
        assertEquals(12.dp, resolveHud2dEditorCornerRadius(pillPack.cornerMedium, 12.dp))
        assertEquals(10.dp, resolveHud2dEditorCornerRadius(pillPack.cornerMedium, 10.dp))

        assertEquals(2.dp, resolveHud2dEditorCornerRadius(2.dp, 6.dp))
    }

    @Test
    fun hud2dEditorPreviewBadgeAndSnapGridRenderUnderSharpAndLcarsPacks() {
        val customPaddingSettings = HudOverlayLayoutSettings.DEFAULT.copy(horizontalPadding = 0.08f)
        val activeGuide = Hud2dActiveDragGuide(
            clusterId = Hud2dClusterId.MINIMAP,
            snappedPosition = Hud2dClusterPosition(0.5f, 0.5f),
        )

        composeRule.setContent {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                    HudOverlayLayoutControls(
                        settings = customPaddingSettings,
                        onGlobalScaleChange = {},
                        onHorizontalPaddingChange = {},
                        onTopPaddingChange = {},
                        onBottomPaddingChange = {},
                        onSelectPreset = {},
                        onReset = {},
                        tagPrefix = "metro_hud",
                    )
                }
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LCARS) {
                    Box(modifier = Modifier.size(width = 320.dp, height = 180.dp)) {
                        Hud2dSnapGridOverlay(
                            layoutSettings = customPaddingSettings,
                            activeDragGuide = activeGuide,
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithTag("metro_hud_preview")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("metro_hud_padding_custom_badge")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("world_hud_2d_snap_grid_guide")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun gridModePreservesCallerSizeAndWidthModifiersWhileDroppingDefaultEdgePadding() {
        var measuredHeightPx by mutableIntStateOf(0)
        val settingsWithCustomTop = HudOverlayLayoutSettings.DEFAULT.withClusterPosition(
            Hud2dClusterId.TOP_ESSENTIALS,
            Hud2dClusterPosition(0f, 0f),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 400.dp, height = 800.dp)) {
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.TOP_ESSENTIALS,
                        editMode = false,
                        viewportWidthDp = 400.dp,
                        viewportHeightDp = 800.dp,
                        layoutSettings = settingsWithCustomTop,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopStart,
                        modifier = Modifier
                            .widthIn(max = 180.dp)
                            .onSizeChanged { measuredHeightPx = it.height },
                        defaultModeModifier = Modifier.padding(start = 60.dp, top = 60.dp),
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 240.dp, height = 56.dp)
                                .testTag("grid_mode_content"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        assertTrue("Caller onSizeChanged must run in custom grid mode", measuredHeightPx > 0)
        val contentBounds = composeRule.onNodeWithTag("grid_mode_content").getUnclippedBoundsInRoot()
        assertTrue(
            "Caller widthIn(max = 180.dp) must be preserved in custom grid mode (was ${contentBounds.width})",
            contentBounds.width <= 181.dp,
        )
        assertTrue(
            "Default-mode 60.dp padding must not apply in custom grid mode (left=${contentBounds.left})",
            contentBounds.left < 20.dp,
        )
    }

    @Test
    fun exiting2dEditModeCausesZeroVerticalShiftForClusterContent() {
        var editMode by mutableStateOf(true)
        val customSettings = HudOverlayLayoutSettings.DEFAULT.withClusterPosition(
            Hud2dClusterId.MOVEMENT_PAD,
            Hud2dClusterPosition(0f, 1f),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 400.dp, height = 800.dp)) {
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.MOVEMENT_PAD,
                        editMode = editMode,
                        viewportWidthDp = 400.dp,
                        viewportHeightDp = 800.dp,
                        layoutSettings = customSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.BottomStart,
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 140.dp, height = 120.dp)
                                .testTag("movement_pad_content"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val editBounds = composeRule.onNodeWithTag("movement_pad_content", useUnmergedTree = true).getUnclippedBoundsInRoot()

        composeRule.runOnUiThread { editMode = false }
        composeRule.waitForIdle()
        val postExitBounds = composeRule.onNodeWithTag("movement_pad_content").getUnclippedBoundsInRoot()

        assertEquals(
            "Cluster content top edge must not shift vertically on edit exit",
            editBounds.top.value,
            postExitBounds.top.value,
            0.5f,
        )
        assertEquals(
            "Cluster content left edge must not shift horizontally on edit exit",
            editBounds.left.value,
            postExitBounds.left.value,
            0.5f,
        )
    }

    @Test
    fun chatBarPlaceholderAndInsetSnapGridRenderInEditMode() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 600.dp, height = 800.dp)) {
                    Hud2dSnapGridOverlay(
                        layoutSettings = HudOverlayLayoutSettings.DEFAULT,
                        activeDragGuide = null,
                        trailingDrawerClearanceDp = 200.dp,
                        imeBottomInsetDp = 180.dp,
                    )
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.CHAT_BAR,
                        editMode = true,
                        viewportWidthDp = 600.dp,
                        viewportHeightDp = 800.dp,
                        layoutSettings = HudOverlayLayoutSettings.DEFAULT,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.BottomCenter,
                        trailingDrawerClearanceDp = 200.dp,
                        imeBottomInsetDp = 180.dp,
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Hud2dClusterPlaceholder(clusterId = Hud2dClusterId.CHAT_BAR)
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_hud_2d_snap_grid_guide").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_hud_2d_placeholder_chat_bar", useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_hud_2d_drag_handle_chat_bar")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun uncustomizedClusterReportsMeasuredSizeOutsideEditModeAndRemainsUnobstructedByCustomCluster() {
        val reportedSizesDp = androidx.compose.runtime.mutableStateMapOf<Hud2dClusterId, Pair<Float, Float>>()
        val customSettings = HudOverlayLayoutSettings.DEFAULT.withClusterPosition(
            Hud2dClusterId.MINIMAP,
            Hud2dClusterPosition(0f, 0f),
        )
        val viewportWidthDp = 400.dp
        val viewportHeightDp = 800.dp

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val safeArea = WorldHudSlotLayout.compute2dSafeArea(
                    viewportWidthDp = viewportWidthDp.value,
                    viewportHeightDp = viewportHeightDp.value,
                    layoutSettings = customSettings,
                )
                val topEssentialsSize = reportedSizesDp[Hud2dClusterId.TOP_ESSENTIALS]
                val fixedObstacles = listOf(
                    WorldHudSlotLayout.resolveClusterBounds(
                        position = WorldHudSlotLayout.defaultClusterPosition(Hud2dClusterId.TOP_ESSENTIALS),
                        clusterWidthDp = topEssentialsSize?.first ?: 48f,
                        clusterHeightDp = topEssentialsSize?.second ?: 48f,
                        safeArea = safeArea,
                    ),
                )
                val minimapSize = reportedSizesDp[Hud2dClusterId.MINIMAP]
                val resolvedPlacements = WorldHudSlotLayout.solve2dClusterLayout(
                    viewportWidthDp = viewportWidthDp.value,
                    viewportHeightDp = viewportHeightDp.value,
                    clusters = listOf(
                        WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                            clusterId = Hud2dClusterId.MINIMAP,
                            widthDp = minimapSize?.first ?: 48f,
                            heightDp = minimapSize?.second ?: 48f,
                            customPosition = customSettings.clusterPositions[Hud2dClusterId.MINIMAP],
                        ),
                    ),
                    layoutSettings = customSettings,
                    fixedObstacles = fixedObstacles,
                )

                Box(modifier = Modifier.size(width = viewportWidthDp, height = viewportHeightDp)) {
                    // Uncustomized TOP_ESSENTIALS renders via defaultAlignment outside Edit Mode.
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.TOP_ESSENTIALS,
                        editMode = false,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = customSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopStart,
                        defaultModeModifier = Modifier.padding(start = 8.dp, top = 8.dp),
                        onContentSizeMeasured = { wDp, hDp ->
                            reportedSizesDp[Hud2dClusterId.TOP_ESSENTIALS] = wDp to hDp
                        },
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 200.dp, height = 64.dp)
                                .testTag("default_top_essentials_content"),
                        )
                    }

                    // Customized MINIMAP targets the same (0f, 0f) Top-Start corner and must yield.
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.MINIMAP,
                        editMode = false,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = customSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopEnd,
                        resolvedBoundsOverride = resolvedPlacements[Hud2dClusterId.MINIMAP]?.bounds,
                        onContentSizeMeasured = { wDp, hDp ->
                            reportedSizesDp[Hud2dClusterId.MINIMAP] = wDp to hDp
                        },
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 140.dp, height = 100.dp)
                                .testTag("custom_minimap_content"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val reportedTopSize = reportedSizesDp[Hud2dClusterId.TOP_ESSENTIALS]
        assertNotNull("Uncustomized cluster must report measured dimensions outside Edit Mode", reportedTopSize)
        assertEquals("Uncustomized cluster must report true content width (excluding default padding)", 200f, reportedTopSize!!.first, 1.5f)
        assertEquals("Uncustomized cluster must report true content height (excluding default padding)", 64f, reportedTopSize.second, 1.5f)

        val defaultBounds = composeRule.onNodeWithTag("default_top_essentials_content").getUnclippedBoundsInRoot()
        val customBounds = composeRule.onNodeWithTag("custom_minimap_content").getUnclippedBoundsInRoot()
        val defaultRect = HudRect(
            left = defaultBounds.left.value,
            top = defaultBounds.top.value,
            right = defaultBounds.right.value,
            bottom = defaultBounds.bottom.value,
        )
        val customRect = HudRect(
            left = customBounds.left.value,
            top = customBounds.top.value,
            right = customBounds.right.value,
            bottom = customBounds.bottom.value,
        )
        assertTrue(
            "Customized MINIMAP ($customRect) must not overlap default TOP_ESSENTIALS ($defaultRect)",
            !customRect.overlaps(defaultRect),
        )
    }

    @Test
    fun custom2dClustersStayAboveImeWithoutTopStackingInSafeDrawingPortraitViewport() {
        val imeHeightDp = 300.dp
        val viewportHeightDp = 844.dp
        val postSafeDrawingHeightDp = viewportHeightDp - imeHeightDp
        val layoutSettings = HudOverlayLayoutSettings.DEFAULT
            .withClusterPosition(Hud2dClusterId.MINIMAP, Hud2dClusterPosition(1f, 0.25f))
            .withClusterPosition(Hud2dClusterId.CHAT_BAR, Hud2dClusterPosition(0.5f, 1f))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 390.dp, height = viewportHeightDp)) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets(bottom = imeHeightDp)),
                    ) {
                        val unconsumedImeBottomInsetDp = 0.dp
                        val resolved = WorldHudSlotLayout.solve2dClusterLayout(
                            viewportWidthDp = maxWidth.value,
                            viewportHeightDp = maxHeight.value,
                            clusters = listOf(
                                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                                    clusterId = Hud2dClusterId.MINIMAP,
                                    widthDp = 120f,
                                    heightDp = 80f,
                                    customPosition = layoutSettings.clusterPositions[Hud2dClusterId.MINIMAP],
                                ),
                                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                                    clusterId = Hud2dClusterId.CHAT_BAR,
                                    widthDp = 260f,
                                    heightDp = 52f,
                                    customPosition = layoutSettings.clusterPositions[Hud2dClusterId.CHAT_BAR],
                                ),
                            ),
                            layoutSettings = layoutSettings,
                            imeBottomInsetDp = unconsumedImeBottomInsetDp.value,
                        )
                        Hud2dClusterSlotBox(
                            clusterId = Hud2dClusterId.MINIMAP,
                            editMode = false,
                            viewportWidthDp = maxWidth,
                            viewportHeightDp = maxHeight,
                            layoutSettings = layoutSettings,
                            thumbstickPlacement = ThumbstickPlacement.LEFT,
                            protectedTopEndBounds = null,
                            defaultAlignment = Alignment.TopEnd,
                            imeBottomInsetDp = unconsumedImeBottomInsetDp,
                            resolvedBoundsOverride = resolved[Hud2dClusterId.MINIMAP]?.bounds,
                            onCommitPosition = { _, _ -> },
                            onResetClusterPosition = {},
                            onDragGuideChange = {},
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 120.dp, height = 80.dp)
                                    .testTag("portrait_ime_minimap"),
                            )
                        }
                        Hud2dClusterSlotBox(
                            clusterId = Hud2dClusterId.CHAT_BAR,
                            editMode = false,
                            viewportWidthDp = maxWidth,
                            viewportHeightDp = maxHeight,
                            layoutSettings = layoutSettings,
                            thumbstickPlacement = ThumbstickPlacement.LEFT,
                            protectedTopEndBounds = null,
                            defaultAlignment = Alignment.BottomCenter,
                            imeBottomInsetDp = unconsumedImeBottomInsetDp,
                            resolvedBoundsOverride = resolved[Hud2dClusterId.CHAT_BAR]?.bounds,
                            onCommitPosition = { _, _ -> },
                            onResetClusterPosition = {},
                            onDragGuideChange = {},
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 260.dp, height = 52.dp)
                                    .testTag("portrait_ime_chat_bar"),
                            )
                        }
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("portrait_ime_minimap").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("portrait_ime_chat_bar").assertIsDisplayed()

        val minimapBounds = composeRule.onNodeWithTag("portrait_ime_minimap").getUnclippedBoundsInRoot()
        val chatBounds = composeRule.onNodeWithTag("portrait_ime_chat_bar").getUnclippedBoundsInRoot()

        assertTrue(
            "CHAT_BAR bottom (${chatBounds.bottom.value}dp) must stay above the 300dp IME (${postSafeDrawingHeightDp.value}dp)",
            chatBounds.bottom.value <= postSafeDrawingHeightDp.value + 0.5f,
        )
        assertTrue(
            "CHAT_BAR top (${chatBounds.top.value}dp) must remain near the bottom of the post-IME viewport rather than crushed into the top edge",
            chatBounds.top.value >= 400f,
        )
        assertTrue(
            "MINIMAP (${minimapBounds.bottom.value}dp) and CHAT_BAR (${chatBounds.top.value}dp) must not stack together",
            minimapBounds.bottom.value < chatBounds.top.value,
        )
        assertTrue(
            "MINIMAP top (${minimapBounds.top.value}dp) must stay below the top bar instead of collapsing to top edge",
            minimapBounds.top.value > 80f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun custom2dClustersStayAboveImeWithoutTopStackingInSafeDrawingLandscapeViewport() {
        val imeHeightDp = 300.dp
        val viewportHeightDp = 360.dp
        val postSafeDrawingHeightDp = viewportHeightDp - imeHeightDp
        val layoutSettings = HudOverlayLayoutSettings.DEFAULT
            .withClusterPosition(Hud2dClusterId.MINIMAP, Hud2dClusterPosition(1f, 0f), Hud2dLayoutOrientation.LANDSCAPE)
            .withClusterPosition(Hud2dClusterId.CHAT_BAR, Hud2dClusterPosition(0.5f, 1f), Hud2dLayoutOrientation.LANDSCAPE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 800.dp, height = viewportHeightDp)) {
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .windowInsetsPadding(WindowInsets(bottom = imeHeightDp)),
                    ) {
                        val unconsumedImeBottomInsetDp = 0.dp
                        val resolved = WorldHudSlotLayout.solve2dClusterLayout(
                            viewportWidthDp = maxWidth.value,
                            viewportHeightDp = maxHeight.value,
                            clusters = listOf(
                                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                                    clusterId = Hud2dClusterId.MINIMAP,
                                    widthDp = 120f,
                                    heightDp = 36f,
                                    customPosition = layoutSettings.clusterPositionFor(
                                        Hud2dClusterId.MINIMAP,
                                        Hud2dLayoutOrientation.LANDSCAPE,
                                    ),
                                ),
                                WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                                    clusterId = Hud2dClusterId.CHAT_BAR,
                                    widthDp = 260f,
                                    heightDp = 36f,
                                    customPosition = layoutSettings.clusterPositionFor(
                                        Hud2dClusterId.CHAT_BAR,
                                        Hud2dLayoutOrientation.LANDSCAPE,
                                    ),
                                ),
                            ),
                            layoutSettings = layoutSettings,
                            imeBottomInsetDp = unconsumedImeBottomInsetDp.value,
                        )
                        Hud2dClusterSlotBox(
                            clusterId = Hud2dClusterId.MINIMAP,
                            editMode = false,
                            viewportWidthDp = maxWidth,
                            viewportHeightDp = maxHeight,
                            layoutSettings = layoutSettings,
                            thumbstickPlacement = ThumbstickPlacement.LEFT,
                            protectedTopEndBounds = null,
                            defaultAlignment = Alignment.TopEnd,
                            imeBottomInsetDp = unconsumedImeBottomInsetDp,
                            resolvedBoundsOverride = resolved[Hud2dClusterId.MINIMAP]?.bounds,
                            onCommitPosition = { _, _ -> },
                            onResetClusterPosition = {},
                            onDragGuideChange = {},
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 120.dp, height = 36.dp)
                                    .testTag("landscape_ime_minimap"),
                            )
                        }
                        Hud2dClusterSlotBox(
                            clusterId = Hud2dClusterId.CHAT_BAR,
                            editMode = false,
                            viewportWidthDp = maxWidth,
                            viewportHeightDp = maxHeight,
                            layoutSettings = layoutSettings,
                            thumbstickPlacement = ThumbstickPlacement.LEFT,
                            protectedTopEndBounds = null,
                            defaultAlignment = Alignment.BottomCenter,
                            imeBottomInsetDp = unconsumedImeBottomInsetDp,
                            resolvedBoundsOverride = resolved[Hud2dClusterId.CHAT_BAR]?.bounds,
                            onCommitPosition = { _, _ -> },
                            onResetClusterPosition = {},
                            onDragGuideChange = {},
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(width = 260.dp, height = 36.dp)
                                    .testTag("landscape_ime_chat_bar"),
                            )
                        }
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("landscape_ime_minimap").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("landscape_ime_chat_bar").assertIsDisplayed()

        val minimapBounds = composeRule.onNodeWithTag("landscape_ime_minimap").getUnclippedBoundsInRoot()
        val chatBounds = composeRule.onNodeWithTag("landscape_ime_chat_bar").getUnclippedBoundsInRoot()

        assertTrue(
            "CHAT_BAR bottom (${chatBounds.bottom.value}dp) must stay above the 300dp IME (${postSafeDrawingHeightDp.value}dp)",
            chatBounds.bottom.value <= postSafeDrawingHeightDp.value + 0.5f,
        )
        assertTrue(
            "MINIMAP bottom (${minimapBounds.bottom.value}dp) must stay above the 300dp IME (${postSafeDrawingHeightDp.value}dp)",
            minimapBounds.bottom.value <= postSafeDrawingHeightDp.value + 0.5f,
        )
        assertTrue(
            "CHAT_BAR top (${chatBounds.top.value}dp) must anchor to the bottom of the post-IME safe area instead of collapsing to padTop (8dp)",
            chatBounds.top.value >= 15f,
        )
        assertTrue(
            "MINIMAP (${minimapBounds.left.value}dp) and CHAT_BAR (${chatBounds.right.value}dp) must not overlap",
            minimapBounds.left.value >= chatBounds.right.value - 0.5f,
        )
    }

    @Test
    fun partialCustomizationObstacleBoundsMatchRenderedDefaultClustersOn360x740Portrait() {
        verifyPartialCustomizationObstacleBoundsMatchRenderedDefaultClusters(
            viewportWidthDp = 360.dp,
            viewportHeightDp = 740.dp,
            hudBottomClearance = 72.dp,
            minimapTopClearance = 68.dp,
            perfLagTopOffset = 68.dp,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun partialCustomizationObstacleBoundsMatchRenderedDefaultClustersOn740x320Landscape() {
        verifyPartialCustomizationObstacleBoundsMatchRenderedDefaultClusters(
            viewportWidthDp = 740.dp,
            viewportHeightDp = 320.dp,
            hudBottomClearance = 64.dp,
            minimapTopClearance = 64.dp,
            perfLagTopOffset = 64.dp,
        )
    }

    private fun verifyPartialCustomizationObstacleBoundsMatchRenderedDefaultClusters(
        viewportWidthDp: androidx.compose.ui.unit.Dp,
        viewportHeightDp: androidx.compose.ui.unit.Dp,
        hudBottomClearance: androidx.compose.ui.unit.Dp,
        minimapTopClearance: androidx.compose.ui.unit.Dp,
        perfLagTopOffset: androidx.compose.ui.unit.Dp,
    ) {
        val orientation = Hud2dLayoutOrientation.fromViewport(viewportWidthDp.value, viewportHeightDp.value)
        val reportedSizesDp = androidx.compose.runtime.mutableStateMapOf<Hud2dClusterId, Pair<Float, Float>>()
        val customSettings = HudOverlayLayoutSettings.DEFAULT.withClusterPosition(
            clusterId = Hud2dClusterId.MINIMAP,
            position = Hud2dClusterPosition(0f, 1f),
            orientation = orientation,
        )
        val topStartEndPadding = 72.dp
        val computedObstacles = LinkedHashMap<Hud2dClusterId, HudRect>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val uncustomizedIds = listOf(
                    Hud2dClusterId.TOP_ESSENTIALS,
                    Hud2dClusterId.PERF_LAG,
                    Hud2dClusterId.MOVEMENT_PAD,
                    Hud2dClusterId.ACTION_CLUSTER,
                    Hud2dClusterId.CHAT_BAR,
                )
                computedObstacles.clear()
                val fixedObstacles = uncustomizedIds.map { clusterId ->
                    val measured = reportedSizesDp[clusterId]
                    val rect = WorldHudSlotLayout.computeDefaultClusterBounds(
                        clusterId = clusterId,
                        viewportWidthDp = viewportWidthDp.value,
                        viewportHeightDp = viewportHeightDp.value,
                        clusterWidthDp = measured?.first?.takeIf { it > 0f } ?: 48f,
                        clusterHeightDp = measured?.second?.takeIf { it > 0f } ?: 48f,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        topStartEndPaddingDp = topStartEndPadding.value,
                        perfLagTopOffsetDp = perfLagTopOffset.value,
                        perfLagEndPaddingDp = topStartEndPadding.value,
                        minimapTopClearanceDp = minimapTopClearance.value,
                        hudBottomClearanceDp = hudBottomClearance.value,
                    )
                    computedObstacles[clusterId] = rect
                    rect
                }
                val minimapSize = reportedSizesDp[Hud2dClusterId.MINIMAP]
                val resolved = WorldHudSlotLayout.solve2dClusterLayout(
                    viewportWidthDp = viewportWidthDp.value,
                    viewportHeightDp = viewportHeightDp.value,
                    clusters = listOf(
                        WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                            clusterId = Hud2dClusterId.MINIMAP,
                            widthDp = (minimapSize?.first ?: 48f).coerceAtLeast(48f),
                            heightDp = (minimapSize?.second ?: 48f).coerceAtLeast(48f),
                            customPosition = customSettings.clusterPositionFor(Hud2dClusterId.MINIMAP, orientation),
                        ),
                    ),
                    layoutSettings = customSettings,
                    fixedObstacles = fixedObstacles,
                )

                Box(modifier = Modifier.size(width = viewportWidthDp, height = viewportHeightDp)) {
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.TOP_ESSENTIALS,
                        editMode = false,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = customSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopStart,
                        defaultModeModifier = Modifier.padding(start = 8.dp, top = 8.dp, end = topStartEndPadding),
                        onContentSizeMeasured = { w, h -> reportedSizesDp[Hud2dClusterId.TOP_ESSENTIALS] = w to h },
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(modifier = Modifier.size(width = 180.dp, height = 48.dp).testTag("default_top_essentials"))
                    }
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.PERF_LAG,
                        editMode = false,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = customSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopStart,
                        defaultModeModifier = Modifier.padding(start = 8.dp, top = perfLagTopOffset, end = topStartEndPadding),
                        onContentSizeMeasured = { w, h -> reportedSizesDp[Hud2dClusterId.PERF_LAG] = w to h },
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(modifier = Modifier.size(width = 140.dp, height = 52.dp).testTag("default_perf_lag"))
                    }
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.MOVEMENT_PAD,
                        editMode = false,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = customSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.BottomStart,
                        defaultModeModifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = hudBottomClearance),
                        onContentSizeMeasured = { w, h -> reportedSizesDp[Hud2dClusterId.MOVEMENT_PAD] = w to h },
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(modifier = Modifier.size(width = 108.dp, height = 100.dp).testTag("default_movement_pad"))
                    }
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.ACTION_CLUSTER,
                        editMode = false,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = customSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.BottomEnd,
                        defaultModeModifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = hudBottomClearance),
                        onContentSizeMeasured = { w, h -> reportedSizesDp[Hud2dClusterId.ACTION_CLUSTER] = w to h },
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(modifier = Modifier.size(width = 100.dp, height = 88.dp).testTag("default_action_cluster"))
                    }
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.CHAT_BAR,
                        editMode = false,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = customSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.BottomCenter,
                        defaultModeModifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
                        onContentSizeMeasured = { w, h -> reportedSizesDp[Hud2dClusterId.CHAT_BAR] = w to h },
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(modifier = Modifier.size(width = 280.dp, height = 48.dp).testTag("default_chat_bar"))
                    }
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.MINIMAP,
                        editMode = false,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = customSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopEnd,
                        resolvedBoundsOverride = resolved[Hud2dClusterId.MINIMAP]?.bounds,
                        onContentSizeMeasured = { w, h -> reportedSizesDp[Hud2dClusterId.MINIMAP] = w to h },
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(modifier = Modifier.size(width = 104.dp, height = 76.dp).testTag("custom_minimap"))
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val tagByCluster = mapOf(
            Hud2dClusterId.TOP_ESSENTIALS to "default_top_essentials",
            Hud2dClusterId.PERF_LAG to "default_perf_lag",
            Hud2dClusterId.MOVEMENT_PAD to "default_movement_pad",
            Hud2dClusterId.ACTION_CLUSTER to "default_action_cluster",
            Hud2dClusterId.CHAT_BAR to "default_chat_bar",
        )
        val customBounds = composeRule.onNodeWithTag("custom_minimap").getUnclippedBoundsInRoot()
        val customRect = HudRect(
            left = customBounds.left.value,
            top = customBounds.top.value,
            right = customBounds.right.value,
            bottom = customBounds.bottom.value,
        )

        for ((clusterId, tag) in tagByCluster) {
            val rendered = composeRule.onNodeWithTag(tag).getUnclippedBoundsInRoot()
            val expected = computedObstacles.getValue(clusterId)
            assertEquals("$clusterId left must match rendered default bounds", rendered.left.value, expected.left, 1.5f)
            assertEquals("$clusterId top must match rendered default bounds", rendered.top.value, expected.top, 1.5f)
            assertEquals("$clusterId right must match rendered default bounds", rendered.right.value, expected.right, 1.5f)
            assertEquals("$clusterId bottom must match rendered default bounds", rendered.bottom.value, expected.bottom, 1.5f)
            val renderedRect = HudRect(
                left = rendered.left.value,
                top = rendered.top.value,
                right = rendered.right.value,
                bottom = rendered.bottom.value,
            )
            assertTrue(
                "Customized MINIMAP ($customRect) must have zero overlap with uncustomized $clusterId ($renderedRect)",
                !customRect.overlaps(renderedRect),
            )
        }
    }

    @Test
    fun editModeBannerObstacleKeepsSolvedClustersClearOfResetAndDoneButtons() {
        val viewportWidthDp = 360.dp
        val viewportHeightDp = 740.dp
        val hudTopClearance = 64.dp
        val customSettings = HudOverlayLayoutSettings.DEFAULT.withClusterPosition(
            Hud2dClusterId.MINIMAP,
            Hud2dClusterPosition(0.5f, 1f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS),
        )
        var measuredBannerHeightPx by mutableIntStateOf(0)
        var resetClicked = false
        var doneClicked = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val density = androidx.compose.ui.platform.LocalDensity.current
                val topBannerLayout = computeTopBannerSlotLayout(
                    viewportWidthDp = viewportWidthDp,
                    minimapVisible = true,
                    minimapWidthDp = 120.dp,
                )
                val bannerObstacle = WorldHudSlotLayout.computeTopBannerBounds(
                    viewportWidthDp = viewportWidthDp.value,
                    viewportHeightDp = viewportHeightDp.value,
                    hudTopClearanceDp = hudTopClearance.value,
                    topBannerLayout = topBannerLayout,
                    measuredBannerHeightDp = with(density) { measuredBannerHeightPx.toDp().value },
                )
                val resolved = WorldHudSlotLayout.solve2dClusterLayout(
                    viewportWidthDp = viewportWidthDp.value,
                    viewportHeightDp = viewportHeightDp.value,
                    clusters = listOf(
                        WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                            clusterId = Hud2dClusterId.MINIMAP,
                            widthDp = 120.dp.value,
                            heightDp = 96.dp.value,
                            customPosition = customSettings.clusterPositions[Hud2dClusterId.MINIMAP],
                        ),
                    ),
                    layoutSettings = customSettings,
                    fixedObstacles = listOf(bannerObstacle),
                )

                Box(modifier = Modifier.size(width = viewportWidthDp, height = viewportHeightDp)) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = hudTopClearance, start = 12.dp, end = topBannerLayout.endPaddingDp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Box(
                            modifier = Modifier
                                .widthIn(max = topBannerLayout.maxWidthDp)
                                .onSizeChanged { measuredBannerHeightPx = it.height },
                        ) {
                            Hud2dLayoutEditBanner(
                                hasCustomPositions = true,
                                onResetLayout = { resetClicked = true },
                                onDone = { doneClicked = true },
                            )
                        }
                    }

                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.MINIMAP,
                        editMode = true,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = customSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopEnd,
                        resolvedBoundsOverride = resolved[Hud2dClusterId.MINIMAP]?.bounds,
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 120.dp, height = 96.dp)
                                .testTag("edit_mode_minimap_content"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val minimapBounds = composeRule.onNodeWithTag("edit_mode_minimap_content", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val resetBounds = composeRule.onNodeWithTag("world_hud_2d_edit_reset").getUnclippedBoundsInRoot()
        val doneBounds = composeRule.onNodeWithTag("world_hud_2d_edit_done").getUnclippedBoundsInRoot()
        val minimapRect = HudRect(
            left = minimapBounds.left.value,
            top = minimapBounds.top.value,
            right = minimapBounds.right.value,
            bottom = minimapBounds.bottom.value,
        )
        val resetRect = HudRect(
            left = resetBounds.left.value,
            top = resetBounds.top.value,
            right = resetBounds.right.value,
            bottom = resetBounds.bottom.value,
        )
        val doneRect = HudRect(
            left = doneBounds.left.value,
            top = doneBounds.top.value,
            right = doneBounds.right.value,
            bottom = doneBounds.bottom.value,
        )

        assertTrue("Solved cluster ($minimapRect) must not overlap Edit Mode Reset button ($resetRect)", !minimapRect.overlaps(resetRect))
        assertTrue("Solved cluster ($minimapRect) must not overlap Edit Mode Done button ($doneRect)", !minimapRect.overlaps(doneRect))

        composeRule.onNodeWithTag("world_hud_2d_edit_reset").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("world_hud_2d_edit_done").assertIsDisplayed().performClick()
        assertTrue("Reset button must remain clickable", resetClicked)
        assertTrue("Done button must remain clickable", doneClicked)
    }

    @Test
    fun disabledTelemetryOverlaysReportZeroPerfLagSizeAndDoNotPushCustomClusterOutOfUpperLeft() {
        val viewportWidthDp = 360.dp
        val viewportHeightDp = 740.dp
        val reportedSizesDp = androidx.compose.runtime.mutableStateMapOf<Hud2dClusterId, Pair<Float, Float>>()
        val targetPos = Hud2dClusterPosition(0f, 1f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS)
        val customSettings = HudOverlayLayoutSettings.DEFAULT.withClusterPosition(
            Hud2dClusterId.MINIMAP,
            targetPos,
        )
        val safeArea = WorldHudSlotLayout.compute2dSafeArea(viewportWidthDp.value, viewportHeightDp.value)
        val expectedCustomBounds = WorldHudSlotLayout.resolveClusterBounds(
            position = targetPos,
            clusterWidthDp = 120f,
            clusterHeightDp = 88f,
            safeArea = safeArea,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val fixedObstacles = buildList {
                    val topSize = reportedSizesDp[Hud2dClusterId.TOP_ESSENTIALS]
                    add(
                        WorldHudSlotLayout.computeDefaultClusterBounds(
                            clusterId = Hud2dClusterId.TOP_ESSENTIALS,
                            viewportWidthDp = viewportWidthDp.value,
                            viewportHeightDp = viewportHeightDp.value,
                            clusterWidthDp = topSize?.first?.takeIf { it > 0f } ?: 48f,
                            clusterHeightDp = topSize?.second?.takeIf { it > 0f } ?: 48f,
                            topStartEndPaddingDp = 72f,
                        ),
                    )
                    // Mirror solveActive2dClusterLayout: skip PERF_LAG when measured size is 0x0dp.
                    val perfSize = reportedSizesDp[Hud2dClusterId.PERF_LAG]
                    if (perfSize != null && perfSize.first > 0f && perfSize.second > 0f) {
                        add(
                            WorldHudSlotLayout.computeDefaultClusterBounds(
                                clusterId = Hud2dClusterId.PERF_LAG,
                                viewportWidthDp = viewportWidthDp.value,
                                viewportHeightDp = viewportHeightDp.value,
                                clusterWidthDp = perfSize.first,
                                clusterHeightDp = perfSize.second,
                                perfLagTopOffsetDp = 64f,
                                perfLagEndPaddingDp = 72f,
                            ),
                        )
                    }
                }
                val resolved = WorldHudSlotLayout.solve2dClusterLayout(
                    viewportWidthDp = viewportWidthDp.value,
                    viewportHeightDp = viewportHeightDp.value,
                    clusters = listOf(
                        WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                            clusterId = Hud2dClusterId.MINIMAP,
                            widthDp = 120f,
                            heightDp = 88f,
                            customPosition = targetPos,
                        ),
                    ),
                    layoutSettings = customSettings,
                    fixedObstacles = fixedObstacles,
                )

                Box(modifier = Modifier.size(width = viewportWidthDp, height = viewportHeightDp)) {
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.TOP_ESSENTIALS,
                        editMode = false,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = customSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopStart,
                        defaultModeModifier = Modifier.padding(start = 8.dp, top = 8.dp, end = 72.dp),
                        onContentSizeMeasured = { w, h -> reportedSizesDp[Hud2dClusterId.TOP_ESSENTIALS] = w to h },
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(modifier = Modifier.size(width = 180.dp, height = 48.dp))
                    }
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.PERF_LAG,
                        editMode = false,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = customSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopStart,
                        defaultModeModifier = Modifier.padding(start = 8.dp, top = 64.dp, end = 72.dp),
                        onContentSizeMeasured = { w, h -> reportedSizesDp[Hud2dClusterId.PERF_LAG] = w to h },
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        WorldStatsAndPerformanceOverlay(
                            perfMonitorEnabled = false,
                            showRenderStats = false,
                            latestWorldStatsFlow = kotlinx.coroutines.flow.MutableStateFlow(app.linkpoint.viewer.world.WorldStats()),
                            preloadTelemetryFlow = kotlinx.coroutines.flow.MutableStateFlow(app.linkpoint.core.scene.PredictivePreloadTelemetry()),
                            vramBudgetMb = 512,
                            developerMode = false,
                            onDisablePerfMonitor = {},
                            showLagMeter = false,
                        )
                    }
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.MINIMAP,
                        editMode = false,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = customSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopEnd,
                        resolvedBoundsOverride = resolved[Hud2dClusterId.MINIMAP]?.bounds,
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 120.dp, height = 88.dp)
                                .testTag("upper_left_custom_minimap"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val perfLagSize = reportedSizesDp[Hud2dClusterId.PERF_LAG]
        assertNotNull("PERF_LAG slot should report its measured size", perfLagSize)
        assertEquals("Disabled telemetry PERF_LAG must measure 0dp width", 0f, perfLagSize!!.first, 0.1f)
        assertEquals("Disabled telemetry PERF_LAG must measure 0dp height", 0f, perfLagSize.second, 0.1f)

        val minimapBounds = composeRule.onNodeWithTag("upper_left_custom_minimap").getUnclippedBoundsInRoot()
        assertEquals("Custom MINIMAP left must stay at requested upper-left slot", expectedCustomBounds.left, minimapBounds.left.value, 1.5f)
        assertEquals("Custom MINIMAP top must stay at requested upper-left slot", expectedCustomBounds.top, minimapBounds.top.value, 1.5f)
    }

    @Test
    fun prefsPersistsPortraitAndLandscapeProfilesIndependentlyAndPreservesLegacyPortrait() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs = Prefs(context)

        // Simulate upgrade from legacy app version that only wrote KEY_HUD_2D_CLUSTER_POSITIONS.
        val rawSp = context.getSharedPreferences(Prefs.PREFS_NAME, android.content.Context.MODE_PRIVATE)
        rawSp.edit()
            .putString(Prefs.KEY_HUD_2D_CLUSTER_POSITIONS, "minimap=0.0000,0.5000")
            .remove(Prefs.KEY_HUD_2D_CLUSTER_POSITIONS_LANDSCAPE)
            .commit()

        val upgraded = Prefs(context).hudOverlayLayoutSettings
        assertEquals(1, upgraded.clusterPositionsFor(Hud2dLayoutOrientation.PORTRAIT).size)
        assertEquals(
            0.5f,
            upgraded.clusterPositionFor(Hud2dClusterId.MINIMAP, Hud2dLayoutOrientation.PORTRAIT)!!.y,
            1e-3f,
        )
        assertTrue(upgraded.clusterPositionsFor(Hud2dLayoutOrientation.LANDSCAPE).isEmpty())

        // Editing landscape writes only to landscape key and leaves portrait intact.
        val withLandscape = upgraded
            .withClusterPosition(Hud2dClusterId.MINIMAP, Hud2dClusterPosition(1f, 0.1667f), Hud2dLayoutOrientation.LANDSCAPE)
            .withClusterPosition(Hud2dClusterId.CHAT_BAR, Hud2dClusterPosition(0.5f, 1f), Hud2dLayoutOrientation.LANDSCAPE)
        prefs.hudOverlayLayoutSettings = withLandscape

        val reloaded = Prefs(context).hudOverlayLayoutSettings
        assertEquals(1, reloaded.clusterPositionsFor(Hud2dLayoutOrientation.PORTRAIT).size)
        assertEquals(
            0f,
            reloaded.clusterPositionFor(Hud2dClusterId.MINIMAP, Hud2dLayoutOrientation.PORTRAIT)!!.x,
            1e-3f,
        )
        assertEquals(2, reloaded.clusterPositionsFor(Hud2dLayoutOrientation.LANDSCAPE).size)
        assertEquals(
            1f,
            reloaded.clusterPositionFor(Hud2dClusterId.MINIMAP, Hud2dLayoutOrientation.LANDSCAPE)!!.x,
            1e-3f,
        )
        assertEquals(
            0.5f,
            reloaded.clusterPositionFor(Hud2dClusterId.CHAT_BAR, Hud2dLayoutOrientation.LANDSCAPE)!!.x,
            1e-3f,
        )
        assertNotNull(rawSp.getString(Prefs.KEY_HUD_2D_CLUSTER_POSITIONS, null))
        assertNotNull(rawSp.getString(Prefs.KEY_HUD_2D_CLUSTER_POSITIONS_LANDSCAPE, null))

        // Verify landscape key is registered in PrefsKeyRegistry.
        val resolvedLandscape = PrefsKeyRegistry.resolve(Prefs.KEY_HUD_2D_CLUSTER_POSITIONS_LANDSCAPE)
        assertEquals(SettingsCategory.CONTROLS_AUDIO, resolvedLandscape?.category)

        // Clearing landscape leaves portrait persisted cleanly.
        prefs.hudOverlayLayoutSettings = reloaded.withClearedClusterPositions(Hud2dLayoutOrientation.LANDSCAPE)
        val afterLandscapeClear = Prefs(context).hudOverlayLayoutSettings
        assertEquals(1, afterLandscapeClear.clusterPositionsFor(Hud2dLayoutOrientation.PORTRAIT).size)
        assertTrue(afterLandscapeClear.clusterPositionsFor(Hud2dLayoutOrientation.LANDSCAPE).isEmpty())
    }

    @Test
    @Config(qualifiers = "w840dp-h1200dp-port")
    fun rotating360x800PortraitTo800x360LandscapeLoadsLandscapeProfileWithoutPortraitCollisionFallback() {
        val portraitCustomized = HudOverlayLayoutSettings.DEFAULT
            .withClusterPosition(Hud2dClusterId.MINIMAP, Hud2dClusterPosition(0f, 0.3333f), Hud2dLayoutOrientation.PORTRAIT)
            .withClusterPosition(Hud2dClusterId.CHAT_BAR, Hud2dClusterPosition(0f, 0.6667f), Hud2dLayoutOrientation.PORTRAIT)

        var viewportWidth by mutableStateOf(360.dp)
        var viewportHeight by mutableStateOf(800.dp)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val activeOrientation = Hud2dLayoutOrientation.fromViewport(viewportWidth.value, viewportHeight.value)
                val activePositions = portraitCustomized.clusterPositionsFor(activeOrientation)
                val resolved = if (activePositions.isEmpty()) {
                    emptyMap()
                } else {
                    WorldHudSlotLayout.solve2dClusterLayout(
                        viewportWidthDp = viewportWidth.value,
                        viewportHeightDp = viewportHeight.value,
                        clusters = listOf(
                            WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                                clusterId = Hud2dClusterId.MINIMAP,
                                widthDp = 120f,
                                heightDp = 120f,
                                customPosition = activePositions[Hud2dClusterId.MINIMAP],
                            ),
                            WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                                clusterId = Hud2dClusterId.CHAT_BAR,
                                widthDp = 240f,
                                heightDp = 72f,
                                customPosition = activePositions[Hud2dClusterId.CHAT_BAR],
                            ),
                        ),
                        layoutSettings = portraitCustomized,
                    )
                }
                Box(modifier = Modifier.size(width = viewportWidth, height = viewportHeight)) {
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.MINIMAP,
                        editMode = false,
                        viewportWidthDp = viewportWidth,
                        viewportHeightDp = viewportHeight,
                        layoutSettings = portraitCustomized,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopEnd,
                        resolvedBoundsOverride = resolved[Hud2dClusterId.MINIMAP]?.bounds,
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(modifier = Modifier.size(width = 120.dp, height = 120.dp).testTag("rot_minimap"))
                    }
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.CHAT_BAR,
                        editMode = false,
                        viewportWidthDp = viewportWidth,
                        viewportHeightDp = viewportHeight,
                        layoutSettings = portraitCustomized,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.BottomCenter,
                        resolvedBoundsOverride = resolved[Hud2dClusterId.CHAT_BAR]?.bounds,
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(modifier = Modifier.size(width = 240.dp, height = 72.dp).testTag("rot_chat_bar"))
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // In 360x800 portrait, MINIMAP is placed at custom x=0 (left edge).
        val portraitMinimapBounds = composeRule.onNodeWithTag("rot_minimap").getUnclippedBoundsInRoot()
        assertTrue(
            "In portrait, custom MINIMAP should be anchored near start edge (left=${portraitMinimapBounds.left.value}dp)",
            portraitMinimapBounds.left.value < 40f,
        )

        // Rotate to 800x360 landscape with no saved landscape profile: MINIMAP uses default TopEnd slot.
        composeRule.runOnIdle {
            viewportWidth = 800.dp
            viewportHeight = 360.dp
        }
        composeRule.waitForIdle()

        val landscapeMinimapBounds = composeRule.onNodeWithTag("rot_minimap").getUnclippedBoundsInRoot()
        val landscapeChatBounds = composeRule.onNodeWithTag("rot_chat_bar").getUnclippedBoundsInRoot()
        assertTrue(
            "In landscape with empty landscape profile, MINIMAP must use default TopEnd slot (left=${landscapeMinimapBounds.left.value}dp)",
            landscapeMinimapBounds.left.value > 600f,
        )
        assertTrue(
            "In landscape with empty landscape profile, CHAT_BAR must sit at default BottomCenter without portrait overlap fallback",
            landscapeChatBounds.top.value > 250f && landscapeChatBounds.left.value > 200f,
        )

        // Rotate back to 360x800 portrait: exact portrait custom placement is restored.
        composeRule.runOnIdle {
            viewportWidth = 360.dp
            viewportHeight = 800.dp
        }
        composeRule.waitForIdle()

        val restoredPortraitMinimapBounds = composeRule.onNodeWithTag("rot_minimap").getUnclippedBoundsInRoot()
        assertEquals(portraitMinimapBounds.left.value, restoredPortraitMinimapBounds.left.value, 1f)
        assertEquals(portraitMinimapBounds.top.value, restoredPortraitMinimapBounds.top.value, 1f)
    }

    @Test
    fun snapGridOverlayConsumesBackgroundTapsAndDragsWithoutLeakingToUnderlyingLayer() {
        var underlyingClicks = 0
        var underlyingDrags = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 400.dp, height = 600.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable { underlyingClicks++ }
                            .pointerInput(Unit) {
                                detectDragGestures(
                                    onDrag = { _, _ -> underlyingDrags++ },
                                )
                            }
                            .testTag("underlying_viewport_target"),
                    )
                    Hud2dSnapGridOverlay(
                        layoutSettings = HudOverlayLayoutSettings.DEFAULT,
                        activeDragGuide = null,
                    )
                }
            }
        }

        val gridNode = composeRule.onNodeWithTag("world_hud_2d_snap_grid_guide")
        val _ = gridNode.assertIsDisplayed()
        val _ = gridNode.performTouchInput { click() }
        val _ = gridNode.performTouchInput { swipeRight() }
        composeRule.waitForIdle()

        assertEquals("Snap grid scrim must block background clicks", 0, underlyingClicks)
        assertEquals("Snap grid scrim must block background drags", 0, underlyingDrags)
    }

    @Test
    fun clusterSlotBoxSuppressesInnerClicksAndSupportsWholeClusterBodyDragInEditMode() {
        var editMode by mutableStateOf(true)
        var innerButtonClicks = 0
        var committedPosition by mutableStateOf<Hud2dClusterPosition?>(null)
        val dragGuideEvents = mutableListOf<Hud2dActiveDragGuide?>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 400.dp, height = 800.dp)) {
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.TOP_ESSENTIALS,
                        editMode = editMode,
                        viewportWidthDp = 400.dp,
                        viewportHeightDp = 800.dp,
                        layoutSettings = HudOverlayLayoutSettings.DEFAULT,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopStart,
                        onCommitPosition = { _, pos -> committedPosition = pos },
                        onResetClusterPosition = {},
                        onDragGuideChange = { guide -> dragGuideEvents += guide },
                    ) {
                        Box(modifier = Modifier.size(width = 200.dp, height = 140.dp)) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(width = 64.dp, height = 48.dp)
                                    .clickable { innerButtonClicks++ }
                                    .testTag("inner_cluster_button"),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()

        // 1. Tapping a live control inside the cluster body must NOT fire in edit mode, and child semantics stay hidden.
        composeRule.onNodeWithTag("inner_cluster_button").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("inner_cluster_button", useUnmergedTree = true).performClick()
        composeRule.waitForIdle()
        assertEquals("Inner HUD control clicks must be suppressed during 2D edit mode", 0, innerButtonClicks)

        // 2. Dragging from the cluster body (bottom-right, well away from the TopStart handle) moves & snaps it.
        val dragSurface = composeRule.onNodeWithTag("world_hud_2d_drag_surface_${Hud2dClusterId.TOP_ESSENTIALS.key}")
        val _ = dragSurface.performTouchInput {
            swipe(
                start = Offset(width * 0.85f, height * 0.85f),
                end = Offset(width * 0.85f + 220f, height * 0.85f + 240f),
                durationMillis = 200L,
            )
        }
        composeRule.waitForIdle()

        assertTrue("Body drag must emit live snap guide updates", dragGuideEvents.any { it != null })
        assertEquals("Body drag must clear active drag guide on release", null, dragGuideEvents.lastOrNull())
        assertNotNull("Body drag must commit a snapped cluster position", committedPosition)
        val (col, row) = committedPosition!!.cellIndices()
        assertTrue(
            "Body drag must move cluster away from initial (0,0) cell (got $col,$row)",
            col > 0 || row > 0,
        )
        assertEquals("Body drag must not trigger inner HUD control clicks", 0, innerButtonClicks)

        // 3. Corner drag handle retains >= 48dp touch target and TalkBack nudge actions.
        val handle = composeRule.onNodeWithTag("world_hud_2d_drag_handle_${Hud2dClusterId.TOP_ESSENTIALS.key}")
        val _ = handle
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val customActions = handle.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertTrue("Handle must preserve TalkBack custom actions", customActions.isNotEmpty())

        // 4. Exiting edit mode restores normal inner control interaction.
        composeRule.runOnUiThread { editMode = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("inner_cluster_button").performClick()
        composeRule.waitForIdle()
        assertEquals("Inner HUD control clicks must work normally after exiting 2D edit mode", 1, innerButtonClicks)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun collisionShiftedMinimapDisplaysResolvedBadgeAndMovesOnFirstTalkBackAndDpadLeftNudge() {
        val viewportWidthDp = 390.dp
        val viewportHeightDp = 844.dp
        val topEndBounds = HudRect(
            left = viewportWidthDp.value - 8f - 56f,
            top = 8f,
            right = viewportWidthDp.value - 8f,
            bottom = 8f + 48f,
        )
        var settings by mutableStateOf(
            HudOverlayLayoutSettings.DEFAULT.withClusterPosition(
                Hud2dClusterId.MINIMAP,
                Hud2dClusterPosition(1f, 0f), // cell (6,0)
            ),
        )
        val committedPositions = mutableListOf<Hud2dClusterPosition>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val resolved = WorldHudSlotLayout.solve2dClusterLayout(
                    viewportWidthDp = viewportWidthDp.value,
                    viewportHeightDp = viewportHeightDp.value,
                    clusters = listOf(
                        WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                            clusterId = Hud2dClusterId.MINIMAP,
                            widthDp = 168f,
                            heightDp = 120f,
                            customPosition = settings.clusterPositions[Hud2dClusterId.MINIMAP],
                        ),
                    ),
                    layoutSettings = settings,
                    protectedTopEndBounds = topEndBounds,
                )
                val minimapPlacement = resolved.getValue(Hud2dClusterId.MINIMAP)
                Box(modifier = Modifier.size(width = viewportWidthDp, height = viewportHeightDp)) {
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.MINIMAP,
                        editMode = true,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = settings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = topEndBounds,
                        defaultAlignment = Alignment.TopEnd,
                        resolvedBoundsOverride = minimapPlacement.bounds,
                        resolvedSnappedPositionOverride = minimapPlacement.snappedPosition,
                        onCommitPosition = { id, pos ->
                            committedPositions += pos
                            settings = settings.withClusterPosition(id, pos)
                        },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 168.dp, height = 120.dp)
                                .testTag("shifted_minimap_content"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val initialContentBounds = composeRule.onNodeWithTag("shifted_minimap_content", useUnmergedTree = true).getUnclippedBoundsInRoot()

        // Badge and TalkBack contentDescription must show resolved cell 4,0 (not stale 6,0).
        val _ = composeRule
            .onNodeWithTag("world_hud_2d_drag_handle_coords_${Hud2dClusterId.MINIMAP.key}", useUnmergedTree = true)
            .assertTextEquals("4,0")
        val handleNode = composeRule.onNodeWithTag("world_hud_2d_drag_handle_${Hud2dClusterId.MINIMAP.key}")
        val contentDesc = handleNode.fetchSemanticsNode().config[SemanticsProperties.ContentDescription].joinToString(" ")
        assertTrue("TalkBack description must announce resolved cell 4,0 (was '$contentDesc')", contentDesc.contains("4") && contentDesc.contains("0"))

        // 1. First Left nudge via D-pad moves immediately from (4,0) to (3,0) and visibly shifts left.
        val _ = handleNode.requestFocus()
        composeRule.waitForIdle()
        val _ = handleNode.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val _ = handleNode.performKeyInput { pressKey(Key.DirectionLeft) }
        composeRule.waitForIdle()

        assertEquals("First D-pad Left nudge must commit cell (3,0)", 3 to 0, committedPositions.last().cellIndices())
        val afterDpadBounds = composeRule.onNodeWithTag("shifted_minimap_content", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(
            "D-pad Left nudge must visibly move MINIMAP left (before=${initialContentBounds.left}, after=${afterDpadBounds.left})",
            afterDpadBounds.left < initialContentBounds.left - 1.dp,
        )
        val _ = composeRule
            .onNodeWithTag("world_hud_2d_drag_handle_coords_${Hud2dClusterId.MINIMAP.key}", useUnmergedTree = true)
            .assertTextEquals("3,0")

        // 2. Reset back to (6,0) and verify TalkBack custom Left nudge also commits (3,0) on first action.
        composeRule.runOnUiThread {
            settings = HudOverlayLayoutSettings.DEFAULT.withClusterPosition(
                Hud2dClusterId.MINIMAP,
                Hud2dClusterPosition(1f, 0f),
            )
        }
        composeRule.waitForIdle()
        val customActions = handleNode.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val nudgeLeft = customActions.firstOrNull { it.label.contains("left", ignoreCase = true) }
        assertNotNull("Drag handle must expose TalkBack nudge-left action", nudgeLeft)
        composeRule.runOnIdle {
            assertTrue(nudgeLeft!!.action())
        }
        composeRule.waitForIdle()
        assertEquals("First TalkBack Left nudge must commit cell (3,0)", 3 to 0, committedPositions.last().cellIndices())
        val _ = composeRule
            .onNodeWithTag("world_hud_2d_drag_handle_coords_${Hud2dClusterId.MINIMAP.key}", useUnmergedTree = true)
            .assertTextEquals("3,0")
    }

    @Test
    fun compactRightAlignedClusterKeepsHandleDragSurfaceAndBadgeInsideSafeAreaWithZeroExitShift() {
        val viewportWidthDp = 390.dp
        val viewportHeightDp = 844.dp
        val safeArea = WorldHudSlotLayout.compute2dSafeArea(viewportWidthDp.value, viewportHeightDp.value)
        var editMode by mutableStateOf(true)
        val settings = HudOverlayLayoutSettings.DEFAULT.withClusterPosition(
            Hud2dClusterId.ACTION_CLUSTER,
            Hud2dClusterPosition(1f, 5f / HudOverlayLayoutSettings.DEFAULT_GRID_ROWS),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = viewportWidthDp, height = viewportHeightDp)) {
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.ACTION_CLUSTER,
                        editMode = editMode,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = settings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.BottomEnd,
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 64.dp, height = 56.dp)
                                .testTag("compact_right_cluster_content"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()

        val contentEditBounds = composeRule.onNodeWithTag("compact_right_cluster_content", useUnmergedTree = true).getUnclippedBoundsInRoot()
        val dragSurfaceBounds = composeRule
            .onNodeWithTag("world_hud_2d_drag_surface_${Hud2dClusterId.ACTION_CLUSTER.key}")
            .getUnclippedBoundsInRoot()
        val handleNode = composeRule.onNodeWithTag("world_hud_2d_drag_handle_${Hud2dClusterId.ACTION_CLUSTER.key}")
        val _ = handleNode
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val handleBounds = handleNode.getUnclippedBoundsInRoot()
        val badgeBounds = composeRule
            .onNodeWithTag("world_hud_2d_drag_handle_coords_${Hud2dClusterId.ACTION_CLUSTER.key}", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextEquals("6,5")
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Drag surface right (${dragSurfaceBounds.right}) must stay within resolved content right (${contentEditBounds.right})",
            dragSurfaceBounds.right.value <= contentEditBounds.right.value + 0.5f,
        )
        assertTrue(
            "Drag handle right (${handleBounds.right}) must stay strictly within safeArea.right (${safeArea.right})",
            handleBounds.right.value <= safeArea.right + 0.5f,
        )
        assertTrue(
            "Drag handle left (${handleBounds.left}) must stay within safeArea.left (${safeArea.left})",
            handleBounds.left.value >= safeArea.left - 0.5f,
        )
        assertTrue(
            "Coordinate badge right (${badgeBounds.right}) must stay strictly within safeArea.right (${safeArea.right})",
            badgeBounds.right.value <= safeArea.right + 0.5f,
        )

        // Exiting edit mode must cause zero horizontal or vertical shift for right-aligned clusters.
        composeRule.runOnUiThread { editMode = false }
        composeRule.waitForIdle()
        val contentPostExitBounds = composeRule.onNodeWithTag("compact_right_cluster_content").getUnclippedBoundsInRoot()
        assertEquals(
            "Right-aligned cluster left edge must not shift on edit exit",
            contentEditBounds.left.value,
            contentPostExitBounds.left.value,
            0.5f,
        )
        assertEquals(
            "Right-aligned cluster top edge must not shift on edit exit",
            contentEditBounds.top.value,
            contentPostExitBounds.top.value,
            0.5f,
        )
    }

    @Test
    fun rtlGridUsesPhysicalResolvedBoundsAndHandleExpandsInward() {
        val viewportWidthDp = 390.dp
        val viewportHeightDp = 844.dp
        val safe = WorldHudSlotLayout.compute2dSafeArea(viewportWidthDp.value, viewportHeightDp.value)
        var position by mutableStateOf(Hud2dClusterPosition(1f, 0.5f))

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Box(Modifier.size(width = viewportWidthDp, height = viewportHeightDp).testTag("rtl_grid_root")) {
                        Hud2dClusterSlotBox(
                            clusterId = Hud2dClusterId.ACTION_CLUSTER,
                            editMode = true,
                            viewportWidthDp = viewportWidthDp,
                            viewportHeightDp = viewportHeightDp,
                            layoutSettings = HudOverlayLayoutSettings.DEFAULT.withClusterPosition(
                                Hud2dClusterId.ACTION_CLUSTER,
                                position,
                            ),
                            thumbstickPlacement = ThumbstickPlacement.LEFT,
                            protectedTopEndBounds = null,
                            defaultAlignment = Alignment.BottomEnd,
                            onCommitPosition = { _, _ -> },
                            onResetClusterPosition = {},
                            onDragGuideChange = {},
                        ) {
                            Box(Modifier.size(width = 64.dp, height = 56.dp).testTag("rtl_cluster_content"))
                        }
                    }
                }
            }
        }

        fun assertPhysicalPlacement(x: Float) {
            val rootBounds = composeRule.onNodeWithTag("rtl_grid_root").getUnclippedBoundsInRoot()
            val content = composeRule.onNodeWithTag("rtl_cluster_content", useUnmergedTree = true).getUnclippedBoundsInRoot()
            val expected = WorldHudSlotLayout.resolveClusterBounds(
                position = Hud2dClusterPosition(x, 0.5f),
                clusterWidthDp = 64f,
                clusterHeightDp = 56f,
                safeArea = safe,
            )
            assertEquals(expected.left, (content.left - rootBounds.left).value, 1f)
            assertEquals(expected.right, (content.right - rootBounds.left).value, 1f)
            val handle = composeRule.onNodeWithTag("world_hud_2d_drag_handle_${Hud2dClusterId.ACTION_CLUSTER.key}")
                .getUnclippedBoundsInRoot()
            assertTrue((handle.left - rootBounds.left).value >= safe.left - 1f)
            assertTrue((handle.right - rootBounds.left).value <= safe.right + 1f)
        }
        composeRule.waitForIdle()
        assertPhysicalPlacement(1f)
        composeRule.runOnUiThread { position = Hud2dClusterPosition(0f, 0.5f) }
        composeRule.waitForIdle()
        assertPhysicalPlacement(0f)
    }

    @Test
    fun draggingWideClusterEmitsPreviewBoundsMatchingResolveClusterBounds() {
        val viewportWidthDp = 390.dp
        val viewportHeightDp = 844.dp
        val safeArea = WorldHudSlotLayout.compute2dSafeArea(viewportWidthDp.value, viewportHeightDp.value)
        val emittedGuides = mutableListOf<Hud2dActiveDragGuide>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = viewportWidthDp, height = viewportHeightDp)) {
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.CHAT_BAR,
                        editMode = true,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = HudOverlayLayoutSettings.DEFAULT,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.BottomCenter,
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = { guide -> if (guide != null) emittedGuides += guide },
                    ) {
                        Box(modifier = Modifier.size(width = 320.dp, height = 52.dp))
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val dragSurface = composeRule.onNodeWithTag("world_hud_2d_drag_surface_${Hud2dClusterId.CHAT_BAR.key}")
        val _ = dragSurface.performTouchInput {
            swipe(
                start = Offset(width * 0.5f, height * 0.5f),
                end = Offset(width * 0.5f + 80f, height * 0.5f - 180f),
                durationMillis = 150L,
            )
        }
        composeRule.waitForIdle()

        assertTrue("Dragging CHAT_BAR must emit active drag guides", emittedGuides.isNotEmpty())
        val lastGuide = emittedGuides.last()
        assertNotNull("Active drag guide must carry resolved previewBounds", lastGuide.previewBounds)
        val expectedBounds = WorldHudSlotLayout.resolveClusterBounds(
            position = lastGuide.snappedPosition,
            clusterWidthDp = lastGuide.clusterWidthDp,
            clusterHeightDp = lastGuide.clusterHeightDp,
            safeArea = safeArea,
        )
        val geometry = resolveHud2dSnapGuideGeometry(lastGuide, safeArea)
        assertEquals(expectedBounds.left, geometry.crosshairXDp, 1f)
        assertEquals(expectedBounds.top, geometry.crosshairYDp, 1f)
        assertEquals(expectedBounds.right, geometry.highlightBoundsDp.right, 1f)
        assertEquals(expectedBounds.bottom, geometry.highlightBoundsDp.bottom, 1f)
    }

    @Test
    fun draggingClusterOverOccupiedSiblingPreviewsAndCommitsSolverResolvedBounds() {
        val viewportWidthDp = 390.dp
        val viewportHeightDp = 844.dp
        val safeArea = WorldHudSlotLayout.compute2dSafeArea(viewportWidthDp.value, viewportHeightDp.value)
        val emittedGuides = mutableListOf<Hud2dActiveDragGuide>()
        var activeGuide by mutableStateOf<Hud2dActiveDragGuide?>(null)
        var layoutSettings by mutableStateOf(
            HudOverlayLayoutSettings.DEFAULT
                .withClusterPosition(Hud2dClusterId.TOP_ESSENTIALS, Hud2dClusterPosition(0f, 0f))
                .withClusterPosition(Hud2dClusterId.MINIMAP, Hud2dClusterPosition(0.5f, 0.5f)),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val positions = layoutSettings.clusterPositionsFor(Hud2dLayoutOrientation.PORTRAIT)
                val specs = listOf(
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                        clusterId = Hud2dClusterId.TOP_ESSENTIALS,
                        widthDp = 140f,
                        heightDp = 64f,
                        customPosition = positions[Hud2dClusterId.TOP_ESSENTIALS],
                    ),
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                        clusterId = Hud2dClusterId.MINIMAP,
                        widthDp = 120f,
                        heightDp = 120f,
                        customPosition = positions[Hud2dClusterId.MINIMAP],
                    ),
                )
                val solved = WorldHudSlotLayout.solve2dClusterLayout(
                    viewportWidthDp = viewportWidthDp.value,
                    viewportHeightDp = viewportHeightDp.value,
                    clusters = specs,
                    layoutSettings = layoutSettings,
                )
                val previewContext = WorldHudSlotLayout.Hud2dDragPreviewContext(
                    viewportWidthDp = viewportWidthDp.value,
                    viewportHeightDp = viewportHeightDp.value,
                    safeArea = safeArea,
                    clusters = specs,
                    resolvedSiblingBounds = solved.mapValues { (_, p) -> p.bounds },
                    layoutSettings = layoutSettings,
                )

                Box(modifier = Modifier.size(width = viewportWidthDp, height = viewportHeightDp)) {
                    Hud2dSnapGridOverlay(
                        layoutSettings = layoutSettings,
                        activeDragGuide = activeGuide,
                    )
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.TOP_ESSENTIALS,
                        editMode = true,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = layoutSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopStart,
                        resolvedBoundsOverride = solved[Hud2dClusterId.TOP_ESSENTIALS]?.bounds,
                        resolvedSnappedPositionOverride = solved[Hud2dClusterId.TOP_ESSENTIALS]?.snappedPosition,
                        dragPreviewContext = previewContext,
                        onCommitPosition = { id, pos ->
                            layoutSettings = layoutSettings.withClusterPosition(id, pos, Hud2dLayoutOrientation.PORTRAIT)
                        },
                        onResetClusterPosition = {},
                        onDragGuideChange = { guide ->
                            activeGuide = guide
                            if (guide != null) emittedGuides += guide
                        },
                    ) {
                        Box(modifier = Modifier.size(width = 140.dp, height = 64.dp))
                    }
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.MINIMAP,
                        editMode = true,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = layoutSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopEnd,
                        resolvedBoundsOverride = solved[Hud2dClusterId.MINIMAP]?.bounds,
                        resolvedSnappedPositionOverride = solved[Hud2dClusterId.MINIMAP]?.snappedPosition,
                        dragPreviewContext = previewContext,
                        onCommitPosition = { id, pos ->
                            layoutSettings = layoutSettings.withClusterPosition(id, pos, Hud2dLayoutOrientation.PORTRAIT)
                        },
                        onResetClusterPosition = {},
                        onDragGuideChange = { guide ->
                            activeGuide = guide
                            if (guide != null) emittedGuides += guide
                        },
                    ) {
                        Box(modifier = Modifier.size(width = 120.dp, height = 120.dp))
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val topEssentialsBounds = composeRule
            .onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.TOP_ESSENTIALS.key}")
            .getUnclippedBoundsInRoot()
        val topEssentialsRect = HudRect(
            left = topEssentialsBounds.left.value,
            top = topEssentialsBounds.top.value,
            right = topEssentialsBounds.right.value,
            bottom = topEssentialsBounds.bottom.value,
        )

        // Drag MINIMAP up and left directly onto TOP_ESSENTIALS at (0, 0).
        val minimapDragSurface = composeRule.onNodeWithTag("world_hud_2d_drag_surface_${Hud2dClusterId.MINIMAP.key}")
        val _ = minimapDragSurface.performTouchInput {
            swipe(
                start = Offset(width * 0.5f, height * 0.5f),
                end = Offset(width * 0.5f - 600f, height * 0.5f - 1200f),
                durationMillis = 200L,
            )
        }
        composeRule.waitForIdle()

        assertTrue("Dragging MINIMAP must emit active drag guides", emittedGuides.isNotEmpty())
        val finalGuide = emittedGuides.last()
        val finalPreview = finalGuide.previewBounds
        assertNotNull("Final drag guide must contain solver-resolved previewBounds", finalPreview)
        assertTrue(
            "Dragging MINIMAP onto TOP_ESSENTIALS must trigger collision deflection cue",
            finalGuide.wasDeflected,
        )
        assertFalse(
            "Solver-resolved previewBounds must not overlap occupied TOP_ESSENTIALS sibling",
            finalPreview!!.overlaps(topEssentialsRect),
        )

        // Post-recomposition rendered bounds of MINIMAP must match final previewBounds within 0.5dp.
        val postDropBounds = composeRule
            .onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.MINIMAP.key}")
            .getUnclippedBoundsInRoot()
        assertEquals("Post-drop left must equal final previewBounds.left", finalPreview.left, postDropBounds.left.value, 0.5f)
        assertEquals("Post-drop top must equal final previewBounds.top", finalPreview.top, postDropBounds.top.value, 0.5f)
        assertEquals("Post-drop right must equal final previewBounds.right", finalPreview.right, postDropBounds.right.value, 0.5f)
        assertEquals("Post-drop bottom must equal final previewBounds.bottom", finalPreview.bottom, postDropBounds.bottom.value, 0.5f)
    }

    @Test
    fun enteringAndExitingEditModeWithEditBannerKeepsUpperCenterClusterBoundsIdentical() {
        val viewportWidthDp = 412.dp
        val viewportHeightDp = 915.dp
        val topBannerLayout = TopBannerSlotLayout(maxWidthDp = 280.dp, endPaddingDp = 88.dp)
        var editMode by mutableStateOf(true)
        val layoutSettings = HudOverlayLayoutSettings.DEFAULT.withClusterPosition(
            clusterId = Hud2dClusterId.CHAT_BAR,
            position = Hud2dClusterPosition(0.5f, 0f),
            orientation = Hud2dLayoutOrientation.PORTRAIT,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val activeTopBanner = if (editMode) TopCenterBannerKind.HUD_2D_LAYOUT_EDIT else null
                val fixedObstacles = listOfNotNull(
                    WorldHudSlotLayout.resolveTopBannerFixedObstacle(
                        activeTopBanner = activeTopBanner,
                        isOneHandedActive = false,
                        topBannerLayout = topBannerLayout,
                        viewportWidthDp = viewportWidthDp.value,
                        viewportHeightDp = viewportHeightDp.value,
                        hudTopClearanceDp = 66f,
                        measuredBannerHeightDp = 76f,
                    ),
                )
                val specs = listOf(
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                        clusterId = Hud2dClusterId.CHAT_BAR,
                        widthDp = 180f,
                        heightDp = 52f,
                        customPosition = layoutSettings.clusterPositionFor(
                            Hud2dClusterId.CHAT_BAR,
                            Hud2dLayoutOrientation.PORTRAIT,
                        ),
                    ),
                )
                val solved = WorldHudSlotLayout.solve2dClusterLayout(
                    viewportWidthDp = viewportWidthDp.value,
                    viewportHeightDp = viewportHeightDp.value,
                    clusters = specs,
                    layoutSettings = layoutSettings,
                    fixedObstacles = fixedObstacles,
                )

                Box(modifier = Modifier.size(width = viewportWidthDp, height = viewportHeightDp)) {
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.CHAT_BAR,
                        editMode = editMode,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = layoutSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.BottomCenter,
                        resolvedBoundsOverride = solved[Hud2dClusterId.CHAT_BAR]?.bounds,
                        resolvedSnappedPositionOverride = solved[Hud2dClusterId.CHAT_BAR]?.snappedPosition,
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 180.dp, height = 52.dp)
                                .testTag("upper_center_chat_content"),
                        )
                    }
                    if (editMode) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopCenter)
                                .padding(top = 66.dp),
                        ) {
                            Hud2dLayoutEditBanner(
                                hasCustomPositions = true,
                                onResetLayout = {},
                                onDone = { editMode = false },
                                orientation = Hud2dLayoutOrientation.PORTRAIT,
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val editBounds = composeRule.onNodeWithTag("upper_center_chat_content", useUnmergedTree = true).getUnclippedBoundsInRoot()

        val _ = composeRule.onNodeWithTag("world_hud_2d_edit_done").performClick()
        composeRule.waitForIdle()

        val liveBounds = composeRule.onNodeWithTag("upper_center_chat_content").getUnclippedBoundsInRoot()
        assertEquals("Upper-center left must not jump on edit exit", editBounds.left.value, liveBounds.left.value, 0.5f)
        assertEquals("Upper-center top must not jump on edit exit", editBounds.top.value, liveBounds.top.value, 0.5f)
        assertEquals("Upper-center right must not jump on edit exit", editBounds.right.value, liveBounds.right.value, 0.5f)
        assertEquals("Upper-center bottom must not jump on edit exit", editBounds.bottom.value, liveBounds.bottom.value, 0.5f)
    }

    @Test
    fun editBannerDetectsDragOverlapAndKeepsDoneAndResetReachableAfterDrop() {
        val bannerBounds = HudRect(left = 66f, top = 66f, right = 346f, bottom = 142f)
        val overlappingGuide = Hud2dActiveDragGuide(
            clusterId = Hud2dClusterId.CHAT_BAR,
            snappedPosition = Hud2dClusterPosition(0.5f, 0f),
            clusterWidthDp = 160f,
            clusterHeightDp = 52f,
            previewBounds = HudRect(left = 120f, top = 80f, right = 280f, bottom = 132f),
        )
        val clearGuide = Hud2dActiveDragGuide(
            clusterId = Hud2dClusterId.CHAT_BAR,
            snappedPosition = Hud2dClusterPosition(0.5f, 1f),
            clusterWidthDp = 160f,
            clusterHeightDp = 52f,
            previewBounds = HudRect(left = 120f, top = 700f, right = 280f, bottom = 752f),
        )

        assertTrue(
            "Overlapping active drag must trigger edit banner dimming",
            isHud2dDragOverlappingBanner(overlappingGuide, bannerBounds),
        )
        assertFalse(
            "Non-overlapping active drag must not dim edit banner",
            isHud2dDragOverlappingBanner(clearGuide, bannerBounds),
        )
        assertFalse(
            "Null active drag must not dim edit banner",
            isHud2dDragOverlappingBanner(null, bannerBounds),
        )

        var activeGuide by mutableStateOf<Hud2dActiveDragGuide?>(overlappingGuide)
        var doneCount = 0
        var resetCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 412.dp, height = 915.dp)) {
                    Hud2dLayoutEditBanner(
                        hasCustomPositions = true,
                        onResetLayout = { resetCount += 1 },
                        onDone = { doneCount += 1 },
                        orientation = Hud2dLayoutOrientation.PORTRAIT,
                        dimmedForDragOverlap = isHud2dDragOverlappingBanner(activeGuide, bannerBounds),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_hud_2d_edit_bar").assertIsDisplayed()

        // Release drag -> banner restores full opacity and Done/Reset remain >= 48dp and clickable.
        activeGuide = null
        composeRule.waitForIdle()

        val resetBtn = composeRule.onNodeWithTag("world_hud_2d_edit_reset")
        val doneBtn = composeRule.onNodeWithTag("world_hud_2d_edit_done")
        val _ = resetBtn.assertIsDisplayed().assertIsEnabled().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val _ = doneBtn.assertIsDisplayed().assertIsEnabled().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        val _ = resetBtn.performClick()
        val _ = doneBtn.performClick()
        composeRule.waitForIdle()

        assertEquals("Reset button must remain reachable after drop", 1, resetCount)
        assertEquals("Done button must remain reachable after drop", 1, doneCount)
    }

    @Test
    fun editBannerAlphaRemainsOpaqueInWireframeChromeAndDimsInStandardChrome() {
        assertEquals(
            "Wireframe chrome must keep edit banner opaque during drag overlap",
            1f,
            resolveHud2dEditBannerAlpha(dimmedForDragOverlap = true, usesWireframeChrome = true),
            0f,
        )
        assertEquals(
            "Standard chrome must dim edit banner during drag overlap",
            HUD_2D_EDIT_BANNER_DRAG_OVERLAP_ALPHA,
            resolveHud2dEditBannerAlpha(dimmedForDragOverlap = true, usesWireframeChrome = false),
            0f,
        )
        assertEquals(
            "Non-overlapping drag must keep edit banner opaque in standard chrome",
            1f,
            resolveHud2dEditBannerAlpha(dimmedForDragOverlap = false, usesWireframeChrome = false),
            0f,
        )
        assertEquals(
            "Non-overlapping drag must keep edit banner opaque in wireframe chrome",
            1f,
            resolveHud2dEditBannerAlpha(dimmedForDragOverlap = false, usesWireframeChrome = true),
            0f,
        )
    }

    @Test
    fun suspendedCustomPositionsKeepsDefaultAlignmentWithoutDragHandlesInEditMode() {
        val narrowPaneWidthDp = 360.dp
        val narrowPaneHeightDp = 768.dp
        val savedLandscapePos = Hud2dClusterPosition(0f, 0f)
        val layoutSettings = HudOverlayLayoutSettings.DEFAULT.withClusterPosition(
            clusterId = Hud2dClusterId.CHAT_BAR,
            position = savedLandscapePos,
            orientation = Hud2dLayoutOrientation.LANDSCAPE,
        )
        var suspendCustomPositions by mutableStateOf(true)
        var commitCount = 0
        var resetCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = narrowPaneWidthDp, height = narrowPaneHeightDp)) {
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.CHAT_BAR,
                        editMode = true,
                        viewportWidthDp = narrowPaneWidthDp,
                        viewportHeightDp = narrowPaneHeightDp,
                        layoutSettings = layoutSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.BottomCenter,
                        defaultModeModifier = Modifier.padding(bottom = 12.dp),
                        suspendCustomPositions = suspendCustomPositions,
                        layoutOrientation = Hud2dLayoutOrientation.LANDSCAPE,
                        onCommitPosition = { _, _ -> commitCount++ },
                        onResetClusterPosition = { resetCount++ },
                        onDragGuideChange = {},
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 240.dp, height = 52.dp)
                                .testTag("suspended_chat_bar_content"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_hud_2d_drag_handle_${Hud2dClusterId.CHAT_BAR.key}").assertDoesNotExist()
        composeRule.onNodeWithTag("world_hud_2d_drag_surface_${Hud2dClusterId.CHAT_BAR.key}").assertDoesNotExist()
        val suspendedBounds = composeRule.onNodeWithTag("suspended_chat_bar_content").getUnclippedBoundsInRoot()
        assertTrue(
            "Suspended CHAT_BAR must remain in default bottom alignment during editMode (bottom=${suspendedBounds.bottom})",
            suspendedBounds.bottom.value >= narrowPaneHeightDp.value - 20f,
        )
        assertEquals("Suspended CHAT_BAR must not commit positions", 0, commitCount)
        assertEquals("Suspended CHAT_BAR must not reset positions", 0, resetCount)

        // Unsuspending custom positions resumes grid editing using the explicit LANDSCAPE orientation
        // even when the local pane dimensions are narrower than tall.
        composeRule.runOnUiThread { suspendCustomPositions = false }
        composeRule.waitForIdle()
        val _ = composeRule
            .onNodeWithTag("world_hud_2d_drag_handle_${Hud2dClusterId.CHAT_BAR.key}")
            .assertIsDisplayed()
        val resumedBounds = composeRule.onNodeWithTag("suspended_chat_bar_content", useUnmergedTree = true).getUnclippedBoundsInRoot()
        assertTrue(
            "Resumed CHAT_BAR must honor explicit LANDSCAPE top-left position (top=${resumedBounds.top})",
            resumedBounds.top.value < 120f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun allFourSecondaryPlaceholdersRenderDraggableHandlesPersistPositionsAndUnmountOnExit() {
        val secondaryClusters = listOf(
            Hud2dClusterId.DESKTOP_CAMERA_HUD to Alignment.BottomEnd,
            Hud2dClusterId.MACRO_STRIP to Alignment.BottomCenter,
            Hud2dClusterId.VOICE_CAPTIONS to Alignment.BottomCenter,
            Hud2dClusterId.HOP_ITINERARY to Alignment.TopCenter,
        )
        val viewportWidthDp = 960.dp
        val viewportHeightDp = 640.dp
        val orientation = Hud2dLayoutOrientation.fromViewport(viewportWidthDp.value, viewportHeightDp.value)
        assertEquals(Hud2dLayoutOrientation.LANDSCAPE, orientation)

        var editMode by mutableStateOf(true)
        var layoutSettings by mutableStateOf(HudOverlayLayoutSettings.DEFAULT)
        var liveCaptionHeightPx by mutableIntStateOf(0)
        val liveContentActive = mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val activeSpecs = secondaryClusters.map { (clusterId, _) ->
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                        clusterId = clusterId,
                        widthDp = 120f,
                        heightDp = 48f,
                        customPosition = layoutSettings.clusterPositionFor(clusterId, orientation),
                    )
                }
                val resolvedPlacements = WorldHudSlotLayout.solve2dClusterLayout(
                    viewportWidthDp = viewportWidthDp.value,
                    viewportHeightDp = viewportHeightDp.value,
                    clusters = activeSpecs,
                    layoutSettings = layoutSettings,
                )
                Box(modifier = Modifier.size(width = viewportWidthDp, height = viewportHeightDp)) {
                    for ((clusterId, defaultAlignment) in secondaryClusters) {
                        val isLive = liveContentActive.value
                        if (isLive || editMode) {
                            Hud2dClusterSlotBox(
                                clusterId = clusterId,
                                editMode = editMode,
                                viewportWidthDp = viewportWidthDp,
                                viewportHeightDp = viewportHeightDp,
                                layoutSettings = layoutSettings,
                                thumbstickPlacement = ThumbstickPlacement.LEFT,
                                protectedTopEndBounds = null,
                                defaultAlignment = defaultAlignment,
                                resolvedBoundsOverride = resolvedPlacements[clusterId]?.bounds,
                                resolvedSnappedPositionOverride = resolvedPlacements[clusterId]?.snappedPosition,
                                onCommitPosition = { id, pos ->
                                    layoutSettings = layoutSettings.withClusterPosition(id, pos, orientation)
                                },
                                onResetClusterPosition = { id ->
                                    layoutSettings = layoutSettings.withoutClusterPosition(id, orientation)
                                },
                                onDragGuideChange = {},
                            ) {
                                if (isLive) {
                                    Box(
                                        modifier = Modifier
                                            .size(width = 120.dp, height = 48.dp)
                                            .testTag("live_secondary_${clusterId.key}")
                                            .then(
                                                if (clusterId == Hud2dClusterId.VOICE_CAPTIONS) {
                                                    Modifier.onSizeChanged { liveCaptionHeightPx = it.height }
                                                } else {
                                                    Modifier
                                                },
                                            ),
                                    )
                                } else {
                                    Hud2dClusterPlaceholder(clusterId = clusterId)
                                }
                            }
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()
        // Placeholder-only VOICE_CAPTIONS must not touch liveCaptionHeightPx.
        assertEquals(0, liveCaptionHeightPx)

        // All four secondary placeholders render with >= 48dp drag handles and TalkBack nudge actions.
        for ((clusterId, _) in secondaryClusters) {
            val _ = composeRule
                .onNodeWithTag("world_hud_2d_placeholder_${clusterId.key}", useUnmergedTree = true)
                .assertIsDisplayed()
            val handleNode = composeRule
                .onNodeWithTag("world_hud_2d_drag_handle_${clusterId.key}")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val customActions = handleNode.fetchSemanticsNode().config[SemanticsActions.CustomActions]
            assertTrue(
                "Expected TalkBack nudge actions on ${clusterId.key} drag handle",
                customActions.size >= 4,
            )

            // Invoke a TalkBack nudge action to move and commit a custom normalized position.
            val beforePos = layoutSettings.clusterPositionFor(clusterId, orientation)
            val nudgeAction = customActions.first()
            composeRule.runOnUiThread {
                val _ = nudgeAction.action()
            }
            composeRule.waitForIdle()
            val afterPos = layoutSettings.clusterPositionFor(clusterId, orientation)
            assertNotNull("Expected saved custom position for ${clusterId.key}", afterPos)
            assertTrue(
                "Expected custom position for ${clusterId.key} to update after nudge (before=$beforePos, after=$afterPos)",
                afterPos != beforePos,
            )
        }

        // Persist through Prefs and verify all four saved positions round-trip for landscape.
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs = Prefs(context)
        prefs.hudOverlayLayoutSettings = layoutSettings
        val reloaded = Prefs(context).hudOverlayLayoutSettings
        for ((clusterId, _) in secondaryClusters) {
            val expected = layoutSettings.clusterPositionFor(clusterId, orientation)!!
            val actual = reloaded.clusterPositionFor(clusterId, orientation)!!
            assertEquals(expected.x, actual.x, 1e-3f)
            assertEquals(expected.y, actual.y, 1e-3f)
        }

        // Exiting edit mode immediately unmounts all four placeholders.
        composeRule.runOnUiThread { editMode = false }
        composeRule.waitForIdle()
        for ((clusterId, _) in secondaryClusters) {
            composeRule.onNodeWithTag("world_hud_2d_placeholder_${clusterId.key}").assertDoesNotExist()
        }
        assertEquals(0, liveCaptionHeightPx)

        // Activating live overlays mounts them at their saved grid positions.
        composeRule.runOnUiThread { liveContentActive.value = true }
        composeRule.waitForIdle()
        for ((clusterId, _) in secondaryClusters) {
            val _ = composeRule.onNodeWithTag("live_secondary_${clusterId.key}").assertIsDisplayed()
        }
        assertTrue("Expected live VOICE_CAPTIONS to report non-zero height", liveCaptionHeightPx > 0)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun talkBackAndDpadDirectionalNudgeClearsSiblingObstacleAndAnnouncesBlockedEdge() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val viewportWidthDp = 390.dp
        val viewportHeightDp = 844.dp
        val minimapPos = Hud2dClusterPosition(0f, 1f / 6f) // (0,1)
        var perfLagPos by mutableStateOf(Hud2dClusterPosition(0f, 2f / 6f)) // (0,2)
        val committedPositions = mutableListOf<Hud2dClusterPosition>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val settings = HudOverlayLayoutSettings.DEFAULT
                    .withClusterPosition(Hud2dClusterId.MINIMAP, minimapPos)
                    .withClusterPosition(Hud2dClusterId.PERF_LAG, perfLagPos)
                val clusters = listOf(
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                        clusterId = Hud2dClusterId.MINIMAP,
                        widthDp = 140f,
                        heightDp = 120f,
                        customPosition = minimapPos,
                    ),
                    WorldHudSlotLayout.Hud2dClusterLayoutSpec(
                        clusterId = Hud2dClusterId.PERF_LAG,
                        widthDp = 120f,
                        heightDp = 56f,
                        customPosition = perfLagPos,
                    ),
                )
                val safeArea = WorldHudSlotLayout.compute2dSafeArea(
                    viewportWidthDp = viewportWidthDp.value,
                    viewportHeightDp = viewportHeightDp.value,
                    layoutSettings = settings,
                )
                val solved = WorldHudSlotLayout.solve2dClusterLayout(
                    viewportWidthDp = viewportWidthDp.value,
                    viewportHeightDp = viewportHeightDp.value,
                    clusters = clusters,
                    layoutSettings = settings,
                )
                val previewContext = WorldHudSlotLayout.Hud2dDragPreviewContext(
                    viewportWidthDp = viewportWidthDp.value,
                    viewportHeightDp = viewportHeightDp.value,
                    safeArea = safeArea,
                    clusters = clusters,
                    resolvedSiblingBounds = solved.mapValues { (_, v) -> v.bounds },
                    layoutSettings = settings,
                )
                val perfPlacement = solved.getValue(Hud2dClusterId.PERF_LAG)
                Box(modifier = Modifier.size(width = viewportWidthDp, height = viewportHeightDp)) {
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.PERF_LAG,
                        editMode = true,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = settings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopStart,
                        resolvedBoundsOverride = perfPlacement.bounds,
                        resolvedSnappedPositionOverride = perfPlacement.snappedPosition,
                        dragPreviewContext = previewContext,
                        onCommitPosition = { _, pos ->
                            committedPositions += pos
                            perfLagPos = pos
                        },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(modifier = Modifier.size(width = 120.dp, height = 56.dp))
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val handleNode = composeRule.onNodeWithTag("world_hud_2d_drag_handle_${Hud2dClusterId.PERF_LAG.key}")
        val customActions = handleNode.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val nudgeUp = customActions.firstOrNull { it.label.contains("up", ignoreCase = true) }
        assertNotNull("Expected TalkBack nudge-up custom action", nudgeUp)

        // 1. TalkBack nudge UP jumps PERF_LAG from (0,2) over MINIMAP at (0,1) to (0,0) and announces coordinates.
        composeRule.runOnIdle {
            assertTrue(nudgeUp!!.action())
        }
        composeRule.waitForIdle()
        assertEquals(1, committedPositions.size)
        assertEquals(0 to 0, committedPositions.last().cellIndices())
        val perfLabel = context.getString(R.string.hud_layout_cluster_perf_lag)
        val statusNode = composeRule.onNodeWithTag("world_hud_2d_nudge_status_${Hud2dClusterId.PERF_LAG.key}")
        val _ = statusNode.assertContentDescriptionEquals(
            context.getString(R.string.hud_layout_edit_2d_nudge_moved, perfLabel, 0, 0),
        )

        // 2. D-pad Left at column 0 does NOT commit and announces blocked-left feedback.
        val _ = handleNode.requestFocus()
        composeRule.waitForIdle()
        val _ = handleNode.performKeyInput { pressKey(Key.DirectionCenter) }
        composeRule.waitForIdle()
        val _ = handleNode.performKeyInput { pressKey(Key.DirectionLeft) }
        composeRule.waitForIdle()
        assertEquals("Blocked nudge must not invoke onCommitPosition", 1, committedPositions.size)
        val _ = statusNode.assertContentDescriptionEquals(
            context.getString(R.string.hud_layout_edit_2d_nudge_blocked_left, perfLabel),
        )
    }

    @Test
    fun clusterSlotBoxBlocksChildFocusAndHidesChildSemanticsInEditModeWhileKeepingDragAndNudgeAccessible() {
        var editMode by mutableStateOf(true)
        var innerClicks = 0
        var innerFocused = false
        var committedPosition by mutableStateOf<Hud2dClusterPosition?>(null)
        val innerFocusRequester = FocusRequester()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = 400.dp, height = 800.dp)) {
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.TOP_ESSENTIALS,
                        editMode = editMode,
                        viewportWidthDp = 400.dp,
                        viewportHeightDp = 800.dp,
                        layoutSettings = HudOverlayLayoutSettings.DEFAULT,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopStart,
                        onCommitPosition = { _, pos -> committedPosition = pos },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(modifier = Modifier.size(width = 200.dp, height = 120.dp)) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .size(width = 64.dp, height = 48.dp)
                                    .focusRequester(innerFocusRequester)
                                    .onFocusChanged { innerFocused = it.isFocused }
                                    .clickable { innerClicks++ }
                                    .testTag("guarded_inner_control"),
                            )
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()

        // 1. Child control is hidden from the merged accessibility semantics tree during edit mode.
        composeRule.onNodeWithTag("guarded_inner_control").assertDoesNotExist()

        // 2. Child control cannot acquire keyboard focus during edit mode.
        composeRule.runOnIdle {
            runCatching { innerFocusRequester.requestFocus() }
        }
        composeRule.waitForIdle()
        assertFalse("Child control must not receive keyboard focus during 2D edit mode", innerFocused)
        assertEquals("Child control must not be clicked during 2D edit mode", 0, innerClicks)

        // 3. Drag surface and corner handle pill remain accessible and functional.
        val handle = composeRule.onNodeWithTag("world_hud_2d_drag_handle_${Hud2dClusterId.TOP_ESSENTIALS.key}")
        val _ = handle.assertIsDisplayed()
        val customActions = handle.fetchSemanticsNode().config[SemanticsActions.CustomActions]
        val nudgeRight = customActions.firstOrNull { it.label.contains("right", ignoreCase = true) }
        assertNotNull("Corner handle must keep TalkBack nudge-right action", nudgeRight)
        composeRule.runOnIdle {
            assertTrue(nudgeRight!!.action())
        }
        composeRule.waitForIdle()
        assertNotNull("TalkBack nudge action must commit updated position", committedPosition)
        assertEquals(0, innerClicks)

        // 4. Exiting edit mode restores child semantics, focusability, and clickability.
        composeRule.runOnUiThread { editMode = false }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("guarded_inner_control")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()
        assertEquals("Child control must be clickable after exiting edit mode", 1, innerClicks)
    }

    @Test
    fun gridModeClampsOversizedChildWidthAndHeightToSafeAreaWithInsetsAndDrawerClearance() {
        val viewportWidthDp = 390.dp
        val viewportHeightDp = 640.dp
        val trailingDrawerClearanceDp = 120.dp
        val imeBottomInsetDp = 180.dp
        val settings = HudOverlayLayoutSettings.DEFAULT.copy(
            horizontalPadding = 0.08f,
            topPadding = 0.06f,
            bottomPadding = 0.06f,
        ).withClusterPosition(
            Hud2dClusterId.VOICE_CAPTIONS,
            Hud2dClusterPosition(1f, 1f),
        )
        val expectedSafeArea = WorldHudSlotLayout.compute2dSafeArea(
            viewportWidthDp = viewportWidthDp.value,
            viewportHeightDp = viewportHeightDp.value,
            layoutSettings = settings,
            trailingDrawerClearanceDp = trailingDrawerClearanceDp.value,
            imeBottomInsetDp = imeBottomInsetDp.value,
        )
        var measuredWidthDp = 0f
        var measuredHeightDp = 0f

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = viewportWidthDp, height = viewportHeightDp)) {
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.VOICE_CAPTIONS,
                        editMode = false,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = settings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.BottomCenter,
                        modifier = Modifier.widthIn(max = 588.dp),
                        trailingDrawerClearanceDp = trailingDrawerClearanceDp,
                        imeBottomInsetDp = imeBottomInsetDp,
                        onContentSizeMeasured = { widthDp, heightDp ->
                            measuredWidthDp = widthDp
                            measuredHeightDp = heightDp
                        },
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 588.dp, height = 520.dp)
                                .testTag("oversized_voice_captions_content"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val bounds = composeRule.onNodeWithTag("oversized_voice_captions_content").getUnclippedBoundsInRoot()
        assertTrue(
            "2D grid child width (${bounds.width}) must be clamped to safeArea.width (${expectedSafeArea.width.dp})",
            bounds.width <= expectedSafeArea.width.dp + 1.dp,
        )
        assertTrue(
            "2D grid child height (${bounds.height}) must be clamped to safeArea.height (${expectedSafeArea.height.dp})",
            bounds.height <= expectedSafeArea.height.dp + 1.dp,
        )
        assertTrue(
            "2D grid child left (${bounds.left}) must stay inside safeArea.left (${expectedSafeArea.left.dp})",
            bounds.left >= expectedSafeArea.left.dp - 1.dp,
        )
        assertTrue(
            "2D grid child right (${bounds.right}) must stay inside safeArea.right (${expectedSafeArea.right.dp})",
            bounds.right <= expectedSafeArea.right.dp + 1.dp,
        )
        assertTrue(
            "2D grid child top (${bounds.top}) must stay inside safeArea.top (${expectedSafeArea.top.dp})",
            bounds.top >= expectedSafeArea.top.dp - 1.dp,
        )
        assertTrue(
            "2D grid child bottom (${bounds.bottom}) must stay inside safeArea.bottom (${expectedSafeArea.bottom.dp})",
            bounds.bottom <= expectedSafeArea.bottom.dp + 1.dp,
        )
        assertTrue(
            "onContentSizeMeasured width ($measuredWidthDp) must stay <= safeArea.width (${expectedSafeArea.width})",
            measuredWidthDp in 1f..(expectedSafeArea.width + 1f),
        )
        assertTrue(
            "onContentSizeMeasured height ($measuredHeightDp) must stay <= safeArea.height (${expectedSafeArea.height})",
            measuredHeightDp in 1f..(expectedSafeArea.height + 1f),
        )
    }

    @Test
    fun gridModeDragClampsOffsetAtSafeAreaEdgesSoReversalMovesImmediately() {
        val viewportWidthDp = 390.dp
        val viewportHeightDp = 844.dp
        val settings = HudOverlayLayoutSettings.DEFAULT.withClusterPosition(
            Hud2dClusterId.PERF_LAG,
            Hud2dClusterPosition(0.5f, 0.5f),
        )
        val expectedSafeArea = WorldHudSlotLayout.compute2dSafeArea(
            viewportWidthDp = viewportWidthDp.value,
            viewportHeightDp = viewportHeightDp.value,
            layoutSettings = settings,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = viewportWidthDp, height = viewportHeightDp)) {
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.PERF_LAG,
                        editMode = true,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = settings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopStart,
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 100.dp, height = 56.dp)
                                .testTag("drag_clamp_content"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val dragSurface = composeRule.onNodeWithTag("world_hud_2d_drag_surface_${Hud2dClusterId.PERF_LAG.key}")
        val contentNode = composeRule.onNodeWithTag("drag_clamp_content", useUnmergedTree = true)

        // Overshoot well past the right and bottom edges of safeArea, then reverse by 40dp without lifting.
        val _ = dragSurface.performTouchInput {
            down(center)
            // Clear touch slop and drag far beyond the right & bottom edges (+400dp each).
            moveBy(Offset(20.dp.toPx(), 20.dp.toPx()))
            moveBy(Offset(200.dp.toPx(), 200.dp.toPx()))
            moveBy(Offset(200.dp.toPx(), 200.dp.toPx()))
        }
        composeRule.waitForIdle()
        val rightBottomEdgeBounds = contentNode.getUnclippedBoundsInRoot()
        assertEquals(expectedSafeArea.right, rightBottomEdgeBounds.right.value, 2f)
        assertEquals(expectedSafeArea.bottom, rightBottomEdgeBounds.bottom.value, 2f)

        val _ = dragSurface.performTouchInput {
            moveBy(Offset((-40).dp.toPx(), (-40).dp.toPx()))
        }
        composeRule.waitForIdle()
        val reversedFromRightBottom = contentNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Reversing left after right-edge overshoot must move immediately (edge=${rightBottomEdgeBounds.left}, after=${reversedFromRightBottom.left})",
            rightBottomEdgeBounds.left - reversedFromRightBottom.left >= 30.dp,
        )
        assertTrue(
            "Reversing up after bottom-edge overshoot must move immediately (edge=${rightBottomEdgeBounds.top}, after=${reversedFromRightBottom.top})",
            rightBottomEdgeBounds.top - reversedFromRightBottom.top >= 30.dp,
        )

        // Now overshoot far past the left and top edges, then reverse by +40dp without lifting.
        val _ = dragSurface.performTouchInput {
            moveBy(Offset((-400).dp.toPx(), (-600).dp.toPx()))
            moveBy(Offset((-300).dp.toPx(), (-400).dp.toPx()))
        }
        composeRule.waitForIdle()
        val leftTopEdgeBounds = contentNode.getUnclippedBoundsInRoot()
        assertEquals(expectedSafeArea.left, leftTopEdgeBounds.left.value, 2f)
        assertEquals(expectedSafeArea.top, leftTopEdgeBounds.top.value, 2f)

        val _ = dragSurface.performTouchInput {
            moveBy(Offset(40.dp.toPx(), 40.dp.toPx()))
        }
        composeRule.waitForIdle()
        val reversedFromLeftTop = contentNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Reversing right after left-edge overshoot must move immediately (edge=${leftTopEdgeBounds.left}, after=${reversedFromLeftTop.left})",
            reversedFromLeftTop.left - leftTopEdgeBounds.left >= 30.dp,
        )
        assertTrue(
            "Reversing down after top-edge overshoot must move immediately (edge=${leftTopEdgeBounds.top}, after=${reversedFromLeftTop.top})",
            reversedFromLeftTop.top - leftTopEdgeBounds.top >= 30.dp,
        )

        val _ = dragSurface.performTouchInput {
            up()
        }
        composeRule.waitForIdle()
    }

    @Test
    fun customPlacedWideClusterRespectsSideToolbarClearancesInSafeArea() {
        val viewportWidthDp = 412.dp
        val viewportHeightDp = 915.dp
        val startClearanceDp = 128.dp
        val endClearanceDp = 72.dp
        val customPosition = Hud2dClusterPosition(0f, 0f)
        val settings = HudOverlayLayoutSettings.DEFAULT.withClusterPosition(
            Hud2dClusterId.TOP_ESSENTIALS,
            customPosition,
        )
        val expectedSafeArea = WorldHudSlotLayout.compute2dSafeArea(
            viewportWidthDp = viewportWidthDp.value,
            viewportHeightDp = viewportHeightDp.value,
            layoutSettings = settings,
            sideToolbarStartClearanceDp = startClearanceDp.value,
            sideToolbarEndClearanceDp = endClearanceDp.value,
        )
        val resolvedBounds = WorldHudSlotLayout.resolveClusterBounds(
            position = customPosition,
            clusterWidthDp = expectedSafeArea.width,
            clusterHeightDp = 56f,
            safeArea = expectedSafeArea,
            protectedTopEndBounds = null,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(width = viewportWidthDp, height = viewportHeightDp)) {
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.TOP_ESSENTIALS,
                        editMode = false,
                        viewportWidthDp = viewportWidthDp,
                        viewportHeightDp = viewportHeightDp,
                        layoutSettings = settings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopStart,
                        sideToolbarStartClearanceDp = startClearanceDp,
                        sideToolbarEndClearanceDp = endClearanceDp,
                        resolvedBoundsOverride = resolvedBounds,
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(
                            modifier = Modifier
                                .size(width = 500.dp, height = 56.dp)
                                .testTag("wide_side_clearance_content"),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val clusterBounds = composeRule
            .onNodeWithTag("world_hud_2d_cluster_${Hud2dClusterId.TOP_ESSENTIALS.key}")
            .getUnclippedBoundsInRoot()
        val contentBounds = composeRule
            .onNodeWithTag("wide_side_clearance_content", useUnmergedTree = true)
            .getUnclippedBoundsInRoot()

        assertTrue(
            "Cluster width (${clusterBounds.width}) must fit within inset safeArea width (${expectedSafeArea.width}.dp)",
            clusterBounds.width <= expectedSafeArea.width.dp + 1.dp,
        )
        assertTrue(
            "Cluster left (${clusterBounds.left}) must stay >= inset safeArea left (${expectedSafeArea.left}.dp)",
            clusterBounds.left >= expectedSafeArea.left.dp - 1.dp,
        )
        assertTrue(
            "Cluster right (${clusterBounds.right}) must stay <= inset safeArea right (${expectedSafeArea.right}.dp)",
            clusterBounds.right <= expectedSafeArea.right.dp + 1.dp,
        )
        assertTrue(
            "Content right (${contentBounds.right}) must stay <= inset safeArea right (${expectedSafeArea.right}.dp)",
            contentBounds.right <= expectedSafeArea.right.dp + 1.dp,
        )
        assertTrue(
            "Content right (${contentBounds.right}) must not clip past viewport width ($viewportWidthDp)",
            contentBounds.right <= viewportWidthDp + 1.dp,
        )
    }
}
