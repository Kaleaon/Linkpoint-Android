package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.scene.ColladaToGltfConverter
import app.linkpoint.core.scene.ColladaToGltfOptions
import app.linkpoint.core.scene.LlMesh
import app.linkpoint.core.scene.MeshLodTier
import app.linkpoint.core.scene.MeshPhysicsDecompositionMode
import app.linkpoint.core.scene.MeshPhysicsShapeMode
import app.linkpoint.core.scene.MeshUploadOptions
import app.linkpoint.viewer.PendingInboundUpload
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MeshUploadStudioComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val sampleColladaBytes: ByteArray =
        """
        <COLLADA version="1.4.1">
          <asset><up_axis>Z_UP</up_axis></asset>
          <library_geometries>
            <geometry id="g1" name="Cottage">
              <mesh>
                <source id="p">
                  <float_array count="24">0 0 0 1 0 0 1 1 0 0 1 0 0 0 1 1 0 1 1 1 1 0 1 1</float_array>
                  <technique_common><accessor count="8" stride="3"/></technique_common>
                </source>
                <vertices id="v"><input semantic="POSITION" source="#p"/></vertices>
                <triangles count="12">
                  <input semantic="VERTEX" source="#v" offset="0"/>
                  <p>0 1 2 0 2 3 4 5 6 4 6 7 0 1 5 0 5 4 2 3 7 2 7 6 1 2 6 1 6 5 3 0 4 3 4 7</p>
                </triangles>
              </mesh>
            </geometry>
          </library_geometries>
        </COLLADA>
        """.trimIndent().toByteArray(Charsets.UTF_8)

    private fun sampleGlbBytes(): ByteArray = ColladaToGltfConverter.convert(sampleColladaBytes, "cottage_doorway.dae").glbBytes

    @Test
    fun parseAndValidateCustomMeshFileEnforcesSizeAndVertexLimits() {
        val parsed = AssetUploadLogic.parseAndValidateCustomMeshFile(sampleColladaBytes, "doorway_phys.dae")
        assertEquals(12, parsed.totalTriangles)

        val oversized = ByteArray(AssetUploadLogic.maxIngestionBytes(UploadAssetKind.MESH).toInt() + 1)
        val _ = assertThrows(IllegalArgumentException::class.java) {
            AssetUploadLogic.parseAndValidateCustomMeshFile(oversized, "too_big.glb")
        }
    }

    @Test
    fun reencodePreparedMeshUpdatesPhysicsAndSkinBlocks() {
        val baseMesh = AssetUploadLogic.prepareDirectGltfMesh(sampleGlbBytes(), "cottage.glb")
        val triOptions = MeshUploadOptions(
            physicsShapeMode = MeshPhysicsShapeMode.TRIANGLE_MESH,
            includeSkinWeights = true,
            includeJointPositions = true,
            scaleMultiplier = 1.25f,
            includeTextures = true,
        )
        val updated = AssetUploadLogic.reencodePreparedMesh(baseMesh, triOptions)
        val header = LlsdBinary.parse(updated.llMeshBytes).value.asLlsdMap()!!
        assertNotNull(header["physics_mesh"])
        assertNull(header["physics_convex"])
        assertNotNull(header["skin"])
        assertEquals(12, updated.lodPackage.physicsTriangles)

        val decoded = LlMesh.decode(updated.llMeshBytes, preferred = "high_lod")
        assertTrue(decoded.hasSkin)
        assertTrue(decoded.skin?.hasSkeletonOverrides == true)
    }

    @Test
    fun threeTabStudioInteractiveWorkflowForColladaAndDirectGltf() {
        var mesh by mutableStateOf(
            AssetUploadLogic.convertColladaToGltfAndPrepareMesh(
                daeBytes = sampleColladaBytes,
                fileName = "cottage_doorway.dae",
                options = ColladaToGltfOptions(),
            ),
        )
        var colladaOpts by mutableStateOf(ColladaToGltfOptions())
        var uploadOpts by mutableStateOf(MeshUploadOptions())
        var quoteState by mutableStateOf<UploadQuoteState>(
            UploadQuoteState.Quoted(
                AssetUploadQuote(
                    assetType = "mesh",
                    inventoryType = "object",
                    assetTypeCode = 49,
                    invTypeCode = 6,
                    folderId = UUID.randomUUID(),
                    name = "cottage_doorway",
                    description = "Uploaded from Linkpoint",
                    nextOwnerMask = AssetUploadLogic.PERM_MOVE or AssetUploadLogic.PERM_COPY or AssetUploadLogic.PERM_TRANSFER,
                    uploaderUrl = "https://sim.example.test/upload/mesh",
                    uploadPrice = 14,
                    downloadCost = 1.8,
                    physicsCost = 0.6,
                    serverCost = 0.5,
                ),
            ),
        )
        var pickedLodTier: MeshLodTier? = null
        var pickedPhysics = false
        var invalidations = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("dark")) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(8.dp)
                        .verticalScroll(rememberScrollState())
                        .testTag("studio_capture_root"),
                ) {
                    ColladaToGltfPipelineCard(
                        fileName = if (mesh.isColladaSource) "cottage_doorway.dae" else "cottage_doorway.glb",
                        rawByteSize = sampleColladaBytes.size,
                        stage = if (mesh.isColladaSource) MeshConversionStage.GLTF_READY else MeshConversionStage.DIRECT_GLTF_READY,
                        options = colladaOpts,
                        meshInspection = mesh,
                        meshUploadOptions = uploadOpts,
                        onOptionsChanged = { next ->
                            colladaOpts = next
                            quoteState = UploadQuoteState.Idle
                            invalidations++
                        },
                        onMeshUploadOptionsChanged = { next ->
                            uploadOpts = next
                            quoteState = UploadQuoteState.Idle
                            invalidations++
                            mesh = AssetUploadLogic.reencodePreparedMesh(mesh, next)
                        },
                        onPickCustomLodFile = { tier -> pickedLodTier = tier },
                        onPickCustomPhysicsFile = { pickedPhysics = true },
                        onRunConversion = {},
                        onExportGlb = {},
                    )
                    ServerFeeQuoteTray(
                        quoteState = quoteState,
                        balanceLinden = 2450,
                        payloadReadyForQuote = true,
                        canConfirmUpload = quoteState is UploadQuoteState.Quoted,
                        hasUploadCap = true,
                        uploading = false,
                        onRequestQuote = {},
                        onConfirmUpload = {},
                        onRefreshBalance = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // LOD tab is visible by default with all 4 rows and summary strip
        val _ = composeRule.onNodeWithTag("mesh_studio_tab_lod").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("mesh_studio_tab_physics").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("mesh_studio_tab_options").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("mesh_lod_row_high").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("mesh_lod_row_medium").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("mesh_lod_row_low").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("mesh_lod_row_lowest").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("mesh_studio_summary_strip").assertIsDisplayed()

        // Capture screenshot of the LOD tab + pinned fee tray for visual verification
        val captureResult = runCatching {
            val bitmap = composeRule.onNodeWithTag("studio_capture_root").captureToImage().asAndroidBitmap()
            FileOutputStream(File("/tmp/mesh_upload_studio_lod.png")).use { out ->
                val _ = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }
        captureResult.exceptionOrNull()?.let { err ->
            System.err.println("Screenshot capture skipped: ${err::class.simpleName}: ${err.message}")
        }

        // Decrease Medium LOD triangle limit -> invalidates quote and re-encodes
        val _ = composeRule.onNodeWithTag("mesh_lod_dec_medium").performClick()
        composeRule.waitForIdle()
        assertEquals(UploadQuoteState.Idle, quoteState)
        assertTrue(invalidations >= 1)
        assertNotNull(uploadOpts.mediumLod.triangleLimit)

        // Switch Lowest LOD to Load file -> invokes custom LOD picker
        val _ = composeRule.onNodeWithTag("mesh_lod_source_lowest").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("mesh_lod_mode_lowest_load_from_file").performClick()
        composeRule.waitForIdle()
        assertEquals(MeshLodTier.LOWEST, pickedLodTier)

        // Switch to Physics tab -> select Triangle Mesh mode and Custom file source
        val _ = composeRule.onNodeWithTag("mesh_studio_tab_physics").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("mesh_studio_panel_physics").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("mesh_physics_mode_triangle").performClick()
        composeRule.waitForIdle()
        assertEquals(MeshPhysicsShapeMode.TRIANGLE_MESH, uploadOpts.physicsShapeMode)
        assertEquals(MeshPhysicsShapeMode.TRIANGLE_MESH, mesh.lodPackage.physicsShapeMode)

        // Switch back to Convex Hull and test Multi-Hull decomposition
        val _ = composeRule.onNodeWithTag("mesh_physics_mode_convex").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("mesh_physics_decomp_multi").performClick()
        composeRule.waitForIdle()
        assertEquals(MeshPhysicsDecompositionMode.MULTI_HULL, uploadOpts.physicsDecompositionMode)
        assertTrue(mesh.lodPackage.physicsHullCount >= 2)

        // Select Custom file physics source -> triggers physics file picker
        val _ = composeRule.onNodeWithTag("mesh_physics_source_dropdown").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("mesh_physics_source_custom_file").performClick()
        composeRule.waitForIdle()
        assertTrue(pickedPhysics)

        // Switch to Options tab -> increment scale, enable textures & skin weights & joint positions
        val _ = composeRule.onNodeWithTag("mesh_studio_tab_options").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("mesh_studio_panel_options").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("mesh_opt_scale_inc").performClick()
        composeRule.waitForIdle()
        assertEquals(1.25f, uploadOpts.scaleMultiplier, 0.001f)

        val _ = composeRule.onNodeWithTag("mesh_opt_include_textures_switch").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(uploadOpts.includeTextures)

        val _ = composeRule.onNodeWithTag("mesh_opt_include_skin_weights_switch").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(uploadOpts.includeSkinWeights)
        assertTrue(mesh.lodPackage.hasSkinBlock)

        val _ = composeRule.onNodeWithTag("mesh_opt_include_joint_positions_switch").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(uploadOpts.includeJointPositions)

        // Collada Z-Up and Unit Scale switches are present in Options tab for .dae
        val _ = composeRule.onNodeWithTag("collada_convert_yup_switch").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("collada_unit_scale_switch").performScrollTo().assertIsDisplayed()

        // Switch to direct .glb upload: studio tabs still render, Collada switches are hidden
        val directMesh = AssetUploadLogic.prepareDirectGltfMesh(sampleGlbBytes(), "cottage_doorway.glb", uploadOpts)
        mesh = directMesh
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("mesh_studio_tab_options").assertIsDisplayed()
        composeRule.onNodeWithTag("collada_convert_yup_switch").assertDoesNotExist()
    }

    @Test
    fun assetUploadScreenConstrainedImageEncodesAt256PxAndTrimsSingleAssetOnAggressiveTrim() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("asset_upload_constrained_trim_test", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val host = ViewerHost(app, Prefs(sp, deviceTierDefaults = DeviceTierDefaults.CONSTRAINED))
        assertEquals(256, host.session.localTextures.maxDimension)

        val tempDir = File(app.cacheDir, "upload_constrained_test_${System.nanoTime()}").apply { val _ = mkdirs() }
        val stagedFile = File(tempDir, "hero_512.png")
        val bmp = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        try {
            FileOutputStream(stagedFile).use { out ->
                val _ = bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }

        try {
            host.pendingInboundUpload.value = PendingInboundUpload.StagedImage(
                filePath = stagedFile.absolutePath,
                displayName = "hero_512.png",
                sourceAppLabel = "Test",
            )

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("dark")) {
                    AssetUploadScreen(host = host)
                }
            }

            // Wait for constrained image ingestion to finish and verify 256x256 J2C encoding notice
            composeRule.waitUntil(timeoutMillis = 10_000L) {
                composeRule.onAllNodesWithText("256×256", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule.onNodeWithText("256×256", substring = true).performScrollTo().assertIsDisplayed()

            // Normal trim preserves staged asset without showing aggressive-eviction notice
            val trimmedNotice = app.getString(R.string.commerce_upload_notice_memory_trimmed)
            host.trimMemory(MemoryTrimTier.NORMAL)
            composeRule.waitForIdle()
            composeRule.onNodeWithText(trimmedNotice).assertDoesNotExist()

            // Aggressive trim clears idle single-asset buffers and shows localized memory-trimmed notice
            host.trimMemory(MemoryTrimTier.AGGRESSIVE)
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                composeRule.onAllNodesWithText(trimmedNotice).fetchSemanticsNodes().isNotEmpty()
            }
            val _ = composeRule.onNodeWithText(trimmedNotice).performScrollTo().assertIsDisplayed()
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }
}
