package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.layout.LpLayoutModel
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Behavioral Robolectric Compose tests verifying the Stargate Command shell surfaces:
 * compact dock (`shell_stargate_dock`), 7-chevron telemetry strip (`stargate_chevron_strip`)
 * and chevron lock readout updates, wide rail (`shell_stargate_rail`) geometry parity, and
 * Stargate login header (`login_header_stargate`).
 */
@RunWith(RobolectricTestRunner::class)
class StargateCommandShellRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val stargatePack by lazy { LayoutPacks.byKey("stargate") }

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Composable
    private fun makeState(
        isWide: Boolean,
        selected: NavDestination,
        onSelect: (NavDestination) -> Unit,
    ): ShellChromeState = ShellChromeState(
        title = "Local Chat",
        subtitle = "Pegasus Gate · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        snack = SnackbarHostState(),
        host = testHost(),
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = onSelect,
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
    )

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactDock_rendersChevronStripAndUpdatesLockReadoutOnTabSelection() {
        var selected by mutableStateOf(NavDestination.CHAT)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_atlantis"),
                layout = stargatePack,
            ) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.STARGATE_COMMAND,
                    state = makeState(
                        isWide = false,
                        selected = selected,
                        onSelect = { selected = it },
                    ),
                ) {
                    Text("Stargate compact body")
                }
            }
        }

        // Compact phone layout shows bottom dock and hides wide side rail.
        val _ = composeRule.onNodeWithTag("shell_stargate_root").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_stargate_dock").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_stargate_rail").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("stargate_chevron_strip").assertIsDisplayed()

        // Initial chevron readout matches semantic 7-sector mapping for CHAT (Chevron 1 · COMMS).
        val initialSector = StargateChevronSector.forDestination(NavDestination.CHAT)
        val initialSectorUpper = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            .getString(initialSector.labelRes)
            .uppercase(java.util.Locale.getDefault())
        val _ = composeRule
            .onNodeWithText("CHV-0${initialSector.chevronNumber} · $initialSectorUpper // LOCKED")
            .assertIsDisplayed()
        val _ = composeRule
            .onNodeWithText("CHEVRON ${initialSector.chevronNumber} · $initialSectorUpper", substring = true)
            .assertIsDisplayed()

        // Selecting a different compact dock tab updates destination and chevron lock readout.
        val targetDestination = NavDestination.COMPACT_ITEMS.first { it != NavDestination.CHAT }
        val targetTab = composeRule.onNodeWithTag("nav_tab_${targetDestination.testTagKey}")
        val _ = targetTab.assertIsDisplayed()
        val tabBounds = targetTab.getUnclippedBoundsInRoot()
        assertTrue(
            "Compact Stargate tab height ${tabBounds.height} must be >= 48.dp",
            tabBounds.height >= 47.5.dp,
        )
        val _ = targetTab.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(targetDestination, selected)
        val updatedSector = StargateChevronSector.forDestination(targetDestination)
        val updatedSectorUpper = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            .getString(updatedSector.labelRes)
            .uppercase(java.util.Locale.getDefault())
        val _ = composeRule
            .onNodeWithText("CHV-0${updatedSector.chevronNumber} · $updatedSectorUpper // LOCKED")
            .assertIsDisplayed()
        val _ = composeRule
            .onNodeWithText("CHEVRON ${updatedSector.chevronNumber} · $updatedSectorUpper", substring = true)
            .assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun wideRail_matchesPackGeometryAndUpdatesChevronLockReadoutOnTabSelection() {
        var selected by mutableStateOf(NavDestination.CHAT)
        var observedState: ShellChromeState? = null

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("stargate_sg1"),
                layout = stargatePack,
            ) {
                val state = makeState(
                    isWide = true,
                    selected = selected,
                    onSelect = { selected = it },
                )
                observedState = state
                Box(Modifier.size(width = 1024.dp, height = 768.dp)) {
                    LinkpointNavChromeShell(
                        navChrome = NavChrome.STARGATE_COMMAND,
                        state = state,
                    ) {
                        Text("Stargate wide body")
                    }
                }
            }
        }

        val state = requireNotNull(observedState) { "Expected ShellChromeState for Stargate wide rail" }
        assertEquals(
            "STARGATE_COMMAND must resolve LpPackGeometry from LpLayoutModel",
            LpLayoutModel.geometryFor("stargate"),
            state.packGeometry,
        )

        // Wide layout shows side rail and hides compact bottom dock.
        val _ = composeRule.onNodeWithTag("shell_stargate_root").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("shell_stargate_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("shell_stargate_dock").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("stargate_chevron_strip").assertIsDisplayed()

        // Rail width honors canonical bounds matching ResponsiveShellBreakpointsAndFocusRobolectricTest.
        val railBounds = composeRule.onNodeWithTag("shell_stargate_rail").getUnclippedBoundsInRoot()
        assertTrue(
            "Stargate rail width ${railBounds.width} must be >= $SHELL_PACK_RAIL_MIN_WIDTH",
            railBounds.width >= SHELL_PACK_RAIL_MIN_WIDTH - 0.5.dp,
        )
        assertTrue(
            "Stargate rail width ${railBounds.width} must be <= $SHELL_ADAPTIVE_RAIL_MAX_WIDTH",
            railBounds.width <= SHELL_ADAPTIVE_RAIL_MAX_WIDTH + 0.5.dp,
        )

        // Wide Chat tab honors >= 48dp touch target.
        val chatBounds = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}").getUnclippedBoundsInRoot()
        assertTrue(
            "Stargate wide Chat tab height ${chatBounds.height} must be >= 48.dp",
            chatBounds.height >= 47.5.dp,
        )

        // Selecting Inventory on the rail updates destination and chevron lock readout.
        val targetDestination = NavDestination.INVENTORY
        val _ = composeRule
            .onNodeWithTag("nav_tab_${targetDestination.testTagKey}")
            .performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertEquals(targetDestination, selected)
        val updatedSector = StargateChevronSector.forDestination(targetDestination)
        val updatedSectorUpper = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
            .getString(updatedSector.labelRes)
            .uppercase(java.util.Locale.getDefault())
        val _ = composeRule
            .onNodeWithText("CHV-0${updatedSector.chevronNumber} · $updatedSectorUpper // LOCKED")
            .assertIsDisplayed()
    }

    @Test
    fun loginScreen_rendersStargateChevronHeaderWhenStargatePackActive() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.setLayout("stargate")
        app.host.setPalette("stargate_atlantis")

        composeRule.setContent {
            LinkpointApp(app.host)
        }

        val _ = composeRule.onNodeWithTag("login_header_stargate").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("SGC DIALING CONSOLE // GRID LINK").assertIsDisplayed()
    }
}
