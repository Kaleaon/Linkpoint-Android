package app.linkpoint.viewer.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.AssetBlacklistType
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.CameraFocusTarget
import app.linkpoint.core.scene.MiniMapMarkColor
import app.linkpoint.core.scene.SafetyWatchlistEntry
import app.linkpoint.core.scene.SafetyWatchlistTier
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.core.tools.ContactSetState
import app.linkpoint.core.tools.ContactSets
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.linkpointFocusRingIndicator
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ResponsiveLazyColumn
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionSection
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedStatusBadge
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.audioCombinedClickable
import app.linkpoint.viewer.ui.components.themedInteractiveState
import java.util.UUID
import kotlin.math.hypot
import app.linkpoint.feature.social.R as FeatureSocialR
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

internal const val DEFAULT_RADAR_SECONDARY_ACTIONS_EXPANDED = true
internal const val DEFAULT_RADAR_MODERATION_EXPANDED = false

@Immutable
internal data class RadarCardBorderStyle(
    val border: BorderStroke?,
    val borderColor: Color?,
    val accentBarColor: Color?,
)

internal fun resolveRadarCardBorderStyle(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    isSelected: Boolean,
    isConferenceSelected: Boolean = false,
    selectedAccentColor: Color = colorScheme.primary,
): RadarCardBorderStyle {
    val selectedColor = when {
        isConferenceSelected -> colorScheme.primary
        isSelected -> selectedAccentColor
        else -> null
    }
    if (look.look.card == CardStyle.QUIET) {
        return RadarCardBorderStyle(
            border = null,
            borderColor = colorScheme.outlineVariant,
            accentBarColor = selectedColor,
        )
    }
    if (look.look.card == CardStyle.FLAT) {
        val accentBarColor = if (selectedColor != null) {
            ColorContrast.ensureMinContrastAgainstBoth(
                fg = selectedColor,
                bg1 = colorScheme.background,
                bg2 = ColorContrast.compositeOver(look.cardSurface, colorScheme.background),
                minRatio = look.chromeFloor,
            )
        } else {
            Color.Transparent
        }
        return RadarCardBorderStyle(
            border = null,
            borderColor = null,
            accentBarColor = accentBarColor,
        )
    }
    val border = if (selectedColor != null) {
        val selectedWidth = if (look.highContrast) {
            look.controlBorderWidth + 1.dp
        } else {
            look.emphasisBorderWidth()
        }
        look.borderStroke(
            color = selectedColor,
            width = selectedWidth,
        )
    } else {
        look.cardBorder
    }
    return RadarCardBorderStyle(
        border = border,
        borderColor = null,
        accentBarColor = null,
    )
}

@Composable
internal fun ColumnScope.RadarObjectListSection(
    host: ViewerHost,
    uiState: RadarUiState,
    refPos: Vec3,
    isConnected: Boolean,
    activeBeacon: WorldBeacon?,
    canModerateLand: Boolean,
    hideLocation: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    objectFilter: RadarObjectFilter,
    onObjectFilterChange: (RadarObjectFilter) -> Unit,
    objectListState: LazyListState,
    hasActiveObjectFilter: Boolean,
    displayedObjects: List<AreaSearchItem>,
    headerContent: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    fun bandColorFor(band: RadarDistanceBand): Color = radarBandColor(band, cs, lp)
    with(uiState) {
        if (displayedObjects.isEmpty() && headerContent == null) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(LocalLinkpointDensity.current.sectionSpacing),
                contentAlignment = Alignment.Center,
            ) {
                if (hasActiveObjectFilter) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        modifier = Modifier.testTag("radar_objects_filtered_empty"),
                    ) {
                        Text(
                            text = stringResource(R.string.radar_objects_filtered_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                        ThemedButton(
                            onClick = {
                                onSearchQueryChange("")
                                onObjectFilterChange(RadarObjectFilter.ALL)
                            },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("radar_objects_clear_filters_button"),
                        ) {
                            Text(stringResource(UiComponentsR.string.radar_clear_filters))
                        }
                    }
                } else {
                    Text(
                        text = stringResource(R.string.radar_objects_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("radar_objects_empty"),
                    )
                }
            }
        } else {
            val toggleObjModLabel = stringResource(R.string.radar_toggle_moderation_action)
            val look = LocalLinkpointLook.current
            ResponsiveLazyColumn(
                state = objectListState,
                modifier = Modifier.weight(1f),
                listModifier = Modifier.testTag("radar_object_list"),
                contentPadding = PaddingValues(
                    start = LocalLinkpointDensity.current.screenPadding,
                    top = if (headerContent != null) 0.dp else LocalLinkpointDensity.current.compactSpacing,
                    end = LocalLinkpointDensity.current.screenPadding,
                    bottom = LocalLinkpointDensity.current.compactSpacing,
                ).withAddedBottom(
                    LocalShellOverlayInsets.current.calculateBottomPadding(),
                ),
            ) {
                if (headerContent != null) {
                    item(key = "radar_filter_header") {
                        Box(
                            modifier = if (look.cardStackSpacing == 0.dp) {
                                Modifier.padding(bottom = look.listSpacing)
                            } else {
                                Modifier
                            },
                        ) {
                            headerContent()
                        }
                    }
                }
                if (displayedObjects.isEmpty()) {
                    item(key = "radar_objects_empty_state") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(LocalLinkpointDensity.current.sectionSpacing),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (hasActiveObjectFilter) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(
                                        LocalLinkpointLook.current.densityTokens.listSpacing,
                                    ),
                                    modifier = Modifier.testTag("radar_objects_filtered_empty"),
                                ) {
                                    Text(
                                        text = stringResource(R.string.radar_objects_filtered_empty),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = cs.onSurfaceVariant,
                                    )
                                    ThemedButton(
                                        onClick = {
                                            onSearchQueryChange("")
                                            onObjectFilterChange(RadarObjectFilter.ALL)
                                        },
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("radar_objects_clear_filters_button"),
                                    ) {
                                        Text(stringResource(UiComponentsR.string.radar_clear_filters))
                                    }
                                }
                            } else {
                                Text(
                                    text = stringResource(R.string.radar_objects_empty),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                    modifier = Modifier.testTag("radar_objects_empty"),
                                )
                            }
                        }
                    }
                }
                items(displayedObjects, key = { it.localId }) { obj ->
                    val isSelectedObj = selectedObjectLocalId == obj.localId
                    val isObjModerationOpen = moderationObjectLocalId == obj.localId
                    val band = RadarAccessibility.classifyDistanceBand(obj.distanceMeters)
                    val bandColor = bandColorFor(band)
                    val zDelta = RadarElevationLogic.computeElevationDeltaMeters(obj.worldPos.z, refPos.z)
                    val bearing = RadarElevationLogic.computeCompassBearing(
                        obj.worldPos.x - refPos.x,
                        obj.worldPos.y - refPos.y,
                    )?.let { stringResource(it) }
                    val attrLabel = when {
                        obj.isScripted -> stringResource(R.string.radar_object_scripted)
                        obj.isLight -> stringResource(FeatureWorldToolsR.string.radar_object_light)
                        obj.isAttachment -> stringResource(FeatureWorldToolsR.string.radar_object_attachment)
                        else -> stringResource(R.string.radar_object_static)
                    }
                    val displayName = obj.name.takeIf { it.isNotBlank() }
                        ?: stringResource(R.string.radar_object_unnamed)
                    val isTrackingObj = activeBeacon?.localId == obj.localId
                    val sceneObj = host.session.scene.get(obj.localId)
                    val objOwnerId = sceneObj?.ownerId?.takeIf { it != UUID(0L, 0L) }
                    val objOwnerName = obj.ownerName
                        ?: objOwnerId?.let { host.session.knownName(it) }
                        ?: stringResource(R.string.social_people_resident_fallback)

                    val objectBorderStyle = resolveRadarCardBorderStyle(
                        look = LocalLinkpointLook.current,
                        colorScheme = cs,
                        isSelected = isSelectedObj,
                        selectedAccentColor = bandColor,
                    )
                    ThemedCard(
                        modifier = Modifier.fillMaxWidth(),
                        border = objectBorderStyle.border,
                        borderColor = objectBorderStyle.borderColor,
                        accentBarColor = objectBorderStyle.accentBarColor,
                        contentPadding = PaddingValues(),
                    ) {
                        val contentCs = MaterialTheme.colorScheme
                        Column(modifier = Modifier.fillMaxWidth()) {
                            val objRowInteractionSource = remember(obj.localId) { MutableInteractionSource() }
                            val objRowShape = LocalLinkpointLook.current.tileShape
                            SafeListItem(
                                leadingContent = {
                                    ThemedSurface(
                                        role = ThemedSurfaceRole.BADGE,
                                        shape = LocalLinkpointLook.current.tileShape,
                                        containerColor = contentCs.themedSurfaceTint(bandColor, alpha = 0.14f),
                                        borderColor = contentCs.themedBorderTint(bandColor, alpha = 0.45f),
                                        modifier = Modifier.size(36.dp),
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = LinkpointIcons.World.Object3d,
                                                contentDescription = null,
                                                tint = bandColor,
                                                modifier = Modifier.size(20.dp),
                                            )
                                        }
                                    }
                                },
                                headlineContent = {
                                    Text(
                                        text = displayName,
                                        fontWeight = if (isSelectedObj) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                supportingContent = {
                                    Text(
                                        text = if (hideLocation || bearing == null) attrLabel else "$bearing · $attrLabel",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = contentCs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                trailingContent = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                    ) {
                                        RadarElevationBadge(
                                            deltaMeters = zDelta,
                                            hideLocation = hideLocation,
                                        )
                                        RadarDistanceChip(
                                            distanceMeters = obj.distanceMeters,
                                            distanceBand = band,
                                        )
                                    }
                                },
                                containerColor = Color.Transparent,
                                modifier = Modifier
                                    .testTag("radar_object_row_${obj.localId}")
                                    .linkpointFocusRingIndicator(objRowInteractionSource, shape = objRowShape)
                                    .themedInteractiveState(
                                        interactionSource = objRowInteractionSource,
                                        shape = objRowShape,
                                    )
                                    .semantics { selected = isSelectedObj }
                                    .audioCombinedClickable(
                                        role = Role.Button,
                                        onClickLabel = stringResource(
                                            R.string.social_radar_action_select_target,
                                            displayName,
                                        ),
                                        onLongClickLabel = toggleObjModLabel,
                                        interactionSource = objRowInteractionSource,
                                        indication = LocalIndication.current,
                                        onClick = {
                                            if (selectedObjectLocalId == obj.localId) {
                                                selectedObjectLocalId = null
                                                if (moderationObjectLocalId == obj.localId) moderationObjectLocalId = null
                                            } else {
                                                selectedObjectLocalId = obj.localId
                                            }
                                        },
                                        onLongClick = {
                                            selectedObjectLocalId = obj.localId
                                            moderationObjectLocalId = if (isObjModerationOpen) null else obj.localId
                                        },
                                    ),
                            )
                            if (isSelectedObj) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = LocalLinkpointDensity.current.screenPadding, end = LocalLinkpointDensity.current.screenPadding, bottom = LocalLinkpointDensity.current.rowVerticalPadding),
                                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                ) {
                                    var objOverflowOpen by remember(obj.localId) { mutableStateOf(false) }
                                    val showObjOverflowSheet = objOverflowOpen || isObjModerationOpen
                                    ThemedFlowActionRow(
                                        horizontalSpacing = 6.dp,
                                        verticalSpacing = 6.dp,
                                    ) {
                                        val inspectLabel = stringResource(R.string.world_world_diagnostics_inspect)
                                        ThemedChip(
                                            label = inspectLabel,
                                            icon = LinkpointIcons.Action.Search,
                                            enabled = isConnected,
                                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                inspectLabel,
                                                displayName,
                                                "object",
                                            ),
                                            onClick = {
                                                val _ = runConnectedSessionAction(host.session) {
                                                    host.session.inspectObject(obj.localId)
                                                }
                                            },
                                            modifier = Modifier.testTag("radar_object_inspect_${obj.localId}"),
                                        )
                                        val touchLabel = stringResource(FeatureWorldToolsR.string.world_area_search_action_touch)
                                        ThemedChip(
                                            label = touchLabel,
                                            icon = LinkpointIcons.Action.TouchInteract,
                                            enabled = isConnected,
                                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                touchLabel,
                                                displayName,
                                                "object",
                                            ),
                                            onClick = {
                                                val _ = runConnectedSessionAction(host.session) {
                                                    val _ = host.session.touchObject(
                                                        obj.localId,
                                                        0,
                                                        obj.worldPos,
                                                        Vec3.ZERO,
                                                        Vec3.ZERO,
                                                    )
                                                }
                                            },
                                            modifier = Modifier.testTag("radar_object_touch_${obj.localId}"),
                                        )
                                        val trackLabel = stringResource(R.string.radar_object_beacon)
                                        ThemedChip(
                                            label = trackLabel,
                                            icon = LinkpointIcons.World.LocationPlace,
                                            checked = isTrackingObj,
                                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                trackLabel,
                                                displayName,
                                                "object",
                                            ),
                                            onClick = {
                                                if (isTrackingObj) {
                                                    host.setActiveBeacon(null)
                                                } else {
                                                    host.setActiveBeacon(
                                                        WorldBeacon(
                                                            label = displayName,
                                                            position = obj.worldPos,
                                                            localId = obj.localId,
                                                        ),
                                                    )
                                                }
                                            },
                                            modifier = Modifier.testTag("radar_object_track_${obj.localId}"),
                                        )
                                        val focusLabel = stringResource(R.string.radar_object_focus)
                                        ThemedChip(
                                            label = focusLabel,
                                            icon = LinkpointIcons.World.FocusCamera,
                                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                focusLabel,
                                                displayName,
                                                "object",
                                            ),
                                            onClick = {
                                                host.focusCameraTarget.value = CameraFocusTarget(
                                                    fallbackPosition = obj.worldPos,
                                                    localId = obj.localId,
                                                    fullId = obj.fullId,
                                                    displayName = displayName,
                                                )
                                            },
                                            modifier = Modifier.testTag("radar_object_focus_${obj.localId}"),
                                        )
                                        val moreObjLabel = stringResource(FeatureSocialR.string.tab_more)
                                        ThemedChip(
                                            label = moreObjLabel,
                                            icon = LinkpointIcons.Nav.MoreOverflow,
                                            checked = showObjOverflowSheet,
                                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                moreObjLabel,
                                                displayName,
                                                "object",
                                            ),
                                            onClick = { objOverflowOpen = true },
                                            modifier = Modifier.testTag("radar_object_action_more_${obj.localId}"),
                                        )
                                    }
                                    if (showObjOverflowSheet) {
                                        @OptIn(ExperimentalMaterial3Api::class)
                                        val objSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                                        val dismissObjSheet: () -> Unit = {
                                            objOverflowOpen = false
                                            if (moderationObjectLocalId == obj.localId) {
                                                moderationObjectLocalId = null
                                            }
                                        }
                                        @OptIn(ExperimentalMaterial3Api::class)
                                        ThemedBottomSheet(
                                            title = displayName,
                                            onDismissRequest = dismissObjSheet,
                                            sheetState = objSheetState,
                                            archetype = AdaptiveSheetArchetype.CONTENT_READER,
                                            onClose = dismissObjSheet,
                                            closeTestTag = "radar_object_overflow_close_${obj.localId}",
                                            modifier = Modifier.testTag("radar_object_overflow_sheet_${obj.localId}"),
                                        ) {
                                            var objSecondaryExpanded by remember(obj.localId) {
                                                mutableStateOf(DEFAULT_RADAR_SECONDARY_ACTIONS_EXPANDED)
                                            }
                                            var objModerationExpanded by remember(obj.localId) {
                                                mutableStateOf(DEFAULT_RADAR_MODERATION_EXPANDED)
                                            }
                                            Column(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                            ) {
                                                ThemedAccordionSection(
                                                    title = stringResource(R.string.radar_overflow_object_actions),
                                                    expanded = objSecondaryExpanded,
                                                    onToggle = { objSecondaryExpanded = !objSecondaryExpanded },
                                                    modifier = Modifier.testTag("radar_object_overflow_secondary_toggle_${obj.localId}"),
                                                ) {
                                                    ThemedFlowActionRow(
                                                        horizontalSpacing = 6.dp,
                                                        verticalSpacing = 6.dp,
                                                    ) {
                                                        val derenderLabel = stringResource(R.string.radar_action_derender)
                                                        ThemedChip(
                                                            label = derenderLabel,
                                                            icon = LinkpointIcons.Action.VisibilityOff,
                                                            enabled = obj.fullId != null,
                                                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                                derenderLabel,
                                                                displayName,
                                                                "object",
                                                            ),
                                                            onClick = {
                                                                obj.fullId?.let { id ->
                                                                    val _ = host.derenderTemporary(
                                                                        id = id,
                                                                        name = displayName,
                                                                        type = AssetBlacklistType.OBJECT,
                                                                    )
                                                                }
                                                                dismissObjSheet()
                                                            },
                                                            modifier = Modifier.testTag("radar_object_derender_${obj.localId}"),
                                                        )
                                                    }
                                                }
                                                ThemedAccordionSection(
                                                    title = stringResource(R.string.radar_moderation_object_header),
                                                    expanded = objModerationExpanded,
                                                    onToggle = { objModerationExpanded = !objModerationExpanded },
                                                    isDanger = true,
                                                    modifier = Modifier.testTag("radar_object_overflow_moderation_toggle_${obj.localId}"),
                                                ) {
                                                    RadarModerationBar(
                                                        headerText = stringResource(R.string.radar_moderation_object_header),
                                                        permissionHint = if (!canModerateLand) stringResource(R.string.radar_moderation_no_land_permission) else null,
                                                        modifier = Modifier.testTag("radar_object_moderation_bar_${obj.localId}"),
                                                        embeddedInAccordion = true,
                                                    ) {
                                                        val returnLabel = stringResource(FeatureWorldToolsR.string.world_confirm_return_action)
                                                        ThemedChip(
                                                            label = returnLabel,
                                                            icon = LinkpointIcons.Action.Undo,
                                                            accent = contentCs.error,
                                                            enabled = isConnected && canModerateLand,
                                                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                                returnLabel,
                                                                displayName,
                                                                "object",
                                                            ),
                                                            onClick = {
                                                                val _ = runConnectedSessionAction(host.session) {
                                                                    val _ = host.session.returnObject(obj.localId)
                                                                }
                                                                dismissObjSheet()
                                                            },
                                                            modifier = Modifier.testTag("radar_object_return_${obj.localId}"),
                                                        )
                                                        val muteOwnerLabel = stringResource(R.string.radar_action_mute_owner)
                                                        ThemedChip(
                                                            label = muteOwnerLabel,
                                                            icon = LinkpointIcons.Media.VolumeMuted,
                                                            accent = contentCs.error,
                                                            enabled = isConnected && objOwnerId != null,
                                                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                                muteOwnerLabel,
                                                                displayName,
                                                                "object",
                                                            ),
                                                            onClick = {
                                                                objOwnerId?.let { ownerId ->
                                                                    val _ = runConnectedSessionAction(host.session) {
                                                                        host.session.muteEntity(ownerId, objOwnerName, isObject = false)
                                                                    }
                                                                }
                                                                dismissObjSheet()
                                                            },
                                                            modifier = Modifier.testTag("radar_object_mute_owner_${obj.localId}"),
                                                        )
                                                        val blockObjLabel = stringResource(FeatureSocialR.string.chat_action_block)
                                                        ThemedChip(
                                                            label = blockObjLabel,
                                                            icon = LinkpointIcons.Action.BlockBan,
                                                            accent = contentCs.error,
                                                            enabled = isConnected && obj.fullId != null,
                                                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                                blockObjLabel,
                                                                displayName,
                                                                "object",
                                                            ),
                                                            onClick = {
                                                                obj.fullId?.let { id ->
                                                                    val _ = runConnectedSessionAction(host.session) {
                                                                        host.session.muteEntity(id, displayName, isObject = true)
                                                                    }
                                                                }
                                                                dismissObjSheet()
                                                            },
                                                            modifier = Modifier.testTag("radar_object_block_${obj.localId}"),
                                                        )
                                                        val reportObjLabel = stringResource(UiComponentsR.string.report_abuse_title)
                                                        ThemedChip(
                                                            label = reportObjLabel,
                                                            icon = LinkpointIcons.Status.ReportAbuse,
                                                            accent = contentCs.error,
                                                            accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                                reportObjLabel,
                                                                displayName,
                                                                "object",
                                                            ),
                                                            onClick = {
                                                                host.openAbuseReport(
                                                                    ViewerHost.AbuseReportTarget(
                                                                        abuserId = objOwnerId ?: obj.fullId,
                                                                        abuserName = objOwnerName,
                                                                        objectId = obj.fullId,
                                                                        objectName = displayName,
                                                                        position = obj.worldPos,
                                                                    ),
                                                                )
                                                                dismissObjSheet()
                                                            },
                                                            modifier = Modifier.testTag("radar_object_report_${obj.localId}"),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ColumnScope.RadarAvatarListSection(
    host: ViewerHost,
    uiState: RadarUiState,
    friends: List<Friend>,
    contactSetState: ContactSetState,
    avatarMarkColors: Map<UUID, MiniMapMarkColor>,
    refPos: Vec3,
    mutedIds: Set<UUID>,
    isConnected: Boolean,
    autoPilot: AutoPilotState,
    activeBeacon: WorldBeacon?,
    canModerateLand: Boolean,
    canModerateParcelAvatars: Boolean,
    canManageEstate: Boolean,
    hideNames: Boolean,
    hideLocation: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    avatarFilter: RadarAvatarFilter,
    onAvatarFilterChange: (RadarAvatarFilter) -> Unit,
    listState: LazyListState,
    friendIdSet: Set<UUID>,
    hasActiveAvatarFilter: Boolean,
    displayedNearby: List<NearbyAvatar>,
    selectedAvatar: NearbyAvatar?,
    nearbyComplexity: Map<UUID, AvatarComplexityReport>,
    avatarOverrides: Map<UUID, AvatarRenderOverride>,
    maxAvatarComplexity: Int,
    dwellNowMs: Long = System.currentTimeMillis(),
    youngAvatarAlertEnabled: Boolean = false,
    youngAvatarAlertMaxDays: Int = 7,
    headerContent: (@Composable () -> Unit)? = null,
    canShowName: (UUID?) -> Boolean = { !hideNames },
    watchlistEntries: Map<UUID, SafetyWatchlistEntry> = emptyMap(),
) {
    val cs = MaterialTheme.colorScheme
    with(uiState) {
        if (hasActiveAvatarFilter && displayedNearby.isEmpty() && headerContent == null) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(LocalLinkpointDensity.current.sectionSpacing),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    modifier = Modifier.testTag("radar_avatars_filtered_empty"),
                ) {
                    Text(
                        text = stringResource(R.string.radar_avatars_filtered_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                    )
                    ThemedButton(
                        onClick = {
                            onSearchQueryChange("")
                            onAvatarFilterChange(RadarAvatarFilter.ALL)
                        },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("radar_avatars_clear_filters_button"),
                    ) {
                        Text(stringResource(UiComponentsR.string.radar_clear_filters))
                    }
                }
            }
        } else {
            val toggleAvatarModLabel = stringResource(R.string.radar_toggle_moderation_action)
            val look = LocalLinkpointLook.current
            ResponsiveLazyColumn(
                state = listState,
                modifier = Modifier.weight(1f),
                listModifier = Modifier.onFocusChanged { focusState -> listHasFocus = focusState.hasFocus },
                contentPadding = PaddingValues(
                    start = LocalLinkpointDensity.current.screenPadding,
                    top = 0.dp,
                    end = LocalLinkpointDensity.current.screenPadding,
                    bottom = LocalLinkpointDensity.current.compactSpacing,
                ).withAddedBottom(
                    LocalShellOverlayInsets.current.calculateBottomPadding(),
                ),
            ) {
                if (headerContent != null) {
                    item(key = "radar_filter_header") {
                        Box(
                            modifier = if (look.cardStackSpacing == 0.dp) {
                                Modifier.padding(bottom = look.listSpacing)
                            } else {
                                Modifier
                            },
                        ) {
                            headerContent()
                        }
                    }
                }
                if (hasActiveAvatarFilter && displayedNearby.isEmpty()) {
                    item(key = "radar_filtered_empty_state") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(LocalLinkpointDensity.current.sectionSpacing),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(
                                    LocalLinkpointLook.current.densityTokens.listSpacing,
                                ),
                                modifier = Modifier.testTag("radar_avatars_filtered_empty"),
                            ) {
                                Text(
                                    text = stringResource(R.string.radar_avatars_filtered_empty),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = cs.onSurfaceVariant,
                                )
                                ThemedButton(
                                    onClick = {
                                        onSearchQueryChange("")
                                        onAvatarFilterChange(RadarAvatarFilter.ALL)
                                    },
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("radar_avatars_clear_filters_button"),
                                ) {
                                    Text(stringResource(UiComponentsR.string.radar_clear_filters))
                                }
                            }
                        }
                    }
                }
                items(displayedNearby, key = { it.id }) { a ->
                    val hideAvatarName = hideNames && a.id != host.session.selfId && !canShowName(a.id)
                    RadarAvatarCard(
                        host = host,
                        uiState = uiState,
                        a = a,
                        toggleAvatarModLabel = toggleAvatarModLabel,
                        friends = friends,
                        contactSetState = contactSetState,
                        avatarMarkColors = avatarMarkColors,
                        refPos = refPos,
                        mutedIds = mutedIds,
                        isConnected = isConnected,
                        autoPilot = autoPilot,
                        activeBeacon = activeBeacon,
                        canModerateLand = canModerateLand,
                        canModerateParcelAvatars = canModerateParcelAvatars,
                        canManageEstate = canManageEstate,
                        hideNames = hideAvatarName,
                        hideLocation = hideLocation,
                        friendIdSet = friendIdSet,
                        selectedAvatar = selectedAvatar,
                        complexityReport = nearbyComplexity[a.id],
                        avatarOverride = avatarOverrides[a.id] ?: AvatarRenderOverride.AUTO,
                        maxAvatarComplexity = maxAvatarComplexity,
                        dwellNowMs = dwellNowMs,
                        youngAvatarAlertEnabled = youngAvatarAlertEnabled,
                        youngAvatarAlertMaxDays = youngAvatarAlertMaxDays,
                        watchlistEntry = if (hideAvatarName) null else watchlistEntries[a.id],
                    )
                }
            }
        }
    }
}

@Composable
private fun RadarAvatarCard(
    host: ViewerHost,
    uiState: RadarUiState,
    a: NearbyAvatar,
    toggleAvatarModLabel: String,
    friends: List<Friend>,
    contactSetState: ContactSetState,
    avatarMarkColors: Map<UUID, MiniMapMarkColor>,
    refPos: Vec3,
    mutedIds: Set<UUID>,
    isConnected: Boolean,
    autoPilot: AutoPilotState,
    activeBeacon: WorldBeacon?,
    canModerateLand: Boolean,
    canModerateParcelAvatars: Boolean,
    canManageEstate: Boolean,
    hideNames: Boolean,
    hideLocation: Boolean,
    friendIdSet: Set<UUID>,
    selectedAvatar: NearbyAvatar?,
    complexityReport: AvatarComplexityReport?,
    avatarOverride: AvatarRenderOverride,
    maxAvatarComplexity: Int,
    dwellNowMs: Long = System.currentTimeMillis(),
    youngAvatarAlertEnabled: Boolean = false,
    youngAvatarAlertMaxDays: Int = 7,
    watchlistEntry: SafetyWatchlistEntry? = null,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    fun bandColorFor(band: RadarDistanceBand): Color = radarBandColor(band, cs, lp)
    with(uiState) {
        val blocked = a.id in mutedIds
        val isFriend = friends.any { it.id == a.id }
        val resolvedSet = ContactSets.resolve(contactSetState, a.id, isBlocked = blocked)
        val isConferenceSelected = conferenceSelectMode && a.id in selectedConferenceIds
        val isBouncerSelectable = a.id != host.session.selfId
        val isBouncerSelected = bouncerMode && isBouncerSelectable && a.id in selectedBouncerIds
        val isSelected = when {
            bouncerMode -> isBouncerSelected
            conferenceSelectMode -> isConferenceSelected
            else -> selectedAvatar?.id == a.id
        }
        val isModerationOpen = !conferenceSelectMode && !bouncerMode && moderationAvatarId == a.id
        val isFollowingThis = (autoPilot as? AutoPilotState.Following)?.targetId == a.id
        val distMeters = a.distance?.toFloat()
            ?: hypot((a.x - refPos.x).toDouble(), (a.y - refPos.y).toDouble()).toFloat()
        val band = RadarAccessibility.classifyDistanceBand(distMeters)
        val bandColor = bandColorFor(band)
        val activeMarkColor = avatarMarkColors[a.id]
        val markerTint = when {
            blocked -> cs.error

            activeMarkColor != null -> rememberContrastSafeContactColor(
                colorArgb = activeMarkColor.argb,
                surface = cs.surfaceContainerHigh,
                minRatio = LocalLinkpointLook.current.chromeFloor,
            )

            resolvedSet.colorArgb != null -> rememberContrastSafeContactColor(
                colorArgb = resolvedSet.colorArgb!!,
                surface = cs.surfaceContainerHigh,
                minRatio = LocalLinkpointLook.current.chromeFloor,
            )

            else -> bandColor
        }
        val bearing = RadarElevationLogic.computeCompassBearing(
            a.x - refPos.x,
            a.y - refPos.y,
        )?.let { stringResource(it) }
        val roleLabel = when {
            blocked -> stringResource(R.string.social_people_radar_legend_blocked)
            isFriend -> stringResource(R.string.social_people_radar_legend_friend)
            else -> stringResource(UiComponentsR.string.social_people_radar_legend_resident)
        }
        val activeLocale = LocalConfiguration.current.locales.get(0)
            ?: LocaleFormatters.defaultLocale()
        val ageDays = a.ageDays
        val firstSeenMs = a.firstSeenMs
        val baseDetail = if (hideLocation || bearing == null) roleLabel else "$bearing · $roleLabel"
        val detailParts = buildList {
            if (!hideNames && resolvedSet.hasAlias && !a.name.isNullOrBlank()) {
                add(a.name!!)
            }
            add(baseDetail)
            if (!hideNames && ageDays != null) {
                add(
                    stringResource(
                        R.string.radar_avatar_age_days,
                        RadarFilterSortLogic.formatRadarAgeDays(ageDays, activeLocale),
                    ),
                )
            }
            if (firstSeenMs != null) {
                add(RadarFilterSortLogic.formatRadarDwellTime(dwellNowMs - firstSeenMs))
            }
        }
        val detail = detailParts.joinToString(" · ")
        val residentFallback = stringResource(R.string.social_people_resident_fallback)
        val residentDisplayName = if (hideNames) {
            stringResource(R.string.social_people_a_resident_fallback)
        } else {
            resolvedSet.displayName(a.name)
        }
        val markerKind = RadarAccessibility.resolveMarkerKind(a.id, friendIdSet, mutedIds)
        val avatarZDelta = RadarElevationLogic.computeElevationDeltaMeters(a.z.toFloat(), refPos.z)
        val isTrackingThis = activeBeacon?.label == residentDisplayName &&
            activeBeacon.localId == null

        val threatAccentColor = resolveWatchlistThreatAccentColor(watchlistEntry?.tier, cs)
        val avatarBorderStyle = resolveRadarCardBorderStyle(
            look = LocalLinkpointLook.current,
            colorScheme = cs,
            isSelected = isSelected,
            isConferenceSelected = isConferenceSelected || isBouncerSelected,
            selectedAccentColor = if (isBouncerSelected) cs.error else (threatAccentColor ?: bandColor),
        )
        ThemedCard(
            modifier = Modifier.fillMaxWidth(),
            border = avatarBorderStyle.border,
            borderColor = avatarBorderStyle.borderColor,
            accentBarColor = if (isBouncerSelected) cs.error else (threatAccentColor ?: avatarBorderStyle.accentBarColor),
            contentPadding = PaddingValues(),
        ) {
            val contentCs = MaterialTheme.colorScheme
            val fontScale = currentEffectiveFontScale()
            val showComplexityControls = complexityReport != null && a.id != host.session.selfId
            val youngAvatarAgeDays = ageDays?.takeIf { !hideNames && youngAvatarAlertEnabled && it <= youngAvatarAlertMaxDays }
            val showSitting = a.isSitting
            val showTyping = a.isTyping
            val showOnParcel = !hideLocation && a.isOnSameParcel
            val hasStatusBadges = watchlistEntry != null || youngAvatarAgeDays != null || isFriend || blocked || showSitting || showTyping || showOnParcel || resolvedSet.sets.isNotEmpty() || showComplexityControls || (!hideNames && (resolvedSet.hasLinkedAlts || resolvedSet.hasPrivateNote))
            val statusBadgesRow: @Composable () -> Unit = {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    if (watchlistEntry != null) {
                        SafetyWatchlistTierBadge(
                            avatarId = a.id,
                            tier = watchlistEntry.tier,
                        )
                    }
                    if (youngAvatarAgeDays != null) {
                        val youngLabel = stringResource(
                            R.string.radar_badge_young_avatar,
                            RadarFilterSortLogic.formatRadarAgeDays(youngAvatarAgeDays, activeLocale),
                        )
                        ThemedStatusBadge(
                            label = youngLabel,
                            icon = LinkpointIcons.Status.Warning,
                            tone = StatusBadgeTone.ERROR,
                            stateDescriptionText = youngLabel,
                            modifier = Modifier.testTagForPersonId("radar_young_avatar_badge", a.id),
                        )
                    }
                    if (isFriend) {
                        val friendLabel = stringResource(FeatureSocialR.string.social_people_badge_friend)
                        ThemedStatusBadge(label = friendLabel, icon = LinkpointIcons.Status.Confirm, tone = StatusBadgeTone.POSITIVE, stateDescriptionText = friendLabel)
                    }
                    if (blocked) {
                        val blockedLabel = stringResource(FeatureSocialR.string.social_people_badge_blocked)
                        ThemedStatusBadge(label = blockedLabel, icon = LinkpointIcons.Action.BlockBan, tone = StatusBadgeTone.ERROR, stateDescriptionText = blockedLabel)
                    } else {
                        for (set in resolvedSet.sets.take(2)) {
                            ContactSetBadge(set = set, modifier = Modifier.testTagForPersonId("radar_set_badge", a.id, set.id))
                        }
                    }
                    if (showSitting) {
                        val sittingLabel = stringResource(R.string.radar_badge_sitting)
                        ThemedStatusBadge(
                            label = sittingLabel,
                            icon = LinkpointIcons.Avatar.Sit,
                            tone = StatusBadgeTone.NEUTRAL,
                            stateDescriptionText = sittingLabel,
                            modifier = Modifier.testTagForPersonId("radar_sitting_badge", a.id),
                        )
                    }
                    if (showTyping) {
                        val typingLabel = stringResource(R.string.radar_badge_typing)
                        ThemedStatusBadge(
                            label = typingLabel,
                            icon = LinkpointIcons.Comms.TypingInput,
                            tone = StatusBadgeTone.PRIMARY,
                            stateDescriptionText = typingLabel,
                            modifier = Modifier.testTagForPersonId("radar_typing_badge", a.id),
                        )
                    }
                    if (showOnParcel) {
                        val onParcelLabel = stringResource(R.string.radar_badge_on_parcel)
                        ThemedStatusBadge(
                            label = onParcelLabel,
                            icon = LinkpointIcons.World.LocationPlace,
                            tone = StatusBadgeTone.NEUTRAL,
                            stateDescriptionText = onParcelLabel,
                            modifier = Modifier.testTagForPersonId("radar_on_parcel_badge", a.id),
                        )
                    }
                    if (!hideNames) {
                        val radarKnownNames by host.session.knownNames.collectAsStateWithLifecycle()
                        LinkedAltBadge(residentId = a.id, resolved = resolvedSet, contactSetState = contactSetState, knownNames = radarKnownNames)
                        PrivateNotePreview(residentId = a.id, note = resolvedSet.privateNote)
                    }
                    if (showComplexityControls) {
                        RadarAvatarComplexityControls(
                            avatarId = a.id,
                            residentDisplayName = residentDisplayName,
                            report = complexityReport,
                            avatarOverride = avatarOverride,
                            maxAvatarComplexity = maxAvatarComplexity,
                            onSetOverride = {
                                host.setAvatarOverride(
                                    avatarId = a.id,
                                    override = it,
                                    displayName = residentDisplayName,
                                )
                            },
                        )
                    }
                }
            }
            val radarMetricsRow: @Composable () -> Unit = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    RadarElevationBadge(
                        deltaMeters = avatarZDelta,
                        hideLocation = hideLocation,
                    )
                    RadarDistanceChip(
                        distanceMeters = distMeters,
                        distanceBand = band,
                    )
                }
            }
            BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                val stackStatusBadgesBelow = maxWidth < COMPACT_ACTION_ROW_STACK_MIN_WIDTH ||
                    (maxWidth < SHELL_ULTRA_COMPACT_WIDTH_BREAKPOINT && fontScale >= COMPACT_FONT_SCALE_BREAKPOINT)
                Column(modifier = Modifier.fillMaxWidth()) {
                    val avatarRowInteractionSource = remember(a.id) { MutableInteractionSource() }
                    val avatarRowShape = LocalLinkpointLook.current.tileShape
                    SafeListItem(
                        leadingContent = {
                            RadarAvatarLeadingMarker(
                                avatarId = a.id,
                                bouncerMode = bouncerMode,
                                isBouncerSelectable = isBouncerSelectable,
                                isBouncerSelected = isBouncerSelected,
                                conferenceSelectMode = conferenceSelectMode,
                                isConferenceSelected = isConferenceSelected,
                                markerKind = markerKind,
                                markerTint = markerTint,
                                blocked = blocked,
                            )
                        },
                        headlineContent = {
                            Text(
                                text = residentDisplayName,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        supportingContent = {
                            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                                Text(
                                    text = detail,
                                    style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                                    color = contentCs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (hasStatusBadges && !stackStatusBadgesBelow) {
                                    statusBadgesRow()
                                }
                            }
                        },
                        trailingContent = if (stackStatusBadgesBelow) null else radarMetricsRow,
                        containerColor = Color.Transparent,
                        modifier = Modifier
                            .testTagForPersonId("radar_row", a.id)
                            .linkpointFocusRingIndicator(avatarRowInteractionSource, shape = avatarRowShape)
                            .themedInteractiveState(
                                interactionSource = avatarRowInteractionSource,
                                shape = avatarRowShape,
                            )
                            .semantics { selected = isSelected }
                            .audioCombinedClickable(
                                role = Role.Button,
                                onClickLabel = stringResource(
                                    R.string.social_radar_action_select_target,
                                    residentDisplayName,
                                ),
                                onLongClickLabel = if (!conferenceSelectMode && !bouncerMode) toggleAvatarModLabel else null,
                                interactionSource = avatarRowInteractionSource,
                                indication = LocalIndication.current,
                                onClick = {
                                    if (bouncerMode) {
                                        if (isBouncerSelectable) {
                                            selectedBouncerIds = if (a.id in selectedBouncerIds) {
                                                selectedBouncerIds - a.id
                                            } else {
                                                selectedBouncerIds + a.id
                                            }
                                        }
                                    } else if (conferenceSelectMode) {
                                        if (a.id != host.session.selfId) {
                                            selectedConferenceIds = if (a.id in selectedConferenceIds) {
                                                selectedConferenceIds - a.id
                                            } else {
                                                selectedConferenceIds + a.id
                                            }
                                        }
                                    } else if (selectedAvatarId == a.id) {
                                        selectedAvatarId = null
                                        if (moderationAvatarId == a.id) moderationAvatarId = null
                                    } else {
                                        selectedAvatarId = a.id
                                    }
                                },
                                onLongClick = if (!conferenceSelectMode && !bouncerMode) {
                                    {
                                        selectedAvatarId = a.id
                                        moderationAvatarId = if (isModerationOpen) null else a.id
                                    }
                                } else {
                                    null
                                },
                            ),
                    )
                    if (stackStatusBadgesBelow) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = LocalLinkpointDensity.current.screenPadding,
                                    end = LocalLinkpointDensity.current.screenPadding,
                                    bottom = LocalLinkpointDensity.current.rowVerticalPadding,
                                ),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            radarMetricsRow()
                            if (hasStatusBadges) {
                                statusBadgesRow()
                            }
                        }
                    }
                    if (!conferenceSelectMode && !bouncerMode && isSelected) {
                        var moreActionsSheetOpen by remember(a.id) { mutableStateOf(false) }
                        var markPickerExpanded by remember(a.id) { mutableStateOf(false) }
                        val showAvatarOverflowSheet = moreActionsSheetOpen || isModerationOpen
                        val followAction: @Composable (onAfterClick: () -> Unit) -> Unit = { onAfterClick ->
                            val followLabel =
                                if (isFollowingThis) {
                                    stringResource(R.string.social_people_stop)
                                } else {
                                    stringResource(R.string.social_people_follow)
                                }
                            val stoppedFollowingMessage =
                                stringResource(R.string.social_people_stopped_following)
                            ThemedChip(
                                label = followLabel,
                                icon = if (isFollowingThis) LinkpointIcons.Media.Stop else LinkpointIcons.Avatar.Walk,
                                checked = isFollowingThis,
                                enabled = isConnected || isFollowingThis,
                                accent = if (isFollowingThis) contentCs.error else contentCs.primary,
                                accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                    followLabel,
                                    residentDisplayName,
                                    stringResource(R.string.social_people_resident_fallback),
                                ),
                                onClick = {
                                    if (isFollowingThis) {
                                        host.session.stopAutoPilot(stoppedFollowingMessage)
                                    } else {
                                        val _ = runConnectedSessionAction(host.session) {
                                            host.session.startFollowAvatar(a.id, a.name)
                                        }
                                    }
                                    onAfterClick()
                                },
                                modifier = Modifier.testTag("radar_action_follow"),
                            )
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = LocalLinkpointDensity.current.screenPadding, end = LocalLinkpointDensity.current.screenPadding, bottom = LocalLinkpointDensity.current.rowVerticalPadding)
                                .testTag("radar_selected_action_bar"),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            ThemedFlowActionRow(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalSpacing = 6.dp,
                                verticalSpacing = 6.dp,
                            ) {
                                val profileRadarLabel = stringResource(UiComponentsR.string.social_people_profile)
                                ThemedChip(
                                    label = profileRadarLabel,
                                    icon = LinkpointIcons.Status.Info,
                                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                        profileRadarLabel,
                                        residentDisplayName,
                                        stringResource(R.string.social_people_resident_fallback),
                                    ),
                                    onClick = { host.openProfile(a.id, a.name ?: "—") },
                                    modifier = Modifier.testTag("radar_action_profile"),
                                )
                                val imLabel = stringResource(R.string.login_disconnect_chat_tab_im)
                                ThemedChip(
                                    label = imLabel,
                                    icon = LinkpointIcons.Comms.ChatThread,
                                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                        imLabel,
                                        residentDisplayName,
                                        stringResource(R.string.social_people_resident_fallback),
                                    ),
                                    onClick = { host.imTarget.value = a.id to (a.name ?: "—") },
                                    modifier = Modifier.testTag("radar_action_im"),
                                )
                                val trackLabel = stringResource(R.string.radar_object_beacon)
                                ThemedChip(
                                    label = trackLabel,
                                    icon = LinkpointIcons.World.LocationPlace,
                                    checked = isTrackingThis,
                                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                        trackLabel,
                                        residentDisplayName,
                                        stringResource(R.string.social_people_resident_fallback),
                                    ),
                                    onClick = {
                                        if (isTrackingThis) {
                                            host.setActiveBeacon(null)
                                        } else {
                                            host.setActiveBeacon(
                                                WorldBeacon(
                                                    label = residentDisplayName,
                                                    position = Vec3(a.x.toFloat(), a.y.toFloat(), a.z.toFloat()),
                                                    localId = null,
                                                ),
                                            )
                                        }
                                    },
                                    modifier = Modifier.testTag("radar_action_track"),
                                )
                                val teleportLabel = stringResource(FeatureSocialR.string.social_info_teleport)
                                ThemedChip(
                                    label = teleportLabel,
                                    icon = LinkpointIcons.World.LocationPlace,
                                    enabled = isConnected,
                                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                        teleportLabel,
                                        residentDisplayName,
                                        stringResource(R.string.social_people_resident_fallback),
                                    ),
                                    onClick = {
                                        val _ = runConnectedSessionAction(host.session) {
                                            host.session.teleportToAvatar(a.id)
                                        }
                                    },
                                    modifier = Modifier.testTag("radar_action_teleport"),
                                )
                                val offerLabel = stringResource(R.string.social_people_offer_teleport)
                                ThemedChip(
                                    label = offerLabel,
                                    icon = LinkpointIcons.Comms.Send,
                                    enabled = isConnected,
                                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                        offerLabel,
                                        residentDisplayName,
                                        stringResource(R.string.social_people_resident_fallback),
                                    ),
                                    onClick = {
                                        pendingTeleportPrompt = PendingTeleportPrompt(
                                            targetId = a.id,
                                            recipientName = residentDisplayName,
                                            mode = TeleportMessageMode.OFFER,
                                            isFriend = isFriend,
                                        )
                                    },
                                    modifier = Modifier.testTag("radar_action_offer"),
                                )
                                if (isFollowingThis) {
                                    followAction {}
                                }
                                val moreActionsLabel = stringResource(FeatureSocialR.string.tab_more)
                                ThemedChip(
                                    label = moreActionsLabel,
                                    icon = LinkpointIcons.Nav.MoreOverflow,
                                    checked = showAvatarOverflowSheet,
                                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                        moreActionsLabel,
                                        residentDisplayName,
                                        stringResource(R.string.social_people_resident_fallback),
                                    ),
                                    onClick = { moreActionsSheetOpen = true },
                                    modifier = Modifier.testTagForPersonId("radar_action_more", a.id),
                                )
                            }
                            if (showAvatarOverflowSheet) {
                                @OptIn(ExperimentalMaterial3Api::class)
                                val avatarSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                                val dismissAvatarSheet: () -> Unit = {
                                    moreActionsSheetOpen = false
                                    markPickerExpanded = false
                                    if (moderationAvatarId == a.id) {
                                        moderationAvatarId = null
                                    }
                                }
                                @OptIn(ExperimentalMaterial3Api::class)
                                ThemedBottomSheet(
                                    title = residentDisplayName,
                                    onDismissRequest = dismissAvatarSheet,
                                    sheetState = avatarSheetState,
                                    archetype = AdaptiveSheetArchetype.CONTENT_READER,
                                    onClose = dismissAvatarSheet,
                                    closeTestTag = "radar_avatar_overflow_close",
                                    modifier = Modifier.testTagForPersonId("radar_avatar_overflow_sheet", a.id),
                                ) {
                                    var avatarSecondaryExpanded by remember(a.id) {
                                        mutableStateOf(DEFAULT_RADAR_SECONDARY_ACTIONS_EXPANDED)
                                    }
                                    var avatarModerationExpanded by remember(a.id) {
                                        mutableStateOf(DEFAULT_RADAR_MODERATION_EXPANDED)
                                    }
                                    Column(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                                    ) {
                                        ThemedAccordionSection(
                                            title = stringResource(R.string.radar_overflow_secondary_actions),
                                            expanded = avatarSecondaryExpanded,
                                            onToggle = { avatarSecondaryExpanded = !avatarSecondaryExpanded },
                                            modifier = Modifier.testTagForPersonId("radar_avatar_overflow_secondary_toggle", a.id),
                                        ) {
                                            ThemedFlowActionRow(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalSpacing = 6.dp,
                                                verticalSpacing = 6.dp,
                                            ) {
                                                val requestLabel = stringResource(R.string.social_people_request)
                                                ThemedChip(
                                                    label = requestLabel,
                                                    icon = LinkpointIcons.Comms.Send,
                                                    enabled = isConnected,
                                                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                        requestLabel,
                                                        residentDisplayName,
                                                        stringResource(R.string.social_people_resident_fallback),
                                                    ),
                                                    onClick = {
                                                        pendingTeleportPrompt = PendingTeleportPrompt(
                                                            targetId = a.id,
                                                            recipientName = residentDisplayName,
                                                            mode = TeleportMessageMode.REQUEST,
                                                            isFriend = isFriend,
                                                        )
                                                        dismissAvatarSheet()
                                                    },
                                                    modifier = Modifier.testTag("radar_action_request"),
                                                )
                                                if (!isFollowingThis) {
                                                    followAction(dismissAvatarSheet)
                                                }
                                                val lookAtLabel = stringResource(R.string.social_people_look_at)
                                                ThemedChip(
                                                    label = lookAtLabel,
                                                    icon = LinkpointIcons.World.FocusCamera,
                                                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                        lookAtLabel,
                                                        residentDisplayName,
                                                        stringResource(R.string.social_people_resident_fallback),
                                                    ),
                                                    onClick = {
                                                        host.focusCameraTarget.value = buildResidentCameraFocusTarget(
                                                            scene = host.session.scene,
                                                            residentId = a.id,
                                                            fallbackX = a.x.toFloat(),
                                                            fallbackY = a.y.toFloat(),
                                                            fallbackZ = a.z.toFloat(),
                                                            displayName = residentDisplayName,
                                                        )
                                                        dismissAvatarSheet()
                                                    },
                                                    modifier = Modifier.testTag("radar_action_lookat"),
                                                )
                                                val walkToLabel = stringResource(R.string.social_people_walk_to)
                                                ThemedChip(
                                                    label = walkToLabel,
                                                    icon = LinkpointIcons.Avatar.Walk,
                                                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                        walkToLabel,
                                                        residentDisplayName,
                                                        stringResource(R.string.social_people_resident_fallback),
                                                    ),
                                                    onClick = {
                                                        host.session.startAutoPilotTo(
                                                            a.x.toFloat(),
                                                            a.y.toFloat(),
                                                            a.z.toFloat(),
                                                            label = a.name ?: residentFallback,
                                                        )
                                                        dismissAvatarSheet()
                                                    },
                                                    modifier = Modifier.testTag("radar_action_walk"),
                                                )
                                                val friendActionLabel = if (isFriend) {
                                                    stringResource(R.string.social_people_unfriend)
                                                } else {
                                                    stringResource(UiComponentsR.string.social_profile_extras_add_friend)
                                                }
                                                ThemedChip(
                                                    label = friendActionLabel,
                                                    icon = if (isFriend) LinkpointIcons.Avatar.RemoveBlock else LinkpointIcons.Avatar.AddFriend,
                                                    enabled = isConnected,
                                                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                        friendActionLabel,
                                                        residentDisplayName,
                                                        stringResource(R.string.social_people_resident_fallback),
                                                    ),
                                                    onClick = {
                                                        if (isFriend) {
                                                            confirmRemoveFriendId = a.id to (a.name ?: residentFallback)
                                                        } else {
                                                            val _ = runConnectedSessionAction(host.session) {
                                                                host.session.sendFriendRequest(a.id)
                                                            }
                                                        }
                                                        dismissAvatarSheet()
                                                    },
                                                    modifier = Modifier.testTag("radar_action_friend"),
                                                )
                                                val callingCardLabel = stringResource(FeatureSocialR.string.social_profile_offer_calling_card)
                                                ThemedChip(
                                                    label = callingCardLabel,
                                                    icon = LinkpointIcons.Avatar.ContactCard,
                                                    enabled = isConnected,
                                                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                        callingCardLabel,
                                                        residentDisplayName,
                                                        stringResource(R.string.social_people_resident_fallback),
                                                    ),
                                                    onClick = {
                                                        val _ = runConnectedSessionAction(host.session) {
                                                            host.session.offerCallingCard(a.id)
                                                        }
                                                        dismissAvatarSheet()
                                                    },
                                                    modifier = Modifier.testTag("radar_action_calling_card"),
                                                )
                                                val payRadarLabel = stringResource(UiComponentsR.string.social_people_pay_l)
                                                ThemedChip(
                                                    label = payRadarLabel,
                                                    icon = LinkpointIcons.World.PayLinden,
                                                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                        payRadarLabel,
                                                        residentDisplayName,
                                                        stringResource(R.string.social_people_resident_fallback),
                                                    ),
                                                    onClick = {
                                                        host.openPaymentModal(PaymentTarget.Resident(a.id, a.name ?: "—"))
                                                        dismissAvatarSheet()
                                                    },
                                                    modifier = Modifier.testTag("radar_action_pay"),
                                                )
                                                val markLabel = stringResource(R.string.world_minimap_mark)
                                                ThemedChip(
                                                    label = markLabel,
                                                    icon = LinkpointIcons.System.ThemeStudio,
                                                    active = markPickerExpanded || activeMarkColor != null,
                                                    checked = markPickerExpanded,
                                                    accent = contentCs.primary,
                                                    accessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                                                        markLabel,
                                                        residentDisplayName,
                                                        stringResource(R.string.social_people_resident_fallback),
                                                    ),
                                                    onClick = { markPickerExpanded = !markPickerExpanded },
                                                    modifier = Modifier.testTag("radar_action_mark"),
                                                )
                                            }
                                            if (markPickerExpanded) {
                                                RadarAvatarMarkPickerBlock(
                                                    activeMarkColor = activeMarkColor,
                                                    onSelectColor = { host.setAvatarMarkColor(a.id, it) },
                                                    onClearColor = { host.clearAvatarMarkColor(a.id) },
                                                    testTagPrefix = "radar_mark",
                                                )
                                            }
                                        }
                                        RadarAvatarOverflowModerationSection(
                                            host = host,
                                            uiState = uiState,
                                            a = a,
                                            blocked = blocked,
                                            residentDisplayName = residentDisplayName,
                                            isConnected = isConnected,
                                            canModerateLand = canModerateLand,
                                            canModerateParcelAvatars = canModerateParcelAvatars,
                                            canManageEstate = canManageEstate,
                                            expanded = avatarModerationExpanded,
                                            onToggle = { avatarModerationExpanded = !avatarModerationExpanded },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RadarAvatarMarkPickerBlock(
    activeMarkColor: MiniMapMarkColor?,
    onSelectColor: (MiniMapMarkColor) -> Unit,
    onClearColor: () -> Unit,
    testTagPrefix: String,
) {
    AvatarMarkColorPickerStrip(
        selectedColor = activeMarkColor,
        onSelectColor = onSelectColor,
        onClearColor = onClearColor,
        testTagPrefix = testTagPrefix,
        embeddedInAccordion = true,
    )
}

private fun resolveWatchlistThreatAccentColor(
    tier: SafetyWatchlistTier?,
    colorScheme: ColorScheme,
): Color? = when (tier) {
    SafetyWatchlistTier.BAN_ON_SIGHT,
    SafetyWatchlistTier.HOSTILE,
    -> colorScheme.error

    SafetyWatchlistTier.WATCH -> colorScheme.secondary

    null -> null
}

@Composable
private fun RadarAvatarLeadingMarker(
    avatarId: UUID,
    bouncerMode: Boolean,
    isBouncerSelectable: Boolean,
    isBouncerSelected: Boolean,
    conferenceSelectMode: Boolean,
    isConferenceSelected: Boolean,
    markerKind: RadarMarkerKind,
    markerTint: Color,
    blocked: Boolean,
) {
    val contentCs = MaterialTheme.colorScheme
    if (bouncerMode && isBouncerSelectable) {
        Icon(
            imageVector = if (isBouncerSelected) {
                LinkpointIcons.Status.CheckCircle
            } else {
                LinkpointIcons.Status.RadioUnchecked
            },
            contentDescription = null,
            tint = if (isBouncerSelected) contentCs.error else contentCs.onSurfaceVariant,
            modifier = Modifier.testTagForPersonId("radar_bouncer_checkbox", avatarId),
        )
    } else if (!bouncerMode && conferenceSelectMode) {
        Icon(
            imageVector = if (isConferenceSelected) {
                LinkpointIcons.Status.CheckCircle
            } else {
                LinkpointIcons.Status.RadioUnchecked
            },
            contentDescription = null,
            tint = if (isConferenceSelected) contentCs.primary else contentCs.onSurfaceVariant,
        )
    } else {
        ThemedSurface(
            role = ThemedSurfaceRole.BADGE,
            shape = LocalLinkpointLook.current.badgeShape,
            containerColor = contentCs.themedSurfaceTint(markerTint, alpha = 0.14f),
            borderColor = contentCs.themedBorderTint(markerTint, alpha = 0.45f),
            modifier = Modifier.size(36.dp),
        ) {
            val badgeCs = MaterialTheme.colorScheme
            Box(contentAlignment = Alignment.Center) {
                RadarMarkerIcon(
                    kind = markerKind,
                    color = markerTint,
                    outlineColor = if (!bouncerMode && blocked) badgeCs.error else badgeCs.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun RadarAvatarOverflowModerationSection(
    host: ViewerHost,
    uiState: RadarUiState,
    a: NearbyAvatar,
    blocked: Boolean,
    residentDisplayName: String,
    isConnected: Boolean,
    canModerateLand: Boolean,
    canModerateParcelAvatars: Boolean,
    canManageEstate: Boolean,
    expanded: Boolean,
    onToggle: () -> Unit,
) {
    ThemedAccordionSection(
        title = stringResource(R.string.radar_moderation_avatar_header),
        expanded = expanded,
        onToggle = onToggle,
        isDanger = true,
        modifier = Modifier.testTagForPersonId("radar_avatar_overflow_moderation_toggle", a.id),
    ) {
        RadarAvatarModerationPanel(
            host = host,
            uiState = uiState,
            a = a,
            blocked = blocked,
            isModerationOpen = true,
            residentDisplayName = residentDisplayName,
            isConnected = isConnected,
            canModerateLand = canModerateLand,
            canModerateParcelAvatars = canModerateParcelAvatars,
            canManageEstate = canManageEstate,
        )
    }
}
