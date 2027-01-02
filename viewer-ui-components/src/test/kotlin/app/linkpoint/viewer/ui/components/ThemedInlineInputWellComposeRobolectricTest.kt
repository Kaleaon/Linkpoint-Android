package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.input.TextInputFocusController
import app.linkpoint.viewer.input.TextInputFocusLease
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThemedInlineInputWellComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun lightPalette() = Palettes.ALL.first { it.light }

    private fun darkPalette() = Palettes.ALL.first { !it.light }

    private fun collectModifiers(node: SemanticsNode): List<Modifier> = node.layoutInfo
        .getModifierInfo()
        .map { it.modifier }

    private fun collectRoundedBevels(node: SemanticsNode): List<RoundedTactileBevelElement> = collectModifiers(node)
        .filterIsInstance<RoundedTactileBevelElement>()

    private fun collectRetroBevels(node: SemanticsNode): List<Bevel3DFrameElement> = collectModifiers(node)
        .filterIsInstance<Bevel3DFrameElement>()

    private fun hasDrawWithContentElement(node: SemanticsNode): Boolean = collectModifiers(node)
        .any { it.javaClass.simpleName.contains("DrawWithContent", ignoreCase = true) }

    private fun resolveLook(
        palette: PaletteDef,
        pack: LayoutPack,
        highContrast: Boolean = false,
    ): ResolvedLook {
        val cs = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack, cs)
        return LookResolver.resolve(
            layout = pack,
            colorScheme = cs,
            extra = extra,
            highContrast = highContrast,
        )
    }

    private fun fakeWorldInput(): TextInputFocusController = object : TextInputFocusController {
        override val textInputFocused: Boolean = false
        override val textInputFocusedState: StateFlow<Boolean> = MutableStateFlow(false)
        override val activeTextInputFocusCount: Int = 0
        override fun acquireTextInputFocus(): TextInputFocusLease = object : TextInputFocusLease {
            override fun release() = Unit
            override fun close() = Unit
        }
    }

    @Test
    fun resolveThemedInlineInputWellSpecDispatchesAcrossThemeFamiliesAndHighContrast() {
        val light = lightPalette()
        val dark = darkPalette()

        val win95Spec = resolveThemedInlineInputWellSpec(
            look = resolveLook(light, LayoutPacks.WIN95),
            highContrast = false,
        )
        assertEquals(ThemedInlineInputWellTreatment.RETRO_SUNKEN, win95Spec.treatment)
        assertFalse(win95Spec.drawSkeuomorphRecessedWellBrush)
        assertFalse(win95Spec.drawSkeuomorphRim)
        assertTrue(win95Spec.applyTestTag)

        val winampSpec = resolveThemedInlineInputWellSpec(
            look = resolveLook(dark, LayoutPacks.WINAMP),
            highContrast = false,
        )
        assertEquals(ThemedInlineInputWellTreatment.RETRO_SUNKEN, winampSpec.treatment)
        assertTrue(winampSpec.applyTestTag)

        for (palette in listOf(light, dark)) {
            val skeuoSpec = resolveThemedInlineInputWellSpec(
                look = resolveLook(palette, LayoutPacks.SKEUOMORPH),
                highContrast = false,
            )
            assertEquals(ThemedInlineInputWellTreatment.SKEUOMORPH_RECESSED, skeuoSpec.treatment)
            assertTrue(skeuoSpec.drawSkeuomorphRecessedWellBrush)
            assertTrue(skeuoSpec.drawSkeuomorphRim)
            assertTrue(skeuoSpec.applyTestTag)

            val skeuoHcSpec = resolveThemedInlineInputWellSpec(
                look = resolveLook(palette, LayoutPacks.SKEUOMORPH, highContrast = true),
                highContrast = true,
            )
            assertEquals(ThemedInlineInputWellTreatment.SKEUOMORPH_RECESSED, skeuoHcSpec.treatment)
            assertFalse(skeuoHcSpec.drawSkeuomorphRecessedWellBrush)
            assertTrue(skeuoHcSpec.drawSkeuomorphRim)
            assertTrue(skeuoHcSpec.applyTestTag)
        }

        for (pack in listOf(LayoutPacks.POLISHED, LayoutPacks.LIQUID_GLASS, LayoutPacks.PIP_BOY)) {
            val nonBevelSpec = resolveThemedInlineInputWellSpec(
                look = resolveLook(light, pack),
                highContrast = false,
            )
            assertEquals(ThemedInlineInputWellTreatment.NON_BEVEL, nonBevelSpec.treatment)
            assertFalse(nonBevelSpec.drawSkeuomorphRecessedWellBrush)
            assertFalse(nonBevelSpec.drawSkeuomorphRim)
            assertFalse(nonBevelSpec.applyTestTag)
        }
    }

    @Test
    fun themedInlineInputWellAppliesRecessedBevelAndWellBrushInSkeuomorphAndSkipsBrushInHighContrast() {
        var isLight by mutableStateOf(true)
        var highContrast by mutableStateOf(false)
        var activeAccent by mutableStateOf(false)
        var expectedPrimary = Color.Unspecified

        composeRule.setContent {
            val palette = if (isLight) lightPalette() else darkPalette()
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.SKEUOMORPH,
                highContrastOverride = highContrast,
            ) {
                val cs = MaterialTheme.colorScheme
                expectedPrimary = cs.primary
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .themedInlineInputWell(
                            look = LocalLinkpointLook.current,
                            containerColor = cs.surfaceContainerLowest,
                            borderColor = if (activeAccent) cs.primary else cs.outlineVariant,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                            testTag = "probe_inline_input_well",
                        ),
                )
            }
        }

        for (lightMode in listOf(true, false)) {
            composeRule.runOnIdle {
                isLight = lightMode
                highContrast = false
                activeAccent = false
            }
            composeRule.waitForIdle()

            val wellNode = composeRule.onNodeWithTag("probe_inline_input_well")
                .assertIsDisplayed()
                .assertHeightIsAtLeast(48.dp)
                .fetchSemanticsNode()
            val bevels = collectRoundedBevels(wellNode)
            assertEquals("Expected one RoundedTactileBevelElement (light=$lightMode)", 1, bevels.size)
            assertFalse("Skeuomorph input well bevel must be recessed (light=$lightMode)", bevels.single().raised)
            assertTrue("Skeuomorph input well must draw rim (light=$lightMode)", bevels.single().drawRim)
            assertTrue(
                "Skeuomorph input well must apply skeuomorphRecessedWellBrush (light=$lightMode)",
                hasDrawWithContentElement(wellNode),
            )

            // Active query accent rim color propagates to RoundedTactileBevelElement.
            composeRule.runOnIdle { activeAccent = true }
            composeRule.waitForIdle()
            val accentNode = composeRule.onNodeWithTag("probe_inline_input_well").fetchSemanticsNode()
            assertEquals(expectedPrimary, collectRoundedBevels(accentNode).single().rimColor)

            // High-contrast mode omits soft recessed well brush while keeping drawRim enabled for 2dp floor.
            composeRule.runOnIdle { highContrast = true }
            composeRule.waitForIdle()
            val hcNode = composeRule.onNodeWithTag("probe_inline_input_well").fetchSemanticsNode()
            val hcBevel = collectRoundedBevels(hcNode).single()
            assertFalse(hcBevel.raised)
            assertTrue("High-contrast Skeuomorph input well must keep drawRim enabled", hcBevel.drawRim)
            assertFalse(
                "High-contrast Skeuomorph input well must omit soft well gradient brush (light=$lightMode)",
                hasDrawWithContentElement(hcNode),
            )
        }
    }

    @Test
    fun inlineTranscriptSearchBarUsesSkeuomorphRecessedWellWin95SunkenBevelAndNonBevelFallback() {
        var activePack by mutableStateOf(LayoutPacks.SKEUOMORPH)
        var highContrast by mutableStateOf(false)
        var query by mutableStateOf("Cordova")
        var expectedSecondary = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(
                palette = darkPalette(),
                layout = activePack,
                highContrastOverride = highContrast,
            ) {
                expectedSecondary = MaterialTheme.colorScheme.secondary
                InlineTranscriptSearchBar(
                    visible = true,
                    query = query,
                    onQueryChange = { query = it },
                    activeMatchIndex = 0,
                    totalMatches = 2,
                    onPrevious = {},
                    onNext = {},
                    onClose = {},
                    worldInput = fakeWorldInput(),
                    testTagPrefix = "local_chat",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        composeRule.waitForIdle()
        val searchWell = composeRule.onNodeWithTag("local_chat_search_input_well")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .fetchSemanticsNode()
        val skeuoBevel = collectRoundedBevels(searchWell).single()
        assertFalse(skeuoBevel.raised)
        assertTrue(skeuoBevel.drawRim)
        assertEquals(expectedSecondary, skeuoBevel.rimColor)
        assertTrue(hasDrawWithContentElement(searchWell))

        // Skeuomorph high contrast skips well brush and keeps rim enabled.
        composeRule.runOnIdle { highContrast = true }
        composeRule.waitForIdle()
        val hcSearchWell = composeRule.onNodeWithTag("local_chat_search_input_well").fetchSemanticsNode()
        assertTrue(collectRoundedBevels(hcSearchWell).single().drawRim)
        assertFalse(hasDrawWithContentElement(hcSearchWell))

        // Win95 keeps sharp sunken retroInputWell bevel and testTag.
        composeRule.runOnIdle {
            highContrast = false
            activePack = LayoutPacks.WIN95
        }
        composeRule.waitForIdle()
        val win95SearchWell = composeRule.onNodeWithTag("local_chat_search_input_well")
            .assertIsDisplayed()
            .fetchSemanticsNode()
        assertTrue(collectRetroBevels(win95SearchWell).any { it.sunken })

        // Liquid Glass non-bevel omits well testTag and bevel modifiers.
        composeRule.runOnIdle { activePack = LayoutPacks.LIQUID_GLASS }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("local_chat_search_input_well").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("local_chat_search_input").assertIsDisplayed()
    }

    @Test
    fun themedInlineInputWellAvoidsOpaqueFillWhenContainerColorIsNullInNonBevelThemes() {
        composeRule.setContent {
            LinkpointTheme(
                palette = lightPalette(),
                layout = LayoutPacks.LIQUID_GLASS,
            ) {
                Box(
                    modifier = Modifier
                        .testTag("transparent_probe_well")
                        .themedInlineInputWell(
                            look = LocalLinkpointLook.current,
                            containerColor = null,
                            borderColor = null,
                            testTag = "ignored_well_tag",
                        ),
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("ignored_well_tag").assertDoesNotExist()
        val node = composeRule.onNodeWithTag("transparent_probe_well").fetchSemanticsNode()
        val modifiers = collectModifiers(node)
        assertTrue(
            "Non-bevel well with null containerColor must not attach BackgroundElement",
            modifiers.none { it.javaClass.simpleName.contains("Background", ignoreCase = true) },
        )
        assertNotNull(node)
    }
}
