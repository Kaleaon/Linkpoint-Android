package app.linkpoint.viewer.groups

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.BackgroundNotificationChannel
import app.linkpoint.viewer.MainActivity
import app.linkpoint.viewer.NotificationDeepLink
import app.linkpoint.viewer.NotificationDestination
import app.linkpoint.viewer.R
import app.linkpoint.viewer.RetiredNotificationChannelCleanupQueue
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.GroupNoticeComposerStore
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.ScheduledGroupNotice
import app.linkpoint.viewer.data.ScheduledNoticeFailureCode
import app.linkpoint.viewer.data.ScheduledNoticeStatus
import app.linkpoint.viewer.data.SecretStore
import app.linkpoint.viewer.data.addCustomGrid
import app.linkpoint.viewer.data.dndOverrideLostChannelIds
import app.linkpoint.viewer.data.loadCustomGrids
import app.linkpoint.viewer.data.notificationChannelRevision
import app.linkpoint.viewer.data.notifyScheduledGroupNotices
import app.linkpoint.viewer.data.pendingNotificationChannelRestoreReconcile
import app.linkpoint.viewer.data.setDndOverrideLostChannelIds
import app.linkpoint.viewer.data.setNotificationChannelRevision
import app.linkpoint.viewer.data.setNotificationToneUri
import app.linkpoint.viewer.data.setRetiredNotificationChannelIds
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.locale.AppLocaleController
import app.linkpoint.viewer.ui.consumeGroupNoticesNavigation
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import java.util.UUID
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
class ScheduledGroupNoticeCoordinatorRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var app: TestLinkpointApp
    private lateinit var context: Context
    private lateinit var store: GroupNoticeComposerStore

    private val accountScope = "officer-scope"
    private val groupId = UUID.fromString("aaaaaaaa-1111-2222-3333-bbbbbbbbbbbb")

    private class FakeSessionAdapter(
        override val accountScope: String,
        override var isConnected: Boolean = true,
        override var rlvaBlocksShare: Boolean = false,
        private val items: Map<UUID, InventoryItem> = emptyMap(),
        override val inventoryState: InventoryState = InventoryState(),
    ) : ScheduledNoticeSessionAdapter {
        val sentNotices = mutableListOf<Triple<UUID, String, InventoryItem?>>()

        override fun findInventoryItem(itemId: UUID): InventoryItem? = items[itemId] ?: inventoryState.findItem(itemId)

        override fun sendGroupNotice(
            groupId: UUID,
            subject: String,
            body: String,
            attachment: InventoryItem?,
        ) {
            sentNotices += Triple(groupId, subject, attachment)
        }
    }

    private fun setSessionConnectionState(host: ViewerHost, state: ConnectionState) {
        val field = ViewerSession::class.java.getDeclaredField("_state")
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        val stateFlow = field.get(host.session) as MutableStateFlow<ConnectionState>
        stateFlow.value = state
    }

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        context = app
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
        assertEquals(ScheduledNoticeFailureCode.RLVA_RESTRICTED, rlvaStored.lastErrorCode)
        assertNotNull(rlvaStored.lastError)

        // Allow RLVa share, but verify non-Copy/Transfer attachment is rejected.
        fakeSession.rlvaBlocksShare = false
        val noCopyNotice = ScheduledGroupNoticeCoordinator.scheduleNotice(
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
        val noCopyStored = store.loadScheduledNotices(accountScope, groupId).first { it.id == noCopyNotice.id }
        assertEquals(ScheduledNoticeStatus.FAILED, noCopyStored.status)
        assertEquals(ScheduledNoticeFailureCode.ATTACHMENT_MISSING_COPY_OR_TRANSFER, noCopyStored.lastErrorCode)
    }

    @Test
    fun libraryTrashAndCurrentOutfitAttachmentsFailScheduledDispatch() {
        val rootFolderId = UUID.randomUUID()
        val regularFolderId = UUID.randomUUID()
        val libraryRootId = UUID.randomUUID()
        val trashFolderId = UUID.randomUUID()
        val currentOutfitFolderId = UUID.randomUUID()

        fun fullPermItem(parentId: UUID, name: String) = InventoryItem(
            id = UUID.randomUUID(),
            parentId = parentId,
            name = name,
            assetType = 7,
            invType = 7,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
        )

        val libraryItem = fullPermItem(libraryRootId, "Library Flyer")
        val trashItem = fullPermItem(trashFolderId, "Trashed Flyer")
        val currentOutfitItem = fullPermItem(currentOutfitFolderId, "Outfit Flyer")
        val regularItem = fullPermItem(regularFolderId, "Regular Flyer")

        val inventoryState = InventoryState(
            rootId = rootFolderId,
            libraryRootId = libraryRootId,
            folders = mapOf(
                rootFolderId to InventoryFolder(rootFolderId, null, "My Inventory", 8, 1),
                regularFolderId to InventoryFolder(regularFolderId, rootFolderId, "Notecards", 7, 1),
                libraryRootId to InventoryFolder(libraryRootId, null, "Library", 8, 1),
                trashFolderId to InventoryFolder(trashFolderId, rootFolderId, "Trash", 14, 1),
                currentOutfitFolderId to InventoryFolder(currentOutfitFolderId, rootFolderId, "Current Outfit", 46, 1),
            ),
            items = mapOf(
                regularFolderId to listOf(regularItem),
                libraryRootId to listOf(libraryItem),
                trashFolderId to listOf(trashItem),
                currentOutfitFolderId to listOf(currentOutfitItem),
            ),
        )
        val fakeSession = FakeSessionAdapter(
            accountScope = accountScope,
            isConnected = true,
            rlvaBlocksShare = false,
            inventoryState = inventoryState,
        )
        ScheduledGroupNoticeCoordinator.activeSessionProvider = { fakeSession }

        val libraryNotice = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = accountScope,
            groupId = groupId,
            groupName = "Builders Guild",
            subject = "Library Attachment",
            body = "Should fail",
            attachmentItemId = libraryItem.id.toString(),
            attachmentName = libraryItem.name,
            scheduledAtMs = 5_000L,
            nowMs = 1_000L,
        )
        val trashNotice = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = accountScope,
            groupId = groupId,
            groupName = "Builders Guild",
            subject = "Trash Attachment",
            body = "Should fail",
            attachmentItemId = trashItem.id.toString(),
            attachmentName = trashItem.name,
            scheduledAtMs = 5_000L,
            nowMs = 1_000L,
        )
        val currentOutfitNotice = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = accountScope,
            groupId = groupId,
            groupName = "Builders Guild",
            subject = "Current Outfit Attachment",
            body = "Should fail",
            attachmentItemId = currentOutfitItem.id.toString(),
            attachmentName = currentOutfitItem.name,
            scheduledAtMs = 5_000L,
            nowMs = 1_000L,
        )
        val validNotice = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = accountScope,
            groupId = groupId,
            groupName = "Builders Guild",
            subject = "Valid Attachment",
            body = "Should send",
            attachmentItemId = regularItem.id.toString(),
            attachmentName = regularItem.name,
            scheduledAtMs = 5_000L,
            nowMs = 1_000L,
        )

        val report = ScheduledGroupNoticeCoordinator.processDueNotices(
            context = context,
            nowMs = 6_000L,
        )
        assertEquals(1, report.sentCount)
        assertEquals(3, report.failedCount)
        assertEquals(0, report.queuedOfflineCount)
        assertEquals(1, fakeSession.sentNotices.size)
        assertEquals(regularItem.id, fakeSession.sentNotices.single().third?.id)

        val storedById = store.loadScheduledNotices(accountScope, groupId).associateBy { it.id }
        val storedLibrary = storedById.getValue(libraryNotice.id)
        assertEquals(ScheduledNoticeStatus.FAILED, storedLibrary.status)
        assertEquals(ScheduledNoticeFailureCode.ATTACHMENT_LIBRARY_ITEM, storedLibrary.lastErrorCode)
        assertTrue(storedLibrary.lastError.orEmpty().contains("Library"))

        val storedTrash = storedById.getValue(trashNotice.id)
        assertEquals(ScheduledNoticeStatus.FAILED, storedTrash.status)
        assertEquals(ScheduledNoticeFailureCode.ATTACHMENT_TRASH_ITEM, storedTrash.lastErrorCode)
        assertTrue(storedTrash.lastError.orEmpty().contains("Trash"))

        val storedCurrentOutfit = storedById.getValue(currentOutfitNotice.id)
        assertEquals(ScheduledNoticeStatus.FAILED, storedCurrentOutfit.status)
        assertEquals(ScheduledNoticeFailureCode.ATTACHMENT_CURRENT_OUTFIT_ITEM, storedCurrentOutfit.lastErrorCode)
        assertTrue(storedCurrentOutfit.lastError.orEmpty().contains("Current Outfit"))

        val storedValid = storedById.getValue(validNotice.id)
        assertEquals(ScheduledNoticeStatus.SENT, storedValid.status)
        assertNull(storedValid.lastError)
        assertNull(storedValid.lastErrorCode)
    }

    @Test
    fun dispatchWithSessionPersistsTypedFailureCodesForInvalidGroupInvalidAttachmentMissingAttachmentLinkAndSendFailure() {
        val rootFolderId = UUID.randomUUID()
        val regularFolderId = UUID.randomUUID()
        val linkItem = InventoryItem(
            id = UUID.randomUUID(),
            parentId = regularFolderId,
            name = "Linked Flyer",
            assetType = 24,
            invType = 7,
            description = "",
            assetId = UUID.randomUUID(),
            ownerMask = InventoryPermissions.PERM_COPY or InventoryPermissions.PERM_TRANSFER,
        )
        val inventoryState = InventoryState(
            rootId = rootFolderId,
            folders = mapOf(
                rootFolderId to InventoryFolder(rootFolderId, null, "My Inventory", 8, 1),
                regularFolderId to InventoryFolder(regularFolderId, rootFolderId, "Notecards", 7, 1),
            ),
            items = mapOf(regularFolderId to listOf(linkItem)),
        )
        val throwingSession = object : ScheduledNoticeSessionAdapter {
            override val accountScope: String = this@ScheduledGroupNoticeCoordinatorRobolectricTest.accountScope
            override val isConnected: Boolean = true
            override val rlvaBlocksShare: Boolean = false
            override val inventoryState: InventoryState = inventoryState

            override fun findInventoryItem(itemId: UUID): InventoryItem? = inventoryState.findItem(itemId)

            override fun sendGroupNotice(
                groupId: UUID,
                subject: String,
                body: String,
                attachment: InventoryItem?,
            ): Unit = throw IllegalStateException("Simulated transport failure")
        }
        ScheduledGroupNoticeCoordinator.activeSessionProvider = { throwingSession }

        val invalidGroupNotice = ScheduledGroupNotice(
            id = "fail-invalid-group",
            accountScope = accountScope,
            groupId = "not-a-uuid",
            groupName = "Broken Group",
            subject = "Invalid Group",
            body = "Body",
            scheduledAtMs = 5_000L,
            createdAtMs = 1_000L,
            status = ScheduledNoticeStatus.PENDING,
        )
        val _ = store.scheduleNotice(invalidGroupNotice)
        val invalidAttachmentNotice = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = accountScope,
            groupId = groupId,
            groupName = "Builders Guild",
            subject = "Invalid Attachment",
            body = "Body",
            attachmentItemId = "not-a-uuid",
            attachmentName = "Broken",
            scheduledAtMs = 5_000L,
            nowMs = 1_000L,
        )
        val missingAttachmentNotice = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = accountScope,
            groupId = groupId,
            groupName = "Builders Guild",
            subject = "Missing Attachment",
            body = "Body",
            attachmentItemId = UUID.randomUUID().toString(),
            attachmentName = "Deleted",
            scheduledAtMs = 5_000L,
            nowMs = 1_000L,
        )
        val linkAttachmentNotice = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = accountScope,
            groupId = groupId,
            groupName = "Builders Guild",
            subject = "Link Attachment",
            body = "Body",
            attachmentItemId = linkItem.id.toString(),
            attachmentName = linkItem.name,
            scheduledAtMs = 5_000L,
            nowMs = 1_000L,
        )
        val sendFailureNotice = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = accountScope,
            groupId = groupId,
            groupName = "Builders Guild",
            subject = "Send Failure",
            body = "Body",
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
        assertEquals(5, report.failedCount)

        val allById = store.loadAllScheduledNotices().associateBy { it.id }
        assertEquals(ScheduledNoticeFailureCode.INVALID_GROUP_ID, allById.getValue(invalidGroupNotice.id).lastErrorCode)
        assertEquals(ScheduledNoticeFailureCode.INVALID_ATTACHMENT_ID, allById.getValue(invalidAttachmentNotice.id).lastErrorCode)
        assertEquals(ScheduledNoticeFailureCode.ATTACHMENT_NOT_FOUND, allById.getValue(missingAttachmentNotice.id).lastErrorCode)
        assertEquals(ScheduledNoticeFailureCode.ATTACHMENT_LINK_ITEM, allById.getValue(linkAttachmentNotice.id).lastErrorCode)
        assertEquals(ScheduledNoticeFailureCode.SEND_FAILED, allById.getValue(sendFailureNotice.id).lastErrorCode)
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

    @Test
    fun processDueNoticesDispatchesViaViewerHostBridgeWithoutRegisterActiveHost() {
        val host = app.host
        host.prefs.gridKey = "agni"
        host.prefs.rememberedName = "Alice Resident"
        setSessionConnectionState(host, ConnectionState.CONNECTED)

        val liveScope = ScheduledGroupNoticeCoordinator.resolveAccountScope(host)
        val sent = mutableListOf<Triple<UUID, String, String>>()
        // LinkpointApp.ensureHostInitialized registers the host automatically; clear it explicitly
        // to verify ViewerHostBridge.hostOrNull still resolves the live host dynamically as a fallback.
        ScheduledGroupNoticeCoordinator.clearActiveHost()
        assertNull(ScheduledGroupNoticeCoordinator.activeSessionProvider)
        ScheduledGroupNoticeCoordinator.hostAdapterFactory = { resolvedHost ->
            val delegate = ViewerHostScheduledNoticeAdapter(resolvedHost)
            object : ScheduledNoticeSessionAdapter by delegate {
                override fun sendGroupNotice(
                    groupId: UUID,
                    subject: String,
                    body: String,
                    attachment: InventoryItem?,
                ) {
                    sent += Triple(groupId, subject, body)
                }
            }
        }

        val baseNowMs = System.currentTimeMillis() + 60_000L
        val _ = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = liveScope,
            groupId = groupId,
            groupName = "Builders Guild",
            subject = "Background Dispatch",
            body = "Sent without opening GroupDetailView",
            attachmentItemId = null,
            attachmentName = null,
            scheduledAtMs = baseNowMs + 5_000L,
            nowMs = baseNowMs,
        )

        val report = ScheduledGroupNoticeCoordinator.processDueNotices(
            context = context,
            nowMs = baseNowMs + 10_000L,
        )
        assertEquals(1, report.sentCount)
        assertEquals(0, report.queuedOfflineCount)
        assertEquals(0, report.failedCount)
        assertEquals(1, sent.size)
        assertEquals(groupId, sent.single().first)
        assertEquals("Background Dispatch", sent.single().second)
        assertEquals(ScheduledNoticeStatus.SENT, store.loadScheduledNotices(liveScope, groupId).single().status)
    }

    @Test
    fun ensureHostInitializedRegistersViewerHostAutomaticallyWithoutUiComposition() {
        assertNull(ScheduledGroupNoticeCoordinator.activeSessionProvider)
        val host = app.host
        assertNotNull(
            "LinkpointApp.ensureHostInitialized must register ViewerHost with ScheduledGroupNoticeCoordinator",
            ScheduledGroupNoticeCoordinator.activeSessionProvider,
        )
        host.prefs.gridKey = "agni"
        host.prefs.rememberedName = "Alice Resident"
        setSessionConnectionState(host, ConnectionState.CONNECTED)
        val scope = ScheduledGroupNoticeCoordinator.resolveAccountScope(host)
        val provider = ScheduledGroupNoticeCoordinator.activeSessionProvider
        assertEquals(scope, provider?.invoke()?.accountScope)
    }

    @Test
    fun cancelAndDeleteNoticeAndSendNowInvokeWorkCancellation() {
        val cancelledIds = mutableListOf<String>()
        ScheduledGroupNoticeCoordinator.workCanceller = { _, noticeId ->
            cancelledIds += noticeId
        }
        val noticeToDelete = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = accountScope,
            groupId = groupId,
            groupName = "Builders Guild",
            subject = "Delete Me",
            body = "Body",
            attachmentItemId = null,
            attachmentName = null,
            scheduledAtMs = 5_000L,
            nowMs = 1_000L,
        )
        assertTrue(ScheduledGroupNoticeCoordinator.cancelAndDeleteNotice(context, accountScope, noticeToDelete.id))
        assertEquals(listOf(noticeToDelete.id), cancelledIds)

        val noticeToSendNow = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = accountScope,
            groupId = groupId,
            groupName = "Builders Guild",
            subject = "Send Now",
            body = "Body",
            attachmentItemId = null,
            attachmentName = null,
            scheduledAtMs = 9_000L,
            nowMs = 1_000L,
        )
        val fakeSession = FakeSessionAdapter(accountScope = accountScope, isConnected = true)
        val result = ScheduledGroupNoticeCoordinator.sendScheduledNoticeNow(
            context = context,
            notice = noticeToSendNow,
            session = fakeSession,
            nowMs = 2_000L,
        )
        assertTrue(result.isSuccess)
        assertEquals(listOf(noticeToDelete.id, noticeToSendNow.id), cancelledIds)
    }

    @Test
    fun offlineReminderNotificationUsesDedicatedChannelAndGuardsSecurityException() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val scheduled = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = accountScope,
            groupId = groupId,
            groupName = "Builders Guild",
            subject = "Channel Check",
            body = "Verify dedicated channel",
            attachmentItemId = null,
            attachmentName = null,
            scheduledAtMs = 5_000L,
            nowMs = 1_000L,
        )

        val report = ScheduledGroupNoticeCoordinator.processDueNotices(
            context = context,
            nowMs = 6_000L,
        )
        assertEquals(1, report.queuedOfflineCount)

        val nm = context.getSystemService(NotificationManager::class.java)
        val posted = Shadows.shadowOf(nm).allNotifications.single()
        val expectedBaseId = BackgroundNotificationChannel.SCHEDULED_GROUP_NOTICES.channelId
        assertTrue(
            "Expected dedicated scheduled_group_notices channel, got ${posted.channelId}",
            posted.channelId == expectedBaseId || posted.channelId.startsWith("${expectedBaseId}_v"),
        )
        assertNotNull(nm.getNotificationChannel(posted.channelId))

        // SecurityException from nm.notify() must be caught and return false without throwing.
        ScheduledGroupNoticeCoordinator.notifyInvokerForTest = { _, _, _ ->
            throw SecurityException("POST_NOTIFICATIONS revoked mid-call")
        }
        assertFalse(ScheduledGroupNoticeCoordinator.postOfflineReminderNotification(context, scheduled))
    }

    @Test
    fun mainActivityHandleIncomingIntentRoutesScheduledNoticeExtrasToGroupNoticesAndClearsExtras() {
        val host = app.host
        val activity = Robolectric.buildActivity(MainActivity::class.java).get()
        val notice = ScheduledGroupNotice(
            id = "notice-deeplink-1",
            accountScope = accountScope,
            groupId = groupId.toString(),
            groupName = "Builders Guild",
            subject = "Meeting in 10m",
            body = "Meet at sandbox",
            attachmentItemId = null,
            attachmentName = null,
            scheduledAtMs = 5_000L,
            status = ScheduledNoticeStatus.DUE_OFFLINE,
            lastError = null,
            createdAtMs = 1_000L,
            sentAtMs = null,
        )
        val reminderIntent = ScheduledGroupNoticeCoordinator.buildOfflineReminderLaunchIntent(
            context = context,
            notice = notice,
            shouldRedact = false,
        )

        activity.handleIncomingIntent(host, reminderIntent)

        val pending = host.pendingGroupNoticesNavigation.value
        assertNotNull("Expected pendingGroupNoticesNavigation to be queued", pending)
        assertEquals(groupId, pending!!.second)
        assertEquals("MORE", host.pendingTabNavigation.value?.second)
        assertEquals("GROUPS", host.pendingMoreNavigation.value?.second)
        assertFalse(reminderIntent.hasExtra(ScheduledGroupNoticeCoordinator.EXTRA_SCHEDULED_NOTICE_GROUP_ID))
        assertFalse(reminderIntent.hasExtra(ScheduledGroupNoticeCoordinator.EXTRA_SCHEDULED_NOTICE_ID))

        // Consuming the queued navigation clears pendingGroupNoticesNavigation.
        host.consumeGroupNoticesNavigation(pending.first)
        assertNull(host.pendingGroupNoticesNavigation.value)

        // Legacy/warm intent carrying only EXTRA_SCHEDULED_NOTICE_* extras also routes and clears both extras.
        val warmGroupId = UUID.fromString("fedcba98-1111-2222-3333-444444444444")
        val warmIntent = Intent(context, MainActivity::class.java).apply {
            putExtra(ScheduledGroupNoticeCoordinator.EXTRA_SCHEDULED_NOTICE_GROUP_ID, warmGroupId.toString())
            putExtra(ScheduledGroupNoticeCoordinator.EXTRA_SCHEDULED_NOTICE_ID, "notice-warm-2")
        }
        activity.handleIncomingIntent(host, warmIntent)

        assertEquals(warmGroupId, host.pendingGroupNoticesNavigation.value?.second)
        assertEquals("MORE", host.pendingTabNavigation.value?.second)
        assertEquals("GROUPS", host.pendingMoreNavigation.value?.second)
        assertFalse(warmIntent.hasExtra(ScheduledGroupNoticeCoordinator.EXTRA_SCHEDULED_NOTICE_GROUP_ID))
        assertFalse(warmIntent.hasExtra(ScheduledGroupNoticeCoordinator.EXTRA_SCHEDULED_NOTICE_ID))
    }

    @Test
    fun switchingSingletonViewerHostPreventsCrossAccountDispatchAndMarksDueOffline() {
        val host = app.host
        host.prefs.gridKey = "agni"
        host.prefs.rememberedName = "Alice Resident"
        setSessionConnectionState(host, ConnectionState.CONNECTED)
        val accountAScope = ScheduledGroupNoticeCoordinator.resolveAccountScope(host)

        // Even if a caller previously registered the host under Account A, switching clears cached providers
        // and ViewerHostScheduledNoticeAdapter reads accountScope dynamically from the live host.
        val adapter = ViewerHostScheduledNoticeAdapter(host)
        assertEquals(accountAScope, adapter.accountScope)
        ScheduledGroupNoticeCoordinator.registerActiveHost(host)
        assertNotNull(ScheduledGroupNoticeCoordinator.activeSessionProvider)

        val baseNowMs = System.currentTimeMillis() + 60_000L
        val _ = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = accountAScope,
            groupId = groupId,
            groupName = "Alice Guild",
            subject = "Account A Only",
            body = "Must never send as Account B",
            attachmentItemId = null,
            attachmentName = null,
            scheduledAtMs = baseNowMs + 5_000L,
            nowMs = baseNowMs,
        )

        val postedReminders = mutableListOf<ScheduledGroupNotice>()
        ScheduledGroupNoticeCoordinator.notificationPoster = { _, notice ->
            postedReminders += notice
            true
        }
        val sent = mutableListOf<String>()
        ScheduledGroupNoticeCoordinator.hostAdapterFactory = { resolvedHost ->
            val delegate = ViewerHostScheduledNoticeAdapter(resolvedHost)
            object : ScheduledNoticeSessionAdapter by delegate {
                override fun sendGroupNotice(
                    groupId: UUID,
                    subject: String,
                    body: String,
                    attachment: InventoryItem?,
                ) {
                    sent += subject
                }
            }
        }

        // Switch the singleton ViewerHost to Account B (disconnected before switch -> updates prefs immediately).
        setSessionConnectionState(host, ConnectionState.DISCONNECTED)
        host.switchToSavedAccount(
            SavedAccountProfile(
                gridKey = "agni",
                gridLabel = "Second Life",
                residentName = "Bob Resident",
                startLocation = "last",
            ),
        )
        assertNull(
            "switchToSavedAccount must clear cached activeSessionProvider",
            ScheduledGroupNoticeCoordinator.activeSessionProvider,
        )
        // Account B connects on the same singleton ViewerHost.
        setSessionConnectionState(host, ConnectionState.CONNECTED)
        val accountBScope = ScheduledGroupNoticeCoordinator.resolveAccountScope(host)
        assertFalse(accountAScope == accountBScope)
        assertEquals(accountBScope, adapter.accountScope)

        val report = ScheduledGroupNoticeCoordinator.processDueNotices(
            context = context,
            nowMs = baseNowMs + 10_000L,
        )
        assertEquals(0, report.sentCount)
        assertEquals(1, report.queuedOfflineCount)
        assertTrue(sent.isEmpty())
        assertEquals(1, postedReminders.size)
        assertEquals(ScheduledNoticeStatus.DUE_OFFLINE, store.loadScheduledNotices(accountAScope, groupId).single().status)
    }

    @Test
    fun offlineReminderNotificationRedactsUnderPrivacyShieldWhenHostInitialized() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val host = app.host
        host.setPrivacyShieldManualEnabled(true)
        setSessionConnectionState(host, ConnectionState.DISCONNECTED)

        val _ = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = accountScope,
            groupId = groupId,
            groupName = "Secret Builders Guild",
            subject = "Confidential Launch Plan",
            body = "Details",
            attachmentItemId = null,
            attachmentName = null,
            scheduledAtMs = 5_000L,
            nowMs = 1_000L,
        )

        val report = ScheduledGroupNoticeCoordinator.processDueNotices(
            context = context,
            nowMs = 6_000L,
        )
        assertEquals(1, report.queuedOfflineCount)

        val nm = context.getSystemService(NotificationManager::class.java)
        val posted = Shadows.shadowOf(nm).allNotifications.single()
        val title = posted.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString().orEmpty()
        val text = posted.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString().orEmpty()
        assertEquals(context.getString(R.string.privacy_shield_redacted_notification_title), title)
        assertEquals(context.getString(R.string.privacy_shield_redacted_notification_body), text)
        assertFalse(title.contains("Secret Builders Guild"))
        assertFalse(text.contains("Confidential Launch Plan"))
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, posted.visibility)

        val launchIntent = Shadows.shadowOf(posted.contentIntent).savedIntent
        val deepLink = NotificationDeepLink.parseFromIntent(launchIntent)
        assertNotNull(deepLink)
        assertEquals(NotificationDestination.GROUP_CHAT, deepLink!!.destination)
        assertEquals(groupId, deepLink.targetId)
        assertTrue(deepLink.showNotices)
        assertNull(deepLink.displayName)
    }

    @Test
    fun offlineReminderNotificationRedactsUsingPersistedPrivacyShieldWithoutInitializingHost() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertNull(app.hostOrNull)
        assertNull(ViewerHostBridge.hostOrNull(context))
        context.getSharedPreferences(Prefs.PREFS_NAME, Context.MODE_PRIVATE).edit(commit = true) {
            putBoolean(Prefs.KEY_PRIVACY_SHIELD_MANUAL_ENABLED, true)
        }

        val _ = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = accountScope,
            groupId = groupId,
            groupName = "Offline Secret Group",
            subject = "Private Offline Subject",
            body = "Details",
            attachmentItemId = null,
            attachmentName = null,
            scheduledAtMs = 5_000L,
            nowMs = 1_000L,
        )

        val report = ScheduledGroupNoticeCoordinator.processDueNotices(
            context = context,
            nowMs = 6_000L,
        )
        assertEquals(1, report.queuedOfflineCount)
        assertNull(
            "Offline reminder must not force ViewerHost initialization",
            app.hostOrNull,
        )

        val nm = context.getSystemService(NotificationManager::class.java)
        val posted = Shadows.shadowOf(nm).allNotifications.single()
        val title = posted.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString().orEmpty()
        val text = posted.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString().orEmpty()
        assertEquals(context.getString(R.string.privacy_shield_redacted_notification_title), title)
        assertEquals(context.getString(R.string.privacy_shield_redacted_notification_body), text)
        assertFalse(title.contains("Offline Secret Group"))
        assertFalse(text.contains("Private Offline Subject"))
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, posted.visibility)
    }

    @Test
    fun offlineReminderNotificationRedactsUnderRlvaShowNamesRestriction() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val host = app.host
        host.setPrivacyShieldManualEnabled(false)
        host.setRlvaEnabled(true)
        val _ = host.session.rlva.processCommand(UUID.randomUUID(), "Collar", "@shownames=n")
        assertFalse(host.session.rlva.canShowNames())
        setSessionConnectionState(host, ConnectionState.DISCONNECTED)

        val _ = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = accountScope,
            groupId = groupId,
            groupName = "Hidden Guild",
            subject = "Hidden Subject",
            body = "Details",
            attachmentItemId = null,
            attachmentName = null,
            scheduledAtMs = 5_000L,
            nowMs = 1_000L,
        )

        val report = ScheduledGroupNoticeCoordinator.processDueNotices(
            context = context,
            nowMs = 6_000L,
        )
        assertEquals(1, report.queuedOfflineCount)

        val nm = context.getSystemService(NotificationManager::class.java)
        val posted = Shadows.shadowOf(nm).allNotifications.single()
        val title = posted.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString().orEmpty()
        val text = posted.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString().orEmpty()
        assertFalse(title.contains("Hidden Guild"))
        assertFalse(text.contains("Hidden Subject"))
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, posted.visibility)
    }

    @Test
    fun offlineReminderNotificationAttachesGroupNoticesDeepLinkWhenUnrestricted() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertNull(app.hostOrNull)

        val _ = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = accountScope,
            groupId = groupId,
            groupName = "Builders Guild",
            subject = "Weekly Meetup",
            body = "See you at 5pm",
            attachmentItemId = null,
            attachmentName = null,
            scheduledAtMs = 5_000L,
            nowMs = 1_000L,
        )

        val report = ScheduledGroupNoticeCoordinator.processDueNotices(
            context = context,
            nowMs = 6_000L,
        )
        assertEquals(1, report.queuedOfflineCount)

        val nm = context.getSystemService(NotificationManager::class.java)
        val posted = Shadows.shadowOf(nm).allNotifications.single()
        val title = posted.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString().orEmpty()
        val text = posted.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString().orEmpty()
        assertTrue(title.contains("Builders Guild"))
        assertTrue(text.contains("Weekly Meetup"))

        val launchIntent = Shadows.shadowOf(posted.contentIntent).savedIntent
        val deepLink = NotificationDeepLink.parseFromIntent(launchIntent)
        assertNotNull(deepLink)
        assertEquals(NotificationDestination.GROUP_CHAT, deepLink!!.destination)
        assertEquals(groupId, deepLink.targetId)
        assertEquals("Builders Guild", deepLink.displayName)
        assertTrue(deepLink.showNotices)
    }

    @Test
    fun postOfflineReminderNotificationResolvesStringsInPerAppLocaleOnApi31() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val prefs = Prefs(app)
        prefs.appLanguageTag = "ja"
        AppLocaleController.sdkIntOverrideForTest = Build.VERSION_CODES.S
        val jaContext = AppLocaleController.createTargetLocaleContext(app, "ja")
        try {
            val unredactedNotice = ScheduledGroupNotice(
                id = "notice-ja-unredacted",
                accountScope = accountScope,
                groupId = groupId.toString(),
                groupName = "",
                subject = "Weekly Meetup",
                body = "Details",
                attachmentItemId = null,
                attachmentName = null,
                scheduledAtMs = 5_000L,
                createdAtMs = 1_000L,
                status = ScheduledNoticeStatus.DUE_OFFLINE,
            )
            assertTrue(ScheduledGroupNoticeCoordinator.postOfflineReminderNotification(context, unredactedNotice))

            val nm = context.getSystemService(NotificationManager::class.java)
            val unredacted = Shadows.shadowOf(nm).allNotifications.last()
            val expectedGroupsLabel = jaContext.getString(R.string.cmd_palette_shortcut_open_groups_title)
            val expectedTitle = jaContext.getString(R.string.group_scheduled_notice_reminder_title, expectedGroupsLabel)
            val expectedBody = jaContext.getString(R.string.group_scheduled_notice_reminder_body, "Weekly Meetup")
            assertEquals(expectedTitle, unredacted.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString())
            assertEquals(expectedBody, unredacted.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString())

            // Also verify redacted title/body resolve in Japanese on API 31.
            app.host.setPrivacyShieldManualEnabled(true)
            val redactedNotice = unredactedNotice.copy(id = "notice-ja-redacted", groupName = "Builders Guild")
            assertTrue(ScheduledGroupNoticeCoordinator.postOfflineReminderNotification(context, redactedNotice))

            val redacted = Shadows.shadowOf(nm).allNotifications.last()
            assertEquals(
                jaContext.getString(R.string.privacy_shield_redacted_notification_title),
                redacted.extras.getCharSequence(NotificationCompat.EXTRA_TITLE)?.toString(),
            )
            assertEquals(
                jaContext.getString(R.string.privacy_shield_redacted_notification_body),
                redacted.extras.getCharSequence(NotificationCompat.EXTRA_TEXT)?.toString(),
            )
        } finally {
            AppLocaleController.sdkIntOverrideForTest = null
            app.hostOrNull?.setPrivacyShieldManualEnabled(false)
            prefs.appLanguageTag = ""
        }
    }

    @Test
    fun offlineDueNoticeQueuesOfflineWithoutPostingWhenNotifyScheduledGroupNoticesDisabled() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val prefs = Prefs(app)
        prefs.notifyScheduledGroupNotices = false
        try {
            val scheduled = ScheduledGroupNoticeCoordinator.scheduleNotice(
                context = context,
                accountScope = accountScope,
                groupId = groupId,
                groupName = "Quiet Guild",
                subject = "Muted Reminder",
                body = "Should still queue offline",
                attachmentItemId = null,
                attachmentName = null,
                scheduledAtMs = 5_000L,
                nowMs = 1_000L,
            )

            val report = ScheduledGroupNoticeCoordinator.processDueNotices(
                context = context,
                nowMs = 6_000L,
            )
            assertEquals(1, report.queuedOfflineCount)
            val updated = store.loadScheduledNotices(accountScope).single { it.id == scheduled.id }
            assertEquals(ScheduledNoticeStatus.DUE_OFFLINE, updated.status)

            val nm = context.getSystemService(NotificationManager::class.java)
            assertTrue(Shadows.shadowOf(nm).allNotifications.isEmpty())
            assertFalse(ScheduledGroupNoticeCoordinator.postOfflineReminderNotification(context, updated))
        } finally {
            prefs.notifyScheduledGroupNotices = true
        }
    }

    @Test
    fun ensureOfflineReminderChannelRotatesMismatchedChannelOnRestoreReconcileRecordsDndLossAndDrainsCleanupQueue() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val channel = BackgroundNotificationChannel.SCHEDULED_GROUP_NOTICES
        val prefs = Prefs(app)
        val nm = context.getSystemService(NotificationManager::class.java)!!
        for (existing in nm.notificationChannels.orEmpty()) {
            nm.deleteNotificationChannel(existing.id)
        }
        try {
            prefs.notifyScheduledGroupNotices = true
            prefs.setNotificationChannelRevision(channel.channelId, 1)
            prefs.setNotificationToneUri(channel.channelId, Prefs.NOTIFICATION_TONE_SILENT)
            prefs.setDndOverrideLostChannelIds(emptySet())
            prefs.pendingNotificationChannelRestoreReconcile = true

            val oldChannelId = channel.versionedChannelId(1)
            nm.createNotificationChannel(
                NotificationChannel(
                    oldChannelId,
                    "Scheduled Group Notices",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    setBypassDnd(true)
                    setSound(Settings.System.DEFAULT_NOTIFICATION_URI, audioAttributes)
                },
            )
            val staleRetiredId = channel.versionedChannelId(99)
            nm.createNotificationChannel(
                NotificationChannel(staleRetiredId, "Retired", NotificationManager.IMPORTANCE_HIGH),
            )
            prefs.setRetiredNotificationChannelIds(setOf(staleRetiredId))

            val notice = ScheduledGroupNotice(
                id = "notice-cold-start-rotate",
                accountScope = accountScope,
                groupId = groupId.toString(),
                groupName = "Builders Guild",
                subject = "Restored Tone Check",
                body = "Body",
                attachmentItemId = null,
                attachmentName = null,
                scheduledAtMs = 5_000L,
                createdAtMs = 1_000L,
                status = ScheduledNoticeStatus.DUE_OFFLINE,
            )
            assertTrue(ScheduledGroupNoticeCoordinator.postOfflineReminderNotification(context, notice))

            val expectedRotatedId = channel.versionedChannelId(2)
            assertEquals(2, prefs.notificationChannelRevision(channel.channelId))
            val rotated = nm.getNotificationChannel(expectedRotatedId)
            assertNotNull("Expected rotated channel $expectedRotatedId", rotated)
            assertNull("Expected restored Silent tone (null sound) on rotated channel", rotated!!.sound)
            assertTrue(
                "Expected DND override loss recorded for ${channel.channelId}",
                channel.channelId in prefs.dndOverrideLostChannelIds(),
            )
            assertNull("Expected stale retired channel to be drained", nm.getNotificationChannel(staleRetiredId))
            assertTrue(
                "Expected cleanup queue to be drained",
                RetiredNotificationChannelCleanupQueue.pendingChannelIds(app, prefs).isEmpty(),
            )
            val posted = Shadows.shadowOf(nm).allNotifications.single()
            assertEquals(expectedRotatedId, posted.channelId)
        } finally {
            prefs.pendingNotificationChannelRestoreReconcile = false
            prefs.setNotificationToneUri(channel.channelId, null)
            prefs.setNotificationChannelRevision(channel.channelId, 1)
            prefs.setDndOverrideLostChannelIds(emptySet())
        }
    }

    @Test
    fun ensureOfflineReminderChannelPreservesExistingOsSoundWhenRestoreReconcileIsFalse() {
        val channel = BackgroundNotificationChannel.SCHEDULED_GROUP_NOTICES
        val prefs = Prefs(app)
        val nm = context.getSystemService(NotificationManager::class.java)!!
        for (existing in nm.notificationChannels.orEmpty()) {
            nm.deleteNotificationChannel(existing.id)
        }
        try {
            val osCustomSound = Uri.parse("content://media/internal/audio/media/42")
            prefs.setNotificationChannelRevision(channel.channelId, 1)
            prefs.setNotificationToneUri(channel.channelId, Prefs.NOTIFICATION_TONE_SILENT)
            prefs.pendingNotificationChannelRestoreReconcile = false

            val v1Id = channel.versionedChannelId(1)
            nm.createNotificationChannel(
                NotificationChannel(v1Id, "Scheduled Group Notices", NotificationManager.IMPORTANCE_HIGH).apply {
                    setSound(osCustomSound, audioAttributes)
                },
            )
            val staleRetiredId = channel.versionedChannelId(88)
            nm.createNotificationChannel(
                NotificationChannel(staleRetiredId, "Retired", NotificationManager.IMPORTANCE_HIGH),
            )
            prefs.setRetiredNotificationChannelIds(setOf(staleRetiredId))

            val resolvedId = ScheduledGroupNoticeCoordinator.ensureOfflineReminderChannel(
                context = context,
                reconcileSoundMismatch = false,
            )
            assertEquals(v1Id, resolvedId)
            assertEquals(1, prefs.notificationChannelRevision(channel.channelId))
            assertEquals(osCustomSound, nm.getNotificationChannel(v1Id)?.sound)
            assertNull("Expected retired channel to be drained", nm.getNotificationChannel(staleRetiredId))
        } finally {
            prefs.setNotificationToneUri(channel.channelId, null)
            prefs.setNotificationChannelRevision(channel.channelId, 1)
        }
    }

    @Test
    fun deliverOfflineReminderNotificationEnforcesDisabledBusyForegroundAndBackgroundPolicy() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val nm = context.getSystemService(NotificationManager::class.java)!!
        val shadowNm = Shadows.shadowOf(nm)
        val notice = ScheduledGroupNotice(
            id = "notice-policy-matrix-1",
            accountScope = accountScope,
            groupId = groupId.toString(),
            groupName = "Builders Guild",
            subject = "Policy Matrix Check",
            body = "Verify reminder audio policy",
            attachmentItemId = null,
            attachmentName = null,
            scheduledAtMs = 5_000L,
            createdAtMs = 1_000L,
            status = ScheduledNoticeStatus.DUE_OFFLINE,
        )

        var chimeCount = 0

        // 1. Disabled -> suppressed (no chime, no notification)
        val disabledResult = ScheduledGroupNoticeCoordinator.deliverOfflineReminderNotification(
            context = context,
            notice = notice,
            isEnabled = false,
            isBusy = false,
            isInForeground = true,
            playForegroundChime = { chimeCount++ },
        )
        assertEquals(ScheduledGroupNoticeDeliveryResult.SUPPRESSED_DISABLED, disabledResult)
        assertEquals(0, chimeCount)
        assertTrue(shadowNm.allNotifications.isEmpty())

        // 2. Busy / DND -> suppressed (no chime, no notification)
        val busyResult = ScheduledGroupNoticeCoordinator.deliverOfflineReminderNotification(
            context = context,
            notice = notice,
            isEnabled = true,
            isBusy = true,
            isInForeground = true,
            playForegroundChime = { chimeCount++ },
        )
        assertEquals(ScheduledGroupNoticeDeliveryResult.SUPPRESSED_BUSY, busyResult)
        assertEquals(0, chimeCount)
        assertTrue(shadowNm.allNotifications.isEmpty())

        // 3. Foreground + enabled + not Busy -> triggers foreground chime and silent notification
        val fgResult = ScheduledGroupNoticeCoordinator.deliverOfflineReminderNotification(
            context = context,
            notice = notice,
            isEnabled = true,
            isBusy = false,
            isInForeground = true,
            playForegroundChime = { chimeCount++ },
        )
        assertEquals(ScheduledGroupNoticeDeliveryResult.FOREGROUND_CHIME, fgResult)
        assertEquals(1, chimeCount)
        assertEquals(1, shadowNm.allNotifications.size)
        val fgNotif = shadowNm.allNotifications.single()
        assertEquals(NotificationCompat.GROUP_ALERT_SUMMARY, NotificationCompat.getGroupAlertBehavior(fgNotif))

        // 4. Background + enabled + not Busy -> skips chime and posts audible notification on versioned channel
        nm.cancelAll()
        val bgResult = ScheduledGroupNoticeCoordinator.deliverOfflineReminderNotification(
            context = context,
            notice = notice,
            isEnabled = true,
            isBusy = false,
            isInForeground = false,
            playForegroundChime = { chimeCount++ },
        )
        assertEquals(ScheduledGroupNoticeDeliveryResult.BACKGROUND_NOTIFICATION, bgResult)
        assertEquals(1, chimeCount)
        assertEquals(1, shadowNm.allNotifications.size)
        val bgNotif = shadowNm.allNotifications.single()
        assertEquals(NotificationCompat.GROUP_ALERT_ALL, NotificationCompat.getGroupAlertBehavior(bgNotif))
        assertEquals(
            BackgroundNotificationChannel.SCHEDULED_GROUP_NOTICES.versionedChannelId(
                Prefs(app).notificationChannelRevision(BackgroundNotificationChannel.SCHEDULED_GROUP_NOTICES.channelId),
            ),
            bgNotif.channelId,
        )
    }

    @Test
    fun processDueNoticesForegroundOfflineReminderPlaysChimeAndPostsSilentNotification() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val host = app.host
        setSessionConnectionState(host, ConnectionState.DISCONNECTED)
        host.session.setDoNotDisturb(false)
        host.onActivityStarted()
        try {
            assertTrue(host.appInForeground.value)
            val chimedHosts = mutableListOf<ViewerHost?>()
            ScheduledGroupNoticeCoordinator.foregroundChimeInvokerForTest = { resolvedHost ->
                chimedHosts += resolvedHost
                resolvedHost?.playScheduledGroupNoticeForegroundChime()
            }

            val scheduled = ScheduledGroupNoticeCoordinator.scheduleNotice(
                context = context,
                accountScope = accountScope,
                groupId = groupId,
                groupName = "Builders Guild",
                subject = "Foreground Reminder",
                body = "Should chime in-app and silence OS alert",
                attachmentItemId = null,
                attachmentName = null,
                scheduledAtMs = 5_000L,
                nowMs = 1_000L,
            )

            val report = ScheduledGroupNoticeCoordinator.processDueNotices(
                context = context,
                nowMs = 6_000L,
            )
            assertEquals(1, report.queuedOfflineCount)
            assertEquals(1, chimedHosts.size)
            assertSame(host, chimedHosts.single())
            assertEquals(
                ScheduledNoticeStatus.DUE_OFFLINE,
                store.loadScheduledNotices(accountScope, groupId).single { it.id == scheduled.id }.status,
            )

            val nm = context.getSystemService(NotificationManager::class.java)!!
            val posted = Shadows.shadowOf(nm).allNotifications.single()
            assertEquals(NotificationCompat.GROUP_ALERT_SUMMARY, NotificationCompat.getGroupAlertBehavior(posted))
            assertEquals(
                BackgroundNotificationChannel.SCHEDULED_GROUP_NOTICES.versionedChannelId(
                    Prefs(app).notificationChannelRevision(BackgroundNotificationChannel.SCHEDULED_GROUP_NOTICES.channelId),
                ),
                posted.channelId,
            )
        } finally {
            host.onActivityStopped()
        }
    }

    @Test
    fun processDueNoticesBusyModeSuppressesChimeAndNotificationWhilePersistingDueOffline() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val host = app.host
        setSessionConnectionState(host, ConnectionState.DISCONNECTED)
        host.session.setDoNotDisturb(true)
        host.onActivityStarted()
        try {
            var chimeCount = 0
            ScheduledGroupNoticeCoordinator.foregroundChimeInvokerForTest = { chimeCount++ }

            val fgNotice = ScheduledGroupNoticeCoordinator.scheduleNotice(
                context = context,
                accountScope = accountScope,
                groupId = groupId,
                groupName = "Quiet Guild",
                subject = "Foreground DND Notice",
                body = "Must not chime or notify during DND",
                attachmentItemId = null,
                attachmentName = null,
                scheduledAtMs = 5_000L,
                nowMs = 1_000L,
            )

            val fgReport = ScheduledGroupNoticeCoordinator.processDueNotices(
                context = context,
                nowMs = 6_000L,
            )
            assertEquals(1, fgReport.queuedOfflineCount)
            assertEquals(0, chimeCount)
            assertEquals(
                ScheduledNoticeStatus.DUE_OFFLINE,
                store.loadScheduledNotices(accountScope, groupId).single { it.id == fgNotice.id }.status,
            )

            val nm = context.getSystemService(NotificationManager::class.java)!!
            assertTrue(Shadows.shadowOf(nm).allNotifications.isEmpty())

            // Also verify backgrounded + Busy/DND remains suppressed while marking DUE_OFFLINE.
            host.onActivityStopped()
            assertFalse(host.appInForeground.value)
            val bgNotice = ScheduledGroupNoticeCoordinator.scheduleNotice(
                context = context,
                accountScope = accountScope,
                groupId = groupId,
                groupName = "Quiet Guild",
                subject = "Background DND Notice",
                body = "Must not notify during DND",
                attachmentItemId = null,
                attachmentName = null,
                scheduledAtMs = 7_000L,
                nowMs = 6_000L,
            )

            val bgReport = ScheduledGroupNoticeCoordinator.processDueNotices(
                context = context,
                nowMs = 8_000L,
            )
            assertEquals(1, bgReport.queuedOfflineCount)
            assertEquals(0, chimeCount)
            assertEquals(
                ScheduledNoticeStatus.DUE_OFFLINE,
                store.loadScheduledNotices(accountScope, groupId).single { it.id == bgNotice.id }.status,
            )
            assertTrue(Shadows.shadowOf(nm).allNotifications.isEmpty())
        } finally {
            host.session.setDoNotDisturb(false)
            if (host.appInForeground.value) {
                host.onActivityStopped()
            }
        }
    }

    @Test
    fun processDueNoticesBackgroundOfflineReminderSkipsChimeAndPostsAudibleNotification() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val host = app.host
        setSessionConnectionState(host, ConnectionState.DISCONNECTED)
        host.session.setDoNotDisturb(false)
        assertFalse(host.appInForeground.value)

        var chimeCount = 0
        ScheduledGroupNoticeCoordinator.foregroundChimeInvokerForTest = { chimeCount++ }

        val scheduled = ScheduledGroupNoticeCoordinator.scheduleNotice(
            context = context,
            accountScope = accountScope,
            groupId = groupId,
            groupName = "Builders Guild",
            subject = "Background Reminder",
            body = "Should post audible OS notification",
            attachmentItemId = null,
            attachmentName = null,
            scheduledAtMs = 5_000L,
            nowMs = 1_000L,
        )

        val report = ScheduledGroupNoticeCoordinator.processDueNotices(
            context = context,
            nowMs = 6_000L,
        )
        assertEquals(1, report.queuedOfflineCount)
        assertEquals(0, chimeCount)
        assertEquals(
            ScheduledNoticeStatus.DUE_OFFLINE,
            store.loadScheduledNotices(accountScope, groupId).single { it.id == scheduled.id }.status,
        )

        val nm = context.getSystemService(NotificationManager::class.java)!!
        val posted = Shadows.shadowOf(nm).allNotifications.single()
        assertEquals(NotificationCompat.GROUP_ALERT_ALL, NotificationCompat.getGroupAlertBehavior(posted))
        assertEquals(
            BackgroundNotificationChannel.SCHEDULED_GROUP_NOTICES.versionedChannelId(
                Prefs(app).notificationChannelRevision(BackgroundNotificationChannel.SCHEDULED_GROUP_NOTICES.channelId),
            ),
            posted.channelId,
        )
    }

    @Test
    fun processDueNoticesDisabledSettingSuppressesForegroundChimeAndNotification() {
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val host = app.host
        val prefs = Prefs(app)
        setSessionConnectionState(host, ConnectionState.DISCONNECTED)
        host.session.setDoNotDisturb(false)
        host.onActivityStarted()
        prefs.notifyScheduledGroupNotices = false
        try {
            var chimeCount = 0
            ScheduledGroupNoticeCoordinator.foregroundChimeInvokerForTest = { chimeCount++ }

            val scheduled = ScheduledGroupNoticeCoordinator.scheduleNotice(
                context = context,
                accountScope = accountScope,
                groupId = groupId,
                groupName = "Quiet Guild",
                subject = "Disabled Foreground Notice",
                body = "Should suppress chime and notification",
                attachmentItemId = null,
                attachmentName = null,
                scheduledAtMs = 5_000L,
                nowMs = 1_000L,
            )

            val report = ScheduledGroupNoticeCoordinator.processDueNotices(
                context = context,
                nowMs = 6_000L,
            )
            assertEquals(1, report.queuedOfflineCount)
            assertEquals(0, chimeCount)
            assertEquals(
                ScheduledNoticeStatus.DUE_OFFLINE,
                store.loadScheduledNotices(accountScope, groupId).single { it.id == scheduled.id }.status,
            )
            val nm = context.getSystemService(NotificationManager::class.java)!!
            assertTrue(Shadows.shadowOf(nm).allNotifications.isEmpty())
        } finally {
            prefs.notifyScheduledGroupNotices = true
            host.onActivityStopped()
        }
    }
}
