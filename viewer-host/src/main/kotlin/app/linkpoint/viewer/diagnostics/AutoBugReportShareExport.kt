package app.linkpoint.viewer.diagnostics

import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import app.linkpoint.core.diagnostics.BugReport
import app.linkpoint.core.diagnostics.BugReportFormatter
import app.linkpoint.core.diagnostics.BugReportSanitizer
import app.linkpoint.viewer.diagnostics.AutoBugReporter.Companion.findActivity
import app.linkpoint.viewer.host.ViewerHostBridge
import app.linkpoint.viewer.host.ViewerHostPluralKey
import app.linkpoint.viewer.host.ViewerHostStringKey
import app.linkpoint.viewer.security.SensitiveClipboard
import kotlinx.coroutines.launch
import java.io.File

/**
 * Saves a sanitized Markdown copy of [report] into the device's `Downloads/Linkpoint` folder
 * via `MediaStore.Downloads` with zero runtime storage permissions.
 */
internal fun AutoBugReporter.saveReportToDownloadsImpl(
    ctx: Context?,
    report: BugReport,
    additionalNotes: String = "",
    markAsReviewed: Boolean = true,
): BugReportSaveResult {
    if (additionalNotes.isNotBlank()) {
        updateUserNotes(report.id, additionalNotes)
    }
    val latest =
        synchronized(storeLock) {
            _reports.value.firstOrNull { it.id == report.id } ?: report
        }
    val clean = BugReportSanitizer.sanitizeReport(latest)
    val fileName = BugReportExporter.buildReportFileName(clean)
    val markdown = BugReportFormatter.toMarkdown(clean)
    val result = exportMarkdown(ctx, fileName, markdown)
    if (result is BugReportSaveResult.Saved) {
        var finalResult: BugReportSaveResult.Saved = result
        val snapshotBytes = readSnapshotBytes(clean)
        if (snapshotBytes != null && snapshotBytes.isNotEmpty()) {
            val snapFileName = BugReportExporter.buildSnapshotFileName(clean)
            val snapRes = exportBinary(ctx, snapFileName, snapshotBytes, clean.snapshotMimeType ?: "image/jpeg")
            if (snapRes is BugReportSaveResult.Saved) {
                finalResult =
                    BugReportSaveResult.Saved(
                        fileName = finalResult.fileName,
                        locationLabel = "${finalResult.locationLabel} + ${snapRes.fileName}",
                    )
            }
        }
        if (clean.sceneReportJson.isNotBlank()) {
            val jsonFileName = BugReportExporter.buildReportFileName(clean, extension = "json")
            val jsonRes = exportBinary(
                ctx,
                jsonFileName,
                clean.sceneReportJson.toByteArray(Charsets.UTF_8),
                "application/json",
            )
            if (jsonRes is BugReportSaveResult.Saved) {
                finalResult =
                    BugReportSaveResult.Saved(
                        fileName = finalResult.fileName,
                        locationLabel = "${finalResult.locationLabel} + ${jsonRes.fileName}",
                    )
            }
        }
        _lastDownloadsExport.value =
            saveMessage(
                ctx,
                ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_SAVED_TO),
                "Saved to ${finalResult.locationLabel}",
                finalResult.locationLabel,
            )
        Log.i(AutoBugReporter.TAG, "Saved bug report ${clean.fingerprint} to ${finalResult.locationLabel}")
        if (markAsReviewed) {
            markReviewed(clean.id)
        }
        return finalResult
    }
    return result
}

/** Exports every captured sanitized bug report into a single Markdown file in Downloads. */
internal fun AutoBugReporter.saveAllReportsToDownloadsImpl(ctx: Context?): BugReportSaveResult {
    ensureLoadedFromDisk()
    val snapshot = synchronized(storeLock) { _reports.value.toList() }
    if (snapshot.isEmpty()) {
        return BugReportSaveResult.Failed(
            saveMessage(ctx, ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_SAVE_RESULT_NO_CAPTURED), "No captured bug reports to save."),
        )
    }
    val fileName = BugReportExporter.buildBundleFileName()
    val markdown = BugReportExporter.formatBundleMarkdown(snapshot)
    val result = exportMarkdown(ctx, fileName, markdown)
    if (result is BugReportSaveResult.Saved) {
        _lastDownloadsExport.value =
            saveQuantityMessage(
                ctx,
                ViewerHostBridge.pluralRes(ViewerHostPluralKey.SHELL_BUG_REPORT_SAVE_RESULT_SAVED_REPORTS),
                snapshot.size,
                "Saved ${snapshot.size} report(s) to ${result.locationLabel}",
                snapshot.size,
                result.locationLabel,
            )
        Log.i(AutoBugReporter.TAG, "Exported ${snapshot.size} bug report(s) to ${result.locationLabel}")
    }
    return result
}

/**
 * Exports a sanitized live session & telemetry log snapshot (breadcrumbs, network/error
 * telemetry lines, session context, and mobile shader status) to `Downloads/Linkpoint`.
 */
internal fun AutoBugReporter.exportSessionLogToDownloadsImpl(
    ctx: Context?,
    extraDiagnosticsLines: List<String> = emptyList(),
): BugReportSaveResult {
    val ctxSnapshot = runCatching { contextProvider?.invoke() }.getOrNull() ?: AutoBugReporter.SessionContextSnapshot()
    val recentCrumbs = synchronized(breadcrumbLock) { breadcrumbs.toList() }
    ensureLoadedFromDisk()
    val reportCount = synchronized(storeLock) { _reports.value.size }
    val nowMs = System.currentTimeMillis()
    val fileName = BugReportExporter.sanitizeFileName("linkpoint-session-log-$nowMs.md", "md")
    val markdown =
        buildString {
            appendLine("# Linkpoint Session & Developer Log")
            appendLine()
            appendLine("- **Version:** ${appVersion.versionName} (${appVersion.versionCode})")
            appendLine("- **Grid:** ${ctxSnapshot.gridName}")
            appendLine("- **Region:** ${ctxSnapshot.regionName}")
            appendLine("- **Connection:** ${ctxSnapshot.connectionState}")
            appendLine("- **Layout / Palette:** ${ctxSnapshot.layoutPack} / ${ctxSnapshot.palette}")
            appendLine("- **Captured Bug Reports on Device:** $reportCount")
            appendLine(
                "- **Auto-Capture / Auto-Export:** " +
                    "${autoCaptureEnabled.value} / ${autoSaveToDownloadsEnabled.value}",
            )
            appendLine()
            if (extraDiagnosticsLines.isNotEmpty()) {
                appendLine("## Runtime & Render State")
                for (line in extraDiagnosticsLines) {
                    appendLine("- ${BugReportSanitizer.sanitize(line)}")
                }
                appendLine()
            }
            if (ctxSnapshot.telemetryLines.isNotEmpty()) {
                appendLine("## Error Recovery & Network Telemetry")
                for (line in ctxSnapshot.telemetryLines) {
                    appendLine("- ${BugReportSanitizer.sanitize(line)}")
                }
                appendLine()
            }
            ctxSnapshot.thermalGovernor?.let { thermal ->
                appendLine("## Thermal Governor")
                val headroomText = thermal.thermalHeadroom?.let { "%.2f".format(java.util.Locale.US, it) } ?: "—"
                appendLine(
                    "- ${BugReportSanitizer.sanitize(
                        "tier=${thermal.budgetTier}, emaMs=${"%.2f".format(java.util.Locale.US, thermal.emaFrameTimeMs)}, " +
                            "targetMs=${"%.2f".format(java.util.Locale.US, thermal.targetFrameTimeMs)}, " +
                            "pressure=${thermal.thermalPressure}, headroom=$headroomText (${thermal.thermalHeadroomTier}), " +
                            "batterySaver=${thermal.effectiveBatterySaver}, gameMode=${thermal.androidGameMode}, " +
                            "preferPowerEfficiency=${thermal.preferPowerEfficiency}, gpuOverloaded=${thermal.gpuOverloaded}",
                    )}",
                )
                appendLine()
            }
            ctxSnapshot.simTelemetry?.takeIf { it.hasLiveSample }?.let { sim ->
                appendLine("## Simulator Telemetry")
                fun fmtMs(v: Float?): String = v?.let { "%.2fms".format(java.util.Locale.US, it) } ?: "—"
                val simFpsText = sim.simFps?.let { "%.1f".format(java.util.Locale.US, it) } ?: "—"
                val tdText = sim.timeDilation?.let { "%.2f".format(java.util.Locale.US, it) } ?: "—"
                val physFpsText = sim.physicsFps?.let { "%.1f".format(java.util.Locale.US, it) } ?: "—"
                val pingText = sim.pingRttMs?.let { "${it}ms" } ?: "—"
                appendLine(
                    "- ${BugReportSanitizer.sanitize(
                        "simFps=$simFpsText, timeDilation=$tdText, physicsFps=$physFpsText, " +
                            "agents=${sim.activeAgents ?: "—"}, scripts=${sim.activeScripts ?: "—"}, ping=$pingText",
                    )}",
                )
                appendLine(
                    "- ${BugReportSanitizer.sanitize(
                        "serverTimes: frameTimeMs=${fmtMs(sim.frameTimeMs)}, netTimeMs=${fmtMs(sim.netTimeMs)}, " +
                            "physicsTimeMs=${fmtMs(sim.physicsTimeMs)}, scriptsTimeMs=${fmtMs(sim.scriptsTimeMs)}, " +
                            "agentTimeMs=${fmtMs(sim.agentTimeMs)}, imageTimeMs=${fmtMs(sim.imageTimeMs)}",
                    )}",
                )
                appendLine()
            }
            ctxSnapshot.networkTelemetry?.let { net ->
                appendLine("## Network & EventQueue Telemetry")
                val eqLast = net.eventQueueLastPollMs?.let { "${it}ms" } ?: "—"
                val eqAvg = net.eventQueueAvgPollMs?.let { "%.1fms".format(java.util.Locale.US, it) } ?: "—"
                val eqMax = net.eventQueueMaxPollMs?.let { "${it}ms" } ?: "—"
                appendLine(
                    "- ${BugReportSanitizer.sanitize(
                        "udpInKbps=${"%.1f".format(java.util.Locale.US, net.udpInKbps)}, " +
                            "udpOutKbps=${"%.1f".format(java.util.Locale.US, net.udpOutKbps)}, " +
                            "lossPct=${"%.2f".format(java.util.Locale.US, net.windowPacketLossRatio * 100f)}%, " +
                            "resent=${net.packetsResent}, lost=${net.packetsLost}, pingMs=${net.pingRttMs ?: "—"}",
                    )}",
                )
                appendLine(
                    "- ${BugReportSanitizer.sanitize(
                        "eventQueue: polls=${net.eventQueuePollCount}, last=$eqLast, avg=$eqAvg, max=$eqMax, " +
                            "idleTimeouts=${net.eventQueueIdleTimeouts}, errorPolls=${net.eventQueueErrorPollCount}",
                    )}",
                )
                appendLine()
            }
            if (ctxSnapshot.assetTelemetry != null ||
                ctxSnapshot.gpuTextureEvictions > 0L ||
                ctxSnapshot.gpuTextureEvictedBytes > 0L
            ) {
                appendLine("## Asset Pipeline & VRAM Evictions")
                ctxSnapshot.assetTelemetry?.let { assets ->
                    val ramPct = assets.ramHitRate?.let { "%.1f%%".format(java.util.Locale.US, it * 100f) } ?: "—"
                    val diskPct = assets.diskHitRate?.let { "%.1f%%".format(java.util.Locale.US, it * 100f) } ?: "—"
                    val windowErrRatePct = assets.windowHttpErrorRate
                        .takeIf { it.isFinite() }
                        ?.coerceIn(0f, 1f)
                        ?.let { "%.2f%%".format(java.util.Locale.US, it * 100f) }
                        ?: "—"
                    fun fmtLatency(count: Long, avgMs: Float, p50Ms: Float, p95Ms: Float): String {
                        if (count <= 0L || !avgMs.isFinite()) return "—"
                        val prefix = "$count (${"%.2f".format(java.util.Locale.US, avgMs)}ms)"
                        val p50 = p50Ms.takeIf { it.isFinite() }?.let { "p50=${"%.2f".format(java.util.Locale.US, it)}ms" }
                        val p95 = p95Ms.takeIf { it.isFinite() }?.let { "p95=${"%.2f".format(java.util.Locale.US, it)}ms" }
                        val percentiles = listOfNotNull(p50, p95)
                        return if (percentiles.isEmpty()) prefix else "$prefix [${percentiles.joinToString(", ")}]"
                    }
                    appendLine(
                        "- ${BugReportSanitizer.sanitize(
                            "cache: ramHit=$ramPct, diskHit=$diskPct, misses=${assets.totalMisses}, " +
                                "httpErrors=${assets.totalHttpErrors} " +
                                "(429=${assets.totalHttpErrors429}, 5xx=${assets.totalHttpErrors5xx}, " +
                                "4xx=${assets.totalHttpErrors4xx}, timeouts=${assets.totalHttpTimeouts}, " +
                                "retries=${assets.totalHttpRetries}, windowErrRate=$windowErrRatePct), " +
                                "activeHttp=${assets.totalActiveHttp}",
                        )}",
                    )
                    appendLine(
                        "- ${BugReportSanitizer.sanitize(
                            "decodes: textures=${fmtLatency(assets.textures.decodeCount, assets.textures.decodeAvgMs, assets.textures.decodeP50Ms, assets.textures.decodeP95Ms)}, " +
                                "meshes=${fmtLatency(assets.meshes.decodeCount, assets.meshes.decodeAvgMs, assets.meshes.decodeP50Ms, assets.meshes.decodeP95Ms)}, " +
                                "materials=${fmtLatency(assets.materials.decodeCount, assets.materials.decodeAvgMs, assets.materials.decodeP50Ms, assets.materials.decodeP95Ms)}, " +
                                "sculpts=${fmtLatency(assets.sculpts.decodeCount, assets.sculpts.decodeAvgMs, assets.sculpts.decodeP50Ms, assets.sculpts.decodeP95Ms)}",
                        )}",
                    )
                    appendLine(
                        "- ${BugReportSanitizer.sanitize(
                            "httpFetch: textures=${fmtLatency(assets.textures.httpFetchCount, assets.textures.httpFetchAvgMs, assets.textures.httpFetchP50Ms, assets.textures.httpFetchP95Ms)}, " +
                                "meshes=${fmtLatency(assets.meshes.httpFetchCount, assets.meshes.httpFetchAvgMs, assets.meshes.httpFetchP50Ms, assets.meshes.httpFetchP95Ms)}, " +
                                "materials=${fmtLatency(assets.materials.httpFetchCount, assets.materials.httpFetchAvgMs, assets.materials.httpFetchP50Ms, assets.materials.httpFetchP95Ms)}, " +
                                "sculpts=${fmtLatency(assets.sculpts.httpFetchCount, assets.sculpts.httpFetchAvgMs, assets.sculpts.httpFetchP50Ms, assets.sculpts.httpFetchP95Ms)}",
                        )}",
                    )
                }
                val evictedMb = "%.2f".format(
                    java.util.Locale.US,
                    ctxSnapshot.gpuTextureEvictedBytes / (1024.0 * 1024.0),
                )
                appendLine(
                    "- ${BugReportSanitizer.sanitize(
                        "vramTextureEvictions=${ctxSnapshot.gpuTextureEvictions}, " +
                            "vramTextureEvictedMb=${evictedMb}MB (${ctxSnapshot.gpuTextureEvictedBytes} bytes)",
                    )}",
                )
                appendLine()
            }
            appendLine("## Recent Breadcrumbs (${recentCrumbs.size})")
            if (recentCrumbs.isEmpty()) {
                appendLine("- None recorded in current session.")
            } else {
                for (crumb in recentCrumbs) {
                    appendLine(
                        "- [${crumb.timestampMs}] (${crumb.category}) " +
                            BugReportSanitizer.sanitize(crumb.message),
                    )
                }
            }
        }
    val result = exportMarkdown(ctx, fileName, markdown)
    if (result is BugReportSaveResult.Saved) {
        _lastDownloadsExport.value =
            saveMessage(
                ctx,
                ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_SAVE_RESULT_SAVED_SESSION_LOG),
                "Saved session log to ${result.locationLabel}",
                result.locationLabel,
            )
        Log.i(AutoBugReporter.TAG, "Exported session log to ${result.locationLabel}")
    }
    return result
}

/** Creates a manual sanitized bug report and immediately saves it to Downloads. */
internal fun AutoBugReporter.createAndSaveManualReportToDownloadsImpl(
    ctx: Context?,
    summary: String,
    notes: String,
    sceneReportMarkdown: String = "",
    sceneReportJson: String = "",
    sceneObjectCount: Int = 0,
    sceneDrawnCount: Int = 0,
    snapshotJpegBytes: ByteArray? = null,
    snapshotWidthPx: Int = 0,
    snapshotHeightPx: Int = 0,
    snapshotMimeType: String? = null,
    snapshotThumbnailDataUri: String? = null,
): Pair<BugReport, BugReportSaveResult> {
    val cleanNotes = notes.trim()
    val created =
        buildOrCaptureUserFeedbackReport(
            summary = summary,
            cleanNotes = cleanNotes,
            sceneReportMarkdown = sceneReportMarkdown,
            sceneReportJson = sceneReportJson,
            sceneObjectCount = sceneObjectCount,
            sceneDrawnCount = sceneDrawnCount,
            snapshotJpegBytes = snapshotJpegBytes,
            snapshotWidthPx = snapshotWidthPx,
            snapshotHeightPx = snapshotHeightPx,
            snapshotMimeType = snapshotMimeType,
            snapshotThumbnailDataUri = snapshotThumbnailDataUri,
        )
    val result = saveReportToDownloads(ctx = ctx, report = created, additionalNotes = cleanNotes)
    return created to result
}

internal fun AutoBugReporter.exportMarkdown(
    ctx: Context?,
    fileName: String,
    markdown: String,
): BugReportSaveResult {
    downloadsExporter?.let { exporter ->
        return exporter.invoke(ctx, fileName, markdown)
    }
    if (ctx == null) {
        return BugReportSaveResult.Failed(
            saveMessage(
                ctx,
                ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_SAVE_RESULT_CONTEXT_UNAVAILABLE),
                "Android context unavailable for Downloads export.",
            ),
        )
    }
    return BugReportExporter.saveMarkdownToDownloads(ctx, fileName, markdown)
}

internal fun AutoBugReporter.exportBinary(
    ctx: Context?,
    fileName: String,
    bytes: ByteArray,
    mimeType: String,
): BugReportSaveResult {
    binaryDownloadsExporter?.let { exporter ->
        return exporter.invoke(ctx, fileName, bytes, mimeType)
    }
    if (ctx == null) {
        return BugReportSaveResult.Failed(
            saveMessage(
                ctx,
                ViewerHostBridge.stringRes(ViewerHostStringKey.SHELL_BUG_REPORT_SAVE_RESULT_CONTEXT_UNAVAILABLE_BINARY),
                "Android context unavailable for binary Downloads export.",
            ),
        )
    }
    return BugReportExporter.saveBytesToDownloads(ctx, fileName, bytes, mimeType)
}

internal fun AutoBugReporter.autoSaveReportToDownloadsAsync(report: BugReport) {
    if (!autoSaveToDownloadsEnabled.value) return
    val shouldExport =
        synchronized(storeLock) {
            autoExportedReportIds.add(report.id)
        }
    if (!shouldExport) return
    scope.launch {
        val result =
            saveReportToDownloads(
                ctx = context,
                report = report,
                markAsReviewed = false,
            )
        if (result is BugReportSaveResult.Failed) {
            Log.w(AutoBugReporter.TAG, "Auto-save to Downloads skipped/failed for ${report.fingerprint}: ${result.reason}")
        }
    }
}

/**
 * Export a sanitized Markdown bug report (plus companion snapshot JPEG if attached)
 * via FileProvider share sheet.
 */
internal fun AutoBugReporter.shareReportImpl(
    ctx: Context,
    report: BugReport,
): Boolean {
    val clean = BugReportSanitizer.sanitizeReport(report)
    val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
    val _ = AutoBugReporter.sweepExpiredSharedExports(dir)
    val mdFile = File(dir, "linkpoint-bug-${clean.fingerprint}.md")
    val markdown = BugReportFormatter.toMarkdown(clean)
    mdFile.writeText(markdown)
    val mdUri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", mdFile)

    val snapSrc = snapshotFileFor(clean)
    val snapUri: Uri? =
        if (snapSrc != null) {
            val snapCopy = File(dir, "linkpoint-bug-${clean.fingerprint}-snapshot.jpg")
            runCatching {
                snapSrc.copyTo(snapCopy, overwrite = true)
                FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", snapCopy)
            }.getOrNull()
        } else {
            null
        }
    val sceneJsonUri: Uri? =
        if (clean.sceneReportJson.isNotBlank()) {
            val jsonFile = File(dir, "linkpoint-bug-${clean.fingerprint}-scene.json")
            runCatching {
                jsonFile.writeText(clean.sceneReportJson)
                FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", jsonFile)
            }.getOrNull()
        } else {
            null
        }

    val activity = ctx.findActivity()
    val launchCtx = activity ?: ctx
    val chooser =
        AutoBugReporter.buildShareReportChooserIntent(
            ctx = launchCtx,
            title = clean.title,
            markdownPreview = markdown.take(2000),
            mdUri = mdUri,
            snapUri = snapUri,
            addNewTaskFlag = activity == null,
            sceneJsonUri = sceneJsonUri,
        )
    val launched =
        runCatching {
            launchCtx.startActivity(chooser)
            true
        }.onFailure { err ->
            Log.w(AutoBugReporter.TAG, "Failed to launch bug report share chooser", err)
        }.getOrDefault(false)
    if (launched) {
        markReviewed(clean.id)
    }
    return launched
}

internal fun AutoBugReporter.copyReportToClipboardImpl(
    ctx: Context,
    report: BugReport,
) {
    copyTextToClipboard(ctx, "Linkpoint Bug Report", BugReportFormatter.toMarkdown(report))
}

/** Copies sanitized diagnostic Markdown to the clipboard without creating or uploading a [BugReport]. */
internal fun AutoBugReporter.copyDiagnosticMarkdownToClipboardImpl(
    ctx: Context,
    label: String,
    markdown: String,
) {
    copyTextToClipboard(ctx, label, markdown)
}

internal fun AutoBugReporter.copyTextToClipboard(
    ctx: Context,
    label: String,
    text: String,
) {
    try {
        val cm = ctx.getSystemService(ClipboardManager::class.java) ?: return
        val clip =
            SensitiveClipboard.newPlainText(
                label = label,
                text = BugReportSanitizer.sanitize(text),
                isSensitive = true,
            )
        cm.setPrimaryClip(clip)
    } catch (_: Throwable) {
        // Clipboard access may fail on headless/restricted contexts.
    }
}

internal fun AutoBugReporter.launchBrowserUrl(
    ctx: Context,
    url: String,
): Boolean = runCatching {
    val activity = ctx.findActivity()
    val launchCtx = activity ?: ctx
    val intent = AutoBugReporter.buildBrowserViewIntent(url = url, addNewTaskFlag = activity == null)
    launchCtx.startActivity(intent)
    true
}.getOrDefault(false)
