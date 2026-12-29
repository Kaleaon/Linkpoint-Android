package app.linkpoint.viewer.groups

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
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
}
