package app.linkpoint.viewer.ui

import android.Manifest
import android.content.ComponentName
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.speech.RecognitionService
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.mcp.BuiltInRoutines
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.QuickRoutineStartResult
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.AudioSettings
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.StreamMeta
import app.linkpoint.viewer.audio.StreamStatus
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.theme.ChamferSurfaceRole
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.PreviewCardChrome
import app.linkpoint.viewer.theme.SurfaceCornerFrame
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.cyberpunkChamferShape
import app.linkpoint.viewer.theme.resolveChamferCutSize
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.ParcelAudioBarContent
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.chromeSurfaceFrame
import app.linkpoint.viewer.ui.components.cyberpunkTacticalColors
import app.linkpoint.viewer.ui.components.resolveChromeSurfaceFramingSpec
import app.linkpoint.viewer.ui.components.resolveCyberpunkFpsRatio
import app.linkpoint.viewer.ui.components.resolveCyberpunkTelemetrySegments
import app.linkpoint.viewer.ui.components.resolveLinkpointSnackbarStyle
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
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows

/**
 * Behavioral Robolectric Compose UI and WCAG 2.2 AA contrast guardrail tests for Cyberpunk
 * tactical framing across [WorldTouchCockpit], [WorldPerformanceMonitorOverlay], and
 * [MoreHubProfileCard] across light and dark palettes.
 */
@RunWith(RobolectricTestRunner::class)
class CyberpunkTacticalFramingComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val cyberpunkTestPalettes by lazy {
        listOf(
            Palettes.byKey("vaporwave"),
            Palettes.byKey("paper"),
        )
    }

    @Test
    fun cyberpunkTacticalColorsMeetWcagAaAcrossAllLightAndDarkPalettes() {
        assertTrue(
            "Expected both light and dark palettes",
            Palettes.ALL.any { it.light } && Palettes.ALL.any { !it.light },
        )
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
            val lp = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK)
            val look = LookResolver.resolve(LayoutPacks.CYBERPUNK, cs, lp)

            val containers = listOf(
                cs.background,
                cs.surface,
                cs.surfaceContainerLow,
                cs.surfaceContainer,
                cs.surfaceContainerHigh,
                look.panelSurface,
                look.viewportOverlaySurface,
            )
            for (bg in containers) {
                val opaqueBg = bg.copy(alpha = 1f)
                val tactical = cyberpunkTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = opaqueBg,
                )
                assertTrue(
                    "Border contrast < 3.0:1 for palette=${palette.key}",
                    ColorContrast.contrastRatio(tactical.border, opaqueBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Tick contrast < 3.0:1 for palette=${palette.key}",
                    ColorContrast.contrastRatio(tactical.tick, opaqueBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Active telemetry contrast < 3.0:1 for palette=${palette.key}",
                    ColorContrast.contrastRatio(tactical.telemetryActive, opaqueBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "Idle telemetry contrast < 3.0:1 for palette=${palette.key}",
                    ColorContrast.contrastRatio(tactical.telemetryIdle, opaqueBg) >= ColorContrast.WCAG_AA_CHROME,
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
        }
    }

    @Test
    fun cyberpunkTelemetryRatioAndSegmentHelpersHandleEdgeCases() {
        assertEquals(0f, resolveCyberpunkFpsRatio(fps = 0, targetFps = 60), 0.0001f)
        assertEquals(0f, resolveCyberpunkFpsRatio(fps = -5, targetFps = 60), 0.0001f)
        assertEquals(0.5f, resolveCyberpunkFpsRatio(fps = 30, targetFps = 60), 0.0001f)
        assertEquals(1f, resolveCyberpunkFpsRatio(fps = 90, targetFps = 60), 0.0001f)
        assertEquals(1f, resolveCyberpunkFpsRatio(fps = 12, targetFps = 0), 0.0001f)

        assertEquals(0, resolveCyberpunkTelemetrySegments(fraction = 0f, segmentCount = 8))
        assertEquals(0, resolveCyberpunkTelemetrySegments(fraction = -0.25f, segmentCount = 8))
        assertEquals(0, resolveCyberpunkTelemetrySegments(fraction = Float.NaN, segmentCount = 8))
        assertEquals(0, resolveCyberpunkTelemetrySegments(fraction = Float.POSITIVE_INFINITY, segmentCount = 8))
        assertEquals(0, resolveCyberpunkTelemetrySegments(fraction = 0.5f, segmentCount = 0))
        assertEquals(4, resolveCyberpunkTelemetrySegments(fraction = 0.5f, segmentCount = 8))
        assertEquals(8, resolveCyberpunkTelemetrySegments(fraction = 1.5f, segmentCount = 8))
    }

    @Test
    fun worldPerformanceOverlayRendersCyberpunkTelemetryRuleAndPreservesCloseTarget() {
        var palette by mutableStateOf(cyberpunkTestPalettes.first())
        var layout by mutableStateOf(LayoutPacks.CYBERPUNK)
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = layout) {
                WorldPerformanceMonitorOverlay(
                    stats = WorldStats(fps = 45, targetFps = 60, frameTimeMs = 22.2f),
                    vramBudgetMb = 512,
                    preloadTelemetry = PredictivePreloadTelemetry(),
                    diagnosticHudEnabled = false,
                    onDisableOverlay = { closeClicks++ },
                )
            }
        }

        var expectedClicks = 0
        for (targetPalette in cyberpunkTestPalettes) {
            for (targetPack in listOf(LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE, LayoutPacks.PIP_BOY, LayoutPacks.DEFAULT)) {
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
                if (targetPack == LayoutPacks.CYBERPUNK) {
                    val _ = composeRule.onNodeWithTag("world_perf_overlay_cyberpunk_telemetry_rule").assertIsDisplayed()
                    composeRule.onNodeWithTag("world_perf_overlay_stargate_chevron_accent").assertDoesNotExist()
                    composeRule.onNodeWithTag("world_perf_overlay_pipboy_fps_gauge").assertDoesNotExist()
                } else {
                    composeRule.onNodeWithTag("world_perf_overlay_cyberpunk_telemetry_rule").assertDoesNotExist()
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
    fun worldTouchCockpitRendersCyberpunkHeaderTelemetryAndPreservesExitTarget() {
        val cameraRig = CameraRig()
        var palette by mutableStateOf(cyberpunkTestPalettes.first())
        var layout by mutableStateOf(LayoutPacks.CYBERPUNK)
        var exitClicks = 0
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 1,
            activeDisplayName = "Night City Deck Display",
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
        for (targetPalette in cyberpunkTestPalettes) {
            for (targetPack in listOf(LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE, LayoutPacks.PIP_BOY, LayoutPacks.DEFAULT)) {
                val cs = buildLinkpointColorScheme(targetPalette, targetPack)
                val look = LookResolver.resolve(
                    targetPack,
                    cs,
                    buildLinkpointExtraColors(targetPalette, targetPack),
                )
                val rootStyle = resolveWorldTouchCockpitRootFrameStyle(navChrome = targetPack.navChrome)
                val headerStyle = resolveTouchCockpitHeaderFrameStyle(
                    navChrome = targetPack.navChrome,
                    fallbackBorder = look.viewportOverlayBorder,
                )
                if (targetPack == LayoutPacks.CYBERPUNK) {
                    assertNotNull(
                        "CYBERPUNK look.viewportOverlayBorder must remain non-null for ${targetPalette.key}",
                        look.viewportOverlayBorder,
                    )
                    assertEquals(cyberpunkChamferShape(8.dp), rootStyle.shape)
                    assertEquals(8.dp, rootStyle.chamferSize)
                    assertFalse(rootStyle.showChevronNotches)
                    assertEquals(cyberpunkChamferShape(6.dp), headerStyle.shape)
                    assertEquals(6.dp, headerStyle.chamferSize)
                    assertNull(
                        "CYBERPUNK TouchCockpitHeader must suppress viewportOverlayBorder (${targetPalette.key})",
                        headerStyle.border,
                    )
                }

                composeRule.runOnIdle {
                    palette = targetPalette
                    layout = targetPack
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("world_touch_cockpit").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("world_touch_cockpit_display_info").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("world_touch_cockpit_content").assertIsDisplayed()
                if (targetPack == LayoutPacks.CYBERPUNK) {
                    val _ = composeRule.onNodeWithTag("world_touch_cockpit_cyberpunk_telemetry_rule").assertIsDisplayed()
                    composeRule.onNodeWithTag("world_touch_cockpit_stargate_chevron_accent").assertDoesNotExist()
                    composeRule.onNodeWithTag("world_touch_cockpit_pipboy_telemetry_rule").assertDoesNotExist()
                } else {
                    composeRule.onNodeWithTag("world_touch_cockpit_cyberpunk_telemetry_rule").assertDoesNotExist()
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
    fun moreHubProfileCardRendersCyberpunkFramingAndPreservesTouchTargets() {
        val cyberpunkPack = LayoutPacks.CYBERPUNK
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var palette by mutableStateOf(cyberpunkTestPalettes.first())

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = cyberpunkPack) {
                Box(modifier = Modifier.fillMaxSize()) {
                    MoreScreen(host = app.host)
                }
            }
        }

        val _ = composeRule.onNodeWithTag("more_menu_list")
            .performScrollToNode(hasTestTag("more_section_toggle_system_and_account"))
        val _ = composeRule.onNodeWithTag("more_section_toggle_system_and_account").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("more_menu_list")
            .performScrollToNode(hasTestTag("more_item_my_profile"))

        for (targetPalette in cyberpunkTestPalettes) {
            val cs = buildLinkpointColorScheme(targetPalette, cyberpunkPack)
            val lp = buildLinkpointExtraColors(targetPalette, cyberpunkPack)
            val look = LookResolver.resolve(cyberpunkPack, cs, lp)
            val config = resolveMoreHubChromeConfig(
                layout = cyberpunkPack,
                look = look,
                glassEnabled = false,
            )
            assertNotNull(
                "CYBERPUNK MoreHub must preserve profileAndTileBorder for ${targetPalette.key}",
                config.profileAndTileBorder,
            )

            composeRule.runOnIdle {
                palette = targetPalette
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("more_item_my_profile")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
            val _ = composeRule.onNodeWithTag("more_menu_list")
                .performScrollToNode(hasTestTag("more_item_settings"))
            val _ = composeRule.onNodeWithTag("more_item_settings")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(64.dp)
            val _ = composeRule.onNodeWithTag("more_menu_list")
                .performScrollToNode(hasTestTag("more_item_my_profile"))
        }
    }

    @Test
    fun themedDropdownMenuAppliesCyberpunkCornerTicksAndPreservesTouchTargets() {
        assertEquals(
            "CYBERPUNK must resolve CYBERPUNK_CORNER_TICKS for dropdown/panel chrome",
            SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS,
            LookResolver.toolPanelChromeFor(LayoutPacks.CYBERPUNK).surfaceCornerFrame,
        )
        assertEquals(
            "DEFAULT must resolve NONE for dropdown/panel chrome",
            SurfaceCornerFrame.NONE,
            LookResolver.toolPanelChromeFor(LayoutPacks.DEFAULT).surfaceCornerFrame,
        )

        var palette by mutableStateOf(cyberpunkTestPalettes.first())
        var layout by mutableStateOf(LayoutPacks.CYBERPUNK)
        var itemClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = layout) {
                Box(modifier = Modifier.fillMaxSize()) {
                    ThemedDropdownMenu(
                        expanded = true,
                        onDismissRequest = {},
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text("Tactical Diagnostics") },
                            onClick = { itemClicks++ },
                            modifier = Modifier.testTag("cyberpunk_dropdown_item"),
                        )
                    }
                }
            }
        }

        var expectedClicks = 0
        for (targetPalette in cyberpunkTestPalettes) {
            for (targetPack in listOf(LayoutPacks.CYBERPUNK, LayoutPacks.PIP_BOY, LayoutPacks.DEFAULT)) {
                composeRule.runOnIdle {
                    palette = targetPalette
                    layout = targetPack
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("cyberpunk_dropdown_item")
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(48.dp)
                    .performClick()
                composeRule.waitForIdle()
                expectedClicks++
                assertEquals(
                    "Dropdown item click must fire for ${targetPalette.key}/${targetPack.key}",
                    expectedClicks,
                    itemClicks,
                )
            }
        }
    }

    @Test
    fun loginCardShellRendersCyberpunkFramingAndPreservesBorderAcrossPalettes() {
        for (targetPalette in cyberpunkTestPalettes) {
            val cs = buildLinkpointColorScheme(targetPalette, LayoutPacks.CYBERPUNK)
            val look = LookResolver.resolve(
                LayoutPacks.CYBERPUNK,
                cs,
                buildLinkpointExtraColors(targetPalette, LayoutPacks.CYBERPUNK),
            )
            assertNotNull(
                "CYBERPUNK LoginCardShell must preserve look.cardBorder (${targetPalette.key})",
                resolveLoginCardShellBorder(LayoutPacks.CYBERPUNK, look),
            )
            val opaqueCardBg = look.cardSurface.copy(alpha = 1f)
            val tactical = cyberpunkTacticalColors(
                colorScheme = cs,
                accentColor = cs.primary,
                surfaceBackground = opaqueCardBg,
            )
            assertTrue(
                "LoginCardShell border contrast < 3.0:1 for ${targetPalette.key}",
                ColorContrast.contrastRatio(tactical.border, opaqueCardBg) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "LoginCardShell tick contrast < 3.0:1 for ${targetPalette.key}",
                ColorContrast.contrastRatio(tactical.tick, opaqueCardBg) >= ColorContrast.WCAG_AA_CHROME,
            )
        }

        var palette by mutableStateOf(cyberpunkTestPalettes.first())
        var pack by mutableStateOf(LayoutPacks.CYBERPUNK)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = pack) {
                LoginCardShell(
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    glassEnabled = false,
                    modifier = Modifier.testTag("cyberpunk_login_card_shell_test"),
                ) {
                    Text("Night City Grid Credentials")
                }
            }
        }

        for (targetPalette in cyberpunkTestPalettes) {
            for (targetPack in listOf(LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE, LayoutPacks.DEFAULT)) {
                composeRule.runOnIdle {
                    palette = targetPalette
                    pack = targetPack
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("cyberpunk_login_card_shell_test").assertIsDisplayed()
            }
        }
    }

    @Test
    fun appearancePreviewCardRendersCyberpunkChamferFramingAcrossPalettes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var palette by mutableStateOf(cyberpunkTestPalettes.first())

        for (targetPalette in cyberpunkTestPalettes) {
            val cs = buildLinkpointColorScheme(targetPalette, LayoutPacks.CYBERPUNK)
            val look = LookResolver.resolve(
                LayoutPacks.CYBERPUNK,
                cs,
                buildLinkpointExtraColors(targetPalette, LayoutPacks.CYBERPUNK),
            )
            assertEquals(
                "CYBERPUNK must resolve PreviewCardChrome.CYBERPUNK_CHAMFER (${targetPalette.key})",
                PreviewCardChrome.CYBERPUNK_CHAMFER,
                look.previewCardChrome,
            )
            assertNotNull(
                "CYBERPUNK preview card must retain its border (${targetPalette.key})",
                previewCardBorder(look, cs, LayoutPacks.CYBERPUNK, glassEnabled = false),
            )
        }

        app.host.setLayout(LayoutPacks.CYBERPUNK.key)
        app.host.setPalette(cyberpunkTestPalettes.first().key)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.CYBERPUNK) {
                AppearanceBottomSheet(host = app.host, onDismiss = {})
            }
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("appearance_tab_layouts")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        for (targetPalette in cyberpunkTestPalettes) {
            composeRule.runOnIdle {
                app.host.setPalette(targetPalette.key)
                palette = targetPalette
            }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()
        }
    }

    @Test
    fun worldChatBarExpandedFeedAndDictationButtonHonorCyberpunkFramingAndShapes() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        Shadows.shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val shadowPm = Shadows.shadowOf(app.packageManager)
        val serviceInfo = ServiceInfo().apply {
            packageName = app.packageName
            name = "app.linkpoint.viewer.CyberpunkTestRecognitionService"
        }
        shadowPm.addOrUpdateService(serviceInfo)
        shadowPm.addIntentFilterForService(
            ComponentName(serviceInfo.packageName, serviceInfo.name),
            IntentFilter(RecognitionService.SERVICE_INTERFACE),
        )

        for (targetPalette in cyberpunkTestPalettes) {
            val cs = buildLinkpointColorScheme(targetPalette, LayoutPacks.CYBERPUNK)
            val look = LookResolver.resolve(
                LayoutPacks.CYBERPUNK,
                cs,
                buildLinkpointExtraColors(targetPalette, LayoutPacks.CYBERPUNK),
            )
            assertTrue(
                "CYBERPUNK buttonShape must be CutCornerShape for ${targetPalette.key}, got ${look.buttonShape}",
                look.buttonShape is CutCornerShape,
            )
        }

        var palette by mutableStateOf(cyberpunkTestPalettes.first())
        var layout by mutableStateOf(LayoutPacks.CYBERPUNK)
        var voicePaletteClicks = 0
        RuntimeEnvironment.setQualifiers("w600dp-h800dp")

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = layout) {
                WorldChatBar(
                    host = app.host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                    onOpenCommandPaletteVoice = { voicePaletteClicks++ },
                    compactLayout = false,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_chat_history_toggle").performClick()
        composeRule.waitForIdle()

        var expectedLongClicks = 0
        for (targetPalette in cyberpunkTestPalettes) {
            for (targetPack in listOf(LayoutPacks.CYBERPUNK, LayoutPacks.DEFAULT)) {
                composeRule.runOnIdle {
                    palette = targetPalette
                    layout = targetPack
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("world_chat_feed").assertIsDisplayed()
                val _ = composeRule.onNodeWithTag("world_chat_open_full")
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(48.dp)
                val _ = composeRule.onNodeWithTag("world_chat_dictate")
                    .assertIsDisplayed()
                    .assertWidthIsAtLeast(48.dp)
                    .assertHeightIsAtLeast(48.dp)
                    .performTouchInput { longClick() }
                composeRule.waitForIdle()
                expectedLongClicks++
                assertEquals(
                    "Long-press dictation callback must fire for ${targetPalette.key}/${targetPack.key}",
                    expectedLongClicks,
                    voicePaletteClicks,
                )
            }
        }
    }

    @Test
    fun worldRenderStatsOverlayRendersCyberpunkHudSurfaceAcrossPalettes() {
        val statsFlow = MutableStateFlow(
            WorldStats(fps = 60, targetFps = 60, drawn = 140, objectsInRegion = 260, vramUsedMb = 144),
        )
        val preloadFlow = MutableStateFlow(PredictivePreloadTelemetry())
        var palette by mutableStateOf(cyberpunkTestPalettes.first())
        var layout by mutableStateOf(LayoutPacks.CYBERPUNK)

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
                    )
                }
            }
        }

        for (targetPalette in cyberpunkTestPalettes) {
            for (targetPack in listOf(LayoutPacks.CYBERPUNK, LayoutPacks.STARGATE, LayoutPacks.PIP_BOY, LayoutPacks.DEFAULT)) {
                composeRule.runOnIdle {
                    palette = targetPalette
                    layout = targetPack
                }
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("world_render_stats_overlay").assertIsDisplayed()
            }
        }
    }

    @Test
    fun unifiedChamferedContainerFrameResolverAlignsCyberpunkAndPreservesSiblingChromes() {
        val fallbackBorder = BorderStroke(1.dp, Color(0xFF00F0FF))

        // Cyberpunk: 8.dp asymmetric root chamfer, 6.dp asymmetric header chamfer with border suppressed,
        // 5.dp asymmetric split toggle chamfer
        val cyberRoot = resolveWorldTouchCockpitRootFrameStyle(navChrome = NavChrome.CYBERPUNK)
        assertEquals(cyberpunkChamferShape(8.dp), cyberRoot.shape)
        assertEquals(8.dp, cyberRoot.chamferSize)
        assertFalse(cyberRoot.showChevronNotches)
        assertEquals(
            ChamferedContainerFrameStyle(
                shape = cyberpunkChamferShape(8.dp),
                chamferSize = 8.dp,
                border = null,
                showChevronNotches = false,
            ),
            resolveChamferedContainerFrameStyle(
                navChrome = NavChrome.CYBERPUNK,
                role = ChamferedContainerFrameRole.TOUCH_COCKPIT_ROOT,
                fallbackBorder = fallbackBorder,
            ),
        )

        val cyberHeader = resolveTouchCockpitHeaderFrameStyle(
            navChrome = NavChrome.CYBERPUNK,
            fallbackBorder = fallbackBorder,
        )
        assertEquals(cyberpunkChamferShape(6.dp), cyberHeader.shape)
        assertEquals(6.dp, cyberHeader.chamferSize)
        assertNull("CYBERPUNK TouchCockpitHeader must suppress fallbackBorder", cyberHeader.border)

        val cyberToggle = resolveNonWorldSplitToggleFrameStyle(navChrome = NavChrome.CYBERPUNK)
        assertEquals(cyberpunkChamferShape(5.dp), cyberToggle.shape)
        assertEquals(5.dp, cyberToggle.chamferSize)
        assertNull(cyberToggle.border)
        assertEquals(cyberpunkChamferShape(5.dp), resolveNonWorldSplitToggleShape(navChrome = NavChrome.CYBERPUNK))

        // Stargate: 6.dp root chamfer, rectangular header with border suppressed, 5.dp split toggle chamfer
        val stargateRoot = resolveWorldTouchCockpitRootFrameStyle(navChrome = NavChrome.STARGATE_COMMAND)
        assertEquals(CutCornerShape(6.dp), stargateRoot.shape)
        assertEquals(6.dp, stargateRoot.chamferSize)
        assertFalse(stargateRoot.showChevronNotches)
        val stargateHeader = resolveTouchCockpitHeaderFrameStyle(
            navChrome = NavChrome.STARGATE_COMMAND,
            fallbackBorder = fallbackBorder,
        )
        assertEquals(RectangleShape, stargateHeader.shape)
        assertEquals(0.dp, stargateHeader.chamferSize)
        assertNull(stargateHeader.border)
        val stargateToggle = resolveNonWorldSplitToggleFrameStyle(navChrome = NavChrome.STARGATE_COMMAND)
        assertEquals(CutCornerShape(5.dp), stargateToggle.shape)
        assertEquals(5.dp, stargateToggle.chamferSize)

        // Art Deco (LEFT_RAIL): rectangular root & toggle, header suppresses border
        val artDecoRoot = resolveWorldTouchCockpitRootFrameStyle(navChrome = NavChrome.LEFT_RAIL)
        assertEquals(RectangleShape, artDecoRoot.shape)
        assertEquals(0.dp, artDecoRoot.chamferSize)
        val artDecoHeader = resolveTouchCockpitHeaderFrameStyle(
            navChrome = NavChrome.LEFT_RAIL,
            fallbackBorder = fallbackBorder,
        )
        assertEquals(RectangleShape, artDecoHeader.shape)
        assertEquals(0.dp, artDecoHeader.chamferSize)
        assertNull(artDecoHeader.border)
        val artDecoToggle = resolveNonWorldSplitToggleFrameStyle(navChrome = NavChrome.LEFT_RAIL)
        assertEquals(RectangleShape, artDecoToggle.shape)
        assertEquals(0.dp, artDecoToggle.chamferSize)

        // Pip-Boy and Default: rectangular everywhere, header preserves fallbackBorder
        for (chrome in listOf(NavChrome.PIP_BOY, LayoutPacks.DEFAULT.navChrome)) {
            val root = resolveWorldTouchCockpitRootFrameStyle(navChrome = chrome)
            assertEquals("Expected RectangleShape root for $chrome", RectangleShape, root.shape)
            assertEquals("Expected 0.dp root chamfer for $chrome", 0.dp, root.chamferSize)

            val header = resolveTouchCockpitHeaderFrameStyle(
                navChrome = chrome,
                fallbackBorder = fallbackBorder,
            )
            assertEquals("Expected RectangleShape header for $chrome", RectangleShape, header.shape)
            assertEquals("Expected 0.dp header chamfer for $chrome", 0.dp, header.chamferSize)
            assertEquals("Expected preserved header border for $chrome", fallbackBorder, header.border)

            val toggle = resolveNonWorldSplitToggleFrameStyle(navChrome = chrome)
            assertEquals("Expected RectangleShape toggle for $chrome", RectangleShape, toggle.shape)
            assertEquals("Expected 0.dp toggle chamfer for $chrome", 0.dp, toggle.chamferSize)
            assertEquals(RectangleShape, resolveNonWorldSplitToggleShape(navChrome = chrome))
        }
    }

    @Test
    fun adaptiveNonWorldSplitHostRendersCyberpunkRailBarAndHingeWith48dpTargets() {
        val cyberToggleStyle = resolveNonWorldSplitToggleFrameStyle(navChrome = LayoutPacks.CYBERPUNK.navChrome)
        assertEquals(
            "CYBERPUNK split-host toggles must clip to CutCornerShape(5.dp)",
            CutCornerShape(5.dp),
            cyberToggleStyle.shape,
        )
        assertEquals(5.dp, cyberToggleStyle.chamferSize)
        assertEquals(
            CutCornerShape(5.dp),
            resolveNonWorldSplitToggleShape(navChrome = LayoutPacks.CYBERPUNK.navChrome),
        )

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var palette by mutableStateOf(cyberpunkTestPalettes.first())
        var layout by mutableStateOf(LayoutPacks.CYBERPUNK)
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
        for (targetPalette in cyberpunkTestPalettes) {
            val cs = buildLinkpointColorScheme(targetPalette, LayoutPacks.CYBERPUNK)
            val look = LookResolver.resolve(
                LayoutPacks.CYBERPUNK,
                cs,
                buildLinkpointExtraColors(targetPalette, LayoutPacks.CYBERPUNK),
            )
            val panelBg = look.panelSurface.copy(alpha = 1f)
            val tactical = cyberpunkTacticalColors(
                colorScheme = cs,
                accentColor = cs.primary,
                surfaceBackground = panelBg,
            )
            assertTrue(
                "Split host divider contrast < 3.0:1 for ${targetPalette.key}",
                ColorContrast.contrastRatio(tactical.divider, panelBg) >= ColorContrast.WCAG_AA_CHROME,
            )
            assertTrue(
                "Split host icon tint contrast < 4.5:1 for ${targetPalette.key}",
                ColorContrast.contrastRatio(tactical.labelColor, panelBg) >= ColorContrast.WCAG_AA_TEXT,
            )

            // Expanded WIDE_HORIZONTAL
            composeRule.runOnUiThread {
                palette = targetPalette
                layout = LayoutPacks.CYBERPUNK
                splitMode = SplitCockpitMode.WIDE_HORIZONTAL
                sidePaneVisible = true
            }
            pumpFrames()
            val _ = composeRule.onNodeWithTag("non_world_split_host").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("non_world_split_primary_pane").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("non_world_split_secondary_pane").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            pumpFrames()
            expectedClicks++
            assertEquals(expectedClicks, toggleClicks)

            // Collapsed WIDE_HORIZONTAL mounts 48dp sidePaneToggleRail
            composeRule.runOnUiThread { sidePaneVisible = false }
            pumpFrames()
            val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle")
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            pumpFrames()
            expectedClicks++
            assertEquals(expectedClicks, toggleClicks)

            // Expanded TABLETOP mounts hinge spacer
            composeRule.runOnUiThread {
                splitMode = SplitCockpitMode.TABLETOP
                sidePaneVisible = true
            }
            pumpFrames()
            val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()

            // Collapsed TABLETOP mounts 48dp sidePaneToggleBar
            composeRule.runOnUiThread { sidePaneVisible = false }
            pumpFrames()
            val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            pumpFrames()
            expectedClicks++
            assertEquals(expectedClicks, toggleClicks)
        }
    }

    @Test
    fun commandPaletteRowsHonorCyberpunkBadgeShapeAndTouchTargetsAcrossPalettes() {
        val policy = McpPolicyController()
        var palette by mutableStateOf(cyberpunkTestPalettes.first())
        var startedRoutineId: String? = null

        for (targetPalette in cyberpunkTestPalettes) {
            val cs = buildLinkpointColorScheme(targetPalette, LayoutPacks.CYBERPUNK)
            val look = LookResolver.resolve(
                LayoutPacks.CYBERPUNK,
                cs,
                buildLinkpointExtraColors(targetPalette, LayoutPacks.CYBERPUNK),
            )
            assertTrue(
                "CYBERPUNK badgeShape must be CutCornerShape for ${targetPalette.key}, got ${look.badgeShape}",
                look.badgeShape is CutCornerShape,
            )
        }

        composeRule.setContent {
            val perms by policy.permissions.collectAsStateWithLifecycle()
            val killed by policy.killSwitchEngaged.collectAsStateWithLifecycle()
            val pending by policy.pendingApprovals.collectAsStateWithLifecycle()
            LinkpointTheme(palette = palette, layout = LayoutPacks.CYBERPUNK) {
                CommandPaletteSheetContent(
                    routines = BuiltInRoutines.ALL,
                    toolPermissions = perms,
                    killSwitchEngaged = killed,
                    pendingApprovals = pending,
                    recentIds = emptyList(),
                    canUndo = false,
                    dictationController = null,
                    onExecuteTool = { _, _ -> McpExecutionResult(text = "ok") },
                    onStartRoutine = {
                        startedRoutineId = it.id
                        QuickRoutineStartResult.Started
                    },
                    onDispatchShortcut = {},
                    onRecordRecent = {},
                    onResolveApproval = { _, _ -> },
                    onUndo = {},
                    onDismissSheet = {},
                )
            }
        }

        val firstRoutineId = BuiltInRoutines.ALL.first().id
        val firstRoutineEntryId = "routine:$firstRoutineId"
        for (targetPalette in cyberpunkTestPalettes) {
            composeRule.runOnIdle {
                startedRoutineId = null
                palette = targetPalette
            }
            composeRule.waitForIdle()
            val row = composeRule.onNodeWithTag("command_palette_row_$firstRoutineEntryId")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(56.dp)
            val _ = composeRule.onNodeWithTag(
                "command_palette_run_$firstRoutineEntryId",
                useUnmergedTree = true,
            )
                .assertIsDisplayed()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
            val _ = row.performClick()
            composeRule.waitForIdle()
            assertEquals(
                "Routine run callback must fire for ${targetPalette.key}",
                firstRoutineId,
                startedRoutineId,
            )
        }
    }

    @Test
    fun unifiedChromeSurfaceFramingSpecAndModifierSupportCyberpunkAndStargateAcrossPalettes() {
        val sampleBorder = BorderStroke(1.25.dp, Color(0xFF00F0FF))
        for (palette in Palettes.ALL) {
            val cyberCs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
            val cyberLp = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK)
            val cyberLook = LookResolver.resolve(LayoutPacks.CYBERPUNK, cyberCs, cyberLp)

            val containers = listOf(
                "parcelAudioBar(surfaceContainerLow)" to cyberCs.surfaceContainerLow,
                "chatComposer(surfaceContainerLow)" to cyberCs.surfaceContainerLow,
                "snackbar(inverseSurface)" to cyberCs.inverseSurface,
            )
            for ((label, bg) in containers) {
                val opaqueBg = bg.copy(alpha = 1f)
                val showTopTicks = label != "snackbar(inverseSurface)"
                val spec = resolveChromeSurfaceFramingSpec(
                    pack = LayoutPacks.CYBERPUNK,
                    colorScheme = cyberCs,
                    containerColor = bg,
                    border = sampleBorder,
                    showChevronNotches = showTopTicks,
                    showTopEdgeTicks = showTopTicks,
                    highContrast = cyberLook.highContrast,
                )
                assertTrue("Expected isTacticalFrame=true for CYBERPUNK ${palette.key}/$label", spec.isTacticalFrame)
                assertEquals(SurfaceCornerFrame.CYBERPUNK_CORNER_TICKS, spec.surfaceCornerFrame)
                assertEquals(showTopTicks, spec.showTopEdgeTicks)
                assertEquals(
                    "Expected CYBERPUNK to preserve fallback surfaceBorder for ${palette.key}/$label",
                    sampleBorder,
                    spec.surfaceBorder,
                )
                val dividerColor = requireNotNull(spec.dividerColor) {
                    "Expected non-null dividerColor for CYBERPUNK ${palette.key}/$label"
                }
                assertTrue(
                    "CYBERPUNK divider contrast < 3.0:1 for ${palette.key}/$label",
                    ColorContrast.contrastRatio(dividerColor, opaqueBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                val cyberColors = requireNotNull(spec.cyberpunkTacticalColors) {
                    "Expected non-null cyberpunkTacticalColors for ${palette.key}/$label"
                }
                assertTrue(
                    "CYBERPUNK border contrast < 3.0:1 for ${palette.key}/$label",
                    ColorContrast.contrastRatio(cyberColors.border, opaqueBg) >= ColorContrast.WCAG_AA_CHROME,
                )
                assertTrue(
                    "CYBERPUNK tick contrast < 3.0:1 for ${palette.key}/$label",
                    ColorContrast.contrastRatio(cyberColors.tick, opaqueBg) >= ColorContrast.WCAG_AA_CHROME,
                )

                val framedModifier = Modifier.chromeSurfaceFrame(
                    pack = LayoutPacks.CYBERPUNK,
                    colorScheme = cyberCs,
                    containerColor = bg,
                    showChevronNotches = showTopTicks,
                    showTopEdgeTicks = showTopTicks,
                    includeCyberpunkCornerTicks = true,
                )
                assertNotEquals(
                    "Expected chromeSurfaceFrame to attach draw modifier for CYBERPUNK ${palette.key}/$label",
                    Modifier,
                    framedModifier,
                )
            }

            val cyberSnackbarStyle = resolveLinkpointSnackbarStyle(cyberLook, cyberCs, LayoutPacks.CYBERPUNK)
            assertNotNull(
                "CYBERPUNK LinkpointSnackbarStyle must preserve contrast-safe outer border (${palette.key})",
                cyberSnackbarStyle.border,
            )

            val stargateCs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
            val stargateSpec = resolveChromeSurfaceFramingSpec(
                pack = LayoutPacks.STARGATE,
                colorScheme = stargateCs,
                containerColor = stargateCs.surfaceContainerLow,
                border = sampleBorder,
                highContrast = false,
            )
            assertTrue("Expected isTacticalFrame=true for STARGATE ${palette.key}", stargateSpec.isTacticalFrame)
            assertNull(
                "Expected STARGATE to suppress outer Surface border (${palette.key})",
                stargateSpec.surfaceBorder,
            )
            val stargateDivider = requireNotNull(stargateSpec.dividerColor) {
                "Expected non-null dividerColor for STARGATE ${palette.key}"
            }
            assertTrue(
                "STARGATE divider contrast < 3.0:1 for ${palette.key}",
                ColorContrast.contrastRatio(stargateDivider, stargateCs.surfaceContainerLow.copy(alpha = 1f)) >=
                    ColorContrast.WCAG_AA_CHROME,
            )
            assertNotEquals(
                "Expected chromeSurfaceFrame to attach draw modifier for STARGATE ${palette.key}",
                Modifier,
                Modifier.chromeSurfaceFrame(
                    pack = LayoutPacks.STARGATE,
                    colorScheme = stargateCs,
                    containerColor = stargateCs.surfaceContainerLow,
                    includeCyberpunkCornerTicks = true,
                ),
            )
        }

        val testPalette = cyberpunkTestPalettes.first()
        val nonTacticalPacks = listOf(
            LayoutPacks.DEFAULT,
            LayoutPacks.PIP_BOY,
            LayoutPacks.ORBITAL,
            LayoutPacks.METRO,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.LIQUID_GLASS,
        )
        for (pack in nonTacticalPacks) {
            val cs = buildLinkpointColorScheme(testPalette, pack)
            val spec = resolveChromeSurfaceFramingSpec(
                pack = pack,
                colorScheme = cs,
                containerColor = cs.surfaceContainerLow,
                border = sampleBorder,
                highContrast = false,
            )
            assertFalse("Expected isTacticalFrame=false for ${pack.key}", spec.isTacticalFrame)
            assertNull("Expected null dividerColor for ${pack.key}", spec.dividerColor)
            assertEquals("Expected preserved surfaceBorder for ${pack.key}", sampleBorder, spec.surfaceBorder)
            val baseModifier = Modifier
            if (pack == LayoutPacks.PIP_BOY) {
                assertNotEquals(
                    "Expected chromeSurfaceFrame to attach Pip-Boy CRT brackets by default for ${pack.key}",
                    baseModifier,
                    baseModifier.chromeSurfaceFrame(
                        pack = pack,
                        colorScheme = cs,
                        containerColor = cs.surfaceContainerLow,
                        includeCyberpunkCornerTicks = true,
                    ),
                )
                assertSame(
                    "Expected chromeSurfaceFrame to be a no-op for ${pack.key} when includePipBoyBrackets=false",
                    baseModifier,
                    baseModifier.chromeSurfaceFrame(
                        pack = pack,
                        colorScheme = cs,
                        containerColor = cs.surfaceContainerLow,
                        includePipBoyBrackets = false,
                        includeCyberpunkCornerTicks = true,
                    ),
                )
            } else {
                assertSame(
                    "Expected chromeSurfaceFrame to be a no-op for ${pack.key}",
                    baseModifier,
                    baseModifier.chromeSurfaceFrame(
                        pack = pack,
                        colorScheme = cs,
                        containerColor = cs.surfaceContainerLow,
                        includeCyberpunkCornerTicks = true,
                    ),
                )
            }
        }
    }

    @Test
    fun parcelAudioBarChatComposerAndSnackbarRenderCyberpunkFramingAndPreserveSiblingPacks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var palette by mutableStateOf(cyberpunkTestPalettes.first())
        var layout by mutableStateOf(LayoutPacks.CYBERPUNK)
        val snackbarHostState = SnackbarHostState()
        val audioState = ParcelAudioState(
            activeMusicUrl = "https://radio.example.com/nightcity",
            music = StreamStatus.PLAYING,
            musicMeta = StreamMeta(nowPlaying = "Neon Overdrive", station = "Night City FM"),
        )
        val audioSettings = AudioSettings(musicOn = true, musicVolume = 0.7f)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = layout) {
                LaunchedEffect(Unit) {
                    val _ = snackbarHostState.showSnackbar(
                        message = "Cyberdeck link synced",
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

        val packs = listOf(
            LayoutPacks.CYBERPUNK,
            LayoutPacks.STARGATE,
            LayoutPacks.PIP_BOY,
            LayoutPacks.MAC_AQUA,
            LayoutPacks.LIQUID_GLASS,
            LayoutPacks.DEFAULT,
        )
        for (targetPalette in cyberpunkTestPalettes) {
            for (targetPack in packs) {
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
    fun cyberpunkTacticalFramingHonorsHighContrastOverrideAcrossPalettes() {
        var observedHighContrast = false
        var observedTextFloor = 0.0
        var observedChromeFloor = 0.0
        val policy = McpPolicyController()

        composeRule.setContent {
            val perms by policy.permissions.collectAsStateWithLifecycle()
            val killed by policy.killSwitchEngaged.collectAsStateWithLifecycle()
            val pending by policy.pendingApprovals.collectAsStateWithLifecycle()
            LinkpointTheme(
                palette = Palettes.byKey("paper"),
                layout = LayoutPacks.CYBERPUNK,
                highContrastOverride = true,
            ) {
                val look = LocalLinkpointLook.current
                observedHighContrast = look.highContrast
                observedTextFloor = look.textFloor
                observedChromeFloor = look.chromeFloor
                CommandPaletteSheetContent(
                    routines = BuiltInRoutines.ALL,
                    toolPermissions = perms,
                    killSwitchEngaged = killed,
                    pendingApprovals = pending,
                    recentIds = emptyList(),
                    canUndo = false,
                    dictationController = null,
                    onExecuteTool = { _, _ -> McpExecutionResult(text = "ok") },
                    onStartRoutine = { QuickRoutineStartResult.Started },
                    onDispatchShortcut = {},
                    onRecordRecent = {},
                    onResolveApproval = { _, _ -> },
                    onUndo = {},
                    onDismissSheet = {},
                )
            }
        }

        composeRule.waitForIdle()
        assertTrue("High-contrast override must propagate to LocalLinkpointLook", observedHighContrast)
        assertEquals(ColorContrast.WCAG_HIGH_CONTRAST_TEXT, observedTextFloor, 0.0)
        assertEquals(ColorContrast.WCAG_HIGH_CONTRAST_CHROME, observedChromeFloor, 0.0)
        val firstRoutineEntryId = "routine:${BuiltInRoutines.ALL.first().id}"
        val _ = composeRule.onNodeWithTag("command_palette_row_$firstRoutineEntryId")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(56.dp)
    }

    @Test
    fun cyberpunkSnackbarAndChromeFramingEnforceHighContrastFloorsAcrossAllPalettes() {
        assertEquals(64, Palettes.ALL.size)
        val highContrastModes = listOf(
            "HIGH_CONTRAST" to LayoutPacks.CYBERPUNK,
            "OLED_VOID_HIGH_CONTRAST" to LayoutPacks.CYBERPUNK.copy(useVoidBackground = true),
        )
        val sampleBorder = BorderStroke(2.dp, Color(0xFF00F0FF))

        for ((modeName, cyberPack) in highContrastModes) {
            for (palette in Palettes.ALL) {
                val id = "$modeName/${palette.key}"
                val cs = buildLinkpointColorScheme(palette, cyberPack, highContrast = true)
                val lp = buildLinkpointExtraColors(
                    palette = palette,
                    layout = cyberPack,
                    scheme = cs,
                    highContrast = true,
                )
                val look = LookResolver.resolve(cyberPack, cs, lp, highContrast = true)

                assertTrue("$id must enable highContrast on ResolvedLook", look.highContrast)
                assertEquals("$id textFloor must be 7.0:1", ColorContrast.WCAG_HIGH_CONTRAST_TEXT, look.textFloor, 0.0)
                assertEquals("$id chromeFloor must be 4.5:1", ColorContrast.WCAG_HIGH_CONTRAST_CHROME, look.chromeFloor, 0.0)

                val snackbarStyle = resolveLinkpointSnackbarStyle(look, cs, cyberPack)
                val snackbarBg = snackbarStyle.containerColor.copy(alpha = 1f)
                assertTrue(
                    "$id snackbar contentColor contrast < ${look.textFloor}:1",
                    ColorContrast.contrastRatio(snackbarStyle.contentColor, snackbarBg) >= look.textFloor,
                )
                assertTrue(
                    "$id snackbar actionContentColor contrast < ${look.textFloor}:1",
                    ColorContrast.contrastRatio(snackbarStyle.actionContentColor, snackbarBg) >= look.textFloor,
                )
                val snackbarBorder = requireNotNull(snackbarStyle.border) {
                    "$id snackbar border must be non-null in High Contrast"
                }
                val snackbarBorderColor = (snackbarBorder.brush as SolidColor).value
                assertTrue(
                    "$id snackbar border contrast < ${look.chromeFloor}:1",
                    ColorContrast.contrastRatio(snackbarBorderColor, snackbarBg) >= look.chromeFloor,
                )

                val containers = listOf(
                    "chatComposer(surfaceContainerLow)" to cs.surfaceContainerLow,
                    "snackbar(inverseSurface)" to cs.inverseSurface,
                )
                for ((label, bg) in containers) {
                    val opaqueBg = bg.copy(alpha = 1f)
                    val showTopTicks = label != "snackbar(inverseSurface)"
                    val spec = resolveChromeSurfaceFramingSpec(
                        pack = cyberPack,
                        colorScheme = cs,
                        containerColor = bg,
                        border = sampleBorder,
                        showChevronNotches = showTopTicks,
                        showTopEdgeTicks = showTopTicks,
                        highContrast = look.highContrast,
                    )
                    val dividerColor = requireNotNull(spec.dividerColor) {
                        "$id/$label dividerColor must be non-null"
                    }
                    assertTrue(
                        "$id/$label divider contrast < ${look.chromeFloor}:1",
                        ColorContrast.contrastRatio(dividerColor, opaqueBg) >= look.chromeFloor,
                    )
                    val cyberColors = requireNotNull(spec.cyberpunkTacticalColors) {
                        "$id/$label cyberpunkTacticalColors must be non-null"
                    }
                    assertTrue(
                        "$id/$label tactical border contrast < ${look.chromeFloor}:1",
                        ColorContrast.contrastRatio(cyberColors.border, opaqueBg) >= look.chromeFloor,
                    )
                    assertTrue(
                        "$id/$label tactical tick contrast < ${look.chromeFloor}:1",
                        ColorContrast.contrastRatio(cyberColors.tick, opaqueBg) >= look.chromeFloor,
                    )
                }
            }
        }
    }

    @Test
    fun cyberpunkMoreHubTileAndAppearanceLivePreviewCardAlignChamferCutsWithClippedShapes() {
        val palette = Palettes.byKey("vaporwave")
        var activeLayout by mutableStateOf(LayoutPacks.CYBERPUNK)
        var highContrast by mutableStateOf(false)
        var capturedTileShape: Shape? = null
        var capturedCardShape: Shape? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = activeLayout,
                highContrastOverride = highContrast,
            ) {
                val look = LocalLinkpointLook.current
                capturedTileShape = look.tileShape
                capturedCardShape = look.cardShape
                val hubChrome = resolveMoreHubChromeConfig(
                    layout = activeLayout,
                    look = look,
                    glassEnabled = false,
                )
                androidx.compose.foundation.layout.Column {
                    MoreProfileCard(
                        accountLabel = "Test Resident",
                        presenceStatus = PresenceStatus.ONLINE,
                        layout = activeLayout,
                        look = look,
                        hubChrome = hubChrome,
                        glassEnabled = false,
                        onClick = {},
                    )
                    MoreHubTile(
                        tile = MoreHubTileModel(
                            testTag = "cyberpunk_hub_tile_chamfer_test",
                            title = "Inventory",
                            subtitle = "Items & outfits",
                            icon = LinkpointIcons.Inventory.Object,
                            onClick = {},
                        ),
                        layout = activeLayout,
                        look = look,
                        hubChrome = hubChrome,
                        tileShape = look.tileShape,
                        tileSurfaceColor = look.tileSurface,
                        profileAndTileBorder = look.cardBorder,
                        isFrosted = false,
                    )
                    LiveDesignPreviewCard(
                        activeLayout = activeLayout,
                        activePalette = palette,
                        crtEffectsEnabled = false,
                        glassEffectsEnabled = false,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("more_item_my_profile").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("cyberpunk_hub_tile_chamfer_test").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()

        val density = Density(1f)
        val sampleSize = Size(100f, 100f)
        assertEquals(8.dp, resolveChamferCutSize(LayoutPacks.CYBERPUNK, ChamferSurfaceRole.TILE))
        assertEquals(8.dp, resolveChamferCutSize(LayoutPacks.CYBERPUNK, ChamferSurfaceRole.CARD))
        assertEquals(8.dp, resolveMoreProfileCardChamferSize(LayoutPacks.CYBERPUNK))
        assertEquals(8f, (capturedTileShape as CutCornerShape).topEnd.toPx(sampleSize, density), 0.001f)
        assertEquals(8f, (capturedCardShape as CutCornerShape).topEnd.toPx(sampleSize, density), 0.001f)
        assertEquals(
            resolveMoreProfileCardChamferSize(LayoutPacks.CYBERPUNK).value,
            (capturedCardShape as CutCornerShape).topEnd.toPx(sampleSize, density),
            0.001f,
        )

        composeRule.runOnUiThread { highContrast = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("more_item_my_profile").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()
        assertEquals(
            resolveMoreProfileCardChamferSize(LayoutPacks.CYBERPUNK).value,
            (capturedCardShape as CutCornerShape).topEnd.toPx(sampleSize, density),
            0.001f,
        )

        composeRule.runOnUiThread {
            highContrast = false
            activeLayout = LayoutPacks.STARGATE
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("more_item_my_profile").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("cyberpunk_hub_tile_chamfer_test").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("appearance_live_preview_card").assertIsDisplayed()
        assertEquals(5.dp, resolveChamferCutSize(LayoutPacks.STARGATE, ChamferSurfaceRole.TILE))
        assertEquals(6.dp, resolveChamferCutSize(LayoutPacks.STARGATE, ChamferSurfaceRole.CARD))
        assertEquals(6.dp, resolveMoreProfileCardChamferSize(LayoutPacks.STARGATE))
        assertEquals(5f, (capturedTileShape as CutCornerShape).topEnd.toPx(sampleSize, density), 0.001f)
        assertEquals(6f, (capturedCardShape as CutCornerShape).topEnd.toPx(sampleSize, density), 0.001f)
        assertEquals(
            resolveMoreProfileCardChamferSize(LayoutPacks.STARGATE).value,
            (capturedCardShape as CutCornerShape).topEnd.toPx(sampleSize, density),
            0.001f,
        )
    }

    @Test
    fun cyberpunkTouchCockpitHeaderAndSnapDeflectionEnforceHighContrast2DpStrokeFloor() {
        val palette = Palettes.byKey("vaporwave")
        val cs = buildLinkpointColorScheme(palette, LayoutPacks.CYBERPUNK)
        val lp = buildLinkpointExtraColors(palette, LayoutPacks.CYBERPUNK)
        val standardLook = LookResolver.resolve(LayoutPacks.CYBERPUNK, cs, lp, highContrast = false)
        val highContrastLook = LookResolver.resolve(LayoutPacks.CYBERPUNK, cs, lp, highContrast = true)
        val wideCustomPack = LayoutPacks.CYBERPUNK.copy(borderWidth = 3.dp)
        val wideCustomLook = LookResolver.resolve(
            wideCustomPack,
            buildLinkpointColorScheme(palette, wideCustomPack),
            buildLinkpointExtraColors(palette, wideCustomPack),
            highContrast = false,
        )

        assertEquals(1.5.dp, standardLook.cornerTickStrokeWidth(baseWidth = 1.5.dp))
        assertEquals(2.dp, highContrastLook.cornerTickStrokeWidth(baseWidth = 1.5.dp))
        assertEquals(3.dp, wideCustomLook.cornerTickStrokeWidth(baseWidth = 1.5.dp))

        assertEquals(1.25.dp, resolveHud2dSnapDeflectionRawCellStrokeWidth(highContrast = false))
        assertEquals(2.dp, resolveHud2dSnapDeflectionRawCellStrokeWidth(highContrast = true))
        assertEquals(1.5.dp, resolveHud2dSnapDeflectionConnectorStrokeWidth(highContrast = false))
        assertEquals(2.dp, resolveHud2dSnapDeflectionConnectorStrokeWidth(highContrast = true))

        val cameraRig = CameraRig()
        var highContrast by mutableStateOf(false)
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 1,
            activeDisplayName = "Night City Deck Display",
            activeDisplayWidthPx = 1920,
            activeDisplayHeightPx = 1080,
            externalSurfaceReady = true,
        )
        val deflectedGuide = Hud2dActiveDragGuide(
            clusterId = Hud2dClusterId.MOVEMENT_PAD,
            snappedPosition = Hud2dClusterPosition(x = 0.25f, y = 0.75f),
            previewBounds = HudRect(left = 96f, top = 220f, right = 180f, bottom = 304f),
            wasDeflected = true,
            rawBounds = HudRect(left = 40f, top = 160f, right = 124f, bottom = 244f),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.CYBERPUNK,
                highContrastOverride = highContrast,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    WorldTouchCockpit(
                        presentationState = presentationState,
                        cameraRig = cameraRig,
                        bodyYawRadiansProvider = { 0f },
                        onToggleShowWornHuds = {},
                        onExitTheaterMode = {},
                        chatContent = { Text("Chat") },
                        radarContent = { Text("Radar") },
                        inventoryContent = { Text("Inventory") },
                        phototoolsContent = { Text("Phototools") },
                    )
                    Hud2dSnapGridOverlay(
                        layoutSettings = HudOverlayLayoutSettings(),
                        activeDragGuide = deflectedGuide,
                    )
                }
            }
        }

        for (hc in listOf(false, true)) {
            composeRule.runOnIdle { highContrast = hc }
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("world_touch_cockpit").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("world_hud_2d_snap_grid_guide").assertIsDisplayed()
        }
    }
}
