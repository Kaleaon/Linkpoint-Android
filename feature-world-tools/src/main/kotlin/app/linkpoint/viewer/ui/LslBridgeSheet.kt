package app.linkpoint.viewer.ui

import android.content.ClipData
import android.content.ClipboardManager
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.tools.LslBridgeConfig
import app.linkpoint.core.tools.LslBridgeConnectionState
import app.linkpoint.core.tools.LslBridgeStatusSnapshot
import app.linkpoint.core.tools.LslBridgeUnavailableReason
import app.linkpoint.core.tools.LslClientBridgeController
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * World HUD modal sheet for controlling the Firestorm-compatible LSL Client Bridge,
 * Flight Assist (up to 4096m), anti-push MoveLock, and the optional bridge provisioning guide.
 */
@Composable
fun LslBridgeControlSheet(
    host: ViewerHost,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    embeddedInSheet: Boolean = false,
) {
    val config by host.lslBridgeConfig.collectAsStateWithLifecycle()
    val status by host.lslBridgeStatus.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by host.session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaCanFly = !rlvaEnabled || (rlvaRestrictions.isEmpty() || host.session.rlva.canFly())
    val cs = MaterialTheme.colorScheme

    val statusText = lslBridgeStatusLabel(status)
    val accent = when {
        status.isNoScriptParcel -> cs.error
        status.isConnected -> cs.primary
        else -> cs.secondary
    }

    ThemedToolPanel(
        title = stringResource(ViewerResourceBridge.stringResByName("lsl_bridge_sheet_title", "LSL Client Bridge")),
        subtitle = statusText,
        accentColor = accent,
        onClose = onClose,
        scrollableBody = true,
        embeddedInSheet = embeddedInSheet,
        modifier = modifier.testTag("lsl_bridge_control_sheet"),
    ) {
        LslBridgeControlsContent(
            config = config,
            status = status,
            rlvaCanFly = rlvaCanFly,
            showEnableToggle = true,
            onSetEnabled = host::setLslBridgeEnabled,
            onSetFlightAssist = host::setLslBridgeFlightAssist,
            onSetMoveLock = host::setLslBridgeMoveLock,
            onSetMoveLockAutoRelease = host::setLslBridgeMoveLockAutoRelease,
            onReconnect = {
                val _ = host.reconnectLslBridge()
            },
        )
    }
}

@Composable
fun lslBridgeStatusLabel(status: LslBridgeStatusSnapshot): String = when (status.connectionState) {
    LslBridgeConnectionState.CONNECTED -> stringResource(FeatureWorldToolsR.string.lsl_bridge_status_connected)

    LslBridgeConnectionState.CONNECTING -> stringResource(FeatureWorldToolsR.string.lsl_bridge_status_connecting)

    LslBridgeConnectionState.DISCONNECTED -> stringResource(FeatureWorldToolsR.string.lsl_bridge_status_disconnected)

    LslBridgeConnectionState.UNAVAILABLE -> when (status.unavailableReason) {
        LslBridgeUnavailableReason.NO_SCRIPT_PARCEL -> stringResource(FeatureWorldToolsR.string.lsl_bridge_status_unavailable_no_script)
        LslBridgeUnavailableReason.NO_BRIDGE_DETECTED -> stringResource(FeatureWorldToolsR.string.lsl_bridge_status_unavailable_no_bridge)
        LslBridgeUnavailableReason.HANDSHAKE_TIMEOUT -> stringResource(FeatureWorldToolsR.string.lsl_bridge_status_unavailable_timeout)
        else -> stringResource(FeatureWorldToolsR.string.lsl_bridge_status_unavailable)
    }
}

/**
 * Shared LSL Client Bridge control panel used in both the World HUD sheet and Settings.
 */
@Composable
fun LslBridgeControlsContent(
    config: LslBridgeConfig,
    status: LslBridgeStatusSnapshot,
    rlvaCanFly: Boolean,
    showEnableToggle: Boolean,
    onSetEnabled: (Boolean) -> Unit,
    onSetFlightAssist: (Boolean) -> Unit,
    onSetMoveLock: (Boolean) -> Unit,
    onSetMoveLockAutoRelease: (Boolean) -> Unit,
    onReconnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val ctx = LocalContext.current
    var showSetupGuide by rememberSaveable { mutableStateOf(false) }
    var copiedFeedback by rememberSaveable { mutableStateOf(false) }

    val controlExtraSpacing = (density.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
    ) {
        if (showEnableToggle) {
            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.lsl_bridge_enable_title),
                summary = if (config.enabled) {
                    stringResource(FeatureWorldToolsR.string.lsl_bridge_enable_summary_on)
                } else {
                    stringResource(FeatureWorldToolsR.string.lsl_bridge_enable_summary_off)
                },
                checked = config.enabled,
                onCheckedChange = onSetEnabled,
                modifier = Modifier
                    .padding(bottom = controlExtraSpacing)
                    .testTag("lsl_bridge_enable_toggle"),
            )
        }

        // Connection status & deterministic negative channel readout.
        ThemedCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("lsl_bridge_status_card"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(density.microSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedInlineStatusBanner(
                        message = lslBridgeStatusLabel(status),
                        tone = when {
                            status.isNoScriptParcel -> StatusBadgeTone.ERROR
                            status.isConnected -> StatusBadgeTone.PRIMARY
                            else -> StatusBadgeTone.NEUTRAL
                        },
                        textStyle = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = FontWeight.SemiBold,
                        ),
                        liveRegionMode = LiveRegionMode.Polite,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("lsl_bridge_status_text"),
                    )
                }
                Text(
                    text = stringResource(
                        FeatureWorldToolsR.string.lsl_bridge_channel_label,
                        status.bridgeChannel?.toString() ?: "—",
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag("lsl_bridge_channel_text"),
                )
                if (!status.bridgeObjectName.isNullOrBlank()) {
                    Text(
                        text = stringResource(
                            FeatureWorldToolsR.string.lsl_bridge_object_version_label,
                            status.bridgeObjectName.orEmpty(),
                            status.bridgeVersion ?: "—",
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                    )
                }
                if (status.isNoScriptParcel) {
                    ThemedInlineStatusBanner(
                        message = stringResource(FeatureWorldToolsR.string.lsl_bridge_no_script_parcel_warning),
                        tone = StatusBadgeTone.ERROR,
                        textStyle = MaterialTheme.typography.bodySmall,
                        liveRegionMode = null,
                        modifier = Modifier.testTag("lsl_bridge_no_script_warning"),
                    )
                } else if (
                    config.enabled &&
                    status.connectionState == LslBridgeConnectionState.UNAVAILABLE &&
                    (
                        status.unavailableReason == LslBridgeUnavailableReason.NO_BRIDGE_DETECTED ||
                            status.unavailableReason == LslBridgeUnavailableReason.HANDSHAKE_TIMEOUT
                        )
                ) {
                    ThemedInlineStatusBanner(
                        message = stringResource(ViewerResourceBridge.stringResByName("lsl_bridge_no_bridge_hint", "No LSL bridge attachment responded. Wear an existing Firestorm LSL Bridge or follow the setup guide below.")),
                        tone = StatusBadgeTone.NEUTRAL,
                        textStyle = MaterialTheme.typography.bodySmall,
                        liveRegionMode = null,
                        modifier = Modifier.testTag("lsl_bridge_no_bridge_hint"),
                    )
                }
            }
        }

        if (config.enabled) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        top = controlExtraSpacing,
                        bottom = if (showSetupGuide) controlExtraSpacing else 0.dp,
                    ),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                val flightAssistSummary = when {
                    !rlvaCanFly -> stringResource(FeatureWorldToolsR.string.lsl_bridge_flight_assist_rlva_blocked)
                    status.flightAssistBoostActive -> stringResource(FeatureWorldToolsR.string.lsl_bridge_flight_assist_active_summary)
                    else -> stringResource(FeatureWorldToolsR.string.lsl_bridge_flight_assist_summary)
                }
                ThemedSwitchRow(
                    title = stringResource(FeatureWorldToolsR.string.lsl_bridge_flight_assist_title),
                    summary = flightAssistSummary,
                    checked = config.flightAssistEnabled,
                    onCheckedChange = onSetFlightAssist,
                    enabled = rlvaCanFly,
                    modifier = Modifier.testTag("lsl_bridge_flight_assist_toggle"),
                )

                val moveLockSummary = when {
                    status.moveLockTemporarilyReleased -> stringResource(FeatureWorldToolsR.string.lsl_bridge_movelock_paused_summary)
                    status.moveLockActive -> stringResource(FeatureWorldToolsR.string.lsl_bridge_movelock_active_summary)
                    else -> stringResource(FeatureWorldToolsR.string.lsl_bridge_movelock_summary)
                }
                ThemedSwitchRow(
                    title = stringResource(FeatureWorldToolsR.string.lsl_bridge_movelock_title),
                    summary = moveLockSummary,
                    checked = config.moveLockEnabled,
                    onCheckedChange = onSetMoveLock,
                    modifier = Modifier.testTag("lsl_bridge_movelock_toggle"),
                )

                ThemedSwitchRow(
                    title = stringResource(FeatureWorldToolsR.string.lsl_bridge_movelock_autorelease_title),
                    summary = stringResource(FeatureWorldToolsR.string.lsl_bridge_movelock_autorelease_summary),
                    checked = config.moveLockAutoRelease,
                    onCheckedChange = onSetMoveLockAutoRelease,
                    enabled = config.moveLockEnabled,
                    modifier = Modifier.testTag("lsl_bridge_movelock_autorelease_toggle"),
                )

                AdaptiveCompactActionRow(
                    spacing = density.compactSpacing,
                    primaryAction = { buttonModifier ->
                        ThemedButton(
                            onClick = onReconnect,
                            variant = ThemedButtonVariant.TONAL,
                            modifier = buttonModifier
                                .testTag("lsl_bridge_reconnect_button"),
                        ) {
                            Text(stringResource(ViewerResourceBridge.stringResByName("lsl_bridge_reconnect_button", "Reconnect Bridge")))
                        }
                    },
                    secondaryAction = { buttonModifier ->
                        ThemedButton(
                            onClick = { showSetupGuide = !showSetupGuide },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = buttonModifier
                                .testTag("lsl_bridge_setup_guide_toggle"),
                        ) {
                            Text(
                                if (showSetupGuide) {
                                    stringResource(FeatureWorldToolsR.string.lsl_bridge_hide_setup_guide)
                                } else {
                                    stringResource(FeatureWorldToolsR.string.lsl_bridge_show_setup_guide)
                                },
                            )
                        }
                    },
                )
            }

            if (showSetupGuide) {
                ThemedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("lsl_bridge_setup_guide_card"),
                ) {
                    val frostedCs = MaterialTheme.colorScheme
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        ThemedSectionTitle(stringResource(FeatureWorldToolsR.string.lsl_bridge_setup_guide_title))
                        Text(
                            text = stringResource(ViewerResourceBridge.stringResByName("lsl_bridge_setup_guide_body", "1. If you already wear a Firestorm LSL Bridge, Linkpoint connects automatically on login.\\n2. Otherwise, rez a small prim, create a New Script, paste the Linkpoint LSL Bridge script below, name the prim \\\"#Linkpoint LSL Bridge v1.0\\\", and wear it on any HUD or body point.\\n3. Tap Reconnect Bridge to verify the handshake.")),
                            style = MaterialTheme.typography.bodySmall,
                            color = frostedCs.onSurfaceVariant,
                        )
                        Text(
                            text = LslClientBridgeController.LINKPOINT_BRIDGE_LSL_SCRIPT.lineSequence()
                                .take(8)
                                .joinToString("\n"),
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = look.monoFontFamily),
                            color = frostedCs.onSurface,
                        )
                        ThemedButton(
                            onClick = {
                                val clipboard = ctx.getSystemService(ClipboardManager::class.java)
                                clipboard?.setPrimaryClip(
                                    ClipData.newPlainText(
                                        "Linkpoint LSL Bridge",
                                        LslClientBridgeController.LINKPOINT_BRIDGE_LSL_SCRIPT,
                                    ),
                                )
                                copiedFeedback = true
                            },
                            variant = ThemedButtonVariant.TONAL,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("lsl_bridge_copy_script_button"),
                        ) {
                            Text(stringResource(FeatureWorldToolsR.string.lsl_bridge_copy_script))
                        }
                        if (copiedFeedback) {
                            ThemedInlineStatusBanner(
                                message = stringResource(FeatureWorldToolsR.string.lsl_bridge_copy_script_copied),
                                tone = StatusBadgeTone.PRIMARY,
                                textStyle = MaterialTheme.typography.bodySmall,
                                liveRegionMode = LiveRegionMode.Polite,
                            )
                        }
                    }
                }
            }
        }
    }
}
