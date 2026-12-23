package app.linkpoint.viewer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.ui.components.stargateTacticalColors
import app.linkpoint.viewer.world.ExternalPresentationState
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.math.PI

/**
 * Behavioral Robolectric Compose UI and WCAG 2.2 AA contrast tests for Stargate Command
 * tactical framing across all 6 overlay, drawer, chat bar, cockpit, and split-host surfaces.
 */
@RunWith(RobolectricTestRunner::class)
class StargateTacticalFramingComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun stargateTacticalColorsAndRadarChevronsMeetWcagAaAcrossAllLightAndDarkPalettes() {
        assertTrue("Expected both light and dark palettes", Palettes.ALL.any { it.light } && Palettes.ALL.any { !it.light })
        for (palette in Palettes.ALL) {
            val cs = buildLinkpointColorScheme(palette, LayoutPacks.STARGATE)
            val lp = buildLinkpointExtraColors(palette, LayoutPacks.STARGATE)
            val look = LookResolver.resolve(LayoutPacks.STARGATE, cs, lp)

            for (bg in listOf(cs.surfaceContainerLow, cs.background, look.panelSurface)) {
                val opaqueBg = bg.copy(alpha = 1f)
                val tactical = stargateTacticalColors(
                    colorScheme = cs,
                    accentColor = cs.primary,
                    surfaceBackground = opaqueBg,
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
    fun worldChatBarRendersStargateFramingAndPreservesTouchTargets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var layout by mutableStateOf(LayoutPacks.STARGATE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                WorldChatBar(
                    host = app.host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                )
            }
        }

        val _ = composeRule.onNodeWithTag("world_chat_stargate_chevron_accent").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_chat_history_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        composeRule.runOnUiThread { layout = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_chat_stargate_chevron_accent").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_chat_input").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_chat_history_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun adaptiveNonWorldSplitHostRendersStargateRailAndHingeFramingWith48dpTarget() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var splitMode by mutableStateOf(SplitCockpitMode.WIDE_HORIZONTAL)
        var toggleClicks = 0

        fun pumpFrames() {
            repeat(4) {
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                composeRule.mainClock.advanceTimeByFrame()
            }
        }

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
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
                        sidePaneVisible = true,
                        onToggleSidePaneVisible = { toggleClicks++ },
                    ) {
                        Text("Primary Pane")
                    }
                }
            }
        }
        pumpFrames()

        val _ = composeRule.onNodeWithTag("non_world_split_host").assertIsDisplayed()
        val accentBounds = composeRule.onNodeWithTag("non_world_split_stargate_chevron_accent", useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot
        assertTrue("Expected non_world_split_stargate_chevron_accent visible bounds, got $accentBounds", accentBounds.width > 0f && accentBounds.height > 0f)
        val toggleNode = composeRule.onNodeWithTag("non_world_side_pane_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
        val _ = toggleNode.performClick()
        pumpFrames()
        assertEquals(1, toggleClicks)

        // Tabletop hinge spacer renders Stargate chevron accent
        composeRule.runOnUiThread { splitMode = SplitCockpitMode.TABLETOP }
        pumpFrames()
        val _ = composeRule.onNodeWithTag("posture_hinge_spacer").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("non_world_split_hinge_stargate_chevron_accent").assertIsDisplayed()

        // Non-Stargate pack omits Stargate chevron accents while keeping split host & toggle intact
        composeRule.runOnUiThread {
            layout = LayoutPacks.DEFAULT
            splitMode = SplitCockpitMode.WIDE_HORIZONTAL
        }
        pumpFrames()
        composeRule.onNodeWithTag("non_world_split_stargate_chevron_accent").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("non_world_side_pane_toggle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
    }

    @Test
    fun soundRadarOverlayPreservesFootprintAndTouchPassthroughInStargateAndDefaultPacks() {
        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var viewportClicks = 0
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "voice:1",
                    kind = SoundRadarBlipKind.VOICE,
                    azimuthRad = 0f,
                    elevationRad = (PI / 3.0).toFloat(),
                    distanceMeters = 6f,
                    intensity = 0.85f,
                    label = "SG-1",
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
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

        val _ = composeRule.onNodeWithTag(SOUND_RADAR_OVERLAY_TEST_TAG).assertIsDisplayed()
        val stargateBounds = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val _ = composeRule.onNodeWithTag("stargate_underlying_viewport").performClick()
        assertEquals(1, viewportClicks)

        composeRule.runOnUiThread { layout = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        val defaultBounds = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG)
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals("Outer radar footprint width must match across packs", defaultBounds.width, stargateBounds.width)
        assertEquals("Outer radar footprint height must match across packs", defaultBounds.height, stargateBounds.height)
    }

    @Test
    fun placesDrawerRendersStargateChevronAccentAndPreservesCloseTarget() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var layout by mutableStateOf(LayoutPacks.STARGATE)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                Box(modifier = Modifier.fillMaxSize()) {
                    PlacesDrawer(
                        host = app.host,
                        onDismiss = {},
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("places_drawer_stargate_chevron_accent").assertIsDisplayed()
        val _ = composeRule.onNodeWithContentDescription("Close Places")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)

        composeRule.runOnUiThread { layout = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("places_drawer_stargate_chevron_accent").assertDoesNotExist()
        val _ = composeRule.onNodeWithContentDescription("Close Places")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
    }

    @Test
    fun worldPerformanceOverlayRendersStargateAccentWithinWidthBounds() {
        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var closeClicks = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
                WorldPerformanceMonitorOverlay(
                    stats = WorldStats(fps = 60, targetFps = 60, frameTimeMs = 16.6f),
                    vramBudgetMb = 512,
                    preloadTelemetry = PredictivePreloadTelemetry(),
                    diagnosticHudEnabled = false,
                    onDisableOverlay = { closeClicks++ },
                )
            }
        }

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
        val _ = composeRule.onNodeWithTag("world_perf_overlay_stargate_chevron_accent").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_perf_overlay_close_button")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, closeClicks)

        composeRule.runOnUiThread { layout = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_perf_overlay_stargate_chevron_accent").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_performance_monitor_overlay").assertIsDisplayed()
    }

    @Test
    fun worldTouchCockpitRendersStargateHeaderFramingAndPreservesExitTarget() {
        val cameraRig = CameraRig()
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
            LinkpointTheme(palette = Palettes.ALL.first(), layout = layout) {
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

        val _ = composeRule.onNodeWithTag("world_touch_cockpit").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_stargate_chevron_accent").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_display_info").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_exit_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, exitClicks)

        composeRule.runOnUiThread { layout = LayoutPacks.DEFAULT }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_touch_cockpit_stargate_chevron_accent").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit").assertIsDisplayed()
    }

    @Test
    fun nearbyChatToastOverlayRendersStargateFramingAndPreserves48dpTouchTarget() {
        var layout by mutableStateOf(LayoutPacks.STARGATE)
        var toastClicks = 0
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
                val look = LocalLinkpointLook.current
                NearbyChatOverlayStripForTest(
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
        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = stargatePack) {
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
        val _ = composeRule.onNodeWithTag("more_menu_list")
            .performScrollToNode(hasTestTag("more_item_settings"))
        val _ = composeRule.onNodeWithTag("more_item_settings")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(64.dp)
    }
}
