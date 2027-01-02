package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.CapabilityResourceResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.TaskInventoryLoadState
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.sqrt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun ObjectsDetailInspector(
    host: ViewerHost,
    selectionState: NonWorldSplitSelectionState,
    modifier: Modifier = Modifier,
    actionCoordinator: DetailInspectorActionCoordinator = rememberCurrentDetailInspectorActionCoordinator(),
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val connState by host.session.state.collectAsStateWithLifecycle()
    val parcel by host.session.parcel.collectAsStateWithLifecycle()
    val sceneRevision by host.session.scene.structuralRevision.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val liveAgentPos by rememberQuantizedAgentPosition(host.session.agentPosition)
    val privacy = rememberDetailInspectorPrivacyPolicy(host)
    val hiddenLocationLabel = stringResource(UiComponentsR.string.shell_root_location_hidden)
    val redactedResidentLabel = stringResource(UiComponentsR.string.social_people_radar_legend_resident)
    val isConnected = connState == ConnectionState.CONNECTED
    val disconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)

    LaunchedEffect(sceneRevision) {
        selectionState.pruneStaleObject(host.session.scene)
    }

    val selected = selectionState.selectedObjectSnapshot
    val selectedLocalId = selected?.localId
    val selectedFullId = selected?.fullId
    var selectedSceneTick by remember(selectedLocalId, selectedFullId) { mutableIntStateOf(0) }
    LaunchedEffect(host.session, selectedLocalId, selectedFullId) {
        val localId = selectedLocalId ?: return@LaunchedEffect
        var observedObj = host.session.scene.get(localId)
            ?.takeIf { matchesObjectInspectorIdentity(selectedFullId, it.fullId) }
        var observedPos = observedObj?.let { host.session.scene.worldTransform(it)?.first ?: it.position }
        while (true) {
            delay(AREA_SEARCH_FALLBACK_POLL_MS)
            val currentObj = host.session.scene.get(localId)
                ?.takeIf { matchesObjectInspectorIdentity(selectedFullId, it.fullId) }
            val currentPos = currentObj?.let { host.session.scene.worldTransform(it)?.first ?: it.position }
            if (currentObj !== observedObj || currentPos != observedPos) {
                observedObj = currentObj
                observedPos = currentPos
                selectedSceneTick++
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("detail_inspector_objects"),
    ) {
        if (selectionState.isDetailHydrating || (selectionState.selectedObjectLocalId != null && selected == null)) {
            DetailHydratingSkeleton()
            return@Column
        }
        if (selected == null) {
            val objectCount = remember(sceneRevision) { host.session.scene.size }
            DetailEmptySummaryCard(
                message = stringResource(R.string.split_detail_empty_objects),
                metrics = listOf(
                    stringResource(R.string.split_detail_label_nearby_objects) to LocaleFormatters.formatInteger(objectCount),
                    stringResource(R.string.tab_parcel) to privacy.redactParcelName(
                        rawParcelName = parcel?.name,
                        hiddenFallback = hiddenLocationLabel,
                    ),
                ),
            )
            return@Column
        }

        val selectedFullId = selected.fullId
        val selectedSceneObj = remember(sceneRevision, selectedSceneTick, selected.localId, selectedFullId) {
            host.session.scene.get(selected.localId)?.takeIf { matchesObjectInspectorIdentity(selectedFullId, it.fullId) }
        }
        val selectedCircuit = remember(host.session, selected) { host.session.currentCircuit }
        val selectedAccount = remember(host.session, selected) { host.session.selfId }
        val selectedRegion = remember(host.session, selected) { region }
        fun isCurrentSelection(): Boolean = host.session.state.value == ConnectionState.CONNECTED &&
            selectedCircuit != null && host.session.currentCircuit === selectedCircuit &&
            selectedAccount != null && host.session.selfId == selectedAccount && host.session.region.value == selectedRegion &&
            matchesObjectInspectorIdentity(selectedFullId, host.session.scene.get(selected.localId)?.fullId)
        val canAct = isConnected && isCurrentSelection()
        val targetFullId = selectedFullId?.takeIf { canAct }
        val liveProps by rememberScopedValueState(host.session.objectProperties, targetFullId)
        val ownerId = (liveProps?.ownerId ?: selectedSceneObj?.ownerId?.takeIf { canAct } ?: selected.ownerId)
            ?.takeUnless { it == Messages.NULL_UUID }
        val creatorId = liveProps?.creatorId?.takeUnless { it == Messages.NULL_UUID }
        val nameIds = remember(canAct, targetFullId, ownerId, creatorId) {
            if (canAct) setOfNotNull(targetFullId, ownerId, creatorId) else emptySet()
        }
        val knownNames by rememberScopedMapState(host.session.knownNames, nameIds)

        var fetchedCostData by remember(selected.localId, targetFullId, selectedAccount, selectedCircuit, selectedRegion, canAct) {
            mutableStateOf<ObjectCostData?>(null)
        }

        LaunchedEffect(ownerId, creatorId, selectedCircuit, canAct, privacy.hideNamesGlobally) {
            if (!isCurrentSelection() || privacy.hideNamesGlobally) return@LaunchedEffect
            if (ownerId != null && knownNames[ownerId].isNullOrBlank()) {
                host.session.requestAgentName(ownerId)
            }
            if (creatorId != null && knownNames[creatorId].isNullOrBlank()) {
                host.session.requestAgentName(creatorId)
            }
        }

        LaunchedEffect(selected.localId, targetFullId, selectedCircuit, canAct) {
            val fullId = targetFullId ?: return@LaunchedEffect
            if (!isCurrentSelection() || selected.isAvatar || selectedSceneObj?.costData != null) {
                return@LaunchedEffect
            }
            if (selectedSceneObj?.costData == null) {
                val result = try {
                    host.session.requestObjectCostResult(fullId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (result is CapabilityResourceResult.Available && isCurrentSelection()) {
                    fetchedCostData = result.data
                }
            }
            try {
                host.session.requestTaskInventory(selected.localId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Task inventory may be unavailable for non-modifiable objects.
            }
        }

        val rawDisplayName = liveProps?.name?.takeIf { it.isNotBlank() }
            ?: targetFullId?.let { knownNames[it] }?.takeIf { it.isNotBlank() }
            ?: selected.name.takeIf { it.isNotBlank() }
            ?: "—"
        val displayName = if (selected.isAvatar) {
            privacy.redactResidentName(
                rawName = rawDisplayName,
                avatarId = targetFullId ?: selectedFullId,
                fallback = redactedResidentLabel,
            )
        } else {
            rawDisplayName
        }
        val ownerName = privacy.redactResidentName(
            rawName = knownNames.resolveAgentName(ownerId, fallback = selected.ownerName),
            avatarId = ownerId,
            fallback = redactedResidentLabel,
        )
        val creatorName = privacy.redactResidentName(
            rawName = knownNames.resolveAgentName(creatorId, fallback = selected.creatorName),
            avatarId = creatorId,
            fallback = redactedResidentLabel,
        )
        val description = liveProps?.description?.takeIf { it.isNotBlank() }
            ?: selected.description?.takeIf { it.isNotBlank() }
            ?: "—"
        val liveLandImpact = selectedSceneObj?.costData?.landImpact?.takeIf { canAct && it > 0 }
            ?: fetchedCostData?.landImpact?.takeIf { it > 0 }
        val primOrLandImpact = liveLandImpact ?: selected.landImpact ?: selected.primCount

        val liveWorldPos = remember(sceneRevision, selectedSceneTick, selectedSceneObj, selected.worldPos) {
            selectedSceneObj?.let { host.session.scene.worldTransform(it)?.first ?: it.position }
                ?: selected.worldPos
        }
        val liveDistanceMeters = remember(liveWorldPos, liveAgentPos, selected.distanceMeters) {
            val dx = liveWorldPos.x - liveAgentPos.x
            val dy = liveWorldPos.y - liveAgentPos.y
            val dz = liveWorldPos.z - liveAgentPos.z
            val dist = sqrt(dx * dx + dy * dy + dz * dz)
            if (dist.isFinite()) dist else selected.distanceMeters
        }
        val distanceText = privacy.redactDistanceMeters(
            distanceMeters = liveDistanceMeters,
            hiddenFallback = hiddenLocationLabel,
            formatMeters = LocaleFormatters::formatMeters,
        )
        val posText = privacy.redactCoordinates(
            x = liveWorldPos.x,
            y = liveWorldPos.y,
            z = liveWorldPos.z,
            hiddenFallback = hiddenLocationLabel,
            formatInt = LocaleFormatters::formatInteger,
        )

        val isAttachment = selected.isAttachment || (selectedSceneObj != null && host.session.scene.isAttached(selectedSceneObj))
        val isSelfAvatar = selected.isAvatar &&
            host.session.selfId != null &&
            (targetFullId ?: selectedFullId) == host.session.selfId
        val isOwnerSelf = !selected.isAvatar && !isAttachment &&
            host.session.selfId != null && ownerId == host.session.selfId
        val props = liveProps
        val isForSale = !selected.isAvatar && (props?.isForSale ?: selected.isForSale)
        val salePrice = if (props?.isForSale == true) props.salePrice else selected.salePrice
        val saleType = if (props?.isForSale == true) props.saleType else selected.saleType
        val taskInventoryState by rememberScopedValueState(host.session.taskInventoryStates, targetFullId)
        val loadedTaskItems = (taskInventoryState as? TaskInventoryLoadState.Loaded)?.items
        val scripts = remember(loadedTaskItems) { loadedTaskItems?.filter { it.isScript }.orEmpty() }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .compactChromeAdaptiveVerticalScroll(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
        ) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                ) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("detail_object_name"),
                    )
                    DetailMetadataRow(
                        label = stringResource(UiComponentsR.string.inventory_properties_owner),
                        value = ownerName,
                    )
                    DetailMetadataRow(
                        label = stringResource(UiComponentsR.string.inventory_properties_creator),
                        value = creatorName,
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_distance),
                        value = distanceText,
                    )
                    DetailMetadataRow(
                        label = stringResource(R.string.split_detail_label_position),
                        value = posText,
                    )
                    DetailMetadataRow(
                        label = stringResource(FeatureWorldToolsR.string.split_detail_label_prims),
                        value = LocaleFormatters.formatInteger(primOrLandImpact),
                    )
                    DetailMetadataRow(
                        label = stringResource(UiComponentsR.string.inventory_properties_description),
                        value = description,
                    )
                }
            }

            val canSitSelected = !selected.isAvatar && !isAttachment &&
                (selectedSceneObj == null || host.session.scene.canSitOn(selectedSceneObj))
            ObjectsDetailActionRow(
                host = host,
                selected = selected,
                selectedFullId = selectedFullId,
                targetFullId = targetFullId,
                ownerId = ownerId,
                ownerName = ownerName,
                displayName = displayName,
                liveWorldPos = liveWorldPos,
                isConnected = canAct,
                disconnectedMsg = disconnectedMsg,
                canSitSelected = canSitSelected,
                isSelfAvatar = isSelfAvatar,
                isOwnerSelf = isOwnerSelf,
                isForSale = isForSale,
                salePrice = salePrice,
                saleType = saleType,
                scripts = scripts,
                actionCoordinator = actionCoordinator,
                liveProps = liveProps,
                canShowOwnerProfile = privacy.canOpenProfile(ownerId),
            )

            if (!selected.isAvatar && targetFullId != null) {
                ObjectsDetailTaskInventoryCard(
                    host = host,
                    localId = selected.localId,
                    isConnected = canAct,
                    taskInventoryState = taskInventoryState,
                    scripts = scripts,
                    actionCoordinator = actionCoordinator,
                )
            }
        }
    }
}
