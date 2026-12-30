package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.TimeZone

object CompactDockVisualSnapshotSpec : DefaultRoborazziVisualSnapshotSpec(
    suiteClassName = "CompactDockVisualSnapshotTest",
    testMethodNames = listOf(
        "compactPhone360dpCompactDockShellDark",
        "compactPhone360dpCompactDockShellLight",
        "tablet1024dpCompactDockRailDark",
        "tablet1024dpCompactDockRailLight",
        "tablet1024dpCompactDockShellDark",
        "tablet1024dpCompactDockShellLight",
    ),
)

/**
 * Deterministic Roborazzi visual snapshot tests for Compact Dock ([LayoutPacks.COMPACT] /
 * [NavChrome.COMPACT_DOCK]) across compact phone bottom-dock (`w360dp-h800dp`) and wide tablet
 * slim-rail (`w1024dp-h768dp-land`) form factors in both dark and light palettes.
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35, pinned `1.0f` font
 *   scale, and native graphics (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`).
 * - Uses a 1% perceptual diff threshold (`changeThreshold = 0.01f`) matching
 *   [M3ExpressiveVisualSnapshotTest] and [StargateVisualSnapshotTest].
 *
 * Local commands:
 * - Record / update ONLY Compact Dock golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*CompactDockVisualSnapshotTest" --dependency-verification=strict`
 * - Verify against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*CompactDockVisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CompactDockVisualSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val testName = TestName()

    private lateinit var previousTimeZone: TimeZone

    private val darkPalette by lazy { Palettes.ALL.first { !it.light } }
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
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    private fun captureRootSnapshot(settleTimeMs: Long = 0L) {
        advanceDeterministicFrames(settleTimeMs = settleTimeMs)
        val configName = CompactDockVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
        )
    }

    private fun captureRailSnapshot(settleTimeMs: Long = 0L) {
        advanceDeterministicFrames(settleTimeMs = settleTimeMs)
        val configName = CompactDockVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            targetNode = composeRule.onNodeWithTag("shell_compact_rail"),
        )
    }

    @Composable
    private fun CompactDockShellFixture(
        isWide: Boolean,
        light: Boolean,
        selected: NavDestination = NavDestination.CHAT,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = if (light) lightPalette else darkPalette
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = baseDensity.density, fontScale = 1.0f),
        ) {
            LinkpointTheme(palette = palette, layout = LayoutPacks.COMPACT) {
                val state = ShellChromeState(
                    title = "Local Chat",
                    subtitle = "Ahern · 128, 128",
                    balance = "L$ 1,250",
                    isWide = isWide,
                    snack = remember { SnackbarHostState() },
                    host = app.host,
                    destinationBadges = mapOf(NavDestination.CHAT to 3),
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = selected,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    packGeometry = LpLayoutModel.geometryFor("compact"),
                )
                LinkpointNavChromeShell(
                    navChrome = NavChrome.COMPACT_DOCK,
                    state = state,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "COMPACT DOCK // VIEWPORT",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "Ultra-slim spatial rail and compact bottom dock preserve 3D viewport area.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpCompactDockShellDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompactDockShellFixture(isWide = false, light = false)
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpCompactDockShellLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompactDockShellFixture(isWide = false, light = true)
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpCompactDockShellDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompactDockShellFixture(isWide = true, light = false)
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpCompactDockShellLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompactDockShellFixture(isWide = true, light = true)
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpCompactDockRailDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompactDockShellFixture(isWide = true, light = false)
        }
        captureRailSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpCompactDockRailLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompactDockShellFixture(isWide = true, light = true)
        }
        captureRailSnapshot()
    }
}
