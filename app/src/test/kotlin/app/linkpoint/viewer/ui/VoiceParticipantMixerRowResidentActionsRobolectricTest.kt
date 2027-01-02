package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertContentDescriptionContains
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteFlags
import app.linkpoint.core.model.MuteListCodec
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.voice.VoiceController
import app.linkpoint.core.voice.VoiceParticipant
import app.linkpoint.core.voice.VoiceSessionState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceParticipantMixerRowResidentActionsRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun setSessionField(session: ViewerSession, name: String, value: Any?) {
        val field = ViewerSession::class.java.getDeclaredField(name)
        field.isAccessible = true
        when (val current = field.get(session)) {
            is MutableStateFlow<*> -> (current as MutableStateFlow<Any?>).value = value
            else -> field.set(session, value)
        }
    }

    private fun putKnownName(session: ViewerSession, id: UUID, name: String) {
        val socialStateField = ViewerSession::class.java.getDeclaredField("socialState")
        socialStateField.isAccessible = true
        val socialState = socialStateField.get(session)
        val namesField = socialState.javaClass.getDeclaredField("names")
        namesField.isAccessible = true
        val names = namesField.get(socialState)
        val setMethod = names.javaClass.getMethod("set", Any::class.java, Any::class.java)
        val _ = setMethod.invoke(names, id, name)
    }

    @Suppress("UNCHECKED_CAST")
    private fun setVoiceParticipants(
        voice: VoiceController,
        state: VoiceSessionState,
        participants: Map<UUID, VoiceParticipant>,
    ) {
        val stateField = VoiceController::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(voice) as MutableStateFlow<VoiceSessionState>).value = state

        val participantsField = VoiceController::class.java.getDeclaredField("_participants")
        participantsField.isAccessible = true
        (participantsField.get(voice) as MutableStateFlow<Map<UUID, VoiceParticipant>>).value = participants
    }

    @Test
    fun standardSpeaker_menuShowsAllResidentActionsAndInvokesCallbacks() {
        val speakerId = UUID.fromString("00000000-0000-0000-0000-000000000101")
        var openedProfile = false
        var sentIm = false
        var addedFriend = false
        var toggledBlock: Boolean? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("linkpoint")) {
                ParticipantMixerRow(
                    participant = VoiceParticipant(agentId = speakerId, speaking = true, muted = false, level = 0.8f),
                    displayName = "Alexandria Nightingale",
                    volume = 0.8f,
                    onVolumeChange = {},
                    onToggleMute = {},
                    isSelf = false,
                    isFriend = false,
                    isBlocked = false,
                    canBlock = true,
                    isConnected = true,
                    onOpenProfile = { openedProfile = true },
                    onSendIm = { sentIm = true },
                    onAddFriend = { addedFriend = true },
                    onToggleBlock = { toggledBlock = it },
                )
            }
        }

        val moreTag = "voice_speaker_more_$speakerId"
        val profileTag = "voice_speaker_profile_$speakerId"
        val imTag = "voice_speaker_im_$speakerId"
        val addFriendTag = "voice_speaker_add_friend_$speakerId"
        val blockTag = "voice_speaker_block_$speakerId"

        val _ = composeRule.onNodeWithTag(moreTag)
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag(profileTag).assertIsDisplayed().assertIsEnabled()
        val _ = composeRule.onNodeWithTag(imTag).assertIsDisplayed().assertIsEnabled()
        val _ = composeRule.onNodeWithTag(addFriendTag).assertIsDisplayed().assertIsEnabled()
        val _ = composeRule.onNodeWithTag(blockTag).assertIsDisplayed().assertIsEnabled()

        val _ = composeRule.onNodeWithTag(profileTag).performClick()
        composeRule.waitForIdle()
        assertTrue(openedProfile)

        val _ = composeRule.onNodeWithTag(moreTag).performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(imTag).performClick()
        composeRule.waitForIdle()
        assertTrue(sentIm)

        val _ = composeRule.onNodeWithTag(moreTag).performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(addFriendTag).performClick()
        composeRule.waitForIdle()
        assertTrue(addedFriend)

        val _ = composeRule.onNodeWithTag(moreTag).performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(blockTag).performClick()
        composeRule.waitForIdle()
        assertEquals(true, toggledBlock)
    }

    @Test
    fun selfSpeaker_menuShowsOnlyOpenProfile() {
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000102")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("linkpoint")) {
                ParticipantMixerRow(
                    participant = VoiceParticipant(agentId = selfId, speaking = false, muted = false, level = 0.2f),
                    displayName = "Self Resident",
                    volume = 1f,
                    onVolumeChange = {},
                    onToggleMute = {},
                    isSelf = true,
                    onOpenProfile = {},
                    onSendIm = {},
                    onAddFriend = {},
                    onToggleBlock = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("voice_speaker_more_$selfId").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("voice_speaker_profile_$selfId").assertIsDisplayed()
        composeRule.onNodeWithTag("voice_speaker_im_$selfId").assertDoesNotExist()
        composeRule.onNodeWithTag("voice_speaker_add_friend_$selfId").assertDoesNotExist()
        composeRule.onNodeWithTag("voice_speaker_block_$selfId").assertDoesNotExist()
    }

    @Test
    fun friendSpeaker_menuHidesAddFriend() {
        val friendId = UUID.fromString("00000000-0000-0000-0000-000000000103")

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("linkpoint")) {
                ParticipantMixerRow(
                    participant = VoiceParticipant(agentId = friendId, speaking = false, muted = false, level = 0.4f),
                    displayName = "Marcus Vance",
                    volume = 0.5f,
                    onVolumeChange = {},
                    onToggleMute = {},
                    isFriend = true,
                    onOpenProfile = {},
                    onSendIm = {},
                    onAddFriend = {},
                    onToggleBlock = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("voice_speaker_more_$friendId").performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("voice_speaker_profile_$friendId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("voice_speaker_im_$friendId").assertIsDisplayed()
        composeRule.onNodeWithTag("voice_speaker_add_friend_$friendId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("voice_speaker_block_$friendId").assertIsDisplayed()
    }

    @Test
    fun blockedSpeaker_showsUnblockAndDisconnectedDisablesSessionActions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val speakerId = UUID.fromString("00000000-0000-0000-0000-000000000104")
        var isConnected by mutableStateOf(true)
        var lastBlockRequest: Boolean? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("linkpoint")) {
                ParticipantMixerRow(
                    participant = VoiceParticipant(agentId = speakerId, speaking = false, muted = true, level = 0f),
                    displayName = "Sora Takahashi",
                    volume = 0.5f,
                    onVolumeChange = {},
                    onToggleMute = {},
                    isBlocked = true,
                    canBlock = true,
                    isConnected = isConnected,
                    onOpenProfile = {},
                    onSendIm = {},
                    onAddFriend = {},
                    onToggleBlock = { lastBlockRequest = it },
                )
            }
        }

        val moreTag = "voice_speaker_more_$speakerId"
        val profileTag = "voice_speaker_profile_$speakerId"
        val imTag = "voice_speaker_im_$speakerId"
        val addFriendTag = "voice_speaker_add_friend_$speakerId"
        val blockTag = "voice_speaker_block_$speakerId"

        val _ = composeRule.onNodeWithTag(moreTag).performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText(app.getString(FeatureSocialR.string.social_chat_unblock_resident)).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(blockTag).performClick()
        composeRule.waitForIdle()
        assertEquals(false, lastBlockRequest)

        composeRule.runOnUiThread { isConnected = false }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag(moreTag).performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(profileTag).assertIsEnabled()
        val _ = composeRule.onNodeWithTag(imTag).assertIsEnabled()
        val _ = composeRule.onNodeWithTag(addFriendTag).assertIsNotEnabled()
        val _ = composeRule.onNodeWithTag(blockTag).assertIsNotEnabled()
    }

    @Test
    fun hideNames_masksOverflowContentDescription() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val speakerId = UUID.fromString("00000000-0000-0000-0000-000000000105")
        val anonymousLabel = app.getString(UiComponentsR.string.system_dialog_anonymous_resident)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("linkpoint")) {
                ParticipantMixerRow(
                    participant = VoiceParticipant(agentId = speakerId, speaking = true, muted = false, level = 0.6f),
                    displayName = "Secret Resident",
                    volume = 0.9f,
                    onVolumeChange = {},
                    onToggleMute = {},
                    hideNames = true,
                    isSelf = false,
                    onOpenProfile = {},
                    onSendIm = {},
                    onAddFriend = {},
                    onToggleBlock = {},
                )
            }
        }

        val moreNode = composeRule.onNodeWithTag("voice_speaker_more_$speakerId")
        val _ = moreNode.assertIsDisplayed()
        val _ = moreNode.assertContentDescriptionContains(anonymousLabel, substring = true)
        composeRule.onNodeWithText("Secret Resident", substring = true, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun narrowPhone320dp_stacksOverflowActionWith48dpTouchTargetAndUnclippedName() {
        val speakerId = UUID.fromString("00000000-0000-0000-0000-000000000106")
        var fontScale by mutableFloatStateOf(1.0f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale = fontScale),
            ) {
                LinkpointTheme(palette = Palettes.byKey("linkpoint")) {
                    Column(Modifier.width(320.dp)) {
                        ParticipantMixerRow(
                            participant = VoiceParticipant(agentId = speakerId, speaking = true, muted = false, level = 0.7f),
                            displayName = "Alexandria Nightingale",
                            volume = 0.8f,
                            onVolumeChange = {},
                            onToggleMute = {},
                            onOpenProfile = {},
                            onSendIm = {},
                            onAddFriend = {},
                            onToggleBlock = {},
                        )
                    }
                }
            }
        }

        for (scale in listOf(1.0f, 2.0f)) {
            composeRule.runOnUiThread { fontScale = scale }
            composeRule.waitForIdle()

            val nameNode = composeRule.onNodeWithText("Alexandria Nightingale", useUnmergedTree = true)
            val nameBounds = nameNode.getBoundsInRoot()
            assertTrue("Speaker name width should be positive at 320.dp / ${scale}x", nameBounds.right > nameBounds.left)
            assertTrue("Speaker name should not clip past 320.dp at ${scale}x", nameBounds.right <= 321.dp)

            val moreNode = composeRule.onNodeWithTag("voice_speaker_more_$speakerId")
            val _ = moreNode
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val moreBounds = moreNode.getBoundsInRoot()
            assertTrue(
                "Overflow button should stack below speaker name at 320.dp / ${scale}x",
                moreBounds.top >= nameBounds.bottom - 1.dp,
            )
            assertTrue(
                "Overflow button should fit within 320.dp at ${scale}x",
                moreBounds.right <= 321.dp,
            )
        }
    }

    @Test
    fun voiceControlsSheet_wiresProfileImFriendMuteListLindenAndDisconnect() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val selfId = UUID.fromString("00000000-0000-0000-0000-000000000200")
        val friendBlockedId = UUID.fromString("00000000-0000-0000-0000-000000000201")
        val lindenId = UUID.fromString("00000000-0000-0000-0000-000000000202")

        setSessionField(session, "agentIdBacking", selfId)
        setSessionField(session, "_state", ConnectionState.CONNECTED)
        setSessionField(
            session,
            "_friends",
            listOf(Friend(id = friendBlockedId, name = "Alexandria Nightingale", rightsGiven = 0, rightsHas = 0, online = true)),
        )
        setSessionField(
            session,
            "_muteList",
            listOf(
                MuteEntry(
                    id = friendBlockedId,
                    name = "Alexandria Nightingale",
                    type = MuteType.AGENT,
                    flags = MuteFlags.DEFAULT,
                ),
            ),
        )
        putKnownName(session, selfId, "Self Resident")
        putKnownName(session, friendBlockedId, "Alexandria Nightingale")
        putKnownName(session, lindenId, "Governor Linden")
        assertEquals("Governor Linden", session.knownName(lindenId))
        assertTrue(MuteListCodec.isLinden(session.knownName(lindenId).orEmpty()))

        setVoiceParticipants(
            voice = session.voice,
            state = VoiceSessionState.CONNECTED,
            participants = linkedMapOf(
                friendBlockedId to VoiceParticipant(agentId = friendBlockedId, speaking = true, muted = true, level = 0.8f),
                lindenId to VoiceParticipant(agentId = lindenId, speaking = false, muted = false, level = 0.1f),
            ),
        )

        var closeCount = 0
        app.host.profileTarget.value = null
        app.host.imTarget.value = null

        composeRule.setContent {
            val privacyPolicy = LocalDisplayPrivacyPolicy.current.copy(hideNames = true)
            CompositionLocalProvider(LocalDisplayPrivacyPolicy provides privacyPolicy) {
                LinkpointTheme(palette = Palettes.byKey("linkpoint")) {
                    VoiceControlsSheet(
                        host = app.host,
                        onClose = { closeCount++ },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Friend + voice-blocked speaker: Add Friend hidden, Unblock Resident shown,
        // and Open Profile / IM pass the raw resident name despite hideNames = true and dismiss sheet.
        val friendMore = composeRule.onNodeWithTag("voice_speaker_more_$friendBlockedId")
        val _ = friendMore.performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("voice_speaker_add_friend_$friendBlockedId").assertDoesNotExist()
        val _ = composeRule.onNodeWithText(app.getString(FeatureSocialR.string.social_chat_unblock_resident)).assertIsDisplayed()

        val _ = composeRule.onNodeWithTag("voice_speaker_profile_$friendBlockedId").performClick()
        composeRule.waitForIdle()
        assertEquals(friendBlockedId to "Alexandria Nightingale", app.host.profileTarget.value)
        assertEquals(1, closeCount)

        val _ = friendMore.performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("voice_speaker_im_$friendBlockedId").performClick()
        composeRule.waitForIdle()
        assertEquals(friendBlockedId to "Alexandria Nightingale", app.host.imTarget.value)
        assertEquals(2, closeCount)

        // Linden speaker (while connected): Block Resident is hidden because Linden accounts cannot be blocked.
        val lindenMore = composeRule.onNodeWithTag("voice_speaker_more_$lindenId")
        val _ = lindenMore.performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("voice_speaker_block_$lindenId").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("voice_speaker_add_friend_$lindenId")
            .assertIsDisplayed()
            .assertIsEnabled()

        // Disconnected session: Add Friend and Block/Unblock actions become disabled.
        composeRule.runOnUiThread {
            setSessionField(session, "_state", ConnectionState.DISCONNECTED)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("voice_speaker_add_friend_$lindenId")
            .assertIsDisplayed()
            .assertIsNotEnabled()
        assertFalse(session.isConnected())
    }
}
