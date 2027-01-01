package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import androidx.window.layout.FoldingFeature
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.TelemetryVerbosity
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.ThemedHudChip
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.world.FrameRateCap
import app.linkpoint.viewer.world.GraphicsPreset
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.roborazziSystemPropertyOutputDirectory
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.TimeZone

/**
 * Shared specification for dedicated LCARS Roborazzi visual snapshots enforced by
 * [CatalogVisualSnapshotCompletenessTest].
 */
object LcarsVisualSnapshotSpec : VisualSnapshotSuiteSpec {
    override val suiteClassName: String = "LcarsVisualSnapshotTest"

    const val SNAPSHOT_PHONE_TNG_SHELL = "lcars_phone_360dp_tng_shell.png"
    const val SNAPSHOT_PHONE_CLASSIC_SHELL = "lcars_phone_360dp_classic_shell.png"
    const val SNAPSHOT_PHONE_BLUE_SHELL = "lcars_phone_360dp_blue_shell.png"
    const val SNAPSHOT_PHONE_PICARD_SHELL = "lcars_phone_360dp_picard_shell.png"

    const val SNAPSHOT_TABLET_TNG_SHELL = "lcars_tablet_1024dp_tng_shell.png"
    const val SNAPSHOT_TABLET_CLASSIC_SHELL = "lcars_tablet_1024dp_classic_shell.png"
    const val SNAPSHOT_TABLET_BLUE_SHELL = "lcars_tablet_1024dp_blue_shell.png"
    const val SNAPSHOT_TABLET_PICARD_SHELL = "lcars_tablet_1024dp_picard_shell.png"

    const val SNAPSHOT_PHONE_TNG_WORLD_GFX_HUD = "lcars_phone_360dp_tng_world_gfx_hud.png"
    const val SNAPSHOT_TABLET_TNG_WORLD_GFX_HUD = "lcars_tablet_1024dp_tng_world_gfx_hud.png"

    const val SNAPSHOT_TABLET_TNG_DESKTOP_WORKSPACE = "lcars_tablet_1024dp_tng_desktop_workspace.png"
    const val SNAPSHOT_TABLET_TNG_DESKTOP_FLOATER = "lcars_tablet_1024dp_tng_desktop_floater.png"
    const val SNAPSHOT_TABLET_TNG_DESKTOP_FLOATER_FONT_SCALE_150 = "lcars_tablet_1024dp_tng_desktop_floater_font_scale_150.png"
    const val SNAPSHOT_TABLET_TNG_DESKTOP_FLOATER_FONT_SCALE_200 = "lcars_tablet_1024dp_tng_desktop_floater_font_scale_200.png"
    const val SNAPSHOT_TABLET_TNG_DESKTOP_FLOATER_RTL = "lcars_tablet_1024dp_tng_desktop_floater_rtl.png"
    const val SNAPSHOT_PHONE_TNG_LOGIN_HEADER = "lcars_phone_360dp_tng_login_header.png"
    const val SNAPSHOT_PHONE_TNG_SHELL_FONT_SCALE_150 = "lcars_phone_360dp_tng_shell_font_scale_150.png"
    const val SNAPSHOT_PHONE_TNG_SHELL_RTL = "lcars_phone_360dp_tng_shell_rtl.png"
    const val SNAPSHOT_PHONE_TNG_LOGIN_HEADER_RTL = "lcars_phone_360dp_tng_login_header_rtl.png"
    const val SNAPSHOT_PHONE_LANDSCAPE_640DP_TNG_SHELL = "lcars_phone_landscape_640dp_tng_shell.png"
    const val SNAPSHOT_PHONE_TNG_SHELL_FONT_SCALE_200 = "lcars_phone_360dp_tng_shell_font_scale_200.png"
    const val SNAPSHOT_FOLDABLE_BOOK_720DP_TNG_SHELL = "lcars_foldable_book_720dp_tng_shell.png"
    const val SNAPSHOT_FOLDABLE_TABLETOP_720DP_TNG_SHELL = "lcars_foldable_tabletop_720dp_tng_shell.png"
    const val SNAPSHOT_TABLET_TNG_DESKTOP_WORKSPACE_RTL_SCALED = "lcars_tablet_1024dp_tng_desktop_workspace_rtl_scaled.png"
    const val SNAPSHOT_PHONE_TNG_SHELL_HIGH_CONTRAST = "lcars_phone_360dp_tng_shell_high_contrast.png"
    const val SNAPSHOT_TABLET_TNG_SHELL_HIGH_CONTRAST = "lcars_tablet_1024dp_tng_shell_high_contrast.png"
    const val SNAPSHOT_TABLET_TNG_DESKTOP_CAMERA_HUD = "lcars_tablet_1024dp_tng_desktop_camera_hud.png"
    const val SNAPSHOT_TABLET_TNG_DESKTOP_CAMERA_HUD_HIGH_CONTRAST = "lcars_tablet_1024dp_tng_desktop_camera_hud_high_contrast.png"

    val REQUIRED_SNAPSHOTS: List<String> = listOf(
        SNAPSHOT_PHONE_TNG_SHELL,
        SNAPSHOT_PHONE_CLASSIC_SHELL,
        SNAPSHOT_PHONE_BLUE_SHELL,
        SNAPSHOT_PHONE_PICARD_SHELL,
        SNAPSHOT_TABLET_TNG_SHELL,
        SNAPSHOT_TABLET_CLASSIC_SHELL,
        SNAPSHOT_TABLET_BLUE_SHELL,
        SNAPSHOT_TABLET_PICARD_SHELL,
        SNAPSHOT_PHONE_TNG_WORLD_GFX_HUD,
        SNAPSHOT_TABLET_TNG_WORLD_GFX_HUD,
        SNAPSHOT_TABLET_TNG_DESKTOP_WORKSPACE,
        SNAPSHOT_TABLET_TNG_DESKTOP_FLOATER,
        SNAPSHOT_TABLET_TNG_DESKTOP_FLOATER_FONT_SCALE_150,
        SNAPSHOT_TABLET_TNG_DESKTOP_FLOATER_FONT_SCALE_200,
        SNAPSHOT_TABLET_TNG_DESKTOP_FLOATER_RTL,
        SNAPSHOT_PHONE_TNG_LOGIN_HEADER,
        SNAPSHOT_PHONE_TNG_SHELL_FONT_SCALE_150,
        SNAPSHOT_PHONE_TNG_SHELL_RTL,
        SNAPSHOT_PHONE_TNG_LOGIN_HEADER_RTL,
        SNAPSHOT_PHONE_LANDSCAPE_640DP_TNG_SHELL,
        SNAPSHOT_PHONE_TNG_SHELL_FONT_SCALE_200,
        SNAPSHOT_FOLDABLE_BOOK_720DP_TNG_SHELL,
        SNAPSHOT_FOLDABLE_TABLETOP_720DP_TNG_SHELL,
        SNAPSHOT_TABLET_TNG_DESKTOP_WORKSPACE_RTL_SCALED,
        SNAPSHOT_PHONE_TNG_SHELL_HIGH_CONTRAST,
        SNAPSHOT_TABLET_TNG_SHELL_HIGH_CONTRAST,
        SNAPSHOT_TABLET_TNG_DESKTOP_CAMERA_HUD,
        SNAPSHOT_TABLET_TNG_DESKTOP_CAMERA_HUD_HIGH_CONTRAST,
    )

    override val expectedSnapshotFileNames: List<String>
        get() = REQUIRED_SNAPSHOTS

    override val strictDesktopSnapshotFileNames: Set<String> = linkedSetOf(
        SNAPSHOT_TABLET_TNG_DESKTOP_WORKSPACE,
        SNAPSHOT_TABLET_TNG_DESKTOP_WORKSPACE_RTL_SCALED,
        SNAPSHOT_TABLET_TNG_DESKTOP_FLOATER,
        SNAPSHOT_TABLET_TNG_DESKTOP_FLOATER_FONT_SCALE_150,
        SNAPSHOT_TABLET_TNG_DESKTOP_FLOATER_FONT_SCALE_200,
        SNAPSHOT_TABLET_TNG_DESKTOP_FLOATER_RTL,
        SNAPSHOT_TABLET_TNG_DESKTOP_CAMERA_HUD,
        SNAPSHOT_TABLET_TNG_DESKTOP_CAMERA_HUD_HIGH_CONTRAST,
    )

    override fun ownsSnapshotFile(fileName: String): Boolean = fileName.startsWith("lcars_")
}

/**
 * Deterministic Roborazzi visual snapshot tests for the LCARS layout pack ([LayoutPacks.LCARS] /
 * [NavChrome.LCARS_SPLIT_FRAME]) across:
 * - Compact phone (`w360dp-h800dp`) and tablet (`w1024dp-h768dp-land`) shell chrome in all four
 *   native LCARS palettes (`lcars_tng`, `lcars`, `lcars_blue`, `lcars_picard`).
 * - World mode on phone and tablet with [WorldInlineSubViewOverlay] open in GFX mode to guard
 *   unclipped [WorldInlineGfxReadoutTile] `panelShape` borders.
 * - LCARS desktop floater workspace ([DesktopWorkspaceShell]) on wide viewport using `lcars_tng`.
 * - LCARS login header surface ([LoginScreen]) on compact phone using `lcars_tng`.
 * - LCARS compact phone shell at `1.5x` accessibility font scale using `lcars_tng`.
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35, native graphics
 *   (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`), UTC timezone, reduced/disabled decorative motion,
 *   and a 1% perceptual diff threshold (`changeThreshold = 0.01f`).
 *
 * Local commands:
 * - Record / update LCARS golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*LcarsVisualSnapshotTest" --dependency-verification=strict`
 * - Verify against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*LcarsVisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LcarsVisualSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val lcarsPack by lazy { LayoutPacks.LCARS }
    private val lcarsTngPalette by lazy { Palettes.byKey("lcars_tng") }
    private val lcarsClassicPalette by lazy { Palettes.byKey("lcars") }
    private val lcarsBluePalette by lazy { Palettes.byKey("lcars_blue") }
    private val lcarsPicardPalette by lazy { Palettes.byKey("lcars_picard") }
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
        frameCount: Int = 6,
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

    @OptIn(ExperimentalRoborazziApi::class)
    private fun snapshotOutputPath(fileName: String): String = File(
        roborazziSystemPropertyOutputDirectory(),
        fileName,
    ).path

    private fun captureRootSnapshot(
        fileName: String,
        frameCount: Int = 6,
        settleTimeMs: Long = 0L,
        fontScale: Float? = null,
        postureKind: DevicePostureKind = DevicePostureKind.FLAT,
        layoutDirection: LayoutDirection? = null,
        roborazziOptions: RoborazziOptions? = null,
    ) {
        advanceDeterministicFrames(frameCount = frameCount, settleTimeMs = settleTimeMs)
        val configName = VisualSnapshotTestSupport.invariantConfigNameForSnapshot(fileName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            filePath = snapshotOutputPath(fileName),
            fontScale = fontScale,
            postureKind = postureKind,
            layoutDirection = layoutDirection,
            roborazziOptions = roborazziOptions
                ?: LcarsVisualSnapshotSpec.strictDesktopRoborazziOptionsOrNull(fileName),
        )
    }

    @Composable
    private fun LcarsDeterministicFixture(
        palette: PaletteDef,
        fontScale: Float = 1.0f,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        highContrast: Boolean = false,
        content: @Composable () -> Unit,
    ) {
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            LocalLayoutDirection provides layoutDirection,
            LocalDecorativeMotionAllowed provides false,
            LocalReduceMotionPreference provides true,
        ) {
            LinkpointTheme(
                palette = palette,
                layout = lcarsPack,
                highContrastOverride = if (highContrast) true else null,
            ) {
                content()
            }
        }
    }

    @Composable
    private fun LcarsShellFixture(
        host: ViewerHost,
        palette: PaletteDef,
        isWide: Boolean,
        isCompactHeight: Boolean = false,
        viewportWidthDp: Dp? = null,
        selectedDestination: NavDestination = NavDestination.CHAT,
        fontScale: Float = 1.0f,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        highContrast: Boolean = false,
        title: String = "Local Chat",
        subtitle: String = "Sector 001 · 128,128",
        content: @Composable () -> Unit,
    ) {
        LcarsDeterministicFixture(
            palette = palette,
            fontScale = fontScale,
            layoutDirection = layoutDirection,
            highContrast = highContrast,
        ) {
            val state = ShellChromeState(
                title = title,
                subtitle = subtitle,
                balance = "L$1,250",
                isWide = isWide,
                isCompactHeight = isCompactHeight,
                viewportWidthDp = viewportWidthDp,
                snack = remember { SnackbarHostState() },
                host = host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = selectedDestination,
                onSelectDestination = {},
                layout = LocalLinkpointLayout.current,
                look = LocalLinkpointLook.current,
                packGeometry = LpLayoutModel.geometryFor("lcars"),
            )
            LinkpointNavChromeShell(
                navChrome = NavChrome.LCARS_SPLIT_FRAME,
                state = state,
                content = content,
            )
        }
    }

    @Composable
    private fun LcarsShellBody(
        paletteLabel: String,
        subtitle: String,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            ThemedToolPanel(
                title = "LCARS // $paletteLabel",
                subtitle = subtitle,
                onClose = {},
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = "SUBSPACE TELEMETRY NOMINAL · REGION AHERN (128, 128, 25)",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "SIM FPS: 45.0 · DILATION: 1.00 · PING: 42 MS",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    @Composable
    private fun LcarsWorldGfxViewportContent() {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .padding(12.dp),
        ) {
            WorldInlineSubViewOverlay(
                worldSubView = "gfx",
                camMode = CameraMode.ORBIT,
                drawDistanceMeters = 128f,
                qualityPreset = GraphicsPreset.MID,
                frameRateCap = FrameRateCap.AUTO,
                shadowDetail = 1,
                batterySaverEnabled = false,
                onSelectSubView = {},
                onSnapFront = {},
                onSelectOrbit = {},
                onSelectMouselook = {},
                onCycleDrawDistance = {},
                onCycleQuality = {},
                onCycleFrameRateCap = {},
                onCycleShadowDetail = {},
                onToggleBatterySaver = {},
                modifier = Modifier.align(Alignment.BottomCenter),
                telemetryVerbosity = TelemetryVerbosity.ADVANCED,
            )
        }
    }

    private fun seedOnlineHost(): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.networkMonitor.setOnlineStatus(true)
        runBlocking { app.host.errorRecoveryManager.setOnlineStatus(true) }
        return app.host
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpLcarsTngShell() {
        val host = seedOnlineHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsShellFixture(
                host = host,
                palette = lcarsTngPalette,
                isWide = false,
            ) {
                LcarsShellBody(
                    paletteLabel = "LCARS TNG",
                    subtitle = "Compact Phone Split Frame",
                )
            }
        }
        captureRootSnapshot(LcarsVisualSnapshotSpec.SNAPSHOT_PHONE_TNG_SHELL)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpLcarsClassicShell() {
        val host = seedOnlineHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsShellFixture(
                host = host,
                palette = lcarsClassicPalette,
                isWide = false,
            ) {
                LcarsShellBody(
                    paletteLabel = "LCARS CLASSIC",
                    subtitle = "Compact Phone Split Frame",
                )
            }
        }
        captureRootSnapshot(LcarsVisualSnapshotSpec.SNAPSHOT_PHONE_CLASSIC_SHELL)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpLcarsBlueShell() {
        val host = seedOnlineHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsShellFixture(
                host = host,
                palette = lcarsBluePalette,
                isWide = false,
            ) {
                LcarsShellBody(
                    paletteLabel = "LCARS BLUE",
                    subtitle = "Compact Phone Split Frame",
                )
            }
        }
        captureRootSnapshot(LcarsVisualSnapshotSpec.SNAPSHOT_PHONE_BLUE_SHELL)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpLcarsPicardShell() {
        val host = seedOnlineHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsShellFixture(
                host = host,
                palette = lcarsPicardPalette,
                isWide = false,
            ) {
                LcarsShellBody(
                    paletteLabel = "LCARS PICARD",
                    subtitle = "Compact Phone Split Frame",
                )
            }
        }
        captureRootSnapshot(LcarsVisualSnapshotSpec.SNAPSHOT_PHONE_PICARD_SHELL)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpLcarsTngShell() {
        val host = seedOnlineHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsShellFixture(
                host = host,
                palette = lcarsTngPalette,
                isWide = true,
            ) {
                LcarsShellBody(
                    paletteLabel = "LCARS TNG",
                    subtitle = "Tablet Wide Rail Split Frame",
                )
            }
        }
        captureRootSnapshot(LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_TNG_SHELL)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpLcarsClassicShell() {
        val host = seedOnlineHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsShellFixture(
                host = host,
                palette = lcarsClassicPalette,
                isWide = true,
            ) {
                LcarsShellBody(
                    paletteLabel = "LCARS CLASSIC",
                    subtitle = "Tablet Wide Rail Split Frame",
                )
            }
        }
        captureRootSnapshot(LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_CLASSIC_SHELL)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpLcarsBlueShell() {
        val host = seedOnlineHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsShellFixture(
                host = host,
                palette = lcarsBluePalette,
                isWide = true,
            ) {
                LcarsShellBody(
                    paletteLabel = "LCARS BLUE",
                    subtitle = "Tablet Wide Rail Split Frame",
                )
            }
        }
        captureRootSnapshot(LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_BLUE_SHELL)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpLcarsPicardShell() {
        val host = seedOnlineHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsShellFixture(
                host = host,
                palette = lcarsPicardPalette,
                isWide = true,
            ) {
                LcarsShellBody(
                    paletteLabel = "LCARS PICARD",
                    subtitle = "Tablet Wide Rail Split Frame",
                )
            }
        }
        captureRootSnapshot(LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_PICARD_SHELL)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpLcarsTngWorldGfxHud() {
        val host = seedOnlineHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsShellFixture(
                host = host,
                palette = lcarsTngPalette,
                isWide = false,
                selectedDestination = NavDestination.WORLD,
                title = "Ahern",
                subtitle = "Ahern · 128,128",
            ) {
                LcarsWorldGfxViewportContent()
            }
        }
        captureRootSnapshot(LcarsVisualSnapshotSpec.SNAPSHOT_PHONE_TNG_WORLD_GFX_HUD)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpLcarsTngWorldGfxHud() {
        val host = seedOnlineHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsShellFixture(
                host = host,
                palette = lcarsTngPalette,
                isWide = true,
                selectedDestination = NavDestination.WORLD,
                title = "Ahern",
                subtitle = "Ahern · 128,128",
            ) {
                LcarsWorldGfxViewportContent()
            }
        }
        captureRootSnapshot(LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_TNG_WORLD_GFX_HUD)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpLcarsTngDesktopFloaterWorkspace() {
        val host = seedOnlineHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsDeterministicFixture(palette = lcarsTngPalette) {
                val snack = remember { SnackbarHostState() }
                val state = ShellChromeState(
                    title = "Ahern",
                    subtitle = "Resident",
                    balance = "L$ 2,500",
                    isWide = true,
                    isCompactHeight = false,
                    snack = snack,
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("lcars"),
                    telemetry = ShellTelemetrySummary(
                        fps = 60,
                        simStatus = "SIM OK",
                        regionName = "Ahern",
                        regionMaturity = "G",
                        connectionState = ConnectionState.CONNECTED,
                    ),
                    desktopChrome = DesktopChromeState(
                        enabled = true,
                        clockText = "14:25",
                    ),
                )
                DesktopWorkspaceShell(state = state) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ThemedToolPanel(
                                title = "LCARS Desktop Floater // Telemetry",
                                subtitle = "Ahern · Wide Workspace",
                                onClose = {},
                                modifier = Modifier.fillMaxWidth(0.55f),
                            ) {
                                Text(
                                    text = "Menu bar, taskbar, and floating LCARS panel chrome under lcars_tng.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
        captureRootSnapshot(
            fileName = LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_TNG_DESKTOP_WORKSPACE,
            roborazziOptions = VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpLcarsTngLoginHeader() {
        val host = seedOnlineHost()
        host.setLayout(lcarsPack.key)
        host.setPalette(lcarsTngPalette.key)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsDeterministicFixture(palette = lcarsTngPalette) {
                LoginScreen(host = host)
            }
        }
        captureRootSnapshot(LcarsVisualSnapshotSpec.SNAPSHOT_PHONE_TNG_LOGIN_HEADER)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpLcarsTngShellFontScale150() {
        val host = seedOnlineHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsShellFixture(
                host = host,
                palette = lcarsTngPalette,
                isWide = false,
                fontScale = 1.5f,
            ) {
                LcarsShellBody(
                    paletteLabel = "LCARS TNG 1.5X",
                    subtitle = "Accessibility Font Scaling",
                )
            }
        }
        captureRootSnapshot(LcarsVisualSnapshotSpec.SNAPSHOT_PHONE_TNG_SHELL_FONT_SCALE_150)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpLcarsTngShellRtl() {
        val host = seedOnlineHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsShellFixture(
                host = host,
                palette = lcarsTngPalette,
                isWide = false,
                layoutDirection = LayoutDirection.Rtl,
            ) {
                LcarsShellBody(
                    paletteLabel = "LCARS TNG RTL",
                    subtitle = "Mirrored Split Frame",
                )
            }
        }
        captureRootSnapshot(LcarsVisualSnapshotSpec.SNAPSHOT_PHONE_TNG_SHELL_RTL)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpLcarsTngLoginHeaderRtl() {
        val host = seedOnlineHost()
        host.setLayout(lcarsPack.key)
        host.setPalette(lcarsTngPalette.key)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsDeterministicFixture(
                palette = lcarsTngPalette,
                layoutDirection = LayoutDirection.Rtl,
            ) {
                LoginScreen(host = host)
            }
        }
        captureRootSnapshot(LcarsVisualSnapshotSpec.SNAPSHOT_PHONE_TNG_LOGIN_HEADER_RTL)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscape640dpLcarsTngShell() {
        val host = seedOnlineHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsShellFixture(
                host = host,
                palette = lcarsTngPalette,
                isWide = false,
                isCompactHeight = true,
                viewportWidthDp = 640.dp,
            ) {
                LcarsShellBody(
                    paletteLabel = "LCARS TNG",
                    subtitle = "Landscape Phone Merged Rail",
                )
            }
        }
        captureRootSnapshot(LcarsVisualSnapshotSpec.SNAPSHOT_PHONE_LANDSCAPE_640DP_TNG_SHELL)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpLcarsTngShellFontScale200() {
        val host = seedOnlineHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsShellFixture(
                host = host,
                palette = lcarsTngPalette,
                isWide = false,
                fontScale = 2.0f,
            ) {
                LcarsShellBody(
                    paletteLabel = "LCARS TNG 2.0X",
                    subtitle = "High Accessibility Font Scaling",
                )
            }
        }
        captureRootSnapshot(
            fileName = LcarsVisualSnapshotSpec.SNAPSHOT_PHONE_TNG_SHELL_FONT_SCALE_200,
            fontScale = 2.0f,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun foldableBook720dpLcarsTngShell() {
        val host = seedOnlineHost()
        val bookPosture = WindowPostureState(
            kind = DevicePostureKind.BOOK,
            hingeBoundsPx = HingeBoundsPx(left = 348, top = 0, right = 372, bottom = 900),
            isSeparating = true,
            occlusionType = FoldingFeature.OcclusionType.FULL,
            foldState = FoldingFeature.State.HALF_OPENED,
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides bookPosture) {
                LcarsShellFixture(
                    host = host,
                    palette = lcarsTngPalette,
                    isWide = shouldUseWideNavChrome(
                        availWidthDp = 720f,
                        posture = bookPosture,
                    ),
                    viewportWidthDp = 720.dp,
                ) {
                    LcarsShellBody(
                        paletteLabel = "LCARS TNG BOOK",
                        subtitle = "Foldable Book Posture",
                    )
                }
            }
        }
        captureRootSnapshot(
            fileName = LcarsVisualSnapshotSpec.SNAPSHOT_FOLDABLE_BOOK_720DP_TNG_SHELL,
            postureKind = DevicePostureKind.BOOK,
        )
    }

    @Test
    @Config(qualifiers = "w720dp-h900dp-port")
    fun foldableTabletop720dpLcarsTngShell() {
        val host = seedOnlineHost()
        val tabletopPosture = WindowPostureState(
            kind = DevicePostureKind.TABLETOP,
            hingeBoundsPx = HingeBoundsPx(left = 0, top = 438, right = 720, bottom = 462),
            isSeparating = true,
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalWindowPosture provides tabletopPosture) {
                LcarsShellFixture(
                    host = host,
                    palette = lcarsTngPalette,
                    isWide = shouldUseWideNavChrome(
                        availWidthDp = 720f,
                        posture = tabletopPosture,
                    ),
                    viewportWidthDp = 720.dp,
                ) {
                    LcarsShellBody(
                        paletteLabel = "LCARS TNG TABLETOP",
                        subtitle = "Foldable Tabletop Posture",
                    )
                }
            }
        }
        captureRootSnapshot(
            fileName = LcarsVisualSnapshotSpec.SNAPSHOT_FOLDABLE_TABLETOP_720DP_TNG_SHELL,
            postureKind = DevicePostureKind.TABLETOP,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpLcarsTngDesktopFloaterWorkspaceRtlScaled() {
        val host = seedOnlineHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsDeterministicFixture(
                palette = lcarsTngPalette,
                fontScale = 1.5f,
                layoutDirection = LayoutDirection.Rtl,
            ) {
                val snack = remember { SnackbarHostState() }
                val state = ShellChromeState(
                    title = "Ahern",
                    subtitle = "Resident",
                    balance = "L$ 2,500",
                    isWide = true,
                    isCompactHeight = false,
                    snack = snack,
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("lcars"),
                    telemetry = ShellTelemetrySummary(
                        fps = 60,
                        simStatus = "SIM OK",
                        regionName = "Ahern",
                        regionMaturity = "G",
                        connectionState = ConnectionState.CONNECTED,
                    ),
                    desktopChrome = DesktopChromeState(
                        enabled = true,
                        clockText = "14:25",
                    ),
                )
                DesktopWorkspaceShell(state = state) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            ThemedToolPanel(
                                title = "LCARS Desktop Floater // RTL 1.5x",
                                subtitle = "Ahern · Mirrored Scaled Workspace",
                                onClose = {},
                                modifier = Modifier.fillMaxWidth(0.55f),
                            ) {
                                Text(
                                    text = "RTL mirrored menu bar, taskbar, and floating LCARS panel chrome at 1.5x font scale.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                    }
                }
            }
        }
        captureRootSnapshot(
            fileName = LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_TNG_DESKTOP_WORKSPACE_RTL_SCALED,
            fontScale = 1.5f,
            layoutDirection = LayoutDirection.Rtl,
            roborazziOptions = VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS,
        )
    }

    @Composable
    private fun LcarsDesktopFloaterSnapshotFixture(
        fontScale: Float = 1.0f,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    ) {
        LcarsDeterministicFixture(
            palette = lcarsTngPalette,
            fontScale = fontScale,
            layoutDirection = layoutDirection,
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    val viewport = LpViewport(1024, 768)
                    FloaterWindowFrame(
                        panelId = "lcars_active",
                        title = "Local Chat // Bridge",
                        rect = LpRect(xDp = 24, yDp = 24, widthDp = 346, heightDp = 300),
                        viewport = viewport,
                        stackIndex = 3,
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
                            text = "Active 346dp LCARS floater verifying bounded elbow badge and readable title.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                    FloaterWindowFrame(
                        panelId = "lcars_extra",
                        title = "Inventory // Cargo",
                        rect = LpRect(xDp = 400, yDp = 24, widthDp = 346, heightDp = 300),
                        viewport = viewport,
                        stackIndex = 2,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                        titleBarExtraAction = {
                            ThemedHudChip(
                                label = "New Window",
                                onClick = {},
                            )
                        },
                    ) {
                        Text(
                            text = "346dp LCARS floater with titleBarExtraAction collapsing inline caption controls cleanly.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                    FloaterWindowFrame(
                        panelId = "lcars_inactive",
                        title = "Nearby Radar // Sector 001",
                        rect = LpRect(xDp = 24, yDp = 360, widthDp = 360, heightDp = 280),
                        viewport = viewport,
                        stackIndex = 1,
                        isFocused = false,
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
                            text = "Inactive LCARS floater showing bounded SYS elbow badge and aligned titlebar.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpLcarsTngDesktopFloater() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsDesktopFloaterSnapshotFixture(fontScale = 1.0f, layoutDirection = LayoutDirection.Ltr)
        }
        captureRootSnapshot(
            fileName = LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_TNG_DESKTOP_FLOATER,
            roborazziOptions = VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpLcarsTngDesktopFloaterFontScale150() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsDesktopFloaterSnapshotFixture(fontScale = 1.5f, layoutDirection = LayoutDirection.Ltr)
        }
        captureRootSnapshot(
            fileName = LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_TNG_DESKTOP_FLOATER_FONT_SCALE_150,
            roborazziOptions = VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpLcarsTngDesktopFloaterFontScale200() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsDesktopFloaterSnapshotFixture(fontScale = 2.0f, layoutDirection = LayoutDirection.Ltr)
        }
        captureRootSnapshot(
            fileName = LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_TNG_DESKTOP_FLOATER_FONT_SCALE_200,
            roborazziOptions = VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpLcarsTngDesktopFloaterRtl() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsDesktopFloaterSnapshotFixture(fontScale = 1.0f, layoutDirection = LayoutDirection.Rtl)
        }
        captureRootSnapshot(
            fileName = LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_TNG_DESKTOP_FLOATER_RTL,
            roborazziOptions = VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpLcarsTngShellHighContrast() {
        val host = seedOnlineHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsShellFixture(
                host = host,
                palette = lcarsTngPalette,
                isWide = false,
                highContrast = true,
            ) {
                LcarsShellBody(
                    paletteLabel = "LCARS TNG HIGH CONTRAST",
                    subtitle = "Compact Phone High-Contrast Split Frame",
                )
            }
        }
        captureRootSnapshot(LcarsVisualSnapshotSpec.SNAPSHOT_PHONE_TNG_SHELL_HIGH_CONTRAST)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpLcarsTngShellHighContrast() {
        val host = seedOnlineHost()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsShellFixture(
                host = host,
                palette = lcarsTngPalette,
                isWide = true,
                highContrast = true,
            ) {
                LcarsShellBody(
                    paletteLabel = "LCARS TNG HIGH CONTRAST",
                    subtitle = "Tablet High-Contrast Split Frame",
                )
            }
        }
        captureRootSnapshot(LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_TNG_SHELL_HIGH_CONTRAST)
    }

    @Composable
    private fun LcarsDesktopCameraHudSnapshotFixture(
        highContrast: Boolean = false,
    ) {
        LcarsDeterministicFixture(
            palette = lcarsTngPalette,
            highContrast = highContrast,
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = MaterialTheme.colorScheme.background,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    DesktopCameraHud(
                        camMode = CameraMode.ORBIT,
                        onAction = {},
                        onClose = {},
                    )
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpLcarsTngDesktopCameraHud() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsDesktopCameraHudSnapshotFixture(highContrast = false)
        }
        captureRootSnapshot(
            fileName = LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_TNG_DESKTOP_CAMERA_HUD,
            roborazziOptions = VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpLcarsTngDesktopCameraHudHighContrast() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LcarsDesktopCameraHudSnapshotFixture(highContrast = true)
        }
        captureRootSnapshot(
            fileName = LcarsVisualSnapshotSpec.SNAPSHOT_TABLET_TNG_DESKTOP_CAMERA_HUD_HIGH_CONTRAST,
            roborazziOptions = VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS,
        )
    }
}
