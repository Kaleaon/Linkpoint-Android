package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.Bevel3DFrameElement
import app.linkpoint.viewer.ui.components.NotecardFindReplaceBar
import app.linkpoint.viewer.ui.components.RoundedTactileBevelElement
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SkeuomorphInlineInputWellsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun lightPalette() = Palettes.ALL.first { it.light }

    private fun darkPalette() = Palettes.ALL.first { !it.light }

    private fun collectModifiers(node: SemanticsNode): List<Modifier> = node.layoutInfo
        .getModifierInfo()
        .map { it.modifier }

    private fun hasDrawWithContentElement(node: SemanticsNode): Boolean = collectModifiers(node)
        .any { it.javaClass.simpleName.contains("DrawWithContent", ignoreCase = true) }

    @Suppress("UNCHECKED_CAST")
    private fun setSessionInventory(session: ViewerSession, state: InventoryState) {
        val field = ViewerSession::class.java.getDeclaredField("_inventory").apply {
            isAccessible = true
        }
        (field.get(session) as MutableStateFlow<InventoryState>).value = state
    }

    @Test
    fun worldChatBarUsesRecessedSkeuomorphWellHighContrastRimAndNonBevelTransparency() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activePack by mutableStateOf(LayoutPacks.SKEUOMORPH)
        var isLight by mutableStateOf(true)
        var highContrast by mutableStateOf(false)

        composeRule.setContent {
            val palette = if (isLight) lightPalette() else darkPalette()
            LinkpointTheme(
                palette = palette,
                layout = activePack,
                highContrastOverride = highContrast,
            ) {
                WorldChatBar(
                    host = app.host,
                    focusRequester = remember { FocusRequester() },
                    onOpenFullChat = {},
                )
            }
        }

        for (lightMode in listOf(true, false)) {
            composeRule.runOnIdle {
                activePack = LayoutPacks.SKEUOMORPH
                isLight = lightMode
                highContrast = false
            }
            composeRule.waitForIdle()

            val wellNode = composeRule.onNodeWithTag("world_chat_input_well", useUnmergedTree = true)
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val modifiers = collectModifiers(wellNode)
            val bevel = modifiers.filterIsInstance<RoundedTactileBevelElement>().single()
            assertFalse("WorldChatBar Skeuomorph well must be recessed (light=$lightMode)", bevel.raised)
            assertTrue("WorldChatBar Skeuomorph well must draw rim (light=$lightMode)", bevel.drawRim)
            assertTrue(
                "WorldChatBar Skeuomorph well must apply skeuomorphRecessedWellBrush (light=$lightMode)",
                hasDrawWithContentElement(wellNode),
            )
            val focusIdx = modifiers.indexOfFirst { it.javaClass.simpleName == "LinkpointFocusRingElement" }
            val bevelIdx = modifiers.indexOfFirst { it is RoundedTactileBevelElement }
            assertTrue("Focus ring must precede RoundedTactileBevelElement", focusIdx in 0 until bevelIdx)

            // High-contrast suppresses soft recessed gradient while keeping drawRim enabled for 2dp rim floor.
            composeRule.runOnIdle { highContrast = true }
            composeRule.waitForIdle()
            val hcWell = composeRule.onNodeWithTag("world_chat_input_well", useUnmergedTree = true).fetchSemanticsNode()
            val hcBevel = collectModifiers(hcWell).filterIsInstance<RoundedTactileBevelElement>().single()
            assertFalse(hcBevel.raised)
            assertTrue(hcBevel.drawRim)
            assertFalse(
                "WorldChatBar high-contrast Skeuomorph well must omit soft well brush",
                hasDrawWithContentElement(hcWell),
            )
        }

        // Win95 keeps sharp sunken retroInputWell bevel and testTag.
        composeRule.runOnIdle {
            highContrast = false
            activePack = LayoutPacks.WIN95
        }
        composeRule.waitForIdle()
        val win95Well = composeRule.onNodeWithTag("world_chat_input_well", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertTrue(collectModifiers(win95Well).filterIsInstance<Bevel3DFrameElement>().any { it.sunken })

        // Non-bevel themes preserve transparent input blending without attaching well tag.
        for (nonBevelPack in listOf(LayoutPacks.LIQUID_GLASS, LayoutPacks.PIP_BOY, LayoutPacks.POLISHED)) {
            composeRule.runOnIdle { activePack = nonBevelPack }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("world_chat_input_well").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("world_chat_input").assertIsDisplayed()
        }
    }

    @Test
    fun inventorySearchBarUsesRecessedSkeuomorphWellHighContrastRimAndWin95SunkenBevel() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val rootId = UUID.fromString("20000000-0000-4000-8000-000000000001")
        setSessionInventory(
            host.session,
            InventoryState(
                rootId = rootId,
                folders = linkedMapOf(rootId to InventoryFolder(rootId, null, "My Inventory", 8, 1)),
                items = emptyMap(),
                loaded = setOf(rootId),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_INVENTORY, "all")

        var activePack by mutableStateOf(LayoutPacks.SKEUOMORPH)
        var highContrast by mutableStateOf(false)
        var expectedPrimary = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(
                palette = lightPalette(),
                layout = activePack,
                highContrastOverride = highContrast,
            ) {
                expectedPrimary = MaterialTheme.colorScheme.primary
                InventoryScreen(host = host)
            }
        }

        composeRule.waitForIdle()
        val wellNode = composeRule.onNodeWithTag("inventory_search_input_well", useUnmergedTree = true)
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()
        val bevel = collectModifiers(wellNode).filterIsInstance<RoundedTactileBevelElement>().single()
        assertFalse(bevel.raised)
        assertTrue(bevel.drawRim)
        assertTrue(hasDrawWithContentElement(wellNode))

        // Active search query applies accent rim color.
        composeRule.onNodeWithTag("inventory_search_input").performTextReplacement("jacket")
        composeRule.waitForIdle()
        val accentWell = composeRule.onNodeWithTag("inventory_search_input_well", useUnmergedTree = true)
            .fetchSemanticsNode()
        assertEquals(
            expectedPrimary,
            collectModifiers(accentWell).filterIsInstance<RoundedTactileBevelElement>().single().rimColor,
        )

        // High-contrast mode omits well brush while preserving drawRim = true.
        composeRule.runOnIdle { highContrast = true }
        composeRule.waitForIdle()
        val hcWell = composeRule.onNodeWithTag("inventory_search_input_well", useUnmergedTree = true)
            .fetchSemanticsNode()
        assertTrue(collectModifiers(hcWell).filterIsInstance<RoundedTactileBevelElement>().single().drawRim)
        assertFalse(hasDrawWithContentElement(hcWell))

        // Win95 keeps sunken retroInputWell bevel and testTag.
        composeRule.runOnIdle {
            highContrast = false
            activePack = LayoutPacks.WIN95
        }
        composeRule.waitForIdle()
        val win95Well = composeRule.onNodeWithTag("inventory_search_input_well", useUnmergedTree = true)
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertTrue(collectModifiers(win95Well).filterIsInstance<Bevel3DFrameElement>().any { it.sunken })

        // Non-bevel theme omits well testTag while keeping search input displayed.
        composeRule.runOnIdle { activePack = LayoutPacks.POLISHED }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("inventory_search_input_well").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("inventory_search_input").assertIsDisplayed()
    }

    @Test
    fun notecardFindReplaceBarUsesSkeuomorphRecessedWellHighContrastRimAndWin95SunkenBevel() {
        var activePack by mutableStateOf(LayoutPacks.SKEUOMORPH)
        var highContrast by mutableStateOf(false)
        var query by mutableStateOf("hello")
        var expectedPrimary = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(
                palette = lightPalette(),
                layout = activePack,
                highContrastOverride = highContrast,
            ) {
                expectedPrimary = MaterialTheme.colorScheme.primary
                NotecardFindReplaceBar(
                    visible = true,
                    query = query,
                    onQueryChange = { query = it },
                    matchCase = false,
                    onToggleMatchCase = {},
                    activeMatchIndex = 0,
                    totalMatches = 1,
                    onPrevious = {},
                    onNext = {},
                    onClose = {},
                    testTagPrefix = "notecard",
                    showReplace = true,
                    replacement = "world",
                    onReplacementChange = {},
                    onReplace = {},
                    onReplaceAll = {},
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        composeRule.waitForIdle()
        val findWell = composeRule.onNodeWithTag("notecard_find_input_well")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()
        val replaceWell = composeRule.onNodeWithTag("notecard_replace_input_well")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()

        val findBevel = collectModifiers(findWell).filterIsInstance<RoundedTactileBevelElement>().single()
        assertFalse(findBevel.raised)
        assertTrue(findBevel.drawRim)
        assertEquals(expectedPrimary, findBevel.rimColor)
        assertTrue(hasDrawWithContentElement(findWell))

        val replaceBevel = collectModifiers(replaceWell).filterIsInstance<RoundedTactileBevelElement>().single()
        assertFalse(replaceBevel.raised)
        assertTrue(replaceBevel.drawRim)
        assertTrue(hasDrawWithContentElement(replaceWell))

        // Skeuomorph high contrast skips soft well brush while keeping drawRim enabled for 2dp rim floor.
        composeRule.runOnIdle { highContrast = true }
        composeRule.waitForIdle()
        val hcFindWell = composeRule.onNodeWithTag("notecard_find_input_well").fetchSemanticsNode()
        assertTrue(collectModifiers(hcFindWell).filterIsInstance<RoundedTactileBevelElement>().single().drawRim)
        assertFalse(hasDrawWithContentElement(hcFindWell))

        // Win95 keeps sharp sunken retroInputWell bevel and test tags.
        composeRule.runOnIdle {
            highContrast = false
            activePack = LayoutPacks.WIN95
        }
        composeRule.waitForIdle()
        val win95FindWell = composeRule.onNodeWithTag("notecard_find_input_well")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        val retroBevels = collectModifiers(win95FindWell).filterIsInstance<Bevel3DFrameElement>()
        assertTrue("Win95 notecard find well must have Bevel3DFrameElement", retroBevels.isNotEmpty())
        assertTrue("Win95 notecard find well bevel must be sunken", retroBevels.any { it.sunken })

        // Non-bevel theme omits well testTag and bevel modifiers.
        composeRule.runOnIdle { activePack = LayoutPacks.POLISHED }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("notecard_find_input_well").assertDoesNotExist()
        composeRule.onNodeWithTag("notecard_replace_input_well").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("notecard_find_input").assertIsDisplayed()
    }
}
