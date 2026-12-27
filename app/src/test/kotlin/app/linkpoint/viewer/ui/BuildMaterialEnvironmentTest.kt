package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
class BuildMaterialEnvironmentTest {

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
    fun offlineEnvironmentPrecedenceMeshPeekAndCachingWorkWithoutSession() = runTest {
        val projectId = UUID.fromString("10000000-0000-0000-0000-000000000001")
        val resolvedId = UUID.fromString("10000000-0000-0000-0000-000000000002")
        val asyncId = UUID.fromString("10000000-0000-0000-0000-000000000003")
        val meshId = UUID.fromString("10000000-0000-0000-0000-000000000004")

        val projectMat = GltfMaterial(metallicFactor = 0.9f, roughnessFactor = 0.2f)
        val shadowedMat = GltfMaterial(metallicFactor = 0.1f, roughnessFactor = 0.8f)
        val resolvedMat = GltfMaterial(metallicFactor = 0.5f, roughnessFactor = 0.5f)
        val asyncMat = GltfMaterial(metallicFactor = 0.3f, roughnessFactor = 0.4f)

        var asyncCalls = 0
        val env = BuildMaterialEnvironment.Offline(
            projectBaseMaterialProvider = { id -> if (id == projectId) projectMat else null },
            resolvedBaseMaterialPeek = { id ->
                when (id) {
                    projectId -> shadowedMat
                    resolvedId -> resolvedMat
                    else -> null
                }
            },
            asyncBaseMaterialLookup = { id ->
                asyncCalls++
                if (id == asyncId) asyncMat else null
            },
            meshPeek = { id -> if (id == meshId) makeDecodedMesh(faceCount = 4) else null },
        )

        assertFalse(env.isLiveSession)
        assertFalse(env.supportsUploadPromotion)
        assertNull(env.worldInput)
        assertNull(env.sessionLocalTextureEntries)
        assertFalse(env.canApplyLocalTexture)
        assertFalse(env.canRevertLocalTexture)
        assertEquals(4, env.peekMeshFaceCount(meshId))
        assertNull(env.peekMeshFaceCount(UUID.randomUUID()))

        // .pfs project material takes precedence over resolved/cache material
        assertEquals(projectMat, env.peekBaseMaterial(projectId))
        assertEquals(resolvedMat, env.peekBaseMaterial(resolvedId))

        // Async disk/cache lookup populates sync peek cache on first load
        assertNull(env.peekBaseMaterial(asyncId))
        val loaded = env.loadBaseMaterial(asyncId)
        assertTrue(loaded.isSuccess)
        assertEquals(asyncMat, loaded.getOrNull())
        assertEquals(1, asyncCalls)
        assertEquals(asyncMat, env.peekBaseMaterial(asyncId))

        // Second load hits sync peek without re-invoking async lookup
        val cachedLoad = env.loadBaseMaterial(asyncId)
        assertEquals(asyncMat, cachedLoad.getOrNull())
        assertEquals(1, asyncCalls)

        // Legacy & live-only operations are strict no-ops offline
        assertNull(env.peekLegacyMaterial(projectId))
        env.prefetchBaseMaterial(projectId)
        env.requestLegacyMaterial(projectId)
        env.promoteLocalTextureToUpload(projectId)
        assertFalse(env.applyLocalTextureOverride(1L, 0, projectId))
        env.clearLocalTextureOverride(1L, 0)
    }

    @Test
    fun liveEnvironmentExposesLiveCapabilities() {
        val env = BuildMaterialEnvironment.Live(host)
        assertTrue(env.isLiveSession)
        assertTrue(env.supportsUploadPromotion)
        assertSame(host.worldInput, env.worldInput)
        assertSame(host.session.localTextures.activeEntries, env.sessionLocalTextureEntries)
        assertTrue(env.canApplyLocalTexture)
        assertTrue(env.canRevertLocalTexture)
        assertTrue(env.isActiveSwatchSession(host.liveBuildStudioSwatches()))
    }

    @Test
    fun offlineBuildStudioWithNonNullHostHidesScannerAndUploadButtons() {
        val state = OfflineBuildStudioState()
        val prim = state.createPrim()
        val pngBytes = MinimalRgbaPngCodec.encodePng(
            rgbaBottomUp = ByteArray(2 * 2 * 4) { 255.toByte() },
            width = 2,
            height = 2,
        )
        val localEntry = host.studioLocalAssetStore.register(
            displayName = "offline_swatch.png",
            width = 2,
            height = 2,
            rgbaBottomUp = ByteArray(2 * 2 * 4) { 255.toByte() },
            hasAlpha = true,
            pngBytes = pngBytes,
        ).first
        val _ = state.updateFaceAppearance(prim.localId, 0) { it.copy(textureId = localEntry.id) }

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                    OfflineBuildStudioScreen(state = state, host = host)
                }
            }

            // Open Texture tab
            val _ = composeRule.onNodeWithTag("offline_build_tab_texture").performScrollTo().performClick()
            composeRule.waitForIdle()

            // Local texture banner is shown, but Upload button must NEVER be rendered offline
            val _ = composeRule.onNodeWithTag("build_local_tex_banner").performScrollTo().assertIsDisplayed()
            assertEquals(0, composeRule.onAllNodesWithTag("build_local_tex_upload").fetchSemanticsNodes().size)

            // Open LocalTexturePickerSheet and verify upload button is hidden
            val _ = composeRule.onNodeWithTag("build_legacy_tex_local").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertEquals(0, composeRule.onAllNodesWithTag("local_texture_upload_btn").fetchSemanticsNodes().size)

            // Open LocalTextureSketchpadDialog from picker and verify Promote button is hidden
            val _ = composeRule.onNodeWithTag("local_texture_sketchpad_btn").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertEquals(0, composeRule.onAllNodesWithTag("sketchpad_promote_btn").fetchSemanticsNodes().size)
            val _ = composeRule.onNodeWithTag("sketchpad_close_btn").performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("local_texture_picker_close_btn").performClick()
            composeRule.waitForIdle()

            // Switch to PBR mode and verify BuildStudioPbrScannerCard is NEVER rendered offline
            val _ = composeRule.onNodeWithTag("build_texture_mode_pbr").performScrollTo().performClick()
            composeRule.waitForIdle()
            assertEquals(0, composeRule.onAllNodesWithTag("build_pbr_local_scanner_card").fetchSemanticsNodes().size)

            // Live session local texture registry must remain untouched
            assertTrue(host.session.localTextures.activeEntries.value.isEmpty())
        } finally {
            val _ = host.studioLocalAssetStore.removeTexture(localEntry.id)
        }
    }

    @Test
    fun offlineSwatchSamplingAndPbrCommitRetainPfsBaseMaterialWithoutTouchingHostFetchers() {
        val state = OfflineBuildStudioState()
        val pfsMatId = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val pfsMaterial = GltfMaterial(metallicFactor = 0.85f, roughnessFactor = 0.25f)
        val prim = state.createPrim()
        state.scene.updateObjectLocal(prim.localId) { it.copy(materialIds = listOf(pfsMatId)) }
        val liveObj = requireNotNull(state.scene.get(prim.localId))

        val swatchSession = BuildStudioMaterialSwatchSession()
        val recordedPrevPbr = mutableListOf<BuildPbrMaterialSnapshot>()
        val offlineEnv = BuildMaterialEnvironment.Offline(
            projectBaseMaterialProvider = { id -> if (id == pfsMatId) pfsMaterial else null },
        )
        val backend = OfflineSceneBuildBackend(state)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioTextureTab(
                        backend = backend,
                        selectedObject = liveObj,
                        effectiveSelectedIds = listOf(liveObj.localId),
                        isTextureTabActive = true,
                        initialFaceIndex = 0,
                        extendedFields = createBuildStudioExtendedFields(
                            restoredSnapshot = null,
                            baselineObject = liveObj,
                            inspectInfo = null,
                        ),
                        historyRevision = 0,
                        copiedFace = null,
                        onCopiedFaceChange = {},
                        capabilities = emptyMap(),
                        assetDisplayNames = mapOf(pfsMatId to "PFS Brushed Metal"),
                        canModifyObject = true,
                        readOnlyMsg = "",
                        onOpenAssetPicker = { _, _, _ -> },
                        onRecordTextureEdit = { _, _ -> },
                        onRecordPbrMaterialEdit = { _, _, _, _, prevPbr, _ ->
                            recordedPrevPbr += prevPbr
                        },
                        onStatus = { _, _ -> },
                        onClose = {},
                        materialEnv = offlineEnv,
                        swatchSession = swatchSession,
                    )
                }
            }
        }

        // Save face 0 as a swatch and verify .pfs base material is preserved
        val _ = composeRule.onNodeWithTag("build_swatch_save_current").performScrollTo().performClick()
        composeRule.waitForIdle()
        val saved = swatchSession.swatches.value.singleOrNull()
        assertNotNull("Expected swatch to be saved from offline face", saved)
        assertEquals(pfsMatId, saved?.pbrBaseMaterialId)
        assertEquals(pfsMaterial, saved?.pbrBaseMaterialId?.let(offlineEnv::peekBaseMaterial))

        // Switch to PBR mode and apply base material edit; verify undo snapshot retained .pfs material
        val _ = composeRule.onNodeWithTag("build_texture_mode_pbr").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("build_pbr_double_sided").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue("Expected PBR edit to record undo snapshot", recordedPrevPbr.isNotEmpty())
        assertEquals(mapOf(0 to pfsMatId), recordedPrevPbr.first().baseMaterialIds)
        assertEquals(pfsMaterial, recordedPrevPbr.first().baseMaterialIds[0]?.let(offlineEnv::peekBaseMaterial))

        // Host live fetchers were never populated or mutated
        assertNull(host.materials.peek(pfsMatId))
        assertNull(host.legacyMaterials.peek(pfsMatId))
    }

    @Test
    fun offlineMeshPrimResolvesFaceCountFromOfflineMeshPeek() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val meshAssetId = UUID.fromString("33333333-4444-5555-6666-777777777777")
        val decodedMesh = makeDecodedMesh(faceCount = 3)
        val meshObj = SimObject(
            localId = 42L,
            fullId = UUID.randomUUID(),
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(1f, 1f, 1f),
            rotation = Quat.IDENTITY,
            params = PrimParams(),
            sculpt = SculptInfo(assetId = meshAssetId, type = 5),
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = FaceAppearance.BLANK_ID,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = emptyMap(),
            ),
        )
        state.scene.putObject(meshObj)

        assertNull("Host mesh fetcher should not have the offline mesh", host.meshes.peek(meshAssetId))

        val offlineEnv = BuildMaterialEnvironment.Offline(
            meshPeek = { id -> if (id == meshAssetId) decodedMesh else null },
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    BuildStudioTextureTab(
                        backend = backend,
                        selectedObject = meshObj,
                        effectiveSelectedIds = listOf(meshObj.localId),
                        isTextureTabActive = true,
                        initialFaceIndex = 0,
                        extendedFields = createBuildStudioExtendedFields(
                            restoredSnapshot = null,
                            baselineObject = meshObj,
                            inspectInfo = null,
                        ),
                        historyRevision = 0,
                        copiedFace = null,
                        onCopiedFaceChange = {},
                        capabilities = emptyMap(),
                        assetDisplayNames = emptyMap(),
                        canModifyObject = true,
                        readOnlyMsg = "",
                        onOpenAssetPicker = { _, _, _ -> },
                        onRecordTextureEdit = { _, _ -> },
                        onStatus = { _, _ -> },
                        onClose = {},
                        materialEnv = offlineEnv,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("build_face_0").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_face_1").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("build_face_2").performScrollTo().assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("build_face_3").fetchSemanticsNodes().size)
    }

    @Test
    fun liveMaterialEnvironmentRendersScannerCardAndUploadButton() {
        val state = OfflineBuildStudioState()
        val backend = OfflineSceneBuildBackend(state)
        val rgba = ByteArray(2 * 2 * 4) { 255.toByte() }
        val pngBytes = MinimalRgbaPngCodec.encodePng(rgbaBottomUp = rgba, width = 2, height = 2)
        val liveEntry = host.session.localTextures.register(
            displayName = "live_preview.png",
            width = 2,
            height = 2,
            rgbaBottomUp = rgba,
            hasAlpha = true,
            pngBytes = pngBytes,
        ).first
        val liveObj = SimObject(
            localId = 99L,
            fullId = UUID.randomUUID(),
            position = Vec3(128f, 128f, 25f),
            scale = Vec3(1f, 1f, 1f),
            rotation = Quat.IDENTITY,
            params = PrimParams(),
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = liveEntry.id,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = mapOf(
                    0 to FaceAppearance(
                        textureId = liveEntry.id,
                        color = floatArrayOf(1f, 1f, 1f, 1f),
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0f,
                    ),
                ),
            ),
        )
        state.scene.putObject(liveObj)

        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey(host.palette.value)) {
                    val liveEnv = rememberLiveBuildMaterialEnvironment(host)
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        BuildStudioTextureTab(
                            backend = backend,
                            selectedObject = liveObj,
                            effectiveSelectedIds = listOf(liveObj.localId),
                            isTextureTabActive = true,
                            initialFaceIndex = 0,
                            extendedFields = createBuildStudioExtendedFields(
                            restoredSnapshot = null,
                            baselineObject = liveObj,
                            inspectInfo = null,
                        ),
                            historyRevision = 0,
                            copiedFace = null,
                            onCopiedFaceChange = {},
                            capabilities = mapOf("ModifyMaterialParams" to "https://example.invalid/cap"),
                            assetDisplayNames = emptyMap(),
                            canModifyObject = true,
                            readOnlyMsg = "",
                            onOpenAssetPicker = { _, _, _ -> },
                            onRecordTextureEdit = { _, _ -> },
                            onStatus = { _, _ -> },
                            onClose = {},
                            materialEnv = liveEnv,
                        )
                    }
                }
            }

            // Live mode renders Upload button on local texture banner
            val _ = composeRule.onNodeWithTag("build_local_tex_banner").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("build_local_tex_upload").performScrollTo().assertIsDisplayed()

            // Live mode renders BuildStudioPbrScannerCard in PBR mode
            val _ = composeRule.onNodeWithTag("build_texture_mode_pbr").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("build_pbr_local_scanner_card").performScrollTo().assertIsDisplayed()
        } finally {
            val _ = host.session.localTextures.removeTexture(liveEntry.id)
        }
    }

    private fun makeDecodedMesh(faceCount: Int): LlMesh.Decoded {
        val faces = List(faceCount) { idx ->
            MeshFace(
                faceIndex = idx,
                positions = floatArrayOf(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f),
                normals = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f),
                uvs = floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f),
                indices = intArrayOf(0, 1, 2),
            )
        }
        return LlMesh.Decoded(lod = "high_lod", faces = faces, hasSkin = false)
    }
}
