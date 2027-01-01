package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.SkinCheckboxIndicator
import app.linkpoint.viewer.ui.components.SkinRadioIndicator
import app.linkpoint.viewer.ui.components.SkinSlider
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedLinearProgressIndicator
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedTelemetryCard
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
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

object ArtDecoVisualSnapshotSpec : DefaultRoborazziVisualSnapshotSpec(
    suiteClassName = "ArtDecoVisualSnapshotTest",
    testMethodNames = listOf(
        "compactPhone360dpArtDecoBottomSheetOverlayDark",
        "compactPhone360dpArtDecoBottomSheetOverlayLight",
        "compactPhone360dpArtDecoControlsDark",
        "compactPhone360dpArtDecoControlsHighContrastDark",
        "compactPhone360dpArtDecoControlsHighContrastLight",
        "compactPhone360dpArtDecoControlsLight",
        "compactPhone360dpArtDecoDialogOverlayDark",
        "compactPhone360dpArtDecoDialogOverlayLight",
        "compactPhone360dpArtDecoDropdownMenuOverlayDark",
        "compactPhone360dpArtDecoDropdownMenuOverlayLight",
        "compactPhone360dpArtDecoHairlineProgressDarkRtl",
        "compactPhone360dpArtDecoLiveDesignPreviewCardDark",
        "compactPhone360dpArtDecoLiveDesignPreviewCardDarkRtl",
        "compactPhone360dpArtDecoLiveDesignPreviewCardLight",
        "compactPhone360dpArtDecoLoginDark",
        "compactPhone360dpArtDecoLoginLight",
        "compactPhone360dpArtDecoMoreScreenDark",
        "compactPhone360dpArtDecoMoreScreenLight",
        "compactPhone360dpArtDecoPhototoolsDrawerDark",
        "compactPhone360dpArtDecoPhototoolsDrawerLight",
        "compactPhone360dpArtDecoQuickPrefsDrawerDark",
        "compactPhone360dpArtDecoQuickPrefsDrawerLight",
        "compactPhone360dpArtDecoRuleControlsDark",
        "compactPhone360dpArtDecoRuleControlsLight",
        "compactPhone360dpArtDecoShellDark",
        "compactPhone360dpArtDecoShellDarkRtl",
        "compactPhone360dpArtDecoShellHighContrastDark",
        "compactPhone360dpArtDecoShellHighContrastLight",
        "compactPhone360dpArtDecoShellLight",
        "compactPhone360dpArtDecoSnackbarOverlayDark",
        "compactPhone360dpArtDecoSnackbarOverlayLight",
        "compactPhone360dpArtDecoSoundRadarOverlayDark",
        "compactPhone360dpArtDecoSoundRadarOverlayLight",
        "compactPhone360dpArtDecoWorldHudDark",
        "compactPhone360dpArtDecoWorldHudLight",
        "compactPhone360dpArtDecoWorldLagMeterOverlayDark",
        "compactPhone360dpArtDecoWorldLagMeterOverlayLight",
        "desktop1440dpArtDecoSteppedFloatersDark",
        "desktop1440dpArtDecoSteppedFloatersLight",
        "tablet1024dpArtDecoWideRailDark",
        "tablet1024dpArtDecoWideRailDarkRtl",
        "tablet1024dpArtDecoWideRailLight",
    ),
)

/**
 * Deterministic Roborazzi visual snapshot tests for Art Deco ([LayoutPacks.RULE_RAIL]) paired
 * with the canonical gold metallic `deco` palette (`art_deco_gold` featured combo) and the
 * canonical light catalog palette.
 *
 * Covers:
 * - Compact phone (`w360dp-h800dp`) `NavChrome.LEFT_RAIL` shell in `deco` dark and light catalog
 *   palettes, plus dark and light high-contrast shells (`highContrast = true`),
 * - Wide tablet (`w1024dp-h768dp-land`) persistent `NavChrome.LEFT_RAIL` shell in `deco` dark and
 *   standard light palettes,
 * - Desktop (`w1440dp-h900dp-land`) [DesktopWorkspaceShell] + [DesktopFloatersHost] stepped
 *   Art Deco floaters (`DesktopHeaderStyle.GEOMETRIC_STEPPED`) in `deco` dark and standard light
 *   palettes,
 * - Art Deco themed controls ([ThemedSegmentedSubViewBar], [ThemedToolPanel], [ThemedSwitch],
 *   [ThemedCheckbox], [ThemedRadioRow], [SkinSlider], [ThemedButton]) in `deco` dark metallic,
 *   standard light, and dark/light high-contrast solid chrome fallback modes,
 * - Companion Art Deco rule-controls showcase ([ThemedCard] with `CardStyle.RULE`,
 *   [ThemedTelemetryCard], [ThemedInlineStatusBanner], [ThemedTextField], and [ThemedChip]) in
 *   `deco` dark metallic and standard light palettes,
 * - Compact phone [LoginScreen], [QuickPrefsDrawer], [PhototoolsDrawer], [LiveDesignPreviewCard],
 *   and [MoreScreen] in `deco` dark metallic and standard light palettes,
 * - Art Deco World HUD overlays ([WorldMinimapOverlay], [SoundRadarOverlay],
 *   [WorldLagMeterOverlay], [NearbyChatOverlayStrip], and active [WorldChatBar]) in `deco` dark
 *   and standard light palettes with `reduceMotion = false`,
 * - Modal and transient overlays ([ThemedDialog], [ThemedBottomSheet], [ThemedDropdownMenu], and
 *   [LinkpointSnackbarHost]) in `deco` dark metallic and standard light palettes.
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35, pinned `1.0f` font
 *   scale, UTC timezone, default `reduceMotion = false` (to exercise static metallic gold
 *   gradients) with disabled decorative motion (`decorativeMotionAllowed = false`), plus a
 *   dedicated high-contrast golden (`highContrast = true`) verifying the solid chrome fallback,
 *   and native graphics (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`).
 * - Uses the canonical 1% perceptual diff threshold (`VisualSnapshotTestSupport.DEFAULT_SNAPSHOT_OPTIONS`)
 *   for phone/tablet captures and the strict 0.2% desktop threshold
 *   (`VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS`) for `1440x900` desktop captures.
 *
 * Local commands:
 * - Record / update ONLY Art Deco golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*ArtDecoVisualSnapshotTest" --dependency-verification=strict`
 * - Verify against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*ArtDecoVisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArtDecoVisualSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val testName = TestName()

    private val artDecoPack by lazy { LayoutPacks.RULE_RAIL }
    private val decoPalette: PaletteDef by lazy { Palettes.byKey("deco") }
    private val lightCatalogPalette: PaletteDef by lazy { CatalogVisualSnapshotSpec.LIGHT_CATALOG_PALETTE }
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
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    ) {
        advanceDeterministicFrames(frameCount = frameCount, settleTimeMs = settleTimeMs)
        val configName = ArtDecoVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            layoutDirection = layoutDirection,
        )
    }

    private fun captureDialogOrRootSnapshot(
        frameCount: Int = 6,
        settleTimeMs: Long = 300L,
    ) {
        advanceDeterministicFrames(frameCount = frameCount, settleTimeMs = settleTimeMs)
        val configName = ArtDecoVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            useDialogRootIfPresent = true,
        )
    }

    private fun capturePopupSnapshot(
        frameCount: Int = 6,
        settleTimeMs: Long = 300L,
    ) {
        advanceDeterministicFrames(frameCount = frameCount, settleTimeMs = settleTimeMs)
        val configName = ArtDecoVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            targetNode = composeRule.onNode(isPopup()),
            invariantRootNode = composeRule.onNode(isPopup(), useUnmergedTree = true).fetchSemanticsNode(),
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

    private fun configureDeterministicMultiFloaterWorkspace(host: ViewerHost) {
        host.updateLayoutViewport(1440, 828)
        for (def in LpLayoutModel.REGISTRY) {
            if (!def.bridgeExtra && def.id != "world_3d") {
                host.closeLayoutPanel(def.id)
            }
        }
        host.floatLayoutPanel("friends", LpRect(xDp = 16, yDp = 16, widthDp = 340, heightDp = 380))
        host.floatLayoutPanel("inventory", LpRect(xDp = 996, yDp = 16, widthDp = 420, heightDp = 400))
        host.floatLayoutPanel("radar", LpRect(xDp = 520, yDp = 16, widthDp = 340, heightDp = 340))
        if ("radar" !in host.shadedLayoutPanels.value) {
            host.toggleLayoutPanelShaded("radar")
        }
        host.floatLayoutPanel("chat", LpRect(xDp = 16, yDp = 420, widthDp = 460, heightDp = 320))
        host.focusLayoutPanel("chat")
    }

    @Composable
    private fun ArtDecoThemeFixture(
        palette: PaletteDef = decoPalette,
        reduceMotion: Boolean = false,
        highContrast: Boolean = false,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        content: @Composable () -> Unit,
    ) {
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = baseDensity.density, fontScale = 1.0f),
            LocalLayoutDirection provides layoutDirection,
            LocalDecorativeMotionAllowed provides false,
            LocalReduceMotionPreference provides reduceMotion,
            LocalWorldHudClock provides Clock.fixed(Instant.ofEpochMilli(FIXED_TIMESTAMP_MS), ZoneOffset.UTC),
        ) {
            LinkpointTheme(
                palette = palette,
                layout = artDecoPack,
                decorativeMotionAllowed = false,
                highContrastOverride = highContrast,
            ) {
                content()
            }
        }
    }

    @Composable
    private fun ArtDecoShellFixture(
        host: ViewerHost,
        isWide: Boolean,
        palette: PaletteDef = decoPalette,
        reduceMotion: Boolean = false,
        highContrast: Boolean = false,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        selected: NavDestination = NavDestination.WORLD,
        title: String = "Ahern",
        subtitle: String = "Ahern · 128,128",
        balance: String = "L$2,450",
        content: @Composable () -> Unit,
    ) {
        ArtDecoThemeFixture(
            palette = palette,
            reduceMotion = reduceMotion,
            highContrast = highContrast,
            layoutDirection = layoutDirection,
        ) {
            val state = ShellChromeState(
                title = title,
                subtitle = subtitle,
                balance = balance,
                isWide = isWide,
                isCompactHeight = false,
                snack = remember { SnackbarHostState() },
                host = host,
                destinationBadges = mapOf(NavDestination.CHAT to 3),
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
                navChrome = NavChrome.LEFT_RAIL,
                state = state,
                content = content,
            )
        }
    }

    @Composable
    private fun ArtDecoSampleContent(
        heading: String,
        body: String,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ThemedToolPanel(
                title = heading,
                subtitle = "Ahern · 128, 128 · Art Deco Rule Rail",
                onClose = {},
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoShellDark() {
        val host = seedDeterministicHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoShellFixture(
                host = host,
                isWide = false,
                palette = decoPalette,
                selected = NavDestination.WORLD,
            ) {
                ArtDecoSampleContent(
                    heading = "Art Deco Viewport",
                    body = "Compact phone shell in the gold metallic deco palette with sharp 0.dp corners and hairline rules.",
                )
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoShellLight() {
        val host = seedDeterministicHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoShellFixture(
                host = host,
                isWide = false,
                palette = lightCatalogPalette,
                selected = NavDestination.WORLD,
            ) {
                ArtDecoSampleContent(
                    heading = "Art Deco Viewport",
                    body = "Compact phone shell in the light catalog palette with geometric rule chrome and sharp 0.dp framing.",
                )
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpArtDecoWideRailDark() {
        val host = seedDeterministicHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoShellFixture(
                host = host,
                isWide = true,
                palette = decoPalette,
                selected = NavDestination.INVENTORY,
                title = "Inventory",
            ) {
                ArtDecoSampleContent(
                    heading = "Wide Tablet Rail",
                    body = "Persistent Art Deco left rail with gilded rules, uppercase headers, and sharp 0.dp panels.",
                )
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpArtDecoWideRailLight() {
        val host = seedDeterministicHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoShellFixture(
                host = host,
                isWide = true,
                palette = lightCatalogPalette,
                selected = NavDestination.INVENTORY,
                title = "Inventory",
            ) {
                ArtDecoSampleContent(
                    heading = "Wide Tablet Rail",
                    body = "Persistent Art Deco left rail in the light catalog palette with geometric hairline rules.",
                )
            }
        }
        captureRootSnapshot()
    }

    @Composable
    private fun ArtDecoDesktopFloatersFixture(
        desktopHost: ViewerHost,
        palette: PaletteDef,
    ) {
        ArtDecoThemeFixture(palette = palette) {
            val layoutState by desktopHost.layoutState.collectAsStateWithLifecycle()
            val floaters = remember(layoutState) {
                buildDesktopFloatersFromLayout(layoutState = layoutState)
            }
            val chromeState = ShellChromeState(
                title = "Ahern",
                subtitle = "Resident",
                balance = "L$ 2,500",
                isWide = true,
                isCompactHeight = false,
                snack = remember { SnackbarHostState() },
                host = desktopHost,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = NavDestination.WORLD,
                onSelectDestination = {},
                layout = LocalLinkpointLayout.current,
                look = LocalLinkpointLook.current,
                telemetry = ShellTelemetrySummary(
                    fps = 60,
                    simStatus = "SIM OK",
                    regionName = "Ahern",
                    regionMaturity = "G",
                    connectionState = ConnectionState.CONNECTED,
                ),
                desktopChrome = DesktopChromeState(
                    enabled = true,
                    floaters = floaters,
                    clockText = "14:25",
                ),
                splitMode = SplitCockpitMode.DESKTOP_FLOATERS,
            )
            DesktopWorkspaceShell(state = chromeState) {
                DesktopFloatersHost(
                    host = desktopHost,
                    mountWorldViewport = true,
                    toggleZen = {},
                    worldViewport = { _, _, _, _ ->
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(MaterialTheme.colorScheme.background),
                        )
                    },
                    showMinimisedTray = false,
                    panelContentOverride = { panelId ->
                        Text(
                            text = "Art Deco Floater: $panelId",
                            modifier = Modifier.padding(12.dp),
                        )
                    },
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktop1440dpArtDecoSteppedFloatersDark() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val desktopHost = ViewerHost(app)
        try {
            configureDeterministicMultiFloaterWorkspace(desktopHost)
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                ArtDecoDesktopFloatersFixture(
                    desktopHost = desktopHost,
                    palette = decoPalette,
                )
            }
            captureRootSnapshot()
        } finally {
            desktopHost.close()
        }
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktop1440dpArtDecoSteppedFloatersLight() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val desktopHost = ViewerHost(app)
        try {
            configureDeterministicMultiFloaterWorkspace(desktopHost)
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                ArtDecoDesktopFloatersFixture(
                    desktopHost = desktopHost,
                    palette = lightCatalogPalette,
                )
            }
            captureRootSnapshot()
        } finally {
            desktopHost.close()
        }
    }

    @Composable
    private fun ArtDecoControlsShowcase() {
        val subViews = listOf(
            SubViewEntry(id = "chrome", label = "Chrome", shortLabel = "CHR"),
            SubViewEntry(id = "gold", label = "Gilding", shortLabel = "GLD"),
            SubViewEntry(id = "rules", label = "Rules", shortLabel = "RUL"),
        )
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ThemedSegmentedSubViewBar(
                entries = subViews,
                selectedId = "chrome",
                onSelect = {},
                modifier = Modifier.fillMaxWidth(),
            )
            ThemedToolPanel(
                title = "Art Deco Controls",
                subtitle = "RULE_RAIL · deco Gold Metallic",
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedSwitch(checked = true, onCheckedChange = {})
                        ThemedSwitch(checked = false, onCheckedChange = {})
                        ThemedCheckbox(checked = true, onCheckedChange = {})
                        ThemedCheckbox(checked = false, onCheckedChange = {})
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectableGroup(),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ThemedRadioRow(
                            title = "Stepped geometric floater frame",
                            selected = true,
                            onClick = {},
                        )
                        ThemedRadioRow(
                            title = "Compact architectural rule rail",
                            selected = false,
                            onClick = {},
                        )
                    }
                    SkinSlider(
                        value = 0.72f,
                        onValueChange = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SkinSlider(
                        value = 0f,
                        onValueChange = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SkinSlider(
                        value = 1f,
                        onValueChange = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                    val interactiveSliderSource = remember { MutableInteractionSource() }
                    LaunchedEffect(interactiveSliderSource) {
                        interactiveSliderSource.emit(HoverInteraction.Enter())
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SkinCheckboxIndicator(
                            checked = true,
                            enabled = true,
                            hovered = true,
                        )
                        SkinCheckboxIndicator(
                            checked = false,
                            enabled = true,
                            pressed = true,
                        )
                        SkinRadioIndicator(
                            selected = true,
                            enabled = true,
                            hovered = true,
                        )
                        SkinRadioIndicator(
                            selected = false,
                            enabled = true,
                            pressed = true,
                        )
                        SkinSlider(
                            value = 0.5f,
                            onValueChange = {},
                            interactionSource = interactiveSliderSource,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.OUTLINED,
                            playInteractionSound = false,
                        ) {
                            Text("Reset")
                        }
                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.PRIMARY,
                            playInteractionSound = false,
                        ) {
                            Text("Apply")
                        }
                    }
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoControlsDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoThemeFixture(palette = decoPalette) {
                ArtDecoControlsShowcase()
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoControlsLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoThemeFixture(palette = lightCatalogPalette) {
                ArtDecoControlsShowcase()
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoControlsHighContrastDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoThemeFixture(
                palette = decoPalette,
                highContrast = true,
            ) {
                ArtDecoControlsShowcase()
            }
        }
        captureRootSnapshot()
    }

    @Composable
    private fun ArtDecoRuleControlsShowcase() {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ThemedCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Art Deco Rule Card",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "Top hairline rule framing via CardStyle.RULE with sharp 0.dp geometry.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ThemedTelemetryCard(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = "REGION TELEMETRY",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "Sim FPS: 45.0 · Dilation: 1.00 · Ping: 42 ms",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            ThemedInlineStatusBanner(
                title = "Parcel Notice",
                message = "Stepped brass border rules active on Ahern Welcome Plaza.",
                tone = StatusBadgeTone.PRIMARY,
                modifier = Modifier.fillMaxWidth(),
            )
            ThemedTextField(
                value = "Ahern Welcome Plaza",
                onValueChange = {},
                label = { Text("Parcel Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedChip(
                    selected = true,
                    onClick = {},
                    playInteractionSound = false,
                    label = { Text("Gilded") },
                )
                ThemedChip(
                    selected = false,
                    onClick = {},
                    playInteractionSound = false,
                    label = { Text("Hairline") },
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoRuleControlsDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoThemeFixture(palette = decoPalette) {
                ArtDecoRuleControlsShowcase()
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoRuleControlsLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoThemeFixture(palette = lightCatalogPalette) {
                ArtDecoRuleControlsShowcase()
            }
        }
        captureRootSnapshot()
    }

    @Composable
    private fun ArtDecoDialogOverlayFixture(palette: PaletteDef) {
        ArtDecoThemeFixture(palette = palette) {
            ThemedDialog(
                title = "Parcel Permissions",
                subtitle = "Ahern Welcome Plaza · Art Deco Modal",
                onDismissRequest = {},
                playTransitionSound = false,
                dismissButton = {
                    ThemedButton(
                        onClick = {},
                        variant = ThemedButtonVariant.OUTLINED,
                        playInteractionSound = false,
                    ) {
                        Text("Cancel")
                    }
                },
                confirmButton = {
                    ThemedButton(
                        onClick = {},
                        variant = ThemedButtonVariant.PRIMARY,
                        playInteractionSound = false,
                    ) {
                        Text("Apply")
                    }
                },
            ) {
                Text(
                    text = "Allow group members to rez objects and run scripts on this parcel.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoDialogOverlayDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoDialogOverlayFixture(palette = decoPalette)
        }
        captureDialogOrRootSnapshot(settleTimeMs = 300L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoDialogOverlayLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoDialogOverlayFixture(palette = lightCatalogPalette)
        }
        captureDialogOrRootSnapshot(settleTimeMs = 300L)
    }

    @Composable
    private fun ArtDecoDropdownMenuOverlayFixture(palette: PaletteDef) {
        ArtDecoThemeFixture(palette = palette) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(16.dp),
            ) {
                Box {
                    ThemedButton(
                        onClick = {},
                        playInteractionSound = false,
                    ) {
                        Text("Parcel Actions")
                    }
                    ThemedDropdownMenu(
                        expanded = true,
                        onDismissRequest = {},
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text("Set Home Here") },
                            onClick = {},
                            playInteractionSound = false,
                        )
                        ThemedDropdownMenuItem(
                            text = { Text("Copy SLURL") },
                            onClick = {},
                            playInteractionSound = false,
                        )
                        ThemedDropdownMenuItem(
                            text = { Text("Region Telemetry") },
                            onClick = {},
                            playInteractionSound = false,
                        )
                    }
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoDropdownMenuOverlayDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoDropdownMenuOverlayFixture(palette = decoPalette)
        }
        capturePopupSnapshot(frameCount = 6, settleTimeMs = 300L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoDropdownMenuOverlayLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoDropdownMenuOverlayFixture(palette = lightCatalogPalette)
        }
        capturePopupSnapshot(frameCount = 6, settleTimeMs = 300L)
    }

    @Composable
    private fun ArtDecoSnackbarOverlayFixture(palette: PaletteDef) {
        ArtDecoThemeFixture(palette = palette) {
            val snack = remember { SnackbarHostState() }
            LaunchedEffect(Unit) {
                val _ = snack.showSnackbar(
                    message = "Saved Art Deco parcel preset",
                    actionLabel = "Undo",
                    duration = SnackbarDuration.Indefinite,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                ) {
                    ThemedToolPanel(
                        title = "Preset Archive",
                        subtitle = "Ahern · Art Deco Snackbar Check",
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Active preset: Grand Ballroom Gold",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                LinkpointSnackbarHost(
                    hostState = snack,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoSnackbarOverlayDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoSnackbarOverlayFixture(palette = decoPalette)
        }
        captureDialogOrRootSnapshot(frameCount = 6, settleTimeMs = 500L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoSnackbarOverlayLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoSnackbarOverlayFixture(palette = lightCatalogPalette)
        }
        captureDialogOrRootSnapshot(frameCount = 6, settleTimeMs = 500L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoShellHighContrastDark() {
        val host = seedDeterministicHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoShellFixture(
                host = host,
                isWide = false,
                palette = decoPalette,
                highContrast = true,
                selected = NavDestination.WORLD,
            ) {
                ArtDecoSampleContent(
                    heading = "Art Deco High Contrast",
                    body = "Dark high-contrast shell disables metallic gold gradients and enforces solid contrast floors.",
                )
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoShellHighContrastLight() {
        val host = seedDeterministicHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoShellFixture(
                host = host,
                isWide = false,
                palette = lightCatalogPalette,
                highContrast = true,
                selected = NavDestination.WORLD,
            ) {
                ArtDecoSampleContent(
                    heading = "Art Deco High Contrast",
                    body = "Light high-contrast shell enforces solid hairline rule borders and WCAG AA contrast floors.",
                )
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoControlsHighContrastLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoThemeFixture(
                palette = lightCatalogPalette,
                highContrast = true,
            ) {
                ArtDecoControlsShowcase()
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoLoginDark() {
        val host = seedDeterministicHost()
        host.setLayout(artDecoPack.key)
        host.setPalette(decoPalette.key)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoThemeFixture(
                palette = decoPalette,
                reduceMotion = false,
            ) {
                LoginScreen(host = host)
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoLoginLight() {
        val host = seedDeterministicHost()
        host.setLayout(artDecoPack.key)
        host.setPalette(lightCatalogPalette.key)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoThemeFixture(
                palette = lightCatalogPalette,
                reduceMotion = false,
            ) {
                LoginScreen(host = host)
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Composable
    private fun ArtDecoWorldHudFixture(
        host: ViewerHost,
        palette: PaletteDef,
    ) {
        val nearbyAvatars = remember {
            listOf(
                NearbyAvatar(
                    id = AVATAR_RESIDENT_A_ID,
                    name = "Gatsby Architect",
                    x = 136,
                    y = 140,
                    z = 25,
                    distance = 14.4,
                ),
                NearbyAvatar(
                    id = AVATAR_RESIDENT_B_ID,
                    name = "Deco Curator",
                    x = 116,
                    y = 122,
                    z = 25,
                    distance = 13.4,
                ),
            )
        }
        val activeToasts = remember {
            listOf(
                NearbyChatToastItem(
                    entry = ChatEntry(
                        id = 301L,
                        timestampMs = FIXED_TIMESTAMP_MS,
                        kind = ChatKind.LOCAL,
                        fromId = AVATAR_RESIDENT_A_ID,
                        fromName = "Gatsby Architect",
                        text = "Welcome to Ahern Grand Ballroom.",
                    ),
                    expiresAtMs = FIXED_TIMESTAMP_MS + 10_000L,
                ),
                NearbyChatToastItem(
                    entry = ChatEntry(
                        id = 302L,
                        timestampMs = FIXED_TIMESTAMP_MS + 1_000L,
                        kind = ChatKind.LOCAL,
                        fromId = AVATAR_RESIDENT_B_ID,
                        fromName = "Deco Curator",
                        text = "Stepped brass perimeters and local chat active.",
                    ),
                    expiresAtMs = FIXED_TIMESTAMP_MS + 11_000L,
                ),
            )
        }
        ArtDecoThemeFixture(
            palette = palette,
            reduceMotion = false,
        ) {
            val look = LocalLinkpointLook.current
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
                    NearbyChatOverlayStrip(
                        toasts = activeToasts,
                        translationStates = emptyMap(),
                        privacyShieldActive = false,
                        shape = look.feedShape,
                        onTapToast = {},
                    )
                    WorldChatBar(
                        host = host,
                        focusRequester = remember { FocusRequester() },
                        onOpenFullChat = {},
                        compactLayout = true,
                        recessed = false,
                    )
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoWorldHudDark() {
        val host = seedDeterministicHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoWorldHudFixture(host = host, palette = decoPalette)
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoWorldHudLight() {
        val host = seedDeterministicHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoWorldHudFixture(host = host, palette = lightCatalogPalette)
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Composable
    private fun ArtDecoSoundRadarOverlayFixture(palette: PaletteDef) {
        val blipsFlow = remember {
            MutableStateFlow(
                listOf(
                    SoundRadarBlip(
                        id = "voice:1",
                        kind = SoundRadarBlipKind.VOICE,
                        azimuthRad = 0f,
                        elevationRad = (PI / 3.0).toFloat(),
                        distanceMeters = 6f,
                        intensity = 0.85f,
                        label = "Ballroom Stage",
                    ),
                ),
            )
        }
        ArtDecoThemeFixture(
            palette = palette,
            reduceMotion = false,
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

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoSoundRadarOverlayDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoSoundRadarOverlayFixture(palette = decoPalette)
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoSoundRadarOverlayLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoSoundRadarOverlayFixture(palette = lightCatalogPalette)
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Composable
    private fun ArtDecoWorldLagMeterOverlayFixture(palette: PaletteDef) {
        ArtDecoThemeFixture(
            palette = palette,
            reduceMotion = false,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(12.dp),
            ) {
                WorldLagMeterOverlay(
                    worldStats = sampleWorldStats(),
                    simTelemetry = sampleLiveHealthySimTelemetry(FIXED_TIMESTAMP_MS),
                    regionName = "Ahern",
                    vramBudgetMb = 512,
                    onDisableOverlay = {},
                    initialExpanded = true,
                    nowMsOverride = FIXED_TIMESTAMP_MS,
                    telemetryVerbosity = TelemetryVerbosity.ADVANCED,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoWorldLagMeterOverlayDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoWorldLagMeterOverlayFixture(palette = decoPalette)
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoWorldLagMeterOverlayLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoWorldLagMeterOverlayFixture(palette = lightCatalogPalette)
        }
        captureRootSnapshot(frameCount = 6)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun ArtDecoBottomSheetOverlayFixture(palette: PaletteDef) {
        ArtDecoThemeFixture(palette = palette) {
            val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                ThemedBottomSheet(
                    onDismissRequest = {},
                    title = "Region Telemetry",
                    subtitle = "Ahern · Art Deco Sheet",
                    sheetState = sheetState,
                    playTransitionSound = false,
                    archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Simulator dilation: 1.00 · Script time: 3.4 ms",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Art Deco bottom sheet renders with sharp 0.dp framing and gold metallic hairline accents.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoBottomSheetOverlayDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoBottomSheetOverlayFixture(palette = decoPalette)
        }
        captureDialogOrRootSnapshot(settleTimeMs = 1000L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoBottomSheetOverlayLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoBottomSheetOverlayFixture(palette = lightCatalogPalette)
        }
        captureDialogOrRootSnapshot(settleTimeMs = 1000L)
    }

    @Composable
    private fun ArtDecoQuickPrefsDrawerFixture(
        host: ViewerHost,
        palette: PaletteDef,
    ) {
        ArtDecoThemeFixture(palette = palette) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                QuickPrefsDrawer(
                    host = host,
                    onClose = {},
                    embeddedInSheet = true,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoQuickPrefsDrawerDark() {
        val host = seedDeterministicHost()
        host.setLayout(artDecoPack.key)
        host.setPalette(decoPalette.key)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoQuickPrefsDrawerFixture(host = host, palette = decoPalette)
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoQuickPrefsDrawerLight() {
        val host = seedDeterministicHost()
        host.setLayout(artDecoPack.key)
        host.setPalette(lightCatalogPalette.key)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoQuickPrefsDrawerFixture(host = host, palette = lightCatalogPalette)
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Composable
    private fun ArtDecoPhototoolsDrawerFixture(
        host: ViewerHost,
        palette: PaletteDef,
    ) {
        ArtDecoThemeFixture(palette = palette) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                PhototoolsDrawer(
                    host = host,
                    cameraRig = null,
                    onClose = {},
                    embeddedInSheet = true,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoPhototoolsDrawerDark() {
        val host = seedDeterministicHost()
        host.setLayout(artDecoPack.key)
        host.setPalette(decoPalette.key)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoPhototoolsDrawerFixture(host = host, palette = decoPalette)
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoPhototoolsDrawerLight() {
        val host = seedDeterministicHost()
        host.setLayout(artDecoPack.key)
        host.setPalette(lightCatalogPalette.key)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoPhototoolsDrawerFixture(host = host, palette = lightCatalogPalette)
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Composable
    private fun ArtDecoLiveDesignPreviewCardFixture(
        palette: PaletteDef,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    ) {
        ArtDecoThemeFixture(
            palette = palette,
            layoutDirection = layoutDirection,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(16.dp),
            ) {
                LiveDesignPreviewCard(
                    activeLayout = artDecoPack,
                    activePalette = palette,
                    crtEffectsEnabled = false,
                    glassEffectsEnabled = false,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoLiveDesignPreviewCardDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoLiveDesignPreviewCardFixture(palette = decoPalette)
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoLiveDesignPreviewCardDarkRtl() {
        RuntimeEnvironment.setQualifiers("ldrtl-w360dp-h800dp")
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoLiveDesignPreviewCardFixture(
                palette = decoPalette,
                layoutDirection = LayoutDirection.Rtl,
            )
        }
        captureRootSnapshot(
            frameCount = 6,
            layoutDirection = LayoutDirection.Rtl,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoLiveDesignPreviewCardLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoLiveDesignPreviewCardFixture(palette = lightCatalogPalette)
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoShellDarkRtl() {
        RuntimeEnvironment.setQualifiers("ldrtl-w360dp-h800dp")
        val host = seedDeterministicHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoShellFixture(
                host = host,
                isWide = false,
                palette = decoPalette,
                layoutDirection = LayoutDirection.Rtl,
                selected = NavDestination.WORLD,
            ) {
                ArtDecoSampleContent(
                    heading = "Art Deco Viewport",
                    body = "Compact phone shell in RTL with gold metallic deco rules and sharp 0.dp framing.",
                )
            }
        }
        captureRootSnapshot(layoutDirection = LayoutDirection.Rtl)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpArtDecoWideRailDarkRtl() {
        RuntimeEnvironment.setQualifiers("ldrtl-w1024dp-h768dp-land")
        val host = seedDeterministicHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoShellFixture(
                host = host,
                isWide = true,
                palette = decoPalette,
                layoutDirection = LayoutDirection.Rtl,
                selected = NavDestination.INVENTORY,
                title = "Inventory",
            ) {
                ArtDecoSampleContent(
                    heading = "Wide Tablet Rail",
                    body = "Persistent Art Deco rail mirrored to the leading RTL edge with gilded rules and 0.dp panels.",
                )
            }
        }
        captureRootSnapshot(layoutDirection = LayoutDirection.Rtl)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoHairlineProgressDarkRtl() {
        RuntimeEnvironment.setQualifiers("ldrtl-w360dp-h800dp")
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoThemeFixture(
                palette = decoPalette,
                layoutDirection = LayoutDirection.Rtl,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    ThemedToolPanel(
                        title = "Art Deco Progress",
                        subtitle = "RTL Hairline Rule & Leading Spine",
                        onClose = {},
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = "Asset Sync · 65%",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            ThemedLinearProgressIndicator(
                                progress = { 0.65f },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Text(
                                text = "Mesh Cache · 30%",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            ThemedLinearProgressIndicator(
                                progress = { 0.30f },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
        captureRootSnapshot(
            frameCount = 6,
            layoutDirection = LayoutDirection.Rtl,
        )
    }

    @Composable
    private fun ArtDecoMoreScreenFixture(
        host: ViewerHost,
        palette: PaletteDef,
    ) {
        ArtDecoThemeFixture(palette = palette) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background),
            ) {
                MoreScreen(host = host)
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoMoreScreenDark() {
        val host = seedDeterministicHost()
        host.setLayout(artDecoPack.key)
        host.setPalette(decoPalette.key)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoMoreScreenFixture(host = host, palette = decoPalette)
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpArtDecoMoreScreenLight() {
        val host = seedDeterministicHost()
        host.setLayout(artDecoPack.key)
        host.setPalette(lightCatalogPalette.key)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            ArtDecoMoreScreenFixture(host = host, palette = lightCatalogPalette)
        }
        captureRootSnapshot(frameCount = 6)
    }

    private companion object {
        private const val FIXED_TIMESTAMP_MS = 1_700_000_000_000L
        private val AVATAR_SELF_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000201")
        private val AVATAR_RESIDENT_A_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000202")
        private val AVATAR_RESIDENT_B_ID: UUID = UUID.fromString("00000000-0000-0000-0000-000000000203")
    }
}
