package app.linkpoint.macrobenchmark

import app.linkpoint.core.benchmark.CanonicalWorkloadTier
import app.linkpoint.core.benchmark.CanonicalWorkloads
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.ExtendedMeshFlags
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LLWearable
import app.linkpoint.core.scene.LegacyAlphaMode
import app.linkpoint.core.scene.LegacyMaterialCodec
import app.linkpoint.core.scene.PARAMS_RENDER_MATERIAL
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import app.linkpoint.core.scene.renderMaterialPayload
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
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Android-compatible loopback multi-region workload server for `:macrobenchmark`.
 *
 * Mirrors the deterministic canonical workload profiles from `OarWorkloadProfile.CANONICAL`
 * (`sparse-baseline`, `dense-pbr`, `crowded-avatars`, `teleport-churn`) and the loopback
 * HTTP + UDP protocol from `AndroidLoopbackMultiRegionGrid` so `FrameTimingBenchmark` can
 * benchmark both Filament and OpenGL ES across realistic multi-tier scenes without external
 * network dependencies.
 */
internal class BenchmarkWorkloadServer(
    val workload: BenchmarkWorkload,
    textureDimension: Int? = null,
    highResTextureDimension: Int? = null,
    private val advertisedHost: String = "127.0.0.1",
) : AutoCloseable {

    data class WorkloadRegion(
        val index: Int,
        val name: String,
        val gridX: Int,
        val gridY: Int,
        val primTextureIds: List<UUID>,
        val terrainTextureIds: List<UUID>,
        val staticMeshAssetIds: List<UUID>,
        val riggedMeshAssetIds: List<UUID>,
        val pbrMaterialIds: List<UUID>,
        val legacyMaterialIds: List<UUID>,
        val sculptTextureId: UUID? = null,
    ) {
        val meshAssetId: UUID
            get() = staticMeshAssetIds.first()

        val avatarMeshAssetId: UUID
            get() = riggedMeshAssetIds.first()

        val regionHandle: Long
            get() = ((gridX.toLong() * 256L) shl 32) or (gridY.toLong() * 256L)
    }

    private data class TextureSpec(
        val seed: Int,
        val dimension: Int,
    )

    val tierSpec: CanonicalWorkloadTier = CanonicalWorkloads.tierById(
        when (workload) {
            BenchmarkWorkload.LOCAL,
            BenchmarkWorkload.SPARSE_BASELINE,
            -> CanonicalWorkloads.SPARSE_BASELINE_ID

            BenchmarkWorkload.DENSE_PBR -> CanonicalWorkloads.DENSE_PBR_ID

            BenchmarkWorkload.CROWDED_AVATARS -> CanonicalWorkloads.CROWDED_AVATARS_ID

            BenchmarkWorkload.TELEPORT_CHURN -> CanonicalWorkloads.TELEPORT_CHURN_ID
        },
    )

    val manifestVersion: Int = CanonicalWorkloads.manifest.schemaVersion
    val executionMode: String = CanonicalWorkloads.EXECUTION_MODE_ANDROID_DEVICE_FRAME_TIMING

    private val textureDimension: Int = textureDimension ?: tierSpec.baseTextureDimension
    private val highResTextureDimension: Int =
        highResTextureDimension ?: maxOf(this.textureDimension * 2, tierSpec.highResTextureDimension)

    val agentId: UUID = UUID.fromString("11111111-2222-3333-4444-555555555555")
    val sessionId: UUID = UUID.fromString("66666666-7777-8888-9999-000000000000")
    val circuitCode: Int = 424242

    // A benchmark case has its own local server but the viewer's disk cache persists
    // across process restarts. Never alias another case's synthetic asset UUIDs.
    private val assetNamespace = UUID.randomUUID()

    private fun assetId(prefix: Long, regionIndex: Int, slot: Int): UUID = UUID.nameUUIDFromBytes(
        "$assetNamespace:${regionUuid(prefix, regionIndex, slot)}".toByteArray(Charsets.UTF_8),
    )

    val regions: List<WorkloadRegion> = List(tierSpec.regionCount) { idx ->
        WorkloadRegion(
            index = idx,
            name = "Bench ${workload.argValue} %02d".format(idx),
            gridX = 1000 + idx,
            gridY = 1001,
            primTextureIds = List(tierSpec.textureBudgetPerRegion) { slot ->
                assetId(0xB0B0B0B0L, idx, slot + 1)
            },
            terrainTextureIds = List(4) { slot ->
                assetId(0xB0B0B0B1L, idx, slot + 1)
            },
            staticMeshAssetIds = List(maxOf(1, tierSpec.staticMeshVariantCount)) { slot ->
                assetId(0xB1B1B1B1L, idx, slot + 1)
            },
            riggedMeshAssetIds = List(maxOf(1, tierSpec.riggedMeshVariantCount)) { slot ->
                assetId(0xB1B1B1B2L, idx, slot + 1)
            },
            pbrMaterialIds = List(tierSpec.pbrMaterialCount) { slot ->
                assetId(0xB2B2B2B2L, idx, slot + 1)
            },
            legacyMaterialIds = List(4) { slot ->
                assetId(0xB3B3B3B3L, idx, slot + 1)
            },
            sculptTextureId = if (tierSpec.sculptCount > 0) {
                assetId(0xB4B4B4B4L, idx, 1)
            } else {
                null
            },
        )
    }

    private val regionByHandle: Map<Long, WorkloadRegion> = regions.associateBy { it.regionHandle }
    private val regionByLowerName: Map<String, WorkloadRegion> = regions.associateBy { it.name.lowercase() }
    private val textureSpecById: Map<UUID, TextureSpec> = buildMap {
        for (region in regions) {
            region.primTextureIds.forEachIndexed { slot, id ->
                val dim = if (slot % 2 == 0) this@BenchmarkWorkloadServer.textureDimension else this@BenchmarkWorkloadServer.highResTextureDimension
                put(id, TextureSpec(seed = region.index * 37 + slot + 1, dimension = dim))
            }
            region.terrainTextureIds.forEachIndexed { slot, id ->
                put(id, TextureSpec(seed = region.index * 37 + slot + 19, dimension = this@BenchmarkWorkloadServer.textureDimension))
            }
            region.sculptTextureId?.let { id ->
                put(id, TextureSpec(seed = region.index * 37 + 99, dimension = this@BenchmarkWorkloadServer.textureDimension))
            }
        }
    }
    private val textureRegionById: Map<UUID, Int> = buildMap {
        for (region in regions) {
            for (id in region.primTextureIds) {
                put(id, region.index)
            }
            for (id in region.terrainTextureIds) {
                put(id, region.index)
            }
            region.sculptTextureId?.let { id ->
                put(id, region.index)
            }
        }
    }
    private val meshPayloadsById: Map<UUID, ByteArray> = buildMap {
        for (region in regions) {
            region.staticMeshAssetIds.forEachIndexed { slot, id ->
                put(id, STATIC_MULTI_LOD_MESHES[slot % STATIC_MULTI_LOD_MESHES.size])
            }
            region.riggedMeshAssetIds.forEachIndexed { slot, id ->
                put(id, RIGGED_MULTI_LOD_MESHES[slot % RIGGED_MULTI_LOD_MESHES.size])
            }
        }
    }
    private val meshRegionById: Map<UUID, Int> = buildMap {
        for (region in regions) {
            for (id in region.staticMeshAssetIds) {
                put(id, region.index)
            }
            for (id in region.riggedMeshAssetIds) {
                put(id, region.index)
            }
        }
    }
    private val pbrMaterialPayloads: Map<UUID, ByteArray> = buildMap {
        for (region in regions) {
            val tex = region.primTextureIds
            region.pbrMaterialIds.forEachIndexed { slot, matId ->
                val baseTex = tex[slot % tex.size]
                val normalTex = tex[(slot + 1) % tex.size]
                val mrTex = tex[(slot + 2) % tex.size]
                val style = slot % 4
                val emissiveTex = if (style == 3) tex[(slot + 3) % tex.size] else null
                val textures = buildMap {
                    put(TextureSlot.BASE_COLOR, baseTex)
                    put(TextureSlot.NORMAL, normalTex)
                    put(TextureSlot.METALLIC_ROUGHNESS, mrTex)
                    put(TextureSlot.OCCLUSION, mrTex)
                    if (emissiveTex != null) {
                        put(TextureSlot.EMISSIVE, emissiveTex)
                    }
                }
                val gltf = GltfMaterial(
                    baseColor = floatArrayOf(
                        0.75f + (slot % 2) * 0.2f,
                        0.68f + ((slot + 1) % 3) * 0.1f,
                        0.62f + (slot % 3) * 0.12f,
                        1.0f,
                    ),
                    metallicFactor = if (slot % 2 == 0) 0.15f else 0.85f,
                    roughnessFactor = (0.25f + style * 0.18f).coerceIn(0.05f, 1.0f),
                    emissive = if (emissiveTex != null) floatArrayOf(0.25f, 0.35f, 0.55f) else floatArrayOf(0f, 0f, 0f),
                    alphaMode = if (style == 2) AlphaMode.MASK else AlphaMode.OPAQUE,
                    alphaCutoff = 0.5f,
                    doubleSided = style == 2,
                    textures = textures,
                    normalScale = 1.0f,
                    occlusionStrength = 0.85f,
                    clearcoatFactor = when (style) {
                        0 -> 0.85f
                        2 -> 0.5f
                        else -> 0f
                    },
                    clearcoatRoughnessFactor = when (style) {
                        0 -> 0.15f
                        2 -> 0.25f
                        else -> 0f
                    },
                    sheenColorFactor = if (style == 1) floatArrayOf(0.8f, 0.72f, 0.65f) else floatArrayOf(0f, 0f, 0f),
                    sheenRoughnessFactor = if (style == 1) 0.45f else 0f,
                    unlit = style == 3,
                )
                val envelope = mapOf(
                    "version" to "1.1",
                    "type" to GltfMaterial.ASSET_TYPE,
                    "data" to gltf.toGltfJson(),
                )
                put(matId, LlsdBinary.encode(envelope))
            }
        }
    }
    private val legacyMaterialMaps: Map<UUID, Map<String, Any>> = buildMap {
        for (region in regions) {
            val tex = region.primTextureIds
            region.legacyMaterialIds.forEachIndexed { slot, matId ->
                val normTex = tex[(slot + 1) % tex.size]
                val specTex = tex[(slot + 2) % tex.size]
                val alphaMode = when (slot) {
                    1 -> LegacyAlphaMode.MASK
                    2 -> LegacyAlphaMode.BLEND
                    else -> LegacyAlphaMode.NONE
                }
                put(
                    matId,
                    mapOf(
                        "DiffuseAlphaMode" to alphaMode.wireValue,
                        "AlphaMaskCutoff" to if (alphaMode == LegacyAlphaMode.MASK) 128 else 0,
                        "NormMap" to normTex,
                        "SpecMap" to specTex,
                        "SpecColor" to listOf(220, 230, 255, 255),
                        "SpecExp" to (64 + slot * 32).coerceAtMost(255),
                        "EnvIntensity" to (24 + slot * 20).coerceAtMost(255),
                    ),
                )
            }
        }
    }
    private lateinit var httpServer: ServerSocket
    private lateinit var udpSocket: DatagramSocket
    private val httpExecutor = Executors.newCachedThreadPool()

    @Volatile private var running: Boolean = false

    @Volatile private var clientAddress: SocketAddress? = null

    @Volatile private var activeRegionIndex: Int = 0
    private val sequenceNumber = AtomicInteger(0)
    private val scenarioGeneration = AtomicInteger(0)
    private val eqPollsByRegion = ConcurrentHashMap<Int, AtomicInteger>()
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

    val textureHits: Int
        get() = textureRequestCount.get()

    val environmentTextureHits: Int
        get() = environmentTextureRequestCount.get()

    val meshHits: Int
        get() = meshRequestCount.get()

    fun textureFetchCountForRegion(regionIndex: Int): Int = textureHitsByRegion[regionIndex]?.get() ?: 0

    fun meshFetchCountForRegion(regionIndex: Int): Int = meshHitsByRegion[regionIndex]?.get() ?: 0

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

    fun textureDimensionFor(id: UUID): Int? = textureSpecById[id]?.dimension

    fun diagnosticSummary(): String = "server(running=$running, loginUrl=$loginUrl, " +
        "manifestVersion=$manifestVersion, tier=${tierSpec.id}, executionMode=$executionMode, " +
        "httpLogin=${loginRequestCount.get()}, httpSeed=${seedRequestCounter.get()}, " +
        "teleports=${completedTeleportCounter.get()}, activeRegion=$activeRegionIndex, " +
        "tex=${textureRequestCount.get()}, envTex=${environmentTextureRequestCount.get()}, mesh=${meshRequestCount.get()}, " +
        "distinctTexRegions=$distinctTextureRegionsCount, distinctMeshRegions=$distinctMeshRegionsCount, " +
        "viewerAsset=${viewerAssetRequestCount.get()}, material404=${materialNotFoundCount.get()}, " +
        "renderMaterials=${renderMaterialsRequestCount.get()}, http404=${httpNotFoundCount.get()}, " +
        "http404Categories=${httpNotFoundDiagnostics()}, " +
        "avatarAnim=${avatarAnimationPacketCount.get()}, avatarApp=${avatarAppearancePacketCount.get()}, " +
        "animesh=${animeshObjectCount.get()}, particles=${particleObjectCount.get()}, " +
        "terse=${terseUpdatePacketCount.get()}, udpRx=${udpPacketsReceived.get()})"

    val activeRegion: WorkloadRegion
        get() = regions[activeRegionIndex.coerceIn(0, regions.lastIndex)]

    fun start(): BenchmarkWorkloadServer {
        httpServer = ServerSocket()
        httpServer.reuseAddress = true
        httpServer.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
        udpSocket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply {
            soTimeout = 200
        }
        running = true
        Thread(::httpAcceptLoop, "bench-grid-http").apply {
            isDaemon = true
            start()
        }
        Thread(::udpLoop, "bench-grid-udp").apply {
            isDaemon = true
            start()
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
                    if (pollCount > 0) {
                        try {
                            Thread.sleep(2500)
                        } catch (_: InterruptedException) {
                            Thread.currentThread().interrupt()
                        }
                    }
                    val body = Llsd.toXml(mapOf("id" to (pollCount + 1), "events" to emptyList<Any>()))
                        .toByteArray(Charsets.UTF_8)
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
                    val payload = uuid?.let { meshPayloadsById[it] }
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
                            val payload = pbrMaterialPayloads[materialId]
                            if (payload != null) {
                                val _ = viewerAssetRequestCount.incrementAndGet()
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
                            val payload = meshPayloadsById[meshId]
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
                    val responseBody = buildRenderMaterialsResponse(requestBody)
                    val _ = renderMaterialsRequestCount.incrementAndGet()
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
        val regionTexture = textureSpecById[id]
        if (regionTexture != null) {
            val payload = getOrEncodeSyntheticJ2k(regionTexture.seed, regionTexture.dimension)
            recordTextureFetch(id)
            return payload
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
            id in textureSpecById -> "fixture-texture"
            id in meshPayloadsById -> "fixture-mesh"
            id in pbrMaterialPayloads -> "fixture-material"
            else -> "outside-fixture"
        }
        val _ = httpNotFoundByCategory.computeIfAbsent("$route:$membership") { AtomicInteger(0) }.incrementAndGet()
        val _ = httpNotFoundCount.incrementAndGet()
    }

    private fun recordTextureFetch(id: UUID) {
        val _ = textureRequestCount.incrementAndGet()
        textureRegionById[id]?.let { regionIdx ->
            val _ = textureHitsByRegion.computeIfAbsent(regionIdx) { AtomicInteger(0) }.incrementAndGet()
        }
    }

    private fun recordMeshFetch(id: UUID) {
        val _ = meshRequestCount.incrementAndGet()
        meshRegionById[id]?.let { regionIdx ->
            val _ = meshHitsByRegion.computeIfAbsent(regionIdx) { AtomicInteger(0) }.incrementAndGet()
        }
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
            <member><name>sim_port</name><value><i4>${udpSocket.localPort}</i4></value></member>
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

    private fun send(message: Outgoing, target: SocketAddress? = clientAddress) {
        val dest = target ?: return
        val encoded = PacketCodec.encode(
            sequenceNumber.incrementAndGet(),
            if (message.reliable) PacketFlags.RELIABLE else 0,
            message.id,
            message.body,
        )
        try {
            udpSocket.send(DatagramPacket(encoded, encoded.size, dest))
        } catch (_: IOException) {
        }
    }

    private fun udpLoop() {
        val buf = ByteArray(2048)
        while (running) {
            val dp = DatagramPacket(buf, buf.size)
            try {
                udpSocket.receive(dp)
                val _ = udpPacketsReceived.incrementAndGet()
                val sender = dp.socketAddress
                val packet = PacketCodec.decode(buf, dp.length)
                if (packet.reliable) {
                    send(Messages.packetAck(listOf(packet.sequence)), sender)
                }
                when (packet.messageId) {
                    Msg.CompleteAgentMovement -> {
                        clientAddress = sender
                        val region = activeRegion
                        if (pendingTeleportTargetRegion.compareAndSet(region.index, -1)) {
                            val _ = completedTeleportCounter.incrementAndGet()
                        }
                        val gen = scenarioGeneration.incrementAndGet()
                        Thread({ streamRegionScene(region, gen, sender) }, "bench-scene-${region.index}").apply {
                            isDaemon = true
                            start()
                        }
                    }

                    Msg.AgentWearablesRequest -> {
                        send(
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
                        val matches = regionByLowerName[query]?.let(::listOf)
                            ?: regions.filter { it.name.lowercase().contains(query) }.take(255)
                        val _ = when {
                            query in regionByLowerName -> mapNameExactMatches.incrementAndGet()
                            matches.isNotEmpty() -> mapNamePartialMatches.incrementAndGet()
                            else -> mapNameMisses.incrementAndGet()
                        }
                        val w = WireWriter().uuid(agentId).u32(0L).u8(matches.size)
                        for (region in matches) {
                            val _ = w.u16(region.gridX)
                                .u16(region.gridY)
                                .str1(region.name)
                                .u8(13)
                                .u32(0L)
                                .u8(20)
                                .u8(1)
                                .uuid(UUID(0, 0))
                        }
                        send(Outgoing(Msg.MapBlockReply, w.toByteArray(), true), sender)
                    }

                    Msg.TeleportLocationRequest -> {
                        val _ = teleportLocationRequests.incrementAndGet()
                        val r = WireReader(packet.body)
                        val _ = r.uuid()
                        val _ = r.uuid()
                        val handle = r.u64()
                        val knownTarget = regionByHandle[handle]
                        val _ = if (knownTarget != null) teleportKnownTargets.incrementAndGet() else teleportUnknownTargets.incrementAndGet()
                        // Preserve the fixture's existing unknown-handle fallback; count it separately.
                        val target = knownTarget ?: activeRegion
                        activeRegionIndex = target.index
                        pendingTeleportTargetRegion.set(target.index)
                        send(Outgoing(Msg.TeleportStart, WireWriter().u32(0L).toByteArray(), true), sender)
                        send(
                            Outgoing(
                                Msg.TeleportProgress,
                                WireWriter().uuid(agentId).u32(0L).str1("Teleporting to ${target.name}").toByteArray(),
                                true,
                            ),
                            sender,
                        )
                        val ip = InetAddress.getByName(advertisedHost).address
                        val seedUrl = "http://$advertisedHost:${httpServer.localPort}/seed?region=${target.index}"
                        send(
                            Outgoing(
                                Msg.TeleportFinish,
                                WireWriter()
                                    .uuid(agentId)
                                    .u32(0L)
                                    .u8(ip[0].toInt() and 0xFF)
                                    .u8(ip[1].toInt() and 0xFF)
                                    .u8(ip[2].toInt() and 0xFF)
                                    .u8(ip[3].toInt() and 0xFF)
                                    .u8((udpSocket.localPort ushr 8) and 0xFF)
                                    .u8(udpSocket.localPort and 0xFF)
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
                        send(Messages.completePingCheck(pingId), sender)
                    }

                    Msg.LogoutRequest -> {
                        send(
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

    private fun streamRegionScene(region: WorkloadRegion, generation: Int, target: SocketAddress) {
        send(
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
        send(Outgoing(Msg.RegionHandshake, hs.toByteArray(), true), target)

        if (generation != scenarioGeneration.get()) return

        val cols = 6
        var remainingParticles = tierSpec.particleEmitterCount
        var remainingLinksetMeshChildren = tierSpec.linksetMeshChildCount
        val localIdBase = 100L + region.index * 1000L

        fun nextParticleBlock(texId: UUID): ByteArray = if (remainingParticles > 0) {
            remainingParticles -= 1
            val _ = particleObjectCount.incrementAndGet()
            encodeParticleBlock(texId)
        } else {
            ByteArray(0)
        }

        // 1. Canonical linksets (each root prim has `primsPerLinkset - 1` linked children).
        for (lsIdx in 0 until tierSpec.linksetCount) {
            if (generation != scenarioGeneration.get()) return
            val rootLocalId = localIdBase + lsIdx * 10L
            val rootFullId = regionUuid(0x12340010L, region.index, lsIdx + 1)
            val texId = region.primTextureIds[lsIdx % region.primTextureIds.size]
            val col = lsIdx % cols
            val row = lsIdx / cols
            val rootX = 125f + col * 3.6f
            val rootY = 124f + row * 3.6f
            val rootZ = 25f + (lsIdx % 3) * 0.9f
            val rootPbrMatId = if (tierSpec.usesPbrMaterials) {
                region.pbrMaterialIds[lsIdx % region.pbrMaterialIds.size]
            } else {
                null
            }
            val rootLegacyMatId = if (!tierSpec.usesPbrMaterials || lsIdx % 4 == 3) {
                region.legacyMaterialIds[lsIdx % region.legacyMaterialIds.size]
            } else {
                FaceAppearance.NULL_ID
            }
            send(
                Outgoing(
                    Msg.ObjectUpdate,
                    encodeFullObjectUpdate(
                        localId = rootLocalId,
                        fullId = rootFullId,
                        pcode = PCode.PRIM,
                        position = Vec3(rootX, rootY, rootZ),
                        scale = Vec3(2.0f, 2.0f, 2.0f),
                        textureEntry = encodeSingleTextureEntry(texId, rootLegacyMatId),
                        meshAssetId = null,
                        pbrMaterialId = rootPbrMatId,
                        particleBlock = nextParticleBlock(texId),
                    ),
                    false,
                ),
                target,
            )

            val childCount = (tierSpec.primsPerLinkset - 1).coerceAtLeast(0)
            val remainingLinksetsAfterThis = tierSpec.linksetCount - lsIdx - 1
            for (childIdx in 0 until childCount) {
                if (generation != scenarioGeneration.get()) return
                val childTexId = region.primTextureIds[(lsIdx + childIdx + 1) % region.primTextureIds.size]
                val isMeshChild = remainingLinksetMeshChildren > 0 &&
                    (childIdx == 0 || remainingLinksetMeshChildren > remainingLinksetsAfterThis)
                if (isMeshChild) {
                    remainingLinksetMeshChildren -= 1
                }
                val childMeshId = if (isMeshChild) {
                    region.staticMeshAssetIds[(lsIdx + childIdx) % region.staticMeshAssetIds.size]
                } else {
                    null
                }
                val childPbrMatId = if (tierSpec.usesPbrMaterials) {
                    region.pbrMaterialIds[(lsIdx + childIdx + 1) % region.pbrMaterialIds.size]
                } else {
                    null
                }
                val childLegacyMatId = if (!tierSpec.usesPbrMaterials || (lsIdx + childIdx) % 3 == 0) {
                    region.legacyMaterialIds[(lsIdx + childIdx) % region.legacyMaterialIds.size]
                } else {
                    FaceAppearance.NULL_ID
                }
                send(
                    Outgoing(
                        Msg.ObjectUpdate,
                        encodeFullObjectUpdate(
                            localId = rootLocalId + childIdx + 1L,
                            fullId = regionUuid(0x12340011L, region.index, lsIdx * 8 + childIdx + 1),
                            pcode = PCode.PRIM,
                            position = Vec3(0.9f * (childIdx + 1), 0f, 0.45f * (childIdx + 1)),
                            scale = Vec3(1.25f, 1.25f, 1.25f),
                            textureEntry = encodeSingleTextureEntry(childTexId, childLegacyMatId),
                            meshAssetId = childMeshId,
                            pbrMaterialId = childPbrMatId,
                            parentId = rootLocalId,
                            particleBlock = nextParticleBlock(childTexId),
                        ),
                        false,
                    ),
                    target,
                )
            }
        }

        // 2. Standalone root prims.
        val fallbackDynamicTargets = ArrayList<DynamicMotionTarget>()
        for (idx in 0 until tierSpec.standaloneRootPrimCount) {
            if (generation != scenarioGeneration.get()) return
            val texId = region.primTextureIds[idx % region.primTextureIds.size]
            val col = idx % cols
            val row = idx / cols
            val x = 125f + col * 3.2f
            val y = 142f + row * 3.2f
            val z = 25f + (idx % 3) * 1.1f
            val useLegacyOnThisPrim = tierSpec.usesPbrMaterials && (idx % 4 == 3)
            val pbrMaterialId = if (tierSpec.usesPbrMaterials && !useLegacyOnThisPrim) {
                region.pbrMaterialIds[idx % region.pbrMaterialIds.size]
            } else {
                null
            }
            val legacyMaterialId = if (!tierSpec.usesPbrMaterials || useLegacyOnThisPrim) {
                region.legacyMaterialIds[idx % region.legacyMaterialIds.size]
            } else {
                FaceAppearance.NULL_ID
            }
            val primLocalId = localIdBase + 300L + idx
            send(
                Outgoing(
                    Msg.ObjectUpdate,
                    encodeFullObjectUpdate(
                        localId = primLocalId,
                        fullId = regionUuid(0x12340000L, region.index, idx + 1),
                        pcode = PCode.PRIM,
                        position = Vec3(x, y, z),
                        scale = Vec3(2.0f, 2.0f, 2.0f + (idx % 3) * 0.5f),
                        textureEntry = encodeSingleTextureEntry(texId, legacyMaterialId),
                        meshAssetId = null,
                        pbrMaterialId = pbrMaterialId,
                        particleBlock = nextParticleBlock(texId),
                    ),
                    false,
                ),
                target,
            )
            recordFallbackTerseTarget(fallbackDynamicTargets, primLocalId, Vec3(x, y, z), idx)
        }

        // 3. Standalone root sculpts.
        val sculptTexId = region.sculptTextureId
        for (idx in 0 until tierSpec.sculptCount) {
            if (generation != scenarioGeneration.get()) return
            val texId = region.primTextureIds[idx % region.primTextureIds.size]
            val col = idx % cols
            val row = idx / cols
            val x = 104f + col * 3.2f
            val y = 124f + row * 3.2f
            val z = 25.5f + (idx % 3) * 0.8f
            val pbrMaterialId = if (tierSpec.usesPbrMaterials) {
                region.pbrMaterialIds[idx % region.pbrMaterialIds.size]
            } else {
                null
            }
            val legacyMaterialId = if (!tierSpec.usesPbrMaterials || idx % 3 == 0) {
                region.legacyMaterialIds[idx % region.legacyMaterialIds.size]
            } else {
                FaceAppearance.NULL_ID
            }
            send(
                Outgoing(
                    Msg.ObjectUpdate,
                    encodeFullObjectUpdate(
                        localId = localIdBase + 500L + idx,
                        fullId = regionUuid(0x12340004L, region.index, idx + 1),
                        pcode = PCode.PRIM,
                        position = Vec3(x, y, z),
                        scale = Vec3(1.8f, 1.8f, 1.8f),
                        textureEntry = encodeSingleTextureEntry(texId, legacyMaterialId),
                        meshAssetId = null,
                        pbrMaterialId = pbrMaterialId,
                        sculptAssetId = sculptTexId,
                        sculptType = SCULPT_TYPE_SPHERE,
                        particleBlock = nextParticleBlock(texId),
                    ),
                    false,
                ),
                target,
            )
        }

        // 4. Standalone root meshes (first `animeshCount` are rigged Animesh with ObjectAnimation).
        val dynamicTargets = ArrayList<DynamicMotionTarget>()
        for (idx in 0 until tierSpec.rootMeshCount) {
            if (generation != scenarioGeneration.get()) return
            val texId = region.primTextureIds[idx % region.primTextureIds.size]
            val angle = (idx.toDouble() / tierSpec.rootMeshCount.coerceAtLeast(1)) * (2.0 * Math.PI)
            val x = 132f + (cos(angle) * 8.0).toFloat()
            val y = 130f + (sin(angle) * 8.0).toFloat()
            val isAnimesh = idx < tierSpec.animeshCount
            val localId = localIdBase + 700L + idx
            val fullId = regionUuid(0x12340001L, region.index, idx + 1)
            val pbrMaterialId = if (tierSpec.usesPbrMaterials) {
                region.pbrMaterialIds[idx % region.pbrMaterialIds.size]
            } else {
                null
            }
            val legacyMaterialId = if (!tierSpec.usesPbrMaterials || idx % 3 == 0) {
                region.legacyMaterialIds[idx % region.legacyMaterialIds.size]
            } else {
                FaceAppearance.NULL_ID
            }
            val useRiggedVariant = isAnimesh ||
                (tierSpec.riggedMeshVariantCount > 0 && tierSpec.staticMeshVariantCount == 0)
            val meshAssetId = if (useRiggedVariant) {
                region.riggedMeshAssetIds[idx % region.riggedMeshAssetIds.size]
            } else {
                region.staticMeshAssetIds[idx % region.staticMeshAssetIds.size]
            }
            send(
                Outgoing(
                    Msg.ObjectUpdate,
                    encodeFullObjectUpdate(
                        localId = localId,
                        fullId = fullId,
                        pcode = PCode.PRIM,
                        position = Vec3(x, y, 26f),
                        scale = Vec3(2.8f, 2.8f, 2.8f),
                        textureEntry = encodeSingleTextureEntry(texId, legacyMaterialId),
                        meshAssetId = meshAssetId,
                        pbrMaterialId = pbrMaterialId,
                        isAnimesh = isAnimesh,
                        particleBlock = nextParticleBlock(texId),
                    ),
                    false,
                ),
                target,
            )
            if (isAnimesh) {
                val _ = animeshObjectCount.incrementAndGet()
                val animId = BENCHMARK_ANIMATION_IDS[idx % BENCHMARK_ANIMATION_IDS.size]
                send(
                    Outgoing(
                        Msg.ObjectAnimation,
                        encodeObjectAnimation(
                            objectId = fullId,
                            animationIds = listOf(animId),
                            sequenceBase = idx + 1,
                        ),
                        false,
                    ),
                    target,
                )
                val _ = dynamicTargets.add(
                    DynamicMotionTarget(
                        localId = localId,
                        basePosition = Vec3(x, y, 26f),
                        isAvatar = false,
                        phaseOffset = idx.toDouble() * 0.7,
                    ),
                )
            } else {
                recordFallbackTerseTarget(fallbackDynamicTargets, localId, Vec3(x, y, 26f), idx)
            }
        }

        // 5. Remote avatars (canonical `remoteAvatarCount`).
        for (idx in 0 until tierSpec.remoteAvatarCount) {
            if (generation != scenarioGeneration.get()) return
            val ring = 1 + (idx / 8)
            val angle = ((idx % 8).toDouble() / 8.0) * (2.0 * Math.PI)
            val x = 128f + (cos(angle) * (4.0 * ring)).toFloat()
            val y = 128f + (sin(angle) * (4.0 * ring)).toFloat()
            val avatarLocalId = 5000L + region.index * 100L + idx
            val avatarFullId = regionUuid(0x12340002L, region.index, idx + 1)
            val avatarTexId = region.primTextureIds[idx % region.primTextureIds.size]
            val avatarLegacyMatId = region.legacyMaterialIds[idx % region.legacyMaterialIds.size]
            val avatarPbrMatId = if (tierSpec.usesPbrMaterials) {
                region.pbrMaterialIds[idx % region.pbrMaterialIds.size]
            } else {
                null
            }
            val avatarTextureEntry = encodeSingleTextureEntry(avatarTexId, avatarLegacyMatId)
            val attachmentTextureEntry = encodeSingleTextureEntry(AvatarTextureSlots.BOM_UPPER, avatarLegacyMatId)
            val avatarMeshId = region.riggedMeshAssetIds[idx % region.riggedMeshAssetIds.size]
            val attachmentMeshId = region.riggedMeshAssetIds[(idx + 1) % region.riggedMeshAssetIds.size]
            val avatarVisualParams = if (tierSpec.usesWearableBakedVisualParams) {
                buildBomVisualParams(region.primTextureIds, avatarFullId, idx)
            } else {
                ByteArray(0)
            }
            send(
                Outgoing(
                    Msg.ObjectUpdate,
                    encodeFullObjectUpdate(
                        localId = avatarLocalId,
                        fullId = avatarFullId,
                        pcode = PCode.AVATAR,
                        position = Vec3(x, y, 26f),
                        scale = Vec3(0.45f, 0.6f, 1.85f),
                        textureEntry = avatarTextureEntry,
                        meshAssetId = avatarMeshId,
                        pbrMaterialId = avatarPbrMatId,
                    ),
                    false,
                ),
                target,
            )
            // Attach a textured rigged mesh garment/body with BoM baked slot to each avatar so
            // AvatarRenderer and MeshSkinner exercise rigged mesh skinning and BoM binding.
            send(
                Outgoing(
                    Msg.ObjectUpdate,
                    encodeFullObjectUpdate(
                        localId = 6000L + region.index * 100L + idx,
                        fullId = regionUuid(0x12340003L, region.index, idx + 1),
                        pcode = PCode.PRIM,
                        position = Vec3(0f, 0f, 0f),
                        scale = Vec3(0.55f, 0.55f, 1.65f),
                        textureEntry = attachmentTextureEntry,
                        meshAssetId = attachmentMeshId,
                        pbrMaterialId = avatarPbrMatId,
                        state = ATTACHMENT_POINT_CHEST,
                        parentId = avatarLocalId,
                    ),
                    false,
                ),
                target,
            )
            send(
                Outgoing(
                    Msg.AvatarAppearance,
                    encodeAvatarAppearance(
                        avatarId = avatarFullId,
                        bakedTextures = buildBomBakedTextureMap(region.primTextureIds, idx),
                        defaultTextureId = avatarTexId,
                        visualParams = avatarVisualParams,
                    ),
                    false,
                ),
                target,
            )
            val _ = avatarAppearancePacketCount.incrementAndGet()
            val primaryAnim = BENCHMARK_ANIMATION_IDS[idx % BENCHMARK_ANIMATION_IDS.size]
            send(
                Outgoing(
                    Msg.AvatarAnimation,
                    encodeAvatarAnimation(
                        avatarId = avatarFullId,
                        animationIds = listOf(AvatarAnimations.STAND_ID, primaryAnim).distinct(),
                        sequenceBase = idx + 1,
                    ),
                    false,
                ),
                target,
            )
            val _ = avatarAnimationPacketCount.incrementAndGet()
            val _ = dynamicTargets.add(
                DynamicMotionTarget(
                    localId = avatarLocalId,
                    basePosition = Vec3(x, y, 26f),
                    isAvatar = true,
                    phaseOffset = idx.toDouble() * 0.45,
                ),
            )
        }

        val agentTexId = region.primTextureIds.first()
        val agentLegacyMatId = region.legacyMaterialIds.first()
        val agentPbrMatId = region.pbrMaterialIds.firstOrNull()
        val agentVisualParams = if (tierSpec.usesWearableBakedVisualParams) {
            buildBomVisualParams(region.primTextureIds, agentId, 0)
        } else {
            ByteArray(0)
        }
        send(
            Outgoing(
                Msg.ObjectUpdate,
                encodeFullObjectUpdate(
                    localId = 40L,
                    fullId = agentId,
                    pcode = PCode.AVATAR,
                    position = Vec3(122f, 122f, 26f),
                    scale = Vec3(0.45f, 0.6f, 1.9f),
                    textureEntry = encodeSingleTextureEntry(agentTexId, agentLegacyMatId),
                    meshAssetId = region.avatarMeshAssetId,
                    pbrMaterialId = agentPbrMatId,
                ),
                false,
            ),
            target,
        )
        send(
            Outgoing(
                Msg.AvatarAppearance,
                encodeAvatarAppearance(
                    avatarId = agentId,
                    bakedTextures = buildBomBakedTextureMap(region.primTextureIds, 0),
                    defaultTextureId = agentTexId,
                    visualParams = agentVisualParams,
                ),
                false,
            ),
            target,
        )
        val _ = avatarAppearancePacketCount.incrementAndGet()
        send(
            Outgoing(
                Msg.AvatarAnimation,
                encodeAvatarAnimation(
                    avatarId = agentId,
                    animationIds = listOf(AvatarAnimations.STAND_ID),
                    sequenceBase = 1,
                ),
                false,
            ),
            target,
        )
        val _ = avatarAnimationPacketCount.incrementAndGet()

        val terseTargets = resolveTerseMotionTargets(tierSpec.terseUpdateIntervalMs, dynamicTargets, fallbackDynamicTargets)
        if (terseTargets.isNotEmpty()) streamPeriodicTerseUpdates(region, generation, target, terseTargets)
    }

    private fun streamPeriodicTerseUpdates(
        region: WorkloadRegion,
        generation: Int,
        target: SocketAddress,
        dynamicTargets: List<DynamicMotionTarget>,
    ) {
        var step = 0
        while (running && generation == scenarioGeneration.get()) {
            val t = step * 0.35
            for (item in dynamicTargets) {
                if (!running || generation != scenarioGeneration.get()) return
                val angle = t + item.phaseOffset
                val dx = (cos(angle) * 0.45).toFloat()
                val dy = (sin(angle) * 0.45).toFloat()
                val vx = (-sin(angle) * 0.6).toFloat()
                val vy = (cos(angle) * 0.6).toFloat()
                val halfYaw = (angle * 0.5)
                val rot = Quat(0f, 0f, sin(halfYaw).toFloat(), cos(halfYaw).toFloat())
                send(
                    Outgoing(
                        Msg.ImprovedTerseObjectUpdate,
                        encodeImprovedTerseObjectUpdate(
                            regionHandle = region.regionHandle,
                            localId = item.localId,
                            position = Vec3(
                                item.basePosition.x + dx,
                                item.basePosition.y + dy,
                                item.basePosition.z,
                            ),
                            velocity = Vec3(vx, vy, 0f),
                            rotation = rot,
                            isAvatar = item.isAvatar,
                        ),
                        false,
                    ),
                    target,
                )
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

    private fun buildRenderMaterialsResponse(requestBody: ByteArray): ByteArray {
        val requestedIds = parseRequestedLegacyMaterialIds(requestBody)
        val idsToServe = if (requestedIds.isNotEmpty()) {
            requestedIds.filter { it in legacyMaterialMaps }
        } else {
            legacyMaterialMaps.keys.toList()
        }
        val entries = idsToServe.mapNotNull { id ->
            val mat = legacyMaterialMaps[id] ?: return@mapNotNull null
            mapOf(
                "ID" to LegacyMaterialCodec.uuidToBytes(id),
                "Material" to mat,
            )
        }
        val zipped = zlibCompress(LlsdBinary.encode(entries))
        return Llsd.toXml(mapOf("Zipped" to zipped)).toByteArray(Charsets.UTF_8)
    }

    private fun parseRequestedLegacyMaterialIds(requestBody: ByteArray): List<UUID> {
        if (requestBody.isEmpty()) return emptyList()
        val parsed = runCatching { Llsd.parseXml(requestBody) }.getOrNull() as? Map<*, *> ?: return emptyList()
        val zipped = parsed["Zipped"] as? ByteArray ?: return emptyList()
        val inflated = runCatching { zlibDecompress(zipped) }.getOrNull() ?: return emptyList()
        val idList = runCatching { LlsdBinary.parse(inflated).value }.getOrNull() as? List<*> ?: return emptyList()
        return idList.mapNotNull { raw ->
            when (raw) {
                is ByteArray -> LegacyMaterialCodec.bytesToUuid(raw)
                is UUID -> raw
                is String -> runCatching { UUID.fromString(raw) }.getOrNull()
                else -> null
            }
        }
    }

    override fun close() {
        running = false
        val _ = runCatching { udpSocket.close() }
        val _ = runCatching { httpServer.close() }
        val _ = runCatching { httpExecutor.shutdownNow() }
    }

    companion object {
        internal const val DEFAULT_TEXTURE_DIMENSION: Int = 256
        internal const val HIGH_RES_TEXTURE_DIMENSION: Int = 512
        internal const val DEFAULT_TERSE_UPDATE_INTERVAL_MS: Long = 250L
        internal const val DEFAULT_TELEPORT_TRANSITION_TIMEOUT_MS: Long = 15_000L
        internal const val STATIC_MESH_VARIANTS_PER_REGION: Int = 4
        internal const val RIGGED_MESH_VARIANTS_PER_REGION: Int = 4
        private const val MAX_CAPTURED_REQUEST_BYTES: Int = 256 * 1024
        private const val ATTACHMENT_POINT_CHEST: Int = 1
        private const val PARAMS_SCULPT: Int = 0x30
        internal const val SCULPT_TYPE_SPHERE: Int = 1
        private const val SCULPT_TYPE_MESH: Int = 5
        private val BENCHMARK_ANIMATION_IDS: List<UUID> = listOf(
            AvatarAnimations.WALK_ID,
            AvatarAnimations.RUN_ID,
            AvatarAnimations.TYPE_ANIM_ID,
            AvatarAnimations.HOVER_ID,
        )
        internal val RIGGED_JOINT_SETS: List<List<String>> = listOf(
            listOf("mPelvis", "mTorso", "mChest", "mHead"),
            listOf("mShoulderLeft", "mElbowLeft", "mWristLeft", "mHandThumb1Left"),
            listOf("mShoulderRight", "mElbowRight", "mWristRight", "mHandThumb1Right"),
            listOf("mHipLeft", "mKneeLeft", "mAnkleLeft", "mFootLeft"),
        )
        private val IDENTITY_MATRIX_16: List<Double> = listOf(
            1.0, 0.0, 0.0, 0.0,
            0.0, 1.0, 0.0, 0.0,
            0.0, 0.0, 1.0, 0.0,
            0.0, 0.0, 0.0, 1.0,
        )

        private val globalTextureCache = ConcurrentHashMap<Long, ByteArray>()
        internal val STATIC_MULTI_LOD_MESHES: List<ByteArray> = List(STATIC_MESH_VARIANTS_PER_REGION) { variant ->
            buildMultiLodStaticLlMesh(variant)
        }
        internal val RIGGED_MULTI_LOD_MESHES: List<ByteArray> = RIGGED_JOINT_SETS.mapIndexed { variant, jointNames ->
            buildMultiLodRiggedLlMesh(variant = variant, jointNames = jointNames)
        }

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

        private fun getOrEncodeSyntheticJ2k(seed: Int, dimension: Int): ByteArray {
            val cacheKey = (dimension.toLong() shl 32) or (seed.toLong() and 0xFFFFFFFFL)
            return globalTextureCache.computeIfAbsent(cacheKey) {
                encodeSyntheticJ2k(seed = seed, dimension = dimension)
            }
        }

        private fun encodeSyntheticJ2k(seed: Int, dimension: Int): ByteArray {
            val w = dimension
            val h = dimension
            val pixels = ByteArray(w * h * 4) { index ->
                val px = index / 4
                val x = px % w
                val y = px / w
                when (index % 4) {
                    0 -> (((x * 4 + seed * 37) xor (y * 3)) and 0xFF).toByte()
                    1 -> (((y * 4 + seed * 53) xor (x * 5)) and 0xFF).toByte()
                    2 -> ((((x + y) * 3 + seed * 71)) and 0xFF).toByte()
                    else -> 0xFF.toByte()
                }
            }
            return J2kEncoder.encodeCodestream(
                pixels = pixels,
                width = w,
                height = h,
                components = 4,
            )
        }

        private fun regionUuid(prefix: Long, regionIndex: Int, slot: Int): UUID {
            val hi = ((prefix and 0xFFFFFFFFL) shl 32) or ((regionIndex.toLong() and 0xFFFFL) shl 16) or 0x4000L
            val lo = (0x8000L shl 48) or (slot.toLong() and 0xFFFFFFFFFFFFL)
            return UUID(hi, lo)
        }

        internal fun encodeSingleTextureEntry(
            textureId: UUID,
            legacyMaterialId: UUID = FaceAppearance.NULL_ID,
        ): ByteArray = TextureEntry(
            default = FaceAppearance(
                textureId = textureId,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
                materialId = legacyMaterialId,
            ),
            faces = emptyMap(),
        ).serialize()

        internal fun buildBomBakedTextureMap(
            textures: List<UUID>,
            offset: Int = 0,
        ): Map<Int, UUID> {
            val count = textures.size.coerceAtLeast(1)
            return mapOf(
                AvatarTextureSlots.HEAD_BAKED to textures[offset % count],
                AvatarTextureSlots.UPPER_BAKED to textures[(offset + 1) % count],
                AvatarTextureSlots.LOWER_BAKED to textures[(offset + 2) % count],
                AvatarTextureSlots.EYES_BAKED to textures[(offset + 3) % count],
                AvatarTextureSlots.HAIR_BAKED to textures[(offset + 4) % count],
            )
        }

        internal fun encodeAvatarAnimation(
            avatarId: UUID,
            animationIds: List<UUID>,
            sequenceBase: Int = 1,
        ): ByteArray {
            val w = WireWriter().uuid(avatarId).u8(animationIds.size)
            animationIds.forEachIndexed { idx, animId ->
                val _ = w.uuid(animId).s32(sequenceBase + idx)
            }
            val _ = w.u8(animationIds.size)
            repeat(animationIds.size) {
                val _ = w.uuid(avatarId)
            }
            return w.toByteArray()
        }

        internal fun encodeObjectAnimation(
            objectId: UUID,
            animationIds: List<UUID>,
            sequenceBase: Int = 1,
        ): ByteArray {
            val w = WireWriter().uuid(objectId).u8(animationIds.size)
            animationIds.forEachIndexed { idx, animId ->
                val _ = w.uuid(animId).s32(sequenceBase + idx)
            }
            return w.toByteArray()
        }

        internal fun buildBomWearables(
            textures: List<UUID>,
            ownerId: UUID,
            offset: Int = 0,
        ): List<LLWearable> {
            val count = textures.size.coerceAtLeast(1)
            val layers = listOf(
                WearableType.SKIN to AvatarTextureSlots.UPPER_BODYPAINT,
                WearableType.SHIRT to AvatarTextureSlots.UPPER_SHIRT,
                WearableType.PANTS to AvatarTextureSlots.LOWER_PANTS,
                WearableType.TATTOO to AvatarTextureSlots.HEAD_BODYPAINT,
            )
            return layers.mapIndexed { layerIdx, (wearableType, teSlot) ->
                val base = LLWearable.createDefault(
                    wearableType = wearableType,
                    name = "Bench BoM ${wearableType.label} ${offset + 1}",
                    description = "Canonical crowded-avatars BoM layer ${layerIdx + 1}",
                    creatorId = ownerId,
                    ownerId = ownerId,
                ).withTexture(teSlot, textures[(offset + layerIdx) % count])
                val firstSlider = VisualParams.slidersFor(wearableType).firstOrNull()
                if (firstSlider != null) {
                    val normalized = (0.35f + ((offset + layerIdx) % 5) * 0.1f).coerceIn(0.05f, 0.95f)
                    base.withSliderNormalized(firstSlider, normalized)
                } else {
                    base
                }
            }
        }

        internal fun buildBomVisualParams(
            textures: List<UUID>,
            ownerId: UUID,
            offset: Int = 0,
        ): ByteArray {
            var params = ByteArray(VisualParams.STANDARD_PARAM_COUNT) { 128.toByte() }
            for (wearable in buildBomWearables(textures = textures, ownerId = ownerId, offset = offset)) {
                params = wearable.applyToVisualParams(params)
            }
            params[VisualParams.IDX_HEIGHT] = (116 + (offset % 9) * 4).coerceIn(0, 255).toByte()
            params[VisualParams.IDX_BODY_THICKNESS] = (120 + (offset % 5) * 6).coerceIn(0, 255).toByte()
            return params
        }

        internal fun encodeAvatarAppearance(
            avatarId: UUID,
            bakedTextures: Map<Int, UUID>,
            defaultTextureId: UUID,
            visualParams: ByteArray = ByteArray(0),
        ): ByteArray {
            val textureEntry = TextureEntry(
                default = FaceAppearance(
                    textureId = defaultTextureId,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = bakedTextures.mapValues { (_, texId) ->
                    FaceAppearance(
                        textureId = texId,
                        color = floatArrayOf(1f, 1f, 1f, 1f),
                        repeatU = 1f,
                        repeatV = 1f,
                        glow = 0f,
                    )
                },
            ).serialize()
            return WireWriter()
                .uuid(avatarId)
                .bool(false)
                .bin2(textureEntry)
                .u8(visualParams.size)
                .bytes(visualParams)
                .u8(1).u8(1).s32(1).u32(0L) // AppearanceData (version=1, cof=1)
                .u8(1).vec3(0f, 0f, 0f) // AppearanceHover
                .u8(0) // AttachmentBlock
                .toByteArray()
        }

        internal fun encodeParticleBlock(textureId: UUID): ByteArray {
            fun fixedU8(value: Float, fracBits: Int): Int = (value * (1 shl fracBits)).roundToInt().coerceIn(0, 0xFF)

            fun fixedU16(value: Float, fracBits: Int): Int = (value * (1 shl fracBits)).roundToInt().coerceIn(0, 0xFFFF)

            fun fixedS16(value: Float, intBits: Int, fracBits: Int): Int = ((value + (1 shl intBits).toFloat()) * (1 shl fracBits)).roundToInt().coerceIn(0, 0xFFFF)

            val dataFlags = ParticleParams.FLAG_INTERP_COLOR or
                ParticleParams.FLAG_INTERP_SCALE or
                ParticleParams.FLAG_EMISSIVE
            return WireWriter()
                .u32(0L) // crc
                .u32(0L) // partFlags
                .u8(ParticleParams.PATTERN_EXPLODE)
                .u16(fixedU16(0f, 8)) // maxAge (infinite)
                .u16(fixedU16(0f, 8)) // startAge
                .u8(fixedU8(0.25f, 5)) // innerAngle
                .u8(fixedU8(1.0f, 5)) // outerAngle
                .u16(fixedU16(0.25f, 8)) // burstRate
                .u16(fixedU16(0.35f, 8)) // burstRadius
                .u16(fixedU16(0.2f, 8)) // burstSpeedMin
                .u16(fixedU16(0.8f, 8)) // burstSpeedMax
                .u8(4) // burstPartCount
                .u16(fixedS16(0f, 8, 7)) // angVel.x
                .u16(fixedS16(0f, 8, 7)) // angVel.y
                .u16(fixedS16(0f, 8, 7)) // angVel.z
                .u16(fixedS16(0f, 8, 7)) // partAcc.x
                .u16(fixedS16(0f, 8, 7)) // partAcc.y
                .u16(fixedS16(0.25f, 8, 7)) // partAcc.z
                .uuid(textureId)
                .uuid(FaceAppearance.NULL_ID)
                .u32(dataFlags)
                .u16(fixedU16(2.0f, 8)) // partMaxAge
                .u8(255).u8(220).u8(140).u8(220) // startColor
                .u8(100).u8(160).u8(255).u8(0) // endColor
                .u8(fixedU8(0.25f, 5)) // startScaleX
                .u8(fixedU8(0.25f, 5)) // startScaleY
                .u8(fixedU8(0.5f, 5)) // endScaleX
                .u8(fixedU8(0.5f, 5)) // endScaleY
                .toByteArray()
        }

        internal fun encodeImprovedTerseObjectUpdate(
            regionHandle: Long,
            localId: Long,
            position: Vec3,
            velocity: Vec3,
            rotation: Quat,
            isAvatar: Boolean,
            state: Int = 0,
        ): ByteArray {
            fun quantizeU16(value: Float, lo: Float, hi: Float): Int = (((value - lo) / (hi - lo)) * 65535f).roundToInt().coerceIn(0, 65535)

            val data = WireWriter()
                .u32(localId)
                .u8(state)
                .u8(if (isAvatar) 1 else 0)
            if (isAvatar) {
                val _ = data.f32(0f).f32(0f).f32(1f).f32(0f)
            }
            val q = rotation.normalized()
            val _ = data
                .vec3(position.x, position.y, position.z)
                .u16(quantizeU16(velocity.x, -128f, 128f))
                .u16(quantizeU16(velocity.y, -128f, 128f))
                .u16(quantizeU16(velocity.z, -128f, 128f))
                .u16(quantizeU16(0f, -64f, 64f))
                .u16(quantizeU16(0f, -64f, 64f))
                .u16(quantizeU16(0f, -64f, 64f))
                .u16(quantizeU16(q.x, -1f, 1f))
                .u16(quantizeU16(q.y, -1f, 1f))
                .u16(quantizeU16(q.z, -1f, 1f))
                .u16(quantizeU16(q.w, -1f, 1f))
                .u16(quantizeU16(0f, -64f, 64f))
                .u16(quantizeU16(0f, -64f, 64f))
                .u16(quantizeU16(0f, -64f, 64f))
            return WireWriter()
                .u64(regionHandle)
                .u16(0)
                .u8(1)
                .bin1(data.toByteArray())
                .bin2(ByteArray(0))
                .toByteArray()
        }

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
        ): ByteArray {
            val params = PrimParams()
            val motion = if (pcode == PCode.AVATAR) {
                WireWriter()
                    .f32(0f).f32(0f).f32(1f).f32(0f)
                    .vec3(position.x, position.y, position.z)
                    .vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
                    .vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
                    .toByteArray()
            } else {
                WireWriter()
                    .vec3(position.x, position.y, position.z)
                    .vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
                    .vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
                    .toByteArray()
            }
            val extraBlocks = ArrayList<Pair<Int, ByteArray>>(3)
            when {
                meshAssetId != null -> {
                    extraBlocks += PARAMS_SCULPT to WireWriter().uuid(meshAssetId).u8(SCULPT_TYPE_MESH).toByteArray()
                }

                sculptAssetId != null -> {
                    extraBlocks += PARAMS_SCULPT to WireWriter().uuid(sculptAssetId).u8(sculptType).toByteArray()
                }
            }
            if (isAnimesh) {
                extraBlocks += ExtendedMeshFlags.EXTRA_PARAM_EXTENDED_MESH to
                    WireWriter().u32(ExtendedMeshFlags.FLAG_ANIMESH).toByteArray()
            }
            if (pbrMaterialId != null) {
                extraBlocks += PARAMS_RENDER_MATERIAL to renderMaterialPayload(listOf(pbrMaterialId))
            }
            val extraParams = if (extraBlocks.isEmpty()) {
                byteArrayOf(0)
            } else {
                val ew = WireWriter().u8(extraBlocks.size)
                for ((type, payload) in extraBlocks) {
                    val _ = ew.u16(type).u32(payload.size.toLong()).bytes(payload)
                }
                ew.toByteArray()
            }
            val q = intArrayOf(
                (params.pathBegin / 0.00002f).roundToInt(),
                50000 - (params.pathEnd / 0.00002f).roundToInt(),
                200 - (params.pathScaleX / 0.01f).roundToInt(),
                200 - (params.pathScaleY / 0.01f).roundToInt(),
                0, 0, 0, 0, 0, 0, 0, 0, 0,
                (params.profileBegin / 0.00002f).roundToInt(),
                50000 - (params.profileEnd / 0.00002f).roundToInt(),
                (params.profileHollow / 0.00002f).roundToInt(),
            )
            val w = WireWriter().u64(0).u16(0).u8(1)
            val _ = w.u32(localId).u8(state).uuid(fullId).u32(0).u8(pcode).u8(0).u8(ClickAction.TOUCH)
                .vec3(scale.x, scale.y, scale.z).bin1(motion)
            val _ = w.u32(parentId).u32(0L)
            val _ = w.u8(params.pathCurve).u8(params.profileCurve).u16(q[0]).u16(q[1]).u8(q[2]).u8(q[3])
            for (i in 4..12) {
                val _ = w.u8(q[i] and 0xFF)
            }
            val _ = w.u16(q[13]).u16(q[14]).u16(q[15])
            val _ = w.bin2(textureEntry).bin1(ByteArray(0)).bin2(ByteArray(0)).bin2(ByteArray(0))
            val textRgba = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
            val _ = w.str1("").bytes(textRgba).str1("").bin1(particleBlock).bin1(extraParams)
            val _ = w.uuid(FaceAppearance.NULL_ID).uuid(FaceAppearance.NULL_ID).f32(0f).u8(0).f32(0f)
                .u8(0).vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
            return w.toByteArray()
        }

        private fun zlibCompress(input: ByteArray): ByteArray {
            val deflater = Deflater()
            return try {
                deflater.setInput(input)
                deflater.finish()
                val out = ByteArrayOutputStream(maxOf(64, input.size))
                val buf = ByteArray(1024)
                while (!deflater.finished()) {
                    val n = deflater.deflate(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            } finally {
                deflater.end()
            }
        }

        private fun zlibDecompress(input: ByteArray): ByteArray {
            val inflater = Inflater()
            return try {
                inflater.setInput(input)
                val out = ByteArrayOutputStream(maxOf(64, input.size * 2))
                val buf = ByteArray(2048)
                while (!inflater.finished()) {
                    val n = inflater.inflate(buf)
                    if (n > 0) {
                        out.write(buf, 0, n)
                    } else if (inflater.needsInput() || inflater.needsDictionary()) {
                        break
                    }
                }
                out.toByteArray()
            } finally {
                inflater.end()
            }
        }

        /**
         * Builds a deterministic multi-LOD static LLMesh variant (column, tapered obelisk,
         * faceted crystal, beveled pillar) containing `high_lod`, `medium_lod`, `low_lod`,
         * and `lowest_lod` blocks with quantized `Position`, `Normal`, `TexCoord0`, and
         * `TriangleList`, matching `OarBuilderMain.kt` static mesh diversity.
         */
        internal fun buildMultiLodStaticLlMesh(variant: Int): ByteArray {
            val lodSpecs = listOf(
                "high_lod" to (16 + (variant % 4) * 2),
                "medium_lod" to (12 + (variant % 4)),
                "low_lod" to 8,
                "lowest_lod" to 6,
            )
            val blocks = LinkedHashMap<String, ByteArray>(lodSpecs.size)
            for ((lodName, sides) in lodSpecs) {
                blocks[lodName] = zlibCompress(buildStaticPrismLodBlock(variant = variant, sides = sides))
            }

            val headerMap = LinkedHashMap<String, Map<String, Int>>(blocks.size)
            val body = ByteArrayOutputStream()
            var offset = 0
            for ((name, block) in blocks) {
                headerMap[name] = mapOf("offset" to offset, "size" to block.size)
                body.write(block)
                offset += block.size
            }
            return LlsdBinary.encode(headerMap) + body.toByteArray()
        }

        private fun buildStaticPrismLodBlock(variant: Int, sides: Int): ByteArray {
            val variantIndex = ((variant % STATIC_MESH_VARIANTS_PER_REGION) + STATIC_MESH_VARIANTS_PER_REGION) %
                STATIC_MESH_VARIANTS_PER_REGION
            val radiusTop = when (variantIndex) {
                0 -> 0.42f

                // column
                1 -> 0.10f

                // tapered obelisk
                2 -> 0.25f

                // faceted crystal
                else -> 0.35f // beveled pillar
            }
            val radiusMid = when (variantIndex) {
                0 -> 0.44f
                1 -> 0.28f
                2 -> 0.48f
                else -> 0.40f
            }
            val radiusBot = 0.45f
            val twistRad = variantIndex * 0.25f
            val rings = 3 // bottom, middle, top
            val ringRadii = floatArrayOf(radiusBot, radiusMid, radiusTop)
            val ringZ = floatArrayOf(-0.48f, 0.0f, 0.48f)
            val ringTwist = floatArrayOf(0f, twistRad * 0.5f, twistRad)

            val cols = sides + 1
            val positions = ArrayList<Int>(rings * cols * 3 + 2 * (sides + 2) * 3)
            val normals = ArrayList<Int>(rings * cols * 3 + 2 * (sides + 2) * 3)
            val uvs = ArrayList<Int>(rings * cols * 2 + 2 * (sides + 2) * 2)
            val tris = ArrayList<Int>((rings - 1) * sides * 6 + sides * 6)

            fun qPos(v: Float): Int = ((v + 0.5f) * 65535f).roundToInt().coerceIn(0, 65535)
            fun qNorm(v: Float): Int = (((v + 1f) * 0.5f) * 65535f).roundToInt().coerceIn(0, 65535)
            fun qUv(v: Float): Int = (v * 65535f).roundToInt().coerceIn(0, 65535)

            for (r in 0 until rings) {
                val radius = ringRadii[r]
                val z = ringZ[r]
                val v = r.toFloat() / (rings - 1).toFloat()
                for (s in 0..sides) {
                    val u = s.toFloat() / sides.toFloat()
                    val angle = (u * 2.0 * PI).toFloat() + ringTwist[r]
                    val nx = cos(angle)
                    val ny = sin(angle)
                    val px = nx * radius
                    val py = ny * radius
                    val _ = positions.add(qPos(px))
                    val _ = positions.add(qPos(py))
                    val _ = positions.add(qPos(z))
                    val _ = normals.add(qNorm(nx))
                    val _ = normals.add(qNorm(ny))
                    val _ = normals.add(qNorm(0f))
                    val _ = uvs.add(qUv(u))
                    val _ = uvs.add(qUv(v))
                }
            }
            for (r in 0 until rings - 1) {
                for (s in 0 until sides) {
                    val a = r * cols + s
                    val b = a + 1
                    val c = (r + 1) * cols + s
                    val d = c + 1
                    val _ = tris.add(a)
                    val _ = tris.add(b)
                    val _ = tris.add(c)
                    val _ = tris.add(b)
                    val _ = tris.add(d)
                    val _ = tris.add(c)
                }
            }

            // Top cap
            val topCenterIdx = positions.size / 3
            val _ = positions.add(qPos(0f))
            val _ = positions.add(qPos(0f))
            val _ = positions.add(qPos(ringZ.last()))
            val _ = normals.add(qNorm(0f))
            val _ = normals.add(qNorm(0f))
            val _ = normals.add(qNorm(1f))
            val _ = uvs.add(qUv(0.5f))
            val _ = uvs.add(qUv(0.5f))
            val topRingStart = positions.size / 3
            for (s in 0..sides) {
                val u = s.toFloat() / sides.toFloat()
                val angle = (u * 2.0 * PI).toFloat() + ringTwist.last()
                val px = cos(angle) * radiusTop
                val py = sin(angle) * radiusTop
                val _ = positions.add(qPos(px))
                val _ = positions.add(qPos(py))
                val _ = positions.add(qPos(ringZ.last()))
                val _ = normals.add(qNorm(0f))
                val _ = normals.add(qNorm(0f))
                val _ = normals.add(qNorm(1f))
                val _ = uvs.add(qUv(0.5f + px))
                val _ = uvs.add(qUv(0.5f + py))
            }
            for (s in 0 until sides) {
                val _ = tris.add(topCenterIdx)
                val _ = tris.add(topRingStart + s)
                val _ = tris.add(topRingStart + s + 1)
            }

            // Bottom cap
            val botCenterIdx = positions.size / 3
            val _ = positions.add(qPos(0f))
            val _ = positions.add(qPos(0f))
            val _ = positions.add(qPos(ringZ.first()))
            val _ = normals.add(qNorm(0f))
            val _ = normals.add(qNorm(0f))
            val _ = normals.add(qNorm(-1f))
            val _ = uvs.add(qUv(0.5f))
            val _ = uvs.add(qUv(0.5f))
            val botRingStart = positions.size / 3
            for (s in 0..sides) {
                val u = s.toFloat() / sides.toFloat()
                val angle = (u * 2.0 * PI).toFloat()
                val px = cos(angle) * radiusBot
                val py = sin(angle) * radiusBot
                val _ = positions.add(qPos(px))
                val _ = positions.add(qPos(py))
                val _ = positions.add(qPos(ringZ.first()))
                val _ = normals.add(qNorm(0f))
                val _ = normals.add(qNorm(0f))
                val _ = normals.add(qNorm(-1f))
                val _ = uvs.add(qUv(0.5f + px))
                val _ = uvs.add(qUv(0.5f + py))
            }
            for (s in 0 until sides) {
                val _ = tris.add(botCenterIdx)
                val _ = tris.add(botRingStart + s + 1)
                val _ = tris.add(botRingStart + s)
            }

            val submesh = mapOf(
                "Position" to u16LeBytes(positions),
                "Normal" to u16LeBytes(normals),
                "TexCoord0" to u16LeBytes(uvs),
                "TriangleList" to u16LeBytes(tris),
                "PositionDomain" to mapOf(
                    "Min" to listOf(-0.5, -0.5, -0.5),
                    "Max" to listOf(0.5, 0.5, 0.5),
                ),
                "TexCoord0Domain" to mapOf(
                    "Min" to listOf(0.0, 0.0),
                    "Max" to listOf(1.0, 1.0),
                ),
            )
            return LlsdBinary.encode(listOf(submesh))
        }

        /**
         * Builds a deterministic multi-LOD rigged LLMesh containing `high_lod`, `medium_lod`,
         * `low_lod`, `lowest_lod`, and `skin` blocks. Every LOD includes quantized `Position`,
         * `Normal`, `TexCoord0`, `TriangleList`, and per-vertex `Weights` referencing the
         * provided canonical Second Life skeleton [jointNames].
         */
        internal fun buildMultiLodRiggedLlMesh(
            variant: Int = 0,
            jointNames: List<String> = RIGGED_JOINT_SETS.first(),
        ): ByteArray {
            val variantIndex = ((variant % RIGGED_MESH_VARIANTS_PER_REGION) + RIGGED_MESH_VARIANTS_PER_REGION) %
                RIGGED_MESH_VARIANTS_PER_REGION
            val lodSpecs = listOf(
                Triple("high_lod", 16 + variantIndex * 2, 12 + variantIndex),
                Triple("medium_lod", 12 + variantIndex, 8 + (variantIndex / 2)),
                Triple("low_lod", 8, 6),
                Triple("lowest_lod", 6, 4),
            )
            val blocks = LinkedHashMap<String, ByteArray>(lodSpecs.size + 1)
            for ((lodName, lonSegments, latSegments) in lodSpecs) {
                blocks[lodName] = zlibCompress(
                    buildRiggedSphereLodBlock(
                        lonSegments = lonSegments,
                        latSegments = latSegments,
                        variantIndex = variantIndex,
                        jointCount = jointNames.size,
                    ),
                )
            }
            val skinMap = mapOf(
                "joint_names" to jointNames,
                "bind_shape_matrix" to IDENTITY_MATRIX_16,
                "inverse_bind_matrix" to List(jointNames.size) { IDENTITY_MATRIX_16 },
            )
            blocks["skin"] = zlibCompress(LlsdBinary.encode(skinMap))

            val headerMap = LinkedHashMap<String, Map<String, Int>>(blocks.size)
            val body = ByteArrayOutputStream()
            var offset = 0
            for ((name, block) in blocks) {
                headerMap[name] = mapOf("offset" to offset, "size" to block.size)
                body.write(block)
                offset += block.size
            }
            return LlsdBinary.encode(headerMap) + body.toByteArray()
        }

        private fun buildRiggedSphereLodBlock(
            lonSegments: Int,
            latSegments: Int,
            variantIndex: Int,
            jointCount: Int,
        ): ByteArray {
            val rows = latSegments + 1
            val cols = lonSegments + 1
            val vertexCount = rows * cols
            val positions = ArrayList<Int>(vertexCount * 3)
            val normals = ArrayList<Int>(vertexCount * 3)
            val uvs = ArrayList<Int>(vertexCount * 2)
            val weightsOut = ByteArrayOutputStream(vertexCount * 7)
            val scaleX = when (variantIndex) {
                0 -> 0.48f
                1 -> 0.34f
                2 -> 0.36f
                else -> 0.30f
            }
            val scaleY = when (variantIndex) {
                0 -> 0.44f
                1 -> 0.30f
                2 -> 0.32f
                else -> 0.38f
            }
            val scaleZ = 0.48f
            val safeJointCount = jointCount.coerceAtLeast(1)

            fun qPos(v: Float): Int = ((v + 0.5f) * 65535f).roundToInt().coerceIn(0, 65535)
            fun qNorm(v: Float): Int = (((v + 1f) * 0.5f) * 65535f).roundToInt().coerceIn(0, 65535)
            fun qUv(v: Float): Int = (v * 65535f).roundToInt().coerceIn(0, 65535)

            for (lat in 0..latSegments) {
                val v = lat.toFloat() / latSegments.toFloat()
                val phi = v * PI
                val sinPhi = sin(phi).toFloat()
                val cosPhi = cos(phi).toFloat()
                // Blend smoothly across the skeleton bones from z=-0.5 to z=+0.5.
                val zNorm = (0.5f * cosPhi + 0.5f).coerceIn(0f, 1f)
                val scaledBone = zNorm * (safeJointCount - 1)
                val boneA = scaledBone.toInt().coerceIn(0, safeJointCount - 1)
                val boneB = (boneA + 1).coerceAtMost(safeJointCount - 1)
                val fracB = (scaledBone - boneA).coerceIn(0f, 1f)
                val wA = ((1f - fracB) * 65535f).roundToInt().coerceIn(1, 65535)
                val wB = (65535 - wA).coerceIn(0, 65535)

                for (lon in 0..lonSegments) {
                    val u = lon.toFloat() / lonSegments.toFloat()
                    val theta = u * (2.0 * PI)
                    val nx = sinPhi * cos(theta).toFloat()
                    val ny = sinPhi * sin(theta).toFloat()
                    val nz = cosPhi
                    val px = nx * scaleX
                    val py = ny * scaleY
                    val pz = nz * scaleZ

                    val _ = positions.add(qPos(px))
                    val _ = positions.add(qPos(py))
                    val _ = positions.add(qPos(pz))

                    val _ = normals.add(qNorm(nx))
                    val _ = normals.add(qNorm(ny))
                    val _ = normals.add(qNorm(nz))

                    val _ = uvs.add(qUv(u))
                    val _ = uvs.add(qUv(v))

                    weightsOut.write(boneA and 0xFF)
                    weightsOut.write(wA and 0xFF)
                    weightsOut.write((wA ushr 8) and 0xFF)
                    if (boneB != boneA && wB > 0) {
                        weightsOut.write(boneB and 0xFF)
                        weightsOut.write(wB and 0xFF)
                        weightsOut.write((wB ushr 8) and 0xFF)
                    }
                    weightsOut.write(0xFF)
                }
            }

            val tris = ArrayList<Int>(latSegments * lonSegments * 6)
            for (lat in 0 until latSegments) {
                for (lon in 0 until lonSegments) {
                    val a = lat * cols + lon
                    val b = a + 1
                    val c = (lat + 1) * cols + lon
                    val d = c + 1
                    val _ = tris.add(a)
                    val _ = tris.add(c)
                    val _ = tris.add(b)
                    val _ = tris.add(b)
                    val _ = tris.add(c)
                    val _ = tris.add(d)
                }
            }

            val submesh = mapOf(
                "Position" to u16LeBytes(positions),
                "Normal" to u16LeBytes(normals),
                "TexCoord0" to u16LeBytes(uvs),
                "TriangleList" to u16LeBytes(tris),
                "Weights" to weightsOut.toByteArray(),
                "PositionDomain" to mapOf(
                    "Min" to listOf(-0.5, -0.5, -0.5),
                    "Max" to listOf(0.5, 0.5, 0.5),
                ),
                "TexCoord0Domain" to mapOf(
                    "Min" to listOf(0.0, 0.0),
                    "Max" to listOf(1.0, 1.0),
                ),
            )
            return LlsdBinary.encode(listOf(submesh))
        }

        private fun u16LeBytes(values: List<Int>): ByteArray {
            val out = ByteArray(values.size * 2)
            values.forEachIndexed { idx, v ->
                out[idx * 2] = (v and 0xFF).toByte()
                out[idx * 2 + 1] = ((v ushr 8) and 0xFF).toByte()
            }
            return out
        }
    }
}
