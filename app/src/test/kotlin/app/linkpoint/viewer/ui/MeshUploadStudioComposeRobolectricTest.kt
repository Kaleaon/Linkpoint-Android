package app.linkpoint.viewer.ui

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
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
    fun assetUploadScreenConstrainedImageRetainsEncodedAssetAcrossMemoryTrims() {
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

            // Both trim levels must leave the staged single asset and preview intact.
            for (tier in listOf(MemoryTrimTier.NORMAL, MemoryTrimTier.AGGRESSIVE)) {
                host.trimMemory(tier)
                composeRule.waitForIdle()
                val _ = composeRule.onNodeWithTag("upload_status_notice")
                    .performScrollTo()
                    .assertTextContains("256×256", substring = true)
                    .assertIsDisplayed()
            }
        } finally {
            val _ = tempDir.deleteRecursively()
        }
    }

    @Test
    fun meshStudioExposesDropdownRadioHeadingAndLiveRegionSemantics() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val expandedState = context.getString(R.string.a11y_state_expanded)
        val collapsedState = context.getString(R.string.a11y_state_collapsed)
        var mesh by mutableStateOf(
            AssetUploadLogic.convertColladaToGltfAndPrepareMesh(
                daeBytes = sampleColladaBytes,
                fileName = "cottage_doorway.dae",
                options = ColladaToGltfOptions(),
            ),
        )
        var colladaOpts by mutableStateOf(ColladaToGltfOptions())
        var uploadOpts by mutableStateOf(MeshUploadOptions())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("dark")) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(8.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    MeshUploadStudioCard(
                        isCollada = true,
                        rawByteSize = sampleColladaBytes.size,
                        stage = MeshConversionStage.GLTF_READY,
                        colladaOptions = colladaOpts,
                        meshInspection = mesh,
                        meshUploadOptions = uploadOpts,
                        onColladaOptionsChanged = { colladaOpts = it },
                        onMeshUploadOptionsChanged = { next ->
                            uploadOpts = next
                            mesh = AssetUploadLogic.reencodePreparedMesh(mesh, next)
                        },
                        onPickCustomLodFile = {},
                        onPickCustomPhysicsFile = {},
                        onRunConversion = {},
                        onExportGlb = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // LOD tab: dropdown role, combined contentDescription, and collapsed -> expanded state transition
        val mediumDropdownNode = composeRule.onNodeWithTag("mesh_lod_source_medium").fetchSemanticsNode()
        assertEquals(Role.DropdownList, mediumDropdownNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(collapsedState, mediumDropdownNode.config.getOrNull(SemanticsProperties.StateDescription))
        val mediumDesc = mediumDropdownNode.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
        assertTrue("Expected tier label in dropdown description, got: $mediumDesc", mediumDesc.contains("Medium"))
        assertTrue("Expected active mode in dropdown description, got: $mediumDesc", mediumDesc.contains("Auto-generate"))

        val _ = composeRule.onNodeWithTag("mesh_lod_source_medium").performClick()
        composeRule.waitForIdle()
        val expandedMediumNode = composeRule.onNodeWithTag("mesh_lod_source_medium").fetchSemanticsNode()
        assertEquals(expandedState, expandedMediumNode.config.getOrNull(SemanticsProperties.StateDescription))

        val _ = composeRule.onNodeWithTag("mesh_lod_mode_medium_use_lod_above").performClick()
        composeRule.waitForIdle()
        val updatedMediumNode = composeRule.onNodeWithTag("mesh_lod_source_medium").fetchSemanticsNode()
        assertEquals(collapsedState, updatedMediumNode.config.getOrNull(SemanticsProperties.StateDescription))
        val updatedMediumDesc = updatedMediumNode.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
        assertTrue("Expected updated selection in dropdown description, got: $updatedMediumDesc", updatedMediumDesc.contains("Use LOD above"))

        // LOD tab: section headings and polite live regions
        val lodHeadings = composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).fetchSemanticsNodes()
        assertTrue("Expected at least 4 LOD tier headings, got ${lodHeadings.size}", lodHeadings.size >= 4)

        val highTrisNode = composeRule.onNodeWithTag("mesh_lod_tris_high").fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, highTrisNode.config.getOrNull(SemanticsProperties.LiveRegion))
        val lowTrisNode = composeRule.onNodeWithTag("mesh_lod_tris_low").fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, lowTrisNode.config.getOrNull(SemanticsProperties.LiveRegion))
        val summaryStripNode = composeRule.onNodeWithTag("mesh_studio_summary_strip").fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, summaryStripNode.config.getOrNull(SemanticsProperties.LiveRegion))

        // Physics tab: dropdown role/state, selectableGroup + RadioButton chips, headings, polite telemetry
        val _ = composeRule.onNodeWithTag("mesh_studio_tab_physics").performClick()
        composeRule.waitForIdle()

        val physicsDropdownNode = composeRule.onNodeWithTag("mesh_physics_source_dropdown").fetchSemanticsNode()
        assertEquals(Role.DropdownList, physicsDropdownNode.config.getOrNull(SemanticsProperties.Role))
        assertEquals(collapsedState, physicsDropdownNode.config.getOrNull(SemanticsProperties.StateDescription))
        val physicsDesc = physicsDropdownNode.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()
        assertTrue("Expected Physics Source label in description, got: $physicsDesc", physicsDesc.contains("Physics Source"))

        val _ = composeRule.onNodeWithTag("mesh_physics_source_dropdown").performClick()
        composeRule.waitForIdle()
        val expandedPhysicsDropdown = composeRule.onNodeWithTag("mesh_physics_source_dropdown").fetchSemanticsNode()
        assertEquals(expandedState, expandedPhysicsDropdown.config.getOrNull(SemanticsProperties.StateDescription))

        val _ = composeRule.onNodeWithTag("mesh_physics_source_low").performClick()
        composeRule.waitForIdle()
        val collapsedPhysicsDropdown = composeRule.onNodeWithTag("mesh_physics_source_dropdown").fetchSemanticsNode()
        assertEquals(collapsedState, collapsedPhysicsDropdown.config.getOrNull(SemanticsProperties.StateDescription))

        for (tag in listOf(
            "mesh_physics_mode_triangle",
            "mesh_physics_mode_convex",
            "mesh_physics_decomp_single",
            "mesh_physics_decomp_bbox",
            "mesh_physics_decomp_multi",
        )) {
            val chipNode = composeRule.onNodeWithTag(tag).fetchSemanticsNode()
            assertEquals("Expected Role.RadioButton on $tag", Role.RadioButton, chipNode.config.getOrNull(SemanticsProperties.Role))
            assertTrue("Expected SelectableGroup ancestor for $tag", hasSelectableGroupAncestor(chipNode))
        }

        val physicsHeadings = composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).fetchSemanticsNodes()
        assertTrue("Expected at least 3 headings on Physics tab, got ${physicsHeadings.size}", physicsHeadings.size >= 3)

        val telemetryNode = composeRule.onNodeWithTag("mesh_physics_telemetry_row").fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, telemetryNode.config.getOrNull(SemanticsProperties.LiveRegion))

        // Options tab: section heading and polite live region on scale stepper readout
        val _ = composeRule.onNodeWithTag("mesh_studio_tab_options").performClick()
        composeRule.waitForIdle()

        val optionsHeadings = composeRule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)).fetchSemanticsNodes()
        assertTrue("Expected at least 1 heading on Options tab, got ${optionsHeadings.size}", optionsHeadings.isNotEmpty())

        val scaleValueNode = composeRule.onNodeWithTag("mesh_opt_scale_value").fetchSemanticsNode()
        assertEquals(LiveRegionMode.Polite, scaleValueNode.config.getOrNull(SemanticsProperties.LiveRegion))
    }

    @Test
    fun meshStudioReflowsWithoutClippingAt200PercentFontScaleOn320dpViewport() {
        var mesh by mutableStateOf(
            AssetUploadLogic.convertColladaToGltfAndPrepareMesh(
                daeBytes = sampleColladaBytes,
                fileName = "cottage_doorway.dae",
                options = ColladaToGltfOptions(),
            ),
        )
        var colladaOpts by mutableStateOf(ColladaToGltfOptions())
        var uploadOpts by mutableStateOf(MeshUploadOptions())
        var densityPxPerDp = 1f

        composeRule.setContent {
            val baseDensity = LocalDensity.current
            densityPxPerDp = baseDensity.density
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
            ) {
                LinkpointTheme(palette = Palettes.byKey("dark")) {
                    Column(
                        modifier = Modifier
                            .width(320.dp)
                            .padding(8.dp)
                            .verticalScroll(rememberScrollState())
                            .testTag("studio_reflow_root"),
                    ) {
                        MeshUploadStudioCard(
                            isCollada = true,
                            rawByteSize = sampleColladaBytes.size,
                            stage = MeshConversionStage.GLTF_READY,
                            colladaOptions = colladaOpts,
                            meshInspection = mesh,
                            meshUploadOptions = uploadOpts,
                            onColladaOptionsChanged = { colladaOpts = it },
                            onMeshUploadOptionsChanged = { next ->
                                uploadOpts = next
                                mesh = AssetUploadLogic.reencodePreparedMesh(mesh, next)
                            },
                            onPickCustomLodFile = {},
                            onPickCustomPhysicsFile = {},
                            onRunConversion = {},
                            onExportGlb = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val minTouchPx = 48f * densityPxPerDp - 0.5f
        val rootBounds = composeRule.onNodeWithTag("studio_reflow_root").fetchSemanticsNode().boundsInRoot

        // Verify LOD tab reflow, unclipped bounds, and >= 48.dp non-overlapping stepper targets
        val lodDecNode = composeRule.onNodeWithTag("mesh_lod_dec_medium").performScrollTo().assertIsDisplayed().fetchSemanticsNode()
        val lodTrisNode = composeRule.onNodeWithTag("mesh_lod_tris_medium").performScrollTo().assertIsDisplayed().fetchSemanticsNode()
        val lodIncNode = composeRule.onNodeWithTag("mesh_lod_inc_medium").performScrollTo().assertIsDisplayed().fetchSemanticsNode()
        val lodDropdownNode = composeRule.onNodeWithTag("mesh_lod_source_medium").performScrollTo().assertIsDisplayed().fetchSemanticsNode()

        assertTrue("LOD decrease button height below 48dp", lodDecNode.boundsInRoot.height >= minTouchPx)
        assertTrue("LOD decrease button width below 48dp", lodDecNode.boundsInRoot.width >= minTouchPx)
        assertTrue("LOD increase button height below 48dp", lodIncNode.boundsInRoot.height >= minTouchPx)
        assertTrue("LOD increase button width below 48dp", lodIncNode.boundsInRoot.width >= minTouchPx)
        assertTrue("LOD stepper buttons overlap readout", lodDecNode.boundsInRoot.right <= lodTrisNode.boundsInRoot.left + 1f)
        assertTrue("LOD readout overlaps increase button", lodTrisNode.boundsInRoot.right <= lodIncNode.boundsInRoot.left + 1f)
        assertTrue("LOD stepper overflows 320dp viewport", lodIncNode.boundsInRoot.right <= rootBounds.right + 1f)
        assertTrue("LOD dropdown overflows 320dp viewport", lodDropdownNode.boundsInRoot.right <= rootBounds.right + 1f)

        val summaryNode = composeRule.onNodeWithTag("mesh_studio_summary_strip").performScrollTo().assertIsDisplayed().fetchSemanticsNode()
        assertTrue("Summary strip overflows 320dp viewport", summaryNode.boundsInRoot.right <= rootBounds.right + 1f)
        captureRootScreenshot("studio_reflow_root", "/tmp/mesh_upload_studio_lod_200pct.png")

        // Verify Physics tab reflow and unclipped telemetry
        val _ = composeRule.onNodeWithTag("mesh_studio_tab_physics").performScrollTo().performClick()
        composeRule.waitForIdle()
        val physDropdown = composeRule.onNodeWithTag("mesh_physics_source_dropdown").performScrollTo().assertIsDisplayed().fetchSemanticsNode()
        val physTelemetry = composeRule.onNodeWithTag("mesh_physics_telemetry_row").performScrollTo().assertIsDisplayed().fetchSemanticsNode()
        assertTrue("Physics dropdown overflows 320dp viewport", physDropdown.boundsInRoot.right <= rootBounds.right + 1f)
        assertTrue("Physics telemetry overflows 320dp viewport", physTelemetry.boundsInRoot.right <= rootBounds.right + 1f)
        captureRootScreenshot("studio_reflow_root", "/tmp/mesh_upload_studio_physics_200pct.png")

        // Verify Options tab scale stepper reflow and >= 48.dp touch targets
        val _ = composeRule.onNodeWithTag("mesh_studio_tab_options").performScrollTo().performClick()
        composeRule.waitForIdle()
        val scaleDecNode = composeRule.onNodeWithTag("mesh_opt_scale_dec").performScrollTo().assertIsDisplayed().fetchSemanticsNode()
        val scaleValNode = composeRule.onNodeWithTag("mesh_opt_scale_value").performScrollTo().assertIsDisplayed().fetchSemanticsNode()
        val scaleIncNode = composeRule.onNodeWithTag("mesh_opt_scale_inc").performScrollTo().assertIsDisplayed().fetchSemanticsNode()
        assertTrue("Scale decrease button height below 48dp", scaleDecNode.boundsInRoot.height >= minTouchPx)
        assertTrue("Scale increase button height below 48dp", scaleIncNode.boundsInRoot.height >= minTouchPx)
        assertTrue("Scale stepper buttons overlap readout", scaleDecNode.boundsInRoot.right <= scaleValNode.boundsInRoot.left + 1f)
        assertTrue("Scale readout overlaps increase button", scaleValNode.boundsInRoot.right <= scaleIncNode.boundsInRoot.left + 1f)
        assertTrue("Scale stepper overflows 320dp viewport", scaleIncNode.boundsInRoot.right <= rootBounds.right + 1f)
        captureRootScreenshot("studio_reflow_root", "/tmp/mesh_upload_studio_options_200pct.png")
    }

    @Test
    fun transcodeEmbeddedTextureToJ2cConvertsPngAndJpegAndRejectsCorruptBytes() {
        val srcBitmap = Bitmap.createBitmap(12, 10, Bitmap.Config.ARGB_8888)
        for (y in 0 until 10) {
            for (x in 0 until 12) {
                srcBitmap.setPixel(x, y, android.graphics.Color.argb(255, (x * 20) and 0xFF, (y * 25) and 0xFF, 128))
            }
        }
        val pngBytes = java.io.ByteArrayOutputStream().use { out ->
            val _ = srcBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            out.toByteArray()
        }
        val jpegBytes = java.io.ByteArrayOutputStream().use { out ->
            val _ = srcBitmap.compress(Bitmap.CompressFormat.JPEG, 90, out)
            out.toByteArray()
        }
        srcBitmap.recycle()

        val j2cFromPng = transcodeEmbeddedTextureToJ2c(pngBytes, index = 0)
        assertTrue("PNG must transcode to JPEG2000 SOC header", app.linkpoint.core.scene.MeshUploadEncoder.isJpeg2000Codestream(j2cFromPng))
        val decodedPng = app.linkpoint.core.image.J2kDecoder.decode(j2cFromPng)
        assertTrue("Encoded width must be power of two <= 1024", decodedPng.width in 4..1024 && (decodedPng.width and (decodedPng.width - 1)) == 0)
        assertTrue("Encoded height must be power of two <= 1024", decodedPng.height in 4..1024 && (decodedPng.height and (decodedPng.height - 1)) == 0)

        val j2cFromJpeg = transcodeEmbeddedTextureToJ2c(jpegBytes, index = 1)
        assertTrue("JPEG must transcode to JPEG2000 SOC header", app.linkpoint.core.scene.MeshUploadEncoder.isJpeg2000Codestream(j2cFromJpeg))
        val decodedJpeg = app.linkpoint.core.image.J2kDecoder.decode(j2cFromJpeg)
        assertTrue("Encoded width must be power of two <= 1024", decodedJpeg.width in 4..1024 && (decodedJpeg.width and (decodedJpeg.width - 1)) == 0)
        assertTrue("Encoded height must be power of two <= 1024", decodedJpeg.height in 4..1024 && (decodedJpeg.height and (decodedJpeg.height - 1)) == 0)

        // Already-valid .j2c passes through without re-encoding
        val passthrough = transcodeEmbeddedTextureToJ2c(j2cFromPng, index = 2)
        assertTrue("Already-valid .j2c must pass through untouched", passthrough === j2cFromPng)

        // Corrupt image bytes fail cleanly with descriptive IllegalArgumentException
        val corruptError = org.junit.Assert.assertThrows(IllegalArgumentException::class.java) {
            val _ = transcodeEmbeddedTextureToJ2c(byteArrayOf(0x01, 0x02, 0x03, 0x04), index = 0)
        }
        assertTrue(
            "Corrupt texture error must be descriptive: ${corruptError.message}",
            corruptError.message.orEmpty().contains("embedded texture", ignoreCase = true),
        )
    }

    private fun hasSelectableGroupAncestor(node: SemanticsNode): Boolean {
        var current = node.parent
        while (current != null) {
            if (SemanticsProperties.SelectableGroup in current.config) {
                return true
            }
            current = current.parent
        }
        return false
    }

    private fun captureRootScreenshot(tag: String, outputPath: String) {
        val result = runCatching {
            val bitmap = composeRule.onNodeWithTag(tag).captureToImage().asAndroidBitmap()
            FileOutputStream(File(outputPath)).use { out ->
                val _ = bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
        }
        result.exceptionOrNull()?.let { err ->
            System.err.println("Screenshot capture skipped for $outputPath: ${err::class.simpleName}: ${err.message}")
        }
    }
}
