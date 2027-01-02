package app.linkpoint.viewer.ui.components

import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.RetroControlBevelTokens
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.computeInsetFocusOutline
import app.linkpoint.viewer.theme.hudDisabledOverlaySurface

/**
 * Contrast-verified error, disabled, and selected state tokens derived from [ResolvedLook]
 * and Material 3 [ColorScheme].
 *
 * Pure Kotlin / Compose Color math with zero Android framework calls so it can be
 * exhaustively unit-tested across all 64 palettes × 21 layout packs on the JVM.
 */
data class ThemedControlStateTokens(
    val errorContainerColor: Color,
    val errorBorderColor: Color,
    val errorLabelColor: Color,
    val errorTextColor: Color,
    val errorPlaceholderColor: Color,
    val errorLeadingIconColor: Color,
    val errorTrailingIconColor: Color,
    val errorSupportingTextColor: Color,
    val errorCursorColor: Color,
    val disabledContainerColor: Color,
    val disabledBorderColor: Color,
    val disabledLabelColor: Color,
    val disabledTextColor: Color,
    val disabledPlaceholderColor: Color,
    val disabledLeadingIconColor: Color,
    val disabledTrailingIconColor: Color,
    val disabledSupportingTextColor: Color,
    val dropdownSelectedContainerColor: Color,
    val dropdownSelectedContentColor: Color,
    val dropdownSelectedIconColor: Color,
    val dropdownUnselectedContentColor: Color,
    val dropdownDisabledContentColor: Color,
    val dropdownSelectedDisabledContentColor: Color,
    val buttonPrimaryDisabledContainerColor: Color,
    val buttonPrimaryDisabledContentColor: Color,
    val buttonTonalDisabledContainerColor: Color,
    val buttonTonalDisabledContentColor: Color,
    val buttonOutlinedDisabledContainerColor: Color,
    val buttonOutlinedDisabledContentColor: Color,
    val buttonOutlinedDisabledBorderColor: Color,
    val buttonTextDisabledContainerColor: Color,
    val buttonTextDisabledContentColor: Color,
    val iconButtonDisabledContainerColor: Color,
    val iconButtonDisabledContentColor: Color,
    val filledTonalIconButtonDisabledContainerColor: Color,
    val filledTonalIconButtonDisabledContentColor: Color,
    val chipDisabledContainerColor: Color,
    val chipDisabledContentColor: Color,
    val chipDisabledBorderColor: Color,
    val chipDisabledSelectedContainerColor: Color,
    val chipDisabledSelectedContentColor: Color,
    val chipDisabledSelectedBorderColor: Color,
    val hudDisabledContainerColor: Color,
    val hudDisabledContentColor: Color,
    val hudDisabledBorderColor: Color,
    val destructiveDisabledContentColor: Color,
    val destructiveDisabledBorderColor: Color,
    val listRowDisabledTitleColor: Color,
    val listRowDisabledIconColor: Color,
    val switchUncheckedAccentBorderColor: Color,
    val switchUncheckedLedIndicatorColor: Color,
    val switchUncheckedOutlineColor: Color,
    val switchUncheckedTrackColor: Color,
    val radioUnselectedAccentBorderColor: Color,
    val sliderUnfilledSegmentBorderColor: Color,
    val hoveredSurfaceOverlayColor: Color,
    val pressedSurfaceOverlayColor: Color,
    val draggedSurfaceOverlayColor: Color,
    val hoveredBorderColor: Color,
    val pressedBorderColor: Color,
    val draggedBorderColor: Color,
    val dragElevationDelta: Dp = DRAG_ELEVATION_DELTA,
    val disabledAlpha: Float = DISABLED_ALPHA,
    /** True when these tokens were resolved under system high contrast. */
    val highContrast: Boolean = false,
) {
    companion object {
        /**
         * Shared disabled opacity aligned with [SkinSwitchIndicator], [SkinCheckboxIndicator],
         * and [SkinRadioIndicator] so disabled controls and custom clickable rows dim consistently
         * while staying legible on dark, light, high-contrast, and translucent layout packs.
         */
        const val DISABLED_ALPHA: Float = 0.45f
        const val HIGH_CONTRAST_DISABLED_ALPHA: Float = 0.65f

        /** Shared state-layer overlay alphas for pointer hover, active press, and drag feedback. */
        const val HOVER_OVERLAY_ALPHA: Float = 0.10f
        const val PRESSED_OVERLAY_ALPHA: Float = 0.16f
        const val DRAGGED_OVERLAY_ALPHA: Float = 0.20f

        /** Subtle elevation lift applied to floating windows while moving or resizing. */
        val DRAG_ELEVATION_DELTA: Dp = 6.dp

        const val HIGH_CONTRAST_TEXT_FLOOR: Double = 7.0
        const val HIGH_CONTRAST_CHROME_FLOOR: Double = 4.5
        const val DISABLED_BORDER_MIN_CONTRAST: Double = 2.0
        private const val DROPDOWN_SELECTED_MIN_CONTRAST: Double = 1.15

        private fun opaqueOverSurface(color: Color, surfaceOpaque: Color): Color = if (color.alpha < 1f) {
            ColorContrast.blend(surfaceOpaque, color, color.alpha)
        } else {
            color.copy(alpha = 1f)
        }

        fun resolve(
            look: ResolvedLook,
            colorScheme: ColorScheme,
            trackFill: Color? = null,
            highContrast: Boolean = look.highContrast,
            frostedBackdrop: Boolean = false,
            isLight: Boolean = look.isLight,
            specularHighlight: Color = look.specularHighlight,
            glassEnabled: Boolean = true,
        ): ThemedControlStateTokens {
            val textFloor = ColorContrast.textFloor(highContrast)
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            val disabledBorderFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else DISABLED_BORDER_MIN_CONTRAST
            val disabledContentFloor = ColorContrast.chromeFloor(highContrast)
            val resolvedDisabledAlpha = if (highContrast) HIGH_CONTRAST_DISABLED_ALPHA else DISABLED_ALPHA
            val surfaceOpaque = colorScheme.surface.copy(alpha = 1f)
            val cardSurfaceOpaque = opaqueOverSurface(look.cardSurface, surfaceOpaque)
            val frostedBackdropEnvelope = if (frostedBackdrop) {
                val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
                val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
                val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
                ColorContrast.frostedControlCompositeEnvelope(
                    baseSurface = look.cardContrastSurface,
                    alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                    highlight = specularHighlight,
                    isLight = isLight,
                    refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                    overlayColor = overlayColor,
                    overlayOpacity = overlayOpacity,
                    overlayBlendMode = overlayBlendMode,
                    minTextContrast = textFloor,
                )
            } else {
                emptyList()
            }
            val cardBackdrops = if (look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN) {
                look.contrastBackdropsFor(
                    baseSurface = cardSurfaceOpaque,
                    colorScheme = colorScheme,
                    highContrast = highContrast,
                    specularHighlight = specularHighlight,
                    extraAquaPorcelainBackdrops = look.aquaPorcelainCardEnvelope,
                )
            } else {
                listOf(cardSurfaceOpaque)
            }
            val cardAndSurfaceBackgrounds = (cardBackdrops + surfaceOpaque + frostedBackdropEnvelope).distinct()

            // Text field error tokens: keep the themed inputContainer fill and ensure contrast.
            val errorContainerColor = if (look.inputContainer.alpha < 1f) {
                ColorContrast.blend(cardSurfaceOpaque, look.inputContainer, look.inputContainer.alpha)
            } else {
                look.inputContainer
            }
            val errorBorderColor = ColorContrast.ensureMinContrast(
                fg = colorScheme.error,
                bg = errorContainerColor,
                minRatio = chromeFloor,
            )
            val errorLabelColor = ColorContrast.ensureMinContrast(
                fg = colorScheme.error,
                bg = errorContainerColor,
                minRatio = textFloor,
            )
            val errorTextColor = ColorContrast.ensureMinContrast(
                fg = look.inputTextColor,
                bg = errorContainerColor,
                minRatio = textFloor,
            )
            val errorPlaceholderColor = ColorContrast.ensureMinContrast(
                fg = look.inputPlaceholderColor,
                bg = errorContainerColor,
                minRatio = textFloor,
            )
            val errorSupportingTextColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = colorScheme.error,
                backgrounds = cardAndSurfaceBackgrounds,
                minRatio = textFloor,
            )

            // Text field disabled tokens: keep a non-transparent muted fill and legible content.
            val disabledContainerColor = ColorContrast.blend(
                errorContainerColor,
                colorScheme.surfaceVariant.copy(alpha = 1f),
                0.25f,
            )
            val disabledBorderColor = ColorContrast.ensureMinContrast(
                fg = ColorContrast.blend(look.inputUnfocusedBorder, disabledContainerColor, 0.30f),
                bg = disabledContainerColor,
                minRatio = disabledBorderFloor,
            )
            val disabledTextColor = ColorContrast.ensureMinContrast(
                fg = ColorContrast.blend(look.inputTextColor, disabledContainerColor, 0.32f),
                bg = disabledContainerColor,
                minRatio = disabledContentFloor,
            )
            val disabledPlaceholderColor = ColorContrast.ensureMinContrast(
                fg = ColorContrast.blend(look.inputPlaceholderColor, disabledContainerColor, 0.32f),
                bg = disabledContainerColor,
                minRatio = disabledContentFloor,
            )
            val disabledSupportingTextColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.onSurfaceVariant, surfaceOpaque, 0.30f),
                backgrounds = cardAndSurfaceBackgrounds,
                minRatio = disabledContentFloor,
            )

            // Dropdown item selection & disabled tokens over look.panelSurface.
            val dropdownBaseSurface = if (look.panelSurface.alpha < 1f) {
                ColorContrast.blend(surfaceOpaque, look.panelSurface, look.panelSurface.alpha)
            } else {
                look.panelSurface.copy(alpha = 1f)
            }
            val primaryContainerTint = ColorContrast.blend(
                dropdownBaseSurface,
                colorScheme.primaryContainer.copy(alpha = 1f),
                0.65f,
            )
            val rawDropdownSelectedContainerColor =
                if (ColorContrast.contrastRatio(primaryContainerTint, dropdownBaseSurface) >= DROPDOWN_SELECTED_MIN_CONTRAST) {
                    primaryContainerTint
                } else {
                    val primaryTint = ColorContrast.blend(
                        dropdownBaseSurface,
                        colorScheme.primary.copy(alpha = 1f),
                        0.24f,
                    )
                    if (ColorContrast.contrastRatio(primaryTint, dropdownBaseSurface) >= DROPDOWN_SELECTED_MIN_CONTRAST) {
                        primaryTint
                    } else {
                        ColorContrast.ensureMinContrast(
                            fg = primaryTint,
                            bg = dropdownBaseSurface,
                            minRatio = DROPDOWN_SELECTED_MIN_CONTRAST,
                        )
                    }
                }
            val dropdownSelectedContainerColor = if (highContrast) {
                val maxPossible = maxOf(
                    ColorContrast.contrastRatio(ColorContrast.WHITE, rawDropdownSelectedContainerColor),
                    ColorContrast.contrastRatio(ColorContrast.BLACK, rawDropdownSelectedContainerColor),
                )
                if (maxPossible >= textFloor) {
                    rawDropdownSelectedContainerColor
                } else {
                    val contrastTarget = if (ColorContrast.relativeLuminance(dropdownBaseSurface) < 0.35) {
                        ColorContrast.WHITE
                    } else {
                        ColorContrast.BLACK
                    }
                    ColorContrast.ensureMinContrast(
                        fg = rawDropdownSelectedContainerColor,
                        bg = contrastTarget,
                        minRatio = textFloor,
                    )
                }
            } else {
                rawDropdownSelectedContainerColor
            }
            val dropdownSelectedContentColor = ColorContrast.bestOnColor(
                container = dropdownSelectedContainerColor,
                preferred = colorScheme.onPrimaryContainer,
                alternate = colorScheme.onSurface,
                minRatio = textFloor,
            )
            val dropdownSelectedIconColor = ColorContrast.bestOnColor(
                container = dropdownSelectedContainerColor,
                preferred = colorScheme.primary,
                alternate = dropdownSelectedContentColor,
                minRatio = chromeFloor,
            )
            val dropdownUnselectedContentColor = if (frostedBackdropEnvelope.isEmpty()) {
                ColorContrast.bestOnColor(
                    container = dropdownBaseSurface,
                    preferred = colorScheme.onSurface,
                    alternate = null,
                    minRatio = textFloor,
                )
            } else {
                ColorContrast.ensureMinContrastAgainstAll(
                    fg = colorScheme.onSurface,
                    backgrounds = listOf(dropdownBaseSurface) + frostedBackdropEnvelope,
                    minRatio = textFloor,
                )
            }
            val dropdownDisabledContentColor = if (frostedBackdropEnvelope.isEmpty()) {
                ColorContrast.ensureMinContrast(
                    fg = ColorContrast.blend(dropdownUnselectedContentColor, dropdownBaseSurface, 0.35f),
                    bg = dropdownBaseSurface,
                    minRatio = disabledContentFloor,
                )
            } else {
                ColorContrast.ensureMinContrastAgainstAll(
                    fg = ColorContrast.blend(dropdownUnselectedContentColor, dropdownBaseSurface, 0.35f),
                    backgrounds = listOf(dropdownBaseSurface) + frostedBackdropEnvelope,
                    minRatio = disabledContentFloor,
                )
            }
            val dropdownSelectedDisabledContentColor = ColorContrast.ensureMinContrast(
                fg = ColorContrast.blend(dropdownSelectedContentColor, dropdownSelectedContainerColor, 0.35f),
                bg = dropdownSelectedContainerColor,
                minRatio = disabledContentFloor,
            )

            // Button disabled tokens across PRIMARY, TONAL, OUTLINED, and TEXT variants.
            val primaryBaseContainer = if (look.primaryButtonContainer.alpha < 1f) {
                ColorContrast.blend(cardSurfaceOpaque, look.primaryButtonContainer, look.primaryButtonContainer.alpha)
            } else {
                look.primaryButtonContainer.copy(alpha = 1f)
            }
            val buttonPrimaryDisabledContainerColor = ColorContrast.blend(
                cardSurfaceOpaque,
                primaryBaseContainer,
                resolvedDisabledAlpha,
            )
            val buttonPrimaryDisabledContentColor = ColorContrast.ensureMinContrast(
                fg = ColorContrast.blend(look.primaryButtonContent, buttonPrimaryDisabledContainerColor, 0.32f),
                bg = buttonPrimaryDisabledContainerColor,
                minRatio = disabledContentFloor,
            )

            val tonalBaseContainer = if (look.tonalButtonContainer.alpha < 1f) {
                ColorContrast.blend(cardSurfaceOpaque, look.tonalButtonContainer, look.tonalButtonContainer.alpha)
            } else {
                look.tonalButtonContainer.copy(alpha = 1f)
            }
            val buttonTonalDisabledContainerColor = ColorContrast.blend(
                cardSurfaceOpaque,
                tonalBaseContainer,
                resolvedDisabledAlpha,
            )
            val buttonTonalDisabledContentColor = ColorContrast.ensureMinContrast(
                fg = ColorContrast.blend(look.tonalButtonContent, buttonTonalDisabledContainerColor, 0.32f),
                bg = buttonTonalDisabledContainerColor,
                minRatio = disabledContentFloor,
            )

            val buttonOutlinedDisabledContainerColor = Color.Transparent
            val buttonOutlinedDisabledContentColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(look.outlinedButtonContent, surfaceOpaque, 0.32f),
                backgrounds = cardAndSurfaceBackgrounds,
                minRatio = disabledContentFloor,
            )
            val buttonOutlinedDisabledBorderColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(look.outlinedButtonBorder, surfaceOpaque, 0.35f),
                backgrounds = cardAndSurfaceBackgrounds,
                minRatio = disabledBorderFloor,
            )

            val buttonTextDisabledContainerColor = Color.Transparent
            val buttonTextDisabledContentColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(look.textButtonContent, surfaceOpaque, 0.32f),
                backgrounds = cardAndSurfaceBackgrounds,
                minRatio = disabledContentFloor,
            )

            // Icon button disabled tokens for standard and filled tonal icon buttons.
            val surfaceContainerOpaque = opaqueOverSurface(colorScheme.surfaceContainer, surfaceOpaque)
            val surfaceContainerHighOpaque = opaqueOverSurface(colorScheme.surfaceContainerHigh, surfaceOpaque)
            val iconButtonDisabledContainerColor = Color.Transparent
            val iconButtonBackdrops = if (look.surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN) {
                (
                    cardBackdrops +
                        surfaceOpaque +
                        look.contrastBackdropsFor(
                            baseSurface = surfaceContainerOpaque,
                            colorScheme = colorScheme,
                            highContrast = highContrast,
                            specularHighlight = specularHighlight,
                        ) +
                        look.contrastBackdropsFor(
                            baseSurface = surfaceContainerHighOpaque,
                            colorScheme = colorScheme,
                            highContrast = highContrast,
                            specularHighlight = specularHighlight,
                        ) +
                        frostedBackdropEnvelope
                    ).distinct()
            } else {
                listOf(
                    cardSurfaceOpaque,
                    surfaceOpaque,
                    surfaceContainerOpaque,
                    surfaceContainerHighOpaque,
                ) + frostedBackdropEnvelope
            }
            val iconButtonDisabledContentColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.onSurface, surfaceOpaque, 0.32f),
                backgrounds = iconButtonBackdrops,
                minRatio = disabledContentFloor,
            )
            val filledTonalIconButtonBaseContainer = opaqueOverSurface(
                colorScheme.secondaryContainer,
                cardSurfaceOpaque,
            )
            val filledTonalIconButtonDisabledContainerColor = ColorContrast.blend(
                cardSurfaceOpaque,
                filledTonalIconButtonBaseContainer,
                resolvedDisabledAlpha,
            )
            val filledTonalIconButtonDisabledContentColor = ColorContrast.ensureMinContrast(
                fg = ColorContrast.blend(
                    colorScheme.onSecondaryContainer,
                    filledTonalIconButtonDisabledContainerColor,
                    0.32f,
                ),
                bg = filledTonalIconButtonDisabledContainerColor,
                minRatio = disabledContentFloor,
            )

            // Chip disabled tokens for inactive and selected states.
            val chipInactiveBaseContainer = if (look.chipInactiveContainer.alpha < 1f) {
                ColorContrast.blend(cardSurfaceOpaque, look.chipInactiveContainer, look.chipInactiveContainer.alpha)
            } else {
                look.chipInactiveContainer.copy(alpha = 1f)
            }
            val chipDisabledContainerColor = ColorContrast.blend(
                cardSurfaceOpaque,
                chipInactiveBaseContainer,
                resolvedDisabledAlpha,
            )
            val chipDisabledContentColor = ColorContrast.ensureMinContrast(
                fg = ColorContrast.blend(look.chipInactiveContent, chipDisabledContainerColor, 0.32f),
                bg = chipDisabledContainerColor,
                minRatio = disabledContentFloor,
            )
            val chipDisabledBorderColor = ColorContrast.ensureMinContrast(
                fg = ColorContrast.blend(look.chipBorderColor, chipDisabledContainerColor, 0.35f),
                bg = chipDisabledContainerColor,
                minRatio = disabledBorderFloor,
            )

            val chipActiveBaseContainer = if (look.chipActiveContainer.alpha < 1f) {
                ColorContrast.blend(cardSurfaceOpaque, look.chipActiveContainer, look.chipActiveContainer.alpha)
            } else {
                look.chipActiveContainer.copy(alpha = 1f)
            }
            val chipDisabledSelectedContainerColor = ColorContrast.blend(
                cardSurfaceOpaque,
                chipActiveBaseContainer,
                resolvedDisabledAlpha,
            )
            val chipDisabledSelectedContentColor = ColorContrast.ensureMinContrast(
                fg = ColorContrast.blend(look.chipActiveContent, chipDisabledSelectedContainerColor, 0.32f),
                bg = chipDisabledSelectedContainerColor,
                minRatio = disabledContentFloor,
            )
            val chipDisabledSelectedBorderColor = ColorContrast.ensureMinContrast(
                fg = ColorContrast.blend(chipActiveBaseContainer, chipDisabledSelectedContainerColor, 0.35f),
                bg = chipDisabledSelectedContainerColor,
                minRatio = disabledBorderFloor,
            )

            // Live 3D HUD disabled tokens: keep container opacity >= look.hudOverlaySurfaceAlpha
            // and clamp opaque content/border colors against composited containers over #000000,
            // #B8DCFF, #FFFFFF scene backdrops and the opaque fallback.
            val hudDisabledBase = ColorContrast.blend(
                opaqueOverSurface(colorScheme.surfaceContainerLow, surfaceOpaque),
                opaqueOverSurface(colorScheme.surfaceVariant, surfaceOpaque),
                0.25f,
            )
            val hudDisabledContainerColor = colorScheme.hudDisabledOverlaySurface(
                look = look,
                baseColor = hudDisabledBase,
                glassEnabled = glassEnabled,
            )
            val hudSceneBackdrops = listOf(
                Color(red = 0f, green = 0f, blue = 0f, alpha = 1f),
                Color(red = 184f / 255f, green = 220f / 255f, blue = 1f, alpha = 1f),
                Color(red = 1f, green = 1f, blue = 1f, alpha = 1f),
            )
            val hudDisabledCompositedBackgrounds = hudSceneBackdrops.map { backdrop ->
                ColorContrast.compositeOver(hudDisabledContainerColor, backdrop)
            } + hudDisabledBase
            val hudDisabledContentColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.onSurface, hudDisabledBase, 0.32f),
                backgrounds = hudDisabledCompositedBackgrounds,
                minRatio = disabledContentFloor,
            )
            val hudDisabledBorderColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.outlineVariant, hudDisabledBase, 0.35f),
                backgrounds = hudDisabledCompositedBackgrounds,
                minRatio = disabledBorderFloor,
            )

            // Destructive disabled tokens for outlined/text buttons and menu items.
            val destructiveDisabledContentColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.error, surfaceOpaque, 0.35f),
                backgrounds = listOf(cardSurfaceOpaque, surfaceOpaque, dropdownBaseSurface) + frostedBackdropEnvelope,
                minRatio = disabledContentFloor,
            )
            val destructiveDisabledBorderColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.error, surfaceOpaque, 0.40f),
                backgrounds = cardAndSurfaceBackgrounds,
                minRatio = disabledBorderFloor,
            )

            // List row disabled titles and icons across panel, card, and container surfaces.
            val listRowDisabledBackgrounds = listOf(
                surfaceOpaque,
                cardSurfaceOpaque,
                dropdownBaseSurface,
                surfaceContainerOpaque,
                surfaceContainerHighOpaque,
            )
            val listRowDisabledCalibratedBackgrounds = listRowDisabledBackgrounds + frostedBackdropEnvelope
            val listRowDisabledTitleColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.onSurface, surfaceOpaque, 0.32f),
                backgrounds = listRowDisabledCalibratedBackgrounds,
                minRatio = disabledContentFloor,
            )
            val listRowDisabledIconColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.onSurfaceVariant, surfaceOpaque, 0.32f),
                backgrounds = listRowDisabledCalibratedBackgrounds,
                minRatio = disabledContentFloor,
            )

            // Active-inactive control boundary tokens: opaque, muted toward surface, and clamped
            // to WCAG 2.1 SC 1.4.11 (>= 3.0:1, or >= 4.5:1 in high contrast) against all adjacent control backgrounds.
            val activeInactiveControlBackgrounds = listOfNotNull(
                surfaceOpaque,
                opaqueOverSurface(colorScheme.surfaceContainer, surfaceOpaque),
                opaqueOverSurface(colorScheme.surfaceContainerHigh, surfaceOpaque),
                opaqueOverSurface(look.cardContrastSurface, surfaceOpaque),
                opaqueOverSurface(colorScheme.background, surfaceOpaque),
                trackFill?.let { opaqueOverSurface(it, surfaceOpaque) },
            ) + frostedBackdropEnvelope
            val uncheckedColors = resolveUncheckedControlColors(
                colorScheme = colorScheme,
                surfaceOpaque = surfaceOpaque,
                backgrounds = activeInactiveControlBackgrounds,
                chromeFloor = chromeFloor,
            )
            val pointerColors = resolveInteractivePointerStateColors(
                colorScheme = colorScheme,
                backgrounds = listRowDisabledCalibratedBackgrounds,
                chromeFloor = chromeFloor,
            )

            return ThemedControlStateTokens(
                errorContainerColor = errorContainerColor,
                errorBorderColor = errorBorderColor,
                errorLabelColor = errorLabelColor,
                errorTextColor = errorTextColor,
                errorPlaceholderColor = errorPlaceholderColor,
                errorLeadingIconColor = errorBorderColor,
                errorTrailingIconColor = errorBorderColor,
                errorSupportingTextColor = errorSupportingTextColor,
                errorCursorColor = errorBorderColor,
                disabledContainerColor = disabledContainerColor,
                disabledBorderColor = disabledBorderColor,
                disabledLabelColor = disabledPlaceholderColor,
                disabledTextColor = disabledTextColor,
                disabledPlaceholderColor = disabledPlaceholderColor,
                disabledLeadingIconColor = disabledPlaceholderColor,
                disabledTrailingIconColor = disabledPlaceholderColor,
                disabledSupportingTextColor = disabledSupportingTextColor,
                dropdownSelectedContainerColor = dropdownSelectedContainerColor,
                dropdownSelectedContentColor = dropdownSelectedContentColor,
                dropdownSelectedIconColor = dropdownSelectedIconColor,
                dropdownUnselectedContentColor = dropdownUnselectedContentColor,
                dropdownDisabledContentColor = dropdownDisabledContentColor,
                dropdownSelectedDisabledContentColor = dropdownSelectedDisabledContentColor,
                buttonPrimaryDisabledContainerColor = buttonPrimaryDisabledContainerColor,
                buttonPrimaryDisabledContentColor = buttonPrimaryDisabledContentColor,
                buttonTonalDisabledContainerColor = buttonTonalDisabledContainerColor,
                buttonTonalDisabledContentColor = buttonTonalDisabledContentColor,
                buttonOutlinedDisabledContainerColor = buttonOutlinedDisabledContainerColor,
                buttonOutlinedDisabledContentColor = buttonOutlinedDisabledContentColor,
                buttonOutlinedDisabledBorderColor = buttonOutlinedDisabledBorderColor,
                buttonTextDisabledContainerColor = buttonTextDisabledContainerColor,
                buttonTextDisabledContentColor = buttonTextDisabledContentColor,
                iconButtonDisabledContainerColor = iconButtonDisabledContainerColor,
                iconButtonDisabledContentColor = iconButtonDisabledContentColor,
                filledTonalIconButtonDisabledContainerColor = filledTonalIconButtonDisabledContainerColor,
                filledTonalIconButtonDisabledContentColor = filledTonalIconButtonDisabledContentColor,
                chipDisabledContainerColor = chipDisabledContainerColor,
                chipDisabledContentColor = chipDisabledContentColor,
                chipDisabledBorderColor = chipDisabledBorderColor,
                chipDisabledSelectedContainerColor = chipDisabledSelectedContainerColor,
                chipDisabledSelectedContentColor = chipDisabledSelectedContentColor,
                chipDisabledSelectedBorderColor = chipDisabledSelectedBorderColor,
                hudDisabledContainerColor = hudDisabledContainerColor,
                hudDisabledContentColor = hudDisabledContentColor,
                hudDisabledBorderColor = hudDisabledBorderColor,
                destructiveDisabledContentColor = destructiveDisabledContentColor,
                destructiveDisabledBorderColor = destructiveDisabledBorderColor,
                listRowDisabledTitleColor = listRowDisabledTitleColor,
                listRowDisabledIconColor = listRowDisabledIconColor,
                switchUncheckedAccentBorderColor = uncheckedColors.switchUncheckedAccentBorderColor,
                switchUncheckedLedIndicatorColor = uncheckedColors.switchUncheckedLedIndicatorColor,
                switchUncheckedOutlineColor = uncheckedColors.switchUncheckedOutlineColor,
                switchUncheckedTrackColor = uncheckedColors.switchUncheckedTrackColor,
                radioUnselectedAccentBorderColor = uncheckedColors.radioUnselectedAccentBorderColor,
                sliderUnfilledSegmentBorderColor = uncheckedColors.sliderUnfilledSegmentBorderColor,
                hoveredSurfaceOverlayColor = pointerColors.hoveredSurfaceOverlayColor,
                pressedSurfaceOverlayColor = pointerColors.pressedSurfaceOverlayColor,
                draggedSurfaceOverlayColor = pointerColors.draggedSurfaceOverlayColor,
                hoveredBorderColor = pointerColors.hoveredBorderColor,
                pressedBorderColor = pointerColors.pressedBorderColor,
                draggedBorderColor = pointerColors.draggedBorderColor,
                dragElevationDelta = when (look.overlayShadowPolicy) {
                    ShadowPolicy.ELEVATED -> DRAG_ELEVATION_DELTA
                    ShadowPolicy.BEVEL, ShadowPolicy.NONE -> 0.dp
                },
                disabledAlpha = resolvedDisabledAlpha,
                highContrast = highContrast,
            )
        }

        private fun resolveUncheckedControlColors(
            colorScheme: ColorScheme,
            surfaceOpaque: Color,
            backgrounds: List<Color>,
            chromeFloor: Double,
        ): UncheckedControlColors = UncheckedControlColors(
            switchUncheckedAccentBorderColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.primary, surfaceOpaque, 0.45f),
                backgrounds = backgrounds,
                minRatio = chromeFloor,
            ),
            switchUncheckedLedIndicatorColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.outlineVariant, surfaceOpaque, 0.50f),
                backgrounds = backgrounds,
                minRatio = chromeFloor,
            ),
            switchUncheckedOutlineColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.outlineVariant, surfaceOpaque, 0.35f),
                backgrounds = backgrounds,
                minRatio = chromeFloor,
            ),
            switchUncheckedTrackColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.outlineVariant, surfaceOpaque, 0.40f),
                backgrounds = backgrounds,
                minRatio = chromeFloor,
            ),
            radioUnselectedAccentBorderColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.primary, surfaceOpaque, 0.45f),
                backgrounds = backgrounds,
                minRatio = chromeFloor,
            ),
            sliderUnfilledSegmentBorderColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.secondary, surfaceOpaque, 0.45f),
                backgrounds = backgrounds,
                minRatio = chromeFloor,
            ),
        )

        private fun resolveInteractivePointerStateColors(
            colorScheme: ColorScheme,
            backgrounds: List<Color>,
            chromeFloor: Double,
        ): InteractivePointerStateColors {
            // Interactive pointer hover, pressed, and dragged state tokens: base tints and border
            // accents are contrast-verified (>= 3.0:1 WCAG AA chrome, or >= 4.5:1 in high contrast)
            // against panel, card, and surface containers across all 64 palettes x 21 layout packs.
            val hoveredBorderColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.primary, colorScheme.onSurface, 0.25f),
                backgrounds = backgrounds,
                minRatio = chromeFloor,
            )
            val pressedBorderColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = colorScheme.primary,
                backgrounds = backgrounds,
                minRatio = chromeFloor,
            )
            val draggedBorderColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.primary, colorScheme.tertiary, 0.30f),
                backgrounds = backgrounds,
                minRatio = chromeFloor,
            )
            return InteractivePointerStateColors(
                hoveredSurfaceOverlayColor = hoveredBorderColor.copy(alpha = HOVER_OVERLAY_ALPHA),
                pressedSurfaceOverlayColor = pressedBorderColor.copy(alpha = PRESSED_OVERLAY_ALPHA),
                draggedSurfaceOverlayColor = draggedBorderColor.copy(alpha = DRAGGED_OVERLAY_ALPHA),
                hoveredBorderColor = hoveredBorderColor,
                pressedBorderColor = pressedBorderColor,
                draggedBorderColor = draggedBorderColor,
            )
        }
    }
}

private data class UncheckedControlColors(
    val switchUncheckedAccentBorderColor: Color,
    val switchUncheckedLedIndicatorColor: Color,
    val switchUncheckedOutlineColor: Color,
    val switchUncheckedTrackColor: Color,
    val radioUnselectedAccentBorderColor: Color,
    val sliderUnfilledSegmentBorderColor: Color,
)

private data class InteractivePointerStateColors(
    val hoveredSurfaceOverlayColor: Color,
    val pressedSurfaceOverlayColor: Color,
    val draggedSurfaceOverlayColor: Color,
    val hoveredBorderColor: Color,
    val pressedBorderColor: Color,
    val draggedBorderColor: Color,
)

fun Modifier.themedEnabledState(
    enabled: Boolean,
    disabledAlpha: Float? = null,
): Modifier = if (enabled) this else applyThemedDisabledAlpha(disabledAlpha)

/**
 * Pure-Kotlin resolved visual state for pointer hover, press, and drag interactions.
 */
@Immutable
data class InteractiveStateVisuals(
    val overlayColor: Color,
    val borderColor: Color?,
    val isInteractiveActive: Boolean,
)

/**
 * Resolves the active interactive overlay and border accent from [tokens] with deterministic
 * precedence (`dragged > pressed > hovered > idle`). Disabled controls always resolve to an
 * inert state so pointer hover never highlights disabled targets.
 */
fun resolveInteractiveStateVisuals(
    tokens: ThemedControlStateTokens,
    enabled: Boolean,
    hovered: Boolean = false,
    pressed: Boolean = false,
    dragged: Boolean = false,
): InteractiveStateVisuals {
    if (!enabled) {
        return InteractiveStateVisuals(
            overlayColor = Color.Transparent,
            borderColor = null,
            isInteractiveActive = false,
        )
    }
    return when {
        dragged -> InteractiveStateVisuals(
            overlayColor = tokens.draggedSurfaceOverlayColor,
            borderColor = tokens.draggedBorderColor,
            isInteractiveActive = true,
        )

        pressed -> InteractiveStateVisuals(
            overlayColor = tokens.pressedSurfaceOverlayColor,
            borderColor = tokens.pressedBorderColor,
            isInteractiveActive = true,
        )

        hovered -> InteractiveStateVisuals(
            overlayColor = tokens.hoveredSurfaceOverlayColor,
            borderColor = tokens.hoveredBorderColor,
            isInteractiveActive = true,
        )

        else -> InteractiveStateVisuals(
            overlayColor = Color.Transparent,
            borderColor = null,
            isInteractiveActive = false,
        )
    }
}

/**
 * Draws a contrast-verified state-layer overlay and optional border accent over a control when
 * [enabled] and any of [hovered], [pressed], or [dragged] is active. Returns `this` unchanged at
 * rest or when disabled so resting snapshots, semantics, and layout bounds remain untouched.
 *
 * The state fill overlay covers the full control outline so surface tint reaches clipped edges,
 * while centered border strokes are inset by half their stroke width so clipped containers keep
 * the full 1 dp standard or 2 dp High Contrast border thickness visible.
 */
fun Modifier.themedInteractiveStateOverlay(
    tokens: ThemedControlStateTokens,
    shape: Shape = RectangleShape,
    enabled: Boolean = true,
    hovered: Boolean = false,
    pressed: Boolean = false,
    dragged: Boolean = false,
    borderWidth: Dp = 1.dp,
    drawBorder: Boolean = true,
): Modifier {
    val visuals = resolveInteractiveStateVisuals(
        tokens = tokens,
        enabled = enabled,
        hovered = hovered,
        pressed = pressed,
        dragged = dragged,
    )
    if (!visuals.isInteractiveActive) return this
    return this.drawWithContent {
        drawContent()
        drawThemedInteractiveStateOverlay(
            visuals = visuals,
            shape = shape,
            borderWidth = borderWidth,
            drawBorder = drawBorder,
        )
    }
}

internal fun DrawScope.drawThemedInteractiveStateOverlay(
    visuals: InteractiveStateVisuals,
    shape: Shape,
    borderWidth: Dp,
    drawBorder: Boolean,
) {
    val outline = shape.createOutline(size, layoutDirection, this)
    if (visuals.overlayColor.alpha > 0f) {
        drawOutline(outline = outline, color = visuals.overlayColor)
    }
    val borderColor = visuals.borderColor
    if (drawBorder && borderColor != null && borderWidth > 0.dp) {
        val strokeWidthPx = borderWidth.toPx()
        if (strokeWidthPx <= 0f) return
        val halfStrokePx = strokeWidthPx / 2f
        val borderStroke = Stroke(width = strokeWidthPx)
        val insetBorder = computeInsetFocusOutline(
            shape = shape,
            size = size,
            layoutDirection = layoutDirection,
            density = this,
            insetPx = halfStrokePx,
        )
        if (insetBorder == null) {
            drawOutline(
                outline = outline,
                color = borderColor,
                style = borderStroke,
            )
            return
        }
        val (borderOutline, needsTranslation) = insetBorder
        if (needsTranslation) {
            translate(left = halfStrokePx, top = halfStrokePx) {
                drawOutline(
                    outline = borderOutline,
                    color = borderColor,
                    style = borderStroke,
                )
            }
        } else {
            drawOutline(
                outline = borderOutline,
                color = borderColor,
                style = borderStroke,
            )
        }
    }
}

/**
 * Attaches a pointer hover cursor ([PointerIcon.Hand] by default, or [PointerIcon.Text] for text
 * inputs) when [enabled] is true, leaving disabled controls visually inert on pointer hover.
 */
fun Modifier.themedPointerHoverIcon(
    enabled: Boolean = true,
    icon: PointerIcon = PointerIcon.Hand,
): Modifier = if (enabled) this.pointerHoverIcon(icon) else this

fun shouldDrawInteractiveBorderForTabStyle(
    segStyle: SegStyle,
    isRetroBevel: Boolean,
    isSkeuomorphBevel: Boolean,
): Boolean = segStyle != SegStyle.TEXT &&
    segStyle != SegStyle.PIVOT &&
    !isRetroBevel &&
    !isSkeuomorphBevel

/**
 * Polarity for retro 3D chiseled bevel frames rendered under [NavChrome.WINAMP_CLASSIC]
 * and [NavChrome.WIN95_CLASSIC] (both using [SurfaceTreatment.BEVEL]).
 */
enum class RetroBevelPolarity {
    RAISED,
    SUNKEN,
    PRESSED,
}

fun ResolvedLook.usesRetroBevelChrome(): Boolean = surfaceTreatment == SurfaceTreatment.BEVEL &&
    (navChrome == NavChrome.WINAMP_CLASSIC || navChrome == NavChrome.WIN95_CLASSIC)

fun ResolvedLook.usesSkeuomorphTactileBevel(): Boolean = surfaceTreatment == SurfaceTreatment.BEVEL &&
    navChrome == NavChrome.SKEUOMORPH

fun ResolvedLook.shouldDrawInteractiveBorder(): Boolean = !retroControlBevel.enabled &&
    !usesRetroBevelChrome() &&
    !usesSkeuomorphTactileBevel()

fun resolveRetroBevelPolarity(
    selectedOrChecked: Boolean = false,
    pressed: Boolean = false,
): RetroBevelPolarity = when {
    pressed -> RetroBevelPolarity.PRESSED
    selectedOrChecked -> RetroBevelPolarity.SUNKEN
    else -> RetroBevelPolarity.RAISED
}

fun Modifier.retroBevelChrome(
    look: ResolvedLook,
    polarity: RetroBevelPolarity = RetroBevelPolarity.RAISED,
    doubleBevel: Boolean = look.retroControlBevel.doubleBevel,
    strokeWidth: Dp = look.retroControlBevel.thickness,
): Modifier {
    if (!look.retroControlBevel.enabled) return this
    val sunken = polarity == RetroBevelPolarity.SUNKEN || polarity == RetroBevelPolarity.PRESSED
    return bevel3DFrame(
        sunken = sunken,
        doubleBevel = doubleBevel,
        strokeWidth = strokeWidth,
    )
}

fun Modifier.retroBevelChrome(
    tokens: RetroControlBevelTokens,
    polarity: RetroBevelPolarity = RetroBevelPolarity.RAISED,
    compact: Boolean = false,
): Modifier {
    if (!tokens.enabled) return this
    val sunken = polarity == RetroBevelPolarity.SUNKEN || polarity == RetroBevelPolarity.PRESSED
    return bevel3DFrame(
        sunken = sunken,
        doubleBevel = tokens.doubleBevel,
        strokeWidth = if (compact) tokens.compactThickness else tokens.thickness,
    )
}
