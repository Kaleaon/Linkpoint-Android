package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.core.scene.ObjectMediaPlayback
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveDialogArchetype
import app.linkpoint.viewer.ui.components.LocalAdaptiveDialogSpec
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.MovableTwoPaneContainer
import app.linkpoint.viewer.ui.components.ThemedAdaptiveKeyValueRow
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun rememberLinksetInspectorParts(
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

@Composable
fun ObjectDetailsSummary(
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
            genericLabel = stringResource(FeatureWorldToolsR.string.world_object_kind_object),
            treeLabel = stringResource(FeatureWorldToolsR.string.world_object_kind_tree),
            grassLabel = stringResource(FeatureWorldToolsR.string.world_object_kind_grass),
            meshLabel = stringResource(FeatureWorldToolsR.string.world_object_kind_mesh),
            sculptLabel = stringResource(FeatureWorldToolsR.string.world_object_kind_sculpt),
            primLabel = stringResource(FeatureWorldToolsR.string.world_object_kind_prim),
        )
    val traitChildOf = stringResource(FeatureWorldToolsR.string.world_object_trait_child_of, obj.parentId)
    val traitRoot = stringResource(FeatureWorldToolsR.string.world_object_trait_root)
    val traitParticles = stringResource(FeatureWorldToolsR.string.world_object_trait_particles)
    val traitLight = stringResource(FeatureWorldToolsR.string.world_object_trait_light)
    val traitAnimesh = stringResource(FeatureWorldToolsR.string.world_object_trait_animesh)
    val traitSharedMedia = stringResource(FeatureWorldToolsR.string.world_object_trait_shared_media)
    val traitForSale =
        if (props?.isForSale == true) {
            stringResource(
                FeatureWorldToolsR.string.world_object_trait_for_sale,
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
            DetailRow(stringResource(FeatureWorldToolsR.string.world_shared_media_detail_face), stringResource(FeatureWorldToolsR.string.world_shared_media_face_chip, resolvedMedia.faceIndex))
            DetailRow(stringResource(FeatureWorldToolsR.string.world_shared_media_url_label), currentMediaUrl.ifBlank { "—" })
            DetailRow(stringResource(FeatureWorldToolsR.string.world_shared_media_detail_home_url), resolvedMedia.entry.homeUrl.ifBlank { "—" })
            DetailRow(stringResource(FeatureWorldToolsR.string.world_shared_media_detail_state), stringResource(SharedMediaLogic.playbackStateLabelRes(mediaImpl?.state)))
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
                text = stringResource(FeatureWorldToolsR.string.world_world_action_uuid, targetId?.toString() ?: "—"),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
            )
        }
    }
}

@Composable
fun DetailRow(
    label: String,
    value: String,
) {
    val cs = MaterialTheme.colorScheme
    ThemedAdaptiveKeyValueRow(
        horizontalArrangement = Arrangement.SpaceBetween,
        label = { labelModifier ->
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
                modifier = labelModifier,
            )
        },
        value = { valueModifier ->
            Text(
                text = value,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurface,
                modifier = valueModifier,
            )
        },
    )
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
    val commerceRlva = rememberWorldCommerceRlvaUiState(session, rlvaEnabled, rlvaRestrictions)
    val liveObj = targetId?.let { session.scene.findByFullId(it) } ?: obj
    val canSitTarget = !hit.isAvatar && session.scene.canSitOn(obj) && session.scene.canSitOn(liveObj)
    val dialogMediaFace = SharedMediaLogic.resolveMediaFace(liveObj, hit.faceIndex)
    val dialogMediaImpl =
        if (targetId != null && dialogMediaFace != null) {
            session.mediaImplFor(targetId, dialogMediaFace.faceIndex)
        } else {
            null
        }
    val buyRootHit = resolveLinksetRootHit(session.scene, hit, liveObj)
    val buyRootTargetId = buyRootHit.fullId ?: buyRootHit.obj.fullId
    val linksetMembers = remember(obj.localId, liveObj, hit.isAvatar) {
        if (hit.isAvatar || liveObj.isAvatar) {
            emptyList()
        } else {
            session.scene.linksetMembers(liveObj)
        }
    }
    val inspectedObjectIds = remember(targetId, obj.fullId, buyRootTargetId, linksetMembers) {
        buildSet {
            addAll(collectInspectedObjectIds(targetId = targetId, linksetMembers = linksetMembers))
            obj.fullId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
            buyRootTargetId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
        }
    }
    val propsMap by rememberScopedMapState(session.objectProperties, inspectedObjectIds)
    val props = (targetId?.let { propsMap[it] }) ?: session.objectPropertiesFor(obj.localId, targetId)
    val buyTarget = resolveEffectiveBuyTarget(
        tappedHit = hit,
        rootHit = buyRootHit,
        tappedProps = props,
        propsMap = propsMap,
        session = session,
    )
    val buyHit = buyTarget.hit
    val buyProps = buyTarget.props
    val ownerId = props?.ownerId ?: obj.ownerId
    val creatorId = props?.creatorId
    val inspectedNameIds = remember(inspectedObjectIds, ownerId, creatorId, buyProps, linksetMembers, propsMap) {
        buildSet {
            addAll(
                collectInspectedNameIds(
                    inspectedObjectIds = inspectedObjectIds,
                    ownerId = ownerId,
                    creatorId = creatorId,
                    linksetMembers = linksetMembers,
                    propsMap = propsMap,
                    propsLookup = { localId, fullId -> session.objectPropertiesFor(localId, fullId) },
                ),
            )
            buyProps?.ownerId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
            buyProps?.creatorId?.takeUnless { it == Messages.NULL_UUID }?.let(::add)
        }
    }
    val inspectedGroupIds = remember(props?.groupId, linksetMembers, propsMap) {
        collectInspectedGroupIds(
            groupId = props?.groupId,
            linksetMembers = linksetMembers,
            propsMap = propsMap,
            propsLookup = { localId, fullId -> session.objectPropertiesFor(localId, fullId) },
        )
    }
    val knownNames by rememberScopedMapState(session.knownNames, inspectedNameIds)
    val knownGroupNames by rememberScopedMapState(session.knownGroupNames, inspectedGroupIds)

    LaunchedEffect(obj.localId, targetId, buyRootHit.obj.localId, buyRootHit.fullId, isConnected) {
        if (!isConnected) return@LaunchedEffect
        val _ = runConnectedSessionAction(session) {
            session.requestObjectProperties(obj.localId, targetId)
            if (buyRootHit.obj.localId != obj.localId) {
                session.requestObjectProperties(buyRootHit.obj.localId, buyRootHit.fullId)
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
    val unnamedObjectLabel = stringResource(FeatureWorldToolsR.string.world_unnamed_object)
    val displayName = resolveObjectDisplayName(
        obj,
        props,
        knownNames,
        fallbackLabel = stringResource(FeatureWorldToolsR.string.world_unnamed_object),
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
    val disconnectedMsg = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable)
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
        archetype = AdaptiveDialogArchetype.CREATIVE_STUDIO,
        scrollableBody = false,
        enableReaderTypographyToggle = true,
        modifier = Modifier.testTag("world_object_details_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                variant = ThemedButtonVariant.TEXT,
            ) { Text(stringResource(FeatureWorldToolsR.string.world_build_studio_close)) }
        },
    ) {
        val density = LocalLinkpointLook.current.densityTokens
        val twoColumn = LocalAdaptiveDialogSpec.current.twoColumn
        val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        val summaryScrollState = rememberScrollState()
        val actionsScrollState = rememberScrollState()
        val singleColumnScrollState = rememberScrollState()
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
        MovableTwoPaneContainer(
            useTwoPane = twoColumn,
            layoutKey = Pair(twoColumn, isUnifiedScroll),
            twoPaneModifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false),
            stackedModifier = if (isUnifiedScroll) {
                Modifier.fillMaxWidth()
            } else {
                Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(singleColumnScrollState)
            },
            primaryTwoPaneModifier = {
                Modifier
                    .weight(1.35f)
                    .verticalScroll(summaryScrollState)
            },
            secondaryTwoPaneModifier = {
                Modifier
                    .weight(0.65f)
                    .verticalScroll(actionsScrollState)
            },
            horizontalArrangement = Arrangement.spacedBy(density.sectionSpacing),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            primaryContent = { paneModifier ->
                Column(
                    modifier = paneModifier.testTag("object_dialog_summary_pane"),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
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
                }
            },
            secondaryContent = { paneModifier ->
                Column(
                    modifier = paneModifier.testTag("object_dialog_actions_pane"),
                    verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        val detailsContext = LocalContext.current
                        val rlvaLockedState = stringResource(FeatureWorldToolsR.string.world_rlva_locked_state)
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
                                    feedback = detailsContext.getString(FeatureWorldToolsR.string.world_action_status_touched_object, displayName)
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
                                    ?: stringResource(FeatureWorldToolsR.string.world_area_search_action_touch),
                            )
                        }

                        val dialogStandBlockedMsg = stringResource(FeatureWorldToolsR.string.world_action_stand_blocked_rlva)
                        if (isSeated) {
                            ThemedButton(
                                enabled = !unsitBlockedByRlva,
                                onClick = {
                                    var ok = false
                                    if (runConnectedSessionAction(session, disconnectedMsg, { feedback = it }) {
                                            ok = session.standUp()
                                        }
                                    ) {
                                        feedback = if (ok) dialogContext.getString(FeatureWorldToolsR.string.world_action_standing_up) else dialogStandBlockedMsg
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
                            ) { Text(stringResource(FeatureWorldToolsR.string.world_world_action_stand)) }
                        }
                        if (targetId != null && canSitTarget) {
                            ThemedButton(
                                enabled = !sitBlockedByRlva,
                                onClick = {
                                    if (sitBlockedByRlva) {
                                        feedback = when {
                                            sitTooFarByRlva -> dialogSitBlockedMaxMsg
                                            sitBlockedByUnsitRlva -> dialogStandBlockedMsg
                                            else -> dialogContext.getString(FeatureWorldToolsR.string.world_action_sit_blocked_rlva)
                                        }
                                    } else {
                                        var ok = false
                                        if (runConnectedSessionAction(session, disconnectedMsg, { feedback = it }) {
                                                val sitOffset = WorldPicker.localSitOffset(hit, session.scene)
                                                ok = session.sitOn(targetId, sitOffset)
                                            }
                                        ) {
                                            feedback = if (ok) dialogContext.getString(FeatureWorldToolsR.string.world_action_sitting_on, displayName) else dialogContext.getString(FeatureWorldToolsR.string.world_action_sit_blocked_rlva)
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
                            ) { Text(props?.sitName?.takeIf { it.isNotBlank() } ?: stringResource(FeatureWorldToolsR.string.world_world_sit)) }
                        }

                        if (buyProps != null) {
                            ThemedButton(
                                enabled = commerceRlva.canBuy,
                                onClick = { if (commerceRlva.canBuy) showBuySheet = true },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .semantics {
                                        if (commerceRlva.buyBlockedByRlva) {
                                            stateDescription = commerceRlva.buyBlockedMessage ?: rlvaLockedState
                                        }
                                    }
                                    .testTag("object_dialog_buy"),
                                variant = ThemedButtonVariant.OUTLINED,
                                // ui-audio-quiet: opens buy sheet which emits DRAWER_OPEN
                                playInteractionSound = false,
                            ) { Text(stringResource(FeatureWorldToolsR.string.world_action_buy_linden, buyProps.salePrice)) }
                            FeatureWorldToolsHostBridge.modals.WorldActionPinWishlistDialogButton(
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
                                enabled = commerceRlva.canPay,
                                onClick = {
                                    if (commerceRlva.canPay) {
                                        host.openPaymentModal(
                                            PaymentTarget.InWorldObject(
                                                id = targetId,
                                                name = displayName,
                                                localId = obj.localId,
                                                ownerId = ownerId?.takeIf { it != UUID(0, 0) } ?: obj.ownerId,
                                            ),
                                        )
                                    }
                                },
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .semantics {
                                        if (commerceRlva.payBlockedByRlva) {
                                            stateDescription = commerceRlva.payBlockedMessage ?: rlvaLockedState
                                        }
                                    }
                                    .testTag("object_dialog_pay"),
                                variant = ThemedButtonVariant.OUTLINED,
                            ) { Text(stringResource(UiComponentsR.string.social_people_pay_l)) }
                        }

                        ThemedButton(
                            onClick = {
                                host.setActiveBeacon(WorldBeacon(displayName, hit.worldPoint, obj.localId))
                                feedback = detailsContext.getString(FeatureWorldToolsR.string.world_action_status_beacon_set)
                            },
                            modifier = Modifier.defaultMinSize(minHeight = 48.dp).testTag("object_dialog_beacon"),
                            variant = ThemedButtonVariant.OUTLINED,
                        ) { Text(stringResource(FeatureWorldToolsR.string.world_world_action_beacon)) }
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
            },
        )
    }

    if (showBuySheet && buyProps != null && commerceRlva.canBuy) {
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
fun WorldDetailsProfileButtons(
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
            val ownerProfileFallback = stringResource(FeatureWorldToolsR.string.world_action_owner_fallback)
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
                Text(stringResource(FeatureWorldToolsR.string.world_world_action_owner_profile))
            }
        }
        if (validCreatorId != null && validCreatorId != validOwnerId) {
            val creatorProfileFallback = stringResource(FeatureWorldToolsR.string.world_action_creator_fallback)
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
                Text(stringResource(FeatureWorldToolsR.string.world_world_action_creator_profile))
            }
        }
    }
}
