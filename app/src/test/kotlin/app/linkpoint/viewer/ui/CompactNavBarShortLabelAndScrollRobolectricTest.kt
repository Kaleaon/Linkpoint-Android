package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class CompactNavBarShortLabelAndScrollRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun testChromeState(
        app: TestLinkpointApp,
        snack: SnackbarHostState,
        layoutKey: String,
    ): ShellChromeState = ShellChromeState(
        title = "Chat",
        subtitle = "Connected",
        balance = "L$ 500",
        isWide = false,
        snack = snack,
        host = app.host,
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = NavDestination.CHAT,
        onSelectDestination = {},
        layout = LayoutPacks.byKey(layoutKey),
    )

    private fun verifyShellInventoryTab(
        layoutKey: String,
        expectedVisualLabel: String,
        expectedContentDescription: String?,
        expectOverflowEndCue: Boolean,
        shell: @Composable (ShellChromeState, @Composable () -> Unit) -> Unit,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val state = testChromeState(app = app, snack = snack, layoutKey = layoutKey)
            LinkpointTheme(palette = Palettes.ALL.first(), layout = state.layout) {
                shell(state) {
                    Box(Modifier.fillMaxSize()) { Text("Body") }
                }
            }
        }

        val inventoryNode = composeRule.onNodeWithTag("nav_tab_${NavDestination.INVENTORY.testTagKey}").fetchSemanticsNode()
        assertEquals(
            "Unexpected visual Inventory label for $layoutKey",
            listOf(expectedVisualLabel),
            inventoryNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
        )
        if (expectedContentDescription == null) {
            assertNull(
                "Expected no redundant ContentDescription for $layoutKey when full label is displayed",
                inventoryNode.config.getOrNull(SemanticsProperties.ContentDescription),
            )
        } else {
            assertEquals(
                "Expected full TalkBack ContentDescription for $layoutKey when short label is displayed",
                listOf(expectedContentDescription),
                inventoryNode.config.getOrNull(SemanticsProperties.ContentDescription),
            )
        }
        if (expectOverflowEndCue) {
            val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertIsDisplayed()
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp", fontScale = 1.0f)
    fun macAquaShell_at360dpDefaultFont_rendersShortInventoryLabelWithFullTalkBack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        verifyShellInventoryTab(
            layoutKey = "mac_aqua",
            expectedVisualLabel = app.getString(R.string.tab_inventory_rail),
            expectedContentDescription = app.getString(R.string.tab_inventory),
            expectOverflowEndCue = false,
            shell = { state, body -> MacAquaShell(state, body) },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp", fontScale = 1.0f)
    fun win95ClassicShell_at360dpDefaultFont_rendersShortInventoryLabelWithFullTalkBack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        verifyShellInventoryTab(
            layoutKey = "win95",
            expectedVisualLabel = app.getString(R.string.tab_inventory_rail),
            expectedContentDescription = app.getString(R.string.tab_inventory),
            expectOverflowEndCue = false,
            shell = { state, body -> Win95ClassicShell(state, body) },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp", fontScale = 1.0f)
    fun liquidGlassShell_at360dpDefaultFont_rendersShortInventoryLabelWithFullTalkBack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        verifyShellInventoryTab(
            layoutKey = "liquid_glass",
            expectedVisualLabel = app.getString(R.string.tab_inventory_rail),
            expectedContentDescription = app.getString(R.string.tab_inventory),
            expectOverflowEndCue = false,
            shell = { state, body -> LiquidGlassShell(state, body) },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp", fontScale = 1.0f)
    fun m3ExpressiveShell_at360dpDefaultFont_rendersShortInventoryLabelWithFullTalkBack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        verifyShellInventoryTab(
            layoutKey = "m3_expressive",
            expectedVisualLabel = app.getString(R.string.tab_inventory_rail),
            expectedContentDescription = app.getString(R.string.tab_inventory),
            expectOverflowEndCue = false,
            shell = { state, body -> M3ExpressiveShell(state, body) },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun m3ExpressiveShell_at360dpLargeFont13x_switchesToScrollableBarWithFullInventoryLabel() {
        RuntimeEnvironment.setFontScale(1.3f)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        verifyShellInventoryTab(
            layoutKey = "m3_expressive",
            expectedVisualLabel = app.getString(R.string.tab_inventory),
            expectedContentDescription = null,
            expectOverflowEndCue = true,
            shell = { state, body -> M3ExpressiveShell(state, body) },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp", fontScale = 1.0f)
    fun stargateCommandShell_at360dpDefaultFont_rendersUppercaseShortInventoryLabelWithFullTalkBack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        verifyShellInventoryTab(
            layoutKey = "stargate",
            expectedVisualLabel = app.getString(R.string.tab_inventory_rail).uppercase(),
            expectedContentDescription = app.getString(R.string.tab_inventory),
            expectOverflowEndCue = false,
            shell = { state, body -> StargateCommandShell(state, body) },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp", fontScale = 1.0f)
    fun brutalistShell_at360dpDefaultFont_rendersUppercaseShortInventoryLabelWithFullTalkBack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        verifyShellInventoryTab(
            layoutKey = "brutalist",
            expectedVisualLabel = app.getString(R.string.tab_inventory_rail).uppercase(),
            expectedContentDescription = app.getString(R.string.tab_inventory),
            expectOverflowEndCue = false,
            shell = { state, body -> BrutalistShell(state, body) },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp", fontScale = 1.0f)
    fun skeuomorphShell_at360dpDefaultFont_rendersShortInventoryLabelWithFullTalkBack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        verifyShellInventoryTab(
            layoutKey = "skeuomorph",
            expectedVisualLabel = app.getString(R.string.tab_inventory_rail),
            expectedContentDescription = app.getString(R.string.tab_inventory),
            expectOverflowEndCue = false,
            shell = { state, body -> SkeuomorphShell(state, body) },
        )
    }
}
