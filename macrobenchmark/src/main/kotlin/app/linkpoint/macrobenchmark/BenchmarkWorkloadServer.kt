package app.linkpoint.macrobenchmark

import android.os.Trace
import app.linkpoint.core.benchmark.CanonicalDynamicMotionTarget
import app.linkpoint.core.benchmark.CanonicalLoopbackCodec
import app.linkpoint.core.benchmark.CanonicalLoopbackEngine
import app.linkpoint.core.benchmark.CanonicalLoopbackEventQueue
import app.linkpoint.core.benchmark.CanonicalLoopbackRegion
import app.linkpoint.core.benchmark.CanonicalRegionExpectedAssets
import app.linkpoint.core.benchmark.CanonicalWorkloadTier
import app.linkpoint.core.benchmark.CanonicalWorkloads
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil

internal data class RegionRezConvergenceSnapshot(
    val regionIndex: Int,
    val expectedTotalAssets: Int,
    val fetchedUniqueTextures: Int,
    val expectedTextures: Int,
    val fetchedUniqueMeshes: Int,
    val expectedMeshes: Int,
    val fetchedUniquePbrMaterials: Int,
    val expectedPbrMaterials: Int,
    val fetchedUniqueLegacyMaterials: Int,
    val expectedLegacyMaterials: Int,
    val windowStartNanos: Long,
    val rez90TimestampNanos: Long?,
    val rez100TimestampNanos: Long?,
) {
    val fetchedTotalUniqueAssets: Int
        get() = fetchedUniqueTextures + fetchedUniqueMeshes + fetchedUniquePbrMaterials + fetchedUniqueLegacyMaterials

    val convergenceFraction: Double
        get() = if (expectedTotalAssets <= 0) 1.0 else fetchedTotalUniqueAssets.toDouble() / expectedTotalAssets.toDouble()

    val rez90DurationMs: Double?
        get() = rez90TimestampNanos?.let { ((it - windowStartNanos).coerceAtLeast(1L)) / 1_000_000.0 }

    val rez100DurationMs: Double?
        get() = rez100TimestampNanos?.let { ((it - windowStartNanos).coerceAtLeast(1L)) / 1_000_000.0 }
}

/**
 * Android-compatible loopback multi-region workload server for `:macrobenchmark`.
 *
 * Delegates canonical scene generation, asset encoding, and packet construction to
 * [CanonicalLoopbackEngine] and [CanonicalLoopbackCodec] in `:core` `testFixtures` so
 * macrobenchmarks and soak instrumentation tests exercise identical canonical scenes.
 */
internal class BenchmarkWorkloadServer(
    val workload: BenchmarkWorkload,
    textureDimension: Int? = null,
    highResTextureDimension: Int? = null,
    private val advertisedHost: String = "127.0.0.1",
    regionCountOverride: Int? = null,
    val assetNamespace: UUID = UUID.randomUUID(),
    private val traceSectionEmitter: (String) -> Unit = ::emitAndroidTraceSection,
) : AutoCloseable {

    val tierSpec: CanonicalWorkloadTier = CanonicalWorkloads.tierById(
        when (workload) {
            BenchmarkWorkload.LOCAL,
            BenchmarkWorkload.SPARSE_BASELINE,
            -> CanonicalWorkloads.SPARSE_BASELINE_ID

            BenchmarkWorkload.DENSE_PBR -> CanonicalWorkloads.DENSE_PBR_ID

            BenchmarkWorkload.CROWDED_AVATARS -> CanonicalWorkloads.CROWDED_AVATARS_ID

            BenchmarkWorkload.TELEPORT_CHURN -> CanonicalWorkloads.TELEPORT_CHURN_ID

            BenchmarkWorkload.HEAVY_COMBINED -> CanonicalWorkloads.HEAVY_COMBINED_ID

            BenchmarkWorkload.REGION_CROSSING -> CanonicalWorkloads.REGION_CROSSING_ID
        },
    )

    val manifestVersion: Int = CanonicalWorkloads.manifest.schemaVersion
    val executionMode: String = CanonicalWorkloads.EXECUTION_MODE_ANDROID_DEVICE_FRAME_TIMING

    val agentId: UUID = CanonicalLoopbackEngine.DEFAULT_AGENT_ID
    val sessionId: UUID = UUID.fromString("66666666-7777-8888-9999-000000000000")
    val circuitCode: Int = 424242

    // Cold benchmark cases default to a unique random assetNamespace UUID so on-disk caches
    // never mask cold fetches; warm benchmark cases pass a stable shared assetNamespace.
    private val textureDimensionsOverride: List<Int>? = if (textureDimension != null || highResTextureDimension != null) {
        val baseDim = textureDimension ?: tierSpec.baseTextureDimension
        val highDim = highResTextureDimension ?: maxOf(baseDim * 2, tierSpec.highResTextureDimension)
        listOf(baseDim, highDim).distinct()
    } else {
        null
    }

    internal val engine: CanonicalLoopbackEngine = CanonicalLoopbackEngine(
        tierSpec = tierSpec,
        regionCount = regionCountOverride ?: tierSpec.regionCount,
        regionNameProvider = { idx -> "Bench ${workload.argValue} %02d".format(idx) },
        textureDimensionsOverride = textureDimensionsOverride,
        assetNamespace = assetNamespace,
        localAgentId = agentId,
    )

    val regions: List<CanonicalLoopbackRegion>
        get() = engine.regions

    private lateinit var httpServer: ServerSocket
    private lateinit var regionUdpSockets: List<DatagramSocket>
    private val eventQueue = CanonicalLoopbackEventQueue()
    private val httpExecutor = Executors.newCachedThreadPool()

    @Volatile private var running: Boolean = false

    @Volatile private var clientAddress: SocketAddress? = null
    private val clientAddressByRegion = ConcurrentHashMap<Int, SocketAddress>()

    @Volatile private var activeRegionIndex: Int = 0
    private val sequenceNumber = AtomicInteger(0)
    private val scenarioGeneration = AtomicInteger(0)
    private val eqPollsByRegion = ConcurrentHashMap<Int, AtomicInteger>()
    private val useCircuitCodeByRegion = ConcurrentHashMap<Int, AtomicInteger>()
    private val childPrewarmedRegions = ConcurrentHashMap.newKeySet<Int>()
    private val childPrewarmCounter = AtomicInteger(0)
    private val pendingRegionCrossingTarget = AtomicInteger(-1)
    private val completedRegionCrossingCounter = AtomicInteger(0)
    private val loginRequestCount = AtomicInteger(0)
    private val seedRequestCounter = AtomicInteger(0)
    private val completedTeleportCounter = AtomicInteger(0)
    private val mapNameRequests = AtomicInteger(0)
    private val mapNameExactMatches = AtomicInteger(0)
    private val mapNamePartialMatches = AtomicInteger(0)
    private val mapNameMisses = AtomicInteger(0)
    private val teleportLocationRequests = AtomicInteger(0)
    private val teleportKnownTargets = AtomicInteger(0)
    private val teleportUnknownTargets = AtomicInteger(0)
    private val pendingTeleportTargetRegion = AtomicInteger(-1)
    private val textureRequestCount = AtomicInteger(0)
    private val environmentTextureRequestCount = AtomicInteger(0)
    private val meshRequestCount = AtomicInteger(0)
    private val textureHitsByRegion = ConcurrentHashMap<Int, AtomicInteger>()
    private val meshHitsByRegion = ConcurrentHashMap<Int, AtomicInteger>()
    private val pbrMaterialHitsByRegion = ConcurrentHashMap<Int, AtomicInteger>()
    private val legacyMaterialHitsByRegion = ConcurrentHashMap<Int, AtomicInteger>()
    private val expectedAssetsByRegion: Map<Int, CanonicalRegionExpectedAssets> =
        engine.regions.associate { region -> region.index to engine.expectedSceneAssetsForRegion(region.index) }
    private val fetchedUniqueTexturesByRegion = ConcurrentHashMap<Int, MutableSet<UUID>>()
    private val fetchedUniqueMeshesByRegion = ConcurrentHashMap<Int, MutableSet<UUID>>()
    private val fetchedUniquePbrMaterialsByRegion = ConcurrentHashMap<Int, MutableSet<UUID>>()
    private val fetchedUniqueLegacyMaterialsByRegion = ConcurrentHashMap<Int, MutableSet<UUID>>()
    private val fetchedTextureDimensionsByRegion = ConcurrentHashMap<Int, MutableSet<Int>>()
    private val rezWindowStartNanosByRegion = ConcurrentHashMap<Int, AtomicLong>()
    private val rez90TimestampNanosByRegion = ConcurrentHashMap<Int, AtomicLong>()
    private val rez100TimestampNanosByRegion = ConcurrentHashMap<Int, AtomicLong>()
    private val viewerAssetRequestCount = AtomicInteger(0)
    private val materialNotFoundCount = AtomicInteger(0)
    private val renderMaterialsRequestCount = AtomicInteger(0)
    private val httpNotFoundCount = AtomicInteger(0)

    // Bounded by fixed route and membership labels, not by incoming URLs or identifiers.
    private val httpNotFoundByCategory = ConcurrentHashMap<String, AtomicInteger>()
    private val udpPacketsReceived = AtomicInteger(0)
    private val avatarAnimationPacketCount = AtomicInteger(0)
    private val avatarAppearancePacketCount = AtomicInteger(0)
    private val animeshObjectCount = AtomicInteger(0)
    private val particleObjectCount = AtomicInteger(0)
    private val terseUpdatePacketCount = AtomicInteger(0)

    val loginUrl: String
        get() = "http://$advertisedHost:${httpServer.localPort}/login"

    val baseUrl: String
        get() = "http://$advertisedHost:${httpServer.localPort}"

    val viewerAssetHits: Int
        get() = viewerAssetRequestCount.get()

    val pbrMaterialFetchCount: Int
        get() = viewerAssetRequestCount.get()

    val pbrMaterialNotFoundCount: Int
        get() = materialNotFoundCount.get()

    val renderMaterialsHits: Int
        get() = renderMaterialsRequestCount.get()

    val legacyMaterialFetchCount: Int
        get() = renderMaterialsRequestCount.get()

    val seedRequestCount: Int
        get() = seedRequestCounter.get()

    internal fun teleportRouteDiagnostics(): Map<String, Int> = mapOf(
        "mapNameReceived" to mapNameRequests.get(),
        "mapNameExact" to mapNameExactMatches.get(),
        "mapNamePartial" to mapNamePartialMatches.get(),
        "mapNameMiss" to mapNameMisses.get(),
        "locationReceived" to teleportLocationRequests.get(),
        "locationKnown" to teleportKnownTargets.get(),
        "locationUnknownFallback" to teleportUnknownTargets.get(),
    )

    val completedTeleportCount: Int
        get() = completedTeleportCounter.get()

    val completedRegionCrossingCount: Int
        get() = completedRegionCrossingCounter.get()

    val childPrewarmCount: Int
        get() = childPrewarmCounter.get()

    fun regionUdpPort(regionIndex: Int): Int = regionUdpSockets[regionIndex].localPort

    fun useCircuitCodeCountForRegion(regionIndex: Int): Int = useCircuitCodeByRegion[regionIndex]?.get() ?: 0

    fun isChildCircuitPrewarmed(regionIndex: Int): Boolean = regionIndex in childPrewarmedRegions

    fun enableNeighbourSimulator(
        targetRegionIndex: Int,
        sourceRegionIndex: Int = activeRegionIndex,
    ) {
        val target = regions[targetRegionIndex]
        val ipBytes = InetAddress.getByName(advertisedHost).address
        eventQueue.enqueue(
            regionIndex = sourceRegionIndex,
            event = CanonicalLoopbackEventQueue.enableSimulatorEvent(
                ipBytes = ipBytes,
                port = regionUdpPort(targetRegionIndex),
                regionHandle = target.regionHandle,
                circuitCode = circuitCode,
            ),
        )
    }

    fun waitForChildCircuitPrewarm(
        regionIndex: Int,
        timeoutMs: Long = DEFAULT_TELEPORT_TRANSITION_TIMEOUT_MS,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(0L)
        while (true) {
            if (isChildCircuitPrewarmed(regionIndex)) return true
            if (System.currentTimeMillis() >= deadline) return false
            try {
                Thread.sleep(25L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
    }

    fun triggerRegionCrossing(
        targetRegionIndex: Int,
        sourceRegionIndex: Int = activeRegionIndex,
        position: Vec3 = Vec3(4f, 128f, 26f),
        lookAt: Vec3 = Vec3(1f, 0f, 0f),
    ) {
        pendingRegionCrossingTarget.set(targetRegionIndex)
        val ipBytes = InetAddress.getByName(advertisedHost).address
        val seedUrl = "http://$advertisedHost:${httpServer.localPort}/seed?region=$targetRegionIndex"
        eventQueue.enqueue(
            regionIndex = sourceRegionIndex,
            event = CanonicalLoopbackEventQueue.crossedRegionEvent(
                ipBytes = ipBytes,
                port = regionUdpPort(targetRegionIndex),
                seedCapability = seedUrl,
                position = position,
                lookAt = lookAt,
            ),
        )
    }

    fun waitForRegionCrossingTransition(
        expectedRegionIndex: Int,
        minSeedCount: Int,
        minCompletedCrossings: Int,
        timeoutMs: Long = DEFAULT_TELEPORT_TRANSITION_TIMEOUT_MS,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(0L)
        while (true) {
            val transitioned = activeRegionIndex == expectedRegionIndex &&
                seedRequestCounter.get() >= minSeedCount &&
                completedRegionCrossingCounter.get() >= minCompletedCrossings &&
                textureFetchCountForRegion(expectedRegionIndex) > 0 &&
                meshFetchCountForRegion(expectedRegionIndex) > 0
            if (transitioned) return true
            if (System.currentTimeMillis() >= deadline) return false
            try {
                Thread.sleep(50L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
    }

    val textureHits: Int
        get() = textureRequestCount.get()

    val environmentTextureHits: Int
        get() = environmentTextureRequestCount.get()

    val meshHits: Int
        get() = meshRequestCount.get()

    val totalAssetFetchCount: Int
        get() = textureRequestCount.get() +
            meshRequestCount.get() +
            viewerAssetRequestCount.get() +
            renderMaterialsRequestCount.get()

    fun textureFetchCountForRegion(regionIndex: Int): Int = textureHitsByRegion[regionIndex]?.get() ?: 0

    fun meshFetchCountForRegion(regionIndex: Int): Int = meshHitsByRegion[regionIndex]?.get() ?: 0

    fun pbrMaterialFetchCountForRegion(regionIndex: Int): Int = pbrMaterialHitsByRegion[regionIndex]?.get() ?: 0

    fun legacyMaterialFetchCountForRegion(regionIndex: Int): Int = legacyMaterialHitsByRegion[regionIndex]?.get() ?: 0

    fun assetFetchCountForRegion(regionIndex: Int): Int = textureFetchCountForRegion(regionIndex) +
        meshFetchCountForRegion(regionIndex) +
        pbrMaterialFetchCountForRegion(regionIndex) +
        legacyMaterialFetchCountForRegion(regionIndex)

    fun fetchedTextureDimensionsForRegion(regionIndex: Int): Set<Int> = fetchedTextureDimensionsByRegion[regionIndex]?.toSet().orEmpty()

    fun hasFetchedTextureDimension(dimension: Int): Boolean = fetchedTextureDimensionsByRegion.values.any { dimension in it }

    fun beginRegionRezWindow(regionIndex: Int, startNanos: Long = System.nanoTime()) {
        rezWindowStartNanosByRegion.computeIfAbsent(regionIndex) { AtomicLong(startNanos) }.set(startNanos)
        rez90TimestampNanosByRegion.computeIfAbsent(regionIndex) { AtomicLong(UNSET_TIMESTAMP_NANOS) }.set(UNSET_TIMESTAMP_NANOS)
        rez100TimestampNanosByRegion.computeIfAbsent(regionIndex) { AtomicLong(UNSET_TIMESTAMP_NANOS) }.set(UNSET_TIMESTAMP_NANOS)
        fetchedUniqueTexturesByRegion[regionIndex]?.clear()
        fetchedUniqueMeshesByRegion[regionIndex]?.clear()
        fetchedUniquePbrMaterialsByRegion[regionIndex]?.clear()
        fetchedUniqueLegacyMaterialsByRegion[regionIndex]?.clear()
        emitSceneRezWindowStartTrace()
    }

    fun regionRezSnapshot(regionIndex: Int): RegionRezConvergenceSnapshot {
        val expected = expectedAssetsByRegion[regionIndex]
            ?: CanonicalRegionExpectedAssets(emptySet(), emptySet(), emptySet(), emptySet())
        val startNanos = rezWindowStartNanosByRegion[regionIndex]?.get() ?: System.nanoTime()
        val rez90 = rez90TimestampNanosByRegion[regionIndex]?.get()?.takeIf { it >= 0L }
        val rez100 = rez100TimestampNanosByRegion[regionIndex]?.get()?.takeIf { it >= 0L }
        return RegionRezConvergenceSnapshot(
            regionIndex = regionIndex,
            expectedTotalAssets = expected.totalCount,
            fetchedUniqueTextures = fetchedUniqueTexturesByRegion[regionIndex]?.size ?: 0,
            expectedTextures = expected.textureIds.size,
            fetchedUniqueMeshes = fetchedUniqueMeshesByRegion[regionIndex]?.size ?: 0,
            expectedMeshes = expected.meshIds.size,
            fetchedUniquePbrMaterials = fetchedUniquePbrMaterialsByRegion[regionIndex]?.size ?: 0,
            expectedPbrMaterials = expected.pbrMaterialIds.size,
            fetchedUniqueLegacyMaterials = fetchedUniqueLegacyMaterialsByRegion[regionIndex]?.size ?: 0,
            expectedLegacyMaterials = expected.legacyMaterialIds.size,
            windowStartNanos = startNanos,
            rez90TimestampNanos = rez90,
            rez100TimestampNanos = rez100,
        )
    }

    fun waitForRegionConvergence(
        regionIndex: Int,
        minFraction: Double = 1.0,
        timeoutMs: Long = DEFAULT_TELEPORT_TRANSITION_TIMEOUT_MS,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(0L)
        while (true) {
            val snap = regionRezSnapshot(regionIndex)
            if (snap.convergenceFraction >= minFraction) return true
            if (System.currentTimeMillis() >= deadline) return false
            try {
                Thread.sleep(50L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
    }

    val distinctRegionsWithTextureFetches: Set<Int>
        get() = textureHitsByRegion.entries
            .filter { it.value.get() > 0 }
            .mapTo(LinkedHashSet()) { it.key }

    val distinctRegionsWithMeshFetches: Set<Int>
        get() = meshHitsByRegion.entries
            .filter { it.value.get() > 0 }
            .mapTo(LinkedHashSet()) { it.key }

    val distinctTextureRegionsCount: Int
        get() = distinctRegionsWithTextureFetches.size

    val distinctMeshRegionsCount: Int
        get() = distinctRegionsWithMeshFetches.size

    fun waitForRegionTransition(
        expectedRegionIndex: Int,
        minSeedCount: Int,
        minCompletedTeleports: Int,
        timeoutMs: Long = DEFAULT_TELEPORT_TRANSITION_TIMEOUT_MS,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(0L)
        while (true) {
            val transitioned = activeRegionIndex == expectedRegionIndex &&
                seedRequestCounter.get() >= minSeedCount &&
                completedTeleportCounter.get() >= minCompletedTeleports &&
                textureFetchCountForRegion(expectedRegionIndex) > 0 &&
                meshFetchCountForRegion(expectedRegionIndex) > 0
            if (transitioned) return true
            if (System.currentTimeMillis() >= deadline) return false
            try {
                Thread.sleep(50L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
    }

    /**
     * Confirms warm-cache login arrival via seed capability and `CompleteAgentMovement`
     * without blocking on repeat HTTP texture or mesh fetches.
     */
    fun waitForWarmLoginArrival(
        expectedRegionIndex: Int = 0,
        minSeedCount: Int = 1,
        minScenarioGeneration: Int = 1,
        timeoutMs: Long = DEFAULT_TELEPORT_TRANSITION_TIMEOUT_MS,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(0L)
        while (true) {
            val arrived = activeRegionIndex == expectedRegionIndex &&
                seedRequestCounter.get() >= minSeedCount &&
                scenarioGeneration.get() >= minScenarioGeneration
            if (arrived) return true
            if (System.currentTimeMillis() >= deadline) return false
            try {
                Thread.sleep(50L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
    }

    /**
     * Confirms warm-cache teleport arrival via seed capability and teleport completion
     * without blocking on repeat HTTP texture or mesh fetches.
     */
    fun waitForWarmRegionTransition(
        expectedRegionIndex: Int,
        minSeedCount: Int,
        minCompletedTeleports: Int,
        timeoutMs: Long = DEFAULT_TELEPORT_TRANSITION_TIMEOUT_MS,
    ): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(0L)
        while (true) {
            val transitioned = activeRegionIndex == expectedRegionIndex &&
                seedRequestCounter.get() >= minSeedCount &&
                completedTeleportCounter.get() >= minCompletedTeleports
            if (transitioned) return true
            if (System.currentTimeMillis() >= deadline) return false
            try {
                Thread.sleep(50L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
    }

    val notFoundResponseCount: Int
        get() = httpNotFoundCount.get()

    val avatarAnimationPacketsSent: Int
        get() = avatarAnimationPacketCount.get()

    val avatarAppearancePacketsSent: Int
        get() = avatarAppearancePacketCount.get()

    val animeshObjectsSent: Int
        get() = animeshObjectCount.get()

    val particleObjectsSent: Int
        get() = particleObjectCount.get()

    val terseUpdatePacketsSent: Int
        get() = terseUpdatePacketCount.get()

    fun textureDimensionFor(id: UUID): Int? = engine.textureDimensionFor(id)

    fun diagnosticSummary(): String = "server(running=$running, loginUrl=$loginUrl, " +
        "manifestVersion=$manifestVersion, tier=${tierSpec.id}, executionMode=$executionMode, " +
        "httpLogin=${loginRequestCount.get()}, httpSeed=${seedRequestCounter.get()}, " +
        "teleports=${completedTeleportCounter.get()}, crossings=${completedRegionCrossingCounter.get()}, " +
        "childPrewarms=${childPrewarmCounter.get()}, activeRegion=$activeRegionIndex, " +
        "tex=${textureRequestCount.get()}, envTex=${environmentTextureRequestCount.get()}, mesh=${meshRequestCount.get()}, " +
        "distinctTexRegions=$distinctTextureRegionsCount, distinctMeshRegions=$distinctMeshRegionsCount, " +
        "viewerAsset=${viewerAssetRequestCount.get()}, material404=${materialNotFoundCount.get()}, " +
        "renderMaterials=${renderMaterialsRequestCount.get()}, http404=${httpNotFoundCount.get()}, " +
        "http404Categories=${httpNotFoundDiagnostics()}, " +
        "avatarAnim=${avatarAnimationPacketCount.get()}, avatarApp=${avatarAppearancePacketCount.get()}, " +
        "animesh=${animeshObjectCount.get()}, particles=${particleObjectCount.get()}, " +
        "terse=${terseUpdatePacketCount.get()}, udpRx=${udpPacketsReceived.get()})"

    val activeRegion: CanonicalLoopbackRegion
        get() = regions[activeRegionIndex.coerceIn(0, regions.lastIndex)]

    fun start(): BenchmarkWorkloadServer {
        httpServer = ServerSocket()
        httpServer.reuseAddress = true
        httpServer.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
        regionUdpSockets = regions.map {
            DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply {
                soTimeout = 200
            }
        }
        running = true
        Thread(::httpAcceptLoop, "bench-grid-http").apply {
            isDaemon = true
            start()
        }
        regions.forEachIndexed { idx, _ ->
            Thread({ udpLoop(idx, regionUdpSockets[idx]) }, "bench-grid-udp-$idx").apply {
                isDaemon = true
                start()
            }
        }
        return this
    }

    private fun httpAcceptLoop() {
        while (running) {
            val socket = try {
                httpServer.accept()
            } catch (_: IOException) {
                if (!running) return
                continue
            }
            val _ = runCatching {
                httpExecutor.execute { handleHttpClient(socket) }
            }
        }
    }

    private fun handleHttpClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 10_000
            val input = BufferedInputStream(s.getInputStream())
            val requestLine = readAsciiLine(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) return
            val fullTarget = parts[1]
            var contentLength = 0
            while (true) {
                val header = readAsciiLine(input) ?: break
                if (header.isEmpty()) break
                val colon = header.indexOf(':')
                if (colon > 0 && header.substring(0, colon).equals("Content-Length", ignoreCase = true)) {
                    contentLength = header.substring(colon + 1).trim().toIntOrNull() ?: 0
                }
            }
            val path = fullTarget.substringBefore('?')
            val query = fullTarget.substringAfter('?', "")
            val requestBody = if (contentLength > 0) {
                if (path == "/materials") {
                    val captured = ByteArrayOutputStream(contentLength.coerceAtMost(MAX_CAPTURED_REQUEST_BYTES))
                    val chunk = ByteArray(contentLength.coerceAtMost(8_192))
                    var remaining = contentLength
                    while (remaining > 0) {
                        val read = input.read(chunk, 0, remaining.coerceAtMost(chunk.size))
                        if (read <= 0) break
                        if (captured.size() < MAX_CAPTURED_REQUEST_BYTES) {
                            val keep = minOf(read, MAX_CAPTURED_REQUEST_BYTES - captured.size())
                            captured.write(chunk, 0, keep)
                        }
                        remaining -= read
                    }
                    captured.toByteArray()
                } else {
                    val discard = ByteArray(contentLength.coerceAtMost(65_536))
                    var remaining = contentLength
                    while (remaining > 0) {
                        val read = input.read(discard, 0, remaining.coerceAtMost(discard.size))
                        if (read <= 0) break
                        remaining -= read
                    }
                    ByteArray(0)
                }
            } else {
                ByteArray(0)
            }
            when (path) {
                "/login" -> {
                    val _ = loginRequestCount.incrementAndGet()
                    writeHttpResponse(s, 200, "text/xml", loginResponseXml().toByteArray(Charsets.UTF_8))
                }

                "/seed" -> {
                    val _ = seedRequestCounter.incrementAndGet()
                    val regionParam = query.substringAfter("region=", "").substringBefore('&').toIntOrNull()
                    val eqSuffix = if (regionParam != null) "?region=$regionParam" else ""
                    val base = "http://$advertisedHost:${httpServer.localPort}"
                    val caps = mapOf(
                        "EventQueueGet" to "$base/eq$eqSuffix",
                        "GetTexture" to "$base/tex",
                        "GetMesh2" to "$base/mesh",
                        "ExtEnvironment" to "$base/env",
                        "ViewerAsset" to "$base/asset",
                        "RenderMaterials" to "$base/materials",
                    )
                    writeHttpResponse(s, 200, "application/llsd+xml", Llsd.toXml(caps).toByteArray(Charsets.UTF_8))
                }

                "/eq" -> {
                    val eqRegion = query.substringAfter("region=", "").substringBefore('&').toIntOrNull()
                        ?: activeRegionIndex
                    val pollCount = eqPollsByRegion.computeIfAbsent(eqRegion) { AtomicInteger(0) }.getAndIncrement()
                    val waitMs = if (pollCount > 0) 2500L else 0L
                    val events = eventQueue.pollEvents(eqRegion, waitTimeoutMs = waitMs)
                    val body = CanonicalLoopbackEventQueue.encodeEventQueueResponse(pollCount + 1, events)
                    writeHttpResponse(s, 200, "application/llsd+xml", body)
                }

                "/env" -> {
                    val body = mapOf(
                        "environment" to mapOf(
                            "day_length" to 14400,
                            "day_offset" to 0,
                            "day_cycle" to mapOf(
                                "tracks" to listOf(
                                    listOf(mapOf("key_keyframe" to 0.0, "key_name" to "w")),
                                    listOf(mapOf("key_keyframe" to 0.0, "key_name" to "s")),
                                ),
                                "frames" to mapOf(
                                    "w" to mapOf("type" to "water", "water_fog_color" to listOf(0.05, 0.2, 0.3), "water_fog_density" to 2.0),
                                    "s" to mapOf(
                                        "type" to "sky",
                                        "sunlight_color" to listOf(0.73, 0.78, 0.9),
                                        "sun_rotation" to listOf(0.0, -0.5, 0.0, 0.8660254),
                                    ),
                                ),
                            ),
                        ),
                    )
                    writeHttpResponse(s, 200, "application/llsd+xml", Llsd.toXml(body).toByteArray(Charsets.UTF_8))
                }

                "/tex" -> {
                    val idStr = queryParam(query, "texture_id")
                    val uuid = idStr?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                    val payload = uuid?.let(::resolveTexturePayload)
                    if (payload == null) {
                        recordHttpNotFound("tex", uuid, idStr != null)
                        writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                    } else {
                        writeHttpResponse(s, 200, "image/x-j2c", payload)
                    }
                }

                "/mesh" -> {
                    val idStr = queryParam(query, "mesh_id")
                    val uuid = idStr?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                    val payload = uuid?.let { engine.resolveMeshPayload(it) }
                    if (uuid != null && payload != null) {
                        recordMeshFetch(uuid)
                        writeHttpResponse(s, 200, "application/vnd.ll.mesh", payload)
                    } else {
                        recordHttpNotFound("mesh", uuid, idStr != null)
                        writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                    }
                }

                "/asset" -> {
                    val materialId = queryParam(query, "material_id")?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                    val textureId = queryParam(query, "texture_id")?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                    val meshId = queryParam(query, "mesh_id")?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                    when {
                        materialId != null -> {
                            val payload = engine.resolvePbrMaterialPayload(materialId)
                            if (payload != null) {
                                recordPbrMaterialFetch(materialId)
                                writeHttpResponse(s, 200, "application/llsd+binary", payload)
                            } else {
                                val _ = materialNotFoundCount.incrementAndGet()
                                recordHttpNotFound("asset-material", materialId, idPresent = true)
                                writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                            }
                        }

                        textureId != null -> {
                            val payload = resolveTexturePayload(textureId)
                            if (payload != null) {
                                writeHttpResponse(s, 200, "image/x-j2c", payload)
                            } else {
                                recordHttpNotFound("asset-texture", textureId, idPresent = true)
                                writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                            }
                        }

                        meshId != null -> {
                            val payload = engine.resolveMeshPayload(meshId)
                            if (payload != null) {
                                recordMeshFetch(meshId)
                                writeHttpResponse(s, 200, "application/vnd.ll.mesh", payload)
                            } else {
                                recordHttpNotFound("asset-mesh", meshId, idPresent = true)
                                writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                            }
                        }

                        else -> {
                            recordHttpNotFound(
                                "asset-unrecognized",
                                idPresent = listOf("material_id", "texture_id", "mesh_id").any { queryParam(query, it) != null },
                            )
                            writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                        }
                    }
                }

                "/materials" -> {
                    val responseBody = engine.buildRenderMaterialsResponse(requestBody)
                    recordLegacyMaterialFetch(requestBody)
                    writeHttpResponse(s, 200, "application/llsd+xml", responseBody)
                }

                else -> {
                    recordHttpNotFound("unhandled-route")
                    writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                }
            }
        }
    }

    private fun resolveTexturePayload(id: UUID): ByteArray? {
        val regionTexture = engine.resolveTexturePayload(id)
        if (regionTexture != null) {
            recordTextureFetch(id)
            return regionTexture
        }
        val payload = BenchmarkEnvironmentTextures.payloadFor(id) ?: return null
        val _ = environmentTextureRequestCount.incrementAndGet()
        return payload
    }

    internal fun httpNotFoundDiagnostics(): Map<String, Int> = httpNotFoundByCategory.mapValues { it.value.get() }.toSortedMap()

    private fun recordHttpNotFound(route: String, id: UUID? = null, idPresent: Boolean = false) {
        val membership = when {
            route == "unhandled-route" -> "not-applicable"
            !idPresent -> "missing-id"
            id == null -> "invalid-id"
            id == FaceAppearance.NULL_ID -> "zero-id"
            id in engine.textureSpecById -> "fixture-texture"
            id in engine.meshPayloadsById -> "fixture-mesh"
            id in engine.pbrMaterialPayloads -> "fixture-material"
            else -> "outside-fixture"
        }
        val _ = httpNotFoundByCategory.computeIfAbsent("$route:$membership") { AtomicInteger(0) }.incrementAndGet()
        val _ = httpNotFoundCount.incrementAndGet()
    }

    private fun recordTextureFetch(id: UUID) {
        val _ = textureRequestCount.incrementAndGet()
        engine.textureRegionFor(id)?.let { regionIdx ->
            val _ = textureHitsByRegion.computeIfAbsent(regionIdx) { AtomicInteger(0) }.incrementAndGet()
            engine.textureDimensionFor(id)?.let { dim ->
                val _ = fetchedTextureDimensionsByRegion.computeIfAbsent(regionIdx) { ConcurrentHashMap.newKeySet() }.add(dim)
            }
            val expected = expectedAssetsByRegion[regionIdx]
            if (expected != null && id in expected.textureIds) {
                val _ = fetchedUniqueTexturesByRegion.computeIfAbsent(regionIdx) { ConcurrentHashMap.newKeySet() }.add(id)
                evaluateRegionConvergence(regionIdx)
            }
        }
    }

    private fun recordMeshFetch(id: UUID) {
        val _ = meshRequestCount.incrementAndGet()
        engine.meshRegionFor(id)?.let { regionIdx ->
            val _ = meshHitsByRegion.computeIfAbsent(regionIdx) { AtomicInteger(0) }.incrementAndGet()
            val expected = expectedAssetsByRegion[regionIdx]
            if (expected != null && id in expected.meshIds) {
                val _ = fetchedUniqueMeshesByRegion.computeIfAbsent(regionIdx) { ConcurrentHashMap.newKeySet() }.add(id)
                evaluateRegionConvergence(regionIdx)
            }
        }
    }

    private fun recordPbrMaterialFetch(id: UUID) {
        val _ = viewerAssetRequestCount.incrementAndGet()
        engine.pbrMaterialRegionFor(id)?.let { regionIdx ->
            val _ = pbrMaterialHitsByRegion.computeIfAbsent(regionIdx) { AtomicInteger(0) }.incrementAndGet()
            val expected = expectedAssetsByRegion[regionIdx]
            if (expected != null && id in expected.pbrMaterialIds) {
                val _ = fetchedUniquePbrMaterialsByRegion.computeIfAbsent(regionIdx) { ConcurrentHashMap.newKeySet() }.add(id)
                evaluateRegionConvergence(regionIdx)
            }
        }
    }

    private fun recordLegacyMaterialFetch(requestBody: ByteArray) {
        val _ = renderMaterialsRequestCount.incrementAndGet()
        val requestedIds = CanonicalLoopbackCodec.parseRequestedLegacyMaterialIds(requestBody)
        val affectedRegions = LinkedHashSet<Int>()
        if (requestedIds.isNotEmpty()) {
            for (id in requestedIds) {
                engine.legacyMaterialRegionFor(id)?.let { regionIdx ->
                    val _ = legacyMaterialHitsByRegion.computeIfAbsent(regionIdx) { AtomicInteger(0) }.incrementAndGet()
                    val expected = expectedAssetsByRegion[regionIdx]
                    if (expected != null && id in expected.legacyMaterialIds) {
                        val _ = fetchedUniqueLegacyMaterialsByRegion.computeIfAbsent(regionIdx) { ConcurrentHashMap.newKeySet() }.add(id)
                        val _ = affectedRegions.add(regionIdx)
                    }
                }
            }
        } else {
            val activeIdx = activeRegionIndex
            val _ = legacyMaterialHitsByRegion.computeIfAbsent(activeIdx) { AtomicInteger(0) }.incrementAndGet()
            val expected = expectedAssetsByRegion[activeIdx]
            if (expected != null && expected.legacyMaterialIds.isNotEmpty()) {
                val _ = fetchedUniqueLegacyMaterialsByRegion.computeIfAbsent(activeIdx) { ConcurrentHashMap.newKeySet() }
                    .addAll(expected.legacyMaterialIds)
                val _ = affectedRegions.add(activeIdx)
            }
        }
        for (regionIdx in affectedRegions) {
            evaluateRegionConvergence(regionIdx)
        }
    }

    private fun evaluateRegionConvergence(regionIdx: Int) {
        val expected = expectedAssetsByRegion[regionIdx] ?: return
        val expectedTotal = expected.totalCount
        if (expectedTotal <= 0) return
        val nowNanos = System.nanoTime()
        val _ = rezWindowStartNanosByRegion.putIfAbsent(regionIdx, AtomicLong(nowNanos))
        val fetchedTotal =
            (fetchedUniqueTexturesByRegion[regionIdx]?.size ?: 0) +
                (fetchedUniqueMeshesByRegion[regionIdx]?.size ?: 0) +
                (fetchedUniquePbrMaterialsByRegion[regionIdx]?.size ?: 0) +
                (fetchedUniqueLegacyMaterialsByRegion[regionIdx]?.size ?: 0)
        val threshold90 = ceil(expectedTotal * 0.90).toInt().coerceAtLeast(1)
        if (fetchedTotal >= threshold90) {
            val _ = rez90TimestampNanosByRegion
                .computeIfAbsent(regionIdx) { AtomicLong(UNSET_TIMESTAMP_NANOS) }
                .compareAndSet(UNSET_TIMESTAMP_NANOS, nowNanos)
        }
        if (fetchedTotal >= expectedTotal) {
            val transitioned100 = rez100TimestampNanosByRegion
                .computeIfAbsent(regionIdx) { AtomicLong(UNSET_TIMESTAMP_NANOS) }
                .compareAndSet(UNSET_TIMESTAMP_NANOS, nowNanos)
            if (transitioned100) {
                emitSceneRezConvergedTrace()
            }
        }
    }

    private fun emitSceneRezWindowStartTrace() {
        traceSectionEmitter(SECTION_SCENE_REZ_WINDOW_START)
    }

    private fun emitSceneRezConvergedTrace() {
        traceSectionEmitter(SECTION_SCENE_REZ_CONVERGED)
    }

    private fun writeHttpResponse(socket: Socket, status: Int, contentType: String, body: ByteArray) {
        val reason = if (status == 200) "OK" else "Not Found"
        val header = buildString {
            append("HTTP/1.1 ").append(status).append(' ').append(reason).append("\r\n")
            append("Content-Type: ").append(contentType).append("\r\n")
            append("Content-Length: ").append(body.size).append("\r\n")
            append("Connection: close\r\n\r\n")
        }.toByteArray(Charsets.US_ASCII)
        try {
            val out = socket.getOutputStream()
            out.write(header)
            if (body.isNotEmpty()) out.write(body)
            out.flush()
        } catch (_: IOException) {
        }
    }

    private fun readAsciiLine(input: BufferedInputStream): String? {
        val out = ByteArrayOutputStream(128)
        while (true) {
            val b = input.read()
            if (b < 0) return if (out.size() == 0) null else out.toString(Charsets.US_ASCII.name())
            if (b == '\n'.code) break
            if (b != '\r'.code) out.write(b)
        }
        return out.toString(Charsets.US_ASCII.name())
    }

    private fun loginResponseXml(): String {
        val start = regions.first()
        val regionX = start.gridX * 256
        val regionY = start.gridY * 256
        val invRoot = UUID.fromString("e0e0e0e0-0000-4000-8000-000000000000")
        return """<?xml version="1.0"?><methodResponse><params><param><value><struct>
            <member><name>login</name><value><string>true</string></value></member>
            <member><name>agent_id</name><value><string>$agentId</string></value></member>
            <member><name>session_id</name><value><string>$sessionId</string></value></member>
            <member><name>secure_session_id</name><value><string>${UUID.randomUUID()}</string></value></member>
            <member><name>circuit_code</name><value><i4>$circuitCode</i4></value></member>
            <member><name>sim_ip</name><value><string>$advertisedHost</string></value></member>
            <member><name>sim_port</name><value><i4>${regionUdpPort(0)}</i4></value></member>
            <member><name>seed_capability</name><value><string>http://$advertisedHost:${httpServer.localPort}/seed?region=0</string></value></member>
            <member><name>first_name</name><value><string>Benchmark</string></value></member>
            <member><name>last_name</name><value><string>Resident</string></value></member>
            <member><name>region_x</name><value><i4>$regionX</i4></value></member>
            <member><name>region_y</name><value><i4>$regionY</i4></value></member>
            <member><name>message</name><value><string>Welcome to Linkpoint benchmark workload (${workload.argValue})</string></value></member>
            <member><name>inventory-root</name><value><array><data><value><struct>
              <member><name>folder_id</name><value><string>$invRoot</string></value></member></struct></value></data></array></value></member>
            </struct></value></param></params></methodResponse>"""
    }

    private fun send(socket: DatagramSocket, message: Outgoing, target: SocketAddress? = clientAddress) {
        val dest = target ?: return
        val encoded = PacketCodec.encode(
            sequenceNumber.incrementAndGet(),
            if (message.reliable) PacketFlags.RELIABLE else 0,
            message.id,
            message.body,
        )
        try {
            socket.send(DatagramPacket(encoded, encoded.size, dest))
        } catch (_: IOException) {
        }
    }

    private fun udpLoop(regionIndex: Int, socket: DatagramSocket) {
        val region = regions[regionIndex]
        val buf = ByteArray(2048)
        while (running) {
            val dp = DatagramPacket(buf, buf.size)
            try {
                socket.receive(dp)
                val _ = udpPacketsReceived.incrementAndGet()
                val sender = dp.socketAddress
                clientAddressByRegion[regionIndex] = sender
                val packet = PacketCodec.decode(buf, dp.length)
                if (packet.reliable) {
                    send(socket, Messages.packetAck(listOf(packet.sequence)), sender)
                }
                when (packet.messageId) {
                    Msg.UseCircuitCode -> {
                        val _ = useCircuitCodeByRegion.computeIfAbsent(regionIndex) { AtomicInteger(0) }.incrementAndGet()
                        if (regionIndex != activeRegionIndex) {
                            val _ = childPrewarmedRegions.add(regionIndex)
                            val _ = childPrewarmCounter.incrementAndGet()
                            send(socket, buildRegionHandshakePacket(region), sender)
                        }
                    }

                    Msg.CompleteAgentMovement -> {
                        clientAddress = sender
                        activeRegionIndex = regionIndex
                        if (pendingRegionCrossingTarget.compareAndSet(regionIndex, -1)) {
                            val _ = completedRegionCrossingCounter.incrementAndGet()
                        } else if (pendingTeleportTargetRegion.compareAndSet(regionIndex, -1)) {
                            val _ = completedTeleportCounter.incrementAndGet()
                        }
                        val gen = scenarioGeneration.incrementAndGet()
                        Thread({ streamRegionScene(socket, region, gen, sender) }, "bench-scene-${region.index}").apply {
                            isDaemon = true
                            start()
                        }
                    }

                    Msg.AgentWearablesRequest -> {
                        send(
                            socket,
                            Outgoing(
                                Msg.AgentWearablesUpdate,
                                WireWriter().uuid(agentId).uuid(sessionId).u32(1).u8(0).toByteArray(),
                                false,
                            ),
                            sender,
                        )
                    }

                    Msg.MapNameRequest -> {
                        val _ = mapNameRequests.incrementAndGet()
                        val r = WireReader(packet.body)
                        val _ = r.uuid()
                        val _ = r.uuid()
                        val _ = r.u32()
                        val _ = r.u32()
                        val _ = r.bool()
                        val query = r.str1().trim().lowercase()
                        val matches = engine.regionByLowerName[query]?.let(::listOf)
                            ?: regions.filter { it.name.lowercase().contains(query) }.take(255)
                        val _ = when {
                            query in engine.regionByLowerName -> mapNameExactMatches.incrementAndGet()
                            matches.isNotEmpty() -> mapNamePartialMatches.incrementAndGet()
                            else -> mapNameMisses.incrementAndGet()
                        }
                        val w = WireWriter().uuid(agentId).u32(0L).u8(matches.size)
                        for (matchedRegion in matches) {
                            val _ = w.u16(matchedRegion.gridX)
                                .u16(matchedRegion.gridY)
                                .str1(matchedRegion.name)
                                .u8(13)
                                .u32(0L)
                                .u8(20)
                                .u8(1)
                                .uuid(UUID(0, 0))
                        }
                        send(socket, Outgoing(Msg.MapBlockReply, w.toByteArray(), true), sender)
                    }

                    Msg.TeleportLocationRequest -> {
                        val _ = teleportLocationRequests.incrementAndGet()
                        val r = WireReader(packet.body)
                        val _ = r.uuid()
                        val _ = r.uuid()
                        val handle = r.u64()
                        val knownTarget = engine.regionByHandle[handle]
                        val _ = if (knownTarget != null) teleportKnownTargets.incrementAndGet() else teleportUnknownTargets.incrementAndGet()
                        val target = knownTarget ?: activeRegion
                        activeRegionIndex = target.index
                        pendingTeleportTargetRegion.set(target.index)
                        send(socket, Outgoing(Msg.TeleportStart, WireWriter().u32(0L).toByteArray(), true), sender)
                        send(
                            socket,
                            Outgoing(
                                Msg.TeleportProgress,
                                WireWriter().uuid(agentId).u32(0L).str1("Teleporting to ${target.name}").toByteArray(),
                                true,
                            ),
                            sender,
                        )
                        val ip = InetAddress.getByName(advertisedHost).address
                        val targetPort = regionUdpPort(target.index)
                        val seedUrl = "http://$advertisedHost:${httpServer.localPort}/seed?region=${target.index}"
                        send(
                            socket,
                            Outgoing(
                                Msg.TeleportFinish,
                                WireWriter()
                                    .uuid(agentId)
                                    .u32(0L)
                                    .u8(ip[0].toInt() and 0xFF)
                                    .u8(ip[1].toInt() and 0xFF)
                                    .u8(ip[2].toInt() and 0xFF)
                                    .u8(ip[3].toInt() and 0xFF)
                                    .u8((targetPort ushr 8) and 0xFF)
                                    .u8(targetPort and 0xFF)
                                    .u64(target.regionHandle)
                                    .str2(seedUrl)
                                    .u8(13)
                                    .u32(0L)
                                    .toByteArray(),
                                true,
                            ),
                            sender,
                        )
                    }

                    Msg.StartPingCheck -> {
                        val pingId = WireReader(packet.body).u8()
                        send(socket, Messages.completePingCheck(pingId), sender)
                    }

                    Msg.LogoutRequest -> {
                        send(
                            socket,
                            Outgoing(
                                Msg.LogoutReply,
                                WireWriter().uuid(agentId).uuid(sessionId).u8(1).uuid(UUID(0, 0)).toByteArray(),
                                false,
                            ),
                            sender,
                        )
                    }
                }
            } catch (_: SocketTimeoutException) {
            } catch (_: IOException) {
                if (!running) return
            } catch (_: Exception) {
                if (!running) return
            }
        }
    }

    private fun buildRegionHandshakePacket(region: CanonicalLoopbackRegion): Outgoing {
        val hs = WireWriter()
            .u32(0L)
            .u8(13)
            .str1(region.name)
            .uuid(UUID(2, region.index.toLong() + 1L))
            .bool(false)
            .f32(20f)
            .f32(1f)
            .uuid(UUID(3, region.index.toLong() + 1L))
        repeat(4) { val _ = hs.uuid(UUID(0, 0)) }
        region.terrainTextureIds.forEach { val _ = hs.uuid(it) }
        listOf(16f, 16f, 18f, 18f).forEach { val _ = hs.f32(it) }
        listOf(24f, 24f, 24f, 24f).forEach { val _ = hs.f32(it) }
        return Outgoing(Msg.RegionHandshake, hs.toByteArray(), true)
    }

    private fun streamRegionScene(
        socket: DatagramSocket,
        region: CanonicalLoopbackRegion,
        generation: Int,
        target: SocketAddress,
    ) {
        send(
            socket,
            Outgoing(
                Msg.AgentMovementComplete,
                WireWriter()
                    .uuid(agentId)
                    .uuid(sessionId)
                    .vec3(122f, 122f, 26f)
                    .vec3(1f, 0f, 0f)
                    .u64(region.regionHandle)
                    .u32(0L)
                    .u16(0)
                    .toByteArray(),
                true,
            ),
            target,
        )
        send(socket, buildRegionHandshakePacket(region), target)

        if (generation != scenarioGeneration.get()) return

        val plan = engine.buildRegionScene(region, agentId)
        for (pkt in plan.packets) {
            if (generation != scenarioGeneration.get()) return
            send(socket, pkt, target)
        }
        val _ = animeshObjectCount.addAndGet(plan.animeshObjectCount)
        val _ = particleObjectCount.addAndGet(plan.particleObjectCount)
        val _ = avatarAppearancePacketCount.addAndGet(plan.avatarAppearancePacketCount)
        val _ = avatarAnimationPacketCount.addAndGet(plan.avatarAnimationPacketCount)

        if (plan.dynamicTargets.isNotEmpty()) {
            streamPeriodicTerseUpdates(socket, region, generation, target, plan.dynamicTargets)
        }
    }

    private fun streamPeriodicTerseUpdates(
        socket: DatagramSocket,
        region: CanonicalLoopbackRegion,
        generation: Int,
        target: SocketAddress,
        dynamicTargets: List<CanonicalDynamicMotionTarget>,
    ) {
        var step = 0
        while (running && generation == scenarioGeneration.get()) {
            val packets = engine.encodeTerseUpdateStep(region, dynamicTargets, step)
            for (pkt in packets) {
                if (!running || generation != scenarioGeneration.get()) return
                send(socket, pkt, target)
                val _ = terseUpdatePacketCount.incrementAndGet()
            }
            step += 1
            try {
                Thread.sleep(tierSpec.terseUpdateIntervalMs)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
    }

    override fun close() {
        running = false
        eventQueue.close()
        if (::regionUdpSockets.isInitialized) {
            for (socket in regionUdpSockets) {
                val _ = runCatching { socket.close() }
            }
        }
        val _ = runCatching { httpServer.close() }
        val _ = runCatching { httpExecutor.shutdownNow() }
    }

    companion object {
        internal const val DEFAULT_TEXTURE_DIMENSION: Int = 256
        internal const val HIGH_RES_TEXTURE_DIMENSION: Int = 512
        internal const val DEFAULT_TERSE_UPDATE_INTERVAL_MS: Long = 250L
        internal const val DEFAULT_TELEPORT_TRANSITION_TIMEOUT_MS: Long = 15_000L
        internal const val STATIC_MESH_VARIANTS_PER_REGION: Int = CanonicalLoopbackCodec.STATIC_MESH_VARIANTS_PER_REGION
        internal const val RIGGED_MESH_VARIANTS_PER_REGION: Int = CanonicalLoopbackCodec.RIGGED_MESH_VARIANTS_PER_REGION
        internal const val SCULPT_TYPE_SPHERE: Int = CanonicalLoopbackCodec.SCULPT_TYPE_SPHERE
        private const val MAX_CAPTURED_REQUEST_BYTES: Int = 256 * 1024

        internal val RIGGED_JOINT_SETS: List<List<String>> = CanonicalLoopbackCodec.RIGGED_JOINT_SETS
        internal val STATIC_MULTI_LOD_MESHES: List<ByteArray> = CanonicalLoopbackCodec.STATIC_MULTI_LOD_MESHES
        internal val RIGGED_MULTI_LOD_MESHES: List<ByteArray> = CanonicalLoopbackCodec.RIGGED_MULTI_LOD_MESHES

        private fun queryParam(query: String, key: String): String? {
            if (query.isEmpty()) return null
            val prefix = "$key="
            for (part in query.split('&')) {
                if (part.startsWith(prefix)) {
                    return part.substring(prefix.length).takeIf { it.isNotEmpty() }
                }
            }
            return null
        }

        internal fun encodeSingleTextureEntry(
            textureId: UUID,
            legacyMaterialId: UUID = FaceAppearance.NULL_ID,
        ): ByteArray = CanonicalLoopbackCodec.encodeSingleTextureEntry(textureId, legacyMaterialId)

        internal fun buildBomBakedTextureMap(
            textures: List<UUID>,
            offset: Int = 0,
        ): Map<Int, UUID> = CanonicalLoopbackCodec.buildBomBakedTextureMap(textures, offset)

        internal fun encodeAvatarAnimation(
            avatarId: UUID,
            animationIds: List<UUID>,
            sequenceBase: Int = 1,
        ): ByteArray = CanonicalLoopbackCodec.encodeAvatarAnimation(avatarId, animationIds, sequenceBase)

        internal fun encodeObjectAnimation(
            objectId: UUID,
            animationIds: List<UUID>,
            sequenceBase: Int = 1,
        ): ByteArray = CanonicalLoopbackCodec.encodeObjectAnimation(objectId, animationIds, sequenceBase)

        internal fun buildBomWearables(
            textures: List<UUID>,
            ownerId: UUID,
            offset: Int = 0,
        ): List<LLWearable> = CanonicalLoopbackCodec.buildBomWearables(textures, ownerId, offset)

        internal fun buildBomVisualParams(
            textures: List<UUID>,
            ownerId: UUID,
            offset: Int = 0,
        ): ByteArray = CanonicalLoopbackCodec.buildBomVisualParams(textures, ownerId, offset)

        internal fun encodeAvatarAppearance(
            avatarId: UUID,
            bakedTextures: Map<Int, UUID>,
            defaultTextureId: UUID,
            visualParams: ByteArray = ByteArray(0),
        ): ByteArray = CanonicalLoopbackCodec.encodeAvatarAppearance(avatarId, bakedTextures, defaultTextureId, visualParams)

        internal fun encodeParticleBlock(textureId: UUID): ByteArray = CanonicalLoopbackCodec.encodeParticleBlock(textureId)

        internal fun encodeImprovedTerseObjectUpdate(
            regionHandle: Long,
            localId: Long,
            position: Vec3,
            velocity: Vec3,
            rotation: Quat,
            isAvatar: Boolean,
            state: Int = 0,
        ): ByteArray = CanonicalLoopbackCodec.encodeImprovedTerseObjectUpdate(
            regionHandle = regionHandle,
            localId = localId,
            position = position,
            velocity = velocity,
            rotation = rotation,
            isAvatar = isAvatar,
            state = state,
        )

        internal fun encodeFullObjectUpdate(
            localId: Long,
            fullId: UUID,
            pcode: Int,
            position: Vec3,
            scale: Vec3,
            textureEntry: ByteArray,
            meshAssetId: UUID?,
            pbrMaterialId: UUID?,
            state: Int = 0,
            parentId: Long = 0L,
            isAnimesh: Boolean = false,
            particleBlock: ByteArray = ByteArray(0),
            sculptAssetId: UUID? = null,
            sculptType: Int = SCULPT_TYPE_SPHERE,
        ): ByteArray = CanonicalLoopbackCodec.encodeFullObjectUpdate(
            localId = localId,
            fullId = fullId,
            pcode = pcode,
            position = position,
            scale = scale,
            textureEntry = textureEntry,
            meshAssetId = meshAssetId,
            pbrMaterialId = pbrMaterialId,
            state = state,
            parentId = parentId,
            isAnimesh = isAnimesh,
            particleBlock = particleBlock,
            sculptAssetId = sculptAssetId,
            sculptType = sculptType,
        )

        internal fun buildMultiLodStaticLlMesh(variant: Int): ByteArray = CanonicalLoopbackCodec.buildMultiLodStaticLlMesh(variant)

        internal fun buildMultiLodRiggedLlMesh(
            variant: Int = 0,
            jointNames: List<String> = RIGGED_JOINT_SETS.first(),
        ): ByteArray = CanonicalLoopbackCodec.buildMultiLodRiggedLlMesh(variant, jointNames)

        private const val UNSET_TIMESTAMP_NANOS = -1L
        internal const val SECTION_SCENE_REZ_WINDOW_START = "Linkpoint.SceneRezWindowStart"
        internal const val SECTION_SCENE_REZ_CONVERGED = "Linkpoint.SceneRezConverged"

        private fun emitAndroidTraceSection(sectionName: String) {
            val _ = runCatching {
                Trace.beginSection(sectionName)
                Trace.endSection()
            }
        }
    }
}
