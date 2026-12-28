package app.linkpoint.viewer.ui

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
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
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
import java.util.TimeZone

object StargateVisualSnapshotSpec : DefaultRoborazziVisualSnapshotSpec(
    suiteClassName = "StargateVisualSnapshotTest",
    testMethodNames = listOf(
        "compactPhone360dpStargateAtlantisDock",
        "compactPhone360dpStargateAtlantisLoginHeader",
        "compactPhone360dpStargateDestinyDock",
        "compactPhone360dpStargateLightDock",
        "compactPhone360dpStargateSg1Dock",
        "tablet1024dpStargateAtlantisRail",
        "tablet1024dpStargateAtlantisRailRtl",
        "tablet1024dpStargateDestinyRail",
        "tablet1024dpStargateSg1Rail",
    ),
)

/**
 * Deterministic Roborazzi visual snapshot tests for the Stargate Command layout pack across
 * compact phone dock (`w360dp-h800dp`) and tablet wide rail (`w1024dp-h768dp-land`) form factors,
 * covering the `stargate_atlantis`, `stargate_sg1`, and `stargate_destiny` palettes.
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35 and native graphics
 *   (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`).
 * - Uses a 1% perceptual diff threshold (`changeThreshold = 0.01f`) matching
 *   [ResponsiveLayoutsVisualSnapshotTest].
 *
 * Local commands:
 * - Record / update Stargate golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*StargateVisualSnapshotTest" --dependency-verification=strict`
 * - Verify against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*StargateVisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StargateVisualSnapshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val testName = TestName()

    private lateinit var previousTimeZone: TimeZone

    private val stargatePack by lazy { LayoutPacks.byKey("stargate") }
    private val atlantisPalette by lazy { Palettes.byKey("stargate_atlantis") }
    private val sg1Palette by lazy { Palettes.byKey("stargate_sg1") }
    private val destinyPalette by lazy { Palettes.byKey("stargate_destiny") }
    private val lightCatalogPalette by lazy { CatalogVisualSnapshotSpec.LIGHT_CATALOG_PALETTE }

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
        val configName = StargateVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
        )
    }

    @Composable
    private fun StargateShellFixture(
        paletteKey: String,
        isWide: Boolean,
        selected: NavDestination = NavDestination.CHAT,
        paletteOverride: PaletteDef? = null,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        reduceMotion: Boolean = false,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = paletteOverride ?: when (paletteKey) {
            "stargate_atlantis" -> atlantisPalette
            "stargate_destiny" -> destinyPalette
            else -> sg1Palette
        }
        CompositionLocalProvider(
            LocalLayoutDirection provides layoutDirection,
            LocalReduceMotionPreference provides reduceMotion,
        ) {
            LinkpointTheme(palette = palette, layout = stargatePack) {
                val state = ShellChromeState(
                    title = "Local Chat",
                    subtitle = "Pegasus Gate · 128,128",
                    balance = "L$1,250",
                    isWide = isWide,
                    snack = SnackbarHostState(),
                    host = app.host,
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
                    navChrome = NavChrome.STARGATE_COMMAND,
                    state = state,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "SGC TELEMETRY // ACTIVE CHANNEL",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "Chevron lock telemetry synchronized across local region.",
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
    fun compactPhone360dpStargateAtlantisDock() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateShellFixture(
                paletteKey = "stargate_atlantis",
                isWide = false,
            )
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpStargateSg1Dock() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateShellFixture(
                paletteKey = "stargate_sg1",
                isWide = false,
            )
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpStargateDestinyDock() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateShellFixture(
                paletteKey = "stargate_destiny",
                isWide = false,
            )
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpStargateAtlantisRail() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateShellFixture(
                paletteKey = "stargate_atlantis",
                isWide = true,
            )
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpStargateSg1Rail() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateShellFixture(
                paletteKey = "stargate_sg1",
                isWide = true,
            )
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpStargateDestinyRail() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateShellFixture(
                paletteKey = "stargate_destiny",
                isWide = true,
            )
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpStargateLightDock() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateShellFixture(
                paletteKey = lightCatalogPalette.key,
                isWide = false,
                paletteOverride = lightCatalogPalette,
                reduceMotion = true,
            )
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpStargateAtlantisLoginHeader() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompositionLocalProvider(
                LocalReduceMotionPreference provides true,
            ) {
                LinkpointTheme(palette = atlantisPalette, layout = stargatePack) {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(16.dp),
                        ) {
                            LoginCardShell(
                                layout = LocalLinkpointLayout.current,
                                look = LocalLinkpointLook.current,
                                glassEnabled = false,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                LoginBrandHeader(brandHeader = "LINKPOINT")
                                Text(
                                    text = "GATE DIALING CREDENTIALS // VERIFIED",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = LocalLinkpointLook.current.cardContentColor,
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
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpStargateAtlantisRailRtl() {
        RuntimeEnvironment.setQualifiers("ldrtl-w1024dp-h768dp-land")
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            StargateShellFixture(
                paletteKey = "stargate_atlantis",
                isWide = true,
                layoutDirection = LayoutDirection.Rtl,
                reduceMotion = true,
            )
        }
        captureRootSnapshot()
    }
}
