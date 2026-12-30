package app.linkpoint.viewer.ui

import androidx.compose.material3.MaterialTheme

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.login.Grid
import app.linkpoint.viewer.LoginUi
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.opaqueContainerColors
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.viewerStringResource

@Composable
fun LoginFailedErrorCard(
    failed: LoginUi.Failed,
    grid: Grid,
    host: ViewerHost,
    passwordUrl: String?,
    helpUrl: String?,
    working: Boolean,
    canSubmit: Boolean,
    onRetry: () -> Unit,
    onOpenUri: (String) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val pendingHandoff by host.pendingHandoffSession.collectAsStateWithLifecycle()
    val showResetInError = LoginRecoveryUiLogic.shouldShowResetPassword(failed, grid)
    val showHelpInError = LoginRecoveryUiLogic.shouldShowHelpInError(failed, grid)
    val showAlreadyLoggedInRetry = LoginRecoveryUiLogic.shouldShowAlreadyLoggedInRetry(failed)
    val errorColors = cs.opaqueContainerColors(ContainerTone.ERROR)
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = LocalLinkpointLook.current.cardShape,
        containerColor = errorColors.container,
        contentColor = errorColors.content,
        borderColor = cs.error,
        modifier = Modifier
            .fillMaxWidth()
            .linkpointAssertiveAlert()
            .testTag("login_error_alert"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.padding(LocalLinkpointLook.current.densityTokens.cardPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Status.Warning,
                    contentDescription = null,
                    tint = errorColors.content,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(20.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    Text(
                        text = failed.typedReason?.formatLocalized() ?: failed.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = errorColors.content,
                    )
                    if (showAlreadyLoggedInRetry && pendingHandoff?.guidedFallbackActive == true) {
                        Text(
                            text = viewerStringResource("shell_login_already_logged_in_handoff_hint", "The previous device may still be closing its session. Wait a moment or log out there, then retry sign in."),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onErrorContainer,
                            modifier = Modifier.testTag("login_already_logged_in_handoff_hint"),
                        )
                    }
                }
            }
            if (showAlreadyLoggedInRetry || showResetInError || showHelpInError) {
                FlowRow(
                    modifier = Modifier.padding(start = LocalLinkpointDensity.current.controlHorizontalPadding),
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    if (showAlreadyLoggedInRetry) {
                        ThemedButton(
                            onClick = { if (canSubmit) onRetry() },
                            enabled = !working && canSubmit,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("login_already_logged_in_retry_button"),
                            variant = ThemedButtonVariant.TONAL,
                        ) {
                            Text(viewerStringResource("shell_login_already_logged_in_retry", "Retry sign in"))
                        }
                    }
                    if (showResetInError && passwordUrl != null) {
                        ThemedButton(
                            onClick = { onOpenUri(passwordUrl) },
                            enabled = !working,
                            colors = ButtonDefaults.textButtonColors(contentColor = contentCs.error),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("login_reset_password_button"),
                            variant = ThemedButtonVariant.TEXT,
                        ) {
                            Text(viewerStringResource("shell_login_reset_password", "Reset password"))
                        }
                    }
                    if (showHelpInError && helpUrl != null) {
                        ThemedButton(
                            onClick = { onOpenUri(helpUrl) },
                            enabled = !working,
                            colors = ButtonDefaults.textButtonColors(contentColor = contentCs.error),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("login_error_help_button"),
                            variant = ThemedButtonVariant.TEXT,
                        ) {
                            Text(viewerStringResource("shell_login_need_help_logging_in", "Need help logging in?"))
                        }
                    }
                }
            }
        }
    }
}
