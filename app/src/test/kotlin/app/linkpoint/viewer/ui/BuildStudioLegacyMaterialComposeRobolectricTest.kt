package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.BuildStudioExtendedFields
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BuildStudioLegacyMaterialComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var app: TestLinkpointApp
    private lateinit var host: ViewerHost

    private val normId = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val specId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext()
        host = app.host
    }

    @Test
    fun channelSwitchingConditionalControlsAndOfflineCommitWorkEndToEnd() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(state = state)
            }
        }

        // Open Texture tab
        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()

        // Channel selector + Copy/Paste Face are accessible and meet 48dp touch floor
        val _ = composeRule.onNodeWithTag("build_legacy_channel_diffuse").performScrollTo().assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("build_legacy_channel_bumpiness").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("build_legacy_channel_shininess").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("build_copy_face").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_paste_face").assertIsDisplayed()

        // Diffuse: Mask Cutoff slider is hidden until Alpha Masking is selected
        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_GLOW_OPACITY))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("build_legacy_alpha_mask_cutoff").fetchSemanticsNodes().size)
        val _ = composeRule.onNodeWithTag("build_legacy_alpha_mode_mask").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_legacy_alpha_mask_cutoff").performScrollTo().assertIsDisplayed()

        // Bumpiness: Copy/Paste stay visible; procedural Bumpiness dropdown is shown when no normal map is set
        val _ = composeRule.onNodeWithTag("build_legacy_channel_bumpiness").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_LEGACY_MATERIAL))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_copy_face").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_legacy_normal_map_card").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_legacy_normal_uv_card").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_legacy_bumpiness_selector").performScrollTo().assertIsDisplayed()

        // Setting a Normal Map UUID hides the procedural Bumpiness dropdown
        val _ = composeRule.onNodeWithTag("build_legacy_normal_map_uuid_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("build_legacy_normal_map_uuid").performScrollTo().performTextInput(normId.toString())
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("build_legacy_bumpiness_selector").fetchSemanticsNodes().size)

        // Clearing Normal Map restores the procedural Bumpiness dropdown, then set it back for commit
        val _ = composeRule.onNodeWithTag("build_legacy_normal_map_clear").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_legacy_bumpiness_selector").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("build_legacy_normal_map_uuid").performScrollTo().performTextInput(normId.toString())

        // Shininess: Specular Map, Specular UV, Reflectance card, and conditional procedural Shininess chips
        val _ = composeRule.onNodeWithTag("build_legacy_channel_shininess").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_legacy_specular_map_card").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_legacy_specular_uv_card").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_legacy_reflectance_card").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_legacy_glossiness").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_legacy_environment").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_legacy_shininess_high").performScrollTo().assertIsDisplayed()

        // Setting Specular Map hides procedural Shininess chips
        val _ = composeRule.onNodeWithTag("build_legacy_specular_map_uuid_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("build_legacy_specular_map_uuid").performScrollTo().performTextInput(specId.toString())
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodesWithTag("build_legacy_shininess_high").fetchSemanticsNodes().size)

        // Apply Texture & Material persists Blinn-Phong material to offline SceneStore
        val applyBtn = composeRule.onNodeWithTag("build_apply_texture")
        val _ = applyBtn.performScrollTo()
        val _ = applyBtn.assertHeightIsAtLeast(48.dp)
        val _ = applyBtn.performClick()
        composeRule.waitForIdle()

        val saved = state.scene.localLegacyMaterialsFor(prim.localId)?.get(0)
        assertNotNull(saved)
        assertEquals(LegacyAlphaMode.MASK, saved!!.diffuseAlphaMode)
        assertEquals(normId, saved.normMap)
        assertEquals(specId, saved.specMap)
    }

    @Test
    fun syntheticLocalTextureUuidInNormalMapIsRejectedBeforeCommit() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()
        val syntheticUuid = LocalTextureRegistry.generateSyntheticUuid(1L, 1_700_000_000_000L)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                OfflineBuildStudioScreen(state = state)
            }
        }

        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_legacy_channel_bumpiness").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_LEGACY_MATERIAL))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_legacy_normal_map_uuid_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("build_legacy_normal_map_uuid").performScrollTo().performTextInput(syntheticUuid.toString())
        val _ = composeRule.onNodeWithTag("build_apply_texture").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertNull(state.scene.localLegacyMaterialsFor(prim.localId)?.get(0))
    }

    @Test
    fun missingRenderMaterialsCapabilityShowsBannerAndDisablesLegacyMaterialWritesWhileKeepingDiffuseEnabled() {
        val state = OfflineBuildStudioState()
        val targetObj = state.createPrim()
        val delegate = OfflineSceneBuildBackend(state)
        var legacyMaterialCommits = 0
        var textureEntryUpdates = 0
        val liveBackendWithoutCap = object : BuildMutationBackend by delegate {
            override val isLiveSession: Boolean = true
            override fun updateObjectTextureEntry(
                localId: Long,
                textureEntry: TextureEntry,
                onError: (String) -> Unit,
            ): Boolean {
                textureEntryUpdates++
                return delegate.updateObjectTextureEntry(localId, textureEntry, onError)
            }

            override suspend fun commitLegacyMaterialEdit(
                localId: Long,
                faceIndices: Collection<Int>,
                material: LegacyMaterial?,
                onError: (String) -> Unit,
            ): Boolean {
                legacyMaterialCommits++
                return true
            }
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                val extendedFields = remember {
                    BuildStudioExtendedFields(
                        initialFlags = BuildObjectFlagsSnapshot(false, false, false, false),
                        initialSaleType = 0,
                        initialSalePrice = 0,
                        initialTexture = BuildTextureSnapshot.from(targetObj.textures),
                        initialFeatures = BuildFeaturesSnapshot.from(targetObj),
                        initialSnapshot = null,
                    )
                }
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioTextureTab(
                        backend = liveBackendWithoutCap,
                        selectedObject = targetObj,
                        effectiveSelectedIds = listOf(targetObj.localId),
                        isTextureTabActive = true,
                        initialFaceIndex = -1,
                        extendedFields = extendedFields,
                        historyRevision = 0,
                        copiedFace = null,
                        onCopiedFaceChange = {},
                        capabilities = emptyMap(),
                        assetDisplayNames = emptyMap(),
                        canModifyObject = true,
                        readOnlyMsg = "Read only",
                        onOpenAssetPicker = { _, _, _ -> },
                        onRecordTextureEdit = { _, _ -> },
                        onRecordLegacyMaterialEdit = { _, _, _, _ -> },
                        onStatus = { _, _ -> },
                        onClose = {},
                        materialEnv = rememberLiveBuildMaterialEnvironment(host),
                    )
                }
            }
        }

        // Capability banner is displayed when RenderMaterials is absent in a live session
        val _ = composeRule.onNodeWithTag("build_legacy_material_cap_banner").performScrollTo().assertIsDisplayed()
        // Alpha Mode chips are disabled
        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_GLOW_OPACITY))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_legacy_alpha_mode_mask").performScrollTo().assertIsNotEnabled()
        // Diffuse Apply button remains enabled and updates TextureEntry without calling commitLegacyMaterialEdit
        val applyBtn = composeRule.onNodeWithTag("build_apply_texture")
        val _ = applyBtn.performScrollTo()
        val _ = applyBtn.assertIsEnabled()
        val _ = applyBtn.performClick()
        composeRule.waitForIdle()

        assertTrue(textureEntryUpdates > 0)
        assertEquals(0, legacyMaterialCommits)
    }

    @Test
    fun legacyMaterialMapAndUvHeadersStackAt360dpLargeFontScale() {
        val state = OfflineBuildStudioState()
        val _ = state.createPrim()
        val windowInfo = object : WindowInfo {
            override val containerSize: IntSize = IntSize(360, 800)
            override val isWindowFocused: Boolean = true
        }

        composeRule.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(density = 1f, fontScale = 1.5f),
                LocalWindowInfo provides windowInfo,
            ) {
                LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                    Box(modifier = Modifier.width(360.dp)) {
                        OfflineBuildStudioScreen(state = state)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag("build_legacy_channel_bumpiness").performScrollTo().performClick()
        val _ = composeRule.onNodeWithTag(BuildStudioSectionTestTags.section(BuildStudioSectionIds.TEXTURE_LEGACY_MATERIAL))
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("build_legacy_normal_map_uuid_toggle").performScrollTo()
        composeRule.waitForIdle()
        val mapNameBounds = composeRule.onNodeWithTag("build_legacy_normal_map_name")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        val manualUuidBounds = composeRule.onNodeWithTag("build_legacy_normal_map_uuid_toggle")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Manual UUID button to stack below map name at 360dp 1.5x font scale",
            manualUuidBounds.top >= mapNameBounds.bottom - 1.dp,
        )

        val _ = composeRule.onNodeWithTag("build_legacy_normal_sync_uv")
            .performScrollTo()
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
    }
}
