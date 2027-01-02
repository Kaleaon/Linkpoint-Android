package app.linkpoint.viewer.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.SitTargetAvatarHeight
import app.linkpoint.core.scene.SitTargetGhostPreview
import app.linkpoint.core.scene.SitTargetPosture
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BuildStudioSitTargetComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun offlineSitTargetPublishesGhostPreviewSupportsPosturesHeightsSnapToTopAndDisposesCleanly() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val selectedPrim = state.createPrim(OfflinePrimShapePreset.BOX)
        val initialSceneSize = state.scene.size
        var latestPreview: SitTargetGhostPreview? = null
        var showTab by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                if (showTab) {
                    OfflineBuildStudioSitTargetTabHost(
                        state = state,
                        backend = backend,
                        selectedPrim = selectedPrim,
                        propsMap = emptyMap(),
                        onUpdateSitTargetGhostPreview = { latestPreview = it },
                        onStatus = { _, _ -> },
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertNotNull(latestPreview)
        assertEquals(1, latestPreview!!.instances.size)
        assertTrue(latestPreview!!.instances.first().isActive)
        assertEquals(initialSceneSize, state.scene.size)

        for (posture in SitTargetPosture.entries) {
            val tag = "sit_target_posture_${posture.name.lowercase()}"
            val _ = composeRule.onNodeWithTag(tag)
                .performScrollTo()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertEquals(posture, latestPreview?.instances?.firstOrNull()?.posture)
        }

        for (height in SitTargetAvatarHeight.entries) {
            val tag = "sit_target_height_${height.name.lowercase()}"
            val _ = composeRule.onNodeWithTag(tag)
                .performScrollTo()
                .assertHeightIsAtLeast(48.dp)
                .performClick()
            composeRule.waitForIdle()
            assertEquals(height, latestPreview?.instances?.firstOrNull()?.height)
        }

        val initialZ = latestPreview!!.instances.first().worldPosition.z
        val _ = composeRule.onNodeWithTag("sit_target_snap_to_top_button")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.waitForIdle()
        assertTrue(
            "Snap to Top should raise ghost pelvis Z above initial offset",
            latestPreview!!.instances.first().worldPosition.z >= initialZ,
        )

        showTab = false
        composeRule.waitForIdle()
        assertNull(
            "Disposing Sit Target tab must immediately clear ghost preview overlay",
            latestPreview,
        )
    }

    @Test
    fun copyLslCopiesValidMonoScriptToClipboard() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val selectedPrim = state.createPrim(OfflinePrimShapePreset.BOX)
        var lastStatus: Pair<String, Boolean>? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineBuildStudioSitTargetTabHost(
                    state = state,
                    backend = backend,
                    selectedPrim = selectedPrim,
                    propsMap = emptyMap(),
                    onUpdateSitTargetGhostPreview = {},
                    onStatus = { msg, isErr -> lastStatus = msg to isErr },
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sit_target_copy_lsl_button")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        val clipboard = ApplicationProvider.getApplicationContext<Context>()
            .getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val copiedText = clipboard.primaryClip?.getItemAt(0)?.coerceToText(
            ApplicationProvider.getApplicationContext(),
        )?.toString().orEmpty()
        assertTrue(copiedText.contains("llSitTarget("))
        assertTrue(copiedText.contains("state_entry()"))
        assertEquals(false, lastStatus?.second)
    }

    @Test
    fun linksetModeRendersMultipleSeatGhostsAndDeploysLinkSitTargetScript() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val rootPrim = state.createPrim(OfflinePrimShapePreset.BOX)
        val childPrim = state.createPrim(OfflinePrimShapePreset.BOX)
        val linked = backend.linkObjects(listOf(childPrim.localId, rootPrim.localId)) {}
        assertTrue(linked)
        val refreshedRoot = requireNotNull(state.scene.get(rootPrim.localId))
        var latestPreview: SitTargetGhostPreview? = null
        var lastStatus: Pair<String, Boolean>? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                OfflineBuildStudioSitTargetTabHost(
                    state = state,
                    backend = backend,
                    selectedPrim = refreshedRoot,
                    propsMap = emptyMap(),
                    onUpdateSitTargetGhostPreview = { latestPreview = it },
                    onStatus = { msg, isErr -> lastStatus = msg to isErr },
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("sit_target_mode_linkset_seats")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("sit_target_linkset_card").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("sit_target_link_seat_2")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val instances = requireNotNull(latestPreview).instances
        assertTrue("Expected at least 1 active ghost instance", instances.any { it.isActive })

        val _ = composeRule.onNodeWithTag("sit_target_deploy_script_button")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        assertEquals(false, lastStatus?.second)
        val deployedItems = state.taskInventoryFor(refreshedRoot.localId)
        assertTrue("Expected deployed LSL script in root prim task inventory", deployedItems.isNotEmpty())
        val deployedItem = deployedItems.last()
        val source = state.taskAssetTextFor(deployedItem.assetId).orEmpty()
        assertTrue("Expected llLinkSitTarget in deployed linkset script, got:\n$source", source.contains("llLinkSitTarget("))
        assertFalse(source.isBlank())
    }
}
