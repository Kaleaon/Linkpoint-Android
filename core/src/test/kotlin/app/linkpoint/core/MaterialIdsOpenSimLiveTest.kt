package app.linkpoint.core

import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginFailure
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.PARAMS_RENDER_MATERIAL
import app.linkpoint.core.scene.renderMaterialPayload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNotNull
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID

/**
 * Live 0x80 check against the local OpenSim test grid (design §6, step 3b/4 —
 * owed since session 186): does OpenSim 0.9.3 send the PARAMS_RENDER_MATERIAL
 * ExtraParams block in ObjectUpdate?
 *
 * The region is empty by default, so passive watching cannot answer it — no
 * object means no block either way. This probe is active instead: it creates a
 * box prim with ObjectAdd, sets a render-material id on all six faces with
 * ObjectExtraParams (type 0x80, LLRenderMaterialParams payload), then watches
 * the scene for the simulator echoing the ids back in an ObjectUpdate. A
 * stored echo proves OpenSim persists and re-sends the block; no echo after
 * the wait means faces stay at override → sDefault against this grid.
 *
 * Skipped unless OPENSIM_LOGIN_URL is set. Defaults point at the local
 * opensim-instance grid: user "Linkpoint Tester", region "Linkpoint Test".
 * The probe prim is deleted again afterwards (best effort).
 */
class MaterialIdsOpenSimLiveTest {
    private val url: String? = System.getenv("OPENSIM_LOGIN_URL")
    private val user = System.getenv("OPENSIM_USER") ?: "Linkpoint Tester"
    private val password = System.getenv("OPENSIM_PASSWORD") ?: "LinkpointTest2026"
    private val regionName = System.getenv("OPENSIM_REGION") ?: "Linkpoint Test"

    /** Fixed test material id: recognisable in a scene dump, never a real asset. */
    private val testMaterial = UUID.fromString("12345678-1234-4123-8123-123456789abc")

    private suspend fun <T> eventually(
        timeoutMs: Long = 30_000,
        what: String,
        f: () -> T?,
    ): T {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            f()?.let { return it }
            delay(100)
        }
        throw AssertionError("timed out waiting for $what")
    }

    private suspend fun login(
        http: UrlConnectionHttp,
        pw: String = password,
    ): LoginResult =
        LoginClient.login(
            http,
            LoginRequest(
                Grid("opensim-local", "Local OpenSim", url!!),
                user,
                pw,
                start = "uri:$regionName&128&128&40",
                deviceId = "material-ids-probe",
            ),
        )

    /** OpenSim answers "already logged in" for about a minute after a session ended without a logout. */
    private suspend fun loginPatiently(http: UrlConnectionHttp): LoginResult {
        val end = System.currentTimeMillis() + 120_000
        while (true) {
            try {
                return login(http)
            } catch (e: LoginFailure) {
                if (!e.message.contains("already logged in") || System.currentTimeMillis() > end) throw e
                delay(3000)
            }
        }
    }

    @Test fun renderMaterialParamEchoesFromOpenSim() =
        runBlocking {
            assumeTrue("OPENSIM_LOGIN_URL not set", !url.isNullOrBlank())
            val http = UrlConnectionHttp()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val s = ViewerSession(http, scope)
            val result = loginPatiently(http)
            val agentId = UUID.fromString(result.agentId)
            val sessionId = UUID.fromString(result.sessionId)
            var createdLocalId: Long? = null
            try {
                s.connect(result)
                val pos = eventually(what = "region handshake + avatar position") { s.region.value?.position }
                println("LIVE 0x80 probe: connected to '${s.region.value?.name}' at ${pos.toList()}")
                val baseline =
                    s.scene
                        .snapshot()
                        .map { it.localId }
                        .toSet()
                println("LIVE 0x80 probe: baseline scene has ${baseline.size} objects")

                // Create a box 2 m in front of the avatar, 1 m up (bypass raycast: RayEnd is the spot).
                val tx = pos[0] + 2f
                val ty = pos[1]
                val tz = pos[2] + 1f
                val circuit = s.currentCircuit ?: error("no circuit after connect")
                circuit.send(
                    Messages.objectAdd(
                        agentId,
                        sessionId,
                        rayStartX = pos[0],
                        rayStartY = pos[1],
                        rayStartZ =
                            pos[2] + 5f,
                        rayEndX = tx,
                        rayEndY = ty,
                        rayEndZ = tz,
                    ),
                )
                val prim =
                    eventually(30_000, "the created prim in the scene") {
                        s.scene.snapshot().firstOrNull { !it.isAvatar && it.localId !in baseline }
                    }
                createdLocalId = prim.localId
                println(
                    "LIVE 0x80 probe: prim created localId=${prim.localId} fullId=${prim.fullId} at ${prim.position} pcode=${prim.pcode}",
                )

                // Set the same test material id on all six faces of the box.
                val payload = renderMaterialPayload(List(6) { testMaterial })
                circuit.send(
                    Messages.objectExtraParams(agentId, sessionId, prim.localId, PARAMS_RENDER_MATERIAL, true, payload),
                )
                println("LIVE 0x80 probe: ObjectExtraParams 0x80 sent for localId=${prim.localId}")

                val echoed =
                    try {
                        eventually(45_000, "the 0x80 echo in an ObjectUpdate") {
                            s.scene
                                .snapshot()
                                .firstOrNull { it.localId == prim.localId }
                                ?.takeIf { it.materialIds.size == 6 && it.materialIds.all { id -> id == testMaterial } }
                        }
                    } catch (_: AssertionError) {
                        null
                    }
                val latest = s.scene.snapshot().firstOrNull { it.localId == prim.localId }
                println(
                    "LIVE 0x80 probe: latest materialIds for localId=${prim.localId}: ${latest?.materialIds ?: "object gone"}",
                )
                assertNotNull(
                    "OpenSim did NOT echo the 0x80 PARAMS_RENDER_MATERIAL block for the probe prim " +
                        "(latest materialIds=${latest?.materialIds}); faces stay at override → sDefault against this grid",
                    echoed,
                )
                println("LIVE 0x80 probe: ECHOED — OpenSim 0.9.3 stores and re-sends per-face base material ids")
            } finally {
                createdLocalId?.let {
                    runCatching {
                        s.currentCircuit?.send(
                            Messages.objectDelete(agentId, sessionId, listOf(it)),
                        )
                    }
                }
                runCatching { s.logout() }
                scope.cancel()
            }
        }
}
