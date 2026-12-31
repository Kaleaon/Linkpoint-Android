package app.linkpoint.viewer.ui

import android.os.SystemClock
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraSnapAngle
import app.linkpoint.core.scene.CameraSnapPreset
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveActionButtonGroup
import app.linkpoint.viewer.ui.components.AdaptiveContentActionRow
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedLabeledSlider
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.rememberHapticPerformer
import app.linkpoint.viewer.world.WorldRenderEngine
import kotlin.math.abs
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

private const val CAMERA_ZOOM_STEP_METERS = 1.4f
private const val CAMERA_PITCH_STEP_RADIANS = 0.14f

@Composable
fun WorldCameraControlsSheetContent(
    host: ViewerHost,
    renderer: WorldRenderEngine,
    camMode: CameraMode,
    savedCameraBookmarks: List<CameraBookmark>,
    savedCustomSnap: CameraSnapAngle?,
    onSavedCustomSnapChange: (CameraSnapAngle) -> Unit,
    pitchUpInteraction: MutableInteractionSource,
    pitchDownInteraction: MutableInteractionSource,
    zoomOutInteraction: MutableInteractionSource,
    zoomInInteraction: MutableInteractionSource,
    localHoverHeight: Float,
    inlineCamGfxOverlayVisible: Boolean = false,
    onInlineCamGfxOverlayVisibleChange: ((Boolean) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val performHaptic = rememberHapticPerformer()
    if (onInlineCamGfxOverlayVisibleChange != null) {
        ThemedSwitchRow(
            title = stringResource(ViewerResourceBridge.stringResByName("hud_visibility_inline_cam_gfx_title", "Inline CAM / GFX Strip")),
            summary = stringResource(ViewerResourceBridge.stringResByName("hud_visibility_inline_cam_gfx_summary", "Quick camera preset and graphics readout strip")),
            checked = inlineCamGfxOverlayVisible,
            onCheckedChange = { enabled ->
                performHaptic(HapticEffect.CHIP_TAP)
                onInlineCamGfxOverlayVisibleChange(enabled)
            },
            modifier = Modifier.testTag("world_cam_inline_strip_toggle"),
        )
    }
    // Camera Mode selector
    ThemedSectionTitle(
        title = stringResource(FeatureWorldToolsR.string.world_cam_section_mode),
        fillMaxWidth = true,
    )
    ThemedFlowActionRow(
        horizontalSpacing = 6.dp,
    ) {
        ThemedChip(
            selected = camMode == CameraMode.ORBIT,
            onClick = {
                performHaptic(HapticEffect.CHIP_TAP)
                renderer.cameraRig.selectMode(CameraMode.ORBIT, host.session.bodyYawRadians)
            },
            label = { Text(stringResource(FeatureWorldToolsR.string.camera_mode_follow)) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("world_cam_mode_follow"),
        )
        ThemedChip(
            selected = camMode == CameraMode.FOCUS,
            onClick = {
                performHaptic(HapticEffect.CHIP_TAP)
                renderer.cameraRig.selectMode(CameraMode.FOCUS, host.session.bodyYawRadians)
            },
            label = { Text(stringResource(FeatureWorldToolsR.string.camera_mode_free_orbit)) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("world_cam_mode_free_orbit"),
        )
        ThemedChip(
            selected = camMode == CameraMode.FREE_PAN,
            onClick = {
                performHaptic(HapticEffect.CHIP_TAP)
                renderer.cameraRig.selectMode(CameraMode.FREE_PAN, host.session.bodyYawRadians)
            },
            label = { Text(stringResource(FeatureWorldToolsR.string.camera_mode_pan_only)) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("world_cam_mode_pan_only"),
        )
        ThemedChip(
            selected = camMode == CameraMode.MOUSELOOK,
            onClick = {
                performHaptic(HapticEffect.CHIP_TAP)
                renderer.cameraRig.selectMode(CameraMode.MOUSELOOK, host.session.bodyYawRadians)
            },
            label = { Text(stringResource(ViewerResourceBridge.stringResByName("camera_mode_mouselook", "Mouselook"))) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("world_cam_mode_mouselook"),
        )
        ThemedChip(
            selected = camMode == CameraMode.FLYCAM,
            onClick = {
                performHaptic(HapticEffect.CHIP_TAP)
                renderer.cameraRig.selectMode(CameraMode.FLYCAM, host.session.bodyYawRadians)
            },
            label = { Text(stringResource(ViewerResourceBridge.stringResByName("camera_mode_flycam", "Flycam"))) },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("world_cam_mode_flycam"),
        )
    }

    // Angle Snap Presets & Custom Angle
    ThemedSectionTitle(
        title = stringResource(FeatureWorldToolsR.string.world_cam_section_presets),
        fillMaxWidth = true,
    )
    ThemedFlowActionRow(
        horizontalSpacing = 6.dp,
    ) {
        for (preset in CameraSnapPreset.entries) {
            ThemedChip(
                selected = false,
                onClick = {
                    performHaptic(HapticEffect.CHIP_TAP)
                    renderer.cameraRig.snapToPreset(preset, host.session.bodyYawRadians)
                },
                label = { Text(stringResource(preset.labelRes())) },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_cam_snap_${preset.name.lowercase()}"),
            )
        }
    }
    if (savedCameraBookmarks.isNotEmpty()) {
        ThemedFlowActionRow(
            horizontalSpacing = 6.dp,
        ) {
            for (bookmark in savedCameraBookmarks) {
                ThemedChip(
                    selected = false,
                    onClick = {
                        performHaptic(HapticEffect.CHIP_TAP)
                        renderer.cameraRig.applyBookmark(bookmark)
                    },
                    label = { Text(bookmark.name) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("world_cam_bookmark_${bookmark.id}"),
                )
            }
        }
    }
    AdaptiveActionButtonGroup(
        modifier = Modifier.fillMaxWidth(),
        horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
    ) { itemModifier ->
        ThemedButton(
            onClick = {
                performHaptic(HapticEffect.CHIP_TAP)
                val captured = renderer.cameraRig.captureCustomAngle(host.session.bodyYawRadians)
                host.saveCustomCameraSnap(captured)
                onSavedCustomSnapChange(captured)
            },
            variant = ThemedButtonVariant.TONAL,
            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 6.dp),
            modifier = itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("world_cam_set_angle"),
        ) {
            Icon(
                imageVector = LinkpointIcons.World.BookmarkAdd,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(stringResource(FeatureWorldToolsR.string.camera_snap_set_angle))
        }
        ThemedButton(
            enabled = savedCustomSnap != null,
            onClick = {
                val angle = savedCustomSnap ?: return@ThemedButton
                performHaptic(HapticEffect.CHIP_TAP)
                renderer.cameraRig.snapToCustomAngle(angle, host.session.bodyYawRadians)
            },
            variant = ThemedButtonVariant.TONAL,
            contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 6.dp),
            modifier = itemModifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("world_cam_my_angle"),
        ) {
            Text(stringResource(FeatureWorldToolsR.string.camera_snap_my_angle))
        }
    }

    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

    // Single-pointer Pitch & Zoom controls (all >= 48dp)
    ThemedSectionTitle(
        title = stringResource(FeatureWorldToolsR.string.world_cam_section_adjust),
        fillMaxWidth = true,
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CameraSheetHoldStepButton(
            interactionSource = pitchUpInteraction,
            onStepClick = { renderer.nudgeCameraPitch(CAMERA_PITCH_STEP_RADIANS) },
            modifier = Modifier
                .weight(1f)
                .testTag("world_pitch_up"),
        ) {
            Icon(
                LinkpointIcons.Nav.ChevronUp,
                contentDescription = stringResource(FeatureWorldToolsR.string.world_cam_pitch_up_cd),
            )
        }
        CameraSheetHoldStepButton(
            interactionSource = pitchDownInteraction,
            onStepClick = { renderer.nudgeCameraPitch(-CAMERA_PITCH_STEP_RADIANS) },
            modifier = Modifier
                .weight(1f)
                .testTag("world_pitch_down"),
        ) {
            Icon(
                LinkpointIcons.Nav.ChevronDown,
                contentDescription = stringResource(FeatureWorldToolsR.string.world_cam_pitch_down_cd),
            )
        }
        CameraSheetHoldStepButton(
            interactionSource = zoomOutInteraction,
            onStepClick = {
                renderer.cameraRig.zoom(CAMERA_ZOOM_STEP_METERS)
            },
            modifier = Modifier
                .weight(1f)
                .testTag("world_zoom_out"),
        ) {
            Icon(LinkpointIcons.Action.ZoomOut, contentDescription = stringResource(ViewerResourceBridge.stringResByName("world_map_action_zoom_out", "Zoom out")))
        }
        CameraSheetHoldStepButton(
            interactionSource = zoomInInteraction,
            onStepClick = {
                renderer.cameraRig.zoom(-CAMERA_ZOOM_STEP_METERS)
            },
            modifier = Modifier
                .weight(1f)
                .testTag("world_zoom_in"),
        ) {
            Icon(LinkpointIcons.Action.ZoomIn, contentDescription = stringResource(ViewerResourceBridge.stringResByName("world_map_action_zoom_in", "Zoom in")))
        }
    }

    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

    // Integrated Hover Height controls (single canonical location)
    AdaptiveContentActionRow(
        modifier = Modifier.testTag("world_hover_chip"),
        content = {
            ThemedSectionTitle(
                title = "${stringResource(ViewerResourceBridge.stringResByName("world_cam_section_hover", "Hover Height"))} · ${LocaleFormatters.formatSignedMeters(localHoverHeight)}",
            )
        },
        actions = {
            ThemedButton(
                onClick = {
                    performHaptic(HapticEffect.CONFIRM)
                    host.setLocalHoverHeight(0f, syncImmediately = true)
                },
                enabled = abs(localHoverHeight) > 0.004f,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("world_hover_reset"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("hover_height_reset", "Reset")))
            }
        },
    )
    ThemedLabeledSlider(
        label = stringResource(ViewerResourceBridge.stringResByName("world_cam_section_hover", "Hover Height")),
        value = localHoverHeight.coerceIn(-2.0f, 2.0f),
        onValueChange = { next ->
            val prevZero = abs(localHoverHeight) < 0.005f
            val snapped = if (abs(next) < 0.015f) 0f else next
            if (!prevZero && snapped == 0f) {
                performHaptic(HapticEffect.SLIDER_STEP)
            }
            host.setLocalHoverHeight(snapped)
        },
        valueRange = -2.0f..2.0f,
        valueFormatter = AccessibleControlsDefaults::formatSignedMeters,
        showHeader = false,
        sliderModifier = Modifier.testTag("world_hover_slider"),
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ThemedFilledTonalIconButton(
            onClick = {
                performHaptic(HapticEffect.SLIDER_STEP)
                host.setLocalHoverHeight(localHoverHeight - 0.01f, syncImmediately = true)
            },
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("world_hover_minus"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Decrease,
                contentDescription = stringResource(ViewerResourceBridge.stringResByName("hover_height_decrease_cd", "Lower hover height by 0.01 meters")),
            )
        }
        ThemedFilledTonalIconButton(
            onClick = {
                performHaptic(HapticEffect.SLIDER_STEP)
                host.setLocalHoverHeight(localHoverHeight + 0.01f, syncImmediately = true)
            },
            modifier = Modifier
                .weight(1f)
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("world_hover_plus"),
        ) {
            Icon(
                imageVector = LinkpointIcons.Action.Add,
                contentDescription = stringResource(ViewerResourceBridge.stringResByName("hover_height_increase_cd", "Raise hover height by 0.01 meters")),
            )
        }
    }
    Spacer(Modifier.height(LocalLinkpointDensity.current.itemSpacing))
}

@Composable
private fun CameraSheetHoldStepButton(
    interactionSource: MutableInteractionSource,
    onStepClick: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val isPressed by interactionSource.collectIsPressedAsState()
    var pressStartedAtMs by remember(interactionSource) { mutableLongStateOf(0L) }
    LaunchedEffect(interactionSource, isPressed) {
        if (isPressed) {
            pressStartedAtMs = SystemClock.uptimeMillis()
        }
    }
    ThemedFilledTonalIconButton(
        onClick = {
            val started = pressStartedAtMs
            pressStartedAtMs = 0L
            if (shouldTriggerTapStepPulse(started, SystemClock.uptimeMillis())) {
                onStepClick()
            }
        },
        interactionSource = interactionSource,
        modifier = modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
        content = content,
    )
}
