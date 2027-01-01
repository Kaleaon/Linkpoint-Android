package app.linkpoint.viewer.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.CapabilityResourceResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.LandResourcesReport
import app.linkpoint.core.scene.BatchObjectCostProgress
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.core.scene.ParcelBudgetAggregator
import app.linkpoint.core.scene.ParcelBudgetMetric
import app.linkpoint.core.scene.ParcelBudgetObjectRow
import app.linkpoint.core.scene.ParcelBudgetSeverity
import app.linkpoint.core.scene.ParcelBudgetSnapshot
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableReflowRowOrColumn
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.world.shared.ObjectBudgetBadgeData
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

private const val PARCEL_BUDGET_BYTES_PER_MB = 1024.0 * 1024.0
private const val PARCEL_BUDGET_METRIC_UNKNOWN = "—"

@StringRes
fun ParcelBudgetSeverity.labelRes(): Int = when (this) {
    ParcelBudgetSeverity.LOW -> FeatureWorldToolsR.string.world_parcel_budget_severity_low
    ParcelBudgetSeverity.MEDIUM -> FeatureWorldToolsR.string.world_parcel_budget_severity_medium
    ParcelBudgetSeverity.HIGH -> ViewerResourceBridge.stringResByName("world_parcel_budget_severity_high", "High")
    ParcelBudgetSeverity.CRITICAL -> FeatureWorldToolsR.string.world_parcel_budget_severity_critical
}

data class ParcelBudgetOverlayStrings(
    val unnamedObjectLabel: String,
    val badgeFormat: String,
    val severityLabels: Map<ParcelBudgetSeverity, String>,
    val locale: Locale,
) {
    fun formatBadgeText(
        metricText: String,
        severity: ParcelBudgetSeverity,
    ): String = LocaleFormatters.format(
        pattern = badgeFormat,
        metricText,
        severityLabels[severity] ?: severity.shortLabel,
        locale = locale,
    )

    fun resolveTitle(rawName: String): String = rawName.ifBlank { unnamedObjectLabel }
}

@Composable
fun rememberParcelBudgetOverlayStrings(): ParcelBudgetOverlayStrings {
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    return ParcelBudgetOverlayStrings(
        unnamedObjectLabel = stringResource(ViewerResourceBridge.stringResByName("world_parcel_budget_unnamed_object", "Unnamed object")),
        badgeFormat = stringResource(FeatureWorldToolsR.string.world_parcel_budget_badge_format),
        severityLabels = mapOf(
            ParcelBudgetSeverity.LOW to stringResource(ParcelBudgetSeverity.LOW.labelRes()),
            ParcelBudgetSeverity.MEDIUM to stringResource(ParcelBudgetSeverity.MEDIUM.labelRes()),
            ParcelBudgetSeverity.HIGH to stringResource(ParcelBudgetSeverity.HIGH.labelRes()),
            ParcelBudgetSeverity.CRITICAL to stringResource(ParcelBudgetSeverity.CRITICAL.labelRes()),
        ),
        locale = activeLocale,
    )
}

@Composable
fun SyncObjectBudgetXRayBadges(
    host: ViewerHost,
    renderer: WorldRenderEngine,
    context: Context,
) {
    val objectBudgetXRayEnabled by host.objectBudgetXRayEnabled.collectAsStateWithLifecycle()
    val budgetLocales = LocalConfiguration.current.locales
    val budgetLocaleTags = budgetLocales.toLanguageTags()
    val budgetActiveLocale = budgetLocales.get(0) ?: LocaleFormatters.defaultLocale()
    LaunchedEffect(renderer, objectBudgetXRayEnabled) {
        renderer.showObjectBudgetXRay = objectBudgetXRayEnabled
        if (!objectBudgetXRayEnabled) {
            renderer.objectBudgetBadges = emptyMap()
        }
    }
    LaunchedEffect(
        host,
        renderer,
        objectBudgetXRayEnabled,
        budgetLocaleTags,
    ) {
        if (!objectBudgetXRayEnabled) {
            renderer.objectBudgetBadges = emptyMap()
            return@LaunchedEffect
        }
        renderer.objectBudgetBadges = emptyMap()
        combine(
            host.parcelBudgetSnapshotState,
            host.objectBudgetMetric,
        ) { state, metric -> state to metric }
            .collectLatest { (state, metric) ->
                if (state.scope == null || state.snapshot.rows.isEmpty()) {
                    renderer.objectBudgetBadges = emptyMap()
                } else {
                    val badges = withContext(Dispatchers.Default) {
                        buildObjectBudgetBadges(
                            snapshot = state.snapshot,
                            metric = metric,
                            context = context,
                            locale = budgetActiveLocale,
                        )
                    }
                    renderer.objectBudgetBadges = badges
                }
            }
    }
}

fun formatParcelBudgetBytesCompact(
    context: Context,
    bytes: Long,
    locale: Locale = LocaleFormatters.defaultLocale(),
): String {
    val clamped = bytes.coerceAtLeast(0L)
    return when {
        clamped >= 1024L * 1024L -> LocaleFormatters.formatDecimal(
            value = clamped.toDouble() / PARCEL_BUDGET_BYTES_PER_MB,
            decimals = 1,
            template = context.getString(ViewerResourceBridge.stringResByName("world_parcel_budget_unit_mb", "%1\$s MB")),
            locale = locale,
        )

        clamped >= 1024L -> context.getString(
            ViewerResourceBridge.stringResByName("world_parcel_budget_unit_kb", "%1\$s KB"),
            LocaleFormatters.formatInteger(clamped / 1024L, locale),
        )

        clamped > 0L -> context.getString(
            ViewerResourceBridge.stringResByName("world_parcel_budget_unit_kb", "%1\$s KB"),
            LocaleFormatters.formatInteger(1L, locale),
        )

        else -> context.getString(
            ViewerResourceBridge.stringResByName("world_parcel_budget_unit_kb", "%1\$s KB"),
            LocaleFormatters.formatInteger(0L, locale),
        )
    }
}

fun formatParcelBudgetScriptKb(
    context: Context,
    scriptMemoryKb: Long?,
    locale: Locale = LocaleFormatters.defaultLocale(),
): String = scriptMemoryKb?.let {
    context.getString(
        ViewerResourceBridge.stringResByName("world_parcel_budget_unit_kb", "%1\$s KB"),
        LocaleFormatters.formatInteger(it, locale),
    )
} ?: PARCEL_BUDGET_METRIC_UNKNOWN

fun formatParcelBudgetMetricValue(
    context: Context,
    row: ParcelBudgetObjectRow,
    metric: ParcelBudgetMetric,
    locale: Locale = LocaleFormatters.defaultLocale(),
): String = when (metric) {
    ParcelBudgetMetric.LAND_IMPACT -> row.landImpact?.let {
        context.getString(
            ViewerResourceBridge.stringResByName("world_parcel_budget_unit_li", "%1\$s LI"),
            LocaleFormatters.formatInteger(it, locale),
        )
    } ?: context.getString(
        ViewerResourceBridge.stringResByName("world_parcel_budget_unit_prim", "%1\$s prim"),
        LocaleFormatters.formatInteger(row.primCount, locale),
    )

    ParcelBudgetMetric.SCRIPT_KB -> formatParcelBudgetScriptKb(context, row.scriptMemoryKb, locale)

    ParcelBudgetMetric.TEXTURE_VRAM -> formatParcelBudgetBytesCompact(context, row.estimatedTextureVramBytes, locale)

    ParcelBudgetMetric.COMBINED -> LocaleFormatters.formatDecimal(
        value = row.combinedScore,
        decimals = 1,
        template = context.getString(FeatureWorldToolsR.string.world_parcel_budget_unit_combined),
        locale = locale,
    )
}

/**
 * Projects a [ParcelBudgetSnapshot] into renderer-ready [ObjectBudgetBadgeData] entries keyed by
 * object `localId`. Pure CPU transform — switching [metric] updates 3D badges immediately without
 * re-fetching cached `GetObjectCost` or `LandResources` data.
 */
fun buildObjectBudgetBadges(
    snapshot: ParcelBudgetSnapshot,
    metric: ParcelBudgetMetric,
    context: Context,
    locale: Locale = LocaleFormatters.defaultLocale(),
): Map<Long, ObjectBudgetBadgeData> {
    if (snapshot.rows.isEmpty()) return emptyMap()
    val result = LinkedHashMap<Long, ObjectBudgetBadgeData>(snapshot.rows.size)
    for (row in snapshot.rows) {
        val severity = row.severityFor(metric)
        val badgeText = formatParcelBudgetMetricValue(context, row, metric, locale)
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
fun parcelBudgetMetricLabel(metric: ParcelBudgetMetric): String = when (metric) {
    ParcelBudgetMetric.LAND_IMPACT -> stringResource(FeatureWorldToolsR.string.world_parcel_budget_metric_land_impact)
    ParcelBudgetMetric.SCRIPT_KB -> stringResource(FeatureWorldToolsR.string.world_parcel_budget_metric_script_kb)
    ParcelBudgetMetric.TEXTURE_VRAM -> stringResource(FeatureWorldToolsR.string.world_parcel_budget_metric_texture_vram)
    ParcelBudgetMetric.COMBINED -> stringResource(FeatureWorldToolsR.string.world_parcel_budget_metric_combined)
}

private const val PARCEL_BUDGET_LOG_TAG = "ParcelBudgetInspector"

suspend fun runParcelBudgetCostScan(
    context: Context,
    requestCosts: suspend (onProgress: (BatchObjectCostProgress) -> Unit) -> CapabilityResourceResult<Map<UUID, ObjectCostData>>,
    onProgress: (BatchObjectCostProgress) -> Unit,
    onCompleted: () -> Unit,
    onClearProgress: () -> Unit,
): AsyncActionFeedback = try {
    when (val result = requestCosts(onProgress)) {
        is CapabilityResourceResult.Available -> {
            onCompleted()
            AsyncActionFeedback.Idle
        }

        is CapabilityResourceResult.Error -> {
            onCompleted()
            AsyncActionFeedback.Error(
                result.toUserFacingError(
                    context = context,
                    fallbackResId = FeatureWorldToolsR.string.world_parcel_budget_cost_scan_error,
                    logTag = PARCEL_BUDGET_LOG_TAG,
                ),
            )
        }

        CapabilityResourceResult.CapabilityUnavailable -> {
            onCompleted()
            AsyncActionFeedback.Idle
        }
    }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    // Partial results already cached on SceneStore remain visible.
    AsyncActionFeedback.Error(
        e.toUserFacingError(
            context = context,
            fallbackResId = FeatureWorldToolsR.string.world_parcel_budget_cost_scan_error,
            logTag = PARCEL_BUDGET_LOG_TAG,
        ),
    )
} finally {
    onClearProgress()
}

suspend fun runParcelBudgetLandResourcesFetch(
    context: Context,
    requestLandResources: suspend () -> CapabilityResourceResult<LandResourcesReport>,
    onAvailable: (LandResourcesReport) -> Unit,
): AsyncActionFeedback = try {
    when (val res = requestLandResources()) {
        is CapabilityResourceResult.Available -> {
            onAvailable(res.data)
            AsyncActionFeedback.Idle
        }

        is CapabilityResourceResult.Error -> AsyncActionFeedback.Error(
            res.toUserFacingError(
                context = context,
                fallbackResId = FeatureWorldToolsR.string.world_parcel_budget_land_resources_error,
                logTag = PARCEL_BUDGET_LOG_TAG,
            ),
        )

        CapabilityResourceResult.CapabilityUnavailable -> AsyncActionFeedback.Idle
    }
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    // Keep prior report if available.
    AsyncActionFeedback.Error(
        e.toUserFacingError(
            context = context,
            fallbackResId = FeatureWorldToolsR.string.world_parcel_budget_land_resources_error,
            logTag = PARCEL_BUDGET_LOG_TAG,
        ),
    )
}

fun executeParcelBudgetObjectReturn(
    context: Context,
    session: ViewerSession,
    canManage: Boolean,
    objectLabel: String,
    returnAction: () -> Unit,
): AsyncActionFeedback {
    val disconnectedMessage = context.getString(ViewerResourceBridge.stringResByName("shell_reconnecting_action_unavailable", "Reconnecting to simulator. Please wait until connected."))
    if (!session.isConnected()) {
        return AsyncActionFeedback.Error(disconnectedMessage)
    }
    if (!canManage) {
        return AsyncActionFeedback.Error(
            context.getString(ViewerResourceBridge.stringResByName("world_parcel_budget_return_unauthorized", "You do not have permission to return objects on this parcel.")),
        )
    }
    var disconnectedError: AsyncActionFeedback.Error? = null
    return try {
        val dispatched = runConnectedSessionAction(
            session = session,
            disconnectedMessage = disconnectedMessage,
            onDisconnected = { message ->
                disconnectedError = AsyncActionFeedback.Error(message)
            },
            action = returnAction,
        )
        if (dispatched) {
            AsyncActionFeedback.Success(
                context.getString(ViewerResourceBridge.stringResByName("world_parcel_budget_return_sent", "Return request sent for \\\"%1\$s\\\"."), objectLabel),
            )
        } else {
            disconnectedError ?: AsyncActionFeedback.Error(disconnectedMessage)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AsyncActionFeedback.Error(
            e.toUserFacingError(
                context = context,
                fallbackResId = FeatureWorldToolsR.string.world_parcel_budget_return_error,
                logTag = PARCEL_BUDGET_LOG_TAG,
            ),
        )
    }
}

@Composable
fun ParcelBudgetInspectorSheet(
    host: ViewerHost,
    modifier: Modifier = Modifier,
    onFocusObject: ((ParcelBudgetObjectRow) -> Unit)? = null,
    onInspectObject: ((ParcelBudgetObjectRow) -> Unit)? = null,
    onClose: () -> Unit = {},
) {
    val context = LocalContext.current
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val parcel by host.session.parcel.collectAsStateWithLifecycle()
    val capabilities by host.session.capabilities.collectAsStateWithLifecycle()
    val activeMetric by host.objectBudgetMetric.collectAsStateWithLifecycle()
    val xrayEnabled by host.objectBudgetXRayEnabled.collectAsStateWithLifecycle()
    val snapshotState by host.parcelBudgetSnapshotState.collectAsStateWithLifecycle()
    val highlightedLocalId by host.parcelBudgetFocusLocalId.collectAsStateWithLifecycle()
    val activeBeacon by host.activeBeacon.collectAsStateWithLifecycle()

    val parcelKey = snapshotState.scope
    val snapshot = snapshotState.snapshot
    var lastValidParcelKey by remember { mutableStateOf(parcelKey) }
    val parcelKeyChanged = parcelKey != null && lastValidParcelKey != null && parcelKey != lastValidParcelKey
    val effectiveHighlightedLocalId = highlightedLocalId?.takeIf {
        parcelKey != null && !parcelKeyChanged
    }
    LaunchedEffect(parcelKey, snapshotState.initialized) {
        if (parcelKey == null) {
            if (snapshotState.initialized) {
                lastValidParcelKey = null
                if (host.parcelBudgetFocusLocalId.value != null) {
                    host.clearParcelBudgetFocusLocalId()
                }
            }
        } else {
            if (lastValidParcelKey != null && lastValidParcelKey != parcelKey) {
                if (host.parcelBudgetFocusLocalId.value != null) {
                    host.clearParcelBudgetFocusLocalId()
                }
            }
            lastValidParcelKey = parcelKey
        }
    }
    val canManage = remember(parcelKey, parcel) {
        parcelKey?.let(host.session::canReturnParcelBudgetObjects) == true
    }
    val hasObjectCostCap = remember(capabilities) {
        capabilities.containsKey("GetObjectCost")
    }
    val hasLandResourcesCap = remember(capabilities) {
        capabilities.containsKey("LandResources")
    }

    var scanGeneration by remember { mutableIntStateOf(0) }
    var scanProgress by remember(parcelKey) { mutableStateOf<BatchObjectCostProgress?>(null) }
    var costScanFeedback by remember(parcelKey) { mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle) }
    var landResourcesFeedback by remember(parcelKey) { mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle) }
    var returnFeedback by remember(parcelKey) { mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle) }
    var pendingReturnRow by remember(parcelKey) { mutableStateOf<ParcelBudgetObjectRow?>(null) }
    var returnRejected by remember { mutableStateOf(false) }

    // Cancellable batch GetObjectCost scan for all currently loaded parcel root objects.
    LaunchedEffect(parcelKey, isConnected, hasObjectCostCap, scanGeneration) {
        if (parcelKey == null || !isConnected || !hasObjectCostCap) {
            scanProgress = null
            costScanFeedback = AsyncActionFeedback.Idle
            return@LaunchedEffect
        }
        val distinctIds = withContext(Dispatchers.Default) {
            val rootIds = ArrayList<UUID>()
            host.session.scene.forEachObject { obj ->
                if (parcelKey.containsRoot(obj) && host.session.scene.attachmentRoot(obj) == null) {
                    obj.fullId?.let { rootIds.add(it) }
                }
            }
            rootIds.distinct()
        }
        if (distinctIds.isEmpty()) {
            scanProgress = null
            costScanFeedback = AsyncActionFeedback.Idle
            return@LaunchedEffect
        }
        costScanFeedback = AsyncActionFeedback.Idle
        costScanFeedback = runParcelBudgetCostScan(
            context = context,
            requestCosts = { onProgress ->
                host.session.requestObjectCostsBatch(
                    objectIds = distinctIds,
                    forceRefresh = scanGeneration > 0,
                    onProgress = onProgress,
                )
            },
            onProgress = { progress ->
                scanProgress = progress
            },
            onCompleted = {
                host.requestParcelBudgetRefresh()
            },
            onClearProgress = {
                scanProgress = null
            },
        )
    }

    // Fetch LandResourcesReport when capability is available and publish to ViewerHost for 3D X-Ray reuse.
    LaunchedEffect(parcelKey, isConnected, hasLandResourcesCap, scanGeneration) {
        if (parcelKey == null || !isConnected || !hasLandResourcesCap) {
            landResourcesFeedback = AsyncActionFeedback.Idle
            return@LaunchedEffect
        }
        host.updateParcelLandResourcesReport(parcelKey, null)
        landResourcesFeedback = AsyncActionFeedback.Idle
        landResourcesFeedback = runParcelBudgetLandResourcesFetch(
            context = context,
            requestLandResources = { host.session.requestCurrentParcelLandResources() },
            onAvailable = { report -> host.updateParcelLandResourcesReport(parcelKey, report) },
        )
    }

    val unnamedLabel = stringResource(ViewerResourceBridge.stringResByName("world_parcel_budget_unnamed_object", "Unnamed object"))
    fun currentRow(row: ParcelBudgetObjectRow): Boolean {
        val scope = host.session.currentParcelBudgetScope() ?: return false
        val obj = host.session.scene.get(row.localId) ?: return false
        return scope == parcelKey && row.fullId != null && obj.fullId == row.fullId && scope.containsRoot(obj)
    }

    val unifiedScroll = LocalCompactChromeUnifiedScroll.current
    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
    ) {
        val useBoundedContentWeight = !unifiedScroll && constraints.hasBoundedHeight
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (returnRejected) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_parcel_budget_return_rejected),
                    modifier = Modifier.linkpointPoliteStatus(),
                )
            }
            if (isConnected && snapshotState.initialized && parcelKey == null) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_parcel_budget_membership_unavailable),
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
                highlightedLocalId = effectiveHighlightedLocalId,
                onRefresh = {
                    costScanFeedback = AsyncActionFeedback.Idle
                    landResourcesFeedback = AsyncActionFeedback.Idle
                    scanGeneration += 1
                    host.requestParcelBudgetRefresh()
                },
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
                costScanFeedback = costScanFeedback,
                onRetryCostScan = {
                    costScanFeedback = AsyncActionFeedback.Idle
                    scanGeneration += 1
                    host.requestParcelBudgetRefresh()
                },
                onDismissCostScan = { costScanFeedback = AsyncActionFeedback.Idle },
                landResourcesFeedback = landResourcesFeedback,
                onRetryLandResources = {
                    landResourcesFeedback = AsyncActionFeedback.Idle
                    scanGeneration += 1
                    host.requestParcelBudgetRefresh()
                },
                onDismissLandResources = { landResourcesFeedback = AsyncActionFeedback.Idle },
                returnFeedback = returnFeedback,
                onDismissReturnFeedback = { returnFeedback = AsyncActionFeedback.Idle },
                modifier = if (useBoundedContentWeight) {
                    Modifier.fillMaxWidth().weight(1f, fill = false)
                } else {
                    Modifier.fillMaxWidth()
                },
            )
        }
    }

    val returnTarget = pendingReturnRow
    if (returnTarget != null) {
        val objLabel = returnTarget.name.ifBlank { unnamedLabel }
        ConfirmDestructiveDialog(
            title = stringResource(FeatureWorldToolsR.string.world_parcel_budget_return_confirm_title),
            message = stringResource(FeatureWorldToolsR.string.world_parcel_budget_return_confirm_message, objLabel),
            confirmLabel = stringResource(FeatureWorldToolsR.string.world_parcel_budget_action_return),
            onConfirm = {
                pendingReturnRow = null
                val id = returnTarget.fullId
                val latestCanManage = parcelKey != null && id != null &&
                    host.session.canReturnParcelBudgetObjects(parcelKey)
                var dispatched = false
                returnFeedback = executeParcelBudgetObjectReturn(
                    context = context,
                    session = host.session,
                    canManage = latestCanManage,
                    objectLabel = objLabel,
                ) {
                    dispatched = parcelKey != null && id != null &&
                        host.session.returnParcelBudgetObject(parcelKey, returnTarget.localId, id)
                }
                returnRejected = latestCanManage && !dispatched
                if (returnRejected) {
                    returnFeedback = AsyncActionFeedback.Error(
                        context.getString(FeatureWorldToolsR.string.world_parcel_budget_return_rejected),
                    )
                }
            },
            onDismiss = { pendingReturnRow = null },
        )
    }
}

@Composable
fun ParcelBudgetInspectorContent(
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
    costScanFeedback: AsyncActionFeedback = AsyncActionFeedback.Idle,
    onRetryCostScan: (() -> Unit)? = null,
    onDismissCostScan: (() -> Unit)? = null,
    landResourcesFeedback: AsyncActionFeedback = AsyncActionFeedback.Idle,
    onRetryLandResources: (() -> Unit)? = null,
    onDismissLandResources: (() -> Unit)? = null,
    returnFeedback: AsyncActionFeedback = AsyncActionFeedback.Idle,
    onDismissReturnFeedback: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val unifiedScroll = LocalCompactChromeUnifiedScroll.current
    val sortedRows = remember(snapshot.rows, activeMetric) {
        ParcelBudgetAggregator.sortRows(snapshot.rows, activeMetric)
    }
    val showScanProgress = scanProgress != null &&
        scanProgress.completedCount < scanProgress.totalCount &&
        scanProgress.totalCount > 0

    BoxWithConstraints(
        modifier = modifier.fillMaxWidth(),
    ) {
        val useLazyList = !unifiedScroll && constraints.hasBoundedHeight
        if (useLazyList) {
            Column(modifier = Modifier.fillMaxWidth()) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .testTag("parcel_budget_inspector_content"),
                    verticalArrangement = Arrangement.spacedBy(spacing),
                ) {
                    if (!isConnected) {
                        item(key = "parcel_budget_offline_notice") {
                            ParcelBudgetOfflineNotice(cs = cs)
                        }
                    }
                    item(key = "parcel_budget_summary_card") {
                        ParcelBudgetSummaryCard(
                            snapshot = snapshot,
                            sortedRowCount = sortedRows.size,
                            parcelName = parcelName,
                            parcelMaxPrims = parcelMaxPrims,
                            parcelTotalPrims = parcelTotalPrims,
                            cs = cs,
                        )
                    }
                    if (showScanProgress) {
                        item(key = "parcel_budget_scan_progress") {
                            ParcelBudgetScanProgressSection(
                                scanProgress = scanProgress,
                                cs = cs,
                            )
                        }
                    }
                    if (isConnected && !getObjectCostAvailable) {
                        item(key = "parcel_budget_cap_cost_unavailable") {
                            ParcelBudgetUnavailableCapabilityNotice(
                                textRes = FeatureWorldToolsR.string.world_parcel_budget_cap_object_cost_unavailable,
                                tag = "parcel_budget_cap_cost_unavailable",
                                cs = cs,
                            )
                        }
                    }
                    if (isConnected && !landResourcesAvailable) {
                        item(key = "parcel_budget_cap_land_resources_unavailable") {
                            ParcelBudgetUnavailableCapabilityNotice(
                                textRes = FeatureWorldToolsR.string.world_parcel_budget_cap_land_resources_unavailable,
                                tag = "parcel_budget_cap_land_resources_unavailable",
                                cs = cs,
                            )
                        }
                    }
                    if (costScanFeedback !is AsyncActionFeedback.Idle) {
                        item(key = "parcel_budget_cost_scan_banner") {
                            LinkpointInlineStatusBanner(
                                feedback = costScanFeedback,
                                onRetry = onRetryCostScan,
                                onDismiss = onDismissCostScan,
                                testTag = "parcel_budget_cost_scan_banner",
                            )
                        }
                    }
                    if (landResourcesFeedback !is AsyncActionFeedback.Idle) {
                        item(key = "parcel_budget_land_resources_banner") {
                            LinkpointInlineStatusBanner(
                                feedback = landResourcesFeedback,
                                onRetry = onRetryLandResources,
                                onDismiss = onDismissLandResources,
                                testTag = "parcel_budget_land_resources_banner",
                            )
                        }
                    }
                    if (returnFeedback !is AsyncActionFeedback.Idle) {
                        item(key = "parcel_budget_return_feedback_banner") {
                            LinkpointInlineStatusBanner(
                                feedback = returnFeedback,
                                onDismiss = onDismissReturnFeedback,
                                testTag = "parcel_budget_return_feedback_banner",
                            )
                        }
                    }
                    item(key = "parcel_budget_actions_row") {
                        ParcelBudgetActionsRow(
                            spacing = spacing,
                            xrayEnabled = xrayEnabled,
                            isConnected = isConnected,
                            onToggleXRay = onToggleXRay,
                            onRefresh = onRefresh,
                        )
                    }
                    item(key = "parcel_budget_metric_tabs") {
                        ParcelBudgetMetricTabsRow(
                            activeMetric = activeMetric,
                            spacing = spacing,
                            cs = cs,
                            onSelectMetric = onSelectMetric,
                        )
                    }
                    if (sortedRows.isEmpty()) {
                        item(key = "parcel_budget_empty") {
                            ParcelBudgetEmptyNotice(cs = cs, verticalPadding = density.itemSpacing)
                        }
                    } else {
                        items(
                            items = sortedRows,
                            key = { it.localId },
                        ) { row ->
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
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("parcel_budget_inspector_content"),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                if (!isConnected) {
                    ParcelBudgetOfflineNotice(cs = cs)
                }
                ParcelBudgetSummaryCard(
                    snapshot = snapshot,
                    sortedRowCount = sortedRows.size,
                    parcelName = parcelName,
                    parcelMaxPrims = parcelMaxPrims,
                    parcelTotalPrims = parcelTotalPrims,
                    cs = cs,
                )
                if (showScanProgress) {
                    ParcelBudgetScanProgressSection(
                        scanProgress = scanProgress,
                        cs = cs,
                    )
                }
                if (isConnected && !getObjectCostAvailable) {
                    ParcelBudgetUnavailableCapabilityNotice(
                        textRes = FeatureWorldToolsR.string.world_parcel_budget_cap_object_cost_unavailable,
                        tag = "parcel_budget_cap_cost_unavailable",
                        cs = cs,
                    )
                }
                if (isConnected && !landResourcesAvailable) {
                    ParcelBudgetUnavailableCapabilityNotice(
                        textRes = FeatureWorldToolsR.string.world_parcel_budget_cap_land_resources_unavailable,
                        tag = "parcel_budget_cap_land_resources_unavailable",
                        cs = cs,
                    )
                }
                LinkpointInlineStatusBanner(
                    feedback = costScanFeedback,
                    onRetry = onRetryCostScan,
                    onDismiss = onDismissCostScan,
                    testTag = "parcel_budget_cost_scan_banner",
                )
                LinkpointInlineStatusBanner(
                    feedback = landResourcesFeedback,
                    onRetry = onRetryLandResources,
                    onDismiss = onDismissLandResources,
                    testTag = "parcel_budget_land_resources_banner",
                )
                LinkpointInlineStatusBanner(
                    feedback = returnFeedback,
                    onDismiss = onDismissReturnFeedback,
                    testTag = "parcel_budget_return_feedback_banner",
                )
                ParcelBudgetActionsRow(
                    spacing = spacing,
                    xrayEnabled = xrayEnabled,
                    isConnected = isConnected,
                    onToggleXRay = onToggleXRay,
                    onRefresh = onRefresh,
                )
                ParcelBudgetMetricTabsRow(
                    activeMetric = activeMetric,
                    spacing = spacing,
                    cs = cs,
                    onSelectMetric = onSelectMetric,
                )
                if (sortedRows.isEmpty()) {
                    ParcelBudgetEmptyNotice(cs = cs, verticalPadding = density.itemSpacing)
                } else {
                    for (row in sortedRows) {
                        key(row.localId) {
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
        }
    }
}

@Composable
private fun ParcelBudgetOfflineNotice(cs: ColorScheme) {
    Text(
        text = stringResource(FeatureWorldToolsR.string.world_parcel_budget_offline),
        style = MaterialTheme.typography.bodySmall,
        color = cs.onSurfaceVariant,
        modifier = Modifier
            .linkpointPoliteStatus()
            .testTag("parcel_budget_offline_notice"),
    )
}

@Composable
private fun ParcelBudgetSummaryCard(
    snapshot: ParcelBudgetSnapshot,
    sortedRowCount: Int,
    parcelName: String,
    parcelMaxPrims: Int?,
    parcelTotalPrims: Int?,
    cs: ColorScheme,
) {
    val density = LocalLinkpointDensity.current
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("parcel_budget_summary_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(density.microSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = parcelName.ifBlank {
                        stringResource(ViewerResourceBridge.stringResByName("world_parcel_budget_title", "Parcel Budget Inspector"))
                    },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = pluralStringResource(
                        FeatureWorldToolsR.plurals.world_parcel_budget_summary_objects,
                        sortedRowCount,
                        sortedRowCount,
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    color = contentCs.onSurfaceVariant,
                )
            }
            val context = LocalContext.current
            val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
            val totalLiStr = if (snapshot.costScannedCount > 0) {
                LocaleFormatters.formatInteger(snapshot.totalLandImpact, activeLocale)
            } else {
                parcelTotalPrims?.let { LocaleFormatters.formatInteger(it, activeLocale) } ?: PARCEL_BUDGET_METRIC_UNKNOWN
            }
            val maxPrimsStr = parcelMaxPrims?.let { LocaleFormatters.formatInteger(it, activeLocale) } ?: PARCEL_BUDGET_METRIC_UNKNOWN
            val totalScriptStr = formatParcelBudgetScriptKb(context, snapshot.totalScriptMemoryKb, activeLocale)
            val totalUrlsStr = snapshot.totalScriptUrls?.let { LocaleFormatters.formatInteger(it, activeLocale) }
                ?: PARCEL_BUDGET_METRIC_UNKNOWN
            val totalVramStr = formatParcelBudgetBytesCompact(
                context = context,
                bytes = snapshot.totalEstimatedTextureVramBytes,
                locale = activeLocale,
            )

            Text(
                text = stringResource(FeatureWorldToolsR.string.world_parcel_budget_summary_li, totalLiStr, maxPrimsStr),
                style = MaterialTheme.typography.labelLarge,
                color = contentCs.onSurface,
            )
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_parcel_budget_summary_scripts, totalScriptStr, totalUrlsStr),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
            )
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("world_parcel_budget_summary_vram", "Resident GPU est. %1\$s"), totalVramStr),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
            )
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_parcel_budget_subtitle_vram_note),
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.onSurfaceVariant,
                modifier = Modifier.testTag("parcel_budget_vram_disclaimer"),
            )
        }
    }
}

@Composable
private fun ParcelBudgetScanProgressSection(
    scanProgress: BatchObjectCostProgress,
    cs: ColorScheme,
) {
    val density = LocalLinkpointDensity.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("parcel_budget_scan_progress"),
        verticalArrangement = Arrangement.spacedBy(density.microSpacing),
    ) {
        Text(
            text = stringResource(
                FeatureWorldToolsR.string.world_parcel_budget_scan_progress,
                scanProgress.completedCount,
                scanProgress.totalCount,
            ),
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
        )
        ThemedLinearTrack(
            progress = scanProgress.fraction,
            fillColor = cs.primary,
            contentDescription = stringResource(FeatureWorldToolsR.string.world_parcel_budget_scan_progress_cd),
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp),
        )
    }
}

@Composable
private fun ParcelBudgetUnavailableCapabilityNotice(
    @StringRes textRes: Int,
    tag: String,
    cs: ColorScheme,
) {
    Text(
        text = stringResource(textRes),
        style = MaterialTheme.typography.bodySmall,
        color = cs.onSurfaceVariant,
        modifier = Modifier
            .linkpointPoliteStatus()
            .testTag(tag),
    )
}

@Composable
private fun ParcelBudgetActionsRow(
    spacing: Dp,
    xrayEnabled: Boolean,
    isConnected: Boolean,
    onToggleXRay: (Boolean) -> Unit,
    onRefresh: () -> Unit,
) {
    AdaptiveCompactActionRow(
        spacing = spacing,
        primaryAction = { buttonModifier ->
            ThemedButton(
                onClick = { onToggleXRay(!xrayEnabled) },
                variant = if (xrayEnabled) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                checked = xrayEnabled,
                modifier = buttonModifier.testTag("parcel_budget_xray_toggle"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.world_parcel_budget_xray_toggle))
            }
        },
        secondaryAction = { buttonModifier ->
            ThemedButton(
                onClick = onRefresh,
                enabled = isConnected,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = buttonModifier.testTag("parcel_budget_refresh_button"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.world_parcel_budget_refresh))
            }
        },
    )
}

@Composable
private fun ParcelBudgetMetricTabsRow(
    activeMetric: ParcelBudgetMetric,
    spacing: Dp,
    cs: ColorScheme,
    onSelectMetric: (ParcelBudgetMetric) -> Unit,
) {
    FlowRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("parcel_budget_metric_tabs"),
        horizontalArrangement = Arrangement.spacedBy(spacing),
        verticalArrangement = Arrangement.spacedBy(spacing),
    ) {
        for (metric in ParcelBudgetMetric.entries) {
            val selected = metric == activeMetric
            ThemedChip(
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
}

@Composable
private fun ParcelBudgetEmptyNotice(
    cs: ColorScheme,
    verticalPadding: Dp,
) {
    Text(
        text = stringResource(FeatureWorldToolsR.string.world_parcel_budget_empty),
        style = MaterialTheme.typography.bodyMedium,
        color = cs.onSurfaceVariant,
        modifier = Modifier
            .padding(vertical = verticalPadding)
            .testTag("parcel_budget_empty"),
    )
}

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
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val context = LocalContext.current
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val density = LocalLinkpointDensity.current
    val spacing = look.densityTokens.listSpacing
    val severity = row.severityFor(activeMetric)
    val cardContainerColor = if (isHighlighted) cs.themedSubtleContainerTint(ContainerTone.PRIMARY) else cs.surfaceContainerLow
    val badgeColors = resolveParcelBudgetCardBadgeColors(
        severity = severity,
        colorScheme = cs,
        lpColors = lp,
        cardSurface = cardContainerColor,
        look = look,
    )
    val severityLabel = stringResource(severity.labelRes())
    val badgeMetricText = formatParcelBudgetMetricValue(context, row, activeMetric, activeLocale)
    val unnamedLabel = stringResource(ViewerResourceBridge.stringResByName("world_parcel_budget_unnamed_object", "Unnamed object"))
    val displayName = row.name.ifBlank { unnamedLabel }

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cardContainerColor,
        borderColor = if (isHighlighted) cs.primary else null,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("parcel_budget_row_${row.localId}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val useRow = !isCompactActionBarSpace(
                    maxWidth = maxWidth,
                    fontScale = currentEffectiveFontScale(),
                )
                MovableReflowRowOrColumn(
                    useRow = useRow,
                    horizontalSpacing = density.compactSpacing,
                    verticalSpacing = density.microSpacing,
                    primaryRowModifier = { Modifier.weight(1f) },
                    secondaryRowModifier = { Modifier },
                    primaryColumnModifier = { Modifier.fillMaxWidth() },
                    secondaryColumnModifier = { Modifier },
                    primaryContent = { slotModifier ->
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            maxLines = if (useRow) 1 else 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = slotModifier,
                        )
                    },
                    secondaryContent = { slotModifier ->
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            shape = LocalLinkpointLook.current.tileShape,
                            containerColor = badgeColors.containerColor,
                            borderColor = badgeColors.borderColor,
                            modifier = slotModifier.testTag("parcel_budget_severity_${row.localId}"),
                        ) {
                            Text(
                                text = stringResource(FeatureWorldToolsR.string.world_parcel_budget_badge_format, badgeMetricText, severityLabel),
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = badgeColors.textColor,
                                modifier = Modifier.padding(horizontal = density.itemSpacing, vertical = density.microSpacing),
                            )
                        }
                    },
                )
            }

            val liText = row.landImpact?.let { LocaleFormatters.formatInteger(it, activeLocale) } ?: PARCEL_BUDGET_METRIC_UNKNOWN
            val scriptKbText = formatParcelBudgetScriptKb(context, row.scriptMemoryKb, activeLocale)
            val scriptUrlsText = row.scriptUrls?.let { LocaleFormatters.formatInteger(it, activeLocale) } ?: PARCEL_BUDGET_METRIC_UNKNOWN
            val vramText = formatParcelBudgetBytesCompact(context, row.estimatedTextureVramBytes, activeLocale)

            Text(
                text = pluralStringResource(
                    FeatureWorldToolsR.plurals.world_parcel_budget_row_li_prims,
                    row.primCount,
                    liText,
                    row.primCount,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurface,
            )
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_parcel_budget_row_scripts, scriptKbText, scriptUrlsText),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
            )
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("world_parcel_budget_row_vram", "VRAM %1\$s (Resident GPU est.)"), vramText),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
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
                        Text(stringResource(FeatureWorldToolsR.string.world_parcel_budget_action_focus))
                    }
                }
                ThemedButton(
                    onClick = onToggleBeacon,
                    enabled = row.worldPos != null || hasActiveBeacon,
                    variant = if (hasActiveBeacon) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                    checked = hasActiveBeacon,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("parcel_budget_beacon_${row.localId}"),
                ) {
                    Text(
                        stringResource(
                            if (hasActiveBeacon) {
                                FeatureWorldToolsR.string.world_parcel_budget_action_beacon_clear
                            } else {
                                FeatureWorldToolsR.string.world_parcel_budget_action_beacon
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
                        Text(stringResource(FeatureWorldToolsR.string.world_parcel_budget_action_inspect))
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
                    Text(stringResource(FeatureWorldToolsR.string.world_parcel_budget_action_return))
                }
            }
        }
    }
}
