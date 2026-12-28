package app.linkpoint.viewer.ui

import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.linkpoint.core.KotlinPackageSourceLookup
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.FriendRights
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.tools.Contact
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class ChatScreenRecompositionTest {
    private object EmptyApplier : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(
            index: Int,
            instance: Unit,
        ) = Unit

        override fun insertBottomUp(
            index: Int,
            instance: Unit,
        ) = Unit

        override fun remove(
            index: Int,
            count: Int,
        ) = Unit

        override fun move(
            from: Int,
            to: Int,
            count: Int,
        ) = Unit

        override fun onClear() = Unit
    }

    private object ImmediateFrameClock : MonotonicFrameClock {
        private var frameTimeNanos = 0L

        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            frameTimeNanos += 16_000_000L
            return onFrame(frameTimeNanos)
        }
    }

    private fun startedLifecycleOwner(): LifecycleOwner = object : LifecycleOwner {
        private val registry = LifecycleRegistry.createUnsafe(this).apply {
            currentState = Lifecycle.State.STARTED
        }

        override val lifecycle: Lifecycle
            get() = registry
    }

    private fun TestScope.flushCompose() {
        Snapshot.sendApplyNotifications()
        advanceUntilIdle()
        Snapshot.sendApplyNotifications()
        advanceUntilIdle()
    }

    private fun readChatScreenSource(): String {
        val file =
            listOf(
                File("src/main/kotlin/app/linkpoint/viewer/ui/ChatScreen.kt"),
                File("app/src/main/kotlin/app/linkpoint/viewer/ui/ChatScreen.kt"),
            ).first { it.exists() }
        return file.readText() + "\n" +
            KotlinPackageSourceLookup.readPackageSource("app", "app.linkpoint.viewer.ui")
    }

    @Test
    fun groupsChatDoesNotRecomposeOnNearbyUpdatesWhenRosterIsHidden() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val lifecycleOwner = startedLifecycleOwner()
        val frameContext = dispatcher + ImmediateFrameClock
        val recomposer = Recomposer(frameContext)
        val recomposerJob = launch(frameContext) { recomposer.runRecomposeAndApplyChanges() }
        val composition = Composition(EmptyApplier, recomposer)

        val selfId = UUID(0L, 1L)
        val groupId = UUID(0L, 2L)
        val senderId = UUID(0L, 3L)
        val lines =
            listOf(
                GroupChatEntry(
                    id = 1L,
                    groupId = groupId,
                    fromId = senderId,
                    fromName = "Alice Resident",
                    text = "Hello group",
                    timestampMs = 1_000L,
                ),
            )
        val friendsFlow =
            MutableStateFlow(
                listOf(
                    Friend(
                        id = senderId,
                        name = "Alice Resident",
                        online = true,
                        rightsGiven = FriendRights.ONLINE,
                        rightsHas = FriendRights.ONLINE,
                    ),
                ),
            )
        val nearbyFlow = MutableStateFlow<List<NearbyAvatar>>(emptyList())
        val contactsFlow =
            MutableStateFlow(
                listOf(
                    Contact(
                        id = senderId.toString(),
                        name = "Alice Resident",
                        savedAt = 1_000L,
                        updatedAt = 1_000L,
                    ),
                ),
            )
        var showRoster by mutableStateOf(false)

        var groupsChatParentCompositions = 0
        var rosterCollectorCompositions = 0
        var latestParticipants: List<GroupRosterParticipant> = emptyList()

        try {
            advanceUntilIdle()
            Snapshot.sendApplyNotifications()
            composition.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                    groupsChatParentCompositions++
                    if (showRoster) {
                        GroupRosterStateCollector(
                            residentFallbackLabel = "Resident",
                            lines = lines,
                            friendsFlow = friendsFlow,
                            nearbyFlow = nearbyFlow,
                            contactsFlow = contactsFlow,
                            mutedIds = emptySet(),
                            selfId = selfId,
                            onComposed = { rosterCollectorCompositions++ },
                        ) { participants ->
                            latestParticipants = participants
                        }
                    }
                }
            }
            flushCompose()

            assertEquals("Initial parent composition count", 1, groupsChatParentCompositions)
            assertEquals("Roster collector must not mount while showRoster is false", 0, rosterCollectorCompositions)

            // Emit 25 CoarseLocationUpdate-style nearby emissions while showRoster == false.
            for (step in 1..25) {
                nearbyFlow.value =
                    listOf(
                        NearbyAvatar(
                            id = senderId,
                            name = "Alice Resident",
                            x = 120 + step,
                            y = 128,
                            z = 25,
                            distance = 4.0 + step * 0.5,
                        ),
                    )
                flushCompose()
            }

            assertEquals(
                "GroupsChat parent must have 0 recompositions on nearby updates while showRoster is false",
                1,
                groupsChatParentCompositions,
            )
            assertEquals(
                "Roster collector must stay unmounted while showRoster is false",
                0,
                rosterCollectorCompositions,
            )

            // Toggle showRoster = true: roster collector mounts immediately with latest StateFlow values.
            showRoster = true
            flushCompose()

            assertEquals("Parent recomposes once for showRoster toggle", 2, groupsChatParentCompositions)
            assertEquals("Roster collector mounts once when showRoster becomes true", 1, rosterCollectorCompositions)
            assertEquals(1, latestParticipants.size)
            assertEquals(senderId, latestParticipants.first().id)
            assertTrue("Latest nearby state must be observed immediately", latestParticipants.first().isNearby)
            assertTrue("Latest friend state must be observed immediately", latestParticipants.first().isFriend)
            assertTrue("Latest contact state must be observed immediately", latestParticipants.first().isSavedContact)

            // Emit 15 more nearby updates while showRoster == true: only the roster collector recomposes.
            for (step in 26..40) {
                nearbyFlow.value =
                    listOf(
                        NearbyAvatar(
                            id = senderId,
                            name = "Alice Resident",
                            x = 120 + step,
                            y = 128,
                            z = 25,
                            distance = 4.0 + step * 0.5,
                        ),
                    )
                flushCompose()
            }

            assertEquals(
                "GroupsChat parent must not recompose when nearby emits while roster is open",
                2,
                groupsChatParentCompositions,
            )
            assertEquals(
                "Only GroupRosterStateCollector recomposes on subsequent nearby emissions",
                16,
                rosterCollectorCompositions,
            )
        } finally {
            composition.dispose()
            recomposer.cancel()
            recomposerJob.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun memoizedChatFiltersAndGroupedImsKeepStableReferencesAcrossTyping() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val frameContext = dispatcher + ImmediateFrameClock
        val recomposer = Recomposer(frameContext)
        val recomposerJob = launch(frameContext) { recomposer.runRecomposeAndApplyChanges() }
        val composition = Composition(EmptyApplier, recomposer)

        val sessionA = UUID(0L, 10L)
        val sessionB = UUID(0L, 20L)
        val initialEntries =
            buildList {
                for (i in 1..1000) {
                    val kind =
                        when (i % 4) {
                            0 -> ChatKind.IM
                            1 -> ChatKind.LOCAL
                            2 -> ChatKind.OBJECT_IM
                            else -> ChatKind.SYSTEM
                        }
                    val sid =
                        when {
                            kind != ChatKind.IM -> null
                            i % 12 == 0 -> null
                            i % 8 == 0 -> sessionA
                            else -> sessionB
                        }
                    add(
                        ChatEntry(
                            id = i.toLong(),
                            kind = kind,
                            fromId = sessionA,
                            fromName = "Resident $i",
                            text = "Message $i",
                            sessionId = sid,
                            outgoing = false,
                            timestampMs = i.toLong() * 1000L,
                        ),
                    )
                }
            }

        var chat by mutableStateOf(initialEntries)
        var draftText by mutableStateOf("")
        var activeSessionId by mutableStateOf<UUID?>(sessionA)

        var localFilterRuns = 0
        var imFilterRuns = 0
        var imGroupRuns = 0
        var capturedLocal: List<ChatEntry>? = null
        var capturedIms: List<ChatEntry>? = null
        var capturedSessionLines: List<ChatEntry>? = null
        var capturedDraft = ""

        try {
            advanceUntilIdle()
            Snapshot.sendApplyNotifications()
            composition.setContent {
                capturedDraft = draftText
                val localLines =
                    remember(chat) {
                        localFilterRuns++
                        chat.filter {
                            it.kind == ChatKind.LOCAL ||
                                it.kind == ChatKind.OBJECT_IM ||
                                it.kind == ChatKind.SYSTEM
                        }
                    }
                val imLines =
                    remember(chat) {
                        imFilterRuns++
                        chat.filter { it.kind == ChatKind.IM }
                    }
                val imsBySession =
                    remember(imLines) {
                        imGroupRuns++
                        imLines.groupBy { it.sessionId }
                    }
                capturedLocal = localLines
                capturedIms = imLines
                capturedSessionLines = imsBySession[activeSessionId].orEmpty()
            }
            flushCompose()

            val firstLocal = capturedLocal!!
            val firstIms = capturedIms!!
            val firstSessionLines = capturedSessionLines!!
            assertEquals(750, firstLocal.size)
            assertEquals(250, firstIms.size)
            assertEquals(firstIms.filter { it.sessionId == sessionA }, firstSessionLines)

            // Simulate 60 keystrokes while chat list is unchanged.
            for (k in 1..60) {
                draftText = "x".repeat(k)
                flushCompose()
                assertSame("Local list reference must stay stable across typing", firstLocal, capturedLocal)
                assertSame("IM list reference must stay stable across typing", firstIms, capturedIms)
                assertSame("Session IM list reference must stay stable across typing", firstSessionLines, capturedSessionLines)
            }
            assertEquals(60, capturedDraft.length)
            assertEquals("Local filter must run only once across 60 keystrokes", 1, localFilterRuns)
            assertEquals("IM filter must run only once across 60 keystrokes", 1, imFilterRuns)
            assertEquals("IM groupBy must run only once across 60 keystrokes", 1, imGroupRuns)

            // Null sessionId edge case (when me == null, sid == null) must match ims.filter { it.sessionId == null }.
            activeSessionId = null
            flushCompose()
            assertEquals(
                "Null sessionId lookup must match ims.filter { it.sessionId == null }",
                firstIms.filter { it.sessionId == null },
                capturedSessionLines,
            )
            assertEquals("Changing activeSessionId must not recompute groupBy", 1, imGroupRuns)

            // Appending a new IM entry must invalidate remember(chat) and update grouped output.
            val newEntry =
                ChatEntry(
                    id = 1001L,
                    kind = ChatKind.IM,
                    fromId = sessionA,
                    fromName = "Alice",
                    text = "New IM",
                    sessionId = sessionA,
                    outgoing = false,
                    timestampMs = 1_001_000L,
                )
            activeSessionId = sessionA
            chat = chat + newEntry
            flushCompose()
            assertEquals(2, localFilterRuns)
            assertEquals(2, imFilterRuns)
            assertEquals(2, imGroupRuns)
            assertEquals(firstSessionLines.size + 1, capturedSessionLines.size)
        } finally {
            composition.dispose()
            recomposer.cancel()
            recomposerJob.cancel()
        }
    }

    @Test
    fun scopedChatTabCollectorsIsolateRecompositionAcrossChatKinds() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val lifecycleOwner = startedLifecycleOwner()
        val frameContext = dispatcher + ImmediateFrameClock
        val recomposer = Recomposer(frameContext)
        val recomposerJob = launch(frameContext) { recomposer.runRecomposeAndApplyChanges() }
        val composition = Composition(EmptyApplier, recomposer)

        val peerA = UUID(0L, 100L)
        val chatFlow = MutableStateFlow(
            listOf(
                ChatEntry(
                    id = 1L,
                    kind = ChatKind.LOCAL,
                    fromId = peerA,
                    fromName = "Alice",
                    text = "Initial local",
                    timestampMs = 1_000L,
                ),
                ChatEntry(
                    id = 2L,
                    kind = ChatKind.IM,
                    fromId = peerA,
                    fromName = "Alice",
                    text = "Initial IM",
                    sessionId = peerA,
                    timestampMs = 1_100L,
                ),
            ),
        )

        var rootCompositions = 0
        var localContentCompositions = 0
        var imContentCompositions = 0
        var groupTabCompositions = 0
        var latestLocal: List<ChatEntry> = emptyList()
        var latestIms: List<ChatEntry> = emptyList()

        try {
            advanceUntilIdle()
            Snapshot.sendApplyNotifications()
            composition.setContent {
                CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                    rootCompositions++
                    ScopedChatStreamCollector(
                        chatFlow = chatFlow,
                        filter = ::filterLocalChatEntries,
                    ) { localLines ->
                        localContentCompositions++
                        latestLocal = localLines
                    }
                    ScopedChatStreamCollector(
                        chatFlow = chatFlow,
                        filter = ::filterImChatEntries,
                    ) { imLines ->
                        imContentCompositions++
                        latestIms = imLines
                    }
                    // Group tab does not collect host.session.chat at all.
                    groupTabCompositions++
                }
            }
            flushCompose()

            assertEquals(1, rootCompositions)
            assertEquals(1, localContentCompositions)
            assertEquals(1, imContentCompositions)
            assertEquals(1, groupTabCompositions)
            assertEquals(1, latestLocal.size)
            assertEquals(1, latestIms.size)

            // Emit LOCAL, OBJECT_IM, and SYSTEM entries: only Local tab recomposes.
            chatFlow.value = chatFlow.value + ChatEntry(
                id = 3L,
                kind = ChatKind.LOCAL,
                fromId = peerA,
                fromName = "Alice",
                text = "Nearby chatter",
                timestampMs = 2_000L,
            )
            flushCompose()
            chatFlow.value = chatFlow.value + ChatEntry(
                id = 4L,
                kind = ChatKind.OBJECT_IM,
                fromId = peerA,
                fromName = "Greeter",
                text = "Welcome!",
                timestampMs = 2_100L,
            )
            flushCompose()
            chatFlow.value = chatFlow.value + ChatEntry(
                id = 5L,
                kind = ChatKind.SYSTEM,
                fromId = null,
                fromName = "System",
                text = "Region notice",
                timestampMs = 2_200L,
            )
            flushCompose()

            assertEquals("Root must not recompose on chat emissions", 1, rootCompositions)
            assertEquals("Local tab must recompose for LOCAL/OBJECT_IM/SYSTEM", 4, localContentCompositions)
            assertEquals("IM tab must record 0 recompositions on local/object/system chat", 1, imContentCompositions)
            assertEquals("Group tab must record 0 recompositions on local/object/system chat", 1, groupTabCompositions)
            assertEquals(4, latestLocal.size)
            assertEquals(1, latestIms.size)

            // Emit IM entry: only IM tab recomposes.
            chatFlow.value = chatFlow.value + ChatEntry(
                id = 6L,
                kind = ChatKind.IM,
                fromId = peerA,
                fromName = "Alice",
                text = "Direct IM",
                sessionId = peerA,
                timestampMs = 3_000L,
            )
            flushCompose()

            assertEquals("Root must not recompose on IM emission", 1, rootCompositions)
            assertEquals("Local tab must record 0 recompositions on IM chat", 4, localContentCompositions)
            assertEquals("IM tab must recompose once for new IM", 2, imContentCompositions)
            assertEquals("Group tab must record 0 recompositions on IM chat", 1, groupTabCompositions)
            assertEquals(4, latestLocal.size)
            assertEquals(2, latestIms.size)
        } finally {
            composition.dispose()
            recomposer.cancel()
            recomposerJob.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun chatScreenSourceEnforcesMemoizedFiltersAndScopedNearbyCollection() {
        val src = readChatScreenSource()

        val chatScreenStart = src.indexOf("fun ChatScreen(host: ViewerHost)")
        val bubblePanelStart = src.indexOf("internal fun BubbleChatPanel(")
        val localChatStart = src.indexOf("private fun LocalChat(")
        val messagesStart = src.indexOf("private fun Messages(")
        val groupsChatStart = src.indexOf("internal fun GroupsChat(")
        val liveRosterStart = src.indexOf("internal fun LiveGroupRosterPanel(")

        assertTrue("ChatScreen must precede BubbleChatPanel", chatScreenStart in 0 until bubblePanelStart)
        assertTrue("BubbleChatPanel must precede LocalChat", bubblePanelStart in 0 until localChatStart)
        assertTrue("LocalChat must precede Messages", localChatStart in 0 until messagesStart)
        assertTrue("Messages must precede GroupsChat", messagesStart in 0 until groupsChatStart)
        assertTrue("GroupsChat must precede LiveGroupRosterPanel", groupsChatStart in 0 until liveRosterStart)

        val chatScreenBody = src.substring(chatScreenStart, bubblePanelStart)
        assertTrue(
            "ChatScreen root must not collect host.session.chat or pass unmemoized chat.filter",
            listOf("host.session.chat.collectAsState", "lines = chat.filter", "ims = chat.filter")
                .none { chatScreenBody.contains(it) },
        )
        assertTrue(
            "ChatScreen must delegate root announcements and scoped local/im streams",
            listOf(
                "ChatRootLiveRegionAnnouncer(",
                "filter = ::filterLocalChatEntries",
                "filter = ::filterImChatEntries",
            ).all { chatScreenBody.contains(it) },
        )

        val bubblePanelBody = src.substring(bubblePanelStart, localChatStart)
        assertFalse(
            "BubbleChatPanel root must not collect host.session.chat directly",
            bubblePanelBody.contains("host.session.chat.collectAsState"),
        )
        assertTrue(
            "BubbleChatPanel IM branch must scope collection via ScopedChatStreamCollector",
            listOf("ScopedChatStreamCollector(", "filter = ::filterImChatEntries")
                .all { bubblePanelBody.contains(it) },
        )

        val messagesBody = src.substring(messagesStart, groupsChatStart)
        assertTrue(
            "Messages must pre-group IMs by sessionId with remember(ims)",
            messagesBody.contains("val imsBySession = remember(ims) { ims.groupBy { it.sessionId } }"),
        )
        assertFalse(
            "Messages must not rescan ims with ims.filter { it.sessionId ==",
            messagesBody.contains("ims.filter { it.sessionId =="),
        )
        assertTrue(
            "Messages inbox and conversation views must look up imsBySession",
            listOf(
                "imsBySession[sessionKey].orEmpty()",
                "val imSessionKey = sid ?: id",
                "imsBySession[imSessionKey].orEmpty()",
            ).all { messagesBody.contains(it) },
        )

        val groupsChatBody = src.substring(groupsChatStart, liveRosterStart)
        assertTrue(
            "GroupsChat must not flatten/sort groupChat.values or collect roster flows at top level",
            listOf(
                "groupChat.values.flatten().sortedBy",
                "host.session.nearby.collectAsState",
                "host.session.friends.collectAsState",
                "host.contacts.collectAsState",
                "buildGroupRosterParticipants(",
            ).none { groupsChatBody.contains(it) },
        )
        assertTrue(
            "GroupsChat must delegate group announcements and roster rendering to isolated composables",
            listOf("GroupChatLiveRegionAnnouncer(", "LiveGroupRosterPanel(")
                .all { groupsChatBody.contains(it) },
        )
    }
}
