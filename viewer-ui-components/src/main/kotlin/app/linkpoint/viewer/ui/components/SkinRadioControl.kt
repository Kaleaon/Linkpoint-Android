package app.linkpoint.viewer.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.MacAquaAccessibilityPolicy
import app.linkpoint.viewer.theme.RadioControlStyle
import app.linkpoint.viewer.theme.ResolvedLook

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
            drawBorder = resolved.shouldDrawInteractiveBorder(),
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
            val lcarsRadioColors = resolveLcarsRadioColors(
                look = resolved,
                colorScheme = cs,
                stateTokens = stateTokens,
                selected = selected,
                enabled = enabled,
            )
            Box(
                modifier = modifier
                    .size(width = 24.dp, height = 14.dp)
                    .clip(pillShape)
                    .background(lcarsRadioColors.ringFill)
                    .border(resolved.controlBorderWidth, lcarsRadioColors.border, pillShape)
                    .testTag("skin_radio_lcars"),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    Box(
                        modifier = Modifier
                            .size(width = 10.dp, height = 6.dp)
                            .clip(resolved.controlThumbShape)
                            .background(lcarsRadioColors.indicatorFill)
                            .testTag("skin_radio_lcars_indicator"),
                    )
                }
            }
        }

        RadioControlStyle.STARGATE_CHAMFER -> {
            val shape = ChamferedCornerShape(5.dp)
            val stargateRadioColors = resolveStargateRadioColors(
                colorScheme = cs,
                stateTokens = stateTokens,
                selected = selected,
                chromeFloor = resolved.chromeFloor,
            )
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(shape)
                    .border(resolveSkinControlBorderWidth(resolved, 1.5.dp), stargateRadioColors.ringBorder, shape)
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
                    .clip(CircleShape)
                    .background(cs.background)
                    .circularSunkenBevel(thickness = retroBevel.thickness)
                    .testTag("skin_radio_winamp"),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) {
                    val dotColor = ColorContrast.ensureMinContrast(cs.primary, cs.background, resolved.chromeFloor)
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                            .testTag("skin_radio_winamp_dot"),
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
                                .border(resolveSkinControlBorderWidth(resolved), aquaColors.unselectedBorder, CircleShape)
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
                    .border(resolveSkinControlBorderWidth(resolved, 2.dp), colors.ringBorder, CircleShape)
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
                        .border(resolveSkinControlBorderWidth(resolved, 1.5.dp), colors.border),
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
                    .border(resolveSkinControlBorderWidth(resolved, 1.5.dp), colors.ringBorder, CircleShape)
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
                    .border(resolveSwissControlBorderWidth(resolved), resolved.controlBorder, RectangleShape)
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
            val highContrast = LocalHighContrastEnabled.current || resolved.highContrast
            val borderWidth = if (highContrast) {
                resolved.controlBorderWidth.coerceAtLeast(2.dp)
            } else {
                resolved.controlBorderWidth
            }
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
                    .clip(CircleShape)
                    .background(cs.surfaceContainerLowest)
                    .then(
                        if (highContrast) {
                            Modifier
                        } else {
                            Modifier
                                .background(skeuomorphRecessedWellBrush(recessedLighting))
                                .circularSunkenBevel(thickness = 1.5.dp)
                        },
                    )
                    .border(
                        borderWidth,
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
                    val pipModifier = if (highContrast) {
                        Modifier.background(resolved.controlTrackOn)
                    } else {
                        val pipBrush = Brush.verticalGradient(
                            listOf(
                                ColorContrast.blend(resolved.controlTrackOn, resolved.controlThumbOn, 0.25f),
                                resolved.controlTrackOn,
                            ),
                        )
                        Modifier.background(pipBrush)
                    }
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .then(pipModifier),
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

        RadioControlStyle.M3_EXPRESSIVE_RING -> M3ExpressiveRadioIndicator(
            selected = selected,
            disabledAlpha = disabledAlpha,
            resolved = resolved,
            modifier = modifier,
        )

        RadioControlStyle.DOCK_RING -> {
            val ringShape = resolved.radioShape
            Box(
                modifier = modifier
                    .alpha(disabledAlpha)
                    .size(20.dp)
                    .clip(ringShape)
                    .border(
                        width = resolved.controlBorderWidth.coerceAtLeast(if (selected) 2.dp else 1.5.dp),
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

@Composable
private fun M3ExpressiveRadioIndicator(
    selected: Boolean,
    disabledAlpha: Float,
    resolved: ResolvedLook,
    modifier: Modifier,
) {
    val ringShape = resolved.radioShape
    val motion = rememberEffectiveLinkpointMotion()
    val toggleColorSpec = remember(motion) { motion.toggleSlideSpec<Color>() }
    val toggleFloatSpec = remember(motion) { motion.toggleSlideSpec<Float>() }
    val targetBorderColor = if (selected) resolved.controlTrackOn else resolved.controlBorder
    val animatedBorderColor by animateColorAsState(
        targetValue = targetBorderColor,
        animationSpec = toggleColorSpec,
        label = "skin_radio_m3_expressive_border",
    )
    val borderColor = if (motion.isMotionCollapsed) targetBorderColor else animatedBorderColor
    val targetDotScale = if (selected) 1f else 0f
    val animatedDotScale by animateFloatAsState(
        targetValue = targetDotScale,
        animationSpec = toggleFloatSpec,
        label = "skin_radio_m3_expressive_dot_scale",
    )
    val dotScale = if (motion.isMotionCollapsed) targetDotScale else animatedDotScale
    Box(
        modifier = modifier
            .alpha(disabledAlpha)
            .size(22.dp)
            .clip(ringShape)
            .border(
                width = resolveSkinControlBorderWidth(resolved, 2.dp),
                color = borderColor,
                shape = ringShape,
            )
            .testTag("skin_radio_m3_expressive"),
        contentAlignment = Alignment.Center,
    ) {
        if (dotScale > 0.01f) {
            Box(
                modifier = Modifier
                    .size(11.dp)
                    .graphicsLayer {
                        val clampedScale = dotScale.coerceAtLeast(0f)
                        scaleX = clampedScale
                        scaleY = clampedScale
                        alpha = dotScale.coerceIn(0f, 1f)
                    }
                    .clip(resolved.controlThumbShape)
                    .background(resolved.controlTrackOn)
                    .testTag("skin_radio_m3_expressive_dot"),
            )
        }
    }
}
