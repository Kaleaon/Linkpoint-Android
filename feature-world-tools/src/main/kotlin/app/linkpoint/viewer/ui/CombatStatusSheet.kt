package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.CombatDeathAction
import app.linkpoint.core.model.CombatLogEntry
import app.linkpoint.core.model.CombatLogEventKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionCombatSettings
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.UiSoundEffect
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.linkpointExpandableState
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.withTelemetryTabularMono
import java.util.Locale
import kotlin.math.roundToInt
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

private const val LOW_HEALTH_WARNING_PERCENT: Int = 35
private val DAMAGE_ALERT_THRESHOLD_OPTIONS: List<Int> = listOf(5, 10, 15, 25, 50)

/**
 * Top HUD health meter chip rendered when damage is enabled on the active parcel or region.
 * Uses [ThemedHudChip] conventions with >=48dp minimum touch target, health icon, tabular percentage,
 * warning tint below 35%, and polite live-region announcements when health is low.
 */
@Composable
fun CombatHealthHudChip(
    health: Float,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    minHeight: Dp = 48.dp,
    scale: Float = HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE,
) {
    val cs = MaterialTheme.colorScheme
    val clamped = if (health.isFinite()) health.coerceIn(0f, 100f) else 100f
    val healthPct = clamped.roundToInt()
    val isLowHealth = healthPct < LOW_HEALTH_WARNING_PERCENT
    val accentColor = if (isLowHealth) cs.error else cs.secondary
    val cdText = if (isLowHealth) {
        stringResource(FeatureWorldToolsR.string.world_combat_health_chip_low_cd, healthPct)
    } else {
        stringResource(FeatureWorldToolsR.string.world_combat_health_chip_cd, healthPct)
    }
    ThemedHudChip(
        label = stringResource(FeatureWorldToolsR.string.world_combat_health_percent_format, healthPct),
        icon = LinkpointIcons.Status.HealthSafety,
        active = active || isLowHealth,
        accent = accentColor,
        contentDescription = cdText,
        scale = scale,
        onClick = onClick,
        modifier = modifier
            .defaultMinSize(minWidth = 48.dp, minHeight = minHeight)
            .semantics {
                if (isLowHealth) {
                    liveRegion = LiveRegionMode.Polite
                }
            }
            .testTag("world_combat_health_chip"),
    )
}

/**
 * Modal bottom sheet showing live avatar health, active region Combat 2.0 rules,
 * bounded in-memory combat log, damage audio alert controls, and a button to open
 * Region Combat Settings. Keeps [AvatarHealthSheet] focused strictly on avatar self-recovery.
 */
@Composable
fun CombatStatusSheet(
    host: ViewerHost,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val health by host.session.avatarHealth.collectAsStateWithLifecycle()
    val combatLog by host.session.combatLog.collectAsStateWithLifecycle()
    val regionCombatSettings by host.session.regionCombatSettings.collectAsStateWithLifecycle()
    val audioSettings by host.audioSettings.collectAsStateWithLifecycle()
    val connectionState by host.session.state.collectAsStateWithLifecycle()
    val region by host.session.region.collectAsStateWithLifecycle()
    val isConnected = connectionState == ConnectionState.CONNECTED
    val canManageEstate = region?.let { it.isEstateManager || it.simOwner == host.session.selfId } ?: false

    var showCombatSettingsDialog by remember { mutableStateOf(false) }

    LaunchedEffect(isConnected) {
        if (isConnected) {
            host.session.requestRegionCombatSettings()
        }
    }

    CombatStatusSheetContent(
        health = health,
        regionCombatSettings = regionCombatSettings,
        combatLog = combatLog,
        damageAlertSoundOn = audioSettings.damageAlertSoundOn,
        healthReductionThreshold = audioSettings.effectiveHealthReductionThreshold.roundToInt(),
        onToggleDamageAlertSound = { enabled ->
            host.setAudio { it.withEffectMuted(UiSoundEffect.HEALTH_REDUCTION, !enabled) }
        },
        onSelectThreshold = { thresholdPercent ->
            host.setAudio { it.copy(healthReductionThreshold = thresholdPercent.toFloat()) }
        },
        onOpenRegionCombatSettings = { showCombatSettingsDialog = true },
        modifier = modifier,
    )

    if (showCombatSettingsDialog) {
        CombatSettingsDialog(
            host = host,
            isConnected = isConnected,
            canManageEstate = canManageEstate,
            onDismiss = { showCombatSettingsDialog = false },
            onStatus = { onClose() },
        )
    }
}

@Composable
fun CombatStatusSheetContent(
    health: Float,
    regionCombatSettings: RegionCombatSettings,
    combatLog: List<CombatLogEntry>,
    damageAlertSoundOn: Boolean,
    healthReductionThreshold: Int,
    onToggleDamageAlertSound: (Boolean) -> Unit,
    onSelectThreshold: (Int) -> Unit,
    onOpenRegionCombatSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val listSpacing = densityTokens.listSpacing
    val compactSpacing = densityTokens.compactSpacing
    val clamped = if (health.isFinite()) health.coerceIn(0f, 100f) else 100f
    val healthPct = clamped.roundToInt()
    val healthFraction = (clamped / 100f).coerceIn(0f, 1f)
    val isLowHealth = healthPct < LOW_HEALTH_WARNING_PERCENT

    var thresholdMenuExpanded by remember { mutableStateOf(false) }

    Column(
        verticalArrangement = Arrangement.spacedBy(listSpacing),
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .testTag("combat_status_sheet"),
    ) {
        // 1. Compact Health Summary
        Column(
            verticalArrangement = Arrangement.spacedBy(compactSpacing),
            modifier = Modifier.fillMaxWidth(),
        ) {
            AdaptiveCompactEntityHeader(
                trailingSpacing = compactSpacing,
                title = {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_combat_avatar_health_label),
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.onSurface,
                    )
                },
                trailing = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(compactSpacing),
                    ) {
                        if (isLowHealth) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(compactSpacing),
                                modifier =
                                Modifier
                                    .semantics(mergeDescendants = true) {}
                                    .testTag("combat_status_low_health_indicator"),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Status.Warning,
                                    contentDescription = null,
                                    tint = cs.error,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = stringResource(FeatureWorldToolsR.string.world_combat_low_health_badge),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = cs.error,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                        Text(
                            text = stringResource(FeatureWorldToolsR.string.world_combat_health_fraction_format, healthPct),
                            style = MaterialTheme.typography.titleMedium.withTelemetryTabularMono(),
                            color = if (isLowHealth) cs.error else cs.onSurface,
                            fontWeight = FontWeight.SemiBold,
                            modifier =
                            Modifier
                                .semantics {
                                    if (isLowHealth) liveRegion = LiveRegionMode.Polite
                                }
                                .testTag("combat_status_health_value"),
                        )
                    }
                },
            )
            val healthBarCd = if (isLowHealth) {
                stringResource(FeatureWorldToolsR.string.world_combat_health_bar_low_cd, healthPct)
            } else {
                stringResource(FeatureWorldToolsR.string.world_combat_health_bar_cd, healthPct)
            }
            ThemedLinearTrack(
                progress = healthFraction,
                fillColor = resolveCombatStatusHealthSolidColor(
                    isLowHealth = isLowHealth,
                    colorScheme = cs,
                ),
                trackFillColor = lp.trackFill,
                borderColor = lp.trackOutline,
                height = 10.dp,
                contentDescription = healthBarCd,
                stateDescription = stringResource(FeatureWorldToolsR.string.world_combat_health_fraction_format, healthPct),
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics {
                        progressBarRangeInfo = ProgressBarRangeInfo(current = clamped, range = 0f..100f)
                    }
                    .testTag("combat_status_health_bar"),
            )
            val rulesSummary = formatRegionCombatRulesSummary(regionCombatSettings)
            Text(
                text = rulesSummary,
                style = MaterialTheme.typography.labelMedium.withTelemetryTabularMono(),
                color = cs.onSurfaceVariant,
                modifier = Modifier.testTag("combat_status_rules_summary"),
            )
        }

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        // 2. Combat Log Section
        Column(
            verticalArrangement = Arrangement.spacedBy(compactSpacing),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(
                text = stringResource(FeatureWorldToolsR.string.world_combat_log_heading),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier
                    .linkpointHeading()
                    .testTag("combat_log_heading"),
            )
            if (combatLog.isEmpty()) {
                Text(
                    text = stringResource(FeatureWorldToolsR.string.world_combat_log_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(vertical = compactSpacing)
                        .testTag("combat_log_empty"),
                )
            } else {
                val recentEntries = remember(combatLog) { combatLog.asReversed().take(25) }
                Column(
                    verticalArrangement = Arrangement.spacedBy(compactSpacing),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("combat_log_list"),
                ) {
                    recentEntries.forEachIndexed { index, entry ->
                        CombatLogRow(
                            entry = entry,
                            itemSpacing = listSpacing,
                            announceLive = index == 0,
                        )
                    }
                }
            }
        }

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        // 3. Audio Alerts Controls
        Column(
            verticalArrangement = Arrangement.spacedBy(compactSpacing),
            modifier = Modifier.fillMaxWidth(),
        ) {
            ThemedSwitchRow(
                title = stringResource(ViewerResourceBridge.stringResByName("world_combat_damage_alert_sound_label", "Damage Alert Sound")),
                checked = damageAlertSoundOn,
                onCheckedChange = onToggleDamageAlertSound,
                modifier = Modifier.testTag("combat_damage_alert_sound_switch"),
            )
            val thresholdButtonCd = stringResource(
                FeatureWorldToolsR.string.world_combat_threshold_button_cd,
                healthReductionThreshold,
            )
            val expandedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded"))
            val collapsedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed"))
            Box {
                ThemedButton(
                    onClick = { thresholdMenuExpanded = true },
                    variant = ThemedButtonVariant.OUTLINED,
                    enabled = damageAlertSoundOn,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .semantics {
                            contentDescription = thresholdButtonCd
                        }
                        .linkpointExpandableState(
                            expanded = thresholdMenuExpanded,
                            expandedStateLabel = expandedStateLabel,
                            collapsedStateLabel = collapsedStateLabel,
                        )
                        .testTag("combat_damage_threshold_button"),
                ) {
                    Text(
                        text = stringResource(FeatureWorldToolsR.string.world_combat_threshold_format, healthReductionThreshold),
                        style = MaterialTheme.typography.labelMedium.withTelemetryTabularMono(),
                    )
                    Icon(
                        imageVector = LinkpointIcons.Nav.ArrowDropDown,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
                ThemedDropdownMenu(
                    expanded = thresholdMenuExpanded,
                    onDismissRequest = { thresholdMenuExpanded = false },
                ) {
                    for (option in DAMAGE_ALERT_THRESHOLD_OPTIONS) {
                        ThemedDropdownMenuItem(
                            text = {
                                Text(
                                    text = stringResource(FeatureWorldToolsR.string.world_combat_threshold_format, option),
                                    style = MaterialTheme.typography.bodyMedium.withTelemetryTabularMono(),
                                )
                            },
                            selected = option == healthReductionThreshold,
                            onClick = {
                                thresholdMenuExpanded = false
                                onSelectThreshold(option)
                            },
                            modifier = Modifier.testTag("combat_threshold_option_$option"),
                        )
                    }
                }
            }
        }

        // 4. Full-Width Outlined Action Button
        ThemedButton(
            onClick = onOpenRegionCombatSettings,
            variant = ThemedButtonVariant.OUTLINED,
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("combat_open_region_settings_button"),
        ) {
            Icon(
                imageVector = LinkpointIcons.System.Sliders,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.size(listSpacing))
            Text(stringResource(FeatureWorldToolsR.string.world_combat_region_settings_button))
        }
    }
}

@Composable
private fun CombatLogRow(
    entry: CombatLogEntry,
    itemSpacing: Dp,
    announceLive: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val timeText = remember(entry.timestampMs, activeLocale) {
        LocaleFormatters.formatLocalizedShortTime(entry.timestampMs, locale = activeLocale)
    }
    val eventTypeLabel = when (entry.kind) {
        CombatLogEventKind.DAMAGE -> stringResource(FeatureWorldToolsR.string.world_combat_log_damage_tag)
        CombatLogEventKind.DEATH -> stringResource(FeatureWorldToolsR.string.world_combat_log_death_tag)
        CombatLogEventKind.HEAL -> stringResource(FeatureWorldToolsR.string.world_combat_log_heal_tag)
        CombatLogEventKind.COLLISION -> stringResource(FeatureWorldToolsR.string.world_combat_log_hit_tag)
        CombatLogEventKind.RESET -> stringResource(FeatureWorldToolsR.string.world_combat_log_reset_tag)
    }
    val deltaText = when (entry.kind) {
        CombatLogEventKind.DAMAGE, CombatLogEventKind.DEATH -> {
            val amount = entry.deltaHealth.roundToInt()
            val hpValue = if (amount < 0) amount else entry.resultingHealth.roundToInt()
            val hpText = stringResource(ViewerResourceBridge.stringResByName("world_combat_log_hp_format", "%1\$d HP"), hpValue)
            stringResource(FeatureWorldToolsR.string.world_combat_log_event_hp_format, eventTypeLabel, hpText)
        }

        CombatLogEventKind.HEAL -> {
            val amount = entry.deltaHealth.roundToInt()
            val hpText = stringResource(ViewerResourceBridge.stringResByName("world_combat_log_hp_positive_format", "+%1\$d HP"), amount)
            stringResource(FeatureWorldToolsR.string.world_combat_log_event_hp_format, eventTypeLabel, hpText)
        }

        CombatLogEventKind.COLLISION, CombatLogEventKind.RESET -> eventTypeLabel
    }
    val deltaColor = when (entry.kind) {
        CombatLogEventKind.DAMAGE, CombatLogEventKind.DEATH -> cs.error
        CombatLogEventKind.HEAL -> cs.primary
        CombatLogEventKind.COLLISION -> cs.tertiary
        CombatLogEventKind.RESET -> cs.onSurfaceVariant
    }
    val collisionType = entry.collisionType
    val detailText = when {
        entry.detail.isNotBlank() -> entry.detail
        collisionType != null -> stringResource(collisionType.descriptionRes())
        else -> stringResource(entry.kind.labelRes())
    }
    val sourceName = entry.sourceName
    val labelText = if (!sourceName.isNullOrBlank()) {
        stringResource(
            ViewerResourceBridge.stringResByName("world_combat_log_source_detail_format", "%1\$s (%2\$s)"),
            LocaleFormatters.isolateBidi(sourceName, activeLocale),
            detailText,
        )
    } else {
        detailText
    }
    val rowSemanticsModifier = if (announceLive) {
        Modifier.linkpointPoliteStatus(mergeDescendants = true)
    } else {
        Modifier.semantics(mergeDescendants = true) {}
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(itemSpacing),
        modifier = Modifier
            .fillMaxWidth()
            .then(rowSemanticsModifier)
            .testTag("combat_log_row_${entry.id}"),
    ) {
        Text(
            text = timeText,
            style = MaterialTheme.typography.bodyMedium.withTelemetryTabularMono(),
            color = cs.onSurfaceVariant,
        )
        Text(
            text = deltaText,
            style = MaterialTheme.typography.bodyMedium.withTelemetryTabularMono(),
            color = deltaColor,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = labelText,
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun formatRegionCombatRulesSummary(settings: RegionCombatSettings): String {
    if (!settings.loaded || !settings.supportsCombat2) {
        return stringResource(FeatureWorldToolsR.string.world_combat_rules_summary_legacy)
    }
    val activeLocale = LocalConfiguration.current.locales.get(0) ?: LocaleFormatters.defaultLocale()
    val onDeathLabel = when (settings.onDeathAction) {
        CombatDeathAction.TELEPORT_HOME -> stringResource(FeatureWorldToolsR.string.combat_settings_on_death_home)
        CombatDeathAction.TELEPORT_TELEHUB -> stringResource(FeatureWorldToolsR.string.combat_settings_on_death_telehub)
        CombatDeathAction.STAY_IN_PLACE -> stringResource(FeatureWorldToolsR.string.combat_settings_on_death_stay)
    }
    val regenText = formatCombatRate(settings.hpsRegenRate, activeLocale)
    val throttleText = if (settings.dpsThrottle <= 0f) {
        stringResource(FeatureWorldToolsR.string.combat_settings_unlimited)
    } else {
        stringResource(FeatureWorldToolsR.string.combat_settings_dps_format, formatCombatRate(settings.dpsThrottle, activeLocale))
    }
    return stringResource(FeatureWorldToolsR.string.world_combat_rules_summary_format, regenText, throttleText, onDeathLabel)
}

fun resolveCombatStatusHealthSolidColor(
    isLowHealth: Boolean,
    colorScheme: ColorScheme,
): Color = if (isLowHealth) colorScheme.error else colorScheme.secondary

fun formatCombatRate(
    value: Float,
    locale: Locale = LocaleFormatters.defaultLocale(),
): String = LocaleFormatters.formatTrimmedDecimal(value.toDouble(), maxDecimals = 1, locale = locale)
