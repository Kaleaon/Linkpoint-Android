package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.FlipToFront
import androidx.compose.material.icons.filled.OndemandVideo
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.world.HudOption
import app.linkpoint.viewer.world.HudTapMacro
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Formats read-only HUD layout size metadata from [HudOption.widthMeters] and [HudOption.heightMeters].
 * Returns pixel dimensions when [viewportHeightPx] > 0, viewport percentage otherwise, or `null` when
 * dimensions are unavailable (per FAKE_DATA_POLICY).
 */
internal fun formatHudSizeMetadata(
    option: HudOption,
    viewportHeightPx: Int,
    scaleFactor: Float = 1f,
): String? {
    val widthM = option.widthMeters?.takeIf { it.isFinite() && it > 0f } ?: return null
    val heightM = option.heightMeters?.takeIf { it.isFinite() && it > 0f } ?: return null
    val safeScale = scaleFactor.takeIf { it.isFinite() && it > 0f } ?: 1f
    return if (viewportHeightPx > 0) {
        val wPx = (widthM * safeScale * viewportHeightPx).roundToInt().coerceAtLeast(1)
        val hPx = (heightM * safeScale * viewportHeightPx).roundToInt().coerceAtLeast(1)
        "$wPx×$hPx px"
    } else {
        val wPct = (widthM * safeScale * 100f).roundToInt().coerceAtLeast(1)
        val hPct = (heightM * safeScale * 100f).roundToInt().coerceAtLeast(1)
        "$wPct% × $hPct%"
    }
}

private fun hudIdentityKey(option: HudOption): String = option.attachItemId?.toString()
    ?: option.fullId?.toString()
    ?: "local:${option.localId}"

/** Records a HUD detached during the current session, deduplicated by item/object identity. */
internal fun recordDetachedHud(
    detached: List<HudOption>,
    option: HudOption,
): List<HudOption> {
    val key = hudIdentityKey(option)
    return listOf(option) + detached.filterNot { hudIdentityKey(it) == key }
}

/** Removes any detached HUD entry that has since been re-attached and appears in [worn]. */
internal fun reconcileDetachedSessionHuds(
    detached: List<HudOption>,
    worn: List<HudOption>,
): List<HudOption> {
    if (detached.isEmpty() || worn.isEmpty()) return detached
    val wornAttachIds = worn.mapNotNull { it.attachItemId }.toHashSet()
    val wornFullIds = worn.mapNotNull { it.fullId }.toHashSet()
    val wornLocalIds = worn.map { it.localId }.toHashSet()
    return detached.filterNot { item ->
        (item.attachItemId != null && item.attachItemId in wornAttachIds) ||
            (item.fullId != null && item.fullId in wornFullIds) ||
            item.localId in wornLocalIds
    }
}

/** Per-item re-attach eligibility for a detached HUD entry. */
internal enum class HudReattachAvailability {
    Available,
    NotInInventory,
    InTrash,
}

/**
 * Evaluates whether a detached [HudOption] can be re-attached from [inventoryState],
 * distinguishing missing inventory items from items (or `AT_LINK` targets) in Trash.
 */
internal fun resolveHudReattachAvailability(
    option: HudOption,
    inventoryState: InventoryState,
): HudReattachAvailability {
    val itemId = option.attachItemId ?: return HudReattachAvailability.NotInInventory
    val item = inventoryState.findItem(itemId) ?: return HudReattachAvailability.NotInInventory
    return if (inventoryState.isItemOrTargetInTrash(item)) {
        HudReattachAvailability.InTrash
    } else {
        HudReattachAvailability.Available
    }
}

/**
 * Formats a non-success [OutfitActionResult] from HUD detach or re-attach actions using the shared
 * localized [InventoryActionLogic.formatOutfitActionResult] formatter, or returns `null` on success.
 */
internal fun formatHudOutfitActionError(
    context: Context,
    result: OutfitActionResult,
): String? = if (result is OutfitActionResult.Success) {
    null
} else {
    InventoryActionLogic.formatOutfitActionResult(context, result) { "" }
}

/**
 * Structured worn HUD management bottom sheet modeled on PR #225 `WornHudPanel.jsx`.
 * Provides bulk visibility/layout actions, per-HUD visibility switches with attachment slot and
 * size metadata, dedicated `Adjust` and error-styled `Detach` buttons, and a session `DETACHED`
 * section with one-tap `Re-attach`.
 */
@Composable
internal fun WornHudPanel(
    wornHuds: List<HudOption>,
    visibleHudIds: List<Long>,
    detachedHuds: List<HudOption>,
    viewportHeightPx: Int,
    hudScaleFor: (Long) -> Float,
    canReattach: (HudOption) -> Boolean,
    hasSharedMedia: (HudOption) -> Boolean,
    statusMessage: String?,
    statusIsError: Boolean,
    onShowAll: () -> Unit,
    onHideAll: () -> Unit,
    onOpenScaleAndPadding: () -> Unit,
    onToggleHudVisibility: (HudOption) -> Unit,
    onOpenHudMedia: (HudOption) -> Unit,
    onAdjustHud: (HudOption) -> Unit,
    onDetachHud: (HudOption) -> Unit,
    onReattachHud: (HudOption) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    onBringHudToFront: (HudOption) -> Unit = {},
    canShowHuds: Boolean = true,
    canTouchHud: (HudOption) -> Boolean = { true },
    rlvaRestrictionNotice: String? = null,
    mouselookHiddenNotice: String? = null,
    canMutateAttachments: Boolean = true,
    mutationBlockedNotice: String? = null,
    reattachAvailability: (HudOption) -> HudReattachAvailability = { option ->
        if (canReattach(option)) HudReattachAvailability.Available else HudReattachAvailability.NotInInventory
    },
    canDropHud: (HudOption) -> Boolean = { true },
    onDropHud: (HudOption) -> Unit = {},
    showAllTestTag: String = "world_hud_show_all",
    hideAllTestTag: String = "world_hud_hide_all",
    loupeModeEnabled: Boolean = false,
    onToggleLoupeMode: () -> Unit = {},
    macroRecordModeEnabled: Boolean = false,
    onToggleMacroRecordMode: () -> Unit = {},
    macroStripVisible: Boolean = true,
    onToggleMacroStripVisible: (Boolean) -> Unit = {},
    hudTapMacros: List<HudTapMacro> = emptyList(),
    onTriggerMacro: (HudTapMacro) -> Unit = {},
    onRenameMacro: (String, String) -> Unit = { _, _ -> },
    onMoveMacro: (String, Int) -> Unit = { _, _ -> },
    onDeleteMacro: (String) -> Unit = {},
    onDetachAllHuds: () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    var pendingDropHud by remember { mutableStateOf<HudOption?>(null) }
    var pendingDetachAllHuds by remember { mutableStateOf(false) }
    var renamingMacro by remember { mutableStateOf<HudTapMacro?>(null) }
    ThemedToolPanel(
        title = stringResource(R.string.world_hud_panel_title),
        accentColor = cs.primary,
        onClose = onClose,
        closeTestTag = "world_hud_panel_close",
        closeContentDescription = stringResource(R.string.world_hud_panel_close_cd),
        scrollableBody = true,
        embeddedInSheet = true,
        modifier = modifier
            .fillMaxWidth()
            .testTag("world_worn_hud_panel"),
    ) {
        if (!rlvaRestrictionNotice.isNullOrBlank()) {
            Text(
                text = rlvaRestrictionNotice,
                style = MaterialTheme.typography.labelMedium,
                color = cs.tertiary,
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointPoliteStatus()
                    .testTag("world_hud_rlva_notice"),
            )
        }
        if (!mouselookHiddenNotice.isNullOrBlank()) {
            Text(
                text = mouselookHiddenNotice,
                style = MaterialTheme.typography.labelMedium,
                color = cs.secondary,
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointPoliteStatus()
                    .testTag("world_hud_mouselook_notice"),
            )
        }
        if (!mutationBlockedNotice.isNullOrBlank()) {
            Text(
                text = mutationBlockedNotice,
                style = MaterialTheme.typography.labelMedium,
                color = cs.tertiary,
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointPoliteStatus()
                    .testTag("world_hud_mutation_blocked_notice"),
            )
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedButton(
                onClick = onShowAll,
                enabled = canShowHuds && wornHuds.isNotEmpty(),
                variant = ThemedButtonVariant.TONAL,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag(showAllTestTag),
            ) {
                Icon(LinkpointIcons.Action.VisibilityOn, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.world_hud_show_all))
            }
            ThemedButton(
                onClick = onHideAll,
                enabled = canShowHuds && wornHuds.isNotEmpty(),
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag(hideAllTestTag),
            ) {
                Icon(LinkpointIcons.Action.VisibilityOff, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.world_hud_hide_all))
            }
            ThemedButton(
                onClick = onOpenScaleAndPadding,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_hud_open_layout_settings"),
            ) {
                Icon(LinkpointIcons.System.Sliders, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.world_hud_menu_scale_padding))
            }
            ThemedButton(
                onClick = onToggleLoupeMode,
                enabled = canShowHuds && wornHuds.isNotEmpty(),
                variant = if (loupeModeEnabled) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_hud_loupe_toggle"),
            ) {
                Icon(LinkpointIcons.Action.Search, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.world_hud_loupe_toggle))
            }
            ThemedButton(
                onClick = onToggleMacroRecordMode,
                enabled = canShowHuds && wornHuds.isNotEmpty(),
                variant = if (macroRecordModeEnabled) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_hud_macro_record_toggle"),
            ) {
                Icon(LinkpointIcons.Action.Pin, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.world_hud_loupe_pin_macro))
            }
            ThemedButton(
                onClick = { pendingDetachAllHuds = true },
                enabled = canMutateAttachments && wornHuds.isNotEmpty(),
                variant = ThemedButtonVariant.OUTLINED,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
                border = LocalLinkpointLook.current.borderStroke(cs.error.copy(alpha = 0.55f)),
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_hud_detach_all"),
            ) {
                Icon(LinkpointIcons.Action.Decrease, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.world_hud_detach_all))
            }
        }

        if (!statusMessage.isNullOrBlank()) {
            Text(
                text = statusMessage,
                style = MaterialTheme.typography.labelMedium,
                color = if (statusIsError) cs.error else cs.primary,
                modifier = Modifier
                    .fillMaxWidth()
                    .linkpointPoliteStatus()
                    .testTag("world_hud_panel_status"),
            )
        }

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        Text(
            text = "${stringResource(R.string.world_hud_attached_section)} (${wornHuds.size})",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = cs.onSurfaceVariant,
            modifier = Modifier.testTag("world_hud_attached_section"),
        )

        if (wornHuds.isEmpty()) {
            Text(
                text = stringResource(R.string.world_hud_empty_attached),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("world_hud_empty_attached"),
            )
        } else {
            val effectiveVisibleIds = if (canShowHuds) visibleHudIds else emptyList()
            val frontHudId = effectiveVisibleIds.lastOrNull()
            val hasMultipleVisibleHuds = effectiveVisibleIds.size > 1
            val frontBadgeLabel = stringResource(R.string.world_hud_front_badge)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                for (option in wornHuds) {
                    val isShown = canShowHuds && option.localId in visibleHudIds
                    val isFrontHud = isShown && hasMultipleVisibleHuds && option.localId == frontHudId
                    val showBringToFront = isShown && hasMultipleVisibleHuds && option.localId != frontHudId
                    val statusLabel = stringResource(
                        if (isShown) R.string.world_hud_shown_badge else R.string.world_hud_hidden_badge,
                    )
                    val toggleCd = stringResource(R.string.world_hud_toggle_cd, option.label)
                    val bringToFrontCd = stringResource(R.string.world_hud_action_front_cd, option.label)
                    val sizeText = formatHudSizeMetadata(
                        option = option,
                        viewportHeightPx = viewportHeightPx,
                        scaleFactor = hudScaleFor(option.localId),
                    )
                    val metaText = listOfNotNull(
                        statusLabel,
                        if (isFrontHud) frontBadgeLabel else null,
                        option.pointName,
                        sizeText,
                    ).joinToString(" · ")

                    ThemedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("world_hud_row_${option.localId}"),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                ThemedSwitch(
                                    checked = isShown,
                                    onCheckedChange = { onToggleHudVisibility(option) },
                                    enabled = canShowHuds,
                                    modifier = Modifier
                                        .semantics {
                                            contentDescription = toggleCd
                                            stateDescription = statusLabel
                                        }
                                        .testTag("world_hud_toggle_${option.localId}"),
                                )
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                ) {
                                    Text(
                                        text = option.label,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = cs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = metaText,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.testTag("world_hud_meta_${option.localId}"),
                                    )
                                }
                            }
                            FlowRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                if (showBringToFront) {
                                    ThemedButton(
                                        onClick = { onBringHudToFront(option) },
                                        enabled = canShowHuds,
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .semantics {
                                                contentDescription = bringToFrontCd
                                            }
                                            .testTag("world_hud_front_${option.localId}"),
                                    ) {
                                        Icon(
                                            Icons.Filled.FlipToFront,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(stringResource(R.string.world_hud_action_front))
                                    }
                                }
                                if (hasSharedMedia(option)) {
                                    ThemedButton(
                                        onClick = { onOpenHudMedia(option) },
                                        enabled = canShowHuds && canTouchHud(option),
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .testTag("world_hud_media_${option.localId}"),
                                    ) {
                                        Icon(
                                            Icons.Filled.OndemandVideo,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(stringResource(R.string.world_shared_media_chip_label))
                                    }
                                }
                                ThemedButton(
                                    onClick = { onAdjustHud(option) },
                                    enabled = canShowHuds,
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("world_hud_adjust_${option.localId}"),
                                ) {
                                    Icon(
                                        LinkpointIcons.Action.MoveObject,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.world_hud_action_adjust))
                                }
                                if (canDropHud(option)) {
                                    ThemedButton(
                                        onClick = { pendingDropHud = option },
                                        enabled = canMutateAttachments,
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier
                                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                            .testTag("world_hud_drop_${option.localId}"),
                                    ) {
                                        Icon(
                                            Icons.Filled.ArrowDownward,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(stringResource(R.string.world_hud_action_drop))
                                    }
                                }
                                ThemedButton(
                                    onClick = { onDetachHud(option) },
                                    enabled = canMutateAttachments,
                                    variant = ThemedButtonVariant.OUTLINED,
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = cs.error),
                                    border = LocalLinkpointLook.current.borderStroke(color = cs.error.copy(alpha = 0.55f)),
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("world_hud_detach_${option.localId}"),
                                ) {
                                    Icon(
                                        Icons.Filled.RemoveCircleOutline,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.world_hud_action_detach))
                                }
                            }
                        }
                    }
                }
            }
        }

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "${stringResource(R.string.world_hud_macros_section)} (${hudTapMacros.size})",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("world_hud_macros_section"),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = stringResource(R.string.world_hud_macro_strip_toggle_label),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                )
                val stripToggleCd = stringResource(R.string.world_hud_macro_strip_toggle_label)
                ThemedSwitch(
                    checked = macroStripVisible,
                    onCheckedChange = onToggleMacroStripVisible,
                    modifier = Modifier
                        .semantics { contentDescription = stripToggleCd }
                        .testTag("world_hud_macro_strip_switch"),
                )
            }
        }

        if (hudTapMacros.isEmpty()) {
            Text(
                text = stringResource(R.string.world_hud_macros_empty_hint),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("world_hud_macros_empty"),
            )
        } else {
            val moveUpCd = stringResource(R.string.world_hud_macro_move_up_cd)
            val moveDownCd = stringResource(R.string.world_hud_macro_move_down_cd)
            val renameCd = stringResource(R.string.world_hud_macro_rename_cd)
            val deleteCd = stringResource(R.string.world_hud_macro_delete_cd)
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                hudTapMacros.forEachIndexed { idx, macro ->
                    ThemedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("world_hud_macro_row_${macro.id}"),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        AdaptiveContentActionRow(
                            horizontalSpacing = LocalLinkpointLook.current.densityTokens.microSpacing,
                            content = {
                                ThemedChip(
                                    onClick = { onTriggerMacro(macro) },
                                    enabled = canShowHuds,
                                    label = {
                                        Text(
                                            text = macro.label,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("world_hud_panel_macro_trigger_${macro.id}"),
                                )
                            },
                            actions = {
                                ThemedIconButton(
                                    onClick = { onMoveMacro(macro.id, -1) },
                                    enabled = idx > 0,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("world_hud_panel_macro_up_${macro.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Nav.ChevronUp,
                                        contentDescription = moveUpCd,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                ThemedIconButton(
                                    onClick = { onMoveMacro(macro.id, 1) },
                                    enabled = idx < hudTapMacros.lastIndex,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("world_hud_panel_macro_down_${macro.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Nav.ChevronDown,
                                        contentDescription = moveDownCd,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                ThemedIconButton(
                                    onClick = { renamingMacro = macro },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("world_hud_panel_macro_rename_${macro.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Edit,
                                        contentDescription = renameCd,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                                ThemedIconButton(
                                    onClick = { onDeleteMacro(macro.id) },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("world_hud_panel_macro_delete_${macro.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Trash,
                                        contentDescription = deleteCd,
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }

        if (detachedHuds.isNotEmpty()) {
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            Text(
                text = "${stringResource(R.string.world_hud_detached_section).uppercase(Locale.getDefault())} (${detachedHuds.size})",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("world_hud_detached_section"),
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                for (option in detachedHuds) {
                    val availability = reattachAvailability(option)
                    val reattachEnabled = canMutateAttachments && availability == HudReattachAvailability.Available
                    val unavailableReason = when (availability) {
                        HudReattachAvailability.Available -> null
                        HudReattachAvailability.NotInInventory -> stringResource(R.string.world_hud_reattach_unavailable)
                        HudReattachAvailability.InTrash -> stringResource(R.string.core_notice_item_in_trash_attach, option.label)
                    }
                    ThemedCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("world_hud_detached_row_${option.localId}"),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                            ) {
                                Text(
                                    text = option.label,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Medium,
                                    color = cs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = option.pointName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (unavailableReason != null) {
                                    Text(
                                        text = unavailableReason,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = cs.onSurfaceVariant,
                                        modifier = Modifier.testTag("world_hud_reattach_unavailable_${option.localId}"),
                                    )
                                }
                            }
                            ThemedButton(
                                onClick = { onReattachHud(option) },
                                enabled = reattachEnabled,
                                variant = ThemedButtonVariant.TONAL,
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("world_hud_reattach_${option.localId}"),
                            ) {
                                Icon(
                                    LinkpointIcons.Action.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.world_hud_action_reattach))
                            }
                        }
                    }
                }
            }
        }
    }

    if (pendingDetachAllHuds) {
        DetachAllHudsConfirmDialog(
            confirmEnabled = canMutateAttachments && wornHuds.isNotEmpty(),
            confirmTestTag = "world_hud_detach_all_confirm",
            cancelTestTag = "world_hud_detach_all_cancel",
            onConfirm = {
                pendingDetachAllHuds = false
                onDetachAllHuds()
            },
            onDismiss = { pendingDetachAllHuds = false },
        )
    }

    pendingDropHud?.let { target ->
        DropHudConfirmDialog(
            hudName = target.label,
            confirmTestTag = "world_hud_drop_confirm",
            cancelTestTag = "world_hud_drop_cancel",
            onConfirm = {
                pendingDropHud = null
                onDropHud(target)
            },
            onDismiss = { pendingDropHud = null },
        )
    }

    renamingMacro?.let { target ->
        HudTapMacroNameDialog(
            title = stringResource(R.string.world_hud_macro_rename_title),
            initialLabel = target.label,
            hudLabel = target.hudLabel.ifBlank { target.label },
            confirmLabel = stringResource(R.string.world_hud_macro_save_button),
            onConfirm = { nextLabel ->
                renamingMacro = null
                onRenameMacro(target.id, nextLabel)
            },
            onDismiss = { renamingMacro = null },
        )
    }
}

/** Shared confirmation dialog shown before dropping a worn HUD onto land via `ObjectDrop`. */
@Composable
internal fun DropHudConfirmDialog(
    hudName: String,
    confirmTestTag: String,
    cancelTestTag: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.world_hud_drop_confirm_title)) },
        text = {
            Text(
                text = stringResource(
                    R.string.world_hud_drop_confirm_body,
                    LocaleFormatters.isolateBidi(hudName),
                ),
            )
        },
        confirmButton = {
            ThemedButton(
                onClick = onConfirm,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag(confirmTestTag),
            ) {
                Text(stringResource(R.string.world_hud_drop_confirm_action))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag(cancelTestTag),
            ) {
                Text(stringResource(R.string.settings_cache_settings_cancel))
            }
        },
    )
}

/** Confirmation dialog shown before detaching all worn HUDs in one batch. */
@Composable
internal fun DetachAllHudsConfirmDialog(
    confirmEnabled: Boolean = true,
    confirmTestTag: String,
    cancelTestTag: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.world_hud_detach_all_confirm_title)) },
        text = { Text(stringResource(R.string.world_hud_detach_all_confirm_body)) },
        confirmButton = {
            ThemedButton(
                onClick = onConfirm,
                enabled = confirmEnabled,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag(confirmTestTag),
            ) {
                Text(stringResource(R.string.world_hud_detach_all))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag(cancelTestTag),
            ) {
                Text(stringResource(R.string.settings_cache_settings_cancel))
            }
        },
    )
}
