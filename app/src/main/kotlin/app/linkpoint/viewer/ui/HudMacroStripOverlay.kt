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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.world.HudTapMacro

/**
 * Optional collapsible floating bottom bar of pinned one-tap HUD macro shortcut chips.
 *
 * Matches the approved Stitch design: a single-row translucent pill bar with one-tap macro chips
 * (e.g., "AO Sit", "Alpha: Feet", "Smile"), a "+" record-macro button, and a collapse toggle.
 */
@Composable
internal fun HudMacroStripOverlay(
    macros: List<HudTapMacro>,
    canShowHuds: Boolean,
    recordModeEnabled: Boolean,
    onTriggerMacro: (HudTapMacro) -> Unit,
    onToggleRecordMode: () -> Unit,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val recordCd = stringResource(R.string.world_hud_macro_record_cd)
    val collapseCd = stringResource(R.string.world_hud_macro_strip_collapse_cd)

    val stripContainerColor = cs.hudOverlaySurface(look)
    ThemedSurface(
        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
        containerColor = stripContainerColor,
        shape = look.chipShape,
        borderColor = cs.hudOverlayBorderColor(
            look = look,
            surfaceBackground = stripContainerColor,
        ),
        modifier = modifier
            .widthIn(max = 380.dp)
            .testTag("world_hud_macro_strip"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 4.dp),
        ) {
            if (macros.isEmpty()) {
                Text(
                    text = stringResource(R.string.world_hud_macro_record_hint),
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding)
                        .testTag("world_hud_macro_strip_hint"),
                )
            } else {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                    contentPadding = PaddingValues(horizontal = 2.dp),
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
                                    style = MaterialTheme.typography.labelMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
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
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_hud_macro_strip_add"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Add,
                    contentDescription = recordCd,
                    modifier = Modifier.size(20.dp),
                )
            }

            ThemedIconButton(
                onClick = onCollapse,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("world_hud_macro_strip_collapse"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Nav.ChevronDown,
                    contentDescription = collapseCd,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}
