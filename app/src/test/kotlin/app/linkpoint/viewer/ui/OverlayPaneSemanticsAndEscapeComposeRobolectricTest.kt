package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.OfflineOutfitEntry
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedModalDialog
import app.linkpoint.viewer.ui.components.linkpointFocusable
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.WorldStats
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Behavioral Robolectric Compose tests verifying that shared overlay primitives
 * ([ThemedModalDialog], [ThemedBottomSheet], [ThemedHudSurface]) and world/modal overlays
 * ([OfflineDressingRoomSheet], [AutoReplaceSettingsDialogHost], [WorldRadialPieMenuContent],
 * [WorldLagMeterOverlay], [WorldPerformanceMonitorOverlay]) expose localized TalkBack pane
 * semantics (`PaneTitle` + `IsTraversalGroup = true`) and hardware `Key.Escape` dismissal
 * (WCAG 2.2 SC 2.1.1, 2.4.3, 4.1.2).
 */
@RunWith(RobolectricTestRunner::class)
class OverlayPaneSemanticsAndEscapeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun overlayPaneMatcher(expectedTitle: String): SemanticsMatcher = SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, expectedTitle) and
        SemanticsMatcher.expectValue(SemanticsProperties.IsTraversalGroup, true)

    private fun sampleWorldStats(): WorldStats = WorldStats(
        fps = 58,
        targetFps = 60,
        frameTimeMs = 17.2f,
        vramUsedMb = 412,
        drawCalls = 1240,
        triangleCount = 185_000,
        drawn = 310,
        objectsInRegion = 520,
        avatars = 24,
        frameSampleCount = 60,
        p50FrameMs = 16.5f,
        p95FrameMs = 19.8f,
    )

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun themedModalDialogExposesPaneTitleTraversalGroupAndDismissesOnEscape() {
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ThemedModalDialog(
                    onDismissRequest = { dismissCount++ },
                    paneTitle = "Modal Dialog Pane",
                    playTransitionSound = false,
                ) { _ ->
                    Box(
                        modifier = Modifier
                            .size(80.dp)
                            .linkpointFocusable()
                            .testTag("modal_focus_target"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onAllNodes(overlayPaneMatcher("Modal Dialog Pane")).assertCountEquals(1)

        val focusTarget = composeRule.onNodeWithTag("modal_focus_target")
        val _ = focusTarget.requestFocus()
        composeRule.waitForIdle()
        val _ = focusTarget.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()

        assertEquals(1, dismissCount)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheetEmitsSinglePaneTitleOnPhoneBottomSheet() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ThemedBottomSheet(
                    title = "Adaptive Sheet Pane",
                    onDismissRequest = {},
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                    playTransitionSound = false,
                ) {
                    Text("Body")
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_bottom_sheet").assertIsDisplayed()
        val _ = composeRule.onAllNodes(overlayPaneMatcher("Adaptive Sheet Pane")).assertCountEquals(1)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheetEmitsSinglePaneTitleOnTabletTrailingSideSheet() {
        RuntimeEnvironment.setQualifiers("w840dp-h800dp")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ThemedBottomSheet(
                    title = "Adaptive Sheet Pane",
                    onDismissRequest = {},
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                    playTransitionSound = false,
                ) {
                    Text("Body")
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_trailing_side_sheet").assertIsDisplayed()
        val _ = composeRule.onAllNodes(overlayPaneMatcher("Adaptive Sheet Pane")).assertCountEquals(1)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun themedBottomSheetEmitsSinglePaneTitleOnDesktopCenteredModal() {
        RuntimeEnvironment.setQualifiers("w1200dp-h800dp")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ThemedBottomSheet(
                    title = "Adaptive Sheet Pane",
                    onDismissRequest = {},
                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                    playTransitionSound = false,
                ) {
                    Text("Body")
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("adaptive_centered_modal").assertIsDisplayed()
        val _ = composeRule.onAllNodes(overlayPaneMatcher("Adaptive Sheet Pane")).assertCountEquals(1)
    }

    @OptIn(ExperimentalMaterial3Api::class, ExperimentalTestApi::class)
    @Test
    fun themedBottomSheetDismissesOnEscapeOnlyWhenCanDismissIsTrue() {
        val canDismissState = mutableStateOf(false)
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                ThemedBottomSheet(
                    onDismissRequest = { dismissCount++ },
                    paneTitleText = "Snapshot Sheet Pane",
                    canDismiss = canDismissState.value,
                    playTransitionSound = false,
                ) {
                    Box(
                        modifier = Modifier
                            .size(80.dp)
                            .linkpointFocusable()
                            .testTag("bottom_sheet_focus_target"),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onAllNodes(overlayPaneMatcher("Snapshot Sheet Pane")).assertCountEquals(1)

        val focusTarget = composeRule.onNodeWithTag("bottom_sheet_focus_target")
        val _ = focusTarget.requestFocus()
        composeRule.waitForIdle()
        val _ = focusTarget.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(0, dismissCount)

        canDismissState.value = true
        composeRule.waitForIdle()
        val _ = focusTarget.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun snapshotPreviewSheetExposesLocalizedPaneTitleHeaderFocusAndDismissesOnEscape() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expectedTitle = app.getString(R.string.snapshot_preview_title)
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                SnapshotPreviewSheet(
                    host = app.host,
                    rawBitmap = null,
                    selectedFormat = SnapshotFormat.JPEG,
                    selectedResolution = SnapshotResolution.NATIVE,
                    hideHudBeforeCapture = false,
                    retaking = false,
                    onSelectFormat = {},
                    onSelectResolution = {},
                    onHideHudBeforeCaptureChange = {},
                    onRetake = {},
                    onDismiss = { dismissCount++ },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onAllNodes(overlayPaneMatcher(expectedTitle)).assertCountEquals(1)

        val headerNode = composeRule.onNodeWithText(expectedTitle)
        val _ = headerNode.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        val _ = headerNode.requestFocus()
        composeRule.waitForIdle()
        val _ = headerNode.assertIsFocused()
        val _ = headerNode.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()

        assertEquals(1, dismissCount)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun offlineDressingRoomSheetExposesLocalizedPaneTitleAndDismissesOnEscape() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var dismissCount = 0
        val account = OfflineHubAccountOption(
            gridKey = "secondlife",
            gridLabel = "Second Life",
            residentName = "Test Resident",
            canonicalScope = "secondlife::test-resident",
            legacyAccountKey = "test-resident",
        )
        val entry = OfflineOutfitEntry(
            folderId = UUID.randomUUID(),
            name = "Evening Jacket",
            itemCount = 4,
            isPinned = false,
            hasThumbnail = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                OfflineDressingRoomSheet(
                    host = app.host,
                    account = account,
                    entry = entry,
                    fallbackTitle = "Outfit Preview",
                    isQueuedForNextLogin = false,
                    onQueueForNextLogin = {},
                    onThumbnailSaved = {},
                    onDismiss = { dismissCount++ },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onAllNodes(overlayPaneMatcher("Evening Jacket")).assertCountEquals(1)

        val closeButton = composeRule.onNodeWithTag("offline_dressing_room_close")
        val _ = closeButton.requestFocus()
        composeRule.waitForIdle()
        val _ = closeButton.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()

        assertEquals(1, dismissCount)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun autoReplaceSettingsDialogHostExposesLocalizedPaneTitleAndDismissesOnEscape() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expectedTitle = app.getString(R.string.settings_auto_replace_screen_title)
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                AutoReplaceSettingsDialogHost(
                    host = app.host,
                    onDismiss = { dismissCount++ },
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onAllNodes(overlayPaneMatcher(expectedTitle)).assertCountEquals(1)

        val backButton = composeRule.onNodeWithTag("auto_replace_back_button")
        val _ = backButton.requestFocus()
        composeRule.waitForIdle()
        val _ = backButton.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()

        assertEquals(1, dismissCount)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun worldRadialPieMenuExposesPaneTitleTraversalGroupEscapeAndDpadTraversal() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val targetName = "Sunset Lamp v3"
        val expectedMenuTitle = app.getString(FeatureWorldToolsR.string.world_radial_pie_menu_cd, targetName)
        var dismissCount = 0

        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    WorldRadialPieMenuContent(
                        targetName = targetName,
                        anchorXPx = 200f,
                        anchorYPx = 400f,
                        slices = slices,
                        onSelectAction = {},
                        onMoreActions = {},
                        onDismiss = { dismissCount++ },
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val menuNode = composeRule.onNodeWithTag("world_radial_pie_menu")
        val _ = menuNode.assert(overlayPaneMatcher(expectedMenuTitle))

        // D-pad Down moves focus to world_radial_more_actions (preserving PR #3643 behavior).
        val _ = menuNode.requestFocus()
        composeRule.waitForIdle()
        val _ = menuNode.performKeyInput { pressKey(Key.DirectionDown) }
        composeRule.waitForIdle()
        val moreActionsNode = composeRule.onNodeWithTag("world_radial_more_actions")
        val _ = moreActionsNode.assertIsFocused()

        // Escape dismisses the radial menu.
        val _ = moreActionsNode.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun themedHudSurfaceAppliesPaneSemanticsAndFocusedEscapeOnlyWhenRequested() {
        var dismissCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Column {
                    ThemedButton(
                        onClick = {},
                        modifier = Modifier.testTag("external_control"),
                    ) {
                        Text("External")
                    }
                    ThemedHudSurface(
                        modifier = Modifier.testTag("passive_hud_strip"),
                    ) {
                        Text("Passive strip")
                    }
                    ThemedHudSurface(
                        modifier = Modifier.testTag("dismissible_hud_overlay"),
                        paneTitle = "Telemetry HUD",
                        onDismissRequest = { dismissCount++ },
                    ) {
                        ThemedButton(
                            onClick = {},
                            modifier = Modifier.testTag("hud_inner_button"),
                        ) {
                            Text("Inner Action")
                        }
                    }
                }
            }
        }

        composeRule.waitForIdle()

        // Passive HUD strip must not gain PaneTitle.
        val _ = composeRule.onNodeWithTag("passive_hud_strip").assert(
            SemanticsMatcher.keyNotDefined(SemanticsProperties.PaneTitle),
        )

        // Dismissible HUD exposes PaneTitle and IsTraversalGroup = true.
        val _ = composeRule.onNodeWithTag("dismissible_hud_overlay").assert(
            overlayPaneMatcher("Telemetry HUD"),
        )

        // Pressing Escape while focus is outside the HUD must NOT steal Escape.
        val externalControl = composeRule.onNodeWithTag("external_control")
        val _ = externalControl.requestFocus()
        composeRule.waitForIdle()
        val _ = externalControl.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(0, dismissCount)

        // Pressing Back while focused inside the non-modal HUD must NOT trigger Escape dismissal.
        val innerButton = composeRule.onNodeWithTag("hud_inner_button")
        val _ = innerButton.requestFocus()
        composeRule.waitForIdle()
        val _ = innerButton.performKeyInput { pressKey(Key.Back) }
        composeRule.waitForIdle()
        assertEquals(0, dismissCount)

        // Pressing Escape while focused inside the HUD invokes onDismissRequest.
        val _ = innerButton.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(1, dismissCount)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun worldLagMeterOverlayExposesLocalizedPaneTitleAndDismissesOnFocusedEscape() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expectedTitle = app.getString(R.string.world_tools_lag_meter)
        var disableCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Column {
                    ThemedButton(
                        onClick = {},
                        modifier = Modifier.testTag("lag_external_control"),
                    ) {
                        Text("External")
                    }
                    WorldLagMeterOverlay(
                        worldStats = sampleWorldStats(),
                        simTelemetry = SimTelemetry(),
                        regionName = "Ahern",
                        vramBudgetMb = 512,
                        onDisableOverlay = { disableCount++ },
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_lag_meter_overlay").assert(
            overlayPaneMatcher(expectedTitle),
        )

        // External focus does not trigger HUD dismissal.
        val external = composeRule.onNodeWithTag("lag_external_control")
        val _ = external.requestFocus()
        composeRule.waitForIdle()
        val _ = external.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(0, disableCount)

        // Focused child inside Lag Meter dismisses on Escape.
        val closeButton = composeRule.onNodeWithTag("world_lag_meter_close_button")
        val _ = closeButton.requestFocus()
        composeRule.waitForIdle()
        val _ = closeButton.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(1, disableCount)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun worldPerformanceMonitorOverlayExposesLocalizedPaneTitleAndDismissesOnFocusedEscape() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val expectedTitle = app.getString(R.string.shell_dev_perf_overlay_title)
        var disableCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Column {
                    ThemedButton(
                        onClick = {},
                        modifier = Modifier.testTag("perf_external_control"),
                    ) {
                        Text("External")
                    }
                    WorldPerformanceMonitorOverlay(
                        stats = sampleWorldStats(),
                        vramBudgetMb = 512,
                        preloadTelemetry = PredictivePreloadTelemetry(),
                        diagnosticHudEnabled = false,
                        onDisableOverlay = { disableCount++ },
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_performance_monitor_overlay").assert(
            overlayPaneMatcher(expectedTitle),
        )

        // External focus does not trigger HUD dismissal.
        val external = composeRule.onNodeWithTag("perf_external_control")
        val _ = external.requestFocus()
        composeRule.waitForIdle()
        val _ = external.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(0, disableCount)

        // Focused child inside Performance Monitor Overlay dismisses on Escape.
        val closeButton = composeRule.onNodeWithTag("world_perf_overlay_close_button")
        val _ = closeButton.requestFocus()
        composeRule.waitForIdle()
        val _ = closeButton.performKeyInput { pressKey(Key.Escape) }
        composeRule.waitForIdle()
        assertEquals(1, disableCount)
    }
}
