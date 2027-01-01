package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.HudToolbarActionIds
import app.linkpoint.viewer.data.HudToolbarDisplayMode
import app.linkpoint.viewer.data.HudToolbarDockEdge
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Shared toolbar action chip rendered in Bottom, Left, and Right HUD docks.
 *
 * Enforces a minimum 48.dp touch target, localized TalkBack label (including in
 * [HudToolbarDisplayMode.ICONS_ONLY] mode), active-state highlighting, and a long-press
 * [HudToolbarButtonContextMenu].
 */
@Composable
fun HudToolbarCatalogChip(
    spec: HudToolbarActionSpec,
    edge: HudToolbarDockEdge,
    displayMode: HudToolbarDisplayMode,
    active: Boolean,
    enabled: Boolean,
    recessed: Boolean,
    minHeight: Dp,
    onClick: () -> Unit,
    onRemoveButton: () -> Unit,
    onOpenToolbarButtons: () -> Unit,
    onSelectDisplayMode: (HudToolbarDisplayMode) -> Unit,
    modifier: Modifier = Modifier,
    contentDescriptionOverride: String? = null,
    stateDescription: String? = null,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val label = stringResource(spec.labelRes)
    val contentDesc = contentDescriptionOverride ?: stringResource(spec.contentDescriptionRes)
    val longPressLabel = stringResource(FeatureWorldToolsR.string.hud_toolbar_long_press_hint)
    val showLabel = displayMode == HudToolbarDisplayMode.ICONS_AND_LABELS

    Box {
        ThemedHudChip(
            label = label,
            icon = spec.icon,
            onClick = onClick,
            onLongClick = { menuExpanded = true },
            onLongClickLabel = longPressLabel,
            showLabel = showLabel,
            selected = active,
            enabled = enabled,
            contentDescription = contentDesc,
            stateDescription = stateDescription,
            recessed = recessed,
            allowHairlineTab = false,
            scale = scale,
            modifier = modifier
                .defaultMinSize(
                    minWidth = HUD_MIN_TOUCH_TARGET,
                    minHeight = minHeight.coerceAtLeast(HUD_MIN_TOUCH_TARGET),
                )
                .testTag("world_toolbar_${edge.key}_${spec.id}"),
        )
        HudToolbarButtonContextMenu(
            expanded = menuExpanded,
            edge = edge,
            actionId = spec.id,
            currentDisplayMode = displayMode,
            onDismiss = { menuExpanded = false },
            onRemoveButton = onRemoveButton,
            onOpenToolbarButtons = onOpenToolbarButtons,
            onSelectDisplayMode = onSelectDisplayMode,
        )
    }
}

/**
 * Optional vertical edge dock rail (Left or Right) rendered inside [WorldHudToolbarDockSlot].
 *
 * Enforces bounded height/width and vertical scroll overflow so custom rails never obscure the
 * center 3D viewport on narrow phones, while preserving 48.dp touch targets and TalkBack labels.
 */
@Composable
fun WorldHudSideToolbarDockRail(
    edge: HudToolbarDockEdge,
    buttonIds: List<String>,
    displayMode: HudToolbarDisplayMode,
    activeIndicators: HudToolbarActiveIndicators,
    enabled: Boolean,
    recessed: Boolean,
    maxRailHeightDp: Dp,
    maxRailWidthDp: Dp,
    onDispatchAction: (String) -> Unit,
    onRemoveButton: (String) -> Unit,
    onOpenToolbarButtons: () -> Unit,
    onSelectDisplayMode: (HudToolbarDisplayMode) -> Unit,
    modifier: Modifier = Modifier,
    sideToolbarScale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
    movementActionState: HudMovementActionState? = null,
) {
    val specs = remember(buttonIds) {
        buttonIds.mapNotNull { HudToolbarActionCatalog.findById(it) }
    }
    val visibleSpecs = specs.filter { spec ->
        !(spec.id == HudToolbarActionIds.CORE_FLY && movementActionState != null && !movementActionState.flyVisible)
    }
    if (visibleSpecs.isEmpty()) return

    val rlvaLockedState = stringResource(ViewerResourceBridge.stringResByName("world_rlva_locked_state", "Locked by RLVa"))
    val postureExpandedState = stringResource(ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded"))
    val postureCollapsedState = stringResource(ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed"))
    val flyParcelRestrictedCd = stringResource(
        ViewerResourceBridge.stringResByName("world_fly_parcel_restricted_cd", "Fly (parcel restricts flying)"),
    )

    val baseSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val scaledMetrics = computeWorldSideToolbarScaledMetrics(
        displayMode = displayMode,
        sideToolbarScale = sideToolbarScale,
        maxRailWidthDp = maxRailWidthDp,
        baseSpacingDp = baseSpacing,
    )
    val horizontalAlignment = if (edge == HudToolbarDockEdge.LEFT) {
        Alignment.Start
    } else {
        Alignment.End
    }

    Column(
        modifier = modifier
            .heightIn(max = maxRailHeightDp.coerceAtLeast(HUD_MIN_TOUCH_TARGET))
            .widthIn(max = scaledMetrics.effectiveMaxWidthDp)
            .verticalScroll(rememberScrollState())
            .testTag("world_toolbar_rail_${edge.key}"),
        horizontalAlignment = horizontalAlignment,
        verticalArrangement = Arrangement.spacedBy(scaledMetrics.itemSpacingDp),
    ) {
        for (spec in visibleSpecs) {
            val actionEnabled = when (spec.id) {
                HudToolbarActionIds.CORE_POSTURE -> enabled && (movementActionState?.postureEnabled ?: true)
                HudToolbarActionIds.CORE_SIT -> enabled && (movementActionState?.sitEnabled ?: true)
                HudToolbarActionIds.CORE_FLY -> enabled && (movementActionState?.flyEnabled ?: true)
                else -> enabled
            }
            val actionStateDescription = when (spec.id) {
                HudToolbarActionIds.CORE_POSTURE -> if (activeIndicators.postureExpanded) postureExpandedState else postureCollapsedState
                HudToolbarActionIds.CORE_SIT -> if (movementActionState?.sitRlvaLocked == true) rlvaLockedState else null
                HudToolbarActionIds.CORE_FLY -> if (movementActionState?.flyRlvaLocked == true) rlvaLockedState else null
                else -> null
            }
            val actionContentDescription = when (spec.id) {
                HudToolbarActionIds.CORE_FLY -> if (movementActionState?.parcelAllowsFly == false) flyParcelRestrictedCd else null
                else -> null
            }
            HudToolbarCatalogChip(
                spec = spec,
                edge = edge,
                displayMode = scaledMetrics.effectiveDisplayMode,
                active = HudToolbarActionCatalog.isActionActive(spec.id, activeIndicators),
                enabled = actionEnabled,
                recessed = recessed,
                minHeight = scaledMetrics.chipMinHeightDp,
                onClick = { onDispatchAction(spec.id) },
                onRemoveButton = { onRemoveButton(spec.id) },
                onOpenToolbarButtons = onOpenToolbarButtons,
                onSelectDisplayMode = onSelectDisplayMode,
                contentDescriptionOverride = actionContentDescription,
                stateDescription = actionStateDescription,
                scale = sideToolbarScale,
            )
        }
    }
}
