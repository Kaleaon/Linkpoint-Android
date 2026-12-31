package app.linkpoint.viewer.ui

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.LinkpointUiAudio
import app.linkpoint.viewer.ui.components.ThemedHudIconButton
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.shouldDrawHudIconButtonExplicitBorder
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.world.RenderFallbackReason
import app.linkpoint.viewer.world.VulkanAutoSelectionReason
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

fun shouldDrawWorldZenToggleExplicitBorder(
    surfaceTreatment: SurfaceTreatment,
    glassEnabled: Boolean,
): Boolean = shouldDrawHudIconButtonExplicitBorder(
    surfaceTreatment = surfaceTreatment,
    glassEnabled = glassEnabled,
)

@Composable
fun WorldZenToggleButton(
    zenMode: Boolean,
    onToggleZen: () -> Unit,
    modifier: Modifier = Modifier,
    hapticsEnabled: Boolean = true,
) {
    val hostWindowView = LocalView.current
    val performUiAudio = rememberUiAudioPerformer()
    ThemedHudIconButton(
        onClick = {
            val nextZen = !zenMode
            LinkpointHaptics.performToggle(hostWindowView, nextZen, hapticsEnabled)
            LinkpointUiAudio.performToggle(performUiAudio, nextZen)
            onToggleZen()
        },
        modifier = modifier,
        active = zenMode,
        playInteractionSound = false,
    ) {
        Icon(
            imageVector = if (zenMode) LinkpointIcons.Layout.FullscreenExit else LinkpointIcons.Layout.Fullscreen,
            contentDescription = if (zenMode) {
                stringResource(UiComponentsR.string.world_zen_mode_exit_cd)
            } else {
                stringResource(UiComponentsR.string.world_zen_mode_enter_cd)
            },
        )
    }
}

@Composable
fun RenderFallbackReason.formatLocalized(): String = when (this) {
    is RenderFallbackReason.GlesVersionTooLow ->
        stringResource(UiComponentsR.string.render_fallback_gles_too_low, major, minor)

    is RenderFallbackReason.FilamentInitFailed ->
        viewerStringResource("render_fallback_filament_init_failed", "Filament could not initialize on this GPU (%1\$s). Linkpoint automatically switched to the OpenGL ES engine.", detail)

    is RenderFallbackReason.VulkanUnsupported ->
        if (major > 0) {
            stringResource(UiComponentsR.string.render_fallback_vulkan_unsupported, major, minor)
        } else {
            stringResource(UiComponentsR.string.render_fallback_vulkan_unavailable)
        }

    is RenderFallbackReason.VulkanInitFailed ->
        stringResource(UiComponentsR.string.render_fallback_vulkan_init_failed, detail)
}

@Composable
fun VulkanAutoSelectionReason.formatLocalized(): String = when (this) {
    is VulkanAutoSelectionReason.VulkanUnsupported ->
        if (major > 0) {
            stringResource(UiComponentsR.string.render_auto_reason_vulkan_unsupported, major, minor)
        } else {
            stringResource(UiComponentsR.string.render_auto_reason_vulkan_unavailable)
        }

    is VulkanAutoSelectionReason.SdkTooOld ->
        stringResource(UiComponentsR.string.render_auto_reason_sdk_too_old, minSdkInt, sdkInt)

    is VulkanAutoSelectionReason.DriverDenylisted ->
        if (driverLabel.isNotBlank()) {
            stringResource(UiComponentsR.string.render_auto_reason_driver_denylisted, driverLabel)
        } else {
            stringResource(UiComponentsR.string.render_auto_reason_driver_denylisted_unknown)
        }

    VulkanAutoSelectionReason.GpuRendererUnverified ->
        stringResource(UiComponentsR.string.render_auto_reason_gpu_unverified)

    VulkanAutoSelectionReason.RuntimeCrashLatched ->
        stringResource(UiComponentsR.string.render_auto_reason_runtime_crash_latched)

    is VulkanAutoSelectionReason.InitFailureLatched ->
        if (detail.isNotBlank()) {
            stringResource(UiComponentsR.string.render_auto_reason_init_failure_latched, detail)
        } else {
            stringResource(UiComponentsR.string.render_auto_reason_init_failure_latched_generic)
        }
}
