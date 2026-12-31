package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ChromeProfile
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import kotlin.math.atan2
import kotlin.math.min
import app.linkpoint.feature.social.R as FeatureSocialR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RadarPresenceAlertsBottomSheet(
    chatRangeEnabled: Boolean,
    onChatRangeChange: (Boolean) -> Unit,
    drawDistanceEnabled: Boolean,
    onDrawDistanceChange: (Boolean) -> Unit,
    regionEnabled: Boolean,
    onRegionChange: (Boolean) -> Unit,
    localChatEnabled: Boolean,
    onLocalChatChange: (Boolean) -> Unit,
    toastEnabled: Boolean,
    onToastChange: (Boolean) -> Unit,
    soundEnabled: Boolean,
    onSoundChange: (Boolean) -> Unit,
    backgroundEnabled: Boolean,
    onBackgroundChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    soundSummary: String? = null,
    ageAlertEnabled: Boolean = false,
    onAgeAlertEnabledChange: (Boolean) -> Unit = {},
    ageAlertDays: Int = 7,
    onAgeAlertDaysChange: (Int) -> Unit = {},
) {
    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        title = stringResource(ViewerResourceBridge.stringResByName("radar_alerts_sheet_title", "Radar Presence Alerts")),
        scrollableBody = true,
        closeTestTag = "radar_alerts_sheet_close",
        modifier = Modifier.testTag("radar_alerts_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val contentCs = MaterialTheme.colorScheme
        val look = LocalLinkpointLook.current
        val density = look.densityTokens
        val ageThresholdPresets = remember { listOf(7, 14, 30) }
        var customThresholdExpanded by remember { mutableStateOf(false) }
        var customThresholdInput by remember(ageAlertDays) { mutableStateOf(ageAlertDays.toString()) }
        val isCustomAgeThreshold = ageAlertDays !in ageThresholdPresets
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(look.sectionCardStackSpacing),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("radar_alerts_age_section"),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Text(
                    text = stringResource(FeatureSocialR.string.radar_alerts_section_age),
                    style = MaterialTheme.typography.labelLarge,
                    color = contentCs.primary,
                    modifier = Modifier.testTag("radar_alerts_age_heading"),
                )
                ThemedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("radar_alerts_age_card"),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                    ) {
                        ThemedSwitchRow(
                            title = stringResource(ViewerResourceBridge.stringResByName("radar_alert_age_title", "Young avatar alerts")),
                            summary = stringResource(ViewerResourceBridge.stringResByName("radar_alert_age_desc", "Warn when a new account enters the region")),
                            checked = ageAlertEnabled,
                            onCheckedChange = onAgeAlertEnabledChange,
                            modifier = Modifier.testTag("radar_alert_age_switch"),
                        )
                        ThemedHorizontalDivider()
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                        ) {
                            Text(
                                text = stringResource(ViewerResourceBridge.stringResByName("radar_alert_age_threshold_title", "Alert threshold")),
                                style = MaterialTheme.typography.labelMedium,
                                color = contentCs.onSurfaceVariant,
                            )
                            ThemedFlowActionRow(
                                horizontalSpacing = 8.dp,
                                verticalSpacing = 6.dp,
                            ) {
                                ageThresholdPresets.forEach { presetDays ->
                                    ThemedChip(
                                        selected = ageAlertDays == presetDays && !customThresholdExpanded,
                                        onClick = {
                                            customThresholdExpanded = false
                                            onAgeAlertDaysChange(presetDays)
                                        },
                                        label = { Text("${presetDays}d") },
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("radar_alert_age_threshold_$presetDays"),
                                    )
                                }
                                val customLabel = if (isCustomAgeThreshold) {
                                    stringResource(
                                        ViewerResourceBridge.stringResByName("radar_alert_age_threshold_custom_days", "Custom (%1\$dd)"),
                                        ageAlertDays,
                                    )
                                } else {
                                    stringResource(ViewerResourceBridge.stringResByName("radar_alert_age_threshold_custom", "Custom"))
                                }
                                ThemedChip(
                                    selected = isCustomAgeThreshold || customThresholdExpanded,
                                    onClick = {
                                        customThresholdInput = ageAlertDays.toString()
                                        customThresholdExpanded = !customThresholdExpanded
                                    },
                                    label = { Text(customLabel) },
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("radar_alert_age_threshold_custom"),
                                )
                            }
                            if (customThresholdExpanded) {
                                val parsedDays = customThresholdInput.trim().toIntOrNull()
                                val isValidCustom = parsedDays != null && parsedDays in 1..3650
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                                ) {
                                    ThemedTextField(
                                        value = customThresholdInput,
                                        onValueChange = { input ->
                                            if (input.length <= 4 && input.all { it.isDigit() }) {
                                                customThresholdInput = input
                                            }
                                        },
                                        singleLine = true,
                                        label = {
                                            Text(stringResource(ViewerResourceBridge.stringResByName("radar_alert_age_threshold_days_label", "Days")))
                                        },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("radar_alert_age_threshold_custom_input"),
                                    )
                                    ThemedButton(
                                        onClick = {
                                            if (parsedDays != null && isValidCustom) {
                                                onAgeAlertDaysChange(parsedDays)
                                                customThresholdExpanded = false
                                            }
                                        },
                                        enabled = isValidCustom,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("radar_alert_age_threshold_custom_apply"),
                                    ) {
                                        Text(stringResource(ViewerResourceBridge.stringResByName("radar_alert_age_threshold_apply", "Apply")))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("radar_alerts_zones_section"),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Text(
                    text = stringResource(FeatureSocialR.string.radar_alerts_section_zones),
                    style = MaterialTheme.typography.labelLarge,
                    color = contentCs.primary,
                    modifier = Modifier.testTag("radar_alerts_zones_heading"),
                )
                ThemedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("radar_alerts_zones_card"),
                    contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: ThemedSwitchRow applies row padding with edge-to-edge dividers
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        ThemedSwitchRow(
                            title = stringResource(ViewerResourceBridge.stringResByName("radar_alert_chat_range_title", "Chat range (20m)")),
                            summary = stringResource(ViewerResourceBridge.stringResByName("radar_alert_chat_range_desc", "Notify when avatars enter or leave Say range")),
                            checked = chatRangeEnabled,
                            onCheckedChange = onChatRangeChange,
                            modifier = Modifier.testTag("radar_alert_chat_range_switch"),
                        )
                        ThemedHorizontalDivider()
                        ThemedSwitchRow(
                            title = stringResource(ViewerResourceBridge.stringResByName("radar_alert_draw_distance_title", "Draw distance")),
                            summary = stringResource(ViewerResourceBridge.stringResByName("radar_alert_draw_distance_desc", "Notify when avatars cross draw distance")),
                            checked = drawDistanceEnabled,
                            onCheckedChange = onDrawDistanceChange,
                            modifier = Modifier.testTag("radar_alert_draw_distance_switch"),
                        )
                        ThemedHorizontalDivider()
                        ThemedSwitchRow(
                            title = stringResource(ViewerResourceBridge.stringResByName("radar_alert_region_title", "Region enter & leave")),
                            summary = stringResource(ViewerResourceBridge.stringResByName("radar_alert_region_desc", "Notify when avatars arrive or depart the region")),
                            checked = regionEnabled,
                            onCheckedChange = onRegionChange,
                            modifier = Modifier.testTag("radar_alert_region_switch"),
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("radar_alerts_delivery_section"),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Text(
                    text = stringResource(FeatureSocialR.string.radar_alerts_section_delivery),
                    style = MaterialTheme.typography.labelLarge,
                    color = contentCs.primary,
                    modifier = Modifier.testTag("radar_alerts_delivery_heading"),
                )
                ThemedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("radar_alerts_delivery_card"),
                    contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: ThemedSwitchRow applies row padding with edge-to-edge dividers
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        ThemedSwitchRow(
                            title = stringResource(ViewerResourceBridge.stringResByName("radar_alert_local_chat_title", "Local chat notices")),
                            checked = localChatEnabled,
                            onCheckedChange = onLocalChatChange,
                            modifier = Modifier.testTag("radar_alert_local_chat_switch"),
                        )
                        ThemedHorizontalDivider()
                        ThemedSwitchRow(
                            title = stringResource(ViewerResourceBridge.stringResByName("radar_alert_toast_title", "Floating toasts")),
                            checked = toastEnabled,
                            onCheckedChange = onToastChange,
                            modifier = Modifier.testTag("radar_alert_toast_switch"),
                        )
                        ThemedHorizontalDivider()
                        ThemedSwitchRow(
                            title = stringResource(ViewerResourceBridge.stringResByName("radar_alert_sound_title", "Foreground chime")),
                            summary = soundSummary,
                            checked = soundEnabled,
                            onCheckedChange = onSoundChange,
                            modifier = Modifier.testTag("radar_alert_sound_switch"),
                        )
                        ThemedHorizontalDivider()
                        ThemedSwitchRow(
                            title = stringResource(ViewerResourceBridge.stringResByName("radar_alert_background_title", "Background notifications")),
                            summary = stringResource(ViewerResourceBridge.stringResByName("radar_alert_background_desc", "Off by default to reduce noise")),
                            checked = backgroundEnabled,
                            onCheckedChange = onBackgroundChange,
                            modifier = Modifier.testTag("radar_alert_background_switch"),
                        )
                    }
                }
            }
        }
    }
}

object RadarElevationLogic {
    private val COMPASS_POINTS = arrayOf(
        ViewerResourceBridge.stringResByName("social_radar_compass_north", "North"),
        FeatureSocialR.string.social_radar_compass_north_north_east,
        ViewerResourceBridge.stringResByName("social_radar_compass_north_east", "North-East"),
        FeatureSocialR.string.social_radar_compass_east_north_east,
        ViewerResourceBridge.stringResByName("social_radar_compass_east", "East"),
        FeatureSocialR.string.social_radar_compass_east_south_east,
        ViewerResourceBridge.stringResByName("social_radar_compass_south_east", "South-East"),
        FeatureSocialR.string.social_radar_compass_south_south_east,
        ViewerResourceBridge.stringResByName("social_radar_compass_south", "South"),
        FeatureSocialR.string.social_radar_compass_south_south_west,
        ViewerResourceBridge.stringResByName("social_radar_compass_south_west", "South-West"),
        FeatureSocialR.string.social_radar_compass_west_south_west,
        ViewerResourceBridge.stringResByName("social_radar_compass_west", "West"),
        FeatureSocialR.string.social_radar_compass_west_north_west,
        ViewerResourceBridge.stringResByName("social_radar_compass_north_west", "North-West"),
        FeatureSocialR.string.social_radar_compass_north_north_west,
    )

    /**
     * Rounded elevation delta, or null when either altitude is NaN
     * (unknown, shown as hidden by the badge). Infinite or overflowing
     * deltas saturate instead of throwing in roundToInt.
     */
    fun computeElevationDeltaMeters(targetZ: Float, selfZ: Float): Int? = RadarAccessibility.saturatingRoundedMeters(targetZ - selfZ)

    fun formatElevationDelta(deltaMeters: Int): String = when {
        deltaMeters > 0 -> "+${deltaMeters}m"
        deltaMeters < 0 -> "${deltaMeters}m"
        else -> "LEVEL"
    }

    fun computeCompassBearing(dx: Float, dy: Float): Int? {
        // Non-finite offset: no bearing, never a fabricated "N".
        if (!dx.isFinite() || !dy.isFinite()) return null
        // Same position: bearing undefined, omit it (never North).
        if (dx == 0f && dy == 0f) return null
        // In SL coordinates +Y is North and +X is East.
        val deg = (Math.toDegrees(atan2(dx.toDouble(), dy.toDouble())) + 360.0) % 360.0
        val index = ((deg + 11.25) / 22.5).toInt() % COMPASS_POINTS.size
        return COMPASS_POINTS[index]
    }
}

@Composable
fun RadarElevationBadge(
    deltaMeters: Int?,
    hideLocation: Boolean,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val parentSurface = look.cardContrastSurface
    val label = when {
        hideLocation || deltaMeters == null -> stringResource(FeatureSocialR.string.radar_elevation_hidden)
        deltaMeters == 0 -> stringResource(FeatureSocialR.string.radar_elevation_level)
        else -> RadarElevationLogic.formatElevationDelta(deltaMeters)
    }
    val containerColor: Color
    val borderColor: Color
    val contentColor: Color
    when {
        hideLocation || deltaMeters == null || deltaMeters == 0 -> {
            containerColor = cs.surfaceContainerHigh
            borderColor = ColorContrast.ensureMinContrastAgainstBoth(
                fg = cs.outlineVariant,
                bg1 = parentSurface,
                bg2 = containerColor,
                minRatio = look.chromeFloor,
            )
            contentColor = ColorContrast.ensureMinContrast(
                fg = cs.onSurfaceVariant,
                bg = containerColor,
                minRatio = look.textFloor,
            )
        }

        deltaMeters > 0 -> {
            containerColor = cs.themedSubtleContainerTint(ContainerTone.TERTIARY)
            val effectiveBg = ColorContrast.compositeOver(containerColor, parentSurface)
            borderColor = ColorContrast.ensureMinContrastAgainstBoth(
                fg = cs.outlineVariant,
                bg1 = parentSurface,
                bg2 = effectiveBg,
                minRatio = look.chromeFloor,
            )
            contentColor = ColorContrast.ensureMinContrast(
                fg = cs.tertiary,
                bg = effectiveBg,
                minRatio = look.textFloor,
            )
        }

        else -> {
            val badgeColors = AccessibleControlsDefaults.resolveStatusBadgeColors(
                tone = StatusBadgeTone.WARNING,
                surface = parentSurface,
                surfaceVariant = cs.surfaceVariant,
                onSurface = cs.onSurface,
                onSurfaceVariant = cs.onSurfaceVariant,
                primary = cs.primary,
                error = cs.error,
                ok = lp.ok,
                warn = lp.warn,
                outlineVariant = cs.outlineVariant,
                blendFraction = 0.22f,
                brutalist = look.chromeProfile == ChromeProfile.BRUTALIST,
                highContrast = look.highContrast,
            )
            containerColor = badgeColors.containerColor
            borderColor = badgeColors.borderColor
            contentColor = badgeColors.textTint
        }
    }
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        modifier = modifier.testTag("radar_elevation_badge"),
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = containerColor,
        borderColor = borderColor,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

@Immutable
data class RadarDistanceChipColors(
    val containerColor: Color,
    val borderColor: Color,
    val textColor: Color,
    val effectiveBackground: Color,
)

fun resolveRadarDistanceChipColors(
    distanceBand: RadarDistanceBand,
    parentSurface: Color,
    colorScheme: ColorScheme,
    linkpointColors: LinkpointColors,
    brutalist: Boolean = false,
    textFloor: Double = ColorContrast.WCAG_AA_TEXT,
    chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
): RadarDistanceChipColors {
    val tintSource = when (distanceBand) {
        RadarDistanceBand.WHISPER -> colorScheme.primary
        RadarDistanceBand.CHAT -> linkpointColors.ok
        RadarDistanceBand.SHOUT -> colorScheme.tertiary
        RadarDistanceBand.OUT_OF_RANGE -> null
    }
    if (tintSource != null) {
        val badgeColors = AccessibleControlsDefaults.resolveTintedSurfaceColors(
            parentSurface = parentSurface,
            tintSource = tintSource,
            blendFraction = 0.14f,
            brutalist = brutalist,
        )
        return RadarDistanceChipColors(
            containerColor = badgeColors.containerColor,
            borderColor = badgeColors.borderColor,
            textColor = badgeColors.textTint,
            effectiveBackground = badgeColors.effectiveBackground,
        )
    }
    val bgColor = colorScheme.surfaceContainerLow
    val borderColor = ColorContrast.ensureMinContrastAgainstBoth(
        fg = colorScheme.outlineVariant,
        bg1 = parentSurface,
        bg2 = bgColor,
        minRatio = chromeFloor,
    )
    val textColor = ColorContrast.ensureMinContrast(
        fg = colorScheme.onSurface,
        bg = bgColor,
        minRatio = textFloor,
    )
    return RadarDistanceChipColors(
        containerColor = bgColor,
        borderColor = borderColor,
        textColor = textColor,
        effectiveBackground = bgColor,
    )
}

@Composable
fun RadarDistanceChip(
    distanceMeters: Float,
    distanceBand: RadarDistanceBand,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val parentSurface = look.cardContrastSurface
    val chipColors = resolveRadarDistanceChipColors(
        distanceBand = distanceBand,
        parentSurface = parentSurface,
        colorScheme = cs,
        linkpointColors = lp,
        brutalist = look.chromeProfile == ChromeProfile.BRUTALIST,
        textFloor = look.textFloor,
        chromeFloor = look.chromeFloor,
    )
    val roundedMeters = RadarAccessibility.displayRoundedMeters(distanceMeters)
    val bandLabel = stringResource(
        if (roundedMeters == null) {
            ViewerResourceBridge.stringResByName("system_dialog_unknown_fallback", "Unknown")
        } else {
            when (distanceBand) {
                RadarDistanceBand.WHISPER -> ViewerResourceBridge.stringResByName("radar_band_whisper", "whisper")
                RadarDistanceBand.CHAT -> ViewerResourceBridge.stringResByName("radar_band_chat", "chat")
                RadarDistanceBand.SHOUT -> ViewerResourceBridge.stringResByName("radar_band_shout", "shout")
                RadarDistanceBand.OUT_OF_RANGE -> ViewerResourceBridge.stringResByName("radar_band_far", "out of range")
            }
        },
    )
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        modifier = modifier
            .testTag("radar_distance_chip")
            .semantics { stateDescription = bandLabel },
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = chipColors.containerColor,
        borderColor = chipColors.borderColor,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = roundedMeters?.let { "${it}m" } ?: "—",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = chipColors.textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = bandLabel,
                style = MaterialTheme.typography.labelSmall,
                color = chipColors.textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun RadarMarkerIcon(
    kind: RadarMarkerKind,
    color: Color,
    outlineColor: Color,
    modifier: Modifier = Modifier,
    filled: Boolean = true,
) {
    Canvas(modifier = modifier.size(16.dp)) {
        val c = Offset(size.width / 2f, size.height / 2f)
        val r = min(size.width, size.height) * 0.42f
        when (kind) {
            RadarMarkerKind.FRIEND -> {
                val diamond = Path().apply {
                    moveTo(c.x, c.y - r)
                    lineTo(c.x + r, c.y)
                    lineTo(c.x, c.y + r)
                    lineTo(c.x - r, c.y)
                    close()
                }
                if (filled) {
                    drawPath(diamond, color = color)
                } else {
                    drawPath(diamond, color = outlineColor, style = Stroke(width = 1.75f))
                }
            }

            RadarMarkerKind.BLOCKED -> {
                drawRect(
                    color = outlineColor,
                    topLeft = Offset(c.x - r, c.y - r),
                    size = Size(r * 2f, r * 2f),
                    style = Stroke(width = 1.75f),
                )
                val x = r * 0.6f
                drawLine(outlineColor, Offset(c.x - x, c.y - x), Offset(c.x + x, c.y + x), strokeWidth = 1.75f)
                drawLine(outlineColor, Offset(c.x + x, c.y - x), Offset(c.x - x, c.y + x), strokeWidth = 1.75f)
            }

            RadarMarkerKind.RESIDENT -> {
                drawCircle(color = color, radius = r, center = c)
            }
        }
    }
}

@Composable
fun RadarShapeLegend(
    friendColor: Color,
    residentColor: Color,
    blockedColor: Color,
    selfColor: Color,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val cs = MaterialTheme.colorScheme
    val radarLegendCd = stringResource(FeatureSocialR.string.social_radar_legend_cd)
    val densityTokens = LocalLinkpointLook.current.densityTokens
    val itemSpacing = if (compact) densityTokens.compactSpacing else densityTokens.sectionSpacing
    val iconLabelSpacing = if (compact) densityTokens.microSpacing else densityTokens.listSpacing
    val rowVerticalSpacing = if (compact) densityTokens.microSpacing else densityTokens.listSpacing
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .testTag("radar_shape_legend")
            .semantics(mergeDescendants = true) {
                contentDescription = radarLegendCd
            },
        horizontalArrangement = Arrangement.spacedBy(itemSpacing),
        verticalArrangement = Arrangement.spacedBy(rowVerticalSpacing),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(iconLabelSpacing)) {
            RadarMarkerIcon(kind = RadarMarkerKind.FRIEND, color = friendColor, outlineColor = blockedColor)
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("social_people_radar_legend_friend", "Friend")),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(iconLabelSpacing)) {
            RadarMarkerIcon(kind = RadarMarkerKind.RESIDENT, color = residentColor, outlineColor = blockedColor)
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("social_people_radar_legend_resident", "Resident")),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(iconLabelSpacing)) {
            RadarMarkerIcon(kind = RadarMarkerKind.BLOCKED, color = blockedColor, outlineColor = blockedColor)
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("social_people_radar_legend_blocked", "Blocked")),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(iconLabelSpacing)) {
            Canvas(modifier = Modifier.size(14.dp)) {
                val c = Offset(size.width / 2f, size.height / 2f)
                drawCircle(color = selfColor, radius = size.minDimension * 0.42f, center = c, style = Stroke(width = 1.75f))
                drawCircle(color = selfColor, radius = size.minDimension * 0.18f, center = c)
            }
            Text(
                text = stringResource(FeatureSocialR.string.social_people_radar_legend_you),
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

@Composable
fun RadarRingLegendRow(
    label: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
    ) {
        Canvas(modifier = Modifier.size(8.dp)) {
            drawCircle(
                color = color,
                radius = size.minDimension * 0.42f,
                style = Stroke(width = 1.5f),
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
    }
}

@Composable
fun RadarModerationBar(
    headerText: String,
    permissionHint: String?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val barBg = cs.themedSubtleContainerTint(ContainerTone.ERROR)
    val headerColor = ColorContrast.ensureMinContrast(
        fg = cs.error,
        bg = cs.surfaceContainerLow,
        minRatio = look.textFloor,
    )
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        modifier = modifier.fillMaxWidth(),
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = barBg,
        borderColor = cs.error,
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.System.Moderation,
                    contentDescription = null,
                    tint = headerColor,
                    modifier = Modifier.size(14.dp),
                )
                Text(
                    text = headerText,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                    color = headerColor,
                )
            }
            if (!permissionHint.isNullOrBlank()) {
                Text(
                    text = permissionHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                )
            }
            ThemedFlowActionRow(
                horizontalSpacing = 6.dp,
                verticalSpacing = 6.dp,
            ) {
                content()
            }
        }
    }
}
