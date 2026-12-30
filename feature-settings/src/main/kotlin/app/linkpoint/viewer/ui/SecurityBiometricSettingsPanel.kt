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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.security.BiometricGate
import app.linkpoint.viewer.security.BiometricGatePolicy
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
    val systemSearchIndexingEnabled by host.systemSearchIndexingEnabled.collectAsStateWithLifecycle()
    var customThresholdInput by rememberSaveable(paymentThreshold) {
        mutableStateOf(paymentThreshold.toString())
    }
    var showClearHistorySheet by rememberSaveable { mutableStateOf(false) }
    var clearHistoryStatus by rememberSaveable { mutableStateOf<String?>(null) }
    val density = LocalLinkpointDensity.current

    val subtitle =
        if (!capability.isAvailable) {
            viewerStringResource("settings_security_subtitle_unavailable", "No biometric or screen lock enrolled")
        } else {
            val parts = buildList {
                if (paymentConfirmEnabled) {
                    if (paymentThreshold == 0) {
                        add(viewerStringResource("settings_security_subtitle_payments_all", "Payments (all L\$)"))
                    } else {
                        add(
                            viewerStringResource(
                                "settings_security_subtitle_payments_threshold",
                                "Payments (≥ L\$ %1\$d)",
                                paymentThreshold,
                            ),
                        )
                    }
                }
                if (savedAccountUnlockEnabled) {
                    add(viewerStringResource("settings_security_subtitle_saved_accounts", "Saved accounts"))
                }
            }
            if (parts.isEmpty()) {
                viewerStringResource("settings_security_subtitle_off", "Biometric confirmation off")
            } else {
                parts.joinToString(" · ")
            }
        }

    ThemedToolPanel(
        title = viewerStringResource("settings_security_panel_title", "Security & Biometrics"),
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
            title = viewerStringResource("settings_security_biometric_payment_title", "Biometric Payment Confirmation"),
            summary = when {
                !paymentConfirmEnabled -> viewerStringResource("settings_security_biometric_payment_summary_off", "Off — L\$ transfers confirm with the in-app review step only")

                paymentThreshold == 0 -> viewerStringResource("settings_security_biometric_payment_summary_on_all", "Active — every L\$ transfer requires fingerprint, face, or device credential confirmation")

                else -> viewerStringResource(
                    "settings_security_biometric_payment_summary_on_threshold",
                    "Active — L\$ transfers of L\$ %1\$d or more require fingerprint, face, or device credential confirmation",
                    paymentThreshold,
                )
            },
            checked = paymentConfirmEnabled,
            onCheckedChange = { host.setBiometricPaymentConfirmEnabled(it) },
            modifier = Modifier.testTag("settings_biometric_payment_toggle"),
        )
        if (paymentConfirmEnabled) {
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedSectionTitle(viewerStringResource("settings_security_threshold_section_title", "Payment Confirmation Threshold (L\$)"))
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
                                    viewerStringResource("settings_security_threshold_preset_all", "All (L\$ 0)")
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
                    label = { Text(viewerStringResource("settings_security_threshold_custom_label", "Custom threshold (L\$, 0 = all)")) },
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
                    Text(viewerStringResource("settings_security_threshold_apply", "Apply"))
                }
            }
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        ThemedSwitchRow(
            title = viewerStringResource("settings_security_biometric_account_title", "Biometric Saved-Account Unlock"),
            summary = stringResource(
                if (savedAccountUnlockEnabled) {
                    ViewerResourceBridge.stringResByName("settings_security_biometric_account_summary_on", "Active — fingerprint, face, or device credential confirmation is required before auto-filling or signing into saved accounts")
                } else {
                    ViewerResourceBridge.stringResByName("settings_security_biometric_account_summary_off", "Off — saved accounts auto-fill and switch without biometric confirmation")
                },
            ),
            checked = savedAccountUnlockEnabled,
            onCheckedChange = { host.setBiometricSavedAccountUnlockEnabled(it) },
            modifier = Modifier.testTag("settings_biometric_account_unlock_toggle"),
        )
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        ThemedSwitchRow(
            title = viewerStringResource("settings_privacy_system_search_title", "System search indexing"),
            summary = stringResource(
                if (systemSearchIndexingEnabled) {
                    ViewerResourceBridge.stringResByName("settings_privacy_system_search_summary_on", "Index saved landmarks, friends, and outfits for Android system search. Chat messages and credentials are never indexed.")
                } else {
                    ViewerResourceBridge.stringResByName("settings_privacy_system_search_summary_off", "Off. All indexed landmarks, friends, and outfits are cleared from Android system search.")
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
            ThemedSectionTitle(viewerStringResource("settings_clear_history_title", "Clear History"))
            Text(
                text = viewerStringResource("settings_clear_history_summary", "Selectively wipe teleports, search index, chat logs, cookies, or saved passwords without clearing 3D caches."),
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
