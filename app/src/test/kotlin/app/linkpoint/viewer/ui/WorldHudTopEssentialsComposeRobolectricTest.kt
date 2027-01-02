package app.linkpoint.viewer.ui

import android.content.res.Configuration
import android.view.View
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ScriptControlState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VideoRecordingPolicy
import app.linkpoint.core.scene.WorldBeacon
import app.linkpoint.viewer.LinkpointApp
import app.linkpoint.viewer.ParcelVenueLocation
import app.linkpoint.viewer.SpatialTargetSource
import app.linkpoint.viewer.SpatialWayfindingTarget
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.WayfindingGuidanceState
import app.linkpoint.viewer.clockDisplayMode
import app.linkpoint.viewer.data.ClockDisplayMode
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.setClockDisplayMode
import app.linkpoint.viewer.theme.DensityProfile
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.ui.poser.LiveFacePuppeteerState
import app.linkpoint.viewer.world.CustomSnapshotSize
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.GyroCameraController
import app.linkpoint.viewer.world.RenderBackendStatus
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.SnapshotFormat
import app.linkpoint.viewer.world.SnapshotResolution
import app.linkpoint.viewer.world.VideoAudioMode
import app.linkpoint.viewer.world.VideoResolution
import app.linkpoint.viewer.world.WorldRenderEngine
import app.linkpoint.viewer.xr.HandheldGyroViewfinderController
import app.linkpoint.viewer.xr.OpenXrSessionManager
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Behavioral Compose Robolectric layout contract tests for [WorldHudTopEssentialsChips].
 *
 * Measures actual rendered height, row count, visible chip count, >= 48dp touch targets, and
 * phone chrome budget across phone and tablet viewports so any future unconditional chip addition
 * that wraps the idle bar or breaches the 15% phone chrome budget fails automatically.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorldHudTopEssentialsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: LinkpointApp
    private lateinit var host: ViewerHost
    private lateinit var renderer: WorldRenderEngine

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        host = ViewerHost(app)
        renderer = FakeWorldRenderEngine(backend = RenderEngineBackend.FILAMENT)
    }

    @After
    fun tearDown() {
        host.close()
    }

    private data class ViewportSpec(
        val widthDp: Float,
        val heightDp: Float,
        val isTablet: Boolean,
    )

    @Test
    fun idleTopEssentialsBarStaysSingleRow48dpWithExactRegistryChipsAcrossPhoneAndTabletViewports() {
        host.parcelVenueProfileController.onLocationChanged(
            ParcelVenueLocation(
                gridScope = host.activeGridCacheKey.value,
                regionHandle = 123_456L,
                regionName = "Sandbox Island",
                parcel = ParcelInfo(
                    localId = 7,
                    name = "Unprofiled Landing",
                    description = "",
                    areaSqm = 2048,
                    ownerId = null,
                    maxPrims = 1000,
                    totalPrims = 250,
                    musicUrl = "",
                    mediaUrl = "",
                    parcelId = UUID.fromString("11111111-2222-3333-4444-555555555555"),
                ),
                isConnected = true,
            ),
        )
        val viewports = listOf(
            ViewportSpec(360f, 800f, isTablet = false),
            ViewportSpec(390f, 844f, isTablet = false),
            ViewportSpec(800f, 360f, isTablet = false),
            ViewportSpec(844f, 390f, isTablet = false),
            ViewportSpec(800f, 1280f, isTablet = true),
            ViewportSpec(1280f, 800f, isTablet = true),
        )
        val densityPacks = listOf(
            DensityProfile.COMPACT to LayoutPacks.DEFAULT.copy(
                key = "hud_test_compact",
                densityProfile = DensityProfile.COMPACT,
            ),
            DensityProfile.STANDARD to LayoutPacks.DEFAULT.copy(
                key = "hud_test_standard",
                densityProfile = DensityProfile.STANDARD,
            ),
            DensityProfile.COMFORTABLE to LayoutPacks.M3_EXPRESSIVE,
        )
        var currentViewport by mutableStateOf(viewports.first())
        var currentDensityPack by mutableStateOf(densityPacks.first())

        composeRule.setContent {
            val (densityProfile, layoutPack) = currentDensityPack
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = layoutPack,
            ) {
                val worldState = rememberTestWorldScreenState(
                    app = app,
                    host = host,
                    renderer = renderer,
                )
                val vp = currentViewport
                val topSlots = WorldHudSlotLayout.solveTopSlots(
                    viewportWidthDp = vp.widthDp,
                    viewportHeightDp = vp.heightDp,
                    densityProfile = densityProfile,
                )
                val topStartBounds = requireNotNull(topSlots.topStartBounds)
                val availableWidth = topStartBounds.width.dp
                val insets = resolveTopEssentialsContainerInsets(densityTokens = LocalLinkpointDensity.current)
                val metrics = remember(vp, densityProfile) {
                    createTestMetrics(
                        widthDp = vp.widthDp.dp,
                        heightDp = vp.heightDp.dp,
                        isTablet = vp.isTablet,
                        topStartAvailableWidth = availableWidth,
                    )
                }
                Box(
                    modifier = Modifier
                        .padding(start = insets.startPadding, top = insets.topPadding)
                        .width(availableWidth),
                ) {
                    with(worldState) {
                        WorldHudTopEssentialsChips(metrics = metrics)
                    }
                }
            }
        }

        val activeOnlyTags = listOf(
            "world_venue_profile_chip",
            "world_command_palette_chip",
            "world_target_picker_chip",
            "world_complexity_xray_chip",
            "world_live_face_chip",
        )

        for (densityEntry in densityPacks) {
            val densityProfile = densityEntry.first
            composeRule.runOnIdle { currentDensityPack = densityEntry }
            composeRule.waitForIdle()

            for (vp in viewports) {
                composeRule.runOnIdle { currentViewport = vp }
                composeRule.waitForIdle()
                val label = "${vp.widthDp.toInt()}x${vp.heightDp.toInt()}dp (tablet=${vp.isTablet}, density=$densityProfile)"

                assertEquals(
                    "isTabletHudViewport mismatch for $label",
                    vp.isTablet,
                    isTabletHudViewport(vp.widthDp.dp, vp.heightDp.dp),
                )

                val expectedChips = defaultTopEssentialsChips(isTabletViewport = vp.isTablet)
                val expectedCount = if (vp.isTablet) 5 else 3
                assertEquals("Expected $expectedCount default chips on $label", expectedCount, expectedChips.size)

                if (!vp.isTablet) {
                    composeRule.onNodeWithTag("world_audio_mute_chip").assertDoesNotExist()
                }
                for (hiddenTag in activeOnlyTags) {
                    composeRule.onNodeWithTag(hiddenTag).assertDoesNotExist()
                }

                val barBounds = composeRule.onNodeWithTag("world_top_essentials_bar")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertEquals(
                    "Rendered top essentials bar must be exactly one 48dp row on $label (measured=${barBounds.height})",
                    48f,
                    barBounds.height.value,
                    1.0f,
                )

                val chipBounds = expectedChips.map { chip ->
                    val node = composeRule.onNodeWithTag(chip.testTag)
                        .assertIsDisplayed()
                        .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
                        .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
                    chip.testTag to node.getUnclippedBoundsInRoot()
                }

                val rowTops = chipBounds.map { it.second.top.value }
                val distinctRows = rowTops.fold(mutableListOf<Float>()) { acc, y ->
                    if (acc.none { existing -> abs(existing - y) < 2f }) {
                        acc.add(y)
                    }
                    acc
                }
                assertEquals(
                    "All ${expectedChips.size} idle chips must sit on a single row on $label (tops=$rowTops)",
                    1,
                    distinctRows.size,
                )

                val topSlots = WorldHudSlotLayout.solveTopSlots(
                    viewportWidthDp = vp.widthDp,
                    viewportHeightDp = vp.heightDp,
                    densityProfile = densityProfile,
                )
                val availableWidthDp = requireNotNull(topSlots.topStartBounds).width
                val measuredContentWidthDp = chipBounds.maxOf { it.second.right.value } -
                    chipBounds.minOf { it.second.left.value }
                assertTrue(
                    "Rendered top essentials bar width (${measuredContentWidthDp}dp) must fit within available width (${availableWidthDp}dp) on $label",
                    measuredContentWidthDp <= availableWidthDp + 1f,
                )
                val widthDriftDp = abs(measuredContentWidthDp - topSlots.topStartContentWidthDp)
                assertTrue(
                    "Measured top essentials width (${measuredContentWidthDp}dp) drifted too far from slot solver " +
                        "(${topSlots.topStartContentWidthDp}dp, drift=${widthDriftDp}dp) on $label",
                    widthDriftDp <= 18f,
                )

                if ((vp.widthDp == 390f && vp.heightDp == 844f) || (vp.widthDp == 844f && vp.heightDp == 390f)) {
                    val measuredCoverage = computeMeasuredPhoneChromeCoverage(
                        viewportWidthDp = vp.widthDp,
                        viewportHeightDp = vp.heightDp,
                        measuredTopStartWidthDp = measuredContentWidthDp,
                        measuredTopStartHeightDp = barBounds.height.value,
                        densityProfile = densityProfile,
                    )
                    assertTrue(
                        "Phone HUD chrome using measured bar width & height on $label must stay <= 15.0%, got ${measuredCoverage * 100f}% " +
                            "(bar=${measuredContentWidthDp}dp x ${barBounds.height.value}dp)",
                        measuredCoverage <= 0.15f,
                    )
                }
            }
        }
    }

    @Test
    fun compactPhoneComfortableDensityAt130FontScaleStaysSingleRow48dp() {
        val viewports = listOf(
            ViewportSpec(360f, 800f, isTablet = false),
            ViewportSpec(800f, 360f, isTablet = false),
        )
        var currentViewport by mutableStateOf(viewports.first())

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = 1.3f)) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    val worldState = rememberTestWorldScreenState(
                        app = app,
                        host = host,
                        renderer = renderer,
                    )
                    val vp = currentViewport
                    val topSlots = WorldHudSlotLayout.solveTopSlots(
                        viewportWidthDp = vp.widthDp,
                        viewportHeightDp = vp.heightDp,
                        densityProfile = DensityProfile.COMFORTABLE,
                        fontScale = 1.3f,
                    )
                    val availableWidth = requireNotNull(topSlots.topStartBounds).width.dp
                    val metrics = remember(vp) {
                        createTestMetrics(
                            widthDp = vp.widthDp.dp,
                            heightDp = vp.heightDp.dp,
                            isTablet = false,
                            topStartAvailableWidth = availableWidth,
                        )
                    }
                    Box(modifier = Modifier.width(availableWidth)) {
                        with(worldState) {
                            WorldHudTopEssentialsChips(metrics = metrics)
                        }
                    }
                }
            }
        }

        val expectedChips = defaultTopEssentialsChips(isTabletViewport = false)
        for (vp in viewports) {
            composeRule.runOnIdle { currentViewport = vp }
            composeRule.waitForIdle()
            val label = "${vp.widthDp.toInt()}x${vp.heightDp.toInt()}dp (COMFORTABLE, 1.3x fontScale)"

            val barBounds = composeRule.onNodeWithTag("world_top_essentials_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertEquals(
                "Rendered top essentials bar must remain one 48dp row on $label (measured=${barBounds.height})",
                48f,
                barBounds.height.value,
                1.0f,
            )

            val rowTops = expectedChips.map { chip ->
                composeRule.onNodeWithTag(chip.testTag)
                    .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
                    .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
                    .getUnclippedBoundsInRoot()
                    .top
                    .value
            }
            val distinctRows = rowTops.fold(mutableListOf<Float>()) { acc, y ->
                if (acc.none { existing -> abs(existing - y) < 2f }) {
                    acc.add(y)
                }
                acc
            }
            assertEquals(
                "All idle chips must stay on a single row on $label (tops=$rowTops)",
                1,
                distinctRows.size,
            )
        }
    }

    @Test
    fun compact360dpPhoneWithGermanAndSpanishLabelsStaysSingleRow48dpUnderComfortableDensity() {
        val localeCases = listOf(
            Locale.GERMAN to "Werkzeuge",
            Locale.forLanguageTag("es") to "Herramientas",
        )
        var currentLocale by mutableStateOf(localeCases.first().first)

        composeRule.setContent {
            val baseContext = LocalContext.current
            val activityResultRegistryOwner = LocalActivityResultRegistryOwner.current
            val localizedContext = remember(baseContext, currentLocale) {
                val config = Configuration(baseContext.resources.configuration).apply {
                    setLocale(currentLocale)
                }
                baseContext.createConfigurationContext(config)
            }
            val providedLocals = buildList {
                add(LocalContext provides localizedContext)
                if (activityResultRegistryOwner != null) {
                    add(LocalActivityResultRegistryOwner provides activityResultRegistryOwner)
                }
            }.toTypedArray()
            CompositionLocalProvider(*providedLocals) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.M3_EXPRESSIVE,
                ) {
                    val worldState = rememberTestWorldScreenState(
                        app = app,
                        host = host,
                        renderer = renderer,
                    )
                    val topSlots = WorldHudSlotLayout.solveTopSlots(
                        viewportWidthDp = 360f,
                        viewportHeightDp = 800f,
                        densityProfile = DensityProfile.COMFORTABLE,
                    )
                    val availableWidth = requireNotNull(topSlots.topStartBounds).width.dp
                    val metrics = remember {
                        createTestMetrics(
                            widthDp = 360.dp,
                            heightDp = 800.dp,
                            isTablet = false,
                            topStartAvailableWidth = availableWidth,
                        )
                    }
                    Box(modifier = Modifier.width(availableWidth)) {
                        with(worldState) {
                            WorldHudTopEssentialsChips(metrics = metrics)
                        }
                    }
                }
            }
        }

        val expectedChips = defaultTopEssentialsChips(isTabletViewport = false)
        for ((locale, expectedToolsLabel) in localeCases) {
            composeRule.runOnIdle { currentLocale = locale }
            composeRule.waitForIdle()
            val label = "360x800dp (COMFORTABLE, locale=${locale.language}, tools=$expectedToolsLabel)"

            composeRule.onNodeWithText(expectedToolsLabel).assertExists()

            val barBounds = composeRule.onNodeWithTag("world_top_essentials_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertEquals(
                "Rendered top essentials bar must remain one 48dp row on $label (measured=${barBounds.height})",
                48f,
                barBounds.height.value,
                1.0f,
            )

            val rowTops = expectedChips.map { chip ->
                composeRule.onNodeWithTag(chip.testTag)
                    .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
                    .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
                    .getUnclippedBoundsInRoot()
                    .top
                    .value
            }
            val distinctRows = rowTops.fold(mutableListOf<Float>()) { acc, y ->
                if (acc.none { existing -> abs(existing - y) < 2f }) {
                    acc.add(y)
                }
                acc
            }
            assertEquals(
                "All idle chips must stay on a single row on $label (tops=$rowTops)",
                1,
                distinctRows.size,
            )
        }
    }

    @Test
    fun topOverlayContainerInsetsMatchSlotSolverAndClearanceAcrossDensityProfiles() {
        val densityPacks = listOf(
            DensityProfile.COMPACT to LayoutPacks.DEFAULT.copy(
                key = "hud_inset_compact",
                densityProfile = DensityProfile.COMPACT,
            ),
            DensityProfile.STANDARD to LayoutPacks.DEFAULT.copy(
                key = "hud_inset_standard",
                densityProfile = DensityProfile.STANDARD,
            ),
            DensityProfile.COMFORTABLE to LayoutPacks.M3_EXPRESSIVE,
        )
        var currentDensityPack by mutableStateOf(densityPacks.first())
        lateinit var worldState: WorldScreenState

        composeRule.setContent {
            val (densityProfile, layoutPack) = currentDensityPack
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = layoutPack,
            ) {
                worldState = rememberTestWorldScreenState(
                    app = app,
                    host = host,
                    renderer = renderer,
                )
                val topSlots = WorldHudSlotLayout.solveTopSlots(
                    viewportWidthDp = 390f,
                    viewportHeightDp = 844f,
                    densityProfile = densityProfile,
                )
                val availableWidth = requireNotNull(topSlots.topStartBounds).width.dp
                val metrics = remember(densityProfile) {
                    createTestMetrics(
                        widthDp = 390.dp,
                        heightDp = 844.dp,
                        isTablet = false,
                        topStartAvailableWidth = availableWidth,
                    )
                }
                Box(modifier = Modifier.size(390.dp, 844.dp)) {
                    with(worldState) {
                        WorldHudTopOverlay(
                            boxScope = this@Box,
                            metrics = metrics,
                            effectiveCanShowHuds = false,
                            activeTopBanner = null,
                            activeQuotaAlert = null,
                        )
                    }
                }
            }
        }

        for (densityEntry in densityPacks) {
            val densityProfile = densityEntry.first
            composeRule.runOnIdle { currentDensityPack = densityEntry }
            composeRule.waitForIdle()

            val topSlots = WorldHudSlotLayout.solveTopSlots(
                viewportWidthDp = 390f,
                viewportHeightDp = 844f,
                densityProfile = densityProfile,
            )
            val expectedBounds = requireNotNull(topSlots.topStartBounds)
            val barBounds = composeRule.onNodeWithTag("world_top_essentials_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()

            assertEquals(
                "Overlay top-start left inset must match solveTopSlots edge margin under $densityProfile",
                expectedBounds.left,
                barBounds.left.value,
                1.0f,
            )
            assertEquals(
                "Overlay top-start top inset must match solveTopSlots top margin under $densityProfile",
                expectedBounds.top,
                barBounds.top.value,
                1.0f,
            )

            val reportedTopEssentialsHeightDp = with(worldState.density) {
                worldState.topEssentialsHeightPx.toDp().value
            }
            assertEquals(
                "Reported topEssentialsHeightPx must include the same top inset as rendered bounds under $densityProfile",
                barBounds.bottom.value,
                reportedTopEssentialsHeightDp,
                1.0f,
            )
        }
    }

    @Test
    fun activeOnlySecondaryChipsAppearForQuickDismissalAndHighlightToolsChip() {
        lateinit var worldState: WorldScreenState

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                worldState = rememberTestWorldScreenState(
                    app = app,
                    host = host,
                    renderer = renderer,
                )
                val metrics = remember {
                    createTestMetrics(
                        widthDp = 390.dp,
                        heightDp = 844.dp,
                        isTablet = false,
                        topStartAvailableWidth = 318.dp,
                    )
                }
                Box(modifier = Modifier.width(318.dp)) {
                    with(worldState) {
                        WorldHudTopEssentialsChips(metrics = metrics)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Idle: Tools chip is off and secondary status chips are hidden.
        val _ = composeRule.onNodeWithTag("world_tools_menu_chip").assertIsOff()
        composeRule.onNodeWithTag("world_command_palette_chip").assertDoesNotExist()
        composeRule.onNodeWithTag("world_target_picker_chip").assertDoesNotExist()
        composeRule.onNodeWithTag("world_complexity_xray_chip").assertDoesNotExist()
        composeRule.onNodeWithTag("world_live_face_chip").assertDoesNotExist()

        // 1. Active COMMAND_PALETTE shows chip, highlights Tools, and dismisses on tap.
        composeRule.runOnIdle { worldState.activeTool = ActiveWorldTool.COMMAND_PALETTE }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_tools_menu_chip").assertIsOn()
        val _ = composeRule.onNodeWithTag("world_command_palette_chip")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(ActiveWorldTool.NONE, worldState.activeTool)
        composeRule.onNodeWithTag("world_command_palette_chip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_tools_menu_chip").assertIsOff()

        // 2. Active TARGET_PICKER shows chip, highlights Tools, and dismisses on tap.
        composeRule.runOnIdle { worldState.activeTool = ActiveWorldTool.TARGET_PICKER }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_tools_menu_chip").assertIsOn()
        val _ = composeRule.onNodeWithTag("world_target_picker_chip")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .performClick()
        composeRule.waitForIdle()
        assertEquals(ActiveWorldTool.NONE, worldState.activeTool)
        composeRule.onNodeWithTag("world_target_picker_chip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_tools_menu_chip").assertIsOff()

        // 3. Active complexityXRayEnabled shows ARC X-Ray chip, highlights Tools, and disables on tap.
        composeRule.runOnIdle {
            host.setComplexityXRayEnabled(true)
            worldState.complexityXRayEnabled = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_tools_menu_chip").assertIsOn()
        val _ = composeRule.onNodeWithTag("world_complexity_xray_chip")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .performClick()
        composeRule.waitForIdle()
        assertFalse("Tapping ARC X-Ray chip must disable complexity X-Ray on host", host.complexityXRayEnabled.value)
        composeRule.runOnIdle { worldState.complexityXRayEnabled = host.complexityXRayEnabled.value }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_complexity_xray_chip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_tools_menu_chip").assertIsOff()

        // 4. Streaming LiveFace shows LiveFace chip and hides again when stopped.
        composeRule.runOnIdle {
            worldState.liveFaceState = LiveFacePuppeteerState(
                userRequested = true,
                cameraActive = true,
            )
        }
        composeRule.waitForIdle()
        assertTrue(worldState.liveFaceState.isStreaming)
        val _ = composeRule.onNodeWithTag("world_live_face_chip")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
        composeRule.runOnIdle {
            worldState.liveFaceState = LiveFacePuppeteerState()
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_live_face_chip").assertDoesNotExist()
    }

    private fun computeMeasuredPhoneChromeCoverage(
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        measuredTopStartWidthDp: Float,
        measuredTopStartHeightDp: Float,
        densityProfile: DensityProfile = DensityProfile.STANDARD,
    ): Float {
        val top = WorldHudSlotLayout.solveTopSlots(
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            topStartContentHeightDp = measuredTopStartHeightDp,
            densityProfile = densityProfile,
        )
        val bottom = WorldHudSlotLayout.solveBottomSlots(
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
        )
        val topStartArea = measuredTopStartWidthDp * measuredTopStartHeightDp
        val topEndArea = top.topEndBounds.width * top.topEndBounds.height
        val joystickRadius = bottom.joystickDiameterDp * 0.5f
        val joystickArea = (PI * joystickRadius * joystickRadius).toFloat()
        val (toolbarW, toolbarH) = computeMovementToolbarSizeDp(
            isNarrowToolbar = bottom.compactActionRows,
            useDpad = false,
            autoHideWhenIdle = false,
            isTabletViewport = false,
        )
        val toolbarArea = toolbarW * toolbarH
        val actionClusterArea = bottom.actionClusterBounds.width * bottom.actionClusterBounds.height
        val chatBarArea = bottom.chatBarBounds?.let { it.width * it.height } ?: 0f
        val totalArea = topStartArea + topEndArea + joystickArea + toolbarArea + actionClusterArea + chatBarArea
        return (totalArea / (viewportWidthDp * viewportHeightDp)).coerceIn(0f, 1f)
    }

    @Composable
    private fun rememberTestWorldScreenState(
        app: LinkpointApp,
        host: ViewerHost,
        renderer: WorldRenderEngine,
    ): WorldScreenState {
        val owner = LocalLifecycleOwner.current
        val density = LocalDensity.current
        val focusManager = LocalFocusManager.current
        val inputModeManager = LocalInputModeManager.current
        val windowInfo = LocalWindowInfo.current
        val scope = rememberCoroutineScope()
        val hostWindowView = remember { View(app) }
        val backPreviewState = rememberPredictiveBackPreviewState()
        val status = RenderBackendStatus(
            requestedBackend = RenderEngineBackend.FILAMENT,
            activeBackend = RenderEngineBackend.FILAMENT,
        )
        val state = remember(renderer, host) {
            WorldScreenState(
                host = host,
                renderer = renderer,
                selection = renderer to status,
                engineHolder = arrayOf(renderer),
                composedRendererHolder = arrayOf(renderer),
                ctx = app,
                focusManager = focusManager,
                hostWindowView = hostWindowView,
                scope = scope,
                isActiveFlow = MutableStateFlow(true),
                xrManager = OpenXrSessionManager(context = app, displayRotationProvider = { 0 }),
                gyroViewfinder = HandheldGyroViewfinderController(context = app, displayRotationProvider = { 0 }),
                gyroController = GyroCameraController(context = app, displayRotationProvider = { 0 }),
                decoupledYawState = DecoupledYawAccumulator(0f),
                dragAndStylusState = WorldDragAndStylusState(),
                worldBackPreviewState = backPreviewState,
                selectedSnapshotFormatState = mutableStateOf(SnapshotFormat.JPEG),
                selectedSnapshotResolutionState = mutableStateOf(SnapshotResolution.NATIVE),
                compositionGuideModeState = mutableStateOf(CompositionGuideMode.OFF),
                showAspectFrameMaskState = mutableStateOf(false),
                customSnapshotSizeState = mutableStateOf(CustomSnapshotSize()),
                phototoolsCaptureModeState = mutableStateOf(PhototoolsCaptureMode.PHOTO),
                selectedVideoResolutionState = mutableStateOf(VideoResolution.HD_720P),
                selectedVideoAudioModeState = mutableStateOf(VideoAudioMode.WORLD_AUDIO),
                selectedReplayWindowSecondsState = mutableIntStateOf(VideoRecordingPolicy.DEFAULT_REPLAY_WINDOW_SECONDS),
                dockedDetentState = mutableStateOf(DockedViewportDetent.EXPANDED),
                lastNonPeekDetentState = mutableStateOf(DockedViewportDetent.EXPANDED),
                initialIsActive = true,
                initialLifecycleResumed = true,
            )
        }
        state.owner = owner
        state.density = density
        state.inputModeManager = inputModeManager
        state.windowInfo = windowInfo
        return state
    }

    private fun createTestMetrics(
        widthDp: Dp,
        heightDp: Dp,
        isTablet: Boolean,
        topStartAvailableWidth: Dp,
        topEssentialsChipMinHeight: Dp = HUD_MIN_TOUCH_TARGET,
        topEssentialsSpacing: Dp = 6.dp,
    ): WorldHudLayoutMetrics = WorldHudLayoutMetrics(
        maxWidth = widthDp,
        maxHeight = heightDp,
        isCompactPane = widthDp < HUD_COMPACT_PHONE_MAX_WIDTH,
        isCompactHeight = heightDp < HUD_SHORT_VIEWPORT_MAX_HEIGHT,
        isTabletViewport = isTablet,
        isNarrowActionStack = widthDp < HUD_NARROW_ACTION_STACK_MAX_WIDTH,
        isCompactMinimap = widthDp < HUD_COMPACT_MINIMAP_MAX_WIDTH,
        isCompactChatBar = widthDp < HUD_COMPACT_CHAT_BAR_MAX_WIDTH,
        viewportMaxHeight = heightDp,
        joystickDiameter = 96.dp,
        dpadButtonSize = 48.dp,
        movementButtonSize = 48.dp,
        movementSpacing = 6.dp,
        topEssentialsChipMinHeight = topEssentialsChipMinHeight,
        topEssentialsSpacing = topEssentialsSpacing,
        actionChipMinHeight = HUD_MIN_TOUCH_TARGET,
        actionSpacing = 6.dp,
        chatBarMaxWidth = 360.dp,
        chatBarMinHeight = HUD_MIN_TOUCH_TARGET,
        minimapScale = 1f,
        bottomSlots = WorldHudSlotLayout.resolve(ThumbstickPlacement.LEFT),
        pick = null,
        banner = null,
        extraHudPadH = 0.dp,
        extraHudPadTop = 0.dp,
        extraHudPadBottom = 0.dp,
        dockedViewportHostActive = false,
        dockedHostLayout = computeDockedToolHostLayout(
            viewportWidthDp = widthDp,
            viewportHeightDp = heightDp,
            hudTopClearance = 56.dp,
        ),
        dockedTrailingDrawerActive = false,
        trailingDrawerClearance = 0.dp,
        topStartAvailableWidth = topStartAvailableWidth,
        chatBarVisible = true,
        hudBottomClearance = 0.dp,
        bottomCenterClearance = 0.dp,
        anyBottomSheetExpanded = false,
        protectedTopEndBounds = HudRect(0f, 0f, 0f, 0f),
        imeBottomInsetDp = 0.dp,
        minimapClearance = WorldMinimapAndBannerClearance(
            minimapTopClearance = 56.dp,
            bottomReservedForMinimap = 0.dp,
            minimapBudget = WorldMinimapBudget(
                widthDp = 160.dp,
                canvasSizeDp = 144.dp,
                totalHeightDp = 180.dp,
                collapsedToPill = false,
            ),
            topBannerLayout = TopBannerSlotLayout(
                maxWidthDp = 320.dp,
                endPaddingDp = 12.dp,
            ),
        ),
        resolved2dClusterPlacements = emptyMap(),
    )

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun compact320dpEssentialsBarScrollsFocusedTrailingChipIntoView() {
        lateinit var worldState: WorldScreenState
        val keyboardInputModeManager = object : InputModeManager {
            override var inputMode: InputMode = InputMode.Keyboard
                private set

            override fun requestInputMode(inputMode: InputMode): Boolean {
                this.inputMode = inputMode
                return true
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalInputModeManager provides keyboardInputModeManager) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    worldState = rememberTestWorldScreenState(
                        app = app,
                        host = host,
                        renderer = renderer,
                    )
                    val metrics = remember {
                        createTestMetrics(
                            widthDp = 320.dp,
                            heightDp = 533.dp,
                            isTablet = false,
                            topStartAvailableWidth = 320.dp,
                        )
                    }
                    Box(modifier = Modifier.width(320.dp)) {
                        with(worldState) {
                            WorldHudTopEssentialsChips(metrics = metrics)
                        }
                    }
                }
            }
        }

        composeRule.runOnIdle {
            worldState.activeTool = ActiveWorldTool.COMMAND_PALETTE
            host.setComplexityXRayEnabled(true)
            worldState.complexityXRayEnabled = true
            worldState.liveFaceState = LiveFacePuppeteerState(
                userRequested = true,
                cameraActive = true,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_top_essentials_bar").assertIsDisplayed()
        val trailingChip = composeRule.onNodeWithTag("world_live_face_chip")
            .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)

        val boundsBeforeFocus = trailingChip.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected trailing chip to start past the 320dp viewport before focus scroll (right=${boundsBeforeFocus.right})",
            boundsBeforeFocus.right > 320.dp,
        )

        val _ = trailingChip.requestFocus()
        composeRule.waitForIdle()
        val _ = trailingChip.assertIsFocused()

        val boundsAfterFocus = trailingChip.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected focused trailing chip to scroll left into the 320dp viewport " +
                "(before=${boundsBeforeFocus.right}, after=${boundsAfterFocus.right})",
            boundsAfterFocus.right < boundsBeforeFocus.right && boundsAfterFocus.right <= 321.dp,
        )
        assertTrue(
            "Expected focused trailing chip left edge to remain on-screen (left=${boundsAfterFocus.left})",
            boundsAfterFocus.left >= (-1).dp,
        )
    }

    @OptIn(ExperimentalComposeUiApi::class)
    @Test
    fun standardPhonesStaySingleRowAcrossScalesWithConditionalChipsAndMcpKillSwitch() {
        val phoneViewports = listOf(
            ViewportSpec(390f, 844f, isTablet = false),
            ViewportSpec(430f, 932f, isTablet = false),
        )
        val scales = listOf(1.0f, 1.25f, 1.40f)
        var currentViewport by mutableStateOf(phoneViewports.first())
        var currentScale by mutableStateOf(scales.first())
        lateinit var worldState: WorldScreenState
        val keyboardInputModeManager = object : InputModeManager {
            override var inputMode: InputMode = InputMode.Keyboard
                private set

            override fun requestInputMode(inputMode: InputMode): Boolean {
                this.inputMode = inputMode
                return true
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalInputModeManager provides keyboardInputModeManager) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT.copy(
                        key = "hud_phone_scale_standard",
                        densityProfile = DensityProfile.STANDARD,
                    ),
                ) {
                    worldState = rememberTestWorldScreenState(
                        app = app,
                        host = host,
                        renderer = renderer,
                    )
                    val vp = currentViewport
                    val scale = currentScale
                    val layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(topEssentialsScale = scale)
                    val topSlots = WorldHudSlotLayout.solveTopSlots(
                        viewportWidthDp = vp.widthDp,
                        viewportHeightDp = vp.heightDp,
                        mcpKillSwitchVisible = true,
                        layoutSettings = layoutSettings,
                        densityProfile = DensityProfile.STANDARD,
                    )
                    val availableWidth = requireNotNull(topSlots.topStartBounds).width.dp
                    val metrics = remember(vp, scale, availableWidth) {
                        createTestMetrics(
                            widthDp = vp.widthDp.dp,
                            heightDp = vp.heightDp.dp,
                            isTablet = false,
                            topStartAvailableWidth = availableWidth,
                            topEssentialsChipMinHeight = computeScaledTouchTargetDp(scale = scale),
                            topEssentialsSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = scale),
                        )
                    }
                    Box(modifier = Modifier.size(vp.widthDp.dp, vp.heightDp.dp)) {
                        with(worldState) {
                            WorldHudTopOverlay(
                                boxScope = this@Box,
                                metrics = metrics,
                                effectiveCanShowHuds = false,
                                activeTopBanner = null,
                                activeQuotaAlert = null,
                            )
                        }
                    }
                }
            }
        }

        composeRule.runOnIdle {
            worldState.audioSettings = worldState.audioSettings.copy(masterMuted = true)
            worldState.liveFaceState = LiveFacePuppeteerState(
                userRequested = true,
                cameraActive = true,
            )
            worldState.scriptControls = ScriptControlState(
                capturedMask = ScriptControlState.BUTTON_CAPTURE_MASK,
            )
            worldState.renderDebugFilter = worldState.renderDebugFilter.copy(highlightTransparent = true)
            worldState.mcpKillSwitchEngaged = true
        }
        composeRule.waitForIdle()

        val activeTags = listOf(
            "world_audio_mute_chip",
            "voice_cockpit_pill",
            "world_quick_prefs_chip",
            "world_tools_menu_chip",
            "world_live_face_chip",
            "world_release_keys_chip",
            "world_clear_overlays_chip",
        )

        for (vp in phoneViewports) {
            for (scale in scales) {
                composeRule.runOnIdle {
                    currentViewport = vp
                    currentScale = scale
                    worldState.hudOverlayLayout = worldState.hudOverlayLayout.copy(topEssentialsScale = scale)
                }
                composeRule.waitForIdle()
                val label = "${vp.widthDp.toInt()}x${vp.heightDp.toInt()}dp @ ${scale}x (4 conditional chips + MCP)"
                val expectedChipHeight = computeScaledTouchTargetDp(scale = scale).value

                val barBounds = composeRule.onNodeWithTag("world_top_essentials_bar")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertEquals(
                    "Top essentials bar must stay single-row at ${expectedChipHeight}dp on $label (measured=${barBounds.height})",
                    expectedChipHeight,
                    barBounds.height.value,
                    1.5f,
                )

                val releaseKeysBounds = composeRule.onNodeWithTag("world_release_keys_chip")
                    .assertIsDisplayed()
                    .assertHasClickAction()
                    .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                    .assertContentDescriptionEquals(app.getString(FeatureWorldToolsR.string.world_release_keys_cd))
                    .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
                    .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "Release Keys must remain fully visible while regular chips overflow on $label",
                    releaseKeysBounds.left >= barBounds.left - 1.dp &&
                        releaseKeysBounds.right <= barBounds.right + 1.dp,
                )

                val rowTops = activeTags.map { tag ->
                    composeRule.onNodeWithTag(tag)
                        .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
                        .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
                        .getUnclippedBoundsInRoot()
                        .top
                        .value
                }
                val distinctRows = rowTops.fold(mutableListOf<Float>()) { acc, y ->
                    if (acc.none { existing -> abs(existing - y) < 2f }) {
                        acc.add(y)
                    }
                    acc
                }
                assertEquals(
                    "All active chips must stay on a single horizontal row on $label (tops=$rowTops)",
                    1,
                    distinctRows.size,
                )

                val _ = composeRule.onNodeWithTag("world_top_essentials_overflow_hint")
                    .assertIsDisplayed()

                val killSwitchBounds = composeRule.onNodeWithTag("world_mcp_kill_switch_chip")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "Top essentials bar (${barBounds.right}) must not overlap MCP Kill Switch (${killSwitchBounds.left}) on $label",
                    barBounds.right <= killSwitchBounds.left + 1.dp,
                )

                val reportedTopEssentialsHeightDp = with(worldState.density) {
                    worldState.topEssentialsHeightPx.toDp()
                }
                val topEssentialsClearanceDp = computeHudTopClearance(
                    measuredTopHudHeight = reportedTopEssentialsHeightDp,
                ).value
                val reportedTopHudHeightDp = with(worldState.density) {
                    worldState.topHudHeightPx.toDp()
                }
                val runtimeClearanceDp = computeHudTopClearance(
                    measuredTopHudHeight = reportedTopHudHeightDp,
                ).value
                val solvedTopSlots = WorldHudSlotLayout.solveTopSlots(
                    viewportWidthDp = vp.widthDp,
                    viewportHeightDp = vp.heightDp,
                    mcpKillSwitchVisible = true,
                    bannerActive = true,
                    layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(topEssentialsScale = scale),
                    densityProfile = DensityProfile.STANDARD,
                )
                val solvedHudTopClearanceDp = requireNotNull(solvedTopSlots.bannerBounds).top
                assertTrue(
                    "Runtime hudTopClearance (${runtimeClearanceDp}dp) must stay <= 83.2dp on $label",
                    runtimeClearanceDp <= 83.2f + 1.5f,
                )
                assertEquals(
                    "Solved hudTopClearance (${solvedHudTopClearanceDp}dp) must match top-essentials clearance (${topEssentialsClearanceDp}dp) on $label",
                    solvedHudTopClearanceDp,
                    topEssentialsClearanceDp,
                    1.5f,
                )
            }
        }

        // Verify trailing chip remains reachable via keyboard/D-pad focus navigation on 390x844dp @ 1.40x.
        composeRule.runOnIdle {
            currentViewport = phoneViewports.first()
            currentScale = 1.40f
            worldState.hudOverlayLayout = worldState.hudOverlayLayout.copy(topEssentialsScale = 1.40f)
        }
        composeRule.waitForIdle()
        val releaseKeys = composeRule.onNodeWithTag("world_release_keys_chip")
        val releaseBoundsBeforeScroll = releaseKeys.assertIsDisplayed().getUnclippedBoundsInRoot()
        val trailingChip = composeRule.onNodeWithTag("world_clear_overlays_chip")
        val _ = trailingChip.requestFocus()
        composeRule.waitForIdle()
        val _ = trailingChip.assertIsFocused()
        val barBoundsAfterFocus = composeRule.onNodeWithTag("world_top_essentials_bar").getUnclippedBoundsInRoot()
        val trailingBoundsAfterFocus = trailingChip.getUnclippedBoundsInRoot()
        assertTrue(
            "Focused trailing chip (${trailingBoundsAfterFocus.right}) must scroll into bar bounds (${barBoundsAfterFocus.right})",
            trailingBoundsAfterFocus.right <= barBoundsAfterFocus.right + 2.dp,
        )
        val releaseBoundsAfterScroll = releaseKeys.assertIsDisplayed().getUnclippedBoundsInRoot()
        assertEquals(
            "Release Keys must not scroll away with the other chips",
            releaseBoundsBeforeScroll.left.value,
            releaseBoundsAfterScroll.left.value,
            1f,
        )
        assertEquals(
            "Release Keys must not be clipped by the overflowing strip",
            releaseBoundsBeforeScroll.right.value,
            releaseBoundsAfterScroll.right.value,
            1f,
        )
        val _ = releaseKeys.requestFocus()
        composeRule.waitForIdle()
        val _ = releaseKeys.assertIsFocused().assertIsDisplayed().assertHasClickAction()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    @Suppress("UNCHECKED_CAST")
    private fun setWayfindingGuidanceState(state: WayfindingGuidanceState) {
        val target: Any = host.haptics
        val field = target::class.java.getDeclaredField("_wayfindingGuidanceState")
        field.isAccessible = true
        (field.get(target) as MutableStateFlow<WayfindingGuidanceState>).value = state
    }

    @Test
    fun activeBeaconChipFormattingHelperHandlesDistanceBlankLabelsNonFiniteAndRedaction() {
        assertEquals(
            13,
            computeActiveBeaconDistanceMeters(
                agentPosition = Vec3(100f, 100f, 20f),
                beaconPosition = Vec3(103f, 104f, 32f),
            ),
        )
        assertEquals(
            12,
            computeActiveBeaconDistanceMeters(
                agentPosition = Vec3(128.0f, 128.0f, 25.0f),
                beaconPosition = Vec3(140.4f, 128.0f, 25.0f),
            ),
        )
        assertEquals(
            13,
            computeActiveBeaconDistanceMeters(
                agentPosition = Vec3(128.0f, 128.0f, 25.0f),
                beaconPosition = Vec3(140.6f, 128.0f, 25.0f),
            ),
        )
        assertNull(
            computeActiveBeaconDistanceMeters(
                agentPosition = null,
                beaconPosition = Vec3(140f, 128f, 25f),
            ),
        )
        assertNull(
            computeActiveBeaconDistanceMeters(
                agentPosition = Vec3(Float.NaN, 128f, 25f),
                beaconPosition = Vec3(140f, 128f, 25f),
            ),
        )
        assertNull(
            computeActiveBeaconDistanceMeters(
                agentPosition = Vec3(128f, 128f, 25f),
                beaconPosition = Vec3(Float.POSITIVE_INFINITY, 128f, 25f),
            ),
        )

        val normal = formatActiveBeaconChipDisplay(
            beacon = WorldBeacon(label = "  Sunset Lamp v3  ", position = Vec3(140f, 128f, 25f)),
            distanceMeters = 12,
            fallbackLabel = "Beacon",
            redactName = false,
            hideLocation = false,
        )
        assertEquals(ActiveBeaconChipDisplay(label = "Sunset Lamp v3", distanceMeters = 12, isFallbackLabel = false), normal)

        val blankLabel = formatActiveBeaconChipDisplay(
            beacon = WorldBeacon(label = "   ", position = Vec3(140f, 128f, 25f)),
            distanceMeters = 12,
            fallbackLabel = "Beacon",
            redactName = false,
            hideLocation = false,
        )
        assertEquals(ActiveBeaconChipDisplay(label = "Beacon", distanceMeters = 12, isFallbackLabel = true), blankLabel)

        val redactedNameOnly = formatActiveBeaconChipDisplay(
            beacon = WorldBeacon(label = "Maya Linden", position = Vec3(140f, 128f, 25f)),
            distanceMeters = 12,
            fallbackLabel = "Beacon",
            redactName = true,
            hideLocation = false,
        )
        assertEquals(ActiveBeaconChipDisplay(label = "Beacon", distanceMeters = 12, isFallbackLabel = true), redactedNameOnly)

        val hiddenLocationOnly = formatActiveBeaconChipDisplay(
            beacon = WorldBeacon(label = "Sunset Lamp v3", position = Vec3(140f, 128f, 25f)),
            distanceMeters = 12,
            fallbackLabel = "Beacon",
            redactName = false,
            hideLocation = true,
        )
        assertEquals(ActiveBeaconChipDisplay(label = "Sunset Lamp v3", distanceMeters = null, isFallbackLabel = false), hiddenLocationOnly)

        val fullyRedacted = formatActiveBeaconChipDisplay(
            beacon = WorldBeacon(label = "Maya Linden", position = Vec3(140f, 128f, 25f)),
            distanceMeters = 12,
            fallbackLabel = "Beacon",
            redactName = true,
            hideLocation = true,
        )
        assertEquals(ActiveBeaconChipDisplay(label = "Beacon", distanceMeters = null, isFallbackLabel = true), fullyRedacted)
    }

    @Test
    fun activeBeaconChipShowsTargetNameLiveDistanceTalkBackAndClearsOnTap() {
        lateinit var worldState: WorldScreenState
        setSessionFlow<Vec3?>(host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        val lampBeacon = WorldBeacon(label = "Sunset Lamp v3", position = Vec3(140f, 128f, 25f))
        host.setActiveBeacon(lampBeacon)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                worldState = rememberTestWorldScreenState(
                    app = app,
                    host = host,
                    renderer = renderer,
                )
                val metrics = remember {
                    createTestMetrics(
                        widthDp = 390.dp,
                        heightDp = 844.dp,
                        isTablet = false,
                        topStartAvailableWidth = 366.dp,
                    )
                }
                Box(modifier = Modifier.width(366.dp)) {
                    with(worldState) {
                        WorldHudTopEssentialsChips(metrics = metrics)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val chip = composeRule.onNodeWithTag("world_clear_beacon_chip")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .assertContentDescriptionEquals("Clear beacon: Sunset Lamp v3, 12 meters")
        val distanceBounds = composeRule.onNodeWithTag("world_clear_beacon_distance", useUnmergedTree = true)
            .assertExists()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected distance suffix to render with positive width (width=${distanceBounds.width})",
            distanceBounds.width > 0.dp,
        )

        // Moving closer updates live distance and singular TalkBack pluralization.
        composeRule.runOnIdle {
            setSessionFlow<Vec3?>(host.session, "_agentPosition", Vec3(139f, 128f, 25f))
        }
        composeRule.waitForIdle()
        val _ = chip.assertContentDescriptionEquals("Clear beacon: Sunset Lamp v3, 1 meter")

        // Blank label falls back to "Beacon" while preserving distance.
        composeRule.runOnIdle {
            val blankBeacon = WorldBeacon(label = "   ", position = Vec3(140f, 128f, 25f))
            host.setActiveBeacon(blankBeacon)
            worldState.activeBeacon = blankBeacon
        }
        composeRule.waitForIdle()
        val _ = chip.assertContentDescriptionEquals("Clear active beacon, 1 meter")

        // Null agentPosition omits distance suffix and uses fallback TalkBack description.
        composeRule.runOnIdle {
            setSessionFlow<Vec3?>(host.session, "_agentPosition", null)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_clear_beacon_distance", useUnmergedTree = true).assertDoesNotExist()
        val _ = chip.assertContentDescriptionEquals("Clear active beacon")

        // Named beacon with null agentPosition announces name without distance.
        composeRule.runOnIdle {
            host.setActiveBeacon(lampBeacon)
            worldState.activeBeacon = lampBeacon
        }
        composeRule.waitForIdle()
        val _ = chip.assertContentDescriptionEquals("Clear beacon: Sunset Lamp v3")

        // Tapping the chip clears host.activeBeacon.
        val _ = chip.performClick()
        composeRule.waitForIdle()
        assertNull("Tapping world_clear_beacon_chip must clear host.activeBeacon", host.activeBeacon.value)
        composeRule.runOnIdle { worldState.activeBeacon = host.activeBeacon.value }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_clear_beacon_chip").assertDoesNotExist()
    }

    @Test
    fun activeBeaconChipRespectsPrivacyShieldAndRlvaNameAndLocationRedaction() {
        lateinit var worldState: WorldScreenState
        setSessionFlow<Vec3?>(host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        val residentBeacon = WorldBeacon(label = "Maya Linden", position = Vec3(140f, 128f, 25f))
        host.setActiveBeacon(residentBeacon)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                worldState = rememberTestWorldScreenState(
                    app = app,
                    host = host,
                    renderer = renderer,
                )
                val metrics = remember {
                    createTestMetrics(
                        widthDp = 390.dp,
                        heightDp = 844.dp,
                        isTablet = false,
                        topStartAvailableWidth = 366.dp,
                    )
                }
                Box(modifier = Modifier.width(366.dp)) {
                    with(worldState) {
                        WorldHudTopEssentialsChips(metrics = metrics)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val chip = composeRule.onNodeWithTag("world_clear_beacon_chip")
            .assertIsDisplayed()
            .assertContentDescriptionEquals("Clear beacon: Maya Linden, 12 meters")
        composeRule.onNodeWithTag("world_clear_beacon_distance", useUnmergedTree = true).assertExists()

        // Privacy Shield redacts both name and distance live.
        composeRule.runOnIdle {
            host.setPrivacyShieldManualEnabled(true)
            worldState.privacyShield = host.privacyShieldState.value
        }
        composeRule.waitForIdle()
        val _ = chip.assertContentDescriptionEquals("Clear active beacon")
        composeRule.onNodeWithTag("world_clear_beacon_distance", useUnmergedTree = true).assertDoesNotExist()

        // Disabling Privacy Shield restores name and distance.
        composeRule.runOnIdle {
            host.setPrivacyShieldManualEnabled(false)
            worldState.privacyShield = host.privacyShieldState.value
        }
        composeRule.waitForIdle()
        val _ = chip.assertContentDescriptionEquals("Clear beacon: Maya Linden, 12 meters")
        composeRule.onNodeWithTag("world_clear_beacon_distance", useUnmergedTree = true).assertExists()

        // RLVa @shownames=n redacts target name while keeping distance.
        composeRule.runOnIdle {
            host.setRlvaEnabled(true)
            worldState.rlvaEnabled = true
            worldState.allowAvatarNames = false
        }
        composeRule.waitForIdle()
        val _ = chip.assertContentDescriptionEquals("Clear active beacon, 12 meters")
        composeRule.onNodeWithTag("world_clear_beacon_distance", useUnmergedTree = true).assertExists()

        // RLVa @showloc=n omits distance while keeping target name when names are allowed.
        val controllerId = UUID.randomUUID()
        composeRule.runOnIdle {
            worldState.allowAvatarNames = true
            val _ = host.session.rlva.processCommand(controllerId, "Collar", "@showloc=n")
            worldState.rlvaRestrictions = host.session.rlva.activeRestrictions()
        }
        composeRule.waitForIdle()
        val _ = chip.assertContentDescriptionEquals("Clear beacon: Maya Linden")
        composeRule.onNodeWithTag("world_clear_beacon_distance", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun activeBeaconChipTruncatesLongNameWithinCompactPhoneBoundsWhileKeepingDistanceVisible() {
        setSessionFlow<Vec3?>(host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        host.setActiveBeacon(
            WorldBeacon(
                label = "Extraordinarily Long Architectural Landmark Name In Distant Plaza",
                position = Vec3(140f, 128f, 25f),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("ink"),
                layout = LayoutPacks.byKey("polished"),
            ) {
                val worldState = rememberTestWorldScreenState(
                    app = app,
                    host = host,
                    renderer = renderer,
                )
                val topSlots = WorldHudSlotLayout.solveTopSlots(
                    viewportWidthDp = 360f,
                    viewportHeightDp = 800f,
                    densityProfile = DensityProfile.STANDARD,
                )
                val availableWidth = requireNotNull(topSlots.topStartBounds).width.dp
                val metrics = remember {
                    createTestMetrics(
                        widthDp = 360.dp,
                        heightDp = 800.dp,
                        isTablet = false,
                        topStartAvailableWidth = availableWidth,
                    )
                }
                Box(modifier = Modifier.width(availableWidth)) {
                    with(worldState) {
                        WorldHudTopEssentialsChips(metrics = metrics)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val barBounds = composeRule.onNodeWithTag("world_top_essentials_bar")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        assertEquals(
            "Top essentials bar must stay a single 48dp row with a long active beacon name (measured=${barBounds.height})",
            48f,
            barBounds.height.value,
            1.0f,
        )

        val chipBounds = composeRule.onNodeWithTag("world_clear_beacon_chip")
            .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Active beacon chip width (${chipBounds.width}) must be bounded to compact max (${ACTIVE_BEACON_CHIP_MAX_WIDTH_COMPACT})",
            chipBounds.width <= ACTIVE_BEACON_CHIP_MAX_WIDTH_COMPACT + 1.dp,
        )
        assertEquals(
            "Active beacon chip must stay single-line 48dp tall (measured=${chipBounds.height})",
            48f,
            chipBounds.height.value,
            1.0f,
        )

        val distanceBounds = composeRule.onNodeWithTag("world_clear_beacon_distance", useUnmergedTree = true)
            .assertExists()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Distance suffix must remain visible with non-zero width when target name truncates (width=${distanceBounds.width})",
            distanceBounds.width >= 16.dp,
        )
        assertTrue(
            "Distance suffix (${distanceBounds.right}) must fit inside bounded beacon chip (${chipBounds.right})",
            distanceBounds.right <= chipBounds.right + 1.dp,
        )
    }

    @Test
    fun venueProfileChipHiddenOnUnprofiledParcelAndShownForSavedPausedOrActiveTool() {
        host.parcelVenueProfileController.onLocationChanged(
            ParcelVenueLocation(
                gridScope = host.activeGridCacheKey.value,
                regionHandle = 654_321L,
                regionName = "Mainstage",
                parcel = ParcelInfo(
                    localId = 12,
                    name = "Neon Pulse Club",
                    description = "",
                    areaSqm = 4096,
                    ownerId = null,
                    maxPrims = 1200,
                    totalPrims = 500,
                    musicUrl = "https://stream.example.com/club",
                    mediaUrl = "",
                    parcelId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"),
                ),
                isConnected = true,
            ),
        )
        lateinit var worldState: WorldScreenState

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.M3_EXPRESSIVE,
            ) {
                worldState = rememberTestWorldScreenState(
                    app = app,
                    host = host,
                    renderer = renderer,
                )
                val metrics = remember {
                    createTestMetrics(
                        widthDp = 390.dp,
                        heightDp = 844.dp,
                        isTablet = false,
                        topStartAvailableWidth = 366.dp,
                    )
                }
                Box(modifier = Modifier.width(366.dp)) {
                    with(worldState) {
                        WorldHudTopEssentialsChips(metrics = metrics)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Hidden on a connected unprofiled parcel.
        composeRule.onNodeWithTag("world_venue_profile_chip").assertDoesNotExist()

        // Saving a profile shows the chip in active/checked state.
        composeRule.runOnIdle {
            val saved = host.saveCurrentParcelVenueProfile(autoRevertOnExit = true)
            assertTrue("Expected saved venue profile", saved != null)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_venue_profile_chip")
            .assertIsDisplayed()
            .assertIsOn()

        // Pausing the saved profile keeps the chip visible (unchecked) so users can inspect or resume it.
        composeRule.runOnIdle {
            host.setCurrentParcelVenueProfilePaused(true)
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_venue_profile_chip")
            .assertIsDisplayed()
            .assertIsOff()

        // Opening the Venue Profile sheet and deleting the saved profile keeps the chip visible while open.
        composeRule.runOnIdle {
            worldState.activeTool = ActiveWorldTool.VENUE_PROFILE
            host.deleteCurrentParcelVenueProfile()
        }
        composeRule.waitForIdle()
        assertNull(host.parcelVenueProfileState.value.savedProfile)
        val _ = composeRule.onNodeWithTag("world_venue_profile_chip")
            .assertIsDisplayed()
            .assertIsOn()

        // Closing the sheet hides the chip again on the now-unprofiled parcel.
        composeRule.runOnIdle {
            worldState.activeTool = ActiveWorldTool.NONE
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("world_venue_profile_chip").assertDoesNotExist()
    }

    @Test
    fun standardTopEndControlsScaleWithTopEssentialsScaleAndRespectTouchTargetFloor() {
        lateinit var worldState: WorldScreenState

        val scaleExpectations = listOf(
            0.75f to 48.0f,
            1.00f to 48.0f,
            1.25f to 60.0f,
            1.40f to 67.2f,
        )
        var currentScale by mutableFloatStateOf(1.00f)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT.copy(
                    key = "hud_top_end_scale_standard",
                    densityProfile = DensityProfile.STANDARD,
                ),
            ) {
                worldState = rememberTestWorldScreenState(
                    app = app,
                    host = host,
                    renderer = renderer,
                )
                val scale = currentScale
                val layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(topEssentialsScale = scale)
                val topSlots = WorldHudSlotLayout.solveTopSlots(
                    viewportWidthDp = 390f,
                    viewportHeightDp = 844f,
                    mcpKillSwitchVisible = true,
                    layoutSettings = layoutSettings,
                    densityProfile = DensityProfile.STANDARD,
                )
                val availableWidth = requireNotNull(topSlots.topStartBounds).width.dp
                val metrics = remember(scale, availableWidth) {
                    createTestMetrics(
                        widthDp = 390.dp,
                        heightDp = 844.dp,
                        isTablet = false,
                        topStartAvailableWidth = availableWidth,
                        topEssentialsChipMinHeight = computeScaledTouchTargetDp(scale = scale),
                        topEssentialsSpacing = computeScaledHudSpacingDp(baseSpacing = 6.dp, scale = scale),
                    )
                }
                Box(modifier = Modifier.size(390.dp, 844.dp)) {
                    with(worldState) {
                        WorldHudTopOverlay(
                            boxScope = this@Box,
                            metrics = metrics,
                            effectiveCanShowHuds = false,
                            activeTopBanner = null,
                            activeQuotaAlert = null,
                        )
                    }
                }
            }
        }

        for ((scale, expectedSizeDp) in scaleExpectations) {
            // 1. Standard mode with top essentials bar + MCP kill switch + Zen toggle.
            composeRule.runOnIdle {
                currentScale = scale
                worldState.hudOverlayLayout = worldState.hudOverlayLayout.copy(topEssentialsScale = scale)
                worldState.zenMode = false
                worldState.hudVisibility = worldState.hudVisibility.copy(showTopEssentialsBar = true)
                worldState.mcpKillSwitchEngaged = true
            }
            composeRule.waitForIdle()

            val standardLabel = "standard @ ${scale}x"
            val barBounds = composeRule.onNodeWithTag("world_top_essentials_bar")
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            val killSwitchBounds = composeRule.onNodeWithTag("world_mcp_kill_switch_chip")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
                .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
                .getUnclippedBoundsInRoot()
            val zenToggleBounds = composeRule.onNodeWithTag("world_zen_toggle")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
                .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
                .getUnclippedBoundsInRoot()

            assertEquals(
                "McpHudKillSwitchChip height must equal ${expectedSizeDp}dp in $standardLabel",
                expectedSizeDp,
                killSwitchBounds.height.value,
                1.5f,
            )
            assertTrue(
                "McpHudKillSwitchChip width (${killSwitchBounds.width}) must be >= ${expectedSizeDp}dp in $standardLabel",
                killSwitchBounds.width.value >= expectedSizeDp - 1.5f,
            )
            assertEquals(
                "WorldZenToggleButton width must equal ${expectedSizeDp}dp in $standardLabel",
                expectedSizeDp,
                zenToggleBounds.width.value,
                1.5f,
            )
            assertEquals(
                "WorldZenToggleButton height must equal ${expectedSizeDp}dp in $standardLabel",
                expectedSizeDp,
                zenToggleBounds.height.value,
                1.5f,
            )
            assertTrue(
                "Top essentials bar (${barBounds.right}) must not overlap MCP Kill Switch (${killSwitchBounds.left}) in $standardLabel",
                barBounds.right <= killSwitchBounds.left + 1.dp,
            )

            // 2. Hidden top essentials bar exposes WorldHudRestoreControls.
            composeRule.runOnIdle {
                worldState.hudVisibility = worldState.hudVisibility.copy(showTopEssentialsBar = false)
            }
            composeRule.waitForIdle()

            val restoreLabel = "restore controls @ ${scale}x"
            val quickPrefsRestoreBounds = composeRule.onNodeWithTag("world_hud_quick_prefs_restore_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
                .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
                .getUnclippedBoundsInRoot()
            val restoreChipBounds = composeRule.onNodeWithTag("world_hud_restore_chip")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
                .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
                .getUnclippedBoundsInRoot()

            assertEquals(
                "Quick Prefs restore button width must equal ${expectedSizeDp}dp in $restoreLabel",
                expectedSizeDp,
                quickPrefsRestoreBounds.width.value,
                1.5f,
            )
            assertEquals(
                "Quick Prefs restore button height must equal ${expectedSizeDp}dp in $restoreLabel",
                expectedSizeDp,
                quickPrefsRestoreBounds.height.value,
                1.5f,
            )
            assertEquals(
                "Restore HUD chip height must equal ${expectedSizeDp}dp in $restoreLabel",
                expectedSizeDp,
                restoreChipBounds.height.value,
                1.5f,
            )
            assertTrue(
                "Restore HUD chip width (${restoreChipBounds.width}) must be >= ${expectedSizeDp}dp in $restoreLabel",
                restoreChipBounds.width.value >= expectedSizeDp - 1.5f,
            )

            // 3. Zen mode exposes MasterAudioMuteButton and NotificationBellButton.
            composeRule.runOnIdle {
                worldState.zenMode = true
            }
            composeRule.waitForIdle()

            val zenLabel = "zen mode @ ${scale}x"
            val muteBounds = composeRule.onNodeWithTag("world_zen_master_mute_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
                .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
                .getUnclippedBoundsInRoot()
            val bellBounds = composeRule.onNodeWithTag("world_zen_notifications_button")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
                .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
                .getUnclippedBoundsInRoot()

            assertEquals(
                "MasterAudioMuteButton width must equal ${expectedSizeDp}dp in $zenLabel",
                expectedSizeDp,
                muteBounds.width.value,
                1.5f,
            )
            assertEquals(
                "MasterAudioMuteButton height must equal ${expectedSizeDp}dp in $zenLabel",
                expectedSizeDp,
                muteBounds.height.value,
                1.5f,
            )
            assertEquals(
                "NotificationBellButton width must equal ${expectedSizeDp}dp in $zenLabel",
                expectedSizeDp,
                bellBounds.width.value,
                1.5f,
            )
            assertEquals(
                "NotificationBellButton height must equal ${expectedSizeDp}dp in $zenLabel",
                expectedSizeDp,
                bellBounds.height.value,
                1.5f,
            )
        }
    }

    @Test
    fun sltClockChipDisplaysLiveSltTimeAndCyclesClockDisplayModeOnTap() {
        // 2026-01-15T20:30:00Z -> 12:30 SLT (PST), 15:30 New York (EST)
        val fixedClock = Clock.fixed(
            Instant.parse("2026-01-15T20:30:00Z"),
            ZoneId.of("America/New_York"),
        )
        assertEquals(ClockDisplayMode.LOCAL, host.clockDisplayMode.value)

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldHudClock provides fixedClock) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.DEFAULT,
                ) {
                    val worldState = rememberTestWorldScreenState(
                        app = app,
                        host = host,
                        renderer = renderer,
                    )
                    val metrics = remember {
                        createTestMetrics(
                            widthDp = 800.dp,
                            heightDp = 1280.dp,
                            isTablet = true,
                            topStartAvailableWidth = 600.dp,
                        )
                    }
                    Box(modifier = Modifier.width(600.dp)) {
                        with(worldState) {
                            WorldHudTopEssentialsChips(metrics = metrics)
                        }
                    }
                }
            }
        }

        val clockChip = composeRule.onNodeWithTag(DefaultTopEssentialsChip.SLT_CLOCK.testTag)
            .assertIsDisplayed()
            .assertHasClickAction()
            .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
            .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
        composeRule.onNodeWithText("12:30 SLT").assertIsDisplayed()

        // Tap 1: LOCAL -> BOTH
        clockChip.performClick()
        composeRule.waitForIdle()
        assertEquals(ClockDisplayMode.BOTH, host.clockDisplayMode.value)
        composeRule.onNodeWithText("12:30 SLT / 15:30").assertIsDisplayed()

        // Tap 2: BOTH -> SLT
        clockChip.performClick()
        composeRule.waitForIdle()
        assertEquals(ClockDisplayMode.SLT, host.clockDisplayMode.value)
        composeRule.onNodeWithText("12:30 SLT").assertIsDisplayed()

        // Tap 3: SLT -> LOCAL
        clockChip.performClick()
        composeRule.waitForIdle()
        assertEquals(ClockDisplayMode.LOCAL, host.clockDisplayMode.value)
    }

    @Test
    fun phoneTopEssentialsOmitsSltClockChipAcrossAllClockModes() {
        val fixedClock = Clock.fixed(
            Instant.parse("2026-01-15T20:30:00Z"),
            ZoneId.of("America/New_York"),
        )
        host.setClockDisplayMode(ClockDisplayMode.BOTH)
        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalWorldHudClock provides fixedClock) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.DEFAULT,
                    ) {
                        val worldState = rememberTestWorldScreenState(
                            app = app,
                            host = host,
                            renderer = renderer,
                        )
                        val metrics = remember {
                            createTestMetrics(
                                widthDp = 390.dp,
                                heightDp = 844.dp,
                                isTablet = false,
                                topStartAvailableWidth = 310.dp,
                            )
                        }
                        Box(modifier = Modifier.width(310.dp)) {
                            with(worldState) {
                                WorldHudTopEssentialsChips(metrics = metrics)
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag(DefaultTopEssentialsChip.SOUND.testTag).assertIsDisplayed()
            composeRule.onNodeWithTag(DefaultTopEssentialsChip.QUICK_PREFS.testTag).assertIsDisplayed()
            composeRule.onNodeWithTag(DefaultTopEssentialsChip.TOOLS_MENU.testTag).assertIsDisplayed()
            composeRule.onNodeWithTag(DefaultTopEssentialsChip.SLT_CLOCK.testTag).assertDoesNotExist()

            host.setClockDisplayMode(ClockDisplayMode.SLT)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(DefaultTopEssentialsChip.SLT_CLOCK.testTag).assertDoesNotExist()
        } finally {
            host.setClockDisplayMode(ClockDisplayMode.LOCAL)
        }
    }

    @Test
    fun quickPrefsDrawerRendersLiveSltClockOnPhoneAndCyclesModeOnTap() {
        val fixedClock = Clock.fixed(
            Instant.parse("2026-01-15T20:30:00Z"),
            ZoneId.of("America/New_York"),
        )
        host.setClockDisplayMode(ClockDisplayMode.LOCAL)
        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalWorldHudClock provides fixedClock) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.DEFAULT,
                    ) {
                        QuickPrefsDrawer(
                            host = host,
                            onClose = {},
                            showPhoneClock = true,
                        )
                    }
                }
            }
            composeRule.waitForIdle()

            val expectedCd = app.getString(FeatureWorldToolsR.string.world_hud_slt_clock_cd, "12:30", "15:30")
            val clockControl = composeRule.onNodeWithTag("quick_prefs_slt_clock_control")
                .assertIsDisplayed()
                .assertHasClickAction()
                .assertHeightIsAtLeast(HUD_MIN_TOUCH_TARGET)
                .assertWidthIsAtLeast(HUD_MIN_TOUCH_TARGET)
                .assertContentDescriptionEquals(expectedCd)
            composeRule.onNodeWithText("12:30 SLT / 15:30").assertIsDisplayed()

            // Tap 1: LOCAL -> BOTH
            clockControl.performClick()
            composeRule.waitForIdle()
            assertEquals(ClockDisplayMode.BOTH, host.clockDisplayMode.value)

            // Tap 2: BOTH -> SLT
            clockControl.performClick()
            composeRule.waitForIdle()
            assertEquals(ClockDisplayMode.SLT, host.clockDisplayMode.value)

            // Tap 3: SLT -> LOCAL
            clockControl.performClick()
            composeRule.waitForIdle()
            assertEquals(ClockDisplayMode.LOCAL, host.clockDisplayMode.value)
        } finally {
            host.setClockDisplayMode(ClockDisplayMode.LOCAL)
        }
    }

    @Test
    fun quickPrefsDrawerOmitsPhoneClockControlOnTablet() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                    showPhoneClock = false,
                )
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("quick_prefs_slt_clock_control").assertDoesNotExist()
    }

    @Test
    fun constrainedTabletTopEssentialsStaysSingleRowInBothClockMode() {
        val fixedClock = Clock.fixed(
            Instant.parse("2026-01-15T20:30:00Z"),
            ZoneId.of("America/New_York"),
        )
        host.setClockDisplayMode(ClockDisplayMode.BOTH)
        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalWorldHudClock provides fixedClock) {
                    LinkpointTheme(
                        palette = Palettes.ALL.first(),
                        layout = LayoutPacks.DEFAULT,
                    ) {
                        val worldState = rememberTestWorldScreenState(
                            app = app,
                            host = host,
                            renderer = renderer,
                        )
                        val metrics = remember {
                            createTestMetrics(
                                widthDp = 800.dp,
                                heightDp = 1280.dp,
                                isTablet = true,
                                topStartAvailableWidth = 360.dp,
                            )
                        }
                        Box(modifier = Modifier.width(360.dp)) {
                            with(worldState) {
                                WorldHudTopEssentialsChips(metrics = metrics)
                            }
                        }
                    }
                }
            }
            composeRule.waitForIdle()

            val barBounds = composeRule.onNodeWithTag("world_top_essentials_bar").getUnclippedBoundsInRoot()
            assertTrue(
                "Constrained tablet top bar in BOTH mode must stay single-row (~48dp, not 102dp), got ${barBounds.height}",
                barBounds.height <= 56.dp,
            )
        } finally {
            host.setClockDisplayMode(ClockDisplayMode.LOCAL)
        }
    }

    @Test
    fun continuousMovementAndGuidanceFloatUpdatesDoNotRecomposeSiblingTopEssentialsChips() {
        val probe = WorldHudTopEssentialsPerfProbe()
        val beaconPos = Vec3(128f, 140f, 25f)
        val beacon = WorldBeacon(label = "Sunset Lamp v3", position = beaconPos)
        val target = SpatialWayfindingTarget(
            id = "beacon:sunset",
            label = "Sunset Lamp v3",
            position = beaconPos,
            source = SpatialTargetSource.BEACON,
        )
        setSessionFlow<Vec3?>(host.session, "_agentPosition", Vec3(128.0f, 128.0f, 25.0f))
        host.haptics.setWayfindingHapticsEnabled(false)
        host.setActiveBeacon(beacon)
        setWayfindingGuidanceState(
            WayfindingGuidanceState(
                activeTarget = target,
                distanceMeters = 12.0f,
                bearingErrorDegrees = 90.0f,
                isBearingLocked = false,
                isArrived = false,
            ),
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldHudTopEssentialsPerfProbe provides probe) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    val worldState = rememberTestWorldScreenState(
                        app = app,
                        host = host,
                        renderer = renderer,
                    )
                    val metrics = remember {
                        createTestMetrics(
                            widthDp = 800.dp,
                            heightDp = 1280.dp,
                            isTablet = true,
                            topStartAvailableWidth = 680.dp,
                        )
                    }
                    Box(modifier = Modifier.width(680.dp)) {
                        with(worldState) {
                            WorldHudTopEssentialsChips(metrics = metrics)
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val beaconChip = composeRule.onNodeWithTag("world_clear_beacon_chip")
            .assertIsDisplayed()
            .assertContentDescriptionEquals("Clear beacon: Sunset Lamp v3, 12 meters")
        val compassChip = composeRule.onNodeWithTag("world_compass_guidance_chip")
            .assertIsDisplayed()
            .assertContentDescriptionEquals(app.getString(FeatureWorldToolsR.string.world_compass_guidance_chip_cd_off))
        val _ = composeRule.onNodeWithTag("world_quick_prefs_chip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_tools_menu_chip").assertIsDisplayed()

        val initialChipsContent = probe.chipsContentCompositions
        val initialQuickPrefs = probe.quickPrefsChipCompositions
        val initialToolsMenu = probe.toolsMenuChipCompositions
        val initialBeacon = probe.activeBeaconChipCompositions
        val initialCompass = probe.compassGuidanceChipCompositions
        assertTrue("Expected initial chipsContent composition", initialChipsContent >= 1)
        assertTrue("Expected initial quick prefs composition", initialQuickPrefs >= 1)
        assertTrue("Expected initial tools menu composition", initialToolsMenu >= 1)
        assertTrue("Expected initial beacon composition", initialBeacon >= 1)
        assertTrue("Expected initial compass composition", initialCompass >= 1)

        // Emit 20 continuous sub-meter agentPosition updates (still rounding to 12 m) and 20
        // continuous WayfindingGuidanceState float updates (distanceMeters & bearingErrorDegrees).
        for (i in 1..20) {
            composeRule.runOnIdle {
                val subMeterY = 128.0f + i * 0.02f
                setSessionFlow<Vec3?>(host.session, "_agentPosition", Vec3(128.0f, subMeterY, 25.0f))
                setWayfindingGuidanceState(
                    WayfindingGuidanceState(
                        activeTarget = target,
                        distanceMeters = 12.0f - i * 0.02f,
                        bearingErrorDegrees = 90.0f - i * 0.8f,
                        isBearingLocked = false,
                        isArrived = false,
                    ),
                )
            }
            composeRule.waitForIdle()
        }

        assertEquals(
            "chipsContent must recompose 0 times during 20 continuous movement/guidance float updates",
            0,
            probe.chipsContentCompositions - initialChipsContent,
        )
        assertEquals(
            "world_quick_prefs_chip must recompose 0 times during 20 continuous movement/guidance float updates",
            0,
            probe.quickPrefsChipCompositions - initialQuickPrefs,
        )
        assertEquals(
            "world_tools_menu_chip must recompose 0 times during 20 continuous movement/guidance float updates",
            0,
            probe.toolsMenuChipCompositions - initialToolsMenu,
        )
        assertEquals(
            "WorldActiveBeaconHudChip must recompose 0 times during sub-meter updates within 12 m",
            0,
            probe.activeBeaconChipCompositions - initialBeacon,
        )
        assertEquals(
            "WorldCompassGuidanceHudChip must recompose 0 times when only continuous float fields change",
            0,
            probe.compassGuidanceChipCompositions - initialCompass,
        )

        // Crossing a 1 m boundary updates only the beacon chip (12 m -> 11 m), leaving siblings idle.
        composeRule.runOnIdle {
            setSessionFlow<Vec3?>(host.session, "_agentPosition", Vec3(128.0f, 129.0f, 25.0f))
        }
        composeRule.waitForIdle()
        val _ = beaconChip.assertContentDescriptionEquals("Clear beacon: Sunset Lamp v3, 11 meters")
        val distanceBounds = composeRule.onNodeWithTag("world_clear_beacon_distance", useUnmergedTree = true)
            .assertExists()
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected distance suffix to render with positive width (width=${distanceBounds.width})",
            distanceBounds.width > 0.dp,
        )
        assertEquals(0, probe.chipsContentCompositions - initialChipsContent)
        assertEquals(0, probe.quickPrefsChipCompositions - initialQuickPrefs)
        assertEquals(0, probe.toolsMenuChipCompositions - initialToolsMenu)
        assertEquals(0, probe.compassGuidanceChipCompositions - initialCompass)
        assertEquals(1, probe.activeBeaconChipCompositions - initialBeacon)

        val beaconAfterStep = probe.activeBeaconChipCompositions

        // Enabling wayfinding haptics recomposes only the compass chip and updates its CD.
        composeRule.runOnIdle {
            host.haptics.setWayfindingHapticsEnabled(true)
        }
        composeRule.waitForIdle()
        val _ = compassChip.assertContentDescriptionEquals(app.getString(FeatureWorldToolsR.string.world_compass_guidance_chip_cd_on))
        assertEquals(0, probe.chipsContentCompositions - initialChipsContent)
        assertEquals(0, probe.quickPrefsChipCompositions - initialQuickPrefs)
        assertEquals(0, probe.toolsMenuChipCompositions - initialToolsMenu)
        assertEquals(0, probe.activeBeaconChipCompositions - beaconAfterStep)
        assertEquals(1, probe.compassGuidanceChipCompositions - initialCompass)

        val compassAfterEnable = probe.compassGuidanceChipCompositions

        // Locking bearing recomposes only the compass chip and updates its label & CD.
        composeRule.runOnIdle {
            setWayfindingGuidanceState(
                WayfindingGuidanceState(
                    activeTarget = target,
                    distanceMeters = 11.0f,
                    bearingErrorDegrees = 2.0f,
                    isBearingLocked = true,
                    isArrived = false,
                ),
            )
        }
        composeRule.waitForIdle()
        val _ = compassChip
            .assertIsDisplayed()
            .assertIsOn()
            .assertContentDescriptionEquals(app.getString(FeatureWorldToolsR.string.world_compass_guidance_chip_cd_locked))
        assertEquals(0, probe.chipsContentCompositions - initialChipsContent)
        assertEquals(0, probe.quickPrefsChipCompositions - initialQuickPrefs)
        assertEquals(0, probe.toolsMenuChipCompositions - initialToolsMenu)
        assertEquals(0, probe.activeBeaconChipCompositions - beaconAfterStep)
        assertEquals(1, probe.compassGuidanceChipCompositions - compassAfterEnable)
    }

    @Test
    fun tourStopGuidanceUpdatesWithoutActiveBeaconDoNotRecomposeSiblingChips() {
        val probe = WorldHudTopEssentialsPerfProbe()
        val tourStopTarget = SpatialWayfindingTarget(
            id = "tour:stop-1",
            label = "Gallery Plaza",
            position = Vec3(160f, 128f, 25f),
            source = SpatialTargetSource.TOUR_STOP,
        )
        setSessionFlow<Vec3?>(host.session, "_agentPosition", Vec3(128.0f, 128.0f, 25.0f))
        host.haptics.setWayfindingHapticsEnabled(false)
        host.setActiveBeacon(null)
        setWayfindingGuidanceState(
            WayfindingGuidanceState(
                activeTarget = tourStopTarget,
                distanceMeters = 32.0f,
                bearingErrorDegrees = 45.0f,
                isBearingLocked = false,
                isArrived = false,
            ),
        )

        composeRule.setContent {
            CompositionLocalProvider(LocalWorldHudTopEssentialsPerfProbe provides probe) {
                LinkpointTheme(
                    palette = Palettes.byKey("ink"),
                    layout = LayoutPacks.byKey("polished"),
                ) {
                    val worldState = rememberTestWorldScreenState(
                        app = app,
                        host = host,
                        renderer = renderer,
                    )
                    val metrics = remember {
                        createTestMetrics(
                            widthDp = 800.dp,
                            heightDp = 1280.dp,
                            isTablet = true,
                            topStartAvailableWidth = 680.dp,
                        )
                    }
                    Box(modifier = Modifier.width(680.dp)) {
                        with(worldState) {
                            WorldHudTopEssentialsChips(metrics = metrics)
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("world_clear_beacon_chip").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("world_compass_guidance_chip")
            .assertIsDisplayed()
            .assertContentDescriptionEquals(app.getString(FeatureWorldToolsR.string.world_compass_guidance_chip_cd_off))

        val initialChipsContent = probe.chipsContentCompositions
        val initialQuickPrefs = probe.quickPrefsChipCompositions
        val initialToolsMenu = probe.toolsMenuChipCompositions
        val initialCompass = probe.compassGuidanceChipCompositions

        for (i in 1..20) {
            composeRule.runOnIdle {
                setSessionFlow<Vec3?>(host.session, "_agentPosition", Vec3(128.0f + i * 0.5f, 128.0f, 25.0f))
                setWayfindingGuidanceState(
                    WayfindingGuidanceState(
                        activeTarget = tourStopTarget,
                        distanceMeters = 32.0f - i * 0.5f,
                        bearingErrorDegrees = 45.0f - i * 1.1f,
                        isBearingLocked = false,
                        isArrived = false,
                    ),
                )
            }
            composeRule.waitForIdle()
        }

        assertEquals(0, probe.chipsContentCompositions - initialChipsContent)
        assertEquals(0, probe.quickPrefsChipCompositions - initialQuickPrefs)
        assertEquals(0, probe.toolsMenuChipCompositions - initialToolsMenu)
        assertEquals(0, probe.compassGuidanceChipCompositions - initialCompass)
    }
}
