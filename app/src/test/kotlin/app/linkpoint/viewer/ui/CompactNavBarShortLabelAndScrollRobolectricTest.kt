package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import app.linkpoint.viewer.uistate.R as UiStateR

@RunWith(RobolectricTestRunner::class)
class CompactNavBarShortLabelAndScrollRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
            expectedVisualLabel = app.getString(UiStateR.string.tab_inventory_compact),
            expectedContentDescription = app.getString(UiStateR.string.tab_inventory),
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
            expectedVisualLabel = app.getString(UiStateR.string.tab_inventory_compact),
            expectedContentDescription = app.getString(UiStateR.string.tab_inventory),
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
            expectedVisualLabel = app.getString(UiStateR.string.tab_inventory),
            expectedContentDescription = null,
            expectOverflowEndCue = true,
            shell = { state, body -> LiquidGlassShell(state, body) },
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp", fontScale = 1.0f)
    fun m3ExpressiveShell_at360dpDefaultFont_rendersShortInventoryLabelWithFullTalkBack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        verifyShellInventoryTab(
            layoutKey = "m3_expressive",
            expectedVisualLabel = app.getString(UiStateR.string.tab_inventory_compact),
            expectedContentDescription = app.getString(UiStateR.string.tab_inventory),
            expectOverflowEndCue = false,
            shell = { state, body -> M3ExpressiveShell(state, body) },
        )
        composeRule.onNodeWithTag("adaptive_nav_overflow_start").assertDoesNotExist()
        composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertDoesNotExist()
        NavDestination.COMPACT_ITEMS.forEach { dest ->
            val tab = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
            val _ = tab.assertIsDisplayed()
            val bounds = tab.getBoundsInRoot()
            assertTrue(
                "Expected ${dest.testTagKey} touch target width >= 48dp, got ${bounds.width}",
                bounds.width >= 48.dp,
            )
            assertTrue(
                "Expected ${dest.testTagKey} touch target height >= 48dp, got ${bounds.height}",
                bounds.height >= 48.dp,
            )
        }
    }

    private fun extractClipShapes(layoutInfo: LayoutInfo): List<Shape> = layoutInfo.getModifierInfo().mapNotNull { info ->
        val modifier = info.modifier
        val fields = generateSequence<Class<*>>(modifier.javaClass) { it.superclass }
            .flatMap { it.declaredFields.asSequence() }
            .toList()
        val clipField = fields.firstOrNull {
            it.name == "clip" &&
                (it.type == Boolean::class.javaPrimitiveType || it.type == Boolean::class.javaObjectType)
        } ?: return@mapNotNull null
        clipField.isAccessible = true
        if (clipField.get(modifier) != true) return@mapNotNull null
        val shapeField = fields.firstOrNull { it.name == "shape" } ?: return@mapNotNull null
        shapeField.isAccessible = true
        shapeField.get(modifier) as? Shape
    }

    private fun directChildLayoutInfos(layoutInfo: LayoutInfo): List<LayoutInfo> {
        val childrenMethod = layoutInfo.javaClass.methods.firstOrNull {
            (it.name == "getChildren" || it.name.startsWith("getChildren\$")) && it.parameterCount == 0
        } ?: return emptyList()
        val raw = childrenMethod.invoke(layoutInfo) as? List<*> ?: return emptyList()
        return raw.filterIsInstance<LayoutInfo>()
    }

    private fun verifyM3ExpressiveScrollableTabClipShapes(fontScale: Float) {
        RuntimeEnvironment.setFontScale(fontScale)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var capturedLook: ResolvedLook? = null
        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val state = testChromeState(app = app, snack = snack, layoutKey = "m3_expressive")
            LinkpointTheme(palette = Palettes.ALL.first(), layout = state.layout) {
                capturedLook = LocalLinkpointLook.current
                M3ExpressiveShell(state) {
                    Box(Modifier.fillMaxSize()) { Text("Body") }
                }
            }
        }
        composeRule.waitForIdle()

        val look = requireNotNull(capturedLook)
        val expectedOuterShape = look.cardShape
        val expectedInnerPillShape = RoundedCornerShape(999.dp)
        assertEquals(RoundedCornerShape(16.dp), expectedOuterShape)
        assertEquals(expectedInnerPillShape, look.navIndicatorShape)
        assertNotEquals(expectedInnerPillShape, expectedOuterShape)

        val _ = composeRule.onNodeWithTag("adaptive_nav_overflow_end").assertIsDisplayed()

        // Verify both the selected first tab (Chat) and a longer label tab (Inventory).
        val tabsToCheck = listOf(
            NavDestination.CHAT to app.getString(UiStateR.string.tab_chat),
            NavDestination.INVENTORY to app.getString(UiStateR.string.tab_inventory),
        )
        tabsToCheck.forEach { (dest, expectedLabel) ->
            val tabInteraction = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
            val tabNode = tabInteraction.fetchSemanticsNode()
            assertEquals(
                "Expected full tab label for ${dest.testTagKey} at fontScale=$fontScale",
                listOf(expectedLabel),
                tabNode.config.getOrNull(SemanticsProperties.Text)?.map { it.text },
            )

            // Outer tab Column must clip with bounded look.cardShape (16.dp), never the 999.dp pill.
            val outerClipShapes = extractClipShapes(tabNode.layoutInfo)
            assertTrue(
                "Expected outer nav_tab_${dest.testTagKey} at fontScale=$fontScale to clip with $expectedOuterShape, got $outerClipShapes",
                expectedOuterShape in outerClipShapes,
            )
            assertFalse(
                "Outer nav_tab_${dest.testTagKey} at fontScale=$fontScale must not clip with pill shape $expectedInnerPillShape, got $outerClipShapes",
                expectedInnerPillShape in outerClipShapes,
            )

            // Inner icon indicator Box must preserve RoundedCornerShape(999.dp).
            val childClipShapes = directChildLayoutInfos(tabNode.layoutInfo).flatMap(::extractClipShapes)
            assertTrue(
                "Expected inner icon indicator of nav_tab_${dest.testTagKey} at fontScale=$fontScale to preserve $expectedInnerPillShape, got $childClipShapes",
                expectedInnerPillShape in childClipShapes,
            )
        }

        // Verify the initially visible active tab (Chat) is rendered unclipped vertically and horizontally.
        val chatInteraction = composeRule.onNodeWithTag("nav_tab_${NavDestination.CHAT.testTagKey}")
        val _ = chatInteraction.assertIsDisplayed()
        val bounds = chatInteraction.getBoundsInRoot()
        val unclipped = chatInteraction.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Chat tab width to remain unclipped at fontScale=$fontScale (bounds=${bounds.width}, unclipped=${unclipped.width})",
            bounds.width >= unclipped.width - 1.dp,
        )
        assertTrue(
            "Expected Chat tab height to remain unclipped at fontScale=$fontScale (bounds=${bounds.height}, unclipped=${unclipped.height})",
            bounds.height >= unclipped.height - 1.dp,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun m3ExpressiveShell_at360dpLargeFont13x_switchesToScrollableBarWithFullInventoryLabel() {
        RuntimeEnvironment.setFontScale(1.3f)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        verifyShellInventoryTab(
            layoutKey = "m3_expressive",
            expectedVisualLabel = app.getString(UiStateR.string.tab_inventory),
            expectedContentDescription = null,
            expectOverflowEndCue = true,
            shell = { state, body -> M3ExpressiveShell(state, body) },
        )
        val unclippedVisibleCount = NavDestination.COMPACT_ITEMS.count { dest ->
            val tab = composeRule.onNodeWithTag("nav_tab_${dest.testTagKey}")
            val bounds = tab.getBoundsInRoot()
            val unclipped = tab.getUnclippedBoundsInRoot()
            bounds.width >= unclipped.width - 1.dp &&
                bounds.width >= 48.dp &&
                bounds.height >= 48.dp
        }
        assertTrue(
            "Expected at least 4 unclipped tabs in M3Expressive scrolling fallback at 360dp 1.3x, got $unclippedVisibleCount",
            unclippedVisibleCount >= 4,
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun m3ExpressiveShell_at360dpFontScale135x_usesBoundedTabContainerShapeAndPreservesPillIndicator() {
        verifyM3ExpressiveScrollableTabClipShapes(fontScale = 1.35f)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun m3ExpressiveShell_at360dpFontScale16x_usesBoundedTabContainerShapeAndPreservesPillIndicator() {
        verifyM3ExpressiveScrollableTabClipShapes(fontScale = 1.6f)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp", fontScale = 1.0f)
    fun stargateCommandShell_at360dpDefaultFont_rendersUppercaseShortInventoryLabelWithFullTalkBack() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        verifyShellInventoryTab(
            layoutKey = "stargate",
            expectedVisualLabel = app.getString(UiStateR.string.tab_inventory_compact).uppercase(),
            expectedContentDescription = app.getString(UiStateR.string.tab_inventory),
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
            expectedVisualLabel = app.getString(UiStateR.string.tab_inventory_compact).uppercase(),
            expectedContentDescription = app.getString(UiStateR.string.tab_inventory),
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
            expectedVisualLabel = app.getString(UiStateR.string.tab_inventory_compact),
            expectedContentDescription = app.getString(UiStateR.string.tab_inventory),
            expectOverflowEndCue = false,
            shell = { state, body -> SkeuomorphShell(state, body) },
        )
    }
}
