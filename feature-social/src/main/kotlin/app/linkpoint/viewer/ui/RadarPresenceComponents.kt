package app.linkpoint.viewer.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAccordionBodyContainer
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedRadioChipGroup
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedSwitchRow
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
    youngAvatarEnabled: Boolean = false,
    onYoungAvatarEnabledChange: (Boolean) -> Unit = {},
    youngAvatarMaxDays: Int = 7,
    onYoungAvatarMaxDaysChange: (Int) -> Unit = {},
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
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = density.cardPadding),
            verticalArrangement = Arrangement.spacedBy(look.sectionCardStackSpacing),
        ) {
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
                    contentPadding = PaddingValues(),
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
                    .testTag("radar_alerts_young_avatar_section"),
                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Text(
                    text = stringResource(FeatureSocialR.string.radar_alerts_section_young_avatar),
                    style = MaterialTheme.typography.labelLarge,
                    color = contentCs.primary,
                    modifier = Modifier.testTag("radar_alerts_young_avatar_heading"),
                )
                ThemedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("radar_alerts_young_avatar_card"),
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        ThemedSwitchRow(
                            title = stringResource(FeatureSocialR.string.radar_alert_young_avatar_title),
                            summary = stringResource(FeatureSocialR.string.radar_alert_young_avatar_desc),
                            checked = youngAvatarEnabled,
                            onCheckedChange = onYoungAvatarEnabledChange,
                            modifier = Modifier.testTag("radar_alert_young_avatar_switch"),
                        )
                        if (youngAvatarEnabled) {
                            ThemedHorizontalDivider()
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = density.listSpacing),
                                verticalArrangement = Arrangement.spacedBy(density.listSpacing),
                            ) {
                                Text(
                                    text = stringResource(FeatureSocialR.string.radar_alert_young_avatar_threshold_label),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = contentCs.onSurfaceVariant,
                                )
                                ThemedRadioChipGroup(
                                    horizontalSpacing = 6.dp,
                                    verticalSpacing = 6.dp,
                                ) {
                                    for (presetDays in listOf(1, 7, 14, 30)) {
                                        RadioChip(
                                            selected = youngAvatarMaxDays == presetDays,
                                            onClick = { onYoungAvatarMaxDaysChange(presetDays) },
                                            label = {
                                                Text(
                                                    text = stringResource(FeatureSocialR.string.radar_alert_young_avatar_days_short, presetDays),
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            },
                                            modifier = Modifier
                                                .defaultMinSize(minHeight = 48.dp)
                                                .testTag("radar_alert_young_avatar_preset_$presetDays"),
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = stringResource(FeatureSocialR.string.radar_alert_young_avatar_custom_days),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = contentCs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(density.microSpacing),
                                    ) {
                                        ThemedIconButton(
                                            onClick = { onYoungAvatarMaxDaysChange((youngAvatarMaxDays - 1).coerceAtLeast(1)) },
                                            enabled = youngAvatarMaxDays > 1,
                                            modifier = Modifier
                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                .testTag("radar_alert_young_avatar_decrement"),
                                        ) {
                                            Icon(
                                                imageVector = LinkpointIcons.Action.Decrease,
                                                contentDescription = stringResource(FeatureSocialR.string.radar_alert_young_avatar_decrease_cd),
                                            )
                                        }
                                        Text(
                                            text = stringResource(FeatureSocialR.string.radar_alert_young_avatar_days_short, youngAvatarMaxDays),
                                            style = MaterialTheme.typography.titleSmall.copy(
                                                fontWeight = FontWeight.SemiBold,
                                                fontFeatureSettings = "tnum",
                                            ),
                                            color = contentCs.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.testTag("radar_alert_young_avatar_days_value"),
                                        )
                                        ThemedIconButton(
                                            onClick = { onYoungAvatarMaxDaysChange((youngAvatarMaxDays + 1).coerceAtMost(365)) },
                                            enabled = youngAvatarMaxDays < 365,
                                            modifier = Modifier
                                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                                .testTag("radar_alert_young_avatar_increment"),
                                        ) {
                                            Icon(
                                                imageVector = LinkpointIcons.Action.Add,
                                                contentDescription = stringResource(FeatureSocialR.string.radar_alert_young_avatar_increase_cd),
                                            )
                                        }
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
                    contentPadding = PaddingValues(),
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
                colorScheme = cs,
                linkpointColors = lp,
                look = look,
                blendFraction = 0.22f,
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
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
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
    highContrast: Boolean = false,
    inactiveBorderColor: Color = colorScheme.outlineVariant,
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
            highContrast = highContrast,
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
        fg = inactiveBorderColor,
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

/**
 * [ResolvedLook]-aware overload of [resolveRadarDistanceChipColors] deriving
 * `brutalist = look.usesWireframeChromePolicy`, `highContrast = look.highContrast`,
 * contrast floors, and `inactiveBorderColor = look.wireframeInactiveBorderColor(colorScheme)`.
 */
fun resolveRadarDistanceChipColors(
    distanceBand: RadarDistanceBand,
    parentSurface: Color,
    colorScheme: ColorScheme,
    linkpointColors: LinkpointColors,
    look: ResolvedLook,
): RadarDistanceChipColors = resolveRadarDistanceChipColors(
    distanceBand = distanceBand,
    parentSurface = parentSurface,
    colorScheme = colorScheme,
    linkpointColors = linkpointColors,
    brutalist = look.usesWireframeChromePolicy,
    textFloor = look.textFloor,
    chromeFloor = look.chromeFloor,
    highContrast = look.highContrast,
    inactiveBorderColor = look.wireframeInactiveBorderColor(colorScheme),
)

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
        look = look,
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
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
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
    embeddedInAccordion: Boolean = false,
    content: @Composable () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val barBg = cs.themedSubtleContainerTint(ContainerTone.ERROR)
    val headerColor = ColorContrast.ensureMinContrast(
        fg = cs.error,
        bg = cs.surfaceContainerLow,
        minRatio = look.textFloor,
    )
    val boxedPadding = PaddingValues(
        horizontal = density.listSpacing,
        vertical = density.menuItemVerticalPadding,
    )
    val barContent: @Composable (PaddingValues) -> Unit = { contentPadding ->
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(contentPadding),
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
    if (embeddedInAccordion) {
        ThemedAccordionBodyContainer(
            containerColor = barBg,
            shape = look.tileShape,
            borderColor = cs.error,
            boxedContentPadding = boxedPadding,
            modifier = modifier.fillMaxWidth(),
            content = barContent,
        )
    } else {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            modifier = modifier.fillMaxWidth(),
            shape = look.tileShape,
            containerColor = barBg,
            borderColor = cs.error,
        ) {
            barContent(boxedPadding)
        }
    }
}
