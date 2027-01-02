package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.NotificationPayload
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.RegionRestartState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.data.IgnoredAlertRecord
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckboxRow
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.linkpointAssertiveAlert
import app.linkpoint.viewer.ui.components.linkpointHeading
import java.util.UUID

@Composable
internal fun RegionRestartSheetContent(
    record: NotificationRecord,
    restartState: RegionRestartState?,
    landmarks: List<RegionRestartLandmarkOption>,
    isConnected: Boolean,
    reconnectingNotice: String?,
    queueSize: Int,
    onTeleportToLandmark: (RegionRestartLandmarkOption) -> Unit,
    onTeleportHome: () -> Unit,
    onStay: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onClose: () -> Unit = onDismiss,
) {
    RegionRestartEvacuationSheet(
        record = record,
        restartState = restartState,
        landmarks = landmarks,
        isConnected = isConnected,
        reconnectingNotice = reconnectingNotice,
        queueSize = queueSize,
        onTeleportToLandmark = onTeleportToLandmark,
        onTeleportHome = onTeleportHome,
        onStay = onStay,
        onDismiss = onDismiss,
        onClose = onClose,
        modifier = modifier,
    )
}

@Composable
internal fun RegionRestartEvacuationSheet(
    record: NotificationRecord,
    restartState: RegionRestartState?,
    landmarks: List<RegionRestartLandmarkOption>,
    modifier: Modifier = Modifier,
    isConnected: Boolean = true,
    reconnectingNotice: String? = null,
    queueSize: Int = 1,
    onTeleportToLandmark: (RegionRestartLandmarkOption) -> Unit,
    onTeleportHome: () -> Unit,
    onStay: () -> Unit,
    onDismiss: () -> Unit,
    onClose: () -> Unit = onDismiss,
    nowMsProvider: () -> Long = System::currentTimeMillis,
) {
    val cs = MaterialTheme.colorScheme
    val resolvedTitle = localizedNotificationTitle(record)
    val resolvedBody = localizedNotificationBody(record)
    val regionName = restartState?.regionName?.takeIf { it.isNotBlank() }
    val headline = if (regionName != null) {
        stringResource(R.string.region_restart_title_region, regionName)
    } else {
        resolvedTitle.ifBlank { stringResource(R.string.system_dialog_region_restart_fallback) }
    }
    val bodyText = if (record.payload is NotificationPayload.RegionRestart) {
        resolvedBody
    } else {
        restartState?.rawMessage?.takeIf { it.isNotBlank() } ?: resolvedBody
    }
    val announcementText = stringResource(R.string.system_dialog_estate_message_announcement, headline, bodyText)
    val remainingSeconds = rememberRestartRemainingSeconds(
        restartAtMs = restartState?.restartAtMs,
        nowMsProvider = nowMsProvider,
    )
    var selectedLandmarkId by remember(record.id) { mutableStateOf<UUID?>(null) }
    val selectedLandmark = remember(landmarks, selectedLandmarkId) {
        landmarks.firstOrNull { it.assetId == selectedLandmarkId } ?: landmarks.firstOrNull()
    }

    SystemDialogSheetContainer(
        categoryLabel = stringResource(R.string.system_dialog_category_estate_message),
        icon = LinkpointIcons.Status.Warning,
        queueSize = queueSize,
        onClose = onClose,
        modifier = modifier,
        sheetTestTag = "region_restart_sheet",
        transitionAudioKey = "region_restart:${record.id}",
    ) {
        val stackHeader = currentEffectiveFontScale() >= LARGE_FONT_COLLAPSE_SCALE_THRESHOLD
        if (stackHeader) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = headline,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .linkpointHeading()
                        .testTag("region_restart_headline"),
                )
                if (remainingSeconds != null) {
                    RegionRestartCountdownBadge(
                        remainingSeconds = remainingSeconds,
                        testTagName = "region_restart_countdown",
                    )
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = headline,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    modifier = Modifier
                        .weight(1f)
                        .linkpointHeading()
                        .testTag("region_restart_headline"),
                )
                if (remainingSeconds != null) {
                    RegionRestartCountdownBadge(
                        remainingSeconds = remainingSeconds,
                        testTagName = "region_restart_countdown",
                    )
                }
            }
        }

        Text(
            text = bodyText,
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.linkpointAssertiveAlert(
                announcement = announcementText,
            ),
        )

        if (!reconnectingNotice.isNullOrBlank()) {
            ThemedInlineStatusBanner(
                message = reconnectingNotice,
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag("region_restart_reconnecting_notice"),
            )
        }

        if (landmarks.isNotEmpty() && selectedLandmark != null) {
            RegionRestartLandmarkPicker(
                landmarks = landmarks,
                selectedLandmark = selectedLandmark,
                onSelectLandmark = { selectedLandmarkId = it.assetId },
                selectorTestTag = "region_restart_landmark_selector",
                optionTagPrefix = "region_restart_landmark_option",
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            if (selectedLandmark != null) {
                ThemedButton(
                    onClick = { onTeleportToLandmark(selectedLandmark) },
                    enabled = isConnected,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("region_restart_teleport_landmark"),
                ) {
                    Text(
                        text = stringResource(R.string.region_restart_teleport_landmark),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                AdaptiveCompactActionRow(
                    primaryAction = { actionModifier ->
                        ThemedButton(
                            onClick = onTeleportHome,
                            enabled = isConnected,
                            variant = ThemedButtonVariant.OUTLINED,
                            border = LocalLinkpointLook.current.borderStroke(color = cs.primary),
                            modifier = actionModifier.testTag("region_restart_teleport_home"),
                        ) {
                            Text(
                                text = stringResource(R.string.region_restart_teleport_home),
                                color = cs.primary,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    secondaryAction = { actionModifier ->
                        ThemedButton(
                            onClick = onStay,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = actionModifier.testTag("region_restart_stay"),
                        ) {
                            Text(
                                text = stringResource(R.string.region_restart_stay),
                                color = cs.onSurfaceVariant,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    },
                )
            } else {
                ThemedButton(
                    onClick = onTeleportHome,
                    enabled = isConnected,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("region_restart_teleport_home"),
                ) {
                    Text(
                        text = stringResource(R.string.region_restart_teleport_home),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                AdaptiveCompactActionRow(
                    primaryAction = { actionModifier ->
                        ThemedButton(
                            onClick = onStay,
                            variant = ThemedButtonVariant.OUTLINED,
                            border = LocalLinkpointLook.current.borderStroke(color = cs.primary),
                            modifier = actionModifier.testTag("region_restart_stay"),
                        ) {
                            Text(
                                text = stringResource(R.string.region_restart_stay),
                                color = cs.primary,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    },
                    secondaryAction = { actionModifier ->
                        ThemedButton(
                            onClick = onDismiss,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = actionModifier.testTag("region_restart_dismiss"),
                        ) {
                            Text(
                                text = stringResource(R.string.region_restart_dismiss),
                                color = cs.onSurfaceVariant,
                            )
                        }
                    },
                )
            }
        }
    }
}

@Composable
internal fun SimulatorAlertSheetContent(
    record: NotificationRecord,
    queueSize: Int,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onDismissAndIgnore: ((displayLabel: String?) -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val resolvedSubtitle = localizedNotificationSubtitle(record)
    val resolvedBody = localizedNotificationBody(record)
    val canSuppress = onDismissAndIgnore != null && IgnoredAlertRecord.canSuppress(record)
    var dontShowAgain by remember(record.id) { mutableStateOf(false) }
    val resolvedDisplayLabel = remember(resolvedSubtitle, resolvedBody, record) {
        resolvedSubtitle.trim().takeIf { it.isNotEmpty() }
            ?: IgnoredAlertRecord.defaultLabelFor(record)
    }
    SystemDialogSheetContainer(
        categoryLabel = if (record.senderIsObject) {
            stringResource(R.string.system_dialog_category_object_alert)
        } else {
            stringResource(R.string.system_dialog_category_simulator_alert)
        },
        icon = LinkpointIcons.Comms.Notifications,
        queueSize = queueSize,
        onClose = onDismiss,
        modifier = modifier,
        sheetTestTag = "simulator_alert_sheet",
        transitionAudioKey = "simulator_alert:${record.id}",
    ) {
        if (resolvedSubtitle.isNotBlank()) {
            Text(
                text = resolvedSubtitle,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.linkpointHeading(),
            )
        }
        Text(
            text = resolvedBody,
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (canSuppress) {
            ThemedCheckboxRow(
                title = stringResource(R.string.simulator_alert_dont_show_again),
                checked = dontShowAgain,
                onCheckedChange = { dontShowAgain = it },
                modifier = Modifier.testTag("simulator_alert_dont_show_again"),
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
        ) {
            ThemedButton(
                onClick = {
                    if (canSuppress && dontShowAgain) {
                        onDismissAndIgnore(resolvedDisplayLabel)
                    } else {
                        onDismiss()
                    }
                },
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("simulator_alert_dismiss"),
            ) {
                Text(stringResource(R.string.shell_notification_center_dismiss))
            }
        }
    }
}
