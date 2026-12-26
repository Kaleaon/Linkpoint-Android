package app.linkpoint.viewer.ui

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachMoney
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryPermissions
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.scene.ObjectCostData
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.LocalSnackbarHostState
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.audioClickable
import kotlinx.coroutines.launch
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

private const val FLAG_SCRIPTED_MASK = 0x00000004L
internal const val LINKSET_PARTS_PROPS_BATCH_SIZE = 6
internal const val LINKSET_PARTS_PROPS_BATCH_DELAY_MS = 120L
internal const val LINKSET_PARTS_INITIAL_VISIBLE_LIMIT = 25

/**
 * Lightweight UI model representing one prim in a multi-prim linkset inside the Object Inspector.
 */
internal data class LinksetPartInspectorItem(
    val linkIndex: Int,
    val localId: Long,
    val fullId: UUID?,
    val isRoot: Boolean,
    val name: String,
    val description: String,
    val creatorId: UUID?,
    val creatorName: String,
    val ownerId: UUID?,
    val ownerName: String,
    val creationDate: Long,
    val isScripted: Boolean,
    val propertiesLoaded: Boolean,
)

private fun UUID?.takeNonZeroUuid(): UUID? = this?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }

/**
 * Formats a Second Life object [rotation] quaternion as three 1-decimal Euler degree values
 * `(x°, y°, z°)`. Non-finite values and `-0.0` rounding artifacts are normalized to `0.0°`.
 */
internal fun formatObjectRotationDegrees(rotation: Quat): String {
    val allFinite = rotation.x.isFinite() &&
        rotation.y.isFinite() &&
        rotation.z.isFinite() &&
        rotation.w.isFinite()
    val euler = if (allFinite) rotation.toEulerDegrees() else Vec3.ZERO
    fun normalize(value: Float): Float = if (!value.isFinite() || abs(value) < 0.05f) 0f else value
    return LocaleFormatters.format(
        "(%1\$s°, %2\$s°, %3\$s°)",
        LocaleFormatters.formatDecimal(normalize(euler.x), decimals = 1),
        LocaleFormatters.formatDecimal(normalize(euler.y), decimals = 1),
        LocaleFormatters.formatDecimal(normalize(euler.z), decimals = 1),
    )
}

/**
 * Maps deterministic root-first [members] (from `SceneStore.linksetMembers`) into
 * [LinksetPartInspectorItem] rows enriched with cached `ObjectProperties` and resolved names.
 */
internal fun buildLinksetPartInspectorItems(
    members: List<SimObject>,
    propsMap: Map<UUID, ObjectPropertiesInfo>,
    propsLookup: (Long, UUID?) -> ObjectPropertiesInfo?,
    knownNames: Map<UUID, String>,
    knownGroupNames: Map<UUID, String> = emptyMap(),
    unnamedLabel: String,
): List<LinksetPartInspectorItem> = members.mapIndexed { index, member ->
    val fullId = member.fullId.takeNonZeroUuid()
    val partProps = fullId?.let { propsMap[it] } ?: propsLookup(member.localId, fullId)
    val name =
        partProps?.name?.takeIf { it.isNotBlank() }
            ?: fullId?.let { knownNames[it] }?.takeIf { it.isNotBlank() }
            ?: member.text?.takeIf { it.isNotBlank() }
            ?: unnamedLabel
    val description = partProps?.description?.takeIf { it.isNotBlank() } ?: ""
    val creatorId = partProps?.creatorId.takeNonZeroUuid()
    val creatorName = creatorId?.let { id -> knownNames[id]?.takeIf { it.isNotBlank() } } ?: "—"
    val ownerId = (partProps?.ownerId ?: member.ownerId).takeNonZeroUuid()
    val groupId = partProps?.groupId.takeNonZeroUuid()
    val ownerName =
        when {
            ownerId != null -> knownNames[ownerId]?.takeIf { it.isNotBlank() } ?: "—"
            groupId != null -> knownGroupNames[groupId]?.takeIf { it.isNotBlank() } ?: "—"
            else -> "—"
        }
    LinksetPartInspectorItem(
        linkIndex = index + 1,
        localId = member.localId,
        fullId = fullId,
        isRoot = index == 0,
        name = name,
        description = description,
        creatorId = creatorId,
        creatorName = creatorName,
        ownerId = ownerId,
        ownerName = ownerName,
        creationDate = partProps?.creationDate ?: 0L,
        isScripted = (member.updateFlags and FLAG_SCRIPTED_MASK) != 0L,
        propertiesLoaded = partProps != null,
    )
}

/**
 * Formats relative compass bearing (0° = N, 90° = E, 180° = S, 270° = W) into an 8-point cardinal.
 */
internal fun formatCompassCardinal(bearingDegrees: Float): String {
    val normalized = ((bearingDegrees % 360f) + 360f) % 360f
    val octant = ((normalized + 22.5f) / 45f).toInt() % 8
    return when (octant) {
        0 -> "N"
        1 -> "NE"
        2 -> "E"
        3 -> "SE"
        4 -> "S"
        5 -> "SW"
        6 -> "W"
        else -> "NW"
    }
}

/**
 * Formats a compact spatial summary combining compass bearing, altitude delta, and rounded world
 * coordinates so nearby object cards surface directional cues without losing exact `(x, y, z)`.
 */
internal fun formatAreaSearchSpatialSummary(
    bearingDegrees: Float,
    altitudeDeltaMeters: Float,
    worldPos: Vec3,
): String {
    val cardinal = formatCompassCardinal(bearingDegrees)
    val degRounded = (((bearingDegrees % 360f) + 360f) % 360f).roundToInt() % 360
    val dzRounded = altitudeDeltaMeters.roundToInt()
    val dzSign = if (dzRounded >= 0) "+" else ""
    val coords = formatAreaSearchCoordinates(worldPos)
    return "$cardinal $degRounded° · ΔZ ${dzSign}${dzRounded}m · $coords"
}

/**
 * Shared 4-card categorized object inspector used by [ObjectDetailsSummary] (in
 * [WorldActionSheet], [SharedMediaSheet], and [AreaSearchPanel] inline INSPECT).
 *
 * Renders `Ownership & Creation`, `Transform & Geometry`, `Permissions Matrix` (with color-coded
 * `MOD`, `COPY`, and `TRANS` badges), and `Script Engine & Runtime` in a responsive 2-column grid
 * on wide layouts (`>= 600.dp`) when [compactSingleColumn] is `false`, or in a compact
 * single-column stack on phones and modal sheets.
 */
@Composable
internal fun ObjectInspectorCategorizedGrid(
    hit: PickHit,
    props: ObjectPropertiesInfo?,
    ownerName: String,
    creatorName: String,
    groupName: String?,
    description: String,
    kind: String,
    traits: String,
    effectiveCostState: ResourceLoadState<ObjectCostData>?,
    showWeightsBreakdown: Boolean,
    onToggleWeightsBreakdown: () -> Unit,
    onRefreshCost: (() -> Unit)?,
    onEditPermissions: (() -> Unit)?,
    compactSingleColumn: Boolean,
    primCount: Int?,
    scriptCount: Int?,
    mediaDetailsContent: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
    onViewInAr: (() -> Unit)? = null,
    linksetParts: List<LinksetPartInspectorItem> = emptyList(),
    onOpenProfile: ((UUID, String) -> Unit)? = null,
    onRequestLinksetPartProperties: (suspend (List<LinksetPartInspectorItem>) -> Unit)? = null,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val cardGap = densityTokens.listSpacing
    val showLinksetPartsCard = !hit.isAvatar && linksetParts.size > 1

    val ownershipCard: @Composable (Modifier) -> Unit = { cardMod ->
        ObjectInspectorOwnershipCard(
            description = description,
            ownerName = ownerName,
            creatorName = creatorName,
            groupName = groupName,
            props = props,
            modifier = cardMod,
        )
    }

    val geometryCard: @Composable (Modifier) -> Unit = { cardMod ->
        ObjectInspectorGeometryCard(
            hit = hit,
            kind = kind,
            traits = traits,
            primCount = primCount,
            effectiveCostState = effectiveCostState,
            showWeightsBreakdown = showWeightsBreakdown,
            onToggleWeightsBreakdown = onToggleWeightsBreakdown,
            onRefreshCost = onRefreshCost,
            mediaDetailsContent = mediaDetailsContent,
            onViewInAr = onViewInAr,
            modifier = cardMod,
        )
    }

    val permissionsCard: @Composable (Modifier) -> Unit = { cardMod ->
        ObjectInspectorPermissionsCard(
            props = props,
            onEditPermissions = onEditPermissions,
            modifier = cardMod,
        )
    }

    val scriptsCard: @Composable (Modifier) -> Unit = { cardMod ->
        ObjectInspectorScriptsCard(
            hit = hit,
            scriptCount = scriptCount,
            effectiveCostState = effectiveCostState,
            modifier = cardMod,
        )
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .testTag("world_object_details_section"),
    ) {
        val windowLayoutClass = LocalWindowLayoutClass.current
        val splitSelection = LocalNonWorldSplitSelection.current
        val effectiveFontScale = currentEffectiveFontScale()
        val useTwoColumns = !compactSingleColumn &&
            effectiveFontScale < LARGE_FONT_COLLAPSE_SCALE_THRESHOLD &&
            windowLayoutClass.canUseInternalTwoPaneSplitInPane(
                containerWidthDp = maxWidth,
                splitSelection = splitSelection,
            )
        if (useTwoColumns) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("object_inspector_grid_two_column"),
                verticalArrangement = Arrangement.spacedBy(cardGap),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(cardGap),
                    verticalAlignment = Alignment.Top,
                ) {
                    ownershipCard(Modifier.weight(1f))
                    geometryCard(Modifier.weight(1f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(cardGap),
                    verticalAlignment = Alignment.Top,
                ) {
                    permissionsCard(Modifier.weight(1f))
                    scriptsCard(Modifier.weight(1f))
                }
                if (showLinksetPartsCard) {
                    ObjectInspectorLinksetPartsCard(
                        objectKey = hit.obj.localId to (hit.fullId ?: hit.obj.fullId),
                        parts = linksetParts,
                        onOpenProfile = onOpenProfile,
                        onRequestPartProperties = onRequestLinksetPartProperties,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("object_inspector_grid_single_column"),
                verticalArrangement = Arrangement.spacedBy(cardGap),
            ) {
                ownershipCard(Modifier.fillMaxWidth())
                geometryCard(Modifier.fillMaxWidth())
                permissionsCard(Modifier.fillMaxWidth())
                scriptsCard(Modifier.fillMaxWidth())
                if (showLinksetPartsCard) {
                    ObjectInspectorLinksetPartsCard(
                        objectKey = hit.obj.localId to (hit.fullId ?: hit.obj.fullId),
                        parts = linksetParts,
                        onOpenProfile = onOpenProfile,
                        onRequestPartProperties = onRequestLinksetPartProperties,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
internal fun ObjectInspectorLinksetPartsCard(
    objectKey: Any,
    parts: List<LinksetPartInspectorItem>,
    modifier: Modifier = Modifier,
    onOpenProfile: ((UUID, String) -> Unit)? = null,
    onRequestPartProperties: (suspend (List<LinksetPartInspectorItem>) -> Unit)? = null,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val cs = MaterialTheme.colorScheme
    var expanded by remember(objectKey) { mutableStateOf(false) }
    var visibleLimit by remember(objectKey) { mutableIntStateOf(LINKSET_PARTS_INITIAL_VISIBLE_LIMIT) }
    val visibleParts = remember(parts, visibleLimit) { parts.take(visibleLimit) }

    LaunchedEffect(expanded, visibleParts, onRequestPartProperties) {
        if (expanded && visibleParts.isNotEmpty() && onRequestPartProperties != null) {
            onRequestPartProperties(visibleParts)
        }
    }

    val toggleCd = stringResource(
        if (expanded) {
            R.string.world_inspector_linkset_toggle_collapse_cd
        } else {
            R.string.world_inspector_linkset_toggle_expand_cd
        },
    )

    ThemedCard(
        modifier = modifier.testTag("object_inspector_card_linkset_parts"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .audioClickable(role = Role.Button) { expanded = !expanded }
                    .semantics { contentDescription = toggleCd }
                    .testTag("object_inspector_linkset_parts_toggle"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedSectionTitle(
                    title = stringResource(R.string.world_inspector_card_linkset_parts, parts.size),
                    modifier = Modifier.weight(1f),
                )
                Icon(
                    imageVector = if (expanded) LinkpointIcons.Nav.ChevronUp else LinkpointIcons.Nav.ChevronDown,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }

            if (expanded) {
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                if (visibleParts.isEmpty()) {
                    Text(
                        text = stringResource(R.string.world_inspector_linkset_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("object_inspector_linkset_parts_empty"),
                    )
                } else {
                    visibleParts.forEachIndexed { index, part ->
                        if (index > 0) {
                            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                        }
                        LinksetPartInspectorRow(
                            part = part,
                            onOpenProfile = onOpenProfile,
                        )
                    }
                    val remaining = parts.size - visibleParts.size
                    if (remaining > 0) {
                        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                        ThemedButton(
                            onClick = { visibleLimit += LINKSET_PARTS_INITIAL_VISIBLE_LIMIT },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("object_inspector_linkset_parts_show_more"),
                        ) {
                            Text(
                                pluralStringResource(
                                    R.plurals.world_inspector_linkset_show_more,
                                    remaining,
                                    remaining,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LinksetPartInspectorRow(
    part: LinksetPartInspectorItem,
    onOpenProfile: ((UUID, String) -> Unit)?,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val cs = MaterialTheme.colorScheme
    val createdDisplay = remember(part.creationDate) {
        if (part.creationDate > 0L) {
            LocaleFormatters.formatLocalizedDateTime(part.creationDate / 1000L)
        } else {
            "—"
        }
    }
    val creatorProfileFallback = stringResource(R.string.world_action_creator_fallback)
    val ownerProfileFallback = stringResource(R.string.world_action_owner_fallback)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = densityTokens.listSpacing / 2)
            .testTag("object_inspector_linkset_part_${part.linkIndex}"),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.world_inspector_linkset_part_title, part.linkIndex, part.name),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (part.isRoot || part.isScripted) {
                Spacer(Modifier.width(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (part.isRoot) {
                        ThemedStatusBadge(
                            label = stringResource(R.string.world_inspector_linkset_root_badge),
                            tone = StatusBadgeTone.NEUTRAL,
                            modifier = Modifier.testTag("object_inspector_linkset_part_root_${part.linkIndex}"),
                        )
                    }
                    if (part.isScripted) {
                        ThemedStatusBadge(
                            label = stringResource(R.string.world_area_search_scripted),
                            tone = StatusBadgeTone.PRIMARY,
                            modifier = Modifier.testTag("object_inspector_linkset_part_scripted_${part.linkIndex}"),
                        )
                    }
                }
            }
        }

        if (part.description.isNotBlank()) {
            Text(
                text = part.description,
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
            Text(
                text = stringResource(R.string.world_inspector_linkset_creator_value, part.creatorName),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.world_inspector_linkset_owner_value, part.ownerName),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
            Text(
                text = stringResource(R.string.world_inspector_linkset_created_value, createdDisplay),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
            )
        }

        if (onOpenProfile != null && (part.creatorId != null || part.ownerId != null)) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
            ) {
                if (part.creatorId != null) {
                    ThemedButton(
                        onClick = {
                            onOpenProfile(
                                part.creatorId,
                                part.creatorName.takeUnless { it == "—" } ?: creatorProfileFallback,
                            )
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("object_inspector_linkset_part_creator_profile_${part.linkIndex}"),
                    ) {
                        Text(stringResource(R.string.world_world_action_creator_profile))
                    }
                }
                if (part.ownerId != null && part.ownerId != part.creatorId) {
                    ThemedButton(
                        onClick = {
                            onOpenProfile(
                                part.ownerId,
                                part.ownerName.takeUnless { it == "—" } ?: ownerProfileFallback,
                            )
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("object_inspector_linkset_part_owner_profile_${part.linkIndex}"),
                    ) {
                        Text(stringResource(R.string.world_world_action_owner_profile))
                    }
                }
            }
        }
    }
}

@Composable
private fun ObjectInspectorOwnershipCard(
    description: String,
    ownerName: String,
    creatorName: String,
    groupName: String?,
    props: ObjectPropertiesInfo?,
    modifier: Modifier = Modifier,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    ThemedCard(
        modifier = modifier.testTag("object_inspector_card_ownership"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
        ) {
            ThemedSectionTitle(
                title = stringResource(R.string.world_inspector_card_ownership),
            )
            DetailRow(stringResource(R.string.world_object_detail_description), description)
            DetailRow(stringResource(R.string.world_object_detail_owner), ownerName)
            DetailRow(stringResource(R.string.world_object_detail_creator), creatorName)
            if (!groupName.isNullOrBlank()) {
                DetailRow(stringResource(R.string.world_build_studio_perms_group), groupName)
            }
            if (props != null) {
                DetailRow(
                    stringResource(R.string.world_object_detail_sale),
                    if (props.isForSale) {
                        "${stringResource(formatSaleTypeLabel(props.saleType))} — " +
                            LocaleFormatters.isolateLtr("L$${props.salePrice}")
                    } else {
                        stringResource(R.string.world_object_detail_not_for_sale)
                    },
                )
            }
        }
    }
}

@Composable
internal fun ObjectInspectorGeometryCard(
    hit: PickHit,
    kind: String,
    traits: String,
    primCount: Int?,
    effectiveCostState: ResourceLoadState<ObjectCostData>?,
    showWeightsBreakdown: Boolean,
    onToggleWeightsBreakdown: () -> Unit,
    onRefreshCost: (() -> Unit)?,
    mediaDetailsContent: (@Composable () -> Unit)?,
    modifier: Modifier = Modifier,
    onViewInAr: (() -> Unit)? = null,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val obj = hit.obj
    val loadedCost = (effectiveCostState as? ResourceLoadState.Loaded)?.data
    ThemedCard(
        modifier = modifier.testTag("object_inspector_card_geometry"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
        ) {
            ThemedSectionTitle(
                title = stringResource(R.string.world_inspector_card_geometry),
            )
            DetailRow(
                stringResource(R.string.world_object_detail_geometry),
                stringResource(
                    R.string.world_action_sheet_geometry_dimensions,
                    kind,
                    LocaleFormatters.formatDecimal(obj.scale.x, decimals = 2),
                    LocaleFormatters.formatDecimal(obj.scale.y, decimals = 2),
                    LocaleFormatters.formatDecimal(obj.scale.z, decimals = 2),
                ),
            )
            DetailRow(
                stringResource(R.string.world_object_detail_position),
                LocaleFormatters.format(
                    "(%1\$s, %2\$s, %3\$s)",
                    LocaleFormatters.formatDecimal(hit.worldPoint.x, decimals = 1),
                    LocaleFormatters.formatDecimal(hit.worldPoint.y, decimals = 1),
                    LocaleFormatters.formatDecimal(hit.worldPoint.z, decimals = 1),
                ),
            )
            DetailRow(
                stringResource(R.string.world_object_detail_rotation),
                formatObjectRotationDegrees(obj.rotation),
            )
            DetailRow(
                stringResource(R.string.world_object_detail_distance),
                stringResource(
                    R.string.world_unit_meters_format,
                    LocaleFormatters.formatDecimal(hit.distance, decimals = 2),
                ),
            )
            DetailRow(
                stringResource(R.string.world_object_detail_hit_face),
                stringResource(
                    R.string.world_action_sheet_hit_face_uv_st,
                    hit.faceIndex,
                    LocaleFormatters.formatDecimal(hit.uv.x, decimals = 2),
                    LocaleFormatters.formatDecimal(hit.uv.y, decimals = 2),
                    LocaleFormatters.formatDecimal(hit.st.x, decimals = 2),
                    LocaleFormatters.formatDecimal(hit.st.y, decimals = 2),
                ),
            )
            if (primCount != null && primCount > 0) {
                DetailRow(
                    stringResource(R.string.world_inspector_prim_count_label),
                    LocaleFormatters.formatInteger(primCount),
                )
            }
            DetailRow(stringResource(R.string.world_object_detail_traits), traits)
            if (mediaDetailsContent != null) {
                mediaDetailsContent()
            }
            DetailRow(
                label = stringResource(R.string.world_object_weights_land_impact),
                value = loadedCost?.landImpact?.let { LocaleFormatters.formatInteger(it) } ?: "—",
            )
            if (effectiveCostState != null) {
                ThemedButton(
                    onClick = onToggleWeightsBreakdown,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("world_details_weights_toggle"),
                ) {
                    Text(
                        stringResource(
                            if (showWeightsBreakdown) {
                                R.string.world_object_weights_less_info
                            } else {
                                R.string.world_object_weights_more_info
                            },
                        ),
                    )
                }
                if (showWeightsBreakdown) {
                    ObjectWeightsBreakdownCard(
                        state = effectiveCostState,
                        onRefresh = onRefreshCost,
                        cardTestTag = "world_details_weights_card",
                        refreshTestTag = "world_details_weights_refresh",
                    )
                }
            }
            if (onViewInAr != null) {
                val viewInArCd = stringResource(R.string.ar_inspector_launch_object_inspector_cd)
                ThemedButton(
                    onClick = onViewInAr,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { contentDescription = viewInArCd }
                        .testTag("object_inspector_view_in_ar"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Media.Camera,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointLook.current.densityTokens.compactSpacing))
                    Text(stringResource(R.string.ar_inspector_launch_object_inspector))
                }
            }
        }
    }
}

@Composable
private fun ObjectInspectorPermissionsCard(
    props: ObjectPropertiesInfo?,
    onEditPermissions: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val cs = MaterialTheme.colorScheme
    ThemedCard(
        modifier = modifier.testTag("object_inspector_card_permissions"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
        ) {
            ThemedSectionTitle(
                title = stringResource(R.string.world_inspector_card_permissions),
            )
            if (props != null) {
                ObjectInspectorPermissionRow(
                    label = stringResource(R.string.world_object_detail_your_perms),
                    mask = props.ownerMask,
                    rowTestTag = "object_inspector_perms_owner",
                )
                ObjectInspectorPermissionRow(
                    label = stringResource(R.string.world_object_detail_next_owner),
                    mask = props.nextOwnerMask,
                    rowTestTag = "object_inspector_perms_next_owner",
                )
                if (onEditPermissions != null) {
                    ThemedButton(
                        onClick = onEditPermissions,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("world_details_edit_permissions"),
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text(stringResource(R.string.world_build_studio_edit_permissions))
                    }
                }
            } else {
                Text(
                    text = "—",
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ObjectInspectorPermissionRow(
    label: String,
    mask: Long,
    rowTestTag: String,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val cs = MaterialTheme.colorScheme
    val canMod = (mask and InventoryPermissions.PERM_MODIFY) != 0L
    val canCopy = (mask and InventoryPermissions.PERM_COPY) != 0L
    val canTrans = (mask and InventoryPermissions.PERM_TRANSFER) != 0L
    val modShort = stringResource(R.string.world_inspector_perm_mod_short)
    val copyShort = stringResource(R.string.world_inspector_perm_copy_short)
    val transShort = stringResource(R.string.world_inspector_perm_trans_short)
    val modFull = stringResource(R.string.world_build_studio_perm_modify)
    val copyFull = stringResource(R.string.world_build_studio_perm_copy)
    val transFull = stringResource(R.string.world_build_studio_perm_transfer)
    val noneLabel = stringResource(R.string.world_object_perm_none)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(rowTestTag),
        verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 3),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = cs.onSurfaceVariant,
        )
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
        ) {
            ThemedStatusBadge(
                label = modShort,
                tone = if (canMod) StatusBadgeTone.POSITIVE else StatusBadgeTone.NEUTRAL,
                stateDescriptionText = if (canMod) modFull else "$modFull: $noneLabel",
                modifier = Modifier.testTag("${rowTestTag}_mod"),
            )
            ThemedStatusBadge(
                label = copyShort,
                tone = if (canCopy) StatusBadgeTone.PRIMARY else StatusBadgeTone.NEUTRAL,
                stateDescriptionText = if (canCopy) copyFull else "$copyFull: $noneLabel",
                modifier = Modifier.testTag("${rowTestTag}_copy"),
            )
            ThemedStatusBadge(
                label = transShort,
                tone = if (canTrans) StatusBadgeTone.WARNING else StatusBadgeTone.NEUTRAL,
                stateDescriptionText = if (canTrans) transFull else "$transFull: $noneLabel",
                modifier = Modifier.testTag("${rowTestTag}_trans"),
            )
        }
    }
}

@Composable
private fun ObjectInspectorScriptsCard(
    hit: PickHit,
    scriptCount: Int?,
    effectiveCostState: ResourceLoadState<ObjectCostData>?,
    modifier: Modifier = Modifier,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val isScripted = (hit.obj.updateFlags and FLAG_SCRIPTED_MASK) != 0L || (scriptCount != null && scriptCount > 0)
    val loadedCost = (effectiveCostState as? ResourceLoadState.Loaded)?.data
    val statusLabel = stringResource(
        if (isScripted) R.string.world_area_search_scripted else R.string.world_inspector_script_unscripted,
    )
    ThemedCard(
        modifier = modifier.testTag("object_inspector_card_scripts"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
        ) {
            ThemedSectionTitle(
                title = stringResource(R.string.world_inspector_card_scripts),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 2),
            ) {
                ThemedStatusBadge(
                    label = statusLabel,
                    icon = LinkpointIcons.Action.CodeScript,
                    tone = if (isScripted) StatusBadgeTone.PRIMARY else StatusBadgeTone.NEUTRAL,
                    modifier = Modifier.testTag("object_inspector_script_badge"),
                )
            }
            DetailRow(
                label = stringResource(R.string.world_inspector_script_status_label),
                value = statusLabel,
            )
            DetailRow(
                label = stringResource(R.string.world_inspector_script_count_label),
                value = scriptCount?.let { LocaleFormatters.formatInteger(it) } ?: "—",
            )
            DetailRow(
                label = stringResource(R.string.world_inspector_server_weight_label),
                value = loadedCost?.let { LocaleFormatters.formatDecimal(it.serverWeight, decimals = 2) } ?: "—",
            )
        }
    }
}

/**
 * Hero header card rendered at the top of the inline `INSPECT` view in [AreaSearchPanel],
 * exposing the object UUID and primary actions (`Touch`, `Pay L$...`, `Reset Scripts`, `Derender`)
 * alongside secondary navigation/commerce actions (`Teleport`, `Focus`, `Owner Profile`, `Buy`).
 */
@Composable
internal fun ObjectInspectorHeroCard(
    displayName: String,
    objectId: UUID?,
    touchLabel: String,
    payEnabled: Boolean,
    resetScriptsEnabled: Boolean,
    derenderEnabled: Boolean,
    canTeleport: Boolean,
    canOpenOwnerProfile: Boolean,
    salePrice: Int?,
    buyEnabled: Boolean,
    onTouch: () -> Unit,
    onPay: () -> Unit,
    onResetScripts: () -> Unit,
    onDerenderTemporary: () -> Unit,
    onDerenderPermanent: () -> Unit,
    onTeleport: () -> Unit,
    onFocus: () -> Unit,
    onOwnerProfile: () -> Unit,
    onBuy: () -> Unit,
    modifier: Modifier = Modifier,
    onUuidCopied: ((String) -> Unit)? = null,
) {
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val cs = MaterialTheme.colorScheme
    val clipboard = LocalClipboard.current
    val snackbarHostState = LocalSnackbarHostState.current
    val scope = rememberCoroutineScope()
    var derenderMenuExpanded by remember { mutableStateOf(false) }

    val teleportLabel = stringResource(R.string.world_area_search_action_teleport)
    val focusLabel = stringResource(R.string.world_area_search_action_focus)
    val payLabel = stringResource(R.string.world_area_search_action_pay)
    val resetScriptsLabel = stringResource(R.string.world_inspector_action_reset_scripts)
    val derenderLabel = stringResource(R.string.world_inspector_action_derender)
    val ownerProfileLabel = stringResource(R.string.world_area_search_action_owner_profile)

    ThemedCard(
        modifier = modifier
            .fillMaxWidth()
            .testTag("area_search_inspect_hero"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalAlignment = Alignment.Top,
            ) {
                ThemedSurface(
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("area_search_inspect_hero_icon"),
                    role = ThemedSurfaceRole.TILE,
                    shape = look.tileShape,
                    containerColor = cs.surfaceContainerLowest,
                    borderColor = cs.outlineVariant,
                ) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Inventory.Object,
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing / 4),
                ) {
                    Text(
                        text = displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "${stringResource(R.string.world_inspector_uuid_label)}: ${objectId?.toString() ?: "—"}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = look.monoFontFamily),
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("area_search_inspect_uuid"),
                    )
                }

                if (objectId != null) {
                    val uuidText = objectId.toString()
                    val clipLabel = stringResource(R.string.world_inspector_uuid_label)
                    val copyCd = stringResource(R.string.world_inspector_copy_uuid_cd, uuidText)
                    val copiedMessage = stringResource(R.string.world_inspector_status_uuid_copied, uuidText)
                    ThemedIconButton(
                        onClick = {
                            scope.launch {
                                clipboard.setClipEntry(
                                    ClipData.newPlainText(clipLabel, uuidText).toClipEntry(),
                                )
                                onUuidCopied?.invoke(copiedMessage)
                                val _ = snackbarHostState?.showSnackbar(copiedMessage)
                            }
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("area_search_inspect_copy_uuid"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Copy,
                            contentDescription = copyCd,
                            tint = cs.primary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                ThemedButton(
                    onClick = onTouch,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics {
                            contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(
                                touchLabel,
                                displayName,
                            )
                        }
                        .testTag("area_search_inspect_touch"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.TouchApp,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(touchLabel)
                }

                ThemedButton(
                    onClick = onPay,
                    enabled = payEnabled,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics {
                            contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(
                                payLabel,
                                displayName,
                            )
                        }
                        .testTag("area_search_inspect_pay"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.AttachMoney,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(payLabel)
                }

                ThemedButton(
                    onClick = onResetScripts,
                    enabled = resetScriptsEnabled,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics {
                            contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(
                                resetScriptsLabel,
                                displayName,
                            )
                        }
                        .testTag("area_search_inspect_reset_scripts"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(resetScriptsLabel)
                }

                Box {
                    ThemedButton(
                        onClick = { derenderMenuExpanded = true },
                        enabled = derenderEnabled,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics {
                                contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(
                                    derenderLabel,
                                    displayName,
                                )
                            }
                            .testTag("area_search_inspect_derender"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.VisibilityOff,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(derenderLabel)
                    }
                    ThemedDropdownMenu(
                        expanded = derenderMenuExpanded,
                        onDismissRequest = { derenderMenuExpanded = false },
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.world_action_derender_temp)) },
                            onClick = {
                                derenderMenuExpanded = false
                                onDerenderTemporary()
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("area_search_inspect_derender_temp"),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(stringResource(R.string.world_action_derender_perm), color = cs.error) },
                            onClick = {
                                derenderMenuExpanded = false
                                onDerenderPermanent()
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("area_search_inspect_derender_perm"),
                        )
                    }
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                if (canTeleport) {
                    ThemedButton(
                        onClick = onTeleport,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics {
                                contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(
                                    teleportLabel,
                                    displayName,
                                )
                            }
                            .testTag("area_search_inspect_teleport"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Place,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(teleportLabel)
                    }
                }

                ThemedButton(
                    onClick = onFocus,
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics {
                            contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(
                                focusLabel,
                                displayName,
                            )
                        }
                        .testTag("area_search_inspect_focus"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.CenterFocusStrong,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(focusLabel)
                }

                if (canOpenOwnerProfile) {
                    ThemedButton(
                        onClick = onOwnerProfile,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics {
                                contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(
                                    ownerProfileLabel,
                                    displayName,
                                )
                            }
                            .testTag("area_search_inspect_owner_profile"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Avatar.Profile,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(ownerProfileLabel)
                    }
                }

                if (salePrice != null) {
                    val buyLabel = stringResource(
                        R.string.commerce_area_search_buy_price,
                        LocaleFormatters.formatLinden(salePrice),
                    )
                    ThemedButton(
                        onClick = onBuy,
                        enabled = buyEnabled,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics {
                                contentDescription = AccessibleControlsDefaults.formatEntityActionLabel(
                                    buyLabel,
                                    displayName,
                                )
                            }
                            .testTag("area_search_inspect_buy"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ShoppingCart,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(buyLabel)
                    }
                }
            }
        }
    }
}
