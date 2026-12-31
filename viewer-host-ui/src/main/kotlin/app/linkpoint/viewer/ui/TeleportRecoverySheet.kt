package app.linkpoint.viewer.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AccountMaturityState
import app.linkpoint.core.model.MaturityRating
import app.linkpoint.core.model.TeleportMessages
import app.linkpoint.core.model.TeleportSessionState
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.crystal.teleportFailureReasonResId
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@StringRes
private fun recoveryMaturityLabelResId(rating: MaturityRating): Int = when (rating) {
    MaturityRating.GENERAL -> UiComponentsR.string.settings_maturity_option_general
    MaturityRating.MODERATE -> UiComponentsR.string.settings_maturity_option_moderate
    MaturityRating.ADULT -> UiComponentsR.string.settings_maturity_option_adult
}

enum class TeleportRecoverySeverity {
    WARNING,
    ERROR,
}

data class TeleportRecoveryVisualStyle(
    val severity: TeleportRecoverySeverity,
    val icon: ImageVector,
)

fun formatTeleportRecoveryCode(reasonCode: String?): String = when {
    reasonCode == TeleportMessages.CODE_NO_RESPONSE -> "TRANSFER_TIMEOUT"
    reasonCode.isNullOrBlank() -> "TRANSFER_FAILED"
    else -> reasonCode.uppercase()
}

fun resolveTeleportRecoveryVisualStyle(errorCode: String?): TeleportRecoveryVisualStyle = when (errorCode?.trim()?.uppercase()) {
    "TRANSFER_TIMEOUT", TeleportMessages.CODE_NO_RESPONSE.uppercase() -> TeleportRecoveryVisualStyle(
        severity = TeleportRecoverySeverity.WARNING,
        icon = LinkpointIcons.Status.OfflineDisconnected,
    )

    "REGION_FULL" -> TeleportRecoveryVisualStyle(
        severity = TeleportRecoverySeverity.WARNING,
        icon = LinkpointIcons.Avatar.People,
    )

    else -> TeleportRecoveryVisualStyle(
        severity = TeleportRecoverySeverity.ERROR,
        icon = LinkpointIcons.Status.Warning,
    )
}

/**
 * Inline teleport recovery card mounted inside [TeleportScreen] beneath the SLURL bar whenever
 * `session.teleportSession` enters `TeleportPhase.FAILED`.
 */
@Composable
fun TeleportRecoverySheet(
    teleport: TeleportSessionState,
    accountMaturity: AccountMaturityState,
    hideLocation: Boolean,
    canSkipAndRetryLater: Boolean,
    onRetry: () -> Unit,
    onTeleportHome: () -> Unit,
    onDismiss: () -> Unit,
    onCancelAutoRetry: () -> Unit,
    onRaiseMaturityAndRetry: () -> Unit,
    onOpenMaturitySettings: () -> Unit,
    onSkipAndRetryLater: () -> Unit,
    modifier: Modifier = Modifier,
    isConnected: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val monoFont = look.monoFontFamily
    val isMaturityRestricted = teleport.reasonCode == TeleportMessages.CODE_MATURITY_RESTRICTED
    val errorCode = formatTeleportRecoveryCode(teleport.reasonCode)
    val visualStyle = resolveTeleportRecoveryVisualStyle(errorCode)
    val accentColor = when (visualStyle.severity) {
        TeleportRecoverySeverity.WARNING -> lp.warn
        TeleportRecoverySeverity.ERROR -> cs.error
    }
    val headlineText = if (teleport.reasonCode == TeleportMessages.CODE_NO_RESPONSE) {
        stringResource(UiComponentsR.string.teleport_recovery_timed_out_title)
    } else {
        stringResource(UiComponentsR.string.teleport_transfer_failed)
    }
    val localizedReason = teleportFailureReasonResId(teleport.reasonCode)?.let { stringResource(it) }
    val detailText = localizedReason
        ?: teleport.error?.takeIf { it.isNotBlank() }
        ?: teleport.statusText.takeIf { it.isNotBlank() }
        ?: stringResource(UiComponentsR.string.teleport_transfer_failed)
    val rawTarget = teleport.destination.ifBlank { teleport.regionName.orEmpty() }
    val targetDisplay = if (hideLocation) {
        stringResource(UiComponentsR.string.teleport_screen_location_masked)
    } else {
        rawTarget.ifBlank { "—" }
    }
    val recoveryPaneTitle = stringResource(UiComponentsR.string.teleport_recovery_pane_title)

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.cardShape,
        containerColor = cs.surfaceContainer,
        border = look.borderStroke(accentColor),
        modifier = modifier
            .fillMaxWidth()
            .semantics { paneTitle = recoveryPaneTitle }
            .linkpointAssertiveAlert()
            .testTag("teleport_recovery_sheet"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        val accentBarWidth = 4.dp
        val accentBarColor = accentColor
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val scrollModifier = if (constraints.hasBoundedHeight) {
                Modifier.verticalScroll(rememberScrollState())
            } else {
                Modifier
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(scrollModifier)
                    .drawWithContent {
                        drawContent()
                        val barPx = accentBarWidth.toPx()
                        val xOffset = if (layoutDirection == LayoutDirection.Rtl) size.width - barPx else 0f
                        drawRect(
                            color = accentBarColor,
                            topLeft = Offset(xOffset, 0f),
                            size = Size(barPx, size.height),
                        )
                    }
                    .padding(start = accentBarWidth)
                    .padding(density.cardPadding),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.CARD,
                        shape = look.tileShape,
                        containerColor = contentCs.surfaceContainerLow,
                        border = look.borderStroke(accentColor, width = 1.dp),
                        modifier = Modifier
                            .size(36.dp)
                            .testTag("teleport_recovery_severity_badge"),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            Icon(
                                imageVector = visualStyle.icon,
                                contentDescription = null,
                                tint = accentColor,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing / 4),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            Text(
                                text = errorCode,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = monoFont,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                                color = accentColor,
                                modifier = Modifier.testTag("teleport_recovery_error_code"),
                            )
                            if (teleport.attemptId > 0L) {
                                Text(
                                    text = stringResource(
                                        UiComponentsR.string.teleport_recovery_attempt_badge,
                                        teleport.attemptId,
                                    ),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = monoFont,
                                    ),
                                    color = contentCs.onSurfaceVariant,
                                    modifier = Modifier.testTag("teleport_recovery_attempt_count"),
                                )
                            }
                        }
                        Text(
                            text = headlineText,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    ThemedIconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("teleport_recovery_dismiss"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Close,
                            contentDescription = stringResource(UiComponentsR.string.teleport_recovery_dismiss_cd),
                            tint = contentCs.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }

                Text(
                    text = detailText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("teleport_recovery_reason"),
                )

                val targetPillShape = look.tileShape
                val targetPillBorderColor = contentCs.outlineVariant
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    shape = targetPillShape,
                    containerColor = contentCs.surfaceContainerLowest,
                    border = null,
                    useDefaultBorder = false,
                    allowBorderlessInBrutalist = true,
                    modifier = Modifier.drawWithContent {
                        drawContent()
                        val strokePx = 1.dp.toPx()
                        val halfStroke = strokePx / 2f
                        val dashPx = 4.dp.toPx()
                        val gapPx = 3.dp.toPx()
                        inset(halfStroke) {
                            val outline = targetPillShape.createOutline(size, layoutDirection, this)
                            drawOutline(
                                outline = outline,
                                color = targetPillBorderColor,
                                style = Stroke(
                                    width = strokePx,
                                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(dashPx, gapPx), 0f),
                                ),
                            )
                        }
                    },
                ) {
                    Text(
                        text = stringResource(UiComponentsR.string.teleport_recovery_target_label, targetDisplay),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = monoFont,
                        ),
                        color = contentCs.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 6.dp)
                            .testTag("teleport_recovery_target"),
                    )
                }

                val currentRating = accountMaturity.current
                if (isMaturityRestricted && currentRating != null) {
                    val currentLabel = stringResource(recoveryMaturityLabelResId(currentRating))
                    val maxLabel = accountMaturity.maxAllowed?.let {
                        stringResource(recoveryMaturityLabelResId(it))
                    }
                    Text(
                        text = if (maxLabel != null) {
                            stringResource(
                                UiComponentsR.string.teleport_maturity_account_summary,
                                currentLabel,
                                maxLabel,
                            )
                        } else {
                            stringResource(
                                UiComponentsR.string.teleport_maturity_account_current_only,
                                currentLabel,
                            )
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.testTag("teleport_recovery_maturity_summary"),
                    )
                }
                val maturityErrorReason = accountMaturity.lastErrorReason
                if (isMaturityRestricted && maturityErrorReason != null) {
                    Text(
                        text = maturityErrorReason.formatLocalized(),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.error,
                        modifier = Modifier.testTag("teleport_recovery_maturity_error"),
                    )
                }

                val autoRetry = teleport.autoRetry
                if (autoRetry != null) {
                    Text(
                        text = stringResource(
                            UiComponentsR.string.teleport_auto_retry_countdown,
                            autoRetry.remainingSeconds,
                            autoRetry.attempt,
                            autoRetry.maxAttempts,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.secondary,
                        modifier = Modifier
                            .linkpointPoliteStatus()
                            .testTag("teleport_recovery_auto_retry_countdown"),
                    )
                }

                if (!isConnected) {
                    Text(
                        text = stringResource(UiComponentsR.string.shell_reconnecting_action_unavailable),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.error,
                        modifier = Modifier
                            .linkpointPoliteStatus()
                            .testTag("teleport_recovery_disconnected_notice"),
                    )
                }

                Spacer(Modifier.height(2.dp))

                ThemedFlowActionRow(
                    horizontalSpacing = 8.dp,
                    verticalSpacing = 8.dp,
                ) {
                    if (autoRetry != null) {
                        ThemedButton(
                            onClick = onCancelAutoRetry,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("teleport_recovery_cancel_auto_retry"),
                        ) {
                            Text(
                                text = stringResource(UiComponentsR.string.teleport_auto_retry_cancel),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    if (canSkipAndRetryLater) {
                        ThemedButton(
                            onClick = onSkipAndRetryLater,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = contentCs.secondary,
                                contentColor = contentCs.onSecondary,
                            ),
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("teleport_recovery_skip_itinerary"),
                        ) {
                            Text(
                                text = stringResource(UiComponentsR.string.teleport_skip_and_retry_later),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    if (isMaturityRestricted && accountMaturity.canRaise) {
                        ThemedButton(
                            onClick = onRaiseMaturityAndRetry,
                            enabled = isConnected && !accountMaturity.updating,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = contentCs.primary,
                                contentColor = contentCs.onPrimary,
                            ),
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("teleport_recovery_raise_maturity"),
                        ) {
                            Text(
                                text = stringResource(
                                    if (accountMaturity.updating) {
                                        UiComponentsR.string.teleport_maturity_raising
                                    } else {
                                        UiComponentsR.string.teleport_maturity_raise_and_retry
                                    },
                                ),
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    if (isMaturityRestricted) {
                        ThemedButton(
                            onClick = onOpenMaturitySettings,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("teleport_recovery_maturity_settings"),
                        ) {
                            Text(
                                text = stringResource(UiComponentsR.string.teleport_maturity_settings),
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    if (!isMaturityRestricted || !accountMaturity.canRaise) {
                        ThemedButton(
                            onClick = onRetry,
                            enabled = isConnected,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = contentCs.primary,
                                contentColor = contentCs.onPrimary,
                            ),
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("teleport_recovery_retry"),
                        ) {
                            Text(
                                text = stringResource(UiComponentsR.string.teleport_recovery_retry_transfer),
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    ThemedButton(
                        onClick = onTeleportHome,
                        enabled = isConnected,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("teleport_recovery_home"),
                    ) {
                        Text(
                            text = stringResource(UiComponentsR.string.world_map_teleport_home),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }
    }
}
