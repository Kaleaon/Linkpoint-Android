package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.theme.themedSurfaceTint
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Compact active-account scope banner shown at the top of per-account settings surfaces
 * (Presence & Auto-Response, Keyword Alerts, and RLVa) with an inline reset-for-account action
 * guarded by [ConfirmDestructiveDialog].
 */
@Composable
fun AccountScopeBanner(
    residentName: String,
    gridLabel: String,
    onResetForAccount: () -> Unit,
    modifier: Modifier = Modifier,
    resetButtonTestTag: String? = null,
    confirmResetTitle: String? = null,
    confirmResetMessage: String? = null,
    confirmResetActionLabel: String? = null,
    confirmDialogConfirmTestTag: String = "confirm_destructive_confirm",
    confirmDialogDismissTestTag: String = "confirm_destructive_dismiss",
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val cleanResident = residentName.trim().ifBlank { "Resident" }
    val cleanGrid = gridLabel.trim().ifBlank { "Second Life" }
    val initials = remember(cleanResident) { formatAccountScopeInitials(cleanResident) }
    var showResetConfirm by remember { mutableStateOf(false) }

    ThemedSurface(
        modifier = modifier.fillMaxWidth(),
        shape = look.tileShape,
        containerColor = cs.surfaceContainerHigh,
        borderColor = cs.themedBorderTint(cs.primary, 0.28f),
        contentPadding = densityTokens.cardContentPadding,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            ) {
                ThemedInitialsBadge(
                    text = initials,
                    baseSize = 32.dp,
                    containerColor = contentCs.themedSurfaceTint(contentCs.primary, 0.16f),
                    contentColor = contentCs.primary,
                    textStyle = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(densityTokens.microSpacing),
                ) {
                    Text(
                        text = stringResource(UiComponentsR.string.account_scope_saved_for, cleanResident),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = contentCs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(UiComponentsR.string.account_scope_grid_subtitle, cleanGrid),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                ThemedButton(
                    onClick = { showResetConfirm = true },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .then(
                            if (resetButtonTestTag != null) {
                                Modifier.testTag(resetButtonTestTag)
                            } else {
                                Modifier
                            },
                        ),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.ResetUndo,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(densityTokens.compactSpacing))
                    Text(
                        text = stringResource(UiComponentsR.string.account_scope_reset_action),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    if (showResetConfirm) {
        ConfirmDestructiveDialog(
            title = confirmResetTitle ?: stringResource(UiComponentsR.string.account_scope_reset_confirm_title),
            message = confirmResetMessage ?: stringResource(
                UiComponentsR.string.account_scope_reset_confirm_message,
                cleanResident,
                cleanGrid,
            ),
            confirmLabel = confirmResetActionLabel ?: stringResource(UiComponentsR.string.account_scope_reset_confirm_action),
            onConfirm = {
                showResetConfirm = false
                onResetForAccount()
            },
            onDismiss = { showResetConfirm = false },
            confirmTestTag = confirmDialogConfirmTestTag,
            dismissTestTag = confirmDialogDismissTestTag,
        )
    }
}

internal fun formatAccountScopeInitials(residentName: String): String {
    val tokens = residentName
        .trim()
        .split(Regex("[\\s._-]+"))
        .filter { it.isNotEmpty() }
    return when {
        tokens.isEmpty() -> "R"
        tokens.size == 1 -> tokens[0].take(2).uppercase()
        else -> "${tokens[0].first()}${tokens[1].first()}".uppercase()
    }
}
