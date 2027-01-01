package app.linkpoint.viewer.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SwitchControlStyle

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
        pressed = pressed,
        modifier = modifier.themedInteractiveStateOverlay(
            tokens = stateTokens,
            shape = resolved.controlTrackShape,
            enabled = enabled,
            hovered = hovered,
            pressed = pressed,
            dragged = dragged,
            borderWidth = resolved.controlBorderWidth,
            drawBorder = resolved.shouldDrawInteractiveBorder(),
        ),
        stateTokens = stateTokens,
    )
}

private val M3_EXPRESSIVE_SWITCH_TRACK_WIDTH = 52.dp
private val M3_EXPRESSIVE_SWITCH_TRACK_HEIGHT = 32.dp
private val M3_EXPRESSIVE_SWITCH_CHECKED_THUMB_SIZE = 24.dp
private val M3_EXPRESSIVE_SWITCH_UNCHECKED_THUMB_SIZE = 16.dp
private val M3_EXPRESSIVE_SWITCH_PRESSED_THUMB_SIZE = 28.dp

data class M3ExpressiveSwitchGeometry(
    val trackWidth: Dp,
    val trackHeight: Dp,
    val thumbSize: Dp,
    val maxThumbSize: Dp,
    val horizontalInset: Dp,
)

fun resolveM3ExpressiveSwitchHorizontalInset(
    thumbSize: Dp,
    borderWidth: Dp = 0.dp,
    trackHeight: Dp = M3_EXPRESSIVE_SWITCH_TRACK_HEIGHT,
): Dp {
    val safeBorderWidth = borderWidth.coerceAtLeast(0.dp)
    val maxInset = (trackHeight / 2f).coerceAtLeast(0.dp)
    val concentricInset = ((trackHeight - thumbSize) / 2f).coerceAtLeast(0.dp)
    return concentricInset.coerceAtLeast(safeBorderWidth).coerceAtMost(maxInset)
}

fun resolveM3ExpressiveSwitchGeometry(
    checked: Boolean,
    enabled: Boolean,
    pressed: Boolean,
    borderWidth: Dp,
): M3ExpressiveSwitchGeometry {
    val safeBorderWidth = borderWidth.coerceAtLeast(0.dp)
    val maxThumbSize = (M3_EXPRESSIVE_SWITCH_TRACK_HEIGHT - safeBorderWidth * 2f).coerceAtLeast(0.dp)
    val rawThumbSize = when {
        pressed && enabled -> M3_EXPRESSIVE_SWITCH_PRESSED_THUMB_SIZE
        checked -> M3_EXPRESSIVE_SWITCH_CHECKED_THUMB_SIZE
        else -> M3_EXPRESSIVE_SWITCH_UNCHECKED_THUMB_SIZE
    }
    val thumbSize = rawThumbSize.coerceAtMost(maxThumbSize)
    val horizontalInset = resolveM3ExpressiveSwitchHorizontalInset(
        thumbSize = thumbSize,
        borderWidth = safeBorderWidth,
        trackHeight = M3_EXPRESSIVE_SWITCH_TRACK_HEIGHT,
    )
    return M3ExpressiveSwitchGeometry(
        trackWidth = M3_EXPRESSIVE_SWITCH_TRACK_WIDTH,
        trackHeight = M3_EXPRESSIVE_SWITCH_TRACK_HEIGHT,
        thumbSize = thumbSize,
        maxThumbSize = maxThumbSize,
        horizontalInset = horizontalInset,
    )
}

data class ArtDecoDiamondSwitchGeometry(
    val trackWidth: Dp,
    val trackHeight: Dp,
    val thumbSide: Dp,
    val thumbRotatedBounds: Dp,
    val horizontalInset: Dp,
)

fun resolveArtDecoDiamondSwitchGeometry(
    borderWidth: Dp,
): ArtDecoDiamondSwitchGeometry {
    val safeBorderWidth = borderWidth.coerceAtLeast(0.dp)
    return ArtDecoDiamondSwitchGeometry(
        trackWidth = 48.dp,
        trackHeight = 24.dp,
        thumbSide = 12.dp,
        thumbRotatedBounds = 17.dp,
        horizontalInset = safeBorderWidth + 2.dp,
    )
}

fun resolveTerminalSwitchForegroundColor(
    checked: Boolean,
    look: ResolvedLook,
    colorScheme: ColorScheme,
): Color = if (checked) {
    ColorContrast.bestOnColor(colorScheme.primary, colorScheme.onPrimary, colorScheme.background, look.textFloor)
} else if (look.highContrast) {
    ColorContrast.bestOnColor(colorScheme.background, colorScheme.onSurfaceVariant, colorScheme.onSurface, look.textFloor)
} else {
    colorScheme.onSurfaceVariant
}

@Composable
private fun SkinSwitchIndicatorContent(
    checked: Boolean,
    enabled: Boolean,
    pressed: Boolean,
    modifier: Modifier,
    stateTokens: ThemedControlStateTokens,
) {
    val resolved = LocalLinkpointLook.current
    val profile = resolved.controlProfile
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val disabledAlpha = if (enabled) 1f else stateTokens.disabledAlpha
    val motion = rememberEffectiveLinkpointMotion()
    val toggleFloatSpec = remember(motion) { motion.toggleSlideSpec<Float>() }
    val toggleColorSpec = remember(motion) { motion.toggleSlideSpec<Color>() }
    val toggleDpSpec = remember(motion) { motion.toggleSlideSpec<Dp>() }
    val animatedThumbProgress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = toggleFloatSpec,
        label = "skin_switch_thumb_progress",
    )
    val thumbProgress = if (motion.isMotionCollapsed) (if (checked) 1f else 0f) else animatedThumbProgress
    val thumbAlignment = BiasAlignment(
        horizontalBias = (thumbProgress * 2f - 1f).coerceIn(-1f, 1f),
        verticalBias = 0f,
    )

    when (profile.switchStyle) {
        SwitchControlStyle.TERMINAL_BRACKET -> {
            val targetFill = if (checked) cs.primary else cs.background
            val animatedFill by animateColorAsState(
                targetValue = targetFill,
                animationSpec = toggleColorSpec,
                label = "skin_switch_terminal_fill",
            )
            val fill = if (motion.isMotionCollapsed) targetFill else animatedFill
            val targetBorder = if (checked) cs.primary else stateTokens.switchUncheckedAccentBorderColor
            val animatedBorder by animateColorAsState(
                targetValue = targetBorder,
                animationSpec = toggleColorSpec,
                label = "skin_switch_terminal_border",
            )
            val border = if (motion.isMotionCollapsed) targetBorder else animatedBorder
            val fg = resolveTerminalSwitchForegroundColor(checked = checked, look = resolved, colorScheme = cs)
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .clip(resolved.controlTrackShape)
                    .background(fill)
                    .border(
                        resolved.controlBorderWidth,
                        border,
                        resolved.controlTrackShape,
                    )
                    .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing)
                    .testTag("skin_switch_terminal"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (checked) {
                        viewerStringResource("shell_skin_switch_terminal_on", "[ ON ]")
                    } else {
                        viewerStringResource("shell_skin_switch_terminal_off", "[OFF]")
                    },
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
                    text = if (checked) {
                        viewerStringResource("shell_skin_switch_metro_on", "On")
                    } else {
                        viewerStringResource("shell_skin_switch_metro_off", "Off")
                    },
                    modifier = Modifier.clearAndSetSemantics {},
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
                        .border(resolveSkinControlBorderWidth(resolved, 2.dp), cs.onSurface, RectangleShape)
                        .padding(3.dp),
                ) {
                    val targetTrackFill = if (checked) cs.primary else Color.Transparent
                    val animatedTrackFill by animateColorAsState(
                        targetValue = targetTrackFill,
                        animationSpec = toggleColorSpec,
                        label = "skin_switch_metro_track",
                    )
                    val trackFill = if (motion.isMotionCollapsed) targetTrackFill else animatedTrackFill
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(trackFill),
                    )
                    Box(
                        modifier = Modifier
                            .align(thumbAlignment)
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
            val lcarsSwitchColors = resolveLcarsSwitchColors(
                look = resolved,
                colorScheme = cs,
                stateTokens = stateTokens,
                checked = checked,
                enabled = enabled,
            )
            val animatedTrackFill by animateColorAsState(
                targetValue = lcarsSwitchColors.trackFill,
                animationSpec = toggleColorSpec,
                label = "skin_switch_lcars_track",
            )
            val lcarsTrackFill = if (motion.isMotionCollapsed) lcarsSwitchColors.trackFill else animatedTrackFill
            val animatedBorder by animateColorAsState(
                targetValue = lcarsSwitchColors.border,
                animationSpec = toggleColorSpec,
                label = "skin_switch_lcars_border",
            )
            val lcarsBorder = if (motion.isMotionCollapsed) lcarsSwitchColors.border else animatedBorder
            Row(
                modifier = modifier
                    .testTag("skin_switch_lcars")
                    .defaultMinSize(minWidth = 64.dp, minHeight = 28.dp)
                    .clip(pillShape)
                    .background(lcarsTrackFill)
                    .border(resolved.controlBorderWidth, lcarsBorder, pillShape)
                    .padding(horizontal = LocalLinkpointDensity.current.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing, Alignment.CenterHorizontally),
            ) {
                if (checked) {
                    Text(
                        text = viewerStringResource("shell_skin_switch_on", "ON"),
                        modifier = Modifier.clearAndSetSemantics {},
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = lcarsSwitchColors.foreground,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(resolved.controlThumbShape)
                            .background(lcarsSwitchColors.foreground),
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .size(18.dp)
                            .clip(resolved.controlThumbShape)
                            .background(lcarsSwitchColors.foreground),
                    )
                    Text(
                        text = viewerStringResource("shell_skin_switch_off", "OFF"),
                        modifier = Modifier.clearAndSetSemantics {},
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = lcarsSwitchColors.foreground,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        SwitchControlStyle.STARGATE_CHAMFER -> {
            val shape = ChamferedCornerShape(4.dp)
            val stargateSwitchColors = resolveStargateSwitchColors(
                colorScheme = cs,
                stateTokens = stateTokens,
                checked = checked,
                chromeFloor = resolved.chromeFloor,
            )
            val animatedTrackFill by animateColorAsState(
                targetValue = stargateSwitchColors.trackFill,
                animationSpec = toggleColorSpec,
                label = "skin_switch_stargate_track",
            )
            val stargateTrackFill = if (motion.isMotionCollapsed) stargateSwitchColors.trackFill else animatedTrackFill
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = 48.dp, height = 24.dp)
                    .clip(shape)
                    .background(stargateTrackFill)
                    .border(resolveSkinControlBorderWidth(resolved, 1.25.dp), stargateSwitchColors.border, shape)
                    .padding(3.dp)
                    .testTag("skin_switch_stargate"),
            ) {
                Box(
                    modifier = Modifier
                        .align(thumbAlignment)
                        .size(width = 18.dp, height = 16.dp)
                        .clip(ChamferedCornerShape(3.dp))
                        .background(stargateSwitchColors.thumb),
                )
            }
        }

        SwitchControlStyle.WINAMP_LED -> {
            val retroBevel = resolveWinampNativeBevel(resolved)
            val targetBg = if (checked) cs.surfaceContainerHighest else cs.surfaceContainer
            val animatedBg by animateColorAsState(
                targetValue = targetBg,
                animationSpec = toggleColorSpec,
                label = "skin_switch_winamp_bg",
            )
            val winampBg = if (motion.isMotionCollapsed) targetBg else animatedBg
            val targetLed = if (checked) {
                resolveWinampLedSwitchCheckedIndicatorColor(
                    colorScheme = cs,
                    chromeFloor = resolved.chromeFloor,
                )
            } else {
                stateTokens.switchUncheckedLedIndicatorColor
            }
            val animatedLed by animateColorAsState(
                targetValue = targetLed,
                animationSpec = toggleColorSpec,
                label = "skin_switch_winamp_led",
            )
            val winampLed = if (motion.isMotionCollapsed) targetLed else animatedLed
            Row(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .bevel3DFrame(
                        raised = !checked && !(enabled && pressed),
                        thickness = retroBevel.thickness,
                        doubleBevel = retroBevel.doubleBevel,
                    )
                    .background(winampBg)
                    .padding(horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding, vertical = LocalLinkpointDensity.current.microSpacing)
                    .testTag("skin_switch_winamp"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(resolved.controlThumbShape)
                        .background(winampLed),
                )
                Text(
                    text = if (checked) {
                        viewerStringResource("shell_skin_switch_on", "ON")
                    } else {
                        viewerStringResource("shell_skin_switch_off", "OFF")
                    },
                    modifier = Modifier.clearAndSetSemantics {},
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = resolveWinampLedSwitchLabelColor(cs, checked, textFloor = resolved.textFloor),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        SwitchControlStyle.WIN95_BEVEL -> {
            val retroBevel = resolveWin95NativeBevel(resolved)
            val targetBg = if (checked) cs.primaryContainer else cs.surfaceContainer
            val animatedBg by animateColorAsState(
                targetValue = targetBg,
                animationSpec = toggleColorSpec,
                label = "skin_switch_win95_bg",
            )
            val win95Bg = if (motion.isMotionCollapsed) targetBg else animatedBg
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .bevel3DFrame(
                        raised = !checked && !(enabled && pressed),
                        thickness = retroBevel.thickness,
                        doubleBevel = retroBevel.doubleBevel,
                    )
                    .background(win95Bg)
                    .padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.microSpacing)
                    .testTag("skin_switch_win95"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = if (checked) {
                        viewerStringResource("shell_skin_switch_on", "ON")
                    } else {
                        viewerStringResource("shell_skin_switch_off", "OFF")
                    },
                    modifier = Modifier.clearAndSetSemantics {},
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
            val aquaPolicy = MacAquaAccessibilityPolicy.from(resolved, glassEnabled = glassEnabled)
            val aquaColors = resolveMacAquaSwitchColors(
                resolved = resolved,
                colorScheme = cs,
                specularHighlight = lp.specularHighlight,
                switchUncheckedOutlineColor = stateTokens.switchUncheckedOutlineColor,
                checked = checked,
                glassEnabled = glassEnabled,
                policy = aquaPolicy,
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
                                .border(resolveSkinControlBorderWidth(resolved), aquaColors.uncheckedTrackBorder, pillShape)
                        },
                    )
                    .padding(3.dp)
                    .testTag("skin_switch_glass"),
            ) {
                Box(
                    modifier = Modifier
                        .align(thumbAlignment)
                        .size(20.dp)
                        .clip(CircleShape)
                        .then(
                            if (aquaPolicy.allowGelSpecular) {
                                Modifier
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(
                                                aquaColors.thumbTopFill,
                                                aquaColors.thumbBottomFill,
                                            ),
                                        ),
                                    )
                                    .border(resolveSkinControlBorderWidth(resolved, 0.75.dp), aquaColors.thumbBorder, CircleShape)
                            } else {
                                Modifier
                                    .background(aquaColors.thumbTopFill)
                                    .border(resolveSkinControlBorderWidth(resolved), aquaColors.thumbBorder, CircleShape)
                            },
                        ),
                )
            }
        }

        SwitchControlStyle.FROSTED_GLASS -> FrostedGlassSwitchIndicator(
            checked = checked,
            disabledAlpha = disabledAlpha,
            thumbAlignment = thumbAlignment,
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
                    .border(resolveSkinControlBorderWidth(resolved, 0.75.dp), colors.thumbBorder, thumbShape)
            } else {
                Modifier.background(colors.thumbTopFill).border(resolveSkinControlBorderWidth(resolved), colors.thumbBorder, thumbShape)
            }
            Box(
                modifier = modifier.alpha(disabledAlpha).size(width = 48.dp, height = 26.dp).then(trackModifier).padding(3.dp).testTag("skin_switch_aero"),
            ) {
                Box(
                    modifier = Modifier.align(thumbAlignment).size(20.dp).clip(thumbShape).then(thumbModifier),
                )
            }
        }

        SwitchControlStyle.XMB_LINE -> {
            val colors = resolveXmbSwitchColors(resolved, checked)
            val animatedTrackLine by animateColorAsState(
                targetValue = colors.trackLine,
                animationSpec = toggleColorSpec,
                label = "skin_switch_xmb_track",
            )
            val trackLineColor = if (motion.isMotionCollapsed) colors.trackLine else animatedTrackLine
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
                        .background(trackLineColor),
                )
                Box(
                    modifier = Modifier
                        .align(thumbAlignment)
                        .size(14.dp)
                        .clip(CircleShape)
                        .background(colors.thumbFill)
                        .border(resolveSkinControlBorderWidth(resolved, 1.5.dp), colors.thumbBorder, CircleShape),
                )
            }
        }

        SwitchControlStyle.SWISS_HAIRLINE -> {
            // International Typographic Style: 0dp hairline-bordered switch with rectangular thumb
            val targetTrackBg = if (checked) resolved.controlTrackOn else resolved.controlTrackOff
            val animatedTrackBg by animateColorAsState(
                targetValue = targetTrackBg,
                animationSpec = toggleColorSpec,
                label = "skin_switch_swiss_track",
            )
            val trackBg = if (motion.isMotionCollapsed) targetTrackBg else animatedTrackBg
            val thumbBg = if (checked) resolved.controlThumbOn else resolved.controlThumbOff
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = 46.dp, height = 24.dp)
                    .clip(resolved.controlTrackShape)
                    .background(trackBg)
                    .border(
                        resolveSwissControlBorderWidth(resolved),
                        if (checked) resolved.controlTrackOn else resolved.controlBorder,
                        resolved.controlTrackShape,
                    )
                    .padding(3.dp)
                    .testTag("skin_switch_swiss"),
            ) {
                Box(
                    modifier = Modifier
                        .align(thumbAlignment)
                        .size(width = 16.dp, height = 16.dp)
                        .clip(resolved.controlThumbShape)
                        .background(thumbBg),
                )
            }
        }

        SwitchControlStyle.BRUTALIST_BLOCK -> {
            // Raw Brutalist 0dp hard-bordered rectangular switch matching approved Stitch design
            val targetTrackBg = if (checked) resolved.controlTrackOn else resolved.controlTrackOff
            val animatedTrackBg by animateColorAsState(
                targetValue = targetTrackBg,
                animationSpec = toggleColorSpec,
                label = "skin_switch_brutalist_track",
            )
            val trackBg = if (motion.isMotionCollapsed) targetTrackBg else animatedTrackBg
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
                        .align(thumbAlignment)
                        .size(16.dp)
                        .clip(resolved.controlThumbShape)
                        .background(thumbBg)
                        .border(resolveSkinControlBorderWidth(resolved), resolved.controlBorder, resolved.controlThumbShape),
                )
            }
        }

        SwitchControlStyle.SKEUOMORPH_GROOVE -> {
            // Tactile rounded switch with top-lit recessed groove and raised circular thumb
            val highContrast = LocalHighContrastEnabled.current || resolved.highContrast
            val borderWidth = if (highContrast) {
                resolved.controlBorderWidth.coerceAtLeast(2.dp)
            } else {
                resolved.controlBorderWidth
            }
            val trackBg = if (checked) resolved.controlTrackOn else resolved.controlTrackOff
            val recessedLighting = resolveSkeuomorphRecessedLighting(
                isLight = lp.isLight,
                scrim = cs.scrim,
                surfaceContainerLowest = cs.surfaceContainerLowest,
                specularHighlight = lp.specularHighlight,
                highContrast = highContrast,
                enabled = enabled,
            )
            val thumbHighlight = resolveSkeuomorphHighlightColor(
                isLight = lp.isLight,
                surfaceContainerLowest = cs.surfaceContainerLowest,
                specularHighlight = lp.specularHighlight,
            )
            val targetThumbOffsetX = if (checked) 24.dp else 0.dp
            val animatedThumbOffsetX by animateDpAsState(
                targetValue = targetThumbOffsetX,
                animationSpec = toggleDpSpec,
                label = "skeuomorph_switch_thumb_offset",
            )
            val thumbOffsetX = if (motion.isMotionCollapsed) targetThumbOffsetX else animatedThumbOffsetX
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = 50.dp, height = 28.dp)
                    .clip(resolved.controlTrackShape)
                    .background(trackBg)
                    .then(
                        if (highContrast) {
                            Modifier
                        } else {
                            Modifier.background(skeuomorphRecessedWellBrush(recessedLighting))
                        },
                    )
                    .border(borderWidth, if (checked) resolved.controlTrackOn else resolved.controlBorder, resolved.controlTrackShape)
                    .padding(3.dp)
                    .testTag("skin_switch_skeuomorph"),
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .offset { IntOffset(thumbOffsetX.roundToPx(), 0) }
                        .size(20.dp)
                        .then(
                            if (highContrast) {
                                Modifier
                            } else {
                                Modifier.shadow(
                                    elevation = if (enabled) 2.5.dp else 0.5.dp,
                                    shape = resolved.controlThumbShape,
                                    ambientColor = cs.scrim,
                                    spotColor = cs.scrim,
                                    clip = false,
                                )
                            },
                        )
                        .clip(resolved.controlThumbShape)
                        .then(
                            if (highContrast) {
                                Modifier.background(cs.surfaceContainerHigh)
                            } else {
                                Modifier.background(
                                    Brush.verticalGradient(
                                        listOf(
                                            thumbHighlight,
                                            cs.surfaceContainerHigh,
                                        ),
                                    ),
                                )
                            },
                        )
                        .border(
                            borderWidth,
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
            val animatedTrack by animateColorAsState(
                targetValue = switchColors.track,
                animationSpec = toggleColorSpec,
                label = "skin_switch_cyberpunk_track",
            )
            val cyberpunkTrack = if (motion.isMotionCollapsed) switchColors.track else animatedTrack
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = 48.dp, height = 24.dp)
                    .clip(resolved.controlTrackShape)
                    .background(cyberpunkTrack)
                    .border(switchColors.borderWidth, switchColors.border, resolved.controlTrackShape)
                    .padding(3.dp)
                    .testTag("skin_switch_cyberpunk"),
            ) {
                Box(
                    modifier = Modifier
                        .align(thumbAlignment)
                        .size(width = 18.dp, height = 16.dp)
                        .clip(resolved.controlThumbShape)
                        .background(switchColors.thumb),
                )
            }
        }

        SwitchControlStyle.ART_DECO_DIAMOND -> {
            // Art Deco architectural rule switch with rotated diamond thumb
            val geometry = resolveArtDecoDiamondSwitchGeometry(resolved.controlBorderWidth)
            val targetTrackBg = if (checked) resolved.controlTrackOn else resolved.controlTrackOff
            val animatedTrackBg by animateColorAsState(
                targetValue = targetTrackBg,
                animationSpec = toggleColorSpec,
                label = "skin_switch_artdeco_track",
            )
            val trackBg = if (motion.isMotionCollapsed) targetTrackBg else animatedTrackBg
            val thumbBg = if (checked) resolved.controlThumbOn else resolved.controlThumbOff
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = geometry.trackWidth, height = geometry.trackHeight)
                    .clip(resolved.controlTrackShape)
                    .background(trackBg)
                    .border(resolved.controlBorderWidth, if (checked) resolved.controlTrackOn else resolved.controlBorder, resolved.controlTrackShape)
                    .padding(horizontal = geometry.horizontalInset)
                    .testTag("skin_switch_artdeco"),
            ) {
                Box(
                    modifier = Modifier
                        .align(thumbAlignment)
                        .size(geometry.thumbRotatedBounds)
                        .testTag("skin_switch_artdeco_thumb"),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(geometry.thumbSide)
                            .rotate(45f)
                            .clip(RectangleShape)
                            .background(thumbBg),
                    )
                }
            }
        }

        SwitchControlStyle.EDITORIAL_RULE -> {
            // Press editorial switch with hairline rule framing and crisp square block thumb
            val targetTrackBg = if (checked) resolved.controlTrackOn else resolved.controlTrackOff
            val animatedTrackBg by animateColorAsState(
                targetValue = targetTrackBg,
                animationSpec = toggleColorSpec,
                label = "skin_switch_editorial_track",
            )
            val trackBg = if (motion.isMotionCollapsed) targetTrackBg else animatedTrackBg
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
                        .align(thumbAlignment)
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
            val animatedTrackFill by animateColorAsState(
                targetValue = colors.trackFill,
                animationSpec = toggleColorSpec,
                label = "skin_switch_orbital_track",
            )
            val orbitalTrackFill = if (motion.isMotionCollapsed) colors.trackFill else animatedTrackFill
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = 48.dp, height = 26.dp)
                    .clip(resolved.controlTrackShape)
                    .background(orbitalTrackFill)
                    .border(resolved.controlBorderWidth, colors.border, resolved.controlTrackShape)
                    .padding(3.dp)
                    .testTag("skin_switch_orbital"),
            ) {
                Box(
                    modifier = Modifier
                        .align(thumbAlignment)
                        .size(18.dp)
                        .clip(resolved.controlThumbShape)
                        .background(colors.thumbFill)
                        .border(resolveSkinControlBorderWidth(resolved), colors.thumbBorder, resolved.controlThumbShape),
                )
            }
        }

        SwitchControlStyle.COMPACT_CAPSULE -> {
            // Ultra-slim compact dock switch conserving horizontal chrome
            val targetTrackBg = if (checked) resolved.controlTrackOn else resolved.controlTrackOff
            val animatedTrackBg by animateColorAsState(
                targetValue = targetTrackBg,
                animationSpec = toggleColorSpec,
                label = "skin_switch_compact_track",
            )
            val trackBg = if (motion.isMotionCollapsed) targetTrackBg else animatedTrackBg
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
                        .align(thumbAlignment)
                        .size(16.dp)
                        .clip(resolved.controlThumbShape)
                        .background(thumbBg),
                )
            }
        }

        SwitchControlStyle.M3_EXPRESSIVE_PILL -> {
            // Bold M3 Expressive pill switch with concentric Material 3 cap geometry and pressed expansion
            val targetTrackBg = if (checked) resolved.controlTrackOn else resolved.controlTrackOff
            val animatedTrackBg by animateColorAsState(
                targetValue = targetTrackBg,
                animationSpec = toggleColorSpec,
                label = "skin_switch_m3_expressive_track",
            )
            val trackBg = if (motion.isMotionCollapsed) targetTrackBg else animatedTrackBg
            val thumbBg = if (checked) resolved.controlThumbOn else resolved.controlThumbOff
            val geometry = resolveM3ExpressiveSwitchGeometry(
                checked = checked,
                enabled = enabled,
                pressed = pressed,
                borderWidth = resolved.controlBorderWidth,
            )
            val animatedThumbSize by animateDpAsState(
                targetValue = geometry.thumbSize,
                animationSpec = toggleDpSpec,
                label = "skin_switch_m3_expressive_thumb_size",
            )
            val rawThumbSize = if (motion.isMotionCollapsed) geometry.thumbSize else animatedThumbSize
            val thumbSize = rawThumbSize.coerceIn(0.dp, geometry.maxThumbSize)
            val horizontalInset = resolveM3ExpressiveSwitchHorizontalInset(thumbSize, resolved.controlBorderWidth)
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(width = geometry.trackWidth, height = geometry.trackHeight)
                    .clip(resolved.controlTrackShape)
                    .background(trackBg)
                    .border(resolved.controlBorderWidth, if (checked) resolved.controlTrackOn else resolved.controlBorder, resolved.controlTrackShape)
                    .padding(horizontal = horizontalInset)
                    .testTag("skin_switch_m3_expressive"),
            ) {
                Box(
                    modifier = Modifier.align(thumbAlignment).size(thumbSize)
                        .clip(resolved.controlThumbShape).background(thumbBg)
                        .testTag("skin_switch_m3_expressive_thumb"),
                )
            }
        }

        SwitchControlStyle.DOCK_PILL -> {
            // Polished floating dock pill switch
            val targetTrackBg = if (checked) resolved.controlTrackOn else resolved.controlTrackOff
            val animatedTrackBg by animateColorAsState(
                targetValue = targetTrackBg,
                animationSpec = toggleColorSpec,
                label = "skin_switch_polished_track",
            )
            val trackBg = if (motion.isMotionCollapsed) targetTrackBg else animatedTrackBg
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
                        .align(thumbAlignment)
                        .size(18.dp)
                        .clip(resolved.controlThumbShape)
                        .background(thumbBg),
                )
            }
        }
    }
}

@Composable
private fun FrostedGlassSwitchIndicator(
    checked: Boolean,
    disabledAlpha: Float,
    thumbAlignment: Alignment,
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
            .border(resolveSkinControlBorderWidth(resolved, 1.5.dp), colors.trackBorderColor, pillShape)
    }
    val thumbModifier = Modifier
        .size(20.dp)
        .clip(CircleShape)
        .background(colors.thumbFillColor)
        .border(resolveSkinControlBorderWidth(resolved), colors.thumbBorderColor, CircleShape)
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
                .align(thumbAlignment)
                .then(thumbModifier),
        )
    }
}
