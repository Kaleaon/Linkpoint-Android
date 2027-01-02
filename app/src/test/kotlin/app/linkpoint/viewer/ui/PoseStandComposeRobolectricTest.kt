package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.AoRuntimeState
import app.linkpoint.core.tools.PoseStandStance
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.PrefsKeyRegistry
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.ui.components.PoseStandControlCard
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
import kotlin.math.abs
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PoseStandComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun bodyShapeStudioTogglePausesAndRestoresAoAndSwitchesStances() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPoseStandAutoStand(false)
        host.setPoseStandEnabled(false)
        host.setAoEnabled(true)
        assertTrue(host.aoProfile.value.enabled)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BodyShapeStudioSheet(host = host, onClose = {})
            }
        }

        // Utilities (Pose Stand) are collapsed by default; open via header overflow menu.
        composeRule.onNodeWithTag("shape_header_overflow_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shape_overflow_pose_stand").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("shape_studio_list")
            .performScrollToNode(hasTestTag("shape_studio_pose_stand_card"))
        composeRule.onNodeWithTag("shape_studio_pose_stand_card").assertIsDisplayed()
        val poseStandToggle = composeRule.onNodeWithTag("shape_studio_pose_stand_toggle")
            .performScrollTo()
            .assertIsDisplayed()
        assertTrue(
            "shape_studio_pose_stand_toggle touch height must be >= 48.dp",
            with(composeRule.density) { poseStandToggle.fetchSemanticsNode().touchBoundsInRoot.height.toDp() } >= 48.dp,
        )
        composeRule.onNodeWithTag("shape_studio_pose_stand_auto_stand")
            .performScrollTo()
            .assertIsDisplayed()

        // Activate Pose Stand -> pauses AO and displays AO Paused badge
        composeRule.onNodeWithTag("shape_studio_pose_stand_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(host.poseStandState.value.active)
        assertTrue(host.poseStandState.value.aoPausedByStand)
        assertFalse(host.aoProfile.value.enabled)
        composeRule.onNodeWithTag("shape_studio_pose_stand_ao_paused").assertIsDisplayed()

        // Switch stance to Arms Forward
        composeRule.onNodeWithTag("shape_studio_pose_stand_stances")
            .performScrollTo()
            .performScrollToNode(hasTestTag("shape_studio_pose_stand_stance_arms_forward"))
        val armsForwardNode = composeRule.onNodeWithTag("shape_studio_pose_stand_stance_arms_forward")
        assertTrue(
            "shape_studio_pose_stand_stance_arms_forward touch height must be >= 48.dp",
            with(composeRule.density) { armsForwardNode.fetchSemanticsNode().touchBoundsInRoot.height.toDp() } >= 48.dp,
        )
        armsForwardNode.performClick()
        composeRule.waitForIdle()
        assertEquals(PoseStandStance.ARMS_FORWARD, host.poseStandState.value.selectedStance)
        assertEquals("arms_forward", host.prefs.poseStandSelectedStance)

        // Deactivate Pose Stand -> restores AO enabled state
        composeRule.onNodeWithTag("shape_studio_pose_stand_toggle").performClick()
        composeRule.waitForIdle()
        assertFalse(host.poseStandState.value.active)
        assertTrue(host.aoProfile.value.enabled)
        assertEquals(0, composeRule.onAllNodesWithTag("shape_studio_pose_stand_ao_paused").fetchSemanticsNodes().size)
    }

    @Test
    fun autoStandActivatesWhenBodyShapeStudioOpensAndReleasesOnClose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPoseStandEnabled(false)
        host.setAoEnabled(true)
        host.setPoseStandAutoStand(true)

        var showSheet by mutableStateOf(true)
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showSheet) {
                    BodyShapeStudioSheet(host = host, onClose = { showSheet = false })
                }
            }
        }
        composeRule.waitForIdle()

        assertTrue(host.poseStandState.value.active)
        assertTrue(host.poseStandState.value.autoStandActivated)
        assertFalse(host.aoProfile.value.enabled)

        showSheet = false
        composeRule.waitForIdle()

        assertFalse(host.poseStandState.value.active)
        assertTrue(host.aoProfile.value.enabled)
    }

    @Test
    fun quickPrefsDrawerExposesPoseStandWithoutClosingDrawer() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPoseStandEnabled(false)
        var closed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                QuickPrefsDrawer(host = host, onClose = { closed = true })
            }
        }

        composeRule.onNodeWithTag("quick_prefs_pose_stand_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("quick_prefs_pose_stand_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertTrue(host.poseStandState.value.active)
        assertFalse(closed)
    }

    @Test
    fun appearanceEditorTabExposesPoseStandControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPoseStandEnabled(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                AppearanceEditorTab(host = host)
            }
        }

        composeRule.onNodeWithTag("appearance_pose_stand_card").assertIsDisplayed()
        composeRule.onNodeWithTag("appearance_pose_stand_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(host.poseStandState.value.active)
    }

    @Test
    fun phototoolsDrawerExposesPoseStandControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPoseStandEnabled(false)
        var closed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PhototoolsDrawer(host = host, cameraRig = null, onClose = { closed = true })
            }
        }

        composeRule.onNodeWithTag("phototools_pose_stand_card").assertIsDisplayed()
        composeRule.onNodeWithTag("phototools_pose_stand_toggle").performClick()
        composeRule.waitForIdle()

        assertTrue(host.poseStandState.value.active)
        assertFalse(closed)
    }

    @Test
    fun scriptedHudAoConflictDisplaysNonBlockingHintWhileStandActive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPoseStandEnabled(true)
        host.aoRuntime.value = AoRuntimeState(
            enabled = false,
            hudAoConflictDetected = true,
            hudAoConflictSourceName = "Vista Bento AO HUD",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                BodyShapeStudioSheet(host = host, onClose = {})
            }
        }

        composeRule.onNodeWithTag("shape_studio_list")
            .performScrollToNode(hasTestTag("shape_utilities_accordion"))
        composeRule.onNodeWithTag("shape_utilities_accordion").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("shape_studio_pose_stand_hud_ao_hint")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun poseStandPrefsKeysAreAllowlistedInPrefsKeyRegistry() {
        assertFalse(PrefsKeyRegistry.isExcludedKey(Prefs.KEY_POSE_STAND_AUTO_STAND))
        assertNotNull(PrefsKeyRegistry.resolve(Prefs.KEY_POSE_STAND_AUTO_STAND))
        assertFalse(PrefsKeyRegistry.isExcludedKey(Prefs.KEY_POSE_STAND_SELECTED_STANCE))
        assertNotNull(PrefsKeyRegistry.resolve(Prefs.KEY_POSE_STAND_SELECTED_STANCE))
    }

    @Test
    fun offlineActivationUsesLocalPreviewWithoutErrors() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = host.session.selfId
        host.setPoseStandEnabled(false)
        host.selectPoseStandStance(PoseStandStance.T_POSE)

        host.setPoseStandEnabled(true)
        assertTrue(host.poseStandState.value.active)
        assertEquals(PoseStandStance.T_POSE, host.poseStandState.value.localPreviewStance)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PoseStandControlCard(host = host, tagPrefix = "offline_preview")
            }
        }
        composeRule.onNodeWithTag("offline_preview_pose_stand_local_preview")
            .assertIsDisplayed()
        if (selfId != null) {
            assertEquals(PoseStandStance.T_POSE.animationId, host.session.scene.localPreviewAnimation(selfId))
        }

        host.setPoseStandEnabled(false)
        assertFalse(host.poseStandState.value.active)
        assertNull(host.poseStandState.value.localPreviewStance)
        assertEquals(
            0,
            composeRule.onAllNodesWithTag("offline_preview_pose_stand_local_preview")
                .fetchSemanticsNodes().size,
        )
        if (selfId != null) {
            assertNull(host.session.scene.localPreviewAnimation(selfId))
        }
    }

    @Test
    fun poseStandControlCardUsesThemedSurfaceShapeAndRaisedBevelInWin95() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPoseStandEnabled(false)
        val outerBackdrop = Color(0xFFFF00FF)
        var activePack by mutableStateOf(LayoutPacks.WIN95)
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(palette = Palettes.byKey("retro_os"), layout = activePack) {
                    Box(modifier = Modifier.background(outerBackdrop).padding(8.dp)) {
                        PoseStandControlCard(host = host, tagPrefix = "themed_check")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("themed_check_pose_stand_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("themed_check_pose_stand_toggle").assertIsDisplayed()

        val win95Bitmap = captureNodeBitmap(rootView, "themed_check_pose_stand_card")
        val topLeftCorner = Color(win95Bitmap.getPixel(0, 0))
        assertTrue(
            "WIN95 PoseStandControlCard must have 0dp sharp corners (top-left pixel must not be backdrop)",
            abs(topLeftCorner.red - outerBackdrop.red) > 0.1f ||
                abs(topLeftCorner.green - outerBackdrop.green) > 0.1f ||
                abs(topLeftCorner.blue - outerBackdrop.blue) > 0.1f,
        )
        val midX = win95Bitmap.width / 2
        val topLum = ColorContrast.relativeLuminance(Color(win95Bitmap.getPixel(midX, 0)))
        val bottomLum = ColorContrast.relativeLuminance(Color(win95Bitmap.getPixel(midX, win95Bitmap.height - 1)))
        assertTrue(
            "WIN95 PoseStandControlCard must render raised 3D bevel (top=$topLum > bottom=$bottomLum)",
            topLum > bottomLum,
        )

        // Switching to a rounded pack resolves rounded corners via ThemedSurface(role = CARD).
        composeRule.runOnIdle { activePack = LayoutPacks.POLISHED }
        val polishedBitmap = captureNodeBitmap(rootView, "themed_check_pose_stand_card")
        val polishedCorner = Color(polishedBitmap.getPixel(0, 0))
        assertTrue(
            "POLISHED PoseStandControlCard must retain rounded corners (top-left pixel stays backdrop)",
            abs(polishedCorner.red - outerBackdrop.red) <= 0.04f &&
                abs(polishedCorner.green - outerBackdrop.green) <= 0.04f &&
                abs(polishedCorner.blue - outerBackdrop.blue) <= 0.04f,
        )
    }

    @Test
    fun poseStandActiveStatusDotUsesSquareCornersInArtDecoAndCircularInLiquidGlass() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPoseStandEnabled(true)
        var activePack by mutableStateOf(LayoutPacks.RULE_RAIL)
        var observedLook: ResolvedLook? = null
        var observedPrimary = Color.Unspecified
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(
                    palette = Palettes.byKey("deco"),
                    layout = activePack,
                ) {
                    observedLook = LocalLinkpointLook.current
                    observedPrimary = MaterialTheme.colorScheme.primary
                    PoseStandControlCard(host = host, tagPrefix = "dot_shape_check")
                }
            }
        }

        val _ = composeRule.onNodeWithTag("dot_shape_check_pose_stand_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("dot_shape_check_pose_stand_toggle").assertIsDisplayed()
        assertEquals(RectangleShape, observedLook?.statusDotShape)
        assertEquals(RectangleShape, observedLook?.hudStatusIndicatorShape)

        val artDecoToggle = captureNodeBitmap(rootView, "dot_shape_check_pose_stand_status_dot", useUnmergedTree = true)
        val artDecoDotLeft = 0
        val artDecoDotTop = 0
        val artDecoCorner = Color(artDecoToggle.getPixel(artDecoDotLeft, artDecoDotTop))
        val artDecoCenter = Color(artDecoToggle.getPixel(artDecoDotLeft + 4, artDecoDotTop + 4))
        assertTrue(
            "Art Deco PoseStand active status dot center must be filled with primary color",
            colorsClose(artDecoCenter, observedPrimary),
        )
        assertTrue(
            "Art Deco PoseStand active status dot must have 0dp sharp corners (top-left pixel matches primary)",
            colorsClose(artDecoCorner, observedPrimary),
        )

        composeRule.runOnIdle { activePack = LayoutPacks.LIQUID_GLASS }
        val _ = composeRule.onNodeWithTag("dot_shape_check_pose_stand_toggle").assertIsDisplayed()
        assertEquals(CircleShape, observedLook?.statusDotShape)
        assertEquals(CircleShape, observedLook?.hudStatusIndicatorShape)

        val lgToggle = captureNodeBitmap(rootView, "dot_shape_check_pose_stand_status_dot", useUnmergedTree = true)
        val lgDotLeft = 0
        val lgDotTop = 0
        val lgCorner = Color(lgToggle.getPixel(lgDotLeft, lgDotTop))
        val lgCenter = Color(lgToggle.getPixel(lgDotLeft + 4, lgDotTop + 4))
        assertTrue(
            "Liquid Glass PoseStand active status dot center must be filled with primary color",
            colorsClose(lgCenter, observedPrimary),
        )
        assertTrue(
            "Liquid Glass PoseStand active status dot must keep circular corners (top-left pixel must not be primary)",
            !colorsClose(lgCorner, observedPrimary),
        )
    }

    @Test
    fun poseStandControlCardExposesSwitchToggleStateMergedAutoStandAndStanceRadioGroup() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPoseStandAutoStand(false)
        host.setPoseStandEnabled(false)
        host.selectPoseStandStance(PoseStandStance.T_POSE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PoseStandControlCard(
                    host = host,
                    tagPrefix = "semantics_check",
                    showAutoStandToggle = true,
                )
            }
        }

        val switchRoleMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
        val radioRoleMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)
        val selectableGroupMatcher = SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup)

        // 1. Pose Stand On/Off pill exposes Role.Switch + ToggleableState (not Selected)
        val toggleNode = composeRule.onNodeWithTag("semantics_check_pose_stand_toggle")
        toggleNode
            .assertIsDisplayed()
            .assert(switchRoleMatcher)
            .assertIsOff()
        assertTrue(
            "semantics_check_pose_stand_toggle touch height must be >= 48.dp",
            with(composeRule.density) { toggleNode.fetchSemanticsNode().touchBoundsInRoot.height.toDp() } >= 48.dp,
        )
        assertNull(
            "Pose Stand toggle should use ToggleableState instead of Selected",
            toggleNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )

        toggleNode.performClick()
        composeRule.waitForIdle()
        toggleNode
            .assert(switchRoleMatcher)
            .assertIsOn()
        assertEquals(
            ToggleableState.On,
            toggleNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState),
        )

        toggleNode.performClick()
        composeRule.waitForIdle()
        toggleNode.assertIsOff()

        // 2. Auto-Stand merges its label and switch into a single Role.Switch focus stop
        val autoStandLabel = app.getString(R.string.world_pose_stand_auto_stand)
        val autoStandNode = composeRule.onNodeWithTag("semantics_check_pose_stand_auto_stand")
        autoStandNode
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(switchRoleMatcher)
            .assert(hasText(autoStandLabel))
            .assertIsOff()
        assertEquals(
            "Only Pose Stand pill and merged Auto-Stand row should expose Role.Switch",
            2,
            composeRule.onAllNodes(switchRoleMatcher).fetchSemanticsNodes().size,
        )

        autoStandNode.performClick()
        composeRule.waitForIdle()
        assertTrue(host.poseStandState.value.autoStandOnShapeStudio)
        autoStandNode.assertIsOn()

        // 3. Stance LazyRow exposes SelectableGroup and each chip exposes Role.RadioButton + Selected
        val stancesRow = composeRule.onNodeWithTag("semantics_check_pose_stand_stances")
        stancesRow
            .assertIsDisplayed()
            .assert(selectableGroupMatcher)

        val tPoseChip = composeRule.onNodeWithTag("semantics_check_pose_stand_stance_t_pose")
        tPoseChip
            .assertIsDisplayed()
            .assert(radioRoleMatcher)
            .assertIsSelected()
        assertTrue(
            "tPoseChip touch height must be >= 48.dp",
            with(composeRule.density) { tPoseChip.fetchSemanticsNode().touchBoundsInRoot.height.toDp() } >= 48.dp,
        )

        stancesRow.performScrollToNode(hasTestTag("semantics_check_pose_stand_stance_arms_forward"))
        val armsForwardChip = composeRule.onNodeWithTag("semantics_check_pose_stand_stance_arms_forward")
        armsForwardChip
            .assertIsDisplayed()
            .assert(radioRoleMatcher)
            .assertIsNotSelected()
        assertTrue(
            "armsForwardChip touch height must be >= 48.dp",
            with(composeRule.density) { armsForwardChip.fetchSemanticsNode().touchBoundsInRoot.height.toDp() } >= 48.dp,
        )
        armsForwardChip.performClick()
        composeRule.waitForIdle()

        armsForwardChip.assertIsSelected()
        stancesRow.performScrollToNode(hasTestTag("semantics_check_pose_stand_stance_t_pose"))
        tPoseChip.assertIsNotSelected()
    }

    @Test
    fun poseStandControlCardRendersTransparentHairlineTabsInSwissGridWithPreservedSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setPoseStandAutoStand(false)
        host.setPoseStandEnabled(true)
        host.selectPoseStandStance(PoseStandStance.T_POSE)

        var observedLook: ResolvedLook? = null
        var observedCardContainer = Color.Unspecified
        var observedUnderlineColor = Color.Unspecified
        lateinit var rootView: View

        composeRule.setContent {
            rootView = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LinkpointTheme(
                    palette = Palettes.byKey("material_design_light"),
                    layout = LayoutPacks.SWISS,
                ) {
                    val look = LocalLinkpointLook.current
                    val surfaceColor = MaterialTheme.colorScheme.surface
                    observedLook = look
                    observedCardContainer = surfaceColor
                    observedUnderlineColor = look.chipActiveContainer
                    Box(modifier = Modifier.background(surfaceColor)) {
                        PoseStandControlCard(
                            host = host,
                            tagPrefix = "swiss_check",
                            showAutoStandToggle = true,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        assertFalse("Swiss Grid must disable filled chips", requireNotNull(observedLook).chipsEnabled)

        val switchRoleMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)
        val radioRoleMatcher = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

        val toggleNode = composeRule.onNodeWithTag("swiss_check_pose_stand_toggle")
        toggleNode
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(switchRoleMatcher)
            .assertIsOn()
        assertNull(
            "Swiss Grid Pose Stand toggle must expose ToggleableState without Selected",
            toggleNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Selected),
        )

        val tPoseChip = composeRule.onNodeWithTag("swiss_check_pose_stand_stance_t_pose")
        tPoseChip
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assert(radioRoleMatcher)
            .assertIsSelected()

        // Both active toggle and selected stance must have transparent interiors (matching card container)
        // and draw a bottom hairline underline in Swiss Grid.
        val toggleBitmap = captureNodeBitmap(rootView, "swiss_check_pose_stand_toggle")
        val toggleTopMid = Color(toggleBitmap.getPixel(toggleBitmap.width / 2, 2))
        val toggleBottomMid = Color(toggleBitmap.getPixel(toggleBitmap.width / 2, toggleBitmap.height - 1))
        assertTrue(
            "Swiss Grid active Pose Stand toggle interior must be transparent over card container",
            colorsClose(toggleTopMid, observedCardContainer),
        )
        assertTrue(
            "Swiss Grid active Pose Stand toggle must draw bottom hairline underline",
            colorsClose(toggleBottomMid, observedUnderlineColor),
        )

        val stanceBitmap = captureNodeBitmap(rootView, "swiss_check_pose_stand_stance_t_pose")
        val stanceTopMid = Color(stanceBitmap.getPixel(stanceBitmap.width / 2, 2))
        val stanceBottomMid = Color(stanceBitmap.getPixel(stanceBitmap.width / 2, stanceBitmap.height - 1))
        assertTrue(
            "Swiss Grid selected stance chip interior must be transparent over card container",
            colorsClose(stanceTopMid, observedCardContainer),
        )
        assertTrue(
            "Swiss Grid selected stance chip must draw bottom hairline underline",
            colorsClose(stanceBottomMid, observedUnderlineColor),
        )

        // Interactive callbacks still work in Swiss Grid
        val stancesRow = composeRule.onNodeWithTag("swiss_check_pose_stand_stances")
        stancesRow.performScrollToNode(hasTestTag("swiss_check_pose_stand_stance_arms_forward"))
        composeRule.onNodeWithTag("swiss_check_pose_stand_stance_arms_forward")
            .assertHeightIsAtLeast(48.dp)
            .assert(radioRoleMatcher)
            .assertIsNotSelected()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(PoseStandStance.ARMS_FORWARD, host.poseStandState.value.selectedStance)

        toggleNode.performClick()
        composeRule.waitForIdle()
        assertFalse(host.poseStandState.value.active)
        toggleNode.assertIsOff()
    }

    private fun colorsClose(a: Color, b: Color, tolerance: Float = 0.08f): Boolean = abs(a.red - b.red) <= tolerance &&
        abs(a.green - b.green) <= tolerance &&
        abs(a.blue - b.blue) <= tolerance

    private fun captureNodeBitmap(
        rootView: View,
        tag: String,
        useUnmergedTree: Boolean = false,
    ): Bitmap {
        composeRule.waitForIdle()
        // Callers can pass useUnmergedTree = true for nodes nested inside merged semantics (e.g. status dots).
        val bounds = composeRule.onNodeWithTag(tag, useUnmergedTree = useUnmergedTree).fetchSemanticsNode().boundsInRoot
        val fullBitmap = createBitmap(
            width = rootView.width.coerceAtLeast(1),
            height = rootView.height.coerceAtLeast(1),
            config = Bitmap.Config.ARGB_8888,
        )
        composeRule.runOnIdle {
            rootView.draw(Canvas(fullBitmap))
        }
        val left = bounds.left.roundToInt().coerceIn(0, fullBitmap.width - 1)
        val top = bounds.top.roundToInt().coerceIn(0, fullBitmap.height - 1)
        val width = bounds.width.roundToInt().coerceIn(1, fullBitmap.width - left)
        val height = bounds.height.roundToInt().coerceIn(1, fullBitmap.height - top)
        return Bitmap.createBitmap(fullBitmap, left, top, width, height)
    }
}
