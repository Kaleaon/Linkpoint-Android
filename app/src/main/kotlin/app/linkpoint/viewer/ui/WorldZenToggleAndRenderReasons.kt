package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.ui.components.LinkpointHaptics
import app.linkpoint.viewer.ui.components.LinkpointUiAudio
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.rememberUiAudioPerformer
import app.linkpoint.viewer.ui.components.resolveHudFloatingButtonBorderColor
import app.linkpoint.viewer.world.RenderFallbackReason
import app.linkpoint.viewer.world.VulkanAutoSelectionReason

internal fun shouldDrawWorldZenToggleExplicitBorder(
    surfaceTreatment: SurfaceTreatment,
    glassEnabled: Boolean,
): Boolean = !(surfaceTreatment == SurfaceTreatment.FROSTED && glassEnabled)

@Composable
internal fun WorldZenToggleButton(
    zenMode: Boolean,
    onToggleZen: () -> Unit,
    modifier: Modifier = Modifier,
    hapticsEnabled: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val hostWindowView = LocalView.current
    val performUiAudio = rememberUiAudioPerformer()
    val drawExplicitBorder = shouldDrawWorldZenToggleExplicitBorder(
        surfaceTreatment = look.surfaceTreatment,
        glassEnabled = glassEnabled,
    )
    val borderColor = resolveHudFloatingButtonBorderColor(
        active = zenMode,
        accent = cs.primary,
        navChrome = look.navChrome,
        colorScheme = cs,
    )
    val containerColor = if (look.surfaceTreatment == SurfaceTreatment.FROSTED && !glassEnabled) {
        cs.surface.copy(alpha = 1f)
    } else {
        cs.surface.copy(alpha = look.hudOverlaySurfaceAlpha)
    }
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        shape = look.buttonShape,
        containerColor = Color.Transparent,
        contentColor = cs.onSurface,
        border = if (drawExplicitBorder) look.borderStroke(borderColor, look.hudOverlayBorderWidth) else null,
        useDefaultBorder = false,
        applySurfaceTreatment = false,
    ) {
        ThemedFilledTonalIconButton(
            onClick = {
                val nextZen = !zenMode
                LinkpointHaptics.performToggle(hostWindowView, nextZen, hapticsEnabled)
                LinkpointUiAudio.performToggle(performUiAudio, nextZen)
                onToggleZen()
            },
            shape = look.buttonShape,
            colors = IconButtonDefaults.filledTonalIconButtonColors(
                containerColor = containerColor,
                contentColor = cs.onSurface,
            ),
            modifier = modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
            playInteractionSound = false,
        ) {
            Icon(
                imageVector = if (zenMode) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                contentDescription = if (zenMode) {
                    stringResource(R.string.world_zen_mode_exit_cd)
                } else {
                    stringResource(R.string.world_zen_mode_enter_cd)
                },
            )
        }
    }
}

@Composable
internal fun RenderFallbackReason.formatLocalized(): String = when (this) {
    is RenderFallbackReason.GlesVersionTooLow ->
        stringResource(R.string.render_fallback_gles_too_low, major, minor)

    is RenderFallbackReason.FilamentInitFailed ->
        stringResource(R.string.render_fallback_filament_init_failed, detail)

    is RenderFallbackReason.VulkanUnsupported ->
        if (major > 0) {
            stringResource(R.string.render_fallback_vulkan_unsupported, major, minor)
        } else {
            stringResource(R.string.render_fallback_vulkan_unavailable)
        }

    is RenderFallbackReason.VulkanInitFailed ->
        stringResource(R.string.render_fallback_vulkan_init_failed, detail)
}

@Composable
internal fun VulkanAutoSelectionReason.formatLocalized(): String = when (this) {
    is VulkanAutoSelectionReason.VulkanUnsupported ->
        if (major > 0) {
            stringResource(R.string.render_auto_reason_vulkan_unsupported, major, minor)
        } else {
            stringResource(R.string.render_auto_reason_vulkan_unavailable)
        }

    is VulkanAutoSelectionReason.SdkTooOld ->
        stringResource(R.string.render_auto_reason_sdk_too_old, minSdkInt, sdkInt)

    is VulkanAutoSelectionReason.DriverDenylisted ->
        if (driverLabel.isNotBlank()) {
            stringResource(R.string.render_auto_reason_driver_denylisted, driverLabel)
        } else {
            stringResource(R.string.render_auto_reason_driver_denylisted_unknown)
        }

    VulkanAutoSelectionReason.GpuRendererUnverified ->
        stringResource(R.string.render_auto_reason_gpu_unverified)

    VulkanAutoSelectionReason.RuntimeCrashLatched ->
        stringResource(R.string.render_auto_reason_runtime_crash_latched)

    is VulkanAutoSelectionReason.InitFailureLatched ->
        if (detail.isNotBlank()) {
            stringResource(R.string.render_auto_reason_init_failure_latched, detail)
        } else {
            stringResource(R.string.render_auto_reason_init_failure_latched_generic)
        }
}
