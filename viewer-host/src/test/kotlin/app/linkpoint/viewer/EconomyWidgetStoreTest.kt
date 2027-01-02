package app.linkpoint.viewer

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.PaymentDirection
import app.linkpoint.core.model.PaymentNotice
import app.linkpoint.core.model.PaymentStatus
import app.linkpoint.viewer.data.LindenLedgerStore
import app.linkpoint.viewer.data.LindenSpendGuardrailConfig
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalCoroutinesApi::class)
class EconomyWidgetStoreTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class InMemorySharedPreferences : SharedPreferences {
        private val values = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = HashMap(values)

        override fun getString(key: String?, defValue: String?): String? = values[key] as? String ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = values[key] as? MutableSet<String> ?: defValues

        override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue

        override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue

        override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue

        override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue

        override fun contains(key: String?): Boolean = values.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = values?.toMutableSet()
            }

            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }

            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = null
            }

            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) values.clear()
                for ((k, v) in pending) {
                    if (v == null) values.remove(k) else values[k] = v
                }
            }
        }

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }

    private class StubContext(
        val prefs: SharedPreferences = InMemorySharedPreferences(),
    ) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this

        override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = prefs
    }

    @Before
    fun setUp() {
        EconomyWidgetStore.resetForTesting()
    }

    @After
    fun tearDown() {
        EconomyWidgetStore.resetForTesting()
    }

    @Test
    fun `buildEconomyWidgetSnapshot computes monthly spend, today spend, and ignores failed transactions`() {
        val zone = ZoneOffset.UTC
        val nowMs = LocalDate.of(2027, 1, 15).atStartOfDay(zone).toInstant().toEpochMilli() + 3_600_000L
        val earlierThisMonthMs = LocalDate.of(2027, 1, 5).atStartOfDay(zone).toInstant().toEpochMilli()
        val lastMonthMs = LocalDate.of(2026, 12, 20).atStartOfDay(zone).toInstant().toEpochMilli()

        val notices = listOf(
            PaymentNotice(
                id = 1L,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.CONFIRMED,
                targetId = null,
                targetName = "Shop A",
                isResident = false,
                amount = 250,
                balanceAfter = 1_750,
                timestampMs = nowMs - 1_000L,
            ),
            PaymentNotice(
                id = 2L,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.CONFIRMED,
                targetId = null,
                targetName = "Shop B",
                isResident = false,
                amount = 500,
                balanceAfter = 2_000,
                timestampMs = earlierThisMonthMs,
            ),
            PaymentNotice(
                id = 3L,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.FAILED,
                targetId = null,
                targetName = "Failed Shop",
                isResident = false,
                amount = 999,
                balanceAfter = 1_750,
                timestampMs = nowMs,
            ),
            PaymentNotice(
                id = 4L,
                direction = PaymentDirection.OUTGOING,
                status = PaymentStatus.CONFIRMED,
                targetId = null,
                targetName = "Old Month",
                isResident = false,
                amount = 400,
                balanceAfter = 2_500,
                timestampMs = lastMonthMs,
            ),
        )

        val snapshot = buildEconomyWidgetSnapshot(
            accountKey = "agni_alice",
            accountLabel = "Alice Resident",
            balanceLinden = null,
            notices = notices,
            guardrails = LindenSpendGuardrailConfig(monthlyCapLinden = 2_000),
            nowMs = nowMs,
            zoneId = zone,
        )

        assertEquals("agni_alice", snapshot.accountKey)
        assertEquals("Alice Resident", snapshot.accountLabel)
        assertEquals(1_750, snapshot.balanceLinden)
        assertEquals(750, snapshot.monthlySpentLinden)
        assertEquals(2_000, snapshot.monthlyCapLinden)
        assertEquals(250, snapshot.recentSpendLinden)
        assertEquals(2, snapshot.recentTransactionCount)
    }

    @Test
    fun `EconomyWidgetStore deduplicates unchanged snapshots and pushes updates on metric changes`() {
        val context = StubContext()
        val pushed = mutableListOf<EconomyWidgetSnapshot?>()
        EconomyWidgetStore.widgetRefreshDispatcher = { _, snap -> pushed += snap }

        val first = EconomyWidgetSnapshot(
            accountKey = "agni_alice",
            accountLabel = "Alice",
            balanceLinden = 1_500,
            monthlySpentLinden = 300,
            monthlyCapLinden = 1_000,
            recentSpendLinden = 100,
            recentTransactionCount = 2,
            updatedAtMs = 1_000L,
        )

        assertTrue(EconomyWidgetStore.publish(context, first))
        assertEquals(1, pushed.size)

        // Same metrics with newer timestamp should be deduplicated.
        assertFalse(EconomyWidgetStore.publish(context, first.copy(updatedAtMs = 2_000L)))
        assertEquals(1, pushed.size)

        // Updated monthly cap triggers immediate push.
        assertTrue(EconomyWidgetStore.publish(context, first.copy(monthlyCapLinden = 2_000, updatedAtMs = 3_000L)))
        assertEquals(2, pushed.size)
        assertEquals(2_000, EconomyWidgetStore.read(context, "agni_alice")?.monthlyCapLinden)

        // Clearing account removes snapshot and notifies widgets.
        assertTrue(EconomyWidgetStore.clearAccount(context, "agni_alice"))
        assertNull(EconomyWidgetStore.read(context, "agni_alice"))
        assertEquals(3, pushed.size)
    }

    @Test
    fun `LindenLedgerController pushes economy callback on notice and guardrail updates`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val store = LindenLedgerStore(tempFolder.newFolder("ledger"))
        var savedConfig = LindenSpendGuardrailConfig(monthlyCapLinden = 1_000)
        val events = mutableListOf<Triple<String, Int, Int>>()

        val controller = LindenLedgerController(
            store = store,
            loadGuardrails = { savedConfig },
            saveGuardrails = { _, cfg -> savedConfig = cfg },
            scope = scope,
            ioDispatcher = dispatcher,
            onEconomyChanged = { accountKey, entries, guardrails ->
                events += Triple(accountKey, entries.size, guardrails.monthlyCapLinden)
            },
        )

        controller.bindAccount("agni_alice")
        controller.onSessionNoticesChanged(
            accountKey = "agni_alice",
            sessionNotices = listOf(
                PaymentNotice(
                    id = 10L,
                    direction = PaymentDirection.OUTGOING,
                    status = PaymentStatus.CONFIRMED,
                    targetId = null,
                    targetName = "Vendor",
                    isResident = false,
                    amount = 120,
                    balanceAfter = 880,
                    timestampMs = 50_000L,
                ),
            ),
        )
        advanceUntilIdle()

        assertTrue("Ledger update must notify economy callback", events.any { it.first == "agni_alice" && it.second == 1 })

        controller.updateSpendGuardrails("agni_alice", LindenSpendGuardrailConfig(monthlyCapLinden = 5_000))
        val last = events.lastOrNull()
        assertNotNull(last)
        assertEquals("agni_alice", last?.first)
        assertEquals(5_000, last?.third)
    }
}
