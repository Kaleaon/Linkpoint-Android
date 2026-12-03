package app.linkpoint.core.diagnostics

import java.net.URLEncoder
import java.security.MessageDigest
import java.time.Instant
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class BugReportSeverity(val label: String) {
    FATAL_CRASH("Fatal Crash"),
    NATIVE_OR_ANR("Native / ANR"),
    RENDERER_ERROR("Renderer / Shader"),
    NETWORK_ERROR("Network / Grid"),
    NON_FATAL_ERROR("Non-Fatal Error"),
    USER_FEEDBACK("User Report"),
}

@Serializable
enum class BugReportStatus(val label: String) {
    PENDING("Pending"),
    SENT("Sent"),
    FAILED("Send Failed"),
    DISMISSED("Dismissed"),
}

@Serializable
data class BugBreadcrumb(
    val timestampMs: Long,
    val category: String,
    val message: String,
)

@Serializable
data class MaterialCompileRecord(
    val name: String,
    val source: String,
    val sizeBytes: Int,
    val compileMs: Long,
    val error: String? = null,
)

@Serializable
data class BugReport(
    val id: String = UUID.randomUUID().toString(),
    val timestampMs: Long = System.currentTimeMillis(),
    val fingerprint: String,
    val occurrenceCount: Int = 1,
    val severity: BugReportSeverity,
    val title: String,
    val exceptionClass: String? = null,
    val message: String,
    val stackTrace: String = "",
    val threadName: String = "",
    val appVersion: String = "",
    val filamentVersion: String = "1.81.0",
    val androidVersion: String = "",
    val deviceModel: String = "",
    val abi: String = "",
    val regionName: String = "—",
    val connectionState: String = "—",
    val layoutPack: String = "—",
    val palette: String = "—",
    val materialStatuses: List<MaterialCompileRecord> = emptyList(),
    val breadcrumbs: List<BugBreadcrumb> = emptyList(),
    val telemetryLines: List<String> = emptyList(),
    val userNotes: String = "",
    val status: BugReportStatus = BugReportStatus.PENDING,
    val lastUploadError: String? = null,
    val reviewed: Boolean = false,
)

/**
 * Redacts credentials, tokens, MFA hashes, session IDs, Second Life / OpenSim capability URLs,
 * session cookies, email addresses, and sensitive key-value pairs before any bug report is
 * written to disk, displayed, shared, or uploaded.
 */
object BugReportSanitizer {
    private const val SECRET_KEYS =
        """[A-Za-z0-9_.\-]*(?:password|passwd|pwd|passphrase|token|secret|api_?key|session_?id|circuit_?code|seed_?capability|cap_?url|mfa_?hash)|pass|authorization|bearer|cookie|set-cookie|id0"""

    /** Second Life & OpenSimulator capability URLs (`/cap/<token>`, `/caps/<token>`, `/CAPS/<token>`). */
    private val capabilityUrlRegex = Regex(
        pattern = """(?i)https?://[^\s"'<>)\],;]+/(?:caps|cap)(?:/[^\s"'<>)\],;]*)?(?=[?#\s"'<>)\],;]|$)""",
    )

    /** Sensitive URL query parameters (`?token=...`, `&session_id=...`, `&password=...`, etc.). */
    private val urlQuerySecretRegex = Regex(
        pattern = """(?i)([?&](?:$SECRET_KEYS)=)(?!\[REDACTED)[^&\s"'<>)\],;]+""",
    )

    /** XML-RPC / LLSD secret elements (`<name>passwd</name><value><string>...</string></value>` or `<key>session_id</key><uuid>...</uuid>`). */
    private val xmlLlsdSecretRegex = Regex(
        pattern = """(?is)(<(?:name|key)>\s*(?:$SECRET_KEYS)\s*</(?:name|key)>\s*(?:<value>\s*)?<(?:string|uuid|uri|binary)>)(?!\[REDACTED)[^<]*(</(?:string|uuid|uri|binary)>)""",
    )

    /** Unquoted or JSON/quoted key-value secret assignments (`password=foo`, `"sessionId": "bar"`). */
    private val secretParamRegex = Regex(
        pattern = """(?i)(?:(["'])($SECRET_KEYS)\1|\b($SECRET_KEYS)\b)\s*[:=]\s*(?!\[REDACTED|"\[REDACTED|'\[REDACTED)("[^"]*"|'[^']*'|[^\s,;&}<>)\]]+)""",
    )
    private val bearerBasicRegex = Regex("""(?i)\b(Bearer|Basic)\s+(?!\[REDACTED)[A-Za-z0-9._\-+/=]{6,}""")
    private val emailRegex = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")
    private val urlCredsRegex = Regex("""(https?://)(?!\[REDACTED\]:)([^:@/\s]+):([^@/\s]+)@""")
    private val ipv4Regex = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")

    fun sanitize(text: String): String {
        if (text.isEmpty()) return text
        var out = text
        out = urlCredsRegex.replace(out, "$1[REDACTED]:[REDACTED]@")
        out = capabilityUrlRegex.replace(out, "[REDACTED_CAP_URL]")
        out = urlQuerySecretRegex.replace(out, "$1[REDACTED]")
        out = xmlLlsdSecretRegex.replace(out, "$1[REDACTED]$2")
        out = secretParamRegex.replace(out) { m ->
            val quote = m.groupValues[1]
            val keyName = m.groupValues[2].ifEmpty { m.groupValues[3] }.ifEmpty { "secret" }
            if (quote.isNotEmpty()) {
                "$quote$keyName$quote: \"[REDACTED]\""
            } else {
                "$keyName=[REDACTED]"
            }
        }
        out = bearerBasicRegex.replace(out) { m -> "${m.groupValues[1]} [REDACTED]" }
        out = emailRegex.replace(out, "[REDACTED_EMAIL]")
        out = ipv4Regex.replace(out) { m ->
            val ip = m.value
            if (ip == "127.0.0.1" || ip == "0.0.0.0" || ip.startsWith("2.0.0.")) ip else "[REDACTED_IP]"
        }
        return out
    }

    /** Sanitize every string and diagnostic collection field of [report]. */
    fun sanitizeReport(report: BugReport): BugReport = report.copy(
        title = sanitize(report.title).take(160),
        exceptionClass = report.exceptionClass?.let { sanitize(it).take(160) },
        message = sanitize(report.message).take(1_200),
        stackTrace = sanitize(report.stackTrace).take(64_000),
        threadName = sanitize(report.threadName).take(120),
        appVersion = sanitize(report.appVersion).take(80),
        filamentVersion = sanitize(report.filamentVersion).take(40),
        androidVersion = sanitize(report.androidVersion).take(80),
        deviceModel = sanitize(report.deviceModel).take(120),
        abi = sanitize(report.abi).take(60),
        regionName = sanitize(report.regionName).take(120),
        connectionState = sanitize(report.connectionState).take(60),
        layoutPack = sanitize(report.layoutPack).take(60),
        palette = sanitize(report.palette).take(60),
        materialStatuses = report.materialStatuses.map { m ->
            m.copy(
                name = sanitize(m.name).take(80),
                source = sanitize(m.source).take(80),
                error = m.error?.let { sanitize(it).take(240) },
            )
        },
        breadcrumbs = report.breadcrumbs.map { b ->
            b.copy(
                category = sanitize(b.category).take(40),
                message = sanitize(b.message).take(240),
            )
        },
        telemetryLines = report.telemetryLines.map { sanitize(it).take(240) },
        userNotes = sanitize(report.userNotes).take(2_000),
        lastUploadError = report.lastUploadError?.let { sanitize(it).take(240) },
    )

    /** Compute a stable deduplication fingerprint from severity, exception class, and top app frames. */
    fun fingerprint(
        severity: BugReportSeverity,
        exceptionClass: String?,
        title: String,
        stackTrace: String,
    ): String {
        val topFrames = stackTrace
            .lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("at ") }
            .take(5)
            .joinToString("|")
        val seed = buildString {
            append(severity.name).append('|')
            append(exceptionClass ?: title.take(80)).append('|')
            if (topFrames.isNotEmpty()) append(topFrames) else append(title.take(120))
        }
        val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray(Charsets.UTF_8))
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }
}

object BugReportFormatter {
    val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun toJson(report: BugReport): String = json.encodeToString(BugReportSanitizer.sanitizeReport(report))

    fun fromJson(raw: String): BugReport? =
        runCatching { BugReportSanitizer.sanitizeReport(json.decodeFromString<BugReport>(raw)) }.getOrNull()

    fun toMarkdown(report: BugReport): String {
        val clean = BugReportSanitizer.sanitizeReport(report)
        return buildString {
            appendLine("# Linkpoint Bug Report")
            appendLine()
            appendLine("- **ID:** `${clean.id}` (fingerprint `${clean.fingerprint}`, occurrences: ${clean.occurrenceCount})")
            appendLine("- **Severity:** ${clean.severity.label}")
            appendLine("- **Timestamp:** ${Instant.ofEpochMilli(clean.timestampMs)}")
            appendLine("- **Title:** ${clean.title}")
            if (!clean.exceptionClass.isNullOrBlank()) {
                appendLine("- **Exception:** `${clean.exceptionClass}` on thread `${clean.threadName.ifBlank { "unknown" }}`")
            }
            appendLine("- **App:** ${clean.appVersion.ifBlank { "—" }} (Filament ${clean.filamentVersion})")
            appendLine("- **Device:** ${clean.deviceModel.ifBlank { "—" }} · Android ${clean.androidVersion.ifBlank { "—" }} · ABI `${clean.abi.ifBlank { "—" }}`")
            appendLine("- **Session:** ${clean.connectionState} · Region `${clean.regionName}` · Theme `${clean.layoutPack}` / `${clean.palette}`")
            if (clean.userNotes.isNotBlank()) {
                appendLine()
                appendLine("## User Notes")
                appendLine(clean.userNotes)
            }
            appendLine()
            appendLine("## Message")
            appendLine(clean.message)
            if (clean.stackTrace.isNotBlank()) {
                appendLine()
                appendLine("## Stack Trace")
                appendLine("```")
                appendLine(clean.stackTrace.take(64_000))
                appendLine("```")
            }
            if (clean.materialStatuses.isNotEmpty()) {
                appendLine()
                appendLine("## Mobile Filament Materials (.filamat)")
                for (m in clean.materialStatuses) {
                    val errSuffix = m.error?.let { " — ERROR: $it" } ?: ""
                    appendLine("- `${m.name}`: ${m.source} (${m.sizeBytes} bytes, ${m.compileMs} ms)$errSuffix")
                }
            }
            if (clean.breadcrumbs.isNotEmpty()) {
                appendLine()
                appendLine("## Breadcrumbs (last ${clean.breadcrumbs.size})")
                for (b in clean.breadcrumbs.takeLast(25)) {
                    appendLine("- `${Instant.ofEpochMilli(b.timestampMs)}` [${b.category}] ${b.message}")
                }
            }
            if (clean.telemetryLines.isNotEmpty()) {
                appendLine()
                appendLine("## Telemetry")
                for (t in clean.telemetryLines.take(20)) {
                    appendLine("- $t")
                }
            }
        }
    }

    const val GITHUB_ISSUES_NEW_URL = "https://github.com/Kaleaon/Linkpoint-Android/issues/new"

    fun toGitHubIssueTitle(report: BugReport): String {
        val clean = BugReportSanitizer.sanitizeReport(report)
        return "[${clean.severity.label}] ${clean.title}".take(160)
    }

    /**
     * Builds a sanitized Markdown body sized to fit safely inside a GitHub `/issues/new` query string
     * while preserving stack trace frames, device metadata, shaders, and recent breadcrumbs.
     */
    fun toGitHubIssueBody(report: BugReport, maxChars: Int = 3600): String {
        val clean = BugReportSanitizer.sanitizeReport(report)
        val full = buildString {
            appendLine("## Crash / Bug Summary")
            appendLine("- **Severity:** ${clean.severity.label}")
            appendLine("- **Fingerprint:** `${clean.fingerprint}` (occurrences: ${clean.occurrenceCount})")
            appendLine("- **Timestamp:** ${Instant.ofEpochMilli(clean.timestampMs)}")
            if (!clean.exceptionClass.isNullOrBlank()) {
                appendLine("- **Exception:** `${clean.exceptionClass}` on thread `${clean.threadName.ifBlank { "unknown" }}`")
            }
            appendLine("- **App:** ${clean.appVersion.ifBlank { "—" }} (Filament ${clean.filamentVersion})")
            appendLine("- **Device:** ${clean.deviceModel.ifBlank { "—" }} · Android ${clean.androidVersion.ifBlank { "—" }} · ABI `${clean.abi.ifBlank { "—" }}`")
            appendLine("- **Session:** ${clean.connectionState} · Region `${clean.regionName}` · Theme `${clean.layoutPack}` / `${clean.palette}`")
            if (clean.userNotes.isNotBlank()) {
                appendLine()
                appendLine("## What Happened / Steps to Reproduce")
                appendLine(clean.userNotes.take(600))
            }
            appendLine()
            appendLine("## Error Message")
            appendLine(clean.message.take(600))
            if (clean.stackTrace.isNotBlank()) {
                appendLine()
                appendLine("## Sanitized Stack Trace")
                appendLine("```")
                appendLine(clean.stackTrace.take(1500))
                appendLine("```")
            }
            if (clean.breadcrumbs.isNotEmpty()) {
                appendLine()
                appendLine("## Recent Breadcrumbs")
                for (b in clean.breadcrumbs.takeLast(8)) {
                    appendLine("- `${Instant.ofEpochMilli(b.timestampMs)}` [${b.category}] ${b.message}")
                }
            }
            appendLine()
            appendLine("_Full sanitized Markdown report has also been copied to the device clipboard._")
        }
        return if (full.length <= maxChars) full else full.take(maxChars - 32) + "\n```\n_(truncated for URL)_\n"
    }

    fun toGitHubIssueUrl(
        report: BugReport,
        baseUrl: String = GITHUB_ISSUES_NEW_URL,
    ): String {
        fun enc(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())
        val labels = if (
            report.severity == BugReportSeverity.FATAL_CRASH ||
            report.severity == BugReportSeverity.NATIVE_OR_ANR
        ) {
            "bug,crash-report"
        } else {
            "bug"
        }
        val title = enc(toGitHubIssueTitle(report))
        val body = enc(toGitHubIssueBody(report))
        val encodedLabels = enc(labels)
        return "$baseUrl?title=$title&labels=$encodedLabels&body=$body"
    }
}

data class GitHubIssuePayload(
    val issueUrl: String,
    val title: String,
    val body: String,
    val fullMarkdown: String,
    val isTruncated: Boolean,
)

/**
 * Builds pre-filled GitHub issue URLs against `Kaleaon/Linkpoint-Android` with strict
 * sanitization, RFC 3986 percent-encoding, and safe encoded-URL truncation so mobile browsers
 * and GitHub's `issues/new` router never reject long stack traces with HTTP 414.
 */
object GitHubBugReportBuilder {
    const val GITHUB_OWNER_REPO = "Kaleaon/Linkpoint-Android"
    const val GITHUB_ISSUES_NEW_URL = "https://github.com/Kaleaon/Linkpoint-Android/issues/new"
    const val DEFAULT_MAX_ENCODED_URL_LENGTH = 6_500

    private const val STACK_TRUNCATION_NOTE =
        "… [Stack trace truncated to fit GitHub URL limit — full sanitized report copied to clipboard]"
    private const val BODY_TRUNCATION_NOTE =
        "\n\n… [Report truncated to fit GitHub URL limit — full sanitized report copied to clipboard]"

    fun encodeQueryComponent(raw: String): String =
        URLEncoder.encode(raw, Charsets.UTF_8.name()).replace("+", "%20")

    fun composeIssueUrl(title: String, body: String): String =
        "$GITHUB_ISSUES_NEW_URL?title=${encodeQueryComponent(title)}&body=${encodeQueryComponent(body)}"

    fun build(
        report: BugReport,
        additionalNotes: String = "",
        maxEncodedUrlLength: Int = DEFAULT_MAX_ENCODED_URL_LENGTH,
    ): GitHubIssuePayload {
        val safeBudget = maxEncodedUrlLength.coerceAtLeast(320)
        val merged = if (additionalNotes.isNotBlank()) {
            report.copy(userNotes = additionalNotes.trim())
        } else {
            report
        }
        val clean = BugReportSanitizer.sanitizeReport(merged)
        val rawSummary = clean.title.ifBlank { clean.exceptionClass ?: "Bug report" }
        val issueTitle = safeSlice("[${clean.severity.label}] $rawSummary", 110)
        val fullMarkdown = BugReportFormatter.toMarkdown(clean)

        val fullBody = renderIssueBody(
            report = clean,
            stackSlice = clean.stackTrace,
            stackTruncated = false,
            includeBreadcrumbs = true,
        )
        val fullUrl = composeIssueUrl(issueTitle, fullBody)
        if (fullUrl.length <= safeBudget) {
            return GitHubIssuePayload(
                issueUrl = fullUrl,
                title = issueTitle,
                body = fullBody,
                fullMarkdown = fullMarkdown,
                isTruncated = false,
            )
        }

        // First drop breadcrumbs to preserve as much stack trace as possible.
        val noCrumbsFullStack = renderIssueBody(
            report = clean,
            stackSlice = clean.stackTrace,
            stackTruncated = false,
            includeBreadcrumbs = false,
        )
        val noCrumbsUrl = composeIssueUrl(issueTitle, noCrumbsFullStack)
        if (noCrumbsUrl.length <= safeBudget) {
            return GitHubIssuePayload(
                issueUrl = noCrumbsUrl,
                title = issueTitle,
                body = noCrumbsFullStack,
                fullMarkdown = fullMarkdown,
                isTruncated = clean.breadcrumbs.isNotEmpty(),
            )
        }

        // Binary-search stack trace length so the final percent-encoded URL fits strictly within safeBudget.
        if (clean.stackTrace.isNotBlank()) {
            val emptyStackBody = renderIssueBody(
                report = clean,
                stackSlice = "",
                stackTruncated = true,
                includeBreadcrumbs = false,
            )
            if (composeIssueUrl(issueTitle, emptyStackBody).length <= safeBudget) {
                var low = 0
                var high = clean.stackTrace.length
                var bestLen = 0
                while (low <= high) {
                    val mid = (low + high) ushr 1
                    val candidateSlice = safeSlice(clean.stackTrace, mid)
                    val candidateBody = renderIssueBody(
                        report = clean,
                        stackSlice = candidateSlice,
                        stackTruncated = true,
                        includeBreadcrumbs = false,
                    )
                    if (composeIssueUrl(issueTitle, candidateBody).length <= safeBudget) {
                        bestLen = candidateSlice.length
                        low = mid + 1
                    } else {
                        high = mid - 1
                    }
                }
                val rawSlice = safeSlice(clean.stackTrace, bestLen)
                // Prefer ending on a clean stack-frame newline if one is close by.
                val lastNewline = rawSlice.lastIndexOf('\n')
                val alignedSlice = if (lastNewline >= (rawSlice.length - 120).coerceAtLeast(1)) {
                    rawSlice.substring(0, lastNewline)
                } else {
                    rawSlice
                }
                val truncatedBody = renderIssueBody(
                    report = clean,
                    stackSlice = alignedSlice,
                    stackTruncated = true,
                    includeBreadcrumbs = false,
                )
                return GitHubIssuePayload(
                    issueUrl = composeIssueUrl(issueTitle, truncatedBody),
                    title = issueTitle,
                    body = truncatedBody,
                    fullMarkdown = fullMarkdown,
                    isTruncated = true,
                )
            }
        }

        // Fallback when metadata/message alone exceeds a very tight budget: binary-search body prefix directly.
        val baseBody = renderIssueBody(
            report = clean,
            stackSlice = "",
            stackTruncated = false,
            includeBreadcrumbs = false,
        )
        var low = 0
        var high = baseBody.length
        var bestBody = BODY_TRUNCATION_NOTE.trim()
        while (low <= high) {
            val mid = (low + high) ushr 1
            val candidate = safeSlice(baseBody, mid) + BODY_TRUNCATION_NOTE
            if (composeIssueUrl(issueTitle, candidate).length <= safeBudget) {
                bestBody = candidate
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        var finalUrl = composeIssueUrl(issueTitle, bestBody)
        var finalTitle = issueTitle
        if (finalUrl.length > safeBudget) {
            finalTitle = safeSlice(issueTitle, 40)
            bestBody = "Sanitized crash report copied to clipboard."
            finalUrl = composeIssueUrl(finalTitle, bestBody)
        }
        return GitHubIssuePayload(
            issueUrl = finalUrl,
            title = finalTitle,
            body = bestBody,
            fullMarkdown = fullMarkdown,
            isTruncated = true,
        )
    }

    private fun safeSlice(text: String, maxChars: Int): String {
        if (maxChars <= 0 || text.isEmpty()) return ""
        if (text.length <= maxChars) return text
        var end = maxChars
        if (end > 0 && text[end - 1].isHighSurrogate() && end < text.length && text[end].isLowSurrogate()) {
            end -= 1
        }
        return text.substring(0, end)
    }

    private fun renderIssueBody(
        report: BugReport,
        stackSlice: String,
        stackTruncated: Boolean,
        includeBreadcrumbs: Boolean,
    ): String = buildString {
        appendLine("## Crash / Bug Summary")
        appendLine("- **Severity:** ${report.severity.label}")
        if (!report.exceptionClass.isNullOrBlank()) {
            appendLine("- **Exception:** `${report.exceptionClass}` (thread `${report.threadName.ifBlank { "—" }}`)")
        }
        appendLine("- **Fingerprint:** `${report.fingerprint}` (occurrences: ${report.occurrenceCount})")
        appendLine("- **Timestamp:** ${Instant.ofEpochMilli(report.timestampMs)}")
        appendLine()
        appendLine("## Environment")
        appendLine("- **App Version:** ${report.appVersion.ifBlank { "—" }} (Filament ${report.filamentVersion.ifBlank { "—" }})")
        appendLine("- **Device:** ${report.deviceModel.ifBlank { "—" }}")
        appendLine("- **Android:** ${report.androidVersion.ifBlank { "—" }} (`${report.abi.ifBlank { "—" }}`)")
        appendLine("- **Session:** ${report.connectionState.ifBlank { "—" }} · Region `${report.regionName.ifBlank { "—" }}` · Theme `${report.layoutPack.ifBlank { "—" }}/${report.palette.ifBlank { "—" }}`")
        if (report.userNotes.isNotBlank()) {
            appendLine()
            appendLine("## User Notes")
            appendLine(report.userNotes)
        }
        appendLine()
        appendLine("## Error Message")
        appendLine(report.message.ifBlank { "—" })
        if (stackSlice.isNotBlank() || stackTruncated) {
            appendLine()
            appendLine("## Stack Trace")
            appendLine("```text")
            if (stackSlice.isNotBlank()) {
                appendLine(stackSlice.trimEnd())
            }
            if (stackTruncated) {
                appendLine(STACK_TRUNCATION_NOTE)
            }
            appendLine("```")
        }
        if (includeBreadcrumbs && report.breadcrumbs.isNotEmpty()) {
            appendLine()
            appendLine("## Recent Breadcrumbs")
            for (b in report.breadcrumbs.takeLast(10)) {
                appendLine("- `${Instant.ofEpochMilli(b.timestampMs)}` [${b.category}] ${b.message}")
            }
        }
        appendLine()
        append("_Sanitized automatically by Linkpoint — passwords, auth tokens, session IDs, and capability URLs redacted._")
    }
}
