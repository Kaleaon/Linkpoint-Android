package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.net.GridCapabilityProfile
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.MapTiles
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.tools.ResolvedContactSetInfo
import app.linkpoint.viewer.KeywordAlertConfig
import app.linkpoint.viewer.KeywordAlertMatcher
import app.linkpoint.viewer.KeywordAlertScope
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.world.ExternalPresentationState
import app.linkpoint.viewer.world.WorldStats
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.TimeZone
import java.util.UUID
import kotlin.math.PI

object PipBoyVisualSnapshotSpec : DefaultRoborazziVisualSnapshotSpec(
    suiteClassName = "PipBoyVisualSnapshotTest",
    testMethodNames = listOf(
        "compactFlipPhone320dpPipBoyShellTelemetryCollapsed",
        "compactFlipPhone320dpPipBoyShellTelemetryExpanded",
        "compactLandscape640dpPipBoyChatSubViewTopDocked",
        "compactLandscape640dpPipBoyInventoryTopDocked",
        "compactLandscape640dpPipBoyPeopleHubTopDocked",
        "compactLandscape640dpPipBoyShellRail",
        "compactPhone360dpPipBoyAvatarHealthSheet",
        "compactPhone360dpPipBoyChatTranscript",
        "compactPhone360dpPipBoyChatTranscriptManualLight",
        "compactPhone360dpPipBoyInventoryTerminal",
        "compactPhone360dpPipBoyInventoryTerminalGridOpenSim",
        "compactPhone360dpPipBoyInventoryTerminalManualLight",
        "compactPhone360dpPipBoyInventoryTerminalMultiSelect",
        "compactPhone360dpPipBoyLoginFontScale200",
        "compactPhone360dpPipBoyShell",
        "compactPhone360dpPipBoyShellFontScale150",
        "compactPhone360dpPipBoyShellFontScale200",
        "compactPhone360dpPipBoyShellHighContrast",
        "compactPhone360dpPipBoyShellManualLight",
        "compactPhone360dpPipBoyShellManualLightHighContrast",
        "compactPhone360dpPipBoySoundRadarOverlay",
        "compactPhone360dpPipBoySoundRadarOverlayManualLight",
        "compactPhone360dpPipBoyWorldHud",
        "compactPhone360dpPipBoyWorldHudHighContrast",
        "compactPhone360dpPipBoyWorldHudManualLight",
        "compactPhone360dpPipBoyWorldHudManualLightHighContrast",
        "compactPhone360dpPipBoyWorldInShellHud",
        "compactPhone360dpPipBoyWorldInShellHudFontScale150",
        "compactPhone360dpPipBoyWorldInShellHudFontScale200",
        "compactPhone360dpPipBoyWorldInShellHudManualLight",
        "compactPhone360dpPipBoyWorldInShellHudTelemetryExpanded",
        "compactPhone360dpPipBoyWorldLagMeterOverlay",
        "compactPhone360dpPipBoyWorldMapScreen",
        "compactPhone360dpPipBoyWorldMapScreenManualLight",
        "compactPhone360dpPipBoyWorldPerformanceMonitorOverlay",
        "compactPhone360dpPipBoyWorldRadialPieMenu",
        "compactPhone360dpPipBoyWorldRadialPieMenuManualLight",
        "compactPhone360dpPipBoyWorldStatsAndPerformanceOverlay",
        "compactPhone360dpPipBoyWorldTelemetrySimpleManualLight",
        "compactPhone360dpPipBoyWorldTouchCockpit",
        "compactPhone360dpPipBoyWorldTouchCockpitManualLight",
        "foldable720dpBookPosturePipBoySplitHost",
        "foldable720dpTabletopPosturePipBoyCockpitPane",
        "foldable720dpTabletopPosturePipBoySplitHost",
        "tablet1024dpPipBoyFriendsSplitRadarHeader",
        "tablet1024dpPipBoyInventoryTerminalSplitPane",
        "tablet1024dpPipBoySplitCollapsedRail",
        "tablet1024dpPipBoyWideRailShell",
        "tablet1024x600dpPipBoyWorldInShellHud",
        "wideCompactLandscape844dpPipBoyShellMergedHeaderRail",
    ),
)

/**
 * Deterministic Roborazzi visual snapshot tests for the Pip-Boy layout pack
 * ([LayoutPacks.PIP_BOY] / [NavChrome.PIP_BOY]) across compact portrait phone
 * (`w360dp-h800dp`), compact landscape rail (`w640dp-h360dp-land`), wide compact-height
 * merged-header rail (`w844dp-h390dp-land`), foldable `BOOK` and `TABLETOP` postures
 * (`w720dp-h900dp-port`), wide-rail tablet (`w1024dp-h768dp-land`, `w1024dp-h600dp-land`),
 * `1.5x` and `2.0x` accessibility font scaling, the light `pipboy_manual` palette with CRT
 * scanlines, compact, multi-select, and split-pane [PipBoyInventoryTerminal], Pip-Boy world HUD
 * overlays ([WorldMinimapOverlay], [VirtualTouchJoystick], [WorldChatBar]), tactical and map
 * surfaces ([SoundRadarOverlay], [WorldTouchCockpit], [MapScreen]), telemetry HUDs
 * ([AvatarHealthSheet], [WorldPerformanceMonitorOverlay], [WorldLagMeterOverlay],
 * [WorldStatsAndPerformanceOverlay] in both `SIMPLE` and `ADVANCED` verbosity), and Pip-Boy chat
 * transcripts ([TranscriptList]).
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35, pinned
 *   `1.0f` font scale (except the `1.5x` and `2.0x` accessibility scaling tests), UTC timezone,
 *   and native graphics (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`).
 * - Uses a 1% perceptual diff threshold (`changeThreshold = 0.01f`) to absorb sub-pixel font
 *   antialiasing differences across host JVMs while catching CRT scanline, telemetry bar,
 *   notched dock, split-pane inspector, and HUD regressions.
 *
 * Local commands:
 * - Record / update Pip-Boy golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*PipBoyVisualSnapshotTest" --dependency-verification=strict`
 * - Verify Pip-Boy snapshots against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*PipBoyVisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PipBoyVisualSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val testName = TestName()

    private val pipBoyPack by lazy { LayoutPacks.PIP_BOY }
    private val pipBoyGreenPalette by lazy { Palettes.byKey("pipboy_green") }
    private val pipBoyManualPalette by lazy { Palettes.byKey("pipboy_manual") }
    private lateinit var previousTimeZone: TimeZone

    @Before
    fun pinUtcTimeZone() {
        previousTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After
    fun restoreTimeZone() {
        TimeZone.setDefault(previousTimeZone)
    }

    private fun advanceDeterministicFrames(
        frameCount: Int = 4,
        settleTimeMs: Long = 0L,
    ) {
        if (settleTimeMs > 0L) {
            composeRule.mainClock.advanceTimeBy(settleTimeMs)
        }
        repeat(frameCount) {
            ShadowLooper.idleMainLooper()
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    private fun captureRootSnapshot(
        frameCount: Int = 4,
        settleTimeMs: Long = 0L,
        fontScale: Float? = null,
        postureKind: DevicePostureKind = DevicePostureKind.FLAT,
        hingeBoundsPx: HingeBoundsPx? = null,
    ) {
        advanceDeterministicFrames(frameCount = frameCount, settleTimeMs = settleTimeMs)
        val configName = PipBoyVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            fontScale = fontScale,
            postureKind = postureKind,
            hingeBoundsPx = hingeBoundsPx,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(
        session: ViewerSession,
        fieldName: String,
        value: T,
    ) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun seedDeterministicShellSession(host: ViewerHost) {
        host.networkMonitor.setOnlineStatus(true)
        setSessionFlow(host.session, "_agentPosition", Vec3(128f, 128f, 25f))
        setSessionFlow(
            host.session,
            "_simTelemetry",
            SimTelemetry(
                simFps = 45.0f,
                timeDilation = 1.0f,
                physicsFps = 45.0f,
                pingRttMs = 42L,
                activeAgents = 12,
                activeScripts = 84,
                updatedAtMs = FIXED_TIMESTAMP_MS,
            ),
        )
        setSessionFlow(
            host.session,
            "_presenceConfig",
            PresenceConfig(status = PresenceStatus.ONLINE),
        )
    }

    private fun seedDeterministicRegion(host: ViewerHost) {
        setSessionFlow(
            host.session,
            "_region",
            RegionInfo(
                name = "Ahern",
                access = 13,
                handle = MapTiles.regionHandle(1000, 1000),
                waterHeight = 20f,
            ),
        )
    }

    private fun sampleWorldStats(): WorldStats = WorldStats(
        fps = 60,
        targetFps = 60,
        frameTimeMs = 16.6f,
        vramUsedMb = 384,
        drawCalls = 980,
        triangleCount = 142_000,
        drawn = 240,
        objectsInRegion = 420,
        avatars = 12,
        frameSampleCount = 60,
        p50FrameMs = 16.2f,
        p95FrameMs = 18.4f,
        p99FrameMs = 20.1f,
    )

    private fun sampleLiveHealthySimTelemetry(nowMs: Long): SimTelemetry = SimTelemetry(
        simFps = 45.0f,
        timeDilation = 1.0f,
        physicsFps = 45.0f,
        pingRttMs = 42L,
        packetLossRatio = 0.0f,
        activeAgents = 12,
        activeScripts = 420,
        updatedAtMs = nowMs - 500L,
        frameTimeMs = 22.1f,
        netTimeMs = 0.8f,
        physicsTimeMs = 1.2f,
        scriptsTimeMs = 4.5f,
        agentTimeMs = 0.9f,
        imageTimeMs = 0.6f,
    )

    private fun sampleInventoryState(): InventoryState {
        val jacketItem = InventoryItem(
            id = ITEM_JUMPSUIT_ID,
            parentId = OUTFITS_FOLDER_ID,
            name = "Vault Jumpsuit",
            assetType = InventoryActionLogic.ASSET_CLOTHING,
            invType = 5,
            description = "Standard issue Vault 101 jumpsuit",
            assetId = null,
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_MODIFY,
        )
        val rifleObject = InventoryItem(
            id = ITEM_LASER_PISTOL_ID,
            parentId = OUTFITS_FOLDER_ID,
            name = "Laser Pistol",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "Sidearm attachment",
            assetId = null,
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_TRANSFER,
        )
        val landmarkItem = InventoryItem(
            id = ITEM_LANDMARK_ID,
            parentId = OUTFITS_FOLDER_ID,
            name = "Megaton Plaza",
            assetType = InventoryActionLogic.ASSET_LANDMARK,
            invType = 3,
            description = "Town square landing point",
            assetId = null,
            ownerMask = InventoryItem.PERM_COPY,
        )
        val inboxGift = InventoryItem(
            id = ITEM_NUKA_COLA_ID,
            parentId = INBOX_FOLDER_ID,
            name = "Nuka Cola Bottle",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "",
            assetId = null,
            ownerMask = InventoryItem.PERM_COPY,
        )
        return InventoryState(
            rootId = ROOT_FOLDER_ID,
            folders = linkedMapOf(
                ROOT_FOLDER_ID to InventoryFolder(ROOT_FOLDER_ID, null, "My Inventory", 8, 1),
                OUTFITS_FOLDER_ID to InventoryFolder(OUTFITS_FOLDER_ID, ROOT_FOLDER_ID, "Gear Locker", -1, 1),
                INBOX_FOLDER_ID to InventoryFolder(INBOX_FOLDER_ID, ROOT_FOLDER_ID, "Received Items", 50, 1),
            ),
            items = linkedMapOf(
                OUTFITS_FOLDER_ID to listOf(jacketItem, rifleObject, landmarkItem),
                INBOX_FOLDER_ID to listOf(inboxGift),
            ),
            loaded = setOf(ROOT_FOLDER_ID, OUTFITS_FOLDER_ID, INBOX_FOLDER_ID),
        )
    }

    @Composable
    private fun PipBoyDeterministicFixture(
        palette: PaletteDef = pipBoyGreenPalette,
        fontScale: Float = 1.0f,
        crtEffectsEnabled: Boolean = true,
        highContrastOverride: Boolean? = null,
        content: @Composable () -> Unit,
    ) {
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            LocalDecorativeMotionAllowed provides false,
            LocalCrtEffectsEnabled provides crtEffectsEnabled,
        ) {
            LinkpointTheme(
                palette = palette,
                layout = pipBoyPack,
                highContrastOverride = highContrastOverride,
            ) {
                content()
            }
        }
    }

    @Composable
    private fun PipBoyShellFixture(
        host: ViewerHost,
        isWide: Boolean,
        isCompactHeight: Boolean = false,
        palette: PaletteDef = pipBoyGreenPalette,
        fontScale: Float = 1.0f,
        crtEffectsEnabled: Boolean = true,
        highContrastOverride: Boolean? = null,
        selectedDestination: NavDestination = NavDestination.CHAT,
        title: String = "Local Chat",
        subtitle: String = "Ahern (128, 128)",
        content: @Composable () -> Unit,
    ) {
        PipBoyDeterministicFixture(
            palette = palette,
            fontScale = fontScale,
            crtEffectsEnabled = crtEffectsEnabled,
            highContrastOverride = highContrastOverride,
        ) {
            val state = ShellChromeState(
                title = title,
                subtitle = subtitle,
                balance = "L$ 1,250",
                isWide = isWide,
                isCompactHeight = isCompactHeight,
                snack = remember { SnackbarHostState() },
                host = host,
                destinationBadges = mapOf(NavDestination.CHAT to 3),
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = selectedDestination,
                onSelectDestination = {},
                layout = LocalLinkpointLayout.current,
                look = LocalLinkpointLook.current,
            )
            LinkpointNavChromeShell(
                navChrome = NavChrome.PIP_BOY,
                state = state,
                content = content,
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyShell() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = false,
                selectedDestination = NavDestination.CHAT,
                title = "Status",
                subtitle = "Ahern (128, 128)",
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedToolPanel(
                        title = "Region Telemetry",
                        subtitle = "Vault-Tec Link // Active",
                        onClose = {},
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "SIM FPS: 45.0 · DILATION: 1.00 · PING: 42 MS",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "SECTOR: AHERN (128, 128, 25) · CRT SCANLINES ON",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    private fun captureCompactFlipPhone320dpPipBoyShell(expandTelemetry: Boolean) {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = false,
                isCompactHeight = true,
                selectedDestination = NavDestination.INVENTORY,
                title = "Inventory",
                subtitle = "Ahern (128, 128)",
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ThemedToolPanel(
                        title = "Compact Flip Console",
                        subtitle = "Vault-Tec Link // Active",
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "On-demand telemetry toggle stays accessible in single-line header.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        if (expandTelemetry) {
            advanceDeterministicFrames(frameCount = 4)
            val _ = composeRule.onNodeWithTag("shell_pipboy_telemetry_toggle").performClick()
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun compactFlipPhone320dpPipBoyShellTelemetryCollapsed() {
        captureCompactFlipPhone320dpPipBoyShell(expandTelemetry = false)
    }

    @Test
    @Config(qualifiers = "w320dp-h533dp")
    fun compactFlipPhone320dpPipBoyShellTelemetryExpanded() {
        captureCompactFlipPhone320dpPipBoyShell(expandTelemetry = true)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscape640dpPipBoyShellRail() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = false,
                isCompactHeight = true,
                selectedDestination = NavDestination.CHAT,
                title = "Comms",
                subtitle = "Ahern Sandbox",
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ThemedToolPanel(
                        title = "Compact Landscape Rail",
                        subtitle = "Telemetry Docked in Start Rail",
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Start rail navigation and compact telemetry block fit cleanly without overlap.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscape640dpPipBoyChatSubViewTopDocked() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        host.subViews.reset()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = false,
                isCompactHeight = true,
                selectedDestination = NavDestination.CHAT,
                title = "Comms",
                subtitle = "Ahern Sandbox",
            ) {
                val suppressTop = shouldSuppressTopSubViewBar(
                    navChrome = LocalLinkpointLayout.current.navChrome,
                    screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                    useStartRail = LocalShellCompactHeightPolicy.current.useStartRail,
                    inSplitPane = LocalInSplitCockpitPane.current,
                )
                Column(Modifier.fillMaxSize()) {
                    if (!suppressTop) {
                        SubViewBarHost(
                            host = host,
                            screenKey = ScreenSubViewRegistry.SCREEN_CHAT,
                        )
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ThemedToolPanel(
                            title = "Local Channel",
                            subtitle = "Start Rail + Top-Docked Sub-Views",
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "Sub-view tabs dock at top when shell_pipboy_rail is active.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscape640dpPipBoyPeopleHubTopDocked() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        host.subViews.reset()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = false,
                isCompactHeight = true,
                selectedDestination = NavDestination.FRIENDS,
                title = "People",
                subtitle = "Ahern Sandbox",
            ) {
                PeopleHubScreen(host = host)
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscape640dpPipBoyInventoryTopDocked() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        setSessionFlow(host.session, "_inventory", sampleInventoryState())
        host.subViews.reset()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = false,
                isCompactHeight = true,
                selectedDestination = NavDestination.INVENTORY,
                title = "Inventory",
                subtitle = "Ahern Sandbox",
            ) {
                InventoryScreen(host = host)
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpPipBoyWideRailShell() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = true,
                selectedDestination = NavDestination.INVENTORY,
                title = "Inventory",
                subtitle = "Ahern (128, 128)",
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ThemedToolPanel(
                        title = "PIP-OS Console",
                        subtitle = "Wide Rail & Bottom Telemetry Strip",
                        onClose = {},
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "PRIMARY CHANNEL: REGION TELEMETRY & ASSET SYNC",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "ACTIVE AGENTS: 12 · SCRIPTS: 84 · BALANCE: L$ 1,250",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    ThemedToolPanel(
                        title = "Phosphor Diagnostics",
                        subtitle = "Canonical pipboy_green Palette",
                        collapsible = true,
                        expanded = true,
                        onToggleExpanded = {},
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "CRT OVERLAY: ENABLED · CONTRAST: WCAG AA VERIFIED",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyShellFontScale150() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = false,
                fontScale = 1.5f,
                selectedDestination = NavDestination.CHAT,
                title = "Status",
                subtitle = "Ahern (128, 128)",
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedToolPanel(
                        title = "Accessibility 1.5x",
                        subtitle = "Telemetry & Bottom Dock Fit",
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Telemetry strip and notched bottom tabs remain legible at 1.5x font scale.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        captureRootSnapshot(fontScale = 1.5f)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyShellManualLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = false,
                palette = pipBoyManualPalette,
                crtEffectsEnabled = true,
                selectedDestination = NavDestination.CHAT,
                title = "Field Manual",
                subtitle = "Ahern (128, 128)",
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedToolPanel(
                        title = "Pip-Boy Manual Light",
                        subtitle = "Light-Mode CRT Scanlines & Contrast",
                        onClose = {},
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Paper-manual palette renders light scanlines with crisp ink legibility.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "PALETTE: PIPBOY_MANUAL · CRT EFFECTS: ENABLED",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpPipBoyInventoryTerminalSplitPane() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        setSessionFlow(host.session, "_inventory", sampleInventoryState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyDeterministicFixture {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    InventoryScreen(host = host)
                }
            }
        }
        advanceDeterministicFrames(frameCount = 6)
        val _ = composeRule.onNodeWithText("Gear Locker").performClick()
        advanceDeterministicFrames(frameCount = 4)
        val _ = composeRule.onNodeWithText("Vault Jumpsuit").performClick()
        captureRootSnapshot(frameCount = 4)
    }

    @Composable
    private fun PipBoyWorldHudContent(host: ViewerHost) {
        val nearbyAvatars = listOf(
            NearbyAvatar(
                id = AVATAR_OVERSEER_ID,
                name = "Overseer",
                x = 136,
                y = 140,
                z = 25,
                distance = 14.4,
            ),
            NearbyAvatar(
                id = AVATAR_SCOUT_ID,
                name = "Vault Scout",
                x = 116,
                y = 122,
                z = 25,
                distance = 13.4,
            ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(12.dp),
        ) {
            WorldMinimapOverlay(
                state = MiniMapState(visible = true, showChatRings = true),
                selfPos = Vec3(128f, 128f, 25f),
                selfId = AVATAR_SELF_ID,
                cameraYawRad = 0f,
                nearbyAvatars = nearbyAvatars,
                rlvaCanShowMinimap = true,
                rlvaCanShowLocation = true,
                onTapWalk = { _, _ -> },
                onLongPressTeleport = { _, _ -> },
                onCycleZoom = {},
                onToggleRotate = {},
                onClose = {},
                compact = false,
                modifier = Modifier.align(Alignment.TopEnd),
            )
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Start,
                ) {
                    VirtualTouchJoystick(
                        horizontalMode = JoystickHorizontalMode.TURN,
                        onStateChanged = {},
                    )
                }
                WorldChatBar(
                    host = host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                    compactLayout = true,
                )
            }
        }
    }

    @Composable
    private fun PipBoyChatTranscriptContent() {
        val contactSet = ContactSet(id = "vip", name = "VIP", colorArgb = 0xFF33FF66L)
        val messages = listOf(
            TranscriptMessage(
                id = 101L,
                senderId = CHAT_SENDER_ID,
                senderHeader = "Vault Dweller",
                actionSenderName = "Vault Dweller",
                bodyText = "Found a working water chip near the sector.",
                outgoing = false,
                timestampMs = FIXED_TIMESTAMP_MS,
                isObject = false,
                isHistorical = false,
            ),
            TranscriptMessage(
                id = 102L,
                senderId = null,
                senderHeader = "You",
                actionSenderName = "You",
                bodyText = "Copy that, heading back to the vault entrance.",
                outgoing = true,
                timestampMs = FIXED_TIMESTAMP_MS + 60_000L,
                isObject = false,
                isHistorical = false,
            ),
            TranscriptMessage(
                id = 103L,
                senderId = AVATAR_OVERSEER_ID,
                senderHeader = "Overseer",
                actionSenderName = "Overseer",
                bodyText = "Telemetry link nominal. Report when inside the airlock.",
                outgoing = false,
                timestampMs = FIXED_TIMESTAMP_MS + 120_000L,
                isObject = false,
                isHistorical = false,
            ),
        )
        val matcher = KeywordAlertMatcher.compile(
            config = KeywordAlertConfig(
                enabled = true,
                rawKeywords = "water chip",
                watchLocalChat = true,
            ),
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            TranscriptList(
                messages = messages,
                emptyMessage = "No messages",
                clipboardLabel = "Chat",
                rowTestTagPrefix = "local_chat_row_",
                resolveContactSet = { id, _ ->
                    if (id == CHAT_SENDER_ID) {
                        ResolvedContactSetInfo(
                            sets = listOf(contactSet),
                            primarySet = contactSet,
                            colorArgb = contactSet.colorArgb,
                            alias = null,
                        )
                    } else {
                        ResolvedContactSetInfo()
                    }
                },
                keywordMatcher = matcher,
                keywordScope = KeywordAlertScope.LOCAL_CHAT,
            )
        }
    }

    private fun captureCompactInventorySnapshot(
        palette: PaletteDef = pipBoyGreenPalette,
        crtEffectsEnabled: Boolean = true,
    ) {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        setSessionFlow(host.session, "_inventory", sampleInventoryState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = false,
                palette = palette,
                crtEffectsEnabled = crtEffectsEnabled,
                selectedDestination = NavDestination.INVENTORY,
                title = "Inventory",
                subtitle = "Ahern (128, 128)",
            ) {
                InventoryScreen(host = host)
            }
        }
        advanceDeterministicFrames(frameCount = 6)
        val _ = composeRule.onNodeWithText("Gear Locker").performClick()
        advanceDeterministicFrames(frameCount = 4)
        val _ = composeRule.onNodeWithText("Vault Jumpsuit").performClick()
        captureRootSnapshot(frameCount = 4)
    }

    private fun captureMapScreenSnapshot(
        palette: PaletteDef = pipBoyGreenPalette,
        crtEffectsEnabled: Boolean = true,
    ) {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        seedDeterministicRegion(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                PipBoyDeterministicFixture(
                    palette = palette,
                    crtEffectsEnabled = crtEffectsEnabled,
                ) {
                    MapScreen(host = host)
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    private fun captureRadialPieMenuSnapshot(
        palette: PaletteDef = pipBoyGreenPalette,
        crtEffectsEnabled: Boolean = true,
    ) {
        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = true,
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                PipBoyDeterministicFixture(
                    palette = palette,
                    crtEffectsEnabled = crtEffectsEnabled,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background),
                    ) {
                        WorldRadialPieMenuContent(
                            targetName = "Vault Terminal",
                            anchorXPx = null,
                            anchorYPx = null,
                            slices = slices,
                            onSelectAction = {},
                            onMoreActions = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyWorldRadialPieMenu() {
        captureRadialPieMenuSnapshot(
            palette = pipBoyGreenPalette,
            crtEffectsEnabled = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyWorldRadialPieMenuManualLight() {
        captureRadialPieMenuSnapshot(
            palette = pipBoyManualPalette,
            crtEffectsEnabled = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyWorldHud() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyDeterministicFixture {
                PipBoyWorldHudContent(host = host)
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyChatTranscript() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyDeterministicFixture {
                PipBoyChatTranscriptContent()
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    private fun captureSoundRadarOverlaySnapshot(
        palette: PaletteDef = pipBoyGreenPalette,
        crtEffectsEnabled: Boolean = true,
    ) {
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "voice:1",
                    kind = SoundRadarBlipKind.VOICE,
                    azimuthRad = 0f,
                    elevationRad = (PI / 3.0).toFloat(),
                    distanceMeters = 6f,
                    intensity = 0.85f,
                    label = "Vault Radio",
                ),
            ),
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyDeterministicFixture(
                palette = palette,
                crtEffectsEnabled = crtEffectsEnabled,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    SoundRadarOverlay(
                        blipsFlow = blipsFlow,
                        visible = true,
                        hudTopClearance = 80.dp,
                        hudBottomClearance = 120.dp,
                    )
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    private fun captureWorldTouchCockpitSnapshot(
        palette: PaletteDef = pipBoyGreenPalette,
        crtEffectsEnabled: Boolean = true,
    ) {
        val cameraRig = CameraRig()
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 1,
            activeDisplayName = "RobCo Terminal Display",
            activeDisplayWidthPx = 1920,
            activeDisplayHeightPx = 1080,
            externalSurfaceReady = true,
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyDeterministicFixture(
                palette = palette,
                crtEffectsEnabled = crtEffectsEnabled,
            ) {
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
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoySoundRadarOverlay() {
        captureSoundRadarOverlaySnapshot(
            palette = pipBoyGreenPalette,
            crtEffectsEnabled = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyWorldTouchCockpit() {
        captureWorldTouchCockpitSnapshot(
            palette = pipBoyGreenPalette,
            crtEffectsEnabled = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyWorldMapScreen() {
        captureMapScreenSnapshot(
            palette = pipBoyGreenPalette,
            crtEffectsEnabled = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyAvatarHealthSheet() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyDeterministicFixture {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(8.dp),
                ) {
                    AvatarHealthSheet(
                        host = host,
                        onResetSkeleton = {},
                        onClose = {},
                    )
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyWorldPerformanceMonitorOverlay() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyDeterministicFixture {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(12.dp),
                ) {
                    WorldPerformanceMonitorOverlay(
                        stats = sampleWorldStats(),
                        vramBudgetMb = 512,
                        preloadTelemetry = PredictivePreloadTelemetry(),
                        diagnosticHudEnabled = false,
                        onDisableOverlay = {},
                    )
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyWorldLagMeterOverlay() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyDeterministicFixture {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(12.dp),
                ) {
                    WorldLagMeterOverlay(
                        worldStats = sampleWorldStats(),
                        simTelemetry = sampleLiveHealthySimTelemetry(FIXED_TIMESTAMP_MS),
                        regionName = "Vault 101",
                        vramBudgetMb = 512,
                        onDisableOverlay = {},
                        initialExpanded = true,
                        nowMsOverride = FIXED_TIMESTAMP_MS,
                        telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                    )
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyWorldStatsAndPerformanceOverlay() {
        val statsFlow = MutableStateFlow(sampleWorldStats())
        val preloadFlow = MutableStateFlow(PredictivePreloadTelemetry())
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyDeterministicFixture {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(12.dp),
                ) {
                    WorldStatsAndPerformanceOverlay(
                        perfMonitorEnabled = false,
                        showRenderStats = true,
                        latestWorldStatsFlow = statsFlow,
                        preloadTelemetryFlow = preloadFlow,
                        vramBudgetMb = 512,
                        developerMode = false,
                        onDisablePerfMonitor = {},
                        telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                    )
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyInventoryTerminal() {
        captureCompactInventorySnapshot(
            palette = pipBoyGreenPalette,
            crtEffectsEnabled = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyWorldHudManualLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyDeterministicFixture(
                palette = pipBoyManualPalette,
                crtEffectsEnabled = true,
            ) {
                PipBoyWorldHudContent(host = host)
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyChatTranscriptManualLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyDeterministicFixture(
                palette = pipBoyManualPalette,
                crtEffectsEnabled = true,
            ) {
                PipBoyChatTranscriptContent()
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyWorldMapScreenManualLight() {
        captureMapScreenSnapshot(
            palette = pipBoyManualPalette,
            crtEffectsEnabled = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyInventoryTerminalManualLight() {
        captureCompactInventorySnapshot(
            palette = pipBoyManualPalette,
            crtEffectsEnabled = true,
        )
    }

    @Composable
    private fun PipBoyInShellWorldHudContent(
        host: ViewerHost,
        nearbyAvatars: List<NearbyAvatar>,
        compactChatBar: Boolean = true,
    ) {
        val shellOverlayInsets = LocalShellOverlayInsets.current
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .worldHudOverlayInsetPadding(shellOverlayInsets)
                .padding(12.dp),
        ) {
            WorldMinimapOverlay(
                state = MiniMapState(visible = true, showChatRings = true),
                selfPos = Vec3(128f, 128f, 25f),
                selfId = AVATAR_SELF_ID,
                cameraYawRad = 0f,
                nearbyAvatars = nearbyAvatars,
                rlvaCanShowMinimap = true,
                rlvaCanShowLocation = true,
                onTapWalk = { _, _ -> },
                onLongPressTeleport = { _, _ -> },
                onCycleZoom = {},
                onToggleRotate = {},
                onClose = {},
                compact = false,
                modifier = Modifier.align(Alignment.TopEnd),
            )
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Start,
                ) {
                    VirtualTouchJoystick(
                        horizontalMode = JoystickHorizontalMode.TURN,
                        onStateChanged = {},
                    )
                }
                WorldChatBar(
                    host = host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                    compactLayout = compactChatBar,
                )
            }
        }
    }

    private fun sampleNearbyAvatars(): List<NearbyAvatar> = listOf(
        NearbyAvatar(
            id = AVATAR_OVERSEER_ID,
            name = "Overseer",
            x = 136,
            y = 140,
            z = 25,
            distance = 14.4,
        ),
        NearbyAvatar(
            id = AVATAR_SCOUT_ID,
            name = "Vault Scout",
            x = 116,
            y = 122,
            z = 25,
            distance = 13.4,
        ),
    )

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyWorldInShellHud() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        val nearbyAvatars = sampleNearbyAvatars()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = false,
                selectedDestination = NavDestination.WORLD,
                title = "World",
                subtitle = "Ahern (128, 128)",
            ) {
                PipBoyInShellWorldHudContent(host = host, nearbyAvatars = nearbyAvatars)
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyWorldInShellHudTelemetryExpanded() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        val nearbyAvatars = sampleNearbyAvatars()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = false,
                selectedDestination = NavDestination.WORLD,
                title = "World",
                subtitle = "Ahern (128, 128)",
            ) {
                PipBoyInShellWorldHudContent(host = host, nearbyAvatars = nearbyAvatars)
            }
        }
        advanceDeterministicFrames(frameCount = 4)
        val _ = composeRule.onNodeWithTag("shell_pipboy_telemetry_toggle").performClick()
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyWorldInShellHudFontScale150() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        val nearbyAvatars = sampleNearbyAvatars()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = false,
                fontScale = 1.5f,
                selectedDestination = NavDestination.WORLD,
                title = "World",
                subtitle = "Ahern (128, 128)",
            ) {
                PipBoyInShellWorldHudContent(host = host, nearbyAvatars = nearbyAvatars)
            }
        }
        captureRootSnapshot(frameCount = 6, fontScale = 1.5f)
    }

    @Test
    fun tablet1024x600dpPipBoyWorldInShellHud() {
        RuntimeEnvironment.setQualifiers("w1024dp-h600dp-land")
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        val nearbyAvatars = sampleNearbyAvatars()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = true,
                selectedDestination = NavDestination.WORLD,
                title = "World",
                subtitle = "Ahern (128, 128)",
            ) {
                PipBoyInShellWorldHudContent(
                    host = host,
                    nearbyAvatars = nearbyAvatars,
                    compactChatBar = false,
                )
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    fun wideCompactLandscape844dpPipBoyShellMergedHeaderRail() {
        RuntimeEnvironment.setQualifiers("w844dp-h390dp-land")
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = true,
                isCompactHeight = true,
                selectedDestination = NavDestination.CHAT,
                title = "Comms",
                subtitle = "Ahern Sandbox",
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ThemedToolPanel(
                        title = "Merged Header Start Rail",
                        subtitle = "Wide Compact-Height Landscape",
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Header actions and compact telemetry fold into the start rail at 844x390dp.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun foldable720dpBookPosturePipBoySplitHost() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 350, top = 0, right = 370, bottom = 900),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                PipBoyDeterministicFixture {
                    val snack = remember { SnackbarHostState() }
                    val activeLayout = LocalLinkpointLayout.current
                    val activeLook = LocalLinkpointLook.current
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val isWide = shouldUseWideNavChrome(
                            availWidthDp = maxWidth.value,
                            posture = bookPosture,
                        )
                        val chromeState = ShellChromeState(
                            title = "Inventory",
                            subtitle = "Ahern (128, 128)",
                            balance = "L$ 1,250",
                            isWide = isWide,
                            snack = snack,
                            host = host,
                            destinationBadges = mapOf(NavDestination.CHAT to 3),
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.INVENTORY,
                            onSelectDestination = {},
                            layout = activeLayout,
                            look = activeLook,
                        )
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.PIP_BOY,
                            state = chromeState,
                        ) {
                            var containerOrigin by remember { mutableStateOf(Offset.Zero) }
                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .onGloballyPositioned { coords ->
                                        containerOrigin = coords.positionInWindow()
                                    },
                            ) {
                                NonWorldSplitHost(
                                    host = host,
                                    destination = NavDestination.INVENTORY,
                                    splitMode = SplitCockpitMode.BOOK,
                                    posture = bookPosture,
                                    containerOriginInWindow = containerOrigin,
                                    containerWidthPx = constraints.maxWidth.toFloat(),
                                    containerHeightPx = constraints.maxHeight.toFloat(),
                                    paneMode = PersistentSidePaneMode.BOTH,
                                    onCyclePaneMode = {},
                                    onSelectPaneMode = {},
                                    sidePaneVisible = true,
                                ) {
                                    Text("Inventory Primary")
                                }
                            }
                        }
                    }
                }
            }
        }
        captureRootSnapshot(
            frameCount = 6,
            postureKind = DevicePostureKind.BOOK,
            hingeBoundsPx = bookPosture.hingeBoundsPx,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun foldable720dpTabletopPosturePipBoyCockpitPane() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460),
            isSeparating = true,
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                PipBoyDeterministicFixture {
                    AdaptiveSplitCockpitPane(
                        host = host,
                        selected = SplitCockpitPane.CHAT,
                        onSelect = {},
                        onCollapse = {},
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        captureRootSnapshot(
            frameCount = 6,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyLoginFontScale200() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        host.networkMonitor.setOnlineStatus(true)
        host.setLayout(pipBoyPack.key)
        host.setPalette(pipBoyGreenPalette.key)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyDeterministicFixture(
                palette = pipBoyGreenPalette,
                fontScale = 2.0f,
                crtEffectsEnabled = true,
            ) {
                LoginScreen(host = host)
            }
        }
        captureRootSnapshot(fontScale = 2.0f)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyShellFontScale200() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = false,
                fontScale = 2.0f,
                selectedDestination = NavDestination.CHAT,
                title = "Status",
                subtitle = "Ahern (128, 128)",
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedToolPanel(
                        title = "Accessibility 2.0x",
                        subtitle = "Telemetry & Bottom Dock Fit",
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Telemetry strip and notched bottom tabs remain legible at 2.0x font scale.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        captureRootSnapshot(fontScale = 2.0f)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyWorldInShellHudFontScale200() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        val nearbyAvatars = sampleNearbyAvatars()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = false,
                fontScale = 2.0f,
                selectedDestination = NavDestination.WORLD,
                title = "World",
                subtitle = "Ahern (128, 128)",
            ) {
                PipBoyInShellWorldHudContent(
                    host = host,
                    nearbyAvatars = nearbyAvatars,
                    compactChatBar = true,
                )
            }
        }
        captureRootSnapshot(frameCount = 6, fontScale = 2.0f)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyWorldInShellHudManualLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        val nearbyAvatars = sampleNearbyAvatars()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = false,
                palette = pipBoyManualPalette,
                crtEffectsEnabled = true,
                selectedDestination = NavDestination.WORLD,
                title = "World",
                subtitle = "Ahern (128, 128)",
            ) {
                PipBoyInShellWorldHudContent(
                    host = host,
                    nearbyAvatars = nearbyAvatars,
                    compactChatBar = true,
                )
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoySoundRadarOverlayManualLight() {
        captureSoundRadarOverlaySnapshot(
            palette = pipBoyManualPalette,
            crtEffectsEnabled = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyWorldTouchCockpitManualLight() {
        captureWorldTouchCockpitSnapshot(
            palette = pipBoyManualPalette,
            crtEffectsEnabled = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyWorldTelemetrySimpleManualLight() {
        val statsFlow = MutableStateFlow(sampleWorldStats())
        val preloadFlow = MutableStateFlow(PredictivePreloadTelemetry())
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyDeterministicFixture(
                palette = pipBoyManualPalette,
                crtEffectsEnabled = true,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    WorldLagMeterOverlay(
                        worldStats = sampleWorldStats(),
                        simTelemetry = sampleLiveHealthySimTelemetry(FIXED_TIMESTAMP_MS),
                        regionName = "Vault 101",
                        vramBudgetMb = 512,
                        onDisableOverlay = {},
                        initialExpanded = true,
                        nowMsOverride = FIXED_TIMESTAMP_MS,
                        telemetryVerbosity = TelemetryVerbosity.SIMPLE,
                    )
                    WorldStatsAndPerformanceOverlay(
                        perfMonitorEnabled = false,
                        showRenderStats = true,
                        latestWorldStatsFlow = statsFlow,
                        preloadTelemetryFlow = preloadFlow,
                        vramBudgetMb = 512,
                        developerMode = false,
                        onDisablePerfMonitor = {},
                        telemetryVerbosity = TelemetryVerbosity.SIMPLE,
                    )
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyInventoryTerminalMultiSelect() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        setSessionFlow(host.session, "_inventory", sampleInventoryState())
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = false,
                selectedDestination = NavDestination.INVENTORY,
                title = "Inventory",
                subtitle = "Ahern (128, 128)",
            ) {
                InventoryScreen(host = host)
            }
        }
        advanceDeterministicFrames(frameCount = 6)
        val _ = composeRule.onNodeWithText("Gear Locker").performClick()
        advanceDeterministicFrames(frameCount = 4)
        val _ = composeRule.onNodeWithText("Vault Jumpsuit").performTouchInput { longClick() }
        advanceDeterministicFrames(frameCount = 4)
        val _ = composeRule.onNodeWithTag("inventory_bulk_action_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("inventory_pipboy_inspector_fields").assertDoesNotExist()
        captureRootSnapshot(frameCount = 4)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyShellHighContrast() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = false,
                palette = pipBoyGreenPalette,
                crtEffectsEnabled = true,
                highContrastOverride = true,
                selectedDestination = NavDestination.CHAT,
                title = "Status",
                subtitle = "Ahern (128, 128)",
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedToolPanel(
                        title = "High Contrast CRT",
                        subtitle = "Pip-Boy Green // HC Active",
                        onClose = {},
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "High-contrast mode enforces 7:1 text and 4.5:1 chrome floors across Pip-Boy surfaces.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "PALETTE: PIPBOY_GREEN · HIGH CONTRAST: ENABLED",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyShellManualLightHighContrast() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = false,
                palette = pipBoyManualPalette,
                crtEffectsEnabled = true,
                highContrastOverride = true,
                selectedDestination = NavDestination.CHAT,
                title = "Field Manual",
                subtitle = "Ahern (128, 128)",
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedToolPanel(
                        title = "Manual Light HC",
                        subtitle = "Pip-Boy Manual // HC Active",
                        onClose = {},
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Light field-manual palette enforces high-contrast ink and border legibility.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "PALETTE: PIPBOY_MANUAL · HIGH CONTRAST: ENABLED",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyWorldHudHighContrast() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyDeterministicFixture(
                palette = pipBoyGreenPalette,
                crtEffectsEnabled = true,
                highContrastOverride = true,
            ) {
                PipBoyWorldHudContent(host = host)
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyWorldHudManualLightHighContrast() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyDeterministicFixture(
                palette = pipBoyManualPalette,
                crtEffectsEnabled = true,
                highContrastOverride = true,
            ) {
                PipBoyWorldHudContent(host = host)
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun foldable720dpTabletopPosturePipBoySplitHost() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 440, right = 720, bottom = 460),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                PipBoyDeterministicFixture {
                    val snack = remember { SnackbarHostState() }
                    val activeLayout = LocalLinkpointLayout.current
                    val activeLook = LocalLinkpointLook.current
                    BoxWithConstraints(Modifier.fillMaxSize()) {
                        val isWide = shouldUseWideNavChrome(
                            availWidthDp = maxWidth.value,
                            posture = tabletopPosture,
                        )
                        val chromeState = ShellChromeState(
                            title = "Inventory",
                            subtitle = "Ahern (128, 128)",
                            balance = "L$ 1,250",
                            isWide = isWide,
                            snack = snack,
                            host = host,
                            destinationBadges = mapOf(NavDestination.CHAT to 3),
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = NavDestination.INVENTORY,
                            onSelectDestination = {},
                            layout = activeLayout,
                            look = activeLook,
                        )
                        LinkpointNavChromeShell(
                            navChrome = NavChrome.PIP_BOY,
                            state = chromeState,
                        ) {
                            var containerOrigin by remember { mutableStateOf(Offset.Zero) }
                            BoxWithConstraints(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .onGloballyPositioned { coords ->
                                        containerOrigin = coords.positionInWindow()
                                    },
                            ) {
                                NonWorldSplitHost(
                                    host = host,
                                    destination = NavDestination.INVENTORY,
                                    splitMode = SplitCockpitMode.TABLETOP,
                                    posture = tabletopPosture,
                                    containerOriginInWindow = containerOrigin,
                                    containerWidthPx = constraints.maxWidth.toFloat(),
                                    containerHeightPx = constraints.maxHeight.toFloat(),
                                    paneMode = PersistentSidePaneMode.BOTH,
                                    onCyclePaneMode = {},
                                    onSelectPaneMode = {},
                                    sidePaneVisible = true,
                                ) {
                                    Text("Inventory Primary")
                                }
                            }
                        }
                    }
                }
            }
        }
        captureRootSnapshot(
            frameCount = 6,
            postureKind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = tabletopPosture.hingeBoundsPx,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPipBoyInventoryTerminalGridOpenSim() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        setSessionFlow(
            host.session,
            "_gridCapabilityProfile",
            GridCapabilityProfile(
                gridCacheKey = "osgrid",
                platform = GridPlatform.OPENSIM,
            ),
        )
        val baseState = sampleInventoryState()
        val suitcaseItem = InventoryItem(
            id = ITEM_SUITCASE_TOKEN_ID,
            parentId = SUITCASE_FOLDER_ID,
            name = "Hypergrid Compass",
            assetType = InventoryActionLogic.ASSET_OBJECT,
            invType = 6,
            description = "Portable OpenSim Hypergrid beacon",
            assetId = null,
            ownerMask = InventoryItem.PERM_COPY or InventoryItem.PERM_TRANSFER,
        )
        val openSimInventory = baseState.copy(
            folders = linkedMapOf<UUID, InventoryFolder>().apply {
                putAll(baseState.folders)
                put(
                    SUITCASE_FOLDER_ID,
                    InventoryFolder(
                        id = SUITCASE_FOLDER_ID,
                        parentId = ROOT_FOLDER_ID,
                        name = "My Suitcase",
                        typeDefault = ViewerSession.FT_SUITCASE,
                        version = 1,
                    ),
                )
            },
            items = linkedMapOf<UUID, List<InventoryItem>>().apply {
                putAll(baseState.items)
                put(SUITCASE_FOLDER_ID, listOf(suitcaseItem))
            },
            loaded = baseState.loaded + SUITCASE_FOLDER_ID,
            userProtectedFolderIds = setOf(OUTFITS_FOLDER_ID),
        )
        setSessionFlow(host.session, "_inventory", openSimInventory)
        host.subViews.reset()
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = false,
                selectedDestination = NavDestination.INVENTORY,
                title = "Inventory",
                subtitle = "OSGrid (128, 128)",
            ) {
                InventoryScreen(host = host)
            }
        }
        advanceDeterministicFrames(frameCount = 6)
        val _ = composeRule.onNodeWithTag("inventory_folder_actions_menu").performClick()
        advanceDeterministicFrames(frameCount = 4)
        val _ = composeRule.onNodeWithTag("inventory_layout_mode_toggle").performClick()
        advanceDeterministicFrames(frameCount = 4)
        composeRule.mainClock.autoAdvance = true
        val _ = composeRule.onNodeWithTag("inventory_content_grid")
            .performScrollToNode(hasTestTag("inventory_grid_folder_$OUTFITS_FOLDER_ID"))
        composeRule.mainClock.autoAdvance = false
        advanceDeterministicFrames(frameCount = 4)
        val _ = composeRule.onNodeWithTag(
            "inventory_grid_folder_protected_icon_$OUTFITS_FOLDER_ID",
            useUnmergedTree = true,
        ).assertIsDisplayed()
        captureRootSnapshot(frameCount = 4)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpPipBoyFriendsSplitRadarHeader() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = true,
                selectedDestination = NavDestination.FRIENDS,
                title = "Friends",
                subtitle = "Ahern (128, 128)",
            ) {
                var containerOrigin by remember { mutableStateOf(Offset.Zero) }
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { coords ->
                            containerOrigin = coords.positionInWindow()
                        },
                ) {
                    NonWorldSplitHost(
                        host = host,
                        destination = NavDestination.FRIENDS,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState(),
                        containerOriginInWindow = containerOrigin,
                        containerWidthPx = constraints.maxWidth.toFloat(),
                        containerHeightPx = constraints.maxHeight.toFloat(),
                        paneMode = PersistentSidePaneMode.MAP,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = true,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(12.dp),
                        ) {
                            ThemedToolPanel(
                                title = "Friends",
                                subtitle = "2 online · 3 total contacts",
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "Elena Vance — Ahern <134, 132, 25>",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpPipBoySplitCollapsedRail() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            PipBoyShellFixture(
                host = host,
                isWide = true,
                selectedDestination = NavDestination.FRIENDS,
                title = "Friends",
                subtitle = "Ahern (128, 128)",
            ) {
                var containerOrigin by remember { mutableStateOf(Offset.Zero) }
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { coords ->
                            containerOrigin = coords.positionInWindow()
                        },
                ) {
                    NonWorldSplitHost(
                        host = host,
                        destination = NavDestination.FRIENDS,
                        splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                        posture = WindowPostureState(),
                        containerOriginInWindow = containerOrigin,
                        containerWidthPx = constraints.maxWidth.toFloat(),
                        containerHeightPx = constraints.maxHeight.toFloat(),
                        paneMode = PersistentSidePaneMode.MAP,
                        onCyclePaneMode = {},
                        onSelectPaneMode = {},
                        sidePaneVisible = false,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(12.dp),
                        ) {
                            ThemedToolPanel(
                                title = "Friends",
                                subtitle = "Side pane collapsed",
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "Tap the phosphor toggle rail to reopen the Radar/Map pane.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    private companion object {
        const val FIXED_TIMESTAMP_MS = 1_700_000_000_000L

        val ROOT_FOLDER_ID: UUID = UUID.fromString("00000000-0000-4000-8000-000000000101")
        val OUTFITS_FOLDER_ID: UUID = UUID.fromString("00000000-0000-4000-8000-000000000110")
        val INBOX_FOLDER_ID: UUID = UUID.fromString("00000000-0000-4000-8000-000000000111")
        val SUITCASE_FOLDER_ID: UUID = UUID.fromString("00000000-0000-4000-8000-000000000112")
        val ITEM_JUMPSUIT_ID: UUID = UUID.fromString("20000000-0000-4000-8000-000000000001")
        val ITEM_LASER_PISTOL_ID: UUID = UUID.fromString("20000000-0000-4000-8000-000000000002")
        val ITEM_LANDMARK_ID: UUID = UUID.fromString("20000000-0000-4000-8000-000000000003")
        val ITEM_NUKA_COLA_ID: UUID = UUID.fromString("20000000-0000-4000-8000-000000000004")
        val ITEM_SUITCASE_TOKEN_ID: UUID = UUID.fromString("20000000-0000-4000-8000-000000000005")
        val AVATAR_SELF_ID: UUID = UUID.fromString("30000000-0000-4000-8000-000000000001")
        val AVATAR_OVERSEER_ID: UUID = UUID.fromString("30000000-0000-4000-8000-000000000002")
        val AVATAR_SCOUT_ID: UUID = UUID.fromString("30000000-0000-4000-8000-000000000003")
        val CHAT_SENDER_ID: UUID = UUID.fromString("30000000-0000-4000-8000-000000000004")
    }
}
