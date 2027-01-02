package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.SkinSlider
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedToolPanel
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

object CompactDockVisualSnapshotSpec : DefaultRoborazziVisualSnapshotSpec(
    suiteClassName = "CompactDockVisualSnapshotTest",
    testMethodNames = listOf(
        "compactLandscape640dpCompactDockShellDark",
        "compactPhone360dpCompactDockControlGalleryDark",
        "compactPhone360dpCompactDockControlGalleryHighContrastDark",
        "compactPhone360dpCompactDockControlGalleryHighContrastLight",
        "compactPhone360dpCompactDockControlGalleryLight",
        "compactPhone360dpCompactDockLoginStripDark",
        "compactPhone360dpCompactDockShellDark",
        "compactPhone360dpCompactDockShellFontScale200",
        "compactPhone360dpCompactDockShellHighContrastDark",
        "compactPhone360dpCompactDockShellHighContrastLight",
        "compactPhone360dpCompactDockShellLight",
        "compactPhone360dpCompactDockShellRtl",
        "tablet1024dpCompactDockRailDark",
        "tablet1024dpCompactDockRailLight",
        "tablet1024dpCompactDockShellDark",
        "tablet1024dpCompactDockShellLight",
    ),
)

/**
 * Deterministic Roborazzi visual snapshot tests for Compact Dock ([LayoutPacks.COMPACT] /
 * [NavChrome.COMPACT_DOCK]) across compact phone bottom-dock (`w360dp-h800dp`), compact-height
 * landscape (`w640dp-h360dp-land`), and wide tablet slim-rail (`w1024dp-h768dp-land`) form
 * factors, including dark, light, high-contrast, 2.0x font-scale, RTL, native control gallery,
 * and `COMPACT_STRIP` login header variants.
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35, UTC timezone,
 *   reduced motion, and native graphics (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`).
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
            ShadowLooper.idleMainLooper()
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    private fun captureRootSnapshot(
        frameCount: Int = 4,
        settleTimeMs: Long = 0L,
        fontScale: Float = 1.0f,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    ) {
        advanceDeterministicFrames(frameCount = frameCount, settleTimeMs = settleTimeMs)
        val configName = CompactDockVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            fontScale = fontScale,
            layoutDirection = layoutDirection,
        )
    }

    private fun captureRailSnapshot(
        frameCount: Int = 4,
        settleTimeMs: Long = 0L,
        fontScale: Float = 1.0f,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
    ) {
        advanceDeterministicFrames(frameCount = frameCount, settleTimeMs = settleTimeMs)
        val configName = CompactDockVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            targetNode = composeRule.onNodeWithTag("shell_compact_rail"),
            fontScale = fontScale,
            layoutDirection = layoutDirection,
        )
    }

    @Composable
    private fun CompactDockDeterministicFixture(
        light: Boolean,
        fontScale: Float = 1.0f,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        highContrastOverride: Boolean? = null,
        content: @Composable () -> Unit,
    ) {
        val palette = if (light) lightPalette else darkPalette
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
            LocalLayoutDirection provides layoutDirection,
            LocalDecorativeMotionAllowed provides false,
            LocalReduceMotionPreference provides true,
        ) {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.COMPACT,
                highContrastOverride = highContrastOverride,
            ) {
                content()
            }
        }
    }

    @Composable
    private fun CompactDockShellFixture(
        isWide: Boolean,
        light: Boolean,
        selected: NavDestination = NavDestination.CHAT,
        isCompactHeight: Boolean = false,
        fontScale: Float = 1.0f,
        layoutDirection: LayoutDirection = LayoutDirection.Ltr,
        highContrastOverride: Boolean? = null,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        CompactDockDeterministicFixture(
            light = light,
            fontScale = fontScale,
            layoutDirection = layoutDirection,
            highContrastOverride = highContrastOverride,
        ) {
            val state = ShellChromeState(
                title = "Local Chat",
                subtitle = "Ahern · 128, 128",
                balance = "L$ 1,250",
                isWide = isWide,
                isCompactHeight = isCompactHeight,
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

    private fun renderCompactDockControlGallery(
        light: Boolean,
        highContrastOverride: Boolean? = null,
    ) {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompactDockDeterministicFixture(
                light = light,
                highContrastOverride = highContrastOverride,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    ThemedToolPanel(
                        title = "Compact Dock Controls",
                        subtitle = "CAPSULE · ROUNDED · RING · DOT",
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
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
                                    title = "Compact spatial rail",
                                    selected = true,
                                    onClick = {},
                                )
                                ThemedRadioRow(
                                    title = "Auto-hide dock bar",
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
                    ThemedToolPanel(
                        title = "Disabled States",
                        subtitle = "Compact Chrome Contrast",
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ThemedSwitch(checked = true, onCheckedChange = {}, enabled = false)
                                ThemedSwitch(checked = false, onCheckedChange = {}, enabled = false)
                                ThemedCheckbox(checked = true, onCheckedChange = {}, enabled = false)
                                ThemedCheckbox(checked = false, onCheckedChange = {}, enabled = false)
                            }
                            SkinSlider(
                                value = 0.35f,
                                onValueChange = {},
                                enabled = false,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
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
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpCompactDockShellHighContrastDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompactDockShellFixture(
                isWide = false,
                light = false,
                highContrastOverride = true,
            )
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpCompactDockShellHighContrastLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompactDockShellFixture(
                isWide = false,
                light = true,
                highContrastOverride = true,
            )
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpCompactDockShellFontScale200() {
        RuntimeEnvironment.setFontScale(2.0f)
        try {
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                CompactDockShellFixture(
                    isWide = false,
                    light = false,
                    fontScale = 2.0f,
                )
            }
            captureRootSnapshot(fontScale = 2.0f)
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpCompactDockShellRtl() {
        RuntimeEnvironment.setQualifiers("ldrtl-w360dp-h800dp")
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompactDockShellFixture(
                isWide = false,
                light = false,
                layoutDirection = LayoutDirection.Rtl,
            )
        }
        captureRootSnapshot(layoutDirection = LayoutDirection.Rtl)
    }

    @Test
    fun compactLandscape640dpCompactDockShellDark() {
        RuntimeEnvironment.setQualifiers("w640dp-h360dp-land")
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            CompactDockShellFixture(
                isWide = false,
                light = false,
                isCompactHeight = true,
            )
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpCompactDockControlGalleryDark() {
        renderCompactDockControlGallery(light = false)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpCompactDockControlGalleryLight() {
        renderCompactDockControlGallery(light = true)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpCompactDockControlGalleryHighContrastDark() {
        renderCompactDockControlGallery(light = false, highContrastOverride = true)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpCompactDockControlGalleryHighContrastLight() {
        renderCompactDockControlGallery(light = true, highContrastOverride = true)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpCompactDockLoginStripDark() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val previousLayout = app.host.layout.value
        val previousPalette = app.host.palette.value
        app.host.setLayout(LayoutPacks.COMPACT.key)
        app.host.setPalette(darkPalette.key)
        try {
            composeRule.mainClock.autoAdvance = false
            composeRule.setContent {
                CompactDockDeterministicFixture(light = false) {
                    LoginScreen(host = app.host)
                }
            }
            captureRootSnapshot()
        } finally {
            app.host.setLayout(previousLayout)
            app.host.setPalette(previousPalette)
        }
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
