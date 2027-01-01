package app.linkpoint.viewer

import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.SpendCategory
import app.linkpoint.viewer.data.LindenLedgerStore
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.SpendGuardrailMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class LindenLedgerControllerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun canonicalAccount(grid: String, hexChar: Char): String = "${grid}_${hexChar.toString().repeat(64)}"

    @Test
    fun hydratesPersistedHistoryRetainsOnDisconnectAndIsolatesAccountSwitch() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = TestScope(dispatcher)
        val root = tempFolder.newFolder("controller_ledger")
        val store = LindenLedgerStore(root)
        val savedGuardrails = HashMap<String, LindenSpendGuardrailConfig>()

        val accountA = canonicalAccount("agni", 'a')
        val accountB = canonicalAccount("agni", 'b')

        val controller = LindenLedgerController(
            store = store,
            loadGuardrails = { savedGuardrails[it] ?: LindenSpendGuardrailConfig() },
            saveGuardrails = { key, cfg -> savedGuardrails[key] = cfg },
            scope = controllerScope,
            ioDispatcher = dispatcher,
        )

        // Bind Account A and configure spend guardrails
        controller.bindAccount(accountA)
        controllerScope.advanceUntilIdle()
        controller.updateSpendGuardrails(
            accountA,
            LindenSpendGuardrailConfig(
                dailyCapLinden = 500,
                singlePaymentThresholdLinden = 200,
                mode = SpendGuardrailMode.HARD_BLOCK,
                duplicateWindowSeconds = 45,
            ),
        )
        assertEquals(500, controller.spendGuardrails.value.dailyCapLinden)

        // Emit SENT payment, then reconcile in place to CONFIRMED
        val sent = PaymentNotice(
            id = 1L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.SENT,
            targetId = UUID.randomUUID(),
            targetName = "Vendor A",
            isResident = false,
            amount = 120,
            timestampMs = 1_700_000_000_000L,
        )
        controller.onSessionNoticesChanged(accountA, listOf(sent))
        controllerScope.advanceUntilIdle()
        assertEquals(1, controller.ledgerEntries.value.size)
        assertEquals(PaymentStatus.SENT, controller.ledgerEntries.value.first().status)

        val confirmed = sent.copy(status = PaymentStatus.CONFIRMED, balanceAfter = 880)
        controller.onSessionNoticesChanged(accountA, listOf(confirmed))
        controllerScope.advanceUntilIdle()
        assertEquals(1, controller.ledgerEntries.value.size)
        assertEquals(PaymentStatus.CONFIRMED, controller.ledgerEntries.value.first().status)
        assertEquals(1, store.loadAll(accountA).size)

        // Simulate disconnect (session.paymentNotices resets to emptyList)
        controller.onSessionNoticesChanged(accountA, emptyList())
        controllerScope.advanceUntilIdle()
        assertEquals("Persisted history must survive disconnect", 1, controller.ledgerEntries.value.size)
        assertTrue(controller.currentSessionNoticeIds.value.isEmpty())

        // Switch to Account B: Account A's receipts and guardrails must not leak
        controller.bindAccount(accountB)
        controllerScope.advanceUntilIdle()
        assertTrue(controller.ledgerEntries.value.isEmpty())
        assertEquals(0, controller.spendGuardrails.value.dailyCapLinden)

        // Record a receipt on Account B
        val noticeB = PaymentNotice(
            id = 1L,
            direction = PaymentDirection.INCOMING,
            status = PaymentStatus.RECEIVED,
            targetId = UUID.randomUUID(),
            targetName = "Payer B",
            isResident = true,
            amount = 75,
            timestampMs = 1_700_000_010_000L,
        )
        controller.onSessionNoticesChanged(accountB, listOf(noticeB))
        controllerScope.advanceUntilIdle()
        assertEquals(1, controller.ledgerEntries.value.size)

        // Switch back to Account A: bindAccount stays lazy until ensureHydrated() is requested
        controller.bindAccount(accountA)
        controllerScope.advanceUntilIdle()
        assertTrue(controller.ledgerEntries.value.isEmpty())
        controller.ensureHydrated()
        controllerScope.advanceUntilIdle()
        assertEquals(1, controller.ledgerEntries.value.size)
        assertEquals("Vendor A", controller.ledgerEntries.value.first().targetName)
        assertEquals(PaymentStatus.CONFIRMED, controller.ledgerEntries.value.first().status)
        assertEquals(500, controller.spendGuardrails.value.dailyCapLinden)

        // Clear history for Account A leaves Account B untouched
        controller.clearHistory(accountA)
        controllerScope.advanceUntilIdle()
        assertTrue(controller.ledgerEntries.value.isEmpty())
        assertEquals(1, store.loadAll(accountB).size)
    }

    @Test
    fun resetClearsMemoryCancelsInFlightHydrationAndIgnoresPostResetEmptyNotices() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = TestScope(dispatcher)
        val root = tempFolder.newFolder("controller_reset")
        val store = LindenLedgerStore(root)
        val guardrailsA = LindenSpendGuardrailConfig(
            dailyCapLinden = 750,
            singlePaymentThresholdLinden = 150,
            mode = SpendGuardrailMode.HARD_BLOCK,
            duplicateWindowSeconds = 60,
        )
        val savedGuardrails = hashMapOf<String, LindenSpendGuardrailConfig>()
        var loadGuardrailsCalls = 0

        val accountA = canonicalAccount("agni", 'c')
        savedGuardrails[accountA] = guardrailsA

        val persistedNotice = PaymentNotice(
            id = 10L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.CONFIRMED,
            targetId = UUID.randomUUID(),
            targetName = "Persisted Vendor",
            isResident = false,
            amount = 90,
            timestampMs = 1_700_000_100_000L,
        )
        val _ = store.upsert(
            accountA,
            app.linkpoint.viewer.data.LindenLedgerRecord.fromPaymentNotice("prev_10", persistedNotice),
        )

        val controller = LindenLedgerController(
            store = store,
            loadGuardrails = { key ->
                loadGuardrailsCalls++
                savedGuardrails[key] ?: LindenSpendGuardrailConfig()
            },
            saveGuardrails = { key, cfg -> savedGuardrails[key] = cfg },
            scope = controllerScope,
            ioDispatcher = dispatcher,
        )

        // Start hydration, then reset before hydration completes so in-flight job is canceled.
        controller.bindAccount(accountA)
        controller.ensureHydrated()
        assertEquals(guardrailsA, controller.spendGuardrails.value)
        controller.reset()
        controllerScope.advanceUntilIdle()

        assertTrue(controller.ledgerEntries.value.isEmpty())
        assertTrue(controller.currentSessionNoticeIds.value.isEmpty())
        assertEquals(LindenSpendGuardrailConfig(), controller.spendGuardrails.value)

        // Bind and populate active session notices, then reset.
        controller.bindAccount(accountA)
        controllerScope.advanceUntilIdle()
        controller.onSessionNoticesChanged(accountA, listOf(persistedNotice.copy(id = 11L, targetName = "Live Vendor")))
        controllerScope.advanceUntilIdle()
        assertEquals(2, controller.ledgerEntries.value.size)
        assertEquals(setOf(11L), controller.currentSessionNoticeIds.value)
        assertEquals(guardrailsA, controller.spendGuardrails.value)

        controller.reset()
        assertTrue(controller.ledgerEntries.value.isEmpty())
        assertTrue(controller.currentSessionNoticeIds.value.isEmpty())
        assertEquals(LindenSpendGuardrailConfig(), controller.spendGuardrails.value)

        // Empty session notice emission after reset must not re-bind or reload guardrails.
        val callsBeforeEmptyNotice = loadGuardrailsCalls
        controller.onSessionNoticesChanged(accountA, emptyList())
        controllerScope.advanceUntilIdle()
        assertEquals(callsBeforeEmptyNotice, loadGuardrailsCalls)
        assertTrue(controller.ledgerEntries.value.isEmpty())
        assertEquals(LindenSpendGuardrailConfig(), controller.spendGuardrails.value)

        // Re-binding later still restores durable history and guardrails cleanly once hydrated.
        controller.bindAccount(accountA)
        controller.ensureHydrated()
        controllerScope.advanceUntilIdle()
        assertEquals(2, controller.ledgerEntries.value.size)
        assertEquals(guardrailsA, controller.spendGuardrails.value)
    }

    @Test
    fun clearGridEvictsMatchingMemoryAndDiskWhilePreservingOtherGrids() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = TestScope(dispatcher)
        val root = tempFolder.newFolder("controller_clear_grid")
        val store = LindenLedgerStore(root)
        val customGridKey = "craft-grid-1234567890abcdef"
        val accountCustom = canonicalAccount(customGridKey, 'd')
        val accountAgni = canonicalAccount("agni", 'e')

        val customGuardrails = LindenSpendGuardrailConfig(dailyCapLinden = 400)
        val agniGuardrails = LindenSpendGuardrailConfig(dailyCapLinden = 900)
        val savedGuardrails = hashMapOf(
            accountCustom to customGuardrails,
            accountAgni to agniGuardrails,
        )

        val customNotice = PaymentNotice(
            id = 1L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.CONFIRMED,
            targetId = UUID.randomUUID(),
            targetName = "Custom Vendor",
            isResident = false,
            amount = 50,
            timestampMs = 1_700_000_200_000L,
        )
        val agniNotice = customNotice.copy(id = 2L, targetName = "Agni Vendor", amount = 80)
        val _ = store.upsert(
            accountCustom,
            app.linkpoint.viewer.data.LindenLedgerRecord.fromPaymentNotice("custom_1", customNotice),
        )
        val _ = store.upsert(
            accountAgni,
            app.linkpoint.viewer.data.LindenLedgerRecord.fromPaymentNotice("agni_2", agniNotice),
        )

        val controller = LindenLedgerController(
            store = store,
            loadGuardrails = { savedGuardrails[it] ?: LindenSpendGuardrailConfig() },
            saveGuardrails = { key, cfg -> savedGuardrails[key] = cfg },
            scope = controllerScope,
            ioDispatcher = dispatcher,
        )

        // Active account on deleted custom grid is evicted from memory and disk, canceling in-flight hydration.
        controller.bindAccount(accountCustom)
        controller.ensureHydrated()
        controller.clearGrid(customGridKey)
        assertTrue(controller.ledgerEntries.value.isEmpty())
        assertTrue(controller.currentSessionNoticeIds.value.isEmpty())
        assertEquals(LindenSpendGuardrailConfig(), controller.spendGuardrails.value)

        controllerScope.advanceUntilIdle()
        assertTrue(controller.ledgerEntries.value.isEmpty())
        assertTrue(store.loadAll(accountCustom).isEmpty())
        assertEquals(1, store.loadAll(accountAgni).size)

        // Deleting an unrelated custom grid keeps Agni's active in-memory state intact.
        controller.bindAccount(accountAgni)
        controller.ensureHydrated()
        controllerScope.advanceUntilIdle()
        assertEquals(1, controller.ledgerEntries.value.size)
        assertEquals(agniGuardrails, controller.spendGuardrails.value)

        controller.clearGrid(customGridKey)
        assertEquals(1, controller.ledgerEntries.value.size)
        assertEquals(agniGuardrails, controller.spendGuardrails.value)
        assertEquals(1, store.loadAll(accountAgni).size)
    }

    @Test
    fun clearAccountEvictsMatchingMemorySynchronouslyAndDeletesDiskAsynchronously() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = TestScope(dispatcher)
        val root = tempFolder.newFolder("controller_clear_account")
        val store = LindenLedgerStore(root)
        val accountA = canonicalAccount("agni", '1')
        val accountB = canonicalAccount("agni", '2')

        val guardrailsA = LindenSpendGuardrailConfig(dailyCapLinden = 300)
        val guardrailsB = LindenSpendGuardrailConfig(dailyCapLinden = 600)
        val savedGuardrails = hashMapOf(
            accountA to guardrailsA,
            accountB to guardrailsB,
        )

        val controller = LindenLedgerController(
            store = store,
            loadGuardrails = { savedGuardrails[it] ?: LindenSpendGuardrailConfig() },
            saveGuardrails = { key, cfg -> savedGuardrails[key] = cfg },
            scope = controllerScope,
            ioDispatcher = dispatcher,
        )

        val noticeA = PaymentNotice(
            id = 1L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.CONFIRMED,
            targetId = UUID.randomUUID(),
            targetName = "Vendor A",
            isResident = false,
            amount = 40,
            timestampMs = 1_700_000_300_000L,
        )
        val noticeB = noticeA.copy(id = 2L, targetName = "Vendor B", amount = 60)

        controller.bindAccount(accountA)
        controllerScope.advanceUntilIdle()
        controller.onSessionNoticesChanged(accountA, listOf(noticeA))
        controllerScope.advanceUntilIdle()

        controller.bindAccount(accountB)
        controllerScope.advanceUntilIdle()
        controller.onSessionNoticesChanged(accountB, listOf(noticeB))
        controllerScope.advanceUntilIdle()

        // Removing inactive Account A leaves active Account B intact in memory and on disk.
        controller.clearAccount(accountA)
        assertEquals(1, controller.ledgerEntries.value.size)
        assertEquals(guardrailsB, controller.spendGuardrails.value)
        controllerScope.advanceUntilIdle()
        assertTrue(store.loadAll(accountA).isEmpty())
        assertEquals(1, store.loadAll(accountB).size)

        // Removing active Account B clears memory synchronously before IO coroutine runs, then deletes disk.
        controller.clearAccount(accountB)
        assertTrue(controller.ledgerEntries.value.isEmpty())
        assertTrue(controller.currentSessionNoticeIds.value.isEmpty())
        assertEquals(LindenSpendGuardrailConfig(), controller.spendGuardrails.value)
        assertEquals("Disk cleanup should be dispatched asynchronously", 1, store.loadAll(accountB).size)

        controllerScope.advanceUntilIdle()
        assertTrue(store.loadAll(accountB).isEmpty())
    }

    @Test
    fun clearAccountAndAwaitAndClearGridAndAwaitDeleteDiskBeforeReturningOnDelayedDispatcher() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = TestScope(dispatcher)
        val root = tempFolder.newFolder("controller_clear_await")
        val store = LindenLedgerStore(root)
        val customGridKey = "craft-grid-abcdef0123456789"
        val accountCustom = canonicalAccount(customGridKey, '7')
        val accountAgni = canonicalAccount("agni", '8')

        val controller = LindenLedgerController(
            store = store,
            loadGuardrails = { LindenSpendGuardrailConfig() },
            saveGuardrails = { _, _ -> },
            scope = controllerScope,
            ioDispatcher = dispatcher,
        )

        val notice = PaymentNotice(
            id = 1L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.CONFIRMED,
            targetId = UUID.randomUUID(),
            targetName = "Delayed Vendor",
            isResident = false,
            amount = 100,
            timestampMs = 1_700_000_400_000L,
        )

        controller.bindAccount(accountAgni)
        controller.onSessionNoticesChanged(accountAgni, listOf(notice))
        controllerScope.advanceUntilIdle()
        assertTrue(store.perGridBytesOnDisk().containsKey("agni"))

        var accountClearReturned = false
        val accountJob = launch {
            controller.clearAccountAndAwait(accountAgni)
            accountClearReturned = true
        }
        // Before dispatcher runs, clearAccountAndAwait has not returned yet.
        assertFalse(accountClearReturned)
        advanceUntilIdle()
        accountJob.join()
        assertTrue(accountClearReturned)
        assertTrue(controller.ledgerEntries.value.isEmpty())
        assertTrue(store.loadAll(accountAgni).isEmpty())
        assertFalse(store.perGridBytesOnDisk().containsKey("agni"))

        // Now verify clearGridAndAwait on custom grid.
        controller.bindAccount(accountCustom)
        controller.onSessionNoticesChanged(accountCustom, listOf(notice.copy(id = 2L)))
        controllerScope.advanceUntilIdle()
        assertTrue(store.perGridBytesOnDisk().containsKey(customGridKey))

        var gridClearReturned = false
        val gridJob = launch {
            controller.clearGridAndAwait(customGridKey)
            gridClearReturned = true
        }
        assertFalse(gridClearReturned)
        advanceUntilIdle()
        gridJob.join()
        assertTrue(gridClearReturned)
        assertTrue(controller.ledgerEntries.value.isEmpty())
        assertTrue(store.loadAll(accountCustom).isEmpty())
        assertFalse(store.perGridBytesOnDisk().containsKey(customGridKey))
    }

    @Test
    fun dispatchesIncomingReceivedPaymentsOnceAndIgnoresOutgoingOrNonReceived() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = TestScope(dispatcher)
        val root = tempFolder.newFolder("controller_incoming_callback")
        val store = LindenLedgerStore(root)
        val account = canonicalAccount("agni", '9')
        val dispatched = mutableListOf<Pair<String, PaymentNotice>>()

        val controller = LindenLedgerController(
            store = store,
            loadGuardrails = { LindenSpendGuardrailConfig() },
            saveGuardrails = { _, _ -> },
            onReceivedIncomingPayment = { key, notice ->
                dispatched.add(key to notice)
            },
            scope = controllerScope,
            ioDispatcher = dispatcher,
        )

        val incomingReceived = PaymentNotice(
            id = 10L,
            direction = PaymentDirection.INCOMING,
            status = PaymentStatus.RECEIVED,
            targetId = UUID.randomUUID(),
            targetName = "Tenant Alice",
            isResident = true,
            amount = 750,
            timestampMs = 1_700_000_500_000L,
        )
        val outgoingConfirmed = PaymentNotice(
            id = 11L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.CONFIRMED,
            targetId = UUID.randomUUID(),
            targetName = "Rent Box",
            isResident = false,
            amount = 500,
            timestampMs = 1_700_000_501_000L,
        )
        val incomingSent = incomingReceived.copy(
            id = 12L,
            status = PaymentStatus.SENT,
        )

        controller.bindAccount(account)
        controller.onSessionNoticesChanged(account, listOf(incomingReceived, outgoingConfirmed, incomingSent))
        controllerScope.advanceUntilIdle()
        assertEquals(1, dispatched.size)
        assertEquals(account, dispatched.single().first)
        assertEquals(10L, dispatched.single().second.id)

        // Repeated snapshot containing the same notice must not re-dispatch
        controller.onSessionNoticesChanged(account, listOf(incomingReceived, outgoingConfirmed))
        controllerScope.advanceUntilIdle()
        assertEquals(1, dispatched.size)

        // After reset and re-bind, a new incoming payment dispatches cleanly
        controller.reset()
        controller.bindAccount(account)
        val secondIncoming = incomingReceived.copy(id = 20L, amount = 1500)
        controller.onSessionNoticesChanged(account, listOf(secondIncoming))
        controllerScope.advanceUntilIdle()
        assertEquals(2, dispatched.size)
        assertEquals(20L, dispatched.last().second.id)
    }

    @Test
    fun updateCategoryOverridePersistsAndSurvivesSessionReconciliation() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controllerScope = TestScope(dispatcher)
        val root = tempFolder.newFolder("controller_category_override")
        val store = LindenLedgerStore(root)
        val account = canonicalAccount("agni", '8')

        val controller = LindenLedgerController(
            store = store,
            loadGuardrails = { LindenSpendGuardrailConfig() },
            saveGuardrails = { _, _ -> },
            scope = controllerScope,
            ioDispatcher = dispatcher,
        )

        val targetId = UUID.randomUUID()
        val sentNotice = PaymentNotice(
            id = 55L,
            direction = PaymentDirection.OUTGOING,
            status = PaymentStatus.SENT,
            targetId = targetId,
            targetName = "Mystery Vendor",
            isResident = false,
            amount = 450,
            timestampMs = 1_700_000_600_000L,
        )

        controller.bindAccount(account)
        controller.onSessionNoticesChanged(account, listOf(sentNotice))
        controllerScope.advanceUntilIdle()

        controller.updateCategoryOverride(account, noticeId = 55L, category = SpendCategory.RENT_AND_LAND)
        controllerScope.advanceUntilIdle()

        assertEquals(SpendCategory.RENT_AND_LAND, controller.ledgerEntries.value.single().categoryOverride)
        assertEquals(SpendCategory.RENT_AND_LAND, store.loadAll(account).single().categoryOverride)

        // When simulator confirms the same notice without categoryOverride, existing override is preserved.
        val confirmedNotice = sentNotice.copy(status = PaymentStatus.CONFIRMED, categoryOverride = null)
        controller.onSessionNoticesChanged(account, listOf(confirmedNotice))
        controllerScope.advanceUntilIdle()

        val reconciled = controller.ledgerEntries.value.single()
        assertEquals(PaymentStatus.CONFIRMED, reconciled.status)
        assertEquals(SpendCategory.RENT_AND_LAND, reconciled.categoryOverride)
    }
}
