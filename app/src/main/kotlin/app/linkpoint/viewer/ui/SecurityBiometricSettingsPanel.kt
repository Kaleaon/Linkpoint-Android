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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.security.BiometricGate
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel

@Composable
internal fun SecurityBiometricSettingsPanel(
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
            stringResource(R.string.settings_security_subtitle_unavailable)
        } else {
            val parts = buildList {
                if (paymentConfirmEnabled) {
                    if (paymentThreshold == 0) {
                        add(stringResource(R.string.settings_security_subtitle_payments_all))
                    } else {
                        add(
                            stringResource(
                                R.string.settings_security_subtitle_payments_threshold,
                                paymentThreshold,
                            ),
                        )
                    }
                }
                if (savedAccountUnlockEnabled) {
                    add(stringResource(R.string.settings_security_subtitle_saved_accounts))
                }
            }
            if (parts.isEmpty()) {
                stringResource(R.string.settings_security_subtitle_off)
            } else {
                parts.joinToString(" · ")
            }
        }

    ThemedToolPanel(
        title = stringResource(R.string.settings_security_panel_title),
        subtitle = subtitle,
        accentColor = accentColor,
        collapsible = collapsible,
        expanded = expanded,
        onToggleExpanded = onToggleExpanded,
        collapseToggleTestTag = collapseToggleTestTag,
        modifier = Modifier.testTag("settings_security_panel"),
    ) {
        if (!capability.isAvailable) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = stringResource(R.string.settings_security_unavailable_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier.testTag("settings_security_unavailable_notice"),
                )
            }
        }
        ThemedSwitchRow(
            title = stringResource(R.string.settings_security_biometric_payment_title),
            summary = when {
                !paymentConfirmEnabled -> stringResource(R.string.settings_security_biometric_payment_summary_off)

                paymentThreshold == 0 -> stringResource(R.string.settings_security_biometric_payment_summary_on_all)

                else -> stringResource(
                    R.string.settings_security_biometric_payment_summary_on_threshold,
                    paymentThreshold,
                )
            },
            checked = paymentConfirmEnabled,
            onCheckedChange = { host.setBiometricPaymentConfirmEnabled(it) },
            modifier = Modifier.testTag("settings_biometric_payment_toggle"),
        )
        if (paymentConfirmEnabled) {
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            ThemedSectionTitle(stringResource(R.string.settings_security_threshold_section_title))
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
                                    stringResource(R.string.settings_security_threshold_preset_all)
                                } else {
                                    stringResource(R.string.settings_security_threshold_preset_amount, preset)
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
                    label = { Text(stringResource(R.string.settings_security_threshold_custom_label)) },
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
                    Text(stringResource(R.string.settings_security_threshold_apply))
                }
            }
        }
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        ThemedSwitchRow(
            title = stringResource(R.string.settings_security_biometric_account_title),
            summary = stringResource(
                if (savedAccountUnlockEnabled) {
                    R.string.settings_security_biometric_account_summary_on
                } else {
                    R.string.settings_security_biometric_account_summary_off
                },
            ),
            checked = savedAccountUnlockEnabled,
            onCheckedChange = { host.setBiometricSavedAccountUnlockEnabled(it) },
            modifier = Modifier.testTag("settings_biometric_account_unlock_toggle"),
        )
        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
        ThemedSwitchRow(
            title = stringResource(R.string.settings_privacy_system_search_title),
            summary = stringResource(
                if (systemSearchIndexingEnabled) {
                    R.string.settings_privacy_system_search_summary_on
                } else {
                    R.string.settings_privacy_system_search_summary_off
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
            ThemedSectionTitle(stringResource(R.string.settings_clear_history_title))
            Text(
                text = stringResource(R.string.settings_clear_history_summary),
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
                Text(stringResource(R.string.settings_clear_history_button))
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
