package app.linkpoint.viewer.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationPayload
import app.linkpoint.core.model.NotificationRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
class IgnoredAlertRecordAndPrefsTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun simulatorAlert(
        id: String = "alert:1",
        title: String = "Simulator Alert",
        subtitle: String = "",
        body: String = "Parcel entry is restricted to group members.",
        senderId: String? = null,
        senderIsObject: Boolean = false,
        requiresCaution: Boolean = false,
        payload: NotificationPayload? = null,
    ): NotificationRecord = NotificationRecord(
        id = id,
        category = NotificationCategory.ALERTS,
        kind = NotificationKind.SIMULATOR_ALERT,
        title = title,
        subtitle = subtitle,
        body = body,
        timestampMs = 1_700_000_000_000L,
        senderId = senderId,
        senderIsObject = senderIsObject,
        requiresCaution = requiresCaution,
        payload = payload,
    )

    @Test
    fun alertKeyIsDeterministicAcrossOccurrencesAndDistinguishesSourceKind() {
        val first = simulatorAlert(id = "alert:1", subtitle = "Parcel Entry Notice", body = "You   entered a restricted parcel.")
        val second = simulatorAlert(id = "alert:99", subtitle = "parcel entry notice", body = "You entered a restricted parcel.")
        val asObject = simulatorAlert(
            id = "alert:100",
            subtitle = "Parcel Entry Notice",
            body = "You entered a restricted parcel.",
            senderIsObject = true,
        )

        assertEquals(IgnoredAlertRecord.alertKeyFor(first), IgnoredAlertRecord.alertKeyFor(second))
        assertNotEquals(IgnoredAlertRecord.alertKeyFor(first), IgnoredAlertRecord.alertKeyFor(asObject))
    }

    @Test
    fun canSuppressExemptsRegionRestartsCautionAlertsAndNonSimulatorKinds() {
        val normalSimAlert = simulatorAlert(body = "Teleport fee confirmation")
        val normalObjectAlert = simulatorAlert(subtitle = "Tip Jar", body = "Thank you!", senderIsObject = true)
        val restartByText = simulatorAlert(body = "This region will restart in 5 minutes.")
        val restartByPayload = simulatorAlert(
            body = "Maintenance notice",
            payload = NotificationPayload.RegionRestart(
                regionName = "Sandbox",
                countdownText = "5m",
                senderName = null,
                serverMessage = null,
            ),
        )
        val cautionAlert = simulatorAlert(body = "Debit permission warning", requiresCaution = true)
        val groupNotice = simulatorAlert(body = "Weekly meeting").copy(kind = NotificationKind.GROUP_NOTICE)

        assertTrue(IgnoredAlertRecord.canSuppress(normalSimAlert))
        assertTrue(IgnoredAlertRecord.canSuppress(normalObjectAlert))
        assertFalse(IgnoredAlertRecord.canSuppress(restartByText))
        assertFalse(IgnoredAlertRecord.canSuppress(restartByPayload))
        assertFalse(IgnoredAlertRecord.canSuppress(cautionAlert))
        assertFalse(IgnoredAlertRecord.canSuppress(groupNotice))
        assertNull(IgnoredAlertRecord.fromNotificationRecord(restartByText, ignoredAtMs = 1_700_000_000_000L))
        assertNull(IgnoredAlertRecord.fromNotificationRecord(cautionAlert, ignoredAtMs = 1_700_000_000_000L))
    }

    @Test
    fun jsonCodecRoundTripsDeduplicatesAndEnforcesMaxCap() {
        val r1 = IgnoredAlertRecord(
            alertKey = "simulator||simulator alert|parcel entry notice",
            label = "Parcel Entry Notice",
            senderIsObject = false,
            ignoredAtMs = 1_700_000_100_000L,
        )
        val r2 = IgnoredAlertRecord(
            alertKey = "object|obj-1|object alert|script inventory notice",
            label = "Script Inventory Notice",
            senderIsObject = true,
            ignoredAtMs = 1_700_000_200_000L,
        )
        val encoded = IgnoredAlertRecord.encodeJson(listOf(r1, r2, r1))
        val decoded = IgnoredAlertRecord.decodeJson(encoded)
        assertEquals(listOf(r1, r2), decoded)

        val oversized = (1..(IgnoredAlertRecord.MAX_RECORDS + 20)).map { idx ->
            IgnoredAlertRecord(
                alertKey = "simulator||alert|$idx",
                label = "Alert $idx",
                senderIsObject = false,
                ignoredAtMs = idx.toLong(),
            )
        }
        val capped = IgnoredAlertRecord.decodeJson(IgnoredAlertRecord.encodeJson(oversized))
        assertEquals(IgnoredAlertRecord.MAX_RECORDS, capped.size)
    }

    @Test
    fun prefsPersistsAcrossRestartsAndParticipatesInBackupSelectiveRestoreAndScopedReset() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val sourceSp = ctx.getSharedPreferences("ignored_alerts_backup_source", Context.MODE_PRIVATE)
        val _ = sourceSp.edit().clear().commit()
        val sourcePrefs = Prefs(sourceSp)

        val resolved = PrefsKeyRegistry.resolve(Prefs.KEY_IGNORED_SIMULATOR_ALERTS)
        assertNotNull(resolved)
        assertEquals(SettingsCategory.SOCIAL_AO, resolved?.category)
        assertEquals(PrefValueType.STRING, resolved?.valueType)

        val record = IgnoredAlertRecord.fromNotificationRecord(
            record = simulatorAlert(subtitle = "Parcel Entry Notice", body = "Parcel entry notice"),
            ignoredAtMs = 1_700_000_500_000L,
        )!!
        sourcePrefs.ignoredSimulatorAlerts = listOf(record)

        // Simulate app restart with a fresh Prefs wrapper backed by the same SharedPreferences
        val restartedPrefs = Prefs(sourceSp)
        assertEquals(listOf(record), restartedPrefs.ignoredSimulatorAlerts)

        // Export backup and selectively restore SOCIAL_AO into a clean Prefs
        val backupDoc = sourcePrefs.exportSettingsBackup(
            appVersion = "2.5.0",
            now = Instant.parse("2026-12-13T18:30:00Z"),
        )
        val encodedJson = SettingsBackupCodec.encode(backupDoc)
        val parsed = SettingsBackupCodec.decode(encodedJson)
        assertTrue(parsed is SettingsBackupParseResult.Success)
        val decodedDoc = (parsed as SettingsBackupParseResult.Success).document

        val targetSp = ctx.getSharedPreferences("ignored_alerts_backup_target", Context.MODE_PRIVATE)
        val _ = targetSp.edit().clear().commit()
        val targetPrefs = Prefs(targetSp)
        val importResult = targetPrefs.importSettingsBackup(decodedDoc, setOf(SettingsCategory.SOCIAL_AO))
        assertTrue(importResult.appliedEntryCount >= 1)
        assertEquals(listOf(record), targetPrefs.ignoredSimulatorAlerts)

        // Scoped reset of SOCIAL_AO clears ignored alerts cleanly
        val resetResult = targetPrefs.resetSettingsCategories(setOf(SettingsCategory.SOCIAL_AO))
        assertTrue(resetResult.totalAffectedEntries >= 1)
        assertTrue(targetPrefs.ignoredSimulatorAlerts.isEmpty())
    }
}
