package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.net.TelemetryEntry
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.diagnostics.BugReportExporter
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocalEmbeddedInFloater
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ResponsiveScreenContainer
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedContainerOutlinedButtonBorder
import app.linkpoint.viewer.ui.components.themedContainerOutlinedButtonColors
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.Locale

enum class GridConsoleSeverity {
    INFO,
    WARN,
    ERROR,
}

data class GridConsoleCounts(
    val entries: Int,
    val info: Int,
    val warnings: Int,
    val errors: Int,
)

enum class GridConsoleEmptyState {
    NO_LOGS,
    ALL_SEVERITIES_OFF,
    QUERY_NO_MATCH,
    FILTER_NO_MATCH,
}

object GridConsoleLogic {
    val ALL_SEVERITIES: Set<GridConsoleSeverity> = GridConsoleSeverity.entries.toSet()

    fun severitiesForSubView(activeSubView: String): Set<GridConsoleSeverity> = if (activeSubView.equals("errors", ignoreCase = true)) {
        setOf(GridConsoleSeverity.ERROR)
    } else {
        ALL_SEVERITIES
    }

    fun classifySeverity(entry: TelemetryEntry): GridConsoleSeverity {
        val codeUpper = entry.code.uppercase()
        val catUpper = entry.category.uppercase()
        val msgUpper = entry.message.uppercase()
        return when {
            codeUpper.contains("ERROR") ||
                codeUpper.contains("FATAL") ||
                codeUpper.contains("FAIL") ||
                codeUpper.contains("EXHAUSTED") ||
                codeUpper.contains("CRASH") ||
                catUpper.contains("ERROR") -> GridConsoleSeverity.ERROR

            codeUpper.contains("WARN") ||
                codeUpper.contains("RETRY") ||
                codeUpper.contains("TIMEOUT") ||
                codeUpper.contains("OFFLINE") ||
                msgUpper.contains("WARN") -> GridConsoleSeverity.WARN

            else -> GridConsoleSeverity.INFO
        }
    }

    fun summarize(logs: List<TelemetryEntry>): GridConsoleCounts {
        var info = 0
        var warnings = 0
        var errors = 0
        for (entry in logs) {
            when (classifySeverity(entry)) {
                GridConsoleSeverity.INFO -> info++
                GridConsoleSeverity.WARN -> warnings++
                GridConsoleSeverity.ERROR -> errors++
            }
        }
        return GridConsoleCounts(
            entries = logs.size,
            info = info,
            warnings = warnings,
            errors = errors,
        )
    }

    fun filterLogs(
        logs: List<TelemetryEntry>,
        activeLevels: Set<GridConsoleSeverity>,
        query: String,
    ): List<TelemetryEntry> {
        if (activeLevels.isEmpty()) return emptyList()
        val q = query.trim()
        return logs.filter { log ->
            if (classifySeverity(log) !in activeLevels) {
                return@filter false
            }
            if (q.isEmpty()) {
                true
            } else {
                log.code.contains(q, ignoreCase = true) ||
                    log.category.contains(q, ignoreCase = true) ||
                    log.message.contains(q, ignoreCase = true) ||
                    (log.details?.entries?.any { (k, v) -> k.contains(q, ignoreCase = true) || v.contains(q, ignoreCase = true) } == true)
            }
        }
    }

    fun filterLogs(
        logs: List<TelemetryEntry>,
        activeSubView: String,
        query: String,
    ): List<TelemetryEntry> = filterLogs(
        logs = logs,
        activeLevels = severitiesForSubView(activeSubView),
        query = query,
    )

    fun countBufferedSincePause(
        liveLogs: List<TelemetryEntry>,
        pausedSnapshot: List<TelemetryEntry>,
    ): Int {
        if (liveLogs.isEmpty()) return 0
        val pausedHeadId = pausedSnapshot.firstOrNull()?.id ?: return liveLogs.size
        val headIndex = liveLogs.indexOfFirst { it.id == pausedHeadId }
        return if (headIndex >= 0) headIndex else liveLogs.size
    }

    fun resolveEmptyState(
        totalLogs: Int,
        activeLevels: Set<GridConsoleSeverity>,
        query: String,
    ): GridConsoleEmptyState = when {
        totalLogs == 0 -> GridConsoleEmptyState.NO_LOGS
        activeLevels.isEmpty() -> GridConsoleEmptyState.ALL_SEVERITIES_OFF
        query.isNotBlank() && activeLevels.size == GridConsoleSeverity.entries.size -> GridConsoleEmptyState.QUERY_NO_MATCH
        else -> GridConsoleEmptyState.FILTER_NO_MATCH
    }

    @StringRes
    fun severityLabelRes(severity: GridConsoleSeverity): Int = when (severity) {
        GridConsoleSeverity.INFO -> ViewerResourceBridge.stringResByName("dest_grid_console_severity_info", "INFO")
        GridConsoleSeverity.WARN -> ViewerResourceBridge.stringResByName("dest_grid_console_severity_warn", "WARN")
        GridConsoleSeverity.ERROR -> ViewerResourceBridge.stringResByName("dest_grid_console_severity_error", "ERROR")
    }

    fun formatDisplayTimestamp(
        timestamp: String,
        zoneId: ZoneId = ZoneId.systemDefault(),
        locale: Locale = LocaleFormatters.defaultLocale(),
    ): String {
        val trimmed = timestamp.trim()
        if (trimmed.isEmpty()) return ""
        val instant = runCatching { Instant.parse(trimmed) }
            .recoverCatching { OffsetDateTime.parse(trimmed).toInstant() }
            .getOrNull()
            ?: return trimmed
        return LocaleFormatters.isolateLtr(
            LocaleFormatters.formatLocalizedTime(
                timestampMs = instant.toEpochMilli(),
                zoneId = zoneId,
                locale = locale,
            ),
            locale = locale,
        )
    }

    fun formatLogsForExport(logs: List<TelemetryEntry>): String = logs.joinToString("\n") { log ->
        val level = classifySeverity(log).name
        "[${log.timestamp}] [$level] [${log.code}] ${log.message}${log.details?.let { " $it" } ?: ""}"
    }

    fun exportLogsToDownloads(
        context: Context,
        content: String,
        fileName: String = "grid-console-${System.currentTimeMillis()}.log",
    ): String {
        val resolver = context.contentResolver
        val relativePath = "${Environment.DIRECTORY_DOWNLOADS}/${BugReportExporter.DOWNLOADS_SUBFOLDER}"
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            put(MediaStore.Downloads.RELATIVE_PATH, relativePath)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val insertedUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException(context.getString(ViewerResourceBridge.stringResByName("dest_grid_console_export_create_failed", "MediaStore declined creating %1\$s in Downloads."), fileName))
        try {
            resolver.openOutputStream(insertedUri)?.use { out ->
                out.write(content.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: throw IOException(context.getString(ViewerResourceBridge.stringResByName("dest_grid_console_export_open_failed", "Could not open Downloads output stream for %1\$s."), fileName))
            val publishValues = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(insertedUri, publishValues, null, null)
            return "$relativePath/$fileName"
        } catch (t: Throwable) {
            val _ = runCatching { resolver.delete(insertedUri, null, null) }
            throw t
        }
    }

    suspend fun runDownloadExport(
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        export: () -> String,
        formatSuccess: (String) -> String,
        formatFailure: (String) -> String,
        unknownError: String = "Unknown error",
        mapError: (Throwable) -> String = { unknownError },
    ): String {
        val result = withContext(ioDispatcher) {
            runCatching { export() }
        }
        result.exceptionOrNull()?.let { error ->
            if (error is CancellationException) throw error
        }
        return result.fold(
            onSuccess = { exportedPath -> formatSuccess(exportedPath) },
            onFailure = { error -> formatFailure(mapError(error)) },
        )
    }
}

/**
 * Dedicated developer Grid Console screen displaying live telemetry logs from
 * `host.errorRecoveryManager.telemetryLogs` with interactive `ALL`/`INFO`/`WARN`/`ERROR`
 * severity toggles, `PAUSE`/`RESUME` scroll freeze with buffered-entry feedback, live tail
 * auto-scroll, contextual empty-state filter recovery, and `COPY`, `DOWNLOAD`, and `CLEAR` actions.
 */
@Composable
fun GridConsoleScreen(
    host: ViewerHost,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val telemetryLogs by host.errorRecoveryManager.telemetryLogs.collectAsStateWithLifecycle()
    val subViewSelections by host.subViews.activeSubViews.collectAsStateWithLifecycle()
    val activeSubView = subViewSelections[ScreenSubViewRegistry.SCREEN_GRID_CONSOLE] ?: "all"
    var activeLevels by remember { mutableStateOf(GridConsoleLogic.severitiesForSubView(activeSubView)) }
    var filterQuery by remember { mutableStateOf("") }
    var isPaused by remember { mutableStateOf(false) }
    var pausedSnapshot by remember { mutableStateOf<List<TelemetryEntry>>(emptyList()) }
    var actionNotice by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(activeSubView) {
        activeLevels = GridConsoleLogic.severitiesForSubView(activeSubView)
    }

    val displayedLogs = if (isPaused) pausedSnapshot else telemetryLogs
    val counts = remember(displayedLogs) { GridConsoleLogic.summarize(displayedLogs) }
    val filtered = remember(displayedLogs, activeLevels, filterQuery) {
        GridConsoleLogic.filterLogs(displayedLogs, activeLevels, filterQuery)
    }
    val bufferedWhilePaused = remember(isPaused, telemetryLogs, pausedSnapshot) {
        if (isPaused) {
            GridConsoleLogic.countBufferedSincePause(telemetryLogs, pausedSnapshot)
        } else {
            0
        }
    }
    val latestDisplayedId = filtered.firstOrNull()?.id

    LaunchedEffect(isPaused, latestDisplayedId) {
        if (!isPaused && latestDisplayedId != null) {
            listState.scrollToItem(0)
        }
    }

    val allSelected = activeLevels.size == GridConsoleSeverity.entries.size
    val infoSelected = GridConsoleSeverity.INFO in activeLevels
    val warnSelected = GridConsoleSeverity.WARN in activeLevels
    val errorSelected = GridConsoleSeverity.ERROR in activeLevels

    val inactiveChipBg = cs.surfaceContainerHigh
    val inactiveChipFg = ColorContrast.bestOnColor(
        container = inactiveChipBg,
        preferred = cs.onSurfaceVariant,
        alternate = cs.onSurface,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    val allChipFg = ColorContrast.bestOnColor(
        container = cs.primary,
        preferred = cs.onPrimary,
        alternate = cs.scrim,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    val infoChipFg = ColorContrast.bestOnColor(
        container = lp.ok,
        preferred = cs.onPrimaryContainer,
        alternate = cs.scrim,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    val warnChipFg = ColorContrast.bestOnColor(
        container = lp.warn,
        preferred = cs.onPrimaryContainer,
        alternate = cs.scrim,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    val errorChipFg = ColorContrast.bestOnColor(
        container = cs.error,
        preferred = cs.onError,
        alternate = cs.scrim,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    val hasShellOverlayBottom = LocalShellOverlayInsets.current.calculateBottomPadding() > 0.dp
    val screenPadding = LocalLinkpointLook.current.densityTokens.screenPadding
    val embeddedInFloater = LocalEmbeddedInFloater.current
    ResponsiveScreenContainer(
        modifier = modifier.fillMaxSize().testTag("grid_console_screen"),
        maxWidth = 760.dp,
        contentPadding = when {
            embeddedInFloater -> PaddingValues(0.dp)
            hasShellOverlayBottom -> PaddingValues(start = screenPadding, top = screenPadding, end = screenPadding)
            else -> null
        },
    ) {
        ThemedToolPanel(
            title = viewerStringResource("dest_grid_console_title", "Grid Console"),
            subtitle = viewerPluralStringResource("dest_grid_console_subtitle", "Live telemetry log (%1\$d entry)", "Live telemetry log (%1\$d entries)", filtered.size, filtered.size),
            accentColor = cs.primary,
            embeddedInFloater = embeddedInFloater,
            modifier = Modifier.fillMaxSize(),
        ) {
            val copiedNoticeTemplate = viewerPluralStringResource("dest_grid_console_copied_notice", "Copied %1\$d log entry to clipboard", "Copied %1\$d log entries to clipboard", filtered.size, filtered.size)
            val clearedNoticeText = viewerStringResource("dest_grid_console_cleared_notice", "Cleared console telemetry logs")
            val pauseButtonLabel = when {
                !isPaused -> viewerStringResource("dest_grid_console_pause", "PAUSE")

                bufferedWhilePaused > 0 -> viewerPluralStringResource(
                    "dest_grid_console_resume_buffered",
                    "RESUME (+%1\$d new)",
                    "RESUME (+%1\$d new)",
                    bufferedWhilePaused,
                    bufferedWhilePaused,
                )

                else -> viewerStringResource("dest_grid_console_resume", "RESUME")
            }
            val look = LocalLinkpointLook.current
            val monoFontFamily = look.monoFontFamily
            val controlExtraSpacing = (look.densityTokens.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)

            val unifiedScroll = LocalCompactChromeUnifiedScroll.current
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (unifiedScroll) Modifier.heightIn(max = 360.dp) else Modifier.weight(1f))
                    .testTag("grid_console_log_list"),
                contentPadding = if (hasShellOverlayBottom) {
                    PaddingValues(bottom = screenPadding).withShellOverlayBottom()
                } else {
                    PaddingValues()
                },
                verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
            ) {
                item(key = "grid_console_severity_chips") {
                    ThemedFlowActionRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = controlExtraSpacing),
                        horizontalSpacing = 6.dp,
                        verticalSpacing = 6.dp,
                    ) {
                        GridConsoleSeverityToggleChip(
                            label = viewerStringResource("dest_grid_console_all_count", "ALL: %1\$d", counts.entries),
                            selected = allSelected,
                            activeContainerColor = cs.primary,
                            activeContentColor = allChipFg,
                            inactiveContainerColor = inactiveChipBg,
                            inactiveContentColor = inactiveChipFg,
                            testTag = "grid_console_entries_counter",
                            onClick = {
                                activeLevels = GridConsoleLogic.ALL_SEVERITIES
                                host.subViews.select(ScreenSubViewRegistry.SCREEN_GRID_CONSOLE, "all")
                            },
                        )
                        GridConsoleSeverityToggleChip(
                            label = viewerStringResource("dest_grid_console_info_count", "INFO: %1\$d", counts.info),
                            selected = infoSelected,
                            activeContainerColor = lp.ok,
                            activeContentColor = infoChipFg,
                            inactiveContainerColor = inactiveChipBg,
                            inactiveContentColor = inactiveChipFg,
                            testTag = "grid_console_info_counter",
                            onClick = {
                                activeLevels = if (infoSelected) {
                                    activeLevels - GridConsoleSeverity.INFO
                                } else {
                                    activeLevels + GridConsoleSeverity.INFO
                                }
                            },
                        )
                        GridConsoleSeverityToggleChip(
                            label = viewerStringResource("dest_grid_console_warn_count", "WARN: %1\$d", counts.warnings),
                            selected = warnSelected,
                            activeContainerColor = lp.warn,
                            activeContentColor = warnChipFg,
                            inactiveContainerColor = inactiveChipBg,
                            inactiveContentColor = inactiveChipFg,
                            testTag = "grid_console_warn_counter",
                            onClick = {
                                activeLevels = if (warnSelected) {
                                    activeLevels - GridConsoleSeverity.WARN
                                } else {
                                    activeLevels + GridConsoleSeverity.WARN
                                }
                            },
                        )
                        GridConsoleSeverityToggleChip(
                            label = viewerStringResource("dest_grid_console_errors_count", "ERRORS: %1\$d", counts.errors),
                            selected = errorSelected,
                            activeContainerColor = cs.error,
                            activeContentColor = errorChipFg,
                            inactiveContainerColor = inactiveChipBg,
                            inactiveContentColor = inactiveChipFg,
                            testTag = "grid_console_errors_counter",
                            onClick = {
                                activeLevels = if (errorSelected) {
                                    activeLevels - GridConsoleSeverity.ERROR
                                } else {
                                    activeLevels + GridConsoleSeverity.ERROR
                                }
                            },
                        )
                    }
                }

                item(key = "grid_console_filter_input") {
                    ThemedSearchTextField(
                        value = filterQuery,
                        onValueChange = { filterQuery = it },
                        leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                        label = { Text(viewerStringResource("dest_grid_console_filter_label", "Filter telemetry logs")) },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = controlExtraSpacing)
                            .worldTextInputFocus(host.worldInput)
                            .testTag("grid_console_filter_input"),
                    )
                }

                item(key = "grid_console_actions") {
                    ThemedFlowActionRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = controlExtraSpacing),
                        horizontalSpacing = 8.dp,
                        verticalSpacing = 6.dp,
                    ) {
                        ThemedButton(
                            onClick = {
                                if (isPaused) {
                                    isPaused = false
                                    pausedSnapshot = emptyList()
                                } else {
                                    pausedSnapshot = telemetryLogs
                                    isPaused = true
                                }
                            },
                            checked = isPaused,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_console_pause_button"),
                            variant = if (isPaused) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                        ) {
                            Icon(
                                imageVector = if (isPaused) LinkpointIcons.Media.Play else LinkpointIcons.Media.Pause,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                            Text(pauseButtonLabel)
                        }
                        ThemedButton(
                            enabled = filtered.isNotEmpty(),
                            onClick = {
                                val text = GridConsoleLogic.formatLogsForExport(filtered)
                                scope.launch {
                                    clipboard.setClipEntry(
                                        ClipData.newPlainText(context.getString(ViewerResourceBridge.stringResByName("shell_grid_console_logs_clipboard_label", "Grid Console Logs")), text).toClipEntry(),
                                    )
                                    actionNotice = copiedNoticeTemplate
                                }
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_console_copy_button"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Icon(LinkpointIcons.Action.Copy, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                            Text(viewerStringResource("dest_grid_console_copy", "COPY"))
                        }
                        ThemedButton(
                            enabled = filtered.isNotEmpty(),
                            onClick = {
                                val text = GridConsoleLogic.formatLogsForExport(filtered)
                                scope.launch {
                                    actionNotice = GridConsoleLogic.runDownloadExport(
                                        export = { GridConsoleLogic.exportLogsToDownloads(context, text) },
                                        formatSuccess = { exportedPath ->
                                            context.getString(ViewerResourceBridge.stringResByName("dest_grid_console_downloaded_notice", "Exported logs to %1\$s"), exportedPath)
                                        },
                                        formatFailure = { reason ->
                                            context.getString(ViewerResourceBridge.stringResByName("dest_grid_console_download_failed_notice", "Failed to export logs: %1\$s"), reason)
                                        },
                                        unknownError = context.getString(ViewerResourceBridge.stringResByName("dest_grid_console_export_unknown_error", "Unknown error")),
                                        mapError = { err ->
                                            err.toUserFacingError(
                                                context = context,
                                                fallbackResId = ViewerResourceBridge.stringResByName("dest_grid_console_export_unknown_error", "Unknown error"),
                                                logTag = "GridConsole",
                                            )
                                        },
                                    )
                                }
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_console_download_button"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) {
                            Icon(LinkpointIcons.Action.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                            Text(viewerStringResource("dest_grid_console_download", "DOWNLOAD"))
                        }
                        val clearEnabled = telemetryLogs.isNotEmpty() || displayedLogs.isNotEmpty()
                        ThemedButton(
                            enabled = clearEnabled,
                            onClick = {
                                host.errorRecoveryManager.clearTelemetry()
                                isPaused = false
                                pausedSnapshot = emptyList()
                                actionNotice = clearedNoticeText
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("grid_console_clear_button"),
                            variant = ThemedButtonVariant.OUTLINED,
                            colors = themedContainerOutlinedButtonColors(contentColor = cs.error),
                            border = themedContainerOutlinedButtonBorder(
                                borderColor = cs.error,
                                enabled = clearEnabled,
                            ),
                        ) {
                            Icon(LinkpointIcons.Action.ClearList, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                            Text(viewerStringResource("dest_grid_console_clear", "CLEAR"))
                        }
                    }
                }

                actionNotice?.let { notice ->
                    item(key = "grid_console_action_notice") {
                        Text(
                            text = notice,
                            style = MaterialTheme.typography.labelSmall,
                            color = cs.primary,
                            modifier = Modifier
                                .padding(bottom = controlExtraSpacing)
                                .linkpointPoliteStatus()
                                .testTag("grid_console_action_notice"),
                        )
                    }
                }

                if (filtered.isEmpty()) {
                    item(key = "grid_console_empty_card") {
                        val emptyState = GridConsoleLogic.resolveEmptyState(
                            totalLogs = displayedLogs.size,
                            activeLevels = activeLevels,
                            query = filterQuery,
                        )
                        val emptyMessage = when (emptyState) {
                            GridConsoleEmptyState.NO_LOGS -> {
                                val isErrorsSubView = activeSubView.equals("errors", ignoreCase = true)
                                stringResource(
                                    if (isErrorsSubView) {
                                        ViewerResourceBridge.stringResByName("dest_grid_console_errors_empty", "No error telemetry entries recorded.")
                                    } else {
                                        ViewerResourceBridge.stringResByName("dest_grid_console_empty", "No telemetry log entries recorded yet.")
                                    },
                                )
                            }

                            GridConsoleEmptyState.ALL_SEVERITIES_OFF -> viewerStringResource(
                                "dest_grid_console_empty_all_severities_off",
                                "All severity filters are off. Enable a level or clear filters to view buffered logs.",
                            )

                            GridConsoleEmptyState.QUERY_NO_MATCH -> viewerStringResource(
                                "dest_grid_console_empty_query_no_match",
                                "No buffered logs match \"%1\$s\".",
                                filterQuery.trim(),
                            )

                            GridConsoleEmptyState.FILTER_NO_MATCH -> viewerStringResource(
                                "dest_grid_console_empty_filter_no_match",
                                "No buffered logs match the active severity and search filters.",
                            )
                        }
                        val isNoLogs = emptyState == GridConsoleEmptyState.NO_LOGS
                        LinkpointStateBlock(
                            kind = StateBlockKind.EMPTY,
                            title = stringResource(
                                if (isNoLogs) {
                                    ViewerResourceBridge.stringResByName("dest_grid_console_empty_title", "No Telemetry Logs")
                                } else {
                                    ViewerResourceBridge.stringResByName("dest_grid_console_no_match_title", "No Matching Logs")
                                },
                            ),
                            message = emptyMessage,
                            icon = if (isNoLogs) {
                                LinkpointIcons.System.DebugConsole
                            } else {
                                LinkpointIcons.Status.NoResults
                            },
                            actionLabel = if (!isNoLogs) {
                                viewerStringResource("dest_grid_console_clear_filter", "CLEAR FILTER")
                            } else {
                                null
                            },
                            onAction = if (!isNoLogs) {
                                {
                                    activeLevels = GridConsoleLogic.ALL_SEVERITIES
                                    filterQuery = ""
                                    host.subViews.select(ScreenSubViewRegistry.SCREEN_GRID_CONSOLE, "all")
                                }
                            } else {
                                null
                            },
                            scrollable = false,
                            primaryActionTestTag = "grid_console_clear_filter_button",
                            messageTestTag = "grid_console_empty",
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                } else {
                    items(filtered, key = { it.id }) { log ->
                        val severity = GridConsoleLogic.classifySeverity(log)
                        val rowColor = when (severity) {
                            GridConsoleSeverity.ERROR -> cs.error
                            GridConsoleSeverity.WARN -> lp.warn
                            GridConsoleSeverity.INFO -> lp.ok
                        }
                        val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
                        val severityLabel = stringResource(GridConsoleLogic.severityLabelRes(severity))
                        val formattedTime = GridConsoleLogic.formatDisplayTimestamp(log.timestamp, locale = activeLocale)
                        val messageBody = "${log.message}${log.details?.let { " $it" } ?: ""}"
                        val monoLabelStyle = MaterialTheme.typography.labelSmall.copy(fontFamily = monoFontFamily)
                        val rowDensity = LocalLinkpointDensity.current
                        val stackMessageBelow = currentEffectiveFontScale() >= 1.5f

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("grid_console_log_row_${log.id}")
                                .background(cs.background),
                        ) {
                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = rowDensity.listSpacing, vertical = rowDensity.compactSpacing),
                            ) {
                                val useStackedLayout = shouldUseStackedDestinationCard(
                                    containerWidth = maxWidth,
                                    stackMessageBelow = stackMessageBelow,
                                )
                                if (useStackedLayout) {
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(rowDensity.microSpacing),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(rowDensity.itemSpacing),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            if (formattedTime.isNotEmpty()) {
                                                // Weight-capped so a long timestamp
                                                // ellipsizes instead of starving the
                                                // severity badge below its 52dp min.
                                                Text(
                                                    text = "[$formattedTime]",
                                                    style = monoLabelStyle,
                                                    color = cs.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                    softWrap = false,
                                                    modifier = Modifier.weight(1f, fill = false),
                                                )
                                            }
                                            Text(
                                                text = severityLabel,
                                                style = monoLabelStyle.copy(fontWeight = FontWeight.Bold),
                                                color = rowColor,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                softWrap = false,
                                                modifier = Modifier.widthIn(min = 52.dp),
                                            )
                                            Text(
                                                text = log.code,
                                                style = monoLabelStyle,
                                                color = cs.primary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        Text(
                                            text = messageBody,
                                            style = monoLabelStyle,
                                            color = cs.onSurface,
                                            modifier = Modifier.fillMaxWidth(),
                                        )
                                    }
                                } else {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(rowDensity.itemSpacing),
                                        verticalAlignment = Alignment.Top,
                                    ) {
                                        if (formattedTime.isNotEmpty()) {
                                            Text(
                                                text = "[$formattedTime]",
                                                style = monoLabelStyle,
                                                color = cs.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                softWrap = false,
                                            )
                                        }
                                        Text(
                                            text = severityLabel,
                                            style = monoLabelStyle.copy(fontWeight = FontWeight.Bold),
                                            color = rowColor,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            softWrap = false,
                                            modifier = Modifier.widthIn(min = 52.dp),
                                        )
                                        Text(
                                            text = log.code,
                                            style = monoLabelStyle,
                                            color = cs.primary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            softWrap = false,
                                        )
                                        Text(
                                            text = messageBody,
                                            style = monoLabelStyle,
                                            color = cs.onSurface,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                            }
                            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                        }
                    }
                }
            }
        }
    }
}
