package app.linkpoint.core.scene

import app.linkpoint.core.image.LocalTextureRegistry
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.mock.ObjectPackets
import app.linkpoint.core.mock.ObjectSpec
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupInfo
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

        val callLog = ArrayList<String>()
        val sentTextureEntries = ArrayList<Pair<Long, TextureEntry>>()
        val sentLinkCalls = ArrayList<List<Long>>()
        var nextLocalId: Long = 1001L
        var uploadFeePerTexture: Int = 10
        var onRezPrim: ((Int, Long) -> Unit)? = null
        var autoEmitObjectUpdate: Boolean = true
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

        override fun rezPrim(preset: PrimPreset): Boolean {
            rezCount += 1
            val assigned = nextLocalId++
            callLog += "rezPrim:${preset.name}->$assigned"
            if (autoEmitObjectUpdate) {
                emitSimObject(assigned)
            }
            onRezPrim?.invoke(rezCount, assigned)
            return true
        }

        fun emitSimObject(localId: Long) {
            scene.process(
                Received(
                    Msg.ObjectUpdate,
                    ObjectPackets.full(ObjectSpec(localId = localId, position = Vec3(128f, 128f, 25f))),
                ),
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
