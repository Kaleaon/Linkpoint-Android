package app.linkpoint.core.scene

import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
import app.linkpoint.core.model.ObjectPropertiesInfo
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelGroupPowers
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.UploadedAssetResult
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class StudioPlanRezzerTest {

    private class FakeStudioPlanRezSession(
        initialState: ConnectionState = ConnectionState.CONNECTED,
        initialParcel: ParcelInfo? = defaultParcel(),
        override val selfId: UUID? = SELF_ID,
        initialActiveGroupId: UUID? = null,
        initialGroups: List<GroupInfo> = emptyList(),
        override var rlvaAllowsRez: Boolean = true,
    ) : StudioPlanRezSession {
        override val state = MutableStateFlow(initialState)
        override val parcel = MutableStateFlow(initialParcel)
        override val agentPosition = MutableStateFlow<Vec3?>(Vec3(128f, 128f, 25f))
        override val activeGroupId = MutableStateFlow(initialActiveGroupId)
        override val groups = MutableStateFlow(initialGroups)
        override val localTextures = LocalTextureRegistry()
        override val scene = SceneStore()
        override val objectProperties = MutableStateFlow<Map<UUID, ObjectPropertiesInfo>>(emptyMap())

        val callLog = ArrayList<String>()
        val sentTextureEntries = ArrayList<Pair<Long, TextureEntry>>()
        val sentLinkCalls = ArrayList<List<Long>>()
        val sentAddFlags = ArrayList<Long>()
        val inspectedLocalIds = ArrayList<Long>()
        val deselectedLocalIds = ArrayList<Long>()
        var nextLocalId: Long = 1001L
        var uploadFeePerTexture: Int = 10
        var onRezPrim: ((Int, Long) -> Unit)? = null
        var onInspectObject: ((Long) -> Unit)? = null
        var autoEmitObjectUpdate: Boolean = true
        var echoCreateSelected: Boolean = true
        var rezTargetOverride: Vec3? = null
        private var rezCount = 0

        override suspend fun requestTextureUploadQuote(
            name: String,
            description: String,
        ): AssetUploadQuote {
            callLog += "quote:$name"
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
                uploadPrice = uploadFeePerTexture,
            )
        }

        override suspend fun uploadTexture(
            name: String,
            imageBytes: ByteArray,
            description: String,
            quote: AssetUploadQuote?,
        ): UploadedAssetResult {
            callLog += "upload:$name"
            return UploadedAssetResult(
                assetId = UUID.fromString("aaaaaaaa-bbbb-4ccc-8ddd-${String.format("%012d", callLog.size)}"),
                inventoryItemId = UUID.randomUUID(),
                folderId = UUID.randomUUID(),
            )
        }

        override fun rezPrim(preset: PrimPreset, addFlags: Long): Vec3? {
            rezCount += 1
            val assigned = nextLocalId++
            sentAddFlags += addFlags
            callLog += "rezPrim:${preset.name}->$assigned"
            val target = rezTargetOverride ?: agentPosition.value ?: Vec3(128f, 128f, 25f)
            if (autoEmitObjectUpdate) {
                emitSimObject(
                    localId = assigned,
                    position = target,
                    updateFlags = if (echoCreateSelected) addFlags else 0L,
                    params = PrimParams(pathCurve = preset.pathCurve, profileCurve = preset.profileCurve),
                )
            }
            onRezPrim?.invoke(rezCount, assigned)
            return target
        }

        override fun inspectObject(localId: Long) {
            inspectedLocalIds += localId
            onInspectObject?.invoke(localId)
        }

        override fun deselectObject(localId: Long) {
            deselectedLocalIds += localId
        }

        fun emitSimObject(
            localId: Long,
            fullId: UUID = UUID(0x1234, localId),
            parent: Long = 0L,
            state: Int = 0,
            updateFlags: Long = SimObject.FLAGS_CREATE_SELECTED,
            position: Vec3 = Vec3(128f, 128f, 25f),
            params: PrimParams = PrimParams(),
        ) {
            scene.process(
                Received(
                    Msg.ObjectUpdate,
                    ObjectPackets.full(
                        ObjectSpec(
                            localId = localId,
                            fullId = fullId,
                            parent = parent,
                            state = state,
                            updateFlags = updateFlags,
                            position = position,
                            params = params,
                        ),
                    ),
                ),
            )
        }

        fun emitObjectOwnerProperty(fullId: UUID, ownerId: UUID) {
            objectProperties.value = objectProperties.value + (
                fullId to ObjectPropertiesInfo(
                    objectId = fullId,
                    ownerId = ownerId,
                )
                )
        }

        override fun updateObjectShape(localId: Long, params: PrimParams) {
            callLog += "shape:$localId"
        }

        override fun editObjectTransform(localId: Long, position: Vec3?, rotationXyz: Vec3?, scale: Vec3?) {
            callLog += "transform:$localId"
        }

        override fun renameObject(localId: Long, name: String, description: String) {
            callLog += "rename:$localId:$name"
        }

        override fun updateObjectFlags(
            localId: Long,
            usePhysics: Boolean,
            isTemporary: Boolean,
            isPhantom: Boolean,
            castShadows: Boolean,
        ) {
            callLog += "flags:$localId"
        }

        override fun updateObjectLight(localId: Long, params: LightParams?) {
            callLog += "light:$localId"
        }

        override fun updateObjectLightImage(localId: Long, params: LightImageParams?) {
            callLog += "lightImage:$localId"
        }

        override fun updateObjectFlexible(localId: Long, params: FlexibleParams?) {
            callLog += "flexible:$localId"
        }

        override fun updateObjectTextureEntry(localId: Long, textureEntry: TextureEntry) {
            callLog += "textures:$localId"
            sentTextureEntries += localId to textureEntry
        }

        override fun linkObjects(localIds: List<Long>) {
            callLog += "link:${localIds.joinToString(",")}"
            sentLinkCalls += localIds
        }
    }

    @Test
    fun codecRoundTripsMultiPrimPlanWithFeaturesAndLocalTextures() {
        val localTexId = UUID.fromString("4c504c54-4c54-4000-8000-000000000042")
        val plan = StudioPlan(
            name = "Bench Set",
            rootIndex = 1,
            prims = listOf(
                StudioPlanPrim(
                    name = "Seat",
                    description = "Oak plank",
                    preset = PrimPreset.BOX,
                    params = PrimParams(profileHollow = 0.25f),
                    positionOffset = Vec3(0f, 0f, 0.5f),
                    rotation = Quat.fromEulerDegrees(0f, 0f, 45f),
                    scale = Vec3(2f, 0.6f, 0.1f),
                    flags = StudioPlanFlags(isPhantom = true, castShadows = true),
                    light = LightParams.DEFAULT,
                    flexible = FlexibleParams(softness = 3, wind = 0.5f),
                    textures = TextureEntry(
                        default = FaceAppearance(localTexId, floatArrayOf(1f, 0.9f, 0.8f, 1f), 2f, 1f, 0.1f),
                        faces = mapOf(1 to FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)),
                    ),
                ),
                StudioPlanPrim(name = "Base", preset = PrimPreset.CYLINDER),
            ),
            localTextures = listOf(
                StudioPlanLocalTexture(
                    localTextureId = localTexId,
                    name = "Oak Grain",
                    imageBytes = byteArrayOf(1, 2, 3, 4),
                ),
            ),
        )

        val encoded = StudioPlanCodec.encode(plan)
        val decoded = StudioPlanCodec.parse(encoded)

        assertEquals(plan.name, decoded.name)
        assertEquals(1, decoded.rootIndex)
        assertEquals(2, decoded.prims.size)
        assertEquals("Seat", decoded.prims[0].name)
        assertEquals("Oak plank", decoded.prims[0].description)
        assertEquals(0.25f, decoded.prims[0].params.profileHollow, 1e-6f)
        assertTrue(decoded.prims[0].flags.isPhantom)
        assertEquals(3, decoded.prims[0].flexible?.softness)
        assertEquals(listOf(localTexId), decoded.referencedLocalTextureIds())
        assertEquals(plan.localTextures, decoded.localTextures)
    }

    @Test
    fun preflightBlocksWhenParcelDeniesCreateOrLacksPrimCapacity() {
        val plan = StudioPlan(
            name = "Tower",
            prims = List(5) { StudioPlanPrim(name = "Block $it") },
        )

        val deniedParcel = defaultParcel(
            ownerId = OTHER_ID,
            parcelFlags = 0L,
            maxPrims = 100,
            totalPrims = 10,
        )
        val denied = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = deniedParcel,
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            plan = plan,
        )
        assertFalse(denied.canRez)
        assertTrue(denied.blockers.contains(StudioPlanPreflightBlocker.ParcelCreateDenied))

        val fullParcel = defaultParcel(
            ownerId = SELF_ID,
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
            maxPrims = 100,
            totalPrims = 97,
        )
        val full = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = fullParcel,
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            plan = plan,
        )
        assertFalse(full.canRez)
        assertEquals(3, full.remainingPrims)
        assertTrue(
            full.blockers.contains(
                StudioPlanPreflightBlocker.InsufficientPrimCapacity(required = 5, available = 3),
            ),
        )

        val groupId = UUID.randomUUID()
        val groupParcel = defaultParcel(
            ownerId = groupId,
            groupId = groupId,
            ownerIsGroup = true,
            parcelFlags = 0L,
            maxPrims = 100,
            totalPrims = 50,
        )
        val groupAllowed = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = groupParcel,
            selfId = SELF_ID,
            activeGroupId = groupId,
            groups = listOf(GroupInfo(id = groupId, name = "Builders", acceptNotices = true, powers = ParcelGroupPowers.LAND_ALLOW_CREATE)),
            rlvaAllowsRez = true,
            plan = plan,
        )
        assertTrue(groupAllowed.canRez)
        assertEquals(50, groupAllowed.remainingPrims)
    }

    @Test
    fun preflightPreservesAllBlockersAndAttachesAdvisoryLandImpactAndOfflineBudget() {
        val complexPlan = StudioPlan(
            name = "Twisted Arch",
            prims = List(4) { idx ->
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
        val expectedEstimate = OfflineLandImpactEstimator.estimateStudioPlan(complexPlan)
        assertTrue(
            "Expected twisted torus plan LI (${expectedEstimate.landImpact}) to exceed prim count (4)",
            expectedEstimate.landImpact > complexPlan.prims.size,
        )

        // Disconnected + RLVa restricted + null parcel: preserves blockers and still returns advisory LI + budget.
        val offlineResult = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.DISCONNECTED,
            parcel = null,
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = false,
            plan = complexPlan,
            targetParcelBudget = 10,
        )
        assertFalse(offlineResult.canRez)
        assertTrue(StudioPlanPreflightBlocker.NotConnected in offlineResult.blockers)
        assertTrue(StudioPlanPreflightBlocker.RlvaRezRestricted in offlineResult.blockers)
        assertTrue(StudioPlanPreflightBlocker.ParcelUnavailable in offlineResult.blockers)
        assertEquals(expectedEstimate, offlineResult.advisoryLandImpact)
        assertTrue(offlineResult.offlineBudgetEvaluation!!.isOverBudget)
        assertTrue(offlineResult.hasAdvisoryLandImpactWarning)
        assertFalse(offlineResult.exceedsConnectedRemainingCapacity)

        // Empty plan still emits EmptyPlan blocker with zero advisory Land Impact.
        val emptyResult = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = defaultParcel(ownerId = SELF_ID, parcelFlags = ParcelFlags.CREATE_OBJECTS, maxPrims = 100, totalPrims = 10),
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            plan = StudioPlan(name = "Empty", prims = emptyList()),
            targetParcelBudget = 117,
        )
        assertFalse(emptyResult.canRez)
        assertTrue(StudioPlanPreflightBlocker.EmptyPlan in emptyResult.blockers)
        assertEquals(0, emptyResult.advisoryLandImpact.landImpact)
        assertFalse(emptyResult.hasAdvisoryLandImpactWarning)

        // Connected parcel has enough raw prim slots (10 >= 4) so canRez is true,
        // but advisory Land Impact exceeds remaining parcel capacity (expectedEstimate.landImpact > 10),
        // surfacing an advisory warning without replacing connected capacity checks.
        val tightParcel = defaultParcel(
            ownerId = SELF_ID,
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
            maxPrims = 100,
            totalPrims = 90,
        )
        val connectedWarning = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = tightParcel,
            selfId = SELF_ID,
            activeGroupId = null,
            groups = emptyList(),
            rlvaAllowsRez = true,
            plan = complexPlan,
        )
        assertTrue(connectedWarning.canRez)
        assertEquals(10, connectedWarning.remainingPrims)
        assertEquals(expectedEstimate, connectedWarning.advisoryLandImpact)
        assertTrue(connectedWarning.exceedsConnectedRemainingCapacity)
        assertTrue(connectedWarning.hasAdvisoryLandImpactWarning)
    }

    @Test
    fun preflightRequiresActiveMatchingGroupOnGroupOnlyParcels() {
        val plan = StudioPlan(
            name = "Gazebo",
            prims = listOf(StudioPlanPrim(name = "Roof")),
        )
        val parcelGroupId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val otherGroupId = UUID.fromString("44444444-4444-4444-8444-444444444444")
        val memberGroups = listOf(
            GroupInfo(
                id = parcelGroupId,
                name = "Builders",
                acceptNotices = true,
                powers = ParcelGroupPowers.LAND_ALLOW_CREATE,
            ),
            GroupInfo(
                id = otherGroupId,
                name = "Visitors",
                acceptNotices = true,
                powers = 0L,
            ),
        )

        val setToGroupParcel = defaultParcel(
            ownerId = OTHER_ID,
            groupId = parcelGroupId,
            ownerIsGroup = false,
            parcelFlags = ParcelFlags.CREATE_GROUP_OBJECTS,
        )
        val noActiveGroup = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = setToGroupParcel,
            selfId = SELF_ID,
            activeGroupId = null,
            groups = memberGroups,
            rlvaAllowsRez = true,
            plan = plan,
        )
        assertFalse(noActiveGroup.canRez)
        assertFalse(noActiveGroup.canCreateObjects)
        assertTrue(noActiveGroup.blockers.contains(StudioPlanPreflightBlocker.ParcelCreateDenied))

        val wrongActiveGroup = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = setToGroupParcel,
            selfId = SELF_ID,
            activeGroupId = otherGroupId,
            groups = memberGroups,
            rlvaAllowsRez = true,
            plan = plan,
        )
        assertFalse(wrongActiveGroup.canRez)
        assertTrue(wrongActiveGroup.blockers.contains(StudioPlanPreflightBlocker.ParcelCreateDenied))

        val activeGroupMatchesSetParcel = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = setToGroupParcel,
            selfId = SELF_ID,
            activeGroupId = parcelGroupId,
            groups = memberGroups,
            rlvaAllowsRez = true,
            plan = plan,
        )
        assertTrue(activeGroupMatchesSetParcel.canRez)
        assertTrue(activeGroupMatchesSetParcel.canCreateObjects)

        val groupOwnedParcel = defaultParcel(
            ownerId = parcelGroupId,
            groupId = parcelGroupId,
            ownerIsGroup = true,
            parcelFlags = 0L,
        )
        val inactiveOnGroupOwned = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = groupOwnedParcel,
            selfId = SELF_ID,
            activeGroupId = otherGroupId,
            groups = memberGroups,
            rlvaAllowsRez = true,
            plan = plan,
        )
        assertFalse(inactiveOnGroupOwned.canRez)
        assertTrue(inactiveOnGroupOwned.blockers.contains(StudioPlanPreflightBlocker.ParcelCreateDenied))

        val nullActiveOnGroupOwned = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = groupOwnedParcel,
            selfId = SELF_ID,
            activeGroupId = null,
            groups = memberGroups,
            rlvaAllowsRez = true,
            plan = plan,
        )
        assertFalse(nullActiveOnGroupOwned.canRez)
        assertTrue(nullActiveOnGroupOwned.blockers.contains(StudioPlanPreflightBlocker.ParcelCreateDenied))
    }

    @Test
    fun preflightRejectsNilUuidParcelGroupEvenWhenActiveGroupIsNilUuid() {
        val plan = StudioPlan(
            name = "NilGroupCheck",
            prims = listOf(StudioPlanPrim(name = "Cube")),
        )
        val nilUuid = UUID(0L, 0L)
        val nilGroups = listOf(
            GroupInfo(
                id = nilUuid,
                name = "None",
                acceptNotices = false,
                powers = ParcelGroupPowers.LAND_ALLOW_CREATE,
            ),
        )

        val nilFlagParcel = defaultParcel(
            ownerId = OTHER_ID,
            groupId = nilUuid,
            ownerIsGroup = false,
            parcelFlags = ParcelFlags.CREATE_GROUP_OBJECTS,
        )
        val deniedFlagParcel = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = nilFlagParcel,
            selfId = SELF_ID,
            activeGroupId = nilUuid,
            groups = nilGroups,
            rlvaAllowsRez = true,
            plan = plan,
        )
        assertFalse(deniedFlagParcel.canRez)
        assertTrue(deniedFlagParcel.blockers.contains(StudioPlanPreflightBlocker.ParcelCreateDenied))

        val nilOwnerParcel = defaultParcel(
            ownerId = nilUuid,
            groupId = nilUuid,
            ownerIsGroup = true,
            parcelFlags = 0L,
        )
        val deniedOwnerParcel = evaluateStudioPlanPreflight(
            connectionState = ConnectionState.CONNECTED,
            parcel = nilOwnerParcel,
            selfId = SELF_ID,
            activeGroupId = nilUuid,
            groups = nilGroups,
            rlvaAllowsRez = true,
            plan = plan,
        )
        assertFalse(deniedOwnerParcel.canRez)
        assertTrue(deniedOwnerParcel.blockers.contains(StudioPlanPreflightBlocker.ParcelCreateDenied))
    }

    @Test
    fun rezPlanBlocksBeforePaidTextureUploadsWhenParcelGroupIsInactive() = runTest {
        val parcelGroupId = UUID.fromString("55555555-5555-4555-8555-555555555555")
        val session = FakeStudioPlanRezSession(
            initialParcel = defaultParcel(
                ownerId = OTHER_ID,
                groupId = parcelGroupId,
                ownerIsGroup = false,
                parcelFlags = ParcelFlags.CREATE_GROUP_OBJECTS,
            ),
            initialActiveGroupId = null,
            initialGroups = listOf(
                GroupInfo(
                    id = parcelGroupId,
                    name = "Builders",
                    acceptNotices = true,
                    powers = ParcelGroupPowers.LAND_ALLOW_CREATE,
                ),
            ),
        )
        val (registered, _) = session.localTextures.register(
            displayName = "Plaster",
            width = 4,
            height = 4,
            rgbaBottomUp = ByteArray(4 * 4 * 4),
            hasAlpha = false,
            pngBytes = byteArrayOf(1, 2, 3),
        )
        val plan = StudioPlan(
            name = "TexturedBox",
            prims = listOf(
                StudioPlanPrim(
                    name = "Wall",
                    textures = TextureEntry(
                        default = FaceAppearance(registered.id, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
        )

        val coordinator = StudioPlanRezCoordinator(session)
        val outcome = coordinator.rezPlan(plan = plan, uploadLocalTextures = true)

        assertTrue("Expected Blocked, got $outcome", outcome is StudioPlanRezOutcome.Blocked)
        val blocked = outcome as StudioPlanRezOutcome.Blocked
        assertTrue(blocked.preflight.blockers.contains(StudioPlanPreflightBlocker.ParcelCreateDenied))
        assertTrue("Expected no texture uploads or rez calls, got ${session.callLog}", session.callLog.isEmpty())
    }

    @Test
    fun streamsPrimsSequentiallyAndLinksWithRootPrimFirst() = runTest {
        val session = FakeStudioPlanRezSession()
        val coordinator = StudioPlanRezCoordinator(session)
        val plan = StudioPlan(
            name = "Lamp",
            rootIndex = 1,
            prims = listOf(
                StudioPlanPrim(
                    name = "Shade",
                    preset = PrimPreset.CYLINDER,
                    light = LightParams.DEFAULT,
                    textures = TextureEntry(
                        default = FaceAppearance(FaceAppearance.BLANK_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
                StudioPlanPrim(
                    name = "Base",
                    preset = PrimPreset.BOX,
                    flexible = FlexibleParams(),
                ),
                StudioPlanPrim(
                    name = "Finial",
                    preset = PrimPreset.SPHERE,
                ),
            ),
        )

        val outcome = coordinator.rezPlan(plan)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(3, completed.rezzedCount)
        assertTrue(completed.linked)
        assertEquals(listOf(1001L, 1002L, 1003L), completed.localIds)

        assertEquals(
            listOf(
                "rezPrim:CYLINDER->1001",
                "shape:1001",
                "transform:1001",
                "rename:1001:Shade",
                "flags:1001",
                "light:1001",
                "textures:1001",
                "rezPrim:BOX->1002",
                "shape:1002",
                "transform:1002",
                "rename:1002:Base",
                "flags:1002",
                "flexible:1002",
                "rezPrim:SPHERE->1003",
                "shape:1003",
                "transform:1003",
                "rename:1003:Finial",
                "flags:1003",
                "link:1002,1001,1003",
            ),
            session.callLog,
        )
        assertEquals(listOf(listOf(1002L, 1001L, 1003L)), session.sentLinkCalls)
    }

    @Test
    fun uploadsAndPromotesLocalTexturesAndNeverSendsSyntheticLocalUuids() = runTest {
        val session = FakeStudioPlanRezSession()
        val (registered, _) = session.localTextures.register(
            displayName = "Brick",
            width = 4,
            height = 4,
            rgbaBottomUp = ByteArray(4 * 4 * 4),
            hasAlpha = false,
            pngBytes = byteArrayOf(10, 20, 30),
        )
        val unuploadedLocalId = UUID.fromString("4c504c54-4c54-4000-8000-000000000099")
        assertTrue(LocalTextureRegistry.isLocalTextureId(registered.id))
        assertTrue(LocalTextureRegistry.isLocalTextureId(unuploadedLocalId))

        val plan = StudioPlan(
            name = "Wall",
            prims = listOf(
                StudioPlanPrim(
                    name = "BrickWall",
                    textures = TextureEntry(
                        default = FaceAppearance(registered.id, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = mapOf(
                            2 to FaceAppearance(unuploadedLocalId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        ),
                    ),
                ),
            ),
        )

        val coordinator = StudioPlanRezCoordinator(session)
        val quoteSummary = coordinator.quoteLocalTextureUploads(plan)
        assertEquals(10, quoteSummary.totalUploadPrice)
        assertEquals(listOf(unuploadedLocalId), quoteSummary.missingPayloadIds)

        val outcome = coordinator.rezPlan(
            plan = plan,
            uploadLocalTextures = true,
            prequotedUploads = quoteSummary.quotesByLocalId,
        )
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(1, completed.uploadedTexturesCount)
        assertEquals(1, session.sentTextureEntries.size)

        val (_, sentTe) = session.sentTextureEntries.single()
        assertFalse(LocalTextureRegistry.containsSyntheticUuid(sentTe))
        assertFalse(LocalTextureRegistry.isLocalTextureId(sentTe.default.textureId))
        assertFalse(LocalTextureRegistry.isLocalTextureId(sentTe.face(2).textureId))
        assertEquals(sentTe.default.textureId, sentTe.face(2).textureId)
        assertNull(session.localTextures.get(registered.id))
    }

    @Test
    fun skippingLocalTextureUploadSanitizesAllSyntheticUuidsToNil() = runTest {
        val session = FakeStudioPlanRezSession()
        val unuploadedLocalId = UUID.fromString("4c504c54-4c54-4000-8000-000000000077")
        val plan = StudioPlan(
            name = "DraftBox",
            prims = listOf(
                StudioPlanPrim(
                    name = "Draft",
                    textures = TextureEntry(
                        default = FaceAppearance(unuploadedLocalId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                        faces = emptyMap(),
                    ),
                ),
            ),
        )

        val coordinator = StudioPlanRezCoordinator(session)
        val outcome = coordinator.rezPlan(plan = plan, uploadLocalTextures = false)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val (_, sentTe) = session.sentTextureEntries.single()
        assertFalse(LocalTextureRegistry.containsSyntheticUuid(sentTe))
        assertEquals(Llsd.NIL_UUID, sentTe.default.textureId)
    }

    @Test
    fun cancellationMidStreamHaltsFurtherPacketsAndReportsPartialCount() = runTest {
        val session = FakeStudioPlanRezSession()
        session.autoEmitObjectUpdate = false
        val secondPrimReached = CompletableDeferred<Unit>()
        session.onRezPrim = { count, assigned ->
            if (count == 1) {
                session.emitSimObject(assigned)
            } else {
                val _ = secondPrimReached.complete(Unit)
            }
        }
        val coordinator = StudioPlanRezCoordinator(session, rezObjectTimeoutMs = 30_000L)
        val plan = StudioPlan(
            name = "Bridge",
            prims = List(4) { StudioPlanPrim(name = "Span $it") },
        )

        var outcome: StudioPlanRezOutcome? = null
        val job: Job = launch {
            outcome = coordinator.rezPlan(plan)
        }

        secondPrimReached.await()
        job.cancel()
        job.join()

        assertTrue("Expected Cancelled, got $outcome", outcome is StudioPlanRezOutcome.Cancelled)
        val cancelled = outcome as StudioPlanRezOutcome.Cancelled
        assertEquals(1, cancelled.rezzedCount)
        assertEquals(listOf(1001L), cancelled.localIds)
        assertTrue(session.sentLinkCalls.isEmpty())
        assertFalse(session.callLog.any { it.startsWith("rezPrim:BOX->1003") })
    }

    @Test
    fun disconnectMidStreamHaltsImmediatelyAndReportsPartialCount() = runTest {
        val session = FakeStudioPlanRezSession()
        session.onRezPrim = { count, _ ->
            if (count == 2) {
                session.state.value = ConnectionState.DISCONNECTED
            }
        }
        val coordinator = StudioPlanRezCoordinator(session)
        val plan = StudioPlan(
            name = "Fence",
            prims = List(5) { StudioPlanPrim(name = "Post $it") },
        )

        val outcome = coordinator.rezPlan(plan)
        assertTrue("Expected Interrupted, got $outcome", outcome is StudioPlanRezOutcome.Interrupted)
        val interrupted = outcome as StudioPlanRezOutcome.Interrupted
        assertEquals(2, interrupted.rezzedCount)
        assertEquals(listOf(1001L, 1002L), interrupted.localIds)
        assertEquals(
            StudioPlanRezInterruptionReason.DisconnectedAfterRezzingPrim("Post 1"),
            interrupted.interruptionReason,
        )
        assertTrue(session.sentLinkCalls.isEmpty())
    }

    @Test
    fun codecEmitsTypedParseExceptionsForAllInvalidPayloads() {
        val emptyErr = runCatching { StudioPlanCodec.parse("   ") }.exceptionOrNull() as? StudioPlanParseException
        assertEquals(StudioPlanParseFailure.EmptyFile, emptyErr?.failure)

        val badJsonErr = runCatching { StudioPlanCodec.parse("{not-json") }.exceptionOrNull() as? StudioPlanParseException
        assertEquals(StudioPlanParseFailure.InvalidJson, badJsonErr?.failure)

        val badVersionErr = runCatching {
            StudioPlanCodec.parse("""{"version":99,"name":"Future","prims":[]}""")
        }.exceptionOrNull() as? StudioPlanParseException
        assertEquals(
            StudioPlanParseFailure.UnsupportedSchemaVersion(
                version = 99,
                expectedVersion = StudioPlanCodec.CURRENT_SCHEMA_VERSION,
            ),
            badVersionErr?.failure,
        )

        val badRootErr = runCatching {
            StudioPlanCodec.parse("""{"version":1,"name":"Out","rootIndex":3,"prims":[{"name":"Only"}]}""")
        }.exceptionOrNull() as? StudioPlanParseException
        assertEquals(
            StudioPlanParseFailure.RootIndexOutOfRange(rootIndex = 3, primCount = 1),
            badRootErr?.failure,
        )

        val badTexErr = runCatching {
            StudioPlanCodec.parse(
                """{"version":1,"name":"Tex","prims":[],"localTextures":[{"localTextureId":"not-a-uuid"}]}""",
            )
        }.exceptionOrNull() as? StudioPlanParseException
        assertEquals(StudioPlanParseFailure.InvalidLocalTextureId, badTexErr?.failure)
    }

    @Test
    fun rezPlanEmitsTypedFailureReasonWhenObjectUpdateTimesOut() = runTest {
        val session = FakeStudioPlanRezSession()
        session.autoEmitObjectUpdate = false
        val coordinator = StudioPlanRezCoordinator(session, rezObjectTimeoutMs = 50L)
        val plan = StudioPlan(
            name = "TimeoutBox",
            prims = listOf(StudioPlanPrim(name = "StuckPrim")),
        )

        val outcome = coordinator.rezPlan(plan)
        assertTrue("Expected Failed, got $outcome", outcome is StudioPlanRezOutcome.Failed)
        val failed = outcome as StudioPlanRezOutcome.Failed
        assertEquals(0, failed.rezzedCount)
        assertEquals(StudioPlanRezFailureReason.ObjectUpdateTimedOut("StuckPrim"), failed.failureReason)
    }

    @Test
    fun bystanderChildAttachmentAndDistantPrimsDoNotHijackRezPlan() = runTest {
        val session = FakeStudioPlanRezSession()
        session.autoEmitObjectUpdate = false
        val target = Vec3(130f, 128f, 25f)
        session.rezTargetOverride = target

        val otherResidentLocalId = 2001L
        val otherResidentFullId = UUID(0x5555, otherResidentLocalId)
        val childLocalId = 2002L
        val attachmentLocalId = 2003L
        val distantLocalId = 2004L
        val realLocalId = 2005L

        val rezStarted = CompletableDeferred<Unit>()
        session.onRezPrim = { _, _ ->
            // Stream decoys first: another resident's prim, a child prim, an attachment, and a distant prim.
            session.emitSimObject(
                localId = otherResidentLocalId,
                fullId = otherResidentFullId,
                updateFlags = SimObject.FLAGS_CREATE_SELECTED,
                position = target,
            )
            session.scene.applyObjectOwner(otherResidentFullId, OTHER_ID)
            session.emitSimObject(
                localId = childLocalId,
                parent = 999L,
                updateFlags = SimObject.FLAGS_CREATE_SELECTED,
                position = target,
            )
            session.emitSimObject(
                localId = attachmentLocalId,
                state = 0x10,
                updateFlags = SimObject.FLAGS_CREATE_SELECTED,
                position = target,
            )
            session.emitSimObject(
                localId = distantLocalId,
                updateFlags = SimObject.FLAGS_CREATE_SELECTED,
                position = Vec3(target.x + 12f, target.y, target.z),
            )
            val _ = rezStarted.complete(Unit)
        }

        val coordinator = StudioPlanRezCoordinator(session, rezObjectTimeoutMs = 5_000L)
        val plan = StudioPlan(
            name = "SandboxBuild",
            prims = listOf(StudioPlanPrim(name = "MyBox", preset = PrimPreset.BOX)),
        )

        var outcome: StudioPlanRezOutcome? = null
        val job = launch {
            outcome = coordinator.rezPlan(plan)
        }

        rezStarted.await()
        assertTrue(session.scene.get(attachmentLocalId)!!.attachmentPoint != 0)
        // None of the decoys should have been mutated.
        assertFalse(session.callLog.any { it.startsWith("shape:") })

        // Now stream the real rezzed prim near rezTarget with FLAGS_CREATE_SELECTED.
        session.emitSimObject(
            localId = realLocalId,
            updateFlags = SimObject.FLAGS_CREATE_SELECTED,
            position = Vec3(target.x + 0.5f, target.y, target.z),
            params = PrimParams(pathCurve = PrimPreset.BOX.pathCurve, profileCurve = PrimPreset.BOX.profileCurve),
        )
        job.join()

        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(listOf(realLocalId), completed.localIds)
        assertTrue(session.callLog.contains("rename:$realLocalId:MyBox"))
        assertFalse(session.callLog.any { it.contains(":$otherResidentLocalId") })
        assertFalse(session.callLog.any { it.contains(":$childLocalId") })
        assertFalse(session.callLog.any { it.contains(":$attachmentLocalId") })
        assertFalse(session.callLog.any { it.contains(":$distantLocalId") })
        assertEquals(listOf(realLocalId), session.deselectedLocalIds)
    }

    @Test
    fun createSelectedRootPrimNearTargetMatchesImmediatelyWithoutInspect() = runTest {
        val session = FakeStudioPlanRezSession()
        val target = Vec3(130f, 128f, 25f)
        session.rezTargetOverride = target

        val coordinator = StudioPlanRezCoordinator(session)
        val plan = StudioPlan(
            name = "FastBuild",
            prims = listOf(StudioPlanPrim(name = "QuickBox", preset = PrimPreset.BOX)),
        )

        val outcome = coordinator.rezPlan(plan)
        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(listOf(1001L), completed.localIds)
        assertEquals(listOf(SimObject.FLAGS_CREATE_SELECTED), session.sentAddFlags)
        assertTrue("Expected zero inspectObject calls, got ${session.inspectedLocalIds}", session.inspectedLocalIds.isEmpty())
        assertEquals(listOf(1001L), session.deselectedLocalIds)
    }

    @Test
    fun fallbackInspectsNearbyRootPrimsAndMatchesOnlyOnceOwnerAndShapeConfirmed() = runTest {
        val session = FakeStudioPlanRezSession()
        session.autoEmitObjectUpdate = false
        val target = Vec3(130f, 128f, 25f)
        session.rezTargetOverride = target

        val otherCylinderId = 3001L
        val otherCylinderFullId = UUID(0x7777, otherCylinderId)
        val selfBoxId = 3002L
        val selfBoxFullId = UUID(0x7777, selfBoxId)
        val selfCylinderId = 3003L
        val selfCylinderFullId = UUID(0x7777, selfCylinderId)

        val inspectedAll = CompletableDeferred<Unit>()
        session.onInspectObject = { localId ->
            if (localId == otherCylinderId) {
                session.emitObjectOwnerProperty(otherCylinderFullId, OTHER_ID)
            } else if (localId == selfBoxId) {
                session.emitObjectOwnerProperty(selfBoxFullId, SELF_ID)
            }
            if (
                otherCylinderId in session.inspectedLocalIds &&
                selfBoxId in session.inspectedLocalIds &&
                selfCylinderId in session.inspectedLocalIds
            ) {
                val _ = inspectedAll.complete(Unit)
            }
        }
        session.onRezPrim = { _, _ ->
            // Simulator omits FLAGS_CREATE_SELECTED on all three nearby unseen root prims.
            session.emitSimObject(
                localId = otherCylinderId,
                fullId = otherCylinderFullId,
                updateFlags = 0L,
                position = target,
                params = PrimParams(pathCurve = PrimPreset.CYLINDER.pathCurve, profileCurve = PrimPreset.CYLINDER.profileCurve),
            )
            session.emitSimObject(
                localId = selfBoxId,
                fullId = selfBoxFullId,
                updateFlags = 0L,
                position = target,
                params = PrimParams(pathCurve = PrimPreset.BOX.pathCurve, profileCurve = PrimPreset.BOX.profileCurve),
            )
            session.emitSimObject(
                localId = selfCylinderId,
                fullId = selfCylinderFullId,
                updateFlags = 0L,
                position = Vec3(target.x + 1.0f, target.y, target.z),
                params = PrimParams(pathCurve = PrimPreset.CYLINDER.pathCurve, profileCurve = PrimPreset.CYLINDER.profileCurve),
            )
        }

        val coordinator = StudioPlanRezCoordinator(session, rezObjectTimeoutMs = 5_000L)
        val plan = StudioPlan(
            name = "OpenSimFallback",
            prims = listOf(StudioPlanPrim(name = "Pillar", preset = PrimPreset.CYLINDER)),
        )

        var outcome: StudioPlanRezOutcome? = null
        val job = launch {
            outcome = coordinator.rezPlan(plan)
        }

        inspectedAll.await()
        // Before selfCylinderId's owner is confirmed, no prim should have been mutated yet.
        assertFalse(session.callLog.any { it.startsWith("shape:") })
        // Each nearby unseen root prim should be inspected at most once.
        assertEquals(3, session.inspectedLocalIds.size)
        assertEquals(setOf(otherCylinderId, selfBoxId, selfCylinderId), session.inspectedLocalIds.toSet())

        // Confirm ownership via ObjectProperties for selfCylinderId.
        session.emitObjectOwnerProperty(selfCylinderFullId, SELF_ID)
        job.join()

        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(listOf(selfCylinderId), completed.localIds)
        assertTrue(session.callLog.contains("rename:$selfCylinderId:Pillar"))
        assertFalse(session.callLog.any { it.contains(":$otherCylinderId") })
        assertFalse(session.callLog.any { it.contains(":$selfBoxId") })
        assertEquals(listOf(selfCylinderId), session.deselectedLocalIds)
    }

    @Test
    fun fallbackMatchesWhenSceneStoreApplyObjectOwnerConfirmsOwnership() = runTest {
        val session = FakeStudioPlanRezSession()
        session.autoEmitObjectUpdate = false
        val target = Vec3(130f, 128f, 25f)
        session.rezTargetOverride = target

        val realId = 4001L
        val realFullId = UUID(0x8888, realId)
        val inspected = CompletableDeferred<Unit>()
        session.onInspectObject = { localId ->
            if (localId == realId) {
                val _ = inspected.complete(Unit)
            }
        }
        session.onRezPrim = { _, _ ->
            session.emitSimObject(
                localId = realId,
                fullId = realFullId,
                updateFlags = 0L,
                position = target,
                params = PrimParams(pathCurve = PrimPreset.SPHERE.pathCurve, profileCurve = PrimPreset.SPHERE.profileCurve),
            )
        }

        val coordinator = StudioPlanRezCoordinator(session, rezObjectTimeoutMs = 5_000L)
        val plan = StudioPlan(
            name = "ApplyOwnerFallback",
            prims = listOf(StudioPlanPrim(name = "Orb", preset = PrimPreset.SPHERE)),
        )

        var outcome: StudioPlanRezOutcome? = null
        val job = launch {
            outcome = coordinator.rezPlan(plan)
        }

        inspected.await()
        session.scene.applyObjectOwner(realFullId, SELF_ID)
        job.join()

        assertTrue("Expected Completed, got $outcome", outcome is StudioPlanRezOutcome.Completed)
        val completed = outcome as StudioPlanRezOutcome.Completed
        assertEquals(listOf(realId), completed.localIds)
        assertEquals(listOf(realId), session.inspectedLocalIds)
        assertEquals(listOf(realId), session.deselectedLocalIds)
    }

    @Test
    fun unrelatedOrUnownedPrimsTimeOutWithZeroMutations() = runTest {
        val session = FakeStudioPlanRezSession()
        session.autoEmitObjectUpdate = false
        val target = Vec3(130f, 128f, 25f)
        session.rezTargetOverride = target

        val unownedId = 5001L
        val otherOwnerId = 5002L
        val otherOwnerFullId = UUID(0x9999, otherOwnerId)
        val childId = 5003L
        val attachmentId = 5004L

        session.onRezPrim = { _, _ ->
            session.emitSimObject(
                localId = unownedId,
                updateFlags = 0L,
                position = target,
                params = PrimParams(pathCurve = PrimPreset.BOX.pathCurve, profileCurve = PrimPreset.BOX.profileCurve),
            )
            session.emitSimObject(
                localId = otherOwnerId,
                fullId = otherOwnerFullId,
                updateFlags = 0L,
                position = target,
                params = PrimParams(pathCurve = PrimPreset.BOX.pathCurve, profileCurve = PrimPreset.BOX.profileCurve),
            )
            session.emitObjectOwnerProperty(otherOwnerFullId, OTHER_ID)
            session.emitSimObject(
                localId = childId,
                parent = 777L,
                updateFlags = SimObject.FLAGS_CREATE_SELECTED,
                position = target,
            )
            session.emitSimObject(
                localId = attachmentId,
                state = 0x10,
                updateFlags = SimObject.FLAGS_CREATE_SELECTED,
                position = target,
            )
        }

        val coordinator = StudioPlanRezCoordinator(session, rezObjectTimeoutMs = 50L)
        val plan = StudioPlan(
            name = "DroppedRez",
            prims = listOf(
                StudioPlanPrim(name = "TargetPrim", preset = PrimPreset.BOX),
                StudioPlanPrim(name = "SecondPrim", preset = PrimPreset.BOX),
            ),
        )

        val outcome = coordinator.rezPlan(plan)
        assertTrue("Expected Failed, got $outcome", outcome is StudioPlanRezOutcome.Failed)
        val failed = outcome as StudioPlanRezOutcome.Failed
        assertEquals(0, failed.rezzedCount)
        assertTrue(failed.localIds.isEmpty())
        assertEquals(StudioPlanRezFailureReason.ObjectUpdateTimedOut("TargetPrim"), failed.failureReason)
        assertEquals(listOf("rezPrim:BOX->1001"), session.callLog)
        assertTrue(session.sentLinkCalls.isEmpty())
        assertTrue(session.deselectedLocalIds.isEmpty())
    }

    companion object {
        private val SELF_ID: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111")
        private val OTHER_ID: UUID = UUID.fromString("22222222-2222-4222-8222-222222222222")

        private fun defaultParcel(
            ownerId: UUID? = SELF_ID,
            groupId: UUID? = null,
            ownerIsGroup: Boolean = false,
            parcelFlags: Long = ParcelFlags.CREATE_OBJECTS,
            maxPrims: Int? = 200,
            totalPrims: Int? = 20,
        ): ParcelInfo = ParcelInfo(
            localId = 1,
            name = "Sandbox Parcel",
            description = "",
            areaSqm = 1024,
            ownerId = ownerId,
            maxPrims = maxPrims,
            totalPrims = totalPrims,
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = parcelFlags,
            groupId = groupId,
            ownerIsGroup = ownerIsGroup,
        )
    }
}
