package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.AlignAxis
import app.linkpoint.core.scene.AlignEdge
import app.linkpoint.core.scene.AlignMode
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FlexibleParams
import app.linkpoint.core.scene.GeometrySnapKind
import app.linkpoint.core.scene.GeometrySnapTarget
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.MediaEntry
import app.linkpoint.core.scene.ObjectPhysicsData
import app.linkpoint.core.scene.PhysicalMaterial
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.InetSocketAddress
import java.util.UUID

class LiveSessionBuildBackendTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun createDisconnectedSession(): Pair<ViewerSession, CoroutineScope> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(
            http = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL),
            scope = scope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        return session to scope
    }

    @Test
    fun disconnectedLiveBackendReportsDisconnectedMessageAndAbortsAllMutations() = runBlocking {
        val (session, scope) = createDisconnectedSession()
        try {
            val disconnectedMsg = "Reconnecting to simulator. Please wait."
            val backend = LiveSessionBuildBackend(
                session = session,
                disconnectedMessage = disconnectedMsg,
            )

            assertTrue(backend.isLiveSession)
            assertFalse(backend.canMutate)
            assertTrue(backend.supportsLiveScriptExecution)
            assertTrue(backend.supportsGroupDeed)
            assertTrue(backend.supportsServerLandImpact)
            assertTrue(backend.supportsServerInventory)
            assertEquals(disconnectedMsg, backend.disconnectedMessage)

            val objId = UUID.randomUUID()
            val itemId = UUID.randomUUID()
            val groupId = UUID.randomUUID()
            val simObj = SimObject(localId = 101L, fullId = objId)
            val defaultFace = FaceAppearance(
                textureId = UUID(0L, 0L),
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
            )
            val defaultLight = LightParams(
                colorR = 1f,
                colorG = 1f,
                colorB = 1f,
                intensity = 1f,
                radius = 5f,
                falloff = 0.75f,
                cutoff = 0f,
            )
            val defaultLightImage = LightImageParams(
                texture = UUID.randomUUID(),
                fov = 1.5f,
                focus = 0f,
                ambiance = 0f,
            )

            val errors = mutableListOf<String>()
            val recordError: (String) -> Unit = { errors += it }

            assertFalse(backend.rezPrim(PrimPreset.BOX, recordError))
            assertFalse(backend.duplicateObject(101L, recordError))
            assertFalse(backend.deleteObject(101L, recordError))
            assertFalse(backend.linkObjects(listOf(101L, 102L), recordError))
            assertFalse(backend.delinkObjects(listOf(101L, 102L), recordError))
            assertFalse(backend.editObjectTransform(101L, position = Vec3(1f, 2f, 3f), onError = recordError))
            assertFalse(
                backend.editObjectTransformsBatch(
                    listOf(BuildTransformUpdate(101L, position = Vec3(1f, 2f, 3f))),
                    onError = recordError,
                ),
            )
            assertNull(
                backend.applyAlign(
                    selectedLocalIds = listOf(101L, 102L),
                    mode = AlignMode.FLUSH,
                    axis = AlignAxis.X,
                    edge = AlignEdge.CENTER,
                    anchorToLastRoot = false,
                    onError = recordError,
                ),
            )
            assertNull(
                backend.applyGeometrySnapAlign(
                    root = simObj,
                    sourceTarget = GeometrySnapTarget(GeometrySnapKind.FACE_CENTER, Vec3.ZERO, Vec3(1f, 0f, 0f)),
                    destinationTarget = GeometrySnapTarget(GeometrySnapKind.FACE_CENTER, Vec3(1f, 0f, 0f), Vec3(-1f, 0f, 0f)),
                    onError = recordError,
                ),
            )
            assertFalse(backend.updateObjectShape(101L, PrimParams(), recordError))
            assertFalse(backend.updateObjectSculpt(101L, SculptInfo(UUID.randomUUID(), 1), recordError))
            assertFalse(backend.updateObjectTextureEntry(101L, TextureEntry(default = defaultFace, faces = emptyMap()), recordError))
            assertNull(backend.applyPlanarTextureAlign(listOf(101L, 102L), faceIndex = 0, onError = recordError))
            assertFalse(backend.applyBaseMaterial(101L, objId, listOf(0), UUID.randomUUID(), recordError))
            assertFalse(backend.commitFacesMaterialEdit(101L, objId, listOf(0), GltfMaterial(), recordError))
            val mediaResult = backend.updateObjectMedia(101L, listOf(0), MediaEntry(homeUrl = "https://example.org"), recordError)
            assertTrue(mediaResult.isFailure)
            assertEquals(disconnectedMsg, mediaResult.exceptionOrNull()?.message)
            assertFalse(backend.updateObjectLight(101L, defaultLight, recordError))
            assertFalse(backend.updateObjectLightImage(101L, defaultLightImage, recordError))
            assertFalse(backend.updateObjectFlexible(101L, FlexibleParams(), recordError))
            assertNull(backend.requestObjectPhysicsData(objId))
            assertFalse(backend.updateObjectPhysics(101L, ObjectPhysicsData(), recordError))
            assertFalse(backend.updateObjectReflectionProbe(101L, ReflectionProbeParams(), recordError))
            assertFalse(backend.updateObjectAnimesh(101L, enabled = true, onError = recordError))
            assertFalse(
                backend.updateObjectFlags(
                    localId = 101L,
                    usePhysics = true,
                    isTemporary = false,
                    isPhantom = false,
                    castShadows = true,
                    onError = recordError,
                ),
            )
            assertFalse(backend.updateObjectClickAction(101L, clickAction = 0, onError = recordError))
            assertFalse(backend.updateObjectMaterial(101L, material = PhysicalMaterial.STONE, onError = recordError))
            assertFalse(backend.updateObjectSale(101L, saleType = 1, salePrice = 10, onError = recordError))
            assertFalse(backend.renameObject(101L, "Test", "Desc", recordError))
            assertFalse(
                backend.setObjectPermissionMask(
                    localId = 101L,
                    field = ObjectPermissionsLogic.FIELD_NEXT_OWNER,
                    newMask = ObjectPermissionsLogic.PERM_COPY,
                    previousMask = 0L,
                    onError = recordError,
                ),
            )
            assertFalse(backend.setObjectGroup(101L, groupId, recordError))
            assertFalse(backend.deedObjectToGroup(101L, groupId, recordError))
            assertFalse(backend.requestTaskInventory(101L, recordError))
            assertFalse(backend.createTaskScript(101L, "New Script", recordError))
            assertFalse(backend.createTaskNotecard(101L, "New Note", recordError))
            assertFalse(backend.removeTaskInventoryItem(101L, objId, itemId, recordError))
            assertFalse(backend.setScriptRunning(objId, itemId, running = true, onError = recordError))
            assertFalse(backend.resetScript(objId, itemId, recordError))
            assertFalse(
                backend.copyInventoryToTask(
                    101L,
                    InventoryItem(
                        id = itemId,
                        parentId = UUID.randomUUID(),
                        name = "Asset",
                        description = "",
                        assetType = 0,
                        invType = 0,
                        assetId = UUID.randomUUID(),
                    ),
                    recordError,
                ),
            )

            assertEquals(37, errors.size)
            assertTrue(
                "Expected every error to match disconnectedMessage, got: $errors",
                errors.all { it == disconnectedMsg },
            )
        } finally {
            scope.cancel()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun configureConnectedSession(
        session: ViewerSession,
        scope: CoroutineScope,
        agentId: UUID = UUID.randomUUID(),
        sessionId: UUID = UUID.randomUUID(),
        activeGroupId: UUID? = null,
    ): Circuit {
        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, agentId)

        val sessionField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionField.isAccessible = true
        sessionField.set(session, sessionId)

        val activeGroupField = ViewerSession::class.java.getDeclaredField("_activeGroupId")
        activeGroupField.isAccessible = true
        (activeGroupField.get(session) as MutableStateFlow<UUID?>).value = activeGroupId

        val circuit = Circuit(
            scope = scope,
            remote = InetSocketAddress("127.0.0.1", 9000),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        val circuitField = ViewerSession::class.java.getDeclaredField("circuit")
        circuitField.isAccessible = true
        circuitField.set(session, circuit)
        return circuit
    }

    @Suppress("UNCHECKED_CAST")
    private fun setObjectProperties(session: ViewerSession, props: Map<UUID, ObjectInspectInfo>) {
        val field = ViewerSession::class.java.getDeclaredField("_objectProperties")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<Map<UUID, ObjectInspectInfo>>).value = props
    }

    @Suppress("UNCHECKED_CAST")
    private fun pendingPacketBytes(circuit: Circuit): List<ByteArray> {
        val pendingField = Circuit::class.java.getDeclaredField("pending")
        pendingField.isAccessible = true
        val pendingMap = pendingField.get(circuit) as Map<Int, Any>
        return pendingMap.entries.sortedBy { it.key }.map { (_, entry) ->
            val bytesField = entry.javaClass.getDeclaredField("bytes")
            bytesField.isAccessible = true
            bytesField.get(entry) as ByteArray
        }
    }

    @Test
    fun linkObjectsDeduplicatesAndOrdersLastSelectedPrimFirst() {
        val (session, scope) = createDisconnectedSession()
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val circuit = configureConnectedSession(session, scope, agentId = agentId, sessionId = sessionId)
        try {
            val backend = LiveSessionBuildBackend(session = session)
            val errors = mutableListOf<String>()

            // Fewer than 2 unique IDs must return false without sending any packet.
            assertFalse(backend.linkObjects(emptyList()) { errors += it })
            assertFalse(backend.linkObjects(listOf(101L)) { errors += it })
            assertFalse(backend.linkObjects(listOf(101L, 101L)) { errors += it })
            assertTrue(errors.isEmpty())
            assertTrue(pendingPacketBytes(circuit).isEmpty())

            // Duplicates removed; last distinct selected ID (103L) is placed first as linkset root.
            assertTrue(backend.linkObjects(listOf(101L, 102L, 101L, 103L)) { errors += it })
            assertTrue(errors.isEmpty())

            val packets = pendingPacketBytes(circuit)
            assertEquals(1, packets.size)
            val decoded = PacketCodec.decode(packets.single())
            assertEquals(Msg.ObjectLink, decoded.messageId)
            val reader = WireReader(decoded.body)
            assertEquals(agentId, reader.uuid())
            assertEquals(sessionId, reader.uuid())
            assertEquals(3, reader.u8())
            assertEquals(103L, reader.u32())
            assertEquals(101L, reader.u32())
            assertEquals(102L, reader.u32())
            assertEquals(0, reader.remaining)
        } finally {
            circuit.close()
            scope.cancel()
        }
    }

    @Test
    fun isObjectMovableRespectsOwnerMoveLockBit() {
        val (session, scope) = createDisconnectedSession()
        val selfId = UUID.randomUUID()
        val circuit = configureConnectedSession(session, scope, agentId = selfId)
        try {
            val lockedId = UUID.randomUUID()
            val unlockedId = UUID.randomUUID()
            val lockedObj = SimObject(localId = 201L, fullId = lockedId)
            val unlockedObj = SimObject(localId = 202L, fullId = unlockedId)
            setObjectProperties(
                session,
                mapOf(
                    lockedId to ObjectInspectInfo(
                        objectId = lockedId,
                        ownerId = selfId,
                        ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
                    ),
                    unlockedId to ObjectInspectInfo(
                        objectId = unlockedId,
                        ownerId = selfId,
                        ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_MOVE,
                    ),
                ),
            )
            val backend = LiveSessionBuildBackend(session = session)
            assertFalse(backend.isObjectMovable(lockedObj))
            assertTrue(backend.isObjectMovable(unlockedObj))
        } finally {
            circuit.close()
            scope.cancel()
        }
    }

    @Test
    fun contentsActionsCatchPermissionIllegalArgumentExceptionAndReportError() {
        val (session, scope) = createDisconnectedSession()
        val selfId = UUID.randomUUID()
        val otherOwnerId = UUID.randomUUID()
        val circuit = configureConnectedSession(session, scope, agentId = selfId)
        try {
            val objId = UUID.randomUUID()
            val itemId = UUID.randomUUID()
            val simObj = SimObject(localId = 301L, fullId = objId)
            session.scene.putObject(simObj)
            setObjectProperties(
                session,
                mapOf(
                    objId to ObjectInspectInfo(
                        objectId = objId,
                        ownerId = otherOwnerId,
                        ownerMask = ObjectPermissionsLogic.PERM_COPY,
                    ),
                ),
            )

            val backend = LiveSessionBuildBackend(
                session = session,
                taskPermissionError = { "Localized permission failure" },
            )
            val errors = mutableListOf<String>()
            val recordError: (String) -> Unit = { errors += it }
            val inventoryItem = InventoryItem(
                id = itemId,
                parentId = UUID.randomUUID(),
                name = "TestAsset",
                description = "",
                assetType = 0,
                invType = 0,
                assetId = UUID.randomUUID(),
            )

            assertFalse(backend.createTaskScript(301L, "BlockedScript", recordError))
            assertFalse(backend.removeTaskInventoryItem(301L, objId, itemId, recordError))
            assertFalse(backend.setScriptRunning(objId, itemId, running = true, onError = recordError))
            assertFalse(backend.resetScript(objId, itemId, recordError))
            assertFalse(backend.copyInventoryToTask(301L, inventoryItem, recordError))

            assertEquals(5, errors.size)
            assertTrue(
                "Expected non-blank permission error messages, got: $errors",
                errors.all { it == "Localized permission failure" },
            )
            assertTrue(pendingPacketBytes(circuit).isEmpty())
        } finally {
            circuit.close()
            scope.cancel()
        }
    }

    @Test
    fun updateObjectSculptSendsObjectExtraParamsAndProtectsMeshObjects() {
        val (session, scope) = createDisconnectedSession()
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val circuit = configureConnectedSession(session, scope, agentId = agentId, sessionId = sessionId)
        try {
            val primObj = SimObject(localId = 401L, fullId = UUID.randomUUID())
            val meshObj = SimObject(
                localId = 402L,
                fullId = UUID.randomUUID(),
                sculpt = SculptInfo(UUID.randomUUID(), 5),
            )
            session.scene.putObject(primObj)
            session.scene.putObject(meshObj)

            val backend = LiveSessionBuildBackend(session = session)
            val sculptAssetId = UUID.randomUUID()
            val sculpt = SculptInfo(assetId = sculptAssetId, type = 2 or 0x80)
            assertTrue(backend.updateObjectSculpt(401L, sculpt))
            assertEquals(sculpt, session.scene.get(401L)?.sculpt)

            val packets = pendingPacketBytes(circuit)
            assertEquals(1, packets.size)
            val decoded = PacketCodec.decode(packets.single())
            assertEquals(Msg.ObjectExtraParams, decoded.messageId)

            // Mesh objects cannot be mutated by shape or sculpt writes, and mesh sculpt payloads are rejected.
            assertFalse(backend.updateObjectShape(402L, PrimParams(profileHollow = 0.5f)))
            assertFalse(backend.updateObjectSculpt(402L, sculpt))
            assertFalse(backend.updateObjectSculpt(401L, SculptInfo(UUID.randomUUID(), 5)))
            assertEquals(1, pendingPacketBytes(circuit).size)

            // Clearing sculpt on a non-mesh prim sends ObjectExtraParams and clears local scene state.
            assertTrue(backend.updateObjectSculpt(401L, null))
            assertNull(session.scene.get(401L)?.sculpt)
            assertEquals(2, pendingPacketBytes(circuit).size)
        } finally {
            circuit.close()
            scope.cancel()
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun setTaskInventories(session: ViewerSession, inventories: Map<UUID, List<TaskInventoryItem>>) {
        val field = ViewerSession::class.java.getDeclaredField("_taskInventories")
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<Map<UUID, List<TaskInventoryItem>>>).value = inventories
    }

    @Test
    fun deployTaskScriptSanitizesExceptionsAndUsesInjectedLocalizedFallbacks() = runBlocking {
        val failingHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = throw java.net.SocketTimeoutException("RAW_SECRET_DEPLOY_TIMEOUT")
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = ViewerSession(
            http = failingHttp,
            scope = scope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        val selfId = UUID.randomUUID()
        val circuit = configureConnectedSession(session, scope, agentId = selfId)
        try {
            val missingPrimErrors = mutableListOf<String>()
            val backend = LiveSessionBuildBackend(
                session = session,
                formatScriptDeployError = { err -> "Sanitized:${err::class.java.simpleName}" },
                scriptDeployMissingPrimMessage = "Localized missing prim",
                scriptDeployInventoryTimeoutMessage = "Localized inventory timeout",
                scriptDeployCompileFailedMessage = "Localized compile failed",
                scriptDeployFailedMessage = "Localized deploy failed",
            )

            // 1. Missing prim uses injected localized missing prim message
            val missingResult = backend.deployTaskScript(
                localId = 999L,
                objectId = null,
                name = "Linkpoint Particles",
                source = "default { state_entry() {} }",
                onError = { missingPrimErrors += it },
            )
            assertFalse(missingResult.success)
            assertEquals("Localized missing prim", missingResult.errorMessage)
            assertEquals(listOf("Localized missing prim"), missingPrimErrors)

            // 2. Caught exception during saveTaskScript routes through formatScriptDeployError without leaking raw text
            val objId = UUID.randomUUID()
            val scriptItemId = UUID.randomUUID()
            session.scene.putObject(SimObject(localId = 501L, fullId = objId))
            setObjectProperties(
                session,
                mapOf(
                    objId to ObjectInspectInfo(
                        objectId = objId,
                        ownerId = selfId,
                        ownerMask = ObjectPermissionsLogic.PERM_MODIFY or ObjectPermissionsLogic.PERM_COPY,
                    ),
                ),
            )
            val emitterJob = launch {
                delay(25L)
                setTaskInventories(
                    session,
                    mapOf(
                        objId to listOf(
                            TaskInventoryItem(
                                itemId = scriptItemId,
                                parentId = objId,
                                assetId = UUID.randomUUID(),
                                name = "Linkpoint Particles",
                                description = "",
                                assetType = 10,
                                invType = 10,
                                ownerMask = ObjectPermissionsLogic.PERM_MODIFY,
                            ),
                        ),
                    ),
                )
            }
            val deployErrors = mutableListOf<String>()
            val deployResult = backend.deployTaskScript(
                localId = 501L,
                objectId = objId,
                name = "Linkpoint Particles",
                source = "default { state_entry() {} }",
                onError = { deployErrors += it },
            )
            emitterJob.join()

            assertFalse(deployResult.success)
            assertTrue(
                "Expected sanitized error from formatter, got: ${deployResult.errorMessage}",
                deployResult.errorMessage?.startsWith("Sanitized:") == true,
            )
            assertFalse(
                "Raw exception text must not leak: ${deployResult.errorMessage}",
                deployResult.errorMessage.orEmpty().contains("RAW_SECRET_DEPLOY_TIMEOUT"),
            )
            assertEquals(listOf(deployResult.errorMessage), deployErrors)

            // 3. Without a custom formatter, falls back to scriptDeployFailedMessage
            val fallbackErrors = mutableListOf<String>()
            val fallbackBackend = LiveSessionBuildBackend(
                session = session,
                scriptDeployFailedMessage = "Localized fallback failure",
            )
            val secondScriptId = UUID.randomUUID()
            val secondEmitterJob = launch {
                delay(25L)
                setTaskInventories(
                    session,
                    mapOf(
                        objId to listOf(
                            TaskInventoryItem(
                                itemId = scriptItemId,
                                parentId = objId,
                                assetId = UUID.randomUUID(),
                                name = "Linkpoint Particles",
                                description = "",
                                assetType = 10,
                                invType = 10,
                                ownerMask = ObjectPermissionsLogic.PERM_MODIFY,
                            ),
                            TaskInventoryItem(
                                itemId = secondScriptId,
                                parentId = objId,
                                assetId = UUID.randomUUID(),
                                name = "Linkpoint Particles",
                                description = "",
                                assetType = 10,
                                invType = 10,
                                ownerMask = ObjectPermissionsLogic.PERM_MODIFY,
                            ),
                        ),
                    ),
                )
            }
            val fallbackResult = fallbackBackend.deployTaskScript(
                localId = 501L,
                objectId = objId,
                name = "Linkpoint Particles",
                source = "default { state_entry() {} }",
                onError = { fallbackErrors += it },
            )
            secondEmitterJob.join()

            assertFalse(fallbackResult.success)
            assertEquals("Localized fallback failure", fallbackResult.errorMessage)
            assertEquals(listOf("Localized fallback failure"), fallbackErrors)
        } finally {
            circuit.close()
            scope.cancel()
        }
    }
}
