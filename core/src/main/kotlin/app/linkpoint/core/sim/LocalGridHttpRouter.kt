package app.linkpoint.core.sim

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginClient
import app.linkpoint.core.login.XmlRpc
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.net.Messages
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLSocket

internal data class LocalGridAuthFailureBucket(
    val failures: Int,
    val blockedUntilMs: Long,
    val lastFailureAtMs: Long,
)

internal data class LocalGridCapabilityOwner(
    val account: LocalGridAccount,
    val clientIp: String,
)

internal data class LocalGridHttpRequest(
    val method: String,
    val path: String,
    val query: String = "",
    val headers: Map<String, String> = emptyMap(),
    val body: ByteArray,
)

internal data class LocalGridHttpResponse(
    val status: Int,
    val type: String,
    val body: ByteArray,
    val extraHeaders: Map<String, String> = emptyMap(),
)

internal interface LocalGridHttpStateBridge {
    val advertisedHost: String
    val endpoint: LocalGridServer.Endpoint
    val inviteCode: String?
    val maxHttpBodyBytes: Int
    val clock: () -> Long
    val libraryInventory: AccountInventory
    val importedAssets: LocalGridImportedAssetStore
    val capabilityOwners: ConcurrentHashMap<String, LocalGridCapabilityOwner>
    val loginFailures: ConcurrentHashMap<String, LocalGridAuthFailureBucket>
    val peerByCircuit: ConcurrentHashMap<Int, LocalGridPeer>
    val peerByAgent: ConcurrentHashMap<UUID, LocalGridPeer>
    fun account(first: String, last: String): LocalGridAccount
    fun persistAccounts()
    fun updatePhysicsSchedule()
    fun getOrGenerateMapTilePng(): ByteArray
}

internal class LocalGridHttpRouter(
    private val state: LocalGridHttpStateBridge,
) {
    fun handleHttp(socket: Socket) {
        socket.soTimeout = 12_000
        if (socket is SSLSocket) {
            socket.startHandshake()
        }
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
        if (length !in 0..state.maxHttpBodyBytes) return writeHttp(socket, 413, "text/plain", ByteArray(0))
        val body = ByteArray(length)
        var read = 0
        while (read < length) {
            val count = input.read(body, read, length - read)
            if (count < 0) return
            read += count
        }
        val rawTarget = requestParts[1]
        val request = LocalGridHttpRequest(
            method = requestParts[0],
            path = rawTarget.substringBefore('?'),
            query = rawTarget.substringAfter('?', ""),
            headers = headers,
            body = body,
        )
        val response = try {
            route(request, socket.inetAddress)
        } catch (_: IllegalArgumentException) {
            LocalGridHttpResponse(400, "text/plain", ByteArray(0))
        } catch (_: Exception) {
            LocalGridHttpResponse(500, "text/plain", ByteArray(0))
        }
        writeHttp(socket, response.status, response.type, response.body, response.extraHeaders)
    }

    fun route(request: LocalGridHttpRequest, remoteAddress: InetAddress): LocalGridHttpResponse {
        val currentEndpoint = state.endpoint
        val scheme = currentEndpoint.httpScheme
        if (request.method == "GET" && request.path == "/get_grid_info") {
            return LocalGridHttpResponse(
                200,
                "application/xml",
                """<?xml version="1.0"?><gridinfo><gridnick>linkpointlocal</gridnick><gridname>${LocalGridServer.REGION_NAME}</gridname><login>$scheme://${state.advertisedHost}:${currentEndpoint.httpPort}/login</login><welcome></welcome><economy></economy><help></help><register></register></gridinfo>"""
                    .toByteArray(Charsets.UTF_8),
            )
        }
        if (request.method == "GET" && request.path.startsWith("/map/")) {
            return serveMapTile(request.path.removePrefix("/map/"))
        }
        if (request.method == "GET" && request.path.startsWith("/asset/")) {
            return serveAsset(request, remoteAddress)
        }
        if (request.method != "POST") return LocalGridHttpResponse(405, "text/plain", ByteArray(0))
        if (request.path == "/login") return login(request.body, remoteAddress)
        val token = request.path.substringAfterLast('/')
        val remoteIp = remoteAddress.hostAddress ?: "unknown"
        val owner = state.capabilityOwners[token]?.takeIf { it.clientIp == remoteIp }?.account
        return when {
            request.path.startsWith("/seed/") -> {
                if (owner == null) {
                    LocalGridHttpResponse(403, "text/plain", ByteArray(0))
                } else {
                    val assetCapUrl = "$scheme://${state.advertisedHost}:${currentEndpoint.httpPort}/asset/$token"
                    xml(
                        Llsd.toXml(
                            mapOf(
                                "EventQueueGet" to "$scheme://${state.advertisedHost}:${currentEndpoint.httpPort}/eq/$token",
                                "FetchInventoryDescendents2" to "$scheme://${state.advertisedHost}:${currentEndpoint.httpPort}/inv/$token",
                                "FetchInventory2" to "$scheme://${state.advertisedHost}:${currentEndpoint.httpPort}/invitems/$token",
                                "FetchLibDescendents2" to "$scheme://${state.advertisedHost}:${currentEndpoint.httpPort}/libinv/$token",
                                "FetchLib2" to "$scheme://${state.advertisedHost}:${currentEndpoint.httpPort}/libitems/$token",
                                "ViewerAsset" to assetCapUrl,
                                "GetTexture" to assetCapUrl,
                                "GetMesh" to assetCapUrl,
                                "GetMesh2" to assetCapUrl,
                            ),
                        ),
                    )
                }
            }

            request.path.startsWith("/eq/") -> {
                if (owner == null) {
                    LocalGridHttpResponse(403, "text/plain", ByteArray(0))
                } else {
                    try {
                        Thread.sleep(EVENT_QUEUE_POLL_MS)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return LocalGridHttpResponse(499, "text/plain", ByteArray(0))
                    }
                    xml(Llsd.toXml(mapOf("id" to 1, "events" to emptyList<Any>())))
                }
            }

            request.path.startsWith("/inv/") || request.path.startsWith("/libinv/") -> {
                if (owner == null) {
                    LocalGridHttpResponse(403, "text/plain", ByteArray(0))
                } else {
                    inventory(request.body, owner)
                }
            }

            request.path.startsWith("/invitems/") || request.path.startsWith("/libitems/") -> {
                if (owner == null) {
                    LocalGridHttpResponse(403, "text/plain", ByteArray(0))
                } else {
                    inventoryItems(request.body, owner)
                }
            }

            else -> LocalGridHttpResponse(404, "text/plain", ByteArray(0))
        }
    }

    fun trimLoginFailures(tier: MemoryTrimTier) {
        val now = state.clock()
        state.loginFailures.entries.removeIf { (_, bucket) ->
            val expired = bucket.blockedUntilMs in 1..now ||
                (bucket.blockedUntilMs == 0L && now - bucket.lastFailureAtMs >= LocalGridServer.LOGIN_LOCKOUT_MS)
            expired || (tier == MemoryTrimTier.AGGRESSIVE && bucket.blockedUntilMs <= now)
        }
    }

    fun writeHttp(
        socket: Socket,
        status: Int,
        type: String,
        body: ByteArray,
        extraHeaders: Map<String, String> = emptyMap(),
    ) {
        val reason = when (status) {
            200 -> "OK"
            206 -> "Partial Content"
            400 -> "Bad Request"
            403 -> "Forbidden"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            413 -> "Payload Too Large"
            416 -> "Range Not Satisfiable"
            429 -> "Too Many Requests"
            431 -> "Request Header Fields Too Large"
            503 -> "Service Unavailable"
            else -> "Internal Server Error"
        }
        val headers = buildString {
            append("HTTP/1.1 $status $reason\r\n")
            append("Content-Type: $type\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Connection: close\r\n")
            append("Cache-Control: no-store\r\n")
            for ((name, value) in extraHeaders) {
                append("$name: $value\r\n")
            }
            append("\r\n")
        }
        socket.getOutputStream().apply {
            write(headers.toByteArray(Charsets.US_ASCII))
            write(body)
            flush()
        }
    }

    private fun login(body: ByteArray, remoteAddress: InetAddress): LocalGridHttpResponse {
        val remoteIp = remoteAddress.hostAddress ?: "unknown"
        val configuredInviteCode = state.inviteCode
        if (configuredInviteCode != null) {
            val retryAfterSeconds = remainingLockoutSeconds(remoteIp)
            if (retryAfterSeconds > 0L) {
                return LocalGridHttpResponse(
                    status = 429,
                    type = "text/plain",
                    body = "Too many failed login attempts. Retry after cooldown.".toByteArray(Charsets.UTF_8),
                    extraHeaders = mapOf("Retry-After" to retryAfterSeconds.toString()),
                )
            }
        }
        val call = XmlRpc.parseMethodCall(String(body, Charsets.UTF_8))
        require(call.method == "login_to_simulator")
        val params = call.parameters.firstOrNull() as? Map<*, *> ?: throw IllegalArgumentException("Missing login fields")
        if (configuredInviteCode != null) {
            val supplied = params["passwd"]?.toString()?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
            val expected = LoginClient.hashPassword(configuredInviteCode).toByteArray(Charsets.UTF_8)
            if (!MessageDigest.isEqual(supplied, expected)) {
                recordLoginFailure(remoteIp)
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
            state.loginFailures.remove(remoteIp)
        }
        val first = normalizeName(params["first"]?.toString(), "Resident")
        val last = normalizeName(params["last"]?.toString(), "Visitor")
        val user = state.account(first, last)
        val customHash = user.passwordHash
        if (customHash != null) {
            val supplied = params["passwd"]?.toString()?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
            val expected = customHash.toByteArray(Charsets.UTF_8)
            if (!MessageDigest.isEqual(supplied, expected)) {
                recordLoginFailure(remoteIp)
                return xmlRpc(
                    XmlRpc.methodResponse(
                        mapOf(
                            "login" to "false",
                            "reason" to "key",
                            "message" to "The local account password is not correct.",
                        ),
                    ),
                )
            }
        }
        state.persistAccounts()
        state.peerByAgent.remove(user.id)?.let { old ->
            state.peerByCircuit.remove(old.circuitCode, old)
            state.capabilityOwners.remove(old.capabilityToken)
            state.updatePhysicsSchedule()
        }
        state.peerByCircuit.entries.removeIf { (_, old) ->
            if (old.account.id == user.id) {
                state.capabilityOwners.remove(old.capabilityToken)
                true
            } else {
                false
            }
        }
        val session = UUID.randomUUID()
        val capabilityToken = UUID.randomUUID().toString().replace("-", "")
        state.capabilityOwners[capabilityToken] = LocalGridCapabilityOwner(user, remoteIp)
        var code = SecureRandom().nextInt().let { if (it == 0) 1 else it }
        while (state.peerByCircuit.containsKey(code)) code++
        val peer = LocalGridPeer(user, session, code, capabilityToken, InetSocketAddress(remoteAddress, 0))
        state.peerByCircuit[code] = peer
        val currentEndpoint = state.endpoint
        val scheme = currentEndpoint.httpScheme
        val response = linkedMapOf<String, Any?>(
            "login" to "true",
            "agent_id" to user.id.toString(),
            "session_id" to session.toString(),
            "secure_session_id" to UUID.randomUUID().toString(),
            "circuit_code" to code,
            "sim_ip" to state.advertisedHost,
            "sim_port" to currentEndpoint.udpPort,
            "seed_capability" to "$scheme://${state.advertisedHost}:${currentEndpoint.httpPort}/seed/$capabilityToken",
            "first_name" to first,
            "last_name" to last,
            "region_x" to LocalGridServer.REGION_X * 256,
            "region_y" to LocalGridServer.REGION_Y * 256,
            "map-server-url" to "$scheme://${state.advertisedHost}:${currentEndpoint.httpPort}/map",
            "message" to "Welcome to Linkpoint Local Region",
            "inventory-root" to listOf(mapOf("folder_id" to user.root.toString())),
            "inventory-skeleton" to inventorySkeleton(user.inventory),
            "inventory-lib-root" to listOf(mapOf("folder_id" to LocalGridServer.LIBRARY_ROOT_ID.toString())),
            "inventory-lib-owner" to listOf(mapOf("agent_id" to LocalGridServer.LIBRARY_OWNER_ID.toString())),
            "inventory-skel-lib" to inventorySkeleton(state.libraryInventory),
            "buddy-list" to emptyList<Any>(),
        )
        return xmlRpc(XmlRpc.methodResponse(response))
    }

    private fun inventory(body: ByteArray, owner: LocalGridAccount): LocalGridHttpResponse {
        val request = Llsd.parseXml(body) as? Map<*, *> ?: throw IllegalArgumentException("Missing inventory request")
        val folders = request["folders"] as? List<*> ?: emptyList<Any>()
        val responseFolders = folders.mapNotNull { entry ->
            val map = entry as? Map<*, *> ?: return@mapNotNull null
            val id = map["folder_id"] as? UUID ?: return@mapNotNull null
            val requestedOwnerId = map["owner_id"] as? UUID
            val isLibraryRequest = requestedOwnerId == LocalGridServer.LIBRARY_OWNER_ID
            val inv = if (isLibraryRequest) state.libraryInventory else owner.inventory
            val effectiveOwnerId = if (isLibraryRequest) LocalGridServer.LIBRARY_OWNER_ID else owner.id
            val snapshot = inv.fetchDescendents(id) ?: return@mapNotNull null
            val categories = snapshot.folders.map { child ->
                mapOf(
                    "category_id" to child.id,
                    "parent_id" to id,
                    "name" to child.name,
                    "type_default" to child.typeDefault,
                    "version" to child.version,
                )
            }
            val items = snapshot.items.map(::serializeInventoryItem)
            mapOf(
                "folder_id" to id,
                "owner_id" to effectiveOwnerId,
                "version" to snapshot.folder.version,
                "descendents" to categories.size + items.size,
                "categories" to categories,
                "items" to items,
            )
        }
        return xml(Llsd.toXml(mapOf("folders" to responseFolders)))
    }

    private fun inventoryItems(body: ByteArray, owner: LocalGridAccount): LocalGridHttpResponse {
        val request = Llsd.parseXml(body) as? Map<*, *> ?: throw IllegalArgumentException("Missing inventory items request")
        val requestedItems = request["items"] as? List<*> ?: emptyList<Any>()
        val responseItems = requestedItems.mapNotNull { entry ->
            val map = entry as? Map<*, *> ?: return@mapNotNull null
            val id = map["item_id"] as? UUID ?: return@mapNotNull null
            val requestedOwnerId = map["owner_id"] as? UUID
            val inv = if (requestedOwnerId == LocalGridServer.LIBRARY_OWNER_ID) state.libraryInventory else owner.inventory
            inv.findItem(id)?.let(::serializeInventoryItem)
        }
        return xml(Llsd.toXml(mapOf("items" to responseItems)))
    }

    private fun serializeInventoryItem(item: InventoryItem): Map<String, Any> = mapOf(
        "item_id" to item.id,
        "parent_id" to item.parentId,
        "name" to item.name,
        "type" to item.assetType,
        "inv_type" to item.invType,
        "desc" to item.description,
        "asset_id" to (item.assetId ?: Messages.NULL_UUID),
        "owner_id" to item.ownerId,
        "flags" to item.flags,
        "created_at" to item.creationDate,
        "sale_info" to mapOf(
            "sale_type" to item.saleType,
            "sale_price" to item.salePrice,
        ),
        "permissions" to mapOf(
            "creator_id" to item.creatorId,
            "owner_id" to item.ownerId,
            "last_owner_id" to item.lastOwnerId,
            "group_id" to item.groupId,
            "is_owner_group" to item.groupOwned,
            "base_mask" to item.baseMask,
            "owner_mask" to item.ownerMask,
            "group_mask" to item.groupMask,
            "everyone_mask" to item.everyoneMask,
            "next_owner_mask" to item.nextOwnerMask,
        ),
    )

    private fun serveAsset(request: LocalGridHttpRequest, remoteAddress: InetAddress): LocalGridHttpResponse {
        val token = request.path.removePrefix("/asset/")
        val remoteIp = remoteAddress.hostAddress ?: "unknown"
        if (token.isEmpty() || '/' in token || state.capabilityOwners[token]?.clientIp != remoteIp) {
            return LocalGridHttpResponse(403, "text/plain", ByteArray(0))
        }
        val params = parseQueryParams(request.query)
        var matchedParam: String? = null
        var rawAssetId: String? = null
        for (name in ASSET_QUERY_PARAMS) {
            val value = params[name]
            if (value != null) {
                matchedParam = name
                rawAssetId = value
                break
            }
        }
        if (matchedParam == null || rawAssetId.isNullOrBlank()) {
            return LocalGridHttpResponse(400, "text/plain", ByteArray(0))
        }
        val assetId = try {
            UUID.fromString(rawAssetId)
        } catch (_: IllegalArgumentException) {
            return LocalGridHttpResponse(400, "text/plain", ByteArray(0))
        }
        val data = state.importedAssets.get(assetId) ?: return LocalGridHttpResponse(404, "text/plain", ByteArray(0))
        val contentType = when (matchedParam) {
            "texture_id" -> "image/x-j2c"
            "mesh_id" -> "application/vnd.ll.mesh"
            else -> "application/octet-stream"
        }
        val rangeHeader = request.headers["range"]
        if (rangeHeader == null) {
            return LocalGridHttpResponse(
                status = 200,
                type = contentType,
                body = data,
                extraHeaders = mapOf("Accept-Ranges" to "bytes"),
            )
        }
        val byteRange = parseSingleByteRange(rangeHeader, data.size)
            ?: return LocalGridHttpResponse(
                status = 416,
                type = "text/plain",
                body = ByteArray(0),
                extraHeaders = mapOf(
                    "Accept-Ranges" to "bytes",
                    "Content-Range" to "bytes */${data.size}",
                ),
            )
        val slice = data.copyOfRange(byteRange.first, byteRange.last + 1)
        return LocalGridHttpResponse(
            status = 206,
            type = contentType,
            body = slice,
            extraHeaders = mapOf(
                "Accept-Ranges" to "bytes",
                "Content-Range" to "bytes ${byteRange.first}-${byteRange.last}/${data.size}",
            ),
        )
    }

    private fun serveMapTile(filename: String): LocalGridHttpResponse {
        val match = MAP_TILE_REGEX.matchEntire(filename) ?: return LocalGridHttpResponse(404, "text/plain", ByteArray(0))
        val zoom = match.groupValues[1].toIntOrNull()?.coerceIn(1, 8) ?: return LocalGridHttpResponse(404, "text/plain", ByteArray(0))
        val tileX = match.groupValues[2].toIntOrNull() ?: return LocalGridHttpResponse(404, "text/plain", ByteArray(0))
        val tileY = match.groupValues[3].toIntOrNull() ?: return LocalGridHttpResponse(404, "text/plain", ByteArray(0))
        val span = 1 shl (zoom - 1)
        val coversLocal = LocalGridServer.REGION_X in tileX until (tileX + span) &&
            LocalGridServer.REGION_Y in tileY until (tileY + span)
        return if (coversLocal) {
            LocalGridHttpResponse(200, "image/png", state.getOrGenerateMapTilePng())
        } else {
            LocalGridHttpResponse(404, "text/plain", ByteArray(0))
        }
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        if (query.isEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        for (pair in query.split('&')) {
            if (pair.isEmpty()) continue
            val eq = pair.indexOf('=')
            val rawKey = if (eq >= 0) pair.substring(0, eq) else pair
            val rawVal = if (eq >= 0) pair.substring(eq + 1) else ""
            val key = decodeQueryComponent(rawKey) ?: continue
            val value = decodeQueryComponent(rawVal) ?: continue
            if (key.isNotEmpty() && key !in result) {
                result[key] = value
            }
        }
        return result
    }

    private fun decodeQueryComponent(raw: String): String? = try {
        URLDecoder.decode(raw, Charsets.UTF_8.name())
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun parseSingleByteRange(headerValue: String, totalLength: Int): IntRange? {
        if (totalLength <= 0) return null
        val trimmed = headerValue.trim()
        if (!trimmed.startsWith("bytes=", ignoreCase = true)) return null
        val spec = trimmed.substring(6).trim()
        if (spec.isEmpty() || ',' in spec) return null
        val dash = spec.indexOf('-')
        if (dash < 0) return null
        val startPart = spec.substring(0, dash).trim()
        val endPart = spec.substring(dash + 1).trim()
        return when {
            startPart.isEmpty() && endPart.isNotEmpty() -> {
                val suffixLength = endPart.toLongOrNull() ?: return null
                if (suffixLength <= 0L) return null
                val start = (totalLength.toLong() - suffixLength).coerceAtLeast(0L).toInt()
                start..(totalLength - 1)
            }

            startPart.isNotEmpty() && endPart.isEmpty() -> {
                val start = startPart.toLongOrNull() ?: return null
                if (start < 0L || start >= totalLength.toLong()) return null
                start.toInt()..(totalLength - 1)
            }

            startPart.isNotEmpty() && endPart.isNotEmpty() -> {
                val start = startPart.toLongOrNull() ?: return null
                val requestedEnd = endPart.toLongOrNull() ?: return null
                if (start < 0L || requestedEnd < start || start >= totalLength.toLong()) return null
                val end = minOf(requestedEnd, (totalLength - 1).toLong()).toInt()
                start.toInt()..end
            }

            else -> null
        }
    }

    private fun inventorySkeleton(inv: AccountInventory): List<Map<String, Any>> = inv.foldersSnapshot().map { f ->
        folder(f.id, f.parentId ?: UUID(0, 0), f.name, f.typeDefault, f.version)
    }

    private fun folder(id: UUID, parent: UUID, name: String, type: Int, version: Int = 1) = mapOf(
        "folder_id" to id.toString(),
        "parent_id" to parent.toString(),
        "name" to name,
        "type_default" to type,
        "version" to version,
    )

    private fun normalizeName(input: String?, fallback: String): String {
        val cleaned = input.orEmpty().trim().replace(Regex("[^A-Za-z0-9' -]"), "").trim().take(31)
        return cleaned.ifBlank { fallback }
    }

    private fun xml(text: String) = LocalGridHttpResponse(200, "application/llsd+xml", text.toByteArray(Charsets.UTF_8))
    private fun xmlRpc(text: String) = LocalGridHttpResponse(200, "text/xml", text.toByteArray(Charsets.UTF_8))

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

    private fun remainingLockoutSeconds(remoteIp: String): Long {
        val bucket = state.loginFailures[remoteIp] ?: return 0L
        val now = state.clock()
        if (bucket.blockedUntilMs > now) {
            return ((bucket.blockedUntilMs - now + 999L) / 1000L).coerceAtLeast(1L)
        }
        if (bucket.blockedUntilMs in 1..now) {
            state.loginFailures.remove(remoteIp, bucket)
        }
        return 0L
    }

    private fun recordLoginFailure(remoteIp: String) {
        val now = state.clock()
        evictLoginFailuresIfNeeded(now, remoteIp)
        state.loginFailures.compute(remoteIp) { _, prev ->
            val priorFailures = if (prev == null || prev.blockedUntilMs in 1..now) 0 else prev.failures
            val count = priorFailures + 1
            val blockedUntil = if (count >= LocalGridServer.MAX_LOGIN_FAILURES) now + LocalGridServer.LOGIN_LOCKOUT_MS else 0L
            LocalGridAuthFailureBucket(
                failures = count,
                blockedUntilMs = blockedUntil,
                lastFailureAtMs = now,
            )
        }
    }

    private fun evictLoginFailuresIfNeeded(now: Long, incomingIp: String) {
        if (state.loginFailures.size < MAX_TRACKED_AUTH_IPS) return
        state.loginFailures.entries.removeIf { (_, bucket) ->
            bucket.blockedUntilMs in 1..now ||
                (bucket.blockedUntilMs == 0L && now - bucket.lastFailureAtMs >= LocalGridServer.LOGIN_LOCKOUT_MS)
        }
        if (state.loginFailures.size >= MAX_TRACKED_AUTH_IPS && !state.loginFailures.containsKey(incomingIp)) {
            val excess = state.loginFailures.size - MAX_TRACKED_AUTH_IPS + 1
            state.loginFailures.entries
                .sortedBy { it.value.lastFailureAtMs }
                .take(excess)
                .forEach { (ip, bucket) -> state.loginFailures.remove(ip, bucket) }
        }
    }

    companion object {
        private const val MAX_TRACKED_AUTH_IPS = 256
        private const val MAX_HEADER_BYTES = 16 * 1024
        private const val EVENT_QUEUE_POLL_MS = 8_000L
        private val MAP_TILE_REGEX = Regex("""map-(\d+)-(\d+)-(\d+)-objects\.jpg""")
        private val ASSET_QUERY_PARAMS = listOf(
            "texture_id",
            "mesh_id",
            "notecard_id",
            "lsltext_id",
            "clothing_id",
            "bodypart_id",
            "sound_id",
            "animation_id",
            "animatn_id",
            "gesture_id",
            "landmark_id",
            "settings_id",
            "material_id",
            "asset_id",
        )
    }
}
