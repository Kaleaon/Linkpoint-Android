package app.linkpoint.core.sim

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.XmlRpc
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.terrain.BitWriter
import app.linkpoint.core.terrain.TerrainDecoder
import app.linkpoint.core.tools.MapTiles
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.MessageDigest
import java.util.Properties
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A deliberately small, single-region OpenSimulator-compatible runtime for Linkpoint visitors.
 *
 * This is a protocol sandbox, not a general OpenSim replacement: it implements the XML-RPC
 * login, seed capabilities, a small inventory tree, one UDP region, prim/avatar updates and
 * nearby chat. Script execution, physics, uploads and crossings are not implemented.
 */
class LocalGridServer(
    private val storageFile: File,
    private val advertisedHost: String,
    private val httpPort: Int = DEFAULT_HTTP_PORT,
    private val udpPort: Int = DEFAULT_UDP_PORT,
    private val bindAddress: String = "127.0.0.1",
    private val inviteCode: String? = null,
) : AutoCloseable {
    data class Endpoint(val host: String, val httpPort: Int, val udpPort: Int) {
        val loginUrl: String get() = "http://$host:$httpPort/login"
    }

    private data class Account(
        val id: UUID,
        val first: String,
        val last: String,
        val root: UUID,
    )

    private class Peer(
        val account: Account,
        val session: UUID,
        val circuitCode: Int,
        val capabilityToken: String,
        @Volatile var remote: InetSocketAddress,
        @Volatile var movementCompleted: Boolean = false,
        var physics: LocalSimPhysics.AvatarPhysicsState = defaultSpawnState(),
        var input: LocalSimPhysics.AvatarControlInput = LocalSimPhysics.AvatarControlInput(),
        var lastPacketYaw: Float = 0f,
        var hasPacketYaw: Boolean = false,
        var pendingSitTargetId: UUID? = null,
        var pendingSitOffsetX: Float = 0f,
        var pendingSitOffsetY: Float = 0f,
        var pendingSitOffsetZ: Float = 0.55f,
    )

    private val accountByName = ConcurrentHashMap<String, Account>()
    private val peerByCircuit = ConcurrentHashMap<Int, Peer>()
    private val peerByAgent = ConcurrentHashMap<UUID, Peer>()
    private val capabilityOwners = ConcurrentHashMap<String, Account>()
    private val sequence = AtomicInteger()
    private val localMapTilePng: ByteArray by lazy { generateTerrainMapTilePng() }
    private val workers: ExecutorService = Executors.newCachedThreadPool()
    private var physicsScheduler: ScheduledExecutorService? = null

    @Volatile private var running = false
    private var http: ServerSocket? = null
    private var udp: DatagramSocket? = null
    private var acceptThread: Thread? = null
    private var udpThread: Thread? = null

    val endpoint: Endpoint get() = Endpoint(advertisedHost, http?.localPort ?: httpPort, udp?.localPort ?: udpPort)

    @Synchronized
    fun start(): LocalGridServer {
        check(!running) { "Local simulator is already running" }
        loadAccounts()
        val address = InetAddress.getByName(bindAddress)
        val httpSocket = ServerSocket()
        val udpSocket = DatagramSocket(null)
        try {
            httpSocket.reuseAddress = true
            httpSocket.bind(InetSocketAddress(address, httpPort), 32)
            udpSocket.reuseAddress = true
            udpSocket.bind(InetSocketAddress(address, udpPort))
        } catch (e: Exception) {
            httpSocket.close()
            udpSocket.close()
            throw e
        }
        http = httpSocket
        udp = udpSocket
        running = true
        acceptThread = Thread(::acceptHttp, "linkpoint-local-grid-http").apply {
            isDaemon = true
            start()
        }
        udpThread = Thread(::serveUdp, "linkpoint-local-grid-udp").apply {
            isDaemon = true
            start()
        }
        val scheduler = Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "linkpoint-local-grid-physics").apply { isDaemon = true }
        }
        physicsScheduler = scheduler
        scheduler.scheduleAtFixedRate(
            ::tickPhysics,
            LocalSimPhysics.TICK_INTERVAL_MS,
            LocalSimPhysics.TICK_INTERVAL_MS,
            TimeUnit.MILLISECONDS,
        )
        return this
    }

    private fun loadAccounts() {
        if (!storageFile.isFile) return
        val values = Properties()
        storageFile.inputStream().use(values::load)
        for ((key, value) in values) {
            val name = key.toString()
            val display = value.toString()
            if (name.isBlank()) continue
            val fields = display.split('|')
            if (fields.size == 4) {
                val id = runCatching { UUID.fromString(fields[0]) }.getOrNull()
                val root = runCatching { UUID.fromString(fields[1]) }.getOrNull()
                if (id != null && root != null && fields[2].isNotBlank() && fields[3].isNotBlank()) {
                    accountByName[name] = Account(id = id, first = fields[2], last = fields[3], root = root)
                    continue
                }
            }
            val parts = display.split(' ', limit = 2)
            if (parts.size == 2) {
                accountByName[name] = account(parts[0], parts[1])
            }
        }
    }

    private fun persistAccounts() {
        storageFile.parentFile?.mkdirs()
        val values = Properties()
        accountByName.forEach { (key, user) -> values[key] = "${user.id}|${user.root}|${user.first}|${user.last}" }
        val tmp = File(storageFile.parentFile, "${storageFile.name}.tmp")
        tmp.outputStream().use { values.store(it, "Linkpoint local region residents") }
        if (!tmp.renameTo(storageFile)) {
            tmp.copyTo(storageFile, overwrite = true)
            tmp.delete()
        }
    }

    private fun account(first: String, last: String): Account {
        val key = "${first.lowercase()} ${last.lowercase()}"
        return accountByName.computeIfAbsent(key) {
            Account(
                id = UUID.randomUUID(),
                first = first,
                last = last,
                root = UUID.randomUUID(),
            )
        }
    }

    private fun acceptHttp() {
        while (running) {
            try {
                val client = http?.accept() ?: return
                workers.execute { client.use(::handleHttp) }
            } catch (_: SocketException) {
                if (running) close()
                return
            } catch (_: java.io.IOException) {
                if (running) close()
                return
            }
        }
    }

    private data class HttpRequest(val method: String, val path: String, val body: ByteArray)

    private fun handleHttp(socket: Socket) {
        socket.soTimeout = 12_000
        val input = BufferedInputStream(socket.getInputStream())
        val requestLine = readLine(input, MAX_HEADER_BYTES) ?: return
        val requestParts = requestLine.split(' ', limit = 3)
        if (requestParts.size != 3) return writeHttp(socket, 400, "text/plain", "Bad request".toByteArray())
        val headers = HashMap<String, String>()
        var headerBytes = requestLine.length
        while (true) {
            val line = readLine(input, MAX_HEADER_BYTES - headerBytes) ?: return
            headerBytes += line.length + 2
            if (headerBytes > MAX_HEADER_BYTES) return writeHttp(socket, 431, "text/plain", ByteArray(0))
            if (line.isEmpty()) break
            val split = line.indexOf(':')
            if (split > 0) headers[line.substring(0, split).trim().lowercase()] = line.substring(split + 1).trim()
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        if (length !in 0..MAX_BODY_BYTES) return writeHttp(socket, 413, "text/plain", ByteArray(0))
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val count = input.read(body, read, length - read)
            if (count < 0) return
            read += count
        }
        val request = HttpRequest(requestParts[0], requestParts[1].substringBefore('?'), body)
        val response = try {
            route(request, socket.inetAddress)
        } catch (_: IllegalArgumentException) {
            HttpResponse(400, "text/plain", ByteArray(0))
        } catch (_: Exception) {
            HttpResponse(500, "text/plain", ByteArray(0))
        }
        writeHttp(socket, response.status, response.type, response.body)
    }

    private data class HttpResponse(val status: Int, val type: String, val body: ByteArray)

    private fun route(request: HttpRequest, remoteAddress: InetAddress): HttpResponse {
        if (request.method == "GET" && request.path == "/get_grid_info") {
            return HttpResponse(
                200,
                "application/xml",
                """<?xml version="1.0"?><gridinfo><gridnick>linkpointlocal</gridnick><gridname>$REGION_NAME</gridname><login>http://$advertisedHost:${endpoint.httpPort}/login</login><welcome></welcome><economy></economy><help></help><register></register></gridinfo>"""
                    .toByteArray(Charsets.UTF_8),
            )
        }
        if (request.method == "GET" && request.path.startsWith("/map/")) {
            return serveMapTile(request.path.removePrefix("/map/"))
        }
        if (request.method != "POST") return HttpResponse(405, "text/plain", ByteArray(0))
        if (request.path == "/login") return login(request.body, remoteAddress)
        val token = request.path.substringAfterLast('/')
        val owner = capabilityOwners[token]
        return when {
            request.path.startsWith("/seed/") -> {
                if (owner == null) {
                    HttpResponse(403, "text/plain", ByteArray(0))
                } else {
                    xml(
                        Llsd.toXml(
                            mapOf(
                                "EventQueueGet" to "http://$advertisedHost:${endpoint.httpPort}/eq/$token",
                                "FetchInventoryDescendents2" to "http://$advertisedHost:${endpoint.httpPort}/inv/$token",
                            ),
                        ),
                    )
                }
            }

            request.path.startsWith("/eq/") -> {
                if (owner == null) {
                    HttpResponse(403, "text/plain", ByteArray(0))
                } else {
                    try {
                        Thread.sleep(EVENT_QUEUE_POLL_MS)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return HttpResponse(499, "text/plain", ByteArray(0))
                    }
                    xml(Llsd.toXml(mapOf("id" to 1, "events" to emptyList<Any>())))
                }
            }

            request.path.startsWith("/inv/") -> {
                if (owner == null) {
                    HttpResponse(403, "text/plain", ByteArray(0))
                } else {
                    inventory(request.body, owner)
                }
            }

            else -> HttpResponse(404, "text/plain", ByteArray(0))
        }
    }

    private fun login(body: ByteArray, remoteAddress: InetAddress): HttpResponse {
        val call = XmlRpc.parseMethodCall(String(body, Charsets.UTF_8))
        require(call.method == "login_to_simulator")
        val params = call.parameters.firstOrNull() as? Map<*, *> ?: throw IllegalArgumentException("Missing login fields")
        if (inviteCode != null) {
            val supplied = params["passwd"]?.toString()?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
            val expected = LoginClient.hashPassword(inviteCode).toByteArray(Charsets.UTF_8)
            if (!MessageDigest.isEqual(supplied, expected)) {
                return xmlRpc(
                    XmlRpc.methodResponse(
                        mapOf(
                            "login" to "false",
                            "reason" to "key",
                            "message" to "The local region invite code is not correct.",
                        ),
                    ),
                )
            }
        }
        val first = normalizeName(params["first"]?.toString(), "Resident")
        val last = normalizeName(params["last"]?.toString(), "Visitor")
        val user = account(first, last)
        persistAccounts()
        peerByAgent.remove(user.id)?.let { old ->
            peerByCircuit.remove(old.circuitCode, old)
            capabilityOwners.remove(old.capabilityToken)
        }
        peerByCircuit.entries.removeIf { (_, old) ->
            if (old.account.id == user.id) {
                capabilityOwners.remove(old.capabilityToken)
                true
            } else {
                false
            }
        }
        val session = UUID.randomUUID()
        val capabilityToken = UUID.randomUUID().toString().replace("-", "")
        capabilityOwners[capabilityToken] = user
        var code = java.security.SecureRandom().nextInt().let { if (it == 0) 1 else it }
        while (peerByCircuit.containsKey(code)) code++
        val peer = Peer(user, session, code, capabilityToken, InetSocketAddress(remoteAddress, 0))
        peerByCircuit[code] = peer
        val response = linkedMapOf<String, Any?>(
            "login" to "true",
            "agent_id" to user.id.toString(),
            "session_id" to session.toString(),
            "secure_session_id" to UUID.randomUUID().toString(),
            "circuit_code" to code,
            "sim_ip" to advertisedHost,
            "sim_port" to endpoint.udpPort,
            "seed_capability" to "http://$advertisedHost:${endpoint.httpPort}/seed/$capabilityToken",
            "first_name" to first,
            "last_name" to last,
            "region_x" to REGION_X * 256,
            "region_y" to REGION_Y * 256,
            "map-server-url" to "http://$advertisedHost:${endpoint.httpPort}/map",
            "message" to "Welcome to Linkpoint Local Region",
            "inventory-root" to listOf(mapOf("folder_id" to user.root.toString())),
            "inventory-skeleton" to inventorySkeleton(user.root),
            "buddy-list" to emptyList<Any>(),
        )
        return xmlRpc(XmlRpc.methodResponse(response))
    }

    private fun inventory(body: ByteArray, owner: Account): HttpResponse {
        val request = Llsd.parseXml(body) as? Map<*, *> ?: throw IllegalArgumentException("Missing inventory request")
        val folders = request["folders"] as? List<*> ?: emptyList<Any>()
        val knownChildren = setOf(
            childId(owner.root, "Objects"),
            childId(owner.root, "Notecards"),
            childId(owner.root, "Textures"),
        )
        val responseFolders = folders.mapNotNull { entry ->
            val id = (entry as? Map<*, *>)?.get("folder_id") as? UUID ?: return@mapNotNull null
            if (owner.root != id && id !in knownChildren) return@mapNotNull null
            val isRoot = owner.root == id
            val categories = if (isRoot) inventoryChildren(owner.root) else emptyList()
            val items = when (id) {
                childId(owner.root, "Objects") -> listOf(inventoryItem(owner.id, id, "Starter cube", 6))
                childId(owner.root, "Notecards") -> listOf(inventoryItem(owner.id, id, "Welcome", 7))
                childId(owner.root, "Textures") -> listOf(inventoryItem(owner.id, id, "Local texture", 0))
                else -> emptyList()
            }
            mapOf(
                "folder_id" to id,
                "owner_id" to owner.id,
                "version" to 1,
                "descendents" to categories.size + items.size,
                "categories" to categories,
                "items" to items,
            )
        }
        return xml(Llsd.toXml(mapOf("folders" to responseFolders)))
    }

    private fun inventorySkeleton(root: UUID): List<Map<String, Any>> = listOf(
        folder(root, UUID(0, 0), "My Inventory", 8),
        folder(childId(root, "Objects"), root, "Objects", 6),
        folder(childId(root, "Notecards"), root, "Notecards", 7),
        folder(childId(root, "Textures"), root, "Textures", 0),
    )

    private fun inventoryChildren(root: UUID): List<Map<String, Any>> = listOf("Objects" to 6, "Notecards" to 7, "Textures" to 0).map { (name, type) ->
        mapOf("category_id" to childId(root, name), "parent_id" to root, "name" to name, "type_default" to type, "version" to 1)
    }

    private fun inventoryItem(ownerId: UUID, folderId: UUID, name: String, type: Int): Map<String, Any> {
        val itemId = UUID.nameUUIDFromBytes("$folderId:$name".toByteArray(Charsets.UTF_8))
        return mapOf(
            "item_id" to itemId,
            "parent_id" to folderId,
            "name" to name,
            "type" to type,
            "inv_type" to type,
            "desc" to "Local region starter item",
            "asset_id" to UUID.nameUUIDFromBytes("$itemId:asset".toByteArray(Charsets.UTF_8)),
            "owner_id" to ownerId,
        )
    }

    private fun childId(root: UUID, name: String) = UUID.nameUUIDFromBytes("$root:$name".toByteArray(Charsets.UTF_8))
    private fun folder(id: UUID, parent: UUID, name: String, type: Int) = mapOf("folder_id" to id.toString(), "parent_id" to parent.toString(), "name" to name, "type_default" to type, "version" to 1)

    private fun normalizeName(input: String?, fallback: String): String {
        val cleaned = input.orEmpty().trim().replace(Regex("[^A-Za-z0-9' -]"), "").trim().take(31)
        return cleaned.ifBlank { fallback }
    }

    private fun xml(text: String) = HttpResponse(200, "application/llsd+xml", text.toByteArray(Charsets.UTF_8))
    private fun xmlRpc(text: String) = HttpResponse(200, "text/xml", text.toByteArray(Charsets.UTF_8))

    private fun readLine(input: BufferedInputStream, maxBytes: Int): String? {
        val out = ByteArrayOutputStream()
        while (out.size() <= maxBytes) {
            val b = input.read()
            if (b < 0) return if (out.size() == 0) null else out.toString(Charsets.ISO_8859_1.name())
            if (b == '\n'.code) {
                val bytes = out.toByteArray()
                val size = if (bytes.lastOrNull() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
                return String(bytes, 0, size, Charsets.ISO_8859_1)
            }
            out.write(b)
        }
        throw IllegalArgumentException("HTTP header too large")
    }

    private fun writeHttp(socket: Socket, status: Int, type: String, body: ByteArray) {
        val reason = when (status) {
            200 -> "OK"
            400 -> "Bad Request"
            403 -> "Forbidden"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            413 -> "Payload Too Large"
            431 -> "Request Header Fields Too Large"
            else -> "Internal Server Error"
        }
        val headers = "HTTP/1.1 $status $reason\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n"
        socket.getOutputStream().apply {
            write(headers.toByteArray(Charsets.US_ASCII))
            write(body)
            flush()
        }
    }

    private fun serveUdp() {
        val packetBuffer = ByteArray(65_507)
        while (running) {
            val datagram = DatagramPacket(packetBuffer, packetBuffer.size)
            try {
                udp?.receive(datagram) ?: return
                val packet = try {
                    PacketCodec.decode(datagram.data, datagram.length)
                } catch (_: IllegalArgumentException) {
                    continue
                }
                try {
                    handlePacket(packet.messageId, packet.body, packet.sequence, packet.reliable, datagram.socketAddress as InetSocketAddress)
                } catch (_: IllegalArgumentException) {
                    continue
                }
            } catch (_: SocketException) {
                if (running) close()
                return
            } catch (_: java.io.IOException) {
                if (running) close()
                return
            }
        }
    }

    private fun verifiedPeer(
        remote: InetSocketAddress,
        agent: UUID,
        session: UUID,
        circuitCode: Int? = null,
    ): Peer? = peerByAgent[agent]?.takeIf {
        it.session == session &&
            (circuitCode == null || it.circuitCode == circuitCode) &&
            it.remote.port != 0 &&
            it.remote.address == remote.address &&
            it.remote.port == remote.port
    }

    private fun handlePacket(id: Int, body: ByteArray, packetSequence: Int, reliable: Boolean, remote: InetSocketAddress) {
        val peer = when (id) {
            Msg.UseCircuitCode -> {
                val r = WireReader(body)
                val code = r.u32().toInt()
                val session = r.uuid()
                val agent = r.uuid()
                peerByCircuit[code]?.takeIf {
                    it.account.id == agent &&
                        it.session == session &&
                        it.remote.address == remote.address &&
                        (it.remote.port == 0 || it.remote.port == remote.port)
                }?.let { existing ->
                    if (existing.remote.port == 0) {
                        existing.remote = remote
                        peerByCircuit[code] = existing
                        peerByAgent[agent] = existing
                    }
                    existing
                }
            }

            Msg.CompleteAgentMovement -> {
                val r = WireReader(body)
                val agent = r.uuid()
                val session = r.uuid()
                val code = r.u32().toInt()
                verifiedPeer(remote, agent, session, code)
            }

            Msg.RegionHandshakeReply,
            Msg.ChatFromViewer,
            Msg.AgentUpdate,
            Msg.SetAlwaysRun,
            Msg.AgentRequestSit,
            Msg.AgentSit,
            Msg.MapBlockRequest,
            Msg.MapNameRequest,
            Msg.LogoutRequest,
            -> {
                val r = WireReader(body)
                val agent = r.uuid()
                val session = r.uuid()
                verifiedPeer(remote, agent, session)
            }

            else -> peerByAgent.values.firstOrNull {
                it.remote.port != 0 && it.remote.address == remote.address && it.remote.port == remote.port
            }
        } ?: return

        if (reliable) send(peer, Outgoing(Msg.PacketAck, WireWriter().u8(1).u32(packetSequence.toLong() and 0xFFFFFFFFL).toByteArray(), false))
        when (id) {
            Msg.CompleteAgentMovement -> {
                val state = synchronized(peer) {
                    if (!peer.movementCompleted) {
                        val spawn = defaultSpawnState()
                        peer.movementCompleted = true
                        peer.physics = spawn
                        peer.input = LocalSimPhysics.AvatarControlInput()
                        peer.pendingSitTargetId = null
                        peer.hasPacketYaw = false
                        spawn
                    } else {
                        peer.physics
                    }
                }
                sendInitialRegion(peer, state)
                val selfUpdate = avatarUpdate(peer, state)
                peerByAgent.values.filter { it.account.id != peer.account.id }.forEach { visitor ->
                    val visitorState = synchronized(visitor) { visitor.physics }
                    send(visitor, selfUpdate)
                    send(peer, avatarUpdate(visitor, visitorState))
                }
            }

            Msg.RegionHandshakeReply -> Unit

            Msg.ChatFromViewer -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid()
                val text = r.str2().take(1024)
                r.u8()
                r.s32()
                val pos = synchronized(peer) { peer.physics }
                val message = Outgoing(
                    Msg.ChatFromSimulator,
                    WireWriter().str1(peer.account.first).uuid(peer.account.id).uuid(peer.account.id)
                        .u8(1).u8(1).u8(1).vec3(pos.x, pos.y, pos.z).str2(text).toByteArray(),
                    false,
                )
                peerByAgent.values.forEach { send(it, message) }
            }

            Msg.AgentUpdate -> latchAgentUpdate(peer, body)

            Msg.StartPingCheck -> if (body.isNotEmpty()) send(peer, Messages.completePingCheck(body[0].toInt() and 0xFF))

            Msg.SetAlwaysRun -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid()
                val alwaysRun = r.bool()
                synchronized(peer) {
                    peer.input = peer.input.copy(alwaysRun = alwaysRun)
                }
            }

            Msg.AgentRequestSit -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid()
                val targetId = r.uuid()
                val off = r.vec3()
                synchronized(peer) {
                    peer.pendingSitTargetId = targetId
                    peer.pendingSitOffsetX = off[0]
                    peer.pendingSitOffsetY = off[1]
                    peer.pendingSitOffsetZ = off[2]
                }
            }

            Msg.AgentSit -> {
                val seatedState = synchronized(peer) {
                    val target = peer.pendingSitTargetId
                    val prim = SCENE_COLLIDERS.firstOrNull { UUID(0x1234, it.localId) == target }
                        ?: if (target != null && target.mostSignificantBits == 0x1234L) {
                            SCENE_COLLIDERS.firstOrNull { it.localId == target.leastSignificantBits }
                        } else {
                            null
                        }
                        ?: SCENE_COLLIDERS.first()
                    val next = LocalSimPhysics.sitOnPrim(
                        state = peer.physics,
                        prim = prim,
                        offsetX = peer.pendingSitOffsetX,
                        offsetY = peer.pendingSitOffsetY,
                        offsetZ = peer.pendingSitOffsetZ,
                    )
                    peer.physics = next
                    peer.input = peer.input.copy(controlFlags = 0L)
                    next
                }
                val update = avatarUpdate(peer, seatedState)
                peerByAgent.values.forEach { send(it, update) }
            }

            Msg.MapBlockRequest -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid()
                val flags = r.u32()
                r.u32()
                r.bool()
                val minX = r.u16()
                val maxX = r.u16()
                val minY = r.u16()
                val maxY = r.u16()
                val includeLocal = REGION_X in minX..maxX && REGION_Y in minY..maxY
                sendMapBlockReply(peer, flags, includeLocal)
            }

            Msg.MapNameRequest -> {
                val r = WireReader(body)
                r.uuid()
                r.uuid()
                val flags = r.u32()
                r.u32()
                r.bool()
                val query = r.str1().trim()
                val matches = query.isNotEmpty() && REGION_NAME.contains(query, ignoreCase = true)
                sendMapBlockReply(peer, flags, matches, sendNotFoundSentinel = !matches)
            }

            Msg.LogoutRequest -> {
                send(peer, Outgoing(Msg.LogoutReply, WireWriter().uuid(peer.account.id).uuid(peer.session).u8(1).uuid(UUID(0, 0)).toByteArray(), true))
                peerByAgent.remove(peer.account.id)
                peerByCircuit.remove(peer.circuitCode)
                capabilityOwners.remove(peer.capabilityToken)
            }
        }
    }

    private fun latchAgentUpdate(peer: Peer, body: ByteArray) {
        val r = WireReader(body)
        r.uuid()
        r.uuid()
        val bodyRot = r.vec3()
        r.bytes(12) // head rotation
        r.u8()
        r.vec3()
        r.vec3()
        r.vec3()
        r.vec3()
        r.f32()
        val controls = r.u32()
        val qx = bodyRot[0]
        val qy = bodyRot[1]
        val qz = bodyRot[2]
        val qw = sqrt((1f - qx * qx - qy * qy - qz * qz).coerceAtLeast(0f))
        val packetYaw = Messages.wrapAngle(2f * atan2(qz, qw))
        val turning = (controls and (AgentControl.TURN_LEFT or AgentControl.TURN_RIGHT or AgentControl.YAW_POS or AgentControl.YAW_NEG)) != 0L

        synchronized(peer) {
            if (!turning && (!peer.hasPacketYaw || abs(packetYaw - peer.lastPacketYaw) > 1e-4f)) {
                peer.physics = peer.physics.copy(yaw = packetYaw)
                peer.lastPacketYaw = packetYaw
                peer.hasPacketYaw = true
            }
            // Preserve one-shot SIT_ON_GROUND / STAND_UP bits until the next physics tick consumes them.
            val pendingOneShots = peer.input.controlFlags and (AgentControl.STAND_UP or AgentControl.SIT_ON_GROUND)
            peer.input = peer.input.copy(controlFlags = controls or pendingOneShots)
        }
    }

    private fun tickPhysics() {
        if (!running) return
        val peers = peerByAgent.values.toList()
        for (peer in peers) {
            var broadcastState: LocalSimPhysics.AvatarPhysicsState? = null
            synchronized(peer) {
                val prev = peer.physics
                val next = LocalSimPhysics.step(
                    state = prev,
                    input = peer.input,
                    colliders = SCENE_COLLIDERS,
                    terrainHeight = TERRAIN_HEIGHT,
                    dt = LocalSimPhysics.FIXED_DT,
                )
                // Consume one-shot control flags after the tick processes them.
                val oneShotMask = AgentControl.STAND_UP or AgentControl.SIT_ON_GROUND
                if ((peer.input.controlFlags and oneShotMask) != 0L) {
                    peer.input = peer.input.copy(controlFlags = peer.input.controlFlags and oneShotMask.inv())
                    if (next.seatedOnLocalId == 0L) {
                        peer.pendingSitTargetId = null
                    }
                }
                peer.physics = next
                val moving = next.vx != 0f || next.vy != 0f || next.vz != 0f || next.angularVelZ != 0f
                if (next != prev || moving) {
                    broadcastState = next
                }
            }
            val snapshot = broadcastState ?: continue
            val update = avatarUpdate(peer, snapshot)
            for (recipient in peers) {
                send(recipient, update)
            }
        }
    }

    private fun sendInitialRegion(peer: Peer, spawn: LocalSimPhysics.AvatarPhysicsState) {
        send(
            peer,
            Outgoing(
                Msg.AgentMovementComplete,
                WireWriter().uuid(peer.account.id).uuid(peer.session)
                    .vec3(spawn.x, spawn.y, spawn.z).vec3(1f, 0f, 0f)
                    .u64((REGION_X.toLong() * 256L shl 32) or (REGION_Y.toLong() * 256L))
                    .u32(0).u16(0).toByteArray(),
                true,
            ),
        )
        val handshake = WireWriter().u32(0).u8(13).str1(REGION_NAME).uuid(REGION_ID).bool(false)
            .f32(WATER_HEIGHT).f32(1f).uuid(UUID(0, 0))
        repeat(4) { handshake.uuid(UUID(0, 0)) }
        repeat(4) { handshake.uuid(UUID(0, 0)) }
        repeat(4) { handshake.f32(TERRAIN_HEIGHT) }
        repeat(4) { handshake.f32(0f) }
        send(peer, Outgoing(Msg.RegionHandshake, handshake.toByteArray(), true))

        for (sceneObject in SCENE_OBJECTS) send(peer, primitiveUpdate(sceneObject))
        send(peer, avatarUpdate(peer, spawn))
        for (py in 0 until 16) {
            for (px in 0 until 16) {
                val heights = FloatArray(256) { TERRAIN_HEIGHT }
                send(
                    peer,
                    Outgoing(
                        Msg.LayerData,
                        WireWriter().u8(TerrainDecoder.LAYER_LAND).bin2(FlatTerrainEncoder.layer(px, py, heights)).toByteArray(),
                        false,
                    ),
                )
            }
        }
    }

    private data class SceneObject(val localId: Long, val x: Float, val y: Float, val z: Float, val sx: Float, val sy: Float, val sz: Float)

    private fun primitiveUpdate(obj: SceneObject): Outgoing {
        val q = intArrayOf(0, 0, 100, 100, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
        val body = WireWriter().u64(0).u16(0).u8(1)
            .u32(obj.localId).u8(0).uuid(UUID(0x1234, obj.localId)).u32(0).u8(9).u8(0).u8(0)
            .vec3(obj.sx, obj.sy, obj.sz)
            .bin1(WireWriter().vec3(obj.x, obj.y, obj.z).vec3(0f, 0f, 0f).vec3(0f, 0f, 0f).vec3(0f, 0f, 0f).vec3(0f, 0f, 0f).toByteArray())
            .u32(0).u32(0).u8(16).u8(1).u16(q[0]).u16(q[1])
            .u8(q[2]).u8(q[3])
        for (i in 4..12) body.u8(q[i])
        body.u16(q[13]).u16(q[14]).u16(q[15])
        body.bin2(ByteArray(0)).bin1(ByteArray(0)).bin2(ByteArray(0)).bin2(ByteArray(0))
            .str1("").bytes(ByteArray(4)).str1("").bin1(ByteArray(0)).bin1(byteArrayOf(0))
            .uuid(UUID(0, 0)).uuid(UUID(0, 0)).f32(0f).u8(0).f32(0f).u8(0)
            .vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
        return Outgoing(Msg.ObjectUpdate, body.toByteArray(), false)
    }

    private fun avatarUpdate(peer: Peer, state: LocalSimPhysics.AvatarPhysicsState): Outgoing {
        val qz = sin(Messages.wrapAngle(state.yaw) / 2f)
        val accelZ = if (!state.grounded && !state.flying && !state.isSeated) -LocalSimPhysics.GRAVITY else 0f
        val body = WireWriter().u64(0).u16(0).u8(1)
            .u32(40 + (peer.account.id.leastSignificantBits and 0x7FFF)).u8(0).uuid(peer.account.id)
            .u32(0).u8(47).u8(0).u8(0).vec3(0.45f, 0.6f, 1.9f)
            .bin1(
                WireWriter().f32(0f).f32(0f).f32(1f).f32(-TERRAIN_HEIGHT)
                    .vec3(state.x, state.y, state.z)
                    .vec3(state.vx, state.vy, state.vz)
                    .vec3(0f, 0f, accelZ)
                    .vec3(0f, 0f, qz)
                    .vec3(0f, 0f, state.angularVelZ).toByteArray(),
            )
            .u32(state.seatedOnLocalId).u32(0)
            .u8(16).u8(1).u16(0).u16(0).u8(100).u8(100)
        repeat(9) { body.u8(0) }
        body.u16(0).u16(0).u16(0).bin2(ByteArray(0)).bin1(ByteArray(0)).bin2(ByteArray(0)).bin2(ByteArray(0))
            .str1("").bytes(ByteArray(4)).str1("").bin1(ByteArray(0)).bin1(byteArrayOf(0))
            .uuid(UUID(0, 0)).uuid(UUID(0, 0)).f32(0f).u8(0).f32(0f).u8(0)
            .vec3(0f, 0f, 0f).vec3(0f, 0f, 0f)
        return Outgoing(Msg.ObjectUpdate, body.toByteArray(), false)
    }

    private fun send(peer: Peer, message: Outgoing) {
        if (!running) return
        val bytes = PacketCodec.encode(
            sequence.incrementAndGet(),
            if (message.reliable) PacketFlags.RELIABLE else 0,
            message.id,
            message.body,
        )
        try {
            udp?.send(DatagramPacket(bytes, bytes.size, peer.remote))
        } catch (_: java.io.IOException) {
            peerByAgent.remove(peer.account.id)
        }
    }

    private fun sendMapBlockReply(
        peer: Peer,
        flags: Long,
        includeLocal: Boolean,
        sendNotFoundSentinel: Boolean = false,
    ) {
        val w = WireWriter().uuid(peer.account.id).u32(flags)
        when {
            includeLocal -> {
                w.u8(1)
                    .u16(REGION_X)
                    .u16(REGION_Y)
                    .str1(REGION_NAME)
                    .u8(13) // General
                    .u32(0)
                    .u8(WATER_HEIGHT.toInt())
                    .u8(peerByAgent.size.coerceAtMost(255))
                    .uuid(UUID(0, 0))
            }

            sendNotFoundSentinel -> {
                w.u8(1)
                    .u16(0)
                    .u16(0)
                    .str1("")
                    .u8(255)
                    .u32(0)
                    .u8(0)
                    .u8(0)
                    .uuid(UUID(0, 0))
            }

            else -> w.u8(0)
        }
        send(peer, Outgoing(Msg.MapBlockReply, w.toByteArray(), true))
    }

    private fun serveMapTile(filename: String): HttpResponse {
        val match = MAP_TILE_REGEX.matchEntire(filename) ?: return HttpResponse(404, "text/plain", ByteArray(0))
        val zoom = match.groupValues[1].toIntOrNull()?.coerceIn(1, 8) ?: return HttpResponse(404, "text/plain", ByteArray(0))
        val tileX = match.groupValues[2].toIntOrNull() ?: return HttpResponse(404, "text/plain", ByteArray(0))
        val tileY = match.groupValues[3].toIntOrNull() ?: return HttpResponse(404, "text/plain", ByteArray(0))
        val span = 1 shl (zoom - 1)
        val coversLocal = REGION_X in tileX until (tileX + span) && REGION_Y in tileY until (tileY + span)
        return if (coversLocal) {
            HttpResponse(200, "image/png", localMapTilePng)
        } else {
            HttpResponse(404, "text/plain", ByteArray(0))
        }
    }

    private fun generateTerrainMapTilePng(size: Int = 128): ByteArray {
        val heights = FloatArray(256 * 256) { TERRAIN_HEIGHT }
        val footprints = SCENE_OBJECTS.map { obj ->
            Triple(obj.x, obj.y, maxOf(obj.sx, obj.sy) * 1.5f)
        }
        val pixels = MapTiles.renderTerrainTileArgb(
            heights = heights,
            waterHeight = WATER_HEIGHT,
            size = size,
            objectFootprints = footprints,
        )
        return MapTiles.encodePng(size, size, pixels)
    }

    override fun close() {
        synchronized(this) {
            if (!running) return
            running = false
            physicsScheduler?.shutdownNow()
            physicsScheduler = null
            try {
                http?.close()
            } catch (_: java.io.IOException) { }
            udp?.close()
            workers.shutdownNow()
            peerByAgent.clear()
            peerByCircuit.clear()
            capabilityOwners.clear()
        }
    }

    private object FlatTerrainEncoder {
        private val quantize = FloatArray(256) { 1f / (1f + 2f * ((it % 16) + (it / 16))) }
        private val cosines = FloatArray(256).also { table ->
            val halfPiOver16 = PI.toFloat() * 0.5f / 16f
            for (u in 0 until 16) for (n in 0 until 16) table[u * 16 + n] = cos((2f * n + 1f) * u * halfPiOver16)
        }
        private const val INV_SQRT2 = 0.7071067811865475f

        fun layer(x: Int, y: Int, heights: FloatArray): ByteArray {
            require(heights.size == 256)
            val min = heights.min()
            val max = heights.max()
            val range = ((max - min) + 1f).toInt()
            val prequant = 10
            val premult = (1f / range) * (1 shl prequant)
            val offset = (1 shl (prequant - 1)).toFloat() + min * premult
            val block = FloatArray(256) { heights[it] * premult - offset }
            val temp = FloatArray(256)
            for (row in 0 until 16) {
                val start = row * 16
                var total = 0f
                for (n in 0 until 16) total += block[start + n]
                temp[start] = INV_SQRT2 * total
                for (u in 1 until 16) {
                    total = 0f
                    for (n in 0 until 16) total += block[start + n] * cosines[u * 16 + n]
                    temp[start + u] = total
                }
            }
            val coefficients = IntArray(256)
            val zigzag = TerrainDecoder.copyMatrix
            for (col in 0 until 16) {
                var total = 0f
                for (n in 0 until 16) total += temp[16 * n + col]
                coefficients[zigzag[col]] = (INV_SQRT2 * total * (2f / 16f) * quantize[col]).toInt()
                for (u in 1 until 16) {
                    total = 0f
                    for (n in 0 until 16) total += temp[16 * n + col] * cosines[u * 16 + n]
                    coefficients[zigzag[16 * u + col]] = (total * (2f / 16f) * quantize[16 * u + col]).toInt()
                }
            }
            var wordBits = 2
            for (v in coefficients) {
                var value = abs(v)
                var bits = 0
                while (value > 0) {
                    bits++
                    value = value shr 1
                }
                wordBits = maxOf(wordBits, bits + 1)
            }
            val writer = BitWriter()
            writer.bits(264, 16)
            writer.bits(16, 8)
            writer.bits(TerrainDecoder.LAYER_LAND, 8)
            writer.bits((136 and 0xF0) or (wordBits - 2), 8)
            writer.float(min)
            writer.bits(range, 16)
            writer.bits((y and 0x1F) + (x shl 5), 10)
            for (i in coefficients.indices) {
                val value = coefficients[i]
                when {
                    value == 0 && (i until coefficients.size).all { coefficients[it] == 0 } -> {
                        writer.bits(2, 2)
                        break
                    }

                    value == 0 -> writer.bits(0, 1)

                    else -> {
                        writer.bits(if (value < 0) 7 else 6, 3)
                        writer.bits(abs(value), wordBits)
                    }
                }
            }
            writer.bits(97, 8)
            return writer.toByteArray()
        }
    }

    companion object {
        const val DEFAULT_HTTP_PORT = 19000
        const val DEFAULT_UDP_PORT = 19001
        const val REGION_NAME = "Linkpoint Local"
        const val REGION_X = 1000
        const val REGION_Y = 1000
        const val TERRAIN_HEIGHT = 24f
        const val WATER_HEIGHT = 20f
        const val SPAWN_X = 128f
        const val SPAWN_Y = 128f
        const val SPAWN_Z = TERRAIN_HEIGHT + LocalSimPhysics.STANDING_HALF_HEIGHT
        private const val MAX_HEADER_BYTES = 16 * 1024
        private const val MAX_BODY_BYTES = 1 * 1024 * 1024
        private const val EVENT_QUEUE_POLL_MS = 8_000L
        private val MAP_TILE_REGEX = Regex("""map-(\d+)-(\d+)-(\d+)-objects\.jpg""")
        private val REGION_ID = UUID.nameUUIDFromBytes("linkpoint-local-region".toByteArray(Charsets.UTF_8))
        private val SCENE_OBJECTS = listOf(
            SceneObject(1, 128f, 122f, TERRAIN_HEIGHT + 1f, 2f, 2f, 2f),
            SceneObject(2, 134f, 128f, TERRAIN_HEIGHT + 1.5f, 2f, 2f, 3f),
            SceneObject(3, 122f, 128f, TERRAIN_HEIGHT + 1f, 3f, 3f, 2f),
            SceneObject(4, 128f, 134f, TERRAIN_HEIGHT + 1f, 3f, 3f, 2f),
        )
        internal val SCENE_COLLIDERS: List<LocalSimPhysics.PrimCollider> = SCENE_OBJECTS.map {
            LocalSimPhysics.PrimCollider(it.localId, it.x, it.y, it.z, it.sx, it.sy, it.sz)
        }

        private fun defaultSpawnState() = LocalSimPhysics.AvatarPhysicsState(
            x = SPAWN_X,
            y = SPAWN_Y,
            z = SPAWN_Z,
        )
    }
}
