package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying that [WorldActionSheet]'s Attach and Detach
 * chips disable while disconnected or during an active outfit mutation, and display the true
 * formatted [app.linkpoint.core.model.OutfitActionResult] reason instead of false RLVa errors.
 */
@RunWith(RobolectricTestRunner::class)
class WorldActionSheetAttachDetachRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @After
    fun tearDown() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        setSessionState(session, ConnectionState.DISCONNECTED)
        setOutfitMutationBusy(session, false)
        session.scene.clear()
    }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionState(session: ViewerSession, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<ConnectionState>).value = state
    }

    @Suppress("UNCHECKED_CAST")
    private fun setOutfitMutationBusy(session: ViewerSession, busy: Boolean) {
        val field = ViewerSession::class.java.getDeclaredField("_isOutfitMutationBusy")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<Boolean>).value = busy
    }

    @Suppress("UNCHECKED_CAST")
    private fun setAgentIdAndProps(
        session: ViewerSession,
        selfId: UUID,
        objId: UUID,
        objName: String,
    ) {
        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, selfId)

        val propsField = ViewerSession::class.java.getDeclaredField("_objectProperties")
        propsField.isAccessible = true
        (propsField.get(session) as MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>).value = mapOf(
            objId to ObjectPropertiesInfo(objectId = objId, name = objName, ownerId = selfId),
        )
    }

    @Test
    fun attachChipDisablesWhenBusyOrDisconnectedAndShowsTrueOutfitResultOnFailure() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val objId = UUID.fromString("22222222-2222-4222-8222-222222222222")

        setSessionState(session, ConnectionState.CONNECTED)
        setOutfitMutationBusy(session, false)
        setAgentIdAndProps(session, selfId, objId, "Rezzed Lantern")

        session.scene.clear()
        session.scene.putForTest(SimObject(localId = 100L, fullId = selfId, pcode = PCode.AVATAR))
        val rezzed = SimObject(localId = 200L, fullId = objId, ownerId = selfId, position = Vec3(129f, 128f, 25f))
        session.scene.putForTest(rezzed)

        val hit = PickHit(
            obj = rezzed,
            distance = 1.0f,
            worldPoint = Vec3(129f, 128f, 25f),
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = objId,
            screenX = 200f,
            screenY = 400f,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = app.host,
                    hit = hit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onDismiss = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_action_accordion_build_inventory").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_action_attach").performScrollTo().assertIsEnabled()

        // Busy outfit mutation disables the Attach chip.
        setOutfitMutationBusy(session, true)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_action_attach").performScrollTo().assertIsNotEnabled()

        // Clearing busy while disconnected keeps the Attach chip disabled.
        setOutfitMutationBusy(session, false)
        setSessionState(session, ConnectionState.DISCONNECTED)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_action_attach").performScrollTo().assertIsNotEnabled()

        // Reconnecting re-enables the Attach chip; tapping with no live circuit returns NotConnected
        // (non-RLVa failure) and must never show the false RLVa attach error.
        setSessionState(session, ConnectionState.CONNECTED)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_action_attach").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()

        val expectedNotConnected = app.getString(R.string.outfits_action_not_connected)
        val _ = composeRule.onNodeWithText(expectedNotConnected, substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Attach blocked by RLVa", substring = true).assertDoesNotExist()
    }

    @Test
    fun detachChipDisablesWhenBusyOrDisconnectedAndShowsTrueOutfitResultOnFailure() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val session = app.host.session
        val selfId = UUID.fromString("11111111-1111-4111-8111-111111111112")
        val wornObjId = UUID.fromString("22222222-2222-4222-8222-222222222223")

        setSessionState(session, ConnectionState.CONNECTED)
        setOutfitMutationBusy(session, false)
        setAgentIdAndProps(session, selfId, wornObjId, "Worn Compass")

        session.scene.clear()
        session.scene.putForTest(SimObject(localId = 100L, fullId = selfId, pcode = PCode.AVATAR))
        val wornObj = SimObject(
            localId = 300L,
            fullId = wornObjId,
            parentId = 100L,
            attachmentPoint = 6,
            ownerId = selfId,
            position = Vec3.ZERO,
        )
        session.scene.putForTest(wornObj)

        val hit = PickHit(
            obj = wornObj,
            distance = 0.5f,
            worldPoint = Vec3.ZERO,
            localPoint = Vec3.ZERO,
            faceIndex = 0,
            uv = Vec3.ZERO,
            isAvatar = false,
            fullId = wornObjId,
            screenX = 200f,
            screenY = 400f,
        )

        var dismissed = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                WorldActionSheet(
                    host = app.host,
                    hit = hit,
                    avatarComplexity = null,
                    onFocusCamera = {},
                    onDismiss = { dismissed = true },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_action_accordion_build_inventory").performScrollTo().performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_action_detach").performScrollTo().assertIsEnabled()

        // Busy outfit mutation disables the Detach chip.
        setOutfitMutationBusy(session, true)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_action_detach").performScrollTo().assertIsNotEnabled()

        // Disconnected state disables the Detach chip.
        setOutfitMutationBusy(session, false)
        setSessionState(session, ConnectionState.DISCONNECTED)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_action_detach").performScrollTo().assertIsNotEnabled()

        // Reconnecting re-enables Detach; tapping when circuit is absent returns NotConnected
        // without dismissing the sheet and without showing a false RLVa detach error.
        setSessionState(session, ConnectionState.CONNECTED)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_action_detach").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertFalse("Failed detach must not dismiss WorldActionSheet", dismissed)
        val expectedNotConnected = app.getString(R.string.outfits_action_not_connected)
        val _ = composeRule.onNodeWithText(expectedNotConnected, substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Detach blocked by RLVa", substring = true).assertDoesNotExist()
    }
}
