package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.FriendRights
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.setContactNote
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID
import app.linkpoint.feature.social.R as FeatureSocialR

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatImOfflineStatusAndBannerComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, selfId)
    }

    private fun syncRlvaRestrictionsFlow(session: ViewerSession) {
        setSessionFlow<List<RlvaRestriction>>(
            session,
            "_rlvaRestrictions",
            session.rlva.activeRestrictions(),
        )
    }

    @Test
    fun offlineFriendShowsHeaderOfflineSubtitleBannerAndKeepsComposerEnabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()

        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_friends",
            listOf(
                Friend(
                    id = peerId,
                    name = "Avery Vance",
                    online = false,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = FriendRights.ONLINE,
                ),
            ),
        )
        setSessionFlow(host.session, "_nearby", emptyList<NearbyAvatar>())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
        host.chatNavigationState.openImPeer(peerId, "Avery Vance")

        composeRule.setContent {
            ChatScreen(host)
        }
        composeRule.waitForIdle()

        val offlineLabel = app.getString(FeatureSocialR.string.presence_status_offline)
        val _ = composeRule.onNodeWithTag("im_header_presence_status_$peerId", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertTextContains(offlineLabel)

        val banner = composeRule.onNodeWithTag("im_offline_recipient_banner")
        val _ = banner.assertIsDisplayed()
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("im_offline_recipient_banner")) and
                hasText("Avery Vance", substring = true),
            useUnmergedTree = true,
        ).assertIsDisplayed().assertTextContains("25", substring = true)

        val dismissButton = composeRule.onNodeWithTag("im_offline_recipient_banner_dismiss")
        val _ = dismissButton.assertIsDisplayed()
        val _ = dismissButton.assertWidthIsAtLeast(48.dp)
        val _ = dismissButton.assertHeightIsAtLeast(48.dp)

        val _ = composeRule.onNodeWithTag("chat_composer_input").assertIsDisplayed().assertIsEnabled()
    }

    @Test
    fun offlineFriendWithPrivateNoteJoinsOfflineAndNoteInBothHeaders() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()

        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_friends",
            listOf(
                Friend(
                    id = peerId,
                    name = "Avery Vance",
                    online = false,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = FriendRights.ONLINE,
                ),
            ),
        )
        host.setContactNote(residentId = peerId, note = "Sandbox builder")
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
        host.chatNavigationState.openImPeer(peerId, "Avery Vance")

        lateinit var shellController: ShellSubscreenHeaderController
        composeRule.setContent {
            shellController = remember { ShellSubscreenHeaderController() }
            CompositionLocalProvider(LocalShellSubscreenHeaderController provides shellController) {
                ChatScreen(host)
            }
        }
        composeRule.waitForIdle()

        val offlineLabel = app.getString(FeatureSocialR.string.presence_status_offline)
        val registeredSubtitle = shellController.activeHeader?.subtitle
        assertEquals("$offlineLabel · Sandbox builder", registeredSubtitle)
        val _ = composeRule.onNodeWithTag("im_offline_recipient_banner").assertIsDisplayed()
    }

    @Test
    fun onlineFriendNearbyOfflineFriendNonFriendAndBlockedResidentHideOfflineBanner() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val onlineFriendId = UUID.randomUUID()
        val nearbyHiddenFriendId = UUID.randomUUID()
        val nonFriendId = UUID.randomUUID()
        val blockedOfflineFriendId = UUID.randomUUID()

        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_friends",
            listOf(
                Friend(
                    id = onlineFriendId,
                    name = "Online Pal",
                    online = true,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = FriendRights.ONLINE,
                ),
                Friend(
                    id = nearbyHiddenFriendId,
                    name = "Hidden Nearby",
                    online = false,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = 0,
                ),
                Friend(
                    id = blockedOfflineFriendId,
                    name = "Blocked Offline",
                    online = false,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = FriendRights.ONLINE,
                ),
            ),
        )
        setSessionFlow(
            host.session,
            "_nearby",
            listOf(
                NearbyAvatar(
                    id = nearbyHiddenFriendId,
                    name = "Hidden Nearby",
                    x = 128,
                    y = 128,
                    z = 25,
                    distance = 4.0,
                ),
            ),
        )
        setSessionFlow(host.session, "_mutedIds", setOf(blockedOfflineFriendId))
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
        host.chatNavigationState.openImPeer(onlineFriendId, "Online Pal")

        composeRule.setContent {
            ChatScreen(host)
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("im_offline_recipient_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("im_header_presence_status_$onlineFriendId", useUnmergedTree = true).assertDoesNotExist()

        host.chatNavigationState.openImPeer(nearbyHiddenFriendId, "Hidden Nearby")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("im_offline_recipient_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("im_header_presence_status_$nearbyHiddenFriendId", useUnmergedTree = true).assertDoesNotExist()

        host.chatNavigationState.openImPeer(nonFriendId, "Stranger Resident")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("im_offline_recipient_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("im_header_presence_status_$nonFriendId", useUnmergedTree = true).assertDoesNotExist()

        host.chatNavigationState.openImPeer(blockedOfflineFriendId, "Blocked Offline")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("im_offline_recipient_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("im_header_presence_status_$blockedOfflineFriendId", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun rlvaHideNamesRedactsPeerNameInOfflineBanner() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val peerId = UUID.randomUUID()

        setSessionSelfId(host.session, selfId)
        setSessionFlow(
            host.session,
            "_friends",
            listOf(
                Friend(
                    id = peerId,
                    name = "Secret Friend",
                    online = false,
                    rightsGiven = FriendRights.ONLINE,
                    rightsHas = FriendRights.ONLINE,
                ),
            ),
        )
        host.setRlvaEnabled(true)
        host.session.rlva.enabled = true
        val _ = host.session.rlva.processCommand(UUID.randomUUID(), "Relay", "@shownames=n")
        syncRlvaRestrictionsFlow(host.session)
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
        host.chatNavigationState.openImPeer(peerId, "Secret Friend")

        composeRule.setContent {
            ChatScreen(host)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("im_offline_recipient_banner").assertIsDisplayed()
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("im_offline_recipient_banner")) and
                hasText("25", substring = true),
            useUnmergedTree = true,
        ).assertIsDisplayed()
        assertTrue(
            "Expected RLVa hideNames to redact raw peer name in offline banner",
            composeRule.onAllNodes(
                hasAnyAncestor(hasTestTag("im_offline_recipient_banner")) and
                    hasText("Secret Friend", substring = true),
                useUnmergedTree = true,
            ).fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun dismissalIsScopedPerThreadAndResetsWhenPeerComesOnline() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val selfId = UUID.randomUUID()
        val peerA = UUID.randomUUID()
        val peerB = UUID.randomUUID()

        setSessionSelfId(host.session, selfId)
        val offlinePeerA = Friend(
            id = peerA,
            name = "Avery Vance",
            online = false,
            rightsGiven = FriendRights.ONLINE,
            rightsHas = FriendRights.ONLINE,
        )
        val offlinePeerB = Friend(
            id = peerB,
            name = "Blake Mercer",
            online = false,
            rightsGiven = FriendRights.ONLINE,
            rightsHas = FriendRights.ONLINE,
        )
        setSessionFlow(host.session, "_friends", listOf(offlinePeerA, offlinePeerB))
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "im")
        host.chatNavigationState.openImPeer(peerA, "Avery Vance")

        composeRule.setContent {
            ChatScreen(host)
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("im_offline_recipient_banner").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("im_offline_recipient_banner_dismiss").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("im_offline_recipient_banner").assertDoesNotExist()

        // Switching to another offline friend still shows the banner for that thread.
        host.chatNavigationState.openImPeer(peerB, "Blake Mercer")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_offline_recipient_banner").assertIsDisplayed()
        val _ = composeRule.onNode(
            hasAnyAncestor(hasTestTag("im_offline_recipient_banner")) and
                hasText("Blake Mercer", substring = true),
            useUnmergedTree = true,
        ).assertIsDisplayed()

        // Switching back to peerA keeps it dismissed.
        host.chatNavigationState.openImPeer(peerA, "Avery Vance")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("im_offline_recipient_banner").assertDoesNotExist()

        // PeerA comes online -> clears offline status and resets dismissal.
        setSessionFlow(host.session, "_friends", listOf(offlinePeerA.copy(online = true), offlinePeerB))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("im_offline_recipient_banner").assertDoesNotExist()
        composeRule.onNodeWithTag("im_header_presence_status_$peerA", useUnmergedTree = true).assertDoesNotExist()

        // PeerA goes offline again -> banner reappears.
        setSessionFlow(host.session, "_friends", listOf(offlinePeerA, offlinePeerB))
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("im_offline_recipient_banner").assertIsDisplayed()
    }

    @Test
    fun resolveImPeerOnlineHandlesFriendsNearbyAndNonFriends() {
        val onlineFriendId = UUID.randomUUID()
        val offlineFriendId = UUID.randomUUID()
        val hiddenNearbyFriendId = UUID.randomUUID()
        val nearbyStrangerId = UUID.randomUUID()
        val unknownStrangerId = UUID.randomUUID()

        val friendsById = listOf(
            Friend(id = onlineFriendId, name = "Online", online = true, rightsGiven = FriendRights.ONLINE, rightsHas = FriendRights.ONLINE),
            Friend(id = offlineFriendId, name = "Offline", online = false, rightsGiven = FriendRights.ONLINE, rightsHas = FriendRights.ONLINE),
            Friend(id = hiddenNearbyFriendId, name = "Hidden", online = false, rightsGiven = FriendRights.ONLINE, rightsHas = 0),
        ).associateBy { it.id }

        val nearby = listOf(
            NearbyAvatar(id = hiddenNearbyFriendId, name = "Hidden", x = 10, y = 10, z = 25, distance = 5.0),
            NearbyAvatar(id = nearbyStrangerId, name = "Nearby Stranger", x = 12, y = 12, z = 25, distance = 6.0),
        )

        assertTrue(resolveImPeerOnline(onlineFriendId, friendsById, nearby) == true)
        assertTrue(resolveImPeerOnline(hiddenNearbyFriendId, friendsById, nearby) == true)
        assertTrue(resolveImPeerOnline(nearbyStrangerId, friendsById, nearby) == true)
        assertEquals(false, resolveImPeerOnline(offlineFriendId, friendsById, nearby))
        assertNull(resolveImPeerOnline(unknownStrangerId, friendsById, nearby))
    }
}
