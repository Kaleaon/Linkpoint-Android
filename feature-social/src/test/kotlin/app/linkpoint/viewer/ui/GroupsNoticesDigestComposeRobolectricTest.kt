package app.linkpoint.viewer.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.GroupNoticeDigestRefreshState
import app.linkpoint.core.model.GroupNoticeSummary
import app.linkpoint.core.model.NoticeAttachmentState
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.feature.social.TestFeatureSocialApp
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.InetSocketAddress
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class GroupsNoticesDigestComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private var activeCircuit: Circuit? = null

    @After
    fun tearDown() {
        activeCircuit?.close()
        activeCircuit = null
        testScope.cancel()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    private fun configureConnectedSession(session: ViewerSession) {
        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, UUID.randomUUID())
        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, UUID.randomUUID())
        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        activeCircuit?.close()
        activeCircuit = Circuit(
            scope = testScope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuitField.set(session, activeCircuit)
        setSessionFlow(session, "_state", ConnectionState.CONNECTED)
    }

    @Test
    fun groupsListBannerLinksToNoticesSubViewAndDigestFiltersMergedFeed() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val groupA = UUID.fromString("50000000-0000-0000-0000-000000000001")
        val groupB = UUID.fromString("50000000-0000-0000-0000-000000000002")
        val liveNoticeId = UUID.fromString("50000000-0000-0000-0000-000000000011")
        val archivedGiftId = UUID.fromString("50000000-0000-0000-0000-000000000012")

        // A real login sets the canonical resident/grid before marking the session connected.
        val residentField = app.host.javaClass.getDeclaredField("activeSessionResidentName")
        residentField.isAccessible = true
        residentField.set(app.host, "Digest Tester")
        val gridField = app.host.javaClass.getDeclaredField("activeSessionGridKey")
        gridField.isAccessible = true
        gridField.set(app.host, "agni")
        configureConnectedSession(app.host.session)
        // Mark refresh as already done so LaunchedEffect doesn't kick off a live loop during UI assertion.
        setSessionFlow(
            app.host.session,
            "_groupNoticeDigestRefresh",
            GroupNoticeDigestRefreshState(
                isRefreshing = false,
                completedGroups = 2,
                totalGroups = 2,
                lastRefreshedAtMs = 1_700_000_500_000L,
            ),
        )
        setSessionFlow(
            app.host.session,
            "_groups",
            listOf(
                GroupInfo(id = groupA, name = "Alpha Builders", acceptNotices = true),
                GroupInfo(id = groupB, name = "Beta Fashion", acceptNotices = true),
            ),
        )
        setSessionFlow(
            app.host.session,
            "_groupNotices",
            listOf(
                GroupNotice(
                    id = liveNoticeId,
                    groupId = groupA,
                    groupName = "Alpha Builders",
                    senderName = "Alice Builder",
                    subject = "Weekend Build Party",
                    body = "Bring your mesh tools!",
                    timestampMs = 1_700_000_400_000L,
                    hasAttachment = false,
                ),
            ),
        )
        setSessionFlow(
            app.host.session,
            "_groupNoticeSummaries",
            mapOf(
                groupB to listOf(
                    GroupNoticeSummary(
                        groupId = groupB,
                        noticeId = archivedGiftId,
                        timestamp = 1_700_000_300L,
                        fromName = "Bella Stylist",
                        subject = "Monthly Group Gift",
                        hasAttachment = true,
                        assetType = 6,
                    ),
                ),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "groups")

        composeRule.setContent {
            GroupsScreen(host = app.host, showSubViewFilterBar = true)
        }
        composeRule.waitForIdle()

        // Sub-view strip includes the new Notices tab alongside Groups and Roles.
        val _ = composeRule.onNodeWithTag("subview_tab_groups_notices").assertIsDisplayed()

        // Scroll to the compact digest summary banner on the Groups list and tap Open Notices.
        val _ = composeRule.onNodeWithTag("groups_screen")
            .performScrollToNode(hasTestTag("groups_notices_digest_banner"))
        val _ = composeRule.onNodeWithTag("groups_open_notices_digest_button")
            .assertIsDisplayed()
            .performClick()
        composeRule.waitForIdle()

        assertEquals("notices", app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_GROUPS))
        val _ = composeRule.onNodeWithTag("subview_tab_groups_notices").assertIsSelected()

        // Both live and archived notices appear in the unified digest with group names.
        val _ = composeRule.onNodeWithTag("groups_digest_row_$liveNoticeId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("groups_digest_group_$liveNoticeId", useUnmergedTree = true)
            .assertTextContains("Alpha Builders", substring = true)
        val _ = composeRule.onNodeWithTag("groups_digest_row_$archivedGiftId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("groups_digest_group_$archivedGiftId", useUnmergedTree = true)
            .assertTextContains("Beta Fashion", substring = true)

        // Attachments filter chip shows only the gift notice.
        val _ = composeRule.onNodeWithTag("groups_digest_attachments_filter_chip").performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("groups_digest_row_$liveNoticeId").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("groups_digest_row_$archivedGiftId").assertIsDisplayed()

        // Wait for the current account cache binding before invoking a digest action.
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            app.host.isDigestSnapshotCurrent(app.host.cachedGroupNoticeDigest.value)
        }

        // Clear attachments filter, expand archived notice, and simulate body arrival.
        val _ = composeRule.onNodeWithTag("groups_digest_attachments_filter_chip").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("groups_digest_row_$archivedGiftId").performClick()
        composeRule.waitForIdle()

        // Marking read hides it when Unread filter is active.
        assertTrue(archivedGiftId in app.host.digestReadNoticeIds.value)
        val _ = composeRule.onNodeWithTag("groups_digest_unread_filter_chip").performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("groups_digest_row_$archivedGiftId").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("groups_digest_row_$liveNoticeId").assertIsDisplayed()

        // Clear unread filter, search by group name.
        val _ = composeRule.onNodeWithTag("groups_digest_unread_filter_chip").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("groups_digest_search_input").performTextInput("Fashion")
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("groups_digest_row_$archivedGiftId").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("groups_digest_row_$liveNoticeId").fetchSemanticsNodes().size)

        // Deliver the requested archived notice body and verify inline GroupNoticeCard renders with attachment actions.
        val _ = composeRule.onNodeWithTag("groups_digest_search_clear").performClick()
        composeRule.waitForIdle()
        setSessionFlow(
            app.host.session,
            "_groupNotices",
            app.host.session.groupNotices.value + GroupNotice(
                id = archivedGiftId,
                groupId = groupB,
                groupName = "Beta Fashion",
                senderName = "Bella Stylist",
                subject = "Monthly Group Gift",
                body = "Enjoy your summer jacket!",
                timestampMs = 1_700_000_300_000L,
                hasAttachment = true,
                attachmentAssetType = 6,
                attachmentName = "Summer Jacket",
                attachmentState = NoticeAttachmentState.AVAILABLE,
            ),
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("groups_digest_inline_body_$archivedGiftId").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notice_accept_attachment_$archivedGiftId").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("notice_decline_attachment_$archivedGiftId").performScrollTo().assertIsDisplayed()

        // A departed/muted group must disappear even if the old live notice and summary remain in memory.
        setSessionFlow(
            app.host.session,
            "_groups",
            listOf(
                GroupInfo(id = groupA, name = "Alpha Builders", acceptNotices = true),
                GroupInfo(id = groupB, name = "Beta Fashion", acceptNotices = false),
            ),
        )
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("groups_digest_row_$archivedGiftId").fetchSemanticsNodes().size)
        assertFalse(app.host.isDigestNoticeActionAllowed(groupB, archivedGiftId))

        // Disconnecting resets active sub-views; re-opening Notices must not publish stale rows.
        setSessionFlow(app.host.session, "_state", ConnectionState.DISCONNECTED)
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            app.host.subViews.activeSubView(ScreenSubViewRegistry.SCREEN_GROUPS) != "notices"
        }
        composeRule.waitForIdle()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "notices")
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("groups_digest_row_$archivedGiftId").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("groups_digest_row_$liveNoticeId").fetchSemanticsNodes().size)
        assertFalse(app.host.isDigestNoticeActionAllowed(groupA, liveNoticeId))
    }

    @Test
    fun digestBannerSummaryAndRefreshStatusRenderSingularAndPluralCounts() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val groupA = UUID.fromString("50000000-0000-0000-0000-000000000101")
        val groupB = UUID.fromString("50000000-0000-0000-0000-000000000102")
        val noticeA = UUID.fromString("50000000-0000-0000-0000-000000000111")
        val noticeB = UUID.fromString("50000000-0000-0000-0000-000000000112")

        configureConnectedSession(app.host.session)
        setSessionFlow(
            app.host.session,
            "_groups",
            listOf(GroupInfo(id = groupA, name = "Solo Builders", acceptNotices = true)),
        )
        setSessionFlow(
            app.host.session,
            "_groupNotices",
            listOf(
                GroupNotice(
                    id = noticeA,
                    groupId = groupA,
                    groupName = "Solo Builders",
                    senderName = "Alice Builder",
                    subject = "Single Notice",
                    body = "Just one notice.",
                    timestampMs = 1_700_000_400_000L,
                    hasAttachment = false,
                ),
            ),
        )
        setSessionFlow(app.host.session, "_groupNoticeSummaries", emptyMap<UUID, List<GroupNoticeSummary>>())
        setSessionFlow(
            app.host.session,
            "_groupNoticeDigestRefresh",
            GroupNoticeDigestRefreshState(
                isRefreshing = true,
                completedGroups = 1,
                totalGroups = 1,
                lastRefreshedAtMs = 1_700_000_500_000L,
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "groups")

        composeRule.setContent {
            GroupsScreen(host = app.host, showSubViewFilterBar = true)
        }
        composeRule.waitForIdle()

        // Singular banner summary when there is exactly 1 notice.
        val _ = composeRule.onNodeWithTag("groups_screen")
            .performScrollToNode(hasTestTag("groups_notices_digest_banner"))
        val _ = composeRule.onNodeWithTag("groups_notices_digest_banner")
            .assertIsDisplayed()
            .assertTextContains("1 notice · 1 unread · 0 with attachments", substring = true)

        // Plural banner summary when a second notice (with attachment) arrives.
        setSessionFlow(
            app.host.session,
            "_groups",
            listOf(
                GroupInfo(id = groupA, name = "Solo Builders", acceptNotices = true),
                GroupInfo(id = groupB, name = "Beta Fashion", acceptNotices = true),
            ),
        )
        setSessionFlow(
            app.host.session,
            "_groupNoticeSummaries",
            mapOf(
                groupB to listOf(
                    GroupNoticeSummary(
                        groupId = groupB,
                        noticeId = noticeB,
                        timestamp = 1_700_000_300L,
                        fromName = "Bella Stylist",
                        subject = "Second Notice",
                        hasAttachment = true,
                        assetType = 6,
                    ),
                ),
            ),
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("groups_notices_digest_banner")
            .assertTextContains("2 notices · 2 unread · 1 with attachments", substring = true)

        // Open Notices sub-view and verify singular refresh status ("1 of 1 group…").
        val _ = composeRule.onNodeWithTag("groups_open_notices_digest_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("groups_digest_status")
            .assertIsDisplayed()
            .assertTextContains("Refreshing 1 of 1 group…")

        // Verify plural refresh status ("1 of 2 groups…") when refreshing multiple groups.
        setSessionFlow(
            app.host.session,
            "_groupNoticeDigestRefresh",
            GroupNoticeDigestRefreshState(
                isRefreshing = true,
                completedGroups = 1,
                totalGroups = 2,
                lastRefreshedAtMs = 1_700_000_500_000L,
            ),
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("groups_digest_status")
            .assertIsDisplayed()
            .assertTextContains("Refreshing 1 of 2 groups…")
    }

    @Test
    fun digestRetryButtonExposesEntityQualifiedSemanticsWithBlankSubjectFallback() {
        val app = ApplicationProvider.getApplicationContext<TestFeatureSocialApp>()
        val groupA = UUID.fromString("50000000-0000-0000-0000-000000000201")
        val groupB = UUID.fromString("50000000-0000-0000-0000-000000000202")
        val namedNoticeId = UUID.fromString("50000000-0000-0000-0000-000000000211")
        val blankSubjectNoticeId = UUID.fromString("50000000-0000-0000-0000-000000000212")

        val residentField = app.host.javaClass.getDeclaredField("activeSessionResidentName")
        residentField.isAccessible = true
        residentField.set(app.host, "Digest Retry Tester")
        val gridField = app.host.javaClass.getDeclaredField("activeSessionGridKey")
        gridField.isAccessible = true
        gridField.set(app.host, "agni")
        configureConnectedSession(app.host.session)
        setSessionFlow(
            app.host.session,
            "_groupNoticeDigestRefresh",
            GroupNoticeDigestRefreshState(
                isRefreshing = false,
                completedGroups = 2,
                totalGroups = 2,
                lastRefreshedAtMs = 1_700_000_500_000L,
            ),
        )
        setSessionFlow(
            app.host.session,
            "_groups",
            listOf(
                GroupInfo(id = groupA, name = "Alpha Builders", acceptNotices = true),
                GroupInfo(id = groupB, name = "Beta Fashion", acceptNotices = true),
            ),
        )
        setSessionFlow(app.host.session, "_groupNotices", emptyList<GroupNotice>())
        setSessionFlow(
            app.host.session,
            "_groupNoticeSummaries",
            mapOf(
                groupA to listOf(
                    GroupNoticeSummary(
                        groupId = groupA,
                        noticeId = blankSubjectNoticeId,
                        timestamp = 1_700_000_300L,
                        fromName = "Alice Builder",
                        subject = "   ",
                        hasAttachment = false,
                        assetType = 0,
                    ),
                ),
                groupB to listOf(
                    GroupNoticeSummary(
                        groupId = groupB,
                        noticeId = namedNoticeId,
                        timestamp = 1_700_000_400L,
                        fromName = "Bella Stylist",
                        subject = "Monthly Group Gift",
                        hasAttachment = false,
                        assetType = 0,
                    ),
                ),
            ),
        )
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_GROUPS, "notices")

        composeRule.setContent {
            GroupsScreen(host = app.host, showSubViewFilterBar = true)
        }
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            app.host.isDigestSnapshotCurrent(app.host.cachedGroupNoticeDigest.value)
        }

        val retryLabel = app.getString(ViewerResourceBridge.stringResByName("action_retry", "Retry"))

        // 1. Notice with non-blank subject: Retry, Monthly Group Gift
        val _ = composeRule.onNodeWithTag("groups_digest_row_$namedNoticeId").performClick()
        composeRule.mainClock.advanceTimeBy(GROUP_INLINE_LOAD_TIMEOUT_MS + 1_000L)
        composeRule.waitForIdle()

        val namedRetryNode = composeRule.onNodeWithTag("groups_digest_retry_$namedNoticeId")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val expectedNamedCd = AccessibleControlsDefaults.formatEntityActionLabel(
            action = retryLabel,
            entity = "Monthly Group Gift",
            fallbackEntity = "Beta Fashion",
        )
        assertEquals(listOf(expectedNamedCd), namedRetryNode.config.getOrNull(SemanticsProperties.ContentDescription))
        assertTrue(expectedNamedCd.startsWith(retryLabel))
        assertEquals(Role.Button, namedRetryNode.config.getOrNull(SemanticsProperties.Role))
        assertTrue(
            "Retry button should not duplicate child text in semantics",
            namedRetryNode.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty(),
        )

        // 2. Notice with blank subject: falls back to group name (Retry, Alpha Builders)
        val _ = composeRule.onNodeWithTag("groups_digest_row_$blankSubjectNoticeId").performClick()
        composeRule.mainClock.advanceTimeBy(GROUP_INLINE_LOAD_TIMEOUT_MS + 1_000L)
        composeRule.waitForIdle()

        val fallbackRetryNode = composeRule.onNodeWithTag("groups_digest_retry_$blankSubjectNoticeId")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val expectedFallbackCd = AccessibleControlsDefaults.formatEntityActionLabel(
            action = retryLabel,
            entity = "   ",
            fallbackEntity = "Alpha Builders",
        )
        assertEquals(listOf(expectedFallbackCd), fallbackRetryNode.config.getOrNull(SemanticsProperties.ContentDescription))
        assertTrue(expectedFallbackCd.startsWith(retryLabel))
        assertEquals(Role.Button, fallbackRetryNode.config.getOrNull(SemanticsProperties.Role))
        assertTrue(
            "Fallback retry button should not duplicate child text in semantics",
            fallbackRetryNode.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty(),
        )
    }
}
