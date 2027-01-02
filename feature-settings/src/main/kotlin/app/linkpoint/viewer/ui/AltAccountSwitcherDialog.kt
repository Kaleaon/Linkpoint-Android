package app.linkpoint.viewer.ui

import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.login.Grid
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.CompanionStartResult
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.biometricSavedAccountUnlockEnabled
import app.linkpoint.viewer.data.hasSavedPassword
import app.linkpoint.viewer.data.removeSavedAccount
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.localizedLabel
import app.linkpoint.viewer.security.BiometricAuthResult
import app.linkpoint.viewer.security.BiometricGate
import app.linkpoint.viewer.security.BiometricGatePolicy
import app.linkpoint.viewer.security.GateDecision
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSectionHeaderRow
import app.linkpoint.viewer.ui.components.ThemedSectionTitle
import app.linkpoint.viewer.ui.components.viewerStringResource
import app.linkpoint.feature.settings.R as FeatureSettingsR

/**
 * Multi-Account Alt Switcher + quick Presence status picker, accessible from the Top Bar
 * across all 8 Linkpoint layout packs so residents can change status or swap alts without
 * digging into Settings or More.
 */
@Composable
fun AltAccountSwitcherDialog(
    host: ViewerHost,
    onOpenPresenceSettings: () -> Unit,
    onDismiss: () -> Unit,
) {
    val accounts by host.savedAccounts.collectAsStateWithLifecycle()
    val companionAlts by host.companionAlts.collectAsStateWithLifecycle()
    val deviceTier by host.deviceTierState.collectAsStateWithLifecycle()
    val maxCompanionSessions = remember(deviceTier) { host.companionSessionManager.maxCompanionSessions() }
    val customGrids by host.customGrids.collectAsStateWithLifecycle()
    val presence by host.session.presenceConfig.collectAsStateWithLifecycle()
    val biometricUnlockEnabled by host.biometricSavedAccountUnlockEnabled.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activeGrid = host.prefs.gridKey
    val activeName = host.activeAccountLabel()
    var pendingRemoveProfile by remember { mutableStateOf<Pair<SavedAccountProfile, String>?>(null) }
    var biometricSwitchError by remember { mutableStateOf<String?>(null) }
    var expandedIdentityKey by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingToneProfileKey by rememberSaveable { mutableStateOf<String?>(null) }
    val accountTonePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val targetKey = pendingToneProfileKey
        pendingToneProfileKey = null
        if (result.resultCode != Activity.RESULT_OK || targetKey == null) return@rememberLauncherForActivityResult
        val targetProfile = accounts.firstOrNull { it.normalizedIdentity() == targetKey }
            ?: return@rememberLauncherForActivityResult
        val pickedUri = result.data?.let { data ->
            IntentCompat.getParcelableExtra(data, RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
        }
        val storedTone = pickedUri?.toString() ?: Prefs.NOTIFICATION_TONE_SILENT
        host.updateSavedAccountIdentity(
            profile = targetProfile,
            notificationToneUri = storedTone,
        )
    }

    fun runWithBiometricGate(
        profile: SavedAccountProfile,
        hasSavedPwd: Boolean,
        onGranted: () -> Unit,
    ) {
        biometricSwitchError = null
        val decision = BiometricGatePolicy.evaluateSavedAccountGate(
            enabled = biometricUnlockEnabled,
            hasSavedCredential = hasSavedPwd,
            capability = BiometricGate.capability(context),
        )
        when (decision) {
            GateDecision.AllowDirectly,
            is GateDecision.FallbackUnavailable,
            -> onGranted()

            GateDecision.BlockedByGuestHandoff -> {
                biometricSwitchError = context.getString(
                    FeatureSettingsR.string.settings_guest_handoff_status_active,
                )
            }

            GateDecision.RequirePrompt -> {
                BiometricGate.authenticate(
                    context = context,
                    title = context.getString(ViewerResourceBridge.stringResByName("social_alt_switch_biometric_title", "Unlock Saved Account")),
                    subtitle = context.getString(
                        ViewerResourceBridge.stringResByName("social_alt_switch_biometric_subtitle", "Verify your identity to sign in as %1\$s"),
                        profile.residentName,
                    ),
                ) { authResult ->
                    when (authResult) {
                        BiometricAuthResult.Succeeded,
                        is BiometricAuthResult.NotAvailable,
                        -> onGranted()

                        BiometricAuthResult.Cancelled -> {
                            biometricSwitchError = context.getString(
                                FeatureSettingsR.string.social_alt_switch_biometric_cancelled,
                            )
                        }

                        is BiometricAuthResult.Failed -> {
                            biometricSwitchError = context.getString(
                                FeatureSettingsR.string.social_alt_switch_biometric_failed,
                                authResult.message,
                            )
                        }
                    }
                }
            }
        }
    }

    ThemedDialog(
        title = stringResource(FeatureSettingsR.string.social_presence_and_logs_presence_switch_alt),
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("alt_account_switcher_dialog"),
        scrollableBody = false,
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                variant = ThemedButtonVariant.TEXT,
            ) {
                Text(viewerStringResource("social_info_close", "Close"))
            }
        },
    ) {
        val contentCs = MaterialTheme.colorScheme
        val look = LocalLinkpointLook.current
        val controlExtraSpacing = (look.densityTokens.listSpacing - look.cardStackSpacing).coerceAtLeast(0.dp)
        LazyColumn(
            modifier =
            Modifier
                .fillMaxWidth()
                .adaptiveDialogListHeight(
                    columnScope = this,
                    unifiedScrollMaxHeight = 460.dp,
                ),
            verticalArrangement = Arrangement.spacedBy(look.cardStackSpacing),
        ) {
            item(key = "alt_dialog_presence_header") {
                ThemedSectionHeaderRow(
                    title = stringResource(FeatureSettingsR.string.social_presence_status_section),
                    modifier = Modifier.padding(bottom = controlExtraSpacing),
                    trailingAction = {
                        ThemedButton(
                            onClick = {
                                onDismiss()
                                onOpenPresenceSettings()
                            },
                            modifier = Modifier.testTag("alt_dialog_edit_autoreply"),
                            variant = ThemedButtonVariant.TEXT,
                        ) {
                            Icon(LinkpointIcons.Action.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(look.densityTokens.microSpacing))
                            Text(stringResource(FeatureSettingsR.string.social_presence_and_logs_auto_reply))
                        }
                    },
                )
            }

            item(key = "alt_dialog_presence_chips") {
                FlowRow(
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(bottom = controlExtraSpacing)
                        .selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                ) {
                    PresenceStatus.entries.forEach { st ->
                        ThemedChip(
                            label = st.localizedLabel(),
                            icon = st.icon(),
                            selected = presence.status == st,
                            role = Role.RadioButton,
                            onClick = { host.setPresenceStatus(st) },
                            modifier = Modifier.testTag("alt_dialog_presence_${st.name.lowercase()}"),
                        )
                    }
                }
            }

            item(key = "alt_dialog_accounts_divider") {
                ThemedHorizontalDivider(
                    modifier = Modifier.padding(bottom = controlExtraSpacing),
                    style = ThemedDividerStyle.SUBTLE,
                )
            }

            item(key = "alt_dialog_accounts_title") {
                ThemedSectionTitle(
                    title = stringResource(FeatureSettingsR.string.shell_login_saved_accounts),
                    modifier = Modifier.padding(bottom = controlExtraSpacing),
                )
            }

            biometricSwitchError?.let { errText ->
                item(key = "alt_dialog_biometric_error") {
                    ThemedInlineStatusBanner(
                        message = errText,
                        tone = StatusBadgeTone.ERROR,
                        textStyle = MaterialTheme.typography.bodySmall,
                        liveRegionMode = LiveRegionMode.Polite,
                        modifier = Modifier
                            .padding(bottom = controlExtraSpacing)
                            .testTag("alt_switch_biometric_error"),
                    )
                }
            }

            if (accounts.isEmpty()) {
                item(key = "alt_dialog_accounts_empty") {
                    Text(
                        text = stringResource(FeatureSettingsR.string.social_presence_and_logs_sign_in_with_remember_checked),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                    )
                }
            } else {
                items(
                    items = accounts,
                    key = { "${it.gridKey}|${it.residentName.lowercase()}" },
                ) { profile ->
                    val isActive =
                        profile.gridKey.equals(activeGrid, ignoreCase = true) &&
                            profile.residentName.equals(activeName, ignoreCase = true)
                    val accountScope = profile.normalizedIdentity()
                    val isMonitored = companionAlts.any { it.accountScope == accountScope }
                    val monitorDisabled =
                        !isMonitored && companionAlts.size >= maxCompanionSessions
                    val gridLabel = Grid.byKey(profile.gridKey, customGrids).label
                    val hasSavedPwd =
                        host.prefs
                            .hasSavedPassword(
                                profile.gridKey,
                                profile.residentName,
                            )
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("alt_dialog_account_card_${profile.gridKey}_${profile.residentName}"),
                    ) {
                        SavedAccountRow(
                            profile = profile,
                            gridLabel = gridLabel,
                            isActive = isActive,
                            isMonitored = isMonitored,
                            monitorDisabled = monitorDisabled,
                            hasSavedPassword = hasSavedPwd,
                            cardShape = MaterialTheme.shapes.medium,
                            onMonitor = {
                                if (isMonitored) {
                                    onDismiss()
                                    host.openAltMonitorSheet(accountScope)
                                } else {
                                    runWithBiometricGate(profile = profile, hasSavedPwd = hasSavedPwd) {
                                        when (host.startCompanionAccount(profile)) {
                                            is CompanionStartResult.Started,
                                            is CompanionStartResult.AlreadyActive,
                                            -> {
                                                onDismiss()
                                                host.openAltMonitorSheet(accountScope)
                                            }

                                            is CompanionStartResult.LimitReached -> {
                                                biometricSwitchError = companionAltLimitMessage(
                                                    context = context,
                                                    limit = maxCompanionSessions,
                                                )
                                            }

                                            CompanionStartResult.MissingSavedPassword -> {
                                                biometricSwitchError = context.getString(
                                                    FeatureSettingsR.string.social_alt_monitor_password_required,
                                                )
                                            }

                                            CompanionStartResult.TermsNotAccepted -> {
                                                biometricSwitchError = context.getString(
                                                    ViewerResourceBridge.stringResByName("social_alt_monitor_tos_required", "Accept this grid’s Terms of Service before monitoring."),
                                                )
                                            }

                                            CompanionStartResult.MatchesPrimaryAccount -> onDismiss()
                                        }
                                    }
                                }
                            },
                            onSwitch = {
                                runWithBiometricGate(profile = profile, hasSavedPwd = hasSavedPwd) {
                                    onDismiss()
                                    host.switchToSavedAccount(profile, biometricVerified = true)
                                }
                            },
                            onRemove = { pendingRemoveProfile = profile to gridLabel },
                            identityEditorExpanded = expandedIdentityKey == accountScope,
                            onToggleIdentityEditor = {
                                expandedIdentityKey = if (expandedIdentityKey == accountScope) null else accountScope
                            },
                            onUpdateIdentity = { accentKey, roleBadge, toneUri, useDistinctGroup ->
                                host.updateSavedAccountIdentity(
                                    profile = profile,
                                    accentColorKey = accentKey,
                                    roleBadge = roleBadge,
                                    notificationToneUri = toneUri,
                                    useDistinctNotificationGroup = useDistinctGroup,
                                )
                            },
                            onPickNotificationTone = {
                                biometricSwitchError = null
                                pendingToneProfileKey = accountScope
                                val defaultUri = runCatching {
                                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                                }.getOrNull()
                                val existingUri = when {
                                    Prefs.isSilentNotificationTone(profile.notificationToneUri) -> null

                                    !profile.notificationToneUri.isNullOrBlank() ->
                                        runCatching { profile.notificationToneUri?.toUri() }.getOrNull() ?: defaultUri

                                    else -> defaultUri
                                }
                                val pickerIntent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                                    putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION)
                                    putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                                    putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
                                    putExtra(
                                        RingtoneManager.EXTRA_RINGTONE_TITLE,
                                        context.getString(
                                            FeatureSettingsR.string.account_identity_tone_picker_title,
                                            profile.residentName,
                                        ),
                                    )
                                    if (defaultUri != null) {
                                        putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, defaultUri)
                                    }
                                    putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, existingUri)
                                }
                                if (accountTonePickerLauncher.launchSafely(pickerIntent).isFailure) {
                                    pendingToneProfileKey = null
                                    biometricSwitchError = context.getString(
                                        FeatureSettingsR.string.account_identity_tone_picker_unavailable,
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    pendingRemoveProfile?.let { (profile, gridLabel) ->
        ConfirmDestructiveDialog(
            title = stringResource(FeatureSettingsR.string.social_confirm_remove_account_title),
            message =
            stringResource(
                FeatureSettingsR.string.social_confirm_remove_account_message,
                profile.residentName,
                gridLabel,
            ),
            confirmLabel = stringResource(FeatureSettingsR.string.social_confirm_remove_account_action),
            onConfirm = {
                pendingRemoveProfile = null
                host.removeSavedAccount(profile)
            },
            onDismiss = { pendingRemoveProfile = null },
            confirmTestTag = "alt_remove_confirm",
        )
    }
}
