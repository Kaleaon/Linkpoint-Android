package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointPackGeometry
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveHudOverlayBadgeColors
import app.linkpoint.viewer.world.HudTapMacro
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Optional collapsible floating bottom bar of pinned one-tap HUD macro shortcut chips.
 *
 * Matches the approved Stitch design: a single-row translucent pill bar with one-tap macro chips
 * (e.g., "AO Sit", "Alpha: Feet", "Smile"), a "+" record-macro button, and a collapse toggle.
 */
@Composable
fun HudMacroStripOverlay(
    macros: List<HudTapMacro>,
    canShowHuds: Boolean,
    recordModeEnabled: Boolean,
    onTriggerMacro: (HudTapMacro) -> Unit,
    onToggleRecordMode: () -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val scaleTokens = computeSecondaryHudOverlayScaleTokens(
        scale = scale,
        baseIconSize = 20.dp,
        minMetadataDp = LocalLinkpointPackGeometry.current.minMetadataDp,
    )
    val clampedScale = scaleTokens.clampedScale
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val densityTokens = look.densityTokens
    val spacing = densityTokens.listSpacing * clampedScale
    val buttonMinSize = scaleTokens.touchTargetMinSize
    val iconSize = scaleTokens.iconSize
    val labelTextStyle = scaleTokens.scaleTextStyle(MaterialTheme.typography.labelMedium)
    val recordCd = stringResource(FeatureWorldToolsR.string.world_hud_macro_record_cd)
    val collapseCd = stringResource(FeatureWorldToolsR.string.world_hud_macro_strip_collapse_cd)

    val stripColors = resolveHudOverlayBadgeColors(
        look = look,
        colorScheme = cs,
        extra = lp,
        preferredContentColor = cs.onSurfaceVariant,
        glassEnabled = glassEnabled,
    )
    ThemedSurface(
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        containerColor = stripColors.containerColor,
        contentColor = stripColors.contentColor,
        shape = look.chipShape,
        borderColor = stripColors.borderColor,
        modifier = modifier
            .widthIn(max = 380.dp * clampedScale)
            .testTag("world_hud_macro_strip"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(spacing),
            modifier = Modifier.padding(
                horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding * clampedScale,
                vertical = LocalLinkpointDensity.current.microSpacing * clampedScale,
            ),
        ) {
            if (macros.isEmpty()) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_hud_macro_record_hint),
                    style = labelTextStyle,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding * clampedScale)
                        .testTag("world_hud_macro_strip_hint"),
                )
            } else {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                    contentPadding = PaddingValues(horizontal = 2.dp * clampedScale),
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .testTag("world_hud_macro_strip_list"),
                ) {
                    items(macros, key = { it.id }) { macro ->
                        ThemedChip(
                            onClick = { onTriggerMacro(macro) },
                            enabled = canShowHuds,
                            label = {
                                Text(
                                    text = macro.label,
                                    style = labelTextStyle,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = buttonMinSize)
                                .testTag("world_hud_macro_chip_${macro.id}"),
                        )
                    }
                }
            }

            ThemedIconButton(
                onClick = onToggleRecordMode,
                enabled = canShowHuds,
                checked = recordModeEnabled,
                modifier = Modifier
                    .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                    .testTag("world_hud_macro_strip_add"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Add,
                    contentDescription = recordCd,
                    modifier = Modifier.size(iconSize),
                )
            }

            ThemedIconButton(
                onClick = onCollapse,
                modifier = Modifier
                    .defaultMinSize(minWidth = buttonMinSize, minHeight = buttonMinSize)
                    .testTag("world_hud_macro_strip_collapse"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Nav.ChevronDown,
                    contentDescription = collapseCd,
                    modifier = Modifier.size(iconSize),
                )
            }
        }
    }
}
