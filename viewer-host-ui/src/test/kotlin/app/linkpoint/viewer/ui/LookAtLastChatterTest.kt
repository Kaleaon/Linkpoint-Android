package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class LookAtLastChatterTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Suppress("UNCHECKED_CAST")
    private fun setSessionFlow(session: ViewerSession, fieldName: String, value: Any?) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<Any?>
        flow.value = value
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, selfId)
    }

    @Test
    fun parseViewerSlashCommandSupportsBareLookAtAndNamedLookAt() {
        assertEquals(SlashCommandAction.LookAtLastChatter, parseViewerSlashCommand("/lookat"))
        assertEquals(SlashCommandAction.LookAtLastChatter, parseViewerSlashCommand("  /lookat   "))
        assertEquals(SlashCommandAction.LookAtLastChatter, parseViewerSlashCommand("/LOOKAT"))
        assertEquals(SlashCommandAction.LookAtResident("Aria"), parseViewerSlashCommand("/lookat Aria"))
        assertEquals(SlashCommandAction.LookAtResident("Aria Lin"), parseViewerSlashCommand("/lookat Aria Lin"))
    }

    @Test
    fun findLastLocalChatterSkipsSelfObjectSystemImAndNullUuidEntries() {
        val selfId = UUID(0L, 1L)
        val aliceId = UUID(0L, 2L)
        val bobId = UUID(0L, 3L)
        val objectId = UUID(0L, 4L)
        val imPeerId = UUID(0L, 5L)

        val chat = listOf(
            ChatEntry(1L, ChatKind.LOCAL, aliceId, "Aria Lin", "Earlier local", outgoing = false, timestampMs = 1_000L),
            ChatEntry(2L, ChatKind.LOCAL, bobId, "Marcus V", "Latest resident", outgoing = false, timestampMs = 2_000L),
            ChatEntry(3L, ChatKind.LOCAL, selfId, "Me", "My outgoing reply", outgoing = true, timestampMs = 3_000L),
            ChatEntry(4L, ChatKind.LOCAL, selfId, "Me", "Echo from self", outgoing = false, timestampMs = 4_000L),
            ChatEntry(5L, ChatKind.OBJECT_IM, objectId, "Jazz Tip Jar", "Thank you!", outgoing = false, timestampMs = 5_000L),
            ChatEntry(6L, ChatKind.SYSTEM, null, "System", "Parcel music changed", outgoing = false, timestampMs = 6_000L),
            ChatEntry(7L, ChatKind.IM, imPeerId, "IM Peer", "Private hello", sessionId = imPeerId, outgoing = false, timestampMs = 7_000L),
            ChatEntry(8L, ChatKind.LOCAL, Messages.NULL_UUID, "Unknown", "Zero UUID", outgoing = false, timestampMs = 8_000L),
        )

        val resolved = findLastLocalChatter(chat = chat, selfId = selfId)
        assertEquals(bobId, resolved?.fromId)
        assertEquals("Marcus V", resolved?.fromName)
    }

    @Test
    fun findLastLocalChatterReturnsNullWhenOnlySelfObjectOrSystemMessagesExist() {
        val selfId = UUID(0L, 1L)
        val chat = listOf(
            ChatEntry(1L, ChatKind.LOCAL, selfId, "Me", "Hi", outgoing = true, timestampMs = 1_000L),
            ChatEntry(2L, ChatKind.OBJECT_IM, UUID(0L, 4L), "Greeter", "Welcome", outgoing = false, timestampMs = 2_000L),
            ChatEntry(3L, ChatKind.SYSTEM, null, "System", "Connected", outgoing = false, timestampMs = 3_000L),
        )
        assertNull(findLastLocalChatter(chat = chat, selfId = selfId))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun bareLookAtFocusesLatestNearbyLocalChatterAndRespectsRlvaAndOutOfRange() {
        val http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val scheduler = TestCoroutineScheduler()
        val scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(scheduler))
        val session = ViewerSession(
            http = http,
            scope = scope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        try {
            val selfId = UUID(0L, 10L)
            val ariaId = UUID(0L, 11L)
            val departedId = UUID(0L, 12L)
            val objectId = UUID(0L, 13L)
            val collarId = UUID(0L, 99L)

            setSessionSelfId(session, selfId)
            setSessionFlow(session, "_state", ConnectionState.CONNECTED)
            session.scene.putForTest(
                SimObject(
                    localId = 42L,
                    fullId = ariaId,
                    pcode = PCode.AVATAR,
                    position = Vec3(135.5f, 129.25f, 26.0f),
                    text = "Aria Lin",
                ),
            )
            setSessionFlow(
                session,
                "_nearby",
                listOf(
                    NearbyAvatar(
                        id = ariaId,
                        name = "Aria Lin",
                        x = 135,
                        y = 129,
                        z = 26,
                        distance = 7.5,
                    ),
                ),
            )

            // 1. No recent local chatter -> polite status notice, camera does not move.
            var focusedTarget: CameraFocusTarget? = null
            val emptyResult = dispatchChatOrSlashCommandResult(
                session = session,
                raw = "/lookat",
                onFocusCameraTarget = { focusedTarget = it },
            )
            assertEquals(SlashCommandDispatchResult.Status("No recent local chatter to look at"), emptyResult)
            assertNull(focusedTarget)

            // 2. Latest local chatter is nearby (with newer self and object lines skipped).
            setSessionFlow(
                session,
                "_chat",
                listOf(
                    ChatEntry(1L, ChatKind.LOCAL, ariaId, "Aria Lin", "Welcome!", outgoing = false, timestampMs = 1_000L),
                    ChatEntry(2L, ChatKind.LOCAL, selfId, "Me", "Thanks!", outgoing = true, timestampMs = 2_000L),
                    ChatEntry(3L, ChatKind.OBJECT_IM, objectId, "Stage Light", "Switched on", outgoing = false, timestampMs = 3_000L),
                ),
            )
            val focusedResult = dispatchChatOrSlashCommandResult(
                session = session,
                raw = "/lookat",
                onFocusCameraTarget = { focusedTarget = it },
            )
            assertEquals(SlashCommandDispatchResult.Status("Looking at Aria Lin"), focusedResult)
            assertEquals(ariaId, focusedTarget?.fullId)
            assertEquals(42L, focusedTarget?.localId)
            assertEquals("Aria Lin", focusedTarget?.displayName)

            // 3. RLVa @shownames=n blocks /lookat without moving camera.
            focusedTarget = null
            session.rlva.enabled = true
            val _ = session.rlva.processCommand(collarId, "RlvaCollar", "@shownames=n")
            val hiddenNamesResult = dispatchChatOrSlashCommandResult(
                session = session,
                raw = "/lookat",
                rlvaEnabled = true,
                onFocusCameraTarget = { focusedTarget = it },
            )
            assertTrue(hiddenNamesResult is SlashCommandDispatchResult.Error)
            assertEquals(
                "Resident lookup is restricted by RLVa",
                (hiddenNamesResult as SlashCommandDispatchResult.Error).message,
            )
            assertNull(focusedTarget)

            // 4. RLVa @shownearby=n also blocks /lookat without moving camera.
            val _ = session.rlva.processCommand(collarId, "RlvaCollar", "@shownames=y")
            val _ = session.rlva.processCommand(collarId, "RlvaCollar", "@shownearby=n")
            val hiddenNearbyResult = dispatchChatOrSlashCommandResult(
                session = session,
                raw = "/lookat",
                rlvaEnabled = true,
                onFocusCameraTarget = { focusedTarget = it },
            )
            assertTrue(hiddenNearbyResult is SlashCommandDispatchResult.Error)
            assertEquals(
                "Resident lookup is restricted by RLVa",
                (hiddenNearbyResult as SlashCommandDispatchResult.Error).message,
            )
            assertNull(focusedTarget)

            // 5. Lift RLVa, last speaker is no longer in session.nearby -> polite status notice, no camera move.
            val _ = session.rlva.processCommand(collarId, "RlvaCollar", "@shownearby=y")
            setSessionFlow(
                session,
                "_chat",
                listOf(
                    ChatEntry(1L, ChatKind.LOCAL, ariaId, "Aria Lin", "Welcome!", outgoing = false, timestampMs = 1_000L),
                    ChatEntry(2L, ChatKind.LOCAL, departedId, "Departed Guest", "Teleporting out!", outgoing = false, timestampMs = 2_000L),
                ),
            )
            val departedResult = dispatchChatOrSlashCommandResult(
                session = session,
                raw = "/lookat",
                rlvaEnabled = true,
                onFocusCameraTarget = { focusedTarget = it },
            )
            assertEquals(SlashCommandDispatchResult.Status("Departed Guest is no longer nearby"), departedResult)
            assertNull(focusedTarget)
        } finally {
            scope.cancel()
        }
    }
}
