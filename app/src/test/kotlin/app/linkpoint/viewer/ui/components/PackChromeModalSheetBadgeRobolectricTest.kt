package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.PaletteFamily
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.PresetGroupHeaderStrip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Robolectric Compose tests verifying pack-native chrome across FLAT, CHAMFER,
 * CAP, and 0dp BOX layout packs for [ThemedDockedSheetSurface], [ThemedDialog],
 * [MasterAudioMuteButton], and [ThemedStatusBadge].
 */
@RunWith(RobolectricTestRunner::class)
class PackChromeModalSheetBadgeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val representativePackKeys = listOf(
        "firestorm", // FLAT rounded
        "pipboy", // CHAMFER
        "cyberpunk", // CHAMFER neon HUD
        "stargate", // CHAMFER (Stargate Command)
        "win95", // CAP
        "metro", // 0dp BOX
    )

    @Composable
    private fun WithPackTheme(packKey: String, content: @Composable () -> Unit) {
        LinkpointTheme(
            palette = Palettes.requireByKey("cyber_ice"),
            layout = LayoutPacks.byKey(packKey),
            content = content,
        )
    }

    @Test
    fun themedDockedSheetSurfaceRendersPaneTitleAndContentAcrossPackFamilies() {
        var activePack by mutableStateOf(representativePackKeys.first())

        composeRule.setContent {
            WithPackTheme(activePack) {
                ThemedDockedSheetSurface(
                    paneTitleText = "Docked Tool Sheet",
                    modifier = Modifier.testTag("test_docked_sheet"),
                ) {
                    Text("Sheet Body ($activePack)")
                }
            }
        }

        for (packKey in representativePackKeys) {
            activePack = packKey
            composeRule.waitForIdle()
            val _ = composeRule
                .onNodeWithTag("test_docked_sheet")
                .assertIsDisplayed()
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Docked Tool Sheet"))
            val _ = composeRule
                .onNodeWithText("Sheet Body ($packKey)")
                .assertIsDisplayed()
        }
    }

    @Test
    fun themedDialogRendersHeaderActionsAndDismissesAcrossPackFamilies() {
        var activePack by mutableStateOf(representativePackKeys.first())
        var dismissedCount = 0

        composeRule.setContent {
            WithPackTheme(activePack) {
                ThemedDialog(
                    title = "L$ Debit Permission",
                    subtitle = "High-risk script request",
                    onDismissRequest = { dismissedCount++ },
                    headerActions = {
                        ThemedStatusBadge(
                            label = "Pack $activePack",
                            modifier = Modifier.testTag("dialog_header_badge"),
                        )
                    },
                    modifier = Modifier.testTag("test_themed_dialog"),
                ) {
                    ThemedButton(
                        onClick = { dismissedCount++ },
                        modifier = Modifier.testTag("dialog_action_btn"),
                    ) {
                        Text("Deny")
                    }
                }
            }
        }

        for (packKey in representativePackKeys) {
            activePack = packKey
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("test_themed_dialog").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("dialog_header_badge").assertIsDisplayed()
            val _ = composeRule.onNodeWithText("L$ Debit Permission", substring = true, ignoreCase = true).assertIsDisplayed()
        }

        val _ = composeRule.onNodeWithTag("dialog_action_btn").performClick()
        composeRule.waitForIdle()
        assertTrue("Expected dialog action to trigger dismiss callback", dismissedCount >= 1)
    }

    @Test
    fun masterAudioMuteButtonAndStatusBadgeRenderAcrossAllPacks() {
        var activePack by mutableStateOf(representativePackKeys.first())
        var muted by mutableStateOf(false)

        composeRule.setContent {
            WithPackTheme(activePack) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    MasterAudioMuteButton(
                        muted = muted,
                        onToggle = { muted = !muted },
                        modifier = Modifier.testTag("test_master_mute"),
                    )
                    ThemedStatusBadge(
                        label = "Connected",
                        modifier = Modifier.testTag("test_status_badge"),
                    )
                }
            }
        }

        for (packKey in representativePackKeys) {
            activePack = packKey
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("test_master_mute").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("test_status_badge").assertIsDisplayed()
        }

        val _ = composeRule.onNodeWithTag("test_master_mute").performClick()
        composeRule.waitForIdle()
        assertTrue("Expected MasterAudioMuteButton click to toggle muted state", muted)
    }

    @Test
    fun cyberpunkToolPanelSectionHeaderHudChipAndSettingsGroupHeaderRenderCleanly() {
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("cyber_ice"),
                layout = LayoutPacks.CYBERPUNK,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ThemedToolPanel(
                        title = "Telemetry Panel",
                        subtitle = "Active scan",
                        modifier = Modifier.testTag("cyberpunk_tool_panel"),
                    ) {
                        ThemedSectionTitle(
                            title = "Signal Matrix",
                            modifier = Modifier.testTag("cyberpunk_section_title"),
                        )
                        ThemedHudChip(
                            label = "Scan",
                            active = false,
                            onClick = {},
                            modifier = Modifier.testTag("cyberpunk_inactive_chip"),
                        )
                    }
                    PresetGroupHeaderStrip(
                        family = PaletteFamily.TERMINAL_NEON,
                        count = 4,
                        modifier = Modifier.testTag("cyberpunk_settings_group_header"),
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("cyberpunk_tool_panel").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("TELEMETRY PANEL").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("cyberpunk_section_title").assertIsDisplayed()
        val _ = composeRule.onNodeWithText("SIGNAL MATRIX").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("cyberpunk_inactive_chip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("cyberpunk_settings_group_header").assertIsDisplayed()
        // Decorative telemetry marker "[//]" uses clearAndSetSemantics {} so screen readers do not announce it.
        composeRule.onNodeWithText("[//]").assertDoesNotExist()
    }

    @Test
    fun masterAudioMuteButtonUsesRetroBevelPolarityOnWinampAndWin95AndFlatBorderOnNonRetroPacks() {
        var activePack by mutableStateOf("winamp")
        var muted by mutableStateOf(false)

        composeRule.setContent {
            val paletteKey = when (activePack) {
                "winamp" -> "winamp_classic"
                "win95" -> "win95_classic"
                else -> "cyber_ice"
            }
            LinkpointTheme(
                palette = Palettes.byKey(paletteKey),
                layout = LayoutPacks.byKey(activePack),
            ) {
                MasterAudioMuteButton(
                    muted = muted,
                    onToggle = { muted = !muted },
                    modifier = Modifier.testTag("bevel_master_mute"),
                )
            }
        }

        for (retroPack in listOf("winamp", "win95")) {
            activePack = retroPack
            muted = false
            composeRule.waitForIdle()

            val raisedNode = composeRule.onNodeWithTag("bevel_master_mute", useUnmergedTree = true).fetchSemanticsNode()
            val raisedModifiers = raisedNode.layoutInfo.getModifierInfo().map { it.modifier }
            val raisedBevels = raisedModifiers.filterIsInstance<Bevel3DFrameElement>()
            assertEquals(
                "$retroPack unmuted MasterAudioMuteButton must attach one Bevel3DFrameElement",
                1,
                raisedBevels.size,
            )
            assertFalse(
                "$retroPack unmuted MasterAudioMuteButton must render raised bevel",
                raisedBevels.single().sunken,
            )
            assertTrue(
                "$retroPack MasterAudioMuteButton must not attach a flat border modifier",
                raisedModifiers.none { it.javaClass.simpleName.contains("Border") },
            )

            val _ = composeRule.onNodeWithTag("bevel_master_mute").performClick()
            composeRule.waitForIdle()
            assertTrue("$retroPack MasterAudioMuteButton click must toggle muted=true", muted)

            val sunkenNode = composeRule.onNodeWithTag("bevel_master_mute", useUnmergedTree = true).fetchSemanticsNode()
            val sunkenBevels = sunkenNode.layoutInfo
                .getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<Bevel3DFrameElement>()
            assertEquals(
                "$retroPack muted MasterAudioMuteButton must attach one Bevel3DFrameElement",
                1,
                sunkenBevels.size,
            )
            assertTrue(
                "$retroPack muted MasterAudioMuteButton must render sunken bevel",
                sunkenBevels.single().sunken,
            )
        }

        for (flatPack in listOf("firestorm", "metro", "cyberpunk")) {
            activePack = flatPack
            muted = false
            composeRule.waitForIdle()

            val node = composeRule.onNodeWithTag("bevel_master_mute", useUnmergedTree = true).fetchSemanticsNode()
            val modifiers = node.layoutInfo.getModifierInfo().map { it.modifier }
            assertTrue(
                "$flatPack MasterAudioMuteButton must not attach Bevel3DFrameElement",
                modifiers.none { it is Bevel3DFrameElement },
            )
            assertTrue(
                "$flatPack MasterAudioMuteButton must keep a flat border modifier",
                modifiers.any { it.javaClass.simpleName.contains("Border") },
            )
        }
    }

    @Test
    fun masterAudioMuteButtonUsesSkeuomorphTactileBevelAndFlipsRaisedOnPressAndMute() {
        var muted by mutableStateOf(false)
        var tonalFloating by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.requireByKey("cyber_ice"),
                layout = LayoutPacks.SKEUOMORPH,
            ) {
                MasterAudioMuteButton(
                    muted = muted,
                    onToggle = { muted = !muted },
                    tonalFloating = tonalFloating,
                    modifier = Modifier.testTag("skeuo_master_mute"),
                )
            }
        }

        for (floating in listOf(false, true)) {
            muted = false
            tonalFloating = floating
            composeRule.waitForIdle()

            val nodeInteraction = composeRule.onNodeWithTag("skeuo_master_mute")
            val bounds = nodeInteraction.getUnclippedBoundsInRoot()
            assertTrue("MasterAudioMuteButton width ${bounds.width} must be >= 48.dp (floating=$floating)", bounds.width >= 47.5.dp)
            assertTrue("MasterAudioMuteButton height ${bounds.height} must be >= 48.dp (floating=$floating)", bounds.height >= 47.5.dp)

            val idleModifiers = composeRule
                .onNodeWithTag("skeuo_master_mute", useUnmergedTree = true)
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
            val idleBevels = idleModifiers.filterIsInstance<RoundedTactileBevelElement>()
            assertEquals("Skeuomorph MasterAudioMuteButton must attach one RoundedTactileBevelElement (floating=$floating)", 1, idleBevels.size)
            assertTrue("Skeuomorph MasterAudioMuteButton must not attach Bevel3DFrameElement (floating=$floating)", idleModifiers.none { it is Bevel3DFrameElement })
            assertTrue("Skeuomorph MasterAudioMuteButton must not attach a flat Border modifier (floating=$floating)", idleModifiers.none { it.javaClass.simpleName.contains("Border") })
            assertTrue("Unmuted idle Skeuomorph MasterAudioMuteButton must be raised (floating=$floating)", idleBevels.single().raised)
            assertTrue("Skeuomorph MasterAudioMuteButton must enable drawRim (floating=$floating)", idleBevels.single().drawRim)
            assertNotNull("Skeuomorph MasterAudioMuteButton must set rimColor (floating=$floating)", idleBevels.single().rimColor)

            val _ = nodeInteraction.performTouchInput { down(center) }
            composeRule.waitForIdle()
            val pressedBevel = composeRule
                .onNodeWithTag("skeuo_master_mute", useUnmergedTree = true)
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertFalse("Pressed Skeuomorph MasterAudioMuteButton must depress (floating=$floating)", pressedBevel.raised)

            val _ = nodeInteraction.performTouchInput { up() }
            composeRule.waitForIdle()
            assertTrue("Releasing Skeuomorph MasterAudioMuteButton must toggle muted=true (floating=$floating)", muted)
            val mutedBevel = composeRule
                .onNodeWithTag("skeuo_master_mute", useUnmergedTree = true)
                .fetchSemanticsNode()
                .layoutInfo
                .getModifierInfo()
                .map { it.modifier }
                .filterIsInstance<RoundedTactileBevelElement>()
                .single()
            assertFalse("Muted Skeuomorph MasterAudioMuteButton must render sunken (floating=$floating)", mutedBevel.raised)
        }
    }
}
