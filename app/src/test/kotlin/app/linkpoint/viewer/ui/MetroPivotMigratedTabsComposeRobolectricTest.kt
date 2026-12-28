package app.linkpoint.viewer.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.voice.ActiveVoiceCall
import app.linkpoint.core.voice.VoiceChannelInfo
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedOptionAction
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPreset
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Robolectric Compose UI tests verifying that migrated tab strips render native
 * Metro `SegStyle.PIVOT` lowercase headers, preserve 48dp touch targets, keep destructive
 * voice leave outside the channel tab strip, and keep trailing actions as non-nested siblings.
 */
@RunWith(RobolectricTestRunner::class)
class MetroPivotMigratedTabsComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun metroSegmentedSelectorRendersLowercasePivotHeadersAndNonNestedTrailingActionClicks() {
        var selected by mutableStateOf("alpha")
        var selectCount = 0
        var closeCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                ThemedSegmentedSelector(
                    options = listOf(
                        ThemedSegmentedOption(
                            value = "alpha",
                            label = "Alpha Thread",
                            badgeCount = 3,
                            badgeContentDescription = "3 unread",
                            badgeTag = "alpha_badge",
                            stateDescription = "Active thread",
                            leadingIndicatorColor = androidx.compose.ui.graphics.Color.Green,
                            leadingIndicatorContentDescription = "Online",
                            leadingIndicatorTestTag = "alpha_presence_dot",
                            testTag = "thread_tab_alpha",
                            trailingActions = listOf(
                                ThemedSegmentedOptionAction(
                                    icon = LinkpointIcons.Action.Close,
                                    contentDescription = "Close Alpha Thread",
                                    testTag = "thread_close_alpha",
                                    onClick = { closeCount++ },
                                ),
                            ),
                        ),
                        ThemedSegmentedOption(
                            value = "beta",
                            label = "Beta Thread",
                            testTag = "thread_tab_beta",
                        ),
                    ),
                    selectedValue = selected,
                    onSelect = {
                        selected = it
                        selectCount++
                    },
                    role = Role.Tab,
                    scrollable = true,
                    compact = true,
                    containerTestTag = "thread_strip",
                )
            }
        }

        // Metro SegStyle.PIVOT renders lowercase headers
        composeRule.onNodeWithTag("thread_tab_alpha")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertTextEquals("alpha thread")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Active thread"))

        composeRule.onNodeWithTag("alpha_badge", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertContentDescriptionContains("3 unread")

        composeRule.onNodeWithTag("thread_tab_beta")
            .assertIsDisplayed()
            .assertTextEquals("beta thread")

        composeRule.onNodeWithTag("alpha_presence_dot", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertContentDescriptionContains("Online")

        // Clicking trailing close button must NOT invoke tab onSelect
        composeRule.onNodeWithTag("thread_close_alpha")
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, closeCount)
        assertEquals(0, selectCount)
        assertEquals("alpha", selected)

        // Clicking the second tab must invoke onSelect and NOT closeCount
        composeRule.onNodeWithTag("thread_tab_beta").performClick()
        assertEquals(1, closeCount)
        assertEquals(1, selectCount)
        assertEquals("beta", selected)
    }

    @Test
    fun metroWorldInlineSubViewOverlayRendersLowercaseCamGfxPivotWith48dpTargets() {
        var activeSubView by mutableStateOf("cam")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                WorldInlineSubViewOverlay(
                    worldSubView = activeSubView,
                    camMode = CameraMode.ORBIT,
                    drawDistanceMeters = 128f,
                    qualityPreset = GraphicsPreset.MID,
                    frameRateCap = FrameRateCap.FPS_60,
                    shadowDetail = 1,
                    batterySaverEnabled = false,
                    onSelectSubView = { activeSubView = it },
                    onSnapFront = {},
                    onSelectOrbit = {},
                    onSelectMouselook = {},
                    onCycleDrawDistance = {},
                    onCycleQuality = {},
                    onCycleFrameRateCap = {},
                    onCycleShadowDetail = {},
                    onToggleBatterySaver = {},
                )
            }
        }

        composeRule.onNodeWithTag("world_inline_subview_pill").assertIsDisplayed()
        composeRule.onNodeWithTag("world_inline_subview_cam")
            .assertIsDisplayed()
            .assertIsSelected()
            .assertTextEquals("cam")
            .assertHeightIsAtLeast(48.dp)
        composeRule.onNodeWithTag("world_inline_subview_gfx")
            .assertIsDisplayed()
            .assertTextEquals("gfx")
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        assertEquals("gfx", activeSubView)
    }

    @Test
    fun metroVoiceChannelSwitcherRendersLowercaseTabsAndSeparatesLeaveAction() {
        var spatialSwitches = 0
        var callSwitches = 0
        var leaveClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.METRO) {
                VoiceChannelSwitcherSection(
                    state = VoiceSessionState.CONNECTED,
                    isConnected = true,
                    isSpatialChannel = true,
                    activeCallLabel = "Group Call",
                    activeMultiagentCall = ActiveVoiceCall(
                        sessionId = UUID.randomUUID(),
                        label = "Group Call",
                        channelInfo = VoiceChannelInfo(
                            channel = "sip:group-call@voice.example",
                            credentials = "test-cred",
                        ),
                        isGroupCall = true,
                    ),
                    busy = false,
                    onSwitchToSpatial = { spatialSwitches++ },
                    onSwitchToActiveCall = { callSwitches++ },
                    onLeaveVoice = { leaveClicks++ },
                )
            }
        }

        composeRule.onNodeWithTag("voice_channel_spatial_chip")
            .assertIsDisplayed()
            .assertIsSelected()
        composeRule.onNodeWithTag("voice_channel_call_chip")
            .assertIsDisplayed()
            .assertTextEquals("group call")
            .performClick()
        assertEquals(1, callSwitches)
        assertEquals(0, leaveClicks)

        // Destructive Leave sits outside the segmented tab strip
        composeRule.onNodeWithTag("voice_leave_button")
            .assertIsDisplayed()
            .performClick()
        assertEquals(1, leaveClicks)
        assertEquals(0, spatialSwitches)
        assertEquals(1, callSwitches)
    }
}
