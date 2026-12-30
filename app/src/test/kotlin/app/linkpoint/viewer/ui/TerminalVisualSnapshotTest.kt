package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.PresenceConfig
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.SkinCheckboxIndicator
import app.linkpoint.viewer.ui.components.SkinRadioIndicator
import app.linkpoint.viewer.ui.components.SkinSlider
import app.linkpoint.viewer.ui.components.SkinSwitchIndicator
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedToolPanel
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

object TerminalVisualSnapshotSpec : DefaultRoborazziVisualSnapshotSpec(
    suiteClassName = "TerminalVisualSnapshotTest",
    testMethodNames = listOf(
        "compactLandscape640dpTerminalShellRail",
        "compactLandscape640dpTerminalShellRailHighContrast",
        "compactPhone360dpTerminalListRows",
        "compactPhone360dpTerminalListRowsHighContrast",
        "compactPhone360dpTerminalShellDark",
        "compactPhone360dpTerminalShellDarkHighContrast",
        "compactPhone360dpTerminalShellFontScale150",
        "compactPhone360dpTerminalShellLight",
        "compactPhone360dpTerminalSkinNativeControls",
        "compactPhone360dpTerminalSkinNativeControlsHighContrast",
        "compactPhone360dpTerminalThemedBottomSheet",
        "compactPhone360dpTerminalThemedBottomSheetHighContrast",
        "compactPhone360dpTerminalThemedDialog",
        "compactPhone360dpTerminalThemedDialogHighContrast",
        "tablet1024dpTerminalWideRailShell",
    ),
)

/**
 * Deterministic Roborazzi visual snapshot tests for the Terminal layout pack
 * ([LayoutPacks.TERMINAL] / [NavChrome.BOTTOM_TERMINAL]) across compact portrait phone
 * (`w360dp-h800dp`) in dark and light palettes, `1.5f` accessibility font scaling,
 * compact landscape rail (`w640dp-h360dp-land`), wide-rail tablet (`w1024dp-h768dp-land`),
 * Terminal [ThemedDialog], Terminal [ThemedBottomSheet], and Terminal [SkinCheckboxIndicator] /
 * [SkinRadioIndicator] / [SkinSlider] native controls.
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35, pinned
 *   `1.0f` font scale (except the `1.5f` accessibility scaling test), UTC timezone,
 *   disabled decorative motion, and native graphics (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`).
 * - Uses a 1% perceptual diff threshold (`changeThreshold = 0.01f`) to absorb minor sub-pixel
 *   font antialiasing differences across host JVMs while catching 1dp wireframe border, rail,
 *   overlay, and native control regressions.
 *
 * Local commands:
 * - Record / update Terminal golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*TerminalVisualSnapshotTest" --dependency-verification=strict`
 * - Verify Terminal snapshots against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*TerminalVisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalVisualSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val testName = TestName()

    private val terminalPack by lazy { LayoutPacks.TERMINAL }
    private val darkPalette by lazy { Palettes.ALL.first { !it.light } }
    private val lightPalette by lazy { Palettes.ALL.first { it.light } }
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
        val configName = TerminalVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
        )
    }

    private fun captureDialogOrRootSnapshot(
        frameCount: Int = 6,
        settleTimeMs: Long = 500L,
    ) {
        advanceDeterministicFrames(frameCount = frameCount, settleTimeMs = settleTimeMs)
        val configName = TerminalVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            useDialogRootIfPresent = true,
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

    @Composable
    private fun TerminalDeterministicFixture(
        palette: PaletteDef = darkPalette,
        fontScale: Float = 1.0f,
        highContrast: Boolean = false,
        content: @Composable () -> Unit,
    ) {
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            LocalDecorativeMotionAllowed provides false,
            LocalReduceMotionPreference provides true,
        ) {
            LinkpointTheme(
                palette = palette,
                layout = terminalPack,
                highContrastOverride = highContrast,
            ) {
                content()
            }
        }
    }

    @Composable
    private fun TerminalShellFixture(
        host: ViewerHost,
        isWide: Boolean,
        isCompactHeight: Boolean = false,
        palette: PaletteDef = darkPalette,
        fontScale: Float = 1.0f,
        highContrast: Boolean = false,
        selectedDestination: NavDestination = NavDestination.CHAT,
        title: String = "Local Chat",
        subtitle: String = "Ahern (128, 128)",
        content: @Composable () -> Unit,
    ) {
        TerminalDeterministicFixture(
            palette = palette,
            fontScale = fontScale,
            highContrast = highContrast,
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
                packGeometry = LpLayoutModel.geometryFor(terminalPack.key),
            )
            LinkpointNavChromeShell(
                navChrome = NavChrome.BOTTOM_TERMINAL,
                state = state,
                content = content,
            )
        }
    }

    @Composable
    private fun TerminalViewportSampleContent() {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ThemedToolPanel(
                title = "Region Telemetry",
                subtitle = "TTY0 // LINK ACTIVE",
                onClose = {},
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "> SIM FPS: 45.0 | PING: 42ms | AGENTS: 12",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "> POS: (128, 128, 25) | SCRIPTS: 84",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpTerminalShellDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TerminalShellFixture(
                host = host,
                isWide = false,
                palette = darkPalette,
            ) {
                TerminalViewportSampleContent()
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpTerminalShellLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TerminalShellFixture(
                host = host,
                isWide = false,
                palette = lightPalette,
            ) {
                TerminalViewportSampleContent()
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpTerminalShellFontScale150() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TerminalShellFixture(
                host = host,
                isWide = false,
                palette = darkPalette,
                fontScale = 1.5f,
            ) {
                TerminalViewportSampleContent()
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscape640dpTerminalShellRail() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TerminalShellFixture(
                host = host,
                isWide = false,
                isCompactHeight = true,
                palette = darkPalette,
            ) {
                TerminalViewportSampleContent()
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpTerminalWideRailShell() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TerminalShellFixture(
                host = host,
                isWide = true,
                palette = darkPalette,
            ) {
                TerminalViewportSampleContent()
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpTerminalThemedDialog() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TerminalDeterministicFixture(palette = darkPalette) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ThemedDialog(
                        title = "Teleport Confirmation",
                        subtitle = "Ahern (128, 128, 25)",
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
                                Text("Execute")
                            }
                        },
                    ) {
                        Text(
                            text = "> Confirm region jump to Ahern landing point.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
        captureDialogOrRootSnapshot(settleTimeMs = 500L)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpTerminalThemedBottomSheet() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TerminalDeterministicFixture(palette = darkPalette) {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        title = "Terminal Session",
                        subtitle = "Circuit Diagnostics",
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
                                text = "> UDP CIRCUIT: 42ms RTT | LOSS 0.0%",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = "> CAPS QUEUE: CONNECTED",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        captureDialogOrRootSnapshot(settleTimeMs = 1000L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpTerminalSkinNativeControls() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TerminalDeterministicFixture(palette = darkPalette) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        text = "[ TERMINAL CONTROLS ]",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SkinCheckboxIndicator(checked = true, enabled = true)
                        SkinCheckboxIndicator(checked = false, enabled = true)
                        SkinCheckboxIndicator(checked = true, enabled = false)
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SkinRadioIndicator(selected = true, enabled = true)
                        SkinRadioIndicator(selected = false, enabled = true)
                        SkinRadioIndicator(selected = true, enabled = false)
                    }
                    SkinSlider(
                        value = 0.65f,
                        onValueChange = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SkinSlider(
                        value = 0.35f,
                        onValueChange = {},
                        enabled = false,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpTerminalShellDarkHighContrast() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TerminalShellFixture(
                host = host,
                isWide = false,
                palette = darkPalette,
                highContrast = true,
            ) {
                TerminalViewportSampleContent()
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscape640dpTerminalShellRailHighContrast() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicShellSession(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TerminalShellFixture(
                host = host,
                isWide = false,
                isCompactHeight = true,
                palette = darkPalette,
                highContrast = true,
            ) {
                TerminalViewportSampleContent()
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpTerminalThemedDialogHighContrast() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TerminalDeterministicFixture(
                palette = darkPalette,
                highContrast = true,
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ThemedDialog(
                        title = "Teleport Confirmation",
                        subtitle = "Ahern (128, 128, 25)",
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
                                Text("Execute")
                            }
                        },
                    ) {
                        Text(
                            text = "> Confirm region jump to Ahern landing point.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
        captureDialogOrRootSnapshot(settleTimeMs = 500L)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpTerminalThemedBottomSheetHighContrast() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TerminalDeterministicFixture(
                palette = darkPalette,
                highContrast = true,
            ) {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        title = "Terminal Session",
                        subtitle = "Circuit Diagnostics",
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
                                text = "> UDP CIRCUIT: 42ms RTT | LOSS 0.0%",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Text(
                                text = "> CAPS QUEUE: CONNECTED",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        captureDialogOrRootSnapshot(settleTimeMs = 1000L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpTerminalSkinNativeControlsHighContrast() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TerminalDeterministicFixture(
                palette = darkPalette,
                highContrast = true,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        text = "[ TERMINAL CONTROLS // HIGH CONTRAST ]",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SkinSwitchIndicator(checked = true, enabled = true)
                        SkinSwitchIndicator(checked = false, enabled = true)
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SkinCheckboxIndicator(checked = true, enabled = true)
                        SkinCheckboxIndicator(checked = false, enabled = true)
                        SkinCheckboxIndicator(checked = true, enabled = false)
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SkinRadioIndicator(selected = true, enabled = true)
                        SkinRadioIndicator(selected = false, enabled = true)
                        SkinRadioIndicator(selected = true, enabled = false)
                    }
                    SkinSlider(
                        value = 0.65f,
                        onValueChange = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SkinSlider(
                        value = 0.35f,
                        onValueChange = {},
                        enabled = false,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
        captureRootSnapshot()
    }

    @Composable
    private fun TerminalListRowsSampleContent(highContrast: Boolean) {
        val headerLabel = if (highContrast) {
            "[ TERMINAL LIST ROWS // HIGH CONTRAST ]"
        } else {
            "[ TERMINAL LIST ROWS ]"
        }
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = headerLabel,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            ThemedCard(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(0.dp),
            ) {
                SafeListItem(
                    headlineContent = { Text("Alice Linden") },
                    supportingContent = { Text("Online · Ahern (128, 128)") },
                    trailingContent = {
                        Text(
                            text = "12m",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    },
                )
            }
            ThemedCard(
                onClick = {},
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(0.dp),
            ) {
                SafeListItem(
                    headlineContent = { Text("Builders Group") },
                    supportingContent = { Text("3 unread · Ready for sandbox test") },
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
                )
            }
            Column(modifier = Modifier.fillMaxWidth()) {
                SafeListItem(
                    headlineContent = { Text("Clothing") },
                    supportingContent = { Text("14 items") },
                    onClick = {},
                    playInteractionSound = false,
                )
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                SafeListItem(
                    headlineContent = { Text("HUD Attachment") },
                    supportingContent = { Text("Worn · Inventory") },
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f),
                )
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                SafeListItem(
                    headlineContent = { Text("Read-only Library Item") },
                    supportingContent = { Text("Disabled row state") },
                    enabled = false,
                )
                ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpTerminalListRows() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TerminalDeterministicFixture(
                palette = darkPalette,
                highContrast = false,
            ) {
                TerminalListRowsSampleContent(highContrast = false)
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpTerminalListRowsHighContrast() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TerminalDeterministicFixture(
                palette = darkPalette,
                highContrast = true,
            ) {
                TerminalListRowsSampleContent(highContrast = true)
            }
        }
        captureRootSnapshot()
    }

    private companion object {
        const val FIXED_TIMESTAMP_MS = 1_700_000_000_000L
    }
}
