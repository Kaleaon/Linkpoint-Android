package app.linkpoint.viewer.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

class ChatLogStoreConcurrencyAndAccountingTest {

    @Test
    fun benchmarkConcurrentAppendAndLoadWindowUnderMultiAccountContention() {
        val tempDir = Files.createTempDirectory("chat_log_contention_bench").toFile()
        val executor = Executors.newFixedThreadPool(4)
        try {
            val store = ChatLogStore(
                rootDir = tempDir,
                maxLogBytes = 2L * 1024L * 1024L,
                maxSegmentBytes = 1024L,
                maxGlobalLogBytes = 32L * 1024L * 1024L,
            )

            val accountCount = 20
            val targetSegmentsPerAccount = 10
            val accounts = List(accountCount) { idx ->
                val grid = if (idx % 2 == 0) "agni" else "osgrid"
                val hash = String.format(Locale.US, "%064x", idx + 1)
                "${grid}_$hash"
            }
            val payload = "p".repeat(160)
            var ts = 1_700_000_000_000L

            // Seed 20 accounts with 10 segments each (200 segments total).
            for ((accountIdx, accountKey) in accounts.withIndex()) {
                var msgIdx = 0
                while (store.logFilesForAccount(accountKey).size < targetSegmentsPerAccount) {
                    ts += 10L
                    msgIdx++
                    store.append(
                        accountKey = accountKey,
                        record = ChatLogRecord(
                            timestampMs = ts,
                            channelKey = if (msgIdx % 5 == 0) "im_$accountIdx" else ChatLogStore.CHANNEL_LOCAL,
                            channelLabel = if (msgIdx % 5 == 0) "IM · Peer $accountIdx" else "Local",
                            senderName = "Resident $accountIdx",
                            message = "seed-$accountIdx-$msgIdx-$payload",
                            outgoing = msgIdx % 2 == 0,
                        ),
                    )
                }
                assertEquals(targetSegmentsPerAccount, store.logFilesForAccount(accountKey).size)
            }

            // Reopen on disk to simulate real app session with warm-up accounting.
            val benchStore = ChatLogStore(
                rootDir = tempDir,
                maxLogBytes = 2L * 1024L * 1024L,
                maxSegmentBytes = 1024L,
                maxGlobalLogBytes = 32L * 1024L * 1024L,
            )
            val activeAccount = accounts.first()
            // Warm up accounting and active account segment index.
            val _ = benchStore.perGridBytesOnDisk()
            val _ = benchStore.loadWindow(activeAccount, limit = 50)
            val walksAfterWarmup = benchStore.storageDiscoveryWalkCount.get()
            assertEquals("Initial lazy seed must walk disk exactly once", 1L, walksAfterWarmup)

            val stopBackground = AtomicBoolean(false)
            val startGate = CountDownLatch(1)
            val bgReady = CountDownLatch(2)
            val failure = AtomicReference<Throwable?>(null)

            val perGridFuture = executor.submit {
                try {
                    bgReady.countDown()
                    val _ = startGate.await(5, TimeUnit.SECONDS)
                    while (!stopBackground.get() && failure.get() == null) {
                        val map = benchStore.perGridBytesOnDisk()
                        assertTrue(map.isNotEmpty())
                        Thread.yield()
                    }
                } catch (t: Throwable) {
                    val _ = failure.compareAndSet(null, t)
                }
            }

            val reclaimFuture = executor.submit {
                try {
                    bgReady.countDown()
                    val _ = startGate.await(5, TimeUnit.SECONDS)
                    while (!stopBackground.get() && failure.get() == null) {
                        // Small reclaim requests so contention persists across the full measurement window.
                        val _ = benchStore.reclaimBytes(1_024L)
                        Thread.yield()
                    }
                } catch (t: Throwable) {
                    val _ = failure.compareAndSet(null, t)
                }
            }

            val appendLatenciesNs = LongArray(500)
            val loadWindowLatenciesNs = LongArray(100)

            val appendFuture = executor.submit {
                try {
                    val _ = startGate.await(5, TimeUnit.SECONDS)
                    for (i in 0 until appendLatenciesNs.size) {
                        val record = ChatLogRecord(
                            timestampMs = 1_700_100_000_000L + i * 100L,
                            channelKey = ChatLogStore.CHANNEL_LOCAL,
                            channelLabel = "Local",
                            senderName = "ActiveUser",
                            message = "bench-append-$i-${"a".repeat(80)}",
                            outgoing = i % 2 == 0,
                        )
                        val t0 = System.nanoTime()
                        benchStore.append(activeAccount, record)
                        appendLatenciesNs[i] = System.nanoTime() - t0
                    }
                } catch (t: Throwable) {
                    val _ = failure.compareAndSet(null, t)
                }
            }

            val loadWindowFuture = executor.submit {
                try {
                    val _ = startGate.await(5, TimeUnit.SECONDS)
                    for (i in 0 until loadWindowLatenciesNs.size) {
                        val t0 = System.nanoTime()
                        val window = benchStore.loadWindow(activeAccount, limit = 50)
                        loadWindowLatenciesNs[i] = System.nanoTime() - t0
                        assertTrue(window.records.isNotEmpty())
                    }
                } catch (t: Throwable) {
                    val _ = failure.compareAndSet(null, t)
                }
            }

            assertTrue(bgReady.await(5, TimeUnit.SECONDS))
            startGate.countDown()

            appendFuture.get(60, TimeUnit.SECONDS)
            loadWindowFuture.get(60, TimeUnit.SECONDS)
            stopBackground.set(true)
            perGridFuture.get(10, TimeUnit.SECONDS)
            reclaimFuture.get(10, TimeUnit.SECONDS)
            assertEquals(null, failure.get())
            assertEquals(
                "perGridBytesOnDisk() and reclaimBytes() must not trigger repeated disk discovery walks after warm-up",
                walksAfterWarmup,
                benchStore.storageDiscoveryWalkCount.get(),
            )

            appendLatenciesNs.sort()
            loadWindowLatenciesNs.sort()
            val appendP50Ms = percentileMs(appendLatenciesNs, 0.50)
            val appendP95Ms = percentileMs(appendLatenciesNs, 0.95)
            val windowP50Ms = percentileMs(loadWindowLatenciesNs, 0.50)
            val windowP95Ms = percentileMs(loadWindowLatenciesNs, 0.95)

            println(
                String.format(
                    Locale.US,
                    "BENCH_RESULT append_p50=%.3fms append_p95=%.3fms loadWindow_p50=%.3fms loadWindow_p95=%.3fms",
                    appendP50Ms,
                    appendP95Ms,
                    windowP50Ms,
                    windowP95Ms,
                ),
            )
            assertTrue(appendLatenciesNs.isNotEmpty())
            assertTrue(loadWindowLatenciesNs.isNotEmpty())
        } finally {
            val _ = executor.shutdownNow()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun activeAccountAppendAndLoadWindowDoNotBlockDuringContendedInactiveAccountPrune() {
        val tempDir = Files.createTempDirectory("chat_log_nonblocking_prune").toFile()
        val executor = Executors.newFixedThreadPool(3)
        try {
            val activeAccount = "agni_${"1".repeat(64)}"
            val inactiveAccount = "osgrid_${"2".repeat(64)}"

            val seedStore = ChatLogStore(
                rootDir = tempDir,
                maxLogBytes = 1024L * 1024L,
                maxSegmentBytes = 256L,
                maxGlobalLogBytes = 16L * 1024L * 1024L,
            )
            val payload = "x".repeat(140)
            for (i in 1..15) {
                seedStore.append(
                    activeAccount,
                    ChatLogRecord(1_000L + i, ChatLogStore.CHANNEL_LOCAL, "Local", "Active", "active-$i-$payload", false),
                )
                seedStore.append(
                    inactiveAccount,
                    ChatLogRecord(2_000L + i, ChatLogStore.CHANNEL_LOCAL, "Local", "Inactive", "inactive-$i-$payload", false),
                )
            }

            val store = ChatLogStore(
                rootDir = tempDir,
                maxLogBytes = 1024L * 1024L,
                maxSegmentBytes = 256L,
                maxGlobalLogBytes = 16L * 1024L * 1024L,
            )
            // Touch activeAccount so it is active; inactiveAccount stays inactive.
            store.append(
                activeAccount,
                ChatLogRecord(3_000L, ChatLogStore.CHANNEL_LOCAL, "Local", "Active", "warmup-active", true),
            )
            val inactiveDirName = "2".repeat(64)

            val pruneEnteredInactive = CountDownLatch(1)
            val releaseInactivePrune = CountDownLatch(1)
            store.onBeforeAccountPruneForTesting = { accountDir ->
                if (accountDir.name == inactiveDirName) {
                    pruneEnteredInactive.countDown()
                    val _ = releaseInactivePrune.await(10, TimeUnit.SECONDS)
                }
            }

            val reclaimFuture = executor.submit<Unit> {
                val _ = store.reclaimBytes(1_024L)
            }

            // Wait until reclaimBytes() is actively holding the inactive account's lock.
            assertTrue("Inactive account prune should start promptly", pruneEnteredInactive.await(5, TimeUnit.SECONDS))

            // While inactive account is paused mid-prune, active account append(), loadWindow(),
            // and perGridBytesOnDisk() MUST complete within a tight timeout (fails if global lock is restored).
            val activeOpsDone = CountDownLatch(1)
            val activeOpError = AtomicReference<Throwable?>(null)
            val activeFuture = executor.submit {
                try {
                    for (i in 1..20) {
                        store.append(
                            activeAccount,
                            ChatLogRecord(4_000L + i, ChatLogStore.CHANNEL_LOCAL, "Local", "Active", "live-during-prune-$i", true),
                        )
                    }
                    repeat(10) {
                        val window = store.loadWindow(activeAccount, limit = 10)
                        assertEquals(10, window.records.size)
                        assertEquals("live-during-prune-20", window.records.first().message)
                    }
                    val perGrid = store.perGridBytesOnDisk()
                    assertTrue((perGrid["agni"] ?: 0L) > 0L)
                    activeOpsDone.countDown()
                } catch (t: Throwable) {
                    activeOpError.set(t)
                }
            }

            assertTrue(
                "Active account append/loadWindow must not block while an inactive account is being pruned",
                activeOpsDone.await(2, TimeUnit.SECONDS),
            )
            activeFuture.get(2, TimeUnit.SECONDS)
            assertEquals(null, activeOpError.get())

            releaseInactivePrune.countDown()
            reclaimFuture.get(5, TimeUnit.SECONDS)
            store.onBeforeAccountPruneForTesting = null

            assertEquals(actualTotalBytesOnDisk(tempDir), store.totalBytesOnDisk())
            assertEquals(actualBytesInDir(store.fileForAccount(activeAccount).parentFile!!), store.totalBytesOnDisk(activeAccount))
            assertEquals(actualBytesInDir(store.fileForAccount(inactiveAccount).parentFile!!), store.totalBytesOnDisk(inactiveAccount))
        } finally {
            val _ = executor.shutdownNow()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun reclaimNeverDeletesRecreatedSegmentsFromAnEarlierAccountGeneration() {
        val tempDir = Files.createTempDirectory("chat_log_reclaim_generation").toFile()
        val executor = Executors.newSingleThreadExecutor()
        val release = CountDownLatch(1)
        try {
            val first = "agni_${"1".repeat(64)}"
            val recreated = "osgrid_${"2".repeat(64)}"
            val store = ChatLogStore(
                rootDir = tempDir,
                maxLogBytes = 1024L * 1024L,
                maxSegmentBytes = 1L,
                maxGlobalLogBytes = 0L,
            )
            fun appendThree(account: String, text: String) {
                for (i in 1..3) {
                    store.append(account, ChatLogRecord(i.toLong(), ChatLogStore.CHANNEL_LOCAL, "Local", "Resident", "$text-$i", false))
                }
            }

            appendThree(first, "old-first")
            appendThree(recreated, "old-target")
            val firstFiles = store.logFilesForAccount(first)
            val oldTargetFiles = store.logFilesForAccount(recreated)
            assertEquals(3, firstFiles.size)
            assertEquals(3, oldTargetFiles.size)
            val oldTargetSizes = oldTargetFiles.map { it.length() }
            // Deterministic candidate ordering. The target reuses IDs, sizes and mtimes.
            for (file in firstFiles) {
                assertTrue(file.setLastModified(1_000L))
            }
            for (file in oldTargetFiles) {
                assertTrue(file.setLastModified(2_000L))
            }
            val entered = CountDownLatch(1)
            store.onBeforeAccountPruneForTesting = { accountDir ->
                if (accountDir == firstFiles.first().parentFile) {
                    entered.countDown()
                    val _ = release.await(10L, TimeUnit.SECONDS)
                }
            }
            val sweep = executor.submit {
                val _ = store.reclaimBytes(Long.MAX_VALUE)
            }
            assertTrue("Sweep collected both accounts before blocking at the first victim", entered.await(5L, TimeUnit.SECONDS))
            store.clear(recreated)
            appendThree(recreated, "new-target")
            val recreatedFiles = store.logFilesForAccount(recreated)
            assertEquals(oldTargetFiles.map { it.name }, recreatedFiles.map { it.name })
            assertEquals(oldTargetSizes, recreatedFiles.map { it.length() })
            for (file in recreatedFiles) {
                assertTrue(file.setLastModified(2_000L))
            }
            release.countDown()
            sweep.get(10L, TimeUnit.SECONDS)
            assertEquals(3, store.logFilesForAccount(recreated).size)
            assertEquals(setOf("new-target-1", "new-target-2", "new-target-3"), store.loadAll(recreated).map { it.message }.toSet())
            assertEquals(1, store.logFilesForAccount(first).size)
        } finally {
            release.countDown()
            val _ = executor.shutdownNow()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun cachedByteAccountingMatchesDiskAfterAppendsRotationsMigrationsPrunesClearsAndClearGrid() {
        val tempDir = Files.createTempDirectory("chat_log_byte_accounting").toFile()
        try {
            val agniA = "agni_${"a".repeat(64)}"
            val agniB = "agni_${"b".repeat(64)}"
            val osgridC = "osgrid_${"c".repeat(64)}"
            val legacyD = "legacy_flat_resident"
            val legacyMigSrc = "agni_legacy_migrate_me"
            val canonicalMigDst = "agni_${"d".repeat(64)}"

            val store = ChatLogStore(
                rootDir = tempDir,
                maxLogBytes = 64L * 1024L,
                maxSegmentBytes = 256L,
                maxGlobalLogBytes = 256L * 1024L,
            )

            val payload = "z".repeat(150)
            for (i in 1..10) {
                store.append(agniA, ChatLogRecord(1_000L + i, ChatLogStore.CHANNEL_LOCAL, "Local", "A", "a-$i-$payload", false))
                store.append(agniB, ChatLogRecord(2_000L + i, ChatLogStore.CHANNEL_LOCAL, "Local", "B", "b-$i-$payload", false))
                store.append(osgridC, ChatLogRecord(3_000L + i, ChatLogStore.CHANNEL_LOCAL, "Local", "C", "c-$i-$payload", false))
                store.append(legacyD, ChatLogRecord(4_000L + i, ChatLogStore.CHANNEL_LOCAL, "Local", "D", "d-$i-$payload", false))
                store.append(legacyMigSrc, ChatLogRecord(5_000L + i, ChatLogStore.CHANNEL_LOCAL, "Local", "M", "m-$i-$payload", false))
            }

            assertAccountingMatchesDisk(tempDir, store, listOf(agniA, agniB, osgridC, legacyD, legacyMigSrc, canonicalMigDst))

            // Cold reopen: verify lazy seeding walks disk once and serves subsequent accounting calls from memory.
            val reopened = ChatLogStore(
                rootDir = tempDir,
                maxLogBytes = 64L * 1024L,
                maxSegmentBytes = 256L,
                maxGlobalLogBytes = 256L * 1024L,
            )
            assertAccountingMatchesDisk(tempDir, reopened, listOf(agniA, agniB, osgridC, legacyD, legacyMigSrc, canonicalMigDst))
            assertEquals(1L, reopened.storageDiscoveryWalkCount.get())
            repeat(5) {
                val _ = reopened.totalBytesOnDisk()
                val _ = reopened.sharedLegacyBytesOnDisk()
                val _ = reopened.perGridBytesOnDisk()
            }
            assertEquals(1L, reopened.storageDiscoveryWalkCount.get())

            // Legacy migration updates accounting accurately.
            reopened.migrateLegacyAccountIfNeeded(canonicalMigDst, legacyMigSrc)
            assertEquals(0L, reopened.totalBytesOnDisk(legacyMigSrc))
            assertTrue(reopened.totalBytesOnDisk(canonicalMigDst) > 0L)
            assertAccountingMatchesDisk(tempDir, reopened, listOf(agniA, agniB, osgridC, legacyD, legacyMigSrc, canonicalMigDst))

            // Tier downgrade prunes older segments and updates accounting.
            reopened.updateMaxLogBytes(newMaxLogBytes = 600L, newMaxGlobalLogBytes = 2_400L)
            assertAccountingMatchesDisk(tempDir, reopened, listOf(agniA, agniB, osgridC, legacyD, legacyMigSrc, canonicalMigDst))

            // Reclaim frees older segments and updates accounting.
            val _ = reopened.reclaimBytes(10_000L)
            assertAccountingMatchesDisk(tempDir, reopened, listOf(agniA, agniB, osgridC, legacyD, legacyMigSrc, canonicalMigDst))

            // Single-account clear updates accounting.
            reopened.clear(osgridC)
            assertEquals(0L, reopened.totalBytesOnDisk(osgridC))
            assertAccountingMatchesDisk(tempDir, reopened, listOf(agniA, agniB, osgridC, legacyD, legacyMigSrc, canonicalMigDst))

            // Grid clear updates accounting and removes all grid entries.
            reopened.clearGrid("agni")
            assertEquals(0L, reopened.totalBytesOnDisk(agniA))
            assertEquals(0L, reopened.totalBytesOnDisk(agniB))
            assertEquals(0L, reopened.totalBytesOnDisk(canonicalMigDst))
            assertEquals(null, reopened.perGridBytesOnDisk()["agni"])
            assertAccountingMatchesDisk(tempDir, reopened, listOf(agniA, agniB, osgridC, legacyD, legacyMigSrc, canonicalMigDst))
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun multiAccountConcurrencyStressTestZeroDeadlocksZeroLostRecordsAndAccurateTotals() {
        val tempDir = Files.createTempDirectory("chat_log_multi_account_stress").toFile()
        val executor = Executors.newFixedThreadPool(6)
        try {
            val store = ChatLogStore(
                rootDir = tempDir,
                maxLogBytes = 1024L * 1024L,
                maxSegmentBytes = 512L,
                maxGlobalLogBytes = 16L * 1024L * 1024L,
            )

            // Surviving accounts on grid "agni" (never cleared by clearGrid("disposable")).
            val survivingAccounts = List(4) { idx -> "agni_${String.format(Locale.US, "%064x", idx + 1)}" }
            val disposableAccount = "disposable_${String.format(Locale.US, "%064x", 99)}"
            val legacyAccount = "legacy_stress_user"

            // Seed disposable and legacy accounts with multiple segments.
            for (i in 1..20) {
                store.append(
                    disposableAccount,
                    ChatLogRecord(1_000L + i, ChatLogStore.CHANNEL_LOCAL, "Local", "Disp", "disp-$i-${"d".repeat(120)}", false),
                )
                store.append(
                    legacyAccount,
                    ChatLogRecord(2_000L + i, ChatLogStore.CHANNEL_LOCAL, "Local", "Leg", "leg-$i-${"l".repeat(120)}", false),
                )
            }

            val writersDone = CountDownLatch(2)
            val failure = AtomicReference<Throwable?>(null)
            val expectedPerAccount = 120
            val writtenCount = AtomicInteger(0)

            // Two writer threads appending to distinct surviving accounts concurrently.
            for (writerIdx in 0..1) {
                val _ = executor.submit {
                    try {
                        val acc0 = survivingAccounts[writerIdx * 2]
                        val acc1 = survivingAccounts[writerIdx * 2 + 1]
                        for (i in 1..expectedPerAccount) {
                            store.append(
                                acc0,
                                ChatLogRecord(
                                    timestampMs = 10_000L + i,
                                    channelKey = ChatLogStore.CHANNEL_LOCAL,
                                    channelLabel = "Local",
                                    senderName = "Writer$writerIdx",
                                    message = "w$writerIdx-a0-$i",
                                    outgoing = i % 2 == 0,
                                ),
                            )
                            store.append(
                                acc1,
                                ChatLogRecord(
                                    timestampMs = 20_000L + i,
                                    channelKey = "im_peer",
                                    channelLabel = "IM · Peer",
                                    senderName = "Writer$writerIdx",
                                    message = "w$writerIdx-a1-$i",
                                    outgoing = i % 2 == 1,
                                ),
                            )
                            val _ = writtenCount.addAndGet(2)
                        }
                    } catch (t: Throwable) {
                        val _ = failure.compareAndSet(null, t)
                    } finally {
                        writersDone.countDown()
                    }
                }
            }

            // Concurrent loadWindow reader across surviving accounts.
            val readerFuture = executor.submit {
                try {
                    var iter = 0
                    while (writersDone.count > 0L && failure.get() == null) {
                        val account = survivingAccounts[iter++ % survivingAccounts.size]
                        val window = store.loadWindow(account, limit = 25)
                        assertTrue(window.records.size <= 25)
                        assertTrue(window.totalStoredCount >= window.records.size)
                    }
                } catch (t: Throwable) {
                    val _ = failure.compareAndSet(null, t)
                }
            }

            // Concurrent storage accounting queries.
            val accountingFuture = executor.submit {
                try {
                    while (writersDone.count > 0L && failure.get() == null) {
                        val total = store.totalBytesOnDisk()
                        val perGrid = store.perGridBytesOnDisk()
                        val legacy = store.sharedLegacyBytesOnDisk()
                        assertTrue(total >= 0L)
                        assertTrue(legacy >= 0L)
                        assertTrue(perGrid.values.all { it > 0L })
                    }
                } catch (t: Throwable) {
                    val _ = failure.compareAndSet(null, t)
                }
            }

            // Concurrent reclaimBytes + updateMaxLogBytes (with generous ceiling so surviving records aren't pruned).
            val maintenanceFuture = executor.submit {
                try {
                    var toggle = false
                    while (writersDone.count > 0L && failure.get() == null) {
                        val _ = store.reclaimBytes(512L)
                        toggle = !toggle
                        store.updateMaxLogBytes(
                            newMaxLogBytes = if (toggle) 2L * 1024L * 1024L else 1024L * 1024L,
                            newMaxGlobalLogBytes = 16L * 1024L * 1024L,
                        )
                    }
                } catch (t: Throwable) {
                    val _ = failure.compareAndSet(null, t)
                }
            }

            // Concurrent clearGrid on disposable grid while active accounts are writing.
            val clearGridFuture = executor.submit {
                try {
                    var cleared = 0
                    while (writersDone.count > 0L && failure.get() == null && cleared < 5) {
                        store.clearGrid("disposable")
                        store.append(
                            disposableAccount,
                            ChatLogRecord(99_000L + cleared, ChatLogStore.CHANNEL_LOCAL, "Local", "Disp", "refill-$cleared", false),
                        )
                        cleared++
                        Thread.yield()
                    }
                    store.clearGrid("disposable")
                } catch (t: Throwable) {
                    val _ = failure.compareAndSet(null, t)
                }
            }

            assertTrue("Writers must finish without deadlocking", writersDone.await(30, TimeUnit.SECONDS))
            readerFuture.get(15, TimeUnit.SECONDS)
            accountingFuture.get(15, TimeUnit.SECONDS)
            maintenanceFuture.get(15, TimeUnit.SECONDS)
            clearGridFuture.get(15, TimeUnit.SECONDS)
            assertEquals(null, failure.get())
            assertEquals(survivingAccounts.size * expectedPerAccount, writtenCount.get())

            // Verify zero lost records on all surviving accounts (active segments + unpruned segments).
            for (account in survivingAccounts) {
                val records = store.loadAll(account)
                assertTrue("Surviving account $account must retain records", records.isNotEmpty())
                assertTrue("Newest record must be present", records.last().message.endsWith("-$expectedPerAccount"))
            }

            // Verify cached byte accounting matches exact on-disk bytes after concurrent stress.
            assertAccountingMatchesDisk(tempDir, store, survivingAccounts + listOf(disposableAccount, legacyAccount))
        } finally {
            val _ = executor.shutdownNow()
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun appendRotationEnforcesGlobalCapAsynchronouslyWhilePreservingActiveSegments() {
        val tempDir = Files.createTempDirectory("chat_log_bg_global_cap").toFile()
        try {
            val inactiveAccount = "agni_${"e".repeat(64)}"
            val activeAccount = "osgrid_${"f".repeat(64)}"

            // Seed inactive account with several segments.
            val seedStore = ChatLogStore(
                rootDir = tempDir,
                maxLogBytes = 64L * 1024L,
                maxSegmentBytes = 256L,
                maxGlobalLogBytes = 256L * 1024L,
            )
            val payload = "g".repeat(150)
            for (i in 1..12) {
                seedStore.append(
                    inactiveAccount,
                    ChatLogRecord(1_000L + i, ChatLogStore.CHANNEL_LOCAL, "Local", "Inactive", "inactive-$i-$payload", false),
                )
            }
            val inactiveInitialBytes = seedStore.totalBytesOnDisk(inactiveAccount)
            assertTrue(seedStore.logFilesForAccount(inactiveAccount).size >= 4)

            // Reopen with tight global cap so activeAccount rotations trigger coalesced background global pruning.
            val tightGlobalCap = 1_500L
            val store = ChatLogStore(
                rootDir = tempDir,
                maxLogBytes = 64L * 1024L,
                maxSegmentBytes = 256L,
                maxGlobalLogBytes = tightGlobalCap,
            )
            for (i in 1..8) {
                store.append(
                    activeAccount,
                    ChatLogRecord(5_000L + i, ChatLogStore.CHANNEL_LOCAL, "Local", "Active", "active-$i-$payload", true),
                )
            }

            // Wait for the coalesced background worker to finish reclaiming segments and go idle
            // before comparing on-disk bytes against in-memory accounting.
            assertTrue(
                "Background global cap enforcement should finish promptly",
                store.awaitGlobalPruneIdleForTesting(timeoutMs = 5_000L),
            )

            assertTrue(
                "Background global cap enforcement should prune older inactive segments",
                store.totalBytesOnDisk(inactiveAccount) < inactiveInitialBytes,
            )
            assertTrue("Inactive account active segment must be preserved", store.logFilesForAccount(inactiveAccount).isNotEmpty())
            assertTrue("Active account active segment must be preserved", store.logFilesForAccount(activeAccount).isNotEmpty())
            assertEquals("active-8-$payload", store.loadAll(activeAccount).last().message)
            assertAccountingMatchesDisk(tempDir, store, listOf(inactiveAccount, activeAccount))
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    private fun assertAccountingMatchesDisk(
        rootDir: File,
        store: ChatLogStore,
        accounts: List<String>,
    ) {
        val actualTotal = actualTotalBytesOnDisk(rootDir)
        assertEquals("totalBytesOnDisk() must match actual disk bytes", actualTotal, store.totalBytesOnDisk())
        val perGrid = store.perGridBytesOnDisk()
        val legacy = store.sharedLegacyBytesOnDisk()
        assertEquals(
            "perGridBytesOnDisk().values.sum() + sharedLegacyBytesOnDisk() must equal totalBytesOnDisk()",
            actualTotal,
            perGrid.values.sum() + legacy,
        )
        for (account in accounts) {
            val dir = store.fileForAccount(account).parentFile
            val expected = if (dir != null && dir.isDirectory) actualBytesInDir(dir) else 0L
            assertEquals("totalBytesOnDisk($account) must match disk", expected, store.totalBytesOnDisk(account))
        }
    }

    private fun actualTotalBytesOnDisk(rootDir: File): Long {
        if (!rootDir.isDirectory) return 0L
        var total = 0L
        for (child in rootDir.listFiles().orEmpty()) {
            if (!child.isDirectory) continue
            total += actualBytesInDir(child)
            for (grandChild in child.listFiles().orEmpty()) {
                if (grandChild.isDirectory) {
                    total += actualBytesInDir(grandChild)
                }
            }
        }
        return total
    }

    private fun actualBytesInDir(dir: File): Long {
        if (!dir.isDirectory) return 0L
        return dir.listFiles().orEmpty()
            .filter { it.isFile && (it.name == ChatLogStore.LEGACY_FILENAME || it.name.matches(Regex("^segment-\\d+\\.log$"))) }
            .sumOf { it.length().coerceAtLeast(0L) }
    }

    private fun percentileMs(sortedNanos: LongArray, fraction: Double): Double {
        if (sortedNanos.isEmpty()) return 0.0
        val idx = ((sortedNanos.size - 1) * fraction).toInt().coerceIn(0, sortedNanos.size - 1)
        return sortedNanos[idx] / 1_000_000.0
    }
}
