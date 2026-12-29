package app.linkpoint.viewer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

class GroupNoticeComposerStoreTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val accountScope = "agent-1111"
    private val groupA = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val groupB = UUID.fromString("22222222-2222-2222-2222-222222222222")

    @Test
    fun draftsPersistPerGroupAndReloadAcrossInstances() {
        val dir = tempFolder.newFolder("group_notice_store")
        var now = 1_000L
        val store1 = GroupNoticeComposerStore(dir, clockMs = { now })
        val attachmentId = UUID.randomUUID().toString()
        val saved = store1.saveDraft(
            accountScope = accountScope,
            groupId = groupA,
            subject = "Weekly Event",
            body = "Join us at 6 PM SLT!",
            attachmentItemId = attachmentId,
            attachmentName = "Landmark",
        )

        // Closing composer / reloading store restores draft for groupA and keeps groupB empty.
        val store2 = GroupNoticeComposerStore(dir, clockMs = { now })
        assertEquals(saved, store2.loadDraft(accountScope, groupA))
        assertNull(store2.loadDraft(accountScope, groupB))

        store2.clearDraft(accountScope, groupA)
        assertNull(store2.loadDraft(accountScope, groupA))
        assertNull(GroupNoticeComposerStore(dir).loadDraft(accountScope, groupA))
    }

    @Test
    fun templatesCrudAndOrderingPersistPerGroup() {
        val dir = tempFolder.newFolder("group_notice_templates")
        var now = 100L
        val store = GroupNoticeComposerStore(dir, clockMs = { now })
        val _ = store.saveTemplate(
            accountScope = accountScope,
            groupId = groupA,
            name = "Maintenance",
            subject = "Region Restart",
            body = "Rolling restarts in 10 minutes.",
            attachmentItemId = null,
            attachmentName = null,
            templateId = "tpl-1",
        )
        now = 200L
        val _ = store.saveTemplate(
            accountScope = accountScope,
            groupId = groupA,
            name = "VIP Sale",
            subject = "Weekend Sale",
            body = "50% off for group members!",
            attachmentItemId = null,
            attachmentName = null,
            templateId = "tpl-2",
        )

        val reloaded = GroupNoticeComposerStore(dir).loadTemplates(accountScope, groupA)
        assertEquals(listOf("tpl-2", "tpl-1"), reloaded.map { it.id })
        assertTrue(GroupNoticeComposerStore(dir).loadTemplates(accountScope, groupB).isEmpty())

        assertTrue(store.deleteTemplate(accountScope, groupA, "tpl-2"))
        assertEquals(listOf("tpl-1"), GroupNoticeComposerStore(dir).loadTemplates(accountScope, groupA).map { it.id })
    }

    @Test
    fun scheduledNoticesCrudAndDueLookupWorkAcrossRestarts() {
        val dir = tempFolder.newFolder("group_notice_scheduled")
        val store = GroupNoticeComposerStore(dir)
        val futureNotice = ScheduledGroupNotice(
            id = "sched-future",
            accountScope = accountScope,
            groupId = groupA.toString(),
            groupName = "Alpha Builders",
            subject = "Tomorrow's Build",
            body = "Bring your textures.",
            scheduledAtMs = 50_000L,
            createdAtMs = 1_000L,
            status = ScheduledNoticeStatus.PENDING,
        )
        val dueNotice = ScheduledGroupNotice(
            id = "sched-due",
            accountScope = accountScope,
            groupId = groupA.toString(),
            groupName = "Alpha Builders",
            subject = "Now Live",
            body = "Doors are open!",
            scheduledAtMs = 10_000L,
            createdAtMs = 1_000L,
            status = ScheduledNoticeStatus.PENDING,
        )
        val _ = store.scheduleNotice(futureNotice)
        val _ = store.scheduleNotice(dueNotice)

        val reloaded = GroupNoticeComposerStore(dir)
        val listed = reloaded.loadScheduledNotices(accountScope, groupA)
        assertEquals(listOf("sched-due", "sched-future"), listed.map { it.id })

        val due = reloaded.loadAllScheduledNotices().filter {
            it.status == ScheduledNoticeStatus.PENDING && it.scheduledAtMs <= 20_000L
        }
        assertEquals(listOf("sched-due"), due.map { it.id })

        val _ = reloaded.updateScheduledNotice(
            accountScope = accountScope,
            noticeId = "sched-due",
        ) { it.copy(status = ScheduledNoticeStatus.DUE_OFFLINE) }
        assertEquals(
            ScheduledNoticeStatus.DUE_OFFLINE,
            GroupNoticeComposerStore(dir).loadScheduledNotices(accountScope, groupA).first { it.id == "sched-due" }.status,
        )

        assertTrue(reloaded.deleteScheduledNotice(accountScope, "sched-due"))
        assertEquals(listOf("sched-future"), GroupNoticeComposerStore(dir).loadScheduledNotices(accountScope, groupA).map { it.id })
    }
}
