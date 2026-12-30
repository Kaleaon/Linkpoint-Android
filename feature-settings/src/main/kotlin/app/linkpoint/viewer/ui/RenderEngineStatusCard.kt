package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.viewer.world.FilamentGraphicsApi
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.VulkanAutoSelectionReason

@Composable
fun RenderEngineStatusCard(
    renderBackendStatus: RenderBackendStatus,
    onRetryRenderer: () -> Unit,
    onDismissNotice: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val layout = LocalLinkpointLayout.current
    val hasRendererExplanation = renderBackendStatus.fallbackOccurred ||
        renderBackendStatus.autoSelectionReason != null ||
        renderBackendStatus.isRequestedDifferentFromActive
    val fallbackColors = cs.opaqueContainerColors(ContainerTone.TERTIARY)
    ThemedSurface(
        role = ThemedSurfaceRole.TILE,
        containerColor = if (hasRendererExplanation) {
            fallbackColors.container
        } else {
            cs.themedSurfaceTint(cs.surfaceVariant, alpha = 0.55f)
        },
        contentColor = if (hasRendererExplanation) {
            fallbackColors.content
        } else {
            cs.onSurfaceVariant
        },
        borderColor = if (hasRendererExplanation) {
            cs.tertiary
        } else {
            null
        },
        modifier = Modifier
            .fillMaxWidth()
            .linkpointPoliteStatus(mergeDescendants = true)
            .testTag("settings_render_engine_status"),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            val activeBackendLabel = if (renderBackendStatus.activeBackend == RenderEngineBackend.FILAMENT) {
                renderBackendStatus.activeGraphicsApiLabel
            } else {
                stringResource(renderBackendStatus.activeBackend.displayNameRes)
            }
            val requestedBackendLabel = if (renderBackendStatus.requestedBackend == RenderEngineBackend.FILAMENT) {
                renderBackendStatus.requestedGraphicsApiLabel
            } else {
                stringResource(renderBackendStatus.requestedBackend.displayNameRes)
            }
            Text(
                text = viewerStringResource(
                    "render_engine_status_gpu",
                    "Detected GPU: %1\$s · Active: %2\$s",
                    renderBackendStatus.detectedGpuLabel,
                    activeBackendLabel,
                ),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = viewerStringResource(
                    "render_engine_status_requested_active",
                    "Requested: %1\$s · Active: %2\$s",
                    requestedBackendLabel,
                    activeBackendLabel,
                ),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("settings_render_engine_requested_active"),
            )
            val fallbackReason = renderBackendStatus.fallbackReason
            val autoSelectionReason = renderBackendStatus.autoSelectionReason
            val isVulkanAutoLatched = autoSelectionReason == VulkanAutoSelectionReason.RuntimeCrashLatched ||
                autoSelectionReason is VulkanAutoSelectionReason.InitFailureLatched
            val reasonText = when {
                isVulkanAutoLatched ->
                    autoSelectionReason.formatLocalized()

                renderBackendStatus.fallbackOccurred && fallbackReason != null ->
                    fallbackReason.formatLocalized()

                autoSelectionReason != null ->
                    autoSelectionReason.formatLocalized()

                else -> null
            }
            if (reasonText != null) {
                Text(
                    text = reasonText,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("settings_render_engine_reason"),
                )
            }
            val canRetryRenderer = renderBackendStatus.crashRecoveryReverted ||
                isVulkanAutoLatched ||
                (renderBackendStatus.fallbackOccurred && renderBackendStatus.activeBackend == RenderEngineBackend.OPENGL_ES)
            val canDismissNotice = renderBackendStatus.crashRecoveryReverted ||
                (renderBackendStatus.fallbackOccurred && !renderBackendStatus.noticeDismissed)
            if (canRetryRenderer || canDismissNotice) {
                ThemedFlowActionRow(horizontalSpacing = 8.dp) {
                    if (canRetryRenderer) {
                        val retryLabelRes = if (
                            isVulkanAutoLatched ||
                            (renderBackendStatus.crashRecoveryReverted && renderBackendStatus.requestedFilamentApi == FilamentGraphicsApi.VULKAN)
                        ) {
                            ViewerResourceBridge.stringResByName("render_fallback_retry_vulkan", "Retry Vulkan")
                        } else {
                            ViewerResourceBridge.stringResByName("render_fallback_retry_filament", "Retry Filament")
                        }
                        ThemedButton(
                            onClick = onRetryRenderer,
                            shape = SettingsThemeStyle.buttonShape(layout),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("settings_render_engine_retry_button"),
                        ) {
                            Text(stringResource(retryLabelRes))
                        }
                    }
                    if (canDismissNotice) {
                        ThemedButton(
                            onClick = onDismissNotice,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("settings_render_engine_dismiss_notice_button"),
                        ) {
                            Text(viewerStringResource("render_fallback_dismiss_action", "Dismiss"))
                        }
                    }
                }
            }
        }
    }
}
