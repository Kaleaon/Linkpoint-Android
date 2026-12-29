package app.linkpoint.viewer.groups

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.GroupNoticeComposerStore
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.ScheduledGroupNotice
import app.linkpoint.viewer.data.ScheduledNoticeStatus
import app.linkpoint.viewer.data.SecretStore
import app.linkpoint.viewer.data.addCustomGrid
import app.linkpoint.viewer.data.loadCustomGrids
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
class ScheduledGroupNoticeCoordinatorRobolectricTest {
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

    @Test
    fun defaultAccountScopeNoticeNeverAutoDispatchesOnLiveSession() {
        val postedNotifications = mutableListOf<ScheduledGroupNotice>()
        ScheduledGroupNoticeCoordinator.notificationPoster = { _, notice ->
            postedNotifications += notice
            true
        }
        val liveSession = FakeSessionAdapter(
            accountScope = "agni_${"a".repeat(64)}",
            isConnected = true,
        )
        ScheduledGroupNoticeCoordinator.activeSessionProvider = { liveSession }

        val scheduled = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = GroupNoticeComposerStore.DEFAULT_ACCOUNT_SCOPE,
            groupId = groupId,
            groupName = "Builders Guild",
            subject = "Legacy Unscoped Notice",
            body = "Must not auto-dispatch on any live grid",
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
        assertTrue(liveSession.sentNotices.isEmpty())
        assertEquals(1, postedNotifications.size)
        assertEquals(scheduled.id, postedNotifications.single().id)
        assertEquals(
            ScheduledNoticeStatus.DUE_OFFLINE,
            store.loadScheduledNotices(GroupNoticeComposerStore.DEFAULT_ACCOUNT_SCOPE, groupId).single().status,
        )
    }

    @Test
    fun blankOrDefaultActiveSessionScopeRejectsAutoDispatch() {
        val noticeScope = "agni_${"b".repeat(64)}"
        val _ = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = noticeScope,
            groupId = groupId,
            groupName = "Builders Guild",
            subject = "Scoped Notice",
            body = "Requires matching non-default live scope",
            attachmentItemId = null,
            attachmentName = null,
            scheduledAtMs = 5_000L,
            nowMs = 1_000L,
        )
        ScheduledGroupNoticeCoordinator.notificationPoster = { _, _ -> true }

        val blankSession = FakeSessionAdapter(accountScope = "   ", isConnected = true)
        val blankReport = ScheduledGroupNoticeCoordinator.processDueNotices(
            context = context,
            nowMs = 6_000L,
            sessionOverride = blankSession,
        )
        assertEquals(0, blankReport.sentCount)
        assertEquals(1, blankReport.queuedOfflineCount)
        assertTrue(blankSession.sentNotices.isEmpty())
        assertEquals(
            ScheduledNoticeStatus.DUE_OFFLINE,
            store.loadScheduledNotices(noticeScope, groupId).single().status,
        )
    }

    @Test
    fun dynamicAdapterTracksLiveAccountSwitchAndUnregisterActiveHostClearsProvider() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val prefsName = "sched_coord_dynamic_${UUID.randomUUID()}"
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val secrets = SecretStore(sp, alias = "test_$prefsName") { key }
        val prefs = Prefs(sp = sp, deviceTierDefaults = DeviceTierDefaults.STANDARD, secrets = secrets)
        val customGrid = Grid(
            key = "grid_b_switch_test",
            label = "Grid B Switch Test",
            loginUrl = "https://grid-b-switch.example.org/login/",
        )
        val _ = prefs.addCustomGrid(customGrid)
        val host = ViewerHost(app = app, prefs = prefs)
        val otherHost = ViewerHost(app = app, prefs = prefs)
        try {
            host.customGrids.value = prefs.loadCustomGrids()
            prefs.gridKey = Grid.AGNI.key
            prefs.rememberedName = "Alice Agni"
            val scopeA = host.activeAccountKey()

            // Without storeOverride, coordinator reuses the registered ViewerHost's store instance.
            ScheduledGroupNoticeCoordinator.resetForTesting()
            ScheduledGroupNoticeCoordinator.workEnqueuer = { _, _, _ -> }
            ScheduledGroupNoticeCoordinator.workCanceller = { _, _ -> }
            ScheduledGroupNoticeCoordinator.notificationPoster = { _, _ -> true }
            ScheduledGroupNoticeCoordinator.registerActiveHost(host)
            assertSame(host.groupNoticeComposerStore, ScheduledGroupNoticeCoordinator.store(app))

            val adapter = ViewerHostScheduledNoticeAdapter(host)
            assertEquals(scopeA, adapter.accountScope)

            val _ = ScheduledGroupNoticeCoordinator.scheduleNotice(
                context = app,
                accountScope = scopeA,
                groupId = groupId,
                groupName = "Agni Guild",
                subject = "Grid A Notice",
                body = "Must not send on Grid B",
                attachmentItemId = null,
                attachmentName = null,
                scheduledAtMs = 5_000L,
                nowMs = 1_000L,
            )

            // Switch host to Grid B / Account B without re-registering host.
            prefs.gridKey = customGrid.key
            prefs.rememberedName = "Bob GridB"
            val scopeB = host.activeAccountKey()
            assertTrue("Expected live scope to change after grid/account switch", scopeA != scopeB)
            assertEquals(scopeB, adapter.accountScope)

            // Even with a connected session adapter for scopeB, scopeA's notice transitions to DUE_OFFLINE.
            val connectedGridBSession = FakeSessionAdapter(accountScope = adapter.accountScope, isConnected = true)
            val report = ScheduledGroupNoticeCoordinator.processDueNotices(
                context = app,
                nowMs = 6_000L,
                sessionOverride = connectedGridBSession,
            )
            assertEquals(0, report.sentCount)
            assertEquals(1, report.queuedOfflineCount)
            assertTrue(connectedGridBSession.sentNotices.isEmpty())
            assertEquals(
                ScheduledNoticeStatus.DUE_OFFLINE,
                host.groupNoticeComposerStore.loadScheduledNotices(scopeA, groupId).single().status,
            )

            // Unregistering a different host leaves the active provider intact.
            assertNotNull(ScheduledGroupNoticeCoordinator.activeSessionProvider)
            ScheduledGroupNoticeCoordinator.unregisterActiveHost(otherHost)
            assertNotNull(ScheduledGroupNoticeCoordinator.activeSessionProvider)

            // Unregistering the registered host clears activeSessionProvider on logout.
            ScheduledGroupNoticeCoordinator.unregisterActiveHost(host)
            assertNull(ScheduledGroupNoticeCoordinator.activeSessionProvider)
        } finally {
            val _ = host.groupNoticeComposerStore.clearAllGrids()
            otherHost.close()
            host.close()
        }
    }
}
