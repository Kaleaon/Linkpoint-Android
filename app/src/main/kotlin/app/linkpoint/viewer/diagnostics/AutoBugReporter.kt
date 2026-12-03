package app.linkpoint.viewer.diagnostics

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import app.linkpoint.core.diagnostics.BugBreadcrumb
import app.linkpoint.core.diagnostics.BugReport
import app.linkpoint.core.diagnostics.BugReportFormatter
import app.linkpoint.core.diagnostics.BugReportSanitizer
import app.linkpoint.core.diagnostics.BugReportSeverity
import app.linkpoint.core.diagnostics.BugReportStatus
import app.linkpoint.core.diagnostics.GitHubBugReportBuilder
import app.linkpoint.core.diagnostics.GitHubIssuePayload
import app.linkpoint.viewer.BuildConfig
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.world.MobileMaterialCompiler
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.net.HttpURLConnection
import java.net.URI
import java.util.ArrayDeque
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Automatic crash, native-exit/ANR, coroutine, renderer, and user bug-reporting engine.
 *
 * - Installs a JVM [Thread.UncaughtExceptionHandler] before renderer/session init so fatal crashes
 *   are persisted atomically and synchronously (`fd.sync()` + `SharedPreferences.commit()`) and
 *   sanitized on-device before delegating to the previous handler.
 * - On Android 11+ (API 30+), inspects [ActivityManager.getHistoricalProcessExitReasons] on startup
 *   to automatically capture native C++ (Filament / WebRTC) crashes and ANRs from the previous run.
 * - Deduplicates repeated errors via SHA-256 fingerprint, attaches sanitized breadcrumbs + mobile
 *   `.filamat` shader status, supports one-tap GitHub issue creation against `Kaleaon/Linkpoint-Android`,
 *   and optionally auto-uploads to a configured HTTPS endpoint.
 */
class AutoBugReporter(
    private val context: Context?,
    private val prefs: Prefs,
    private val reportsDir: File,
    installDefaultHandler: Boolean = true,
    private val urlLauncher: ((Context?, String) -> Boolean)? = null,
) {
    constructor(
        context: Context,
        prefs: Prefs,
    ) : this(
        context = context,
        prefs = prefs,
        reportsDir = File(context.filesDir, "bug_reports"),
        installDefaultHandler = true,
        urlLauncher = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val breadcrumbLock = Any()
    private val breadcrumbs = ArrayDeque<BugBreadcrumb>(MAX_BREADCRUMBS)
    private val storeLock = Any()

    private val _reports = MutableStateFlow<List<BugReport>>(emptyList())
    val reports: StateFlow<List<BugReport>> = _reports.asStateFlow()

    /** Set when an unacknowledged fatal crash or native/ANR exit from a previous run is pending review. */
    private val _pendingCrashPrompt = MutableStateFlow<BugReport?>(null)
    val pendingCrashPrompt: StateFlow<BugReport?> = _pendingCrashPrompt.asStateFlow()

    val autoCaptureEnabled = MutableStateFlow(prefs.bugAutoCaptureEnabled)
    val autoUploadEnabled = MutableStateFlow(prefs.bugAutoUploadEnabled)
    val uploadEndpoint = MutableStateFlow(prefs.bugUploadEndpoint)

    /** Live context providers attached once [ViewerHost] finishes initializing. */
    @Volatile var contextProvider: (() -> SessionContextSnapshot)? = null

    data class SessionContextSnapshot(
        val regionName: String = "—",
        val connectionState: String = "—",
        val layoutPack: String = "—",
        val palette: String = "—",
        val telemetryLines: List<String> = emptyList(),
    )

    val coroutineExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Uncaught coroutine exception", throwable)
        captureException(
            throwable = throwable,
            severity = BugReportSeverity.NON_FATAL_ERROR,
            title = "Coroutine failure: ${throwable::class.simpleName}",
        )
    }

    init {
        reportsDir.mkdirs()
        loadFromDisk()
        if (installDefaultHandler) {
            installUncaughtHandler()
        }
        inspectPreviousProcessExitReasons()
        MobileMaterialCompiler.onCompileFailure = { name, err ->
            captureException(
                throwable = err,
                severity = BugReportSeverity.RENDERER_ERROR,
                title = "Mobile .filamat compile failed: $name",
            )
        }
        recordBreadcrumb("lifecycle", "AutoBugReporter initialized (v${BuildConfig.VERSION_NAME})")
        if (autoUploadEnabled.value && isValidEndpoint(uploadEndpoint.value)) {
            uploadPendingReportsAsync()
        }
    }

    fun setAutoCaptureEnabled(enabled: Boolean) {
        prefs.bugAutoCaptureEnabled = enabled
        autoCaptureEnabled.value = enabled
        recordBreadcrumb("settings", "Automatic bug capture ${if (enabled) "enabled" else "disabled"}")
    }

    fun setAutoUploadEnabled(enabled: Boolean) {
        prefs.bugAutoUploadEnabled = enabled
        autoUploadEnabled.value = enabled
        if (enabled && isValidEndpoint(uploadEndpoint.value)) {
            uploadPendingReportsAsync()
        }
    }

    fun setUploadEndpoint(url: String) {
        val trimmed = url.trim()
        prefs.bugUploadEndpoint = trimmed
        uploadEndpoint.value = trimmed
        if (autoUploadEnabled.value && isValidEndpoint(trimmed)) {
            uploadPendingReportsAsync()
        }
    }

    fun recordBreadcrumb(category: String, message: String) {
        val sanitized = BugReportSanitizer.sanitize(message).take(240)
        synchronized(breadcrumbLock) {
            if (breadcrumbs.size >= MAX_BREADCRUMBS) breadcrumbs.removeFirst()
            breadcrumbs.addLast(BugBreadcrumb(System.currentTimeMillis(), category, sanitized))
        }
    }

    fun captureException(
        throwable: Throwable,
        severity: BugReportSeverity = BugReportSeverity.NON_FATAL_ERROR,
        title: String? = null,
        threadName: String = Thread.currentThread().name,
        syncToDisk: Boolean = false,
    ): BugReport? {
        if (!autoCaptureEnabled.value && severity != BugReportSeverity.USER_FEEDBACK) return null
        val sw = StringWriter()
        throwable.printStackTrace(PrintWriter(sw))
        val rawStack = sw.toString()
        val rawMsg = throwable.message ?: throwable.toString()
        val resolvedTitle = title ?: "${throwable::class.simpleName ?: "Exception"}: ${rawMsg.take(80)}"
        val report = buildReport(
            severity = severity,
            title = resolvedTitle,
            exceptionClass = throwable::class.java.name,
            message = rawMsg,
            stackTrace = rawStack,
            threadName = threadName,
        )
        return persistAndPublish(report, syncToDisk = syncToDisk)
    }

    fun captureEvent(
        severity: BugReportSeverity,
        title: String,
        message: String,
        details: String = "",
        userNotes: String = "",
    ): BugReport? {
        if (!autoCaptureEnabled.value && severity != BugReportSeverity.USER_FEEDBACK) return null
        val report = buildReport(
            severity = severity,
            title = title,
            exceptionClass = null,
            message = message,
            stackTrace = details,
            threadName = Thread.currentThread().name,
            userNotes = userNotes,
        )
        return persistAndPublish(report, syncToDisk = false)
    }

    fun updateUserNotes(reportId: String, notes: String) {
        val sanitized = BugReportSanitizer.sanitize(notes).take(2000)
        synchronized(storeLock) {
            val updated = _reports.value.map { r ->
                if (r.id == reportId) r.copy(userNotes = sanitized).also { writeReportFile(it, forceSync = true) } else r
            }
            _reports.value = updated
            if (_pendingCrashPrompt.value?.id == reportId) {
                _pendingCrashPrompt.value = updated.firstOrNull { it.id == reportId }
            }
        }
    }

    fun markReviewed(reportId: String, dismiss: Boolean = false) {
        synchronized(storeLock) {
            val updated = _reports.value.map { r ->
                if (r.id == reportId) {
                    val nextStatus = if (dismiss && r.status == BugReportStatus.PENDING) BugReportStatus.DISMISSED else r.status
                    r.copy(reviewed = true, status = nextStatus).also { writeReportFile(it, forceSync = true) }
                } else {
                    r
                }
            }
            _reports.value = updated
            val nextPending = selectPendingCrash(updated, preferredId = null)
            _pendingCrashPrompt.value = nextPending
            prefs.setUnacknowledgedCrashIdSync(nextPending?.id)
        }
    }

    /**
     * Dismisses the post-crash popup on LoginScreen and synchronously marks unacknowledged
     * crash prompts as reviewed/dismissed so the dialog does not reappear on subsequent launches.
     */
    fun dismissCrashPrompt(reportId: String? = _pendingCrashPrompt.value?.id) {
        synchronized(storeLock) {
            val updated = _reports.value.map { r ->
                if (r.id == reportId || isUnacknowledgedCrash(r)) {
                    val nextStatus = if (r.status == BugReportStatus.PENDING) BugReportStatus.DISMISSED else r.status
                    r.copy(reviewed = true, status = nextStatus).also { writeReportFile(it, forceSync = true) }
                } else {
                    r
                }
            }
            _reports.value = updated
            _pendingCrashPrompt.value = null
            prefs.setUnacknowledgedCrashIdSync(null)
        }
    }

    /** Re-opens the crash report popup dialog on the login screen for [reportId] (or the most recent crash). */
    fun reopenCrashPrompt(reportId: String? = null) {
        synchronized(storeLock) {
            val target = if (reportId != null) {
                _reports.value.firstOrNull { it.id == reportId }
            } else {
                _reports.value.firstOrNull { isCrashSeverity(it.severity) }
            } ?: return
            val reopenedStatus = if (target.status == BugReportStatus.DISMISSED) BugReportStatus.PENDING else target.status
            val reopened = target.copy(reviewed = false, status = reopenedStatus)
                .also { writeReportFile(it, forceSync = true) }
            _reports.value = _reports.value.map { if (it.id == reopened.id) reopened else it }
            _pendingCrashPrompt.value = reopened
            prefs.setUnacknowledgedCrashIdSync(reopened.id)
        }
    }

    /**
     * Builds a sanitized, URL-encoded GitHub new-issue URL for `Kaleaon/Linkpoint-Android`,
     * copies the full sanitized Markdown report to the clipboard, opens the browser/GitHub app,
     * and marks the crash acknowledged so the popup will not repeat.
     */
    fun sendBugReportToGitHub(
        ctx: Context?,
        report: BugReport,
        additionalNotes: String = "",
        maxEncodedUrlLength: Int = GitHubBugReportBuilder.DEFAULT_MAX_ENCODED_URL_LENGTH,
    ): GitHubIssuePayload {
        if (additionalNotes.isNotBlank()) {
            updateUserNotes(report.id, additionalNotes)
        }
        val latest = synchronized(storeLock) {
            _reports.value.firstOrNull { it.id == report.id } ?: report
        }
        val payload = GitHubBugReportBuilder.build(
            report = latest,
            additionalNotes = additionalNotes,
            maxEncodedUrlLength = maxEncodedUrlLength,
        )
        if (ctx != null) {
            copyTextToClipboard(ctx, "Linkpoint Bug Report", payload.fullMarkdown)
        }
        val launched = urlLauncher?.invoke(ctx, payload.issueUrl)
            ?: (ctx != null && launchBrowserUrl(ctx, payload.issueUrl))
        if (!launched && urlLauncher == null && ctx != null) {
            runCatching { shareReport(ctx, latest) }
        }

        synchronized(storeLock) {
            val exists = _reports.value.any { it.id == latest.id }
            val updated = if (exists) {
                _reports.value.map { r ->
                    if (r.id == latest.id) {
                        r.copy(status = BugReportStatus.SENT, reviewed = true, lastUploadError = null)
                            .also { writeReportFile(it, forceSync = true) }
                    } else if (isUnacknowledgedCrash(r)) {
                        r.copy(reviewed = true).also { writeReportFile(it, forceSync = true) }
                    } else {
                        r
                    }
                }
            } else {
                val saved = latest.copy(status = BugReportStatus.SENT, reviewed = true, lastUploadError = null)
                    .also { writeReportFile(it, forceSync = true) }
                listOf(saved) + _reports.value
            }
            _reports.value = updated
            _pendingCrashPrompt.value = null
            prefs.setUnacknowledgedCrashIdSync(null)
        }
        return payload
    }

    /**
     * Convenience helper for manual "Send bug report" submission: creates a sanitized user report
     * with live session/device diagnostics and opens it as a pre-filled GitHub issue.
     */
    fun createAndSendManualBugReportToGitHub(
        ctx: Context?,
        summary: String,
        notes: String,
        maxEncodedUrlLength: Int = GitHubBugReportBuilder.DEFAULT_MAX_ENCODED_URL_LENGTH,
    ): GitHubIssuePayload {
        val cleanSummary = summary.trim().ifBlank { "Bug report from Linkpoint v${BuildConfig.VERSION_NAME}" }
        val cleanNotes = notes.trim()
        val created = captureEvent(
            severity = BugReportSeverity.USER_FEEDBACK,
            title = cleanSummary,
            message = cleanNotes.ifBlank { cleanSummary },
            userNotes = cleanNotes,
        ) ?: buildReport(
            severity = BugReportSeverity.USER_FEEDBACK,
            title = cleanSummary,
            exceptionClass = null,
            message = cleanNotes.ifBlank { cleanSummary },
            stackTrace = "",
            threadName = Thread.currentThread().name,
            userNotes = cleanNotes,
        )
        return sendBugReportToGitHub(
            ctx = ctx,
            report = created,
            additionalNotes = cleanNotes,
            maxEncodedUrlLength = maxEncodedUrlLength,
        )
    }

    fun deleteReport(reportId: String) {
        synchronized(storeLock) {
            File(reportsDir, "$reportId.json").delete()
            val remaining = _reports.value.filterNot { it.id == reportId }
            _reports.value = remaining
            val nextPending = selectPendingCrash(remaining, preferredId = prefs.unacknowledgedCrashId)
            _pendingCrashPrompt.value = nextPending
            prefs.setUnacknowledgedCrashIdSync(nextPending?.id)
        }
    }

    fun clearAll() {
        synchronized(storeLock) {
            reportsDir.listFiles()?.forEach { it.delete() }
            _reports.value = emptyList()
            _pendingCrashPrompt.value = null
            prefs.setUnacknowledgedCrashIdSync(null)
        }
    }

    fun uploadPendingReportsAsync() {
        val endpoint = uploadEndpoint.value.trim()
        if (!isValidEndpoint(endpoint)) return
        scope.launch {
            val pending = _reports.value.filter {
                it.status == BugReportStatus.PENDING || it.status == BugReportStatus.FAILED
            }
            for (report in pending) {
                uploadSingleReport(report, endpoint)
            }
        }
    }

    fun uploadReportNow(reportId: String) {
        val endpoint = uploadEndpoint.value.trim()
        if (!isValidEndpoint(endpoint)) return
        val report = _reports.value.firstOrNull { it.id == reportId } ?: return
        scope.launch { uploadSingleReport(report, endpoint) }
    }

    private fun uploadSingleReport(report: BugReport, endpoint: String) {
        try {
            val conn = (URI(endpoint).toURL().openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 10_000
                readTimeout = 10_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("User-Agent", "Linkpoint-Android/${BuildConfig.VERSION_NAME}")
            }
            val payload = BugReportFormatter.toJson(report).toByteArray(Charsets.UTF_8)
            conn.outputStream.use { it.write(payload) }
            val code = conn.responseCode
            conn.disconnect()
            if (code in 200..299) {
                updateReportStatus(report.id, BugReportStatus.SENT, null)
            } else {
                updateReportStatus(report.id, BugReportStatus.FAILED, "HTTP $code")
            }
        } catch (t: Throwable) {
            updateReportStatus(report.id, BugReportStatus.FAILED, t.message ?: t::class.simpleName)
        }
    }

    private fun updateReportStatus(reportId: String, status: BugReportStatus, error: String?) {
        synchronized(storeLock) {
            val updated = _reports.value.map { r ->
                if (r.id == reportId) {
                    r.copy(status = status, lastUploadError = error, reviewed = true)
                        .also { writeReportFile(it, forceSync = true) }
                } else {
                    r
                }
            }
            _reports.value = updated
            if (_pendingCrashPrompt.value?.id == reportId && status == BugReportStatus.SENT) {
                val nextPending = selectPendingCrash(updated, preferredId = null)
                _pendingCrashPrompt.value = nextPending
                prefs.setUnacknowledgedCrashIdSync(nextPending?.id)
            }
        }
    }

    /** Export a sanitized Markdown bug report via Android's FileProvider share sheet. */
    fun shareReport(ctx: Context, report: BugReport) {
        val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
        val file = File(dir, "linkpoint-bug-${report.fingerprint}.md")
        file.writeText(BugReportFormatter.toMarkdown(report))
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        val intent = Intent(Intent.ACTION_SEND)
            .setType("text/markdown")
            .putExtra(Intent.EXTRA_SUBJECT, "[Linkpoint Bug] ${report.title}")
            .putExtra(Intent.EXTRA_TEXT, BugReportFormatter.toMarkdown(report).take(2000))
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(intent, "Share Bug Report").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        markReviewed(report.id)
    }

    fun copyReportToClipboard(ctx: Context, report: BugReport) {
        copyTextToClipboard(ctx, "Linkpoint Bug Report", BugReportFormatter.toMarkdown(report))
    }

    private fun copyTextToClipboard(ctx: Context, label: String, text: String) {
        runCatching {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            cm.setPrimaryClip(ClipData.newPlainText(label, text))
        }
    }

    private fun launchBrowserUrl(ctx: Context, url: String): Boolean = runCatching {
        val intent = Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        true
    }.getOrDefault(false)

    internal fun createUncaughtExceptionHandler(
        previous: Thread.UncaughtExceptionHandler?,
    ): Thread.UncaughtExceptionHandler = CrashUncaughtHandler(this, previous)

    private fun installUncaughtHandler() {
        val current = Thread.getDefaultUncaughtExceptionHandler()
        val unwrappedPrevious = if (current is CrashUncaughtHandler) current.previous else current
        Thread.setDefaultUncaughtExceptionHandler(CrashUncaughtHandler(this, unwrappedPrevious))
    }

    private class CrashUncaughtHandler(
        val reporter: AutoBugReporter,
        val previous: Thread.UncaughtExceptionHandler?,
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, throwable: Throwable) {
            try {
                reporter.captureException(
                    throwable = throwable,
                    severity = BugReportSeverity.FATAL_CRASH,
                    title = "Fatal crash on ${thread.name}: ${throwable::class.simpleName ?: "Exception"}",
                    threadName = thread.name,
                    syncToDisk = true,
                )
            } catch (_: Throwable) {
                // Never mask the original crash inside the crash handler.
            } finally {
                previous?.uncaughtException(thread, throwable)
            }
        }
    }

    internal data class HistoricalExitRecord(
        val reason: Int,
        val status: Int = 0,
        val timestampMs: Long,
        val processName: String,
        val description: String? = null,
        val traceText: String = "",
    )

    /**
     * On Android 11+ (API 30+), inspect OS process exit history so JVM crashes, native C++
     * Filament/WebRTC SIGSEGV crashes, and ANRs from the previous launch are captured automatically.
     */
    private fun inspectPreviousProcessExitReasons() {
        val ctx = context ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        if (!autoCaptureEnabled.value) return
        try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return
            val reasons = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 5)
            val records = reasons.map { info ->
                val traceText = runCatching {
                    info.traceInputStream?.bufferedReader()?.use { it.readText().take(6_000) }.orEmpty()
                }.getOrDefault("")
                HistoricalExitRecord(
                    reason = info.reason,
                    status = info.status,
                    timestampMs = info.timestamp,
                    processName = info.processName.ifBlank { ctx.packageName },
                    description = info.description,
                    traceText = traceText,
                )
            }
            ingestHistoricalExitRecords(records)
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to inspect historical process exit reasons", t)
        }
    }

    @SuppressLint("InlinedApi")
    internal fun ingestHistoricalExitRecords(records: List<HistoricalExitRecord>) {
        if (!autoCaptureEnabled.value) return
        val lastSeenTs = prefs.bugLastExitTimestampMs
        var newestTs = lastSeenTs
        for (info in records) {
            if (info.timestampMs <= lastSeenTs) continue
            val interesting = info.reason == ApplicationExitInfo.REASON_CRASH ||
                info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE ||
                info.reason == ApplicationExitInfo.REASON_ANR ||
                info.reason == ApplicationExitInfo.REASON_LOW_MEMORY
            if (!interesting) continue
            if (info.timestampMs > newestTs) newestTs = info.timestampMs
            // If UncaughtExceptionHandler already persisted a FATAL_CRASH right around this exit, skip duplicate
            val alreadyCapturedJvmCrash = info.reason == ApplicationExitInfo.REASON_CRASH &&
                _reports.value.any {
                    it.severity == BugReportSeverity.FATAL_CRASH &&
                        kotlin.math.abs(it.timestampMs - info.timestampMs) < 15_000L
                }
            if (alreadyCapturedJvmCrash) continue
            val reasonLabel = when (info.reason) {
                ApplicationExitInfo.REASON_CRASH -> "App Crash"
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native Crash (SIG${info.status})"
                ApplicationExitInfo.REASON_ANR -> "Application Not Responding (ANR)"
                ApplicationExitInfo.REASON_LOW_MEMORY -> "Low Memory Kill (LMK)"
                else -> "Process Exit (${info.reason})"
            }
            val severity = if (info.reason == ApplicationExitInfo.REASON_CRASH) {
                BugReportSeverity.FATAL_CRASH
            } else {
                BugReportSeverity.NATIVE_OR_ANR
            }
            val report = buildReport(
                severity = severity,
                title = "$reasonLabel in ${info.processName}",
                exceptionClass = reasonLabel,
                message = info.description ?: "Process terminated by Android ($reasonLabel, status=${info.status})",
                stackTrace = info.traceText,
                threadName = "native/system",
                timestampMs = info.timestampMs,
            )
            persistAndPublish(report, syncToDisk = true)
        }
        if (newestTs > lastSeenTs) {
            prefs.bugLastExitTimestampMs = newestTs
        }
    }

    private fun buildReport(
        severity: BugReportSeverity,
        title: String,
        exceptionClass: String?,
        message: String,
        stackTrace: String,
        threadName: String,
        userNotes: String = "",
        timestampMs: Long = System.currentTimeMillis(),
    ): BugReport {
        val cleanTitle = BugReportSanitizer.sanitize(title).take(160)
        val cleanException = exceptionClass?.let { BugReportSanitizer.sanitize(it).take(160) }
        val cleanMsg = BugReportSanitizer.sanitize(message).take(1200)
        val cleanStack = BugReportSanitizer.sanitize(stackTrace).take(64_000)
        val cleanNotes = BugReportSanitizer.sanitize(userNotes).take(2000)
        val snap = runCatching { contextProvider?.invoke() }.getOrNull() ?: SessionContextSnapshot()
        val crumbs = synchronized(breadcrumbLock) { breadcrumbs.toList() }
        val materialStatuses = runCatching { MobileMaterialCompiler.records.value }.getOrDefault(emptyList())
        val fp = BugReportSanitizer.fingerprint(severity, cleanException, cleanTitle, cleanStack)

        val releaseName = Build.VERSION.RELEASE?.takeIf { it.isNotBlank() }
        val androidVer = if (releaseName != null) {
            "$releaseName (API ${Build.VERSION.SDK_INT})"
        } else if (Build.VERSION.SDK_INT > 0) {
            "API ${Build.VERSION.SDK_INT}"
        } else {
            "—"
        }
        val deviceParts = listOfNotNull(
            Build.MANUFACTURER?.takeIf { it.isNotBlank() },
            Build.MODEL?.takeIf { it.isNotBlank() },
        )
        val deviceLabel = if (deviceParts.isNotEmpty()) deviceParts.joinToString(" ") else "—"
        val abiLabel = Build.SUPPORTED_ABIS?.firstOrNull()?.takeIf { it.isNotBlank() } ?: "—"

        val rawReport = BugReport(
            timestampMs = timestampMs,
            fingerprint = fp,
            severity = severity,
            title = cleanTitle,
            exceptionClass = cleanException,
            message = cleanMsg,
            stackTrace = cleanStack,
            threadName = threadName.ifBlank { "—" },
            appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
            filamentVersion = MobileMaterialCompiler.FILAMENT_VERSION,
            androidVersion = androidVer,
            deviceModel = deviceLabel,
            abi = abiLabel,
            regionName = snap.regionName,
            connectionState = snap.connectionState,
            layoutPack = snap.layoutPack,
            palette = snap.palette,
            materialStatuses = materialStatuses,
            breadcrumbs = crumbs,
            telemetryLines = snap.telemetryLines.map { BugReportSanitizer.sanitize(it) }.take(20),
            userNotes = cleanNotes,
            status = BugReportStatus.PENDING,
            reviewed = severity == BugReportSeverity.USER_FEEDBACK,
        )
        return BugReportSanitizer.sanitizeReport(rawReport)
    }

    private fun persistAndPublish(incoming: BugReport, syncToDisk: Boolean): BugReport {
        val saved: BugReport
        synchronized(storeLock) {
            val existingList = _reports.value.toMutableList()
            val matchIdx = existingList.indexOfFirst {
                it.fingerprint == incoming.fingerprint && it.status != BugReportStatus.DISMISSED
            }
            saved = if (matchIdx >= 0 && incoming.severity != BugReportSeverity.USER_FEEDBACK) {
                val prev = existingList[matchIdx]
                prev.copy(
                    timestampMs = incoming.timestampMs,
                    occurrenceCount = prev.occurrenceCount + 1,
                    breadcrumbs = incoming.breadcrumbs,
                    materialStatuses = incoming.materialStatuses,
                    telemetryLines = incoming.telemetryLines,
                    status = BugReportStatus.PENDING,
                    reviewed = if (isCrashSeverity(incoming.severity)) false else prev.reviewed,
                ).also { existingList[matchIdx] = it }
            } else {
                existingList.add(0, incoming)
                incoming
            }

            existingList.sortByDescending { it.timestampMs }
            while (existingList.size > MAX_STORED_REPORTS) {
                val removed = existingList.removeAt(existingList.lastIndex)
                File(reportsDir, "${removed.id}.json").delete()
            }
            _reports.value = existingList
            val unacknowledgedCrash = isUnacknowledgedCrash(saved)
            val shouldSyncNow = syncToDisk || unacknowledgedCrash
            if (unacknowledgedCrash) {
                _pendingCrashPrompt.value = saved
            }
            if (shouldSyncNow) {
                writeReportFile(saved, forceSync = true)
                if (unacknowledgedCrash) {
                    prefs.setUnacknowledgedCrashIdSync(saved.id)
                }
            }
        }

        val shouldSyncNow = syncToDisk || isUnacknowledgedCrash(saved)
        if (!shouldSyncNow) {
            scope.launch {
                writeReportFile(saved, forceSync = false)
                if (autoUploadEnabled.value && isValidEndpoint(uploadEndpoint.value)) {
                    uploadSingleReport(saved, uploadEndpoint.value.trim())
                }
            }
        } else if (!syncToDisk && autoUploadEnabled.value && isValidEndpoint(uploadEndpoint.value)) {
            scope.launch {
                uploadSingleReport(saved, uploadEndpoint.value.trim())
            }
        }
        return saved
    }

    private fun writeReportFile(report: BugReport, forceSync: Boolean = false) {
        try {
            reportsDir.mkdirs()
            val clean = BugReportSanitizer.sanitizeReport(report)
            val bytes = BugReportFormatter.toJson(clean).toByteArray(Charsets.UTF_8)
            val target = File(reportsDir, "${clean.id}.json")
            val tmp = File(reportsDir, "${clean.id}.json.tmp")
            writeBytesDurably(tmp, bytes, forceSync)
            if (!tmp.renameTo(target)) {
                writeBytesDurably(target, bytes, forceSync)
                tmp.delete()
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed writing bug report ${report.id}", t)
        }
    }

    private fun writeBytesDurably(file: File, bytes: ByteArray, forceSync: Boolean) {
        FileOutputStream(file).use { fos ->
            fos.write(bytes)
            fos.flush()
            if (forceSync) {
                runCatching { fos.fd.sync() }
            }
        }
    }

    private fun loadFromDisk() {
        synchronized(storeLock) {
            val loaded = reportsDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }
                ?.mapNotNull { f -> runCatching { BugReportFormatter.fromJson(f.readText()) }.getOrNull() }
                ?.sortedByDescending { it.timestampMs }
                .orEmpty()
            _reports.value = loaded
            val pending = selectPendingCrash(loaded, preferredId = prefs.unacknowledgedCrashId)
            _pendingCrashPrompt.value = pending
            prefs.setUnacknowledgedCrashIdSync(pending?.id)
        }
    }

    private fun selectPendingCrash(reports: List<BugReport>, preferredId: String?): BugReport? {
        if (!preferredId.isNullOrBlank()) {
            reports.firstOrNull { it.id == preferredId && isUnacknowledgedCrash(it) }?.let { return it }
        }
        return reports.firstOrNull { isUnacknowledgedCrash(it) }
    }

    private fun isUnacknowledgedCrash(report: BugReport): Boolean =
        isCrashSeverity(report.severity) &&
            !report.reviewed &&
            report.status != BugReportStatus.DISMISSED &&
            report.status != BugReportStatus.SENT

    private fun isCrashSeverity(s: BugReportSeverity): Boolean =
        s == BugReportSeverity.FATAL_CRASH || s == BugReportSeverity.NATIVE_OR_ANR

    companion object {
        private const val TAG = "AutoBugReporter"
        private const val MAX_BREADCRUMBS = 60
        private const val MAX_STORED_REPORTS = 50

        fun isValidEndpoint(raw: String): Boolean {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return false
            return trimmed.startsWith("https://") ||
                trimmed.startsWith("http://127.0.0.1") ||
                trimmed.startsWith("http://localhost")
        }
    }
}
