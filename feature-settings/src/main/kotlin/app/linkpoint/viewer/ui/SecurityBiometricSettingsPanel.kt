package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.enterGuestHandoffMode
import app.linkpoint.viewer.exitGuestHandoffModeVerified
import app.linkpoint.viewer.guestHandoffState
import app.linkpoint.viewer.security.BiometricAuthResult
import app.linkpoint.viewer.security.BiometricGate
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.security.GuestHandoffEntryResult
import app.linkpoint.viewer.setGuestHandoffScreenPinningEnabled
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.feature.settings.R as FeatureSettingsR

@Composable
fun SecurityBiometricSettingsPanel(
    host: ViewerHost,
    accentColor: Color,
    buttonShape: androidx.compose.ui.graphics.Shape,
    collapsible: Boolean = false,
    expanded: Boolean = true,
    onToggleExpanded: (() -> Unit)? = null,
    collapseToggleTestTag: String? = null,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val capability = remember(context) { BiometricGate.capability(context) }
    val paymentConfirmEnabled by host.biometricPaymentConfirmEnabled.collectAsStateWithLifecycle()
    val paymentThreshold by host.biometricPaymentThresholdLinden.collectAsStateWithLifecycle()
    val savedAccountUnlockEnabled by host.biometricSavedAccountUnlockEnabled.collectAsStateWithLifecycle()
    val guestHandoffState by host.guestHandoffState.collectAsStateWithLifecycle()
    val systemSearchIndexingEnabled by host.systemSearchIndexingEnabled.collectAsStateWithLifecycle()
    var customThresholdInput by rememberSaveable(paymentThreshold) {
        mutableStateOf(paymentThreshold.toString())
    }
    var guestHandoffStatus by rememberSaveable { mutableStateOf<String?>(null) }
    var guestHandoffStatusIsError by rememberSaveable { mutableStateOf(false) }
    var showClearHistorySheet by rememberSaveable { mutableStateOf(false) }
    var clearHistoryStatus by rememberSaveable { mutableStateOf<String?>(null) }
    val density = LocalLinkpointDensity.current

    val subtitle =
        if (!capability.isAvailable) {
            stringResource(FeatureSettingsR.string.settings_security_subtitle_unavailable)
        } else {
            val parts = buildList {
                if (guestHandoffState.active) {
                    add(stringResource(FeatureSettingsR.string.settings_guest_handoff_subtitle_active))
                }
                if (paymentConfirmEnabled) {
                    if (paymentThreshold == 0) {
                        add(stringResource(FeatureSettingsR.string.settings_security_subtitle_payments_all))
                    } else {
                        add(
                            stringResource(FeatureSettingsR.string.settings_security_subtitle_payments_threshold, paymentThreshold),
                        )
                    }
                }
                if (savedAccountUnlockEnabled) {
                    add(stringResource(FeatureSettingsR.string.settings_security_subtitle_saved_accounts))
                }
            }
            if (parts.isEmpty()) {
                stringResource(FeatureSettingsR.string.settings_security_subtitle_off)
            } else {
                parts.joinToString(" · ")
            }
        }

    ThemedToolPanel(
        title = stringResource(FeatureSettingsR.string.settings_security_panel_title),
        subtitle = subtitle,
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag("settings_security_panel"),
    ) {
        if (!capability.isAvailable) {
            ThemedInlineStatusBanner(
                message = viewerStringResource("settings_security_unavailable_notice", "No fingerprint, face, or device screen lock is currently enrolled on this device. Biometric gates will fall back cleanly until a screen lock is set up in Android Settings."),
                tone = StatusBadgeTone.WARNING,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Polite,
                modifier = Modifier.testTag("settings_security_unavailable_notice"),
            )
        }
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.settings_security_biometric_payment_title),
            summary = when {
                !paymentConfirmEnabled -> stringResource(FeatureSettingsR.string.settings_security_biometric_payment_summary_off)
                paymentThreshold == 0 -> stringResource(FeatureSettingsR.string.settings_security_biometric_payment_summary_on_all)
                else -> stringResource(FeatureSettingsR.string.settings_security_biometric_payment_summary_on_threshold, paymentThreshold)
            },
            checked = paymentConfirmEnabled,
            onCheckedChange = { host.setBiometricPaymentConfirmEnabled(it) },
            modifier = Modifier.testTag("settings_biometric_payment_toggle"),
        )
        if (paymentConfirmEnabled) {
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedSectionTitle(stringResource(FeatureSettingsR.string.settings_security_threshold_section_title))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                for (preset in BiometricGatePolicy.THRESHOLD_PRESETS_LINDEN) {
                    ThemedChip(
                        selected = paymentThreshold == preset,
                        onClick = {
                            host.setBiometricPaymentThresholdLinden(preset)
                            customThresholdInput = preset.toString()
                        },
                        label = {
                            Text(
                                if (preset == 0) {
                                    stringResource(FeatureSettingsR.string.settings_security_threshold_preset_all)
                                } else {
                                    viewerStringResource("settings_security_threshold_preset_amount", "L\$ %1\$d", preset)
                                },
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("settings_biometric_threshold_preset_$preset"),
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedTextField(
                    value = customThresholdInput,
                    onValueChange = { raw ->
                        customThresholdInput = BiometricGatePolicy.sanitizeThresholdInput(raw)
                    },
                    label = { Text(stringResource(FeatureSettingsR.string.settings_security_threshold_custom_label)) },
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("settings_biometric_threshold_input"),
                )
                ThemedButton(
                    onClick = {
                        val parsed = customThresholdInput.toIntOrNull() ?: paymentThreshold
                        val clamped = BiometricGatePolicy.clampThreshold(parsed)
                        host.setBiometricPaymentThresholdLinden(clamped)
                        customThresholdInput = clamped.toString()
                    },
                    shape = buttonShape,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("settings_biometric_threshold_apply"),
                ) {
                    Text(stringResource(FeatureSettingsR.string.settings_security_threshold_apply))
                }
            }
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.settings_security_biometric_account_title),
            summary = stringResource(
                if (savedAccountUnlockEnabled) {
                    FeatureSettingsR.string.settings_security_biometric_account_summary_on
                } else {
                    FeatureSettingsR.string.settings_security_biometric_account_summary_off
                },
            ),
            checked = savedAccountUnlockEnabled,
            onCheckedChange = { host.setBiometricSavedAccountUnlockEnabled(it) },
            modifier = Modifier.testTag("settings_biometric_account_unlock_toggle"),
        )
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_guest_handoff_section"),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            ThemedSectionTitle(stringResource(FeatureSettingsR.string.settings_guest_handoff_title))
            Text(
                text = stringResource(FeatureSettingsR.string.settings_guest_handoff_summary),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            ThemedSwitchRow(
                title = stringResource(FeatureSettingsR.string.settings_guest_handoff_screen_pinning_title),
                summary = stringResource(
                    if (guestHandoffState.screenPinningEnabled) {
                        FeatureSettingsR.string.settings_guest_handoff_screen_pinning_summary_on
                    } else {
                        FeatureSettingsR.string.settings_guest_handoff_screen_pinning_summary_off
                    },
                ),
                checked = guestHandoffState.screenPinningEnabled,
                onCheckedChange = { enabled ->
                    if (!guestHandoffState.active) {
                        host.setGuestHandoffScreenPinningEnabled(enabled)
                    }
                },
                enabled = !guestHandoffState.active,
                modifier = Modifier.testTag("settings_guest_handoff_screen_pinning_toggle"),
            )
            if (!capability.isAvailable) {
                ThemedInlineStatusBanner(
                    message = stringResource(FeatureSettingsR.string.settings_guest_handoff_unavailable_notice),
                    tone = StatusBadgeTone.WARNING,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("settings_guest_handoff_unavailable_notice"),
                )
            }
            val guestUnlockTitle = stringResource(FeatureSettingsR.string.settings_guest_handoff_unlock_prompt_title)
            val guestUnlockSubtitle = stringResource(FeatureSettingsR.string.settings_guest_handoff_unlock_prompt_subtitle)
            val guestUnavailableMsg = stringResource(FeatureSettingsR.string.settings_guest_handoff_unavailable_notice)
            val guestUnlockCancelledMsg = stringResource(FeatureSettingsR.string.settings_guest_handoff_unlock_cancelled)
            val guestUnlockFailedMsg = stringResource(FeatureSettingsR.string.settings_guest_handoff_unlock_failed)
            val guestActiveMsg = stringResource(FeatureSettingsR.string.settings_guest_handoff_status_active)
            val guestExitedMsg = stringResource(FeatureSettingsR.string.settings_guest_handoff_status_exited)
            if (guestHandoffState.active) {
                ThemedButton(
                    onClick = {
                        val currentCapability = BiometricGate.capability(context)
                        BiometricGatePolicy.dispatchGuestHandoffExit(
                            guestHandoffActive = true,
                            capability = currentCapability,
                            prompt = { onResult ->
                                BiometricGate.authenticate(
                                    context = context,
                                    title = guestUnlockTitle,
                                    subtitle = guestUnlockSubtitle,
                                    onResult = onResult,
                                )
                            },
                            onUnlocked = {
                                host.exitGuestHandoffModeVerified()
                                guestHandoffStatus = guestExitedMsg
                                guestHandoffStatusIsError = false
                            },
                            onDenied = { reason ->
                                guestHandoffStatusIsError = true
                                guestHandoffStatus = when (reason) {
                                    BiometricAuthResult.Cancelled -> guestUnlockCancelledMsg
                                    is BiometricAuthResult.NotAvailable -> guestUnavailableMsg
                                    is BiometricAuthResult.Failed -> guestUnlockFailedMsg
                                    BiometricAuthResult.Succeeded -> null
                                }
                            },
                        )
                    },
                    shape = buttonShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("settings_guest_handoff_unlock_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.System.Unlocked,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(density.compactSpacing))
                    Text(
                        text = stringResource(FeatureSettingsR.string.settings_guest_handoff_unlock_button),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                ThemedButton(
                    onClick = {
                        val currentCapability = BiometricGate.capability(context)
                        when (host.enterGuestHandoffMode(currentCapability)) {
                            GuestHandoffEntryResult.Entered -> {
                                guestHandoffStatus = guestActiveMsg
                                guestHandoffStatusIsError = false
                            }

                            is GuestHandoffEntryResult.BlockedUnavailable -> {
                                guestHandoffStatus = guestUnavailableMsg
                                guestHandoffStatusIsError = true
                            }
                        }
                    },
                    enabled = capability.isAvailable,
                    shape = buttonShape,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("settings_guest_handoff_start_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.System.Locked,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(density.compactSpacing))
                    Text(
                        text = stringResource(FeatureSettingsR.string.settings_guest_handoff_start_button),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val handoffStatus = guestHandoffStatus
            if (!handoffStatus.isNullOrBlank()) {
                ThemedInlineStatusBanner(
                    message = handoffStatus,
                    tone = if (guestHandoffStatusIsError) StatusBadgeTone.WARNING else StatusBadgeTone.NEUTRAL,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("settings_guest_handoff_status"),
                )
            }
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        ThemedSwitchRow(
            title = stringResource(FeatureSettingsR.string.settings_privacy_system_search_title),
            summary = stringResource(
                if (systemSearchIndexingEnabled) {
                    FeatureSettingsR.string.settings_privacy_system_search_summary_on
                } else {
                    FeatureSettingsR.string.settings_privacy_system_search_summary_off
                },
            ),
            checked = systemSearchIndexingEnabled,
            onCheckedChange = { host.setSystemSearchIndexingEnabled(it) },
            modifier = Modifier.testTag("settings_system_search_indexing_toggle"),
        )
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        SettingsLookAtPrivacySection(host = host)
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_clear_history_row"),
            verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
        ) {
            ThemedSectionTitle(stringResource(FeatureSettingsR.string.settings_clear_history_title))
            Text(
                text = stringResource(FeatureSettingsR.string.settings_clear_history_summary),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
            ThemedButton(
                onClick = { showClearHistorySheet = true },
                variant = ThemedButtonVariant.OUTLINED,
                shape = buttonShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("settings_clear_history_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.DeleteOutline,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(density.compactSpacing))
                Text(viewerStringResource("settings_clear_history_button", "Clear History"))
            }
            val statusMessage = clearHistoryStatus
            if (!statusMessage.isNullOrBlank()) {
                ThemedInlineStatusBanner(
                    message = statusMessage,
                    tone = StatusBadgeTone.NEUTRAL,
                    textStyle = MaterialTheme.typography.bodySmall,
                    liveRegionMode = LiveRegionMode.Polite,
                    modifier = Modifier.testTag("settings_clear_history_status"),
                )
            }
        }
    }

    if (showClearHistorySheet) {
        ClearHistorySheet(
            host = host,
            onDismissRequest = { showClearHistorySheet = false },
            onCleared = { summary -> clearHistoryStatus = summary },
        )
    }
}
