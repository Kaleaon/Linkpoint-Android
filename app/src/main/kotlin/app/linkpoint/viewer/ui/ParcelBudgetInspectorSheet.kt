package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.CapabilityResourceResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.BatchObjectCostProgress
import app.linkpoint.core.scene.ParcelBudgetAggregator
import app.linkpoint.core.scene.ParcelBudgetMetric
import app.linkpoint.core.scene.ParcelBudgetObjectRow
import app.linkpoint.core.scene.ParcelBudgetSnapshot
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedHudIconButton
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.world.shared.ObjectBudgetBadgeData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.UUID

/**
 * Projects a [ParcelBudgetSnapshot] into renderer-ready [ObjectBudgetBadgeData] entries keyed by
 * object `localId`. Pure CPU transform — switching [metric] updates 3D badges immediately without
 * re-fetching cached `GetObjectCost` or `LandResources` data.
 */
internal fun buildObjectBudgetBadges(
    snapshot: ParcelBudgetSnapshot,
    metric: ParcelBudgetMetric,
): Map<Long, ObjectBudgetBadgeData> {
    if (snapshot.rows.isEmpty()) return emptyMap()
    val result = LinkedHashMap<Long, ObjectBudgetBadgeData>(snapshot.rows.size)
    for (row in snapshot.rows) {
        val severity = row.severityFor(metric)
        val badgeText = row.formatMetricValue(metric)
        result[row.localId] = ObjectBudgetBadgeData(
            localId = row.localId,
            fullId = row.fullId,
            objectName = row.name,
            metric = metric,
            metricValueText = badgeText,
            severity = severity,
        )
    }
    return result
}

@Composable
internal fun parcelBudgetMetricLabel(metric: ParcelBudgetMetric): String = when (metric) {
    ParcelBudgetMetric.LAND_IMPACT -> stringResource(R.string.world_parcel_budget_metric_land_impact)
    ParcelBudgetMetric.SCRIPT_KB -> stringResource(R.string.world_parcel_budget_metric_script_kb)
    ParcelBudgetMetric.TEXTURE_VRAM -> stringResource(R.string.world_parcel_budget_metric_texture_vram)
    ParcelBudgetMetric.COMBINED -> stringResource(R.string.world_parcel_budget_metric_combined)
}

@Composable
internal fun WorldObjectBudgetXRayHudChip(
    metric: ParcelBudgetMetric,
    minHeight: Dp,
    onCycleMetric: () -> Unit,
    onDisable: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val metricLabel = parcelBudgetMetricLabel(metric)
    val chipCd = stringResource(R.string.world_parcel_budget_xray_chip_cd, metricLabel)
    val offCd = stringResource(R.string.world_parcel_budget_xray_off_cd)
    val effectiveMinHeight = minHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET)
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ThemedHudChip(
            label = stringResource(R.string.world_parcel_budget_xray_chip_label, metricLabel),
            icon = LinkpointIcons.System.PerformanceFps,
            checked = true,
            accent = cs.tertiary,
            playInteractionSound = false,
            onClick = onCycleMetric,
            modifier = Modifier
                .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = effectiveMinHeight)
                .semantics { contentDescription = chipCd }
                .testTag("world_object_budget_xray_chip"),
        )
        ThemedHudIconButton(
            onClick = onDisable,
            active = true,
            accent = cs.tertiary,
            modifier = Modifier
                .defaultMinSize(minWidth = HUD_MIN_TOUCH_TARGET, minHeight = effectiveMinHeight)
                .semantics { contentDescription = offCd }
                .testTag("world_object_budget_xray_off_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Close,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
internal fun ParcelBudgetInspectorSheet(
    host: ViewerHost,
    onFocusObject: ((ParcelBudgetObjectRow) -> Unit)? = null,
    onInspectObject: ((ParcelBudgetObjectRow) -> Unit)? = null,
    onClose: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val parcel by host.session.parcel.collectAsStateWithLifecycle()
    val capabilities by host.session.capabilities.collectAsStateWithLifecycle()
    val activeMetric by host.objectBudgetMetric.collectAsStateWithLifecycle()
    val xrayEnabled by host.objectBudgetXRayEnabled.collectAsStateWithLifecycle()
    val scopedLandResourcesReport by host.parcelLandResourcesReport.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val position by host.session.agentPosition.collectAsStateWithLifecycle()
    val parcelRevision by host.session.parcelPropertiesRevision.collectAsStateWithLifecycle()
    val highlightedLocalId by host.parcelBudgetFocusLocalId.collectAsStateWithLifecycle()
    val activeBeacon by host.activeBeacon.collectAsStateWithLifecycle()

    val parcelKey = remember(parcel, connectionState, region, position, parcelRevision) {
        host.session.currentParcelBudgetScope()
    }
    val landResourcesReport = scopedLandResourcesReport?.takeIf { it.first == parcelKey }?.second
    val canManage = parcelKey?.let(host.session::canReturnParcelBudgetObjects) == true
    val hasObjectCostCap = remember(capabilities) {
        capabilities.containsKey("GetObjectCost")
    }
    val hasLandResourcesCap = remember(capabilities) {
        capabilities.containsKey("LandResources")
    }

    var scanGeneration by remember { mutableIntStateOf(0) }
    var scanProgress by remember(parcelKey) { mutableStateOf<BatchObjectCostProgress?>(null) }
    var observedSceneVersion by remember { mutableLongStateOf(host.session.scene.version) }
    var pendingReturnRow by remember(parcelKey) { mutableStateOf<ParcelBudgetObjectRow?>(null) }
    var returnRejected by remember { mutableStateOf(false) }

    // Periodically observe scene.version so newly streamed objects or cached cost updates appear live.
    LaunchedEffect(host.session.scene) {
        while (true) {
            val v = host.session.scene.version
            if (v != observedSceneVersion) {
                observedSceneVersion = v
            }
            delay(400L)
        }
    }

    // Cancellable batch GetObjectCost scan for all currently loaded parcel root objects.
    LaunchedEffect(parcelKey, isConnected, hasObjectCostCap, scanGeneration) {
        if (parcelKey == null || !isConnected || !hasObjectCostCap) {
            scanProgress = null
            return@LaunchedEffect
        }
        val rootIds = ArrayList<UUID>()
        host.session.scene.forEachObject { obj ->
            if (parcelKey.containsRoot(obj) && host.session.scene.attachmentRoot(obj) == null) {
                obj.fullId?.let { rootIds.add(it) }
            }
        }
        val distinctIds = rootIds.distinct()
        if (distinctIds.isEmpty()) {
            scanProgress = null
            return@LaunchedEffect
        }
        try {
            val _ = host.session.requestObjectCostsBatch(
                objectIds = distinctIds,
                forceRefresh = scanGeneration > 0,
            ) { progress ->
                scanProgress = progress
                observedSceneVersion = host.session.scene.version
            }
            observedSceneVersion = host.session.scene.version
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Partial results already cached on SceneStore remain visible.
        }
    }

    // Fetch LandResourcesReport when capability is available and publish to ViewerHost for 3D X-Ray reuse.
    LaunchedEffect(parcelKey, isConnected, hasLandResourcesCap, scanGeneration) {
        if (parcelKey == null || !isConnected || !hasLandResourcesCap) {
            return@LaunchedEffect
        }
        host.updateParcelLandResourcesReport(parcelKey, null)
        try {
            when (val res = host.session.requestCurrentParcelLandResources()) {
                is CapabilityResourceResult.Available -> host.updateParcelLandResourcesReport(parcelKey, res.data)
                else -> Unit
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // No report is retained after an unsuccessful refresh.
        }
    }

    val snapshot = remember(observedSceneVersion, parcelKey, landResourcesReport, activeMetric) {
        if (parcelKey == null) {
            ParcelBudgetSnapshot.EMPTY
        } else {
            ParcelBudgetAggregator.buildSnapshot(
                scene = host.session.scene,
                referencePos = host.session.agentPosition.value,
                landResourcesReport = landResourcesReport,
                residentTextureBytesLookup = host::residentBytesForTexture,
                sortMetric = activeMetric,
                includeRoot = parcelKey::containsRoot,
            )
        }
    }

    val unnamedLabel = stringResource(R.string.world_parcel_budget_unnamed_object)
    fun currentRow(row: ParcelBudgetObjectRow): Boolean {
        val scope = host.session.currentParcelBudgetScope() ?: return false
        val obj = host.session.scene.get(row.localId) ?: return false
        return scope == parcelKey && row.fullId != null && obj.fullId == row.fullId && scope.containsRoot(obj)
    }

    if (returnRejected) {
        Text(
            text = stringResource(R.string.world_parcel_budget_return_rejected),
            modifier = Modifier.linkpointPoliteStatus(),
        )
    }
    if (isConnected && parcelKey == null) {
        Text(
            text = stringResource(R.string.world_parcel_budget_membership_unavailable),
            modifier = Modifier.linkpointPoliteStatus(),
        )
    }
    ParcelBudgetInspectorContent(
        snapshot = snapshot,
        parcelName = parcel?.name.orEmpty(),
        parcelMaxPrims = parcel?.maxPrims?.takeIf { parcelKey != null },
        parcelTotalPrims = parcel?.totalPrims?.takeIf { parcelKey != null },
        activeMetric = activeMetric,
        onSelectMetric = host::setObjectBudgetMetric,
        xrayEnabled = xrayEnabled,
        onToggleXRay = host::setObjectBudgetXRayEnabled,
        isConnected = isConnected,
        canManage = canManage,
        scanProgress = scanProgress,
        getObjectCostAvailable = hasObjectCostCap,
        landResourcesAvailable = hasLandResourcesCap,
        activeBeacon = activeBeacon,
        highlightedLocalId = highlightedLocalId,
        onRefresh = { scanGeneration += 1 },
        onFocusObject = onFocusObject?.let { focus ->
            { row ->
                if (currentRow(row)) {
                    focus(row)
                    onClose()
                }
            }
        },
        onToggleBeacon = { row ->
            if (!currentRow(row)) return@ParcelBudgetInspectorContent
            val isSame = activeBeacon?.localId == row.localId
            if (isSame) {
                host.setActiveBeacon(null)
            } else {
                val pos = row.worldPos ?: return@ParcelBudgetInspectorContent
                val label = row.name.ifBlank { unnamedLabel }
                host.setActiveBeacon(
                    WorldBeacon(
                        label = label,
                        position = pos,
                        localId = row.localId,
                    ),
                )
            }
        },
        onInspectObject = onInspectObject?.let { inspect ->
            { row ->
                if (currentRow(row)) {
                    inspect(row)
                    onClose()
                }
            }
        },
        onRequestReturn = { row -> if (currentRow(row)) pendingReturnRow = row },
        modifier = modifier.verticalScroll(rememberScrollState()),
    )

    val returnTarget = pendingReturnRow
    if (returnTarget != null) {
        val objLabel = returnTarget.name.ifBlank { unnamedLabel }
        ConfirmDestructiveDialog(
            title = stringResource(R.string.world_parcel_budget_return_confirm_title),
            message = stringResource(R.string.world_parcel_budget_return_confirm_message, objLabel),
            confirmLabel = stringResource(R.string.world_parcel_budget_action_return),
            onConfirm = {
                pendingReturnRow = null
                val id = returnTarget.fullId
                returnRejected = parcelKey == null || id == null ||
                    !runCatching {
                        host.session.returnParcelBudgetObject(parcelKey, returnTarget.localId, id)
                    }.getOrDefault(false)
            },
            onDismiss = { pendingReturnRow = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ParcelBudgetInspectorContent(
    snapshot: ParcelBudgetSnapshot,
    parcelName: String,
    parcelMaxPrims: Int?,
    parcelTotalPrims: Int?,
    activeMetric: ParcelBudgetMetric,
    onSelectMetric: (ParcelBudgetMetric) -> Unit,
    xrayEnabled: Boolean,
    onToggleXRay: (Boolean) -> Unit,
    isConnected: Boolean,
    canManage: Boolean,
    scanProgress: BatchObjectCostProgress?,
    getObjectCostAvailable: Boolean,
    landResourcesAvailable: Boolean,
    activeBeacon: WorldBeacon?,
    highlightedLocalId: Long?,
    onRefresh: () -> Unit,
    onFocusObject: ((ParcelBudgetObjectRow) -> Unit)?,
    onToggleBeacon: (ParcelBudgetObjectRow) -> Unit,
    onInspectObject: ((ParcelBudgetObjectRow) -> Unit)?,
    onRequestReturn: (ParcelBudgetObjectRow) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val sortedRows = remember(snapshot.rows, activeMetric) {
        ParcelBudgetAggregator.sortRows(snapshot.rows, activeMetric)
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("parcel_budget_inspector_content"),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        if (!isConnected) {
            Text(
                text = stringResource(R.string.world_parcel_budget_offline),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier
                    .linkpointPoliteStatus()
                    .testTag("parcel_budget_offline_notice"),
            )
        }

        // Parcel budget totals card
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            shape = MaterialTheme.shapes.medium,
            containerColor = cs.surfaceContainerLow,
            borderColor = cs.outlineVariant,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("parcel_budget_summary_card"),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(density.cardPadding),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = parcelName.ifBlank { stringResource(R.string.world_parcel_budget_title) },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(R.string.world_parcel_budget_summary_objects, sortedRows.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                }
                val totalLiStr = parcelTotalPrims?.toString() ?: "—"
                val maxPrimsStr = parcelMaxPrims?.toString() ?: "—"
                val totalScriptStr = snapshot.totalScriptMemoryKb?.let { "${it}KB" } ?: "—"
                val totalUrlsStr = snapshot.totalScriptUrls?.toString() ?: "—"
                val totalVramStr = ParcelBudgetAggregator.formatBytesCompact(snapshot.totalEstimatedTextureVramBytes)

                Text(
                    text = stringResource(R.string.world_parcel_budget_summary_li, totalLiStr, maxPrimsStr),
                    style = MaterialTheme.typography.labelLarge,
                    color = cs.onSurface,
                )
                Text(
                    text = stringResource(R.string.world_parcel_budget_summary_scripts, totalScriptStr, totalUrlsStr),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.world_parcel_budget_summary_vram, totalVramStr),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.world_parcel_budget_subtitle_vram_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("parcel_budget_vram_disclaimer"),
                )
            }
        }

        // Batch GetObjectCost scan progress
        if (scanProgress != null && scanProgress.completedCount < scanProgress.totalCount && scanProgress.totalCount > 0) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("parcel_budget_scan_progress"),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = stringResource(
                        R.string.world_parcel_budget_scan_progress,
                        scanProgress.completedCount,
                        scanProgress.totalCount,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                )
                ThemedLinearTrack(
                    progress = scanProgress.fraction,
                    fillColor = cs.primary,
                    contentDescription = stringResource(R.string.world_parcel_budget_scan_progress_cd),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp),
                )
            }
        }

        // Explicit unavailable capability notices (while keeping local prim + VRAM ranking functional)
        if (isConnected && !getObjectCostAvailable) {
            Text(
                text = stringResource(R.string.world_parcel_budget_cap_object_cost_unavailable),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier
                    .linkpointPoliteStatus()
                    .testTag("parcel_budget_cap_cost_unavailable"),
            )
        }
        if (isConnected && !landResourcesAvailable) {
            Text(
                text = stringResource(R.string.world_parcel_budget_cap_land_resources_unavailable),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier
                    .linkpointPoliteStatus()
                    .testTag("parcel_budget_cap_land_resources_unavailable"),
            )
        }

        // 3D Budget X-Ray toggle + Refresh
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(spacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ThemedButton(
                onClick = { onToggleXRay(!xrayEnabled) },
                variant = if (xrayEnabled) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("parcel_budget_xray_toggle"),
            ) {
                Text(stringResource(R.string.world_parcel_budget_xray_toggle))
            }
            ThemedButton(
                onClick = onRefresh,
                enabled = isConnected,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("parcel_budget_refresh_button"),
            ) {
                Text(stringResource(R.string.world_parcel_budget_refresh))
            }
        }

        // Metric sort tabs
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("parcel_budget_metric_tabs"),
            horizontalArrangement = Arrangement.spacedBy(spacing),
            verticalArrangement = Arrangement.spacedBy(spacing),
        ) {
            for (metric in ParcelBudgetMetric.entries) {
                val selected = metric == activeMetric
                ThemedHudChip(
                    label = parcelBudgetMetricLabel(metric),
                    checked = selected,
                    accent = cs.primary,
                    onClick = { onSelectMetric(metric) },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("parcel_budget_tab_${metric.name.lowercase()}"),
                )
            }
        }

        // Ranked object rows
        if (sortedRows.isEmpty()) {
            Text(
                text = stringResource(R.string.world_parcel_budget_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier
                    .padding(vertical = 8.dp)
                    .testTag("parcel_budget_empty"),
            )
        } else {
            for (row in sortedRows) {
                ParcelBudgetObjectRowCard(
                    row = row,
                    activeMetric = activeMetric,
                    isHighlighted = highlightedLocalId == row.localId,
                    hasActiveBeacon = activeBeacon?.localId == row.localId,
                    canReturn = canManage && isConnected && row.fullId != null,
                    onFocus = onFocusObject?.let { { it(row) } },
                    onToggleBeacon = { onToggleBeacon(row) },
                    onInspect = onInspectObject?.let { { it(row) } },
                    onRequestReturn = { onRequestReturn(row) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ParcelBudgetObjectRowCard(
    row: ParcelBudgetObjectRow,
    activeMetric: ParcelBudgetMetric,
    isHighlighted: Boolean,
    hasActiveBeacon: Boolean,
    canReturn: Boolean,
    onFocus: (() -> Unit)?,
    onToggleBeacon: () -> Unit,
    onInspect: (() -> Unit)?,
    onRequestReturn: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val severity = row.severityFor(activeMetric)
    val severityColor = Color(severity.badgeArgb)
    val badgeMetricText = row.formatMetricValue(activeMetric)
    val unnamedLabel = stringResource(R.string.world_parcel_budget_unnamed_object)
    val displayName = row.name.ifBlank { unnamedLabel }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = MaterialTheme.shapes.medium,
        containerColor = if (isHighlighted) cs.primaryContainer.copy(alpha = 0.35f) else cs.surfaceContainerLow,
        borderColor = if (isHighlighted) cs.primary else cs.outlineVariant,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("parcel_budget_row_${row.localId}"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = MaterialTheme.shapes.small,
                    containerColor = severityColor.copy(alpha = 0.22f),
                    borderColor = severityColor,
                    modifier = Modifier.testTag("parcel_budget_severity_${row.localId}"),
                ) {
                    Text(
                        text = "$badgeMetricText · ${severity.shortLabel}",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }

            val liText = row.landImpact?.toString() ?: "—"
            val scriptKbText = row.scriptMemoryKb?.let { "${it}KB" } ?: "—"
            val scriptUrlsText = row.scriptUrls?.toString() ?: "—"
            val vramText = ParcelBudgetAggregator.formatBytesCompact(row.estimatedTextureVramBytes)

            Text(
                text = stringResource(R.string.world_parcel_budget_row_li_prims, liText, row.primCount),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurface,
            )
            Text(
                text = stringResource(R.string.world_parcel_budget_row_scripts, scriptKbText, scriptUrlsText),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.world_parcel_budget_row_vram, vramText),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )

            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                if (onFocus != null && row.worldPos != null) {
                    ThemedButton(
                        onClick = onFocus,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("parcel_budget_focus_${row.localId}"),
                    ) {
                        Text(stringResource(R.string.world_parcel_budget_action_focus))
                    }
                }
                ThemedButton(
                    onClick = onToggleBeacon,
                    enabled = row.worldPos != null || hasActiveBeacon,
                    variant = if (hasActiveBeacon) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("parcel_budget_beacon_${row.localId}"),
                ) {
                    Text(
                        stringResource(
                            if (hasActiveBeacon) {
                                R.string.world_parcel_budget_action_beacon_clear
                            } else {
                                R.string.world_parcel_budget_action_beacon
                            },
                        ),
                    )
                }
                if (onInspect != null) {
                    ThemedButton(
                        onClick = onInspect,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("parcel_budget_inspect_${row.localId}"),
                    ) {
                        Text(stringResource(R.string.world_parcel_budget_action_inspect))
                    }
                }
                ThemedButton(
                    onClick = onRequestReturn,
                    enabled = canReturn,
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("parcel_budget_return_${row.localId}"),
                ) {
                    Text(stringResource(R.string.world_parcel_budget_action_return))
                }
            }
        }
    }
}
