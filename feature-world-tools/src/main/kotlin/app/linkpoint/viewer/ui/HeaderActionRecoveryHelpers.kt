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
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedSurface

/**
 * Direct Settings recovery list item rendered inside the Account Hub sheet.
 * Preserves the 48.dp minimum touch target height across all shells.
 */
@Composable
fun AccountHubSettingsListItem(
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
        headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("shell_login_settings", "Settings"))) },
        supportingContent = { Text(stringResource(ViewerResourceBridge.stringResByName("more_settings_subtitle", "Themes, layout packs & graphics"))) },
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("account_hub_settings_button"),
        role = Role.Button,
        onClick = onClick,
    )
}

/**
 * Surface-framed Settings recovery card for the Account Hub sheet.
 */
@Composable
fun AccountHubSettingsRecoveryCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedSurface( // guardrail-allow-non-overlay-surface: Account Hub modal sheet recovery card, not a floating canvas overlay
        containerColor = cs.hudOverlaySurface(look),
        modifier = modifier.fillMaxWidth(),
    ) {
        AccountHubSettingsListItem(onClick = onClick)
    }
}
