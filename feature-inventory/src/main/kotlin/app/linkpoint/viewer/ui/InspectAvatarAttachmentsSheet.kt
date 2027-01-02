package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AttachmentPoints
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AttachmentComplexity
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarComplexitySeverity
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.util.LocaleCollation
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.StateBlockKind
import app.linkpoint.viewer.ui.components.StateBlockSurface
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedAudioClickable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

/** Target avatar opened in [InspectAvatarAttachmentsSheet]. */
data class InspectAvatarAttachmentsTarget(
    val avatarId: UUID,
    val avatarLocalId: Long,
    val fallbackDisplayName: String,
)

/** Sort modes for [InspectAvatarAttachmentsSheet]. */
enum class InspectAttachmentSortMode {
    COMPLEXITY,
    NAME,
    ATTACH_POINT,
}

/** Resolved display model for one worn attachment on another avatar. */
data class InspectedAttachmentItem(
    val localId: Long,
    val fullId: UUID?,
    val attachmentPoint: Int,
    val attachmentPointLabel: String,
    val score: Int,
    val triangleEstimate: Int,
    val isMesh: Boolean,
    val displayName: String,
    val description: String,
    val creatorId: UUID?,
    val ownerId: UUID?,
    val creatorName: String?,
    val ownerName: String?,
    val propertiesLoaded: Boolean,
    val isDerendered: Boolean,
)

const val INSPECT_ATTACHMENTS_PROPS_BATCH_SIZE = 6
const val INSPECT_ATTACHMENTS_PROPS_BATCH_DELAY_MS = 120L

private fun UUID?.takeNonZero(): UUID? = this?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }

private fun <V> scopeMapToKeys(source: Map<UUID, V>, keys: Set<UUID>): Map<UUID, V> {
    if (keys.isEmpty() || source.isEmpty()) return emptyMap()
    val result = LinkedHashMap<UUID, V>(keys.size.coerceAtMost(source.size))
    for (key in keys) {
        val value = source[key]
        if (value != null) {
            result[key] = value
        }
    }
    return result
}

/**
 * Discovers the deduplicated list of non-HUD worn attachment roots for [avatarLocalId] by
 * merging [AvatarComplexityReport.attachments] with [SceneStore.bodyAttachmentsOf] and grouping
 * nested linkset child prims by [SceneStore.attachmentRoot].
 */
fun resolveInspectedAttachmentRoots(
    avatarLocalId: Long,
    report: AvatarComplexityReport?,
    scene: SceneStore,
): List<AttachmentComplexity> {
    val byRootLocalId = LinkedHashMap<Long, AttachmentComplexity>()

    if (report != null) {
        for (entry in report.attachments) {
            if (AttachmentPoints.isHud(entry.attachmentPoint)) continue
            val sceneObj = scene.get(entry.localId)
            val rootObj = sceneObj?.let { scene.attachmentRoot(it) } ?: sceneObj
            val rootLocalId = rootObj?.localId ?: entry.localId
            val point = rootObj?.attachmentPoint?.takeIf { it > 0 } ?: entry.attachmentPoint
            if (AttachmentPoints.isHud(point)) continue
            byRootLocalId[rootLocalId] = entry.copy(
                localId = rootLocalId,
                fullId = rootObj?.fullId ?: entry.fullId,
                attachmentPoint = point,
            )
        }
    }

    if (avatarLocalId > 0L) {
        val sceneChildrenByRoot = LinkedHashMap<Long, MutableList<SimObject>>()
        for (obj in scene.bodyAttachmentsOf(avatarLocalId)) {
            if (obj.isAvatar) continue
            val root = scene.attachmentRoot(obj) ?: continue
            if (root.parentId != avatarLocalId) continue
            if (AttachmentPoints.isHud(root.attachmentPoint)) continue
            val _ = sceneChildrenByRoot.getOrPut(root.localId) { ArrayList() }.add(obj)
        }
        for ((rootLocalId, parts) in sceneChildrenByRoot) {
            if (rootLocalId in byRootLocalId) continue
            val root = scene.get(rootLocalId) ?: parts.first()
            var score = 0
            var tris = 0
            var isMesh = false
            for (part in parts) {
                val partTris = AvatarComplexity.defaultTriangleEstimate(part).coerceAtLeast(12)
                val partMesh = part.sculpt?.kind == SculptKind.MESH
                tris += partTris
                score += if (partMesh) (partTris * 2.5f).toInt() + 150 else (partTris * 1.4f).toInt() + 80
                if (partMesh) isMesh = true
            }
            byRootLocalId[rootLocalId] = AttachmentComplexity(
                localId = root.localId,
                fullId = root.fullId,
                attachItemId = root.attachItemId,
                displayName = null,
                attachmentPoint = root.attachmentPoint,
                score = score,
                triangleEstimate = tris,
                isMesh = isMesh,
            )
        }
    }

    return byRootLocalId.values.toList()
}

/**
 * Hydrates structurally resolved attachment [roots] with object properties, resident/object
 * display names, RLVa masking, and blacklist status.
 */
fun hydrateInspectedAttachments(
    roots: List<AttachmentComplexity>,
    scene: SceneStore,
    propsMap: Map<UUID, ObjectInspectInfo>,
    propsLookup: (Long, UUID?) -> ObjectInspectInfo?,
    knownNames: Map<UUID, String>,
    blacklistedIds: Set<UUID>,
    hideNames: Boolean,
    fallbackUnnamedLabel: String,
    hiddenResidentLabel: String,
    pointLabelResolver: (Int) -> String = { pt -> attachmentPointLabel(context = null, pointId = pt) },
): List<InspectedAttachmentItem> = roots.map { entry ->
    val sceneObj = scene.get(entry.localId)
    val fullId = (entry.fullId ?: sceneObj?.fullId).takeNonZero()
    val props = fullId?.let { propsMap[it] } ?: propsLookup(entry.localId, fullId)
    val creatorId = props?.creatorId.takeNonZero()
    val ownerId = (props?.ownerId ?: sceneObj?.ownerId).takeNonZero()
    val creatorName = when {
        creatorId == null -> null
        hideNames -> hiddenResidentLabel
        else -> knownNames[creatorId]?.takeIf { it.isNotBlank() }
    }
    val ownerName = when {
        ownerId == null -> null
        hideNames -> hiddenResidentLabel
        else -> knownNames[ownerId]?.takeIf { it.isNotBlank() }
    }
    val pointLabel = if (entry.attachmentPoint > 0) {
        pointLabelResolver(entry.attachmentPoint)
    } else {
        "—"
    }
    val displayName = props?.name?.takeIf { it.isNotBlank() }
        ?: entry.displayName?.takeIf { it.isNotBlank() }
        ?: fullId?.let { knownNames[it] }?.takeIf { it.isNotBlank() }
        ?: fallbackUnnamedLabel

    InspectedAttachmentItem(
        localId = entry.localId,
        fullId = fullId,
        attachmentPoint = entry.attachmentPoint,
        attachmentPointLabel = pointLabel,
        score = entry.score,
        triangleEstimate = entry.triangleEstimate,
        isMesh = entry.isMesh,
        displayName = displayName,
        description = props?.description?.trim().orEmpty(),
        creatorId = creatorId,
        ownerId = ownerId,
        creatorName = creatorName,
        ownerName = ownerName,
        propertiesLoaded = props != null,
        isDerendered = fullId != null && fullId in blacklistedIds,
    )
}

/**
 * Builds the deduplicated list of non-HUD worn attachments for [avatarLocalId] from
 * [AvatarComplexityReport.attachments] and supplements/falls back via [SceneStore.bodyAttachmentsOf].
 */
fun resolveInspectedAttachments(
    avatarLocalId: Long,
    report: AvatarComplexityReport?,
    scene: SceneStore,
    propsMap: Map<UUID, ObjectInspectInfo>,
    propsLookup: (Long, UUID?) -> ObjectInspectInfo?,
    knownNames: Map<UUID, String>,
    blacklistedIds: Set<UUID>,
    hideNames: Boolean,
    fallbackUnnamedLabel: String,
    hiddenResidentLabel: String,
    pointLabelResolver: (Int) -> String = { pt -> attachmentPointLabel(context = null, pointId = pt) },
): List<InspectedAttachmentItem> {
    val roots = resolveInspectedAttachmentRoots(
        avatarLocalId = avatarLocalId,
        report = report,
        scene = scene,
    )
    return hydrateInspectedAttachments(
        roots = roots,
        scene = scene,
        propsMap = propsMap,
        propsLookup = propsLookup,
        knownNames = knownNames,
        blacklistedIds = blacklistedIds,
        hideNames = hideNames,
        fallbackUnnamedLabel = fallbackUnnamedLabel,
        hiddenResidentLabel = hiddenResidentLabel,
        pointLabelResolver = pointLabelResolver,
    )
}

/** Filters and sorts [items] according to [query] and [sortMode]. */
fun filterAndSortInspectedAttachments(
    items: List<InspectedAttachmentItem>,
    query: String,
    sortMode: InspectAttachmentSortMode,
): List<InspectedAttachmentItem> {
    val trimmedQuery = query.trim()
    val filtered = if (trimmedQuery.isEmpty()) {
        items
    } else {
        items.filter { item ->
            item.displayName.contains(trimmedQuery, ignoreCase = true) ||
                item.attachmentPointLabel.contains(trimmedQuery, ignoreCase = true) ||
                item.description.contains(trimmedQuery, ignoreCase = true) ||
                (item.creatorName?.contains(trimmedQuery, ignoreCase = true) == true) ||
                (item.ownerName?.contains(trimmedQuery, ignoreCase = true) == true)
        }
    }
    val collator = LocaleCollation.stringComparator()
    return when (sortMode) {
        InspectAttachmentSortMode.COMPLEXITY -> filtered.sortedWith(
            compareByDescending<InspectedAttachmentItem> { it.score }
                .thenByDescending { it.triangleEstimate }
                .thenBy(collator) { it.displayName }
                .thenBy { it.localId },
        )

        InspectAttachmentSortMode.NAME -> filtered.sortedWith(
            compareBy<InspectedAttachmentItem, String>(collator) { it.displayName }
                .thenByDescending { it.score }
                .thenBy { it.localId },
        )

        InspectAttachmentSortMode.ATTACH_POINT -> filtered.sortedWith(
            compareBy<InspectedAttachmentItem, String>(collator) { it.attachmentPointLabel }
                .thenByDescending { it.score }
                .thenBy(collator) { it.displayName }
                .thenBy { it.localId },
        )
    }
}

/**
 * Selects visible attachment items that still need an `ObjectSelect` / properties fetch,
 * skipping any local IDs already requested or already cached.
 */
fun selectPendingObjectPropertyRequests(
    visibleLocalIds: List<Long>,
    itemsByLocalId: Map<Long, InspectedAttachmentItem>,
    alreadyRequestedLocalIds: Set<Long>,
): List<InspectedAttachmentItem> {
    if (visibleLocalIds.isEmpty()) return emptyList()
    val pending = ArrayList<InspectedAttachmentItem>()
    for (localId in visibleLocalIds) {
        if (localId <= 0L || localId in alreadyRequestedLocalIds) continue
        val item = itemsByLocalId[localId] ?: continue
        if (item.propertiesLoaded) continue
        pending += item
    }
    return pending
}

/**
 * Material 3 modal bottom sheet for inspecting worn body attachments on another nearby avatar.
 * Lazily fetches simulator `ObjectProperties` and agent names only for visible rows.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InspectAvatarAttachmentsSheet(
    host: ViewerHost,
    target: InspectAvatarAttachmentsTarget,
    avatarComplexity: AvatarComplexityReport?,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onResolveAttachmentRoots: (() -> Unit)? = null,
    onMetadataFetchEffectStart: (() -> Unit)? = null,
) {
    val session = host.session
    val sessionState by session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val maxAvatarComplexity by host.maxAvatarComplexity.collectAsStateWithLifecycle()
    val assetBlacklist by host.assetBlacklist.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val hideNames = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !session.rlva.canShowNames()
    }

    val context = LocalContext.current
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val unnamedLabel = stringResource(ViewerResourceBridge.stringResByName("world_unnamed_object"))
    val hiddenResidentLabel = stringResource(ViewerResourceBridge.stringResByName("world_nearby_resident"))

    val baseAttachments = remember(target.avatarLocalId, avatarComplexity, session.scene) {
        onResolveAttachmentRoots?.invoke()
        resolveInspectedAttachmentRoots(
            avatarLocalId = target.avatarLocalId,
            report = avatarComplexity,
            scene = session.scene,
        )
    }

    val relevantObjectIds = remember(baseAttachments, session.scene) {
        buildSet {
            for (entry in baseAttachments) {
                val fullId = (entry.fullId ?: session.scene.get(entry.localId)?.fullId).takeNonZero()
                if (fullId != null) this += fullId
            }
        }
    }
    val scopedPropsFlow = remember(session, relevantObjectIds) {
        session.objectProperties
            .map { allProps -> scopeMapToKeys(allProps, relevantObjectIds) }
            .distinctUntilChanged()
    }
    val initialScopedProps = remember(session, relevantObjectIds) {
        scopeMapToKeys(session.objectProperties.value, relevantObjectIds)
    }
    val propsMap by scopedPropsFlow.collectAsStateWithLifecycle(initialValue = initialScopedProps)

    val relevantNameIds = remember(target.avatarId, baseAttachments, propsMap, session.scene) {
        buildSet {
            target.avatarId.takeNonZero()?.let { this += it }
            for (entry in baseAttachments) {
                val sceneObj = session.scene.get(entry.localId)
                val fullId = (entry.fullId ?: sceneObj?.fullId).takeNonZero()
                if (fullId != null) this += fullId
                val props = fullId?.let { propsMap[it] } ?: session.objectPropertiesFor(entry.localId, fullId)
                props?.creatorId.takeNonZero()?.let { this += it }
                (props?.ownerId ?: sceneObj?.ownerId).takeNonZero()?.let { this += it }
            }
        }
    }
    val scopedNamesFlow = remember(session, relevantNameIds) {
        session.knownNames
            .map { allNames -> scopeMapToKeys(allNames, relevantNameIds) }
            .distinctUntilChanged()
    }
    val initialScopedNames = remember(session, relevantNameIds) {
        scopeMapToKeys(session.knownNames.value, relevantNameIds)
    }
    val knownNames by scopedNamesFlow.collectAsStateWithLifecycle(initialValue = initialScopedNames)

    val avatarDisplayName = remember(hideNames, target.avatarId, target.fallbackDisplayName, knownNames, hiddenResidentLabel) {
        if (hideNames) {
            hiddenResidentLabel
        } else {
            knownNames[target.avatarId]?.takeIf { it.isNotBlank() }
                ?: target.fallbackDisplayName.takeIf { it.isNotBlank() }
                ?: hiddenResidentLabel
        }
    }

    val allItems = remember(
        baseAttachments,
        session.scene,
        propsMap,
        knownNames,
        assetBlacklist.objectAndAvatarIds,
        hideNames,
        unnamedLabel,
        hiddenResidentLabel,
        activeLocaleTags,
    ) {
        hydrateInspectedAttachments(
            roots = baseAttachments,
            scene = session.scene,
            propsMap = propsMap,
            propsLookup = { localId, fullId -> session.objectPropertiesFor(localId, fullId) },
            knownNames = knownNames,
            blacklistedIds = assetBlacklist.objectAndAvatarIds,
            hideNames = hideNames,
            fallbackUnnamedLabel = unnamedLabel,
            hiddenResidentLabel = hiddenResidentLabel,
            pointLabelResolver = { pt -> attachmentPointLabelUiText(pt).asString(context) },
        )
    }

    var searchQuery by remember(target.avatarId) { mutableStateOf("") }
    var sortMode by remember(target.avatarId) { mutableStateOf(InspectAttachmentSortMode.COMPLEXITY) }
    var expandedLocalId by remember(target.avatarId) { mutableStateOf<Long?>(null) }
    var pendingBlacklistItem by remember(target.avatarId) { mutableStateOf<InspectedAttachmentItem?>(null) }

    val displayedItems = remember(allItems, searchQuery, sortMode) {
        filterAndSortInspectedAttachments(allItems, searchQuery, sortMode)
    }

    // Expand the top item by default when first populated.
    val firstDisplayedLocalId = displayedItems.firstOrNull()?.localId
    LaunchedEffect(firstDisplayedLocalId) {
        if (expandedLocalId == null && displayedItems.isNotEmpty()) {
            expandedLocalId = displayedItems.first().localId
        }
    }

    val lazyListState = rememberLazyListState()
    val requestedLocalIds = remember(target.avatarId) { mutableSetOf<Long>() }
    val requestedAgentIds = remember(target.avatarId) { mutableSetOf<UUID>() }
    val itemsByLocalId = remember(displayedItems) { displayedItems.associateBy { it.localId } }

    LaunchedEffect(target.avatarId, isConnected, hideNames) {
        if (!isConnected || hideNames) return@LaunchedEffect
        if (target.avatarId !in knownNames && requestedAgentIds.add(target.avatarId)) {
            val _ = runConnectedSessionAction(session) {
                session.requestAgentName(target.avatarId)
            }
        }
    }

    // Lazily request ObjectProperties in throttled batches for visible rows only.
    LaunchedEffect(target.avatarId, isConnected, itemsByLocalId) {
        if (!isConnected) return@LaunchedEffect
        onMetadataFetchEffectStart?.invoke()
        snapshotFlow {
            lazyListState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? Long }
        }
            .distinctUntilChanged()
            .collect { visibleIds ->
                val pending = selectPendingObjectPropertyRequests(
                    visibleLocalIds = visibleIds,
                    itemsByLocalId = itemsByLocalId,
                    alreadyRequestedLocalIds = requestedLocalIds,
                )
                if (pending.isEmpty()) return@collect
                val batches = pending.chunked(INSPECT_ATTACHMENTS_PROPS_BATCH_SIZE)
                for ((batchIndex, batch) in batches.withIndex()) {
                    for (item in batch) {
                        val _ = requestedLocalIds.add(item.localId)
                        val _ = runConnectedSessionAction(session) {
                            session.requestObjectProperties(item.localId, item.fullId)
                        }
                    }
                    if (batchIndex < batches.lastIndex) {
                        delay(INSPECT_ATTACHMENTS_PROPS_BATCH_DELAY_MS)
                    }
                }
            }
    }

    // Lazily resolve creator and owner names for visible rows as properties arrive.
    LaunchedEffect(target.avatarId, isConnected, hideNames, itemsByLocalId, knownNames) {
        if (!isConnected || hideNames) return@LaunchedEffect
        onMetadataFetchEffectStart?.invoke()
        snapshotFlow {
            lazyListState.layoutInfo.visibleItemsInfo.mapNotNull { it.key as? Long }
        }
            .distinctUntilChanged()
            .collect { visibleIds ->
                for (localId in visibleIds) {
                    val item = itemsByLocalId[localId] ?: continue
                    val creatorId = item.creatorId
                    if (creatorId != null && creatorId !in knownNames && requestedAgentIds.add(creatorId)) {
                        val _ = runConnectedSessionAction(session) {
                            session.requestAgentName(creatorId)
                        }
                    }
                    val ownerId = item.ownerId
                    if (ownerId != null && ownerId !in knownNames && requestedAgentIds.add(ownerId)) {
                        val _ = runConnectedSessionAction(session) {
                            session.requestAgentName(ownerId)
                        }
                    }
                }
            }
    }

    val totalArc = avatarComplexity?.score ?: if (allItems.isEmpty()) {
        0
    } else {
        AvatarComplexity.BASE_SYSTEM_AVATAR_COST + allItems.sumOf { it.score }
    }
    val totalAttachmentCount = allItems.size
    val severity = remember(avatarComplexity, totalArc, maxAvatarComplexity) {
        when {
            avatarComplexity != null -> AvatarComplexity.classifySeverity(avatarComplexity, maxAvatarComplexity)
            maxAvatarComplexity > 0 && totalArc > maxAvatarComplexity -> AvatarComplexitySeverity.OVER_LIMIT
            else -> AvatarComplexitySeverity.LOW
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetTitle = stringResource(FeatureInventoryR.string.world_inspect_attachments_title)
    val isOwnAvatar = target.avatarId == host.session.selfId
    var localMeshAttachmentTargetId by rememberSaveable(target.avatarId) { mutableStateOf<Long?>(null) }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        paneTitleText = sheetTitle,
        sheetState = sheetState,
        accentColor = MaterialTheme.colorScheme.primary,
        scrollableBody = false,
        compactHeightScrollAdaptive = false,
        playTransitionSound = false,
        archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
        modifier = modifier.testTag("inspect_avatar_attachments_sheet"),
    ) {
        InspectAvatarAttachmentsSheetContent(
            avatarDisplayName = avatarDisplayName,
            totalArc = totalArc,
            totalAttachmentCount = totalAttachmentCount,
            severity = severity,
            isConnected = isConnected,
            searchQuery = searchQuery,
            onSearchQueryChange = { searchQuery = it },
            sortMode = sortMode,
            onSelectSortMode = { sortMode = it },
            items = displayedItems,
            hasAnyAttachments = allItems.isNotEmpty(),
            expandedLocalId = expandedLocalId,
            onToggleExpand = { localId ->
                expandedLocalId = if (expandedLocalId == localId) null else localId
            },
            onOpenProfile = { residentId, residentName ->
                host.openProfile(residentId, residentName)
                onDismiss()
            },
            onDerenderTemp = { item ->
                val fullId = item.fullId ?: return@InspectAvatarAttachmentsSheetContent
                val _ = host.derenderTemporary(fullId, item.displayName, AssetBlacklistType.OBJECT)
            },
            onRequestBlacklist = { item ->
                if (item.fullId != null) {
                    pendingBlacklistItem = item
                }
            },
            onOpenLocalMesh = if (isOwnAvatar) {
                { item -> localMeshAttachmentTargetId = item.localId }
            } else {
                null
            },
            onClose = onDismiss,
            lazyListState = lazyListState,
        )
    }

    localMeshAttachmentTargetId?.let { attachmentLocalId ->
        FeatureInventoryHostBridge.modals.LocalMeshManagerSheet(
            host = host,
            onDismiss = { localMeshAttachmentTargetId = null },
            initialTargetMode = LocalMeshTargetMode.WORN_ATTACHMENT,
            initialTargetLocalId = attachmentLocalId,
        )
    }

    pendingBlacklistItem?.let { item ->
        val fullId = item.fullId
        if (fullId != null) {
            ConfirmDestructiveDialog(
                title = stringResource(ViewerResourceBridge.stringResByName("world_confirm_derender_perm_title")),
                message = stringResource(ViewerResourceBridge.stringResByName("world_confirm_derender_perm_message"), item.displayName),
                confirmLabel = stringResource(ViewerResourceBridge.stringResByName("world_confirm_derender_perm_action")),
                onConfirm = {
                    pendingBlacklistItem = null
                    val _ = host.derenderPermanent(fullId, item.displayName, AssetBlacklistType.OBJECT)
                },
                onDismiss = { pendingBlacklistItem = null },
                confirmTestTag = "inspect_attachments_blacklist_confirm",
            )
        }
    }
}

@Composable
fun InspectAvatarAttachmentsSheetContent(
    avatarDisplayName: String,
    totalArc: Int,
    totalAttachmentCount: Int,
    severity: AvatarComplexitySeverity,
    isConnected: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    sortMode: InspectAttachmentSortMode,
    onSelectSortMode: (InspectAttachmentSortMode) -> Unit,
    items: List<InspectedAttachmentItem>,
    hasAnyAttachments: Boolean,
    expandedLocalId: Long?,
    onToggleExpand: (Long) -> Unit,
    onOpenProfile: (UUID, String) -> Unit,
    onDerenderTemp: (InspectedAttachmentItem) -> Unit,
    onRequestBlacklist: (InspectedAttachmentItem) -> Unit,
    onOpenLocalMesh: ((InspectedAttachmentItem) -> Unit)? = null,
    onClose: () -> Unit,
    lazyListState: androidx.compose.foundation.lazy.LazyListState = rememberLazyListState(),
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val density = look.densityTokens

    val severityColors = resolveAvatarComplexitySeverityColors(
        colorScheme = cs,
        lpColors = lp,
        severity = severity,
        containerSurface = cs.surfaceContainerLow,
        brutalist = look.chromeProfile == ChromeProfile.BRUTALIST,
        textFloor = look.textFloor,
        chromeFloor = look.chromeFloor,
    )
    val severityLabel = when (severity) {
        AvatarComplexitySeverity.OVER_LIMIT -> stringResource(ViewerResourceBridge.stringResByName("world_action_arc_triage_over_limit"))
        AvatarComplexitySeverity.JELLYDOLL -> stringResource(ViewerResourceBridge.stringResByName("world_action_arc_triage_jellydoll_active"))
        AvatarComplexitySeverity.NEAR_LIMIT -> stringResource(ViewerResourceBridge.stringResByName("world_action_arc_triage_near_limit"))
        AvatarComplexitySeverity.LOW -> null
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = density.sectionSpacing),
    ) {
        LazyColumn(
            state = lazyListState,
            contentPadding = PaddingValues(bottom = density.sectionSpacing),
            verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .testTag("inspect_attachments_list"),
        ) {
            // Header row: title + optional severity badge + 48dp Close button
            item(key = "header") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        ) {
                            Text(
                                text = stringResource(FeatureInventoryR.string.world_inspect_attachments_title),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (severityLabel != null) {
                                ThemedSurface(
                                    role = ThemedSurfaceRole.BADGE,
                                    shape = look.badgeShape,
                                    containerColor = severityColors.badgeContainerColor,
                                    borderColor = severityColors.badgeBorderColor,
                                    modifier = Modifier.testTag("inspect_attachments_severity_badge"),
                                ) {
                                    Row(
                                        modifier = Modifier.padding(
                                            horizontal = density.textButtonHorizontalPadding,
                                            vertical = 2.dp,
                                        ),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                                    ) {
                                        Icon(
                                            imageVector = LinkpointIcons.Status.Warning,
                                            contentDescription = null,
                                            tint = severityColors.badgeTextColor,
                                            modifier = Modifier.size(14.dp),
                                        )
                                        Text(
                                            text = severityLabel,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = severityColors.badgeTextColor,
                                        )
                                    }
                                }
                            }
                        }
                        Text(
                            text = pluralStringResource(
                                FeatureInventoryR.plurals.world_inspect_attachments_header_summary,
                                totalAttachmentCount,
                                avatarDisplayName,
                                formatArcInteger(totalArc),
                                totalAttachmentCount,
                            ),
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                            color = cs.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("inspect_attachments_header_summary"),
                        )
                    }
                    ThemedIconButton(
                        onClick = onClose,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("inspect_attachments_close"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Close,
                            contentDescription = stringResource(FeatureInventoryR.string.world_inspect_attachments_close_cd),
                            tint = cs.onSurfaceVariant,
                        )
                    }
                }
            }

            if (!isConnected) {
                item(key = "reconnecting_banner") {
                    SimulatorReconnectingBanner(testTag = "inspect_attachments_reconnecting_banner")
                }
            }

            // Search input
            item(key = "search") {
                ThemedSearchTextField(
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    singleLine = true,
                    accessibilityLabel = stringResource(FeatureInventoryR.string.world_inspect_attachments_search_placeholder),
                    placeholder = {
                        Text(
                            text = stringResource(FeatureInventoryR.string.world_inspect_attachments_search_placeholder),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = LinkpointIcons.Action.Search,
                            contentDescription = null,
                            tint = cs.onSurfaceVariant,
                        )
                    },
                    trailingIcon = if (searchQuery.isNotEmpty()) {
                        {
                            ThemedIconButton(
                                onClick = { onSearchQueryChange("") },
                                modifier = Modifier
                                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                    .testTag("inspect_attachments_clear_search"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Action.Close,
                                    contentDescription = stringResource(FeatureInventoryR.string.world_inspect_attachments_clear_search_cd),
                                    tint = cs.onSurfaceVariant,
                                )
                            }
                        }
                    } else {
                        null
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("inspect_attachments_search"),
                )
            }

            // Sort chips row (all >= 48dp minimum touch target)
            item(key = "sort_chips") {
                LinkpointHorizontalScrollStrip(
                    modifier = Modifier
                        .fillMaxWidth()
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    for ((mode, labelRes, tag) in listOf(
                        Triple(
                            InspectAttachmentSortMode.COMPLEXITY,
                            FeatureInventoryR.string.world_inspect_attachments_sort_complexity,
                            "inspect_attachments_sort_complexity",
                        ),
                        Triple(
                            InspectAttachmentSortMode.NAME,
                            FeatureInventoryR.string.world_inspect_attachments_sort_name,
                            "inspect_attachments_sort_name",
                        ),
                        Triple(
                            InspectAttachmentSortMode.ATTACH_POINT,
                            FeatureInventoryR.string.world_inspect_attachments_sort_attach_point,
                            "inspect_attachments_sort_attach_point",
                        ),
                    )) {
                        val selected = sortMode == mode
                        ThemedChip(
                            selected = selected,
                            onClick = { onSelectSortMode(mode) },
                            leadingIcon = if (selected) {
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
                            label = { Text(stringResource(labelRes)) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag(tag),
                        )
                    }
                }
            }

            item(key = "divider") {
                ThemedHorizontalDivider()
            }

            // Attachment cards or empty state
            if (items.isEmpty()) {
                item(key = "empty") {
                    val isFiltered = hasAnyAttachments && searchQuery.isNotBlank()
                    LinkpointStateBlock(
                        kind = StateBlockKind.EMPTY,
                        surface = StateBlockSurface.CARD,
                        icon = if (hasAnyAttachments) {
                            LinkpointIcons.Status.NoResults
                        } else {
                            LinkpointIcons.Avatar.Outfit
                        },
                        title = stringResource(
                            if (hasAnyAttachments) {
                                FeatureInventoryR.string.world_inspect_attachments_no_matches_title
                            } else {
                                FeatureInventoryR.string.world_inspect_attachments_empty_title
                            },
                        ),
                        message = stringResource(
                            if (hasAnyAttachments) {
                                FeatureInventoryR.string.world_inspect_attachments_no_matches
                            } else {
                                ViewerResourceBridge.stringResByName("world_avatar_health_complexity_empty")
                            },
                        ),
                        actionLabel = if (isFiltered) {
                            stringResource(FeatureInventoryR.string.world_inspect_attachments_clear_search_cd)
                        } else {
                            null
                        },
                        onAction = if (isFiltered) {
                            { onSearchQueryChange("") }
                        } else {
                            null
                        },
                        scrollable = false,
                        primaryActionTestTag = "inspect_attachments_empty_clear_search",
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("inspect_attachments_empty"),
                    )
                }
            } else {
                items(
                    items = items,
                    key = { it.localId },
                ) { item ->
                    val expanded = expandedLocalId == item.localId
                    InspectedAttachmentCard(
                        item = item,
                        expanded = expanded,
                        onToggleExpand = { onToggleExpand(item.localId) },
                        onOpenProfile = onOpenProfile,
                        onDerenderTemp = { onDerenderTemp(item) },
                        onRequestBlacklist = { onRequestBlacklist(item) },
                        onOpenLocalMesh = onOpenLocalMesh?.let { handler -> { handler(item) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun InspectedAttachmentCard(
    item: InspectedAttachmentItem,
    expanded: Boolean,
    onToggleExpand: () -> Unit,
    onOpenProfile: (UUID, String) -> Unit,
    onDerenderTemp: () -> Unit,
    onRequestBlacklist: () -> Unit,
    onOpenLocalMesh: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val loadingLabel = stringResource(FeatureInventoryR.string.world_inspect_attachments_loading)
    val creatorDisplay = when {
        item.creatorName != null -> item.creatorName
        !item.propertiesLoaded || item.creatorId != null -> loadingLabel
        else -> "—"
    }
    val ownerProfileName = item.ownerName ?: "—"
    val creatorProfileName = item.creatorName ?: "—"
    val metricsLine = stringResource(
        FeatureInventoryR.string.world_inspect_attachments_metrics,
        item.attachmentPointLabel,
        formatArcInteger(item.score),
        formatArcInteger(item.triangleEstimate),
    )

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.cardShape,
        containerColor = cs.surfaceContainer,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("inspect_attachment_card_${item.localId}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        if (expanded) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                            look = LocalLinkpointLook.current,
                            defaultHorizontal = density.cardPadding,
                        ),
                        vertical = density.cardPadding,
                    ),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .themedAudioClickable(
                            drawBorder = false,
                            role = Role.Button,
                            onClick = onToggleExpand,
                        ),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        Text(
                            text = item.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            color = contentCs.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (item.isMesh) {
                            ThemedSurface(
                                role = ThemedSurfaceRole.BADGE,
                                shape = look.badgeShape,
                                containerColor = contentCs.surfaceContainerHigh,
                                modifier = Modifier.testTag("inspect_attachment_mesh_badge_${item.localId}"),
                            ) {
                                Text(
                                    text = stringResource(FeatureInventoryR.string.world_inspect_attachments_mesh_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onSurfaceVariant,
                                    modifier = Modifier.padding(horizontal = density.textButtonHorizontalPadding, vertical = 2.dp),
                                )
                            }
                        }
                        if (item.isDerendered) {
                            ThemedSurface(
                                role = ThemedSurfaceRole.BADGE,
                                shape = look.badgeShape,
                                containerColor = contentCs.errorContainer,
                                borderColor = contentCs.error,
                                modifier = Modifier.testTag("inspect_attachment_hidden_badge_${item.localId}"),
                            ) {
                                Text(
                                    text = stringResource(FeatureInventoryR.string.world_inspect_attachments_hidden_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onErrorContainer,
                                    modifier = Modifier.padding(horizontal = density.textButtonHorizontalPadding, vertical = 2.dp),
                                )
                            }
                        }
                    }
                    Text(
                        text = metricsLine,
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.testTag("inspect_attachment_metrics_${item.localId}"),
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    Text(
                        text = stringResource(FeatureInventoryR.string.world_inspect_attachments_creator_label, creatorDisplay),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.testTag("inspect_attachment_creator_${item.localId}"),
                    )
                    val descriptionText = when {
                        item.description.isNotBlank() -> item.description
                        !item.propertiesLoaded -> loadingLabel
                        else -> null
                    }
                    if (descriptionText != null) {
                        Text(
                            text = descriptionText,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("inspect_attachment_description_${item.localId}"),
                        )
                    }
                }

                // Wrapping action buttons with 48dp minimum touch targets (full-width stacked below 360dp)
                val isUltraCompact = rememberIsUltraCompactWidth()
                val actionButtonModifier = if (isUltraCompact) {
                    Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                } else {
                    Modifier.defaultMinSize(minHeight = 48.dp)
                }
                ThemedFlowActionRow(
                    horizontalSpacing = density.listSpacing,
                    verticalSpacing = density.listSpacing,
                ) {
                    ThemedButton(
                        onClick = {
                            item.creatorId?.let { onOpenProfile(it, creatorProfileName) }
                        },
                        enabled = item.creatorId != null,
                        variant = ThemedButtonVariant.PRIMARY,
                        modifier = actionButtonModifier
                            .testTag("inspect_attachment_creator_profile_${item.localId}"),
                    ) {
                        Text(
                            text = stringResource(FeatureInventoryR.string.world_inspect_attachments_creator_profile),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedButton(
                        onClick = {
                            item.ownerId?.let { onOpenProfile(it, ownerProfileName) }
                        },
                        enabled = item.ownerId != null,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = actionButtonModifier
                            .testTag("inspect_attachment_owner_profile_${item.localId}"),
                    ) {
                        Text(
                            text = stringResource(FeatureInventoryR.string.world_inspect_attachments_owner_profile),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedButton(
                        onClick = onDerenderTemp,
                        enabled = item.fullId != null && !item.isDerendered,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = actionButtonModifier
                            .testTag("inspect_attachment_derender_temp_${item.localId}"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.VisibilityOff,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(
                            text = stringResource(FeatureInventoryR.string.world_inspect_attachments_derender_temp),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (onOpenLocalMesh != null) {
                        ThemedButton(
                            onClick = onOpenLocalMesh,
                            variant = ThemedButtonVariant.TONAL,
                            modifier = actionButtonModifier
                                .testTag("inspect_attachment_local_mesh_${item.localId}"),
                        ) {
                            Text(
                                text = stringResource(ViewerResourceBridge.stringResByName("world_local_mesh_open_action")),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    ThemedButton(
                        onClick = onRequestBlacklist,
                        enabled = item.fullId != null,
                        variant = ThemedButtonVariant.TEXT,
                        colors = ButtonDefaults.textButtonColors(contentColor = contentCs.error),
                        modifier = actionButtonModifier
                            .testTag("inspect_attachment_blacklist_${item.localId}"),
                    ) {
                        Text(
                            text = stringResource(FeatureInventoryR.string.world_inspect_attachments_blacklist),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        } else {
            // Compact card row
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = density.sectionSpacing, vertical = density.cardPadding),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .themedAudioClickable(
                            drawBorder = false,
                            role = Role.Button,
                            onClick = onToggleExpand,
                        ),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    ) {
                        Text(
                            text = item.displayName,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium,
                            color = contentCs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        if (item.isDerendered) {
                            ThemedSurface(
                                role = ThemedSurfaceRole.BADGE,
                                shape = look.badgeShape,
                                containerColor = contentCs.errorContainer,
                                borderColor = contentCs.error,
                            ) {
                                Text(
                                    text = stringResource(FeatureInventoryR.string.world_inspect_attachments_hidden_badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentCs.onErrorContainer,
                                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 1.dp),
                                )
                            }
                        }
                    }
                    Text(
                        text = stringResource(
                            FeatureInventoryR.string.world_inspect_attachments_compact_metrics,
                            item.attachmentPointLabel,
                            formatArcInteger(item.score),
                            formatArcInteger(item.triangleEstimate),
                            creatorDisplay,
                        ),
                        style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("inspect_attachment_compact_metrics_${item.localId}"),
                    )
                }
                ThemedIconButton(
                    onClick = onDerenderTemp,
                    enabled = item.fullId != null && !item.isDerendered,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("inspect_attachment_quick_derender_${item.localId}"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.VisibilityOff,
                        contentDescription = stringResource(FeatureInventoryR.string.world_inspect_attachments_derender_cd, item.displayName),
                        tint = if (item.isDerendered) contentCs.primary else contentCs.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
