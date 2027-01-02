package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.down
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.up
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.viewer.NotificationPrivacyPolicy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.Bevel3DFrameElement
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PocketModeCommuterDeckComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun commuterDeckRendersAllCardsEnforces48dpTargetsAndWiresCallbacks() {
        var playPauseClicks = 0
        var audioMuteClicks = 0
        var voiceMuteClicks = 0
        var pttStarts = 0
        var pttEnds = 0
        var radarClicks = 0
        var resumeClicks = 0

        val entries = listOf(
            PocketDeckNearbyEntry(id = "1", displayName = "Aria Vance", distanceMeters = 4),
            PocketDeckNearbyEntry(id = "2", displayName = "Kaelen Thorne", distanceMeters = 12),
            PocketDeckNearbyEntry(id = "3", displayName = "Unknown Resident", distanceMeters = null),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PocketModeCommuterDeckContent(
                    regionName = "Ahern",
                    parcelAudioSubtitle = "SomaFM Groove Salad",
                    isParcelAudioPlaying = true,
                    isParcelAudioMuted = false,
                    voiceSubtitle = "Ready · Bluetooth",
                    isMicMuted = false,
                    isPttTransmitting = false,
                    nearbyCount = 3,
                    nearbyEntries = entries,
                    onToggleParcelAudioPlayPause = { playPauseClicks++ },
                    onToggleParcelAudioMute = { audioMuteClicks++ },
                    onToggleVoiceMicMute = { voiceMuteClicks++ },
                    onPttHoldStart = { pttStarts++ },
                    onPttHoldEnd = { pttEnds++ },
                    onViewRadar = { radarClicks++ },
                    onResume3dWorld = { resumeClicks++ },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("pocket_mode_commuter_deck").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("pocket_mode_data_badge").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("0 MB 3D").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("SomaFM Groove Salad").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Ready · Bluetooth").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Aria Vance · 4 m").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Kaelen Thorne · 12 m").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithText("—").performScrollTo().assertIsDisplayed()

        // Parcel Audio play/pause and mute buttons meet 48dp minimum target and trigger callbacks.
        val playPauseNode = composeRule.onNodeWithTag("pocket_mode_audio_play_pause")
        val _ = playPauseNode.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, playPauseClicks)

        val audioMuteNode = composeRule.onNodeWithTag("pocket_mode_audio_mute")
        val _ = audioMuteNode.assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, audioMuteClicks)

        // Spatial Voice mute button meets 48dp minimum height and triggers callback.
        val voiceMuteNode = composeRule.onNodeWithTag("pocket_mode_voice_mute_button")
        val _ = voiceMuteNode.assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, voiceMuteClicks)

        // Hold-to-Talk triggers press and release callbacks.
        val pttNode = composeRule.onNodeWithTag("pocket_mode_voice_ptt_button")
        val _ = pttNode.assertHeightIsAtLeast(48.dp).performTouchInput {
            down(center)
        }
        composeRule.waitForIdle()
        assertEquals(1, pttStarts)
        val _ = pttNode.performTouchInput {
            up()
        }
        composeRule.waitForIdle()
        assertEquals(1, pttEnds)

        // View Radar button opens Radar.
        val radarNode = composeRule.onNodeWithTag("pocket_mode_view_radar_button")
        val _ = radarNode.performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, radarClicks)

        // Primary Resume 3D World button meets 48dp minimum height and triggers resume callback.
        val resumeNode = composeRule.onNodeWithTag("pocket_mode_resume_3d_button")
        val _ = resumeNode.performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, resumeClicks)
    }

    @Test
    fun topBarPocketModePillMeetsTouchTargetAndTriggersOneTapResume() {
        var clicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PocketModeHeaderPill(
                    compact = false,
                    onClick = { clicks++ },
                )
            }
        }

        val pill = composeRule.onNodeWithTag("topbar_pocket_mode_pill")
        val _ = pill.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp).performClick()
        val _ = composeRule.onNodeWithText("3D Off").assertIsDisplayed()
        assertEquals(1, clicks)
    }

    @Test
    fun formatPocketDeckNearbyEntriesSortsByDistanceRedactsWhenShieldActiveAndUsesEmDashForUnknown() {
        val raw = listOf(
            NearbyAvatar(id = UUID.randomUUID(), name = "Far Resident", x = 100, y = 100, z = 25, distance = 28.4),
            NearbyAvatar(id = UUID.randomUUID(), name = null, x = 100, y = 100, z = 25, distance = null),
            NearbyAvatar(id = UUID.randomUUID(), name = "Near Resident", x = 100, y = 100, z = 25, distance = 3.6),
            NearbyAvatar(id = UUID.randomUUID(), name = "Mid Resident", x = 100, y = 100, z = 25, distance = 12.1),
        )

        val visible = formatPocketDeckNearbyEntries(raw, redacted = false, limit = 3)
        assertEquals(3, visible.size)
        assertEquals("Near Resident", visible[0].displayName)
        assertEquals(4, visible[0].distanceMeters)
        assertEquals("Mid Resident", visible[1].displayName)
        assertEquals(12, visible[1].distanceMeters)
        assertEquals("Far Resident", visible[2].displayName)
        assertEquals(28, visible[2].distanceMeters)

        val redacted = formatPocketDeckNearbyEntries(raw, redacted = true, limit = 2)
        assertEquals(listOf("Resident 1", "Resident 2"), redacted.map { it.displayName })

        val unknown = formatPocketDeckNearbyEntries(
            listOf(NearbyAvatar(id = UUID.randomUUID(), name = "", x = 0, y = 0, z = 0, distance = null)),
        )
        assertTrue(unknown.size == 1)
        assertEquals("—", unknown[0].displayName)
        assertEquals(null, unknown[0].distanceMeters)

        val locationHidden = formatPocketDeckNearbyEntries(
            raw,
            redacted = false,
            limit = 2,
            hideLocation = true,
        )
        assertEquals(listOf("Near Resident", "Mid Resident"), locationHidden.map { it.displayName })
        assertEquals(listOf(null, null), locationHidden.map { it.distanceMeters })
    }

    @Test
    fun pocketModeCommuterDeckRespectsRlvaHideLocationAndHideNamesViaLocalDisplayPrivacyPolicy() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousRegion = host.session.region.value
        val previousNearby = host.session.nearby.value
        val previousShield = host.privacyShieldState.value.manualEnabled
        host.setPrivacyShieldManualEnabled(false)
        host.onScreenRecordingStateChanged(false)
        setSessionFlow(host.session, "_region", RegionInfo(name = "Caledon Oxbridge", access = 13, handle = 42L))
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(
                NearbyAvatar(id = UUID.randomUUID(), name = "Aria Vance", x = 100, y = 100, z = 25, distance = 4.2),
                NearbyAvatar(id = UUID.randomUUID(), name = "Kaelen Thorne", x = 110, y = 100, z = 25, distance = 12.1),
            ),
        )
        var policy by mutableStateOf(NotificationPrivacyPolicy(hideNames = false, hideLocation = true))
        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalDisplayPrivacyPolicy provides policy) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        PocketModeCommuterDeck(
                            host = host,
                            onOpenRadar = {},
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            // With Privacy Shield off and @showloc=n active, region is hidden and distance meters are omitted.
            val _ = composeRule.onNodeWithText("2 nearby in Location Hidden").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("Caledon Oxbridge", substring = true).assertDoesNotExist()
            val _ = composeRule.onNodeWithText("Aria Vance").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Kaelen Thorne").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("4 m", substring = true).assertDoesNotExist()
            composeRule.onNodeWithText("12 m", substring = true).assertDoesNotExist()

            // With Privacy Shield off and @shownames=n active, generic resident placeholders replace raw names.
            composeRule.runOnUiThread {
                policy = NotificationPrivacyPolicy(hideNames = true, hideLocation = false)
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithText("2 nearby in Caledon Oxbridge").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Resident 1 · 4 m").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithText("Resident 2 · 12 m").performScrollTo().assertIsDisplayed()
            composeRule.onNodeWithText("Aria Vance", substring = true).assertDoesNotExist()
            composeRule.onNodeWithText("Kaelen Thorne", substring = true).assertDoesNotExist()
        } finally {
            setSessionFlow(host.session, "_region", previousRegion)
            setSessionFlow(host.session, "_nearby", previousNearby)
            host.setPrivacyShieldManualEnabled(previousShield)
        }
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun pttButtonSupportsDpadHoldReleaseAndTalkBackToggleFallback() {
        var pttStarts = 0
        var pttEnds = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PocketModeCommuterDeckContent(
                    regionName = "Ahern",
                    parcelAudioSubtitle = "Idle",
                    isParcelAudioPlaying = false,
                    isParcelAudioMuted = false,
                    voiceSubtitle = "Ready",
                    isMicMuted = false,
                    isPttTransmitting = false,
                    nearbyCount = 0,
                    nearbyEntries = emptyList(),
                    onToggleParcelAudioPlayPause = {},
                    onToggleParcelAudioMute = {},
                    onToggleVoiceMicMute = {},
                    onPttHoldStart = { pttStarts++ },
                    onPttHoldEnd = { pttEnds++ },
                    onViewRadar = {},
                    onResume3dWorld = {},
                )
            }
        }

        val pttNode = composeRule.onNodeWithTag("pocket_mode_voice_ptt_button")
        val _ = pttNode.assertHeightIsAtLeast(48.dp).requestFocus().assertIsFocused()

        // Holding D-pad Center starts transmitting; releasing stops transmitting.
        val _ = pttNode.performKeyInput { keyDown(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(1, pttStarts)
        assertEquals(0, pttEnds)

        val _ = pttNode.performKeyInput { keyUp(Key.DirectionCenter) }
        composeRule.waitForIdle()
        assertEquals(1, pttStarts)
        assertEquals(1, pttEnds)

        // TalkBack / single-switch semantics action toggles PTT on then off.
        val _ = pttNode.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(2, pttStarts)
        assertEquals(1, pttEnds)

        val _ = pttNode.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        assertEquals(2, pttStarts)
        assertEquals(2, pttEnds)
    }

    @Test
    @Config(qualifiers = "w1280dp-h800dp-land")
    fun accountHubPocketModeSwitchExposesMergedRoleSwitchAndTogglesHost() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val initialPocketMode = host.pocketModeEnabled.value
        host.setPocketModeEnabled(false)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    HeaderActionIcons(
                        balance = "L$ 1,000",
                        onOpenBalance = {},
                        onOpenMyProfile = {},
                        onOpenAppearance = {},
                        onLogout = {},
                        host = host,
                        forceCollapseSecondary = false,
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("topbar_account_hub_button").performClick()
            composeRule.waitForIdle()

            val switchNode = composeRule.onNodeWithTag("account_hub_pocket_mode_switch")
            val _ = switchNode
                .performScrollTo()
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))

            val mergedText = switchNode.fetchSemanticsNode().config
                .getOrNull(SemanticsProperties.Text)
                .orEmpty()
                .joinToString(" ") { it.text }
            assertTrue("Expected merged title in switch semantics, got: $mergedText", mergedText.contains("Pocket 3D-Off Mode"))
            assertTrue(
                "Expected merged summary in switch semantics, got: $mergedText",
                mergedText.contains("Unmount 3D world and pause scene downloads"),
            )

            val _ = switchNode.performClick()
            composeRule.waitForIdle()
            assertTrue(host.pocketModeEnabled.value)
            val _ = switchNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))

            val _ = switchNode.performClick()
            composeRule.waitForIdle()
            assertFalse(host.pocketModeEnabled.value)
            val _ = switchNode.assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
        } finally {
            host.setPocketModeEnabled(initialPocketMode)
        }
    }

    @Test
    fun commuterDeckExposesCardHeadingsAndPoliteStatusLiveRegions() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PocketModeCommuterDeckContent(
                    regionName = "Ahern",
                    parcelAudioSubtitle = "SomaFM Groove Salad",
                    isParcelAudioPlaying = true,
                    isParcelAudioMuted = false,
                    voiceSubtitle = "Voice Ready · Bluetooth",
                    isMicMuted = false,
                    isPttTransmitting = false,
                    nearbyCount = 0,
                    nearbyEntries = emptyList(),
                    onToggleParcelAudioPlayPause = {},
                    onToggleParcelAudioMute = {},
                    onToggleVoiceMicMute = {},
                    onPttHoldStart = {},
                    onPttHoldEnd = {},
                    onViewRadar = {},
                    onResume3dWorld = {},
                )
            }
        }

        val _ = composeRule.onNodeWithText("Parcel Audio")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        val _ = composeRule.onNodeWithText("Spatial Voice")
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        val _ = composeRule.onNodeWithText("Nearby Residents")
            .performScrollTo()
            .assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))

        val _ = composeRule.onNodeWithText("SomaFM Groove Salad")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        val _ = composeRule.onNodeWithText("Voice Ready · Bluetooth")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
    }

    @Test
    fun commuterDeckToggleControlsExposeToggleableStateAndLocalizedStateDescription() {
        var playing by mutableStateOf(false)
        var audioMuted by mutableStateOf(false)
        var micMuted by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                PocketModeCommuterDeckContent(
                    regionName = "Ahern",
                    parcelAudioSubtitle = "No stream active",
                    isParcelAudioPlaying = playing,
                    isParcelAudioMuted = audioMuted,
                    voiceSubtitle = "Voice Standby",
                    isMicMuted = micMuted,
                    isPttTransmitting = false,
                    nearbyCount = 0,
                    nearbyEntries = emptyList(),
                    onToggleParcelAudioPlayPause = { playing = !playing },
                    onToggleParcelAudioMute = { audioMuted = !audioMuted },
                    onToggleVoiceMicMute = { micMuted = !micMuted },
                    onPttHoldStart = {},
                    onPttHoldEnd = {},
                    onViewRadar = {},
                    onResume3dWorld = {},
                )
            }
        }

        val playPause = composeRule.onNodeWithTag("pocket_mode_audio_play_pause")
        val _ = playPause
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Paused"))
            .performClick()
        composeRule.waitForIdle()
        val _ = playPause
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Playing"))

        val audioMute = composeRule.onNodeWithTag("pocket_mode_audio_mute")
        val _ = audioMute
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Unmuted"))
            .performClick()
        composeRule.waitForIdle()
        val _ = audioMute
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Muted"))

        val voiceMute = composeRule.onNodeWithTag("pocket_mode_voice_mute_button")
        val _ = voiceMute
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.Off))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Microphone live"))
            .performClick()
        composeRule.waitForIdle()
        val _ = voiceMute
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.ToggleableState, ToggleableState.On))
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Microphone muted"))
    }

    @Test
    fun allSixCustomControlsAcceptKeyboardFocusWithLinkpointFocusRingIndicator() {
        composeRule.setContent {
            val inputModeManager = LocalInputModeManager.current
            androidx.compose.runtime.LaunchedEffect(Unit) { inputModeManager.requestInputMode(InputMode.Keyboard) }
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column {
                    PocketModeHeaderPill(
                        compact = false,
                        onClick = {},
                    )
                    PocketModeCommuterDeckContent(
                        regionName = "Ahern",
                        parcelAudioSubtitle = "No stream active",
                        isParcelAudioPlaying = false,
                        isParcelAudioMuted = false,
                        voiceSubtitle = "Voice Standby",
                        isMicMuted = false,
                        isPttTransmitting = false,
                        nearbyCount = 0,
                        nearbyEntries = emptyList(),
                        onToggleParcelAudioPlayPause = {},
                        onToggleParcelAudioMute = {},
                        onToggleVoiceMicMute = {},
                        onPttHoldStart = {},
                        onPttHoldEnd = {},
                        onViewRadar = {},
                        onResume3dWorld = {},
                    )
                }
            }
        }

        val headerPill = composeRule.onNodeWithTag("topbar_pocket_mode_pill")
        val _ = headerPill.requestFocus().assertIsFocused()
        assertTrue(
            "topbar_pocket_mode_pill must attach linkpointFocusRingIndicator",
            headerPill.fetchSemanticsNode().layoutInfo.getModifierInfo()
                .any { it.modifier.toString().contains("LinkpointFocusRingElement") },
        )

        val deckTags = listOf(
            "pocket_mode_audio_play_pause",
            "pocket_mode_audio_mute",
            "pocket_mode_voice_mute_button",
            "pocket_mode_view_radar_button",
            "pocket_mode_resume_3d_button",
        )
        for (tag in deckTags) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo().requestFocus().assertIsFocused()
            assertTrue(
                "$tag must attach linkpointFocusRingIndicator",
                node.fetchSemanticsNode().layoutInfo.getModifierInfo()
                    .any { it.modifier.toString().contains("LinkpointFocusRingElement") },
            )
        }
    }

    @Test
    fun spatialVoiceActionsReflowWithoutClippingAt320dpAnd200PercentFontScale() {
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    Box(modifier = Modifier.width(320.dp)) {
                        PocketModeCommuterDeckContent(
                            regionName = "Ahern",
                            parcelAudioSubtitle = "No stream active",
                            isParcelAudioPlaying = false,
                            isParcelAudioMuted = false,
                            voiceSubtitle = "Voice Standby",
                            isMicMuted = false,
                            isPttTransmitting = false,
                            nearbyCount = 0,
                            nearbyEntries = emptyList(),
                            onToggleParcelAudioPlayPause = {},
                            onToggleParcelAudioMute = {},
                            onToggleVoiceMicMute = {},
                            onPttHoldStart = {},
                            onPttHoldEnd = {},
                            onViewRadar = {},
                            onResume3dWorld = {},
                        )
                    }
                }
            }
        }

        val voiceMute = composeRule.onNodeWithTag("pocket_mode_voice_mute_button")
        val pttButton = composeRule.onNodeWithTag("pocket_mode_voice_ptt_button")

        val _ = voiceMute.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = pttButton.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val muteBounds = voiceMute.getUnclippedBoundsInRoot()
        val pttBounds = pttButton.getUnclippedBoundsInRoot()
        assertTrue("Voice mute button must fit within 320.dp width: $muteBounds", muteBounds.right <= 320.dp + 1.dp)
        assertTrue("PTT button must fit within 320.dp width: $pttBounds", pttBounds.right <= 320.dp + 1.dp)
        assertTrue(
            "Spatial Voice actions must not overlap at 320.dp / 200% fontScale (mute=$muteBounds, ptt=$pttBounds)",
            muteBounds.right <= pttBounds.left || pttBounds.top >= muteBounds.bottom,
        )

        val muteLayouts = mutableListOf<TextLayoutResult>()
        val _ = voiceMute.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(muteLayouts)) }
        assertTrue("Expected text layout for voice mute label", muteLayouts.isNotEmpty())
        val muteLayout = muteLayouts.first()
        val muteLastLine = muteLayout.lineCount - 1
        assertFalse(
            "Voice mute label must not ellipsize or clip " +
                "(lines=${muteLayout.lineCount}, size=${muteLayout.size}, " +
                "lineRight=${muteLayout.getLineRight(muteLastLine)}, " +
                "didOverflowHeight=${muteLayout.didOverflowHeight}, " +
                "ellipsized=${muteLayout.isLineEllipsized(muteLastLine)})",
            muteLayout.isLineEllipsized(muteLastLine) ||
                muteLayout.didOverflowHeight ||
                muteLayout.getLineRight(muteLastLine) > muteLayout.size.width.toFloat() + 0.5f,
        )

        val pttLayouts = mutableListOf<TextLayoutResult>()
        val _ = pttButton.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(pttLayouts)) }
        assertTrue("Expected text layout for PTT label", pttLayouts.isNotEmpty())
        val pttLayout = pttLayouts.first()
        val pttLastLine = pttLayout.lineCount - 1
        assertFalse(
            "PTT label must not ellipsize or clip " +
                "(lines=${pttLayout.lineCount}, size=${pttLayout.size}, " +
                "lineRight=${pttLayout.getLineRight(pttLastLine)}, " +
                "didOverflowHeight=${pttLayout.didOverflowHeight}, " +
                "ellipsized=${pttLayout.isLineEllipsized(pttLastLine)})",
            pttLayout.isLineEllipsized(pttLastLine) ||
                pttLayout.didOverflowHeight ||
                pttLayout.getLineRight(pttLastLine) > pttLayout.size.width.toFloat() + 0.5f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun headerActionIconsCollapsesPocketModePillToIconOnlyOnNarrowPhone() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val initialPocketMode = host.pocketModeEnabled.value
        host.setPocketModeEnabled(true)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    androidx.compose.foundation.layout.Row {
                        HeaderActionIcons(
                            balance = "L$ 1,000",
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            host = host,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val pill = composeRule.onNodeWithTag("topbar_pocket_mode_pill")
            val _ = pill.assertIsDisplayed().assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
            composeRule.onNodeWithText("3D Off").assertDoesNotExist()

            val _ = pill.performClick()
            composeRule.waitForIdle()
            assertFalse(host.pocketModeEnabled.value)
        } finally {
            host.setPocketModeEnabled(initialPocketMode)
        }
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun headerActionIconsShowsPocketModeLabelOnWideLayoutAndCollapsesAtLargeFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val initialPocketMode = host.pocketModeEnabled.value
        var testFontScale by androidx.compose.runtime.mutableFloatStateOf(1.0f)
        host.setPocketModeEnabled(true)
        try {
            composeRule.setContent {
                val baseDensity = androidx.compose.ui.platform.LocalDensity.current
                androidx.compose.runtime.CompositionLocalProvider(
                    androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(
                        density = baseDensity.density,
                        fontScale = testFontScale,
                    ),
                ) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                        androidx.compose.foundation.layout.Row {
                            HeaderActionIcons(
                                balance = "L$ 1,000",
                                onOpenBalance = {},
                                onOpenMyProfile = {},
                                onOpenAppearance = {},
                                onLogout = {},
                                host = host,
                            )
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            // Wide layout at 1.0x font scale keeps "3D Off" text visible.
            val _ = composeRule.onNodeWithTag("topbar_pocket_mode_pill").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("3D Off").assertIsDisplayed()

            // At 1.5x font scale (> 1.3x threshold), PocketModeHeaderPill collapses to icon-only.
            composeRule.runOnUiThread { testFontScale = 1.5f }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("topbar_pocket_mode_pill")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            composeRule.onNodeWithText("3D Off").assertDoesNotExist()
        } finally {
            host.setPocketModeEnabled(initialPocketMode)
        }
    }

    @Test
    fun win95PocketModeHeaderPillAndCommuterTogglesInvertBevelsAndRenderSingleFocusRing() {
        var pillClicks = 0
        var inputModeManager: InputModeManager? = null
        var playing by mutableStateOf(false)
        var audioMuted by mutableStateOf(false)
        var micMuted by mutableStateOf(false)

        composeRule.setContent {
            inputModeManager = LocalInputModeManager.current
            LinkpointTheme(
                palette = Palettes.byKey("win95_classic"),
                layout = LayoutPacks.WIN95,
            ) {
                Column {
                    PocketModeHeaderPill(
                        compact = false,
                        onClick = { pillClicks++ },
                    )
                    PocketModeCommuterDeckContent(
                        regionName = "Ahern",
                        parcelAudioSubtitle = "SomaFM Groove Salad",
                        isParcelAudioPlaying = playing,
                        isParcelAudioMuted = audioMuted,
                        voiceSubtitle = "Ready · Bluetooth",
                        isMicMuted = micMuted,
                        isPttTransmitting = false,
                        nearbyCount = 0,
                        nearbyEntries = emptyList(),
                        onToggleParcelAudioPlayPause = { playing = !playing },
                        onToggleParcelAudioMute = { audioMuted = !audioMuted },
                        onToggleVoiceMicMute = { micMuted = !micMuted },
                        onPttHoldStart = {},
                        onPttHoldEnd = {},
                        onViewRadar = {},
                        onResume3dWorld = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val _ = inputModeManager?.requestInputMode(InputMode.Keyboard)
        }
        composeRule.waitForIdle()

        // 1. Focus ring checks before touch mode: single LinkpointFocusRingElement, zero LinkpointFocusIndication.
        val pill = composeRule.onNodeWithTag("topbar_pocket_mode_pill")
        val _ = pill.requestFocus().assertIsFocused()
        val focusedPillMods = collectSubtreeModifiers(pill.fetchSemanticsNode().layoutInfo)
        assertEquals(
            "PocketModeHeaderPill must attach exactly one LinkpointFocusRingElement",
            1,
            focusedPillMods.count { it.javaClass.simpleName == "LinkpointFocusRingElement" },
        )
        assertEquals(
            "PocketModeHeaderPill must not pair LocalIndication LinkpointFocusIndication",
            0,
            focusedPillMods.count { it.toString().contains("LinkpointFocusIndication") },
        )

        val toggleTags = listOf(
            "pocket_mode_audio_play_pause",
            "pocket_mode_audio_mute",
            "pocket_mode_voice_mute_button",
        )
        for (tag in toggleTags) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo().requestFocus().assertIsFocused()
            val focusedMods = collectSubtreeModifiers(node.fetchSemanticsNode().layoutInfo)
            assertEquals(
                "$tag must attach exactly one LinkpointFocusRingElement",
                1,
                focusedMods.count { it.javaClass.simpleName == "LinkpointFocusRingElement" },
            )
            assertEquals(
                "$tag must not pair LocalIndication LinkpointFocusIndication",
                0,
                focusedMods.count { it.toString().contains("LinkpointFocusIndication") },
            )
        }

        // 2. PocketModeHeaderPill: raised at rest, sunken on press, raised on release.
        val idlePillBevels = collectSubtreeModifiers(pill.fetchSemanticsNode().layoutInfo)
            .filterIsInstance<Bevel3DFrameElement>()
        assertEquals("Win95 PocketModeHeaderPill must attach one Bevel3DFrameElement", 1, idlePillBevels.size)
        assertEquals(2.dp, idlePillBevels.single().strokeWidth)
        assertTrue(idlePillBevels.single().doubleBevel)
        assertFalse("Idle Win95 PocketModeHeaderPill must be raised", idlePillBevels.single().sunken)

        val _ = pill.performTouchInput { down(center) }
        composeRule.waitForIdle()
        val pressedPillBevels = collectSubtreeModifiers(pill.fetchSemanticsNode().layoutInfo)
            .filterIsInstance<Bevel3DFrameElement>()
        assertTrue("Pressed Win95 PocketModeHeaderPill must be sunken", pressedPillBevels.single().sunken)

        val _ = pill.performTouchInput { up() }
        composeRule.waitForIdle()
        assertEquals(1, pillClicks)
        val releasedPillBevels = collectSubtreeModifiers(pill.fetchSemanticsNode().layoutInfo)
            .filterIsInstance<Bevel3DFrameElement>()
        assertFalse("Released Win95 PocketModeHeaderPill must return to raised", releasedPillBevels.single().sunken)

        // 3. Commuter deck toggles (inside verticalScroll): raised when unchecked, sunken on press and while checked.
        for (tag in toggleTags) {
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo().assertIsDisplayed()

            val idleBevels = collectSubtreeModifiers(node.fetchSemanticsNode().layoutInfo)
                .filterIsInstance<Bevel3DFrameElement>()
            assertEquals("Win95 $tag must attach one Bevel3DFrameElement", 1, idleBevels.size)
            assertEquals(2.dp, idleBevels.single().strokeWidth)
            assertTrue(idleBevels.single().doubleBevel)
            assertFalse("Unchecked Win95 $tag must be raised", idleBevels.single().sunken)

            val _ = node.performTouchInput { down(center) }
            composeRule.mainClock.advanceTimeBy(150L)
            composeRule.waitForIdle()
            val pressedBevels = collectSubtreeModifiers(node.fetchSemanticsNode().layoutInfo)
                .filterIsInstance<Bevel3DFrameElement>()
            assertTrue("Pressed Win95 $tag must be sunken", pressedBevels.single().sunken)

            val _ = node.performTouchInput { up() }
            composeRule.waitForIdle()
            val checkedBevels = collectSubtreeModifiers(node.fetchSemanticsNode().layoutInfo)
                .filterIsInstance<Bevel3DFrameElement>()
            assertTrue("Checked Win95 $tag must stay sunken after toggle", checkedBevels.single().sunken)
        }
    }

    private fun collectSubtreeModifiers(root: LayoutInfo): List<Modifier.Element> {
        val out = mutableListOf<Modifier.Element>()
        val queue = ArrayDeque<LayoutInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val current = queue.removeFirst()
            current.getModifierInfo().forEach { info ->
                info.modifier.foldIn(Unit) { _, element ->
                    out += element
                }
            }
            val childrenMethod = runCatching { current.javaClass.getMethod("getChildren\$ui_release") }.getOrNull()
                ?: runCatching { current.javaClass.getMethod("getChildren") }.getOrNull()
            val children = runCatching { childrenMethod?.invoke(current) as? List<*> }.getOrNull().orEmpty()
            for (child in children) {
                if (child is LayoutInfo) {
                    queue.add(child)
                }
            }
        }
        return out
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: Any, fieldName: String, value: T) {
        val owner: Any = runCatching {
            session.javaClass.getDeclaredField(fieldName)
            session
        }.getOrElse {
            session.javaClass.declaredFields
                .filter { it.name.endsWith("State") }
                .firstNotNullOf { delegateField ->
                    delegateField.isAccessible = true
                    val delegate = delegateField.get(session)
                    runCatching { delegate.javaClass.getDeclaredField(fieldName) }
                        .map { delegate }
                        .getOrNull()
                }
        }
        val field = owner.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(owner) as MutableStateFlow<T>).value = value
    }
}
