package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.scene.BLANK_MATERIAL_ASSET_ID
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ViewerHostLocalTextureController
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class BuildStudioPbrOfflineComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: TestLinkpointApp
    private lateinit var host: ViewerHost

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        host = app.host
    }

    @Test
    fun offlineBuildStudioDisablesBaseMaterialBrowseOffersBlankMaterialAndKeepsTextureSlotBrowseEnabled() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(state = state)
            }
        }

        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_texture_mode_pbr").performScrollTo().performClick()

        // Base Material Browse is disabled offline because server inventory is unavailable.
        val baseBrowse = composeRule.onNodeWithTag("build_pbr_base_browse")
        val _ = baseBrowse.performScrollTo()
        val _ = baseBrowse.assertIsDisplayed()
        val _ = baseBrowse.assertIsNotEnabled()

        // One-tap Blank Material action is visible, meets 48dp touch height, and applies BLANK_MATERIAL_ASSET_ID.
        val blankMaterialBtn = composeRule.onNodeWithTag("build_pbr_blank_material")
        val _ = blankMaterialBtn.performScrollTo()
        val _ = blankMaterialBtn.assertIsDisplayed()
        val _ = blankMaterialBtn.assertHeightIsAtLeast(48.dp)
        val _ = blankMaterialBtn.assertIsEnabled()
        val _ = blankMaterialBtn.performClick()
        composeRule.waitForIdle()

        val updatedPrim = state.scene.get(prim.localId)!!
        assertTrue(updatedPrim.materialIds.isNotEmpty())
        assertEquals(BLANK_MATERIAL_ASSET_ID, updatedPrim.materialIds[0])

        // Applying a valid non-local material UUID transitions the face out of MaterialFaceState.BLANK
        // (editable == true) so PBR texture slot Browse buttons are unlocked offline.
        val validMaterialUuid = UUID.fromString("12345678-1234-4321-8123-123456789abc")
        val _ = composeRule.onNodeWithTag("build_pbr_base_manual_toggle").performScrollTo().performClick()
        val uuidField = composeRule.onNodeWithTag("build_pbr_base_uuid")
        val _ = uuidField.performScrollTo()
        uuidField.performTextClearance()
        uuidField.performTextInput(validMaterialUuid.toString())
        val _ = composeRule.onNodeWithTag("build_pbr_apply_material").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(validMaterialUuid, state.scene.get(prim.localId)!!.materialIds[0])

        // All four PBR texture slot Browse buttons remain enabled offline once a non-blank base material is set.
        for (slotBrowseTag in listOf(
            "build_pbr_tex_base_browse",
            "build_pbr_tex_mr_browse",
            "build_pbr_tex_normal_browse",
            "build_pbr_tex_emissive_browse",
        )) {
            val slotBrowse = composeRule.onNodeWithTag(slotBrowseTag)
            val _ = slotBrowse.performScrollTo()
            val _ = slotBrowse.assertIsEnabled()
        }

        // Tapping a PBR texture slot Browse button opens LocalTexturePickerSheet offline.
        val _ = composeRule.onNodeWithTag("build_pbr_tex_base_browse").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("local_texture_picker_sheet").assertIsDisplayed()
    }

    @Test
    fun offlineBuildStudioRejectsManualSyntheticLocalTextureUuidInBaseMaterialField() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()
        val syntheticUuid = LocalTextureRegistry.generateSyntheticUuid(42L, 1_700_000_000_000L)
        assertTrue(LocalTextureRegistry.isLocalTextureId(syntheticUuid))

        val statuses = mutableListOf<Pair<String, Boolean>>()
        val backend = OfflineSceneBuildBackend(state)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioPbrSection(
                        backend = backend,
                        liveObject = state.scene.get(prim.localId)!!,
                        faceIdx = 0,
                        faceCount = 6,
                        sceneVersion = state.revision,
                        capabilities = emptyMap(),
                        assetDisplayNames = emptyMap(),
                        onStatus = { msg, isError -> statuses += msg to isError },
                        onSceneVersionRefresh = { state.notifySceneVersionChanged() },
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("build_pbr_base_manual_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("build_pbr_base_uuid").performScrollTo().performTextInput(syntheticUuid.toString())
        val _ = composeRule.onNodeWithTag("build_pbr_apply_material").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertTrue(state.scene.get(prim.localId)!!.materialIds.isEmpty())
        assertTrue(
            statuses.any { (msg, isError) ->
                isError && msg == OfflineSceneBuildBackend.OFFLINE_LOCAL_TEXTURE_BASE_MATERIAL_ERROR_MESSAGE
            },
        )
    }

    @Test
    fun liveSessionKeepsBaseMaterialBrowseEnabledAndHidesOfflineBlankMaterialButton() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()
        val delegate = OfflineSceneBuildBackend(state)
        val liveBackend = object : BuildMutationBackend by delegate {
            override val isLiveSession: Boolean = true
            override val supportsServerInventory: Boolean = true
        }
        var pickedAssetType: Int? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioPbrSection(
                        backend = liveBackend,
                        liveObject = state.scene.get(prim.localId)!!,
                        faceIdx = 0,
                        faceCount = 6,
                        sceneVersion = state.revision,
                        capabilities = mapOf("ModifyMaterialParams" to "https://sim.example/cap"),
                        assetDisplayNames = emptyMap(),
                        onOpenAssetPicker = { assetType, _, _ -> pickedAssetType = assetType },
                        onStatus = { _, _ -> },
                        onSceneVersionRefresh = {},
                    )
                }
            }
        }

        // Offline-only Blank Material button is hidden when server inventory is available.
        assertEquals(0, composeRule.onAllNodesWithTag("build_pbr_blank_material").fetchSemanticsNodes().size)

        // Base Material Browse button is enabled and requests ASSET_MATERIAL.
        val baseBrowse = composeRule.onNodeWithTag("build_pbr_base_browse")
        val _ = baseBrowse.performScrollTo()
        val _ = baseBrowse.assertIsEnabled()
        val _ = baseBrowse.performClick()
        composeRule.waitForIdle()
        assertEquals(InventoryActionLogic.ASSET_MATERIAL, pickedAssetType)
    }

    @Test
    fun offlineAssetPickerHostRejectsNonTextureAssetTypesAndOpensSheetForTextures() {
        val store = ViewerHostLocalTextureController.createStudioLocalAssetStore(
            filesDir = app.filesDir,
            deviceTier = DeviceTier.STANDARD,
            localTextureCacheBytes = 4L * 1024L * 1024L,
        )
        var activeRequest by mutableStateOf<OfflineAssetPickerRequest?>(
            OfflineAssetPickerRequest(
                assetType = InventoryActionLogic.ASSET_MATERIAL,
                title = "Pick Material",
                onPicked = { _, _ -> },
            ),
        )
        var unsupportedError: String? = null
        var dismissedCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineAssetPickerHost(
                    request = activeRequest,
                    textureStore = store,
                    dependencies = LocalTexturePickerDependencies(),
                    onTexturePicked = { _, _ -> },
                    onUnsupportedAssetType = { unsupportedError = it },
                    onDismiss = {
                        dismissedCount++
                        activeRequest = null
                    },
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("local_texture_picker_sheet").fetchSemanticsNodes().size)
        assertNotNull(unsupportedError)
        assertEquals(
            app.getString(R.string.world_build_studio_offline_picker_textures_only),
            unsupportedError,
        )
        assertEquals(1, dismissedCount)
        assertNull(activeRequest)

        // Switching to ASSET_TEXTURE opens LocalTexturePickerSheet without reporting an error.
        unsupportedError = null
        activeRequest = OfflineAssetPickerRequest(
            assetType = InventoryActionLogic.ASSET_TEXTURE,
            title = "Pick Texture",
            onPicked = { _: UUID, _: String -> },
        )
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("local_texture_picker_sheet").assertIsDisplayed()
        assertNull(unsupportedError)
        assertFalse(dismissedCount > 1)
    }
}
