package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.roborazziSystemPropertyOutputDirectory
import org.junit.After
import org.junit.Assert.assertEquals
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
 * Shared specification for the `1440x900` real-body desktop floater + [DesktopCameraHud] +
 * [DesktopTaskbar] Roborazzi snapshot suite and its completeness guardrail in
 * [CatalogVisualSnapshotCompletenessTest].
 */
object DesktopRealPanelsVisualSnapshotSpec : VisualSnapshotSuiteSpec {
    override val suiteClassName: String = "DesktopRealPanelsVisualSnapshotTest"

    val PACK_KEYS: List<String> = listOf(
        "polished",
        "lcars",
        "win95",
        "stargate",
    )

    override val expectedSnapshotFileNames: List<String> = PACK_KEYS.map(::snapshotFileName)

    override fun ownsSnapshotFile(fileName: String): Boolean = fileName.startsWith("desktop_real_panels_1440dp_")

    fun snapshotFileName(packKey: String): String = "desktop_real_panels_1440dp_$packKey.png"

    fun invariantConfigName(packKey: String): String = VisualSnapshotTestSupport.invariantConfigNameForSnapshot(snapshotFileName(packKey))
}

/**
 * `1440x900` Roborazzi visual snapshot and layout-invariant suite mounting real
 * [DesktopFloaterPanelContent] (without `panelContentOverride`) alongside [DesktopCameraHud]
 * and [DesktopTaskbar] (via [DesktopWorkspaceShell]) across `polished`, `lcars`, `win95`, and `stargate`.
 *
 * Local commands:
 * - Record / update golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug -Plinkpoint.roborazziOnly=true --tests "*DesktopRealPanelsVisualSnapshotTest" --dependency-verification=strict`
 * - Verify against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug -Plinkpoint.roborazziOnly=true --tests "*DesktopRealPanelsVisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DesktopRealPanelsVisualSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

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

    private fun advanceDeterministicFrames(frameCount: Int = 4) {
        repeat(frameCount) {
            ShadowLooper.idleMainLooper()
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    @OptIn(ExperimentalRoborazziApi::class)
    private fun snapshotOutputPath(packKey: String): String = File(
        roborazziSystemPropertyOutputDirectory(),
        DesktopRealPanelsVisualSnapshotSpec.snapshotFileName(packKey),
    ).path

    private fun configureDeterministicRealPanelWorkspace(host: ViewerHost) {
        host.updateLayoutViewport(1440, 828)
        for (def in LpLayoutModel.REGISTRY) {
            if (def.id != "world_3d") {
                host.closeLayoutPanel(def.id)
            }
        }
        host.floatLayoutPanel("friends", LpRect(xDp = 16, yDp = 16, widthDp = 340, heightDp = 360))
        host.floatLayoutPanel("voice", LpRect(xDp = 996, yDp = 16, widthDp = 420, heightDp = 360))
        host.floatLayoutPanel("radar", LpRect(xDp = 496, yDp = 16, widthDp = 340, heightDp = 320))
        if ("radar" !in host.shadedLayoutPanels.value) {
            host.toggleLayoutPanelShaded("radar")
        }
        // Focus chat last so it renders as the active focused real-body floater alongside friends, voice, shaded radar, and DesktopCameraHud.
        host.floatLayoutPanel("chat", LpRect(xDp = 16, yDp = 396, widthDp = 520, heightDp = 320))
        host.focusLayoutPanel("chat")
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktop1440dpRealPanelsAndCameraHudSnapshotsAndInvariants() {
        val packs: List<LayoutPack> = DesktopRealPanelsVisualSnapshotSpec.PACK_KEYS.map(LayoutPacks::byKey)
        assertEquals(
            "Expected 4 contrasting chrome packs for real-panel 1440dp snapshots",
            4,
            packs.size,
        )

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val desktopHost = ViewerHost(app)
        try {
            configureDeterministicRealPanelWorkspace(desktopHost)
            composeRule.mainClock.autoAdvance = false

            var activePack: LayoutPack by mutableStateOf(packs.first())
            val palette = Palettes.byKey("ink")
            val baselineEntries = LayoutInvariantBaseline.loadEntries()

            composeRule.setContent {
                key(activePack.key) {
                    CompositionLocalProvider(LocalReduceMotionPreference provides true) {
                        LinkpointTheme(
                            palette = palette,
                            layout = activePack,
                        ) {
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
                                val overlayBottomInsetDp = LocalShellOverlayInsets.current.calculateBottomPadding()
                                val cameraHudPlacement = remember(overlayBottomInsetDp) {
                                    computeDesktopCameraHudPlacement(
                                        viewportWidthDp = 1440.dp,
                                        viewportHeightDp = 828.dp,
                                        hudTopClearance = 16.dp,
                                        hudBottomClearance = 16.dp,
                                        extraBottomInsetDp = overlayBottomInsetDp,
                                        bottomEndClusterVisible = false,
                                        hasDesktopTaskbar = true,
                                    )
                                }
                                Box(modifier = Modifier.fillMaxSize()) {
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
                                    )
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(
                                                end = cameraHudPlacement.panelEndPaddingDp,
                                                bottom = cameraHudPlacement.panelBottomPaddingDp,
                                            ),
                                    ) {
                                        DesktopCameraHud(
                                            camMode = CameraMode.ORBIT,
                                            onAction = {},
                                            onClose = {},
                                            maxWidthDp = cameraHudPlacement.maxPanelWidthDp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            val failureReports = mutableListOf<String>()
            for ((index, pack) in packs.withIndex()) {
                if (index > 0) {
                    composeRule.runOnUiThread {
                        activePack = pack
                    }
                }
                advanceDeterministicFrames()
                val configName = DesktopRealPanelsVisualSnapshotSpec.invariantConfigName(pack.key)
                runCatching {
                    VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
                        composeRule = composeRule,
                        surfaceId = configName,
                        configName = configName,
                        viewportWidthDp = 1440f,
                        viewportHeightDp = 900f,
                        filePath = snapshotOutputPath(pack.key),
                        roborazziOptions = VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS,
                        baselineEntries = baselineEntries,
                    )
                }.onFailure { error ->
                    failureReports += "[pack=${pack.key}] ${error.message ?: error}"
                }
            }
            assertEquals(
                "Desktop real-panel snapshot failures (${failureReports.size} pack(s)):\n" +
                    failureReports.joinToString("\n"),
                0,
                failureReports.size,
            )
        } finally {
            desktopHost.close()
        }
    }
}
