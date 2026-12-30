package app.linkpoint.viewer.diagnostics

import android.app.Activity
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.BugReportStatus
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.diagnostics.AutoBugReporter.Companion.findActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class AutoBugReporterIntentTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun sendBugReportToGitHubDoesNotMarkSentWhenLaunchFails() {
        val ctx = RuntimeEnvironment.getApplication()
        val reportsDir = Files.createTempDirectory("bug-reporter-send-fail").toFile()
        try {
            val prefs = Prefs(ctx.getSharedPreferences("send-fail-test", android.content.Context.MODE_PRIVATE))
            val failing = AutoBugReporter(
                context = null,
                prefs = prefs,
                reportsDir = reportsDir,
                installDefaultHandler = false,
                urlLauncher = { _, _ -> false },
                appKey = "test-key",
            )
            val report = failing.captureEvent(
                severity = BugReportSeverity.USER_FEEDBACK,
                title = "SM-X730 send failure",
                message = "send tap minimized to lock screen",
            )
            assertNotNull(report)
            failing.sendBugReportToGitHub(ctx = null, report = report!!)
            val afterFail = failing.reports.value.single { it.id == report.id }
            assertFalse("failed launch must not mark SENT", afterFail.status == BugReportStatus.SENT)
            assertFalse("failed launch must not mark reviewed", afterFail.reviewed)

            val succeeding = AutoBugReporter(
                context = null,
                prefs = prefs,
                reportsDir = File(reportsDir, "ok"),
                installDefaultHandler = false,
                urlLauncher = { _, _ -> true },
                appKey = "test-key",
            )
            val report2 = succeeding.captureEvent(
                severity = BugReportSeverity.USER_FEEDBACK,
                title = "SM-X730 send success",
                message = "browser launched",
            )
            assertNotNull(report2)
            succeeding.sendBugReportToGitHub(ctx = null, report = report2!!)
            val afterOk = succeeding.reports.value.single { it.id == report2.id }
            assertEquals(BugReportStatus.SENT, afterOk.status)
            assertTrue(afterOk.reviewed)
        } finally {
            val _ = reportsDir.deleteRecursively()
        }
    }

    @Test
    fun browserViewIntentOmitsNewTaskFlagForActivityAndAddsItForNonActivity() {
        val url = "https://github.com/Kaleaon/Linkpoint-Android/issues/new?title=Crash"

        val fromActivity = AutoBugReporter.buildBrowserViewIntent(url = url, addNewTaskFlag = false)
        assertEquals(Intent.ACTION_VIEW, fromActivity.action)
        assertEquals(Uri.parse(url), fromActivity.data)
        assertEquals(0, fromActivity.flags and Intent.FLAG_ACTIVITY_NEW_TASK)

        val fromAppContext = AutoBugReporter.buildBrowserViewIntent(url = url, addNewTaskFlag = true)
        assertEquals(Intent.ACTION_VIEW, fromAppContext.action)
        assertTrue((fromAppContext.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
    }

    @Test
    fun shareReportChooserSingleFileSetsClipDataReadGrantAndGatesNewTaskFlag() {
        val ctx = RuntimeEnvironment.getApplication()
        val mdUri = Uri.parse("content://app.linkpoint.viewer.files/shared/linkpoint-bug-abc.md")

        val chooserFromActivity = AutoBugReporter.buildShareReportChooserIntent(
            ctx = ctx,
            title = "Filament crash",
            markdownPreview = "# Report",
            mdUri = mdUri,
            snapUri = null,
            addNewTaskFlag = false,
        )
        assertEquals(Intent.ACTION_CHOOSER, chooserFromActivity.action)
        assertEquals(0, chooserFromActivity.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
        assertTrue((chooserFromActivity.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)

        val inner = IntentCompat.getParcelableExtra(chooserFromActivity, Intent.EXTRA_INTENT, Intent::class.java)
        assertNotNull(inner)
        inner!!
        assertEquals(Intent.ACTION_SEND, inner.action)
        assertEquals("text/markdown", inner.type)
        assertEquals(mdUri, IntentCompat.getParcelableExtra(inner, Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals(mdUri, inner.clipData?.getItemAt(0)?.uri)
        assertTrue((inner.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)

        val chooserFromApp = AutoBugReporter.buildShareReportChooserIntent(
            ctx = ctx,
            title = "Filament crash",
            markdownPreview = "# Report",
            mdUri = mdUri,
            snapUri = null,
            addNewTaskFlag = true,
        )
        assertTrue((chooserFromApp.flags and Intent.FLAG_ACTIVITY_NEW_TASK) != 0)
    }

    @Test
    fun shareReportChooserMultiFileAttachesBothUrisAndGatesNewTaskFlag() {
        val ctx = RuntimeEnvironment.getApplication()
        val mdUri = Uri.parse("content://app.linkpoint.viewer.files/shared/linkpoint-bug-abc.md")
        val snapUri = Uri.parse("content://app.linkpoint.viewer.files/shared/linkpoint-bug-abc-snapshot.jpg")

        val chooser = AutoBugReporter.buildShareReportChooserIntent(
            ctx = ctx,
            title = "Filament crash",
            markdownPreview = "# Report",
            mdUri = mdUri,
            snapUri = snapUri,
            addNewTaskFlag = false,
        )
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        assertEquals(0, chooser.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
        assertTrue((chooser.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)

        val inner = IntentCompat.getParcelableExtra(chooser, Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND_MULTIPLE, inner.action)
        assertEquals("*/*", inner.type)
        assertEquals(2, inner.clipData?.itemCount)
        assertEquals(mdUri, inner.clipData?.getItemAt(0)?.uri)
        assertEquals(snapUri, inner.clipData?.getItemAt(1)?.uri)
    }

    @Test
    fun shareReportChooserAttachesSceneJsonUriAlongsideMarkdownAndSnapshot() {
        val ctx = RuntimeEnvironment.getApplication()
        val mdUri = Uri.parse("content://app.linkpoint.viewer.files/shared/linkpoint-bug-abc.md")
        val jsonUri = Uri.parse("content://app.linkpoint.viewer.files/shared/linkpoint-bug-abc-scene.json")
        val snapUri = Uri.parse("content://app.linkpoint.viewer.files/shared/linkpoint-bug-abc-snapshot.jpg")

        val chooserTwoFiles = AutoBugReporter.buildShareReportChooserIntent(
            ctx = ctx,
            title = "Scene diagnostics",
            markdownPreview = "# Report",
            mdUri = mdUri,
            snapUri = null,
            sceneJsonUri = jsonUri,
            addNewTaskFlag = false,
        )
        val innerTwo = IntentCompat.getParcelableExtra(chooserTwoFiles, Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND_MULTIPLE, innerTwo.action)
        assertEquals("*/*", innerTwo.type)
        assertEquals(2, innerTwo.clipData?.itemCount)
        assertEquals(mdUri, innerTwo.clipData?.getItemAt(0)?.uri)
        assertEquals(jsonUri, innerTwo.clipData?.getItemAt(1)?.uri)

        val chooserThreeFiles = AutoBugReporter.buildShareReportChooserIntent(
            ctx = ctx,
            title = "Scene diagnostics",
            markdownPreview = "# Report",
            mdUri = mdUri,
            snapUri = snapUri,
            sceneJsonUri = jsonUri,
            addNewTaskFlag = false,
        )
        val innerThree = IntentCompat.getParcelableExtra(chooserThreeFiles, Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND_MULTIPLE, innerThree.action)
        assertEquals(3, innerThree.clipData?.itemCount)
        assertEquals(mdUri, innerThree.clipData?.getItemAt(0)?.uri)
        assertEquals(snapUri, innerThree.clipData?.getItemAt(1)?.uri)
        assertEquals(jsonUri, innerThree.clipData?.getItemAt(2)?.uri)
    }

    @Test
    fun findActivityUnwrapsContextWrapperAndReturnsNullForApplication() {
        val app = RuntimeEnvironment.getApplication()
        assertNull(app.findActivity())

        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        val wrapped = ContextWrapper(ContextWrapper(activity))
        assertSame(activity, activity.findActivity())
        assertSame(activity, wrapped.findActivity())
    }
}
