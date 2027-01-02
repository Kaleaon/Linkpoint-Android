package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AdaptiveSheetPresentation
import app.linkpoint.viewer.ui.components.ConfirmDestructiveDialog
import app.linkpoint.viewer.ui.components.LocalAdaptiveSheetSpec
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.roborazziSystemPropertyOutputDirectory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.TimeZone
import java.util.UUID

/**
 * Shared specification for curated overlay, modal, drawer, and desktop chrome Roborazzi snapshots
 * enforced by [CatalogVisualSnapshotCompletenessTest].
 */
object OverlayAndDesktopVisualSnapshotSpec : VisualSnapshotSuiteSpec {
    override val suiteClassName: String = "OverlayAndDesktopVisualSnapshotTest"

    const val SNAPSHOT_DESKTOP_DARK = "overlay_desktop_workspace_dark.png"
    const val SNAPSHOT_DESKTOP_LIGHT = "overlay_desktop_workspace_light.png"

    const val SNAPSHOT_SHEET_BOTTOM = "overlay_themed_sheet_bottom_sheet.png"
    const val SNAPSHOT_SHEET_TRAILING_SIDE = "overlay_themed_sheet_trailing_side_sheet.png"
    const val SNAPSHOT_SHEET_CENTERED_MODAL = "overlay_themed_sheet_centered_modal.png"
    const val SNAPSHOT_SHEET_CREATIVE_STUDIO_TWO_COLUMN = "overlay_themed_sheet_creative_studio_two_column.png"

    const val SNAPSHOT_THEMED_DIALOG_DARK = "overlay_themed_dialog_dark.png"
    const val SNAPSHOT_THEMED_DIALOG_LIGHT = "overlay_themed_dialog_light.png"
    const val SNAPSHOT_CONFIRM_DESTRUCTIVE_DIALOG = "overlay_confirm_destructive_dialog.png"
    const val SNAPSHOT_LSL_SCRIPT_EDITOR_DIALOG = "overlay_lsl_script_editor_dialog.png"
    const val SNAPSHOT_EEP_EDITOR_DIALOG = "overlay_eep_editor_dialog.png"

    const val SNAPSHOT_PHOTOTOOLS_DRAWER = "overlay_phototools_drawer.png"
    const val SNAPSHOT_POSER_DRAWER = "overlay_poser_drawer.png"
    const val SNAPSHOT_QUICK_PREFS_DRAWER = "overlay_quick_prefs_drawer.png"

    const val SNAPSHOT_WORLD_OVERLAY_SHEET_HOST_DOCKED = "overlay_world_overlay_sheet_host_docked.png"
    const val SNAPSHOT_WORLD_OVERLAY_SHEET_HOST_TRAILING = "overlay_world_overlay_sheet_host_trailing.png"

    const val SNAPSHOT_DESKTOP_MAC_AQUA_LIGHT = "overlay_desktop_workspace_mac_aqua_light.png"
    const val SNAPSHOT_THEMED_DIALOG_MAC_AQUA_LIGHT = "overlay_themed_dialog_mac_aqua_light.png"
    const val SNAPSHOT_SHEET_BOTTOM_MAC_AQUA_LIGHT = "overlay_themed_sheet_bottom_sheet_mac_aqua_light.png"
    const val SNAPSHOT_DESKTOP_MAC_AQUA_DARK = "overlay_desktop_workspace_mac_aqua_dark.png"
    const val SNAPSHOT_THEMED_DIALOG_MAC_AQUA_DARK = "overlay_themed_dialog_mac_aqua_dark.png"
    const val SNAPSHOT_SHEET_BOTTOM_MAC_AQUA_DARK = "overlay_themed_sheet_bottom_sheet_mac_aqua_dark.png"

    const val SNAPSHOT_DESKTOP_STARGATE = "overlay_desktop_workspace_stargate.png"
    const val SNAPSHOT_THEMED_DIALOG_STARGATE = "overlay_themed_dialog_stargate.png"
    const val SNAPSHOT_THEMED_DIALOG_STARGATE_RTL = "overlay_themed_dialog_stargate_rtl.png"
    const val SNAPSHOT_SHEET_BOTTOM_STARGATE = "overlay_themed_sheet_bottom_sheet_stargate.png"

    const val SNAPSHOT_THEMED_DIALOG_LCARS = "overlay_themed_dialog_lcars.png"
    const val SNAPSHOT_THEMED_DIALOG_LCARS_RTL = "overlay_themed_dialog_lcars_rtl.png"
    const val SNAPSHOT_SHEET_BOTTOM_LCARS = "overlay_themed_sheet_bottom_sheet_lcars.png"

    const val SNAPSHOT_THEMED_DIALOG_PRESS = "overlay_themed_dialog_press.png"
    const val SNAPSHOT_SHEET_BOTTOM_PRESS = "overlay_themed_sheet_bottom_sheet_press.png"

    val REQUIRED_SNAPSHOTS: List<String> = listOf(
        SNAPSHOT_DESKTOP_DARK,
        SNAPSHOT_DESKTOP_LIGHT,
        SNAPSHOT_SHEET_BOTTOM,
        SNAPSHOT_SHEET_TRAILING_SIDE,
        SNAPSHOT_SHEET_CENTERED_MODAL,
        SNAPSHOT_SHEET_CREATIVE_STUDIO_TWO_COLUMN,
        SNAPSHOT_THEMED_DIALOG_DARK,
        SNAPSHOT_THEMED_DIALOG_LIGHT,
        SNAPSHOT_CONFIRM_DESTRUCTIVE_DIALOG,
        SNAPSHOT_LSL_SCRIPT_EDITOR_DIALOG,
        SNAPSHOT_EEP_EDITOR_DIALOG,
        SNAPSHOT_PHOTOTOOLS_DRAWER,
        SNAPSHOT_POSER_DRAWER,
        SNAPSHOT_QUICK_PREFS_DRAWER,
        SNAPSHOT_WORLD_OVERLAY_SHEET_HOST_DOCKED,
        SNAPSHOT_WORLD_OVERLAY_SHEET_HOST_TRAILING,
        SNAPSHOT_DESKTOP_MAC_AQUA_LIGHT,
        SNAPSHOT_THEMED_DIALOG_MAC_AQUA_LIGHT,
        SNAPSHOT_SHEET_BOTTOM_MAC_AQUA_LIGHT,
        SNAPSHOT_DESKTOP_MAC_AQUA_DARK,
        SNAPSHOT_THEMED_DIALOG_MAC_AQUA_DARK,
        SNAPSHOT_SHEET_BOTTOM_MAC_AQUA_DARK,
        SNAPSHOT_DESKTOP_STARGATE,
        SNAPSHOT_THEMED_DIALOG_STARGATE,
        SNAPSHOT_THEMED_DIALOG_STARGATE_RTL,
        SNAPSHOT_SHEET_BOTTOM_STARGATE,
        SNAPSHOT_THEMED_DIALOG_LCARS,
        SNAPSHOT_THEMED_DIALOG_LCARS_RTL,
        SNAPSHOT_SHEET_BOTTOM_LCARS,
        SNAPSHOT_THEMED_DIALOG_PRESS,
        SNAPSHOT_SHEET_BOTTOM_PRESS,
    )

    const val CONFIG_DESKTOP_INTERMEDIATE_840DP = "overlay_desktop_workspace_840dp"

    fun invariantConfigName(snapshotFileName: String): String = snapshotFileName.removeSuffix(".png")

    val INVARIANT_CONFIG_NAMES: Set<String> = REQUIRED_SNAPSHOTS
        .mapTo(linkedSetOf()) { invariantConfigName(it) } +
        CONFIG_DESKTOP_INTERMEDIATE_840DP

    override val expectedSnapshotFileNames: List<String>
        get() = REQUIRED_SNAPSHOTS

    override val invariantConfigNames: Set<String>
        get() = INVARIANT_CONFIG_NAMES

    override val strictDesktopSnapshotFileNames: Set<String> = linkedSetOf(
        SNAPSHOT_DESKTOP_DARK,
        SNAPSHOT_DESKTOP_LIGHT,
        SNAPSHOT_DESKTOP_MAC_AQUA_LIGHT,
        SNAPSHOT_DESKTOP_MAC_AQUA_DARK,
        SNAPSHOT_DESKTOP_STARGATE,
    )

    override fun ownsSnapshotFile(fileName: String): Boolean = fileName.startsWith("overlay_") &&
        !fileName.startsWith(CatalogOverlayVisualSnapshotSpec.SNAPSHOT_PREFIX)
}

/**
 * Curated Roborazzi visual snapshot suite covering:
 * - [DesktopWorkspaceShell] (`DesktopChrome`) in dark and light palettes
 * - [ThemedBottomSheet] adaptive branches (`BOTTOM_SHEET`, `TRAILING_SIDE_SHEET`,
 *   `CENTERED_MODAL`, and two-column `CREATIVE_STUDIO`)
 * - Core dialogs ([ThemedDialog] dark/light, [ConfirmDestructiveDialog], [LslScriptEditorDialog],
 *   [EepEditorDialog])
 * - Core drawers ([PhototoolsDrawer], [PoserDrawer], [QuickPrefsDrawer])
 * - [WorldDockedViewportHostFrame] (`WorldOverlaySheetHost`) in docked and trailing-drawer modes
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35, native graphics
 *   (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`), UTC timezone, reduced motion, and a 1% perceptual
 *   diff threshold (`changeThreshold = 0.01f`).
 *
 * Local commands:
 * - Record / update golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*OverlayAndDesktopVisualSnapshotTest" --dependency-verification=strict`
 * - Verify against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*OverlayAndDesktopVisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OverlayAndDesktopVisualSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var previousTimeZone: TimeZone

    private val darkPalette: PaletteDef by lazy { Palettes.ALL.first() }
    private val lightPalette: PaletteDef by lazy { CatalogVisualSnapshotSpec.LIGHT_CATALOG_PALETTE }
    private val aquaPinstripePalette: PaletteDef by lazy { Palettes.byKey("aqua_pinstripe") }
    private val stargateAtlantisPalette: PaletteDef by lazy { Palettes.byKey("stargate_atlantis") }
    private val lcarsTngPalette: PaletteDef by lazy { Palettes.byKey("lcars_tng") }
    private val pressPaperPalette: PaletteDef by lazy { Palettes.byKey("paper") }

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

    private fun assertSurfaceInvariants(
        surfaceId: String,
        surfaceDisplayName: String,
        configName: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        useDialogRootIfPresent: Boolean = false,
    ) {
        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = surfaceId,
            surfaceDisplayName = surfaceDisplayName,
            configName = configName,
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            useDialogRootIfPresent = useDialogRootIfPresent,
        )
        val evaluation = LayoutInvariantBaseline.evaluate(
            configName = configName,
            observedViolations = violations,
        )
        VisualSnapshotTestSupport.enforceLayoutInvariantEvaluation(
            evaluation = evaluation,
        )
    }

    private fun captureRoot(
        fileName: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        settleTimeMs: Long = 0L,
        roborazziOptions: RoborazziOptions? = null,
    ) {
        advanceDeterministicFrames(settleTimeMs = settleTimeMs)
        val configName = OverlayAndDesktopVisualSnapshotSpec.invariantConfigName(fileName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            filePath = snapshotOutputPath(fileName),
            useDialogRootIfPresent = false,
            roborazziOptions = roborazziOptions
                ?: OverlayAndDesktopVisualSnapshotSpec.strictDesktopRoborazziOptionsOrNull(fileName),
        )
    }

    private fun captureDialogOrRoot(
        fileName: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        settleTimeMs: Long = 300L,
        layoutDirection: LayoutDirection? = null,
    ) {
        advanceDeterministicFrames(settleTimeMs = settleTimeMs)
        val configName = OverlayAndDesktopVisualSnapshotSpec.invariantConfigName(fileName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            filePath = snapshotOutputPath(fileName),
            useDialogRootIfPresent = true,
            layoutDirection = layoutDirection,
        )
    }

    @Composable
    private fun DesktopChromeSnapshotHost(
        palette: PaletteDef,
        app: TestLinkpointApp,
        layout: LayoutPack = LayoutPacks.DEFAULT,
        showCameraHud: Boolean = false,
    ) {
        CompositionLocalProvider(LocalReduceMotionPreference provides true) {
            LinkpointTheme(palette = palette, layout = layout) {
                val snack = remember { SnackbarHostState() }
                val state = ShellChromeState(
                    title = "Ahern",
                    subtitle = "Resident",
                    balance = "L$ 2,500",
                    isWide = true,
                    isCompactHeight = false,
                    snack = snack,
                    host = app.host,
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
                        clockText = "14:25",
                        camHudActive = showCameraHud,
                    ),
                )
                DesktopWorkspaceShell(state = state) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(24.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "Ahern · Desktop Workspace",
                                    style = MaterialTheme.typography.headlineSmall,
                                )
                                Text(
                                    text = "32dp menu bar + 40dp taskbar with scaled typography tokens.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (showCameraHud) {
                                DesktopCameraHud(
                                    camMode = CameraMode.ORBIT,
                                    onAction = {},
                                    onClose = {},
                                    modifier = Modifier
                                        .align(Alignment.BottomEnd)
                                        .padding(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun AdaptiveSheetSnapshotHost(
        title: String,
        subtitle: String,
        archetype: AdaptiveSheetArchetype,
        palette: PaletteDef = darkPalette,
        layout: LayoutPack = LayoutPacks.DEFAULT,
        onSpecObserved: (AdaptiveSheetPresentation, Boolean) -> Unit,
    ) {
        CompositionLocalProvider(LocalReduceMotionPreference provides true) {
            LinkpointTheme(palette = palette, layout = layout) {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        title = title,
                        subtitle = subtitle,
                        sheetState = sheetState,
                        playTransitionSound = false,
                        archetype = archetype,
                    ) {
                        val spec = LocalAdaptiveSheetSpec.current
                        onSpecObserved(spec.presentation, spec.twoColumn)
                        if (spec.twoColumn) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = "Controls & Presets",
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                    Text(
                                        text = "Presentation: ${spec.presentation.name}",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    Text(
                                        text = "Two-column Creative Studio layout active.",
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                                Surface(
                                    modifier = Modifier.weight(1f),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = "Live Preview Pane",
                                            style = MaterialTheme.typography.titleSmall,
                                        )
                                        Text(
                                            text = "Palette tokens, card geometry, and typography preview.",
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                }
                            }
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "Presentation: ${spec.presentation.name}",
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    text = "Adaptive sheet body verified across phone, tablet, and desktop breakpoints.",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopWorkspaceShellDarkSnapshot() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            DesktopChromeSnapshotHost(palette = darkPalette, app = app)
        }
        captureRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_DESKTOP_DARK,
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            roborazziOptions = VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopWorkspaceShellLightSnapshot() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            DesktopChromeSnapshotHost(palette = lightPalette, app = app)
        }
        captureRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_DESKTOP_LIGHT,
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            roborazziOptions = VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS,
        )
    }

    @Test
    @Config(qualifiers = "w840dp-h768dp-land")
    fun desktopWorkspaceShellIntermediate840dpInvariants() {
        RuntimeEnvironment.setQualifiers("w840dp-h600dp-land")
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            DesktopChromeSnapshotHost(palette = darkPalette, app = app)
        }
        advanceDeterministicFrames()
        assertSurfaceInvariants(
            surfaceId = OverlayAndDesktopVisualSnapshotSpec.CONFIG_DESKTOP_INTERMEDIATE_840DP,
            surfaceDisplayName = "DesktopWorkspaceShell (840x600dp)",
            configName = OverlayAndDesktopVisualSnapshotSpec.CONFIG_DESKTOP_INTERMEDIATE_840DP,
            viewportWidthDp = 840f,
            viewportHeightDp = 600f,
            useDialogRootIfPresent = false,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun themedBottomSheetPhoneBottomSheetSnapshot() {
        var observedPresentation: AdaptiveSheetPresentation? = null
        var observedTwoColumn = false
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            AdaptiveSheetSnapshotHost(
                title = "World HUD Drawer",
                subtitle = "Phone Bottom Sheet",
                archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                onSpecObserved = { presentation, twoColumn ->
                    observedPresentation = presentation
                    observedTwoColumn = twoColumn
                },
            )
        }
        captureDialogOrRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_SHEET_BOTTOM,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            settleTimeMs = 1000L,
        )
        assertEquals(AdaptiveSheetPresentation.BOTTOM_SHEET, observedPresentation)
        assertTrue(!observedTwoColumn)
    }

    @Test
    @Config(qualifiers = "w768dp-h1024dp-port")
    fun themedBottomSheetTabletTrailingSideSheetSnapshot() {
        var observedPresentation: AdaptiveSheetPresentation? = null
        var observedTwoColumn = false
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            AdaptiveSheetSnapshotHost(
                title = "Notecard Reader",
                subtitle = "Tablet Trailing Side Sheet",
                archetype = AdaptiveSheetArchetype.CONTENT_READER,
                onSpecObserved = { presentation, twoColumn ->
                    observedPresentation = presentation
                    observedTwoColumn = twoColumn
                },
            )
        }
        captureDialogOrRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_SHEET_TRAILING_SIDE,
            viewportWidthDp = 768f,
            viewportHeightDp = 1024f,
            settleTimeMs = 1000L,
        )
        assertEquals(AdaptiveSheetPresentation.TRAILING_SIDE_SHEET, observedPresentation)
        assertTrue(!observedTwoColumn)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun themedBottomSheetDesktopCenteredModalSnapshot() {
        var observedPresentation: AdaptiveSheetPresentation? = null
        var observedTwoColumn = false
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            AdaptiveSheetSnapshotHost(
                title = "Notecard Reader",
                subtitle = "Desktop Centered Modal",
                archetype = AdaptiveSheetArchetype.CONTENT_READER,
                onSpecObserved = { presentation, twoColumn ->
                    observedPresentation = presentation
                    observedTwoColumn = twoColumn
                },
            )
        }
        captureDialogOrRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_SHEET_CENTERED_MODAL,
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            settleTimeMs = 1000L,
        )
        assertEquals(AdaptiveSheetPresentation.CENTERED_MODAL, observedPresentation)
        assertTrue(!observedTwoColumn)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun themedBottomSheetCreativeStudioTwoColumnSnapshot() {
        var observedPresentation: AdaptiveSheetPresentation? = null
        var observedTwoColumn = false
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            AdaptiveSheetSnapshotHost(
                title = "Theme Studio",
                subtitle = "Two-Column Creative Studio",
                archetype = AdaptiveSheetArchetype.CREATIVE_STUDIO,
                onSpecObserved = { presentation, twoColumn ->
                    observedPresentation = presentation
                    observedTwoColumn = twoColumn
                },
            )
        }
        captureDialogOrRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_SHEET_CREATIVE_STUDIO_TWO_COLUMN,
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            settleTimeMs = 1000L,
        )
        assertEquals(AdaptiveSheetPresentation.CENTERED_MODAL, observedPresentation)
        assertTrue("Expected twoColumn=true for CREATIVE_STUDIO on 1024dp", observedTwoColumn)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun themedDialogDarkSnapshot() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = darkPalette, layout = LayoutPacks.DEFAULT) {
                    ThemedDialog(
                        title = "Parcel Permissions",
                        subtitle = "Ahern Welcome Plaza",
                        onDismissRequest = {},
                        playTransitionSound = false,
                        dismissButton = {
                            ThemedButton(onClick = {}, variant = ThemedButtonVariant.OUTLINED) {
                                Text("Cancel")
                            }
                        },
                        confirmButton = {
                            ThemedButton(onClick = {}, variant = ThemedButtonVariant.PRIMARY) {
                                Text("Apply")
                            }
                        },
                    ) {
                        Text(
                            text = "Allow group members to rez objects and run scripts on this parcel.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
        captureDialogOrRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_THEMED_DIALOG_DARK,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun themedDialogLightSnapshot() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = lightPalette, layout = LayoutPacks.DEFAULT) {
                    ThemedDialog(
                        title = "Parcel Permissions",
                        subtitle = "Ahern Welcome Plaza",
                        onDismissRequest = {},
                        playTransitionSound = false,
                        dismissButton = {
                            ThemedButton(onClick = {}, variant = ThemedButtonVariant.OUTLINED) {
                                Text("Cancel")
                            }
                        },
                        confirmButton = {
                            ThemedButton(onClick = {}, variant = ThemedButtonVariant.PRIMARY) {
                                Text("Apply")
                            }
                        },
                    ) {
                        Text(
                            text = "Allow group members to rez objects and run scripts on this parcel.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
        captureDialogOrRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_THEMED_DIALOG_LIGHT,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun confirmDestructiveDialogSnapshot() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = darkPalette, layout = LayoutPacks.DEFAULT) {
                    ConfirmDestructiveDialog(
                        title = "Clear Texture Cache",
                        message = "This removes all cached textures and meshes from local storage.",
                        confirmLabel = "Clear Cache",
                        onConfirm = {},
                        onDismiss = {},
                    )
                }
            }
        }
        captureDialogOrRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_CONFIRM_DESTRUCTIVE_DIALOG,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun lslScriptEditorDialogSnapshot() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val scriptItem = InventoryItem(
            id = UUID.fromString("99999999-1111-2222-3333-444444444444"),
            parentId = UUID.fromString("99999999-0000-0000-0000-000000000001"),
            name = "Greeter.lsl",
            assetType = 10,
            invType = 10,
            description = "Region welcome greeter script",
            assetId = UUID.fromString("99999999-5555-6666-7777-888888888888"),
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = darkPalette, layout = LayoutPacks.DEFAULT) {
                    LslScriptEditorDialog(
                        host = app.host,
                        inventoryItem = scriptItem,
                        onDismiss = {},
                        readOnly = false,
                        isNewScript = true,
                    )
                }
            }
        }
        captureDialogOrRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_LSL_SCRIPT_EDITOR_DIALOG,
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun eepEditorDialogSnapshot() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = darkPalette, layout = LayoutPacks.DEFAULT) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        EepEditorDialog(
                            host = app.host,
                            onDismiss = {},
                            embeddedInSheet = true,
                        )
                    }
                }
            }
        }
        captureRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_EEP_EDITOR_DIALOG,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun phototoolsDrawerSnapshot() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = darkPalette, layout = LayoutPacks.DEFAULT) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        PhototoolsDrawer(
                            host = app.host,
                            cameraRig = null,
                            onClose = {},
                            embeddedInSheet = true,
                        )
                    }
                }
            }
        }
        captureRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_PHOTOTOOLS_DRAWER,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun poserDrawerSnapshot() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = darkPalette, layout = LayoutPacks.DEFAULT) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        PoserDrawer(
                            host = app.host,
                            onClose = {},
                            embeddedInSheet = true,
                            hasCameraHardwareOverride = false,
                        )
                    }
                }
            }
        }
        captureRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_POSER_DRAWER,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun quickPrefsDrawerSnapshot() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalWorldHudClock provides Clock.fixed(Instant.ofEpochMilli(1_700_000_000_000L), ZoneOffset.UTC),
            ) {
                LinkpointTheme(palette = darkPalette, layout = LayoutPacks.DEFAULT) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        QuickPrefsDrawer(
                            host = app.host,
                            onClose = {},
                            embeddedInSheet = true,
                        )
                    }
                }
            }
        }
        captureRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_QUICK_PREFS_DRAWER,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun worldOverlaySheetHostDockedSnapshot() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalWorldHudClock provides Clock.fixed(Instant.ofEpochMilli(1_700_000_000_000L), ZoneOffset.UTC),
            ) {
                LinkpointTheme(palette = darkPalette, layout = LayoutPacks.DEFAULT) {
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
                                    host = app.host,
                                    onClose = {},
                                    embeddedInSheet = true,
                                )
                            }
                        }
                    }
                }
            }
        }
        captureRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_WORLD_OVERLAY_SHEET_HOST_DOCKED,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun worldOverlaySheetHostTrailingDrawerSnapshot() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = darkPalette, layout = LayoutPacks.DEFAULT) {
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
                                    host = app.host,
                                    onClose = {},
                                    embeddedInSheet = true,
                                )
                            }
                        }
                    }
                }
            }
        }
        captureRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_WORLD_OVERLAY_SHEET_HOST_TRAILING,
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
        )
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopWorkspaceShellMacAquaLightSnapshot() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            DesktopChromeSnapshotHost(
                palette = aquaPinstripePalette,
                app = app,
                layout = LayoutPacks.MAC_AQUA,
            )
        }
        captureRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_DESKTOP_MAC_AQUA_LIGHT,
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            roborazziOptions = VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun themedDialogMacAquaLightSnapshot() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = aquaPinstripePalette, layout = LayoutPacks.MAC_AQUA) {
                    ThemedDialog(
                        title = "Parcel Permissions",
                        subtitle = "Ahern Welcome Plaza",
                        onDismissRequest = {},
                        playTransitionSound = false,
                        dismissButton = {
                            ThemedButton(onClick = {}, variant = ThemedButtonVariant.OUTLINED) {
                                Text("Cancel")
                            }
                        },
                        confirmButton = {
                            ThemedButton(onClick = {}, variant = ThemedButtonVariant.PRIMARY) {
                                Text("Apply")
                            }
                        },
                    ) {
                        Text(
                            text = "Allow group members to rez objects and run scripts on this parcel.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
        captureDialogOrRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_THEMED_DIALOG_MAC_AQUA_LIGHT,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun themedBottomSheetMacAquaLightSnapshot() {
        var observedPresentation: AdaptiveSheetPresentation? = null
        var observedTwoColumn = false
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            AdaptiveSheetSnapshotHost(
                title = "World HUD Drawer",
                subtitle = "Mac Aqua Bottom Sheet",
                archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                palette = aquaPinstripePalette,
                layout = LayoutPacks.MAC_AQUA,
                onSpecObserved = { presentation, twoColumn ->
                    observedPresentation = presentation
                    observedTwoColumn = twoColumn
                },
            )
        }
        captureDialogOrRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_SHEET_BOTTOM_MAC_AQUA_LIGHT,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            settleTimeMs = 1000L,
        )
        assertEquals(AdaptiveSheetPresentation.BOTTOM_SHEET, observedPresentation)
        assertTrue(!observedTwoColumn)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopWorkspaceShellMacAquaDarkSnapshot() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            DesktopChromeSnapshotHost(
                palette = darkPalette,
                app = app,
                layout = LayoutPacks.MAC_AQUA,
            )
        }
        captureRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_DESKTOP_MAC_AQUA_DARK,
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            roborazziOptions = VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun themedDialogMacAquaDarkSnapshot() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = darkPalette, layout = LayoutPacks.MAC_AQUA) {
                    ThemedDialog(
                        title = "Parcel Permissions",
                        subtitle = "Ahern Welcome Plaza",
                        onDismissRequest = {},
                        playTransitionSound = false,
                        dismissButton = {
                            ThemedButton(onClick = {}, variant = ThemedButtonVariant.OUTLINED) {
                                Text("Cancel")
                            }
                        },
                        confirmButton = {
                            ThemedButton(onClick = {}, variant = ThemedButtonVariant.PRIMARY) {
                                Text("Apply")
                            }
                        },
                    ) {
                        Text(
                            text = "Allow group members to rez objects and run scripts on this parcel.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
        captureDialogOrRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_THEMED_DIALOG_MAC_AQUA_DARK,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun themedBottomSheetMacAquaDarkSnapshot() {
        var observedPresentation: AdaptiveSheetPresentation? = null
        var observedTwoColumn = false
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            AdaptiveSheetSnapshotHost(
                title = "World HUD Drawer",
                subtitle = "Mac Aqua Bottom Sheet",
                archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                palette = darkPalette,
                layout = LayoutPacks.MAC_AQUA,
                onSpecObserved = { presentation, twoColumn ->
                    observedPresentation = presentation
                    observedTwoColumn = twoColumn
                },
            )
        }
        captureDialogOrRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_SHEET_BOTTOM_MAC_AQUA_DARK,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            settleTimeMs = 1000L,
        )
        assertEquals(AdaptiveSheetPresentation.BOTTOM_SHEET, observedPresentation)
        assertTrue(!observedTwoColumn)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun desktopWorkspaceShellStargateSnapshot() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            DesktopChromeSnapshotHost(
                palette = stargateAtlantisPalette,
                app = app,
                layout = LayoutPacks.STARGATE,
                showCameraHud = true,
            )
        }
        captureRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_DESKTOP_STARGATE,
            viewportWidthDp = 1024f,
            viewportHeightDp = 768f,
            roborazziOptions = VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun themedDialogStargateSnapshot() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = stargateAtlantisPalette, layout = LayoutPacks.STARGATE) {
                    ThemedDialog(
                        title = "Gate Dialing Protocol",
                        subtitle = "Pegasus Gate · 128,128",
                        onDismissRequest = {},
                        playTransitionSound = false,
                        dismissButton = {
                            ThemedButton(onClick = {}, variant = ThemedButtonVariant.OUTLINED) {
                                Text("Cancel")
                            }
                        },
                        confirmButton = {
                            ThemedButton(onClick = {}, variant = ThemedButtonVariant.PRIMARY) {
                                Text("Engage")
                            }
                        },
                    ) {
                        Text(
                            text = "Confirm iris telemetry clearance before establishing an outbound wormhole link.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
        captureDialogOrRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_THEMED_DIALOG_STARGATE,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun themedDialogStargateRtlSnapshot() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalDecorativeMotionAllowed provides false,
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                LinkpointTheme(palette = stargateAtlantisPalette, layout = LayoutPacks.STARGATE) {
                    ThemedDialog(
                        title = "Gate Dialing Protocol",
                        subtitle = "Pegasus Gate · 128,128",
                        onDismissRequest = {},
                        playTransitionSound = false,
                        dismissButton = {
                            ThemedButton(onClick = {}, variant = ThemedButtonVariant.OUTLINED) {
                                Text("Cancel")
                            }
                        },
                        confirmButton = {
                            ThemedButton(onClick = {}, variant = ThemedButtonVariant.PRIMARY) {
                                Text("Engage")
                            }
                        },
                    ) {
                        Text(
                            text = "Confirm iris telemetry clearance before establishing an outbound wormhole link.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
        captureDialogOrRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_THEMED_DIALOG_STARGATE_RTL,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            layoutDirection = LayoutDirection.Rtl,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun themedBottomSheetStargateSnapshot() {
        var observedPresentation: AdaptiveSheetPresentation? = null
        var observedTwoColumn = false
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            AdaptiveSheetSnapshotHost(
                title = "SGC Telemetry Drawer",
                subtitle = "Stargate Bottom Sheet",
                archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                palette = stargateAtlantisPalette,
                layout = LayoutPacks.STARGATE,
                onSpecObserved = { presentation, twoColumn ->
                    observedPresentation = presentation
                    observedTwoColumn = twoColumn
                },
            )
        }
        captureDialogOrRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_SHEET_BOTTOM_STARGATE,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            settleTimeMs = 1000L,
        )
        assertEquals(AdaptiveSheetPresentation.BOTTOM_SHEET, observedPresentation)
        assertTrue(!observedTwoColumn)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun themedDialogLcarsSnapshot() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = lcarsTngPalette, layout = LayoutPacks.LCARS) {
                    ThemedDialog(
                        title = "LCARS Telemetry Override",
                        subtitle = "Sector 001 · 128,128",
                        onDismissRequest = {},
                        playTransitionSound = false,
                        dismissButton = {
                            ThemedButton(onClick = {}, variant = ThemedButtonVariant.OUTLINED) {
                                Text("Cancel")
                            }
                        },
                        confirmButton = {
                            ThemedButton(onClick = {}, variant = ThemedButtonVariant.PRIMARY) {
                                Text("Engage")
                            }
                        },
                    ) {
                        Text(
                            text = "Verify LCARS panel spine elbow geometry and controls in dialog chrome.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
        captureDialogOrRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_THEMED_DIALOG_LCARS,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun themedDialogLcarsRtlSnapshot() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
                LocalLayoutDirection provides LayoutDirection.Rtl,
            ) {
                LinkpointTheme(palette = lcarsTngPalette, layout = LayoutPacks.LCARS) {
                    ThemedDialog(
                        title = "LCARS Telemetry Override",
                        subtitle = "Sector 001 · 128,128",
                        onDismissRequest = {},
                        playTransitionSound = false,
                        dismissButton = {
                            ThemedButton(onClick = {}, variant = ThemedButtonVariant.OUTLINED) {
                                Text("Cancel")
                            }
                        },
                        confirmButton = {
                            ThemedButton(onClick = {}, variant = ThemedButtonVariant.PRIMARY) {
                                Text("Engage")
                            }
                        },
                    ) {
                        Text(
                            text = "Verify mirrored LCARS panel spine elbow geometry in RTL dialog chrome.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
        captureDialogOrRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_THEMED_DIALOG_LCARS_RTL,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun themedBottomSheetLcarsSnapshot() {
        var observedPresentation: AdaptiveSheetPresentation? = null
        var observedTwoColumn = false
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            AdaptiveSheetSnapshotHost(
                title = "LCARS Telemetry Drawer",
                subtitle = "LCARS Bottom Sheet",
                archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                palette = lcarsTngPalette,
                layout = LayoutPacks.LCARS,
                onSpecObserved = { presentation, twoColumn ->
                    observedPresentation = presentation
                    observedTwoColumn = twoColumn
                },
            )
        }
        captureDialogOrRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_SHEET_BOTTOM_LCARS,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            settleTimeMs = 1000L,
        )
        assertEquals(AdaptiveSheetPresentation.BOTTOM_SHEET, observedPresentation)
        assertTrue(!observedTwoColumn)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun themedDialogPressSnapshot() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                LinkpointTheme(palette = pressPaperPalette, layout = LayoutPacks.PRESS) {
                    ThemedDialog(
                        title = "Edition Settings",
                        subtitle = "Sandbox Cordova · 128,128",
                        onDismissRequest = {},
                        playTransitionSound = false,
                        dismissButton = {
                            ThemedButton(onClick = {}, variant = ThemedButtonVariant.OUTLINED) {
                                Text("Cancel")
                            }
                        },
                        confirmButton = {
                            ThemedButton(onClick = {}, variant = ThemedButtonVariant.PRIMARY) {
                                Text("Publish")
                            }
                        },
                    ) {
                        Text(
                            text = "Verify Press serif header typography and editorial footer divider rules in dialog chrome.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
        captureDialogOrRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_THEMED_DIALOG_PRESS,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun themedBottomSheetPressSnapshot() {
        var observedPresentation: AdaptiveSheetPresentation? = null
        var observedTwoColumn = false
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            AdaptiveSheetSnapshotHost(
                title = "Region Dispatch",
                subtitle = "Press Bottom Sheet",
                archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                palette = pressPaperPalette,
                layout = LayoutPacks.PRESS,
                onSpecObserved = { presentation, twoColumn ->
                    observedPresentation = presentation
                    observedTwoColumn = twoColumn
                },
            )
        }
        captureDialogOrRoot(
            fileName = OverlayAndDesktopVisualSnapshotSpec.SNAPSHOT_SHEET_BOTTOM_PRESS,
            viewportWidthDp = 360f,
            viewportHeightDp = 800f,
            settleTimeMs = 1000L,
        )
        assertEquals(AdaptiveSheetPresentation.BOTTOM_SHEET, observedPresentation)
        assertTrue(!observedTwoColumn)
    }
}
