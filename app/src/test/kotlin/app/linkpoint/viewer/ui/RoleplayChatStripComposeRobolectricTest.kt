package app.linkpoint.viewer.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RoleplayChatStripComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun icOocTogglePreservesSemanticsTouchTargetsAndAeroGlossAcrossLayoutPacks() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setRoleplayOocMode(false)

        val packs = listOf(
            LayoutPacks.FRUTIGER_AERO,
            LayoutPacks.POLISHED,
            LayoutPacks.PIP_BOY,
            LayoutPacks.ORBITAL,
            LayoutPacks.MAC_AQUA,
        )
        var activePack by mutableStateOf(packs.first())

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = activePack,
            ) {
                RoleplayChatStrip(
                    host = host,
                    onOpenPersonaStudio = {},
                    onRollDice = { _, _ -> },
                )
            }
        }

        for (pack in packs) {
            host.setRoleplayOocMode(false)
            activePack = pack
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("roleplay_ic_ooc_toggle").assertIsDisplayed()
            val icNode = composeRule.onNodeWithTag("roleplay_mode_ic")
            val oocNode = composeRule.onNodeWithTag("roleplay_mode_ooc")
            val _ = icNode.assertIsDisplayed().assertIsSelected()
            val _ = oocNode.assertIsDisplayed().assertIsNotSelected()

            assertEquals(
                "${pack.key} IC segment must expose Role.RadioButton",
                Role.RadioButton,
                icNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role),
            )
            assertEquals(
                "${pack.key} OOC segment must expose Role.RadioButton",
                Role.RadioButton,
                oocNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role),
            )

            val icBounds = icNode.getUnclippedBoundsInRoot()
            val oocBounds = oocNode.getUnclippedBoundsInRoot()
            assertTrue("${pack.key} IC segment height (${icBounds.height}) must be >= 48dp", icBounds.height >= 48.dp)
            assertTrue("${pack.key} OOC segment height (${oocBounds.height}) must be >= 48dp", oocBounds.height >= 48.dp)

            val icElementsInitial = modifierElementSimpleNames(icNode.fetchSemanticsNode())
            val oocElementsInitial = modifierElementSimpleNames(oocNode.fetchSemanticsNode())
            if (pack == LayoutPacks.FRUTIGER_AERO) {
                assertTrue(
                    "FRUTIGER_AERO active IC segment must apply frutigerAeroGloss",
                    icElementsInitial.contains("ThemedFrutigerAeroGlossElement"),
                )
                assertFalse(
                    "FRUTIGER_AERO active IC segment must not paint an opaque BackgroundElement",
                    icElementsInitial.contains("BackgroundElement"),
                )
                assertFalse(
                    "FRUTIGER_AERO inactive OOC segment must stay transparent so outer gloss shows through",
                    oocElementsInitial.contains("BackgroundElement"),
                )
                assertFalse(
                    "FRUTIGER_AERO inactive OOC segment must not apply active segment gloss",
                    oocElementsInitial.contains("ThemedFrutigerAeroGlossElement"),
                )
            } else {
                assertFalse(
                    "${pack.key} IC segment must not apply Frutiger Aero gloss",
                    icElementsInitial.contains("ThemedFrutigerAeroGlossElement"),
                )
                assertFalse(
                    "${pack.key} OOC segment must not apply Frutiger Aero gloss",
                    oocElementsInitial.contains("ThemedFrutigerAeroGlossElement"),
                )
            }

            val _ = oocNode.performClick()
            composeRule.waitForIdle()
            assertTrue("${pack.key} clicking OOC must enable roleplayOocMode", host.roleplayOocMode.value)
            val _ = icNode.assertIsNotSelected()
            val _ = oocNode.assertIsSelected()

            if (pack == LayoutPacks.FRUTIGER_AERO) {
                val icElementsAfter = modifierElementSimpleNames(icNode.fetchSemanticsNode())
                val oocElementsAfter = modifierElementSimpleNames(oocNode.fetchSemanticsNode())
                assertTrue(
                    "FRUTIGER_AERO active OOC segment must apply frutigerAeroGloss",
                    oocElementsAfter.contains("ThemedFrutigerAeroGlossElement"),
                )
                assertFalse(
                    "FRUTIGER_AERO active OOC segment must not paint an opaque BackgroundElement",
                    oocElementsAfter.contains("BackgroundElement"),
                )
                assertFalse(
                    "FRUTIGER_AERO inactive IC segment must stay transparent so outer gloss shows through",
                    icElementsAfter.contains("BackgroundElement"),
                )
                assertFalse(
                    "FRUTIGER_AERO inactive IC segment must not apply active segment gloss",
                    icElementsAfter.contains("ThemedFrutigerAeroGlossElement"),
                )
            }

            val _ = icNode.performClick()
            composeRule.waitForIdle()
            assertFalse("${pack.key} clicking IC must disable roleplayOocMode", host.roleplayOocMode.value)
            val _ = icNode.assertIsSelected()
            val _ = oocNode.assertIsNotSelected()
        }
    }

    @Test
    fun frutigerAeroInactiveSegmentStaysTransparentWhenGlassEffectsDisabled() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.setRoleplayOocMode(false)

        composeRule.setContent {
            CompositionLocalProvider(LocalGlassEffectsEnabled provides false) {
                LinkpointTheme(
                    palette = Palettes.ALL.first(),
                    layout = LayoutPacks.FRUTIGER_AERO,
                ) {
                    RoleplayChatStrip(
                        host = host,
                        onOpenPersonaStudio = {},
                        onRollDice = { _, _ -> },
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val icNode = composeRule.onNodeWithTag("roleplay_mode_ic")
        val oocNode = composeRule.onNodeWithTag("roleplay_mode_ooc")
        val _ = icNode.assertIsSelected()
        val _ = oocNode.assertIsNotSelected()

        val oocElements = modifierElementSimpleNames(oocNode.fetchSemanticsNode())
        assertFalse(
            "FRUTIGER_AERO inactive OOC segment must not paint an opaque BackgroundElement when glass effects are disabled",
            oocElements.contains("BackgroundElement"),
        )

        val _ = oocNode.performClick()
        composeRule.waitForIdle()
        assertTrue("Clicking OOC must update host.roleplayOocMode when glass effects are disabled", host.roleplayOocMode.value)
        val _ = oocNode.assertIsSelected()
        val _ = icNode.assertIsNotSelected()
    }

    private fun modifierElementSimpleNames(node: SemanticsNode): Set<String> {
        val names = mutableSetOf<String>()
        node.layoutInfo.getModifierInfo().forEach { info ->
            info.modifier.foldIn(Unit) { _, element ->
                val _ = names.add(element.javaClass.simpleName)
            }
        }
        return names
    }
}
