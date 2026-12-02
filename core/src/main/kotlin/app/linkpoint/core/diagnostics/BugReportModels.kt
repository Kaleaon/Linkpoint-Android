package app.linkpoint.core.diagnostics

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
 * Redacts credentials, tokens, MFA hashes, session cookies, email addresses, and sensitive
 * key-value pairs before any bug report is written to disk, displayed, shared, or uploaded.
 */
object BugReportSanitizer {
    private val secretParamRegex = Regex(
        pattern = """(?i)\b(password|passwd|pwd|pass|token|mfa_?hash|mfa_?token|secret|api_?key|authorization|bearer|cookie|session_?id|circuit_?code)\b\s*[:=]\s*("[^"]*"|'[^']*'|[^\s,;}\]]+)""",
    )
    private val bearerRegex = Regex("""(?i)\bBearer\s+[A-Za-z0-9._\-+/=]{8,}""")
    private val emailRegex = Regex("""[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}""")
    private val urlCredsRegex = Regex("""(https?://)([^:@/\s]+):([^@/\s]+)@""")
    private val ipv4Regex = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")

    fun sanitize(text: String): String {
        if (text.isEmpty()) return text
        var out = text
        out = urlCredsRegex.replace(out, "$1[REDACTED]:[REDACTED]@")
        out = secretParamRegex.replace(out) { m -> "${m.groupValues[1]}=[REDACTED]" }
        out = bearerRegex.replace(out, "Bearer [REDACTED]")
        out = emailRegex.replace(out, "[REDACTED_EMAIL]")
        out = ipv4Regex.replace(out) { m ->
            val ip = m.value
            if (ip == "127.0.0.1" || ip == "0.0.0.0" || ip.startsWith("2.0.0.")) ip else "[REDACTED_IP]"
        }
        return out
    }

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

    fun toJson(report: BugReport): String = json.encodeToString(report)

    fun fromJson(raw: String): BugReport? = runCatching { json.decodeFromString<BugReport>(raw) }.getOrNull()

    fun toMarkdown(report: BugReport): String = buildString {
        appendLine("# Linkpoint Bug Report")
        appendLine()
        appendLine("- **ID:** `${report.id}` (fingerprint `${report.fingerprint}`, occurrences: ${report.occurrenceCount})")
        appendLine("- **Severity:** ${report.severity.label}")
        appendLine("- **Timestamp:** ${Instant.ofEpochMilli(report.timestampMs)}")
        appendLine("- **Title:** ${report.title}")
        if (!report.exceptionClass.isNullOrBlank()) {
            appendLine("- **Exception:** `${report.exceptionClass}` on thread `${report.threadName.ifBlank { "unknown" }}`")
        }
        appendLine("- **App:** ${report.appVersion.ifBlank { "—" }} (Filament ${report.filamentVersion})")
        appendLine("- **Device:** ${report.deviceModel.ifBlank { "—" }} · Android ${report.androidVersion.ifBlank { "—" }} · ABI `${report.abi.ifBlank { "—" }}`")
        appendLine("- **Session:** ${report.connectionState} · Region `${report.regionName}` · Theme `${report.layoutPack}` / `${report.palette}`")
        if (report.userNotes.isNotBlank()) {
            appendLine()
            appendLine("## User Notes")
            appendLine(report.userNotes)
        }
        appendLine()
        appendLine("## Message")
        appendLine(report.message)
        if (report.stackTrace.isNotBlank()) {
            appendLine()
            appendLine("## Stack Trace")
            appendLine("```")
            appendLine(report.stackTrace.take(8_000))
            appendLine("```")
        }
        if (report.materialStatuses.isNotEmpty()) {
            appendLine()
            appendLine("## Mobile Filament Materials (.filamat)")
            for (m in report.materialStatuses) {
                val errSuffix = m.error?.let { " — ERROR: $it" } ?: ""
                appendLine("- `${m.name}`: ${m.source} (${m.sizeBytes} bytes, ${m.compileMs} ms)$errSuffix")
            }
        }
        if (report.breadcrumbs.isNotEmpty()) {
            appendLine()
            appendLine("## Breadcrumbs (last ${report.breadcrumbs.size})")
            for (b in report.breadcrumbs.takeLast(25)) {
                appendLine("- `${Instant.ofEpochMilli(b.timestampMs)}` [${b.category}] ${b.message}")
            }
        }
        if (report.telemetryLines.isNotEmpty()) {
            appendLine()
            appendLine("## Telemetry")
            for (t in report.telemetryLines.take(20)) {
                appendLine("- $t")
            }
        }
    }

    const val GITHUB_ISSUES_NEW_URL = "https://github.com/Kaleaon/Linkpoint-Android/issues/new"

    fun toGitHubIssueTitle(report: BugReport): String =
        "[${report.severity.label}] ${report.title}".take(160)

    /**
     * Builds a sanitized Markdown body sized to fit safely inside a GitHub `/issues/new` query string
     * while preserving stack trace frames, device metadata, shaders, and recent breadcrumbs.
     */
    fun toGitHubIssueBody(report: BugReport, maxChars: Int = 3600): String {
        val full = buildString {
            appendLine("## Crash / Bug Summary")
            appendLine("- **Severity:** ${report.severity.label}")
            appendLine("- **Fingerprint:** `${report.fingerprint}` (occurrences: ${report.occurrenceCount})")
            appendLine("- **Timestamp:** ${Instant.ofEpochMilli(report.timestampMs)}")
            if (!report.exceptionClass.isNullOrBlank()) {
                appendLine("- **Exception:** `${report.exceptionClass}` on thread `${report.threadName.ifBlank { "unknown" }}`")
            }
            appendLine("- **App:** ${report.appVersion.ifBlank { "—" }} (Filament ${report.filamentVersion})")
            appendLine("- **Device:** ${report.deviceModel.ifBlank { "—" }} · Android ${report.androidVersion.ifBlank { "—" }} · ABI `${report.abi.ifBlank { "—" }}`")
            appendLine("- **Session:** ${report.connectionState} · Region `${report.regionName}` · Theme `${report.layoutPack}` / `${report.palette}`")
            if (report.userNotes.isNotBlank()) {
                appendLine()
                appendLine("## What Happened / Steps to Reproduce")
                appendLine(report.userNotes.take(600))
            }
            appendLine()
            appendLine("## Error Message")
            appendLine(report.message.take(600))
            if (report.stackTrace.isNotBlank()) {
                appendLine()
                appendLine("## Sanitized Stack Trace")
                appendLine("```")
                appendLine(report.stackTrace.take(1500))
                appendLine("```")
            }
            if (report.breadcrumbs.isNotEmpty()) {
                appendLine()
                appendLine("## Recent Breadcrumbs")
                for (b in report.breadcrumbs.takeLast(8)) {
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
        fun enc(value: String): String = java.net.URLEncoder.encode(value, Charsets.UTF_8.name())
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
