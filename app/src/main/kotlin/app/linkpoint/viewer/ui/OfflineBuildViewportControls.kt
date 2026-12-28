package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.world.DressingRoomLightingPreset

private fun buildStudioLightingPresetLabelRes(preset: DressingRoomLightingPreset): Int = when (preset) {
    DressingRoomLightingPreset.SOFT_STUDIO -> R.string.offline_dressing_room_light_soft_studio
    DressingRoomLightingPreset.WARM_PORTRAIT -> R.string.offline_dressing_room_light_warm_portrait
    DressingRoomLightingPreset.RIM_DRAMA -> R.string.offline_dressing_room_light_rim_drama
    DressingRoomLightingPreset.NEUTRAL_DAYLIGHT -> R.string.offline_dressing_room_light_neutral_daylight
}

@Composable
internal fun OfflineBuildViewportFallbackCard(
    primCount: Int,
    selectedCount: Int,
    fillHeight: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val density = LocalLinkpointLook.current.densityTokens
    ThemedCard(
        modifier = (if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
            .testTag("offline_build_viewport_fallback_card"),
    ) {
        Column(
            modifier = (if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
                .verticalScroll(rememberScrollState())
                .padding(density.cardPadding),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = stringResource(R.string.offline_build_studio_viewport_fallback_title),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.offline_build_studio_viewport_fallback_body),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                maxLines = if (app.linkpoint.viewer.theme.currentEffectiveFontScale() >= COMPACT_FONT_SCALE_BREAKPOINT) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = pluralStringResource(
                    R.plurals.offline_build_studio_prim_count,
                    primCount,
                    primCount,
                    selectedCount,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = cs.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
internal fun OfflineBuildViewportControlBar(
    hasSelection: Boolean,
    lightingPreset: DressingRoomLightingPreset,
    is2DMode: Boolean,
    onResetCamera: () -> Unit,
    onFocusSelection: () -> Unit,
    onSelectLightingPreset: (DressingRoomLightingPreset) -> Unit,
    onToggle2DMode: () -> Unit,
    editLinkedEnabled: Boolean = false,
    multiSelectEnabled: Boolean = false,
    onToggleEditLinked: ((Boolean) -> Unit)? = null,
    onToggleMultiSelect: ((Boolean) -> Unit)? = null,
    canInspectInAr: Boolean = false,
    onInspectInAr: (() -> Unit)? = null,
) {
    var lightingMenuExpanded by remember { mutableStateOf(false) }
    val resetCd = stringResource(R.string.offline_build_studio_viewport_reset_cd)
    val focusCd = stringResource(R.string.offline_build_studio_viewport_focus_cd)
    val lightingCd = stringResource(R.string.offline_build_studio_viewport_lighting_cd)
    val inspectArCd = stringResource(R.string.ar_inspector_launch_build_studio_cd)
    val toggleModeCd = stringResource(
        if (is2DMode) {
            R.string.offline_build_studio_viewport_mode_3d_cd
        } else {
            R.string.offline_build_studio_viewport_mode_2d_cd
        },
    )

    LinkpointHorizontalScrollStrip(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("offline_build_viewport_controls"),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedChip(
            label = stringResource(R.string.offline_build_studio_viewport_reset),
            icon = LinkpointIcons.Action.Refresh,
            selected = false,
            onClick = onResetCamera,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .semantics { contentDescription = resetCd }
                .testTag("offline_build_viewport_reset_camera"),
        )
        ThemedChip(
            label = stringResource(R.string.offline_build_studio_viewport_focus),
            icon = LinkpointIcons.World.TargetCrosshair,
            selected = false,
            enabled = hasSelection,
            onClick = onFocusSelection,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .semantics { contentDescription = focusCd }
                .testTag("offline_build_viewport_focus_selection"),
        )
        Box {
            ThemedChip(
                label = stringResource(buildStudioLightingPresetLabelRes(lightingPreset)),
                icon = LinkpointIcons.World.EnvironmentSun,
                selected = lightingMenuExpanded,
                onClick = { lightingMenuExpanded = true },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { contentDescription = lightingCd }
                    .testTag("offline_build_viewport_lighting_preset"),
            )
            ThemedDropdownMenu(
                expanded = lightingMenuExpanded,
                onDismissRequest = { lightingMenuExpanded = false },
            ) {
                DressingRoomLightingPreset.entries.forEach { preset ->
                    ThemedDropdownMenuItem(
                        text = { Text(stringResource(buildStudioLightingPresetLabelRes(preset))) },
                        onClick = {
                            onSelectLightingPreset(preset)
                            lightingMenuExpanded = false
                        },
                        modifier = Modifier.testTag("offline_build_viewport_lighting_${preset.name.lowercase()}"),
                    )
                }
            }
        }
        ThemedChip(
            label = stringResource(
                if (is2DMode) {
                    R.string.offline_build_studio_viewport_mode_2d
                } else {
                    R.string.offline_build_studio_viewport_mode_3d
                },
            ),
            icon = LinkpointIcons.Layout.Layers,
            selected = !is2DMode,
            onClick = onToggle2DMode,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .semantics { contentDescription = toggleModeCd }
                .testTag("offline_build_viewport_toggle_mode"),
        )
        if (onToggleEditLinked != null) {
            ThemedChip(
                label = stringResource(R.string.world_build_studio_edit_linked),
                icon = LinkpointIcons.Action.LinkSlurl,
                checked = editLinkedEnabled,
                onClick = { onToggleEditLinked(!editLinkedEnabled) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_build_edit_linked_toggle"),
            )
        }
        if (onToggleMultiSelect != null) {
            ThemedChip(
                label = stringResource(R.string.world_build_studio_multi_select),
                icon = LinkpointIcons.Action.SelectChecked,
                checked = multiSelectEnabled,
                onClick = { onToggleMultiSelect(!multiSelectEnabled) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("offline_build_multi_select_toggle"),
            )
        }
        if (onInspectInAr != null) {
            ThemedChip(
                label = stringResource(R.string.ar_inspector_launch_build_studio),
                icon = LinkpointIcons.Media.Camera,
                selected = false,
                enabled = canInspectInAr,
                onClick = onInspectInAr,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics { contentDescription = inspectArCd }
                    .testTag("offline_build_viewport_inspect_ar"),
            )
        }
    }
}

@Composable
internal fun OfflineBuildStudioEditLinkedBarHost(
    state: OfflineBuildStudioState,
    selectedPrim: SimObject?,
    runGuardedAction: (() -> Unit) -> Unit,
) {
    if (selectedPrim == null) return
    val linksetMembers = remember(selectedPrim.localId, state.revision) {
        state.scene.linksetMembers(selectedPrim)
    }
    if (linksetMembers.size >= 2) {
        BuildStudioEditLinkedBar(
            liveSelectedObject = selectedPrim,
            linksetMembers = linksetMembers,
            editLinkedEnabled = state.editLinkedEnabled,
            onToggleEditLinked = { enabled ->
                runGuardedAction { state.toggleEditLinked(enabled) }
            },
            onSelectObject = { next ->
                runGuardedAction { state.selectPrim(next.localId) }
            },
        )
    }
}
