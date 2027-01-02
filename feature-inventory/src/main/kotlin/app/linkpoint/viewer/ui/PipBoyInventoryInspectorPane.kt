package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AttachConflictPreview
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.InventoryItemTagEntry
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.themedAudioClickable
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

const val PIPBOY_COMPACT_INSPECTOR_MAX_FIELDS_DP = 180f
const val PIPBOY_COMPACT_INSPECTOR_CHROME_ESTIMATE_DP = 112f
const val PIPBOY_COMPACT_INSPECTOR_MIN_FIELDS_DP = 44f

data class PipBoyCompactInspectorBudget(
    val canExpand: Boolean,
    val maxDockHeight: Dp,
    val maxFieldsHeight: Dp,
)

fun computePipBoyCompactInspectorBudget(
    availableHeight: Dp,
    reservedSiblingHeight: Dp = 0.dp,
): PipBoyCompactInspectorBudget {
    val maxDockHeight = (
        availableHeight -
            DEFAULT_MIN_PANE_SIZE_DP.dp -
            reservedSiblingHeight.coerceAtLeast(0.dp)
        ).coerceAtLeast(0.dp)
    val remainingForFields = maxDockHeight - PIPBOY_COMPACT_INSPECTOR_CHROME_ESTIMATE_DP.dp
    val canExpand = remainingForFields >= PIPBOY_COMPACT_INSPECTOR_MIN_FIELDS_DP.dp
    val maxFieldsHeight = remainingForFields
        .coerceAtLeast(0.dp)
        .coerceAtMost(PIPBOY_COMPACT_INSPECTOR_MAX_FIELDS_DP.dp)
    return PipBoyCompactInspectorBudget(
        canExpand = canExpand,
        maxDockHeight = maxDockHeight,
        maxFieldsHeight = maxFieldsHeight,
    )
}

fun shouldShowPipBoyCompactInspectorDock(
    isSplitHostActive: Boolean,
    imeOpen: Boolean,
    compactHeaderFolded: Boolean,
    canExpand: Boolean,
): Boolean {
    if (isSplitHostActive || imeOpen) return false
    if (compactHeaderFolded && !canExpand) return false
    return true
}
fun resolveLiveFocusedTarget(
    focusedTarget: InventoryTarget?,
    inv: InventoryState,
): InventoryTarget? = when (focusedTarget) {
    null -> null
    is InventoryTarget.Folder -> inv.folders[focusedTarget.folder.id]?.let { InventoryTarget.Folder(it) }
    is InventoryTarget.Item -> inv.findItem(focusedTarget.item.id)?.let { InventoryTarget.Item(it) }
}

@Composable
fun PipBoyInventoryInspectorPane(
    target: InventoryTarget?,
    inv: InventoryState,
    host: ViewerHost,
    wornWearables: Map<WearableType, List<WornWearable>>,
    wornAttachmentIds: Set<UUID>,
    isConnected: Boolean,
    isOutfitSwapBusy: Boolean,
    mutationBusy: Boolean,
    isWidePane: Boolean,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onOpenFolder: (InventoryFolder) -> Unit,
    onOpenItem: (InventoryItem) -> Unit,
    onTeleportLandmark: (InventoryItem) -> Unit,
    onAttachPicker: (InventoryItem) -> Unit,
    onWearFolderOutfit: (InventoryFolder, Boolean) -> Unit,
    onRemoveFolderOutfit: (InventoryFolder) -> Unit,
    onOpenMoreSheet: (InventoryTarget) -> Unit,
    onOutfitNotice: (String) -> Unit,
    onOutfitError: (String) -> Unit,
    modifier: Modifier = Modifier,
    compactMaxFieldsHeight: Dp = PIPBOY_COMPACT_INSPECTOR_MAX_FIELDS_DP.dp,
    isOpenSimGrid: Boolean = false,
    onEditGesture: (InventoryItem) -> Unit = {},
    onApplySettingsLocally: (InventoryItem) -> Unit = {},
    onAttachConflict: ((AttachConflictPreview) -> Unit)? = null,
    tagEntry: InventoryItemTagEntry? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val ruleWidth = look.panelBorder?.width ?: 1.dp
    val ctx = LocalContext.current
    val lp = LocalLinkpoint.current
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val envLockedByRlva = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !host.session.rlva.canSetEnvironment()
    }
    val contrastTokens = resolvePipBoyRuntimeContrastTokens(
        colorScheme = cs,
        isLight = lp.isLight,
        trackOutline = lp.trackOutline,
        highContrast = look.highContrast,
    )
    val canMutateOutfit = InventoryActionLogic.canMutateOutfit(isConnected, isOutfitSwapBusy) && !mutationBusy

    fun routeOutcome(
        result: OutfitActionResult,
        fallbackErrorMessage: String? = null,
        successMessage: (OutfitActionResult.Success) -> String,
    ) {
        val outcome = InventoryActionLogic.formatOutfitActionOutcome(ctx, result, fallbackErrorMessage, successMessage)
        InventoryActionLogic.dispatchOutfitActionOutcome(
            outcome = outcome,
            onNotice = onOutfitNotice,
            onError = onOutfitError,
        )
    }

    val containerModifier = modifier
        .background(cs.surface)
        .testTag(if (isWidePane) "inventory_pipboy_inspector_pane" else "inventory_pipboy_inspector_dock")
    val fieldsScrollState = rememberScrollState()

    Column(modifier = containerModifier) {
        if (!isWidePane) {
            ThemedHorizontalDivider(thickness = ruleWidth, color = contrastTokens.sectionDivider)
            val toggleCd = stringResource(
                if (expanded) {
                    FeatureInventoryR.string.inventory_pipboy_inspector_collapse_cd
                } else {
                    FeatureInventoryR.string.inventory_pipboy_inspector_expand_cd
                },
            )
            val headerTitle = target?.name?.uppercase(Locale.getDefault())
                ?: stringResource(FeatureInventoryR.string.inventory_pipboy_inspector_no_target)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .background(cs.surfaceContainerLow)
                    .themedAudioClickable(
                        role = Role.Button,
                        shape = look.tileShape,
                        hapticEffect = HapticEffect.CHIP_TAP,
                        onClick = onToggleExpanded,
                    )
                    .testTag("inventory_pipboy_inspector_toggle")
                    .clearAndSetSemantics {
                        contentDescription = "$toggleCd: $headerTitle"
                    }
                    .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                Text(
                    text = if (target != null) "> $headerTitle" else headerTitle,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = cs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = if (expanded) "[-]" else "[+]",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = cs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    softWrap = false,
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(cs.surfaceContainerLow)
                    .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.textButtonHorizontalPadding),
            ) {
                Text(
                    text = stringResource(FeatureInventoryR.string.inventory_pipboy_inspector_heading),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp,
                    color = cs.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(if (target != null) 0.45f else 1f),
                )
                if (target != null) {
                    Text(
                        text = target.name.uppercase(Locale.getDefault()),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.End,
                        modifier = Modifier.weight(0.55f),
                    )
                }
            }
            ThemedHorizontalDivider(thickness = ruleWidth, color = contrastTokens.sectionDivider)
        }

        if (isWidePane || expanded) {
            if (target == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (isWidePane) Modifier.weight(1f) else Modifier.padding(vertical = LocalLinkpointDensity.current.cardPadding))
                        .padding(horizontal = LocalLinkpointDensity.current.listSpacing),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        text = stringResource(FeatureInventoryR.string.inventory_pipboy_inspector_empty),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                    )
                }
            } else {
                val typeValue: String
                val stateValue: String
                val permsValue: String
                val pathValue: String
                val descValue: String

                when (target) {
                    is InventoryTarget.Folder -> {
                        val folder = target.folder
                        val isUserProtected = inv.isUserProtectedFolder(folder.id)
                        val isSuitcaseFolder = isOpenSimGrid && folder.isSuitcase
                        typeValue = if (isSuitcaseFolder) {
                            "${stringResource(FeatureInventoryR.string.inventory_pipboy_state_folder)} · ${
                                stringResource(FeatureInventoryR.string.inventory_suitcase_badge).uppercase(Locale.getDefault())
                            }"
                        } else {
                            stringResource(FeatureInventoryR.string.inventory_pipboy_state_folder)
                        }
                        val childCount = InventoryActionLogic.directChildren(inv, folder.id).size +
                            (inv.items[folder.id]?.size ?: 0)
                        val countText = pluralStringResource(FeatureInventoryR.plurals.inventory_folder_item_count, childCount, childCount)
                        val statusTokens = buildList {
                            if (isUserProtected) {
                                add(stringResource(FeatureInventoryR.string.inventory_protected_folder_lock_cd).uppercase(Locale.getDefault()))
                            }
                            if (isSuitcaseFolder) {
                                add(stringResource(FeatureInventoryR.string.inventory_suitcase_badge).uppercase(Locale.getDefault()))
                            }
                        }
                        stateValue = if (statusTokens.isEmpty()) {
                            countText
                        } else {
                            "$countText · ${statusTokens.joinToString(" · ")}"
                        }
                        permsValue = if (isUserProtected) {
                            stringResource(FeatureInventoryR.string.inventory_protected_folder_lock_cd).uppercase(Locale.getDefault())
                        } else {
                            "—"
                        }
                        pathValue = inv.folderBreadcrumb(folder.id).ifBlank { "—" }
                        descValue = if (isSuitcaseFolder) {
                            stringResource(FeatureInventoryR.string.inventory_suitcase_badge_cd)
                        } else {
                            "—"
                        }
                    }

                    is InventoryTarget.Item -> {
                        val item = target.item
                        val targetId = inv.linkTargetId(item)
                        val wornEntry = InventoryActionLogic.findWornWearable(inv, item, wornWearables)
                        val isAttached = InventoryActionLogic.isItemAttached(item, inv, wornAttachmentIds)
                        val resolvedWearableType = inv.resolveWearableType(item)
                        val attachPoint = if (isAttached) {
                            host.session.resolveAttachmentPointName(targetId)?.takeIf { it.isNotBlank() }
                        } else {
                            null
                        }
                        typeValue = InventoryActionLogic.assetTypeLabel(inv, item, ctx)
                        stateValue = when {
                            wornEntry != null -> stringResource(
                                FeatureInventoryR.string.inventory_pipboy_state_worn,
                                stringResource(wornEntry.wearableType.labelRes()).uppercase(Locale.getDefault()),
                            )

                            isAttached && attachPoint != null -> stringResource(
                                FeatureInventoryR.string.inventory_pipboy_state_attached_point,
                                attachPoint.uppercase(Locale.getDefault()),
                            )

                            isAttached -> stringResource(FeatureInventoryR.string.inventory_pipboy_state_attached)

                            resolvedWearableType != null -> stringResource(
                                FeatureInventoryR.string.inventory_pipboy_state_unequipped,
                                stringResource(resolvedWearableType.labelRes()).uppercase(Locale.getDefault()),
                            )

                            else -> stringResource(FeatureInventoryR.string.inventory_pipboy_state_stored)
                        }
                        permsValue = if (item.isLink) {
                            stringResource(FeatureInventoryR.string.inventory_pipboy_state_link)
                        } else {
                            item.permissionSummary().ifBlank { "—" }
                        }
                        pathValue = inv.folderBreadcrumb(item.parentId).ifBlank { "—" }
                        descValue = item.description.trim().ifBlank { "—" }
                    }
                }

                val detailsModifier = if (isWidePane) {
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(fieldsScrollState)
                        .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                } else {
                    Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .heightIn(max = compactMaxFieldsHeight)
                        .verticalScroll(fieldsScrollState)
                        .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.compactSpacing)
                }

                Column(
                    modifier = detailsModifier.testTag("inventory_pipboy_inspector_fields"),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    PipBoyTelemetryFieldRow(
                        label = stringResource(FeatureInventoryR.string.inventory_pipboy_inspector_field_type),
                        value = typeValue,
                        tag = "inventory_pipboy_field_type",
                    )
                    PipBoyTelemetryFieldRow(
                        label = stringResource(FeatureInventoryR.string.inventory_pipboy_inspector_field_layer),
                        value = stateValue,
                        valueColor = cs.primary,
                        tag = "inventory_pipboy_field_state",
                    )
                    PipBoyTelemetryFieldRow(
                        label = stringResource(FeatureInventoryR.string.inventory_pipboy_inspector_field_perms),
                        value = permsValue,
                        tag = "inventory_pipboy_field_perms",
                    )
                    PipBoyTelemetryFieldRow(
                        label = stringResource(FeatureInventoryR.string.inventory_pipboy_inspector_field_path),
                        value = pathValue,
                        tag = "inventory_pipboy_field_path",
                    )
                    PipBoyTelemetryFieldRow(
                        label = stringResource(FeatureInventoryR.string.inventory_pipboy_inspector_field_desc),
                        value = descValue,
                        maxLines = if (isWidePane) 3 else 1,
                        tag = "inventory_pipboy_field_desc",
                    )
                    tagEntry?.colorLabel?.let { colorLabel ->
                        PipBoyTelemetryFieldRow(
                            label = stringResource(FeatureInventoryR.string.inventory_tags_section_color_label).uppercase(Locale.getDefault()),
                            value = stringResource(colorLabel.labelRes()),
                            valueColor = cs.primary,
                            tag = "inventory_pipboy_field_color_label",
                        )
                    }
                    if (tagEntry != null && tagEntry.tags.isNotEmpty()) {
                        PipBoyTelemetryFieldRow(
                            label = stringResource(FeatureInventoryR.string.inventory_tags_section_tags).uppercase(Locale.getDefault()),
                            value = tagEntry.tags.joinToString(" ") { "#$it" },
                            maxLines = if (isWidePane) 3 else 2,
                            tag = "inventory_pipboy_field_tags",
                        )
                    }
                }

                ThemedHorizontalDivider(thickness = ruleWidth, color = contrastTokens.sectionDivider)

                val mandatoryBodyPartNotice = if (target is InventoryTarget.Item) {
                    val effType = inv.effectiveAssetType(target.item)
                    val wornEntry = if (
                        effType == InventoryActionLogic.ASSET_CLOTHING ||
                        effType == InventoryActionLogic.ASSET_BODY_PART
                    ) {
                        InventoryActionLogic.findWornWearable(inv, target.item, wornWearables)
                    } else {
                        null
                    }
                    if (wornEntry?.isMandatoryBodyPart == true) {
                        stringResource(FeatureInventoryR.string.social_info_required_body_part_cannot_be)
                    } else {
                        null
                    }
                } else {
                    null
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing)
                        .testTag("inventory_pipboy_inspector_actions"),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    when (target) {
                        is InventoryTarget.Folder -> {
                            PipBoyInspectorActionButton(
                                label = stringResource(FeatureInventoryR.string.inventory_pipboy_action_open),
                                enabled = !mutationBusy,
                                primary = true,
                                onClick = { onOpenFolder(target.folder) },
                                modifier = Modifier.testTag("inventory_pipboy_action_open"),
                            )
                            if (InventoryActionLogic.canWearFolder(inv, target.folder)) {
                                PipBoyInspectorActionButton(
                                    label = stringResource(FeatureInventoryR.string.inventory_pipboy_action_wear),
                                    enabled = canMutateOutfit,
                                    onClick = { onWearFolderOutfit(target.folder, true) },
                                    modifier = Modifier.testTag("inventory_pipboy_action_wear"),
                                )
                                PipBoyInspectorActionButton(
                                    label = stringResource(FeatureInventoryR.string.inventory_pipboy_action_add),
                                    enabled = canMutateOutfit,
                                    onClick = { onWearFolderOutfit(target.folder, false) },
                                    modifier = Modifier.testTag("inventory_pipboy_action_add"),
                                )
                                PipBoyInspectorActionButton(
                                    label = stringResource(FeatureInventoryR.string.inventory_pipboy_action_remove),
                                    enabled = canMutateOutfit,
                                    onClick = { onRemoveFolderOutfit(target.folder) },
                                    modifier = Modifier.testTag("inventory_pipboy_action_remove"),
                                )
                            }
                        }

                        is InventoryTarget.Item -> {
                            val item = target.item
                            val resolved = inv.resolveItem(item)
                            val targetId = inv.linkTargetId(item)
                            val effectiveType = inv.effectiveAssetType(item)
                            val activeWornItemIds = remember(inv, wornWearables, wornAttachmentIds) {
                                inv.activeWornItemIds(
                                    wornWearables = wornWearables,
                                    wornAttachmentIds = wornAttachmentIds,
                                )
                            }
                            val caps = remember(inv, target, activeWornItemIds) {
                                InventoryActionLogic.capabilitiesFor(
                                    state = inv,
                                    target = target,
                                    activeWornItemIds = activeWornItemIds,
                                )
                            }
                            when (effectiveType) {
                                InventoryActionLogic.ASSET_CLOTHING,
                                InventoryActionLogic.ASSET_BODY_PART,
                                -> {
                                    val wornEntry = InventoryActionLogic.findWornWearable(inv, item, wornWearables)
                                    val wt = wornEntry?.wearableType ?: inv.resolveWearableType(item)
                                    val takeOffFailedMsg = stringResource(
                                        FeatureInventoryR.string.inventory_takeoff_failed,
                                        LocaleFormatters.isolateBidi(item.name),
                                    )
                                    if (caps.canUseItemActions) {
                                        PipBoyInspectorActionButton(
                                            label = stringResource(FeatureInventoryR.string.inventory_pipboy_action_wear),
                                            enabled = canMutateOutfit,
                                            primary = wornEntry == null,
                                            onClick = {
                                                val isLibraryItem = inv.isLibraryItem(resolved)
                                                routeOutcome(host.session.wearItemResult(item, replace = true)) { ok ->
                                                    formatPipBoyOutfitDetail(ctx, ok.detail, isLibraryItem, FeatureInventoryR.string.world_drop_wearing_item, item.name)
                                                }
                                            },
                                            modifier = Modifier.testTag("inventory_pipboy_action_wear"),
                                        )
                                        if (wt == null || wt.isStackable) {
                                            PipBoyInspectorActionButton(
                                                label = stringResource(FeatureInventoryR.string.inventory_pipboy_action_add),
                                                enabled = canMutateOutfit,
                                                onClick = {
                                                    val isLibraryItem = inv.isLibraryItem(resolved)
                                                    routeOutcome(host.session.wearItemResult(item, replace = false)) { ok ->
                                                        formatPipBoyOutfitDetail(ctx, ok.detail, isLibraryItem, FeatureInventoryR.string.social_info_notice_added_item, item.name)
                                                    }
                                                },
                                                modifier = Modifier.testTag("inventory_pipboy_action_add"),
                                            )
                                        }
                                    }
                                    if (wornEntry != null) {
                                        val canTakeOff = InventoryActionLogic.canTakeOffWearable(
                                            isConnected = isConnected,
                                            isOutfitMutationBusy = isOutfitSwapBusy,
                                            isMandatory = wornEntry.isMandatoryBodyPart,
                                        ) && !mutationBusy
                                        PipBoyInspectorActionButton(
                                            label = stringResource(FeatureInventoryR.string.inventory_pipboy_action_remove),
                                            enabled = canTakeOff,
                                            primary = !wornEntry.isMandatoryBodyPart,
                                            stateDescription = mandatoryBodyPartNotice,
                                            onClick = {
                                                routeOutcome(
                                                    host.session.takeOffWearableItemResult(wornEntry.itemId),
                                                    takeOffFailedMsg,
                                                ) {
                                                    ctx.getString(FeatureInventoryR.string.social_info_remove_from_layer, item.name)
                                                }
                                            },
                                            modifier = Modifier.testTag("inventory_pipboy_action_remove"),
                                        )
                                    }
                                }

                                InventoryActionLogic.ASSET_OBJECT,
                                InventoryActionLogic.ASSET_MESH,
                                -> {
                                    val isAttached = InventoryActionLogic.isItemAttached(item, inv, wornAttachmentIds)
                                    val attachFailedMsg = stringResource(
                                        FeatureInventoryR.string.inventory_attach_failed,
                                        LocaleFormatters.isolateBidi(item.name),
                                    )
                                    if (caps.canUseItemActions) {
                                        PipBoyInspectorActionButton(
                                            label = stringResource(FeatureInventoryR.string.inventory_pipboy_action_wear),
                                            enabled = canMutateOutfit,
                                            primary = !isAttached,
                                            onClick = {
                                                performPipBoyInlineAttach(
                                                    host, inv, ctx, item, resolved, add = false, attachFailedMsg,
                                                    FeatureInventoryR.string.social_info_notice_attached_item, onAttachConflict, onOutfitNotice, onOutfitError,
                                                )
                                            },
                                            modifier = Modifier.testTag("inventory_pipboy_action_wear"),
                                        )
                                        PipBoyInspectorActionButton(
                                            label = stringResource(FeatureInventoryR.string.inventory_pipboy_action_add),
                                            enabled = canMutateOutfit,
                                            onClick = {
                                                performPipBoyInlineAttach(
                                                    host, inv, ctx, item, resolved, add = true, attachFailedMsg,
                                                    FeatureInventoryR.string.social_info_notice_added_item, onAttachConflict, onOutfitNotice, onOutfitError,
                                                )
                                            },
                                            modifier = Modifier.testTag("inventory_pipboy_action_add"),
                                        )
                                        PipBoyInspectorActionButton(
                                            label = stringResource(FeatureInventoryR.string.inventory_pipboy_action_attach),
                                            enabled = canMutateOutfit,
                                            onClick = { onAttachPicker(item) },
                                            modifier = Modifier.testTag("inventory_pipboy_action_attach"),
                                        )
                                    }
                                    if (isAttached) {
                                        PipBoyInspectorActionButton(
                                            label = stringResource(FeatureInventoryR.string.inventory_pipboy_action_remove),
                                            enabled = canMutateOutfit,
                                            primary = true,
                                            onClick = {
                                                val pointName = host.session.resolveAttachmentPointName(targetId).orEmpty()
                                                routeOutcome(host.session.detachInventoryItemResult(targetId, pointName)) {
                                                    ctx.getString(FeatureInventoryR.string.social_info_detach)
                                                }
                                            },
                                            modifier = Modifier.testTag("inventory_pipboy_action_remove"),
                                        )
                                    }
                                }

                                InventoryActionLogic.ASSET_LANDMARK -> {
                                    if (caps.canUseItemActions) {
                                        PipBoyInspectorActionButton(
                                            label = stringResource(FeatureInventoryR.string.inventory_pipboy_action_teleport),
                                            enabled = !mutationBusy,
                                            primary = true,
                                            onClick = { onTeleportLandmark(resolved) },
                                            modifier = Modifier.testTag("inventory_pipboy_action_teleport"),
                                        )
                                    }
                                }

                                InventoryActionLogic.ASSET_NOTECARD,
                                InventoryActionLogic.ASSET_TEXTURE,
                                InventoryActionLogic.ASSET_SCRIPT,
                                InventoryActionLogic.ASSET_MATERIAL,
                                InventoryActionLogic.ASSET_SOUND,
                                InventoryActionLogic.ASSET_ANIMATION,
                                InventoryActionLogic.ASSET_LINK_FOLDER,
                                -> {
                                    if (caps.canUseItemActions) {
                                        PipBoyInspectorActionButton(
                                            label = stringResource(FeatureInventoryR.string.inventory_pipboy_action_open),
                                            enabled = !mutationBusy,
                                            primary = true,
                                            onClick = { onOpenItem(item) },
                                            modifier = Modifier.testTag("inventory_pipboy_action_open"),
                                        )
                                    }
                                }

                                InventoryActionLogic.ASSET_GESTURE -> {
                                    if (caps.canUseItemActions) {
                                        PipBoyInspectorGestureActions(
                                            resolved = resolved,
                                            host = host,
                                            ctx = ctx,
                                            mutationBusy = mutationBusy,
                                            onEditGesture = onEditGesture,
                                            onOutfitNotice = onOutfitNotice,
                                        )
                                    }
                                }

                                InventoryActionLogic.ASSET_SETTINGS -> {
                                    if (caps.canUseItemActions) {
                                        PipBoyInspectorSettingsAction(
                                            resolved = resolved,
                                            mutationBusy = mutationBusy,
                                            envLockedByRlva = envLockedByRlva,
                                            onApplySettingsLocally = onApplySettingsLocally,
                                        )
                                    }
                                }

                                else -> Unit
                            }
                        }
                    }

                    PipBoyInspectorActionButton(
                        label = stringResource(FeatureInventoryR.string.inventory_pipboy_action_more),
                        enabled = !mutationBusy,
                        onClick = { onOpenMoreSheet(target) },
                        modifier = Modifier.testTag("inventory_pipboy_action_more"),
                    )
                }
                mandatoryBodyPartNotice?.let { notice ->
                    Text(
                        text = notice,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = LocalLinkpointDensity.current.listSpacing, end = LocalLinkpointDensity.current.listSpacing, bottom = LocalLinkpointDensity.current.compactSpacing)
                            .testTag("inventory_pipboy_mandatory_body_part_notice"),
                    )
                }
            }
        }
    }
}
