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
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.audio.ParcelAudioState
import app.linkpoint.viewer.audio.StreamStatus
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
import app.linkpoint.viewer.ui.components.SkinSlider
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedTab
import app.linkpoint.viewer.ui.components.ThemedTabRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedToolPanel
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

object WinampVisualSnapshotSpec : DefaultRoborazziVisualSnapshotSpec(
    suiteClassName = "WinampVisualSnapshotTest",
    testMethodNames = listOf(
        "compactLandscape640dpWinampShell",
        "compactPhone360dpRetroBevelTextFields",
        "compactPhone360dpWinampBottomSheetOverlay",
        "compactPhone360dpWinampControlGallery",
        "compactPhone360dpWinampDialogOverlay",
        "compactPhone360dpWinampDropdownOverlay",
        "compactPhone360dpWinampLoginDeck",
        "compactPhone360dpWinampShell",
        "compactPhone360dpWinampShellActiveEq",
        "compactPhone360dpWinampShellFontScale200",
        "compactPhone360dpWinampShellHighContrast",
        "compactPhone360dpWinampShellLight",
        "compactPhone360dpWinampShellLightHighContrast",
        "compactPhone360dpWinampShellRtl",
        "compactPhone360dpWinampSnackbarOverlay",
        "desktop1440dpWinampShell",
        "tablet1024dpWideRailWinampShellActiveEq",
        "tablet1024dpWideRailWinampShellAndPanelChrome",
    ),
)

/**
 * Deterministic Roborazzi visual snapshot tests for the Winamp Classic layout pack
 * across compact portrait phone, compact landscape, wide-rail tablet breakpoints,
 * light-palette orthogonality, native LED/fader controls, beveled overlays, and the
 * `WINAMP_DECK` login header.
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35 and native graphics
 *   (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`).
 * - Uses a 1% perceptual diff threshold (`changeThreshold = 0.01f`) for phone/tablet captures and
 *   the strict 0.2% desktop threshold (`changeThreshold = 0.002f`) for `1440x900` desktop captures
 *   to absorb sub-pixel font antialiasing differences while catching bevel, LED strip, transport
 *   dock, and panel chrome regressions.
 *
 * Local commands:
 * - Record / update Winamp golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*WinampVisualSnapshotTest" --dependency-verification=strict`
 * - Verify Winamp snapshots against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*WinampVisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WinampVisualSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val testName = TestName()

    private lateinit var previousTimeZone: TimeZone

    private val winampPack by lazy { LayoutPacks.WINAMP }
    private val winampPalette by lazy { Palettes.byKey("winamp_classic") }
    private val lightPalette by lazy { Palettes.ALL.first { it.light } }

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
        settleTimeMs: Long = 0L,
        interactionMode: LayoutInteractionMode = LayoutInteractionMode.TOUCH,
        fontScale: Float = 1.0f,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    ) {
        advanceDeterministicFrames(settleTimeMs = settleTimeMs)
        val configName = WinampVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            fontScale = fontScale,
            layoutDirection = layoutDirection,
            interactionMode = interactionMode,
        )
    }

    @Composable
    private fun WinampDeterministicFixture(
        fontScale: Float = 1.0f,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        content: @Composable () -> Unit,
    ) {
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            LocalLayoutDirection provides layoutDirection,
            LocalDecorativeMotionAllowed provides false,
        ) {
            content()
        }
    }

    @Composable
    private fun WinampShellFixture(
        app: TestLinkpointApp,
        isWide: Boolean,
        palette: PaletteDef = winampPalette,
        highContrastOverride: Boolean? = null,
        selectedDestination: NavDestination = NavDestination.WORLD,
        title: String = "World",
        subtitle: String = "Ahern (128, 128)",
        desktopChrome: DesktopChromeState = DesktopChromeState(),
        content: @Composable () -> Unit,
    ) {
        LinkpointTheme(
            palette = palette,
            layout = winampPack,
            highContrastOverride = highContrastOverride,
        ) {
            val layout = LocalLinkpointLayout.current
            val look = LocalLinkpointLook.current
            LinkpointNavChromeShell(
                navChrome = NavChrome.WINAMP_CLASSIC,
                state = ShellChromeState(
                    title = title,
                    subtitle = subtitle,
                    balance = "L$ 1,250",
                    isWide = isWide,
                    snack = remember { SnackbarHostState() },
                    host = app.host,
                    destinationBadges = mapOf(NavDestination.CHAT to 3),
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = selectedDestination,
                    onSelectDestination = {},
                    layout = layout,
                    look = look,
                    desktopChrome = desktopChrome,
                    splitMode = if (desktopChrome.enabled) SplitCockpitMode.DESKTOP_FLOATERS else SplitCockpitMode.NONE,
                ),
                content = content,
            )
        }
    }

    private fun setStateFlow(target: Any, fieldName: String, value: Any?) {
        val field = target.javaClass.getDeclaredField(fieldName)
        field.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (field.get(target) as MutableStateFlow<Any?>).value = value
    }

    private fun withConnectedActiveAudio(
        host: ViewerHost,
        block: () -> Unit,
    ) {
        val previousConnectionState = host.session.state.value
        val previousParcelAudioState = host.parcelAudio.state.value
        val wasMasterMuted = host.audioSettings.value.masterMuted
        if (wasMasterMuted) {
            host.toggleMasterMute()
        }
        setStateFlow(host.session, "_state", ConnectionState.CONNECTED)
        setStateFlow(host.parcelAudio, "_state", ParcelAudioState(music = StreamStatus.PLAYING))
        try {
            block()
        } finally {
            setStateFlow(host.parcelAudio, "_state", previousParcelAudioState)
            setStateFlow(host.session, "_state", previousConnectionState)
            if (wasMasterMuted && !host.audioSettings.value.masterMuted) {
                host.toggleMasterMute()
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpWinampShell() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            WinampDeterministicFixture {
                WinampShellFixture(app = app, isWide = false) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemedToolPanel(
                            title = "Now Playing",
                            subtitle = "Parcel Audio Stream",
                            onClose = {},
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "Station: SomaFM Groove Salad",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Bitrate: 128 kbps · Stereo · 44.1 kHz",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpWinampShellFontScale200() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        RuntimeEnvironment.setFontScale(2.0f)
        try {
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                WinampDeterministicFixture(fontScale = 2.0f) {
                    WinampShellFixture(app = app, isWide = false) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ThemedToolPanel(
                                title = "Now Playing",
                                subtitle = "Parcel Audio Stream",
                                onClose = {},
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "Station: SomaFM Groove Salad",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Bitrate: 128 kbps · Stereo · 44.1 kHz",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            captureRootSnapshot(fontScale = 2.0f)
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpWinampShellRtl() {
        RuntimeEnvironment.setQualifiers("ldrtl-w360dp-h800dp")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            WinampDeterministicFixture(layoutDirection = LayoutDirection.Rtl) {
                WinampShellFixture(app = app, isWide = false) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemedToolPanel(
                            title = "Now Playing",
                            subtitle = "Parcel Audio Stream",
                            onClose = {},
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "Station: SomaFM Groove Salad",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Bitrate: 128 kbps · Stereo · 44.1 kHz",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        captureRootSnapshot(layoutDirection = LayoutDirection.Rtl)
    }

    @Test
    fun compactLandscape640dpWinampShell() {
        RuntimeEnvironment.setQualifiers("w640dp-h360dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            WinampDeterministicFixture {
                WinampShellFixture(
                    app = app,
                    isWide = false,
                    selectedDestination = NavDestination.CHAT,
                    title = "Nearby Chat",
                    subtitle = "Ahern Sandbox · 44kHz",
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        ThemedToolPanel(
                            title = "Deck Monitor",
                            subtitle = "Compact Landscape Check",
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "LED readout strip and transport dock stay clear of overflow.",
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
    fun tablet1024dpWideRailWinampShellAndPanelChrome() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            WinampDeterministicFixture {
                WinampShellFixture(
                    app = app,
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
                            title = "Winamp Deck Chrome",
                            subtitle = "Beveled Panel & Playlist Rail",
                            onClose = {},
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "Channel A: World Viewport & Spatial Audio",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Channel B: Inventory, Chat & Region Telemetry",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        ThemedToolPanel(
                            title = "Equalizer Presets",
                            subtitle = "Canonical Winamp Classic LED Palette",
                            collapsible = true,
                            expanded = true,
                            onToggleExpanded = {},
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "Preamp +0.0 dB · 8-Band Spectrum Active",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpWinampShellLight() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            WinampDeterministicFixture {
                WinampShellFixture(
                    app = app,
                    isWide = false,
                    palette = lightPalette,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemedToolPanel(
                            title = "Now Playing",
                            subtitle = "Light Palette Orthogonality",
                            onClose = {},
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "Station: SomaFM Groove Salad",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Bitrate: 128 kbps · Stereo · 44.1 kHz",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpWinampControlGallery() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val subViews = listOf(
            SubViewEntry(id = "eq", label = "EQ"),
            SubViewEntry(id = "deck", label = "Deck"),
            SubViewEntry(id = "list", label = "Playlist"),
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            WinampDeterministicFixture {
                WinampShellFixture(
                    app = app,
                    isWide = false,
                    title = "Deck Controls",
                    subtitle = "LED · Fader · Bevel",
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ThemedSegmentedSubViewBar(
                            entries = subViews,
                            selectedId = "eq",
                            onSelect = {},
                            modifier = Modifier.fillMaxWidth(),
                        )
                        ThemedTabRow(
                            selectedTabIndex = 0,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            ThemedTab(
                                selected = true,
                                onClick = {},
                                text = { Text("Main") },
                            )
                            ThemedTab(
                                selected = false,
                                onClick = {},
                                text = { Text("Playlist") },
                            )
                            ThemedTab(
                                selected = false,
                                onClick = {},
                                text = { Text("Presets") },
                            )
                        }
                        ThemedToolPanel(
                            title = "Audio Controls",
                            subtitle = "WINAMP_LED & WINAMP_FADER",
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ThemedTextField(
                                    value = "SomaFM Groove Salad",
                                    onValueChange = {},
                                    label = { Text("Stream URL") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    ThemedChip(
                                        onClick = {},
                                        label = { Text("EQ On") },
                                        selected = true,
                                    )
                                    ThemedChip(
                                        onClick = {},
                                        label = { Text("Shuffle") },
                                        selected = false,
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
                                        title = "Stereo 44.1 kHz",
                                        selected = true,
                                        onClick = {},
                                    )
                                    ThemedRadioRow(
                                        title = "Mono 22.0 kHz",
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
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpWinampDialogOverlay() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            WinampDeterministicFixture {
                WinampShellFixture(app = app, isWide = false) {
                    ThemedDialog(
                        title = "Equalizer Preset",
                        subtitle = "Winamp Bevel Modal",
                        onDismissRequest = {},
                        playTransitionSound = false,
                        dismissButton = {
                            ThemedButton(
                                onClick = {},
                                variant = ThemedButtonVariant.OUTLINED,
                            ) {
                                Text("Cancel")
                            }
                        },
                        confirmButton = {
                            ThemedButton(
                                onClick = {},
                                variant = ThemedButtonVariant.PRIMARY,
                            ) {
                                Text("Apply")
                            }
                        },
                    ) {
                        Text(
                            text = "Apply the Classic Rock 8-band curve to the active parcel audio stream?",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        advanceDeterministicFrames(settleTimeMs = 300L)
        val configName = WinampVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            targetNode = composeRule.onNode(isDialog()),
            useDialogRootIfPresent = true,
        )
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpWinampBottomSheetOverlay() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            WinampDeterministicFixture {
                LinkpointTheme(palette = winampPalette, layout = winampPack) {
                    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        ThemedBottomSheet(
                            onDismissRequest = {},
                            title = "Equalizer Drawer",
                            subtitle = "Winamp Classic Sheet",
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
                                    text = "Preamp: +0.0 dB · 8-Band Spectrum Active",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Station: SomaFM Groove Salad · 128 kbps",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
        advanceDeterministicFrames(frameCount = 6, settleTimeMs = 1000L)
        val configName = WinampVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            useDialogRootIfPresent = true,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpWinampDropdownOverlay() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            WinampDeterministicFixture {
                LinkpointTheme(palette = winampPalette, layout = winampPack) {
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
                                Text("Deck Actions")
                            }
                            ThemedDropdownMenu(
                                expanded = true,
                                onDismissRequest = {},
                            ) {
                                ThemedDropdownMenuItem(
                                    text = { Text("Load Preset") },
                                    onClick = {},
                                    playInteractionSound = false,
                                )
                                ThemedDropdownMenuItem(
                                    text = { Text("Save Playlist") },
                                    onClick = {},
                                    playInteractionSound = false,
                                )
                                ThemedDropdownMenuItem(
                                    text = { Text("Audio Preferences") },
                                    onClick = {},
                                    playInteractionSound = false,
                                )
                            }
                        }
                    }
                }
            }
        }
        advanceDeterministicFrames(frameCount = 6, settleTimeMs = 300L)
        val configName = WinampVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            targetNode = composeRule.onNode(isPopup()),
            invariantRootNode = composeRule.onNode(isPopup(), useUnmergedTree = true).fetchSemanticsNode(),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpWinampSnackbarOverlay() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            WinampDeterministicFixture {
                WinampShellFixture(app = app, isWide = false) {
                    val snack = remember { SnackbarHostState() }
                    LaunchedEffect(Unit) {
                        val _ = snack.showSnackbar(
                            message = "Saved preset to Winamp deck",
                            actionLabel = "Undo",
                            duration = SnackbarDuration.Indefinite,
                        )
                    }
                    Box(modifier = Modifier.fillMaxSize()) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(8.dp),
                        ) {
                            ThemedToolPanel(
                                title = "Preset Manager",
                                subtitle = "Overlay Snackbar Check",
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "Active preset: Classic Rock (+2.0 dB)",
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
        }
        captureRootSnapshot(settleTimeMs = 500L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpWinampLoginDeck() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setLayout(winampPack.key)
        app.host.setPalette(winampPalette.key)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            WinampDeterministicFixture {
                LinkpointTheme(palette = winampPalette, layout = winampPack) {
                    LoginScreen(host = app.host)
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    fun desktop1440dpWinampShell() {
        RuntimeEnvironment.setQualifiers("w1440dp-h900dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val floaters = defaultDesktopFloaters().map { floater ->
            when (floater.id) {
                "inventory" -> floater.copy(isOpen = true, isMinimized = false, isFocused = true)
                "radar" -> floater.copy(isOpen = true, isMinimized = true, isFocused = false)
                else -> floater.copy(isOpen = false, isMinimized = false, isFocused = false)
            }
        }
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            WinampDeterministicFixture {
                WinampShellFixture(
                    app = app,
                    isWide = true,
                    selectedDestination = NavDestination.WORLD,
                    title = "World",
                    subtitle = "Ahern (128, 128)",
                    desktopChrome = DesktopChromeState(
                        enabled = true,
                        clockText = "14:25",
                        floaters = floaters,
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        ThemedToolPanel(
                            title = "Winamp Desktop Workspace",
                            subtitle = "Beveled Menu Bar & 40dp Taskbar",
                            onClose = {},
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "1440dp desktop chrome without Windows 95 Start button.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
        captureRootSnapshot(interactionMode = LayoutInteractionMode.DESKTOP_POINTER)
    }

    @Test
    fun compactPhone360dpRetroBevelTextFields() {
        RuntimeEnvironment.setQualifiers("w360dp-h800dp")
        val win95Pack = LayoutPacks.byKey("win95")
        val win95Palette = Palettes.byKey("win95_classic")
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            WinampDeterministicFixture {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    LinkpointTheme(palette = winampPalette, layout = winampPack) {
                        ThemedToolPanel(
                            title = "Winamp Classic Fields",
                            subtitle = "External Label & Validation",
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ThemedTextField(
                                    value = "https://ice1.somafm.com/groovesalad",
                                    onValueChange = {},
                                    label = { Text("Stream URL") },
                                    supportingText = { Text("Direct Shoutcast or Icecast stream") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                ThemedTextField(
                                    value = TextFieldValue("invalid://"),
                                    onValueChange = {},
                                    label = { Text("Backup Stream") },
                                    errorMessage = "Enter a valid HTTP or HTTPS URL",
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                    LinkpointTheme(palette = win95Palette, layout = win95Pack) {
                        ThemedToolPanel(
                            title = "Win95 Classic Fields",
                            subtitle = "Double Sunken Well & Error",
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                ThemedTextField(
                                    value = "Ahern",
                                    onValueChange = {},
                                    label = { Text("Region Name") },
                                    supportingText = { Text("Destination simulator name") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                ThemedTextField(
                                    value = TextFieldValue(""),
                                    onValueChange = {},
                                    label = { Text("Parcel Name") },
                                    errorMessage = "Parcel name is required",
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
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
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpWinampShellHighContrast() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        withConnectedActiveAudio(app.host) {
            composeRule.setContent {
                WinampDeterministicFixture {
                    WinampShellFixture(
                        app = app,
                        isWide = false,
                        palette = winampPalette,
                        highContrastOverride = true,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ThemedToolPanel(
                                title = "Now Playing",
                                subtitle = "High Contrast Dark // Active EQ",
                                onClose = {},
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "Station: SomaFM Groove Salad",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Bitrate: 128 kbps · High Contrast Enabled",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            captureRootSnapshot()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpWinampShellLightHighContrast() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        withConnectedActiveAudio(app.host) {
            composeRule.setContent {
                WinampDeterministicFixture {
                    WinampShellFixture(
                        app = app,
                        isWide = false,
                        palette = lightPalette,
                        highContrastOverride = true,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ThemedToolPanel(
                                title = "Now Playing",
                                subtitle = "High Contrast Light // Active EQ",
                                onClose = {},
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "Station: SomaFM Groove Salad",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Bitrate: 128 kbps · High Contrast Enabled",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            captureRootSnapshot()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpWinampShellActiveEq() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        withConnectedActiveAudio(app.host) {
            composeRule.setContent {
                WinampDeterministicFixture {
                    WinampShellFixture(
                        app = app,
                        isWide = false,
                        palette = winampPalette,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ThemedToolPanel(
                                title = "Now Playing",
                                subtitle = "Connected 4-Band Live EQ",
                                onClose = {},
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "Station: SomaFM Groove Salad",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Bitrate: 128 kbps · Live Spectrum Active",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            captureRootSnapshot()
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpWideRailWinampShellActiveEq() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        withConnectedActiveAudio(app.host) {
            composeRule.setContent {
                WinampDeterministicFixture {
                    WinampShellFixture(
                        app = app,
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
                                title = "Winamp Deck Chrome",
                                subtitle = "Connected 8-Band Live EQ",
                                onClose = {},
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "Channel A: World Viewport & Spatial Audio",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Channel B: Live Parcel Audio Spectrum Active",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
            captureRootSnapshot()
        }
    }
}
