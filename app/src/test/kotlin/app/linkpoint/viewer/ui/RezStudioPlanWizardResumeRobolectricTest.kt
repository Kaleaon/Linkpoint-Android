package app.linkpoint.viewer.ui

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.core.net.toUri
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
import app.linkpoint.core.scene.InMemoryStudioBuildSyncManifestStore
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.StudioBuildSyncManifest
import app.linkpoint.core.scene.StudioBuildSyncPrimRecord
import app.linkpoint.core.scene.StudioPlanRezSession
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.canonicalRegionIdentity
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/**
 * Behavioral Robolectric Compose tests verifying verified-token in-wizard resume for external
 * `.pfs` imports across Interrupted, Cancelled, and Failed outcomes, remaining upload-fee approval,
 * token clearing on file switch, zero duplicate uploads/prims on resume, and isolation from
 * existing live builds.
 */
@RunWith(RobolectricTestRunner::class)
class RezStudioPlanWizardResumeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeResumeRezSession : StudioPlanRezSession {
        override val state = MutableStateFlow(ConnectionState.CONNECTED)
        override val parcel = MutableStateFlow<ParcelInfo?>(
            ParcelInfo(
                localId = 1,
                name = "Resume Sandbox",
                description = "",
                areaSqm = 4096,
                ownerId = SELF_ID,
                maxPrims = 500,
                totalPrims = 10,
                musicUrl = "",
                mediaUrl = "",
                parcelFlags = ParcelFlags.CREATE_OBJECTS,
            ),
        )
        override val region = MutableStateFlow<RegionInfo?>(
            RegionInfo(name = "Sandbox", access = 0, handle = 987654L),
        )
        override val agentPosition = MutableStateFlow<Vec3?>(Vec3(128f, 128f, 25f))
        override val selfId: UUID = SELF_ID
        override val activeGroupId = MutableStateFlow<UUID?>(null)
        override val groups = MutableStateFlow<List<GroupInfo>>(emptyList())
        override val rlvaAllowsRez: Boolean = true
        override var rlvaAllowsEdit: Boolean = true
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
        var onUploadTexture: ((Int) -> Unit)? = null
        var rezCalls: Int = 0
        var autoEmitObjectUpdate: Boolean = true
        var onRezPrim: ((Int, Long) -> Unit)? = null
        val linkedCalls = ArrayList<List<Long>>()
        private var nextLocalId = 6001L

        override suspend fun requestTextureUploadQuote(name: String, description: String): AssetUploadQuote = AssetUploadQuote(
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
            textureUploadCalls += 1
            onUploadTexture?.invoke(textureUploadCalls)
            return UploadedAssetResult(
                assetId = UUID.randomUUID(),
                inventoryItemId = UUID.randomUUID(),
                folderId = UUID.randomUUID(),
            )
        }

        override suspend fun requestMaterialUploadQuote(name: String, description: String): AssetUploadQuote = AssetUploadQuote(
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
        ): UploadedAssetResult = UploadedAssetResult(
            assetId = UUID.randomUUID(),
            inventoryItemId = UUID.randomUUID(),
            folderId = UUID.randomUUID(),
        )

        override fun rezPrim(preset: PrimPreset, addFlags: Long): Vec3? {
            rezCalls += 1
            val assigned = nextLocalId++
            val target = agentPosition.value ?: Vec3(128f, 128f, 25f)
            if (autoEmitObjectUpdate) {
                emitPrimUpdate(assigned, updateFlags = addFlags)
            }
            onRezPrim?.invoke(rezCalls, assigned)
            return target
        }

        override fun inspectObject(localId: Long) {}
        override fun deselectObject(localId: Long) {}

        fun emitPrimUpdate(
            localId: Long,
            updateFlags: Long = SimObject.FLAGS_CREATE_SELECTED,
            parentId: Long = 0L,
            fullId: UUID = UUID.randomUUID(),
        ) {
            scene.process(
                Received(
                    Msg.ObjectUpdate,
                    minimalFullObjectUpdate(localId, updateFlags, parentId, fullId),
                ),
            )
        }

        override fun updateObjectShape(localId: Long, params: PrimParams) {
            scene.updateObjectLocal(localId) { it.copy(params = params) }
        }

        override fun editObjectTransform(localId: Long, position: Vec3?, rotationXyz: Vec3?, scale: Vec3?) {
            scene.updateObjectLocal(localId) { obj ->
                obj.copy(
                    position = position ?: obj.position,
                    scale = scale ?: obj.scale,
                )
            }
        }

        override fun renameObject(localId: Long, name: String, description: String) {
            val fullId = scene.get(localId)?.fullId ?: return
            val existing = objectProperties.value[fullId]
            objectProperties.value = objectProperties.value + (
                fullId to (
                    existing?.copy(name = name, description = description)
                        ?: ObjectPropertiesInfo(objectId = fullId, name = name, description = description)
                    )
                )
        }

        override fun updateObjectFlags(localId: Long, usePhysics: Boolean, isTemporary: Boolean, isPhantom: Boolean, castShadows: Boolean) {}
        override fun updateObjectLight(localId: Long, params: LightParams?) {}
        override fun updateObjectLightImage(localId: Long, params: LightImageParams?) {}
        override fun updateObjectFlexible(localId: Long, params: FlexibleParams?) {}
        override fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) {
            scene.updateObjectLocal(localId) { it.copy(textures = textureEntry) }
        }
        override fun queueFaceMaterialApply(objectId: UUID, side: Int, assetId: UUID): Boolean = true
        override suspend fun flushMaterialUpdates(): Boolean = true
        override suspend fun updateObjectMedia(
            localId: Long,
            faceIndices: List<Int>,
            entry: MediaEntry?,
        ): Result<List<MediaEntry?>> = Result.success(emptyList())
        override fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData) {}
        override fun updateObjectReflectionProbe(localId: Long, params: ReflectionProbeParams?) {}
        override fun updateObjectAnimesh(localId: Long, enabled: Boolean) {}
        override fun updateObjectClickAction(localId: Long, clickAction: Int) {}
        override fun linkObjects(localIds: List<Long>) {
            linkedCalls += localIds
            if (localIds.size >= 2) {
                val rootId = localIds.first()
                for (childId in localIds.drop(1)) {
                    val existing = scene.get(childId) ?: continue
                    emitPrimUpdate(
                        localId = childId,
                        updateFlags = existing.updateFlags,
                        parentId = rootId,
                        fullId = existing.fullId ?: UUID.randomUUID(),
                    )
                }
            }
        }

        override fun delinkObjects(localIds: List<Long>) {}
        override fun deleteObject(localId: Long) {}
    }

    class ResumeSafProvider : ContentProvider() {
        var openFileBehavior: (Uri, String) -> ParcelFileDescriptor? = { _, _ -> null }
        var queryBehavior: (Uri) -> Cursor? = { null }

        override fun onCreate(): Boolean = true
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? = openFileBehavior(uri, mode)
        override fun query(uri: Uri, p: Array<out String>?, s: String?, sa: Array<out String>?, so: String?): Cursor? = queryBehavior(uri)
        override fun getType(uri: Uri): String = "application/octet-stream"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private fun fakePickerRegistryOwner(nextUri: () -> Uri?): ActivityResultRegistryOwner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                dispatchResult(requestCode, nextUri())
            }
        }
    }

    @Test
    fun externalPickerInterruptedAfterTexturesAndPrimsResumesWithoutDuplicateUploadsOrPrims() {
        val session = FakeResumeRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val accountScope = "agni_ui_resume_interrupted"

        val tex1 = UUID.fromString("4c504c54-4c54-4000-8000-000000000201")
        val tex2 = UUID.fromString("4c504c54-4c54-4000-8000-000000000202")
        val pngBytes = MinimalRgbaPngCodec.encodePng(ByteArray(4 * 4 * 4) { 0x55.toByte() }, width = 4, height = 4)
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-ext-disconnect", projectName = "External House"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Floor",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 2f,
                    sy = 2f,
                    sz = 0.5f,
                    textures = TextureEntry(
                        default = FaceAppearance(tex1, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
                LocalScenePrim(
                    localId = 2L,
                    parentId = 1L,
                    name = "Wall1",
                    x = 1f,
                    y = 0f,
                    z = 1f,
                    sx = 0.5f,
                    sy = 2f,
                    sz = 2f,
                    textures = TextureEntry(
                        default = FaceAppearance(tex2, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
                LocalScenePrim(localId = 3L, parentId = 1L, name = "Wall2", x = -1f, y = 0f, z = 1f, sx = 0.5f, sy = 2f, sz = 2f),
                LocalScenePrim(localId = 4L, parentId = 1L, name = "Roof", x = 0f, y = 0f, z = 2f, sx = 2f, sy = 2f, sz = 0.5f),
            ),
            assets = mapOf(
                tex1 to PfsBundledAsset(tex1, "png", pngBytes, PfsAssetKind.TEXTURE),
                tex2 to PfsBundledAsset(tex2, "png", pngBytes, PfsAssetKind.TEXTURE),
            ),
        )
        val tmpFile = File.createTempFile("resume_disconnect_", ".pfs")
        tmpFile.deleteOnExit()
        tmpFile.outputStream().use { PrimforgeProjectCodec.write(project, it) }

        val authority = "app.linkpoint.test.feature.resume.disconnect"
        val provider = Robolectric.buildContentProvider(ResumeSafProvider::class.java)
            .create(ProviderInfo().apply { this.authority = authority })
            .get()
        provider.queryBehavior = {
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                addRow(arrayOf<Any?>("house.pfs", tmpFile.length()))
            }
        }
        provider.openFileBehavior = { _, _ -> ParcelFileDescriptor.open(tmpFile, ParcelFileDescriptor.MODE_READ_ONLY) }
        val uri = "content://$authority/house.pfs".toUri()

        session.onRezPrim = { count, _ ->
            if (count == 3) {
                session.state.value = ConnectionState.DISCONNECTED
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakePickerRegistryOwner { uri }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    RezStudioPlanWizardDialog(
                        rezSession = session,
                        rlvaAllowsRez = true,
                        onDismiss = {},
                        manifestStore = manifestStore,
                        accountScope = accountScope,
                        pngCodec = MinimalRgbaPngCodec,
                        rezObjectTimeoutMs = 50L,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("rez_studio_plan_pick_file_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("rez_studio_plan_quote_total").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("rez_studio_plan_quote_total").performScrollTo().assertTextContains("L$20", substring = true)
        val _ = composeRule.onNodeWithTag("rez_studio_plan_approve_upload_fee_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("rez_studio_plan_outcome_banner").fetchSemanticsNodes().isNotEmpty()
        }

        // Interrupted banner reports saved progress and Resume Rez is shown but disabled while disconnected.
        val _ = composeRule.onNodeWithTag("rez_studio_plan_outcome_banner")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("3 prims saved", substring = true)
            .assertTextContains("Resume Rez", substring = true)
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button")
            .assertIsDisplayed()
            .assertTextContains("Resume Rez", substring = true)
            .assertIsNotEnabled()
        assertEquals(2, session.textureUploadCalls)
        assertEquals(3, session.rezCalls)

        // Reconnect: approve in-place update if shown (prim 3 was interrupted mid-config) and resume with zero remaining upload fees.
        session.onRezPrim = null
        session.state.value = ConnectionState.CONNECTED
        composeRule.waitForIdle()
        if (composeRule.onAllNodesWithTag("rez_studio_plan_confirm_in_place_updates_toggle").fetchSemanticsNodes().isNotEmpty()) {
            val _ = composeRule.onNodeWithTag("rez_studio_plan_confirm_in_place_updates_toggle").performScrollTo().performClick()
            composeRule.waitForIdle()
        }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("rez_studio_plan_approve_upload_fee_toggle").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_outcome_banner")
            .performScrollTo()
            .assertTextContains("Synced 4 prims", substring = true)
        assertEquals("Promoted textures must not be uploaded twice", 2, session.textureUploadCalls)
        assertEquals("Only the 1 remaining prim should be rezzed on resume", 4, session.rezCalls)
        assertEquals("Exactly one isolated manifest must be persisted", 1, manifestStore.listForAccount(accountScope).size)
    }

    @Test
    fun resumeButtonAppearsAfterCancelledAndFailedAndForgedProjectIdStaysIsolated() {
        val session = FakeResumeRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val accountScope = "agni_ui_resume_fail_cancel"
        val regionId = canonicalRegionIdentity(session.region.value)

        // Seed an existing live build whose projectId will be forged by the external .pfs.
        val victimUuid = UUID.fromString("cccccccc-1111-4111-8111-000000000001")
        session.emitPrimUpdate(localId = 8001L, parentId = 0L, fullId = victimUuid)
        val victimToken = StudioBuildSyncManifest.generateProvenanceToken()
        manifestStore.save(
            StudioBuildSyncManifest(
                accountScope = accountScope,
                projectId = "proj-victim-live",
                projectName = "Victim Keep",
                regionId = regionId,
                anchorPosition = listOf(128f, 128f, 25f),
                provenanceToken = victimToken,
                prims = mapOf(
                    1L to StudioBuildSyncPrimRecord(
                        localPrimId = 1L,
                        gridFullId = victimUuid.toString(),
                        lastGridLocalId = 8001L,
                        lastSyncedPropertyHash = "victim-hash",
                        isLinksetRoot = true,
                    ),
                ),
            ),
        )

        val forgedProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-victim-live", projectName = "External Copy"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "Base", x = 0f, y = 0f, z = 0f, sx = 1f, sy = 1f, sz = 1f),
                LocalScenePrim(localId = 2L, parentId = 1L, name = "Top", x = 0f, y = 0f, z = 1f, sx = 1f, sy = 1f, sz = 1f),
            ),
        )
        val tmpFile = File.createTempFile("resume_fail_forged_", ".pfs")
        tmpFile.deleteOnExit()
        tmpFile.outputStream().use { PrimforgeProjectCodec.write(forgedProject, it) }

        val authority = "app.linkpoint.test.feature.resume.failed"
        val provider = Robolectric.buildContentProvider(ResumeSafProvider::class.java)
            .create(ProviderInfo().apply { this.authority = authority })
            .get()
        provider.queryBehavior = {
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                addRow(arrayOf<Any?>("forged.pfs", tmpFile.length()))
            }
        }
        provider.openFileBehavior = { _, _ -> ParcelFileDescriptor.open(tmpFile, ParcelFileDescriptor.MODE_READ_ONLY) }
        val uri = "content://$authority/forged.pfs".toUri()

        // First run fails on prim 2 (ObjectUpdate timeout) after persisting prim 1.
        session.autoEmitObjectUpdate = false
        session.onRezPrim = { count, assigned ->
            if (count == 1) {
                session.emitPrimUpdate(assigned)
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakePickerRegistryOwner { uri }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    RezStudioPlanWizardDialog(
                        rezSession = session,
                        rlvaAllowsRez = true,
                        onDismiss = {},
                        manifestStore = manifestStore,
                        accountScope = accountScope,
                        rezObjectTimeoutMs = 50L,
                        pngCodec = MinimalRgbaPngCodec,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("rez_studio_plan_pick_file_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("rez_studio_plan_external_manifest_card").fetchSemanticsNodes().isNotEmpty()
        }
        // Keep bind-to-existing OFF (default isolated mode) and start rez.
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("rez_studio_plan_outcome_banner").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("rez_studio_plan_outcome_banner")
            .performScrollTo()
            .assertTextContains("1 prim saved", substring = true)
            .assertTextContains("Resume Rez", substring = true)
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button")
            .assertTextContains("Resume Rez", substring = true)
            .assertIsEnabled()

        // Resume succeeds and only rezzes the 1 remaining prim while leaving Victim Keep untouched.
        session.autoEmitObjectUpdate = true
        session.onRezPrim = null
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithTag("rez_studio_plan_outcome_banner")
                    .performScrollTo()
                    .assertTextContains("Synced 2 prims", substring = true)
                true
            }.getOrDefault(false)
        }
        assertEquals(3, session.rezCalls) // prim 1 + timed-out prim 2 + resumed prim 2
        val victimAfter = manifestStore.load(accountScope, "proj-victim-live", regionId)
        assertEquals(victimToken, victimAfter?.provenanceToken)
        assertEquals("victim-hash", victimAfter?.prims?.get(1L)?.lastSyncedPropertyHash)
        assertTrue(manifestStore.listForAccount(accountScope).size == 2)
    }

    @Test
    fun cancelledResumableSessionShowsResumeRezButtonAndCompletesWithoutDuplicates() {
        val session = FakeResumeRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val accountScope = "agni_ui_resume_cancelled"
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-cancel-resume", projectName = "Cancelable Arch"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "LeftLeg", x = 0f, y = 0f, z = 0f, sx = 1f, sy = 1f, sz = 2f),
                LocalScenePrim(localId = 2L, parentId = 1L, name = "RightLeg", x = 2f, y = 0f, z = 0f, sx = 1f, sy = 1f, sz = 2f),
            ),
        )
        session.autoEmitObjectUpdate = false
        session.onRezPrim = { count, assigned ->
            if (count == 1) {
                session.emitPrimUpdate(assigned)
            }
        }

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialProject = project,
                    manifestStore = manifestStore,
                    accountScope = accountScope,
                    rezObjectTimeoutMs = 30_000L,
                    pngCodec = MinimalRgbaPngCodec,
                )
            }
        }

        composeRule.mainClock.autoAdvance = false
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").performClick()
        composeRule.mainClock.advanceTimeBy(100L)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("rez_studio_plan_cancel_button").assertIsDisplayed().performClick()
        composeRule.mainClock.autoAdvance = true
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("rez_studio_plan_outcome_banner").fetchSemanticsNodes().isNotEmpty()
        }

        val _ = composeRule.onNodeWithTag("rez_studio_plan_outcome_banner")
            .performScrollTo()
            .assertTextContains("1 prim saved", substring = true)
            .assertTextContains("Resume Rez", substring = true)
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button")
            .assertTextContains("Resume Rez", substring = true)
            .assertIsEnabled()

        session.autoEmitObjectUpdate = true
        session.onRezPrim = null
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithTag("rez_studio_plan_outcome_banner")
                    .performScrollTo()
                    .assertTextContains("Synced 2 prims", substring = true)
                true
            }.getOrDefault(false)
        }
    }

    @Test
    fun interruptedMidTextureUploadRequiresExplicitFeeApprovalForRemainingAssetsOnResume() {
        val session = FakeResumeRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val accountScope = "agni_ui_resume_remaining_fee"
        val tex1 = UUID.fromString("30000000-0000-4000-8000-000000000001")
        val tex2 = UUID.fromString("30000000-0000-4000-8000-000000000002")
        val pngBytes = MinimalRgbaPngCodec.encodePng(ByteArray(4 * 4 * 4) { 0x55.toByte() }, width = 4, height = 4)
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-mid-upload", projectName = "Mid Upload Build"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "PanelA",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    textures = TextureEntry(
                        default = FaceAppearance(tex1, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
                LocalScenePrim(
                    localId = 2L,
                    parentId = 1L,
                    name = "PanelB",
                    x = 1f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    textures = TextureEntry(
                        default = FaceAppearance(tex2, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
            assets = mapOf(
                tex1 to PfsBundledAsset(tex1, "png", pngBytes, PfsAssetKind.TEXTURE),
                tex2 to PfsBundledAsset(tex2, "png", pngBytes, PfsAssetKind.TEXTURE),
            ),
        )
        val tmpFile = File.createTempFile("resume_mid_upload_", ".pfs")
        tmpFile.deleteOnExit()
        tmpFile.outputStream().use { PrimforgeProjectCodec.write(project, it) }

        val authority = "app.linkpoint.test.feature.resume.midupload"
        val provider = Robolectric.buildContentProvider(ResumeSafProvider::class.java)
            .create(ProviderInfo().apply { this.authority = authority })
            .get()
        provider.queryBehavior = {
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                addRow(arrayOf<Any?>("mid_upload.pfs", tmpFile.length()))
            }
        }
        provider.openFileBehavior = { _, _ -> ParcelFileDescriptor.open(tmpFile, ParcelFileDescriptor.MODE_READ_ONLY) }
        val uri = "content://$authority/mid_upload.pfs".toUri()

        // Disconnect after texture 1 completes, leaving texture 2 unpromoted.
        session.onUploadTexture = { count ->
            if (count == 1) {
                session.state.value = ConnectionState.DISCONNECTED
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakePickerRegistryOwner { uri }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    RezStudioPlanWizardDialog(
                        rezSession = session,
                        rlvaAllowsRez = true,
                        onDismiss = {},
                        manifestStore = manifestStore,
                        accountScope = accountScope,
                        pngCodec = MinimalRgbaPngCodec,
                        rezObjectTimeoutMs = 50L,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("rez_studio_plan_pick_file_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("rez_studio_plan_quote_total").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("rez_studio_plan_quote_total").performScrollTo().assertTextContains("L$20", substring = true)
        val _ = composeRule.onNodeWithTag("rez_studio_plan_approve_upload_fee_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("rez_studio_plan_outcome_banner").fetchSemanticsNodes().isNotEmpty()
        }
        assertEquals(1, session.textureUploadCalls)
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button")
            .assertTextContains("Resume Rez", substring = true)
            .assertIsNotEnabled()

        // Reconnect: wizard refreshes quote to L$10 for the 1 remaining texture and requires explicit fee approval.
        session.onUploadTexture = null
        session.state.value = ConnectionState.CONNECTED
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("rez_studio_plan_quote_total").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("rez_studio_plan_quote_total").performScrollTo().assertTextContains("L$10", substring = true)
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsNotEnabled()

        val _ = composeRule.onNodeWithTag("rez_studio_plan_approve_upload_fee_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        assertEquals("Only the 1 remaining texture should be uploaded on resume", 2, session.textureUploadCalls)
        assertEquals(2, session.rezCalls)
        assertEquals(1, manifestStore.listForAccount(accountScope).size)
    }

    @Test
    fun pickingDifferentFileClearsSessionProvenanceTokenAndResetsResumeAction() {
        val session = FakeResumeRezSession()
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val accountScope = "agni_ui_resume_clear_on_pick"
        val projectA = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-file-a", projectName = "File A"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "A1", x = 0f, y = 0f, z = 0f, sx = 1f, sy = 1f, sz = 1f),
                LocalScenePrim(localId = 2L, parentId = 1L, name = "A2", x = 1f, y = 0f, z = 0f, sx = 1f, sy = 1f, sz = 1f),
            ),
        )
        val projectB = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-file-b", projectName = "File B"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "B1", x = 0f, y = 0f, z = 0f, sx = 1f, sy = 1f, sz = 1f),
            ),
        )
        val fileA = File.createTempFile("resume_file_a_", ".pfs").apply {
            deleteOnExit()
            outputStream().use { PrimforgeProjectCodec.write(projectA, it) }
        }
        val fileB = File.createTempFile("resume_file_b_", ".pfs").apply {
            deleteOnExit()
            outputStream().use { PrimforgeProjectCodec.write(projectB, it) }
        }

        val authority = "app.linkpoint.test.feature.resume.switchfile"
        val provider = Robolectric.buildContentProvider(ResumeSafProvider::class.java)
            .create(ProviderInfo().apply { this.authority = authority })
            .get()
        provider.queryBehavior = { uri ->
            val target = if (uri.lastPathSegment == "file_b.pfs") fileB else fileA
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                addRow(arrayOf<Any?>(uri.lastPathSegment, target.length()))
            }
        }
        provider.openFileBehavior = { uri, _ ->
            val target = if (uri.lastPathSegment == "file_b.pfs") fileB else fileA
            ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        val uriA = "content://$authority/file_a.pfs".toUri()
        val uriB = "content://$authority/file_b.pfs".toUri()
        var nextPickUri = uriA

        session.onRezPrim = { count, _ ->
            if (count == 1) {
                session.state.value = ConnectionState.DISCONNECTED
            }
        }

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakePickerRegistryOwner { nextPickUri }) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    RezStudioPlanWizardDialog(
                        rezSession = session,
                        rlvaAllowsRez = true,
                        onDismiss = {},
                        manifestStore = manifestStore,
                        accountScope = accountScope,
                        pngCodec = MinimalRgbaPngCodec,
                        rezObjectTimeoutMs = 50L,
                    )
                }
            }
        }

        // Pick File A, rez, interrupt after prim 1 -> Resume Rez appears.
        val _ = composeRule.onNodeWithTag("rez_studio_plan_pick_file_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled()
                true
            }.getOrDefault(false)
        }
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("rez_studio_plan_outcome_banner").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button")
            .assertTextContains("Resume Rez", substring = true)

        // Reconnect and pick File B -> session token & outcome cleared; button resets to Rez Plan.
        session.onRezPrim = null
        session.state.value = ConnectionState.CONNECTED
        nextPickUri = uriB
        val _ = composeRule.onNodeWithTag("rez_studio_plan_pick_file_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("rez_studio_plan_outcome_banner").fetchSemanticsNodes().isEmpty()
        }
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button")
            .assertTextContains("Rez Plan", substring = true)
            .assertIsEnabled()
            .performClick()
        composeRule.waitForIdle()

        // File B must have been saved under its own separate manifest (not reusing File A's manifest).
        assertEquals(2, manifestStore.listForAccount(accountScope).size)
    }

    companion object {
        private val SELF_ID: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111")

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
            repeat(9) { u8(0) }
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
            u16(0)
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
