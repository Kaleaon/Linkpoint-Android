package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.PredictivePreloadTelemetry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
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
import kotlinx.coroutines.runBlocking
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
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.TimeZone
import java.util.UUID
import kotlin.math.PI

object StargateVisualSnapshotSpec : DefaultRoborazziVisualSnapshotSpec(
    suiteClassName = "StargateVisualSnapshotTest",
    testMethodNames = listOf(
        "compactPhone360dpStargateAtlantisDock",
        "compactPhone360dpStargateAtlantisDockedWorldDrawer",
        "compactPhone360dpStargateAtlantisHighContrastDark",
        "compactPhone360dpStargateAtlantisLogin",
        "compactPhone360dpStargateAtlantisLoginHeader",
        "compactPhone360dpStargateAtlantisLoginRtl",
        "compactPhone360dpStargateAtlantisSoundRadarOverlay",
        "compactPhone360dpStargateAtlantisWorldHud",
        "compactPhone360dpStargateAtlantisWorldLagMeterOverlay",
        "compactPhone360dpStargateAtlantisWorldPerformanceMonitorOverlay",
        "compactPhone360dpStargateAtlantisWorldRadialPieMenu",
        "compactPhone360dpStargateAtlantisWorldTouchCockpit",
        "compactPhone360dpStargateDestinyDock",
        "compactPhone360dpStargateLightDock",
        "compactPhone360dpStargateLightHighContrast",
        "compactPhone360dpStargateSg1Dock",
        "tablet1024dpStargateAtlantisRail",
        "tablet1024dpStargateAtlantisRailRtl",
        "tablet1024dpStargateAtlantisTrailingWorldDrawer",
        "tablet1024dpStargateDestinyRail",
        "tablet1024dpStargateSg1Rail",
    ),
)

/**
 * Deterministic Roborazzi visual snapshot tests for the Stargate Command layout pack across
 * compact phone dock (`w360dp-h800dp`) and tablet wide rail (`w1024dp-h768dp-land`) form factors,
 * covering the `stargate_atlantis`, `stargate_sg1`, and `stargate_destiny` palettes.
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35 and native graphics
 *   (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`).
 * - Uses a 1% perceptual diff threshold (`changeThreshold = 0.01f`) matching
 *   [ResponsiveLayoutsVisualSnapshotTest].
 *
 * Local commands:
 * - Record / update Stargate golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*StargateVisualSnapshotTest" --dependency-verification=strict`
 * - Verify against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*StargateVisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StargateVisualSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val testName = TestName()

    private lateinit var previousTimeZone: TimeZone

    private val stargatePack by lazy { LayoutPacks.byKey("stargate") }
    private val atlantisPalette by lazy { Palettes.byKey("stargate_atlantis") }
    private val sg1Palette by lazy { Palettes.byKey("stargate_sg1") }
    private val destinyPalette by lazy { Palettes.byKey("stargate_destiny") }
    private val lightCatalogPalette by lazy { CatalogVisualSnapshotSpec.LIGHT_CATALOG_PALETTE }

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
    ) {
        advanceDeterministicFrames(frameCount = frameCount, settleTimeMs = settleTimeMs)
        val configName = StargateVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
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

    private fun seedDeterministicHost(): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.networkMonitor.setOnlineStatus(true)
        runBlocking { host.errorRecoveryManager.setOnlineStatus(true) }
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
        return host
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

    @Composable
    private fun StargateDeterministicFixture(
        palette: PaletteDef = atlantisPalette,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        highContrastOverride: Boolean? = null,
        content: @Composable () -> Unit,
    ) {
        CompositionLocalProvider(
            LocalLayoutDirection provides layoutDirection,
            LocalReduceMotionPreference provides true,
            LocalDecorativeMotionAllowed provides false,
            LocalWorldHudClock provides Clock.fixed(Instant.ofEpochMilli(FIXED_TIMESTAMP_MS), ZoneOffset.UTC),
        ) {
            LinkpointTheme(
                palette = palette,
                layout = stargatePack,
                highContrastOverride = highContrastOverride,
            ) {
                content()
            }
        }
    }

    @Composable
    private fun StargateShellFixture(
        paletteKey: String,
        isWide: Boolean,
        selected: NavDestination = NavDestination.CHAT,
        paletteOverride: PaletteDef? = null,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        reduceMotion: Boolean = false,
        highContrastOverride: Boolean? = null,
        bodyContent: (@Composable () -> Unit)? = null,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = paletteOverride ?: when (paletteKey) {
            "stargate_atlantis" -> atlantisPalette
            "stargate_destiny" -> destinyPalette
            else -> sg1Palette
        }
        CompositionLocalProvider(
            LocalLayoutDirection provides layoutDirection,
            LocalReduceMotionPreference provides reduceMotion,
        ) {
            LinkpointTheme(
                palette = palette,
                layout = stargatePack,
                highContrastOverride = highContrastOverride,
            ) {
                val state = ShellChromeState(
                    title = "Local Chat",
                    subtitle = "Pegasus Gate · 128,128",
                    balance = "L$1,250",
                    isWide = isWide,
                    snack = SnackbarHostState(),
                    host = app.host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = selected,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                )
                LinkpointNavChromeShell(
                    navChrome = NavChrome.STARGATE_COMMAND,
                    state = state,
                ) {
                    if (bodyContent != null) {
                        bodyContent()
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "SGC TELEMETRY // ACTIVE CHANNEL",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "Chevron lock telemetry synchronized across local region.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpStargateAtlantisDock() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateShellFixture(
                paletteKey = "stargate_atlantis",
                isWide = false,
            )
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpStargateSg1Dock() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateShellFixture(
                paletteKey = "stargate_sg1",
                isWide = false,
            )
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpStargateDestinyDock() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateShellFixture(
                paletteKey = "stargate_destiny",
                isWide = false,
            )
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpStargateAtlantisRail() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateShellFixture(
                paletteKey = "stargate_atlantis",
                isWide = true,
            )
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpStargateSg1Rail() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateShellFixture(
                paletteKey = "stargate_sg1",
                isWide = true,
            )
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpStargateDestinyRail() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateShellFixture(
                paletteKey = "stargate_destiny",
                isWide = true,
            )
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpStargateLightDock() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateShellFixture(
                paletteKey = lightCatalogPalette.key,
                isWide = false,
                paletteOverride = lightCatalogPalette,
                reduceMotion = true,
            )
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpStargateAtlantisLoginHeader() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(palette = atlantisPalette, layout = stargatePack) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(16.dp),
                        ) {
                            LoginCardShell(
                                layout = LocalLinkpointLayout.current,
                                look = LocalLinkpointLook.current,
                                glassEnabled = false,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                LoginBrandHeader(brandHeader = "LINKPOINT")
                                Text(
                                    text = "GATE DIALING CREDENTIALS // VERIFIED",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = LocalLinkpointLook.current.cardContentColor,
                                )
                            }
                        }
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpStargateAtlantisRailRtl() {
        RuntimeEnvironment.setQualifiers("ldrtl-w1024dp-h768dp-land")
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateShellFixture(
                paletteKey = "stargate_atlantis",
                isWide = true,
                layoutDirection = LayoutDirection.Rtl,
                reduceMotion = true,
            )
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpStargateAtlantisLogin() {
        val host = seedDeterministicHost()
        host.setLayout(stargatePack.key)
        host.setPalette(atlantisPalette.key)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateDeterministicFixture(palette = atlantisPalette) {
                LoginScreen(host = host)
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpStargateAtlantisLoginRtl() {
        RuntimeEnvironment.setQualifiers("ldrtl-w360dp-h800dp")
        val host = seedDeterministicHost()
        host.setLayout(stargatePack.key)
        host.setPalette(atlantisPalette.key)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateDeterministicFixture(
                palette = atlantisPalette,
                layoutDirection = LayoutDirection.Rtl,
            ) {
                LoginScreen(host = host)
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpStargateAtlantisHighContrastDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateShellFixture(
                paletteKey = "stargate_atlantis",
                isWide = false,
                reduceMotion = true,
                highContrastOverride = true,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedToolPanel(
                        title = "SGC HIGH CONTRAST // DARK",
                        subtitle = "Atlantis Command · 7:1 Contrast Floor",
                        onClose = {},
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Chevron framing and border strokes locked to high-contrast dark tokens.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpStargateLightHighContrast() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateShellFixture(
                paletteKey = lightCatalogPalette.key,
                isWide = false,
                paletteOverride = lightCatalogPalette,
                reduceMotion = true,
                highContrastOverride = true,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedToolPanel(
                        title = "SGC HIGH CONTRAST // LIGHT",
                        subtitle = "Light Catalog · 7:1 Contrast Floor",
                        onClose = {},
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Chevron framing and border strokes locked to high-contrast light tokens.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpStargateAtlantisWorldHud() {
        val host = seedDeterministicHost()
        val nearbyAvatars = listOf(
            NearbyAvatar(
                id = AVATAR_COMMANDER_ID,
                name = "Colonel Carter",
                x = 136,
                y = 140,
                z = 25,
                distance = 14.4,
            ),
            NearbyAvatar(
                id = AVATAR_SCOUT_ID,
                name = "SG-1 Recon",
                x = 116,
                y = 122,
                z = 25,
                distance = 13.4,
            ),
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateDeterministicFixture(palette = atlantisPalette) {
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
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpStargateAtlantisWorldLagMeterOverlay() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateDeterministicFixture(palette = atlantisPalette) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(12.dp),
                ) {
                    WorldLagMeterOverlay(
                        worldStats = sampleWorldStats(),
                        simTelemetry = sampleLiveHealthySimTelemetry(FIXED_TIMESTAMP_MS),
                        regionName = "Pegasus Gate",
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
    fun compactPhone360dpStargateAtlantisWorldPerformanceMonitorOverlay() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateDeterministicFixture(palette = atlantisPalette) {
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
    fun compactPhone360dpStargateAtlantisWorldTouchCockpit() {
        val cameraRig = CameraRig()
        val presentationState = ExternalPresentationState(
            theaterModeEnabled = true,
            activeDisplayId = 1,
            activeDisplayName = "Atlantis Tactical Console",
            activeDisplayWidthPx = 1920,
            activeDisplayHeightPx = 1080,
            externalSurfaceReady = true,
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateDeterministicFixture(palette = atlantisPalette) {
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
    fun compactPhone360dpStargateAtlantisWorldRadialPieMenu() {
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
            StargateDeterministicFixture(palette = atlantisPalette) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    WorldRadialPieMenuContent(
                        targetName = "DHD Dialing Pedestal",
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
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpStargateAtlantisSoundRadarOverlay() {
        val blipsFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "voice:1",
                    kind = SoundRadarBlipKind.VOICE,
                    azimuthRad = 0f,
                    elevationRad = (PI / 3.0).toFloat(),
                    distanceMeters = 6f,
                    intensity = 0.85f,
                    label = "Gate Room Comms",
                ),
            ),
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateDeterministicFixture(palette = atlantisPalette) {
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

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpStargateAtlantisDockedWorldDrawer() {
        val host = seedDeterministicHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateDeterministicFixture(palette = atlantisPalette) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        WorldDockedViewportHostFrame(
                            dockedDetent = DockedViewportDetent.COMPACT,
                            viewportMaxHeight = 800.dp,
                            effectiveDockMaxHeight = 420.dp,
                            dockedTrailingDrawerActive = false,
                            isDockedDragging = false,
                            dockedDragDeltaPx = 0f,
                            onDockedDragDeltaChange = {},
                            onDockedDragStarted = {},
                            onDockedDragEnded = {},
                            onApplyDetent = {},
                            onDismissDockedTool = {},
                            reducedMotion = true,
                            modifier = Modifier.align(Alignment.BottomCenter),
                        ) {
                            QuickPrefsDrawer(
                                host = host,
                                onClose = {},
                                embeddedInSheet = true,
                            )
                        }
                    }
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpStargateAtlantisTrailingWorldDrawer() {
        val host = seedDeterministicHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateDeterministicFixture(palette = atlantisPalette) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    Box(modifier = Modifier.fillMaxSize()) {
                        WorldDockedViewportHostFrame(
                            dockedDetent = DockedViewportDetent.EXPANDED,
                            viewportMaxHeight = 768.dp,
                            effectiveDockMaxHeight = 720.dp,
                            dockedTrailingDrawerActive = true,
                            isDockedDragging = false,
                            dockedDragDeltaPx = 0f,
                            onDockedDragDeltaChange = {},
                            onDockedDragStarted = {},
                            onDockedDragEnded = {},
                            onApplyDetent = {},
                            onDismissDockedTool = {},
                            reducedMotion = true,
                            modifier = Modifier.align(Alignment.CenterEnd),
                        ) {
                            QuickPrefsDrawer(
                                host = host,
                                onClose = {},
                                embeddedInSheet = true,
                            )
                        }
                    }
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    private companion object {
        private const val FIXED_TIMESTAMP_MS = 1_700_000_000_000L
        private val AVATAR_SELF_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000101")
        private val AVATAR_COMMANDER_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000102")
        private val AVATAR_SCOUT_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000103")
    }
}
