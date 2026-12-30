package app.linkpoint.viewer.notifications

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ViewerHostSettingsBackupController
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.notifyScheduledGroupNotices
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ScheduledGroupNoticesBackupSyncRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()

    @After
    fun tearDownHosts() {
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    @Test
    fun setNotifyScheduledGroupNoticesPersistsAndReloadPreferencesSyncsRestoredValue() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences(
            "scheduled_group_notices_backup_sync_${UUID.randomUUID()}",
            Context.MODE_PRIVATE,
        )
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        val host = ViewerHost(app, prefs).also { createdHosts += it }

        assertTrue(host.notifyScheduledGroupNotices.value)
        assertTrue(prefs.notifyScheduledGroupNotices)

        host.setNotifyScheduledGroupNotices(false)
        assertFalse(host.notifyScheduledGroupNotices.value)
        assertFalse(prefs.notifyScheduledGroupNotices)

        // Simulate a settings backup restore mutating SharedPreferences directly.
        prefs.notifyScheduledGroupNotices = true
        assertFalse(host.notifyScheduledGroupNotices.value)

        ViewerHostSettingsBackupController(host).reloadPreferencesFromStore()
        assertTrue(host.notifyScheduledGroupNotices.value)

        prefs.notifyScheduledGroupNotices = false
        ViewerHostSettingsBackupController(host).reloadPreferencesFromStore()
        assertFalse(host.notifyScheduledGroupNotices.value)
    }
}
