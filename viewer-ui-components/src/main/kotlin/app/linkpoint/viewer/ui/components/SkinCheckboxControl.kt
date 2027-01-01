package app.linkpoint.viewer.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CheckboxControlStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.ResolvedLook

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
            drawBorder = resolved.shouldDrawInteractiveBorder(),
        ),
        stateTokens = stateTokens,
    )
}

fun resolveTerminalCheckboxForegroundColor(
    look: ResolvedLook,
    colorScheme: ColorScheme,
): Color = ColorContrast.bestOnColor(colorScheme.primary, colorScheme.onPrimary, colorScheme.background, look.textFloor)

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
                    val fg = resolveTerminalCheckboxForegroundColor(look = resolved, colorScheme = cs)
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
                    .border(resolveSkinControlBorderWidth(resolved, 2.dp), if (checked) cs.primary else cs.onSurface, RectangleShape)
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
            val lcarsCheckboxColors = resolveLcarsCheckboxColors(
                look = resolved,
                colorScheme = cs,
                stateTokens = stateTokens,
                checked = checked,
                enabled = enabled,
            )
            Box(
                modifier = modifier
                    .size(width = 24.dp, height = 18.dp)
                    .clip(boxShape)
                    .background(lcarsCheckboxColors.boxFill)
                    .border(resolved.controlBorderWidth, lcarsCheckboxColors.border, boxShape)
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
            val stargateCheckboxColors = resolveStargateCheckboxColors(
                colorScheme = cs,
                stateTokens = stateTokens,
                checked = checked,
                textFloor = resolved.textFloor,
                chromeFloor = resolved.chromeFloor,
            )
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(shape)
                    .background(stargateCheckboxColors.boxFill)
                    .border(resolveSkinControlBorderWidth(resolved, 1.25.dp), stargateCheckboxColors.border, shape)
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
                    .retroBevelChrome(
                        tokens = retroBevel,
                        polarity = RetroBevelPolarity.SUNKEN,
                        compact = true,
                    )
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
                    .retroBevelChrome(
                        tokens = retroBevel,
                        polarity = RetroBevelPolarity.SUNKEN,
                    )
                    .background(cs.background)
                    .testTag("skin_checkbox_winamp"),
                contentAlignment = Alignment.Center,
            ) {
                if (checked) {
                    val checkTint = ColorContrast.ensureMinContrast(cs.primary, cs.background, resolved.chromeFloor)
                    Icon(
                        LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        tint = checkTint,
                        modifier = Modifier
                            .size(13.dp)
                            .testTag("skin_checkbox_winamp_check"),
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
                                .border(resolveSkinControlBorderWidth(resolved), aquaColors.uncheckedBorder, resolved.checkboxShape)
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
                    .border(resolveSkinControlBorderWidth(resolved, 1.5.dp), colors.borderColor, boxShape)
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
                        .border(resolveSkinControlBorderWidth(resolved, 1.5.dp), colors.border),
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
                    .border(resolveSkinControlBorderWidth(resolved, 1.5.dp), colors.border, resolved.checkboxShape)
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
                    .border(resolveSwissControlBorderWidth(resolved), borderColor, RectangleShape)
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
            val highContrast = LocalHighContrastEnabled.current || resolved.highContrast
            val borderWidth = if (highContrast) {
                resolved.controlBorderWidth.coerceAtLeast(2.dp)
            } else {
                resolved.controlBorderWidth.coerceAtLeast(1.5.dp)
            }
            val wellShape = resolved.checkboxShape
            val wellBaseFill = if (checked) resolved.controlTrackOn else cs.surfaceContainerLowest
            val recessedLighting = resolveSkeuomorphRecessedLighting(
                isLight = lp.isLight,
                scrim = cs.scrim,
                surfaceContainerLowest = cs.surfaceContainerLowest,
                specularHighlight = lp.specularHighlight,
                highContrast = highContrast,
                enabled = enabled,
            )
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(wellShape)
                    .background(wellBaseFill)
                    .then(
                        if (highContrast) {
                            Modifier
                        } else {
                            Modifier.background(skeuomorphRecessedWellBrush(recessedLighting))
                        },
                    )
                    .border(borderWidth, if (checked) resolved.controlTrackOn else resolved.controlBorder, wellShape)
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

        CheckboxControlStyle.M3_EXPRESSIVE_BOX -> M3ExpressiveCheckboxIndicator(
            checked = checked,
            disabledAlpha = disabledAlpha,
            resolved = resolved,
            modifier = modifier,
        )

        CheckboxControlStyle.DOCK_ROUNDED -> {
            val boxShape = resolved.checkboxShape
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(boxShape)
                    .background(if (checked) resolved.controlTrackOn else Color.Transparent)
                    .border(resolved.controlBorderWidth.coerceAtLeast(1.5.dp), if (checked) resolved.controlTrackOn else resolved.controlBorder, boxShape)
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

@Composable
private fun M3ExpressiveCheckboxIndicator(
    checked: Boolean,
    disabledAlpha: Float,
    resolved: ResolvedLook,
    modifier: Modifier,
) {
    val boxShape = resolved.checkboxShape
    val motion = rememberEffectiveLinkpointMotion()
    val toggleColorSpec = remember(motion) { motion.toggleSlideSpec<Color>() }
    val pressFloatSpec = remember(motion) { motion.pressSpec<Float>() }
    val targetFill = if (checked) resolved.controlTrackOn else Color.Transparent
    val animatedFill by animateColorAsState(
        targetValue = targetFill,
        animationSpec = toggleColorSpec,
        label = "skin_checkbox_m3_expressive_fill",
    )
    val fill = if (motion.isMotionCollapsed) targetFill else animatedFill
    val targetBorder = if (checked) resolved.controlTrackOn else resolved.controlBorder
    val animatedBorder by animateColorAsState(
        targetValue = targetBorder,
        animationSpec = toggleColorSpec,
        label = "skin_checkbox_m3_expressive_border",
    )
    val border = if (motion.isMotionCollapsed) targetBorder else animatedBorder
    val targetCheckScale = if (checked) 1f else 0f
    val animatedCheckScale by animateFloatAsState(
        targetValue = targetCheckScale,
        animationSpec = pressFloatSpec,
        label = "skin_checkbox_m3_expressive_check_scale",
    )
    val checkScale = if (motion.isMotionCollapsed) targetCheckScale else animatedCheckScale
    Box(
        modifier = modifier
            .alpha(disabledAlpha)
            .size(22.dp)
            .clip(boxShape)
            .background(fill)
            .border(resolveSkinControlBorderWidth(resolved, 2.dp), border, boxShape)
            .testTag("skin_checkbox_m3_expressive"),
        contentAlignment = Alignment.Center,
    ) {
        if (checkScale > 0.01f) {
            Icon(
                LinkpointIcons.Status.Confirm,
                contentDescription = null,
                tint = resolved.controlThumbOn,
                modifier = Modifier
                    .size(15.dp)
                    .graphicsLayer {
                        val clampedScale = checkScale.coerceAtLeast(0f)
                        scaleX = clampedScale
                        scaleY = clampedScale
                        alpha = checkScale.coerceIn(0f, 1f)
                    }
                    .testTag("skin_checkbox_m3_expressive_check"),
            )
        }
    }
}
