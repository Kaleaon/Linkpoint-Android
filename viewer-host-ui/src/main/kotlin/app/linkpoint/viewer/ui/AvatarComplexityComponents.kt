package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.scene.AvatarComplexity
import app.linkpoint.core.scene.AvatarComplexityReport
import app.linkpoint.core.scene.AvatarComplexitySeverity
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointColors
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.brutalistAwareSurfaceTint
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedLinearTrack
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import java.text.NumberFormat
import java.util.Locale
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

private const val COMPLEXITY_BADGE_TINT_ALPHA = 0.15f

data class AvatarComplexityColors(
    val badgeAccent: Color,
    val badgeContainerColor: Color,
    val effectiveBadgeBackground: Color,
    val badgeBorderColor: Color,
    val badgeTextColor: Color,
    val ceilingMarkerColor: Color,
)

/**
 * Resolves WCAG 2.2 Level AA contrast-safe colors for the self avatar complexity badge
 * (`>= 4.5:1` text, `>= 3.0:1` border against both [containerSurface] and the composited
 * badge background) and overrun ceiling marker (`>= 3.0:1`, opaque, against [badgeAccent]).
 */
fun resolveAvatarComplexityColors(
    colorScheme: ColorScheme,
    isAboveLimit: Boolean,
    containerSurface: Color = colorScheme.surfaceContainer,
    brutalist: Boolean = false,
    textFloor: Double = ColorContrast.WCAG_AA_TEXT,
    chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
): AvatarComplexityColors {
    val badgeAccent = if (isAboveLimit) colorScheme.secondary else colorScheme.primary
    val preferredOnAccent = if (isAboveLimit) colorScheme.onSecondary else colorScheme.onPrimary
    val effectiveBadgeBackground = ColorContrast.blend(
        a = containerSurface,
        b = badgeAccent,
        fraction = COMPLEXITY_BADGE_TINT_ALPHA,
    )
    val badgeContainerColor = colorScheme.brutalistAwareSurfaceTint(
        tint = badgeAccent,
        alpha = COMPLEXITY_BADGE_TINT_ALPHA,
        brutalist = brutalist,
        opaqueFallback = effectiveBadgeBackground,
    )
    val badgeTextColor = ColorContrast.ensureMinContrast(
        fg = badgeAccent,
        bg = effectiveBadgeBackground,
        minRatio = textFloor,
    )
    val badgeBorderColor = ColorContrast.ensureMinContrastAgainstBoth(
        fg = badgeAccent,
        bg1 = containerSurface,
        bg2 = effectiveBadgeBackground,
        minRatio = chromeFloor,
    )
    val ceilingMarkerColor = ColorContrast.bestOnColor(
        container = badgeAccent,
        preferred = preferredOnAccent,
        alternate = colorScheme.surface,
        minRatio = chromeFloor,
    )
    return AvatarComplexityColors(
        badgeAccent = badgeAccent,
        badgeContainerColor = badgeContainerColor,
        effectiveBadgeBackground = effectiveBadgeBackground,
        badgeBorderColor = badgeBorderColor,
        badgeTextColor = badgeTextColor,
        ceilingMarkerColor = ceilingMarkerColor,
    )
}

/**
 * [ResolvedLook]-aware overload of [resolveAvatarComplexityColors] deriving
 * `brutalist = look.usesWireframeChromePolicy`, `textFloor = look.textFloor`, and
 * `chromeFloor = look.chromeFloor`.
 */
fun resolveAvatarComplexityColors(
    colorScheme: ColorScheme,
    isAboveLimit: Boolean,
    look: ResolvedLook,
    containerSurface: Color = colorScheme.surfaceContainer,
): AvatarComplexityColors = resolveAvatarComplexityColors(
    colorScheme = colorScheme,
    isAboveLimit = isAboveLimit,
    containerSurface = containerSurface,
    brutalist = look.usesWireframeChromePolicy,
    textFloor = look.textFloor,
    chromeFloor = look.chromeFloor,
)

fun formatArcInteger(
    value: Int,
    locale: Locale = Locale.getDefault(),
): String = NumberFormat.getIntegerInstance(locale).format(value)

fun formatCompactArcScore(
    score: Int,
    locale: Locale = Locale.getDefault(),
): String {
    if (score < 1_000) return NumberFormat.getIntegerInstance(locale).format(score)
    val nf = NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = 0
        maximumFractionDigits = if (score < 10_000) 1 else 0
    }
    return if (score >= 1_000_000) {
        nf.maximumFractionDigits = 1
        "${nf.format(score / 1_000_000.0)}M"
    } else {
        "${nf.format(score / 1_000.0)}K"
    }
}

/**
 * Resolves WCAG 2.2 Level AA contrast-safe badge colors for any [AvatarComplexitySeverity] tier
 * on an opaque [containerSurface] (`>= 4.5:1` text, `>= 3.0:1` border against both
 * [containerSurface] and the composited badge background).
 */
fun resolveAvatarComplexitySeverityColors(
    colorScheme: ColorScheme,
    lpColors: LinkpointColors,
    severity: AvatarComplexitySeverity,
    containerSurface: Color = colorScheme.surfaceContainer,
    brutalist: Boolean = false,
    textFloor: Double = ColorContrast.WCAG_AA_TEXT,
    chromeFloor: Double = ColorContrast.WCAG_AA_CHROME,
): AvatarComplexityColors {
    val badgeAccent = when (severity) {
        AvatarComplexitySeverity.LOW -> lpColors.ok
        AvatarComplexitySeverity.NEAR_LIMIT -> lpColors.warn
        AvatarComplexitySeverity.OVER_LIMIT -> colorScheme.error
        AvatarComplexitySeverity.JELLYDOLL -> colorScheme.secondary
    }
    val preferredOnAccent = when (severity) {
        AvatarComplexitySeverity.OVER_LIMIT -> colorScheme.onError
        AvatarComplexitySeverity.JELLYDOLL -> colorScheme.onSecondary
        AvatarComplexitySeverity.LOW, AvatarComplexitySeverity.NEAR_LIMIT -> colorScheme.onPrimary
    }
    val effectiveBadgeBackground = ColorContrast.blend(
        a = containerSurface,
        b = badgeAccent,
        fraction = COMPLEXITY_BADGE_TINT_ALPHA,
    )
    val badgeContainerColor = colorScheme.brutalistAwareSurfaceTint(
        tint = badgeAccent,
        alpha = COMPLEXITY_BADGE_TINT_ALPHA,
        brutalist = brutalist,
        opaqueFallback = effectiveBadgeBackground,
    )
    val badgeTextColor = ColorContrast.ensureMinContrast(
        fg = badgeAccent,
        bg = effectiveBadgeBackground,
        minRatio = textFloor,
    )
    val badgeBorderColor = ColorContrast.ensureMinContrastAgainstBoth(
        fg = badgeAccent,
        bg1 = containerSurface,
        bg2 = effectiveBadgeBackground,
        minRatio = chromeFloor,
    )
    val ceilingMarkerColor = ColorContrast.bestOnColor(
        container = badgeAccent,
        preferred = preferredOnAccent,
        alternate = colorScheme.surface,
        minRatio = chromeFloor,
    )
    return AvatarComplexityColors(
        badgeAccent = badgeAccent,
        badgeContainerColor = badgeContainerColor,
        effectiveBadgeBackground = effectiveBadgeBackground,
        badgeBorderColor = badgeBorderColor,
        badgeTextColor = badgeTextColor,
        ceilingMarkerColor = ceilingMarkerColor,
    )
}

/**
 * [ResolvedLook]-aware overload of [resolveAvatarComplexitySeverityColors] deriving
 * `brutalist = look.usesWireframeChromePolicy`, `textFloor = look.textFloor`, and
 * `chromeFloor = look.chromeFloor`.
 */
fun resolveAvatarComplexitySeverityColors(
    colorScheme: ColorScheme,
    lpColors: LinkpointColors,
    severity: AvatarComplexitySeverity,
    look: ResolvedLook,
    containerSurface: Color = colorScheme.surfaceContainer,
): AvatarComplexityColors = resolveAvatarComplexitySeverityColors(
    colorScheme = colorScheme,
    lpColors = lpColors,
    severity = severity,
    containerSurface = containerSurface,
    brutalist = look.usesWireframeChromePolicy,
    textFloor = look.textFloor,
    chromeFloor = look.chromeFloor,
)

/**
 * Resolves WCAG 2.2 Level AA contrast-safe colors for projected 2D X-Ray ARC badges composited
 * over translucent [pillFill] above arbitrary 3D scene pixels (enforcing `>= 4.5:1` text and
 * `>= 3.0:1` border under worst-case pure-black and pure-white 3D bleed-through).
 */
fun resolveOverlayArcBadgeColors(
    colorScheme: ColorScheme,
    lpColors: LinkpointColors,
    severity: AvatarComplexitySeverity,
    pillFill: Color,
    look: ResolvedLook? = null,
    glassEnabled: Boolean = true,
): AvatarComplexityColors {
    val rawAccent = when (severity) {
        AvatarComplexitySeverity.LOW -> lpColors.ok
        AvatarComplexitySeverity.NEAR_LIMIT -> lpColors.warn
        AvatarComplexitySeverity.OVER_LIMIT -> colorScheme.error
        AvatarComplexitySeverity.JELLYDOLL -> colorScheme.secondary
    }
    val darkBackdrop = Color(red = 0f, green = 0f, blue = 0f, alpha = 1f)
    val brightBackdrop = Color(red = 1f, green = 1f, blue = 1f, alpha = 1f)
    val pillOverBlack = ColorContrast.compositeOver(pillFill, darkBackdrop)
    val pillOverWhite = ColorContrast.compositeOver(pillFill, brightBackdrop)

    val containerAlpha = if (look != null) {
        resolveProjectedOverlaySurfaceAlpha(
            look = look,
            glassEnabled = glassEnabled,
            translucentAlpha = 0.94f,
        )
    } else if (!glassEnabled) {
        1f
    } else {
        0.94f
    }
    val textFloor = look?.textFloor ?: ColorContrast.WCAG_AA_TEXT
    val chromeFloor = look?.chromeFloor ?: ColorContrast.WCAG_AA_CHROME
    val forceOpaqueContainer = look?.usesWireframeChromePolicy == true || containerAlpha >= 1f
    val opaqueBaseFill = ColorContrast.blend(
        a = colorScheme.surfaceContainer,
        b = rawAccent,
        fraction = COMPLEXITY_BADGE_TINT_ALPHA,
    )
    val badgeContainerColor = if (forceOpaqueContainer) {
        opaqueBaseFill
    } else {
        opaqueBaseFill.copy(alpha = containerAlpha)
    }
    val bgOverBlack = ColorContrast.compositeOver(badgeContainerColor, pillOverBlack)
    val bgOverWhite = ColorContrast.compositeOver(badgeContainerColor, pillOverWhite)
    val badgeTextColor = ColorContrast.ensureMinContrastAgainstBoth(
        fg = rawAccent,
        bg1 = bgOverBlack,
        bg2 = bgOverWhite,
        minRatio = textFloor,
    )
    val badgeBorderColor = ColorContrast.ensureMinContrastAgainstBoth(
        fg = rawAccent,
        bg1 = pillOverBlack,
        bg2 = pillOverWhite,
        minRatio = chromeFloor,
    )
    val ceilingMarkerColor = ColorContrast.bestOnColor(
        container = rawAccent,
        preferred = colorScheme.onPrimary,
        alternate = colorScheme.surface,
        minRatio = chromeFloor,
    )
    return AvatarComplexityColors(
        badgeAccent = rawAccent,
        badgeContainerColor = badgeContainerColor,
        effectiveBadgeBackground = bgOverBlack,
        badgeBorderColor = badgeBorderColor,
        badgeTextColor = badgeTextColor,
        ceilingMarkerColor = ceilingMarkerColor,
    )
}

fun isHeavyAttachmentComplexity(
    score: Int,
    maxAvatarComplexity: Int,
): Boolean {
    val threshold = if (maxAvatarComplexity > 0) {
        (maxAvatarComplexity / 4).coerceAtLeast(15_000)
    } else {
        30_000
    }
    return score >= threshold
}

/**
 * Compact self Avatar Rendering Cost (ARC) summary card matching the approved Material 3 dark
 * layout: total ARC score, limit pill badge, ceiling/triangle subtitle, and horizontal ceiling
 * progress bar with overrun marker.
 */
@Composable
fun SelfAvatarComplexitySummaryCard(
    report: AvatarComplexityReport?,
    maxAvatarComplexity: Int,
    modifier: Modifier = Modifier,
    cardTestTag: String = "outfits_self_arc_card",
    unavailableTestTag: String = "outfits_self_arc_unavailable",
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    ThemedSurface(
        shape = look.cardShape,
        containerColor = cs.surfaceContainer,
        modifier = modifier
            .fillMaxWidth()
            .testTag(cardTestTag),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(look.densityTokens.cardContentPadding),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            if (report == null) {
                Text(
                    text = stringResource(UiComponentsR.string.outfits_arc_unavailable),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.testTag(unavailableTestTag),
                )
            } else {
                SelfAvatarComplexityMetricsContent(
                    report = report,
                    maxAvatarComplexity = maxAvatarComplexity,
                    containerSurface = contentCs.surfaceContainer,
                )
            }
        }
    }
}

@Composable
fun SelfAvatarComplexityMetricsContent(
    report: AvatarComplexityReport,
    maxAvatarComplexity: Int,
    modifier: Modifier = Modifier,
    containerSurface: Color = MaterialTheme.colorScheme.surfaceContainer,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val activeLocale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()
    val hasLimit = maxAvatarComplexity > 0
    val isAboveLimit = hasLimit && report.score > maxAvatarComplexity
    val formattedScore = formatArcInteger(report.score, locale = activeLocale)
    val formattedTris = formatArcInteger(report.triangleEstimate, locale = activeLocale)
    val formattedLimit = if (hasLimit) formatArcInteger(maxAvatarComplexity, locale = activeLocale) else null

    val badgeLabel = when {
        !hasLimit -> stringResource(UiComponentsR.string.outfits_arc_unlimited)
        isAboveLimit -> stringResource(UiComponentsR.string.outfits_arc_above_limit, formattedLimit!!)
        else -> stringResource(UiComponentsR.string.outfits_arc_within_limit, formattedLimit!!)
    }
    val complexityColors = resolveAvatarComplexityColors(
        colorScheme = cs,
        isAboveLimit = isAboveLimit,
        look = look,
        containerSurface = containerSurface,
    )

    val subtitle = when {
        !hasLimit -> stringResource(UiComponentsR.string.outfits_arc_tris_only, formattedTris)

        isAboveLimit -> stringResource(
            UiComponentsR.string.outfits_arc_over_ceiling_tris,
            formatArcInteger(report.score - maxAvatarComplexity, locale = activeLocale),
            formattedTris,
        )

        else -> stringResource(
            UiComponentsR.string.outfits_arc_ceiling_tris,
            formattedLimit!!,
            formattedTris,
        )
    }

    val density = look.densityTokens
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(density.listSpacing),
    ) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            verticalArrangement = Arrangement.spacedBy(density.rowVerticalPadding),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("outfits_arc_score"), formattedScore),
                style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.Bold,
                color = cs.onSurface,
            )
            ThemedSurface(
                shape = look.badgeShape,
                containerColor = complexityColors.badgeContainerColor,
                border = LocalLinkpointLook.current.borderStroke(color = complexityColors.badgeBorderColor),
            ) {
                Text(
                    text = badgeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = complexityColors.badgeTextColor,
                    modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 3.dp),
                )
            }
        }

        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = cs.onSurfaceVariant,
        )

        if (hasLimit) {
            val scaleMax = if (isAboveLimit) {
                (report.score * 1.14f).coerceAtLeast(maxAvatarComplexity * 1.15f)
            } else {
                maxAvatarComplexity.toFloat()
            }
            val fillFraction = (report.score / scaleMax).coerceIn(0f, 1f)
            val ceilingFraction = if (isAboveLimit) {
                (maxAvatarComplexity / scaleMax).coerceIn(0.05f, 0.95f)
            } else {
                null
            }

            val meterContentDescription = stringResource(UiComponentsR.string.outfits_arc_meter_cd)
            val meterStateDescription = if (isAboveLimit) {
                stringResource(
                    UiComponentsR.string.outfits_arc_meter_state_above,
                    formattedScore,
                    formattedLimit!!,
                )
            } else {
                stringResource(
                    UiComponentsR.string.outfits_arc_meter_state_within,
                    formattedScore,
                    formattedLimit!!,
                )
            }

            ThemedLinearTrack(
                progress = fillFraction,
                fillColor = complexityColors.badgeAccent,
                trackFillColor = cs.surfaceContainerHighest,
                height = 8.dp,
                shape = look.badgeShape,
                markerFraction = ceilingFraction,
                markerColor = complexityColors.ceilingMarkerColor,
                contentDescription = meterContentDescription,
                stateDescription = meterStateDescription,
                modifier = Modifier.testTag("self_avatar_complexity_bar"),
            )
        }
    }
}

/**
 * Compact WCAG 2.2 AA severity-tinted ARC badge for Nearby Radar avatar rows.
 */
@Composable
fun RadarAvatarArcBadge(
    report: AvatarComplexityReport,
    maxAvatarComplexity: Int,
    modifier: Modifier = Modifier,
    containerSurface: Color = MaterialTheme.colorScheme.surfaceContainer,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val severity = AvatarComplexity.classifySeverity(report, maxAvatarComplexity)
    val colors = resolveAvatarComplexitySeverityColors(
        colorScheme = cs,
        lpColors = lp,
        severity = severity,
        look = look,
        containerSurface = containerSurface,
    )
    val activeLocale = LocalConfiguration.current.locales.get(0)
        ?: LocaleFormatters.defaultLocale()
    val compactScore = formatCompactArcScore(report.score, locale = activeLocale)
    val label = if (report.isJellyDoll) {
        stringResource(ViewerResourceBridge.stringResByName("radar_arc_badge_jellydoll_label"), compactScore)
    } else {
        stringResource(ViewerResourceBridge.stringResByName("radar_arc_badge_label"), compactScore)
    }
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        shape = look.badgeShape,
        containerColor = colors.badgeContainerColor,
        borderColor = colors.badgeBorderColor,
        modifier = modifier,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold,
            color = colors.badgeTextColor,
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 2.dp),
        )
    }
}

/**
 * Top-level one-tap avatar complexity triage panel for `WorldActionSheet`, exposing live ARC
 * severity and immediate `Auto`, `Always Render`, `JellyDoll`, and temporary derender actions
 * without requiring expanding a collapsed accordion.
 */
@Composable
fun AvatarComplexityTriageSection(
    report: AvatarComplexityReport,
    maxAvatarComplexity: Int,
    currentOverride: AvatarRenderOverride,
    onSelectOverride: (AvatarRenderOverride) -> Unit,
    onTempDerender: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val look = LocalLinkpointLook.current
    val density = look.densityTokens
    val severity = AvatarComplexity.classifySeverity(report, maxAvatarComplexity)
    val colors = resolveAvatarComplexitySeverityColors(
        colorScheme = cs,
        lpColors = lp,
        severity = severity,
        look = look,
        containerSurface = cs.surfaceContainer,
    )
    val statusText = when (severity) {
        AvatarComplexitySeverity.JELLYDOLL -> stringResource(ViewerResourceBridge.stringResByName("world_action_arc_triage_jellydoll_active"))
        AvatarComplexitySeverity.OVER_LIMIT -> stringResource(ViewerResourceBridge.stringResByName("world_action_arc_triage_over_limit"))
        AvatarComplexitySeverity.NEAR_LIMIT -> stringResource(ViewerResourceBridge.stringResByName("world_action_arc_triage_near_limit"))
        AvatarComplexitySeverity.LOW -> stringResource(UiComponentsR.string.world_action_arc_triage_within_limit)
    }
    val arcSummary = pluralStringResource(
        if (report.isJellyDoll) {
            ViewerResourceBridge.pluralResByName("world_action_arc_label_jellydoll")
        } else {
            ViewerResourceBridge.pluralResByName("world_action_arc_label")
        },
        report.attachmentCount,
        report.score,
        report.attachmentCount,
    )

    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        shape = look.cardShape,
        containerColor = cs.surfaceContainer,
        borderColor = colors.badgeBorderColor,
        modifier = modifier
            .fillMaxWidth()
            .testTag("world_action_arc_triage_section"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.cardContentPadding),
            verticalArrangement = Arrangement.spacedBy(density.listSpacing),
        ) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalArrangement = Arrangement.spacedBy(density.rowVerticalPadding),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(UiComponentsR.string.world_action_arc_triage_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = contentCs.onSurface,
                )
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = look.badgeShape,
                    containerColor = colors.badgeContainerColor,
                    borderColor = colors.badgeBorderColor,
                    modifier = Modifier.testTag("world_action_arc_severity_badge"),
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.badgeTextColor,
                        modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = 2.dp),
                    )
                }
            }
            Text(
                text = arcSummary,
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = contentCs.onSurfaceVariant,
            )
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .selectableGroup(),
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                verticalArrangement = Arrangement.spacedBy(density.rowVerticalPadding),
            ) {
                for ((ov, lblRes) in listOf(
                    AvatarRenderOverride.AUTO to ViewerResourceBridge.stringResByName("world_action_render_override_auto"),
                    AvatarRenderOverride.ALWAYS_RENDER to ViewerResourceBridge.stringResByName("world_action_render_override_always_render"),
                    AvatarRenderOverride.ALWAYS_JELLYDOLL to ViewerResourceBridge.stringResByName("world_action_render_override_jellydoll"),
                )) {
                    ThemedChip(
                        selected = currentOverride == ov,
                        onClick = { onSelectOverride(ov) },
                        label = { Text(stringResource(lblRes)) },
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("avatar_override_${ov.name.lowercase()}"),
                    )
                }
                ThemedChip(
                    label = stringResource(ViewerResourceBridge.stringResByName("world_action_derender_temp")),
                    icon = LinkpointIcons.Action.VisibilityOff,
                    onClick = onTempDerender,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("world_action_triage_derender_temp"),
                )
            }
        }
    }
}

fun resolveXRayAvatarPickHit(
    scene: SceneStore,
    label: ProjectedWorldLabel,
): PickHit? {
    val avatarObj = scene.get(label.localId)
        ?: label.avatarFullId?.let { scene.findByFullId(it) }
    if (avatarObj == null || !avatarObj.isAvatar) return null
    val avatarPos = scene.worldTransform(avatarObj)?.first ?: avatarObj.position
    return PickHit(
        obj = avatarObj,
        distance = label.distanceMeters,
        worldPoint = avatarPos,
        localPoint = Vec3.ZERO,
        faceIndex = -1,
        uv = Vec3.ZERO,
        isAvatar = true,
        fullId = avatarObj.fullId ?: label.avatarFullId,
        screenX = label.screenX,
        screenY = label.screenY,
    )
}

@Composable
fun RadarAvatarComplexityControls(
    avatarId: UUID,
    residentDisplayName: String,
    report: AvatarComplexityReport,
    avatarOverride: AvatarRenderOverride,
    maxAvatarComplexity: Int,
    onSetOverride: (AvatarRenderOverride) -> Unit,
) {
    RadarAvatarArcBadge(
        report = report,
        maxAvatarComplexity = maxAvatarComplexity,
        modifier = Modifier.testTag("radar_arc_badge_$avatarId"),
    )
    val isAlwaysRender = avatarOverride == AvatarRenderOverride.ALWAYS_RENDER
    val alwaysRenderCd = stringResource(
        if (isAlwaysRender) {
            UiComponentsR.string.radar_always_render_toggle_restore_cd
        } else {
            UiComponentsR.string.radar_always_render_toggle_enable_cd
        },
        residentDisplayName,
    )
    ThemedChip(
        selected = isAlwaysRender,
        onClick = {
            val nextOverride = if (isAlwaysRender) {
                AvatarRenderOverride.AUTO
            } else {
                AvatarRenderOverride.ALWAYS_RENDER
            }
            onSetOverride(nextOverride)
        },
        label = {
            Text(
                stringResource(
                    if (isAlwaysRender) {
                        UiComponentsR.string.radar_jellydoll_toggle_restore
                    } else {
                        UiComponentsR.string.radar_always_render_toggle_enable
                    },
                ),
            )
        },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .semantics { contentDescription = alwaysRenderCd }
            .testTag("radar_always_render_toggle_$avatarId"),
    )
    val isForcedJellyDoll = avatarOverride == AvatarRenderOverride.ALWAYS_JELLYDOLL
    val toggleCd = stringResource(
        if (isForcedJellyDoll) {
            UiComponentsR.string.radar_jellydoll_toggle_restore_cd
        } else {
            UiComponentsR.string.radar_jellydoll_toggle_enable_cd
        },
        residentDisplayName,
    )
    ThemedChip(
        selected = isForcedJellyDoll,
        onClick = {
            val nextOverride = if (isForcedJellyDoll) {
                AvatarRenderOverride.AUTO
            } else {
                AvatarRenderOverride.ALWAYS_JELLYDOLL
            }
            onSetOverride(nextOverride)
        },
        label = {
            Text(
                stringResource(
                    if (isForcedJellyDoll) {
                        UiComponentsR.string.radar_jellydoll_toggle_restore
                    } else {
                        ViewerResourceBridge.stringResByName("radar_jellydoll_toggle_enable")
                    },
                ),
            )
        },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .semantics { contentDescription = toggleCd }
            .testTag("radar_jellydoll_toggle_$avatarId"),
    )
}

@Composable
fun RadarAvatarSortDropdown(
    effectiveAvatarSort: RadarAvatarSort,
    activeAvatarSortLabel: String,
    sortMenuExpanded: Boolean,
    hideNames: Boolean,
    hideLocation: Boolean,
    onSortMenuExpandedChange: (Boolean) -> Unit,
    onAvatarSortChange: (RadarAvatarSort) -> Unit,
) {
    Box {
        ThemedChip(
            onClick = { onSortMenuExpandedChange(true) },
            leadingIcon = {
                Icon(
                    imageVector = LinkpointIcons.Action.Sort,
                    contentDescription = null,
                )
            },
            label = {
                Text(stringResource(ViewerResourceBridge.stringResByName("radar_sort_chip_label"), activeAvatarSortLabel))
            },
            modifier = Modifier
                .defaultMinSize(minHeight = 48.dp)
                .testTag("radar_sort_chip"),
        )
        ThemedDropdownMenu(
            expanded = sortMenuExpanded,
            onDismissRequest = { onSortMenuExpandedChange(false) },
        ) {
            val options = listOf(
                Triple(RadarAvatarSort.DISTANCE, ViewerResourceBridge.stringResByName("radar_sort_distance"), "radar_sort_option_distance" to true),
                Triple(RadarAvatarSort.NAME, ViewerResourceBridge.stringResByName("radar_sort_name"), "radar_sort_option_name" to !hideNames),
                Triple(RadarAvatarSort.ALTITUDE, ViewerResourceBridge.stringResByName("radar_sort_altitude"), "radar_sort_option_altitude" to !hideLocation),
                Triple(RadarAvatarSort.FRIENDS_FIRST, ViewerResourceBridge.stringResByName("radar_sort_friends_first"), "radar_sort_option_friends_first" to true),
                Triple(RadarAvatarSort.AGE, ViewerResourceBridge.stringResByName("radar_sort_age"), "radar_sort_option_age" to !hideNames),
                Triple(RadarAvatarSort.TIME_IN_REGION, ViewerResourceBridge.stringResByName("radar_sort_time_in_region"), "radar_sort_option_time_in_region" to true),
                Triple(RadarAvatarSort.COMPLEXITY, ViewerResourceBridge.stringResByName("radar_sort_complexity"), "radar_sort_option_complexity" to true),
            )
            for ((sort, labelRes, tagAndEnabled) in options) {
                val (tag, enabled) = tagAndEnabled
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(labelRes)) },
                    selected = effectiveAvatarSort == sort,
                    enabled = enabled,
                    trailingIcon = if (effectiveAvatarSort == sort) {
                        { Icon(LinkpointIcons.Status.Confirm, contentDescription = null) }
                    } else {
                        null
                    },
                    onClick = {
                        onAvatarSortChange(sort)
                        onSortMenuExpandedChange(false)
                    },
                    modifier = Modifier.testTag(tag),
                )
            }
        }
    }
}
