package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.linkpointExpandableState
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedBorder
import app.linkpoint.viewer.ui.components.withTelemetryTabularMono
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private const val LOW_HEALTH_WARNING_PERCENT: Int = 35
private val DAMAGE_ALERT_THRESHOLD_OPTIONS: List<Int> = listOf(5, 10, 15, 25, 50)

private val CombatHeartIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "CombatHeart",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.DarkGray)) {
            moveTo(12f, 21.35f)
            lineToRelative(-1.45f, -1.32f)
            curveTo(5.4f, 15.36f, 2f, 12.28f, 2f, 8.5f)
            curveTo(2f, 5.42f, 4.42f, 3f, 7.5f, 3f)
            curveToRelative(1.74f, 0f, 3.41f, 0.81f, 4.5f, 2.09f)
            curveTo(13.09f, 3.81f, 14.76f, 3f, 16.5f, 3f)
            curveTo(19.58f, 3f, 22f, 5.42f, 22f, 8.5f)
            curveToRelative(0f, 3.78f, -3.4f, 6.86f, -8.55f, 11.54f)
            lineTo(12f, 21.35f)
            close()
        }
    }.build()
}

/**
 * Top HUD health meter chip rendered when damage is enabled on the active parcel or region.
 * Uses [ThemedHudChip] conventions with >=48dp minimum touch target, heart icon, tabular percentage,
 * warning tint below 35%, and polite live-region announcements when health is low.
 */
@Composable
internal fun CombatHealthHudChip(
    health: Float,
    active: Boolean,
    onClick: () -> Unit,
    minHeight: Dp = 48.dp,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val clamped = if (health.isFinite()) health.coerceIn(0f, 100f) else 100f
    val healthPct = clamped.roundToInt()
    val isLowHealth = healthPct < LOW_HEALTH_WARNING_PERCENT
    val accentColor = if (isLowHealth) cs.error else cs.secondary
    val cdText = if (isLowHealth) {
        stringResource(R.string.world_combat_health_chip_low_cd, healthPct)
    } else {
        stringResource(R.string.world_combat_health_chip_cd, healthPct)
    }
    ThemedHudChip(
        label = stringResource(R.string.world_combat_health_percent_format, healthPct),
        icon = CombatHeartIcon,
        active = active || isLowHealth,
        accent = accentColor,
        contentDescription = cdText,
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
internal fun CombatStatusSheet(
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
            host.setAudio { it.copy(damageAlertSoundOn = enabled) }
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
internal fun CombatStatusSheetContent(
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
    val look = LocalLinkpointLook.current
    val densityTokens = look.densityTokens
    val useFlatWireframeChrome = look.usesFlatWireframeOverflowChrome()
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
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(R.string.world_combat_avatar_health_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = cs.onSurface,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(compactSpacing),
                ) {
                    if (isLowHealth) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(compactSpacing),
                            modifier = Modifier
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
                                text = stringResource(R.string.world_combat_low_health_badge),
                                style = MaterialTheme.typography.labelMedium,
                                color = cs.error,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                    Text(
                        text = stringResource(R.string.world_combat_health_fraction_format, healthPct),
                        style = MaterialTheme.typography.titleMedium.withTelemetryTabularMono(),
                        color = if (isLowHealth) cs.error else cs.onSurface,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .semantics {
                                if (isLowHealth) liveRegion = LiveRegionMode.Polite
                            }
                            .testTag("combat_status_health_value"),
                    )
                }
            }
            val healthBarCd = if (isLowHealth) {
                stringResource(R.string.world_combat_health_bar_low_cd, healthPct)
            } else {
                stringResource(R.string.world_combat_health_bar_cd, healthPct)
            }
            val barFillModifier = if (useFlatWireframeChrome) {
                Modifier.background(
                    resolveCombatStatusHealthSolidColor(
                        isLowHealth = isLowHealth,
                        colorScheme = cs,
                    ),
                )
            } else {
                Modifier.background(
                    if (isLowHealth) {
                        Brush.horizontalGradient(listOf(cs.error, cs.errorContainer))
                    } else {
                        Brush.horizontalGradient(listOf(cs.secondaryContainer, cs.secondary, cs.tertiary))
                    },
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(10.dp)
                    .clip(look.progressTrackShape)
                    .background(cs.surfaceVariant)
                    .then(
                        if (useFlatWireframeChrome) {
                            Modifier.themedBorder(
                                border = look.borderStroke(color = cs.outlineVariant),
                                shape = look.progressTrackShape,
                            )
                        } else {
                            Modifier
                        },
                    )
                    .semantics {
                        contentDescription = healthBarCd
                        progressBarRangeInfo = ProgressBarRangeInfo(current = clamped, range = 0f..100f)
                    }
                    .testTag("combat_status_health_bar"),
            ) {
                if (healthFraction > 0f) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(healthFraction)
                            .fillMaxHeight()
                            .clip(look.progressTrackShape)
                            .then(barFillModifier)
                            .testTag("combat_status_health_fill"),
                    )
                }
            }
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
                text = stringResource(R.string.world_combat_log_heading),
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier
                    .linkpointHeading()
                    .testTag("combat_log_heading"),
            )
            if (combatLog.isEmpty()) {
                Text(
                    text = stringResource(R.string.world_combat_log_empty),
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
                title = stringResource(R.string.world_combat_damage_alert_sound_label),
                checked = damageAlertSoundOn,
                onCheckedChange = onToggleDamageAlertSound,
                modifier = Modifier.testTag("combat_damage_alert_sound_switch"),
            )
            val thresholdButtonCd = stringResource(
                R.string.world_combat_threshold_button_cd,
                healthReductionThreshold,
            )
            val expandedStateLabel = stringResource(R.string.a11y_state_expanded)
            val collapsedStateLabel = stringResource(R.string.a11y_state_collapsed)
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
                        text = stringResource(R.string.world_combat_threshold_format, healthReductionThreshold),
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
                                    text = stringResource(R.string.world_combat_threshold_format, option),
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
            Text(stringResource(R.string.world_combat_region_settings_button))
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
    val timeText = remember(entry.timestampMs) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(entry.timestampMs))
    }
    val eventTypeLabel = when (entry.kind) {
        CombatLogEventKind.DAMAGE -> stringResource(R.string.world_combat_log_damage_tag)
        CombatLogEventKind.DEATH -> stringResource(R.string.world_combat_log_death_tag)
        CombatLogEventKind.HEAL -> stringResource(R.string.world_combat_log_heal_tag)
        CombatLogEventKind.COLLISION -> stringResource(R.string.world_combat_log_hit_tag)
        CombatLogEventKind.RESET -> stringResource(R.string.world_combat_log_reset_tag)
    }
    val deltaText = when (entry.kind) {
        CombatLogEventKind.DAMAGE, CombatLogEventKind.DEATH -> {
            val amount = entry.deltaHealth.roundToInt()
            val hpText = if (amount < 0) "$amount HP" else "${entry.resultingHealth.roundToInt()} HP"
            stringResource(R.string.world_combat_log_event_hp_format, eventTypeLabel, hpText)
        }

        CombatLogEventKind.HEAL -> {
            val amount = entry.deltaHealth.roundToInt()
            stringResource(R.string.world_combat_log_event_hp_format, eventTypeLabel, "+$amount HP")
        }

        CombatLogEventKind.COLLISION, CombatLogEventKind.RESET -> eventTypeLabel
    }
    val deltaColor = when (entry.kind) {
        CombatLogEventKind.DAMAGE, CombatLogEventKind.DEATH -> cs.error
        CombatLogEventKind.HEAL -> cs.primary
        CombatLogEventKind.COLLISION -> cs.tertiary
        CombatLogEventKind.RESET -> cs.onSurfaceVariant
    }
    val labelText = if (!entry.sourceName.isNullOrBlank()) {
        "${entry.sourceName} (${entry.detail})"
    } else {
        entry.detail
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
        return stringResource(R.string.world_combat_rules_summary_legacy)
    }
    val onDeathLabel = when (settings.onDeathAction) {
        CombatDeathAction.TELEPORT_HOME -> stringResource(R.string.combat_settings_on_death_home)
        CombatDeathAction.TELEPORT_TELEHUB -> stringResource(R.string.combat_settings_on_death_telehub)
        CombatDeathAction.STAY_IN_PLACE -> stringResource(R.string.combat_settings_on_death_stay)
    }
    val regenText = formatCombatRate(settings.hpsRegenRate)
    val throttleText = if (settings.dpsThrottle <= 0f) {
        stringResource(R.string.combat_settings_unlimited)
    } else {
        stringResource(R.string.combat_settings_dps_format, formatCombatRate(settings.dpsThrottle))
    }
    return stringResource(R.string.world_combat_rules_summary_format, regenText, throttleText, onDeathLabel)
}

internal fun resolveCombatStatusHealthSolidColor(
    isLowHealth: Boolean,
    colorScheme: ColorScheme,
): Color = if (isLowHealth) colorScheme.error else colorScheme.secondary

private fun formatCombatRate(value: Float): String {
    val rounded = value.roundToInt().toFloat()
    return if (kotlin.math.abs(value - rounded) < 0.05f) {
        rounded.toInt().toString()
    } else {
        String.format(Locale.US, "%.1f", value)
    }
}
