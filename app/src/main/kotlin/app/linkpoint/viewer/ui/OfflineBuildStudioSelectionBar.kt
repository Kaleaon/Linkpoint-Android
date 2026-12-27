package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow

/**
 * Local scene prim selector chip strip paired with [BuildStudioEditLinkedBar] for multi-prim
 * linksets in [OfflineBuildStudioScreen].
 */
@Composable
internal fun OfflineBuildStudioSelectionBar(
    state: OfflineBuildStudioState,
    prims: List<SimObject>,
    selectedPrim: SimObject?,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointDensity.current
    val linksetMembers =
        remember(selectedPrim?.localId, selectedPrim?.parentId, state.revision) {
            if (selectedPrim == null) {
                emptyList()
            } else {
                state.scene.linksetMembers(selectedPrim)
            }
        }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.sectionSpacing),
    ) {
        if (prims.isEmpty()) {
            ThemedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_build_empty_scene"),
            ) {
                Text(
                    text = stringResource(R.string.offline_build_studio_empty_scene),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                )
            }
        } else {
            ThemedFlowActionRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_build_prim_list"),
                horizontalSpacing = 6.dp,
            ) {
                for (prim in prims) {
                    val isSelected = prim.localId in state.selectedLocalIds
                    val presetLabel = stringResource(OfflinePrimShapePreset.fromParams(prim.params).labelRes)
                    ThemedChip(
                        selected = isSelected,
                        onClick = { state.handleViewportPick(prim.localId) },
                        label = {
                            Text(
                                text = "#${prim.localId} · $presetLabel",
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("offline_build_prim_chip_${prim.localId}"),
                    )
                }
            }
        }

        if (selectedPrim != null && linksetMembers.size >= 2) {
            BuildStudioEditLinkedBar(
                liveSelectedObject = selectedPrim,
                linksetMembers = linksetMembers,
                editLinkedEnabled = state.editLinkedEnabled,
                onToggleEditLinked = { enabled -> state.toggleEditLinked(enabled) },
                onSelectObject = { next -> state.selectPrim(next.localId) },
            )
        }
    }
}
