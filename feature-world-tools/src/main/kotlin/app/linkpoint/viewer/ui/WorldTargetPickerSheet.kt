package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.scene.AreaSearchEngine
import app.linkpoint.core.scene.AreaSearchQuery
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldPicker
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.rlvaEnabled
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.COMPACT_CHROME_MIN_BODY_HEIGHT_DP
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveList
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveListSection
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.sqrt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

const val DEFAULT_TARGET_PICKER_RADIUS_METERS: Float = 64f
const val TARGET_PICKER_POLL_INTERVAL_MS: Long = AREA_SEARCH_FALLBACK_POLL_MS
private const val TARGET_PICKER_MAX_RESULTS: Int = 60

/** Category filter pills for [WorldTargetPickerSheet]. */
enum class TargetPickerFilter {
    ALL,
    AVATARS,
    OBJECTS,
}

/** Lightweight nearby entity row model rendered inside [WorldTargetPickerSheet]. */
data class TargetPickerEntry(
    val localId: Long,
    val fullId: UUID?,
    val displayName: String,
    val isAvatar: Boolean,
    val distanceMeters: Float,
    val worldPos: Vec3,
    val primCount: Int = 1,
    val isScripted: Boolean = false,
    val isFriend: Boolean = false,
    val clickAction: Int = ClickAction.TOUCH,
    val hasHoverText: Boolean = false,
)

/**
 * Pure-Kotlin nearby target query backed by [AreaSearchEngine.search].
 * Excludes worn attachments, HUD attachments, child prims, and the local avatar (`selfId`),
 * and returns results sorted by distance within [maxDistanceMeters].
 */
fun queryNearbyTargetPickerEntries(
    scene: SceneStore,
    referencePos: Vec3,
    filter: TargetPickerFilter,
    selfId: UUID?,
    friendIds: Set<UUID> = emptySet(),
    nameLookup: (UUID) -> String? = { null },
    inspectLookup: (Long, UUID?) -> ObjectInspectInfo? = { _, _ -> null },
    maxDistanceMeters: Float = DEFAULT_TARGET_PICKER_RADIUS_METERS,
    maxResults: Int = TARGET_PICKER_MAX_RESULTS,
    canShowNearby: Boolean = true,
    canShowHoverText: (UUID?) -> Boolean = { true },
): List<TargetPickerEntry> {
    val query = AreaSearchQuery(
        includeObjects = filter != TargetPickerFilter.AVATARS,
        includeAvatars = canShowNearby && filter != TargetPickerFilter.OBJECTS,
        maxDistanceMeters = maxDistanceMeters,
        excludeAttachments = true,
        sortByDistance = true,
    )
    val items = AreaSearchEngine.search(
        scene = scene,
        referencePos = referencePos,
        query = query,
        nameLookup = nameLookup,
        inspectLookup = inspectLookup,
        selfId = selfId,
        canShowHoverText = canShowHoverText,
    )
    return items
        .asSequence()
        .filterNot { item -> item.isAvatar && selfId != null && item.fullId == selfId }
        .take(maxResults)
        .map { item ->
            val liveObj = scene.get(item.localId)
            TargetPickerEntry(
                localId = item.localId,
                fullId = item.fullId,
                displayName = item.name,
                isAvatar = item.isAvatar,
                distanceMeters = item.distanceMeters,
                worldPos = item.worldPos,
                primCount = item.primCount,
                isScripted = item.isScripted,
                isFriend = item.isAvatar && item.fullId != null && item.fullId in friendIds,
                clickAction = liveObj?.clickAction ?: ClickAction.TOUCH,
                hasHoverText = !item.hoverText.isNullOrBlank(),
            )
        }
        .toList()
}

/**
 * Resolves a live [PickHit] for [entry] from [scene], returning `null` safely if the entity left
 * [SceneStore] between list render and tap.
 */
fun resolveLiveTargetPickHit(
    scene: SceneStore,
    entry: TargetPickerEntry,
    referencePos: Vec3,
): PickHit? {
    val liveObj = scene.get(entry.localId) ?: return null
    val livePos = scene.worldTransform(liveObj)?.first ?: entry.worldPos
    val dx = livePos.x - referencePos.x
    val dy = livePos.y - referencePos.y
    val dz = livePos.z - referencePos.z
    val distance = sqrt(dx * dx + dy * dy + dz * dz)
    return WorldPicker.defaultTouchHit(
        obj = liveObj,
        worldPos = livePos,
        distance = distance,
    )
}

/**
 * Intersects [friends] with [visibleAvatarIds] so unrelated friend list mutations do not change
 * the emitted [Set] or trigger recompositions.
 */
fun filterFriendIdsForVisibleAvatars(
    friends: List<Friend>,
    visibleAvatarIds: Set<UUID>,
): Set<UUID> {
    if (visibleAvatarIds.isEmpty() || friends.isEmpty()) return emptySet()
    val result = HashSet<UUID>(minOf(friends.size, visibleAvatarIds.size))
    for (friend in friends) {
        if (friend.id in visibleAvatarIds) {
            result.add(friend.id)
        }
    }
    return result
}

/**
 * Decorates up-to-60 base target picker entries with scoped metadata while preserving the exact
 * display name fallback order (`knownNames` -> `objectProperties` -> `objectPropertiesFor` ->
 * hover text -> `"Resident #$localId"` / `"Object #$localId"`) and `isFriend` flags.
 */
fun decorateTargetPickerEntries(
    baseEntries: List<TargetPickerEntry>,
    scopedKnownNames: Map<UUID, String>,
    scopedObjectProperties: Map<UUID, ObjectInspectInfo>,
    visibleFriendIds: Set<UUID>,
    fallbackNameLookup: (UUID) -> String? = { null },
    fallbackInspectLookup: (Long, UUID?) -> ObjectInspectInfo? = { _, _ -> null },
): List<TargetPickerEntry> {
    if (baseEntries.isEmpty()) return emptyList()
    return baseEntries.map { entry ->
        val fullId = entry.fullId
        val knownName = fullId?.let { id ->
            scopedKnownNames[id]?.takeIf { it.isNotBlank() }
                ?: fallbackNameLookup(id)?.takeIf { it.isNotBlank() }
        }
        val inspectInfo = if (!entry.isAvatar) {
            fullId?.let { scopedObjectProperties[it] }
                ?: fallbackInspectLookup(entry.localId, fullId)
        } else {
            null
        }
        val resolvedName = knownName
            ?: inspectInfo?.name?.takeIf { it.isNotBlank() }
            ?: entry.displayName
        val isFriend = entry.isAvatar && fullId != null && fullId in visibleFriendIds
        if (resolvedName == entry.displayName && isFriend == entry.isFriend) {
            entry
        } else {
            entry.copy(
                displayName = resolvedName,
                isFriend = isFriend,
            )
        }
    }
}

/**
 * In-world `Pick a target` modal sheet hosted inside `WorldModalToolSheetHost` so mobile and
 * tablet users can select nearby avatars and objects without leaving the 3D viewport.
 */
@Composable
fun WorldTargetPickerSheet(
    host: ViewerHost,
    onSelectTarget: (PickHit) -> Unit,
    onOpenAreaSearch: () -> Unit,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
    embeddedInSheet: Boolean = false,
) {
    val session = host.session
    val canShowNearby by host.canShowNearby.collectAsStateWithLifecycle()
    val privacyShield by host.privacyShieldState.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val structuralRevision by rememberCoalescedState(session.scene.structuralRevision, AREA_SEARCH_DEBOUNCE_MS)
    val refPos by rememberQuantizedAgentPosition(session.agentPosition)

    var selectedFilter by rememberSaveable { mutableStateOf(TargetPickerFilter.ALL) }
    val effectiveFilter = if (!canShowNearby && selectedFilter == TargetPickerFilter.AVATARS) {
        TargetPickerFilter.OBJECTS
    } else {
        selectedFilter
    }
    var observedSceneVersion by remember { mutableLongStateOf(session.scene.version) }
    var sceneVersionTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(session.scene) {
        while (true) {
            delay(TARGET_PICKER_POLL_INTERVAL_MS)
            val currentVersion = session.scene.version
            if (currentVersion != observedSceneVersion) {
                observedSceneVersion = currentVersion
                sceneVersionTick++
            }
        }
    }

    val baseEntries by produceState<List<TargetPickerEntry>>(
        initialValue = emptyList(),
        keys = arrayOf(
            effectiveFilter,
            canShowNearby,
            refPos,
            structuralRevision,
            sceneVersionTick,
            privacyShield.isActive,
            rlvaEnabled,
            rlvaRestrictions,
        ),
    ) {
        observedSceneVersion = session.scene.version
        value = withContext(Dispatchers.Default) {
            queryNearbyTargetPickerEntries(
                scene = session.scene,
                referencePos = refPos,
                filter = effectiveFilter,
                selfId = session.selfId,
                canShowNearby = canShowNearby,
                canShowHoverText = { fullId ->
                    !privacyShield.isActive && (!rlvaEnabled || session.rlva.canShowHoverTextForObject(fullId, isHud = false))
                },
            )
        }
    }

    val visibleFullIds = remember(baseEntries) {
        baseEntries.mapNotNullTo(HashSet()) { it.fullId }
    }
    val visibleAvatarIds = remember(baseEntries) {
        baseEntries.mapNotNullTo(HashSet()) { entry ->
            if (entry.isAvatar) entry.fullId else null
        }
    }
    val scopedKnownNames by rememberScopedMapState(session.knownNames, visibleFullIds)
    val scopedObjectProperties by rememberScopedMapState(session.objectProperties, visibleFullIds)
    val initialVisibleFriendIds = remember(session.friends, visibleAvatarIds) {
        filterFriendIdsForVisibleAvatars(session.friends.value, visibleAvatarIds)
    }
    val visibleFriendIdsFlow = remember(session.friends, visibleAvatarIds) {
        session.friends
            .map { friends -> filterFriendIdsForVisibleAvatars(friends, visibleAvatarIds) }
            .distinctUntilChanged()
    }
    val visibleFriendIds by visibleFriendIdsFlow.collectAsStateWithLifecycle(
        initialValue = initialVisibleFriendIds,
    )

    val entries = remember(session, baseEntries, scopedKnownNames, scopedObjectProperties, visibleFriendIds) {
        decorateTargetPickerEntries(
            baseEntries = baseEntries,
            scopedKnownNames = scopedKnownNames,
            scopedObjectProperties = scopedObjectProperties,
            visibleFriendIds = visibleFriendIds,
            fallbackNameLookup = { session.knownName(it) },
            fallbackInspectLookup = { localId, fullId -> session.objectPropertiesFor(localId, fullId) },
        )
    }

    WorldTargetPickerSheetContent(
        entries = entries,
        selectedFilter = effectiveFilter,
        onSelectFilter = { next ->
            if (canShowNearby || next != TargetPickerFilter.AVATARS) {
                selectedFilter = next
            }
        },
        onSelectEntry = { entry ->
            val liveHit = resolveLiveTargetPickHit(
                scene = session.scene,
                entry = entry,
                referencePos = refPos,
            )
            if (liveHit != null) {
                onSelectTarget(liveHit)
            }
        },
        onOpenAreaSearch = onOpenAreaSearch,
        onClose = onClose,
        embeddedInSheet = embeddedInSheet,
        canShowNearby = canShowNearby,
        modifier = modifier,
    )
}

@Composable
fun WorldTargetPickerSheetContent(
    entries: List<TargetPickerEntry>,
    selectedFilter: TargetPickerFilter,
    onSelectFilter: (TargetPickerFilter) -> Unit,
    onSelectEntry: (TargetPickerEntry) -> Unit,
    onOpenAreaSearch: () -> Unit,
    modifier: Modifier = Modifier,
    radiusMeters: Float = DEFAULT_TARGET_PICKER_RADIUS_METERS,
    onClose: (() -> Unit)? = null,
    embeddedInSheet: Boolean = false,
    canShowNearby: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val densityTokens = LocalLinkpointLook.current.densityTokens

    ThemedToolPanel(
        title = stringResource(FeatureWorldToolsR.string.world_target_picker_title),
        subtitle = stringResource(FeatureWorldToolsR.string.world_target_picker_subtitle),
        accentColor = cs.primary,
        onClose = onClose,
        closeTestTag = "world_target_picker_close_button",
        closeContentDescription = stringResource(FeatureWorldToolsR.string.world_target_picker_close_cd),
        compactMinBodyHeight = COMPACT_CHROME_MIN_BODY_HEIGHT_DP + 140.dp,
        embeddedInSheet = embeddedInSheet,
        footer = {
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                ThemedButton(
                    onClick = onOpenAreaSearch,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("world_target_picker_area_search_button"),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_target_picker_open_area_search),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        },
        modifier = modifier.testTag("world_target_picker_sheet"),
    ) {
        val effectiveSelectedFilter = if (!canShowNearby && selectedFilter == TargetPickerFilter.AVATARS) {
            TargetPickerFilter.ALL
        } else {
            selectedFilter
        }
        ThemedSegmentedSelector(
            options = listOf(
                ThemedSegmentedOption(
                    value = TargetPickerFilter.ALL,
                    label = stringResource(FeatureWorldToolsR.string.world_area_search_filter_all),
                    testTag = "world_target_picker_filter_all",
                ),
                ThemedSegmentedOption(
                    value = TargetPickerFilter.AVATARS,
                    label = stringResource(FeatureWorldToolsR.string.world_area_search_avatars),
                    enabled = canShowNearby,
                    testTag = "world_target_picker_filter_avatars",
                ),
                ThemedSegmentedOption(
                    value = TargetPickerFilter.OBJECTS,
                    label = stringResource(FeatureWorldToolsR.string.world_area_search_objects),
                    testTag = "world_target_picker_filter_objects",
                ),
            ),
            selectedValue = effectiveSelectedFilter,
            onSelect = onSelectFilter,
            modifier = Modifier.fillMaxWidth(),
            minTouchTargetHeight = 48.dp,
            containerTestTag = "world_target_picker_filters",
            drawBottomHairline = false,
        )

        ThemedHorizontalDivider()

        if (entries.isEmpty()) {
            val formattedRadius = LocaleFormatters.formatMeters(radiusMeters)
            val emptyMessage = when (selectedFilter) {
                TargetPickerFilter.ALL -> stringResource(FeatureWorldToolsR.string.world_target_picker_empty_all, formattedRadius)
                TargetPickerFilter.AVATARS -> stringResource(FeatureWorldToolsR.string.world_target_picker_empty_avatars, formattedRadius)
                TargetPickerFilter.OBJECTS -> stringResource(FeatureWorldToolsR.string.world_target_picker_empty_objects, formattedRadius)
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = LocalLinkpointDensity.current.sectionSpacing, horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding)
                    .testTag("world_target_picker_empty"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(densityTokens.sectionSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Status.NoResults,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(28.dp),
                )
                Text(
                    text = emptyMessage,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                ThemedButton(
                    onClick = onOpenAreaSearch,
                    variant = ThemedButtonVariant.TONAL,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("world_target_picker_empty_area_search_button"),
                ) {
                    Text(text = stringResource(FeatureWorldToolsR.string.world_target_picker_open_area_search))
                }
            }
        } else {
            val unifiedScroll = LocalCompactChromeUnifiedScroll.current
            CompactChromeAdaptiveList(
                sections = listOf(
                    CompactChromeAdaptiveListSection(
                        id = "targets",
                        items = entries,
                        key = { it.localId },
                        itemContent = { index, entry ->
                            TargetPickerRow(
                                entry = entry,
                                highlighted = index == 0,
                                onClick = { onSelectEntry(entry) },
                            )
                        },
                    ),
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (unifiedScroll) {
                            Modifier
                        } else {
                            Modifier.adaptiveSheetListHeight(
                                columnScope = this,
                                phoneMaxHeight = 360.dp,
                                useWeightOnBottomSheet = true,
                            )
                        },
                    )
                    .testTag("world_target_picker_list"),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
            )
        }
    }
}

@Composable
private fun TargetPickerRow(
    entry: TargetPickerEntry,
    highlighted: Boolean,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val metadata = formatTargetPickerMetadata(entry)
    val rowIcon = resolveTargetPickerIcon(entry)
    val rowContentDescription = "${entry.displayName}, $metadata"

    val containerColor = if (highlighted) cs.primaryContainer else Color.Transparent
    val contentColor = if (highlighted) cs.onPrimaryContainer else cs.onSurface
    val borderColor = if (highlighted) cs.primary else Color.Transparent

    ThemedClickableSurface(
        onClick = onClick,
        role = ThemedSurfaceRole.CARD,
        shape = look.cardShape,
        color = containerColor,
        contentColor = contentColor,
        borderColor = borderColor,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 56.dp)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = rowContentDescription
            }
            .testTag("world_target_picker_row_${entry.localId}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val resolvedContentColor = LocalContentColor.current
        val resolvedMetaColor = if (highlighted) resolvedContentColor else contentCs.onSurfaceVariant
        AdaptiveCompactEntityHeader(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
            horizontalSpacing = look.densityTokens.listSpacing,
            verticalSpacing = 4.dp,
            leading = {
                if (highlighted) {
                    Box(
                        modifier = Modifier
                            .width(3.dp)
                            .height(24.dp)
                            .background(contentCs.primary, MaterialTheme.shapes.extraSmall),
                    )
                }
                Icon(
                    imageVector = rowIcon,
                    contentDescription = null,
                    tint = resolvedMetaColor,
                    modifier = Modifier.size(20.dp),
                )
            },
            title = {
                Text(
                    text = entry.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (highlighted) FontWeight.SemiBold else FontWeight.Medium,
                    color = resolvedContentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("world_target_picker_title_${entry.localId}"),
                )
            },
            trailing = {
                Text(
                    text = metadata,
                    style = MaterialTheme.typography.bodySmall,
                    color = resolvedMetaColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.End,
                    modifier = Modifier.widthIn(max = 180.dp),
                )
            },
        )
    }
}

private fun resolveTargetPickerIcon(entry: TargetPickerEntry): ImageVector = when {
    entry.isAvatar -> LinkpointIcons.Avatar.Profile
    entry.hasHoverText -> LinkpointIcons.World.DestinationGuide
    else -> LinkpointIcons.Inventory.Object
}

@Composable
private fun formatTargetPickerMetadata(entry: TargetPickerEntry): String {
    val parts = buildList {
        add(
            stringResource(
                if (entry.isAvatar) {
                    FeatureWorldToolsR.string.world_target_picker_type_avatar
                } else {
                    FeatureWorldToolsR.string.world_target_picker_type_object
                },
            ),
        )
        add(LocaleFormatters.formatMeters(entry.distanceMeters))
        if (entry.isAvatar) {
            if (entry.isFriend) {
                add(stringResource(FeatureWorldToolsR.string.world_target_picker_meta_friend))
            }
        } else {
            if (entry.primCount > 1) {
                add(pluralStringResource(FeatureWorldToolsR.plurals.world_area_search_prim_count, entry.primCount, entry.primCount))
            } else if (entry.isScripted) {
                add(stringResource(FeatureWorldToolsR.string.world_target_picker_meta_scripted))
            }
            resolveInteractionHintLabel(entry)?.let { add(it) }
        }
    }
    return parts.joinToString(" · ")
}

@Composable
private fun resolveInteractionHintLabel(entry: TargetPickerEntry): String? = when (entry.clickAction) {
    ClickAction.SIT -> stringResource(FeatureWorldToolsR.string.world_build_studio_click_action_sit)

    ClickAction.BUY -> stringResource(FeatureWorldToolsR.string.world_build_studio_click_action_buy)

    ClickAction.PAY -> stringResource(FeatureWorldToolsR.string.world_build_studio_click_action_pay)

    ClickAction.OPEN -> stringResource(FeatureWorldToolsR.string.world_build_studio_click_action_open)

    ClickAction.PLAY -> stringResource(FeatureWorldToolsR.string.world_build_studio_click_action_play_media)

    ClickAction.OPEN_MEDIA -> stringResource(FeatureWorldToolsR.string.world_build_studio_click_action_open_media)

    ClickAction.ZOOM -> stringResource(FeatureWorldToolsR.string.world_build_studio_click_action_zoom)

    ClickAction.TOUCH -> if (entry.isScripted || entry.hasHoverText) {
        stringResource(FeatureWorldToolsR.string.world_build_studio_click_action_touch)
    } else {
        null
    }

    else -> null
}
