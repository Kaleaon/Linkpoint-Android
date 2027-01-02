package app.linkpoint.viewer

import android.app.AlarmManager
import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.SecretStore
import app.linkpoint.viewer.data.addCustomGrid
import app.linkpoint.viewer.data.loadCustomGrids
import app.linkpoint.viewer.data.upsertSavedAccount
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioHostBridge
import app.linkpoint.viewer.mediaaudio.MediaAudioPluralsKey
import app.linkpoint.viewer.mediaaudio.MediaAudioResourceProvider
import app.linkpoint.viewer.mediaaudio.MediaAudioStringKey
import app.linkpoint.viewer.notifications.ImSnoozeReminderScheduler
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.LooperMode
import java.io.File
import java.util.UUID
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ImInboxTriageLifecycleRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()

    @Before
    fun setUp() {
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { android.R.string.ok },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.sym_def_app_icon },
        )
        MediaAudioHostBridge.install(
            resourceProvider = object : MediaAudioResourceProvider {
                override fun stringResId(key: MediaAudioStringKey): Int = android.R.string.ok
                override fun pluralsResId(key: MediaAudioPluralsKey): Int = 0
            },
        )
    }

    @After
    fun tearDown() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
        val app = ApplicationProvider.getApplicationContext<Application>()
        val _ = File(app.filesDir, ImSnoozeReminderScheduler.STORE_DIR_NAME).deleteRecursively()
    }

    private fun createHost(app: Application, prefsName: String): ViewerHost {
        val sp = app.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val secrets = SecretStore(sp, alias = "test_$prefsName") { key }
        val prefs = Prefs(sp = sp, deviceTierDefaults = DeviceTierDefaults.STANDARD, secrets = secrets)
        return ViewerHost(app = app, prefs = prefs).also { createdHosts.add(it) }
    }

    @Test
    fun removeSavedAccountPurgesTriageFilesClearsActiveStateAndCancelsSnoozeAlarms() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val triageRoot = File(app.filesDir, ImSnoozeReminderScheduler.STORE_DIR_NAME)
        val _ = triageRoot.deleteRecursively()

        val host = createHost(app, "im_triage_remove_account_${UUID.randomUUID()}")
        val removedProfile = SavedAccountProfile(gridKey = Grid.AGNI.key, gridLabel = Grid.AGNI.label, residentName = "Alice Resident")
        val keptProfile = SavedAccountProfile(gridKey = Grid.AGNI.key, gridLabel = Grid.AGNI.label, residentName = "Bob Resident")
        val _ = host.prefs.upsertSavedAccount(removedProfile)
        val _ = host.prefs.upsertSavedAccount(keptProfile)

        val removedScope = host.prefs.canonicalAccountScope(removedProfile.gridKey, removedProfile.residentName)
        val keptScope = host.prefs.canonicalAccountScope(keptProfile.gridKey, keptProfile.residentName)
        val peerRemoved = UUID.randomUUID()
        val peerKept = UUID.randomUUID()
        val nowMs = System.currentTimeMillis()

        // Seed kept account first, then bind removed account as active.
        host.imInboxTriage.bindAccount(keptScope)
        assertNotNull(host.imInboxTriage.snoozeThread(peerKept, "KeptPeer", "Stay", nowMs + 3_600_000L))

        host.imInboxTriage.bindAccount(removedScope)
        assertTrue(host.imInboxTriage.togglePin(peerRemoved))
        assertNotNull(host.imInboxTriage.snoozeThread(peerRemoved, "RemovedPeer", "Gone", nowMs + 3_600_000L))

        val alarmManager = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadowAlarm = shadowOf(alarmManager)
        val alarmsBefore = shadowAlarm.scheduledAlarms.size
        assertTrue(alarmsBefore >= 2)
        assertTrue(host.imInboxTriageStore.accountDirectory(removedScope).exists())

        host.removeSavedAccount(removedProfile, alsoClearPassword = false)
        // Active in-memory state is cleared immediately on the caller thread.
        assertTrue(host.imInboxTriage.state.value.isEmpty)

        host.awaitGridCacheIdle()

        assertFalse(
            "Removed account triage directory must be deleted",
            host.imInboxTriageStore.accountDirectory(removedScope).exists(),
        )
        assertTrue(
            "Kept account triage directory must remain intact",
            host.imInboxTriageStore.accountDirectory(keptScope).exists(),
        )
        assertEquals(alarmsBefore - 1, shadowAlarm.scheduledAlarms.size)
        assertEquals(
            1,
            ImSnoozeReminderScheduler.rescheduleAllFutureSnoozes(app, nowMs = nowMs, store = host.imInboxTriageStore),
        )
    }

    @Test
    fun deleteCustomGridExclusivePurgesTriageFilesAndCancelsSnoozeAlarms() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val triageRoot = File(app.filesDir, ImSnoozeReminderScheduler.STORE_DIR_NAME)
        val _ = triageRoot.deleteRecursively()

        val host = createHost(app, "im_triage_delete_grid_${UUID.randomUUID()}")
        val customGrid = Grid(
            key = "triage_custom_grid",
            label = "Triage Custom Grid",
            loginUrl = "https://triage-custom.example.org/login/",
        )
        val _ = host.prefs.addCustomGrid(customGrid)
        host.customGrids.value = host.prefs.loadCustomGrids()
        val customProfile = SavedAccountProfile(gridKey = customGrid.key, gridLabel = customGrid.label, residentName = "Grid User")
        val _ = host.prefs.upsertSavedAccount(customProfile)

        val customScope = host.prefs.canonicalAccountScope(customProfile.gridKey, customProfile.residentName)
        val peerId = UUID.randomUUID()
        val nowMs = System.currentTimeMillis()

        host.imInboxTriage.bindAccount(customScope)
        assertTrue(host.imInboxTriage.togglePin(peerId))
        assertNotNull(host.imInboxTriage.snoozeThread(peerId, "CustomPeer", "Hello", nowMs + 3_600_000L))
        assertTrue(host.imInboxTriageStore.accountDirectory(customScope).exists())

        val alarmManager = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val shadowAlarm = shadowOf(alarmManager)
        assertTrue(shadowAlarm.scheduledAlarms.isNotEmpty())

        host.deleteCustomGrid(customGrid.key)
        host.awaitGridCacheIdle()

        assertFalse(
            "Deleted custom grid triage directory must be removed",
            host.imInboxTriageStore.accountDirectory(customScope).exists(),
        )
        assertTrue(host.imInboxTriage.state.value.isEmpty)
        assertEquals(
            0,
            ImSnoozeReminderScheduler.rescheduleAllFutureSnoozes(app, nowMs = nowMs, store = host.imInboxTriageStore),
        )
    }

    @Test
    fun deleteCustomGridSharedCacheKeyPurgesOnlyExclusiveAccountScopes() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val triageRoot = File(app.filesDir, ImSnoozeReminderScheduler.STORE_DIR_NAME)
        val _ = triageRoot.deleteRecursively()

        val host = createHost(app, "im_triage_shared_grid_${UUID.randomUUID()}")
        // Alias grid sharing Grid.AGNI's login URL / GridCacheKey.
        val aliasGrid = Grid(
            key = "agni_triage_alias",
            label = "Agni Alias",
            loginUrl = Grid.AGNI.loginUrl,
        )
        val _ = host.prefs.addCustomGrid(aliasGrid)
        host.customGrids.value = host.prefs.loadCustomGrids()

        val aliasOnlyProfile = SavedAccountProfile(gridKey = aliasGrid.key, gridLabel = aliasGrid.label, residentName = "Alias Only Resident")
        val survivingProfile = SavedAccountProfile(gridKey = Grid.AGNI.key, gridLabel = Grid.AGNI.label, residentName = "Surviving Agni Resident")
        val _ = host.prefs.upsertSavedAccount(aliasOnlyProfile)
        val _ = host.prefs.upsertSavedAccount(survivingProfile)

        val aliasScope = host.prefs.canonicalAccountScope(aliasOnlyProfile.gridKey, aliasOnlyProfile.residentName)
        val survivingScope = host.prefs.canonicalAccountScope(survivingProfile.gridKey, survivingProfile.residentName)
        val peerAlias = UUID.randomUUID()
        val peerSurviving = UUID.randomUUID()
        val nowMs = System.currentTimeMillis()

        host.imInboxTriage.bindAccount(survivingScope)
        assertNotNull(host.imInboxTriage.snoozeThread(peerSurviving, "Survivor", "Keep me", nowMs + 3_600_000L))
        host.imInboxTriage.bindAccount(aliasScope)
        assertNotNull(host.imInboxTriage.snoozeThread(peerAlias, "AliasPeer", "Purge me", nowMs + 3_600_000L))

        host.deleteCustomGrid(aliasGrid.key)
        host.awaitGridCacheIdle()

        assertFalse(
            "Exclusive account on shared-cache-key alias grid must be purged",
            host.imInboxTriageStore.accountDirectory(aliasScope).exists(),
        )
        assertTrue(
            "Surviving account on shared Grid.AGNI must remain intact",
            host.imInboxTriageStore.accountDirectory(survivingScope).exists(),
        )
        assertEquals(
            1,
            ImSnoozeReminderScheduler.rescheduleAllFutureSnoozes(app, nowMs = nowMs, store = host.imInboxTriageStore),
        )
    }

    @Test
    fun purgeUnusedGridStorageLockedClearsMatchingGridAndExclusiveScopes() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val triageRoot = File(app.filesDir, ImSnoozeReminderScheduler.STORE_DIR_NAME)
        val _ = triageRoot.deleteRecursively()

        val host = createHost(app, "im_triage_purge_locked_${UUID.randomUUID()}")
        val oldGridKey = GridCacheKey.fromIdentity("old_custom_grid")
        val oldGridScope = "${oldGridKey}_${"a".repeat(64)}"
        val exclusiveLegacyScope = "legacy_alias_${"b".repeat(64)}"
        val unrelatedScope = "agni_${"c".repeat(64)}"
        val nowMs = System.currentTimeMillis()

        host.imInboxTriage.bindAccount(oldGridScope)
        assertNotNull(host.imInboxTriage.snoozeThread(UUID.randomUUID(), "OldPeer", "Old", nowMs + 3_600_000L))
        host.imInboxTriage.bindAccount(exclusiveLegacyScope)
        assertNotNull(host.imInboxTriage.snoozeThread(UUID.randomUUID(), "LegacyPeer", "Legacy", nowMs + 3_600_000L))
        host.imInboxTriage.bindAccount(unrelatedScope)
        assertNotNull(host.imInboxTriage.snoozeThread(UUID.randomUUID(), "AgniPeer", "Stay", nowMs + 3_600_000L))

        host.purgeUnusedGridStorageLocked(
            gridCacheKey = oldGridKey,
            exclusiveScopesToPurge = setOf(exclusiveLegacyScope),
            clearDiskCache = {},
        )

        assertFalse(host.imInboxTriageStore.accountDirectory(oldGridScope).exists())
        assertFalse(host.imInboxTriageStore.accountDirectory(exclusiveLegacyScope).exists())
        assertTrue(host.imInboxTriageStore.accountDirectory(unrelatedScope).exists())
        assertEquals(
            1,
            ImSnoozeReminderScheduler.rescheduleAllFutureSnoozes(app, nowMs = nowMs, store = host.imInboxTriageStore),
        )
    }
}
