package app.linkpoint.viewer.data

import app.linkpoint.core.model.GroupNotice
import app.linkpoint.core.model.GroupNoticeSummary
import app.linkpoint.core.model.NoticeAttachmentState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID

class GroupNoticeDigestCacheStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val hashA = "a".repeat(64)
    private val hashB = "b".repeat(64)
    private val scopeAgniA = "agni_$hashA"
    private val scopeAgniB = "agni_$hashB"
    private val scopeAditiA = "aditi_$hashA"

    @Test
    fun publishedSnapshotHidesDepartedMutedAndUnresolvedGroupRowsAndMarkers() {
        val allowed = UUID.randomUUID()
        val departed = UUID.randomUUID()
        val allowedId = UUID.randomUUID().toString()
        val departedId = UUID.randomUUID().toString()
        val snapshot = GroupNoticeDigestSnapshot(
            savedAtMs = 1L,
            notices = listOf(
                CachedGroupNoticeEntry(allowedId, allowed.toString(), "Allowed", "Allowed notice", "Sender", 1L),
                CachedGroupNoticeEntry(departedId, departed.toString(), "Departed", "Private notice", "Sender", 2L),
            ),
            readNoticeIds = listOf(allowedId, departedId),
            attachmentStates = mapOf(allowedId to "ACCEPTED", departedId to "DECLINED"),
        )
        val visible = snapshot.forEligibleGroups(setOf(allowed))
        assertEquals(listOf(allowedId), visible.notices.map { it.noticeId })
        assertEquals(listOf(allowedId), visible.readNoticeIds)
        assertEquals(mapOf(allowedId to "ACCEPTED"), visible.attachmentStates)
        val unresolved = snapshot.forEligibleGroups(emptySet())
        assertTrue(unresolved.notices.isEmpty())
        assertTrue(unresolved.readNoticeIds.isEmpty())
        assertTrue(unresolved.attachmentStates.isEmpty())
    }

    @Test
    fun roundTripPersistsNoticesReadMarkersAndAttachmentStatesAtomically() {
        val root = tempFolder.newFolder("digest_cache")
        val store = GroupNoticeDigestCacheStore(rootDir = root)
        val groupId = UUID.fromString("10000000-0000-0000-0000-000000000001")
        val liveId = UUID.fromString("20000000-0000-0000-0000-000000000001")
        val archivedId = UUID.fromString("20000000-0000-0000-0000-000000000002")

        val live = GroupNotice(
            id = liveId,
            groupId = groupId,
            groupName = "Builders Collective",
            senderName = "Alice Builder",
            subject = "Monthly Gift",
            body = "Claim your free toolbox!",
            timestampMs = 1_700_000_500_000L,
            hasAttachment = true,
            attachmentAssetType = 6,
            attachmentName = "Toolbox v2",
            attachmentState = NoticeAttachmentState.ACCEPTED,
        )
        val archived = GroupNoticeSummary(
            groupId = groupId,
            noticeId = archivedId,
            timestamp = 1_700_000_200L,
            fromName = "Bob Officer",
            subject = "Meeting Notes",
            hasAttachment = false,
            assetType = 0,
        )

        assertTrue(
            store.saveDigest(
                accountScope = scopeAgniA,
                liveNotices = listOf(live),
                archivedByGroup = mapOf(groupId to listOf(archived)),
                groupNames = mapOf(groupId to "Builders Collective"),
                readNoticeIds = setOf(archivedId),
                attachmentStates = mapOf(liveId to NoticeAttachmentState.ACCEPTED),
                lastRefreshedAtMs = 1_700_000_600_000L,
                savedAtMs = 1_700_000_601_000L,
            ),
        )

        val loaded = store.loadDigest(scopeAgniA)
        assertNotNull(loaded)
        assertEquals(GroupNoticeDigestCacheStore.SCHEMA_VERSION, loaded!!.version)
        assertEquals(1_700_000_600_000L, loaded.lastRefreshedAtMs)
        assertEquals(2, loaded.notices.size)
        assertEquals(liveId.toString(), loaded.notices[0].noticeId)
        assertEquals("Toolbox v2", loaded.notices[0].attachmentName)
        assertEquals(archivedId.toString(), loaded.notices[1].noticeId)
        assertEquals(1_700_000_200_000L, loaded.notices[1].timestampMs)
        assertEquals(setOf(archivedId), loaded.readNoticeUuidSet())
        assertEquals(mapOf(liveId to NoticeAttachmentState.ACCEPTED), loaded.attachmentStateMap())

        // No leftover .tmp files after atomic rename.
        val tmpFiles = root.walkTopDown().filter { it.isFile && it.name.endsWith(".tmp") }.toList()
        assertTrue("Expected no leftover .tmp files, found $tmpFiles", tmpFiles.isEmpty())
    }

    @Test
    fun isolatesAcrossAccountsAndGridsAndNeverWritesRawAccountNameInPaths() {
        val root = tempFolder.newFolder("digest_isolation")
        val store = GroupNoticeDigestCacheStore(rootDir = root)
        val groupId = UUID.randomUUID()
        val noticeA = GroupNoticeSummary(groupId, UUID.randomUUID(), 1_700_000_100L, "Alice", "Notice A", false, 0)
        val noticeB = GroupNoticeSummary(groupId, UUID.randomUUID(), 1_700_000_200L, "Bob", "Notice B", false, 0)
        val noticeAditi = GroupNoticeSummary(groupId, UUID.randomUUID(), 1_700_000_300L, "Carol", "Aditi Notice", false, 0)
        val nonCanonicalScope = "SecretResident.Name@customgrid"

        assertTrue(store.saveDigest(scopeAgniA, emptyList(), mapOf(groupId to listOf(noticeA)), mapOf(groupId to "G1")))
        assertTrue(store.saveDigest(scopeAgniB, emptyList(), mapOf(groupId to listOf(noticeB)), mapOf(groupId to "G2")))
        assertTrue(store.saveDigest(scopeAditiA, emptyList(), mapOf(groupId to listOf(noticeAditi)), mapOf(groupId to "G3")))
        assertTrue(store.saveDigest(nonCanonicalScope, emptyList(), mapOf(groupId to listOf(noticeA)), mapOf(groupId to "G4")))

        assertEquals(listOf("Notice A"), store.loadDigest(scopeAgniA)?.notices?.map { it.subject })
        assertEquals(listOf("Notice B"), store.loadDigest(scopeAgniB)?.notices?.map { it.subject })
        assertEquals(listOf("Aditi Notice"), store.loadDigest(scopeAditiA)?.notices?.map { it.subject })

        // Verify no path contains the raw non-canonical account name.
        val allPaths = root.walkTopDown().map { it.absolutePath }.toList()
        assertTrue(
            "Raw account name must never appear in filesystem paths: $allPaths",
            allPaths.none { it.contains("SecretResident", ignoreCase = true) },
        )

        // Clearing one grid must not affect another grid.
        val _ = store.clearGrid("agni")
        assertNull(store.loadDigest(scopeAgniA))
        assertNull(store.loadDigest(scopeAgniB))
        assertEquals(listOf("Aditi Notice"), store.loadDigest(scopeAditiA)?.notices?.map { it.subject })
    }

    @Test
    fun failsClosedOnCorruptJsonAndVersionMismatch() {
        val root = tempFolder.newFolder("digest_corrupt")
        val store = GroupNoticeDigestCacheStore(rootDir = root)
        val targetDir = File(File(root, "agni"), hashA).apply { mkdirs() }
        val targetFile = File(targetDir, "digest.json")

        targetFile.writeText("{not valid json!!!")
        assertNull(store.loadDigest(scopeAgniA))

        targetFile.writeText("""{"version":999,"savedAtMs":1700000000000,"notices":[]}""")
        assertNull(store.loadDigest(scopeAgniA))
    }

    @Test
    fun enforcesNoticeCountAndByteSizeCaps() {
        val root = tempFolder.newFolder("digest_caps")
        val store = GroupNoticeDigestCacheStore(
            rootDir = root,
            maxBytesPerAccount = 4L * 1024L,
            maxNoticesPerAccount = 15,
        )
        val groupId = UUID.randomUUID()
        val summaries = (1..50).map { i ->
            GroupNoticeSummary(
                groupId = groupId,
                noticeId = UUID(0L, i.toLong()),
                timestamp = 1_700_000_000L + i * 10L,
                fromName = "Sender Number $i",
                subject = "Long Subject Line Number $i " + "X".repeat(80),
                hasAttachment = i % 2 == 0,
                assetType = 7,
            )
        }

        assertTrue(
            store.saveDigest(
                accountScope = scopeAgniA,
                liveNotices = emptyList(),
                archivedByGroup = mapOf(groupId to summaries),
                groupNames = mapOf(groupId to "Bounded Group"),
            ),
        )

        val file = File(File(File(root, "agni"), hashA), "digest.json")
        assertTrue(file.isFile)
        assertTrue("Expected file size <= 4096 bytes, was ${file.length()}", file.length() <= 4096L)

        val loaded = store.loadDigest(scopeAgniA)
        assertNotNull(loaded)
        assertTrue(loaded!!.notices.size <= 15)
        // Newest notice (i = 50) must be preserved at the top.
        assertEquals(UUID(0L, 50L).toString(), loaded.notices.first().noticeId)
    }

    @Test
    fun staleWriteEpochIsRejectedAfterClearAccountAndClearGrid() {
        val root = tempFolder.newFolder("digest_epoch")
        val store = GroupNoticeDigestCacheStore(rootDir = root)
        val groupId = UUID.randomUUID()
        val summary = GroupNoticeSummary(groupId, UUID.randomUUID(), 1_700_000_100L, "Alice", "Hello", false, 0)

        val epochBeforeClear = store.currentWriteEpoch(scopeAgniA)
        val _ = store.clearAccount(scopeAgniA)

        assertFalse(
            store.saveDigest(
                accountScope = scopeAgniA,
                liveNotices = emptyList(),
                archivedByGroup = mapOf(groupId to listOf(summary)),
                groupNames = mapOf(groupId to "G"),
                expectedEpoch = epochBeforeClear,
            ),
        )
        assertNull(store.loadDigest(scopeAgniA))

        val freshEpoch = store.currentWriteEpoch(scopeAgniA)
        assertTrue(
            store.saveDigest(
                accountScope = scopeAgniA,
                liveNotices = emptyList(),
                archivedByGroup = mapOf(groupId to listOf(summary)),
                groupNames = mapOf(groupId to "G"),
                expectedEpoch = freshEpoch,
            ),
        )
        assertNotNull(store.loadDigest(scopeAgniA))
    }

    @Test
    fun reportsPerGridAndSharedLegacyBytesOnDiskSeparately() {
        val root = tempFolder.newFolder("digest_accounting")
        val store = GroupNoticeDigestCacheStore(rootDir = root)
        val groupId = UUID.randomUUID()
        val noticeA = GroupNoticeSummary(groupId, UUID.randomUUID(), 1_700_000_100L, "Alice", "Agni A", false, 0)
        val noticeB = GroupNoticeSummary(groupId, UUID.randomUUID(), 1_700_000_200L, "Bob", "Agni B", false, 0)
        val noticeAditi = GroupNoticeSummary(groupId, UUID.randomUUID(), 1_700_000_300L, "Carol", "Aditi A", false, 0)
        val fallbackScope = "LegacyResident@custom"

        assertTrue(store.perGridBytesOnDisk().isEmpty())
        assertEquals(0L, store.sharedLegacyBytesOnDisk())

        assertTrue(store.saveDigest(scopeAgniA, emptyList(), mapOf(groupId to listOf(noticeA)), mapOf(groupId to "G1")))
        assertTrue(store.saveDigest(scopeAgniB, emptyList(), mapOf(groupId to listOf(noticeB)), mapOf(groupId to "G2")))
        assertTrue(store.saveDigest(scopeAditiA, emptyList(), mapOf(groupId to listOf(noticeAditi)), mapOf(groupId to "G3")))
        assertTrue(store.saveDigest(fallbackScope, emptyList(), mapOf(groupId to listOf(noticeA)), mapOf(groupId to "G4")))

        val agniFileA = File(File(File(root, "agni"), hashA), "digest.json")
        val agniFileB = File(File(File(root, "agni"), hashB), "digest.json")
        val aditiFileA = File(File(File(root, "aditi"), hashA), "digest.json")
        val fallbackFile = File(File(root, GroupNoticeDigestCacheStore.fallbackAccountDirName(fallbackScope)), "digest.json")

        val perGrid = store.perGridBytesOnDisk()
        assertEquals(setOf("agni", "aditi"), perGrid.keys)
        assertEquals(agniFileA.length() + agniFileB.length(), perGrid["agni"])
        assertEquals(aditiFileA.length(), perGrid["aditi"])
        assertEquals(fallbackFile.length(), store.sharedLegacyBytesOnDisk())
    }

    @Test
    fun reclaimBytesEvictsOldestDirectoriesFirstAndIncrementsRevision() {
        val root = tempFolder.newFolder("digest_reclaim")
        val store = GroupNoticeDigestCacheStore(rootDir = root)
        val groupId = UUID.randomUUID()
        val noticeOld = GroupNoticeSummary(groupId, UUID.randomUUID(), 1_700_000_100L, "Alice", "Old Notice", false, 0)
        val noticeNew = GroupNoticeSummary(groupId, UUID.randomUUID(), 1_700_000_200L, "Bob", "New Notice", false, 0)

        assertTrue(store.saveDigest(scopeAgniA, emptyList(), mapOf(groupId to listOf(noticeOld)), mapOf(groupId to "G1")))
        val oldFile = File(File(File(root, "agni"), hashA), "digest.json")
        assertTrue(oldFile.setLastModified(1_000L))

        assertTrue(store.saveDigest(scopeAditiA, emptyList(), mapOf(groupId to listOf(noticeNew)), mapOf(groupId to "G2")))
        val newFile = File(File(File(root, "aditi"), hashA), "digest.json")
        assertTrue(newFile.setLastModified(5_000L))

        val revBeforeNoop = store.revision.value
        val noop = store.reclaimBytes(0L)
        assertEquals(0, noop.filesRemoved)
        assertEquals(0L, noop.bytesFreed)
        assertEquals(revBeforeNoop, store.revision.value)

        val expectedFreed = oldFile.length()
        val reclaimed = store.reclaimBytes(1L)
        assertEquals(1, reclaimed.filesRemoved)
        assertEquals(expectedFreed, reclaimed.bytesFreed)
        assertEquals(revBeforeNoop + 1L, store.revision.value)
        assertNull(store.loadDigest(scopeAgniA))
        assertNotNull(store.loadDigest(scopeAditiA))
        assertFalse(store.perGridBytesOnDisk().containsKey("agni"))
        assertTrue((store.perGridBytesOnDisk()["aditi"] ?: 0L) > 0L)
    }

    @Test
    fun reclaimedAccountRejectsPreEvictionWritesWithoutInvalidatingOtherAccounts() {
        val groupId = UUID.randomUUID()
        val summary = GroupNoticeSummary(groupId, UUID.randomUUID(), 1_700_000_100L, "Alice", "Notice", false, 0)
        for ((index, victimScope) in listOf(scopeAgniA, "LegacyResident@custom").withIndex()) {
            val root = tempFolder.newFolder("reclaim_epoch_$index")
            val store = GroupNoticeDigestCacheStore(rootDir = root)
            fun save(scope: String, epoch: GroupNoticeDigestCacheStore.WriteEpoch? = null): Boolean = store.saveDigest(
                accountScope = scope,
                liveNotices = emptyList(),
                archivedByGroup = mapOf(groupId to listOf(summary)),
                groupNames = mapOf(groupId to "Group"),
                expectedEpoch = epoch,
            )

            assertTrue(save(victimScope))
            val victimDir = if (victimScope == scopeAgniA) {
                File(File(root, "agni"), hashA)
            } else {
                File(root, GroupNoticeDigestCacheStore.fallbackAccountDirName(victimScope))
            }
            assertTrue(File(victimDir, "digest.json").setLastModified(1_000L))
            assertTrue(save(scopeAditiA))
            val otherFile = File(File(File(root, "aditi"), hashA), "digest.json")
            assertTrue(otherFile.setLastModified(5_000L))
            val victimEpoch = store.currentWriteEpoch(victimScope)
            val otherEpoch = store.currentWriteEpoch(scopeAditiA)

            assertTrue(store.reclaimBytes(1L).bytesFreed > 0L)
            assertNull(store.loadDigest(victimScope))
            assertFalse(save(victimScope, victimEpoch))
            assertNull(store.loadDigest(victimScope))
            assertEquals(otherEpoch, store.currentWriteEpoch(scopeAditiA))
            assertTrue(save(scopeAditiA, otherEpoch))
            assertTrue(save(victimScope, store.currentWriteEpoch(victimScope)))
            assertNotNull(store.loadDigest(victimScope))
        }
    }

    @Test
    fun clearedSnapshotCannotBePublishedAfterDiskLoad() {
        val store = GroupNoticeDigestCacheStore(rootDir = tempFolder.newFolder("publish_epoch"))
        val beforeClear = store.currentWriteEpoch(scopeAgniA)
        val unrelated = store.currentWriteEpoch(scopeAditiA)
        var published = false
        val _ = store.clearGrid("agni")
        assertFalse(store.publishIfEpochCurrent(scopeAgniA, beforeClear) { published = true })
        assertFalse(published)
        assertTrue(store.publishIfEpochCurrent(scopeAditiA, unrelated) { published = true })
        assertTrue(published)
        published = false
        assertTrue(store.publishIfEpochCurrent(scopeAgniA, store.currentWriteEpoch(scopeAgniA)) { published = true })
        assertTrue(published)
    }

    @Test
    fun matchesGridRecognizesCanonicalScopesAndRejectsFallbackScopes() {
        assertTrue(GroupNoticeDigestCacheStore.matchesGrid(scopeAgniA, "agni"))
        assertTrue(GroupNoticeDigestCacheStore.matchesGrid("  $scopeAgniA  ", "AGNI"))
        assertFalse(GroupNoticeDigestCacheStore.matchesGrid(scopeAgniA, "aditi"))
        assertFalse(GroupNoticeDigestCacheStore.matchesGrid("LegacyResident@agni", "agni"))
        assertFalse(GroupNoticeDigestCacheStore.matchesGrid("", "agni"))
    }
}
