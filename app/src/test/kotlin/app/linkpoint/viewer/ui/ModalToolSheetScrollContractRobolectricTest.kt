package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.tools.LovenseActiveSession
import app.linkpoint.core.tools.LovenseBridgeState
import app.linkpoint.core.tools.LovenseConfig
import app.linkpoint.core.tools.LovenseStatusSnapshot
import app.linkpoint.core.tools.LovenseToy
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying that modal tool sheets hosted in
 * [WorldModalToolSheet] (`isToolsMenu = false`) scroll cleanly on compact viewports without
 * vertical clipping, collapsed nodes, or nested scroll traps, and keep footer actions pinned.
 */
@OptIn(ExperimentalMaterial3Api::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ModalToolSheetScrollContractRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleLovenseConfig(): LovenseConfig = LovenseConfig(
        enabled = true,
        intensityCap = 16,
    )

    private fun sampleLovenseStatus(panicStopped: Boolean = false): LovenseStatusSnapshot = LovenseStatusSnapshot(
        enabled = true,
        state = if (panicStopped) LovenseBridgeState.PAUSED_PANIC else LovenseBridgeState.CONNECTED,
        toys = listOf(
            LovenseToy(id = "toy-1", name = "Lush 3", nickName = "Lush 3", status = 1, battery = 85),
            LovenseToy(id = "toy-2", name = "Hush 2", nickName = "Hush 2", status = 1, battery = 62),
            LovenseToy(id = "toy-3", name = "Domi 2", nickName = "Domi 2", status = 0, battery = 40),
        ),
        activeSessions = listOf(
            LovenseActiveSession(
                objectId = UUID.fromString("00000000-0000-0000-0000-000000000001"),
                objectName = "Club Dance Floor Controller",
                ownerId = UUID.fromString("00000000-0000-0000-0000-000000000101"),
                lastCommand = "Function(Vibrate:8, 10.0s)",
                lastCommandAtMs = 1_000L,
            ),
            LovenseActiveSession(
                objectId = UUID.fromString("00000000-0000-0000-0000-000000000002"),
                objectName = "Stage Rhythm HUD",
                ownerId = UUID.fromString("00000000-0000-0000-0000-000000000102"),
                lastCommand = "Preset(pulse, 5.0s)",
                lastCommandAtMs = 2_000L,
            ),
            LovenseActiveSession(
                objectId = UUID.fromString("00000000-0000-0000-0000-000000000003"),
                objectName = "Ambient Wave Relay",
                ownerId = UUID.fromString("00000000-0000-0000-0000-000000000103"),
                lastCommand = "Pattern(4;8;12, 6.0s)",
                lastCommandAtMs = 3_000L,
            ),
            LovenseActiveSession(
                objectId = UUID.fromString("00000000-0000-0000-0000-000000000004"),
                objectName = "DJ Booth Beat Sync",
                ownerId = UUID.fromString("00000000-0000-0000-0000-000000000104"),
                lastCommand = "Function(Vibrate:12, 8.0s)",
                lastCommandAtMs = 4_000L,
            ),
        ),
        panicStopped = panicStopped,
        intensityCap = 16,
    )

    @Composable
    private fun ModalToolSheetHarness(
        paneTitleText: String,
        fontScale: Float = 1.0f,
        content: @Composable () -> Unit,
    ) {
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = baseDensity.density, fontScale = fontScale),
        ) {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                val headerFocusRequester = remember { FocusRequester() }
                WorldModalToolSheet(
                    onDismissRequest = {},
                    isToolsMenu = false,
                    paneTitleText = paneTitleText,
                    sheetState = sheetState,
                    accentColor = MaterialTheme.colorScheme.primary,
                    closeTestTag = "world_tools_close_button",
                    playTransitionSound = false,
                    headerFocusRequester = headerFocusRequester,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                    ) {
                        content()
                    }
                }
            }
        }
    }

    private fun countVerticalScrollContainers(node: SemanticsNode): Int {
        val self = if (node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null) 1 else 0
        return self + node.children.sumOf { countVerticalScrollContainers(it) }
    }

    private fun assertNoCoreLayoutViolations(
        surfaceId: String,
        surfaceDisplayName: String,
        configName: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        fontScale: Float = 1.0f,
    ) {
        val violations = LayoutInvariantChecker.collectSurfaceViolations(
            composeRule = composeRule,
            surfaceId = surfaceId,
            surfaceDisplayName = surfaceDisplayName,
            configName = configName,
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            useDialogRootIfPresent = true,
            fontScale = fontScale,
        ).filter {
            it.rule == LayoutInvariantRule.VERTICAL_CLIPPING ||
                it.rule == LayoutInvariantRule.MIN_TOUCH_TARGET ||
                it.rule == LayoutInvariantRule.COLLAPSED_NODE
        }
        assertTrue(
            "Expected zero VERTICAL_CLIPPING/MIN_TOUCH_TARGET/COLLAPSED_NODE violations on $surfaceId ($configName), " +
                "got ${violations.size}:\n${violations.joinToString("\n") { it.formatMessage() }}",
            violations.isEmpty(),
        )
    }

    private fun assertLslBridgeSheetScrollContract(
        configName: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        fontScale: Float,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setLslBridgeEnabled(true)
        app.host.setLslBridgeFlightAssist(true)
        app.host.setLslBridgeMoveLock(true)

        composeRule.setContent {
            ModalToolSheetHarness(paneTitleText = "LSL Bridge", fontScale = fontScale) {
                LslBridgeControlSheet(
                    host = app.host,
                    onClose = {},
                    embeddedInSheet = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        composeRule.waitForIdle()

        val sheetNode = composeRule.onNodeWithTag("lsl_bridge_control_sheet", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(
            "LslBridgeControlSheet must expose exactly one vertical scroll container",
            1,
            countVerticalScrollContainers(sheetNode),
        )

        // Collapsed state invariants.
        assertNoCoreLayoutViolations(
            surfaceId = "lsl_bridge_sheet_collapsed",
            surfaceDisplayName = "LslBridgeControlSheet (collapsed)",
            configName = configName,
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            fontScale = fontScale,
        )

        // Scroll to and verify every control in the collapsed sheet.
        val _ = composeRule.onNodeWithTag("lsl_bridge_enable_toggle").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_bridge_flight_assist_toggle").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_bridge_movelock_toggle").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_bridge_movelock_autorelease_toggle").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lsl_bridge_reconnect_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        // Expand Setup Guide and verify expanded invariants and copy button reachability.
        val _ = composeRule.onNodeWithTag("lsl_bridge_setup_guide_toggle")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()

        assertNoCoreLayoutViolations(
            surfaceId = "lsl_bridge_sheet_expanded",
            surfaceDisplayName = "LslBridgeControlSheet (expanded)",
            configName = configName,
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            fontScale = fontScale,
        )

        val _ = composeRule.onNodeWithTag("lsl_bridge_copy_script_button")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }

    private fun assertLovenseSheetScrollAndPinnedFooterContract(
        configName: String,
        viewportWidthDp: Float,
        viewportHeightDp: Float,
        fontScale: Float,
    ) {
        var disabledClicked = false
        composeRule.setContent {
            ModalToolSheetHarness(paneTitleText = "Lovense Controls", fontScale = fontScale) {
                LovenseControlSheetContent(
                    config = sampleLovenseConfig(),
                    status = sampleLovenseStatus(panicStopped = true),
                    onPanicStop = {},
                    onResume = {},
                    onRevokeObject = {},
                    onDisable = { disabledClicked = true },
                    onClose = {},
                    embeddedInSheet = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        composeRule.waitForIdle()

        val sheetNode = composeRule.onNodeWithTag("lovense_control_sheet", useUnmergedTree = true).fetchSemanticsNode()
        assertEquals(
            "LovenseControlSheet must scroll toys and active objects in a single vertical container without nested LazyColumn",
            1,
            countVerticalScrollContainers(sheetNode),
        )

        assertNoCoreLayoutViolations(
            surfaceId = "lovense_control_sheet",
            surfaceDisplayName = "LovenseControlSheet",
            configName = configName,
            viewportWidthDp = viewportWidthDp,
            viewportHeightDp = viewportHeightDp,
            fontScale = fontScale,
        )

        // Panic stop and resume stay at the top of the body.
        val panicBounds = composeRule.onNodeWithTag("lovense_panic_stop_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getBoundsInRoot()
        val resumeBounds = composeRule.onNodeWithTag("lovense_resume_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getBoundsInRoot()
        assertTrue(
            "lovense_resume_button should appear below lovense_panic_stop_button",
            resumeBounds.top >= panicBounds.bottom,
        )

        // Disable Lovense button stays pinned in the footer and visible without scrolling past active objects.
        val disableBounds = composeRule.onNodeWithTag("lovense_disable_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getBoundsInRoot()
        assertTrue(
            "lovense_disable_button must remain pinned below panic stop in the footer",
            disableBounds.top > panicBounds.bottom,
        )
        val _ = composeRule.onNodeWithTag("lovense_disable_button").performClick()
        assertTrue("Clicking pinned lovense_disable_button must invoke onDisable", disabledClicked)
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun lslBridgeControlSheetPassesLayoutInvariantsAtLandscape640x360() {
        assertLslBridgeSheetScrollContract(
            configName = "phone_landscape_640x360_1x",
            viewportWidthDp = 640f,
            viewportHeightDp = 360f,
            fontScale = 1.0f,
        )
    }

    @Test
    fun lslBridgeControlSheetPassesLayoutInvariantsAtPortrait360x640FontScale2x() {
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-port")
        RuntimeEnvironment.setFontScale(2.0f)
        try {
            assertLslBridgeSheetScrollContract(
                configName = "phone_portrait_360x640_2x",
                viewportWidthDp = 360f,
                viewportHeightDp = 640f,
                fontScale = 2.0f,
            )
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun lovenseControlSheetPassesLayoutInvariantsAndPinsFooterAtLandscape640x360() {
        assertLovenseSheetScrollAndPinnedFooterContract(
            configName = "phone_landscape_640x360_1x",
            viewportWidthDp = 640f,
            viewportHeightDp = 360f,
            fontScale = 1.0f,
        )
    }

    @Test
    fun lovenseControlSheetPassesLayoutInvariantsAndPinsFooterAtPortrait360x640FontScale2x() {
        RuntimeEnvironment.setQualifiers("w360dp-h640dp-port")
        RuntimeEnvironment.setFontScale(2.0f)
        try {
            assertLovenseSheetScrollAndPinnedFooterContract(
                configName = "phone_portrait_360x640_2x",
                viewportWidthDp = 360f,
                viewportHeightDp = 640f,
                fontScale = 2.0f,
            )
        } finally {
            RuntimeEnvironment.setFontScale(1.0f)
        }
    }

    @Test
    fun lovenseControlSheetRendersCleanlyWhenEmbeddedInSettingsLazyColumn() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setLovenseEnabled(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    item(key = "settings_lovense_embedded") {
                        LovenseControlSheet(
                            host = app.host,
                            onClose = {},
                            embeddedInSheet = false,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("lovense_control_sheet").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lovense_panic_stop_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("lovense_disable_button").assertIsDisplayed()
    }
}
