package app.linkpoint.viewer.groups

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.viewer.data.GroupNoticeComposerStore
import app.linkpoint.viewer.data.ScheduledGroupNotice
import app.linkpoint.viewer.data.ScheduledNoticeStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class ScheduledGroupNoticeCoordinatorRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var store: GroupNoticeComposerStore

    private val accountScope = "officer-scope"
    private val groupId = UUID.fromString("aaaaaaaa-1111-2222-3333-bbbbbbbbbbbb")

    private class FakeSessionAdapter(
        override val accountScope: String,
        override var isConnected: Boolean = true,
        override var rlvaBlocksShare: Boolean = false,
        private val items: Map<UUID, InventoryItem> = emptyMap(),
    ) : ScheduledNoticeSessionAdapter {
        val sentNotices = mutableListOf<Triple<UUID, String, InventoryItem?>>()

        override fun findInventoryItem(itemId: UUID): InventoryItem? = items[itemId]

        override fun sendGroupNotice(
            groupId: UUID,
            subject: String,
            body: String,
            attachment: InventoryItem?,
        ) {
            sentNotices += Triple(groupId, subject, attachment)
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        store = GroupNoticeComposerStore(tempFolder.newFolder("sched_notice_store"))
        ScheduledGroupNoticeCoordinator.resetForTesting(storeOverride = store)
        ScheduledGroupNoticeCoordinator.workEnqueuer = { _, _, _ -> }
        ScheduledGroupNoticeCoordinator.workCanceller = { _, _ -> }
    }

    @After
    fun tearDown() {
        ScheduledGroupNoticeCoordinator.resetForTesting()
    }

    @Test
    fun offlineDueNoticeTransitionsToDueOfflineAndPostsReminderNotification() {
        val postedNotifications = mutableListOf<ScheduledGroupNotice>()
        ScheduledGroupNoticeCoordinator.notificationPoster = { _, notice ->
            postedNotifications += notice
            true
        }
        // Offline: no active connected session.
        ScheduledGroupNoticeCoordinator.activeSessionProvider = { null }

        val scheduled = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = accountScope,
            groupId = groupId,
            groupName = "Builders Guild",
            subject = "Meeting in 10m",
            body = "Meet at the sandbox.",
            attachmentItemId = null,
            attachmentName = null,
            scheduledAtMs = 5_000L,
            nowMs = 1_000L,
        )

        val report = ScheduledGroupNoticeCoordinator.processDueNotices(
            context = context,
            nowMs = 6_000L,
        )
        assertEquals(0, report.sentCount)
        assertEquals(1, report.queuedOfflineCount)
        assertEquals(1, postedNotifications.size)
        assertEquals(scheduled.id, postedNotifications.first().id)

        val updated = store.loadScheduledNotices(accountScope, groupId).single()
        assertEquals(ScheduledNoticeStatus.DUE_OFFLINE, updated.status)

        // When reconnected, one-tap sendScheduledNoticeNow dispatches it cleanly.
        val fakeSession = FakeSessionAdapter(accountScope = accountScope, isConnected = true)
        ScheduledGroupNoticeCoordinator.activeSessionProvider = { fakeSession }
        val sendResult = ScheduledGroupNoticeCoordinator.sendScheduledNoticeNow(
            context = context,
            notice = updated,
            session = fakeSession,
            nowMs = 7_000L,
        )
        assertTrue(sendResult.isSuccess)
        assertEquals(1, fakeSession.sentNotices.size)
        assertEquals("Meeting in 10m", fakeSession.sentNotices.single().second)
        assertEquals(ScheduledNoticeStatus.SENT, store.loadScheduledNotices(accountScope, groupId).single().status)
    }

    @Test
    fun connectedDueNoticeDispatchesAutomatically() {
        val fakeSession = FakeSessionAdapter(accountScope = accountScope, isConnected = true)
        ScheduledGroupNoticeCoordinator.activeSessionProvider = { fakeSession }

        val _ = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = accountScope,
            groupId = groupId,
            groupName = "Builders Guild",
            subject = "Patch Notes",
            body = "Updated scripts deployed.",
            attachmentItemId = null,
            attachmentName = null,
            scheduledAtMs = 5_000L,
            nowMs = 1_000L,
        )

        val report = ScheduledGroupNoticeCoordinator.processDueNotices(
            context = context,
            nowMs = 6_000L,
        )
        assertEquals(1, report.sentCount)
        assertEquals(0, report.queuedOfflineCount)
        assertEquals(1, fakeSession.sentNotices.size)
        assertEquals(ScheduledNoticeStatus.SENT, store.loadScheduledNotices(accountScope, groupId).single().status)
    }

    @Test
    fun rlvaShareRestrictionAndMissingCopyTransferBlockAttachmentDispatch() {
        val noCopyItemId = UUID.randomUUID()
        val noCopyItem = InventoryItem(
            id = noCopyItemId,
            parentId = UUID.randomUUID(),
            name = "No-Copy Object",
            assetType = 6,
            invType = 6,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_TRANSFER, // Missing COPY!
        )
        val validItemId = UUID.randomUUID()
        val validItem = InventoryItem(
            id = validItemId,
            parentId = UUID.randomUUID(),
            name = "Flyer Notecard",
            assetType = 7,
            invType = 7,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
        )
        val fakeSession = FakeSessionAdapter(
            accountScope = accountScope,
            isConnected = true,
            rlvaBlocksShare = true,
            items = mapOf(noCopyItemId to noCopyItem, validItemId to validItem),
        )
        ScheduledGroupNoticeCoordinator.activeSessionProvider = { fakeSession }

        val rlvaBlocked = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = accountScope,
            groupId = groupId,
            groupName = "Builders Guild",
            subject = "With Flyer",
            body = "Attached flyer",
            attachmentItemId = validItemId.toString(),
            attachmentName = validItem.name,
            scheduledAtMs = 5_000L,
            nowMs = 1_000L,
        )
        val rlvaReport = ScheduledGroupNoticeCoordinator.processDueNotices(
            context = context,
            nowMs = 6_000L,
        )
        assertEquals(1, rlvaReport.failedCount)
        assertTrue(fakeSession.sentNotices.isEmpty())
        val rlvaStored = store.loadScheduledNotices(accountScope, groupId).first { it.id == rlvaBlocked.id }
        assertEquals(ScheduledNoticeStatus.FAILED, rlvaStored.status)
        assertNotNull(rlvaStored.lastError)

        // Allow RLVa share, but verify non-Copy/Transfer attachment is rejected.
        fakeSession.rlvaBlocksShare = false
        val _ = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = accountScope,
            groupId = groupId,
            groupName = "Builders Guild",
            subject = "No Copy Item",
            body = "Cannot attach",
            attachmentItemId = noCopyItemId.toString(),
            attachmentName = noCopyItem.name,
            scheduledAtMs = 5_000L,
            nowMs = 1_000L,
        )
        val permReport = ScheduledGroupNoticeCoordinator.processDueNotices(
            context = context,
            nowMs = 6_000L,
        )
        assertEquals(1, permReport.failedCount)
        assertTrue(fakeSession.sentNotices.isEmpty())
    }
}
