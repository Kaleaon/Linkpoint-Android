package app.linkpoint.viewer.ui.components

import androidx.compose.ui.graphics.Color
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LcarsToggleSurfaceEnvelopeContrastTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun disabledLcarsToggleBordersMeetChromeFloorAcrossFullSurfaceEnvelopeAndAll64Palettes() {
        assertEquals("Expected canonical 64-palette sweep", 64, Palettes.ALL.size)

        for (highContrast in listOf(false, true)) {
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            for (palette in Palettes.ALL) {
                val colorScheme = buildLinkpointColorScheme(
                    palette = palette,
                    layout = LayoutPacks.LCARS,
                    highContrast = highContrast,
                )
                val extra = buildLinkpointExtraColors(
                    palette = palette,
                    layout = LayoutPacks.LCARS,
                    scheme = colorScheme,
                    highContrast = highContrast,
                )
                val resolved = LookResolver.resolve(
                    LayoutPacks.LCARS,
                    colorScheme,
                    extra,
                    highContrast = highContrast,
                )
                val stateTokens = ThemedControlStateTokens.resolve(
                    look = resolved,
                    colorScheme = colorScheme,
                    trackFill = extra.trackFill,
                    highContrast = highContrast,
                )
                val surfaceOpaque = colorScheme.surface.copy(alpha = 1f)
                val opaqueOverSurface: (Color) -> Color = { color ->
                    if (color.alpha < 1f) {
                        ColorContrast.blend(surfaceOpaque, color, color.alpha)
                    } else {
                        color.copy(alpha = 1f)
                    }
                }
                val surfaceEnvelope = listOf(
                    "cardSurface" to opaqueOverSurface(resolved.cardSurface),
                    "background" to opaqueOverSurface(colorScheme.background),
                    "surface" to surfaceOpaque,
                    "surfaceContainer" to opaqueOverSurface(colorScheme.surfaceContainer),
                    "surfaceContainerHigh" to opaqueOverSurface(colorScheme.surfaceContainerHigh),
                    "surfaceContainerHighest" to opaqueOverSurface(colorScheme.surfaceContainerHighest),
                )
                val cardSurfaceOpaque = surfaceEnvelope.first().second

                for (checked in listOf(false, true)) {
                    val ctx = "${palette.key} highContrast=$highContrast checked=$checked"
                    val enabledCheckbox = resolveLcarsCheckboxColors(
                        look = resolved,
                        colorScheme = colorScheme,
                        stateTokens = stateTokens,
                        checked = checked,
                        enabled = true,
                    )
                    val disabledCheckbox = resolveLcarsCheckboxColors(
                        look = resolved,
                        colorScheme = colorScheme,
                        stateTokens = stateTokens,
                        checked = checked,
                        enabled = false,
                    )
                    val enabledSwitch = resolveLcarsSwitchColors(
                        look = resolved,
                        colorScheme = colorScheme,
                        stateTokens = stateTokens,
                        checked = checked,
                        enabled = true,
                    )
                    val disabledSwitch = resolveLcarsSwitchColors(
                        look = resolved,
                        colorScheme = colorScheme,
                        stateTokens = stateTokens,
                        checked = checked,
                        enabled = false,
                    )
                    val enabledRadio = resolveLcarsRadioColors(
                        look = resolved,
                        colorScheme = colorScheme,
                        stateTokens = stateTokens,
                        selected = checked,
                        enabled = true,
                    )
                    val disabledRadio = resolveLcarsRadioColors(
                        look = resolved,
                        colorScheme = colorScheme,
                        stateTokens = stateTokens,
                        selected = checked,
                        enabled = false,
                    )

                    assertToggleContrast(
                        controlName = "checkbox",
                        ctx = ctx,
                        fill = disabledCheckbox.boxFill,
                        border = disabledCheckbox.border,
                        foreground = disabledCheckbox.checkTint,
                        enabledFill = enabledCheckbox.boxFill,
                        cardSurfaceOpaque = cardSurfaceOpaque,
                        disabledAlpha = stateTokens.disabledAlpha,
                        highContrast = highContrast,
                        chromeFloor = chromeFloor,
                        surfaceEnvelope = surfaceEnvelope,
                    )
                    assertToggleContrast(
                        controlName = "switch",
                        ctx = ctx,
                        fill = disabledSwitch.trackFill,
                        border = disabledSwitch.border,
                        foreground = disabledSwitch.foreground,
                        enabledFill = enabledSwitch.trackFill,
                        cardSurfaceOpaque = cardSurfaceOpaque,
                        disabledAlpha = stateTokens.disabledAlpha,
                        highContrast = highContrast,
                        chromeFloor = chromeFloor,
                        surfaceEnvelope = surfaceEnvelope,
                    )
                    assertToggleContrast(
                        controlName = "radio",
                        ctx = ctx,
                        fill = disabledRadio.ringFill,
                        border = disabledRadio.border,
                        foreground = disabledRadio.indicatorFill,
                        enabledFill = enabledRadio.ringFill,
                        cardSurfaceOpaque = cardSurfaceOpaque,
                        disabledAlpha = stateTokens.disabledAlpha,
                        highContrast = highContrast,
                        chromeFloor = chromeFloor,
                        surfaceEnvelope = surfaceEnvelope,
                    )
                }
            }
        }
    }

    @Test
    fun disabledLcarsToggleBordersClampWithCustomTranslucentCardSurface() {
        val palette = Palettes.ALL.first()
        for (highContrast in listOf(false, true)) {
            val chromeFloor = ColorContrast.chromeFloor(highContrast)
            val colorScheme = buildLinkpointColorScheme(
                palette = palette,
                layout = LayoutPacks.LCARS,
                highContrast = highContrast,
            )
            val extra = buildLinkpointExtraColors(
                palette = palette,
                layout = LayoutPacks.LCARS,
                scheme = colorScheme,
                highContrast = highContrast,
            )
            val baseLook = LookResolver.resolve(
                LayoutPacks.LCARS,
                colorScheme,
                extra,
                highContrast = highContrast,
            )
            val customLook = baseLook.copy(
                cardSurface = colorScheme.surfaceContainerHighest.copy(alpha = 0.85f),
            )
            val stateTokens = ThemedControlStateTokens.resolve(
                look = customLook,
                colorScheme = colorScheme,
                trackFill = extra.trackFill,
                highContrast = highContrast,
            )
            val surfaceOpaque = colorScheme.surface.copy(alpha = 1f)
            val cardSurfaceOpaque = ColorContrast.blend(
                surfaceOpaque,
                customLook.cardSurface,
                customLook.cardSurface.alpha,
            )
            val backgroundOpaque = colorScheme.background.copy(alpha = 1f)
            val highestOpaque = colorScheme.surfaceContainerHighest.copy(alpha = 1f)

            for (checked in listOf(false, true)) {
                val disabledCheckbox = resolveLcarsCheckboxColors(
                    look = customLook,
                    colorScheme = colorScheme,
                    stateTokens = stateTokens,
                    checked = checked,
                    enabled = false,
                )
                val disabledSwitch = resolveLcarsSwitchColors(
                    look = customLook,
                    colorScheme = colorScheme,
                    stateTokens = stateTokens,
                    checked = checked,
                    enabled = false,
                )
                val disabledRadio = resolveLcarsRadioColors(
                    look = customLook,
                    colorScheme = colorScheme,
                    stateTokens = stateTokens,
                    selected = checked,
                    enabled = false,
                )

                for (border in listOf(disabledCheckbox.border, disabledSwitch.border, disabledRadio.border)) {
                    assertEquals(1f, border.alpha, 0.0001f)
                    assertTrue(ColorContrast.contrastRatio(border, cardSurfaceOpaque) >= chromeFloor)
                    assertTrue(ColorContrast.contrastRatio(border, backgroundOpaque) >= chromeFloor)
                    assertTrue(ColorContrast.contrastRatio(border, highestOpaque) >= chromeFloor)
                }
            }
        }
    }

    private fun assertToggleContrast(
        controlName: String,
        ctx: String,
        fill: Color,
        border: Color,
        foreground: Color,
        enabledFill: Color,
        cardSurfaceOpaque: Color,
        disabledAlpha: Float,
        highContrast: Boolean,
        chromeFloor: Double,
        surfaceEnvelope: List<Pair<String, Color>>,
    ) {
        assertEquals("Disabled LCARS $controlName fill must be opaque for $ctx", 1f, fill.alpha, 0.0001f)
        assertEquals("Disabled LCARS $controlName border must be opaque for $ctx", 1f, border.alpha, 0.0001f)
        assertEquals("Disabled LCARS $controlName foreground must be opaque for $ctx", 1f, foreground.alpha, 0.0001f)

        val fgRatio = ColorContrast.contrastRatio(foreground, fill)
        assertTrue(
            "Disabled LCARS $controlName foreground contrast ($fgRatio) must be >= $chromeFloor for $ctx",
            fgRatio >= chromeFloor,
        )

        if (!highContrast) {
            val enabledFillOpaque = if (enabledFill.alpha < 1f) {
                ColorContrast.blend(cardSurfaceOpaque, enabledFill, enabledFill.alpha)
            } else {
                enabledFill.copy(alpha = 1f)
            }
            val expectedAaFill = ColorContrast.blend(cardSurfaceOpaque, enabledFillOpaque, disabledAlpha)
            assertEquals("AA disabled LCARS $controlName fill must stay unchanged for $ctx", expectedAaFill, fill)
        }

        val borderVsFillRatio = ColorContrast.contrastRatio(border, fill)
        assertTrue(
            "Disabled LCARS $controlName border contrast ($borderVsFillRatio) over fill must be >= $chromeFloor for $ctx",
            borderVsFillRatio >= chromeFloor,
        )
        for ((surfaceName, surfaceColor) in surfaceEnvelope) {
            val borderVsSurfaceRatio = ColorContrast.contrastRatio(border, surfaceColor)
            assertTrue(
                "Disabled LCARS $controlName border contrast ($borderVsSurfaceRatio) over $surfaceName must be >= $chromeFloor for $ctx",
                borderVsSurfaceRatio >= chromeFloor,
            )
        }
    }
}
