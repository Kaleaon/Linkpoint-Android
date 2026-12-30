package app.linkpoint.viewer.groups

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SecretStore
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostDrawableResourceProvider
import app.linkpoint.viewer.host.ViewerHostMipmapResourceProvider
import app.linkpoint.viewer.host.ViewerHostPluralResourceProvider
import app.linkpoint.viewer.host.ViewerHostStringResourceProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID
import javax.crypto.KeyGenerator

@RunWith(RobolectricTestRunner::class)
class ScheduledGroupNoticeWorkSchedulerRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun uniqueWorkNameAndDataKeyRemainStable() {
        assertEquals("scheduled_notice_id", ScheduledGroupNoticeWorkScheduler.WORK_DATA_NOTICE_ID)
        assertEquals(
            "scheduled_group_notice_abc-123",
            ScheduledGroupNoticeWorkScheduler.uniqueWorkName("abc-123"),
        )
    }

    @Test
    fun bridgeDispatchesDueScheduledGroupNoticesCallback() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val observedContexts = mutableListOf<Context>()
        ViewerHostBridge.install(
            stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
            pluralProvider = ViewerHostPluralResourceProvider { 0 },
            drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
            mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.ic_dialog_info },
            processDueScheduledGroupNotices = { ctx -> observedContexts += ctx },
        )

        ViewerHostBridge.processDueScheduledGroupNotices(app)

        assertEquals(1, observedContexts.size)
        assertSame(app, observedContexts.single())
    }

    @Test
    fun bridgeDispatchesRegisterAndUnregisterScheduledNoticeHostCallbacks() {
        val application = ApplicationProvider.getApplicationContext<Application>()
        val sp = application.getSharedPreferences("sched_bridge_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val secrets = SecretStore(sp, alias = "test_sched_bridge") { key }
        val prefs = Prefs(
            sp = sp,
            deviceTierDefaults = DeviceTierDefaults.STANDARD,
            secrets = secrets,
        )
        val host = ViewerHost(app = application, prefs = prefs)
        val registered = mutableListOf<ViewerHost>()
        val unregistered = mutableListOf<ViewerHost>()
        try {
            ViewerHostBridge.install(
                stringProvider = ViewerHostStringResourceProvider { android.R.string.ok },
                pluralProvider = ViewerHostPluralResourceProvider { 0 },
                drawableProvider = ViewerHostDrawableResourceProvider { android.R.drawable.ic_dialog_info },
                mipmapProvider = ViewerHostMipmapResourceProvider { android.R.drawable.ic_dialog_info },
                hostOrNullProvider = { host },
                registerScheduledGroupNoticeHost = { h -> registered += h },
                unregisterScheduledGroupNoticeHost = { h -> unregistered += h },
            )

            assertSame(host, ViewerHostBridge.hostOrNull(application))
            ViewerHostBridge.registerScheduledGroupNoticeHost(host)
            ViewerHostBridge.unregisterScheduledGroupNoticeHost(host)

            assertEquals(1, registered.size)
            assertSame(host, registered.single())
            assertEquals(1, unregistered.size)
            assertSame(host, unregistered.single())
        } finally {
            host.close()
        }
    }
}
