package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ScriptDebugEntry
import app.linkpoint.core.model.ScriptDebugMessageKind
import app.linkpoint.core.model.ScriptDebugObjectGroup
import app.linkpoint.core.model.ScriptDebugState
import app.linkpoint.core.net.ChatType
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.data.LslChannelMacro
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.metadataFontSize
import app.linkpoint.viewer.theme.metadataLineHeight
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.AccessibleAutoDismissEffect
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocalHingeSafeModalPaneMetrics
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableFocusController
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.rememberHingeSafeModalPaneMetrics
import app.linkpoint.viewer.ui.components.rememberMovableSlot
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.themedAudioCombinedClickable
import app.linkpoint.viewer.ui.components.themedAudioToggleable
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.world.shared.ProjectedScriptErrorBadge
import kotlinx.coroutines.flow.StateFlow
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Formats a script debug entry timestamp using the active locale's medium time style.
 */
fun formatScriptDebugTimestamp(
    timestampMs: Long,
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String = LocaleFormatters.formatLocalizedTime(
    timestampMs = timestampMs,
    zoneId = zoneId,
    locale = locale,
)

/**
 * Formats a region-space [Vec3] as rounded integer `(x, y, z)` coordinates for Script Debug tabs
 * and log headers.
 */
fun roundedScriptDebugCoords(position: Vec3): Triple<Int, Int, Int> = Triple(
    position.x.roundToInt(),
    position.y.roundToInt(),
    position.z.roundToInt(),
)

/**
 * Formats [entries] into a clipboard-ready multi-line log string.
 */
fun formatScriptDebugCopyPayload(
    entries: List<ScriptDebugEntry>,
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String = entries.joinToString("\n") { entry ->
    val ts = formatScriptDebugTimestamp(entry.timestampMs, zoneId, locale)
    if (entry.kind == ScriptDebugMessageKind.OUTBOUND_COMMAND) {
        val ch = entry.channel ?: 0
        "[$ts] ${entry.objectName} -> /$ch: ${entry.message}"
    } else {
        val (x, y, z) = roundedScriptDebugCoords(entry.position)
        "[$ts] ${entry.objectName} ($x, $y, $z): ${entry.message}"
    }
}

private enum class ScriptDebugKindFilter(
    val kind: ScriptDebugMessageKind?,
    val testTag: String,
) {
    ALL(null, "script_debug_filter_all"),
    ERRORS(ScriptDebugMessageKind.DEBUG_ERROR, "script_debug_filter_errors"),
    OWNER_SAY(ScriptDebugMessageKind.OWNER_SAY, "script_debug_filter_owner_say"),
    OBJECTS(ScriptDebugMessageKind.OBJECT_CHAT, "script_debug_filter_objects"),
    SENT(ScriptDebugMessageKind.OUTBOUND_COMMAND, "script_debug_filter_sent"),
}

private fun nextConsoleChatType(current: Int): Int = when (current) {
    ChatType.NORMAL -> ChatType.SHOUT
    ChatType.SHOUT -> ChatType.WHISPER
    else -> ChatType.NORMAL
}

/**
 * Unified docked Script & LSL Console sheet hosted inside `WorldScreen`'s `DOCKED_VIEWPORT`
 * container.
 *
 * Combines `DEBUG_CHANNEL` errors, `llOwnerSay`, object chat, and outbound LSL channel commands:
 * - `All (N)` tab plus one tab per source prim with name and rounded `(x, y, z)` coordinates
 * - Message-kind filter chips (`All`, `Errors`, `OwnerSay`, `Objects`, `Sent`)
 * - One-tap `Inspect`, `Mute`, `Copy`, and `Clear tab` / `Clear all`
 * - Timestamped monospace log list with kind-specific badges and per-line copy
 * - Persistent switches for `Mirror to local chat`, `Mirror object chat to local chat`, and `Clear on close`
 * - Horizontal saved macro strip (tap to send, long-press to delete, `+ Save` to pin)
 * - Bottom LSL channel command composer with editable signed integer channel, Whisper/Say/Shout
 *   selector, and per-channel Up/Down history recall
 */
@Composable
fun ScriptDebugConsoleSheet(
    state: ScriptDebugState,
    selectedObjectId: UUID?,
    onSelectObjectTab: (UUID?) -> Unit,
    canInspectObject: (UUID) -> Boolean,
    onInspectObject: (UUID) -> Unit,
    onMuteObject: (objectId: UUID, objectName: String) -> Unit,
    onClearObject: (UUID) -> Unit,
    onClearAll: () -> Unit,
    mirrorToLocalChat: Boolean,
    onToggleMirrorToLocalChat: (Boolean) -> Unit,
    clearOnClose: Boolean,
    onToggleClearOnClose: (Boolean) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    embeddedInSheet: Boolean = false,
    collapsedOverride: Boolean? = null,
    onToggleCollapsedOverride: (() -> Unit)? = null,
    onCopyText: ((String) -> Unit)? = null,
    mirrorObjectChatToLocalChat: Boolean = true,
    onToggleMirrorObjectChatToLocalChat: (Boolean) -> Unit = {},
    macros: List<LslChannelMacro> = emptyList(),
    onAddMacro: (label: String, channel: Int, payload: String, chatType: Int) -> Unit = { _, _, _, _ -> },
    onRemoveMacro: (String) -> Unit = {},
    onSendCommand: (channel: Int, payload: String, chatType: Int) -> Boolean = { _, _, _ -> false },
    canSendCommands: Boolean = true,
    initialChannel: Int = 1,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val context = LocalContext.current

    var localCollapsed by remember { mutableStateOf(false) }
    val collapsed = collapsedOverride ?: localCollapsed
    val toggleCollapsed = onToggleCollapsedOverride ?: { localCollapsed = !localCollapsed }

    var selectedKindFilter by remember { mutableStateOf(ScriptDebugKindFilter.ALL) }
    var activeChannel by remember { mutableIntStateOf(initialChannel) }
    var activeChatType by remember { mutableIntStateOf(ChatType.NORMAL) }
    var commandInput by remember { mutableStateOf("") }
    var lastSentPayload by remember { mutableStateOf("") }

    val channelHistory = state.historyForChannel(activeChannel)
    var historyIndex by remember(activeChannel, channelHistory.size) {
        mutableIntStateOf(channelHistory.size)
    }

    var showChannelDialog by remember { mutableStateOf(false) }
    var channelDraft by remember { mutableStateOf(activeChannel.toString()) }

    var showSaveMacroDialog by remember { mutableStateOf(false) }
    var macroLabelDraft by remember { mutableStateOf("") }
    var macroPayloadDraft by remember { mutableStateOf("") }

    var copiedFeedback by remember { mutableStateOf(false) }
    AccessibleAutoDismissEffect(
        key = copiedFeedback,
        active = copiedFeedback,
        baseTimeoutMs = 2_000L,
        containsText = true,
        containsControls = false,
        onDismiss = { copiedFeedback = false },
    )

    var macroDeletedFeedback by remember { mutableStateOf(false) }
    AccessibleAutoDismissEffect(
        key = macroDeletedFeedback,
        active = macroDeletedFeedback,
        baseTimeoutMs = 2_000L,
        containsText = true,
        containsControls = false,
        onDismiss = { macroDeletedFeedback = false },
    )

    val copyToClipboard: (String) -> Unit = { payload ->
        if (onCopyText != null) {
            onCopyText(payload)
        } else {
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm?.setPrimaryClip(ClipData.newPlainText(context.getString(FeatureWorldToolsR.string.shell_script_debug_clipboard_label), payload))
        }
        copiedFeedback = true
    }

    val submitCommand: () -> Unit = {
        val trimmed = commandInput.trim()
        if (canSendCommands && trimmed.isNotEmpty()) {
            val sent = onSendCommand(activeChannel, trimmed, activeChatType)
            if (sent) {
                lastSentPayload = trimmed
                commandInput = ""
                historyIndex = channelHistory.size + 1
            }
        }
    }

    val activeGroup: ScriptDebugObjectGroup? = remember(state.groups, selectedObjectId) {
        if (selectedObjectId == null) {
            null
        } else {
            state.groups.firstOrNull { it.objectId == selectedObjectId }
        }
    }
    val effectiveSelectedId: UUID? = activeGroup?.objectId
    val visibleEntries: List<ScriptDebugEntry> = remember(state, effectiveSelectedId, selectedKindFilter) {
        state.entriesFor(
            objectId = effectiveSelectedId,
            kind = selectedKindFilter.kind,
        ).asReversed()
    }

    BoxWithConstraints(modifier = modifier) {
        val effectiveFontScale = currentEffectiveFontScale()
        val hingeSafeMetrics = LocalHingeSafeModalPaneMetrics.current ?: rememberHingeSafeModalPaneMetrics()
        val effectiveMaxHeight = if (hingeSafeMetrics.isConstrained) {
            minOf(maxHeight, hingeSafeMetrics.paneHeightDp)
        } else {
            maxHeight
        }
        val useUnifiedScroll = LocalCompactChromeUnifiedScroll.current ||
            (
                constraints.hasBoundedHeight &&
                    shouldUseCompactScriptConsoleUnifiedScroll(
                        availableHeight = effectiveMaxHeight,
                        effectiveFontScale = effectiveFontScale,
                    )
                )
        ThemedToolPanel(
            title = stringResource(FeatureWorldToolsR.string.world_lsl_console_title),
            accentColor = lp.warn,
            onClose = onClose,
            closeTestTag = "script_debug_close_button",
            showBody = !collapsed,
            enableReaderTypographyToggle = true,
            compactBodyHeaderReserve = 420.dp,
            headerActionCount = 2,
            headerActions = {
                ThemedIconButton(
                    onClick = onClearAll,
                    enabled = state.entries.isNotEmpty(),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("script_debug_clear_all_button"),
                ) {
                    val stateTokens = rememberThemedControlStateTokens()
                    Icon(
                        imageVector = LinkpointIcons.Action.ClearAll,
                        contentDescription = stringResource(FeatureWorldToolsR.string.world_script_debug_action_clear_all_cd),
                        tint = if (state.entries.isNotEmpty()) cs.onSurfaceVariant else stateTokens.iconButtonDisabledContentColor,
                    )
                }
                ThemedToolPanelCollapseButton(
                    collapsed = collapsed,
                    onToggle = toggleCollapsed,
                    testTag = "script_debug_collapse_toggle",
                )
            },
            scrollableBody = useUnifiedScroll,
            embeddedInSheet = embeddedInSheet,
            fillHeight = !collapsed && !useUnifiedScroll,
            bodyPaddingOverride = PaddingValues(0.dp),
            bodySpacingOverride = 0.dp,
            modifier = Modifier.testTag("script_debug_console_sheet"),
        ) {
            val codeStyle = MaterialTheme.typography.bodySmall.copy(
                fontFamily = look.monoFontFamily,
            )
            val timestampBaseStyle = MaterialTheme.typography.labelSmall
            val timestampFontSize = metadataFontSize(timestampBaseStyle.fontSize)
            val timestampLineHeight = metadataLineHeight(timestampBaseStyle.fontSize, timestampBaseStyle.lineHeight)
            val lookDensity = look.densityTokens

            // Horizontal scrollable prim tab bar
            val tabOptions = buildList {
                add(
                    ThemedSegmentedOption<UUID?>(
                        value = null,
                        label = stringResource(FeatureWorldToolsR.string.world_script_debug_all_tab, state.entries.size),
                        testTag = "script_debug_tab_all",
                    ),
                )
                state.groups.forEach { group ->
                    val isSelected = effectiveSelectedId == group.objectId
                    val (rx, ry, rz) = roundedScriptDebugCoords(group.position)
                    add(
                        ThemedSegmentedOption<UUID?>(
                            value = group.objectId,
                            label = group.objectName,
                            subtitle = stringResource(ViewerResourceBridge.stringResByName("world_script_debug_coords"), rx, ry, rz),
                            badgeCount = if (!isSelected) group.entries.size else 0,
                            testTag = "script_debug_tab_${group.objectId}",
                        ),
                    )
                }
            }
            ThemedSegmentedSelector(
                options = tabOptions,
                selectedValue = effectiveSelectedId,
                onSelect = onSelectObjectTab,
                modifier = Modifier.padding(horizontal = lookDensity.screenPadding),
                role = Role.Tab,
                fillMaxWidth = true,
                scrollable = true,
                compact = true,
                containerTestTag = "script_debug_tab_bar",
            )
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            // Message-kind filter chip row (All, Errors, OwnerSay, Objects, Sent)
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(cs.surfaceContainerLow)
                    .padding(horizontal = density.screenPadding, vertical = density.microSpacing)
                    .testTag("script_debug_kind_filter_row"),
                horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(ScriptDebugKindFilter.entries, key = { it.name }) { filter ->
                    val filterLabel = when (filter) {
                        ScriptDebugKindFilter.ALL -> stringResource(FeatureWorldToolsR.string.world_script_debug_filter_all)
                        ScriptDebugKindFilter.ERRORS -> stringResource(FeatureWorldToolsR.string.world_script_debug_filter_errors)
                        ScriptDebugKindFilter.OWNER_SAY -> stringResource(FeatureWorldToolsR.string.world_script_debug_filter_owner_say)
                        ScriptDebugKindFilter.OBJECTS -> stringResource(FeatureWorldToolsR.string.world_script_debug_filter_objects)
                        ScriptDebugKindFilter.SENT -> stringResource(FeatureWorldToolsR.string.world_script_debug_filter_sent)
                    }
                    val isSelected = selectedKindFilter == filter
                    ThemedChip(
                        onClick = { selectedKindFilter = filter },
                        selected = isSelected,
                        accent = if (filter == ScriptDebugKindFilter.ERRORS) lp.warn else cs.primary,
                        label = {
                            Text(
                                text = filterLabel,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag(filter.testTag),
                    )
                }
            }
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            // Compact Object Action Bar + Line Count
            if (activeGroup != null) {
                val inScene = canInspectObject(activeGroup.objectId)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(cs.hudOverlaySurface(look, glassEnabled = LocalGlassEffectsEnabled.current))
                        .padding(horizontal = lookDensity.screenPadding, vertical = lookDensity.rowVerticalPadding)
                        .testTag("script_debug_object_action_bar"),
                    verticalArrangement = Arrangement.spacedBy(lookDensity.listSpacing),
                ) {
                    ThemedFlowActionRow(horizontalSpacing = lookDensity.listSpacing, verticalSpacing = lookDensity.listSpacing) {
                        ThemedButton(
                            onClick = { onInspectObject(activeGroup.objectId) },
                            enabled = inScene,
                            variant = ThemedButtonVariant.TONAL,
                            shape = look.buttonShape,
                            border = LocalLinkpointLook.current.borderStroke(
                                color = if (inScene) lp.warn else cs.themedBorderTint(cs.outlineVariant, alpha = 0.35f),
                                enforceContrast = inScene,
                            ),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("script_debug_action_inspect"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Search,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.world_script_debug_action_inspect),
                                modifier = Modifier.padding(start = density.compactSpacing),
                            )
                        }
                        ThemedButton(
                            onClick = { onMuteObject(activeGroup.objectId, activeGroup.objectName) },
                            variant = ThemedButtonVariant.OUTLINED,
                            shape = look.buttonShape,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("script_debug_action_mute"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Media.VolumeMuted,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.world_script_debug_action_mute),
                                modifier = Modifier.padding(start = density.compactSpacing),
                            )
                        }
                        ThemedButton(
                            onClick = { copyToClipboard(formatScriptDebugCopyPayload(visibleEntries.asReversed())) },
                            enabled = visibleEntries.isNotEmpty(),
                            variant = ThemedButtonVariant.OUTLINED,
                            shape = look.buttonShape,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("script_debug_action_copy"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Copy,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.world_script_debug_action_copy),
                                modifier = Modifier.padding(start = density.compactSpacing),
                            )
                        }
                        ThemedButton(
                            onClick = { onClearObject(activeGroup.objectId) },
                            variant = ThemedButtonVariant.OUTLINED,
                            shape = look.buttonShape,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("script_debug_action_clear_tab"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.ClearList,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.world_script_debug_action_clear_tab),
                                modifier = Modifier.padding(start = density.compactSpacing),
                            )
                        }
                    }
                    if (!inScene) {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.world_script_debug_out_of_scene_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.testTag("script_debug_out_of_scene_hint"),
                        )
                    }
                }
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            } else if (visibleEntries.isNotEmpty()) {
                AdaptiveCompactEntityHeader(
                    modifier = Modifier
                        .background(cs.hudOverlaySurface(look, glassEnabled = LocalGlassEffectsEnabled.current))
                        .padding(horizontal = density.sectionSpacing, vertical = density.menuItemVerticalPadding),
                    title = {
                        ThemedButton(
                            onClick = { copyToClipboard(formatScriptDebugCopyPayload(visibleEntries.asReversed())) },
                            variant = ThemedButtonVariant.OUTLINED,
                            shape = look.buttonShape,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("script_debug_action_copy"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Copy,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.world_script_debug_action_copy),
                                modifier = Modifier.padding(start = density.compactSpacing),
                            )
                        }
                    },
                    trailing = {
                        Text(
                            text = pluralStringResource(ViewerResourceBridge.pluralResByName("world_script_debug_line_count"), visibleEntries.size, visibleEntries.size),
                            fontFamily = look.monoFontFamily,
                            fontSize = timestampFontSize,
                            lineHeight = timestampLineHeight,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.testTag("script_debug_line_count"),
                        )
                    },
                )
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            }

            if (copiedFeedback) {
                ThemedInlineStatusBanner(
                    message = stringResource(FeatureWorldToolsR.string.world_script_debug_copied_feedback),
                    tone = StatusBadgeTone.NEUTRAL,
                    textStyle = MaterialTheme.typography.labelMedium,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier
                        .padding(horizontal = density.sectionSpacing, vertical = density.microSpacing)
                        .testTag("script_debug_copied_feedback"),
                )
            }
            if (macroDeletedFeedback) {
                ThemedInlineStatusBanner(
                    message = stringResource(FeatureWorldToolsR.string.world_script_debug_macro_deleted_feedback),
                    tone = StatusBadgeTone.NEUTRAL,
                    textStyle = MaterialTheme.typography.labelMedium,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier
                        .padding(horizontal = density.sectionSpacing, vertical = density.microSpacing)
                        .testTag("script_debug_macro_deleted_feedback"),
                )
            }

            // Scrollable Monospace Log List + Subtle Footer Preference Toggles
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (useUnifiedScroll) {
                            Modifier.adaptiveSheetListHeight(
                                columnScope = this,
                                phoneMaxHeight = 240.dp,
                            )
                        } else {
                            Modifier.weight(1f, fill = true)
                        },
                    )
                    .testTag("script_debug_log_list"),
                contentPadding = PaddingValues(vertical = density.microSpacing),
            ) {
                if (visibleEntries.isEmpty()) {
                    item(key = "script_debug_empty") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = density.sectionSpacing, vertical = density.controlHorizontalPadding)
                                .testTag("script_debug_empty_state"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.System.BugReport,
                                contentDescription = null,
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier.size(28.dp),
                            )
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.world_script_debug_empty_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = cs.onSurface,
                                modifier = Modifier.padding(top = density.menuItemVerticalPadding),
                            )
                            Text(
                                text = if (state.entries.isNotEmpty()) {
                                    stringResource(FeatureWorldToolsR.string.world_script_debug_empty_filtered_body)
                                } else {
                                    stringResource(FeatureWorldToolsR.string.world_script_debug_empty_body)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = cs.onSurfaceVariant,
                                modifier = Modifier.padding(top = density.microSpacing),
                            )
                        }
                    }
                } else {
                    items(visibleEntries, key = { it.id }) { entry ->
                        val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
                        val ts = remember(entry.timestampMs, activeLocaleTags) { formatScriptDebugTimestamp(entry.timestampMs) }
                        val isErrorKind = entry.kind == ScriptDebugMessageKind.DEBUG_ERROR
                        val isRuntimeError = remember(entry.message, isErrorKind) {
                            isErrorKind && (
                                entry.message.contains("error", ignoreCase = true) ||
                                    entry.message.contains("collision", ignoreCase = true) ||
                                    entry.message.contains("exception", ignoreCase = true)
                                )
                        }
                        val (ex, ey, ez) = roundedScriptDebugCoords(entry.position)
                        val kindTagText = when (entry.kind) {
                            ScriptDebugMessageKind.DEBUG_ERROR -> stringResource(
                                if (isRuntimeError) {
                                    ViewerResourceBridge.stringResByName("world_script_debug_tag_runtime_error")
                                } else {
                                    FeatureWorldToolsR.string.world_script_debug_tag_error
                                },
                            )

                            ScriptDebugMessageKind.OWNER_SAY -> stringResource(FeatureWorldToolsR.string.world_script_debug_tag_owner_say)

                            ScriptDebugMessageKind.OBJECT_CHAT -> stringResource(FeatureWorldToolsR.string.world_script_debug_tag_object)

                            ScriptDebugMessageKind.OUTBOUND_COMMAND -> stringResource(
                                FeatureWorldToolsR.string.world_script_debug_outbound_prefix,
                                entry.channel ?: 0,
                            )
                        }
                        val copyEntryCd = when {
                            entry.kind == ScriptDebugMessageKind.OUTBOUND_COMMAND -> stringResource(
                                ViewerResourceBridge.stringResByName("world_script_debug_copy_outbound_cd"),
                                entry.channel ?: 0,
                                ts,
                            )

                            entry.objectName.isNotBlank() -> stringResource(
                                ViewerResourceBridge.stringResByName("world_script_debug_copy_entry_cd"),
                                kindTagText,
                                entry.objectName.trim(),
                                ts,
                            )

                            else -> stringResource(
                                ViewerResourceBridge.stringResByName("world_script_debug_copy_entry_unnamed_cd"),
                                kindTagText,
                                ts,
                            )
                        }
                        val kindAccentColor = when (entry.kind) {
                            ScriptDebugMessageKind.DEBUG_ERROR -> lp.warn
                            ScriptDebugMessageKind.OWNER_SAY -> cs.primary
                            ScriptDebugMessageKind.OBJECT_CHAT -> cs.tertiary
                            ScriptDebugMessageKind.OUTBOUND_COMMAND -> cs.primary
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (isErrorKind) {
                                        Modifier.background(cs.themedSurfaceTint(lp.warn, alpha = 0.08f))
                                    } else {
                                        Modifier
                                    },
                                )
                                .padding(horizontal = density.sectionSpacing, vertical = density.menuItemVerticalPadding)
                                .testTag("script_debug_entry_${entry.id}"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top,
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = density.textButtonHorizontalPadding)
                                    .semantics(mergeDescendants = true) {}
                                    .testTag("script_debug_entry_content_${entry.id}"),
                                verticalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                            ) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                                    verticalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                                    itemVerticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = ts,
                                        fontFamily = look.monoFontFamily,
                                        fontSize = timestampFontSize,
                                        lineHeight = timestampLineHeight,
                                        color = if (isErrorKind) lp.warn else cs.onSurfaceVariant,
                                    )
                                    Text(
                                        text = kindTagText,
                                        fontFamily = look.monoFontFamily,
                                        fontSize = timestampFontSize,
                                        lineHeight = timestampLineHeight,
                                        fontWeight = if (isErrorKind || entry.kind == ScriptDebugMessageKind.OUTBOUND_COMMAND) {
                                            FontWeight.SemiBold
                                        } else {
                                            FontWeight.Medium
                                        },
                                        color = kindAccentColor,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (entry.kind != ScriptDebugMessageKind.OUTBOUND_COMMAND && effectiveSelectedId == null) {
                                        Text(
                                            text = entry.objectName,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isErrorKind) lp.warn else cs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            text = stringResource(ViewerResourceBridge.stringResByName("world_script_debug_coords"), ex, ey, ez),
                                            fontFamily = look.monoFontFamily,
                                            fontSize = timestampFontSize,
                                            lineHeight = timestampLineHeight,
                                            color = cs.onSurfaceVariant,
                                        )
                                    }
                                }
                                Text(
                                    text = entry.message,
                                    style = codeStyle,
                                    color = if (isRuntimeError) lp.warn else cs.onSurface,
                                )
                            }
                            ThemedIconButton(
                                onClick = { copyToClipboard(formatScriptDebugCopyPayload(listOf(entry))) },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("script_debug_copy_entry_${entry.id}"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Copy,
                                    contentDescription = copyEntryCd,
                                    tint = cs.onSurfaceVariant,
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                        ThemedHorizontalDivider(
                            modifier = Modifier.padding(horizontal = density.sectionSpacing),
                            style = ThemedDividerStyle.SUBTLE,
                        )
                    }
                }

                item(key = "script_debug_footer_prefs") {
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(cs.surfaceContainerLow),
                    ) {
                        ScriptDebugSwitchRow(
                            label = stringResource(FeatureWorldToolsR.string.world_script_debug_mirror_local_chat),
                            checked = mirrorToLocalChat,
                            onCheckedChange = onToggleMirrorToLocalChat,
                            modifier = Modifier.testTag("script_debug_mirror_local_chat_toggle"),
                        )
                        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                        ScriptDebugSwitchRow(
                            label = stringResource(FeatureWorldToolsR.string.world_script_debug_mirror_object_chat),
                            checked = mirrorObjectChatToLocalChat,
                            onCheckedChange = onToggleMirrorObjectChatToLocalChat,
                            modifier = Modifier.testTag("script_debug_mirror_object_chat_toggle"),
                        )
                        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                        ScriptDebugSwitchRow(
                            label = stringResource(FeatureWorldToolsR.string.world_script_debug_clear_on_close),
                            checked = clearOnClose,
                            onCheckedChange = onToggleClearOnClose,
                            modifier = Modifier.testTag("script_debug_clear_on_close_toggle"),
                        )
                    }
                }
            }

            // Pinned Saved Macro Strip (above bottom command bar)
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            val stateTokens = rememberThemedControlStateTokens()
            val macroSendActionLabel = stringResource(FeatureWorldToolsR.string.world_script_debug_macro_send_action)
            val macroDeleteActionLabel = stringResource(FeatureWorldToolsR.string.world_script_debug_macro_delete_action)
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(cs.surfaceContainerLow)
                    .padding(horizontal = density.screenPadding, vertical = density.microSpacing)
                    .testTag("script_debug_macro_strip"),
                horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(macros, key = { it.id }) { macro ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .clip(look.buttonShape)
                            .background(cs.surfaceContainerHigh)
                            .themedBorder(shape = look.buttonShape),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .themedAudioCombinedClickable(
                                    drawBorder = false,
                                    role = Role.Button,
                                    onClickLabel = macroSendActionLabel,
                                    onLongClickLabel = macroDeleteActionLabel,
                                    enabled = canSendCommands,
                                    onClick = {
                                        val _ = onSendCommand(macro.channel, macro.payload, macro.chatType)
                                    },
                                    onLongClick = {
                                        onRemoveMacro(macro.id)
                                        macroDeletedFeedback = true
                                    },
                                )
                                .padding(
                                    start = density.controlHorizontalPadding,
                                    end = density.microSpacing,
                                    top = density.microSpacing,
                                    bottom = density.microSpacing,
                                )
                                .testTag("script_debug_macro_${macro.id}"),
                        ) {
                            Text(
                                text = macro.displayLabel,
                                style = codeStyle,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        ThemedIconButton(
                            onClick = {
                                onRemoveMacro(macro.id)
                                macroDeletedFeedback = true
                            },
                            enabled = canSendCommands,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("script_debug_macro_remove_${macro.id}"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Close,
                                contentDescription = macroDeleteActionLabel,
                                tint = if (canSendCommands) cs.onSurfaceVariant else stateTokens.iconButtonDisabledContentColor,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
                item(key = "script_debug_macro_save") {
                    val saveMacroCd = stringResource(FeatureWorldToolsR.string.world_script_debug_macro_save_cd)
                    ThemedButton(
                        onClick = {
                            val seedPayload = commandInput.trim().ifEmpty { lastSentPayload }
                            macroPayloadDraft = seedPayload
                            macroLabelDraft = if (seedPayload.isNotEmpty()) "/$activeChannel $seedPayload" else ""
                            showSaveMacroDialog = true
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        shape = look.buttonShape,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .semantics { contentDescription = saveMacroCd }
                            .testTag("script_debug_macro_save_button"),
                    ) {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.world_script_debug_macro_save),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }

            // Bottom Docked LSL Command Composer
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            val hasHistory = channelHistory.isNotEmpty()
            val chatTypeLabel = when (activeChatType) {
                ChatType.WHISPER -> stringResource(FeatureWorldToolsR.string.world_script_debug_chat_type_whisper)
                ChatType.SHOUT -> stringResource(FeatureWorldToolsR.string.world_script_debug_chat_type_shout)
                else -> stringResource(FeatureWorldToolsR.string.world_script_debug_chat_type_say)
            }
            val channelPillCd = stringResource(FeatureWorldToolsR.string.world_script_debug_channel_pill_cd, activeChannel)
            val chatTypeCd = stringResource(FeatureWorldToolsR.string.world_script_debug_chat_type_cd, chatTypeLabel)

            val channelPillButton: @Composable () -> Unit = {
                ThemedButton(
                    onClick = {
                        channelDraft = activeChannel.toString()
                        showChannelDialog = true
                    },
                    variant = ThemedButtonVariant.TONAL,
                    shape = look.buttonShape,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { contentDescription = channelPillCd }
                        .testTag("script_debug_channel_pill"),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_script_debug_channel_pill, activeChannel),
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = look.monoFontFamily,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val chatTypeButton: @Composable () -> Unit = {
                ThemedButton(
                    onClick = { activeChatType = nextConsoleChatType(activeChatType) },
                    variant = ThemedButtonVariant.OUTLINED,
                    shape = look.buttonShape,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics { contentDescription = chatTypeCd }
                        .testTag("script_debug_chat_type_button"),
                ) {
                    Text(
                        text = chatTypeLabel,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val historyPrevButton: @Composable () -> Unit = {
                ThemedIconButton(
                    onClick = {
                        if (hasHistory) {
                            val nextIdx = (historyIndex - 1).coerceAtLeast(0)
                            historyIndex = nextIdx
                            commandInput = channelHistory[nextIdx]
                        }
                    },
                    enabled = hasHistory,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("script_debug_history_prev"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronUp,
                        contentDescription = stringResource(FeatureWorldToolsR.string.world_script_debug_history_prev_cd),
                        tint = if (hasHistory) cs.onSurfaceVariant else stateTokens.iconButtonDisabledContentColor,
                    )
                }
            }
            val historyNextButton: @Composable () -> Unit = {
                ThemedIconButton(
                    onClick = {
                        if (hasHistory) {
                            val nextIdx = (historyIndex + 1).coerceAtMost(channelHistory.size)
                            historyIndex = nextIdx
                            commandInput = if (nextIdx < channelHistory.size) channelHistory[nextIdx] else ""
                        }
                    },
                    enabled = hasHistory,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("script_debug_history_next"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Nav.ChevronDown,
                        contentDescription = stringResource(FeatureWorldToolsR.string.world_script_debug_history_next_cd),
                        tint = if (hasHistory) cs.onSurfaceVariant else stateTokens.iconButtonDisabledContentColor,
                    )
                }
            }
            val commandFocusController = remember { MovableFocusController(null) }
            val commandField = rememberMovableSlot(focusController = commandFocusController) { fieldModifier ->
                ThemedTextField(
                    value = commandInput,
                    onValueChange = { commandInput = it },
                    enabled = canSendCommands,
                    singleLine = true,
                    textStyle = codeStyle.copy(color = cs.onSurface),
                    placeholder = {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.world_script_debug_command_placeholder, activeChannel),
                            style = codeStyle,
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    keyboardOptions = KeyboardOptions(
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Send,
                    ),
                    keyboardActions = KeyboardActions(
                        onSend = { submitCommand() },
                    ),
                    accessibilityLabel = stringResource(FeatureWorldToolsR.string.world_script_debug_command_input_cd),
                    modifier = fieldModifier
                        .heightIn(min = 48.dp)
                        .testTag("script_debug_command_input"),
                )
            }
            val sendButton: @Composable () -> Unit = {
                ThemedIconButton(
                    onClick = submitCommand,
                    enabled = canSendCommands && commandInput.isNotBlank(),
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .clip(look.buttonShape)
                        .background(if (canSendCommands && commandInput.isNotBlank()) cs.primaryContainer else cs.surfaceContainerHigh)
                        .testTag("script_debug_send_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Comms.Send,
                        contentDescription = stringResource(FeatureWorldToolsR.string.world_script_debug_send_cd),
                        tint = if (canSendCommands && commandInput.isNotBlank()) cs.onPrimaryContainer else stateTokens.iconButtonDisabledContentColor,
                    )
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(cs.surfaceContainer)
                    .padding(horizontal = density.listSpacing, vertical = density.microSpacing)
                    .testTag("script_debug_command_bar"),
            ) {
                val useTwoRowComposer = rememberShouldUseCompactHeaderLayout(
                    containerWidth = maxWidth,
                    minExpandedWidth = 420.dp,
                    collapseFontScale = 1.25f,
                )
                commandFocusController.onTransitionKey(useTwoRowComposer)
                if (useTwoRowComposer) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(density.microSpacing),
                    ) {
                        ThemedFlowActionRow(
                            horizontalSpacing = density.microSpacing,
                            verticalSpacing = density.microSpacing,
                            itemVerticalAlignment = Alignment.CenterVertically,
                        ) {
                            channelPillButton()
                            chatTypeButton()
                            historyPrevButton()
                            historyNextButton()
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            commandField(Modifier.weight(1f))
                            sendButton()
                        }
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        channelPillButton()
                        chatTypeButton()
                        commandField(Modifier.weight(1f))
                        historyPrevButton()
                        historyNextButton()
                        sendButton()
                    }
                }
            }
        }
    }

    ScriptDebugConsoleDialogsHost(
        showChannelDialog = showChannelDialog,
        onDismissChannelDialog = { showChannelDialog = false },
        channelDraft = channelDraft,
        onChannelDraftChange = { channelDraft = it },
        onApplyChannel = { parsed ->
            activeChannel = parsed
            showChannelDialog = false
        },
        showSaveMacroDialog = showSaveMacroDialog,
        onDismissSaveMacroDialog = { showSaveMacroDialog = false },
        macroLabelDraft = macroLabelDraft,
        onMacroLabelDraftChange = { macroLabelDraft = it },
        macroPayloadDraft = macroPayloadDraft,
        onMacroPayloadDraftChange = { macroPayloadDraft = it },
        activeChannel = activeChannel,
        activeChatType = activeChatType,
        onAddMacro = onAddMacro,
    )
}

@Composable
private fun ScriptDebugConsoleDialogsHost(
    showChannelDialog: Boolean,
    onDismissChannelDialog: () -> Unit,
    channelDraft: String,
    onChannelDraftChange: (String) -> Unit,
    onApplyChannel: (Int) -> Unit,
    showSaveMacroDialog: Boolean,
    onDismissSaveMacroDialog: () -> Unit,
    macroLabelDraft: String,
    onMacroLabelDraftChange: (String) -> Unit,
    macroPayloadDraft: String,
    onMacroPayloadDraftChange: (String) -> Unit,
    activeChannel: Int,
    activeChatType: Int,
    onAddMacro: (label: String, channel: Int, payload: String, chatType: Int) -> Unit,
) {
    if (showChannelDialog) {
        val parsedChannel = channelDraft.trim().toIntOrNull()
        val channelDialogTitle = stringResource(FeatureWorldToolsR.string.world_script_debug_channel_dialog_title)
        ThemedDialog(
            title = channelDialogTitle,
            onDismissRequest = onDismissChannelDialog,
            maxWidth = 360.dp,
            modifier = Modifier.testTag("script_debug_channel_dialog"),
            dismissButton = {
                ThemedButton(
                    onClick = onDismissChannelDialog,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("script_debug_channel_cancel"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.world_script_debug_channel_dialog_cancel))
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        if (parsedChannel != null) {
                            onApplyChannel(parsedChannel)
                        }
                    },
                    enabled = parsedChannel != null,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("script_debug_channel_apply"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.world_script_debug_channel_dialog_apply))
                }
            },
        ) {
            val contentCs = MaterialTheme.colorScheme
            ThemedTextField(
                value = channelDraft,
                onValueChange = { raw ->
                    val filtered = buildString {
                        raw.forEachIndexed { idx, ch ->
                            if (ch.isDigit() || (ch == '-' && idx == 0)) append(ch)
                        }
                    }
                    onChannelDraftChange(filtered)
                },
                singleLine = true,
                placeholder = {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_script_debug_channel_dialog_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                    )
                },
                keyboardOptions = KeyboardOptions(
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onDone = {
                        if (parsedChannel != null) {
                            onApplyChannel(parsedChannel)
                        }
                    },
                ),
                accessibilityLabel = channelDialogTitle,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("script_debug_channel_input"),
            )
        }
    }

    if (showSaveMacroDialog) {
        val saveMacroTitle = stringResource(FeatureWorldToolsR.string.world_script_debug_macro_dialog_title)
        val canConfirmMacro = macroPayloadDraft.trim().isNotEmpty()
        ThemedDialog(
            title = saveMacroTitle,
            onDismissRequest = onDismissSaveMacroDialog,
            maxWidth = 360.dp,
            modifier = Modifier.testTag("script_debug_macro_dialog"),
            dismissButton = {
                ThemedButton(
                    onClick = onDismissSaveMacroDialog,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("script_debug_macro_cancel_save"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.world_script_debug_channel_dialog_cancel))
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        val cleanPayload = macroPayloadDraft.trim()
                        if (cleanPayload.isNotEmpty()) {
                            onAddMacro(macroLabelDraft.trim(), activeChannel, cleanPayload, activeChatType)
                            onDismissSaveMacroDialog()
                        }
                    },
                    enabled = canConfirmMacro,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("script_debug_macro_confirm_save"),
                ) {
                    Text(stringResource(FeatureWorldToolsR.string.world_script_debug_macro_save_confirm))
                }
            },
        ) {
            val frostedCs = MaterialTheme.colorScheme
            ThemedTextField(
                value = macroLabelDraft,
                onValueChange = onMacroLabelDraftChange,
                singleLine = true,
                placeholder = {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_script_debug_macro_label_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = frostedCs.onSurfaceVariant,
                    )
                },
                accessibilityLabel = stringResource(FeatureWorldToolsR.string.world_script_debug_macro_label_hint),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("script_debug_macro_label_input"),
            )
            ThemedTextField(
                value = macroPayloadDraft,
                onValueChange = onMacroPayloadDraftChange,
                singleLine = true,
                placeholder = {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_script_debug_macro_payload_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = frostedCs.onSurfaceVariant,
                    )
                },
                accessibilityLabel = stringResource(FeatureWorldToolsR.string.world_script_debug_macro_payload_hint),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("script_debug_macro_payload_input"),
            )
        }
    }
}

@Composable
private fun ScriptDebugSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .themedAudioToggleable(
                drawBorder = false,
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = density.sectionSpacing, vertical = density.microSpacing),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier
                .weight(1f)
                .padding(end = density.screenPadding),
        )
        ThemedSwitch(
            checked = checked,
            onCheckedChange = null,
        )
    }
}

data class ProjectedScriptErrorCompositionMetrics(
    var overlayCompositions: Int = 0,
)

val LocalProjectedScriptErrorCompositionMetrics =
    staticCompositionLocalOf<ProjectedScriptErrorCompositionMetrics?> { null }

private data class ProjectedScriptErrorBadgeStructure(
    val objectId: UUID,
    val objectName: String,
    val errorCount: Int,
)

/**
 * Interactive 2D overlay rendering floating amber warning badges over visible offending objects
 * in the 3D viewport. Collects [badgesFlow] inside this leaf composable and defers projected
 * coordinate reads to layout placement so camera movement never recomposes `WorldScreen` or
 * individual badge nodes.
 */
@Composable
fun ProjectedScriptErrorOverlay(
    badgesFlow: StateFlow<List<ProjectedScriptErrorBadge>>,
    visible: Boolean,
    onSelectObject: (UUID) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
    val compositionMetrics = LocalProjectedScriptErrorCompositionMetrics.current
    if (compositionMetrics != null) {
        compositionMetrics.overlayCompositions++
    }
    val badgesState = badgesFlow.collectAsStateWithLifecycle()
    val structuralBadges by remember(badgesState) {
        derivedStateOf {
            badgesState.value.map { badge ->
                ProjectedScriptErrorBadgeStructure(
                    objectId = badge.objectId,
                    objectName = badge.objectName,
                    errorCount = badge.errorCount,
                )
            }
        }
    }
    if (structuralBadges.isEmpty()) return

    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val density = LocalDensity.current
    val reducedMotion = rememberReducedMotionEnabled()
    val containerSizeState = remember { mutableStateOf(IntSize.Zero) }
    val touchSizePx = with(density) { 48.dp.toPx() }
    val halfTouchPx = touchSizePx * 0.5f
    val edgeInsetPx = with(density) { 8.dp.toPx() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { containerSizeState.value = it }
            .testTag("world_script_error_overlay"),
    ) {
        for (item in structuralBadges) {
            key(item.objectId) {
                val badgeCd = stringResource(
                    FeatureWorldToolsR.string.world_script_debug_badge_cd,
                    item.objectName,
                    item.errorCount,
                )

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .offset {
                            val containerSize = containerSizeState.value
                            val maxWidthPx = containerSize.width.toFloat()
                            val maxHeightPx = containerSize.height.toFloat()
                            val currentBadge = badgesState.value.firstOrNull { it.objectId == item.objectId }
                            val rawX = currentBadge?.screenX ?: 0f
                            val rawY = currentBadge?.screenY ?: 0f
                            val clampedX = (rawX - halfTouchPx)
                                .coerceIn(edgeInsetPx, (maxWidthPx - touchSizePx - edgeInsetPx).coerceAtLeast(edgeInsetPx))
                            val clampedY = (rawY - halfTouchPx)
                                .coerceIn(edgeInsetPx, (maxHeightPx - touchSizePx - edgeInsetPx).coerceAtLeast(edgeInsetPx))
                            IntOffset(clampedX.roundToInt(), clampedY.roundToInt())
                        }
                        .size(48.dp)
                        .clip(look.badgeShape)
                        .semantics { contentDescription = badgeCd }
                        .themedAudioClickable(shape = look.badgeShape, drawBorder = false, role = Role.Button) { onSelectObject(item.objectId) }
                        .testTag("world_script_error_badge_${item.objectId}"),
                ) {
                    val glassEnabled = LocalGlassEffectsEnabled.current
                    val badgeBgColor = cs.hudOverlaySurface(look, glassEnabled = glassEnabled)
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(if (reducedMotion) 36.dp else 38.dp)
                            .clip(look.badgeShape)
                            .background(badgeBgColor)
                            .themedBorder(
                                color = cs.hudOverlayBorderColor(
                                    look = look,
                                    baseColor = lp.warn,
                                    surfaceBackground = badgeBgColor,
                                    glassEnabled = glassEnabled,
                                ),
                                width = look.emphasisBorderWidth(1.5.dp),
                                shape = look.badgeShape,
                            ),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Status.Warning,
                            contentDescription = null,
                            tint = lp.warn,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

/**
 * Adaptive `content-reader-sheet` entrypoint hosting [ScriptDebugConsoleSheet] inside
 * [ThemedBottomSheet] with [AdaptiveSheetArchetype.CONTENT_READER] for modal inspection flows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ScriptOutputReaderSheet(
    state: ScriptDebugState,
    selectedObjectId: UUID?,
    onSelectObjectTab: (UUID?) -> Unit,
    canInspectObject: (UUID) -> Boolean,
    onInspectObject: (UUID) -> Unit,
    onMuteObject: (objectId: UUID, objectName: String) -> Unit,
    onClearObject: (UUID) -> Unit,
    onClearAll: () -> Unit,
    mirrorToLocalChat: Boolean,
    onToggleMirrorToLocalChat: (Boolean) -> Unit,
    clearOnClose: Boolean,
    onToggleClearOnClose: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(FeatureWorldToolsR.string.world_lsl_console_title),
        onClose = onDismiss,
        closeTestTag = "script_output_reader_close_button",
        enableReaderTypographyToggle = true,
        scrollableBody = false,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = modifier.testTag("script_output_reader_sheet"),
    ) {
        ScriptDebugConsoleSheet(
            state = state,
            selectedObjectId = selectedObjectId,
            onSelectObjectTab = onSelectObjectTab,
            canInspectObject = canInspectObject,
            onInspectObject = onInspectObject,
            onMuteObject = onMuteObject,
            onClearObject = onClearObject,
            onClearAll = onClearAll,
            mirrorToLocalChat = mirrorToLocalChat,
            onToggleMirrorToLocalChat = onToggleMirrorToLocalChat,
            clearOnClose = clearOnClose,
            onToggleClearOnClose = onToggleClearOnClose,
            onClose = onDismiss,
            embeddedInSheet = true,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
