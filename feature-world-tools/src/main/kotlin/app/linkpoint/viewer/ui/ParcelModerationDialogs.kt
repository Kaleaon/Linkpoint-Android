package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Confirmation dialog for parcel Freeze (`Flags = 0`) and Unfreeze (`Flags = 1`) moderation
 * actions (`FreezeUser`, Low 168). Uses full-width >= 48dp touch targets inside [ThemedDialog].
 */
@Composable
fun ParcelFreezeConfirmDialog(
    residentName: String,
    isConnected: Boolean,
    testTagPrefix: String,
    onFreeze: () -> Unit,
    onUnfreeze: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val isolatedName = LocaleFormatters.isolateBidi(residentName)
    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.parcel_freeze_confirm_title, isolatedName),
        accentColor = cs.error,
        onDismissRequest = onDismiss,
        showCloseButton = false,
        modifier = Modifier.testTag("${testTagPrefix}_dialog"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.parcel_freeze_confirm_message),
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurfaceVariant,
            )
            ThemedButton(
                enabled = isConnected,
                onClick = onFreeze,
                colors = ButtonDefaults.buttonColors(
                    containerColor = contentCs.errorContainer,
                    contentColor = contentCs.onErrorContainer,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${testTagPrefix}_freeze_btn"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("radar_action_freeze", "Freeze")))
            }
            ThemedButton(
                enabled = isConnected,
                onClick = onUnfreeze,
                variant = ThemedButtonVariant.OUTLINED,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = contentCs.error),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${testTagPrefix}_unfreeze_btn"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.parcel_action_unfreeze))
            }
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${testTagPrefix}_cancel_btn"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("social_info_cancel", "Cancel")))
            }
        }
    }
}

/**
 * Confirmation dialog for parcel Eject (`Flags = 0`) and Eject and Ban (`Flags = 1`) moderation
 * actions (`EjectUser`, Low 167). Uses full-width >= 48dp touch targets inside [ThemedDialog].
 */
@Composable
fun ParcelEjectConfirmDialog(
    residentName: String,
    isConnected: Boolean,
    testTagPrefix: String,
    onEjectAndBan: () -> Unit,
    onEjectOnly: () -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val spacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val isolatedName = LocaleFormatters.isolateBidi(residentName)
    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.parcel_eject_confirm_title, isolatedName),
        accentColor = cs.error,
        onDismissRequest = onDismiss,
        showCloseButton = false,
        modifier = Modifier.testTag("${testTagPrefix}_dialog"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.parcel_eject_confirm_message),
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurfaceVariant,
            )
            ThemedButton(
                enabled = isConnected,
                onClick = onEjectAndBan,
                colors = ButtonDefaults.buttonColors(
                    containerColor = contentCs.errorContainer,
                    contentColor = contentCs.onErrorContainer,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${testTagPrefix}_eject_ban_btn"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.parcel_action_eject_and_ban))
            }
            ThemedButton(
                enabled = isConnected,
                onClick = onEjectOnly,
                variant = ThemedButtonVariant.OUTLINED,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = contentCs.error),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${testTagPrefix}_eject_only_btn"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.parcel_action_eject_only))
            }
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("${testTagPrefix}_cancel_btn"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("social_info_cancel", "Cancel")))
            }
        }
    }
}
