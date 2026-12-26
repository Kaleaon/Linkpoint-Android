package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ScriptDebugEntry
import app.linkpoint.core.model.ScriptDebugObjectGroup
import app.linkpoint.core.model.ScriptDebugState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.theme.metadataFontSize
import app.linkpoint.viewer.theme.metadataLineHeight
import app.linkpoint.viewer.ui.components.AccessibleAutoDismissEffect
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedToolPanelCollapseButton
import app.linkpoint.viewer.ui.components.UiInteractionSound
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.audioToggleable
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.world.shared.ProjectedScriptErrorBadge
import kotlinx.coroutines.flow.StateFlow
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Formats a script debug entry timestamp using the active locale's medium time style.
 */
internal fun formatScriptDebugTimestamp(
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
internal fun roundedScriptDebugCoords(position: Vec3): Triple<Int, Int, Int> = Triple(
    position.x.roundToInt(),
    position.y.roundToInt(),
    position.z.roundToInt(),
)

/**
 * Formats [entries] into a clipboard-ready multi-line log string.
 */
internal fun formatScriptDebugCopyPayload(
    entries: List<ScriptDebugEntry>,
    zoneId: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String = entries.joinToString("\n") { entry ->
    val ts = formatScriptDebugTimestamp(entry.timestampMs, zoneId, locale)
    val (x, y, z) = roundedScriptDebugCoords(entry.position)
    "[$ts] ${entry.objectName} ($x, $y, $z): ${entry.message}"
}

/**
 * Docked Script Debug console sheet hosted inside `WorldScreen`'s `DOCKED_VIEWPORT` container.
 *
 * Mirrors Second Life / Firestorm `LLFloaterScriptDebug` workflows on mobile:
 * - `All (N)` tab plus one tab per offending object with name and rounded `(x, y, z)` coordinates
 * - One-tap `Inspect` (opening `BuildStudioSheet` on `BuildStudioTab.CONTENTS` when in scene),
 *   `Mute` (`ViewerSession.muteEntity`), `Copy`, and `Clear tab` / `Clear all`
 * - Timestamped monospace log list with warning-accent styling and per-line copy
 * - Persistent switches for `Mirror to local chat` and `Clear on close`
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
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val context = LocalContext.current

    var localCollapsed by remember { mutableStateOf(false) }
    val collapsed = collapsedOverride ?: localCollapsed
    val toggleCollapsed = onToggleCollapsedOverride ?: { localCollapsed = !localCollapsed }

    var copiedFeedback by remember { mutableStateOf(false) }
    AccessibleAutoDismissEffect(
        key = copiedFeedback,
        active = copiedFeedback,
        baseTimeoutMs = 2_000L,
        containsText = true,
        containsControls = false,
        onDismiss = { copiedFeedback = false },
    )

    val copyToClipboard: (String) -> Unit = { payload ->
        if (onCopyText != null) {
            onCopyText(payload)
        } else {
            val cm = context.getSystemService(ClipboardManager::class.java)
            cm?.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.shell_script_debug_clipboard_label), payload))
        }
        copiedFeedback = true
    }

    val activeGroup: ScriptDebugObjectGroup? = remember(state.groups, selectedObjectId) {
        if (selectedObjectId == null) {
            null
        } else {
            state.groups.firstOrNull { it.objectId == selectedObjectId }
        }
    }
    val effectiveSelectedId: UUID? = activeGroup?.objectId
    val visibleEntries: List<ScriptDebugEntry> = remember(state.entries, activeGroup) {
        val raw = activeGroup?.entries ?: state.entries
        raw.asReversed()
    }

    ThemedToolPanel(
        title = stringResource(R.string.world_script_debug_title),
        accentColor = lp.warn,
        onClose = onClose,
        closeTestTag = "script_debug_close_button",
        showBody = !collapsed,
        enableReaderTypographyToggle = true,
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
                    imageVector = Icons.Filled.ClearAll,
                    contentDescription = stringResource(R.string.world_script_debug_action_clear_all_cd),
                    tint = if (state.entries.isNotEmpty()) cs.onSurfaceVariant else stateTokens.iconButtonDisabledContentColor,
                )
            }
            ThemedToolPanelCollapseButton(
                collapsed = collapsed,
                onToggle = toggleCollapsed,
                testTag = "script_debug_collapse_toggle",
            )
        },
        scrollableBody = false,
        embeddedInSheet = embeddedInSheet,
        fillHeight = !collapsed,
        bodyPaddingOverride = PaddingValues(0.dp),
        bodySpacingOverride = 0.dp,
        modifier = modifier.testTag("script_debug_console_sheet"),
    ) {
        val codeStyle = MaterialTheme.typography.bodySmall.copy(
            fontFamily = look.monoFontFamily,
        )
        val timestampBaseStyle = MaterialTheme.typography.labelSmall
        val timestampFontSize = metadataFontSize(timestampBaseStyle.fontSize)
        val timestampLineHeight = metadataLineHeight(timestampBaseStyle.fontSize, timestampBaseStyle.lineHeight)
        // Horizontal scrollable tab bar (LazyRow for reflow/overflow compliance)
        val density = look.densityTokens
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .testTag("script_debug_tab_bar"),
            contentPadding = PaddingValues(horizontal = density.screenPadding),
            horizontalArrangement = Arrangement.spacedBy(density.sectionSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            item(key = "all") {
                val allSelected = effectiveSelectedId == null
                ScriptDebugTabItem(
                    title = stringResource(R.string.world_script_debug_all_tab, state.entries.size),
                    subtitle = null,
                    badgeCount = null,
                    selected = allSelected,
                    accentColor = lp.warn,
                    onClick = { onSelectObjectTab(null) },
                    modifier = Modifier.testTag("script_debug_tab_all"),
                )
            }
            items(state.groups, key = { it.objectId.toString() }) { group ->
                val isSelected = effectiveSelectedId == group.objectId
                val (rx, ry, rz) = roundedScriptDebugCoords(group.position)
                ScriptDebugTabItem(
                    title = group.objectName,
                    subtitle = stringResource(R.string.world_script_debug_coords, rx, ry, rz),
                    badgeCount = if (!isSelected) group.entries.size else null,
                    selected = isSelected,
                    accentColor = lp.warn,
                    onClick = { onSelectObjectTab(group.objectId) },
                    modifier = Modifier.testTag("script_debug_tab_${group.objectId}"),
                )
            }
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        // Compact Object Action Bar
        if (activeGroup != null) {
            val inScene = canInspectObject(activeGroup.objectId)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(cs.hudOverlaySurface(look))
                    .padding(horizontal = density.screenPadding, vertical = density.rowVerticalPadding)
                    .testTag("script_debug_object_action_bar"),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                ThemedFlowActionRow(horizontalSpacing = density.listSpacing, verticalSpacing = density.listSpacing) {
                    ThemedButton(
                        onClick = { onInspectObject(activeGroup.objectId) },
                        enabled = inScene,
                        variant = ThemedButtonVariant.TONAL,
                        shape = look.buttonShape,
                        border = LocalLinkpointLook.current.borderStroke(
                            color = if (inScene) lp.warn else cs.outlineVariant.copy(alpha = 0.35f),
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
                            text = stringResource(R.string.world_script_debug_action_inspect),
                            modifier = Modifier.padding(start = 6.dp),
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
                            text = stringResource(R.string.world_script_debug_action_mute),
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                    ThemedButton(
                        onClick = { copyToClipboard(formatScriptDebugCopyPayload(activeGroup.entries)) },
                        enabled = activeGroup.entries.isNotEmpty(),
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
                            text = stringResource(R.string.world_script_debug_action_copy),
                            modifier = Modifier.padding(start = 6.dp),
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
                            imageVector = Icons.Filled.DeleteSweep,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = stringResource(R.string.world_script_debug_action_clear_tab),
                            modifier = Modifier.padding(start = 6.dp),
                        )
                    }
                }
                if (!inScene) {
                    Text(
                        text = stringResource(R.string.world_script_debug_out_of_scene_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("script_debug_out_of_scene_hint"),
                    )
                }
            }
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        } else if (visibleEntries.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(cs.hudOverlaySurface(look))
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedButton(
                    onClick = { copyToClipboard(formatScriptDebugCopyPayload(state.entries)) },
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
                        text = stringResource(R.string.world_script_debug_action_copy),
                        modifier = Modifier.padding(start = 6.dp),
                    )
                }
            }
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        }

        if (copiedFeedback) {
            Text(
                text = stringResource(R.string.world_script_debug_copied_feedback),
                style = MaterialTheme.typography.labelMedium,
                color = lp.ok,
                modifier = Modifier
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = 6.dp)
                    .testTag("script_debug_copied_feedback"),
            )
        }

        // Scrollable Monospace Log List + Subtle Footer Preference Toggles
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = true)
                .testTag("script_debug_log_list"),
            contentPadding = PaddingValues(vertical = 4.dp),
        ) {
            if (visibleEntries.isEmpty()) {
                item(key = "script_debug_empty") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.controlHorizontalPadding)
                            .testTag("script_debug_empty_state"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Filled.BugReport,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(28.dp),
                        )
                        Text(
                            text = stringResource(R.string.world_script_debug_empty_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = cs.onSurface,
                            modifier = Modifier.padding(top = LocalLinkpointDensity.current.menuItemVerticalPadding),
                        )
                        Text(
                            text = stringResource(R.string.world_script_debug_empty_body),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            } else {
                items(visibleEntries, key = { it.id }) { entry ->
                    val activeLocaleTags = androidx.compose.ui.platform.LocalConfiguration.current.locales.toLanguageTags()
                    val ts = remember(entry.timestampMs, activeLocaleTags) { formatScriptDebugTimestamp(entry.timestampMs) }
                    val isRuntimeError = remember(entry.message) {
                        entry.message.contains("error", ignoreCase = true) ||
                            entry.message.contains("collision", ignoreCase = true) ||
                            entry.message.contains("exception", ignoreCase = true)
                    }
                    val (ex, ey, ez) = roundedScriptDebugCoords(entry.position)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                            .testTag("script_debug_entry_${entry.id}"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = LocalLinkpointDensity.current.textButtonHorizontalPadding),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = ts,
                                    fontFamily = LocalLinkpointLook.current.monoFontFamily,
                                    fontSize = timestampFontSize,
                                    lineHeight = timestampLineHeight,
                                    color = cs.onSurfaceVariant,
                                )
                                if (effectiveSelectedId == null) {
                                    Text(
                                        text = entry.objectName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = lp.warn,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = stringResource(R.string.world_script_debug_coords, ex, ey, ez),
                                        fontFamily = LocalLinkpointLook.current.monoFontFamily,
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
                                contentDescription = stringResource(R.string.world_script_debug_copy_line_cd),
                                tint = cs.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    ThemedHorizontalDivider(
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.sectionSpacing),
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
                        label = stringResource(R.string.world_script_debug_mirror_local_chat),
                        checked = mirrorToLocalChat,
                        onCheckedChange = onToggleMirrorToLocalChat,
                        modifier = Modifier.testTag("script_debug_mirror_local_chat_toggle"),
                    )
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                    ScriptDebugSwitchRow(
                        label = stringResource(R.string.world_script_debug_clear_on_close),
                        checked = clearOnClose,
                        onCheckedChange = onToggleClearOnClose,
                        modifier = Modifier.testTag("script_debug_clear_on_close_toggle"),
                    )
                }
            }
        }
    }
}

@Composable
private fun ScriptDebugTabItem(
    title: String,
    subtitle: String?,
    badgeCount: Int?,
    selected: Boolean,
    accentColor: androidx.compose.ui.graphics.Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val coordsBaseStyle = MaterialTheme.typography.labelSmall
    val coordsSize = metadataFontSize(coordsBaseStyle.fontSize)
    val coordsLineHeight = metadataLineHeight(coordsBaseStyle.fontSize, coordsBaseStyle.lineHeight)
    Column(
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
            .semantics { this.selected = selected }
            .audioClickable(
                role = Role.Tab,
                sound = if (selected) null else UiInteractionSound.TAB_SWITCH,
                onClick = onClick,
            )
            .padding(vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) accentColor else cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (badgeCount != null && badgeCount > 0) {
                ThemedSurface(
                    containerColor = cs.surfaceContainerHigh,
                    shape = look.badgeShape,
                ) {
                    Text(
                        text = badgeCount.toString(),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
        }
        if (subtitle != null) {
            Text(
                text = subtitle,
                fontFamily = LocalLinkpointLook.current.monoFontFamily,
                fontSize = coordsSize,
                lineHeight = coordsLineHeight,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            modifier = Modifier
                .padding(top = 4.dp)
                .width(if (selected) 36.dp else 0.dp)
                .height(2.dp)
                .background(if (selected) accentColor else cs.surface.copy(alpha = 0f), look.badgeShape),
        )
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
    Row(
        modifier = modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .audioToggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier
                .weight(1f)
                .padding(end = LocalLinkpointDensity.current.screenPadding),
        )
        ThemedSwitch(
            checked = checked,
            onCheckedChange = null,
        )
    }
}

/**
 * Interactive 2D overlay rendering floating amber warning badges over visible offending objects
 * in the 3D viewport. Collects [badgesFlow] inside this leaf composable so camera movement never
 * recomposes `WorldScreen`.
 */
@Composable
fun ProjectedScriptErrorOverlay(
    badgesFlow: StateFlow<List<ProjectedScriptErrorBadge>>,
    visible: Boolean,
    onSelectObject: (UUID) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!visible) return
    val badges by badgesFlow.collectAsStateWithLifecycle()
    if (badges.isEmpty()) return

    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val density = LocalDensity.current
    val reducedMotion = rememberReducedMotionEnabled()

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .testTag("world_script_error_overlay"),
    ) {
        val maxWidthPx = with(density) { maxWidth.toPx() }
        val maxHeightPx = with(density) { maxHeight.toPx() }
        val touchSizePx = with(density) { 48.dp.toPx() }
        val halfTouchPx = touchSizePx * 0.5f
        val edgeInsetPx = with(density) { 8.dp.toPx() }

        for (badge in badges) {
            val badgeCd = stringResource(
                R.string.world_script_debug_badge_cd,
                badge.objectName,
                badge.errorCount,
            )
            val clampedX = (badge.screenX - halfTouchPx)
                .coerceIn(edgeInsetPx, (maxWidthPx - touchSizePx - edgeInsetPx).coerceAtLeast(edgeInsetPx))
            val clampedY = (badge.screenY - halfTouchPx)
                .coerceIn(edgeInsetPx, (maxHeightPx - touchSizePx - edgeInsetPx).coerceAtLeast(edgeInsetPx))

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .offset { IntOffset(clampedX.roundToInt(), clampedY.roundToInt()) }
                    .size(48.dp)
                    .clip(look.badgeShape)
                    .semantics { contentDescription = badgeCd }
                    .audioClickable(role = Role.Button) { onSelectObject(badge.objectId) }
                    .testTag("world_script_error_badge_${badge.objectId}"),
            ) {
                val badgeBgColor = cs.hudOverlaySurface(look)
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
