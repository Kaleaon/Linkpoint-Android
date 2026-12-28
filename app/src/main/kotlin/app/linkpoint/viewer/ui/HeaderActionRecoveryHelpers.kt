package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.OverflowMenuAction
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.audioClickable

/**
 * Builds the direct Settings recovery action for the compact header overflow menu.
 * Uses `playInteractionSound = false` to match modal/navigation overflow actions.
 */
@Composable
internal fun buildHeaderOverflowSettingsAction(
    onOpenSettings: () -> Unit,
): OverflowMenuAction = OverflowMenuAction(
    label = stringResource(R.string.shell_login_settings),
    icon = LinkpointIcons.Nav.Settings,
    onClick = onOpenSettings,
    testTag = "topbar_settings_menu_item",
    playInteractionSound = false,
)

/**
 * Direct Settings recovery list item rendered inside the Account Hub sheet.
 * Preserves the 48.dp minimum touch target height across all shells.
 */
@Composable
internal fun AccountHubSettingsListItem(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    SafeListItem(
        leadingContent = {
            Icon(
                imageVector = LinkpointIcons.Nav.Settings,
                contentDescription = null,
                tint = cs.primary,
            )
        },
        headlineContent = { Text(stringResource(R.string.shell_login_settings)) },
        supportingContent = { Text(stringResource(R.string.more_settings_subtitle)) },
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .audioClickable(role = Role.Button, onClick = onClick)
            .testTag("account_hub_settings_button"),
    )
}

/**
 * Surface-framed Settings recovery card for the Account Hub sheet.
 */
@Composable
internal fun AccountHubSettingsRecoveryCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedSurface(
        shape = MaterialTheme.shapes.medium,
        containerColor = cs.hudOverlaySurface(look),
        border = look.borderStroke(cs.outlineVariant),
        modifier = modifier.fillMaxWidth(),
    ) {
        AccountHubSettingsListItem(onClick = onClick)
    }
}
