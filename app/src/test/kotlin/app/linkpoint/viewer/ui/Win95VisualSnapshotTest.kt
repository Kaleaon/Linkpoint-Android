package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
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
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.SkinSlider
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedTab
import app.linkpoint.viewer.ui.components.ThemedTabRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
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

object Win95VisualSnapshotSpec : DefaultRoborazziVisualSnapshotSpec(
    suiteClassName = "Win95VisualSnapshotTest",
    testMethodNames = listOf(
        "compactPhone360dpWin95BeveledControlsRetroOs",
        "compactPhone360dpWin95BeveledControlsWin95Classic",
        "compactPhone360dpWin95ShellRetroOs",
        "compactPhone360dpWin95ShellWin95Classic",
        "desktop1440dpWin95MenuBarViewDropdownRetroOs",
        "desktop1440dpWin95MenuBarViewDropdownWin95Classic",
        "desktop1440dpWin95StartMenuPopupRetroOs",
        "desktop1440dpWin95StartMenuPopupWin95Classic",
        "desktop1440dpWin95WorkspaceWithFloatersRetroOs",
        "desktop1440dpWin95WorkspaceWithFloatersWin95Classic",
        "tablet1024dpWin95ShellAndControlsRetroOs",
        "tablet1024dpWin95ShellAndControlsWin95Classic",
    ),
)

/**
 * Deterministic Roborazzi visual snapshot tests for Windows 95 ([LayoutPacks.WIN95]) across both
 * canonical variants (`win95_classic` and `retro_os`):
 * - Compact phone (`w360dp-h800dp`): [LinkpointNavChromeShell] with [NavChrome.WIN95_CLASSIC] and
 *   beveled control galleries ([ThemedButton], [ThemedChip], [ThemedSwitch], [ThemedCheckbox],
 *   [ThemedRadioRow], [SkinSlider], [ThemedTextField], [ThemedTabRow], [ThemedToolPanel]).
 * - Tablet (`w1024dp-h768dp-land`): wide shell chrome and beveled tool panels.
 * - Desktop (`w1440dp-h900dp-land`): [DesktopWorkspaceShell] + [DesktopFloatersHost] with active,
 *   inactive, shaded, and minimized floaters verifying symmetric `2dp` x `2dp` zero-blur bevel
 *   shadows, plus an open [DesktopMenuBar] `View` dropdown popup.
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35, pinned `1.0f` font
 *   scale, UTC timezone, reduced motion, and native graphics (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`).
 * - Uses `1%` perceptual diff threshold for phone/tablet captures and strict `0.2%` desktop
 *   threshold for `1440x900` captures via [VisualSnapshotTestSupport].
 *
 * Local commands:
 * - Record / update Win95 golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*Win95VisualSnapshotTest" --dependency-verification=strict`
 * - Verify Win95 snapshots against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*Win95VisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Win95VisualSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val testName = TestName()

    private val win95ClassicPalette: PaletteDef by lazy { Palettes.byKey("win95_classic") }
    private val retroOsPalette: PaletteDef by lazy { Palettes.byKey("retro_os") }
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
        interactionMode: LayoutInteractionMode = LayoutInteractionMode.TOUCH,
    ) {
        advanceDeterministicFrames(frameCount = frameCount, settleTimeMs = settleTimeMs)
        val configName = Win95VisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            interactionMode = interactionMode,
        )
    }

    private fun seedDeterministicHost(
        host: ViewerHost,
        palette: PaletteDef,
    ) {
        host.networkMonitor.setOnlineStatus(true)
        host.setPrivacyShieldManualEnabled(false)
        host.setLayout(LayoutPacks.WIN95.key)
        host.setPalette(palette.key)
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
    }

    private fun seedCanonicalDesktopFloaters(
        desktopHost: ViewerHost,
        palette: PaletteDef,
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
        if ("radar" !in desktopHost.shadedLayoutPanels.value) {
            desktopHost.toggleLayoutPanelShaded("radar")
        }
        desktopHost.floatLayoutPanel("inventory", LpRect(xDp = 1056, yDp = 16, widthDp = 346, heightDp = 400))
        desktopHost.floatLayoutPanel("diagnostics", LpRect(xDp = 1056, yDp = 432, widthDp = 346, heightDp = 360))
        desktopHost.minimiseLayoutPanel("diagnostics")
        desktopHost.focusLayoutPanel("inventory")
    }

    @Composable
    private fun Win95DeterministicFixture(
        palette: PaletteDef,
        content: @Composable () -> Unit,
    ) {
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = baseDensity.density, fontScale = 1.0f),
            LocalReduceMotionPreference provides true,
            LocalDecorativeMotionAllowed provides false,
        ) {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.WIN95,
            ) {
                content()
            }
        }
    }

    @Composable
    private fun Win95ShellFixture(
        app: TestLinkpointApp,
        isWide: Boolean,
        palette: PaletteDef,
        title: String = "World",
        subtitle: String = "Ahern (128, 128)",
        content: @Composable () -> Unit,
    ) {
        Win95DeterministicFixture(palette = palette) {
            LinkpointNavChromeShell(
                navChrome = NavChrome.WIN95_CLASSIC,
                state = ShellChromeState(
                    title = title,
                    subtitle = subtitle,
                    balance = "L$ 2,500",
                    isWide = isWide,
                    snack = remember { SnackbarHostState() },
                    host = app.host,
                    destinationBadges = mapOf(NavDestination.CHAT to 2),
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
                ),
                content = content,
            )
        }
    }

    @Composable
    private fun Win95DesktopWorkspaceFixture(
        desktopHost: ViewerHost,
        palette: PaletteDef,
    ) {
        Win95DeterministicFixture(palette = palette) {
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
    private fun Win95BeveledControlsContent(paletteLabel: String) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemedTabRow(
                selectedTabIndex = 0,
                modifier = Modifier.fillMaxWidth(),
            ) {
                ThemedTab(
                    selected = true,
                    onClick = {},
                    text = { Text("General") },
                )
                ThemedTab(
                    selected = false,
                    onClick = {},
                    text = { Text("Display") },
                )
                ThemedTab(
                    selected = false,
                    onClick = {},
                    text = { Text("Audio") },
                )
            }
            ThemedToolPanel(
                title = "System Properties",
                subtitle = paletteLabel,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedTextField(
                        value = "Ahern (128, 128)",
                        onValueChange = {},
                        label = { Text("Home Region") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.PRIMARY,
                        ) {
                            Text("OK")
                        }
                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.TONAL,
                        ) {
                            Text("Apply")
                        }
                        ThemedChip(
                            onClick = {},
                            label = { Text("Classic") },
                            selected = true,
                        )
                    }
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
                            title = "Hard 2dp bevel shadow",
                            selected = true,
                            onClick = {},
                        )
                        ThemedRadioRow(
                            title = "Flat classic chrome",
                            selected = false,
                            onClick = {},
                        )
                    }
                    SkinSlider(
                        value = 0.65f,
                        onValueChange = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }

    private fun captureShellSnapshot(
        palette: PaletteDef,
        isWide: Boolean,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        seedDeterministicHost(app.host, palette = palette)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            Win95ShellFixture(
                app = app,
                isWide = isWide,
                palette = palette,
            ) {
                if (isWide) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(modifier = Modifier.weight(1f)) {
                            ThemedToolPanel(
                                title = "Region Status",
                                subtitle = palette.name,
                                onClose = {},
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "Parcel: Welcome Island · 60 FPS · Hard 2dp bevel shadow",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    ThemedButton(
                                        onClick = {},
                                        variant = ThemedButtonVariant.PRIMARY,
                                    ) {
                                        Text("Teleport")
                                    }
                                    ThemedButton(
                                        onClick = {},
                                        variant = ThemedButtonVariant.TONAL,
                                    ) {
                                        Text("Map")
                                    }
                                }
                            }
                        }
                        Box(modifier = Modifier.weight(1.2f)) {
                            Win95BeveledControlsContent(paletteLabel = palette.key)
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemedToolPanel(
                            title = "Region Status",
                            subtitle = palette.name,
                            onClose = {},
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "Parcel: Welcome Island · 60 FPS · Hard 2dp bevel shadow",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ThemedButton(
                                    onClick = {},
                                    variant = ThemedButtonVariant.PRIMARY,
                                ) {
                                    Text("Teleport")
                                }
                                ThemedButton(
                                    onClick = {},
                                    variant = ThemedButtonVariant.TONAL,
                                ) {
                                    Text("Map")
                                }
                            }
                        }
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    private fun captureBeveledControlsSnapshot(palette: PaletteDef) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        seedDeterministicHost(app.host, palette = palette)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            Win95DeterministicFixture(palette = palette) {
                Win95BeveledControlsContent(paletteLabel = palette.key)
            }
        }
        captureRootSnapshot()
    }

    private fun captureDesktopWorkspaceSnapshot(palette: PaletteDef) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val desktopHost = ViewerHost(app)
        try {
            seedCanonicalDesktopFloaters(desktopHost, palette = palette)
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                Win95DesktopWorkspaceFixture(
                    desktopHost = desktopHost,
                    palette = palette,
                )
            }
            captureRootSnapshot(interactionMode = LayoutInteractionMode.DESKTOP_POINTER)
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
                Win95DesktopWorkspaceFixture(
                    desktopHost = desktopHost,
                    palette = palette,
                )
            }
            advanceDeterministicFrames(frameCount = 4)
            val _ = composeRule.onNodeWithTag("desktop_menu_header_view").performClick()
            advanceDeterministicFrames(frameCount = 6, settleTimeMs = 300L)
            val configName = Win95VisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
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

    private fun captureDesktopStartMenuPopupSnapshot(palette: PaletteDef) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val desktopHost = ViewerHost(app)
        try {
            seedCanonicalDesktopFloaters(desktopHost, palette = palette)
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                Win95DesktopWorkspaceFixture(
                    desktopHost = desktopHost,
                    palette = palette,
                )
            }
            advanceDeterministicFrames(frameCount = 4)
            val _ = composeRule.onNodeWithTag("win95_start_button").performClick()
            advanceDeterministicFrames(frameCount = 6, settleTimeMs = 300L)
            val configName = Win95VisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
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
    fun compactPhone360dpWin95ShellWin95Classic() {
        captureShellSnapshot(palette = win95ClassicPalette, isWide = false)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpWin95ShellRetroOs() {
        captureShellSnapshot(palette = retroOsPalette, isWide = false)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpWin95BeveledControlsWin95Classic() {
        captureBeveledControlsSnapshot(palette = win95ClassicPalette)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpWin95BeveledControlsRetroOs() {
        captureBeveledControlsSnapshot(palette = retroOsPalette)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpWin95ShellAndControlsWin95Classic() {
        captureShellSnapshot(palette = win95ClassicPalette, isWide = true)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpWin95ShellAndControlsRetroOs() {
        captureShellSnapshot(palette = retroOsPalette, isWide = true)
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktop1440dpWin95WorkspaceWithFloatersWin95Classic() {
        captureDesktopWorkspaceSnapshot(palette = win95ClassicPalette)
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktop1440dpWin95WorkspaceWithFloatersRetroOs() {
        captureDesktopWorkspaceSnapshot(palette = retroOsPalette)
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktop1440dpWin95MenuBarViewDropdownWin95Classic() {
        captureDesktopMenuBarViewDropdownSnapshot(palette = win95ClassicPalette)
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktop1440dpWin95MenuBarViewDropdownRetroOs() {
        captureDesktopMenuBarViewDropdownSnapshot(palette = retroOsPalette)
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktop1440dpWin95StartMenuPopupWin95Classic() {
        captureDesktopStartMenuPopupSnapshot(palette = win95ClassicPalette)
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktop1440dpWin95StartMenuPopupRetroOs() {
        captureDesktopStartMenuPopupSnapshot(palette = retroOsPalette)
    }
}
