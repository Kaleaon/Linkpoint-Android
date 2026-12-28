package app.linkpoint.viewer.diagnostics

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import app.linkpoint.core.diagnostics.BugReportSanitizer
import java.io.InputStream
import java.time.Instant

/**
 * Reads a bounded, redacted slice of [ApplicationExitInfo.getTraceInputStream].
 *
 * Handles both plain-text traces (ANRs, Java crashes, plain-text tombstones) and Android 12+
 * binary protobuf tombstones (`REASON_CRASH_NATIVE`) without allocating unbounded memory or
 * emitting raw binary garbage.
 */
internal fun extractBoundedExitTraceImpl(
    inputStream: InputStream?,
    maxReadBytes: Int = AutoBugReporter.MAX_EXIT_TRACE_READ_BYTES,
    maxLines: Int = AutoBugReporter.MAX_EXIT_TRACE_LINES,
    maxChars: Int = AutoBugReporter.MAX_EXIT_TRACE_CHARS,
): AutoBugReporter.ExtractedExitTrace {
    if (inputStream == null) {
        return AutoBugReporter.ExtractedExitTrace(text = "", source = "unavailable")
    }
    val safeMaxReadBytes = maxReadBytes.coerceAtLeast(256)
    val safeMaxLines = maxLines.coerceAtLeast(1)
    val safeMaxChars = maxChars.coerceAtLeast(128)
    var truncatedByBytes = false
    val rawBytes =
        inputStream.use { stream ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(4096)
            var remaining = safeMaxReadBytes
            while (remaining > 0) {
                val read = stream.read(buf, 0, minOf(buf.size, remaining))
                if (read <= 0) break
                out.write(buf, 0, read)
                remaining -= read
            }
            if (remaining == 0 && stream.read() != -1) {
                truncatedByBytes = true
            }
            out.toByteArray()
        }
    if (rawBytes.isEmpty()) {
        return AutoBugReporter.ExtractedExitTrace(text = "", source = "empty")
    }
    if (isLikelyBinaryTrace(rawBytes)) {
        val extractedStrings = extractPrintableTombstoneStrings(rawBytes, maxLines = safeMaxLines)
        if (extractedStrings.isEmpty()) {
            return AutoBugReporter.ExtractedExitTrace(
                text = "[Binary tombstone trace (${rawBytes.size} bytes read; no printable diagnostic strings extracted)]",
                source = "binary_tombstone",
            )
        }
        val combined =
            buildString {
                appendLine("[Extracted printable strings from binary tombstone trace]")
                for (line in extractedStrings) {
                    appendLine(line)
                }
                if (truncatedByBytes) {
                    append("... (trace truncated)")
                }
            }.trim()
        val sanitized = BugReportSanitizer.sanitize(combined)
        val bounded =
            if (sanitized.length > safeMaxChars) {
                sanitized.take(safeMaxChars - 22).trimEnd() + "\n... (trace truncated)"
            } else {
                sanitized
            }
        return AutoBugReporter.ExtractedExitTrace(text = bounded, source = "binary_tombstone")
    }
    val decoded =
        rawBytes
            .toString(Charsets.UTF_8)
            .replace("\r\n", "\n")
            .replace('\r', '\n')
    val allLines =
        decoded
            .lineSequence()
            .map { line ->
                line.filter { ch -> ch == '\t' || ch.code >= 0x20 }.trimEnd()
            }.filter { it.isNotBlank() }
            .toList()
    val truncatedByLines = allLines.size > safeMaxLines
    val selected = allLines.take(safeMaxLines)
    val joined =
        buildString {
            for (line in selected) {
                appendLine(line)
            }
            if (truncatedByBytes || truncatedByLines) {
                append("... (trace truncated)")
            }
        }.trim()
    val sanitized = BugReportSanitizer.sanitize(joined)
    val bounded =
        if (sanitized.length > safeMaxChars) {
            sanitized.take(safeMaxChars - 22).trimEnd() + "\n... (trace truncated)"
        } else {
            sanitized
        }
    return AutoBugReporter.ExtractedExitTrace(text = bounded, source = "text")
}

private fun isLikelyBinaryTrace(bytes: ByteArray): Boolean {
    val sampleLen = minOf(bytes.size, 4096)
    var controlCount = 0
    for (i in 0 until sampleLen) {
        val b = bytes[i].toInt() and 0xFF
        if (b == 0) return true
        if ((b < 0x20 && b != 0x09 && b != 0x0A && b != 0x0D) || b == 0x7F) {
            controlCount++
        }
    }
    return controlCount * 10 > sampleLen
}

private fun extractPrintableTombstoneStrings(
    bytes: ByteArray,
    maxLines: Int,
): List<String> {
    val results = ArrayList<String>(minOf(maxLines, 64))
    val seen = HashSet<String>()
    val current = StringBuilder()
    fun flush() {
        if (current.length >= 4) {
            val token = current.toString().trim()
            if (token.length >= 4 && token.any { it.isLetterOrDigit() } && seen.add(token)) {
                results.add(token.take(240))
            }
        }
        current.setLength(0)
    }
    for (raw in bytes) {
        val b = raw.toInt() and 0xFF
        if (b in 0x20..0x7E) {
            current.append(b.toChar())
        } else {
            flush()
            if (results.size >= maxLines) break
        }
    }
    if (results.size < maxLines) {
        flush()
    }
    return results
}

@SuppressLint("InlinedApi")
internal fun exitReasonNameImpl(reason: Int): String = when (reason) {
    ApplicationExitInfo.REASON_CRASH -> "REASON_CRASH"
    ApplicationExitInfo.REASON_CRASH_NATIVE -> "REASON_CRASH_NATIVE"
    ApplicationExitInfo.REASON_ANR -> "REASON_ANR"
    ApplicationExitInfo.REASON_LOW_MEMORY -> "REASON_LOW_MEMORY"
    else -> "REASON_$reason"
}

internal fun posixSignalNameImpl(status: Int): String? = when (status) {
    4 -> "SIGILL"
    5 -> "SIGTRAP"
    6 -> "SIGABRT"
    7 -> "SIGBUS"
    8 -> "SIGFPE"
    9 -> "SIGKILL"
    11 -> "SIGSEGV"
    15 -> "SIGTERM"
    31 -> "SIGSYS"
    else -> null
}

internal fun processImportanceNameImpl(importance: Int): String = when (importance) {
    ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND -> "IMPORTANCE_FOREGROUND"
    ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE -> "IMPORTANCE_FOREGROUND_SERVICE"
    130 -> "IMPORTANCE_PERCEPTIBLE_PRE_26"
    150 -> "IMPORTANCE_TOP_SLEEPING_PRE_28"
    ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE -> "IMPORTANCE_VISIBLE"
    ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE -> "IMPORTANCE_PERCEPTIBLE"
    ActivityManager.RunningAppProcessInfo.IMPORTANCE_SERVICE -> "IMPORTANCE_SERVICE"
    ActivityManager.RunningAppProcessInfo.IMPORTANCE_TOP_SLEEPING -> "IMPORTANCE_TOP_SLEEPING"
    ActivityManager.RunningAppProcessInfo.IMPORTANCE_CANT_SAVE_STATE -> "IMPORTANCE_CANT_SAVE_STATE"
    ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED -> "IMPORTANCE_CACHED"
    ActivityManager.RunningAppProcessInfo.IMPORTANCE_GONE -> "IMPORTANCE_GONE"
    0 -> "UNKNOWN"
    else -> "IMPORTANCE_$importance"
}

@SuppressLint("InlinedApi")
internal fun formatHistoricalExitMessageImpl(
    info: AutoBugReporter.HistoricalExitRecord,
    reasonLabel: String,
): String {
    val cleanDesc =
        info.description
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?.let { BugReportSanitizer.sanitize(it) }
    val statusPart =
        if (info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
            val sigName = posixSignalNameImpl(info.status)
            if (sigName != null) "${info.status} ($sigName)" else "${info.status}"
        } else {
            "${info.status}"
        }
    val tracePart =
        when {
            info.traceSource.isNotBlank() -> info.traceSource
            info.traceText.isNotBlank() -> "present"
            else -> "unavailable"
        }
    val metaParts =
        buildList {
            add("reason=${exitReasonNameImpl(info.reason)}(${info.reason})")
            add("status=$statusPart")
            if (info.importance > 0) {
                add("importance=${processImportanceNameImpl(info.importance)}(${info.importance})")
            }
            if (info.pid > 0) add("pid=${info.pid}")
            if (info.pssKb > 0L) add("pss=${info.pssKb}KB")
            if (info.rssKb > 0L) add("rss=${info.rssKb}KB")
            if (info.timestampMs > 0L) {
                add("exitTime=${Instant.ofEpochMilli(info.timestampMs)}")
            }
            add("trace=$tracePart")
        }.joinToString(", ")
    val lead = cleanDesc ?: "Process terminated by Android ($reasonLabel)"
    return "$lead | ApplicationExitInfo: $metaParts"
}

@SuppressLint("InlinedApi")
internal fun formatHistoricalExitStackTraceImpl(info: AutoBugReporter.HistoricalExitRecord): String {
    val cleanTrace = BugReportSanitizer.sanitize(info.traceText).trim()
    if (cleanTrace.isNotEmpty()) {
        return cleanTrace.take(AutoBugReporter.MAX_EXIT_TRACE_CHARS)
    }
    val statusPart =
        if (info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
            val sigName = posixSignalNameImpl(info.status)
            if (sigName != null) "${info.status} ($sigName)" else "${info.status}"
        } else {
            "${info.status}"
        }
    val traceState = info.traceSource.ifBlank { "unavailable" }
    return buildString {
        appendLine("ApplicationExitInfo (traceInputStream: $traceState):")
        appendLine("  reason: ${exitReasonNameImpl(info.reason)} (${info.reason})")
        appendLine("  status: $statusPart")
        if (info.importance > 0) {
            appendLine("  importance: ${processImportanceNameImpl(info.importance)} (${info.importance})")
        }
        appendLine("  process: ${BugReportSanitizer.sanitize(info.processName)}")
        if (info.pid > 0) appendLine("  pid: ${info.pid}")
        if (info.pssKb > 0L) appendLine("  pss: ${info.pssKb} KB")
        if (info.rssKb > 0L) appendLine("  rss: ${info.rssKb} KB")
        val desc = info.description?.trim()?.takeIf { it.isNotEmpty() }
        if (desc != null) {
            appendLine("  description: ${BugReportSanitizer.sanitize(desc)}")
        }
        if (info.timestampMs > 0L) {
            appendLine("  exitTime: ${Instant.ofEpochMilli(info.timestampMs)}")
        }
    }.trim()
}
