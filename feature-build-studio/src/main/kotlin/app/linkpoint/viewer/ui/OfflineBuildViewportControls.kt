package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.viewerPluralStringResource
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.world.DressingRoomLightingPreset

private fun buildStudioLightingPresetLabelRes(preset: DressingRoomLightingPreset): Int = when (preset) {
    DressingRoomLightingPreset.SOFT_STUDIO -> ViewerResourceBridge.stringResByName("offline_dressing_room_light_soft_studio", "Soft Studio")
    DressingRoomLightingPreset.WARM_PORTRAIT -> ViewerResourceBridge.stringResByName("offline_dressing_room_light_warm_portrait", "Warm Portrait")
    DressingRoomLightingPreset.RIM_DRAMA -> ViewerResourceBridge.stringResByName("offline_dressing_room_light_rim_drama", "Rim Drama")
    DressingRoomLightingPreset.NEUTRAL_DAYLIGHT -> ViewerResourceBridge.stringResByName("offline_dressing_room_light_neutral_daylight", "Daylight")
}

@Composable
fun OfflineBuildViewportFallbackCard(
    primCount: Int,
    selectedCount: Int,
    fillHeight: Boolean = true,
) {
    ThemedCard(
        modifier = (if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
            .testTag("offline_build_viewport_fallback_card"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = (if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth())
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = viewerStringResource("offline_build_studio_viewport_fallback_title", "2D Inspector Mode"),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = contentCs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = viewerStringResource("offline_build_studio_viewport_fallback_body", "3D preview is paused or unavailable on this device. Numeric Object, Texture, and Align controls remain fully active."),
                style = MaterialTheme.typography.bodySmall,
                color = contentCs.onSurfaceVariant,
                maxLines = if (app.linkpoint.viewer.theme.currentEffectiveFontScale() >= COMPACT_FONT_SCALE_BREAKPOINT) 1 else 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = viewerPluralStringResource(
                    "offline_build_studio_prim_count",
                    "%1\$d prim · %2\$d selected",
                    "%1\$d prims · %2\$d selected",
                    primCount,
                    primCount,
                    selectedCount,
                ),
                style = MaterialTheme.typography.labelSmall,
                color = contentCs.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun OfflineBuildViewportControlBar(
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
    val resetCd = viewerStringResource("offline_build_studio_viewport_reset_cd", "Reset 3D viewport camera")
    val focusCd = viewerStringResource("offline_build_studio_viewport_focus_cd", "Focus camera on selected prims")
    val lightingCd = viewerStringResource("offline_build_studio_viewport_lighting_cd", "Choose studio lighting preset")
    val inspectArCd = viewerStringResource("ar_inspector_launch_build_studio_cd", "Inspect build linkset in AR at tabletop or true scale")
    val toggleModeCd = stringResource(
        if (is2DMode) {
            ViewerResourceBridge.stringResByName("offline_build_studio_viewport_mode_3d_cd", "Switch viewport to 3D preview mode")
        } else {
            ViewerResourceBridge.stringResByName("offline_build_studio_viewport_mode_2d_cd", "Switch viewport to 2D inspector mode")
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
            label = viewerStringResource("offline_build_studio_viewport_reset", "Reset View"),
            icon = LinkpointIcons.Action.Refresh,
            selected = false,
            onClick = onResetCamera,
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .semantics { contentDescription = resetCd }
                .testTag("offline_build_viewport_reset_camera"),
        )
        ThemedChip(
            label = viewerStringResource("offline_build_studio_viewport_focus", "Focus"),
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
                    ViewerResourceBridge.stringResByName("offline_build_studio_viewport_mode_2d", "2D")
                } else {
                    ViewerResourceBridge.stringResByName("offline_build_studio_viewport_mode_3d", "3D")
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
                label = viewerStringResource("world_build_studio_edit_linked", "Edit linked"),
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
                label = viewerStringResource("world_build_studio_multi_select", "Multi-select"),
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
                label = viewerStringResource("ar_inspector_launch_build_studio", "Inspect in AR"),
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
