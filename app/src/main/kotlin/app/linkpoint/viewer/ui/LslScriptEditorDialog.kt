package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Full-screen/adaptive LSL Script Editor IDE modal for reading, editing, syntax-highlighting,
 * resetting, toggling Running state, and saving/compiling scripts inside an in-world object.
 */
@Composable
fun LslScriptEditorDialog(
    host: ViewerHost,
    objectId: UUID,
    scriptItem: TaskInventoryItem,
    onDismiss: () -> Unit,
) {
    LslScriptEditorDialogContent(
        host = host,
        objectId = objectId,
        itemId = scriptItem.itemId,
        assetId = scriptItem.assetId,
        scriptName = scriptItem.name,
        onDismiss = onDismiss,
    )
}

/**
 * Full-screen/adaptive LSL Script Editor IDE modal for reading, editing, syntax-highlighting,
 * and saving/compiling LSL scripts stored in the resident's Inventory via `UpdateScriptAgent`.
 */
@Composable
fun LslScriptEditorDialog(
    host: ViewerHost,
    inventoryItem: InventoryItem,
    onDismiss: () -> Unit,
) {
    LslScriptEditorDialogContent(
        host = host,
        objectId = null,
        itemId = inventoryItem.id,
        assetId = inventoryItem.assetId,
        scriptName = inventoryItem.name,
        onDismiss = onDismiss,
    )
}

@Composable
private fun LslScriptEditorDialogContent(
    host: ViewerHost,
    objectId: UUID?,
    itemId: UUID,
    assetId: UUID?,
    scriptName: String,
    onDismiss: () -> Unit,
) {
    val isTaskScript = objectId != null
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val sessionState by host.session.state.collectAsState()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    val runningMap by host.session.scriptRunningStates.collectAsState()
    val runState = if (objectId != null) runningMap[objectId to itemId] else null

    var source by remember(itemId) { mutableStateOf("") }
    var loading by remember(itemId) { mutableStateOf(true) }
    var saving by remember(itemId) { mutableStateOf(false) }
    var isMono by remember(itemId) { mutableStateOf(runState?.mono ?: true) }
    var running by remember(itemId) { mutableStateOf(runState?.running ?: true) }
    var compileErrors by remember(itemId) { mutableStateOf<List<String>>(emptyList()) }
    var statusText by remember(itemId) { mutableStateOf<String?>(null) }

    LaunchedEffect(runState) {
        if (runState != null) {
            running = runState.running
            isMono = runState.mono
        }
    }

    LaunchedEffect(itemId, assetId, objectId) {
        if (objectId != null) {
            val _ = runConnectedSessionAction(host.session) {
                host.session.queryScriptRunning(objectId, itemId)
            }
        }
        val aid = assetId
        if (aid == null || (aid.mostSignificantBits == 0L && aid.leastSignificantBits == 0L)) {
            source = "// New LSL Script\ndefault\n{\n    state_entry()\n    {\n        llSay(0, \"Hello, Avatar!\");\n    }\n}\n"
            loading = false
            return@LaunchedEffect
        }
        loading = true
        val fetchResult = runCatching { host.session.fetchAssetText(aid, assetType = 10) }
        fetchResult
            .onSuccess { text ->
                source = text
                statusText = null
            }
            .onFailure { err ->
                if (err is CancellationException) throw err
                statusText = err.message ?: "Could not load script source"
                source = "// Could not download LSL source (${err.message ?: "error"})\n"
            }
        loading = false
    }

    val lslTransformation = remember(cs.primary, cs.secondary, cs.tertiary, cs.error) {
        LslSyntaxTransformation(
            keywordColor = cs.primary,
            eventColor = cs.secondary,
            builtinColor = cs.tertiary,
            stringColor = cs.secondary.copy(alpha = 0.9f),
            commentColor = cs.onSurfaceVariant.copy(alpha = 0.72f),
        )
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .systemBarsPadding()
                .imePadding()
                .padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 920.dp),
                shape = MaterialTheme.shapes.large,
                color = cs.surface,
                tonalElevation = 6.dp,
            ) {
                Column(Modifier.fillMaxSize()) {
                    // Header bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(cs.surfaceContainerHigh)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = scriptName,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                            )
                            val vmLabel = if (isMono) {
                                stringResource(R.string.world_lsl_script_editor_mono)
                            } else {
                                stringResource(R.string.world_lsl_script_editor_lsl2)
                            }
                            Text(
                                text = if (isTaskScript) {
                                    if (running) {
                                        stringResource(R.string.world_lsl_script_editor_status_running, vmLabel)
                                    } else {
                                        stringResource(R.string.world_lsl_script_editor_status_stopped, vmLabel)
                                    }
                                } else {
                                    stringResource(R.string.world_lsl_script_editor_status_inventory, vmLabel)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (!isTaskScript || running) cs.primary else cs.error,
                            )
                        }
                        if (objectId != null) {
                            ThemedChip(
                                selected = running,
                                enabled = isConnected,
                                onClick = {
                                    val next = !running
                                    if (runConnectedSessionAction(
                                            session = host.session,
                                            disconnectedMessage = disconnectedMsg,
                                            onDisconnected = { statusText = it },
                                        ) {
                                            host.session.setScriptRunning(objectId, itemId, next)
                                        }
                                    ) {
                                        running = next
                                    }
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (running) Icons.Filled.PlayArrow else Icons.Filled.Stop,
                                        contentDescription = if (running) {
                                            stringResource(R.string.world_lsl_script_editor_running)
                                        } else {
                                            stringResource(R.string.world_lsl_script_editor_stopped)
                                        },
                                    )
                                },
                                label = {
                                    Text(
                                        if (running) {
                                            stringResource(R.string.world_lsl_script_editor_running)
                                        } else {
                                            stringResource(R.string.world_lsl_script_editor_stopped)
                                        },
                                    )
                                },
                                modifier = Modifier.testTag("lsl_running_toggle"),
                            )
                        }
                        ThemedChip(
                            selected = isMono,
                            onClick = { isMono = !isMono },
                            label = {
                                Text(
                                    if (isMono) {
                                        stringResource(R.string.world_lsl_script_editor_mono)
                                    } else {
                                        stringResource(R.string.world_lsl_script_editor_lsl2)
                                    },
                                )
                            },
                            modifier = Modifier.testTag("lsl_mono_toggle"),
                        )
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).testTag("lsl_close_button"),
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.world_lsl_script_editor_close))
                        }
                    }

                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.6f))

                    if (!isConnected) {
                        SimulatorReconnectingBanner(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            testTag = "lsl_reconnecting_banner",
                        )
                    }

                    // Persistent label for the LSL source editor (WCAG 2.2 SC 3.3.2)
                    Text(
                        text = "LSL",
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(cs.surfaceContainerLow)
                            .padding(horizontal = 12.dp, vertical = 4.dp)
                            .testTag("lsl_source_label"),
                    )

                    // Code editor body with tabular line numbers
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .background(cs.surfaceContainerLowest),
                    ) {
                        if (loading) {
                            LinkpointLoadingState(
                                label = stringResource(R.string.world_lsl_script_editor_loading),
                                layout = LinkpointLoadingLayout.Block,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        } else {
                            val vScroll = rememberScrollState()
                            val hScroll = rememberScrollState()
                            val lineCount = remember(source) { maxOf(1, source.count { it == '\n' } + 1) }
                            val lineNumbersText = remember(lineCount) {
                                (1..lineCount).joinToString("\n")
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .verticalScroll(vScroll)
                                    .padding(vertical = 8.dp),
                            ) {
                                Text(
                                    text = lineNumbersText,
                                    style = TextStyle(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 13.sp,
                                        lineHeight = 19.sp,
                                        fontFeatureSettings = "tnum",
                                        color = cs.onSurfaceVariant.copy(alpha = 0.55f),
                                    ),
                                    modifier = Modifier
                                        .width(44.dp)
                                        .padding(horizontal = 8.dp),
                                )
                                Box(
                                    modifier = Modifier
                                        .width(1.dp)
                                        .fillMaxHeight()
                                        .background(cs.outlineVariant.copy(alpha = 0.4f)),
                                )
                                BasicTextField(
                                    value = source,
                                    onValueChange = { source = it },
                                    textStyle = TextStyle(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 13.sp,
                                        lineHeight = 19.sp,
                                        color = cs.onSurface,
                                    ),
                                    cursorBrush = SolidColor(cs.primary),
                                    visualTransformation = lslTransformation,
                                    modifier = Modifier
                                        .weight(1f)
                                        .horizontalScroll(hScroll)
                                        .padding(horizontal = 10.dp)
                                        .worldTextInputFocus(host.worldInput)
                                        .semantics {
                                            contentDescription = "LSL script source code"
                                        }
                                        .testTag("lsl_source_input"),
                                )
                            }
                        }
                    }

                    if (compileErrors.isNotEmpty() || !statusText.isNullOrBlank()) {
                        HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.6f))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 120.dp)
                                .verticalScroll(rememberScrollState())
                                .background(if (compileErrors.isNotEmpty()) cs.errorContainer.copy(alpha = 0.4f) else cs.surfaceContainerLow)
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                        ) {
                            statusText?.let {
                                Text(it, style = MaterialTheme.typography.labelMedium, color = cs.primary)
                            }
                            for (err in compileErrors) {
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    color = cs.error,
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = cs.outlineVariant.copy(alpha = 0.6f))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (objectId != null) {
                            ThemedButton(
                                enabled = isConnected,
                                onClick = {
                                    if (runConnectedSessionAction(
                                            session = host.session,
                                            disconnectedMessage = disconnectedMsg,
                                            onDisconnected = { statusText = it },
                                        ) {
                                            host.session.resetScript(objectId, itemId)
                                        }
                                    ) {
                                        statusText = "Script reset sent"
                                    }
                                },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("lsl_reset_button"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                                Text(stringResource(R.string.world_lsl_script_editor_reset))
                            }
                        }
                        ThemedButton(
                            enabled = isConnected && !saving && !loading,
                            onClick = {
                                if (!host.session.isConnected()) {
                                    statusText = disconnectedMsg
                                    return@ThemedButton
                                }
                                saving = true
                                compileErrors = emptyList()
                                statusText = "Compiling & uploading script…"
                                scope.launch {
                                    val saveResult = runCatching {
                                        if (objectId != null) {
                                            host.session.saveTaskScript(
                                                taskId = objectId,
                                                itemId = itemId,
                                                source = source,
                                                isMono = isMono,
                                                running = running,
                                            )
                                        } else {
                                            host.session.saveAgentScript(
                                                itemId = itemId,
                                                source = source,
                                                isMono = isMono,
                                            )
                                        }
                                    }
                                    saveResult.onSuccess { res ->
                                        compileErrors = res.errors
                                        statusText = when {
                                            res.compiled && isTaskScript && res.running -> "Compiled cleanly & running"
                                            res.compiled && isTaskScript -> "Compiled cleanly (stopped)"
                                            res.compiled -> "Compiled & saved to Inventory"
                                            else -> "Compile failed (${res.errors.size} error(s))"
                                        }
                                    }.onFailure { err ->
                                        if (err is CancellationException) throw err
                                        statusText = if (err is IllegalStateException) {
                                            disconnectedMsg
                                        } else {
                                            err.message ?: "Save failed"
                                        }
                                    }
                                    saving = false
                                }
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("lsl_save_compile_button"),
                        ) {
                            Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.padding(end = 6.dp))
                            Text(
                                if (saving) {
                                    stringResource(R.string.world_lsl_script_editor_saving)
                                } else {
                                    stringResource(R.string.world_lsl_script_editor_save_compile)
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

private class LslSyntaxTransformation(
    private val keywordColor: Color,
    private val eventColor: Color,
    private val builtinColor: Color,
    private val stringColor: Color,
    private val commentColor: Color,
) : VisualTransformation {
    override fun filter(text: AnnotatedString): TransformedText {
        val raw = text.text
        val styled = buildAnnotatedString {
            append(raw)
            // Comments: // line and /* block */
            for (m in COMMENT_REGEX.findAll(raw)) {
                addStyle(SpanStyle(color = commentColor), m.range.first, m.range.last + 1)
            }
            // String literals
            for (m in STRING_REGEX.findAll(raw)) {
                addStyle(SpanStyle(color = stringColor), m.range.first, m.range.last + 1)
            }
            // Keywords & types
            for (m in KEYWORD_REGEX.findAll(raw)) {
                addStyle(SpanStyle(color = keywordColor, fontWeight = FontWeight.SemiBold), m.range.first, m.range.last + 1)
            }
            // Standard LSL events
            for (m in EVENT_REGEX.findAll(raw)) {
                addStyle(SpanStyle(color = eventColor, fontWeight = FontWeight.SemiBold), m.range.first, m.range.last + 1)
            }
            // Built-in ll* / os* calls
            for (m in BUILTIN_REGEX.findAll(raw)) {
                addStyle(SpanStyle(color = builtinColor), m.range.first, m.range.last + 1)
            }
        }
        return TransformedText(styled, OffsetMapping.Identity)
    }

    companion object {
        private val COMMENT_REGEX = Regex("//[^\\n]*|/\\*.*?\\*/", setOf(RegexOption.DOT_MATCHES_ALL))
        private val STRING_REGEX = Regex("\"([^\"\\\\]|\\\\.)*\"")
        private val KEYWORD_REGEX = Regex("\\b(default|state|integer|float|string|key|vector|rotation|list|if|else|for|do|while|jump|return|TRUE|FALSE|NULL_KEY)\\b")
        private val EVENT_REGEX = Regex("\\b(state_entry|state_exit|touch_start|touch|touch_end|collision_start|collision|collision_end|listen|timer|on_rez|changed|attach|dataserver|http_response|link_message|money|run_time_permissions|control|sensor|no_sensor|moving_start|moving_end|object_rez)\\b")
        private val BUILTIN_REGEX = Regex("\\b(ll|os)[A-Z][A-Za-z0-9_]*\\b")
    }
}
