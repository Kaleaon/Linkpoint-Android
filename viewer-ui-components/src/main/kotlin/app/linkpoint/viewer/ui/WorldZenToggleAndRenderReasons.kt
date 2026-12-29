package app.linkpoint.viewer.ui

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.LinkpointUiAudio
import app.linkpoint.viewer.ui.components.ThemedHudIconButton
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.shouldDrawHudIconButtonExplicitBorder
import app.linkpoint.viewer.world.RenderFallbackReason
import app.linkpoint.viewer.world.VulkanAutoSelectionReason
import app.linkpoint.viewer.ui.components.viewerStringResource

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
                viewerStringResource("world_zen_mode_exit_cd", "Exit Zen 3D mode")
            } else {
                viewerStringResource("world_zen_mode_enter_cd", "Enter Zen 3D mode")
            },
        )
    }
}

@Composable
fun RenderFallbackReason.formatLocalized(): String = when (this) {
    is RenderFallbackReason.GlesVersionTooLow ->
        viewerStringResource("render_fallback_gles_too_low", "This device reports OpenGL ES %1\$d.%2\$d, while Filament requires OpenGL ES 3.0+. Linkpoint automatically switched to the OpenGL ES engine.", major, minor)

    is RenderFallbackReason.FilamentInitFailed ->
        viewerStringResource("render_fallback_filament_init_failed", "Filament could not initialize on this GPU (%1\$s). Linkpoint automatically switched to the OpenGL ES engine.", detail)

    is RenderFallbackReason.VulkanUnsupported ->
        if (major > 0) {
            viewerStringResource("render_fallback_vulkan_unsupported", "This device reports Vulkan %1\$d.%2\$d, while Linkpoint requires Vulkan 1.1+. Filament automatically switched to OpenGL ES.", major, minor)
        } else {
            viewerStringResource("render_fallback_vulkan_unavailable", "Vulkan 1.1+ hardware support is unavailable on this device. Filament automatically switched to OpenGL ES.")
        }

    is RenderFallbackReason.VulkanInitFailed ->
        viewerStringResource("render_fallback_vulkan_init_failed", "Filament Vulkan could not initialize on this GPU (%1\$s). Filament automatically switched to OpenGL ES.", detail)
}

@Composable
fun VulkanAutoSelectionReason.formatLocalized(): String = when (this) {
    is VulkanAutoSelectionReason.VulkanUnsupported ->
        if (major > 0) {
            viewerStringResource("render_auto_reason_vulkan_unsupported", "Auto mode selected OpenGL ES because this device reports Vulkan %1\$d.%2\$d (Vulkan 1.1+ required).", major, minor)
        } else {
            viewerStringResource("render_auto_reason_vulkan_unavailable", "Auto mode selected OpenGL ES because Vulkan 1.1+ hardware support is unavailable on this device.")
        }

    is VulkanAutoSelectionReason.SdkTooOld ->
        viewerStringResource("render_auto_reason_sdk_too_old", "Auto mode selected OpenGL ES because automatic Vulkan requires Android API %1\$d+ (device is API %2\$d).", minSdkInt, sdkInt)

    is VulkanAutoSelectionReason.DriverDenylisted ->
        if (driverLabel.isNotBlank()) {
            viewerStringResource("render_auto_reason_driver_denylisted", "Auto mode selected OpenGL ES because this GPU driver (%1\$s) is on the Vulkan stability denylist.", driverLabel)
        } else {
            viewerStringResource("render_auto_reason_driver_denylisted_unknown", "Auto mode selected OpenGL ES because this device's GPU driver is on the Vulkan stability denylist.")
        }

    VulkanAutoSelectionReason.GpuRendererUnverified ->
        viewerStringResource("render_auto_reason_gpu_unverified", "Auto mode selected OpenGL ES because the GPU driver name could not be verified yet.")

    VulkanAutoSelectionReason.RuntimeCrashLatched ->
        viewerStringResource("render_auto_reason_runtime_crash_latched", "Auto mode switched to OpenGL ES after a previous Vulkan native crash on this OS build. Tap Retry Vulkan to test Vulkan again.")

    is VulkanAutoSelectionReason.InitFailureLatched ->
        if (detail.isNotBlank()) {
            viewerStringResource("render_auto_reason_init_failure_latched", "Auto mode switched to OpenGL ES after Vulkan failed to initialize on this OS and app version (%1\$s). Tap Retry Vulkan to test Vulkan again.", detail)
        } else {
            viewerStringResource("render_auto_reason_init_failure_latched_generic", "Auto mode switched to OpenGL ES after Vulkan failed to initialize on this OS and app version. Tap Retry Vulkan to test Vulkan again.")
        }
}
