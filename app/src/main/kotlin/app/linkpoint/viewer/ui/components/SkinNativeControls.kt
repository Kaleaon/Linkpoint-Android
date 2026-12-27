package app.linkpoint.viewer.ui.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.R
import app.linkpoint.viewer.theme.CheckboxControlStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.RadioControlStyle
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.RetroControlBevelTokens
import app.linkpoint.viewer.theme.SliderThumbStyle
import app.linkpoint.viewer.theme.SliderTrackStyle
import app.linkpoint.viewer.theme.SwitchControlStyle
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor
import kotlin.math.floor
import kotlin.math.roundToInt

internal data class XmbSwitchColors(
    val trackLine: Color,
    val thumbFill: Color,
    val thumbBorder: Color,
)

private fun resolveWinampNativeBevel(look: ResolvedLook): RetroControlBevelTokens = look.retroControlBevel.takeIf { it.enabled } ?: LookResolver.retroControlBevelFor(LayoutPacks.WINAMP)

internal fun resolveWin95NativeBevel(look: ResolvedLook): RetroControlBevelTokens = look.retroControlBevel.takeIf { it.enabled } ?: LookResolver.retroControlBevelFor(LayoutPacks.WIN95)

internal data class XmbCheckboxColors(
    val boxFill: Color,
    val border: Color,
    val checkTint: Color,
)

internal data class XmbRadioColors(
    val ringBorder: Color,
    val dotFill: Color,
)

internal data class XmbSliderOrbColors(
    val fill: Color,
    val border: Color,
)

internal data class StargateSwitchColors(
    val trackFill: Color,
    val border: Color,
    val thumb: Color,
)

internal data class StargateCheckboxColors(
    val boxFill: Color,
    val border: Color,
    val checkTint: Color,
)

internal data class StargateRadioColors(
    val ringBorder: Color,
    val dotFill: Color,
)

internal data class StargateSliderThumbColors(
    val fill: Color,
    val border: Color,
)

internal fun resolveOrbitalSwitchColors(
    resolved: ResolvedLook,
    specularHighlight: Color,
    checked: Boolean,
): OrbitalSwitchColors = OrbitalSwitchColors(
    trackFill = if (checked) resolved.controlTrackOn else resolved.controlTrackOff,
    border = if (checked) resolved.controlTrackOn else resolved.controlBorder,
    thumbFill = if (checked) resolved.controlThumbOn else resolved.controlThumbOff,
    thumbBorder = if (checked) specularHighlight.copy(alpha = 0.75f) else Color.Transparent,
)

internal fun resolveOrbitalCheckboxColors(
    resolved: ResolvedLook,
    colorScheme: ColorScheme,
    checked: Boolean,
): OrbitalCheckboxColors = OrbitalCheckboxColors(
    boxFill = if (checked) resolved.controlTrackOn else colorScheme.surfaceContainerLow,
    border = if (checked) resolved.controlTrackOn else resolved.controlBorder,
    checkTint = resolved.controlThumbOn,
)

internal fun resolveOrbitalRadioColors(
    resolved: ResolvedLook,
    activeSurface: Color,
    selected: Boolean,
    surfaceEnvelope: List<Color> = emptyList(),
): OrbitalRadioColors {
    val ringFill = if (selected) resolved.controlTrackOn.copy(alpha = 0.14f) else Color.Transparent
    val ringBorder = if (selected) resolved.controlTrackOn else resolved.controlBorder
    val dotFill = if (selected) {
        val baseSurfaces = if (surfaceEnvelope.isNotEmpty()) {
            surfaceEnvelope
        } else {
            listOf(activeSurface.copy(alpha = 1f))
        }
        val compositedRingBackgrounds = baseSurfaces.map { bg ->
            ColorContrast.compositeOver(ringFill, bg.copy(alpha = 1f))
        }
        ColorContrast.ensureMinContrastAgainstAll(
            fg = resolved.controlTrackOn,
            backgrounds = compositedRingBackgrounds,
            minRatio = resolved.chromeFloor,
        )
    } else {
        Color.Transparent
    }
    return OrbitalRadioColors(
        ringFill = ringFill,
        ringBorder = ringBorder,
        dotFill = dotFill,
    )
}

internal fun resolveOrbitalSliderThumbColors(
    resolved: ResolvedLook,
    specularHighlight: Color,
): OrbitalSliderThumbColors = OrbitalSliderThumbColors(
    fill = resolved.controlTrackOn,
    border = specularHighlight.copy(alpha = 0.85f),
)

internal fun resolveStargateSwitchColors(
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
    checked: Boolean,
): StargateSwitchColors {
    val trackFill = (if (checked) colorScheme.primaryContainer else colorScheme.surfaceContainerHigh).copy(alpha = 1f)
    val border = ColorContrast.ensureMinContrast(
        fg = if (checked) colorScheme.primary else stateTokens.switchUncheckedOutlineColor,
        bg = trackFill,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val thumb = if (checked) {
        ColorContrast.ensureMinContrast(
            fg = colorScheme.primary,
            bg = trackFill,
            minRatio = ColorContrast.WCAG_AA_CHROME,
        )
    } else {
        ColorContrast.bestOnColor(
            container = trackFill,
            preferred = colorScheme.onSurfaceVariant,
            alternate = colorScheme.onSurface,
            minRatio = ColorContrast.WCAG_AA_CHROME,
        )
    }
    return StargateSwitchColors(
        trackFill = trackFill,
        border = border,
        thumb = thumb,
    )
}

internal fun resolveStargateCheckboxColors(
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
    checked: Boolean,
): StargateCheckboxColors {
    val surfaceOpaque = colorScheme.surface.copy(alpha = 1f)
    val boxFill = if (checked) {
        ColorContrast.ensureMinContrast(
            fg = colorScheme.primary,
            bg = surfaceOpaque,
            minRatio = ColorContrast.WCAG_AA_CHROME,
        )
    } else {
        colorScheme.surfaceContainerLow.copy(alpha = 1f)
    }
    val border = if (checked) {
        boxFill
    } else {
        ColorContrast.ensureMinContrast(
            fg = stateTokens.switchUncheckedOutlineColor,
            bg = boxFill,
            minRatio = ColorContrast.WCAG_AA_CHROME,
        )
    }
    val checkTint = ColorContrast.bestOnColor(
        container = boxFill,
        preferred = colorScheme.onPrimary,
        alternate = colorScheme.onSurface,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    return StargateCheckboxColors(
        boxFill = boxFill,
        border = border,
        checkTint = checkTint,
    )
}

internal fun resolveStargateRadioColors(
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
    selected: Boolean,
): StargateRadioColors {
    val surfaceOpaque = colorScheme.surface.copy(alpha = 1f)
    val ringBorder = ColorContrast.ensureMinContrast(
        fg = if (selected) colorScheme.primary else stateTokens.switchUncheckedOutlineColor,
        bg = surfaceOpaque,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val dotFill = ColorContrast.ensureMinContrast(
        fg = colorScheme.primary,
        bg = surfaceOpaque,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    return StargateRadioColors(
        ringBorder = ringBorder,
        dotFill = dotFill,
    )
}

internal fun resolveStargateSliderThumbColors(
    colorScheme: ColorScheme,
): StargateSliderThumbColors {
    val fill = ColorContrast.ensureMinContrast(
        fg = colorScheme.primary,
        bg = colorScheme.surface.copy(alpha = 1f),
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val border = ColorContrast.bestOnColor(
        container = fill,
        preferred = colorScheme.onPrimary,
        alternate = colorScheme.onSurface,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    return StargateSliderThumbColors(
        fill = fill,
        border = border,
    )
}

internal fun resolveXmbSwitchColors(resolved: ResolvedLook, checked: Boolean): XmbSwitchColors = XmbSwitchColors(
    trackLine = if (checked) resolved.controlTrackOn else resolved.controlBorder,
    thumbFill = if (checked) resolved.controlTrackOn else resolved.controlTrackOff,
    thumbBorder = if (checked) resolved.controlThumbOn else resolved.controlBorder,
)

internal fun resolveXmbCheckboxColors(resolved: ResolvedLook, checked: Boolean): XmbCheckboxColors = XmbCheckboxColors(
    boxFill = if (checked) resolved.controlTrackOn else Color.Transparent,
    border = if (checked) resolved.controlTrackOn else resolved.controlBorder,
    checkTint = resolved.controlThumbOn,
)

internal fun resolveXmbRadioColors(resolved: ResolvedLook, selected: Boolean): XmbRadioColors = XmbRadioColors(
    ringBorder = if (selected) resolved.controlTrackOn else resolved.controlBorder,
    dotFill = resolved.controlTrackOn,
)

internal fun resolveXmbSliderOrbColors(resolved: ResolvedLook): XmbSliderOrbColors = XmbSliderOrbColors(
    fill = resolved.controlTrackOn,
    border = resolved.controlThumbOn,
)

internal fun resolveRoundedSliderTrackHeight(thumbStyle: SliderThumbStyle): Dp = if (thumbStyle == SliderThumbStyle.XMB_ORB) 5.dp else 8.dp

internal fun resolveRoundedSliderTrackStrokeWidth(resolved: ResolvedLook): Dp = if (resolved.highContrast) resolved.controlBorderWidth else 1.dp

internal data class LcarsCheckboxColors(
    val boxFill: Color,
    val checkTint: Color,
)

internal fun resolveLcarsCheckboxColors(
    colorScheme: ColorScheme,
    checked: Boolean,
    highContrast: Boolean = false,
): LcarsCheckboxColors = LcarsCheckboxColors(
    boxFill = if (checked) colorScheme.primary else colorScheme.surfaceContainerHigh,
    checkTint = ColorContrast.bestOnColor(
        colorScheme.primary,
        colorScheme.onPrimary,
        colorScheme.onSurface,
        ColorContrast.textFloor(highContrast),
    ),
)

internal data class SegmentedPillSegmentLayout(
    val logicalIndex: Int,
    val visualIndex: Int,
    val leftPx: Float,
    val isFilled: Boolean,
)

internal data class SegmentedPillTrackGeometry(
    val segments: Int,
    val filledCount: Int,
    val gapPx: Float,
    val segmentWidthPx: Float,
    val segmentHeightPx: Float,
    val isRtl: Boolean = false,
) {
    fun visualIndexFor(logicalIndex: Int): Int = if (isRtl) (segments - 1 - logicalIndex) else logicalIndex

    fun leftPxFor(logicalIndex: Int): Float = visualIndexFor(logicalIndex) * (segmentWidthPx + gapPx)

    fun isFilled(logicalIndex: Int): Boolean = logicalIndex < filledCount

    fun segmentLayouts(): List<SegmentedPillSegmentLayout> = List(segments) { logicalIndex ->
        SegmentedPillSegmentLayout(
            logicalIndex = logicalIndex,
            visualIndex = visualIndexFor(logicalIndex),
            leftPx = leftPxFor(logicalIndex),
            isFilled = isFilled(logicalIndex),
        )
    }
}

internal fun resolveSegmentedPillTrackGeometry(
    trackWidthPx: Float,
    trackHeightPx: Float,
    segments: Int,
    nominalGapPx: Float,
    nominalHeightPx: Float,
    fraction: Float,
    isRtl: Boolean = false,
): SegmentedPillTrackGeometry? {
    if (trackWidthPx <= 0f || trackHeightPx <= 0f || segments <= 0) return null
    val clampedFraction = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
    val filledCount = (clampedFraction * segments).roundToInt().coerceIn(0, segments)
    val safeNominalGap = if (nominalGapPx.isFinite()) nominalGapPx.coerceAtLeast(0f) else 0f
    val effectiveGapPx = if (segments > 1) {
        val maxTotalGap = (trackWidthPx - segments * 1f).coerceAtLeast(0f)
        val nominalTotalGap = safeNominalGap * (segments - 1)
        minOf(nominalTotalGap, maxTotalGap) / (segments - 1)
    } else {
        0f
    }
    val segmentWidthPx = ((trackWidthPx - effectiveGapPx * (segments - 1)) / segments).coerceAtLeast(0f)
    val safeNominalHeight = if (nominalHeightPx.isFinite()) nominalHeightPx else 0f
    val segmentHeightPx = safeNominalHeight.coerceIn(0f, trackHeightPx)
    if (segmentWidthPx <= 0f || segmentHeightPx <= 0f) return null
    return SegmentedPillTrackGeometry(
        segments = segments,
        filledCount = filledCount,
        gapPx = effectiveGapPx,
        segmentWidthPx = segmentWidthPx,
        segmentHeightPx = segmentHeightPx,
        isRtl = isRtl,
    )
}

internal fun resolveWinampLedSwitchLabelColor(
    colorScheme: ColorScheme,
    checked: Boolean,
): Color = if (checked) {
    ColorContrast.ensureMinContrast(
        colorScheme.primary,
        colorScheme.surfaceContainerHighest,
        ColorContrast.WCAG_AA_TEXT,
    )
} else {
    colorScheme.onSurfaceVariant
}

/**
 * Skin-native visual indicator for [ThemedSwitchRow].
 * Interactive semantics (`Role.Switch`, `toggleable`, >= 48dp hit target, and haptics) remain on
 * the parent [ThemedSwitchRow] so TalkBack and Switch Access behavior is strictly preserved across
 * all 17 Linkpoint Layout Packs.
 */
@Composable
fun SkinSwitchIndicator(
    checked: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    hovered: Boolean = false,
    pressed: Boolean = false,
    dragged: Boolean = false,
) {
    val resolved = LocalLinkpointLook.current
    val stateTokens = rememberThemedControlStateTokens()
    SkinSwitchIndicatorContent(
        checked = checked,
        enabled = enabled,
        modifier = modifier.themedInteractiveStateOverlay(
            tokens = stateTokens,
            shape = resolved.controlTrackShape,
            enabled = enabled,
            hovered = hovered,
            pressed = pressed,
            dragged = dragged,
            borderWidth = resolved.controlBorderWidth,
        ),
        stateTokens = stateTokens,
    )
}

@Composable
private fun SkinSwitchIndicatorContent(
    checked: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    stateTokens: ThemedControlStateTokens,
) {
    val resolved = LocalLinkpointLook.current
    val profile = resolved.controlProfile
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val disabledAlpha = if (enabled) 1f else stateTokens.disabledAlpha

    when (profile.switchStyle) {
        SwitchControlStyle.TERMINAL_BRACKET -> {
            val fill = if (checked) cs.primary else cs.background
            val fg = if (checked) {
                ColorContrast.bestOnColor(fill, cs.onPrimary, cs.background, ColorContrast.WCAG_AA_TEXT)
            } else {
                cs.onSurfaceVariant
            }
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .clip(resolved.controlTrackShape)
                    .background(fill)
                    .border(
                        resolved.controlBorderWidth,
                        if (checked) cs.primary else stateTokens.switchUncheckedAccentBorderColor,
                        resolved.controlTrackShape,
                    )
                    .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing)
                    .testTag("skin_switch_terminal"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(
                        if (checked) {
                            R.string.shell_skin_switch_terminal_on
                        } else {
                            R.string.shell_skin_switch_terminal_off
                        },
                    ),
                    modifier = Modifier.clearAndSetSemantics {},
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = fg,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        SwitchControlStyle.METRO_BLOCK -> {
            // Authentic Windows Phone 7 / Metro 0dp rectangular toggle switch
            Row(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .testTag("skin_switch_metro"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = stringResource(
                        if (checked) {
                            R.string.shell_skin_switch_metro_on
                        } else {
                            R.string.shell_skin_switch_metro_off
                        },
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (checked) cs.primary else cs.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
                Box(
                    modifier = Modifier
                        .size(width = 48.dp, height = 22.dp)
                        .border(2.dp, cs.onSurface, RectangleShape)
                        .padding(3.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(if (checked) cs.primary else Color.Transparent),
                    )
                    Box(
                        modifier = Modifier
                            .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                            .width(12.dp)
                            .fillMaxHeight()
                            .background(cs.onSurface),
                    )
                }
            }
        }

        SwitchControlStyle.LCARS_PILL -> {
            // LCARS pill ON/OFF toggle matching approved Stitch design
            val pillShape = resolved.controlTrackShape
            val trackBg = if (checked) cs.primary else cs.surfaceContainerHigh
            val trackFg = ColorContrast.bestOnColor(trackBg, cs.onPrimary, cs.onSurface, resolved.textFloor)
            Row(
                modifier = modifier
                    .testTag("skin_switch_lcars")
                    .alpha(disabledAlpha)
                    .defaultMinSize(minWidth = 64.dp, minHeight = 28.dp)
                    .clip(pillShape)
                    .background(trackBg)
                    .border(resolved.controlBorderWidth, if (checked) cs.primary else cs.outlineVariant, pillShape)
                    .padding(horizontal = LocalLinkpointDensity.current.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing, Alignment.CenterHorizontally),
            ) {
                if (checked) {
                    Text(
                        text = stringResource(R.string.shell_skin_switch_on),
                        modifier = Modifier.clearAndSetSemantics {},
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = trackFg,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(resolved.controlThumbShape)
                            .background(trackFg),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(resolved.controlThumbShape)
                            .background(trackFg),
                    )
                    Text(
                        text = stringResource(R.string.shell_skin_switch_off),
                        modifier = Modifier.clearAndSetSemantics {},
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = trackFg,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        SwitchControlStyle.STARGATE_CHAMFER -> {
            val shape = ChamferedCornerShape(4.dp)
            val stargateSwitchColors = resolveStargateSwitchColors(cs, stateTokens, checked)
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = 48.dp, height = 24.dp)
                    .clip(shape)
                    .background(stargateSwitchColors.trackFill)
                    .border(1.25.dp, stargateSwitchColors.border, shape)
                    .padding(3.dp)
                    .testTag("skin_switch_stargate"),
            ) {
                Box(
                    modifier = Modifier
                        .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                        .size(width = 18.dp, height = 16.dp)
                        .clip(ChamferedCornerShape(3.dp))
                        .background(stargateSwitchColors.thumb),
                )
            }
        }

        SwitchControlStyle.WINAMP_LED -> {
            val retroBevel = resolveWinampNativeBevel(resolved)
            Row(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .bevel3DFrame(
                        raised = !checked,
                        thickness = retroBevel.thickness,
                        doubleBevel = retroBevel.doubleBevel,
                    )
                    .background(if (checked) cs.surfaceContainerHighest else cs.surfaceContainer)
                    .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing)
                    .testTag("skin_switch_winamp"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(resolved.controlThumbShape)
                        .background(if (checked) cs.primary else stateTokens.switchUncheckedLedIndicatorColor),
                )
                Text(
                    text = stringResource(
                        if (checked) R.string.shell_skin_switch_on else R.string.shell_skin_switch_off,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = resolveWinampLedSwitchLabelColor(cs, checked),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        SwitchControlStyle.WIN95_BEVEL -> {
            val retroBevel = resolveWin95NativeBevel(resolved)
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .bevel3DFrame(
                        raised = !checked,
                        thickness = retroBevel.thickness,
                        doubleBevel = retroBevel.doubleBevel,
                    )
                    .background(if (checked) cs.primaryContainer else cs.surfaceContainer)
                    .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.microSpacing)
                    .testTag("skin_switch_win95"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(
                        if (checked) R.string.shell_skin_switch_on else R.string.shell_skin_switch_off,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (checked) cs.onPrimaryContainer else cs.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        SwitchControlStyle.AQUA_GEL -> {
            val pillShape = resolved.controlTrackShape
            val aquaColors = resolveMacAquaSwitchColors(
                resolved = resolved,
                colorScheme = cs,
                specularHighlight = lp.specularHighlight,
                switchUncheckedOutlineColor = stateTokens.switchUncheckedOutlineColor,
                checked = checked,
                glassEnabled = glassEnabled,
            )
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = 48.dp, height = 26.dp)
                    .then(
                        if (checked) {
                            Modifier.macAquaGel(
                                base = aquaColors.checkedTrackGel.base,
                                highlight = aquaColors.checkedTrackGel.highlight,
                                cornerRadius = aquaColors.checkedTrackGel.cornerRadius,
                            )
                        } else {
                            Modifier
                                .clip(pillShape)
                                .background(aquaColors.uncheckedTrackFill)
                                .border(1.dp, aquaColors.uncheckedTrackBorder, pillShape)
                        },
                    )
                    .padding(3.dp)
                    .testTag("skin_switch_glass"),
            ) {
                Box(
                    modifier = Modifier
                        .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                        .size(20.dp)
                        .clip(CircleShape)
                        .then(
                            if (glassEnabled) {
                                Modifier
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(
                                                aquaColors.thumbTopFill,
                                                aquaColors.thumbBottomFill,
                                            ),
                                        ),
                                    )
                                    .border(0.75.dp, aquaColors.thumbBorder, CircleShape)
                            } else {
                                Modifier
                                    .background(aquaColors.thumbTopFill)
                                    .border(1.dp, aquaColors.thumbBorder, CircleShape)
                            },
                        ),
                )
            }
        }

        SwitchControlStyle.FROSTED_GLASS -> FrostedGlassSwitchIndicator(
            checked = checked,
            disabledAlpha = disabledAlpha,
            modifier = modifier,
        )

        SwitchControlStyle.AERO_GLOSS -> {
            val aeroShape = resolved.controlTrackShape
            val colors = resolveFrutigerAeroSwitchColors(resolved, cs, lp.specularHighlight, checked, glassEnabled)
            val cornerRadius = resolveFrutigerAeroControlCornerRadius(aeroShape, 48.dp, 26.dp, 13.dp)
            val trackModifier = if (colors.useGloss) {
                Modifier.clip(aeroShape).frutigerAeroGloss(tint = colors.trackTint, cornerRadius = cornerRadius)
            } else {
                Modifier.clip(aeroShape).background(colors.trackTint).border(resolved.controlBorderWidth, colors.trackBorder, aeroShape)
            }
            val thumbShape = resolved.controlThumbShape
            val thumbModifier = if (colors.useGloss) {
                Modifier
                    .background(Brush.verticalGradient(listOf(colors.thumbTopFill, colors.thumbBottomFill)))
                    .border(0.75.dp, colors.thumbBorder, thumbShape)
            } else {
                Modifier.background(colors.thumbTopFill).border(1.dp, colors.thumbBorder, thumbShape)
            }
            Box(
                modifier = modifier.alpha(disabledAlpha).size(width = 48.dp, height = 26.dp).then(trackModifier).padding(3.dp).testTag("skin_switch_aero"),
            ) {
                Box(
                    modifier = Modifier.align(if (checked) Alignment.CenterEnd else Alignment.CenterStart).size(20.dp).clip(thumbShape).then(thumbModifier),
                )
            }
        }

        SwitchControlStyle.XMB_LINE -> {
            val colors = resolveXmbSwitchColors(resolved, checked)
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = 44.dp, height = 20.dp)
                    .testTag("skin_switch_xmb"),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .background(colors.trackLine),
                )
                Box(
                    modifier = Modifier
                        .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(colors.thumbFill)
                        .border(1.5.dp, colors.thumbBorder, CircleShape),
                )
            }
        }

        SwitchControlStyle.SWISS_HAIRLINE -> {
            // International Typographic Style: 0dp hairline-bordered switch with rectangular thumb
            val trackBg = if (checked) resolved.controlTrackOn else resolved.controlTrackOff
            val thumbBg = if (checked) resolved.controlThumbOn else resolved.controlThumbOff
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = 46.dp, height = 24.dp)
                    .clip(resolved.controlTrackShape)
                    .background(trackBg)
                    .border(1.dp, if (checked) resolved.controlTrackOn else resolved.controlBorder, resolved.controlTrackShape)
                    .padding(3.dp)
                    .testTag("skin_switch_swiss"),
            ) {
                Box(
                    modifier = Modifier
                        .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                        .size(width = 16.dp, height = 16.dp)
                        .clip(resolved.controlThumbShape)
                        .background(thumbBg),
                )
            }
        }

        SwitchControlStyle.BRUTALIST_BLOCK -> {
            // Raw Brutalist 0dp hard-bordered rectangular switch matching approved Stitch design
            val trackBg = if (checked) resolved.controlTrackOn else resolved.controlTrackOff
            val thumbBg = if (checked) resolved.controlThumbOn else resolved.controlThumbOff
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = 46.dp, height = 24.dp)
                    .clip(resolved.controlTrackShape)
                    .background(trackBg)
                    .border(resolveBrutalistControlBorderWidth(resolved), resolved.controlBorder, resolved.controlTrackShape)
                    .padding(2.dp)
                    .testTag("skin_switch_brutalist"),
            ) {
                Box(
                    modifier = Modifier
                        .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                        .size(16.dp)
                        .clip(resolved.controlThumbShape)
                        .background(thumbBg)
                        .border(1.dp, resolved.controlBorder, resolved.controlThumbShape),
                )
            }
        }

        SwitchControlStyle.SKEUOMORPH_GROOVE -> {
            // Tactile rounded switch with top-lit recessed groove and raised circular thumb
            val trackBg = if (checked) resolved.controlTrackOn else resolved.controlTrackOff
            val recessedLighting = resolveSkeuomorphRecessedLighting(
                isLight = lp.isLight,
                scrim = cs.scrim,
                surfaceContainerLowest = cs.surfaceContainerLowest,
                specularHighlight = lp.specularHighlight,
            )
            val thumbHighlight = resolveSkeuomorphHighlightColor(
                isLight = lp.isLight,
                surfaceContainerLowest = cs.surfaceContainerLowest,
                specularHighlight = lp.specularHighlight,
            )
            val reducedMotion = rememberReducedMotionEnabled() || LocalLinkpointMotion.current.isMotionCollapsed
            val targetThumbOffsetX = if (checked) 24.dp else 0.dp
            val animatedThumbOffsetX by animateDpAsState(
                targetValue = targetThumbOffsetX,
                animationSpec = if (reducedMotion) snap() else tween(durationMillis = 160),
                label = "skeuomorph_switch_thumb_offset",
            )
            val thumbOffsetX = if (reducedMotion) targetThumbOffsetX else animatedThumbOffsetX
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = 50.dp, height = 28.dp)
                    .clip(resolved.controlTrackShape)
                    .background(trackBg)
                    .background(skeuomorphRecessedWellBrush(recessedLighting))
                    .border(1.dp, if (checked) resolved.controlTrackOn else resolved.controlBorder, resolved.controlTrackShape)
                    .padding(3.dp)
                    .testTag("skin_switch_skeuomorph"),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .offset { IntOffset(thumbOffsetX.roundToPx(), 0) }
                        .size(20.dp)
                        .shadow(
                            elevation = if (enabled) 2.5.dp else 0.5.dp,
                            shape = resolved.controlThumbShape,
                            ambientColor = cs.scrim,
                            spotColor = cs.scrim,
                            clip = false,
                        )
                        .clip(resolved.controlThumbShape)
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    thumbHighlight,
                                    cs.surfaceContainerHigh,
                                ),
                            ),
                        )
                        .border(
                            1.dp,
                            resolveSkeuomorphSwitchThumbBorderColor(
                                look = resolved,
                                containerColor = cs.surfaceContainerHigh,
                            ),
                            resolved.controlThumbShape,
                        )
                        .testTag("skin_switch_skeuomorph_thumb"),
                )
            }
        }

        SwitchControlStyle.CYBERPUNK_HUD -> {
            // Cyberpunk HUD chamfered wireframe switch
            val switchColors = resolveCyberpunkSwitchColors(resolved, checked)
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = 48.dp, height = 24.dp)
                    .clip(resolved.controlTrackShape)
                    .background(switchColors.track)
                    .border(switchColors.borderWidth, switchColors.border, resolved.controlTrackShape)
                    .padding(3.dp)
                    .testTag("skin_switch_cyberpunk"),
            ) {
                Box(
                    modifier = Modifier
                        .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                        .size(width = 18.dp, height = 16.dp)
                        .clip(resolved.controlThumbShape)
                        .background(switchColors.thumb),
                )
            }
        }

        SwitchControlStyle.ART_DECO_DIAMOND -> {
            // Art Deco architectural rule switch with rotated diamond thumb
            val trackBg = if (checked) resolved.controlTrackOn else resolved.controlTrackOff
            val thumbBg = if (checked) resolved.controlThumbOn else resolved.controlThumbOff
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = 48.dp, height = 24.dp)
                    .clip(resolved.controlTrackShape)
                    .background(trackBg)
                    .border(resolved.controlBorderWidth, if (checked) resolved.controlTrackOn else resolved.controlBorder, resolved.controlTrackShape)
                    .padding(horizontal = 4.dp, vertical = 3.dp) // guardrail-allow-literal-padding: fixed optical thumb inset inside 48x24dp Art Deco switch track
                    .testTag("skin_switch_artdeco"),
            ) {
                Box(
                    modifier = Modifier
                        .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                        .size(14.dp)
                        .rotate(45f)
                        .clip(resolved.controlThumbShape)
                        .background(thumbBg),
                )
            }
        }

        SwitchControlStyle.EDITORIAL_RULE -> {
            // Press editorial switch with hairline rule framing and crisp square block thumb
            val trackBg = if (checked) resolved.controlTrackOn else resolved.controlTrackOff
            val thumbBg = if (checked) resolved.controlThumbOn else resolved.controlThumbOff
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = 46.dp, height = 24.dp)
                    .clip(resolved.controlTrackShape)
                    .background(trackBg)
                    .border(resolveEditorialControlBorderWidth(resolved), if (checked) resolved.controlTrackOn else resolved.controlBorder, resolved.controlTrackShape)
                    .padding(3.dp)
                    .testTag("skin_switch_editorial"),
            ) {
                Box(
                    modifier = Modifier
                        .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                        .size(width = 16.dp, height = 16.dp)
                        .clip(resolved.controlThumbShape)
                        .background(thumbBg),
                )
            }
        }

        SwitchControlStyle.ORBITAL_BEACON -> {
            // Orbital HUD capsule canopy switch with illuminated beacon thumb
            val colors = resolveOrbitalSwitchColors(
                resolved = resolved,
                specularHighlight = lp.specularHighlight,
                checked = checked,
            )
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = 48.dp, height = 26.dp)
                    .clip(resolved.controlTrackShape)
                    .background(colors.trackFill)
                    .border(resolved.controlBorderWidth, colors.border, resolved.controlTrackShape)
                    .padding(3.dp)
                    .testTag("skin_switch_orbital"),
            ) {
                Box(
                    modifier = Modifier
                        .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                        .size(18.dp)
                        .clip(resolved.controlThumbShape)
                        .background(colors.thumbFill)
                        .border(1.dp, colors.thumbBorder, resolved.controlThumbShape),
                )
            }
        }

        SwitchControlStyle.COMPACT_CAPSULE -> {
            // Ultra-slim compact dock switch conserving horizontal chrome
            val trackBg = if (checked) resolved.controlTrackOn else resolved.controlTrackOff
            val thumbBg = if (checked) resolved.controlThumbOn else resolved.controlThumbOff
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = 42.dp, height = 22.dp)
                    .clip(resolved.controlTrackShape)
                    .background(trackBg)
                    .border(resolved.controlBorderWidth, if (checked) resolved.controlTrackOn else resolved.controlBorder, resolved.controlTrackShape)
                    .padding(2.dp)
                    .testTag("skin_switch_compact"),
            ) {
                Box(
                    modifier = Modifier
                        .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                        .size(16.dp)
                        .clip(resolved.controlThumbShape)
                        .background(thumbBg),
                )
            }
        }

        SwitchControlStyle.M3_EXPRESSIVE_PILL -> {
            // Bold M3 Expressive pill switch with emphasized thumb scale contrast
            val trackBg = if (checked) resolved.controlTrackOn else resolved.controlTrackOff
            val thumbBg = if (checked) resolved.controlThumbOn else resolved.controlThumbOff
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = 52.dp, height = 28.dp)
                    .clip(resolved.controlTrackShape)
                    .background(trackBg)
                    .border(if (checked) 1.5.dp else resolved.controlBorderWidth, if (checked) resolved.controlTrackOn else resolved.controlBorder, resolved.controlTrackShape)
                    .padding(horizontal = 4.dp, vertical = 3.dp) // guardrail-allow-literal-padding: fixed optical thumb inset inside 52x28dp M3 Expressive switch track
                    .testTag("skin_switch_m3_expressive"),
            ) {
                Box(
                    modifier = Modifier
                        .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                        .size(if (checked) 20.dp else 16.dp)
                        .clip(resolved.controlThumbShape)
                        .background(thumbBg),
                )
            }
        }

        SwitchControlStyle.DOCK_PILL -> {
            // Polished floating dock pill switch
            val trackBg = if (checked) resolved.controlTrackOn else resolved.controlTrackOff
            val thumbBg = if (checked) resolved.controlThumbOn else resolved.controlThumbOff
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = 48.dp, height = 26.dp)
                    .clip(resolved.controlTrackShape)
                    .background(trackBg)
                    .border(resolved.controlBorderWidth, if (checked) resolved.controlTrackOn else resolved.controlBorder, resolved.controlTrackShape)
                    .padding(3.dp)
                    .testTag("skin_switch_polished"),
            ) {
                Box(
                    modifier = Modifier
                        .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                        .size(18.dp)
                        .clip(resolved.controlThumbShape)
                        .background(thumbBg),
                )
            }
        }
    }
}

internal const val FROSTED_NATIVE_CONTROL_REFRACTION = 0.85f
internal const val FROSTED_NATIVE_SWITCH_CHECKED_ALPHA = 0.42f
internal const val FROSTED_NATIVE_SWITCH_UNCHECKED_ALPHA = 0.68f
internal const val FROSTED_NATIVE_CHECKBOX_CHECKED_ALPHA = 0.45f
internal const val FROSTED_NATIVE_CHECKBOX_UNCHECKED_ALPHA = 0.68f
internal const val FROSTED_NATIVE_RADIO_SELECTED_ALPHA = 0.42f
internal const val FROSTED_NATIVE_RADIO_UNSELECTED_ALPHA = 0.68f
internal const val FROSTED_NATIVE_SLIDER_THUMB_ALPHA = 0.86f
private const val FROSTED_NATIVE_NESTED_ACTIVE_ALPHA = 0.78f

private data class FrostedNativeSurfaceResolution(
    val useLiquidGlassSurface: Boolean,
    val surfaceTint: Color,
    val surfaceIsLight: Boolean,
    val compositeEnvelope: List<Color>,
    val overlayColor: Color,
    val overlayOpacity: Float,
    val overlayBlendMode: String?,
)

private fun lerpFrostedSrgb(from: Color, to: Color, t: Float): Color {
    val clamped = t.coerceIn(0f, 1f)
    return Color(
        red = from.red + (to.red - from.red) * clamped,
        green = from.green + (to.green - from.green) * clamped,
        blue = from.blue + (to.blue - from.blue) * clamped,
        alpha = from.alpha,
    )
}

private fun resolveFrostedNativeSurface(
    baseSurface: Color,
    requestedAlpha: Float,
    activeFill: Boolean,
    minContrast: Double,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    highlight: Color,
    themeIsLight: Boolean,
    glassEnabled: Boolean,
    inFrostedHost: Boolean,
): FrostedNativeSurfaceResolution {
    val opaqueBase = baseSurface.copy(alpha = 1f)
    val surfaceIsLight = ColorContrast.isLightSurface(opaqueBase)
    val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
    val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
    val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null

    if (!glassEnabled) {
        return FrostedNativeSurfaceResolution(
            useLiquidGlassSurface = false,
            surfaceTint = opaqueBase,
            surfaceIsLight = surfaceIsLight,
            compositeEnvelope = listOf(opaqueBase),
            overlayColor = Color.Unspecified,
            overlayOpacity = 0f,
            overlayBlendMode = null,
        )
    }

    if (inFrostedHost) {
        val hostEnvelope = ColorContrast.frostedControlCompositeEnvelope(
            baseSurface = colorScheme.surfaceContainerHigh,
            alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
            highlight = highlight,
            isLight = themeIsLight,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            overlayColor = overlayColor,
            overlayOpacity = overlayOpacity,
            overlayBlendMode = overlayBlendMode,
        )
        if (!activeFill) {
            val insetFill = resolveFrostedInsetContainerColor(
                colorScheme = colorScheme,
                isLight = themeIsLight,
            )
            val insetEnvelope = hostEnvelope.map { ColorContrast.compositeOver(insetFill, it) }
            return FrostedNativeSurfaceResolution(
                useLiquidGlassSurface = false,
                surfaceTint = insetFill,
                surfaceIsLight = themeIsLight,
                compositeEnvelope = hostEnvelope + insetEnvelope,
                overlayColor = overlayColor,
                overlayOpacity = overlayOpacity,
                overlayBlendMode = overlayBlendMode,
            )
        }
        val anchorInk = if (surfaceIsLight) ColorContrast.BLACK else ColorContrast.WHITE
        val anchorTarget = if (surfaceIsLight) ColorContrast.WHITE else ColorContrast.BLACK
        val initialAlpha = maxOf(requestedAlpha, FROSTED_NATIVE_NESTED_ACTIVE_ALPHA).coerceIn(0f, 1f)

        fun nestedEnvelopeFor(candidateFill: Color): List<Color> = hostEnvelope.map { ColorContrast.compositeOver(candidateFill, it) }

        fun isNestedFeasible(candidateFill: Color): Boolean = nestedEnvelopeFor(candidateFill).all {
            ColorContrast.contrastRatio(anchorInk, it) >= minContrast
        }

        var resolvedInsetFill = opaqueBase.copy(alpha = initialAlpha)
        if (!isNestedFeasible(resolvedInsetFill)) {
            if (isNestedFeasible(opaqueBase)) {
                var lo = initialAlpha
                var hi = 1f
                repeat(12) {
                    val mid = (lo + hi) * 0.5f
                    if (isNestedFeasible(opaqueBase.copy(alpha = mid))) hi = mid else lo = mid
                }
                resolvedInsetFill = opaqueBase.copy(alpha = hi)
            } else {
                var lo = 0f
                var hi = 1f
                repeat(16) {
                    val mid = (lo + hi) * 0.5f
                    val candidate = lerpFrostedSrgb(opaqueBase, anchorTarget, mid).copy(alpha = 1f)
                    if (isNestedFeasible(candidate)) hi = mid else lo = mid
                }
                resolvedInsetFill = lerpFrostedSrgb(opaqueBase, anchorTarget, hi).copy(alpha = 1f)
            }
        }
        val combinedEnvelope = listOf(resolvedInsetFill.copy(alpha = 1f)) + nestedEnvelopeFor(resolvedInsetFill)
        return FrostedNativeSurfaceResolution(
            useLiquidGlassSurface = false,
            surfaceTint = resolvedInsetFill,
            surfaceIsLight = surfaceIsLight,
            compositeEnvelope = combinedEnvelope,
            overlayColor = overlayColor,
            overlayOpacity = overlayOpacity,
            overlayBlendMode = overlayBlendMode,
        )
    }

    // Standalone frosted surface: calibrate via ColorContrast.resolveLiquidGlassTint and
    // ColorContrast.frostedControlCompositeEnvelope with explicit surface polarity and palette overlay.
    val baseEnvelope = ColorContrast.frostedControlCompositeEnvelope(
        baseSurface = opaqueBase,
        alpha = requestedAlpha,
        highlight = highlight,
        isLight = surfaceIsLight,
        refractionStrength = FROSTED_NATIVE_CONTROL_REFRACTION,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
        minTextContrast = minContrast,
    )
    var calibratedTint = ColorContrast.resolveLiquidGlassTint(
        baseTint = opaqueBase,
        alpha = requestedAlpha,
        highlight = highlight,
        isLight = surfaceIsLight,
        refractionStrength = FROSTED_NATIVE_CONTROL_REFRACTION,
        minTextContrast = minContrast,
    )
    var renderedTint = ColorContrast.applyLiquidGlassOverlayTint(
        tint = calibratedTint,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
    )
    val anchorInk = if (surfaceIsLight) ColorContrast.BLACK else ColorContrast.WHITE
    val anchorTarget = if (surfaceIsLight) ColorContrast.WHITE else ColorContrast.BLACK

    fun isRenderedFeasible(candidateTint: Color): Boolean {
        val overlaid = ColorContrast.applyLiquidGlassOverlayTint(
            tint = candidateTint,
            overlayColor = overlayColor,
            overlayOpacity = overlayOpacity,
            overlayBlendMode = overlayBlendMode,
        )
        return ColorContrast.liquidGlassCompositeEnvelope(
            tint = overlaid,
            highlight = highlight,
            isLight = surfaceIsLight,
            refractionStrength = FROSTED_NATIVE_CONTROL_REFRACTION,
        ).all { ColorContrast.contrastRatio(anchorInk, it) >= minContrast }
    }

    if (renderedTint != calibratedTint && !isRenderedFeasible(calibratedTint)) {
        val extremeAtAlpha = anchorTarget.copy(alpha = calibratedTint.alpha)
        if (isRenderedFeasible(extremeAtAlpha)) {
            var lo = 0f
            var hi = 1f
            repeat(16) {
                val mid = (lo + hi) * 0.5f
                val candidate = lerpFrostedSrgb(calibratedTint, anchorTarget, mid).copy(alpha = calibratedTint.alpha)
                if (isRenderedFeasible(candidate)) hi = mid else lo = mid
            }
            calibratedTint = lerpFrostedSrgb(calibratedTint, anchorTarget, hi).copy(alpha = calibratedTint.alpha)
        } else {
            var loAlpha = calibratedTint.alpha
            var hiAlpha = ColorContrast.LIQUID_GLASS_AGSL_OUTPUT_ALPHA_MAX
            repeat(16) {
                val midAlpha = (loAlpha + hiAlpha) * 0.5f
                val candidate = anchorTarget.copy(alpha = midAlpha)
                if (isRenderedFeasible(candidate)) hiAlpha = midAlpha else loAlpha = midAlpha
            }
            calibratedTint = anchorTarget.copy(alpha = hiAlpha)
        }
        renderedTint = ColorContrast.applyLiquidGlassOverlayTint(
            tint = calibratedTint,
            overlayColor = overlayColor,
            overlayOpacity = overlayOpacity,
            overlayBlendMode = overlayBlendMode,
        )
    }

    val renderedEnvelope = ColorContrast.liquidGlassCompositeEnvelope(
        tint = renderedTint,
        highlight = highlight,
        isLight = surfaceIsLight,
        refractionStrength = FROSTED_NATIVE_CONTROL_REFRACTION,
    )
    val fullEnvelope = if (renderedTint == calibratedTint) {
        baseEnvelope
    } else {
        baseEnvelope + renderedEnvelope
    }
    return FrostedNativeSurfaceResolution(
        useLiquidGlassSurface = true,
        surfaceTint = calibratedTint,
        surfaceIsLight = surfaceIsLight,
        compositeEnvelope = fullEnvelope,
        overlayColor = overlayColor,
        overlayOpacity = overlayOpacity,
        overlayBlendMode = overlayBlendMode,
    )
}

internal data class FrostedNativeSwitchColors(
    val useLiquidGlassSurface: Boolean,
    val trackTint: Color,
    val trackIsLight: Boolean,
    val trackCompositeEnvelope: List<Color>,
    val trackBorderColor: Color,
    val thumbFillColor: Color,
    val thumbBorderColor: Color,
    val overlayColor: Color,
    val overlayOpacity: Float,
    val overlayBlendMode: String?,
)

internal fun resolveFrostedNativeSwitchColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    highlight: Color,
    themeIsLight: Boolean,
    checked: Boolean,
    glassEnabled: Boolean,
    inFrostedHost: Boolean,
): FrostedNativeSwitchColors {
    val baseTrackColor = if (checked) look.controlTrackOn else look.controlTrackOff
    val surface = resolveFrostedNativeSurface(
        baseSurface = baseTrackColor,
        requestedAlpha = if (checked) FROSTED_NATIVE_SWITCH_CHECKED_ALPHA else FROSTED_NATIVE_SWITCH_UNCHECKED_ALPHA,
        activeFill = checked,
        minContrast = ColorContrast.WCAG_AA_TEXT,
        look = look,
        colorScheme = colorScheme,
        highlight = highlight,
        themeIsLight = themeIsLight,
        glassEnabled = glassEnabled,
        inFrostedHost = inFrostedHost,
    )
    val trackBorderColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = if (checked) colorScheme.primary else look.controlBorder,
        backgrounds = surface.compositeEnvelope,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val rawThumbColor = if (checked) look.controlThumbOn else look.controlThumbOff
    val thumbFillColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = rawThumbColor,
        backgrounds = surface.compositeEnvelope,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val thumbBorderColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = if (checked) colorScheme.primary else look.controlBorder,
        backgrounds = surface.compositeEnvelope,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    return FrostedNativeSwitchColors(
        useLiquidGlassSurface = surface.useLiquidGlassSurface,
        trackTint = surface.surfaceTint,
        trackIsLight = surface.surfaceIsLight,
        trackCompositeEnvelope = surface.compositeEnvelope,
        trackBorderColor = trackBorderColor,
        thumbFillColor = thumbFillColor,
        thumbBorderColor = thumbBorderColor,
        overlayColor = surface.overlayColor,
        overlayOpacity = surface.overlayOpacity,
        overlayBlendMode = surface.overlayBlendMode,
    )
}

internal data class FrostedNativeCheckboxColors(
    val useLiquidGlassSurface: Boolean,
    val boxTint: Color,
    val boxIsLight: Boolean,
    val compositeEnvelope: List<Color>,
    val borderColor: Color,
    val checkTint: Color,
    val overlayColor: Color,
    val overlayOpacity: Float,
    val overlayBlendMode: String?,
)

internal fun resolveFrostedNativeCheckboxColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    highlight: Color,
    themeIsLight: Boolean,
    checked: Boolean,
    glassEnabled: Boolean,
    inFrostedHost: Boolean,
): FrostedNativeCheckboxColors {
    val baseFill = if (checked) look.controlTrackOn else look.controlTrackOff
    val surface = resolveFrostedNativeSurface(
        baseSurface = baseFill,
        requestedAlpha = if (checked) FROSTED_NATIVE_CHECKBOX_CHECKED_ALPHA else FROSTED_NATIVE_CHECKBOX_UNCHECKED_ALPHA,
        activeFill = checked,
        minContrast = ColorContrast.WCAG_AA_TEXT,
        look = look,
        colorScheme = colorScheme,
        highlight = highlight,
        themeIsLight = themeIsLight,
        glassEnabled = glassEnabled,
        inFrostedHost = inFrostedHost,
    )
    val borderColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = if (checked) colorScheme.primary else look.controlBorder,
        backgrounds = surface.compositeEnvelope,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val checkTint = ColorContrast.ensureMinContrastAgainstAll(
        fg = look.controlThumbOn,
        backgrounds = surface.compositeEnvelope,
        minRatio = ColorContrast.WCAG_AA_TEXT,
    )
    return FrostedNativeCheckboxColors(
        useLiquidGlassSurface = surface.useLiquidGlassSurface,
        boxTint = surface.surfaceTint,
        boxIsLight = surface.surfaceIsLight,
        compositeEnvelope = surface.compositeEnvelope,
        borderColor = borderColor,
        checkTint = checkTint,
        overlayColor = surface.overlayColor,
        overlayOpacity = surface.overlayOpacity,
        overlayBlendMode = surface.overlayBlendMode,
    )
}

internal data class FrostedNativeRadioColors(
    val useLiquidGlassSurface: Boolean,
    val ringTint: Color,
    val ringIsLight: Boolean,
    val compositeEnvelope: List<Color>,
    val ringBorder: Color,
    val dotColor: Color,
    val overlayColor: Color,
    val overlayOpacity: Float,
    val overlayBlendMode: String?,
)

internal fun resolveFrostedNativeRadioColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    highlight: Color,
    themeIsLight: Boolean,
    selected: Boolean,
    glassEnabled: Boolean,
    inFrostedHost: Boolean,
): FrostedNativeRadioColors {
    val baseFill = if (selected) look.controlTrackOn else look.controlTrackOff
    val surface = resolveFrostedNativeSurface(
        baseSurface = baseFill,
        requestedAlpha = if (selected) FROSTED_NATIVE_RADIO_SELECTED_ALPHA else FROSTED_NATIVE_RADIO_UNSELECTED_ALPHA,
        activeFill = selected,
        minContrast = ColorContrast.WCAG_AA_TEXT,
        look = look,
        colorScheme = colorScheme,
        highlight = highlight,
        themeIsLight = themeIsLight,
        glassEnabled = glassEnabled,
        inFrostedHost = inFrostedHost,
    )
    val ringBorder = ColorContrast.ensureMinContrastAgainstAll(
        fg = if (selected) colorScheme.primary else look.controlBorder,
        backgrounds = surface.compositeEnvelope,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    val dotColor = ColorContrast.ensureMinContrastAgainstAll(
        fg = look.controlThumbOn,
        backgrounds = surface.compositeEnvelope,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    return FrostedNativeRadioColors(
        useLiquidGlassSurface = surface.useLiquidGlassSurface,
        ringTint = surface.surfaceTint,
        ringIsLight = surface.surfaceIsLight,
        compositeEnvelope = surface.compositeEnvelope,
        ringBorder = ringBorder,
        dotColor = dotColor,
        overlayColor = surface.overlayColor,
        overlayOpacity = surface.overlayOpacity,
        overlayBlendMode = surface.overlayBlendMode,
    )
}

internal data class FrostedNativeSliderThumbColors(
    val useLiquidGlassSurface: Boolean,
    val thumbTint: Color,
    val thumbIsLight: Boolean,
    val compositeEnvelope: List<Color>,
    val thumbBorder: Color,
    val overlayColor: Color,
    val overlayOpacity: Float,
    val overlayBlendMode: String?,
)

internal fun resolveFrostedNativeSliderThumbColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    highlight: Color,
    themeIsLight: Boolean,
    glassEnabled: Boolean,
    inFrostedHost: Boolean,
): FrostedNativeSliderThumbColors {
    val surface = resolveFrostedNativeSurface(
        baseSurface = look.controlThumbOn,
        requestedAlpha = FROSTED_NATIVE_SLIDER_THUMB_ALPHA,
        activeFill = true,
        minContrast = ColorContrast.WCAG_AA_TEXT,
        look = look,
        colorScheme = colorScheme,
        highlight = highlight,
        themeIsLight = themeIsLight,
        glassEnabled = glassEnabled,
        inFrostedHost = inFrostedHost,
    )
    val thumbBorder = ColorContrast.ensureMinContrastAgainstAll(
        fg = colorScheme.primary,
        backgrounds = surface.compositeEnvelope,
        minRatio = ColorContrast.WCAG_AA_CHROME,
    )
    return FrostedNativeSliderThumbColors(
        useLiquidGlassSurface = surface.useLiquidGlassSurface,
        thumbTint = surface.surfaceTint,
        thumbIsLight = surface.surfaceIsLight,
        compositeEnvelope = surface.compositeEnvelope,
        thumbBorder = thumbBorder,
        overlayColor = surface.overlayColor,
        overlayOpacity = surface.overlayOpacity,
        overlayBlendMode = surface.overlayBlendMode,
    )
}

@Composable
private fun FrostedGlassSwitchIndicator(
    checked: Boolean,
    disabledAlpha: Float,
    modifier: Modifier = Modifier,
) {
    val resolved = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = LocalFrostedBackdropHost.current
    val pillShape = resolved.controlTrackShape
    val colors = resolveFrostedNativeSwitchColors(
        look = resolved,
        colorScheme = cs,
        highlight = lp.specularHighlight,
        themeIsLight = lp.isLight,
        checked = checked,
        glassEnabled = glassEnabled,
        inFrostedHost = inFrostedHost,
    )
    val trackModifier = if (colors.useLiquidGlassSurface) {
        Modifier
            .clip(pillShape)
            .liquidGlassSurface(
                tint = colors.trackTint,
                accent = cs.primary,
                highlight = lp.specularHighlight,
                cornerRadius = 13.dp,
                isLight = colors.trackIsLight,
                refractionStrength = FROSTED_NATIVE_CONTROL_REFRACTION,
                glassEnabled = true,
                borderColor = colors.trackBorderColor,
                overlayColor = colors.overlayColor,
                overlayOpacity = colors.overlayOpacity,
                overlayBlendMode = colors.overlayBlendMode,
            )
    } else {
        Modifier
            .clip(pillShape)
            .background(colors.trackTint)
            .border(1.5.dp, colors.trackBorderColor, pillShape)
    }
    val thumbModifier = Modifier
        .size(20.dp)
        .clip(CircleShape)
        .background(colors.thumbFillColor)
        .border(1.dp, colors.thumbBorderColor, CircleShape)
    Box(
        modifier = modifier
            .alpha(disabledAlpha)
            .size(width = 48.dp, height = 26.dp)
            .then(trackModifier)
            .padding(3.dp)
            .testTag(if (glassEnabled) "skin_switch_frosted_glass" else "skin_switch_frosted_glass_solid"),
    ) {
        Box(
            modifier = Modifier
                .align(if (checked) Alignment.CenterEnd else Alignment.CenterStart)
                .then(thumbModifier),
        )
    }
}

@Immutable
internal data class MacAquaSwitchColors(
    val checkedTrackGel: MacAquaGelStyle,
    val uncheckedTrackFill: Color,
    val uncheckedTrackBorder: Color,
    val thumbTopFill: Color,
    val thumbBottomFill: Color,
    val thumbBorder: Color,
)

@Immutable
internal data class MacAquaCheckboxColors(
    val checkedGel: MacAquaGelStyle,
    val uncheckedFill: Color,
    val uncheckedBorder: Color,
    val checkTint: Color,
)

@Immutable
internal data class MacAquaRadioColors(
    val selectedGel: MacAquaGelStyle,
    val unselectedFill: Color,
    val unselectedBorder: Color,
    val dotColor: Color,
)

@Immutable
internal data class MacAquaSliderOrbColors(
    val orbGel: MacAquaGelStyle,
    val border: Color,
)

internal fun resolveMacAquaSwitchColors(
    resolved: ResolvedLook,
    colorScheme: ColorScheme,
    specularHighlight: Color,
    switchUncheckedOutlineColor: Color,
    checked: Boolean,
    glassEnabled: Boolean,
    policy: MacAquaAccessibilityPolicy = MacAquaAccessibilityPolicy.from(resolved, glassEnabled = glassEnabled),
): MacAquaSwitchColors {
    val allowSpecular = policy.allowGelSpecular
    val chromeFloor = policy.chromeFloor
    val preferredThumbTop = if (allowSpecular) {
        specularHighlight
    } else if (checked) {
        resolved.controlThumbOn
    } else {
        resolved.controlThumbOff
    }
    val checkedTrackGel = resolveMacAquaGelStyle(
        containerColor = colorScheme.primary,
        primary = colorScheme.primary,
        scrim = colorScheme.scrim,
        specularHighlight = specularHighlight,
        foreground = preferredThumbTop,
        alternateForeground = colorScheme.onPrimary,
        minContrastRatio = chromeFloor,
        cornerRadius = 13.dp,
        allowSpecular = allowSpecular,
    )
    val opaqueUncheckedTrack = colorScheme.surfaceContainerHighest.copy(alpha = 1f)
    val uncheckedTrackFill = if (allowSpecular) {
        colorScheme.surfaceContainerHighest.copy(alpha = 0.78f)
    } else {
        opaqueUncheckedTrack
    }
    val uncheckedTrackBorder = ColorContrast.ensureMinContrastAgainstBoth(
        fg = switchUncheckedOutlineColor,
        bg1 = opaqueUncheckedTrack,
        bg2 = colorScheme.surface,
        minRatio = chromeFloor,
    )

    val activeTrackBase = if (checked) checkedTrackGel.base.copy(alpha = 1f) else opaqueUncheckedTrack
    val activeTrackPeak = if (checked && allowSpecular) checkedTrackGel.specularPeakSurface else activeTrackBase
    val thumbTopFill = if (checked) {
        ColorContrast.ensureMinContrastAgainstBoth(
            fg = preferredThumbTop,
            bg1 = activeTrackBase,
            bg2 = activeTrackPeak,
            minRatio = chromeFloor,
        )
    } else {
        ColorContrast.ensureMinContrast(
            fg = preferredThumbTop,
            bg = opaqueUncheckedTrack,
            minRatio = chromeFloor,
        )
    }
    val thumbBottomFill = if (!allowSpecular) {
        thumbTopFill
    } else if (checked) {
        ColorContrast.ensureMinContrastAgainstBoth(
            fg = colorScheme.surfaceContainerHigh,
            bg1 = activeTrackBase,
            bg2 = activeTrackPeak,
            minRatio = chromeFloor,
        )
    } else {
        ColorContrast.ensureMinContrast(
            fg = colorScheme.surfaceContainerHigh,
            bg = opaqueUncheckedTrack,
            minRatio = chromeFloor,
        )
    }
    val preferredThumbBorder = if (allowSpecular) specularHighlight else resolved.controlBorder
    val thumbBorder = if (checked) {
        ColorContrast.ensureMinContrastAgainstBoth(
            fg = preferredThumbBorder,
            bg1 = activeTrackBase,
            bg2 = activeTrackPeak,
            minRatio = chromeFloor,
        )
    } else {
        ColorContrast.ensureMinContrast(
            fg = preferredThumbBorder,
            bg = opaqueUncheckedTrack,
            minRatio = chromeFloor,
        )
    }
    return MacAquaSwitchColors(
        checkedTrackGel = checkedTrackGel,
        uncheckedTrackFill = uncheckedTrackFill,
        uncheckedTrackBorder = uncheckedTrackBorder,
        thumbTopFill = thumbTopFill,
        thumbBottomFill = thumbBottomFill,
        thumbBorder = thumbBorder,
    )
}

internal fun resolveMacAquaCheckboxColors(
    colorScheme: ColorScheme,
    specularHighlight: Color,
    policy: MacAquaAccessibilityPolicy,
): MacAquaCheckboxColors {
    val allowSpecular = policy.allowGelSpecular
    val chromeFloor = policy.chromeFloor
    val checkedGel = resolveMacAquaGelStyle(
        containerColor = colorScheme.primary,
        primary = colorScheme.primary,
        scrim = colorScheme.scrim,
        specularHighlight = specularHighlight,
        foreground = colorScheme.onPrimary,
        alternateForeground = colorScheme.onSurface,
        minContrastRatio = chromeFloor,
        cornerRadius = 6.dp,
        allowSpecular = allowSpecular,
    )
    val opaqueUnchecked = colorScheme.surfaceContainerHighest.copy(alpha = 1f)
    val uncheckedFill = if (allowSpecular) {
        colorScheme.surfaceContainerHighest.copy(alpha = 0.72f)
    } else {
        opaqueUnchecked
    }
    val uncheckedBorder = ColorContrast.ensureMinContrastAgainstBoth(
        fg = colorScheme.outlineVariant,
        bg1 = opaqueUnchecked,
        bg2 = colorScheme.surface,
        minRatio = chromeFloor,
    )
    val checkTint = checkedGel.contentColor ?: ColorContrast.bestOnColor(
        container = checkedGel.specularPeakSurface,
        preferred = colorScheme.onPrimary,
        alternate = colorScheme.onSurface,
        minRatio = chromeFloor,
    )
    return MacAquaCheckboxColors(
        checkedGel = checkedGel,
        uncheckedFill = uncheckedFill,
        uncheckedBorder = uncheckedBorder,
        checkTint = checkTint,
    )
}

internal fun resolveMacAquaRadioColors(
    colorScheme: ColorScheme,
    specularHighlight: Color,
    policy: MacAquaAccessibilityPolicy,
): MacAquaRadioColors {
    val allowSpecular = policy.allowGelSpecular
    val chromeFloor = policy.chromeFloor
    val selectedGel = resolveMacAquaGelStyle(
        containerColor = colorScheme.primary,
        primary = colorScheme.primary,
        scrim = colorScheme.scrim,
        specularHighlight = specularHighlight,
        foreground = colorScheme.onPrimary,
        alternateForeground = colorScheme.onSurface,
        minContrastRatio = chromeFloor,
        cornerRadius = 10.dp,
        allowSpecular = allowSpecular,
    )
    val opaqueUnselected = colorScheme.surfaceContainerHighest.copy(alpha = 1f)
    val unselectedFill = if (allowSpecular) {
        colorScheme.surfaceContainerHighest.copy(alpha = 0.75f)
    } else {
        opaqueUnselected
    }
    val unselectedBorder = ColorContrast.ensureMinContrastAgainstBoth(
        fg = colorScheme.outlineVariant,
        bg1 = opaqueUnselected,
        bg2 = colorScheme.surface,
        minRatio = chromeFloor,
    )
    val dotColor = selectedGel.contentColor ?: ColorContrast.bestOnColor(
        container = selectedGel.specularPeakSurface,
        preferred = colorScheme.onPrimary,
        alternate = colorScheme.onSurface,
        minRatio = chromeFloor,
    )
    return MacAquaRadioColors(
        selectedGel = selectedGel,
        unselectedFill = unselectedFill,
        unselectedBorder = unselectedBorder,
        dotColor = dotColor,
    )
}

internal fun resolveMacAquaSliderOrbColors(
    colorScheme: ColorScheme,
    specularHighlight: Color,
    policy: MacAquaAccessibilityPolicy,
): MacAquaSliderOrbColors {
    val allowSpecular = policy.allowGelSpecular
    val chromeFloor = policy.chromeFloor
    val orbGel = resolveMacAquaGelStyle(
        containerColor = colorScheme.primaryContainer,
        primary = colorScheme.primary,
        scrim = colorScheme.scrim,
        specularHighlight = specularHighlight,
        foreground = colorScheme.primary,
        alternateForeground = colorScheme.onPrimaryContainer,
        minContrastRatio = chromeFloor,
        cornerRadius = 10.dp,
        allowSpecular = allowSpecular,
    )
    val orbPeak = if (allowSpecular) orbGel.specularPeakSurface else orbGel.base.copy(alpha = 1f)
    val border = ColorContrast.ensureMinContrastAgainstBoth(
        fg = colorScheme.primary,
        bg1 = orbGel.base.copy(alpha = 1f),
        bg2 = orbPeak,
        minRatio = chromeFloor,
    )
    return MacAquaSliderOrbColors(
        orbGel = orbGel,
        border = border,
    )
}

internal data class ArtDecoCheckboxColors(
    val boxFill: Color,
    val border: Color,
    val checkTint: Color,
)

internal data class ArtDecoRadioColors(
    val border: Color,
    val innerFill: Color,
)

/**
 * Resolves the diamond stroke color for Art Deco checkbox and radio indicators.
 * Uses [ResolvedLook.controlTrackOn] when checked/selected and [ResolvedLook.controlBorder] when inactive.
 */
internal fun artDecoDiamondBorderColor(
    active: Boolean,
    resolved: ResolvedLook,
): Color = if (active) resolved.controlTrackOn else resolved.controlBorder

internal fun resolveArtDecoCheckboxColors(
    resolved: ResolvedLook,
    checked: Boolean,
): ArtDecoCheckboxColors = ArtDecoCheckboxColors(
    boxFill = if (checked) resolved.controlTrackOn else Color.Transparent,
    border = artDecoDiamondBorderColor(active = checked, resolved = resolved),
    checkTint = resolved.controlThumbOn,
)

internal fun resolveArtDecoRadioColors(
    resolved: ResolvedLook,
    selected: Boolean,
): ArtDecoRadioColors = ArtDecoRadioColors(
    border = artDecoDiamondBorderColor(active = selected, resolved = resolved),
    innerFill = resolved.controlTrackOn,
)

/**
 * Skin-native visual indicator for [ThemedCheckboxRow].
 */
@Composable
fun SkinCheckboxIndicator(
    checked: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    hovered: Boolean = false,
    pressed: Boolean = false,
    dragged: Boolean = false,
) {
    val resolved = LocalLinkpointLook.current
    val stateTokens = rememberThemedControlStateTokens()
    SkinCheckboxIndicatorContent(
        checked = checked,
        enabled = enabled,
        modifier = modifier.themedInteractiveStateOverlay(
            tokens = stateTokens,
            shape = resolved.checkboxShape,
            enabled = enabled,
            hovered = hovered,
            pressed = pressed,
            dragged = dragged,
            borderWidth = resolved.controlBorderWidth,
        ),
        stateTokens = stateTokens,
    )
}

@Composable
private fun SkinCheckboxIndicatorContent(
    checked: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    stateTokens: ThemedControlStateTokens,
) {
    val resolved = LocalLinkpointLook.current
    val profile = resolved.controlProfile
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val disabledAlpha = if (enabled) 1f else stateTokens.disabledAlpha

    when (profile.checkboxStyle) {
        CheckboxControlStyle.TERMINAL_BOX -> {
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(resolved.checkboxShape)
                    .background(if (checked) cs.primary else cs.background)
                    .border(resolved.controlBorderWidth, cs.primary, resolved.checkboxShape)
                    .testTag("skin_checkbox_terminal"),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    val fg = ColorContrast.bestOnColor(cs.primary, cs.onPrimary, cs.background, ColorContrast.WCAG_AA_TEXT)
                    Icon(LinkpointIcons.Status.Confirm, contentDescription = null, tint = fg, modifier = Modifier.size(14.dp))
                }
            }
        }

        CheckboxControlStyle.METRO_SQUARE -> {
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .background(if (checked) cs.primary else Color.Transparent, RectangleShape)
                    .border(2.dp, if (checked) cs.primary else cs.onSurface, RectangleShape)
                    .testTag("skin_checkbox_metro"),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(LinkpointIcons.Status.Confirm, contentDescription = null, tint = cs.onPrimary, modifier = Modifier.size(14.dp))
                }
            }
        }

        CheckboxControlStyle.LCARS_PILL -> {
            val boxShape = resolved.checkboxShape
            val lcarsCheckboxColors = resolveLcarsCheckboxColors(cs, checked, highContrast = resolved.highContrast)
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = 24.dp, height = 18.dp)
                    .clip(boxShape)
                    .background(lcarsCheckboxColors.boxFill)
                    .border(resolved.controlBorderWidth, cs.primary, boxShape)
                    .testTag("skin_checkbox_lcars"),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(
                        LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        tint = lcarsCheckboxColors.checkTint,
                        modifier = Modifier.size(12.dp),
                    )
                }
            }
        }

        CheckboxControlStyle.STARGATE_CHAMFER -> {
            val shape = ChamferedCornerShape(4.dp)
            val stargateCheckboxColors = resolveStargateCheckboxColors(cs, stateTokens, checked)
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(shape)
                    .background(stargateCheckboxColors.boxFill)
                    .border(1.25.dp, stargateCheckboxColors.border, shape)
                    .testTag("skin_checkbox_stargate"),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(
                        LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        tint = stargateCheckboxColors.checkTint,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }

        CheckboxControlStyle.WIN95_INSET -> {
            val retroBevel = resolveWin95NativeBevel(resolved)
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(18.dp)
                    .bevel3DFrame(raised = false, thickness = retroBevel.thickness)
                    .background(cs.surface)
                    .testTag("skin_checkbox_win95"),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(LinkpointIcons.Status.Confirm, contentDescription = null, tint = cs.onSurface, modifier = Modifier.size(13.dp))
                }
            }
        }

        CheckboxControlStyle.WINAMP_LED -> {
            val retroBevel = resolveWinampNativeBevel(resolved)
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(18.dp)
                    .bevel3DFrame(
                        raised = false,
                        thickness = retroBevel.thickness,
                        doubleBevel = retroBevel.doubleBevel,
                    )
                    .background(cs.background)
                    .testTag("skin_checkbox_winamp"),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .background(cs.primary),
                    )
                }
            }
        }

        CheckboxControlStyle.AQUA_GEL -> {
            val aquaColors = resolveMacAquaCheckboxColors(
                colorScheme = cs,
                specularHighlight = lp.specularHighlight,
                policy = MacAquaAccessibilityPolicy.from(resolved, glassEnabled = glassEnabled),
            )
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(21.dp)
                    .then(
                        if (checked) {
                            Modifier.macAquaGel(
                                base = aquaColors.checkedGel.base,
                                highlight = aquaColors.checkedGel.highlight,
                                cornerRadius = aquaColors.checkedGel.cornerRadius,
                            )
                        } else {
                            Modifier
                                .clip(resolved.checkboxShape)
                                .background(aquaColors.uncheckedFill)
                                .border(1.dp, aquaColors.uncheckedBorder, resolved.checkboxShape)
                        },
                    )
                    .testTag("skin_checkbox_glass"),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(
                        LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        tint = aquaColors.checkTint,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }

        CheckboxControlStyle.FROSTED_GLASS -> {
            val boxShape = resolved.checkboxShape
            val inFrostedHost = LocalFrostedBackdropHost.current
            val colors = resolveFrostedNativeCheckboxColors(
                look = resolved,
                colorScheme = cs,
                highlight = lp.specularHighlight,
                themeIsLight = lp.isLight,
                checked = checked,
                glassEnabled = glassEnabled,
                inFrostedHost = inFrostedHost,
            )
            val boxModifier = if (colors.useLiquidGlassSurface) {
                Modifier
                    .clip(boxShape)
                    .liquidGlassSurface(
                        tint = colors.boxTint,
                        accent = cs.primary,
                        highlight = lp.specularHighlight,
                        cornerRadius = 6.dp,
                        isLight = colors.boxIsLight,
                        refractionStrength = FROSTED_NATIVE_CONTROL_REFRACTION,
                        glassEnabled = true,
                        borderColor = colors.borderColor,
                        overlayColor = colors.overlayColor,
                        overlayOpacity = colors.overlayOpacity,
                        overlayBlendMode = colors.overlayBlendMode,
                    )
            } else {
                Modifier
                    .clip(boxShape)
                    .background(colors.boxTint)
                    .border(1.5.dp, colors.borderColor, boxShape)
            }
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(22.dp)
                    .then(boxModifier)
                    .testTag(if (glassEnabled) "skin_checkbox_frosted_glass" else "skin_checkbox_frosted_glass_solid"),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(LinkpointIcons.Status.Confirm, contentDescription = null, tint = colors.checkTint, modifier = Modifier.size(14.dp))
                }
            }
        }

        CheckboxControlStyle.AERO_GLOSS -> {
            val checkboxShape = resolved.checkboxShape
            val colors = resolveFrutigerAeroCheckboxColors(resolved, cs, lp.specularHighlight, checked, glassEnabled)
            val cornerRadius = resolveFrutigerAeroControlCornerRadius(checkboxShape, 21.dp, 21.dp, 6.dp)
            val boxModifier = if (colors.useGloss) {
                Modifier.clip(checkboxShape).frutigerAeroGloss(tint = colors.boxTint, cornerRadius = cornerRadius)
            } else {
                Modifier.clip(checkboxShape).background(colors.boxTint).border(resolved.controlBorderWidth, colors.boxBorder, checkboxShape)
            }
            Box(
                modifier = modifier.alpha(disabledAlpha).size(21.dp).then(boxModifier).testTag("skin_checkbox_aero"),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(LinkpointIcons.Status.Confirm, contentDescription = null, tint = colors.checkTint, modifier = Modifier.size(14.dp))
                }
            }
        }

        CheckboxControlStyle.ART_DECO_DIAMOND -> {
            // Art Deco geometric rotated diamond checkbox with upright non-color check mark
            val colors = resolveArtDecoCheckboxColors(resolved, checked)
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .testTag("skin_checkbox_artdeco"),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .rotate(45f)
                        .background(colors.boxFill)
                        .border(1.5.dp, colors.border),
                )
                if (checked) {
                    Icon(
                        LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        tint = colors.checkTint,
                        modifier = Modifier
                            .size(12.dp)
                            .testTag("skin_checkbox_artdeco_check"),
                    )
                }
            }
        }

        CheckboxControlStyle.XMB_GLOW -> {
            val colors = resolveXmbCheckboxColors(resolved, checked)
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(resolved.checkboxShape)
                    .background(colors.boxFill)
                    .border(1.5.dp, colors.border, resolved.checkboxShape)
                    .testTag("skin_checkbox_xmb"),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(
                        LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        tint = colors.checkTint,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }

        CheckboxControlStyle.SWISS_HAIRLINE -> {
            // International Typographic Style crisp 0dp square with 1dp hairline border
            val borderColor = if (checked) resolved.controlTrackOn else resolved.controlBorder
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .background(if (checked) resolved.controlTrackOn else Color.Transparent, RectangleShape)
                    .border(1.dp, borderColor, RectangleShape)
                    .testTag("skin_checkbox_swiss"),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(
                        LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        tint = resolved.controlThumbOn,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }

        CheckboxControlStyle.BRUTALIST_BLOCK -> {
            // Raw brutalist 0dp block with sharp 1dp border
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .background(if (checked) resolved.controlTrackOn else Color.Transparent, RectangleShape)
                    .border(resolveBrutalistControlBorderWidth(resolved), resolved.controlBorder, RectangleShape)
                    .testTag("skin_checkbox_brutalist"),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(
                        LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        tint = resolved.controlThumbOn,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }

        CheckboxControlStyle.SKEUOMORPH_WELL -> {
            // Tactile rounded inset well with top-lit recessed shadow and bottom catchlight
            val wellShape = resolved.checkboxShape
            val wellBaseFill = if (checked) resolved.controlTrackOn else cs.surfaceContainerLowest
            val recessedLighting = resolveSkeuomorphRecessedLighting(
                isLight = lp.isLight,
                scrim = cs.scrim,
                surfaceContainerLowest = cs.surfaceContainerLowest,
                specularHighlight = lp.specularHighlight,
            )
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(wellShape)
                    .background(wellBaseFill)
                    .background(skeuomorphRecessedWellBrush(recessedLighting))
                    .border(1.5.dp, if (checked) resolved.controlTrackOn else resolved.controlBorder, wellShape)
                    .testTag("skin_checkbox_skeuomorph"),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(
                        LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        tint = resolved.controlThumbOn,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }

        CheckboxControlStyle.CYBERPUNK_HUD -> {
            // Chamfered HUD frame with high-contrast telemetry border
            val hudShape = resolved.checkboxShape
            val checkboxColors = resolveCyberpunkCheckboxColors(resolved, cs, checked)
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(hudShape)
                    .background(checkboxColors.boxFill)
                    .border(checkboxColors.borderWidth, checkboxColors.border, hudShape)
                    .testTag("skin_checkbox_cyberpunk"),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(
                        LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        tint = checkboxColors.checkTint,
                        modifier = Modifier.size(13.dp),
                    )
                }
            }
        }

        CheckboxControlStyle.EDITORIAL_RULE -> {
            val boxShape = resolved.checkboxShape
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(boxShape)
                    .background(if (checked) resolved.controlTrackOn else Color.Transparent)
                    .border(resolveEditorialControlBorderWidth(resolved), if (checked) resolved.controlTrackOn else resolved.controlBorder, boxShape)
                    .testTag("skin_checkbox_editorial"),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(LinkpointIcons.Status.Confirm, contentDescription = null, tint = resolved.controlThumbOn, modifier = Modifier.size(14.dp))
                }
            }
        }

        CheckboxControlStyle.ORBITAL_BEACON -> {
            val boxShape = resolved.checkboxShape
            val colors = resolveOrbitalCheckboxColors(
                resolved = resolved,
                colorScheme = cs,
                checked = checked,
            )
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(boxShape)
                    .background(colors.boxFill)
                    .border(resolved.controlBorderWidth, colors.border, boxShape)
                    .testTag("skin_checkbox_orbital"),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(LinkpointIcons.Status.Confirm, contentDescription = null, tint = colors.checkTint, modifier = Modifier.size(14.dp))
                }
            }
        }

        CheckboxControlStyle.COMPACT_ROUNDED -> {
            val boxShape = resolved.checkboxShape
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(18.dp)
                    .clip(boxShape)
                    .background(if (checked) resolved.controlTrackOn else Color.Transparent)
                    .border(resolved.controlBorderWidth.coerceAtLeast(1.25.dp), if (checked) resolved.controlTrackOn else resolved.controlBorder, boxShape)
                    .testTag("skin_checkbox_compact"),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(LinkpointIcons.Status.Confirm, contentDescription = null, tint = resolved.controlThumbOn, modifier = Modifier.size(12.dp))
                }
            }
        }

        CheckboxControlStyle.M3_EXPRESSIVE_BOX -> {
            val boxShape = resolved.checkboxShape
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(22.dp)
                    .clip(boxShape)
                    .background(if (checked) resolved.controlTrackOn else Color.Transparent)
                    .border(2.dp, if (checked) resolved.controlTrackOn else resolved.controlBorder, boxShape)
                    .testTag("skin_checkbox_m3_expressive"),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(LinkpointIcons.Status.Confirm, contentDescription = null, tint = resolved.controlThumbOn, modifier = Modifier.size(15.dp))
                }
            }
        }

        CheckboxControlStyle.DOCK_ROUNDED -> {
            val boxShape = resolved.checkboxShape
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(boxShape)
                    .background(if (checked) resolved.controlTrackOn else Color.Transparent)
                    .border(1.5.dp, if (checked) resolved.controlTrackOn else resolved.controlBorder, boxShape)
                    .testTag("skin_checkbox_polished"),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    Icon(LinkpointIcons.Status.Confirm, contentDescription = null, tint = resolved.controlThumbOn, modifier = Modifier.size(14.dp))
                }
            }
        }
    }
}

/**
 * Skin-native visual indicator for [ThemedRadioRow].
 */
@Composable
fun SkinRadioIndicator(
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    hovered: Boolean = false,
    pressed: Boolean = false,
    dragged: Boolean = false,
) {
    val resolved = LocalLinkpointLook.current
    val stateTokens = rememberThemedControlStateTokens()
    SkinRadioIndicatorContent(
        selected = selected,
        enabled = enabled,
        modifier = modifier.themedInteractiveStateOverlay(
            tokens = stateTokens,
            shape = resolved.radioShape,
            enabled = enabled,
            hovered = hovered,
            pressed = pressed,
            dragged = dragged,
            borderWidth = resolved.controlBorderWidth,
        ),
        stateTokens = stateTokens,
    )
}

@Composable
private fun SkinRadioIndicatorContent(
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier,
    stateTokens: ThemedControlStateTokens,
) {
    val resolved = LocalLinkpointLook.current
    val profile = resolved.controlProfile
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val disabledAlpha = if (enabled) 1f else stateTokens.disabledAlpha

    when (profile.radioStyle) {
        RadioControlStyle.TERMINAL_RING -> {
            val outerShape = resolved.radioShape
            val innerShape = resolved.controlThumbShape
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(outerShape)
                    .border(
                        resolved.controlBorderWidth,
                        if (selected) cs.primary else stateTokens.radioUnselectedAccentBorderColor,
                        outerShape,
                    )
                    .testTag("skin_radio_terminal"),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(Modifier.size(10.dp).clip(innerShape).background(cs.primary))
                }
            }
        }

        RadioControlStyle.METRO_RING -> {
            val outerShape = resolved.radioShape
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(outerShape)
                    .border(resolved.controlBorderWidth, if (selected) cs.primary else cs.onSurface, outerShape)
                    .testTag("skin_radio_metro"),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(Modifier.size(10.dp).clip(resolved.controlThumbShape).background(cs.primary))
                }
            }
        }

        RadioControlStyle.LCARS_PILL -> {
            val pillShape = resolved.radioShape
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = 24.dp, height = 14.dp)
                    .clip(pillShape)
                    .background(if (selected) cs.primary else cs.surfaceContainerHigh)
                    .border(resolved.controlBorderWidth, cs.primary, pillShape)
                    .testTag("skin_radio_lcars"),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    val indicatorFg = ColorContrast.bestOnColor(cs.primary, cs.onPrimary, cs.onSurface, resolved.textFloor)
                    Box(
                        modifier = Modifier
                            .size(width = 10.dp, height = 6.dp)
                            .clip(resolved.controlThumbShape)
                            .background(indicatorFg)
                            .testTag("skin_radio_lcars_indicator"),
                    )
                }
            }
        }

        RadioControlStyle.STARGATE_CHAMFER -> {
            val shape = ChamferedCornerShape(5.dp)
            val stargateRadioColors = resolveStargateRadioColors(cs, stateTokens, selected)
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(shape)
                    .border(1.5.dp, stargateRadioColors.ringBorder, shape)
                    .testTag("skin_radio_stargate"),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(Modifier.size(9.dp).clip(ChamferedCornerShape(2.dp)).background(stargateRadioColors.dotFill))
                }
            }
        }

        RadioControlStyle.WIN95_INSET -> {
            val bevelThickness = resolveWin95NativeBevel(resolved).thickness
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(18.dp)
                    .clip(CircleShape)
                    .background(cs.surface)
                    .circularSunkenBevel(thickness = bevelThickness)
                    .testTag("skin_radio_win95"),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(cs.onSurface))
                }
            }
        }

        RadioControlStyle.WINAMP_LED -> {
            val retroBevel = resolveWinampNativeBevel(resolved)
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(18.dp)
                    .bevel3DFrame(
                        raised = false,
                        thickness = retroBevel.thickness,
                        doubleBevel = retroBevel.doubleBevel,
                    )
                    .background(cs.background)
                    .testTag("skin_radio_winamp"),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(resolved.controlThumbShape)
                            .background(cs.primary),
                    )
                }
            }
        }

        RadioControlStyle.AQUA_GEL -> {
            val aquaColors = resolveMacAquaRadioColors(
                colorScheme = cs,
                specularHighlight = lp.specularHighlight,
                policy = MacAquaAccessibilityPolicy.from(resolved, glassEnabled = glassEnabled),
            )
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .then(
                        if (selected) {
                            Modifier.macAquaGel(
                                base = aquaColors.selectedGel.base,
                                highlight = aquaColors.selectedGel.highlight,
                                cornerRadius = aquaColors.selectedGel.cornerRadius,
                            )
                        } else {
                            Modifier
                                .clip(CircleShape)
                                .background(aquaColors.unselectedFill)
                                .border(1.dp, aquaColors.unselectedBorder, CircleShape)
                        },
                    )
                    .testTag("skin_radio_glass"),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(aquaColors.dotColor))
                }
            }
        }

        RadioControlStyle.FROSTED_GLASS -> {
            val inFrostedHost = LocalFrostedBackdropHost.current
            val colors = resolveFrostedNativeRadioColors(
                look = resolved,
                colorScheme = cs,
                highlight = lp.specularHighlight,
                themeIsLight = lp.isLight,
                selected = selected,
                glassEnabled = glassEnabled,
                inFrostedHost = inFrostedHost,
            )
            val ringModifier = if (colors.useLiquidGlassSurface) {
                Modifier
                    .clip(CircleShape)
                    .liquidGlassSurface(
                        tint = colors.ringTint,
                        accent = cs.primary,
                        highlight = lp.specularHighlight,
                        cornerRadius = 10.dp,
                        isLight = colors.ringIsLight,
                        refractionStrength = FROSTED_NATIVE_CONTROL_REFRACTION,
                        glassEnabled = true,
                        borderColor = colors.ringBorder,
                        overlayColor = colors.overlayColor,
                        overlayOpacity = colors.overlayOpacity,
                        overlayBlendMode = colors.overlayBlendMode,
                    )
            } else {
                Modifier
                    .clip(CircleShape)
                    .background(colors.ringTint)
                    .border(2.dp, colors.ringBorder, CircleShape)
            }
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .then(ringModifier)
                    .testTag(if (glassEnabled) "skin_radio_frosted_glass" else "skin_radio_frosted_glass_solid"),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(colors.dotColor))
                }
            }
        }

        RadioControlStyle.AERO_GLOSS -> {
            val radioShape = resolved.radioShape
            val colors = resolveFrutigerAeroRadioColors(resolved, cs, lp.specularHighlight, selected, glassEnabled)
            val cornerRadius = resolveFrutigerAeroControlCornerRadius(radioShape, 20.dp, 20.dp, 10.dp)
            val ringModifier = if (colors.useGloss) {
                Modifier.clip(radioShape).frutigerAeroGloss(tint = colors.ringTint, cornerRadius = cornerRadius)
            } else {
                Modifier.clip(radioShape).background(colors.ringTint).border(resolved.controlBorderWidth, colors.ringBorder, radioShape)
            }
            Box(
                modifier = modifier.alpha(disabledAlpha).size(20.dp).then(ringModifier).testTag("skin_radio_aero"),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(Modifier.size(7.dp).clip(radioShape).background(colors.dotColor))
                }
            }
        }

        RadioControlStyle.ART_DECO_DIAMOND -> {
            val colors = resolveArtDecoRadioColors(resolved, selected)
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .testTag("skin_radio_artdeco"),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .size(14.dp)
                        .rotate(45f)
                        .border(1.5.dp, colors.border),
                )
                if (selected) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .rotate(45f)
                            .background(colors.innerFill),
                    )
                }
            }
        }

        RadioControlStyle.XMB_RING -> {
            val colors = resolveXmbRadioColors(resolved, selected)
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(CircleShape)
                    .border(1.5.dp, colors.ringBorder, CircleShape)
                    .testTag("skin_radio_xmb"),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(colors.dotFill))
                }
            }
        }

        RadioControlStyle.SWISS_SQUARE -> {
            // International Typographic Style 0dp square frame with crisp square inner pip
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .border(1.dp, resolved.controlBorder, RectangleShape)
                    .testTag("skin_radio_swiss"),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .background(resolved.controlTrackOn, RectangleShape),
                    )
                }
            }
        }

        RadioControlStyle.BRUTALIST_SQUARE -> {
            // Raw brutalist 0dp sharp 1dp-bordered square frame with solid inner block
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .border(resolveBrutalistControlBorderWidth(resolved), resolved.controlBorder, RectangleShape)
                    .testTag("skin_radio_brutalist"),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .background(resolved.controlTrackOn, RectangleShape),
                    )
                }
            }
        }

        RadioControlStyle.SKEUOMORPH_WELL -> {
            // Tactile recessed circular well with directional inset bevel and raised glossy inner pip
            val recessedLighting = resolveSkeuomorphRecessedLighting(
                isLight = lp.isLight,
                scrim = cs.scrim,
                surfaceContainerLowest = cs.surfaceContainerLowest,
                specularHighlight = lp.specularHighlight,
            )
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(CircleShape)
                    .background(cs.surfaceContainerLowest)
                    .background(skeuomorphRecessedWellBrush(recessedLighting))
                    .circularSunkenBevel(thickness = 1.5.dp)
                    .border(
                        1.dp,
                        resolveSkeuomorphRadioRingBorderColor(
                            look = resolved,
                            selected = selected,
                            containerColor = cs.surfaceContainerLowest,
                        ),
                        CircleShape,
                    )
                    .testTag("skin_radio_skeuomorph"),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    val pipBrush = Brush.verticalGradient(
                        listOf(
                            ColorContrast.blend(resolved.controlTrackOn, resolved.controlThumbOn, 0.25f),
                            resolved.controlTrackOn,
                        ),
                    )
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(pipBrush),
                    )
                }
            }
        }

        RadioControlStyle.CYBERPUNK_HUD -> {
            // Chamfered HUD radio frame with matching chamfered inner pip
            val hudShape = resolved.radioShape
            val radioColors = resolveCyberpunkRadioColors(resolved, cs, selected)
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(hudShape)
                    .background(radioColors.ringFill)
                    .border(radioColors.borderWidth, radioColors.border, hudShape)
                    .testTag("skin_radio_cyberpunk"),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(resolved.controlThumbShape)
                            .background(radioColors.pipFill),
                    )
                }
            }
        }

        RadioControlStyle.EDITORIAL_SQUARE -> {
            val ringShape = resolved.radioShape
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(ringShape)
                    .border(
                        width = resolveEditorialRadioBorderWidth(resolved, selected = selected),
                        color = if (selected) resolved.controlTrackOn else resolved.controlBorder,
                        shape = ringShape,
                    )
                    .testTag("skin_radio_editorial"),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(resolved.controlThumbShape)
                            .background(resolved.controlTrackOn),
                    )
                }
            }
        }

        RadioControlStyle.ORBITAL_BEACON -> {
            val ringShape = resolved.radioShape
            val colors = resolveOrbitalRadioColors(
                resolved = resolved,
                activeSurface = resolved.cardContrastSurface,
                selected = selected,
                surfaceEnvelope = if (glassEnabled) resolved.frostedCardEnvelope else emptyList(),
            )
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(ringShape)
                    .background(colors.ringFill)
                    .border(
                        width = if (selected) resolved.controlBorderWidth.coerceAtLeast(2.dp) else resolved.controlBorderWidth,
                        color = colors.ringBorder,
                        shape = ringShape,
                    )
                    .testTag("skin_radio_orbital"),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(resolved.controlThumbShape)
                            .background(colors.dotFill),
                    )
                }
            }
        }

        RadioControlStyle.COMPACT_RING -> {
            val ringShape = resolved.radioShape
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(18.dp)
                    .clip(ringShape)
                    .border(resolved.controlBorderWidth.coerceAtLeast(if (selected) 1.75.dp else 1.25.dp), if (selected) resolved.controlTrackOn else resolved.controlBorder, ringShape)
                    .testTag("skin_radio_compact"),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(resolved.controlThumbShape)
                            .background(resolved.controlTrackOn),
                    )
                }
            }
        }

        RadioControlStyle.M3_EXPRESSIVE_RING -> {
            val ringShape = resolved.radioShape
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(22.dp)
                    .clip(ringShape)
                    .border(
                        width = 2.dp,
                        color = if (selected) resolved.controlTrackOn else resolved.controlBorder,
                        shape = ringShape,
                    )
                    .testTag("skin_radio_m3_expressive"),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(
                        modifier = Modifier
                            .size(11.dp)
                            .clip(resolved.controlThumbShape)
                            .background(resolved.controlTrackOn),
                    )
                }
            }
        }

        RadioControlStyle.DOCK_RING -> {
            val ringShape = resolved.radioShape
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(ringShape)
                    .border(
                        width = if (selected) 2.dp else 1.5.dp,
                        color = if (selected) resolved.controlTrackOn else resolved.controlBorder,
                        shape = ringShape,
                    )
                    .testTag("skin_radio_polished"),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(resolved.controlThumbShape)
                            .background(resolved.controlTrackOn),
                    )
                }
            }
        }
    }
}

/**
 * Skin-native styled Material 3 [Slider] keeping identical touch drag, steps, haptics, and
 * TalkBack range semantics while rendering theme-authentic tracks and fader handles across all 17 skins.
 */
internal fun resolveSkinSliderAlpha(
    enabled: Boolean,
    highContrast: Boolean = false,
): Float = if (enabled) {
    1f
} else if (highContrast) {
    ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA
} else {
    ThemedControlStateTokens.DISABLED_ALPHA
}

internal fun resolveChamferedSliderInactiveStrokeColor(
    controlBorder: Color,
    trackFill: Color,
): Color = ColorContrast.ensureMinContrast(
    controlBorder,
    trackFill,
    ColorContrast.WCAG_AA_CHROME,
)

// Material 3 Slider expands horizontal semantics bounds by 10.dp on each side;
// inset the Slider horizontally so its thumb, track, and semantics bounds stay inside parent bounds.
private val SKIN_SLIDER_HORIZONTAL_INSET = 10.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkinSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
) {
    val resolved = LocalLinkpointLook.current
    val profile = resolved.controlProfile
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val stateTokens = rememberThemedControlStateTokens()
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val isDragged by interactionSource.collectIsDraggedAsState()
    val chamferPath = remember { Path() }
    val bevelTopLeftPath = remember { Path() }
    val bevelBottomRightPath = remember { Path() }

    val sliderRipple = remember { ripple() }
    CompositionLocalProvider(LocalIndication provides sliderRipple) {
        // ui-audio-primitive: SkinSlider wraps Material3 Slider for audio-aware ThemedSlider callers
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            onValueChangeFinished = onValueChangeFinished,
            enabled = enabled,
            interactionSource = interactionSource,
            modifier = modifier
                .defaultMinSize(minHeight = 48.dp)
                .padding(horizontal = SKIN_SLIDER_HORIZONTAL_INSET)
                .hoverable(interactionSource = interactionSource, enabled = enabled)
                .themedPointerHoverIcon(enabled = enabled, icon = PointerIcon.Hand),
            thumb = {
                Box(
                    modifier = Modifier
                        .themedEnabledState(enabled, stateTokens.disabledAlpha)
                        .themedInteractiveStateOverlay(
                            tokens = stateTokens,
                            shape = resolved.controlThumbShape,
                            enabled = enabled,
                            hovered = isHovered,
                            pressed = isPressed,
                            dragged = isDragged,
                            borderWidth = resolved.controlBorderWidth,
                        ),
                ) {
                    when (profile.sliderThumbStyle) {
                        SliderThumbStyle.TERMINAL_BLOCK -> {
                            val shape = resolved.controlThumbShape
                            Box(
                                modifier = Modifier
                                    .size(width = 12.dp, height = 20.dp)
                                    .linkpointFocusRing(interactionSource = interactionSource, shape = shape)
                                    .background(cs.primary, shape)
                                    .border(1.dp, cs.onPrimary.copy(alpha = 0.7f), shape)
                                    .testTag("skin_slider_thumb_terminal"),
                            )
                        }

                        SliderThumbStyle.METRO_BAR -> {
                            Box(
                                modifier = Modifier
                                    .size(width = 10.dp, height = 22.dp)
                                    .linkpointFocusRing(interactionSource = interactionSource, shape = RectangleShape)
                                    .background(cs.onSurface, RectangleShape),
                            )
                        }

                        SliderThumbStyle.LCARS_PILL -> {
                            val shape = resolved.controlThumbShape
                            Box(
                                modifier = Modifier
                                    .size(width = 16.dp, height = 20.dp)
                                    .linkpointFocusRing(interactionSource = interactionSource, shape = shape)
                                    .clip(shape)
                                    .background(cs.primary)
                                    .border(resolved.controlBorderWidth, cs.background, shape)
                                    .testTag("skin_slider_thumb_lcars"),
                            )
                        }

                        SliderThumbStyle.STARGATE_CHAMFER -> {
                            val shape = ChamferedCornerShape(3.dp)
                            val stargateThumbColors = resolveStargateSliderThumbColors(cs)
                            Box(
                                modifier = Modifier
                                    .size(width = 14.dp, height = 20.dp)
                                    .linkpointFocusRing(interactionSource = interactionSource, shape = shape)
                                    .clip(shape)
                                    .background(stargateThumbColors.fill)
                                    .border(1.dp, stargateThumbColors.border, shape)
                                    .testTag("skin_slider_thumb_stargate"),
                            )
                        }

                        SliderThumbStyle.WINAMP_FADER -> {
                            val retroBevel = resolveWinampNativeBevel(resolved)
                            // Beveled horizontal EQ fader knob with center grip line
                            Box(
                                modifier = Modifier
                                    .size(width = 14.dp, height = 22.dp)
                                    .linkpointFocusRing(interactionSource = interactionSource, shape = RectangleShape)
                                    .bevel3DFrame(
                                        raised = true,
                                        thickness = retroBevel.thickness,
                                        doubleBevel = retroBevel.doubleBevel,
                                    )
                                    .background(cs.surfaceContainerHighest),
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    modifier = Modifier
                                        .width(2.dp)
                                        .height(10.dp)
                                        .background(cs.primary),
                                )
                            }
                        }

                        SliderThumbStyle.WIN95_BEVEL -> {
                            val retroBevel = resolveWin95NativeBevel(resolved)
                            Box(
                                modifier = Modifier
                                    .size(width = 12.dp, height = 22.dp)
                                    .linkpointFocusRing(interactionSource = interactionSource, shape = RectangleShape)
                                    .bevel3DFrame(raised = true, thickness = retroBevel.thickness)
                                    .background(cs.surfaceContainer),
                            )
                        }

                        SliderThumbStyle.AQUA_ORB -> {
                            val orbColors = resolveMacAquaSliderOrbColors(
                                colorScheme = cs,
                                specularHighlight = lp.specularHighlight,
                                policy = MacAquaAccessibilityPolicy.from(resolved, glassEnabled = glassEnabled),
                            )
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .linkpointFocusRing(interactionSource = interactionSource, shape = CircleShape)
                                    .clip(CircleShape)
                                    .macAquaGel(
                                        base = orbColors.orbGel.base,
                                        highlight = orbColors.orbGel.highlight,
                                        cornerRadius = orbColors.orbGel.cornerRadius,
                                    )
                                    .border(1.dp, orbColors.border, CircleShape)
                                    .testTag("skin_slider_thumb_aqua"),
                            )
                        }

                        SliderThumbStyle.FROSTED_GLASS -> {
                            val inFrostedHost = LocalFrostedBackdropHost.current
                            val colors = resolveFrostedNativeSliderThumbColors(
                                look = resolved,
                                colorScheme = cs,
                                highlight = lp.specularHighlight,
                                themeIsLight = lp.isLight,
                                glassEnabled = glassEnabled,
                                inFrostedHost = inFrostedHost,
                            )
                            val thumbSurfaceModifier = if (colors.useLiquidGlassSurface) {
                                Modifier
                                    .clip(CircleShape)
                                    .liquidGlassSurface(
                                        tint = colors.thumbTint,
                                        accent = cs.primary,
                                        highlight = lp.specularHighlight,
                                        cornerRadius = 11.dp,
                                        isLight = colors.thumbIsLight,
                                        refractionStrength = FROSTED_NATIVE_CONTROL_REFRACTION,
                                        glassEnabled = true,
                                        borderColor = colors.thumbBorder,
                                        overlayColor = colors.overlayColor,
                                        overlayOpacity = colors.overlayOpacity,
                                        overlayBlendMode = colors.overlayBlendMode,
                                    )
                            } else {
                                Modifier
                                    .clip(resolved.controlThumbShape)
                                    .background(colors.thumbTint)
                                    .border(1.5.dp, colors.thumbBorder, resolved.controlThumbShape)
                            }
                            Box(
                                modifier = Modifier
                                    .size(22.dp)
                                    .linkpointFocusRing(interactionSource = interactionSource, shape = resolved.controlThumbShape)
                                    .then(thumbSurfaceModifier)
                                    .testTag(if (glassEnabled) "skin_slider_thumb_frosted_glass" else "skin_slider_thumb_frosted_glass_solid"),
                            )
                        }

                        SliderThumbStyle.XMB_ORB -> {
                            val colors = resolveXmbSliderOrbColors(resolved)
                            Box(
                                modifier = Modifier
                                    .size(16.dp)
                                    .linkpointFocusRing(interactionSource = interactionSource, shape = resolved.controlThumbShape)
                                    .clip(resolved.controlThumbShape)
                                    .background(colors.fill)
                                    .border(1.5.dp, colors.border, resolved.controlThumbShape),
                            )
                        }

                        SliderThumbStyle.ART_DECO_DIAMOND -> {
                            Box(
                                modifier = Modifier
                                    .size(16.dp)
                                    .rotate(45f)
                                    .linkpointFocusRing(interactionSource = interactionSource, shape = RectangleShape)
                                    .background(resolved.controlTrackOn)
                                    .border(1.5.dp, resolved.controlThumbOn),
                            )
                        }

                        SliderThumbStyle.EDITORIAL_MARKER -> {
                            val shape = resolved.controlThumbShape
                            Box(
                                modifier = Modifier
                                    .size(width = 12.dp, height = 20.dp)
                                    .linkpointFocusRing(interactionSource = interactionSource, shape = shape)
                                    .clip(shape)
                                    .background(cs.onSurface)
                                    .border(resolved.controlBorderWidth, cs.surface, shape),
                            )
                        }

                        SliderThumbStyle.M3_EXPRESSIVE_BAR -> {
                            Box(
                                modifier = Modifier
                                    .size(width = 8.dp, height = 26.dp)
                                    .linkpointFocusRing(interactionSource = interactionSource, shape = resolved.controlThumbShape)
                                    .clip(resolved.controlThumbShape)
                                    .background(resolved.controlTrackOn)
                                    .border(1.5.dp, cs.surface, resolved.controlThumbShape)
                                    .testTag("skin_slider_thumb_m3_expressive"),
                            )
                        }

                        SliderThumbStyle.SWISS_BAR -> {
                            Box(
                                modifier = Modifier
                                    .size(width = 10.dp, height = 20.dp)
                                    .linkpointFocusRing(interactionSource = interactionSource, shape = resolved.controlThumbShape)
                                    .clip(resolved.controlThumbShape)
                                    .background(resolved.controlTrackOn)
                                    .border(1.dp, resolved.controlBorder, resolved.controlThumbShape),
                            )
                        }

                        SliderThumbStyle.BRUTALIST_BLOCK -> {
                            Box(
                                modifier = Modifier
                                    .size(width = 12.dp, height = 22.dp)
                                    .linkpointFocusRing(interactionSource = interactionSource, shape = resolved.controlThumbShape)
                                    .clip(resolved.controlThumbShape)
                                    .background(resolved.controlTrackOn)
                                    .border(resolveBrutalistControlBorderWidth(resolved), resolved.controlBorder, resolved.controlThumbShape),
                            )
                        }

                        SliderThumbStyle.SKEUOMORPH_KNOB -> {
                            val knobHighlight = resolveSkeuomorphHighlightColor(
                                isLight = lp.isLight,
                                surfaceContainerLowest = cs.surfaceContainerLowest,
                                specularHighlight = lp.specularHighlight,
                            )
                            Box(
                                modifier = Modifier
                                    .size(20.dp)
                                    .linkpointFocusRing(interactionSource = interactionSource, shape = resolved.controlThumbShape)
                                    .shadow(
                                        elevation = if (enabled) 3.dp else 0.5.dp,
                                        shape = resolved.controlThumbShape,
                                        ambientColor = cs.scrim,
                                        spotColor = cs.scrim,
                                        clip = false,
                                    )
                                    .clip(resolved.controlThumbShape)
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(knobHighlight, cs.surfaceContainerHigh),
                                        ),
                                    )
                                    .border(1.25.dp, resolved.controlTrackOn, resolved.controlThumbShape)
                                    .testTag("skin_slider_thumb_skeuomorph"),
                            )
                        }

                        SliderThumbStyle.CYBERPUNK_HUD -> {
                            val thumbColors = resolveCyberpunkSliderThumbColors(resolved)
                            Box(
                                modifier = Modifier
                                    .size(width = 14.dp, height = 20.dp)
                                    .linkpointFocusRing(interactionSource = interactionSource, shape = resolved.controlThumbShape)
                                    .clip(resolved.controlThumbShape)
                                    .background(thumbColors.fill)
                                    .border(thumbColors.borderWidth, thumbColors.border, resolved.controlThumbShape)
                                    .testTag("skin_slider_thumb_cyberpunk"),
                            )
                        }

                        SliderThumbStyle.ORBITAL_BEACON -> {
                            val colors = resolveOrbitalSliderThumbColors(
                                resolved = resolved,
                                specularHighlight = lp.specularHighlight,
                            )
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .linkpointFocusRing(interactionSource = interactionSource, shape = resolved.controlThumbShape)
                                    .clip(resolved.controlThumbShape)
                                    .background(colors.fill)
                                    .border(1.5.dp, colors.border, resolved.controlThumbShape)
                                    .testTag("skin_slider_thumb_orbital"),
                            )
                        }

                        SliderThumbStyle.COMPACT_DOT -> {
                            Box(
                                modifier = Modifier
                                    .size(15.dp)
                                    .linkpointFocusRing(interactionSource = interactionSource, shape = resolved.controlThumbShape)
                                    .clip(resolved.controlThumbShape)
                                    .background(resolved.controlTrackOn)
                                    .border(resolved.controlBorderWidth.coerceAtLeast(1.25.dp), resolved.controlThumbOn, resolved.controlThumbShape)
                                    .testTag("skin_slider_thumb_compact"),
                            )
                        }

                        SliderThumbStyle.DOCK_ORB -> {
                            Box(
                                modifier = Modifier
                                    .size(18.dp)
                                    .linkpointFocusRing(interactionSource = interactionSource, shape = resolved.controlThumbShape)
                                    .clip(resolved.controlThumbShape)
                                    .background(resolved.controlTrackOn)
                                    .border(1.5.dp, resolved.controlThumbOn, resolved.controlThumbShape),
                            )
                        }
                    }
                }
            },
            track = { state ->
                val span = state.valueRange.endInclusive - state.valueRange.start
                val frac = if (span > 0f) ((state.value - state.valueRange.start) / span).coerceIn(0f, 1f) else 0f
                Canvas(
                    modifier = Modifier
                        .themedEnabledState(enabled, stateTokens.disabledAlpha)
                        .fillMaxWidth()
                        .height(14.dp),
                ) {
                    val centerY = size.height / 2f
                    val strokePx = 1.dp.toPx()
                    val isRtl = layoutDirection == LayoutDirection.Rtl
                    when (resolved.sliderTrackStyle) {
                        SliderTrackStyle.SEGMENTED_BLOCKS -> {
                            val blocks = 12
                            val gap = 3.dp.toPx()
                            val blockW = ((size.width - gap * (blocks - 1)) / blocks).coerceAtLeast(2f)
                            val blockH = 8.dp.toPx()
                            val cornerRadiusPx = resolveSegmentedBlockCornerRadius(resolved)
                                .toPx()
                                .coerceAtMost(blockH / 2f)
                            val filled = (frac * blocks).toInt().coerceIn(0, blocks)
                            for (i in 0 until blocks) {
                                val x = resolveSliderSegmentStartX(
                                    trackWidthPx = size.width,
                                    segmentIndex = i,
                                    segmentWidthPx = blockW,
                                    gapPx = gap,
                                    isRtl = isRtl,
                                )
                                val topLeft = Offset(x, centerY - blockH / 2f)
                                val blockSize = Size(blockW, blockH)
                                val fillColor = if (i < filled) cs.primary else lp.trackFill
                                val outlineColor = if (i < filled) cs.primary else lp.trackOutline
                                if (cornerRadiusPx > 0f) {
                                    val cornerRadius = CornerRadius(cornerRadiusPx, cornerRadiusPx)
                                    drawRoundRect(
                                        color = fillColor,
                                        topLeft = topLeft,
                                        size = blockSize,
                                        cornerRadius = cornerRadius,
                                    )
                                    drawRoundRect(
                                        color = outlineColor,
                                        topLeft = topLeft,
                                        size = blockSize,
                                        cornerRadius = cornerRadius,
                                        style = Stroke(width = strokePx),
                                    )
                                } else {
                                    drawRect(
                                        color = fillColor,
                                        topLeft = topLeft,
                                        size = blockSize,
                                    )
                                    drawRect(
                                        color = outlineColor,
                                        topLeft = topLeft,
                                        size = blockSize,
                                        style = Stroke(width = strokePx),
                                    )
                                }
                            }
                        }

                        SliderTrackStyle.SEGMENTED_PILLS -> {
                            // 10 discrete pill-shaped fader segments matching the approved Stitch LCARS design
                            val geometry = resolveSegmentedPillTrackGeometry(
                                trackWidthPx = size.width,
                                trackHeightPx = size.height,
                                segments = 10,
                                nominalGapPx = resolved.lcars.sliderSegmentGap.toPx(),
                                nominalHeightPx = resolved.lcars.sliderSegmentHeight.toPx(),
                                fraction = frac,
                                isRtl = isRtl,
                            ) ?: return@Canvas
                            val pillStrokePx = resolved.controlBorderWidth.toPx()
                            val r = CornerRadius(geometry.segmentHeightPx / 2f, geometry.segmentHeightPx / 2f)
                            val top = centerY - geometry.segmentHeightPx / 2f
                            for (i in 0 until geometry.segments) {
                                val x = geometry.leftPxFor(i)
                                val isFilled = geometry.isFilled(i)
                                drawRoundRect(
                                    color = if (isFilled) cs.primary else lp.trackFill,
                                    topLeft = Offset(x, top),
                                    size = Size(geometry.segmentWidthPx, geometry.segmentHeightPx),
                                    cornerRadius = r,
                                )
                                if (!isFilled) {
                                    val insetStroke = pillStrokePx.coerceAtMost(
                                        minOf(geometry.segmentWidthPx, geometry.segmentHeightPx),
                                    )
                                    if (insetStroke > 0f) {
                                        drawRoundRect(
                                            color = lp.trackOutline,
                                            topLeft = Offset(x + insetStroke / 2f, top + insetStroke / 2f),
                                            size = Size(
                                                (geometry.segmentWidthPx - insetStroke).coerceAtLeast(0f),
                                                (geometry.segmentHeightPx - insetStroke).coerceAtLeast(0f),
                                            ),
                                            cornerRadius = CornerRadius(
                                                (r.x - insetStroke / 2f).coerceAtLeast(0f),
                                                (r.y - insetStroke / 2f).coerceAtLeast(0f),
                                            ),
                                            style = Stroke(width = insetStroke),
                                        )
                                    }
                                }
                            }
                        }

                        SliderTrackStyle.HAIRLINE -> {
                            val hairlineColors = resolveHairlineSliderTrackColors(resolved)
                            val h = 2.dp.toPx()
                            val activeWidth = resolveSliderActiveFillWidth(size.width, frac)
                            val activeStartX = resolveSliderActiveFillStartX(size.width, activeWidth, isRtl)
                            drawRect(
                                color = hairlineColors.trackColor,
                                topLeft = Offset(0f, centerY - h / 2f),
                                size = Size(size.width, h),
                            )
                            drawRect(
                                color = hairlineColors.activeTrackColor,
                                topLeft = Offset(activeStartX, centerY - h / 2f),
                                size = Size(activeWidth, h),
                            )
                            // Swiss end-rule ticks
                            val tickH = 8.dp.toPx()
                            drawLine(
                                color = hairlineColors.endTickColor,
                                start = Offset(strokePx / 2f, centerY - tickH / 2f),
                                end = Offset(strokePx / 2f, centerY + tickH / 2f),
                                strokeWidth = strokePx,
                            )
                            drawLine(
                                color = hairlineColors.endTickColor,
                                start = Offset(size.width - strokePx / 2f, centerY - tickH / 2f),
                                end = Offset(size.width - strokePx / 2f, centerY + tickH / 2f),
                                strokeWidth = strokePx,
                            )
                        }

                        SliderTrackStyle.SHARP -> {
                            val h = if (profile.sliderThumbStyle == SliderThumbStyle.BRUTALIST_BLOCK) {
                                8.dp.toPx()
                            } else {
                                6.dp.toPx()
                            }
                            val insetFill = profile.sliderThumbStyle == SliderThumbStyle.WINAMP_FADER ||
                                profile.sliderThumbStyle == SliderThumbStyle.WIN95_BEVEL
                            val activeWidth = resolveSliderActiveFillWidth(size.width, frac)
                            val activeStartX = resolveSliderActiveFillStartX(size.width, activeWidth, isRtl)
                            drawRect(
                                color = lp.trackFill,
                                topLeft = Offset(0f, centerY - h / 2f),
                                size = Size(size.width, h),
                            )
                            drawRect(
                                color = cs.primary,
                                topLeft = Offset(activeStartX, centerY - h / 2f + if (insetFill) 1f else 0f),
                                size = Size(activeWidth, (h - if (insetFill) 2f else 0f).coerceAtLeast(1f)),
                            )
                            if (insetFill) {
                                val top = centerY - h / 2f
                                val clampedStroke = strokePx.coerceAtMost(minOf(size.width, h) / 2f)
                                if (size.width > 0f && h > 0f && clampedStroke > 0f) {
                                    val bevelColors = resolveBevel3DColors(
                                        isLight = lp.isLight,
                                        specularHighlight = lp.specularHighlight,
                                        surfaceBright = cs.surfaceBright,
                                        scrim = cs.scrim,
                                    )
                                    // Sunken 3D beveled groove: dark top and left edges, light bottom and right edges
                                    translate(top = top) {
                                        drawMiteredBevelRing(
                                            width = size.width,
                                            height = h,
                                            inset = 0f,
                                            thickness = clampedStroke,
                                            topLeftColor = bevelColors.outerDark,
                                            bottomRightColor = bevelColors.outerLight,
                                            topLeftPath = bevelTopLeftPath,
                                            bottomRightPath = bevelBottomRightPath,
                                        )
                                    }
                                }
                            } else {
                                drawRect(
                                    color = if (profile.sliderThumbStyle == SliderThumbStyle.BRUTALIST_BLOCK) {
                                        resolved.controlBorder
                                    } else {
                                        lp.trackOutline
                                    },
                                    topLeft = Offset(strokePx / 2f, centerY - h / 2f + strokePx / 2f),
                                    size = Size((size.width - strokePx).coerceAtLeast(1f), (h - strokePx).coerceAtLeast(1f)),
                                    style = Stroke(width = strokePx),
                                )
                            }
                        }

                        SliderTrackStyle.TACTILE_GROOVE -> {
                            val h = 9.dp.toPx()
                            val r = CornerRadius(h / 2f, h / 2f)
                            val grooveLighting = resolveSkeuomorphRecessedLighting(
                                isLight = lp.isLight,
                                scrim = cs.scrim,
                                surfaceContainerLowest = cs.surfaceContainerLowest,
                                specularHighlight = lp.specularHighlight,
                            )
                            val activeWidth = resolveSliderActiveFillWidth(size.width, frac)
                            val activeStartX = resolveSliderActiveFillStartX(size.width, activeWidth, isRtl)
                            drawRoundRect(
                                color = lp.trackFill,
                                topLeft = Offset(0f, centerY - h / 2f),
                                size = Size(size.width, h),
                                cornerRadius = r,
                            )
                            drawRoundRect(
                                color = cs.primary,
                                topLeft = Offset(activeStartX, centerY - h / 2f),
                                size = Size(activeWidth, h),
                                cornerRadius = r,
                            )
                            // Top-lit recessed groove: dark top inner shadow + subtle bottom catchlight
                            if (size.width > h) {
                                val startX = h / 2f
                                val endX = size.width - h / 2f
                                drawLine(
                                    color = grooveLighting.topShadowColor,
                                    start = Offset(startX, centerY - h / 2f + strokePx),
                                    end = Offset(endX, centerY - h / 2f + strokePx),
                                    strokeWidth = strokePx,
                                )
                                drawLine(
                                    color = grooveLighting.bottomCatchlightColor,
                                    start = Offset(startX, centerY + h / 2f - strokePx),
                                    end = Offset(endX, centerY + h / 2f - strokePx),
                                    strokeWidth = strokePx,
                                )
                            }
                            drawRoundRect(
                                color = lp.trackOutline,
                                topLeft = Offset(strokePx / 2f, centerY - h / 2f + strokePx / 2f),
                                size = Size((size.width - strokePx).coerceAtLeast(1f), (h - strokePx).coerceAtLeast(1f)),
                                cornerRadius = r,
                                style = Stroke(width = strokePx),
                            )
                        }

                        SliderTrackStyle.CHAMFERED -> {
                            val segments = 10
                            val gap = 3.dp.toPx()
                            val segW = ((size.width - gap * (segments - 1)) / segments).coerceAtLeast(3f)
                            val segH = 7.dp.toPx()
                            val cut = 2.dp.toPx().coerceAtMost(minOf(segW, segH) / 2f).coerceAtLeast(0f)
                            val filled = (frac * segments).toInt().coerceIn(0, segments)
                            val top = centerY - segH / 2f
                            val bottom = top + segH
                            for (i in 0 until segments) {
                                val left = resolveSliderSegmentStartX(
                                    trackWidthPx = size.width,
                                    segmentIndex = i,
                                    segmentWidthPx = segW,
                                    gapPx = gap,
                                    isRtl = isRtl,
                                )
                                val right = left + segW
                                chamferPath.rewind()
                                chamferPath.moveTo(left + cut, top)
                                chamferPath.lineTo(right - cut, top)
                                chamferPath.lineTo(right, top + cut)
                                chamferPath.lineTo(right, bottom - cut)
                                chamferPath.lineTo(right - cut, bottom)
                                chamferPath.lineTo(left + cut, bottom)
                                chamferPath.lineTo(left, bottom - cut)
                                chamferPath.lineTo(left, top + cut)
                                chamferPath.close()
                                drawPath(
                                    path = chamferPath,
                                    color = if (i < filled) cs.primary else lp.trackFill,
                                )
                                drawPath(
                                    path = chamferPath,
                                    color = if (i < filled) cs.primary else stateTokens.sliderUnfilledSegmentBorderColor,
                                    style = Stroke(width = strokePx),
                                )
                            }
                        }

                        SliderTrackStyle.ROUNDED -> {
                            val h = resolveRoundedSliderTrackHeight(profile.sliderThumbStyle).toPx()
                            val r = CornerRadius(h / 2f, h / 2f)
                            val activeWidth = resolveSliderActiveFillWidth(size.width, frac)
                            val activeStartX = resolveSliderActiveFillStartX(size.width, activeWidth, isRtl)
                            drawRoundRect(
                                color = lp.trackFill,
                                topLeft = Offset(0f, centerY - h / 2f),
                                size = Size(size.width, h),
                                cornerRadius = r,
                            )
                            drawRoundRect(
                                color = cs.primary,
                                topLeft = Offset(activeStartX, centerY - h / 2f),
                                size = Size(activeWidth, h),
                                cornerRadius = r,
                            )
                            val roundedStroke = resolveRoundedSliderTrackStrokeWidth(resolved).toPx()
                                .coerceAtMost(minOf(size.width, h))
                            if (roundedStroke > 0f) {
                                drawRoundRect(
                                    color = lp.trackOutline,
                                    topLeft = Offset(roundedStroke / 2f, centerY - h / 2f + roundedStroke / 2f),
                                    size = Size((size.width - roundedStroke).coerceAtLeast(0f), (h - roundedStroke).coerceAtLeast(0f)),
                                    cornerRadius = CornerRadius(
                                        (r.x - roundedStroke / 2f).coerceAtLeast(0f),
                                        (r.y - roundedStroke / 2f).coerceAtLeast(0f),
                                    ),
                                    style = Stroke(width = roundedStroke),
                                )
                            }
                        }
                    }
                }
            },
        )
    }
}

internal fun resolveSliderActiveFillWidth(
    trackWidthPx: Float,
    fraction: Float,
): Float {
    if (!trackWidthPx.isFinite() || trackWidthPx <= 0f) return 0f
    val clampedFraction = if (fraction.isFinite()) fraction.coerceIn(0f, 1f) else 0f
    return (trackWidthPx * clampedFraction).coerceIn(0f, trackWidthPx)
}

internal fun resolveSliderActiveFillStartX(
    trackWidthPx: Float,
    activeWidthPx: Float,
    isRtl: Boolean,
): Float {
    if (!trackWidthPx.isFinite() || trackWidthPx <= 0f) return 0f
    val clampedActive = if (activeWidthPx.isFinite()) activeWidthPx.coerceIn(0f, trackWidthPx) else 0f
    return if (isRtl) (trackWidthPx - clampedActive).coerceIn(0f, trackWidthPx) else 0f
}

internal fun resolveSliderSegmentStartX(
    trackWidthPx: Float,
    segmentIndex: Int,
    segmentWidthPx: Float,
    gapPx: Float,
    isRtl: Boolean,
): Float {
    val safeIndex = segmentIndex.coerceAtLeast(0)
    val safeSegW = if (segmentWidthPx.isFinite()) segmentWidthPx.coerceAtLeast(0f) else 0f
    val safeGap = if (gapPx.isFinite()) gapPx.coerceAtLeast(0f) else 0f
    val ltrX = safeIndex * (safeSegW + safeGap)
    if (!isRtl) return ltrX
    val safeTrackW = if (trackWidthPx.isFinite()) trackWidthPx.coerceAtLeast(0f) else 0f
    return (safeTrackW - safeSegW - ltrX).coerceAtLeast(0f)
}

internal data class RetroProgressBlockBounds(
    val leftPx: Float,
    val widthPx: Float,
)

internal fun resolveRetroLinearProgressBlockBounds(
    insetPx: Float,
    innerWidth: Float,
    blockIndex: Int,
    blockWidthPx: Float,
    gapPx: Float,
    isRtl: Boolean,
): RetroProgressBlockBounds {
    if (
        !insetPx.isFinite() ||
        !innerWidth.isFinite() ||
        innerWidth <= 0f ||
        !blockWidthPx.isFinite() ||
        blockWidthPx <= 0f ||
        !gapPx.isFinite() ||
        blockIndex < 0
    ) {
        return RetroProgressBlockBounds(leftPx = 0f, widthPx = 0f)
    }
    val safeInset = insetPx.coerceAtLeast(0f)
    val safeGap = gapPx.coerceAtLeast(0f)
    val pitchPx = blockWidthPx + safeGap
    val trackLeft = safeInset
    val trackRight = safeInset + innerWidth
    return if (!isRtl) {
        val left = trackLeft + blockIndex * pitchPx
        val clampedRight = (left + blockWidthPx).coerceAtMost(trackRight)
        val width = (clampedRight - left).coerceAtLeast(0f)
        RetroProgressBlockBounds(
            leftPx = left.coerceIn(trackLeft, trackRight),
            widthPx = width,
        )
    } else {
        val right = trackRight - blockIndex * pitchPx
        val clampedLeft = (right - blockWidthPx).coerceAtLeast(trackLeft)
        val clampedRight = right.coerceAtMost(trackRight)
        val width = (clampedRight - clampedLeft).coerceAtLeast(0f)
        RetroProgressBlockBounds(
            leftPx = clampedLeft.coerceIn(trackLeft, trackRight),
            widthPx = width,
        )
    }
}

internal data class HairlineSliderTrackColors(
    val trackColor: Color,
    val activeTrackColor: Color,
    val endTickColor: Color,
)

internal fun resolveBrutalistControlBorderWidth(resolved: ResolvedLook): Dp = resolved.controlBorderWidth

internal fun resolveEditorialControlBorderWidth(resolved: ResolvedLook): Dp = resolved.controlBorderWidth

internal fun resolveEditorialRadioBorderWidth(resolved: ResolvedLook, selected: Boolean): Dp = if (selected) resolved.controlBorderWidth.coerceAtLeast(1.5.dp) else resolved.controlBorderWidth

internal fun resolveSegmentedBlockCornerRadius(resolved: ResolvedLook): Dp = if (resolved.navChrome == NavChrome.BOTTOM_TERMINAL) 4.dp else 0.dp

internal fun resolveHairlineSliderTrackColors(look: ResolvedLook): HairlineSliderTrackColors = HairlineSliderTrackColors(
    trackColor = look.controlBorder,
    activeTrackColor = look.controlTrackOn,
    endTickColor = look.controlBorder,
)

internal data class SkeuomorphRecessedLighting(
    val topShadowColor: Color,
    val bottomCatchlightColor: Color,
)

internal fun resolveSkeuomorphHighlightColor(
    isLight: Boolean,
    surfaceContainerLowest: Color,
    specularHighlight: Color,
): Color = if (isLight) surfaceContainerLowest else specularHighlight

internal fun resolveSkeuomorphRecessedLighting(
    isLight: Boolean,
    scrim: Color,
    surfaceContainerLowest: Color = Color.Unspecified,
    specularHighlight: Color,
): SkeuomorphRecessedLighting = SkeuomorphRecessedLighting(
    topShadowColor = scrim.copy(alpha = if (isLight) 0.26f else 0.38f),
    bottomCatchlightColor = resolveSkeuomorphHighlightColor(
        isLight = isLight,
        surfaceContainerLowest = if (surfaceContainerLowest == Color.Unspecified) specularHighlight else surfaceContainerLowest,
        specularHighlight = specularHighlight,
    ).copy(alpha = if (isLight) 0.24f else 0.18f),
)

internal fun skeuomorphRecessedWellBrush(lighting: SkeuomorphRecessedLighting): Brush = Brush.verticalGradient(
    colorStops = arrayOf(
        0.0f to lighting.topShadowColor,
        0.48f to Color.Transparent,
        1.0f to lighting.bottomCatchlightColor,
    ),
)

/**
 * Skin-native Retro OS (`NavChrome.WIN95_CLASSIC` and `NavChrome.WINAMP_CLASSIC`) linear progress
 * indicator rendered inside a sharp `RectangleShape` [sunkenWellBevel] track with classic
 * segmented rectangular fill blocks for determinate progress and stepped marquee blocks for
 * indeterminate progress.
 */
@Composable
internal fun SkinRetroLinearProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
) {
    val look = LocalLinkpointLook.current
    val retroBevel = look.retroControlBevel
    val reducedMotion = rememberReducedMotionEnabled()
    val clampedProgress = progress?.invoke()?.let { value ->
        if (value.isNaN()) 0f else value.coerceIn(0f, 1f)
    }
    val marqueePhase = if (clampedProgress == null && !reducedMotion) {
        val transition = rememberInfiniteTransition(label = "win95_linear_progress")
        val animated by transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "win95_linear_marquee_phase",
        )
        animated
    } else {
        0.35f
    }

    val rangeInfo = if (clampedProgress != null) {
        ProgressBarRangeInfo(current = clampedProgress, range = 0f..1f)
    } else {
        ProgressBarRangeInfo.Indeterminate
    }

    Box(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                progressBarRangeInfo = rangeInfo
            }
            .defaultMinSize(minWidth = 240.dp, minHeight = 16.dp)
            .clip(RectangleShape)
            .background(trackColor)
            .sunkenWellBevel(
                thickness = retroBevel.thickness,
                doubleBevel = retroBevel.doubleBevel,
            ),
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag("skin_progress_linear_win95"),
        ) {
            val insetPx = (retroBevel.thickness + 2.dp).toPx()
            val innerWidth = size.width - insetPx * 2f
            val innerHeight = size.height - insetPx * 2f
            if (innerWidth <= 0f || innerHeight <= 0f) return@Canvas

            val blockWidthPx = 8.dp.toPx()
            val gapPx = 2.dp.toPx()
            val pitchPx = blockWidthPx + gapPx
            val totalBlocks = ((innerWidth + gapPx) / pitchPx).toInt().coerceAtLeast(1)
            val isRtl = layoutDirection == LayoutDirection.Rtl

            if (clampedProgress != null) {
                val filledBlocks = if (clampedProgress <= 0f) {
                    0
                } else {
                    (totalBlocks * clampedProgress).roundToInt().coerceIn(1, totalBlocks)
                }
                for (i in 0 until filledBlocks) {
                    val bounds = resolveRetroLinearProgressBlockBounds(
                        insetPx = insetPx,
                        innerWidth = innerWidth,
                        blockIndex = i,
                        blockWidthPx = blockWidthPx,
                        gapPx = gapPx,
                        isRtl = isRtl,
                    )
                    if (bounds.widthPx > 0f) {
                        drawRect(
                            color = color,
                            topLeft = Offset(bounds.leftPx, insetPx),
                            size = Size(bounds.widthPx, innerHeight),
                        )
                    }
                }
            } else {
                val marqueeBlocks = 3.coerceAtMost(totalBlocks)
                val stepCount = totalBlocks + marqueeBlocks
                val startIdx = if (reducedMotion) {
                    ((totalBlocks - marqueeBlocks) / 2).coerceAtLeast(0)
                } else {
                    floor(marqueePhase * stepCount).toInt() - marqueeBlocks + 1
                }
                for (offset in 0 until marqueeBlocks) {
                    val idx = startIdx + offset
                    if (idx in 0 until totalBlocks) {
                        val bounds = resolveRetroLinearProgressBlockBounds(
                            insetPx = insetPx,
                            innerWidth = innerWidth,
                            blockIndex = idx,
                            blockWidthPx = blockWidthPx,
                            gapPx = gapPx,
                            isRtl = isRtl,
                        )
                        if (bounds.widthPx > 0f) {
                            drawRect(
                                color = color,
                                topLeft = Offset(bounds.leftPx, insetPx),
                                size = Size(bounds.widthPx, innerHeight),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Skin-native Retro OS (`NavChrome.WIN95_CLASSIC` and `NavChrome.WINAMP_CLASSIC`) circular
 * progress indicator rendered inside a [circularSunkenBevel] well with stepped retro segments.
 */
@Composable
internal fun SkinRetroCircularProgressIndicator(
    progress: (() -> Float)?,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
    trackColor: Color = LocalLinkpoint.current.trackFill,
    strokeWidth: Dp = 4.dp,
) {
    val look = LocalLinkpointLook.current
    val retroBevel = look.retroControlBevel
    val reducedMotion = rememberReducedMotionEnabled()
    val clampedProgress = progress?.invoke()?.let { value ->
        if (value.isNaN()) 0f else value.coerceIn(0f, 1f)
    }
    val segmentCount = 8
    val activeStep = if (clampedProgress == null && !reducedMotion) {
        val transition = rememberInfiniteTransition(label = "win95_circular_progress")
        val animated by transition.animateFloat(
            initialValue = 0f,
            targetValue = segmentCount.toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 960, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "win95_circular_step",
        )
        floor(animated).toInt().mod(segmentCount)
    } else {
        0
    }

    val rangeInfo = if (clampedProgress != null) {
        ProgressBarRangeInfo(current = clampedProgress, range = 0f..1f)
    } else {
        ProgressBarRangeInfo.Indeterminate
    }

    Box(
        modifier = modifier
            .semantics(mergeDescendants = true) {
                progressBarRangeInfo = rangeInfo
            }
            .defaultMinSize(minWidth = 40.dp, minHeight = 40.dp)
            .circularSunkenBevel(thickness = retroBevel.thickness),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .matchParentSize()
                .testTag("skin_progress_circular_win95"),
        ) {
            val minDim = size.minDimension
            if (minDim <= 0f) return@Canvas

            val radius = minDim / 2f
            drawCircle(
                color = trackColor,
                radius = radius,
                center = center,
            )

            val strokePx = strokeWidth.toPx().coerceAtMost(radius * 0.4f).coerceAtLeast(1.5.dp.toPx())
            val insetPx = (retroBevel.thickness + 3.dp).toPx() + strokePx / 2f
            val arcDiameter = (minDim - insetPx * 2f).coerceAtLeast(0f)
            if (arcDiameter <= 0f) return@Canvas

            val arcTopLeft = Offset(
                x = (size.width - arcDiameter) / 2f,
                y = (size.height - arcDiameter) / 2f,
            )
            val arcSize = Size(arcDiameter, arcDiameter)
            val stepDegrees = 360f / segmentCount
            val sweepDegrees = stepDegrees * 0.62f
            val inactiveColor = color.copy(alpha = 0.20f)

            val filledCount = clampedProgress?.let { value ->
                if (value <= 0f) 0 else (segmentCount * value).roundToInt().coerceIn(1, segmentCount)
            }

            for (i in 0 until segmentCount) {
                val isActive = if (filledCount != null) {
                    i < filledCount
                } else {
                    val dist = (i - activeStep).mod(segmentCount)
                    dist < 3
                }
                drawArc(
                    color = if (isActive) color else inactiveColor,
                    startAngle = -90f + i * stepDegrees,
                    sweepAngle = sweepDegrees,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = Stroke(width = strokePx, cap = StrokeCap.Butt),
                )
            }
        }
    }
}

internal fun resolveSkeuomorphSwitchThumbBorderColor(
    look: ResolvedLook,
    containerColor: Color,
): Color = look.resolveInteractiveBorderColor(
    color = look.controlBorder,
    containerColor = containerColor,
    clampOpaque = true,
)

internal fun resolveSkeuomorphRadioRingBorderColor(
    look: ResolvedLook,
    selected: Boolean,
    containerColor: Color,
): Color = look.resolveInteractiveBorderColor(
    color = if (selected) look.controlTrackOn else look.controlBorder,
    containerColor = containerColor,
    clampOpaque = true,
)
