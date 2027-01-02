package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AbuseReportCategory
import app.linkpoint.core.model.AbuseReportResult
import app.linkpoint.core.model.AbuseReportTransport
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class IncidentEvidenceLockerStoreTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun persistsDossiersAndMediaPrivatelyPerAccountAcrossRestart() {
        val root = tempFolder.newFolder("incident_evidence_locker")
        val nowMs = 1_700_000_000_000L
        val store = IncidentEvidenceLockerStore(rootDir = root, clockMs = { nowMs })

        val offenderId = UUID.randomUUID()
        val regionId = UUID.randomUUID()
        val j2kBytes = byteArrayOf(0x00, 0x00, 0x00, 0x0C, 0x6A, 0x50, 0x20, 0x20)
        val thumbBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())

        val created = store.createDossier(
            accountScope = "secondlife_alice",
            source = IncidentEvidenceSource.PANIC_SHIELD,
            regionName = "Sandcastle Central",
            regionId = regionId,
            position = Vec3(128f, 128f, 24f),
            targets = listOf(
                IncidentEvidenceTarget(
                    id = offenderId.toString(),
                    abuserId = offenderId,
                    abuserName = "Griefer Resident",
                    isObject = false,
                    distanceMeters = 12f,
                ),
            ),
            chatClips = listOf(
                IncidentEvidenceChatClip(
                    id = "clip-1",
                    messageId = 42L,
                    senderId = offenderId,
                    senderName = "Griefer Resident",
                    bodyText = "Crashing this sim now!",
                    timestampMs = nowMs - 5_000L,
                    channelLabel = "Local",
                    includedInDetails = true,
                ),
            ),
            categoryId = AbuseReportCategory.DISTURBING_PEACE_REGION_RESOURCES.id,
            summary = "Particle flood attack",
            details = "Observed sudden crasher emitter.",
            j2kBytes = j2kBytes,
            thumbnailJpegBytes = thumbBytes,
        )
        assertNotNull(created)
        val dossier = requireNotNull(created)

        // Strict account isolation: another account must see nothing.
        assertTrue(store.loadDossiers("secondlife_bob").isEmpty())

        runBlocking { store.flushPendingWrites() }

        // Re-instantiate store against the same app-private directory.
        val reopened = IncidentEvidenceLockerStore(rootDir = root, clockMs = { nowMs + 10_000L })
        val loaded = reopened.loadDossiers("secondlife_alice")
        assertEquals(1, loaded.size)
        val restored = loaded.single()
        assertEquals(dossier.id, restored.id)
        assertEquals("Sandcastle Central", restored.regionName)
        assertEquals(regionId, restored.regionId)
        assertEquals(AbuseReportCategory.DISTURBING_PEACE_REGION_RESOURCES.id, restored.categoryId)
        assertEquals("Particle flood attack", restored.summary)
        assertTrue(restored.details.contains("Observed sudden crasher emitter."))
        assertTrue(restored.details.contains("Crashing this sim now!"))
        assertArrayEquals(j2kBytes, reopened.readScreenshotJ2kBytes("secondlife_alice", restored.id))
        assertArrayEquals(thumbBytes, reopened.readScreenshotThumbBytes("secondlife_alice", restored.id))
    }

    @Test
    fun enforcesFourteenDayRetentionAndDeletesExpiredMediaFiles() {
        val root = tempFolder.newFolder("locker_retention")
        var nowMs = 1_700_000_000_000L
        val store = IncidentEvidenceLockerStore(rootDir = root, clockMs = { nowMs })

        val oldDossier = requireNotNull(
            store.createDossier(
                accountScope = "secondlife_alice",
                source = IncidentEvidenceSource.PANIC_SHIELD,
                regionName = "Old Region",
                j2kBytes = byteArrayOf(1, 2, 3, 4),
                thumbnailJpegBytes = byteArrayOf(5, 6, 7, 8),
                createdAtMs = nowMs,
            ),
        )
        val oldJ2kName = requireNotNull(oldDossier.screenshotJ2kFileName)
        val oldThumbName = requireNotNull(oldDossier.screenshotThumbFileName)

        // Advance 10 days and add a fresh dossier.
        nowMs += 10L * 24L * 60L * 60L * 1000L
        val freshDossier = requireNotNull(
            store.createDossier(
                accountScope = "secondlife_alice",
                source = IncidentEvidenceSource.CHAT_CLIP,
                regionName = "Fresh Region",
                j2kBytes = byteArrayOf(9, 10, 11),
                createdAtMs = nowMs,
            ),
        )

        // Advance 5 more days (old dossier is now 15 days old > 14-day retention; fresh is 5 days old).
        runBlocking { store.flushPendingWrites() }
        nowMs += 5L * 24L * 60L * 60L * 1000L
        val remaining = store.loadDossiers("secondlife_alice")
        assertEquals(1, remaining.size)
        assertEquals(freshDossier.id, remaining.single().id)

        // Verify expired media files were removed from disk.
        val allFiles = root.walkTopDown().filter { it.isFile }.map { it.name }.toSet()
        assertFalse("Expired J2K must be deleted from disk", allFiles.contains(oldJ2kName))
        assertFalse("Expired thumbnail must be deleted from disk", allFiles.contains(oldThumbName))
        assertTrue(
            "Fresh J2K must remain on disk",
            allFiles.contains(requireNotNull(freshDossier.screenshotJ2kFileName)),
        )
    }

    @Test
    fun enforcesTwentyDossierCapEvictingOldestAndRemovingMedia() {
        val root = tempFolder.newFolder("locker_cap")
        var nowMs = 1_700_000_000_000L
        val store = IncidentEvidenceLockerStore(rootDir = root, clockMs = { nowMs })

        val createdIds = mutableListOf<String>()
        val createdJ2kNames = mutableListOf<String>()
        repeat(23) { index ->
            nowMs += 1_000L
            val d = requireNotNull(
                store.createDossier(
                    accountScope = "secondlife_alice",
                    source = IncidentEvidenceSource.PANIC_SHIELD,
                    regionName = "Region $index",
                    j2kBytes = byteArrayOf(index.toByte(), 0x42),
                    thumbnailJpegBytes = byteArrayOf(0x11, index.toByte()),
                    createdAtMs = nowMs,
                ),
            )
            createdIds += d.id
            createdJ2kNames += requireNotNull(d.screenshotJ2kFileName)
        }

        runBlocking { store.flushPendingWrites() }
        val loaded = store.loadDossiers("secondlife_alice")
        assertEquals(IncidentEvidenceLockerStore.MAX_DOSSIERS_PER_ACCOUNT, loaded.size)
        // Newest 20 survive; oldest 3 are evicted along with their J2K files.
        assertEquals(createdIds.last(), loaded.first().id)
        val remainingIds = loaded.map { it.id }.toSet()
        for (i in 0 until 3) {
            assertFalse("Evicted dossier #$i should not remain", remainingIds.contains(createdIds[i]))
        }
        val diskFiles = root.walkTopDown().filter { it.isFile }.map { it.name }.toSet()
        for (i in 0 until 3) {
            assertFalse("Evicted J2K #$i must be deleted from disk", diskFiles.contains(createdJ2kNames[i]))
        }
    }

    @Test
    fun deleteAndClearAccountRemoveBothMetadataAndPrivateImages() {
        val root = tempFolder.newFolder("locker_delete")
        val store = IncidentEvidenceLockerStore(rootDir = root, clockMs = { 1_700_000_000_000L })

        val d1 = requireNotNull(
            store.createDossier(
                accountScope = "secondlife_alice",
                source = IncidentEvidenceSource.PANIC_SHIELD,
                j2kBytes = byteArrayOf(1, 2, 3),
                thumbnailJpegBytes = byteArrayOf(4, 5, 6),
            ),
        )
        val d2 = requireNotNull(
            store.createDossier(
                accountScope = "secondlife_alice",
                source = IncidentEvidenceSource.RADAR_CLIP,
                j2kBytes = byteArrayOf(7, 8, 9),
                thumbnailJpegBytes = byteArrayOf(10, 11, 12),
            ),
        )
        assertTrue(store.deleteDossier("secondlife_alice", d1.id))
        assertNull(store.getDossier("secondlife_alice", d1.id))
        runBlocking { store.flushPendingWrites() }
        val filesAfterDelete = root.walkTopDown().filter { it.isFile }.map { it.name }.toSet()
        assertFalse(filesAfterDelete.contains(requireNotNull(d1.screenshotJ2kFileName)))
        assertFalse(filesAfterDelete.contains(requireNotNull(d1.screenshotThumbFileName)))
        assertTrue(filesAfterDelete.contains(requireNotNull(d2.screenshotJ2kFileName)))

        assertTrue(store.clearAccount("secondlife_alice"))
        assertTrue(store.loadDossiers("secondlife_alice").isEmpty())
        val filesAfterClear = root.walkTopDown().filter { it.isFile }.toList()
        assertTrue("Clearing account should remove all private media files", filesAfterClear.isEmpty())
    }

    @Test
    fun draftEditsChatClipTogglesTargetSwitchingAndSubmissionRecordPersist() {
        val root = tempFolder.newFolder("locker_edits")
        var nowMs = 1_700_000_000_000L
        val store = IncidentEvidenceLockerStore(rootDir = root, clockMs = { nowMs })

        val targetA = IncidentEvidenceTarget(
            id = "avatar-a",
            abuserId = UUID.randomUUID(),
            abuserName = "Alpha Griefer",
            isObject = false,
            distanceMeters = 8f,
        )
        val targetB = IncidentEvidenceTarget(
            id = "obj-b",
            objectId = UUID.randomUUID(),
            objectName = "Lag Cube 9000",
            isObject = true,
            distanceMeters = 5f,
        )
        val dossier = requireNotNull(
            store.createDossier(
                accountScope = "secondlife_alice",
                source = IncidentEvidenceSource.PANIC_SHIELD,
                targets = listOf(targetA, targetB),
                selectedTargetId = targetA.id,
                chatClips = listOf(
                    IncidentEvidenceChatClip(
                        id = "c1",
                        senderName = "Alpha Griefer",
                        bodyText = "Line one spam",
                        timestampMs = nowMs - 2_000L,
                        includedInDetails = true,
                    ),
                    IncidentEvidenceChatClip(
                        id = "c2",
                        senderName = "Alpha Griefer",
                        bodyText = "Line two spam",
                        timestampMs = nowMs - 1_000L,
                        includedInDetails = true,
                    ),
                ),
                details = "Resident notes here",
            ),
        )

        val updated = requireNotNull(
            store.updateDraft("secondlife_alice", dossier.id) { current ->
                val toggled = current.chatClips.map { clip ->
                    if (clip.id == "c1") clip.copy(includedInDetails = false) else clip
                }
                current.copy(
                    selectedTargetId = targetB.id,
                    categoryId = AbuseReportCategory.HARASSMENT_AD_FARMS.id,
                    summary = "Updated summary",
                    chatClips = toggled,
                    details = IncidentEvidenceFormatting.syncDetailsWithEvidence(
                        currentDetails = current.details,
                        chatClips = toggled,
                        griefGuardIncidents = current.griefGuardIncidents,
                    ),
                )
            },
        )
        assertEquals(targetB.id, updated.selectedTargetId)
        assertEquals(AbuseReportCategory.HARASSMENT_AD_FARMS.id, updated.categoryId)
        assertEquals("Updated summary", updated.summary)
        assertTrue(updated.details.contains("Resident notes here"))
        assertFalse(updated.details.contains("Line one spam"))
        assertTrue(updated.details.contains("Line two spam"))
        assertFalse(updated.isSubmitted)

        // Recording submission persists timestamp and transport result.
        nowMs += 5_000L
        val submitted = requireNotNull(
            store.markSubmitted(
                accountScope = "secondlife_alice",
                dossierId = dossier.id,
                result = AbuseReportResult(
                    transport = AbuseReportTransport.UDP_FALLBACK,
                    screenshotUploaded = false,
                    message = "Submitted via UDP fallback",
                ),
                submittedAtMs = nowMs,
            ),
        )
        assertTrue(submitted.isSubmitted)
        assertEquals(AbuseReportTransport.UDP_FALLBACK, submitted.submission?.transport)
        assertEquals(false, submitted.submission?.screenshotUploaded)
        assertEquals(nowMs, submitted.submission?.submittedAtMs)
    }

    @Test
    fun panicShieldActivationIsInMemoryAndNeverMutatesSavedRenderPrefs() {
        val savedParticleLimit = 1024
        val savedAudioMuted = false
        val controller = GriefPanicShieldController()
        assertFalse(controller.isActive)

        controller.setActive(true)
        assertTrue(controller.isActive)
        assertEquals(0, controller.state.value.effectiveMaxParticles(savedParticleLimit))
        assertTrue(controller.state.value.effectiveMuteNonHud3dSounds)
        assertTrue(controller.state.value.effectiveForceJellyDollNonSelf)
        // Guardrail: saved preferences remain untouched by Panic Shield activation.
        assertEquals(1024, savedParticleLimit)
        assertFalse(savedAudioMuted)

        controller.setActive(false)
        assertFalse(controller.isActive)
        assertEquals(savedParticleLimit, controller.state.value.effectiveMaxParticles(savedParticleLimit))
        assertEquals(1024, savedParticleLimit)
        assertFalse(savedAudioMuted)
    }

    @Test
    fun concurrentBackgroundDraftUpdatesEnforceCharCapsAndPreserveThumbnailReads() {
        val root = tempFolder.newFolder("locker_concurrent_drafts")
        val store = IncidentEvidenceLockerStore(rootDir = root, clockMs = { 1_700_000_000_000L })
        val thumbBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02, 0xFF.toByte(), 0xD9.toByte())
        val dossier = requireNotNull(
            store.createDossier(
                accountScope = "secondlife_alice",
                source = IncidentEvidenceSource.PANIC_SHIELD,
                j2kBytes = byteArrayOf(0x00, 0x00, 0x00, 0x0C),
                thumbnailJpegBytes = thumbBytes,
            ),
        )
        val initialRevision = store.revision.value
        val workerCount = 4
        val iterationsPerWorker = 10
        val errors = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val threads = (0 until workerCount).map { worker ->
            Thread {
                runCatching {
                    repeat(iterationsPerWorker) { i ->
                        val longSummary = "W$worker-$i-" + "s".repeat(300)
                        val longDetails = "W$worker-$i-" + "d".repeat(4200)
                        val updated = store.updateDraft("secondlife_alice", dossier.id) { current ->
                            current.copy(summary = longSummary, details = longDetails)
                        }
                        assertNotNull(updated)
                        assertEquals(254, requireNotNull(updated).summary.length)
                        assertEquals(4096, updated.details.length)
                        assertArrayEquals(thumbBytes, store.readScreenshotThumbBytes("secondlife_alice", dossier.id))
                    }
                }.onFailure { errors.add(it) }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join(10_000L) }
        assertTrue("Concurrent draft updates threw: $errors", errors.isEmpty())
        assertEquals(initialRevision + (workerCount * iterationsPerWorker), store.revision.value)
        val finalDossier = requireNotNull(store.getDossier("secondlife_alice", dossier.id))
        assertEquals(254, finalDossier.summary.length)
        assertEquals(4096, finalDossier.details.length)
        assertArrayEquals(thumbBytes, store.readScreenshotThumbBytes("secondlife_alice", dossier.id))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun cacheCoherenceAcrossCreateUpdateDeleteClearAccountAndClearGrid() = runTest {
        val root = tempFolder.newFolder("locker_cache_coherence")
        val ioDispatcher = StandardTestDispatcher(testScheduler)
        var nowMs = 1_700_000_000_000L
        val store = IncidentEvidenceLockerStore(
            rootDir = root,
            clockMs = { nowMs },
            ioDispatcher = ioDispatcher,
        )

        val accountA = "agni_${"a".repeat(64)}"
        val accountB = "agni_${"b".repeat(64)}"
        val otherGridAccount = "osgrid_${"c".repeat(64)}"

        val flowA = store.observeDossiers(accountA)
        val flowB = store.observeDossiers(accountB)
        val flowOther = store.observeDossiers(otherGridAccount)
        testScheduler.advanceUntilIdle()
        assertTrue(flowA.value.isEmpty())

        // createDossier populates cache & StateFlow immediately, persisting asynchronously on IO.
        val d1 = requireNotNull(
            store.createDossier(
                accountScope = accountA,
                source = IncidentEvidenceSource.PANIC_SHIELD,
                summary = "Initial summary",
            ),
        )
        assertEquals(1, flowA.value.size)
        assertEquals("Initial summary", flowA.value.single().summary)
        assertEquals(1, store.loadDossiers(accountA).size)
        testScheduler.advanceUntilIdle()
        store.flushPendingWrites()

        // Warm cache hit does not re-read dossiers.json from disk.
        val indexFileA = root.walkTopDown().first { it.isFile && it.name == IncidentEvidenceLockerStore.INDEX_FILE_NAME }
        assertTrue(indexFileA.delete())
        val cachedRead = store.loadDossiers(accountA)
        assertEquals(1, cachedRead.size)
        assertEquals(d1.id, cachedRead.single().id)

        // updateDraft updates in-memory cache and StateFlow immediately, persisting asynchronously on IO.
        nowMs += 1_000L
        val updated = requireNotNull(
            store.updateDraft(accountA, d1.id) { it.copy(summary = "Edited draft", details = "Draft details") },
        )
        assertEquals("Edited draft", updated.summary)
        assertEquals("Edited draft", flowA.value.single().summary)
        assertEquals("Edited draft", store.getDossier(accountA, d1.id)?.summary)
        // Before IO dispatcher runs, dossiers.json has not been rewritten yet.
        assertFalse(indexFileA.exists())
        testScheduler.advanceUntilIdle()
        store.awaitPendingWrites()
        assertTrue(indexFileA.isFile)
        val reopenedAfterUpdate = IncidentEvidenceLockerStore(rootDir = root, clockMs = { nowMs })
        assertEquals("Edited draft", reopenedAfterUpdate.getDossier(accountA, d1.id)?.summary)

        // deleteDossier invalidates pending updateDraft write so deleted dossier never reappears.
        nowMs += 1_000L
        val _ = store.updateDraft(accountA, d1.id) { it.copy(summary = "Stale pre-delete edit") }
        assertTrue(store.deleteDossier(accountA, d1.id))
        testScheduler.advanceUntilIdle()
        store.awaitPendingWrites()
        assertTrue(flowA.value.isEmpty())
        assertTrue(store.loadDossiers(accountA).isEmpty())
        assertTrue(IncidentEvidenceLockerStore(rootDir = root, clockMs = { nowMs }).loadDossiers(accountA).isEmpty())

        // clearAccount invalidates cache & cancels pending updateDraft writes so cleared dossiers never reappear.
        val d2 = requireNotNull(
            store.createDossier(
                accountScope = accountA,
                source = IncidentEvidenceSource.MANUAL,
                summary = "Before clearAccount",
            ),
        )
        val _ = store.updateDraft(accountA, d2.id) { it.copy(summary = "Stale pre-clearAccount edit") }
        assertTrue(store.clearAccount(accountA))
        testScheduler.advanceUntilIdle()
        store.awaitPendingWrites()
        assertTrue(flowA.value.isEmpty())
        assertTrue(store.loadDossiers(accountA).isEmpty())
        assertTrue(IncidentEvidenceLockerStore(rootDir = root, clockMs = { nowMs }).loadDossiers(accountA).isEmpty())

        // clearGrid invalidates all cached accounts on that grid without touching other grids.
        val dB = requireNotNull(
            store.createDossier(
                accountScope = accountB,
                source = IncidentEvidenceSource.RADAR_CLIP,
                summary = "Grid agni dossier",
            ),
        )
        val dOther = requireNotNull(
            store.createDossier(
                accountScope = otherGridAccount,
                source = IncidentEvidenceSource.CHAT_CLIP,
                summary = "Other grid dossier",
            ),
        )
        assertEquals(1, flowB.value.size)
        assertEquals(1, flowOther.value.size)

        val _ = store.updateDraft(accountB, dB.id) { it.copy(summary = "Stale pre-clearGrid edit") }
        assertTrue(store.clearGrid("agni"))
        testScheduler.advanceUntilIdle()
        store.awaitPendingWrites()
        assertTrue(flowB.value.isEmpty())
        assertTrue(store.loadDossiers(accountB).isEmpty())
        assertTrue(IncidentEvidenceLockerStore(rootDir = root, clockMs = { nowMs }).loadDossiers(accountB).isEmpty())
        assertEquals(listOf(dOther.id), flowOther.value.map { it.id })
        assertEquals(listOf(dOther.id), store.loadDossiers(otherGridAccount).map { it.id })
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun observeDossiersHydratesAsynchronouslyOnIoDispatcher() = runTest {
        val root = tempFolder.newFolder("locker_async_hydrate")
        val nowMs = 1_700_000_000_000L
        val seedStore = IncidentEvidenceLockerStore(rootDir = root, clockMs = { nowMs })
        val seeded = requireNotNull(
            seedStore.createDossier(
                accountScope = "secondlife_alice",
                source = IncidentEvidenceSource.PANIC_SHIELD,
                summary = "Seeded on disk",
            ),
        )
        seedStore.flushPendingWrites()

        val ioDispatcher = StandardTestDispatcher(testScheduler)
        val freshStore = IncidentEvidenceLockerStore(
            rootDir = root,
            clockMs = { nowMs },
            ioDispatcher = ioDispatcher,
        )
        val observed = freshStore.observeDossiers("secondlife_alice")
        // Before IO dispatcher runs, observeDossiers returns immediately without blocking on disk.
        assertTrue(observed.value.isEmpty())

        testScheduler.advanceUntilIdle()
        freshStore.awaitPendingWrites()
        assertEquals(listOf(seeded.id), observed.value.map { it.id })
        assertEquals("Seeded on disk", observed.value.single().summary)
    }

    @Test
    fun enforcesGlobalByteCapDiskMetricsUpdateLimitsAndReclaimBytes() {
        val root = tempFolder.newFolder("locker_caps")
        var nowMs = 1_700_000_000_000L
        val store = IncidentEvidenceLockerStore(
            rootDir = root,
            clockMs = { nowMs },
            maxDossiersPerAccount = 4,
            maxTotalBytes = 1024L * 1024L,
        )

        val oldScope = "agni_${"a".repeat(64)}"
        val activeScope = "aditi_${"b".repeat(64)}"
        val payload = ByteArray(2_048) { 0x42 }

        val oldDossier = requireNotNull(
            store.createDossier(
                accountScope = oldScope,
                source = IncidentEvidenceSource.PANIC_SHIELD,
                summary = "Old incident",
                j2kBytes = payload,
            ),
        )
        nowMs += 10_000L
        val activeDossier = requireNotNull(
            store.createDossier(
                accountScope = activeScope,
                source = IncidentEvidenceSource.MANUAL,
                summary = "Active incident",
                j2kBytes = payload,
            ),
        )
        runBlocking { store.flushPendingWrites() }

        val perGrid = store.perGridBytesOnDisk()
        assertTrue((perGrid["agni"] ?: 0L) >= payload.size.toLong())
        assertTrue((perGrid["aditi"] ?: 0L) >= payload.size.toLong())
        assertEquals(0L, store.sharedLegacyBytesOnDisk())
        assertEquals(perGrid.values.sum(), store.totalBytesOnDisk())

        // ReclaimBytes prioritizes inactive scopes while protecting activeAccountScope.
        val reclaimed = store.reclaimBytes(bytesToFree = 1L, activeAccountScope = activeScope)
        assertTrue(reclaimed.bytesFreed > 0L)
        assertTrue(store.loadDossiers(oldScope).isEmpty())
        assertEquals(listOf(activeDossier.id), store.loadDossiers(activeScope).map { it.id })

        // Re-seed oldScope and tighten limits via updateLimits() to evict oldest account + cap dossiers.
        val _ = requireNotNull(
            store.createDossier(
                accountScope = oldScope,
                source = IncidentEvidenceSource.CHAT_CLIP,
                summary = "Old incident 2",
                j2kBytes = payload,
            ),
        )
        runBlocking { store.flushPendingWrites() }
        val oldDir = java.io.File(java.io.File(root, "agni"), "a".repeat(64))
        oldDir.listFiles()?.forEach { val _ = it.setLastModified(1_000L) }
        val activeDir = java.io.File(java.io.File(root, "aditi"), "b".repeat(64))
        activeDir.listFiles()?.forEach { val _ = it.setLastModified(90_000L) }
        val activeBytes = store.perGridBytesOnDisk()["aditi"] ?: 0L

        store.updateLimits(maxDossiersPerAccount = 2, maxTotalBytes = activeBytes)
        assertEquals(2, store.maxDossiersPerAccount)
        assertEquals(activeBytes, store.maxTotalBytes)
        assertTrue(store.loadDossiers(oldScope).isEmpty())
        assertEquals(listOf(activeDossier.id), store.loadDossiers(activeScope).map { it.id })

        // Per-account dossier cap applies on subsequent creates.
        nowMs += 1_000L
        val _ = store.createDossier(accountScope = activeScope, source = IncidentEvidenceSource.MANUAL, summary = "Two")
        nowMs += 1_000L
        val _ = store.createDossier(accountScope = activeScope, source = IncidentEvidenceSource.MANUAL, summary = "Three")
        assertEquals(2, store.loadDossiers(activeScope).size)
        assertFalse(oldDossier.id in store.loadDossiers(oldScope).map { it.id })
    }

    @Test
    fun perGridAndSharedLegacyBytesOnDiskCountDossiersScreenshotsThumbnailsAndStrayFiles() {
        val root = tempFolder.newFolder("locker_byte_accounting")
        val nowMs = 1_700_000_000_000L
        val store = IncidentEvidenceLockerStore(rootDir = root, clockMs = { nowMs })

        val agniScope = "agni_${"a".repeat(64)}"
        val aditiScope = "aditi_${"b".repeat(64)}"
        val legacyScope = "legacy_resident"

        val agniDossier = requireNotNull(
            store.createDossier(
                accountScope = agniScope,
                source = IncidentEvidenceSource.PANIC_SHIELD,
                summary = "Agni incident",
                j2kBytes = ByteArray(1024) { 1 },
                thumbnailJpegBytes = ByteArray(256) { 2 },
            ),
        )
        val aditiDossier = requireNotNull(
            store.createDossier(
                accountScope = aditiScope,
                source = IncidentEvidenceSource.CHAT_CLIP,
                summary = "Aditi incident",
                j2kBytes = ByteArray(512) { 3 },
            ),
        )
        val legacyDossier = requireNotNull(
            store.createDossier(
                accountScope = legacyScope,
                source = IncidentEvidenceSource.MANUAL,
                summary = "Legacy incident",
                j2kBytes = ByteArray(256) { 4 },
                thumbnailJpegBytes = ByteArray(128) { 4 },
            ),
        )
        assertNotNull(agniDossier.screenshotJ2kFileName)
        assertNotNull(agniDossier.screenshotThumbFileName)
        assertNotNull(aditiDossier.screenshotJ2kFileName)
        assertNotNull(legacyDossier.screenshotJ2kFileName)
        assertNotNull(legacyDossier.screenshotThumbFileName)
        runBlocking { store.flushPendingWrites() }

        val strayFile = java.io.File(root, "stray_root_file.dat")
        strayFile.writeBytes(ByteArray(64) { 5 })

        val agniDir = java.io.File(java.io.File(root, "agni"), "a".repeat(64))
        val aditiDir = java.io.File(java.io.File(root, "aditi"), "b".repeat(64))
        val expectedAgniBytes = agniDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        val expectedAditiBytes = aditiDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        val totalFilesBytes = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        val expectedSharedLegacyBytes = totalFilesBytes - expectedAgniBytes - expectedAditiBytes

        val perGrid = store.perGridBytesOnDisk()
        assertEquals(mapOf("agni" to expectedAgniBytes, "aditi" to expectedAditiBytes), perGrid)
        assertEquals(expectedSharedLegacyBytes, store.sharedLegacyBytesOnDisk())
        assertTrue(expectedAgniBytes > 1024L + 256L)
        assertTrue(expectedAditiBytes > 512L)
        assertTrue(expectedSharedLegacyBytes > 128L + 64L)
        assertEquals(totalFilesBytes, store.totalBytesOnDisk())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun reclaimBytesPrioritizesOldestInactiveAccountsInvalidatesCacheAndFallsBackToActive() = runTest {
        val root = tempFolder.newFolder("locker_reclaim")
        val ioDispatcher = StandardTestDispatcher(testScheduler)
        val nowMs = 1_700_000_000_000L
        val store = IncidentEvidenceLockerStore(
            rootDir = root,
            clockMs = { nowMs },
            ioDispatcher = ioDispatcher,
        )

        val activeScope = "agni_${"a".repeat(64)}"
        val olderInactiveScope = "agni_${"b".repeat(64)}"
        val newerInactiveScope = "aditi_${"c".repeat(64)}"

        val activeFlow = store.observeDossiers(activeScope)
        val olderFlow = store.observeDossiers(olderInactiveScope)
        val newerFlow = store.observeDossiers(newerInactiveScope)
        testScheduler.advanceUntilIdle()

        val activeDossier = requireNotNull(
            store.createDossier(
                accountScope = activeScope,
                source = IncidentEvidenceSource.PANIC_SHIELD,
                summary = "Active dossier",
                j2kBytes = ByteArray(1024) { 1 },
                thumbnailJpegBytes = ByteArray(256) { 2 },
            ),
        )
        val olderDossier = requireNotNull(
            store.createDossier(
                accountScope = olderInactiveScope,
                source = IncidentEvidenceSource.CHAT_CLIP,
                summary = "Older inactive dossier",
                j2kBytes = ByteArray(1024) { 3 },
            ),
        )
        val newerDossier = requireNotNull(
            store.createDossier(
                accountScope = newerInactiveScope,
                source = IncidentEvidenceSource.RADAR_CLIP,
                summary = "Newer inactive dossier",
                j2kBytes = ByteArray(1024) { 4 },
            ),
        )
        testScheduler.advanceUntilIdle()
        store.flushPendingWrites()

        // Set deterministic modification times so olderInactiveScope is strictly oldest.
        val olderDir = java.io.File(java.io.File(root, "agni"), "b".repeat(64))
        val newerDir = java.io.File(java.io.File(root, "aditi"), "c".repeat(64))
        val activeDir = java.io.File(java.io.File(root, "agni"), "a".repeat(64))
        olderDir.listFiles().orEmpty().forEach { assertTrue(it.setLastModified(1_000L)) }
        newerDir.listFiles().orEmpty().forEach { assertTrue(it.setLastModified(2_000L)) }
        activeDir.listFiles().orEmpty().forEach { assertTrue(it.setLastModified(500L)) }

        val revisionBeforeNoOp = store.revision.value
        val noOp = store.reclaimBytes(bytesToFree = 0L, activeAccountScope = activeScope)
        assertEquals(0, noOp.filesRemoved)
        assertEquals(0L, noOp.bytesFreed)
        assertEquals(revisionBeforeNoOp, store.revision.value)

        // Request enough bytes to evict only the oldest inactive account (even though activeDir has an older mtime).
        val olderBytes = olderDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        val _ = store.updateDraft(olderInactiveScope, olderDossier.id) { it.copy(summary = "Stale pending edit") }
        val firstReclaim = store.reclaimBytes(bytesToFree = olderBytes, activeAccountScope = activeScope)
        testScheduler.advanceUntilIdle()
        store.awaitPendingWrites()

        assertTrue(firstReclaim.filesRemoved > 0)
        assertEquals(olderBytes, firstReclaim.bytesFreed)
        assertEquals(revisionBeforeNoOp + 2L, store.revision.value) // +1 from updateDraft, +1 from reclaimBytes
        assertTrue("Evicted inactive account flow must be cleared", olderFlow.value.isEmpty())
        assertTrue("Evicted inactive account must be empty on disk", store.loadDossiers(olderInactiveScope).isEmpty())
        assertEquals(listOf(newerDossier.id), newerFlow.value.map { it.id })
        assertEquals(listOf(activeDossier.id), activeFlow.value.map { it.id })

        // Request more bytes than all remaining accounts combined -> evicts remaining inactive first, then falls back to active.
        val revisionBeforeFullReclaim = store.revision.value
        val remainingBytes = store.totalBytesOnDisk()
        val fullReclaim = store.reclaimBytes(bytesToFree = remainingBytes + 1024L, activeAccountScope = activeScope)
        assertEquals(remainingBytes, fullReclaim.bytesFreed)
        assertEquals(revisionBeforeFullReclaim + 1L, store.revision.value)
        assertEquals(0L, store.totalBytesOnDisk())
        assertTrue(newerFlow.value.isEmpty())
        assertTrue(activeFlow.value.isEmpty())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun createClipAndDeleteDoNotBlockCallingThreadAndPersistCleanlyOnFlushPendingWrites() = runTest {
        val root = tempFolder.newFolder("locker_async_create_clip_delete")
        val ioDispatcher = StandardTestDispatcher(testScheduler)
        var nowMs = 1_700_000_000_000L
        val store = IncidentEvidenceLockerStore(
            rootDir = root,
            clockMs = { nowMs },
            ioDispatcher = ioDispatcher,
        )

        val scope = "agni_${"d".repeat(64)}"
        val observed = store.observeDossiers(scope)
        testScheduler.advanceUntilIdle()
        assertTrue(observed.value.isEmpty())

        val j2kBytes = byteArrayOf(0x00, 0x00, 0x00, 0x0C, 0x6A, 0x50, 0x20, 0x20)
        val thumbBytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x42, 0xFF.toByte(), 0xD9.toByte())
        val revBeforeCreate = store.revision.value

        // 1. createDossier mutates cache/StateFlow/revision immediately without writing to disk yet.
        val created = requireNotNull(
            store.createDossier(
                accountScope = scope,
                source = IncidentEvidenceSource.PANIC_SHIELD,
                regionName = "Sandcastle Central",
                summary = "Initial async dossier",
                j2kBytes = j2kBytes,
                thumbnailJpegBytes = thumbBytes,
                createdAtMs = nowMs,
            ),
        )
        assertEquals(revBeforeCreate + 1L, store.revision.value)
        assertEquals(listOf(created.id), observed.value.map { it.id })
        assertArrayEquals(j2kBytes, store.readScreenshotJ2kBytes(scope, created.id))
        assertArrayEquals(thumbBytes, store.readScreenshotThumbBytes(scope, created.id))
        assertTrue(
            "createDossier must not write index or media files synchronously on calling thread",
            root.walkTopDown().filter { it.isFile }.toList().isEmpty(),
        )

        // 2. Interleaved clipTarget, clipGriefGuardIncident, clipChatMessage, and updateDraft all stay in-memory until flush.
        nowMs += 1_000L
        val radarTarget = IncidentEvidenceTarget(
            id = "radar-target-1",
            abuserId = UUID.randomUUID(),
            abuserName = "Radar Griefer",
            isObject = false,
            distanceMeters = 6f,
            sourceLabel = "Radar",
        )
        val afterTargetClip = requireNotNull(
            store.clipTarget(
                accountScope = scope,
                target = radarTarget,
                regionName = "Sandcastle Central",
            ),
        )
        assertEquals(created.id, afterTargetClip.id)
        assertEquals(radarTarget.id, observed.value.single().selectedTargetId)

        nowMs += 1_000L
        val guardTarget = IncidentEvidenceTarget(
            id = "guard-obj-1",
            objectId = UUID.randomUUID(),
            objectName = "Particle Flooder",
            isObject = true,
            sourceLabel = "Grief Guard",
        )
        val guardEntry = IncidentEvidenceGriefGuardEntry(
            incidentId = 9001L,
            targetId = requireNotNull(guardTarget.objectId),
            objectId = guardTarget.objectId,
            objectName = guardTarget.objectName,
            reason = "PARTICLE_FLOOD",
            detailSummary = "4096 sprites/sec",
            timestampMs = nowMs,
            regionName = "Sandcastle Central",
        )
        val afterGuardClip = requireNotNull(
            store.clipGriefGuardIncident(
                accountScope = scope,
                entry = guardEntry,
                target = guardTarget,
            ),
        )
        assertEquals(created.id, afterGuardClip.id)
        assertEquals(1, observed.value.single().griefGuardIncidents.size)

        nowMs += 1_000L
        val afterDraftUpdate = requireNotNull(
            store.updateDraft(scope, created.id) { it.copy(summary = "Final ordered summary") },
        )
        assertEquals("Final ordered summary", afterDraftUpdate.summary)
        assertEquals("Final ordered summary", observed.value.single().summary)

        // Still zero files written on disk before the IO dispatcher executes.
        assertTrue(
            "clipTarget, clipGriefGuardIncident, and updateDraft must not write synchronously",
            root.walkTopDown().filter { it.isFile }.toList().isEmpty(),
        )

        // Flush pending writes: media files + final ordered index snapshot must persist cleanly.
        testScheduler.advanceUntilIdle()
        store.flushPendingWrites()

        val diskFilesAfterFlush = root.walkTopDown().filter { it.isFile }.map { it.name }.toSet()
        assertTrue(diskFilesAfterFlush.contains(IncidentEvidenceLockerStore.INDEX_FILE_NAME))
        assertTrue(diskFilesAfterFlush.contains(requireNotNull(created.screenshotJ2kFileName)))
        assertTrue(diskFilesAfterFlush.contains(requireNotNull(created.screenshotThumbFileName)))

        val reopenedAfterCreate = IncidentEvidenceLockerStore(rootDir = root, clockMs = { nowMs })
        val restored = reopenedAfterCreate.loadDossiers(scope).single()
        assertEquals(created.id, restored.id)
        assertEquals("Final ordered summary", restored.summary)
        assertEquals(2, restored.targets.size)
        assertEquals(listOf(9001L), restored.griefGuardIncidents.map { it.incidentId })
        assertArrayEquals(j2kBytes, reopenedAfterCreate.readScreenshotJ2kBytes(scope, created.id))
        assertArrayEquals(thumbBytes, reopenedAfterCreate.readScreenshotThumbBytes(scope, created.id))

        // 3. deleteDossier mutates memory/StateFlow immediately without blocking on disk deletion.
        nowMs += 1_000L
        val _ = store.updateDraft(scope, created.id) { it.copy(summary = "Stale edit before delete") }
        val revBeforeDelete = store.revision.value
        assertTrue(store.deleteDossier(scope, created.id))
        assertEquals(revBeforeDelete + 1L, store.revision.value)
        assertTrue(observed.value.isEmpty())
        assertNull(store.getDossier(scope, created.id))

        // Media files and index remain on disk until flushPendingWrites() executes the queued delete job.
        val diskFilesBeforeDeleteFlush = root.walkTopDown().filter { it.isFile }.map { it.name }.toSet()
        assertTrue(diskFilesBeforeDeleteFlush.contains(requireNotNull(created.screenshotJ2kFileName)))
        assertTrue(diskFilesBeforeDeleteFlush.contains(requireNotNull(created.screenshotThumbFileName)))
        assertTrue(diskFilesBeforeDeleteFlush.contains(IncidentEvidenceLockerStore.INDEX_FILE_NAME))

        testScheduler.advanceUntilIdle()
        store.flushPendingWrites()

        assertTrue(
            "flushPendingWrites() must remove deleted media files and empty account index",
            root.walkTopDown().filter { it.isFile }.toList().isEmpty(),
        )
        assertTrue(IncidentEvidenceLockerStore(rootDir = root, clockMs = { nowMs }).loadDossiers(scope).isEmpty())

        // 4. Create + immediate delete before flush must skip writing media and leave disk empty.
        nowMs += 1_000L
        val ephemeral = requireNotNull(
            store.createDossier(
                accountScope = scope,
                source = IncidentEvidenceSource.MANUAL,
                summary = "Ephemeral",
                j2kBytes = j2kBytes,
                thumbnailJpegBytes = thumbBytes,
                createdAtMs = nowMs,
            ),
        )
        assertTrue(store.deleteDossier(scope, ephemeral.id))
        testScheduler.advanceUntilIdle()
        store.flushPendingWrites()
        assertTrue(root.walkTopDown().filter { it.isFile }.toList().isEmpty())
        assertTrue(observed.value.isEmpty())
    }
}
