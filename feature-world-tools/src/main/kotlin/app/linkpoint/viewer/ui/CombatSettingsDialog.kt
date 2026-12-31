package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.CombatDeathAction
import app.linkpoint.core.model.CombatSettingsValidationError
import app.linkpoint.core.model.RegionCombatSettings
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.linkpointHeading
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Combat 2.0 Region Settings dialog matching official Second Life Viewer `floater_combat_settings.xml`
 * and `llfloatercombatsettings.cpp`. Posts updates to `DispatchRegionInfo` when available and falls
 * back gracefully to legacy `setregioninfo` (`allowDamage`) on OpenSim or legacy simulators.
 */
@Composable
fun CombatSettingsDialog(
    host: ViewerHost,
    isConnected: Boolean,
    canManageEstate: Boolean,
    onDismiss: () -> Unit,
    onStatus: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val liveSettings by host.session.regionCombatSettings.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val canEdit = isConnected && canManageEstate

    LaunchedEffect(isConnected) {
        if (isConnected) {
            host.session.requestRegionCombatSettings()
        }
    }

    val regionAllowDamage = region?.allowDamage
    val initialSettings = remember(liveSettings, regionAllowDamage) {
        if (liveSettings.loaded) {
            liveSettings
        } else {
            liveSettings.copy(allowDamage = regionAllowDamage == true)
        }
    }

    var submitting by remember { mutableStateOf(false) }

    CombatSettingsDialogContent(
        initialSettings = initialSettings,
        canEdit = canEdit && !submitting,
        canManageEstate = canManageEstate,
        onDismiss = onDismiss,
        onApply = { updated ->
            submitting = true
            scope.launch {
                try {
                    val ok = host.session.updateRegionCombatSettings(updated)
                    if (ok) {
                        onStatus(context.getString(FeatureWorldToolsR.string.combat_settings_applied_status))
                        onDismiss()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    onStatus(context.getString(FeatureWorldToolsR.string.combat_settings_apply_failed_status))
                } finally {
                    submitting = false
                }
            }
        },
    )
}

@Composable
fun CombatSettingsDialogContent(
    initialSettings: RegionCombatSettings,
    canEdit: Boolean,
    canManageEstate: Boolean,
    onDismiss: () -> Unit,
    onApply: (RegionCombatSettings) -> Unit,
    modifier: Modifier = Modifier,
) {
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val supportsCombat2 = initialSettings.supportsCombat2
    val canEditCombat2 = canEdit && supportsCombat2

    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()

    var allowDamage by remember(initialSettings) { mutableStateOf(initialSettings.allowDamage) }
    var restrictCombatLog by remember(initialSettings) { mutableStateOf(initialSettings.restrictCombatLog) }
    var allowDamageAdjustments by remember(initialSettings) { mutableStateOf(initialSettings.allowDamageAdjustments) }
    var restoreHealthOnDeath by remember(initialSettings) { mutableStateOf(initialSettings.restoreHealthOnDeath) }
    var onDeathAction by remember(initialSettings) { mutableStateOf(initialSettings.onDeathAction) }
    var dpsThrottleText by remember(initialSettings, activeLocale) {
        mutableStateOf(formatNumericField(initialSettings.dpsThrottle, activeLocale))
    }
    var damageLimitText by remember(initialSettings, activeLocale) {
        mutableStateOf(formatNumericField(initialSettings.damageLimit, activeLocale))
    }
    var hpsRegenText by remember(initialSettings, activeLocale) {
        mutableStateOf(formatNumericField(initialSettings.hpsRegenRate, activeLocale))
    }
    var invulnTimeText by remember(initialSettings, activeLocale) {
        mutableStateOf(formatNumericField(initialSettings.invulnerabilityTimeSeconds, activeLocale))
    }
    var validationErrors by remember { mutableStateOf<List<CombatSettingsValidationError>>(emptyList()) }

    ThemedDialog(
        title = stringResource(FeatureWorldToolsR.string.combat_settings_dialog_title),
        onDismissRequest = onDismiss,
        closeTestTag = "combat_settings_close_btn",
        modifier = modifier.testTag("combat_settings_dialog"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            verticalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (!canManageEstate) {
                ThemedInlineStatusBanner(
                    message = stringResource(FeatureWorldToolsR.string.combat_settings_read_only_banner),
                    modifier = Modifier.testTag("combat_settings_readonly_banner"),
                )
            }
            if (!supportsCombat2) {
                ThemedInlineStatusBanner(
                    message = stringResource(FeatureWorldToolsR.string.combat_settings_legacy_fallback_banner),
                    modifier = Modifier.testTag("combat_settings_legacy_banner"),
                )
            }

            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.combat_settings_enable_combat),
                checked = allowDamage,
                onCheckedChange = { allowDamage = it },
                enabled = canEdit,
                modifier = Modifier.testTag("combat_settings_allow_damage_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.combat_settings_restrict_log),
                checked = restrictCombatLog,
                onCheckedChange = { restrictCombatLog = it },
                enabled = canEditCombat2,
                modifier = Modifier.testTag("combat_settings_restrict_log_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.combat_settings_allow_damage_adjustments),
                checked = allowDamageAdjustments,
                onCheckedChange = { allowDamageAdjustments = it },
                enabled = canEditCombat2,
                modifier = Modifier.testTag("combat_settings_damage_adjustments_switch"),
            )
            ThemedSwitchRow(
                title = stringResource(FeatureWorldToolsR.string.combat_settings_restore_health_on_death),
                checked = restoreHealthOnDeath,
                onCheckedChange = { restoreHealthOnDeath = it },
                enabled = canEditCombat2,
                modifier = Modifier.testTag("combat_settings_restore_health_switch"),
            )

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            Text(
                text = stringResource(FeatureWorldToolsR.string.combat_settings_on_death_label),
                style = MaterialTheme.typography.labelLarge,
                color = contentCs.onSurface,
                modifier = Modifier
                    .linkpointHeading()
                    .testTag("combat_settings_on_death_heading"),
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(densityTokens.listSpacing),
                verticalArrangement = Arrangement.spacedBy(densityTokens.compactSpacing),
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup()
                    .testTag("combat_settings_on_death_group"),
            ) {
                for (action in CombatDeathAction.entries) {
                    val label = when (action) {
                        CombatDeathAction.TELEPORT_HOME -> stringResource(FeatureWorldToolsR.string.combat_settings_on_death_home)
                        CombatDeathAction.TELEPORT_TELEHUB -> stringResource(FeatureWorldToolsR.string.combat_settings_on_death_telehub)
                        CombatDeathAction.STAY_IN_PLACE -> stringResource(FeatureWorldToolsR.string.combat_settings_on_death_stay)
                    }
                    ThemedChip(
                        label = label,
                        selected = onDeathAction == action,
                        enabled = canEditCombat2,
                        onClick = { onDeathAction = action },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("combat_settings_on_death_${action.name.lowercase(Locale.ROOT)}"),
                    )
                }
            }

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            val numericKeyboardOptions = remember { KeyboardOptions(keyboardType = KeyboardType.Decimal) }
            val dpsThrottleError = if (CombatSettingsValidationError.DPS_THROTTLE_OUT_OF_RANGE in validationErrors) {
                stringResource(FeatureWorldToolsR.string.combat_settings_dps_throttle_error)
            } else {
                null
            }
            val damageLimitError = if (CombatSettingsValidationError.DAMAGE_LIMIT_OUT_OF_RANGE in validationErrors) {
                stringResource(FeatureWorldToolsR.string.combat_settings_damage_limit_error)
            } else {
                null
            }
            val hpsRegenError = if (CombatSettingsValidationError.HPS_REGEN_OUT_OF_RANGE in validationErrors) {
                stringResource(FeatureWorldToolsR.string.combat_settings_hps_regen_error)
            } else {
                null
            }
            val invulnTimeError = if (CombatSettingsValidationError.INVULN_TIME_OUT_OF_RANGE in validationErrors) {
                stringResource(FeatureWorldToolsR.string.combat_settings_invuln_time_error)
            } else {
                null
            }

            ThemedTextField(
                value = dpsThrottleText,
                onValueChange = {
                    dpsThrottleText = it
                    validationErrors = emptyList()
                },
                label = { Text(stringResource(FeatureWorldToolsR.string.combat_settings_dps_throttle_label)) },
                singleLine = true,
                enabled = canEditCombat2,
                isError = dpsThrottleError != null,
                errorMessage = dpsThrottleError,
                keyboardOptions = numericKeyboardOptions,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("combat_settings_dps_throttle_input"),
            )
            ThemedTextField(
                value = damageLimitText,
                onValueChange = {
                    damageLimitText = it
                    validationErrors = emptyList()
                },
                label = { Text(stringResource(FeatureWorldToolsR.string.combat_settings_damage_limit_label)) },
                singleLine = true,
                enabled = canEditCombat2,
                isError = damageLimitError != null,
                errorMessage = damageLimitError,
                keyboardOptions = numericKeyboardOptions,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("combat_settings_damage_limit_input"),
            )
            ThemedTextField(
                value = hpsRegenText,
                onValueChange = {
                    hpsRegenText = it
                    validationErrors = emptyList()
                },
                label = { Text(stringResource(FeatureWorldToolsR.string.combat_settings_hps_regen_label)) },
                singleLine = true,
                enabled = canEditCombat2,
                isError = hpsRegenError != null,
                errorMessage = hpsRegenError,
                keyboardOptions = numericKeyboardOptions,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("combat_settings_hps_regen_input"),
            )
            ThemedTextField(
                value = invulnTimeText,
                onValueChange = {
                    invulnTimeText = it
                    validationErrors = emptyList()
                },
                label = { Text(stringResource(FeatureWorldToolsR.string.combat_settings_invuln_time_label)) },
                singleLine = true,
                enabled = canEditCombat2,
                isError = invulnTimeError != null,
                errorMessage = invulnTimeError,
                keyboardOptions = numericKeyboardOptions,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("combat_settings_invuln_time_input"),
            )

            if (validationErrors.isNotEmpty()) {
                ThemedInlineStatusBanner(
                    message = stringResource(ViewerResourceBridge.stringResByName("combat_settings_validation_error", "Enter valid numeric values within the allowed ranges before applying.")),
                    tone = StatusBadgeTone.ERROR,
                    modifier = Modifier.testTag("combat_settings_validation_error"),
                )
            }

            Spacer(Modifier.height(densityTokens.compactSpacing))

            ThemedButton(
                onClick = {
                    if (!supportsCombat2) {
                        onApply(
                            initialSettings.copy(
                                allowDamage = allowDamage,
                                supportsCombat2 = false,
                                loaded = true,
                            ),
                        )
                        return@ThemedButton
                    }
                    val dps = LocaleFormatters.parseDecimalFloat(dpsThrottleText, activeLocale)
                    val limit = LocaleFormatters.parseDecimalFloat(damageLimitText, activeLocale)
                    val hps = LocaleFormatters.parseDecimalFloat(hpsRegenText, activeLocale)
                    val invuln = LocaleFormatters.parseDecimalFloat(invulnTimeText, activeLocale)
                    val errors = RegionCombatSettings.validateNumericValues(
                        dpsThrottle = dps,
                        damageLimit = limit,
                        hpsRegenRate = hps,
                        invulnerabilityTimeSeconds = invuln,
                    )
                    if (errors.isNotEmpty()) {
                        validationErrors = errors
                        return@ThemedButton
                    }
                    validationErrors = emptyList()
                    onApply(
                        RegionCombatSettings(
                            allowDamage = allowDamage,
                            restrictCombatLog = restrictCombatLog,
                            allowDamageAdjustments = allowDamageAdjustments,
                            restoreHealthOnDeath = restoreHealthOnDeath,
                            onDeathAction = onDeathAction,
                            dpsThrottle = dps!!,
                            damageLimit = limit!!,
                            hpsRegenRate = hps!!,
                            invulnerabilityTimeSeconds = invuln!!,
                            supportsCombat2 = true,
                            loaded = true,
                        ),
                    )
                },
                enabled = canEdit,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("combat_settings_apply_btn"),
            ) {
                Text(stringResource(FeatureWorldToolsR.string.combat_settings_apply_button))
            }
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("combat_settings_cancel_btn"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
            }
        }
    }
}

fun formatNumericField(
    value: Float,
    locale: Locale = LocaleFormatters.defaultLocale(),
): String = LocaleFormatters.formatTrimmedDecimal(value.toDouble(), maxDecimals = 1, locale = locale)
