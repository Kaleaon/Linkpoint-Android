package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.GroupChatEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.TranscriptSearchState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LocalChatSourceFilterComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun mergeLocalAndMirroredMessagesFiltersSourcesNonDestructively() {
        val peerId = UUID.randomUUID()
        val groupId = UUID.randomUUID()
        val humanLine = ChatEntry(
            id = 1L,
            kind = ChatKind.LOCAL,
            fromId = UUID.randomUUID(),
            fromName = "Elena Vance",
            text = "Welcome to Sandbox Cordova!",
            timestampMs = 1_000L,
        )
        val objectLine = ChatEntry(
            id = 2L,
            kind = ChatKind.OBJECT_IM,
            fromId = UUID.randomUUID(),
            fromName = "Club Greeter",
            text = "Welcome! Touch the tip jar.",
            timestampMs = 2_000L,
        )
        val ownerSayLine = ChatEntry(
            id = 3L,
            kind = ChatKind.LOCAL,
            fromId = UUID.randomUUID(),
            fromName = "Dance HUD",
            text = "Synced 12 animations.",
            chatType = 8,
            timestampMs = 3_000L,
        )
        val systemLine = ChatEntry(
            id = 4L,
            kind = ChatKind.SYSTEM,
            fromId = null,
            fromName = "System",
            text = "Teleport completed.",
            timestampMs = 4_000L,
        )
        val mirroredIm = ChatEntry(
            id = 5L,
            kind = ChatKind.IM,
            fromId = peerId,
            fromName = "Maya Lin",
            text = "Are you near the stage?",
            sessionId = peerId,
            timestampMs = 5_000L,
            isHistorical = false,
        )
        val mirroredGroup = GroupChatEntry(
            id = 6L,
            groupId = groupId,
            fromId = UUID.randomUUID(),
            fromName = "Marcus Thorne",
            text = "Seating area is rezzed.",
            timestampMs = 6_000L,
            isHistorical = false,
        )
        val localLines = listOf(humanLine, objectLine, ownerSayLine, systemLine)

        val all = mergeLocalAndMirroredMessages(
            localLines = localLines,
            showImsInLocalChat = true,
            showGroupChatInLocalChat = true,
            imLines = listOf(mirroredIm),
            groupChat = mapOf(groupId to listOf(mirroredGroup)),
            groupNames = mapOf(groupId to "Builders Guild"),
            sourceFilter = LocalChatSourceFilter.ALL,
        )
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L, 6L), all.map { it.id })

        val residents = mergeLocalAndMirroredMessages(
            localLines = localLines,
            showImsInLocalChat = true,
            showGroupChatInLocalChat = true,
            imLines = listOf(mirroredIm),
            groupChat = mapOf(groupId to listOf(mirroredGroup)),
            groupNames = mapOf(groupId to "Builders Guild"),
            sourceFilter = LocalChatSourceFilter.RESIDENTS,
        )
        assertEquals(listOf(1L, 4L, 5L, 6L), residents.map { it.id })

        val objects = mergeLocalAndMirroredMessages(
            localLines = localLines,
            showImsInLocalChat = true,
            showGroupChatInLocalChat = true,
            imLines = listOf(mirroredIm),
            groupChat = mapOf(groupId to listOf(mirroredGroup)),
            groupNames = mapOf(groupId to "Builders Guild"),
            sourceFilter = LocalChatSourceFilter.OBJECTS,
        )
        assertEquals(listOf(2L, 3L), objects.map { it.id })
        assertEquals(4, localLines.size)
    }

    @Test
    fun localChatChipsFilterTranscriptUpdateHiddenCountAndResetNonDestructively() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.chatNavigationState.clearAll()

        val initialLines = listOf(
            ChatEntry(
                id = 101L,
                kind = ChatKind.LOCAL,
                fromId = UUID.randomUUID(),
                fromName = "Elena Vance",
                text = "Human greeting in salon.",
                timestampMs = 1_000L,
            ),
            ChatEntry(
                id = 102L,
                kind = ChatKind.OBJECT_IM,
                fromId = UUID.randomUUID(),
                fromName = "Vendor Bot",
                text = "Limited edition chair on sale.",
                timestampMs = 2_000L,
            ),
            ChatEntry(
                id = 103L,
                kind = ChatKind.LOCAL,
                fromId = UUID.randomUUID(),
                fromName = "Dance HUD",
                text = "HUD script ready.",
                chatType = 8,
                timestampMs = 3_000L,
            ),
        )
        val linesState = mutableStateOf(initialLines)
        val searchState = TranscriptSearchState()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(modifier = Modifier.size(width = 411.dp, height = 720.dp)) {
                    LocalChat(
                        host = host,
                        lines = linesState.value,
                        isConnected = true,
                        searchState = searchState,
                        onOpenFullLog = {},
                        onSearchOlderLogs = {},
                    )
                }
            }
        }

        // Default is All: all 3 entries are displayed and hidden pill is absent.
        val _ = composeRule.onNodeWithTag("local_chat_source_filter_chip_all").assertIsDisplayed().assertIsSelected()
        val _ = composeRule.onNodeWithText("Human greeting in salon.", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Limited edition chair on sale.", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("HUD script ready.", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("local_chat_hidden_messages_pill").assertDoesNotExist()

        // Tap Residents: hides OBJECT_IM and llOwnerSay, shows hidden-count pill ("2 object messages hidden").
        val _ = composeRule.onNodeWithTag("local_chat_source_filter_chip_residents").performClick()
        composeRule.waitForIdle()
        assertEquals(LocalChatSourceFilter.RESIDENTS, host.chatNavigationState.state.value.localChatSourceFilter)
        val _ = composeRule.onNodeWithText("Human greeting in salon.", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Limited edition chair on sale.", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("HUD script ready.", substring = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("local_chat_hidden_messages_pill")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithText("2 object messages hidden", substring = true, useUnmergedTree = true)
            .assertIsDisplayed()

        // Incoming object line increments hidden count while preserving full backing list.
        linesState.value = linesState.value + ChatEntry(
            id = 104L,
            kind = ChatKind.OBJECT_IM,
            fromId = UUID.randomUUID(),
            fromName = "Greeter",
            text = "Another vendor ping.",
            timestampMs = 4_000L,
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithText("3 object messages hidden", substring = true, useUnmergedTree = true)
            .assertIsDisplayed()
        assertEquals(4, linesState.value.size)

        // Tap Objects: shows only object & llOwnerSay entries and updates hidden pill to 1 other message.
        val _ = composeRule.onNodeWithTag("local_chat_source_filter_chip_objects").performClick()
        composeRule.waitForIdle()
        assertEquals(LocalChatSourceFilter.OBJECTS, host.chatNavigationState.state.value.localChatSourceFilter)
        composeRule.onNodeWithText("Human greeting in salon.", substring = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithText("Limited edition chair on sale.", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("HUD script ready.", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("1 other message hidden", substring = true, useUnmergedTree = true)
            .assertIsDisplayed()

        // Tap hidden-count pill to reset to All: restores complete chronological transcript.
        val _ = composeRule.onNodeWithTag("local_chat_hidden_messages_pill").performClick()
        composeRule.waitForIdle()
        assertEquals(LocalChatSourceFilter.ALL, host.chatNavigationState.state.value.localChatSourceFilter)
        val _ = composeRule.onNodeWithText("Human greeting in salon.", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Limited edition chair on sale.", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("HUD script ready.", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Another vendor ping.", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("local_chat_hidden_messages_pill").assertDoesNotExist()
        assertEquals(4, linesState.value.size)
    }

    @Test
    fun localChatSearchReportsHiddenMatchesAndRestoresAllOnTap() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.chatNavigationState.clearAll()
        host.chatNavigationState.setLocalChatSourceFilter(LocalChatSourceFilter.RESIDENTS)

        val lines = listOf(
            ChatEntry(
                id = 201L,
                kind = ChatKind.LOCAL,
                fromId = UUID.randomUUID(),
                fromName = "Elena Vance",
                text = "Meeting at the plaza.",
                timestampMs = 1_000L,
            ),
            ChatEntry(
                id = 202L,
                kind = ChatKind.OBJECT_IM,
                fromId = UUID.randomUUID(),
                fromName = "Vendor Bot",
                text = "Quantum voucher code ready.",
                timestampMs = 2_000L,
            ),
        )
        val searchState = TranscriptSearchState().apply {
            open()
            updateQuery("Quantum")
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                Box(modifier = Modifier.size(width = 411.dp, height = 720.dp)) {
                    LocalChat(
                        host = host,
                        lines = lines,
                        isConnected = true,
                        searchState = searchState,
                        onOpenFullLog = {},
                        onSearchOlderLogs = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        // Zero visible matches under Residents, but 1 match in hidden object messages.
        assertEquals(-1, searchState.activeMatchIndex)
        val _ = composeRule.onNodeWithTag("local_chat_hidden_search_matches_note")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithText("1 match in hidden object messages", substring = true, useUnmergedTree = true)
            .assertIsDisplayed()

        // Tapping the note switches to All and immediately surfaces the match.
        val _ = composeRule.onNodeWithTag("local_chat_hidden_search_matches_note").performClick()
        composeRule.waitForIdle()
        assertEquals(LocalChatSourceFilter.ALL, host.chatNavigationState.state.value.localChatSourceFilter)
        assertEquals(0, searchState.activeMatchIndex)
        composeRule.onNodeWithTag("local_chat_hidden_search_matches_note").assertDoesNotExist()
        val _ = composeRule.onNodeWithText("Quantum voucher code ready.", substring = true).assertIsDisplayed()
    }

    @Test
    fun worldChatMiniFeedSynchronizesWithSessionFilterAndResetsToAll() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.chatNavigationState.clearAll()
        host.chatNavigationState.setLocalChatSourceFilter(LocalChatSourceFilter.RESIDENTS)

        val entries = listOf(
            ChatEntry(
                id = 301L,
                kind = ChatKind.LOCAL,
                fromId = UUID.randomUUID(),
                fromName = "Marcus Thorne",
                text = "Human mini-feed line.",
                timestampMs = 1_000L,
            ),
            ChatEntry(
                id = 302L,
                kind = ChatKind.OBJECT_IM,
                fromId = UUID.randomUUID(),
                fromName = "Club Greeter",
                text = "Hidden greeter announcement.",
                timestampMs = 2_000L,
            ),
            ChatEntry(
                id = 303L,
                kind = ChatKind.LOCAL,
                fromId = UUID.randomUUID(),
                fromName = "HUD Script",
                text = "Hidden owner-say output.",
                chatType = 8,
                timestampMs = 3_000L,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                val cs = MaterialTheme.colorScheme
                val navState = host.chatNavigationState.state.collectAsStateWithLifecycle().value
                WorldChatMiniFeed(
                    lines = entries,
                    translationStates = emptyMap(),
                    containerColor = cs.surfaceContainer,
                    border = BorderStroke(1.dp, cs.outlineVariant),
                    shape = RoundedCornerShape(12.dp),
                    onOpenFullChat = {},
                    onLinkClick = { _, _ -> },
                    sourceFilter = navState.localChatSourceFilter,
                    onResetSourceFilter = {
                        host.chatNavigationState.setLocalChatSourceFilter(LocalChatSourceFilter.ALL)
                    },
                )
            }
        }

        val _ = composeRule.onNodeWithText("Human mini-feed line.", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("Hidden greeter announcement.", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Hidden owner-say output.", substring = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_chat_source_filter_indicator")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertEquals(LocalChatSourceFilter.ALL, host.chatNavigationState.state.value.localChatSourceFilter)
        val _ = composeRule.onNodeWithText("Hidden greeter announcement.", substring = true).assertIsDisplayed()
        val _ = composeRule.onNodeWithText("Hidden owner-say output.", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("world_chat_source_filter_indicator").assertDoesNotExist()
    }

    @Test
    fun filterChipsAndLookAtFoldCleanlyAt320dpAnd2xFontScale() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.chatNavigationState.clearAll()
        host.chatNavigationState.setLocalChatSourceFilter(LocalChatSourceFilter.RESIDENTS)

        val lines = listOf(
            ChatEntry(
                id = 401L,
                kind = ChatKind.LOCAL,
                fromId = UUID.randomUUID(),
                fromName = "Elena Vance",
                text = "Readable at 320dp and 2x font scale.",
                timestampMs = 1_000L,
            ),
            ChatEntry(
                id = 402L,
                kind = ChatKind.OBJECT_IM,
                fromId = UUID.randomUUID(),
                fromName = "Greeter",
                text = "Filtered object line.",
                timestampMs = 2_000L,
            ),
        )
        val searchState = TranscriptSearchState()

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2f),
            ) {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.DEFAULT) {
                    Box(modifier = Modifier.size(width = 320.dp, height = 560.dp)) {
                        LocalChat(
                            host = host,
                            lines = lines,
                            isConnected = true,
                            searchState = searchState,
                            onOpenFullLog = {},
                            onSearchOlderLogs = {},
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        // At 320.dp and 2x font scale, the chip bar and Look at last chatter fold into the scrolling
        // TranscriptList header; scroll to item 0 (the header) and verify bounds & 48.dp targets.
        val _ = composeRule.onNode(hasScrollAction()).performScrollToIndex(0)
        composeRule.waitForIdle()
        val allChip = composeRule.onNodeWithTag("local_chat_source_filter_chip_all")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val residentsChip = composeRule.onNodeWithTag("local_chat_source_filter_chip_residents")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val objectsChip = composeRule.onNodeWithTag("local_chat_source_filter_chip_objects")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val lookAtButton = composeRule.onNodeWithTag("local_chat_look_at_last_chatter_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val hiddenPill = composeRule.onNodeWithTag("local_chat_hidden_messages_pill")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // All controls remain within the 320.dp horizontal viewport with no right-edge clipping.
        listOf(allChip, residentsChip, objectsChip, lookAtButton, hiddenPill).forEach { node ->
            val bounds = node.getUnclippedBoundsInRoot()
            assertTrue("Expected left >= 0.dp, got $bounds", bounds.left >= 0.dp)
            assertTrue("Expected right <= 320.dp, got $bounds", bounds.right <= 320.dp)
        }
    }
}
