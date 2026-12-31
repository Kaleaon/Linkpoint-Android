package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.viewer.LocalGridRuntime
import app.linkpoint.viewer.LocalGridService
import app.linkpoint.viewer.LocalGridStatus
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.security.SensitiveClipboard
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.viewerStringResource
import kotlinx.coroutines.launch
import app.linkpoint.feature.settings.R as SettingsR

@Composable
fun LocalRegionSettingsPanel(
    accentColor: androidx.compose.ui.graphics.Color,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val prefs = remember(context) { Prefs(context) }
    val status by LocalGridRuntime.status.collectAsStateWithLifecycle()
    var enabled by remember { mutableStateOf(prefs.localGridEnabled) }
    var shareable by remember { mutableStateOf(prefs.localGridShareable) }
    var previousStatus by remember { mutableStateOf<LocalGridStatus?>(null) }
    var statusLiveAnnouncement by remember { mutableStateOf<String?>(null) }
    var clipboardNotice by remember { mutableStateOf<String?>(null) }
    val loginUrl = (status as? LocalGridStatus.Hosting)?.loginUrl
    val inviteCode = (status as? LocalGridStatus.Hosting)?.inviteCode
    val effectiveEnabled = enabled || status is LocalGridStatus.Starting || status is LocalGridStatus.Hosting

    LaunchedEffect(status, shareable) {
        if (status is LocalGridStatus.Failed) enabled = false
        val prev = previousStatus
        if (prev != null && prev != status) {
            statusLiveAnnouncement = when (status) {
                is LocalGridStatus.Starting -> context.getString(SettingsR.string.settings_local_region_announce_starting)

                is LocalGridStatus.Hosting -> if (shareable) {
                    context.getString(SettingsR.string.settings_local_region_announce_hosting_lan)
                } else {
                    context.getString(SettingsR.string.settings_local_region_announce_hosting_device)
                }

                is LocalGridStatus.Stopped -> context.getString(SettingsR.string.settings_local_region_announce_stopped)

                is LocalGridStatus.Failed -> null
            }
        }
        previousStatus = status
    }

    fun applySettings(
        run: Boolean,
        lan: Boolean,
    ) {
        enabled = run
        shareable = lan
        prefs.localGridEnabled = run
        prefs.localGridShareable = lan
        val intent =
            Intent(context, LocalGridService::class.java)
                .putExtra(LocalGridService.EXTRA_ENABLED, run)
                .putExtra(LocalGridService.EXTRA_SHAREABLE, lan)
        if (run) {
            try {
                context.startForegroundService(intent)
            } catch (e: Exception) {
                enabled = false
                prefs.localGridEnabled = false
                LocalGridRuntime.update(
                    LocalGridStatus.Failed(
                        e.message ?: context.getString(SettingsR.string.settings_local_region_service_start_failed),
                    ),
                )
            }
        } else {
            context.stopService(intent)
            LocalGridRuntime.update(LocalGridStatus.Stopped)
        }
    }

    ThemedToolPanel(
        title = viewerStringResource("settings_local_region_panel_title", "Your Local Region"),
        subtitle =
        when {
            status is LocalGridStatus.Starting -> viewerStringResource("settings_local_region_status_starting", "Starting the single-region simulator")
            status is LocalGridStatus.Hosting && shareable -> viewerStringResource("settings_local_region_status_hosting_lan", "Running · visitors on this Wi-Fi/LAN can join")
            status is LocalGridStatus.Hosting -> viewerStringResource("settings_local_region_status_hosting_device", "Running · this device only")
            status is LocalGridStatus.Failed -> viewerStringResource("settings_local_region_status_failed", "Could not start · %1\$s", (status as LocalGridStatus.Failed).message)
            else -> viewerStringResource("settings_local_region_status_idle", "Host the fixed Linkpoint single-region sandbox")
        },
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag("settings_local_region_panel"),
    ) {
        Text(
            viewerStringResource("shell_more_a_compact_single_region_opensim", "A compact, single-region OpenSim-compatible sandbox with terrain, objects, local chat and a starter inventory. Resident names and inventory identities are saved on this device. After starting it, choose On-device Local Region on the login screen. Public-internet hosting, scripts and physics are not available in this first runtime."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ThemedSwitchRow(
            title = viewerStringResource("settings_run_local_region", "Run local region"),
            summary = stringResource(
                if (effectiveEnabled) {
                    SettingsR.string.settings_local_region_enabled_summary
                } else {
                    SettingsR.string.settings_local_region_disabled_summary
                },
            ),
            checked = effectiveEnabled,
            onCheckedChange = { applySettings(it, shareable) },
            modifier = Modifier.testTag("settings_local_region_toggle"),
        )
        Text(viewerStringResource("shell_more_access", "Access"), style = MaterialTheme.typography.labelLarge)
        Column(Modifier.selectableGroup()) {
            listOf(
                false to SettingsR.string.settings_local_region_access_device_only,
                true to SettingsR.string.settings_local_region_access_share_lan,
            ).forEach { (lan, labelRes) ->
                ThemedRadioRow(
                    title = stringResource(labelRes),
                    summary = stringResource(
                        if (lan) {
                            SettingsR.string.settings_local_region_lan_summary
                        } else {
                            SettingsR.string.settings_local_region_device_summary
                        },
                    ),
                    selected = shareable == lan,
                    onClick = { applySettings(effectiveEnabled, lan) },
                    modifier =
                    Modifier.testTag(
                        if (lan) "settings_local_region_lan" else "settings_local_region_device",
                    ),
                )
            }
        }
        if (!statusLiveAnnouncement.isNullOrBlank()) {
            Box(
                modifier =
                Modifier
                    .size(1.dp)
                    .linkpointPoliteStatus(announcement = statusLiveAnnouncement)
                    .testTag("settings_local_region_live_status"),
            )
        }
        if (loginUrl != null && status is LocalGridStatus.Hosting) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(loginUrl, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                ThemedEntityActionButton(
                    actionLabel = viewerStringResource("shell_more_copy", "Copy"),
                    entityName = viewerStringResource("settings_local_region_entity_login_url", "Login URL"),
                    style = EntityActionButtonStyle.TEXT,
                    onClick = {
                        scope.launch {
                            clipboard.setClipEntry(
                                ClipData.newPlainText(context.getString(SettingsR.string.settings_local_region_clipboard_login_url_label), loginUrl).toClipEntry(),
                            )
                            clipboardNotice = context.getString(SettingsR.string.settings_local_region_copied_login_url)
                        }
                    },
                )
            }
            if (shareable && inviteCode != null) {
                var showLocalRegionQr by rememberSaveable { mutableStateOf(false) }
                val tlsFingerprintSha256 = (status as? LocalGridStatus.Hosting)?.tlsFingerprintSha256
                val localRegionQrPayload = remember(loginUrl, inviteCode, tlsFingerprintSha256) {
                    PairingPayloadCodec.encodeLocalRegion(
                        loginUrl = loginUrl,
                        inviteCode = inviteCode,
                        tlsFingerprintSha256 = tlsFingerprintSha256,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        viewerStringResource("shell_more_invite_code", "Invite code: %1\$s", inviteCode),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    ThemedEntityActionButton(
                        actionLabel = viewerStringResource("shell_more_copy", "Copy"),
                        entityName = viewerStringResource("settings_local_region_entity_invite_code", "Invite code"),
                        style = EntityActionButtonStyle.TEXT,
                        onClick = {
                            scope.launch {
                                clipboard.setClipEntry(
                                    SensitiveClipboard
                                        .newPlainText(context.getString(SettingsR.string.settings_local_region_clipboard_invite_code_label), inviteCode, isSensitive = true)
                                        .toClipEntry(),
                                )
                                clipboardNotice = context.getString(SettingsR.string.settings_local_region_copied_invite_code)
                            }
                        },
                    )
                }
                if (localRegionQrPayload != null) {
                    ThemedButton(
                        onClick = { showLocalRegionQr = true },
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier =
                        Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("settings_local_region_show_qr"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.QrCode,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                        Text(viewerStringResource("qr_action_show", "Show QR"))
                    }
                    if (showLocalRegionQr) {
                        FeatureSettingsHostBridge.host.QrPairingSheet(
                            title = viewerStringResource("qr_sheet_title_local_region", "Share Local Region"),
                            qrPayload = localRegionQrPayload,
                            summaryRows = listOf(
                                viewerStringResource("qr_summary_login_url", "Login URL") to loginUrl,
                                viewerStringResource("qr_summary_invite_code", "Invite Code") to inviteCode,
                            ),
                            isSensitive = true,
                            copyActionLabel = viewerStringResource("qr_copy_invite", "Copy Invite"),
                            onCopyClick = {
                                scope.launch {
                                    clipboard.setClipEntry(
                                        SensitiveClipboard
                                            .newPlainText(context.getString(SettingsR.string.settings_local_region_clipboard_invite_label), localRegionQrPayload, isSensitive = true)
                                            .toClipEntry(),
                                    )
                                    clipboardNotice = context.getString(SettingsR.string.settings_local_region_copied_pairing_uri)
                                }
                            },
                            onDismiss = { showLocalRegionQr = false },
                        )
                    }
                }
                Text(
                    viewerStringResource("shell_more_add_this_login_url_as", "Add this login URL as a custom grid on the visiting Linkpoint, then use the invite code as its password. Anyone with the shared code can choose a resident name. Use trusted Wi-Fi only; traffic is not encrypted."),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            val copiedMessage = clipboardNotice
            if (!copiedMessage.isNullOrBlank()) {
                Text(
                    text = copiedMessage,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier =
                    Modifier
                        .linkpointPoliteStatus()
                        .testTag("settings_local_region_clipboard_status"),
                )
            }
        } else if (status is LocalGridStatus.Failed) {
            Text(
                (status as LocalGridStatus.Failed).message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier =
                Modifier
                    .linkpointAssertiveAlert()
                    .testTag("settings_local_region_error"),
            )
        } else if (shareable && effectiveEnabled) {
            Text(
                viewerStringResource("shell_more_the_share_address_appears_after", "The share address appears after the server starts. Visitors enter it as a custom grid login URL."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
