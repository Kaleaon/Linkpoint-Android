package app.linkpoint.viewer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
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

    @Test
    fun canonicalScopesWriteToGridPartitionedPathsAndAccountBytesSeparatelyFromLegacy() {
        val dir = tempFolder.newFolder("group_notice_canonical")
        val store = GroupNoticeComposerStore(dir)
        val agniHash = "a".repeat(64)
        val osgridHash = "b".repeat(64)
        val agniScope = "agni_$agniHash"
        val osgridScope = "osgrid_$osgridHash"
        val legacyScope = "legacy-non-canonical"

        val _ = store.saveDraft(agniScope, groupA, "Agni Draft", "Body A", null, null)
        val _ = store.saveDraft(osgridScope, groupA, "OSGrid Draft", "Body B", null, null)
        val _ = store.saveDraft(legacyScope, groupA, "Legacy Draft", "Body L", null, null)

        val agniFile = File(File(File(dir, "agni"), agniHash), "composer.json")
        val osgridFile = File(File(File(dir, "osgrid"), osgridHash), "composer.json")
        val legacyFile = File(File(dir, AccountGridStorageHelper.fallbackAccountDirName(legacyScope)), "composer.json")
        assertTrue("Expected canonical Agni file at $agniFile", agniFile.isFile)
        assertTrue("Expected canonical OSGrid file at $osgridFile", osgridFile.isFile)
        assertTrue("Expected legacy fallback file at $legacyFile", legacyFile.isFile)

        val perGrid = store.perGridBytesOnDisk()
        assertEquals(setOf("agni", "osgrid"), perGrid.keys)
        assertEquals(agniFile.length(), perGrid["agni"])
        assertEquals(osgridFile.length(), perGrid["osgrid"])
        assertEquals(legacyFile.length(), store.sharedLegacyBytesOnDisk())
    }

    @Test
    fun lazyLegacyMigrationMovesCanonicalScopeOnReadAndWriteAndPrunesEmptyLegacyFolder() {
        val dir = tempFolder.newFolder("group_notice_migration")
        val accountHash = "c".repeat(64)
        val canonicalScope = "agni_$accountHash"
        val legacyDir = File(dir, AccountGridStorageHelper.fallbackAccountDirName(canonicalScope))
        val legacyFile = File(legacyDir, "composer.json")
        val canonicalFile = File(File(File(dir, "agni"), accountHash), "composer.json")

        // Seed a legacy flat composer.json for a canonical scope.
        val seedStore = GroupNoticeComposerStore(tempFolder.newFolder("seed_store"))
        val _ = seedStore.saveDraft("temp-seed", groupA, "Legacy Subject", "Legacy Body", null, null)
        val seedFile = File(File(seedStore.let { File(tempFolder.root, "seed_store") }, AccountGridStorageHelper.fallbackAccountDirName("temp-seed")), "composer.json")
        assertTrue(legacyDir.mkdirs())
        val _ = seedFile.copyTo(legacyFile, overwrite = true)

        val store = GroupNoticeComposerStore(dir)
        assertEquals(legacyFile.length(), store.sharedLegacyBytesOnDisk())
        assertTrue(store.perGridBytesOnDisk().isEmpty())

        // First read lazily migrates to canonical directory and prunes empty legacy directory.
        val loaded = store.loadDraft(canonicalScope, groupA)
        assertEquals("Legacy Subject", loaded?.subject)
        assertTrue("Canonical file should exist after lazy migration", canonicalFile.isFile)
        assertFalse("Legacy file should be removed after lazy migration", legacyFile.exists())
        assertFalse("Empty legacy parent dir should be pruned", legacyDir.exists())
        assertEquals(0L, store.sharedLegacyBytesOnDisk())
        assertEquals(canonicalFile.length(), store.perGridBytesOnDisk()["agni"])

        // Also verify write removes a resurrected legacy file and prunes its empty directory.
        assertTrue(legacyDir.mkdirs())
        val _ = canonicalFile.copyTo(legacyFile, overwrite = true)
        val _ = store.saveDraft(canonicalScope, groupA, "Updated Subject", "Updated Body", null, null)
        assertFalse("Legacy file should be deleted on write", legacyFile.exists())
        assertFalse("Legacy dir should be pruned on write", legacyDir.exists())
    }

    @Test
    fun loadAllScheduledNoticesScansCanonicalAndLegacyLayoutsWithoutDuplicates() {
        val dir = tempFolder.newFolder("group_notice_mixed_scan")
        val store = GroupNoticeComposerStore(dir)
        val agniHash = "d".repeat(64)
        val agniScope = "agni_$agniHash"
        val legacyScope = "legacy-officer"

        val canonicalNotice = ScheduledGroupNotice(
            id = "notice-canonical",
            accountScope = agniScope,
            groupId = groupA.toString(),
            groupName = "Agni Group",
            subject = "Canonical Subject",
            body = "Canonical Body",
            scheduledAtMs = 20_000L,
            status = ScheduledNoticeStatus.PENDING,
        )
        val legacyNotice = ScheduledGroupNotice(
            id = "notice-legacy",
            accountScope = legacyScope,
            groupId = groupB.toString(),
            groupName = "Legacy Group",
            subject = "Legacy Subject",
            body = "Legacy Body",
            scheduledAtMs = 10_000L,
            status = ScheduledNoticeStatus.PENDING,
        )
        val _ = store.scheduleNotice(canonicalNotice)
        val _ = store.scheduleNotice(legacyNotice)

        // Simulate a stale unpruned legacy duplicate of the canonical file.
        val canonicalFile = File(File(File(dir, "agni"), agniHash), "composer.json")
        val duplicateLegacyDir = File(dir, AccountGridStorageHelper.fallbackAccountDirName(agniScope))
        assertTrue(duplicateLegacyDir.mkdirs())
        val _ = canonicalFile.copyTo(File(duplicateLegacyDir, "composer.json"), overwrite = true)

        val all = store.loadAllScheduledNotices()
        assertEquals(listOf("notice-legacy", "notice-canonical"), all.map { it.id })
        assertEquals(setOf("notice-canonical"), store.scheduledNoticeIdsForAccount(agniScope))
        assertEquals(setOf("notice-canonical"), store.scheduledNoticeIdsForGrid("agni"))
        assertTrue(store.scheduledNoticeIdsForGrid("   ").isEmpty())
    }

    @Test
    fun clearAccountClearGridAndClearAllGridsBumpRevisionAndRejectBlankGridKeys() {
        val dir = tempFolder.newFolder("group_notice_clears")
        val store = GroupNoticeComposerStore(dir)
        val agniHash = "e".repeat(64)
        val osgridHash = "f".repeat(64)
        val defaultHash = "1".repeat(64)
        val agniScope = "agni_$agniHash"
        val osgridScope = "osgrid_$osgridHash"
        val defaultGridScope = "default_$defaultHash"

        val _ = store.saveDraft(agniScope, groupA, "Agni", "Body", null, null)
        val _ = store.saveDraft(osgridScope, groupA, "OSGrid", "Body", null, null)
        val _ = store.saveDraft(defaultGridScope, groupA, "Default", "Body", null, null)

        val revBeforeBlank = store.revision.value
        assertFalse(store.clearGrid(""))
        assertFalse(store.clearGrid("   "))
        assertEquals(revBeforeBlank, store.revision.value)
        assertEquals("Default", store.loadDraft(defaultGridScope, groupA)?.subject)

        val revBeforeAccount = store.revision.value
        assertTrue(store.clearAccount(agniScope))
        assertTrue(store.revision.value > revBeforeAccount)
        assertNull(store.loadDraft(agniScope, groupA))
        assertFalse("Empty grid parent dir should be pruned on clearAccount", File(dir, "agni").exists())
        assertEquals("OSGrid", store.loadDraft(osgridScope, groupA)?.subject)

        val revBeforeGrid = store.revision.value
        assertTrue(store.clearGrid("osgrid"))
        assertTrue(store.revision.value > revBeforeGrid)
        assertNull(store.loadDraft(osgridScope, groupA))
        assertEquals("Default", store.loadDraft(defaultGridScope, groupA)?.subject)

        val revBeforeAll = store.revision.value
        assertTrue(store.clearAllGrids())
        assertTrue(store.revision.value > revBeforeAll)
        assertNull(store.loadDraft(defaultGridScope, groupA))
        assertTrue(store.perGridBytesOnDisk().isEmpty())
        assertEquals(0L, store.sharedLegacyBytesOnDisk())
    }

    @Test
    fun scheduledNoticeLastErrorCodeRoundTripsAndLegacyJsonWithoutCodeDeserializesCleanly() {
        val dir = tempFolder.newFolder("group_notice_failure_codes")
        val store = GroupNoticeComposerStore(dir)

        val failedNotice = ScheduledGroupNotice(
            id = "sched-failed-code",
            accountScope = accountScope,
            groupId = groupA.toString(),
            groupName = "Alpha Builders",
            subject = "Failed With Code",
            body = "Body",
            scheduledAtMs = 10_000L,
            status = ScheduledNoticeStatus.FAILED,
            lastError = "Diagnostic text",
            lastErrorCode = ScheduledNoticeFailureCode.ATTACHMENT_LIBRARY_ITEM,
            createdAtMs = 1_000L,
        )
        val _ = store.scheduleNotice(failedNotice)

        val reloaded = GroupNoticeComposerStore(dir).loadScheduledNotices(accountScope, groupA).single()
        assertEquals(ScheduledNoticeFailureCode.ATTACHMENT_LIBRARY_ITEM, reloaded.lastErrorCode)
        assertEquals("Diagnostic text", reloaded.lastError)

        // Write a legacy composer.json payload lacking the lastErrorCode field entirely.
        val legacyScope = "legacy-upgrade-scope"
        val legacyDir = File(dir, AccountGridStorageHelper.fallbackAccountDirName(legacyScope))
        assertTrue(legacyDir.mkdirs())
        val legacyJson = """
            {
              "version": 1,
              "drafts": {},
              "templates": {},
              "scheduledNotices": [
                {
                  "id": "legacy-failed-1",
                  "accountScope": "$legacyScope",
                  "groupId": "$groupB",
                  "groupName": "Legacy Group",
                  "subject": "Legacy Failed Notice",
                  "body": "Body",
                  "scheduledAtMs": 20000,
                  "status": "FAILED",
                  "lastError": "Raw English legacy error",
                  "createdAtMs": 1000
                }
              ]
            }
        """.trimIndent()
        File(legacyDir, "composer.json").writeText(legacyJson, Charsets.UTF_8)

        val legacyLoaded = GroupNoticeComposerStore(dir).loadScheduledNotices(legacyScope, groupB).single()
        assertEquals("legacy-failed-1", legacyLoaded.id)
        assertEquals(ScheduledNoticeStatus.FAILED, legacyLoaded.status)
        assertEquals("Raw English legacy error", legacyLoaded.lastError)
        assertNull(legacyLoaded.lastErrorCode)
    }

    @Test
    fun warmReadsHitInMemoryCacheEvictLruAndInvalidateOnClearAndReclaim() {
        val dir = tempFolder.newFolder("group_notice_cache")
        val store = GroupNoticeComposerStore(dir)
        val agniScopes = (0..15).map { idx ->
            val hex = idx.toString(16)
            "agni_${hex.repeat(64)}"
        }
        val osgridScope = "osgrid_${"f".repeat(64)}"

        val _ = store.saveDraft(agniScopes[0], groupA, "Cached Subject", "Cached Body", null, null)
        val _ = store.saveTemplate(agniScopes[0], groupA, "Tpl", "Sub", "Body", null, null, templateId = "tpl-cache")
        val readsAfterWrite = store.diskReadCountForTest

        assertEquals("Cached Subject", store.loadDraft(agniScopes[0], groupA)?.subject)
        assertEquals(listOf("tpl-cache"), store.loadTemplates(agniScopes[0], groupA).map { it.id })
        assertTrue(store.loadScheduledNotices(agniScopes[0], groupA).isEmpty())
        assertEquals("Warm reads should hit in-memory cache", readsAfterWrite, store.diskReadCountForTest)

        // Fill 16 additional accounts so agniScopes[0] is evicted from the 16-entry LRU cache.
        for (idx in 1..15) {
            val _ = store.saveDraft(agniScopes[idx], groupA, "Sub $idx", "Body $idx", null, null)
        }
        val _ = store.saveDraft(osgridScope, groupA, "Sub OS", "Body OS", null, null)
        val readsBeforeEvictedReload = store.diskReadCountForTest
        assertEquals("Cached Subject", store.loadDraft(agniScopes[0], groupA)?.subject)
        assertEquals(
            "Evicted account should reload from disk",
            readsBeforeEvictedReload + 1,
            store.diskReadCountForTest,
        )

        // clearAccount, clearGrid, reclaimBytes, and clearAllGrids all invalidate cached snapshots.
        assertTrue(store.clearAccount(agniScopes[0]))
        assertNull(store.loadDraft(agniScopes[0], groupA))

        assertTrue(store.clearGrid("agni"))
        assertNull(store.loadDraft(agniScopes[1], groupA))
        assertNull(store.loadDraft(agniScopes[15], groupA))
        assertEquals("Sub OS", store.loadDraft(osgridScope, groupA)?.subject)

        val reclaimed = store.reclaimBytes(Long.MAX_VALUE)
        assertTrue(reclaimed.bytesFreed > 0L)
        assertNull(store.loadDraft(osgridScope, groupA))

        val _ = store.saveDraft(osgridScope, groupA, "Sub 5", "Body 5", null, null)
        assertTrue(store.clearAllGrids())
        assertNull(store.loadDraft(osgridScope, groupA))
    }

    @Test
    fun routineDraftWritesAvoidFullDirectoryScanUntilGlobalCapIsExceeded() {
        val dir = tempFolder.newFolder("group_notice_dir_scan")
        var now = 1_000L
        val store = GroupNoticeComposerStore(
            rootDir = dir,
            maxTotalBytes = 32L * 1024L,
            clockMs = { now },
        )

        // Seed 6 accounts.
        val scopes = (1..6).map { idx -> "agni_${idx.toString().repeat(64)}" }
        for (scope in scopes) {
            now += 10L
            val _ = store.saveDraft(scope, groupA, "Seed $scope", "Initial body", null, null)
        }

        val scansAfterSeed = store.directoryScanCountForTest
        // 20 routine draft updates well under the 32 KiB cap should not rescan all directories.
        repeat(20) { iteration ->
            now += 10L
            val _ = store.saveDraft(
                accountScope = scopes.first(),
                groupId = groupA,
                subject = "Update $iteration",
                body = "Typing update $iteration",
                attachmentItemId = null,
                attachmentName = null,
            )
        }
        assertEquals(
            "Routine writes below maxTotalBytes should not rescan all account directories",
            scansAfterSeed,
            store.directoryScanCountForTest,
        )

        // Now exceed maxTotalBytes with a smaller-cap store pointing at the same directory and verify eviction still works.
        val tightStore = GroupNoticeComposerStore(
            rootDir = dir,
            maxTotalBytes = 1024L,
            clockMs = { now },
        )
        now += 10L
        val _ = tightStore.saveDraft(
            accountScope = scopes.last(),
            groupId = groupB,
            subject = "Overflow Trigger",
            body = "x".repeat(900),
            attachmentItemId = null,
            attachmentName = null,
        )
        assertTrue(
            "Exceeding maxTotalBytes should trigger global cap directory scan",
            tightStore.directoryScanCountForTest > 0,
        )
        val totalBytesAfterCap = tightStore.perGridBytesOnDisk().values.sum() + tightStore.sharedLegacyBytesOnDisk()
        assertTrue(
            "Global byte cap enforcement should trim oldest drafts to fit or near cap",
            totalBytesAfterCap <= 2048L,
        )
    }
}
