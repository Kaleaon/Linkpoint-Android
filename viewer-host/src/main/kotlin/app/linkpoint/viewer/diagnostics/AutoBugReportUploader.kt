package app.linkpoint.viewer.diagnostics

import android.content.Context
import android.util.Log
import app.linkpoint.core.diagnostics.BugReport
import app.linkpoint.core.diagnostics.BugReportFormatter
import app.linkpoint.core.diagnostics.BugReportSanitizer
import app.linkpoint.core.diagnostics.BugReportStatus
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.viewer.diagnostics.AutoBugReporter.SingleUploadResult
import app.linkpoint.viewer.diagnostics.AutoBugReporter.UploadBatchResult
import app.linkpoint.viewer.diagnostics.AutoBugReporter.UploadOutcome
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.ConnectionSpec
import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.TimeUnit

internal fun createAutoBugReportUploadHttpClient(endpointPolicy: EndpointPolicy): OkHttpClient {
    val policyDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> = endpointPolicy.resolveAndValidate(hostname)
    }
    val peerIpInterceptor = Interceptor { chain ->
        val peerAddress = chain.connection()?.route()?.socketAddress?.address
            ?: throw EndpointBlockedException("Missing peer socket address for ${chain.request().url.host}")
        endpointPolicy.validateAddress(peerAddress, chain.request().url.host)
        chain.proceed(chain.request())
    }
    return OkHttpClient.Builder()
        .connectTimeout(AutoBugReporter.UPLOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(AutoBugReporter.UPLOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(AutoBugReporter.UPLOAD_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .dns(policyDns)
        .addNetworkInterceptor(peerIpInterceptor)
        .apply {
            if (!endpointPolicy.allowsLocal) {
                val _ = connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
            }
        }
        .build()
}

/**
 * Automatic (unsolicited) uploads only ever run on a real Android device, where [context] is
 * present and the process is not executing inside a JUnit/Gradle/Robolectric test runtime.
 * JVM unit tests construct this class with `context = null` (or mocked contexts) while default
 * prefs leave auto-upload on against the production endpoint — without this guard every
 * synthetic crash a test captures is POSTed to the production bug-report endpoint.
 */
internal fun AutoBugReporter.shouldAutoUpload(): Boolean = (context != null || reportUploader != null) &&
    (reportUploader != null || !AutoBugReporter.isRunningInTestEnvironment()) &&
    autoUploadEnabled.value &&
    AutoBugReporter.isValidEndpoint(uploadEndpoint.value, endpointPolicy) &&
    appKey.isNotBlank()

/**
 * Blocks real outbound HTTP uploads to non-loopback endpoints when running in a unit/test
 * environment or without an Android [context], unless a test-injected [reportUploader] handles
 * the upload in-memory. Local loopback (`127.0.0.1` / `localhost`) endpoints remain allowed so
 * unit tests can verify HTTP serialization, headers, and retries against a local test server.
 */
internal fun AutoBugReporter.isRemoteUploadBlockedImpl(endpoint: String): Boolean {
    if (reportUploader != null) return false
    if (bypassTestEnvironmentUploadGuard) return false
    if (AutoBugReporter.isLoopbackEndpoint(endpoint)) return false
    return context == null || AutoBugReporter.isRunningInTestEnvironment()
}

internal fun AutoBugReporter.uploadPendingReportsAsyncImpl(reason: String = "manual") {
    val endpoint = uploadEndpoint.value.trim()
    if (!AutoBugReporter.isValidEndpoint(endpoint, endpointPolicy) || appKey.isBlank()) return
    if (isRemoteUploadBlocked(endpoint)) return
    if (authRejectedDuringSession && reason != "manual") return
    scope.launch {
        flushPendingInternal(isManual = false)
    }
}

/**
 * Records a lightweight marker file indicating a pre-UI startup crash was persisted with
 * `syncToDisk = true` (issue #577). Only when this marker exists will the next launch run
 * [flushPendingReportsBlocking] synchronously on the main thread. Never throws.
 */
internal fun AutoBugReporter.markPreUiCrashImpl() {
    try {
        val _ = reportsDir.mkdirs()
        writeBytesDurably(preUiCrashMarker, byteArrayOf(1), forceSync = true)
    } catch (t: Throwable) {
        Log.w(AutoBugReporter.TAG, "Failed writing pre-UI crash marker", t)
    }
}

internal fun AutoBugReporter.clearPreUiCrashMarker() {
    try {
        if (preUiCrashMarker.exists()) {
            val _ = preUiCrashMarker.delete()
        }
    } catch (t: Throwable) {
        Log.w(AutoBugReporter.TAG, "Failed clearing pre-UI crash marker", t)
    }
}

/**
 * Startup flush that cannot lose the race against a repeat pre-UI death
 * (issue #577): gated strictly on [PRE_UI_CRASH_MARKER_NAME] so normal cold
 * starts perform zero synchronous disk scans, IPC, or thread joins. When the
 * marker is present, loads persisted reports and previous-exit records once,
 * then — only when something is actually pending — waits a bounded time
 * ([AutoBugReporter.STARTUP_FLUSH_TIMEOUT_MS]) for the upload before the caller proceeds into
 * heavy native/host init. Never throws.
 */
internal fun AutoBugReporter.flushPendingReportsBlockingImpl(timeoutMs: Long = AutoBugReporter.STARTUP_FLUSH_TIMEOUT_MS) {
    try {
        if (!preUiCrashMarker.exists()) return
        ensureLoadedFromDisk()
        loadPreviousRunContextIfNeeded()
        inspectPreviousProcessExitReasons()
        if (!shouldAutoUpload()) {
            clearPreUiCrashMarker()
            return
        }
        val currentVersion = currentAppVersionLabel()
        val hasPending = _reports.value.any { r ->
            r.status == BugReportStatus.PENDING ||
                (r.status == BugReportStatus.FAILED && r.uploadRejectedAppVersion != currentVersion)
        }
        if (!hasPending) {
            clearPreUiCrashMarker()
            return
        }
        // Blocking socket IO ignores coroutine cancellation, so bound the
        // wait with a daemon thread join instead: on timeout the upload
        // keeps running in the background and startup proceeds.
        val flushThread = Thread {
            runBlocking { flushPendingInternal(isManual = false) }
        }.apply {
            isDaemon = true
            name = "bug-report-startup-flush"
        }
        startupFlushThreadJoinCount.incrementAndGet()
        flushThread.start()
        flushThread.join(timeoutMs)
        if (flushThread.isAlive) {
            Log.w(AutoBugReporter.TAG, "Startup bug-report flush still running after ${timeoutMs}ms; continuing startup")
        }
    } catch (t: Throwable) {
        Log.w(AutoBugReporter.TAG, "Startup bug-report flush failed; reports remain queued", t)
    }
}

/**
 * Uploads all pending/retriable sanitized reports as Schema v1 JSON with `Authorization: Bearer`
 * to the configured collector endpoint, updating [uploadingReports] and [lastUploadSummary].
 */
internal suspend fun AutoBugReporter.uploadPendingReportsNowImpl(): UploadBatchResult = flushPendingInternal(isManual = true)

/** Localized upload summary; English fallback keeps context-free unit tests stable. */
internal fun AutoBugReporter.uploadMessage(resId: Int, fallback: String, vararg args: Any): String = context?.getString(resId, *args) ?: fallback

/** Quantity-aware variant of [uploadMessage] for `<plurals>` upload summaries. */
internal fun AutoBugReporter.uploadQuantityMessage(resId: Int, quantity: Int, fallback: String, vararg args: Any): String = context?.resources?.getQuantityString(resId, quantity, *args) ?: fallback

/** Localized save-result message; English fallback keeps context-free unit tests stable. */
internal fun AutoBugReporter.saveMessage(ctx: Context?, resId: Int, fallback: String, vararg args: Any): String = (ctx ?: context)?.getString(resId, *args) ?: fallback

/** Quantity-aware variant of [saveMessage] for `<plurals>` save-result messages. */
internal fun AutoBugReporter.saveQuantityMessage(ctx: Context?, resId: Int, quantity: Int, fallback: String, vararg args: Any): String = (ctx ?: context)?.resources?.getQuantityString(resId, quantity, *args) ?: fallback

internal suspend fun AutoBugReporter.flushPendingInternal(isManual: Boolean): UploadBatchResult = withContext(ioDispatcher) {
    uploadMutex.withLock {
        val endpoint = uploadEndpoint.value.trim()
        if (!AutoBugReporter.isValidEndpoint(endpoint, endpointPolicy)) {
            _lastUploadSummary.value =
                uploadMessage(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_CONFIGURE_ENDPOINT),
                    "Configure a valid HTTPS reporting endpoint first.",
                )
            return@withLock UploadBatchResult(attempted = 0, sent = 0, failed = 0)
        }
        if (appKey.isBlank()) {
            _lastUploadSummary.value =
                uploadMessage(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_INGEST_KEY_MISSING_MANY),
                    "Ingest key not configured; reports remain safely queued on device.",
                )
            return@withLock UploadBatchResult(attempted = 0, sent = 0, failed = 0)
        }
        if (isRemoteUploadBlocked(endpoint)) {
            _lastUploadSummary.value =
                uploadMessage(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_TEST_BLOCKED),
                    AutoBugReporter.TEST_UPLOAD_BLOCKED_MESSAGE,
                )
            return@withLock UploadBatchResult(attempted = 0, sent = 0, failed = 0)
        }
        if (!isManual && authRejectedDuringSession) {
            return@withLock UploadBatchResult(attempted = 0, sent = 0, failed = 0)
        }
        if (!isManual && !networkOnlineProvider() && !AutoBugReporter.isLoopbackEndpoint(endpoint)) {
            _lastUploadSummary.value =
                uploadMessage(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_OFFLINE_QUEUED),
                    "Offline — pending bug reports queued until connectivity returns.",
                )
            return@withLock UploadBatchResult(attempted = 0, sent = 0, failed = 0)
        }
        ensureLoadedFromDisk()
        val currentVersion = currentAppVersionLabel()
        val pending =
            _reports.value.filter { r ->
                r.status == BugReportStatus.PENDING ||
                    (r.status == BugReportStatus.FAILED && r.uploadRejectedAppVersion != currentVersion)
            }
        if (pending.isEmpty()) {
            clearPreUiCrashMarker()
            _lastUploadSummary.value =
                uploadMessage(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_ALL_SENT),
                    "All captured reports have already been sent.",
                )
            return@withLock UploadBatchResult(attempted = 0, sent = 0, failed = 0)
        }
        _uploadingReports.value = true
        var sent = 0
        var failed = 0
        var haltedOnAuth = false
        try {
            for (index in pending.indices) {
                val report = pending[index]
                when (uploadSingleReport(report, endpoint)) {
                    UploadOutcome.Sent -> {
                        sent++
                        authRejectedDuringSession = false
                    }

                    UploadOutcome.AuthRejected -> {
                        authRejectedDuringSession = true
                        haltedOnAuth = true
                        failed += (pending.size - index)
                        break
                    }

                    UploadOutcome.DroppedTooLarge,
                    UploadOutcome.SecretRejected,
                    is UploadOutcome.TransientFailure,
                    -> {
                        failed++
                    }
                }
            }
            if (failed == 0) {
                clearPreUiCrashMarker()
            }
            val summary =
                when {
                    haltedOnAuth ->
                        uploadMessage(
                            ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_AUTH_REJECTED_MANY),
                            "Bug reporting key rejected (HTTP 401); reports remain queued.",
                        )

                    failed == 0 ->
                        uploadQuantityMessage(
                            ViewerHostBridge.pluralRes(ViewerHostPluralKey.SHELL_BUG_REPORT_UPLOAD_SENT_MANY),
                            sent,
                            "Sent $sent bug report(s) to reporting endpoint.",
                            sent,
                        )

                    sent == 0 ->
                        uploadQuantityMessage(
                            ViewerHostBridge.pluralRes(ViewerHostPluralKey.SHELL_BUG_REPORT_UPLOAD_FAILED_MANY),
                            failed,
                            "Failed to send $failed bug report(s); queued to retry.",
                            failed,
                        )

                    else ->
                        uploadQuantityMessage(
                            ViewerHostBridge.pluralRes(ViewerHostPluralKey.SHELL_BUG_REPORT_UPLOAD_SENT_SOME_QUEUED),
                            sent,
                            "Sent $sent report(s); $failed remain queued.",
                            sent,
                            failed,
                        )
                }
            _lastUploadSummary.value = summary
            Log.i(AutoBugReporter.TAG, summary)
            return@withLock UploadBatchResult(attempted = pending.size, sent = sent, failed = failed)
        } finally {
            _uploadingReports.value = false
        }
    }
}

/**
 * Explicitly sends a single captured bug report (of any severity or status, including reports
 * already opened on GitHub) to the configured reporting endpoint on [Dispatchers.IO].
 */
internal suspend fun AutoBugReporter.uploadReportByIdNowImpl(reportId: String): SingleUploadResult = withContext(ioDispatcher) {
    uploadMutex.withLock {
        val endpoint = uploadEndpoint.value.trim()
        if (!AutoBugReporter.isValidEndpoint(endpoint, endpointPolicy)) {
            val msg =
                uploadMessage(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_CONFIGURE_ENDPOINT),
                    "Configure a valid HTTPS reporting endpoint first.",
                )
            _lastUploadSummary.value = msg
            return@withLock SingleUploadResult(uploaded = false, message = msg)
        }
        if (appKey.isBlank()) {
            val msg =
                uploadMessage(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_INGEST_KEY_MISSING_ONE),
                    "Endpoint ingest key not configured; report remains queued on device.",
                )
            _lastUploadSummary.value = msg
            return@withLock SingleUploadResult(uploaded = false, message = msg)
        }
        if (isRemoteUploadBlocked(endpoint)) {
            val msg =
                uploadMessage(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_TEST_BLOCKED),
                    AutoBugReporter.TEST_UPLOAD_BLOCKED_MESSAGE,
                )
            _lastUploadSummary.value = msg
            return@withLock SingleUploadResult(uploaded = false, message = msg)
        }
        ensureLoadedFromDisk()
        val report = _reports.value.firstOrNull { it.id == reportId }
        if (report == null) {
            val msg =
                uploadMessage(
                    ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_REPORT_UNAVAILABLE),
                    "Bug report is no longer available on device.",
                )
            _lastUploadSummary.value = msg
            return@withLock SingleUploadResult(uploaded = false, message = msg)
        }
        _uploadingReports.value = true
        try {
            when (val outcome = uploadSingleReport(report, endpoint)) {
                UploadOutcome.Sent -> {
                    authRejectedDuringSession = false
                    val msg =
                        uploadMessage(
                            ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_SENT_ONE),
                            "Sent report ${report.fingerprint} to reporting endpoint.",
                            report.fingerprint,
                        )
                    _lastUploadSummary.value = msg
                    SingleUploadResult(uploaded = true, message = msg)
                }

                UploadOutcome.AuthRejected -> {
                    authRejectedDuringSession = true
                    val msg =
                        uploadMessage(
                            ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_AUTH_REJECTED_ONE),
                            "Bug reporting key rejected (HTTP 401); report remains queued.",
                        )
                    _lastUploadSummary.value = msg
                    SingleUploadResult(uploaded = false, message = msg)
                }

                UploadOutcome.SecretRejected -> {
                    val msg =
                        uploadMessage(
                            ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_SECRET_REJECTED),
                            "Server rejected report ${report.fingerprint} (HTTP 422 secret check); " +
                                "will not retry as-is.",
                            report.fingerprint,
                        )
                    _lastUploadSummary.value = msg
                    SingleUploadResult(uploaded = false, message = msg)
                }

                UploadOutcome.DroppedTooLarge -> {
                    val msg =
                        uploadMessage(
                            ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_DROPPED_OVERSIZED),
                            "Dropped oversized report ${report.fingerprint} (HTTP 413 after truncation).",
                            report.fingerprint,
                        )
                    _lastUploadSummary.value = msg
                    SingleUploadResult(uploaded = false, message = msg)
                }

                is UploadOutcome.TransientFailure -> {
                    val msg =
                        uploadMessage(
                            ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_FAILED_ONE),
                            "Upload failed for report ${report.fingerprint} (${outcome.error}).",
                            report.fingerprint,
                            outcome.error,
                        )
                    _lastUploadSummary.value = msg
                    SingleUploadResult(uploaded = false, message = msg)
                }
            }
        } finally {
            _uploadingReports.value = false
        }
    }
}

internal fun AutoBugReporter.uploadReportNowImpl(reportId: String) {
    scope.launch {
        uploadReportByIdNow(reportId)
    }
}

internal suspend fun AutoBugReporter.uploadSingleReport(
    report: BugReport,
    endpoint: String,
): UploadOutcome {
    if (!AutoBugReporter.isValidEndpoint(endpoint, endpointPolicy)) {
        val err = "Blocked disallowed reporting endpoint under active endpoint policy"
        updateReportStatus(report.id, BugReportStatus.FAILED, err, rejectedAppVersion = null)
        return UploadOutcome.TransientFailure(err)
    }
    if (isRemoteUploadBlocked(endpoint)) {
        return UploadOutcome.TransientFailure(
            uploadMessage(
                ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_UPLOAD_TEST_BLOCKED),
                AutoBugReporter.TEST_UPLOAD_BLOCKED_MESSAGE,
            ),
        )
    }
    val clean = BugReportSanitizer.sanitizeReport(report)
    var maxPayloadBytes = BugReportFormatter.MAX_ENDPOINT_PAYLOAD_BYTES
    var payload =
        BugReportFormatter
            .toEndpointV1Json(
                report = clean,
                maxBytes = maxPayloadBytes,
            ).toByteArray(Charsets.UTF_8)
    val headers =
        buildMap {
            put("Content-Type", "application/json; charset=utf-8")
            if (AutoBugReporter.isDefaultEndpoint(endpoint) && appKey.isNotBlank()) {
                put("Authorization", "Bearer $appKey")
            }
            put("User-Agent", "Linkpoint-Android/${appVersion.versionName}")
            put("X-Linkpoint-Fingerprint", clean.fingerprint)
            put("X-Linkpoint-Severity", clean.severity.name)
        }
    var lastError: String? = null
    var retried413 = false
    var attempt = 0
    while (attempt < 2) {
        attempt++
        try {
            val code =
                if (reportUploader != null) {
                    reportUploader.invoke(endpoint, payload, headers)
                } else {
                    val requestBuilder =
                        Request.Builder()
                            .url(endpoint)
                            .post(payload.toRequestBody(AutoBugReporter.JSON_MEDIA_TYPE))
                    for ((headerName, headerValue) in headers) {
                        val _ = requestBuilder.header(headerName, headerValue)
                    }
                    uploadHttpClient.newCall(requestBuilder.build()).execute().use { response ->
                        response.code
                    }
                }
            if (code in 200..299) {
                Log.i(AutoBugReporter.TAG, "Uploaded bug report ${clean.fingerprint} (${clean.severity.name}) -> HTTP $code")
                updateReportStatus(clean.id, BugReportStatus.SENT, null, rejectedAppVersion = null)
                return UploadOutcome.Sent
            }
            lastError = "HTTP $code"
            Log.w(AutoBugReporter.TAG, "Bug report upload ${clean.fingerprint} attempt $attempt returned $lastError")
            when {
                code == 401 -> {
                    // Config/key error: keep queued in PENDING/current status and stop retrying in a loop.
                    val keepStatus =
                        if (clean.status ==
                            BugReportStatus.SENT
                        ) {
                            BugReportStatus.PENDING
                        } else {
                            clean.status
                        }
                    updateReportStatus(
                        clean.id,
                        keepStatus,
                        "HTTP 401 (bad/missing app key)",
                        rejectedAppVersion = null,
                    )
                    return UploadOutcome.AuthRejected
                }

                code == 413 -> {
                    if (!retried413) {
                        retried413 = true
                        maxPayloadBytes = BugReportFormatter.RETRY_413_PAYLOAD_BYTES
                        payload =
                            BugReportFormatter
                                .toEndpointV1Json(
                                    report = clean,
                                    maxBytes = maxPayloadBytes,
                                    maxLogTailLines = 15,
                                ).toByteArray(Charsets.UTF_8)
                        attempt = 0 // allow the truncated retry attempt
                        delay(150L)
                        continue
                    }
                    Log.w(AutoBugReporter.TAG, "Dropping report ${clean.fingerprint} after second HTTP 413")
                    updateReportStatus(
                        clean.id,
                        BugReportStatus.DISMISSED,
                        "HTTP 413 (exceeded 256 KB after truncation)",
                        rejectedAppVersion = null,
                    )
                    return UploadOutcome.DroppedTooLarge
                }

                code == 422 -> {
                    Log.w(
                        AutoBugReporter.TAG,
                        "Server rejected report ${clean.fingerprint} with HTTP 422 (secret pattern); " +
                            "will not retry as-is",
                    )
                    updateReportStatus(
                        clean.id,
                        BugReportStatus.FAILED,
                        "HTTP 422 (secret pattern detected; fix redactor before resend)",
                        rejectedAppVersion = currentAppVersionLabel(),
                    )
                    return UploadOutcome.SecretRejected
                }

                code >= 500 || code == 429 -> {
                    if (attempt >= 2) break
                }

                else -> {
                    break
                }
            }
        } catch (e: EndpointBlockedException) {
            val err = BugReportSanitizer.sanitize(e.message ?: "Blocked non-public reporting endpoint").take(160)
            Log.w(AutoBugReporter.TAG, "Bug report upload ${clean.fingerprint} blocked by endpoint policy: $err")
            updateReportStatus(clean.id, BugReportStatus.FAILED, err, rejectedAppVersion = null)
            return UploadOutcome.TransientFailure(err)
        } catch (t: Throwable) {
            lastError = BugReportSanitizer.sanitize(t.message ?: t::class.simpleName ?: "Upload error").take(160)
            Log.w(AutoBugReporter.TAG, "Bug report upload ${clean.fingerprint} attempt $attempt failed: $lastError")
            if (attempt >= 2) break
        }
        delay(300L)
    }
    val err = lastError ?: "Upload failed"
    updateReportStatus(clean.id, BugReportStatus.FAILED, err, rejectedAppVersion = null)
    return UploadOutcome.TransientFailure(err)
}

internal fun AutoBugReporter.updateReportStatus(
    reportId: String,
    status: BugReportStatus,
    error: String?,
    rejectedAppVersion: String? = null,
) {
    val toPersist = ArrayList<BugReport>()
    synchronized(storeLock) {
        val updated =
            _reports.value.map { r ->
                if (r.id == reportId) {
                    r
                        .copy(
                            status = status,
                            lastUploadedAtMs =
                            if (status ==
                                BugReportStatus.SENT
                            ) {
                                System.currentTimeMillis()
                            } else {
                                r.lastUploadedAtMs
                            },
                            lastUploadError = error,
                            uploadRejectedAppVersion = rejectedAppVersion,
                            reviewed =
                            if (status == BugReportStatus.SENT ||
                                status == BugReportStatus.DISMISSED
                            ) {
                                true
                            } else {
                                r.reviewed
                            },
                        ).also { toPersist += it }
                } else {
                    r
                }
            }
        _reports.value = updated
        if (_pendingCrashPrompt.value?.id == reportId && status == BugReportStatus.SENT) {
            val nextPending = selectPendingCrash(updated, preferredId = null)
            publishPendingCrashPromptLocked(nextPending)
            prefs.setUnacknowledgedCrashId(nextPending?.id)
        }
    }
    if (toPersist.isNotEmpty()) {
        enqueueDiskWork {
            toPersist.forEach { writeReportFile(it, forceSync = false) }
        }
    }
}

internal fun isValidEndpointImpl(
    raw: String,
    endpointPolicy: EndpointPolicy = EndpointPolicy.PUBLIC_ONLY,
): Boolean {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return false
    val uri = runCatching { EndpointPolicy.parseHttpUri(trimmed) }.getOrNull() ?: return false
    val scheme = uri.scheme?.lowercase() ?: return false
    val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return false
    val schemeAllowed = when (scheme) {
        "https" -> host.contains('.') || host.startsWith("[") || (endpointPolicy.allowsLocal && EndpointPolicy.isLoopbackHost(host))
        "http" -> endpointPolicy.allowsLocal && EndpointPolicy.isLoopbackHost(host)
        else -> false
    }
    if (!schemeAllowed) return false
    return runCatching { endpointPolicy.validateHostLiteral(host) }.isSuccess
}

private data class NormalizedEndpoint(
    val scheme: String,
    val host: String,
    val port: Int,
    val path: String,
    val query: String?,
)

private fun normalizeEndpointUri(raw: String): NormalizedEndpoint? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return null
    val uri = runCatching { URI(trimmed).normalize() }.getOrNull() ?: return null
    if (uri.userInfo != null) return null
    val scheme = uri.scheme?.lowercase() ?: return null
    val host = uri.host?.lowercase()?.takeIf { it.isNotBlank() } ?: return null
    val port =
        when {
            uri.port != -1 -> uri.port
            scheme == "https" -> 443
            scheme == "http" -> 80
            else -> return null
        }
    val path =
        (uri.rawPath ?: "").ifEmpty { "/" }.let {
            if (it.length > 1) it.trimEnd('/') else it
        }
    return NormalizedEndpoint(
        scheme = scheme,
        host = host,
        port = port,
        path = path,
        query = uri.rawQuery,
    )
}

internal fun isDefaultEndpointImpl(raw: String): Boolean {
    val target = normalizeEndpointUri(raw) ?: return false
    val defaultTarget = normalizeEndpointUri(AutoBugReporter.DEFAULT_ENDPOINT) ?: return false
    return target == defaultTarget
}

internal fun isLoopbackEndpointImpl(raw: String): Boolean {
    val host = runCatching { URI(raw.trim()).host?.lowercase() }.getOrNull() ?: return false
    return EndpointPolicy.isLoopbackHost(host)
}
