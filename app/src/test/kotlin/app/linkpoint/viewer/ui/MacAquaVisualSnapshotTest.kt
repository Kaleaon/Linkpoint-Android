package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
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
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.SkinCheckboxIndicator
import app.linkpoint.viewer.ui.components.SkinRadioIndicator
import app.linkpoint.viewer.ui.components.SkinSlider
import app.linkpoint.viewer.ui.components.SkinSwitchIndicator
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedTab
import app.linkpoint.viewer.ui.components.ThemedTabRow
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.world.ViewportHoverTarget
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.TimeZone
import java.util.UUID
import kotlin.math.PI

object MacAquaVisualSnapshotSpec : DefaultRoborazziVisualSnapshotSpec(
    suiteClassName = "MacAquaVisualSnapshotTest",
    testMethodNames = listOf(
        "compactPhone360dpMacAquaGelControlsDark",
        "compactPhone360dpMacAquaGelControlsHighContrastDark",
        "compactPhone360dpMacAquaGelControlsHighContrastLight",
        "compactPhone360dpMacAquaGelControlsLight",
        "compactPhone360dpMacAquaLoginDark",
        "compactPhone360dpMacAquaLoginLight",
        "compactPhone360dpMacAquaMoreScreenDark",
        "compactPhone360dpMacAquaMoreScreenLight",
        "compactPhone360dpMacAquaReducedEffectsDark",
        "compactPhone360dpMacAquaReducedEffectsDialogDark",
        "compactPhone360dpMacAquaReducedEffectsDialogLight",
        "compactPhone360dpMacAquaReducedEffectsLight",
        "compactPhone360dpMacAquaShellDark",
        "compactPhone360dpMacAquaShellFontScale150Light",
        "compactPhone360dpMacAquaShellLight",
        "desktop1440dpMacAquaMenuBarViewDropdownDark",
        "desktop1440dpMacAquaMenuBarViewDropdownLight",
        "desktop1440dpMacAquaWorkspaceWithCanonicalFloatersDark",
        "desktop1440dpMacAquaWorkspaceWithCanonicalFloatersLight",
        "desktop1440dpMacAquaWorkspaceWithShadedFloaterDark",
        "desktop1440dpMacAquaWorkspaceWithShadedFloaterLight",
        "tablet1024dpMacAquaHudAndChatDark",
        "tablet1024dpMacAquaHudAndChatLight",
        "tablet1024dpMacAquaPorcelainOverlaysDark",
        "tablet1024dpMacAquaPorcelainOverlaysLight",
        "tablet1024dpMacAquaShellWideDark",
        "tablet1024dpMacAquaShellWideLight",
        "tablet1024dpMacAquaWorldOverlaysDark",
        "tablet1024dpMacAquaWorldOverlaysLight",
    ),
)

/**
 * Deterministic Roborazzi visual snapshot tests for Mac OS X Aqua ([LayoutPacks.MAC_AQUA])
 * using its canonical daylight `aqua_pinstripe` palette across compact phone (`w360dp-h800dp`)
 * and wide tablet (`w1024dp-h768dp-land`) form factors, plus a dark-palette compact phone
 * baseline, [LoginScreen] header and porcelain [LoginCardShell], native Aqua gel controls
 * ([SkinSwitchIndicator], [SkinCheckboxIndicator], [SkinRadioIndicator], [SkinSlider]) and
 * [ThemedHudChip], HUD and chat surfaces ([DesktopCameraHud], [ThemedHudSurface],
 * [ThemedToolPanel], [WorldChatBar]), reduced-effects fallback
 * (`LocalGlassEffectsEnabled provides false`), `1.5x` accessibility font scaling, and `1440x900`
 * (`w1440dp-h900dp-land`) desktop workspace floaters ([DesktopWorkspaceShell],
 * [DesktopFloatersHost], active/inactive [FloaterWindowFrame] chrome, focused Aqua gel / unfocused
 * / minimized taskbar pills, and an open [DesktopMenuBar] `View` dropdown popup).
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35, pinned `1.0f` font
 *   scale (except the `1.5x` accessibility scaling test), UTC timezone, reduced motion, and
 *   native graphics (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`).
 * - Uses a 1% perceptual diff threshold (`changeThreshold = 0.01f`) for phone/tablet captures
 *   and the strict 0.2% desktop threshold (`changeThreshold = 0.002f`) for `1440x900` captures.
 *
 * Local commands:
 * - Record / update ONLY Mac Aqua golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*MacAquaVisualSnapshotTest" --dependency-verification=strict`
 * - Verify against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*MacAquaVisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MacAquaVisualSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val testName = TestName()

    private val aquaPinstripePalette: PaletteDef by lazy { Palettes.byKey("aqua_pinstripe") }
    private val darkPalette: PaletteDef by lazy { Palettes.ALL.first { !it.light } }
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
    ) {
        advanceDeterministicFrames(frameCount = frameCount, settleTimeMs = settleTimeMs)
        val configName = MacAquaVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
        )
    }

    private fun captureDialogOrRootSnapshot(
        frameCount: Int = 4,
        settleTimeMs: Long = 300L,
    ) {
        advanceDeterministicFrames(frameCount = frameCount, settleTimeMs = settleTimeMs)
        val configName = MacAquaVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            useDialogRootIfPresent = true,
        )
    }

    private fun seedDeterministicHost(
        host: ViewerHost,
        palette: PaletteDef = aquaPinstripePalette,
    ) {
        host.networkMonitor.setOnlineStatus(true)
        host.setPrivacyShieldManualEnabled(false)
        host.setLayout(LayoutPacks.MAC_AQUA.key)
        host.setPalette(palette.key)
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
    }

    private fun seedCanonicalDesktopFloaters(
        desktopHost: ViewerHost,
        palette: PaletteDef = aquaPinstripePalette,
        shadeRadar: Boolean = false,
    ) {
        seedDeterministicHost(desktopHost, palette = palette)
        desktopHost.updateLayoutViewport(1440, 828)
        for (def in LpLayoutModel.REGISTRY) {
            if (!def.bridgeExtra && def.id != "world_3d") {
                desktopHost.closeLayoutPanel(def.id)
            }
        }
        desktopHost.floatLayoutPanel("friends", LpRect(xDp = 16, yDp = 16, widthDp = 340, heightDp = 380))
        desktopHost.floatLayoutPanel("chat", LpRect(xDp = 16, yDp = 420, widthDp = 460, heightDp = 320))
        desktopHost.floatLayoutPanel("radar", LpRect(xDp = 520, yDp = 16, widthDp = 340, heightDp = 340))
        if (shadeRadar && "radar" !in desktopHost.shadedLayoutPanels.value) {
            desktopHost.toggleLayoutPanelShaded("radar")
        }
        desktopHost.floatLayoutPanel("inventory", LpRect(xDp = 1056, yDp = 16, widthDp = 346, heightDp = 400))
        desktopHost.floatLayoutPanel("diagnostics", LpRect(xDp = 1056, yDp = 432, widthDp = 346, heightDp = 360))
        desktopHost.minimiseLayoutPanel("diagnostics")
        desktopHost.focusLayoutPanel("inventory")
    }

    @Composable
    private fun MacAquaDesktopWorkspaceFixture(
        desktopHost: ViewerHost,
        palette: PaletteDef = aquaPinstripePalette,
    ) {
        MacAquaDeterministicFixture(palette = palette) {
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
                            text = "Desktop Floater: $panelId",
                            modifier = Modifier.padding(12.dp),
                        )
                    },
                )
            }
        }
    }

    @Composable
    private fun MacAquaDeterministicFixture(
        palette: PaletteDef = aquaPinstripePalette,
        fontScale: Float = 1.0f,
        glassEffectsEnabled: Boolean = true,
        highContrastOverride: Boolean? = null,
        content: @Composable () -> Unit,
    ) {
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            LocalReduceMotionPreference provides true,
            LocalDecorativeMotionAllowed provides false,
            LocalGlassEffectsEnabled provides glassEffectsEnabled,
        ) {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.MAC_AQUA,
                highContrastOverride = highContrastOverride,
            ) {
                content()
            }
        }
    }

    @Composable
    private fun MacAquaShellFixture(
        host: ViewerHost,
        isWide: Boolean,
        palette: PaletteDef = aquaPinstripePalette,
        fontScale: Float = 1.0f,
        glassEffectsEnabled: Boolean = true,
        highContrastOverride: Boolean? = null,
        selectedDestination: NavDestination = NavDestination.CHAT,
        title: String = "Local Chat",
        subtitle: String = "Welcome Island · 128,128",
        content: @Composable () -> Unit,
    ) {
        MacAquaDeterministicFixture(
            palette = palette,
            fontScale = fontScale,
            glassEffectsEnabled = glassEffectsEnabled,
            highContrastOverride = highContrastOverride,
        ) {
            val state = ShellChromeState(
                title = title,
                subtitle = subtitle,
                balance = "L$1,250",
                isWide = isWide,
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
            MacAquaShell(
                state = state,
                content = content,
            )
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMacAquaShellLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicHost(host, palette = aquaPinstripePalette)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaShellFixture(
                host = host,
                isWide = false,
                palette = aquaPinstripePalette,
                selectedDestination = NavDestination.CHAT,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ThemedToolPanel(
                        title = "Region Status",
                        subtitle = "Welcome Island · Aqua Pinstripe",
                        onClose = {},
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Simulator FPS: 45.0 · Time Dilation: 1.00",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Compact Aqua pinstripe titlebar and bottom dock in daylight palette.",
                            style = MaterialTheme.typography.bodySmall,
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
    fun compactPhone360dpMacAquaShellDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicHost(host, palette = darkPalette)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaShellFixture(
                host = host,
                isWide = false,
                palette = darkPalette,
                selectedDestination = NavDestination.CHAT,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ThemedToolPanel(
                        title = "Region Status",
                        subtitle = "Welcome Island · Dark Baseline",
                        onClose = {},
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Simulator FPS: 45.0 · Time Dilation: 1.00",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Compact Mac Aqua chrome verified under the default dark palette.",
                            style = MaterialTheme.typography.bodySmall,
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
    fun tablet1024dpMacAquaShellWideLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicHost(host, palette = aquaPinstripePalette)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaShellFixture(
                host = host,
                isWide = true,
                palette = aquaPinstripePalette,
                selectedDestination = NavDestination.WORLD,
                title = "Welcome Island",
                subtitle = "Welcome Island · 128,128",
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ThemedToolPanel(
                        title = "Aqua Wide Workspace",
                        subtitle = "Sidebar Rail · Pinstripe Titlebar",
                        onClose = {},
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Active Avatars: 14 · Parcel Audio: Connected · Balance: L$1,250",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Canonical daylight aqua_pinstripe palette with wide Aqua navigation rail.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    ThemedHudSurface(
                        showTopStrip = true,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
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
                                text = "Camera: Orbit · Fly: Off · Voice: Ready",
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
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMacAquaShellWideDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicHost(host, palette = darkPalette)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaShellFixture(
                host = host,
                isWide = true,
                palette = darkPalette,
                selectedDestination = NavDestination.WORLD,
                title = "Welcome Island",
                subtitle = "Welcome Island · 128,128",
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ThemedToolPanel(
                        title = "Aqua Wide Workspace",
                        subtitle = "Sidebar Rail · Dark Baseline",
                        onClose = {},
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Active Avatars: 14 · Parcel Audio: Connected · Balance: L$1,250",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Dark palette baseline with wide Aqua navigation rail.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    ThemedHudSurface(
                        showTopStrip = true,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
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
                                text = "Camera: Orbit · Fly: Off · Voice: Ready",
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

    @Composable
    private fun MacAquaGelControlsContent() {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "Mac Aqua Gel Controls",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            ThemedToolPanel(
                title = "Switches, Checkboxes & Radios",
                subtitle = "Enabled vs Disabled",
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SkinSwitchIndicator(checked = true, enabled = true)
                    SkinSwitchIndicator(checked = false, enabled = true)
                    SkinSwitchIndicator(checked = true, enabled = false)
                    SkinSwitchIndicator(checked = false, enabled = false)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SkinCheckboxIndicator(checked = true, enabled = true)
                    SkinCheckboxIndicator(checked = false, enabled = true)
                    SkinCheckboxIndicator(checked = true, enabled = false)
                    SkinCheckboxIndicator(checked = false, enabled = false)
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SkinRadioIndicator(selected = true, enabled = true)
                    SkinRadioIndicator(selected = false, enabled = true)
                    SkinRadioIndicator(selected = true, enabled = false)
                    SkinRadioIndicator(selected = false, enabled = false)
                }
            }
            ThemedToolPanel(
                title = "Aqua Gel Sliders",
                subtitle = "Enabled (65%) & Disabled (35%)",
                modifier = Modifier.fillMaxWidth(),
            ) {
                SkinSlider(
                    value = 0.65f,
                    onValueChange = {},
                    enabled = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                SkinSlider(
                    value = 0.35f,
                    onValueChange = {},
                    enabled = false,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            ThemedToolPanel(
                title = "HUD Chips",
                subtitle = "Active / Inactive · Enabled / Disabled",
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedHudChip(
                        label = "Active On",
                        active = true,
                        enabled = true,
                        onClick = {},
                    )
                    ThemedHudChip(
                        label = "Idle On",
                        active = false,
                        enabled = true,
                        onClick = {},
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedHudChip(
                        label = "Active Off",
                        active = true,
                        enabled = false,
                        onClick = {},
                    )
                    ThemedHudChip(
                        label = "Idle Off",
                        active = false,
                        enabled = false,
                        onClick = {},
                    )
                }
            }
        }
    }

    @Composable
    private fun MacAquaHudAndChatContent(host: ViewerHost) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(16.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DesktopCameraHud(
                    camMode = CameraMode.ORBIT,
                    onAction = {},
                    onClose = {},
                )
                ThemedHudSurface(
                    showTopStrip = true,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "MAC AQUA HUD SURFACE",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "Camera: Orbit · Altitude: 25m · Region: Welcome Island",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
                ThemedToolPanel(
                    title = "Aqua Tool Panel",
                    subtitle = "Welcome Island · 128, 128 · 45.0 FPS",
                    onClose = {},
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Porcelain tool panel body with Aqua pinstripe header and traffic lights.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
            WorldChatBar(
                host = host,
                focusRequester = remember { FocusRequester() },
                onOpenFullChat = {},
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            )
        }
    }

    @Composable
    private fun MacAquaReducedEffectsShellContent(
        host: ViewerHost,
        palette: PaletteDef,
    ) {
        MacAquaShellFixture(
            host = host,
            isWide = false,
            palette = palette,
            glassEffectsEnabled = false,
            selectedDestination = NavDestination.WORLD,
            title = "Reduced Effects",
            subtitle = "Glass Shaders Disabled",
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ThemedTabRow(selectedTabIndex = 0) {
                    ThemedTab(
                        selected = true,
                        onClick = {},
                        text = { Text("Controls") },
                    )
                    ThemedTab(
                        selected = false,
                        onClick = {},
                        text = { Text("Chat") },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedButton(
                        onClick = {},
                        variant = ThemedButtonVariant.PRIMARY,
                    ) {
                        Text("Apply")
                    }
                    ThemedButton(
                        onClick = {},
                        variant = ThemedButtonVariant.OUTLINED,
                    ) {
                        Text("Reset")
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedChip(
                        onClick = {},
                        selected = true,
                        label = { Text("Local") },
                    )
                    ThemedChip(
                        onClick = {},
                        selected = false,
                        label = { Text("Objects") },
                    )
                }
                ThemedHudSurface(
                    showTopStrip = true,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedHudChip(
                            label = "Active",
                            active = true,
                            enabled = true,
                            onClick = {},
                        )
                        ThemedHudChip(
                            label = "Idle",
                            active = false,
                            enabled = true,
                            onClick = {},
                        )
                        SkinSwitchIndicator(checked = true, enabled = true)
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(144.dp),
                ) {
                    FloaterWindowFrame(
                        panelId = "reduced_effects_floater",
                        title = "Region Info",
                        rect = LpRect(xDp = 0, yDp = 0, widthDp = 340, heightDp = 140),
                        viewport = LpViewport(widthDp = 340, heightDp = 144),
                        stackIndex = 0,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Text(
                            text = "Opaque Mac Aqua floater fallback.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(10.dp),
                        )
                    }
                }
                ThemedToolPanel(
                    title = "Fallback Porcelain Panel",
                    subtitle = "LocalGlassEffectsEnabled = false",
                    onClose = {},
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = "Surfaces remain legible without glass shaders.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                WorldChatBar(
                    host = host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    @Composable
    private fun MacAquaReducedEffectsDialogContent(palette: PaletteDef) {
        MacAquaDeterministicFixture(
            palette = palette,
            glassEffectsEnabled = false,
        ) {
            ThemedDialog(
                title = "Reduced Effects Dialog",
                subtitle = "LocalGlassEffectsEnabled = false",
                onDismissRequest = {},
                playTransitionSound = false,
                dismissButton = {
                    ThemedButton(onClick = {}, variant = ThemedButtonVariant.OUTLINED) {
                        Text("Cancel")
                    }
                },
                confirmButton = {
                    ThemedButton(onClick = {}, variant = ThemedButtonVariant.PRIMARY) {
                        Text("Confirm")
                    }
                },
            ) {
                Text(
                    text = "Dialog chrome and Aqua gel actions stay opaque and legible when glass shaders are disabled.",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }

    @Composable
    private fun MacAquaWorldOverlaysContent() {
        val look = LocalLinkpointLook.current
        val activeToasts = remember {
            listOf(
                NearbyChatToastItem(
                    entry = ChatEntry(
                        id = 201L,
                        timestampMs = 1_700_000_000_000L,
                        kind = ChatKind.LOCAL,
                        fromId = null,
                        fromName = "Alice",
                        text = "Welcome to Ahern Plaza!",
                    ),
                    expiresAtMs = 1_700_000_010_000L,
                ),
                NearbyChatToastItem(
                    entry = ChatEntry(
                        id = 202L,
                        timestampMs = 1_700_000_001_000L,
                        kind = ChatKind.LOCAL,
                        fromId = null,
                        fromName = "Bob",
                        text = "Aqua gel toast stack looks crisp.",
                    ),
                    expiresAtMs = 1_700_000_011_000L,
                ),
                NearbyChatToastItem(
                    entry = ChatEntry(
                        id = 203L,
                        timestampMs = 1_700_000_002_000L,
                        kind = ChatKind.LOCAL,
                        fromId = null,
                        fromName = "Clara",
                        text = "Ready to explore the harbour.",
                    ),
                    expiresAtMs = 1_700_000_012_000L,
                ),
            )
        }
        val pieSlices = remember {
            resolveRadialPieSlices(
                isAvatar = false,
                hasTargetId = true,
                isSelfAvatar = false,
                hasOwnerProfileId = true,
                canPerformWorldInventoryActions = true,
                isMuted = false,
                touchBlockedByRlva = false,
                sitBlockedByRlva = false,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(24.dp),
        ) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .width(420.dp),
            ) {
                NearbyChatOverlayStrip(
                    toasts = activeToasts,
                    translationStates = emptyMap(),
                    privacyShieldActive = false,
                    shape = look.feedShape,
                    onTapToast = {},
                )
            }
            VirtualTouchJoystick(
                horizontalMode = JoystickHorizontalMode.TURN,
                onStateChanged = {},
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(bottom = 12.dp),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(440.dp),
            ) {
                WorldRadialPieMenuContent(
                    targetName = "Harbour Beacon",
                    anchorXPx = null,
                    anchorYPx = null,
                    slices = pieSlices,
                    onSelectAction = {},
                    onMoreActions = {},
                    onDismiss = {},
                )
            }
        }
    }

    @Composable
    private fun MacAquaPorcelainOverlaysContent() {
        val hoverFlow = remember {
            MutableStateFlow<ViewportHoverTarget?>(
                ViewportHoverTarget(
                    label = "Aqua Fountain",
                    screenX = 220f,
                    screenY = 170f,
                ),
            )
        }
        val labelsFlow = remember {
            MutableStateFlow(
                listOf(
                    ProjectedWorldLabel(
                        kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
                        localId = 101L,
                        avatarFullId = UUID.fromString("00000000-0000-0000-0000-000000000001"),
                        text = "Alice Resident",
                        secondaryText = "6m",
                        screenX = 810f,
                        screenY = 210f,
                        distanceMeters = 6f,
                    ),
                    ProjectedWorldLabel(
                        kind = ProjectedWorldLabelKind.HOVER_TEXT,
                        localId = 102L,
                        text = "Click to inspect fountain",
                        textColorArgb = 0xFFFFFFFF.toInt(),
                        screenX = 810f,
                        screenY = 340f,
                        distanceMeters = 8f,
                    ),
                ),
            )
        }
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
                        label = "Harbour Radio",
                    ),
                ),
            )
        }
        val snackbarHostState = remember { SnackbarHostState() }
        LaunchedEffect(snackbarHostState) {
            val _ = snackbarHostState.showSnackbar(
                message = "Landmark saved to Aqua Places",
                actionLabel = "Undo",
                withDismissAction = true,
                duration = SnackbarDuration.Indefinite,
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            SoundRadarOverlay(
                blipsFlow = blipsFlow,
                visible = true,
                hudTopClearance = 80.dp,
                hudBottomClearance = 140.dp,
            )
            ViewportHoverTooltipOverlay(
                hoveredTargetFlow = hoverFlow,
                visible = true,
            )
            ProjectedWorldLabelOverlay(
                labelsFlow = labelsFlow,
                visible = true,
                allowAvatarNames = true,
            )
            LinkpointSnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 16.dp),
            )
        }
    }

    private fun captureDesktopFloatersSnapshot(
        palette: PaletteDef,
        shadeRadar: Boolean = false,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val desktopHost = ViewerHost(app)
        try {
            seedCanonicalDesktopFloaters(
                desktopHost,
                palette = palette,
                shadeRadar = shadeRadar,
            )
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                MacAquaDesktopWorkspaceFixture(
                    desktopHost = desktopHost,
                    palette = palette,
                )
            }
            captureRootSnapshot()
        } finally {
            desktopHost.close()
        }
    }

    private fun captureDesktopMenuBarViewDropdownSnapshot(palette: PaletteDef) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val desktopHost = ViewerHost(app)
        try {
            seedCanonicalDesktopFloaters(desktopHost, palette = palette)
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                MacAquaDesktopWorkspaceFixture(
                    desktopHost = desktopHost,
                    palette = palette,
                )
            }
            advanceDeterministicFrames(frameCount = 4)
            val _ = composeRule.onNodeWithTag("desktop_menu_header_view").performClick()
            advanceDeterministicFrames(frameCount = 6, settleTimeMs = 300L)
            val configName = MacAquaVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
            VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
                composeRule = composeRule,
                surfaceId = configName,
                configName = configName,
                targetNode = composeRule.onNode(isPopup()),
                invariantRootNode = composeRule.onNode(isPopup(), useUnmergedTree = true).fetchSemanticsNode(),
                interactionMode = LayoutInteractionMode.DESKTOP_POINTER,
            )
        } finally {
            desktopHost.close()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMacAquaLoginLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicHost(host, palette = aquaPinstripePalette)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaDeterministicFixture(palette = aquaPinstripePalette) {
                LoginScreen(host = host)
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMacAquaLoginDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicHost(host, palette = darkPalette)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaDeterministicFixture(palette = darkPalette) {
                LoginScreen(host = host)
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMacAquaGelControlsLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaDeterministicFixture(palette = aquaPinstripePalette) {
                MacAquaGelControlsContent()
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMacAquaGelControlsDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaDeterministicFixture(palette = darkPalette) {
                MacAquaGelControlsContent()
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMacAquaGelControlsHighContrastLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaDeterministicFixture(
                palette = aquaPinstripePalette,
                highContrastOverride = true,
            ) {
                MacAquaGelControlsContent()
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMacAquaGelControlsHighContrastDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaDeterministicFixture(
                palette = darkPalette,
                highContrastOverride = true,
            ) {
                MacAquaGelControlsContent()
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMacAquaHudAndChatLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicHost(host, palette = aquaPinstripePalette)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaDeterministicFixture(palette = aquaPinstripePalette) {
                MacAquaHudAndChatContent(host = host)
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMacAquaHudAndChatDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicHost(host, palette = darkPalette)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaDeterministicFixture(palette = darkPalette) {
                MacAquaHudAndChatContent(host = host)
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMacAquaReducedEffectsLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicHost(host, palette = aquaPinstripePalette)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaReducedEffectsShellContent(
                host = host,
                palette = aquaPinstripePalette,
            )
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMacAquaReducedEffectsDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicHost(host, palette = darkPalette)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaReducedEffectsShellContent(
                host = host,
                palette = darkPalette,
            )
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMacAquaReducedEffectsDialogLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaReducedEffectsDialogContent(palette = aquaPinstripePalette)
        }
        captureDialogOrRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMacAquaReducedEffectsDialogDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaReducedEffectsDialogContent(palette = darkPalette)
        }
        captureDialogOrRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMacAquaMoreScreenLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicHost(host, palette = aquaPinstripePalette)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaDeterministicFixture(palette = aquaPinstripePalette) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    MoreScreen(host = host)
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMacAquaMoreScreenDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicHost(host, palette = darkPalette)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaDeterministicFixture(palette = darkPalette) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    MoreScreen(host = host)
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMacAquaWorldOverlaysLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaDeterministicFixture(palette = aquaPinstripePalette) {
                MacAquaWorldOverlaysContent()
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMacAquaWorldOverlaysDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaDeterministicFixture(palette = darkPalette) {
                MacAquaWorldOverlaysContent()
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMacAquaPorcelainOverlaysLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaDeterministicFixture(palette = aquaPinstripePalette) {
                MacAquaPorcelainOverlaysContent()
            }
        }
        captureRootSnapshot(frameCount = 6, settleTimeMs = 300L)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMacAquaPorcelainOverlaysDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaDeterministicFixture(palette = darkPalette) {
                MacAquaPorcelainOverlaysContent()
            }
        }
        captureRootSnapshot(frameCount = 6, settleTimeMs = 300L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMacAquaShellFontScale150Light() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicHost(host, palette = aquaPinstripePalette)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MacAquaShellFixture(
                host = host,
                isWide = false,
                palette = aquaPinstripePalette,
                fontScale = 1.5f,
                selectedDestination = NavDestination.CHAT,
                title = "Local Chat",
                subtitle = "Welcome Island · 128,128",
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    ThemedToolPanel(
                        title = "Accessibility 1.5x",
                        subtitle = "Aqua Header & Dock Scaling",
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Pinstripe titlebar, porcelain panel, and Aqua dock remain legible without clipping at 1.5x font scale.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktop1440dpMacAquaWorkspaceWithCanonicalFloatersLight() {
        captureDesktopFloatersSnapshot(palette = aquaPinstripePalette)
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktop1440dpMacAquaWorkspaceWithCanonicalFloatersDark() {
        captureDesktopFloatersSnapshot(palette = darkPalette)
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktop1440dpMacAquaWorkspaceWithShadedFloaterLight() {
        captureDesktopFloatersSnapshot(
            palette = aquaPinstripePalette,
            shadeRadar = true,
        )
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktop1440dpMacAquaWorkspaceWithShadedFloaterDark() {
        captureDesktopFloatersSnapshot(
            palette = darkPalette,
            shadeRadar = true,
        )
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktop1440dpMacAquaMenuBarViewDropdownLight() {
        captureDesktopMenuBarViewDropdownSnapshot(palette = aquaPinstripePalette)
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktop1440dpMacAquaMenuBarViewDropdownDark() {
        captureDesktopMenuBarViewDropdownSnapshot(palette = darkPalette)
    }
}
