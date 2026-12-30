package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.hudOverlayBorderColor
import app.linkpoint.viewer.theme.hudOverlaySurface
import app.linkpoint.viewer.ui.components.resolveLiquidGlassCanvasTint
import app.linkpoint.viewer.ui.components.resolveLiquidGlassCanvasTokens
import app.linkpoint.viewer.world.ViewportHoverTarget
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Verifies Liquid Glass (`SurfaceTreatment.FROSTED`) canvas rendering, opaque `1.0f` disabled-glass
 * fallback (`LocalGlassEffectsEnabled = false`), and WCAG 2.1 AA text (`>= 4.5:1`) and chrome
 * border (`>= 3.0:1`) contrast across all 64 canonical palettes (128 standard/void modes) for
 * [ViewportHoverTooltipOverlay], [ProjectedWorldLabelOverlay], [SoundRadarOverlay],
 * [resolveMinimapResidentCalloutChrome], and `ColorScheme.hudOverlaySurface`.
 */
@RunWith(RobolectricTestRunner::class)
class ViewportCanvasLiquidGlassContrastTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun lowOpacityDarkCanvasTintCalibratesActualSeparateSpecularLayer() {
        val initial = ColorContrast.resolveLiquidGlassTint(
            baseTint = Color.Black,
            alpha = 0.56f,
            highlight = Color.White,
            isLight = false,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
        )
        fun actualTop(tint: Color, scene: Color): Color = Color.White.copy(alpha = 0.06f).compositeOver(tint.compositeOver(scene))
        assertTrue(ColorContrast.contrastRatio(Color.White, actualTop(initial, Color.White)) < ColorContrast.WCAG_AA_TEXT)
        val corrected = resolveLiquidGlassCanvasTint(
            baseTint = Color.Black,
            alpha = 0.56f,
            highlight = Color.White,
            isLight = false,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
        )
        for (scene in listOf(Color.Black, Color.White)) {
            assertTrue(ColorContrast.contrastRatio(Color.White, actualTop(corrected, scene)) >= ColorContrast.WCAG_AA_TEXT)
        }
        assertTrue(corrected.alpha > initial.alpha)
    }

    @Test
    fun hudOverlaySurfaceAndBorderCollapseToOpaqueWhenGlassDisabled() {
        assertEquals(64, Palettes.ALL.size)
        val packs = listOf(
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
            LayoutPacks.POLISHED,
            LayoutPacks.M3_EXPRESSIVE,
            LayoutPacks.CYBERPUNK,
            LayoutPacks.METRO,
        )
        for (palette in Palettes.ALL) {
            for (pack in packs) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra)

                val opaqueSurface = cs.hudOverlaySurface(look, glassEnabled = false)
                assertEquals(
                    "${palette.key}×${pack.key}: hudOverlaySurface(glassEnabled=false) must be opaque",
                    1f,
                    opaqueSurface.alpha,
                    0.0001f,
                )

                val opaqueCustom = cs.hudOverlaySurface(look, cs.surfaceContainerLow, glassEnabled = false)
                assertEquals(
                    "${palette.key}×${pack.key}: hudOverlaySurface(baseColor, glassEnabled=false) must be opaque",
                    1f,
                    opaqueCustom.alpha,
                    0.0001f,
                )

                val opaqueBorder = cs.hudOverlayBorderColor(look, glassEnabled = false)
                assertEquals(
                    "${palette.key}×${pack.key}: hudOverlayBorderColor(glassEnabled=false) must be opaque",
                    1f,
                    opaqueBorder.alpha,
                    0.0001f,
                )
                val borderRatio = ColorContrast.contrastRatio(opaqueBorder, opaqueSurface)
                assertTrue(
                    "${palette.key}×${pack.key}: opaque border contrast $borderRatio < 3.0",
                    borderRatio >= ColorContrast.WCAG_AA_CHROME - 0.01,
                )

                val callout = resolveMinimapResidentCalloutChrome(
                    layout = pack,
                    look = look,
                    colorScheme = cs,
                    extraColors = extra,
                    glassEnabled = false,
                )
                assertEquals(
                    "${palette.key}×${pack.key}: minimap callout must collapse to 1.0f when glassEnabled=false",
                    1f,
                    callout.containerColor.alpha,
                    0.0001f,
                )
            }
        }
    }

    @Test
    fun frostedViewportOverlaysMeetWcagAaAcrossAll128CanonicalPaletteModes() {
        assertEquals(64, Palettes.ALL.size)
        val modes = listOf(
            "standard" to LayoutPacks.LIQUID_GLASS,
            "void" to LayoutPacks.ORBITAL,
        )
        val backdrops = listOf(
            "black" to Color.Black,
            "white" to Color.White,
        )
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, pack) in modes) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra)
                assertEquals(SurfaceTreatment.FROSTED, look.surfaceTreatment)

                for (glassEnabled in listOf(true, false)) {
                    val tag = "${palette.key}+$modeName(glass=$glassEnabled)"

                    // 1. ViewportHoverTooltipOverlay
                    val tooltip = resolveViewportHoverTooltipFrameStyle(
                        layout = pack,
                        look = look,
                        colorScheme = cs,
                        extraColors = extra,
                        glassEnabled = glassEnabled,
                    )
                    if (tooltip.useFrostedGlass != glassEnabled) {
                        failures += "$tag/Tooltip: useFrostedGlass=${tooltip.useFrostedGlass}, expected $glassEnabled"
                    }
                    if (!glassEnabled && tooltip.fillColor.alpha != 1f) {
                        failures += "$tag/Tooltip: expected opaque alpha 1.0f, got ${tooltip.fillColor.alpha}"
                    }
                    val tooltipTokens = resolveLiquidGlassCanvasTokens(
                        baseTint = cs.hudOverlaySurface(look, glassEnabled = glassEnabled),
                        look = look,
                        colorScheme = cs,
                        extraColors = extra,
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
                    for (envBg in tooltipTokens.compositeEnvelope) {
                        val textRatio = ColorContrast.contrastRatio(tooltip.textColor, envBg)
                        val borderRatio = ColorContrast.contrastRatio(tooltip.borderColor, envBg)
                        if (textRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                            failures += "$tag/Tooltip(envelope): text ${"%.2f".format(textRatio)}:1 < 4.5:1"
                        }
                        if (borderRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                            failures += "$tag/Tooltip(envelope): border ${"%.2f".format(borderRatio)}:1 < 3.0:1"
                        }
                    }

                    // 2. SoundRadarOverlay caption pills
                    val pill = resolveSoundRadarCaptionPillContrastColors(
                        colorScheme = cs,
                        extra = extra,
                        look = look,
                        glassEnabled = glassEnabled,
                    )
                    if (!glassEnabled && pill.fill.alpha != 1f) {
                        failures += "$tag/SoundRadarPill: expected opaque alpha 1.0f, got ${pill.fill.alpha}"
                    }
                    for ((bgName, bg) in backdrops) {
                        val composited = ColorContrast.compositeOver(pill.fill, bg)
                        for ((label, fg) in listOf(
                            "speakerText" to pill.speakerText,
                            "distanceText" to pill.distanceText,
                            "captionText" to pill.captionText,
                        )) {
                            val ratio = ColorContrast.contrastRatio(fg, composited)
                            if (ratio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                                failures += "$tag/SoundRadarPill($bgName): $label ${"%.2f".format(ratio)}:1 < 4.5:1"
                            }
                        }
                        for ((label, fg) in listOf(
                            "borderLive" to pill.borderLive,
                            "borderRecent" to pill.borderRecent,
                            "chevron" to pill.chevron,
                        )) {
                            val ratio = ColorContrast.contrastRatio(fg, composited)
                            if (ratio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                                failures += "$tag/SoundRadarPill($bgName): $label ${"%.2f".format(ratio)}:1 < 3.0:1"
                            }
                        }
                    }

                    // 3. ProjectedWorldLabelOverlay (nameplate, hover text, chat bubble, voice bubble)
                    val labelStyle = resolveProjectedWorldLabelFrameStyle(
                        layout = pack,
                        look = look,
                        colorScheme = cs,
                        extraColors = extra,
                        glassEnabled = glassEnabled,
                    )
                    if (labelStyle.useFrostedGlass != glassEnabled) {
                        failures += "$tag/ProjectedLabel: useFrostedGlass=${labelStyle.useFrostedGlass}, expected $glassEnabled"
                    }
                    val bubbleChrome = resolveProjectedBubbleChromeColors(
                        frameStyle = labelStyle,
                        colorScheme = cs,
                        extraColors = extra,
                        look = look,
                        clampedBubbleOpacity = 0.85f,
                        glassEnabled = glassEnabled,
                    )
                    if (!glassEnabled) {
                        if (labelStyle.nameplateFill.alpha != 1f) {
                            failures += "$tag/Nameplate: expected 1.0f alpha, got ${labelStyle.nameplateFill.alpha}"
                        }
                        if (labelStyle.hoverFill.alpha != 1f) {
                            failures += "$tag/HoverText: expected 1.0f alpha, got ${labelStyle.hoverFill.alpha}"
                        }
                        if (bubbleChrome.chatBubbleBaseFill.alpha != 1f) {
                            failures += "$tag/ChatBubble: expected 1.0f alpha, got ${bubbleChrome.chatBubbleBaseFill.alpha}"
                        }
                        if (bubbleChrome.voiceBubbleBaseFill.alpha != 1f) {
                            failures += "$tag/VoiceBubble: expected 1.0f alpha, got ${bubbleChrome.voiceBubbleBaseFill.alpha}"
                        }
                    }
                    val nameplateText = resolveNameplateTextColor(
                        rawColor = if (labelStyle.useFrostedGlass) look.liquidGlassForeground else cs.onSurface,
                        pillFill = labelStyle.nameplateFill,
                        frostedEnvelope = labelStyle.nameplateEnvelope,
                    )
                    val distanceText = resolveNameplateTextColor(
                        rawColor = cs.onSurfaceVariant,
                        pillFill = labelStyle.nameplateFill,
                        frostedEnvelope = labelStyle.nameplateEnvelope,
                    )
                    val hoverText = resolveHoverTextColor(
                        textColorArgb = 0xFF808080.toInt(),
                        pillFill = labelStyle.hoverFill,
                        frostedEnvelope = labelStyle.hoverEnvelope,
                    )
                    for ((bgName, bg) in backdrops) {
                        val npBg = ColorContrast.compositeOver(labelStyle.nameplateFill, bg)
                        val hvBg = ColorContrast.compositeOver(labelStyle.hoverFill, bg)
                        val chatBg = ColorContrast.compositeOver(bubbleChrome.chatBubbleBaseFill, bg)
                        val voiceBg = ColorContrast.compositeOver(bubbleChrome.voiceBubbleBaseFill, bg)

                        if (ColorContrast.contrastRatio(nameplateText, npBg) < ColorContrast.WCAG_AA_TEXT - 0.01) {
                            failures += "$tag/Nameplate($bgName): title contrast < 4.5:1"
                        }
                        if (ColorContrast.contrastRatio(distanceText, npBg) < ColorContrast.WCAG_AA_TEXT - 0.01) {
                            failures += "$tag/Nameplate($bgName): distance contrast < 4.5:1"
                        }
                        if (ColorContrast.contrastRatio(labelStyle.borderColor, npBg) < ColorContrast.WCAG_AA_CHROME - 0.01) {
                            failures += "$tag/Nameplate($bgName): border contrast < 3.0:1"
                        }
                        if (ColorContrast.contrastRatio(hoverText, hvBg) < ColorContrast.WCAG_AA_TEXT - 0.01) {
                            failures += "$tag/HoverText($bgName): text contrast < 4.5:1"
                        }
                        if (ColorContrast.contrastRatio(bubbleChrome.chatBubbleTextColor, chatBg) < ColorContrast.WCAG_AA_TEXT - 0.01) {
                            failures += "$tag/ChatBubble($bgName): text contrast < 4.5:1"
                        }
                        if (ColorContrast.contrastRatio(bubbleChrome.voiceBubbleTextColor, voiceBg) < ColorContrast.WCAG_AA_TEXT - 0.01) {
                            failures += "$tag/VoiceBubble($bgName): text contrast < 4.5:1"
                        }
                        val liveBorderRatio = ColorContrast.contrastRatio(bubbleChrome.voiceBubbleLiveBorderColor, voiceBg)
                        if (liveBorderRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                            failures += "$tag/VoiceBubble($bgName): live border ${"%.2f".format(liveBorderRatio)}:1 < 3.0:1"
                        }
                        val recentBorderRatio = ColorContrast.contrastRatio(bubbleChrome.voiceBubbleRecentBorderColor, voiceBg)
                        if (recentBorderRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                            failures += "$tag/VoiceBubble($bgName): recent border ${"%.2f".format(recentBorderRatio)}:1 < 3.0:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Frosted viewport overlay WCAG AA failures (${failures.size}):\n${failures.take(25).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun nonFrostedVoiceBubbleBordersMeetWcagAaAcrossAll64PalettesIncludingNoirAndEmerald() {
        assertEquals(64, Palettes.ALL.size)
        val packs = listOf(
            LayoutPacks.M3_EXPRESSIVE,
            LayoutPacks.METRO,
            LayoutPacks.CYBERPUNK,
            LayoutPacks.FRUTIGER_AERO,
        )
        val failures = mutableListOf<String>()
        for (palette in Palettes.ALL) {
            for (pack in packs) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra)

                for (glassEnabled in listOf(true, false)) {
                    val frameStyle = resolveProjectedWorldLabelFrameStyle(
                        layout = pack,
                        look = look,
                        colorScheme = cs,
                        extraColors = extra,
                        glassEnabled = glassEnabled,
                    )
                    val bubbleChrome = resolveProjectedBubbleChromeColors(
                        frameStyle = frameStyle,
                        colorScheme = cs,
                        extraColors = extra,
                        look = look,
                        clampedBubbleOpacity = 0.85f,
                        glassEnabled = glassEnabled,
                    )
                    if (!glassEnabled) {
                        assertEquals(1f, frameStyle.nameplateFill.alpha, 0.0001f)
                        assertEquals(1f, frameStyle.hoverFill.alpha, 0.0001f)
                        assertEquals(1f, bubbleChrome.chatBubbleBaseFill.alpha, 0.0001f)
                        assertEquals(1f, bubbleChrome.voiceBubbleBaseFill.alpha, 0.0001f)
                    }
                    for (backdrop in listOf(Color.Black, Color.White)) {
                        val voiceBg = ColorContrast.compositeOver(bubbleChrome.voiceBubbleBaseFill, backdrop)
                        val liveRatio = ColorContrast.contrastRatio(bubbleChrome.voiceBubbleLiveBorderColor, voiceBg)
                        val recentRatio = ColorContrast.contrastRatio(bubbleChrome.voiceBubbleRecentBorderColor, voiceBg)
                        val textRatio = ColorContrast.contrastRatio(bubbleChrome.voiceBubbleTextColor, voiceBg)
                        if (liveRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                            failures += "${palette.key}×${pack.key}(glass=$glassEnabled): voice live border ${"%.2f".format(liveRatio)}:1 < 3.0:1"
                        }
                        if (recentRatio < ColorContrast.WCAG_AA_CHROME - 0.01) {
                            failures += "${palette.key}×${pack.key}(glass=$glassEnabled): voice recent border ${"%.2f".format(recentRatio)}:1 < 3.0:1"
                        }
                        if (textRatio < ColorContrast.WCAG_AA_TEXT - 0.01) {
                            failures += "${palette.key}×${pack.key}(glass=$glassEnabled): voice text ${"%.2f".format(textRatio)}:1 < 4.5:1"
                        }
                    }
                }
            }
        }
        assertTrue(
            "Non-frosted voice bubble WCAG AA failures (${failures.size}):\n${failures.take(25).joinToString("\n")}",
            failures.isEmpty(),
        )
    }

    @Test
    fun specialCornerAndGlossPathsRemainPreserved() {
        val palette = Palettes.byKey("noir")

        // CHAMFER
        run {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK)
            val look = LookResolver.resolve(LayoutPacks.CYBERPUNK, cs, extra)
            val tooltip = resolveViewportHoverTooltipFrameStyle(LayoutPacks.CYBERPUNK, look, cs, extra, glassEnabled = true)
            assertEquals(HudOverlayCornerStyle.CHAMFER, tooltip.cornerStyle)
            assertFalse(tooltip.useFrostedGlass)
            assertFalse(tooltip.useAeroGloss)
        }

        // BEVEL (WIN95)
        run {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.WIN95)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.WIN95)
            val look = LookResolver.resolve(LayoutPacks.WIN95, cs, extra)
            val tooltip = resolveViewportHoverTooltipFrameStyle(LayoutPacks.WIN95, look, cs, extra, glassEnabled = true)
            assertEquals(HudOverlayCornerStyle.SHARP, tooltip.cornerStyle)
            assertEquals(1f, tooltip.fillColor.alpha, 0.0001f)
            assertFalse(tooltip.useFrostedGlass)
        }

        // GLOSS (FRUTIGER_AERO)
        run {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.FRUTIGER_AERO)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.FRUTIGER_AERO)
            val look = LookResolver.resolve(LayoutPacks.FRUTIGER_AERO, cs, extra)
            val tooltip = resolveViewportHoverTooltipFrameStyle(LayoutPacks.FRUTIGER_AERO, look, cs, extra, glassEnabled = true)
            assertTrue(tooltip.useAeroGloss)
            assertFalse(tooltip.useFrostedGlass)
        }
    }

    @Test
    fun allThreeOverlaysRenderCleanlyUnderLiquidGlassEnabledAndDisabled() {
        val hoverFlow = MutableStateFlow<ViewportHoverTarget?>(
            ViewportHoverTarget(
                label = "Crystal Fountain",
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
                    text = "Kalea Resident",
                    secondaryText = "8m",
                    screenX = 200f,
                    screenY = 260f,
                    distanceMeters = 8f,
                ),
                ProjectedWorldLabel(
                    kind = ProjectedWorldLabelKind.HOVER_TEXT,
                    localId = 2L,
                    text = "Welcome to Linkpoint",
                    textColorArgb = 0xFFFFFFFF.toInt(),
                    screenX = 200f,
                    screenY = 340f,
                    distanceMeters = 5f,
                ),
                ProjectedWorldLabel(
                    kind = ProjectedWorldLabelKind.CHAT_BUBBLE,
                    localId = 1L,
                    text = "Hello from the plaza!",
                    screenX = 200f,
                    screenY = 220f,
                    distanceMeters = 8f,
                    alpha = 0.85f,
                ),
                ProjectedWorldLabel(
                    kind = ProjectedWorldLabelKind.VOICE_CAPTION_BUBBLE,
                    localId = 1L,
                    avatarFullId = UUID.randomUUID(),
                    text = "Testing 3D spatial voice.",
                    screenX = 200f,
                    screenY = 170f,
                    distanceMeters = 8f,
                    alpha = 0.9f,
                    isLiveVoice = true,
                ),
            ),
        )
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "voice-offscreen-1",
                    kind = SoundRadarBlipKind.VOICE,
                    sourceId = UUID.randomUUID(),
                    label = "Offscreen Speaker",
                    captionText = "Over by the north bridge!",
                    captionIsLive = true,
                    captionTimestampMs = 1_000L,
                    distanceMeters = 14f,
                    azimuthRad = -1.2f,
                    elevationRad = 0f,
                    intensity = 0.9f,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("noir"),
                layout = LayoutPacks.LIQUID_GLASS,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    Box(modifier = Modifier.size(400.dp, 640.dp)) {
                        ViewportHoverTooltipOverlay(
                            hoveredTargetFlow = hoverFlow,
                            visible = true,
                        )
                        ProjectedWorldLabelOverlay(
                            labelsFlow = labelsFlow,
                            visible = true,
                            allowAvatarNames = true,
                        )
                        SoundRadarOverlay(
                            blipsFlow = blipsFlow,
                            visible = true,
                            hudTopClearance = 48.dp,
                            hudBottomClearance = 96.dp,
                            showRadarRing = true,
                            showEdgeVoiceCaptionPills = true,
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithTag("world_mouse_hover_tooltip").assertIsDisplayed()
        composeRule.onNodeWithTag("world_projected_label_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG).assertIsDisplayed()
    }

    @Test
    fun allThreeOverlaysRenderCleanlyWhenGlassEffectsDisabled() {
        val hoverFlow = MutableStateFlow<ViewportHoverTarget?>(
            ViewportHoverTarget(
                label = "Solid Tooltip",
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
                    text = "Kalea Resident",
                    secondaryText = "8m",
                    screenX = 200f,
                    screenY = 260f,
                    distanceMeters = 8f,
                ),
            ),
        )
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "voice-offscreen-2",
                    kind = SoundRadarBlipKind.VOICE,
                    sourceId = UUID.randomUUID(),
                    label = "Offscreen Speaker",
                    captionText = "Solid fallback caption",
                    captionIsLive = false,
                    captionTimestampMs = 1_000L,
                    distanceMeters = 14f,
                    azimuthRad = 1.2f,
                    elevationRad = 0f,
                    intensity = 0.8f,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("emerald"),
                layout = LayoutPacks.LIQUID_GLASS,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                    Box(modifier = Modifier.size(400.dp, 640.dp)) {
                        ViewportHoverTooltipOverlay(
                            hoveredTargetFlow = hoverFlow,
                            visible = true,
                        )
                        ProjectedWorldLabelOverlay(
                            labelsFlow = labelsFlow,
                            visible = true,
                            allowAvatarNames = true,
                        )
                        SoundRadarOverlay(
                            blipsFlow = blipsFlow,
                            visible = true,
                            hudTopClearance = 48.dp,
                            hudBottomClearance = 96.dp,
                            showRadarRing = true,
                            showEdgeVoiceCaptionPills = true,
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithTag("world_mouse_hover_tooltip").assertIsDisplayed()
        composeRule.onNodeWithTag("world_projected_label_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG).assertIsDisplayed()
    }

    @Test
    fun projectedWorldLabelFrameStyleUsesControlBorderWidthInHighContrastForFrostedPacks() {
        assertEquals(64, Palettes.ALL.size)
        val frostedPacks = listOf(LayoutPacks.POLISHED, LayoutPacks.LIQUID_GLASS)
        for (palette in Palettes.ALL) {
            for (pack in frostedPacks) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = true)
                val highContrastLook = LookResolver.resolve(pack, cs, extra, highContrast = true)

                for (glassEnabled in listOf(true, false)) {
                    val frameStyle = resolveProjectedWorldLabelFrameStyle(
                        layout = pack,
                        look = highContrastLook,
                        colorScheme = cs,
                        extraColors = extra,
                        glassEnabled = glassEnabled,
                    )
                    assertEquals(
                        "${palette.key}/${pack.key}(glass=$glassEnabled) should use controlBorderWidth in High Contrast",
                        highContrastLook.controlBorderWidth,
                        frameStyle.borderWidthDp,
                    )
                    assertTrue(
                        "${palette.key}/${pack.key}(glass=$glassEnabled) High Contrast borderWidthDp should be >= 2.dp",
                        frameStyle.borderWidthDp >= 2.dp,
                    )
                    assertFalse(
                        "${palette.key}/${pack.key}(glass=$glassEnabled) High Contrast should disable frosted glass",
                        frameStyle.useFrostedGlass,
                    )
                }

                val standardCs = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val standardExtra = buildLinkpointExtraColors(palette, pack, standardCs, highContrast = false)
                val standardLook = LookResolver.resolve(pack, standardCs, standardExtra, highContrast = false)
                val standardFrameStyle = resolveProjectedWorldLabelFrameStyle(
                    layout = pack,
                    look = standardLook,
                    colorScheme = standardCs,
                    extraColors = standardExtra,
                    glassEnabled = true,
                )
                assertEquals(
                    "${palette.key}/${pack.key} standard mode should preserve 1.dp borderWidthDp",
                    1.dp,
                    standardFrameStyle.borderWidthDp,
                )
            }
        }
    }
}
