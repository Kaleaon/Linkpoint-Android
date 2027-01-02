package app.linkpoint.viewer

import app.linkpoint.core.benchmark.CanonicalDynamicMotionTarget
import app.linkpoint.core.benchmark.CanonicalLoopbackCodec
import app.linkpoint.core.benchmark.CanonicalLoopbackEngine
import app.linkpoint.core.benchmark.CanonicalLoopbackEventQueue
import app.linkpoint.core.benchmark.CanonicalLoopbackRegion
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * Android-compatible loopback multi-region mock grid server for on-device instrumentation tests.
 *
 * Delegates canonical scene generation, asset encoding, and packet construction to
 * [CanonicalLoopbackEngine] and [CanonicalLoopbackCodec] in `:core` `testFixtures` while
 * preserving multi-region teleport support, request tracking, and J2K prewarming.
 */
internal class AndroidLoopbackMultiRegionGrid(
    val workloadTier: CanonicalWorkloadTier = CanonicalWorkloads.tierById(CanonicalWorkloads.TELEPORT_CHURN_ID),
    regionCount: Int = 12,
    private val advertisedHost: String = "127.0.0.1",
    textureDimensionsOverride: List<Int>? = null,
) : AutoCloseable {

    data class SoakRegion(
        val canonical: CanonicalLoopbackRegion,
    ) {
        val index: Int get() = canonical.index
        val name: String get() = canonical.name
        val gridX: Int get() = canonical.gridX
        val gridY: Int get() = canonical.gridY
        val primTextureIds: List<UUID> get() = canonical.primTextureIds
        val terrainTextureIds: List<UUID> get() = canonical.terrainTextureIds
        val meshAssetIds: List<UUID> get() = canonical.staticMeshAssetIds
        val pbrMaterialIds: List<UUID> get() = canonical.pbrMaterialIds
        val legacyMaterialIds: List<UUID> get() = canonical.legacyMaterialIds
        val riggedMeshAssetIds: List<UUID> get() = canonical.riggedMeshAssetIds
        val sculptTextureId: UUID? get() = canonical.sculptTextureId
        val meshAssetId: UUID get() = canonical.meshAssetId
        val regionHandle: Long get() = canonical.regionHandle
        val expectedObjectCount: Int get() = canonical.expectedObjectCount
        val uncompressedPrimTextureBytes: Long get() = canonical.uncompressedPrimTextureBytes
        val uncompressedTotalTextureBytes: Long get() = canonical.uncompressedTotalTextureBytes
    }

    val agentId: UUID = CanonicalLoopbackEngine.DEFAULT_AGENT_ID
    val sessionId: UUID = UUID.fromString("66666666-7777-8888-9999-000000000000")
    val circuitCode: Int = 424242

    internal val engine: CanonicalLoopbackEngine = CanonicalLoopbackEngine(
        tierSpec = workloadTier,
        regionCount = regionCount.coerceAtLeast(2),
        regionNameProvider = { idx -> "Soak Region %02d".format(idx) },
        textureDimensionsOverride = textureDimensionsOverride,
        assetNamespace = null,
        localAgentId = agentId,
        j2kSeedBands = J2K_SEED_BANDS,
    )

    internal val regionLocalIdStride: Long
        get() = engine.regionLocalIdStride

    val effectiveTextureDimensions: List<Int>
        get() = engine.effectiveTextureDimensions

    val regions: List<SoakRegion> = engine.regions.map(::SoakRegion)
    private val soakRegionByIndex: Map<Int, SoakRegion> = regions.associateBy { it.index }

    private lateinit var httpServer: ServerSocket
    private lateinit var regionUdpSockets: List<DatagramSocket>
    private val eventQueue = CanonicalLoopbackEventQueue()
    private val httpExecutor = Executors.newCachedThreadPool()
    private val prewarmExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "soak-grid-j2k-prewarm").apply { isDaemon = true }
    }

    @Volatile private var running: Boolean = false

    @Volatile private var clientAddress: SocketAddress? = null
    private val clientAddressByRegion = ConcurrentHashMap<Int, SocketAddress>()
    private val localAvatarFlying = AtomicBoolean(false)

    @Volatile private var activeRegionIndex: Int = 0
    private val sequenceNumber = AtomicInteger(0)
    private val scenarioGeneration = AtomicInteger(0)
    private val eqPollsByRegion = ConcurrentHashMap<Int, AtomicInteger>()
    private val useCircuitCodeByRegion = ConcurrentHashMap<Int, AtomicInteger>()
    private val childPrewarmedRegions = ConcurrentHashMap.newKeySet<Int>()
    private val childPrewarmCounter = AtomicInteger(0)
    private val pendingRegionCrossingTarget = AtomicInteger(-1)
    private val completedRegionCrossingCounter = AtomicInteger(0)

    val textureRequests = CopyOnWriteArrayList<String>()
    val meshRequests = CopyOnWriteArrayList<String>()
    val pbrMaterialRequests = CopyOnWriteArrayList<String>()
    val renderMaterialsRequests = AtomicInteger(0)
    val teleportHistory = CopyOnWriteArrayList<String>()
    val regionCrossingHistory = CopyOnWriteArrayList<String>()
    val particleObjectCount = AtomicInteger(0)
    val animeshObjectCount = AtomicInteger(0)
    val terseUpdatePacketCount = AtomicInteger(0)

    val loginUrl: String
        get() = "http://$advertisedHost:${httpServer.localPort}/login"

    val activeRegion: SoakRegion
        get() = regions[activeRegionIndex.coerceIn(0, regions.lastIndex)]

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
        timeoutMs: Long = 10_000L,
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
        position: Vec3? = null,
        lookAt: Vec3 = Vec3(1f, 0f, 0f),
        preserveFlight: Boolean = false,
    ) {
        val target = regions[targetRegionIndex]
        val resolvedPosition = position ?: if (preserveFlight) Vec3(4f, 128f, 36f) else Vec3(4f, 128f, 26f)
        localAvatarFlying.set(preserveFlight)
        pendingRegionCrossingTarget.set(targetRegionIndex)
        val _ = regionCrossingHistory.add(target.name)
        val ipBytes = InetAddress.getByName(advertisedHost).address
        val seedUrl = "http://$advertisedHost:${httpServer.localPort}/seed?region=$targetRegionIndex"
        eventQueue.enqueue(
            regionIndex = sourceRegionIndex,
            event = CanonicalLoopbackEventQueue.crossedRegionEvent(
                ipBytes = ipBytes,
                port = regionUdpPort(targetRegionIndex),
                seedCapability = seedUrl,
                position = resolvedPosition,
                lookAt = lookAt,
            ),
        )
    }

    fun textureDimensionFor(id: UUID): Int? = engine.textureDimensionFor(id)

    fun fixtureObjectPositions(): List<Vec3> = fixtureObjectPositions(workloadTier)

    fun start(): AndroidLoopbackMultiRegionGrid {
        httpServer = ServerSocket()
        httpServer.reuseAddress = true
        httpServer.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
        regionUdpSockets = regions.map {
            DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply {
                soTimeout = 200
            }
        }
        running = true
        Thread(::httpAcceptLoop, "soak-grid-http").apply {
            isDaemon = true
            start()
        }
        regions.forEachIndexed { idx, _ ->
            Thread({ udpLoop(idx, regionUdpSockets[idx]) }, "soak-grid-udp-$idx").apply {
                isDaemon = true
                start()
            }
        }
        prewarmTexturePayloads()
        return this
    }

    private fun prewarmTexturePayloads() {
        val uniqueSpecs = engine.textureSpecById.values
            .map { it.seed to it.dimension }
            .distinct()
        val _ = runCatching {
            prewarmExecutor.execute {
                for ((seed, dimension) in uniqueSpecs) {
                    if (!running) return@execute
                    val _ = CanonicalLoopbackCodec.getOrEncodeSyntheticJ2k(seed, dimension)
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
                    val idStr = query.substringAfter("texture_id=", "").substringBefore('&')
                    val _ = textureRequests.add(idStr)
                    val uuid = runCatching { UUID.fromString(idStr) }.getOrNull()
                    val payload = uuid?.let { engine.resolveTexturePayload(it) }
                    if (payload == null) {
                        writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                    } else {
                        writeHttpResponse(s, 200, "image/x-j2c", payload)
                    }
                }

                "/mesh" -> {
                    val idStr = query.substringAfter("mesh_id=", "").substringBefore('&')
                    val _ = meshRequests.add(idStr)
                    val uuid = runCatching { UUID.fromString(idStr) }.getOrNull()
                    val payload = uuid?.let { engine.resolveMeshPayload(it) }
                    if (payload != null) {
                        writeHttpResponse(s, 200, "application/vnd.ll.mesh", payload)
                    } else {
                        writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                    }
                }

                "/asset" -> {
                    val materialIdStr = queryParam(query, "material_id")
                    val textureIdStr = queryParam(query, "texture_id")
                    val meshIdStr = queryParam(query, "mesh_id")
                    when {
                        materialIdStr != null -> {
                            val _ = pbrMaterialRequests.add(materialIdStr)
                            val uuid = runCatching { UUID.fromString(materialIdStr) }.getOrNull()
                            val payload = uuid?.let { engine.resolvePbrMaterialPayload(it) }
                            if (payload != null) {
                                writeHttpResponse(s, 200, "application/llsd+binary", payload)
                            } else {
                                writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                            }
                        }

                        textureIdStr != null -> {
                            val _ = textureRequests.add(textureIdStr)
                            val uuid = runCatching { UUID.fromString(textureIdStr) }.getOrNull()
                            val payload = uuid?.let { engine.resolveTexturePayload(it) }
                            if (payload != null) {
                                writeHttpResponse(s, 200, "image/x-j2c", payload)
                            } else {
                                writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                            }
                        }

                        meshIdStr != null -> {
                            val _ = meshRequests.add(meshIdStr)
                            val uuid = runCatching { UUID.fromString(meshIdStr) }.getOrNull()
                            val payload = uuid?.let { engine.resolveMeshPayload(it) }
                            if (payload != null) {
                                writeHttpResponse(s, 200, "application/vnd.ll.mesh", payload)
                            } else {
                                writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                            }
                        }

                        else -> writeHttpResponse(s, 404, "text/plain", ByteArray(0))
                    }
                }

                "/materials" -> {
                    val responseBody = engine.buildRenderMaterialsResponse(requestBody)
                    val _ = renderMaterialsRequests.incrementAndGet()
                    writeHttpResponse(s, 200, "application/llsd+xml", responseBody)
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
            <member><name>sim_port</name><value><i4>${regionUdpPort(0)}</i4></value></member>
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

    private fun send(socket: DatagramSocket, message: Outgoing, target: SocketAddress? = clientAddress) {
        // Replies/scene streams are pinned to the socket that asked (CompleteAgentMovement /
        // request sender) so delayed PacketAck flushes on an origin circuit never redirect
        // RegionHandshake/scene traffic away from the destination circuit.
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
                        }
                        val gen = scenarioGeneration.incrementAndGet()
                        Thread({ streamRegionScene(socket, region, gen, sender) }, "soak-scene-${region.index}").apply {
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
                        val r = WireReader(packet.body)
                        val _ = r.uuid()
                        val _ = r.uuid()
                        val _ = r.u32()
                        val _ = r.u32()
                        val _ = r.bool()
                        val query = r.str1().trim().lowercase()
                        val matches = engine.regionByLowerName[query]?.let(::listOf)
                            ?: engine.regions.filter { it.name.lowercase().contains(query) }.take(255)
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
                        val r = WireReader(packet.body)
                        val _ = r.uuid()
                        val _ = r.uuid()
                        val handle = r.u64()
                        val targetCanonical = engine.regionByHandle[handle]
                        val target = targetCanonical?.let { soakRegionByIndex[it.index] } ?: activeRegion
                        activeRegionIndex = target.index
                        val _ = teleportHistory.add(target.name)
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
            }
        }
    }

    private fun buildRegionHandshakePacket(region: SoakRegion): Outgoing {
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
        return Outgoing(Msg.RegionHandshake, hs.toByteArray(), false)
    }

    private fun streamRegionScene(
        socket: DatagramSocket,
        region: SoakRegion,
        generation: Int,
        target: SocketAddress,
    ) {
        val airborne = localAvatarFlying.get()
        val spawnZ = if (airborne) 36f else 26f
        send(
            socket,
            Outgoing(
                Msg.AgentMovementComplete,
                WireWriter()
                    .uuid(agentId)
                    .uuid(sessionId)
                    .vec3(122f, 122f, spawnZ)
                    .vec3(1f, 0f, 0f)
                    .u64(region.regionHandle)
                    .u32(0L)
                    .u16(0)
                    .toByteArray(),
                false,
            ),
            target,
        )
        send(socket, buildRegionHandshakePacket(region), target)

        if (generation != scenarioGeneration.get()) return

        val plan = engine.buildRegionScene(
            region = region.canonical,
            agentId = agentId,
            localAvatarFlying = airborne,
        )
        for (pkt in plan.packets) {
            if (generation != scenarioGeneration.get()) return
            send(socket, pkt, target)
        }
        val _ = particleObjectCount.addAndGet(plan.particleObjectCount)
        val _ = animeshObjectCount.addAndGet(plan.animeshObjectCount)

        if (plan.dynamicTargets.isNotEmpty()) {
            streamPeriodicTerseUpdates(socket, region.canonical, generation, target, plan.dynamicTargets)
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
                Thread.sleep(workloadTier.terseUpdateIntervalMs)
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
        val _ = runCatching { prewarmExecutor.shutdownNow() }
    }

    companion object {
        const val DEFAULT_TEXTURE_SIZE_PX: Int = 256
        private const val J2K_SEED_BANDS: Int = 2
        private const val MAX_CAPTURED_REQUEST_BYTES: Int = 256 * 1024

        internal fun fixtureObjectPositions(tier: CanonicalWorkloadTier): List<Vec3> = CanonicalLoopbackEngine.fixtureObjectPositions(tier)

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
    }
}
