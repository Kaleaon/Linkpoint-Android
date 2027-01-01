package app.linkpoint.viewer.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.LoadUrlValidationResult
import app.linkpoint.core.model.LoadUrlValidator
import app.linkpoint.core.model.ScriptPermissionPrompt
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.themedContainerOutlinedButtonBorder
import app.linkpoint.viewer.ui.components.themedContainerOutlinedButtonColors
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Critical security modal shown when an in-world script requests `PERMISSION_DEBIT` (`0x0002`)
 * or elevated transfer (`0x80000`). Defaults visual emphasis to `Deny` with error-container styling
 * and logs the user's decision into nearby chat via `ViewerSession.answerScriptPermission`.
 */
@Composable
fun ScriptCautionModal(
    prompt: ScriptPermissionPrompt,
    onDeny: () -> Unit,
    onGrant: () -> Unit,
    onIgnore: () -> Unit = onDeny,
    onBlockObject: (() -> Unit)? = null,
    isConnected: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    val objectLabel = prompt.objectName.ifBlank { stringResource(ViewerResourceBridge.stringResByName("system_dialog_scripted_object_fallback", "Scripted Object")) }
    val ownerLabel = prompt.objectOwner.ifBlank { stringResource(ViewerResourceBridge.stringResByName("system_dialog_unknown_fallback", "Unknown")) }
    val permsLabel = prompt.permissionLabels.joinToString(", ")
    val title = if (prompt.isDebitRequest) {
        stringResource(FeatureWorldToolsR.string.social_script_caution_debit_title)
    } else {
        stringResource(FeatureWorldToolsR.string.social_script_caution_elevated_title)
    }
    val warningBody = if (prompt.isDebitRequest) {
        stringResource(FeatureWorldToolsR.string.social_script_caution_debit_body)
    } else {
        stringResource(FeatureWorldToolsR.string.social_script_caution_elevated_body, permsLabel)
    }

    val cautionAnnouncement = stringResource(
        FeatureWorldToolsR.string.social_script_caution_announcement,
        title,
        objectLabel,
        ownerLabel,
        warningBody,
    )
    val isolatedObjectLabel = LocaleFormatters.isolateBidi(objectLabel)
    val isolatedOwnerLabel = LocaleFormatters.isolateBidi(ownerLabel)
    val ownerSubtitle = stringResource(ViewerResourceBridge.stringResByName("shell_notification_center_owner", "%1\$s · Owner: %2\$s"), isolatedObjectLabel, isolatedOwnerLabel)
    val ignorePermCd = stringResource(ViewerResourceBridge.stringResByName("social_script_perm_ignore_cd", "Ignore %1\$s request from %2\$s (Owner: %3\$s)"), permsLabel, isolatedObjectLabel, isolatedOwnerLabel)
    val blockObjectCd = stringResource(ViewerResourceBridge.stringResByName("social_script_perm_block_object_cd", "Block object %1\$s (Owner: %2\$s)"), isolatedObjectLabel, isolatedOwnerLabel)
    val look = LocalLinkpointLook.current

    ThemedDialog(
        title = title,
        subtitle = ownerSubtitle,
        accentColor = cs.error,
        onDismissRequest = onIgnore,
        closeTestTag = "script_caution_close",
        equalWidthButtons = true,
        maxWidth = 440.dp,
        modifier = Modifier.testTag("script_caution_modal"),
        dismissButton = {
            val grantPermCd = stringResource(ViewerResourceBridge.stringResByName("social_script_perm_grant_cd", "Grant %1\$s to %2\$s (Owner: %3\$s)"), permsLabel, isolatedObjectLabel, isolatedOwnerLabel)
            ThemedButton(
                onClick = onGrant,
                enabled = isConnected,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = grantPermCd
                    }
                    .testTag("script_caution_grant"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("shell_notification_center_grant", "Grant")))
            }
        },
        confirmButton = {
            val contentCs = MaterialTheme.colorScheme
            val denyPermCd = stringResource(ViewerResourceBridge.stringResByName("social_script_perm_deny_cd", "Deny %1\$s for %2\$s (Owner: %3\$s)"), permsLabel, isolatedObjectLabel, isolatedOwnerLabel)
            ThemedButton(
                onClick = onDeny,
                enabled = isConnected,
                colors = ButtonDefaults.buttonColors(
                    containerColor = contentCs.error,
                    contentColor = contentCs.onError,
                ),
                modifier = Modifier
                    .weight(1f)
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = denyPermCd
                    }
                    .testTag("script_caution_deny"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("shell_notification_center_deny", "Deny")), fontWeight = FontWeight.Bold)
            }
        },
    ) {
        val frostedCs = MaterialTheme.colorScheme
        if (!isConnected) {
            SimulatorReconnectingBanner(testTag = "script_caution_reconnecting_banner")
        }
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = look.badgeShape,
                containerColor = frostedCs.subtleContainerTint(ContainerTone.ERROR, highContrast = look.highContrast),
                border = LocalLinkpointLook.current.borderStroke(color = frostedCs.error),
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = LinkpointIcons.Status.SecurityAlert,
                        contentDescription = null,
                        tint = frostedCs.error,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                if (permsLabel.isNotBlank()) {
                    Text(
                        text = permsLabel,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = frostedCs.error,
                        modifier = Modifier.linkpointHeading(),
                    )
                }
                Text(
                    text = warningBody,
                    style = MaterialTheme.typography.bodyMedium,
                    color = frostedCs.onSurface,
                    modifier = Modifier.linkpointAssertiveAlert(
                        announcement = cautionAnnouncement,
                    ),
                )
            }
        }

        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            shape = look.cardShape,
            containerColor = frostedCs.surfaceContainerLowest,
            contentColor = frostedCs.onSurface,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.shell_notification_center_requested, permsLabel),
                style = MaterialTheme.typography.labelMedium,
                color = frostedCs.error,
                modifier = Modifier.padding(LocalLinkpointLook.current.densityTokens.cardContentPadding),
            )
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            if (onBlockObject != null) {
                ThemedButton(
                    onClick = onBlockObject,
                    enabled = isConnected,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics {
                            contentDescription = blockObjectCd
                        }
                        .testTag("script_caution_block_object"),
                ) {
                    Icon(LinkpointIcons.Action.BlockBan, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(LocalLinkpointDensity.current.microSpacing))
                    Text(stringResource(ViewerResourceBridge.stringResByName("system_dialog_block_object", "Block object")))
                }
            }
            ThemedButton(
                onClick = onIgnore,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .semantics {
                        contentDescription = ignorePermCd
                    }
                    .testTag("script_caution_ignore"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("shell_root_ignore", "Ignore")))
            }
        }
    }
}

/**
 * Dedicated blocking modal dialog for urgent simulator alerts (`AgentAlertMessage` with
 * `modal = true` and `ImDialog.MESSAGE_BOX`). Requires tapping `OK` to dismiss so residents
 * never miss region restart warnings or estate notices.
 */
@Composable
fun SimulatorAlertModalDialog(
    host: ViewerHost,
) {
    val active by host.activeModalAlert.collectAsStateWithLifecycle()
    val item = active ?: return
    val cs = MaterialTheme.colorScheme

    val subtitleText = if (item.subtitle.isNotBlank()) {
        stringResource(FeatureWorldToolsR.string.shell_notification_center_from, LocaleFormatters.isolateBidi(item.subtitle))
    } else {
        null
    }

    ThemedDialog(
        title = item.title,
        subtitle = subtitleText,
        accentColor = cs.primary,
        onDismissRequest = {},
        showCloseButton = false,
        canDismiss = false,
        maxWidth = 440.dp,
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
        modifier = Modifier.testTag("simulator_alert_modal_dialog"),
        confirmButton = {
            ThemedButton(
                onClick = { host.acknowledgeModalAlert(item.id) },
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("simulator_alert_modal_ok"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("shell_notification_center_ok", "OK")))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            modifier = Modifier.fillMaxWidth(),
        ) {
            ThemedSurface(
                role = ThemedSurfaceRole.BADGE,
                shape = LocalLinkpointLook.current.badgeShape,
                containerColor = contentCs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.18f),
                border = LocalLinkpointLook.current.borderStroke(color = contentCs.themedBorderTint(contentCs.primaryContainer, alpha = 0.35f)),
                modifier = Modifier.size(40.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = LinkpointIcons.Comms.Notifications,
                        contentDescription = null,
                        tint = contentCs.primary,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
            if (item.body.isNotBlank()) {
                Text(
                    text = item.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentCs.onSurface,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("simulator_alert_modal_body"),
                )
            }
        }
    }
}

/**
 * Confirmation modal for `LoadURL` (`Low 194`) and `IM_GOTO_URL` (`28`) links.
 * Displays sender details, full destination host, and full URL, and permits launching
 * only validated `https` or `http` URLs.
 */
@Composable
fun LoadUrlCautionModal(
    host: ViewerHost,
) {
    val record by host.pendingWebLinkModal.collectAsStateWithLifecycle()
    val item = record ?: return
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val validation = remember(item.url) { LoadUrlValidator.validate(item.url) }
    var launchError by remember(item.id, item.url) { mutableStateOf<String?>(null) }
    var linkCopied by remember(item.id, item.url) { mutableStateOf(false) }

    val fromSubtitle = if (item.subtitle.isNotBlank()) {
        stringResource(FeatureWorldToolsR.string.shell_notification_center_from, LocaleFormatters.isolateBidi(item.subtitle))
    } else {
        null
    }

    val useEqualWidthButtons = currentEffectiveFontScale() < 1.5f
    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.shell_notification_center_open_external_web_link),
        subtitle = fromSubtitle,
        accentColor = cs.primary,
        onDismissRequest = { host.dismissWebLinkCaution(markRead = true) },
        equalWidthButtons = useEqualWidthButtons,
        maxWidth = 440.dp,
        modifier = Modifier.testTag("load_url_caution_modal"),
        dismissButton = {
            ThemedButton(
                onClick = { host.dismissWebLinkCaution(markRead = true) },
                modifier = Modifier
                    .then(if (useEqualWidthButtons) Modifier.weight(1f) else Modifier)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("load_url_cancel"),
                variant = ThemedButtonVariant.OUTLINED,
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("shell_login_cancel", "Cancel")))
            }
        },
        confirmButton = {
            ThemedButton(
                enabled = validation is LoadUrlValidationResult.Valid,
                onClick = {
                    val valid = validation as? LoadUrlValidationResult.Valid ?: return@ThemedButton
                    launchError = null
                    linkCopied = false
                    runCatching {
                        val intent = Intent(Intent.ACTION_VIEW, valid.url.toUri()).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        context.startActivity(intent)
                    }.onSuccess {
                        host.session.markWebLinkOpened(item.id)
                        host.dismissWebLinkCaution(markRead = false)
                    }.onFailure { err ->
                        launchError = when (err) {
                            is ActivityNotFoundException ->
                                context.getString(ViewerResourceBridge.stringResByName("world_shared_media_error_no_browser", "No browser app is available to open this link."))

                            else -> err.toUserFacingError(
                                context,
                                fallbackResId = ViewerResourceBridge.stringResByName("shell_grid_splash_open_link_failed", "Could not open link in an external browser."),
                            )
                        }
                    }
                },
                modifier = Modifier
                    .then(if (useEqualWidthButtons) Modifier.weight(1f) else Modifier)
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("load_url_open"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("shell_notification_center_open_link", "Open Link")))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        if (item.body.isNotBlank()) {
            Text(
                text = item.body,
                style = MaterialTheme.typography.bodyMedium,
                color = contentCs.onSurfaceVariant,
            )
        }

        when (validation) {
            is LoadUrlValidationResult.Valid -> {
                ThemedSurface(
                    role = ThemedSurfaceRole.CARD,
                    containerColor = contentCs.surfaceContainerLowest,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(LocalLinkpointLook.current.densityTokens.cardPadding),
                        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    ) {
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.shell_notification_center_destination_host, validation.host),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.primary,
                            modifier = Modifier.testTag("load_url_host"),
                        )
                        Text(
                            text = validation.url,
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier.testTag("load_url_full"),
                        )
                    }
                }
                Text(
                    text = stringResource(FeatureWorldToolsR.string.shell_notification_center_this_link_will_open_in),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                )
            }

            is LoadUrlValidationResult.Rejected -> {
                ThemedInlineStatusBanner(
                    message = stringResource(FeatureWorldToolsR.string.shell_notification_center_blocked_unsafe_link, validation.reason),
                    tone = StatusBadgeTone.ERROR,
                    icon = null,
                    modifier = Modifier.testTag("load_url_rejected_reason"),
                )
            }
        }

        launchError?.let { errMsg ->
            val validUrl = (validation as? LoadUrlValidationResult.Valid)?.url ?: item.url
            ThemedInlineStatusBanner(
                message = errMsg,
                tone = StatusBadgeTone.ERROR,
                icon = null,
                modifier = Modifier.testTag("load_url_launch_error"),
                bottomAction = {
                    ThemedButton(
                        onClick = {
                            val cm = context.getSystemService(ClipboardManager::class.java)
                            cm?.setPrimaryClip(ClipData.newPlainText(context.getString(FeatureWorldToolsR.string.shell_notification_web_link_clipboard_label), validUrl))
                            linkCopied = true
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("load_url_copy_link"),
                        variant = ThemedButtonVariant.OUTLINED,
                        colors = themedContainerOutlinedButtonColors(contentColor = contentCs.error),
                        border = themedContainerOutlinedButtonBorder(borderColor = contentCs.error),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Copy,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                        Text(stringResource(if (linkCopied) ViewerResourceBridge.stringResByName("shell_action_link_copied", "Link Copied") else ViewerResourceBridge.stringResByName("shell_action_copy_link", "Copy Link")))
                    }
                },
            )
        }
    }
}
