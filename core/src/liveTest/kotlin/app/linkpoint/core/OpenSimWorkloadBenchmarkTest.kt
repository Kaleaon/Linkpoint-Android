package app.linkpoint.core

import app.linkpoint.core.benchmark.CanonicalBomWearables
import app.linkpoint.core.benchmark.CanonicalWorkloadTier
import app.linkpoint.core.benchmark.CanonicalWorkloads
import app.linkpoint.core.benchmark.DensePbrMaterialSetup
import app.linkpoint.core.benchmark.OpenSimWorkloadReportSnapshot
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.LoginFailure
import app.linkpoint.core.login.LoginRequest
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AppearanceSyncState
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.scene.AvatarAppearanceResolver
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.MaterialFetcher
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.ResolvedAvatarTexture
import app.linkpoint.core.scene.Sculpt
import app.linkpoint.core.scene.SculptFetcher
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.lang.management.ManagementFactory
import java.util.UUID
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min

/**
 * End-to-end live benchmark runner for the four deterministic self-contained OAR reference workload profiles:
 *   - `sparse-baseline`
 *   - `dense-pbr`
 *   - `crowded-avatars`
 *   - `teleport-churn`
 *
 * Kept in a dedicated sibling test class alongside [OpenSimLiveTest] so protocol latency changes in
 * [OpenSimLiveTest] do not conflict with workload benchmarking.
 *
 * Skipped unless `OPENSIM_LOGIN_URL` and `OPENSIM_WORKLOAD_PROFILE` are set (invoked by
 * `tools/opensim/live.py --profile <name>`).
 */
class OpenSimWorkloadBenchmarkTest {
    @Serializable
    data class WorkloadBenchmarkReport(
        val manifestVersion: Int = CanonicalWorkloads.manifest.schemaVersion,
        val manifestSha256: String = CanonicalWorkloads.manifestSha256(),
        val tierId: String = "",
        val executionMode: String = CanonicalWorkloads.EXECUTION_MODE_HEADLESS_JVM_PROTOCOL,
        val profile: String,
        val seed: Long,
        val regions: List<String>,
        val accountsProvisioned: Int,
        val accountsConnected: Int,
        val loginDurationMs: Double,
        val streamSettleDurationMs: Double,
        val sceneObjectsTotal: Int,
        val avatarObjectsCount: Int,
        val nonAvatarObjectsCount: Int,
        val rootObjectsCount: Int,
        val childObjectsCount: Int,
        val animeshObjectsCount: Int,
        val pbrMaterialObjectsCount: Int,
        val particleEmitterObjectsCount: Int = 0,
        val primGeometryBuildMs: Double,
        val primTriangles: Long,
        val primGeometryFailures: Int,
        val texturesRequested: Int,
        val texturesDecoded: Int,
        val texturesFailed: Int,
        val texture404Count: Int,
        val textureDecodeTotalMs: Double,
        val meshesRequested: Int,
        val meshesDecoded: Int,
        val meshesFailed: Int,
        val mesh404Count: Int,
        val meshDecodeTotalMs: Double? = null,
        val meshTriangles: Long,
        val riggedMeshesDecoded: Int,
        val multiLodVerifiedCount: Int,
        val sculptsRequested: Int,
        val sculptsDecoded: Int,
        val sculptsFailed: Int,
        val sculpt404Count: Int,
        val sculptDecodeTotalMs: Double? = null,
        val materialsRequested: Int,
        val materialsDecoded: Int,
        val materialsFailed: Int,
        val material404Count: Int,
        val materialDecodeTotalMs: Double? = null,
        val pbrMaterialBindingsPreloaded: Boolean? = null,
        val pbrMaterialSetupDurationMs: Double? = null,
        val pbrMaterialsProvisionedCount: Int = 0,
        val teleportCyclesCompleted: Int,
        val teleportCount: Int,
        val teleportTotalDurationMs: Double,
        val teleportAvgDurationMs: Double? = null,
        val teleportTextureFetches: Int,
        val teleportDistinctTexturesSeen: Int,
        val teleportCacheEvictions: Int,
        val borderCrossingCyclesCompleted: Int = 0,
        val borderCrossingCount: Int = 0,
        val borderCrossingTotalDurationMs: Double = 0.0,
        val borderCrossingAvgDurationMs: Double? = null,
        val borderCrossingTextureFetches: Int = 0,
        val borderCrossingDistinctTexturesSeen: Int = 0,
        val borderCrossingCacheEvictions: Int = 0,
        val bomWearablesBakedCount: Int = 0,
        val bomBakeDurationMs: Double? = null,
        val totalAsset404Count: Int,
        val heapUsedBeforeMb: Double,
        val heapUsedAfterMb: Double,
        val heapDeltaMb: Double,
    )

    private data class AccountCredential(
        val name: String,
        val password: String,
    )

    private class ConnectedAccount(
        val credential: AccountCredential,
        val http: Http,
        val timingHttp: CapabilityTimingHttp?,
        val scope: CoroutineScope,
        val session: ViewerSession,
    )

    private val prettyJson = Json {
        prettyPrint = true
        encodeDefaults = true
        explicitNulls = false
    }

    private val compactJson = Json {
        prettyPrint = false
        encodeDefaults = true
        explicitNulls = false
    }

    private fun parseAccounts(): List<AccountCredential> {
        val raw = System.getenv("OPENSIM_ACCOUNTS")?.trim().orEmpty()
        if (raw.isNotEmpty()) {
            val parsed =
                raw
                    .split(';')
                    .mapNotNull { entry ->
                        val idx = entry.indexOf(':')
                        if (idx <= 0) return@mapNotNull null
                        val name = entry.substring(0, idx).trim()
                        val pass = entry.substring(idx + 1).trim()
                        if (name.isNotEmpty() && pass.isNotEmpty()) AccountCredential(name, pass) else null
                    }
            if (parsed.isNotEmpty()) return parsed
        }
        val user = System.getenv("OPENSIM_USER") ?: "Linky Tester"
        val pass = System.getenv("OPENSIM_PASSWORD") ?: "testpass1"
        return listOf(AccountCredential(user, pass))
    }

    private fun parseRegions(): List<String> {
        val raw = System.getenv("OPENSIM_REGIONS")?.trim().orEmpty()
        if (raw.isNotEmpty()) {
            val parsed = raw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
            if (parsed.isNotEmpty()) return parsed
        }
        val region = System.getenv("OPENSIM_REGION")?.trim().takeIf { !it.isNullOrEmpty() } ?: "Test Isle"
        return listOf(region)
    }

    private suspend fun <T> eventually(
        timeoutMs: Long = 30_000,
        what: String,
        f: () -> T?,
    ): T {
        val deadlineNs = System.nanoTime() + timeoutMs * 1_000_000L
        while (System.nanoTime() < deadlineNs) {
            f()?.let { return it }
            delay(50)
        }
        throw AssertionError("timed out waiting for $what")
    }

    private suspend fun loginPatiently(
        http: UrlConnectionHttp,
        url: String,
        account: AccountCredential,
        startRegion: String,
    ): LoginResult {
        val deadlineNs = System.nanoTime() + 120_000L * 1_000_000L
        while (true) {
            try {
                return LoginClient.login(
                    http,
                    LoginRequest(
                        grid = Grid("opensim-local", "Local OpenSim", url),
                        username = account.name,
                        password = account.password,
                        start = "uri:$startRegion&128&128&35",
                        deviceId = "workload-bench-${account.name.replace(' ', '_')}",
                    ),
                )
            } catch (e: LoginFailure) {
                if (!e.message.contains("already logged in") || System.nanoTime() > deadlineNs) throw e
                delay(3_000)
            }
        }
    }

    private suspend fun settleScene(
        session: ViewerSession,
        minStableSeconds: Int = 4,
        maxWaitMs: Long = 60_000,
        pollIntervalMs: Long = 100L,
        minAvatarCount: Int = 0,
        sceneEntryNs: Long = System.nanoTime(),
    ): Long {
        val t0Ns = System.nanoTime()
        var lastChangeAtNs = t0Ns
        var lastSize = session.scene.size
        var lastAvatarCount = if (minAvatarCount > 0) session.scene.snapshot().count { it.isAvatar } else 0
        val maxWaitNs = maxWaitMs * 1_000_000L
        val minStableNs = minStableSeconds * 1_000_000_000L
        while (System.nanoTime() - t0Ns < maxWaitNs) {
            val nowNs = System.nanoTime()
            val currentSize = session.scene.size
            val currentAvatarCount = if (minAvatarCount > 0) session.scene.snapshot().count { it.isAvatar } else 0
            if (currentSize != lastSize || currentAvatarCount != lastAvatarCount) {
                lastSize = currentSize
                lastAvatarCount = currentAvatarCount
                lastChangeAtNs = nowNs
            } else if (currentSize > 0 && currentAvatarCount >= minAvatarCount && nowNs - lastChangeAtNs >= minStableNs) {
                break
            }
            delay(pollIntervalMs)
        }
        if (minAvatarCount > 0) {
            val finalAvatarCount = session.scene.snapshot().count { it.isAvatar }
            assertTrue(
                "timed out waiting for all $minAvatarCount avatars visible in scene (got $finalAvatarCount)",
                finalAvatarCount >= minAvatarCount,
            )
        }
        return (lastChangeAtNs - sceneEntryNs).coerceAtLeast(0L)
    }

    private fun extractDistinctTextures(objs: List<SimObject>): List<UUID> {
        val ids = LinkedHashSet<UUID>()
        for (o in objs) {
            o.textures?.let { te ->
                ids += te.default.textureId
                for (i in 0 until 8) ids += te.face(i).textureId
            }
        }
        return ids.filter { it != FaceAppearance.BLANK_ID && it != FaceAppearance.NULL_ID }
    }

    private fun is404(t: Throwable?): Boolean {
        val msg = t?.message ?: return false
        return msg.contains("404")
    }

    private data class WorkloadMetrics(
        val accountsConnected: Int,
        val loginDurationMs: Double,
        val streamSettleDurationMs: Double,
        val sceneObjectsTotal: Int,
        val avatarObjectsCount: Int,
        val nonAvatarObjectsCount: Int,
        val rootObjectsCount: Int,
        val childObjectsCount: Int,
        val animeshObjectsCount: Int,
        val pbrMaterialObjectsCount: Int,
        val particleEmitterObjectsCount: Int,
        val primGeometryBuildMs: Double,
        val primTriangles: Long,
        val geoFailures: List<String>,
        val texturesRequested: Int,
        val texturesDecoded: Int,
        val texturesFailed: Int,
        val texture404Count: Int,
        val textureDecodeTotalMs: Double,
        val meshesRequested: Int,
        val meshesDecoded: Int,
        val meshesFailed: Int,
        val mesh404Count: Int,
        val meshDecodeTotalMs: Double?,
        val meshTriangles: Long,
        val riggedMeshesDecoded: Int,
        val multiLodVerifiedCount: Int,
        val sculptsRequested: Int,
        val sculptsDecoded: Int,
        val sculptsFailed: Int,
        val sculpt404Count: Int,
        val sculptDecodeTotalMs: Double?,
        val materialsRequested: Int,
        val materialsDecoded: Int,
        val materialsFailed: Int,
        val material404Count: Int,
        val materialDecodeTotalMs: Double?,
        val pbrMaterialBindingsPreloaded: Boolean?,
        val pbrMaterialSetupDurationMs: Double?,
        val pbrMaterialsProvisionedCount: Int,
        val teleportCyclesCompleted: Int,
        val teleportCount: Int,
        val teleportTotalDurationMs: Double,
        val teleportAvgDurationMs: Double?,
        val teleportTextureFetches: Int,
        val teleportDistinctTexturesSeen: Int,
        val teleportCacheEvictions: Int,
        val borderCrossingCyclesCompleted: Int,
        val borderCrossingCount: Int,
        val borderCrossingTotalDurationMs: Double,
        val borderCrossingAvgDurationMs: Double?,
        val borderCrossingTextureFetches: Int,
        val borderCrossingDistinctTexturesSeen: Int,
        val borderCrossingCacheEvictions: Int,
        val bomWearablesBakedCount: Int,
        val bomBakeDurationMs: Double?,
        val totalAsset404Count: Int,
    )

    private suspend fun warmUpSharedAllocations(
        profile: String,
        seed: Long,
        regions: List<String>,
        accounts: List<AccountCredential>,
    ) {
        // Initialize one-time coroutine dispatcher threads, JSON serializers, and LLSD/HTTP
        // classes in a separate stack frame before heapBefore is sampled so cold JVM
        // initialization overhead is not attributed to retained workload heapDeltaMb.
        withContext(Dispatchers.Default) {
            yield()
        }
        val probeEncoded = LlsdBinary.encode(mapOf("profile" to profile, "seed" to seed.toString()))
        check(probeEncoded.isNotEmpty())
        val probeHttp = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        check(probeHttp.toString().isNotEmpty())
        val probeReport =
            WorkloadBenchmarkReport(
                manifestVersion = CanonicalWorkloads.manifest.schemaVersion,
                manifestSha256 = CanonicalWorkloads.manifestSha256(),
                tierId = profile,
                executionMode = CanonicalWorkloads.EXECUTION_MODE_HEADLESS_JVM_PROTOCOL,
                profile = profile,
                seed = seed,
                regions = regions,
                accountsProvisioned = accounts.size,
                accountsConnected = 0,
                loginDurationMs = 0.0,
                streamSettleDurationMs = 0.0,
                sceneObjectsTotal = 0,
                avatarObjectsCount = 0,
                nonAvatarObjectsCount = 0,
                rootObjectsCount = 0,
                childObjectsCount = 0,
                animeshObjectsCount = 0,
                pbrMaterialObjectsCount = 0,
                particleEmitterObjectsCount = 0,
                primGeometryBuildMs = 0.0,
                primTriangles = 0L,
                primGeometryFailures = 0,
                texturesRequested = 0,
                texturesDecoded = 0,
                texturesFailed = 0,
                texture404Count = 0,
                textureDecodeTotalMs = 0.0,
                meshesRequested = 0,
                meshesDecoded = 0,
                meshesFailed = 0,
                mesh404Count = 0,
                meshTriangles = 0L,
                riggedMeshesDecoded = 0,
                multiLodVerifiedCount = 0,
                sculptsRequested = 0,
                sculptsDecoded = 0,
                sculptsFailed = 0,
                sculpt404Count = 0,
                materialsRequested = 0,
                materialsDecoded = 0,
                materialsFailed = 0,
                material404Count = 0,
                teleportCyclesCompleted = 0,
                teleportCount = 0,
                teleportTotalDurationMs = 0.0,
                teleportTextureFetches = 0,
                teleportDistinctTexturesSeen = 0,
                teleportCacheEvictions = 0,
                totalAsset404Count = 0,
                heapUsedBeforeMb = 0.0,
                heapUsedAfterMb = 0.0,
                heapDeltaMb = 0.0,
            )
        check(prettyJson.encodeToString(probeReport).isNotEmpty())
        check(compactJson.encodeToString(probeReport).isNotEmpty())
    }

    private suspend fun settledHeapUsedMb(): Double {
        val memoryBean = ManagementFactory.getMemoryMXBean()
        var previous = Double.NaN
        var latest = 0.0
        var minAfterWarmCycles = Double.POSITIVE_INFINITY
        var stableReadings = 0
        for (cycle in 1..MAX_GC_SETTLE_CYCLES) {
            System.gc()
            delay(GC_SETTLE_DELAY_MS)
            latest = memoryBean.heapMemoryUsage.used.toDouble() / (1024.0 * 1024.0)
            if (cycle >= MIN_GC_SETTLE_CYCLES) {
                minAfterWarmCycles = min(minAfterWarmCycles, latest)
            }
            if (!previous.isNaN() && abs(latest - previous) <= GC_SETTLE_TOLERANCE_MB) {
                stableReadings++
                if (cycle >= MIN_GC_SETTLE_CYCLES && stableReadings >= REQUIRED_STABLE_READINGS) {
                    return latest
                }
            } else {
                stableReadings = 0
            }
            previous = latest
        }
        return if (minAfterWarmCycles.isFinite()) minAfterWarmCycles else latest
    }

    private fun round2(v: Double): Double = kotlin.math.round(v * 100.0) / 100.0

    private suspend fun teardownSessions(
        connected: MutableList<ConnectedAccount>,
        recorder: LiveLatencyRecorder,
    ) {
        if (connected.isEmpty()) return
        connected.firstOrNull()?.let { recorder.recordCircuit(it.session.currentCircuit) }
        var cancellation: CancellationException? = null
        for (account in connected.asReversed()) {
            try {
                account.session.logout()
            } catch (e: CancellationException) {
                if (cancellation == null) cancellation = e
            } catch (_: Throwable) {
                // Best-effort logout during teardown.
            }
            val scopeJob = account.scope.coroutineContext[Job]
            if (scopeJob != null) {
                val joined = withTimeoutOrNull(2_000L) {
                    scopeJob.cancelAndJoin()
                    true
                }
                if (joined == null) {
                    account.scope.cancel()
                }
            } else {
                account.scope.cancel()
            }
        }
        connected.clear()
        cancellation?.let { throw it }
    }

    private suspend fun executeWorkloadSession(
        url: String,
        canonicalTier: CanonicalWorkloadTier,
        seed: Long,
        regions: List<String>,
        accountsToConnect: List<AccountCredential>,
        startRegion: String,
        recorder: LiveLatencyRecorder,
    ): WorkloadMetrics {
        val connected = ArrayList<ConnectedAccount>()
        val geoFailures = ArrayList<String>()

        try {
            val loginStartNs = System.nanoTime()
            var primarySceneEntryNs: Long? = null
            for ((index, account) in accountsToConnect.withIndex()) {
                val rawHttp = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
                val timingHttp = if (index == 0) CapabilityTimingHttp(rawHttp) else null
                val sessionHttp: Http = timingHttp ?: rawHttp
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val session = ViewerSession(sessionHttp, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
                val loginResult = loginPatiently(rawHttp, url, account, startRegion)
                timingHttp?.seedUrl?.set(loginResult.seedCapability)
                session.connect(loginResult)
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                val _ = eventually(what = "region handshake for ${account.name}") {
                    session.region.value?.takeIf { !it.name.isNullOrEmpty() }
                }
                if (primarySceneEntryNs == null) {
                    primarySceneEntryNs = System.nanoTime()
                }
                connected += ConnectedAccount(account, sessionHttp, timingHttp, scope, session)
            }
            val loginDurationNs = System.nanoTime() - loginStartNs
            val loginDurationMs = LiveLatencyRecorder.nanosToElapsedMs(loginDurationNs)
            val loginBudgetMs =
                if (canonicalTier.usesMultiAvatarSession) {
                    recorder.budgets.loginMs * accountsToConnect.size
                } else {
                    recorder.budgets.loginMs
                }
            recorder.recordOperationNanos("login", loginDurationNs, loginBudgetMs)

            val primary = connected.first()
            val s = primary.session
            val caps = recorder.measure("capabilities", recorder.budgets.capabilitiesMs) {
                eventually(what = "capabilities") { s.capabilities.value.takeIf { "GetTexture" in it } }
            }
            primary.timingHttp?.updateCapabilities(caps)

            val streamSettleNs =
                if (canonicalTier.usesMultiAvatarSession) {
                    settleScene(
                        session = s,
                        minAvatarCount = connected.size,
                        sceneEntryNs = primarySceneEntryNs ?: System.nanoTime(),
                    )
                } else {
                    settleScene(s)
                }
            val streamSettleMs = LiveLatencyRecorder.nanosToElapsedMs(streamSettleNs)
            recorder.recordOperationNanos(
                "object_streaming",
                streamSettleNs,
                recorder.budgets.objectStreamingMs,
            )
            val allObjects = s.scene.snapshot()
            val avatars = allObjects.filter { it.isAvatar }
            val nonAvatars = allObjects.filter { !it.isAvatar }
            val animeshObjects = nonAvatars.filter { it.isAnimesh }
            val pbrObjects = nonAvatars.filter { it.materialIds.isNotEmpty() }
            val particleEmitterObjects = nonAvatars.filter { it.particles != null }

            // Build prim geometry for all plain prims
            var primTriangles = 0L
            val geoStartNs = System.nanoTime()
            for (o in nonAvatars) {
                if (o.sculpt != null) continue
                try {
                    primTriangles += PrimVolume.build(o.params).faces.sumOf { it.indices.size / 3 }
                } catch (e: Exception) {
                    geoFailures += "${o.localId}: $e"
                }
            }
            val primGeometryBuildNs = System.nanoTime() - geoStartNs
            val primGeometryBuildMs = LiveLatencyRecorder.nanosToElapsedMs(primGeometryBuildNs)
            recorder.recordOperationNanos(
                "prim_geometry",
                primGeometryBuildNs,
                recorder.budgets.primGeometryMs,
            )

            // Fetch and decode all textures, meshes, sculpts, and echoed PBR materials
            val texIds = extractDistinctTextures(nonAvatars)
            val meshIds = nonAvatars.mapNotNull { it.sculpt?.takeIf { sc -> sc.kind == SculptKind.MESH }?.assetId }.distinct()
            val sculptObjs = nonAvatars.filter { it.sculpt != null && it.sculpt.kind == SculptKind.SCULPT }
            val sculptIds = sculptObjs.map { it.sculpt!!.assetId }.distinct()
            val existingMaterialIds = nonAvatars.flatMap { it.materialIds }.distinct()
            var pbrMaterialBindingsPreloaded: Boolean? = null
            var pbrMaterialSetupDurationMs: Double? = null
            var pbrMaterialsProvisionedCount = 0
            val materialIds =
                if (canonicalTier.usesPbrMaterials) {
                    val failFastMissingPbr =
                        System.getenv("OPENSIM_DENSE_PBR_REQUIRE_PRELOADED_BINDINGS")
                            ?.trim()
                            ?.lowercase() in setOf("1", "true", "yes")
                    val setupResult =
                        DensePbrMaterialSetup.prepare(
                            expectedMaterialCount = canonicalTier.pbrMaterialCount,
                            existingMaterialIds = existingMaterialIds,
                            sampleTextureIds = texIds,
                            targetObjectIds = nonAvatars.mapNotNull { it.fullId },
                            failFastOnMissingBindings = failFastMissingPbr,
                            awaitUploadCapabilities = {
                                val _ =
                                    eventually(timeoutMs = 30_000, what = "ViewerAsset and NewFileAgentInventory capabilities") {
                                        s.capabilities.value.takeIf { "ViewerAsset" in it && "NewFileAgentInventory" in it }
                                    }
                            },
                            uploadMaterial = { name, gltfMaterialBytes ->
                                s.uploadMaterialAsset(
                                    name = name,
                                    gltfMaterialBytes = gltfMaterialBytes,
                                ).assetId
                            },
                            commitFaceMaterial = { targetObjectId, faces, mat ->
                                val _ = s.commitFacesMaterialEdit(targetObjectId, faces, mat)
                            },
                        )
                    pbrMaterialBindingsPreloaded = setupResult.bindingsPreloaded
                    pbrMaterialSetupDurationMs = setupResult.setupDurationMs
                    pbrMaterialsProvisionedCount = setupResult.provisionedCount
                    if (!setupResult.bindingsPreloaded) {
                        recorder.recordOperationNanos(
                            name = DensePbrMaterialSetup.SETUP_OPERATION_NAME,
                            elapsedNanos = setupResult.setupDurationNs,
                            budgetMs = null,
                            note =
                            "Pre-measurement setup: loaded OAR lacked ${setupResult.provisionedCount}/" +
                                "${canonicalTier.pbrMaterialCount} PBR material bindings; excluded from viewer_asset/asset_fetch timers.",
                        )
                    }
                    setupResult.materialIds
                } else {
                    existingMaterialIds
                }

            val textures = TextureFetcher(primary.http, primary.scope, { s.capabilities.value["GetTexture"] })
            val meshes = MeshFetcher(primary.http, primary.scope, { s.capabilities.value["GetMesh2"] ?: s.capabilities.value["GetMesh"] })
            val sculpts = SculptFetcher(primary.http, primary.scope, { s.capabilities.value["GetTexture"] })
            val materials = MaterialFetcher(primary.http, primary.scope, { s.capabilities.value["ViewerAsset"] })

            val texStartNs = System.nanoTime()
            texIds.forEach { val _ = textures.request(it) }
            eventually(timeoutMs = 120_000, what = "all ${texIds.size} textures decoded") {
                Unit.takeIf { texIds.all { textures.peek(it) != null || textures.failure(it) != null } }
            }
            val texDecodeNs = System.nanoTime() - texStartNs
            val texDecodeMs = LiveLatencyRecorder.nanosToElapsedMs(texDecodeNs)

            var meshDecodeNs = 0L
            var meshDecodeMs = 0.0
            if (meshIds.isNotEmpty()) {
                val meshStartNs = System.nanoTime()
                meshIds.forEach { val _ = meshes.request(it) }
                eventually(timeoutMs = 120_000, what = "all ${meshIds.size} meshes decoded") {
                    Unit.takeIf { meshIds.all { meshes.peek(it) != null || meshes.failure(it) != null } }
                }
                meshDecodeNs = System.nanoTime() - meshStartNs
                meshDecodeMs = LiveLatencyRecorder.nanosToElapsedMs(meshDecodeNs)
                recorder.recordCapabilityLatencyNanos(
                    capability = "GetMesh2",
                    elapsedNanos = meshDecodeNs,
                    samplesMs = primary.timingHttp?.getMesh2SamplesMs?.toList().orEmpty(),
                )
            }

            val sculptStartNs = System.nanoTime()
            sculptIds.forEach { val _ = sculpts.request(it) }
            eventually(timeoutMs = 120_000, what = "all ${sculptIds.size} sculpts decoded") {
                Unit.takeIf { sculptIds.all { sculpts.peek(it) != null || sculpts.failure(it) != null } }
            }
            for (o in sculptObjs) {
                val sc = o.sculpt ?: continue
                val img = sculpts.peek(sc.assetId)
                if (img != null) {
                    val built = Sculpt.build(img, sc.type)
                    assertTrue("Sculpt ${sc.assetId} must produce vertices", built.vertexCount > 0)
                }
            }
            val sculptDecodeNs = System.nanoTime() - sculptStartNs
            val sculptDecodeMs = LiveLatencyRecorder.nanosToElapsedMs(sculptDecodeNs)
            recorder.recordOperationNanos("sculpt_fetch", sculptDecodeNs, recorder.budgets.sculptFetchMs)

            var matDecodeNs = 0L
            var matDecodeMs = 0.0
            if (materialIds.isNotEmpty()) {
                val matStartNs = System.nanoTime()
                materialIds.forEach { val _ = materials.request(it) }
                withTimeout(60_000) {
                    val _ = materials.completionRevision.first {
                        materialIds.all { materials.peek(it) != null || materials.failure(it) != null }
                    }
                }
                matDecodeNs = System.nanoTime() - matStartNs
                matDecodeMs = LiveLatencyRecorder.nanosToElapsedMs(matDecodeNs)
                recorder.recordOperationNanos("viewer_asset", matDecodeNs, recorder.budgets.viewerAssetMs)
            }
            val getMesh2BudgetMs = if (meshIds.isNotEmpty()) recorder.budgets.getMesh2Ms else 0L
            val viewerAssetBudgetMs = if (materialIds.isNotEmpty()) recorder.budgets.viewerAssetMs else 0L
            recorder.recordOperationNanos(
                "asset_fetch",
                texDecodeNs + meshDecodeNs + sculptDecodeNs + matDecodeNs,
                maxOf(
                    recorder.budgets.assetFetchMs,
                    recorder.budgets.getTextureMs + getMesh2BudgetMs + recorder.budgets.sculptFetchMs + viewerAssetBudgetMs,
                ),
            )

            val texDecoded = texIds.count { textures.peek(it) != null }
            val texFailed = texIds.count { textures.failure(it) != null }
            val tex404 = texIds.count { is404(textures.failure(it)) }

            val meshDecoded = meshIds.count { meshes.peek(it) != null }
            val meshFailed = meshIds.count { meshes.failure(it) != null }
            val mesh404 = meshIds.count { is404(meshes.failure(it)) }
            val meshTriangles =
                meshIds.sumOf { id ->
                    meshes.peek(id)?.faces?.sumOf { f -> (f.indices.size / 3).toLong() } ?: 0L
                }
            val riggedMeshesDecoded =
                meshIds.count { id ->
                    val decoded = meshes.peek(id)
                    decoded != null && decoded.hasSkin && decoded.skin != null
                }
            var multiLodVerifiedCount = 0
            if (canonicalTier.usesMultiLodMeshes) {
                for (id in meshIds) {
                    val hi = meshes.peek(id, preferredLod = "high_lod")
                    val lo = meshes.peek(id, preferredLod = "low_lod")
                    if (hi != null && lo != null && hi.lod == "high_lod" && lo.lod == "low_lod") {
                        multiLodVerifiedCount++
                    }
                }
            }

            val sculptDecoded = sculptIds.count { sculpts.peek(it) != null }
            val sculptFailed = sculptIds.count { sculpts.failure(it) != null }
            val sculpt404 = sculptIds.count { is404(sculpts.failure(it)) }

            val matDecoded = materialIds.count { materials.peek(it) != null }
            val matFailed = materialIds.count { materials.failure(it) != null }
            val mat404 = materialIds.count { is404(materials.failure(it)) }

            recorder.recordTypedAssetCompletion("get_texture", requested = texIds.size, decoded = texDecoded, failed = texFailed)
            recorder.recordTypedAssetCompletion("get_mesh2", requested = meshIds.size, decoded = meshDecoded, failed = meshFailed)
            recorder.recordTypedAssetCompletion("sculpt_fetch", requested = sculptIds.size, decoded = sculptDecoded, failed = sculptFailed)
            if (materialIds.isNotEmpty()) {
                recorder.recordTypedAssetCompletion("viewer_asset", requested = materialIds.size, decoded = matDecoded, failed = matFailed)
            }
            recorder.recordAssetCompletion(
                requested = texIds.size + meshIds.size + sculptIds.size + materialIds.size,
                decoded = texDecoded + meshDecoded + sculptDecoded + matDecoded,
                failed = texFailed + meshFailed + sculptFailed + matFailed,
            )

            // BoM wearable & AppearanceBakeCoordinator exercise for tiers requiring wearable baking
            var bomWearablesBakedCount = 0
            var bomBakeDurationMs = 0.0
            if (canonicalTier.usesWearableBakedVisualParams) {
                val expectedBomWearableCount = canonicalTier.bomWearableCount
                assertTrue(
                    "Expected positive canonical bomWearableCount for '${canonicalTier.id}'",
                    expectedBomWearableCount > 0,
                )
                val decodedTexIds =
                    texIds.filter {
                        textures.peek(it) != null && it != FaceAppearance.BLANK_ID && it != Messages.NULL_UUID
                    }
                assertTrue(
                    "Expected at least one decoded non-blank scene texture for '${canonicalTier.id}' BoM baking",
                    decodedTexIds.isNotEmpty(),
                )
                val bomSentinels = listOf(AvatarTextureSlots.BOM_HEAD, AvatarTextureSlots.BOM_UPPER, AvatarTextureSlots.BOM_LOWER)
                val seededWearableCounts = LinkedHashMap<UUID, Int>()

                // Upload and equip all canonical BoM wearables (SKIN, SHIRT, PANTS, TATTOO) into each connected account
                // before timing rebakeAvatarTextures() so performLegacyBake() composites and uploads real layers.
                for ((idx, account) in connected.withIndex()) {
                    val selfId =
                        requireNotNull(account.session.selfId) {
                            "Expected non-null selfId for connected account ${account.credential.name}"
                        }
                    val _ =
                        eventually(timeoutMs = 30_000, what = "GetTexture capability for ${account.credential.name}") {
                            account.session.capabilities.value.takeIf { "GetTexture" in it }
                        }
                    val _ =
                        withTimeout(30_000) {
                            account.session.appearanceSyncState.first { !it.isActive }
                        }
                    account.session.clearAppearanceSyncStatus()

                    // Scene texture decode success does not grant inventory asset permissions.
                    // OpenSim r04ca1d9 validates newly referenced wearable textures against this
                    // agent's inventory (copy, modify and transfer); uploading a wearable which
                    // references an unowned OAR texture can succeed at the asset-transfer stage
                    // but be rejected at inventory binding. Give each synthetic account its own
                    // distinct deterministic texture assets before measuring the actual rebake.
                    eventually(timeoutMs = 30_000, what = "texture upload and inventory item fetch capabilities") {
                        account.session.capabilities.value.takeIf {
                            "NewFileAgentInventory" in it && "FetchInventory2" in it
                        }
                    }
                    suspend fun seedOwnedTexture(slot: Int): UUID {
                        val name = "Live BoM Texture $idx-$slot"
                        // Match the dimensions of the previous source selection (the
                        // generated crowded OAR uses 256x256 and 512x512); do not make the
                        // timed bake artificially cheaper with small placeholder textures.
                        val source = requireNotNull(textures.peek(decodedTexIds[(idx + slot) % decodedTexIds.size]))
                        val width = source.width
                        val height = source.height
                        val components = 3
                        val pixels = ByteArray(width * height * components) { offset ->
                            val pixel = offset / components
                            val x = pixel % width
                            val y = pixel / width
                            val tile = 4 * (slot + 1)
                            val checker = if (((x / tile) + (y / tile)) % 2 == 0) 48 else 160
                            val wave = (x + y) * 47 / (width + height)
                            (checker + wave + idx * 5 + slot * 3 + (offset % components) * 7).toByte()
                        }
                        val encoded = J2kEncoder.encode(width, height, components, pixels)
                        assertEquals("Seed texture width", width, encoded.width)
                        assertEquals("Seed texture height", height, encoded.height)
                        val quote = account.session.requestTextureUploadQuote(name = name)
                        assertEquals("Synthetic workload must not pay an upload fee", 0, quote.uploadPrice)
                        val uploaded = account.session.confirmAssetUpload(quote, encoded.bytes)
                        val fetched = account.session.fetchInventoryItems(
                            listOf(uploaded.inventoryItemId),
                            forceRefresh = true,
                        ).singleOrNull { it.id == uploaded.inventoryItemId }
                        val owned = requireNotNull(fetched) { "Uploaded synthetic texture missing from authoritative inventory" }
                        assertEquals("Texture inventory owner", selfId, owned.ownerId)
                        assertEquals("Texture asset binding", uploaded.assetId, owned.assetId)
                        assertEquals("Texture asset type", 0, owned.assetType)
                        assertTrue(
                            "Synthetic texture must have full owner permissions for wearable asset validation",
                            owned.canOwnerCopy && owned.canOwnerModify && owned.canOwnerTransfer,
                        )
                        return uploaded.assetId
                    }

                    val seededTextures = List(expectedBomWearableCount) { slot -> seedOwnedTexture(slot) }
                    assertEquals(
                        "Each seeded wearable must exercise a distinct texture",
                        expectedBomWearableCount,
                        seededTextures.toSet().size,
                    )

                    val seededWearables = CanonicalBomWearables.buildForTier(
                        tier = canonicalTier,
                        ownerId = selfId,
                        textures = seededTextures,
                        namePrefix = "Live BoM",
                        nameSuffix = idx.toString(),
                    )
                    assertEquals(
                        "Seeded BoM wearable count must match canonical tier '${canonicalTier.id}'",
                        expectedBomWearableCount,
                        seededWearables.size,
                    )
                    seededWearableCounts[selfId] = seededWearables.size

                    // Exercise LLWearable serialize/parse round-trip and visual parameter application.
                    val baseParams =
                        account.session.scene.avatarAppearance(selfId)?.visualParams
                            ?: s.scene.avatarAppearance(selfId)?.visualParams
                            ?: ByteArray(0)
                    var appliedParams = baseParams
                    for ((wearableType, wearable) in seededWearables) {
                        val roundTripped = LLWearable.parse(wearable.serializeBytes())
                        assertEquals("Wearable type must survive round-trip", wearableType, roundTripped.wearableType)
                        assertEquals("Wearable texture slots must survive round-trip", wearable.textures, roundTripped.textures)
                        appliedParams = roundTripped.applyToVisualParams(appliedParams)
                    }
                    assertTrue("Applied visualParams must be non-empty", appliedParams.isNotEmpty())

                    for ((wearableType, wearable) in seededWearables) {
                        // Retain immutable cache snapshots for failure diagnostics only. This setup
                        // precedes the timed rebake; do not fetch inventory or retry on failure.
                        val beforeInventory = account.session.inventory.value
                        try {
                            val _ =
                                account.session.saveWearableAsCopy(
                                    wearableType = wearableType,
                                    wearable = wearable,
                                    newName = wearable.name,
                                )
                        } catch (e: java.io.IOException) {
                            val diagnostic = WearableCreationDiagnostic.describe(
                                before = beforeInventory,
                                after = account.session.inventory.value,
                                ownerId = selfId,
                                wearableType = wearableType,
                                expectedName = wearable.name,
                                capsSettled = account.session.capabilitiesSettled.value,
                                fetchCapPresent = "FetchInventoryDescendents2" in account.session.capabilities.value,
                            )
                            throw java.io.IOException("Wearable setup failed: $diagnostic", e)
                        }
                    }
                    val _ =
                        withTimeout(30_000) {
                            account.session.appearanceSyncState.first { !it.isActive }
                        }
                    account.session.clearAppearanceSyncStatus()

                    val worn = account.session.wornWearables.value
                    for ((wearableType, _) in seededWearables) {
                        assertTrue(
                            "Expected ${account.credential.name} to wear $wearableType before timed BoM rebake",
                            worn[wearableType].orEmpty().isNotEmpty(),
                        )
                    }
                }

                val bomStartNs = System.nanoTime()
                val bomPerAvatarDurationsMs = ArrayList<Long>(connected.size)
                for (account in connected) {
                    val avatarBomStartNs = System.nanoTime()
                    val selfId =
                        requireNotNull(account.session.selfId) {
                            "Expected non-null selfId for connected account ${account.credential.name}"
                        }

                    // Trigger AppearanceBakeCoordinator rebake sync and assert terminal success.
                    account.session.rebakeAvatarTextures()
                    val bakeResult =
                        withTimeout(30_000) {
                            account.session.appearanceSyncState.first {
                                it is AppearanceSyncState.Succeeded || it is AppearanceSyncState.Failed
                            }
                        }
                    when (bakeResult) {
                        is AppearanceSyncState.Succeeded -> Unit

                        is AppearanceSyncState.Failed ->
                            fail(
                                "BoM rebake failed for ${account.credential.name}: ${bakeResult.failureReason}",
                            )

                        else ->
                            fail(
                                "Expected AppearanceSyncState.Succeeded for ${account.credential.name}, got $bakeResult",
                            )
                    }

                    // Poll for simulator AvatarAppearance broadcast with non-null baked BoM textures.
                    fun resolveBomSentinel(sentinel: UUID): ResolvedAvatarTexture {
                        val selfResolved =
                            AvatarAppearanceResolver.resolveTexture(
                                sentinel,
                                account.session.scene.avatarAppearance(selfId),
                                account.session.scene.findByFullId(selfId)?.textures,
                            )
                        if (selfResolved.isBom &&
                            selfResolved.textureId != null &&
                            selfResolved.textureId != FaceAppearance.BLANK_ID &&
                            selfResolved.textureId != Messages.NULL_UUID
                        ) {
                            return selfResolved
                        }
                        val observerSession =
                            connected.firstOrNull { it.session !== account.session }?.session ?: s
                        val fallbackAvatarTextures =
                            observerSession.scene.findByFullId(selfId)?.textures
                                ?: avatars.firstOrNull { it.fullId == selfId }?.textures
                        return AvatarAppearanceResolver.resolveTexture(
                            sentinel,
                            observerSession.scene.avatarAppearance(selfId),
                            fallbackAvatarTextures,
                        )
                    }

                    val resolvedSentinels =
                        eventually(
                            timeoutMs = 30_000,
                            what = "baked BoM textures for ${account.credential.name} ($selfId)",
                        ) {
                            val resolved = bomSentinels.associateWith { sentinel -> resolveBomSentinel(sentinel) }
                            val allReady =
                                resolved.values.all { entry ->
                                    entry.isBom &&
                                        entry.textureId != null &&
                                        entry.textureId != FaceAppearance.BLANK_ID &&
                                        entry.textureId != Messages.NULL_UUID
                                }
                            resolved.takeIf { allReady }
                        }

                    for (sentinel in bomSentinels) {
                        val resolved = requireNotNull(resolvedSentinels[sentinel])
                        assertTrue("Expected BoM sentinel $sentinel to resolve with isBom=true", resolved.isBom)
                        assertNotNull(
                            "Expected BoM sentinel $sentinel to resolve to a non-null baked texture UUID",
                            resolved.textureId,
                        )
                        assertNotEquals(
                            "Expected BoM sentinel $sentinel not to resolve to BLANK_ID",
                            FaceAppearance.BLANK_ID,
                            resolved.textureId,
                        )
                        assertNotEquals(
                            "Expected BoM sentinel $sentinel not to resolve to NULL_UUID",
                            Messages.NULL_UUID,
                            resolved.textureId,
                        )
                    }
                    bomWearablesBakedCount += seededWearableCounts.getValue(selfId)
                    bomPerAvatarDurationsMs += LiveLatencyRecorder.nanosToSampleMs(System.nanoTime() - avatarBomStartNs)
                }
                val bomBakeDurationNs = System.nanoTime() - bomStartNs
                bomBakeDurationMs = LiveLatencyRecorder.nanosToElapsedMs(bomBakeDurationNs)
                recorder.recordOperationNanos(
                    name = "bom_bake",
                    elapsedNanos = bomBakeDurationNs,
                    budgetMs = recorder.budgets.bomBakeMs,
                    samplesMs = bomPerAvatarDurationsMs,
                    p50BudgetMs = recorder.budgets.bomBakeP50Ms,
                    p95BudgetMs = recorder.budgets.bomBakeP95Ms,
                )
            }

            // Multi-region teleport & bounded texture cache turnover benchmark
            var teleportCyclesCompleted = 0
            var teleportCount = 0
            var teleportTotalDurationNs = 0L
            val teleportDurationsMs = ArrayList<Long>()
            var teleportTextureFetches = 0
            var teleportCacheEvictions = 0
            var teleportTex404 = 0
            var teleportTexFailed = 0
            val teleportDistinctTextures = LinkedHashSet<UUID>()

            if (canonicalTier.regionCount >= 2 && !canonicalTier.usesBorderCrossing && regions.size >= 2) {
                // Bounded decoded cache (4 MiB) holds a fraction of one region's 256px/512px texture set
                // and forces LRU eviction across multi-region texture sets during teleport cycles.
                val churnFetcher =
                    TextureFetcher(
                        http = primary.http,
                        scope = primary.scope,
                        capability = { s.capabilities.value["GetTexture"] },
                        maxDecodedCacheBytes = 4L * 1024L * 1024L,
                    )
                val previouslyCached = LinkedHashSet<UUID>()
                val cycles = 2

                suspend fun sampleCurrentRegionTextures(targetRegion: String) {
                    // Match OarBuilderMain.buildTeleportChurnSpec: each indexed OAR has
                    // 28 region-disjoint texture IDs. A stable object count alone can
                    // mean a stale, incomplete, or empty destination scene.
                    val regionIndex = regions.indexOf(targetRegion)
                    check(regionIndex >= 0)
                    val expectedIds = (0 until canonicalTier.textureBudgetPerRegion).map { i ->
                        UUID.nameUUIDFromBytes("${canonicalTier.id}-$seed-r$regionIndex-tex-$i".toByteArray(Charsets.UTF_8))
                    }.toSet()
                    var lastObservedIds = emptySet<UUID>()
                    var lastSceneSize = -1
                    var lastChangedNs = System.nanoTime()
                    val regionTexIds =
                        try {
                            eventually(timeoutMs = 30_000, what = "stable texture fixture in $targetRegion") {
                                val snapshot = s.scene.snapshot().filter { !it.isAvatar }
                                val ids = extractDistinctTextures(snapshot)
                                val observed = ids.toSet()
                                val nowNs = System.nanoTime()
                                if (observed != lastObservedIds || snapshot.size != lastSceneSize) {
                                    lastObservedIds = observed
                                    lastSceneSize = snapshot.size
                                    lastChangedNs = nowNs
                                }
                                ids.takeIf {
                                    s.region.value?.name == targetRegion &&
                                        "GetTexture" in s.capabilities.value &&
                                        observed.containsAll(expectedIds) &&
                                        nowNs - lastChangedNs >= 3_000_000_000L
                                }
                            }
                        } finally {
                            println(
                                "LIVE_TELEPORT_REGION target=$targetRegion actual=${s.region.value?.name} " +
                                    "objects=$lastSceneSize expectedTextures=${expectedIds.size} " +
                                    "presentTextures=${lastObservedIds.count { it in expectedIds }} " +
                                    "otherTextures=${lastObservedIds.count { it !in expectedIds }} " +
                                    "getTextureReady=${"GetTexture" in s.capabilities.value}",
                            )
                        }
                    regionTexIds.forEach { val _ = churnFetcher.request(it) }
                    eventually(timeoutMs = 90_000, what = "region textures in ${s.region.value?.name}") {
                        Unit.takeIf { churnFetcher.pending == 0 }
                    }
                    teleportTextureFetches += regionTexIds.size
                    teleportDistinctTextures += regionTexIds
                    teleportTexFailed += regionTexIds.count { churnFetcher.failure(it) != null }
                    teleportTex404 += regionTexIds.count { is404(churnFetcher.failure(it)) }

                    // Count how many previously-cached textures were evicted by loading this region's textures.
                    val evictedNow = previouslyCached.count { it !in regionTexIds && churnFetcher.peek(it) == null }
                    teleportCacheEvictions += evictedNow
                    previouslyCached.clear()
                    for (id in regionTexIds) {
                        if (churnFetcher.peek(id) != null) previouslyCached += id
                    }
                }

                // Sample initial region before teleporting
                sampleCurrentRegionTextures(startRegion)

                val route = regions.drop(1) + regions.first()
                repeat(cycles) {
                    for (targetRegion in route) {
                        val tpStartNs = System.nanoTime()
                        s.teleport(targetRegion, 128f, 128f, 35f)
                        val _ =
                            eventually(timeoutMs = 60_000, what = "arrival in $targetRegion") {
                                s.region.value?.takeIf { it.name == targetRegion }
                            }
                        val targetCaps =
                            eventually(timeoutMs = 30_000, what = "GetTexture capability in $targetRegion") {
                                s.capabilities.value.takeIf { "GetTexture" in it }
                            }
                        primary.timingHttp?.updateCapabilities(targetCaps)
                        val tpElapsedNs = System.nanoTime() - tpStartNs
                        teleportTotalDurationNs += tpElapsedNs
                        teleportDurationsMs += LiveLatencyRecorder.nanosToSampleMs(tpElapsedNs)
                        teleportCount++
                        recorder.recordCircuit(s.currentCircuit)
                        sampleCurrentRegionTextures(targetRegion)
                    }
                    teleportCyclesCompleted++
                }
            }

            if (teleportCount > 0) {
                val teleportBudgetMs = recorder.budgets.interRegionTeleportMs
                recorder.recordOperationNanos(
                    name = "inter_region_teleport",
                    elapsedNanos = teleportTotalDurationNs / teleportCount,
                    budgetMs = teleportBudgetMs,
                    samplesMs = teleportDurationsMs,
                    p50BudgetMs = teleportBudgetMs,
                    p95BudgetMs = teleportBudgetMs,
                )
            }

            // Multi-region seamless border crossing & bounded texture cache turnover benchmark
            var borderCrossingCyclesCompleted = 0
            var borderCrossingCount = 0
            var borderCrossingTotalDurationNs = 0L
            val borderCrossingDurationsMs = ArrayList<Long>()
            var borderCrossingTextureFetches = 0
            var borderCrossingCacheEvictions = 0
            var borderCrossingTex404 = 0
            var borderCrossingTexFailed = 0
            val borderCrossingDistinctTextures = LinkedHashSet<UUID>()

            if (canonicalTier.usesBorderCrossing && regions.size >= 2) {
                val crossingFetcher =
                    TextureFetcher(
                        http = primary.http,
                        scope = primary.scope,
                        capability = { s.capabilities.value["GetTexture"] },
                        maxDecodedCacheBytes = 4L * 1024L * 1024L,
                    )
                val previouslyCached = LinkedHashSet<UUID>()
                val cycles = canonicalTier.crossingCycles.coerceAtLeast(1)

                suspend fun sampleCrossingRegionTextures(targetRegion: String) {
                    val regionIndex = regions.indexOf(targetRegion)
                    check(regionIndex >= 0)
                    val expectedIds = (0 until canonicalTier.textureBudgetPerRegion).map { i ->
                        UUID.nameUUIDFromBytes(
                            "${canonicalTier.id}-$seed-r$regionIndex-tex-$i".toByteArray(Charsets.UTF_8),
                        )
                    }.toSet()
                    var lastObservedIds = emptySet<UUID>()
                    var lastSceneSize = -1
                    var lastChangedNs = System.nanoTime()
                    val regionTexIds =
                        try {
                            eventually(timeoutMs = 30_000, what = "stable crossing texture fixture in $targetRegion") {
                                val snapshot = s.scene.snapshot().filter { !it.isAvatar }
                                val ids = extractDistinctTextures(snapshot)
                                val observed = ids.toSet()
                                val nowNs = System.nanoTime()
                                if (observed != lastObservedIds || snapshot.size != lastSceneSize) {
                                    lastObservedIds = observed
                                    lastSceneSize = snapshot.size
                                    lastChangedNs = nowNs
                                }
                                ids.takeIf {
                                    s.region.value?.name == targetRegion &&
                                        "GetTexture" in s.capabilities.value &&
                                        observed.containsAll(expectedIds) &&
                                        nowNs - lastChangedNs >= 3_000_000_000L
                                }
                            }
                        } finally {
                            println(
                                "LIVE_CROSSING_REGION target=$targetRegion actual=${s.region.value?.name} " +
                                    "objects=$lastSceneSize expectedTextures=${expectedIds.size} " +
                                    "presentTextures=${lastObservedIds.count { it in expectedIds }} " +
                                    "otherTextures=${lastObservedIds.count { it !in expectedIds }} " +
                                    "getTextureReady=${"GetTexture" in s.capabilities.value}",
                            )
                        }
                    regionTexIds.forEach { val _ = crossingFetcher.request(it) }
                    eventually(timeoutMs = 90_000, what = "crossing region textures in ${s.region.value?.name}") {
                        Unit.takeIf { crossingFetcher.pending == 0 }
                    }
                    borderCrossingTextureFetches += regionTexIds.size
                    borderCrossingDistinctTextures += regionTexIds
                    borderCrossingTexFailed += regionTexIds.count { crossingFetcher.failure(it) != null }
                    borderCrossingTex404 += regionTexIds.count { is404(crossingFetcher.failure(it)) }

                    val evictedNow = previouslyCached.count { it !in regionTexIds && crossingFetcher.peek(it) == null }
                    borderCrossingCacheEvictions += evictedNow
                    previouslyCached.clear()
                    for (id in regionTexIds) {
                        if (crossingFetcher.peek(id) != null) previouslyCached += id
                    }
                }

                fun formatCrossingDiagnostics(
                    sourceRegion: String,
                    targetRegion: String,
                    eastbound: Boolean,
                ): String {
                    val curRegion = s.region.value
                    val pos = s.agentPosition.value
                    val neighbors = s.worldRegions.neighborEntries().joinToString(prefix = "[", postfix = "]") { entry ->
                        "handle=${entry.handle}(grid=${entry.gridX},${entry.gridY},name=${entry.regionName}," +
                            "endpoint=${entry.simIp}:${entry.simPort},active=${entry.storageActive}," +
                            "payload=${entry.hasWorldPayload})"
                    }
                    val capKeys = s.capabilities.value.keys.sorted().joinToString(",")
                    return "source=$sourceRegion target=$targetRegion eastbound=$eastbound " +
                        "state=${s.state.value} actualRegion=${curRegion?.name}(handle=${curRegion?.handle}) " +
                        "pos=${pos?.let { "(%.2f,%.2f,%.2f)".format(it.x, it.y, it.z) } ?: "null"} " +
                        "neighbors=$neighbors caps=[$capKeys]"
                }

                fun isNeighborCircuitReady(targetRegion: String, eastbound: Boolean): Boolean {
                    val neighbors = s.worldRegions.neighborEntries()
                    if (neighbors.isEmpty()) return false
                    if (neighbors.any { it.regionName == targetRegion && !it.simIp.isNullOrBlank() && it.simPort > 0 }) {
                        return true
                    }
                    val curHandle = s.region.value?.handle ?: 0L
                    if (curHandle == 0L) return false
                    val curGridX = (((curHandle ushr 32) and 0xFFFFFFFFL) / 256L).toInt()
                    val curGridY = ((curHandle and 0xFFFFFFFFL) / 256L).toInt()
                    val expectedGridX = if (eastbound) curGridX + 1 else curGridX - 1
                    return neighbors.any { entry ->
                        entry.gridX == expectedGridX &&
                            entry.gridY == curGridY &&
                            !entry.simIp.isNullOrBlank() &&
                            entry.simPort > 0
                    }
                }

                suspend fun crossBorderTo(sourceRegion: String, targetRegion: String, eastbound: Boolean) {
                    val stageX = if (eastbound) 245f else 11f
                    s.teleport(sourceRegion, stageX, 128f, 60f)
                    try {
                        val _ =
                            eventually(timeoutMs = 60_000, what = "avatar staged near border of $sourceRegion") {
                                s.agentPosition.value?.takeIf { pos ->
                                    s.region.value?.name == sourceRegion &&
                                        if (eastbound) pos.x > 240f else pos.x < 16f
                                }
                            }
                    } catch (e: AssertionError) {
                        println("LIVE_CROSSING_STAGE_TIMEOUT ${formatCrossingDiagnostics(sourceRegion, targetRegion, eastbound)}")
                        throw e
                    }
                    try {
                        eventually(
                            timeoutMs = 30_000,
                            what = "neighbor child circuit ready for $targetRegion from $sourceRegion",
                        ) {
                            Unit.takeIf { isNeighborCircuitReady(targetRegion, eastbound) }
                        }
                    } catch (e: AssertionError) {
                        println(
                            "LIVE_CROSSING_NEIGHBOR_TIMEOUT ${formatCrossingDiagnostics(sourceRegion, targetRegion, eastbound)}",
                        )
                        throw e
                    }
                    delay(500)
                    recorder.recordCircuit(s.currentCircuit)
                    val yaw = if (eastbound) 0f else PI.toFloat()
                    val crossStartNs = System.nanoTime()
                    s.setMovement(forward = 1, strafe = 0, yaw = yaw, fly = true)
                    try {
                        val _ =
                            eventually(timeoutMs = 60_000, what = "border crossing into $targetRegion") {
                                s.region.value?.takeIf { it.name == targetRegion }
                            }
                        val targetCaps =
                            eventually(timeoutMs = 30_000, what = "GetTexture capability in $targetRegion") {
                                s.capabilities.value.takeIf { "GetTexture" in it }
                            }
                        primary.timingHttp?.updateCapabilities(targetCaps)
                    } catch (e: AssertionError) {
                        println("LIVE_CROSSING_TIMEOUT ${formatCrossingDiagnostics(sourceRegion, targetRegion, eastbound)}")
                        throw e
                    } finally {
                        s.setMovement(forward = 0, strafe = 0, yaw = yaw, fly = true)
                    }
                    val crossElapsedNs = System.nanoTime() - crossStartNs
                    borderCrossingTotalDurationNs += crossElapsedNs
                    borderCrossingDurationsMs += LiveLatencyRecorder.nanosToSampleMs(crossElapsedNs)
                    borderCrossingCount++
                    recorder.recordCircuit(s.currentCircuit)
                    sampleCrossingRegionTextures(targetRegion)
                }

                sampleCrossingRegionTextures(startRegion)
                repeat(cycles) {
                    for (idx in 0 until regions.lastIndex) {
                        crossBorderTo(
                            sourceRegion = regions[idx],
                            targetRegion = regions[idx + 1],
                            eastbound = true,
                        )
                    }
                    for (idx in regions.lastIndex downTo 1) {
                        crossBorderTo(
                            sourceRegion = regions[idx],
                            targetRegion = regions[idx - 1],
                            eastbound = false,
                        )
                    }
                    borderCrossingCyclesCompleted++
                }
            }

            if (borderCrossingCount > 0) {
                val borderCrossingBudgetMs =
                    canonicalTier.crossingBudgetMs.takeIf { it > 0L } ?: recorder.budgets.borderCrossingMs
                recorder.recordOperationNanos(
                    name = "border_crossing",
                    elapsedNanos = borderCrossingTotalDurationNs / borderCrossingCount,
                    budgetMs = borderCrossingBudgetMs,
                    samplesMs = borderCrossingDurationsMs,
                    p50BudgetMs = borderCrossingBudgetMs,
                    p95BudgetMs = borderCrossingBudgetMs,
                )
            }
            // Capture full-run GetTexture and EventQueueGet samples after teleport-churn and
            // region-crossing complete so post-transition capability fetches are included.
            recorder.recordCapabilityLatencyNanos(
                capability = "GetTexture",
                elapsedNanos = texDecodeNs,
                samplesMs = primary.timingHttp?.getTextureSamplesMs?.toList().orEmpty(),
            )
            val eqSamples = primary.timingHttp?.eventQueueSamplesMs?.toList().orEmpty()
            val eqSamplesNs = primary.timingHttp?.eventQueueSamplesNs?.toList().orEmpty()
            if (eqSamples.isNotEmpty() && eqSamplesNs.isNotEmpty()) {
                recorder.recordCapabilityLatencyNanos(
                    capability = "EventQueueGet",
                    elapsedNanos = eqSamplesNs.last(),
                    samplesMs = eqSamples,
                )
            } else {
                recorder.recordUnsupportedOperation(
                    name = "event_queue_get",
                    reason = "No EventQueueGet poll completed during workload benchmark '${canonicalTier.id}'",
                    status = "NO_POLL",
                )
            }
            recorder.recordCircuit(s.currentCircuit)

            val total404 = tex404 + mesh404 + sculpt404 + mat404 + teleportTex404 + borderCrossingTex404

            return WorkloadMetrics(
                accountsConnected = connected.size,
                loginDurationMs = loginDurationMs,
                streamSettleDurationMs = streamSettleMs,
                sceneObjectsTotal = allObjects.size,
                avatarObjectsCount = avatars.size,
                nonAvatarObjectsCount = nonAvatars.size,
                rootObjectsCount = nonAvatars.count { it.parentId == 0L },
                childObjectsCount = nonAvatars.count { it.parentId != 0L },
                animeshObjectsCount = animeshObjects.size,
                pbrMaterialObjectsCount = pbrObjects.size,
                particleEmitterObjectsCount = particleEmitterObjects.size,
                primGeometryBuildMs = primGeometryBuildMs,
                primTriangles = primTriangles,
                geoFailures = geoFailures.toList(),
                texturesRequested = texIds.size,
                texturesDecoded = texDecoded,
                texturesFailed = texFailed + teleportTexFailed + borderCrossingTexFailed,
                texture404Count = tex404 + teleportTex404 + borderCrossingTex404,
                textureDecodeTotalMs = texDecodeMs,
                meshesRequested = meshIds.size,
                meshesDecoded = meshDecoded,
                meshesFailed = meshFailed,
                mesh404Count = mesh404,
                meshDecodeTotalMs = if (meshIds.isNotEmpty()) meshDecodeMs else null,
                meshTriangles = meshTriangles,
                riggedMeshesDecoded = riggedMeshesDecoded,
                multiLodVerifiedCount = multiLodVerifiedCount,
                sculptsRequested = sculptIds.size,
                sculptsDecoded = sculptDecoded,
                sculptsFailed = sculptFailed,
                sculpt404Count = sculpt404,
                sculptDecodeTotalMs = if (sculptIds.isNotEmpty()) sculptDecodeMs else null,
                materialsRequested = materialIds.size,
                materialsDecoded = matDecoded,
                materialsFailed = matFailed,
                material404Count = mat404,
                materialDecodeTotalMs = if (materialIds.isNotEmpty()) matDecodeMs else null,
                pbrMaterialBindingsPreloaded = pbrMaterialBindingsPreloaded,
                pbrMaterialSetupDurationMs = pbrMaterialSetupDurationMs,
                pbrMaterialsProvisionedCount = pbrMaterialsProvisionedCount,
                teleportCyclesCompleted = teleportCyclesCompleted,
                teleportCount = teleportCount,
                teleportTotalDurationMs = LiveLatencyRecorder.nanosToElapsedMs(teleportTotalDurationNs),
                teleportAvgDurationMs = if (teleportCount > 0) LiveLatencyRecorder.nanosToElapsedMs(teleportTotalDurationNs / teleportCount) else null,
                teleportTextureFetches = teleportTextureFetches,
                teleportDistinctTexturesSeen = teleportDistinctTextures.size,
                teleportCacheEvictions = teleportCacheEvictions,
                borderCrossingCyclesCompleted = borderCrossingCyclesCompleted,
                borderCrossingCount = borderCrossingCount,
                borderCrossingTotalDurationMs = LiveLatencyRecorder.nanosToElapsedMs(borderCrossingTotalDurationNs),
                borderCrossingAvgDurationMs = if (borderCrossingCount > 0) {
                    LiveLatencyRecorder.nanosToElapsedMs(borderCrossingTotalDurationNs / borderCrossingCount)
                } else {
                    null
                },
                borderCrossingTextureFetches = borderCrossingTextureFetches,
                borderCrossingDistinctTexturesSeen = borderCrossingDistinctTextures.size,
                borderCrossingCacheEvictions = borderCrossingCacheEvictions,
                bomWearablesBakedCount = bomWearablesBakedCount,
                bomBakeDurationMs = if (bomWearablesBakedCount > 0) bomBakeDurationMs else null,
                totalAsset404Count = total404,
            )
        } finally {
            teardownSessions(connected, recorder)
        }
    }

    private suspend fun prewarmPbrMaterialBindings(
        url: String,
        canonicalTier: CanonicalWorkloadTier,
        account: AccountCredential,
        startRegion: String,
    ) {
        val rawHttp = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val session = ViewerSession(rawHttp, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            val loginResult = loginPatiently(rawHttp, url, account, startRegion)
            session.connect(loginResult)
            assertEquals(ConnectionState.CONNECTED, session.state.value)
            val _ = eventually(what = "region handshake for PBR pre-warm (${account.name})") {
                session.region.value?.takeIf { !it.name.isNullOrEmpty() }
            }
            val _ = eventually(what = "capabilities for PBR pre-warm") {
                session.capabilities.value.takeIf { "GetTexture" in it }
            }
            val _ = settleScene(session)
            val nonAvatars = session.scene.snapshot().filter { !it.isAvatar }
            val texIds = extractDistinctTextures(nonAvatars)
            val existingMaterialIds = nonAvatars.flatMap { it.materialIds }.distinct()
            val setupResult =
                DensePbrMaterialSetup.prepare(
                    expectedMaterialCount = canonicalTier.pbrMaterialCount,
                    existingMaterialIds = existingMaterialIds,
                    sampleTextureIds = texIds,
                    targetObjectIds = nonAvatars.mapNotNull { it.fullId },
                    failFastOnMissingBindings = false,
                    awaitUploadCapabilities = {
                        val _ =
                            eventually(timeoutMs = 30_000, what = "ViewerAsset and NewFileAgentInventory capabilities") {
                                session.capabilities.value.takeIf { "ViewerAsset" in it && "NewFileAgentInventory" in it }
                            }
                    },
                    uploadMaterial = { name, gltfMaterialBytes ->
                        session.uploadMaterialAsset(
                            name = name,
                            gltfMaterialBytes = gltfMaterialBytes,
                        ).assetId
                    },
                    commitFaceMaterial = { targetObjectId, faces, mat ->
                        val _ = session.commitFacesMaterialEdit(targetObjectId, faces, mat)
                    },
                )
            println(
                "LIVE_PBR_PREWARM tier=${canonicalTier.id} preloaded=${setupResult.bindingsPreloaded} " +
                    "provisioned=${setupResult.provisionedCount}/${canonicalTier.pbrMaterialCount} " +
                    "durationMs=${setupResult.setupDurationMs}",
            )
        } finally {
            try {
                session.logout()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Best-effort logout during pre-warm teardown.
            }
            scope.cancel()
        }
    }

    @Test
    fun runWorkloadProfileBenchmark() = runBlocking {
        val url = System.getenv("OPENSIM_LOGIN_URL")
        val profile = System.getenv("OPENSIM_WORKLOAD_PROFILE")?.trim().orEmpty()
        assumeTrue("OPENSIM_LOGIN_URL not set", !url.isNullOrBlank())
        assumeTrue("OPENSIM_WORKLOAD_PROFILE not set", profile.isNotEmpty())

        val canonicalTier = CanonicalWorkloads.tierById(profile)
        val seed = System.getenv("OPENSIM_WORKLOAD_SEED")?.toLongOrNull() ?: 1337L
        val regions = parseRegions()
        val accounts = parseAccounts()
        val startRegion = regions.first()

        val pbrPrewarmOnly =
            System.getenv("OPENSIM_PBR_PREWARM_ONLY")?.trim()?.lowercase() in setOf("1", "true", "yes")
        if (pbrPrewarmOnly) {
            if (canonicalTier.usesPbrMaterials) {
                prewarmPbrMaterialBindings(
                    url = url!!,
                    canonicalTier = canonicalTier,
                    account = accounts.first(),
                    startRegion = startRegion,
                )
            }
            return@runBlocking
        }

        val recorder = LiveLatencyRecorder(suite = "OpenSimWorkloadBenchmarkTest", testName = profile)
        warmUpSharedAllocations(profile = profile, seed = seed, regions = regions, accounts = accounts)
        val heapBefore = settledHeapUsedMb()

        val accountsToConnect =
            if (canonicalTier.usesMultiAvatarSession) {
                accounts
            } else {
                accounts.take(1)
            }

        try {
            val metrics =
                executeWorkloadSession(
                    url = url!!,
                    canonicalTier = canonicalTier,
                    seed = seed,
                    regions = regions,
                    accountsToConnect = accountsToConnect,
                    startRegion = startRegion,
                    recorder = recorder,
                )

            // Capture post-teardown retained heap after sessions have logged out,
            // coroutine scopes have been cancelled, and executeWorkloadSession's
            // stack frame (holding connected, allObjects, textures, meshes, sculpts,
            // and materials) has been popped.
            val heapAfter = settledHeapUsedMb()

            val report =
                WorkloadBenchmarkReport(
                    manifestVersion = CanonicalWorkloads.manifest.schemaVersion,
                    manifestSha256 = CanonicalWorkloads.manifestSha256(),
                    tierId = canonicalTier.id,
                    executionMode = CanonicalWorkloads.EXECUTION_MODE_HEADLESS_JVM_PROTOCOL,
                    profile = profile,
                    seed = seed,
                    regions = regions,
                    accountsProvisioned = accounts.size,
                    accountsConnected = metrics.accountsConnected,
                    loginDurationMs = metrics.loginDurationMs,
                    streamSettleDurationMs = metrics.streamSettleDurationMs,
                    sceneObjectsTotal = metrics.sceneObjectsTotal,
                    avatarObjectsCount = metrics.avatarObjectsCount,
                    nonAvatarObjectsCount = metrics.nonAvatarObjectsCount,
                    rootObjectsCount = metrics.rootObjectsCount,
                    childObjectsCount = metrics.childObjectsCount,
                    animeshObjectsCount = metrics.animeshObjectsCount,
                    pbrMaterialObjectsCount = metrics.pbrMaterialObjectsCount,
                    particleEmitterObjectsCount = metrics.particleEmitterObjectsCount,
                    primGeometryBuildMs = metrics.primGeometryBuildMs,
                    primTriangles = metrics.primTriangles,
                    primGeometryFailures = metrics.geoFailures.size,
                    texturesRequested = metrics.texturesRequested,
                    texturesDecoded = metrics.texturesDecoded,
                    texturesFailed = metrics.texturesFailed,
                    texture404Count = metrics.texture404Count,
                    textureDecodeTotalMs = metrics.textureDecodeTotalMs,
                    meshesRequested = metrics.meshesRequested,
                    meshesDecoded = metrics.meshesDecoded,
                    meshesFailed = metrics.meshesFailed,
                    mesh404Count = metrics.mesh404Count,
                    meshDecodeTotalMs = metrics.meshDecodeTotalMs,
                    meshTriangles = metrics.meshTriangles,
                    riggedMeshesDecoded = metrics.riggedMeshesDecoded,
                    multiLodVerifiedCount = metrics.multiLodVerifiedCount,
                    sculptsRequested = metrics.sculptsRequested,
                    sculptsDecoded = metrics.sculptsDecoded,
                    sculptsFailed = metrics.sculptsFailed,
                    sculpt404Count = metrics.sculpt404Count,
                    sculptDecodeTotalMs = metrics.sculptDecodeTotalMs,
                    materialsRequested = metrics.materialsRequested,
                    materialsDecoded = metrics.materialsDecoded,
                    materialsFailed = metrics.materialsFailed,
                    material404Count = metrics.material404Count,
                    materialDecodeTotalMs = metrics.materialDecodeTotalMs,
                    pbrMaterialBindingsPreloaded = metrics.pbrMaterialBindingsPreloaded,
                    pbrMaterialSetupDurationMs = metrics.pbrMaterialSetupDurationMs,
                    pbrMaterialsProvisionedCount = metrics.pbrMaterialsProvisionedCount,
                    teleportCyclesCompleted = metrics.teleportCyclesCompleted,
                    teleportCount = metrics.teleportCount,
                    teleportTotalDurationMs = metrics.teleportTotalDurationMs,
                    teleportAvgDurationMs = metrics.teleportAvgDurationMs,
                    teleportTextureFetches = metrics.teleportTextureFetches,
                    teleportDistinctTexturesSeen = metrics.teleportDistinctTexturesSeen,
                    teleportCacheEvictions = metrics.teleportCacheEvictions,
                    borderCrossingCyclesCompleted = metrics.borderCrossingCyclesCompleted,
                    borderCrossingCount = metrics.borderCrossingCount,
                    borderCrossingTotalDurationMs = metrics.borderCrossingTotalDurationMs,
                    borderCrossingAvgDurationMs = metrics.borderCrossingAvgDurationMs,
                    borderCrossingTextureFetches = metrics.borderCrossingTextureFetches,
                    borderCrossingDistinctTexturesSeen = metrics.borderCrossingDistinctTexturesSeen,
                    borderCrossingCacheEvictions = metrics.borderCrossingCacheEvictions,
                    bomWearablesBakedCount = metrics.bomWearablesBakedCount,
                    bomBakeDurationMs = metrics.bomBakeDurationMs,
                    totalAsset404Count = metrics.totalAsset404Count,
                    heapUsedBeforeMb = round2(heapBefore),
                    heapUsedAfterMb = round2(heapAfter),
                    heapDeltaMb = round2(heapAfter - heapBefore),
                )

            val reportPath = System.getenv("OPENSIM_WORKLOAD_REPORT")?.trim().orEmpty()
            if (reportPath.isNotEmpty()) {
                val file = File(reportPath)
                file.parentFile?.let { parent ->
                    if (!parent.exists()) {
                        val _ = parent.mkdirs()
                    }
                }
                file.writeText(prettyJson.encodeToString(report) + "\n")
            }

            println("LIVE_BENCHMARK_JSON ${compactJson.encodeToString(report)}")
            println(
                "LIVE_BENCHMARK manifestVersion=${report.manifestVersion} tier=${report.tierId} " +
                    "executionMode=${report.executionMode} profile=$profile " +
                    "objects=${report.sceneObjectsTotal} avatars=${report.avatarObjectsCount} " +
                    "particles=${report.particleEmitterObjectsCount} " +
                    "tex=${report.texturesDecoded}/${report.texturesRequested} mesh=${report.meshesDecoded}/${report.meshesRequested} " +
                    "sculpt=${report.sculptsDecoded}/${report.sculptsRequested} 404s=${report.totalAsset404Count} " +
                    "pbrSetupProvisioned=${report.pbrMaterialsProvisionedCount} " +
                    "tpCycles=${report.teleportCyclesCompleted} tpEvictions=${report.teleportCacheEvictions}",
            )

            // Universal functional correctness assertions across all four canonical profiles.
            // Performance regression gating is delegated to tools/ci/report_benchmarks.py against
            // tools/ci/opensim_workload_baseline.json rather than duplicated hardcoded ceilings here.
            assertTrue("Prim geometry failures: ${metrics.geoFailures.take(5)}", metrics.geoFailures.isEmpty())
            assertEquals("Expected zero HTTP 404 asset responses", 0, report.totalAsset404Count)
            assertEquals("Expected zero texture decode failures", 0, report.texturesFailed)
            assertEquals("Expected zero mesh decode failures", 0, report.meshesFailed)
            assertEquals("Expected zero sculpt decode failures", 0, report.sculptsFailed)
            assertTrue("Expected at least 1 avatar object in scene", report.avatarObjectsCount >= 1)
            assertEquals(
                "Expected particleEmitterObjectsCount to match canonical tier '$profile' particleEmitterCount",
                canonicalTier.particleEmitterCount,
                report.particleEmitterObjectsCount,
            )

            // Capability-driven functional assertions derived from CanonicalWorkloadTier
            val workloadViolations =
                CanonicalWorkloads.validateOpenSimWorkloadReport(
                    tier = canonicalTier,
                    report =
                    OpenSimWorkloadReportSnapshot(
                        accountsConnected = report.accountsConnected,
                        avatarObjectsCount = report.avatarObjectsCount,
                        nonAvatarObjectsCount = report.nonAvatarObjectsCount,
                        animeshObjectsCount = report.animeshObjectsCount,
                        texturesDecoded = report.texturesDecoded,
                        riggedMeshesDecoded = report.riggedMeshesDecoded,
                        multiLodVerifiedCount = report.multiLodVerifiedCount,
                        sculptsDecoded = report.sculptsDecoded,
                        materialsRequested = report.materialsRequested,
                        materialsDecoded = report.materialsDecoded,
                        materialsFailed = report.materialsFailed,
                        material404Count = report.material404Count,
                        teleportCyclesCompleted = report.teleportCyclesCompleted,
                        teleportDistinctTexturesSeen = report.teleportDistinctTexturesSeen,
                        teleportCacheEvictions = report.teleportCacheEvictions,
                        borderCrossingCyclesCompleted = report.borderCrossingCyclesCompleted,
                        borderCrossingCount = report.borderCrossingCount,
                        borderCrossingDistinctTexturesSeen = report.borderCrossingDistinctTexturesSeen,
                        borderCrossingCacheEvictions = report.borderCrossingCacheEvictions,
                        bomWearablesBakedCount = report.bomWearablesBakedCount,
                    ),
                )
            assertTrue(
                "Canonical workload assertions failed for '${canonicalTier.id}': ${workloadViolations.joinToString("; ")}",
                workloadViolations.isEmpty(),
            )
        } finally {
            val _ = recorder.writeReportIfNeeded()
        }
        val _ = recorder.finishAndEnforce()
    }

    companion object {
        private const val MIN_GC_SETTLE_CYCLES = 3
        private const val MAX_GC_SETTLE_CYCLES = 12
        private const val REQUIRED_STABLE_READINGS = 2
        private const val GC_SETTLE_DELAY_MS = 100L
        private const val GC_SETTLE_TOLERANCE_MB = 0.25
    }
}
