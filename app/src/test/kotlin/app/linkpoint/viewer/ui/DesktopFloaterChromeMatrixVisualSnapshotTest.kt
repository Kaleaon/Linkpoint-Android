package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.theme.CanonicalLayoutPacks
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
import org.junit.Assert.assertTrue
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
 * Shared specification for the `1440x900` desktop floater chrome-family Roborazzi matrix and its
 * completeness guardrail in [CatalogVisualSnapshotCompletenessTest].
 *
 * Covers all 19 canonical layout packs not already covered by `polished`
 * (`ResponsiveLayoutsVisualSnapshotTest`) and `mac_aqua` (`MacAquaVisualSnapshotTest`), giving
 * all 21 packs in [CanonicalLayoutPacks.ALL] committed `1440x900` desktop floater golden PNGs.
 */
object DesktopFloaterChromeMatrixVisualSnapshotSpec : VisualSnapshotSuiteSpec {
    override val suiteClassName: String = "DesktopFloaterChromeMatrixVisualSnapshotTest"

    val REPRESENTATIVE_PACK_KEYS: List<String> = listOf(
        "lcars",
        "frutiger_aero",
        "liquid_glass",
        "win95",
        "winamp",
        "cyberpunk",
        "stargate",
        "swiss",
        "brutalist",
        "press",
        "skeuomorph",
        "m3_expressive",
        "rule_rail",
        "terminal",
        "pipboy",
        "metro",
        "orbital",
        "compact",
        "psp_xmb",
    )

    const val VARIANT_RTL = "rtl"
    const val VARIANT_FONT_SCALE_150 = "font_scale_150"
    const val VARIANT_FONT_SCALE_200 = "font_scale_200"

    val ACCESSIBILITY_VARIANT_PACK_KEYS: List<String> = listOf(
        "polished",
        "lcars",
        "winamp",
    )

    val ACCESSIBILITY_VARIANT_KEYS: List<String> = listOf(
        VARIANT_RTL,
        VARIANT_FONT_SCALE_150,
        VARIANT_FONT_SCALE_200,
    )

    val ACCESSIBILITY_VARIANT_SNAPSHOT_FILES: List<String> = ACCESSIBILITY_VARIANT_PACK_KEYS.flatMap { packKey ->
        ACCESSIBILITY_VARIANT_KEYS.map { variantKey ->
            accessibilityVariantSnapshotFileName(packKey = packKey, variantKey = variantKey)
        }
    }

    override val expectedSnapshotFileNames: List<String> =
        REPRESENTATIVE_PACK_KEYS.map(::snapshotFileName) + ACCESSIBILITY_VARIANT_SNAPSHOT_FILES

    override fun ownsSnapshotFile(fileName: String): Boolean = fileName.startsWith("desktop_floater_chrome_1440dp_")

    fun snapshotFileName(packKey: String): String = "desktop_floater_chrome_1440dp_$packKey.png"

    fun accessibilityVariantSnapshotFileName(
        packKey: String,
        variantKey: String,
    ): String = "desktop_floater_chrome_1440dp_${packKey}_$variantKey.png"

    fun invariantConfigName(packKey: String): String = VisualSnapshotTestSupport.invariantConfigNameForSnapshot(snapshotFileName(packKey))

    fun accessibilityVariantInvariantConfigName(
        packKey: String,
        variantKey: String,
    ): String = VisualSnapshotTestSupport.invariantConfigNameForSnapshot(
        accessibilityVariantSnapshotFileName(packKey = packKey, variantKey = variantKey),
    )
}

/**
 * Parameterized `1440x900` Roborazzi visual snapshot and layout-invariant matrix covering
 * [DesktopWorkspaceShell] + [DesktopFloatersHost] across all 19 canonical layout packs not
 * covered by `polished` or `mac_aqua`.
 *
 * Renders a deterministic multi-floater workspace containing:
 * - Active focused floater (`chat`),
 * - Inactive open floaters (`friends`, `inventory`),
 * - Shaded (rolled-up) floater (`radar`).
 *
 * Local commands:
 * - Record / update golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*DesktopFloaterChromeMatrixVisualSnapshotTest" --dependency-verification=strict`
 * - Verify against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*DesktopFloaterChromeMatrixVisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DesktopFloaterChromeMatrixVisualSnapshotTest {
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
    private fun snapshotOutputPathForFile(fileName: String): String = File(
        roborazziSystemPropertyOutputDirectory(),
        fileName,
    ).path

    private fun snapshotOutputPath(packKey: String): String = snapshotOutputPathForFile(
        DesktopFloaterChromeMatrixVisualSnapshotSpec.snapshotFileName(packKey),
    )

    private fun configureDeterministicMultiFloaterWorkspace(
        host: ViewerHost,
        secondaryPanelId: String = "inventory",
    ) {
        host.updateLayoutViewport(1440, 828)
        for (def in LpLayoutModel.REGISTRY) {
            if (!def.bridgeExtra && def.id != "world_3d") {
                host.closeLayoutPanel(def.id)
            }
        }
        host.floatLayoutPanel("friends", LpRect(xDp = 16, yDp = 16, widthDp = 340, heightDp = 380))
        host.floatLayoutPanel(secondaryPanelId, LpRect(xDp = 996, yDp = 16, widthDp = 420, heightDp = 400))
        host.floatLayoutPanel("radar", LpRect(xDp = 520, yDp = 16, widthDp = 340, heightDp = 340))
        if ("radar" !in host.shadedLayoutPanels.value) {
            host.toggleLayoutPanelShaded("radar")
        }
        // Focus chat last so it renders as the active focused floater alongside inactive and shaded floaters.
        host.floatLayoutPanel("chat", LpRect(xDp = 16, yDp = 420, widthDp = 460, heightDp = 320))
        host.focusLayoutPanel("chat")
    }

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktop1440dpFloaterChromeMatrixSnapshotsAndInvariants() {
        val packs: List<LayoutPack> = DesktopFloaterChromeMatrixVisualSnapshotSpec.REPRESENTATIVE_PACK_KEYS.map { key ->
            LayoutPacks.byKey(key)
        }
        assertEquals(
            "Expected 19 canonical desktop floater chrome packs (21 canonical packs minus polished and mac_aqua)",
            19,
            packs.size,
        )
        assertEquals(
            "All 21 CanonicalLayoutPacks must be covered by DesktopFloaterChromeMatrixVisualSnapshotSpec plus polished and mac_aqua",
            CanonicalLayoutPacks.CANONICAL_KEYS,
            (DesktopFloaterChromeMatrixVisualSnapshotSpec.REPRESENTATIVE_PACK_KEYS + listOf("polished", "mac_aqua")).toSet(),
        )

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val desktopHost = ViewerHost(app)
        try {
            configureDeterministicMultiFloaterWorkspace(desktopHost)
            composeRule.mainClock.autoAdvance = false

            var activePack: LayoutPack by mutableStateOf(packs.first())
            val palette = Palettes.ALL.first()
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
                val configName = DesktopFloaterChromeMatrixVisualSnapshotSpec.invariantConfigName(pack.key)
                runCatching {
                    assertExpectedFloaterChromeAndTouchTargets()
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
                "Desktop floater chrome matrix failures (${failureReports.size} pack(s)):\n" +
                    failureReports.joinToString("\n"),
                0,
                failureReports.size,
            )
        } finally {
            desktopHost.close()
        }
    }

    private data class DesktopAccessibilityVariant(
        val key: String,
        val fontScale: Float,
        val layoutDirection: LayoutDirection,
    )

    @Test
    @Config(qualifiers = "w1440dp-h900dp-land")
    fun desktop1440dpFloaterAccessibilityVariantsSnapshotsAndInvariants() {
        val packs: List<LayoutPack> = DesktopFloaterChromeMatrixVisualSnapshotSpec.ACCESSIBILITY_VARIANT_PACK_KEYS.map { key ->
            LayoutPacks.byKey(key)
        }
        val variants: List<DesktopAccessibilityVariant> = listOf(
            DesktopAccessibilityVariant(
                key = DesktopFloaterChromeMatrixVisualSnapshotSpec.VARIANT_RTL,
                fontScale = 1.0f,
                layoutDirection = LayoutDirection.Rtl,
            ),
            DesktopAccessibilityVariant(
                key = DesktopFloaterChromeMatrixVisualSnapshotSpec.VARIANT_FONT_SCALE_150,
                fontScale = 1.5f,
                layoutDirection = LayoutDirection.Ltr,
            ),
            DesktopAccessibilityVariant(
                key = DesktopFloaterChromeMatrixVisualSnapshotSpec.VARIANT_FONT_SCALE_200,
                fontScale = 2.0f,
                layoutDirection = LayoutDirection.Ltr,
            ),
        )
        val cases: List<Pair<LayoutPack, DesktopAccessibilityVariant>> = packs.flatMap { pack ->
            variants.map { variant -> pack to variant }
        }
        assertEquals(
            "Expected 9 accessibility variant cases (3 representative packs x 3 variants)",
            9,
            cases.size,
        )

        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val desktopHost = ViewerHost(app)
        try {
            val accessibilityPanelIds = listOf("chat", "friends", "voice", "radar")
            configureDeterministicMultiFloaterWorkspace(
                host = desktopHost,
                secondaryPanelId = "voice",
            )
            composeRule.mainClock.autoAdvance = false

            var activeCase: Pair<LayoutPack, DesktopAccessibilityVariant> by mutableStateOf(cases.first())
            val palette = Palettes.ALL.first()
            val baselineEntries = LayoutInvariantBaseline.loadEntries()

            composeRule.setContent {
                val (pack, variant) = activeCase
                val baseDensity = LocalDensity.current
                key("${pack.key}:${variant.key}") {
                    CompositionLocalProvider(
                        LocalDensity provides Density(density = baseDensity.density, fontScale = variant.fontScale),
                        LocalLayoutDirection provides variant.layoutDirection,
                        LocalReduceMotionPreference provides true,
                    ) {
                        LinkpointTheme(
                            palette = palette,
                            layout = pack,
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
                }
            }

            val failureReports = mutableListOf<String>()
            for ((index, testCase) in cases.withIndex()) {
                val (pack, variant) = testCase
                if (index > 0) {
                    composeRule.runOnUiThread {
                        activeCase = testCase
                    }
                }
                advanceDeterministicFrames()
                val fileName = DesktopFloaterChromeMatrixVisualSnapshotSpec.accessibilityVariantSnapshotFileName(
                    packKey = pack.key,
                    variantKey = variant.key,
                )
                val configName = DesktopFloaterChromeMatrixVisualSnapshotSpec.accessibilityVariantInvariantConfigName(
                    packKey = pack.key,
                    variantKey = variant.key,
                )
                runCatching {
                    assertExpectedFloaterChromeAndTouchTargets(panelIds = accessibilityPanelIds)
                    VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
                        composeRule = composeRule,
                        surfaceId = configName,
                        configName = configName,
                        viewportWidthDp = 1440f,
                        viewportHeightDp = 900f,
                        filePath = snapshotOutputPathForFile(fileName),
                        fontScale = variant.fontScale,
                        layoutDirection = variant.layoutDirection,
                        roborazziOptions = VisualSnapshotTestSupport.DESKTOP_SNAPSHOT_OPTIONS,
                        baselineEntries = baselineEntries,
                    )
                }.onFailure { error ->
                    failureReports += "[pack=${pack.key} variant=${variant.key}] ${error.message ?: error}"
                }
            }
            assertEquals(
                "Desktop 1440dp accessibility variant failures (${failureReports.size} case(s)):\n" +
                    failureReports.joinToString("\n"),
                0,
                failureReports.size,
            )
        } finally {
            desktopHost.close()
        }
    }

    // Golden masks record historical violations. Critical floater presence and caption targets
    // must be independently checked so an obsolete allowance cannot hide a regression.
    private fun assertExpectedFloaterChromeAndTouchTargets(
        panelIds: List<String> = listOf("chat", "friends", "inventory", "radar"),
    ) {
        for (panelId in panelIds) {
            composeRule.onNodeWithTag("desktop_floater_$panelId").assertIsDisplayed()
            composeRule.onNodeWithTag("floater_titlebar_$panelId").assertIsDisplayed()
            if (panelId == "radar") {
                composeRule.onNodeWithTag("floater_body_$panelId", useUnmergedTree = true).assertDoesNotExist()
            } else {
                composeRule.onNodeWithTag("floater_body_$panelId", useUnmergedTree = true).assertIsDisplayed()
            }
            val visibleActions = listOf("close", "geometry", "minimise", "shade", "overflow").filter { action ->
                composeRule.onAllNodesWithTag("floater_${action}_$panelId").fetchSemanticsNodes().isNotEmpty()
            }
            val panelDef = requireNotNull(LpLayoutModel.def(panelId))
            val inlineActions = buildList {
                add("geometry")
                add("shade")
                if (panelDef.canMinimise) add("minimise")
                if (panelDef.canClose) add("close")
            }
            assertTrue(
                "Missing caption actions and overflow for $panelId",
                "overflow" in visibleActions || inlineActions.all { it in visibleActions },
            )
            for (action in visibleActions) {
                val bounds = composeRule.onNodeWithTag("floater_${action}_$panelId")
                    .assertIsDisplayed()
                    .getUnclippedBoundsInRoot()
                assertTrue(
                    "$panelId/$action hit target must be at least 48dp in both dimensions: $bounds",
                    bounds.width >= 47.5.dp && bounds.height >= 47.5.dp,
                )
            }
        }
    }
}
