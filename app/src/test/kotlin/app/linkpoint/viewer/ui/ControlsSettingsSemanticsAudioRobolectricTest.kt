package app.linkpoint.viewer.ui

import android.content.Context
import android.view.KeyEvent
import android.widget.FrameLayout
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.input.GamepadButtonCatalog
import app.linkpoint.viewer.input.GamepadLiveState
import app.linkpoint.viewer.input.InputConfig
import app.linkpoint.viewer.input.KeyChord
import app.linkpoint.viewer.input.WorldAction
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.LocalHapticsEnabled
import app.linkpoint.viewer.ui.components.LocalUiAudioFeedback
import app.linkpoint.viewer.ui.components.UiInteractionSound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Behavioral Robolectric Compose tests verifying that Controls settings binding chips and
 * controller mapping hotspots preserve TalkBack semantics (`contentDescription`,
 * `stateDescription`, `role`, and localized `onClick` action labels) and dispatch UI interaction
 * audio (and haptics for controller hotspots) when activated through Compose semantics.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ControlsSettingsSemanticsAudioRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class RecordingHapticView(context: Context) : FrameLayout(context) {
        val performedConstants = mutableListOf<Int>()

        override fun performHapticFeedback(feedbackConstant: Int): Boolean {
            performedConstants += feedbackConstant
            return true
        }
    }

    @Test
    fun controlsSettingsBindingChipsPreserveSemanticsAndEmitButtonTapAudioOnPerformClick() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val config = host.worldInput.config.value
        val action = WorldAction.MOVE_FORWARD
        val actionText = app.getString(action.labelRes)
        val chords = config.keyBindings[action].orEmpty()
        val primaryKey = chords.getOrNull(0)
        val secondaryKey = chords.getOrNull(1)
        val gamepadCode = config.gamepadBindings[action] ?: 0
        val unboundLabel = app.getString(R.string.settings_controls_binding_unbound)
        val boundLabel = app.getString(R.string.settings_controls_binding_bound)
        val primaryVisibleLabel = primaryKey?.displayLabel() ?: unboundLabel
        val secondaryVisibleLabel = secondaryKey?.displayLabel() ?: app.getString(R.string.settings_controls_binding_add_alt)
        val gamepadVisibleLabel = if (gamepadCode != 0) {
            KeyChord.gamepadButtonLabel(gamepadCode)
        } else {
            app.getString(R.string.settings_controls_binding_pad_none)
        }

        val capturedSounds = mutableListOf<UiInteractionSound>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                    ControlsSettingsScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("controls_tab_bindings").performClick()
        composeRule.waitForIdle()

        val chipCases = listOf(
            Triple(
                "bind_key_primary_${action.name.lowercase()}",
                app.getString(R.string.settings_controls_primary_key_cd, primaryVisibleLabel, actionText),
                Pair(
                    if (primaryKey != null) boundLabel else unboundLabel,
                    app.getString(R.string.settings_controls_rebind_primary_action, actionText),
                ),
            ),
            Triple(
                "bind_key_secondary_${action.name.lowercase()}",
                app.getString(R.string.settings_controls_alternate_key_cd, secondaryVisibleLabel, actionText),
                Pair(
                    if (secondaryKey != null) boundLabel else unboundLabel,
                    app.getString(R.string.settings_controls_rebind_alternate_action, actionText),
                ),
            ),
            Triple(
                "bind_gamepad_${action.name.lowercase()}",
                app.getString(R.string.settings_controls_gamepad_button_cd, gamepadVisibleLabel, actionText),
                Pair(
                    if (gamepadCode != 0) boundLabel else unboundLabel,
                    app.getString(R.string.settings_controls_rebind_controller_action, actionText),
                ),
            ),
        )

        for ((tag, expectedCd, stateAndLabel) in chipCases) {
            val (expectedState, expectedActionLabel) = stateAndLabel
            capturedSounds.clear()
            val _ = composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasTestTag(tag))
            composeRule.waitForIdle()
            val node = composeRule.onNodeWithTag(tag)
            val _ = node
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expectedState))
                .assertContentDescriptionEquals(expectedCd)
            assertEquals(
                expectedActionLabel,
                node.fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick)?.label,
            )

            // Activate via Compose semantics OnClick (TalkBack / Switch Access / Voice Access path).
            val _ = node.performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()
            assertEquals(
                "Expected single BUTTON_TAP followed by capture dialog DRAWER_OPEN for $tag (semantics OnClick)",
                listOf(UiInteractionSound.BUTTON_TAP, UiInteractionSound.DRAWER_OPEN),
                capturedSounds,
            )

            // Dismiss the opened capture dialog before verifying touch performClick().
            val _ = composeRule.onNodeWithTag("controls_capture_cancel").performClick()
            composeRule.waitForIdle()

            capturedSounds.clear()
            val _ = composeRule.onNodeWithTag(tag).performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Expected single BUTTON_TAP followed by capture dialog DRAWER_OPEN for $tag (performClick)",
                listOf(UiInteractionSound.BUTTON_TAP, UiInteractionSound.DRAWER_OPEN),
                capturedSounds,
            )

            // Dismiss the opened capture dialog before testing the next chip.
            val _ = composeRule.onNodeWithTag("controls_capture_cancel").performClick()
            composeRule.waitForIdle()
        }
    }

    @Test
    fun controllerDiagramShoulderAndPadHotspotsPreserveSemanticsAndEmitAudioAndHapticsOnPerformClick() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val recordingView = RecordingHapticView(app)
        val capturedSounds = mutableListOf<UiInteractionSound>()
        val selectedButtons = mutableListOf<Int>()
        val config = InputConfig()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(
                    LocalView provides recordingView,
                    LocalHapticsEnabled provides true,
                    LocalUiAudioFeedback provides { capturedSounds += it },
                ) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        VisualGameControllerPanel(
                            config = config,
                            connectedGamepads = emptyList(),
                            liveState = GamepadLiveState(),
                            selectedButtonCode = null,
                            onSelectButton = { selectedButtons += it },
                            onApplyPreset = {},
                            onChangeLeftStickMode = {},
                            onClearAllGamepad = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val chipTapConstant = LinkpointHaptics.resolveConstant(HapticEffect.CHIP_TAP)
        val hotspotCodes = listOf(
            KeyEvent.KEYCODE_BUTTON_L1, // ShoulderButtonHotspot
            KeyEvent.KEYCODE_BUTTON_A, // PadNodeButton
        )

        for (code in hotspotCodes) {
            val spec = GamepadButtonCatalog.byKeyCode(code)!!
            val boundAction = config.actionForGamepadButton(code)
            val localizedFullName = app.getString(spec.fullNameRes)
            val localizedShortAction = app.getString(ControllerMappingLabels.shortActionLabelRes(boundAction))
            val localizedFullAction = boundAction?.let { app.getString(it.labelRes) }
            val expectedCd = ControllerMappingAccessibility.hotspotContentDescription(
                spec = spec,
                boundAction = boundAction,
                localizedFullName = localizedFullName,
                localizedShortAction = localizedShortAction,
                localizedFullAction = localizedFullAction,
            )
            val expectedState = ControllerMappingAccessibility.hotspotStateDescription(
                pressed = false,
                selected = false,
                isBound = boundAction != null,
                localizedSelected = app.getString(R.string.settings_language_selected_cd),
                localizedPressed = app.getString(R.string.settings_controller_mapping_state_pressed),
                localizedBound = app.getString(R.string.settings_controls_binding_bound),
                localizedUnbound = app.getString(R.string.settings_controller_mapping_unbound),
            )
            val expectedActionLabel = app.getString(R.string.settings_controller_map_button_action, localizedFullName)

            val node = composeRule.onNodeWithTag("pad_hotspot_$code")
            val _ = node
                .performScrollTo()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, expectedState))
                .assertContentDescriptionEquals(expectedCd)
            assertEquals(
                expectedActionLabel,
                node.fetchSemanticsNode().config.getOrNull(SemanticsActions.OnClick)?.label,
            )

            // Semantics OnClick activation (TalkBack / Switch Access / Voice Access path).
            capturedSounds.clear()
            recordingView.performedConstants.clear()
            selectedButtons.clear()
            val _ = node.performSemanticsAction(SemanticsActions.OnClick)
            composeRule.waitForIdle()

            assertTrue("Expected onSelectButton($code) to be invoked via semantics OnClick", code in selectedButtons)
            assertEquals(
                "Expected SELECTION_TICK cue for pad_hotspot_$code via semantics OnClick",
                listOf(UiInteractionSound.SELECTION_TICK),
                capturedSounds,
            )
            assertEquals(
                "Expected CHIP_TAP haptic for pad_hotspot_$code via semantics OnClick",
                listOf(chipTapConstant),
                recordingView.performedConstants,
            )

            // Touch performClick() activation (must also emit single cue with no duplicates).
            capturedSounds.clear()
            recordingView.performedConstants.clear()
            selectedButtons.clear()
            val _ = node.performClick()
            composeRule.waitForIdle()

            assertTrue("Expected onSelectButton($code) to be invoked via performClick", code in selectedButtons)
            assertEquals(
                "Expected SELECTION_TICK cue for pad_hotspot_$code via performClick",
                listOf(UiInteractionSound.SELECTION_TICK),
                capturedSounds,
            )
            assertEquals(
                "Expected CHIP_TAP haptic for pad_hotspot_$code via performClick",
                listOf(chipTapConstant),
                recordingView.performedConstants,
            )
        }
    }

    @Test
    fun hardwareInputAutomaticFlyAndTapTapHoldRunTogglesUpdateConfigAndSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.updateInputConfig(InputConfig.DEFAULT)
        val capturedSounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                    ControlsSettingsScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val onLabel = app.getString(FeatureWorldToolsR.string.world_always_run_state_on)
        val offLabel = app.getString(FeatureWorldToolsR.string.world_always_run_state_off)

        // Automatic fly toggle starts On and toggles Off -> On.
        val autoFlyNode = composeRule.onNodeWithTag("controls_automatic_fly_toggle")
        assertEquals(
            onLabel,
            autoFlyNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        assertTrue(host.worldInput.config.value.automaticFly)

        capturedSounds.clear()
        val _ = autoFlyNode.performClick()
        composeRule.waitForIdle()
        assertEquals(false, host.worldInput.config.value.automaticFly)
        assertEquals(
            offLabel,
            composeRule.onNodeWithTag("controls_automatic_fly_toggle")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), capturedSounds)

        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("controls_automatic_fly_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(host.worldInput.config.value.automaticFly)
        assertEquals(
            onLabel,
            composeRule.onNodeWithTag("controls_automatic_fly_toggle")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), capturedSounds)

        // Tap-tap-hold run toggle starts On and toggles Off -> On.
        val tapRunNode = composeRule.onNodeWithTag("controls_tap_tap_hold_run_toggle")
        assertEquals(
            onLabel,
            tapRunNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        assertTrue(host.worldInput.config.value.tapTapHoldRun)

        capturedSounds.clear()
        val _ = tapRunNode.performClick()
        composeRule.waitForIdle()
        assertEquals(false, host.worldInput.config.value.tapTapHoldRun)
        assertEquals(
            offLabel,
            composeRule.onNodeWithTag("controls_tap_tap_hold_run_toggle")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), capturedSounds)

        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("controls_tap_tap_hold_run_toggle").performClick()
        composeRule.waitForIdle()
        assertTrue(host.worldInput.config.value.tapTapHoldRun)
        assertEquals(
            onLabel,
            composeRule.onNodeWithTag("controls_tap_tap_hold_run_toggle")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), capturedSounds)
    }

    @Test
    fun hardwareInputAlwaysFlyAfterTeleportToggleUpdatesHostPrefsSessionAndSemantics() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setAlwaysFlyAfterTeleport(false)
        val capturedSounds = mutableListOf<UiInteractionSound>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                CompositionLocalProvider(LocalUiAudioFeedback provides { capturedSounds += it }) {
                    ControlsSettingsScreen(host = host)
                }
            }
        }
        composeRule.waitForIdle()

        val onLabel = app.getString(FeatureWorldToolsR.string.world_always_run_state_on)
        val offLabel = app.getString(FeatureWorldToolsR.string.world_always_run_state_off)

        val autoFlyBounds = composeRule.onNodeWithTag("controls_automatic_fly_toggle")
            .fetchSemanticsNode().boundsInRoot
        val flyAfterTpNode = composeRule.onNodeWithTag("controls_always_fly_after_teleport_toggle")
        val flyAfterTpBounds = flyAfterTpNode.fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Always fly after teleporting must be positioned below Hold jump or crouch to fly",
            flyAfterTpBounds.top >= autoFlyBounds.bottom,
        )

        // Starts Off by default and toggles On -> Off.
        assertEquals(
            offLabel,
            flyAfterTpNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        assertEquals(false, host.alwaysFlyAfterTeleport.value)
        assertEquals(false, host.prefs.alwaysFlyAfterTeleport)

        capturedSounds.clear()
        val _ = flyAfterTpNode.performClick()
        composeRule.waitForIdle()
        assertTrue(host.alwaysFlyAfterTeleport.value)
        assertTrue(host.prefs.alwaysFlyAfterTeleport)
        assertEquals(
            onLabel,
            composeRule.onNodeWithTag("controls_always_fly_after_teleport_toggle")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        assertEquals(listOf(UiInteractionSound.TOGGLE_ON), capturedSounds)

        capturedSounds.clear()
        val _ = composeRule.onNodeWithTag("controls_always_fly_after_teleport_toggle").performClick()
        composeRule.waitForIdle()
        assertEquals(false, host.alwaysFlyAfterTeleport.value)
        assertEquals(false, host.prefs.alwaysFlyAfterTeleport)
        assertEquals(
            offLabel,
            composeRule.onNodeWithTag("controls_always_fly_after_teleport_toggle")
                .fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription),
        )
        assertEquals(listOf(UiInteractionSound.TOGGLE_OFF), capturedSounds)
    }
}
