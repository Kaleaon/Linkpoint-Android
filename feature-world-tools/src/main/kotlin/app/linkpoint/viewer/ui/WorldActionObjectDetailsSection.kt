package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun WorldActionObjectDetailsSection(
    host: ViewerHost,
    hit: PickHit,
    liveObj: SimObject,
    targetId: UUID?,
    props: ObjectInspectInfo?,
    ownerId: UUID?,
    ownerName: String,
    creatorId: UUID?,
    mediaFace: SharedMediaLogic.ResolvedMediaFace?,
    mediaImpl: ObjectMediaPlayback.MediaImplState?,
    unnamedObjectLabel: String,
    isConnected: Boolean,
    hasObjectCostCap: Boolean,
    uiState: WorldActionSheetUiState,
    onOpenBuildStudio: (PickHit, BuildStudioTab) -> Unit,
    onViewInAr: ((PickHit, String, Int?) -> Unit)?,
) {
    val session = host.session
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val obj = hit.obj
    WorldActionAccordionSection(
        title = stringResource(FeatureWorldToolsR.string.world_action_section_details),
        icon = LinkpointIcons.Status.Info,
        expanded = uiState.showDetails,
        onToggle = {
            uiState.showDetails = !uiState.showDetails
            if (uiState.showDetails) {
                uiState.showBuyConfirm = false
                uiState.showDeleteConfirm = false
                uiState.showEdit = false
                val _ = runConnectedSessionAction(session) {
                    session.requestObjectProperties(obj.localId, targetId, force = props == null)
                }
            }
        },
        modifier = Modifier.testTag("world_action_accordion_details"),
    ) {
        var detailsCostState by remember(obj.localId, targetId) {
            mutableStateOf<ResourceLoadState<ObjectCostData>>(
                liveObj.costData?.let { ResourceLoadState.Loaded(it) }
                    ?: if (!isConnected || !hasObjectCostCap) {
                        ResourceLoadState.Unavailable
                    } else {
                        ResourceLoadState.Idle
                    },
            )
        }
        fun refreshDetailsCost() {
            if (!isConnected || !hasObjectCostCap || targetId == null) {
                detailsCostState = liveObj.costData?.let { ResourceLoadState.Loaded(it) }
                    ?: ResourceLoadState.Unavailable
                return
            }
            detailsCostState = ResourceLoadState.Loading
            scope.launch {
                detailsCostState = try {
                    session.requestObjectCostResult(targetId).toResourceLoadState(ctx)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ResourceLoadState.Error(e.toUserFacingError(ctx))
                }
            }
        }
        LaunchedEffect(obj.localId, targetId, isConnected, hasObjectCostCap) {
            val cached = liveObj.costData
            if (cached != null) {
                detailsCostState = ResourceLoadState.Loaded(cached)
                return@LaunchedEffect
            }
            if (!isConnected || !hasObjectCostCap || targetId == null) {
                detailsCostState = ResourceLoadState.Unavailable
                return@LaunchedEffect
            }
            detailsCostState = ResourceLoadState.Loading
            detailsCostState = try {
                session.requestObjectCostResult(targetId).toResourceLoadState(ctx)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ResourceLoadState.Error(e.toUserFacingError(ctx))
            }
        }
        val linksetMembers = remember(obj.localId, liveObj, hit.isAvatar) {
            if (hit.isAvatar || liveObj.isAvatar) {
                emptyList()
            } else {
                session.scene.linksetMembers(liveObj)
            }
        }
        val linksetObjectIds = remember(targetId, linksetMembers) {
            collectInspectedObjectIds(targetId = targetId, linksetMembers = linksetMembers)
        }
        val linksetPropsMap by rememberScopedMapState(session.objectProperties, linksetObjectIds)
        val linksetNameIds = remember(linksetObjectIds, ownerId, creatorId, linksetMembers, linksetPropsMap) {
            collectInspectedNameIds(
                inspectedObjectIds = linksetObjectIds,
                ownerId = ownerId,
                creatorId = creatorId,
                linksetMembers = linksetMembers,
                propsMap = linksetPropsMap,
                propsLookup = { localId, fullId -> session.objectPropertiesFor(localId, fullId) },
            )
        }
        val linksetGroupIds = remember(props?.groupId, linksetMembers, linksetPropsMap) {
            collectInspectedGroupIds(
                groupId = props?.groupId,
                linksetMembers = linksetMembers,
                propsMap = linksetPropsMap,
                propsLookup = { localId, fullId -> session.objectPropertiesFor(localId, fullId) },
            )
        }
        val linksetKnownNames by rememberScopedMapState(session.knownNames, linksetNameIds)
        val knownGroupNames by rememberScopedMapState(session.knownGroupNames, linksetGroupIds)
        val creatorName =
            creatorId?.let { id ->
                if (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) {
                    "—"
                } else {
                    linksetKnownNames[id]?.takeIf { it.isNotBlank() } ?: "—"
                }
            } ?: "—"
        val loadedLandImpact = (detailsCostState as? ResourceLoadState.Loaded)?.data?.landImpact
        val viewInArCallback: (() -> Unit)? = if (!hit.isAvatar && onViewInAr != null) {
            {
                val resolvedTitle = props?.name?.takeIf { it.isNotBlank() }
                    ?: targetId?.let { linksetKnownNames[it] }?.takeIf { it.isNotBlank() }
                    ?: ctx.getString(FeatureWorldToolsR.string.world_unnamed_object)
                onViewInAr(hit, resolvedTitle, loadedLandImpact)
            }
        } else {
            null
        }
        val linksetParts = rememberLinksetInspectorParts(
            session = session,
            liveObj = liveObj,
            isAvatar = hit.isAvatar,
            propsMap = linksetPropsMap,
            knownNames = linksetKnownNames,
            knownGroupNames = knownGroupNames,
            unnamedLabel = unnamedObjectLabel,
        )
        val linksetPropsLoader = rememberLinksetPartsPropertyLoader(
            session = session,
            isConnected = isConnected,
            objectKey = obj.localId to targetId,
        )
        ObjectDetailsSummary(
            hit = hit,
            props = props,
            ownerName = ownerName,
            creatorName = creatorName,
            mediaFace = mediaFace,
            mediaImpl = mediaImpl,
            costState = detailsCostState,
            onRefreshCost = ::refreshDetailsCost,
            onEditPermissions = { onOpenBuildStudio(hit, BuildStudioTab.PERMISSIONS) },
            onViewInAr = viewInArCallback,
            linksetParts = linksetParts,
            onOpenProfile = { id, name -> host.openProfile(id, name) },
            onRequestLinksetPartProperties = linksetPropsLoader,
        )
        val validOwnerId = ownerId?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
        val validCreatorId =
            creatorId?.takeUnless {
                it.mostSignificantBits == 0L &&
                    it.leastSignificantBits == 0L
            }
        if (validOwnerId != null || validCreatorId != null) {
            WorldDetailsProfileButtons(
                host = host,
                validOwnerId = validOwnerId,
                ownerName = ownerName,
                validCreatorId = validCreatorId,
                creatorName = creatorName,
            )
        }
    }
}
