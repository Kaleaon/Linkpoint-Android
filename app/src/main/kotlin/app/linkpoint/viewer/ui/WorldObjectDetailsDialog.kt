package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.OndemandVideo
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AttachmentPickResolver
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.viewer.R
import app.linkpoint.viewer.UnpackProgressState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.maxAvatarComplexity
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.refreshEntityTextures
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHoldActionButton
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
internal fun rememberLinksetInspectorParts(
    session: ViewerSession,
    liveObj: SimObject,
    isAvatar: Boolean,
    propsMap: Map<UUID, ObjectPropertiesInfo>,
    knownNames: Map<UUID, String>,
    knownGroupNames: Map<UUID, String> = emptyMap(),
    unnamedLabel: String,
): List<LinksetPartInspectorItem> = remember(liveObj, isAvatar, propsMap, knownNames, knownGroupNames, unnamedLabel) {
    if (isAvatar || liveObj.isAvatar) {
        emptyList()
    } else {
        val members = session.scene.linksetMembers(liveObj)
        if (members.size <= 1) {
            emptyList()
        } else {
            buildLinksetPartInspectorItems(
                members = members,
                propsMap = propsMap,
                propsLookup = { localId, fullId -> session.objectPropertiesFor(localId, fullId) },
                knownNames = knownNames,
                knownGroupNames = knownGroupNames,
                unnamedLabel = unnamedLabel,
            )
        }
    }
}

/** Reject a delayed batch's stale local-ID mapping before selecting the simulator object. */
internal fun currentLinksetPartRequestIdentity(
    part: LinksetPartInspectorItem,
    currentFullId: UUID?,
): Pair<Long, UUID>? {
    val expected = part.fullId ?: return null
    if (expected != currentFullId || expected == UUID(0L, 0L)) return null
    return part.localId to expected
}

@Composable
internal fun rememberLinksetPartsPropertyLoader(
    session: ViewerSession,
    isConnected: Boolean,
    objectKey: Any,
): suspend (List<LinksetPartInspectorItem>) -> Unit {
    val requestedParts = remember(session, isConnected, objectKey) { mutableSetOf<Pair<Long, UUID>>() }
    val requestedAgentIds = remember(session, isConnected, objectKey) { mutableSetOf<UUID>() }
    return remember(session, isConnected, objectKey) {
        { parts ->
            if (isConnected) {
                val pending = parts.filter { part ->
                    val identity = currentLinksetPartRequestIdentity(part, session.scene.get(part.localId)?.fullId)
                    (!part.propertiesLoaded || part.creationDate == 0L) && identity != null && identity !in requestedParts
                }
                val batches = pending.chunked(LINKSET_PARTS_PROPS_BATCH_SIZE)
                for ((batchIndex, batch) in batches.withIndex()) {
                    for (part in batch) {
                        // A child can disappear or recycle its local ID during the inter-batch delay.
                        val identity = currentLinksetPartRequestIdentity(part, session.scene.get(part.localId)?.fullId)
                            ?: continue
                        if (identity in requestedParts) continue
                        val sent = runConnectedSessionAction(session) {
                            session.requestObjectProperties(identity.first, identity.second, force = true)
                        }
                        if (sent) {
                            val _ = requestedParts.add(identity)
                        }
                    }
                    if (batchIndex < batches.lastIndex) {
                        delay(LINKSET_PARTS_PROPS_BATCH_DELAY_MS)
                    }
                }
                for (part in parts) {
                    if (currentLinksetPartRequestIdentity(part, session.scene.get(part.localId)?.fullId) == null) continue
                    val cid = part.creatorId
                    if (cid != null && part.creatorName == "—" && requestedAgentIds.add(cid)) {
                        val _ = runConnectedSessionAction(session) {
                            session.requestAgentName(cid)
                        }
                    }
                    val oid = part.ownerId
                    if (oid != null && part.ownerName == "—" && requestedAgentIds.add(oid)) {
                        val _ = runConnectedSessionAction(session) {
                            session.requestAgentName(oid)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ObjectDetailsSummary(
    hit: PickHit,
    props: ObjectPropertiesInfo?,
    ownerName: String,
    creatorName: String = "—",
    mediaFace: SharedMediaLogic.ResolvedMediaFace? = null,
    mediaImpl: ObjectMediaPlayback.MediaImplState? = null,
    costState: ResourceLoadState<ObjectCostData>? = null,
    onRefreshCost: (() -> Unit)? = null,
    onEditPermissions: (() -> Unit)? = null,
    compactSingleColumn: Boolean = true,
    primCount: Int? = null,
    scriptCount: Int? = null,
    groupName: String? = null,
    onViewInAr: (() -> Unit)? = null,
    linksetParts: List<LinksetPartInspectorItem> = emptyList(),
    onOpenProfile: ((UUID, String) -> Unit)? = null,
    onRequestLinksetPartProperties: (suspend (List<LinksetPartInspectorItem>) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val obj = hit.obj
    val targetId = hit.fullId ?: obj.fullId
    var showWeightsBreakdown by remember(obj.localId, targetId) { mutableStateOf(false) }
    val resolvedMedia = mediaFace ?: SharedMediaLogic.resolveMediaFace(obj, hit.faceIndex)
    val description = props?.description?.takeIf { it.isNotBlank() } ?: "—"
    val kind =
        objectGeometryKindLabel(
            obj,
            genericLabel = stringResource(R.string.world_object_kind_object),
            treeLabel = stringResource(R.string.world_object_kind_tree),
            grassLabel = stringResource(R.string.world_object_kind_grass),
            meshLabel = stringResource(R.string.world_object_kind_mesh),
            sculptLabel = stringResource(R.string.world_object_kind_sculpt),
            primLabel = stringResource(R.string.world_object_kind_prim),
        )
    val traitChildOf = stringResource(R.string.world_object_trait_child_of, obj.parentId)
    val traitRoot = stringResource(R.string.world_object_trait_root)
    val traitParticles = stringResource(R.string.world_object_trait_particles)
    val traitLight = stringResource(R.string.world_object_trait_light)
    val traitAnimesh = stringResource(R.string.world_object_trait_animesh)
    val traitSharedMedia = stringResource(R.string.world_object_trait_shared_media)
    val traitForSale =
        if (props?.isForSale == true) {
            stringResource(
                R.string.world_object_trait_for_sale,
                LocaleFormatters.isolateLtr("L$${props.salePrice}"),
                stringResource(formatSaleTypeLabel(props.saleType)),
            )
        } else {
            null
        }
    val traits =
        buildList {
            if (obj.parentId != 0L) add(traitChildOf) else add(traitRoot)
            if (obj.particles != null) add(traitParticles)
            if (obj.light != null) add(traitLight)
            if (obj.isAnimesh) add(traitAnimesh)
            if (resolvedMedia != null) add(traitSharedMedia)
            if (traitForSale != null) add(traitForSale)
        }.joinToString(" · ")
    val effectiveCostState = costState ?: obj.costData?.let { ResourceLoadState.Loaded(it) }
    val mediaDetailsContent: (@Composable () -> Unit)? = if (resolvedMedia != null) {
        {
            val currentMediaUrl = SharedMediaLogic.activeUrlFor(resolvedMedia.entry, mediaImpl)
            DetailRow(stringResource(R.string.world_shared_media_detail_face), stringResource(R.string.world_shared_media_face_chip, resolvedMedia.faceIndex))
            DetailRow(stringResource(R.string.world_shared_media_url_label), currentMediaUrl.ifBlank { "—" })
            DetailRow(stringResource(R.string.world_shared_media_detail_home_url), resolvedMedia.entry.homeUrl.ifBlank { "—" })
            DetailRow(stringResource(R.string.world_shared_media_detail_state), stringResource(SharedMediaLogic.playbackStateLabelRes(mediaImpl?.state)))
        }
    } else {
        null
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ObjectInspectorCategorizedGrid(
            hit = hit,
            props = props,
            ownerName = ownerName,
            creatorName = creatorName,
            groupName = groupName,
            description = description,
            kind = kind,
            traits = traits,
            effectiveCostState = effectiveCostState,
            showWeightsBreakdown = showWeightsBreakdown,
            onToggleWeightsBreakdown = { showWeightsBreakdown = !showWeightsBreakdown },
            onRefreshCost = onRefreshCost,
            onEditPermissions = onEditPermissions,
            compactSingleColumn = compactSingleColumn,
            primCount = primCount,
            scriptCount = scriptCount,
            mediaDetailsContent = mediaDetailsContent,
            onViewInAr = onViewInAr,
            linksetParts = linksetParts,
            onOpenProfile = onOpenProfile,
            onRequestLinksetPartProperties = onRequestLinksetPartProperties,
        )
        if (compactSingleColumn) {
            Text(
                text = stringResource(R.string.world_world_action_uuid, targetId?.toString() ?: "—"),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun DetailRow(
    label: String,
    value: String,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.weight(0.34f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = cs.onSurface,
            modifier = Modifier.weight(0.66f),
        )
    }
}

/**
 * Accessible modal Object Details dialog shared with the nearby Objects screen.
 */
@Composable
fun ObjectDetailsDialog(
    host: ViewerHost,
    hit: PickHit,
    onDismiss: () -> Unit,
) {
    val session = host.session
    val scope = rememberCoroutineScope()
    val sessionState by session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val capabilities by session.capabilities.collectAsStateWithLifecycle()
    val hasObjectCostCap = !capabilities["GetObjectCost"].isNullOrBlank()
    val isSeated by session.isSeated.collectAsStateWithLifecycle()
    val propsMap by session.objectProperties.collectAsStateWithLifecycle()
    val knownNames by session.knownNames.collectAsStateWithLifecycle()
    val knownGroupNames by session.knownGroupNames.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val quantizedAgentPos by rememberRlvaReachAgentPosition(session.agentPosition)
    val obj = hit.obj
    val targetId = hit.fullId ?: obj.fullId
    val touchReach =
        remember(rlvaEnabled, rlvaRestrictions, quantizedAgentPos, obj.localId, hit.worldPoint) {
            session.queryRlvaTouchReach(
                localId = obj.localId,
                position = hit.worldPoint,
                rlvaEnabled = rlvaEnabled,
            )
        }
    val touchBlockedByRlva = touchReach.blockedByRlva
    val canUnsitByRlva = remember(rlvaEnabled, rlvaRestrictions) { !rlvaEnabled || session.rlva.canUnsit() }
    val sitReach =
        remember(rlvaEnabled, rlvaRestrictions, isSeated, quantizedAgentPos, targetId) {
            session.queryRlvaSitReach(
                targetId = targetId,
                rlvaEnabled = rlvaEnabled,
            )
        }
    val maxSitDist = sitReach.maxDistanceMeters
    val sitTooFarByRlva = sitReach.blockedByDistance
    val sitBlockedByUnsitRlva = sitReach.blockedByUnsitRestriction
    val sitBlockedByRlva = sitReach.blockedByRlva
    val unsitBlockedByRlva = !canUnsitByRlva
    val liveObj = targetId?.let { session.scene.findByFullId(it) } ?: obj
    val canSitTarget = !hit.isAvatar && session.scene.canSitOn(obj) && session.scene.canSitOn(liveObj)
    val dialogMediaFace = SharedMediaLogic.resolveMediaFace(liveObj, hit.faceIndex)
    val dialogMediaImpl =
        if (targetId != null && dialogMediaFace != null) {
            session.mediaImplFor(targetId, dialogMediaFace.faceIndex)
        } else {
            null
        }
    val props = (targetId?.let { propsMap[it] }) ?: session.objectPropertiesFor(obj.localId, targetId)
    val buyHit = resolveLinksetRootHit(session.scene, hit, liveObj)
    val buyProps = resolveEffectiveBuyProps(
        buyHit = buyHit,
        tappedLocalId = obj.localId,
        tappedProps = props,
        propsMap = propsMap,
        session = session,
    )
    val ownerId = props?.ownerId ?: obj.ownerId
    val creatorId = props?.creatorId

    LaunchedEffect(obj.localId, targetId, buyHit.obj.localId, buyHit.fullId, isConnected) {
        if (!isConnected) return@LaunchedEffect
        val _ = runConnectedSessionAction(session) {
            session.requestObjectProperties(obj.localId, targetId)
            if (buyHit.obj.localId != obj.localId) {
                session.requestObjectProperties(buyHit.obj.localId, buyHit.fullId)
            }
        }
    }
    LaunchedEffect(ownerId, creatorId, isConnected) {
        if (!isConnected) return@LaunchedEffect
        if (ownerId != null) {
            val _ = runConnectedSessionAction(session) {
                session.requestAgentName(ownerId)
            }
        }
        if (creatorId != null) {
            val _ = runConnectedSessionAction(session) {
                session.requestAgentName(creatorId)
            }
        }
    }

    val dialogContext = LocalContext.current
    val unnamedObjectLabel = stringResource(R.string.world_unnamed_object)
    val displayName = resolveObjectDisplayName(
        obj,
        props,
        knownNames,
        fallbackLabel = stringResource(R.string.world_unnamed_object),
    )
    val ownerName = resolveObjectOwnerName(obj, props, knownNames)
    val creatorName =
        creatorId?.let { id ->
            if (id.mostSignificantBits == 0L && id.leastSignificantBits == 0L) {
                "—"
            } else {
                knownNames[id]?.takeIf { it.isNotBlank() } ?: "—"
            }
        } ?: "—"
    val disconnectedMsg = stringResource(R.string.shell_reconnecting_action_unavailable)
    var feedback by remember(hit) { mutableStateOf<String?>(null) }
    var showBuySheet by remember(hit) { mutableStateOf(false) }
    var dialogCostState by remember(obj.localId, targetId) {
        mutableStateOf<ResourceLoadState<ObjectCostData>>(
            liveObj.costData?.let { ResourceLoadState.Loaded(it) }
                ?: if (!isConnected || !hasObjectCostCap) {
                    ResourceLoadState.Unavailable
                } else {
                    ResourceLoadState.Idle
                },
        )
    }

    fun refreshDialogCost() {
        if (!isConnected || !hasObjectCostCap || targetId == null) {
            dialogCostState = liveObj.costData?.let { ResourceLoadState.Loaded(it) }
                ?: ResourceLoadState.Unavailable
            return
        }
        dialogCostState = ResourceLoadState.Loading
        scope.launch {
            dialogCostState = try {
                session.requestObjectCostResult(targetId).toResourceLoadState(dialogContext)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ResourceLoadState.Error(e.toUserFacingError(dialogContext))
            }
        }
    }

    LaunchedEffect(obj.localId, targetId, isConnected, hasObjectCostCap) {
        val cached = liveObj.costData
        if (cached != null) {
            dialogCostState = ResourceLoadState.Loaded(cached)
            return@LaunchedEffect
        }
        if (!isConnected || !hasObjectCostCap || targetId == null) {
            dialogCostState = ResourceLoadState.Unavailable
            return@LaunchedEffect
        }
        dialogCostState = ResourceLoadState.Loading
        dialogCostState = try {
            session.requestObjectCostResult(targetId).toResourceLoadState(dialogContext)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ResourceLoadState.Error(e.toUserFacingError(dialogContext))
        }
    }

    ThemedDialog(
        title = displayName,
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                variant = ThemedButtonVariant.TEXT,
            ) { Text(stringResource(R.string.world_build_studio_close)) }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
            val dialogLinksetParts = rememberLinksetInspectorParts(
                session = session,
                liveObj = liveObj,
                isAvatar = hit.isAvatar,
                propsMap = propsMap,
                knownNames = knownNames,
                knownGroupNames = knownGroupNames,
                unnamedLabel = unnamedObjectLabel,
            )
            val dialogLinksetPropsLoader = rememberLinksetPartsPropertyLoader(
                session = session,
                isConnected = isConnected,
                objectKey = obj.localId to targetId,
            )
            ObjectDetailsSummary(
                hit = hit,
                props = props,
                ownerName = ownerName,
                creatorName = creatorName,
                mediaFace = dialogMediaFace,
                mediaImpl = dialogMediaImpl,
                costState = dialogCostState,
                onRefreshCost = ::refreshDialogCost,
                linksetParts = dialogLinksetParts,
                onOpenProfile = { id, name -> host.openProfile(id, name) },
                onRequestLinksetPartProperties = dialogLinksetPropsLoader,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                val detailsContext = LocalContext.current
                val rlvaLockedState = stringResource(R.string.world_rlva_locked_state)
                val dialogTouchNotice = rlvaTouchBlockedNotice(touchReach)
                val dialogTouchBlockedMaxMsg = dialogTouchNotice.maxDistanceMeters?.let { limit ->
                    stringResource(dialogTouchNotice.resId, LocaleFormatters.formatMeters(limit))
                } ?: stringResource(dialogTouchNotice.resId)
                val dialogSitNotice = rlvaSitBlockedNotice(maxSitDist)
                val dialogSitBlockedMaxMsg = dialogSitNotice.maxDistanceMeters?.let { limit ->
                    stringResource(dialogSitNotice.resId, LocaleFormatters.formatMeters(limit))
                } ?: stringResource(dialogSitNotice.resId)
                ThemedButton(
                    enabled = !touchBlockedByRlva,
                    onClick = {
                        if (touchBlockedByRlva) {
                            feedback = dialogTouchBlockedMaxMsg
                        } else if (runConnectedSessionAction(session, disconnectedMsg, { feedback = it }) {
                                val _ = session.touchObject(obj.localId, hit.faceIndex, hit.worldPoint, hit.uv, hit.st, hit.normal, hit.binormal)
                            }
                        ) {
                            feedback = detailsContext.getString(R.string.world_action_status_touched_object, displayName)
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics {
                            if (touchBlockedByRlva) {
                                stateDescription = rlvaLockedState
                            }
                        }
                        .testTag("object_dialog_touch"),
                ) {
                    Text(
                        props?.touchName?.takeIf { it.isNotBlank() }
                            ?: stringResource(R.string.world_area_search_action_touch),
                    )
                }

                val dialogStandBlockedMsg = stringResource(R.string.world_action_stand_blocked_rlva)
                if (isSeated) {
                    ThemedButton(
                        enabled = !unsitBlockedByRlva,
                        onClick = {
                            var ok = false
                            if (runConnectedSessionAction(session, disconnectedMsg, { feedback = it }) {
                                    ok = session.standUp()
                                }
                            ) {
                                feedback = if (ok) dialogContext.getString(R.string.world_action_standing_up) else dialogStandBlockedMsg
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics {
                                if (unsitBlockedByRlva) {
                                    stateDescription = rlvaLockedState
                                }
                            }
                            .testTag("object_dialog_stand"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) { Text(stringResource(R.string.world_world_action_stand)) }
                }
                if (targetId != null && canSitTarget) {
                    ThemedButton(
                        enabled = !sitBlockedByRlva,
                        onClick = {
                            if (sitBlockedByRlva) {
                                feedback = when {
                                    sitTooFarByRlva -> dialogSitBlockedMaxMsg
                                    sitBlockedByUnsitRlva -> dialogStandBlockedMsg
                                    else -> dialogContext.getString(R.string.world_action_sit_blocked_rlva)
                                }
                            } else {
                                var ok = false
                                if (runConnectedSessionAction(session, disconnectedMsg, { feedback = it }) {
                                        val sitOffset = WorldPicker.localSitOffset(hit, session.scene)
                                        ok = session.sitOn(targetId, sitOffset)
                                    }
                                ) {
                                    feedback = if (ok) dialogContext.getString(R.string.world_action_sitting_on, displayName) else dialogContext.getString(R.string.world_action_sit_blocked_rlva)
                                }
                            }
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics {
                                if (sitBlockedByRlva) {
                                    stateDescription = rlvaLockedState
                                }
                            }
                            .testTag("object_dialog_sit"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) { Text(props?.sitName?.takeIf { it.isNotBlank() } ?: stringResource(R.string.world_world_sit)) }
                }

                if (buyProps != null) {
                    ThemedButton(
                        onClick = { showBuySheet = true },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("object_dialog_buy"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) { Text(stringResource(R.string.world_action_buy_linden, buyProps.salePrice)) }
                    WorldActionPinWishlistDialogButton(
                        host,
                        displayName,
                        creatorName.takeUnless { it == "—" } ?: ownerName.takeUnless { it == "—" }.orEmpty(),
                        buyProps.salePrice,
                        hit.worldPoint.x,
                        hit.worldPoint.y,
                        hit.worldPoint.z,
                        targetId?.toString(),
                    ) { feedback = it }
                }

                if (targetId != null) {
                    ThemedButton(
                        onClick = {
                            host.openPaymentModal(
                                PaymentTarget.InWorldObject(
                                    id = targetId,
                                    name = displayName,
                                    localId = obj.localId,
                                    ownerId = ownerId?.takeIf { it != UUID(0, 0) } ?: obj.ownerId,
                                ),
                            )
                        },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("object_dialog_pay"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) { Text(stringResource(R.string.social_people_pay_l)) }
                }

                ThemedButton(
                    onClick = {
                        host.setActiveBeacon(WorldBeacon(displayName, hit.worldPoint, obj.localId))
                        feedback = detailsContext.getString(R.string.world_action_status_beacon_set)
                    },
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("object_dialog_beacon"),
                    variant = ThemedButtonVariant.OUTLINED,
                ) { Text(stringResource(R.string.world_world_action_beacon)) }
            }
            feedback?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
            }
        }
    }

    if (showBuySheet && buyProps != null) {
        val buyDisplayName = if (buyHit.obj.localId == hit.obj.localId) {
            displayName
        } else {
            resolveObjectDisplayName(buyHit.obj, buyProps, knownNames, fallbackLabel = unnamedObjectLabel)
        }
        ObjectBuySheet(
            host = host,
            hit = buyHit,
            props = buyProps,
            displayName = buyDisplayName,
            onDismiss = { showBuySheet = false },
            onPurchased = { msg ->
                feedback = msg
                showBuySheet = false
            },
        )
    }
}

@Composable
internal fun WorldDetailsProfileButtons(
    host: ViewerHost,
    validOwnerId: UUID?,
    ownerName: String,
    validCreatorId: UUID?,
    creatorName: String,
) {
    ThemedFlowActionRow(
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
        verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
    ) {
        if (validOwnerId != null) {
            val ownerProfileFallback = stringResource(R.string.world_action_owner_fallback)
            ThemedButton(
                onClick = {
                    host.openProfile(
                        validOwnerId,
                        ownerName.takeUnless { it == "—" } ?: ownerProfileFallback,
                    )
                },
                modifier =
                Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_details_owner_profile"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(R.string.world_world_action_owner_profile))
            }
        }
        if (validCreatorId != null && validCreatorId != validOwnerId) {
            val creatorProfileFallback = stringResource(R.string.world_action_creator_fallback)
            ThemedButton(
                onClick = {
                    host.openProfile(
                        validCreatorId,
                        creatorName.takeUnless { it == "—" } ?: creatorProfileFallback,
                    )
                },
                modifier =
                Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_details_creator_profile"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(R.string.world_world_action_creator_profile))
            }
        }
    }
}
