package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.image.MinimalRgbaPngCodec
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.InMemoryStudioBuildSyncManifestStore
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.StudioPlanRezCoordinator
import app.linkpoint.core.scene.StudioPlanRezOutcome
import app.linkpoint.core.scene.StudioPlanRezSession
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying shared predicted asset promotion reconciliation
 * and fallback recovery when `StudioPlanRezOutcome.Blocked` reports `InPlaceUpdateApprovalRequired`.
 */
@RunWith(RobolectricTestRunner::class)
class RezStudioPlanWizardPredictedPromotionComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeWizardRezSession(
        initialParcel: ParcelInfo,
    ) : StudioPlanRezSession {
        override val state = MutableStateFlow(ConnectionState.CONNECTED)
        override val parcel = MutableStateFlow<ParcelInfo?>(initialParcel)
        override val region = MutableStateFlow<RegionInfo?>(
            RegionInfo(name = "Sandbox", access = 0, handle = 123456L),
        )
        override val agentPosition = MutableStateFlow<Vec3?>(Vec3(128f, 128f, 25f))
        override val selfId: UUID = SELF_ID
        override val activeGroupId = MutableStateFlow<UUID?>(null)
        override val groups = MutableStateFlow<List<GroupInfo>>(emptyList())
        override val rlvaAllowsRez: Boolean = true
        override val rlvaAllowsEdit: Boolean = true
        override val localTextures = LocalTextureRegistry()
        override val capabilities = MutableStateFlow(
            mapOf(
                StudioPlanRezSession.CAP_MODIFY_MATERIAL_PARAMS to "https://cap.invalid/ModifyMaterialParams",
                StudioPlanRezSession.CAP_RENDER_MATERIALS to "https://cap.invalid/RenderMaterials",
                StudioPlanRezSession.CAP_OBJECT_MEDIA to "https://cap.invalid/ObjectMedia",
            ),
        )
        override val scene = SceneStore()
        override val objectProperties = MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>(emptyMap())

        var uploadPricePerAsset: Int = 10
        var textureUploadCalls: Int = 0
        var materialUploadCalls: Int = 0
        var onUploadTexture: (suspend (String) -> Unit)? = null
        private var nextLocalId = 5001L

        override suspend fun requestTextureUploadQuote(
            name: String,
            description: String,
        ): AssetUploadQuote = AssetUploadQuote(
            assetType = "texture",
            inventoryType = "texture",
            assetTypeCode = 0,
            invTypeCode = 0,
            folderId = UUID.randomUUID(),
            name = name,
            description = description,
            nextOwnerMask = 581632,
            uploaderUrl = "https://example.invalid/upload",
            uploadPrice = uploadPricePerAsset,
        )

        override suspend fun uploadTexture(
            name: String,
            imageBytes: ByteArray,
            description: String,
            quote: AssetUploadQuote?,
        ): UploadedAssetResult {
            onUploadTexture?.invoke(name)
            textureUploadCalls += 1
            return UploadedAssetResult(
                assetId = UUID.fromString("12345678-1234-4123-8123-1234567890ab"),
                inventoryItemId = UUID.randomUUID(),
                folderId = UUID.randomUUID(),
            )
        }

        override suspend fun requestMaterialUploadQuote(
            name: String,
            description: String,
        ): AssetUploadQuote = AssetUploadQuote(
            assetType = "material",
            inventoryType = "material",
            assetTypeCode = 57,
            invTypeCode = 25,
            folderId = UUID.randomUUID(),
            name = name,
            description = description,
            nextOwnerMask = 581632,
            uploaderUrl = "https://example.invalid/upload-material",
            uploadPrice = uploadPricePerAsset,
        )

        override suspend fun uploadMaterialAsset(
            name: String,
            gltfMaterialBytes: ByteArray,
            description: String,
            quote: AssetUploadQuote?,
        ): UploadedAssetResult {
            materialUploadCalls += 1
            return UploadedAssetResult(
                assetId = UUID.fromString("87654321-4321-4321-8321-ba0987654321"),
                inventoryItemId = UUID.randomUUID(),
                folderId = UUID.randomUUID(),
            )
        }

        override fun rezPrim(preset: PrimPreset, addFlags: Long): Vec3? {
            val assigned = nextLocalId++
            val target = agentPosition.value ?: Vec3(128f, 128f, 25f)
            emitPrimUpdate(localId = assigned, updateFlags = addFlags)
            return target
        }

        fun emitPrimUpdate(
            localId: Long,
            updateFlags: Long = SimObject.FLAGS_CREATE_SELECTED,
            parentId: Long = 0L,
            fullId: UUID = UUID.randomUUID(),
        ) {
            scene.process(
                Received(
                    Msg.ObjectUpdate,
                    minimalFullObjectUpdate(localId = localId, updateFlags = updateFlags, parentId = parentId, fullId = fullId),
                ),
            )
        }

        override fun inspectObject(localId: Long) {}
        override fun deselectObject(localId: Long) {}
        override fun updateObjectShape(localId: Long, params: PrimParams) {}
        override fun editObjectTransform(localId: Long, position: Vec3?, rotationXyz: Vec3?, scale: Vec3?) {}
        override fun renameObject(localId: Long, name: String, description: String) {
            val fullId = scene.get(localId)?.fullId ?: return
            objectProperties.value = objectProperties.value + (
                fullId to ObjectPropertiesInfo(
                    objectId = fullId,
                    name = name,
                    description = description,
                )
                )
        }
        override fun updateObjectFlags(
            localId: Long,
            usePhysics: Boolean,
            isTemporary: Boolean,
            isPhantom: Boolean,
            castShadows: Boolean,
        ) {}
        override fun updateObjectLight(localId: Long, params: LightParams?) {}
        override fun updateObjectLightImage(localId: Long, params: LightImageParams?) {}
        override fun updateObjectFlexible(localId: Long, params: FlexibleParams?) {}
        override fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) {}
        override fun queueFaceMaterialApply(objectId: UUID, side: Int, assetId: UUID): Boolean = true
        override suspend fun flushMaterialUpdates(): Boolean = true
        override suspend fun updateObjectMedia(
            localId: Long,
            faceEntries: Map<Int, MediaEntry?>,
        ): Result<List<MediaEntry?>> = Result.success(emptyList())
        override fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData) {}
        override fun updateObjectReflectionProbe(localId: Long, params: ReflectionProbeParams?) {}
        override fun updateObjectAnimesh(localId: Long, enabled: Boolean) {}
        override fun updateObjectClickAction(localId: Long, clickAction: Int) {}
        override fun linkObjects(localIds: List<Long>) {}
        override fun delinkObjects(localIds: List<Long>) {}
        override fun deleteObject(localId: Long) {}
    }

    @Test
    fun predictedTexturePromotionShowsInPlaceApprovalToggleResetsOnReEnableAndCompletesRez() {
        val session = FakeWizardRezSession(defaultSandboxParcel("Promotion Sandbox"))
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val accountScope = "tester@grid"
        val bundledTexId = UUID.fromString("71000000-0000-4000-8000-000000000001")
        val pngBytes = MinimalRgbaPngCodec.encodePng(ByteArray(4 * 4 * 4) { 0x7F.toByte() }, width = 4, height = 4)
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-ui-predicted-tex", projectName = "Predicted Tex Build"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Textured Panel",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    textures = TextureEntry(
                        default = FaceAppearance(bundledTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
            assets = mapOf(
                bundledTexId to PfsBundledAsset(bundledTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
            ),
        )

        val setupCoordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = accountScope,
            pngCodec = MinimalRgbaPngCodec,
        )
        val initialOutcome = runBlocking {
            setupCoordinator.rezOrReconcileProject(project = project, uploadBundledAssets = false)
        }
        assertTrue("Expected Completed initial sync, got $initialOutcome", initialOutcome is StudioPlanRezOutcome.Completed)
        assertEquals(0, session.textureUploadCalls)

        val statuses = ArrayList<Pair<String, Boolean>>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    onStatus = { msg, err -> statuses += msg to err },
                    initialProject = project,
                    manifestStore = manifestStore,
                    accountScope = accountScope,
                    pngCodec = MinimalRgbaPngCodec,
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("rez_studio_plan_approve_upload_fee_toggle").fetchSemanticsNodes().isNotEmpty()
        }

        val _ = composeRule.onNodeWithTag("rez_studio_plan_update_in_place_card")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_update_in_place_count")
            .performScrollTo()
            .assertTextContains("1", substring = true)

        // Approve upload fee; Rez must stay disabled until in-place updates are confirmed.
        val _ = composeRule.onNodeWithTag("rez_studio_plan_approve_upload_fee_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsNotEnabled()

        // Confirm in-place updates -> Rez becomes enabled.
        val _ = composeRule.onNodeWithTag("rez_studio_plan_confirm_in_place_updates_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled()

        // Turning off uploadLocalTextures recalculates reconcilePreview without predicted promotions and hides the toggle.
        val _ = composeRule.onNodeWithTag("rez_studio_plan_upload_textures_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        assertTrue(
            "In-place update card should hide when uploadLocalTextures is turned off and updateCount returns to 0",
            composeRule.onAllNodesWithTag("rez_studio_plan_update_in_place_card").fetchSemanticsNodes().isEmpty(),
        )
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled()

        // Turning uploadLocalTextures back on increases updateCount (0 -> 1) and resets confirmInPlaceUpdates.
        val _ = composeRule.onNodeWithTag("rez_studio_plan_upload_textures_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("rez_studio_plan_approve_upload_fee_toggle").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("rez_studio_plan_approve_upload_fee_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_update_in_place_card")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsNotEnabled()

        // Confirming again and tapping Rez completes without returning InPlaceUpdateApprovalRequired.
        val _ = composeRule.onNodeWithTag("rez_studio_plan_confirm_in_place_updates_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button")
            .assertIsEnabled()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            session.textureUploadCalls == 1 && statuses.isNotEmpty()
        }
        assertEquals(1, session.textureUploadCalls)
        assertFalse("Expected non-error completion status", statuses.last().second)
    }

    @Test
    fun predictedMaterialPromotionReEvaluatesWhenMaterialCapabilityChanges() {
        val session = FakeWizardRezSession(defaultSandboxParcel("Material Sandbox"))
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val accountScope = "tester@grid"
        val bundledMatId = UUID.fromString("72000000-0000-4000-8000-000000000001")
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-ui-predicted-mat", projectName = "Predicted Mat Build"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "PBR Pillar",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    materialIds = listOf(bundledMatId),
                ),
            ),
            pbrMaterials = mapOf(bundledMatId to GltfMaterial()),
        )

        val setupCoordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = accountScope,
            pngCodec = MinimalRgbaPngCodec,
        )
        val initialOutcome = runBlocking {
            setupCoordinator.rezOrReconcileProject(project = project, uploadBundledAssets = false)
        }
        assertTrue("Expected Completed initial sync, got $initialOutcome", initialOutcome is StudioPlanRezOutcome.Completed)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialProject = project,
                    manifestStore = manifestStore,
                    accountScope = accountScope,
                    pngCodec = MinimalRgbaPngCodec,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("rez_studio_plan_update_in_place_card")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_update_in_place_count")
            .performScrollTo()
            .assertTextContains("1", substring = true)

        // Removing CAP_MODIFY_MATERIAL_PARAMS re-evaluates reconcilePreview and hides the approval card.
        composeRule.runOnIdle {
            session.capabilities.value = session.capabilities.value - StudioPlanRezSession.CAP_MODIFY_MATERIAL_PARAMS
        }
        composeRule.waitForIdle()
        assertTrue(
            "In-place update card should hide when PBR material capability is removed",
            composeRule.onAllNodesWithTag("rez_studio_plan_update_in_place_card").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun blockedInPlaceUpdateApprovalKeepsToggleAndRetryButtonVisible() {
        val session = FakeWizardRezSession(defaultSandboxParcel("Drift Fallback Sandbox"))
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val accountScope = "tester@grid"
        val bundledTexId = UUID.fromString("73000000-0000-4000-8000-000000000001")
        val pngBytes = MinimalRgbaPngCodec.encodePng(ByteArray(4 * 4 * 4) { 0x55.toByte() }, width = 4, height = 4)
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-ui-drift-blocked", projectName = "Drift Fallback Build"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Late Streamed Wall",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    textures = TextureEntry(
                        default = FaceAppearance(bundledTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
            assets = mapOf(
                bundledTexId to PfsBundledAsset(bundledTexId, "png", pngBytes, PfsAssetKind.TEXTURE),
            ),
        )

        val setupCoordinator = StudioPlanRezCoordinator(
            session = session,
            manifestStore = manifestStore,
            accountScope = accountScope,
            pngCodec = MinimalRgbaPngCodec,
        )
        val initialOutcome = runBlocking {
            setupCoordinator.rezOrReconcileProject(project = project, uploadBundledAssets = false)
        }
        assertTrue("Expected Completed initial sync, got $initialOutcome", initialOutcome is StudioPlanRezOutcome.Completed)
        val manifest = requireNotNull(setupCoordinator.findMatchingManifest(project))
        val liveLocalId = requireNotNull(manifest.prims[1L]?.lastGridLocalId)
        val savedLiveObj = requireNotNull(session.scene.get(liveLocalId))

        // Remove live object from SceneStore before opening wizard so preview sees REZ_NEW (updateCount == 0),
        // then stream it back during Phase 1 upload so StudioPlanRezzer returns Blocked(InPlaceUpdateApprovalRequired(1)).
        val savedFullId = requireNotNull(savedLiveObj.fullId)
        val savedUpdateFlags = savedLiveObj.updateFlags
        val _ = session.scene.removeObjectLocal(liveLocalId)
        session.onUploadTexture = {
            session.emitPrimUpdate(
                localId = liveLocalId,
                updateFlags = savedUpdateFlags,
                fullId = savedFullId,
            )
        }

        val statuses = ArrayList<Pair<String, Boolean>>()
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    onStatus = { msg, err -> statuses += msg to err },
                    initialProject = project,
                    manifestStore = manifestStore,
                    accountScope = accountScope,
                    pngCodec = MinimalRgbaPngCodec,
                )
            }
        }

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("rez_studio_plan_approve_upload_fee_toggle").fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(
            "In-place update card should be hidden initially while live prim is not in SceneStore",
            composeRule.onAllNodesWithTag("rez_studio_plan_update_in_place_card").fetchSemanticsNodes().isEmpty(),
        )
        val _ = composeRule.onNodeWithTag("rez_studio_plan_approve_upload_fee_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()

        // Tap Rez -> Phase 1 uploads texture, live prim streams back, post-upload replan returns Blocked(InPlaceUpdateApprovalRequired(1)).
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button")
            .assertIsEnabled()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("rez_studio_plan_outcome_banner").fetchSemanticsNodes().isNotEmpty()
        }

        // Dialog must NOT deadlock: approval card and Rez button stay visible; Rez is disabled until confirmed.
        val _ = composeRule.onNodeWithTag("rez_studio_plan_update_in_place_card")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_update_in_place_count")
            .performScrollTo()
            .assertTextContains("1", substring = true)
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsNotEnabled()

        // Approving in-place updates enables retry and completes without re-uploading the texture.
        val _ = composeRule.onNodeWithTag("rez_studio_plan_confirm_in_place_updates_toggle")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button")
            .assertIsEnabled()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            statuses.isNotEmpty()
        }
        assertEquals("Promoted texture must not be re-uploaded on retry", 1, session.textureUploadCalls)
        assertFalse("Expected non-error completion status after retry", statuses.last().second)
    }

    companion object {
        private val SELF_ID: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111")

        private fun defaultSandboxParcel(name: String): ParcelInfo = ParcelInfo(
            localId = 1,
            name = name,
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )

        private fun minimalFullObjectUpdate(
            localId: Long,
            updateFlags: Long = SimObject.FLAGS_CREATE_SELECTED,
            parentId: Long = 0L,
            fullId: UUID = UUID.randomUUID(),
        ): ByteArray {
            val out = ByteArrayOutputStream()
            fun u8(v: Int) = out.write(v and 0xFF)
            fun u16(v: Int) {
                u8(v)
                u8(v ushr 8)
            }
            fun u32(v: Long) {
                for (s in 0..24 step 8) u8((v ushr s).toInt())
            }
            fun u64(v: Long) {
                for (s in 0..56 step 8) u8((v ushr s).toInt())
            }
            fun f32(v: Float) = u32(v.toBits().toLong())
            fun uuid(u: UUID) {
                for (s in 56 downTo 0 step 8) u8((u.mostSignificantBits ushr s).toInt())
                for (s in 56 downTo 0 step 8) u8((u.leastSignificantBits ushr s).toInt())
            }

            u64(0L)
            u16(65535)
            u8(1)
            u32(localId)
            u8(0)
            uuid(fullId)
            u32(0)
            u8(9)
            u8(3)
            u8(0)
            f32(0.5f)
            f32(0.5f)
            f32(0.5f)
            val objData = ByteBuffer.allocate(60).order(ByteOrder.LITTLE_ENDIAN)
            objData.putFloat(128f)
            objData.putFloat(128f)
            objData.putFloat(25f)
            u8(60)
            out.write(objData.array())
            u32(parentId)
            u32(updateFlags)
            u8(0x10)
            u8(1)
            u16(0)
            u16(0)
            u8(100)
            u8(100)
            u8(0)
            u8(0)
            u8(0)
            u8(0)
            u8(0)
            u8(0)
            u8(0)
            u8(0)
            u8(0)
            u16(0)
            u16(0)
            u16(0)
            u16(0)
            u8(0)
            u16(0)
            u16(0)
            u8(0)
            u32(0)
            u8(0)
            u8(0)
            u8(0)
            uuid(UUID(0, 0))
            uuid(SELF_ID)
            f32(0f)
            u8(0)
            f32(0f)
            u8(0)
            repeat(6) { f32(0f) }
            return out.toByteArray()
        }
    }
}
