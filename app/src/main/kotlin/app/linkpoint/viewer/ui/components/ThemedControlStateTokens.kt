package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.IconButtonColors
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MenuItemColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.theme.CardStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.RetroControlBevelTokens
import app.linkpoint.viewer.theme.SegStyle
import app.linkpoint.viewer.theme.ShadowPolicy
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.hudDisabledOverlaySurface
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor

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

        internal const val HIGH_CONTRAST_TEXT_FLOOR: Double = 7.0
        internal const val HIGH_CONTRAST_CHROME_FLOOR: Double = 4.5
        internal const val DISABLED_BORDER_MIN_CONTRAST: Double = 2.0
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
            highContrast: Boolean = false,
            frostedBackdrop: Boolean = false,
            isLight: Boolean = look.isLight,
            specularHighlight: Color = look.specularHighlight,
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
                )
            } else {
                emptyList()
            }
            val cardAndSurfaceBackgrounds = listOf(cardSurfaceOpaque, surfaceOpaque) + frostedBackdropEnvelope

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
            val dropdownUnselectedContentColor = ColorContrast.bestOnColor(
                container = dropdownBaseSurface,
                preferred = colorScheme.onSurface,
                alternate = null,
                minRatio = textFloor,
            )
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
            val iconButtonDisabledContentColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.onSurface, surfaceOpaque, 0.32f),
                backgrounds = listOf(
                    cardSurfaceOpaque,
                    surfaceOpaque,
                    surfaceContainerOpaque,
                    surfaceContainerHighOpaque,
                ) + frostedBackdropEnvelope,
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
            )
            val switchUncheckedAccentBorderColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.primary, surfaceOpaque, 0.45f),
                backgrounds = activeInactiveControlBackgrounds,
                minRatio = chromeFloor,
            )
            val switchUncheckedLedIndicatorColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.outlineVariant, surfaceOpaque, 0.50f),
                backgrounds = activeInactiveControlBackgrounds,
                minRatio = chromeFloor,
            )
            val switchUncheckedOutlineColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.outlineVariant, surfaceOpaque, 0.35f),
                backgrounds = activeInactiveControlBackgrounds,
                minRatio = chromeFloor,
            )
            val switchUncheckedTrackColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.outlineVariant, surfaceOpaque, 0.40f),
                backgrounds = activeInactiveControlBackgrounds,
                minRatio = chromeFloor,
            )
            val radioUnselectedAccentBorderColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.primary, surfaceOpaque, 0.45f),
                backgrounds = activeInactiveControlBackgrounds,
                minRatio = chromeFloor,
            )
            val sliderUnfilledSegmentBorderColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.secondary, surfaceOpaque, 0.45f),
                backgrounds = activeInactiveControlBackgrounds,
                minRatio = chromeFloor,
            )

            // Interactive pointer hover, pressed, and dragged state tokens: base tints and border
            // accents are contrast-verified (>= 3.0:1 WCAG AA chrome, or >= 4.5:1 in high contrast)
            // against panel, card, and surface containers across all 64 palettes x 21 layout packs.
            val hoveredBorderColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.primary, colorScheme.onSurface, 0.25f),
                backgrounds = listRowDisabledBackgrounds,
                minRatio = chromeFloor,
            )
            val pressedBorderColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = colorScheme.primary,
                backgrounds = listRowDisabledBackgrounds,
                minRatio = chromeFloor,
            )
            val draggedBorderColor = ColorContrast.ensureMinContrastAgainstAll(
                fg = ColorContrast.blend(colorScheme.primary, colorScheme.tertiary, 0.30f),
                backgrounds = listRowDisabledBackgrounds,
                minRatio = chromeFloor,
            )
            val hoveredSurfaceOverlayColor = hoveredBorderColor.copy(alpha = HOVER_OVERLAY_ALPHA)
            val pressedSurfaceOverlayColor = pressedBorderColor.copy(alpha = PRESSED_OVERLAY_ALPHA)
            val draggedSurfaceOverlayColor = draggedBorderColor.copy(alpha = DRAGGED_OVERLAY_ALPHA)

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
                switchUncheckedAccentBorderColor = switchUncheckedAccentBorderColor,
                switchUncheckedLedIndicatorColor = switchUncheckedLedIndicatorColor,
                switchUncheckedOutlineColor = switchUncheckedOutlineColor,
                switchUncheckedTrackColor = switchUncheckedTrackColor,
                radioUnselectedAccentBorderColor = radioUnselectedAccentBorderColor,
                sliderUnfilledSegmentBorderColor = sliderUnfilledSegmentBorderColor,
                hoveredSurfaceOverlayColor = hoveredSurfaceOverlayColor,
                pressedSurfaceOverlayColor = pressedSurfaceOverlayColor,
                draggedSurfaceOverlayColor = draggedSurfaceOverlayColor,
                hoveredBorderColor = hoveredBorderColor,
                pressedBorderColor = pressedBorderColor,
                draggedBorderColor = draggedBorderColor,
                dragElevationDelta = if (look.overlayShadowPolicy == ShadowPolicy.NONE) {
                    0.dp
                } else {
                    DRAG_ELEVATION_DELTA
                },
                disabledAlpha = resolvedDisabledAlpha,
                highContrast = highContrast,
            )
        }
    }
}

/**
 * Remembers [ThemedControlStateTokens] derived from the active [LocalLinkpointLook],
 * [MaterialTheme.colorScheme], [LocalLinkpoint], [LocalHighContrastEnabled],
 * [LocalGlassEffectsEnabled], and [LocalFrostedBackdropHost].
 */
@Composable
fun rememberThemedControlStateTokens(): ThemedControlStateTokens {
    val look = LocalLinkpointLook.current
    val colorScheme = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val highContrast = LocalHighContrastEnabled.current
    val glassEnabled = LocalGlassEffectsEnabled.current
    val inFrostedHost = LocalFrostedBackdropHost.current
    val frostedBackdrop = glassEnabled &&
        (inFrostedHost || look.surfaceTreatment == SurfaceTreatment.FROSTED)
    return remember(
        look,
        colorScheme,
        lp.trackFill,
        highContrast,
        frostedBackdrop,
        lp.isLight,
        lp.specularHighlight,
    ) {
        ThemedControlStateTokens.resolve(
            look = look,
            colorScheme = colorScheme,
            trackFill = lp.trackFill,
            highContrast = highContrast,
            frostedBackdrop = frostedBackdrop,
            isLight = lp.isLight,
            specularHighlight = lp.specularHighlight,
        )
    }
}

/**
 * Applies Linkpoint's shared disabled visual dimming to custom interactive rows and controls
 * without altering TalkBack semantics, focus rings, or touch target sizing.
 */
fun Modifier.themedEnabledState(
    enabled: Boolean,
    disabledAlpha: Float = ThemedControlStateTokens.DISABLED_ALPHA,
): Modifier = if (enabled) this else this.alpha(disabledAlpha)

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
        val outline = shape.createOutline(size, layoutDirection, this)
        if (visuals.overlayColor.alpha > 0f) {
            drawOutline(outline = outline, color = visuals.overlayColor)
        }
        val borderColor = visuals.borderColor
        if (drawBorder && borderColor != null && borderWidth > 0.dp) {
            drawOutline(
                outline = outline,
                color = borderColor,
                style = Stroke(width = borderWidth.toPx()),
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

/**
 * Shared Compose modifier that observes hover, press, and drag interactions on an existing
 * [interactionSource], applies Linkpoint's contrast-verified state overlay and border accent,
 * and attaches a pointer hover icon when [enabled] is true.
 */
@Composable
fun Modifier.themedInteractiveState(
    interactionSource: MutableInteractionSource,
    enabled: Boolean = true,
    shape: Shape = LocalLinkpointLook.current.buttonShape,
    pointerIcon: PointerIcon? = PointerIcon.Hand,
    stateTokens: ThemedControlStateTokens = rememberThemedControlStateTokens(),
    borderWidth: Dp = LocalLinkpointLook.current.controlBorderWidth,
    drawBorder: Boolean = true,
    enableHover: Boolean = true,
): Modifier {
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isPressed by interactionSource.collectIsPressedAsState()
    val isDragged by interactionSource.collectIsDraggedAsState()
    return this
        .then(
            if (enabled && enableHover) {
                Modifier.hoverable(interactionSource = interactionSource, enabled = true)
            } else {
                Modifier
            },
        )
        .then(
            if (enabled && pointerIcon != null) {
                Modifier.themedPointerHoverIcon(enabled = true, icon = pointerIcon)
            } else {
                Modifier
            },
        )
        .themedInteractiveStateOverlay(
            tokens = stateTokens,
            shape = shape,
            enabled = enabled,
            hovered = isHovered,
            pressed = isPressed,
            dragged = isDragged,
            borderWidth = borderWidth,
            drawBorder = drawBorder,
        )
}

/**
 * Returns whether a tab or segmented selector item should stroke a 4-sided interactive hover/press
 * border. Borderless editorial/text/pivot styles ([SegStyle.TEXT], [SegStyle.PIVOT]) and beveled
 * chrome themes rely on fill-only state overlays so pointer interaction never paints a box border
 * around hairline or beveled tabs.
 */
internal fun shouldDrawInteractiveBorderForTabStyle(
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
internal enum class RetroBevelPolarity {
    RAISED,
    SUNKEN,
    PRESSED,
}

internal fun ResolvedLook.usesRetroBevelChrome(): Boolean = surfaceTreatment == SurfaceTreatment.BEVEL &&
    (navChrome == NavChrome.WINAMP_CLASSIC || navChrome == NavChrome.WIN95_CLASSIC)

internal fun ResolvedLook.usesSkeuomorphTactileBevel(): Boolean = surfaceTreatment == SurfaceTreatment.BEVEL &&
    navChrome == NavChrome.SKEUOMORPH

internal fun resolveRetroBevelPolarity(
    selectedOrChecked: Boolean = false,
    pressed: Boolean = false,
): RetroBevelPolarity = when {
    pressed -> RetroBevelPolarity.PRESSED
    selectedOrChecked -> RetroBevelPolarity.SUNKEN
    else -> RetroBevelPolarity.RAISED
}

@Composable
internal fun rememberRetroBevelPolarity(
    look: ResolvedLook,
    interactionSource: MutableInteractionSource,
    selectedOrChecked: Boolean = false,
): RetroBevelPolarity {
    val isPressed = if (look.usesRetroBevelChrome()) {
        interactionSource.collectIsPressedAsState().value
    } else {
        false
    }
    return resolveRetroBevelPolarity(
        selectedOrChecked = selectedOrChecked,
        pressed = isPressed,
    )
}

internal fun Modifier.retroBevelChrome(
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

@Immutable
internal data class ThemedTabRowStyle(
    val containerColor: Color,
    val contentColor: Color,
    val unselectedContentColor: Color,
    val dividerColor: Color,
    val dividerThickness: Dp,
    val indicatorShape: Shape,
    val showDivider: Boolean = true,
    val showIndicator: Boolean = true,
)

internal fun resolveThemedTabRowStyle(
    look: ResolvedLook,
    inFrostedHost: Boolean = false,
    glassEnabled: Boolean = true,
    colorScheme: ColorScheme? = null,
): ThemedTabRowStyle {
    val showIndicator = !look.usesRetroBevelChrome() &&
        !look.usesSkeuomorphTactileBevel() &&
        look.surfaceTreatment != SurfaceTreatment.AQUA_PORCELAIN &&
        look.surfaceTreatment != SurfaceTreatment.GLOSS
    if (look.look.seg == SegStyle.PIVOT) {
        return ThemedTabRowStyle(
            containerColor = Color.Transparent,
            contentColor = look.segActiveContent,
            unselectedContentColor = look.segInactiveContent,
            dividerColor = Color.Transparent,
            dividerThickness = 0.dp,
            indicatorShape = RectangleShape,
            showDivider = false,
            showIndicator = showIndicator,
        )
    }
    if (look.look.seg == SegStyle.TEXT) {
        return ThemedTabRowStyle(
            containerColor = Color.Transparent,
            contentColor = look.segActiveContent,
            unselectedContentColor = look.segInactiveContent,
            dividerColor = look.headerDividerColor.copy(alpha = look.segmentedDividerAlpha),
            dividerThickness = look.controlBorderWidth,
            indicatorShape = RectangleShape,
            showDivider = true,
            showIndicator = showIndicator,
        )
    }
    val containerColor = look.sectionSurface
    val dividerStyle = resolveThemedDividerStyle(
        look = look,
        style = ThemedDividerStyle.SINGLE,
        surfaceColor = containerColor,
    )
    if (look.surfaceTreatment == SurfaceTreatment.FROSTED) {
        val overlayColor = if (look.paletteOverlayEnabled) look.paletteOverlayColor else Color.Unspecified
        val overlayOpacity = if (look.paletteOverlayEnabled) look.paletteOverlayOpacity else 0f
        val overlayBlendMode = if (look.paletteOverlayEnabled) look.paletteOverlayBlendMode else null
        if (inFrostedHost && glassEnabled) {
            val insetContainerColor = colorScheme?.let {
                resolveFrostedInsetContainerColor(colorScheme = it, isLight = look.isLight)
            } ?: containerColor.copy(alpha = if (look.isLight) 0.20f else 0.18f)
            val hostBaseSurface = colorScheme?.surfaceContainerHigh ?: containerColor
            val hostEnvelope = ColorContrast.frostedControlCompositeEnvelope(
                baseSurface = hostBaseSurface,
                alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
                highlight = look.specularHighlight,
                isLight = look.isLight,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                overlayColor = overlayColor,
                overlayOpacity = overlayOpacity,
                overlayBlendMode = overlayBlendMode,
            )
            val insetEnvelope = hostEnvelope.map { ColorContrast.compositeOver(insetContainerColor, it) }
            val nestedEnvelope = hostEnvelope + insetEnvelope
            val contentColor = ColorContrast.ensureMinContrastAgainstAll(
                look.textButtonContent,
                nestedEnvelope,
                ColorContrast.WCAG_AA_TEXT,
            )
            val unselectedContentColor = ColorContrast.ensureMinContrastAgainstAll(
                look.segInactiveContent,
                nestedEnvelope,
                ColorContrast.WCAG_AA_TEXT,
            )
            val dividerColor = ColorContrast.ensureMinContrastAgainstAll(
                dividerStyle.color,
                nestedEnvelope,
                ColorContrast.WCAG_AA_CHROME,
            )
            return ThemedTabRowStyle(
                containerColor = insetContainerColor,
                contentColor = contentColor,
                unselectedContentColor = unselectedContentColor,
                dividerColor = dividerColor,
                dividerThickness = dividerStyle.thickness,
                indicatorShape = look.navIndicatorShape,
                showIndicator = showIndicator,
            )
        }
        val envelope = ColorContrast.frostedControlCompositeEnvelope(
            baseSurface = containerColor,
            alpha = ColorContrast.LIQUID_GLASS_TAB_ROW_ALPHA,
            highlight = look.specularHighlight,
            isLight = look.isLight,
            refractionStrength = ColorContrast.LIQUID_GLASS_TAB_ROW_REFRACTION,
            overlayColor = overlayColor,
            overlayOpacity = overlayOpacity,
            overlayBlendMode = overlayBlendMode,
        )
        val contentColor = ColorContrast.ensureMinContrastAgainstAll(
            look.textButtonContent,
            envelope,
            ColorContrast.WCAG_AA_TEXT,
        )
        val unselectedContentColor = ColorContrast.ensureMinContrastAgainstAll(
            look.segInactiveContent,
            envelope,
            ColorContrast.WCAG_AA_TEXT,
        )
        val dividerColor = ColorContrast.ensureMinContrastAgainstAll(
            dividerStyle.color,
            envelope,
            ColorContrast.WCAG_AA_CHROME,
        )
        return ThemedTabRowStyle(
            containerColor = containerColor,
            contentColor = contentColor,
            unselectedContentColor = unselectedContentColor,
            dividerColor = dividerColor,
            dividerThickness = dividerStyle.thickness,
            indicatorShape = look.navIndicatorShape,
            showIndicator = showIndicator,
        )
    }
    if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
        val glossHighlight = look.specularHighlight
        val glossedContainer = ColorContrast.aeroGlossCompositedSurface(
            base = containerColor,
            highlight = glossHighlight,
        )
        val contentColor = ColorContrast.bestOnGlossedColor(
            base = containerColor,
            highlight = glossHighlight,
            preferred = look.textButtonContent,
            alternate = look.cardContentColor,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
        val unselectedContentColor = ColorContrast.bestOnGlossedColor(
            base = containerColor,
            highlight = glossHighlight,
            preferred = look.segInactiveContent,
            alternate = look.cardContentColor,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
        val dividerColor = ColorContrast.ensureMinContrastAgainstBoth(
            fg = dividerStyle.color,
            bg1 = containerColor.copy(alpha = 1f),
            bg2 = glossedContainer,
            minRatio = ColorContrast.WCAG_AA_CHROME,
        )
        return ThemedTabRowStyle(
            containerColor = containerColor,
            contentColor = contentColor,
            unselectedContentColor = unselectedContentColor,
            dividerColor = dividerColor,
            dividerThickness = dividerStyle.thickness,
            indicatorShape = look.navIndicatorShape,
            showIndicator = showIndicator,
        )
    }
    val contentColor = ColorContrast.ensureMinContrast(
        look.textButtonContent,
        containerColor,
        ColorContrast.WCAG_AA_TEXT,
    )
    val unselectedContentColor = ColorContrast.ensureMinContrast(
        look.segInactiveContent,
        containerColor,
        ColorContrast.WCAG_AA_TEXT,
    )
    return ThemedTabRowStyle(
        containerColor = containerColor,
        contentColor = contentColor,
        unselectedContentColor = unselectedContentColor,
        dividerColor = dividerStyle.color,
        dividerThickness = dividerStyle.thickness,
        indicatorShape = look.navIndicatorShape,
        showIndicator = showIndicator,
    )
}

internal data class ThemedIconButtonContainerStyle(
    val shape: Shape,
    val containerColor: Color,
    val contentColor: Color,
    val borderColor: Color?,
)

internal fun resolveThemedIconButtonContainerStyle(
    look: ResolvedLook,
    enabled: Boolean,
    activeContainer: Boolean,
    baseColors: IconButtonColors,
    defaultColors: IconButtonColors,
    hasCustomColors: Boolean,
    secondaryContainer: Color,
    onSecondaryContainer: Color,
    primary: Color,
    stateTokens: ThemedControlStateTokens? = null,
): ThemedIconButtonContainerStyle {
    val usesActiveFallbackContainer = activeContainer && baseColors.containerColor == Color.Transparent
    val activeContainerColor = if (usesActiveFallbackContainer) {
        secondaryContainer
    } else {
        baseColors.containerColor
    }
    val usesCustomContentColor = hasCustomColors && baseColors.contentColor != defaultColors.contentColor
    val activeContentColor = if (usesActiveFallbackContainer && !usesCustomContentColor) {
        onSecondaryContainer
    } else {
        baseColors.contentColor
    }
    val effectiveContainerColor = if (enabled) {
        activeContainerColor
    } else if (usesActiveFallbackContainer) {
        stateTokens?.filledTonalIconButtonDisabledContainerColor ?: activeContainerColor.copy(alpha = 0.38f)
    } else {
        baseColors.disabledContainerColor
    }
    val borderColor = if (activeContainer && look.look.card != CardStyle.TONAL) {
        if (enabled) {
            primary
        } else {
            stateTokens?.buttonOutlinedDisabledBorderColor ?: primary.copy(alpha = 0.38f)
        }
    } else {
        null
    }
    return ThemedIconButtonContainerStyle(
        shape = look.buttonShape,
        containerColor = effectiveContainerColor,
        contentColor = activeContentColor,
        borderColor = borderColor,
    )
}

internal fun resolveThemedFilledButtonBorder(
    enabled: Boolean,
    isRetroBevel: Boolean,
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
): BorderStroke? = if (isRetroBevel || look.look.card != CardStyle.BOX) {
    null
} else {
    look.borderStroke(
        color = if (enabled) {
            look.outlinedButtonBorder
        } else {
            stateTokens.buttonOutlinedDisabledBorderColor
        },
        enforceContrast = enabled,
    )
}

internal fun resolveThemedOutlinedButtonBorder(
    enabled: Boolean,
    isRetroBevel: Boolean,
    look: ResolvedLook,
    stateTokens: ThemedControlStateTokens,
): BorderStroke? = if (isRetroBevel) {
    null
} else {
    look.borderStroke(
        color = if (enabled) {
            look.outlinedButtonBorder
        } else {
            stateTokens.buttonOutlinedDisabledBorderColor
        },
        enforceContrast = enabled,
    )
}

internal fun resolveRetroChipBevelRaised(
    selected: Boolean?,
    isPressed: Boolean,
    tokens: RetroControlBevelTokens,
): Boolean = if (selected == true || isPressed) tokens.sunkenPolarity else tokens.raisedPolarity

internal data class ThemedSurfaceBackdropPolicy(
    val useShaderBackdrop: Boolean,
    val surfaceColor: Color,
    val surfaceBorder: BorderStroke?,
    val tonalElevation: Dp,
    val shadowElevation: Dp,
    val frostedRimBorderColor: Color,
    val frostedRimBorderWidth: Dp = 1.dp,
)

internal typealias ThemedCardSurfacePolicy = ThemedSurfaceBackdropPolicy

/**
 * Pure, Android-framework-free shader-backdrop policy shared by [ThemedCard], [ThemedSurface],
 * [ThemedDropdownMenu], and [ThemedExposedDropdownMenu].
 *
 * When a `FROSTED` or `GLOSS` shader owns the container fill:
 * - sets [ThemedSurfaceBackdropPolicy.surfaceColor] to [Color.Transparent]
 * - zeroes [ThemedSurfaceBackdropPolicy.tonalElevation] and [ThemedSurfaceBackdropPolicy.shadowElevation]
 * - on `FROSTED`, makes the Liquid Glass shader rim the sole border owner (`surfaceBorder = null`)
 *   and routes any solid [callerBorder] color and stroke width into [ThemedSurfaceBackdropPolicy.frostedRimBorderColor]
 *   and [ThemedSurfaceBackdropPolicy.frostedRimBorderWidth]
 * - on `GLOSS`, omits the default container border while preserving any explicit [callerBorder]
 *
 * When glass effects are disabled on a `FROSTED` or `GLOSS` surface, forces an opaque fallback surface color.
 * Computes a WCAG 2.2 AA (`>= 3.0:1`) default [ThemedSurfaceBackdropPolicy.frostedRimBorderColor].
 */
internal fun resolveThemedSurfaceBackdropPolicy(
    surfaceTreatment: SurfaceTreatment,
    colorScheme: ColorScheme,
    glassEnabled: Boolean,
    resolvedContainerColor: Color,
    defaultBorder: BorderStroke?,
    callerBorder: BorderStroke? = null,
    useDefaultBorder: Boolean = true,
    tonalElevation: Dp = 0.dp,
    shadowElevation: Dp = 0.dp,
    minBackdropAlpha: Float = 0f,
    inFrostedHost: Boolean = false,
    isSharpBevel: Boolean = false,
    allowRuleBorderRouting: Boolean = true,
): ThemedSurfaceBackdropPolicy {
    val eligibleForBackdrop = resolvedContainerColor != Color.Transparent &&
        resolvedContainerColor.alpha >= minBackdropAlpha
    val resolvedBorder = callerBorder ?: if (useDefaultBorder) defaultBorder else null
    val nestedInFrostedHost = inFrostedHost &&
        glassEnabled &&
        surfaceTreatment == SurfaceTreatment.FROSTED
    val useShaderBackdrop = !nestedInFrostedHost &&
        eligibleForBackdrop &&
        glassEnabled &&
        surfaceTreatment.usesShaderBackdrop()
    val contrastRef = if (resolvedContainerColor == Color.Transparent) {
        colorScheme.surface
    } else {
        resolvedContainerColor.copy(alpha = 1f)
    }
    val isLightBackdrop = ColorContrast.relativeLuminance(contrastRef) >= 0.35
    val isNeutralSurfaceContainer = resolvedContainerColor != Color.Transparent &&
        isNeutralSurfaceRoleColor(resolvedContainerColor.copy(alpha = 1f), colorScheme)
    val surfaceColor = when {
        useShaderBackdrop -> Color.Transparent

        nestedInFrostedHost && isNeutralSurfaceContainer ->
            resolveFrostedInsetContainerColor(colorScheme = colorScheme, isLight = isLightBackdrop)

        (
            surfaceTreatment == SurfaceTreatment.FROSTED ||
                surfaceTreatment == SurfaceTreatment.GLOSS ||
                surfaceTreatment == SurfaceTreatment.AQUA_PORCELAIN
            ) &&
            !glassEnabled &&
            eligibleForBackdrop ->
            resolvedContainerColor.copy(alpha = 1f)

        else -> resolvedContainerColor
    }
    val defaultFrostedRimBorderColor = if (surfaceTreatment == SurfaceTreatment.FROSTED) {
        val highlight = ColorContrast.defaultLiquidGlassHighlight(colorScheme.onSurface, isLightBackdrop)
        val frostedTint = ColorContrast.resolveLiquidGlassTint(
            baseTint = contrastRef,
            alpha = ColorContrast.LIQUID_GLASS_CARD_ALPHA,
            highlight = highlight,
            isLight = isLightBackdrop,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
        )
        ColorContrast.ensureMinContrastAgainstAll(
            fg = colorScheme.outlineVariant,
            backgrounds = listOf(contrastRef) + ColorContrast.liquidGlassCompositeEnvelope(
                tint = frostedTint,
                highlight = highlight,
                isLight = isLightBackdrop,
                refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            ),
            minRatio = ColorContrast.WCAG_AA_CHROME,
        )
    } else {
        ColorContrast.ensureMinContrast(
            fg = colorScheme.outlineVariant,
            bg = contrastRef,
            minRatio = ColorContrast.WCAG_AA_CHROME,
        )
    }
    val isFrostedShader = useShaderBackdrop && surfaceTreatment == SurfaceTreatment.FROSTED
    val callerSolidColor = (callerBorder?.brush as? SolidColor)?.value
    val routeCallerBorderToFrostedRim = isFrostedShader && callerBorder != null && callerSolidColor != null
    val suppressSharpBevelBorder = isSharpBevel &&
        useDefaultBorder &&
        allowRuleBorderRouting &&
        surfaceTreatment == SurfaceTreatment.BEVEL &&
        resolvedContainerColor != Color.Transparent &&
        (callerBorder == null || callerSolidColor != null)
    val surfaceBorder = when {
        suppressSharpBevelBorder -> null
        isFrostedShader && callerBorder == null -> null
        routeCallerBorderToFrostedRim -> null
        nestedInFrostedHost && callerBorder != null -> callerBorder
        nestedInFrostedHost && useDefaultBorder -> LookResolver.borderStroke(color = defaultFrostedRimBorderColor.copy(alpha = 0.42f), width = 1.dp)
        nestedInFrostedHost -> null
        useShaderBackdrop -> callerBorder
        else -> resolvedBorder
    }
    val frostedRimBorderColor = if (routeCallerBorderToFrostedRim) {
        callerSolidColor
    } else {
        defaultFrostedRimBorderColor
    }
    val frostedRimBorderWidth = if (routeCallerBorderToFrostedRim) {
        callerBorder.width
    } else {
        1.dp
    }
    val suppressElevation = useShaderBackdrop || nestedInFrostedHost || resolvedContainerColor == Color.Transparent
    return ThemedSurfaceBackdropPolicy(
        useShaderBackdrop = useShaderBackdrop,
        surfaceColor = surfaceColor,
        surfaceBorder = surfaceBorder,
        tonalElevation = if (suppressElevation) 0.dp else tonalElevation,
        shadowElevation = if (suppressElevation) 0.dp else shadowElevation,
        frostedRimBorderColor = frostedRimBorderColor,
        frostedRimBorderWidth = frostedRimBorderWidth,
    )
}

internal fun isNeutralSurfaceRoleColor(opaqueColor: Color, colorScheme: ColorScheme): Boolean = opaqueColor == colorScheme.surface.copy(alpha = 1f) ||
    opaqueColor == colorScheme.surfaceContainerLowest.copy(alpha = 1f) ||
    opaqueColor == colorScheme.surfaceContainerLow.copy(alpha = 1f) ||
    opaqueColor == colorScheme.surfaceContainer.copy(alpha = 1f) ||
    opaqueColor == colorScheme.surfaceContainerHigh.copy(alpha = 1f) ||
    opaqueColor == colorScheme.surfaceContainerHighest.copy(alpha = 1f) ||
    opaqueColor == colorScheme.surfaceVariant.copy(alpha = 1f) ||
    opaqueColor == colorScheme.surfaceDim.copy(alpha = 1f) ||
    opaqueColor == colorScheme.surfaceBright.copy(alpha = 1f) ||
    opaqueColor == colorScheme.background.copy(alpha = 1f)

private fun isSemanticContainerRoleColor(opaqueColor: Color, colorScheme: ColorScheme): Boolean = opaqueColor == colorScheme.errorContainer.copy(alpha = 1f) ||
    opaqueColor == colorScheme.primaryContainer.copy(alpha = 1f) ||
    opaqueColor == colorScheme.secondaryContainer.copy(alpha = 1f) ||
    opaqueColor == colorScheme.tertiaryContainer.copy(alpha = 1f)

internal fun resolveThemedSurfaceContainerColor(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    role: ThemedSurfaceRole,
    containerColor: Color?,
    allowNeutralCardFillNormalization: Boolean = true,
): Color {
    val defaultContainer = when (role) {
        ThemedSurfaceRole.CARD -> look.cardSurface
        ThemedSurfaceRole.TILE -> look.tileSurface
        ThemedSurfaceRole.BADGE -> look.sectionSurface
        ThemedSurfaceRole.PANEL -> look.panelSurface
        ThemedSurfaceRole.VIEWPORT_OVERLAY -> look.viewportOverlaySurface
    }
    if (containerColor == null) return defaultContainer
    if (
        allowNeutralCardFillNormalization &&
        role == ThemedSurfaceRole.CARD &&
        (look.look.card == CardStyle.RULE || look.look.card == CardStyle.QUIET) &&
        look.cardSurface == Color.Transparent &&
        containerColor.alpha == 1f &&
        isNeutralSurfaceRoleColor(containerColor, colorScheme) &&
        !isSemanticContainerRoleColor(containerColor, colorScheme)
    ) {
        return look.cardSurface
    }
    return containerColor
}

internal fun shouldRouteExplicitCardBorderToRule(
    look: ResolvedLook,
    useDefaultBorder: Boolean,
    border: BorderStroke?,
    allowRuleBorderRouting: Boolean = true,
): Boolean = useDefaultBorder &&
    allowRuleBorderRouting &&
    (look.cardTopRuleWidth > 0.dp || look.cardBottomRuleWidth > 0.dp) &&
    border?.brush is SolidColor

internal fun shouldRouteCardBorderColorToRule(
    look: ResolvedLook,
    useDefaultBorder: Boolean,
    border: BorderStroke?,
    allowRuleBorderRouting: Boolean = true,
): Boolean {
    if (!useDefaultBorder || !allowRuleBorderRouting) return false
    if (shouldRouteExplicitCardBorderToRule(look, useDefaultBorder, border, allowRuleBorderRouting)) {
        return true
    }
    return border == null && (look.cardTopRuleWidth > 0.dp || look.cardBottomRuleWidth > 0.dp)
}

internal fun shouldSuppressFlatSurfaceBorder(
    look: ResolvedLook,
    useDefaultBorder: Boolean,
    border: BorderStroke?,
    allowRuleBorderRouting: Boolean = true,
): Boolean = useDefaultBorder &&
    allowRuleBorderRouting &&
    look.look.card == CardStyle.FLAT &&
    (border == null || border.brush is SolidColor)

internal fun shouldSuppressSharpBevelSurfaceBorder(
    look: ResolvedLook,
    useDefaultBorder: Boolean = true,
    border: BorderStroke?,
    containerColor: Color,
    allowSurfaceTreatment: Boolean = true,
    allowRuleBorderRouting: Boolean = true,
): Boolean = useDefaultBorder &&
    allowSurfaceTreatment &&
    allowRuleBorderRouting &&
    LookResolver.isSharpBevel(look) &&
    look.surfaceTreatment == SurfaceTreatment.BEVEL &&
    containerColor != Color.Transparent &&
    (border == null || border.brush is SolidColor)

internal fun shouldSuppressSurfaceRoleBorder(
    look: ResolvedLook,
    role: ThemedSurfaceRole,
    useDefaultBorder: Boolean,
    border: BorderStroke?,
    allowRuleBorderRouting: Boolean = true,
    containerColor: Color = Color.Unspecified,
    allowSurfaceTreatment: Boolean = true,
): Boolean {
    if (shouldSuppressSharpBevelSurfaceBorder(
            look = look,
            useDefaultBorder = useDefaultBorder,
            border = border,
            containerColor = containerColor,
            allowSurfaceTreatment = allowSurfaceTreatment,
            allowRuleBorderRouting = allowRuleBorderRouting,
        )
    ) {
        return true
    }
    return when (role) {
        ThemedSurfaceRole.CARD ->
            shouldRouteCardBorderColorToRule(look, useDefaultBorder, border, allowRuleBorderRouting) ||
                shouldSuppressFlatSurfaceBorder(look, useDefaultBorder, border, allowRuleBorderRouting)

        ThemedSurfaceRole.TILE ->
            shouldSuppressFlatSurfaceBorder(look, useDefaultBorder, border, allowRuleBorderRouting)

        ThemedSurfaceRole.BADGE, ThemedSurfaceRole.PANEL, ThemedSurfaceRole.VIEWPORT_OVERLAY -> false
    }
}

internal fun resolveThemedCardAccentBarColor(
    look: ResolvedLook,
    accentBarColor: Color? = null,
    useDefaultBorder: Boolean = true,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    allowRuleBorderRouting: Boolean = true,
): Color {
    if (accentBarColor != null) return accentBarColor
    if (shouldSuppressFlatSurfaceBorder(look, useDefaultBorder, border, allowRuleBorderRouting)) {
        val routedSolidBorderColor = (border?.brush as? SolidColor)?.value
            ?.takeIf { it != Color.Transparent && it != Color.Unspecified && it.alpha > 0f }
        val routedBorderColor = borderColor
            ?.takeIf { it != Color.Transparent && it != Color.Unspecified && it.alpha > 0f }
        val routedColor = routedSolidBorderColor ?: routedBorderColor
        if (routedColor != null) return routedColor
    }
    return look.cardAccentBarColor
}

private fun resolveContainerAwareCallerBorder(
    look: ResolvedLook,
    border: BorderStroke?,
    borderColor: Color?,
    resolvedContainerColor: Color,
    hasExplicitContainerColor: Boolean,
): BorderStroke? = when {
    border != null -> {
        val solidColor = (border.brush as? SolidColor)?.value
        if (hasExplicitContainerColor && solidColor != null) {
            val clampedColor = look.resolveInteractiveBorderColor(
                color = solidColor,
                containerColor = resolvedContainerColor,
                clampOpaque = true,
            )
            if (clampedColor == solidColor) border else LookResolver.borderStroke(color = clampedColor, width = border.width)
        } else {
            border
        }
    }

    borderColor != null -> look.borderStroke(
        color = borderColor,
        containerColor = resolvedContainerColor,
        clampOpaque = hasExplicitContainerColor,
    )

    else -> null
}

internal fun resolveThemedCardSurfacePolicy(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    glassEnabled: Boolean,
    containerColor: Color? = null,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    useDefaultBorder: Boolean = true,
    tonalElevation: Dp? = null,
    shadowElevation: Dp? = null,
    allowRuleBorderRouting: Boolean = true,
    inFrostedHost: Boolean = false,
    allowNeutralCardFillNormalization: Boolean = true,
): ThemedCardSurfacePolicy {
    val resolvedContainerColor = resolveThemedSurfaceContainerColor(
        look = look,
        colorScheme = colorScheme,
        role = ThemedSurfaceRole.CARD,
        containerColor = containerColor,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
    )
    val hasExplicitContainerColor = containerColor != null && resolvedContainerColor == containerColor
    val suppressCallerBorder = shouldRouteCardBorderColorToRule(
        look = look,
        useDefaultBorder = useDefaultBorder,
        border = border,
        allowRuleBorderRouting = allowRuleBorderRouting,
    ) || shouldSuppressFlatSurfaceBorder(
        look = look,
        useDefaultBorder = useDefaultBorder,
        border = border,
        allowRuleBorderRouting = allowRuleBorderRouting,
    ) || shouldSuppressSharpBevelSurfaceBorder(
        look = look,
        useDefaultBorder = useDefaultBorder,
        border = border,
        containerColor = resolvedContainerColor,
        allowSurfaceTreatment = true,
        allowRuleBorderRouting = allowRuleBorderRouting,
    )
    val callerBorder = if (suppressCallerBorder) {
        null
    } else {
        resolveContainerAwareCallerBorder(
            look = look,
            border = border,
            borderColor = borderColor,
            resolvedContainerColor = resolvedContainerColor,
            hasExplicitContainerColor = hasExplicitContainerColor,
        )
    }
    return resolveThemedSurfaceBackdropPolicy(
        surfaceTreatment = look.surfaceTreatment,
        colorScheme = colorScheme,
        glassEnabled = glassEnabled,
        resolvedContainerColor = resolvedContainerColor,
        defaultBorder = look.cardBorder,
        callerBorder = callerBorder,
        useDefaultBorder = useDefaultBorder,
        tonalElevation = resolveThemedSurfaceTonalElevation(
            look = look,
            styleElevation = look.cardTonalElevation,
            tonalElevation = tonalElevation,
            useShaderBackdrop = false,
        ),
        shadowElevation = resolveThemedSurfaceShadowElevation(
            look = look,
            styleElevation = look.cardShadowElevation,
            shadowElevation = shadowElevation,
            useShaderBackdrop = false,
        ),
        inFrostedHost = inFrostedHost,
        isSharpBevel = LookResolver.isSharpBevel(look),
        allowRuleBorderRouting = allowRuleBorderRouting,
    )
}

internal fun resolveThemedSurfacePolicy(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    glassEnabled: Boolean,
    role: ThemedSurfaceRole = ThemedSurfaceRole.CARD,
    shape: Shape? = null,
    containerColor: Color? = null,
    contentColor: Color? = null,
    border: BorderStroke? = null,
    borderColor: Color? = null,
    useDefaultBorder: Boolean = true,
    tonalElevation: Dp? = null,
    shadowElevation: Dp? = null,
    allowSurfaceTreatment: Boolean = true,
    allowRuleBorderRouting: Boolean = true,
    inFrostedHost: Boolean = false,
    allowNeutralCardFillNormalization: Boolean = true,
): Pair<ThemedSurfaceStyle, ThemedSurfaceBackdropPolicy> {
    val resolvedContainerColor = resolveThemedSurfaceContainerColor(
        look = look,
        colorScheme = colorScheme,
        role = role,
        containerColor = containerColor,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
    )
    val hasExplicitContainerColor = containerColor != null && resolvedContainerColor == containerColor
    val suppressCallerBorder = shouldSuppressSurfaceRoleBorder(
        look = look,
        role = role,
        useDefaultBorder = useDefaultBorder,
        border = border,
        allowRuleBorderRouting = allowRuleBorderRouting,
        containerColor = resolvedContainerColor,
        allowSurfaceTreatment = allowSurfaceTreatment,
    )
    val effectiveBorder = if (suppressCallerBorder) {
        null
    } else {
        resolveContainerAwareCallerBorder(
            look = look,
            border = border,
            borderColor = borderColor,
            resolvedContainerColor = resolvedContainerColor,
            hasExplicitContainerColor = hasExplicitContainerColor,
        )
    }
    val style = resolveThemedSurfaceStyle(
        look = look,
        colorScheme = colorScheme,
        role = role,
        shape = shape,
        containerColor = containerColor,
        contentColor = contentColor,
        border = effectiveBorder,
        useDefaultBorder = useDefaultBorder,
        tonalElevation = tonalElevation,
        shadowElevation = shadowElevation,
        allowSurfaceTreatment = allowSurfaceTreatment,
        allowRuleBorderRouting = allowRuleBorderRouting,
        allowNeutralCardFillNormalization = allowNeutralCardFillNormalization,
    )
    val defaultBorder = when (role) {
        ThemedSurfaceRole.PANEL -> look.panelBorder
        ThemedSurfaceRole.VIEWPORT_OVERLAY -> look.viewportOverlayBorder
        ThemedSurfaceRole.CARD, ThemedSurfaceRole.TILE, ThemedSurfaceRole.BADGE -> look.cardBorder
    }
    val resolvedTonalElevation = resolveThemedSurfaceTonalElevation(
        look = look,
        styleElevation = style.tonalElevation,
        tonalElevation = tonalElevation,
        useShaderBackdrop = false,
    )
    val resolvedShadowElevation = resolveThemedSurfaceShadowElevation(
        look = look,
        styleElevation = style.shadowElevation,
        shadowElevation = shadowElevation,
        useShaderBackdrop = false,
    )
    val policy = resolveThemedSurfaceBackdropPolicy(
        surfaceTreatment = if (allowSurfaceTreatment) look.surfaceTreatment else SurfaceTreatment.STANDARD,
        colorScheme = colorScheme,
        glassEnabled = glassEnabled && allowSurfaceTreatment,
        resolvedContainerColor = style.containerColor,
        defaultBorder = defaultBorder,
        callerBorder = if (effectiveBorder != null) style.border else null,
        useDefaultBorder = useDefaultBorder,
        tonalElevation = resolvedTonalElevation,
        shadowElevation = resolvedShadowElevation,
        minBackdropAlpha = 0.7f,
        inFrostedHost = inFrostedHost,
        isSharpBevel = LookResolver.isSharpBevel(look),
        allowRuleBorderRouting = allowRuleBorderRouting,
    )
    return style to policy
}

@Composable
internal fun resolveThemedButtonColors(
    variant: ThemedButtonVariant,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(
        look = look,
        colorScheme = colorScheme,
        highContrast = LocalHighContrastEnabled.current,
    ),
): ButtonColors {
    val isGloss = look.surfaceTreatment == SurfaceTreatment.GLOSS
    val glossHighlight = if (isGloss) {
        ColorContrast.specularHighlightFor(colorScheme)
    } else {
        Color.Transparent
    }
    return when (variant) {
        ThemedButtonVariant.PRIMARY -> ButtonDefaults.buttonColors(
            containerColor = look.primaryButtonContainer,
            contentColor = if (isGloss) {
                ColorContrast.bestOnGlossedColor(
                    base = look.primaryButtonContainer,
                    highlight = glossHighlight,
                    preferred = look.primaryButtonContent,
                    alternate = colorScheme.onSurface,
                    minRatio = ColorContrast.WCAG_AA_TEXT,
                )
            } else {
                look.primaryButtonContent
            },
            disabledContainerColor = stateTokens.buttonPrimaryDisabledContainerColor,
            disabledContentColor = stateTokens.buttonPrimaryDisabledContentColor,
        )

        ThemedButtonVariant.TONAL -> ButtonDefaults.filledTonalButtonColors(
            containerColor = look.tonalButtonContainer,
            contentColor = if (isGloss) {
                ColorContrast.bestOnGlossedColor(
                    base = look.tonalButtonContainer,
                    highlight = glossHighlight,
                    preferred = look.tonalButtonContent,
                    alternate = colorScheme.onSurface,
                    minRatio = ColorContrast.WCAG_AA_TEXT,
                )
            } else {
                look.tonalButtonContent
            },
            disabledContainerColor = stateTokens.buttonTonalDisabledContainerColor,
            disabledContentColor = stateTokens.buttonTonalDisabledContentColor,
        )

        ThemedButtonVariant.OUTLINED -> ButtonDefaults.outlinedButtonColors(
            containerColor = Color.Transparent,
            contentColor = look.outlinedButtonContent,
            disabledContainerColor = stateTokens.buttonOutlinedDisabledContainerColor,
            disabledContentColor = stateTokens.buttonOutlinedDisabledContentColor,
        )

        ThemedButtonVariant.TEXT -> ButtonDefaults.textButtonColors(
            containerColor = Color.Transparent,
            contentColor = look.textButtonContent,
            disabledContainerColor = stateTokens.buttonTextDisabledContainerColor,
            disabledContentColor = stateTokens.buttonTextDisabledContentColor,
        )
    }
}

private fun opaqueOverBackground(color: Color, backgroundOpaque: Color): Color = if (color.alpha < 1f) {
    ColorContrast.blend(backgroundOpaque, color, color.alpha)
} else {
    color.copy(alpha = 1f)
}

private fun calibrateDisabledControlColors(
    enabledContainer: Color,
    rawEnabledContent: Color,
    disabledContainerColor: Color,
    disabledContentColor: Color,
    isFilled: Boolean,
    surfaceOpaque: Color,
    cardSurfaceOpaque: Color,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens,
    treatAlphaTintedEnabledContainerAsDefault: Boolean,
    nonFilledDefaultDisabledFallback: Pair<Color, Color>? = null,
): Pair<Color, Color> {
    val m3DefaultDisabledContent = colorScheme.onSurface.copy(alpha = 0.38f)
    val m3DefaultFilledDisabledContainer = colorScheme.onSurface.copy(alpha = 0.12f)
    val disabledContentIsM3Default = disabledContentColor == Color.Unspecified ||
        disabledContentColor == m3DefaultDisabledContent ||
        disabledContentColor == rawEnabledContent.copy(alpha = 0.38f)

    return if (isFilled) {
        val disabledContainerIsM3Default = disabledContainerColor == Color.Unspecified ||
            disabledContainerColor == m3DefaultFilledDisabledContainer ||
            (treatAlphaTintedEnabledContainerAsDefault && disabledContainerColor == enabledContainer.copy(alpha = 0.12f))
        val canPreserveExplicitDisabled = !disabledContainerIsM3Default && !disabledContentIsM3Default && run {
            val effContainerCard = opaqueOverBackground(disabledContainerColor, cardSurfaceOpaque)
            val effContainerSurface = opaqueOverBackground(disabledContainerColor, surfaceOpaque)
            val effContentCard = opaqueOverBackground(disabledContentColor, effContainerCard)
            val effContentSurface = opaqueOverBackground(disabledContentColor, effContainerSurface)
            ColorContrast.contrastRatio(effContentCard, effContainerCard) >= ColorContrast.WCAG_AA_CHROME &&
                ColorContrast.contrastRatio(effContentSurface, effContainerSurface) >= ColorContrast.WCAG_AA_CHROME
        }
        if (canPreserveExplicitDisabled) {
            disabledContainerColor to disabledContentColor
        } else if (!disabledContainerIsM3Default && disabledContainerColor == Color.Transparent) {
            val calibratedContent = ColorContrast.ensureMinContrastAgainstBoth(
                fg = ColorContrast.blend(opaqueOverBackground(rawEnabledContent, surfaceOpaque), surfaceOpaque, 0.32f),
                bg1 = cardSurfaceOpaque,
                bg2 = surfaceOpaque,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            Color.Transparent to calibratedContent
        } else {
            val baseContainerOpaque = opaqueOverBackground(enabledContainer, cardSurfaceOpaque)
            val calibratedContainer = if (!disabledContainerIsM3Default && disabledContainerColor.alpha > 0f) {
                opaqueOverBackground(disabledContainerColor, cardSurfaceOpaque)
            } else {
                ColorContrast.blend(cardSurfaceOpaque, baseContainerOpaque, stateTokens.disabledAlpha)
            }
            val seedContent = if (!disabledContentIsM3Default) {
                opaqueOverBackground(disabledContentColor, calibratedContainer)
            } else {
                ColorContrast.blend(
                    opaqueOverBackground(rawEnabledContent, baseContainerOpaque),
                    calibratedContainer,
                    0.32f,
                )
            }
            val calibratedContent = ColorContrast.ensureMinContrast(
                fg = seedContent,
                bg = calibratedContainer,
                minRatio = ColorContrast.WCAG_AA_CHROME,
            )
            calibratedContainer to calibratedContent
        }
    } else {
        val disabledContainerIsTransparent = disabledContainerColor == Color.Unspecified ||
            disabledContainerColor == Color.Transparent ||
            disabledContainerColor.alpha == 0f
        if (disabledContainerIsTransparent) {
            val canPreserveExplicitDisabled = !disabledContentIsM3Default && run {
                val effContentCard = opaqueOverBackground(disabledContentColor, cardSurfaceOpaque)
                val effContentSurface = opaqueOverBackground(disabledContentColor, surfaceOpaque)
                ColorContrast.contrastRatio(effContentCard, cardSurfaceOpaque) >= ColorContrast.WCAG_AA_CHROME &&
                    ColorContrast.contrastRatio(effContentSurface, surfaceOpaque) >= ColorContrast.WCAG_AA_CHROME
            }
            if (canPreserveExplicitDisabled) {
                Color.Transparent to disabledContentColor
            } else {
                val seedContent = if (!disabledContentIsM3Default) {
                    opaqueOverBackground(disabledContentColor, surfaceOpaque)
                } else {
                    ColorContrast.blend(opaqueOverBackground(rawEnabledContent, surfaceOpaque), surfaceOpaque, 0.32f)
                }
                val calibratedContent = ColorContrast.ensureMinContrastAgainstBoth(
                    fg = seedContent,
                    bg1 = cardSurfaceOpaque,
                    bg2 = surfaceOpaque,
                    minRatio = ColorContrast.WCAG_AA_CHROME,
                )
                Color.Transparent to calibratedContent
            }
        } else {
            val disabledContainerIsM3Default = disabledContainerColor == m3DefaultFilledDisabledContainer
            val canPreserveExplicitDisabled = !disabledContainerIsM3Default && !disabledContentIsM3Default && run {
                val effContainerCard = opaqueOverBackground(disabledContainerColor, cardSurfaceOpaque)
                val effContainerSurface = opaqueOverBackground(disabledContainerColor, surfaceOpaque)
                val effContentCard = opaqueOverBackground(disabledContentColor, effContainerCard)
                val effContentSurface = opaqueOverBackground(disabledContentColor, effContainerSurface)
                ColorContrast.contrastRatio(effContentCard, effContainerCard) >= ColorContrast.WCAG_AA_CHROME &&
                    ColorContrast.contrastRatio(effContentSurface, effContainerSurface) >= ColorContrast.WCAG_AA_CHROME
            }
            if (canPreserveExplicitDisabled) {
                disabledContainerColor to disabledContentColor
            } else if (disabledContainerIsM3Default) {
                nonFilledDefaultDisabledFallback ?: (
                    Color.Transparent to ColorContrast.ensureMinContrastAgainstBoth(
                        fg = ColorContrast.blend(opaqueOverBackground(rawEnabledContent, surfaceOpaque), surfaceOpaque, 0.32f),
                        bg1 = cardSurfaceOpaque,
                        bg2 = surfaceOpaque,
                        minRatio = ColorContrast.WCAG_AA_CHROME,
                    )
                    )
            } else {
                val calibratedContainer = opaqueOverBackground(disabledContainerColor, cardSurfaceOpaque)
                val calibratedContent = ColorContrast.ensureMinContrast(
                    fg = ColorContrast.blend(
                        opaqueOverBackground(rawEnabledContent, calibratedContainer),
                        calibratedContainer,
                        0.32f,
                    ),
                    bg = calibratedContainer,
                    minRatio = ColorContrast.WCAG_AA_CHROME,
                )
                calibratedContainer to calibratedContent
            }
        }
    }
}

/**
 * Calibrates caller-supplied [ButtonColors] so enabled colors are preserved on non-gloss themes,
 * [SurfaceTreatment.GLOSS] buttons maintain [ColorContrast.WCAG_AA_TEXT] readability via
 * [ColorContrast.bestOnGlossedColor], and uncalibrated Material 3 disabled defaults (or disabled
 * overrides failing [ColorContrast.WCAG_AA_CHROME]) are replaced with 3.0:1 calibrated colors.
 *
 * Pure Kotlin / Compose Color math with zero Android framework calls so it can be exhaustively
 * unit-tested across all 64 palettes × 21 layout packs on the JVM.
 */
internal fun calibrateThemedButtonColors(
    colors: ButtonColors,
    variant: ThemedButtonVariant,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(look, colorScheme),
): ButtonColors {
    val surfaceOpaque = colorScheme.surface.copy(alpha = 1f)
    val cardSurfaceOpaque = opaqueOverBackground(look.cardSurface, surfaceOpaque)
    val fallbackContent = when (variant) {
        ThemedButtonVariant.PRIMARY -> look.primaryButtonContent
        ThemedButtonVariant.TONAL -> look.tonalButtonContent
        ThemedButtonVariant.OUTLINED -> look.outlinedButtonContent
        ThemedButtonVariant.TEXT -> look.textButtonContent
    }
    val enabledContainer = colors.containerColor
    val isFilled = enabledContainer != Color.Unspecified && enabledContainer != Color.Transparent && enabledContainer.alpha > 0f
    val rawEnabledContent = if (colors.contentColor == Color.Unspecified) fallbackContent else colors.contentColor
    val resolvedEnabledContent = if (look.surfaceTreatment == SurfaceTreatment.GLOSS && isFilled) {
        val glossBase = opaqueOverBackground(enabledContainer, cardSurfaceOpaque)
        ColorContrast.bestOnGlossedColor(
            base = glossBase,
            highlight = ColorContrast.specularHighlightFor(colorScheme),
            preferred = rawEnabledContent,
            alternate = colorScheme.onSurface,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
    } else {
        colors.contentColor
    }

    val (resolvedDisabledContainer, resolvedDisabledContent) = calibrateDisabledControlColors(
        enabledContainer = enabledContainer,
        rawEnabledContent = rawEnabledContent,
        disabledContainerColor = colors.disabledContainerColor,
        disabledContentColor = colors.disabledContentColor,
        isFilled = isFilled,
        surfaceOpaque = surfaceOpaque,
        cardSurfaceOpaque = cardSurfaceOpaque,
        colorScheme = colorScheme,
        stateTokens = stateTokens,
        treatAlphaTintedEnabledContainerAsDefault = false,
        nonFilledDefaultDisabledFallback = null,
    )

    return colors.copy(
        containerColor = enabledContainer,
        contentColor = resolvedEnabledContent,
        disabledContainerColor = resolvedDisabledContainer,
        disabledContentColor = resolvedDisabledContent,
    )
}

/**
 * Calibrates caller-supplied [IconButtonColors] so enabled colors are preserved while
 * uncalibrated Material 3 disabled defaults (or disabled overrides failing
 * [ColorContrast.WCAG_AA_CHROME]) are replaced with 3.0:1 calibrated colors derived from
 * [ThemedControlStateTokens].
 */
internal fun calibrateThemedIconButtonColors(
    colors: IconButtonColors,
    isFilledTonal: Boolean,
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(look, colorScheme),
): IconButtonColors {
    val surfaceOpaque = colorScheme.surface.copy(alpha = 1f)
    val cardSurfaceOpaque = opaqueOverBackground(look.cardSurface, surfaceOpaque)
    val enabledContainer = colors.containerColor
    val hasFilledContainer = enabledContainer != Color.Unspecified &&
        enabledContainer != Color.Transparent &&
        enabledContainer.alpha > 0f
    val rawEnabledContent = if (colors.contentColor == Color.Unspecified) {
        if (isFilledTonal) colorScheme.onSecondaryContainer else colorScheme.onSurface
    } else {
        colors.contentColor
    }
    val resolvedEnabledContent = if (look.surfaceTreatment == SurfaceTreatment.GLOSS && hasFilledContainer) {
        val glossBase = opaqueOverBackground(enabledContainer, cardSurfaceOpaque)
        ColorContrast.bestOnGlossedColor(
            base = glossBase,
            highlight = ColorContrast.specularHighlightFor(colorScheme),
            preferred = rawEnabledContent,
            alternate = colorScheme.onSurface,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
    } else {
        colors.contentColor
    }

    val nonFilledDefaultDisabledFallback = if (isFilledTonal) {
        stateTokens.filledTonalIconButtonDisabledContainerColor to stateTokens.filledTonalIconButtonDisabledContentColor
    } else {
        stateTokens.iconButtonDisabledContainerColor to stateTokens.iconButtonDisabledContentColor
    }
    val (resolvedDisabledContainer, resolvedDisabledContent) = calibrateDisabledControlColors(
        enabledContainer = enabledContainer,
        rawEnabledContent = rawEnabledContent,
        disabledContainerColor = colors.disabledContainerColor,
        disabledContentColor = colors.disabledContentColor,
        isFilled = hasFilledContainer,
        surfaceOpaque = surfaceOpaque,
        cardSurfaceOpaque = cardSurfaceOpaque,
        colorScheme = colorScheme,
        stateTokens = stateTokens,
        treatAlphaTintedEnabledContainerAsDefault = true,
        nonFilledDefaultDisabledFallback = nonFilledDefaultDisabledFallback,
    )

    return colors.copy(
        containerColor = enabledContainer,
        contentColor = resolvedEnabledContent,
        disabledContainerColor = resolvedDisabledContainer,
        disabledContentColor = resolvedDisabledContent,
    )
}

@Composable
internal fun resolveThemedIconButtonColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(
        look = look,
        colorScheme = colorScheme,
        highContrast = LocalHighContrastEnabled.current,
    ),
): IconButtonColors = IconButtonDefaults.iconButtonColors(
    disabledContainerColor = stateTokens.iconButtonDisabledContainerColor,
    disabledContentColor = stateTokens.iconButtonDisabledContentColor,
)

internal fun resolveThemedFilledTonalIconButtonColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(look, colorScheme),
): IconButtonColors {
    val containerColor = colorScheme.secondaryContainer
    val contentColor = if (look.surfaceTreatment == SurfaceTreatment.GLOSS) {
        ColorContrast.bestOnGlossedColor(
            base = containerColor,
            highlight = ColorContrast.specularHighlightFor(colorScheme),
            preferred = colorScheme.onSecondaryContainer,
            alternate = colorScheme.onSurface,
            minRatio = ColorContrast.WCAG_AA_TEXT,
        )
    } else {
        colorScheme.onSecondaryContainer
    }
    return IconButtonColors(
        containerColor = containerColor,
        contentColor = contentColor,
        disabledContainerColor = stateTokens.filledTonalIconButtonDisabledContainerColor,
        disabledContentColor = stateTokens.filledTonalIconButtonDisabledContentColor,
    )
}

@Composable
internal fun resolveThemedDropdownMenuItemColors(
    look: ResolvedLook,
    colorScheme: ColorScheme,
    selected: Boolean?,
    stateTokens: ThemedControlStateTokens = ThemedControlStateTokens.resolve(
        look = look,
        colorScheme = colorScheme,
        highContrast = LocalHighContrastEnabled.current,
    ),
): MenuItemColors {
    val isSelected = selected == true
    val textColor = if (isSelected) {
        stateTokens.dropdownSelectedContentColor
    } else {
        stateTokens.dropdownUnselectedContentColor
    }
    val iconColor = if (isSelected) {
        stateTokens.dropdownSelectedIconColor
    } else {
        stateTokens.dropdownUnselectedContentColor
    }
    val disabledColor = if (isSelected) {
        stateTokens.dropdownSelectedDisabledContentColor
    } else {
        stateTokens.dropdownDisabledContentColor
    }
    return MenuDefaults.itemColors(
        textColor = textColor,
        leadingIconColor = iconColor,
        trailingIconColor = iconColor,
        disabledTextColor = disabledColor,
        disabledLeadingIconColor = disabledColor,
        disabledTrailingIconColor = disabledColor,
    )
}

internal data class ThemedClickableSurfaceColors(
    val containerColor: Color,
    val contentColor: Color,
    val border: BorderStroke?,
)

internal fun resolveThemedClickableSurfaceColors(
    enabled: Boolean,
    color: Color,
    contentColor: Color,
    border: BorderStroke?,
    highContrast: Boolean = false,
    surfaceColor: Color = Color.Unspecified,
): ThemedClickableSurfaceColors {
    if (enabled) {
        return ThemedClickableSurfaceColors(
            containerColor = color,
            contentColor = contentColor,
            border = border,
        )
    }
    val disabledAlpha = if (highContrast) {
        ThemedControlStateTokens.HIGH_CONTRAST_DISABLED_ALPHA
    } else {
        ThemedControlStateTokens.DISABLED_ALPHA
    }
    val disabledContentFloor = if (highContrast) {
        ThemedControlStateTokens.HIGH_CONTRAST_CHROME_FLOOR
    } else {
        ColorContrast.WCAG_AA_CHROME
    }
    val disabledBorderFloor = if (highContrast) {
        ThemedControlStateTokens.HIGH_CONTRAST_CHROME_FLOOR
    } else {
        ThemedControlStateTokens.DISABLED_BORDER_MIN_CONTRAST
    }
    val backdropOpaque = if (surfaceColor != Color.Unspecified) {
        surfaceColor.copy(alpha = 1f)
    } else {
        Color.Unspecified
    }
    val dimmedContainer = when {
        color == Color.Transparent -> Color.Transparent

        backdropOpaque != Color.Unspecified -> {
            val baseContainerOpaque = if (color.alpha < 1f) {
                ColorContrast.blend(backdropOpaque, color, color.alpha)
            } else {
                color.copy(alpha = 1f)
            }
            ColorContrast.blend(backdropOpaque, baseContainerOpaque, disabledAlpha)
        }

        else -> color.copy(alpha = color.alpha * disabledAlpha)
    }
    val contrastBg = when {
        dimmedContainer != Color.Transparent && dimmedContainer.alpha >= 1f -> dimmedContainer

        dimmedContainer != Color.Transparent && backdropOpaque != Color.Unspecified ->
            ColorContrast.blend(backdropOpaque, dimmedContainer, dimmedContainer.alpha)

        backdropOpaque != Color.Unspecified -> backdropOpaque

        color != Color.Transparent -> color.copy(alpha = 1f)

        else -> Color.Unspecified
    }
    val dimmedContent = if (contrastBg != Color.Unspecified) {
        ColorContrast.ensureMinContrast(
            fg = ColorContrast.blend(contrastBg, contentColor.copy(alpha = 1f), disabledAlpha),
            bg = contrastBg,
            minRatio = disabledContentFloor,
        )
    } else {
        contentColor.copy(alpha = contentColor.alpha * disabledAlpha)
    }
    val dimmedBorder = border?.let { stroke ->
        val solidColor = (stroke.brush as? SolidColor)?.value
        if (solidColor != null) {
            val resolvedBorderColor = if (contrastBg != Color.Unspecified) {
                ColorContrast.ensureMinContrast(
                    fg = ColorContrast.blend(contrastBg, solidColor.copy(alpha = 1f), disabledAlpha),
                    bg = contrastBg,
                    minRatio = disabledBorderFloor,
                )
            } else {
                solidColor.copy(alpha = solidColor.alpha * disabledAlpha)
            }
            LookResolver.borderStroke(color = resolvedBorderColor, width = stroke.width)
        } else {
            stroke
        }
    }
    return ThemedClickableSurfaceColors(
        containerColor = dimmedContainer,
        contentColor = dimmedContent,
        border = dimmedBorder,
    )
}
