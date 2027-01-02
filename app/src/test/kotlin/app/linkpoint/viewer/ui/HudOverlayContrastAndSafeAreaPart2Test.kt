package app.linkpoint.viewer.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.AvatarComplexitySeverity
import app.linkpoint.core.scene.ParcelBudgetSeverity
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.HUD_OVERLAY_SURFACE_ALPHA
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.MAP_LABEL_SCRIM_ALPHA
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.hudRecessedOverlayColors
import app.linkpoint.viewer.theme.hudRecessedOverlaySurface
import app.linkpoint.viewer.theme.mapCartographicPalette
import app.linkpoint.viewer.theme.resolveFrostedInsetBorder
import app.linkpoint.viewer.theme.resolveFrostedInsetContainerColor
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ThemedControlStateTokens
import app.linkpoint.viewer.ui.components.hudChipBackgroundColor
import app.linkpoint.viewer.ui.components.hudChipColors
import app.linkpoint.viewer.ui.components.hudChipSolidBackgroundColor
import app.linkpoint.viewer.ui.components.resolveFrostedControlSurface
import app.linkpoint.viewer.ui.components.resolveFrostedIconButtonBorderColor
import app.linkpoint.viewer.ui.components.resolveHudIconButtonTokens
import app.linkpoint.viewer.ui.components.resolveNestedFrostedIconButtonBorder
import app.linkpoint.viewer.ui.components.resolveNestedFrostedInsetEnvelope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Behavioral contrast and layout unit tests covering HUD scrim contrast, dual-ring halos,
 * avatar nameplate worst-case backdrop contrast, Zen toggle edge separation, dynamic bottom
 * clearance, and safe-area radial menu anchor clamping across all 64 palettes.
 */
class HudOverlayContrastAndSafeAreaPart2Test {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun compositeOver(fg: Color, bg: Color): Color {
        val a = fg.alpha.coerceIn(0f, 1f)
        val inv = 1f - a
        return Color(
            red = fg.red * a + bg.red * inv,
            green = fg.green * a + bg.green * inv,
            blue = fg.blue * a + bg.blue * inv,
            alpha = 1f,
        )
    }

    @Test
    fun hudOverlayCornerGeometryPreservesSharpMicroRadiiAcrossPressTerminalPipBoyAndStrictSharpPacks() {
        val palette = Palettes.ALL.first()

        // Press preserves 2dp/3dp micro-radii without collapsing to 0dp or expanding into capsule pills.
        run {
            val pack = LayoutPacks.PRESS
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)

            val tooltip = resolveViewportHoverTooltipFrameStyle(pack, look, cs)
            assertEquals(HudOverlayCornerStyle.ROUNDED, tooltip.cornerStyle)
            assertEquals(2.dp, tooltip.cornerSizeDp)

            val safeRect = resolveSafeRectGuideGeometry(pack)
            assertEquals(HudOverlayCornerStyle.ROUNDED, safeRect.cornerStyle)
            assertEquals(3.dp, safeRect.cornerSizeDp)

            val preview = resolveHudOverlayLayoutPreviewStyle(pack, look, cs)
            assertEquals(HudOverlayCornerStyle.ROUNDED, preview.cornerStyle)
            assertEquals(2.dp, preview.frameCornerDp)
            assertEquals(2.dp, preview.safeAreaCornerDp)
            assertEquals(2.dp, preview.blockCornerDp)

            val snapGrid = resolveHud2dSnapGridStyle(pack, look)
            assertEquals(HudOverlayCornerStyle.ROUNDED, snapGrid.cornerStyle)
            assertEquals(3.dp, snapGrid.outerCornerDp)
            assertEquals(2.dp, snapGrid.activeCellCornerDp)

            val clusterOutline = resolveHud2dClusterOutlineStyle(pack, look)
            assertEquals(HudOverlayCornerStyle.ROUNDED, clusterOutline.cornerStyle)
            assertEquals(3.dp, clusterOutline.outlineCornerDp)

            val lookAt = resolveProjectedLookAtFrameStyle(pack, look, cs, extra)
            assertEquals(HudOverlayCornerStyle.ROUNDED, lookAt.cornerStyle)
            assertEquals(2.dp, lookAt.cornerRadiusDp)
            assertEquals(0.dp, lookAt.chamferCutDp)

            val worldLabel = resolveProjectedWorldLabelFrameStyle(pack, look, cs, extra)
            assertEquals(HudOverlayCornerStyle.ROUNDED, worldLabel.cornerStyle)
            assertEquals(3.dp, worldLabel.bubbleCornerDp)
            assertEquals(2.dp, worldLabel.nameplateCornerDp)
            assertEquals(2.dp, worldLabel.hoverCornerDp)
            assertEquals(0.dp, worldLabel.chamferCutDp)
        }

        // Terminal (4dp/4dp) and Pip-Boy (2dp/2dp) also preserve bounded sharp micro-radii.
        for (pack in listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)

            val tooltip = resolveViewportHoverTooltipFrameStyle(pack, look, cs)
            assertEquals("${pack.key} tooltip cornerStyle", HudOverlayCornerStyle.ROUNDED, tooltip.cornerStyle)
            assertEquals("${pack.key} tooltip cornerSizeDp", pack.cornerSmall, tooltip.cornerSizeDp)

            val safeRect = resolveSafeRectGuideGeometry(pack)
            assertEquals("${pack.key} safeRect cornerStyle", HudOverlayCornerStyle.ROUNDED, safeRect.cornerStyle)
            assertEquals("${pack.key} safeRect cornerSizeDp", pack.cornerMedium, safeRect.cornerSizeDp)

            val preview = resolveHudOverlayLayoutPreviewStyle(pack, look, cs)
            assertEquals("${pack.key} preview cornerStyle", HudOverlayCornerStyle.ROUNDED, preview.cornerStyle)
            assertEquals(pack.cornerSmall, preview.frameCornerDp)

            val snapGrid = resolveHud2dSnapGridStyle(pack, look)
            assertEquals(HudOverlayCornerStyle.ROUNDED, snapGrid.cornerStyle)
            assertEquals(pack.cornerMedium, snapGrid.outerCornerDp)
            assertEquals(pack.cornerSmall, snapGrid.activeCellCornerDp)

            val clusterOutline = resolveHud2dClusterOutlineStyle(pack, look)
            assertEquals(HudOverlayCornerStyle.ROUNDED, clusterOutline.cornerStyle)
            assertEquals(pack.cornerMedium, clusterOutline.outlineCornerDp)

            val lookAt = resolveProjectedLookAtFrameStyle(pack, look, cs, extra)
            assertEquals(HudOverlayCornerStyle.ROUNDED, lookAt.cornerStyle)
            assertEquals(pack.cornerSmall, lookAt.cornerRadiusDp)

            val worldLabel = resolveProjectedWorldLabelFrameStyle(pack, look, cs, extra)
            assertEquals(HudOverlayCornerStyle.ROUNDED, worldLabel.cornerStyle)
            assertEquals(pack.cornerMedium, worldLabel.bubbleCornerDp)
            assertEquals(pack.cornerSmall, worldLabel.nameplateCornerDp)
            assertEquals(pack.cornerSmall, worldLabel.hoverCornerDp)
        }

        // Strict zero-radius sharp packs (Metro, Winamp) continue to collapse to 0dp everywhere.
        for (pack in listOf(LayoutPacks.METRO, LayoutPacks.WINAMP)) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)

            val tooltip = resolveViewportHoverTooltipFrameStyle(pack, look, cs)
            assertEquals("${pack.key} tooltip", HudOverlayCornerStyle.SHARP, tooltip.cornerStyle)
            assertEquals(0.dp, tooltip.cornerSizeDp)

            val safeRect = resolveSafeRectGuideGeometry(pack)
            assertEquals("${pack.key} safeRect", HudOverlayCornerStyle.SHARP, safeRect.cornerStyle)
            assertEquals(0.dp, safeRect.cornerSizeDp)

            val preview = resolveHudOverlayLayoutPreviewStyle(pack, look, cs)
            assertEquals("${pack.key} preview", HudOverlayCornerStyle.SHARP, preview.cornerStyle)
            assertEquals(0.dp, preview.frameCornerDp)
            assertEquals(0.dp, preview.safeAreaCornerDp)
            assertEquals(0.dp, preview.blockCornerDp)

            val snapGrid = resolveHud2dSnapGridStyle(pack, look)
            assertEquals(HudOverlayCornerStyle.SHARP, snapGrid.cornerStyle)
            assertEquals(0.dp, snapGrid.outerCornerDp)
            assertEquals(0.dp, snapGrid.activeCellCornerDp)

            val clusterOutline = resolveHud2dClusterOutlineStyle(pack, look)
            assertEquals(HudOverlayCornerStyle.SHARP, clusterOutline.cornerStyle)
            assertEquals(0.dp, clusterOutline.outlineCornerDp)

            val lookAt = resolveProjectedLookAtFrameStyle(pack, look, cs, extra)
            assertEquals(HudOverlayCornerStyle.SHARP, lookAt.cornerStyle)
            assertEquals(0.dp, lookAt.cornerRadiusDp)

            val worldLabel = resolveProjectedWorldLabelFrameStyle(pack, look, cs, extra)
            assertEquals(HudOverlayCornerStyle.SHARP, worldLabel.cornerStyle)
            assertEquals(0.dp, worldLabel.bubbleCornerDp)
            assertEquals(0.dp, worldLabel.nameplateCornerDp)
            assertEquals(0.dp, worldLabel.hoverCornerDp)
        }

        // Chamfer packs (Cyberpunk) retain CardStyle.CHAMFER precedence across all overlays.
        run {
            val pack = LayoutPacks.CYBERPUNK
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, cs, extra)

            assertEquals(HudOverlayCornerStyle.CHAMFER, resolveViewportHoverTooltipFrameStyle(pack, look, cs).cornerStyle)
            assertEquals(HudOverlayCornerStyle.CHAMFER, resolveSafeRectGuideGeometry(pack).cornerStyle)
            assertEquals(HudOverlayCornerStyle.CHAMFER, resolveHudOverlayLayoutPreviewStyle(pack, look, cs).cornerStyle)
            assertEquals(HudOverlayCornerStyle.CHAMFER, resolveHud2dSnapGridStyle(pack, look).cornerStyle)
            assertEquals(HudOverlayCornerStyle.CHAMFER, resolveHud2dClusterOutlineStyle(pack, look).cornerStyle)
            assertEquals(HudOverlayCornerStyle.CHAMFER, resolveProjectedLookAtFrameStyle(pack, look, cs, extra).cornerStyle)
            assertEquals(HudOverlayCornerStyle.CHAMFER, resolveProjectedWorldLabelFrameStyle(pack, look, cs, extra).cornerStyle)
        }
    }

    @Test
    fun hudOverlaySurfaceRequiresResolvedLookWithNoParameterlessOverload() {
        // hudOverlaySurface lives in HudOverlayThemeColors.kt (moved out of Theme.kt).
        val themeKt = Class.forName("app.linkpoint.viewer.theme.HudOverlayThemeColorsKt")
        val methods = themeKt.declaredMethods.filter { it.name.startsWith("hudOverlaySurface") }
        assertTrue(
            "Expected HudOverlayThemeColorsKt to declare look-aware ColorScheme.hudOverlaySurface(ResolvedLook)",
            methods.any {
                it.parameterCount == 2 &&
                    it.parameterTypes[1].name == "app.linkpoint.viewer.theme.ResolvedLook"
            },
        )
        assertTrue(
            "Parameterless ColorScheme.hudOverlaySurface() must not exist; all overlays must pass ResolvedLook",
            methods.none { it.parameterCount <= 1 },
        )
    }

    @Test
    fun brutalistAndNonBrutalistHudViewportAndMapOverlayAlphasMaintainWcagAaAcrossAll128Modes() {
        assertEquals(64, Palettes.ALL.size)
        val brightSky = Color(red = 184f / 255f, green = 220f / 255f, blue = 1f, alpha = 1f)
        val backdrops = listOf(
            "#000000" to Color.Black,
            "#B8DCFF" to brightSky,
            "#FFFFFF" to Color.White,
        )
        val modes = listOf(
            "brutalist" to LayoutPacks.BRUTALIST,
            "standard" to LayoutPacks.DEFAULT,
            "void" to LayoutPacks.LCARS,
        )
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in modes) {
                val cs = buildLinkpointColorScheme(palette, layout)
                val extra = buildLinkpointExtraColors(palette, layout)
                val look = LookResolver.resolve(layout, cs, extra)
                val isBrutalist = layout == LayoutPacks.BRUTALIST
                val alphaTolerance = if (isBrutalist) 0.0001f else 0.005f
                val tag = "${palette.key}+$modeName"

                // 1. Floating MasterAudioMuteColors
                val expectedMuteAlpha = if (isBrutalist) 1.0f else HUD_OVERLAY_SURFACE_ALPHA
                for (muted in listOf(false, true)) {
                    val mute = AccessibleControlsDefaults.resolveMasterAudioMuteColors(
                        muted = muted,
                        surface = cs.surface,
                        surfaceContainer = cs.surfaceContainerHigh,
                        primary = cs.primary,
                        primaryContainer = cs.primaryContainer,
                        onPrimaryContainer = cs.onPrimaryContainer,
                        onSurfaceVariant = cs.onSurfaceVariant,
                        error = cs.error,
                        outlineVariant = cs.outlineVariant,
                        tonalFloating = true,
                        overlaySurfaceAlpha = look.hudOverlaySurfaceAlpha,
                    )
                    if (kotlin.math.abs(mute.containerColor.alpha - expectedMuteAlpha) > alphaTolerance) {
                        failures += "$tag/MasterAudioMute(muted=$muted): alpha ${mute.containerColor.alpha} != $expectedMuteAlpha"
                    }
                    for ((backdropName, backdrop) in backdrops) {
                        val bg = compositeOver(mute.containerColor, backdrop)
                        val iconRatio = ColorContrast.contrastRatio(mute.iconTint, bg)
                        if (iconRatio < ColorContrast.WCAG_AA_TEXT) {
                            failures += "$tag/MasterAudioMute(muted=$muted over $backdropName): icon ${"%.2f".format(iconRatio)}:1 < 4.5:1"
                        }
                        val borderRatio = ColorContrast.contrastRatio(mute.borderColor, bg)
                        if (borderRatio < ColorContrast.WCAG_AA_CHROME) {
                            failures += "$tag/MasterAudioMute(muted=$muted over $backdropName): border ${"%.2f".format(borderRatio)}:1 < 3.0:1"
                        }
                    }
                }

                // 2. ViewportOverlayScrimColors
                val scrims = resolveViewportOverlayScrimColors(cs, extra, look)
                if (scrims.scrimFeather.alpha != 0f) {
                    failures += "$tag/ViewportScrim: scrimFeather alpha ${scrims.scrimFeather.alpha} != 0f"
                }
                val expectedTopStrong = if (isBrutalist) 1f else VIEWPORT_OVERLAY_TOP_SCRIM_STRONG_ALPHA
                val expectedTopControl = if (isBrutalist) 1f else VIEWPORT_OVERLAY_TOP_SCRIM_CONTROL_ALPHA
                val expectedBottomControl = if (isBrutalist) 1f else VIEWPORT_OVERLAY_BOTTOM_SCRIM_CONTROL_ALPHA
                val expectedBottomStrong = if (isBrutalist) 1f else VIEWPORT_OVERLAY_BOTTOM_SCRIM_STRONG_ALPHA
                val expectedPill = if (isBrutalist) 1f else VIEWPORT_OVERLAY_GLASS_PILL_ALPHA
                if (kotlin.math.abs(scrims.topScrimStrong.alpha - expectedTopStrong) > alphaTolerance) {
                    failures += "$tag/ViewportScrim: topScrimStrong alpha ${scrims.topScrimStrong.alpha} != $expectedTopStrong"
                }
                if (kotlin.math.abs(scrims.topScrimControl.alpha - expectedTopControl) > alphaTolerance) {
                    failures += "$tag/ViewportScrim: topScrimControl alpha ${scrims.topScrimControl.alpha} != $expectedTopControl"
                }
                if (kotlin.math.abs(scrims.bottomScrimControl.alpha - expectedBottomControl) > alphaTolerance) {
                    failures += "$tag/ViewportScrim: bottomScrimControl alpha ${scrims.bottomScrimControl.alpha} != $expectedBottomControl"
                }
                if (kotlin.math.abs(scrims.bottomScrimStrong.alpha - expectedBottomStrong) > alphaTolerance) {
                    failures += "$tag/ViewportScrim: bottomScrimStrong alpha ${scrims.bottomScrimStrong.alpha} != $expectedBottomStrong"
                }
                if (kotlin.math.abs(scrims.glassPillContainer.alpha - expectedPill) > alphaTolerance) {
                    failures += "$tag/ViewportScrim: glassPillContainer alpha ${scrims.glassPillContainer.alpha} != $expectedPill"
                }
                for ((backdropName, backdrop) in backdrops) {
                    val topBg = compositeOver(scrims.topScrimStrong, backdrop)
                    if (ColorContrast.contrastRatio(scrims.onScrimText, topBg) < ColorContrast.WCAG_AA_TEXT) {
                        failures += "$tag/ViewportScrim(top over $backdropName): onScrimText < 4.5:1"
                    }
                    val pillBg = compositeOver(scrims.glassPillContainer, backdrop)
                    if (ColorContrast.contrastRatio(scrims.glassPillContent, pillBg) < ColorContrast.WCAG_AA_TEXT) {
                        failures += "$tag/ViewportScrim(pill over $backdropName): glassPillContent < 4.5:1"
                    }
                    if (ColorContrast.contrastRatio(scrims.glassPillBorder, pillBg) < ColorContrast.WCAG_AA_CHROME) {
                        failures += "$tag/ViewportScrim(pill over $backdropName): glassPillBorder < 3.0:1"
                    }
                }

                // 3. MapScreen badges (World Map tile region labels & Mini-Map North badge)
                val mapPalette = extra.mapCartographicPalette()
                val mapBadgeColor = resolveMapBadgeScrimColor(mapPalette.overlayScrim, look)
                val expectedMapAlpha = if (isBrutalist) 1f else MAP_LABEL_SCRIM_ALPHA
                if (kotlin.math.abs(mapBadgeColor.alpha - expectedMapAlpha) > alphaTolerance) {
                    failures += "$tag/MapBadge: alpha ${mapBadgeColor.alpha} != $expectedMapAlpha"
                }
                for ((backdropName, backdrop) in backdrops) {
                    val mapBg = compositeOver(mapBadgeColor, backdrop)
                    val mapRatio = ColorContrast.contrastRatio(mapPalette.overlayInk, mapBg)
                    if (mapRatio < ColorContrast.WCAG_AA_TEXT) {
                        failures += "$tag/MapBadge(over $backdropName): overlayInk ${"%.2f".format(mapRatio)}:1 < 4.5:1"
                    }
                }

                // 4. ParcelAdminScreen North badge
                val parcelBadge = resolveParcelNorthBadgeStyle(cs, look)
                val expectedParcelAlpha = if (isBrutalist) 1f else PARCEL_NORTH_BADGE_TRANSLUCENT_ALPHA
                if (kotlin.math.abs(parcelBadge.containerColor.alpha - expectedParcelAlpha) > alphaTolerance) {
                    failures += "$tag/ParcelNorthBadge: alpha ${parcelBadge.containerColor.alpha} != $expectedParcelAlpha"
                }
                if (parcelBadge.useDefaultBorder != isBrutalist) {
                    failures += "$tag/ParcelNorthBadge: useDefaultBorder ${parcelBadge.useDefaultBorder} != $isBrutalist"
                }
                if (isBrutalist) {
                    val parcelRatio = ColorContrast.contrastRatio(cs.inverseOnSurface, parcelBadge.containerColor)
                    if (parcelRatio < ColorContrast.WCAG_AA_TEXT) {
                        failures += "$tag/ParcelNorthBadge(brutalist): inverseOnSurface ${"%.2f".format(parcelRatio)}:1 < 4.5:1"
                    }
                }
            }
        }

        assertTrue(
            "Brutalist/non-Brutalist overlay alpha & WCAG AA contract failures:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun brutalistProjected3dOverlaysHonorResolvedLookTokensAndContrastAcrossAll64Palettes() {
        assertEquals(64, Palettes.ALL.size)
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.BRUTALIST)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.BRUTALIST, cs)
            val look = LookResolver.resolve(LayoutPacks.BRUTALIST, cs, extra)
            val tag = "${palette.key}+brutalist"

            // 1. Shared surface alpha helper returns 1.0f in Brutalist even with glassEnabled=true.
            val surfaceAlpha = resolveProjectedOverlaySurfaceAlpha(
                look = look,
                glassEnabled = true,
                translucentAlpha = 0.80f,
            )
            if (surfaceAlpha != 1f) {
                failures += "$tag/surfaceAlpha: expected 1f, got $surfaceAlpha"
            }

            // 2. Projected world label frame style (nameplates & hover text).
            val frameStyle = resolveProjectedWorldLabelFrameStyle(
                layout = LayoutPacks.BRUTALIST,
                look = look,
                colorScheme = cs,
                extraColors = extra,
                glassEnabled = true,
            )
            if (frameStyle.cornerStyle != HudOverlayCornerStyle.SHARP) {
                failures += "$tag/worldLabel: expected SHARP cornerStyle, got ${frameStyle.cornerStyle}"
            }
            if (frameStyle.nameplateFill.alpha != 1f) {
                failures += "$tag/worldLabel: nameplateFill alpha ${frameStyle.nameplateFill.alpha} != 1f"
            }
            if (frameStyle.hoverFill.alpha != 1f) {
                failures += "$tag/worldLabel: hoverFill alpha ${frameStyle.hoverFill.alpha} != 1f"
            }
            if (frameStyle.borderColor.alpha != 1f) {
                failures += "$tag/worldLabel: borderColor alpha ${frameStyle.borderColor.alpha} != 1f"
            }
            if (frameStyle.borderWidthDp != 1.dp) {
                failures += "$tag/worldLabel: borderWidthDp ${frameStyle.borderWidthDp} != 1.dp"
            }
            val labelBorderRatio = ColorContrast.contrastRatio(frameStyle.borderColor, frameStyle.nameplateFill)
            if (labelBorderRatio < look.chromeFloor) {
                failures += "$tag/worldLabel: border contrast $labelBorderRatio < ${look.chromeFloor}"
            }

            // 3. Projected chat & voice bubble chrome colors.
            val bubbleChrome = resolveProjectedBubbleChromeColors(
                frameStyle = frameStyle,
                colorScheme = cs,
                extraColors = extra,
                look = look,
                clampedBubbleOpacity = 0.78f,
                glassEnabled = true,
            )
            if (bubbleChrome.chatBubbleBaseFill.alpha != 1f) {
                failures += "$tag/chatBubble: fill alpha ${bubbleChrome.chatBubbleBaseFill.alpha} != 1f"
            }
            if (bubbleChrome.voiceBubbleBaseFill.alpha != 1f) {
                failures += "$tag/voiceBubble: fill alpha ${bubbleChrome.voiceBubbleBaseFill.alpha} != 1f"
            }
            if (bubbleChrome.chatBubbleBorderBaseColor.alpha != 1f) {
                failures += "$tag/chatBubble: border alpha ${bubbleChrome.chatBubbleBorderBaseColor.alpha} != 1f"
            }
            if (bubbleChrome.voiceBubbleLiveBorderColor.alpha != 1f) {
                failures += "$tag/voiceBubble: live border alpha ${bubbleChrome.voiceBubbleLiveBorderColor.alpha} != 1f"
            }
            if (bubbleChrome.voiceBubbleRecentBorderColor.alpha != 1f) {
                failures += "$tag/voiceBubble: recent border alpha ${bubbleChrome.voiceBubbleRecentBorderColor.alpha} != 1f"
            }
            if (ColorContrast.contrastRatio(bubbleChrome.chatBubbleTextColor, bubbleChrome.chatBubbleBaseFill) < look.textFloor) {
                failures += "$tag/chatBubble: text contrast < ${look.textFloor}"
            }
            if (ColorContrast.contrastRatio(bubbleChrome.voiceBubbleTextColor, bubbleChrome.voiceBubbleBaseFill) < look.textFloor) {
                failures += "$tag/voiceBubble: text contrast < ${look.textFloor}"
            }
            if (ColorContrast.contrastRatio(bubbleChrome.chatBubbleBorderBaseColor, bubbleChrome.chatBubbleBaseFill) < look.chromeFloor) {
                failures += "$tag/chatBubble: border contrast < ${look.chromeFloor}"
            }

            // 4. Projected LookAt crosshair name pills inherit opaque 1.0f fill & border.
            val lookAtStyle = resolveProjectedLookAtFrameStyle(
                layout = LayoutPacks.BRUTALIST,
                look = look,
                colorScheme = cs,
                extraColors = extra,
                glassEnabled = true,
            )
            if (lookAtStyle.cornerStyle != HudOverlayCornerStyle.SHARP) {
                failures += "$tag/lookAt: expected SHARP cornerStyle, got ${lookAtStyle.cornerStyle}"
            }
            if (lookAtStyle.fillColor.alpha != 1f) {
                failures += "$tag/lookAt: fillColor alpha ${lookAtStyle.fillColor.alpha} != 1f"
            }
            if (lookAtStyle.borderColor.alpha != 1f) {
                failures += "$tag/lookAt: borderColor alpha ${lookAtStyle.borderColor.alpha} != 1f"
            }
            if (lookAtStyle.borderWidthDp != 1.dp) {
                failures += "$tag/lookAt: borderWidthDp ${lookAtStyle.borderWidthDp} != 1.dp"
            }
            if (ColorContrast.contrastRatio(lookAtStyle.borderColor, lookAtStyle.fillColor) < look.chromeFloor) {
                failures += "$tag/lookAt: border contrast < ${look.chromeFloor}"
            }

            // 5. Spatial pin & voice/X-Ray emphasis border tokens enforce 1.dp and 1.0f alpha.
            for (selected in listOf(false, true)) {
                val pinWidth = resolveProjectedSpatialPinBorderWidth(look, isSelected = selected)
                val pinAlpha = resolveProjectedSpatialPinBorderAlpha(look, isSelected = selected)
                val pinStemAlpha = resolveProjectedSpatialPinStemAlpha(look, isSelected = selected)
                if (pinWidth != 1.dp) {
                    failures += "$tag/spatialPin(selected=$selected): borderWidth $pinWidth != 1.dp"
                }
                if (pinAlpha != 1f) {
                    failures += "$tag/spatialPin(selected=$selected): borderAlpha $pinAlpha != 1f"
                }
                if (pinStemAlpha != 1f) {
                    failures += "$tag/spatialPin(selected=$selected): stemAlpha $pinStemAlpha != 1f"
                }
            }
            if (resolveProjectedSpatialPinStemCap(look) != StrokeCap.Butt) {
                failures += "$tag/spatialPin: stemCap ${resolveProjectedSpatialPinStemCap(look)} != StrokeCap.Butt"
            }
            if (shouldDrawProjectedSpatialPinShadowRing(look)) {
                failures += "$tag/spatialPin: shadowRing should be disabled in Brutalist mode"
            }
            val metadataBorderAlpha = resolveProjectedMetadataBorderAlpha(look)
            if (metadataBorderAlpha != 1f) {
                failures += "$tag/renderMetadata: borderAlpha $metadataBorderAlpha != 1f"
            }
            val clampedSharpBorder = resolveSharpProjectedLabelBorderColor(
                frameStyle = frameStyle,
                borderColor = cs.primary.copy(alpha = 0.85f),
            )
            if (clampedSharpBorder.alpha != 1f) {
                failures += "$tag/sharpBorderClamp: alpha ${clampedSharpBorder.alpha} != 1f"
            }
            val fadedSharpBorder = resolveSharpProjectedLabelBorderColor(
                frameStyle = frameStyle,
                borderColor = cs.primary.copy(alpha = 0.4f),
                alphaScale = 0.4f,
            )
            if (fadedSharpBorder.alpha != 0.4f) {
                failures += "$tag/sharpBorderFade: alpha ${fadedSharpBorder.alpha} != 0.4f"
            }
            val emphasisWidth = resolveProjectedEmphasisBorderWidth(look, preferredWidth = 1.5.dp)
            if (emphasisWidth != 1.dp) {
                failures += "$tag/emphasisBorderWidth: $emphasisWidth != 1.dp"
            }

            // 6. ARC complexity badges and object-budget badges use opaque blended containers with >= 4.5:1 text.
            for (severity in AvatarComplexitySeverity.entries) {
                val arcColors = resolveOverlayArcBadgeColors(
                    colorScheme = cs,
                    lpColors = extra,
                    severity = severity,
                    pillFill = frameStyle.nameplateFill,
                    look = look,
                    glassEnabled = true,
                )
                if (arcColors.badgeContainerColor.alpha != 1f) {
                    failures += "$tag/arcBadge($severity): container alpha ${arcColors.badgeContainerColor.alpha} != 1f"
                }
                val textRatio = ColorContrast.contrastRatio(arcColors.badgeTextColor, arcColors.badgeContainerColor)
                if (textRatio < look.textFloor) {
                    failures += "$tag/arcBadge($severity): text contrast $textRatio < ${look.textFloor}"
                }
                val borderRatio = ColorContrast.contrastRatio(arcColors.badgeBorderColor, frameStyle.nameplateFill)
                if (borderRatio < look.chromeFloor) {
                    failures += "$tag/arcBadge($severity): border contrast $borderRatio < ${look.chromeFloor}"
                }
            }
            for (severity in ParcelBudgetSeverity.entries) {
                val budgetColors = resolveProjectedBudgetBadgeColors(
                    severityColor = Color(severity.badgeArgb),
                    surfaceContainer = cs.surfaceContainer,
                    pillFill = frameStyle.nameplateFill,
                    defaultTextColor = cs.onSurface,
                    look = look,
                    glassEnabled = true,
                )
                if (budgetColors.containerColor.alpha != 1f) {
                    failures += "$tag/budgetBadge($severity): container alpha ${budgetColors.containerColor.alpha} != 1f"
                }
                val textRatio = ColorContrast.contrastRatio(budgetColors.textColor, budgetColors.containerColor)
                if (textRatio < look.textFloor) {
                    failures += "$tag/budgetBadge($severity): text contrast $textRatio < ${look.textFloor}"
                }
                val borderRatio = ColorContrast.contrastRatio(budgetColors.borderColor, frameStyle.nameplateFill)
                if (borderRatio < look.chromeFloor) {
                    failures += "$tag/budgetBadge($severity): border contrast $borderRatio < ${look.chromeFloor}"
                }
            }
        }

        assertTrue(
            "Brutalist projected 3D overlay contract failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun nonBrutalistProjected3dOverlaysPreserveTranslucentFillsAndPackBorderWidths() {
        val palette = Palettes.ALL.first()
        for (pack in listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.CYBERPUNK,
        )) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val look = LookResolver.resolve(pack, cs, extra)

            assertEquals(
                "${pack.key}: surfaceAlpha should preserve translucentAlpha when glassEnabled=true",
                0.80f,
                resolveProjectedOverlaySurfaceAlpha(look, glassEnabled = true, translucentAlpha = 0.80f),
                0.0001f,
            )
            assertEquals(
                "${pack.key}: selected spatial pin border should remain 2.dp",
                2.dp,
                resolveProjectedSpatialPinBorderWidth(look, isSelected = true),
            )
            assertEquals(
                "${pack.key}: unselected spatial pin border should remain 1.25.dp",
                1.25.dp,
                resolveProjectedSpatialPinBorderWidth(look, isSelected = false),
            )
            assertEquals(
                "${pack.key}: unselected spatial pin border alpha should remain 0.85f",
                0.85f,
                resolveProjectedSpatialPinBorderAlpha(look, isSelected = false),
                0.0001f,
            )
            assertEquals(
                "${pack.key}: metadata border alpha should remain 0.85f",
                0.85f,
                resolveProjectedMetadataBorderAlpha(look),
                0.0001f,
            )
            assertEquals(
                "${pack.key}: selected spatial pin stem alpha should remain 0.95f",
                0.95f,
                resolveProjectedSpatialPinStemAlpha(look, isSelected = true),
                0.0001f,
            )
            assertEquals(
                "${pack.key}: unselected spatial pin stem alpha should remain 0.72f",
                0.72f,
                resolveProjectedSpatialPinStemAlpha(look, isSelected = false),
                0.0001f,
            )
            assertEquals(
                "${pack.key}: spatial pin stem cap should remain StrokeCap.Round",
                StrokeCap.Round,
                resolveProjectedSpatialPinStemCap(look),
            )
            assertTrue(
                "${pack.key}: spatial pin shadow ring should remain enabled",
                shouldDrawProjectedSpatialPinShadowRing(look),
            )
            assertEquals(
                "${pack.key}: emphasis border width should remain 1.5.dp",
                1.5.dp,
                resolveProjectedEmphasisBorderWidth(look, preferredWidth = 1.5.dp),
            )
            val arcColors = resolveOverlayArcBadgeColors(
                colorScheme = cs,
                lpColors = extra,
                severity = AvatarComplexitySeverity.OVER_LIMIT,
                pillFill = cs.surfaceContainer.copy(alpha = NAMEPLATE_PILL_ALPHA),
                look = look,
                glassEnabled = true,
            )
            assertEquals(
                "${pack.key}: ARC badge container alpha should remain 0.94f",
                0.94f,
                arcColors.badgeContainerColor.alpha,
                0.0001f,
            )
            val budgetContainer = resolveProjectedSeverityBadgeContainerColor(
                severityColor = Color(ParcelBudgetSeverity.HIGH.badgeArgb),
                surfaceContainer = cs.surfaceContainer,
                look = look,
                glassEnabled = true,
            )
            assertEquals(
                "${pack.key}: budget badge container alpha should remain 0.28f",
                0.28f,
                budgetContainer.alpha,
                0.0001f,
            )
        }
    }

    @Test
    fun projectedMetadataAndSpatialPinTokensRespectBrutalistAndNonBrutalistContracts() {
        val palette = Palettes.ALL.first()
        val brutalistPack = LayoutPacks.BRUTALIST
        val brutalistCs = buildLinkpointColorScheme(palette, brutalistPack)
        val brutalistExtra = buildLinkpointExtraColors(palette, brutalistPack, brutalistCs)
        val brutalistLook = LookResolver.resolve(brutalistPack, brutalistCs, brutalistExtra)
        val brutalistFrameStyle = resolveProjectedWorldLabelFrameStyle(
            layout = brutalistPack,
            look = brutalistLook,
            colorScheme = brutalistCs,
            extraColors = brutalistExtra,
            glassEnabled = true,
        )

        assertEquals(1f, resolveProjectedMetadataBorderAlpha(brutalistLook), 0.0001f)
        assertEquals(1f, resolveProjectedSpatialPinStemAlpha(brutalistLook, isSelected = true), 0.0001f)
        assertEquals(1f, resolveProjectedSpatialPinStemAlpha(brutalistLook, isSelected = false), 0.0001f)
        assertEquals(StrokeCap.Butt, resolveProjectedSpatialPinStemCap(brutalistLook))
        assertFalse(shouldDrawProjectedSpatialPinShadowRing(brutalistLook))

        val clampedFull = resolveSharpProjectedLabelBorderColor(
            frameStyle = brutalistFrameStyle,
            borderColor = brutalistCs.primary.copy(alpha = 0.85f),
            alphaScale = 1f,
        )
        assertEquals(1f, clampedFull.alpha, 0.0001f)

        val fadedPreserved = resolveSharpProjectedLabelBorderColor(
            frameStyle = brutalistFrameStyle,
            borderColor = brutalistCs.primary.copy(alpha = 0.4f),
            alphaScale = 0.4f,
        )
        assertEquals(0.4f, fadedPreserved.alpha, 0.005f)

        val fadedSubOpaqueClamped = resolveSharpProjectedLabelBorderColor(
            frameStyle = brutalistFrameStyle,
            borderColor = brutalistCs.primary.copy(alpha = 0.2f),
            alphaScale = 0.4f,
        )
        assertEquals(0.4f, fadedSubOpaqueClamped.alpha, 0.005f)

        for (pack in listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.CYBERPUNK,
        )) {
            val cs = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack, cs)
            val look = LookResolver.resolve(pack, cs, extra)

            assertEquals(
                "${pack.key}: metadata border alpha should remain 0.85f",
                0.85f,
                resolveProjectedMetadataBorderAlpha(look),
                0.0001f,
            )
            assertEquals(
                "${pack.key}: selected spatial pin stem alpha should remain 0.95f",
                0.95f,
                resolveProjectedSpatialPinStemAlpha(look, isSelected = true),
                0.0001f,
            )
            assertEquals(
                "${pack.key}: unselected spatial pin stem alpha should remain 0.72f",
                0.72f,
                resolveProjectedSpatialPinStemAlpha(look, isSelected = false),
                0.0001f,
            )
            assertEquals(
                "${pack.key}: spatial pin stem cap should remain StrokeCap.Round",
                StrokeCap.Round,
                resolveProjectedSpatialPinStemCap(look),
            )
            assertTrue(
                "${pack.key}: spatial pin shadow ring should remain enabled",
                shouldDrawProjectedSpatialPinShadowRing(look),
            )
        }
    }

    @Test
    fun frostedHudIconButtonBorderForwardingPreservesWcagAaContrastAcrossAllPalettesAndFrostedPacks() {
        assertEquals(64, Palettes.ALL.size)
        val frostedPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
            LayoutPacks.LIQUID_GLASS,
        )
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for (pack in frostedPacks) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, cs)
                val look = LookResolver.resolve(pack, cs, extra)
                assertEquals(SurfaceTreatment.FROSTED, look.surfaceTreatment)

                // Default callers omitting frostedBorderColor preserve cs.outlineVariant and resolveFrostedInsetBorder.
                assertEquals(
                    cs.outlineVariant,
                    resolveFrostedIconButtonBorderColor(Color.Unspecified, cs),
                )
                assertEquals(
                    resolveFrostedInsetBorder(look = look, colorScheme = cs),
                    resolveNestedFrostedIconButtonBorder(
                        frostedBorderColor = Color.Unspecified,
                        look = look,
                        colorScheme = cs,
                        isLight = extra.isLight,
                    ),
                )

                val insetFill = resolveFrostedInsetContainerColor(colorScheme = cs, isLight = extra.isLight)
                val nestedEnvelope = resolveNestedFrostedInsetEnvelope(
                    look = look,
                    colorScheme = cs,
                    isLight = extra.isLight,
                    insetColor = insetFill,
                )

                for (active in listOf(false, true)) {
                    val tokens = resolveHudIconButtonTokens(
                        active = active,
                        accent = cs.primary,
                        look = look,
                        colorScheme = cs,
                        glassEnabled = true,
                        recessed = false,
                    )
                    val tag = "${palette.key}/${pack.key}(active=$active)"
                    if (tokens.drawExplicitBorder) {
                        failures += "$tag: frosted non-recessed HUD icon button must keep drawExplicitBorder=false"
                    }
                    val rawBorder = resolveFrostedIconButtonBorderColor(tokens.borderColor, cs)
                    if (rawBorder != tokens.borderColor) {
                        failures += "$tag: expected forwarded tokens.borderColor ($tokens.borderColor), got $rawBorder"
                    }

                    // 1. Standalone frosted glass rim contrast against full liquid glass composite envelope.
                    val standaloneSpec = resolveFrostedControlSurface(
                        baseContainer = tokens.containerColor,
                        alpha = 0.80f,
                        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                        rawBorderColor = rawBorder,
                        look = look,
                        highlight = extra.specularHighlight,
                        isLight = extra.isLight,
                    )
                    val standaloneMinRatio = standaloneSpec.compositeEnvelope.minOf { bg ->
                        ColorContrast.contrastRatio(standaloneSpec.rimBorderColor, bg)
                    }
                    if (standaloneMinRatio < ColorContrast.WCAG_AA_CHROME - epsilon) {
                        failures += "$tag standalone rim contrast ${"%.2f".format(standaloneMinRatio)}:1 < 3.0:1"
                    }

                    // 2. Nested frosted inset border contrast against nested frosted inset composite envelope.
                    val nestedStroke = resolveNestedFrostedIconButtonBorder(
                        frostedBorderColor = tokens.borderColor,
                        look = look,
                        colorScheme = cs,
                        isLight = extra.isLight,
                        insetColor = insetFill,
                    )
                    val nestedBrush = nestedStroke.brush as? SolidColor
                    if (nestedBrush == null) {
                        failures += "$tag nested border brush is not SolidColor"
                    } else {
                        val nestedMinRatio = nestedEnvelope.minOf { bg ->
                            ColorContrast.contrastRatio(nestedBrush.value, bg)
                        }
                        if (nestedMinRatio < look.chromeFloor - epsilon) {
                            failures += "$tag nested rim contrast ${"%.2f".format(nestedMinRatio)}:1 < ${look.chromeFloor}:1"
                        }
                    }
                }

                // 3. Extreme bright and dark frostedBorderColor overrides still clamp to >= 3.0:1 chrome contrast.
                for ((overrideName, overrideColor) in listOf("white" to Color.White, "black" to Color.Black)) {
                    val extremeStandalone = resolveFrostedControlSurface(
                        baseContainer = cs.primaryContainer,
                        alpha = 0.80f,
                        refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
                        rawBorderColor = resolveFrostedIconButtonBorderColor(overrideColor, cs),
                        look = look,
                        highlight = extra.specularHighlight,
                        isLight = extra.isLight,
                    )
                    val standaloneMin = extremeStandalone.compositeEnvelope.minOf { bg ->
                        ColorContrast.contrastRatio(extremeStandalone.rimBorderColor, bg)
                    }
                    if (standaloneMin < ColorContrast.WCAG_AA_CHROME - epsilon) {
                        failures += "${palette.key}/${pack.key} ($overrideName override) standalone rim ${"%.2f".format(standaloneMin)}:1 < 3.0:1"
                    }
                    val extremeNested = resolveNestedFrostedIconButtonBorder(
                        frostedBorderColor = overrideColor,
                        look = look,
                        colorScheme = cs,
                        isLight = extra.isLight,
                        insetColor = insetFill,
                    ).brush as SolidColor
                    val nestedMin = nestedEnvelope.minOf { bg ->
                        ColorContrast.contrastRatio(extremeNested.value, bg)
                    }
                    if (nestedMin < look.chromeFloor - epsilon) {
                        failures += "${palette.key}/${pack.key} ($overrideName override) nested rim ${"%.2f".format(nestedMin)}:1 < ${look.chromeFloor}:1"
                    }
                }

                // 4. Explicit border rendering stays intact when recessed=true or glassEnabled=false.
                val recessedTokens = resolveHudIconButtonTokens(
                    active = true,
                    accent = cs.primary,
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    recessed = true,
                )
                if (!recessedTokens.drawExplicitBorder) {
                    failures += "${palette.key}/${pack.key}: recessed=true must preserve drawExplicitBorder=true"
                }
                val glassOffTokens = resolveHudIconButtonTokens(
                    active = true,
                    accent = cs.primary,
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    recessed = false,
                )
                if (!glassOffTokens.drawExplicitBorder) {
                    failures += "${palette.key}/${pack.key}: glassEnabled=false must preserve drawExplicitBorder=true"
                }
            }
        }

        assertTrue(
            "Frosted HUD icon button border forwarding contrast failures:\n" + failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun frostedHudOverlayHelpersAndCallersResolveOpaqueWhenGlassDisabled() {
        val frostedPacks = LayoutPacks.ALL.filter {
            LookResolver.surfaceTreatmentFor(it) == SurfaceTreatment.FROSTED
        }
        assertTrue("Expected at least one FROSTED layout pack", frostedPacks.isNotEmpty())
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (pack in frostedPacks) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, cs, extra)
                val tag = "${pack.key}/${palette.key}"

                // 1. hudRecessedOverlaySurface
                val recessedSurfaceOff = cs.hudRecessedOverlaySurface(look, glassEnabled = false)
                if (recessedSurfaceOff.alpha != 1f) {
                    failures += "$tag: hudRecessedOverlaySurface(glass=false) alpha=${recessedSurfaceOff.alpha} != 1.0f"
                }
                val recessedSurfaceOn = cs.hudRecessedOverlaySurface(look, glassEnabled = true)
                if (look.hudOverlaySurfaceAlpha < 1f && recessedSurfaceOn.alpha >= 1f) {
                    failures += "$tag: hudRecessedOverlaySurface(glass=true) should stay translucent, got ${recessedSurfaceOn.alpha}"
                }

                // 2. hudRecessedOverlayColors (opaque surface + WCAG contrast preserved)
                val recessedColorsOff = cs.hudRecessedOverlayColors(look, glassEnabled = false)
                if (recessedColorsOff.surface.alpha != 1f) {
                    failures += "$tag: hudRecessedOverlayColors(glass=false).surface alpha=${recessedColorsOff.surface.alpha} != 1.0f"
                }
                val contentRatio = ColorContrast.contrastRatio(recessedColorsOff.content, recessedColorsOff.surface)
                if (contentRatio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                    failures += "$tag: recessed content contrast ${"%.2f".format(contentRatio)}:1 < 4.5:1"
                }
                val secondaryRatio = ColorContrast.contrastRatio(recessedColorsOff.secondaryContent, recessedColorsOff.surface)
                if (secondaryRatio < ColorContrast.WCAG_AA_TEXT - epsilon) {
                    failures += "$tag: recessed secondaryContent contrast ${"%.2f".format(secondaryRatio)}:1 < 4.5:1"
                }
                val borderRatio = ColorContrast.compositedContrastRatio(recessedColorsOff.border, recessedColorsOff.surface)
                if (borderRatio < ColorContrast.WCAG_AA_CHROME - epsilon) {
                    failures += "$tag: recessed border contrast ${"%.2f".format(borderRatio)}:1 < 3.0:1"
                }

                // 3. ThemedControlStateTokens.resolve hudDisabledContainerColor
                val tokensOff = ThemedControlStateTokens.resolve(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                )
                if (tokensOff.hudDisabledContainerColor.alpha != 1f) {
                    failures += "$tag: hudDisabledContainerColor(glass=false) alpha=${tokensOff.hudDisabledContainerColor.alpha} != 1.0f"
                }
                val tokensOn = ThemedControlStateTokens.resolve(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                )
                if (look.hudOverlaySurfaceAlpha < 1f && tokensOn.hudDisabledContainerColor.alpha >= 1f) {
                    failures += "$tag: hudDisabledContainerColor(glass=true) should stay translucent, got ${tokensOn.hudDisabledContainerColor.alpha}"
                }

                // 4. resolveHudIconButtonTokens (recessed & non-recessed)
                val recessedBtnOff = resolveHudIconButtonTokens(
                    active = false,
                    accent = cs.primary,
                    look = look,
                    colorScheme = cs,
                    glassEnabled = false,
                    recessed = true,
                )
                if (recessedBtnOff.containerColor.alpha != 1f) {
                    failures += "$tag: resolveHudIconButtonTokens(recessed, glass=false) alpha=${recessedBtnOff.containerColor.alpha} != 1.0f"
                }
                val recessedBtnOn = resolveHudIconButtonTokens(
                    active = false,
                    accent = cs.primary,
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    recessed = true,
                )
                if (look.hudOverlaySurfaceAlpha < 1f && recessedBtnOn.containerColor.alpha >= 1f) {
                    failures += "$tag: resolveHudIconButtonTokens(recessed, glass=true) should stay translucent, got ${recessedBtnOn.containerColor.alpha}"
                }

                // 5. resolveWorldChatBarSurfaceConfig (recessed)
                val chatBarOff = resolveWorldChatBarSurfaceConfig(
                    navChrome = pack.navChrome,
                    look = look,
                    inputFocused = false,
                    glassEnabled = false,
                    colorScheme = cs,
                    recessed = true,
                )
                if (chatBarOff.containerColor.alpha != 1f) {
                    failures += "$tag: resolveWorldChatBarSurfaceConfig(recessed, glass=false) alpha=${chatBarOff.containerColor.alpha} != 1.0f"
                }
                val chatBarOn = resolveWorldChatBarSurfaceConfig(
                    navChrome = pack.navChrome,
                    look = look,
                    inputFocused = false,
                    glassEnabled = true,
                    colorScheme = cs,
                    recessed = true,
                )
                if (look.hudOverlaySurfaceAlpha < 1f && chatBarOn.containerColor.alpha >= 1f) {
                    failures += "$tag: resolveWorldChatBarSurfaceConfig(recessed, glass=true) should stay translucent, got ${chatBarOn.containerColor.alpha}"
                }

                // 6. resolveNotificationBellFloatingColors
                val bellOff = resolveNotificationBellFloatingColors(
                    colorScheme = cs,
                    look = look,
                    hasCaution = false,
                    glassEnabled = false,
                )
                if (bellOff.container.alpha != 1f) {
                    failures += "$tag: resolveNotificationBellFloatingColors(glass=false) alpha=${bellOff.container.alpha} != 1.0f"
                }
                val bellOn = resolveNotificationBellFloatingColors(
                    colorScheme = cs,
                    look = look,
                    hasCaution = false,
                    glassEnabled = true,
                )
                if (look.hudOverlaySurfaceAlpha < 1f && bellOn.container.alpha >= 1f) {
                    failures += "$tag: resolveNotificationBellFloatingColors(glass=true) should stay translucent, got ${bellOn.container.alpha}"
                }
            }
        }

        assertTrue(
            "Frosted HUD overlay opaque fallback failures (${failures.size}):\n" +
                failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun projectedBudgetBadgeColorMapEnforcesContrastFloorsAcrossAll64PalettesAndPacks() {
        assertEquals(64, Palettes.ALL.size)
        val modes = listOf(
            Triple("default", LayoutPacks.DEFAULT, false),
            Triple("oled_void", LayoutPacks.LCARS, false),
            Triple("brutalist", LayoutPacks.BRUTALIST, false),
            Triple("high_contrast", LayoutPacks.DEFAULT, true),
        )
        val epsilon = 0.01
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, pack, highContrast) in modes) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                val pillFill = resolveProjectedOverlaySurfaceColor(
                    baseColor = cs.surfaceContainer,
                    look = look,
                    glassEnabled = true,
                    translucentAlpha = NAMEPLATE_PILL_ALPHA,
                )
                val badgeMap = resolveProjectedBudgetBadgeColorMap(
                    colorScheme = cs,
                    lpColors = extra,
                    pillFill = pillFill,
                    defaultTextColor = cs.onSurface,
                    look = look,
                    glassEnabled = true,
                )
                val pillEnvelope = resolveProjectedOverlayBackdropEnvelope(pillFill)
                val expectsOpaque = look.highContrast || look.hudOverlaySurfaceAlpha >= 1f

                for (severity in ParcelBudgetSeverity.entries) {
                    val colors = badgeMap.getValue(severity)
                    val tag = "${palette.key}/$modeName/$severity"
                    if (expectsOpaque) {
                        if (colors.containerColor.alpha != 1f) {
                            failures += "$tag: expected opaque containerColor, got alpha=${colors.containerColor.alpha}"
                        }
                    } else if (kotlin.math.abs(colors.containerColor.alpha - 0.28f) > 0.0001f) {
                        failures += "$tag: expected translucent containerColor alpha=0.28f, got ${colors.containerColor.alpha}"
                    }

                    for (pillBg in pillEnvelope) {
                        val borderRatio = ColorContrast.contrastRatio(colors.borderColor, pillBg)
                        if (borderRatio + epsilon < look.chromeFloor) {
                            failures += "$tag: border contrast $borderRatio < ${look.chromeFloor}"
                        }
                        val effectiveBadgeBg = if (colors.containerColor.alpha >= 1f) {
                            colors.containerColor.copy(alpha = 1f)
                        } else {
                            ColorContrast.compositeOver(colors.containerColor, pillBg)
                        }
                        val textRatio = ColorContrast.contrastRatio(colors.textColor, effectiveBadgeBg)
                        if (textRatio + epsilon < look.textFloor) {
                            failures += "$tag: text contrast $textRatio < ${look.textFloor}"
                        }
                    }
                }
            }
        }

        assertTrue(
            "Projected budget badge contrast failures (${failures.size}):\n" +
                failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun sharedMediaVideoOverlayMeetsWcagAaAcrossAll128PaletteModes() {
        assertEquals(64, Palettes.ALL.size)
        val modes = listOf(
            "standard" to LayoutPacks.DEFAULT,
            "void" to LayoutPacks.LCARS,
        )
        val backdrops = listOf(
            "white" to Color.White,
            "black" to Color.Black,
        )
        val failures = mutableListOf<String>()

        for (palette in Palettes.ALL) {
            for ((modeName, layout) in modes) {
                val extra = buildLinkpointExtraColors(palette, layout)
                val tokens = resolveSharedMediaVideoOverlayColors(extra)
                val tag = "${palette.key}+$modeName"

                if (tokens.featherTop.alpha != 0f) {
                    failures += "$tag: featherTop alpha ${tokens.featherTop.alpha} != 0f"
                }
                if (tokens.scrimTop.alpha < 0.80f) {
                    failures += "$tag: scrimTop alpha ${tokens.scrimTop.alpha} < 0.80f"
                }
                if (tokens.scrimBottom.alpha < tokens.scrimTop.alpha) {
                    failures += "$tag: scrimBottom alpha ${tokens.scrimBottom.alpha} < scrimTop alpha ${tokens.scrimTop.alpha}"
                }
                if (tokens.titleColor.alpha < 1f) {
                    failures += "$tag: titleColor must be opaque (alpha=${tokens.titleColor.alpha})"
                }
                if (tokens.timestampColor.alpha < 1f) {
                    failures += "$tag: timestampColor must be opaque (alpha=${tokens.timestampColor.alpha})"
                }

                for ((stopName, scrimStop) in listOf("top" to tokens.scrimTop, "bottom" to tokens.scrimBottom)) {
                    for ((backdropName, backdrop) in backdrops) {
                        val compositedBg = compositeOver(scrimStop, backdrop)
                        val titleRatio = ColorContrast.contrastRatio(tokens.titleColor, compositedBg)
                        if (titleRatio < ColorContrast.WCAG_AA_TEXT) {
                            failures += "$tag ($stopName over $backdropName): title contrast ${"%.2f".format(titleRatio)}:1 < 4.5:1"
                        }
                        val timestampRatio = ColorContrast.contrastRatio(tokens.timestampColor, compositedBg)
                        if (timestampRatio < ColorContrast.WCAG_AA_TEXT) {
                            failures += "$tag ($stopName over $backdropName): timestamp contrast ${"%.2f".format(timestampRatio)}:1 < 4.5:1"
                        }
                    }
                }
            }
        }

        assertTrue(
            "SharedMediaSheet video overlay failed WCAG AA (4.5:1) across 128 palette modes:\n" +
                failures.joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun lcarsIdleSolidHudChipFillMeetsContrastFloorsAndShaderPacksStayNonTransparent() {
        val lcars = LayoutPacks.LCARS
        val failures = mutableListOf<String>()

        for (highContrast in listOf(false, true)) {
            val minRatio = if (highContrast) {
                ColorContrast.WCAG_HIGH_CONTRAST_TEXT
            } else {
                ColorContrast.WCAG_AA_TEXT
            }
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, lcars, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, lcars, cs, highContrast = highContrast)
                val look = LookResolver.resolve(lcars, cs, extra, highContrast = highContrast)
                val (fg, activeBaseBg) = hudChipColors(
                    active = false,
                    accent = cs.primary,
                    navChrome = lcars.navChrome,
                    colorScheme = cs,
                    extra = extra,
                    highContrast = highContrast,
                )
                val solidIdleBg = hudChipSolidBackgroundColor(
                    isActive = false,
                    activeBaseBg = activeBaseBg,
                    resolvedLook = look,
                    colorScheme = cs,
                )
                val chipIdleBg = hudChipBackgroundColor(
                    pack = lcars,
                    isActive = false,
                    enabled = true,
                    activeBaseBg = activeBaseBg,
                    resolvedLook = look,
                    colorScheme = cs,
                    highContrast = highContrast,
                )
                val tag = "${palette.key}/lcars(hc=$highContrast)"
                if (solidIdleBg != chipIdleBg) {
                    failures += "$tag: hudChipSolidBackgroundColor=$solidIdleBg != hudChipBackgroundColor=$chipIdleBg"
                }
                if (highContrast && solidIdleBg.alpha != 1f) {
                    failures += "$tag: high-contrast LCARS idle fill should be opaque, got alpha=${solidIdleBg.alpha}"
                }
                for ((viewportName, viewport) in listOf("white" to Color.White, "black" to Color.Black)) {
                    val compositedBg = compositeOver(solidIdleBg, viewport)
                    val compositedFg = compositeOver(fg, compositedBg)
                    val ratio = ColorContrast.contrastRatio(compositedFg, compositedBg)
                    if (ratio < minRatio) {
                        failures += "$tag over $viewportName: contrast=${"%.2f".format(ratio)} < $minRatio"
                    }
                }
            }
        }

        val glossPacks = LayoutPacks.ALL.filter {
            LookResolver.effectiveSurfaceTreatment(it, highContrast = false) == SurfaceTreatment.GLOSS
        }
        val frostedPacks = LayoutPacks.ALL.filter {
            LookResolver.effectiveSurfaceTreatment(it, highContrast = false) == SurfaceTreatment.FROSTED
        }
        val macAquaPacks = LayoutPacks.ALL.filter { it.navChrome == NavChrome.MAC_AQUA }
        assertTrue("Expected at least one GLOSS pack", glossPacks.isNotEmpty())
        assertTrue("Expected at least one FROSTED pack", frostedPacks.isNotEmpty())
        assertTrue("Expected at least one MAC_AQUA pack", macAquaPacks.isNotEmpty())

        for (pack in (glossPacks + frostedPacks + macAquaPacks).distinct()) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack, cs)
                val look = LookResolver.resolve(pack, cs, extra)
                for (active in listOf(false, true)) {
                    val (_, activeBaseBg) = hudChipColors(
                        active = active,
                        accent = cs.primary,
                        navChrome = pack.navChrome,
                        colorScheme = cs,
                        extra = extra,
                    )
                    val solidBg = hudChipSolidBackgroundColor(
                        isActive = active,
                        activeBaseBg = activeBaseBg,
                        resolvedLook = look,
                        colorScheme = cs,
                    )
                    if (solidBg == Color.Transparent || solidBg.alpha <= 0f) {
                        failures += "${palette.key}/${pack.key}(active=$active): hudChipSolidBackgroundColor returned transparent fill $solidBg"
                    }
                }
            }
        }

        assertTrue(
            "Solid HUD chip background regression failures (${failures.size}):\n" +
                failures.take(20).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun sharpCornerProjectedWorldLabelFrameStyleScalesBorderWidthInHighContrast() {
        assertEquals(64, Palettes.ALL.size)
        val sharpPacks = listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY, LayoutPacks.PRESS)
        for (palette in Palettes.ALL) {
            for (pack in sharpPacks) {
                val standardCs = buildLinkpointColorScheme(palette, pack, highContrast = false)
                val standardExtra = buildLinkpointExtraColors(palette, pack, standardCs, highContrast = false)
                val standardLook = LookResolver.resolve(pack, standardCs, standardExtra, highContrast = false)
                val standardFrameStyle = resolveProjectedWorldLabelFrameStyle(
                    layout = pack,
                    look = standardLook,
                    colorScheme = standardCs,
                    extraColors = standardExtra,
                )
                val expectedStandardWidth = if (standardLook.isCommandPromptChrome) {
                    standardLook.viewportOverlayBorder?.width ?: standardLook.controlBorderWidth
                } else {
                    1.dp
                }
                assertEquals(
                    "${palette.key}/${pack.key} standard mode should keep expected borderWidthDp",
                    expectedStandardWidth,
                    standardFrameStyle.borderWidthDp,
                )

                val highContrastCs = buildLinkpointColorScheme(palette, pack, highContrast = true)
                val highContrastExtra = buildLinkpointExtraColors(palette, pack, highContrastCs, highContrast = true)
                val highContrastLook = LookResolver.resolve(pack, highContrastCs, highContrastExtra, highContrast = true)
                val highContrastFrameStyle = resolveProjectedWorldLabelFrameStyle(
                    layout = pack,
                    look = highContrastLook,
                    colorScheme = highContrastCs,
                    extraColors = highContrastExtra,
                )
                assertEquals(
                    "${palette.key}/${pack.key} High Contrast should use controlBorderWidth",
                    highContrastLook.controlBorderWidth,
                    highContrastFrameStyle.borderWidthDp,
                )
                assertEquals(
                    "${palette.key}/${pack.key} High Contrast should resolve 2.dp borderWidthDp",
                    2.dp,
                    highContrastFrameStyle.borderWidthDp,
                )
            }
        }
    }

    @Test
    fun pipBoyProjectedWorldLabelAndChatBubbleBordersMeetCompositedContrastFloors() {
        val pipBoyPaletteKeys = listOf(
            "pipboy_green",
            "pipboy_amber",
            "pipboy_blue",
            "pipboy_white",
            "pipboy_manual",
        )
        val pack = LayoutPacks.PIP_BOY
        val failures = mutableListOf<String>()
        var translucentFrameCount = 0

        for (paletteKey in pipBoyPaletteKeys) {
            val palette = Palettes.byKey(paletteKey)
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                val expectedFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else ColorContrast.WCAG_AA_CHROME
                val expectedBorderWidth = if (highContrast) 2.dp else (look.viewportOverlayBorder?.width ?: look.controlBorderWidth)

                for (glassEnabled in listOf(true, false)) {
                    val modeTag = "$paletteKey(hc=$highContrast,glass=$glassEnabled)"
                    val frameStyle = resolveProjectedWorldLabelFrameStyle(
                        layout = pack,
                        look = look,
                        colorScheme = cs,
                        extraColors = extra,
                        glassEnabled = glassEnabled,
                    )

                    if (frameStyle.borderWidthDp != expectedBorderWidth) {
                        failures += "$modeTag/frame: borderWidthDp=${frameStyle.borderWidthDp} != $expectedBorderWidth"
                    }
                    if (frameStyle.bubbleCornerDp != 2.dp || frameStyle.nameplateCornerDp != 2.dp || frameStyle.hoverCornerDp != 2.dp) {
                        failures += "$modeTag/frame: expected 2.dp corners, got " +
                            "(${frameStyle.bubbleCornerDp}, ${frameStyle.nameplateCornerDp}, ${frameStyle.hoverCornerDp})"
                    }
                    if (!glassEnabled || highContrast) {
                        if (frameStyle.borderColor.alpha != 1f) {
                            failures += "$modeTag/frame: expected opaque 1.0f border, got alpha=${frameStyle.borderColor.alpha}"
                        }
                    } else if (frameStyle.borderColor.alpha < 1f) {
                        translucentFrameCount++
                    }

                    val nameplateBackdrops = resolveProjectedOverlayBackdropEnvelope(frameStyle.nameplateFill)
                    val hoverBackdrops = resolveProjectedOverlayBackdropEnvelope(frameStyle.hoverFill)
                    for (bg in nameplateBackdrops) {
                        val ratio = ColorContrast.compositedContrastRatio(frameStyle.borderColor, bg)
                        if (ratio < expectedFloor) {
                            failures += "$modeTag/nameplate: composited border contrast %.2f < %.2f (alpha=%.3f)".format(
                                ratio,
                                expectedFloor,
                                frameStyle.borderColor.alpha,
                            )
                        }
                    }
                    for (bg in hoverBackdrops) {
                        val ratio = ColorContrast.compositedContrastRatio(frameStyle.borderColor, bg)
                        if (ratio < expectedFloor) {
                            failures += "$modeTag/hover: composited border contrast %.2f < %.2f (alpha=%.3f)".format(
                                ratio,
                                expectedFloor,
                                frameStyle.borderColor.alpha,
                            )
                        }
                    }

                    for (bubbleOpacity in listOf(0.80f, 0.40f)) {
                        val bubbleChrome = resolveProjectedBubbleChromeColors(
                            frameStyle = frameStyle,
                            colorScheme = cs,
                            extraColors = extra,
                            look = look,
                            clampedBubbleOpacity = bubbleOpacity,
                            glassEnabled = glassEnabled,
                        )
                        if ((!glassEnabled || highContrast) && bubbleChrome.chatBubbleBorderBaseColor.alpha != 1f) {
                            failures += "$modeTag/chat(op=$bubbleOpacity): expected opaque 1.0f border, got " +
                                "alpha=${bubbleChrome.chatBubbleBorderBaseColor.alpha}"
                        }
                        val chatBackdrops = resolveProjectedOverlayBackdropEnvelope(bubbleChrome.chatBubbleBaseFill)
                        for (bg in chatBackdrops) {
                            val ratio = ColorContrast.compositedContrastRatio(bubbleChrome.chatBubbleBorderBaseColor, bg)
                            if (ratio < expectedFloor) {
                                failures += "$modeTag/chat(op=$bubbleOpacity): composited border contrast %.2f < %.2f (alpha=%.3f)".format(
                                    ratio,
                                    expectedFloor,
                                    bubbleChrome.chatBubbleBorderBaseColor.alpha,
                                )
                            }
                        }
                    }
                }
            }
        }

        assertTrue(
            "Expected at least one Pip-Boy palette in default glass mode to preserve translucent nameplate/hover borders",
            translucentFrameCount > 0,
        )
        assertTrue(
            "Pip-Boy projected border contrast failures (${failures.size}):\n" +
                failures.take(25).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun pipBoyProjectedLookAtFrameStyleUsesViewportOverlayBorderAndMeetsContrastFloors() {
        val pipBoyPaletteKeys = listOf(
            "pipboy_green",
            "pipboy_amber",
            "pipboy_blue",
            "pipboy_white",
            "pipboy_manual",
        )
        val pack = LayoutPacks.PIP_BOY
        val failures = mutableListOf<String>()
        var translucentFrameCount = 0
        var distinctFromTrackOutlineCount = 0

        for (paletteKey in pipBoyPaletteKeys) {
            val palette = Palettes.byKey(paletteKey)
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                val expectedFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else ColorContrast.WCAG_AA_CHROME
                val expectedBorderWidth = if (highContrast) 2.dp else (look.viewportOverlayBorder?.width ?: look.controlBorderWidth)
                val rawViewportBorder = (look.viewportOverlayBorder?.brush as? SolidColor)?.value ?: look.controlBorder

                for (glassEnabled in listOf(true, false)) {
                    val modeTag = "$paletteKey(hc=$highContrast,glass=$glassEnabled)"
                    val lookAtStyle = resolveProjectedLookAtFrameStyle(
                        layout = pack,
                        look = look,
                        colorScheme = cs,
                        extraColors = extra,
                        glassEnabled = glassEnabled,
                    )

                    if (lookAtStyle.cornerStyle != HudOverlayCornerStyle.ROUNDED) {
                        failures += "$modeTag: expected ROUNDED cornerStyle, got ${lookAtStyle.cornerStyle}"
                    }
                    if (lookAtStyle.cornerRadiusDp != pack.cornerSmall) {
                        failures += "$modeTag: cornerRadiusDp=${lookAtStyle.cornerRadiusDp} != ${pack.cornerSmall}"
                    }
                    if (lookAtStyle.borderWidthDp != expectedBorderWidth) {
                        failures += "$modeTag: borderWidthDp=${lookAtStyle.borderWidthDp} != $expectedBorderWidth"
                    }
                    if (!glassEnabled || highContrast) {
                        if (lookAtStyle.fillColor.alpha != 1f) {
                            failures += "$modeTag: expected opaque 1.0f fill, got alpha=${lookAtStyle.fillColor.alpha}"
                        }
                        if (lookAtStyle.borderColor.alpha != 1f) {
                            failures += "$modeTag: expected opaque 1.0f border, got alpha=${lookAtStyle.borderColor.alpha}"
                        }
                    } else if (lookAtStyle.borderColor.alpha < 1f) {
                        translucentFrameCount++
                    }

                    val expectedBorderColor = resolveProjectedOverlayBorderColor(
                        rawBorder = rawViewportBorder,
                        fillColor = lookAtStyle.fillColor,
                        minRatio = look.chromeFloor,
                        borderAlpha = if (glassEnabled && !highContrast) look.hudOverlayBorderAlpha.coerceIn(0f, 1f) else 1f,
                    )
                    if (lookAtStyle.borderColor != expectedBorderColor) {
                        failures += "$modeTag: borderColor=${lookAtStyle.borderColor} != viewportOverlayBorder-derived $expectedBorderColor"
                    }

                    val trackOutlineBorder = resolveProjectedOverlayBorderColor(
                        rawBorder = extra.trackOutline,
                        fillColor = lookAtStyle.fillColor,
                        minRatio = look.chromeFloor,
                    )
                    if (lookAtStyle.borderColor != trackOutlineBorder) {
                        distinctFromTrackOutlineCount++
                    }

                    val backdrops = resolveProjectedOverlayBackdropEnvelope(lookAtStyle.fillColor)
                    for (bg in backdrops) {
                        val ratio = ColorContrast.compositedContrastRatio(lookAtStyle.borderColor, bg)
                        if (ratio < expectedFloor) {
                            failures += "$modeTag: composited border contrast %.2f < %.2f (alpha=%.3f)".format(
                                ratio,
                                expectedFloor,
                                lookAtStyle.borderColor.alpha,
                            )
                        }
                    }
                }
            }
        }

        assertTrue(
            "Expected at least one Pip-Boy palette in default glass mode to preserve translucent LookAt borders",
            translucentFrameCount > 0,
        )
        assertTrue(
            "Expected Pip-Boy LookAt borders to use look.viewportOverlayBorder rather than extraColors.trackOutline",
            distinctFromTrackOutlineCount > 0,
        )
        assertTrue(
            "Pip-Boy projected LookAt frame contrast failures (${failures.size}):\n" +
                failures.take(25).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun cyberpunkHudLoupeCrosshairStyleMeetsContrastAndStrokeFloorsAcrossAll256PaletteModes() {
        assertEquals(64, Palettes.ALL.size)
        val modes = listOf(
            Triple("STANDARD", LayoutPacks.CYBERPUNK, false),
            Triple("OLED_VOID", LayoutPacks.CYBERPUNK.copy(useVoidBackground = true), false),
            Triple("HIGH_CONTRAST", LayoutPacks.CYBERPUNK, true),
            Triple("OLED_VOID_HIGH_CONTRAST", LayoutPacks.CYBERPUNK.copy(useVoidBackground = true), true),
        )
        val failures = mutableListOf<String>()

        for ((modeName, layout, highContrast) in modes) {
            for (palette in Palettes.ALL) {
                val cs = buildLinkpointColorScheme(palette, layout, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(palette, layout, cs, highContrast = highContrast)
                val look = LookResolver.resolve(layout, cs, extra, highContrast = highContrast)
                val style = resolveHudLoupeCrosshairStyle(
                    look = look,
                    colorScheme = cs,
                    extra = extra,
                )
                val tag = "${palette.key}/$modeName"

                if (style.strokeColor.alpha != 1f) {
                    failures += "$tag: crosshair foreground must be opaque, got alpha=${style.strokeColor.alpha}"
                }
                val haloColor = style.haloColor
                if (haloColor == null) {
                    failures += "$tag: Cyberpunk loupe crosshair must resolve a contrast halo"
                } else {
                    if (haloColor.alpha != 1f) {
                        failures += "$tag: crosshair halo must be opaque, got alpha=${haloColor.alpha}"
                    }
                    val ratio = ColorContrast.contrastRatio(style.strokeColor, haloColor)
                    if (ratio < look.chromeFloor) {
                        failures += "$tag: stroke-to-halo contrast ${"%.2f".format(ratio)}:1 < ${look.chromeFloor}:1"
                    }
                }
                if (style.haloPad <= 0.dp) {
                    failures += "$tag: Cyberpunk loupe crosshair haloPad must be > 0.dp, got ${style.haloPad}"
                }
                val expectedStrokeWidth = if (highContrast) 2.dp else 1.dp
                if (highContrast && style.strokeWidth < 2.dp) {
                    failures += "$tag: High Contrast crosshair strokeWidth ${style.strokeWidth} < 2.dp"
                }
                if (style.strokeWidth != expectedStrokeWidth) {
                    failures += "$tag: expected strokeWidth $expectedStrokeWidth, got ${style.strokeWidth}"
                }
            }
        }

        // Verify non-Cyberpunk loupe theme keeps its unbacked 0.78f alpha 1.dp crosshair unchanged.
        val defaultPalette = Palettes.ALL.first()
        val defaultCs = buildLinkpointColorScheme(defaultPalette, LayoutPacks.DEFAULT, highContrast = false)
        val defaultExtra = buildLinkpointExtraColors(defaultPalette, LayoutPacks.DEFAULT, defaultCs, highContrast = false)
        val defaultLook = LookResolver.resolve(LayoutPacks.DEFAULT, defaultCs, defaultExtra, highContrast = false)
        val defaultStyle = resolveHudLoupeCrosshairStyle(
            look = defaultLook,
            colorScheme = defaultCs,
            extra = defaultExtra,
        )
        assertEquals(defaultCs.primary.copy(alpha = 0.78f), defaultStyle.strokeColor)
        assertEquals(null, defaultStyle.haloColor)
        assertEquals(1.dp, defaultStyle.strokeWidth)
        assertEquals(0.dp, defaultStyle.haloPad)

        assertTrue(
            "Cyberpunk HUD loupe crosshair contrast/stroke failures (${failures.size}):\n" +
                failures.take(25).joinToString("\n"),
            failures.isEmpty(),
        )
    }

    @Test
    fun wireframeHudLoupeCrosshairRingAndReticleUseOpaqueStrokesWithoutTranslucentWashes() {
        val ink = Palettes.byKey("ink")
        for (pack in listOf(LayoutPacks.BRUTALIST, LayoutPacks.TERMINAL)) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(ink, pack, highContrast = highContrast)
                val extra = buildLinkpointExtraColors(ink, pack, cs, highContrast = highContrast)
                val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                assertTrue("${pack.key} must use wireframe chrome policy", look.usesWireframeChromePolicy)

                val crosshairStyle = resolveHudLoupeCrosshairStyle(
                    look = look,
                    colorScheme = cs,
                    extra = extra,
                )
                assertEquals("${pack.key} crosshair must be opaque", 1f, crosshairStyle.strokeColor.alpha, 0.001f)
                assertEquals("${pack.key} crosshair has no halo", null, crosshairStyle.haloColor)
                assertEquals(0.dp, crosshairStyle.haloPad)
                if (highContrast) {
                    assertTrue("${pack.key} HC crosshair width >= 2.dp", crosshairStyle.strokeWidth >= 2.dp)
                } else {
                    assertEquals("${pack.key} std crosshair width == 1.dp", 1.dp, crosshairStyle.strokeWidth)
                }

                val ringAndReticle = resolveHudLoupeRingAndReticleStyle(
                    look = look,
                    colorScheme = cs,
                )
                assertEquals("${pack.key} finger ring must omit translucent fill", null, ringAndReticle.fingerRingFillColor)
                assertEquals("${pack.key} reticle must omit translucent fill", null, ringAndReticle.reticleFillColor)
                assertEquals("${pack.key} finger ring stroke must be opaque", 1f, ringAndReticle.fingerRingStrokeColor.alpha, 0.001f)
                assertEquals("${pack.key} reticle stroke must be opaque", 1f, ringAndReticle.reticleStrokeColor.alpha, 0.001f)
                if (highContrast) {
                    assertTrue("${pack.key} HC finger ring width >= 2.dp", ringAndReticle.fingerRingStrokeWidth >= 2.dp)
                    assertTrue("${pack.key} HC reticle width >= 2.dp", ringAndReticle.reticleStrokeWidth >= 2.dp)
                } else {
                    assertEquals("${pack.key} std finger ring width == 1.dp", 1.dp, ringAndReticle.fingerRingStrokeWidth)
                    assertEquals("${pack.key} std reticle width == 1.dp", 1.dp, ringAndReticle.reticleStrokeWidth)
                }
            }
        }

        // Standard non-wireframe pack preserves translucent fills and 0.78f crosshair/ring strokes.
        val defaultCs = buildLinkpointColorScheme(ink, LayoutPacks.DEFAULT, highContrast = false)
        val defaultExtra = buildLinkpointExtraColors(ink, LayoutPacks.DEFAULT, defaultCs, highContrast = false)
        val defaultLook = LookResolver.resolve(LayoutPacks.DEFAULT, defaultCs, defaultExtra, highContrast = false)
        val defaultRingAndReticle = resolveHudLoupeRingAndReticleStyle(defaultLook, defaultCs)
        assertEquals(defaultCs.primary.copy(alpha = 0.16f), defaultRingAndReticle.fingerRingFillColor)
        assertEquals(defaultCs.primary.copy(alpha = 0.78f), defaultRingAndReticle.fingerRingStrokeColor)
        assertEquals(2.dp, defaultRingAndReticle.fingerRingStrokeWidth)
        assertEquals(defaultCs.primary.copy(alpha = 0.22f), defaultRingAndReticle.reticleFillColor)
        assertEquals(defaultCs.primary, defaultRingAndReticle.reticleStrokeColor)
        assertEquals(1.5.dp, defaultRingAndReticle.reticleStrokeWidth)

        // Cyberpunk preserves its octagon halo crosshair and non-wireframe ring/reticle washes.
        val cyberCs = buildLinkpointColorScheme(ink, LayoutPacks.CYBERPUNK, highContrast = false)
        val cyberExtra = buildLinkpointExtraColors(ink, LayoutPacks.CYBERPUNK, cyberCs, highContrast = false)
        val cyberLook = LookResolver.resolve(LayoutPacks.CYBERPUNK, cyberCs, cyberExtra, highContrast = false)
        val cyberCrosshair = resolveHudLoupeCrosshairStyle(cyberLook, cyberCs, cyberExtra)
        assertNotNull("Cyberpunk loupe crosshair keeps contrast halo", cyberCrosshair.haloColor)
        val cyberRingAndReticle = resolveHudLoupeRingAndReticleStyle(cyberLook, cyberCs)
        assertEquals(cyberCs.primary.copy(alpha = 0.16f), cyberRingAndReticle.fingerRingFillColor)
        assertEquals(cyberCs.primary.copy(alpha = 0.22f), cyberRingAndReticle.reticleFillColor)
    }

    @Test
    fun terminalAndPipBoyProjectedBubblesPreservePrimaryWireframeBordersAcrossModes() {
        val terminalPacks = listOf(LayoutPacks.TERMINAL, LayoutPacks.PIP_BOY)
        val failures = mutableListOf<String>()
        var distinctHighContrastChatCount = 0
        var distinctRecentVoiceCount = 0

        for (pack in terminalPacks) {
            for (palette in Palettes.ALL) {
                for (highContrast in listOf(false, true)) {
                    val cs = buildLinkpointColorScheme(palette, pack, highContrast = highContrast)
                    val extra = buildLinkpointExtraColors(palette, pack, cs, highContrast = highContrast)
                    val look = LookResolver.resolve(pack, cs, extra, highContrast = highContrast)
                    assertTrue("${pack.key} must resolve as command prompt chrome", look.isCommandPromptChrome)
                    val expectedFloor = if (highContrast) ColorContrast.WCAG_HIGH_CONTRAST_CHROME else ColorContrast.WCAG_AA_CHROME

                    for (glassEnabled in listOf(true, false)) {
                        val effectiveGlassEnabled = glassEnabled && !highContrast
                        val expectedBorderAlpha = if (effectiveGlassEnabled) {
                            look.hudOverlayBorderAlpha.coerceIn(0f, 1f)
                        } else {
                            1f
                        }
                        val frameStyle = resolveProjectedWorldLabelFrameStyle(
                            layout = pack,
                            look = look,
                            colorScheme = cs,
                            extraColors = extra,
                            glassEnabled = glassEnabled,
                        )

                        for (bubbleOpacity in listOf(0.80f, 0.40f)) {
                            val tag = "${pack.key}/${palette.key}(hc=$highContrast,glass=$glassEnabled,op=$bubbleOpacity)"
                            val bubbleChrome = resolveProjectedBubbleChromeColors(
                                frameStyle = frameStyle,
                                colorScheme = cs,
                                extraColors = extra,
                                look = look,
                                clampedBubbleOpacity = bubbleOpacity,
                                glassEnabled = glassEnabled,
                            )

                            val expectedChatBorder = resolveProjectedOverlayBorderColor(
                                rawBorder = frameStyle.borderColor.copy(alpha = 1f),
                                fillColor = bubbleChrome.chatBubbleBaseFill,
                                minRatio = look.chromeFloor,
                                borderAlpha = expectedBorderAlpha,
                            )
                            if (bubbleChrome.chatBubbleBorderBaseColor != expectedChatBorder) {
                                failures += "$tag/chat: expected wireframe border $expectedChatBorder, got ${bubbleChrome.chatBubbleBorderBaseColor}"
                            }
                            if (!effectiveGlassEnabled && bubbleChrome.chatBubbleBorderBaseColor.alpha != 1f) {
                                failures += "$tag/chat: expected opaque 1.0f border, got alpha=${bubbleChrome.chatBubbleBorderBaseColor.alpha}"
                            }
                            val chatBackdrops = resolveProjectedOverlayBackdropEnvelope(bubbleChrome.chatBubbleBaseFill)
                            val maxAchievableChatContrast = maxOf(
                                chatBackdrops.minOf { ColorContrast.contrastRatio(ColorContrast.BLACK, it) },
                                chatBackdrops.minOf { ColorContrast.contrastRatio(ColorContrast.WHITE, it) },
                            )
                            val chatContrastTarget = if (!effectiveGlassEnabled || palette.key.startsWith("terminal_") || palette.key.startsWith("pipboy_")) {
                                expectedFloor
                            } else {
                                minOf(expectedFloor, maxAchievableChatContrast)
                            }
                            for (bg in chatBackdrops) {
                                val ratio = ColorContrast.compositedContrastRatio(bubbleChrome.chatBubbleBorderBaseColor, bg)
                                if (ratio < chatContrastTarget - 0.01) {
                                    failures += "$tag/chat: border contrast ${"%.2f".format(ratio)}:1 < ${"%.2f".format(chatContrastTarget)}:1"
                                }
                            }
                            if (highContrast) {
                                val trackOutlineChatBorder = resolveProjectedOverlayBorderColor(
                                    rawBorder = extra.trackOutline,
                                    fillColor = bubbleChrome.chatBubbleBaseFill,
                                    minRatio = look.chromeFloor,
                                ).copy(alpha = expectedBorderAlpha)
                                if (bubbleChrome.chatBubbleBorderBaseColor != trackOutlineChatBorder) {
                                    distinctHighContrastChatCount++
                                }
                            }

                            val voiceBackdrops = resolveProjectedOverlayBackdropEnvelope(bubbleChrome.voiceBubbleBaseFill)
                            val expectedVoiceRecentBorder = resolveProjectedOverlayBorderColor(
                                rawBorder = frameStyle.borderColor.copy(alpha = 1f),
                                backgrounds = voiceBackdrops,
                                minRatio = look.chromeFloor,
                            )
                            if (bubbleChrome.voiceBubbleRecentBorderColor != expectedVoiceRecentBorder) {
                                failures += "$tag/voiceRecent: expected wireframe border $expectedVoiceRecentBorder, got ${bubbleChrome.voiceBubbleRecentBorderColor}"
                            }
                            for (bg in voiceBackdrops) {
                                val ratio = ColorContrast.compositedContrastRatio(bubbleChrome.voiceBubbleRecentBorderColor, bg)
                                if (ratio < expectedFloor - 0.01) {
                                    failures += "$tag/voiceRecent: border contrast ${"%.2f".format(ratio)}:1 < ${"%.2f".format(expectedFloor)}:1"
                                }
                            }
                            val trackOutlineVoiceBorder = resolveProjectedOverlayBorderColor(
                                rawBorder = extra.trackOutline,
                                backgrounds = voiceBackdrops,
                                minRatio = look.chromeFloor,
                            )
                            if (bubbleChrome.voiceBubbleRecentBorderColor != trackOutlineVoiceBorder) {
                                distinctRecentVoiceCount++
                            }
                        }
                    }
                }
            }
        }

        // Verify non-terminal packs continue using extra.trackOutline in High Contrast mode.
        val defaultPack = LayoutPacks.DEFAULT
        val defaultPalette = Palettes.ALL.first()
        val defaultCs = buildLinkpointColorScheme(defaultPalette, defaultPack, highContrast = true)
        val defaultExtra = buildLinkpointExtraColors(defaultPalette, defaultPack, defaultCs, highContrast = true)
        val defaultLook = LookResolver.resolve(defaultPack, defaultCs, defaultExtra, highContrast = true)
        val defaultFrame = resolveProjectedWorldLabelFrameStyle(
            layout = defaultPack,
            look = defaultLook,
            colorScheme = defaultCs,
            extraColors = defaultExtra,
            glassEnabled = true,
        )
        val defaultBubble = resolveProjectedBubbleChromeColors(
            frameStyle = defaultFrame,
            colorScheme = defaultCs,
            extraColors = defaultExtra,
            look = defaultLook,
            clampedBubbleOpacity = 0.80f,
            glassEnabled = true,
        )
        val expectedDefaultChatBorder = resolveProjectedOverlayBorderColor(
            rawBorder = defaultExtra.trackOutline,
            fillColor = defaultBubble.chatBubbleBaseFill,
            minRatio = defaultLook.chromeFloor,
        ).copy(alpha = 1f)
        assertEquals(expectedDefaultChatBorder, defaultBubble.chatBubbleBorderBaseColor)
        val expectedDefaultVoiceRecent = resolveProjectedOverlayBorderColor(
            rawBorder = defaultExtra.trackOutline,
            backgrounds = resolveProjectedOverlayBackdropEnvelope(defaultBubble.voiceBubbleBaseFill),
            minRatio = defaultLook.chromeFloor,
        )
        assertEquals(expectedDefaultVoiceRecent, defaultBubble.voiceBubbleRecentBorderColor)

        assertTrue(
            "Expected High Contrast Terminal/Pip-Boy chat borders to differ from trackOutline",
            distinctHighContrastChatCount > 0,
        )
        assertTrue(
            "Expected Terminal/Pip-Boy recent voice borders to differ from trackOutline",
            distinctRecentVoiceCount > 0,
        )
        assertTrue(
            "Terminal/Pip-Boy projected bubble wireframe border failures (${failures.size}):\n" +
                failures.take(25).joinToString("\n"),
            failures.isEmpty(),
        )
    }
}
