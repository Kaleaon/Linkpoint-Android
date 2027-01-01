package app.linkpoint.viewer.ui

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatFocusCameraActionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun installResourceBridge() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        ViewerResourceBridge.installNamedProviders(
            stringProvider = { name ->
                val id = app.resources.getIdentifier(name, "string", app.packageName)
                if (id != 0) id else FeatureSocialR.string.social_chat_focus_camera
            },
            pluralProvider = { 0 },
            drawableProvider = { 0 },
            mipmapProvider = { 0 },
        )
    }

    @Test
    fun canFocusCameraForMessageAllowsOnlyNearbyIncomingResidentWhenRlvaPermits() {
        val selfId = UUID(0L, 1L)
        val nearbyId = UUID(0L, 2L)
        val farId = UUID(0L, 3L)
        val objectId = UUID(0L, 4L)
        val nearbySet = setOf(nearbyId)

        val nearbyMsg = ChatEntry(
            id = 1L,
            kind = ChatKind.LOCAL,
            fromId = nearbyId,
            fromName = "Aria Lin",
            text = "Welcome to the live jazz set!",
            outgoing = false,
            timestampMs = 1_000L,
        ).toTranscriptMessage()
        val selfOutgoingMsg = ChatEntry(
            id = 2L,
            kind = ChatKind.LOCAL,
            fromId = selfId,
            fromName = "Me",
            text = "Hello!",
            outgoing = true,
            timestampMs = 2_000L,
        ).toTranscriptMessage()
        val selfIncomingMsg = ChatEntry(
            id = 3L,
            kind = ChatKind.LOCAL,
            fromId = selfId,
            fromName = "Me",
            text = "Echo",
            outgoing = false,
            timestampMs = 3_000L,
        ).toTranscriptMessage()
        val objectMsg = ChatEntry(
            id = 4L,
            kind = ChatKind.OBJECT_IM,
            fromId = objectId,
            fromName = "Tip Jar",
            text = "Thanks for tipping!",
            outgoing = false,
            timestampMs = 4_000L,
        ).toTranscriptMessage()
        val systemMsg = ChatEntry(
            id = 5L,
            kind = ChatKind.SYSTEM,
            fromId = null,
            fromName = "System",
            text = "Region restarted",
            outgoing = false,
            timestampMs = 5_000L,
        ).toTranscriptMessage()
        val farMsg = ChatEntry(
            id = 6L,
            kind = ChatKind.LOCAL,
            fromId = farId,
            fromName = "Marcus V",
            text = "See you later!",
            outgoing = false,
            timestampMs = 6_000L,
        ).toTranscriptMessage()
        val nullUuidMsg = ChatEntry(
            id = 7L,
            kind = ChatKind.LOCAL,
            fromId = Messages.NULL_UUID,
            fromName = "Unknown",
            text = "Null sender",
            outgoing = false,
            timestampMs = 7_000L,
        ).toTranscriptMessage()

        assertTrue(
            canFocusCameraForMessage(
                readOnly = false,
                hasFocusCameraHandler = true,
                msg = nearbyMsg,
                selfId = selfId,
                nearbyResidentIds = nearbySet,
                rlvaAllowsLookup = true,
            ),
        )
        assertFalse(
            canFocusCameraForMessage(
                readOnly = false,
                hasFocusCameraHandler = true,
                msg = nearbyMsg,
                selfId = selfId,
                nearbyResidentIds = nearbySet,
                rlvaAllowsLookup = false,
            ),
        )
        assertFalse(
            canFocusCameraForMessage(
                readOnly = true,
                hasFocusCameraHandler = true,
                msg = nearbyMsg,
                selfId = selfId,
                nearbyResidentIds = nearbySet,
                rlvaAllowsLookup = true,
            ),
        )
        assertFalse(
            canFocusCameraForMessage(
                readOnly = false,
                hasFocusCameraHandler = false,
                msg = nearbyMsg,
                selfId = selfId,
                nearbyResidentIds = nearbySet,
                rlvaAllowsLookup = true,
            ),
        )
        assertFalse(
            canFocusCameraForMessage(
                readOnly = false,
                hasFocusCameraHandler = true,
                msg = selfOutgoingMsg,
                selfId = selfId,
                nearbyResidentIds = setOf(selfId, nearbyId),
                rlvaAllowsLookup = true,
            ),
        )
        assertFalse(
            canFocusCameraForMessage(
                readOnly = false,
                hasFocusCameraHandler = true,
                msg = selfIncomingMsg,
                selfId = selfId,
                nearbyResidentIds = setOf(selfId, nearbyId),
                rlvaAllowsLookup = true,
            ),
        )
        assertFalse(
            canFocusCameraForMessage(
                readOnly = false,
                hasFocusCameraHandler = true,
                msg = objectMsg,
                selfId = selfId,
                nearbyResidentIds = setOf(objectId, nearbyId),
                rlvaAllowsLookup = true,
            ),
        )
        assertFalse(
            canFocusCameraForMessage(
                readOnly = false,
                hasFocusCameraHandler = true,
                msg = systemMsg,
                selfId = selfId,
                nearbyResidentIds = nearbySet,
                rlvaAllowsLookup = true,
            ),
        )
        assertFalse(
            canFocusCameraForMessage(
                readOnly = false,
                hasFocusCameraHandler = true,
                msg = farMsg,
                selfId = selfId,
                nearbyResidentIds = nearbySet,
                rlvaAllowsLookup = true,
            ),
        )
        assertFalse(
            canFocusCameraForMessage(
                readOnly = false,
                hasFocusCameraHandler = true,
                msg = nullUuidMsg,
                selfId = selfId,
                nearbyResidentIds = setOf(Messages.NULL_UUID),
                rlvaAllowsLookup = true,
            ),
        )
    }

    @Test
    fun actionSheetShowsFocusCameraDirectlyBelowOpenProfileAndInvokesCallbackAndDismiss() {
        val peerId = UUID.randomUUID()
        var focused: Pair<UUID, String>? = null
        var dismissed = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatMessageActionSheet(
                    target = ChatMessageActionTarget(
                        messageId = 10L,
                        senderId = peerId,
                        senderName = "Aria Lin",
                        bodyText = "Welcome to the live jazz set!",
                        isOutgoing = false,
                        isObject = false,
                        canBlock = true,
                        isMuted = false,
                        canSendIm = true,
                        canFocusCamera = true,
                    ),
                    onDismiss = { dismissed = true },
                    onOpenProfile = { _, _ -> },
                    onCopyMessage = {},
                    onToggleBlock = { _, _, _, _ -> },
                    onSendIm = { _, _ -> },
                    onFocusCamera = { id, name -> focused = id to name },
                )
            }
        }

        val profileNode = composeRule.onNodeWithTag("chat_message_action_profile")
        val focusNode = composeRule.onNodeWithTag("chat_message_action_focus_camera")
        val sendImNode = composeRule.onNodeWithTag("chat_message_action_send_im")

        val _ = profileNode.assertIsDisplayed()
        val _ = focusNode.assertIsDisplayed()
        val _ = focusNode.assertTextContains("Focus Camera")
        val _ = sendImNode.assertIsDisplayed()

        val profileBounds = profileNode.getUnclippedBoundsInRoot()
        val focusBounds = focusNode.getUnclippedBoundsInRoot()
        val sendImBounds = sendImNode.getUnclippedBoundsInRoot()
        assertTrue(
            "Focus Camera should appear directly below Open Profile",
            focusBounds.top >= profileBounds.bottom,
        )
        assertTrue(
            "Focus Camera should appear above Send IM",
            sendImBounds.top >= focusBounds.bottom,
        )

        val _ = focusNode.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(peerId to "Aria Lin", focused)
        assertTrue("Tapping Focus Camera must dismiss the sheet", dismissed)
    }

    @Test
    fun actionSheetHidesFocusCameraWhenDisabledOrCallbackOmitted() {
        val peerId = UUID.randomUUID()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                ChatMessageActionSheet(
                    target = ChatMessageActionTarget(
                        messageId = 11L,
                        senderId = peerId,
                        senderName = "Aria Lin",
                        bodyText = "Hello",
                        isOutgoing = false,
                        isObject = false,
                        canBlock = true,
                        isMuted = false,
                        canSendIm = true,
                        canFocusCamera = false,
                    ),
                    onDismiss = {},
                    onOpenProfile = { _, _ -> },
                    onCopyMessage = {},
                    onToggleBlock = { _, _, _, _ -> },
                    onSendIm = { _, _ -> },
                    onFocusCamera = { _, _ -> },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("chat_message_action_profile").assertExists()
        composeRule.onNodeWithTag("chat_message_action_focus_camera").assertDoesNotExist()
    }
}
