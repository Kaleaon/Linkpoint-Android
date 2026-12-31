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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.inventory.R as InventoryR

@Composable
internal fun WorldActionObjectDetailsSection(
    host: ViewerHost,
    hit: PickHit,
    liveObj: SimObject,
    targetId: UUID?,
    props: ObjectInspectInfo?,
    propsMap: Map<UUID, ObjectInspectInfo>,
    knownNames: Map<UUID, String>,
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
        title = stringResource(R.string.world_action_section_details),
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
        val creatorName =
            creatorId?.let { id ->
                if (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) {
                    "—"
                } else {
                    knownNames[id]?.takeIf { it.isNotBlank() } ?: "—"
                }
            } ?: "—"
        val loadedLandImpact = (detailsCostState as? ResourceLoadState.Loaded)?.data?.landImpact
        val viewInArCallback: (() -> Unit)? = if (!hit.isAvatar && onViewInAr != null) {
            {
                val resolvedTitle = props?.name?.takeIf { it.isNotBlank() }
                    ?: targetId?.let { knownNames[it] }?.takeIf { it.isNotBlank() }
                    ?: ctx.getString(InventoryR.string.world_unnamed_object)
                onViewInAr(hit, resolvedTitle, loadedLandImpact)
            }
        } else {
            null
        }
        val knownGroupNames by session.knownGroupNames.collectAsStateWithLifecycle()
        val linksetParts = rememberLinksetInspectorParts(
            session = session,
            liveObj = liveObj,
            isAvatar = hit.isAvatar,
            propsMap = propsMap,
            knownNames = knownNames,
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
