package app.linkpoint.viewer

import app.linkpoint.core.benchmark.CanonicalWorkloadTier
import app.linkpoint.core.benchmark.CanonicalWorkloads
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.mock.Wire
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
import app.linkpoint.core.scene.PARAMS_RENDER_MATERIAL
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.Vec3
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
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.Deflater
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Android-compatible loopback multi-region mock grid server for on-device instrumentation tests.
 *
 * Uses `java.net.ServerSocket` and `java.net.DatagramSocket` (avoiding `com.sun.net.httpserver`,
 * which is unavailable on the Android runtime). Serves deterministic regions where every region
 * exposes distinct texture UUIDs (encoded as valid JPEG 2000 codestreams via [J2kEncoder]) and
 * distinct LLMesh UUIDs so consecutive teleports force real native J2K decode, native texture
 * compression, GPU upload, and cache eviction churn.
 */
internal class AndroidLoopbackMultiRegionGrid(
    val workloadTier: CanonicalWorkloadTier = CanonicalWorkloads.tierById(CanonicalWorkloads.TELEPORT_CHURN_ID),
    regionCount: Int = 12,
    private val textureSizePx: Int = DEFAULT_TEXTURE_SIZE_PX,
    private val primTexturesPerRegion: Int = workloadTier.textureBudgetPerRegion,
    private val meshesPerRegion: Int = workloadTier.meshCount.coerceAtLeast(1),
    private val advertisedHost: String = "127.0.0.1",
    private val extraAvatarsPerRegion: Int = workloadTier.remoteAvatarCount,
    private val pbrMaterialsPerRegion: Int = workloadTier.pbrMaterialCount,
    private val particleEmittersPerRegion: Int = workloadTier.particleEmitterCount,
    private val animeshPerRegion: Int = workloadTier.animeshCount,
) : AutoCloseable {

    data class SoakRegion(
        val index: Int,
        val name: String,
        val gridX: Int,
        val gridY: Int,
        val primTextureIds: List<UUID>,
        val terrainTextureIds: List<UUID>,
        val meshAssetIds: List<UUID>,
        val pbrMaterialIds: List<UUID>,
        val riggedMeshAssetIds: List<UUID>,
        val textureSizePx: Int,
        val extraAvatarCount: Int = 0,
        val particleEmitterCount: Int = 0,
        val animeshCount: Int = 0,
    ) {
        val meshAssetId: UUID
            get() = meshAssetIds.first()

        val regionHandle: Long
            get() = ((gridX.toLong() * 256L) shl 32) or (gridY.toLong() * 256L)

        // prims + static meshes + animeshCount rigged Animesh meshes + 1 self avatar +
        // 1 rigged BoM avatar attachment + 2 objects (avatar + rigged BoM attachment) per extra remote avatar
        val expectedObjectCount: Int
            get() = primTextureIds.size + meshAssetIds.size + animeshCount + 2 + (extraAvatarCount * 2)

        val uncompressedPrimTextureBytes: Long
            get() = primTextureIds.size.toLong() * textureSizePx.toLong() * textureSizePx.toLong() * 4L

        val uncompressedTotalTextureBytes: Long
            get() = (primTextureIds.size + terrainTextureIds.size).toLong() *
                textureSizePx.toLong() * textureSizePx.toLong() * 4L
    }

    val agentId: UUID = UUID.fromString("11111111-2222-3333-4444-555555555555")
    val sessionId: UUID = UUID.fromString("66666666-7777-8888-9999-000000000000")
    val circuitCode: Int = 424242

    private val effectivePrimTexturesPerRegion = primTexturesPerRegion.coerceAtLeast(1)
    private val effectiveMeshesPerRegion = meshesPerRegion.coerceAtLeast(1)
    private val effectiveExtraAvatarsPerRegion = extraAvatarsPerRegion.coerceAtLeast(0)
    private val effectivePbrMaterialsPerRegion = pbrMaterialsPerRegion.coerceAtLeast(0)
    private val effectiveParticleEmittersPerRegion = particleEmittersPerRegion.coerceIn(
        0,
        effectivePrimTexturesPerRegion + effectiveMeshesPerRegion,
    )
    private val effectiveAnimeshPerRegion = animeshPerRegion.coerceAtLeast(0)
    internal val regionLocalIdStride: Long = LiveThermalSoakConfig.computeRegionLocalIdStride(
        primTexturesPerRegion = effectivePrimTexturesPerRegion,
        meshesPerRegion = effectiveMeshesPerRegion,
        extraAvatarsPerRegion = effectiveExtraAvatarsPerRegion,
        animeshPerRegion = effectiveAnimeshPerRegion,
        minStride = REGION_LOCAL_ID_STRIDE,
    )

    val regions: List<SoakRegion> = List(regionCount.coerceAtLeast(2)) { idx ->
        SoakRegion(
            index = idx,
            name = "Soak Region %02d".format(idx),
            gridX = 1000 + idx,
            gridY = 1001,
            primTextureIds = List(effectivePrimTexturesPerRegion) { slot ->
                regionUuid(0xC0C0C0C0L, idx, slot + 1)
            },
            terrainTextureIds = List(4) { slot -> regionUuid(0xC0C0C0C1L, idx, slot + 1) },
            meshAssetIds = List(effectiveMeshesPerRegion) { slot ->
                regionUuid(0xD0D0D0D0L, idx, slot + 1)
            },
            pbrMaterialIds = List(effectivePbrMaterialsPerRegion) { slot ->
                regionUuid(0xE0E0E0E0L, idx, slot + 1)
            },
            riggedMeshAssetIds = List(2) { slot ->
                regionUuid(0xD0D0D0D2L, idx, slot + 1)
            },
            textureSizePx = textureSizePx,
            extraAvatarCount = effectiveExtraAvatarsPerRegion,
            particleEmitterCount = effectiveParticleEmittersPerRegion,
            animeshCount = effectiveAnimeshPerRegion,
        )
    }

    private val regionByHandle: Map<Long, SoakRegion> = regions.associateBy { it.regionHandle }
    private val regionByLowerName: Map<String, SoakRegion> = regions.associateBy { it.name.lowercase() }
    private val textureSeedBandStride: Int = maxOf(64, effectivePrimTexturesPerRegion + 4)
    private val textureSeedById: Map<UUID, Int> = buildMap {
        for (region in regions) {
            val seedBand = region.index % J2K_SEED_BANDS
            region.primTextureIds.forEachIndexed { slot, id ->
                val _ = put(id, seedBand * textureSeedBandStride + slot + 1)
            }
            region.terrainTextureIds.forEachIndexed { slot, id ->
                val _ = put(id, seedBand * textureSeedBandStride + effectivePrimTexturesPerRegion + slot + 1)
            }
        }
    }
    private val meshPayloads: List<ByteArray> = listOf(
        buildSubdividedSphereLlMesh(stacks = 6, slices = 8),
        buildSubdividedCylinderLlMesh(segments = 16, rings = 3),
        buildSubdividedTorusLlMesh(majorSegments = 12, minorSegments = 8),
        buildSubdividedObeliskLlMesh(sides = 12, tiers = 4),
    )
    private val meshVariantById: Map<UUID, Int> = buildMap {
        for (region in regions) {
            region.meshAssetIds.forEachIndexed { slot, id ->
                val _ = put(id, (region.index + slot) % meshPayloads.size)
            }
        }
    }
    private val riggedMeshIds: Set<UUID> = buildSet {
        for (region in regions) {
            for (id in region.riggedMeshAssetIds) {
                val _ = add(id)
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
                val textures = buildMap {
                    val _ = put(TextureSlot.BASE_COLOR, baseTex)
                    val _ = put(TextureSlot.NORMAL, normalTex)
                    val _ = put(TextureSlot.METALLIC_ROUGHNESS, mrTex)
                    val _ = put(TextureSlot.OCCLUSION, mrTex)
                }
                val gltf = GltfMaterial(
                    baseColor = floatArrayOf(
                        0.76f + (slot % 2) * 0.16f,
                        0.70f + ((slot + 1) % 2) * 0.14f,
                        0.66f + (slot % 2) * 0.18f,
                        1.0f,
                    ),
                    metallicFactor = if (slot % 2 == 0) 0.2f else 0.8f,
                    roughnessFactor = 0.2f + (slot % 4) * 0.2f,
                    emissive = floatArrayOf(0f, 0f, 0f),
                    alphaMode = AlphaMode.OPAQUE,
                    alphaCutoff = 0.5f,
                    doubleSided = false,
                    textures = textures,
                    normalScale = 1.0f,
                    occlusionStrength = 0.85f,
                )
                val envelope = mapOf(
                    "version" to "1.1",
                    "type" to GltfMaterial.ASSET_TYPE,
                    "data" to gltf.toGltfJson(),
                )
                val _ = put(matId, LlsdBinary.encode(envelope))
            }
        }
    }
    private val encodedTextureBySeed = ConcurrentHashMap<Int, ByteArray>()

    private lateinit var httpServer: ServerSocket
    private lateinit var udpSocket: DatagramSocket
    private val httpExecutor = Executors.newCachedThreadPool()
    private val prewarmExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "soak-grid-j2k-prewarm").apply { isDaemon = true }
    }

    @Volatile private var running: Boolean = false

    @Volatile private var clientAddress: java.net.SocketAddress? = null

    @Volatile private var activeRegionIndex: Int = 0
    private val sequenceNumber = AtomicInteger(0)
    private val scenarioGeneration = AtomicInteger(0)
    private val eqPollsByRegion = ConcurrentHashMap<Int, AtomicInteger>()

    val textureRequests = CopyOnWriteArrayList<String>()
    val meshRequests = CopyOnWriteArrayList<String>()
    val pbrMaterialRequests = CopyOnWriteArrayList<String>()
    val teleportHistory = CopyOnWriteArrayList<String>()
    val particleObjectCount = AtomicInteger(0)

    val loginUrl: String
        get() = "http://$advertisedHost:${httpServer.localPort}/login"

    val activeRegion: SoakRegion
        get() = regions[activeRegionIndex.coerceIn(0, regions.lastIndex)]

    fun start(): AndroidLoopbackMultiRegionGrid {
        httpServer = ServerSocket()
        httpServer.reuseAddress = true
        httpServer.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
        udpSocket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply {
            soTimeout = 200
        }
        running = true
        Thread(::httpAcceptLoop, "soak-grid-http").apply {
            isDaemon = true
            start()
        }
        Thread(::udpLoop, "soak-grid-udp").apply {
            isDaemon = true
            start()
        }
        prewarmTexturePayloads()
        return this
    }

    private fun prewarmTexturePayloads() {
        val uniqueSeeds = textureSeedById.values.toSortedSet()
        val _ = runCatching {
            prewarmExecutor.execute {
                for (seed in uniqueSeeds) {
                    if (!running) return@execute
                    val _ = encodedTextureBySeed.computeIfAbsent(seed) { encodeSyntheticJ2k(it) }
                }
            }
        }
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
            if (contentLength > 0) {
                val discard = ByteArray(contentLength.coerceAtMost(65_536))
                var remaining = contentLength
                while (remaining > 0) {
                    val read = input.read(discard, 0, remaining.coerceAtMost(discard.size))
                    if (read <= 0) break
                    remaining -= read
                }
            }

            val path = fullTarget.substringBefore('?')
            val query = fullTarget.substringAfter('?', "")
            when (path) {
                "/login" -> writeHttpResponse(s, 200, "text/xml", loginResponseXml().toByteArray(Charsets.UTF_8))

                "/seed" -> {
                    val regionParam = query.substringAfter("region=", "").substringBefore('&').toIntOrNull()
                    val eqSuffix = if (regionParam != null) "?region=$regionParam" else ""
                    val base = "http://$advertisedHost:${httpServer.localPort}"
                    val caps = mapOf(
                        "EventQueueGet" to "$base/eq$eqSuffix",
                        "GetTexture" to "$base/tex",
                        "GetMesh2" to "$base/mesh",
                        "ExtEnvironment" to "$base/env",
                        "ViewerAsset" to "$base/asset",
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
                    val idStr = query.substringAfter("texture_id=", "").substringBefore('&')
                    textureRequests += idStr
                    val uuid = runCatching { UUID.fromString(idStr) }.getOrNull()
                    val seed = uuid?.let { textureSeedById[it] }
                    if (uuid == null || seed == null) {
                        writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                    } else {
                        val payload = encodedTextureBySeed.computeIfAbsent(seed) { encodeSyntheticJ2k(it) }
                        writeHttpResponse(s, 200, "image/x-j2c", payload)
                    }
                }

                "/mesh" -> {
                    val idStr = query.substringAfter("mesh_id=", "").substringBefore('&')
                    meshRequests += idStr
                    val uuid = runCatching { UUID.fromString(idStr) }.getOrNull()
                    val variant = uuid?.let { meshVariantById[it] }
                    when {
                        uuid != null && uuid in riggedMeshIds -> {
                            writeHttpResponse(s, 200, "application/vnd.ll.mesh", SHARED_RIGGED_MULTI_LOD_MESH)
                        }

                        uuid != null && variant != null -> {
                            writeHttpResponse(s, 200, "application/vnd.ll.mesh", meshPayloads[variant])
                        }

                        else -> writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                    }
                }

                "/asset" -> {
                    val materialIdStr = queryParam(query, "material_id")
                    val textureIdStr = queryParam(query, "texture_id")
                    val meshIdStr = queryParam(query, "mesh_id")
                    when {
                        materialIdStr != null -> {
                            pbrMaterialRequests += materialIdStr
                            val uuid = runCatching { UUID.fromString(materialIdStr) }.getOrNull()
                            val payload = uuid?.let { pbrMaterialPayloads[it] }
                            if (payload != null) {
                                writeHttpResponse(s, 200, "application/llsd+binary", payload)
                            } else {
                                writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                            }
                        }

                        textureIdStr != null -> {
                            textureRequests += textureIdStr
                            val uuid = runCatching { UUID.fromString(textureIdStr) }.getOrNull()
                            val seed = uuid?.let { textureSeedById[it] }
                            if (seed != null) {
                                val payload = encodedTextureBySeed.computeIfAbsent(seed) { encodeSyntheticJ2k(it) }
                                writeHttpResponse(s, 200, "image/x-j2c", payload)
                            } else {
                                writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                            }
                        }

                        meshIdStr != null -> {
                            meshRequests += meshIdStr
                            val uuid = runCatching { UUID.fromString(meshIdStr) }.getOrNull()
                            val variant = uuid?.let { meshVariantById[it] }
                            when {
                                uuid != null && uuid in riggedMeshIds -> {
                                    writeHttpResponse(s, 200, "application/vnd.ll.mesh", SHARED_RIGGED_MULTI_LOD_MESH)
                                }

                                uuid != null && variant != null -> {
                                    writeHttpResponse(s, 200, "application/vnd.ll.mesh", meshPayloads[variant])
                                }

                                else -> writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                            }
                        }

                        else -> writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                    }
                }

                else -> writeHttpResponse(s, 404, "text/plain", ByteArray(0))
            }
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
            <member><name>first_name</name><value><string>Soak</string></value></member>
            <member><name>last_name</name><value><string>Resident</string></value></member>
            <member><name>region_x</name><value><i4>$regionX</i4></value></member>
            <member><name>region_y</name><value><i4>$regionY</i4></value></member>
            <member><name>message</name><value><string>Welcome to Android loopback multi-region soak grid</string></value></member>
            <member><name>inventory-root</name><value><array><data><value><struct>
              <member><name>folder_id</name><value><string>$invRoot</string></value></member></struct></value></data></array></value></member>
            </struct></value></param></params></methodResponse>"""
    }

    private fun send(message: Outgoing, target: java.net.SocketAddress? = clientAddress) {
        // Publish #665: replies/scene streams are pinned to the socket
        // that asked (CompleteAgentMovement / request sender). All mock
        // regions share this one UDP socket, and the origin circuit's
        // delayed PacketAck flush used to flip clientAddress back, so
        // RegionHandshake/scene went to the dead origin socket and the
        // client never settled in the destination region.
        val target = target ?: return
        val encoded = PacketCodec.encode(
            sequenceNumber.incrementAndGet(),
            if (message.reliable) PacketFlags.RELIABLE else 0,
            message.id,
            message.body,
        )
        try {
            udpSocket.send(DatagramPacket(encoded, encoded.size, target))
        } catch (_: IOException) {
        }
    }

    private fun udpLoop() {
        val buf = ByteArray(2048)
        while (running) {
            val dp = DatagramPacket(buf, buf.size)
            try {
                udpSocket.receive(dp)
                val sender = dp.socketAddress
                val packet = PacketCodec.decode(buf, dp.length)
                if (packet.reliable) {
                    send(Messages.packetAck(listOf(packet.sequence)), sender)
                }
                when (packet.messageId) {
                    Msg.CompleteAgentMovement -> {
                        clientAddress = sender
                        val region = activeRegion
                        val gen = scenarioGeneration.incrementAndGet()
                        Thread({ streamRegionScene(region, gen, sender) }, "soak-scene-${region.index}").apply {
                            isDaemon = true
                            start()
                        }
                    }

                    Msg.AgentWearablesRequest -> {
                        send(Outgoing(Msg.AgentWearablesUpdate, WireWriter().uuid(agentId).uuid(sessionId).u32(1).u8(0).toByteArray(), false), sender)
                    }

                    Msg.MapNameRequest -> {
                        val r = WireReader(packet.body)
                        r.uuid()
                        r.uuid()
                        r.u32()
                        r.u32()
                        r.bool()
                        val query = r.str1().trim().lowercase()
                        val matches = regionByLowerName[query]?.let(::listOf)
                            ?: regions.filter { it.name.lowercase().contains(query) }.take(255)
                        val w = WireWriter().uuid(agentId).u32(0L).u8(matches.size)
                        for (region in matches) {
                            w.u16(region.gridX)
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
                        val r = WireReader(packet.body)
                        r.uuid()
                        r.uuid()
                        val handle = r.u64()
                        val target = regionByHandle[handle] ?: activeRegion
                        activeRegionIndex = target.index
                        teleportHistory += target.name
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
                        send(Outgoing(Msg.LogoutReply, WireWriter().uuid(agentId).uuid(sessionId).u8(1).uuid(UUID(0, 0)).toByteArray(), false), sender)
                    }
                }
            } catch (_: SocketTimeoutException) {
            } catch (_: IOException) {
                if (!running) return
            }
        }
    }

    private fun streamRegionScene(region: SoakRegion, generation: Int, target: java.net.SocketAddress) {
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
                false,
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
        repeat(4) { hs.uuid(UUID(0, 0)) }
        region.terrainTextureIds.forEach { hs.uuid(it) }
        listOf(16f, 16f, 18f, 18f).forEach { hs.f32(it) }
        listOf(24f, 24f, 24f, 24f).forEach { hs.f32(it) }
        send(Outgoing(Msg.RegionHandshake, hs.toByteArray(), false), target)

        if (generation != scenarioGeneration.get()) return

        // Stream all textured prims (with PBR materials and particle emitters on configured subsets) +
        // static meshes + configured Animesh rigged multi-LOD objects + self avatar (with BoM baked
        // textures + animation) + 1 rigged BoM avatar attachment + optional rigged remote avatars.
        val localIdBase = 100L + region.index * regionLocalIdStride
        var remainingParticles = region.particleEmitterCount
        fun nextParticleBlock(texId: UUID): ByteArray = if (remainingParticles > 0) {
            remainingParticles -= 1
            val _ = particleObjectCount.incrementAndGet()
            Wire.particleBlock(textureId = texId)
        } else {
            ByteArray(0)
        }
        region.primTextureIds.forEachIndexed { idx, texId ->
            if (generation != scenarioGeneration.get()) return
            val x = 128f + (idx / 4) * 2.0f
            val y = 122f + ((idx % 4) - 1.5f) * 1.2f
            val z = 25f + (idx % 2) * 1.2f
            val localId = localIdBase + idx
            val pbrMaterialId = if (idx % 3 == 0 && region.pbrMaterialIds.isNotEmpty()) {
                region.pbrMaterialIds[idx % region.pbrMaterialIds.size]
            } else {
                null
            }
            send(
                Outgoing(
                    Msg.ObjectUpdate,
                    encodeFullObjectUpdate(
                        localId = localId,
                        fullId = regionUuid(0x12340000L, region.index, idx + 1),
                        pcode = PCode.PRIM,
                        position = Vec3(x, y, z),
                        scale = Vec3(2.0f, 2.0f, 2.0f),
                        textureEntry = encodeSingleTextureEntry(texId),
                        meshAssetId = null,
                        pbrMaterialId = pbrMaterialId,
                        particleBlock = nextParticleBlock(texId),
                    ),
                    false,
                ),
                target,
            )
        }
        region.meshAssetIds.forEachIndexed { meshIdx, meshId ->
            if (generation != scenarioGeneration.get()) return
            val x = 127f + meshIdx * 2.2f
            val y = 120f + meshIdx * 1.5f
            val localId = localIdBase + region.primTextureIds.size.toLong() + meshIdx.toLong()
            val texId = region.primTextureIds[meshIdx % region.primTextureIds.size]
            val pbrMaterialId = if (meshIdx % 2 == 0 && region.pbrMaterialIds.isNotEmpty()) {
                region.pbrMaterialIds[meshIdx % region.pbrMaterialIds.size]
            } else {
                null
            }
            send(
                Outgoing(
                    Msg.ObjectUpdate,
                    encodeFullObjectUpdate(
                        localId = localId,
                        fullId = regionUuid(0x12340001L, region.index, meshIdx + 1),
                        pcode = PCode.PRIM,
                        position = Vec3(x, y, 27.5f),
                        scale = Vec3(2.6f, 2.6f, 2.6f),
                        textureEntry = encodeSingleTextureEntry(texId),
                        meshAssetId = meshId,
                        pbrMaterialId = pbrMaterialId,
                        particleBlock = nextParticleBlock(texId),
                    ),
                    false,
                ),
                target,
            )
        }
        val animeshLocalIdBase = localIdBase + region.primTextureIds.size.toLong() + region.meshAssetIds.size.toLong()
        for (animeshIdx in 0 until region.animeshCount) {
            if (generation != scenarioGeneration.get()) return
            val animeshLocalId = animeshLocalIdBase + animeshIdx.toLong()
            val animeshFullId = regionUuid(0x12340002L, region.index, animeshIdx + 1)
            val angle = (animeshIdx.toDouble() / region.animeshCount.coerceAtLeast(1).toDouble()) * (2.0 * PI)
            val offsetX = if (region.animeshCount > 1) (cos(angle) * 3.5).toFloat() else 0f
            val offsetY = if (region.animeshCount > 1) (sin(angle) * 3.5).toFloat() else 0f
            val animeshTexId = region.primTextureIds[animeshIdx % region.primTextureIds.size]
            val animeshMeshId = region.riggedMeshAssetIds[animeshIdx % region.riggedMeshAssetIds.size]
            val animeshPbrMaterialId = if (region.pbrMaterialIds.isNotEmpty()) {
                region.pbrMaterialIds[animeshIdx % region.pbrMaterialIds.size]
            } else {
                null
            }
            send(
                Outgoing(
                    Msg.ObjectUpdate,
                    encodeFullObjectUpdate(
                        localId = animeshLocalId,
                        fullId = animeshFullId,
                        pcode = PCode.PRIM,
                        position = Vec3(128.5f + offsetX, 121.5f + offsetY, 26.5f),
                        scale = Vec3(1.1f, 1.1f, 1.8f),
                        textureEntry = encodeSingleTextureEntry(animeshTexId),
                        meshAssetId = animeshMeshId,
                        pbrMaterialId = animeshPbrMaterialId,
                        isAnimesh = true,
                    ),
                    false,
                ),
                target,
            )
            send(
                Outgoing(
                    Msg.ObjectAnimation,
                    encodeObjectAnimation(animeshFullId, listOf(AvatarAnimations.WALK_ID)),
                    false,
                ),
                target,
            )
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
                    textureEntry = ByteArray(0),
                    meshAssetId = null,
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
                    bakedTextures = buildBomBakedTextureMap(region.primTextureIds),
                    defaultTextureId = region.primTextureIds.first(),
                ),
                false,
            ),
            target,
        )
        send(
            Outgoing(
                Msg.AvatarAnimation,
                encodeAvatarAnimation(agentId, listOf(AvatarAnimations.STAND_ID)),
                false,
            ),
            target,
        )
        val attachmentLocalId = animeshLocalIdBase + region.animeshCount.toLong()
        send(
            Outgoing(
                Msg.ObjectUpdate,
                encodeFullObjectUpdate(
                    localId = attachmentLocalId,
                    fullId = regionUuid(0x12340003L, region.index, 1),
                    pcode = PCode.PRIM,
                    position = Vec3(0f, 0f, 0f),
                    scale = Vec3(0.6f, 0.45f, 0.9f),
                    textureEntry = encodeSingleTextureEntry(AvatarTextureSlots.BOM_UPPER),
                    meshAssetId = region.riggedMeshAssetIds.last(),
                    pbrMaterialId = region.pbrMaterialIds.lastOrNull(),
                    state = ATTACHMENT_POINT_CHEST,
                    parentId = 40L,
                ),
                false,
            ),
            target,
        )
        for (avatarIdx in 0 until region.extraAvatarCount) {
            if (generation != scenarioGeneration.get()) return
            val remoteAvatarLocalId = attachmentLocalId + 1L + (avatarIdx.toLong() * 2L)
            val remoteAttachmentLocalId = remoteAvatarLocalId + 1L
            val remoteAvatarId = regionUuid(0x12340004L, region.index, avatarIdx + 1)
            val remoteAttachmentId = regionUuid(0x12340005L, region.index, avatarIdx + 1)
            val angle = (avatarIdx.toDouble() / region.extraAvatarCount.coerceAtLeast(1).toDouble()) * (2.0 * PI)
            val radius = 4.5f + (avatarIdx % 3) * 1.4f
            val avatarX = 122f + (cos(angle).toFloat() * radius)
            val avatarY = 122f + (sin(angle).toFloat() * radius)
            val avatarZ = 26f
            val rotatedTextures = List(region.primTextureIds.size) { slot ->
                region.primTextureIds[(slot + avatarIdx) % region.primTextureIds.size]
            }
            send(
                Outgoing(
                    Msg.ObjectUpdate,
                    encodeFullObjectUpdate(
                        localId = remoteAvatarLocalId,
                        fullId = remoteAvatarId,
                        pcode = PCode.AVATAR,
                        position = Vec3(avatarX, avatarY, avatarZ),
                        scale = Vec3(0.45f, 0.6f, 1.9f),
                        textureEntry = ByteArray(0),
                        meshAssetId = null,
                    ),
                    false,
                ),
                target,
            )
            send(
                Outgoing(
                    Msg.AvatarAppearance,
                    encodeAvatarAppearance(
                        avatarId = remoteAvatarId,
                        bakedTextures = buildBomBakedTextureMap(rotatedTextures),
                        defaultTextureId = rotatedTextures.first(),
                    ),
                    false,
                ),
                target,
            )
            val animId = if (avatarIdx % 2 == 0) AvatarAnimations.WALK_ID else AvatarAnimations.STAND_ID
            send(
                Outgoing(
                    Msg.AvatarAnimation,
                    encodeAvatarAnimation(remoteAvatarId, listOf(animId)),
                    false,
                ),
                target,
            )
            send(
                Outgoing(
                    Msg.ObjectUpdate,
                    encodeFullObjectUpdate(
                        localId = remoteAttachmentLocalId,
                        fullId = remoteAttachmentId,
                        pcode = PCode.PRIM,
                        position = Vec3(0f, 0f, 0f),
                        scale = Vec3(0.6f, 0.45f, 0.9f),
                        textureEntry = encodeSingleTextureEntry(AvatarTextureSlots.BOM_UPPER),
                        meshAssetId = region.riggedMeshAssetIds[avatarIdx % region.riggedMeshAssetIds.size],
                        pbrMaterialId = if (region.pbrMaterialIds.isNotEmpty()) {
                            region.pbrMaterialIds[avatarIdx % region.pbrMaterialIds.size]
                        } else {
                            null
                        },
                        state = ATTACHMENT_POINT_CHEST,
                        parentId = remoteAvatarLocalId,
                    ),
                    false,
                ),
                target,
            )
        }
    }

    private fun encodeSyntheticJ2k(seed: Int): ByteArray {
        val w = textureSizePx
        val h = textureSizePx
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

    override fun close() {
        running = false
        val _ = runCatching { udpSocket.close() }
        val _ = runCatching { httpServer.close() }
        val _ = runCatching { httpExecutor.shutdownNow() }
        val _ = runCatching { prewarmExecutor.shutdownNow() }
    }

    companion object {
        const val DEFAULT_TEXTURE_SIZE_PX: Int = 256
        private const val ATTACHMENT_POINT_CHEST: Int = 1
        private const val J2K_SEED_BANDS: Int = 2
        private const val REGION_LOCAL_ID_STRIDE: Long = 64L
        private val RIGGED_JOINT_NAMES: List<String> = listOf("mPelvis", "mTorso", "mChest", "mHead")
        private val IDENTITY_MATRIX_16: List<Double> = listOf(
            1.0, 0.0, 0.0, 0.0,
            0.0, 1.0, 0.0, 0.0,
            0.0, 0.0, 1.0, 0.0,
            0.0, 0.0, 0.0, 1.0,
        )
        private val SHARED_RIGGED_MULTI_LOD_MESH: ByteArray = buildMultiLodRiggedLlMesh()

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

        private fun buildBomBakedTextureMap(textures: List<UUID>): Map<Int, UUID> {
            val count = textures.size.coerceAtLeast(1)
            return mapOf(
                AvatarTextureSlots.HEAD_BAKED to textures[0 % count],
                AvatarTextureSlots.UPPER_BAKED to textures[1 % count],
                AvatarTextureSlots.LOWER_BAKED to textures[2 % count],
                AvatarTextureSlots.EYES_BAKED to textures[3 % count],
                AvatarTextureSlots.HAIR_BAKED to textures[4 % count],
            )
        }

        private fun encodeAvatarAnimation(
            avatarId: UUID,
            animationIds: List<UUID>,
        ): ByteArray {
            val w = WireWriter().uuid(avatarId).u8(animationIds.size)
            animationIds.forEachIndexed { idx, animId ->
                val _ = w.uuid(animId).s32(idx + 1)
            }
            val _ = w.u8(animationIds.size)
            repeat(animationIds.size) {
                val _ = w.uuid(avatarId)
            }
            return w.toByteArray()
        }

        private fun encodeObjectAnimation(
            objectId: UUID,
            animationIds: List<UUID>,
        ): ByteArray {
            val w = WireWriter().uuid(objectId).u8(animationIds.size)
            animationIds.forEachIndexed { idx, animId ->
                val _ = w.uuid(animId).s32(idx + 1)
            }
            return w.toByteArray()
        }

        private fun encodeAvatarAppearance(
            avatarId: UUID,
            bakedTextures: Map<Int, UUID>,
            defaultTextureId: UUID,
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
                .u8(0)
                .u8(1).u8(1).s32(1).u32(0L)
                .u8(1).vec3(0f, 0f, 0f)
                .u8(0)
                .toByteArray()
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

        private fun buildMultiLodRiggedLlMesh(): ByteArray {
            val lodSpecs = listOf(
                Triple("high_lod", 12, 8),
                Triple("medium_lod", 8, 6),
                Triple("low_lod", 6, 4),
                Triple("lowest_lod", 4, 3),
            )
            val blocks = LinkedHashMap<String, ByteArray>(lodSpecs.size + 1)
            for ((lodName, lonSegments, latSegments) in lodSpecs) {
                blocks[lodName] = zlibCompress(buildRiggedSphereLodBlock(lonSegments, latSegments))
            }
            val skinMap = mapOf(
                "joint_names" to RIGGED_JOINT_NAMES,
                "bind_shape_matrix" to IDENTITY_MATRIX_16,
                "inverse_bind_matrix" to List(RIGGED_JOINT_NAMES.size) { IDENTITY_MATRIX_16 },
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

        private fun buildRiggedSphereLodBlock(lonSegments: Int, latSegments: Int): ByteArray {
            val rows = latSegments + 1
            val cols = lonSegments + 1
            val vertexCount = rows * cols
            val positions = ArrayList<Int>(vertexCount * 3)
            val normals = ArrayList<Int>(vertexCount * 3)
            val uvs = ArrayList<Int>(vertexCount * 2)
            val weightsOut = ByteArrayOutputStream(vertexCount * 7)

            fun qPos(v: Float): Int = ((v + 0.5f) * 65535f).roundToInt().coerceIn(0, 65535)
            fun qNorm(v: Float): Int = (((v + 1f) * 0.5f) * 65535f).roundToInt().coerceIn(0, 65535)
            fun qUv(v: Float): Int = (v * 65535f).roundToInt().coerceIn(0, 65535)

            for (lat in 0..latSegments) {
                val v = lat.toFloat() / latSegments.toFloat()
                val phi = v * PI
                val sinPhi = sin(phi).toFloat()
                val cosPhi = cos(phi).toFloat()
                val zNorm = (0.5f * cosPhi + 0.5f).coerceIn(0f, 1f)
                val scaledBone = zNorm * (RIGGED_JOINT_NAMES.size - 1)
                val boneA = scaledBone.toInt().coerceIn(0, RIGGED_JOINT_NAMES.size - 1)
                val boneB = (boneA + 1).coerceAtMost(RIGGED_JOINT_NAMES.size - 1)
                val fracB = (scaledBone - boneA).coerceIn(0f, 1f)
                val wA = ((1f - fracB) * 65535f).roundToInt().coerceIn(1, 65535)
                val wB = (65535 - wA).coerceIn(0, 65535)

                for (lon in 0..lonSegments) {
                    val u = lon.toFloat() / lonSegments.toFloat()
                    val theta = u * (2.0 * PI)
                    val nx = sinPhi * cos(theta).toFloat()
                    val ny = sinPhi * sin(theta).toFloat()
                    val nz = cosPhi
                    val _ = positions.add(qPos(nx * 0.48f))
                    val _ = positions.add(qPos(ny * 0.48f))
                    val _ = positions.add(qPos(nz * 0.48f))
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

        private fun regionUuid(prefix: Long, regionIndex: Int, slot: Int): UUID {
            val hi = ((prefix and 0xFFFFFFFFL) shl 32) or ((regionIndex.toLong() and 0xFFFFL) shl 16) or 0x4000L
            val lo = (0x8000L shl 48) or (slot.toLong() and 0xFFFFFFFFFFFFL)
            return UUID(hi, lo)
        }

        private fun encodeSingleTextureEntry(textureId: UUID): ByteArray {
            val out = ByteArrayOutputStream(64)
            fun section(defaultBytes: ByteArray) {
                out.write(defaultBytes)
                out.write(0)
            }
            val oneFloat = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(1f).array()
            val zeroS16 = byteArrayOf(0, 0)
            section(WireWriter().uuid(textureId).toByteArray())
            section(byteArrayOf(0, 0, 0, 0)) // inverted white RGBA
            section(oneFloat) // repeatU
            section(oneFloat) // repeatV
            section(zeroS16) // offsetU
            section(zeroS16) // offsetV
            section(zeroS16) // rotation
            section(byteArrayOf(0)) // material/fullbright
            section(byteArrayOf(0)) // media
            section(byteArrayOf(0)) // glow
            return out.toByteArray()
        }

        private fun encodeFullObjectUpdate(
            localId: Long,
            fullId: UUID,
            pcode: Int,
            position: Vec3,
            scale: Vec3,
            textureEntry: ByteArray,
            meshAssetId: UUID?,
            pbrMaterialId: UUID? = null,
            state: Int = 0,
            parentId: Long = 0L,
            isAnimesh: Boolean = false,
            particleBlock: ByteArray = ByteArray(0),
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
            if (meshAssetId != null) {
                extraBlocks += 0x30 to WireWriter().uuid(meshAssetId).u8(5).toByteArray()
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

        private fun encodeLlMesh(
            verts: List<Triple<Float, Float, Float>>,
            tris: List<Int>,
        ): ByteArray {
            fun q(v: Float) = ((v + 0.5f) * 65535f).roundToInt().coerceIn(0, 65535)
            val pos = ArrayList<Int>(verts.size * 3)
            for ((x, y, z) in verts) {
                pos += q(x)
                pos += q(y)
                pos += q(z)
            }
            val sub = BinaryLlsdBuilder()
                .arr(1).map(3)
                .key("Position").bin(u16LeBytes(pos))
                .key("TriangleList").bin(u16LeBytes(tris))
                .key("PositionDomain").map(2)
                .key("Min").arr(3).real(-0.5).real(-0.5).real(-0.5).endArr()
                .key("Max").arr(3).real(0.5).real(0.5).real(0.5).endArr()
                .endMap().endMap().endArr().bytes()
            val deflater = Deflater()
            deflater.setInput(sub)
            deflater.finish()
            val comp = ByteArrayOutputStream()
            val buf = ByteArray(1024)
            while (!deflater.finished()) {
                comp.write(buf, 0, deflater.deflate(buf))
            }
            deflater.end()
            val block = comp.toByteArray()
            val header = BinaryLlsdBuilder()
                .map(1)
                .key("high_lod").map(2)
                .key("offset").int(0)
                .key("size").int(block.size)
                .endMap().endMap().bytes()
            return header + block
        }

        private fun buildSubdividedSphereLlMesh(stacks: Int, slices: Int): ByteArray {
            val verts = ArrayList<Triple<Float, Float, Float>>()
            val tris = ArrayList<Int>()
            for (i in 0..stacks) {
                val phi = PI * i.toDouble() / stacks.toDouble()
                val sinPhi = sin(phi)
                val cosPhi = cos(phi)
                for (j in 0 until slices) {
                    val theta = 2.0 * PI * j.toDouble() / slices.toDouble()
                    val x = (0.48 * sinPhi * cos(theta)).toFloat()
                    val y = (0.48 * sinPhi * sin(theta)).toFloat()
                    val z = (0.48 * cosPhi).toFloat()
                    verts += Triple(x, y, z)
                }
            }
            for (i in 0 until stacks) {
                for (j in 0 until slices) {
                    val nextJ = (j + 1) % slices
                    val a = i * slices + j
                    val b = i * slices + nextJ
                    val c = (i + 1) * slices + j
                    val d = (i + 1) * slices + nextJ
                    tris += listOf(a, c, b, b, c, d)
                }
            }
            return encodeLlMesh(verts, tris)
        }

        private fun buildSubdividedCylinderLlMesh(segments: Int, rings: Int): ByteArray {
            val verts = ArrayList<Triple<Float, Float, Float>>()
            val tris = ArrayList<Int>()
            for (r in 0..rings) {
                val z = -0.48f + (0.96f * r.toFloat() / rings.toFloat())
                for (s in 0 until segments) {
                    val angle = 2.0 * PI * s.toDouble() / segments.toDouble()
                    val x = (0.44 * cos(angle)).toFloat()
                    val y = (0.44 * sin(angle)).toFloat()
                    verts += Triple(x, y, z)
                }
            }
            for (r in 0 until rings) {
                for (s in 0 until segments) {
                    val nextS = (s + 1) % segments
                    val a = r * segments + s
                    val b = r * segments + nextS
                    val c = (r + 1) * segments + s
                    val d = (r + 1) * segments + nextS
                    tris += listOf(a, b, c, b, d, c)
                }
            }
            val bottomCenter = verts.size
            verts += Triple(0f, 0f, -0.48f)
            val topCenter = verts.size
            verts += Triple(0f, 0f, 0.48f)
            for (s in 0 until segments) {
                val nextS = (s + 1) % segments
                tris += listOf(bottomCenter, nextS, s)
                val topOffset = rings * segments
                tris += listOf(topCenter, topOffset + s, topOffset + nextS)
            }
            return encodeLlMesh(verts, tris)
        }

        private fun buildSubdividedTorusLlMesh(majorSegments: Int, minorSegments: Int): ByteArray {
            val verts = ArrayList<Triple<Float, Float, Float>>()
            val tris = ArrayList<Int>()
            val majorR = 0.34
            val minorR = 0.14
            for (i in 0 until majorSegments) {
                val u = 2.0 * PI * i.toDouble() / majorSegments.toDouble()
                val cosU = cos(u)
                val sinU = sin(u)
                for (j in 0 until minorSegments) {
                    val v = 2.0 * PI * j.toDouble() / minorSegments.toDouble()
                    val ringR = majorR + minorR * cos(v)
                    val x = (ringR * cosU).toFloat()
                    val y = (ringR * sinU).toFloat()
                    val z = (minorR * sin(v)).toFloat()
                    verts += Triple(x, y, z)
                }
            }
            for (i in 0 until majorSegments) {
                val nextI = (i + 1) % majorSegments
                for (j in 0 until minorSegments) {
                    val nextJ = (j + 1) % minorSegments
                    val a = i * minorSegments + j
                    val b = nextI * minorSegments + j
                    val c = i * minorSegments + nextJ
                    val d = nextI * minorSegments + nextJ
                    tris += listOf(a, b, c, b, d, c)
                }
            }
            return encodeLlMesh(verts, tris)
        }

        private fun buildSubdividedObeliskLlMesh(sides: Int, tiers: Int): ByteArray {
            val verts = ArrayList<Triple<Float, Float, Float>>()
            val tris = ArrayList<Int>()
            for (t in 0..tiers) {
                val frac = t.toDouble() / tiers.toDouble()
                val radius = 0.46 * (1.0 - 0.65 * frac)
                val z = (-0.48 + 0.80 * frac).toFloat()
                for (s in 0 until sides) {
                    val angle = 2.0 * PI * s.toDouble() / sides.toDouble()
                    verts += Triple((radius * cos(angle)).toFloat(), (radius * sin(angle)).toFloat(), z)
                }
            }
            for (t in 0 until tiers) {
                for (s in 0 until sides) {
                    val nextS = (s + 1) % sides
                    val a = t * sides + s
                    val b = t * sides + nextS
                    val c = (t + 1) * sides + s
                    val d = (t + 1) * sides + nextS
                    tris += listOf(a, b, c, b, d, c)
                }
            }
            val apex = verts.size
            verts += Triple(0f, 0f, 0.48f)
            val topRingOffset = tiers * sides
            for (s in 0 until sides) {
                val nextS = (s + 1) % sides
                tris += listOf(topRingOffset + s, topRingOffset + nextS, apex)
            }
            return encodeLlMesh(verts, tris)
        }

        private fun u16LeBytes(values: List<Int>): ByteArray {
            val out = ByteArray(values.size * 2)
            values.forEachIndexed { idx, v ->
                out[idx * 2] = (v and 0xFF).toByte()
                out[idx * 2 + 1] = ((v ushr 8) and 0xFF).toByte()
            }
            return out
        }

        private class BinaryLlsdBuilder {
            private val out = ByteArrayOutputStream()
            private fun be32(v: Int) {
                out.write(byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte()))
            }

            fun map(n: Int) = apply {
                out.write('{'.code)
                be32(n)
            }

            fun endMap() = apply { out.write('}'.code) }

            fun arr(n: Int) = apply {
                out.write('['.code)
                be32(n)
            }

            fun endArr() = apply { out.write(']'.code) }

            fun key(k: String) = apply {
                val b = k.toByteArray(Charsets.UTF_8)
                out.write('k'.code)
                be32(b.size)
                out.write(b)
            }

            fun int(v: Int) = apply {
                out.write('i'.code)
                be32(v)
            }

            fun real(v: Double) = apply {
                out.write('r'.code)
                val bits = java.lang.Double.doubleToRawLongBits(v)
                be32((bits ushr 32).toInt())
                be32(bits.toInt())
            }

            fun bin(b: ByteArray) = apply {
                out.write('b'.code)
                be32(b.size)
                out.write(b)
            }

            fun bytes(): ByteArray = out.toByteArray()
        }
    }
}
