package app.linkpoint.macrobenchmark

import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.ClickAction
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyMaterialCodec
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
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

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
    private val textureDimension: Int = DEFAULT_TEXTURE_DIMENSION,
    private val advertisedHost: String = "127.0.0.1",
) : AutoCloseable {

    data class WorkloadRegion(
        val index: Int,
        val name: String,
        val gridX: Int,
        val gridY: Int,
        val primTextureIds: List<UUID>,
        val terrainTextureIds: List<UUID>,
        val meshAssetId: UUID,
        val avatarMeshAssetId: UUID,
        val pbrMaterialIds: List<UUID>,
        val legacyMaterialIds: List<UUID>,
    ) {
        val regionHandle: Long
            get() = ((gridX.toLong() * 256L) shl 32) or (gridY.toLong() * 256L)
    }

    private data class SceneSpec(
        val primCount: Int,
        val meshCount: Int,
        val avatarCount: Int,
        val usePbrMaterials: Boolean,
        val regionCount: Int,
        val textureCountPerRegion: Int,
    )

    private val spec: SceneSpec = when (workload) {
        BenchmarkWorkload.LOCAL,
        BenchmarkWorkload.SPARSE_BASELINE,
        -> SceneSpec(
            primCount = 6,
            meshCount = 1,
            avatarCount = 0,
            usePbrMaterials = false,
            regionCount = 2,
            textureCountPerRegion = 6,
        )

        BenchmarkWorkload.DENSE_PBR -> SceneSpec(
            primCount = 48,
            meshCount = 12,
            avatarCount = 2,
            usePbrMaterials = true,
            regionCount = 2,
            textureCountPerRegion = 12,
        )

        BenchmarkWorkload.CROWDED_AVATARS -> SceneSpec(
            primCount = 12,
            meshCount = 6,
            avatarCount = 24,
            usePbrMaterials = false,
            regionCount = 2,
            textureCountPerRegion = 8,
        )

        BenchmarkWorkload.TELEPORT_CHURN -> SceneSpec(
            primCount = 18,
            meshCount = 4,
            avatarCount = 2,
            usePbrMaterials = true,
            regionCount = 6,
            textureCountPerRegion = 10,
        )
    }

    val agentId: UUID = UUID.fromString("11111111-2222-3333-4444-555555555555")
    val sessionId: UUID = UUID.fromString("66666666-7777-8888-9999-000000000000")
    val circuitCode: Int = 424242

    val regions: List<WorkloadRegion> = List(spec.regionCount) { idx ->
        WorkloadRegion(
            index = idx,
            name = "Bench ${workload.argValue} %02d".format(idx),
            gridX = 1000 + idx,
            gridY = 1001,
            primTextureIds = List(spec.textureCountPerRegion) { slot ->
                regionUuid(0xB0B0B0B0L, idx, slot + 1)
            },
            terrainTextureIds = List(4) { slot ->
                regionUuid(0xB0B0B0B1L, idx, slot + 1)
            },
            meshAssetId = regionUuid(0xB1B1B1B1L, idx, 1),
            avatarMeshAssetId = regionUuid(0xB1B1B1B2L, idx, 1),
            pbrMaterialIds = List(4) { slot ->
                regionUuid(0xB2B2B2B2L, idx, slot + 1)
            },
            legacyMaterialIds = List(4) { slot ->
                regionUuid(0xB3B3B3B3L, idx, slot + 1)
            },
        )
    }

    private val regionByHandle: Map<Long, WorkloadRegion> = regions.associateBy { it.regionHandle }
    private val regionByLowerName: Map<String, WorkloadRegion> = regions.associateBy { it.name.lowercase() }
    private val textureSeedById: Map<UUID, Int> = buildMap {
        for (region in regions) {
            region.primTextureIds.forEachIndexed { slot, id ->
                put(id, region.index * 37 + slot + 1)
            }
            region.terrainTextureIds.forEachIndexed { slot, id ->
                put(id, region.index * 37 + slot + 19)
            }
        }
    }
    private val meshIds: Set<UUID> = buildSet {
        for (region in regions) {
            val _ = add(region.meshAssetId)
            val _ = add(region.avatarMeshAssetId)
        }
    }
    private val pbrMaterialEnvelopeById: Map<UUID, ByteArray> = buildMap {
        for (region in regions) {
            region.pbrMaterialIds.forEachIndexed { slot, materialId ->
                put(materialId, buildPbrMaterialEnvelope(region, slot))
            }
        }
    }
    private val legacyMaterialMapById: Map<UUID, Map<String, Any>> = buildMap {
        for (region in regions) {
            region.legacyMaterialIds.forEachIndexed { slot, materialId ->
                put(materialId, buildLegacyMaterialMap(region, slot))
            }
        }
    }
    private val encodedTextureCache = ConcurrentHashMap<UUID, ByteArray>()
    private val multiSubmeshPayload: ByteArray = buildMultiSubmeshLlMesh()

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
    private val seedRequestCount = AtomicInteger(0)
    private val materialFetchCount = AtomicInteger(0)
    private val materialNotFoundCount = AtomicInteger(0)
    private val renderMaterialsFetchCount = AtomicInteger(0)
    private val httpNotFoundCount = AtomicInteger(0)
    private val udpPacketsReceived = AtomicInteger(0)

    val loginUrl: String
        get() = "http://$advertisedHost:${httpServer.localPort}/login"

    val pbrMaterialFetchCount: Int
        get() = materialFetchCount.get()

    val pbrMaterialNotFoundCount: Int
        get() = materialNotFoundCount.get()

    val legacyMaterialFetchCount: Int
        get() = renderMaterialsFetchCount.get()

    val notFoundResponseCount: Int
        get() = httpNotFoundCount.get()

    fun diagnosticSummary(): String = "server(running=$running, loginUrl=$loginUrl, " +
        "httpLogin=${loginRequestCount.get()}, httpSeed=${seedRequestCount.get()}, " +
        "httpMaterial=${materialFetchCount.get()}, httpMaterial404=${materialNotFoundCount.get()}, " +
        "httpRenderMaterials=${renderMaterialsFetchCount.get()}, " +
        "http404=${httpNotFoundCount.get()}, udpRx=${udpPacketsReceived.get()})"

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
            val requestBody = if (contentLength > 0) {
                val capped = contentLength.coerceAtMost(MAX_HTTP_BODY_BYTES)
                val body = ByteArray(capped)
                var offset = 0
                while (offset < capped) {
                    val read = input.read(body, offset, capped - offset)
                    if (read <= 0) break
                    offset += read
                }
                var remaining = contentLength - offset
                if (remaining > 0) {
                    val discard = ByteArray(remaining.coerceAtMost(65_536))
                    while (remaining > 0) {
                        val read = input.read(discard, 0, remaining.coerceAtMost(discard.size))
                        if (read <= 0) break
                        remaining -= read
                    }
                }
                if (offset == capped) body else body.copyOf(offset)
            } else {
                ByteArray(0)
            }

            val path = fullTarget.substringBefore('?')
            val query = fullTarget.substringAfter('?', "")
            when (path) {
                "/login" -> {
                    val _ = loginRequestCount.incrementAndGet()
                    writeHttpResponse(s, 200, "text/xml", loginResponseXml().toByteArray(Charsets.UTF_8))
                }

                "/seed" -> {
                    val _ = seedRequestCount.incrementAndGet()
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
                    val seed = uuid?.let { textureSeedById[it] }
                    if (uuid == null || seed == null) {
                        val _ = httpNotFoundCount.incrementAndGet()
                        writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                    } else {
                        val payload = encodedTextureCache.computeIfAbsent(uuid) { encodeSyntheticJ2k(seed) }
                        writeHttpResponse(s, 200, "image/x-j2c", payload)
                    }
                }

                "/mesh" -> {
                    val idStr = queryParam(query, "mesh_id")
                    val uuid = idStr?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                    if (uuid != null && uuid in meshIds) {
                        writeHttpResponse(s, 200, "application/vnd.ll.mesh", multiSubmeshPayload)
                    } else {
                        val _ = httpNotFoundCount.incrementAndGet()
                        writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                    }
                }

                "/asset" -> {
                    val materialId = queryParam(query, "material_id")?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                    val textureId = queryParam(query, "texture_id")?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                    val meshId = queryParam(query, "mesh_id")?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                    when {
                        materialId != null -> {
                            val envelope = pbrMaterialEnvelopeById[materialId]
                            if (envelope != null) {
                                val _ = materialFetchCount.incrementAndGet()
                                writeHttpResponse(s, 200, "application/octet-stream", envelope)
                            } else {
                                val _ = materialNotFoundCount.incrementAndGet()
                                val _ = httpNotFoundCount.incrementAndGet()
                                writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                            }
                        }

                        textureId != null -> {
                            val seed = textureSeedById[textureId]
                            if (seed != null) {
                                val payload = encodedTextureCache.computeIfAbsent(textureId) { encodeSyntheticJ2k(seed) }
                                writeHttpResponse(s, 200, "image/x-j2c", payload)
                            } else {
                                val _ = httpNotFoundCount.incrementAndGet()
                                writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                            }
                        }

                        meshId != null && meshId in meshIds -> {
                            writeHttpResponse(s, 200, "application/vnd.ll.mesh", multiSubmeshPayload)
                        }

                        else -> {
                            val _ = httpNotFoundCount.incrementAndGet()
                            writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                        }
                    }
                }

                "/materials" -> {
                    val requestedIds = decodeRenderMaterialsRequest(requestBody)
                        .ifEmpty { activeRegion.legacyMaterialIds }
                    val responseBytes = encodeRenderMaterialsResponse(requestedIds)
                    val _ = renderMaterialsFetchCount.incrementAndGet()
                    writeHttpResponse(s, 200, "application/llsd+xml", responseBytes)
                }

                else -> {
                    val _ = httpNotFoundCount.incrementAndGet()
                    writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                }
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
                        val r = WireReader(packet.body)
                        val _ = r.uuid()
                        val _ = r.uuid()
                        val _ = r.u32()
                        val _ = r.u32()
                        val _ = r.bool()
                        val query = r.str1().trim().lowercase()
                        val matches = regionByLowerName[query]?.let(::listOf)
                            ?: regions.filter { it.name.lowercase().contains(query) }.take(255)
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
                        val r = WireReader(packet.body)
                        val _ = r.uuid()
                        val _ = r.uuid()
                        val handle = r.u64()
                        val target = regionByHandle[handle] ?: activeRegion
                        activeRegionIndex = target.index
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
        for (idx in 0 until spec.primCount) {
            if (generation != scenarioGeneration.get()) return
            val texId = region.primTextureIds[idx % region.primTextureIds.size]
            val col = idx % cols
            val row = idx / cols
            val x = 125f + col * 3.2f
            val y = 124f + row * 3.2f
            val z = 25f + (idx % 3) * 1.1f
            val pbrMaterialId = if (spec.usePbrMaterials) {
                region.pbrMaterialIds[idx % region.pbrMaterialIds.size]
            } else {
                null
            }
            val legacyMaterialId = region.legacyMaterialIds[idx % region.legacyMaterialIds.size]
            send(
                Outgoing(
                    Msg.ObjectUpdate,
                    encodeFullObjectUpdate(
                        localId = 100L + region.index * 200L + idx,
                        fullId = regionUuid(0x12340000L, region.index, idx + 1),
                        pcode = PCode.PRIM,
                        position = Vec3(x, y, z),
                        scale = Vec3(2.0f, 2.0f, 2.0f + (idx % 3) * 0.5f),
                        textureEntry = encodeSingleTextureEntry(texId, legacyMaterialId),
                        meshAssetId = null,
                        pbrMaterialId = pbrMaterialId,
                    ),
                    false,
                ),
                target,
            )
        }

        for (idx in 0 until spec.meshCount) {
            if (generation != scenarioGeneration.get()) return
            val texId = region.primTextureIds[idx % region.primTextureIds.size]
            val angle = (idx.toDouble() / spec.meshCount.coerceAtLeast(1)) * (2.0 * Math.PI)
            val x = 132f + (cos(angle) * 8.0).toFloat()
            val y = 130f + (sin(angle) * 8.0).toFloat()
            val pbrMaterialId = if (spec.usePbrMaterials) {
                region.pbrMaterialIds[idx % region.pbrMaterialIds.size]
            } else {
                null
            }
            val legacyMaterialId = region.legacyMaterialIds[idx % region.legacyMaterialIds.size]
            send(
                Outgoing(
                    Msg.ObjectUpdate,
                    encodeFullObjectUpdate(
                        localId = 100L + region.index * 200L + 100L + idx,
                        fullId = regionUuid(0x12340001L, region.index, idx + 1),
                        pcode = PCode.PRIM,
                        position = Vec3(x, y, 26f),
                        scale = Vec3(2.8f, 2.8f, 2.8f),
                        textureEntry = encodeSingleTextureEntry(texId, legacyMaterialId),
                        meshAssetId = region.meshAssetId,
                        pbrMaterialId = pbrMaterialId,
                    ),
                    false,
                ),
                target,
            )
        }

        for (idx in 0 until spec.avatarCount) {
            if (generation != scenarioGeneration.get()) return
            val ring = 1 + (idx / 8)
            val angle = ((idx % 8).toDouble() / 8.0) * (2.0 * Math.PI)
            val x = 128f + (cos(angle) * (4.0 * ring)).toFloat()
            val y = 128f + (sin(angle) * (4.0 * ring)).toFloat()
            val avatarTexId = region.primTextureIds[idx % region.primTextureIds.size]
            val avatarLegacyMatId = region.legacyMaterialIds[idx % region.legacyMaterialIds.size]
            val avatarPbrMatId = region.pbrMaterialIds[idx % region.pbrMaterialIds.size]
            send(
                Outgoing(
                    Msg.ObjectUpdate,
                    encodeFullObjectUpdate(
                        localId = 5000L + region.index * 100L + idx,
                        fullId = regionUuid(0x12340002L, region.index, idx + 1),
                        pcode = PCode.AVATAR,
                        position = Vec3(x, y, 26f),
                        scale = Vec3(0.45f, 0.6f, 1.85f),
                        textureEntry = encodeSingleTextureEntry(avatarTexId, avatarLegacyMatId),
                        meshAssetId = region.avatarMeshAssetId,
                        pbrMaterialId = avatarPbrMatId,
                    ),
                    false,
                ),
                target,
            )
        }

        val agentTexId = region.primTextureIds.first()
        val agentLegacyMatId = region.legacyMaterialIds.first()
        val agentPbrMatId = region.pbrMaterialIds.first()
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
    }

    private fun encodeSyntheticJ2k(seed: Int): ByteArray {
        val w = textureDimension
        val h = textureDimension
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

    private fun decodeRenderMaterialsRequest(body: ByteArray): List<UUID> {
        if (body.isEmpty()) return emptyList()
        return runCatching {
            val root = Llsd.parseXml(body) as? Map<*, *> ?: return emptyList()
            val zipped = root["Zipped"] as? ByteArray ?: return emptyList()
            val inflated = zlibDecompress(zipped)
            val list = LlsdBinary.parse(inflated).value as? List<*> ?: return emptyList()
            list.mapNotNull { item ->
                when (item) {
                    is ByteArray -> LegacyMaterialCodec.bytesToUuid(item)
                    is UUID -> item
                    is String -> runCatching { UUID.fromString(item) }.getOrNull()
                    else -> null
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun encodeRenderMaterialsResponse(ids: List<UUID>): ByteArray {
        val fallbackRegion = activeRegion
        val entries = ids.mapIndexed { idx, id ->
            val materialMap = legacyMaterialMapById[id]
                ?: buildLegacyMaterialMap(fallbackRegion, idx)
            mapOf(
                "ID" to LegacyMaterialCodec.uuidToBytes(id),
                "Material" to materialMap,
            )
        }
        val zipped = zlibCompress(LlsdBinary.encode(entries))
        return Llsd.toXml(mapOf("Zipped" to zipped)).toByteArray(Charsets.UTF_8)
    }

    override fun close() {
        running = false
        val _ = runCatching { udpSocket.close() }
        val _ = runCatching { httpServer.close() }
        val _ = runCatching { httpExecutor.shutdownNow() }
    }

    companion object {
        const val DEFAULT_TEXTURE_DIMENSION = 256
        private const val MAX_HTTP_BODY_BYTES = 262_144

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

        private fun regionUuid(prefix: Long, regionIndex: Int, slot: Int): UUID {
            val hi = ((prefix and 0xFFFFFFFFL) shl 32) or ((regionIndex.toLong() and 0xFFFFL) shl 16) or 0x4000L
            val lo = (0x8000L shl 48) or (slot.toLong() and 0xFFFFFFFFFFFFL)
            return UUID(hi, lo)
        }

        private fun buildPbrMaterialEnvelope(region: WorkloadRegion, slot: Int): ByteArray {
            val textures = region.primTextureIds
            val baseTex = textures[slot % textures.size]
            val normalTex = textures[(slot + 1) % textures.size]
            val mrTex = textures[(slot + 2) % textures.size]
            val emissiveTex = textures[(slot + 3) % textures.size]
            val textureSlots = buildMap<TextureSlot, UUID> {
                put(TextureSlot.BASE_COLOR, baseTex)
                put(TextureSlot.NORMAL, normalTex)
                put(TextureSlot.METALLIC_ROUGHNESS, mrTex)
                put(TextureSlot.OCCLUSION, mrTex)
                if (slot % 2 == 1) {
                    put(TextureSlot.EMISSIVE, emissiveTex)
                }
            }
            val material = GltfMaterial(
                baseColor = floatArrayOf(
                    0.75f + (slot % 3) * 0.08f,
                    0.70f + ((slot + 1) % 3) * 0.08f,
                    0.68f + ((slot + 2) % 3) * 0.08f,
                    1.0f,
                ),
                metallicFactor = if (slot % 2 == 0) 0.85f else 0.15f,
                roughnessFactor = 0.25f + (slot % 4) * 0.18f,
                emissive = if (slot % 2 == 1) floatArrayOf(0.15f, 0.25f, 0.35f) else floatArrayOf(0f, 0f, 0f),
                textures = textureSlots,
                normalScale = 1.0f,
                occlusionStrength = 0.85f,
            )
            val envelope = mapOf(
                "version" to "1.1",
                "type" to GltfMaterial.ASSET_TYPE,
                "data" to material.toGltfJson(),
            )
            return LlsdBinary.encode(envelope)
        }

        private fun buildLegacyMaterialMap(region: WorkloadRegion, slot: Int): Map<String, Any> {
            val textures = region.primTextureIds
            val normTex = textures[(slot + 1) % textures.size]
            val specTex = textures[(slot + 2) % textures.size]
            return mapOf(
                "DiffuseAlphaMode" to 0,
                "AlphaMaskCutoff" to 0,
                "NormMap" to normTex,
                "SpecMap" to specTex,
                "SpecColor" to listOf(220, 225, 240, 255),
                "SpecExp" to (48 + (slot % 4) * 32),
                "EnvIntensity" to (24 + (slot % 4) * 20),
            )
        }

        private fun encodeSingleTextureEntry(
            textureId: UUID,
            materialId: UUID = FaceAppearance.NULL_ID,
        ): ByteArray = TextureEntry(
            default = FaceAppearance(
                textureId = textureId,
                color = floatArrayOf(1f, 1f, 1f, 1f),
                repeatU = 1f,
                repeatV = 1f,
                glow = 0f,
                materialId = materialId,
            ),
            faces = emptyMap(),
        ).serialize()

        private fun zlibCompress(input: ByteArray): ByteArray {
            val deflater = Deflater()
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream(input.size)
            val buf = ByteArray(1024)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n > 0) out.write(buf, 0, n)
            }
            deflater.end()
            return out.toByteArray()
        }

        private fun zlibDecompress(input: ByteArray): ByteArray {
            val inflater = Inflater()
            return try {
                inflater.setInput(input)
                val out = ByteArrayOutputStream(input.size * 2)
                val buf = ByteArray(1024)
                while (!inflater.finished()) {
                    val n = inflater.inflate(buf)
                    if (n == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                    if (n > 0) out.write(buf, 0, n)
                }
                out.toByteArray()
            } finally {
                inflater.end()
            }
        }

        private fun encodeFullObjectUpdate(
            localId: Long,
            fullId: UUID,
            pcode: Int,
            position: Vec3,
            scale: Vec3,
            textureEntry: ByteArray,
            meshAssetId: UUID?,
            pbrMaterialId: UUID?,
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
            val extraBlocks = ArrayList<Pair<Int, ByteArray>>(2)
            if (meshAssetId != null) {
                extraBlocks += 0x30 to WireWriter().uuid(meshAssetId).u8(5).toByteArray()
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
            val _ = w.u32(localId).u8(0).uuid(fullId).u32(0).u8(pcode).u8(0).u8(ClickAction.TOUCH)
                .vec3(scale.x, scale.y, scale.z).bin1(motion)
            val _ = w.u32(0L).u32(0L)
            val _ = w.u8(params.pathCurve).u8(params.profileCurve).u16(q[0]).u16(q[1]).u8(q[2]).u8(q[3])
            for (i in 4..12) {
                val _ = w.u8(q[i] and 0xFF)
            }
            val _ = w.u16(q[13]).u16(q[14]).u16(q[15])
            val _ = w.bin2(textureEntry).bin1(ByteArray(0)).bin2(ByteArray(0)).bin2(ByteArray(0))
            val textRgba = byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())
            val _ = w.str1("").bytes(textRgba).str1("").bin1(ByteArray(0)).bin1(extraParams)
            val _ = w.uuid(FaceAppearance.NULL_ID).uuid(FaceAppearance.NULL_ID).f32(0f).u8(0).f32(0f)
                .u8(0).vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
            return w.toByteArray()
        }

        /**
         * Builds a procedural 3-submesh LLMesh (fluted body, upper dome, and base collar;
         * 192 triangles total) with quantized positions, unit normals, and UVs so macrobenchmarks
         * exercise multi-submesh PBR rendering rather than a single 6-triangle pyramid.
         */
        private fun buildMultiSubmeshLlMesh(): ByteArray {
            data class SubmeshGeom(
                val positions: List<Triple<Float, Float, Float>>,
                val normals: List<Triple<Float, Float, Float>>,
                val uvs: List<Pair<Float, Float>>,
                val triangles: List<Int>,
            )

            fun buildRevolvedSubmesh(
                segments: Int,
                rings: List<Pair<Float, Float>>, // (radius, z)
            ): SubmeshGeom {
                val positions = ArrayList<Triple<Float, Float, Float>>()
                val normals = ArrayList<Triple<Float, Float, Float>>()
                val uvs = ArrayList<Pair<Float, Float>>()
                val triangles = ArrayList<Int>()
                val ringCount = rings.size
                for (r in 0 until ringCount) {
                    val (radius, z) = rings[r]
                    val prev = rings[(r - 1).coerceAtLeast(0)]
                    val next = rings[(r + 1).coerceAtMost(ringCount - 1)]
                    val dz = next.second - prev.second
                    val dr = next.first - prev.first
                    val v = r.toFloat() / (ringCount - 1).coerceAtLeast(1)
                    for (s in 0..segments) {
                        val u = s.toFloat() / segments
                        val angle = u * (2.0 * Math.PI)
                        val ca = cos(angle).toFloat()
                        val sa = sin(angle).toFloat()
                        val _ = positions.add(Triple(radius * ca, radius * sa, z))
                        val nr = dz
                        val nz = -dr
                        val len = sqrt(nr * nr + nz * nz).coerceAtLeast(1e-5f)
                        val _ = normals.add(Triple((nr / len) * ca, (nr / len) * sa, nz / len))
                        val _ = uvs.add(u to v)
                    }
                }
                val stride = segments + 1
                for (r in 0 until ringCount - 1) {
                    for (s in 0 until segments) {
                        val a = r * stride + s
                        val b = a + 1
                        val c = (r + 1) * stride + s
                        val d = c + 1
                        val _ = triangles.add(a)
                        val _ = triangles.add(b)
                        val _ = triangles.add(d)
                        val _ = triangles.add(a)
                        val _ = triangles.add(d)
                        val _ = triangles.add(c)
                    }
                }
                return SubmeshGeom(positions, normals, uvs, triangles)
            }

            val submeshes = listOf(
                // Submesh 0: 12x4 fluted cylinder body (96 triangles)
                buildRevolvedSubmesh(
                    segments = 12,
                    rings = listOf(
                        0.40f to -0.35f,
                        0.46f to -0.15f,
                        0.42f to 0.05f,
                        0.46f to 0.20f,
                        0.38f to 0.32f,
                    ),
                ),
                // Submesh 1: 12x2 upper dome cap (48 triangles)
                buildRevolvedSubmesh(
                    segments = 12,
                    rings = listOf(
                        0.38f to 0.32f,
                        0.24f to 0.44f,
                        0.02f to 0.50f,
                    ),
                ),
                // Submesh 2: 12x2 base collar (48 triangles)
                buildRevolvedSubmesh(
                    segments = 12,
                    rings = listOf(
                        0.48f to -0.50f,
                        0.49f to -0.42f,
                        0.40f to -0.35f,
                    ),
                ),
            )

            fun qPos(v: Float) = ((v + 0.5f) * 65535f).roundToInt().coerceIn(0, 65535)
            fun qNorm(v: Float) = (((v.coerceIn(-1f, 1f) + 1f) * 0.5f) * 65535f).roundToInt().coerceIn(0, 65535)
            fun qUv(v: Float) = (v.coerceIn(0f, 1f) * 65535f).roundToInt().coerceIn(0, 65535)

            val builder = BinaryLlsdBuilder().arr(submeshes.size)
            for (sm in submeshes) {
                val pos = ArrayList<Int>(sm.positions.size * 3)
                for ((x, y, z) in sm.positions) {
                    val _ = pos.add(qPos(x))
                    val _ = pos.add(qPos(y))
                    val _ = pos.add(qPos(z))
                }
                val norm = ArrayList<Int>(sm.normals.size * 3)
                for ((nx, ny, nz) in sm.normals) {
                    val _ = norm.add(qNorm(nx))
                    val _ = norm.add(qNorm(ny))
                    val _ = norm.add(qNorm(nz))
                }
                val uv = ArrayList<Int>(sm.uvs.size * 2)
                for ((u, v) in sm.uvs) {
                    val _ = uv.add(qUv(u))
                    val _ = uv.add(qUv(v))
                }
                val _ = builder.map(6)
                    .key("Position").bin(u16LeBytes(pos))
                    .key("Normal").bin(u16LeBytes(norm))
                    .key("TexCoord0").bin(u16LeBytes(uv))
                    .key("TriangleList").bin(u16LeBytes(sm.triangles))
                    .key("PositionDomain").map(2)
                    .key("Min").arr(3).real(-0.5).real(-0.5).real(-0.5).endArr()
                    .key("Max").arr(3).real(0.5).real(0.5).real(0.5).endArr()
                    .endMap()
                    .key("TexCoord0Domain").map(2)
                    .key("Min").arr(2).real(0.0).real(0.0).endArr()
                    .key("Max").arr(2).real(1.0).real(1.0).endArr()
                    .endMap()
                    .endMap()
            }
            val sub = builder.endArr().bytes()
            val block = zlibCompress(sub)
            val header = BinaryLlsdBuilder()
                .map(1)
                .key("high_lod").map(2)
                .key("offset").int(0)
                .key("size").int(block.size)
                .endMap().endMap().bytes()
            return header + block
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
