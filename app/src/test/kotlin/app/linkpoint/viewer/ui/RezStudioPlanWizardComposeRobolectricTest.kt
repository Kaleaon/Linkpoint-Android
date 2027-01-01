package app.linkpoint.viewer.ui

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertRangeInfoEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.DecodedLocalTextureRgba
import app.linkpoint.core.image.LocalTexturePngCodec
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
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.InMemoryStudioBuildSyncManifestStore
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.OfflineLandImpactEstimator
import app.linkpoint.core.scene.OverridePayload
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.StudioBuildConflictResolution
import app.linkpoint.core.scene.StudioBuildSyncManifest
import app.linkpoint.core.scene.StudioBuildSyncPrimRecord
import app.linkpoint.core.scene.StudioPlan
import app.linkpoint.core.scene.StudioPlanCodec
import app.linkpoint.core.scene.StudioPlanLocalTexture
import app.linkpoint.core.scene.StudioPlanPrim
import app.linkpoint.core.scene.StudioPlanRezCoordinator
import app.linkpoint.core.scene.StudioPlanRezPhase
import app.linkpoint.core.scene.StudioPlanRezProgress
import app.linkpoint.core.scene.StudioPlanRezSession
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.canonicalRegionIdentity
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PfsReadLimits
import app.linkpoint.core.sim.PrimforgeProject
import app.linkpoint.core.sim.PrimforgeProjectCodec
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OfflineOutboxError
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.FileNotFoundException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Behavioral Robolectric Compose tests for [RezStudioPlanWizardDialog]: parcel preflight gating,
 * texture upload fee quoting, sequential rez + root-first link completion, and mid-stream cancel.
 */
@RunWith(RobolectricTestRunner::class)
class RezStudioPlanWizardComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeUiRezSession(
        initialParcel: ParcelInfo?,
    ) : StudioPlanRezSession {
        override val state = MutableStateFlow(ConnectionState.CONNECTED)
        override val parcel = MutableStateFlow(initialParcel)
        override val region = MutableStateFlow<RegionInfo?>(
            RegionInfo(name = "Sandbox", access = 0, handle = 123456L),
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

        val linkedCalls = ArrayList<List<Long>>()
        val delinkedCalls = ArrayList<List<Long>>()
        val deletedCalls = ArrayList<Long>()
        var uploadPricePerAsset: Int = 10
        var textureUploadCalls: Int = 0
        var materialUploadCalls: Int = 0
        var autoEmitObjectUpdate: Boolean = true
        var autoUpdateSceneOnDelink: Boolean = true
        var autoApplyLinkToScene: Boolean = true
        var flushMaterialUpdatesResult: Boolean = true
        var updateObjectMediaResult: Boolean = true
        var onRezPrim: ((Int, Long) -> Unit)? = null
        var onRequestTextureUploadQuote: (suspend (String) -> Unit)? = null
        private var nextLocalId = 5001L
        private var rezCalls = 0

        override suspend fun requestTextureUploadQuote(
            name: String,
            description: String,
        ): AssetUploadQuote {
            onRequestTextureUploadQuote?.invoke(name)
            return AssetUploadQuote(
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
        }

        override suspend fun uploadTexture(
            name: String,
            imageBytes: ByteArray,
            description: String,
            quote: AssetUploadQuote?,
        ): UploadedAssetResult {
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
                    minimalFullObjectUpdate(localId, updateFlags = updateFlags, parentId = parentId, fullId = fullId),
                ),
            )
        }

        override fun updateObjectShape(localId: Long, params: PrimParams) {}
        override fun editObjectTransform(localId: Long, position: Vec3?, rotationXyz: Vec3?, scale: Vec3?) {}
        override fun renameObject(localId: Long, name: String, description: String) {}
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
        override suspend fun flushMaterialUpdates(): Boolean = flushMaterialUpdatesResult
        override suspend fun updateObjectMedia(
            localId: Long,
            faceEntries: Map<Int, MediaEntry?>,
        ): Result<List<MediaEntry?>> = if (updateObjectMediaResult) {
            Result.success(emptyList())
        } else {
            Result.failure(IllegalStateException("ObjectMedia failed"))
        }
        override fun updateObjectPhysics(localId: Long, physics: ObjectPhysicsData) {}
        override fun updateObjectReflectionProbe(localId: Long, params: ReflectionProbeParams?) {}
        override fun updateObjectAnimesh(localId: Long, enabled: Boolean) {}
        override fun updateObjectClickAction(localId: Long, clickAction: Int) {}
        override fun linkObjects(localIds: List<Long>) {
            linkedCalls += localIds
            if (autoApplyLinkToScene && localIds.size >= 2) {
                val rootId = localIds.first()
                for (childId in localIds.drop(1)) {
                    val existing = scene.get(childId) ?: continue
                    emitPrimUpdate(
                        localId = existing.localId,
                        updateFlags = existing.updateFlags,
                        parentId = rootId,
                        fullId = existing.fullId ?: UUID.randomUUID(),
                    )
                }
            }
        }

        override fun delinkObjects(localIds: List<Long>) {
            delinkedCalls += localIds
            if (autoUpdateSceneOnDelink) {
                for (id in localIds) {
                    val existing = scene.get(id) ?: continue
                    emitPrimUpdate(
                        localId = existing.localId,
                        updateFlags = existing.updateFlags,
                        parentId = 0L,
                        fullId = existing.fullId ?: UUID.randomUUID(),
                    )
                }
            }
        }

        override fun deleteObject(localId: Long) {
            deletedCalls += localId
        }
    }

    @Test
    fun preflightBlocksRezButtonWhenParcelDeniesCreationOrLacksCapacity() {
        val blockedParcel = ParcelInfo(
            localId = 1,
            name = "Protected Land",
            description = "",
            areaSqm = 512,
            ownerId = OTHER_ID,
            maxPrims = 100,
            totalPrims = 99,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = 0L,
        )
        val session = FakeUiRezSession(blockedParcel)
        val plan = StudioPlan(
            name = "Gazebo",
            prims = List(3) { StudioPlanPrim(name = "Pillar $it") },
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialPlan = plan,
                )
            }
        }

        composeRule.onNodeWithTag("rez_studio_plan_wizard_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("rez_studio_plan_parcel_name").performScrollTo().assertTextContains("Protected Land", substring = true)
        composeRule.onNodeWithTag("rez_studio_plan_blocker_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("rez_studio_plan_rez_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .assertIsNotEnabled()
    }

    @Test
    fun readyPlanQuotesFeesAndRezzesMultiPrimLinkset() {
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Open Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 25,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(sandboxParcel)
        val localTexId = UUID.fromString("4c504c54-4c54-4000-8000-000000000011")
        val plan = StudioPlan(
            name = "Signpost",
            rootIndex = 1,
            prims = listOf(
                StudioPlanPrim(
                    name = "Board",
                    textures = TextureEntry(
                        default = FaceAppearance(localTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
                StudioPlanPrim(name = "Post"),
            ),
            localTextures = listOf(
                StudioPlanLocalTexture(
                    localTextureId = localTexId,
                    name = "Wood",
                    imageBytes = byteArrayOf(1, 2, 3),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialPlan = plan,
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rez_studio_plan_quote_total").performScrollTo().assertTextContains("L$10", substring = true)
        composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsNotEnabled()

        composeRule.onNodeWithTag("rez_studio_plan_approve_upload_fee_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("rez_studio_plan_outcome_banner")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("2", substring = true)
        assertEquals(listOf(listOf(5002L, 5001L)), session.linkedCalls)
    }

    @Test
    fun cancelMidStreamStopsStreamingAndShowsPartialRezCount() {
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Open Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(sandboxParcel)
        session.autoEmitObjectUpdate = false
        session.onRezPrim = { count, assigned ->
            if (count == 1) {
                session.emitPrimUpdate(assigned)
            }
        }
        val plan = StudioPlan(
            name = "Bridge",
            prims = List(4) { StudioPlanPrim(name = "Segment $it") },
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialPlan = plan,
                    rezObjectTimeoutMs = 30_000L,
                )
            }
        }

        composeRule.mainClock.autoAdvance = false
        composeRule.onNodeWithTag("rez_studio_plan_rez_button").performClick()
        composeRule.mainClock.advanceTimeBy(100L)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("rez_studio_plan_cancel_button")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("rez_studio_plan_outcome_banner")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("1", substring = true)
        assertTrue(session.linkedCalls.isEmpty())
    }

    @Test
    fun preflightShowsCompatibilityWarningsForNonWireEditableProperties() {
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Open Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(sandboxParcel)
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-compat", projectName = "Fountain"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Basin",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    text = "Click for water",
                    particles = ParticleParams(
                        partFlags = 0L,
                        pattern = 1,
                        maxAge = 0f,
                        startAge = 0f,
                        innerAngle = 0f,
                        outerAngle = 0.5f,
                        burstRate = 0.1f,
                        burstRadius = 0.2f,
                        burstSpeedMin = 0.5f,
                        burstSpeedMax = 1.0f,
                        burstPartCount = 4,
                        angularVelocity = Vec3.ZERO,
                        partAcceleration = Vec3(0f, 0f, -1f),
                        textureId = UUID(0L, 0L),
                        targetId = UUID(0L, 0L),
                        dataFlags = 0L,
                        partMaxAge = 2f,
                        startColor = floatArrayOf(1f, 1f, 1f, 1f),
                        endColor = floatArrayOf(1f, 1f, 1f, 0f),
                        startScaleX = 0.2f,
                        startScaleY = 0.2f,
                        endScaleX = 0.4f,
                        endScaleY = 0.4f,
                    ),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialProject = project,
                )
            }
        }

        composeRule.onNodeWithTag("rez_studio_plan_compat_warning_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("rez_studio_plan_compat_warning_1").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled()
    }

    @Test
    fun stagedContentsAndMissingRegionCapabilitiesRenderLocalizedPreflightBanners() {
        val session = FakeUiRezSession(
            initialParcel = ParcelInfo(
                localId = 1,
                name = "Limited OpenSim Parcel",
                description = "",
                areaSqm = 1024,
                ownerId = SELF_ID,
                maxPrims = 100,
                totalPrims = 10,
                musicUrl = "",
                mediaUrl = "",
                parcelFlags = ParcelFlags.CREATE_OBJECTS,
            ),
        )
        session.capabilities.value = emptyMap()

        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "compat-staged-caps", projectName = "Staged & Caps"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Kiosk",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    taskInventory = listOf(
                        TaskInventoryItem(
                            itemId = UUID.randomUUID(),
                            parentId = UUID(0L, 1L),
                            assetId = UUID.randomUUID(),
                            name = "Setup.lsl",
                            description = "",
                            assetType = 10,
                            invType = 10,
                        ),
                    ),
                    faceMaterialOverrides = mapOf(0 to MaterialOverride(metallicFactor = 0.5f)),
                    faceLegacyMaterials = mapOf(0 to LegacyMaterial(specExp = 80)),
                    mediaEntries = listOf(MediaEntry(homeUrl = "https://example.invalid")),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialProject = project,
                )
            }
        }

        composeRule.onNodeWithTag("rez_studio_plan_compat_warning_0")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("staged contents", substring = true, ignoreCase = true)
        composeRule.onNodeWithTag("rez_studio_plan_compat_warning_1")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("PBR material editing", substring = true)
        composeRule.onNodeWithTag("rez_studio_plan_compat_warning_2")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("legacy material editing", substring = true)
        composeRule.onNodeWithTag("rez_studio_plan_compat_warning_3")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Shared Media", substring = true)
        composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled()
    }

    @Test
    fun conflictDetectedShowsSkipAndOverwriteActionsAndResumes() {
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Open Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(sandboxParcel)
        session.emitPrimUpdate(localId = 5001L)
        val liveObj = session.scene.get(5001L)!!
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val regionIdentity = canonicalRegionIdentity(session.region.value)
        manifestStore.save(
            StudioBuildSyncManifest(
                accountScope = "agni_builder",
                projectId = "proj-conflict",
                projectName = "Statue",
                regionId = regionIdentity,
                prims = mapOf(
                    1L to StudioBuildSyncPrimRecord(
                        localPrimId = 1L,
                        gridFullId = liveObj.fullId.toString(),
                        lastGridLocalId = 5001L,
                        lastSyncedPropertyHash = "stale-hash-indicating-remote-drift",
                        lastLivePropertyHash = "stale-live-hash-indicating-remote-drift",
                        isLinksetRoot = true,
                    ),
                ),
            ),
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-conflict", projectName = "Statue"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Statue",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialProject = project,
                    manifestStore = manifestStore,
                    accountScope = "agni_builder",
                )
            }
        }

        composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("rez_studio_plan_conflict_skip_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("rez_studio_plan_conflict_overwrite_button").performScrollTo().assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("rez_studio_plan_outcome_banner").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun disconnectedReviewShowsAdvisoryLandImpactAndBudgetWarningWhileBlockingRez() {
        val session = FakeUiRezSession(initialParcel = null)
        session.state.value = ConnectionState.DISCONNECTED
        val complexPlan = StudioPlan(
            name = "Twisted Arch",
            prims = List(3) { idx ->
                StudioPlanPrim(
                    name = "Torus $idx",
                    preset = PrimPreset.TORUS,
                    params = PrimParams(
                        pathCurve = 0x20,
                        profileCurve = 0,
                        profileHollow = 0.5f,
                        twist = 0.9f,
                    ),
                    scale = Vec3(2f, 2f, 2f),
                )
            },
        )

        val complexProjectBase = complexPlan.toPrimforgeProject()
        val complexProject = complexProjectBase.copy(
            prims = complexProjectBase.prims.mapIndexed { idx, prim ->
                if (idx == 0) prim.copy(materialIds = listOf(UUID(1L, 1L))) else prim
            },
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialProject = complexProject,
                    initialTargetParcelBudget = 5,
                )
            }
        }

        composeRule.onNodeWithTag("rez_studio_plan_advisory_li").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("rez_studio_plan_advisory_weights").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("rez_studio_plan_budget_status").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("rez_studio_plan_advisory_li_warning").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("rez_studio_plan_blocker_0").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsNotEnabled()
    }

    @Test
    fun connectedPreflightShowsAdvisoryLandImpactWarningWhenEstimateExceedsRemainingCapacity() {
        val tightParcel = ParcelInfo(
            localId = 1,
            name = "Small Parcel",
            description = "",
            areaSqm = 512,
            ownerId = SELF_ID,
            maxPrims = 100,
            totalPrims = 92, // 8 remaining slots: raw prim count (3) fits, but mesh-accounted twisted tori LI > 8
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(tightParcel)
        val complexPlan = StudioPlan(
            name = "Twisted Fountain",
            prims = List(3) { idx ->
                StudioPlanPrim(
                    name = "Torus $idx",
                    preset = PrimPreset.TORUS,
                    params = PrimParams(
                        pathCurve = 0x20,
                        profileCurve = 0,
                        profileHollow = 0.5f,
                        twist = 0.9f,
                    ),
                    scale = Vec3(2f, 2f, 2f),
                )
            },
        )
        val complexProjectBase = complexPlan.toPrimforgeProject()
        val complexProject = complexProjectBase.copy(
            prims = complexProjectBase.prims.mapIndexed { idx, prim ->
                if (idx == 0) prim.copy(materialIds = listOf(UUID(1L, 1L))) else prim
            },
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialProject = complexProject,
                )
            }
        }

        composeRule.onNodeWithTag("rez_studio_plan_advisory_li").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("rez_studio_plan_advisory_li_warning").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled()
    }
    private class FakeStudioPlanSafProvider : ContentProvider() {
        var openFileCount: Int = 0
        var queryBehavior: (Uri) -> Cursor? = { null }
        var openFileBehavior: (Uri, String) -> ParcelFileDescriptor? = { _, _ -> null }

        override fun onCreate(): Boolean = true

        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
            openFileCount++
            return openFileBehavior(uri, mode)
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? = queryBehavior(uri)

        override fun getType(uri: Uri): String? = "application/json"
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private fun fakePickerRegistryOwner(uriToReturn: Uri): ActivityResultRegistryOwner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?,
            ) {
                val _ = dispatchResult(requestCode, uriToReturn)
            }
        }
    }

    @Test
    fun filePickerRejectsOversizedStudioPlanWithoutOpeningStreamAndClearsSelectedPlan() {
        val authority = "app.linkpoint.test.studioplan.oversized"
        val info = ProviderInfo().apply { this.authority = authority }
        val provider = Robolectric.buildContentProvider(FakeStudioPlanSafProvider::class.java)
            .create(info)
            .get()
        provider.queryBehavior = {
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                addRow(arrayOf<Any?>("huge.pfs", StudioPlanCodec.MAX_PLAN_BYTES + 1L))
            }
        }
        val oversizedUri = "content://$authority/huge.pfs".toUri()
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Open Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(sandboxParcel)
        val initialPlan = StudioPlan(name = "Existing Plan", prims = listOf(StudioPlanPrim(name = "Box")))

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakePickerRegistryOwner(oversizedUri)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    RezStudioPlanWizardDialog(
                        rezSession = session,
                        rlvaAllowsRez = true,
                        onDismiss = {},
                        initialPlan = initialPlan,
                    )
                }
            }
        }

        composeRule.onNodeWithTag("rez_studio_plan_pick_file_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            runCatching {
                composeRule.onNodeWithTag("rez_studio_plan_load_error").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("rez_studio_plan_load_error")
            .performScrollTo()
            .assertTextContains("16 MB", substring = true)
        composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsNotEnabled()
        assertEquals(0, provider.openFileCount)
    }

    @Test
    fun filePickerReportsUnreadableStudioPlanUriAndClearsSelectedPlan() {
        val authority = "app.linkpoint.test.studioplan.unreadable"
        val info = ProviderInfo().apply { this.authority = authority }
        val provider = Robolectric.buildContentProvider(FakeStudioPlanSafProvider::class.java)
            .create(info)
            .get()
        provider.queryBehavior = {
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                addRow(arrayOf<Any?>("offline.pfs", 256L))
            }
        }
        provider.openFileBehavior = { _, _ -> throw FileNotFoundException("offline document") }
        val unreadableUri = "content://$authority/offline.pfs".toUri()
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Open Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(sandboxParcel)
        val initialPlan = StudioPlan(name = "Existing Plan", prims = listOf(StudioPlanPrim(name = "Box")))

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakePickerRegistryOwner(unreadableUri)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    RezStudioPlanWizardDialog(
                        rezSession = session,
                        rlvaAllowsRez = true,
                        onDismiss = {},
                        initialPlan = initialPlan,
                    )
                }
            }
        }

        composeRule.onNodeWithTag("rez_studio_plan_pick_file_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            runCatching {
                composeRule.onNodeWithTag("rez_studio_plan_load_error").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("rez_studio_plan_load_error")
            .performScrollTo()
            .assertTextContains("Could not read .pfs plan", substring = true)
        composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsNotEnabled()
    }

    @Test
    fun preflightBlocksOversizedLinksetOver255PrimsAndRendersBanner() {
        val parcel = ParcelInfo(
            localId = 1,
            name = "Large Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 1000,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(parcel)
        val oversizedProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-260", projectName = "Mega Tower"),
            regionName = "Sandbox",
            prims = (1..260).map { idx ->
                LocalScenePrim(
                    localId = idx.toLong(),
                    name = "Block $idx",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    parentId = if (idx == 1) 0L else 1L,
                )
            },
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialProject = oversizedProject,
                )
            }
        }

        composeRule.onNodeWithTag("rez_studio_plan_blocker_0")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("260", substring = true)
            .assertTextContains("255", substring = true)
        composeRule.onNodeWithTag("rez_studio_plan_rez_button")
            .assertIsDisplayed()
            .assertIsNotEnabled()
    }

    @Test
    fun wizardSurfacesRemovedPrimCountDefaultsToUntrackOnlyAndSupportsDeleteRemoteOptIn() {
        val parcel = ParcelInfo(
            localId = 1,
            name = "Builder Parcel",
            description = "",
            areaSqm = 1024,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(parcel)
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val accountScope = "agni_ui_removed"
        val rootUuid = UUID.fromString("aaaaaaaa-1111-4111-8111-000000000001")
        val removedUuid = UUID.fromString("aaaaaaaa-1111-4111-8111-000000000002")
        session.emitPrimUpdate(localId = 6001L, parentId = 0L, fullId = rootUuid)
        session.emitPrimUpdate(localId = 6002L, parentId = 6001L, fullId = removedUuid)

        val regionId = canonicalRegionIdentity(session.region.value)
        manifestStore.save(
            StudioBuildSyncManifest(
                accountScope = accountScope,
                projectId = "proj-ui-removed",
                projectName = "Kiosk",
                regionId = regionId,
                anchorPosition = listOf(128f, 128f, 25f),
                prims = mapOf(
                    1L to StudioBuildSyncPrimRecord(
                        localPrimId = 1L,
                        gridFullId = rootUuid.toString(),
                        lastGridLocalId = 6001L,
                        lastSyncedPropertyHash = "hash-1",
                        isLinksetRoot = true,
                    ),
                    2L to StudioBuildSyncPrimRecord(
                        localPrimId = 2L,
                        gridFullId = removedUuid.toString(),
                        lastGridLocalId = 6002L,
                        lastSyncedPropertyHash = "hash-2",
                        isLinksetRoot = false,
                    ),
                ),
            ),
        )

        val shrunkProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-ui-removed", projectName = "Kiosk"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Root",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    parentId = 0L,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialProject = shrunkProject,
                    manifestStore = manifestStore,
                    accountScope = accountScope,
                )
            }
        }

        composeRule.onNodeWithTag("rez_studio_plan_removed_prims_count")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("1", substring = true)

        // Opt into DELETE_REMOTE via the switch row, confirm the in-place update gate, then trigger sync.
        composeRule.onNodeWithTag("rez_studio_plan_delete_remote_toggle")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        composeRule.onNodeWithTag("rez_studio_plan_update_in_place_count")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("1", substring = true)
        composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsNotEnabled()
        composeRule.onNodeWithTag("rez_studio_plan_confirm_in_place_updates_toggle")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        composeRule.onNodeWithTag("rez_studio_plan_rez_button")
            .assertIsEnabled()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            session.deletedCalls.isNotEmpty()
        }
        assertEquals(listOf(listOf(6002L)), session.delinkedCalls)
        assertEquals(listOf(6002L), session.deletedCalls)

        composeRule.onNodeWithTag("rez_studio_plan_outcome_deleted_banner")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("1", substring = true)
    }

    @Test
    fun wideLinksetExceeding54mDisplaysLocalizedBlockerAndDisablesRez() {
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Open Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(sandboxParcel)
        val wideProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-ui-wide", projectName = "Wide Bridge"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Root Pier",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    parentId = 0L,
                ),
                LocalScenePrim(
                    localId = 2L,
                    name = "Far Pier",
                    x = 188f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    parentId = 1L,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialProject = wideProject,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("rez_studio_plan_blocker_0")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("60.0", substring = true)
            .assertTextContains("54", substring = true)
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button")
            .assertIsDisplayed()
            .assertIsNotEnabled()
    }

    @Test
    fun unconfirmedLinksetDisplaysWarningBannerInOutcomeSection() {
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Open Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(sandboxParcel)
        session.autoApplyLinkToScene = false
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-ui-unconfirmed-link", projectName = "Unconfirmed Linkset"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Root",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    parentId = 0L,
                ),
                LocalScenePrim(
                    localId = 2L,
                    name = "Child",
                    x = 1f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    parentId = 1L,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialProject = project,
                    rezObjectTimeoutMs = 50L,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button")
            .assertIsEnabled()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("rez_studio_plan_outcome_linkset_warning_banner")
                .fetchSemanticsNodes().isNotEmpty()
        }

        val _ = composeRule.onNodeWithTag("rez_studio_plan_outcome_linkset_warning_banner")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("1", substring = true)
    }

    @Test
    fun aggressiveTrimMemoryPreservesSuppliedInMemoryPlanAndClearsQuote() {
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Open Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(sandboxParcel)
        val localTexId = UUID.randomUUID()
        val plan = StudioPlan(
            name = "Idle Studio Build",
            prims = listOf(
                StudioPlanPrim(
                    name = "Board",
                    textures = TextureEntry(
                        default = FaceAppearance(localTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
            localTextures = listOf(
                StudioPlanLocalTexture(
                    localTextureId = localTexId,
                    name = "Wood",
                    imageBytes = byteArrayOf(1, 2, 3),
                ),
            ),
        )
        val trimFlow = MutableStateFlow(ViewerHost.MemoryTrimEvent())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialPlan = plan,
                    deviceTierDefaults = DeviceTierDefaults.CONSTRAINED,
                    trimMemoryEvent = trimFlow,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_name").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_quote_total").performScrollTo().assertTextContains("L$10", substring = true)
        val _ = composeRule.onNodeWithTag("rez_studio_plan_approve_upload_fee_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()

        // Normal trim should keep the idle project, quote, and fee approval loaded.
        trimFlow.value = ViewerHost.MemoryTrimEvent(sequence = 1L, tier = MemoryTrimTier.NORMAL)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_name").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled()

        // Caller-owned plans have no guaranteed file and must survive trim. Drop quote and approval state -> fail closed.
        trimFlow.value = ViewerHost.MemoryTrimEvent(sequence = 2L, tier = MemoryTrimTier.AGGRESSIVE)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rez_studio_plan_memory_trimmed_banner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_name").performScrollTo().assertTextContains("Idle Studio Build")
        composeRule.onNodeWithTag("rez_studio_plan_quote_total").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsNotEnabled()
    }

    @Test
    fun aggressiveTrimMemoryCancelsInFlightQuoteAndPreservesSuppliedProject() {
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Open Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val quoteStarted = CompletableDeferred<Unit>()
        val quoteGate = CompletableDeferred<Unit>()
        val quoteCancelled = AtomicBoolean(false)
        val session = FakeUiRezSession(sandboxParcel).apply {
            onRequestTextureUploadQuote = {
                val _ = quoteStarted.complete(Unit)
                try {
                    quoteGate.await()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    quoteCancelled.set(true)
                    throw e
                }
            }
        }
        val localTexId = UUID.randomUUID()
        val plan = StudioPlan(
            name = "Quoting Build",
            prims = listOf(
                StudioPlanPrim(
                    name = "Board",
                    textures = TextureEntry(
                        default = FaceAppearance(localTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
            localTextures = listOf(
                StudioPlanLocalTexture(
                    localTextureId = localTexId,
                    name = "Wood",
                    imageBytes = byteArrayOf(1, 2, 3),
                ),
            ),
        )
        val trimFlow = MutableStateFlow(ViewerHost.MemoryTrimEvent())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialProject = plan.toPrimforgeProject(),
                    deviceTierDefaults = DeviceTierDefaults.CONSTRAINED,
                    trimMemoryEvent = trimFlow,
                )
            }
        }

        // Auto-quote begins immediately when opening a plan with local textures.
        composeRule.waitUntil(timeoutMillis = 3_000L) { quoteStarted.isCompleted }

        trimFlow.value = ViewerHost.MemoryTrimEvent(sequence = 1L, tier = MemoryTrimTier.AGGRESSIVE)
        composeRule.waitUntil(timeoutMillis = 3_000L) { quoteCancelled.get() }
        val _ = quoteGate.complete(Unit)
        composeRule.waitForIdle()

        assertTrue(quoteCancelled.get())
        composeRule.onNodeWithTag("rez_studio_plan_memory_trimmed_banner").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_name").performScrollTo().assertTextContains("Quoting Build")
        composeRule.onNodeWithTag("rez_studio_plan_quote_total").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsNotEnabled()
    }

    @Test
    fun aggressiveTrimMemoryWhileRezIsRunningPreservesActiveRez() {
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Open Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(sandboxParcel).apply {
            autoEmitObjectUpdate = false
        }
        var pendingLocalId = 0L
        session.onRezPrim = { _, localId ->
            pendingLocalId = localId
        }
        val plan = StudioPlan(
            name = "Active Rez Build",
            prims = listOf(StudioPlanPrim(name = "Root")),
        )
        val trimFlow = MutableStateFlow(ViewerHost.MemoryTrimEvent())

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialPlan = plan,
                    rezObjectTimeoutMs = 30_000L,
                    deviceTierDefaults = DeviceTierDefaults.CONSTRAINED,
                    trimMemoryEvent = trimFlow,
                )
            }
        }

        composeRule.mainClock.autoAdvance = false
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled().performClick()
        composeRule.mainClock.advanceTimeBy(100L)
        composeRule.waitForIdle()
        assertTrue(pendingLocalId != 0L)

        // Aggressive trim during active rez must NOT evict or interrupt the running rez.
        trimFlow.value = ViewerHost.MemoryTrimEvent(sequence = 1L, tier = MemoryTrimTier.AGGRESSIVE)
        composeRule.mainClock.advanceTimeBy(100L)
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_cancel_button").assertIsDisplayed()
        composeRule.onNodeWithTag("rez_studio_plan_memory_trimmed_banner").assertDoesNotExist()

        // Complete the pending prim object update and verify rez finishes cleanly.
        session.emitPrimUpdate(pendingLocalId)
        composeRule.mainClock.autoAdvance = true
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_outcome_banner")
            .performScrollTo()
            .assertIsDisplayed()
        composeRule.onNodeWithTag("rez_studio_plan_memory_trimmed_banner").assertDoesNotExist()
    }

    private fun createTrimTestParcel(): ParcelInfo = ParcelInfo(
        localId = 1,
        name = "Open Sandbox",
        description = "",
        areaSqm = 4096,
        ownerId = SELF_ID,
        maxPrims = 500,
        totalPrims = 10,
        musicUrl = "",
        mediaUrl = "",
        parcelFlags = ParcelFlags.CREATE_OBJECTS,
    )

    private fun createPlanFile(app: TestLinkpointApp, name: String): File = File.createTempFile("studio-trim-test", ".pfs", app.cacheDir).apply {
        writeText("""{"version":1,"name":"$name","prims":[{"name":"Box"}]}""")
    }

    private fun createTrimTestProvider(authority: String): FakeStudioPlanSafProvider {
        val info = ProviderInfo().apply { this.authority = authority }
        return Robolectric.buildContentProvider(FakeStudioPlanSafProvider::class.java).create(info).get().apply {
            queryBehavior = {
                MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                    addRow(arrayOf<Any?>("selected.pfs", 128L))
                }
            }
        }
    }

    @Test
    fun aggressiveTrimEvictsOnlySuccessfullyFileBackedProject() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val authority = "app.linkpoint.test.studioplan.trim.file"
        val provider = createTrimTestProvider(authority)
        val file = createPlanFile(app, "SAF Studio Build")
        val uri = "content://$authority/selected.pfs".toUri()
        val trimFlow = MutableStateFlow(ViewerHost.MemoryTrimEvent())
        val session = FakeUiRezSession(createTrimTestParcel())
        provider.openFileBehavior = { _, _ -> ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }
        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakePickerRegistryOwner(uri)) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        RezStudioPlanWizardDialog(
                            rezSession = session,
                            rlvaAllowsRez = true,
                            onDismiss = {},
                            trimMemoryEvent = trimFlow,
                        )
                    }
                }
            }
            val _ = composeRule.onNodeWithTag("rez_studio_plan_pick_file_button").performClick()
            composeRule.waitUntil(timeoutMillis = 3_000L) {
                runCatching {
                    composeRule.onNodeWithTag("rez_studio_plan_name").assertTextContains("SAF Studio Build")
                    true
                }.getOrDefault(false)
            }
            trimFlow.value = ViewerHost.MemoryTrimEvent(sequence = 1L, tier = MemoryTrimTier.AGGRESSIVE)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("rez_studio_plan_name").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("rez_studio_plan_memory_trimmed_banner").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsNotEnabled()
            assertTrue("Trim must not delete the source file", file.isFile)
        } finally {
            val _ = file.delete()
        }
    }

    @Test
    fun aggressiveTrimClearsTranscodedCacheAndSubsequentRezRetranscodesCleanly() {
        val workerName = "robolectric-studio-transcode"
        val dispatcher = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, workerName).apply { isDaemon = true }
        }.asCoroutineDispatcher()
        try {
            val session = FakeUiRezSession(createTrimTestParcel())
            val decodeCount = AtomicInteger(0)
            val decodeThreads = Collections.synchronizedList(ArrayList<String>())
            val countingCodec = object : LocalTexturePngCodec {
                override fun encodePng(rgbaBottomUp: ByteArray, width: Int, height: Int): ByteArray = MinimalRgbaPngCodec.encodePng(rgbaBottomUp, width, height)

                override fun decodePng(pngBytes: ByteArray, maxDimension: Int): DecodedLocalTextureRgba? {
                    val _ = decodeCount.incrementAndGet()
                    val _ = decodeThreads.add(Thread.currentThread().name)
                    return MinimalRgbaPngCodec.decodePng(pngBytes, maxDimension)
                }
            }
            val coordinator = StudioPlanRezCoordinator(
                session = session,
                pngCodec = countingCodec,
                transcodeDispatcher = dispatcher,
            )
            val texId = UUID.fromString("eeeeeeee-1111-4111-8111-111111111111")
            val pngBytes = MinimalRgbaPngCodec.encodePng(ByteArray(4 * 4 * 4) { 0x7F.toByte() }, width = 4, height = 4)
            val project = PrimforgeProject(
                manifest = PfsManifest(projectId = "trim-cache-evict", projectName = "Trim Cache Evict"),
                prims = listOf(
                    LocalScenePrim(
                        localId = 1L,
                        name = "TexturedBox",
                        x = 0f,
                        y = 0f,
                        z = 0f,
                        sx = 1f,
                        sy = 1f,
                        sz = 1f,
                        textures = TextureEntry(
                            default = FaceAppearance(texId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                            faces = emptyMap(),
                        ),
                    ),
                ),
                assets = mapOf(
                    texId to PfsBundledAsset(texId, "png", pngBytes, PfsAssetKind.TEXTURE),
                ),
            )
            val trimFlow = MutableStateFlow(ViewerHost.MemoryTrimEvent())

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    RezStudioPlanWizardDialog(
                        rezSession = session,
                        rlvaAllowsRez = true,
                        onDismiss = {},
                        initialProject = project,
                        deviceTierDefaults = DeviceTierDefaults.CONSTRAINED,
                        trimMemoryEvent = trimFlow,
                        coordinatorOverride = coordinator,
                    )
                }
            }

            composeRule.waitUntil(timeoutMillis = 3_000L) {
                decodeCount.get() == 1 && runCatching {
                    composeRule.onNodeWithTag("rez_studio_plan_quote_total").performScrollTo().assertTextContains("L$10", substring = true)
                    true
                }.getOrDefault(false)
            }
            val mainThreadName = Looper.getMainLooper().thread.name
            assertEquals(listOf(workerName), decodeThreads.toList())
            assertTrue("Texture transcode must not run on main thread", decodeThreads.none { it == mainThreadName })

            // Aggressive trim evicts transcodedCache and clears the quote.
            trimFlow.value = ViewerHost.MemoryTrimEvent(sequence = 1L, tier = MemoryTrimTier.AGGRESSIVE)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("rez_studio_plan_quote_total").assertDoesNotExist()

            // Re-quoting must re-transcode from source bytes since cache was cleared.
            val _ = composeRule.onNodeWithTag("rez_studio_plan_quote_button").performScrollTo().performClick()
            composeRule.waitUntil(timeoutMillis = 3_000L) {
                decodeCount.get() == 2 && runCatching {
                    composeRule.onNodeWithTag("rez_studio_plan_quote_total").performScrollTo().assertTextContains("L$10", substring = true)
                    true
                }.getOrDefault(false)
            }

            // Approving fee and starting rez reuses the freshly cached transcode without a third decode.
            val _ = composeRule.onNodeWithTag("rez_studio_plan_approve_upload_fee_toggle").performScrollTo().performClick()
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled().performClick()
            composeRule.waitUntil(timeoutMillis = 3_000L) {
                runCatching {
                    composeRule.onNodeWithTag("rez_studio_plan_outcome_banner").performScrollTo().assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            assertEquals(2, decodeCount.get())
        } finally {
            dispatcher.close()
        }
    }

    @Test
    fun projectSwitchAndDialogDisposalClearTranscodedCache() {
        val dispatcher = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "robolectric-studio-dispose").apply { isDaemon = true }
        }.asCoroutineDispatcher()
        try {
            val session = FakeUiRezSession(createTrimTestParcel())
            val decodeCountA = AtomicInteger(0)
            val decodeCountB = AtomicInteger(0)
            val pngA = MinimalRgbaPngCodec.encodePng(ByteArray(4 * 4 * 4) { 0x22.toByte() }, width = 4, height = 4)
            val pngB = MinimalRgbaPngCodec.encodePng(ByteArray(4 * 4 * 4) { 0x66.toByte() }, width = 4, height = 4)
            val countingCodec = object : LocalTexturePngCodec {
                override fun encodePng(rgbaBottomUp: ByteArray, width: Int, height: Int): ByteArray = MinimalRgbaPngCodec.encodePng(rgbaBottomUp, width, height)

                override fun decodePng(pngBytes: ByteArray, maxDimension: Int): DecodedLocalTextureRgba? {
                    if (pngBytes.contentEquals(pngA)) {
                        val _ = decodeCountA.incrementAndGet()
                    } else if (pngBytes.contentEquals(pngB)) {
                        val _ = decodeCountB.incrementAndGet()
                    }
                    return MinimalRgbaPngCodec.decodePng(pngBytes, maxDimension)
                }
            }
            val coordinator = StudioPlanRezCoordinator(
                session = session,
                pngCodec = countingCodec,
                transcodeDispatcher = dispatcher,
            )
            val texA = UUID.fromString("eeeeeeee-2222-4222-8222-222222222221")
            val texB = UUID.fromString("eeeeeeee-2222-4222-8222-222222222222")
            val projectA = PrimforgeProject(
                manifest = PfsManifest(projectId = "proj-switch-a", projectName = "Project A"),
                prims = listOf(
                    LocalScenePrim(
                        localId = 1L,
                        name = "BoxA",
                        x = 0f,
                        y = 0f,
                        z = 0f,
                        sx = 1f,
                        sy = 1f,
                        sz = 1f,
                        textures = TextureEntry(
                            default = FaceAppearance(texA, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                            faces = emptyMap(),
                        ),
                    ),
                ),
                assets = mapOf(texA to PfsBundledAsset(texA, "png", pngA, PfsAssetKind.TEXTURE)),
            )
            val projectB = PrimforgeProject(
                manifest = PfsManifest(projectId = "proj-switch-b", projectName = "Project B"),
                prims = listOf(
                    LocalScenePrim(
                        localId = 1L,
                        name = "BoxB",
                        x = 0f,
                        y = 0f,
                        z = 0f,
                        sx = 1f,
                        sy = 1f,
                        sz = 1f,
                        textures = TextureEntry(
                            default = FaceAppearance(texB, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                            faces = emptyMap(),
                        ),
                    ),
                ),
                assets = mapOf(texB to PfsBundledAsset(texB, "png", pngB, PfsAssetKind.TEXTURE)),
            )

            var activeProject by mutableStateOf(projectA)
            var showDialog by mutableStateOf(true)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    if (showDialog) {
                        RezStudioPlanWizardDialog(
                            rezSession = session,
                            rlvaAllowsRez = true,
                            onDismiss = { showDialog = false },
                            initialProject = activeProject,
                            deviceTierDefaults = DeviceTierDefaults.CONSTRAINED,
                            coordinatorOverride = coordinator,
                        )
                    }
                }
            }

            composeRule.waitUntil(timeoutMillis = 3_000L) { decodeCountA.get() == 1 }

            // Switching to Project B clears Project A's cached transcode.
            activeProject = projectB
            composeRule.waitUntil(timeoutMillis = 3_000L) { decodeCountB.get() == 1 }

            // Switching back to Project A must re-transcode A because the cache was cleared.
            activeProject = projectA
            composeRule.waitUntil(timeoutMillis = 3_000L) { decodeCountA.get() == 2 }

            // Disposing the dialog clears transcodedCache via DisposableEffect.
            showDialog = false
            composeRule.waitForIdle()

            val postDisposeQuote = runBlocking { coordinator.quoteAssetUploads(projectA) }
            assertEquals(setOf(texA), postDisposeQuote.quotesByLocalId.keys)
            assertEquals("Expected dialog disposal to clear transcodedCache", 3, decodeCountA.get())
        } finally {
            dispatcher.close()
        }
    }

    @Test
    fun aggressiveTrimInvalidatesPendingFileReadEvenWhenProviderReturnsLater() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val authority = "app.linkpoint.test.studioplan.trim.pending"
        val provider = createTrimTestProvider(authority)
        val file = createPlanFile(app, "Late Studio Build")
        val uri = "content://$authority/selected.pfs".toUri()
        val entered = AtomicBoolean(false)
        val returned = AtomicBoolean(false)
        val release = CountDownLatch(1)
        val trimFlow = MutableStateFlow(ViewerHost.MemoryTrimEvent())
        val session = FakeUiRezSession(createTrimTestParcel())
        provider.openFileBehavior = { _, _ ->
            entered.set(true)
            check(release.await(5L, TimeUnit.SECONDS))
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).also { returned.set(true) }
        }
        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakePickerRegistryOwner(uri)) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        RezStudioPlanWizardDialog(
                            rezSession = session,
                            rlvaAllowsRez = true,
                            onDismiss = {},
                            trimMemoryEvent = trimFlow,
                        )
                    }
                }
            }
            val _ = composeRule.onNodeWithTag("rez_studio_plan_pick_file_button").performClick()
            composeRule.waitUntil(timeoutMillis = 3_000L) { entered.get() }
            trimFlow.value = ViewerHost.MemoryTrimEvent(sequence = 1L, tier = MemoryTrimTier.AGGRESSIVE)
            composeRule.waitForIdle()
            val _ = composeRule.onNodeWithTag("rez_studio_plan_memory_trimmed_banner").assertIsDisplayed()
            release.countDown()
            composeRule.waitUntil(timeoutMillis = 3_000L) { returned.get() }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("rez_studio_plan_name").assertDoesNotExist()
            val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsNotEnabled()
        } finally {
            release.countDown()
            val _ = file.delete()
        }
    }

    @Test
    fun secondFilePickWaitsForCanceledDecoderAndPublishesOnlyNewestProject() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val authority = "app.linkpoint.test.studioplan.trim.replacement"
        val provider = createTrimTestProvider(authority)
        val first = createPlanFile(app, "First Studio Build")
        val second = createPlanFile(app, "Second Studio Build")
        val uri = "content://$authority/selected.pfs".toUri()
        val opens = AtomicInteger(0)
        val release = CountDownLatch(1)
        val session = FakeUiRezSession(createTrimTestParcel())
        provider.openFileBehavior = { _, _ ->
            val file = if (opens.incrementAndGet() == 1) {
                check(release.await(5L, TimeUnit.SECONDS))
                first
            } else {
                second
            }
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        try {
            composeRule.setContent {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakePickerRegistryOwner(uri)) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        RezStudioPlanWizardDialog(
                            rezSession = session,
                            rlvaAllowsRez = true,
                            onDismiss = {},
                        )
                    }
                }
            }
            val _ = composeRule.onNodeWithTag("rez_studio_plan_pick_file_button").performClick()
            composeRule.waitUntil(timeoutMillis = 3_000L) { opens.get() == 1 }
            val _ = composeRule.onNodeWithTag("rez_studio_plan_pick_file_button").performClick()
            composeRule.waitForIdle()
            assertEquals("Do not overlap large document decodes", 1, opens.get())
            release.countDown()
            composeRule.waitUntil(timeoutMillis = 3_000L) {
                runCatching {
                    composeRule.onNodeWithTag("rez_studio_plan_name").assertTextContains("Second Studio Build")
                    true
                }.getOrDefault(false)
            }
            assertEquals(2, opens.get())
            val _ = composeRule.onNodeWithTag("rez_studio_plan_name").assertTextContains("Second Studio Build")
        } finally {
            release.countDown()
            val _ = first.delete()
            val _ = second.delete()
        }
    }

    private fun measureStudioQuotePeakConcurrency(tierDefaults: DeviceTierDefaults): Int {
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Open Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val inFlight = AtomicInteger(0)
        val maxObserved = AtomicInteger(0)
        val completed = AtomicInteger(0)
        val session = FakeUiRezSession(sandboxParcel).apply {
            onRequestTextureUploadQuote = {
                val current = inFlight.incrementAndGet()
                val _ = maxObserved.accumulateAndGet(current, ::maxOf)
                try {
                    delay(40L)
                } finally {
                    val _ = inFlight.decrementAndGet()
                    val _ = completed.incrementAndGet()
                }
            }
        }
        val textureIds = List(6) { UUID.randomUUID() }
        val plan = StudioPlan(
            name = "Concurrency Build ${tierDefaults.tier}",
            prims = textureIds.mapIndexed { idx, texId ->
                StudioPlanPrim(
                    name = "Prim $idx",
                    textures = TextureEntry(
                        default = FaceAppearance(texId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                )
            },
            localTextures = textureIds.mapIndexed { idx, texId ->
                StudioPlanLocalTexture(
                    localTextureId = texId,
                    name = "Tex $idx",
                    imageBytes = byteArrayOf(idx.toByte(), 1, 2),
                )
            },
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialPlan = plan,
                    deviceTierDefaults = tierDefaults,
                )
            }
        }

        // Auto-quote starts immediately on open for plans with local textures.
        composeRule.waitUntil(timeoutMillis = 5_000L) { completed.get() == textureIds.size }
        composeRule.waitForIdle()
        return maxObserved.get()
    }

    @Test
    fun quoteAssetUploadsCapsConcurrencyAtTwoOnConstrainedTier() {
        assertEquals(2, measureStudioQuotePeakConcurrency(DeviceTierDefaults.CONSTRAINED))
    }

    @Test
    fun quoteAssetUploadsUsesFourParallelRequestsOnStandardTier() {
        assertEquals(4, measureStudioQuotePeakConcurrency(DeviceTierDefaults.STANDARD))
    }

    @Test
    fun legacyMaterialsUnsupportedShowsWarningAndExcludesLegacyOnlyTexturesFromCount() {
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Legacy Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(sandboxParcel)
        session.capabilities.value = session.capabilities.value - StudioPlanRezSession.CAP_RENDER_MATERIALS
        val legacyOnlyNormId = UUID.fromString("aaaaaaaa-1111-4000-8000-000000000001")
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-ui-legacy-warn", projectName = "Legacy Wall"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Wall",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    faceLegacyMaterials = mapOf(
                        0 to app.linkpoint.core.scene.LegacyMaterial(normMap = legacyOnlyNormId),
                    ),
                ),
            ),
            assets = mapOf(
                legacyOnlyNormId to app.linkpoint.core.sim.PfsBundledAsset(
                    id = legacyOnlyNormId,
                    extension = "png",
                    bytes = byteArrayOf(1, 2, 3),
                    kind = app.linkpoint.core.sim.PfsAssetKind.TEXTURE,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialProject = project,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("rez_studio_plan_compat_warning_0")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("legacy", substring = true, ignoreCase = true)
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button")
            .assertIsDisplayed()
            .assertIsEnabled()
        composeRule.onNodeWithTag("rez_studio_plan_quote_button").assertDoesNotExist()
    }

    @Test
    fun pbrMaterialsUnsupportedShowsWarningAndExcludesPbrOnlyAssetsFromCount() {
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "No PBR Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(sandboxParcel)
        session.capabilities.value = session.capabilities.value - StudioPlanRezSession.CAP_MODIFY_MATERIAL_PARAMS
        val pbrMatId = UUID.fromString("bbbbbbbb-1111-4000-8000-000000000001")
        val pbrOnlyTexId = UUID.fromString("bbbbbbbb-2222-4000-8000-000000000002")
        val pbrMaterial = app.linkpoint.core.scene.GltfMaterial(
            transmissionFactor = 0.5f,
            transmissionTextureId = pbrOnlyTexId,
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-ui-pbr-warn", projectName = "PBR Glass"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Glass",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    materialIds = listOf(pbrMatId),
                ),
            ),
            pbrMaterials = mapOf(pbrMatId to pbrMaterial),
            assets = mapOf(
                pbrOnlyTexId to app.linkpoint.core.sim.PfsBundledAsset(
                    id = pbrOnlyTexId,
                    extension = "png",
                    bytes = byteArrayOf(1, 2, 3),
                    kind = app.linkpoint.core.sim.PfsAssetKind.TEXTURE,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialProject = project,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("rez_studio_plan_compat_warning_0")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("PBR", substring = true, ignoreCase = true)
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button")
            .assertIsDisplayed()
            .assertIsEnabled()
        composeRule.onNodeWithTag("rez_studio_plan_quote_button").assertDoesNotExist()
    }

    @Test
    fun externalPickerImportWithMatchingManifestDefaultsToIsolatedNewBuildUntilOptIn() {
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(sandboxParcel)
        val liveUuid = UUID.fromString("bbbbbbbb-1111-4111-8111-000000000001")
        session.emitPrimUpdate(localId = 7001L, parentId = 0L, fullId = liveUuid)
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val accountScope = "agni_picker_isolation"
        val regionId = canonicalRegionIdentity(session.region.value)
        manifestStore.save(
            StudioBuildSyncManifest(
                accountScope = accountScope,
                projectId = "proj-picker-victim",
                projectName = "Victim Villa",
                regionId = regionId,
                anchorPosition = listOf(128f, 128f, 25f),
                provenanceToken = StudioBuildSyncManifest.generateProvenanceToken(),
                prims = mapOf(
                    1L to StudioBuildSyncPrimRecord(
                        localPrimId = 1L,
                        gridFullId = liveUuid.toString(),
                        lastGridLocalId = 7001L,
                        lastSyncedPropertyHash = "old-hash",
                        isLinksetRoot = true,
                    ),
                ),
            ),
        )

        val craftedProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-picker-victim", projectName = "External Import"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(localId = 1L, name = "Moved Wall", x = 135f, y = 135f, z = 30f, sx = 2f, sy = 2f, sz = 2f),
            ),
        )
        val tmpFile = java.io.File.createTempFile("picker_collision_", ".pfs")
        tmpFile.deleteOnExit()
        tmpFile.outputStream().use { PrimforgeProjectCodec.write(craftedProject, it) }

        val authority = "app.linkpoint.test.studioplan.collision"
        val info = ProviderInfo().apply { this.authority = authority }
        val provider = Robolectric.buildContentProvider(FakeStudioPlanSafProvider::class.java).create(info).get()
        provider.queryBehavior = {
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                addRow(arrayOf<Any?>("external.pfs", tmpFile.length()))
            }
        }
        provider.openFileBehavior = { _, _ -> ParcelFileDescriptor.open(tmpFile, ParcelFileDescriptor.MODE_READ_ONLY) }
        val uri = "content://$authority/external.pfs".toUri()

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakePickerRegistryOwner(uri)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    RezStudioPlanWizardDialog(
                        rezSession = session,
                        rlvaAllowsRez = true,
                        onDismiss = {},
                        manifestStore = manifestStore,
                        accountScope = accountScope,
                    )
                }
            }
        }

        composeRule.onNodeWithTag("rez_studio_plan_pick_file_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 3_000L) {
            runCatching {
                composeRule.onNodeWithTag("rez_studio_plan_external_manifest_card").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }

        // Default state: isolated as REZ_NEW; no in-place update card is shown and Rez is enabled.
        composeRule.onNodeWithTag("rez_studio_plan_update_in_place_card").assertDoesNotExist()
        composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled()

        // Explicit opt-in to bind to the matching local manifest surfaces the UPDATE_IN_PLACE confirmation gate.
        composeRule.onNodeWithTag("rez_studio_plan_bind_external_manifest_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rez_studio_plan_update_in_place_card").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("rez_studio_plan_update_in_place_count").assertTextContains("1", substring = true)
        composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsNotEnabled()

        // Confirming in-place updates re-enables the primary Rez button.
        composeRule.onNodeWithTag("rez_studio_plan_confirm_in_place_updates_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled()
    }

    @Test
    fun legacyJsonExceedingMaxPrimsDisplaysLocalizedLoadErrorInWizard() {
        val maxPrims = PfsReadLimits().maxPrims
        val primCount = maxPrims + 1
        val tmpFile = java.io.File.createTempFile("oversized_legacy_", ".pfs")
        tmpFile.deleteOnExit()
        tmpFile.bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.write("""{"version":1,"name":"Too Big","prims":[""")
            for (i in 0 until primCount) {
                if (i > 0) writer.write(",")
                writer.write("{}")
            }
            writer.write("]}")
        }

        val authority = "app.linkpoint.test.studioplan.primcap"
        val info = ProviderInfo().apply { this.authority = authority }
        val provider = Robolectric.buildContentProvider(FakeStudioPlanSafProvider::class.java).create(info).get()
        provider.queryBehavior = {
            MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
                addRow(arrayOf<Any?>("too_many_prims.pfs", tmpFile.length()))
            }
        }
        provider.openFileBehavior = { _, _ -> ParcelFileDescriptor.open(tmpFile, ParcelFileDescriptor.MODE_READ_ONLY) }
        val uri = "content://$authority/too_many_prims.pfs".toUri()

        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(sandboxParcel)

        composeRule.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides fakePickerRegistryOwner(uri)) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    RezStudioPlanWizardDialog(
                        rezSession = session,
                        rlvaAllowsRez = true,
                        onDismiss = {},
                    )
                }
            }
        }

        composeRule.onNodeWithTag("rez_studio_plan_pick_file_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            runCatching {
                composeRule.onNodeWithTag("rez_studio_plan_load_error").assertIsDisplayed()
                true
            }.getOrDefault(false)
        }
        composeRule.onNodeWithTag("rez_studio_plan_load_error")
            .performScrollTo()
            .assertTextContains(primCount.toString(), substring = true)
            .assertTextContains(maxPrims.toString(), substring = true)
        composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsNotEnabled()
    }

    @Test
    fun progressSectionTracksMaterialUploadsAndPrimUpdatesAccurately() {
        val materialProgress = MutableStateFlow(
            StudioPlanRezProgress(
                phase = StudioPlanRezPhase.UPLOADING_MATERIALS,
                currentStep = 2,
                totalSteps = 4,
                uploadedTexturesCount = 0,
                totalTexturesCount = 0,
                uploadedMaterialsCount = 2,
                totalMaterialsCount = 4,
                rezzedPrimsCount = 0,
                updatedPrimsCount = 0,
                totalPrimsCount = 1,
                activeLabel = "Brass",
            ),
        )

        composeRule.setContent {
            val current = materialProgress.value
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanProgressSection(progress = current)
            }
        }

        composeRule.onNodeWithTag("rez_studio_plan_progress_card").assertIsDisplayed()
        composeRule.onNodeWithTag("rez_studio_plan_progress_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_progress_bar")
            .assertRangeInfoEquals(ProgressBarRangeInfo(current = 0.5f, range = 0f..1f))
        // Material-only upload progress must report step 2 of 4 (not 0/0 from texture counters).
        composeRule.onNodeWithTag("rez_studio_plan_progress_step_text")
            .assertTextContains("Step 2 of 4", substring = true)
    }

    @Test
    fun progressSectionTracksInPlacePrimUpdatesAccurately() {
        val updateProgress = StudioPlanRezProgress(
            phase = StudioPlanRezPhase.UPDATING_PRIMS,
            currentStep = 3,
            totalSteps = 5,
            rezzedPrimsCount = 0,
            updatedPrimsCount = 3,
            totalPrimsCount = 5,
            activeLabel = "Pillar 3",
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanProgressSection(progress = updateProgress)
            }
        }

        composeRule.onNodeWithTag("rez_studio_plan_progress_card").assertIsDisplayed()
        composeRule.onNodeWithTag("rez_studio_plan_progress_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_progress_bar")
            .assertRangeInfoEquals(ProgressBarRangeInfo(current = 0.6f, range = 0f..1f))
        // Update-only build progress must report step 3 of 5 (not 0/5 from rezzedPrimsCount).
        composeRule.onNodeWithTag("rez_studio_plan_progress_step_text")
            .assertTextContains("Step 3 of 5", substring = true)
    }

    @Test
    fun preflightBlocksRezWhenRlvaEditIsRestricted() {
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Open Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 25,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(sandboxParcel).apply {
            rlvaAllowsEdit = false
        }
        val plan = StudioPlan(
            name = "RLVa Edit Locked Build",
            prims = listOf(StudioPlanPrim(name = "Wall")),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialPlan = plan,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_blocker_0")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("RLVa", substring = true)
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsNotEnabled()
    }

    @Test
    fun preflightBlocksRezWhenAnchorIsUnavailableAndRecoversWhenAgentPositionArrives() {
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Open Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 25,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(sandboxParcel).apply {
            agentPosition.value = null
        }
        val plan = StudioPlan(
            name = "Unanchored Build",
            prims = listOf(StudioPlanPrim(name = "Block")),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialPlan = plan,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_blocker_0")
            .performScrollTo()
            .assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsNotEnabled()

        // Once live agent position arrives, the anchor blocker clears and Rez becomes enabled.
        session.agentPosition.value = Vec3(128f, 128f, 25f)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rez_studio_plan_blocker_0").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled()
    }

    @Test
    fun autoQuoteFailureBlocksRezAndAllowsManualRetryAndApproval() {
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Open Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 25,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val shouldFailQuote = AtomicBoolean(true)
        val session = FakeUiRezSession(sandboxParcel).apply {
            onRequestTextureUploadQuote = {
                if (shouldFailQuote.get()) {
                    throw IllegalStateException("Simulated quote timeout")
                }
            }
        }
        val localTexId = UUID.fromString("4c504c54-4c54-4000-8000-000000000021")
        val plan = StudioPlan(
            name = "Retry Quote Build",
            prims = listOf(
                StudioPlanPrim(
                    name = "Panel",
                    textures = TextureEntry(
                        default = FaceAppearance(localTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
            localTextures = listOf(
                StudioPlanLocalTexture(
                    localTextureId = localTexId,
                    name = "Stone",
                    imageBytes = byteArrayOf(1, 2, 3),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialPlan = plan,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_quote_error").performScrollTo().assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsNotEnabled()

        // Allow quote retry to succeed.
        shouldFailQuote.set(false)
        val _ = composeRule.onNodeWithTag("rez_studio_plan_quote_button").performScrollTo().assertIsEnabled().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_quote_total").performScrollTo().assertTextContains("L$10", substring = true)
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsNotEnabled()

        val _ = composeRule.onNodeWithTag("rez_studio_plan_approve_upload_fee_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled()
    }

    @Test
    fun capabilityAndUploadToggleChangesInvalidateQuoteAndResetFeeApproval() {
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Open Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 25,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(sandboxParcel)
        val localTexId = UUID.fromString("4c504c54-4c54-4000-8000-000000000022")
        val plan = StudioPlan(
            name = "Invalidation Build",
            prims = listOf(
                StudioPlanPrim(
                    name = "Panel",
                    textures = TextureEntry(
                        default = FaceAppearance(localTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
            localTextures = listOf(
                StudioPlanLocalTexture(
                    localTextureId = localTexId,
                    name = "Brick",
                    imageBytes = byteArrayOf(4, 5, 6),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialPlan = plan,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_quote_total").performScrollTo().assertTextContains("L$10", substring = true)
        val _ = composeRule.onNodeWithTag("rez_studio_plan_approve_upload_fee_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled()

        // Region capability change invalidates the previous quote and resets fee approval.
        session.capabilities.value = session.capabilities.value - StudioPlanRezSession.CAP_MODIFY_MATERIAL_PARAMS
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsNotEnabled()

        // Re-approving enables Rez; toggling upload off enables Rez without paid fee confirmation.
        val _ = composeRule.onNodeWithTag("rez_studio_plan_approve_upload_fee_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled()

        val _ = composeRule.onNodeWithTag("rez_studio_plan_upload_textures_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled()

        // Toggling upload back on requires fresh fee approval again.
        val _ = composeRule.onNodeWithTag("rez_studio_plan_upload_textures_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsNotEnabled()
    }

    @Test
    fun freeZeroLindenQuoteEnablesRezWithoutPaidFeeApprovalToggle() {
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Open Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 25,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(sandboxParcel).apply {
            uploadPricePerAsset = 0
        }
        val localTexId = UUID.fromString("4c504c54-4c54-4000-8000-000000000023")
        val plan = StudioPlan(
            name = "Free Quote Build",
            prims = listOf(
                StudioPlanPrim(
                    name = "Sign",
                    textures = TextureEntry(
                        default = FaceAppearance(localTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
            localTextures = listOf(
                StudioPlanLocalTexture(
                    localTextureId = localTexId,
                    name = "FreeTex",
                    imageBytes = byteArrayOf(7, 8, 9),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialPlan = plan,
                )
            }
        }

        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_quote_total").performScrollTo().assertTextContains("L$0", substring = true)
        composeRule.onNodeWithTag("rez_studio_plan_approve_upload_fee_toggle").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button").assertIsEnabled().performClick()
        composeRule.waitForIdle()
        assertEquals(1, session.textureUploadCalls)
    }

    @Test
    fun partialMaterialFailureDisplaysMaterialMediaWarningBannerAndRetryGuidance() {
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Open Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(sandboxParcel)
        session.flushMaterialUpdatesResult = false
        val statusMessages = ArrayList<Pair<String, Boolean>>()
        val gridMatId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-444444444444")
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-ui-mat-fail", projectName = "Material Failure Plan"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "MaterialWall",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    materialIds = listOf(gridMatId),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    onStatus = { msg, isError -> statusMessages += msg to isError },
                    initialProject = project,
                    rezObjectTimeoutMs = 50L,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button")
            .assertIsEnabled()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("rez_studio_plan_outcome_material_media_warning_banner")
                .fetchSemanticsNodes().isNotEmpty()
        }

        val _ = composeRule.onNodeWithTag("rez_studio_plan_outcome_material_media_warning_banner")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Material updates failed on 1 prim.", substring = true)
            .assertTextContains("Run reconcile again", substring = true)

        assertTrue("Expected onStatus to be invoked", statusMessages.isNotEmpty())
        val (statusText, isError) = statusMessages.last()
        assertEquals(false, isError)
        assertTrue(
            "Expected onStatus to include material failure warning, got: $statusText",
            statusText.contains("Material updates failed on 1 prim.") && statusText.contains("Run reconcile again"),
        )
    }

    @Test
    fun partialMediaFailureDisplaysMaterialMediaWarningBannerAndRetryGuidance() {
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Open Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(sandboxParcel)
        session.updateObjectMediaResult = false
        val statusMessages = ArrayList<Pair<String, Boolean>>()
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-ui-media-fail", projectName = "Media Failure Plan"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "MediaScreen",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 2f,
                    sy = 0.1f,
                    sz = 1f,
                    mediaEntries = listOf(
                        MediaEntry(
                            currentUrl = "https://example.invalid/media",
                            homeUrl = "https://example.invalid/media",
                        ),
                    ),
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    onStatus = { msg, isError -> statusMessages += msg to isError },
                    initialProject = project,
                    rezObjectTimeoutMs = 50L,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button")
            .assertIsEnabled()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("rez_studio_plan_outcome_material_media_warning_banner")
                .fetchSemanticsNodes().isNotEmpty()
        }

        val _ = composeRule.onNodeWithTag("rez_studio_plan_outcome_material_media_warning_banner")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Media updates failed on 1 prim.", substring = true)
            .assertTextContains("Run reconcile again", substring = true)

        assertTrue("Expected onStatus to be invoked", statusMessages.isNotEmpty())
        val (statusText, isError) = statusMessages.last()
        assertEquals(false, isError)
        assertTrue(
            "Expected onStatus to include media failure warning, got: $statusText",
            statusText.contains("Media updates failed on 1 prim.") && statusText.contains("Run reconcile again"),
        )
    }

    @Test
    fun skippedDeferredFlagsDisplaysFlagWarningBannerAndRetryGuidance() {
        val sandboxParcel = ParcelInfo(
            localId = 1,
            name = "Open Sandbox",
            description = "",
            areaSqm = 4096,
            ownerId = SELF_ID,
            maxPrims = 500,
            totalPrims = 10,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val session = FakeUiRezSession(sandboxParcel)
        session.autoApplyLinkToScene = false
        val statusMessages = ArrayList<Pair<String, Boolean>>()
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-ui-skipped-flags", projectName = "Skipped Flags Plan"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "PhysRoot",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    parentId = 0L,
                    updateFlags = app.linkpoint.core.scene.StudioPlanFlags.FLAG_USE_PHYSICS,
                ),
                LocalScenePrim(
                    localId = 2L,
                    name = "StaticChild",
                    x = 1f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    parentId = 1L,
                ),
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    onStatus = { msg, isError -> statusMessages += msg to isError },
                    initialProject = project,
                    rezObjectTimeoutMs = 50L,
                )
            }
        }

        val _ = composeRule.onNodeWithTag("rez_studio_plan_rez_button")
            .assertIsEnabled()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodesWithTag("rez_studio_plan_outcome_flag_warning_banner")
                .fetchSemanticsNodes().isNotEmpty()
        }

        val _ = composeRule.onNodeWithTag("rez_studio_plan_outcome_flag_warning_banner")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("Physics/temporary flags were skipped on 1 prim.", substring = true)
            .assertTextContains("Run reconcile again", substring = true)

        assertTrue("Expected onStatus to be invoked", statusMessages.isNotEmpty())
        val (statusText, isError) = statusMessages.last()
        assertEquals(false, isError)
        assertTrue(
            "Expected onStatus to include skipped flag warning, got: $statusText",
            statusText.contains("Physics/temporary flags were skipped on 1 prim.") &&
                statusText.contains("Run reconcile again"),
        )
    }

    @Test
    fun reconcilePreflightDeltaUpdatesOnDeleteRemovedPrimsToggleAndBannerShowsDeltaLandImpact() {
        val torusParams = PrimParams(
            pathCurve = 0x20,
            profileCurve = 0,
            profileHollow = 0.5f,
            twist = 0.9f,
        )
        val keptRootId = UUID.randomUUID()
        val removedTorusId = UUID.randomUUID()

        val updatedProject = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-delta-banner", projectName = "Delta Banner Build"),
            regionName = "Sandbox",
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "KeptRoot",
                    x = 128f,
                    y = 128f,
                    z = 25f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    parentId = 0L,
                ),
                LocalScenePrim(
                    localId = 3L,
                    name = "NewTorus",
                    x = 130f,
                    y = 128f,
                    z = 25f,
                    sx = 2f,
                    sy = 2f,
                    sz = 2f,
                    parentId = 0L,
                    params = torusParams,
                    materialIds = listOf(UUID(1L, 1L)),
                ),
            ),
        )

        val totalLi = OfflineLandImpactEstimator.estimatePrimforgeProject(updatedProject).landImpact
        // Kept root is 1 LI, so without deleting the removed torus, delta LI = totalLi - 1.
        val expectedDeltaWithoutDelete = totalLi - 1
        assertTrue("Expected delta without delete ($expectedDeltaWithoutDelete) > 2", expectedDeltaWithoutDelete > 2)
        // Remaining capacity is 1 less than delta without delete, so banner triggers on delta (and requiredPrims = 1 fits).
        val remainingPrims = expectedDeltaWithoutDelete - 1
        val tightParcel = ParcelInfo(
            localId = 1,
            name = "Tight Reconcile Parcel",
            description = "",
            areaSqm = 512,
            ownerId = SELF_ID,
            maxPrims = 100,
            totalPrims = 100 - remainingPrims,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )

        val session = FakeUiRezSession(tightParcel)
        session.emitPrimUpdate(localId = 7001L, parentId = 0L, fullId = keptRootId)
        session.scene.updateObjectLocal(7001L) { obj ->
            obj.copy(position = Vec3(128f, 128f, 25f), scale = Vec3(1f, 1f, 1f))
        }
        session.emitPrimUpdate(localId = 7002L, parentId = 0L, fullId = removedTorusId)
        session.scene.updateObjectLocal(7002L) { obj ->
            obj.copy(position = Vec3(132f, 128f, 25f), scale = Vec3(2f, 2f, 2f), params = torusParams)
        }
        session.scene.applyOverride(
            OverridePayload(
                localId = 7002,
                faces = listOf(0 to MaterialOverride(roughnessFactor = 0.3f)),
            ),
        )

        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val accountScope = "tester@grid"
        val regionId = canonicalRegionIdentity(session.region.value)
        val manifest = StudioBuildSyncManifest(
            accountScope = accountScope,
            projectId = updatedProject.manifest.projectId,
            projectName = updatedProject.manifest.projectName,
            regionId = regionId,
            anchorPosition = listOf(128f, 128f, 25f),
            provenanceToken = "tok-delta-banner",
            prims = mapOf(
                1L to StudioBuildSyncPrimRecord(
                    localPrimId = 1L,
                    gridFullId = keptRootId.toString(),
                    lastGridLocalId = 7001L,
                    lastSyncedPropertyHash = "hash-1",
                ),
                2L to StudioBuildSyncPrimRecord(
                    localPrimId = 2L,
                    gridFullId = removedTorusId.toString(),
                    lastGridLocalId = 7002L,
                    lastSyncedPropertyHash = "hash-2",
                ),
            ),
        )
        manifestStore.save(manifest)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialProject = updatedProject,
                    manifestStore = manifestStore,
                    accountScope = accountScope,
                )
            }
        }

        // Before toggling DELETE_REMOTE: delta line and connected warning banner show deltaAdvisoryLandImpact (not total LI).
        val _ = composeRule.onNodeWithTag("rez_studio_plan_advisory_li_delta")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("~$expectedDeltaWithoutDelete LI", substring = true)
        val _ = composeRule.onNodeWithTag("rez_studio_plan_advisory_li_warning")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("~$expectedDeltaWithoutDelete LI", substring = true)

        // Toggle deleteRemovedPrims ON: removed live PBR torus is credited, reducing delta LI to 0 and clearing the warning.
        val _ = composeRule.onNodeWithTag("rez_studio_plan_delete_remote_toggle")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        val _ = composeRule.onNodeWithTag("rez_studio_plan_advisory_li_delta")
            .performScrollTo()
            .assertIsDisplayed()
            .assertTextContains("~0 LI", substring = true)
        assertTrue(
            "Expected connected capacity warning banner to clear once DELETE_REMOTE credits removed prim LI",
            composeRule.onAllNodesWithTag("rez_studio_plan_advisory_li_warning").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun offlineQueueStagingFailureRendersInlineErrorWithoutDismissing() {
        val session = FakeUiRezSession(initialParcel = null)
        session.state.value = ConnectionState.DISCONNECTED
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-stage-fail", projectName = "Staging Fail Build"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Root",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                ),
            ),
            regionName = "Sandbox",
        )
        var dismissed = false
        val statuses = mutableListOf<Pair<String, Boolean>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = { dismissed = true },
                    onStatus = { msg, isErr -> statuses += msg to isErr },
                    initialProject = project,
                    onQueueOfflineBuild = { _, _, _, _, _, _, _ ->
                        throw OfflineOutboxBuildStagingException(
                            reason = OfflineOutboxBuildStagingFailureReason.QUOTA_EXCEEDED,
                            message = "quota exceeded",
                        )
                    },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("rez_studio_plan_queue_offline_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithTag("rez_studio_plan_queue_error").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("rez_studio_plan_queue_error")
            .assertIsDisplayed()
            .assertTextContains("storage limit", substring = true, ignoreCase = true)
        assertFalse("Dialog must remain open on staging failure", dismissed)
        assertTrue("Parent onStatus must not receive inline queue staging failure", statuses.isEmpty())
    }

    @Test
    fun offlineQueueOutboxErrorRendersInlineWithoutDismissingAndClearsWhenProjectChanges() {
        val session = FakeUiRezSession(initialParcel = null)
        session.state.value = ConnectionState.DISCONNECTED
        val projectA = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-outbox-a", projectName = "Outbox Build A"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "RootA",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                ),
            ),
            regionName = "Sandbox",
        )
        val projectB = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-outbox-b", projectName = "Outbox Build B"),
            prims = listOf(
                LocalScenePrim(
                    localId = 2L,
                    name = "RootB",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                ),
            ),
            regionName = "Sandbox",
        )
        var activeProject by mutableStateOf(projectA)
        var dismissed = false
        val statuses = mutableListOf<Pair<String, Boolean>>()

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = { dismissed = true },
                    onStatus = { msg, isErr -> statuses += msg to isErr },
                    initialProject = activeProject,
                    onQueueOfflineBuild = { _, _, _, _, _, _, _ ->
                        OfflineOutboxResult.Error(OfflineOutboxError.QUEUE_FULL, "Queue is full")
                    },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("rez_studio_plan_queue_offline_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 10_000L) {
            composeRule.onAllNodesWithTag("rez_studio_plan_queue_error").fetchSemanticsNodes().isNotEmpty()
        }
        val _ = composeRule.onNodeWithTag("rez_studio_plan_queue_error").assertIsDisplayed()
        assertFalse("Dialog must remain open on outbox error", dismissed)
        assertTrue("Parent onStatus must not receive inline outbox error", statuses.isEmpty())

        composeRule.runOnIdle {
            activeProject = projectB
        }
        composeRule.waitForIdle()
        assertTrue(
            "Inline queue error should clear when effectiveProject changes",
            composeRule.onAllNodesWithTag("rez_studio_plan_queue_error").fetchSemanticsNodes().isEmpty(),
        )
    }

    @Test
    fun offlineQueueForwardsManifestProvenanceTokenAndInPlaceApproval() {
        val session = FakeUiRezSession(initialParcel = null)
        session.state.value = ConnectionState.DISCONNECTED
        val manifestStore = InMemoryStudioBuildSyncManifestStore()
        val accountScope = "agni_offline_prov"
        val regionIdentity = canonicalRegionIdentity(session.region.value)
        manifestStore.save(
            StudioBuildSyncManifest(
                accountScope = accountScope,
                projectId = "proj-offline-prov",
                projectName = "Provenance Pier",
                regionId = regionIdentity,
                provenanceToken = "tok-wizard-999",
                prims = mapOf(
                    1L to StudioBuildSyncPrimRecord(
                        localPrimId = 1L,
                        gridFullId = UUID.randomUUID().toString(),
                        lastGridLocalId = 7001L,
                        lastSyncedPropertyHash = "hash-1",
                        isLinksetRoot = true,
                    ),
                ),
            ),
        )
        val project = PrimforgeProject(
            manifest = PfsManifest(projectId = "proj-offline-prov", projectName = "Provenance Pier"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "Root",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                ),
            ),
            regionName = "Sandbox",
        )
        var capturedToken: String? = null
        var capturedAllowInPlace: Boolean? = null
        var capturedResolution: StudioBuildConflictResolution? = null
        var queueInvoked = false

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                RezStudioPlanWizardDialog(
                    rezSession = session,
                    rlvaAllowsRez = true,
                    onDismiss = {},
                    initialProject = project,
                    manifestStore = manifestStore,
                    accountScope = accountScope,
                    onQueueOfflineBuild = { _, _, _, _, resolution, token, allowInPlace ->
                        capturedResolution = resolution
                        capturedToken = token
                        capturedAllowInPlace = allowInPlace
                        queueInvoked = true
                        OfflineOutboxResult.Error(OfflineOutboxError.QUEUE_FULL, "Queue is full")
                    },
                )
            }
        }

        val _ = composeRule.onNodeWithTag("rez_studio_plan_queue_offline_button")
            .assertIsDisplayed()
            .assertIsEnabled()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 10_000L) { queueInvoked }
        assertEquals("tok-wizard-999", capturedToken)
        assertEquals(false, capturedAllowInPlace)
        assertEquals(StudioBuildConflictResolution.PAUSE_ON_CONFLICT, capturedResolution)
    }

    companion object {
        private val SELF_ID: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111")
        private val OTHER_ID: UUID = UUID.fromString("22222222-2222-4222-8222-222222222222")

        /** Minimal valid `ObjectUpdate` payload containing one `PCode.PRIM` object with [localId]. */
        private fun minimalFullObjectUpdate(
            localId: Long,
            updateFlags: Long = SimObject.FLAGS_CREATE_SELECTED,
            parentId: Long = 0L,
            fullId: UUID = UUID.randomUUID(),
        ): ByteArray {
            val out = java.io.ByteArrayOutputStream()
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

            // RegionData: RegionHandle (8) + TimeDilation (2)
            u64(0L)
            u16(65535)
            // ObjectData count = 1
            u8(1)
            // ID (u32), State (u8), FullID (16), CRC (u32), PCode (u8), Material (u8), ClickAction (u8)
            u32(localId)
            u8(0)
            uuid(fullId)
            u32(0)
            u8(9) // PCode.PRIM
            u8(3)
            u8(0)
            // Scale (Vec3)
            f32(0.5f)
            f32(0.5f)
            f32(0.5f)
            // ObjectData (1-byte length + 60-byte full update block)
            val objData = ByteBuffer.allocate(60).order(ByteOrder.LITTLE_ENDIAN)
            objData.putFloat(128f)
            objData.putFloat(128f)
            objData.putFloat(25f)
            u8(60)
            out.write(objData.array())
            // ParentID (u32), UpdateFlags (u32)
            u32(parentId)
            u32(updateFlags)
            // Path/Profile shape params (19 bytes)
            u8(0x10) // PathCurve
            u8(1) // ProfileCurve
            u16(0) // PathBegin
            u16(0) // PathEnd
            u8(100) // PathScaleX
            u8(100) // PathScaleY
            u8(0) // PathShearX
            u8(0) // PathShearY
            u8(0) // PathTwist
            u8(0) // PathTwistBegin
            u8(0) // PathRadiusOffset
            u8(0) // PathTaperX
            u8(0) // PathTaperY
            u8(0) // PathRevolutions
            u8(0) // PathSkew
            u16(0) // ProfileBegin
            u16(0) // ProfileEnd
            u16(0) // ProfileHollow
            // TextureEntry (u16 length = 0)
            u16(0)
            // TextureAnim (u8 length = 0)
            u8(0)
            // NameValue (u16 length = 0)
            u16(0)
            // Data (u16 length = 0)
            u16(0)
            // Text (u8 length = 0) + TextColor (4)
            u8(0)
            u32(0)
            // MediaURL (u8 length = 0)
            u8(0)
            // PSBlock (u8 length = 0)
            u8(0)
            // ExtraParams (u8 length = 0)
            u8(0)
            // Sound (16) + OwnerID (16) + Gain (4) + Flags (1) + Radius (4)
            uuid(UUID(0, 0))
            uuid(SELF_ID)
            f32(0f)
            u8(0)
            f32(0f)
            // JointType (1) + JointPivot (12) + JointAxisOrAnchor (12)
            u8(0)
            repeat(6) { f32(0f) }
            return out.toByteArray()
        }
    }
}

