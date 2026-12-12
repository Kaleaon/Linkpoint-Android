package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.mock.MockGrid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.*
import java.util.UUID
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

/**
 * End-to-end verification of 3D ray-picking, ObjectProperties metadata resolution, ObjectGrab /
 * ObjectDeGrab with face index + UV/ST coordinates, AgentRequestSit / AgentSit, and Stand recovery
 * against [MockGrid] over real UDP sockets.
 */
class WorldObjectInteractionTest {

    private suspend fun <T> eventually(timeoutMs: Long = 10_000, what: String, f: () -> T?): T {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            f()?.let { return it }
            delay(25)
        }
        throw AssertionError("timed out waiting for $what")
    }

    @Test
    fun pickTouchSitAndStandRoundTripAgainstMockGrid() = runBlocking {
        MockGrid().start().use { grid ->
            val http = UrlConnectionHttp(app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val login = LoginClient.login(
                    http,
                    LoginRequest(Grid("mock", "Mock", grid.loginUrl), "Mock Resident", "pw", deviceId = "pick-test"),
                )
                val session = ViewerSession(http, scope, endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL)
                session.connect(login)
                assertEquals(ConnectionState.CONNECTED, session.state.value)

                eventually(what = "scene objects") { if (session.scene.size >= 14) true else null }
                val caps = eventually(what = "mesh capability") {
                    session.capabilities.value.takeIf { "GetMesh2" in it }
                }
                val meshes = MeshFetcher(http, scope, { caps["GetMesh2"] })
                meshes.request(MockGrid.MESH_PYRAMID)
                val pyramidDecoded = eventually(what = "pyramid mesh") { meshes.peek(MockGrid.MESH_PYRAMID) }

                val cpuProvider: (SimObject, Float) -> List<MeshFace>? = { obj, _ ->
                    when {
                        obj.isAvatar -> null
                        obj.sculpt?.kind == SculptKind.MESH -> meshes.peek(obj.sculpt.assetId)?.faces
                        else -> WorldPicker.primFaces(obj.params)
                    }
                }
                assertTrue(pyramidDecoded.faces.isNotEmpty())

                // 1. Ray-pick Object #2 (Checker Pillar, repeatU=2, repeatV=2) and trigger Touch.
                val pillar = eventually(what = "pillar #2") { session.scene.get(2L) }
                val pillarPos = session.scene.worldTransform(pillar)!!.first
                val eye = pillarPos + Vec3(-4f, 0.25f, 0.35f)
                val ray = WorldPicker.screenToRay(
                    normX = 0.5f,
                    normY = 0.5f,
                    eye = eye,
                    lookAt = pillarPos + Vec3(0f, 0.25f, 0.35f),
                    fovYDegrees = 60f,
                    aspect = 1.0f,
                )
                val hit = WorldPicker.pick(ray, session.scene, ignoreLocalId = 40L, geometryProvider = cpuProvider)
                assertNotNull("Ray aimed at Checker Pillar must hit", hit)
                assertEquals(2L, hit!!.obj.localId)
                assertTrue(hit.uv.x in 0f..1f && hit.uv.y in 0f..1f)
                assertTrue(hit.st.x.isFinite() && hit.st.y.isFinite())
                val expectedSt = HudLayout.stCoords(hit.uv.x, hit.uv.y, pillar.textures?.face(hit.faceIndex))
                assertEquals(expectedSt.x, hit.st.x, 1e-5f)
                assertEquals(expectedSt.y, hit.st.y, 1e-5f)

                session.touchObject(hit.obj.localId, hit.faceIndex, hit.worldPoint, hit.uv, hit.st)
                val touches = eventually(what = "ObjectGrab and ObjectDeGrab") {
                    grid.touchesReceived.takeIf { it.size >= 2 }
                }
                val grab = touches[0]
                val deGrab = touches[1]
                assertFalse(grab.isDeGrab)
                assertTrue(deGrab.isDeGrab)
                assertEquals(2L, grab.localId)
                assertEquals(2L, deGrab.localId)
                assertEquals(hit.faceIndex, grab.faceIndex)
                assertEquals(hit.faceIndex, deGrab.faceIndex)
                assertEquals(hit.uv.x, grab.uv.x, 1e-5f)
                assertEquals(hit.uv.y, grab.uv.y, 1e-5f)
                assertEquals(hit.st.x, grab.st.x, 1e-5f)
                assertEquals(hit.st.y, grab.st.y, 1e-5f)
                assertEquals(hit.st.x, deGrab.st.x, 1e-5f)
                assertEquals(hit.st.y, deGrab.st.y, 1e-5f)

                // 2. Mesh triangle hit accuracy on Object #6 (Pyramid Shrine).
                val pyramid = eventually(what = "pyramid #6") { session.scene.get(6L) }
                val pyrPos = session.scene.worldTransform(pyramid)!!.first
                val pyrHitRay = Ray3(origin = pyrPos + Vec3(-5f, 0f, -0.3f), dir = Vec3(1f, 0f, 0f))
                val pyrHit = WorldPicker.pick(pyrHitRay, session.scene, ignoreLocalId = 40L, geometryProvider = cpuProvider)
                assertNotNull(pyrHit)
                assertEquals(6L, pyrHit!!.obj.localId)

                // Ray through upper corner of #6's 3x3x3 bounding box (offset +1.35m Y, +1.35m Z) misses sloped mesh triangles.
                val pyrCornerRay = Ray3(origin = pyrPos + Vec3(-5f, 1.35f, 1.35f), dir = Vec3(1f, 0f, 0f))
                val pyrCornerHit = WorldPicker.pick(pyrCornerRay, session.scene, ignoreLocalId = 40L, geometryProvider = cpuProvider)
                assertNotEquals("Empty OBB corner of pyramid mesh must not hit #6", 6L, pyrCornerHit?.obj?.localId)

                // 3. ObjectProperties + owner name resolution for Object #1 (Mock Bench).
                val benchId = UUID(0x1234, 1L)
                session.requestObjectProperties(1L, benchId, force = true)
                val benchProps = eventually(what = "Mock Bench properties") {
                    session.objectProperties.value[benchId]
                }
                assertEquals("Mock Bench", benchProps.name)
                assertEquals("Sit Here", benchProps.sitName)
                assertEquals("Touch", benchProps.touchName)
                val ownerUuid = benchProps.ownerId
                assertNotNull(ownerUuid)
                val ownerName = eventually(what = "owner name") {
                    session.knownNames.value[ownerUuid]
                }
                assertEquals("Friendly Pal", ownerName)

                // 4. Sit on Object #1 -> sends AgentRequestSit, waits for AvatarSitResponse, sends AgentSit, and seats avatar once parented.
                assertFalse(session.isSeated.value)
                assertTrue(session.sitOn(benchId))
                // Simulate WorldScreen's 10 Hz idle movement loop ticking during sit handshake.
                session.setMovement(forward = 0, strafe = 0)

                eventually<Boolean>(what = "AgentRequestSit & AgentSit packets") {
                    if (Msg.AgentRequestSit in grid.packetsReceived && Msg.AgentSit in grid.packetsReceived) true else null
                }
                assertTrue(grid.sitRequestsReceived.any { it.first == benchId })
                eventually(what = "avatar parented to bench #1") {
                    session.scene.get(40L)?.takeIf { it.parentId == 1L }
                }
                eventually<Boolean>(what = "session marked seated after parenting") {
                    if (session.isSeated.value) true else null
                }
                assertTrue(session.isSeated.value)

                // 5. Stand up -> sends STAND_UP, unparents avatar, and restores standing movement.
                session.standUp()
                session.setMovement(forward = 1, strafe = 0)
                assertFalse("Stand must immediately clear seated state", session.isSeated.value)
                eventually<Boolean>(what = "stand up packet at simulator") {
                    if (grid.standUpCount.get() >= 1) true else null
                }
                eventually(what = "avatar unparented on stand") {
                    session.scene.get(40L)?.takeIf { it.parentId == 0L }
                }
                session.setMovement(forward = 1, strafe = 0)
                eventually<Boolean>(what = "standing forward movement control flag") {
                    if (grid.controlFlagsReceived.any { (it and AgentControl.AT_POS) != 0L }) true else null
                }

                // 6. Nearby Objects list fallback helper (defaultTouchHit) sends valid touch coordinates.
                val beforeCount = grid.touchesReceived.size
                val listHit = WorldPicker.defaultTouchHit(pillar, pillarPos, distance = 5f)
                session.touchObject(pillar.localId, listHit.faceIndex, listHit.worldPoint, listHit.uv, listHit.st)
                eventually<Boolean>(what = "list fallback touch packets") {
                    if (grid.touchesReceived.size >= beforeCount + 2) true else null
                }

                session.logout()
                assertFalse("sitOn must return false instead of throwing when disconnected", session.sitOn(benchId))
                assertFalse("standUp must return false instead of throwing when disconnected", session.standUp())
            } finally {
                scope.cancel()
            }
        }
    }
}
