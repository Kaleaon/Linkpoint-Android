package app.linkpoint.viewer.diagnostics

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import app.linkpoint.core.diagnostics.BugReport
import app.linkpoint.core.diagnostics.BugReportFormatter
import app.linkpoint.core.diagnostics.BugReportSanitizer
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostStringKey
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Result of saving a sanitized bug report (or bundle) to the device Downloads folder. */
sealed class BugReportSaveResult {
    data class Saved(
        val fileName: String,
        val locationLabel: String,
    ) : BugReportSaveResult()

    data class Failed(
        val reason: String,
    ) : BugReportSaveResult()
}

/**
 * Zero-permission exporter that saves sanitized Markdown bug reports to the device's public
 * `Downloads/Linkpoint` directory via [MediaStore.Downloads].
 */
object BugReportExporter {
    private val fileTimestampFmt: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)

    const val DOWNLOADS_SUBFOLDER = "Linkpoint"
    const val MARKDOWN_MIME_TYPE = "text/markdown"

    fun sanitizeFileName(raw: String, fallbackExt: String = "md"): String {
        val cleanExt = fallbackExt.filter { it.isLetterOrDigit() }.lowercase().ifBlank { "md" }
        val base = raw
            .replace('\\', '_')
            .replace('/', '_')
            .replace("..", "_")
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .trim('.', '_', '-')
            .take(80)
        if (base.isBlank()) return "linkpoint-bug-report.$cleanExt"
        return if (base.contains('.')) base else "$base.$cleanExt"
    }

    fun buildReportFileName(report: BugReport, extension: String = "md"): String {
        val safeFingerprint = report.fingerprint
            .replace(Regex("[^a-zA-Z0-9_-]"), "")
            .ifBlank { "report" }
            .take(24)
        val ts = runCatching { fileTimestampFmt.format(Instant.ofEpochMilli(report.timestampMs)) }
            .getOrDefault("unknown")
        val cleanExt = extension.filter { it.isLetterOrDigit() }.lowercase().ifBlank { "md" }
        return sanitizeFileName("linkpoint-bug-$safeFingerprint-$ts.$cleanExt", cleanExt)
    }

    fun buildBundleFileName(timestampMs: Long = System.currentTimeMillis(), extension: String = "md"): String {
        val ts = runCatching { fileTimestampFmt.format(Instant.ofEpochMilli(timestampMs)) }
            .getOrDefault("unknown")
        val cleanExt = extension.filter { it.isLetterOrDigit() }.lowercase().ifBlank { "md" }
        return sanitizeFileName("linkpoint-bug-reports-$ts.$cleanExt", cleanExt)
    }

    fun formatBundleMarkdown(reports: List<BugReport>): String = buildString {
        appendLine("# Linkpoint Bug Reports Export")
        appendLine()
        appendLine("- **Exported Reports:** ${reports.size}")
        appendLine("- **Exported At (UTC):** ${Instant.now()}")
        appendLine("- **Privacy:** Passwords, tokens, session IDs, capability URLs, and public IPs are redacted.")
        appendLine()
        for ((index, report) in reports.withIndex()) {
            val clean = BugReportSanitizer.sanitizeReport(report)
            appendLine("---")
            appendLine()
            appendLine("<!-- Report ${index + 1} of ${reports.size} -->")
            appendLine()
            append(BugReportFormatter.toMarkdown(clean))
            appendLine()
        }
    }

    /**
     * Writes sanitized [markdown] to `Downloads/Linkpoint/<fileName>` via [MediaStore.Downloads]
     * with zero runtime storage permissions.
     */
    fun saveMarkdownToDownloads(
        ctx: Context,
        fileName: String,
        markdown: String,
    ): BugReportSaveResult {
        val safeName = sanitizeFileName(fileName, "md")
        val cleanContent = BugReportSanitizer.sanitize(markdown)

        val resolver = ctx.contentResolver
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$DOWNLOADS_SUBFOLDER"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, safeName)
            put(MediaStore.Downloads.MIME_TYPE, MARKDOWN_MIME_TYPE)
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }

        var insertedUri: Uri? = null
        return try {
            insertedUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return BugReportSaveResult.Failed(
                    ctx.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_SAVE_RESULT_MEDIASTORE_DECLINED), safeName),
                )
            resolver.openOutputStream(insertedUri)?.use { out ->
                out.write(cleanContent.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: run {
                resolver.delete(insertedUri, null, null)
                return BugReportSaveResult.Failed(
                    ctx.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_SAVE_RESULT_STREAM_UNAVAILABLE), safeName),
                )
            }
            val publishValues = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(insertedUri, publishValues, null, null)
            BugReportSaveResult.Saved(
                fileName = safeName,
                locationLabel = "$relativePath/$safeName",
            )
        } catch (t: Throwable) {
            insertedUri?.let { uri -> val _ = runCatching { resolver.delete(uri, null, null) } }
            BugReportSaveResult.Failed(
                t.message ?: t::class.simpleName
                    ?: ctx.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_SAVE_RESULT_UNKNOWN_ERROR)),
            )
        }
    }

    fun buildSnapshotFileName(report: BugReport, extension: String = "jpg"): String {
        val safeFingerprint = report.fingerprint
            .replace(Regex("[^a-zA-Z0-9_-]"), "")
            .ifBlank { "report" }
            .take(24)
        val ts = runCatching { fileTimestampFmt.format(Instant.ofEpochMilli(report.timestampMs)) }
            .getOrDefault("unknown")
        val cleanExt = extension.filter { it.isLetterOrDigit() }.lowercase().ifBlank { "jpg" }
        return sanitizeFileName("linkpoint-bug-$safeFingerprint-$ts-snapshot.$cleanExt", cleanExt)
    }

    /**
     * Writes binary attachment bytes (such as a JPEG viewport snapshot) to
     * `Downloads/Linkpoint/<fileName>` on Android 10+ (API 29+) without storage permissions.
     */
    fun saveBytesToDownloads(
        ctx: Context,
        fileName: String,
        bytes: ByteArray,
        mimeType: String = "image/jpeg",
    ): BugReportSaveResult {
        val safeName = sanitizeFileName(fileName, "jpg")
        val resolver = ctx.contentResolver
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/$DOWNLOADS_SUBFOLDER"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, safeName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        var insertedUri: Uri? = null
        return try {
            insertedUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return BugReportSaveResult.Failed(
                    ctx.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_SAVE_RESULT_MEDIASTORE_DECLINED), safeName),
                )
            resolver.openOutputStream(insertedUri)?.use { out ->
                out.write(bytes)
                out.flush()
            } ?: run {
                resolver.delete(insertedUri, null, null)
                return BugReportSaveResult.Failed(
                    ctx.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_SAVE_RESULT_STREAM_UNAVAILABLE), safeName),
                )
            }
            val publishValues = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(insertedUri, publishValues, null, null)
            BugReportSaveResult.Saved(
                fileName = safeName,
                locationLabel = "$relativePath/$safeName",
            )
        } catch (t: Throwable) {
            insertedUri?.let { uri -> val _ = runCatching { resolver.delete(uri, null, null) } }
            BugReportSaveResult.Failed(
                t.message ?: t::class.simpleName
                    ?: ctx.getString(ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_SAVE_RESULT_UNKNOWN_ERROR_SNAPSHOT)),
            )
        }
    }

    fun buildShareReportChooserIntent(
        ctx: Context,
        title: String,
        markdownPreview: String,
        mdUri: Uri,
        snapUri: Uri?,
        addNewTaskFlag: Boolean,
        sceneJsonUri: Uri? = null,
    ): Intent {
        val extraAttachments = ArrayList<Pair<Uri, String>>(2)
        if (snapUri != null) {
            extraAttachments.add(snapUri to "image/jpeg")
        }
        if (sceneJsonUri != null) {
            extraAttachments.add(sceneJsonUri to "application/json")
        }
        val intent =
            if (extraAttachments.isNotEmpty()) {
                val uris = ArrayList<Uri>(1 + extraAttachments.size).apply {
                    add(mdUri)
                    extraAttachments.forEach { add(it.first) }
                }
                val mimeTypes = ArrayList<String>(1 + extraAttachments.size).apply {
                    add("text/markdown")
                    extraAttachments.forEach { add(it.second) }
                }.toTypedArray()
                Intent(Intent.ACTION_SEND_MULTIPLE)
                    .setType("*/*")
                    .putExtra(Intent.EXTRA_MIME_TYPES, mimeTypes)
                    .putExtra(Intent.EXTRA_SUBJECT, "[Linkpoint Bug] $title")
                    .putExtra(Intent.EXTRA_TEXT, markdownPreview)
                    .putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .apply {
                        clipData =
                            ClipData.newUri(ctx.contentResolver, "Linkpoint Bug Report", mdUri).apply {
                                extraAttachments.forEach { addItem(ClipData.Item(it.first)) }
                            }
                    }
            } else {
                Intent(Intent.ACTION_SEND)
                    .setType("text/markdown")
                    .putExtra(Intent.EXTRA_SUBJECT, "[Linkpoint Bug] $title")
                    .putExtra(Intent.EXTRA_TEXT, markdownPreview)
                    .putExtra(Intent.EXTRA_STREAM, mdUri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .apply {
                        clipData = ClipData.newUri(ctx.contentResolver, "Linkpoint Bug Report", mdUri)
                    }
            }
        return Intent.createChooser(intent, "Share Bug Report").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (addNewTaskFlag) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }
}
