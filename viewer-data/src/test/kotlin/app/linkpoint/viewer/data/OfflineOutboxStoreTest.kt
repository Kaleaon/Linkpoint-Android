package app.linkpoint.viewer.data

import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.inventory.NotecardParser
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.KeyStoreException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class OfflineOutboxStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun newAesKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun encryptsAtRestAndPersistsAcrossStoreReinstantiation() {
        val rootDir = File(tempFolder.root, "offline_outbox")
        val key = newAesKey()
        val peerId = UUID.randomUUID()
        val folderId = UUID.randomUUID()
        val scope = "agni_alice_hash"

        val store1 = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        val imRes = store1.enqueueImReply(scope, peerId, "Bob Resident", "Secret subway IM reply")
        val noteRes = store1.enqueueNotecardDraft(scope, "Shopping List", "Weekend", "Buy boots and hair")
        val outfitRes = store1.enqueueOutfitEquip(scope, folderId, "Gala Dress", replace = true)

        assertTrue(imRes is OfflineOutboxResult.Ok)
        assertTrue(noteRes is OfflineOutboxResult.Ok)
        assertTrue(outfitRes is OfflineOutboxResult.Ok)

        // Verify raw file on disk contains no plaintext secrets.
        val encFile = File(File(rootDir, OfflineOutboxStore.sanitizeScope(scope)), "outbox.enc")
        assertTrue(encFile.isFile)
        val rawText = String(encFile.readBytes(), Charsets.ISO_8859_1)
        assertFalse(rawText.contains("Secret subway IM reply"))
        assertFalse(rawText.contains("Buy boots and hair"))
        assertFalse(rawText.contains("Shopping List"))

        // Re-instantiate store (simulating force-stop and relaunch).
        val store2 = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        val loaded = store2.loadItems(scope)
        assertEquals(3, loaded.size)
        assertTrue(loaded[0].payload is OfflineOutboxPayload.QueuedImReply)
        assertEquals("Secret subway IM reply", (loaded[0].payload as OfflineOutboxPayload.QueuedImReply).messageBody)
        assertTrue(loaded[1].payload is OfflineOutboxPayload.OfflineNotecardDraft)
        assertEquals("Buy boots and hair", (loaded[1].payload as OfflineOutboxPayload.OfflineNotecardDraft).bodyText)
        assertTrue(loaded[2].payload is OfflineOutboxPayload.DeferredOutfitEquip)
        assertEquals(folderId.toString(), (loaded[2].payload as OfflineOutboxPayload.DeferredOutfitEquip).folderId)
    }

    @Test
    fun failsClosedWithoutWritingPlaintextWhenKeystoreUnavailable() {
        val rootDir = File(tempFolder.root, "offline_outbox_fail_closed")
        val store = OfflineOutboxStore(
            rootDir = rootDir,
            keyProvider = { throw KeyStoreException("Hardware keystore unavailable") },
        )

        val res = store.enqueueNotecardDraft(
            accountScope = "agni_alice",
            title = "Private Draft",
            bodyText = "Must never touch disk in plaintext",
        )
        assertTrue(res is OfflineOutboxResult.Error)
        assertEquals(OfflineOutboxError.ENCRYPTION_UNAVAILABLE, (res as OfflineOutboxResult.Error).code)
        assertFalse(File(rootDir, "agni_alice/outbox.enc").exists())
    }

    @Test
    fun isolatesItemsStrictlyByCanonicalAccountScope() {
        val rootDir = File(tempFolder.root, "offline_outbox_isolation")
        val key = newAesKey()
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })

        val mainScope = "agni_main_avatar"
        val altScope = "agni_alt_avatar"
        val aditiScope = "aditi_main_avatar"

        assertTrue(store.enqueueNotecardDraft(mainScope, "Main Note", "", "Main body") is OfflineOutboxResult.Ok)
        assertTrue(store.enqueueNotecardDraft(altScope, "Alt Note", "", "Alt body") is OfflineOutboxResult.Ok)

        assertEquals(1, store.loadItems(mainScope).size)
        assertEquals("Main Note", (store.loadItems(mainScope)[0].payload as OfflineOutboxPayload.OfflineNotecardDraft).title)
        assertEquals(1, store.loadItems(altScope).size)
        assertEquals("Alt Note", (store.loadItems(altScope)[0].payload as OfflineOutboxPayload.OfflineNotecardDraft).title)
        assertTrue(store.loadItems(aditiScope).isEmpty())
    }

    @Test
    fun enforcesNotecard65536ByteUtf8Limit() {
        val rootDir = File(tempFolder.root, "offline_outbox_limit")
        val key = newAesKey()
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        val scope = "agni_alice"

        val exactLimitBody = "a".repeat(NotecardParser.MAX_NOTECARD_BODY_BYTES)
        val exactRes = store.enqueueNotecardDraft(scope, "Exact", "", exactLimitBody)
        assertTrue(exactRes is OfflineOutboxResult.Ok)

        val overLimitBody = "a".repeat(NotecardParser.MAX_NOTECARD_BODY_BYTES + 1)
        val overRes = store.enqueueNotecardDraft(scope, "TooBig", "", overLimitBody)
        assertTrue(overRes is OfflineOutboxResult.Error)
        assertEquals(OfflineOutboxError.NOTECARD_TOO_LARGE, (overRes as OfflineOutboxResult.Error).code)

        // Multi-byte UTF-8 character (3 bytes each) exceeding 65,536 bytes.
        val multiByteOver = "\u2603".repeat(21_846) // 65,538 bytes
        val multiRes = store.enqueueNotecardDraft(scope, "MultiByteTooBig", "", multiByteOver)
        assertTrue(multiRes is OfflineOutboxResult.Error)
        assertEquals(OfflineOutboxError.NOTECARD_TOO_LARGE, (multiRes as OfflineOutboxResult.Error).code)
    }

    @Test
    fun replaceOutfitReplacesPriorPendingReplaceOutfitEntryOnly() {
        val rootDir = File(tempFolder.root, "offline_outbox_outfit")
        val key = newAesKey()
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        val scope = "agni_alice"

        val outfit1 = UUID.randomUUID()
        val outfit2 = UUID.randomUUID()
        val addAccessory = UUID.randomUUID()

        assertTrue(store.enqueueOutfitEquip(scope, outfit1, "Outfit One", replace = true) is OfflineOutboxResult.Ok)
        assertTrue(store.enqueueOutfitEquip(scope, addAccessory, "Glasses", replace = false) is OfflineOutboxResult.Ok)
        assertTrue(store.enqueueOutfitEquip(scope, outfit2, "Outfit Two", replace = true) is OfflineOutboxResult.Ok)

        val loaded = store.loadItems(scope)
        assertEquals(2, loaded.size)
        val payloads = loaded.map { it.payload as OfflineOutboxPayload.DeferredOutfitEquip }
        assertTrue(payloads.any { it.folderId == addAccessory.toString() && !it.replace })
        assertTrue(payloads.any { it.folderId == outfit2.toString() && it.replace })
        assertFalse(payloads.any { it.folderId == outfit1.toString() })
    }

    @Test
    fun deferredStudioBuildSyncEncryptsMetadataDeduplicatesByProjectIdAndUpdatesApproval() {
        val rootDir = File(tempFolder.root, "offline_outbox_studio_build")
        val key = newAesKey()
        val store1 = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        val scope = "agni_builder"
        val stagedBuild = store1.stageStudioBuild(scope, projectId = "proj-tower-1", enqueueId = "v1") { out ->
            out.write("clock-tower-v1".toByteArray())
        }

        val first = store1.enqueueStudioBuildSync(
            accountScope = scope,
            projectId = "proj-tower-1",
            projectName = "Clock Tower",
            pfsFilePath = stagedBuild.absolutePath,
            targetRegionName = "Sandbox Alpha",
            targetRegionHandle = 42L,
            uploadBundledAssets = true,
            approvedUploadFeeLinden = 20,
        )
        assertTrue(first is OfflineOutboxResult.Ok)
        val firstItemId = (first as OfflineOutboxResult.Ok).value.id

        // Re-queuing with an explicit verified replaceExistingItemId replaces the prior entry.
        val second = store1.enqueueStudioBuildSync(
            accountScope = scope,
            projectId = "proj-tower-1",
            projectName = "Clock Tower v2",
            pfsFilePath = stagedBuild.absolutePath,
            targetRegionName = "Sandbox Alpha",
            targetRegionHandle = 42L,
            uploadBundledAssets = true,
            approvedUploadFeeLinden = 30,
            manifestProvenanceToken = "deadbeef01234567",
            allowInPlaceUpdates = true,
            replaceExistingItemId = firstItemId,
        )
        assertTrue(second is OfflineOutboxResult.Ok)
        val itemId = (second as OfflineOutboxResult.Ok).value.id

        // Update approval cap & conflict policy.
        val updated = store1.updateStudioBuildSync(
            accountScope = scope,
            itemId = itemId,
            uploadBundledAssets = true,
            approvedUploadFeeLinden = 50,
            conflictResolution = app.linkpoint.core.scene.StudioBuildConflictResolution.OVERWRITE_REMOTE,
        )
        assertTrue(updated is OfflineOutboxResult.Ok)

        // Verify encrypted on disk (no plaintext project name or path).
        val encFile = File(File(rootDir, OfflineOutboxStore.sanitizeScope(scope)), "outbox.enc")
        val rawText = String(encFile.readBytes(), Charsets.ISO_8859_1)
        assertFalse(rawText.contains("Clock Tower v2"))
        assertFalse(rawText.contains("proj-tower-1.pfs"))

        // Re-load from disk with fresh store instance.
        val store2 = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        val loaded = store2.loadItems(scope)
        assertEquals(1, loaded.size)
        val payload = loaded[0].payload as OfflineOutboxPayload.DeferredStudioBuildSync
        assertEquals("proj-tower-1", payload.projectId)
        assertEquals("Clock Tower v2", payload.projectName)
        assertEquals(50, payload.approvedUploadFeeLinden)
        assertEquals("deadbeef01234567", payload.manifestProvenanceToken)
        assertTrue(payload.allowInPlaceUpdates)
        assertEquals(
            app.linkpoint.core.scene.StudioBuildConflictResolution.OVERWRITE_REMOTE,
            payload.conflictResolution,
        )
        assertTrue(store2.loadItems("agni_other_alt").isEmpty())
    }

    @Test
    fun enforcesBoundedQueueLimitAndStaleDetectionAndClearAccount() {
        val rootDir = File(tempFolder.root, "offline_outbox_bounds")
        val key = newAesKey()
        var fakeNow = 1_700_000_000_000L
        val store = OfflineOutboxStore(
            rootDir = rootDir,
            clockMs = { fakeNow },
            keyProvider = { key },
        )
        val scope = "agni_alice"

        repeat(OfflineOutboxStore.MAX_ITEMS_PER_ACCOUNT) { idx ->
            val res = store.enqueueNotecardDraft(scope, "Note $idx", "", "Body $idx")
            assertTrue("Expected item $idx to succeed", res is OfflineOutboxResult.Ok)
        }
        val overflow = store.enqueueNotecardDraft(scope, "Overflow", "", "Body")
        assertTrue(overflow is OfflineOutboxResult.Error)
        assertEquals(OfflineOutboxError.QUEUE_FULL, (overflow as OfflineOutboxResult.Error).code)

        // Stale indicator (> 24h)
        val firstItem = store.loadItems(scope).first()
        assertFalse(firstItem.isStale(nowMs = fakeNow + OfflineOutboxStore.STALE_ITEM_AGE_MS - 1L))
        assertTrue(firstItem.isStale(nowMs = fakeNow + OfflineOutboxStore.STALE_ITEM_AGE_MS))

        // Peer directory + clearAccount purges all encrypted files for that scope.
        assertTrue(store.recordImPeer(scope, "im_123", UUID.randomUUID(), "Friend"))
        assertEquals(1, store.loadImPeers(scope).size)
        assertTrue(store.clearAccount(scope))
        assertTrue(store.loadItems(scope).isEmpty())
        assertTrue(store.loadImPeers(scope).isEmpty())
        assertFalse(File(rootDir, OfflineOutboxStore.sanitizeScope(scope)).exists())
    }

    @Test
    fun restoreItemPreservesOriginalIdTimestampsStatusAndPayload() {
        val rootDir = File(tempFolder.root, "offline_outbox_restore")
        val key = newAesKey()
        var fakeNow = 1_700_000_000_000L
        val store = OfflineOutboxStore(
            rootDir = rootDir,
            clockMs = { fakeNow },
            keyProvider = { key },
        )
        val scope = "agni_alice"

        val first = (store.enqueueNotecardDraft(scope, "First Note", "Desc 1", "Body 1") as OfflineOutboxResult.Ok).value
        fakeNow += 5_000L
        val second = (store.enqueueNotecardDraft(scope, "Second Note", "Desc 2", "Body 2") as OfflineOutboxResult.Ok).value
        val markedFirst = (
            store.markStatus(
                accountScope = scope,
                itemId = first.id,
                status = OfflineOutboxItemStatus.FAILED,
                lastError = null,
                lastErrorCode = OfflineOutboxSyncFailureCode.NETWORK_TIMEOUT,
            ) as OfflineOutboxResult.Ok
            ).value

        assertTrue(store.removeItem(scope, markedFirst.id))
        assertEquals(listOf(second.id), store.loadItems(scope).map { it.id })

        val restoredRes = store.restoreItem(scope, markedFirst)
        assertTrue(restoredRes is OfflineOutboxResult.Ok)
        val reloaded = store.loadItems(scope)
        assertEquals(listOf(markedFirst.id, second.id), reloaded.map { it.id })
        assertEquals(markedFirst, reloaded[0])

        // Idempotent when called again for the same item ID.
        val duplicateRestore = store.restoreItem(scope, markedFirst)
        assertTrue(duplicateRestore is OfflineOutboxResult.Ok)
        assertEquals(2, store.loadItems(scope).size)
    }

    @Test
    fun deserializesLegacyEncryptedItemWithLastErrorAndNoFailureCode() {
        val rootDir = File(tempFolder.root, "offline_outbox_legacy")
        val key = newAesKey()
        val scope = "agni_alice"

        val store1 = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        val item = (store1.enqueueNotecardDraft(scope, "Legacy Note", "", "Body") as OfflineOutboxResult.Ok).value
        val marked = store1.markStatus(
            accountScope = scope,
            itemId = item.id,
            status = OfflineOutboxItemStatus.FAILED,
            lastError = "Legacy raw error message",
            lastErrorCode = null,
        )
        assertTrue(marked is OfflineOutboxResult.Ok)

        val store2 = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        val loaded = store2.loadItems(scope)
        assertEquals(1, loaded.size)
        assertEquals(OfflineOutboxItemStatus.FAILED, loaded[0].status)
        assertEquals("Legacy raw error message", loaded[0].lastError)
        assertEquals(null, loaded[0].lastErrorCode)
    }

    @Test
    fun cachesPeersInMemoryAndSkipsRedundantWritesWhenUnchanged() {
        val rootDir = File(tempFolder.root, "offline_outbox_peer_cache")
        val key = newAesKey()
        val keyLookups = AtomicInteger(0)
        val diskWrites = AtomicInteger(0)
        val scheduledTasks = CopyOnWriteArrayList<() -> Unit>()
        var fakeNow = 1_700_000_000_000L
        val scope = "agni_alice"
        val peerId = UUID.randomUUID()

        val store = OfflineOutboxStore(
            rootDir = rootDir,
            clockMs = { fakeNow },
            keyProvider = {
                val _ = keyLookups.incrementAndGet()
                key
            },
            peerFlushScheduler = { _, task ->
                val _ = scheduledTasks.add(task)
            },
            peerFileWriter = { file, bytes ->
                val _ = diskWrites.incrementAndGet()
                OfflineOutboxStore.writeEncryptedAtomically(file, bytes)
            },
        )

        // First record marks dirty and schedules one background flush without blocking on disk.
        assertTrue(store.recordImPeer(scope, "im_bob", peerId, "Bob Resident"))
        assertEquals(0, diskWrites.get())
        assertEquals(1, scheduledTasks.size)

        // Run the coalesced flush.
        scheduledTasks.removeAt(0).invoke()
        assertEquals(1, diskWrites.get())
        assertEquals(1, keyLookups.get())

        val encFile = File(File(rootDir, OfflineOutboxStore.sanitizeScope(scope)), "peers.enc")
        assertTrue(encFile.isFile)
        val rawText = String(encFile.readBytes(), Charsets.ISO_8859_1)
        assertFalse(rawText.contains("Bob Resident"))
        assertFalse(rawText.contains(peerId.toString()))

        // Repeated messages for the same unchanged peer must not schedule flushes or rewrite disk.
        repeat(50) {
            fakeNow += 5_000L
            assertTrue(store.recordImPeer(scope, "im_bob", peerId, "Bob Resident"))
        }
        assertEquals(0, scheduledTasks.size)
        assertEquals(1, diskWrites.get())

        // Cached reads serve directly from memory with original timestamp preserved.
        val peers = store.loadImPeers(scope)
        assertEquals(1, peers.size)
        assertEquals("Bob Resident", peers[0].displayName)
        assertEquals(1_700_000_000_000L, peers[0].updatedAtMs)
    }

    @Test
    fun updatesPeerMetadataAndCoalescesBurstWritesOffCriticalPath() {
        val rootDir = File(tempFolder.root, "offline_outbox_peer_coalesce")
        val key = newAesKey()
        val diskWrites = AtomicInteger(0)
        val scheduledTasks = CopyOnWriteArrayList<() -> Unit>()
        var fakeNow = 1_700_000_000_000L
        val scope = "agni_alice"

        val store = OfflineOutboxStore(
            rootDir = rootDir,
            clockMs = { fakeNow },
            keyProvider = { key },
            peerFlushScheduler = { _, task ->
                val _ = scheduledTasks.add(task)
            },
            peerFileWriter = { file, bytes ->
                val _ = diskWrites.incrementAndGet()
                OfflineOutboxStore.writeEncryptedAtomically(file, bytes)
            },
        )

        val peer1 = UUID.randomUUID()
        val peer2 = UUID.randomUUID()
        val peer2Replacement = UUID.randomUUID()
        val peer3 = UUID.randomUUID()

        assertTrue(store.recordImPeer(scope, "im_1", peer1, "Alice"))
        fakeNow += 100L
        assertTrue(store.recordImPeer(scope, "im_2", peer2, "Bob"))
        fakeNow += 100L
        assertTrue(store.recordImPeer(scope, "im_3", peer3, "Charlie"))
        fakeNow += 100L
        // Rename peer1 and update peer2's UUID within the same coalescing window.
        assertTrue(store.recordImPeer(scope, "im_1", peer1, "Alice Renamed"))
        fakeNow += 100L
        assertTrue(store.recordImPeer(scope, "im_2", peer2Replacement, "Bob"))

        // No synchronous disk writes on the critical path, and only one coalesced flush scheduled.
        assertEquals(0, diskWrites.get())
        assertEquals(1, scheduledTasks.size)

        // In-memory cache reflects the latest metadata immediately.
        val inMemory = store.loadImPeers(scope).associateBy { it.channelKey }
        assertEquals(3, inMemory.size)
        assertEquals("Alice Renamed", inMemory["im_1"]?.displayName)
        assertEquals(peer2Replacement.toString(), inMemory["im_2"]?.peerId)
        assertEquals("Charlie", inMemory["im_3"]?.displayName)

        // Execute the single coalesced flush.
        scheduledTasks.removeAt(0).invoke()
        assertEquals(1, diskWrites.get())

        // Re-instantiate store to confirm all coalesced changes persisted encrypted on disk.
        val reloaded = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        val persisted = reloaded.loadImPeers(scope).associateBy { it.channelKey }
        assertEquals(3, persisted.size)
        assertEquals("Alice Renamed", persisted["im_1"]?.displayName)
        assertEquals(peer2Replacement.toString(), persisted["im_2"]?.peerId)
        assertEquals("Charlie", persisted["im_3"]?.displayName)
    }

    @Test
    fun peerFlushDoesNotBlockOutboxLockOrInFlightPeerMutations() {
        val rootDir = File(tempFolder.root, "offline_outbox_peer_concurrency")
        val key = newAesKey()
        val scope = "agni_alice"
        val peer1 = UUID.randomUUID()
        val peer2 = UUID.randomUUID()

        val firstWriteEntered = CountDownLatch(1)
        val allowFirstWriteToFinish = CountDownLatch(1)
        val blockFirstWrite = AtomicBoolean(true)
        val scheduledTasks = CopyOnWriteArrayList<() -> Unit>()

        val store = OfflineOutboxStore(
            rootDir = rootDir,
            keyProvider = { key },
            peerFlushScheduler = { _, task ->
                val _ = scheduledTasks.add(task)
            },
            peerFileWriter = { file, bytes ->
                if (blockFirstWrite.compareAndSet(true, false)) {
                    firstWriteEntered.countDown()
                    val _ = allowFirstWriteToFinish.await(5, TimeUnit.SECONDS)
                }
                OfflineOutboxStore.writeEncryptedAtomically(file, bytes)
            },
        )

        assertTrue(store.recordImPeer(scope, "im_1", peer1, "Peer One"))
        assertEquals(1, scheduledTasks.size)

        val flushSucceeded = AtomicBoolean(false)
        val flushThread = Thread {
            scheduledTasks.removeAt(0).invoke()
            flushSucceeded.set(true)
        }.apply { start() }

        assertTrue("Expected background flush to enter disk write", firstWriteEntered.await(5, TimeUnit.SECONDS))

        // While the peer flush is blocked in disk I/O (simulating fd.sync()),
        // outbox operations and cached peer operations must not block.
        val enqueueRes = store.enqueueNotecardDraft(scope, "Concurrent Note", "", "Body while peer flushes")
        assertTrue(enqueueRes is OfflineOutboxResult.Ok)
        assertEquals(1, store.loadItems(scope).size)
        assertEquals(1, store.loadImPeers(scope).size)
        assertTrue(store.recordImPeer(scope, "im_1", peer1, "Peer One"))
        assertTrue(store.recordImPeer(scope, "im_2", peer2, "Peer Two"))
        // Mutation during an in-flight flush must schedule a follow-up flush.
        assertEquals(1, scheduledTasks.size)

        allowFirstWriteToFinish.countDown()
        flushThread.join(5_000L)
        assertTrue(flushSucceeded.get())

        // Execute the follow-up flush and confirm both peers persisted.
        scheduledTasks.removeAt(0).invoke()
        val reloaded = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        val persisted = reloaded.loadImPeers(scope).associateBy { it.channelKey }
        assertEquals(2, persisted.size)
        assertEquals("Peer One", persisted["im_1"]?.displayName)
        assertEquals("Peer Two", persisted["im_2"]?.displayName)
    }

    @Test
    fun clearAccountAndClearGridCancelPendingUnflushedPeerWrites() {
        val rootDir = File(tempFolder.root, "offline_outbox_clear_pending")
        val key = newAesKey()
        val scheduledTasks = CopyOnWriteArrayList<() -> Unit>()

        val store = OfflineOutboxStore(
            rootDir = rootDir,
            keyProvider = { key },
            peerFlushScheduler = { _, task ->
                val _ = scheduledTasks.add(task)
            },
        )

        assertTrue(store.recordImPeer("agni_alice", "im_a", UUID.randomUUID(), "Friend A"))
        assertTrue(store.recordImPeer("agni_bob", "im_b", UUID.randomUUID(), "Friend B"))
        assertTrue(store.recordImPeer("aditi_alice", "im_c", UUID.randomUUID(), "Friend C"))
        assertEquals(1, scheduledTasks.size)

        assertTrue(store.clearAccount("agni_alice"))
        assertTrue(store.loadImPeers("agni_alice").isEmpty())

        assertEquals(1, store.clearGrid("agni"))
        assertTrue(store.loadImPeers("agni_bob").isEmpty())

        // Running the previously scheduled flush must not recreate cleared accounts on disk.
        scheduledTasks.removeAt(0).invoke()
        assertFalse(File(rootDir, OfflineOutboxStore.sanitizeScope("agni_alice")).exists())
        assertFalse(File(rootDir, OfflineOutboxStore.sanitizeScope("agni_bob")).exists())
        assertTrue(File(File(rootDir, OfflineOutboxStore.sanitizeScope("aditi_alice")), "peers.enc").isFile)

        val reloaded = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        assertTrue(reloaded.loadImPeers("agni_alice").isEmpty())
        assertTrue(reloaded.loadImPeers("agni_bob").isEmpty())
        assertEquals(1, reloaded.loadImPeers("aditi_alice").size)
    }

    @Test
    fun peerFlushFailsClosedWithoutWritingPlaintextWhenKeystoreUnavailable() {
        val rootDir = File(tempFolder.root, "offline_outbox_peer_fail_closed")
        val scheduledTasks = CopyOnWriteArrayList<() -> Unit>()
        val store = OfflineOutboxStore(
            rootDir = rootDir,
            keyProvider = { throw KeyStoreException("Hardware keystore unavailable") },
            peerFlushScheduler = { _, task ->
                val _ = scheduledTasks.add(task)
            },
        )

        assertTrue(store.recordImPeer("agni_alice", "im_secret", UUID.randomUUID(), "Secret Peer"))
        assertFalse(store.flushPendingPeers())
        assertFalse(File(rootDir, "agni_alice/peers.enc").exists())
    }

    @Test
    fun clearGridIsolatesCanonicalSiblingGridsSharingPrefix() {
        val rootDir = File(tempFolder.root, "offline_outbox_canonical_sibling")
        val key = newAesKey()
        val scheduledTasks = CopyOnWriteArrayList<() -> Unit>()
        val store = OfflineOutboxStore(
            rootDir = rootDir,
            keyProvider = { key },
            peerFlushScheduler = { _, task ->
                val _ = scheduledTasks.add(task)
            },
        )

        val accountHashA = "a".repeat(64)
        val accountHashB = "b".repeat(64)
        val siblingGridKey = GridCacheKey.fromIdentity("osgrid_custom", "http://osgrid.org:8003/")
        assertTrue(siblingGridKey.startsWith("osgrid_"))

        val osgridDiskScope = "osgrid_$accountHashA"
        val osgridPeerOnlyScope = "osgrid_$accountHashB"
        val siblingDiskScope = "${siblingGridKey}_$accountHashA"
        val siblingPeerOnlyScope = "${siblingGridKey}_$accountHashB"

        assertTrue(store.enqueueNotecardDraft(osgridDiskScope, "OSGrid Note", bodyText = "osgrid") is OfflineOutboxResult.Ok)
        assertTrue(store.enqueueNotecardDraft(siblingDiskScope, "Sibling Note", bodyText = "sibling") is OfflineOutboxResult.Ok)
        assertTrue(store.recordImPeer(osgridPeerOnlyScope, "im_os", UUID.randomUUID(), "OS Peer"))
        assertTrue(store.recordImPeer(siblingPeerOnlyScope, "im_sib", UUID.randomUUID(), "Sibling Peer"))

        assertEquals(2, store.clearGrid("osgrid"))

        assertTrue(store.loadItems(osgridDiskScope).isEmpty())
        assertTrue(store.loadImPeers(osgridPeerOnlyScope).isEmpty())
        assertEquals(1, store.loadItems(siblingDiskScope).size)
        assertEquals(1, store.loadImPeers(siblingPeerOnlyScope).size)

        // Flush remaining pending peers and verify disk state matches isolation.
        while (scheduledTasks.isNotEmpty()) {
            scheduledTasks.removeAt(0).invoke()
        }
        assertFalse(File(rootDir, osgridDiskScope).exists())
        assertFalse(File(rootDir, osgridPeerOnlyScope).exists())
        assertTrue(File(File(rootDir, siblingDiskScope), "outbox.enc").isFile)
        assertTrue(File(File(rootDir, siblingPeerOnlyScope), "peers.enc").isFile)

        val reloaded = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        assertTrue(reloaded.loadItems(osgridDiskScope).isEmpty())
        assertTrue(reloaded.loadImPeers(osgridPeerOnlyScope).isEmpty())
        assertEquals(1, reloaded.loadItems(siblingDiskScope).size)
        assertEquals(1, reloaded.loadImPeers(siblingPeerOnlyScope).size)
    }

    @Test
    fun clearGridIgnoresBlankKeysAndStillClearsExplicitDefault() {
        val rootDir = File(tempFolder.root, "offline_outbox_blank_and_default")
        val key = newAesKey()
        val scheduledTasks = CopyOnWriteArrayList<() -> Unit>()
        val store = OfflineOutboxStore(
            rootDir = rootDir,
            keyProvider = { key },
            peerFlushScheduler = { _, task ->
                val _ = scheduledTasks.add(task)
            },
        )

        val accountHash = "c".repeat(64)
        val defaultExactScope = "default"
        val defaultCanonicalScope = "default_$accountHash"
        val defaultLegacyScope = "default_alice"
        val agniCanonicalScope = "agni_$accountHash"

        assertTrue(store.enqueueNotecardDraft(defaultExactScope, "Default Exact", bodyText = "body") is OfflineOutboxResult.Ok)
        assertTrue(store.enqueueNotecardDraft(defaultCanonicalScope, "Default Canonical", bodyText = "body") is OfflineOutboxResult.Ok)
        assertTrue(store.recordImPeer(defaultLegacyScope, "im_def", UUID.randomUUID(), "Default Peer"))
        assertTrue(store.enqueueNotecardDraft(agniCanonicalScope, "Agni Note", bodyText = "body") is OfflineOutboxResult.Ok)

        val revisionBeforeBlank = store.revision.value
        assertEquals(0, store.clearGrid(""))
        assertEquals(0, store.clearGrid("   "))
        assertEquals(revisionBeforeBlank, store.revision.value)
        assertEquals(1, store.loadItems(defaultExactScope).size)
        assertEquals(1, store.loadItems(defaultCanonicalScope).size)
        assertEquals(1, store.loadImPeers(defaultLegacyScope).size)
        assertEquals(1, store.loadItems(agniCanonicalScope).size)

        assertEquals(3, store.clearGrid("default"))
        assertTrue(store.revision.value > revisionBeforeBlank)
        assertTrue(store.loadItems(defaultExactScope).isEmpty())
        assertTrue(store.loadItems(defaultCanonicalScope).isEmpty())
        assertTrue(store.loadImPeers(defaultLegacyScope).isEmpty())
        assertEquals(1, store.loadItems(agniCanonicalScope).size)
    }

    @Test
    fun clearGridClearsLegacyNonCanonicalScopesViaFallback() {
        val rootDir = File(tempFolder.root, "offline_outbox_legacy_scopes")
        val key = newAesKey()
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })

        assertTrue(store.enqueueNotecardDraft("agni", "Legacy Exact", bodyText = "body") is OfflineOutboxResult.Ok)
        assertTrue(store.enqueueNotecardDraft("agni_bob", "Legacy Prefixed", bodyText = "body") is OfflineOutboxResult.Ok)
        assertTrue(store.enqueueNotecardDraft("aditi_bob", "Other Grid", bodyText = "body") is OfflineOutboxResult.Ok)

        assertEquals(2, store.clearGrid("agni"))
        assertTrue(store.loadItems("agni").isEmpty())
        assertTrue(store.loadItems("agni_bob").isEmpty())
        assertEquals(1, store.loadItems("aditi_bob").size)
    }

    @Test
    fun reclaimBytesPrioritizesPeersAndStaleEntriesOverFreshPendingMessages() {
        val rootDir = File(tempFolder.root, "offline_outbox_reclaim_priority")
        val key = newAesKey()
        var nowMs = 1_700_000_000_000L
        val scope = "agni_${"a".repeat(64)}"
        val store = OfflineOutboxStore(
            rootDir = rootDir,
            clockMs = { nowMs },
            keyProvider = { key },
            peerFlushScheduler = { _, _ -> },
        )

        // 1. Seed cached peers and flush peers.enc to disk.
        repeat(10) { idx ->
            assertTrue(store.recordImPeer(scope, "im_$idx", UUID.randomUUID(), "Resident $idx"))
        }
        assertTrue(store.flushPendingPeers())
        val peersFile = File(File(rootDir, scope), "peers.enc")
        assertTrue(peersFile.isFile)
        val peersBytes = peersFile.length()

        // 2. Seed an old (stale) outbox message at t0, then advance clock past STALE_ITEM_AGE_MS and enqueue a fresh message.
        val staleRes = store.enqueueImReply(scope, UUID.randomUUID(), "Old Peer", "Stale message " + "s".repeat(200))
        assertTrue(staleRes is OfflineOutboxResult.Ok)
        val staleId = (staleRes as OfflineOutboxResult.Ok).value.id

        nowMs += OfflineOutboxStore.STALE_ITEM_AGE_MS + 60_000L
        val freshRes = store.enqueueImReply(scope, UUID.randomUUID(), "Fresh Peer", "Fresh unsent reply")
        assertTrue(freshRes is OfflineOutboxResult.Ok)
        val freshId = (freshRes as OfflineOutboxResult.Ok).value.id

        // Verify byte accounting includes both peers.enc and outbox.enc grouped by canonical grid key.
        val perGrid = store.perGridBytesOnDisk()
        assertTrue((perGrid["agni"] ?: 0L) >= peersBytes)
        assertEquals(perGrid.values.sum(), store.totalBytesOnDisk())

        // Phase 1: Reclaiming <= peersBytes deletes peers.enc only, preserving both stale and fresh outbox items.
        val phase1 = store.reclaimBytes(peersBytes)
        assertEquals(1, phase1.filesRemoved)
        assertEquals(peersBytes, phase1.bytesFreed)
        assertFalse(peersFile.exists())
        assertEquals(listOf(staleId, freshId), store.loadItems(scope).map { it.id })

        // Phase 2: Reclaiming 1 byte next removes the stale outbox item while preserving the fresh unsent message.
        val phase2 = store.reclaimBytes(1L)
        assertTrue(phase2.filesRemoved > 0)
        assertTrue(phase2.bytesFreed > 0L)
        assertEquals(listOf(freshId), store.loadItems(scope).map { it.id })
    }

    @Test
    fun updateLimitsTrimsCachedPeersAndEnforcesGlobalByteCapImmediately() {
        val rootDir = File(tempFolder.root, "offline_outbox_update_limits")
        val key = newAesKey()
        val nowMs = 1_700_000_000_000L
        val scope = "agni_${"b".repeat(64)}"
        val store = OfflineOutboxStore(
            rootDir = rootDir,
            clockMs = { nowMs },
            keyProvider = { key },
            peerFlushScheduler = { _, _ -> },
            maxCachedPeersPerAccount = 20,
            maxTotalBytes = 1024L * 1024L,
        )

        repeat(10) { idx ->
            assertTrue(store.recordImPeer(scope, "im_$idx", UUID.randomUUID(), "Peer $idx"))
        }
        assertTrue(store.flushPendingPeers())
        assertEquals(10, store.loadImPeers(scope).size)

        // Tighten cached peer cap to 4 without hitting byte cap.
        store.updateLimits(maxCachedPeersPerAccount = 4, maxTotalBytes = 1024L * 1024L)
        assertEquals(4, store.maxCachedPeersPerAccount)
        assertEquals(4, store.loadImPeers(scope).size)

        // Reloading from disk confirms trimmed peers.enc persisted.
        val reloaded = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        assertEquals(4, reloaded.loadImPeers(scope).size)

        // Enqueue a fresh message and then tighten global byte cap below totalBytesOnDisk so peers.enc is reclaimed first.
        val msgRes = store.enqueueImReply(scope, UUID.randomUUID(), "Bob", "Keep me")
        assertTrue(msgRes is OfflineOutboxResult.Ok)
        val outboxOnlyBytes = File(File(rootDir, scope), "outbox.enc").length()
        store.updateLimits(maxCachedPeersPerAccount = 4, maxTotalBytes = outboxOnlyBytes + 16L)

        assertTrue(store.totalBytesOnDisk() <= outboxOnlyBytes + 16L)
        assertFalse(File(File(rootDir, scope), "peers.enc").exists())
        assertEquals(1, store.loadItems(scope).size)
    }

    @Test
    fun perGridBytesOnDiskReportsEncryptedOutboxAndPeersByCanonicalGrid() {
        val rootDir = File(tempFolder.root, "offline_outbox_bytes")
        val key = newAesKey()
        val store = OfflineOutboxStore(
            rootDir = rootDir,
            keyProvider = { key },
            peerFlushScheduler = { _, _ -> },
        )
        val agniA = "agni_${"a".repeat(64)}"
        val agniB = "agni_${"b".repeat(64)}"
        val osgridA = "osgrid_${"c".repeat(64)}"

        assertTrue(store.enqueueNotecardDraft(agniA, "Title A", "", "Body A") is OfflineOutboxResult.Ok)
        assertTrue(store.recordImPeer(agniA, "im_a", UUID.randomUUID(), "Peer A"))
        assertTrue(store.recordImPeer(agniB, "im_b", UUID.randomUUID(), "Peer B"))
        assertTrue(store.enqueueImReply(osgridA, UUID.randomUUID(), "Peer O", "Hello OpenSim") is OfflineOutboxResult.Ok)
        assertTrue(store.flushPendingPeers())

        val expectedAgni = File(File(rootDir, OfflineOutboxStore.sanitizeScope(agniA)), "outbox.enc").length() +
            File(File(rootDir, OfflineOutboxStore.sanitizeScope(agniA)), "peers.enc").length() +
            File(File(rootDir, OfflineOutboxStore.sanitizeScope(agniB)), "peers.enc").length()
        val expectedOsgrid = File(File(rootDir, OfflineOutboxStore.sanitizeScope(osgridA)), "outbox.enc").length()

        val perGrid = store.perGridBytesOnDisk()
        assertEquals(expectedAgni, perGrid["agni"])
        assertEquals(expectedOsgrid, perGrid["osgrid"])

        val _ = store.clearGrid("agni")
        assertFalse(store.perGridBytesOnDisk().containsKey("agni"))
        assertEquals(expectedOsgrid, store.perGridBytesOnDisk()["osgrid"])
    }

    @Test
    fun stageStudioBuildWritesUnderAccountBuildsDirAndSupersedeDeletesPreviousFile() {
        val rootDir = File(tempFolder.root, "offline_outbox_stage_supersede")
        val key = newAesKey()
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        val scope = "agni_${"a".repeat(64)}"

        val file1 = store.stageStudioBuild(scope, projectId = "proj-1", enqueueId = "enq-1") { out ->
            out.write("pfs-v1-bytes".toByteArray())
        }
        assertTrue(file1.isFile)
        assertEquals(store.stagedBuildsDir(scope).canonicalPath, file1.parentFile?.canonicalPath)
        assertFalse(File(file1.parentFile, "${file1.name}.tmp").exists())

        val firstRes = store.enqueueStudioBuildSync(
            accountScope = scope,
            projectId = "proj-1",
            projectName = "Tower v1",
            pfsFilePath = file1.absolutePath,
        )
        assertTrue(firstRes is OfflineOutboxResult.Ok)
        val firstItemId = (firstRes as OfflineOutboxResult.Ok).value.id

        val file2 = store.stageStudioBuild(scope, projectId = "proj-1", enqueueId = "enq-2") { out ->
            out.write("pfs-v2-bytes-longer".toByteArray())
        }
        val secondRes = store.enqueueStudioBuildSync(
            accountScope = scope,
            projectId = "proj-1",
            projectName = "Tower v2",
            pfsFilePath = file2.absolutePath,
            replaceExistingItemId = firstItemId,
        )
        assertTrue(secondRes is OfflineOutboxResult.Ok)

        // Superseded .pfs file is deleted; active .pfs file remains intact.
        assertFalse(file1.exists())
        assertTrue(file2.isFile)
        assertEquals("pfs-v2-bytes-longer", file2.readText())
    }

    @Test
    fun removeItemDeletesManagedBuildFileRefusesExternalFilesAndSupportsDeferredUndo() {
        val rootDir = File(tempFolder.root, "offline_outbox_remove_undo")
        val key = newAesKey()
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        val scope = "agni_${"b".repeat(64)}"

        // 1. Managed staged file with deferred deletion for Undo snackbar.
        val undoBuildFile = store.stageStudioBuild(scope, projectId = "proj-undo", enqueueId = "1") { out ->
            out.write("undo-archive".toByteArray())
        }
        val undoItem = (
            store.enqueueStudioBuildSync(
                accountScope = scope,
                projectId = "proj-undo",
                projectName = "Undo Build",
                pfsFilePath = undoBuildFile.absolutePath,
            ) as OfflineOutboxResult.Ok
            ).value

        // Deferred remove preserves the staged .pfs file while Undo snackbar is active.
        assertTrue(store.removeItem(scope, undoItem.id, deleteStagedFiles = false))
        assertTrue(undoBuildFile.isFile)

        // Tapping Undo restores the entry with its .pfs file still readable.
        assertTrue(store.restoreItem(scope, undoItem) is OfflineOutboxResult.Ok)
        assertTrue(undoBuildFile.isFile)
        assertEquals("undo-archive", undoBuildFile.readText())
        // deleteStagedBuildFileIfUnreferenced must NOT delete a file that is still referenced.
        assertFalse(store.deleteStagedBuildFileIfUnreferenced(scope, undoBuildFile.absolutePath))
        assertTrue(undoBuildFile.isFile)

        // Dismissing Undo snackbar without Undo deletes the staged .pfs file.
        assertTrue(store.removeItem(scope, undoItem.id, deleteStagedFiles = false))
        assertTrue(store.deleteStagedBuildFileIfUnreferenced(scope, undoBuildFile.absolutePath))
        assertFalse(undoBuildFile.exists())

        // 2. Permanent removeItem (default deleteStagedFiles = true) deletes managed file immediately.
        val permBuildFile = store.stageStudioBuild(scope, projectId = "proj-perm", enqueueId = "2") { out ->
            out.write("perm-archive".toByteArray())
        }
        val permItem = (
            store.enqueueStudioBuildSync(
                accountScope = scope,
                projectId = "proj-perm",
                projectName = "Perm Build",
                pfsFilePath = permBuildFile.absolutePath,
            ) as OfflineOutboxResult.Ok
            ).value
        assertTrue(store.removeItem(scope, permItem.id))
        assertFalse(permBuildFile.exists())

        // 3. External file outside builds/ must NEVER be deleted even if referenced by a malformed entry.
        val externalFile = File(tempFolder.root, "user_external_project.pfs").apply {
            writeText("do-not-delete")
        }
        val externalItem = (
            store.enqueueStudioBuildSync(
                accountScope = scope,
                projectId = "proj-ext",
                projectName = "External",
                pfsFilePath = externalFile.absolutePath,
            ) as OfflineOutboxResult.Ok
            ).value
        assertTrue(store.removeItem(scope, externalItem.id))
        assertTrue("External file outside builds/ must never be deleted", externalFile.isFile)
    }

    @Test
    fun perGridBytesOnDiskIncludesStagedBuildsAndSeparateCeilingProtectsImAndNotecards() {
        val rootDir = File(tempFolder.root, "offline_outbox_separate_ceiling")
        val key = newAesKey()
        var nowMs = 1_700_000_000_000L
        val scope = "agni_${"c".repeat(64)}"
        // Small 2 KiB envelope cap (simulating constrained 2 MiB cap), larger 64 KiB staged-build cap.
        val store = OfflineOutboxStore(
            rootDir = rootDir,
            clockMs = { nowMs },
            keyProvider = { key },
            peerFlushScheduler = { _, _ -> },
            maxTotalBytes = 2L * 1024L,
            maxStagedBuildBytes = 64L * 1024L,
        )

        val imItem = (store.enqueueImReply(scope, UUID.randomUUID(), "Bob", "Keep this IM safe") as OfflineOutboxResult.Ok).value
        val noteItem = (store.enqueueNotecardDraft(scope, "Keep Note", "Desc", "Important draft") as OfflineOutboxResult.Ok).value

        // Stage a 16 KiB build (8x larger than maxTotalBytes=2 KiB, well under maxStagedBuildBytes=64 KiB).
        val largeBuild = store.stageStudioBuild(scope, projectId = "proj-large", enqueueId = "1") { out ->
            out.write(ByteArray(16 * 1024) { 0x42 })
        }
        val buildRes = store.enqueueStudioBuildSync(
            accountScope = scope,
            projectId = "proj-large",
            projectName = "Large Build",
            pfsFilePath = largeBuild.absolutePath,
        )
        assertTrue(buildRes is OfflineOutboxResult.Ok)

        // Large build must NOT evict pending IM reply or notecard draft.
        val remainingIds = store.loadItems(scope).map { it.id }
        assertTrue(imItem.id in remainingIds)
        assertTrue(noteItem.id in remainingIds)
        assertEquals(3, remainingIds.size)
        assertTrue(largeBuild.isFile)

        // perGridBytesOnDisk and totalBytesOnDisk include staged .pfs bytes.
        val perGrid = store.perGridBytesOnDisk()
        assertTrue((perGrid["agni"] ?: 0L) >= 16L * 1024L)
        assertEquals(perGrid.values.sum(), store.totalBytesOnDisk())
        assertEquals(16L * 1024L, store.totalStagedBuildBytesOnDisk())

        // Tightening maxStagedBuildBytes below 16 KiB evicts the staged build ONLY, preserving IM and notecard.
        nowMs += 1_000L
        store.updateLimits(
            maxCachedPeersPerAccount = 64,
            maxTotalBytes = 2L * 1024L,
            maxStagedBuildBytes = 4L * 1024L,
        )
        assertFalse(largeBuild.exists())
        assertEquals(0L, store.totalStagedBuildBytesOnDisk())
        val afterTrimIds = store.loadItems(scope).map { it.id }
        assertEquals(listOf(imItem.id, noteItem.id), afterTrimIds)
    }

    @Test
    fun reclaimBytesSweepsOrphanStagedBuildsFirstAndDeletesLinkedBuildOnEviction() {
        val rootDir = File(tempFolder.root, "offline_outbox_reclaim_builds")
        val key = newAesKey()
        var nowMs = 1_700_000_000_000L
        val scope = "agni_${"d".repeat(64)}"
        val store = OfflineOutboxStore(
            rootDir = rootDir,
            clockMs = { nowMs },
            keyProvider = { key },
            peerFlushScheduler = { _, _ -> },
        )

        // Seed peers.enc, an active stale build, and an unreferenced orphan .pfs file.
        assertTrue(store.recordImPeer(scope, "im_1", UUID.randomUUID(), "Friend"))
        assertTrue(store.flushPendingPeers())
        val activeBuildFile = store.stageStudioBuild(scope, projectId = "proj-active", enqueueId = "1") { out ->
            out.write(ByteArray(4096) { 0x11 })
        }
        val activeItem = (
            store.enqueueStudioBuildSync(
                accountScope = scope,
                projectId = "proj-active",
                projectName = "Active Build",
                pfsFilePath = activeBuildFile.absolutePath,
            ) as OfflineOutboxResult.Ok
            ).value
        val orphanFile = store.stageStudioBuild(scope, projectId = "proj-orphan", enqueueId = "orphan") { out ->
            out.write(ByteArray(2048) { 0x22 })
        }

        // Reclaiming 1024 bytes sweeps orphanFile FIRST without touching peers.enc or activeItem.
        val phase0 = store.reclaimBytes(1024L)
        assertEquals(1, phase0.filesRemoved)
        assertEquals(2048L, phase0.bytesFreed)
        assertFalse(orphanFile.exists())
        assertTrue(File(File(rootDir, scope), "peers.enc").isFile)
        assertTrue(activeBuildFile.isFile)
        assertEquals(listOf(activeItem.id), store.loadItems(scope).map { it.id })

        // Advance clock past STALE_ITEM_AGE_MS and reclaim more than peers.enc size -> evicts active stale build + .pfs.
        nowMs += OfflineOutboxStore.STALE_ITEM_AGE_MS + 1_000L
        val phase2 = store.reclaimBytes(64L * 1024L)
        assertTrue(phase2.bytesFreed >= 4096L)
        assertFalse(activeBuildFile.exists())
        assertTrue(store.loadItems(scope).isEmpty())
    }

    @Test
    fun clearAccountClearGridAndLegacyMaintenanceCleanManagedAndLegacyBuilds() {
        val parentDir = tempFolder.newFolder("files_legacy_cleanup")
        val rootDir = File(parentDir, "offline_outbox")
        val legacyDir = File(parentDir, OfflineOutboxStore.LEGACY_BUILDS_DIR_NAME)
        val key = newAesKey()
        val store = OfflineOutboxStore(
            rootDir = rootDir,
            keyProvider = { key },
            legacyBuildsDir = legacyDir,
        )

        val agniAlice = "agni_${"a".repeat(64)}"
        val agniBob = "agni_${"b".repeat(64)}"
        val osgridCara = "osgrid_${"c".repeat(64)}"

        // Create managed builds for all three accounts.
        val aliceBuild = store.stageStudioBuild(agniAlice, "p1", "1") { it.write("alice".toByteArray()) }
        val bobBuild = store.stageStudioBuild(agniBob, "p2", "1") { it.write("bob".toByteArray()) }
        val caraBuild = store.stageStudioBuild(osgridCara, "p3", "1") { it.write("cara".toByteArray()) }
        assertTrue(store.enqueueStudioBuildSync(agniAlice, "p1", "Alice", aliceBuild.absolutePath) is OfflineOutboxResult.Ok)
        assertTrue(store.enqueueStudioBuildSync(agniBob, "p2", "Bob", bobBuild.absolutePath) is OfflineOutboxResult.Ok)
        assertTrue(store.enqueueStudioBuildSync(osgridCara, "p3", "Cara", caraBuild.absolutePath) is OfflineOutboxResult.Ok)

        // Create legacy offline_outbox_builds/<sha256> entries: one queued for cara, one orphan, one for alice.
        val aliceLegacyDir = File(legacyDir, OfflineOutboxStore.legacyAccountDirName(agniAlice)).apply { val _ = mkdirs() }
        val aliceLegacyFile = File(aliceLegacyDir, "legacy_alice.pfs").apply { writeText("old-alice") }
        val caraLegacyDir = File(legacyDir, OfflineOutboxStore.legacyAccountDirName(osgridCara)).apply { val _ = mkdirs() }
        val caraQueuedLegacyFile = File(caraLegacyDir, "legacy_cara_queued.pfs").apply { writeText("queued-cara") }
        val caraOrphanLegacyFile = File(caraLegacyDir, "legacy_cara_orphan.pfs").apply { writeText("orphan-cara") }
        assertTrue(
            store.enqueueStudioBuildSync(osgridCara, "p-legacy", "Cara Legacy", caraQueuedLegacyFile.absolutePath) is OfflineOutboxResult.Ok,
        )

        // clearAccount removes alice's managed build AND legacy directory without touching bob or cara.
        assertTrue(store.clearAccount(agniAlice))
        assertFalse(aliceBuild.exists())
        assertFalse(aliceLegacyFile.exists())
        assertFalse(aliceLegacyDir.exists())
        assertTrue(bobBuild.isFile)
        assertTrue(caraBuild.isFile)

        // clearGrid("agni") removes bob's managed build without touching osgrid.
        assertEquals(1, store.clearGrid("agni"))
        assertFalse(bobBuild.exists())
        assertTrue(caraBuild.isFile)
        assertTrue(caraQueuedLegacyFile.isFile)

        // sweepOrphanedStagedBuilds removes unreferenced legacy orphan while keeping queued legacy item intact.
        val sweep = store.sweepOrphanedStagedBuilds()
        assertEquals(1, sweep.filesRemoved)
        assertFalse(caraOrphanLegacyFile.exists())
        assertTrue(caraQueuedLegacyFile.isFile)
    }

    @Test
    fun updateStudioBuildSyncRetargetsRegionClearsStaleHandleParcelAndQuotedFee() {
        val rootDir = File(tempFolder.root, "offline_outbox_retarget")
        val key = newAesKey()
        val store1 = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        val scope = "agni_builder"
        val stagedBuild = store1.stageStudioBuild(scope, projectId = "proj-retarget", enqueueId = "1") { out ->
            out.write("harbor-dock".toByteArray())
        }

        val enqueued = (
            store1.enqueueStudioBuildSync(
                accountScope = scope,
                projectId = "proj-retarget",
                projectName = "Harbor Dock",
                pfsFilePath = stagedBuild.absolutePath,
                targetRegionName = "Ahern",
                targetRegionHandle = 123456789L,
                targetParcelName = "Welcome Area",
                uploadBundledAssets = true,
                approvedUploadFeeLinden = 10,
                conflictResolution = app.linkpoint.core.scene.StudioBuildConflictResolution.SKIP_CONFLICTS,
            ) as OfflineOutboxResult.Ok
            ).value

        // Mark failed with a quoted upload fee and verify it persists across encrypted reload.
        val failed = store1.markStatus(
            accountScope = scope,
            itemId = enqueued.id,
            status = OfflineOutboxItemStatus.FAILED,
            lastErrorCode = OfflineOutboxSyncFailureCode.BUILD_UPLOAD_FEE_APPROVAL_REQUIRED,
            lastQuotedUploadFeeLinden = 40,
        )
        assertTrue(failed is OfflineOutboxResult.Ok)
        val reloadedFailed = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key }).loadItems(scope).single()
        assertEquals(40, reloadedFailed.lastQuotedUploadFeeLinden)

        // Updating with the same region name (case-insensitive) preserves handle & parcel, preserves SKIP_CONFLICTS,
        // and clears the stale quoted fee.
        val sameRegionUpdate = (
            store1.updateStudioBuildSync(
                accountScope = scope,
                itemId = enqueued.id,
                uploadBundledAssets = true,
                approvedUploadFeeLinden = 40,
                conflictResolution = app.linkpoint.core.scene.StudioBuildConflictResolution.SKIP_CONFLICTS,
                targetRegionName = "ahern",
            ) as OfflineOutboxResult.Ok
            ).value
        assertEquals(null, sameRegionUpdate.lastQuotedUploadFeeLinden)
        val sameRegionPayload = sameRegionUpdate.payload as OfflineOutboxPayload.DeferredStudioBuildSync
        assertEquals("ahern", sameRegionPayload.targetRegionName)
        assertEquals(123456789L, sameRegionPayload.targetRegionHandle)
        assertEquals("Welcome Area", sameRegionPayload.targetParcelName)
        assertEquals(
            app.linkpoint.core.scene.StudioBuildConflictResolution.SKIP_CONFLICTS,
            sameRegionPayload.conflictResolution,
        )

        // Changing targetRegionName clears stale handle & parcel.
        val retargeted = (
            store1.updateStudioBuildSync(
                accountScope = scope,
                itemId = enqueued.id,
                uploadBundledAssets = true,
                approvedUploadFeeLinden = 40,
                conflictResolution = app.linkpoint.core.scene.StudioBuildConflictResolution.SKIP_CONFLICTS,
                targetRegionName = "Morris",
            ) as OfflineOutboxResult.Ok
            ).value
        val retargetedPayload = retargeted.payload as OfflineOutboxPayload.DeferredStudioBuildSync
        assertEquals("Morris", retargetedPayload.targetRegionName)
        assertEquals(null, retargetedPayload.targetRegionHandle)
        assertEquals(null, retargetedPayload.targetParcelName)

        // Clearing targetRegionName to blank persists null ("Any region").
        val cleared = (
            store1.updateStudioBuildSync(
                accountScope = scope,
                itemId = enqueued.id,
                uploadBundledAssets = true,
                approvedUploadFeeLinden = 40,
                conflictResolution = app.linkpoint.core.scene.StudioBuildConflictResolution.PAUSE_ON_CONFLICT,
                targetRegionName = "   ",
            ) as OfflineOutboxResult.Ok
            ).value
        val clearedPayload = cleared.payload as OfflineOutboxPayload.DeferredStudioBuildSync
        assertEquals(null, clearedPayload.targetRegionName)
        assertEquals(null, clearedPayload.targetRegionHandle)
        assertEquals(null, clearedPayload.targetParcelName)
    }

    @Test
    fun ambiguousLoadFailurePreservesEveryAccountEnvelopeAndRecoversOriginalDrafts() {
        val rootDir = File(tempFolder.root, "offline_outbox_alias_recovery")
        val backend = FakeKeyStoreKeyBackend()
        val alias = OfflineOutboxStore.DEFAULT_KEY_ALIAS
        val scope = "agni_alice_recovery"
        val otherScope = "agni_bob_recovery"
        val peerId = UUID.randomUUID()
        val initialStore = OfflineOutboxStore(
            rootDir = rootDir,
            alias = alias,
            keyBackend = backend,
            peerFlushScheduler = { _, task -> task() },
        )
        assertTrue(initialStore.enqueueNotecardDraft(scope, "Original Note", "", "Original body") is OfflineOutboxResult.Ok)
        assertTrue(initialStore.enqueueNotecardDraft(otherScope, "Other Note", "", "Other body") is OfflineOutboxResult.Ok)
        assertTrue(initialStore.recordImPeer(scope, "im_old", peerId, "Original Peer"))
        assertTrue(initialStore.flushPendingPeers())

        val scopeDir = File(rootDir, OfflineOutboxStore.sanitizeScope(scope))
        val otherScopeDir = File(rootDir, OfflineOutboxStore.sanitizeScope(otherScope))
        val files = listOf(File(scopeDir, "outbox.enc"), File(scopeDir, "peers.enc"), File(otherScopeDir, "outbox.enc"))
        val before = files.map { it.readBytes() }
        backend.loadFailure = { java.security.UnrecoverableKeyException("Temporary KeyMint error") }
        val unavailable = OfflineOutboxStore(rootDir = rootDir, alias = alias, keyBackend = backend)
        assertEquals(OfflineOutboxLoadResult.EncryptionUnavailable, unavailable.loadItemsResult(scope))
        assertTrue(unavailable.enqueueNotecardDraft(scope, "Replacement", "", "Must not overwrite") is OfflineOutboxResult.Error)
        assertTrue(backend.deletedAliases.isEmpty())
        files.forEachIndexed { index, file -> assertTrue(file.readBytes().contentEquals(before[index])) }

        backend.loadFailure = null
        val reloaded = OfflineOutboxStore(rootDir = rootDir, alias = alias, keyBackend = backend)
        assertEquals("Original Note", (reloaded.loadItems(scope).single().payload as OfflineOutboxPayload.OfflineNotecardDraft).title)
        assertEquals("Other Note", (reloaded.loadItems(otherScope).single().payload as OfflineOutboxPayload.OfflineNotecardDraft).title)
        assertEquals("Original Peer", reloaded.loadImPeers(scope).single().displayName)
        assertEquals(1, backend.generateCalls.get())
    }

    @Test
    fun genericCipherInitErrorsFailClosedWithoutResettingAlias() {
        val rootDir = File(tempFolder.root, "offline_outbox_write_retry")
        val backend = FakeKeyStoreKeyBackend()
        val alias = OfflineOutboxStore.DEFAULT_KEY_ALIAS
        val scope = "agni_fresh_scope"

        backend.setKey(alias, FakeKeyStoreKeyBackend.invalidLengthAesKey())
        val store = OfflineOutboxStore(rootDir = rootDir, alias = alias, keyBackend = backend)
        assertTrue(store.enqueueNotecardDraft(scope, "Blocked Note", "", "Must not write") is OfflineOutboxResult.Error)
        assertTrue(backend.deletedAliases.isEmpty())
        assertEquals(0, backend.generateCalls.get())

        backend.setKey(alias, FakeKeyStoreKeyBackend.providerExceptionOnInitKey())
        val peerStore = OfflineOutboxStore(
            rootDir = rootDir,
            alias = alias,
            keyBackend = backend,
            peerFlushScheduler = { _, task -> task() },
        )
        assertTrue(peerStore.recordImPeer(scope, "im_retry", UUID.randomUUID(), "Pending Peer"))
        assertFalse(peerStore.flushPendingPeers())
        assertTrue(backend.deletedAliases.isEmpty())
        assertEquals(0, backend.generateCalls.get())
        val scopeDir = File(rootDir, OfflineOutboxStore.sanitizeScope(scope))
        assertFalse(File(scopeDir, "peers.enc").exists())

        backend.setKey(alias, FakeKeyStoreKeyBackend.newAes256Key())
        assertTrue(peerStore.flushPendingPeers())
        assertEquals("Pending Peer", OfflineOutboxStore(rootDir = rootDir, alias = alias, keyBackend = backend).loadImPeers(scope).single().displayName)
    }

    @Test
    fun corruptedCiphertextEnvelopeDoesNotDeleteHealthyAliasOrEnvelopeFile() {
        val rootDir = File(tempFolder.root, "offline_outbox_corrupt_envelope")
        val backend = FakeKeyStoreKeyBackend()
        val alias = OfflineOutboxStore.DEFAULT_KEY_ALIAS
        val scope = "agni_corrupt_scope"

        val store = OfflineOutboxStore(rootDir = rootDir, alias = alias, keyBackend = backend)
        assertTrue(store.enqueueNotecardDraft(scope, "Original", "", "Secret text") is OfflineOutboxResult.Ok)

        val outboxFile = File(File(rootDir, OfflineOutboxStore.sanitizeScope(scope)), "outbox.enc")
        val bytes = outboxFile.readBytes()
        bytes[bytes.lastIndex] = (bytes[bytes.lastIndex].toInt() xor 0xFF).toByte()
        outboxFile.writeBytes(bytes)

        val loadRes = store.loadItemsResult(scope)
        assertEquals(OfflineOutboxLoadResult.EncryptionUnavailable, loadRes)
        assertTrue("Healthy alias must not be deleted on AEADBadTagException", backend.deletedAliases.isEmpty())
        assertTrue("Tampered outbox.enc must not be deleted without an alias reset", outboxFile.isFile)
    }

    @Test
    fun failsClosedWithoutDeletingExistingEnvelopesWhenHardwareUnavailableOrAliasUnrecoverable() {
        val rootDir = File(tempFolder.root, "offline_outbox_hw_outage")
        val backend = FakeKeyStoreKeyBackend()
        val alias = OfflineOutboxStore.DEFAULT_KEY_ALIAS
        val scope = "agni_outage_scope"

        val initialStore = OfflineOutboxStore(
            rootDir = rootDir,
            alias = alias,
            keyBackend = backend,
            peerFlushScheduler = { _, task -> task() },
        )
        assertTrue(initialStore.enqueueNotecardDraft(scope, "Preserved", "", "Keep me") is OfflineOutboxResult.Ok)
        assertTrue(initialStore.recordImPeer(scope, "im_keep", UUID.randomUUID(), "Kept Peer"))
        assertTrue(initialStore.flushPendingPeers())

        val scopeDir = File(rootDir, OfflineOutboxStore.sanitizeScope(scope))
        val outboxFile = File(scopeDir, "outbox.enc")
        val peersFile = File(scopeDir, "peers.enc")
        assertTrue(outboxFile.isFile)
        assertTrue(peersFile.isFile)

        // Case 1: Transient Keystore hardware outage (KeyStoreException) preserves existing files and fails closed.
        backend.loadFailure = { KeyStoreException("Hardware keystore temporarily unavailable") }
        val outageStore = OfflineOutboxStore(rootDir = rootDir, alias = alias, keyBackend = backend)
        assertEquals(OfflineOutboxLoadResult.EncryptionUnavailable, outageStore.loadItemsResult(scope))
        val enqueueDuringOutage = outageStore.enqueueNotecardDraft(scope, "Blocked", "", "Must not write")
        assertTrue(enqueueDuringOutage is OfflineOutboxResult.Error)
        assertEquals(OfflineOutboxError.ENCRYPTION_UNAVAILABLE, (enqueueDuringOutage as OfflineOutboxResult.Error).code)
        assertTrue(backend.deletedAliases.isEmpty())
        assertTrue(outboxFile.isFile)
        assertTrue(peersFile.isFile)

        // Case 2: Ambiguous unrecoverable alias must not attempt regeneration or delete files.
        backend.loadFailure = null
        backend.markUnrecoverable(alias)
        backend.generateFailure = { KeyStoreException("Key generation hardware failure") }
        val failedRegenStore = OfflineOutboxStore(rootDir = rootDir, alias = alias, keyBackend = backend)
        assertEquals(OfflineOutboxLoadResult.EncryptionUnavailable, failedRegenStore.loadItemsResult(scope))
        assertTrue(outboxFile.isFile)
        assertTrue(peersFile.isFile)
    }

    @Test
    fun enqueueStudioBuildSyncWithCollidingProjectIdDoesNotReplaceWithoutExplicitTarget() {
        val rootDir = File(tempFolder.root, "offline_outbox_project_isolation")
        val key = newAesKey()
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        val scope = "agni_builder"

        val victimFile = store.stageStudioBuild(scope, projectId = "proj-victim", enqueueId = "victim") { out ->
            out.write("victim-pfs-bytes".toByteArray())
        }
        val victimRes = store.enqueueStudioBuildSync(
            accountScope = scope,
            projectId = "proj-victim",
            projectName = "Victim Build",
            pfsFilePath = victimFile.absolutePath,
            approvedUploadFeeLinden = 20,
            manifestProvenanceToken = "trusted-token",
            allowInPlaceUpdates = true,
        )
        assertTrue(victimRes is OfflineOutboxResult.Ok)
        val victimItem = (victimRes as OfflineOutboxResult.Ok).value

        // An untrusted import with the same self-declared projectId must NOT replace or delete the victim's queued build.
        val craftedFile = store.stageStudioBuild(scope, projectId = "proj-victim", enqueueId = "crafted") { out ->
            out.write("crafted-pfs-bytes".toByteArray())
        }
        val craftedRes = store.enqueueStudioBuildSync(
            accountScope = scope,
            projectId = "proj-victim",
            projectName = "Crafted Import",
            pfsFilePath = craftedFile.absolutePath,
            approvedUploadFeeLinden = 0,
        )
        assertTrue(craftedRes is OfflineOutboxResult.Ok)
        val craftedItem = (craftedRes as OfflineOutboxResult.Ok).value

        val loaded = store.loadItems(scope)
        assertEquals(2, loaded.size)
        assertTrue(victimFile.isFile)
        assertEquals("victim-pfs-bytes", victimFile.readText())
        assertTrue(craftedFile.isFile)

        val preservedVictim = loaded.single { it.id == victimItem.id }
        val victimPayload = preservedVictim.payload as OfflineOutboxPayload.DeferredStudioBuildSync
        assertEquals("Victim Build", victimPayload.projectName)
        assertEquals("trusted-token", victimPayload.manifestProvenanceToken)
        assertTrue(victimPayload.allowInPlaceUpdates)

        val isolatedCrafted = loaded.single { it.id == craftedItem.id }
        val craftedPayload = isolatedCrafted.payload as OfflineOutboxPayload.DeferredStudioBuildSync
        assertEquals("Crafted Import", craftedPayload.projectName)
        assertEquals(null, craftedPayload.manifestProvenanceToken)
        assertFalse(craftedPayload.allowInPlaceUpdates)
    }

    @Test
    fun stageAndEnqueueStudioBuildProtectsInFlightTmpAndPfsFromConcurrentSweepsAndReclaim() {
        val rootDir = File(tempFolder.root, "offline_outbox_concurrent_stage_lease")
        val key = newAesKey()
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        val scope = "agni_${"e".repeat(64)}"

        // Seed a genuine unleased orphan file that SHOULD be swept while the leased build survives.
        val genuineOrphan = store.stageStudioBuild(scope, projectId = "proj-orphan", enqueueId = "orphan-1") { out ->
            out.write(ByteArray(1024) { 0x55 })
        }
        assertTrue(genuineOrphan.isFile)

        val tmpWrittenLatch = CountDownLatch(1)
        val allowFinishLatch = CountDownLatch(1)
        var stageResult: OfflineOutboxResult<OfflineOutboxItem>? = null
        var stageFailure: Throwable? = null

        val stagingThread = Thread {
            try {
                stageResult = store.stageAndEnqueueStudioBuild(
                    accountScope = scope,
                    projectId = "proj-live",
                    projectName = "Live Build",
                    enqueueId = "live-1",
                    targetRegionName = "Sandcastle",
                ) { out ->
                    out.write("live-build-payload".toByteArray())
                    out.flush()
                    tmpWrittenLatch.countDown()
                    assertTrue(allowFinishLatch.await(10, TimeUnit.SECONDS))
                }
            } catch (t: Throwable) {
                stageFailure = t
            }
        }
        stagingThread.start()

        assertTrue("Staging thread should reach writeArchive", tmpWrittenLatch.await(10, TimeUnit.SECONDS))

        // While the .tmp file is actively being written, run all three maintenance triggers concurrently.
        val buildsDir = store.stagedBuildsDir(scope)
        val liveTmp = File(buildsDir, "proj-live_live-1.pfs.tmp")
        assertTrue("Active .tmp file must exist mid-write", liveTmp.isFile)
        assertTrue("Active staging lease must be registered", store.activeStagingPathCountForTests() >= 2)

        val sweepRes = store.sweepOrphanedStagedBuilds()
        assertEquals("Only the genuine unleased orphan should be swept", 1, sweepRes.filesRemoved)
        assertFalse("Genuine orphan must be removed", genuineOrphan.exists())
        assertTrue("Leased .tmp file must survive sweepOrphanedStagedBuilds", liveTmp.isFile)

        val reclaimRes = store.reclaimBytes(bytesToFree = 64L * 1024L)
        assertEquals(0, reclaimRes.filesRemoved)
        assertTrue("Leased .tmp file must survive reclaimBytes", liveTmp.isFile)

        store.updateLimits(
            maxCachedPeersPerAccount = OfflineOutboxStore.MAX_CACHED_PEERS_PER_ACCOUNT,
            maxTotalBytes = OfflineOutboxStore.DEFAULT_MAX_TOTAL_BYTES,
            maxStagedBuildBytes = 64L * 1024L,
        )
        assertTrue("Leased .tmp file must survive updateLimits", liveTmp.isFile)

        // Sibling outbox writes must NOT be blocked while archive serialization is in flight.
        val siblingRes = store.enqueueNotecardDraft(scope, "Concurrent Note", "", "Written while staging")
        assertTrue("Sibling outbox write should succeed without blocking", siblingRes is OfflineOutboxResult.Ok)

        allowFinishLatch.countDown()
        stagingThread.join(10_000L)
        assertFalse("Staging thread should finish promptly", stagingThread.isAlive)
        assertEquals(null, stageFailure)

        val ok = stageResult as? OfflineOutboxResult.Ok
        assertTrue("stageAndEnqueueStudioBuild should succeed, got $stageResult", ok != null)
        val payload = ok!!.value.payload as OfflineOutboxPayload.DeferredStudioBuildSync
        val finalPfs = File(payload.pfsFilePath)
        assertTrue("Final .pfs file must exist on disk after enqueue", finalPfs.isFile)
        assertEquals("live-build-payload", finalPfs.readText())
        assertFalse("Temporary .tmp file must not remain after rename", liveTmp.exists())
        assertEquals("Staging lease must be released after commit", 0, store.activeStagingPathCountForTests())

        // Subsequent sweep must keep the committed build intact.
        val postCommitSweep = store.sweepOrphanedStagedBuilds()
        assertEquals(0, postCommitSweep.filesRemoved)
        assertTrue(finalPfs.isFile)
    }

    @Test
    fun enqueueStudioBuildSyncRejectsMissingOrDeletedPfsWithoutWritingOutbox() {
        val rootDir = File(tempFolder.root, "offline_outbox_missing_pfs")
        val key = newAesKey()
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        val scope = "agni_missing_test"

        val missingFile = File(store.stagedBuildsDir(scope), "deleted_build.pfs")
        assertFalse(missingFile.exists())

        val result = store.enqueueStudioBuildSync(
            accountScope = scope,
            projectId = "proj-missing",
            projectName = "Missing Build",
            pfsFilePath = missingFile.absolutePath,
        )
        assertTrue("Expected Error for missing pfsFilePath, got $result", result is OfflineOutboxResult.Error)
        assertEquals(OfflineOutboxError.INVALID_TARGET, (result as OfflineOutboxResult.Error).code)
        assertTrue("Nothing should be committed to outbox.enc", store.loadItems(scope).isEmpty())
        val encFile = File(File(rootDir, OfflineOutboxStore.sanitizeScope(scope)), "outbox.enc")
        assertFalse("outbox.enc must not be created for rejected missing build", encFile.exists())
    }

    @Test
    fun stageAndEnqueueStudioBuildCleansUpFilesAndReleasesLeaseOnQueueFullEncryptionFailureAndCancellation() {
        val rootDir = File(tempFolder.root, "offline_outbox_stage_failures")
        val key = newAesKey()
        val failKey = AtomicBoolean(false)
        val store = OfflineOutboxStore(
            rootDir = rootDir,
            keyProvider = {
                if (failKey.get()) {
                    throw KeyStoreException("Simulated keystore unavailable")
                }
                key
            },
        )
        val scope = "agni_failure_paths"
        val buildsDir = store.stagedBuildsDir(scope)

        // 1. Cancellation during writeArchive cleans up .tmp/.pfs and releases lease.
        var caughtCancel: CancellationException? = null
        try {
            val _ = store.stageAndEnqueueStudioBuild(
                accountScope = scope,
                projectId = "proj-cancel",
                projectName = "Cancelled Build",
                enqueueId = "cancel-1",
            ) { out ->
                out.write("partial-bytes".toByteArray())
                throw CancellationException("User cancelled staging")
            }
        } catch (ce: CancellationException) {
            caughtCancel = ce
        }
        assertTrue("CancellationException must be rethrown", caughtCancel != null)
        assertEquals(0, store.activeStagingPathCountForTests())
        assertTrue("No orphan files after cancellation", buildsDir.listFiles().orEmpty().isEmpty())

        // 2. Encryption failure during enqueue cleans up uncommitted .pfs and releases lease.
        failKey.set(true)
        val encFailRes = store.stageAndEnqueueStudioBuild(
            accountScope = scope,
            projectId = "proj-enc-fail",
            projectName = "Encryption Fail Build",
            enqueueId = "enc-1",
        ) { out ->
            out.write("uncommitted-pfs-bytes".toByteArray())
        }
        assertTrue(encFailRes is OfflineOutboxResult.Error)
        assertEquals(OfflineOutboxError.ENCRYPTION_UNAVAILABLE, (encFailRes as OfflineOutboxResult.Error).code)
        assertEquals(0, store.activeStagingPathCountForTests())
        assertTrue("No orphan files after encryption failure", buildsDir.listFiles().orEmpty().isEmpty())
        failKey.set(false)

        // 3. QUEUE_FULL cleans up uncommitted .pfs and releases lease.
        repeat(OfflineOutboxStore.MAX_ITEMS_PER_ACCOUNT) { idx ->
            val res = store.enqueueNotecardDraft(scope, "Filler $idx", "", "Body $idx")
            assertTrue(res is OfflineOutboxResult.Ok)
        }
        val queueFullRes = store.stageAndEnqueueStudioBuild(
            accountScope = scope,
            projectId = "proj-full",
            projectName = "Queue Full Build",
            enqueueId = "full-1",
        ) { out ->
            out.write("overflow-pfs-bytes".toByteArray())
        }
        assertTrue(queueFullRes is OfflineOutboxResult.Error)
        assertEquals(OfflineOutboxError.QUEUE_FULL, (queueFullRes as OfflineOutboxResult.Error).code)
        assertEquals(0, store.activeStagingPathCountForTests())
        assertTrue("No orphan files after QUEUE_FULL", buildsDir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun cachedOutboxStateEliminatesRedundantDecryptionsWhilePreservingFailClosedChecks() {
        val rootDir = File(tempFolder.root, "offline_outbox_cache_decrypt_count")
        val key = newAesKey()
        val scope = "agni_cache_perf"
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })

        // Enqueueing multiple items on a warm cache should perform zero decryptions
        // (no existing file on first write, verifiedKey matches activeKey thereafter).
        val first = (store.enqueueNotecardDraft(scope, "Note 1", "", "Body 1") as OfflineOutboxResult.Ok).value
        val second = (store.enqueueNotecardDraft(scope, "Note 2", "", "Body 2") as OfflineOutboxResult.Ok).value
        val _ = (store.enqueueNotecardDraft(scope, "Note 3", "", "Body 3") as OfflineOutboxResult.Ok).value
        assertEquals(0, store.outboxDecryptCountForTests())

        // Mutating, claiming, finishing, removing, and restoring on a warm cache perform zero decryptions.
        val updatedFirst = (store.updateNotecardDraft(scope, first.id, "Note 1 Edited", "", "Body 1 Edited") as OfflineOutboxResult.Ok).value
        val claimResult = store.claimForSync(scope, updatedFirst)
        val claim = claimResult.claim!!
        assertTrue(store.isCurrentSyncClaim(claim))
        val finishRes = store.finishSyncClaim(claim, OfflineOutboxItemStatus.FAILED, OfflineOutboxSyncFailureCode.NETWORK_ERROR)
        assertTrue(finishRes.succeeded)
        store.releaseSyncClaim(claim)
        assertTrue(store.removeItem(scope, second.id))
        assertTrue(store.restoreItem(scope, second) is OfflineOutboxResult.Ok)
        assertEquals(0, store.outboxDecryptCountForTests())

        // A cold store decrypts once on its first operation, then reuses the verified cache.
        val coldStore = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        val coldItems = coldStore.loadItems(scope)
        assertEquals(3, coldItems.size)
        assertEquals(1, coldStore.outboxDecryptCountForTests())
        val coldClaim = coldStore.claimForSync(scope, coldItems.last()).claim!!
        assertTrue(coldStore.isCurrentSyncClaim(coldClaim))
        val removeRes = coldStore.removeSyncClaim(coldClaim)
        assertTrue(removeRes.succeeded)
        assertEquals(2, removeRes.snapshot?.size)
        coldStore.releaseSyncClaim(coldClaim)
        assertEquals(1, coldStore.outboxDecryptCountForTests())

        // External tampering must still be detected by loadItemsResult and evict the cache.
        val outboxFile = File(File(rootDir, OfflineOutboxStore.sanitizeScope(scope)), "outbox.enc")
        val tampered = outboxFile.readBytes().also { bytes ->
            bytes[bytes.lastIndex] = (bytes[bytes.lastIndex].toInt() xor 0xFF).toByte()
        }
        outboxFile.writeBytes(tampered)
        assertEquals(OfflineOutboxLoadResult.EncryptionUnavailable, coldStore.loadItemsResult(scope))
        assertTrue(coldStore.enqueueNotecardDraft(scope, "Blocked", "", "Must fail closed") is OfflineOutboxResult.Error)
        assertTrue(outboxFile.readBytes().contentEquals(tampered))
    }

    @Test
    fun updateStudioBuildSyncPreservesProvenanceUnlessRegionChangesAndUpdatesInPlaceApproval() {
        val rootDir = File(tempFolder.root, "studio_build_provenance_update")
        val key = newAesKey()
        val store = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key })
        val scope = "agni_builder"
        val staged = store.stageStudioBuild(scope, projectId = "proj-1", enqueueId = "e1") { out ->
            out.write("pfs".toByteArray())
        }
        val enqueued = (
            store.enqueueStudioBuildSync(
                accountScope = scope,
                projectId = "proj-1",
                projectName = "Workshop",
                pfsFilePath = staged.absolutePath,
                targetRegionName = "Ahern",
                targetRegionHandle = 12345L,
                targetParcelName = "Parcel A",
                manifestProvenanceToken = "tok-verified-123",
                allowInPlaceUpdates = false,
            ) as OfflineOutboxResult.Ok
            ).value

        // Editing allowInPlaceUpdates and fee cap without changing target region preserves provenance token.
        val editedSameRegion = (
            store.updateStudioBuildSync(
                accountScope = scope,
                itemId = enqueued.id,
                uploadBundledAssets = true,
                approvedUploadFeeLinden = 30,
                conflictResolution = app.linkpoint.core.scene.StudioBuildConflictResolution.OVERWRITE_REMOTE,
                targetRegionName = "Ahern",
                allowInPlaceUpdates = true,
            ) as OfflineOutboxResult.Ok
            ).value
        val sameRegionPayload = editedSameRegion.payload as OfflineOutboxPayload.DeferredStudioBuildSync
        assertEquals("tok-verified-123", sameRegionPayload.manifestProvenanceToken)
        assertEquals(true, sameRegionPayload.allowInPlaceUpdates)
        assertEquals(12345L, sameRegionPayload.targetRegionHandle)
        assertEquals("Parcel A", sameRegionPayload.targetParcelName)

        // Changing target region clears manifestProvenanceToken along with handle and parcel.
        val editedNewRegion = (
            store.updateStudioBuildSync(
                accountScope = scope,
                itemId = enqueued.id,
                uploadBundledAssets = true,
                approvedUploadFeeLinden = 30,
                conflictResolution = app.linkpoint.core.scene.StudioBuildConflictResolution.OVERWRITE_REMOTE,
                targetRegionName = "Sandbox",
                allowInPlaceUpdates = true,
            ) as OfflineOutboxResult.Ok
            ).value
        val newRegionPayload = editedNewRegion.payload as OfflineOutboxPayload.DeferredStudioBuildSync
        assertNull(newRegionPayload.manifestProvenanceToken)
        assertNull(newRegionPayload.targetRegionHandle)
        assertNull(newRegionPayload.targetParcelName)
        assertEquals(true, newRegionPayload.allowInPlaceUpdates)

        // Persisting a newly minted provenance token & isolated projectId via finishSyncClaim updates payload durably.
        val claim = store.claimForSync(scope, editedNewRegion).claim!!
        val finish = store.finishSyncClaim(
            claim = claim,
            status = OfflineOutboxItemStatus.FAILED,
            lastErrorCode = OfflineOutboxSyncFailureCode.BUILD_SYNC_INTERRUPTED,
            persistedProjectId = "isolated-proj-999",
            persistedManifestProvenanceToken = "tok-isolated-999",
        )
        assertTrue(finish.succeeded)
        store.releaseSyncClaim(claim)

        val reloaded = OfflineOutboxStore(rootDir = rootDir, keyProvider = { key }).loadItems(scope).single()
        val reloadedPayload = reloaded.payload as OfflineOutboxPayload.DeferredStudioBuildSync
        assertEquals("isolated-proj-999", reloadedPayload.projectId)
        assertEquals("tok-isolated-999", reloadedPayload.manifestProvenanceToken)
        assertEquals(OfflineOutboxSyncFailureCode.BUILD_SYNC_INTERRUPTED, reloaded.lastErrorCode)
    }
}
