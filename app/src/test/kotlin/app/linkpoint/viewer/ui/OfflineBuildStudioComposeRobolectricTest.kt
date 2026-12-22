package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.login.Grid
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OfflineBuildStudioComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: TestLinkpointApp
    private lateinit var host: ViewerHost

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        host = app.host
        host.savedAccounts.value = emptyList()
    }

    @Test
    fun freshInstallWithZeroAccountsOpensOfflineBuildStudioFromLoginScreen() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                LoginScreen(host = host)
            }
        }

        val launchButton = composeRule.onNodeWithTag("login_offline_build_studio_button")
        val _ = launchButton.performScrollTo()
        val _ = launchButton.assertIsDisplayed()
        val _ = launchButton.assertHeightIsAtLeast(48.dp)
        val _ = launchButton.performClick()

        val _ = composeRule.onNodeWithTag("offline_hub_screen").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_hub_tab_build_studio").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("offline_build_studio_screen").assertIsDisplayed()
    }

    @Test
    fun offlineCompanionHubWithZeroAccountsAllowsBuildStudioAndShowsEmptyStateOnAccountTabs() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineCompanionHubScreen(
                    host = host,
                    currentGridKey = Grid.AGNI.key,
                    currentResidentName = "",
                    onConnectAndTeleport = { _, _ -> },
                )
            }
        }

        // Default CHAT_LOGS tab with zero accounts shows empty-account message
        val _ = composeRule.onNodeWithTag("offline_hub_no_accounts").assertIsDisplayed()
        // Switching to BUILD_STUDIO bypasses empty-account state
        val buildTab = composeRule.onNodeWithTag("offline_hub_tab_build_studio")
        val _ = buildTab.performScrollTo()
        val _ = buildTab.assertHeightIsAtLeast(48.dp)
        val _ = buildTab.performClick()
        val _ = composeRule.onNodeWithTag("offline_build_studio_screen").assertIsDisplayed()
    }

    @Test
    fun offlineBuildStudioCreatesEditsSnapsTexturesAndAlignsWithUndoRedo() {
        val state = OfflineBuildStudioState()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(state = state)
            }
        }

        val _ = composeRule.onNodeWithTag("offline_build_empty_scene").assertIsDisplayed()

        // Create two prims via UI
        val createButton = composeRule.onNodeWithTag("offline_build_create_prim_button")
        val _ = createButton.assertHeightIsAtLeast(48.dp)
        val _ = createButton.performClick()
        val _ = createButton.performClick()
        assertEquals(2, state.primsSnapshot().size)

        // Toggle grid snap in reused BuildStudioGridFrameBar
        val snapToggle = composeRule.onNodeWithTag("build_grid_snap_toggle")
        val _ = snapToggle.performScrollTo()
        val _ = snapToggle.performClick()
        assertTrue(state.gridSettings.snapEnabled)

        // Switch to Texture tab and apply Planar mapping + High shininess
        val textureTab = composeRule.onNodeWithTag("offline_build_tab_texture")
        val _ = textureTab.performScrollTo()
        val _ = textureTab.performClick()
        val _ = composeRule.onNodeWithTag("offline_build_texture_panel").assertIsDisplayed()

        val planarChip = composeRule.onNodeWithTag("offline_build_mapping_planar")
        val _ = planarChip.performScrollTo()
        val _ = planarChip.performClick()
        val highShinyChip = composeRule.onNodeWithTag("offline_build_shininess_high")
        val _ = highShinyChip.performScrollTo()
        val _ = highShinyChip.performClick()

        val primaryAfterTexture = state.primarySelectedPrim()!!
        assertEquals(FaceAppearance.TEX_GEN_PLANAR, primaryAfterTexture.textures!!.default.texGen)
        assertEquals(LegacyShininessOption.HIGH.wireValue, primaryAfterTexture.textures!!.default.shininess)

        // Select all prims, switch to Align tab, align MAX along X, then Undo & Redo
        val selectAllButton = composeRule.onNodeWithTag("offline_build_select_all_button")
        val _ = selectAllButton.performScrollTo()
        val _ = selectAllButton.performClick()
        assertEquals(2, state.selectedLocalIds.size)

        val primsBeforeAlign = state.primsSnapshot()
        val firstBeforeX = primsBeforeAlign[0].position.x
        val secondBeforeX = primsBeforeAlign[1].position.x
        assertTrue(firstBeforeX != secondBeforeX)

        val alignTab = composeRule.onNodeWithTag("offline_build_tab_align")
        val _ = alignTab.performScrollTo()
        val _ = alignTab.performClick()

        val maxEdgeButton = composeRule.onNodeWithTag("build_align_edge_max")
        val _ = maxEdgeButton.performScrollTo()
        val _ = maxEdgeButton.performClick()

        val alignedFirst = state.scene.get(primsBeforeAlign[0].localId)!!.position
        val alignedSecond = state.scene.get(primsBeforeAlign[1].localId)!!.position
        assertEquals(alignedSecond.x, alignedFirst.x, 1e-4f)

        // Undo button is now enabled and restores original position
        val undoButton = composeRule.onNodeWithTag("offline_build_undo_button")
        val _ = undoButton.performScrollTo()
        val _ = undoButton.assertIsEnabled()
        val _ = undoButton.performClick()

        val undoneFirst = state.scene.get(primsBeforeAlign[0].localId)!!.position
        assertEquals(Vec3(firstBeforeX, primsBeforeAlign[0].position.y, primsBeforeAlign[0].position.z), undoneFirst)

        // Redo button is now enabled and reapplies aligned position
        val redoButton = composeRule.onNodeWithTag("offline_build_redo_button")
        val _ = redoButton.performScrollTo()
        val _ = redoButton.assertIsEnabled()
        val _ = redoButton.performClick()

        val redoneFirst = state.scene.get(primsBeforeAlign[0].localId)!!.position
        assertEquals(alignedSecond.x, redoneFirst.x, 1e-4f)
        val _ = redoButton.assertIsNotEnabled()
    }
}
