package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TerraformAction
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.CanonicalLayoutPacks
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SliderThumbStyle
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LCARS_PANEL_SPINE_TAG
import app.linkpoint.viewer.ui.components.LocalEmbeddedInPanelSpine
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerrainSculptStudioComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun resetFontScale() {
        RuntimeEnvironment.setFontScale(1.0f)
    }

    private fun assertPhoneStressInvariants(
        configName: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        fontScale: Float,
    ) {
        RuntimeEnvironment.setFontScale(fontScale)
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDensity provides Density(baseDensity.density, fontScale),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TerrainSculptTopStatusPill(
                                elevationMeters = 24.5f,
                                lockedHeightMeters = null,
                                stylusPressure = 0.75f,
                                strengthFraction = 0.5f,
                                canTerraform = true,
                                regionBlocksTerraform = false,
                                isConnected = true,
                                undoFeedback = null,
                                onUndo = {},
                                onClose = {},
                            )
                            TerrainSculptDockedPanel(
                                action = TerraformAction.RAISE,
                                brushSize = 1,
                                radiusMeters = 4f,
                                strengthFraction = 0.25f,
                                cameraMode = false,
                                sampleMode = false,
                                lockedHeightMeters = null,
                                canTerraform = true,
                                regionBlocksTerraform = false,
                                onSelectAction = {},
                                onSelectBrushSize = {},
                                onRadiusChange = {},
                                onStrengthChange = {},
                                onCameraModeChange = {},
                                onToggleSampleMode = {},
                                onClearLockedHeight = {},
                                onHaptic = {},
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "terrain_sculpt_studio",
            surfaceDisplayName = "Terrain Sculpt Studio",
            configName = configName,
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            fontScale = fontScale,
        )
        assertTrue(
            "Expected zero layout invariant violations for $configName, got:\n" +
                violations.joinToString("\n"),
            violations.isEmpty(),
        )
    }

    @Test
    fun dockedPanelExposesAllSixActionsAndMeets48dpTouchTargets() {
        var selectedAction by mutableStateOf(TerraformAction.RAISE)
        var selectedSize by mutableIntStateOf(1)
        var cameraMode by mutableStateOf(false)
        var sampleMode by mutableStateOf(false)
        var radiusMeters by mutableFloatStateOf(4f)
        var strengthFraction by mutableFloatStateOf(0.25f)
        val captured = mutableListOf<UiInteractionSound>()
        val haptics = mutableListOf<HapticEffect>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    TerrainSculptDockedPanel(
                        action = selectedAction,
                        brushSize = selectedSize,
                        radiusMeters = radiusMeters,
                        strengthFraction = strengthFraction,
                        cameraMode = cameraMode,
                        sampleMode = sampleMode,
                        lockedHeightMeters = null,
                        canTerraform = true,
                        regionBlocksTerraform = false,
                        onSelectAction = { selectedAction = it },
                        onSelectBrushSize = { selectedSize = it },
                        onRadiusChange = { radiusMeters = it },
                        onStrengthChange = { strengthFraction = it },
                        onCameraModeChange = { cameraMode = it },
                        onToggleSampleMode = { sampleMode = !sampleMode },
                        onClearLockedHeight = {},
                        onHaptic = { haptics += it },
                    )
                }
            }
        }

        for (action in TerraformAction.entries) {
            val node = composeRule.onNodeWithTag("terrain_sculpt_action_${action.name.lowercase()}")
            node.performScrollTo().assertIsDisplayed()
            assertTrue(
                "Action chip ${action.name} height should be >= 48dp",
                node.getUnclippedBoundsInRoot().height >= 48.dp,
            )
        }

        composeRule.onNodeWithTag("terrain_sculpt_action_flatten").performScrollTo().performClick()
        assertEquals(TerraformAction.FLATTEN, selectedAction)

        captured.clear()
        haptics.clear()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_size_2").performScrollTo().performClick().assertIsSelected()
        assertEquals(2, selectedSize)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), captured)
        assertEquals(listOf(HapticEffect.CHIP_TAP), haptics)

        // An already selected tab retains its callback but must not replay a selection cue.
        captured.clear()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_size_2").performClick().assertIsSelected()
        assertEquals(2, selectedSize)
        assertTrue(captured.isEmpty())

        captured.clear()
        haptics.clear()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_mode_camera").performScrollTo().performClick().assertIsSelected()
        assertTrue(cameraMode)
        assertEquals(listOf(UiInteractionSound.SELECTION_TICK), captured)
        assertEquals(listOf(HapticEffect.CHIP_TAP), haptics)

        captured.clear()
        haptics.clear()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_sample_z").performScrollTo().performClick()
        assertTrue(sampleMode)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), captured)
        assertEquals(listOf(HapticEffect.CHIP_TAP), haptics)

        captured.clear()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_radius_slider")
            .performSemanticsAction(SemanticsActions.SetProgress) { action -> assertTrue(action(9f)) }
        composeRule.waitForIdle()
        assertEquals(9f, radiusMeters, 0.001f)
        assertEquals(listOf(UiInteractionSound.SLIDER_DETENT), captured)

        captured.clear()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_strength_slider")
            .performSemanticsAction(SemanticsActions.SetProgress) { action -> assertTrue(action(0.75f)) }
        composeRule.waitForIdle()
        assertEquals(0.75f, strengthFraction, 0.001f)
        assertEquals(listOf(UiInteractionSound.SLIDER_DETENT), captured)
    }

    @Test
    fun topStatusPillDisplaysElevationUndoAndBlockedState() {
        var undoClicks = 0
        var closeClicks = 0
        val captured = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    TerrainSculptTopStatusPill(
                        elevationMeters = 24.5f,
                        lockedHeightMeters = null,
                        stylusPressure = 0.75f,
                        strengthFraction = 0.5f,
                        canTerraform = true,
                        regionBlocksTerraform = false,
                        isConnected = true,
                        undoFeedback = null,
                        onUndo = { undoClicks++ },
                        onClose = { closeClicks++ },
                    )
                }
            }
        }

        composeRule.onNodeWithTag("terrain_sculpt_top_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("terrain_sculpt_telemetry_pill").assertIsDisplayed()
        composeRule.onNodeWithText("24.5 m", substring = true).assertIsDisplayed()
        val undoNode = composeRule.onNodeWithTag("terrain_sculpt_undo_button")
        undoNode.assertIsEnabled()
        assertTrue(undoNode.getUnclippedBoundsInRoot().height >= 48.dp)
        captured.clear()
        undoNode.performClick()
        assertEquals(1, undoClicks)
        assertEquals(listOf(UiInteractionSound.BUTTON_TAP), captured)
        assertEquals("Undo must not close terrain sculpt tool", 0, closeClicks)

        val closeNode = composeRule.onNodeWithTag("terrain_sculpt_close_button")
        assertTrue(closeNode.getUnclippedBoundsInRoot().height >= 48.dp)
        captured.clear()
        closeNode.performClick()
        assertEquals(1, closeClicks)
        // WorldToolAndSessionEffects emits the drawer-close transition, not this button.
        assertTrue(captured.isEmpty())
    }

    @Test
    fun blockedStatusPillDisablesUndoAndShowsBlockedReason() {
        val captured = mutableListOf<UiInteractionSound>()
        var undoClicks = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { captured += it }) {
                    TerrainSculptTopStatusPill(
                        elevationMeters = null,
                        lockedHeightMeters = null,
                        stylusPressure = null,
                        strengthFraction = 0.25f,
                        canTerraform = false,
                        regionBlocksTerraform = true,
                        isConnected = true,
                        undoFeedback = null,
                        onUndo = { undoClicks++ },
                        onClose = {},
                    )
                }
            }
        }

        composeRule.onNodeWithTag("terrain_sculpt_blocked_status").assertIsDisplayed()
        captured.clear()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_undo_button")
            .assertIsNotEnabled()
            .performTouchInput { click(center) }
        composeRule.waitForIdle()
        assertEquals(0, undoClicks)
        assertTrue(captured.isEmpty())
    }

    @Test
    fun parcelAdminShortcutRequestsTerrainSculptWorldTool() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host

        host.requestAppNavigation(
            tab = "WORLD",
            clearMoreScreen = true,
            worldTool = ActiveWorldTool.TERRAIN_SCULPT.name,
        )

        assertEquals("WORLD", host.pendingTabNavigation.value?.second)
        assertEquals(ActiveWorldTool.TERRAIN_SCULPT.name, host.pendingWorldToolNavigation.value?.second)
        assertEquals(WorldToolPresentationMode.DOCKED_VIEWPORT, ActiveWorldTool.TERRAIN_SCULPT.presentationMode)

        val parcel = ParcelInfo(
            localId = 1,
            name = "Test",
            description = "",
            areaSqm = 512,
            ownerId = UUID.randomUUID(),
            maxPrims = 117,
            totalPrims = 0,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.ALLOW_TERRAFORM,
        )
        assertTrue(
            host.session.canTerraformCurrentParcel(
                parcel,
                RegionInfo(name = "Sim", access = 13, handle = 1L, regionFlags = 0L),
            ),
        )
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun terrainSculptStudioPassesPhone320dpInvariants() {
        assertPhoneStressInvariants(
            configName = "terrain_sculpt_phone_320dp",
            viewportWidthDp = 320f,
            viewportHeightDp = 533f,
            fontScale = 1.0f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun terrainSculptStudioPassesPhone360dpFontScale1_5xInvariants() {
        assertPhoneStressInvariants(
            configName = "terrain_sculpt_phone_360dp_1.5x",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            fontScale = 1.5f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun terrainSculptStudioPassesPhone360dpFontScale2_0xInvariants() {
        assertPhoneStressInvariants(
            configName = "terrain_sculpt_phone_360dp_2.0x",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            fontScale = 2.0f,
        )
    }

    @Test
    fun dockedPanelInsideWorldDockedViewportHostFrameScrollsToUtilityRowInLandscapeHalfDetent() {
        RuntimeEnvironment.setQualifiers("w640dp-h360dp-land")
        var cameraMode = false
        var selectedSize = 1

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(
                    modifier = Modifier.size(width = 640.dp, height = 360.dp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    WorldDockedViewportHostFrame(
                        dockedDetent = DockedViewportDetent.COMPACT,
                        viewportMaxHeight = 360.dp,
                        effectiveDockMaxHeight = 160.dp,
                        dockedTrailingDrawerActive = false,
                        isDockedDragging = false,
                        dockedDragDeltaPx = 0f,
                        onDockedDragDeltaChange = {},
                        onDockedDragStarted = {},
                        onDockedDragEnded = {},
                        onApplyDetent = {},
                        onDismissDockedTool = {},
                        scrollableBody = true,
                    ) {
                        TerrainSculptDockedPanel(
                            action = TerraformAction.RAISE,
                            brushSize = selectedSize,
                            radiusMeters = 4f,
                            strengthFraction = 0.25f,
                            cameraMode = cameraMode,
                            sampleMode = false,
                            lockedHeightMeters = null,
                            canTerraform = true,
                            regionBlocksTerraform = false,
                            onSelectAction = {},
                            onSelectBrushSize = { selectedSize = it },
                            onRadiusChange = {},
                            onStrengthChange = {},
                            onCameraModeChange = { cameraMode = it },
                            onToggleSampleMode = {},
                            onClearLockedHeight = {},
                            onHaptic = {},
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_docked_drag_handle")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("terrain_sculpt_utility_row")
            .performScrollTo()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_mode_camera")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue("Camera mode toggle in bottom utility row should be reachable via scroll", cameraMode)

        val _ = composeRule.onNodeWithTag("terrain_sculpt_size_2")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(2, selectedSize)
    }

    @Test
    fun topStatusPillAt320dpAnd360dpKeepsTitleReadableAndCloseButtonInsideBounds() {
        var viewportWidth by mutableStateOf(320.dp)
        var closeClicks = 0
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.width(viewportWidth)) {
                    TerrainSculptTopStatusPill(
                        elevationMeters = 24.5f,
                        lockedHeightMeters = null,
                        stylusPressure = 0.75f,
                        strengthFraction = 0.5f,
                        canTerraform = true,
                        regionBlocksTerraform = false,
                        isConnected = true,
                        undoFeedback = null,
                        onUndo = {},
                        onClose = { closeClicks++ },
                    )
                }
            }
        }

        for (targetWidth in listOf(320.dp, 360.dp)) {
            composeRule.runOnIdle {
                viewportWidth = targetWidth
                closeClicks = 0
            }
            composeRule.waitForIdle()

            val titleBounds = composeRule.onNodeWithText("Terrain Sculpt")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val undoBounds = composeRule.onNodeWithTag("terrain_sculpt_undo_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
            val closeBounds = composeRule.onNodeWithTag("terrain_sculpt_close_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .getUnclippedBoundsInRoot()
            val telemetryBounds = composeRule.onNodeWithTag("terrain_sculpt_telemetry_pill")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            val availableTitleWidth = undoBounds.left - titleBounds.left
            assertTrue(
                "Title region width ($availableTitleWidth) should stay readable (>= 64dp) at $targetWidth",
                titleBounds.width > 0.dp && availableTitleWidth >= 64.dp,
            )
            assertTrue(
                "Close button ($closeBounds) must be >= 48dp wide and inside $targetWidth bounds",
                closeBounds.width >= 48.dp && closeBounds.right <= targetWidth + 1.dp,
            )
            assertTrue(
                "Telemetry pill ($telemetryBounds) should move to second row below close button ($closeBounds) at $targetWidth",
                telemetryBounds.top >= closeBounds.bottom - 2.dp,
            )

            composeRule.onNodeWithTag("terrain_sculpt_close_button").performClick()
            assertEquals(1, closeClicks)
        }
    }

    @Test
    fun brutalistLayoutPreservesAllTags48dpTargetsAndAdaptsAcrossLayoutPacks() {
        var activePack by mutableStateOf(LayoutPacks.BRUTALIST)
        var observedLook: ResolvedLook? = null
        var cameraMode by mutableStateOf(false)
        var sampleMode by mutableStateOf(false)
        var brushSize by mutableIntStateOf(1)
        var undoClicks = 0
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                observedLook = LocalLinkpointLook.current
                Column {
                    TerrainSculptTopStatusPill(
                        elevationMeters = 28.4f,
                        lockedHeightMeters = null,
                        stylusPressure = 0.8f,
                        strengthFraction = 0.5f,
                        canTerraform = true,
                        regionBlocksTerraform = false,
                        isConnected = true,
                        undoFeedback = "Reverted",
                        onUndo = { undoClicks++ },
                        onClose = { closeClicks++ },
                    )
                    TerrainSculptDockedPanel(
                        action = TerraformAction.RAISE,
                        brushSize = brushSize,
                        radiusMeters = 4.0f,
                        strengthFraction = 0.5f,
                        cameraMode = cameraMode,
                        sampleMode = sampleMode,
                        lockedHeightMeters = null,
                        canTerraform = true,
                        regionBlocksTerraform = false,
                        onSelectAction = {},
                        onSelectBrushSize = { brushSize = it },
                        onRadiusChange = {},
                        onStrengthChange = {},
                        onCameraModeChange = { cameraMode = it },
                        onToggleSampleMode = { sampleMode = !sampleMode },
                        onClearLockedHeight = {},
                        onHaptic = {},
                    )
                }
            }
        }

        val brutalistLook = requireNotNull(observedLook)
        assertEquals(RectangleShape, brutalistLook.panelShape)
        assertEquals(RectangleShape, brutalistLook.badgeShape)
        assertEquals(RectangleShape, brutalistLook.buttonShape)
        assertEquals(RectangleShape, brutalistLook.cardShape)
        assertEquals(RectangleShape, brutalistLook.segShape)
        assertEquals(RectangleShape, brutalistLook.statusDotShape)
        assertEquals(1.0f, brutalistLook.hudOverlaySurfaceAlpha, 0.0001f)
        assertEquals(1.0f, brutalistLook.hudOverlayBorderAlpha, 0.0001f)
        assertEquals(SliderThumbStyle.BRUTALIST_BLOCK, brutalistLook.controlProfile.sliderThumbStyle)

        val _ = composeRule.onNodeWithTag("terrain_sculpt_top_pill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_telemetry_pill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_pressure_bars").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_feedback_pill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_docked_panel").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_radius_slider").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("terrain_sculpt_strength_slider").assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val _ = composeRule.onNodeWithTag("terrain_sculpt_undo_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_close_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_mode_camera")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_sample_z")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_size_2")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals(1, undoClicks)
        assertEquals(1, closeClicks)
        assertTrue(cameraMode)
        assertTrue(sampleMode)
        assertEquals(2, brushSize)

        // Switching to Liquid Glass keeps all controls rendered and interactive with layout-resolved tokens
        activePack = LayoutPacks.LIQUID_GLASS
        composeRule.waitForIdle()
        val lgLook = requireNotNull(observedLook)
        assertTrue("Liquid Glass panelShape should not be RectangleShape", lgLook.panelShape != RectangleShape)
        val _ = composeRule.onNodeWithTag("terrain_sculpt_top_pill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_docked_panel").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("terrain_sculpt_mode_sculpt").performClick()
        assertEquals(false, cameraMode)
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun slidersRespondToDpadLeftRightAndAttachFocusRingIndicators() {
        var radius by mutableFloatStateOf(4.0f)
        var strength by mutableFloatStateOf(0.50f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                TerrainSculptDockedPanel(
                    action = TerraformAction.RAISE,
                    brushSize = 1,
                    radiusMeters = radius,
                    strengthFraction = strength,
                    cameraMode = false,
                    sampleMode = false,
                    lockedHeightMeters = null,
                    canTerraform = true,
                    regionBlocksTerraform = false,
                    onSelectAction = {},
                    onSelectBrushSize = {},
                    onRadiusChange = { radius = it },
                    onStrengthChange = { strength = it },
                    onCameraModeChange = {},
                    onToggleSampleMode = {},
                    onClearLockedHeight = {},
                    onHaptic = {},
                )
            }
        }
        composeRule.waitForIdle()

        val radiusNode = composeRule.onNodeWithTag("terrain_sculpt_radius_slider")
        assertHasLinkpointFocusRing(radiusNode.fetchSemanticsNode().layoutInfo.getModifierInfo(), "terrain_sculpt_radius_slider")
        radiusNode.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        radiusNode.assertIsFocused()

        val radiusBefore = radius
        radiusNode.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        assertTrue("Expected DirectionRight to increase radius ($radius > $radiusBefore)", radius > radiusBefore)

        val radiusAfterRight = radius
        radiusNode.performKeyInput { pressKey(Key.DirectionLeft) }
        composeRule.waitForIdle()
        assertTrue("Expected DirectionLeft to decrease radius ($radius < $radiusAfterRight)", radius < radiusAfterRight)

        val strengthNode = composeRule.onNodeWithTag("terrain_sculpt_strength_slider")
        assertHasLinkpointFocusRing(strengthNode.fetchSemanticsNode().layoutInfo.getModifierInfo(), "terrain_sculpt_strength_slider")
        strengthNode.performSemanticsAction(SemanticsActions.RequestFocus)
        composeRule.waitForIdle()
        strengthNode.assertIsFocused()

        val strengthBefore = strength
        strengthNode.performKeyInput { pressKey(Key.DirectionRight) }
        composeRule.waitForIdle()
        assertTrue("Expected DirectionRight to increase strength ($strength > $strengthBefore)", strength > strengthBefore)

        val strengthAfterRight = strength
        strengthNode.performKeyInput { pressKey(Key.DirectionLeft) }
        composeRule.waitForIdle()
        assertTrue("Expected DirectionLeft to decrease strength ($strength < $strengthAfterRight)", strength < strengthAfterRight)

        val customBoxTags = listOf(
            "terrain_sculpt_mode_sculpt",
            "terrain_sculpt_mode_camera",
            "terrain_sculpt_sample_z",
            "terrain_sculpt_size_0",
            "terrain_sculpt_size_1",
            "terrain_sculpt_size_2",
        )
        for (tag in customBoxTags) {
            val node = composeRule.onNodeWithTag(tag)
            assertHasLinkpointFocusRing(node.fetchSemanticsNode().layoutInfo.getModifierInfo(), tag)
        }
    }

    @Test
    fun topStatusPillUndoAndCloseAttachFocusRingIndicators() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                TerrainSculptTopStatusPill(
                    elevationMeters = 21.0f,
                    lockedHeightMeters = null,
                    stylusPressure = null,
                    strengthFraction = 0.5f,
                    canTerraform = true,
                    regionBlocksTerraform = false,
                    isConnected = true,
                    undoFeedback = null,
                    onUndo = {},
                    onClose = {},
                )
            }
        }
        composeRule.waitForIdle()

        for (tag in listOf("terrain_sculpt_undo_button", "terrain_sculpt_close_button")) {
            val node = composeRule.onNodeWithTag(tag)
            assertHasLinkpointFocusRing(node.fetchSemanticsNode().layoutInfo.getModifierInfo(), tag)
        }
    }

    @Test
    fun keypadReticleActionsAppearOnlyInKeypadModeAndRespectTerraformPermissions() {
        var keypadMode by mutableStateOf(KeypadModeState.INACTIVE)
        var canTerraform by mutableStateOf(true)
        var dabCount = 0
        var sampleCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalKeypadMode provides keypadMode) {
                    TerrainSculptDockedPanel(
                        action = TerraformAction.RAISE,
                        brushSize = 1,
                        radiusMeters = 4f,
                        strengthFraction = 0.5f,
                        cameraMode = false,
                        sampleMode = false,
                        lockedHeightMeters = null,
                        canTerraform = canTerraform,
                        regionBlocksTerraform = false,
                        onSelectAction = {},
                        onSelectBrushSize = {},
                        onRadiusChange = {},
                        onStrengthChange = {},
                        onCameraModeChange = {},
                        onToggleSampleMode = {},
                        onClearLockedHeight = {},
                        onHaptic = {},
                        onApplyCenterDab = { dabCount++ },
                        onSampleCenterHeight = { sampleCount++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("terrain_sculpt_keypad_actions_row").assertDoesNotExist()

        keypadMode = KeypadModeState(hasNoTouchscreen = true, hasDpadNavigation = true)
        composeRule.waitForIdle()

        val dabNode = composeRule.onNodeWithTag("terrain_sculpt_keypad_apply_dab")
        val sampleNode = composeRule.onNodeWithTag("terrain_sculpt_keypad_sample_center_z")
        dabNode.assertIsDisplayed().assertIsEnabled()
        sampleNode.assertIsDisplayed().assertIsEnabled()
        assertTrue(dabNode.getUnclippedBoundsInRoot().height >= 48.dp)
        assertTrue(sampleNode.getUnclippedBoundsInRoot().height >= 48.dp)

        dabNode.performClick()
        sampleNode.performClick()
        composeRule.waitForIdle()
        assertEquals(1, dabCount)
        assertEquals(1, sampleCount)

        canTerraform = false
        composeRule.waitForIdle()
        dabNode.assertIsNotEnabled()
        sampleNode.assertIsEnabled()
    }

    private fun assertHasLinkpointFocusRing(
        modifiers: List<androidx.compose.ui.layout.ModifierInfo>,
        tag: String,
    ) {
        val hasRing = modifiers.any { it.modifier.javaClass.simpleName == "LinkpointFocusRingElement" }
        assertTrue("Control '$tag' must attach Modifier.linkpointFocusRingIndicator", hasRing)
    }

    private fun assertTerrainSculptPhoneInvariants(
        configName: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        fontScales: List<Float>,
    ) {
        var activeFontScale by mutableFloatStateOf(fontScales.first())
        RuntimeEnvironment.setFontScale(activeFontScale)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(
                    density = baseDensity.density,
                    fontScale = activeFontScale,
                ),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                    ) {
                        TerrainSculptTopStatusPill(
                            elevationMeters = 24.5f,
                            lockedHeightMeters = null,
                            stylusPressure = 0.75f,
                            strengthFraction = 0.5f,
                            canTerraform = true,
                            regionBlocksTerraform = false,
                            isConnected = true,
                            undoFeedback = null,
                            onUndo = {},
                            onClose = {},
                        )
                        TerrainSculptDockedPanel(
                            action = TerraformAction.RAISE,
                            brushSize = 1,
                            radiusMeters = 4f,
                            strengthFraction = 0.25f,
                            cameraMode = false,
                            sampleMode = false,
                            lockedHeightMeters = null,
                            canTerraform = true,
                            regionBlocksTerraform = false,
                            onSelectAction = {},
                            onSelectBrushSize = {},
                            onRadiusChange = {},
                            onStrengthChange = {},
                            onCameraModeChange = {},
                            onToggleSampleMode = {},
                            onClearLockedHeight = {},
                            onHaptic = {},
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }

        for (scale in fontScales) {
            composeRule.runOnUiThread {
                activeFontScale = scale
            }
            composeRule.waitForIdle()

            val violations = LayoutInvariantChecker.collectSurfaceViolations(
                composeRule = composeRule,
                surfaceId = "terrain_sculpt_studio",
                surfaceDisplayName = "Terrain Sculpt Studio",
                configName = "${configName}_font_${scale}x",
                viewportWidthDp = viewportWidthDp,
                viewportHeightDp = viewportHeightDp,
                fontScale = scale,
            )
            assertTrue(
                "Unexpected layout invariant violations on Terrain Sculpt Studio " +
                    "(${viewportWidthDp.toInt()}x${viewportHeightDp.toInt()}dp, ${scale}x): " +
                    violations.joinToString("\n") { it.formatMessage() },
                violations.isEmpty(),
            )
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun phone320dpTerrainSculptControlsPassLayoutInvariants() {
        assertTerrainSculptPhoneInvariants(
            configName = "terrain_sculpt_phone_320dp",
            viewportWidthDp = 320f,
            viewportHeightDp = 533f,
            fontScales = listOf(1.0f),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun phone360dpScaledFontTerrainSculptControlsPassLayoutInvariants() {
        assertTerrainSculptPhoneInvariants(
            configName = "terrain_sculpt_phone_360dp",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            fontScales = listOf(1.0f, 1.5f, 2.0f),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun lcarsDockedPanelRendersPanelSpineWithoutLayoutViolations() {
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(
                    palette = Palettes.byKey("lcars_tng"),
                    layout = CanonicalLayoutPacks.LCARS,
                ) {
                    Surface(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState()),
                        ) {
                            TerrainSculptDockedPanel(
                                action = TerraformAction.RAISE,
                                brushSize = 1,
                                radiusMeters = 4f,
                                strengthFraction = 0.25f,
                                cameraMode = false,
                                sampleMode = false,
                                lockedHeightMeters = null,
                                canTerraform = true,
                                regionBlocksTerraform = false,
                                onSelectAction = {},
                                onSelectBrushSize = {},
                                onRadiusChange = {},
                                onStrengthChange = {},
                                onCameraModeChange = {},
                                onToggleSampleMode = {},
                                onClearLockedHeight = {},
                                onHaptic = {},
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val panelBounds = composeRule.onNodeWithTag("terrain_sculpt_docked_panel", useUnmergedTree = true)
            .assertIsDisplayed()
            .getBoundsInRoot()
        val spineBounds = composeRule.onNode(
            hasTestTag(LCARS_PANEL_SPINE_TAG) and hasAnyAncestor(hasTestTag("terrain_sculpt_docked_panel")),
            useUnmergedTree = true,
        )
            .assertIsDisplayed()
            .getBoundsInRoot()

        assertTrue(
            "Expected LCARS panel spine to have positive width, got ${spineBounds.width}",
            spineBounds.width > 0.dp,
        )
        assertTrue(
            "Expected LCARS panel spine height (${spineBounds.height}) to span docked panel height (${panelBounds.height})",
            spineBounds.height >= panelBounds.height - 1.dp,
        )
        assertTrue(
            "Expected LCARS panel spine to stay within panel horizontal bounds ($panelBounds), got $spineBounds",
            spineBounds.left >= panelBounds.left - 1.dp && spineBounds.right <= panelBounds.right + 1.dp,
        )

        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = "terrain_sculpt_docked_lcars",
            surfaceDisplayName = "Terrain Sculpt Docked Panel (LCARS)",
            configName = "terrain_sculpt_lcars_360dp",
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            fontScale = 1.0f,
        )
        assertTrue(
            "Expected zero layout invariant violations in LCARS mode, got:\n" +
                violations.joinToString("\n") { it.formatMessage() },
            violations.isEmpty(),
        )
    }

    @Test
    fun nonSpinePackOmitsLcarsPanelSpine() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = CanonicalLayoutPacks.POLISHED,
            ) {
                TerrainSculptDockedPanel(
                    action = TerraformAction.RAISE,
                    brushSize = 1,
                    radiusMeters = 4f,
                    strengthFraction = 0.25f,
                    cameraMode = false,
                    sampleMode = false,
                    lockedHeightMeters = null,
                    canTerraform = true,
                    regionBlocksTerraform = false,
                    onSelectAction = {},
                    onSelectBrushSize = {},
                    onRadiusChange = {},
                    onStrengthChange = {},
                    onCameraModeChange = {},
                    onToggleSampleMode = {},
                    onClearLockedHeight = {},
                    onHaptic = {},
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("terrain_sculpt_docked_panel", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag(LCARS_PANEL_SPINE_TAG, useUnmergedTree = true)
            .assertDoesNotExist()
    }

    @Test
    fun lcarsDockedPanelEmbeddedInPanelSpineDoesNotRenderDuplicateSpine() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("lcars_tng"),
                layout = CanonicalLayoutPacks.LCARS,
            ) {
                CompositionLocalProvider(LocalEmbeddedInPanelSpine provides true) {
                    TerrainSculptDockedPanel(
                        action = TerraformAction.RAISE,
                        brushSize = 1,
                        radiusMeters = 4f,
                        strengthFraction = 0.25f,
                        cameraMode = false,
                        sampleMode = false,
                        lockedHeightMeters = null,
                        canTerraform = true,
                        regionBlocksTerraform = false,
                        onSelectAction = {},
                        onSelectBrushSize = {},
                        onRadiusChange = {},
                        onStrengthChange = {},
                        onCameraModeChange = {},
                        onToggleSampleMode = {},
                        onClearLockedHeight = {},
                        onHaptic = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("terrain_sculpt_docked_panel", useUnmergedTree = true)
            .assertIsDisplayed()
        composeRule.onNodeWithTag(LCARS_PANEL_SPINE_TAG, useUnmergedTree = true)
            .assertDoesNotExist()
    }
}
