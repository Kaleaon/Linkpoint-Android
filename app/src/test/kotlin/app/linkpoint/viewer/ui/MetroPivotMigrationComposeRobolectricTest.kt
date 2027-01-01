package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.Icon
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSegmentedOption
import app.linkpoint.viewer.ui.components.ThemedSegmentedSelector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Verifies that migrated tab/option strips render lowercase Metro [app.linkpoint.viewer.theme.SegStyle.PIVOT]
 * headers under [LayoutPacks.METRO] and preserve non-nested sibling close-button clicks in
 * [ThemedSegmentedSelector].
 */
@RunWith(RobolectricTestRunner::class)
class MetroPivotMigrationComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `eepEditorDialog renders lowercase Metro pivot tabs and switches active tab`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.METRO,
            ) {
                EepEditorDialog(
                    host = app.host,
                    onDismiss = {},
                    embeddedInSheet = true,
                )
            }
        }
        composeRule.waitForIdle()

        val skyTab = composeRule.onNodeWithTag("eep_tab_sky")
        val _ = skyTab.assertIsDisplayed().assertIsSelected().assertHeightIsAtLeast(48.dp)
        val skyText = skyTab.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
            ?.joinToString(" ") { it.text }
            .orEmpty()
        assertEquals(skyText.lowercase(), skyText)
        assertTrue("Expected non-empty lowercase Metro pivot label for sky tab, got '$skyText'", skyText.isNotBlank())

        val waterTab = composeRule.onNodeWithTag("eep_tab_water")
        val _ = waterTab.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = waterTab.performClick()
        composeRule.waitForIdle()
        val _ = waterTab.assertIsSelected()
    }

    @Test
    fun `worldInlineSubViewOverlay renders lowercase Metro pivot pill and preserves 48dp targets`() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.setContent {
            val selections by app.host.subViews.activeSubViews.collectAsStateWithLifecycle()
            val worldSubView = selections[ScreenSubViewRegistry.SCREEN_WORLD] ?: "cam"
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.METRO,
            ) {
                WorldInlineSubViewOverlayHost(
                    host = app.host,
                    worldSubView = worldSubView,
                    camMode = CameraMode.ORBIT,
                    onSnapFront = {},
                    onSelectOrbit = {},
                    onSelectMouselook = {},
                )
            }
        }
        composeRule.waitForIdle()

        val camTab = composeRule.onNodeWithTag("world_inline_subview_cam")
        val gfxTab = composeRule.onNodeWithTag("world_inline_subview_gfx")
        val _ = composeRule.onNodeWithTag("world_inline_subview_pill").assertIsDisplayed()
        val _ = camTab.assertIsDisplayed().assertIsSelected().assertHeightIsAtLeast(48.dp)
        val _ = gfxTab.assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        val camText = camTab.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
            ?.joinToString(" ") { it.text }
            .orEmpty()
        assertEquals(camText.lowercase(), camText)

        val _ = gfxTab.performClick()
        composeRule.waitForIdle()
        val _ = gfxTab.assertIsSelected()
    }

    @Test
    fun `offlineColladaExportDialog renders migrated segmented selectors with lowercase Metro labels`() {
        val primA = SimObject(localId = 1L, fullId = UUID.randomUUID())
        val primB = SimObject(localId = 2L, fullId = UUID.randomUUID())
        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.METRO,
            ) {
                OfflineColladaExportDialog(
                    allPrims = listOf(primA, primB),
                    selectedLocalIds = listOf(1L),
                    isExporting = false,
                    meshBytesProvider = { null },
                    sculptBytesProvider = { null },
                    decodedMeshProvider = { _, _ -> null },
                    decodedSculptProvider = { null },
                    baseMaterialProvider = { null },
                    materialOverridesProvider = { null },
                    localTextureExists = { false },
                    maxMeshInflatedBytes = 1024 * 1024,
                    maxSculptSourcePixels = 1024L * 1024L,
                    onDismiss = {},
                    onConfirmExport = { _, _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_build_collada_dialog").assertIsDisplayed()
        val allScope = composeRule.onNodeWithTag("offline_build_collada_scope_all").performScrollTo()
        val _ = allScope.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val allText = allScope.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text)
            ?.joinToString(" ") { it.text }
            .orEmpty()
        assertEquals(allText.lowercase(), allText)

        val _ = allScope.performClick()
        composeRule.waitForIdle()
        val _ = allScope.assertIsSelected()

        val lodZip = composeRule.onNodeWithTag("offline_build_collada_format_lod_zip").performScrollTo()
        val _ = lodZip.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        val _ = lodZip.assertIsSelected()

        val splitPolicy = composeRule.onNodeWithTag("offline_build_collada_policy_split").performScrollTo()
        val _ = splitPolicy.assertIsDisplayed().assertHeightIsAtLeast(48.dp).performClick()
        composeRule.waitForIdle()
        val _ = splitPolicy.assertIsSelected()
    }

    @Test
    fun `themedSegmentedSelector siblingAction fires close click without switching active tab`() {
        var activeThread by mutableStateOf("alice")
        var closedThread by mutableStateOf<String?>(null)
        val threads = listOf("alice" to "Alice Resident", "bob" to "Bob Resident")

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.METRO,
            ) {
                ThemedSegmentedSelector(
                    options = threads.map { (id, name) ->
                        ThemedSegmentedOption(
                            value = id,
                            label = name,
                            testTag = "im_thread_chip_$id",
                            siblingAction = {
                                ThemedIconButton(
                                    onClick = { closedThread = id },
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("im_thread_close_chip_$id"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Close,
                                        contentDescription = "Close $name",
                                    )
                                }
                            },
                        )
                    },
                    selectedValue = activeThread,
                    onSelect = { activeThread = it },
                    scrollable = true,
                    compact = true,
                )
            }
        }
        composeRule.waitForIdle()

        val aliceTab = composeRule.onNodeWithTag("im_thread_chip_alice")
        val _ = aliceTab.assertIsDisplayed().assertIsSelected().assertTextContains("alice resident")

        // Clicking Bob's sibling close button must close Bob without switching activeThread to Bob.
        val _ = composeRule.onNodeWithTag("im_thread_close_chip_bob").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals("bob", closedThread)
        assertEquals("alice", activeThread)

        // Clicking Bob's tab switches activeThread to Bob.
        val _ = composeRule.onNodeWithTag("im_thread_chip_bob").performClick()
        composeRule.waitForIdle()
        assertEquals("bob", activeThread)
    }
}
