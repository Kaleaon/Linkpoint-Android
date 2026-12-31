package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.linkpoint.core.model.AttachConflictPreview
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.previewAttachConflict
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.PIP_BOY_MIN_TOUCH_TARGET
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointBringIntoViewOnFocus
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.resolvePipBoyTacticalAccentColor
import app.linkpoint.viewer.ui.components.themedEnabledState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.Locale
import app.linkpoint.feature.inventory.R as InventoryR
import app.linkpoint.feature.worldtools.R as WorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun rememberPipBoySectionDividerColor(): Color {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    return remember(cs, lp.isLight, lp.trackOutline, look.highContrast) {
        resolvePipBoyRuntimeContrastTokens(
            colorScheme = cs,
            isLight = lp.isLight,
            trackOutline = lp.trackOutline,
            highContrast = look.highContrast,
        ).sectionDivider
    }
}

internal fun pipBoyInventoryLeadingHeaderItemCount(
    hasQuickRecents: Boolean,
    hasTopThumbTabs: Boolean = false,
    hasFoldedCommandBar: Boolean = false,
    hasSmartCollections: Boolean = false,
    hasStatusBanners: Boolean = false,
): Int {
    var count = 0
    if (hasTopThumbTabs) count++
    if (hasFoldedCommandBar) count++
    if (hasSmartCollections) count++
    if (hasStatusBanners) count++
    if (hasQuickRecents) count++
    return count
}

internal fun pipBoyInventoryLeadingHeaderItems(
    topThumbTabsContent: (@Composable () -> Unit)? = null,
    foldedCommandBarContent: (@Composable () -> Unit)? = null,
    smartCollectionsContent: (@Composable () -> Unit)? = null,
    statusBannersContent: (@Composable () -> Unit)? = null,
    quickRecentsHeaderItems: List<InventoryScrollHeaderItem> = emptyList(),
): List<InventoryScrollHeaderItem> = buildList {
    if (topThumbTabsContent != null) {
        add(InventoryScrollHeaderItem(key = "pipboy_header_thumb_tabs", content = topThumbTabsContent))
    }
    if (foldedCommandBarContent != null) {
        add(InventoryScrollHeaderItem(key = "pipboy_header_command_bar", content = foldedCommandBarContent))
    }
    if (smartCollectionsContent != null) {
        add(InventoryScrollHeaderItem(key = "pipboy_header_smart_collections", content = smartCollectionsContent))
    }
    if (statusBannersContent != null) {
        add(InventoryScrollHeaderItem(key = "pipboy_header_status_banners", content = statusBannersContent))
    }
    addAll(quickRecentsHeaderItems)
}

internal fun pipBoyQuickRecentsLeadingHeaderItems(
    host: ViewerHost,
    inv: InventoryState,
    tab: InventoryTab,
    isGlobalSearch: Boolean,
    quickRecentItems: List<InventoryItem>,
    collapsed: Boolean,
    busy: Boolean,
    onToggleCollapsed: () -> Unit,
    onItemTap: (InventoryItem) -> Unit,
): List<InventoryScrollHeaderItem> {
    if (tab != InventoryTab.ALL || isGlobalSearch || quickRecentItems.isEmpty()) {
        return emptyList()
    }
    return listOf(
        InventoryScrollHeaderItem(key = "pipboy_header_quick_recents") {
            val cs = MaterialTheme.colorScheme
            val lp = LocalLinkpoint.current
            val look = LocalLinkpointLook.current
            val contrastTokens = remember(cs, lp.isLight, lp.trackOutline, look.highContrast) {
                resolvePipBoyRuntimeContrastTokens(
                    colorScheme = cs,
                    isLight = lp.isLight,
                    trackOutline = lp.trackOutline,
                    highContrast = look.highContrast,
                )
            }
            val ruleWidth = look.panelBorder?.width ?: 1.dp
            Column(modifier = Modifier.fillMaxWidth()) {
                InventoryQuickRecentsStrip(
                    host = host,
                    inv = inv,
                    recentItems = quickRecentItems,
                    collapsed = collapsed,
                    busy = busy,
                    onToggleCollapsed = onToggleCollapsed,
                    onItemTap = onItemTap,
                    horizontalPadding = LocalLinkpointDensity.current.listSpacing,
                )
                ThemedHorizontalDivider(
                    thickness = ruleWidth,
                    color = contrastTokens.sectionDivider,
                )
            }
        },
    )
}

internal fun applyPipBoyInventorySettingsLocally(
    host: ViewerHost,
    ctx: Context,
    uiScope: CoroutineScope,
    item: InventoryItem,
    onNotice: (String) -> Unit,
) {
    uiScope.launch {
        try {
            val applied = host.auroraWeather.applyInventorySettingsLocally(item)
            onNotice(
                if (applied != null) {
                    ctx.getString(R.string.social_info_notice_applied_settings_local, item.name)
                } else {
                    ctx.getString(WorldToolsR.string.social_info_notice_env_restricted_rlva)
                },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onNotice(e.toUserFacingError(ctx, fallbackResId = R.string.social_info_notice_apply_settings_failed))
        }
    }
}

@Composable
internal fun PipBoyInspectorGestureActions(
    resolved: InventoryItem,
    host: ViewerHost,
    ctx: Context,
    mutationBusy: Boolean,
    onEditGesture: (InventoryItem) -> Unit,
    onOutfitNotice: (String) -> Unit,
) {
    PipBoyInspectorActionButton(
        label = stringResource(InventoryR.string.social_info_edit_gesture).uppercase(Locale.getDefault()),
        enabled = !mutationBusy,
        primary = true,
        onClick = { onEditGesture(resolved) },
        modifier = Modifier.testTag("inventory_pipboy_action_edit_gesture"),
    )
    PipBoyInspectorActionButton(
        label = stringResource(InventoryR.string.social_info_play_gesture).uppercase(Locale.getDefault()),
        enabled = !mutationBusy,
        onClick = {
            runCatching { host.session.playGestureItem(resolved) }
                .onFailure {
                    onOutfitNotice(it.toUserFacingError(ctx, fallbackResId = UiComponentsR.string.core_error_offline))
                }
        },
        modifier = Modifier.testTag("inventory_pipboy_action_play_gesture"),
    )
}

@Composable
internal fun PipBoyInspectorSettingsAction(
    resolved: InventoryItem,
    mutationBusy: Boolean,
    envLockedByRlva: Boolean,
    onApplySettingsLocally: (InventoryItem) -> Unit,
) {
    val lockedDescription = if (envLockedByRlva) {
        stringResource(UiComponentsR.string.world_phototools_sky_env_locked_rlva)
    } else {
        null
    }
    PipBoyInspectorActionButton(
        label = stringResource(InventoryR.string.inventory_settings_apply_local).uppercase(Locale.getDefault()),
        enabled = !mutationBusy && !envLockedByRlva,
        primary = !envLockedByRlva,
        stateDescription = lockedDescription,
        onClick = { onApplySettingsLocally(resolved) },
        modifier = Modifier.testTag("inventory_pipboy_action_apply_settings"),
    )
}

@Composable
internal fun PipBoyInspectorActionButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
    stateDescription: String? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val contrastTokens = remember(cs, lp.isLight, lp.trackOutline, look.highContrast) {
        resolvePipBoyRuntimeContrastTokens(
            colorScheme = cs,
            isLight = lp.isLight,
            trackOutline = lp.trackOutline,
            highContrast = look.highContrast,
        )
    }
    val activeBorder = remember(cs.primary, cs.surface, look.highContrast) {
        resolvePipBoyTacticalAccentColor(
            accentColor = cs.primary,
            surfaceBackground = cs.surface,
            highContrast = look.highContrast,
        )
    }
    val bg = if (primary) cs.primary else Color.Transparent
    val fg = if (primary) cs.onPrimary else cs.primary
    ThemedSurface(
        onClick = onClick,
        enabled = enabled,
        role = ThemedSurfaceRole.TILE,
        shape = look.buttonShape,
        containerColor = bg,
        contentColor = fg,
        border = look.borderStroke(
            color = if (enabled) activeBorder else contrastTokens.inactiveBorder,
            width = look.panelBorder?.width ?: 1.dp,
        ),
        applySurfaceTreatment = false,
        modifier = modifier
            .defaultMinSize(minWidth = PIP_BOY_MIN_TOUCH_TARGET, minHeight = PIP_BOY_MIN_TOUCH_TARGET)
            .linkpointBringIntoViewOnFocus()
            .semantics {
                role = Role.Button
                if (stateDescription != null) {
                    this.stateDescription = stateDescription
                }
            }
            .padding(vertical = 4.dp)
            .themedEnabledState(enabled),
    ) {
        Box(
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                softWrap = false,
            )
        }
    }
}

@Composable
internal fun PipBoyTelemetryFieldRow(
    label: String,
    value: String,
    tag: String,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    maxLines: Int = 1,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(tag),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        Text(
            text = "$label:",
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = cs.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            softWrap = false,
            modifier = Modifier.defaultMinSize(minWidth = PIP_BOY_MIN_TOUCH_TARGET),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = valueColor,
            maxLines = maxLines,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

internal fun formatPipBoyOutfitDetail(
    context: Context,
    detail: String?,
    isLibraryItem: Boolean,
    fallbackResId: Int,
    itemName: String,
): String = if (isLibraryItem && !detail.isNullOrBlank()) {
    detail
} else {
    context.getString(fallbackResId, itemName)
}

internal fun performPipBoyInlineAttach(
    host: ViewerHost,
    inv: InventoryState,
    ctx: Context,
    item: InventoryItem,
    resolved: InventoryItem,
    add: Boolean,
    attachFailedMsg: String,
    fallbackNoticeRes: Int,
    onAttachConflict: ((AttachConflictPreview) -> Unit)?,
    onOutfitNotice: (String) -> Unit,
    onOutfitError: (String) -> Unit,
) {
    val preview = host.session.previewAttachConflict(item, attachmentPt = 0, add = add)
    if (preview.requiresResolution && onAttachConflict != null) {
        onAttachConflict(preview)
        return
    }
    val isLibraryItem = inv.isLibraryItem(resolved)
    val res = host.session.attachInventoryItemResult(item, attachmentPt = 0, add = add)
    val outcome = InventoryActionLogic.formatOutfitActionOutcome(ctx, res, attachFailedMsg) { ok ->
        formatPipBoyOutfitDetail(ctx, ok.detail, isLibraryItem, fallbackNoticeRes, item.name)
    }
    InventoryActionLogic.dispatchOutfitActionOutcome(
        outcome = outcome,
        onNotice = onOutfitNotice,
        onError = onOutfitError,
    )
}
