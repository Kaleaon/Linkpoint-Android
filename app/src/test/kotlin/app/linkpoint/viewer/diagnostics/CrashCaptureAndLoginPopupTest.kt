package app.linkpoint.viewer.diagnostics

import android.content.SharedPreferences
import app.linkpoint.core.diagnostics.BugReport
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.BugReportStatus
import app.linkpoint.core.diagnostics.GitHubBugReportBuilder
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.ui.LoginCrashPromptLogic
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SharedPreferences test double that distinguishes synchronous [Editor.commit] from
 * asynchronous [Editor.apply] so tests can verify crash state survives abrupt process termination.
 */
private class CrashTestSharedPreferences(
    private val dropAsyncApply: Boolean = false,
) : SharedPreferences {
    val committedData = LinkedHashMap<String, Any?>()
    var commitCount = 0

    override fun getAll(): MutableMap<String, *> = LinkedHashMap(committedData)
    override fun getString(key: String?, defValue: String?): String? =
        (committedData[key] as? String) ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        (committedData[key] as? Set<String>)?.toMutableSet() ?: defValues

    override fun getInt(key: String?, defValue: Int): Int = (committedData[key] as? Int) ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = (committedData[key] as? Long) ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = (committedData[key] as? Float) ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean =
        (committedData[key] as? Boolean) ?: defValue

    override fun contains(key: String?): Boolean = committedData.containsKey(key)

    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val staged = LinkedHashMap<String, Any?>()
        private val removals = HashSet<String>()
        private var clearAll = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor = apply {
            if (value == null) removals += key else { removals -= key; staged[key] = value }
        }

        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            if (values == null) removals += key else { removals -= key; staged[key] = values.toSet() }
        }

        override fun putInt(key: String, value: Int): SharedPreferences.Editor = apply {
            removals -= key; staged[key] = value
        }

        override fun putLong(key: String, value: Long): SharedPreferences.Editor = apply {
            removals -= key; staged[key] = value
        }

        override fun putFloat(key: String, value: Float): SharedPreferences.Editor = apply {
            removals -= key; staged[key] = value
        }

        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor = apply {
            removals -= key; staged[key] = value
        }

        override fun remove(key: String): SharedPreferences.Editor = apply {
            staged.remove(key); removals += key
        }

        override fun clear(): SharedPreferences.Editor = apply {
            clearAll = true; staged.clear(); removals.clear()
        }

        override fun commit(): Boolean {
            commitCount++
            flushToStore()
            return true
        }

        override fun apply() {
            if (!dropAsyncApply) {
                flushToStore()
            }
        }

        private fun flushToStore() {
            if (clearAll) committedData.clear()
            for (k in removals) committedData.remove(k)
            committedData.putAll(staged)
        }
    }

    override fun registerOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(
        listener: SharedPreferences.OnSharedPreferenceChangeListener?,
    ) = Unit
}

class CrashCaptureAndLoginPopupTest {

    private fun resolveAppFile(relativePath: String): File {
        val direct = File(relativePath)
        if (direct.exists()) return direct
        return File("app/$relativePath")
    }

    @Test
    fun uncaughtHandlerSynchronouslyPersistsSanitizedCrashBeforeDelegatingAndSurvivesRestart() {
        val reportsDir = Files.createTempDirectory("linkpoint-crash-test").toFile()
        try {
            // Even if async SharedPreferences.apply() were lost on process death, commit() must succeed!
            val sp = CrashTestSharedPreferences(dropAsyncApply = true)
            val prefs = Prefs(sp)
            val reporter = AutoBugReporter(
                context = null,
                prefs = prefs,
                reportsDir = reportsDir,
                installDefaultHandler = false,
            )
            reporter.contextProvider = {
                AutoBugReporter.SessionContextSnapshot(
                    regionName = "Ahern",
                    connectionState = "CONNECTED",
                    layoutPack = "lcars",
                    palette = "aurora",
                    telemetryLines = listOf(
                        "seed=https://sim99.agni.lindenlab.com:12043/cap/11112222-3333-4444-5555-666677778888",
                        "session_id=secretSessionToken98765",
                    ),
                )
            }
            reporter.recordBreadcrumb(
                "login",
                "Authenticated user=resident@example.com password=MyTopSecretPassword! token=BearerSecretabc123",
            )

            val persistedBeforeDelegate = AtomicBoolean(false)
            val committedIdBeforeDelegate = AtomicReference<String?>(null)
            val delegatedThrowable = AtomicReference<Throwable?>(null)

            val previousHandler = Thread.UncaughtExceptionHandler { _, throwable ->
                val jsonFiles = reportsDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
                persistedBeforeDelegate.set(jsonFiles.size == 1 && jsonFiles.first().length() > 0L)
                committedIdBeforeDelegate.set(prefs.unacknowledgedCrashId)
                delegatedThrowable.set(throwable)
            }

            val crashHandler = reporter.createUncaughtExceptionHandler(previousHandler)
            val fatalError = IllegalStateException(
                "Crash fetching https://sim99.agni.lindenlab.com:12043/CAPS/secret-cap-id/ with auth_token=tok_live_555",
            )
            crashHandler.uncaughtException(Thread("RenderThread"), fatalError)

            assertTrue(
                "Crash JSON must be synchronously flushed to disk before previous handler runs",
                persistedBeforeDelegate.get(),
            )
            assertNotNull(
                "Unacknowledged crash ID must be synchronously committed via commit() before previous handler runs",
                committedIdBeforeDelegate.get(),
            )
            assertEquals("Previous default UncaughtExceptionHandler must be invoked", fatalError, delegatedThrowable.get())
            assertTrue("Expected synchronous SharedPreferences.commit()", sp.commitCount > 0)

            // Verify raw file on disk contains zero secrets, capability URLs, or personal credentials
            val savedFile = reportsDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }!!.single()
            val rawDiskJson = savedFile.readText()
            assertFalse(rawDiskJson.contains("11112222-3333-4444-5555-666677778888"))
            assertFalse(rawDiskJson.contains("secret-cap-id"))
            assertFalse(rawDiskJson.contains("secretSessionToken98765"))
            assertFalse(rawDiskJson.contains("MyTopSecretPassword!"))
            assertFalse(rawDiskJson.contains("BearerSecretabc123"))
            assertFalse(rawDiskJson.contains("tok_live_555"))
            assertFalse(rawDiskJson.contains("resident@example.com"))

            // Simulate fresh process launch after crash: new Prefs & AutoBugReporter over same disk & prefs
            val restartedPrefs = Prefs(sp)
            val restartedReporter = AutoBugReporter(
                context = null,
                prefs = restartedPrefs,
                reportsDir = reportsDir,
                installDefaultHandler = false,
            )
            val pending = restartedReporter.pendingCrashPrompt.value
            assertNotNull("Unacknowledged crash must reload automatically on next app launch", pending)
            assertEquals(BugReportSeverity.FATAL_CRASH, pending!!.severity)
            assertFalse(pending.reviewed)
            assertEquals(BugReportStatus.PENDING, pending.status)
            assertTrue(
                "LoginScreen must display post-crash popup when unacknowledged crash is present",
                LoginCrashPromptLogic.shouldShowPostCrashPopup(pending),
            )
        } finally {
            reportsDir.deleteRecursively()
        }
    }

    @Test
    fun loginPopupStateTransitionsOnDismissAndSendBugReportPreventRepeatedPrompts() {
        val reportsDir = Files.createTempDirectory("linkpoint-popup-transitions").toFile()
        try {
            val sp = CrashTestSharedPreferences(dropAsyncApply = true)
            val prefs = Prefs(sp)
            val launchedUrls = mutableListOf<String>()

            // 1. Clean install: no crash -> LoginScreen popup is NOT shown
            val initialReporter = AutoBugReporter(
                context = null,
                prefs = prefs,
                reportsDir = reportsDir,
                installDefaultHandler = false,
                urlLauncher = { _, url -> launchedUrls.add(url); true },
            )
            assertNull(initialReporter.pendingCrashPrompt.value)
            assertFalse(LoginCrashPromptLogic.shouldShowPostCrashPopup(initialReporter.pendingCrashPrompt.value))

            // Non-fatal error should NOT trigger the post-crash LoginScreen popup
            val nonFatal = initialReporter.captureException(
                throwable = RuntimeException("Non-fatal network hiccup"),
                severity = BugReportSeverity.NETWORK_ERROR,
            )
            assertNotNull(nonFatal)
            assertNull(initialReporter.pendingCrashPrompt.value)
            assertFalse(LoginCrashPromptLogic.shouldShowPostCrashPopup(nonFatal))

            // 2. Simulate first fatal crash -> Dismiss ("Not now") -> verify popup suppressed now and on restart
            initialReporter.createUncaughtExceptionHandler(null)
                .uncaughtException(Thread("main"), RuntimeException("First crash"))

            val relaunchedAfterCrash1 = AutoBugReporter(
                context = null,
                prefs = Prefs(sp),
                reportsDir = reportsDir,
                installDefaultHandler = false,
                urlLauncher = { _, url -> launchedUrls.add(url); true },
            )
            val crash1 = relaunchedAfterCrash1.pendingCrashPrompt.value
            assertNotNull(crash1)
            assertTrue(LoginCrashPromptLogic.shouldShowPostCrashPopup(crash1))
            assertFalse(
                "Popup hides while login request is actively working",
                LoginCrashPromptLogic.shouldShowPostCrashPopup(crash1, isLoginWorking = true),
            )
            assertFalse(
                "Popup hides while Settings/Diagnostics overlay is open",
                LoginCrashPromptLogic.shouldShowPostCrashPopup(crash1, isOverlayOpen = true),
            )

            // User taps "Not now" / Dismiss
            relaunchedAfterCrash1.dismissCrashPrompt(crash1!!.id)
            assertNull(relaunchedAfterCrash1.pendingCrashPrompt.value)
            assertNull(Prefs(sp).unacknowledgedCrashId)
            val dismissedReport = relaunchedAfterCrash1.reports.value.first { it.id == crash1.id }
            assertTrue(dismissedReport.reviewed)
            assertEquals(BugReportStatus.DISMISSED, dismissedReport.status)
            assertFalse(LoginCrashPromptLogic.shouldShowPostCrashPopup(dismissedReport))

            // Next launch after dismissal must NOT show the popup again
            val relaunchedAfterDismiss = AutoBugReporter(
                context = null,
                prefs = Prefs(sp),
                reportsDir = reportsDir,
                installDefaultHandler = false,
            )
            assertNull(
                "Dismissed crash must not reappear on subsequent launches",
                relaunchedAfterDismiss.pendingCrashPrompt.value,
            )

            // 3. Simulate second fatal crash -> User taps "Send bug report" -> opens GitHub & acknowledges crash
            relaunchedAfterDismiss.createUncaughtExceptionHandler(null)
                .uncaughtException(Thread("GLThread"), IllegalArgumentException("Second crash in shader"))

            val relaunchedAfterCrash2 = AutoBugReporter(
                context = null,
                prefs = Prefs(sp),
                reportsDir = reportsDir,
                installDefaultHandler = false,
                urlLauncher = { _, url -> launchedUrls.add(url); true },
            )
            val crash2 = relaunchedAfterCrash2.pendingCrashPrompt.value
            assertNotNull(crash2)
            assertTrue(LoginCrashPromptLogic.shouldShowPostCrashPopup(crash2))

            val payload = relaunchedAfterCrash2.sendBugReportToGitHub(
                ctx = null,
                report = crash2!!,
                additionalNotes = "Happened right after teleporting",
            )
            assertEquals(1, launchedUrls.size)
            assertEquals(payload.issueUrl, launchedUrls.single())
            assertTrue(launchedUrls.single().startsWith(GitHubBugReportBuilder.GITHUB_ISSUES_NEW_URL))
            assertNull(relaunchedAfterCrash2.pendingCrashPrompt.value)
            assertNull(Prefs(sp).unacknowledgedCrashId)

            val sentReport = relaunchedAfterCrash2.reports.value.first { it.id == crash2.id }
            assertTrue(sentReport.reviewed)
            assertEquals(BugReportStatus.SENT, sentReport.status)
            assertFalse(LoginCrashPromptLogic.shouldShowPostCrashPopup(sentReport))

            // Next launch after sending bug report must NOT show the popup again
            val relaunchedAfterSend = AutoBugReporter(
                context = null,
                prefs = Prefs(sp),
                reportsDir = reportsDir,
                installDefaultHandler = false,
            )
            assertNull(
                "Reported crash must not reappear on subsequent launches",
                relaunchedAfterSend.pendingCrashPrompt.value,
            )
        } finally {
            reportsDir.deleteRecursively()
        }
    }

    @Test
    fun nativeOrAnrCrashTriggersLoginPopupAndManualSendBugReportOpensGitHub() {
        val nativeCrash = BugReport(
            fingerprint = "native998877",
            severity = BugReportSeverity.NATIVE_OR_ANR,
            title = "Native Crash (SIG11) in app.linkpoint.viewer",
            exceptionClass = "Native Crash (SIG11)",
            message = "Process terminated by Android",
            stackTrace = "backtrace: #00 pc 00042a10 libfilament-jni.so",
            reviewed = false,
            status = BugReportStatus.PENDING,
        )
        assertTrue(LoginCrashPromptLogic.shouldShowPostCrashPopup(nativeCrash))

        val reportsDir = Files.createTempDirectory("linkpoint-manual-github").toFile()
        try {
            val sp = CrashTestSharedPreferences(dropAsyncApply = true)
            val launchedUrls = mutableListOf<String>()
            val reporter = AutoBugReporter(
                context = null,
                prefs = Prefs(sp),
                reportsDir = reportsDir,
                installDefaultHandler = false,
                urlLauncher = { _, url -> launchedUrls.add(url); true },
            )

            // Startup Android 11+ NATIVE_OR_ANR historical exit capture must synchronously update unacknowledgedCrashId
            reporter.ingestHistoricalExitRecords(
                listOf(
                    AutoBugReporter.HistoricalExitRecord(
                        reason = android.app.ApplicationExitInfo.REASON_CRASH_NATIVE,
                        status = 11,
                        timestampMs = 1_733_100_000_000L,
                        processName = "app.linkpoint.viewer",
                        description = "SIGSEGV in libfilament-jni.so with cap=https://sim.agni.lindenlab.com:12043/cap/secret-native-cap",
                        traceText = "backtrace:\n  #00 pc 00042a10 libfilament-jni.so",
                    ),
                ),
            )

            val capturedNative = reporter.pendingCrashPrompt.value
            assertNotNull("Startup NATIVE_OR_ANR exit must populate pendingCrashPrompt", capturedNative)
            assertEquals(BugReportSeverity.NATIVE_OR_ANR, capturedNative!!.severity)
            assertEquals(
                "unacknowledgedCrashId in Prefs must be synchronously set for NATIVE_OR_ANR exits",
                capturedNative.id,
                Prefs(sp).unacknowledgedCrashId,
            )
            assertTrue(LoginCrashPromptLogic.shouldShowPostCrashPopup(capturedNative))

            // Even if persistAndPublish is invoked via captureEvent(syncToDisk = false) for NATIVE_OR_ANR,
            // unacknowledgedCrashId and disk file must stay consistent
            reporter.dismissCrashPrompt(capturedNative.id)
            assertNull(Prefs(sp).unacknowledgedCrashId)
            val retriggeredAnr = reporter.captureEvent(
                severity = BugReportSeverity.NATIVE_OR_ANR,
                title = "ANR on main thread",
                message = "Input dispatching timed out",
            )
            assertNotNull(retriggeredAnr)
            assertEquals(retriggeredAnr!!.id, Prefs(sp).unacknowledgedCrashId)
            assertEquals(retriggeredAnr.id, reporter.pendingCrashPrompt.value?.id)

            // Dismiss and verify reopenCrashPrompt restores unacknowledged prompt state cleanly
            reporter.dismissCrashPrompt(retriggeredAnr.id)
            assertNull(reporter.pendingCrashPrompt.value)
            reporter.reopenCrashPrompt(retriggeredAnr.id)
            assertNotNull(reporter.pendingCrashPrompt.value)
            assertTrue(LoginCrashPromptLogic.shouldShowPostCrashPopup(reporter.pendingCrashPrompt.value))
            assertEquals(retriggeredAnr.id, Prefs(sp).unacknowledgedCrashId)

            val payload = reporter.createAndSendManualBugReportToGitHub(
                ctx = null,
                summary = "Avatar bake texture missing",
                notes = "Observed on OpenSim with token=mySecretToken123",
            )
            assertEquals(1, launchedUrls.size)
            assertTrue(payload.issueUrl.startsWith("https://github.com/Kaleaon/Linkpoint-Android/issues/new?title="))
            assertFalse(payload.issueUrl.contains("mySecretToken123"))
            assertNull("Sending report clears unacknowledgedCrashId", Prefs(sp).unacknowledgedCrashId)
            assertEquals(
                BugReportStatus.SENT,
                reporter.reports.value.first { it.severity == BugReportSeverity.USER_FEEDBACK }.status,
            )
        } finally {
            reportsDir.deleteRecursively()
        }
    }

    @Test
    fun bugReportAndLoginUiEnforceThemeTouchTargetsAndAccessibilityGuardrails() {
        val bugUiSrc = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui/BugReportUi.kt").readText()
        val loginSrc = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui/LoginScreen.kt").readText()
        val rootSrc = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/ui/Root.kt").readText()

        assertFalse("BugReportUi must not hardcode Color(...) literals", Regex("""\bColor\s*\(""").containsMatchIn(bugUiSrc))
        assertFalse("LoginScreen must not hardcode Color(...) literals", Regex("""\bColor\s*\(""").containsMatchIn(loginSrc))

        assertTrue("CrashDetectedDialog must use ThemedToolPanel", bugUiSrc.contains("ThemedToolPanel"))
        assertTrue("CrashDetectedDialog must expose Send bug report CTA", bugUiSrc.contains("\"Send bug report\""))
        assertTrue("CrashDetectedDialog must expose crash_dialog_send_github tag", bugUiSrc.contains("crash_dialog_send_github"))
        assertTrue("CrashDetectedDialog must expose crash_dialog_dismiss tag", bugUiSrc.contains("crash_dialog_dismiss"))
        assertTrue("Diagnostics manual bug report panel must expose manual_bug_send_github", bugUiSrc.contains("manual_bug_send_github"))
        assertTrue("Saved report cards must expose bug_card_send_github_", bugUiSrc.contains("bug_card_send_github_"))
        assertTrue("BugReportUi must enforce 48.dp touch targets", bugUiSrc.contains("48.dp"))
        assertTrue("BugReportUi must provide TalkBack contentDescription semantics", bugUiSrc.contains("contentDescription"))

        assertTrue("LoginScreen must mount CrashDetectedDialog when post-crash popup triggers", loginSrc.contains("CrashDetectedDialog("))
        assertTrue("LoginScreen must expose login_send_bug_report_button", loginSrc.contains("login_send_bug_report_button"))
        assertTrue("LoginScreen must expose Send bug report label", loginSrc.contains("Send bug report"))
        assertTrue("Root must avoid duplicate CrashDetectedDialog when DISCONNECTED", rootSrc.contains("state != ConnectionState.DISCONNECTED"))
    }
}
