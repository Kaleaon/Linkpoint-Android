package app.linkpoint.viewer

import android.content.SharedPreferences
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.core.model.PaymentSubmissionResult
import app.linkpoint.core.model.SpendCategory
import app.linkpoint.viewer.data.EventPayoutStatus
import app.linkpoint.viewer.data.EventSessionStore
import app.linkpoint.viewer.data.LindenLedgerStore
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import app.linkpoint.viewer.data.ParcelVenueKey
import app.linkpoint.viewer.data.ParcelVenueProfileStore
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SpendGuardrailMode
import app.linkpoint.viewer.data.TipSplitPreset
import app.linkpoint.viewer.data.TipSplitRecipient
import app.linkpoint.viewer.data.TipSplitRemainderPolicy
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.SecureRandom
import java.util.UUID

@OptIn(ExperimentalCoroutinesApi::class)
class EventHostDeckControllerTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val gridScope = "agni"
    private val accountKey = "agni_${"a".repeat(64)}"
    private val regionHandle = 1099511627776L
    private val djUuid = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val hostUuid = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val venueUuid = UUID.fromString("33333333-3333-3333-3333-333333333333")
    private val guest1Uuid = UUID.fromString("44444444-4444-4444-4444-444444444444")
    private val guest2Uuid = UUID.fromString("55555555-5555-5555-5555-555555555555")
    private val selfUuid = UUID.fromString("99999999-9999-9999-9999-999999999999")

    private fun testParcel(localId: Int = 42, name: String = "Midnight Lounge"): ParcelInfo = ParcelInfo(
        localId = localId,
        name = name,
        description = "",
        areaSqm = 2048,
        ownerId = null,
        maxPrims = 500,
        totalPrims = 120,
        musicUrl = "",
        mediaUrl = "",
    )

    private fun defaultPreset(): TipSplitPreset = TipSplitPreset(
        name = "Club Night 60/30/10",
        recipients = listOf(
            TipSplitRecipient(name = "DJ Nova", recipientId = djUuid.toString(), role = "DJ", percentage = 60),
            TipSplitRecipient(name = "Maya Host", recipientId = hostUuid.toString(), role = "Host", percentage = 30),
            TipSplitRecipient(name = "Midnight Lounge", recipientId = venueUuid.toString(), role = "Venue", percentage = 10),
        ),
        remainderPolicy = TipSplitRemainderPolicy.PRIMARY_RECIPIENT,
    )

    private class Harness(
        rootDir: File,
        scope: TestScope,
        dispatcher: CoroutineDispatcher,
        val paymentNoticesFlow: MutableStateFlow<List<PaymentNotice>> = MutableStateFlow(emptyList()),
        var onSubmitPayment: (UUID, String, Int, String) -> PaymentSubmissionResult = { _, _, _, _ ->
            PaymentSubmissionResult.Disconnected
        },
        var canSendPublicChat: Boolean = true,
    ) {
        val prefs = Prefs(InMemorySharedPreferences(), DeviceTierDefaults.STANDARD)
        val sessionStore = EventSessionStore(File(rootDir, "events"))
        val venueStore = ParcelVenueProfileStore(prefs)
        val ledgerStore = LindenLedgerStore(File(rootDir, "ledger"))
        val ledgerController = LindenLedgerController(
            store = ledgerStore,
            prefs = prefs,
            scope = scope,
            ioDispatcher = dispatcher,
        )
        val sentChats = mutableListOf<String>()
        var knownNames: Map<UUID, String> = mapOf(
            UUID.fromString("11111111-1111-1111-1111-111111111111") to "DJ Nova",
            UUID.fromString("22222222-2222-2222-2222-222222222222") to "Maya Host",
            UUID.fromString("33333333-3333-3333-3333-333333333333") to "Midnight Lounge",
        )
        var nowMs: Long = 1_700_000_000_000L

        val controller = EventHostDeckController(
            sessionStore = sessionStore,
            venueProfileStore = venueStore,
            lindenLedger = ledgerController,
            scope = scope,
            sendLocalChatAction = { msg ->
                sentChats += msg
                true
            },
            canSendPublicChat = { canSendPublicChat },
            isConnectedProvider = { true },
            selfAvatarIdProvider = { UUID.fromString("99999999-9999-9999-9999-999999999999") },
            knownNamesProvider = { knownNames },
            paymentNoticesFlowProvider = { paymentNoticesFlow },
            submitConfirmedPaymentAction = { id, name, amount, desc ->
                onSubmitPayment(id, name, amount, desc)
            },
            ioDispatcher = dispatcher,
            clockMs = { nowMs },
            random = SecureRandom(),
        )
    }

    @Test
    fun `dwell accumulates across departure and re-arrival and filters roll-call pool`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val harness = Harness(tempFolder.newFolder("dwell"), this, dispatcher)
        harness.controller.bindAccount(accountKey, gridScope)
        harness.controller.onParcelChanged(gridScope, regionHandle, "Club Island", testParcel())
        advanceUntilIdle()

        val t0 = 1_700_000_000_000L
        harness.nowMs = t0
        val _ = harness.controller.startEvent()

        // Both guests + DJ arrive on parcel
        harness.controller.onNearbyAvatarsChanged(
            listOf(
                NearbyAvatar(id = guest1Uuid, name = "Alice Guest", x = 10, y = 10, z = 25, distance = 5.0, isOnSameParcel = true),
                NearbyAvatar(id = guest2Uuid, name = "Bob Guest", x = 12, y = 10, z = 25, distance = 6.0, isOnSameParcel = true),
                NearbyAvatar(id = djUuid, name = "DJ Nova", x = 14, y = 10, z = 25, distance = 7.0, isOnSameParcel = true),
                NearbyAvatar(id = selfUuid, name = "Host Self", x = 15, y = 10, z = 25, distance = 0.0, isOnSameParcel = true),
            ),
        )
        harness.controller.toggleAttendeeStaff(djUuid.toString())

        // After 4 minutes, guest1 departs
        val t4m = t0 + 240_000L
        harness.nowMs = t4m
        harness.controller.onNearbyAvatarsChanged(
            listOf(
                NearbyAvatar(id = guest2Uuid, name = "Bob Guest", x = 12, y = 10, z = 25, distance = 6.0, isOnSameParcel = true),
                NearbyAvatar(id = djUuid, name = "DJ Nova", x = 14, y = 10, z = 25, distance = 7.0, isOnSameParcel = true),
            ),
        )

        // At 6 minutes, guest1 returns
        val t6m = t0 + 360_000L
        harness.nowMs = t6m
        harness.controller.onNearbyAvatarsChanged(
            listOf(
                NearbyAvatar(id = guest1Uuid, name = "Alice Guest", x = 10, y = 10, z = 25, distance = 5.0, isOnSameParcel = true),
                NearbyAvatar(id = guest2Uuid, name = "Bob Guest", x = 12, y = 10, z = 25, distance = 6.0, isOnSameParcel = true),
                NearbyAvatar(id = djUuid, name = "DJ Nova", x = 14, y = 10, z = 25, distance = 7.0, isOnSameParcel = true),
            ),
        )

        // At 8 minutes: guest1 has 4m + 2m = 6m dwell; guest2 has 8m dwell; DJ has 8m dwell (staff); self excluded
        val t8m = t0 + 480_000L
        harness.nowMs = t8m
        harness.controller.setMinDwellMinutes(5)
        harness.controller.setExcludeStaff(true)

        val eligibleAt5m = harness.controller.eligibleAttendees(nowMs = t8m)
        assertEquals(setOf(guest1Uuid.toString(), guest2Uuid.toString()), eligibleAt5m.map { it.avatarId }.toSet())

        // Raising min dwell to 7 minutes leaves only guest2
        harness.controller.setMinDwellMinutes(7)
        val eligibleAt7m = harness.controller.eligibleAttendees(nowMs = t8m)
        assertEquals(listOf(guest2Uuid.toString()), eligibleAt7m.map { it.avatarId })

        val winner = harness.controller.drawWinner()
        assertNotNull(winner)
        assertEquals(guest2Uuid.toString(), winner?.avatarId)
        assertTrue(harness.controller.announceWinnerInChat(winner!!.id, "Congrats Bob Guest!"))
        assertEquals(1, harness.sentChats.size)
        assertTrue(harness.sentChats.single().contains("Bob Guest"))
    }

    @Test
    fun `auto-reloads venue tip split preset and computes live EVENTS_AND_TIPS pot plus manual adjustment`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val harness = Harness(tempFolder.newFolder("tippot"), this, dispatcher)
        val venueKey = ParcelVenueKey(gridScope = gridScope, regionHandle = regionHandle, parcelLocalId = 42)
        val _ = harness.venueStore.saveTipSplitPreset(
            key = venueKey,
            parcelName = "Midnight Lounge",
            regionName = "Club Island",
            preset = defaultPreset(),
            gridScope = gridScope,
        )

        harness.controller.bindAccount(accountKey, gridScope)
        harness.controller.onParcelChanged(gridScope, regionHandle, "Club Island", testParcel())
        advanceUntilIdle()

        val t0 = 1_700_000_000_000L
        harness.nowMs = t0
        val session = harness.controller.startEvent()
        assertNotNull(session)
        assertEquals("Club Night 60/30/10", session?.activePresetName)

        // Ledger has one pre-event tip (excluded), two in-window tips (included), and one shopping outflow (excluded)
        harness.controller.onLedgerEntriesChanged(
            listOf(
                PaymentNotice(
                    id = 1L,
                    direction = PaymentDirection.INCOMING,
                    status = PaymentStatus.RECEIVED,
                    targetId = guest1Uuid,
                    targetName = "Early Tipper",
                    isResident = true,
                    amount = 500,
                    description = "Tip jar",
                    timestampMs = t0 - 10_000L,
                    categoryOverride = SpendCategory.EVENTS_AND_TIPS,
                ),
                PaymentNotice(
                    id = 2L,
                    direction = PaymentDirection.INCOMING,
                    status = PaymentStatus.RECEIVED,
                    targetId = guest1Uuid,
                    targetName = "Alice Guest",
                    isResident = true,
                    amount = 2_000,
                    description = "Great set!",
                    timestampMs = t0 + 60_000L,
                    categoryOverride = SpendCategory.EVENTS_AND_TIPS,
                ),
                PaymentNotice(
                    id = 3L,
                    direction = PaymentDirection.INCOMING,
                    status = PaymentStatus.RECEIVED,
                    targetId = guest2Uuid,
                    targetName = "Bob Guest",
                    isResident = true,
                    amount = 2_000,
                    description = "Awesome music",
                    timestampMs = t0 + 120_000L,
                    categoryOverride = SpendCategory.EVENTS_AND_TIPS,
                ),
                PaymentNotice(
                    id = 4L,
                    direction = PaymentDirection.OUTGOING,
                    status = PaymentStatus.CONFIRMED,
                    targetId = guest2Uuid,
                    targetName = "Store",
                    isResident = false,
                    amount = 500,
                    description = "Bought jacket",
                    timestampMs = t0 + 150_000L,
                    categoryOverride = SpendCategory.SHOPPING_AND_FASHION,
                ),
            ),
        )
        harness.controller.setManualTipAdjustment(250)

        val active = harness.controller.state.value.activeSession!!
        assertEquals(4_250, active.effectiveTipPotLinden)
        assertEquals(2, active.detectedTipCount)
        assertEquals(listOf(2_550, 1_275, 425), active.payouts.map { it.amountLinden })
    }

    @Test
    fun `aggregate guardrail evaluation warns and hard-blocks multi-recipient batch`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val harness = Harness(tempFolder.newFolder("guardrail"), this, dispatcher)
        val venueKey = ParcelVenueKey(gridScope = gridScope, regionHandle = regionHandle, parcelLocalId = 42)
        val _ = harness.venueStore.saveTipSplitPreset(
            key = venueKey,
            parcelName = "Midnight Lounge",
            regionName = "Club Island",
            preset = defaultPreset(),
            gridScope = gridScope,
        )
        harness.ledgerController.bindAccount(accountKey)
        harness.controller.bindAccount(accountKey, gridScope)
        harness.controller.onParcelChanged(gridScope, regionHandle, "Club Island", testParcel())
        advanceUntilIdle()

        val _ = harness.controller.startEvent()
        harness.controller.setManualTipAdjustment(4_250)

        harness.ledgerController.updateSpendGuardrails(
            accountKey,
            LindenSpendGuardrailConfig(
                dailyCapLinden = 2_000,
                mode = SpendGuardrailMode.SOFT_WARNING,
            ),
        )
        val softPrecheck = harness.controller.evaluatePayoutPrecheck(
            balance = 10_000,
            payBlockedByRlva = false,
            guestHandoffActive = false,
        )
        assertTrue(softPrecheck.guardrailEvaluation.requiresExplicitConfirmation)
        assertFalse(softPrecheck.guardrailEvaluation.isHardBlocked)

        harness.ledgerController.updateSpendGuardrails(
            accountKey,
            LindenSpendGuardrailConfig(
                dailyCapLinden = 2_000,
                mode = SpendGuardrailMode.HARD_BLOCK,
            ),
        )
        val hardPrecheck = harness.controller.evaluatePayoutPrecheck(
            balance = 10_000,
            payBlockedByRlva = false,
            guestHandoffActive = false,
        )
        assertTrue(hardPrecheck.guardrailEvaluation.isHardBlocked)
        assertFalse(hardPrecheck.canExecute)
    }

    @Test
    fun `partial failure locks confirmed first recipient and retries only second and third`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val harness = Harness(tempFolder.newFolder("retry"), this, dispatcher)
        val venueKey = ParcelVenueKey(gridScope = gridScope, regionHandle = regionHandle, parcelLocalId = 42)
        val _ = harness.venueStore.saveTipSplitPreset(
            key = venueKey,
            parcelName = "Midnight Lounge",
            regionName = "Club Island",
            preset = defaultPreset(),
            gridScope = gridScope,
        )
        harness.ledgerController.bindAccount(accountKey)
        harness.controller.bindAccount(accountKey, gridScope)
        harness.controller.onParcelChanged(gridScope, regionHandle, "Club Island", testParcel())
        advanceUntilIdle()

        val _ = harness.controller.startEvent()
        harness.controller.setManualTipAdjustment(4_250)

        val sentOrder = mutableListOf<Pair<UUID, Int>>()
        var failSecondAttempt = true
        var txSeq = 0

        harness.onSubmitPayment = { targetId, targetName, amount, description ->
            sentOrder += targetId to amount
            if (targetId == hostUuid && failSecondAttempt) {
                PaymentSubmissionResult.Disconnected
            } else {
                txSeq += 1
                val notice = PaymentNotice(
                    id = txSeq.toLong(),
                    direction = PaymentDirection.OUTGOING,
                    status = PaymentStatus.CONFIRMED,
                    targetId = targetId,
                    targetName = targetName,
                    isResident = true,
                    amount = amount,
                    description = description,
                    timestampMs = harness.nowMs + txSeq * 1_000L,
                    categoryOverride = SpendCategory.EVENTS_AND_TIPS,
                )
                harness.paymentNoticesFlow.value = harness.paymentNoticesFlow.value + notice
                harness.ledgerController.onSessionNoticesChanged(accountKey, harness.paymentNoticesFlow.value)
                PaymentSubmissionResult.Sent(notice)
            }
        }

        // First run: 1st recipient confirms, 2nd fails (Disconnected), 3rd remains queued
        val _ = harness.controller.launchPayoutBatch()
        advanceUntilIdle()

        val afterFirstRun = harness.controller.state.value.activeSession!!.payouts
        assertEquals(EventPayoutStatus.CONFIRMED, afterFirstRun[0].status)
        assertEquals(EventPayoutStatus.FAILED, afterFirstRun[1].status)
        assertEquals(EventPayoutStatus.QUEUED, afterFirstRun[2].status)
        assertEquals(listOf(djUuid to 2_550, hostUuid to 1_275), sentOrder)

        // Retry: 1st recipient MUST remain locked (never double-paid); 2nd and 3rd confirm
        failSecondAttempt = false
        val _ = harness.controller.launchPayoutBatch()
        advanceUntilIdle()

        val afterRetry = harness.controller.state.value.activeSession!!.payouts
        assertTrue(afterRetry.all { it.status == EventPayoutStatus.CONFIRMED })
        assertEquals(
            listOf(djUuid to 2_550, hostUuid to 1_275, hostUuid to 1_275, venueUuid to 425),
            sentOrder,
        )
        assertEquals(1, sentOrder.count { it.first == djUuid })

        // Verify receipts were linked to the event session in LindenLedgerStore
        val sessionId = harness.controller.state.value.activeSession!!.id
        val taggedEntries = harness.ledgerController.ledgerEntries.value.filter { it.eventSessionId == sessionId }
        assertEquals(3, taggedEntries.size)
    }

    @Test
    fun `haltUnsentPayouts stops remaining queued transfers when sheet dismisses or backgrounds`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val harness = Harness(tempFolder.newFolder("halt"), this, dispatcher)
        val venueKey = ParcelVenueKey(gridScope = gridScope, regionHandle = regionHandle, parcelLocalId = 42)
        val _ = harness.venueStore.saveTipSplitPreset(
            key = venueKey,
            parcelName = "Midnight Lounge",
            regionName = "Club Island",
            preset = defaultPreset(),
            gridScope = gridScope,
        )
        harness.ledgerController.bindAccount(accountKey)
        harness.controller.bindAccount(accountKey, gridScope)
        harness.controller.onParcelChanged(gridScope, regionHandle, "Club Island", testParcel())
        advanceUntilIdle()

        val _ = harness.controller.startEvent()
        harness.controller.setManualTipAdjustment(1_000)

        var sentCount = 0
        harness.onSubmitPayment = { targetId, targetName, amount, description ->
            sentCount += 1
            val notice = PaymentNotice(
                id = (100 + sentCount).toLong(),
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.CONFIRMED,
                targetId = targetId,
                targetName = targetName,
                isResident = true,
                amount = amount,
                description = description,
                timestampMs = harness.nowMs + sentCount * 1_000L,
                categoryOverride = SpendCategory.EVENTS_AND_TIPS,
            )
            harness.paymentNoticesFlow.value = harness.paymentNoticesFlow.value + notice
            // Simulate sheet dismiss/background immediately after first payout is transmitted
            harness.controller.haltUnsentPayouts()
            PaymentSubmissionResult.Sent(notice)
        }

        val _ = harness.controller.launchPayoutBatch()
        advanceUntilIdle()

        assertEquals(1, sentCount)
        val items = harness.controller.state.value.activeSession!!.payouts
        assertEquals(EventPayoutStatus.CONFIRMED, items[0].status)
        assertEquals(EventPayoutStatus.QUEUED, items[1].status)
        assertEquals(EventPayoutStatus.QUEUED, items[2].status)
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String, defValue: String?): String? = data[key] as? String ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val staged = linkedMapOf<String, Any?>()
            private val removals = linkedSetOf<String>()
            private var clearAll = false

            override fun putString(key: String, value: String?): SharedPreferences.Editor = apply { staged[key] = value }
            override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                staged[key] = values?.toSet()
            }
            override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply { staged[key] = value }
            override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply { staged[key] = value }
            override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply { staged[key] = value }
            override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply { staged[key] = value }
            override fun remove(key: String): SharedPreferences.Editor = apply { removals += key }
            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) data.clear()
                removals.forEach { data.remove(it) }
                staged.forEach { (k, v) -> if (v == null) data.remove(k) else data[k] = v }
            }
        }
    }
}
