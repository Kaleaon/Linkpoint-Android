package app.linkpoint.viewer.ui

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.UrlConnectionHttp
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
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class LiveSessionBuildBackendTest {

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

            assertEquals(35, errors.size)
            assertTrue(
                "Expected every error to match disconnectedMessage, got: $errors",
                errors.all { it == disconnectedMsg },
            )
        } finally {
            scope.cancel()
        }
    }
}
