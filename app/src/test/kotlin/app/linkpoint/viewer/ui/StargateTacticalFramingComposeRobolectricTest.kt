package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.LagSeverity
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.audio.StreamMeta
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.ChamferSurfaceRole
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.resolveChamferCutSize
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.ParcelAudioBarContent
import app.linkpoint.viewer.ui.components.SheetDragHandleStyle
import app.linkpoint.viewer.ui.components.StargateTacticalColors
import app.linkpoint.viewer.ui.components.StargateTelemetryCardColors
import app.linkpoint.viewer.ui.components.SurfaceCornerRadii
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_CYBERPUNK_FOOTER_DIVIDER_TAG
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_FOOTER_ACTION_ROW_TAG
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_STARGATE_FOOTER_DIVIDER_TAG
import app.linkpoint.viewer.ui.components.THEMED_DIALOG_SWISS_FOOTER_DIVIDER_TAG
import app.linkpoint.viewer.ui.components.THEMED_SHEET_STARGATE_DRAG_HANDLE_TAG
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedClickableSurface
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDockedSheetSurface
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTelemetryCard
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.ThemedViewportOverlay
import app.linkpoint.viewer.ui.components.chromeSurfaceFrame
import app.linkpoint.viewer.ui.components.modalChromeTokens
import app.linkpoint.viewer.ui.components.panelChromeStyle
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceBorder
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceFramingSpec
import app.linkpoint.viewer.ui.components.resolveHudSurfaceBorderPolicy
import app.linkpoint.viewer.ui.components.resolveLinkpointSnackbarStyle
import app.linkpoint.viewer.ui.components.resolveSheetShaderCornerRadii
import app.linkpoint.viewer.ui.components.resolveStargateChevronSegments
import app.linkpoint.viewer.ui.components.resolveStargateCornerChamfers
import app.linkpoint.viewer.ui.components.resolveStargateTacticalFrameColors
import app.linkpoint.viewer.ui.components.resolveStargateTelemetryCardColors
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import app.linkpoint.viewer.ui.components.sheetDragHandleShapeFor
import app.linkpoint.viewer.ui.components.sheetDragHandleStyleFor
import app.linkpoint.viewer.ui.components.sheetLeadingEdgeShapeFor
import app.linkpoint.viewer.ui.components.sheetTopShapeFor
import app.linkpoint.viewer.ui.components.shouldUseStargateViewportOverlayTacticalFrame
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.ui.components.stargateTacticalFrame
import app.linkpoint.viewer.ui.components.themedChromeSurfaceDecoration
import app.linkpoint.viewer.world.ExternalPresentationState
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.PI
import kotlin.math.roundToInt

/**
 * Behavioral Robolectric Compose UI and WCAG 2.2 AA contrast tests for Stargate Command
 * tactical framing across `ThemedHudSurface`/`ThemedToolPanel` and all 6 overlay, drawer,
 * chat bar, cockpit, and split-host surfaces under `stargate_atlantis`, `stargate_sg1`,
 * and `stargate_destiny` palettes.
 */
@RunWith(RobolectricTestRunner::class)
class StargateTacticalFramingComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val stargatePalettes by lazy {
        listOf(
            Palettes.byKey("stargate_atlantis"),
            Palettes.byKey("stargate_sg1"),
            Palettes.byKey("stargate_destiny"),
        )
    }

    private fun captureRootBitmap(rootView: View): Bitmap {
        val bitmap = Bitmap.createBitmap(rootView.width, rootView.height, Bitmap.Config.ARGB_8888)
        rootView.draw(Canvas(bitmap))
        return bitmap
    }

    private fun assertStargateTacticalFramePixels(
        bitmap: Bitmap,
        nodeTag: String,
        density: Density,
        expectedBorderColor: Color,
        expectedChevronColor: Color? = null,
        chamferSize: Dp = 7.dp,
        strokeWidth: Dp = 1.5.dp,
        expectedTopBorderColor: Color = expectedBorderColor,
        label: String = nodeTag,
    ) {
        val bounds = composeRule.onNodeWithTag(nodeTag).fetchSemanticsNode().boundsInRoot
        val swPx = with(density) { strokeWidth.toPx() }.coerceAtLeast(1f)
        val halfPx = swPx / 2f
        val maxChamfer = minOf(bounds.width, bounds.height) * 0.25f
        val chamferPx = with(density) { chamferSize.toPx() }.coerceIn(0f, maxChamfer)
        val armPx = (chamferPx * 1.4f).coerceAtMost(minOf(bounds.width, bounds.height) * 0.35f)
        val bracketX = (bounds.left + halfPx + chamferPx + armPx * 0.5f).roundToInt()
        val topBracketY = (bounds.top + halfPx).toInt()
        val bottomBracketY = (bounds.bottom - halfPx).toInt()

        assertEquals(
            "$label top-left tactical bracket pixel must match expected border color",
            expectedTopBorderColor.toArgb(),
            bitmap.getPixel(bracketX, topBracketY),
        )
        assertEquals(
            "$label bottom-left tactical bracket pixel must match expected border color",
            expectedBorderColor.toArgb(),
            bitmap.getPixel(bracketX, bottomBracketY),
        )

        if (expectedChevronColor != null) {
            assertTrue(
                "$label must be large enough (>= 64dp x 20dp) to draw top-center chevron notches",
                bounds.width >= with(density) { 64.dp.toPx() } && bounds.height >= with(density) { 20.dp.toPx() },
            )
            val chevronX = ((bounds.left + bounds.right) * 0.5f).roundToInt()
            val chevronY = (bounds.top + swPx + with(density) { 1.25.dp.toPx() }).roundToInt()
            assertEquals(
                "$label top-center chevron pixel must match expected chevronActive color",
                expectedChevronColor.toArgb(),
                bitmap.getPixel(chevronX, chevronY),
            )
        }
    }

    @Test
    fun stargateTacticalColorsAndRadarHalosMeetWcagAaAcrossAllLightAndDarkPalettes() {
        assertTrue("Expected both light and dark palettes", Palettes.ALL.any { it.light } && Palettes.ALL.any { !it.light })
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
            val lp = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE)
            val look = LookResolver.resolve(LayoutPacks.STARGATE, cs, lp)

            val containers = listOf(
                cs.background,
                cs.surface,
                cs.surfaceContainerLow,
                cs.surfaceContainer,
                cs.surfaceContainerHigh,
                look.panelSurface,
            )
            for (bg in containers) {
                val opaqueBg = bg.copy(alpha = 1f)
                val tactical = stargateTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = opaqueBg,
                    highContrast = false,
                )
                assertTrue(
                    "Border contrast < 3.0:1 for palette=${palette.key}",
                    ColorContrast.contrastRatio(tactical.border, opaqueBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Active chevron contrast < 3.0:1 for palette=${palette.key}",
                    ColorContrast.contrastRatio(tactical.chevronActive, opaqueBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Idle chevron contrast < 3.0:1 for palette=${palette.key}",
                    ColorContrast.contrastRatio(tactical.chevronIdle, opaqueBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertEquals(
                    "Unengaged chevron must be opaque for palette=${palette.key}",
                    1f,
                    tactical.chevronUnengaged.alpha,
                    0f,
                )
                assertTrue(
                    "Unengaged chevron contrast < 3.0:1 for palette=${palette.key}",
                    ColorContrast.contrastRatio(tactical.chevronUnengaged, opaqueBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Divider contrast < 3.0:1 for palette=${palette.key}",
                    ColorContrast.contrastRatio(tactical.divider, opaqueBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Label contrast < 4.5:1 for palette=${palette.key}",
                    ColorContrast.contrastRatio(tactical.labelColor, opaqueBg) >= ColorContrast.WCAG_AA_TEXT,
                )
            }

            val radarColors = resolveSoundRadarContrastColors(cs, lp)
            val primaryTickRatio = ColorContrast.contrastRatio(
                radarColors.stargatePrimaryTick.copy(alpha = 1f),
                radarColors.stargatePrimaryTickHalo.copy(alpha = 1f),
            )
            val secondaryTickRatio = ColorContrast.contrastRatio(
                radarColors.stargateSecondaryTick.copy(alpha = 1f),
                radarColors.stargateSecondaryTickHalo.copy(alpha = 1f),
            )
            assertTrue(
                "SoundRadar Stargate primary tick contrast $primaryTickRatio < 3.0:1 for palette=${palette.key}",
                primaryTickRatio >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "SoundRadar Stargate secondary tick contrast $secondaryTickRatio < 3.0:1 for palette=${palette.key}",
                secondaryTickRatio >= ColorContrast.WCAG_AA_CHROME,
            )

            val haloOpaque = radarColors.stargateChevronHalo.copy(alpha = 1f)
            assertTrue(
                "SoundRadar Stargate primary chevron contrast < 3.0:1 for palette=${palette.key}",
                ColorContrast.contrastRatio(radarColors.stargatePrimaryChevron, haloOpaque) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "SoundRadar Stargate secondary chevron contrast < 3.0:1 for palette=${palette.key}",
                ColorContrast.contrastRatio(radarColors.stargateSecondaryChevron, haloOpaque) >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun stargateChevronStripAndLoginChevronsMeetWcagAaContrastAcrossAllPalettes() {
        for (palette in Palettes.ALL) {
            val colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
            val refBg = colorScheme.surfaceContainerLow.copy(alpha = 1f)

            val stripColors = resolveStargateChevronStripColors(
                colorScheme = colorScheme,
                surfaceBackground = colorScheme.surfaceContainerLow,
                highContrast = false,
            )
            val stripActiveRatio = ColorContrast.contrastRatio(stripColors.active, refBg)
            val stripEngagedRatio = ColorContrast.contrastRatio(stripColors.engaged, refBg)
            val stripIdleRatio = ColorContrast.contrastRatio(stripColors.idle, refBg)
            assertTrue(
                "Chevron strip active contrast $stripActiveRatio < 3.0 for ${palette.key}",
                stripActiveRatio >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Chevron strip engaged contrast $stripEngagedRatio < 3.0 for ${palette.key}",
                stripEngagedRatio >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Chevron strip idle contrast $stripIdleRatio < 3.0 for ${palette.key}",
                stripIdleRatio >= ColorContrast.WCAG_AA_CHROME,
            )

            val loginColors = stargateTacticalColors(
                colorScheme = colorScheme,
                surfaceBackground = colorScheme.surfaceContainerLow,
                highContrast = false,
            )
            val loginActiveRatio = ColorContrast.contrastRatio(loginColors.chevronActive, refBg)
            val loginIdleRatio = ColorContrast.contrastRatio(loginColors.chevronIdle, refBg)
            val loginLabelRatio = ColorContrast.contrastRatio(loginColors.labelColor, refBg)
            assertTrue(
                "Login active chevron contrast $loginActiveRatio < 3.0 for ${palette.key}",
                loginActiveRatio >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Login idle chevron contrast $loginIdleRatio < 3.0 for ${palette.key}",
                loginIdleRatio >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Login dialing label contrast $loginLabelRatio < 4.5 for ${palette.key}",
                loginLabelRatio >= ColorContrast.WCAG_AA_TEXT,
            )
        }
    }

    @Test
    fun polarRadarStargateTickHalosMeetWcagAaChromeContrastAcrossAllPalettes() {
        for (palette in Palettes.ALL) {
            val colorScheme = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
            val extra = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE)
            val tickColors = resolveStargateRadarTickColors(
                primary = colorScheme.primary,
                secondary = colorScheme.secondary,
                reticleHalo = extra.reticleHalo,
            )
            val primaryRatio = ColorContrast.contrastRatio(
                tickColors.primaryTick,
                tickColors.halo,
            )
            val secondaryRatio = ColorContrast.contrastRatio(
                tickColors.secondaryTick,
                tickColors.halo,
            )
            assertTrue(
                "Polar radar primary tick contrast $primaryRatio < 3.0 for ${palette.key}",
                primaryRatio >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Polar radar secondary tick contrast $secondaryRatio < 3.0 for ${palette.key}",
                secondaryRatio >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    fun themedHudSurfaceAndToolPanelRenderUnderStargateAndDefaultPacks() {
        var palette by mutableStateOf(stargatePalettes.first())
        var pack by mutableStateOf(LayoutPacks.STARGATE)
        var closeCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = pack) {
                Box(Modifier.fillMaxSize()) {
                    ThemedHudSurface(modifier = Modifier.testTag("stargate_hud_surface_test")) {
                        ThemedToolPanel(
                            title = "Tactical Console",
                            onClose = { closeCount++ },
                            closeTestTag = "stargate_panel_close",
                        ) {
                            Text("Telemetry active")
                        }
                    }
                }
            }
        }

        var expectedCloseCount = 0
        for (targetPalette in stargatePalettes) {
            for (targetPack in listOf(LayoutPacks.STARGATE, LayoutPacks.DEFAULT)) {
                composeRule.runOnIdle {
                    palette = targetPalette
                    pack = targetPack
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("stargate_hud_surface_test").assertIsDisplayed()
                val closeBtn = composeRule.onNodeWithTag("stargate_panel_close")
                    .assertIsDisplayed()
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
                val _ = closeBtn.performClick()
                composeRule.waitForIdle()
                expectedCloseCount++
                assertEquals(
                    "Close callback must fire for ${targetPalette.key}/${targetPack.key}",
                    expectedCloseCount,
                    closeCount,
                )
            }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun worldChatBarRendersStargateFramingAndPreservesTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var palette by mutableStateOf(stargatePalettes.first())
        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var rootView: View? = null
        var density: Density? = null
        var expectedTactical: StargateTacticalColors? = null

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = layout) {
                rootView = LocalView.current
                density = LocalDensity.current
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                val lp = LocalLinkpoint.current
                val glassEnabled = LocalGlassEffectsEnabled.current
                val highContrast = LocalHighContrastEnabled.current
                val surfaceConfig = resolveWorldChatBarSurfaceConfig(
                    navChrome = layout.navChrome,
                    look = look,
                    inputFocused = false,
                    glassEnabled = glassEnabled,
                    colorScheme = cs,
                    recessed = false,
                    extra = lp,
                    highContrast = highContrast,
                )
                expectedTactical = stargateTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.secondary,
                    surfaceBackground = surfaceConfig.containerColor,
                    highContrast = false,
                )
                WorldChatBar(
                    host = app.host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                )
            }
        }

        for (targetPalette in stargatePalettes) {
            composeRule.runOnIdle {
                palette = targetPalette
                layout = LayoutPacks.STARGATE
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("world_chat_bar_surface").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("world_chat_stargate_chevron_accent").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("world_chat_input").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("world_chat_history_toggle")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)

            val tactical = requireNotNull(expectedTactical)
            val bitmap = captureRootBitmap(requireNotNull(rootView))
            assertStargateTacticalFramePixels(
                bitmap = bitmap,
                nodeTag = "world_chat_bar_surface",
                density = requireNotNull(density),
                expectedBorderColor = tactical.border,
                expectedChevronColor = tactical.chevronActive,
                chamferSize = LayoutPacks.STARGATE.cornerSmall.coerceAtLeast(4.dp),
                label = "world_chat_bar_surface (${targetPalette.key})",
            )

            composeRule.runOnIdle { layout = LayoutPacks.DEFAULT }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_chat_stargate_chevron_accent").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("world_chat_input").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("world_chat_history_toggle")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun adaptiveNonWorldSplitHostRendersStargateRailAndHingeFramingWith48dpTarget() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var palette by mutableStateOf(stargatePalettes.first())
        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var splitMode by mutableStateOf(SplitCockpitMode.WIDE_HORIZONTAL)
        var sidePaneVisible by mutableStateOf(true)
        var toggleClicks = 0

        fun pumpFrames() {
            repeat(4) {
                Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }
        }

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = layout) {
                Box(modifier = Modifier.fillMaxSize()) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = NavDestination.CHAT,
                        splitMode = splitMode,
                        posture = WindowPostureState(),
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 411f,
                        containerHeightPx = 891f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = sidePaneVisible,
                        onToggleSidePaneVisible = { toggleClicks++ },
                    ) {
                        Text("Primary Pane")
                    }
                }
            }
        }

        var expectedClicks = 0
        for (targetPalette in stargatePalettes) {
            composeRule.runOnUiThread {
                palette = targetPalette
                layout = LayoutPacks.STARGATE
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL
                sidePaneVisible = true
            }
            pumpFrames()

            val _ = composeRule.onNodeWithTag("non_world_split_host").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("non_world_split_primary_pane").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("non_world_split_secondary_pane").assertIsDisplayed()
            // Expanded WIDE_HORIZONTAL folds collapse into the header and omits the 48dp side rail
            composeRule.onNodeWithTag("non_world_split_stargate_chevron_accent").assertDoesNotExist()
            val toggleNode = composeRule.onNodeWithTag("non_world_side_pane_toggle")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = toggleNode.performClick()
            pumpFrames()
            expectedClicks++
            assertEquals("Side pane toggle callback must fire for ${targetPalette.key}/stargate", expectedClicks, toggleClicks)

            // Collapsed WIDE_HORIZONTAL mounts the 48dp restore rail with Stargate chevron accent
            composeRule.runOnUiThread { sidePaneVisible = false }
            pumpFrames()
            val accentBounds = composeRule.onNodeWithTag("non_world_split_stargate_chevron_accent", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Expected non_world_split_stargate_chevron_accent visible bounds for ${targetPalette.key}, got $accentBounds",
                accentBounds.width > 0f && accentBounds.height > 0f,
            )
            val restoreNode = composeRule.onNodeWithTag("non_world_side_pane_toggle")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = restoreNode.performClick()
            pumpFrames()
            expectedClicks++
            assertEquals("Side pane restore callback must fire for ${targetPalette.key}/stargate", expectedClicks, toggleClicks)

            // Tabletop hinge spacer renders Stargate chevron accent while side pane is visible
            composeRule.runOnUiThread {
                splitMode = SplitCockpitMode.TABLETOP
                sidePaneVisible = true
            }
            pumpFrames()
            val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("non_world_split_hinge_stargate_chevron_accent").assertIsDisplayed()

            // Collapsed tabletop horizontal toggle bar renders Stargate chevron accent
            composeRule.runOnUiThread { sidePaneVisible = false }
            pumpFrames()
            val tabletopAccentBounds = composeRule.onNodeWithTag("non_world_split_stargate_chevron_accent", useUnmergedTree = true)
                .fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Expected tabletop sidePaneToggleBar chevron accent bounds for ${targetPalette.key}, got $tabletopAccentBounds",
                tabletopAccentBounds.width > 0f && tabletopAccentBounds.height > 0f,
            )
            val tabletopToggle = composeRule.onNodeWithTag("non_world_side_pane_toggle")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = tabletopToggle.performClick()
            pumpFrames()
            expectedClicks++
            assertEquals("Tabletop side pane toggle callback must fire for ${targetPalette.key}/stargate", expectedClicks, toggleClicks)

            // Non-Stargate tabletop pack omits Stargate chevron accents while keeping 48dp toggle bar intact
            composeRule.runOnUiThread {
                layout = LayoutPacks.DEFAULT
                splitMode = SplitCockpitMode.TABLETOP
                sidePaneVisible = false
            }
            pumpFrames()
            composeRule.onNodeWithTag("non_world_split_stargate_chevron_accent").assertDoesNotExist()
            composeRule.onNodeWithTag("non_world_split_hinge_stargate_chevron_accent").assertDoesNotExist()
            val defaultTabletopToggle = composeRule.onNodeWithTag("non_world_side_pane_toggle")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = defaultTabletopToggle.performClick()
            pumpFrames()
            expectedClicks++
            assertEquals("Tabletop side pane toggle callback must fire for ${targetPalette.key}/default", expectedClicks, toggleClicks)

            // Non-Stargate pack omits Stargate chevron accents while keeping split host & toggle intact
            composeRule.runOnUiThread {
                layout = LayoutPacks.DEFAULT
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL
                sidePaneVisible = true
            }
            pumpFrames()
            composeRule.onNodeWithTag("non_world_split_stargate_chevron_accent").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("non_world_split_primary_pane").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("non_world_split_secondary_pane").assertIsDisplayed()
            val defaultToggle = composeRule.onNodeWithTag("non_world_side_pane_toggle")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = defaultToggle.performClick()
            pumpFrames()
            expectedClicks++
            assertEquals("Side pane toggle callback must fire for ${targetPalette.key}/default", expectedClicks, toggleClicks)
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun adaptiveNonWorldSplitHostAlignsHingeChevronsAndClipsStargateToggleCorners() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = Palettes.byKey("stargate_atlantis")
        val stargateCs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
        val stargateLp = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE)
        val stargateLook = LookResolver.resolve(LayoutPacks.STARGATE, stargateCs, stargateLp)
        val defaultCs = buildLinkpointColorScheme(palette, LayoutPacks.DEFAULT)
        val hingeTactical = stargateTacticalColors(
            colorScheme = stargateCs,
            accentColor = stargateCs.primary,
            surfaceBackground = stargateCs.background,
            highContrast = false,
        )
        val backdropColor = Color(0xFFFF00FF)

        assertEquals(
            "STARGATE collapsed split-host toggle must clip to CutCornerShape(5.dp)",
            CutCornerShape(5.dp),
            resolveNonWorldSplitToggleShape(navChrome = NavChrome.STARGATE_COMMAND),
        )
        assertEquals(
            "Non-Stargate collapsed split-host toggle must retain RectangleShape",
            RectangleShape,
            resolveNonWorldSplitToggleShape(navChrome = LayoutPacks.DEFAULT.navChrome),
        )
        for (destination in NavDestination.entries) {
            assertEquals(
                "Hinge chevron index for $destination must match StargateChevronSector.forDestination",
                StargateChevronSector.forDestination(destination).chevronIndex,
                resolveNonWorldSplitHingeChevronIndex(destination),
            )
        }

        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var splitMode by mutableStateOf(SplitCockpitMode.TABLETOP)
        var sidePaneVisible by mutableStateOf(true)
        var destination by mutableStateOf(NavDestination.RADAR)
        var rootView: View? = null
        var density: Density? = null

        fun pumpFrames() {
            repeat(4) {
                Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }
        }

        fun captureRootBitmap(): Bitmap {
            val view = requireNotNull(rootView)
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            return bitmap
        }

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            rootView = LocalView.current
            density = LocalDensity.current
            LinkpointTheme(palette = palette, layout = layout) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(backdropColor),
                ) {
                    NonWorldSplitHost(
                        host = app.host,
                        destination = destination,
                        splitMode = splitMode,
                        posture = WindowPostureState(),
                        containerOriginInWindow = Offset.Zero,
                        containerWidthPx = 411f,
                        containerHeightPx = 891f,
                        paneMode = PersistentSidePaneMode.BOTH,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = sidePaneVisible,
                        onToggleSidePaneVisible = {},
                    ) {
                        Text("Primary Pane")
                    }
                }
            }
        }

        val mismatchedDestinations = listOf(
            NavDestination.RADAR,
            NavDestination.MAP,
            NavDestination.INVENTORY,
            NavDestination.PARCEL,
            NavDestination.MORE,
        )
        for (targetDestination in mismatchedDestinations) {
            val expectedIndex = StargateChevronSector.forDestination(targetDestination).chevronIndex
            val legacyOrdinalIndex = targetDestination.ordinal % StargateChevronSector.CHEVRON_COUNT
            assertNotEquals(
                "Test fixture $targetDestination must diverge from ordinal % 7",
                legacyOrdinalIndex,
                expectedIndex,
            )

            composeRule.runOnUiThread {
                layout = LayoutPacks.STARGATE
                splitMode = SplitCockpitMode.TABLETOP
                sidePaneVisible = true
                destination = targetDestination
            }
            pumpFrames()

            val accentBounds = composeRule.onNodeWithTag("non_world_split_hinge_stargate_chevron_accent")
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot
            val currentDensity = requireNotNull(density)
            val segments = resolveStargateChevronSegments(
                totalWidth = accentBounds.width,
                count = StargateChevronSector.CHEVRON_COUNT,
                preferredGapPx = with(currentDensity) { 4.dp.toPx() },
                isRtl = false,
            )
            assertEquals(StargateChevronSector.CHEVRON_COUNT, segments.size)

            val bitmap = captureRootBitmap()
            val sampleY = ((accentBounds.top + accentBounds.bottom) * 0.5f).roundToInt()
            val expectedSegment = segments.first { it.logicalIndex == expectedIndex }
            val legacySegment = segments.first { it.logicalIndex == legacyOrdinalIndex }
            val expectedX = (accentBounds.left + expectedSegment.left + expectedSegment.width * 0.5f).roundToInt()
            val legacyX = (accentBounds.left + legacySegment.left + legacySegment.width * 0.5f).roundToInt()

            assertEquals(
                "Tabletop hinge chevron #$expectedIndex must be active for $targetDestination",
                hingeTactical.chevronActive.toArgb(),
                bitmap.getPixel(expectedX, sampleY),
            )
            assertNotEquals(
                "Tabletop hinge must not light legacy ordinal % 7 chevron #$legacyOrdinalIndex for $targetDestination",
                hingeTactical.chevronActive.toArgb(),
                bitmap.getPixel(legacyX, sampleY),
            )
        }

        // Verify CutCornerShape(5.dp) clips collapsed toggle rail (WIDE_HORIZONTAL) and bar (TABLETOP) in STARGATE
        for (targetMode in listOf(SplitCockpitMode.WIDE_HORIZONTAL, SplitCockpitMode.TABLETOP)) {
            composeRule.runOnUiThread {
                layout = LayoutPacks.STARGATE
                splitMode = targetMode
                sidePaneVisible = false
            }
            pumpFrames()

            val toggleBounds = composeRule.onNodeWithTag("non_world_side_pane_toggle")
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot
            val currentDensity = requireNotNull(density)
            val chamferPx = with(currentDensity) { 5.dp.toPx() }
            val bitmap = captureRootBitmap()

            val cornerX = toggleBounds.left.roundToInt()
            val cornerY = toggleBounds.top.roundToInt()
            assertEquals(
                "STARGATE $targetMode collapsed toggle top-left corner must be clipped to backdrop",
                backdropColor.toArgb(),
                bitmap.getPixel(cornerX, cornerY),
            )

            val interiorX = (toggleBounds.left + chamferPx + with(currentDensity) { 4.dp.toPx() }).roundToInt()
            val interiorY = (toggleBounds.top + chamferPx + with(currentDensity) { 4.dp.toPx() }).roundToInt()
            assertEquals(
                "STARGATE $targetMode collapsed toggle interior must paint panelSurface",
                stargateLook.panelSurface.compositeOver(backdropColor).toArgb(),
                bitmap.getPixel(interiorX, interiorY),
            )

            // Non-Stargate pack keeps unclipped rectangular toggle surface
            composeRule.runOnUiThread {
                layout = LayoutPacks.DEFAULT
                splitMode = targetMode
                sidePaneVisible = false
            }
            pumpFrames()

            val defaultBounds = composeRule.onNodeWithTag("non_world_side_pane_toggle")
                .assertIsDisplayed()
                .fetchSemanticsNode()
                .boundsInRoot
            val defaultBitmap = captureRootBitmap()
            assertEquals(
                "DEFAULT $targetMode collapsed toggle top-left corner must remain unclipped rectangular surface",
                defaultCs.surfaceContainerLow.compositeOver(backdropColor).toArgb(),
                defaultBitmap.getPixel(defaultBounds.left.roundToInt(), defaultBounds.top.roundToInt()),
            )
        }
    }

    @Test
    fun soundRadarOverlayPreservesFootprintAndTouchPassthroughInStargateAndDefaultPacks() {
        var palette by mutableStateOf(stargatePalettes.first())
        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var viewportClicks = 0
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "voice:1",
                    kind = SoundRadarBlipKind.VOICE,
                    azimuthRad = (PI / 4.0).toFloat(),
                    elevationRad = (PI / 3.0).toFloat(),
                    distanceMeters = 6f,
                    intensity = 0.85f,
                    label = "SG-1",
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = layout) {
                Box(modifier = Modifier.size(400.dp, 800.dp)) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("stargate_underlying_viewport")
                            .clickable { viewportClicks++ },
                    )
                    SoundRadarOverlay(
                        blipsFlow = blipsFlow,
                        visible = true,
                        hudTopClearance = 80.dp,
                        hudBottomClearance = 120.dp,
                    )
                }
            }
        }

        var expectedClicks = 0
        for (targetPalette in stargatePalettes) {
            composeRule.runOnIdle {
                palette = targetPalette
                layout = LayoutPacks.STARGATE
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(SOUND_RADAR_OVERLAY_TEST_TAG).assertIsDisplayed()
            val stargateBounds = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertEquals(stargateBounds.width.value, stargateBounds.height.value, 0.5f)
            val _ = composeRule.onNodeWithTag("stargate_underlying_viewport").performClick()
            expectedClicks++
            assertEquals("SoundRadarOverlay must stay touch-passthrough for ${targetPalette.key}/stargate", expectedClicks, viewportClicks)

            composeRule.runOnIdle { layout = LayoutPacks.DEFAULT }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(SOUND_RADAR_OVERLAY_TEST_TAG).assertIsDisplayed()
            val defaultBounds = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertEquals(defaultBounds.width.value, defaultBounds.height.value, 0.5f)
            val _ = composeRule.onNodeWithTag("stargate_underlying_viewport").performClick()
            expectedClicks++
            assertEquals("SoundRadarOverlay must stay touch-passthrough for ${targetPalette.key}/default", expectedClicks, viewportClicks)
            assertEquals("Outer radar footprint width must match across packs for ${targetPalette.key}", defaultBounds.width, stargateBounds.width)
            assertEquals("Outer radar footprint height must match across packs for ${targetPalette.key}", defaultBounds.height, stargateBounds.height)
        }
    }

    @Test
    fun placesDrawerRendersStargateChevronAccentAndPreservesCloseTarget() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.openPlacesDrawer(PlacesTab.FAVORITES)
        var palette by mutableStateOf(stargatePalettes.first())
        var layout by mutableStateOf(LayoutPacks.STARGATE)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = layout) {
                Box(modifier = Modifier.fillMaxSize()) {
                    PlacesDrawer(
                        host = host,
                        onDismiss = host::closePlacesDrawer,
                    )
                }
            }
        }

        for (targetPalette in stargatePalettes) {
            composeRule.runOnIdle {
                palette = targetPalette
                layout = LayoutPacks.STARGATE
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("places_drawer_stargate_chevron_accent").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("places_tab_strip").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("places_drawer_close")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithContentDescription("Close Places")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)

            composeRule.runOnIdle { layout = LayoutPacks.DEFAULT }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("places_drawer_stargate_chevron_accent").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("places_tab_strip").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("places_drawer_close")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithContentDescription("Close Places")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun worldPerformanceOverlayRendersStargateAccentWithinWidthBounds() {
        var palette by mutableStateOf(stargatePalettes.first())
        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = layout) {
                WorldPerformanceMonitorOverlay(
                    stats = WorldStats(fps = 60, targetFps = 60, frameTimeMs = 16.6f),
                    vramBudgetMb = 512,
                    preloadTelemetry = PredictivePreloadTelemetry(),
                    diagnosticHudEnabled = false,
                    onDisableOverlay = { closeClicks++ },
                )
            }
        }

        var expectedClicks = 0
        for (targetPalette in stargatePalettes) {
            for (targetPack in listOf(LayoutPacks.STARGATE, LayoutPacks.DEFAULT)) {
                composeRule.runOnIdle {
                    palette = targetPalette
                    layout = targetPack
                }
                composeRule.waitForIdle()
                val overlayBounds = composeRule.onNodeWithTag("world_performance_monitor_overlay")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "Overlay width ${overlayBounds.width} must be >= $HUD_PERF_OVERLAY_MIN_WIDTH",
                    overlayBounds.width >= HUD_PERF_OVERLAY_MIN_WIDTH,
                )
                assertTrue(
                    "Overlay width ${overlayBounds.width} must be <= $HUD_PERF_OVERLAY_MAX_WIDTH",
                    overlayBounds.width <= HUD_PERF_OVERLAY_MAX_WIDTH,
                )
                if (targetPack == LayoutPacks.STARGATE) {
                    val _ = composeRule.onNodeWithTag("world_perf_overlay_stargate_chevron_accent").assertIsDisplayed()
                } else {
                    composeRule.onNodeWithTag("world_perf_overlay_stargate_chevron_accent").assertDoesNotExist()
                }
                val _ = composeRule.onNodeWithTag("world_perf_overlay_close_button")
                    .assertIsDisplayed()
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
                    .performClick()
                composeRule.waitForIdle()
                expectedClicks++
                assertEquals(
                    "Disable callback must fire for ${targetPalette.key}/${targetPack.key}",
                    expectedClicks,
                    closeClicks,
                )
            }
        }
    }

    @Test
    fun worldTouchCockpitRendersStargateHeaderFramingAndPreservesExitTarget() {
        val cameraRig = CameraRig()
        var palette by mutableStateOf(stargatePalettes.first())
        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var exitClicks = 0
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 1,
            activeDisplayName = "SGC Tactical Display",
            activeDisplayWidthPx = 1920,
            activeDisplayHeightPx = 1080,
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = layout) {
                WorldTouchCockpit(
                    presentationState = presentationState,
                    cameraRig = cameraRig,
                    bodyYawRadiansProvider = { 0f },
                    onToggleShowWornHuds = {},
                    onExitTheaterMode = { exitClicks++ },
                    chatContent = { Text("Chat") },
                    radarContent = { Text("Radar") },
                    inventoryContent = { Text("Inventory") },
                    phototoolsContent = { Text("Phototools") },
                )
            }
        }

        var expectedClicks = 0
        for (targetPalette in stargatePalettes) {
            for (targetPack in listOf(LayoutPacks.STARGATE, LayoutPacks.DEFAULT)) {
                composeRule.runOnIdle {
                    palette = targetPalette
                    layout = targetPack
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("world_touch_cockpit").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("world_touch_cockpit_display_info").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("world_touch_cockpit_content").assertIsDisplayed()
                if (targetPack == LayoutPacks.STARGATE) {
                    val _ = composeRule.onNodeWithTag("world_touch_cockpit_stargate_chevron_accent").assertIsDisplayed()
                } else {
                    composeRule.onNodeWithTag("world_touch_cockpit_stargate_chevron_accent").assertDoesNotExist()
                }
                val _ = composeRule.onNodeWithTag("world_touch_cockpit_exit_button")
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(48.dp)
                    .performClick()
                composeRule.waitForIdle()
                expectedClicks++
                assertEquals(
                    "Exit callback must fire for ${targetPalette.key}/${targetPack.key}",
                    expectedClicks,
                    exitClicks,
                )
            }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun nearbyChatToastOverlayRendersStargateFramingAndPreserves48dpTouchTarget() {
        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var toastClicks = 0
        var rootView: View? = null
        var density: Density? = null
        var expectedTactical: StargateTacticalColors? = null
        val sampleToast = NearbyChatToastItem(
            entry = ChatEntry(
                id = 42L,
                timestampMs = 10_000L,
                kind = ChatKind.LOCAL,
                fromId = null,
                fromName = "Samantha Carter",
                text = "Chevron seven locked.",
                outgoing = false,
            ),
            expiresAtMs = 18_000L,
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("stargate_atlantis"), layout = layout) {
                rootView = LocalView.current
                density = LocalDensity.current
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                val pillAlpha = resolveNearbyChatToastSurfaceAlpha(
                    pack = layout,
                    look = look,
                    ageFromNewest = 0,
                )
                expectedTactical = stargateTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = look.panelSurface.copy(alpha = pillAlpha),
                    highContrast = look.highContrast,
                )
                NearbyChatOverlayStrip(
                    toasts = listOf(sampleToast),
                    translationStates = emptyMap(),
                    privacyShieldActive = false,
                    shape = look.feedShape,
                    onTapToast = { toastClicks++ },
                )
            }
        }

        val stargateToast = composeRule.onNodeWithTag("world_chat_toast_item_42")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val bitmap = captureRootBitmap(requireNotNull(rootView))
        assertStargateTacticalFramePixels(
            bitmap = bitmap,
            nodeTag = "world_chat_toast_item_42",
            density = requireNotNull(density),
            expectedBorderColor = requireNotNull(expectedTactical).border,
            expectedChevronColor = null,
            chamferSize = LayoutPacks.STARGATE.cornerMedium.coerceAtLeast(6.dp),
            strokeWidth = 1.25.dp,
            label = "world_chat_toast_item_42",
        )
        val _ = stargateToast.performClick()
        assertEquals(1, toastClicks)

        composeRule.runOnUiThread { layout = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultToast = composeRule.onNodeWithTag("world_chat_toast_item_42")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = defaultToast.performClick()
        assertEquals(2, toastClicks)
    }

    @Test
    fun appearancePreviewCardSuppressesBorderAndRendersUnderStargateCommand() {
        val stargatePack = LayoutPacks.STARGATE
        for (palette in listOf(Palettes.ALL.first { it.light }, Palettes.ALL.first { !it.light })) {
            val cs = buildLinkpointColorScheme(palette, stargatePack)
            val look = LookResolver.resolve(stargatePack, cs, buildLinkpointExtraColors(palette, stargatePack))
            assertNull(
                "STARGATE_COMMAND LiveDesignPreviewCard must suppress duplicate previewCardBorder (${palette.key})",
                previewCardBorder(look, cs, stargatePack, glassEnabled = true),
            )
            assertNull(
                "STARGATE_COMMAND LiveDesignPreviewCard must suppress duplicate previewCardBorder with glass disabled (${palette.key})",
                previewCardBorder(look, cs, stargatePack, glassEnabled = false),
            )
        }

        val cyberpunkPack = LayoutPacks.CYBERPUNK
        val defaultPalette = Palettes.ALL.first()
        val cyberpunkCs = buildLinkpointColorScheme(defaultPalette, cyberpunkPack)
        val cyberpunkLook = LookResolver.resolve(cyberpunkPack, cyberpunkCs, buildLinkpointExtraColors(defaultPalette, cyberpunkPack))
        assertNotNull(
            "Non-Stargate chamfered preview card must retain its border",
            previewCardBorder(cyberpunkLook, cyberpunkCs, cyberpunkPack, glassEnabled = false),
        )

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setLayout(LayoutPacks.STARGATE.key)
        app.host.setPalette("stargate_atlantis")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_atlantis"),
                layout = LayoutPacks.STARGATE,
            ) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun appearanceLivePreviewCardDrawsStargateTacticalFramePixels() {
        var palette by mutableStateOf(stargatePalettes.first())
        var rootView: View? = null
        var density: Density? = null
        var expectedTactical: StargateTacticalColors? = null

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.STARGATE) {
                rootView = LocalView.current
                density = LocalDensity.current
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                val highContrast = LocalHighContrastEnabled.current
                val cardColor = previewCardContainerColor(
                    previewCardChrome = look.previewCardChrome,
                    cardSurface = look.cardSurface,
                    glassEnabled = false,
                    highContrast = highContrast,
                )
                expectedTactical = stargateTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = cardColor,
                    highContrast = false,
                )
                Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    LiveDesignPreviewCard(
                        activeLayout = LayoutPacks.STARGATE,
                        activePalette = palette,
                        crtEffectsEnabled = false,
                        glassEffectsEnabled = false,
                    )
                }
            }
        }

        for (targetPalette in stargatePalettes) {
            composeRule.runOnIdle { palette = targetPalette }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("appearance_live_preview_stargate_chevron_accent").assertIsDisplayed()
            val tactical = requireNotNull(expectedTactical)
            val bitmap = captureRootBitmap(requireNotNull(rootView))
            assertStargateTacticalFramePixels(
                bitmap = bitmap,
                nodeTag = "appearance_live_preview_card",
                density = requireNotNull(density),
                expectedBorderColor = tactical.border,
                expectedChevronColor = tactical.chevronActive,
                chamferSize = LayoutPacks.STARGATE.cornerMedium.coerceAtLeast(6.dp),
                label = "appearance_live_preview_card (${targetPalette.key})",
            )
        }
    }

    @Test
    fun appearanceLivePreviewCardShowsStargateChevronTelemetryOnlyForStargatePack() {
        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var palette by mutableStateOf(stargatePalettes.first())
        var highContrast by mutableStateOf(false)
        var fontScale by mutableFloatStateOf(1f)

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
                LocalHighContrastEnabled provides highContrast,
            ) {
                LinkpointTheme(
                    palette = palette,
                    layout = layout,
                    highContrastOverride = highContrast,
                ) {
                    Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                        LiveDesignPreviewCard(
                            activeLayout = layout,
                            activePalette = palette,
                            crtEffectsEnabled = false,
                            glassEffectsEnabled = false,
                        )
                    }
                }
            }
        }

        for (targetPalette in stargatePalettes) {
            composeRule.runOnIdle {
                layout = LayoutPacks.STARGATE
                palette = targetPalette
                highContrast = false
                fontScale = 1f
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_live_preview_stargate_chevron_accent")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(6.dp)
                .assertWidthIsAtLeast(1.dp)
        }

        // Verify Stargate chevron telemetry remains displayed in high contrast and at 2.0x font scale.
        composeRule.runOnIdle {
            layout = LayoutPacks.STARGATE
            palette = stargatePalettes.first()
            highContrast = true
            fontScale = 2.0f
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_stargate_chevron_accent")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(6.dp)

        // Non-Stargate layout packs must not render the Stargate chevron telemetry accent.
        for (nonStargatePack in listOf(LayoutPacks.DEFAULT, LayoutPacks.CYBERPUNK, LayoutPacks.WINAMP)) {
            composeRule.runOnIdle {
                layout = nonStargatePack
                palette = Palettes.ALL.first()
                highContrast = false
                fontScale = 1f
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("appearance_live_preview_stargate_chevron_accent").assertDoesNotExist()
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun moreHubSuppressesProfileAndTileBorderAndPreservesTouchTargetsUnderStargateCommand() {
        val stargatePack = LayoutPacks.STARGATE
        val palette = Palettes.byKey("stargate_sg1")
        val stargateLook = LookResolver.resolve(
            stargatePack,
            buildLinkpointColorScheme(palette, stargatePack),
            buildLinkpointExtraColors(palette, stargatePack),
        )
        for (glassEnabled in listOf(true, false)) {
            val config = resolveMoreHubChromeConfig(
                layout = stargatePack,
                look = stargateLook,
                glassEnabled = glassEnabled,
            )
            assertNull(
                "STARGATE_COMMAND MoreHub must suppress profileAndTileBorder (glass=$glassEnabled)",
                config.profileAndTileBorder,
            )
        }

        val cyberpunkPack = LayoutPacks.CYBERPUNK
        val cyberpunkLook = LookResolver.resolve(
            cyberpunkPack,
            buildLinkpointColorScheme(palette, cyberpunkPack),
            buildLinkpointExtraColors(palette, cyberpunkPack),
        )
        val cyberpunkConfig = resolveMoreHubChromeConfig(
            layout = cyberpunkPack,
            look = cyberpunkLook,
            glassEnabled = false,
        )
        assertNotNull(
            "CYBERPUNK MoreHub must preserve profileAndTileBorder",
            cyberpunkConfig.profileAndTileBorder,
        )

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var rootView: View? = null
        var density: Density? = null
        var expectedProfileTactical: StargateTacticalColors? = null
        var expectedTileTactical: StargateTacticalColors? = null

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = stargatePack) {
                rootView = LocalView.current
                density = LocalDensity.current
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                val glassEnabled = LocalGlassEffectsEnabled.current
                val hubChrome = resolveMoreHubChromeConfig(
                    layout = stargatePack,
                    look = look,
                    glassEnabled = glassEnabled,
                )
                expectedProfileTactical = stargateTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = hubChrome.profileSurfaceColor,
                    highContrast = false,
                )
                expectedTileTactical = stargateTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = hubChrome.tileSurfaceColor,
                    highContrast = false,
                )
                Box(modifier = Modifier.fillMaxSize()) {
                    MoreScreen(host = app.host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("more_item_my_profile")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("more_item_outfits")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(64.dp)

        val bitmap = captureRootBitmap(requireNotNull(rootView))
        val currentDensity = requireNotNull(density)
        val profileTactical = requireNotNull(expectedProfileTactical)
        val tileTactical = requireNotNull(expectedTileTactical)
        assertStargateTacticalFramePixels(
            bitmap = bitmap,
            nodeTag = "more_item_my_profile",
            density = currentDensity,
            expectedBorderColor = profileTactical.border,
            expectedChevronColor = profileTactical.chevronActive,
            chamferSize = stargatePack.cornerMedium.coerceAtLeast(6.dp),
            label = "more_item_my_profile",
        )
        assertStargateTacticalFramePixels(
            bitmap = bitmap,
            nodeTag = "more_item_outfits",
            density = currentDensity,
            expectedBorderColor = tileTactical.border,
            expectedChevronColor = tileTactical.chevronActive,
            chamferSize = 5.dp,
            label = "more_item_outfits",
        )

        val _ = composeRule.onNodeWithTag("more_menu_list")
            .performScrollToNode(hasTestTag("more_section_toggle_system_and_account"))
        val _ = composeRule.onNodeWithTag("more_section_toggle_system_and_account").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("more_menu_list")
            .performScrollToNode(hasTestTag("more_item_settings"))
        val _ = composeRule.onNodeWithTag("more_item_settings")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(64.dp)
    }

    @Test
    fun stargateFloaterFrameOmitsOuterBorderAndMeetsTopNotchContrastAcrossAllPalettes() {
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
            val lp = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE)
            val look = LookResolver.resolve(LayoutPacks.STARGATE, cs, lp)

            for (isActive in listOf(true, false)) {
                for (isShaded in listOf(false, true)) {
                    val chrome = look.resolveFloaterChrome(isActive = isActive, isShaded = isShaded)
                    assertTrue(
                        "STARGATE floater must enable isStargateTacticalFrame (${palette.key})",
                        chrome.isStargateTacticalFrame,
                    )
                    assertNull(
                        "STARGATE floater must omit duplicate chrome.border (${palette.key}, active=$isActive, shaded=$isShaded)",
                        resolveFloaterSurfaceBorder(chrome = chrome, isGlossChrome = false),
                    )

                    val accent = if (isActive) cs.primary else cs.outlineVariant
                    val titleBarBg = chrome.titleBarBackground.copy(alpha = 1f)
                    val bottomBg = if (isShaded) titleBarBg else chrome.windowSurface.copy(alpha = 1f)
                    val frameColors = resolveStargateTacticalFrameColors(
                        accentColor = accent,
                        containerColor = bottomBg,
                        colorScheme = cs,
                        topSurfaceColor = chrome.titleBarBackground,
                        highContrast = false,
                    )

                    val topBorderRatio = ColorContrast.contrastRatio(frameColors.topBorderColor, titleBarBg)
                    val chevronRatio = ColorContrast.contrastRatio(frameColors.chevronColor, titleBarBg)
                    val bottomBorderRatio = ColorContrast.contrastRatio(frameColors.bottomBorderColor, bottomBg)
                    assertTrue(
                        "STARGATE floater top bracket contrast $topBorderRatio < 3.0:1 (${palette.key}, active=$isActive, shaded=$isShaded)",
                        topBorderRatio >= ColorContrast.WCAG_AA_CHROME,
                    )
                    assertTrue(
                        "STARGATE floater top chevron contrast $chevronRatio < 3.0:1 (${palette.key}, active=$isActive, shaded=$isShaded)",
                        chevronRatio >= ColorContrast.WCAG_AA_CHROME,
                    )
                    assertTrue(
                        "STARGATE floater bottom bracket contrast $bottomBorderRatio < 3.0:1 (${palette.key}, active=$isActive, shaded=$isShaded)",
                        bottomBorderRatio >= ColorContrast.WCAG_AA_CHROME,
                    )
                }
            }

            // Non-Stargate packs (e.g. Cyberpunk) must retain their outer floater border.
            val cyberCs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
            val cyberLp = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK)
            val cyberChrome = LookResolver.resolve(LayoutPacks.CYBERPUNK, cyberCs, cyberLp)
                .resolveFloaterChrome(isActive = true, isShaded = false)
            assertNotNull(
                "CYBERPUNK floater must retain chrome.border (${palette.key})",
                resolveFloaterSurfaceBorder(chrome = cyberChrome, isGlossChrome = false),
            )
        }

        // Verify Stargate FloaterWindowFrame composes cleanly in active/inactive and expanded/shaded states.
        var isFocused by mutableStateOf(true)
        var isShaded by mutableStateOf(false)
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_atlantis"),
                layout = LayoutPacks.STARGATE,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    FloaterWindowFrame(
                        panelId = "telemetry",
                        title = "Telemetry",
                        rect = LpRect(20, 20, 320, 260),
                        viewport = LpViewport(411, 891),
                        stackIndex = 1,
                        isFocused = isFocused,
                        shaded = isShaded,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = { isShaded = !isShaded },
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text("Gate Diagnostics")
                    }
                }
            }
        }

        for (focused in listOf(true, false)) {
            for (shaded in listOf(false, true)) {
                composeRule.runOnIdle {
                    isFocused = focused
                    isShaded = shaded
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("desktop_floater_telemetry").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("floater_close_telemetry")
                    .assertIsDisplayed()
                    .assertWidthIsAtLeast(48.dp)
            }
        }
    }

    @Test
    fun stargatePanelsAndDialogsOmitOuterBorderWhileCyberpunkRetains125DpBorder() {
        val typography = Typography()
        assertEquals(
            "STARGATE panelShape must match 8.dp chamfer geometry",
            CutCornerShape(8.dp),
            LookResolver.panelShapeFor(LayoutPacks.STARGATE),
        )

        for (palette in Palettes.ALL) {
            val stargateCs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
            val stargateLp = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE)
            val stargateLook = LookResolver.resolve(LayoutPacks.STARGATE, stargateCs, stargateLp)
            val fallbackBorder = BorderStroke(1.25.dp, stargateCs.primary)

            for (glassEnabled in listOf(true, false)) {
                val stargatePanel = panelChromeStyle(
                    pack = LayoutPacks.STARGATE,
                    accentColor = stargateCs.primary,
                    colorScheme = stargateCs,
                    typography = typography,
                    extra = stargateLp,
                    resolvedLook = stargateLook,
                    glassEnabled = glassEnabled,
                )
                assertNull(
                    "STARGATE panelChromeStyle must omit outer border (${palette.key}, glass=$glassEnabled)",
                    stargatePanel.border,
                )
                assertNull(
                    "STARGATE resolveChromeSurfaceBorder must omit outer border (${palette.key}, glass=$glassEnabled)",
                    resolveChromeSurfaceBorder(
                        pack = LayoutPacks.STARGATE,
                        border = fallbackBorder,
                        glassEnabled = glassEnabled,
                    ),
                )
                val stargateModal = modalChromeTokens(
                    pack = LayoutPacks.STARGATE,
                    accentColor = stargateCs.primary,
                    colorScheme = stargateCs,
                    typography = typography,
                    extra = stargateLp,
                    resolvedLook = stargateLook,
                    glassEnabled = glassEnabled,
                )
                assertNull(
                    "STARGATE modalChromeTokens must omit outer border (${palette.key}, glass=$glassEnabled)",
                    stargateModal.border,
                )
            }

            val cyberCs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
            val cyberLp = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK)
            val cyberLook = LookResolver.resolve(LayoutPacks.CYBERPUNK, cyberCs, cyberLp)
            val cyberPanel = panelChromeStyle(
                pack = LayoutPacks.CYBERPUNK,
                accentColor = cyberCs.primary,
                colorScheme = cyberCs,
                typography = typography,
                extra = cyberLp,
                resolvedLook = cyberLook,
            )
            assertNotNull("CYBERPUNK panelChromeStyle must retain outer border (${palette.key})", cyberPanel.border)
            assertEquals(1.25.dp, cyberPanel.border?.width)
            assertEquals(
                "CYBERPUNK resolveChromeSurfaceBorder must preserve fallback border (${palette.key})",
                fallbackBorder,
                resolveChromeSurfaceBorder(
                    pack = LayoutPacks.CYBERPUNK,
                    border = fallbackBorder,
                ),
            )
            val cyberModal = modalChromeTokens(
                pack = LayoutPacks.CYBERPUNK,
                accentColor = cyberCs.primary,
                colorScheme = cyberCs,
                typography = typography,
                extra = cyberLp,
                resolvedLook = cyberLook,
            )
            assertNotNull("CYBERPUNK modalChromeTokens must retain outer border (${palette.key})", cyberModal.border)
            assertEquals(1.25.dp, cyberModal.border?.width)
        }
    }

    @Test
    fun touchCockpitHeaderUsesCutCorner6DpWithoutBorderInStargateAndPreservesFallbackOtherwise() {
        val fallbackBorder = BorderStroke(1.dp, Color.Cyan)
        val stargateStyle = resolveTouchCockpitHeaderFrameStyle(
            navChrome = NavChrome.STARGATE_COMMAND,
            fallbackBorder = fallbackBorder,
        )
        assertEquals(RectangleShape, stargateStyle.shape)
        assertNull("STARGATE TouchCockpitHeader must omit viewportOverlayBorder", stargateStyle.border)
        assertEquals(0.dp, stargateStyle.chamferSize)

        val defaultStyle = resolveTouchCockpitHeaderFrameStyle(
            navChrome = LayoutPacks.DEFAULT.navChrome,
            fallbackBorder = fallbackBorder,
        )
        assertEquals(RectangleShape, defaultStyle.shape)
        assertEquals(fallbackBorder, defaultStyle.border)
        assertEquals(0.dp, defaultStyle.chamferSize)
    }

    @Test
    fun worldTouchCockpitRootUsesCutCorner6DpWithoutNotchesInStargateAndRectangleOtherwise() {
        val stargateRootStyle = resolveWorldTouchCockpitRootFrameStyle(navChrome = NavChrome.STARGATE_COMMAND)
        assertEquals(CutCornerShape(6.dp), stargateRootStyle.shape)
        assertEquals(6.dp, stargateRootStyle.chamferSize)
        assertEquals(false, stargateRootStyle.showChevronNotches)

        val defaultRootStyle = resolveWorldTouchCockpitRootFrameStyle(navChrome = LayoutPacks.DEFAULT.navChrome)
        assertEquals(RectangleShape, defaultRootStyle.shape)
        assertEquals(0.dp, defaultRootStyle.chamferSize)
        assertEquals(false, defaultRootStyle.showChevronNotches)
    }

    @Test
    fun loginCardShellAppliesStargateTacticalFramingAndSuppressesDuplicateBorder() {
        assertEquals(
            "STARGATE LoginCardShell chamfer must match LookResolver.cardShapeFor (6.dp)",
            6.dp,
            resolveLoginCardShellChamferSize(LayoutPacks.STARGATE),
        )
        assertEquals(
            "LookResolver.cardShapeFor(STARGATE) must match 6.dp CutCornerShape",
            CutCornerShape(6.dp),
            LookResolver.cardShapeFor(LayoutPacks.STARGATE),
        )
        assertEquals(
            "LoginCardShell chamfer must coerce smaller cornerMedium values to 6.dp",
            6.dp,
            resolveLoginCardShellChamferSize(LayoutPacks.STARGATE.copy(cornerMedium = 2.dp)),
        )
        assertEquals(
            "LoginCardShell chamfer must preserve cornerMedium values larger than 6.dp",
            10.dp,
            resolveLoginCardShellChamferSize(LayoutPacks.STARGATE.copy(cornerMedium = 10.dp)),
        )
        for (targetPalette in stargatePalettes) {
            val stargateCs = buildLinkpointColorScheme(targetPalette, LayoutPacks.STARGATE)
            val stargateLook = LookResolver.resolve(
                LayoutPacks.STARGATE,
                stargateCs,
                buildLinkpointExtraColors(targetPalette, LayoutPacks.STARGATE),
            )
            assertNull(
                "STARGATE_COMMAND LoginCardShell must suppress look.cardBorder (${targetPalette.key})",
                resolveLoginCardShellBorder(LayoutPacks.STARGATE, stargateLook),
            )
            val cardTactical = stargateTacticalColors(
                colorScheme = stargateCs,
                accentColor = stargateCs.primary,
                surfaceBackground = stargateLook.cardSurface,
                highContrast = stargateLook.highContrast,
            )
            val opaqueCardBg = stargateLook.cardSurface.copy(alpha = 1f)
            assertTrue(
                "LoginCardShell border contrast < 3.0:1 for ${targetPalette.key}",
                ColorContrast.contrastRatio(cardTactical.border, opaqueCardBg) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "LoginCardShell active chevron contrast < 3.0:1 for ${targetPalette.key}",
                ColorContrast.contrastRatio(cardTactical.chevronActive, opaqueCardBg) >= ColorContrast.WCAG_AA_CHROME,
            )

            val cyberpunkCs = buildLinkpointColorScheme(targetPalette, LayoutPacks.CYBERPUNK)
            val cyberpunkLook = LookResolver.resolve(
                LayoutPacks.CYBERPUNK,
                cyberpunkCs,
                buildLinkpointExtraColors(targetPalette, LayoutPacks.CYBERPUNK),
            )
            assertNotNull(
                "CYBERPUNK LoginCardShell must preserve look.cardBorder (${targetPalette.key})",
                resolveLoginCardShellBorder(LayoutPacks.CYBERPUNK, cyberpunkLook),
            )
        }

        var palette by mutableStateOf(stargatePalettes.first())
        var pack by mutableStateOf(LayoutPacks.STARGATE)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = pack) {
                LoginCardShell(
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    glassEnabled = false,
                    modifier = Modifier.testTag("stargate_login_card_shell_test"),
                ) {
                    Text("Gate Address Credentials")
                }
            }
        }

        for (targetPalette in stargatePalettes) {
            for (targetPack in listOf(LayoutPacks.STARGATE, LayoutPacks.DEFAULT, LayoutPacks.CYBERPUNK)) {
                composeRule.runOnIdle {
                    palette = targetPalette
                    pack = targetPack
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("stargate_login_card_shell_test").assertIsDisplayed()
            }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun worldChatMiniFeedSuppressesBorderAndRendersUnderStargateAndDefaultPacks() {
        for (targetPalette in stargatePalettes) {
            val stargateCs = buildLinkpointColorScheme(targetPalette, LayoutPacks.STARGATE)
            val stargateLook = LookResolver.resolve(
                LayoutPacks.STARGATE,
                stargateCs,
                buildLinkpointExtraColors(targetPalette, LayoutPacks.STARGATE),
            )
            assertNull(
                "STARGATE_COMMAND resolveWorldChatBarBorder must be null when unfocused (${targetPalette.key})",
                resolveWorldChatBarBorder(LayoutPacks.STARGATE, stargateLook, inputFocused = false),
            )
            assertNull(
                "STARGATE_COMMAND resolveWorldChatBarBorder must be null when focused (${targetPalette.key})",
                resolveWorldChatBarBorder(LayoutPacks.STARGATE, stargateLook, inputFocused = true),
            )
        }

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var palette by mutableStateOf(stargatePalettes.first())
        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var rootView: View? = null
        var density: Density? = null
        var expectedTactical: StargateTacticalColors? = null

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = layout) {
                rootView = LocalView.current
                density = LocalDensity.current
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                expectedTactical = stargateTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = look.panelSurface,
                    highContrast = look.highContrast,
                )
                WorldChatBar(
                    host = app.host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_chat_history_toggle").performClick()
        composeRule.waitForIdle()

        for (targetPalette in stargatePalettes) {
            for (targetPack in listOf(LayoutPacks.STARGATE, LayoutPacks.DEFAULT)) {
                composeRule.runOnIdle {
                    palette = targetPalette
                    layout = targetPack
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("world_chat_feed").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("world_chat_open_full")
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(48.dp)
                if (targetPack == LayoutPacks.STARGATE) {
                    val bitmap = captureRootBitmap(requireNotNull(rootView))
                    assertStargateTacticalFramePixels(
                        bitmap = bitmap,
                        nodeTag = "world_chat_feed",
                        density = requireNotNull(density),
                        expectedBorderColor = requireNotNull(expectedTactical).border,
                        expectedChevronColor = null,
                        chamferSize = LayoutPacks.STARGATE.cornerMedium.coerceAtLeast(6.dp),
                        label = "world_chat_feed (${targetPalette.key})",
                    )
                }
            }
        }
    }

    @Test
    fun worldRenderStatsBadgeAndLagMeterRenderStargateFramingAndChevronAccent() {
        assertEquals(0, resolveStargateLagChevronActiveIndex(LagSeverity.NORMAL, isLive = false))
        assertEquals(0, resolveStargateLagChevronActiveIndex(LagSeverity.UNKNOWN, isLive = true))
        assertEquals(1, resolveStargateLagChevronActiveIndex(LagSeverity.CRITICAL, isLive = true))
        assertEquals(3, resolveStargateLagChevronActiveIndex(LagSeverity.WARNING, isLive = true))
        assertEquals(6, resolveStargateLagChevronActiveIndex(LagSeverity.NORMAL, isLive = true))

        val statsFlow = MutableStateFlow(WorldStats(fps = 60, targetFps = 60, drawn = 120, objectsInRegion = 240, vramUsedMb = 128))
        val preloadFlow = MutableStateFlow(PredictivePreloadTelemetry())
        val simTelemetry = SimTelemetry(
            simFps = 45f,
            timeDilation = 1f,
            updatedAtMs = 10_000L,
        )

        var palette by mutableStateOf(stargatePalettes.first())
        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var overlayScale by mutableFloatStateOf(1f)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = layout) {
                Box(modifier = Modifier.fillMaxSize()) {
                    WorldStatsAndPerformanceOverlay(
                        perfMonitorEnabled = false,
                        showRenderStats = true,
                        latestWorldStatsFlow = statsFlow,
                        preloadTelemetryFlow = preloadFlow,
                        vramBudgetMb = 512,
                        developerMode = false,
                        onDisablePerfMonitor = {},
                        perfOverlayScale = overlayScale,
                    )
                    WorldLagMeterOverlay(
                        worldStats = statsFlow.value,
                        simTelemetry = simTelemetry,
                        regionName = "Cheyenne Mountain",
                        vramBudgetMb = 512,
                        onDisableOverlay = {},
                        nowMsOverride = 11_000L,
                        circuitPingRttMs = 42L,
                        circuitPacketLossRatio = 0f,
                        scale = overlayScale,
                    )
                }
            }
        }

        for (targetPalette in stargatePalettes) {
            for (targetPack in listOf(LayoutPacks.STARGATE, LayoutPacks.DEFAULT, LayoutPacks.PIP_BOY)) {
                composeRule.runOnIdle {
                    palette = targetPalette
                    layout = targetPack
                    overlayScale = 1.25f
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("world_render_stats_overlay").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("world_lag_meter_overlay").assertIsDisplayed()
                if (targetPack == LayoutPacks.STARGATE) {
                    val _ = composeRule.onNodeWithTag("world_lag_meter_stargate_chevron_accent").assertIsDisplayed()
                    composeRule.onNodeWithTag("world_lag_meter_pipboy_health_gauge").assertDoesNotExist()
                } else if (targetPack == LayoutPacks.PIP_BOY) {
                    composeRule.onNodeWithTag("world_lag_meter_stargate_chevron_accent").assertDoesNotExist()
                    val _ = composeRule.onNodeWithTag("world_lag_meter_pipboy_health_gauge").assertIsDisplayed()
                } else {
                    composeRule.onNodeWithTag("world_lag_meter_stargate_chevron_accent").assertDoesNotExist()
                    composeRule.onNodeWithTag("world_lag_meter_pipboy_health_gauge").assertDoesNotExist()
                }
            }
        }
    }

    @Test
    fun stargateDockedBottomAndTrailingSideSheetsRespectCornerGeometryInLtrAndRtl() {
        val density = Density(1f)
        val topRadii = resolveSheetShaderCornerRadii(
            pack = LayoutPacks.STARGATE,
            shape = sheetTopShapeFor(LayoutPacks.STARGATE),
        )
        val topChamfersLtr = resolveStargateCornerChamfers(
            chamferSize = 8.dp,
            cornerRadii = topRadii,
            layoutDirection = LayoutDirection.Ltr,
            widthPx = 300f,
            heightPx = 200f,
            density = density,
        )
        assertEquals(8f, topChamfersLtr.topLeftPx, 0.001f)
        assertEquals(8f, topChamfersLtr.topRightPx, 0.001f)
        assertEquals(0f, topChamfersLtr.bottomLeftPx, 0.001f)
        assertEquals(0f, topChamfersLtr.bottomRightPx, 0.001f)

        val sideRadii = resolveSheetShaderCornerRadii(
            pack = LayoutPacks.STARGATE,
            shape = sheetLeadingEdgeShapeFor(LayoutPacks.STARGATE),
        )
        val sideChamfersLtr = resolveStargateCornerChamfers(
            chamferSize = 8.dp,
            cornerRadii = sideRadii,
            layoutDirection = LayoutDirection.Ltr,
            widthPx = 300f,
            heightPx = 200f,
            density = density,
        )
        assertEquals(8f, sideChamfersLtr.topLeftPx, 0.001f)
        assertEquals(0f, sideChamfersLtr.topRightPx, 0.001f)
        assertEquals(8f, sideChamfersLtr.bottomLeftPx, 0.001f)
        assertEquals(0f, sideChamfersLtr.bottomRightPx, 0.001f)

        val sideChamfersRtl = resolveStargateCornerChamfers(
            chamferSize = 8.dp,
            cornerRadii = sideRadii,
            layoutDirection = LayoutDirection.Rtl,
            widthPx = 300f,
            heightPx = 200f,
            density = density,
        )
        assertEquals(0f, sideChamfersRtl.topLeftPx, 0.001f)
        assertEquals(8f, sideChamfersRtl.topRightPx, 0.001f)
        assertEquals(0f, sideChamfersRtl.bottomLeftPx, 0.001f)
        assertEquals(8f, sideChamfersRtl.bottomRightPx, 0.001f)

        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var useLeadingEdgeShape by mutableStateOf(false)
        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = Palettes.byKey("stargate_atlantis"),
                    layout = LayoutPacks.STARGATE,
                ) {
                    val pack = LocalLinkpointLayout.current
                    ThemedDockedSheetSurface(
                        modifier = Modifier.testTag("stargate_docked_sheet_test"),
                        shape = if (useLeadingEdgeShape) sheetLeadingEdgeShapeFor(pack) else sheetTopShapeFor(pack),
                    ) {
                        Text("Stargate Docked Sheet Content")
                    }
                }
            }
        }

        for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            for (leadingEdge in listOf(false, true)) {
                composeRule.runOnIdle {
                    layoutDirection = direction
                    useLeadingEdgeShape = leadingEdge
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("stargate_docked_sheet_test").assertIsDisplayed()
            }
        }
    }

    @Test
    fun stargateHudSurfaceWithBorderOverrideSuppressesDuplicateBorderAndRendersCleanly() {
        for (targetPalette in stargatePalettes) {
            val cs = buildLinkpointColorScheme(targetPalette, LayoutPacks.STARGATE)
            val overrideBorder = BorderStroke(1.5.dp, cs.tertiary)
            val policy = resolveHudSurfaceBorderPolicy(
                pack = LayoutPacks.STARGATE,
                styleBorder = BorderStroke(1.25.dp, cs.primary),
                fallbackBorder = BorderStroke(1.dp, cs.outlineVariant),
                borderOverride = overrideBorder,
            )
            assertNull(
                "STARGATE_COMMAND ThemedHudSurface with borderOverride must suppress surfaceBorder (${targetPalette.key})",
                policy.surfaceBorder,
            )
        }

        var pack by mutableStateOf(LayoutPacks.STARGATE)
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_sg1"),
                layout = pack,
            ) {
                ThemedHudSurface(
                    modifier = Modifier.testTag("stargate_hud_override_surface_test"),
                    borderOverride = BorderStroke(1.5.dp, Color.Cyan),
                ) {
                    Text("Autopilot / MCP Approval")
                }
            }
        }

        for (targetPack in listOf(LayoutPacks.STARGATE, LayoutPacks.CYBERPUNK, LayoutPacks.DEFAULT)) {
            composeRule.runOnIdle { pack = targetPack }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("stargate_hud_override_surface_test").assertIsDisplayed()
        }
    }

    @Test
    fun stargateSharedChromeFramingHelperSuppressesOuterBorderAndMeetsWcagAaAcrossAllPalettes() {
        val sampleBorder = BorderStroke(1.dp, Color.White)
        assertTrue("Expected light palettes in Palettes.ALL", Palettes.ALL.any { it.light })

        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
            val lp = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE)
            val look = LookResolver.resolve(LayoutPacks.STARGATE, cs, lp)

            val containers = listOf(
                "parcelAudioBar(surfaceContainerLow)" to cs.surfaceContainerLow,
                "chatComposer(surfaceContainerLow)" to cs.surfaceContainerLow,
                "snackbar(inverseSurface)" to cs.inverseSurface,
            )
            for ((label, bg) in containers) {
                val opaqueBg = bg.copy(alpha = 1f)
                val showNotches = label != "snackbar(inverseSurface)"
                val chamferSize = if (showNotches) LayoutPacks.STARGATE.cornerSmall else 8.dp
                val spec = resolveChromeSurfaceFramingSpec(
                    pack = LayoutPacks.STARGATE,
                    colorScheme = cs,
                    containerColor = bg,
                    border = sampleBorder,
                    chamferSize = chamferSize,
                    showChevronNotches = showNotches,
                    highContrast = false,
                )
                assertEquals(
                    "Expected STARGATE_TACTICAL_FRAME for ${palette.key}/$label",
                    SurfaceCornerFrame.STARGATE_TACTICAL_FRAME,
                    spec.surfaceCornerFrame,
                )
                assertNull(
                    "Expected suppressed outer Surface border under STARGATE for ${palette.key}/$label",
                    spec.surfaceBorder,
                )
                assertEquals(chamferSize, spec.chamferSize)
                assertEquals(showNotches, spec.showChevronNotches)
                val tactical = requireNotNull(spec.stargateTacticalColors) {
                    "Expected non-null stargateTacticalColors under STARGATE for ${palette.key}/$label"
                }
                assertTrue(
                    "Border contrast < 3.0:1 for ${palette.key}/$label",
                    ColorContrast.contrastRatio(tactical.border, opaqueBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Chevron contrast < 3.0:1 for ${palette.key}/$label",
                    ColorContrast.contrastRatio(tactical.chevronActive, opaqueBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Divider contrast < 3.0:1 for ${palette.key}/$label",
                    ColorContrast.contrastRatio(tactical.divider, opaqueBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                val framedModifier = Modifier.chromeSurfaceFrame(
                    pack = LayoutPacks.STARGATE,
                    colorScheme = cs,
                    containerColor = bg,
                    chamferSize = chamferSize,
                    showChevronNotches = showNotches,
                )
                assertNotEquals(
                    "Expected chromeSurfaceFrame to attach draw modifier for ${palette.key}/$label",
                    Modifier,
                    framedModifier,
                )
            }

            val snackbarStyle = resolveLinkpointSnackbarStyle(look, cs, LayoutPacks.STARGATE)
            assertNull(
                "STARGATE LinkpointSnackbarStyle must suppress outer Surface border (${palette.key})",
                snackbarStyle.border,
            )
        }

        val testPalette = Palettes.byKey("stargate_atlantis")
        for (nonStargatePack in listOf(LayoutPacks.DEFAULT, LayoutPacks.PIP_BOY, LayoutPacks.ORBITAL, LayoutPacks.METRO)) {
            val cs = buildLinkpointColorScheme(testPalette, nonStargatePack)
            val lp = buildLinkpointExtraColors(testPalette, nonStargatePack)
            val look = LookResolver.resolve(nonStargatePack, cs, lp)
            val spec = resolveChromeSurfaceFramingSpec(
                pack = nonStargatePack,
                colorScheme = cs,
                containerColor = cs.inverseSurface,
                border = sampleBorder,
                highContrast = false,
            )
            assertNotEquals(
                "Expected non-STARGATE_TACTICAL_FRAME for ${nonStargatePack.key}",
                SurfaceCornerFrame.STARGATE_TACTICAL_FRAME,
                spec.surfaceCornerFrame,
            )
            assertNull("Expected null stargateTacticalColors for ${nonStargatePack.key}", spec.stargateTacticalColors)
            assertEquals(
                "Expected outer border preserved for ${nonStargatePack.key}",
                sampleBorder,
                spec.surfaceBorder,
            )
            val baseModifier = Modifier
            val resultModifier = baseModifier.chromeSurfaceFrame(
                pack = nonStargatePack,
                colorScheme = cs,
                containerColor = cs.surfaceContainerLow,
            )
            if (nonStargatePack == LayoutPacks.PIP_BOY) {
                assertNotEquals(
                    "Expected chromeSurfaceFrame to attach Pip-Boy CRT brackets by default for ${nonStargatePack.key}",
                    baseModifier,
                    resultModifier,
                )
                assertSame(
                    "Expected chromeSurfaceFrame to be a no-op for ${nonStargatePack.key} when includePipBoyBrackets=false",
                    baseModifier,
                    baseModifier.chromeSurfaceFrame(
                        pack = nonStargatePack,
                        colorScheme = cs,
                        containerColor = cs.surfaceContainerLow,
                        includePipBoyBrackets = false,
                    ),
                )
            } else {
                assertSame(
                    "Expected chromeSurfaceFrame to be a no-op for ${nonStargatePack.key}",
                    baseModifier,
                    resultModifier,
                )
            }
            if (nonStargatePack == LayoutPacks.METRO || nonStargatePack == LayoutPacks.ORBITAL) {
                val snackbarStyle = resolveLinkpointSnackbarStyle(look, cs, nonStargatePack)
                assertNotNull(
                    "Expected ${nonStargatePack.key} snackbar to preserve non-null border",
                    snackbarStyle.border,
                )
            }
        }
    }

    @Test
    fun parcelAudioBarChatComposerAndSnackbarRenderStargateFramingAndPreserveNonStargatePacks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val lightPalette = Palettes.ALL.first { it.light }
        val targetPalettes = stargatePalettes + lightPalette
        var palette by mutableStateOf(targetPalettes.first())
        var layout by mutableStateOf(LayoutPacks.STARGATE)
        val snackbarHostState = SnackbarHostState()
        val audioState = ParcelAudioState(
            activeMusicUrl = "https://radio.example.com/stargate",
            music = StreamStatus.PLAYING,
            musicMeta = StreamMeta(nowPlaying = "Pegasus Drift", station = "Atlantis FM"),
        )
        val audioSettings = AudioSettings(musicOn = true, musicVolume = 0.7f)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = layout) {
                LaunchedEffect(Unit) {
                    val _ = snackbarHostState.showSnackbar(
                        message = "Chevron 7 locked",
                        actionLabel = "Undo",
                        withDismissAction = true,
                        duration = SnackbarDuration.Indefinite,
                    )
                }
                Box(modifier = Modifier.fillMaxSize()) {
                    ParcelAudioBarContent(
                        audioState = audioState,
                        audioSettings = audioSettings,
                        compact = false,
                        onPrimaryAction = {},
                        onToggleMusicMute = {},
                        onVolumeChange = {},
                    )
                    Composer(
                        host = app.host,
                        text = "",
                        onText = {},
                        hint = "Send message",
                        onSend = {},
                    )
                    LinkpointSnackbarHost(hostState = snackbarHostState)
                }
            }
        }

        for (targetPalette in targetPalettes) {
            for (targetPack in listOf(LayoutPacks.STARGATE, LayoutPacks.DEFAULT, LayoutPacks.PIP_BOY)) {
                composeRule.runOnIdle {
                    palette = targetPalette
                    layout = targetPack
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("chat_composer_bar").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("linkpoint_snackbar_surface").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("undo_snackbar_action")
                    .assertIsDisplayed()
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
                val _ = composeRule.onNodeWithTag("undo_snackbar_dismiss")
                    .assertIsDisplayed()
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
            }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun stargateParcelAudioBarAndChatComposerClipOuterCornerFillOutsideDiagonalBrackets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = Palettes.byKey("stargate_atlantis")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
        val containerArgb = cs.surfaceContainerLow.toArgb()
        val backdropColor = Color(0xFFFF00FF)
        val backdropArgb = backdropColor.toArgb()
        assertNotEquals(
            "Test backdrop color must differ from Stargate bar container color",
            containerArgb,
            backdropArgb,
        )

        val audioState = ParcelAudioState(
            activeMusicUrl = "https://radio.example.com/stargate",
            music = StreamStatus.PLAYING,
            musicMeta = StreamMeta(nowPlaying = "Pegasus Drift", station = "Atlantis FM"),
        )
        val audioSettings = AudioSettings(musicOn = true, musicVolume = 0.7f)
        var rootView: View? = null

        composeRule.setContent {
            rootView = LocalView.current
            LinkpointTheme(palette = palette, layout = LayoutPacks.STARGATE) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(backdropColor)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    ParcelAudioBarContent(
                        audioState = audioState,
                        audioSettings = audioSettings,
                        compact = false,
                        onPrimaryAction = {},
                        onToggleMusicMute = {},
                        onVolumeChange = {},
                    )
                    Composer(
                        host = app.host,
                        text = "",
                        onText = {},
                        hint = "Send message",
                        onSend = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(rootView)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        fun assertOuterCornersClipped(tag: String) {
            val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            val left = bounds.left.roundToInt().coerceIn(0, bitmap.width - 1)
            val top = bounds.top.roundToInt().coerceIn(0, bitmap.height - 1)
            val right = (bounds.right.roundToInt() - 1).coerceIn(0, bitmap.width - 1)
            val bottom = (bounds.bottom.roundToInt() - 1).coerceIn(0, bitmap.height - 1)
            val corners = listOf(
                "top-left" to (left to top),
                "top-right" to (right to top),
                "bottom-left" to (left to bottom),
                "bottom-right" to (right to bottom),
            )
            for ((cornerName, coords) in corners) {
                val pixel = bitmap.getPixel(coords.first, coords.second)
                assertNotEquals(
                    "$tag $cornerName outer corner must not paint unclipped bar container color",
                    containerArgb,
                    pixel,
                )
                assertEquals(
                    "$tag $cornerName outer corner outside diagonal bracket must reveal backdrop",
                    backdropArgb,
                    pixel,
                )
            }
        }

        assertOuterCornersClipped("parcel_audio_bar")
        assertOuterCornersClipped("chat_composer_bar")
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun stargateDockedSheetSuppressesChevronNotchesWhenDragHandleActiveAndDrawsThemWhenAbsent() {
        val palette = Palettes.byKey("stargate_atlantis")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
        val expectedChevronArgb = stargateTacticalColors(
            colorScheme = cs,
            accentColor = cs.primary,
            surfaceBackground = cs.surfaceContainerLow,
            highContrast = false,
        ).chevronActive.toArgb()

        var showDragHandle by mutableStateOf(true)
        var useCustomDragHandle by mutableStateOf(false)
        var rootView: View? = null
        var density: Density? = null

        composeRule.setContent {
            rootView = LocalView.current
            density = LocalDensity.current
            LinkpointTheme(palette = palette, layout = LayoutPacks.STARGATE) {
                ThemedDockedSheetSurface(
                    modifier = Modifier.testTag("stargate_sheet_notch_test"),
                    showDragHandle = showDragHandle,
                    applyNavigationBarsPadding = false,
                    applyImePadding = false,
                    dragHandle = if (useCustomDragHandle) {
                        { _, _ ->
                            Box(
                                modifier = Modifier
                                    .padding(top = 12.dp)
                                    .size(width = 32.dp, height = 4.dp),
                            )
                        }
                    } else {
                        null
                    },
                ) {
                    Box(modifier = Modifier.size(width = 240.dp, height = 80.dp))
                }
            }
        }

        fun sampleTopCenterNotchPixel(): Int {
            composeRule.waitForIdle()
            val view = requireNotNull(rootView)
            val currentDensity = requireNotNull(density)
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            val bounds = composeRule.onNodeWithTag("stargate_sheet_notch_test").fetchSemanticsNode().boundsInRoot
            val midX = ((bounds.left + bounds.right) * 0.5f).roundToInt().coerceIn(0, bitmap.width - 1)
            val swPx = with(currentDensity) { 1.5.dp.toPx() }.coerceAtLeast(1f)
            val notchCenterOffsetPx = swPx + with(currentDensity) { 1.25.dp.toPx() }
            val sampleY = (bounds.top + notchCenterOffsetPx).roundToInt().coerceIn(0, bitmap.height - 1)
            return bitmap.getPixel(midX, sampleY)
        }

        // Default showDragHandle = true must suppress top-center chevron notches.
        assertNotEquals(
            "ThemedDockedSheetSurface with showDragHandle=true must suppress Stargate chevron notches",
            expectedChevronArgb,
            sampleTopCenterNotchPixel(),
        )

        // Custom dragHandle != null with showDragHandle = false must also suppress chevron notches.
        composeRule.runOnIdle {
            showDragHandle = false
            useCustomDragHandle = true
        }
        assertNotEquals(
            "ThemedDockedSheetSurface with custom dragHandle must suppress Stargate chevron notches",
            expectedChevronArgb,
            sampleTopCenterNotchPixel(),
        )

        // Handleless sheet (showDragHandle = false && dragHandle == null) must draw inset chevron notches.
        composeRule.runOnIdle {
            showDragHandle = false
            useCustomDragHandle = false
        }
        assertEquals(
            "ThemedDockedSheetSurface without drag handle must draw Stargate chevron notches",
            expectedChevronArgb,
            sampleTopCenterNotchPixel(),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun stargateChevronDragHandleRendersThreeSymmetricChevronsAndRespectsPackSwitchingAndHighContrast() {
        val palette = Palettes.byKey("stargate")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
        val extra = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE)
        val typography = Typography()

        assertEquals(SheetDragHandleStyle.STARGATE_CHEVRON_HANDLE, sheetDragHandleStyleFor(LayoutPacks.STARGATE))
        assertEquals(SheetDragHandleStyle.CHAMFERED_BAR, sheetDragHandleStyleFor(LayoutPacks.CYBERPUNK))
        assertNull(
            sheetDragHandleShapeFor(
                SheetDragHandleStyle.STARGATE_CHEVRON_HANDLE,
                LookResolver.resolve(LayoutPacks.STARGATE, cs, extra),
            ),
        )

        var activePack by mutableStateOf(LayoutPacks.STARGATE)
        var showDragHandle by mutableStateOf(true)
        var highContrast by mutableStateOf(false)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var rootView: View? = null
        var density: Density? = null
        var activeColorScheme = cs

        composeRule.setContent {
            rootView = LocalView.current
            density = LocalDensity.current
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = palette,
                    layout = activePack,
                    highContrastOverride = highContrast,
                ) {
                    activeColorScheme = MaterialTheme.colorScheme
                    ThemedDockedSheetSurface(
                        modifier = Modifier.testTag("stargate_chevron_handle_sheet"),
                        showDragHandle = showDragHandle,
                        applyNavigationBarsPadding = false,
                        applyImePadding = false,
                    ) {
                        Box(modifier = Modifier.size(width = 240.dp, height = 80.dp))
                    }
                }
            }
        }

        fun expectedTactical(hc: Boolean): StargateTacticalColors {
            val activeCs = activeColorScheme
            val look = LookResolver.resolve(LayoutPacks.STARGATE, activeCs, extra, highContrast = hc)
            val tokens = modalChromeTokens(
                pack = LayoutPacks.STARGATE,
                accentColor = activeCs.primary,
                colorScheme = activeCs,
                typography = typography,
                extra = extra,
                resolvedLook = look,
            )
            return stargateTacticalColors(
                colorScheme = activeCs,
                accentColor = tokens.dragHandleColor,
                surfaceBackground = tokens.opaqueSurfaceRef,
                highContrast = hc,
            )
        }

        fun assertThreeSymmetricChevronPixels(hc: Boolean, label: String) {
            composeRule.waitForIdle()
            val handleNode = composeRule.onNodeWithTag(THEMED_SHEET_STARGATE_DRAG_HANDLE_TAG)
            val _ = handleNode.assertIsDisplayed()
            val handleBounds = handleNode.getUnclippedBoundsInRoot()
            assertTrue(
                "$label drag handle height (${handleBounds.height}) must stay <= 8.dp",
                handleBounds.height <= 8.dp,
            )

            val view = requireNotNull(rootView)
            val currentDensity = requireNotNull(density)
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))

            val rawBounds = handleNode.fetchSemanticsNode().boundsInRoot
            val cx = (rawBounds.left + rawBounds.right) * 0.5f
            val cy = ((rawBounds.top + rawBounds.bottom) * 0.5f).roundToInt().coerceIn(0, bitmap.height - 1)
            val flankCenterOffsetPx = with(currentDensity) { (9.dp + 4.dp + 6.dp).toPx() }
            val leftX = (cx - flankCenterOffsetPx).roundToInt().coerceIn(0, bitmap.width - 1)
            val midX = cx.roundToInt().coerceIn(0, bitmap.width - 1)
            val rightX = (cx + flankCenterOffsetPx).roundToInt().coerceIn(0, bitmap.width - 1)

            val tactical = expectedTactical(hc)
            assertEquals(
                "$label center chevron pixel must use chevronActive",
                tactical.chevronActive.toArgb(),
                bitmap.getPixel(midX, cy),
            )
            assertEquals(
                "$label left flanking chevron pixel must use chevronIdle",
                tactical.chevronIdle.toArgb(),
                bitmap.getPixel(leftX, cy),
            )
            assertEquals(
                "$label right flanking chevron pixel must use chevronIdle",
                tactical.chevronIdle.toArgb(),
                bitmap.getPixel(rightX, cy),
            )
        }

        // Standard Stargate Command LTR
        assertThreeSymmetricChevronPixels(hc = false, label = "Stargate LTR")

        // Stargate Command RTL must be pixel-identical and symmetric
        composeRule.runOnIdle { layoutDirection = LayoutDirection.Rtl }
        assertThreeSymmetricChevronPixels(hc = false, label = "Stargate RTL")

        // High-contrast Stargate Command must use elevated contrast tactical colors
        composeRule.runOnIdle {
            layoutDirection = LayoutDirection.Ltr
            highContrast = true
        }
        assertThreeSymmetricChevronPixels(hc = true, label = "Stargate High-Contrast")

        // Cyberpunk retains CHAMFERED_BAR and must not render Stargate chevron handle
        composeRule.runOnIdle {
            highContrast = false
            activePack = LayoutPacks.CYBERPUNK
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(THEMED_SHEET_STARGATE_DRAG_HANDLE_TAG).assertDoesNotExist()

        // Handleless Stargate docked sheet must not render chevron drag handle
        composeRule.runOnIdle {
            activePack = LayoutPacks.STARGATE
            showDragHandle = false
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(THEMED_SHEET_STARGATE_DRAG_HANDLE_TAG).assertDoesNotExist()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun stargateTacticalFrameInsetsTopChevronNotchesToStrokeWidthAndSkipsUndersizedSurfaces() {
        val bg = Color(0xFF0E1722)
        val border = Color(0xFF38BDF8)
        val chevron = Color(0xFFF59E0B)
        var rootView: View? = null
        var density: Density? = null

        composeRule.setContent {
            rootView = LocalView.current
            density = LocalDensity.current
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .size(width = 160.dp, height = 64.dp)
                        .background(bg)
                        .stargateTacticalFrame(
                            borderColor = border,
                            chevronColor = chevron,
                            strokeWidth = 2.dp,
                            showChevronNotches = true,
                        )
                        .testTag("stargate_inset_notch_card"),
                )
                Box(
                    modifier = Modifier
                        .padding(top = 80.dp)
                        .size(width = 48.dp, height = 16.dp)
                        .background(bg)
                        .stargateTacticalFrame(
                            borderColor = border,
                            chevronColor = chevron,
                            strokeWidth = 2.dp,
                            showChevronNotches = true,
                        )
                        .testTag("stargate_undersized_card"),
                )
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(rootView)
        val currentDensity = requireNotNull(density)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        val cardBounds = composeRule.onNodeWithTag("stargate_inset_notch_card").fetchSemanticsNode().boundsInRoot
        val cardMidX = ((cardBounds.left + cardBounds.right) * 0.5f).roundToInt()
        val swPx = with(currentDensity) { 2.dp.toPx() }.coerceAtLeast(1f)
        val notchCenterY = (cardBounds.top + swPx + with(currentDensity) { 1.25.dp.toPx() }).roundToInt()
        val topEdgeY = cardBounds.top.roundToInt()

        assertEquals(
            "Top edge (y = 0) above strokeWidth must remain background rather than clipped chevron notch",
            bg.toArgb(),
            bitmap.getPixel(cardMidX, topEdgeY),
        )
        assertEquals(
            "Chevron notch must draw cleanly starting at y = strokeWidth",
            chevron.toArgb(),
            bitmap.getPixel(cardMidX, notchCenterY),
        )

        val smallBounds = composeRule.onNodeWithTag("stargate_undersized_card").fetchSemanticsNode().boundsInRoot
        val smallMidX = ((smallBounds.left + smallBounds.right) * 0.5f).roundToInt()
        val smallNotchY = (smallBounds.top + swPx + with(currentDensity) { 1.25.dp.toPx() }).roundToInt()
        assertEquals(
            "Undersized surface (< 64dp wide or < 20dp tall) must skip chevron notches",
            bg.toArgb(),
            bitmap.getPixel(smallMidX, smallNotchY),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun chromeSurfaceFramePreservesTopSurfaceColorContrastWithCustomCornerRadii() {
        val palette = Palettes.byKey("stargate_atlantis")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
        val darkContainer = Color(0xFF0A1018)
        val brightTopSurface = Color(0xFFF4F7FB)
        val accentColor = Color(0xFF60A5FA)

        val expectedDualZone = resolveStargateTacticalFrameColors(
            accentColor = accentColor,
            containerColor = darkContainer,
            colorScheme = cs,
            topSurfaceColor = brightTopSurface,
            highContrast = false,
        )
        val bottomOnly = stargateTacticalColors(
            colorScheme = cs,
            accentColor = accentColor,
            surfaceBackground = darkContainer,
            highContrast = false,
        )
        assertNotEquals(
            "Test fixture requires topSurfaceColor to resolve a distinct chevron color from darkContainer",
            bottomOnly.chevronActive,
            expectedDualZone.chevronColor,
        )

        var rootView: View? = null
        var density: Density? = null

        composeRule.setContent {
            rootView = LocalView.current
            density = LocalDensity.current
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .size(width = 160.dp, height = 64.dp)
                        .background(brightTopSurface)
                        .chromeSurfaceFrame(
                            pack = LayoutPacks.STARGATE,
                            colorScheme = cs,
                            containerColor = darkContainer,
                            accentColor = accentColor,
                            topSurfaceColor = brightTopSurface,
                            cornerRadii = SurfaceCornerRadii.topBottom(top = 8.dp, bottom = 0.dp),
                        )
                        .testTag("stargate_custom_radii_top_contrast"),
                )
                Box(
                    modifier = Modifier
                        .padding(top = 80.dp)
                        .size(width = 160.dp, height = 64.dp)
                        .background(brightTopSurface)
                        .chromeSurfaceFrame(
                            pack = LayoutPacks.STARGATE,
                            colorScheme = cs,
                            containerColor = darkContainer,
                            accentColor = accentColor,
                            topSurfaceColor = brightTopSurface,
                            bottomCornerRadius = 0.dp,
                        )
                        .testTag("stargate_bottom_radius_top_contrast"),
                )
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(rootView)
        val currentDensity = requireNotNull(density)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val swPx = with(currentDensity) { 1.5.dp.toPx() }.coerceAtLeast(1f)
        val notchCenterOffsetPx = swPx + with(currentDensity) { 1.25.dp.toPx() }

        for (tag in listOf("stargate_custom_radii_top_contrast", "stargate_bottom_radius_top_contrast")) {
            val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            val midX = ((bounds.left + bounds.right) * 0.5f).roundToInt()
            val sampleY = (bounds.top + notchCenterOffsetPx).roundToInt()
            assertEquals(
                "chromeSurfaceFrame ($tag) must use topSurfaceColor-resolved chevron color",
                expectedDualZone.chevronColor.toArgb(),
                bitmap.getPixel(midX, sampleY),
            )
            assertTrue(
                "Resolved chevron color must satisfy WCAG AA (>= 3.0:1) against brightTopSurface",
                ColorContrast.contrastRatio(expectedDualZone.chevronColor, brightTopSurface) >= ColorContrast.WCAG_AA_CHROME,
            )
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun themedChromeSurfaceDecorationForwardsFrameContainerAndTopSurfaceColors() {
        val palette = Palettes.byKey("stargate_atlantis")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
        val darkContainer = Color(0xFF0A1018)
        val brightTopSurface = Color(0xFFF4F7FB)
        val accentColor = Color(0xFF60A5FA)

        val expectedDualZone = resolveStargateTacticalFrameColors(
            accentColor = accentColor,
            containerColor = darkContainer,
            colorScheme = cs,
            topSurfaceColor = brightTopSurface,
            highContrast = false,
        )
        val bottomOnly = stargateTacticalColors(
            colorScheme = cs,
            accentColor = accentColor,
            surfaceBackground = darkContainer,
            highContrast = false,
        )
        assertNotEquals(
            "Test fixture requires topSurfaceColor to resolve a distinct top border color from darkContainer",
            bottomOnly.border,
            expectedDualZone.topBorderColor,
        )
        assertNotEquals(
            "Test fixture requires topSurfaceColor to resolve a distinct chevron color from darkContainer",
            bottomOnly.chevronActive,
            expectedDualZone.chevronColor,
        )

        var rootView: View? = null
        var density: Density? = null

        composeRule.setContent {
            rootView = LocalView.current
            density = LocalDensity.current
            Box(modifier = Modifier.fillMaxSize()) {
                Box(
                    modifier = Modifier
                        .size(width = 180.dp, height = 80.dp)
                        .background(darkContainer)
                        .themedChromeSurfaceDecoration(
                            pack = LayoutPacks.STARGATE,
                            accentColor = accentColor,
                            colorScheme = cs,
                            topSurfaceColor = brightTopSurface,
                            frameContainerColor = darkContainer,
                        )
                        .testTag("stargate_chrome_decoration_dual_zone"),
                )
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(rootView)
        val currentDensity = requireNotNull(density)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        val bounds = composeRule.onNodeWithTag("stargate_chrome_decoration_dual_zone").fetchSemanticsNode().boundsInRoot
        val swPx = with(currentDensity) { 1.5.dp.toPx() }.coerceAtLeast(1f)
        val halfPx = swPx / 2f
        val chamferPx = with(currentDensity) { 8.dp.toPx() }
        val armPx = (chamferPx * 1.4f).coerceAtMost(minOf(bounds.width, bounds.height) * 0.35f)
        val bracketX = (bounds.left + halfPx + chamferPx + armPx * 0.5f).roundToInt()
        val topBracketY = (bounds.top + halfPx).toInt()
        val bottomBracketY = (bounds.bottom - halfPx).toInt()
        val chevronX = ((bounds.left + bounds.right) * 0.5f).roundToInt()
        val chevronY = (bounds.top + swPx + with(currentDensity) { 1.25.dp.toPx() }).roundToInt()

        val sampledTopBracket = Color(bitmap.getPixel(bracketX, topBracketY))
        val sampledChevron = Color(bitmap.getPixel(chevronX, chevronY))
        val sampledBottomBracket = Color(bitmap.getPixel(bracketX, bottomBracketY))

        assertEquals(
            "Top bracket must use topSurfaceColor-resolved topBorderColor",
            expectedDualZone.topBorderColor.toArgb(),
            sampledTopBracket.toArgb(),
        )
        assertEquals(
            "Center chevron must use topSurfaceColor-resolved chevronColor",
            expectedDualZone.chevronColor.toArgb(),
            sampledChevron.toArgb(),
        )
        assertEquals(
            "Bottom bracket must use frameContainerColor-resolved bottomBorderColor",
            expectedDualZone.bottomBorderColor.toArgb(),
            sampledBottomBracket.toArgb(),
        )
        assertTrue(
            "Sampled top bracket must meet WCAG AA (>= 3.0:1) against brightTopSurface",
            ColorContrast.contrastRatio(sampledTopBracket, brightTopSurface) >= ColorContrast.WCAG_AA_CHROME,
        )
        assertTrue(
            "Sampled chevron must meet WCAG AA (>= 3.0:1) against brightTopSurface",
            ColorContrast.contrastRatio(sampledChevron, brightTopSurface) >= ColorContrast.WCAG_AA_CHROME,
        )
        assertTrue(
            "Sampled bottom bracket must meet WCAG AA (>= 3.0:1) against darkContainer",
            ColorContrast.contrastRatio(sampledBottomBracket, darkContainer) >= ColorContrast.WCAG_AA_CHROME,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun themedToolPanelForwardsSurfaceAndTintedHeaderColorsToStargateFrame() {
        var rootView: View? = null
        var density: Density? = null
        var expectedColors: app.linkpoint.viewer.ui.components.StargateTacticalFrameColors? = null
        var compositedHeaderBg: Color? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_atlantis"),
                layout = LayoutPacks.STARGATE,
            ) {
                rootView = LocalView.current
                density = LocalDensity.current
                val cs = MaterialTheme.colorScheme
                val resolvedLook = LocalLinkpointLook.current
                val accentColor = cs.primary
                val style = panelChromeStyle(
                    pack = LayoutPacks.STARGATE,
                    accentColor = accentColor,
                    colorScheme = cs,
                    typography = MaterialTheme.typography,
                    resolvedLook = resolvedLook,
                )
                val headerTopSurface = style.headerBackground.takeIf { it != Color.Unspecified && it != Color.Transparent }
                expectedColors = resolveStargateTacticalFrameColors(
                    accentColor = accentColor,
                    containerColor = resolvedLook.panelSurface,
                    colorScheme = cs,
                    topSurfaceColor = headerTopSurface,
                    highContrast = resolvedLook.highContrast,
                )
                compositedHeaderBg = if (headerTopSurface != null) {
                    ColorContrast.compositeOver(
                        foreground = headerTopSurface,
                        background = resolvedLook.panelSurface.copy(alpha = 1f),
                    )
                } else {
                    resolvedLook.panelSurface.copy(alpha = 1f)
                }

                Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                    ThemedToolPanel(
                        title = "Gate Telemetry",
                        accentColor = accentColor,
                        modifier = Modifier
                            .size(width = 260.dp, height = 160.dp)
                            .testTag("stargate_themed_tool_panel"),
                    ) {
                        Text("Chevron lock nominal")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(rootView)
        val currentDensity = requireNotNull(density)
        val expected = requireNotNull(expectedColors)
        val headerBg = requireNotNull(compositedHeaderBg)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        val bounds = composeRule.onNodeWithTag("stargate_themed_tool_panel").fetchSemanticsNode().boundsInRoot
        val swPx = with(currentDensity) { 1.5.dp.toPx() }.coerceAtLeast(1f)
        val halfPx = swPx / 2f
        val chamferPx = with(currentDensity) { 8.dp.toPx() }
        val armPx = (chamferPx * 1.4f).coerceAtMost(minOf(bounds.width, bounds.height) * 0.35f)
        val bracketX = (bounds.left + halfPx + chamferPx + armPx * 0.5f).roundToInt()
        val topBracketY = (bounds.top + halfPx).toInt()
        val chevronX = ((bounds.left + bounds.right) * 0.5f).roundToInt()
        val chevronY = (bounds.top + swPx + with(currentDensity) { 1.25.dp.toPx() }).roundToInt()

        val sampledTopBracket = Color(bitmap.getPixel(bracketX, topBracketY))
        val sampledChevron = Color(bitmap.getPixel(chevronX, chevronY))

        assertEquals(
            "ThemedToolPanel top bracket must match topSurfaceColor-resolved topBorderColor",
            expected.topBorderColor.toArgb(),
            sampledTopBracket.toArgb(),
        )
        assertEquals(
            "ThemedToolPanel chevron must match topSurfaceColor-resolved chevronColor",
            expected.chevronColor.toArgb(),
            sampledChevron.toArgb(),
        )
        assertTrue(
            "ThemedToolPanel top bracket must meet WCAG AA (>= 3.0:1) against composited header",
            ColorContrast.contrastRatio(sampledTopBracket, headerBg) >= ColorContrast.WCAG_AA_CHROME,
        )
        assertTrue(
            "ThemedToolPanel chevron must meet WCAG AA (>= 3.0:1) against composited header",
            ColorContrast.contrastRatio(sampledChevron, headerBg) >= ColorContrast.WCAG_AA_CHROME,
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun themedDialogForwardsSurfaceAndTintedHeaderColorsToStargateFrame() {
        var dialogView: View? = null
        var density: Density? = null
        var expectedColors: app.linkpoint.viewer.ui.components.StargateTacticalFrameColors? = null
        var compositedHeaderBg: Color? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_atlantis"),
                layout = LayoutPacks.STARGATE,
            ) {
                density = LocalDensity.current
                val cs = MaterialTheme.colorScheme
                val resolvedLook = LocalLinkpointLook.current
                val accentColor = cs.primary
                val tokens = modalChromeTokens(
                    pack = LayoutPacks.STARGATE,
                    accentColor = accentColor,
                    colorScheme = cs,
                    typography = MaterialTheme.typography,
                    resolvedLook = resolvedLook,
                )
                val headerTopSurface = tokens.panelStyle.headerBackground.takeIf {
                    it != Color.Unspecified && it != Color.Transparent
                }
                expectedColors = resolveStargateTacticalFrameColors(
                    accentColor = accentColor,
                    containerColor = tokens.opaqueSurfaceRef,
                    colorScheme = cs,
                    topSurfaceColor = headerTopSurface,
                    highContrast = false,
                )
                compositedHeaderBg = if (headerTopSurface != null) {
                    ColorContrast.compositeOver(
                        foreground = headerTopSurface,
                        background = tokens.opaqueSurfaceRef.copy(alpha = 1f),
                    )
                } else {
                    tokens.opaqueSurfaceRef.copy(alpha = 1f)
                }

                ThemedDialog(
                    onDismissRequest = {},
                    accentColor = accentColor,
                    modifier = Modifier.testTag("stargate_themed_dialog"),
                    headerContent = { style, _, _ ->
                        Box(
                            modifier = Modifier
                                .size(width = 280.dp, height = 44.dp)
                                .background(style.headerBackground),
                        ) {
                            Text("Dial Sequence")
                        }
                    },
                ) {
                    dialogView = LocalView.current
                    Text("Confirm wormhole lock")
                }
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(dialogView)
        val currentDensity = requireNotNull(density)
        val expected = requireNotNull(expectedColors)
        val headerBg = requireNotNull(compositedHeaderBg)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        val bounds = composeRule.onNodeWithTag("stargate_themed_dialog").fetchSemanticsNode().boundsInRoot
        val swPx = with(currentDensity) { 1.5.dp.toPx() }.coerceAtLeast(1f)
        val halfPx = swPx / 2f
        val chamferPx = with(currentDensity) { 8.dp.toPx() }
        val armPx = (chamferPx * 1.4f).coerceAtMost(minOf(bounds.width, bounds.height) * 0.35f)
        val bracketX = (bounds.left + halfPx + chamferPx + armPx * 0.5f).roundToInt()
        val topBracketY = (bounds.top + halfPx).toInt()
        val chevronX = ((bounds.left + bounds.right) * 0.5f).roundToInt()
        val chevronY = (bounds.top + swPx + with(currentDensity) { 1.25.dp.toPx() }).roundToInt()

        val sampledTopBracket = Color(bitmap.getPixel(bracketX, topBracketY))
        val sampledChevron = Color(bitmap.getPixel(chevronX, chevronY))

        assertEquals(
            "ThemedDialog top bracket must match topSurfaceColor-resolved topBorderColor",
            expected.topBorderColor.toArgb(),
            sampledTopBracket.toArgb(),
        )
        assertEquals(
            "ThemedDialog chevron must match topSurfaceColor-resolved chevronColor",
            expected.chevronColor.toArgb(),
            sampledChevron.toArgb(),
        )
        assertTrue(
            "ThemedDialog top bracket must meet WCAG AA (>= 3.0:1) against composited header",
            ColorContrast.contrastRatio(sampledTopBracket, headerBg) >= ColorContrast.WCAG_AA_CHROME,
        )
        assertTrue(
            "ThemedDialog chevron must meet WCAG AA (>= 3.0:1) against composited header",
            ColorContrast.contrastRatio(sampledChevron, headerBg) >= ColorContrast.WCAG_AA_CHROME,
        )
    }

    @Test
    fun viewportOverlayPolicySuppressesFlatBorderUnderStargateAndHonorsOptOutAndNonStargatePacks() {
        val sampleBorder = BorderStroke(1.dp, Color.White)
        val testPalettes = listOf(
            Palettes.byKey("stargate_atlantis"),
            Palettes.ALL.first { it.light },
        )

        for (palette in testPalettes) {
            for (highContrast in listOf(false, true)) {
                val cs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE, highContrast = highContrast)
                val lp = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE, scheme = cs, highContrast = highContrast)
                val look = LookResolver.resolve(LayoutPacks.STARGATE, cs, lp, highContrast = highContrast)
                val translucentOverlay = cs.surfaceContainerLow.copy(alpha = 0.86f)

                assertTrue(
                    "Expected Stargate VIEWPORT_OVERLAY to activate tactical frame (${palette.key}, hc=$highContrast)",
                    shouldUseStargateViewportOverlayTacticalFrame(
                        look = look,
                        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        allowTacticalFrame = true,
                        containerColor = translucentOverlay,
                    ),
                )
                assertFalse(
                    "Expected allowTacticalFrame=false to disable tactical frame (${palette.key}, hc=$highContrast)",
                    shouldUseStargateViewportOverlayTacticalFrame(
                        look = look,
                        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        allowTacticalFrame = false,
                        containerColor = translucentOverlay,
                    ),
                )
                for (nonOverlayRole in listOf(
                    ThemedSurfaceRole.CARD,
                    ThemedSurfaceRole.TILE,
                    ThemedSurfaceRole.BADGE,
                    ThemedSurfaceRole.PANEL,
                )) {
                    assertFalse(
                        "Expected $nonOverlayRole to not use viewport overlay tactical framing",
                        shouldUseStargateViewportOverlayTacticalFrame(
                            look = look,
                            role = nonOverlayRole,
                            allowTacticalFrame = true,
                            containerColor = translucentOverlay,
                        ),
                    )
                }

                val (_, defaultPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    containerColor = translucentOverlay,
                )
                assertNull(
                    "Stargate VIEWPORT_OVERLAY must suppress default outer Surface border (${palette.key}, hc=$highContrast)",
                    defaultPolicy.surfaceBorder,
                )

                val (_, callerBorderPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    containerColor = translucentOverlay,
                    border = sampleBorder,
                )
                assertNull(
                    "Stargate VIEWPORT_OVERLAY must suppress caller outer Surface border (${palette.key}, hc=$highContrast)",
                    callerBorderPolicy.surfaceBorder,
                )

                val (_, optOutPolicy) = resolveThemedSurfacePolicy(
                    look = look,
                    colorScheme = cs,
                    glassEnabled = true,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    containerColor = translucentOverlay,
                    allowTacticalFrame = false,
                )
                assertEquals(
                    "allowTacticalFrame=false must restore standard viewportOverlayBorder (${palette.key}, hc=$highContrast)",
                    look.viewportOverlayBorder,
                    optOutPolicy.surfaceBorder,
                )

                val frameColors = resolveStargateTacticalFrameColors(
                    accentColor = cs.primary,
                    containerColor = translucentOverlay,
                    colorScheme = cs,
                    highContrast = highContrast,
                )
                val expectedFloor = ColorContrast.chromeFloor(highContrast)
                val opaqueBg = translucentOverlay.copy(alpha = 1f)
                val compositedBg = ColorContrast.compositeOver(translucentOverlay, cs.surface)
                assertTrue(
                    "Stargate tactical bracket must meet chrome floor against opaque overlay (${palette.key}, hc=$highContrast)",
                    ColorContrast.contrastRatio(frameColors.bottomBorderColor, opaqueBg) >= expectedFloor,
                )
                assertTrue(
                    "Stargate tactical bracket must meet chrome floor against composited overlay (${palette.key}, hc=$highContrast)",
                    ColorContrast.contrastRatio(frameColors.bottomBorderColor, compositedBg) >= expectedFloor,
                )
            }
        }

        val nonStargatePalette = Palettes.byKey("stargate_atlantis")
        for (pack in LayoutPacks.ALL.filter { it != LayoutPacks.STARGATE }) {
            val cs = buildLinkpointColorScheme(nonStargatePalette, pack)
            val lp = buildLinkpointExtraColors(nonStargatePalette, pack)
            val look = LookResolver.resolve(pack, cs, lp)

            assertFalse(
                "Non-Stargate pack ${pack.key} must never activate Stargate viewport overlay framing",
                shouldUseStargateViewportOverlayTacticalFrame(
                    look = look,
                    role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                    allowTacticalFrame = true,
                ),
            )
            val withFrame = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = true,
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                allowTacticalFrame = true,
            )
            val withoutFrame = resolveThemedSurfacePolicy(
                look = look,
                colorScheme = cs,
                glassEnabled = true,
                role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                allowTacticalFrame = false,
            )
            assertEquals(
                "Non-Stargate pack ${pack.key} must produce identical policy regardless of allowTacticalFrame",
                withoutFrame,
                withFrame,
            )
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun themedViewportOverlayAndClickableSurfaceRenderStargateBracketsAndHonorOptOut() {
        val palette = Palettes.byKey("stargate_atlantis")
        var hostView: View? = null
        var density: Density? = null
        var expectedBracketColor: Color? = null
        var overlayContainerColor: Color? = null
        var clickCount = 0

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.STARGATE,
            ) {
                hostView = LocalView.current
                density = LocalDensity.current
                val cs = MaterialTheme.colorScheme
                val container = cs.surfaceContainerLow
                overlayContainerColor = container
                expectedBracketColor = resolveStargateTacticalFrameColors(
                    accentColor = cs.primary,
                    containerColor = container,
                    colorScheme = cs,
                    highContrast = false,
                ).topBorderColor

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(cs.background)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    ThemedViewportOverlay(
                        containerColor = container,
                        tonalElevation = 0.dp,
                        modifier = Modifier
                            .size(width = 200.dp, height = 56.dp)
                            .testTag("stargate_viewport_overlay_default"),
                    ) {
                        Text("Status Alert")
                    }
                    ThemedViewportOverlay(
                        containerColor = container,
                        tonalElevation = 0.dp,
                        allowTacticalFrame = false,
                        modifier = Modifier
                            .size(width = 200.dp, height = 56.dp)
                            .testTag("stargate_viewport_overlay_opt_out"),
                    ) {
                        Text("Plain Border")
                    }
                    ThemedClickableSurface(
                        onClick = { clickCount++ },
                        role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
                        color = container,
                        tonalElevation = 0.dp,
                        modifier = Modifier
                            .size(width = 200.dp, height = 48.dp)
                            .testTag("stargate_clickable_viewport_overlay"),
                    ) {
                        Text("Action Overlay")
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val view = requireNotNull(hostView)
        val currentDensity = requireNotNull(density)
        val expectedBracket = requireNotNull(expectedBracketColor)
        val expectedContainer = requireNotNull(overlayContainerColor)

        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))

        composeRule.onNodeWithTag("stargate_clickable_viewport_overlay")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals("Clickable VIEWPORT_OVERLAY must invoke onClick", 1, clickCount)

        val swPx = with(currentDensity) { 1.5.dp.toPx() }.coerceAtLeast(1f)
        val halfPx = swPx / 2f
        val chamferPx = with(currentDensity) { LayoutPacks.STARGATE.cornerLarge.toPx() }

        for (tag in listOf("stargate_viewport_overlay_default", "stargate_clickable_viewport_overlay")) {
            val bounds = composeRule.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
            val armPx = (chamferPx * 1.4f).coerceAtMost(minOf(bounds.width, bounds.height) * 0.35f)
            val bracketX = (bounds.left + halfPx + chamferPx + armPx * 0.5f).roundToInt()
            val topEdgeY = (bounds.top + halfPx).toInt()
            val centerX = ((bounds.left + bounds.right) * 0.5f).roundToInt()

            val sampledBracket = Color(bitmap.getPixel(bracketX, topEdgeY))
            val sampledTopCenter = Color(bitmap.getPixel(centerX, topEdgeY))

            assertEquals(
                "$tag must draw contrast-clamped Stargate top bracket",
                expectedBracket.toArgb(),
                sampledBracket.toArgb(),
            )
            assertEquals(
                "$tag must suppress flat outer border and omit chevron notches by default",
                expectedContainer.toArgb(),
                sampledTopCenter.toArgb(),
            )
            assertTrue(
                "$tag tactical bracket must meet WCAG AA contrast (>= 3.0:1)",
                ColorContrast.contrastRatio(sampledBracket, expectedContainer) >= ColorContrast.WCAG_AA_CHROME,
            )
        }

        val optOutBounds = composeRule.onNodeWithTag("stargate_viewport_overlay_opt_out").fetchSemanticsNode().boundsInRoot
        val optOutCenterX = ((optOutBounds.left + optOutBounds.right) * 0.5f).roundToInt()
        val optOutTopY = optOutBounds.top.toInt()
        val sampledOptOutTopCenter = Color(bitmap.getPixel(optOutCenterX, optOutTopY))
        assertNotEquals(
            "allowTacticalFrame=false must restore flat outer Surface border along top edge",
            expectedContainer.toArgb(),
            sampledOptOutTopCenter.toArgb(),
        )
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun themedSegmentedSelectorRendersStargateTacticalFrameAndChevronLockBars() {
        var palette by mutableStateOf(stargatePalettes.first())
        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var selected by mutableStateOf("alpha")
        var compact by mutableStateOf(false)
        var showSubtitles by mutableStateOf(false)
        var fontScale by mutableFloatStateOf(1f)
        var rootView: View? = null
        var density: Density? = null
        var expectedBorderColor: Color? = null

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(baseDensity.density, fontScale),
            ) {
                LinkpointTheme(palette = palette, layout = layout) {
                    rootView = LocalView.current
                    density = LocalDensity.current
                    val cs = MaterialTheme.colorScheme
                    val look = LocalLinkpointLook.current
                    expectedBorderColor = resolveStargateTacticalFrameColors(
                        accentColor = cs.primary,
                        containerColor = look.segInactiveContainer.copy(alpha = 1f),
                        colorScheme = cs,
                        highContrast = look.highContrast,
                    ).bottomBorderColor
                    Box(modifier = Modifier.fillMaxSize().padding(16.dp)) {
                        ThemedSegmentedSelector(
                            options = listOf(
                                ThemedSegmentedOption(
                                    value = "alpha",
                                    label = "Alpha",
                                    subtitle = if (showSubtitles) "Gate 1" else null,
                                    testTag = "seg_alpha",
                                ),
                                ThemedSegmentedOption(
                                    value = "beta",
                                    label = "Beta",
                                    subtitle = if (showSubtitles) "Gate 2" else null,
                                    testTag = "seg_beta",
                                ),
                                ThemedSegmentedOption(
                                    value = "gamma",
                                    label = "Gamma",
                                    enabled = false,
                                    testTag = "seg_gamma",
                                ),
                            ),
                            selectedValue = selected,
                            onSelect = { selected = it },
                            compact = compact,
                            containerTestTag = "stargate_seg_container",
                        )
                    }
                }
            }
        }

        for (targetPalette in stargatePalettes) {
            composeRule.runOnIdle {
                palette = targetPalette
                layout = LayoutPacks.STARGATE
                selected = "alpha"
                compact = false
                showSubtitles = false
                fontScale = 1f
            }
            composeRule.waitForIdle()

            // Active lock bar is 18dp x 2.5dp; inactive and disabled lock bars are 8dp x 2.5dp
            val alphaLockBounds = composeRule.onNodeWithTag("seg_alpha_stargate_chevron_lock", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val betaLockBounds = composeRule.onNodeWithTag("seg_beta_stargate_chevron_lock", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val gammaLockBounds = composeRule.onNodeWithTag("seg_gamma_stargate_chevron_lock", useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertEquals(
                "Active Stargate lock bar width must be 18dp (${targetPalette.key})",
                18f,
                alphaLockBounds.width.value,
                1f,
            )
            assertEquals(
                "Inactive Stargate lock bar width must be 8dp (${targetPalette.key})",
                8f,
                betaLockBounds.width.value,
                1f,
            )
            assertEquals(
                "Disabled inactive Stargate lock bar width must be 8dp (${targetPalette.key})",
                8f,
                gammaLockBounds.width.value,
                1f,
            )
            assertEquals(
                "Stargate lock bar height must be 2.5dp (${targetPalette.key})",
                2.5f,
                alphaLockBounds.height.value,
                0.75f,
            )

            // 48dp minimum touch targets preserved
            val _ = composeRule.onNodeWithTag("seg_alpha").assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("seg_beta").assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("seg_gamma").assertHeightIsAtLeast(48.dp)

            // Tactical frame corner brackets rendered on container perimeter
            val bitmap = captureRootBitmap(requireNotNull(rootView))
            assertStargateTacticalFramePixels(
                bitmap = bitmap,
                nodeTag = "stargate_seg_container",
                density = requireNotNull(density),
                expectedBorderColor = requireNotNull(expectedBorderColor),
                expectedChevronColor = null,
                chamferSize = LayoutPacks.STARGATE.cornerSmall.coerceAtLeast(4.dp),
                label = "stargate_seg_container (${targetPalette.key})",
            )

            // Switching selection swaps 18dp active bar to beta and 8dp inactive bar to alpha
            val _ = composeRule.onNodeWithTag("seg_beta").performClick()
            composeRule.waitForIdle()
            assertEquals("beta", selected)
            val alphaAfterBounds = composeRule.onNodeWithTag("seg_alpha_stargate_chevron_lock", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            val betaAfterBounds = composeRule.onNodeWithTag("seg_beta_stargate_chevron_lock", useUnmergedTree = true)
                .getUnclippedBoundsInRoot()
            assertEquals(8f, alphaAfterBounds.width.value, 1f)
            assertEquals(18f, betaAfterBounds.width.value, 1f)

            // Disabled segment ignores clicks and keeps selection unchanged
            val _ = composeRule.onNodeWithTag("seg_gamma").performClick()
            composeRule.waitForIdle()
            assertEquals("Disabled segment must not change selection", "beta", selected)
        }

        // Compact + subtitle + 2.0x font scale preserve 48dp minimum touch targets and visible lock bars
        composeRule.runOnIdle {
            palette = stargatePalettes.first()
            layout = LayoutPacks.STARGATE
            compact = true
            showSubtitles = true
            fontScale = 2.0f
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("seg_alpha").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("seg_beta").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("seg_beta_stargate_chevron_lock", useUnmergedTree = true).assertIsDisplayed()

        // Pack isolation: non-Stargate layout pack omits StargateChevronLockBar
        composeRule.runOnIdle {
            layout = LayoutPacks.DEFAULT
            compact = false
            showSubtitles = false
            fontScale = 1f
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("seg_alpha_stargate_chevron_lock", useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithTag("seg_beta_stargate_chevron_lock", useUnmergedTree = true).assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("seg_alpha").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun stargateModalDialogsRenderTacticalChevronFooterRuleAcrossVariantsHighContrastAndRtl() {
        var activePack by mutableStateOf(LayoutPacks.STARGATE)
        var highContrast by mutableStateOf(false)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var dialogMode by mutableStateOf("dialog")
        var includeFooter by mutableStateOf(true)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = stargatePalettes.first(),
                    layout = activePack,
                    highContrastOverride = highContrast,
                ) {
                    when (dialogMode) {
                        "alert" -> ThemedAlertDialog(
                            onDismissRequest = {},
                            title = { Text("Iris Clearance") },
                            text = { Text("Confirm outbound gate lock.") },
                            confirmButton = {
                                ThemedButton(onClick = {}, playInteractionSound = false) {
                                    Text("Engage")
                                }
                            },
                            dismissButton = {
                                ThemedButton(onClick = {}, playInteractionSound = false) {
                                    Text("Cancel")
                                }
                            },
                            playTransitionSound = false,
                        )

                        "destructive" -> ConfirmDestructiveDialog(
                            title = "Close Wormhole",
                            message = "Terminate the active gate connection?",
                            confirmLabel = "Shutdown",
                            onConfirm = {},
                            onDismiss = {},
                        )

                        else -> ThemedDialog(
                            onDismissRequest = {},
                            title = "Gate Dialing Protocol",
                            playTransitionSound = false,
                            confirmButton = if (includeFooter) {
                                {
                                    ThemedButton(onClick = {}, playInteractionSound = false) {
                                        Text("Engage")
                                    }
                                }
                            } else {
                                null
                            },
                        ) {
                            Text("Confirm iris telemetry clearance.")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Standard Stargate ThemedDialog renders Stargate tactical chevron footer rule above action row.
        val dividerBounds = composeRule
            .onNodeWithTag(THEMED_DIALOG_STARGATE_FOOTER_DIVIDER_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val actionRowBounds = composeRule
            .onNodeWithTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Stargate footer divider bottom (${dividerBounds.bottom}) must sit above action row top (${actionRowBounds.top})",
            dividerBounds.bottom <= actionRowBounds.top + 0.5.dp,
        )
        composeRule.onNodeWithTag(THEMED_DIALOG_CYBERPUNK_FOOTER_DIVIDER_TAG).assertDoesNotExist()
        composeRule.onNodeWithTag(THEMED_DIALOG_SWISS_FOOTER_DIVIDER_TAG).assertDoesNotExist()

        // 2. High contrast + RTL + ThemedAlertDialog delegation preserves the Stargate footer rule.
        composeRule.runOnIdle {
            highContrast = true
            layoutDirection = LayoutDirection.Rtl
            dialogMode = "alert"
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(THEMED_DIALOG_STARGATE_FOOTER_DIVIDER_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG).assertIsDisplayed()

        // 3. ConfirmDestructiveDialog inherits the Stargate footer rule automatically.
        composeRule.runOnIdle {
            dialogMode = "destructive"
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(THEMED_DIALOG_STARGATE_FOOTER_DIVIDER_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(THEMED_DIALOG_FOOTER_ACTION_ROW_TAG).assertIsDisplayed()

        // 4. Footerless ThemedDialog omits the Stargate footer rule.
        composeRule.runOnIdle {
            dialogMode = "dialog"
            includeFooter = false
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(THEMED_DIALOG_STARGATE_FOOTER_DIVIDER_TAG).assertDoesNotExist()

        // 5. Sibling packs omit the Stargate footer rule.
        composeRule.runOnIdle {
            includeFooter = true
            highContrast = false
            layoutDirection = LayoutDirection.Ltr
            activePack = LayoutPacks.SWISS
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag(THEMED_DIALOG_SWISS_FOOTER_DIVIDER_TAG).assertIsDisplayed()
        composeRule.onNodeWithTag(THEMED_DIALOG_STARGATE_FOOTER_DIVIDER_TAG).assertDoesNotExist()

        composeRule.runOnIdle {
            activePack = LayoutPacks.DEFAULT
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(THEMED_DIALOG_STARGATE_FOOTER_DIVIDER_TAG).assertDoesNotExist()
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun stargateThemedTelemetryCardRendersCornerBracketsWithoutChevronsAndPreservesBounds() {
        var palette by mutableStateOf(stargatePalettes.first())
        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var highContrast by mutableStateOf(false)
        var rootView: View? = null
        var density: Density? = null
        var expectedStandardColors: StargateTelemetryCardColors? = null
        var expectedBadgeColors: StargateTelemetryCardColors? = null
        var expectedStrokeWidth: Dp? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = layout,
                highContrastOverride = highContrast,
            ) {
                rootView = LocalView.current
                density = LocalDensity.current
                val cs = MaterialTheme.colorScheme
                val look = LocalLinkpointLook.current
                val effectiveHc = highContrast || look.highContrast
                expectedStrokeWidth = look.cornerTickStrokeWidth(
                    baseWidth = LayoutPacks.STARGATE.borderWidth.coerceAtLeast(1.dp),
                    highContrast = effectiveHc,
                )
                expectedStandardColors = resolveStargateTelemetryCardColors(
                    colorScheme = cs,
                    containerColor = cs.surfaceContainerLow,
                    backdropColor = look.cardContrastSurface,
                    accentColor = cs.primary,
                    highContrast = effectiveHc,
                )
                expectedBadgeColors = resolveStargateTelemetryCardColors(
                    colorScheme = cs,
                    containerColor = cs.surfaceContainer,
                    backdropColor = cs.surfaceContainerLow,
                    accentColor = cs.onSurfaceVariant,
                    highContrast = effectiveHc,
                )
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ThemedTelemetryCard(
                        modifier = Modifier
                            .size(width = 180.dp, height = 64.dp)
                            .testTag("stargate_telemetry_card_probe"),
                        containerColor = cs.surfaceContainerLow,
                        accentColor = cs.primary,
                    ) {
                        Text("Telemetry Probe")
                    }
                    ThemedTelemetryCard(
                        useBadgeShape = true,
                        showBorder = false,
                        containerColor = cs.surfaceContainer,
                        backdropColor = cs.surfaceContainerLow,
                        accentColor = cs.onSurfaceVariant,
                        modifier = Modifier
                            .size(width = 120.dp, height = 40.dp)
                            .testTag("stargate_telemetry_badge_probe"),
                    ) {
                        Text("Metric Tile")
                    }
                }
            }
        }

        val cardChamferSize = resolveChamferCutSize(LayoutPacks.STARGATE, ChamferSurfaceRole.CARD)
        val badgeChamferSize = resolveChamferCutSize(LayoutPacks.STARGATE, ChamferSurfaceRole.BADGE)
        assertEquals(6.dp, cardChamferSize)
        assertEquals(4.dp, badgeChamferSize)

        for (targetPalette in stargatePalettes) {
            composeRule.runOnIdle {
                palette = targetPalette
                layout = LayoutPacks.STARGATE
                highContrast = false
            }
            composeRule.waitForIdle()

            val stargateCardBounds = composeRule.onNodeWithTag("stargate_telemetry_card_probe")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val stargateBadgeBounds = composeRule.onNodeWithTag("stargate_telemetry_badge_probe")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertEquals(180f, stargateCardBounds.width.value, 1f)
            assertEquals(64f, stargateCardBounds.height.value, 1f)
            assertEquals(120f, stargateBadgeBounds.width.value, 1f)
            assertEquals(40f, stargateBadgeBounds.height.value, 1f)

            val currentDensity = requireNotNull(density)
            val stdColors = requireNotNull(expectedStandardColors)
            val badgeColors = requireNotNull(expectedBadgeColors)
            val strokeWidth = requireNotNull(expectedStrokeWidth)
            val bitmap = captureRootBitmap(requireNotNull(rootView))
            assertStargateTacticalFramePixels(
                bitmap = bitmap,
                nodeTag = "stargate_telemetry_card_probe",
                density = currentDensity,
                expectedBorderColor = stdColors.bracket,
                expectedChevronColor = null,
                chamferSize = cardChamferSize,
                strokeWidth = strokeWidth,
                label = "stargate_telemetry_card_probe (${targetPalette.key})",
            )
            assertStargateTacticalFramePixels(
                bitmap = bitmap,
                nodeTag = "stargate_telemetry_badge_probe",
                density = currentDensity,
                expectedBorderColor = badgeColors.bracket,
                expectedChevronColor = null,
                chamferSize = badgeChamferSize,
                strokeWidth = strokeWidth,
                label = "stargate_telemetry_badge_probe (${targetPalette.key})",
            )

            // Confirm showChevronNotches = false (top-center pixel below border does not draw a chevron notch)
            val cardPixelBounds = composeRule.onNodeWithTag("stargate_telemetry_card_probe")
                .fetchSemanticsNode().boundsInRoot
            val swPx = with(currentDensity) { strokeWidth.toPx() }.coerceAtLeast(1f)
            val chevronX = ((cardPixelBounds.left + cardPixelBounds.right) * 0.5f).roundToInt()
            val chevronY = (cardPixelBounds.top + swPx + with(currentDensity) { 1.25.dp.toPx() }).roundToInt()
            val topCenterPixel = bitmap.getPixel(chevronX, chevronY)
            assertNotEquals(
                "Telemetry card must not draw top-center chevron notches (${targetPalette.key})",
                stdColors.bracket.toArgb(),
                topCenterPixel,
            )
            assertNotEquals(
                "Telemetry card top-center interior must not match border color (${targetPalette.key})",
                stdColors.border.toArgb(),
                topCenterPixel,
            )

            // High Contrast preserves bounds and updates corner brackets to HC-clamped color and >= 2.dp stroke
            composeRule.runOnIdle { highContrast = true }
            composeRule.waitForIdle()
            val hcCardBounds = composeRule.onNodeWithTag("stargate_telemetry_card_probe")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val hcBadgeBounds = composeRule.onNodeWithTag("stargate_telemetry_badge_probe")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertEquals(stargateCardBounds.width, hcCardBounds.width)
            assertEquals(stargateCardBounds.height, hcCardBounds.height)
            assertEquals(stargateBadgeBounds.width, hcBadgeBounds.width)
            assertEquals(stargateBadgeBounds.height, hcBadgeBounds.height)
            val hcStrokeWidth = requireNotNull(expectedStrokeWidth)
            assertTrue(
                "Expected Stargate high-contrast stroke >= 2.dp (${targetPalette.key}), got $hcStrokeWidth",
                hcStrokeWidth >= 2.dp,
            )
            val hcBitmap = captureRootBitmap(requireNotNull(rootView))
            assertStargateTacticalFramePixels(
                bitmap = hcBitmap,
                nodeTag = "stargate_telemetry_card_probe",
                density = currentDensity,
                expectedBorderColor = requireNotNull(expectedStandardColors).bracket,
                expectedChevronColor = null,
                chamferSize = cardChamferSize,
                strokeWidth = hcStrokeWidth,
                label = "stargate_telemetry_card_probe HC (${targetPalette.key})",
            )
            assertStargateTacticalFramePixels(
                bitmap = hcBitmap,
                nodeTag = "stargate_telemetry_badge_probe",
                density = currentDensity,
                expectedBorderColor = requireNotNull(expectedBadgeColors).bracket,
                expectedChevronColor = null,
                chamferSize = badgeChamferSize,
                strokeWidth = hcStrokeWidth,
                label = "stargate_telemetry_badge_probe HC (${targetPalette.key})",
            )

            // Default pack preserves identical bounds
            composeRule.runOnIdle {
                highContrast = false
                layout = LayoutPacks.DEFAULT
            }
            composeRule.waitForIdle()
            val defaultCardBounds = composeRule.onNodeWithTag("stargate_telemetry_card_probe")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val defaultBadgeBounds = composeRule.onNodeWithTag("stargate_telemetry_badge_probe")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertEquals(stargateCardBounds.width, defaultCardBounds.width)
            assertEquals(stargateCardBounds.height, defaultCardBounds.height)
            assertEquals(stargateBadgeBounds.width, defaultBadgeBounds.width)
            assertEquals(stargateBadgeBounds.height, defaultBadgeBounds.height)
        }
    }

    @Test
    fun stargateWorldLagMeterAndAvatarHealthCardsPreserveBoundsAndTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val worldStats = WorldStats(fps = 60, targetFps = 60, drawn = 120, objectsInRegion = 240, vramUsedMb = 128)
        val simTelemetry = SimTelemetry(
            simFps = 45f,
            timeDilation = 1f,
            updatedAtMs = 10_000L,
        )
        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var highContrast by mutableStateOf(false)
        var showAvatarSheet by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = stargatePalettes.first(),
                layout = layout,
                highContrastOverride = highContrast,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    if (!showAvatarSheet) {
                        WorldLagMeterOverlay(
                            worldStats = worldStats,
                            simTelemetry = simTelemetry,
                            regionName = "Cheyenne Mountain",
                            vramBudgetMb = 512,
                            onDisableOverlay = {},
                            initialExpanded = true,
                            nowMsOverride = 11_000L,
                            circuitPingRttMs = 42L,
                            circuitPacketLossRatio = 0f,
                            scale = 1f,
                        )
                    } else {
                        AvatarHealthSheet(
                            host = app.host,
                            onResetSkeleton = {},
                            onClose = {},
                            embeddedInSheet = true,
                        )
                    }
                }
            }
        }

        val stargateWithoutTacticalChrome = LayoutPacks.STARGATE.copy(navChrome = LayoutPacks.DEFAULT.navChrome)

        // 1. WorldLagMeterOverlay causes card & collapsible headers under Stargate vs HC vs non-tactical same-density pack
        composeRule.waitForIdle()
        val stargateCausesBounds = composeRule.onNodeWithTag("world_lag_meter_causes_section")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("Causes card must have positive bounds", stargateCausesBounds.width > 0.dp && stargateCausesBounds.height > 0.dp)

        composeRule.runOnIdle { highContrast = true }
        composeRule.waitForIdle()
        val hcCausesBounds = composeRule.onNodeWithTag("world_lag_meter_causes_section")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(stargateCausesBounds.width, hcCausesBounds.width)
        assertEquals(stargateCausesBounds.height, hcCausesBounds.height)

        composeRule.runOnIdle {
            highContrast = false
            layout = stargateWithoutTacticalChrome
        }
        composeRule.waitForIdle()
        val unframedCausesBounds = composeRule.onNodeWithTag("world_lag_meter_causes_section")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(stargateCausesBounds.width, unframedCausesBounds.width)
        assertEquals(stargateCausesBounds.height, unframedCausesBounds.height)

        // 2. AvatarHealthSheet diagnostic strip & >= 48dp action targets under Stargate vs HC vs non-tactical same-density pack
        composeRule.runOnIdle {
            layout = LayoutPacks.STARGATE
            showAvatarSheet = true
        }
        composeRule.waitForIdle()
        val stargateDiagBounds = composeRule.onNodeWithTag("avatar_health_diagnostic_strip")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue("Diagnostic strip must have positive bounds", stargateDiagBounds.width > 0.dp && stargateDiagBounds.height > 0.dp)
        val _ = composeRule.onNodeWithTag("avatar_health_reset_skeleton")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        composeRule.runOnIdle { highContrast = true }
        composeRule.waitForIdle()
        val hcDiagBounds = composeRule.onNodeWithTag("avatar_health_diagnostic_strip")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(stargateDiagBounds.width, hcDiagBounds.width)
        assertEquals(stargateDiagBounds.height, hcDiagBounds.height)

        composeRule.runOnIdle {
            highContrast = false
            layout = stargateWithoutTacticalChrome
        }
        composeRule.waitForIdle()
        val unframedDiagBounds = composeRule.onNodeWithTag("avatar_health_diagnostic_strip")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(stargateDiagBounds.width, unframedDiagBounds.width)
        assertEquals(stargateDiagBounds.height, unframedDiagBounds.height)
    }

    @Test
    fun themedToolPanelStargateChevronSlotRendersBelowHeaderAndPreservesNonStargateAndOmittedLayout() {
        var activePack by mutableStateOf(LayoutPacks.STARGATE)
        var chevronIndex by mutableStateOf<Int?>(2)

        composeRule.setContent {
            LinkpointTheme(palette = stargatePalettes.first(), layout = activePack) {
                Box(modifier = Modifier.fillMaxSize()) {
                    ThemedToolPanel(
                        title = "Telemetry Panel",
                        subtitle = "Active channel",
                        embeddedInSheet = true,
                        stargateChevronIndex = chevronIndex,
                        modifier = Modifier.testTag("telemetry_tool_panel"),
                    ) {
                        Text(
                            text = "Body content",
                            modifier = Modifier.testTag("telemetry_tool_panel_body"),
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Stargate Command with stargateChevronIndex renders chevron strip directly below header.
        val headerBounds = composeRule
            .onNodeWithTag("tool_panel_chrome_header")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val chevronBounds = composeRule
            .onNodeWithTag("tool_panel_stargate_chevron_accent")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val bodyBounds = composeRule
            .onNodeWithTag("telemetry_tool_panel_body")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Chevron strip top (${chevronBounds.top}) must sit below header bottom (${headerBounds.bottom})",
            chevronBounds.top >= headerBounds.bottom - 0.5.dp,
        )
        assertTrue(
            "Chevron strip bottom (${chevronBounds.bottom}) must sit above body top (${bodyBounds.top})",
            chevronBounds.bottom <= bodyBounds.top + 0.5.dp,
        )

        // 2. Non-Stargate layout pack omits chevron strip and has identical height with/without index.
        composeRule.runOnIdle { activePack = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tool_panel_stargate_chevron_accent").assertDoesNotExist()
        val defaultHeightWithIndex = composeRule
            .onNodeWithTag("telemetry_tool_panel")
            .getUnclippedBoundsInRoot()
            .height

        composeRule.runOnIdle { chevronIndex = null }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tool_panel_stargate_chevron_accent").assertDoesNotExist()
        val defaultHeightWithoutIndex = composeRule
            .onNodeWithTag("telemetry_tool_panel")
            .getUnclippedBoundsInRoot()
            .height
        assertEquals(
            "Non-Stargate layout pack height must not change when stargateChevronIndex is set",
            defaultHeightWithoutIndex.value,
            defaultHeightWithIndex.value,
            0.5f,
        )

        // 3. Stargate Command with stargateChevronIndex == null omits chevron strip.
        composeRule.runOnIdle { activePack = LayoutPacks.STARGATE }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("tool_panel_stargate_chevron_accent").assertDoesNotExist()
    }

    @Test
    fun allSixDockedWorldDrawersRenderStargateChevronTelemetryAccentViaThemedToolPanel() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.openPlacesDrawer(PlacesTab.FAVORITES)
        var activePack by mutableStateOf(LayoutPacks.STARGATE)
        var activeDrawer by mutableStateOf("places")

        composeRule.setContent {
            LinkpointTheme(palette = stargatePalettes.first(), layout = activePack) {
                Box(modifier = Modifier.fillMaxSize()) {
                    ThemedDockedSheetSurface(
                        showDragHandle = false,
                        applyNavigationBarsPadding = false,
                        applyImePadding = false,
                        accentColor = if (activeDrawer == "phototools" || activeDrawer == "poser") {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                    ) {
                        when (activeDrawer) {
                            "places" -> PlacesDrawer(
                                host = host,
                                onDismiss = {},
                                embeddedInSheet = true,
                            )

                            "phototools" -> PhototoolsDrawer(
                                host = host,
                                cameraRig = CameraRig(),
                                onClose = {},
                                embeddedInSheet = true,
                            )

                            "quick_prefs" -> QuickPrefsDrawer(
                                host = host,
                                onClose = {},
                                embeddedInSheet = true,
                            )

                            "poser" -> PoserDrawer(
                                host = host,
                                onClose = {},
                                embeddedInSheet = true,
                            )

                            "world_ao" -> WorldAoDrawer(
                                host = host,
                                onClose = {},
                                embeddedInSheet = true,
                            )

                            "build_studio" -> BuildStudioSheet(
                                host = host,
                                selectedObject = null,
                                onClose = {},
                                embeddedInSheet = true,
                            )
                        }
                    }
                }
            }
        }

        val drawerCases = listOf(
            "places" to "places_drawer_stargate_chevron_accent",
            "phototools" to "tool_panel_stargate_chevron_accent",
            "quick_prefs" to "tool_panel_stargate_chevron_accent",
            "poser" to "tool_panel_stargate_chevron_accent",
            "world_ao" to "tool_panel_stargate_chevron_accent",
            "build_studio" to "tool_panel_stargate_chevron_accent",
        )

        for ((drawerKey, chevronTag) in drawerCases) {
            composeRule.runOnIdle {
                activePack = LayoutPacks.STARGATE
                activeDrawer = drawerKey
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag(chevronTag).assertIsDisplayed()

            composeRule.runOnIdle {
                activePack = LayoutPacks.DEFAULT
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(chevronTag).assertDoesNotExist()
        }
    }
}
