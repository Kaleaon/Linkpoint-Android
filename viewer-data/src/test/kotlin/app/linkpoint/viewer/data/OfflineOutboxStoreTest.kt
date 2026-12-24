package app.linkpoint.viewer.data

import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.inventory.NotecardParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

        val first = store1.enqueueStudioBuildSync(
            accountScope = scope,
            projectId = "proj-tower-1",
            projectName = "Clock Tower",
            pfsFilePath = "/app/files/offline_outbox_builds/proj-tower-1.pfs",
            targetRegionName = "Sandbox Alpha",
            targetRegionHandle = 42L,
            uploadBundledAssets = true,
            approvedUploadFeeLinden = 20,
        )
        assertTrue(first is OfflineOutboxResult.Ok)

        // Re-queuing the same projectId replaces the prior entry instead of duplicating.
        val second = store1.enqueueStudioBuildSync(
            accountScope = scope,
            projectId = "proj-tower-1",
            projectName = "Clock Tower v2",
            pfsFilePath = "/app/files/offline_outbox_builds/proj-tower-1.pfs",
            targetRegionName = "Sandbox Alpha",
            targetRegionHandle = 42L,
            uploadBundledAssets = true,
            approvedUploadFeeLinden = 30,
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

    private fun createManagedStagedPfs(
        stagedRoot: File,
        accountScope: String,
        fileName: String,
        sizeBytes: Int = 256,
    ): File {
        val dir = File(stagedRoot, OfflineOutboxStore.stagedBuildAccountDirName(accountScope))
        val _ = dir.mkdirs()
        return File(dir, fileName).apply {
            writeBytes(ByteArray(sizeBytes) { 0x42 })
        }
    }

    @Test
    fun replacingQueuedStudioBuildDeletesSupersededPfsFileAndPreservesReplacement() {
        val baseDir = tempFolder.newFolder("outbox_replace_pfs")
        val outboxDir = File(baseDir, "offline_outbox")
        val stagedDir = File(baseDir, OfflineOutboxStore.STAGED_BUILDS_DIR_NAME)
        val store = OfflineOutboxStore(rootDir = outboxDir, keyProvider = { newAesKey() }, stagedBuildsDir = stagedDir)
        val scope = "agni_${"1".repeat(64)}"

        val pfsV1 = createManagedStagedPfs(stagedDir, scope, "proj_v1.pfs", 512)
        val pfsV2 = createManagedStagedPfs(stagedDir, scope, "proj_v2.pfs", 768)

        assertTrue(
            store.enqueueStudioBuildSync(scope, "proj-1", "Tower V1", pfsV1.absolutePath) is OfflineOutboxResult.Ok,
        )
        assertTrue(pfsV1.isFile)

        assertTrue(
            store.enqueueStudioBuildSync(scope, "proj-1", "Tower V2", pfsV2.absolutePath) is OfflineOutboxResult.Ok,
        )
        assertFalse("Superseded .pfs file must be deleted on projectId replacement", pfsV1.exists())
        assertTrue("New .pfs file must remain on disk", pfsV2.isFile)
        assertEquals(768L, store.stagedBuildsTotalBytesOnDisk())
    }

    @Test
    fun deferredUndoDiscardKeepsPfsUntilSnackbarDismissesWithoutRestore() {
        val baseDir = tempFolder.newFolder("outbox_undo_pfs")
        val outboxDir = File(baseDir, "offline_outbox")
        val stagedDir = File(baseDir, OfflineOutboxStore.STAGED_BUILDS_DIR_NAME)
        val store = OfflineOutboxStore(rootDir = outboxDir, keyProvider = { newAesKey() }, stagedBuildsDir = stagedDir)
        val scope = "agni_${"2".repeat(64)}"

        val pfsFile = createManagedStagedPfs(stagedDir, scope, "proj_undo.pfs", 400)
        val item = (
            store.enqueueStudioBuildSync(scope, "proj-undo", "Bridge", pfsFile.absolutePath) as OfflineOutboxResult.Ok
            ).value

        // Step 1: Discard with deleteStagedFile = false (Undo window open).
        assertTrue(store.removeItem(scope, item.id, deleteStagedFile = false))
        assertTrue("Staged .pfs must remain on disk while Undo is available", pfsFile.isFile)

        // Step 2: User taps Undo -> restoreItem succeeds, and deleteStagedBuildIfUnreferenced is a no-op.
        assertTrue(store.restoreItem(scope, item) is OfflineOutboxResult.Ok)
        assertFalse(store.deleteStagedBuildIfUnreferenced(item))
        assertTrue("Staged .pfs must remain intact after Undo restore", pfsFile.isFile)

        // Step 3: User discards again and Undo dismisses without restore -> file & empty account dir deleted.
        assertTrue(store.removeItem(scope, item.id, deleteStagedFile = false))
        assertTrue(store.deleteStagedBuildIfUnreferenced(item))
        assertFalse(pfsFile.exists())
        assertFalse(pfsFile.parentFile?.exists() == true)
    }

    @Test
    fun canonicalRootValidationRefusesToDeleteFilesOutsideManagedStagedBuildsDir() {
        val baseDir = tempFolder.newFolder("outbox_canonical_guard")
        val outboxDir = File(baseDir, "offline_outbox")
        val stagedDir = File(baseDir, OfflineOutboxStore.STAGED_BUILDS_DIR_NAME)
        val store = OfflineOutboxStore(rootDir = outboxDir, keyProvider = { newAesKey() }, stagedBuildsDir = stagedDir)
        val scope = "agni_${"3".repeat(64)}"

        val outsideFile = File(baseDir, "important_user_file.pfs").apply { writeText("do-not-delete") }
        val traversalPath = File(File(stagedDir, "sub"), "../../important_user_file.pfs").path

        val item = (
            store.enqueueStudioBuildSync(scope, "proj-tampered", "Tampered", traversalPath) as OfflineOutboxResult.Ok
            ).value
        assertTrue(store.removeItem(scope, item.id))
        assertTrue("File outside offline_outbox_builds must never be deleted", outsideFile.isFile)
    }

    @Test
    fun clearAccountAndClearGridRemoveOnlyMatchingStagedBuildsAndPreserveOtherAccounts() {
        val baseDir = tempFolder.newFolder("outbox_clear_pfs")
        val outboxDir = File(baseDir, "offline_outbox")
        val stagedDir = File(baseDir, OfflineOutboxStore.STAGED_BUILDS_DIR_NAME)
        val store = OfflineOutboxStore(rootDir = outboxDir, keyProvider = { newAesKey() }, stagedBuildsDir = stagedDir)
        val agniAlice = "agni_${"a".repeat(64)}"
        val agniBob = "agni_${"b".repeat(64)}"
        val osgridCara = "osgrid_${"c".repeat(64)}"

        val alicePfs = createManagedStagedPfs(stagedDir, agniAlice, "shared_proj_1.pfs", 300)
        val bobPfs = createManagedStagedPfs(stagedDir, agniBob, "shared_proj_2.pfs", 400)
        val caraPfs = createManagedStagedPfs(stagedDir, osgridCara, "shared_proj_3.pfs", 500)

        assertTrue(store.enqueueStudioBuildSync(agniAlice, "shared-proj", "Alice", alicePfs.absolutePath) is OfflineOutboxResult.Ok)
        assertTrue(store.enqueueStudioBuildSync(agniBob, "shared-proj", "Bob", bobPfs.absolutePath) is OfflineOutboxResult.Ok)
        assertTrue(store.enqueueStudioBuildSync(osgridCara, "shared-proj", "Cara", caraPfs.absolutePath) is OfflineOutboxResult.Ok)

        val perGrid = store.stagedBuildsPerGridBytesOnDisk()
        assertEquals(700L, perGrid["agni"])
        assertEquals(500L, perGrid["osgrid"])

        // Clearing Alice removes only Alice's staged .pfs.
        assertTrue(store.clearAccount(agniAlice))
        assertFalse(alicePfs.exists())
        assertTrue(bobPfs.isFile)
        assertTrue(caraPfs.isFile)

        // Clearing agni grid removes Bob's staged .pfs and leaves Cara on osgrid intact.
        assertEquals(1, store.clearGrid("agni"))
        assertFalse(bobPfs.exists())
        assertTrue(caraPfs.isFile)
    }

    @Test
    fun orphanSweepAndStagedBuildReclamationDeleteOrphansAndStaleBuildsWhilePreservingFresh() {
        val baseDir = tempFolder.newFolder("outbox_sweep_reclaim")
        val outboxDir = File(baseDir, "offline_outbox")
        val stagedDir = File(baseDir, OfflineOutboxStore.STAGED_BUILDS_DIR_NAME)
        var nowMs = 1_000_000L
        val key = newAesKey()
        val store = OfflineOutboxStore(
            rootDir = outboxDir,
            clockMs = { nowMs },
            keyProvider = { key },
            stagedBuildsDir = stagedDir,
        )
        val scope = "agni_${"4".repeat(64)}"

        val stalePfs = createManagedStagedPfs(stagedDir, scope, "stale.pfs", 600)
        assertTrue(store.enqueueStudioBuildSync(scope, "proj-stale", "Stale", stalePfs.absolutePath) is OfflineOutboxResult.Ok)

        // Advance past STALE_ITEM_AGE_MS and enqueue a fresh build.
        nowMs += OfflineOutboxStore.STALE_ITEM_AGE_MS + 10_000L
        val freshPfs = createManagedStagedPfs(stagedDir, scope, "fresh.pfs", 700)
        assertTrue(store.enqueueStudioBuildSync(scope, "proj-fresh", "Fresh", freshPfs.absolutePath) is OfflineOutboxResult.Ok)

        // Plant an orphaned .pfs and orphaned .tmp file.
        val orphanPfs = createManagedStagedPfs(stagedDir, scope, "orphan.pfs", 350)
        val orphanTmp = createManagedStagedPfs(stagedDir, scope, "partial.pfs.tmp", 150)

        // Orphan sweep deletes only orphan .pfs and .tmp, keeping both live builds.
        val sweep = store.sweepOrphanedStagedBuilds()
        assertEquals(2, sweep.filesRemoved)
        assertEquals(500L, sweep.bytesFreed)
        assertFalse(orphanPfs.exists())
        assertFalse(orphanTmp.exists())
        assertTrue(stalePfs.isFile)
        assertTrue(freshPfs.isFile)

        // Reclaim staged build bytes evicts stale build and preserves fresh build.
        val reclaimed = store.reclaimStagedBuildBytes(1_000L)
        assertTrue(reclaimed.bytesFreed >= 600L)
        assertFalse("Stale queued build .pfs must be evicted under storage pressure", stalePfs.exists())
        assertTrue("Fresh queued build .pfs must be preserved", freshPfs.isFile)
    }

    @Test
    fun orphanSweepIsFailClosedWhenAccountOutboxCannotBeDecrypted() {
        val baseDir = tempFolder.newFolder("outbox_sweep_fail_closed")
        val outboxDir = File(baseDir, "offline_outbox")
        val stagedDir = File(baseDir, OfflineOutboxStore.STAGED_BUILDS_DIR_NAME)
        val key1 = newAesKey()
        val key2 = newAesKey()
        val scope = "agni_${"5".repeat(64)}"

        val writerStore = OfflineOutboxStore(rootDir = outboxDir, keyProvider = { key1 }, stagedBuildsDir = stagedDir)
        val livePfs = createManagedStagedPfs(stagedDir, scope, "live.pfs", 500)
        assertTrue(writerStore.enqueueStudioBuildSync(scope, "proj-live", "Live", livePfs.absolutePath) is OfflineOutboxResult.Ok)

        // Reader with wrong key gets EncryptionUnavailable -> must NOT delete livePfs in that account dir.
        val unreadableStore = OfflineOutboxStore(rootDir = outboxDir, keyProvider = { key2 }, stagedBuildsDir = stagedDir)
        val sweep = unreadableStore.sweepOrphanedStagedBuilds()
        assertEquals(0, sweep.filesRemoved)
        assertTrue("Fail-closed sweep must preserve .pfs when outbox.enc cannot be decrypted", livePfs.isFile)
    }
}
