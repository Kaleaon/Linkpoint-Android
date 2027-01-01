package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.BulkContentAssetType
import app.linkpoint.core.model.BulkContentPermissionScope
import app.linkpoint.core.model.BulkContentPermissionsProgress
import app.linkpoint.core.model.BulkContentPermissionsResult
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLinearProgressIndicator
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import app.linkpoint.feature.buildstudio.R as BuildStudioR

/**
 * Payload emitted when the resident taps Apply in [BuildStudioBulkContentPermissionsSheet].
 */
data class BuildStudioBulkContentPermissionsRequest(
    val scope: BulkContentPermissionScope,
    val assetTypes: Set<BulkContentAssetType>,
    val shareWithGroup: Boolean,
    val allowEveryoneCopy: Boolean,
    val nextOwnerMask: Long,
)

/**
 * Stateful host for [BuildStudioBulkContentPermissionsSheet] used by [BuildStudioSheet].
 * Manages batch execution, live progress, cancellation, and status reporting.
 */
@Composable
fun BuildStudioBulkContentPermissionsHost(
    backend: BuildMutationBackend,
    selectedObject: SimObject,
    linksetMembers: List<SimObject>,
    inspectInfo: ObjectInspectInfo?,
    propsMap: Map<UUID, ObjectInspectInfo>,
    canMutate: Boolean,
    readOnlyMessage: String,
    onDismiss: () -> Unit,
    onStatus: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val objectName = inspectInfo?.name?.ifBlank { null }
        ?: viewerStringResource("world_object_fallback_name", "Object #%1\$d", selectedObject.localId)
    val effectiveMembers = remember(selectedObject, linksetMembers) {
        linksetMembers.ifEmpty { listOf(selectedObject) }
    }
    val modifiableLinksetPrimCount = remember(effectiveMembers, propsMap, backend.isLiveSession, backend.selfId, backend.activeGroupId) {
        effectiveMembers.count { prim ->
            val info = prim.fullId?.let { propsMap[it] } ?: backend.inspectInfoFor(prim.localId)
            hasVerifiedCachedPrimProperties(info, isLiveSession = backend.isLiveSession) &&
                ObjectPermissionsLogic.canModifyObject(info, backend.selfId, backend.activeGroupId)
        }
    }
    val selectedPrimModifiableCount = remember(selectedObject, inspectInfo, propsMap, backend.isLiveSession, backend.selfId, backend.activeGroupId) {
        val resolvedInfo = inspectInfo
            ?: selectedObject.fullId?.let { propsMap[it] }
            ?: backend.inspectInfoFor(selectedObject.localId)
        if (hasVerifiedCachedPrimProperties(resolvedInfo, isLiveSession = backend.isLiveSession) &&
            ObjectPermissionsLogic.canModifyObject(resolvedInfo, backend.selfId, backend.activeGroupId)
        ) {
            1
        } else {
            0
        }
    }

    var applying by remember(selectedObject.localId) { mutableStateOf(false) }
    var progress by remember(selectedObject.localId) { mutableStateOf<BulkContentPermissionsProgress?>(null) }
    var result by remember(selectedObject.localId) { mutableStateOf<BulkContentPermissionsResult?>(null) }
    var activeJob by remember(selectedObject.localId) { mutableStateOf<Job?>(null) }
    val disposed = remember(selectedObject.localId) { AtomicBoolean(false) }

    DisposableEffect(selectedObject.localId) {
        disposed.set(false)
        onDispose {
            disposed.set(true)
            activeJob?.cancel()
            activeJob = null
        }
    }

    BuildStudioBulkContentPermissionsSheet(
        objectName = objectName,
        totalLinksetPrims = effectiveMembers.size,
        modifiableLinksetPrimCount = modifiableLinksetPrimCount,
        selectedPrimModifiableCount = selectedPrimModifiableCount,
        canMutate = canMutate,
        readOnlyMessage = readOnlyMessage,
        applying = applying,
        progress = progress,
        result = result,
        onApply = { request ->
            if (!canMutate || applying) return@BuildStudioBulkContentPermissionsSheet
            activeJob?.cancel()
            applying = true
            result = null
            progress = BulkContentPermissionsProgress(
                processedPrims = 0,
                totalPrims = if (request.scope == BulkContentPermissionScope.ENTIRE_LINKSET) effectiveMembers.size else 1,
                processedItems = 0,
                totalMatchingItems = 0,
                updatedItems = 0,
                skippedItems = 0,
                failedItems = 0,
                fetchingInventories = true,
            )
            activeJob = scope.launch {
                try {
                    val outcome = backend.bulkUpdateTaskInventoryPermissions(
                        selectedLocalId = selectedObject.localId,
                        includeLinkset = request.scope == BulkContentPermissionScope.ENTIRE_LINKSET,
                        assetTypes = request.assetTypes.mapTo(LinkedHashSet()) { it.assetTypeCode },
                        desiredNextOwnerMask = request.nextOwnerMask,
                        shareWithGroup = request.shareWithGroup,
                        allowEveryoneCopy = request.allowEveryoneCopy,
                        onProgress = { snap -> progress = snap },
                        onError = { err -> onStatus(err, true) },
                    )
                    if (outcome != null) {
                        result = outcome
                        onStatus(
                            formatBulkContentPermissionsSummary(context, outcome),
                            outcome.failedItems > 0 || outcome.skippedPrims > 0,
                        )
                    }
                } catch (e: CancellationException) {
                    val snap = progress
                    val cancelledResult = BulkContentPermissionsResult(
                        traversedPrims = snap?.processedPrims ?: 0,
                        skippedPrims = 0,
                        updatedItems = snap?.updatedItems ?: 0,
                        skippedItems = snap?.skippedItems ?: 0,
                        failedItems = snap?.failedItems ?: 0,
                        cancelled = true,
                    )
                    result = cancelledResult
                    if (!disposed.get()) {
                        onStatus(
                            formatBulkContentPermissionsSummary(context, cancelledResult),
                            cancelledResult.failedItems > 0 || cancelledResult.skippedPrims > 0,
                        )
                    }
                    throw e
                } finally {
                    applying = false
                    activeJob = null
                }
            }
        },
        onCancelApply = {
            activeJob?.cancel()
            activeJob = null
            applying = false
        },
        onDismiss = {
            if (!applying) {
                onDismiss()
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BuildStudioBulkContentPermissionsSheet(
    objectName: String,
    totalLinksetPrims: Int,
    modifiableLinksetPrimCount: Int,
    modifier: Modifier = Modifier,
    selectedPrimModifiableCount: Int = if (modifiableLinksetPrimCount > 0) 1 else 0,
    canMutate: Boolean,
    readOnlyMessage: String = viewerStringResource("world_build_studio_features_read_only", "You do not have modify permission for this object."),
    applying: Boolean,
    progress: BulkContentPermissionsProgress?,
    result: BulkContentPermissionsResult?,
    initialScope: BulkContentPermissionScope = if (totalLinksetPrims > 1) {
        BulkContentPermissionScope.ENTIRE_LINKSET
    } else {
        BulkContentPermissionScope.SELECTED_PRIM
    },
    initialAssetTypes: Set<BulkContentAssetType> = DEFAULT_SELECTED_ASSET_TYPES,
    onApply: (BuildStudioBulkContentPermissionsRequest) -> Unit,
    onCancelApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    val density = LocalLinkpointDensity.current
    val lookDensity = LocalLinkpointLook.current.densityTokens

    var scope by remember { mutableStateOf(initialScope) }
    var selectedAssetTypes by remember { mutableStateOf(initialAssetTypes) }
    var shareWithGroup by remember { mutableStateOf(false) }
    var allowEveryoneCopy by remember { mutableStateOf(false) }
    var nextOwnerMask by remember { mutableLongStateOf(ObjectPermissionsLogic.PERM_COPY) }

    val controlsInteractive = canMutate && !applying
    val hasValidNextOwner =
        (nextOwnerMask and (ObjectPermissionsLogic.PERM_COPY or ObjectPermissionsLogic.PERM_TRANSFER)) != 0L
    val canApply = controlsInteractive && selectedAssetTypes.isNotEmpty() && hasValidNextOwner

    val latestApplying by rememberUpdatedState(applying)
    val sheetState = rememberModalBottomSheetState(
        skipPartiallyExpanded = true,
        confirmValueChange = { targetValue ->
            !(targetValue == SheetValue.Hidden && latestApplying)
        },
    )

    val displayedModifiablePrims = if (scope == BulkContentPermissionScope.ENTIRE_LINKSET) {
        modifiableLinksetPrimCount
    } else {
        selectedPrimModifiableCount
    }
    val primSubtitleCount = viewerPluralStringResource(
        "world_build_studio_bulk_content_perms_modifiable_prims",
        "%1\$d modifiable prim",
        "%1\$d modifiable prims",
        displayedModifiablePrims,
        displayedModifiablePrims,
    )
    val headerSubtitle = "$objectName · $primSubtitleCount"

    ThemedBottomSheet(
        onDismissRequest = { if (!applying) onDismiss() },
        title = stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_title),
        subtitle = headerSubtitle,
        subtitleTestTag = "bulk_content_header_subtitle",
        sheetState = sheetState,
        onClose = { if (!applying) onDismiss() },
        closeTestTag = "bulk_content_close",
        closeContentDescription = viewerStringResource("world_build_studio_close", "Close"),
        canDismiss = !applying,
        scrollableBody = true,
        compactHeightScrollAdaptive = true,
        modifier = modifier.testTag("build_bulk_content_permissions_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        footer = {
            val contentCs = MaterialTheme.colorScheme
            if (applying && progress != null) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointPoliteStatus(mergeDescendants = true)
                        .testTag("bulk_content_progress"),
                    verticalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                ) {
                    if (progress.fetchingInventories || progress.totalMatchingItems <= 0) {
                        ThemedLinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_fetching, progress.processedPrims, progress.totalPrims.coerceAtLeast(1)),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier.testTag("bulk_content_progress_text"),
                        )
                    } else {
                        ThemedLinearProgressIndicator(
                            progress = {
                                (progress.processedItems.toFloat() / progress.totalMatchingItems.toFloat())
                                    .coerceIn(0f, 1f)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            text = viewerPluralStringResource(
                                "world_build_studio_bulk_content_perms_progress",
                                "Updating %1\$d of %2\$d matching item · %3\$d skipped",
                                "Updating %1\$d of %2\$d matching items · %3\$d skipped",
                                progress.totalMatchingItems,
                                progress.processedItems,
                                progress.totalMatchingItems,
                                progress.skippedItems,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier.testTag("bulk_content_progress_text"),
                        )
                    }
                }
            } else if (result != null) {
                val hasWarningOrFailure = result.failedItems > 0 || result.skippedPrims > 0
                val summaryText = when {
                    result.skippedPrims > 0 && result.cancelled -> stringResource(
                        BuildStudioR.string.world_build_studio_bulk_content_perms_summary_cancelled_with_skipped_prims,
                        result.updatedItems,
                        result.skippedItems,
                        result.failedItems,
                        result.skippedPrims,
                    )

                    result.skippedPrims > 0 -> stringResource(
                        BuildStudioR.string.world_build_studio_bulk_content_perms_summary_with_skipped_prims,
                        result.updatedItems,
                        result.skippedItems,
                        result.failedItems,
                        result.skippedPrims,
                    )

                    result.cancelled -> stringResource(
                        BuildStudioR.string.world_build_studio_bulk_content_perms_summary_cancelled,
                        result.updatedItems,
                        result.skippedItems,
                        result.failedItems,
                    )

                    else -> stringResource(
                        BuildStudioR.string.world_build_studio_bulk_content_perms_summary,
                        result.updatedItems,
                        result.skippedItems,
                        result.failedItems,
                    )
                }
                val summaryColor = if (hasWarningOrFailure) contentCs.error else contentCs.onSurfaceVariant
                val summaryIcon = when {
                    hasWarningOrFailure -> LinkpointIcons.Status.Warning
                    result.cancelled -> LinkpointIcons.Status.Info
                    else -> LinkpointIcons.Status.Confirm
                }
                val summaryLiveModifier = if (hasWarningOrFailure) {
                    Modifier.linkpointAssertiveAlert(mergeDescendants = true)
                } else {
                    Modifier.linkpointPoliteStatus(mergeDescendants = true)
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(summaryLiveModifier)
                        .testTag("bulk_content_result_summary"),
                    horizontalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = summaryIcon,
                        contentDescription = null,
                        tint = summaryColor,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.bodySmall,
                        color = summaryColor,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            ThemedFlowActionRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalSpacing = lookDensity.compactSpacing,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedButton(
                    onClick = {
                        if (applying) {
                            onCancelApply()
                        } else {
                            onDismiss()
                        }
                    },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("bulk_content_cancel"),
                ) {
                    Text(viewerStringResource("action_cancel", "Cancel"))
                }
                ThemedButton(
                    onClick = {
                        onApply(
                            BuildStudioBulkContentPermissionsRequest(
                                scope = scope,
                                assetTypes = selectedAssetTypes,
                                shareWithGroup = shareWithGroup,
                                allowEveryoneCopy = allowEveryoneCopy,
                                nextOwnerMask = nextOwnerMask,
                            ),
                        )
                    },
                    enabled = canApply,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("bulk_content_apply"),
                ) {
                    Text(stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_apply))
                }
            }
        },
    ) {
        val frostedCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(lookDensity.sectionSpacing),
        ) {
            if (!canMutate) {
                ThemedInlineStatusBanner(
                    message = readOnlyMessage,
                    tone = StatusBadgeTone.ERROR,
                    icon = LinkpointIcons.Status.Warning,
                    modifier = Modifier.testTag("bulk_content_readonly_banner"),
                )
            }

            // Scope Selector
            Column(verticalArrangement = Arrangement.spacedBy(lookDensity.listSpacing)) {
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_scope_label),
                    style = MaterialTheme.typography.titleMedium,
                    color = frostedCs.onSurface,
                    modifier = Modifier.linkpointHeading(),
                )
                FlowRow(
                    modifier = Modifier.selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(lookDensity.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                ) {
                    val selectedPrimActive = scope == BulkContentPermissionScope.SELECTED_PRIM
                    ThemedChip(
                        selected = selectedPrimActive,
                        enabled = controlsInteractive,
                        role = Role.RadioButton,
                        onClick = { scope = BulkContentPermissionScope.SELECTED_PRIM },
                        leadingIcon = if (selectedPrimActive) {
                            {
                                Icon(
                                    imageVector = LinkpointIcons.Status.Confirm,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        } else {
                            null
                        },
                        label = {
                            Text(stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_scope_selected))
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("bulk_content_scope_selected_prim"),
                    )
                    val linksetActive = scope == BulkContentPermissionScope.ENTIRE_LINKSET
                    ThemedChip(
                        selected = linksetActive,
                        enabled = controlsInteractive,
                        role = Role.RadioButton,
                        onClick = { scope = BulkContentPermissionScope.ENTIRE_LINKSET },
                        leadingIcon = if (linksetActive) {
                            {
                                Icon(
                                    imageVector = LinkpointIcons.Status.Confirm,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        } else {
                            null
                        },
                        label = {
                            Text(stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_scope_linkset))
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("bulk_content_scope_entire_linkset"),
                    )
                }
            }

            // Section 1: Asset Types
            Column(verticalArrangement = Arrangement.spacedBy(lookDensity.listSpacing)) {
                AdaptiveCompactEntityHeader(
                    trailingSpacing = lookDensity.microSpacing,
                    title = {
                        Text(
                            text = stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_asset_types),
                            style = MaterialTheme.typography.titleMedium,
                            color = frostedCs.onSurface,
                            modifier = Modifier.linkpointHeading(),
                        )
                    },
                    trailing = {
                        // fillMaxWidth=false: the default would take the whole
                        // header row and starve the weighted title to 0dp.
                        ThemedFlowActionRow(
                            horizontalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                            verticalSpacing = lookDensity.microSpacing,
                            itemVerticalAlignment = Alignment.CenterVertically,
                            fillMaxWidth = false,
                        ) {
                            ThemedButton(
                                onClick = { selectedAssetTypes = BulkContentAssetType.entries.toSet() },
                                enabled = controlsInteractive,
                                variant = ThemedButtonVariant.TEXT,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("bulk_content_asset_all"),
                            ) {
                                Text(stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_all))
                            }
                            ThemedButton(
                                onClick = { selectedAssetTypes = emptySet() },
                                enabled = controlsInteractive,
                                variant = ThemedButtonVariant.TEXT,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("bulk_content_asset_clear"),
                            ) {
                                Text(stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_clear))
                            }
                        }
                    },
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(lookDensity.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                ) {
                    BulkContentAssetType.entries.forEach { assetType ->
                        val isSelected = assetType in selectedAssetTypes
                        ThemedChip(
                            checked = isSelected,
                            enabled = controlsInteractive,
                            onClick = {
                                selectedAssetTypes = if (isSelected) {
                                    selectedAssetTypes - assetType
                                } else {
                                    selectedAssetTypes + assetType
                                }
                            },
                            leadingIcon = if (isSelected) {
                                {
                                    Icon(
                                        imageVector = LinkpointIcons.Status.Confirm,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            label = { Text(assetTypeLabel(assetType)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("bulk_content_asset_${assetType.name.lowercase()}"),
                        )
                    }
                }
                if (controlsInteractive && selectedAssetTypes.isEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .linkpointAssertiveAlert(mergeDescendants = true)
                            .testTag("bulk_content_asset_error"),
                        horizontalArrangement = Arrangement.spacedBy(lookDensity.microSpacing),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Status.Warning,
                            contentDescription = null,
                            tint = frostedCs.error,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_select_asset_type_error),
                            style = MaterialTheme.typography.bodySmall,
                            color = frostedCs.error,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // Section 2: Permissions
            Column(verticalArrangement = Arrangement.spacedBy(lookDensity.listSpacing)) {
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_permissions),
                    style = MaterialTheme.typography.titleMedium,
                    color = frostedCs.onSurface,
                    modifier = Modifier.linkpointHeading(),
                )
                ThemedSurface(
                    role = ThemedSurfaceRole.TILE,
                    containerColor = frostedCs.surfaceContainerLow,
                    shape = LocalLinkpointLook.current.cardShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = lookDensity.microSpacing),
                    ) {
                        ThemedSwitchRow(
                            title = stringResource(BuildStudioR.string.world_build_studio_perms_share_group),
                            checked = shareWithGroup,
                            enabled = controlsInteractive,
                            onCheckedChange = { shareWithGroup = it },
                            modifier = Modifier.testTag("bulk_content_perm_group_share"),
                        )
                        ThemedSwitchRow(
                            title = stringResource(BuildStudioR.string.world_build_studio_perms_everyone_copy),
                            checked = allowEveryoneCopy,
                            enabled = controlsInteractive,
                            onCheckedChange = { allowEveryoneCopy = it },
                            modifier = Modifier.testTag("bulk_content_perm_everyone_copy"),
                        )
                        ThemedHorizontalDivider(
                            modifier = Modifier.padding(
                                horizontal = density.controlHorizontalPadding,
                                vertical = lookDensity.microSpacing,
                            ),
                        )
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .semantics { isTraversalGroup = true },
                        ) {
                            Text(
                                text = stringResource(BuildStudioR.string.world_build_studio_perms_next_owner),
                                style = MaterialTheme.typography.labelMedium,
                                color = frostedCs.onSurfaceVariant,
                                modifier = Modifier
                                    .padding(
                                        horizontal = density.controlHorizontalPadding,
                                        vertical = lookDensity.microSpacing,
                                    )
                                    .linkpointHeading(),
                            )
                            val updateNextOwner: (Long, Boolean) -> Unit = { bit, checked ->
                                val desired = if (checked) {
                                    nextOwnerMask or bit
                                } else {
                                    nextOwnerMask and bit.inv()
                                }
                                nextOwnerMask = ObjectPermissionsLogic.sanitizeNextOwnerMask(
                                    ownerMask = ObjectPermissionsLogic.PERM_ALL,
                                    desiredNextOwnerMask = desired,
                                    toggledBit = bit,
                                )
                            }
                            ThemedSwitchRow(
                                title = viewerStringResource("world_build_studio_perm_modify", "Modify"),
                                checked = (nextOwnerMask and ObjectPermissionsLogic.PERM_MODIFY) != 0L,
                                enabled = controlsInteractive,
                                onCheckedChange = { updateNextOwner(ObjectPermissionsLogic.PERM_MODIFY, it) },
                                modifier = Modifier.testTag("bulk_content_perm_next_modify"),
                            )
                            ThemedSwitchRow(
                                title = viewerStringResource("world_build_studio_perm_copy", "Copy"),
                                checked = (nextOwnerMask and ObjectPermissionsLogic.PERM_COPY) != 0L,
                                enabled = controlsInteractive,
                                onCheckedChange = { updateNextOwner(ObjectPermissionsLogic.PERM_COPY, it) },
                                modifier = Modifier.testTag("bulk_content_perm_next_copy"),
                            )
                            ThemedSwitchRow(
                                title = viewerStringResource("world_build_studio_perm_transfer", "Transfer"),
                                checked = (nextOwnerMask and ObjectPermissionsLogic.PERM_TRANSFER) != 0L,
                                enabled = controlsInteractive,
                                onCheckedChange = { updateNextOwner(ObjectPermissionsLogic.PERM_TRANSFER, it) },
                                modifier = Modifier.testTag("bulk_content_perm_next_transfer"),
                            )
                        }
                    }
                }
                Text(
                    text = stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = frostedCs.onSurfaceVariant,
                )
            }

            Spacer(modifier = Modifier.height(density.itemSpacing))
        }
    }
}

private val ZERO_UUID = UUID(0L, 0L)

private fun hasVerifiedCachedPrimProperties(
    info: ObjectInspectInfo?,
    isLiveSession: Boolean,
): Boolean {
    if (info == null || info.ownerMask == 0L) return false
    if (!isLiveSession) return true
    return info.ownerId?.let { it != ZERO_UUID } == true ||
        info.groupId?.let { it != ZERO_UUID } == true
}

private fun formatBulkContentPermissionsSummary(
    context: Context,
    result: BulkContentPermissionsResult,
): String = when {
    result.skippedPrims > 0 && result.cancelled -> context.getString(
        BuildStudioR.string.world_build_studio_bulk_content_perms_summary_cancelled_with_skipped_prims,
        result.updatedItems,
        result.skippedItems,
        result.failedItems,
        result.skippedPrims,
    )

    result.skippedPrims > 0 -> context.getString(
        BuildStudioR.string.world_build_studio_bulk_content_perms_summary_with_skipped_prims,
        result.updatedItems,
        result.skippedItems,
        result.failedItems,
        result.skippedPrims,
    )

    result.cancelled -> context.getString(
        BuildStudioR.string.world_build_studio_bulk_content_perms_summary_cancelled,
        result.updatedItems,
        result.skippedItems,
        result.failedItems,
    )

    else -> context.getString(
        BuildStudioR.string.world_build_studio_bulk_content_perms_summary,
        result.updatedItems,
        result.skippedItems,
        result.failedItems,
    )
}

private val DEFAULT_SELECTED_ASSET_TYPES: Set<BulkContentAssetType> = setOf(
    BulkContentAssetType.SCRIPT,
    BulkContentAssetType.NOTECARD,
    BulkContentAssetType.TEXTURE,
)

@Composable
private fun assetTypeLabel(assetType: BulkContentAssetType): String = when (assetType) {
    BulkContentAssetType.SCRIPT -> stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_asset_script)
    BulkContentAssetType.NOTECARD -> stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_asset_notecard)
    BulkContentAssetType.TEXTURE -> stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_asset_texture)
    BulkContentAssetType.OBJECT -> stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_asset_object)
    BulkContentAssetType.ANIMATION -> stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_asset_animation)
    BulkContentAssetType.SOUND -> stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_asset_sound)
    BulkContentAssetType.LANDMARK -> stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_asset_landmark)
    BulkContentAssetType.CLOTHING -> stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_asset_clothing)
    BulkContentAssetType.BODY_PART -> stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_asset_body_part)
    BulkContentAssetType.GESTURE -> stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_asset_gesture)
    BulkContentAssetType.SETTINGS -> stringResource(BuildStudioR.string.world_build_studio_bulk_content_perms_asset_settings)
}
