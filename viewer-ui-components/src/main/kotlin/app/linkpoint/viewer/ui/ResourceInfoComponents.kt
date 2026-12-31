package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.CapabilityResourceResult
import app.linkpoint.core.model.LandResourcesReport
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * UI load state for optional capability-backed metrics (`GetObjectCost`,
 * `AttachmentResources`, `LandResources`).
 */
sealed class ResourceLoadState<out T> {
    data object Idle : ResourceLoadState<Nothing>()

    data object Loading : ResourceLoadState<Nothing>()

    data class Loaded<T>(val data: T) : ResourceLoadState<T>()

    data object Unavailable : ResourceLoadState<Nothing>()

    data class Error(val message: String) : ResourceLoadState<Nothing>()
}

fun <T> CapabilityResourceResult<T>.toResourceLoadState(context: Context): ResourceLoadState<T> = when (this) {
    is CapabilityResourceResult.Available -> ResourceLoadState.Loaded(data)
    CapabilityResourceResult.CapabilityUnavailable -> ResourceLoadState.Unavailable
    is CapabilityResourceResult.Error -> ResourceLoadState.Error(toUserFacingError(context))
}

class ObjectCostUiController(
    private val showDetailsState: MutableState<Boolean>,
    private val costState: MutableState<ResourceLoadState<ObjectCostData>>,
    val refresh: () -> Unit,
) {
    val showDetails: Boolean
        get() = showDetailsState.value

    val state: ResourceLoadState<ObjectCostData>
        get() = costState.value

    fun toggleDetails() {
        showDetailsState.value = !showDetailsState.value
    }
}

@Composable
fun rememberObjectCostUiController(
    session: ViewerSession,
    selectionKey: Long?,
    targetFullId: UUID?,
    cachedCost: ObjectCostData?,
    isConnected: Boolean,
    hasObjectCostCap: Boolean,
): ObjectCostUiController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val showDetailsState = remember(selectionKey) { mutableStateOf(false) }
    val costState = remember(selectionKey, targetFullId) {
        mutableStateOf<ResourceLoadState<ObjectCostData>>(
            cachedCost?.let { ResourceLoadState.Loaded(it) }
                ?: if (!isConnected || !hasObjectCostCap) {
                    ResourceLoadState.Unavailable
                } else {
                    ResourceLoadState.Idle
                },
        )
    }

    LaunchedEffect(selectionKey, targetFullId, isConnected, hasObjectCostCap) {
        if (cachedCost != null) {
            costState.value = ResourceLoadState.Loaded(cachedCost)
            return@LaunchedEffect
        }
        if (!isConnected || !hasObjectCostCap || targetFullId == null) {
            costState.value = ResourceLoadState.Unavailable
            return@LaunchedEffect
        }
        costState.value = ResourceLoadState.Loading
        costState.value = try {
            session.requestObjectCostResult(targetFullId).toResourceLoadState(context)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ResourceLoadState.Error(e.toUserFacingError(context))
        }
    }

    val refreshAction: () -> Unit = {
        if (!isConnected || !hasObjectCostCap || targetFullId == null) {
            costState.value = cachedCost?.let { ResourceLoadState.Loaded(it) }
                ?: ResourceLoadState.Unavailable
        } else {
            costState.value = ResourceLoadState.Loading
            scope.launch {
                costState.value = try {
                    session.requestObjectCostResult(targetFullId).toResourceLoadState(context)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ResourceLoadState.Error(e.toUserFacingError(context))
                }
            }
        }
    }

    return remember(showDetailsState, costState, refreshAction) {
        ObjectCostUiController(
            showDetailsState = showDetailsState,
            costState = costState,
            refresh = refreshAction,
        )
    }
}

class ParcelLandResourcesUiController(
    private val showScriptInfoState: MutableState<Boolean>,
    private val resourcesState: MutableState<ResourceLoadState<LandResourcesReport>>,
    val refresh: () -> Unit,
) {
    val showScriptInfo: Boolean
        get() = showScriptInfoState.value

    val state: ResourceLoadState<LandResourcesReport>
        get() = resourcesState.value

    fun toggleScriptInfo() {
        showScriptInfoState.value = !showScriptInfoState.value
    }
}

@Composable
fun rememberParcelLandResourcesUiController(
    session: ViewerSession,
    parcelKey: Int?,
    isConnected: Boolean,
    hasLandResourcesCap: Boolean,
): ParcelLandResourcesUiController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val showScriptInfoState = remember(parcelKey) { mutableStateOf(false) }
    val resourcesState = remember(parcelKey) {
        mutableStateOf<ResourceLoadState<LandResourcesReport>>(
            if (!isConnected || !hasLandResourcesCap) {
                ResourceLoadState.Unavailable
            } else {
                ResourceLoadState.Idle
            },
        )
    }

    val refreshAction: () -> Unit = {
        if (!isConnected || !hasLandResourcesCap) {
            resourcesState.value = ResourceLoadState.Unavailable
        } else {
            resourcesState.value = ResourceLoadState.Loading
            scope.launch {
                resourcesState.value = try {
                    session.requestCurrentParcelLandResources().toResourceLoadState(context)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ResourceLoadState.Error(e.toUserFacingError(context))
                }
            }
        }
    }

    LaunchedEffect(showScriptInfoState.value, parcelKey, isConnected, hasLandResourcesCap) {
        if (showScriptInfoState.value) {
            refreshAction()
        }
    }

    return remember(showScriptInfoState, resourcesState, refreshAction) {
        ParcelLandResourcesUiController(
            showScriptInfoState = showScriptInfoState,
            resourcesState = resourcesState,
            refresh = refreshAction,
        )
    }
}

@Composable
fun ObjectWeightsBreakdownCard(
    state: ResourceLoadState<ObjectCostData>,
    onRefresh: (() -> Unit)?,
    modifier: Modifier = Modifier,
    cardTestTag: String = "object_weights_card",
    refreshTestTag: String = "object_weights_refresh",
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = cs.surfaceContainer,
        modifier = modifier
            .fillMaxWidth()
            .testTag(cardTestTag),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = viewerStringResource("world_object_weights_title", "Object Weights"),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurface,
                    modifier = Modifier.weight(1f),
                )
                if (onRefresh != null) {
                    ThemedButton(
                        onClick = onRefresh,
                        enabled = state !is ResourceLoadState.Loading,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag(refreshTestTag),
                    ) {
                        Text(viewerStringResource("world_object_weights_refresh", "Refresh"))
                    }
                }
            }

            when (state) {
                ResourceLoadState.Idle,
                ResourceLoadState.Loading,
                -> {
                    Text(
                        text = viewerStringResource("world_object_weights_loading", "Loading object weights…"),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.linkpointPoliteStatus(),
                    )
                }

                ResourceLoadState.Unavailable -> {
                    Text(
                        text = viewerStringResource("world_object_weights_unavailable", "Object weights are unavailable on this grid or while disconnected."),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.linkpointPoliteStatus(),
                    )
                }

                is ResourceLoadState.Error -> {
                    Text(
                        text = viewerStringResource("world_object_weights_error", "Could not load object weights (%1\$s).", state.message),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.error,
                        modifier = Modifier.linkpointPoliteStatus(),
                    )
                }

                is ResourceLoadState.Loaded -> {
                    val cost = state.data
                    ObjectWeightMetricRow(
                        label = viewerStringResource("world_object_weights_land_impact", "Land Impact"),
                        value = cost.landImpact.toString(),
                    )
                    ObjectWeightMetricRow(
                        label = viewerStringResource("world_object_weights_download", "Download"),
                        value = LocaleFormatters.formatDecimal(cost.downloadWeight.toFloat(), decimals = 1),
                    )
                    ObjectWeightMetricRow(
                        label = viewerStringResource("world_object_weights_physics", "Physics"),
                        value = LocaleFormatters.formatDecimal(cost.physicsWeight.toFloat(), decimals = 1),
                    )
                    ObjectWeightMetricRow(
                        label = viewerStringResource("world_object_weights_server", "Server"),
                        value = LocaleFormatters.formatDecimal(cost.serverWeight.toFloat(), decimals = 1),
                    )
                }
            }
        }
    }
}

@Composable
private fun ObjectWeightMetricRow(
    label: String,
    value: String,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = FontWeight.Medium,
            color = cs.onSurface,
        )
    }
}

@Composable
fun ParcelScriptInfoSection(
    state: ResourceLoadState<LandResourcesReport>,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    ThemedSurface(
        containerColor = cs.surfaceContainerLow,
        modifier = modifier
            .fillMaxWidth()
            .testTag("parcel_script_info_section"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LocalLinkpointDensity.current.cardPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = viewerStringResource("settings_parcel_script_info_title", "Parcel Script Info"),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurface,
                    modifier = Modifier.weight(1f),
                )
                ThemedButton(
                    onClick = onRefresh,
                    enabled = state !is ResourceLoadState.Loading,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("parcel_script_info_refresh"),
                ) {
                    Text(viewerStringResource("settings_parcel_script_info_refresh", "Refresh"))
                }
            }

            when (state) {
                ResourceLoadState.Idle,
                ResourceLoadState.Loading,
                -> {
                    Text(
                        text = viewerStringResource("settings_parcel_script_info_loading", "Loading parcel script usage…"),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier
                            .linkpointPoliteStatus()
                            .testTag("parcel_script_info_status"),
                    )
                }

                ResourceLoadState.Unavailable -> {
                    Text(
                        text = viewerStringResource("settings_parcel_script_info_unavailable", "Parcel script info is unavailable on this grid or while disconnected."),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier
                            .linkpointPoliteStatus()
                            .testTag("parcel_script_info_status"),
                    )
                }

                is ResourceLoadState.Error -> {
                    Text(
                        text = viewerStringResource("settings_parcel_script_info_error", "Could not load parcel script info (%1\$s).", state.message),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.error,
                        modifier = Modifier
                            .linkpointPoliteStatus()
                            .testTag("parcel_script_info_status"),
                    )
                }

                is ResourceLoadState.Loaded -> {
                    val report = state.data
                    val summaryText =
                        if (report.summary.availableMemoryKb != null) {
                            viewerStringResource(
                                "settings_parcel_script_info_summary_with_limit",
                                "Total: %1\$s / %2\$s KB · URLs: %3\$s",
                                report.summary.usedMemoryKb.toString(),
                                report.summary.availableMemoryKb.toString(),
                                report.summary.usedUrls.toString(),
                            )
                        } else {
                            viewerStringResource(
                                "settings_parcel_script_info_summary",
                                "Total: %1\$s KB · URLs: %2\$s",
                                report.summary.usedMemoryKb.toString(),
                                report.summary.usedUrls.toString(),
                            )
                        }
                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = contentCs.primary,
                        modifier = Modifier.testTag("parcel_script_info_summary"),
                    )

                    if (report.objects.isEmpty()) {
                        Text(
                            text = viewerStringResource("settings_parcel_script_info_empty", "No scripted objects reported on this parcel."),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier
                                .linkpointPoliteStatus()
                                .testTag("parcel_script_info_status"),
                        )
                    } else {
                        for ((index, entry) in report.objects.withIndex()) {
                            if (index > 0) {
                                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = LocalLinkpointDensity.current.microSpacing),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = entry.name,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = contentCs.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = LocalLinkpointDensity.current.textButtonHorizontalPadding),
                                )
                                Text(
                                    text = viewerStringResource(
                                        "settings_parcel_script_info_entry_metrics",
                                        "%1\$s KB · URLs: %2\$s",
                                        entry.memoryKb.toString(),
                                        entry.urls.toString(),
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
