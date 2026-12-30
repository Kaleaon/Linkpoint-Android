package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.resolveMacAquaGelStyle
import app.linkpoint.viewer.ui.components.resolveMacAquaPorcelainEnvelope
import app.linkpoint.viewer.world.ViewportHoverTarget
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Verifies Mac OS X Aqua (`SurfaceTreatment.AQUA_PORCELAIN`) frame style tokens, WCAG 2.2 AA
 * contrast across all 64 canonical palettes, opaque `1.0f` reduced-effects fallback
 * (`LocalGlassEffectsEnabled = false`), and Compose Robolectric rendering across all five 3D
 * world overlays.
 */
@RunWith(RobolectricTestRunner::class)
class MacAquaWorldOverlaysContrastTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun aquaTooltipCalloutAndLabelOverlaysMeetWcagAaAcrossAllPalettesAndGlassModes() {
        assertEquals(64, Palettes.ALL.size)
        val aquaPacks = LayoutPacks.ALL.filter {
            LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.AQUA_PORCELAIN
        }
        assertTrue("Expected at least one AQUA_PORCELAIN layout pack", aquaPacks.isNotEmpty())
        val backdrops = listOf("black" to Color.Black, "white" to Color.White)
        val failures = mutableListOf<String>()

        for (pack in aquaPacks) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra)
                assertEquals(SurfaceTreatment.AQUA_PORCELAIN, look.surfaceTreatment)

                for (glassEnabled in listOf(true, false)) {
                    val tag = "${pack.key}/${palette.key}(glass=$glassEnabled)"

                    // 1. ViewportHoverTooltipOverlay
                    val tooltip = resolveViewportHoverTooltipFrameStyle(
                        layout = pack,
                        look = look,
                        colorScheme = cs,
                        extraColors = extra,
                        glassEnabled = glassEnabled,
                    )
                    if (!tooltip.useAquaPorcelain) {
                        failures += "$tag/Tooltip: expected useAquaPorcelain=true"
                    }
                    if (!glassEnabled && tooltip.fillColor.alpha != 1f) {
                        failures += "$tag/Tooltip: expected opaque alpha 1.0f, got ${tooltip.fillColor.alpha}"
                    }
                    val tooltipGel = resolveMacAquaGelStyle(
                        containerColor = tooltip.fillColor,
                        primary = cs.primary,
                        scrim = cs.scrim,
                        specularHighlight = extra.specularHighlight,
                        foreground = cs.onSurface,
                        alternateForeground = cs.onPrimaryContainer,
                        minContrastRatio = ColorContrast.WCAG_AA_TEXT,
                    )
                    val tooltipEnvelope = resolveMacAquaPorcelainEnvelope(
                        fill = tooltip.fillColor,
                        highlight = tooltip.aquaHighlight,
                        shadow = tooltip.aquaShadow,
                        specularPeak = tooltipGel.specularPeakSurface,
                        isLight = tooltip.aquaIsLight,
                        glassEnabled = glassEnabled,
                    )
                    for ((bgName, bg) in backdrops) {
                        val composited = ColorContrast.compositeOver(tooltip.fillColor, bg)
                        val textRatio = ColorContrast.contrastRatio(tooltip.textColor, composited)
                        val borderRatio = ColorContrast.contrastRatio(tooltip.borderColor, composited)
                        if (textRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                            failures += "$tag/Tooltip($bgName): text ${"%.2f".format(textRatio)}:1 < 4.5:1"
                        }
                        if (borderRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                            failures += "$tag/Tooltip($bgName): border ${"%.2f".format(borderRatio)}:1 < 3.0:1"
                        }
                    }
                    for (envBg in tooltipEnvelope) {
                        val textRatio = ColorContrast.contrastRatio(tooltip.textColor, envBg)
                        val borderRatio = ColorContrast.contrastRatio(tooltip.borderColor, envBg)
                        if (textRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                            failures += "$tag/Tooltip(env): text ${"%.2f".format(textRatio)}:1 < 4.5:1"
                        }
                        if (borderRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                            failures += "$tag/Tooltip(env): border ${"%.2f".format(borderRatio)}:1 < 3.0:1"
                        }
                    }

                    // 2. MinimapResidentCalloutChrome
                    val callout = resolveMinimapResidentCalloutChrome(
                        layout = pack,
                        look = look,
                        colorScheme = cs,
                        extraColors = extra,
                        glassEnabled = glassEnabled,
                    )
                    if (!glassEnabled && callout.containerColor.alpha != 1f) {
                        failures += "$tag/Callout: expected opaque alpha 1.0f, got ${callout.containerColor.alpha}"
                    }
                    val calloutBorder = (callout.border?.brush as? SolidColor)?.value
                    assertNotNull("$tag/Callout: expected non-null border for MAC_AQUA", calloutBorder)
                    if (calloutBorder != null) {
                        for ((bgName, bg) in backdrops) {
                            val composited = ColorContrast.compositeOver(callout.containerColor, bg)
                            val borderRatio = ColorContrast.contrastRatio(calloutBorder, composited)
                            if (borderRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                                failures += "$tag/Callout($bgName): border ${"%.2f".format(borderRatio)}:1 < 3.0:1"
                            }
                        }
                    }

                    // 3. ProjectedWorldLabelOverlay (nameplate, hover text, chat & voice bubbles)
                    val labelStyle = resolveProjectedWorldLabelFrameStyle(
                        layout = pack,
                        look = look,
                        colorScheme = cs,
                        extraColors = extra,
                        glassEnabled = glassEnabled,
                    )
                    if (!labelStyle.useAquaPorcelain) {
                        failures += "$tag/Label: expected useAquaPorcelain=true"
                    }
                    if (!glassEnabled) {
                        if (labelStyle.nameplateFill.alpha != 1f) {
                            failures += "$tag/Label: nameplateFill must be opaque when glassEnabled=false"
                        }
                        if (labelStyle.hoverFill.alpha != 1f) {
                            failures += "$tag/Label: hoverFill must be opaque when glassEnabled=false"
                        }
                    }
                    val nameplateText = resolveNameplateTextColor(
                        rawColor = cs.onSurface,
                        pillFill = labelStyle.nameplateFill,
                        frostedEnvelope = labelStyle.nameplateEnvelope,
                    )
                    val hoverText = resolveHoverTextColor(
                        textColorArgb = 0xFF808080.toInt(),
                        pillFill = labelStyle.hoverFill,
                        frostedEnvelope = labelStyle.hoverEnvelope,
                    )
                    for (envBg in labelStyle.nameplateEnvelope) {
                        val nameRatio = ColorContrast.contrastRatio(nameplateText, envBg)
                        val borderRatio = ColorContrast.contrastRatio(labelStyle.borderColor, envBg)
                        if (nameRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                            failures += "$tag/Nameplate(env): text ${"%.2f".format(nameRatio)}:1 < 4.5:1"
                        }
                        if (borderRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                            failures += "$tag/Nameplate(env): border ${"%.2f".format(borderRatio)}:1 < 3.0:1"
                        }
                    }
                    for (envBg in labelStyle.hoverEnvelope) {
                        val hoverRatio = ColorContrast.contrastRatio(hoverText, envBg)
                        if (hoverRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                            failures += "$tag/Hover(env): text ${"%.2f".format(hoverRatio)}:1 < 4.5:1"
                        }
                    }

                    val bubbleChrome = resolveProjectedBubbleChromeColors(
                        frameStyle = labelStyle,
                        colorScheme = cs,
                        extraColors = extra,
                        look = look,
                        clampedBubbleOpacity = 0.88f,
                        glassEnabled = glassEnabled,
                    )
                    if (!glassEnabled) {
                        if (bubbleChrome.chatBubbleBaseFill.alpha != 1f) {
                            failures += "$tag/ChatBubble: expected opaque alpha 1.0f"
                        }
                        if (bubbleChrome.voiceBubbleBaseFill.alpha != 1f) {
                            failures += "$tag/VoiceBubble: expected opaque alpha 1.0f"
                        }
                    }
                    for (envBg in bubbleChrome.chatBubbleEnvelope) {
                        val textRatio = ColorContrast.contrastRatio(bubbleChrome.chatBubbleTextColor, envBg)
                        val borderRatio = ColorContrast.contrastRatio(bubbleChrome.chatBubbleBorderBaseColor, envBg)
                        if (textRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                            failures += "$tag/ChatBubble(env): text ${"%.2f".format(textRatio)}:1 < 4.5:1"
                        }
                        if (borderRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                            failures += "$tag/ChatBubble(env): border ${"%.2f".format(borderRatio)}:1 < 3.0:1"
                        }
                    }
                    for (envBg in bubbleChrome.voiceBubbleEnvelope) {
                        val textRatio = ColorContrast.contrastRatio(bubbleChrome.voiceBubbleTextColor, envBg)
                        val liveRatio = ColorContrast.contrastRatio(bubbleChrome.voiceBubbleLiveBorderColor, envBg)
                        val recentRatio = ColorContrast.contrastRatio(bubbleChrome.voiceBubbleRecentBorderColor, envBg)
                        if (textRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                            failures += "$tag/VoiceBubble(env): text ${"%.2f".format(textRatio)}:1 < 4.5:1"
                        }
                        if (liveRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                            failures += "$tag/VoiceBubble(env): liveBorder ${"%.2f".format(liveRatio)}:1 < 3.0:1"
                        }
                        if (recentRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                            failures += "$tag/VoiceBubble(env): recentBorder ${"%.2f".format(recentRatio)}:1 < 3.0:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Mac Aqua world overlays contrast failures (${failures.size}):\n" +
                failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun nonAquaPacksDoNotEnableAquaPorcelainFlags() {
        val cs = buildLinkpointColorScheme(Palettes.byKey("noir"), LayoutPacks.LIQUID_GLASS)
        val extra = buildLinkpointExtraColors(Palettes.byKey("noir"), LayoutPacks.LIQUID_GLASS)
        val frostedLook = LookResolver.resolve(LayoutPacks.LIQUID_GLASS, cs, extra)

        val tooltip = resolveViewportHoverTooltipFrameStyle(LayoutPacks.LIQUID_GLASS, frostedLook, cs, extra)
        assertFalse(tooltip.useAquaPorcelain)
        assertTrue(tooltip.useFrostedGlass)

        val labels = resolveProjectedWorldLabelFrameStyle(LayoutPacks.LIQUID_GLASS, frostedLook, cs, extra)
        assertFalse(labels.useAquaPorcelain)
        assertTrue(labels.useFrostedGlass)
    }

    @Test
    fun allMacAquaWorldOverlaysRenderCleanlyWithGlassEnabledAndDisabled() {
        val hoverFlow = MutableStateFlow<ViewportHoverTarget?>(
            ViewportHoverTarget(
                label = "Aqua Fountain",
                screenX = 160f,
                screenY = 180f,
            ),
        )
        val labelsFlow = MutableStateFlow(
            listOf(
                ProjectedWorldLabel(
                    kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
                    localId = 1L,
                    avatarFullId = UUID.randomUUID(),
                    text = "Aqua Resident",
                    secondaryText = "6m",
                    screenX = 200f,
                    screenY = 240f,
                    distanceMeters = 6f,
                ),
                ProjectedWorldLabel(
                    kind = ProjectedWorldLabelKind.HOVER_TEXT,
                    localId = 2L,
                    text = "Click to sit",
                    textColorArgb = 0xFFFFFFFF.toInt(),
                    screenX = 200f,
                    screenY = 300f,
                    distanceMeters = 8f,
                ),
            ),
        )
        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        )
        var glassEnabled by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("aqua_pinstripe"),
                layout = LayoutPacks.MAC_AQUA,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(modifier = Modifier.size(400.dp, 800.dp)) {
                        ViewportHoverTooltipOverlay(
                            hoveredTargetFlow = hoverFlow,
                            visible = true,
                        )
                        ProjectedWorldLabelOverlay(
                            labelsFlow = labelsFlow,
                            visible = true,
                            allowAvatarNames = true,
                        )
                        VirtualTouchJoystick(
                            horizontalMode = JoystickHorizontalMode.TURN,
                            onStateChanged = {},
                        )
                        WorldRadialPieMenuContent(
                            targetName = "Aqua Fountain",
                            anchorXPx = 200f,
                            anchorYPx = 400f,
                            slices = slices,
                            onSelectAction = {},
                            onMoreActions = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_mouse_hover_tooltip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_projected_label_overlay").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_radial_pie_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_radial_ring").assertIsDisplayed()

        glassEnabled = false
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_mouse_hover_tooltip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_projected_label_overlay").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_radial_pie_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_radial_ring").assertIsDisplayed()
    }
}
